package com.anjunar.jmail.store

import java.util.Properties
import java.util.concurrent.{CountDownLatch, LinkedBlockingQueue}

import scala.collection.mutable
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{AppDirectory, AppFiles, AppThread, Log, LogLevel, Tasks}
import com.anjunar.scalaee.cdi.inject.Singleton
import com.anjunar.scalaee.orm.{Database, Session}
import com.anjunar.scalaee.orm.sqlite.Sqlite
import com.anjunar.scalaee.orm.sqlite.jdbc.SqliteJdbcSource
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.reflection.annotation.reflect

/** What changed in one or more commits, as the change bus delivers it on the app thread (9.7): the folders whose
  * entries changed, by the store's id. A view model asks its window again.
  */
final case class StoreChange(folders: Set[String])

/** A write in progress: its session, and what it changes for the bus. */
final class Writing private[store] (val session: Session):
  private[store] val folders = mutable.Set[String]()
  def touched(folder: String): Unit = folders += folder

/** The local store (9): SQLite under Scala EE ORM. One writer, a platform thread (9.6), takes `write` jobs in order, each
  * one transaction; `read` opens a read-only session on the caller's thread over the reader pool. Neither may run on
  * the app thread: the list asks on a worker and gets its answer back on the app thread. After each commit the bus
  * delivers what changed (9.7).
  */
@reflect
trait MailStore:
  def read[A](body: Session ?=> A): A
  def write[A](body: Writing ?=> A): A
  /** Called on the app thread after commits; several commits may arrive as one change. */
  def observe(listener: StoreChange => Unit): Subscription
  def close(): Unit

object MailStore:
  final val FileName = "mail.db"

@Singleton // no proxy: `read` and `write` take context functions, which a generated proxy cannot forward
class SqliteMailStore(files: AppFiles, tasks: Tasks, appThread: AppThread, log: Log) extends MailStore:
  private val guard = new AnyRef

  // Under `guard`.
  private var opened   = Option.empty[(SqliteJdbcSource, Database)]
  private var running  = false
  private var closed   = false
  private val pending  = mutable.Set[String]()
  private var flushing = false

  // The app thread only.
  private val listeners = mutable.ArrayBuffer[StoreChange => Unit]()

  private val jobs = LinkedBlockingQueue[Job]()

  private final class Job(val run: Database => Unit):
    val done = CountDownLatch(1)

  def read[A](body: Session ?=> A): A =
    checkThread("read")
    database().readOnlySession(body)

  def write[A](body: Writing ?=> A): A =
    checkThread("write")
    val db = database()
    var result  = Option.empty[A]
    var failure = Option.empty[Throwable]
    val job = Job { d =>
      try
        d.session {
          val w = Writing(Session.current)
          result = Some(Session.current.transaction(body(using w)))
          announce(w.folders.toSet)
        }
      catch case NonFatal(e) => failure = Some(e)
    }
    guard.synchronized {
      if closed then throw MailException(MailError.Io("the store is closed"))
      if !running then
        running = true
        tasks.platform("store-writer", () => writer(db))
      jobs.put(job)
    }
    job.done.await()
    failure.foreach {
      case e: MailException => throw e
      case e =>
        log.log(LogLevel.Error, "store", "write failed", Some(e))
        throw MailException(MailError.Io(e.toString))
    }
    result.get

  def observe(listener: StoreChange => Unit): Subscription =
    listeners += listener
    Subscription.onClose { val _ = listeners -= listener }

  /** After the writes queued before it; then the connections close. */
  def close(): Unit =
    val (source, writing) = guard.synchronized {
      closed = true
      val s = opened.map(_._1)
      opened = None
      (s, running)
    }
    if writing then
      val stop = Job(_ => throw StopWriter())
      guard.synchronized(jobs.put(stop))
      stop.done.await()
    source.foreach(s => try s.close() catch case NonFatal(e) => log.log(LogLevel.Debug, "store", "close failed", Some(e)))

  private final class StopWriter extends RuntimeException

  private def writer(db: Database): Unit =
    var go = true
    while go do
      val job = jobs.take()
      try job.run(db)
      catch case _: StopWriter => go = false
      finally job.done.countDown()

  private def announce(folders: Set[String]): Unit =
    if folders.nonEmpty then
      val schedule = guard.synchronized {
        pending ++= folders
        val start = !flushing
        flushing = true
        start
      }
      if schedule then appThread.execute(() => flush())

  private def flush(): Unit =
    val change = guard.synchronized {
      val c = StoreChange(pending.toSet)
      pending.clear()
      flushing = false
      c
    }
    listeners.toVector.foreach(l =>
      try l(change)
      catch case NonFatal(e) => log.log(LogLevel.Error, "store", "listener failed", Some(e)))

  private def checkThread(what: String): Unit =
    if appThread.isAppThread then throw IllegalStateException(s"store $what on the app thread")

  /** Opens the database on first use and brings its schema up to date. */
  private def database(): Database = guard.synchronized {
    if closed then throw MailException(MailError.Io("the store is closed"))
    opened.map(_._2).getOrElse {
      val props = Properties()
      props.setProperty("synchronous", "NORMAL")
      val source = SqliteJdbcSource("jdbc:sqlite:" + files.path(AppDirectory.Data, MailStore.FileName), props)
      val db     = Database(source, dialect = Sqlite.dialect)
      try Schema.migrate(db, source)
      catch
        case NonFatal(e) =>
          source.close()
          log.log(LogLevel.Error, "store", "schema failed", Some(e))
          throw MailException(MailError.Io(e.toString))
      opened = Some(source -> db)
      db
    }
  }
