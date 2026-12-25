package com.anjunar.jmail.presentation

import com.anjunar.jmail.core.{AccountSession, Accounts}
import com.anjunar.jmail.domain.{Flags, FolderRole, SystemFlag}
import com.anjunar.jmail.spi.RemoteFolder

/** What a menu on a message needs to know of it. */
final case class MessageState(key: MessageKey, seen: Boolean, flagged: Boolean, draft: Boolean)

/** A folder a message can go into; `path` are its names from the top. */
final case class MoveTarget(key: FolderKey, role: FolderRole, path: Seq[String])

/** The commands on one message wherever it lies (10.5), also outside the list's folder, such as an answer in "Sent" that
  * its conversation shows. At once in the store, the server follows.
  */
final class MessageCommands(accounts: Accounts, navigation: Navigation, list: MessageListModel, reader: ReaderModel):

  def state(row: MessageRow): MessageState = MessageState(row.key, row.seen, row.flagged, row.draft || inDrafts(row.key))

  def state(row: ConversationRow): MessageState =
    MessageState(row.key, row.seen, row.flagged, row.draft || row.role == FolderRole.Drafts)

  /** The open message, as its row in the list or the conversation says. */
  def openMessage: Option[MessageState] =
    for
      key    <- navigation.message.get
      header <- reader.header.get
    yield list.rows.iterator.find(_.key == key).map(state)
      .orElse(reader.conversation.iterator.find(_.key == key).map(state))
      .getOrElse(MessageState(key, seen = true, flagged = false, draft = header.draft))

  /** The folders of the message's account it can move to, in the order of the folder tree. */
  def targets(key: MessageKey): Vector[MoveTarget] =
    accounts.session(key.folder.account).toVector.flatMap { session =>
      val folders = session.folders.snapshot
      val byId    = folders.iterator.map(f => f.id -> f).toMap
      FolderTreeModel.allRows(session.id, folders).collect { case row: FolderRow.Folder => row }
        .filter(row => row.selectable && row.key != key.folder && !MessageCommands.NoTarget(row.role))
        .flatMap(row => byId.get(row.key.folder).map(f => MoveTarget(row.key, f.role, f.path)))
    }

  def canArchive(key: MessageKey): Boolean = archiveOf(key).isDefined

  def markRead(key: MessageKey, read: Boolean): Unit = flag(key, SystemFlag.Seen, read)

  def markFlagged(key: MessageKey, flagged: Boolean): Unit = flag(key, SystemFlag.Flagged, flagged)

  /** Into another folder of the same account. */
  def move(key: MessageKey, target: FolderKey): Unit =
    for
      (session, folder) <- place(key)
      to                <- session.folders.iterator.find(_.id == target.folder)
      if target.account == session.id && to.id != folder.id
    do
      session.move(folder, Seq(key.id), to)
      gone(key)

  def archive(key: MessageKey): Unit = archiveOf(key).foreach(f => move(key, FolderKey(key.folder.account, f.id)))

  /** Into the trash; in the trash for good. */
  def delete(key: MessageKey): Unit = place(key).foreach { (session, folder) =>
    session.delete(folder, Seq(key.id))
    gone(key)
  }

  private def flag(key: MessageKey, flag: SystemFlag, on: Boolean): Unit = place(key).foreach { (session, folder) =>
    val bits = Flags(flag.bit, Set.empty)
    session.setFlags(folder, Seq(key.id), if on then bits else Flags.empty, if on then Flags.empty else bits)
  }

  /** The list closes an open message that leaves it; one it does not show closes here. */
  private def gone(key: MessageKey): Unit =
    if navigation.message.get.contains(key) && !list.rows.iterator.exists(_.key == key) then navigation.message.set(None)

  private def archiveOf(key: MessageKey): Option[RemoteFolder] =
    accounts.session(key.folder.account).flatMap(_.folders.iterator.find(_.role == FolderRole.Archive)).filter(_.id != key.folder.folder)

  private def inDrafts(key: MessageKey): Boolean = place(key).exists(_._2.role == FolderRole.Drafts)

  private def place(key: MessageKey): Option[(AccountSession, RemoteFolder)] =
    accounts.session(key.folder.account).flatMap(s => s.folders.iterator.find(_.id == key.folder.folder).map(s -> _))

object MessageCommands:
  /** Folders that are a view of the server over others, and the one of messages still being written. */
  private val NoTarget = Set(FolderRole.All, FolderRole.Flagged, FolderRole.Drafts)
