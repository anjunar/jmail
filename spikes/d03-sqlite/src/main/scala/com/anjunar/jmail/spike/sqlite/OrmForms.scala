package com.anjunar.jmail.spike.sqlite

import com.anjunar.jmail.platform.desktop.FfmSqliteDriver
import com.anjunar.jmail.spi.{SqliteConnection, SqliteStatement}
import com.anjunar.scalaee.json.Json

import java.io.File
import java.util.{HexFormat, SplittableRandom}

/** D0.3, third part: the statement forms Scala EE ORM would use on SQLite (ARCHITECTURE.md 9.2, XR-M8), written by hand
  * before the ORM has the target. Throw-away code.
  *
  * An aggregate `content` with an owned, ordered list `part`; ids are UUID v7 as 16-byte BLOBs, a root has a version.
  * Loads answer JSON text rows as the ORM's boundary does (`json_array`, `hex` for ids). A save is the ORM's write plan
  * run as a sequence of statements in one transaction: the guard on the root's version with RETURNING, then deletes,
  * updates and inserts of the children, each checked for its count; a mismatch rolls everything back (the ORM's 5.4).
  * Measures what A-M19 asks: saves, saveAll for a first sync (B-M4), load steps, and the id index through text rows.
  */
object OrmForms:
  private val hex = HexFormat.of()
  private val rnd = SplittableRandom(11)
  private var last = 0L

  /** UUID v7: 48 bits of milliseconds, version and variant, the rest random; monotonic within the run. */
  def uuid7(): Array[Byte] =
    val now = math.max(System.currentTimeMillis(), last)
    last = now
    val b = new Array[Byte](16)
    for i <- 0 until 6 do b(i) = (now >>> (40 - 8 * i)).toByte
    val r1 = rnd.nextLong(); val r2 = rnd.nextLong()
    for i <- 6 until 16 do b(i) = ((if i < 11 then r1 >>> (8 * (i - 6)) else r2 >>> (8 * (i - 11))) & 0xff).toByte
    b(6) = ((b(6) & 0x0f) | 0x70).toByte
    b(8) = ((b(8) & 0x3f) | 0x80).toByte
    b

  val schema =
    """PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA foreign_keys = ON;
      |CREATE TABLE IF NOT EXISTS content (id BLOB PRIMARY KEY, version INTEGER NOT NULL, subject TEXT, sender TEXT,
      |  date INTEGER NOT NULL, size INTEGER NOT NULL, preview TEXT);
      |CREATE TABLE IF NOT EXISTS part (id BLOB PRIMARY KEY, owner BLOB NOT NULL REFERENCES content(id) ON DELETE CASCADE,
      |  position INTEGER NOT NULL, type TEXT NOT NULL, size INTEGER NOT NULL, name TEXT);
      |CREATE INDEX IF NOT EXISTS part_owner ON part(owner, position);
      |CREATE INDEX IF NOT EXISTS content_date ON content(date DESC, id);
      |CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;""".stripMargin

  final case class Part(id: Array[Byte], var position: Int, var tpe: String, var size: Long, var name: String)
  final class Content(val id: Array[Byte], var version: Long, var subject: String, var sender: String, val date: Long,
                      var size: Long, var preview: String, val parts: scala.collection.mutable.ArrayBuffer[Part])

  final class StaleAggregate extends RuntimeException("stale")
  final class AggregateDamaged(what: String) extends RuntimeException(what)

  /** The prepared statements of the aggregate, made once per connection as the ORM makes its texts once per root. */
  final class Plan(c: SqliteConnection):
    val insertRoot = c.prepare("INSERT INTO content (id, version, subject, sender, date, size, preview) VALUES (?1, 0, ?2, ?3, ?4, ?5, ?6)")
    val insertPart = c.prepare("INSERT INTO part (id, owner, position, type, size, name) VALUES (?1, ?2, ?3, ?4, ?5, ?6)")
    // the guard: version check and bump, masked columns (?n flag, ?n+1 value)
    val guard = c.prepare(
      """UPDATE content SET version = version + 1,
        |  subject = CASE WHEN ?3 THEN ?4 ELSE subject END, sender = CASE WHEN ?5 THEN ?6 ELSE sender END,
        |  size = CASE WHEN ?7 THEN ?8 ELSE size END, preview = CASE WHEN ?9 THEN ?10 ELSE preview END
        |WHERE id = ?1 AND version = ?2 RETURNING version""".stripMargin)
    val deletePart = c.prepare("DELETE FROM part WHERE id = ?1 AND owner = ?2 RETURNING 1")
    val updatePart = c.prepare(
      """UPDATE part SET position = CASE WHEN ?3 THEN ?4 ELSE position END, type = CASE WHEN ?5 THEN ?6 ELSE type END,
        |  size = CASE WHEN ?7 THEN ?8 ELSE size END, name = CASE WHEN ?9 THEN ?10 ELSE name END
        |WHERE id = ?1 AND owner = ?2 RETURNING 1""".stripMargin)
    val loadRoots = c.prepare(
      """SELECT json_array(hex(r.id), r.version, r.subject, r.sender, r.date, r.size, r.preview) FROM content r
        |WHERE r.id IN (SELECT unhex(value) FROM json_each(?1))""".stripMargin)
    val loadParts = c.prepare(
      """SELECT json_array(hex(o.id), o.version,
        |  CASE WHEN p.id IS NULL THEN NULL ELSE json_array(hex(p.id), p.position, p.type, p.size, p.name) END)
        |FROM content o LEFT JOIN part p ON p.owner = o.id
        |WHERE o.id IN (SELECT unhex(value) FROM json_each(?1)) ORDER BY o.id, p.position""".stripMargin)
    def close(): Unit = Seq(insertRoot, insertPart, guard, deletePart, updatePart, loadRoots, loadParts).foreach(_.close())

  private def rows(s: SqliteStatement): Int = { var n = 0; while s.step() do n += 1; s.reset(); n }

  /** saveAll of new aggregates in one transaction (the ORM's `insert`, as a sequence). */
  def insertAll(c: SqliteConnection, p: Plan, all: Seq[Content]): Unit =
    c.execute("BEGIN IMMEDIATE")
    try
      all.foreach { a =>
        p.insertRoot.bindBlob(1, a.id); p.insertRoot.bindText(2, a.subject); p.insertRoot.bindText(3, a.sender)
        p.insertRoot.bindLong(4, a.date); p.insertRoot.bindLong(5, a.size); p.insertRoot.bindText(6, a.preview)
        rows(p.insertRoot)
        a.parts.foreach { x =>
          p.insertPart.bindBlob(1, x.id); p.insertPart.bindBlob(2, a.id); p.insertPart.bindLong(3, x.position)
          p.insertPart.bindText(4, x.tpe); p.insertPart.bindLong(5, x.size); p.insertPart.bindText(6, x.name)
          rows(p.insertPart)
        }
        a.version = 0
      }
      c.execute("COMMIT")
    catch case e: Throwable => { c.execute("ROLLBACK"); throw e }

  /** A save of one aggregate that exists: a changed subject, the parts' diff (deleted ids, changed rows, new rows). */
  def save(c: SqliteConnection, p: Plan, a: Content, deleted: Seq[Array[Byte]], changed: Seq[Part], added: Seq[Part]): Unit =
    c.execute("BEGIN IMMEDIATE")
    try
      val g = p.guard
      g.bindBlob(1, a.id); g.bindLong(2, a.version)
      g.bindLong(3, 1); g.bindText(4, a.subject); g.bindLong(5, 0); g.bindNull(6)
      g.bindLong(7, 0); g.bindNull(8); g.bindLong(9, 0); g.bindNull(10)
      if !g.step() then { g.reset(); throw StaleAggregate() }
      val version = g.long(0); g.reset()
      deleted.foreach { id =>
        p.deletePart.bindBlob(1, id); p.deletePart.bindBlob(2, a.id)
        if rows(p.deletePart) != 1 then throw AggregateDamaged("delete")
      }
      changed.foreach { x =>
        val u = p.updatePart
        u.bindBlob(1, x.id); u.bindBlob(2, a.id); u.bindLong(3, 1); u.bindLong(4, x.position)
        u.bindLong(5, 0); u.bindNull(6); u.bindLong(7, 1); u.bindLong(8, x.size); u.bindLong(9, 0); u.bindNull(10)
        if rows(u) != 1 then throw AggregateDamaged("update")
      }
      added.foreach { x =>
        p.insertPart.bindBlob(1, x.id); p.insertPart.bindBlob(2, a.id); p.insertPart.bindLong(3, x.position)
        p.insertPart.bindText(4, x.tpe); p.insertPart.bindLong(5, x.size); p.insertPart.bindText(6, x.name)
        rows(p.insertPart)
      }
      c.execute("COMMIT")
      a.version = version
    catch case e: Throwable => { c.execute("ROLLBACK"); throw e }

  /** The two load steps of 4.2 for a page of roots: the roots, then their parts; JSON text rows decoded. */
  def load(p: Plan, ids: Seq[Array[Byte]]): Int =
    val list = ids.map(hex.formatHex).mkString("[\"", "\",\"", "\"]")
    p.loadRoots.bindText(1, list)
    var n = 0
    while p.loadRoots.step() do
      Json.parse(p.loadRoots.text(0)) match
        case Json.Arr(Json.Str(id) +: _) => hex.parseHex(id); n += 1
        case other                      => sys.error(s"row $other")
    p.loadRoots.reset()
    p.loadParts.bindText(1, list)
    while p.loadParts.step() do
      Json.parse(p.loadParts.text(0)) match
        case Json.Arr(Vector(Json.Str(_), _, Json.Arr(_) | Json.Null)) => n += 1
        case other                                                     => sys.error(s"part row $other")
    p.loadParts.reset()
    n

  private def ms(t: Long) = (System.nanoTime() - t) / 1e6
  private def runs(n: Int, warm: Int = 3)(body: => Unit): String =
    (0 until warm).foreach(_ => body)
    val t = (0 until n).map { _ => val s = System.nanoTime(); body; (System.nanoTime() - s) / 1e3 }.sorted
    f"median ${t(n / 2)}%.0f us, p90 ${t(n * 9 / 10)}%.0f us, max ${t.last}%.0f us"

  def main(args: Array[String]): Unit =
    val total  = args.headOption.map(_.toInt).getOrElse(1000000)
    val file   = File(s"target/d03/orm-$total.db")
    val driver = FfmSqliteDriver.system()
    println(s"runtime: ${Runtime.describe}, sqlite ${driver.version}")
    val c = driver.open(file.getPath, readOnly = false)
    c.execute(schema)
    val p      = Plan(c)
    val corpus = Corpus(42)
    def fresh(date: Long) =
      val parts = scala.collection.mutable.ArrayBuffer.tabulate(3)(i => Part(uuid7(), i, if i == 0 then "text/plain" else "application/pdf", 1000L * (i + 1), s"anhang-$i.pdf"))
      Content(uuid7(), -1, corpus.subject(), corpus.sender(), date, corpus.size(), corpus.body().take(120), parts)

    // saveAll for a first sync: pages of 500 new aggregates (root + 3 parts), B-M4 asks for 500 per second
    val existing = { val q = c.prepare("SELECT count(*) FROM content"); q.step(); val n = q.long(0); q.close(); n }
    if existing == 0 then
      val t = System.nanoTime()
      var i = 0
      while i < total do
        insertAll(c, p, (0 until 500).map(k => fresh(1_500_000_000_000L + (i + k) * 250_000L)))
        i += 500
      val s = (System.nanoTime() - t) / 1e9
      println(f"RESULT saveAll of $total new aggregates (1 root + 3 parts) in pages of 500: $s%.1f s = ${total / s}%.0f aggregates/s (B-M4: >= 500/s)")
      c.execute("ANALYZE; PRAGMA wal_checkpoint(TRUNCATE)")
    else println(s"reusing $existing aggregates")
    println(f"database: ${file.length / 1048576.0}%.1f MB")

    // a page of the newest 50 ids, as the list would ask
    val ids = { val q = c.prepare("SELECT id FROM content ORDER BY date DESC, id LIMIT 50"); val b = Vector.newBuilder[Array[Byte]]; while q.step() do b += q.blob(0); q.close(); b.result() }
    println(s"RESULT load steps for 50 roots (roots, then parts; JSON rows decoded): ${runs(200)(assert(load(p, ids) == 200))}")

    // saves of one aggregate: subject, two parts moved, one deleted, one added; each a transaction in WAL
    val a = { val x = fresh(1_400_000_000_000L); insertAll(c, p, Seq(x)); x }
    println(s"RESULT save (guard + 1 delete + 2 updates + 1 insert, BEGIN IMMEDIATE .. COMMIT): ${runs(500) {
      val gone = a.parts.remove(0)
      a.parts.zipWithIndex.foreach((x, i) => x.position = i)
      val add = Part(uuid7(), a.parts.size, "image/png", 77, "bild.png")
      a.parts += add
      a.subject = "Betreff " + rnd.nextInt(1000)
      save(c, p, a, Seq(gone.id), a.parts.dropRight(1).toSeq, Seq(add))
    }}")
    println(s"RESULT save that only bumps the root: ${runs(500)(save(c, p, a, Nil, Nil, Nil))}")

    // the guard: a stale version writes nothing; a forged child id undoes the root's bump
    val before = a.version
    a.version = before - 1
    val stale = try { save(c, p, a, Nil, Nil, Nil); "saved (wrong)" } catch case _: StaleAggregate => "StaleAggregate"
    a.version = before
    val damaged = try { save(c, p, a, Seq(uuid7()), Nil, Nil); "saved (wrong)" } catch case _: AggregateDamaged => "AggregateDamaged"
    val q = c.prepare("SELECT version FROM content WHERE id = ?1"); q.bindBlob(1, a.id); q.step()
    println(s"RESULT stale version -> $stale; forged child id -> $damaged, root version still ${q.long(0)} (expected $before)")
    q.close()

    // the id index of the list through the ORM's text boundary versus raw columns
    val rawIdx = c.prepare("SELECT id FROM content ORDER BY date DESC, id")
    println(s"RESULT index of $total ids as 16-byte BLOBs over FFM: ${runs(3, 1) { while rawIdx.step() do rawIdx.blob(0); rawIdx.reset() }}")
    val txtIdx = c.prepare("SELECT hex(id) FROM content ORDER BY date DESC, id")
    println(s"RESULT index of $total ids as text rows (the ORM's boundary today), decoded: ${runs(3, 1) { while txtIdx.step() do hex.parseHex(txtIdx.text(0)); txtIdx.reset() }}")
    val one = c.prepare("SELECT json_group_array(hex(id)) FROM (SELECT id FROM content ORDER BY date DESC, id)")
    println(s"RESULT index of $total ids as one JSON array, parsed with scala-ee-json: ${runs(3, 1) { one.step(); Json.parse(one.text(0)); one.reset() }}")
    Seq(rawIdx, txtIdx, one).foreach(_.close())
    p.close(); c.close()
