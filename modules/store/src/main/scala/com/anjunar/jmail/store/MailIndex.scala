package com.anjunar.jmail.store

import java.util.UUID

import com.anjunar.jmail.domain.{Address, Flags, MailError, MailException, SystemFlag}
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
    size: Long,
    /** The store's id of the entry's folder: in a list over several folders, where the row belongs. */
    folder: String = "",
    /** The messages of its conversation the store holds (10.8); 1 where the query does not ask. */
    thread: Int = 1)

/** A message of a conversation, with the folder it lies in (by the server's key and role) and its content. */
final case class ConversationItem(entry: ListEntry, folder: String, role: String, content: String)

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

  /** The server's listing of an account's folders: each folder made or brought up to date; a folder the server no
    * longer lists keeps its entries, but leaves the tree (its removal is an operation of phase 2).
    */
  def list(account: String, folders: Seq[RemoteFolder])(using w: Writing): Unit =
    given s: Session = w.session
    val a     = accountOf(account)
    val owner = a.id.get.toString
    val known = s.rows(sql"select id, remote_id from folder where account_id = $owner")
      .map(r => text(r, "remote_id") -> text(r, "id")).toMap
    val wanted = folders.distinctBy(_.id)
    for remote <- wanted do
      val json = EnvelopeJson.folder(remote)
      val stored = known.get(remote.id).map(id => s.get[Folder](UUID.fromString(id)))
      val f = stored.getOrElse {
        val fresh = Folder()
        fresh.account.set(Ref.of(a))
        fresh.remoteId.set(remote.id)
        fresh
      }
      val path = remote.path.mkString("/")
      val role = remote.role.toString
      if stored.isEmpty || !f.listing.get.contains(json) || f.path.get != path || f.role.get != role then
        f.path.set(path)
        f.role.set(role)
        f.listing.set(Some(json))
        val _ = s.save(f)
    val listed = wanted.map(_.id).toSet
    val gone   = known.keys.filterNot(listed).toVector
    if gone.nonEmpty then
      val ids = Json.Arr(gone.map(Json.Str(_))).render
      val _ = s.rows(sql"update folder set listing = null where account_id = $owner and remote_id in (select value from json_each($ids))")

  /** The folders of an account as the server last listed them, for the tree without a network. */
  def listed(account: String)(using s: Session): Vector[RemoteFolder] =
    s.rows(sql"select f.listing from folder f join account a on a.id = f.account_id where a.key = $account and f.listing is not null")
      .map(r => text(r, "listing")).filter(_.nonEmpty).map(EnvelopeJson.readFolder).toVector

  /** Removes an account with its folders, messages, queued operations and outbox. Drafts being written stay: they are
    * the user's, and another account can send them. Returns the blobs nothing refers to any more, for `MailStore.drop`.
    */
  def dropAccount(key: String)(using w: Writing): Vector[String] =
    given s: Session = w.session
    val _ = s.rows(sql"delete from outbox where account = $key")
    dropMailbox(key)

  /** The same without the outbox, for an account that now stands for another mailbox: the server's ids of the old one
    * mean other messages there.
    */
  def dropMailbox(key: String)(using w: Writing): Vector[String] =
    given s: Session = w.session
    val _ = s.rows(sql"delete from operation where account = $key")
    s.rows(sql"select id from account where key = $key").headOption.map(r => text(r, "id")).fold(Vector.empty) { owner =>
      val blobs = s.rows(sql"select distinct p.blob from part p join content c on c.id = p.content_id where c.account_id = $owner and p.blob is not null")
        .map(r => text(r, "blob")).filter(_.nonEmpty).toVector
      val _ = s.rows(sql"delete from content_fts where rowid in (select fts_row from content where account_id = $owner)")
      val _ = s.rows(sql"delete from entry where folder_id in (select id from folder where account_id = $owner)")
      val _ = s.rows(sql"delete from part where content_id in (select id from content where account_id = $owner)")
      val _ = s.rows(sql"delete from content where account_id = $owner")
      val _ = s.rows(sql"delete from folder where account_id = $owner")
      val _ = s.rows(sql"delete from account where id = $owner")
      val list   = Json.Arr(blobs.map(Json.Str(_))).render
      val shared = s.rows(sql"select distinct blob from part where blob in (select value from json_each($list))").map(r => text(r, "blob")).toSet
      val drafts = LocalDrafts.all.flatMap(_.files).map(_.hash).toSet
      blobs.filterNot(h => shared(h) || drafts(h))
    }

  private[store] def accountOf(key: String)(using s: Session): Account =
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

  /** Applies one step of a folder's sync and its token (10.4). Returns the envelopes the store did not hold yet, each
    * with the id of its new entry.
    */
  def apply(folder: String, changes: FolderChanges)(using w: Writing): Vector[(RemoteEnvelope, String)] =
    given s: Session = w.session
    val f = s.get[Folder](UUID.fromString(folder))
    if changes.reset then
      // The UIDs of the queued operations mean other messages now (10.3): they go, with their local effects.
      Operations.dropFolder(folder)
      val _ = s.rows(sql"delete from entry where folder_id = $folder")
    if changes.destroyed.nonEmpty then
      val gone = Json.Arr(changes.destroyed.map(id => Json.Str(id.value)).toVector).render
      val _ = s.rows(sql"delete from entry where folder_id = $folder and remote_id in (select value from json_each($gone))")
    for change <- changes.updated do
      val _ = s.rows(sql"update entry set flags = ${change.flags.system}, keywords = ${EnvelopeJson.flagsJson(change.flags)}, version = version + 1 where folder_id = $folder and remote_id = ${change.id.value} and pending = 0")
    val added = insert(f, changes.envelopes)
    f.syncToken.set(Some(changes.next.value))
    f.more.set(changes.more || (f.more.get && changes.envelopes.nonEmpty))
    val _ = s.save(f)
    w.touched(folder)
    added

  /** Messages the server found for a search (10.8), outside what the sync brought so far: into the folder, without
    * touching its token; the sync later meets them as known.
    */
  def found(folder: String, envelopes: Seq[RemoteEnvelope])(using w: Writing): Unit =
    given s: Session = w.session
    if envelopes.nonEmpty then
      val _ = insert(s.get[Folder](UUID.fromString(folder)), envelopes)
      w.touched(folder)

  /** The store's ids of a folder's entries by the server's ids, for those the store holds. */
  def entryIds(folder: String, remoteIds: Seq[RemoteId])(using s: Session): Map[RemoteId, String] =
    val list = Json.Arr(remoteIds.map(id => Json.Str(id.value)).toVector).render
    s.rows(sql"select id, remote_id from entry where folder_id = $folder and hidden = 0 and remote_id in (select value from json_each($list))")
      .map(r => RemoteId(text(r, "remote_id")) -> text(r, "id")).toMap

  private def insert(f: Folder, envelopes: Seq[RemoteEnvelope])(using s: Session): Vector[(RemoteEnvelope, String)] =
    if envelopes.isEmpty then Vector.empty
    else
      val known = existing(f.id.get.toString, envelopes.map(_.id))
      val fresh = envelopes.filterNot(e => known(e.id.value)).distinctBy(_.id.value)
      if fresh.isEmpty then Vector.empty
      else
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
        fresh.zip(contents).foreach((e, c) => converse(e, c.id.get.toString))
        fresh.zip(entries).map((e, entry) => e -> entry.id.get.toString).toVector

  /** The conversation of a new content (10.8): the server's thread id where there is one; else the conversation of a
    * message it refers to, if the store holds one; else the first of its references, the message it answers, or its
    * own Message-ID, so that a reply arriving before its parent still meets it.
    */
  private def converse(e: RemoteEnvelope, content: String)(using s: Session): Unit =
    val thread = e.threadId.filter(_.nonEmpty).fold("")("t:" + _)
    val refs   = Json.Arr((e.references ++ e.inReplyTo).distinct.map(Json.Str(_)).toVector).render
    val root   = e.references.headOption.orElse(e.inReplyTo).orElse(e.messageId).filter(_.nonEmpty).fold("c:" + content)("m:" + _)
    val _ = s.rows(sql"update content set conversation = coalesce(nullif($thread, ''), (select c2.conversation from content c2 where c2.account_id = content.account_id and c2.id <> content.id and c2.conversation is not null and c2.message_id in (select value from json_each($refs)) limit 1), $root) where id = $content")

  /** The messages of an entry's conversation in its account, oldest first, each once (its first entry, the inbox
    * before other folders), with the folder it lies in.
    */
  def conversation(entry: String)(using s: Session): Vector[ConversationItem] =
    s.rows(sql"select e.id, e.folder_id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size, f.remote_id as folder_remote, f.role as folder_role, e.content_id from entry x join content cx on cx.id = x.content_id join content c on c.account_id = cx.account_id and c.conversation = cx.conversation join entry e on e.content_id = c.id join folder f on f.id = e.folder_id where x.id = $entry and e.hidden = 0 and (e.flags & 8) = 0 order by e.date, c.id, (f.role = 'Inbox') desc, e.id")
      .map(r => ConversationItem(listEntry(r), text(r, "folder_remote"), text(r, "folder_role"), text(r, "content_id")))
      .distinctBy(_.content)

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
    s.rows(sql"select e.id, e.folder_id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size, (select count(*) from content t where t.account_id = c.account_id and t.conversation = c.conversation) as thread from entry e join content c on c.id = e.content_id where e.folder_id = $folder and e.hidden = 0 and (e.flags & 8) = 0 order by e.date desc, e.id desc limit cast($limit as integer)")
      .map(listEntry)

  /** The newest `limit` entries of several folders together, in list order: the unified inbox (12.4). */
  def top(folders: Seq[String], limit: Int)(using s: Session): Vector[ListEntry] =
    if folders.size == 1 then top(folders.head, limit)
    else
      val list = Json.Arr(folders.map(Json.Str(_)).toVector).render
      s.rows(sql"select e.id, e.folder_id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size, (select count(*) from content t where t.account_id = c.account_id and t.conversation = c.conversation) as thread from entry e join content c on c.id = e.content_id where e.folder_id in (select value from json_each($list)) and e.hidden = 0 and (e.flags & 8) = 0 order by e.date desc, e.id desc limit cast($limit as integer)")
        .map(listEntry)

  def count(folders: Seq[String])(using s: Session): Long = folders.map(count).sum

  /** Every entry id of a folder in list order, from the index alone. */
  def ids(folder: String)(using s: Session): Vector[String] =
    s.rows(sql"select id from entry where folder_id = $folder and hidden = 0 and (flags & 8) = 0 order by date desc, id desc").map(r => text(r, "id"))

  def count(folder: String)(using s: Session): Long =
    s.rows(sql"select count(*) as n from entry where folder_id = $folder and hidden = 0 and (flags & 8) = 0").headOption.map(r => number(r, "n")).getOrElse(0L)

  /** The unread messages of the folders; what is on its way out, deleted or a draft does not count. */
  def unread(folders: Seq[String])(using s: Session): Long =
    val list = Json.Arr(folders.map(Json.Str(_)).toVector).render
    val not  = SystemFlag.Seen.bit | SystemFlag.Deleted.bit | SystemFlag.Draft.bit
    s.rows(sql"select count(*) as n from entry where folder_id in (select value from json_each($list)) and hidden = 0 and (flags & cast($not as integer)) = 0")
      .headOption.map(r => number(r, "n")).getOrElse(0L)

  /** The rows of the given entries, in the order asked. */
  def rows(ids: Seq[String])(using s: Session): Vector[ListEntry] =
    val list  = Json.Arr(ids.map(Json.Str(_)).toVector).render
    val found = s.rows(sql"select e.id, e.folder_id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size from entry e join content c on c.id = e.content_id where e.id in (select value from json_each($list))")
      .map(listEntry).map(r => r.id -> r).toMap
    ids.toVector.flatMap(found.get)

  /** The envelope behind an entry, with its flags as the store has them now. */
  def envelope(entry: String)(using s: Session): Option[RemoteEnvelope] =
    s.rows(sql"select e.remote_id, e.flags, e.keywords, c.envelope from entry e join content c on c.id = e.content_id where e.id = $entry")
      .headOption.map { r =>
        val e = EnvelopeJson.read(text(r, "envelope"))
        e.copy(id = RemoteId(text(r, "remote_id")), flags = Flags(number(r, "flags").toInt, EnvelopeJson.keywords(text(r, "keywords"))))
      }

  // --- content (9.4) -------------------------------------------------------------------------------------------------

  /** The hash of a part's bytes in the blob store, if they were loaded; by the server's keys, as the reading pane asks. */
  def partBlob(account: String, folder: String, message: String, part: String)(using s: Session): Option[String] =
    s.rows(sql"select p.blob from part p join entry e on e.content_id = p.content_id join folder f on f.id = e.folder_id join account a on a.id = f.account_id where a.key = $account and f.remote_id = $folder and e.remote_id = $message and p.path = $part and p.blob is not null")
      .headOption.map(r => text(r, "blob")).filter(_.nonEmpty)

  /** Whether the store knows this part of this message: only then are its bytes worth keeping. */
  def knowsPart(account: String, folder: String, message: String, part: String)(using s: Session): Boolean =
    s.rows(sql"select p.path from part p join entry e on e.content_id = p.content_id join folder f on f.id = e.folder_id join account a on a.id = f.account_id where a.key = $account and f.remote_id = $folder and e.remote_id = $message and p.path = $part limit 1")
      .nonEmpty

  /** Notes that a part's bytes lie in the blob store under `hash`; false when the store knows no such part. */
  def keepPart(account: String, folder: String, message: String, part: String, hash: String)(using w: Writing): Boolean =
    given s: Session = w.session
    val owners = s.rows(sql"select e.content_id from entry e join folder f on f.id = e.folder_id join account a on a.id = f.account_id where a.key = $account and f.remote_id = $folder and e.remote_id = $message")
      .map(r => text(r, "content_id"))
    owners.nonEmpty && {
      val ids = Json.Arr(owners.map(Json.Str(_)).toVector).render
      val _ = s.rows(sql"update part set blob = $hash where path = $part and content_id in (select value from json_each($ids))")
      partBlobOf(owners.head, part).contains(hash)
    }

  private def partBlobOf(content: String, part: String)(using s: Session): Option[String] =
    s.rows(sql"select blob from part where content_id = $content and path = $part").headOption.map(r => text(r, "blob")).filter(_.nonEmpty)

  // --- full text (9.5) ----------------------------------------------------------------------------------------------

  /** The newest `limit` entries of a folder whose content matches `query` (FTS5 syntax), newest first by arrival. */
  def search(folders: Seq[String], query: String, limit: Int)(using s: Session): Vector[ListEntry] =
    val list = Json.Arr(folders.map(Json.Str(_)).toVector).render
    s.rows(sql"select e.id, e.folder_id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size from (select rowid as r from content_fts where content_fts match $query) h join content c on c.fts_row = h.r join entry e on e.content_id = c.id where e.folder_id in (select value from json_each($list)) and e.hidden = 0 and (e.flags & 8) = 0 order by e.date desc, e.id desc limit cast($limit as integer)")
      .map(listEntry)

  /** What the user typed as an FTS5 query: every word as a prefix, all of them required; None without a word. */
  def ftsQuery(text: String): Option[String] =
    val words = text.split("\\s+").iterator.map(_.trim).filter(_.nonEmpty).map(w => "\"" + w.replace("\"", "\"\"") + "\"*").toVector
    Option.when(words.nonEmpty)(words.mkString(" "))

  def search(folder: String, query: String, limit: Int)(using s: Session): Vector[ListEntry] =
    s.rows(sql"select e.id, e.folder_id, e.remote_id, e.flags, e.date, c.subject, c.sender, c.has_attachment, c.size from (select rowid as r from content_fts where content_fts match $query order by rowid desc) h join content c on c.fts_row = h.r join entry e on e.content_id = c.id where e.folder_id = $folder and e.hidden = 0 and (e.flags & 8) = 0 limit cast($limit as integer)")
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
      size = number(r, "size"),
      folder = text(r, "folder_id"),
      thread = number(r, "thread").toInt max 1)

  private[store] def text(r: Json.Obj, name: String): String = r.get(name) match
    case Some(Json.Str(v)) => v
    case Some(n: Json.Num) => n.lexeme
    case _                 => ""

  private[store] def number(r: Json.Obj, name: String): Long = r.get(name) match
    case Some(n: Json.Num) => n.toBigDecimal.toLong
    case Some(Json.Str(v)) => v.toLongOption.getOrElse(0L)
    case _                 => 0L

/** Which leaves of a structure are files (10.3); the same rule as the reading pane's, without its choice of text. */
object Structure:
  def hasAttachment(root: RemotePart): Boolean =
    root.walk.exists(p => p.children.isEmpty && (p.disposition.exists(_.equalsIgnoreCase("attachment")) || p.filename.isDefined && !p.mimeType.toLowerCase.startsWith("text/")))
