package com.anjunar.jmail.presentation

import java.nio.charset.{Charset, StandardCharsets}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.{AccountStatus, DefaultAccounts}
import com.anjunar.jmail.domain.{Cancel, FolderRole}
import com.anjunar.jmail.imap.ImapBackendFactory
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{DefaultStateStore, FolderRef, JsonStateCodec, StateStore}
import com.anjunar.jmail.store.{MailStore, SqliteMailStore}
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

final class PresentationSpec extends AnyFunSuite:

  private def part(path: String, mime: String, id: Option[String] = None, disposition: Option[String] = None,
      filename: Option[String] = None, children: Seq[RemotePart] = Nil): RemotePart =
    RemotePart(PartPath(path), mime, Map.empty, id, None, None, 10, disposition, filename, children)

  private val related =
    part("TEXT", "multipart/mixed", children = Seq(
      part("1", "multipart/related", children = Seq(
        part("1.1", "multipart/alternative", children = Seq(part("1.1.1", "text/plain"), part("1.1.2", "text/html"))),
        part("1.2", "image/png", id = Some("<logo@example.org>"), disposition = Some("inline"), filename = Some("logo.png"))
      )),
      part("2", "application/pdf", disposition = Some("attachment"), filename = Some("Bericht.pdf")),
      part("3", "message/rfc822", children = Seq(part("3.1", "text/plain")))
    ))

  test("the text of a message: the richest alternative, or the plain one on request; files apart from embedded images"):
    assert(MessageParts.body(related, preferPlain = false).map(_.path.value).contains("1.1.2"))
    assert(MessageParts.body(related, preferPlain = true).map(_.path.value).contains("1.1.1"))
    val shown = MessageParts.body(related, preferPlain = false)
    assert(MessageParts.attachments(related, shown).map(_.path.value) == Seq("2", "3"))
    assert(MessageParts.byContentId(related, "logo@example.org").map(_.path.value).contains("1.2"))
    assert(MessageParts.body(part("1", "application/pdf"), preferPlain = false).isEmpty)

  test("the mail shell: CSP by policy, cid to jmail-msg, external content found"):
    val html = """<p><img src="cid:logo@example.org"><img src='https://t.example/p.gif'></p>"""
    val blocked = MailDocument.page(MailDocument.Body.Html(html), "m1", RemoteContentPolicy.Blocked)
    assert(blocked.html.contains("""src="jmail-msg://m1/cid/logo@example.org""""))
    assert(blocked.html.contains("img-src jmail-msg: data:;"))
    assert(blocked.hasRemoteContent)
    val allowed = MailDocument.page(MailDocument.Body.Html(html), "m1", RemoteContentPolicy.ImagesAllowed)
    assert(allowed.html.contains("img-src jmail-msg: data: https:;"))
    assert(MailDocument.text(blocked.html).startsWith("<") == false)
    val plain = "Hallo\n  eingerückt <x>\n\n> zitiert\n>> tiefer\n>\n> wieder\nhttps://example.org/a?b=1&c=2 Ende"
    assert(MailDocument.text(MailDocument.page(MailDocument.Body.Plain(plain), "m1", RemoteContentPolicy.Blocked).html) == plain)
    assert(!MailDocument.hasRemote("""<a href="https://example.org">x</a><div style="background:url(jmail-msg://m/cid/a)">"""))
    assert(MailDocument.hasRemote("""<td background="//cdn.example/bg.png">"""))
    assert(MailDocument.hasRemote("""<div style="background: url( 'http://x/y.png' )">"""))

  test("the rules of a mail page: its document, its own parts, external images only after release"):
    val origin   = MailDocument.origin("m4")
    val blocked  = LoadedPage(WebRules.documentUrl(origin, 1), "<p>hi", origin, RemoteContentPolicy.Blocked)
    val released = blocked.copy(remote = RemoteContentPolicy.ImagesAllowed)
    val parts = new ResourceResolver:
      def resolve(url: String, cancel: Cancel): Option[WebResource] =
        if url == origin + "cid/logo" then Some(WebResource("image/png", Array[Byte](1, 2))) else None
    def ask(page: LoadedPage, url: String, kind: String, method: String = "GET", profile: WebProfile = WebProfile.Mail) =
      WebRules.answer(profile, Some(page), parts, WebRequest(url, method, kind), Cancel.none)

    ask(blocked, "jmail-msg://m4/doc/1", "document") match
      case WebAnswer.Serve(resource, headers) =>
        assert(String(resource.bytes, StandardCharsets.UTF_8) == "<p>hi" && resource.mimeType == "text/html")
        assert(headers.contains("Content-Security-Policy" -> MailDocument.policy(RemoteContentPolicy.Blocked)))
        assert(headers.contains("Referrer-Policy" -> "no-referrer"))
      case other => fail(other.toString)
    assert(ask(blocked, origin + "cid/logo", "image").isInstanceOf[WebAnswer.Serve])
    assert(ask(blocked, origin + "cid/other", "image") == WebAnswer.Deny)
    assert(ask(blocked, "jmail-msg://m4/doc/0", "document") == WebAnswer.Deny, "an older page of the same message")
    assert(ask(blocked, "jmail-msg://m9/cid/logo", "image") == WebAnswer.Deny, "parts of another message")
    assert(ask(blocked, origin + "cid/logo", "frame") == WebAnswer.Deny)
    assert(ask(blocked, "jmail-msg://m4/doc/1", "document", method = "POST") == WebAnswer.Deny)
    assert(ask(blocked, "https://t.example/p.gif", "image") == WebAnswer.Deny)
    assert(ask(released, "https://t.example/p.gif", "image") == WebAnswer.Network)
    assert(ask(released, "HTTPS://t.example/p.gif", "image") == WebAnswer.Network)
    assert(ask(released, "http://t.example/p.gif", "image") == WebAnswer.Deny, "only https")
    assert(ask(released, "https://t.example/s.css", "style") == WebAnswer.Deny, "only images")
    assert(ask(released, "https://t.example/f.woff", "font") == WebAnswer.Deny)
    assert(ask(released, "https://t.example/", "frame") == WebAnswer.Deny)
    assert(ask(released, "https://t.example/p.gif", "image", profile = WebProfile.App) == WebAnswer.Deny)
    assert(WebRules.answer(WebProfile.Mail, None, parts, WebRequest(origin + "cid/logo", "GET", "image"), Cancel.none) == WebAnswer.Deny)

  test("plain text: escaped, quotes as blockquotes, addresses as links"):
    val html = MailDocument.plainToHtml("> Wie geht's?\n>> <script>\nGut: https://example.org/a?b=1&c=2.\n")
    assert(html.contains("<blockquote>Wie geht&#39;s?\n<blockquote>&lt;script&gt;\n</blockquote></blockquote>Gut: "))
    assert(html.contains("""<a href="https://example.org/a?b=1&amp;c=2">https://example.org/a?b=1&amp;c=2</a>."""))

  test("the shell in the dark theme: a text message follows it, HTML mail stays paper, dimmed or inverted"):
    import MailDocument.{Body, DarkMail, Look}
    val blocked = RemoteContentPolicy.Blocked
    val light   = MailDocument.page(Body.Plain("Hallo"), "m1", blocked).html
    assert(light.contains("""content="light"""") && !light.contains("#181a20"))
    val darkText = MailDocument.page(Body.Plain("Hallo"), "m1", blocked, Look(dark = true, DarkMail.Dimmed)).html
    assert(darkText.contains("""content="dark"""") && darkText.contains("background:#181a20"))
    val html = Body.Html("<p>Hallo</p>")
    assert(!MailDocument.page(html, "m1", blocked, Look(dark = true, DarkMail.Paper)).html.contains("filter"))
    assert(MailDocument.page(html, "m1", blocked, Look(dark = true, DarkMail.Dimmed)).html.contains("brightness(0.94)"))
    assert(MailDocument.page(html, "m1", blocked, Look(dark = true, DarkMail.Dark)).html.contains("invert(1)"))
    assert(!MailDocument.page(html, "m1", blocked, Look(dark = true, DarkMail.Dark)).html.contains("#181a20"))
    assert(DarkMail.of("whatever") == DarkMail.Dimmed)

  test("the folder tree: roles first in a fixed order, the rest by name, parents the server does not list"):
    def folder(path: Seq[String], role: FolderRole = FolderRole.None) =
      RemoteFolder(path.mkString("/"), path, Some('/'), role, selectable = true, Set.empty)
    val folders = Seq(
      folder(Seq("Zeitung")), folder(Seq("Archiv", "2025")), folder(Seq("Papierkorb"), FolderRole.Trash),
      folder(Seq("Gesendet"), FolderRole.Sent), folder(Seq("INBOX"), FolderRole.Inbox), folder(Seq("anderes")))
    val closed = FolderTreeModel.folderRows("a1", folders, Set.empty)
    assert(closed.collect { case f: FolderRow.Folder => f.name } == Seq("INBOX", "Gesendet", "Papierkorb", "anderes", "Archiv", "Zeitung"))
    val archive = closed.collectFirst { case f: FolderRow.Folder if f.name == "Archiv" => f }.get
    assert(!archive.selectable && archive.children && !archive.expanded)
    val open = FolderTreeModel.folderRows("a1", folders, Set(archive.key))
    assert(open.collect { case f: FolderRow.Folder => f.name -> f.depth }.slice(4, 6) == Seq("Archiv" -> 0, "2025" -> 1))

  // --- end to end ---------------------------------------------------------------------------------------------------

  private def mail(lines: String*): Array[Byte] = lines.mkString("\r\n").getBytes(StandardCharsets.ISO_8859_1)

  private val report = mail(
    "From: Bob <bob@example.org>", "To: Ada <ada@example.org>", "Subject: Bericht", "Message-ID: <r1@example.org>",
    "Date: Tue, 8 Dec 2026 09:00:00 +0100", "MIME-Version: 1.0", "Content-Type: multipart/mixed; boundary=\"mix\"", "",
    "--mix", "Content-Type: multipart/related; boundary=\"rel\"", "",
    "--rel", "Content-Type: multipart/alternative; boundary=\"alt\"", "",
    "--alt", "Content-Type: text/plain; charset=utf-8", "", "Hallo Ada, siehe Bild.",
    "--alt", "Content-Type: text/html; charset=utf-8", "Content-Transfer-Encoding: quoted-printable", "",
    "<p>Hallo Ada, siehe <img src=3D\"cid:logo@example.org\"></p>",
    "--alt--",
    "--rel", "Content-Type: image/png", "Content-ID: <logo@example.org>", "Content-Disposition: inline",
    "Content-Transfer-Encoding: base64", "", "iVBORw0KGgo=",
    "--rel--",
    "--mix", "Content-Type: application/pdf; name=\"Bericht.pdf\"", "Content-Disposition: attachment; filename=\"Bericht.pdf\"",
    "Content-Transfer-Encoding: base64", "", "JVBERi0=",
    "--mix--", "")

  private val reply = mail(
    "From: Carla <carla@example.org>", "To: Ada <ada@example.org>", "Subject: Re: Frage", "Message-ID: <r2@example.org>",
    "Date: Tue, 8 Dec 2026 09:30:00 +0100", "MIME-Version: 1.0",
    "Content-Type: text/plain; charset=iso-8859-1; format=flowed", "Content-Transfer-Encoding: 8bit", "",
    "> Wie geht's?", "Gut, danke. ", "Grüße", "")

  private val newsletter = mail(
    "From: News <news@example.org>", "To: Ada <ada@example.org>", "Subject: Neuigkeiten", "Message-ID: <r3@example.org>",
    "Date: Tue, 8 Dec 2026 10:00:00 +0100", "MIME-Version: 1.0", "Content-Type: text/html; charset=utf-8", "",
    "<p>Neu <img src=\"https://tracker.example/p.gif\"> <a href=\"https://example.org/x\">mehr</a></p>", "")

  private val config =
    """{
      |  "version": 1,
      |  "accounts": [ { "id": "a1", "name": "Privat", "protocol": "imap",
      |    "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a1" } } ],
      |  "session": { "navigation": { "folder": { "account": "a1", "role": "sent", "path": "Gesendet" } } }
      |}""".stripMargin

  private object JdkTestCharsets extends Charsets:
    private def of(name: String): Option[Charset] =
      try Some(Charset.forName(name))
      catch case _: IllegalArgumentException => None
    def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
      of(charset).map(String(bytes, offset, length, _))
    def encode(text: String, charset: String): Option[Array[Byte]] = of(charset).map(text.getBytes(_))

  test("from config.json to a message in the reading pane, through CDI and IMAP"):
    val server = MemoryImapServer()
    server.create("INBOX")
    server.create("Gesendet", Some("\\Sent"))
    server.create("Archiv/2025")
    Seq(report, reply, newsletter).foreach(server.deliver("INBOX", _))

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    val log     = MemoryLog()
    val app     = ManualAppThread()
    val tasks   = OffAppTasks(app)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-presentation").toString)
    val secrets = MemorySecretStore()
    secrets.secrets("jmail/a1") = "secret"

    CdiTestKit
      .of(
        Reflection.of[JsonStateCodec],
        Reflection.of[DefaultStateStore],
        Reflection.of[DefaultAccounts],
        Reflection.of[DefaultViewModels],
        Reflection.of[ImapBackendFactory],
        Reflection.of[PlainMechanism],
        Reflection.of[LoginMechanism],
        Reflection.of[ScramSha256Mechanism],
        Reflection.of[SqliteMailStore]
      )
      .mock[AppFiles](files)
      .mock[Tasks](tasks)
      .mock[AppThread](app)
      .mock[Log](log)
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](MemoryNotifier())
      .mock[Charsets](JdkTestCharsets)
      .mock[TransportConnector](server.connector)
      .run { container =>
        val store = container.select[StateStore].get
        store.initialize()
        val ws = container.select[ViewModels].get.workspace()
        ws.start()
        app.runAll()

        // The tree, and the folder of the last session found again by its role.
        val rows = ws.folders.rows.snapshot
        assert(rows.head == FolderRow.Account("a1", "Privat", AccountStatus.Connected, expanded = true))
        assert(rows.collect { case f: FolderRow.Folder => f.name } == Seq("INBOX", "Gesendet", "Archiv"))
        assert(ws.navigation.folder.get.contains(FolderKey("a1", "Gesendet")))
        assert(ws.messages.rows.isEmpty && !ws.messages.loading.get)

        // The inbox, newest first; the choice goes into the session of config.json.
        ws.folders.select(ws.folders.withRole("a1", FolderRole.Inbox).get)
        app.runAll()
        assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Neuigkeiten", "Re: Frage", "Bericht"))
        assert(ws.messages.rows.snapshot.map(_.attachment) == Seq(false, false, true))
        assert(store.state.session.get.navigation.get.folder.get == FolderRef("a1", "inbox", "INBOX"))

        // An HTML message with an embedded image and an attachment.
        ws.messages.open(ws.messages.rows(2))
        app.runAll()
        val head = ws.reader.header.get.getOrElse(fail(s"no header: ${log.lines}"))
        assert(head.subject == "Bericht" && head.from.map(_.mailbox) == Seq("bob@example.org"))
        assert(head.attachments.map(_.name) == Seq("Bericht.pdf"))
        val page = ws.reader.content.document.get match
          case p: WebDocument.Page => p
          case other               => fail(s"no page: $other")
        val image = page.html.indexOf("jmail-msg://")
        assert(page.html.contains("<p>Hallo Ada, siehe <img src=\"" + page.origin + "cid/logo@example.org\"></p>"), page.html)
        assert(image > 0 && !ws.reader.remoteBlocked.get)
        // The host asks on a thread of its own and waits; the test thread meanwhile is the app thread.
        val asked = java.util.concurrent.CompletableFuture.supplyAsync(() =>
          ws.reader.content.resources.resolve(page.origin + "cid/logo@example.org", Cancel.none))
        while !asked.isDone do app.runAll()
        val png = asked.get.get
        assert(png.mimeType == "image/png" && png.bytes.take(4).sameElements(Array(0x89, 'P', 'N', 'G').map(_.toByte)))
        assert(ws.reader.content.resources.resolve("https://tracker.example/p.gif", Cancel.none).isEmpty)

        // Plain text, flowed, in ISO-8859-1, with a quote.
        ws.messages.open(ws.messages.rows(1))
        app.runAll()
        val text = ws.reader.content.document.get.asInstanceOf[WebDocument.Page].html
        assert(text.contains("<blockquote>Wie geht&#39;s?\n</blockquote>Gut, danke. Grüße\n"), text)

        // External content under the default setting: blocked, the bar offers it; trusting the sender shows it, now and
        // whenever their mail is opened.
        assert(store.state.settings.get.reading.get.remoteContent.get == "blocked")
        ws.messages.open(ws.messages.rows(0))
        app.runAll()
        assert(ws.reader.remoteBlocked.get)
        assert(ws.reader.content.remoteContent.get == RemoteContentPolicy.Blocked)
        ws.reader.trustSender()
        assert(store.state.trustedSenders.snapshot == Vector("news@example.org"))
        assert(ws.reader.content.remoteContent.get == RemoteContentPolicy.ImagesAllowed && !ws.reader.remoteBlocked.get)
        ws.messages.open(ws.messages.rows(1))
        app.runAll()
        assert(ws.reader.content.remoteContent.get == RemoteContentPolicy.Blocked)
        ws.messages.open(ws.messages.rows(0))
        app.runAll()
        assert(ws.reader.content.remoteContent.get == RemoteContentPolicy.ImagesAllowed && !ws.reader.remoteBlocked.get)
        // Trust taken back while the message is open: blocked again, at once; given again in the list, shown.
        ws.trustedSenders.remove(Seq("news@example.org"))
        assert(ws.reader.content.remoteContent.get == RemoteContentPolicy.Blocked && ws.reader.remoteBlocked.get)
        ws.trustedSenders.add("News@Example.org")
        assert(ws.reader.content.remoteContent.get == RemoteContentPolicy.ImagesAllowed && !ws.reader.remoteBlocked.get)
        ws.reader.content.events.linkActivated("https://example.org/x")
        assert(ws.reader.linkRequest.get.contains("https://example.org/x"))

        // Another folder empties the reading pane.
        ws.folders.select(FolderKey("a1", "Gesendet"))
        app.runAll()
        assert(ws.navigation.message.get.isEmpty && ws.reader.header.get.isEmpty)
        assert(ws.reader.content.document.get == WebDocument.Blank)

        ws.close()
        container.select[com.anjunar.jmail.core.Accounts].get.close()
        container.select[MailStore].get.close()
        store.close()
      }

  test("without a network: the folders, the list and mail read before come from the store"):
    val server = MemoryImapServer()
    server.create("INBOX")
    server.create("Gesendet", Some("\\Sent"))
    Seq(report, reply).foreach(server.deliver("INBOX", _))
    var offline = false
    val connector = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        if offline then com.anjunar.jmail.domain.MailException.raise(com.anjunar.jmail.domain.MailError.Unreachable("no network"))
        else server.connector.connect(endpoint, security, timeouts, cancel)

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-offline").toString)
    val log     = MemoryLog()
    val app     = ManualAppThread()
    val tasks   = OffAppTasks(app)
    val secrets = MemorySecretStore()
    secrets.secrets("jmail/a1") = "secret"

    CdiTestKit
      .of(
        Reflection.of[JsonStateCodec],
        Reflection.of[DefaultStateStore],
        Reflection.of[DefaultAccounts],
        Reflection.of[DefaultViewModels],
        Reflection.of[ImapBackendFactory],
        Reflection.of[PlainMechanism],
        Reflection.of[LoginMechanism],
        Reflection.of[ScramSha256Mechanism],
        Reflection.of[SqliteMailStore]
      )
      .mock[AppFiles](files)
      .mock[Tasks](tasks)
      .mock[AppThread](app)
      .mock[Log](log)
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](MemoryNotifier())
      .mock[Charsets](JdkTestCharsets)
      .mock[TransportConnector](connector)
      .run { container =>
        val store    = container.select[StateStore].get
        val accounts = container.select[com.anjunar.jmail.core.Accounts].get
        store.initialize()

        def page(ws: WorkspaceModel): WebDocument.Page = ws.reader.content.document.get match
          case p: WebDocument.Page => p
          case other               => fail(s"no page: $other; ${log.lines}")

        // Online: the inbox is synced and the report read, with its embedded image.
        val online = container.select[ViewModels].get.workspace()
        online.start()
        app.runAll()
        online.folders.select(online.folders.withRole("a1", FolderRole.Inbox).get)
        app.runAll()
        online.messages.open(online.messages.rows.snapshot.find(_.subject == "Bericht").get)
        app.runAll()
        val first = page(online)
        val asked = java.util.concurrent.CompletableFuture.supplyAsync(() =>
          online.reader.content.resources.resolve(first.origin + "cid/logo@example.org", Cancel.none))
        while !asked.isDone do app.runAll()
        assert(asked.get.isDefined)
        val kept = files.files.keys.count(_._1 == AppDirectory.Blobs)
        assert(kept == 2, s"the HTML text and the image are kept: ${files.files.keys}")
        online.close()
        accounts.close()

        // Offline: a new start finds its folders, its list and the report in the store.
        offline = true
        val ws = container.select[ViewModels].get.workspace()
        ws.start()
        app.runAll()
        val rows = ws.folders.rows.snapshot
        assert(rows.head match
          case FolderRow.Account("a1", _, AccountStatus.Offline(_, _), _) => true
          case _                                                          => false,
          rows.head.toString)
        assert(rows.collect { case f: FolderRow.Folder => f.name } == Seq("INBOX", "Gesendet"))
        assert(ws.navigation.folder.get.contains(FolderKey("a1", "INBOX")), "the folder of the last session")
        assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Re: Frage", "Bericht"))
        assert(ws.messages.error.get.isEmpty, "the account's row says it is offline; the list is no error")
        ws.messages.open(ws.messages.rows.snapshot.find(_.subject == "Bericht").get)
        app.runAll()
        val again = page(ws)
        assert(again.html.contains("Hallo Ada, siehe <img"), again.html)
        assert(ws.reader.error.get.isEmpty)
        val image = java.util.concurrent.CompletableFuture.supplyAsync(() =>
          ws.reader.content.resources.resolve(again.origin + "cid/logo@example.org", Cancel.none))
        while !image.isDone do app.runAll()
        assert(image.get.exists(_.mimeType == "image/png"))
        // A message never opened has no text without a network.
        ws.messages.open(ws.messages.rows.snapshot.find(_.subject == "Re: Frage").get)
        app.runAll()
        assert(ws.reader.error.get.nonEmpty && ws.reader.content.document.get == WebDocument.Blank)
        // It comes by itself once the account is connected again; nobody has to open another message first.
        offline = false
        tasks.advance(5000)
        app.runAll()
        assert(ws.reader.error.get.isEmpty, log.lines)
        assert(page(ws).html.contains("Gut, danke."))

        ws.close()
        accounts.close()
        container.select[MailStore].get.close()
        store.close()
      }

  test("commands at once in the list, on the server after; without a network queued until the next contact"):
    val server = MemoryImapServer()
    server.create("INBOX")
    server.create("Archiv", Some("\\Archive"))
    server.create("Papierkorb", Some("\\Trash"))
    Seq(report, reply, newsletter).foreach(server.deliver("INBOX", _))
    var offline = false
    val connector = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        if offline then com.anjunar.jmail.domain.MailException.raise(com.anjunar.jmail.domain.MailError.Unreachable("no network"))
        else server.connector.connect(endpoint, security, timeouts, cancel)

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-commands").toString)
    val log     = MemoryLog()
    val app     = ManualAppThread()
    val tasks   = OffAppTasks(app)
    val secrets = MemorySecretStore()
    secrets.secrets("jmail/a1") = "secret"

    CdiTestKit
      .of(
        Reflection.of[JsonStateCodec],
        Reflection.of[DefaultStateStore],
        Reflection.of[DefaultAccounts],
        Reflection.of[DefaultViewModels],
        Reflection.of[ImapBackendFactory],
        Reflection.of[PlainMechanism],
        Reflection.of[LoginMechanism],
        Reflection.of[ScramSha256Mechanism],
        Reflection.of[SqliteMailStore]
      )
      .mock[AppFiles](files)
      .mock[Tasks](tasks)
      .mock[AppThread](app)
      .mock[Log](log)
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](MemoryNotifier())
      .mock[Charsets](JdkTestCharsets)
      .mock[TransportConnector](connector)
      .run { container =>
        val store    = container.select[StateStore].get
        val accounts = container.select[com.anjunar.jmail.core.Accounts].get
        store.initialize()
        val ws = container.select[ViewModels].get.workspace()
        ws.start()
        app.runAll()
        ws.folders.select(ws.folders.withRole("a1", FolderRole.Inbox).get)
        app.runAll()
        def row(subject: String) = ws.messages.rows.snapshot.find(_.subject == subject).getOrElse(fail(s"no $subject: ${ws.messages.rows.snapshot}"))
        def inbox(subject: String) =
          server.mailbox("INBOX").messages.find(m => new String(m.bytes, StandardCharsets.ISO_8859_1).contains(s"Subject: $subject")).get

        // Open for two seconds: read, in the list and on the server.
        ws.messages.open(row("Bericht"))
        app.runAll()
        assert(!row("Bericht").seen)
        tasks.advance(2000)
        app.runAll()
        assert(row("Bericht").seen, log.lines)
        assert(inbox("Bericht").flags.contains("\\Seen"))

        // Flagged, archived: the list at once, the server after.
        ws.messages.markFlagged(Seq(row("Re: Frage").id), flagged = true)
        app.runAll()
        assert(row("Re: Frage").flagged && inbox("Re: Frage").flags.contains("\\Flagged"))
        ws.messages.archive(Seq(row("Re: Frage").id))
        app.runAll()
        assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Neuigkeiten", "Bericht"))
        assert(server.mailbox("Archiv").messages.size == 1 && server.mailbox("INBOX").messages.size == 2)

        // Without a network: deleted and read at once, queued; read then unread sends nothing.
        offline = true
        accounts.close()
        app.runAll()
        val again = container.select[ViewModels].get.workspace()
        again.start()
        app.runAll()
        def rows = again.messages.rows.snapshot
        assert(rows.map(_.subject) == Seq("Neuigkeiten", "Bericht"), rows)
        val news = rows.head.id
        again.messages.markRead(Seq(news), read = true)
        app.runAll()
        again.messages.markRead(Seq(news), read = false)
        app.runAll()
        again.messages.delete(Seq(rows.find(_.subject == "Bericht").get.id))
        app.runAll()
        assert(rows.map(_.subject) == Seq("Neuigkeiten") && !rows.head.seen)
        assert(server.mailbox("INBOX").messages.size == 2, "nothing reached the server")

        // Back in contact: the delete goes, into the trash; the unread stays as it was.
        offline = false
        accounts.session("a1").get.refreshFolders()
        app.runAll()
        assert(server.mailbox("INBOX").messages.size == 1 && server.mailbox("Papierkorb").messages.size == 1)
        assert(!inbox("Neuigkeiten").flags.contains("\\Seen"))
        val stores = server.commands.count(_.startsWith("UID STORE"))
        assert(stores == 2, s"seen and flagged only: ${server.commands}")

        // New mail: IDLE on the inbox brings it into the list without a request (10.7).
        server.deliver("INBOX", mail("From: Bob <bob@example.org>", "To: Ada <ada@example.org>", "Subject: Frisch",
          "Message-ID: <r9@example.org>", "Date: Wed, 9 Dec 2026 10:00:00 +0100", "", "Hallo", ""))
        val deadline = System.nanoTime() + 10_000_000_000L
        while !rows.exists(_.subject == "Frisch") && System.nanoTime() < deadline do
          app.runAll()
          Thread.sleep(5)
        assert(rows.map(_.subject) == Seq("Frisch", "Neuigkeiten"), s"$rows ${server.commands}")

        again.close()
        ws.close()
        accounts.close()
        container.select[MailStore].get.close()
        store.close()
      }

  test("two accounts: the unified inbox lists both inboxes with their accounts, commands reach the right server"):
    val privat = MemoryImapServer()
    privat.create("INBOX")
    privat.create("Archiv", Some("\\Archive"))
    Seq(report, newsletter).foreach(privat.deliver("INBOX", _))
    val work = MemoryImapServer()
    work.create("INBOX")
    work.create("Gesendet", Some("\\Sent"))
    work.deliver("INBOX", reply)
    // Ada's answer, in the same thread on the server (THREADID).
    work.deliver("Gesendet", mail("From: Ada <ada@example.org>", "To: Carla <carla@example.org>", "Subject: Re: Frage",
      "Message-ID: <a1@example.org>", "In-Reply-To: <r2@example.org>", "References: <r2@example.org>",
      "Date: Tue, 8 Dec 2026 11:00:00 +0100", "", "Gern.", ""), thread = "T1")
    val connector = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        (if endpoint.host == "imap.work.example" then work else privat).connector.connect(endpoint, security, timeouts, cancel)
    val two =
      """{
        |  "version": 1,
        |  "accounts": [ { "id": "a1", "name": "Privat", "protocol": "imap",
        |    "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
        |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a1" } },
        |    { "id": "a2", "name": "Arbeit", "protocol": "imap",
        |    "incoming": { "host": "imap.work.example", "port": 993, "security": "implicit" },
        |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a2" } } ],
        |  "session": { "navigation": { "folder": { "account": "*", "role": "inbox", "path": "" } } }
        |}""".stripMargin

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = two.getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-unified").toString)
    val log     = MemoryLog()
    val app     = ManualAppThread()
    val tasks   = OffAppTasks(app)
    val secrets = MemorySecretStore()
    secrets.secrets("jmail/a1") = "secret"
    secrets.secrets("jmail/a2") = "secret"

    CdiTestKit
      .of(
        Reflection.of[JsonStateCodec],
        Reflection.of[DefaultStateStore],
        Reflection.of[DefaultAccounts],
        Reflection.of[DefaultViewModels],
        Reflection.of[ImapBackendFactory],
        Reflection.of[PlainMechanism],
        Reflection.of[LoginMechanism],
        Reflection.of[ScramSha256Mechanism],
        Reflection.of[SqliteMailStore]
      )
      .mock[AppFiles](files)
      .mock[Tasks](tasks)
      .mock[AppThread](app)
      .mock[Log](log)
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](MemoryNotifier())
      .mock[Charsets](JdkTestCharsets)
      .mock[TransportConnector](connector)
      .run { container =>
        val store    = container.select[StateStore].get
        val accounts = container.select[com.anjunar.jmail.core.Accounts].get
        store.initialize()
        val ws = container.select[ViewModels].get.workspace()
        ws.start()
        app.runAll()

        // The tree starts with the unified inbox; the session remembered it.
        assert(ws.folders.rows.snapshot.head == FolderRow.All(FolderKey.AllInboxes, FolderRole.Inbox))
        assert(ws.navigation.folder.get.contains(FolderKey.AllInboxes))
        assert(ws.messages.unified.get)
        def rows = ws.messages.rows.snapshot
        assert(rows.map(r => r.subject -> r.account) == Seq("Neuigkeiten" -> "a1", "Re: Frage" -> "a2", "Bericht" -> "a1"),
          s"$rows ${log.lines}")

        // A row of the second account opens from its own server.
        ws.messages.open(rows.find(_.subject == "Re: Frage").get)
        app.runAll()
        assert(ws.reader.header.get.exists(_.subject == "Re: Frage"), log.lines)
        assert(ws.reader.error.get.isEmpty)

        // Commands over both accounts reach each account's server.
        ws.messages.markFlagged(rows.map(_.id), flagged = true)
        app.runAll()
        assert(rows.forall(_.flagged))
        assert(privat.mailbox("INBOX").messages.forall(_.flags.contains("\\Flagged")))
        assert(work.mailbox("INBOX").messages.forall(_.flags.contains("\\Flagged")))
        // The second account has no archive: its row stays.
        ws.messages.archive(rows.map(_.id))
        app.runAll()
        assert(rows.map(_.subject) == Seq("Re: Frage"))
        assert(privat.mailbox("Archiv").messages.size == 2 && work.mailbox("INBOX").messages.size == 1)

        // One account's inbox alone: no marks; the choice is remembered by role and account.
        ws.folders.select(ws.folders.withRole("a2", FolderRole.Inbox).get)
        app.runAll()
        assert(!ws.messages.unified.get && rows.map(_.subject) == Seq("Re: Frage"))
        ws.folders.select(FolderKey.AllInboxes)
        app.runAll()
        assert(store.state.session.get.navigation.get.folder.get == FolderRef("*", "inbox", ""))

        // Search (7.9, 10.8): the subject is found locally; a word of the text only the server knows comes "from the server".
        ws.messages.search("frag")
        app.runAll()
        assert(rows.map(_.subject) == Seq("Re: Frage") && ws.messages.serverFrom.get == -1)
        ws.messages.search("danke")
        app.runAll()
        assert(rows.map(r => r.subject -> r.account) == Seq("Re: Frage" -> "a2") && ws.messages.serverFrom.get == 0, rows)
        assert(!ws.messages.searchingServer.get)
        assert(work.commands.exists(_.startsWith("UID SEARCH")))
        ws.messages.search("nichts dergleichen")
        app.runAll()
        assert(rows.isEmpty)
        ws.messages.search("")
        app.runAll()
        assert(rows.map(_.subject) == Seq("Re: Frage") && ws.messages.query.get.isEmpty)

        // Conversations (10.8): once the sent folder is known, the question and the answer are one conversation; the
        // list counts it, the reading pane lists it and opens the answer from its own folder.
        ws.folders.select(ws.folders.withRole("a2", FolderRole.Sent).get)
        app.runAll()
        ws.folders.select(FolderKey.AllInboxes)
        app.runAll()
        assert(rows.map(r => r.subject -> r.thread) == Seq("Re: Frage" -> 2), rows)
        ws.messages.open(rows.head)
        app.runAll()
        val talk = ws.reader.conversation.snapshot
        assert(talk.map(r => (r.from.head.mailbox, r.role, r.current)) ==
          Seq(("carla@example.org", FolderRole.Inbox, true), ("ada@example.org", FolderRole.Sent, false)), talk)
        ws.reader.openInConversation(talk(1))
        app.runAll()
        assert(ws.reader.header.get.exists(_.from.map(_.mailbox) == Seq("ada@example.org")), log.lines)
        assert(ws.navigation.message.get.exists(_.folder == FolderKey("a2", "Gesendet")), "the list does not close it")
        assert(ws.reader.conversation.snapshot.map(_.current) == Seq(false, true))

        // The menu on a message reaches one outside the list too: the answer in "Gesendet", from the conversation.
        val commands = ws.commands
        val answer   = commands.state(ws.reader.conversation(1))
        assert(answer == MessageState(MessageKey(FolderKey("a2", "Gesendet"), answer.key.id), answer.seen, flagged = false, draft = false))
        assert(commands.openMessage.contains(answer))
        assert(commands.targets(answer.key).map(_.key) == Seq(FolderKey("a2", "INBOX")) && !commands.canArchive(answer.key))
        commands.markFlagged(answer.key, flagged = true)
        commands.markRead(answer.key, read = !answer.seen)
        app.runAll()
        assert(work.mailbox("Gesendet").messages.forall(_.flags.contains("\\Flagged")))
        assert(ws.reader.conversation(1).flagged && ws.reader.conversation(1).seen == !answer.seen, "the conversation shows it at once")

        // Answering a message that is not open: it opens, and the composer waits for its text.
        var ready = Vector.empty[String]
        val question = ws.reader.conversation(0).key
        ws.reader.whenLoaded(question)(() => ready :+= ws.reader.composeSource.fold("nothing")(_.key.id))
        assert(ready.isEmpty)
        app.runAll()
        assert(ready == Vector(question.id) && ws.navigation.message.get.contains(question))
        ws.reader.whenLoaded(question)(() => ready :+= "at once")
        assert(ready.last == "at once")
        // Another message opened meanwhile: nobody waits any more.
        ws.reader.whenLoaded(answer.key)(() => ready :+= "too late")
        ws.reader.openInConversation(ws.reader.conversation(0).copy(current = false))
        app.runAll()
        assert(ready.last == "at once" && ws.navigation.message.get.contains(question))

        // Deleted while open and outside the list: the pane closes; without a trash it is gone for good.
        ws.reader.openInConversation(ws.reader.conversation(1))
        app.runAll()
        commands.delete(answer.key)
        assert(ws.navigation.message.get.isEmpty)
        app.runAll()
        assert(work.mailbox("Gesendet").messages.isEmpty)
        // Moved from the list's own folder.
        commands.move(question, FolderKey("a2", "Gesendet"))
        app.runAll()
        assert(rows.isEmpty && work.mailbox("Gesendet").messages.size == 1 && work.mailbox("INBOX").messages.isEmpty)

        ws.close()
        accounts.close()
        container.select[MailStore].get.close()
        store.close()
      }

  test("the first start: no account, the form adds one, its password goes to the secret store, its inbox opens"):
    val server = MemoryImapServer(password = "geheim123")
    server.create("INBOX")
    server.deliver("INBOX", reply)
    val files   = MemoryAppFiles()
    val app     = ManualAppThread()
    val tasks   = OffAppTasks(app)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-presentation").toString)
    val secrets = MemorySecretStore()
    CdiTestKit
      .of(
        Reflection.of[JsonStateCodec],
        Reflection.of[DefaultStateStore],
        Reflection.of[DefaultAccounts],
        Reflection.of[DefaultViewModels],
        Reflection.of[ImapBackendFactory],
        Reflection.of[PlainMechanism],
        Reflection.of[LoginMechanism],
        Reflection.of[ScramSha256Mechanism],
        Reflection.of[SqliteMailStore]
      )
      .mock[AppFiles](files)
      .mock[Tasks](tasks)
      .mock[AppThread](app)
      .mock[Log](MemoryLog())
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](MemoryNotifier())
      .mock[Charsets](JdkTestCharsets)
      .mock[TransportConnector](server.connector)
      .run { container =>
        val store = container.select[StateStore].get
        store.initialize()
        val ws = container.select[ViewModels].get.workspace()
        ws.start()
        app.runAll()
        assert(ws.folders.rows.isEmpty && ws.navigation.folder.get.isEmpty)
        val password = "geheim123".toCharArray
        val id = ws.addAccount(AccountForm("", "ada@example.org", " imap.example.org ", 993,
          com.anjunar.jmail.state.Security.Implicit, "ada", password))
        app.runAll()
        assert(id == "a1")
        assert(password.forall(_ == '\u0000'), "the form's password is overwritten")
        assert(secrets.secrets.get("jmail/a1").contains("geheim123"))
        val account = store.state.accounts(0)
        assert(account.name.get == "ada@example.org" && account.incoming.get.host == "imap.example.org")
        assert(ws.navigation.folder.get.contains(FolderKey("a1", "INBOX")))
        assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Re: Frage"))
        tasks.advance(StateStore.DebounceMillis)
        app.runAll()
        val saved = files.text(AppDirectory.Config, StateStore.FileName).getOrElse("")
        assert(saved.contains("imap.example.org") && !saved.contains("geheim123"), "no secret in config.json")
        ws.close()
        container.select[com.anjunar.jmail.core.Accounts].get.close()
        container.select[MailStore].get.close()
        store.close()
      }

  test("a defective config.json becomes a note; dismissing it removes it"):
    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = "{ broken".getBytes(StandardCharsets.UTF_8)
    val store = DefaultStateStore(JsonStateCodec(), files, InlineTasks(), ManualAppThread(), MemoryLog())
    store.initialize()
    val accounts = new com.anjunar.jmail.core.Accounts:
      def onArrival(listener: com.anjunar.jmail.core.Arrival => Unit) = com.anjunar.scalaee.property.Subscription.onClose(())
      private val none = com.anjunar.scalaee.property.ListProperty[com.anjunar.jmail.core.AccountSession]()
      def sessions = none
      def session(id: String) = None
      val notices = com.anjunar.scalaee.property.ListProperty[com.anjunar.jmail.domain.Message]()
      def refresh(): Unit = ()
      def setPassword(id: String, password: Array[Char]): Unit = ()
      def remove(id: String): Unit = ()
      def close(): Unit = ()
    val app  = ManualAppThread()
    val mail = SqliteMailStore(files, OffAppTasks(app), app, MemoryLog())
    val ws   = WorkspaceModel(accounts, store, com.anjunar.jmail.mime.MimeCharsets.builtin, mail, OffAppTasks(app), app, MemoryLog(), TestCrypto(), ManualClock(1796720400000L), MemoryNotifier())
    ws.start()
    assert(ws.notices.snapshot.map(_.key) == Vector("state.corrupt"))
    ws.dismiss(ws.notices(0))
    assert(ws.notices.isEmpty)
    assert(ws.navigation.folder.get.isEmpty, "no account, no folder")
    ws.close()
