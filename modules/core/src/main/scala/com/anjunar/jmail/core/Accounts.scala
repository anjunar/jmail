package com.anjunar.jmail.core

import scala.collection.mutable

import com.anjunar.jmail.domain.{AccountId, Cancel, MailError, MailException, Message}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.state.{AccountState, AuthSettings, OAuthAuth, PasswordAuth, Security, StateStore}
import com.anjunar.jmail.store.MailStore
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.property.ListProperty
import com.anjunar.scalaee.reflection.annotation.reflect

/** The factory of the account sessions (10.2): one per account of the state, in its order. On the app thread. */
@reflect
trait Accounts:
  def sessions: ListProperty[AccountSession]
  def session(id: String): Option[AccountSession]

  /** What the sessions have to tell the user: refused operations (10.5). The view shows them and removes them. */
  def notices: ListProperty[Message]

  /** Brings the sessions in line with the accounts of the state: a new account connects, a removed one closes, one
    * whose server or login changed starts again.
    */
  def refresh(): Unit

  /** Puts the password of an account into the [[SecretStore]] and tries again at once. */
  def setPassword(id: String, password: Array[Char]): Unit

  def close(): Unit

object Accounts:
  /** The key of an account's secret (18.5): what the state names, else `jmail/<account>`. */
  def secretKey(id: String, auth: AuthSettings): String =
    if auth.secret.nonEmpty then auth.secret else s"jmail/$id"

  /** What a backend gets to know of an account: no secrets. */
  def configOf(account: AccountState): AccountConfig =
    val incoming = account.incoming.get
    AccountConfig(
      AccountId(account.id.get),
      account.protocol.get,
      ServerConfig(incoming.host, incoming.port, transportOf(incoming.security)),
      account.auth.get.user)

  /** The outgoing server of an account (8.5). */
  def outgoingOf(account: AccountState): ServerConfig =
    val out = account.outgoing.get
    ServerConfig(out.host, out.port, transportOf(out.security))

  def transportOf(security: Security): TransportSecurity = security match
    case Security.Implicit => TransportSecurity.ImplicitTls
    case Security.StartTls => TransportSecurity.StartTls
    case Security.Plain    => TransportSecurity.Plain

/** The credential of an account from the [[SecretStore]], read anew for every login. A password is held only for the
  * call; OAuth follows with the OAuth service (8.6, D0.6).
  */
final class StoredCredentials(id: String, auth: AuthSettings, secrets: SecretStore, log: Log) extends CredentialSource:
  def current(cancel: Cancel): Credential = auth match
    case PasswordAuth(user, _) =>
      secrets.load(Accounts.secretKey(id, auth)) match
        case Some(chars) =>
          try Credential.Password(user, String(chars))
          finally
            var i = 0
            while i < chars.length do
              chars(i) = '\u0000'
              i += 1
        case None => MailException.raise(MailError.AuthenticationFailed(""))
    case _: OAuthAuth => MailException.raise(MailError.Unsupported("oauth"))

  def rejected(credential: Credential, serverText: String): Unit =
    log.log(LogLevel.Warn, "account", s"$id: login refused")

@ApplicationScoped
class DefaultAccounts(
    store: StateStore,
    factories: Instance[MailBackendFactory],
    submissions: Instance[MailSubmissionFactory],
    secrets: SecretStore,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    mail: MailStore
) extends Accounts:

  /** What a session was made from; another value means a new session. */
  private final case class Setup(config: AccountConfig, outgoing: ServerConfig, auth: AuthSettings)

  private val all    = ListProperty[AccountSession]()
  private val setups = mutable.Map[String, Setup]()
  private val told   = ListProperty[Message]()

  def notices: ListProperty[Message] = told

  def sessions: ListProperty[AccountSession]      = all
  def session(id: String): Option[AccountSession] = all.iterator.find(_.id == id)

  def refresh(): Unit =
    onAppThread("refresh")
    val accounts = store.state.accounts.snapshot
    val wanted   = accounts.map(_.id.get).toSet
    all.iterator.filterNot(s => wanted(s.id)).foreach { s =>
      s.close()
      setups.remove(s.id)
    }
    val fresh = mutable.ArrayBuffer[AccountSession]()
    val next = accounts.map { account =>
      val id    = account.id.get
      val setup = Setup(Accounts.configOf(account), Accounts.outgoingOf(account), account.auth.get)
      session(id) match
        case Some(s) if setups.get(id).contains(setup) => s
        case existing =>
          existing.foreach(_.close())
          setups(id) = setup
          val s = newSession(id, setup)
          fresh += s
          s
    }
    all.setAll(next)
    fresh.foreach(_.connect())

  def setPassword(id: String, password: Array[Char]): Unit =
    onAppThread("setPassword")
    store.state.accounts.iterator.find(_.id.get == id).foreach { account =>
      secrets.store(Accounts.secretKey(id, account.auth.get), password)
      session(id).foreach(_.retryNow())
    }

  def close(): Unit =
    all.iterator.foreach(_.close())
    all.clear()
    setups.clear()

  private def newSession(id: String, setup: Setup): AccountSession =
    val protocol = setup.config.protocol
    val factory  = factories.iterator.find(_.protocol == protocol)
    val credentials = StoredCredentials(id, setup.auth, secrets, log)
    val open: () => MailBackend = factory match
      case Some(f) => () => f.open(setup.config, credentials)
      case None    => () => MailException.raise(MailError.Unsupported(s"protocol $protocol"))
    val submit: () => MailSubmission = submissions.iterator.find(_.protocol == "smtp") match
      case Some(f) => () => f.open(setup.config.id, setup.outgoing, credentials)
      case None    => () => MailException.raise(MailError.Unsupported("protocol smtp"))
    AccountSession(id, open, tasks, appThread, log, mail, m => { val _ = told.add(m) }, submit)

  private def onAppThread(what: String): Unit =
    require(appThread.isAppThread, s"Accounts.$what runs on the app thread")
