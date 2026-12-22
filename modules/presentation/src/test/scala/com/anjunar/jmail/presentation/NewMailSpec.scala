package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.DefaultAccounts
import com.anjunar.jmail.domain.{Cancel, FolderRole}
import com.anjunar.jmail.imap.ImapBackendFactory
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{DefaultStateStore, JsonStateCodec, StateStore}
import com.anjunar.jmail.store.{MailStore, SqliteMailStore}
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

/** New mail on the desktop (10.7), against two servers without IDLE, so that nothing arrives by itself. */
final class NewMailSpec extends AnyFunSuite:

  private def mail(subject: String, day: Int = 9): Array[Byte] =
    Seq("From: Bob <bob@example.org>", "To: Ada <ada@example.org>", s"Subject: $subject", s"Message-ID: <$subject@example.org>",
      s"Date: $day Dec 2026 09:00:00 +0100", "", "Hallo", "").mkString("\r\n").getBytes(StandardCharsets.ISO_8859_1)

  private object TestCharsets extends Charsets:
    def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
      Some(String(bytes, offset, length, StandardCharsets.ISO_8859_1))
    def encode(text: String, charset: String): Option[Array[Byte]] = Some(text.getBytes(StandardCharsets.ISO_8859_1))

  private val config =
    """{
      |  "version": 1,
      |  "accounts": [ { "id": "a1", "name": "Privat", "protocol": "imap",
      |    "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a1" } },
      |    { "id": "a2", "name": "Arbeit", "protocol": "imap",
      |    "incoming": { "host": "imap.work.example", "port": 993, "security": "implicit" },
      |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a2" } } ]
      |}""".stripMargin

  test("new mail is told once, together, and a click opens it; old, read and other mail is not told"):
    val quiet  = MemoryImapServer.Full - "IDLE"
    val privat = MemoryImapServer(quiet)
    privat.create("INBOX")
    privat.create("Gesendet", Some("\\Sent"))
    (1 to 500).foreach(i => privat.deliver("INBOX", mail(s"alt-$i", day = 8)))
    val work = MemoryImapServer(quiet)
    work.create("INBOX")
    val connector = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        if endpoint.host != "imap.work.example" then privat.connector.connect(endpoint, security, timeouts, cancel)
        else work.connector.connect(endpoint, security, timeouts, cancel)

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-new-mail").toString)
    val app     = ManualAppThread()
    val secrets = MemorySecretStore()
    val tasks    = OffAppTasks(app)
    val notifier = MemoryNotifier()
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
      .mock[Log](MemoryLog())
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](notifier)
      .mock[Charsets](TestCharsets)
      .mock[TransportConnector](connector)
      .run { container =>
        val store    = container.select[StateStore].get
        val accounts = container.select[com.anjunar.jmail.core.Accounts].get
        store.initialize()
        val ws = container.select[ViewModels].get.workspace()
        var raised = 0
        ws.newMail.announce(news => Notification(news.size.toString, news.map(_.subject).sorted.mkString(",")))(() => raised += 1)
        ws.start()
        app.runAll()
        def later(): Unit =
          tasks.advance(NewMailModel.GatherMillis)
          app.runAll()
        def fetch(): Unit =
          ws.fetching.fetch()
          app.runAll()
          later()
        def folder = ws.navigation.folder.get

        // What lay in the mailbox before JMail knew it is no news, however many rounds it takes.
        fetch()
        ws.messages.loadMore()
        app.runAll()
        later()
        assert(notifier.told.isEmpty)

        // One message: told once, and a click opens it from another folder.
        ws.folders.select(ws.folders.withRole("a1", FolderRole.Sent).get)
        app.runAll()
        privat.deliver("INBOX", mail("eins"))
        ws.fetching.fetch()
        app.runAll()
        assert(notifier.told.isEmpty, "mail gathers for a moment")
        later()
        assert(notifier.shown.contains(Notification("1", "eins")))
        notifier.click()
        app.runAll()
        assert(raised == 1)
        assert(folder == ws.folders.withRole("a1", FolderRole.Inbox))
        assert(ws.reader.header.get.map(_.subject).contains("eins"))
        ws.newMail.seen()
        assert(notifier.shown.isEmpty)
        fetch()
        assert(notifier.told.size == 1, "told once")

        // Several accounts in one fetch make one notification; read mail and other folders make none.
        privat.deliver("INBOX", mail("zwei"))
        privat.deliver("INBOX", mail("gelesen"), Set("\\Seen"))
        privat.deliver("Gesendet", mail("gesendet"))
        work.deliver("INBOX", mail("drei"))
        fetch()
        assert(notifier.told.drop(1) == Seq(Notification("2", "drei,zwei")))
        notifier.click()
        app.runAll()
        assert(raised == 2)
        assert(folder.contains(FolderKey.AllInboxes))

        // In the unified inbox a click stays there.
        work.deliver("INBOX", mail("vier"))
        fetch()
        notifier.click()
        app.runAll()
        assert(folder.contains(FolderKey.AllInboxes))
        assert(ws.reader.header.get.map(_.subject).contains("vier"))

        // Switched off, nothing is told.
        ws.settings.notifications.get.enabled.set(false)
        work.deliver("INBOX", mail("still"))
        fetch()
        assert(notifier.told.size == 3)
        ws.settings.notifications.get.enabled.set(true)

        // The number on the icon: the unread mail of both inboxes, told or not. Of the 505 that came unread, "eins" was open
        // long enough to be read; what came read or was sent does not count.
        ws.folders.select(FolderKey.AllInboxes)
        app.runAll()
        def row(subject: String) = ws.messages.rows.snapshot.find(_.subject == subject).get
        assert(row("eins").seen && !row("vier").seen)
        assert(ws.unread.count.get == 504)
        ws.messages.markRead(Seq(row("vier").id), read = true)
        app.runAll()
        assert(ws.unread.count.get == 503)
        ws.messages.delete(Seq(row("drei").id))
        app.runAll()
        assert(ws.unread.count.get == 502)

        // Closed, what is shown goes, and a late click does nothing.
        work.deliver("INBOX", mail("spaet"))
        fetch()
        assert(notifier.shown.isDefined)
        ws.close()
        assert(notifier.shown.isEmpty)

        accounts.close()
        container.select[MailStore].get.close()
        store.close()
      }
