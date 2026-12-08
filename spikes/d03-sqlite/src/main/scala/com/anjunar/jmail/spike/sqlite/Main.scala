package com.anjunar.jmail.spike.sqlite

import com.anjunar.jmail.platform.desktop.FfmSqliteDriver
import com.anjunar.jmail.spi.{SqliteConnection, SqliteDriver}

import java.io.File
import java.util.SplittableRandom

/** D0.3, SQLite over FFM (ARCHITECTURE.md 23.1). Throw-away code.
  *
  * Builds a store of a million messages in one folder after appendix B (content, entry, the contentless FTS5 index), then
  * measures what B-M3 and B-M6 ask: the first page of the folder, the whole id index row by row through downcalls
  * (A-M4), pages of rows by id, and full-text searches. Arguments: `--rows N` (default 1000000), `--db path` (default
  * target/d03/mail.db, reused if it holds N rows), `--lib path` (a SQLite library; default the system's).
  */
object Main:
  def main(args: Array[String]): Unit =
    val opts   = args.sliding(2, 2).collect { case Array(k, v) => k -> v }.toMap
    val rows   = opts.get("--rows").map(_.toInt).getOrElse(1000000)
    val dbFile = File(opts.getOrElse("--db", "target/d03/mail.db"))
    val driver = opts.get("--lib").map(p => FfmSqliteDriver.library(java.nio.file.Path.of(p))).getOrElse(FfmSqliteDriver.system())
    println(s"runtime: ${Runtime.describe}")
    println(s"sqlite ${driver.version}, FTS5 ${driver.compileOption("ENABLE_FTS5")}, threadsafe ${driver.compileOption("THREADSAFE=1")}")
    dbFile.getParentFile.mkdirs()
    Store.ensure(driver, dbFile, rows)
    println(f"database: ${dbFile.length / 1048576.0}%.1f MB")
    Measure.all(driver, dbFile)

object Runtime:
  def describe: String =
    val vm = System.getProperty("java.vm.name", "?")
    if System.getProperty("org.graalvm.nativeimage.imagecode") != null then s"Native Image ($vm)" else s"HotSpot ($vm ${System.getProperty("java.version")})"

/** Synthetic mail: a vocabulary of made-up words with a Zipf-like spread, so that some words are in most messages and
  * most words in few, as in real text. Deterministic from a seed.
  */
final class Corpus(seed: Long):
  private val random    = SplittableRandom(seed)
  private val syllables = Array("ka", "lo", "mi", "ne", "ru", "sa", "te", "vo", "be", "di", "fa", "go", "hu", "ji", "pe", "zo", "an", "er", "ol", "ü", "ä", "ö")
  val words: Array[String] =
    val r = SplittableRandom(1)
    Array.tabulate(20000)(_ => (0 until 2 + r.nextInt(3)).map(_ => syllables(r.nextInt(syllables.length))).mkString)
  private val people = Array.tabulate(2000)(i => s"${words(i * 7 % words.length).capitalize} ${words(i * 13 % words.length).capitalize} <p$i@example.org>")

  /** Index skewed towards small numbers: word 0 is in nearly every text, word 19999 in a few. */
  private def word(): String = words(math.min(words.length - 1, (math.pow(random.nextDouble(), 3) * words.length).toInt))
  private def text(n: Int): String = (0 until n).map(_ => word()).mkString(" ")

  def subject(): String = text(3 + random.nextInt(6))
  def sender(): String  = people(random.nextInt(people.length))
  def body(): String    = text(40 + random.nextInt(80))
  def size(): Long      = 2000 + random.nextInt(200000)

