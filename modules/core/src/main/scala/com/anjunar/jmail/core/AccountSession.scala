package com.anjunar.jmail.core

import scala.collection.mutable
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{Cancel, MailError, MailException}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.store.{FolderChanges, MailIndex, MailStore}
import com.anjunar.scalaee.property.{ListProperty, Property}

/** The state of an account as the user sees it (10.2). */
enum AccountStatus:
  /** Not used yet, or closed. */
  case Idle
  case Connecting
  case Connected
  /** No connection; the next attempt follows by itself after `retryMillis`. */
  case Offline(error: MailError, retryMillis: Long)
  /** The server refused the login, or no secret is stored: waits for the user. */
  case LoginNeeded(serverText: String)
  /** An error waiting does not cure: an untrusted certificate, a broken server, a protocol without backend. */
  case Failed(error: MailError)

object AccountStatus:
  /** What the error of a call means for the account; None when it belongs to the call alone (a folder or message gone,
    * a refused command, a limit) and the account stays as it was.
    */
  def after(error: MailError, retryMillis: Long): Option[AccountStatus] = error match
    case MailError.Unreachable(_) | MailError.Timeout(_)                        => Some(Offline(error, retryMillis))
    case MailError.AuthenticationFailed(text)                                   => Some(LoginNeeded(text))
    case MailError.AccessExpired(text)                                          => Some(LoginNeeded(text))
    case MailError.Untrusted(_, _) | MailError.ProtocolViolation(_)             => Some(Failed(error))
    case _: MailError.Unsupported                                               => None
    case MailError.FolderNotFound(_) | MailError.MessageGone(_) | MailError.Rejected(_) | MailError.QuotaExceeded(_) |
        MailError.LimitExceeded(_, _) | MailError.Cancelled | MailError.StorageFull | MailError.Io(_) =>
      None

/** One page of a folder without the store: the envelopes the server reported new, newest first, and what changed. The
  * token goes into the next call; `more` says that the round is not finished (10.3).
  */
final case class FolderPage(
    envelopes: Seq[RemoteEnvelope],
    updated: Seq[RemoteFlagChange],
    destroyed: Seq[RemoteId],
    next: SyncToken,
    more: Boolean,
    reset: Boolean)

/** What a sync step did: the store's id of the folder, whether the server holds more, how many messages arrived. */
final case class SyncStep(folder: String, more: Boolean, arrived: Int)

/** Jobs one at a time, in order, on workers of [[Tasks]]: a [[MailBackend]] serves one thread at a time (8.1). A job
  * handles its own errors.
  */
final class SerialWork(name: String, tasks: Tasks):
  private val guard   = new AnyRef
  private val queue   = mutable.Queue[() => Unit]()
  private var running = false

  def submit(job: () => Unit): Unit =
    val start = guard.synchronized {
      queue.enqueue(job)
      val idle = !running
      running = true
      idle
    }
    if start then tasks.worker(name, () => drain())

  private def drain(): Unit =
    var next = take()
    while next.isDefined do
      next.get()
      next = take()

  private def take(): Option[() => Unit] = guard.synchronized {
    if queue.isEmpty then
      running = false
      None
    else Some(queue.dequeue())
  }

/** The session of one account (10.2): no bean, but an object of the factory [[Accounts]]. It owns the backend, which it
  * opens on first use and calls on one worker at a time, and it shows the account's state as holders on the app thread.
  * A lost connection is tried again by itself, after growing pauses; a refused login waits for the user.
  *
  * Without the store (phase 1, XR-M8) it hands pages of a folder to the caller; the SyncEngine takes that over.
  * Every method is called on the app thread, and every callback arrives there.
  */
