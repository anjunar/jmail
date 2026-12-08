package com.anjunar.jmail.store

import java.util.UUID

import com.anjunar.jmail.domain.{Address, Flags, MailError, MailException}
import com.anjunar.jmail.spi.{RemoteEnvelope, RemoteFlagChange, RemoteFolder, RemoteId, RemotePart, SyncToken}
import com.anjunar.jmail.store.model.{Account, Content, Entry, Folder, Part}
import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.orm.{Ref, Session, sql}

/** A row of the message list as the store holds it (12.4). */
final case class ListEntry(
    id: String,
    remoteId: String,
    flags: Int,
    date: Long,
    subject: String,
    from: Seq[Address],
    attachment: Boolean,
    size: Long)

/** One step of a folder's sync as the core applies it (10.3, 10.4): new envelopes, changed flags, removed entries and the
  * token that stands for them, all in one transaction.
  */
final case class FolderChanges(
    envelopes: Seq[RemoteEnvelope],
    updated: Seq[RemoteFlagChange],
    destroyed: Seq[RemoteId],
    next: SyncToken,
    more: Boolean,
    reset: Boolean)

/** The store's questions and changes in the terms of mail (9, 12.4). The list goes past the ORM through `Session.rows`
  * on the index `entry_list`; everything else is aggregates.
  */
