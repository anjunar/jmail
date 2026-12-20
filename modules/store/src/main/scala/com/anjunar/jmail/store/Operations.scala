package com.anjunar.jmail.store

import java.util.UUID

import com.anjunar.jmail.domain.{Flags, FolderRole}
import com.anjunar.jmail.spi.{RemoteFolder, RemoteId}
import com.anjunar.jmail.store.model.{Entry, Folder}
import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.orm.{Ref, Session, sql}

import MailIndex.{number, text}

enum OperationKind(val key: String):
  case SetFlags extends OperationKind("flags")
  case Move     extends OperationKind("move")
  case Destroy  extends OperationKind("destroy")

object OperationKind:
  def of(key: String): Option[OperationKind] = values.find(_.key == key)

/** One STORE's worth of a flag operation: the messages that get the same flags added and removed. */
final case class FlagStep(ids: Seq[RemoteId], add: Flags, remove: Flags)

/** An operation taken from the queue, in the terms of the backend: the folders as the server lists them, the server's
  * ids. `steps` for a flag operation, `ids` for a move or a delete.
  */
final case class QueuedOperation(
    id: Long,
    kind: OperationKind,
    folder: RemoteFolder,
    target: Option[RemoteFolder],
    steps: Seq[FlagStep],
    ids: Seq[RemoteId])

/** The queue of operations (10.5) and its overlay on the entries. A command changes the local store and queues its
  * operation in one transaction, so the list shows the result at once, with or without a network:
  *
  *  - **flags**: one queued operation per folder collects every entry with the flags it had on the server (`base`) and
  *    the flags it shall have (`target`); a change back to the base drops the entry, so "read, then unread" sends
  *    nothing. While an entry is in an open flag operation (`entry.pending`), the sync leaves its flags alone.
  *  - **move**: the entries leave the list of their folder (`entry.hidden`) and appear in the target as copies with a
  *    provisional id (`~…`). When the server reports the new ids, the copies take them; else they go and the sync
  *    of the target brings them. Moving a copy whose move has not started yet changes that move; moving it back home
  *    cancels it.
  *  - **destroy**: the entries leave the list; when the server confirms, they go.
  *
  * A refused operation is taken back locally; the caller tells the user (10.5). Every function runs in a write.
  */
