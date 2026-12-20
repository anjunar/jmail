package com.anjunar.jmail.presentation

import java.util.concurrent.{CountDownLatch, TimeUnit}

import scala.collection.mutable
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.Message
import com.anjunar.jmail.mime.OutgoingAttachment
import com.anjunar.jmail.spi.{AppThread, Log, LogLevel, Scheduled, Tasks}
import com.anjunar.jmail.store.{DraftFile, DraftRef, LocalDraft, LocalDrafts, MailStore}

/** What a composer holds at a moment: the draft, and what the message refers to. */
final case class KeptDraft(
    key: String,
    kind: ComposeKind,
    account: String,
    address: String,
    source: Option[ComposeSource],
    saved: Option[MessageKey],
    to: String,
    cc: String,
    bcc: String,
    subject: String,
    body: String,
    formatted: Boolean,
    document: Option[String],
    html: Option[String],
    files: Seq[OutgoingAttachment],
    /** Files whose bytes are no longer on this computer, by name. */
    missing: Seq[String] = Nil)

/** Keeps the messages being written on this computer (12.6), so that neither a crash nor the end of JMail takes one
  * away. Called on the app thread; the work runs on a worker in the order of the calls, so an older state never
  * overwrites a newer one and nothing thrown away comes back. `tell`: a note for the user.
  */
final class DraftKeeper(mail: MailStore, tasks: Tasks, appThread: AppThread, log: Log, tell: Message => Unit):
  private val guard = new AnyRef

  // Under `guard`.
  private val jobs    = mutable.Queue[() => Unit]()
  private var running = false
  private var idle    = CountDownLatch(0)

  // The worker only: the files of each draft that are in the blob store already.
  private val blobs = mutable.Map[String, Seq[(Array[Byte], String)]]()

  def put(d: KeptDraft): Unit = submit("a draft was not kept") {
    val known = blobs.getOrElse(d.key, Nil)
    val files = d.files.map(f => f -> known.find(_._1 eq f.bytes).fold(mail.keep(f.bytes))(_._2))
    blobs(d.key) = files.map((f, hash) => f.bytes -> hash)
    mail.write(LocalDrafts.put(LocalDraft(d.key, d.kind.toString, d.account, d.address,
      d.source.map(s => ref(s.key) -> s.envelope), d.saved.map(ref), d.to, d.cc, d.bcc, d.subject, d.body, d.formatted,
      d.document, d.html, files.map((f, hash) => DraftFile(f.name, f.mimeType, hash, f.inline)))))
  }

  def remove(key: String): Unit = submit("a kept draft was not removed") {
    blobs.remove(key)
    mail.write(LocalDrafts.remove(key))
  }

  /** The drafts an earlier run of JMail left, with their files; on the app thread. */
  def load(done: Seq[KeptDraft] => Unit): Unit = submit("the kept drafts are not readable") {
    val found = mail.read(LocalDrafts.all).map { d =>
      val files = d.files.map(f => f -> mail.blob(f.hash))
      blobs(d.key) = files.collect { case (f, Some(bytes)) => bytes -> f.hash }
      KeptDraft(d.key, ComposeKind.values.find(_.toString == d.kind).getOrElse(ComposeKind.New), d.account, d.address,
        d.source.map((r, e) => ComposeSource(key(r), e, "")), d.saved.map(key), d.to, d.cc, d.bcc, d.subject, d.body,
        d.formatted, d.document, d.html,
        files.collect { case (f, Some(bytes)) => OutgoingAttachment(f.name, f.mimeType, bytes, f.inline) },
        files.collect { case (f, None) => f.name })
    }
    if found.nonEmpty then appThread.runOrEnqueue(() => done(found))
  }

  /** Runs `work` on the app thread after `millis`. */
  def later(millis: Long)(work: () => Unit): Scheduled =
    tasks.schedule("draft-keep", millis, () => appThread.runOrEnqueue(work))

  /** The server did not take the draft of a closed composer: it is on this computer only. */
  def keptHere(subject: String): Unit = tell(Message("compose.keptHere", Seq(subject)))

  /** Waits for what is under way: JMail ends, and workers do not keep it alive. */
  def close(): Unit =
    if !guard.synchronized(idle).await(DraftKeeper.CloseMillis, TimeUnit.MILLISECONDS) then
      log.log(LogLevel.Error, "drafts", s"the last draft was not kept within ${DraftKeeper.CloseMillis} ms")

  private def submit(failure: String)(work: => Unit): Unit =
    val start = guard.synchronized {
      jobs.enqueue { () =>
        try work
        catch case NonFatal(e) => log.log(LogLevel.Error, "drafts", failure, Some(e))
      }
      val first = !running
      if first then
        running = true
        idle = CountDownLatch(1)
      first
    }
    if start then tasks.worker("drafts", () => drain())

  private def drain(): Unit =
    var next = take()
    while next.isDefined do
      next.get()
      next = take()

  private def take(): Option[() => Unit] = guard.synchronized {
    if jobs.nonEmpty then Some(jobs.dequeue())
    else
      running = false
      idle.countDown()
      None
  }

  private def ref(k: MessageKey): DraftRef = DraftRef(k.folder.account, k.folder.folder, k.id)
  private def key(r: DraftRef): MessageKey = MessageKey(FolderKey(r.account, r.folder), r.entry)

object DraftKeeper:
  /** While one writes, the draft is kept at most this often. */
  final val PauseMillis = 2000L
  /** How long the end of JMail waits for the last draft. */
  final val CloseMillis = 5000L