object Store:
  val schema: String =
    """PRAGMA journal_mode = WAL;
      |PRAGMA synchronous = NORMAL;
      |CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
      |CREATE TABLE IF NOT EXISTS content (
      |  id INTEGER PRIMARY KEY, account INTEGER NOT NULL, message_id TEXT, conversation INTEGER,
      |  date INTEGER NOT NULL, size INTEGER NOT NULL, subject TEXT, sender TEXT, recipients TEXT, preview TEXT,
      |  has_attachment INTEGER NOT NULL DEFAULT 0, fetch_state INTEGER NOT NULL DEFAULT 0);
      |CREATE TABLE IF NOT EXISTS entry (
      |  id INTEGER PRIMARY KEY, folder INTEGER NOT NULL, content INTEGER NOT NULL REFERENCES content(id),
      |  uid INTEGER, modseq INTEGER, flags INTEGER NOT NULL DEFAULT 0, keywords TEXT, date INTEGER NOT NULL,
      |  UNIQUE (folder, uid));
      |CREATE VIRTUAL TABLE IF NOT EXISTS content_fts USING fts5(
      |  subject, participants, body, attachments, content = '', contentless_delete = 1,
      |  tokenize = 'unicode61 remove_diacritics 2');""".stripMargin

  def count(c: SqliteConnection): Long =
    val q = c.prepare("SELECT value FROM meta WHERE key = 'rows'")
    try if q.step() then q.text(0).toLong else 0L finally q.close()

  def ensure(driver: SqliteDriver, file: File, rows: Int): Unit =
    val c = driver.open(file.getPath, readOnly = false)
    try
      c.execute(schema)
      if count(c) == rows then println(s"store: reusing $rows rows")
      else if count(c) != 0 then sys.error(s"$file holds another size; delete it")
      else build(c, rows)
    finally c.close()

  private def build(c: SqliteConnection, rows: Int): Unit =
    val corpus  = Corpus(42)
    val content = c.prepare("INSERT INTO content (id, account, message_id, date, size, subject, sender, preview) VALUES (?1, 1, ?2, ?3, ?4, ?5, ?6, ?7)")
    val entry   = c.prepare("INSERT INTO entry (id, folder, content, uid, flags, date) VALUES (?1, 1, ?1, ?1, ?2, ?3)")
    val fts     = c.prepare("INSERT INTO content_fts (rowid, subject, participants, body, attachments) VALUES (?1, ?2, ?3, ?4, '')")
    val start   = System.nanoTime()
    val epoch   = 1_500_000_000_000L
    var i       = 1
    c.execute("BEGIN")
    while i <= rows do
      val subject = corpus.subject(); val sender = corpus.sender(); val body = corpus.body()
      val date    = epoch + i.toLong * 250_000L // a message every four minutes, newest last
      content.bindLong(1, i); content.bindText(2, s"<$i@example.org>"); content.bindLong(3, date); content.bindLong(4, corpus.size())
      content.bindText(5, subject); content.bindText(6, sender); content.bindText(7, body.take(120))
      content.step(); content.reset()
      entry.bindLong(1, i); entry.bindLong(2, if i % 3 == 0 then 0 else 1); entry.bindLong(3, date)
      entry.step(); entry.reset()
      fts.bindLong(1, i); fts.bindText(2, subject); fts.bindText(3, sender); fts.bindText(4, body)
      fts.step(); fts.reset()
      if i % 20000 == 0 then
        c.execute("COMMIT; BEGIN")
        if i % 200000 == 0 then println(f"  $i rows, ${i / ((System.nanoTime() - start) / 1e9)}%.0f/s")
      i += 1
    c.execute("COMMIT")
    val built = (System.nanoTime() - start) / 1e9
    c.execute("BEGIN; CREATE INDEX IF NOT EXISTS entry_list ON entry(folder, date DESC, id); CREATE INDEX IF NOT EXISTS entry_content ON entry(content); COMMIT")
    val indexed = (System.nanoTime() - start) / 1e9 - built
    c.execute(s"INSERT INTO meta VALUES ('rows', '$rows'); PRAGMA wal_checkpoint(TRUNCATE); ANALYZE;")
    Seq(content, entry, fts).foreach(_.close())
    println(f"RESULT store built: $rows rows (content, entry, FTS5) in $built%.1f s = ${rows / built}%.0f messages/s; list indexes $indexed%.1f s")

