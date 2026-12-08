package com.anjunar.jmail.spike.orm

import java.nio.file.{Files, Path}
import java.time.Instant
import java.util.{Properties, SplittableRandom, UUID}

import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.orm.*
import com.anjunar.scalaee.orm.sqlite.Sqlite
import com.anjunar.scalaee.orm.sqlite.jdbc.SqliteJdbcSource
import com.anjunar.scalaee.property.{ListProperty, Property}
import com.anjunar.scalaee.reflection.Reflection

// D0.3 over scala-ee-orm on SQLite (ARCHITECTURE.md 23.1, XR-M8). Throw-away code.
//
// The store of the first D0.3 (appendix B), this time as aggregates of the ORM: a folder, a million contents with three
// parts each, a million entries pointing at them, the contentless FTS5 index beside them in SQL. Measures what the
// first run measured by hand (docs/d03/README.md): the build, the first page, the list index, pages by id, full text,
// and the ORM's own forms (load steps, the diff as a save, stale). Arguments: `--rows N` (default 1000000), `--db path`
// (default target/d03-orm/mail.db, reused if it holds N rows).

final class Folder extends Root:
  val path = Property("")

@BatchSize(64)
final class Content extends Root:
  val messageId = Property(Option.empty[String])
  val date      = Property(Instant.EPOCH)
  val size      = Property(0L)
  val subject   = Property("")
  val sender    = Property("")
  val preview   = Property("")
  @Index val ftsRow = Property(0L) // the row of content_fts: in the order of arrival, so newest first needs no sort
  @BatchSize(64)
  val parts = ListProperty[Part]()

final class Part extends Entity:
  val path     = Property("")
  val mimeType = Property("")
  val size     = Property(0L)
  val name     = Property(Option.empty[String])

final class Entry extends Root:
  val folder  = Property(Ref.empty[Folder])
  val content = Property(Ref.empty[Content])
  val uid     = Property(0L)
  val flags   = Property(0)
  val date    = Property(Instant.EPOCH) // a copy of the content's, for the list index

object Main:
  def main(args: Array[String]): Unit =
    val opts   = args.sliding(2, 2).collect { case Array(k, v) => k -> v }.toMap
    val rows   = opts.get("--rows").map(_.toInt).getOrElse(1000000)
    val file   = Path.of(opts.getOrElse("--db", "target/d03-orm/mail.db"))
    Files.createDirectories(file.toAbsolutePath.getParent)
    println(s"runtime: ${runtime}")
    val props = Properties()
    props.setProperty("synchronous", "NORMAL")
    val source = SqliteJdbcSource("jdbc:sqlite:" + file.toAbsolutePath, props)
    val db     = Database(source, dialect = Sqlite.dialect)
    println(s"sqlite ${raw(source, "select sqlite_version()").head}, FTS5 ${raw(source, "select sqlite_compileoption_used('ENABLE_FTS5')").head}")
    val folder = Build.ensure(db, source, rows)
    println(f"database: ${Files.size(file) / 1048576.0}%.1f MB")
    source.close()
    // Measured on a fresh source, as after a start.
    val fresh = SqliteJdbcSource("jdbc:sqlite:" + file.toAbsolutePath, props)
    Measure.all(Database(fresh, dialect = Sqlite.dialect), fresh, folder)
    fresh.close()

  def runtime: String =
    val vm = System.getProperty("java.vm.name", "?")
    if System.getProperty("org.graalvm.nativeimage.imagecode") != null then s"Native Image ($vm)"
    else s"HotSpot ($vm ${System.getProperty("java.version")})"

  /** One raw statement on a connection of its own; the first column of each row. */
  def raw(source: SqliteJdbcSource, sql: String, params: String*): Vector[String | Null] =
    val c = source.lease()
    try c.query(sql, params) finally c.release(false)

