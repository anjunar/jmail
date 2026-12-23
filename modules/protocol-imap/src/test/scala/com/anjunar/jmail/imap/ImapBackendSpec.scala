package com.anjunar.jmail.imap

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.*
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.{MemoryImapServer, TestCrypto}

/** The reading IMAP backend against the server in memory, in the three ways of 10.3. The test keeps a replica as the
  * core will: it applies every batch and must end where the server is.
  */
class ImapBackendSpec extends AnyFunSuite:
  private val account = AccountConfig(AccountId("a1"), "imap", ServerConfig("imap.example.org", 993, TransportSecurity.ImplicitTls), "ada")

  private final class Credentials(password: String) extends CredentialSource:
    var rejected = Vector.empty[String]
    def current(cancel: Cancel): Credential = Credential.Password("ada", password)
    def rejected(credential: Credential, serverText: String): Unit = rejected :+= serverText

  private def message(i: Int): Array[Byte] =
    Vector(
      "From: \"Ada Beispiel\" <ada@example.org>",
      "To: bob@example.org, =?UTF-8?Q?J=C3=BCrgen?= <juergen@example.org>",
      s"Subject: =?UTF-8?Q?Gr=C3=BC=C3=9Fe?= $i",
      "Date: Tue, 08 Dec 2026 10:00:00 +0100",
      s"Message-ID: <m$i@example.org>",
      "References: <a@example.org>",
      " <b@example.org>",
      "List-Unsubscribe: <https://example.org/u>",
      "MIME-Version: 1.0",
      "Content-Type: multipart/mixed; boundary=\"b1\"",
      "",
      "--b1",
      "Content-Type: text/plain; charset=utf-8",
      "",
      s"Hallo $i",
      "--b1",
      "Content-Type: application/pdf; name=\"Bericht.pdf\"",
      "Content-Disposition: attachment; filename=\"Bericht.pdf\"",
      "Content-Transfer-Encoding: base64",
      "",
      "JVBERi0=",
      "--b1--",
      "").mkString("\r\n").getBytes(UTF_8)

  private def server(caps: Set[String], messages: Int): MemoryImapServer =
    val s = MemoryImapServer(caps)
    s.create("INBOX")
    s.create("Sent", Some("\\Sent"))
    s.create("Papierkorb")
    s.create("Archiv/2025")
    (1 to messages).foreach(i => s.deliver("INBOX", message(i), if i % 3 == 0 then Set("\\Seen") else Set.empty))
    s

  private def backend(s: MemoryImapServer, credentials: CredentialSource = Credentials("secret")): ImapBackend =
    val crypto = TestCrypto()
    ImapBackend(account, credentials, s.connector, MimeCharsets.builtin,
      Seq(PlainMechanism(), LoginMechanism(), ScramSha256Mechanism(crypto)), ImapSettings())

  /** The core's view of a folder: UID to flags. */
  private final class Replica:
    val entries = mutable.Map[Long, Flags]()
    var token   = Option.empty[SyncToken]
    var created = Vector.empty[Long]
    var batches = 0

    def round(b: MailBackend, folder: RemoteFolder, limit: Int): Unit =
      var more = true
      while more do
        val batch = b.changes(folder, token, limit, Cancel.none)
        batches += 1
        assert(batches < 1000, "the backend does not end its round")
        assert(batch.created.size <= limit, s"a step reported ${batch.created.size} > $limit")
        if batch.reset then entries.clear()
        val ids = batch.created.map(_.value.toLong)
        assert(ids == ids.sorted.reverse, "created comes newest first")
        created ++= ids
        b.envelopes(folder, batch.created, Cancel.none).foreach(e => entries(e.id.value.toLong) = e.flags)
        batch.updated.foreach(u => if entries.contains(u.id.value.toLong) then entries(u.id.value.toLong) = u.flags)
        batch.destroyed.foreach(d => entries.remove(d.value.toLong))
        token = Some(batch.next)
        more = batch.more

  private def serverView(s: MemoryImapServer, name: String): Map[Long, Flags] =
    s.mailbox(name).messages.map { m =>
      m.uid -> Flags(m.flags.flatMap(SystemFlag.fromImap).foldLeft(0)(_ | _.bit), m.flags.filterNot(_.startsWith("\\")))
    }.toMap

  private def inbox(b: MailBackend): RemoteFolder = b.folders(Cancel.none).folders.find(_.role == FolderRole.Inbox).get

  private val modes = Seq("qresync" -> MemoryImapServer.Full, "condstore" -> MemoryImapServer.CondStore, "windows" -> MemoryImapServer.Plain)

  test("folders: paths, roles from SPECIAL-USE and else from names") {
    modes.foreach { (_, caps) =>
      val folders = backend(server(caps, 0)).folders(Cancel.none).folders
      def role(name: String) = folders.find(_.name == name).map(_.role)
      assert(role("INBOX").contains(FolderRole.Inbox))
      assert(role("Sent").contains(FolderRole.Sent))
      assert(role("Papierkorb").contains(FolderRole.Trash))
      assert(folders.find(_.name == "2025").map(_.path).contains(Seq("Archiv", "2025")))
    }
  }

  test("the strategy follows the server's capabilities") {
    modes.foreach { (name, caps) => assert(backend(server(caps, 0)).capabilities.syncStrategy == name) }
  }

  test("first contact: every message once, newest first, in steps of at most the limit") {
    modes.foreach { (name, caps) =>
      val s = server(caps, 47)
      val b = backend(s)
      val r = Replica()
      r.round(b, inbox(b), 10)
      assert(r.created == (47L to 1L by -1).toVector, name)
      assert(r.entries.toMap == serverView(s, "INBOX"), name)
    }
  }

  test("a later round: new mail, changed flags and expunged messages, in every mode") {
    modes.foreach { (name, caps) =>
      val s = server(caps, 30)
      val b = backend(s)
      val r = Replica()
      val f = inbox(b)
      r.round(b, f, 8)
      r.created = Vector.empty
      (31 to 34).foreach(i => s.deliver("INBOX", message(i)))
      s.setFlags("INBOX", 5, Set("\\Seen", "\\Flagged", "$Work"))
      s.setFlags("INBOX", 31, Set("\\Answered"))
      s.expunge("INBOX", 7)
      s.expunge("INBOX", 33)
      r.round(b, f, 8)
      assert(r.created == Vector(34L, 32L, 31L), name)
      assert(r.entries.toMap == serverView(s, "INBOX"), name)
      assert(r.entries(5L) == Flags(SystemFlag.Seen.bit | SystemFlag.Flagged.bit, Set("$Work")), name)
      // a quiet round changes nothing
      val before = r.entries.toMap
      r.round(b, f, 8)
      assert(r.entries.toMap == before, name)
    }
  }

  test("a new round brings new mail and changed flags first, while older messages are still to come") {
    modes.foreach { (name, caps) =>
      val s     = server(caps, 60)
      val b     = backend(s)
      val f     = inbox(b)
      val first = b.changes(f, None, 10, Cancel.none)
      val swept = b.changes(f, Some(first.next), 10, Cancel.none)
      assert(swept.more, name)
      s.deliver("INBOX", message(61))
      s.setFlags("INBOX", 60, Set("\\Flagged"))
      val stale = b.changes(f, Some(swept.next), 10, Cancel.none)
      assert(!stale.created.exists(_.value == "61"), s"$name: the running round goes on with older mail")
      val fresh = b.changes(f, Some(b.newRound(stale.next)), 10, Cancel.none)
      assert(fresh.created.map(_.value) == Seq("61"), name)
      val after = b.changes(f, Some(fresh.next), 10, Cancel.none)
      assert(after.updated.exists(u => u.id.value == "60" && u.flags.system == SystemFlag.Flagged.bit), name)
    }
  }

  test("a round under many random changes ends where the server is") {
    modes.foreach { (name, caps) =>
      val random = scala.util.Random(42)
      val s      = server(caps, 120)
      val b      = backend(s)
      val r      = Replica()
      val f      = inbox(b)
      (1 to 6).foreach { roundNo =>
        r.round(b, f, 1 + random.nextInt(25))
        assert(r.entries.toMap == serverView(s, "INBOX"), s"$name, round $roundNo")
        (1 to random.nextInt(30)).foreach { k =>
          val uids = s.mailbox("INBOX").uids
          random.nextInt(3) match
            case 0 => s.deliver("INBOX", message(1000 + k))
            case 1 if uids.nonEmpty => s.setFlags("INBOX", uids(random.nextInt(uids.size)), Set("\\Seen") ++ (if random.nextBoolean() then Set("\\Flagged") else Set()))
            case _ if uids.nonEmpty => s.expunge("INBOX", uids(random.nextInt(uids.size)))
            case _ => ()
        }
      }
      r.round(b, f, 7)
      assert(r.entries.toMap == serverView(s, "INBOX"), name)
    }
  }

  test("APPEND puts a message into a folder with its flags and reports its UID where the server does") {
    modes.foreach { (name, caps) =>
      val s    = server(caps, 2)
      val b    = backend(s)
      val sent = b.folders(Cancel.none).folders.find(_.role == FolderRole.Sent).get
      val bytes = message(77)
      val out = b.perform(Seq(RemoteOperation.Append(sent, bytes, Flags(SystemFlag.Seen.bit, Set.empty))), Cancel.none)
      assert(out == Seq(OperationOutcome.Done(Seq(RemoteId("1")))), name)
      val m = s.mailbox("Sent").messages.head
      assert(m.flags == Set("\\Seen") && m.bytes.sameElements(bytes), name)
      assert(s.commands.exists(_.startsWith("APPEND \"Sent\" (\\Seen)")), s.commands)
    }
  }

  test("a new UID validity resets the folder") {
    val s = server(MemoryImapServer.Full, 12)
    val b = backend(s)
    val r = Replica()
    val f = inbox(b)
    r.round(b, f, 5)
    s.renumber("INBOX")
    s.expunge("INBOX", 1)
    r.round(b, f, 5)
    assert(r.entries.toMap == serverView(s, "INBOX"))
  }

  test("envelopes: decoded text, addresses, date, references, server ids, structure") {
    val s = server(MemoryImapServer.Full, 3)
    val b = backend(s)
    val f = inbox(b)
    val e = b.envelopes(f, Seq(RemoteId("2")), Cancel.none).head
    assert(e.subject == "Grüße 2")
    assert(e.from == Seq(Address(Some("Ada Beispiel"), "ada", "example.org")))
    assert(e.to.map(_.name) == Seq(None, Some("Jürgen")))
    assert(e.date == Timestamp(1796720400000L))
    assert(e.received == Timestamp(1796720400000L))
    assert(e.messageId.contains("<m2@example.org>"))
    assert(e.references == Seq("<a@example.org>", "<b@example.org>"))
    assert(e.headers.get("List-Unsubscribe").contains("<https://example.org/u>"))
    assert(e.contentId.contains("M2") && e.threadId.contains("T2"))
    val parts = e.structure.get.walk
    assert(parts.map(p => p.path.value -> p.mimeType) ==
      Seq("TEXT" -> "multipart/mixed", "1" -> "text/plain", "2" -> "application/pdf"))
    assert(parts(2).filename.contains("Bericht.pdf") && parts(2).disposition.contains("attachment"))
    assert(parts(1).params.get("charset").contains("utf-8"))
  }

  test("content: the whole message and one part") {
    val s = server(MemoryImapServer.Full, 2)
    val b = backend(s)
    val f = inbox(b)
    val out = java.io.ByteArrayOutputStream()
    val sink = new ByteSink:
      def write(bytes: Array[Byte], offset: Int, length: Int): Unit = out.write(bytes, offset, length)
    b.content(f, RemoteId("1"), PartPath.whole, sink, Cancel.none)
    assert(java.util.Arrays.equals(out.toByteArray, message(1)))
    out.reset()
    b.content(f, RemoteId("1"), PartPath("2"), sink, Cancel.none)
    assert(String(out.toByteArray, UTF_8).trim == "JVBERi0=")
    assert(intercept[MailException](b.content(f, RemoteId("99"), PartPath.whole, sink, Cancel.none)).error.isInstanceOf[MailError.MessageGone])
  }

  test("content on a connection the server closed while nobody read comes over a new one, once") {
    val s    = server(MemoryImapServer.Full, 2)
    var open = Vector.empty[Lost]
    var down = false
    val connector = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        if down then MailException.raise(MailError.Unreachable("no network"))
        open :+= Lost(s.connector.connect(endpoint, security, timeouts, cancel))
        open.last
    val b = ImapBackend(account, Credentials("secret"), connector, MimeCharsets.builtin, Seq(PlainMechanism()), ImapSettings())
    val f = inbox(b)
    def read(): String =
      val out = java.io.ByteArrayOutputStream()
      b.content(f, RemoteId("1"), PartPath("2"), (bytes, offset, length) => out.write(bytes, offset, length), Cancel.none)
      String(out.toByteArray, UTF_8).trim
    assert(read() == "JVBERi0=" && open.size == 1)

    for error <- Seq(None, Some(MailError.Io("SocketException: Connection reset"))) do
      val before = open.size
      open.last.lost = Some(error)
      assert(read() == "JVBERi0=" && open.size == before + 1, error)

    // Without a network the one new try fails, and that is the answer; no message gone is asked for twice.
    open.last.lost = Some(None)
    down = true
    assert(intercept[MailException](read()).error.isInstanceOf[MailError.Unreachable])
    down = false
    assert(read() == "JVBERi0=")
    val connections = open.size
    assert(intercept[MailException](b.content(f, RemoteId("99"), PartPath.whole, (_, _, _) => (), Cancel.none)).error.isInstanceOf[MailError.MessageGone])
    assert(open.size == connections)
  }

  /** A connection that is found dead at the next read: closed by the server, or with an error. */
  private final class Lost(inner: Transport) extends Transport:
    var lost = Option.empty[Option[MailError]]
    def read(buffer: Array[Byte], offset: Int, length: Int): Int = lost match
      case None              => inner.read(buffer, offset, length)
      case Some(None)        => -1
      case Some(Some(error)) => MailException.raise(error)
    def write(buffer: Array[Byte], offset: Int, length: Int): Unit = if lost.isEmpty then inner.write(buffer, offset, length)
    def flush(): Unit        = inner.flush()
    def startTls(): TlsInfo  = inner.startTls()
    def tls: Option[TlsInfo] = inner.tls
    def close(): Unit        = inner.close()

  test("login: AUTHENTICATE PLAIN where offered, IMAP LOGIN otherwise; a refused password is reported, not retried") {
    val withSasl = server(MemoryImapServer.Full, 0)
    backend(withSasl).folders(Cancel.none)
    assert(withSasl.commands.exists(_.startsWith("AUTHENTICATE PLAIN")))
    val withoutSasl = server(MemoryImapServer.Full - "AUTH=PLAIN", 0)
    backend(withoutSasl).folders(Cancel.none)
    assert(withoutSasl.commands.contains("LOGIN <hidden>"))
    val wrong = Credentials("wrong")
    val e     = intercept[MailException](backend(server(MemoryImapServer.Full, 0), wrong).folders(Cancel.none))
    assert(e.error.isInstanceOf[MailError.AuthenticationFailed])
    assert(wrong.rejected.size == 1)
  }

  test("QRESYNC is enabled and used; CONDSTORE alone compares UID sets") {
    val q = server(MemoryImapServer.Full, 5)
    val r = Replica()
    val b = backend(q)
    r.round(b, inbox(b), 10)
    q.setFlags("INBOX", 2, Set("\\Seen"))
    r.round(b, inbox(b), 10)
    assert(q.commands.contains("ENABLE QRESYNC"))
    assert(q.commands.exists(c => c.startsWith("UID FETCH 1:5 (UID FLAGS) (CHANGEDSINCE") && c.endsWith("VANISHED)")))
    val c  = server(MemoryImapServer.CondStore, 5)
    val rc = Replica()
    val bc = backend(c)
    rc.round(bc, inbox(bc), 10)
    c.expunge("INBOX", 3)
    rc.round(bc, inbox(bc), 10)
    assert(c.commands.exists(_.startsWith("UID SEARCH RETURN (ALL) UID 1:5")))
    assert(!rc.entries.contains(3L))
  }

  test("UID sets and tokens") {
    val a = UidSet.parse("1:5,7,9:12")
    assert(a.size == 10 && a.contains(7) && !a.contains(8) && a.render == "1:5,7,9:12")
    assert((a -- UidSet.parse("3,10:11")).render == "1:2,4:5,7,9,12")
    assert((a ++ UidSet.of(Seq(6L, 8L))).render == "1:12")
    assert(a.largest(4).render == "9:12" && a.largest(5).render == "7,9:12")
    assert(a.within(4, 9).render == "4:5,7,9")
    val t = ImapToken(7, 100, 90, UidSet.parse("1:40"), Some(55), Some(UidSet.parse("41:99")), Some(60), swept = true)
    assert(ImapToken.decode(t.encode).contains(t))
    assert(ImapToken.decode(SyncToken("jmap:xyz")).isEmpty)
  }

  test("operations: flags, a move with the new UIDs, a delete for good; the replica follows in every mode") {
    val withoutMove = MemoryImapServer.Full - "MOVE"
    val withoutUidPlus = MemoryImapServer.Plain - "MOVE" - "UIDPLUS"
    (modes :+ ("copy" -> withoutMove) :+ ("no uidplus" -> withoutUidPlus)).foreach { (name, caps) =>
      val s = server(caps, 6)
      val b = backend(s)
      val r = Replica()
      val folders = b.folders(Cancel.none).folders
      val f       = folders.find(_.role == FolderRole.Inbox).get
      val archive = folders.find(_.name == "2025").get
      r.round(b, f, 10)
      val seen = Flags(SystemFlag.Seen.bit, Set.empty)
      val outcomes = b.perform(Seq(
        RemoteOperation.SetFlags(f, Seq(RemoteId("1"), RemoteId("2")), seen, Flags.empty),
        RemoteOperation.SetFlags(f, Seq(RemoteId("3")), Flags(SystemFlag.Flagged.bit, Set("$Work")), seen),
        RemoteOperation.Move(f, Seq(RemoteId("5"), RemoteId("4")), archive),
        RemoteOperation.Destroy(f, Seq(RemoteId("6"))),
        RemoteOperation.Move(f, Seq(RemoteId("1")), archive.copy(id = "Nirgends"))
      ), Cancel.none)
      assert(s.mailbox("INBOX").messages.find(_.uid == 1).exists(_.flags == Set("\\Seen")), name)
      assert(s.mailbox("INBOX").messages.find(_.uid == 3).exists(_.flags == Set("\\Flagged", "$Work")), name)
      assert(s.mailbox("Archiv/2025").messages.map(_.uid) == Seq(1L, 2L), name)
      val moved = outcomes(2)
      if caps.contains("UIDPLUS") then
        assert(moved == OperationOutcome.Done(Seq(RemoteId("2"), RemoteId("1"))), name)
        assert(s.mailbox("INBOX").uids == Vector(1L, 2L, 3L), name)
      else
        assert(moved == OperationOutcome.Done(Nil), name)
        // Without UIDPLUS nothing is removed that JMail did not name: the messages stay, marked as deleted (10.5).
        assert(s.mailbox("INBOX").messages.filter(_.flags.contains("\\Deleted")).map(_.uid) == Seq(4L, 5L, 6L), name)
      assert(outcomes(4) match
        case OperationOutcome.Failed(MailError.Rejected(_)) => true
        case _                                              => false, s"$name: ${outcomes(4)}")
      r.round(b, f, 10)
      assert(r.entries.toMap == serverView(s, "INBOX"), name)
    }
  }

  test("IDLE: a hint when the watch stands and on every change; stop ends it without DONE; no IDLE is reported") {
    val s     = server(MemoryImapServer.Full, 2)
    val b     = backend(s)
    val box   = inbox(b)
    val hints = java.util.concurrent.LinkedBlockingQueue[ChangeHint]()
    val w     = b.watch(Seq(box), h => hints.put(h))
    val ended = java.util.concurrent.CompletableFuture.runAsync(() => w.run())
    def hint(): ChangeHint =
      Option(hints.poll(5, java.util.concurrent.TimeUnit.SECONDS)).getOrElse(fail(s"no hint: ${s.commands}"))
    assert(hint() == ChangeHint(Some(box)), "the first hint: the watch stands")
    // The commands are in once the hint came; IDLE itself may still be on its way.
    while !s.commands.contains("IDLE") do Thread.sleep(5)
    s.deliver("INBOX", message(3))
    assert(hint().folder.contains(box))
    s.setFlags("INBOX", 1, Set("\\Flagged"))
    assert(hint().folder.contains(box))
    w.stop()
    ended.get(5, java.util.concurrent.TimeUnit.SECONDS)
    assert(!s.commands.contains("DONE"))
    assert(b.capabilities.push)
    b.close()

    val plain = backend(server(MemoryImapServer.Full - "IDLE", 1))
    assert(!plain.capabilities.push)
    val refused = intercept[MailException](plain.watch(Seq(inbox(plain)), _ => ()).run())
    assert(refused.error.isInstanceOf[MailError.Unsupported])
  }

  test("search: header and text on the server, newest first, at most the limit; UTF-8 only where needed") {
    for caps <- Seq(MemoryImapServer.Full, MemoryImapServer.Plain) do
      val s = server(caps, 5)
      val b = backend(s)
      val box = inbox(b)
      assert(b.search(box, "Hallo 3", 10, Cancel.none) == Seq(RemoteId("3")))
      assert(b.search(box, "hallo", 3, Cancel.none) == Seq("5", "4", "3").map(RemoteId(_)))
      assert(b.search(box, "Grüße 2", 10, Cancel.none) == Seq(RemoteId("2")))
      assert(b.search(box, "nirgends", 10, Cancel.none).isEmpty)
      assert(s.commands.exists(_.startsWith("UID SEARCH")) && s.commands.exists(_.contains("CHARSET UTF-8")))
      assert(!s.commands.exists(c => c.contains("CHARSET") && c.contains("Hallo")))
      b.close()
  }
