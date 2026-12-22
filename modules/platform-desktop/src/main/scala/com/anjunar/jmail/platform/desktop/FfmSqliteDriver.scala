package com.anjunar.jmail.platform.desktop

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{SqliteConnection, SqliteDriver, SqliteStatement}

import java.lang.foreign.*
import java.lang.foreign.ValueLayout.*
import java.nio.charset.StandardCharsets.UTF_8

/** The SQLite port over FFM downcalls on SQLite's own C API (ARCHITECTURE.md 9.2, 14.2). The library is SQLite from
  * `jmail_native` under Windows and the system library elsewhere; the bindings are the same. Only downcalls: no
  * callback, no upcall (14.1). Every call is `invokeExact` on a constant handle of [[SqliteDowncalls]] with the function's address as its first argument.
  *
  * Strings cross as UTF-8 through a scratch buffer of the connection, which grows and is reused; SQLite copies bound
  * values (SQLITE_TRANSIENT), so the buffer is free again after each call. A connection belongs to one thread at a
  * time (9.6).
  */
final class FfmSqliteDriver(library: SymbolLookup) extends SqliteDriver:
  import FfmSqliteDriver.*
  private val api = Api(library)

  def version: String = api.libversion

  def compileOption(name: String): Boolean =
    val arena = Arena.ofConfined()
    try api.compileOption(arena.allocateFrom(name)) != 0
    finally arena.close()

  def open(file: String, readOnly: Boolean): SqliteConnection =
    val arena = Arena.ofConfined()
    try
      val out   = arena.allocate(ADDRESS)
      val flags = (if readOnly then OpenReadOnly else OpenReadWrite | OpenCreate) | OpenNoMutex | OpenExResCode
      val rc    = api.open(arena.allocateFrom(file), out, flags)
      val db    = out.get(ADDRESS, 0)
      if rc != Ok then
        val message = if db == MemorySegment.NULL then s"code $rc" else api.errmsg(db)
        if db != MemorySegment.NULL then api.closeQuietly(db)
        throw failure(rc, s"open $file: $message")
      Connection(api, db)
    finally arena.close()