/** Synthetic mail, the same generator as the first D0.3: made-up words with a Zipf-like spread. */
final class Corpus(seed: Long):
  private val random    = SplittableRandom(seed)
  private val syllables = Array("ka", "lo", "mi", "ne", "ru", "sa", "te", "vo", "be", "di", "fa", "go", "hu", "ji", "pe", "zo", "an", "er", "ol", "ü", "ä", "ö")
  val words: Array[String] =
    val r = SplittableRandom(1)
    Array.tabulate(20000)(_ => (0 until 2 + r.nextInt(3)).map(_ => syllables(r.nextInt(syllables.length))).mkString)
  private val people = Array.tabulate(2000)(i => s"${words(i * 7 % words.length).capitalize} ${words(i * 13 % words.length).capitalize} <p$i@example.org>")

  private def word(): String = words(math.min(words.length - 1, (math.pow(random.nextDouble(), 3) * words.length).toInt))
  private def text(n: Int): String = (0 until n).map(_ => word()).mkString(" ")

  def subject(): String = text(3 + random.nextInt(6))
  def sender(): String  = people(random.nextInt(people.length))
  def body(): String    = text(40 + random.nextInt(80))
  def size(): Long      = 2000 + random.nextInt(200000)
  def int(n: Int): Int  = random.nextInt(n)

object Build:
  val Page = 500

  val roots = Seq(Reflection.of[Folder], Reflection.of[Content], Reflection.of[Entry])

  /** What the ORM does not map: the list index in date order and the full-text index without content (appendix B). */
  val extra = Seq(
    "create index entry_list on entry (folder_id, date desc, id desc)",
    "create virtual table content_fts using fts5(subject, participants, body, attachments, content = '', " +
      "contentless_delete = 1, tokenize = 'unicode61 remove_diacritics 2')",
    "create table meta (key text primary key, value text not null) without rowid"
  )

  def ensure(db: Database, source: SqliteJdbcSource, rows: Int): UUID =
    val have = try Main.raw(source, "select value from meta where key = 'rows'").headOption.flatMap(Option(_)).map(_.toInt)
      catch case _: Exception => None
    if have.contains(rows) then
      println(s"store: reusing $rows rows")
      UUID.fromString(Main.raw(source, "select id from folder").head.nn)
    else
      Main.raw(source, "drop table if exists content_fts")
      Main.raw(source, "drop table if exists meta")
      db.recreateSchema(roots*)
      extra.foreach(Main.raw(source, _))
      build(db, source, rows)

  private def build(db: Database, source: SqliteJdbcSource, rows: Int): UUID =
    val corpus = Corpus(42)
    val folder = Folder()
    folder.path.set("INBOX")
    db.session(Session.current.save(folder))
    val start   = System.nanoTime()
    val newest  = Instant.parse("2026-12-01T00:00:00Z")
    var written = 0
    var report  = 100000
    while written < rows do
      val n = math.min(Page, rows - written)
      db.session {
        val s        = Session.current
        val contents = Vector.newBuilder[Content]
        val entries  = Vector.newBuilder[Entry]
        val fts      = Vector.newBuilder[Json]
        var i = 0
        while i < n do
          val k = written + i + 1
          val c = Content()
          // oldest first, as a first sync of a folder would deliver it, a minute apart
          c.date.set(newest.minusSeconds(60L * (rows - k)))
          c.messageId.set(Some(s"<m$k@example.org>"))
          c.size.set(corpus.size())
          c.subject.set(corpus.subject())
          c.sender.set(corpus.sender())
          val body = corpus.body()
          c.preview.set(body.take(120))
          c.ftsRow.set(k.toLong)
          for (path, kind) <- Seq("1" -> "text/plain", "2" -> "text/html", "3" -> "application/pdf") do
            val p = Part()
            p.path.set(path); p.mimeType.set(kind); p.size.set(1000L + corpus.int(50000))
            if kind == "application/pdf" then p.name.set(Some(s"anhang-$k.pdf"))
            c.parts.add(p)
          contents += c
          val e = Entry()
          e.folder.set(Ref.of(folder)); e.content.set(Ref.of(c)); e.uid.set(k.toLong); e.date.set(c.date.get)
          entries += e
          fts += Json.Arr(Vector(Json.Num(k.toLong), Json.Str(c.subject.get), Json.Str(c.sender.get), Json.Str(body)))
          i += 1
        val page = Json.Arr(fts.result()).render
        s.transaction {
          s.saveAll(contents.result())
          s.saveAll(entries.result())
          s.rows(sql"insert into content_fts (rowid, subject, participants, body) select value ->> 0, value ->> 1, value ->> 2, value ->> 3 from json_each($page)")
        }
      }
      written += n
      if written >= report then
        val secs = (System.nanoTime() - start) / 1e9
        println(f"  $written%,d contents and entries, ${secs}%.1f s, ${written / secs}%,.0f per second")
        report += 100000
    val secs = (System.nanoTime() - start) / 1e9
    println(f"build: $rows%,d messages (content with 3 parts, entry, FTS row) in $secs%.1f s, ${rows / secs}%,.0f per second, pages of $Page in one transaction")
    Main.raw(source, "insert into meta values ('rows', ?1)", rows.toString)
    Main.raw(source, "pragma wal_checkpoint(truncate)")
    Main.raw(source, "analyze")
    folder.id.get

