package com.anjunar.jmail.presentation

import java.util.Locale

import com.anjunar.jmail.core.Accounts
import com.anjunar.jmail.domain.{FolderRole, MailError, Message}
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.spi.{AppThread, Charsets, Clock, Crypto, Log, Notifier, Tasks}
import com.anjunar.jmail.store.MailStore
import com.anjunar.jmail.state.{AccountState, FolderRef, Identity, PasswordAuth, Security, ServerSettings, Settings, StateStore}
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.property.{ListProperty, ReadOnlyListProperty, Subscription, Tracking}
import com.anjunar.scalaee.reflection.annotation.reflect

/** The window's model (12.2): accounts with their state, navigation, the folder tree, the list, the reading pane and
  * the notes for the user. JMail opens as it was closed: the chosen folder is part of the session in `config.json`
  * (12.3), found again by its role, else by its key; without one, the inbox of the first account.
  */
final class WorkspaceModel(
    accounts: Accounts,
    store: StateStore,
    charsets: MimeCharsets,
    mail: MailStore,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    crypto: Crypto,
    clock: Clock,
    notifier: Notifier):
  private val state = store.state

  val navigation: Navigation      = Navigation()
  val folders: FolderTreeModel    = FolderTreeModel(accounts, trackedName, navigation)
  val messages: MessageListModel  = MessageListModel(accounts, navigation, mail, tasks, appThread, log)
  val reader: ReaderModel         =
    ReaderModel(accounts, navigation, messages, state.settings.get.reading.get, state.trustedSenders, charsets, tasks, appThread)

  /** The commands on one message, for its menu. */
  val commands: MessageCommands = MessageCommands(accounts, navigation, messages, reader)

  /** Whether the open message's sender seems forged, and its source. */
  val inspect: InspectModel = InspectModel(accounts, navigation, messages, charsets,
    () => state.accounts.snapshot.flatMap(_.identities.snapshot.map(_.address)), () => state.trustedSenders.snapshot)

  /** "Abrufen": mail of every account, now. */
  val fetching: FetchModel = FetchModel(accounts, navigation, clock, () => messages.refresh())

  /** New mail, told on the desktop. A second instance leaves that to the first. */
  val newMail: NewMailModel = NewMailModel(accounts, navigation, folders, notifier, tasks, appThread,
    () => state.settings.get.notifications.get.enabled.get && !secondInstance)

  /** How many messages in the inboxes are unread, for the icon of the taskbar. */
  val unread: UnreadModel = UnreadModel(accounts, mail, tasks, appThread, log)
  private val onIcon: Subscription = unread.count.onChange((_, count) => notifier.unread(count))

  /** The accounts to manage: look, change, remove. */
  val accountsModel: AccountsModel = AccountsModel(accounts, store, mail, tasks, appThread, log, change => renewing(change()))

  /** The senders whose external content shows without asking. */
  val trustedSenders: TrustedSendersModel = TrustedSendersModel(store, charsets)

  private var reopening = false
  private val noticesOf = ListProperty[Message]()
  private val keeper    = DraftKeeper(mail, tasks, appThread, log, noticesOf.add(_))

  /** The settings the view reads and writes itself, such as `general.theme`; saved like the rest of the state. */
  def settings: Settings = state.settings.get

  /** The words around a quoted or forwarded message, in the language of the view; it says which. */
  var quoteWords: () => QuoteWords = () => QuoteWords.English

  /** Notes for the user: a defective `config.json`, a failed save. */
  val notices: ReadOnlyListProperty[Message] = noticesOf

  private var subscriptions = Vector.empty[Subscription]

  /** Opens the account sessions and finds the folder of the last session. On the app thread. */
  def start(): Unit =
    store.startupWarning.foreach(noticesOf.add)
    subscriptions :+= store.saveFailure.observe(_.foreach(m => if !noticesOf.contains(m) then noticesOf.add(m)))
    subscriptions :+= navigation.folder.onChange((_, now) => remember(now))
    subscriptions :+= settings.general.get.locale.onChange((_, _) => store.scheduleSave())
    // What the account sessions report, such as a refused operation, joins the notes; each once.
    var told = accounts.notices.snapshot.size
    subscriptions :+= accounts.notices.onChange { _ =>
      accounts.notices.iterator.drop(told).foreach(m => noticesOf.add(m))
      told = accounts.notices.snapshot.size
    }
    accounts.refresh()
    subscriptions :+= folders.rows.onChange(_ => restore())
    restore()

  def dismiss(notice: Message): Unit = noticesOf.remove(notice)

  /** A composer (11.9): a new message, or a reply or forward of the open message. `offset`: the zone of the system in
    * minutes at a moment, from the view module (5.3).
    */
  def composer(kind: ComposeKind, offset: Long => Int): ComposerModel =
    val c = newComposer(offset)
    val from = if kind == ComposeKind.New then None else reader.composeSource
    val account = navigation.folder.get.map(_.account).filter(a => a.nonEmpty && a != WorkspaceModel.AllAccounts)
      .orElse(accounts.sessions.iterator.nextOption().map(_.id))
    c.start(if from.isEmpty then ComposeKind.New else kind, from, account)
    c

  /** A composer that goes on with the open draft, once its text and files are loaded; or why it cannot. */
  def resumeDraft(offset: Long => Int)(done: Either[MailError, ComposerModel] => Unit): Unit =
    reader.draftSource { loaded =>
      done(loaded.map { source =>
        val c = newComposer(offset)
        c.start(ComposeKind.Draft, Some(source), Some(source.key.folder.account))
        c
      })
    }

  /** The messages that were being written when JMail ended, each in a composer (12.6). Not in a second instance: there
    * they are open in the first.
    */
  def keptDrafts(offset: Long => Int)(open: ComposerModel => Unit): Unit =
    if !secondInstance then
      keeper.load(_.foreach { kept =>
        val c = newComposer(offset)
        c.restore(kept)
        open(c)
      })

  private def secondInstance: Boolean = store.startupWarning.exists(_.key == "state.secondInstance")

  private def newComposer(offset: Long => Int): ComposerModel =
    ComposerModel(accounts, () => state.accounts.snapshot, settings.compose.get, crypto, clock, charsets, offset, Some(keeper), quoteWords())

  /** The account the window works in: the one of the chosen folder, else the first. */
  def currentAccount: Option[String] =
    navigation.folder.get.map(_.account).orElse(state.accounts.iterator.nextOption().map(_.id.get))

  /** The name and outgoing server of an account (8.5), for the dialog that changes it. */
  def outgoing(account: String): Option[(String, ServerSettings)] =
    state.accounts.iterator.find(_.id.get == account).map(a => accountName(account) -> a.outgoing.get)

  /** A new outgoing server: saved, and the account's session starts anew with it. */
  def setOutgoing(account: String, server: ServerSettings): Unit =
    state.accounts.iterator.find(_.id.get == account).foreach { a =>
      a.outgoing.set(server.copy(host = server.host.trim))
      store.scheduleSave()
      renewing(accounts.refresh())
    }

  /** The password of an account, from the login prompt; the session tries again at once. */
  def login(account: String, password: Array[Char]): Unit = renewing(accounts.setPassword(account, password))

  /** A new IMAP account with a password (phase 1), from the form of the view: into the state, its password into the
    * secret store, and its session starts. The id is the next free `a<n>`.
    */
  def addAccount(form: AccountForm): String =
    val taken = state.accounts.iterator.map(_.id.get).toSet ++ state.removedAccounts.snapshot
    val id    = Iterator.from(1).map(n => s"a$n").find(!taken(_)).get
    val name  = if form.name.trim.nonEmpty then form.name.trim else form.address.trim
    state.accounts.add(AccountState.of(id, name, ServerSettings(form.host.trim, form.port, form.security),
      form.outgoing.getOrElse(WorkspaceModel.outgoingFor(form.host.trim)), PasswordAuth(form.user.trim, ""),
      Seq(Identity(name, form.address.trim, ""))))
    store.scheduleSave()
    accounts.setPassword(id, form.password)
    java.util.Arrays.fill(form.password, '\u0000')
    accounts.refresh()
    id

  def close(): Unit =
    subscriptions.foreach(_.close())
    subscriptions = Vector.empty
    newMail.close()
    onIcon.close()
    unread.close()
    fetching.close()
    inspect.close()
    reader.close()
    trustedSenders.close()
    messages.close()
    folders.close()
    keeper.close()

  private def accountName(id: String): String =
    state.accounts.iterator.find(_.id.get == id).map(a => if a.name.get.nonEmpty then a.name.get else id).getOrElse(id)

  /** The name for the folder tree, which shows a new one at once. */
  private def trackedName(using Tracking)(id: String): String =
    state.accounts().snapshot.find(_.id.get == id).map(_.name()).filter(_.nonEmpty).getOrElse(id)

  /** Runs a change of the account sessions and sets the navigation right after it. A folder whose account is gone is
    * left for the first inbox, the unified inbox too once a single account remains. A folder whose account has a new
    * session is opened again there, for the list works on the session it was opened with.
    */
  private def renewing(change: => Unit): Unit =
    def sessionOf(key: FolderKey) = if key.unified then None else accounts.session(key.account)
    val before = navigation.folder.get.flatMap(sessionOf)
    change
    navigation.folder.get.foreach { key =>
      val now  = sessionOf(key)
      val gone = if key.unified then accounts.sessions.snapshot.size < 2 else now.isEmpty
      if gone || before.exists(b => !now.exists(_ eq b)) then
        reopening = !gone
        try
          navigation.message.set(None)
          navigation.folder.set(None)
        finally reopening = false
        restore()
    }

  /** Until a folder is chosen: the remembered one once its account has listed its folders, else the first inbox. */
  private def restore(): Unit =
    if navigation.folder.get.isEmpty then
      val stored = state.session.get.navigation.get.folder.get
      val remembered =
        if stored.account.isEmpty then None
        else if stored.account == WorkspaceModel.AllAccounts then
          Option.when(accounts.sessions.snapshot.size > 1)(FolderKey.AllInboxes)
        else
          accounts.session(stored.account).flatMap { s =>
            val byRole = WorkspaceModel.roleOf(stored.role).flatMap(r => s.folders.iterator.find(_.role == r))
            byRole.orElse(s.folders.iterator.find(_.id == stored.path)).map(f => FolderKey(s.id, f.id))
          }
      val fallback =
        accounts.sessions.iterator.flatMap(s => folders.withRole(s.id, FolderRole.Inbox)).nextOption()
      val waitForRemembered =
        stored.account.nonEmpty && stored.account != WorkspaceModel.AllAccounts &&
          accounts.session(stored.account).exists(_.folders.isEmpty)
      remembered.orElse(if waitForRemembered then None else fallback).foreach(folders.select)

  private def remember(folder: Option[FolderKey]): Unit = if !reopening then
    val ref = folder.fold(FolderRef()) { key =>
      if key.unified then FolderRef(WorkspaceModel.AllAccounts, key.folder, "")
      else
        val role = accounts.session(key.account).flatMap(_.folders.iterator.find(_.id == key.folder)).map(_.role)
        FolderRef(key.account, role.filter(_ != FolderRole.None).fold("")(WorkspaceModel.roleId), key.folder)
    }
    val holder = state.session.get.navigation.get.folder
    if holder.get != ref then
      holder.set(ref)
      store.scheduleSave()