object FfmSqliteDriver:
  /** The system's own library. Only Windows completes a name: `dlopen` wants the file. */
  def system(): FfmSqliteDriver =
    val name = Desktop.current match
      case Desktop.Windows => "winsqlite3"
      case Desktop.MacOs   => "/usr/lib/libsqlite3.dylib"
      case Desktop.Linux   => "libsqlite3.so.0"
    FfmSqliteDriver(SymbolLookup.libraryLookup(name, Arena.global()))

  def library(path: java.nio.file.Path): FfmSqliteDriver = FfmSqliteDriver(SymbolLookup.libraryLookup(path, Arena.global()))

  private[desktop] val Ok   = 0
  private[desktop] val Row  = 100
  private[desktop] val Done = 101
  private val Full          = 13
  private val NullType      = 5

  private val OpenReadOnly  = 0x00000001
  private val OpenReadWrite = 0x00000002
  private val OpenCreate    = 0x00000004
  private val OpenNoMutex   = 0x00008000
  private val OpenExResCode = 0x02000000

  /** SQLITE_TRANSIENT: SQLite copies the value before the call returns. */
  private val Transient = MemorySegment.ofAddress(-1L)

  private[desktop] def failure(rc: Int, message: String): MailException =
    MailException(if (rc & 0xff) == Full then MailError.StorageFull else MailError.Io(s"sqlite $rc: $message"))

  /** A NUL-terminated UTF-8 string at an address SQLite owns. */
  private def cString(p: MemorySegment): String =
    if p == MemorySegment.NULL then "" else p.reinterpret(Int.MaxValue).getString(0, UTF_8)

  /** The functions of SQLite as addresses, called through the constant handles of [[SqliteDowncalls]]. */
  private final class Api(lib: SymbolLookup):
    import SqliteDowncalls as D
    private def f(name: String): MemorySegment =
      lib.find(name).orElseThrow(() => MailException(MailError.Unsupported(s"sqlite symbol $name")))

    private val openF       = f("sqlite3_open_v2")
    private val closeF      = f("sqlite3_close_v2")
    private val errmsgF     = f("sqlite3_errmsg")
    private val execF       = f("sqlite3_exec")
    private val prepareF    = f("sqlite3_prepare_v2")
    private val bindInt64F  = f("sqlite3_bind_int64")
    private val bindTextF   = f("sqlite3_bind_text")
    private val bindBlobF   = f("sqlite3_bind_blob")
    private val bindNullF   = f("sqlite3_bind_null")
    private val stepF       = f("sqlite3_step")
    private val int64F      = f("sqlite3_column_int64")
    private val textF       = f("sqlite3_column_text")
    private val blobF       = f("sqlite3_column_blob")
    private val bytesF      = f("sqlite3_column_bytes")
    private val typeF       = f("sqlite3_column_type")
    private val resetF      = f("sqlite3_reset")
    private val finalizeF   = f("sqlite3_finalize")
    private val versionF    = f("sqlite3_libversion")
    private val optionF     = f("sqlite3_compileoption_used")

    def open(file: MemorySegment, out: MemorySegment, flags: Int): Int = (D.I_PPIP.invokeExact(openF, file, out, flags, MemorySegment.NULL): Int)
    def close(db: MemorySegment): Int = (D.I_P.invokeExact(closeF, db): Int)
    def exec(db: MemorySegment, sql: MemorySegment): Int =
      (D.I_PPPPP.invokeExact(execF, db, sql, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL): Int)
    def prepare(db: MemorySegment, sql: MemorySegment, length: Int, out: MemorySegment): Int =
      (D.I_PPIPP.invokeExact(prepareF, db, sql, length, out, MemorySegment.NULL): Int)
    def bindInt64(s: MemorySegment, i: Int, v: Long): Int = (D.I_PIJ.invokeExact(bindInt64F, s, i, v): Int)
    def bindText(s: MemorySegment, i: Int, p: MemorySegment, n: Int): Int = (D.I_PIPIP.invokeExact(bindTextF, s, i, p, n, Transient): Int)
    def bindBlob(s: MemorySegment, i: Int, p: MemorySegment, n: Int): Int = (D.I_PIPIP.invokeExact(bindBlobF, s, i, p, n, Transient): Int)
    def bindNull(s: MemorySegment, i: Int): Int = (D.I_PI.invokeExact(bindNullF, s, i): Int)
    def step(s: MemorySegment): Int = (D.I_P.invokeExact(stepF, s): Int)
    def int64(s: MemorySegment, c: Int): Long = (D.J_PI.invokeExact(int64F, s, c): Long)
    def text(s: MemorySegment, c: Int): MemorySegment = (D.P_PI.invokeExact(textF, s, c): MemorySegment)
    def blob(s: MemorySegment, c: Int): MemorySegment = (D.P_PI.invokeExact(blobF, s, c): MemorySegment)
    def bytes(s: MemorySegment, c: Int): Int = (D.I_PI.invokeExact(bytesF, s, c): Int)
    def columnType(s: MemorySegment, c: Int): Int = (D.I_PI.invokeExact(typeF, s, c): Int)
    def reset(s: MemorySegment): Int = (D.I_P.invokeExact(resetF, s): Int)
    def finalizeStatement(s: MemorySegment): Int = (D.I_P.invokeExact(finalizeF, s): Int)
    def compileOption(name: MemorySegment): Int = (D.I_P.invokeExact(optionF, name): Int)
    def errmsg(db: MemorySegment): String = cString(D.P_P.invokeExact(errmsgF, db): MemorySegment)
    def closeQuietly(db: MemorySegment): Unit = { val _ = close(db) }
    def libversion: String = cString(D.P_V.invokeExact(versionF): MemorySegment)

  /** A growing UTF-8 buffer, reused for every string a connection hands to SQLite. */
  private[desktop] final class Scratch:
    private var segment = Arena.ofAuto().allocate(4096)
    def put(bytes: Array[Byte], terminate: Boolean): MemorySegment =
      val need = bytes.length + (if terminate then 1 else 0)
      if need > segment.byteSize then segment = Arena.ofAuto().allocate(math.max(need.toLong, segment.byteSize * 2))
      MemorySegment.copy(bytes, 0, segment, JAVA_BYTE, 0, bytes.length)
      if terminate then segment.set(JAVA_BYTE, bytes.length.toLong, 0.toByte)
      segment

  private final class Connection(api: Api, db: MemorySegment) extends SqliteConnection:
    private[desktop] val scratch = Scratch()
    private val out              = Arena.ofAuto().allocate(ADDRESS)
    private var open             = true

    private[desktop] def check(rc: Int, what: String): Unit =
      if rc != Ok && rc != Row && rc != Done then throw failure(rc, s"$what: ${api.errmsg(db)}")

    def prepare(sql: String): SqliteStatement =
      val bytes = sql.getBytes(UTF_8)
      val rc    = api.prepare(db, scratch.put(bytes, true), bytes.length + 1, out)
      check(rc, s"prepare ${sql.take(80)}")
      Statement(api, this, out.get(ADDRESS, 0))

    def execute(sql: String): Unit =
      val rc = api.exec(db, scratch.put(sql.getBytes(UTF_8), true))
      check(rc, s"execute ${sql.take(80)}")

    def close(): Unit =
      if open then
        open = false
        val _ = api.close(db)

  private final class Statement(api: Api, connection: Connection, stmt: MemorySegment) extends SqliteStatement:
    private var open = true
    private def check(rc: Int, what: String): Unit = connection.check(rc, what)

    def bindLong(index: Int, value: Long): Unit = check(api.bindInt64(stmt, index, value), "bind")
    def bindNull(index: Int): Unit              = check(api.bindNull(stmt, index), "bind")

    def bindText(index: Int, value: String): Unit =
      val bytes = value.getBytes(UTF_8)
      check(api.bindText(stmt, index, connection.scratch.put(bytes, false), bytes.length), "bind")

    def bindBlob(index: Int, value: Array[Byte]): Unit =
      check(api.bindBlob(stmt, index, connection.scratch.put(value, false), value.length), "bind")

    def step(): Boolean =
      val rc = api.step(stmt)
      if rc == Row then true
      else if rc == Done then false
      else
        check(rc, "step")
        false

    def long(column: Int): Long = api.int64(stmt, column)

    def text(column: Int): String =
      val p = api.text(stmt, column)
      if p == MemorySegment.NULL then null
      else
        val n = api.bytes(stmt, column)
        String(p.reinterpret(n).toArray(JAVA_BYTE), UTF_8)

    def blob(column: Int): Array[Byte] =
      val p = api.blob(stmt, column)
      val n = api.bytes(stmt, column)
      if p == MemorySegment.NULL || n == 0 then Array.emptyByteArray else p.reinterpret(n).toArray(JAVA_BYTE)

    def isNull(column: Int): Boolean = api.columnType(stmt, column) == NullType

    def reset(): Unit = { val _ = api.reset(stmt) }

    def close(): Unit =
      if open then
        open = false
        val _ = api.finalizeStatement(stmt)
