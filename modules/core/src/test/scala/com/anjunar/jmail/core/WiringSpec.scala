package com.anjunar.jmail.core

import java.nio.charset.{Charset, StandardCharsets}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.imap.ImapBackendFactory
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{DefaultStateStore, JsonStateCodec, StateStore}
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

/** The deployment of phase 1 under CDI: state, accounts, the IMAP factory and the SASL mechanisms as beans, the ports
  * as mocks, the IMAP server in memory. From `config.json` to the newest messages of the inbox.
  */
final class WiringSpec extends AnyFunSuite:

  private val config =
    """{
      |  "version": 1,
      |  "accounts": [
      |    {
      |      "id": "a1", "name": "Privat", "protocol": "imap",
      |      "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      |      "auth": { "kind": "password", "user": "ada" }
      |    },
      |    {
      |      "id": "a2", "name": "Alt", "protocol": "pop3",
      |      "incoming": { "host": "pop.example.org", "port": 995, "security": "implicit" },
      |      "auth": { "kind": "password", "user": "ada" }
      |    }
      |  ]
      |}""".stripMargin

  private def message(i: Int): Array[Byte] =
    Seq(
      s"Message-ID: <m$i@example.org>",
      "From: Bob <bob@example.org>",
      "To: Ada <ada@example.org>",
      s"Subject: Nachricht $i",
      "Date: Tue, 8 Dec 2026 10:00:00 +0100",
      "Content-Type: text/plain; charset=utf-8",
      "",
      s"Hallo $i",
      "").mkString("\r\n").getBytes(StandardCharsets.UTF_8)

  /** The JDK's sets, as the desktop has them. */
  private object JdkTestCharsets extends Charsets:
    private def of(name: String): Option[Charset] =
      try Some(Charset.forName(name))
      catch case _: IllegalArgumentException => None
    def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
      of(charset).map(String(bytes, offset, length, _))
    def encode(text: String, charset: String): Option[Array[Byte]] = of(charset).map(text.getBytes(_))

  test("config.json to the inbox: the beans wire, the password comes from the secret store"):
    val server = MemoryImapServer()
    server.create("INBOX")
    server.create("Gesendet", Some("\\Sent"))
    (1 to 5).foreach(i => server.deliver("INBOX", message(i)))

    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = config.getBytes(StandardCharsets.UTF_8)
    val tasks   = ManualTasks()
    val thread  = ManualAppThread()
    val secrets = MemorySecretStore()

    CdiTestKit
      .of(
        Reflection.of[JsonStateCodec],
        Reflection.of[DefaultStateStore],
        Reflection.of[DefaultAccounts],
        Reflection.of[ImapBackendFactory],
        Reflection.of[PlainMechanism],
        Reflection.of[LoginMechanism],
        Reflection.of[ScramSha256Mechanism]
      )
      .mock[AppFiles](files)
      .mock[Tasks](tasks)
      .mock[AppThread](thread)
      .mock[Log](MemoryLog())
      .mock[SecretStore](secrets)
      .mock[Crypto](TestCrypto())
      .mock[Charsets](JdkTestCharsets)
      .mock[TransportConnector](server.connector)
      .mock[com.anjunar.jmail.store.MailStore](NoMailStore)
      .run { container =>
        val store = container.select[StateStore].get
        store.initialize()
        assert(store.startupWarning.isEmpty)

        val accounts = container.select[Accounts].get
        accounts.refresh()
        tasks.runWorkers()
        val a1 = accounts.session("a1").get
        assert(a1.status.get == AccountStatus.LoginNeeded(""), "no password stored yet")
        assert(secrets.loads == 1)
        assert(accounts.session("a2").get.status.get == AccountStatus.Failed(com.anjunar.jmail.domain.MailError.Unsupported("protocol pop3")))

        accounts.setPassword("a1", "secret".toCharArray)
        assert(secrets.secrets.get("jmail/a1").contains("secret"))
        tasks.runWorkers()
        assert(a1.status.get == AccountStatus.Connected)
        assert(a1.folders.snapshot.map(f => f.name -> f.role) == Vector("INBOX" -> FolderRole.Inbox, "Gesendet" -> FolderRole.Sent))
        assert(a1.capabilities.get.exists(_.syncStrategy == "qresync"))

        var page = Option.empty[FolderPage]
        a1.browse(a1.folders(0), None, 3)(r => page = r.toOption)
        tasks.runWorkers()
        val subjects = page.get.envelopes.map(_.subject)
        assert(subjects.toSet == Set("Nachricht 5", "Nachricht 4", "Nachricht 3"), "the newest first")
        assert(page.get.more)

        val sameAgain = accounts.sessions.snapshot
        accounts.refresh()
        assert(accounts.sessions.snapshot.zip(sameAgain).forall(_ eq _), "unchanged accounts keep their sessions")

        accounts.close()
        tasks.runWorkers()
        assert(a1.status.get == AccountStatus.Idle)
        assert(server.commands.lastOption.exists(_.contains("LOGOUT")))
        store.close()
      }
