package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.AccountSession
import com.anjunar.jmail.domain.*
import com.anjunar.jmail.imap.{ImapBackend, ImapSettings}
import com.anjunar.jmail.mime.{MimeCharsets, MimeParser, OutgoingMessage}
import com.anjunar.jmail.sasl.PlainMechanism
import com.anjunar.jmail.smtp.SmtpSubmission
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.store.{MailIndex, MailStore, Outbox, OutboxAfter, SqliteMailStore}

/** Sending (10.6) through the account session: the outbox in the store, the pause to undo, SMTP, then the copy in Sent,
  * the answered mark and offline sending at the next contact.
  */
final class SendSpec extends AnyFunSuite:

  private val account = AccountConfig(AccountId("a1"), "imap", ServerConfig("imap.example.org", 993, TransportSecurity.ImplicitTls), "ada")

  private object Password extends CredentialSource:
    def current(cancel: Cancel): Credential = Credential.Password("ada", "secret")
    def rejected(credential: Credential, serverText: String): Unit = ()

  private val ada = Address(Some("Ada"), "ada", "example.org")
  private val bob = Address(Some("Bob"), "bob", "example.org")

  private val question = Vector("From: Bob <bob@example.org>", "To: Ada <ada@example.org>", "Subject: Frage",
    "Message-ID: <q1@example.org>", "Date: Tue, 08 Dec 2026 10:00:00 +0100", "", "Kommst du?", "").mkString("\r\n").getBytes(UTF_8)

  private def answer(text: String) = OutgoingMessage(from = Seq(ada), to = Seq(bob), cc = Nil, subject = "Re: Frage",
    date = 1796720400000L, offset = 60, messageId = s"${text.length}a@example.org", text = text,
    inReplyTo = Some("q1@example.org"), references = Seq("q1@example.org"))

  private final class World:
    val imap = MemoryImapServer(MemoryImapServer.Full - "IDLE")
    imap.create("INBOX")
    imap.create("Gesendet", Some("\\Sent"))
    imap.deliver("INBOX", question)
    val smtp = MemorySmtpServer()
    var offline = false
    private def gate(c: TransportConnector) = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        if offline then MailException.raise(MailError.Unreachable("no network")) else c.connect(endpoint, security, timeouts, cancel)
    val files = MemoryAppFiles()
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-send").toString)
    val app   = ManualAppThread()
    val tasks = OffAppTasks(app)
    val log   = MemoryLog()
    val notices = scala.collection.mutable.ArrayBuffer[Message]()
    @volatile var clock = 1796720400000L
    val store: MailStore = SqliteMailStore(files, tasks, app, log)
    val session = AccountSession("a1",
      () => ImapBackend(account, Password, gate(imap.connector), MimeCharsets.builtin, Seq(PlainMechanism()), ImapSettings()),
      tasks, app, log, store, m => notices += m,
      () => SmtpSubmission(ServerConfig("smtp.example.org", 465, TransportSecurity.ImplicitTls), Password, gate(smtp.connector),
        Seq(PlainMechanism())), () => clock)

    def off[A](body: => A): A =
      app.onAppThread = false
      try body
      finally app.onAppThread = true

    def folder(role: FolderRole): RemoteFolder = session.folders.iterator.find(_.role == role).get
    def inboxEntry: String =
      off(store.read(MailIndex.folderId("a1", folder(FolderRole.Inbox)).fold(Vector.empty)(id => MailIndex.top(id, 10)))).head.id
    def inboxId: String = off(store.read(MailIndex.folderId("a1", folder(FolderRole.Inbox)))).get
    def outbox: Vector[Int] = off(store.read(Outbox.list("a1"))).map(_.state)

    def start(): Unit =
      session.connect()
      app.runAll()
      session.sync(folder(FolderRole.Inbox), 10)(_ => ())
      app.runAll()

    def later(millis: Long): Unit =
      clock += millis
      tasks.advance(millis)
      app.runAll()

    def close(): Unit =
      session.close()
      app.runAll()
      store.close()

  test("an answer waits for its pause, goes by SMTP, lands in Sent and marks the question answered") {
    val w = World()
    try
      w.start()
      val entry = w.inboxEntry
      var queued = Option.empty[Either[MailError, Long]]
      w.session.send(answer("Ja, gern."), Seq(Address(None, "carla", "example.org")), OutboxAfter(answered = Seq(w.inboxId -> entry)),
        delayMillis = 10000)(r => queued = Some(r))
      w.app.runAll()
      assert(queued.exists(_.isRight) && w.outbox == Vector(Outbox.Queued))
      w.later(5000)
      assert(w.smtp.received.isEmpty, "not before the pause is over")
      w.later(6000)
      assert(w.smtp.received.size == 1, w.log.lines)
      val got = w.smtp.received.head
      assert(got.recipients == Vector("bob@example.org", "carla@example.org"))
      val parsed = MimeParser.parse(got.bytes, MimeCharsets.builtin)
      assert(parsed.headers.raw("Bcc").isEmpty && parsed.headers.raw("In-Reply-To").contains("<q1@example.org>"))
      assert(w.outbox.isEmpty, "filed and gone")
      assert(w.imap.mailbox("Gesendet").messages.map(_.flags) == Seq(Set("\\Seen")))
      assert(w.imap.mailbox("INBOX").messages.head.flags.contains("\\Answered"), w.imap.commands)
    finally w.close()
  }

  test("undo send within the pause; afterwards it is too late") {
    val w = World()
    try
      w.start()
      var id = 0L
      w.session.send(answer("Doch nicht."), Nil, OutboxAfter(), delayMillis = 10000)(r => id = r.toOption.get)
      w.app.runAll()
      var back = Option.empty[Option[String]]
      w.session.unsend(id)(r => back = Some(r.map(_.subject)))
      w.app.runAll()
      assert(back.contains(Some("Re: Frage")) && w.outbox.isEmpty)
      w.later(20000)
      assert(w.smtp.received.isEmpty)
      w.session.send(answer("Jetzt aber."), Nil, OutboxAfter(), delayMillis = 0)(r => id = r.toOption.get)
      w.app.runAll()
      w.later(100)
      w.session.unsend(id)(r => back = Some(r.map(_.subject)))
      w.app.runAll()
      assert(back.contains(None) && w.smtp.received.size == 1)
    finally w.close()
  }

  test("without a network the message waits in the outbox and goes at the next contact") {
    val w = World()
    try
      w.start()
      w.offline = true
      w.session.send(answer("Später."), Nil, OutboxAfter(), delayMillis = 0)(_ => ())
      w.app.runAll()
      w.later(100)
      assert(w.smtp.received.isEmpty && w.outbox == Vector(Outbox.Queued))
      w.offline = false
      w.session.retryNow()
      w.app.runAll()
      assert(w.smtp.received.size == 1 && w.outbox.isEmpty, w.log.lines)
      assert(w.imap.mailbox("Gesendet").messages.size == 1)
    finally w.close()
  }

  test("a refused message stays in the outbox and the user is told; a partly refused one goes") {
    val w = World()
    try
      w.start()
      w.smtp.refuse = Set("bob@example.org")
      w.session.send(answer("Nein."), Nil, OutboxAfter(), delayMillis = 0)(_ => ())
      w.app.runAll()
      w.later(100)
      assert(w.outbox == Vector(Outbox.Refused))
      assert(w.notices.map(_.key) == Seq("send.refused"))
      w.session.send(answer("Teils."), Seq(Address(None, "carla", "example.org")), OutboxAfter(), delayMillis = 0)(_ => ())
      w.app.runAll()
      w.later(100)
      assert(w.smtp.received.map(_.recipients) == Seq(Vector("carla@example.org")))
      assert(w.notices.map(_.key) == Seq("send.refused", "send.partly"))
      assert(w.outbox == Vector(Outbox.Refused))
    finally w.close()
  }
