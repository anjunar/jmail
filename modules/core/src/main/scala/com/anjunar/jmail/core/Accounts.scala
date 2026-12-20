package com.anjunar.jmail.core

import scala.collection.mutable
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{AccountId, Cancel, MailError, MailException, Message}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.state.{AccountState, AuthSettings, OAuthAuth, PasswordAuth, Security, StateStore}
import com.anjunar.jmail.store.{MailIndex, MailStore, Writing}
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.property.{ListProperty, Subscription}
import com.anjunar.scalaee.reflection.annotation.reflect

/** The factory of the account sessions (10.2): one per account of the state, in its order. On the app thread. */
@reflect
trait Accounts:
  def sessions: ListProperty[AccountSession]
  def session(id: String): Option[AccountSession]

  /** What the sessions have to tell the user: refused operations (10.5). The view shows them and removes them. */
  def notices: ListProperty[Message]

  /** Calls `listener` on the app thread for new mail in an inbox (10.7). */
  def onArrival(listener: Arrival => Unit): Subscription

  /** Brings the sessions in line with the accounts of the state: a new account connects, a removed one closes, one
    * whose server or login changed starts again.
    */
  def refresh(): Unit

  /** Puts the password of an account into the [[SecretStore]] and tries again at once; a connected account logs in anew.
    * Changes of the account in the state take effect first, so a new password never goes to the server of before.
    */
  def setPassword(id: String, password: Array[Char]): Unit

  /** Removes an account from this computer: from the state, its password from the [[SecretStore]], its mail from the
    * store. What is on the server stays.
    */
  def remove(id: String): Unit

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
  private val arrivals = mutable.LinkedHashSet[Arrival => Unit]()
  private var swept  = false
  /** The account whose session starts anew though its setup is the same: it has a new password. */
  private var relogin = Option.empty[String]

  def notices: ListProperty[Message] = told

  def onArrival(listener: Arrival => Unit): Subscription =
    arrivals += listener
    Subscription.onClose { val _ = arrivals -= listener }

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
    val moved = store.state.movedAccounts
    val next = accounts.map { account =>
      val id    = account.id.get
      val setup = Setup(Accounts.configOf(account), Accounts.outgoingOf(account), account.auth.get)
      session(id) match
        case Some(s) if setups.get(id).contains(setup) && !relogin.contains(id) => s
        case existing =>
          existing.foreach(_.close())
          if setups.get(id).exists(old => !sameMailbox(old.config, setup.config)) && !moved.contains(id) then
            moved.add(id)
            store.scheduleSave()
          setups(id) = setup
          val s = newSession(id, setup)
          fresh += s
          s
    }
    all.setAll(next)
    if !swept then
      swept = true
      sweep()
    fresh.foreach { s =>
      if !moved.contains(s.id) then s.connect()
      else
        // Another mailbox: the old one's messages go before the new one's come.
        forget(s.id, MailIndex.dropMailbox(s.id), done =>
          if done then
            moved.setAll(moved.snapshot.filterNot(_ == s.id))
            store.scheduleSave()
            s.connect()
          else told.add(Message("account.notMoved", Nil)))
    }

  /** Whether the messages of one configuration are those of the other: the same user on the same server. */
  private def sameMailbox(a: AccountConfig, b: AccountConfig): Boolean =
    a.protocol == b.protocol && a.user == b.user && a.incoming.host.equalsIgnoreCase(b.incoming.host)

  def setPassword(id: String, password: Array[Char]): Unit =
    onAppThread("setPassword")
    store.state.accounts.iterator.find(_.id.get == id).foreach { account =>
      secrets.store(Accounts.secretKey(id, account.auth.get), password)
      val before = session(id)
      if before.exists(_.status.get == AccountStatus.Connected) then relogin = Some(id)
      try refresh()
      finally relogin = None
      before.filter(s => session(id).exists(_ eq s)).foreach(_.retryNow())
    }

  def remove(id: String): Unit =
    onAppThread("remove")
    val accounts = store.state.accounts
    accounts.iterator.find(_.id.get == id).foreach { account =>
      accounts.setAll(accounts.snapshot.filterNot(_ eq account))
      if !store.state.removedAccounts.contains(id) then store.state.removedAccounts.add(id)
      store.state.movedAccounts.setAll(store.state.movedAccounts.snapshot.filterNot(_ == id))
      store.scheduleSave()
      refresh()
      val key = Accounts.secretKey(id, account.auth.get)
      if !accounts.iterator.exists(a => Accounts.secretKey(a.id.get, a.auth.get) == key) then
        try secrets.remove(key)
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Error, "account", s"$id: the password stays in the secret store", Some(e))
            told.add(Message("account.secretStays", Seq(account.name.get)))
      // The next start looks again, should JMail end before this is done.
      forget(id, MailIndex.dropAccount(id), _ => ())
    }

  /** Once, before anything writes for a removed account: deletes what an earlier run left of them. */
  private def sweep(): Unit =
    val removed = store.state.removedAccounts
    val used    = store.state.accounts.iterator.map(_.id.get).toSet
    removed.snapshot.filterNot(used).foreach { id =>
      forget(id, MailIndex.dropAccount(id), done =>
        if done then
          removed.setAll(removed.snapshot.filterNot(_ == id))
          store.scheduleSave())
    }

  private def forget(id: String, drop: Writing ?=> Vector[String], done: Boolean => Unit): Unit =
    tasks.worker(s"account-$id-forget", () =>
      val ok =
        try
          mail.drop(mail.write(drop))
          true
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Error, "account", s"$id: its mail stays in the store", Some(e))
            false
      appThread.runOrEnqueue(() => done(ok)))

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
    AccountSession(id, open, tasks, appThread, log, mail, m => { val _ = told.add(m) }, submit,
      arrived = a => arrivals.toVector.foreach(_(a)))

  private def onAppThread(what: String): Unit =
    require(appThread.isAppThread, s"Accounts.$what runs on the app thread")