final class AccountSession(
    val id: String,
    open: () => MailBackend,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    mail: MailStore):
  import AccountSession.*

  val status: Property[AccountStatus]                      = Property[AccountStatus](AccountStatus.Idle)
  val folders: ListProperty[RemoteFolder]                  = ListProperty[RemoteFolder]()
  val capabilities: Property[Option[BackendCapabilities]] = Property[Option[BackendCapabilities]](None)

  private val work   = SerialWork(s"account-$id", tasks)
  private val cancel = Cancel()

  // The worker of `work` only.
  private var backend = Option.empty[MailBackend]

  // The app thread only.
  private var failures   = 0
  private var retryTimer = Option.empty[Scheduled]
  private var closed     = false

  /** Connects and lists the folders. */
  def connect(): Unit = refreshFolders()

  def refreshFolders(): Unit =
    call(_.folders(cancel)) {
      case Right(listing) => folders.setAll(listing.folders)
      case Left(_)        => ()
    }

  /** The next page of a folder: from the newest message when `since` is None. */
  def browse(folder: RemoteFolder, since: Option[SyncToken], limit: Int)(done: Either[MailError, FolderPage] => Unit): Unit =
    call { b =>
      val batch     = b.changes(folder, since, limit, cancel)
      val envelopes = if batch.created.isEmpty then Nil else b.envelopes(folder, batch.created, cancel)
      FolderPage(envelopes, batch.updated, batch.destroyed, batch.next, batch.more, batch.reset)
    }(done)

  /** One step of a folder's sync into the store (10.3, 10.4): the changes since the folder's token, the envelopes of
    * what is new, all with the next token in one transaction. The first step brings the newest messages, the next
    * ones older messages and what changed; the store's bus tells the list.
    */
  def sync(folder: RemoteFolder, limit: Int)(done: Either[MailError, SyncStep] => Unit): Unit =
    call { b =>
      val local      = mail.write(MailIndex.folder(id, folder))
      val (token, _) = mail.read(MailIndex.syncState(local))
      val batch      = b.changes(folder, token, limit, cancel)
      val envelopes  = if batch.created.isEmpty then Nil else b.envelopes(folder, batch.created, cancel)
      mail.write(MailIndex.apply(local,
        FolderChanges(envelopes, batch.updated, batch.destroyed, batch.next, batch.more, batch.reset)))
      SyncStep(local, batch.more, envelopes.size)
    }(done)

  /** The bytes of a message or one of its parts. `sink` is called on the worker. */
  def content(folder: RemoteFolder, message: RemoteId, part: PartPath, sink: ByteSink)(done: Either[MailError, Unit] => Unit): Unit =
    call(_.content(folder, message, part, sink, cancel))(done)

  /** After the user entered a password or confirmed a certificate, or pressed "try again": now, not after the pause. */
  def retryNow(): Unit =
    cancelRetry()
    failures = 0
    refreshFolders()

  def close(): Unit =
    if !closed then
      closed = true
      cancel.cancel()
      cancelRetry()
      work.submit { () =>
        backend.foreach(b =>
          try b.close()
          catch case NonFatal(e) => log.log(LogLevel.Debug, "account", s"$id: close failed", Some(e))
        )
        backend = None
      }
      status.set(AccountStatus.Idle)

  private def call[A](body: MailBackend => A)(done: Either[MailError, A] => Unit): Unit =
    if closed then done(Left(MailError.Cancelled))
    else
      if status.get != AccountStatus.Connected then status.set(AccountStatus.Connecting)
      work.submit { () =>
        val result: Either[Failure, (A, BackendCapabilities)] =
          opened() match
            case Left(error) => Left(Failure(error, opening = true))
            case Right(b) =>
              try
                val value = body(b)
                Right((value, b.capabilities))
              catch
                case e: MailException => Left(Failure(e.error, opening = false))
                case NonFatal(e) =>
                  log.log(LogLevel.Error, "account", s"$id: unexpected failure", Some(e))
                  Left(Failure(MailError.ProtocolViolation(e.toString), opening = false))
        appThread.runOrEnqueue { () =>
          settle(result.map(_._2))
          done(result.map(_._1).left.map(_.error))
        }
      }

  /** On the worker: the backend, opened on first use. */
  private def opened(): Either[MailError, MailBackend] =
    try
      cancel.check()
      Right(backend.getOrElse {
        val b = open()
        backend = Some(b)
        b
      })
    catch
      case e: MailException => Left(e.error)
      case NonFatal(e) =>
        log.log(LogLevel.Error, "account", s"$id: no backend", Some(e))
        Left(MailError.Unsupported(e.toString))

  private def settle(result: Either[Failure, BackendCapabilities]): Unit =
    if !closed then
      result match
        case Right(caps) =>
          failures = 0
          cancelRetry()
          if capabilities.get != Some(caps) then capabilities.set(Some(caps))
          if status.get != AccountStatus.Connected then status.set(AccountStatus.Connected)
        case Left(Failure(MailError.Cancelled, _)) => ()
        case Left(Failure(error, true)) =>
          log.log(LogLevel.Warn, "account", s"$id: no backend: ${kind(error)}")
          status.set(AccountStatus.Failed(error))
        case Left(Failure(error, false)) =>
          AccountStatus.after(error, retryDelay(failures + 1)) match
            case Some(offline @ AccountStatus.Offline(_, delay)) =>
              failures += 1
              status.set(offline)
              scheduleRetry(delay)
            case Some(other) =>
              log.log(LogLevel.Warn, "account", s"$id: ${kind(error)}")
              status.set(other)
            case None =>
              // The call failed, the account did not; a call that started while offline settles it back.
              if status.get == AccountStatus.Connecting then status.set(AccountStatus.Connected)

  private def scheduleRetry(delay: Long): Unit =
    cancelRetry()
    retryTimer = Some(tasks.schedule(s"account-$id-retry", delay, () =>
      appThread.runOrEnqueue { () =>
        retryTimer = None
        if !closed then refreshFolders()
      }))

  private def cancelRetry(): Unit =
    retryTimer.foreach(_.cancel())
    retryTimer = None

object AccountSession:
  /** A failed call; `opening`: the backend could not even be made. */
  private final case class Failure(error: MailError, opening: Boolean)

  final val FirstRetryMillis = 2000L
  final val MaxRetryMillis   = 300000L

  /** 2 s, 4 s, 8 s ... up to five minutes. */
  def retryDelay(failures: Int): Long =
    val doublings = math.min(math.max(failures - 1, 0), 20)
    math.min(FirstRetryMillis << doublings, MaxRetryMillis)

  /** The kind of an error for the log, without server texts (18.6). */
  private def kind(error: MailError): String = error match
    case MailError.Untrusted(reason, _) => s"untrusted ($reason)"
    case other                          => other.toString.takeWhile(_ != '(')