object Measure:
  private def time[A](body: => A): (A, Double) =
    val t = System.nanoTime()
    val a = body
    (a, (System.nanoTime() - t) / 1e6)

  private def stats(label: String, samples: Seq[Double]): Unit =
    val s = samples.sorted
    def q(p: Double) = s(math.min(s.size - 1, (p * s.size).toInt))
    println(f"$label: median ${q(0.5)}%.3f ms, p90 ${q(0.9)}%.3f ms, max ${s.last}%.3f ms (${s.size} runs)")

  def all(db: Database, source: SqliteJdbcSource, folder: UUID): Unit =
    val f = folder.toString
    if !sys.props.contains("d03.noPartIndex") then
      Main.raw(source, "create index if not exists part_owner on part (content_id, position)")

    // 1. The first page of the folder, as the list shows it (B-M3): through Session.rows, JSON objects.
    val firstPage =
      sql"select e.id, e.flags, e.date, c.subject, c.sender, c.size from entry e join content c on c.id = e.content_id where e.folder_id = $f order by e.date desc, e.id desc limit 60"
    val (page, first) = time(db.readOnlySession(Session.current.rows(firstPage)))
    println(f"first page (60 rows, Session.rows) after opening: $first%.2f ms, ${page.size} rows, newest ${page.head("date")}")
    stats("first page, again", (1 to 50).map(_ => time(db.readOnlySession(Session.current.rows(firstPage)))._2))

    // 2. The list index: every id of the folder in date order.
    val indexSql = sql"select id from entry where folder_id = $f order by date desc, id desc"
    val (ids, viaRows) = time(db.readOnlySession(Session.current.rows(indexSql)))
    println(f"list index via Session.rows (one JSON object per row): $viaRows%.0f ms, ${ids.size}%,d ids")
    val (ids2, viaRaw) = time(Main.raw(source, "select id from entry where folder_id = ?1 order by date desc, id desc", f))
    println(f"list index via the source (first column as text, no JSON): $viaRaw%.0f ms, ${ids2.size}%,d ids")
    val (ids3, viaOne) = time {
      val text = Main.raw(source, "select json_group_array(id) from (select id from entry where folder_id = ?1 order by date desc, id desc)", f).head.nn
      Json.parse(text).asInstanceOf[Json.Arr].elements.size
    }
    println(f"list index as one JSON array, parsed with scala-ee-json: $viaOne%.0f ms, $ids3%,d ids")
    val (_, inside) = time(Main.raw(source, "select count(*) from (select id from entry where folder_id = ?1 order by date desc, id desc)", f))
    println(f"the same walk inside SQLite (nothing comes out): $inside%.0f ms")
    val plan = db.readOnlySession(Session.current.rows(sql"explain query plan select id from entry where folder_id = $f order by date desc, id desc")).map(_("detail")).mkString(" | ")
    println(s"  plan: $plan")

    // 3. 50 rows by id at a random place (scrolling to a place in the list).
    val all    = ids2.map(_.nn)
    val random = SplittableRandom(7)
    val byId = (1 to 200).map { _ =>
      val at    = random.nextInt(all.size - 50)
      val slice = Json.Arr(all.slice(at, at + 50).map(Json.Str(_))).render
      time(db.readOnlySession(Session.current.rows(
        sql"select e.id, e.flags, e.date, c.subject, c.sender from entry e join content c on c.id = e.content_id where e.id in (select value from json_each($slice))")))._2
    }
    stats("50 rows by id at a random place", byId)

    // 4. Full text: the first 50 hits, newest first through the index's rowid (B-M6).
    val words = Corpus(42).words
    val queries = Seq(words(0), words(3), words(50), words(500), words(5000), words(19000),
      s"${words(0)} ${words(1)}", s"\"${words(0)} ${words(1)}\"", s"${words(2)}*")
    for q <- queries do
      val (hits, ms) = time(db.readOnlySession(Session.current.rows(
        sql"select c.id, c.subject from (select rowid as r from content_fts where content_fts match $q order by rowid desc limit 50) h join content c on c.fts_row = h.r")))
      val (_, again) = time(db.readOnlySession(Session.current.rows(
        sql"select c.id, c.subject from (select rowid as r from content_fts where content_fts match $q order by rowid desc limit 50) h join content c on c.fts_row = h.r")))
      println(f"full text '$q': first 50 newest ${ms}%.2f ms, again ${again}%.2f ms, ${hits.size} hits")

    // 5. The ORM's forms: two load steps for 50 roots (roots, then parts by @BatchSize).
    val contentIds = all.take(4000).grouped(50).toVector.take(80)
    val loads = contentIds.map { slice =>
      time(db.readOnlySession {
        val s       = Session.current
        val entries = s.findAll(Reflection.of[Entry], slice.map(UUID.fromString)).values.map(_.asInstanceOf[Entry])
        val cs      = s.findAll(Reflection.of[Content], entries.map(_.content.get.id.get).toSeq).values.map(_.asInstanceOf[Content])
        cs.map(_.parts.size).sum
      })._2
    }
    stats("load 50 entries, their contents and parts (3 steps)", loads)
    val steps = contentIds.map { slice =>
      db.readOnlySession {
        val s = Session.current
        val n0 = s.statementCount
        val (entries, a) = time(s.findAll(Reflection.of[Entry], slice.map(UUID.fromString)).values.map(_.asInstanceOf[Entry]).toVector)
        val (cs, b)      = time(s.findAll(Reflection.of[Content], entries.map(_.content.get.id.get)).values.map(_.asInstanceOf[Content]).toVector)
        val (_, c)       = time(cs.map(_.parts.size).sum)
        (a, b, c, s.statementCount - n0)
      }
    }
    stats("  step 1, entries", steps.map(_._1)); stats("  step 2, contents", steps.map(_._2)); stats("  step 3, parts", steps.map(_._3))
    println(s"  statements per load: ${steps.map(_._4).distinct.mkString(", ")}")
    println("  indexes: " + Main.raw(source, "select name || ' ' || coalesce(sql, '') from sqlite_schema where type = 'index'").mkString("; "))

    // 6. A save as a diff: one part removed, two changed, one added; and a save of the root's columns only.
    val someContents = db.readOnlySession(Session.current.rows(sql"select id from content order by fts_row desc limit 400")).map(r => UUID.fromString(r("id").asInstanceOf[Json.Str].value))
    val diffs = someContents.take(200).map { id =>
      db.session {
        val s = Session.current
        val c = s.get[Content](id)
        c.parts.size // loaded before the clock
        time {
          c.parts.removeAt(0)
          c.parts(0).size.set(c.parts(0).size.get + 1)
          c.parts(1).name.set(Some("umbenannt.pdf"))
          val p = Part(); p.path.set("4"); p.mimeType.set("image/png"); p.size.set(4711L)
          c.parts.add(p)
          s.save(c)
        }._2
      }
    }
    stats("save: 1 part removed, 2 changed, 1 added (version checked)", diffs)
    val rootOnly = someContents.drop(200).map { id =>
      db.session {
        val s = Session.current
        val c = s.get[Content](id)
        time { c.subject.set(c.subject.get + " (gelesen)"); s.save(c) }._2
      }
    }
    stats("save: one column of the root", rootOnly)

    // 7. Stale: a second writer saved in between.
    val id = someContents.head
    val stale =
      try
        db.session {
          val s = Session.current
          val c = s.get[Content](id)
          db.session { val o = Session.current.get[Content](id); o.preview.set("other writer"); Session.current.save(o) }
          c.preview.set("this writer")
          s.save(c)
        }
        "saved (wrong)"
      catch case e: StaleAggregate => s"StaleAggregate, nothing written (${e.getMessage})"
    println(s"stale version: $stale")
    val kept = db.readOnlySession(Session.current.get[Content](id).preview.get)
    println(s"  preview afterwards: $kept")
