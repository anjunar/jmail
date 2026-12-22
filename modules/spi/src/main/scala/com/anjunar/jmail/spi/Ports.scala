package com.anjunar.jmail.spi

import com.anjunar.scalaee.reflection.annotation.reflect

import com.anjunar.jmail.domain.Timestamp

// The platform ports of 13.1 that phase 1 needs. Blocking, without Properties and without platform types (13.4).

/** The directories of the application (14.4). */
enum AppDirectory:
  /** `config.json` and the lock beside it. */
  case Config
  /** The database. */
  case Data
  /** The blob store (9.4). */
  case Blobs
  case Cache
  case Logs

/** Held while a process owns a file; `release` gives it up. */
trait FileLock:
  def release(): Unit

/** Files of the application, by directory and plain name (no separators): the shared core has no `java.nio.file`
  * (5.3). The desktop maps the directories to the user profile, the phones to the app's own folders.
  */
@reflect
trait AppFiles:
  /** The bytes of a file; None when it does not exist. */
  def read(directory: AppDirectory, name: String): Option[Array[Byte]]

  /** Writes atomically: a temporary file, then a move; the previous version stays as `name.bak` (18.5). */
  def writeAtomically(directory: AppDirectory, name: String, bytes: Array[Byte]): Unit

  /** Moves a defective file aside; the new name, or None when there was no file. */
  def quarantine(directory: AppDirectory, name: String): Option[String]

  def delete(directory: AppDirectory, name: String): Unit

  /** An exclusive lock through the file `name`, None when another process holds it. */
  def lock(directory: AppDirectory, name: String): Option[FileLock]

  /** The absolute path of a file, for what opens files itself (the SQLite driver). */
  def path(directory: AppDirectory, name: String): String

  /** Free bytes on the volume of a directory. */
  def freeSpace(directory: AppDirectory): Long

/** Secrets per account (13.1): the credential manager of the system, the keystore, the key chain. Keys look like
  * `jmail/<account>`; nothing else in JMail holds a secret (18.5).
  */
@reflect
trait SecretStore:
  def load(key: String): Option[Array[Char]]
  def store(key: String, secret: Array[Char]): Unit
  def remove(key: String): Unit

/** Hashes and keys for SCRAM, the blob store and PKCE (13.1). */
@reflect
trait Crypto:
  def sha256(bytes: Array[Byte]): Array[Byte]
  def hmacSha256(key: Array[Byte], data: Array[Byte]): Array[Byte]
  def pbkdf2Sha256(password: Array[Byte], salt: Array[Byte], iterations: Int, bytes: Int): Array[Byte]
  def random(bytes: Int): Array[Byte]

/** A timer that has not fired yet; `cancel` keeps it from firing. */
trait Scheduled:
  def cancel(): Unit

/** Background work (13.1, 18.3): virtual threads on the desktop, a bounded pool on the phones. */
@reflect
trait Tasks:
  /** A worker for blocking work: account sessions, sync, sending. */
  def worker(name: String, work: () => Unit): Unit

  /** A platform thread, for work that holds native calls (FFM downcalls pin a virtual thread's carrier). */
  def platform(name: String, work: () => Unit): Unit

  /** Runs `work` on a worker after `delayMillis`. */
  def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled

/** The thread of the user interface (18.3): the FX application thread, the main looper, the main queue. The whole
  * Property graph lives on it; background threads hand over through this port and never write a Property.
  */
@reflect
trait AppThread:
  def isAppThread: Boolean
  def execute(task: () => Unit): Unit
  def runOrEnqueue(task: () => Unit): Unit = if isAppThread then task() else execute(task)

/** Time (13.1); in tests set by hand. No `java.time` in the core (5.3). */
@reflect
trait Clock:
  def now(): Timestamp
  /** For intervals only; its zero means nothing. */
  def monotonicNanos(): Long

/** What a notification says (13.1): a title and a text, as the system shows them. */
final case class Notification(title: String, text: String)

/** Notifications of the system (13.1). Neither method blocks, and neither fails: a system that shows nothing is no
  * reason to stop. Actions come later.
  */
@reflect
trait Notifier:
  /** Shows a notification in place of the one before. `activated` is called when the user clicks it, on any thread. */
  def show(notification: Notification, activated: () => Unit): Unit

  /** Takes back what is shown. */
  def withdraw(): Unit

  /** The number of unread messages on the program's icon (10.7), 0 for none, where the desktop takes it from the program.
    * Windows takes it from the window: there it is the view's.
    */
  def unread(count: Int): Unit = ()

enum LogLevel:
  case Debug, Info, Warn, Error

/** Logging (18.6). Never contents, subjects or credentials; accounts and folders appear as ids. */
@reflect
trait Log:
  def log(level: LogLevel, area: String, message: String, error: Option[Throwable] = None): Unit
  def isEnabled(level: LogLevel): Boolean

object Log:
  /** Says nothing: for tests and for the time before the log is up. */
  val silent: Log = new Log:
    def log(level: LogLevel, area: String, message: String, error: Option[Throwable]): Unit = ()
    def isEnabled(level: LogLevel): Boolean = false
