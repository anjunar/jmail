package com.anjunar.jmail.store

import com.anjunar.jmail.store.model.{Account, Content, Entry, Folder}
import com.anjunar.scalaee.orm.Database
import com.anjunar.scalaee.orm.ddl.{DdlManager, MigrationOptions}
import com.anjunar.scalaee.orm.spi.ConnectionSource
import com.anjunar.scalaee.orm.sqlite.Sqlite
import com.anjunar.scalaee.reflection.Reflection

/** The schema of the store (9.3, appendix B; migrations only forwards, 9.8). The ORM DDL manager keeps the aggregates'
  * tables; what it does not map follows as numbered steps of JMail's own, recorded in `meta`:
  *
  *  1. the list index `entry_list` (folder, date descending, id descending): the ids of a folder in list order come
  *     from the index alone (12.4); the unique key of an entry in its folder; the owner of a part; the full-text index without content
  *     (9.5), its `rowid` being `content.fts_row`.
  *  2. the operation queue and the overlay columns of `entry` (10.5), see `Operations`.
  *  3. `content.conversation`, the key of a conversation (10.8), see `MailIndex.converse`.
  *  4. the table `outbox` (10.6), see [[Outbox]].
  *  5. the table `draft` (12.6), see [[LocalDrafts]].
  *
  * The manager's check of the live tables is off: it would count the indexes of step 1 as drift (the ORM's `@Index`
  * names one column, ascending).
  */
object Schema:
  val roots = Seq(Reflection.of[Account], Reflection.of[Folder], Reflection.of[Content], Reflection.of[Entry])

  private val steps: Vector[Seq[String]] = Vector(
    Seq(
      "create index if not exists entry_list on entry (folder_id, date desc, id desc)",
      "create unique index if not exists entry_remote on entry (folder_id, remote_id)",
      "create index if not exists content_remote on content (account_id, remote_id)",
      // the owner of a part: the ORM derives no index for it on SQLite, and a load step of parts would read the table
      "create index if not exists part_owner on part (content_id, position)",
      "create virtual table if not exists content_fts using fts5(subject, participants, body, attachments, " +
        "content = '', contentless_delete = 1, tokenize = 'unicode61 remove_diacritics 2')"
    ),
    // 2. the queue of operations (10.5) and the overlay on the entries: `pending` keeps the local flags while a flag
    //    operation is open, `hidden` takes an entry out of the list while its move or delete is on the way. Plain SQL,
    //    as the overlay is read and written by SQL only.
    Seq(
      "alter table entry add column pending integer not null default 0",
      "alter table entry add column hidden integer not null default 0",
      "create table if not exists operation (id integer primary key autoincrement, account text not null, " +
        "kind text not null, folder text not null, payload text not null, state integer not null default 0, " +
        "attempts integer not null default 0, created integer not null) strict",
      "create index if not exists operation_queue on operation (account, state, id)"
    ),
    // 3. conversations (10.8): the key of a content's conversation, for what is stored already from its envelope.
    Seq(
      "alter table content add column conversation text",
      "update content set conversation = coalesce('t:' || (envelope ->> '$.threadId'), 'm:' || (envelope ->> '$.references[0]'), " +
        "'m:' || (envelope ->> '$.inReplyTo'), 'm:' || message_id, 'c:' || id)",
      "create index if not exists content_conversation on content (account_id, conversation)"
    ),
    // 4. the outbox (10.6): finished messages as bytes (Base64), their envelope and what follows their sending.
    Seq(
      "create table if not exists outbox (id integer primary key autoincrement, account text not null, " +
        "subject text not null, envelope text not null, message text not null, after text not null, " +
        "state integer not null default 0, due integer not null, attempts integer not null default 0, error text, " +
        "created integer not null) strict",
      "create index if not exists outbox_queue on outbox (account, state, due)"
    ),
    // 5. the messages being written (12.6): what the composer holds, as JSON; the bytes of files are in the blob store.
    Seq("create table if not exists draft (key text primary key, payload text not null, updated integer not null) strict")
  )

  def migrate(db: Database, source: ConnectionSource): Unit =
    val _ = DdlManager(db, Sqlite.ddl).migrate(MigrationOptions(checkLive = false), roots*)
    val c = source.lease()
    try
      c.query("create table if not exists meta (key text primary key, value text not null) strict, without rowid", Nil)
      val done = c.query("select value from meta where key = 'steps'", Nil).headOption.flatMap(Option(_)).map(_.toInt).getOrElse(0)
      if done < steps.size then
        c.begin()
        try
          for statement <- steps.drop(done).flatten do c.query(statement, Nil)
          c.query("insert into meta (key, value) values ('steps', ?1) on conflict (key) do update set value = excluded.value",
            Seq(steps.size.toString))
          c.commit()
        catch
          case e: Throwable =>
            c.rollback()
            throw e
    finally c.release(false)
