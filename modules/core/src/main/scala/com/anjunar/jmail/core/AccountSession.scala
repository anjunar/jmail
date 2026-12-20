package com.anjunar.jmail.core

import scala.collection.mutable
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{Address, Cancel, Flags, FolderRole, MailError, MailException, Message, SystemFlag}
import com.anjunar.jmail.mime.{MimeWriter, OutgoingMessage}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.store.{FolderChanges, MailIndex, MailStore, OperationKind, Operations, Outbox, OutboxAfter, OutboxItem,
  QueuedOperation, Writing}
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

/** A message that just came: the store's id of its entry, its sender and subject. */
final case class ArrivedMessage(entry: String, from: Seq[Address], subject: String)

/** New mail in the inbox of an account (10.7), newest first: unread, and not in the store before. */
final case class Arrival(account: String, folder: RemoteFolder, messages: Seq[ArrivedMessage])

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
  * It syncs folders into the store and keeps what was read in the blob store, so that the folders, the list and read
  * mail stand without a network; the SyncEngine of phase 2 takes the loop over. Every method but `content` is called
  * on the app thread, and every callback arrives there.
  */
final class AccountSession(
    val id: String,
    open: () => MailBackend,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    mail: MailStore,
    report: Message => Unit = _ => (),
    /** The outgoing side (8.5): a submission per round of the outbox. */
    submission: () => MailSubmission = () => MailException.raise(MailError.Unsupported("sending")),
    /** Milliseconds since the epoch: when a message in the outbox is due. */
    now: () => Long = () => System.currentTimeMillis(),
    /** New mail came into the inbox, whatever asked for the sync. */
    arrived: Arrival => Unit = _ => ()):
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
  @volatile private var closed = false
  /** The server listed the folders in this session: the store's listing no longer counts. */
  private var listedByServer = false

  /** Connects and lists the folders. What the store holds of the last listing shows first, so that the tree stands
    * without a network (phase 1); the server's listing replaces it.
    */
  def connect(): Unit =
    tasks.worker(s"account-$id-listed", () =>
      val stored =
        try
          mail.write(Operations.recover(id))
          mail.write(Outbox.recover(id))
          mail.read(MailIndex.listed(id))
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Warn, "account", s"$id: no stored folders: ${e.getClass.getSimpleName}")
            Vector.empty
      appThread.runOrEnqueue { () =>
        if !closed && !listedByServer && stored.nonEmpty then folders.setAll(stored)
        // The outbox needs no incoming server: what waits goes now.
        flushOutbox()
      }
    )
    refreshFolders()

  def refreshFolders(): Unit = list(_ => ())

  /** Writes what this session learned from its server. Nothing once it is closed: the writer takes one job after the
    * other, so what removes the account's mail after `close` has the last word.
    */
  private def learned[A](body: Writing ?=> A): A = mail.write {
    cancel.check()
    body
  }

  private def list(done: Either[MailError, Unit] => Unit): Unit =
    call { b =>
      val listing = b.folders(cancel)
      try learned(MailIndex.list(id, listing.folders))
      catch case NonFatal(e) => log.log(LogLevel.Warn, "account", s"$id: listing not stored: ${e.getClass.getSimpleName}")
      listing
    } {
      case Right(listing) =>
        listedByServer = true
        folders.setAll(listing.folders)
        // In contact again: what was queued meanwhile goes now, and the inbox is watched.
        flushOperations()
        flushOutbox()
        startWatch()
        done(Right(()))
      case Left(error) => done(Left(error))
    }

  /** The user asks for mail now: connects at once if need be, lists the folders, sends what waits, and syncs the inbox
    * and `also` (the folder on screen). `done` comes once, with the first error.
    */
  def fetch(also: Option[String])(done: Either[MailError, Unit] => Unit): Unit =
    cancelRetry()
    failures = 0
    list {
      case Left(error) => done(Left(error))
      case Right(_)    =>
        def steps(folder: RemoteFolder, left: Int, rest: List[RemoteFolder]): Unit =
          sync(folder, HintLimit, fresh = left == FetchSteps) {
            case Right(step) if step.more && left > 1 => steps(folder, left - 1, rest)
            case Right(_)                             => next(rest)
            case Left(error)                          => done(Left(error))
          }
        def next(which: List[RemoteFolder]): Unit = which match
          case folder :: rest => steps(folder, FetchSteps, rest)
          case Nil            => done(Right(()))
        next(folders.snapshot.filter(f => f.role == FolderRole.Inbox || (f.selectable && also.contains(f.id))).toList)
    }

  // --- new mail (10.7) ---------------------------------------------------------------------------------------------

  // The app thread only.
  private var watching      = Option.empty[Watch]
  private var watchTimer    = Option.empty[Scheduled]
  private var watchFailures = 0
  private var hintSyncing   = false
  private var hintAgain     = false

  /** IDLE on the inbox while the account is in contact, on a thread of its own; a server without IDLE is looked at
    * every few minutes. Each hint syncs the folder into the store, whose bus tells the list.
    */
  private def startWatch(): Unit =
    if !closed && watching.isEmpty && watchTimer.isEmpty then
      folders.iterator.find(_.role == FolderRole.Inbox).foreach { inbox =>
        if !capabilities.get.exists(_.push) then poll(inbox)
        else
          call(b => b.watch(Seq(inbox), h => appThread.execute(() => hinted(h)))) {
            case Right(w) if closed => w.stop()
            case Right(w) =>
              watching = Some(w)
              tasks.platform(s"account-$id-idle", () =>
                val ended =
                  try
                    w.run()
                    None
                  catch
                    case e: MailException => Some(e.error)
                    case NonFatal(e)      => Some(MailError.Io(e.getClass.getSimpleName))
                appThread.execute(() => watchEnded(w, inbox, ended))
              )
            case Left(_) => ()
          }
      }

  private def watchEnded(w: Watch, inbox: RemoteFolder, ended: Option[MailError]): Unit =
    if watching.contains(w) then watching = None
    if !closed then
      ended match
        case None => ()
        case Some(MailError.Unsupported(_)) => poll(inbox)
        case Some(error) =>
          watchFailures += 1
          log.log(LogLevel.Info, "account", s"$id: watch ended: ${kind(error)}")
          watchTimer = Some(tasks.schedule(s"account-$id-watch", retryDelay(watchFailures + 2), () =>
            appThread.execute { () =>
              watchTimer = None
              startWatch()
            }))

  private def poll(inbox: RemoteFolder): Unit =
    watchTimer = Some(tasks.schedule(s"account-$id-poll", PollMillis, () =>
      appThread.execute { () =>
        watchTimer = None
        if !closed then
          hinted(ChangeHint(Some(inbox)))
          startWatch()
      }))

  /** A folder changed on the server: its sync runs, a few steps at most; hints meanwhile make one more round. */
  private def hinted(hint: ChangeHint): Unit =
    if !closed then
      watchFailures = 0
      hint.folder.foreach(f => syncHinted(f, HintSteps))

  private def syncHinted(folder: RemoteFolder, steps: Int): Unit =
    if hintSyncing then hintAgain = true
    else
      hintSyncing = true
      sync(folder, HintLimit, fresh = steps == HintSteps) { result =>
        hintSyncing = false
        val more  = result.exists(_.more) && steps > 1
        val again = hintAgain
        hintAgain = false
        if more then syncHinted(folder, steps - 1)
        else if again then syncHinted(folder, HintSteps)
      }

  // --- commands (10.5) ---------------------------------------------------------------------------------------------

  /** Adds and removes flags on entries (the store's ids) of a folder: at once in the store, then to the server. */
  def setFlags(folder: RemoteFolder, entries: Seq[String], add: Flags, remove: Flags): Unit =
    command(Operations.setFlags(MailIndex.folder(id, folder), entries, add, remove))

  def move(folder: RemoteFolder, entries: Seq[String], target: RemoteFolder): Unit =
    command {
      val from = MailIndex.folder(id, folder)
      Operations.move(from, entries, MailIndex.folder(id, target))
    }

  /** Removes entries for good. */
  def destroy(folder: RemoteFolder, entries: Seq[String]): Unit =
    command(Operations.destroy(MailIndex.folder(id, folder), entries))

  /** Delete as the user means it: into the trash; in the trash, or without one, for good. */
  def delete(folder: RemoteFolder, entries: Seq[String]): Unit =
    folders.iterator.find(_.role == FolderRole.Trash) match
      case Some(trash) if trash.id != folder.id => move(folder, entries, trash)
      case _                                    => destroy(folder, entries)

  private def command(body: Writing ?=> Int): Unit =
    if !closed then
      tasks.worker(s"account-$id-command", () =>
        try
          val _ = mail.write(body)
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Error, "account", s"$id: command failed: ${e.getClass.getSimpleName}", Some(e))
            appThread.runOrEnqueue(() => report(Message("operation.local", Nil)))
        appThread.runOrEnqueue(() => flushOperations())
      )

  // The app thread only.
  private var flushing   = false
  private var flushAgain = false

  /** Carries the queued operations to the server, oldest first (10.5). A lost connection leaves the rest queued; the
    * next contact goes on. A refusal takes the operation back locally and tells the user.
    */
  def flushOperations(): Unit =
    if !closed then
      if flushing then flushAgain = true
      else
        flushing = true
        call(drain) { result =>
          flushing = false
          result.foreach(_.foreach(report))
          val again = flushAgain && result.isRight
          flushAgain = false
          if again then flushOperations()
        }

  /** On the worker: one operation after the other, each in flight in the store while it runs. */
  private def drain(b: MailBackend): Vector[Message] =
    val refused = Vector.newBuilder[Message]
    var next    = taken()
    while next.isDefined do
      val op = next.get
      val outcomes =
        try b.perform(remote(op), cancel)
        catch
          case e: Throwable =>
            try mail.write(Operations.retry(op.id))
            catch case NonFatal(f) => log.log(LogLevel.Error, "account", s"$id: operation not requeued", Some(f))
            throw e
      outcomes.collectFirst { case OperationOutcome.Failed(error) => error } match
        case Some(error) =>
          val undone = mail.write(Operations.failed(op.id))
          log.log(LogLevel.Warn, "account", s"$id: ${op.kind.key} refused: ${kind(error)}")
          refused += Message("operation.refused", Seq(op.kind.key, undone.fold(0)(_._2), kind(error)))
        case None =>
          val newIds = outcomes.collectFirst { case OperationOutcome.Done(ids) if ids.nonEmpty => ids }.getOrElse(Nil)
          mail.write(Operations.done(op.id, newIds))
      next = taken()
    refused.result()

  /** The next operation from the store; a store that fails is no failure of the account. */
  private def taken(): Option[QueuedOperation] =
    try learned(Operations.next(id))
    catch
      case NonFatal(e) =>
        log.log(LogLevel.Warn, "account", s"$id: no operations: ${e.getClass.getSimpleName}")
        None

  private def remote(op: QueuedOperation): Seq[RemoteOperation] = op.kind match
    case OperationKind.SetFlags => op.steps.map(s => RemoteOperation.SetFlags(op.folder, s.ids, s.add, s.remove))
    case OperationKind.Move     => Seq(RemoteOperation.Move(op.folder, op.ids, op.target.get))
    case OperationKind.Destroy  => Seq(RemoteOperation.Destroy(op.folder, op.ids))

  // --- sending (10.6) -----------------------------------------------------------------------------------------------

  // The app thread only.
  private var sending     = false
  private var sendAgain   = false
  private var filing      = false
  private var outboxTimer = Option.empty[(Long, Scheduled)]
  private var sendFailures = 0

  /** Freezes a message into bytes and puts it into the outbox; it goes after `delayMillis` (the pause in which it can
    * be undone), now or at the next contact. `answered`: the messages it answers, `drafts` the drafts it replaces
    * (folder and store entry). `done` gets its id in the outbox.
    */
  def send(message: OutgoingMessage, bcc: Seq[Address], answered: Seq[(RemoteFolder, String)], drafts: Seq[(RemoteFolder, String)],
      delayMillis: Long)(done: Either[MailError, Long] => Unit): Unit =
    if closed then done(Left(MailError.Cancelled))
    else
      tasks.worker(s"account-$id-send", () =>
        val result =
          try
            val bytes     = MimeWriter.write(message)
            val everyone  = (message.to ++ message.cc ++ bcc).map(_.mailbox).distinct
            val from      = message.from.headOption.map(_.mailbox).getOrElse("")
            val utf8      = (from +: everyone).exists(_.exists(_ > 127))
            val due       = now() + math.max(delayMillis, 0L)
            val queued = mail.write {
              val after = OutboxAfter(answered.map((f, e) => MailIndex.folder(id, f) -> e), drafts.map((f, e) => MailIndex.folder(id, f) -> e))
              Outbox.add(id, message.subject, SubmissionEnvelope(from, everyone, utf8), bytes, after, due)
            }
            Right(queued -> due)
          catch
            case e: MailException => Left(e.error)
            case NonFatal(e) =>
              log.log(LogLevel.Error, "account", s"$id: not queued for sending", Some(e))
              Left(MailError.Io(e.getClass.getSimpleName))
        appThread.runOrEnqueue { () =>
          result.foreach((_, due) => planOutbox(due))
          done(result.map(_._1))
        }
      )

  /** Saves a draft in the Drafts folder (12.6) as a message flagged `\Draft`, and drops the draft it replaces. Needs
    * the server; `done` tells whether it went, and the folder and store entry of the new draft, which the next one
    * replaces: None where the server does not say which message it made (IMAP without UIDPLUS).
    */
  def saveDraft(message: OutgoingMessage, replaces: Seq[(RemoteFolder, String)])(
      done: Either[MailError, Option[(RemoteFolder, String)]] => Unit): Unit =
    folders.iterator.find(_.role == FolderRole.Drafts) match
      case None => done(Left(MailError.FolderNotFound("Drafts")))
      case Some(drafts) =>
        call { b =>
          val bytes = MimeWriter.write(message)
          val made =
            b.perform(Seq(RemoteOperation.Append(drafts, bytes, Flags(SystemFlag.Draft.bit | SystemFlag.Seen.bit, Set.empty))), cancel) match
              case Seq(OperationOutcome.Failed(e))   => MailException.raise(e)
              case Seq(OperationOutcome.Done(ids)) => ids.filter(_.value.nonEmpty).headOption
              case _                                 => None
          if replaces.nonEmpty then
            val _ = mail.write {
              replaces.groupBy(_._1).map((f, xs) => Operations.destroy(MailIndex.folder(id, f), xs.map(_._2))).sum
            }
          // The draft is saved; not knowing its entry is no failure.
          try
            made.flatMap { remote =>
              val local = mail.write(MailIndex.folder(id, drafts))
              if !mail.read(MailIndex.entryIds(local, Seq(remote))).contains(remote) then
                learned(MailIndex.found(local, b.envelopes(drafts, Seq(remote), cancel)))
              mail.read(MailIndex.entryIds(local, Seq(remote))).get(remote).map(drafts -> _)
            }
          catch
            case NonFatal(e) =>
              log.log(LogLevel.Warn, "account", s"$id: saved draft not found again: ${e.getClass.getSimpleName}")
              None
        } { result =>
          if result.isRight then flushOperations()
          done(result)
        }

  /** Undo send: the message back from the outbox while it waits; None once it is on its way. */
  def unsend(outboxId: Long)(done: Option[OutboxItem] => Unit): Unit =
    tasks.worker(s"account-$id-unsend", () =>
      val item =
        try mail.write(Outbox.cancel(outboxId))
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Warn, "account", s"$id: unsend failed: ${e.getClass.getSimpleName}")
            None
      appThread.runOrEnqueue(() => done(item))
    )

  /** Sends what is due in the outbox, one message after the other on the account's worker; then files them. */
  def flushOutbox(): Unit =
    if !closed then
      if sending then sendAgain = true
      else
        sending = true
        work.submit { () =>
          val (told, waiting, next, unfiled) = drainOutbox()
          appThread.runOrEnqueue { () =>
            sending = false
            told.foreach(report)
            waiting match
              case Some(_) =>
                sendFailures += 1
                planOutbox(now() + retryDelay(sendFailures))
              case None =>
                sendFailures = 0
                next.foreach(planOutbox)
            if unfiled then fileSent()
            if sendAgain then
              sendAgain = false
              if waiting.isEmpty then flushOutbox()
          }
        }

  /** On the worker: what to tell the user, the error that stopped the round, when the next message is due, whether sent
    * messages wait to be filed.
    */
  private def drainOutbox(): (Vector[Message], Option[MailError], Option[Long], Boolean) =
    val told    = Vector.newBuilder[Message]
    var stopped = Option.empty[MailError]
    var s       = Option.empty[MailSubmission]
    def next(): Option[OutboxItem] =
      if closed || stopped.isDefined then None
      else
        try mail.write(Outbox.take(id, now()))
        catch
          case NonFatal(e) =>
            log.log(LogLevel.Warn, "account", s"$id: outbox unreadable: ${e.getClass.getSimpleName}")
            None
    try
      var item = next()
      while item.isDefined do
        val i = item.get
        try
          val sub = s.getOrElse { val made = submission(); s = Some(made); made }
          val out = sub.submit(i.envelope, i.message, cancel)
          mail.write(Outbox.submitted(i.id))
          if out.refused.nonEmpty then told += Message("send.partly", Seq(i.subject, out.refused.map(_._1).mkString(", ")))
        catch
          case e: MailException if finalForSending(e.error) =>
            log.log(LogLevel.Warn, "account", s"$id: message refused: ${kind(e.error)}")
            mail.write(Outbox.refused(i.id, kind(e.error)))
            told += Message("send.refused", Seq(i.subject, kind(e.error)))
          case e: MailException =>
            mail.write(Outbox.back(i.id, kind(e.error)))
            stopped = Some(e.error)
            e.error match
              case MailError.AuthenticationFailed(_) => told += Message("send.login", Seq(i.subject))
              case _ =>
        item = next()
    finally s.foreach(x => try x.close() catch case NonFatal(_) => ())
    val (due, unfiled) =
      try (mail.read(Outbox.nextDue(id)), mail.read(Outbox.unfiled(id)).nonEmpty)
      catch case NonFatal(_) => (None, false)
    (told.result(), stopped, due, unfiled)

  /** Sent messages into the Sent folder, unless the server files them itself (Gmail); then the answered marks and the
    * removal of the drafts go into the queue of operations.
    */
  private def fileSent(): Unit =
    if !closed && !filing then
      filing = true
      val sent = folders.iterator.find(_.role == FolderRole.Sent)
      call { b =>
        val items = mail.read(Outbox.unfiled(id))
        items.foreach { i =>
          sent.filterNot(_ => b.capabilities.labels).foreach { f =>
            b.perform(Seq(RemoteOperation.Append(f, i.message, Flags(SystemFlag.Seen.bit, Set.empty))), cancel) match
              case Seq(OperationOutcome.Failed(e)) => log.log(LogLevel.Warn, "account", s"$id: not filed in Sent: ${kind(e)}")
              case _ =>
          }
          mail.write(Outbox.filed(i.id))
        }
        items.nonEmpty
      } { result =>
        filing = false
        if result.contains(true) then flushOperations()
      }

  /** A timer for the next due message; an earlier one wins. */
  private def planOutbox(due: Long): Unit =
    if !closed && !outboxTimer.exists(_._1 <= due && due > now()) then
      outboxTimer.foreach(_._2.cancel())
      val delay = math.max(due - now(), 0L) + 50
      outboxTimer = Some(due -> tasks.schedule(s"account-$id-outbox", delay, () =>
        appThread.runOrEnqueue { () =>
          outboxTimer = None
          flushOutbox()
        }))

  /** The next page of a folder: from the newest message when `since` is None. */
  def browse(folder: RemoteFolder, since: Option[SyncToken], limit: Int)(done: Either[MailError, FolderPage] => Unit): Unit =
    call { b =>
      val batch     = b.changes(folder, since, limit, cancel)
      val envelopes = if batch.created.isEmpty then Nil else b.envelopes(folder, batch.created, cancel)
      FolderPage(envelopes, batch.updated, batch.destroyed, batch.next, batch.more, batch.reset)
    }(done)

  /** One step of a folder's sync into the store (10.3, 10.4): the changes since the folder's token, the envelopes of
    * what is new, all with the next token in one transaction. The first step brings the newest messages, the next
    * ones older messages and what changed; the store's bus tells the list. `fresh` asks for new mail first, even while
    * older messages are still to come.
    */
  def sync(folder: RemoteFolder, limit: Int, fresh: Boolean = false)(done: Either[MailError, SyncStep] => Unit): Unit =
    call { b =>
      val local      = learned(MailIndex.folder(id, folder))
      val (token, _) = mail.read(MailIndex.syncState(local))
      val batch      = b.changes(folder, if fresh then token.map(b.newRound) else token, limit, cancel)
      val envelopes  = if batch.created.isEmpty then Nil else b.envelopes(folder, batch.created, cancel)
      val added = learned(MailIndex.apply(local,
        FolderChanges(envelopes, batch.updated, batch.destroyed, batch.next, batch.more, batch.reset)))
      val news =
        if !batch.arrived || folder.role != FolderRole.Inbox then Vector.empty
        else added.collect { case (e, entry) if (e.flags.system & NotNews) == 0 => ArrivedMessage(entry, e.from, e.subject) }
      (SyncStep(local, batch.more, envelopes.size), news)
    } { result =>
      result.foreach((_, news) => if news.nonEmpty && !closed then arrived(Arrival(id, folder, news)))
      done(result.map(_._1))
    }

  /** The server's search over a folder (10.8): its hits, newest first; those the store does not hold yet come into it
    * with their envelopes, so that the list can show them and the reading pane open them.
    */
  def search(folder: RemoteFolder, text: String, limit: Int)(done: Either[MailError, Seq[RemoteId]] => Unit): Unit =
    call { b =>
      val hits    = b.search(folder, text, limit, cancel)
      val local   = learned(MailIndex.folder(id, folder))
      val known   = mail.read(MailIndex.entryIds(local, hits))
      val missing = hits.filterNot(known.contains)
      if missing.nonEmpty then learned(MailIndex.found(local, b.envelopes(folder, missing, cancel)))
      hits
    }(done)

  /** The bytes of a message or one of its parts: from the blob store when they were loaded before (9.4), so that read
    * mail opens without a network; else from the server, and kept for the next time. `sink` is called on a worker.
    * May be called from any thread; `done` arrives on the app thread.
    */
  def content(folder: RemoteFolder, message: RemoteId, part: PartPath, sink: ByteSink)(done: Either[MailError, Unit] => Unit): Unit =
    if closed then appThread.runOrEnqueue(() => done(Left(MailError.Cancelled)))
    else
      tasks.worker(s"account-$id-content", () =>
        stored(folder, message, part) match
          case Some(bytes) =>
            val delivered =
              try
                sink.write(bytes, 0, bytes.length)
                Right(())
              catch case NonFatal(e) => Left(MailError.Io(e.getClass.getSimpleName))
            appThread.runOrEnqueue(() => done(delivered))
          case None =>
            appThread.runOrEnqueue(() => fetch(folder, message, part, sink)(done))
      )

  private def fetch(folder: RemoteFolder, message: RemoteId, part: PartPath, sink: ByteSink)(done: Either[MailError, Unit] => Unit): Unit =
    call { b =>
      val worth = known(folder, message, part)
      val tee   = Tee(sink, if worth then MaxKeptBytes else -1L)
      b.content(folder, message, part, tee, cancel)
      tee.kept.foreach(bytes => keep(folder, message, part, bytes))
    }(done)

  /** On a worker: the kept bytes of a part, if any. */
  private def stored(folder: RemoteFolder, message: RemoteId, part: PartPath): Option[Array[Byte]] =
    try mail.read(MailIndex.partBlob(id, folder.id, message.value, part.value)).flatMap(mail.blob)
    catch
      case NonFatal(e) =>
        log.log(LogLevel.Debug, "account", s"$id: no kept content: ${e.getClass.getSimpleName}")
        None

  private def known(folder: RemoteFolder, message: RemoteId, part: PartPath): Boolean =
    try mail.read(MailIndex.knowsPart(id, folder.id, message.value, part.value))
    catch case NonFatal(_) => false

  private def keep(folder: RemoteFolder, message: RemoteId, part: PartPath, bytes: Array[Byte]): Unit =
    try
      val hash = mail.keep(bytes)
      val _    = learned(MailIndex.keepPart(id, folder.id, message.value, part.value, hash))
    catch
      case NonFatal(e) => log.log(LogLevel.Warn, "account", s"$id: content not kept: ${e.getClass.getSimpleName}")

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
      watching.foreach(_.stop())
      watching = None
      watchTimer.foreach(_.cancel())
      watchTimer = None
      outboxTimer.foreach(_._2.cancel())
      outboxTimer = None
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
              // The call failed, the account did not; a call that started while offline settles it back. Before the first
              // contact it is the account: a server without STARTTLS, say, never becomes one that is connected.
              if status.get == AccountStatus.Connecting then
                status.set(if capabilities.get.isEmpty then AccountStatus.Failed(error) else AccountStatus.Connected)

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

  /** Parts up to this size are kept in the blob store as they are read; larger ones are loaded each time for now. */
  final val MaxKeptBytes = 64L * 1024 * 1024

  /** Passes bytes on and keeps a copy up to `limit` (none when negative). */
  private final class Tee(sink: ByteSink, limit: Long) extends ByteSink:
    private val buffer = java.io.ByteArrayOutputStream()
    private var over   = limit < 0
    def write(bytes: Array[Byte], offset: Int, length: Int): Unit =
      sink.write(bytes, offset, length)
      if !over then
        if buffer.size.toLong + length > limit then
          over = true
          buffer.reset()
        else buffer.write(bytes, offset, length)
    def kept: Option[Array[Byte]] = if over then None else Some(buffer.toByteArray)

  /** Mail with one of these flags is not told as new: read elsewhere, deleted, or a draft. */
  private val NotNews = SystemFlag.Seen.bit | SystemFlag.Deleted.bit | SystemFlag.Draft.bit

  /** A refusal that another try will not change: the message waits for the user. */
  private def finalForSending(error: MailError): Boolean = error match
    case MailError.Rejected(_) | MailError.LimitExceeded(_, _) | MailError.Unsupported(_) => true
    case _ => false

  /** A server without IDLE is asked for new mail this often. */
  final val PollMillis = 5L * 60 * 1000
  /** A hint syncs this many envelopes per step, at most `HintSteps` steps. */
  final val HintLimit = 200
  final val HintSteps = 5
  /** Steps per folder when the user fetches mail: new mail, what changed, a page of older messages. */
  final val FetchSteps = 3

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
