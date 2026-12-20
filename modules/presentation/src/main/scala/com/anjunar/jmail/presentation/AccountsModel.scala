package com.anjunar.jmail.presentation

import scala.util.control.NonFatal

import com.anjunar.jmail.core.Accounts
import com.anjunar.jmail.spi.{AppThread, Log, LogLevel, Tasks}
import com.anjunar.jmail.state.{AccountState, Identity, OAuthAuth, PasswordAuth, ServerSettings, StateStore}
import com.anjunar.jmail.store.{MailStore, Outbox}

/** What the user can see and change of an account: its name, its first identity, its login and its servers. The
  * password is never part of it.
  */
final case class AccountDetails(
    id: String,
    name: String,
    sender: String,
    address: String,
    signature: String,
    user: String,
    incoming: ServerSettings,
    outgoing: ServerSettings)

/** The accounts the user manages: to look at, change and remove. `renewing` runs a change of the sessions and then sets
  * the navigation right, see [[WorkspaceModel]]. On the app thread.
  */
final class AccountsModel(
    accounts: Accounts,
    store: StateStore,
    mail: MailStore,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    renewing: (() => Unit) => Unit):
  private val state = store.state

  /** False when `config.json` is not saved, because another instance owns it or it could not be read: a change would
    * be lost, and a removed account would come back without its password and its mail.
    */
  def editable: Boolean = !store.startupWarning.exists(m => m.key == "state.secondInstance" || m.key == "state.readFailed")

  def all: Seq[AccountDetails] = state.accounts.snapshot.map(details)

  def get(id: String): Option[AccountDetails] = find(id).map(details)

  /** Takes the changes over. The session starts anew when a server, the user or the password changed; without a new
    * password the stored one stays. The array is overwritten.
    */
  def update(changed: AccountDetails, password: Option[Array[Char]]): Unit =
    if editable then
      find(changed.id).foreach { a =>
        val address = changed.address.trim
        a.name.set(if changed.name.trim.nonEmpty then changed.name.trim else address)
        val first = Identity(changed.sender.trim, address, changed.signature)
        a.identities.setAll(first +: a.identities.snapshot.drop(1))
        a.incoming.set(changed.incoming.copy(host = changed.incoming.host.trim))
        a.outgoing.set(changed.outgoing.copy(host = changed.outgoing.host.trim))
        a.auth.set(a.auth.get match
          case p: PasswordAuth => p.copy(user = changed.user.trim)
          case o: OAuthAuth    => o.copy(user = changed.user.trim))
        store.scheduleSave()
        renewing(() => password match
          case Some(chars) => accounts.setPassword(changed.id, chars)
          case None        => accounts.refresh())
      }
    password.foreach(java.util.Arrays.fill(_, '\u0000'))

  /** Removes the account, its password and its mail from this computer. */
  def remove(id: String): Unit = if editable then renewing(() => accounts.remove(id))

  /** How many messages wait in the account's outbox: they would go with it. */
  def unsent(id: String)(done: Long => Unit): Unit =
    tasks.worker("accounts-unsent", () =>
      val n =
        try mail.read(Outbox.count(id))
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Warn, "account", s"$id: outbox unreadable: ${e.getClass.getSimpleName}")
            0L
      appThread.runOrEnqueue(() => done(n)))

  private def find(id: String): Option[AccountState] = state.accounts.iterator.find(_.id.get == id)

  private def details(a: AccountState): AccountDetails =
    val first = a.identities.iterator.nextOption()
    AccountDetails(
      a.id.get,
      if a.name.get.nonEmpty then a.name.get else a.id.get,
      first.fold(a.name.get)(_.name),
      first.fold(a.auth.get.user)(_.address),
      first.fold("")(_.signature),
      a.auth.get.user,
      a.incoming.get,
      a.outgoing.get)