object Operations:
  final val Queued   = 0
  final val InFlight = 1

  /** Provisional ids of copies made by a move that has not reached the server. */
  def provisional(remoteId: String): Boolean = remoteId.startsWith("~")

  private final case class Row(id: String, remoteId: String, flags: Flags, hidden: Boolean)
  private final case class Op(id: Long, account: String, kind: OperationKind, folder: String, state: Int, payload: Json.Obj):
    def entries: Vector[Json.Obj] = payload.get("entries") match
      case Some(Json.Arr(vs)) => vs.collect { case o: Json.Obj => o }
      case _                  => Vector.empty
    def to: String = str(payload, "to")

  // --- commands -----------------------------------------------------------------------------------------------------

  /** Adds and removes flags on entries of a folder (store ids); the number of entries that changed. */
  def setFlags(folder: String, entries: Seq[String], add: Flags, remove: Flags)(using w: Writing): Int =
    given Session = w.session
    val account = accountOf(folder)
    val rows    = entryRows(folder, entries).filterNot(_.hidden)
    val op      = queued(account, OperationKind.SetFlags, folder)
    var known   = op.fold(Map.empty[String, Json.Obj])(o => o.entries.map(e => str(e, "entry") -> e).toMap)
    var changed = 0
    for r <- rows do
      val target = Flags((r.flags.system | add.system) & ~remove.system, (r.flags.keywords ++ add.keywords) -- remove.keywords)
      if target != r.flags then
        changed += 1
        setEntryFlags(r.id, target)
        // A provisional copy carries its flags with its move (see `done`).
        if !provisional(r.remoteId) then
          val base = known.get(r.id).map(e => flagsOf(e.get("base"))).getOrElse(r.flags)
          known = known.updated(r.id, Json.Obj(
            "entry" -> Json.Str(r.id), "uid" -> Json.Str(r.remoteId), "base" -> flagsJson(base), "target" -> flagsJson(target)))
    val open = known.values.filter(e => flagsOf(e.get("base")) != flagsOf(e.get("target"))).toVector.sortBy(str(_, "entry"))
    write(op, account, OperationKind.SetFlags, folder, Json.Obj("entries" -> Json.Arr(open)))
    refreshPending(rows.map(_.id))
    if changed > 0 then w.touched(folder)
    changed

  /** Moves entries of a folder into another (store ids); the number of entries that moved. */
  def move(folder: String, entries: Seq[String], target: String)(using w: Writing): Int =
    given Session = w.session
    if folder == target then 0
    else
      val account = accountOf(folder)
      val rows    = entryRows(folder, entries).filterNot(_.hidden)
      val (copies, real) = rows.partition(r => provisional(r.remoteId))
      if real.nonEmpty then
        hide(real.map(_.id), hidden = true)
        val moved = real.map { r =>
          Json.Obj("entry" -> Json.Str(r.id), "uid" -> Json.Str(r.remoteId), "copy" -> Json.Str(copyInto(r.id, target)),
            "flags" -> flagsJson(r.flags))
        }
        insert(account, OperationKind.Move, folder, Json.Obj("to" -> Json.Str(target), "entries" -> Json.Arr(moved.toVector)))
      val rerouted = copies.count(c => reroute(account, c.id, target))
      w.touched(folder)
      w.touched(target)
      real.size + rerouted

  /** Removes entries of a folder for good (store ids); the number of entries. */
  def destroy(folder: String, entries: Seq[String])(using w: Writing): Int =
    given Session = w.session
    val account = accountOf(folder)
    val rows    = entryRows(folder, entries).filterNot(_.hidden)
    val (copies, real) = rows.partition(r => provisional(r.remoteId))
    if real.nonEmpty then
      hide(real.map(_.id), hidden = true)
      insert(account, OperationKind.Destroy, folder,
        Json.Obj("entries" -> Json.Arr(real.map(r => Json.Obj("entry" -> Json.Str(r.id), "uid" -> Json.Str(r.remoteId))).toVector)))
    // A copy whose move has not started: the move becomes a delete in its source.
    val undone = copies.count { c =>
      movesOf(c.id).filter(_._1.state == Queued) match
        case Some((op, e)) =>
          dropFromMove(op, c.id)
          deleteEntries(Seq(c.id))
          insert(account, OperationKind.Destroy, op.folder,
            Json.Obj("entries" -> Json.Arr(Vector(Json.Obj("entry" -> e.get("entry").get, "uid" -> e.get("uid").get)))))
          true
        case _ => false
    }
    w.touched(folder)
    real.size + undone

  // --- the queue ----------------------------------------------------------------------------------------------------

  /** Operations of an account left in flight by an earlier run go back into the queue: each is safe to repeat. */
  def recover(account: String)(using w: Writing): Unit =
    given Session = w.session
    val _ = summon[Session].rows(sql"update operation set state = 0 where account = $account and state = 1")

  /** The oldest queued operation of an account, now in flight; None when the queue is empty. */
  def next(account: String)(using w: Writing): Option[QueuedOperation] =
    given Session = w.session
    var found  = Option.empty[QueuedOperation]
    var search = true
    while search do
      summon[Session].rows(sql"select id from operation where account = $account and state = 0 order by id limit 1")
        .headOption.map(r => number(r, "id")).flatMap(id => load(id)) match
        case None => search = false
        case Some(op) =>
          val _ = summon[Session].rows(sql"update operation set state = 1 where id = ${op.id}")
          queuedOf(op) match
            case Some(q) =>
              found = Some(q)
              search = false
            case None => remove(op) // its folder is gone: nothing to carry
    found

  /** Back into the queue after a failure of the connection. */
  def retry(id: Long)(using w: Writing): Unit =
    given Session = w.session
    val _ = summon[Session].rows(sql"update operation set state = 0, attempts = attempts + 1 where id = $id")

  /** The server did it; `newIds` of a move in the order of its entries (empty where unknown). */
  def done(id: Long, newIds: Seq[RemoteId])(using w: Writing): Unit =
    given Session = w.session
    load(id).foreach { op =>
      remove(op)
      op.kind match
        case OperationKind.SetFlags =>
          refreshPending(op.entries.map(str(_, "entry")))
        case OperationKind.Destroy =>
          deleteEntries(op.entries.map(str(_, "entry")))
          w.touched(op.folder)
        case OperationKind.Move =>
          deleteEntries(op.entries.map(str(_, "entry")))
          op.entries.zipWithIndex.foreach { (e, i) =>
            val copy = str(e, "copy")
            newIds.lift(i).map(_.value).filter(_.nonEmpty) match
              case Some(uid) if !exists(op.to, uid) =>
                val _ = summon[Session].rows(sql"update entry set remote_id = $uid where id = $copy")
                // Flags changed on the copy while it moved go to the server now.
                entryRows(op.to, Seq(copy)).headOption.foreach { r =>
                  val before = flagsOf(e.get("flags"))
                  if r.flags != before then
                    setEntryFlags(copy, before)
                    val _ = setFlags(op.to, Seq(copy), Flags(r.flags.system & ~before.system, r.flags.keywords -- before.keywords),
                      Flags(before.system & ~r.flags.system, before.keywords -- r.flags.keywords))
                }
              case _ => deleteEntries(Seq(copy))
          }
          w.touched(op.folder)
          w.touched(op.to)
    }

  /** The server refused it for good: its local effect is taken back. The kind and the number of entries, for the user. */
  def failed(id: Long)(using w: Writing): Option[(OperationKind, Int)] =
    given Session = w.session
    load(id).map { op =>
      remove(op)
      val entries = op.entries
      op.kind match
        case OperationKind.SetFlags =>
          entries.foreach(e => restore(op.folder, str(e, "entry"), flagsOf(e.get("base"))))
          refreshPending(entries.map(str(_, "entry")))
        case OperationKind.Destroy =>
          hide(entries.map(str(_, "entry")), hidden = false)
        case OperationKind.Move =>
          hide(entries.map(str(_, "entry")), hidden = false)
          deleteEntries(entries.map(str(_, "copy")))
          w.touched(op.to)
      w.touched(op.folder)
      (op.kind, entries.size)
    }

  /** The operations of a folder whose UIDs lost their meaning (a new UID validity): they go with their copies. */
  def dropFolder(folder: String)(using s: Session): Unit =
    s.rows(sql"select id from operation where folder = $folder").map(r => number(r, "id")).flatMap(id => load(id)).foreach { op =>
      if op.kind == OperationKind.Move then deleteEntries(op.entries.map(str(_, "copy")))
      remove(op)
    }

  /** Queued operations of an account, for the status line and the tests. */
  def count(account: String)(using s: Session): Long =
    s.rows(sql"select count(*) as n from operation where account = $account").headOption.map(number(_, "n")).getOrElse(0L)

  // --- moves of copies ----------------------------------------------------------------------------------------------

  /** A provisional copy moved again before its move started: back home cancels, elsewhere the copy goes there. */
  private def reroute(account: String, copy: String, target: String)(using s: Session): Boolean =
    movesOf(copy).filter(_._1.state == Queued) match
      case None => false
      case Some((op, e)) =>
        dropFromMove(op, copy)
        val entry = str(e, "entry")
        if op.folder == target then
          deleteEntries(Seq(copy))
          hide(Seq(entry), hidden = false)
        else
          val _ = s.rows(sql"update entry set folder_id = $target where id = $copy")
          insert(account, OperationKind.Move, op.folder, Json.Obj("to" -> Json.Str(target), "entries" -> Json.Arr(Vector(e))))
        true

  private def movesOf(copy: String)(using s: Session): Option[(Op, Json.Obj)] =
    s.rows(sql"select o.id from operation o, json_each(o.payload, '$$.entries') j where o.kind = 'move' and j.value ->> 'copy' = $copy")
      .headOption.flatMap(r => load(number(r, "id"))).flatMap(op => op.entries.find(str(_, "copy") == copy).map(op -> _))

  private def dropFromMove(op: Op, copy: String)(using s: Session): Unit =
    val rest = op.entries.filterNot(str(_, "copy") == copy)
    if rest.isEmpty then remove(op)
    else
      val payload = Json.Obj("to" -> Json.Str(op.to), "entries" -> Json.Arr(rest)).render
      val _ = s.rows(sql"update operation set payload = $payload where id = ${op.id}")

  private def copyInto(entry: String, target: String)(using s: Session): String =
    val source = s.get[Entry](UUID.fromString(entry))
    val c      = Entry()
    c.folder.set(Ref.of(s.get[Folder](UUID.fromString(target))))
    c.content.set(source.content.get)
    c.remoteId.set("~" + UUID.randomUUID().toString)
    c.flags.set(source.flags.get)
    c.keywords.set(source.keywords.get)
    c.date.set(source.date.get)
    val _ = s.save(c)
    c.id.get.toString

  // --- the table ----------------------------------------------------------------------------------------------------

  private def queued(account: String, kind: OperationKind, folder: String)(using s: Session): Option[Op] =
    s.rows(sql"select id from operation where account = $account and kind = ${kind.key} and folder = $folder and state = 0 order by id desc limit 1")
      .headOption.flatMap(r => load(number(r, "id")))

  private def load(id: Long)(using s: Session): Option[Op] =
    s.rows(sql"select id, account, kind, folder, state, payload from operation where id = $id").headOption.flatMap { r =>
      OperationKind.of(text(r, "kind")).map { kind =>
        Op(number(r, "id"), text(r, "account"), kind, text(r, "folder"), number(r, "state").toInt,
          Json.parse(text(r, "payload")) match
            case o: Json.Obj => o
            case _           => Json.Obj())
      }
    }

  private def insert(account: String, kind: OperationKind, folder: String, payload: Json.Obj)(using s: Session): Unit =
    val now = System.currentTimeMillis()
    val _ = s.rows(sql"insert into operation (account, kind, folder, payload, created) values ($account, ${kind.key}, $folder, ${payload.render}, $now)")

  /** Writes a queued operation: inserted, changed, or removed when it has nothing left to do. */
  private def write(op: Option[Op], account: String, kind: OperationKind, folder: String, payload: Json.Obj)(using s: Session): Unit =
    val empty = payload.get("entries") match
      case Some(Json.Arr(vs)) => vs.isEmpty
      case _                  => true
    op match
      case Some(o) if empty => remove(o)
      case Some(o) =>
        val text = payload.render
        val _ = s.rows(sql"update operation set payload = $text where id = ${o.id}")
      case None if !empty => insert(account, kind, folder, payload)
      case None           => ()

  private def remove(op: Op)(using s: Session): Unit =
    val _ = s.rows(sql"delete from operation where id = ${op.id}")

  private def queuedOf(op: Op)(using s: Session): Option[QueuedOperation] =
    remoteFolder(op.folder).flatMap { folder =>
      op.kind match
        case OperationKind.SetFlags =>
          val steps = op.entries.groupBy { e =>
            val base   = flagsOf(e.get("base"))
            val target = flagsOf(e.get("target"))
            (Flags(target.system & ~base.system, target.keywords -- base.keywords),
              Flags(base.system & ~target.system, base.keywords -- target.keywords))
          }.toVector.map { case ((add, rem), es) => FlagStep(es.map(e => RemoteId(str(e, "uid"))).sortBy(_.value), add, rem) }
          Some(QueuedOperation(op.id, op.kind, folder, None, steps.sortBy(_.ids.headOption.map(_.value)), Nil))
        case OperationKind.Move =>
          remoteFolder(op.to).map(to =>
            QueuedOperation(op.id, op.kind, folder, Some(to), Nil, op.entries.map(e => RemoteId(str(e, "uid")))))
        case OperationKind.Destroy =>
          Some(QueuedOperation(op.id, op.kind, folder, None, Nil, op.entries.map(e => RemoteId(str(e, "uid")))))
    }

  /** A folder as the server listed it; one never listed (only synced) from its row. */
  private def remoteFolder(folder: String)(using s: Session): Option[RemoteFolder] =
    s.rows(sql"select remote_id, path, role, listing from folder where id = $folder").headOption.map { r =>
      val listing = text(r, "listing")
      if listing.nonEmpty then EnvelopeJson.readFolder(listing)
      else
        val path = text(r, "path")
        RemoteFolder(text(r, "remote_id"), if path.isEmpty then Nil else path.split('/').toSeq, None,
          FolderRole.values.find(_.toString == text(r, "role")).getOrElse(FolderRole.None), selectable = true, Set.empty)
    }

  // --- entries ------------------------------------------------------------------------------------------------------

  private def accountOf(folder: String)(using s: Session): String =
    s.rows(sql"select a.key from folder f join account a on a.id = f.account_id where f.id = $folder").headOption
      .map(text(_, "key")).getOrElse(throw IllegalArgumentException(s"no folder $folder"))

  private def entryRows(folder: String, ids: Seq[String])(using s: Session): Vector[Row] =
    val list = Json.Arr(ids.map(Json.Str(_)).toVector).render
    s.rows(sql"select id, remote_id, flags, keywords, hidden from entry where folder_id = $folder and id in (select value from json_each($list))")
      .map(r => Row(text(r, "id"), text(r, "remote_id"), Flags(number(r, "flags").toInt, EnvelopeJson.keywords(text(r, "keywords"))),
        number(r, "hidden") != 0))
      .toVector

  private def setEntryFlags(entry: String, flags: Flags)(using s: Session): Unit =
    val _ = s.rows(sql"update entry set flags = ${flags.system}, keywords = ${EnvelopeJson.flagsJson(flags)}, version = version + 1 where id = $entry")

  /** The base flags back on an entry; a queued flag operation of the same entry starts from them now. */
  private def restore(folder: String, entry: String, base: Flags)(using s: Session): Unit =
    setEntryFlags(entry, base)
    accountOfOption(folder).flatMap(a => queued(a, OperationKind.SetFlags, folder)).foreach { op =>
      val entries = op.entries.map { e =>
        if str(e, "entry") == entry then Json.Obj(e.fields.map((k, v) => if k == "base" then k -> flagsJson(base) else k -> v)*)
        else e
      }.filter(e => flagsOf(e.get("base")) != flagsOf(e.get("target")))
      write(Some(op), op.account, op.kind, op.folder, Json.Obj("entries" -> Json.Arr(entries)))
    }

  private[store] def accountOfOption(folder: String)(using s: Session): Option[String] =
    s.rows(sql"select a.key from folder f join account a on a.id = f.account_id where f.id = $folder").headOption.map(text(_, "key"))

  private def hide(entries: Seq[String], hidden: Boolean)(using s: Session): Unit =
    if entries.nonEmpty then
      val list = Json.Arr(entries.map(Json.Str(_)).toVector).render
      val flag = if hidden then 1 else 0
      val _ = s.rows(sql"update entry set hidden = $flag where id in (select value from json_each($list))")

  private def deleteEntries(entries: Seq[String])(using s: Session): Unit =
    if entries.nonEmpty then
      val list = Json.Arr(entries.map(Json.Str(_)).toVector).render
      val _ = s.rows(sql"delete from entry where id in (select value from json_each($list))")

  private def exists(folder: String, remoteId: String)(using s: Session): Boolean =
    s.rows(sql"select id from entry where folder_id = $folder and remote_id = $remoteId").nonEmpty

  /** `pending` from the open flag operations: the sync keeps its hands off these entries' flags. */
  private def refreshPending(entries: Seq[String])(using s: Session): Unit =
    if entries.nonEmpty then
      val list = Json.Arr(entries.map(Json.Str(_)).toVector).render
      val _ = s.rows(sql"update entry set pending = (select count(*) from operation o, json_each(o.payload, '$$.entries') j where o.kind = 'flags' and j.value ->> 'entry' = entry.id) > 0 where id in (select value from json_each($list))")

  // --- JSON ---------------------------------------------------------------------------------------------------------

  private def flagsJson(f: Flags): Json =
    Json.Obj("system" -> Json.Num(f.system), "keywords" -> Json.Arr(f.keywords.toVector.sorted.map(Json.Str(_))))

  private def flagsOf(j: Option[Json]): Flags = j match
    case Some(o: Json.Obj) =>
      Flags(number(o, "system").toInt, o.get("keywords") match
        case Some(Json.Arr(vs)) => vs.collect { case Json.Str(v) => v }.toSet
        case _                  => Set.empty)
    case _ => Flags.empty

  private def str(o: Json.Obj, name: String): String = text(o, name)
