package com.anjunar.jmail.spi

import com.anjunar.scalaee.reflection.annotation.reflect

// The SQLite driver port (ARCHITECTURE.md 9.2): the core of SQLite's C API, open, prepare, bind, step, read. No
// callbacks, so that the desktop gets by with FFM downcalls (14.1). Blocking; one connection belongs to one thread at a
// time (9.6). Failures are raised as MailException: SQLITE_FULL as StorageFull, everything else as Io with SQLite's
// message.

@reflect
trait SqliteDriver:
  def open(file: String, readOnly: Boolean): SqliteConnection

trait SqliteConnection:
  def prepare(sql: String): SqliteStatement
  /** Runs one or more statements without results (schema, pragmas, BEGIN/COMMIT). */
  def execute(sql: String): Unit
  def close(): Unit

trait SqliteStatement:
  /** Parameters count from 1, as in SQLite. */
  def bindLong(index: Int, value: Long): Unit
  def bindText(index: Int, value: String): Unit
  def bindBlob(index: Int, value: Array[Byte]): Unit
  def bindNull(index: Int): Unit
  /** true: a row is ready; false: the statement is done. */
  def step(): Boolean
  /** Columns count from 0, as in SQLite. */
  def long(column: Int): Long
  def text(column: Int): String
  def blob(column: Int): Array[Byte]
  def isNull(column: Int): Boolean
  /** Back to before the first step; bindings stay. */
  def reset(): Unit
  def close(): Unit
