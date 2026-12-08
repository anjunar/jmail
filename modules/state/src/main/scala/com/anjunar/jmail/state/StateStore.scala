package com.anjunar.jmail.state

import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{MailError, MailException, Message}
import com.anjunar.jmail.spi.{AppDirectory, AppFiles, AppThread, FileLock, Log, LogLevel, Scheduled, Tasks}
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.property.Property
import com.anjunar.scalaee.reflection.annotation.reflect

/** The one [[AppState]] tree and its file `config.json` (18.5, 14.7):
  *   - **Loading is merging**, once, on the app thread. A file the codec refuses goes aside as `config.json.corrupt`;
  *     JMail starts with defaults and shows [[startupWarning]].
  *   - **Saving is debounced** ([[scheduleSave]]), the snapshot is taken on the app thread and written by a worker,
  *     atomically with `.bak`. Snapshots carry a number; an older one never overwrites a newer one.
  *   - **One writer:** the first instance holds `config.json.lock`. A second instance reads the same file and leaves it
  *     alone. Where no lock can be taken at all, saving still runs and reports its own errors.
  *   - **A save that fails** sets [[saveFailure]] (on the app thread) and the next good one clears it.
  */
@reflect
trait StateStore:
  def state: AppState
  /** A note for the user from loading: the file was defective, could not be read, or another instance owns it. */
  def startupWarning: Option[Message]
  /** The last save failed; for a hint in the status bar. */
  def saveFailure: Property[Option[Message]]
  /** Reads `config.json` and merges it. On the app thread, once. */
  def initialize(): Unit
  /** Merges what was read before the app thread existed (14.7 step 2). On the app thread, once. */
  def initializeFrom(read: Either[MailError, Option[String]]): Unit
  def scheduleSave(): Unit
  /** Writes now and waits for it; on the app thread. For "export settings" and the smoke test. */
  def saveNow(): Unit
  /** The save on quit: the snapshot is taken now, later changes are not saved. On the app thread. */
  def queueFinalSave(): Unit
  def close(): Unit

object StateStore:
  final val FileName = "config.json"
  final val LockName = "config.json.lock"
  /** Changes within this window are written once. */
  final val DebounceMillis = 450L
  /** How long `close` waits for the final save. */
  final val FinalSaveMillis = 10000L

  /** Reads `config.json` through the port, before the app thread exists. */
  def read(files: AppFiles): Either[MailError, Option[String]] =
    try Right(files.read(AppDirectory.Config, FileName).map(String(_, UTF_8)))
    catch
      case e: MailException => Left(e.error)
      case NonFatal(e)      => Left(MailError.Io(e.toString))