object MailIndex:
  // --- accounts and folders -----------------------------------------------------------------------------------------

  /** The store's id of a folder, made on first sight. */
  def folder(account: String, remote: RemoteFolder)(using w: Writing): String =
    given Session = w.session
    val a = accountOf(account)
    findFolder(a.id.get.toString, remote.id).map(_.id.get.toString).getOrElse {
      val f = Folder()
      f.account.set(Ref.of(a))
      f.remoteId.set(remote.id)
      f.path.set(remote.path.mkString("/"))
      f.role.set(remote.role.toString)
      val _ = summon[Session].save(f)
      f.id.get.toString
    }

  /** The folder's id if the store knows it. */
  def folderId(account: String, remote: RemoteFolder)(using s: Session): Option[String] =
    s.rows(sql"select f.id from folder f join account a on a.id = f.account_id where a.key = $account and f.remote_id = ${remote.id}")
      .headOption.map(r => text(r, "id"))

  /** How far the sync of a folder got, and whether older messages remain on the server. */
  def syncState(folder: String)(using s: Session): (Option[SyncToken], Boolean) =
    val f = s.get[Folder](UUID.fromString(folder))
    (f.syncToken.get.map(SyncToken(_)), f.more.get)

  private def accountOf(key: String)(using s: Session): Account =
    s.rows(sql"select id from account where key = $key").headOption match
      case Some(r) => s.get[Account](UUID.fromString(text(r, "id")))
      case None =>
        val a = Account()
        a.key.set(key)
        val _ = s.save(a)
        a

  private def findFolder(account: String, remoteId: String)(using s: Session): Option[Folder] =
    s.rows(sql"select id from folder where account_id = $account and remote_id = $remoteId").headOption
      .map(r => s.get[Folder](UUID.fromString(text(r, "id"))))

  // --- sync ---------------------------------------------------------------------------------------------------------

  /** Applies one step of a folder's sync and its token (10.4). */
  def apply(folder: String, changes: FolderChanges)(using w: Writing): Unit =
    given s: Session = w.session
    val f = s.get[Folder](UUID.fromString(folder))
    if changes.reset then
      val _ = s.rows(sql"delete from entry where folder_id = $folder")
    if changes.destroyed.nonEmpty then
      val gone = Json.Arr(changes.destroyed.map(id => Json.Str(id.value)).toVector).render
      val _ = s.rows(sql"delete from entry where folder_id = $folder and remote_id in (select value from json_each($gone))")
    for change <- changes.updated do
      val _ = s.rows(sql"update entry set flags = ${change.flags.system}, keywords = ${EnvelopeJson.flagsJson(change.flags)}, version = version + 1 where folder_id = $folder and remote_id = ${change.id.value}")
    if changes.envelopes.nonEmpty then
      val known = existing(folder, changes.envelopes.map(_.id))
      val fresh = changes.envelopes.filterNot(e => known(e.id.value)).distinctBy(_.id.value)
      if fresh.nonEmpty then
        var row = nextFtsRow()
        val account = f.account.get
        val contents = fresh.map { e =>
          row += 1
          content(account, e, row)
        }
        val _ = s.saveAll(contents)
        val entries = fresh.zip(contents).map { (e, c) =>
          val entry = Entry()
          entry.folder.set(Ref.of(f))
          entry.content.set(Ref.of(c))
          entry.remoteId.set(e.id.value)
          entry.flags.set(e.flags.system)
          entry.keywords.set(EnvelopeJson.flagsJson(e.flags))
          entry.date.set(listDate(e))
          entry
        }
        val _ = s.saveAll(entries)
        index(fresh.zip(contents))
    f.syncToken.set(Some(changes.next.value))
    f.more.set(changes.more || (f.more.get && changes.envelopes.nonEmpty))
    val _ = s.save(f)
    w.touched(folder)

  /** Flags of entries the user changed here, before the server confirms (10.5). */
  def setFlags(folder: String, ids: Seq[String], flags: Flags)(using w: Writing): Unit =
    given s: Session = w.session
    val list = Json.Arr(ids.map(Json.Str(_)).toVector).render
    val _ = s.rows(sql"update entry set flags = ${flags.system}, keywords = ${EnvelopeJson.flagsJson(flags)}, version = version + 1 where folder_id = $folder and id in (select value from json_each($list))")
    w.touched(folder)

  private def existing(folder: String, ids: Seq[RemoteId])(using s: Session): Set[String] =
    val list = Json.Arr(ids.map(id => Json.Str(id.value)).toVector).render
    s.rows(sql"select remote_id from entry where folder_id = $folder and remote_id in (select value from json_each($list))")
      .map(r => text(r, "remote_id")).toSet

  private def nextFtsRow()(using s: Session): Long =
    s.rows(sql"select coalesce(max(fts_row), 0) as n from content").headOption.map(r => number(r, "n")).getOrElse(0L)

  private def content(account: Ref[Account], e: RemoteEnvelope, row: Long): Content =
    val c = Content()
    c.account.set(account)
    c.remoteId.set(e.contentId)
    c.messageId.set(e.messageId)
    c.date.set(listDate(e))
    c.size.set(e.size)
    c.subject.set(e.subject)
    c.sender.set(EnvelopeJson.addresses(e.from))
    c.hasAttachment.set(e.structure.exists(Structure.hasAttachment))
    c.envelope.set(EnvelopeJson.write(e))
    c.ftsRow.set(row)
    e.structure.foreach(root =>
      root.walk.filter(_.children.isEmpty).foreach { leaf =>
        val p = Part()
        p.path.set(leaf.path.value)
        p.mimeType.set(leaf.mimeType)
        p.size.set(leaf.size)
        p.name.set(leaf.filename)
        p.mimeId.set(leaf.id)
        p.disposition.set(leaf.disposition)
        c.parts.add(p)
      })
    c

  /** Subject, people and the names of attachments into the full-text index; the text follows with the content (9.5). */
  private def index(added: Seq[(RemoteEnvelope, Content)])(using s: Session): Unit =
    val rows = Json.Arr(added.map { (e, c) =>
      val people = (e.from ++ e.to ++ e.cc).map(a => a.name.fold(a.mailbox)(n => s"$n ${a.mailbox}")).mkString(" ")
      val files  = e.structure.toSeq.flatMap(_.walk).flatMap(_.filename).mkString(" ")
      Json.Arr.of(Json.Num(c.ftsRow.get), Json.Str(e.subject), Json.Str(people), Json.Str(files))
    }.toVector).render
    val _ = s.rows(sql"insert into content_fts (rowid, subject, participants, attachments) select value ->> 0, value ->> 1, value ->> 2, value ->> 3 from json_each($rows)")

  /** The date of the list: the header's, the arrival where it is missing (10.3). */
  private def listDate(e: RemoteEnvelope): Long =
    if e.date.epochMillis != 0 then e.date.epochMillis else e.received.epochMillis

  // --- the list (12.4) ----------------------------------------------------------------------------------------------

  /** The newest `limit` entries of a folder, in list order. */
  def top(folder: String, limit: Int)(using s: Session): Vector[ListEntry] =
    s.rows(sql"select e.id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size from entry e join content c on c.id = e.content_id where e.folder_id = $folder order by e.date desc, e.id desc limit cast($limit as integer)")
      .map(listEntry)

  /** Every entry id of a folder in list order, from the index alone. */
  def ids(folder: String)(using s: Session): Vector[String] =
    s.rows(sql"select id from entry where folder_id = $folder order by date desc, id desc").map(r => text(r, "id"))

  def count(folder: String)(using s: Session): Long =
    s.rows(sql"select count(*) as n from entry where folder_id = $folder").headOption.map(r => number(r, "n")).getOrElse(0L)

  /** The rows of the given entries, in the order asked. */
  def rows(ids: Seq[String])(using s: Session): Vector[ListEntry] =
    val list  = Json.Arr(ids.map(Json.Str(_)).toVector).render
    val found = s.rows(sql"select e.id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size from entry e join content c on c.id = e.content_id where e.id in (select value from json_each($list))")
      .map(listEntry).map(r => r.id -> r).toMap
    ids.toVector.flatMap(found.get)

  /** The envelope behind an entry, with its flags as the store has them now. */
  def envelope(entry: String)(using s: Session): Option[RemoteEnvelope] =
    s.rows(sql"select e.flags, e.keywords, c.envelope from entry e join content c on c.id = e.content_id where e.id = $entry")
      .headOption.map { r =>
        val e = EnvelopeJson.read(text(r, "envelope"))
        e.copy(flags = Flags(number(r, "flags").toInt, EnvelopeJson.keywords(text(r, "keywords"))))
      }

  // --- full text (9.5) ----------------------------------------------------------------------------------------------

  /** The newest `limit` entries of a folder whose content matches `query` (FTS5 syntax), newest first by arrival. */
  def search(folder: String, query: String, limit: Int)(using s: Session): Vector[ListEntry] =
    s.rows(sql"select e.id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size from (select rowid as r from content_fts where content_fts match $query order by rowid desc) h join content c on c.fts_row = h.r join entry e on e.content_id = c.id where e.folder_id = $folder limit cast($limit as integer)")
      .map(listEntry)

  // --- rows -----------------------------------------------------------------------------------------------------------

  private def listEntry(r: Json.Obj): ListEntry =
    ListEntry(
      id = text(r, "id"),
      remoteId = text(r, "remote_id"),
      flags = number(r, "flags").toInt,
      date = number(r, "date"),
      subject = text(r, "subject"),
      from = EnvelopeJson.readAddresses(text(r, "sender")),
      attachment = number(r, "has_attachment") != 0,
      size = number(r, "size"))

  private def text(r: Json.Obj, name: String): String = r.get(name) match
    case Some(Json.Str(v)) => v
    case Some(n: Json.Num) => n.lexeme
    case _                 => ""

  private def number(r: Json.Obj, name: String): Long = r.get(name) match
    case Some(n: Json.Num) => n.toBigDecimal.toLong
    case Some(Json.Str(v)) => v.toLongOption.getOrElse(0L)
    case _                 => 0L

/** Which leaves of a structure are files (10.3); the same rule as the reading pane's, without its choice of text. */
object Structure:
  def hasAttachment(root: RemotePart): Boolean =
    root.walk.exists(p => p.children.isEmpty && (p.disposition.exists(_.equalsIgnoreCase("attachment")) || p.filename.isDefined && !p.mimeType.toLowerCase.startsWith("text/")))
