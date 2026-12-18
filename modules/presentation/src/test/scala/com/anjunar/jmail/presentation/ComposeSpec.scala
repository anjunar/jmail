package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.{AccountSession, Accounts}
import com.anjunar.jmail.domain.*
import com.anjunar.jmail.imap.{ImapBackend, ImapSettings}
import com.anjunar.jmail.mime.{MimeCharsets, MimeParser}
import com.anjunar.jmail.sasl.PlainMechanism
import com.anjunar.jmail.smtp.SmtpSubmission
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{AccountState, ComposeSettings, Identity, PasswordAuth, ServerSettings}
import com.anjunar.jmail.store.{MailIndex, MailStore, SqliteMailStore}
import com.anjunar.scalaee.property.ListProperty

/** The composer (11.9, 12.2) over a real account session: prefilled replies, the check of the recipients, sending
  * with the pause to undo, drafts in the Drafts folder.
  */
final class ComposeSpec extends AnyFunSuite:

  private val config = AccountConfig(AccountId("a1"), "imap", ServerConfig("imap.example.org", 993, TransportSecurity.ImplicitTls), "ada")

  private object Password extends CredentialSource:
    def current(cancel: Cancel): Credential = Credential.Password("ada", "secret")
    def rejected(credential: Credential, serverText: String): Unit = ()

  private val question = Vector("From: Bob <bob@example.org>", "To: Ada <ada@example.org>, Carla <carla@example.org>",
    "Cc: Dora <dora@example.org>", "Subject: Frage", "Message-ID: <q1@example.org>", "References: <q0@example.org>",
    "Date: Tue, 08 Dec 2026 10:00:00 +0100", "", "Kommst du?", "> alt", "").mkString("\r\n").getBytes(UTF_8)

  private final class World:
    val imap = MemoryImapServer(MemoryImapServer.Full - "IDLE")
    imap.create("INBOX")
    imap.create("Gesendet", Some("\\Sent"))
    imap.create("Drafts", Some("\\Drafts"))
    imap.deliver("INBOX", question)
    val smtp  = MemorySmtpServer()
    val files = MemoryAppFiles()
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-compose").toString)
    val app   = ManualAppThread()
    val tasks = OffAppTasks(app)
    val log   = MemoryLog()
    val clock = ManualClock(1796720400000L)
    val store: MailStore = SqliteMailStore(files, tasks, app, log)
    val session = AccountSession("a1",
      () => ImapBackend(config, Password, imap.connector, MimeCharsets.builtin, Seq(PlainMechanism()), ImapSettings()),
      tasks, app, log, store, _ => (),
      () => SmtpSubmission(ServerConfig("smtp.example.org", 465, TransportSecurity.ImplicitTls), Password, smtp.connector,
        Seq(PlainMechanism())), () => clock.millis)
    private val only = session
    val accounts = new Accounts:
      val sessions = ListProperty[AccountSession](only)
      def session(id: String) = sessions.iterator.find(_.id == id)
      val notices = ListProperty[Message]()
      def refresh(): Unit = ()
      def setPassword(id: String, password: Array[Char]): Unit = ()
      def close(): Unit = ()
    val state = AccountState.of("a1", "Ada", ServerSettings("imap.example.org"), ServerSettings("smtp.example.org", 465),
      PasswordAuth("ada"), Seq(Identity("Ada Lovelace", "ada@example.org", "Ada\nAnalytical Engines")))
    val settings = ComposeSettings()

    def composer(kind: ComposeKind, from: Option[ComposeSource]): ComposerModel =
      val c = ComposerModel(accounts, () => Seq(state), settings, TestCrypto(), clock, MimeCharsets.builtin, _ => 60)
      c.start(kind, from, Some("a1"))
      c

    def start(): ComposeSource =
      session.connect()
      app.runAll()
      session.sync(inbox, 10)(_ => ())
      app.runAll()
      app.onAppThread = false
      val entry = try store.read(MailIndex.folderId("a1", inbox).fold(Vector.empty)(id => MailIndex.top(id, 10))).head finally app.onAppThread = true
      var env = Option.empty[RemoteEnvelope]
      app.onAppThread = false
      try env = store.read(MailIndex.envelope(entry.id)) finally app.onAppThread = true
      ComposeSource(MessageKey(FolderKey("a1", "INBOX"), entry.id), env.get, "Kommst du?\n> alt")

    def inbox: RemoteFolder = session.folders.iterator.find(_.role == FolderRole.Inbox).get

    def later(millis: Long): Unit =
      clock.millis += millis
      tasks.advance(millis)
      app.runAll()

    def close(): Unit =
      session.close()
      app.runAll()
      store.close()

  test("reply, reply to all and forward fill the draft; the signature sits above the quote") {
    val w = World()
    try
      val src = w.start()
      val r = w.composer(ComposeKind.Reply, Some(src))
      assert(r.draft.sender.get.map(_.label).contains("Ada Lovelace <ada@example.org>"))
      assert(r.draft.to.get == "Bob <bob@example.org>" && r.draft.cc.get.isEmpty)
      assert(r.draft.subject.get == "Re: Frage")
      assert(r.draft.body.get == "\n\n-- \nAda\nAnalytical Engines\n\nBob schrieb:\n> Kommst du?\n>> alt\n", r.draft.body.get)
      val all = w.composer(ComposeKind.ReplyAll, Some(src))
      assert(all.draft.to.get == "Bob <bob@example.org>, Carla <carla@example.org>", "not to oneself")
      assert(all.draft.cc.get == "Dora <dora@example.org>")
      val fwd = w.composer(ComposeKind.Forward, Some(src))
      assert(fwd.draft.subject.get == "Fwd: Frage" && fwd.draft.to.get.isEmpty)
      assert(fwd.draft.body.get.contains("Von: Bob <bob@example.org>") && fwd.draft.body.get.contains("Kommst du?"))
      assert(w.composer(ComposeKind.Reply, Some(src.copy(envelope = src.envelope.copy(subject = "AW: Frage")))).draft.subject.get == "AW: Frage")
    finally w.close()
  }

  test("the check: no recipient, a broken address") {
    val w = World()
    try
      w.start()
      val c = w.composer(ComposeKind.New, None)
      c.send()
      assert(c.problem.get.map(_.key).contains("compose.noRecipient"))
      c.draft.to.set("bob@example.org, nicht eine Adresse")
      c.send()
      assert(c.problem.get.map(_.key).contains("compose.badAddress"))
      c.draft.to.set("\"Bob, der Baumeister\" <bob@example.org>; carla@example.org")
      assert(c.check().map(_._2.to.map(_.mailbox)) == Right(Seq("bob@example.org", "carla@example.org")))
    finally w.close()
  }

  test("send a reply with an attachment: the pause, undo, send again; then it goes and the question is answered") {
    val w = World()
    try
      val src = w.start()
      val c = w.composer(ComposeKind.Reply, Some(src))
      c.draft.body.set("Ja." + c.draft.body.get)
      c.draft.bcc.set("eve@example.org")
      c.attach("plan.pdf", "", "%PDF".getBytes(UTF_8))
      c.send()
      w.app.runAll()
      assert(c.state.get.isInstanceOf[ComposerState.Queued], c.problem.get)
      var undone = Option.empty[Boolean]
      c.undo(b => undone = Some(b))
      w.app.runAll()
      assert(undone.contains(true) && c.state.get == ComposerState.Editing)
      w.later(20000)
      assert(w.smtp.received.isEmpty)
      c.send()
      w.app.runAll()
      w.later(w.settings.undoSendSeconds.get * 1000L + 100)
      c.settled()
      assert(c.state.get == ComposerState.Sent)
      assert(w.smtp.received.size == 1, w.log.lines)
      val sent = w.smtp.received.head
      assert(sent.recipients == Vector("bob@example.org", "eve@example.org"))
      val m = MimeParser.parse(sent.bytes, MimeCharsets.builtin)
      assert(m.headers.raw("In-Reply-To").contains("<q1@example.org>"))
      assert(m.headers.raw("References").contains("<q0@example.org> <q1@example.org>"))
      assert(m.plainText.exists(_.startsWith("Ja.")) && m.attachments.flatMap(_.filename) == Vector("plan.pdf"))
      assert(w.imap.mailbox("INBOX").messages.head.flags.contains("\\Answered"))
      assert(w.imap.mailbox("Gesendet").messages.size == 1)
    finally w.close()
  }

  /** The draft as an editor leaves it: its document, the HTML and the text of it. */
  private def write(c: ComposerModel, text: String, html: Option[String]): Unit =
    c.draft.formatted.set(true)
    c.draft.document.set(Some("{}"))
    c.draft.body.set(text)
    c.draft.html.set(html)

  test("a formatted draft goes as text and HTML, with a file around them; plain text goes as text alone") {
    val w = World()
    try
      w.start()
      def sent(change: ComposerModel => Unit) =
        val c = w.composer(ComposeKind.New, None)
        c.draft.to.set("bob@example.org")
        write(c, "Grüße\n\n- eins", Some("<p>Grüße</p><ul><li>eins</li></ul>"))
        change(c)
        c.send()
        w.app.runAll()
        w.later(w.settings.undoSendSeconds.get * 1000L + 100)
        MimeParser.parse(w.smtp.received.last.bytes, MimeCharsets.builtin)
      val m = sent(_ => ())
      assert(m.root.contentType.mimeType == "multipart/alternative")
      assert(m.root.children.map(_.contentType.mimeType) == Vector("text/plain", "text/html"), "the richest last (RFC 2046, 5.1.4)")
      assert(m.plainText.map(_.replace("\r\n", "\n").trim).contains("Grüße\n\n- eins") && m.htmlText.map(_.trim).contains("<p>Grüße</p><ul><li>eins</li></ul>"))
      val withFile = sent(_.attach("plan.pdf", "", "%PDF".getBytes(UTF_8)))
      assert(withFile.root.children.map(_.contentType.mimeType) == Vector("multipart/alternative", "application/pdf"))
      val plain = sent(_.draft.formatted.set(false))
      assert(plain.root.contentType.mimeType == "text/plain" && plain.htmlText.isEmpty)
      assert(w.smtp.received.size == 3)
    finally w.close()
  }

  test("formatting without a form in HTML is not sent as if it were none") {
    val w = World()
    try
      w.start()
      val c = w.composer(ComposeKind.New, None)
      c.draft.to.set("bob@example.org")
      write(c, "Hallo", None)
      c.send()
      assert(c.problem.get.map(_.key).contains("compose.noHtml") && c.state.get == ComposerState.Editing)
      c.draft.formatted.set(false)
      assert(c.check().map(_._2.html) == Right(None))
    finally w.close()
  }

  test("a draft goes into the Drafts folder flagged as a draft") {
    val w = World()
    try
      w.start()
      val c = w.composer(ComposeKind.New, None)
      c.draft.to.set("bob@example.org")
      c.draft.subject.set("Entwurf")
      write(c, "Hallo", Some("<p>Hallo</p>"))
      var saved = Option.empty[Either[MailError, Unit]]
      c.saveDraft(r => saved = Some(r))
      w.app.runAll()
      assert(saved.contains(Right(())), saved)
      val drafts = w.imap.mailbox("Drafts").messages
      assert(drafts.size == 1 && drafts.head.flags == Set("\\Draft", "\\Seen"))
      assert(new String(drafts.head.bytes, UTF_8).contains("Subject: Entwurf"))
      assert(MimeParser.parse(drafts.head.bytes, MimeCharsets.builtin).htmlText.exists(_.contains("<p>Hallo</p>")))
    finally w.close()
  }