@ApplicationScoped
class DefaultStateStore(codec: StateCodec, files: AppFiles, tasks: Tasks, appThread: AppThread, log: Log) extends StateStore:
  import StateStore.*

  private val appState = new AppState
  private val failure  = Property[Option[Message]](None)

  // App thread only.
  private var initialized            = false
  private var maySave                = true
  private var warning                = Option.empty[Message]
  private var lockHeld               = Option.empty[FileLock]
  private var snapshots              = 0L

  // Shared with the timers, under `guard`.
  private val guard                  = new AnyRef
  private var finishing              = false
  private var closed                 = false
  private var pending                = Option.empty[Scheduled]
  private var finalWrite             = Option.empty[java.util.concurrent.CountDownLatch]

  // Under `writing`: one write at a time, and the number of the last snapshot on disk.
  private val writing                = new AnyRef
  private var written                = 0L

  def state: AppState                         = appState
  def startupWarning: Option[Message]         = warning
  def saveFailure: Property[Option[Message]]  = failure

  def initialize(): Unit = initializeFrom(read(files))

  def initializeFrom(read: Either[MailError, Option[String]]): Unit =
    onAppThread("initialize")
    if !initialized then
      read match
        case Right(Some(raw)) =>
          try codec.merge(raw, appState)
          catch case NonFatal(e) => setAside(e)
        case Right(None)  => ()
        case Left(error) =>
          // A file that exists and cannot be read must not be overwritten with defaults.
          maySave = false
          warning = Some(Message("state.readFailed", Seq(detail(error))))
          log.log(LogLevel.Error, "state", s"config.json could not be read: ${detail(error)}")
      takeLock()
      initialized = true

  private def setAside(cause: Throwable): Unit =
    log.log(LogLevel.Warn, "state", "config.json is defective and goes aside", Some(cause))
    try
      files.quarantine(AppDirectory.Config, FileName) match
        case Some(aside) => warning = Some(Message("state.corrupt", Seq(files.path(AppDirectory.Config, aside))))
        case None        => ()
    catch
      case NonFatal(e) =>
        maySave = false
        warning = Some(Message("state.readFailed", Seq(e.toString)))

  private def takeLock(): Unit =
    try
      files.lock(AppDirectory.Config, LockName) match
        case Some(lock) => lockHeld = Some(lock)
        case None =>
          maySave = false
          if warning.isEmpty then warning = Some(Message("state.secondInstance"))
    catch case NonFatal(e) => log.log(LogLevel.Warn, "state", "no lock for config.json", Some(e))

  def scheduleSave(): Unit =
    if initialized && maySave then
      guard.synchronized {
        if !finishing && !closed then
          pending.foreach(_.cancel())
          pending = Some(tasks.schedule("state-save", DebounceMillis, () => appThread.runOrEnqueue(() => snapshotAndWrite())))
      }

  private def snapshotAndWrite(): Unit =
    val ready = guard.synchronized {
      pending = None
      !finishing && !closed
    }
    if ready then
      val (number, json) = snapshot()
      tasks.worker("state-write", () => write(number, json))

  def queueFinalSave(): Unit =
    onAppThread("queueFinalSave")
    val last = Option.when(initialized && maySave)(snapshot())
    guard.synchronized {
      if !finishing && !closed then
        finishing = true
        pending.foreach(_.cancel())
        pending = None
        last.foreach { (number, json) =>
          val done = java.util.concurrent.CountDownLatch(1)
          finalWrite = Some(done)
          tasks.worker("state-write", () => try write(number, json) finally done.countDown())
        }
    }

  def saveNow(): Unit =
    onAppThread("saveNow")
    if initialized && maySave then
      val (number, json) = snapshot()
      write(number, json)

  private def snapshot(): (Long, String) =
    snapshots += 1
    (snapshots, codec.write(appState))

  /** On any thread: the newest snapshot wins. */
  private def write(number: Long, json: String): Unit =
    val outcome = writing.synchronized {
      if number <= written then None
      else
        val result =
          try
            files.writeAtomically(AppDirectory.Config, FileName, json.getBytes(UTF_8))
            written = number
            None
          catch
            case e: MailException => Some(e.error)
            case NonFatal(e)      => Some(MailError.Io(e.toString))
        Some(result)
    }
    outcome.foreach { error =>
      error.foreach(e => log.log(LogLevel.Error, "state", s"config.json could not be saved: ${detail(e)}"))
      val shown = error.map(e => Message("state.saveFailed", Seq(detail(e))))
      appThread.runOrEnqueue(() => if failure.get != shown then failure.set(shown))
    }

  /** Waits for the final save, if one is queued: workers do not keep the process alive, and the state must reach the
    * disk before JMail ends (14.7, step 7).
    */
  def close(): Unit =
    guard.synchronized(finalWrite).foreach { done =>
      if !done.await(FinalSaveMillis, java.util.concurrent.TimeUnit.MILLISECONDS) then
        log.log(LogLevel.Error, "state", s"the final save did not finish within $FinalSaveMillis ms")
    }
    guard.synchronized {
      closed = true
      pending.foreach(_.cancel())
      pending = None
      // A write still running is an atomic move: giving up the lock now cannot tear the file.
      lockHeld.foreach(lock =>
        try lock.release()
        catch case NonFatal(_) => ()
      )
      lockHeld = None
    }

  private def onAppThread(what: String): Unit =
    require(appThread.isAppThread, s"StateStore.$what runs on the app thread")

  private def detail(error: MailError): String = error match
    case MailError.Io(text) => text
    case MailError.StorageFull => "storage full"
    case other              => other.toString
