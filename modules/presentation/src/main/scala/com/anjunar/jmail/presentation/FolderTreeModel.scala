package com.anjunar.jmail.presentation

import java.util.Locale

import com.anjunar.jmail.core.{AccountSession, AccountStatus, Accounts}
import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.spi.RemoteFolder
import com.anjunar.scalaee.property.{ListProperty, Property, ReadOnlyListProperty, ReadOnlyProperty, Subscription, Tracking, computed}

/** A folder of an account: the backend's key of the folder (for IMAP the mailbox name). Without an account, a folder
  * of all accounts by its role: the unified inbox (12.4).
  */
final case class FolderKey(account: String, folder: String):
  def unified: Boolean = account.isEmpty

object FolderKey:
  /** The inboxes of all accounts as one list. */
  val AllInboxes: FolderKey = FolderKey("", "inbox")

/** A message of a folder by the backend's key (for IMAP the UID). */
final case class MessageKey(folder: FolderKey, id: String)

/** Navigation is state (12.3): what is chosen and what is open. The desktop shows it all at once, a phone as a stack;
  * both are views of the same holders. Conversations and documents follow with the store.
  */
final class Navigation:
  val folder: Property[Option[FolderKey]]   = Property(Option.empty[FolderKey])
  val message: Property[Option[MessageKey]] = Property(Option.empty[MessageKey])

/** A row of the folder tree, flat with its depth: a virtualised list on every platform shows it as it is. */
enum FolderRow:
  /** A folder over all accounts, on top while there is more than one (DESIGN.md 7.3, "Alle Konten"). */
  case All(key: FolderKey, role: FolderRole)
  case Account(account: String, name: String, status: AccountStatus, expanded: Boolean)
  case Folder(key: FolderKey, name: String, role: FolderRole, depth: Int, selectable: Boolean, children: Boolean, expanded: Boolean)

/** The folders of all accounts as a tree (12.2): accounts on top, under each the folders with a role in a fixed order,
  * then the others by name; subfolders below their parent. Expanding, collapsing and choosing are its intentions.
  */
final class FolderTreeModel(accounts: Accounts, accountName: Tracking ?=> String => String, navigation: Navigation):
  import FolderTreeModel.*

  /** Collapsed accounts and expanded folders: an account starts open, a folder with subfolders closed. */
  private val collapsedAccounts = Property(Set.empty[String])
  private val expandedFolders   = Property(Set.empty[FolderKey])
  private val rowsOf            = ListProperty[FolderRow]()

  private val tree: ReadOnlyProperty[Vector[FolderRow]] = computed {
    val collapsed = collapsedAccounts()
    val expanded  = expandedFolders()
    val sessions = accounts.sessions().snapshot
    val all = if sessions.size > 1 then Vector(FolderRow.All(FolderKey.AllInboxes, FolderRole.Inbox)) else Vector.empty
    all ++ sessions.flatMap { session =>
      val open = !collapsed(session.id)
      val head = FolderRow.Account(session.id, accountName(session.id), session.status(), open)
      if open then head +: folderRows(session.id, session.folders().snapshot, expanded) else Vector(head)
    }
  }

  private val feed: Subscription = tree.observe(rows => rowsOf.setAll(rows))

  val rows: ReadOnlyListProperty[FolderRow]          = rowsOf
  val selected: ReadOnlyProperty[Option[FolderKey]] = navigation.folder

  def select(row: FolderRow): Unit = row match
    case f: FolderRow.Folder if f.selectable => select(f.key)
    case a: FolderRow.All                    => select(a.key)
    case _                                   => ()

  def select(key: FolderKey): Unit =
    if navigation.folder.get != Some(key) then
      navigation.message.set(None)
      navigation.folder.set(Some(key))

  def toggle(row: FolderRow): Unit = row match
    case a: FolderRow.Account => collapsedAccounts.modify(s => if s(a.account) then s - a.account else s + a.account)
    case f: FolderRow.Folder if f.children =>
      expandedFolders.modify(s => if s(f.key) then s - f.key else s + f.key)
    case _ => ()

  /** The folder of an account with a role, for "go to inbox" and the first start. */
  def withRole(account: String, role: FolderRole): Option[FolderKey] =
    accounts.session(account).flatMap(_.folders.iterator.find(_.role == role)).map(f => FolderKey(account, f.id))

  def close(): Unit = feed.close()

object FolderTreeModel:
  /** The order of the folders with a role at the top of an account. */
  private val roleOrder: Seq[FolderRole] =
    Seq(FolderRole.Inbox, FolderRole.Drafts, FolderRole.Sent, FolderRole.Archive, FolderRole.Flagged, FolderRole.All,
      FolderRole.Junk, FolderRole.Trash)

  private def rank(role: FolderRole): Int =
    val i = roleOrder.indexOf(role)
    if i < 0 then roleOrder.size else i

  private final case class Node(path: Seq[String], folder: Option[RemoteFolder]):
    def name: String = path.lastOption.getOrElse("")
    def sortName: String = name.toLowerCase(Locale.ROOT)

  /** Every folder of an account in the order of the tree. */
  private[presentation] def allRows(account: String, folders: Seq[RemoteFolder]): Vector[FolderRow] =
    folderRows(account, folders, _ => true)

  /** The rows below one account. Parents the server does not list (`\NonExistent`) appear as rows that cannot be chosen. */
  private[presentation] def folderRows(account: String, folders: Seq[RemoteFolder], expanded: FolderKey => Boolean): Vector[FolderRow] =
    val byPath = folders.iterator.map(f => f.path -> f).toMap
    val paths  = folders.iterator.flatMap(f => (1 to f.path.size).map(f.path.take)).toSet
    val nodes  = paths.iterator.map(p => Node(p, byPath.get(p))).toVector
    val children = nodes.groupBy(_.path.init)

    def keyOf(node: Node): FolderKey = FolderKey(account, node.folder.map(_.id).getOrElse("\u0000" + node.path.mkString("/")))

    def sorted(siblings: Vector[Node], top: Boolean): Vector[Node] =
      if top then siblings.sortBy(n => (rank(n.folder.map(_.role).getOrElse(FolderRole.None)), n.sortName))
      else siblings.sortBy(_.sortName)

    def emit(parent: Seq[String], depth: Int): Vector[FolderRow] =
      sorted(children.getOrElse(parent, Vector.empty), parent.isEmpty).flatMap { node =>
        val key   = keyOf(node)
        val below = children.contains(node.path)
        val open  = below && expanded(key)
        val row = FolderRow.Folder(
          key,
          node.name,
          node.folder.map(_.role).getOrElse(FolderRole.None),
          depth,
          selectable = node.folder.exists(_.selectable),
          children = below,
          expanded = open)
        if open then row +: emit(node.path, depth + 1) else Vector(row)
      }

    emit(Seq.empty, 0)
