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
    )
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
