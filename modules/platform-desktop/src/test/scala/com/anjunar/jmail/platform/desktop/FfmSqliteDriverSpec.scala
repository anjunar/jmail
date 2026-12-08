package com.anjunar.jmail.platform.desktop

import com.anjunar.jmail.domain.{MailError, MailException}
import org.scalatest.funsuite.AnyFunSuite

class FfmSqliteDriverSpec extends AnyFunSuite:
  private val driver = FfmSqliteDriver.system()

  test("values of every kind make the round trip") {
    val c = driver.open(":memory:", readOnly = false)
    try
      c.execute("CREATE TABLE t (n INTEGER, s TEXT, b BLOB)")
      val insert = c.prepare("INSERT INTO t VALUES (?1, ?2, ?3)")
      insert.bindLong(1, Long.MaxValue); insert.bindText(2, "Grüße 😀 \u0000x"); insert.bindBlob(3, Array[Byte](0, 1, -1))
      assert(!insert.step())
      insert.reset()
      insert.bindNull(1); insert.bindText(2, ""); insert.bindBlob(3, Array.emptyByteArray)
      assert(!insert.step())
      insert.close()
      val select = c.prepare("SELECT n, s, b FROM t ORDER BY rowid")
      assert(select.step())
      assert(select.long(0) == Long.MaxValue)
      assert(select.text(1) == "Grüße 😀 \u0000x")
      assert(select.blob(2).toSeq == Seq[Byte](0, 1, -1))
      assert(select.step())
      assert(select.isNull(0))
      assert(select.text(1) == "")
      assert(!select.step())
      select.close()
    finally c.close()
  }

  test("errors arrive as MailError.Io with SQLite's message") {
    val c = driver.open(":memory:", readOnly = false)
    try
      val e = intercept[MailException](c.prepare("SELEKT 1"))
      e.error match
        case MailError.Io(detail) => assert(detail.contains("syntax error"), detail)
        case other                => fail(other.toString)
    finally c.close()
  }

  test("FTS5 is there") {
    val c = driver.open(":memory:", readOnly = false)
    try
      c.execute("CREATE VIRTUAL TABLE f USING fts5(body, content='', tokenize='unicode61 remove_diacritics 2')")
      c.execute("INSERT INTO f(rowid, body) VALUES (7, 'Grüße aus Köln')")
      val q = c.prepare("SELECT rowid FROM f WHERE f MATCH 'kOln'")
      assert(q.step() && q.long(0) == 7)
      q.close()
    finally c.close()
  }
