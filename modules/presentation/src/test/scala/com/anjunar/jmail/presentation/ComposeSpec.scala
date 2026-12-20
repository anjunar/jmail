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
import com.anjunar.jmail.state.{AccountState, ComposeSettings, Identity, PasswordAuth, ReadingSettings, ServerSettings}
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
      def onArrival(listener: com.anjunar.jmail.core.Arrival => Unit) = com.anjunar.scalaee.property.Subscription.onClose(())
      val sessions = ListProperty[AccountSession](only)
      def session(id: String) = sessions.iterator.find(_.id == id)
      val notices = ListProperty[Message]()
      def refresh(): Unit = ()
      def setPassword(id: String, password: Array[Char]): Unit = ()
      def remove(id: String): Unit = ()
      def close(): Unit = ()
    val state = AccountState.of("a1", "Ada", ServerSettings("imap.example.org"), ServerSettings("smtp.example.org", 465),
      PasswordAuth("ada"), Seq(Identity("Ada Lovelace", "ada@example.org", "Ada\nAnalytical Engines")))
    val settings = ComposeSettings()

    val told   = scala.collection.mutable.Buffer[Message]()
    val keeper = DraftKeeper(store, tasks, app, log, told += _)

    /** What is kept on this computer, as the next run of JMail finds it. */
    def kept(): Seq[KeptDraft] =
      var found = Seq.empty[KeptDraft]
      DraftKeeper(store, tasks, app, log, told += _).load(ds => found = ds)
      app.runAll()
      found

    var words = QuoteWords.of("de")

    def blank(): ComposerModel =
      ComposerModel(accounts, () => Seq(state), settings, TestCrypto(), clock, MimeCharsets.builtin, _ => 60, Some(keeper), words)

    def composer(kind: ComposeKind, from: Option[ComposeSource]): ComposerModel =
      val c = blank()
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

  test("what stands around a quote is in the user's language, and is known in every one") {
    val w = World()
    try
      val src = w.start()
      w.words = QuoteWords.of("fr")
      assert(w.composer(ComposeKind.Reply, Some(src)).draft.body.get.contains("\n\nBob a écrit :\n> Kommst du?"))
      val fwd = w.composer(ComposeKind.Forward, Some(src)).draft.body.get
      assert(fwd.contains("-------- Message transféré --------\nObjet: Frage\nDe: Bob <bob@example.org>\nÀ: "), fwd)
      for (tag, words) <- QuoteWords.all do
        val quoted = Quoting.quote("Ja?", src.envelope.from.headOption, words)
        assert(Quoting.swapSignature(quoted, "", "Ada").contains(s"\n\n-- \nAda$quoted"), tag)
        val forwarded = Quoting.forwarded("Ja?", src.envelope, words)
        assert(Quoting.swapSignature(forwarded, "", "Ada").contains(s"\n\n-- \nAda$forwarded"), tag)
      assert(QuoteWords.of("xx") == QuoteWords.English)
    finally w.close()
  }

  test("another sender: its signature takes the place of the one before, above the quote; one the user changed stays") {
    val w = World()
    try
      val src = w.start()
      w.state.identities.add(Identity("Ada Lovelace", "ada@work.example.org", "Ada\nBüro"))
      w.state.identities.add(Identity("Ada", "ada@other.example.org", ""))
      w.settings.format.set("plain")
      val r = w.composer(ComposeKind.Reply, Some(src))
      val Seq(home, work, none) = r.senders.snapshot
      assert(r.draft.sender.get.contains(home))
      r.draft.body.set("Ja." + r.draft.body.get)
      val quote = "\n\nBob schrieb:\n> Kommst du?\n>> alt\n"
      assert(r.choose(Some(work)).contains(SignatureChange("Ada\nAnalytical Engines", "Ada\nBüro")))
      assert(r.draft.sender.get.contains(work))
      assert(r.draft.body.get == "Ja.\n\n-- \nAda\nBüro" + quote, r.draft.body.get)
      r.choose(Some(none))
      assert(r.draft.body.get == "Ja." + quote, r.draft.body.get)
      r.choose(Some(home))
      assert(r.draft.body.get == "Ja.\n\n-- \nAda\nAnalytical Engines" + quote, r.draft.body.get)
      assert(r.choose(Some(home)).isEmpty, "the same signature")
      r.draft.body.set(r.draft.body.get.replace("Analytical Engines", "AE"))
      val changed = r.draft.body.get
      r.choose(Some(work))
      assert(r.draft.body.get == changed, "a signature the user changed is the user's")
    finally w.close()
  }

  test("the signature in a text: a new message, a forward, a forwarded message with the same signature") {
    assert(Quoting.swapSignature("", "", "Ada").contains("\n\n-- \nAda"))
    assert(Quoting.swapSignature("\n\n-- \nAda", "Ada", "").contains(""))
    assert(Quoting.swapSignature("Hallo\n", "", "Ada").contains("Hallo\n\n-- \nAda"))
    assert(Quoting.swapSignature("Hallo", "Ada", "Eva").isEmpty, "no signature to change")
    val forwarded = s"\n\n${QuoteWords.of("de").forwarded}\nBetreff: Frage\n\nKommst du?\n\n-- \nAda\n"
    val signed = Quoting.swapSignature(forwarded, "", "Ada").get
    assert(signed == s"\n\n-- \nAda$forwarded", signed)
    assert(Quoting.swapSignature(signed, "Ada", "Eva").contains(s"\n\n-- \nEva$forwarded"), "one's own, not the forwarded one")
    assert(Quoting.swapSignature(signed, "Ada", "").contains(forwarded))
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

  test("a draft saved again replaces the one before, and sending takes it away") {
    val w = World()
    try
      w.start()
      val c = w.composer(ComposeKind.New, None)
      c.draft.to.set("bob@example.org")
      c.draft.bcc.set("Eve <eve@example.org>")
      c.draft.subject.set("Entwurf")
      def save(text: String): Unit =
        c.draft.body.set(text)
        var saved = Option.empty[Either[MailError, Unit]]
        c.saveDraft(r => saved = Some(r))
        w.app.runAll()
        assert(saved.contains(Right(())), saved)
      save("eins")
      save("zwei")
      save("drei")
      val drafts = w.imap.mailbox("Drafts").messages
      assert(drafts.size == 1, drafts.map(d => new String(d.bytes, UTF_8)))
      val m = MimeParser.parse(drafts.head.bytes, MimeCharsets.builtin)
      assert(m.plainText.exists(_.trim == "drei") && m.headers.raw("Bcc").contains("Eve <eve@example.org>"))
      c.send()
      w.app.runAll()
      w.later(w.settings.undoSendSeconds.get * 1000L + 100)
      assert(w.smtp.received.size == 1 && w.imap.mailbox("Drafts").messages.isEmpty)
      val sent = w.smtp.received.head
      assert(sent.recipients == Vector("bob@example.org", "eve@example.org") && !new String(sent.bytes, UTF_8).contains("Bcc"))
    finally w.close()
  }

  /** A draft as another program leaves it: text and HTML with an image in it, and a file. */
  private val foreign = Vector("From: Ada <ada@example.org>", "To: Bob <bob@example.org>", "Cc: Dora <dora@example.org>",
    "Bcc: Eve <eve@example.org>", "Subject: Angebot", "Message-ID: <d1@example.org>", "In-Reply-To: <q1@example.org>",
    "References: <q0@example.org> <q1@example.org>", "Date: Tue, 08 Dec 2026 11:00:00 +0100", "MIME-Version: 1.0",
    "Content-Type: multipart/mixed; boundary=m", "", "--m", "Content-Type: multipart/related; boundary=r", "", "--r",
    "Content-Type: multipart/alternative; boundary=a", "", "--a", "Content-Type: text/plain; charset=utf-8", "", "Hallo Bob", "",
    "--a", "Content-Type: text/html; charset=utf-8", "", "<p>Hallo <b>Bob</b><img src=\"cid:i1\"></p>", "", "--a--",
    "--r", "Content-Type: image/png", "Content-ID: <i1>", "Content-Disposition: inline", "Content-Transfer-Encoding: base64", "", "iVBORw==", "--r--",
    "--m", "Content-Type: application/pdf; name=plan.pdf", "Content-Disposition: attachment; filename=plan.pdf",
    "Content-Transfer-Encoding: base64", "", "JVBERg==", "--m--", "").mkString("\r\n").getBytes(UTF_8)

  test("a draft of another program: all of it comes into the composer, and what is saved or sent takes its place") {
    val w = World()
    try
      w.start()
      w.imap.deliver("Drafts", foreign)
      val drafts = w.session.folders.iterator.find(_.role == FolderRole.Drafts).get
      w.session.sync(drafts, 10)(_ => ())
      w.app.runAll()
      w.app.onAppThread = false
      val entry = try w.store.read(MailIndex.folderId("a1", drafts).fold(Vector.empty)(id => MailIndex.top(id, 10))).head finally w.app.onAppThread = true
      val navigation = Navigation()
      val list   = MessageListModel(w.accounts, navigation, w.store, w.tasks, w.app, w.log)
      val reader = ReaderModel(w.accounts, navigation, list, ReadingSettings(), ListProperty[String](), MimeCharsets.builtin, w.tasks, w.app)
      navigation.message.set(Some(MessageKey(FolderKey("a1", drafts.id), entry.id)))
      w.app.runAll()
      assert(reader.header.get.exists(_.draft))
      var found = Option.empty[Either[MailError, ComposeSource]]
      reader.draftSource(r => found = Some(r))
      w.app.runAll()
      val source = found.get.fold(e => fail(e.toString), identity)
      val c = w.composer(ComposeKind.Draft, Some(source))
      assert(c.draft.to.get == "Bob <bob@example.org>" && c.draft.cc.get == "Dora <dora@example.org>" && c.draft.bcc.get == "Eve <eve@example.org>")
      assert(c.draft.subject.get == "Angebot" && c.draft.formatted.get)
      assert(c.draft.body.get.trim == "Hallo Bob", "no signature added")
      assert(c.draft.html.get.exists(_.contains("<b>Bob</b>")))
      assert(c.draft.attachments.snapshot.map(a => (a.name, a.mimeType, new String(a.bytes.drop(1), UTF_8))) ==
        Vector(("plan.pdf", "application/pdf", "PDF"), ("Bild.png", "image/png", "PNG")), "the embedded image as a file")

      write(c, "Hallo Bob und Dora", Some("<p>Hallo Bob und Dora</p>"))
      var saved = Option.empty[Either[MailError, Unit]]
      c.saveDraft(r => saved = Some(r))
      w.app.runAll()
      assert(saved.contains(Right(())))
      assert(w.imap.mailbox("Drafts").messages.size == 1)
      c.send()
      w.app.runAll()
      w.later(w.settings.undoSendSeconds.get * 1000L + 100)
      assert(w.imap.mailbox("Drafts").messages.isEmpty && w.smtp.received.size == 1)
      val m = MimeParser.parse(w.smtp.received.head.bytes, MimeCharsets.builtin)
      assert(m.headers.raw("In-Reply-To").contains("<q1@example.org>") && m.headers.raw("References").contains("<q0@example.org> <q1@example.org>"))
      assert(m.attachments.flatMap(_.filename) == Vector("plan.pdf", "Bild.png") && m.htmlText.exists(_.contains("und Dora")))
      reader.close()
    finally w.close()
  }

  test("what is written is kept on this computer after a pause, and the next run goes on with it") {
    val w = World()
    try
      val src = w.start()
      val c = w.composer(ComposeKind.Reply, Some(src))
      c.watch()
      w.later(DraftKeeper.PauseMillis + 1)
      assert(w.kept().isEmpty, "nothing written, nothing kept")
      write(c, "Ja.", Some("<p>Ja.</p>"))
      c.draft.bcc.set("eve@example.org")
      c.attach("plan.pdf", "", "%PDF".getBytes(UTF_8))
      w.later(DraftKeeper.PauseMillis - 1)
      assert(w.kept().isEmpty)
      w.later(2)
      val Seq(found) = w.kept(): @unchecked
      assert(w.imap.mailbox("Drafts").messages.isEmpty, "on this computer only")

      val again = w.blank()
      again.restore(found)
      assert(again.unsaved && again.problem.get.isEmpty)
      assert(again.draft.sender.get == c.draft.sender.get && again.draft.to.get == "Bob <bob@example.org>" && again.draft.bcc.get == "eve@example.org")
      assert(again.draft.subject.get == "Re: Frage" && again.draft.body.get == "Ja." && again.draft.formatted.get)
      assert(again.draft.document.get.contains("{}") && again.draft.html.get.contains("<p>Ja.</p>"))
      again.send()
      w.app.runAll()
      assert(w.kept().isEmpty, "it waits in the outbox now")
      w.later(w.settings.undoSendSeconds.get * 1000L + 100)
      val m = MimeParser.parse(w.smtp.received.head.bytes, MimeCharsets.builtin)
      assert(m.headers.raw("In-Reply-To").contains("<q1@example.org>") && m.attachments.flatMap(_.filename) == Vector("plan.pdf"))
      assert(w.imap.mailbox("INBOX").messages.head.flags.contains("\\Answered"), "still the answer to its question")
    finally w.close()
  }

  test("a kept draft goes when it is thrown away or saved on the server; what changed meanwhile stays") {
    val w = World()
    try
      w.start()
      def writing(text: String): ComposerModel =
        val c = w.composer(ComposeKind.New, None)
        c.draft.to.set("bob@example.org")
        c.watch()
        c.draft.body.set(text)
        w.later(DraftKeeper.PauseMillis)
        assert(w.kept().map(_.body) == Seq(text))
        c
      val thrown = writing("eins")
      thrown.draft.body.set("eins und")
      thrown.discard()
      thrown.leave()
      w.later(DraftKeeper.PauseMillis)
      assert(w.kept().isEmpty)

      val saved = writing("zwei")
      saved.saveDraft(_ => ())
      w.app.runAll()
      assert(w.kept().isEmpty && w.imap.mailbox("Drafts").messages.size == 1)
      saved.saveDraft(_ => ())
      saved.draft.body.set("zwei und mehr")
      w.app.runAll()
      saved.leave()
      val Seq(left) = w.kept(): @unchecked
      assert(left.body == "zwei und mehr" && left.saved.isDefined, "with the draft on the server it replaces")
      val again = w.blank()
      again.restore(left)
      again.saveDraft(_ => ())
      w.app.runAll()
      val drafts = w.imap.mailbox("Drafts").messages
      assert(drafts.size == 1 && new String(drafts.head.bytes, UTF_8).contains("zwei und mehr") && w.kept().isEmpty)
    finally w.close()
  }

  test("a message taken back from the outbox is kept at once") {
    val w = World()
    try
      w.start()
      val c = w.composer(ComposeKind.New, None)
      c.draft.to.set("bob@example.org")
      c.draft.body.set("Hallo")
      c.watch()
      c.send()
      w.app.runAll()
      c.leave()
      assert(c.state.get.isInstanceOf[ComposerState.Queued] && w.kept().isEmpty)
      c.undo(_ => ())
      w.app.runAll()
      assert(c.unsaved && w.kept().map(_.body) == Seq("Hallo"))
    finally w.close()
  }

  test("closing with a draft the server does not take: it stays on this computer, and the user is told") {
    val w = World()
    try
      // Not connected: the account has no folders yet.
      val c = w.composer(ComposeKind.New, None)
      c.draft.subject.set("Angebot")
      c.watch()
      c.saveAndLeave()
      c.leave()
      w.app.runAll()
      assert(w.kept().map(_.subject) == Seq("Angebot"))
      assert(w.told.toSeq == Seq(Message("compose.keptHere", Seq("Angebot"))))
    finally w.close()
  }

  test("a kept draft whose file is gone opens without it and says so") {
    val w = World()
    try
      val c = w.composer(ComposeKind.New, None)
      c.watch()
      c.attach("plan.pdf", "", "%PDF".getBytes(UTF_8))
      c.leave()
      w.app.runAll()
      w.files.files.keys.filter(_._1 == AppDirectory.Blobs).toSeq.foreach(w.files.files.remove)
      val again = w.blank()
      again.restore(w.kept().head)
      assert(again.draft.attachments.isEmpty && again.problem.get.contains(Message("compose.filesGone", Seq("plan.pdf"))))
    finally w.close()
  }
