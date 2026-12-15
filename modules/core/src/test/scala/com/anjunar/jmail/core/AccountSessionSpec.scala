package com.anjunar.jmail.core

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{Cancel, FolderRole, MailError, MailException}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.{ManualAppThread, ManualTasks, MemoryLog}

final class AccountSessionSpec extends AnyFunSuite:

  private val inbox = RemoteFolder("INBOX", Seq("INBOX"), Some('/'), FolderRole.Inbox, selectable = true, Set.empty)
  private val caps  = BackendCapabilities("windows", objectIds = false, labels = false, push = false, serverSearch = true, Nil)

  /** A backend whose calls fail with the errors queued in `failures`, one per call. */
  private final class ScriptedBackend extends MailBackend:
    val failures      = mutable.Queue[MailError]()
    val calls         = mutable.ArrayBuffer[String]()
    var closed        = false
    def capabilities  = caps
    private def next(call: String): Unit =
      calls += call
      if failures.nonEmpty then MailException.raise(failures.dequeue())
    def folders(cancel: Cancel): FolderListing =
      next("folders")
      FolderListing(Seq(inbox))
    def changes(folder: RemoteFolder, since: Option[SyncToken], limit: Int, cancel: Cancel): ChangeBatch =
      next("changes")
      ChangeBatch(Nil, Nil, Seq(RemoteId("7")), SyncToken("t1"), more = false, reset = false)
    def envelopes(folder: RemoteFolder, ids: Seq[RemoteId], cancel: Cancel): Seq[RemoteEnvelope] =
      next("envelopes")
      Nil
    def content(folder: RemoteFolder, id: RemoteId, part: PartPath, sink: ByteSink, cancel: Cancel): Unit =
      next("content")
      sink.write("Hallo".getBytes, 0, 5)
    def perform(operations: Seq[RemoteOperation], cancel: Cancel): Seq[OperationOutcome] =
      MailException.raise(MailError.Unsupported("perform"))
    def search(folder: RemoteFolder, text: String, limit: Int, cancel: Cancel): Seq[RemoteId] =
      MailException.raise(MailError.Unsupported("search"))
    def watch(folders: Seq[RemoteFolder], hint: ChangeHint => Unit): Watch =
      MailException.raise(MailError.Unsupported("watch"))
    def close(): Unit = closed = true

  private final class Fixture:
    val backend = ScriptedBackend()
    val tasks   = ManualTasks()
    val thread  = ManualAppThread()
    val log     = MemoryLog()
    var opened  = 0
    val session = AccountSession("a1", () => { opened += 1; backend }, tasks, thread, log, NoMailStore)

  test("connecting lists the folders on a worker and shows the account connected"):
    val f = Fixture()
    f.session.connect()
    assert(f.session.status.get == AccountStatus.Connecting)
    assert(f.backend.calls.isEmpty, "nothing runs on the app thread")
    f.tasks.runWorkers()
    assert(f.session.status.get == AccountStatus.Connected)
    assert(f.session.folders.snapshot == Vector(inbox))
    assert(f.session.capabilities.get.contains(caps))

  test("calls run one at a time, in order, on one opened backend"):
    val f    = Fixture()
    val seen = mutable.ArrayBuffer[String]()
    f.session.connect()
    f.session.browse(inbox, None, 50)(r => seen += s"browse ${r.map(_.destroyed.map(_.value))}")
    f.session.content(inbox, RemoteId("7"), PartPath("1"), (b, o, l) => seen += String(b, o, l))(r => seen += s"content $r")
    assert(f.tasks.queued == Seq("account-a1-listed", "account-a1", "account-a1-content"),
      "the stored listing, one worker for the queue, the look into the blob store")
    f.tasks.runWorkers()
    assert(f.backend.calls == Seq("folders", "changes", "content"))
    assert(seen == Seq("browse Right(List(7))", "Hallo", "content Right(())"))
    assert(f.opened == 1)

  test("a lost connection is tried again after growing pauses; success ends the pauses"):
    val f = Fixture()
    f.backend.failures ++= Seq(MailError.Unreachable("no route"), MailError.Timeout("read"))
    f.session.connect()
    f.tasks.runWorkers()
    assert(f.session.status.get == AccountStatus.Offline(MailError.Unreachable("no route"), 2000))
    f.tasks.advance(1999)
    assert(f.backend.calls.size == 1)
    f.tasks.advance(1)
    assert(f.backend.calls.size == 2)
    assert(f.session.status.get == AccountStatus.Offline(MailError.Timeout("read"), 4000))
    f.tasks.advance(4000)
    assert(f.session.status.get == AccountStatus.Connected)
    assert(f.tasks.queued == Seq("account-a1-poll"), "no further attempt; a server without IDLE is looked at now and then")
    assert(AccountSession.retryDelay(30) == AccountSession.MaxRetryMillis)

  test("a refused login waits for the user; a new attempt runs at once"):
    val f = Fixture()
    f.backend.failures += MailError.AuthenticationFailed("[AUTHENTICATIONFAILED] wrong")
    f.session.connect()
    f.tasks.runWorkers()
    assert(f.session.status.get == AccountStatus.LoginNeeded("[AUTHENTICATIONFAILED] wrong"))
    f.tasks.advance(AccountSession.MaxRetryMillis)
    assert(f.backend.calls.size == 1, "no retry by itself")
    f.session.retryNow()
    f.tasks.runWorkers()
    assert(f.session.status.get == AccountStatus.Connected)

  test("an error of one call leaves the account as it is"):
    val f       = Fixture()
    var outcome = Option.empty[Either[MailError, FolderPage]]
    f.session.connect()
    f.tasks.runWorkers()
    f.backend.failures += MailError.FolderNotFound("Alt")
    f.session.browse(inbox, None, 10)(r => outcome = Some(r))
    f.tasks.runWorkers()
    assert(outcome.contains(Left(MailError.FolderNotFound("Alt"))))
    assert(f.session.status.get == AccountStatus.Connected)

  test("an untrusted certificate fails the account until the user acts"):
    val f = Fixture()
    f.backend.failures += MailError.Untrusted("expired", Nil)
    f.session.connect()
    f.tasks.runWorkers()
    assert(f.session.status.get == AccountStatus.Failed(MailError.Untrusted("expired", Nil)))
    assert(f.tasks.queued.isEmpty)
    assert(f.log.lines.exists(_._3 == "a1: untrusted (expired)"))

  test("callbacks arrive on the app thread"):
    val f      = Fixture()
    var onApp  = Option.empty[Boolean]
    f.thread.onAppThread = true
    f.session.browse(inbox, None, 10)(_ => onApp = Some(f.thread.isAppThread))
    f.thread.onAppThread = false
    f.tasks.runWorkers()
    assert(onApp.isEmpty && f.thread.pending == 1, "handed over, not run on the worker")
    f.thread.runAll()
    assert(onApp.contains(true))
    assert(f.session.status.get == AccountStatus.Connected)

  test("closing ends the backend on its worker and refuses further calls"):
    val f       = Fixture()
    var outcome = Option.empty[Either[MailError, Unit]]
    f.session.connect()
    f.tasks.runWorkers()
    f.session.close()
    f.tasks.runWorkers()
    assert(f.backend.closed)
    assert(f.session.status.get == AccountStatus.Idle)
    f.session.content(inbox, RemoteId("7"), PartPath.whole, (_, _, _) => ())(r => outcome = Some(r))
    assert(outcome.contains(Left(MailError.Cancelled)))
    assert(f.backend.calls == Seq("folders"))

  test("a protocol without a backend fails the account"):
    val tasks   = ManualTasks()
    val session = AccountSession("a9", () => MailException.raise(MailError.Unsupported("protocol pop3")), tasks, ManualAppThread(), MemoryLog(), NoMailStore)
    session.connect()
    tasks.runWorkers()
    assert(session.status.get == AccountStatus.Failed(MailError.Unsupported("protocol pop3")))
