package com.anjunar.jmail.spi.testkit

import scala.collection.mutable

import com.anjunar.jmail.domain.Timestamp
import com.anjunar.jmail.spi.*

// Ports in memory and by hand, for the tests of the shared core: deterministic, single-threaded, on every runtime.

/** Files in memory, by directory and name; `.bak` as `writeAtomically` leaves it, locks per name. */
final class MemoryAppFiles extends AppFiles:
  val files: mutable.Map[(AppDirectory, String), Array[Byte]] = mutable.Map()
  private val locks = mutable.Set[(AppDirectory, String)]()
  var writes        = 0
  /** When set, the next write fails with this error, as a full disk would. */
  var failNextWrite = Option.empty[com.anjunar.jmail.domain.MailError]

  def text(directory: AppDirectory, name: String): Option[String] =
    files.get(directory -> name).map(String(_, java.nio.charset.StandardCharsets.UTF_8))

  def read(directory: AppDirectory, name: String): Option[Array[Byte]] = files.get(directory -> name).map(_.clone())

  def writeAtomically(directory: AppDirectory, name: String, bytes: Array[Byte]): Unit =
    failNextWrite.foreach { e =>
      failNextWrite = None
      com.anjunar.jmail.domain.MailException.raise(e)
    }
    files.get(directory -> name).foreach(old => files(directory -> s"$name.bak") = old)
    files(directory -> name) = bytes.clone()
    writes += 1

  def quarantine(directory: AppDirectory, name: String): Option[String] =
    files.remove(directory -> name).map { bytes =>
      val aside = s"$name.corrupt"
      files(directory -> aside) = bytes
      aside
    }

  def delete(directory: AppDirectory, name: String): Unit = files.remove(directory -> name)

  def lock(directory: AppDirectory, name: String): Option[FileLock] =
    if locks.contains(directory -> name) then None
    else
      locks += directory -> name
      Some(new FileLock:
        def release(): Unit = locks -= directory -> name)

  def path(directory: AppDirectory, name: String): String = s"memory:/$directory/$name"

  def freeSpace(directory: AppDirectory): Long = Long.MaxValue

/** The app thread by hand: the test is on it; `execute` queues, `runAll` drains the queue. */
final class ManualAppThread(var onAppThread: Boolean = true) extends AppThread:
  private val queue = mutable.Queue[() => Unit]()

  def isAppThread: Boolean           = onAppThread
  def execute(task: () => Unit): Unit = queue.enqueue(task)
  def pending: Int                    = queue.size

  def runAll(): Unit =
    val was = onAppThread
    onAppThread = true
    try while queue.nonEmpty do queue.dequeue()()
    finally onAppThread = was

/** Background work by hand: workers queue up, timers wait until the test advances the clock. */
final class ManualTasks extends Tasks:
  private final case class Timer(at: Long, name: String, work: () => Unit, var cancelled: Boolean)

  private val workers = mutable.Queue[(String, () => Unit)]()
  private val timers  = mutable.ArrayBuffer[Timer]()
  private var now     = 0L

  def worker(name: String, work: () => Unit): Unit   = workers.enqueue(name -> work)
  def platform(name: String, work: () => Unit): Unit = workers.enqueue(name -> work)

  def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled =
    val t = Timer(now + delayMillis, name, work, cancelled = false)
    timers += t
    new Scheduled:
      def cancel(): Unit = t.cancelled = true

  /** Names of the queued workers and of the live timers. */
  def queued: Seq[String] = workers.map(_._1).toSeq ++ timers.filterNot(_.cancelled).map(_.name)

  /** Runs every queued worker, including those the workers queue. */
  def runWorkers(): Unit = while workers.nonEmpty do workers.dequeue()._2()

  /** Moves time on; due timers run as workers. */
  def advance(millis: Long): Unit =
    now += millis
    val due = timers.filter(t => !t.cancelled && t.at <= now).sortBy(_.at)
    timers --= due
    due.foreach(t => workers.enqueue(t.name -> t.work))
    runWorkers()

/** A clock the test sets. */
final class ManualClock(var millis: Long = 0L) extends Clock:
  def now(): Timestamp       = Timestamp(millis)
  def monotonicNanos(): Long = millis * 1000000L

/** Collects log lines for assertions. */
final class MemoryLog extends Log:
  val lines: mutable.ArrayBuffer[(LogLevel, String, String)] = mutable.ArrayBuffer()
  def log(level: LogLevel, area: String, message: String, error: Option[Throwable]): Unit = lines += ((level, area, message))
  def isEnabled(level: LogLevel): Boolean = true

/** Secrets in memory; `loads` counts the reads. */
final class MemorySecretStore extends SecretStore:
  val secrets: mutable.Map[String, String] = mutable.Map()
  var loads                                = 0

  def load(key: String): Option[Array[Char]] =
    loads += 1
    secrets.get(key).map(_.toCharArray)

  def store(key: String, secret: Array[Char]): Unit = secrets(key) = String(secret)
  def remove(key: String): Unit                     = secrets.remove(key)

/** Background work at once, on the calling thread: a test runs a whole flow without pumping queues, and a blocking
  * call that waits for a callback (the resource resolver of the reading pane) completes. Timers wait for `advance`.
  */
final class InlineTasks extends Tasks:
  private val timers = ManualTasks()

  def worker(name: String, work: () => Unit): Unit   = work()
  def platform(name: String, work: () => Unit): Unit = work()
  def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled = timers.schedule(name, delayMillis, work)
  def advance(millis: Long): Unit = timers.advance(millis)
