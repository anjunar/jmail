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

  /** Where a database goes: a real folder for the tests of the store, else a name that opens nothing. */
  var dataDirectory = Option.empty[String]

  def path(directory: AppDirectory, name: String): String =
    dataDirectory.filter(_ => directory == AppDirectory.Data).fold(s"memory:/$directory/$name")(d => s"$d/$name")

  def freeSpace(directory: AppDirectory): Long = Long.MaxValue

/** The app thread by hand: the test is on it; `execute` queues, `runAll` drains the queue. */
final class ManualAppThread(var onAppThread: Boolean = true) extends AppThread:
  private val queue = mutable.Queue[() => Unit]()

  def isAppThread: Boolean           = onAppThread
  // Other threads may queue (a store's writer, a resolver of the reading pane); only the test drains.
  def execute(task: () => Unit): Unit = queue.synchronized(queue.enqueue(task))
  def pending: Int                    = queue.synchronized(queue.size)

  def runAll(): Unit =
    val was = onAppThread
    onAppThread = true
    try
      var next = queue.synchronized(if queue.isEmpty then None else Some(queue.dequeue()))
      while next.isDefined do
        next.get()
        next = queue.synchronized(if queue.isEmpty then None else Some(queue.dequeue()))
    finally onAppThread = was

/** Background work by hand: workers queue up, timers wait until the test advances the clock. */
final class ManualTasks extends Tasks:
  private final case class Timer(at: Long, name: String, work: () => Unit, var cancelled: Boolean)

  private val workers = mutable.Queue[(String, () => Unit)]()
  private val timers  = mutable.ArrayBuffer[Timer]()
  private var now     = 0L

  def worker(name: String, work: () => Unit): Unit   = workers.enqueue(name -> work)
  /** A real thread: platform work runs long (a store's writer, an IDLE watch) and would block the test. */
  def platform(name: String, work: () => Unit): Unit = ManualPorts.daemon(name, work)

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

/** Notifications in memory: what is shown now, what was shown, and a click. */
final class MemoryNotifier extends Notifier:
  private var activate = () => ()
  var shown            = Option.empty[Notification]
  val told: mutable.ArrayBuffer[Notification] = mutable.ArrayBuffer()

  def show(notification: Notification, activated: () => Unit): Unit =
    shown = Some(notification)
    told += notification
    activate = activated

  def withdraw(): Unit = shown = None

  def click(): Unit = if shown.isDefined then activate()

/** Background work at once, on the calling thread: a test runs a whole flow without pumping queues, and a blocking
  * call that waits for a callback (the resource resolver of the reading pane) completes. Timers wait for `advance`.
  */
final class InlineTasks extends Tasks:
  private val timers = ManualTasks()

  def worker(name: String, work: () => Unit): Unit   = work()
  def platform(name: String, work: () => Unit): Unit = ManualPorts.daemon(name, work)
  def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled = timers.schedule(name, delayMillis, work)
  def advance(millis: Long): Unit = timers.advance(millis)

/** Background work on the test thread, off the app thread: a worker waits in `app`'s queue and runs in `runAll`, after
  * the listener that started it, with `app` saying it is not the app thread; so a store accepts its reads and writes, and
  * what it hands back to the app thread runs in the same `runAll`. `platform` threads are real (a store's writer).
  */
final class OffAppTasks(app: ManualAppThread) extends Tasks:
  private val timers = ManualTasks()

  private def off(work: () => Unit): Unit =
    val was = app.onAppThread
    app.onAppThread = false
    try work()
    finally app.onAppThread = was

  def worker(name: String, work: () => Unit): Unit   = app.execute(() => off(work))
  def platform(name: String, work: () => Unit): Unit = ManualPorts.daemon(name, work)
  def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled = timers.schedule(name, delayMillis, () => off(work))
  def advance(millis: Long): Unit = timers.advance(millis)

private object ManualPorts:
  def daemon(name: String, work: () => Unit): Unit =
    val t = new Thread(() => work(), name)
    t.setDaemon(true)
    t.start()