object Measure:
  private def ms(t: Long): Double = (System.nanoTime() - t) / 1e6

  /** Median and maximum of `n` runs, after `warm` runs that are not counted. */
  private def runs(n: Int, warm: Int = 2)(body: => Unit): String =
    (0 until warm).foreach(_ => body)
    val times = (0 until n).map { _ => val t = System.nanoTime(); body; ms(t) }.sorted
    f"median ${times(n / 2)}%.2f ms, max ${times.last}%.2f ms"

  val pageSql =
    """SELECT e.id, e.flags, e.date, c.sender, c.subject, c.preview, c.has_attachment
      |FROM entry e JOIN content c ON c.id = e.content WHERE e.folder = ?1 ORDER BY e.date DESC, e.id LIMIT ?2""".stripMargin

  def all(driver: SqliteDriver, file: File): Unit =
    // B-M3, the first page from a connection opened just now (cold for SQLite's cache, warm for the OS's)
    val t0 = System.nanoTime()
    val c  = driver.open(file.getPath, readOnly = true)
    val page = c.prepare(pageSql)
    page.bindLong(1, 1); page.bindLong(2, 60)
    var shown = 0
    while page.step() do { page.text(4); page.text(3); shown += 1 }
    page.reset()
    println(f"RESULT first page ($shown rows) after open: ${ms(t0)}%.2f ms (B-M3: <= 300 ms)")
    println(s"RESULT first page again: ${runs(20) { page.bindLong(1, 1); page.bindLong(2, 60); while page.step() do { page.text(4); page.text(3) }; page.reset() }}")
    page.close()

    // A-M4: the whole id index, one row at a time over FFM (step + column = 2 downcalls per row)
    val index = c.prepare("SELECT id FROM entry WHERE folder = ?1 ORDER BY date DESC, id")
    var ids   = Array.emptyLongArray
    val load = runs(5, warm = 1) {
      val out = new Array[Long](1_000_000 + 16); var n = 0
      index.bindLong(1, 1)
      while index.step() do { out(n) = index.long(0); n += 1 }
      index.reset()
      ids = java.util.Arrays.copyOf(out, n)
    }
    println(s"RESULT id index of ${ids.length} rows over FFM: $load")
    // the same scan without crossing per row: what SQLite costs alone
    val inC = c.prepare("SELECT count(*), sum(id) FROM (SELECT id FROM entry WHERE folder = ?1 ORDER BY date DESC, id)")
    println(s"RESULT same scan inside SQLite (no row crosses): ${runs(5, warm = 1) { inC.bindLong(1, 1); inC.step(); inC.reset() }}")
    inC.close(); index.close()

    // rows of a visible window by id (12.4: pages loaded by their ids)
    val byId  = c.prepare("SELECT e.id, e.flags, e.date, c.sender, c.subject, c.preview FROM entry e JOIN content c ON c.id = e.content WHERE e.id IN (SELECT value FROM json_each(?1))")
    val rnd   = SplittableRandom(7)
    println(s"RESULT page of 50 rows by id at random positions: ${runs(50) {
      val at = rnd.nextInt(ids.length - 50)
      byId.bindText(1, ids.slice(at, at + 50).mkString("[", ",", "]"))
      var n = 0; while byId.step() do { byId.text(4); byId.text(3); byId.text(5); n += 1 }
      byId.reset(); assert(n == 50, n)
    }}")
    byId.close()

    // B-M6: full text, first hits; words by frequency rank in the corpus
    val corpus = Corpus(42)
    val search = c.prepare("SELECT rowid FROM content_fts WHERE content_fts MATCH ?1 LIMIT 50")
    val ranked = c.prepare("SELECT rowid FROM content_fts WHERE content_fts MATCH ?1 ORDER BY rank LIMIT 50")
    // content ids grow with arrival, so the index's own descending rowid order is newest first without sorting
    val byRowid = c.prepare("SELECT rowid FROM content_fts WHERE content_fts MATCH ?1 ORDER BY rowid DESC LIMIT 50")
    val newest = c.prepare(
      """SELECT e.id FROM content_fts f JOIN entry e ON e.content = f.rowid WHERE content_fts MATCH ?1
        |ORDER BY e.date DESC LIMIT 50""".stripMargin)
    val queries = Seq(
      "common word"      -> corpus.words(0),
      "frequent word"    -> corpus.words(50),
      "middling word"    -> corpus.words(2000),
      "rare word"        -> corpus.words(15000),
      "two words"        -> s"${corpus.words(3)} ${corpus.words(400)}",
      "prefix"           -> s"${corpus.words(100).take(3)}*",
      "phrase"           -> s"\"${corpus.words(1)} ${corpus.words(2)}\"",
      "sender column"    -> s"participants:${corpus.words(14)}",
      "no hit"           -> "zzzzqq")
    queries.foreach { (label, q) =>
      def count(s: com.anjunar.jmail.spi.SqliteStatement) = { s.bindText(1, q); var n = 0; while s.step() do { s.long(0); n += 1 }; s.reset(); n }
      val hits = count(search)
      println(f"RESULT search $label%-14s ${Ascii(q.take(30))}%-30s $hits%2d hits: first ${runs(10)(count(search))}; by rank ${runs(5, 1)(count(ranked))}; newest first ${runs(5, 1)(count(newest))}; by rowid desc ${runs(5, 1)(count(byRowid))}")
    }
    Seq(search, ranked, newest, byRowid).foreach(_.close())
    c.close()

/** Non-ASCII as \uXXXX: the console's code page is not UTF-8. */
object Ascii:
  def apply(s: String): String = s.flatMap(ch => if ch < 128 then ch.toString else "\\" + f"u${ch.toInt}%04x")
