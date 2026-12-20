package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.DefaultAccounts
import com.anjunar.jmail.domain.{FolderRole, MailError}
import com.anjunar.jmail.imap.ImapBackendFactory
import com.anjunar.jmail.mime.{MimeCharsets, SenderDoubt}
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{DefaultStateStore, JsonStateCodec, StateStore}
import com.anjunar.jmail.store.{MailStore, SqliteMailStore}
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

/** The open message looked behind: a forged sender, and the source as it came. */
final class InspectSpec extends AnyFunSuite:

  private def mail(subject: String, from: String, top: String*): Array[Byte] =
    (top ++ Seq(s"From: $from", "To: Ada <ada@example.org>", s"Subject: $subject", s"Message-ID: <$subject@example.org>",
      "Date: 9 Dec 2026 09:00:00 +0100", "", "Grüße", "")).mkString("\r\n").getBytes(StandardCharsets.UTF_8)

  private object TestCharsets extends Charsets:
    def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
      Some(String(bytes, offset, length, StandardCharsets.ISO_8859_1))
    def encode(text: String, charset: String): Option[Array[Byte]] = Some(text.getBytes(StandardCharsets.ISO_8859_1))

  private val config =
    """{
      |  "version": 1,
      |  "accounts": [ { "id": "a1", "name": "Privat", "protocol": "imap",
      |    "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a1" },
      |    "identities": [ { "name": "Ada", "address": "ada@example.org", "signature": "" } ] } ]
      |}""".stripMargin

  test("the sender of the open message is checked by its head, and its source comes byte for byte"):
    val fails  = "Authentication-Results: mx.example.org; spf=fail smtp.mailfrom=example.org; dkim=none"
    val forged = mail("Erpressung", "Ada <ada@example.org>", "Received: from x by mx.example.org", fails)
    val server = MemoryImapServer(MemoryImapServer.Full - "IDLE")
    server.create("INBOX")
    server.create("Gesendet", Some("\\Sent"))
    server.deliver("INBOX", mail("Gruss", "Bob <bob@example.net>", "Authentication-Results: mx.example.org; dmarc=pass header.from=example.net"))
    server.deliver("INBOX", forged)
    server.deliver("INBOX", mail("Konto", "\"service@paypal.com\" <x@evil.example>"))
    server.deliver("Gesendet", mail("Eigene", "Ada <ada@example.org>", fails))
    val connector = server.connector

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-inspect").toString)
    val app     = ManualAppThread()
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
        def workspace(): WorkspaceModel =
          val ws = container.select[ViewModels].get.workspace()
          ws.start()
          app.runAll()
          ws
        val ws = workspace()
        def folder(role: FolderRole): Unit =
          ws.folders.select(ws.folders.withRole("a1", role).get)
          app.runAll()
        def open(subject: String): Unit =
          ws.messages.open(ws.messages.rows.snapshot.find(_.subject == subject).get)
          app.runAll()

        var got = Option.empty[Either[MailError, MessageSource]]
        ws.inspect.source(r => got = Some(r))
        assert(got.exists(_.isLeft), "no message is open")

        folder(FolderRole.Inbox)
        open("Erpressung")
        assert(ws.inspect.doubts.get == Vector(SenderDoubt.OwnAddress("ada@example.org", failed = true)))
        ws.inspect.source(r => got = Some(r))
        app.runAll()
        val source = got.get.toOption.get
        assert(source.bytes.sameElements(forged) && !source.cut)
        assert(source.text == String(forged, StandardCharsets.UTF_8).replace("\r\n", "\n"))
        assert(source.headers.startsWith("Received: from x") && source.headers.endsWith("+0100\n") && !source.headers.contains("Grüße"))

        open("Gruss")
        assert(ws.inspect.doubts.get.isEmpty)
        open("Konto")
        assert(ws.inspect.doubts.get == Vector(SenderDoubt.NameShowsOther("service@paypal.com", "x@evil.example", known = true)))
        folder(FolderRole.Sent)
        assert(ws.inspect.doubts.get.isEmpty, "no message is open")
        open("Eigene")
        assert(ws.inspect.doubts.get.isEmpty, "the user's own mail came over no checking server")

        ws.close()
        accounts.close()
        container.select[MailStore].get.close()
        store.close()
      }

  test("a large source: the text stops at a whole character, the bytes are all there"):
    val bytes = ("Subject: x\r\n\r\n" + "ü" * MessageSource.MaxShown).getBytes(StandardCharsets.UTF_8)
    val s     = MessageSource.of("x", bytes, MimeCharsets.builtin)
    assert(s.cut && s.bytes.length == bytes.length && s.text.endsWith("ü") && !s.text.contains("\ufffd"))
    val bare = MessageSource.of("x", "Subject: x".getBytes(StandardCharsets.UTF_8), MimeCharsets.builtin)
    assert(bare.headers == "Subject: x" && !bare.cut)
