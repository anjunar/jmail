package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.DefaultAccounts
import com.anjunar.jmail.domain.{Cancel, FolderRole, MailError, MailException}
import com.anjunar.jmail.imap.ImapBackendFactory
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{DefaultStateStore, JsonStateCodec, StateStore}
import com.anjunar.jmail.store.{MailStore, SqliteMailStore}
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

/** Fetching mail by hand, against two servers without IDLE, so that nothing arrives by itself. */
final class FetchSpec extends AnyFunSuite:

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

  test("fetching by hand brings new mail of every account, whatever folder is open, and says which account failed"):
    val quiet  = MemoryImapServer.Full - "IDLE"
    val privat = MemoryImapServer(quiet)
    privat.create("INBOX")
    privat.create("Gesendet", Some("\\Sent"))
    // More than the first steps bring: the history of the inbox is still open when the user fetches.
    (1 to 2500).foreach(i => privat.deliver("INBOX", mail(s"alt-$i", day = 8)))
    val work = MemoryImapServer(quiet)
    work.create("INBOX")
    var workOffline = false
    val connector = new TransportConnector:
      def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
        if endpoint.host != "imap.work.example" then privat.connector.connect(endpoint, security, timeouts, cancel)
        else if workOffline then MailException.raise(MailError.Unreachable("no network"))
        else work.connector.connect(endpoint, security, timeouts, cancel)

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-fetch").toString)
    val app     = ManualAppThread()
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
      .mock[Tasks](OffAppTasks(app))
      .mock[AppThread](app)
      .mock[Log](MemoryLog())
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Clock](ManualClock(1796720400000L))
      .mock[Notifier](MemoryNotifier())
      .mock[Charsets](TestCharsets)
      .mock[TransportConnector](connector)
      .run { container =>
        val store    = container.select[StateStore].get
        val accounts = container.select[com.anjunar.jmail.core.Accounts].get
        store.initialize()
        val ws = container.select[ViewModels].get.workspace()
        ws.start()
        app.runAll()
        def subjects = ws.messages.rows.snapshot.map(_.subject)
        def open(account: String, role: FolderRole): Unit =
          ws.folders.select(ws.folders.withRole(account, role).get)
          app.runAll()

        open("a1", FolderRole.Inbox)
        assert(ws.messages.more.get, "older messages are still on the server")
        open("a1", FolderRole.Sent)

        privat.deliver("INBOX", mail("neu-privat"))
        work.deliver("INBOX", mail("neu-arbeit"))
        ws.fetching.fetch()
        assert(ws.fetching.running.get)
        ws.fetching.fetch() // part of the one that runs
        app.runAll()
        assert(!ws.fetching.running.get)
        assert(ws.fetching.last.get.exists(r => r.failed.isEmpty && r.at.epochMillis == 1796720400000L))

        // Both are in the store: without a network the lists show them.
        workOffline = true
        ws.folders.select(FolderKey.AllInboxes)
        app.runAll()
        assert(subjects.contains("neu-privat") && subjects.contains("neu-arbeit"), subjects.take(5))

        // In the open list too, while its history is unfinished.
        open("a1", FolderRole.Inbox)
        privat.deliver("INBOX", mail("neu-offen"))
        ws.messages.refresh()
        app.runAll()
        assert(subjects.contains("neu-offen"), subjects.take(5))

        // One account without a network: the other still fetches, and the result names the one that failed.
        accounts.session("a2").get.close()
        accounts.sessions.clear()
        accounts.refresh()
        app.runAll()
        privat.deliver("INBOX", mail("neu-allein"))
        ws.fetching.fetch()
        app.runAll()
        assert(!ws.fetching.running.get)
        assert(ws.fetching.last.get.map(_.failed).contains(Seq("a2")))
        assert(subjects.contains("neu-allein"), subjects.take(5))

        ws.close()
        accounts.close()
        container.select[MailStore].get.close()
        store.close()
      }