/** What the view asks for a new account; the password is overwritten once it is stored. */
final case class AccountForm(
    name: String,
    address: String,
    host: String,
    port: Int,
    security: Security,
    user: String,
    password: Array[Char],
    /** The outgoing server; by default the incoming one's name with `smtp.` for `imap.`, port 465 (RFC 8314). */
    outgoing: Option[ServerSettings] = None)

object WorkspaceModel:
  /** The account of a remembered folder over all accounts, such as the unified inbox. */
  final val AllAccounts = "*"

  def outgoingFor(incoming: String): ServerSettings =
    val host = if incoming.startsWith("imap.") then "smtp." + incoming.drop(5) else incoming
    ServerSettings(host, 465, Security.Implicit)

  def roleId(role: FolderRole): String = role.toString.toLowerCase(Locale.ROOT)
  def roleOf(id: String): Option[FolderRole] = FolderRole.values.find(r => roleId(r) == id && r != FolderRole.None)

/** The factory of the view models (12.2): they carry state and come many times, so they are no beans. */
@reflect
trait ViewModels:
  def workspace(): WorkspaceModel

@ApplicationScoped
class DefaultViewModels(
    accounts: Accounts,
    store: StateStore,
    charsets: Charsets,
    mail: MailStore,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    crypto: Crypto,
    clock: Clock,
    notifier: Notifier
) extends ViewModels:
  def workspace(): WorkspaceModel = WorkspaceModel(accounts, store, MimeCharsets(charsets), mail, tasks, appThread, log, crypto, clock, notifier)
