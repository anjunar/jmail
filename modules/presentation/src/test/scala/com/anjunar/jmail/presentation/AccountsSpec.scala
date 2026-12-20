package com.anjunar.jmail.presentation

import java.nio.charset.{Charset, StandardCharsets}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.{AccountStatus, Accounts, DefaultAccounts}
import com.anjunar.jmail.domain.Cancel
import com.anjunar.jmail.imap.ImapBackendFactory
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.state.{DefaultStateStore, FolderRef, JsonStateCodec, Security, ServerSettings, StateStore}
import com.anjunar.jmail.store.{MailIndex, MailStore, Outbox, OutboxAfter, SqliteMailStore}
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

/** Managing accounts: look, change, remove. From `config.json` through CDI to IMAP servers in memory. */
final class AccountsSpec extends AnyFunSuite:

  private object JdkTestCharsets extends Charsets:
    private def of(name: String): Option[Charset] =
      try Some(Charset.forName(name))
      catch case _: IllegalArgumentException => None
    def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
      of(charset).map(String(bytes, offset, length, _))
    def encode(text: String, charset: String): Option[Array[Byte]] = of(charset).map(text.getBytes(_))

  private def message(subject: String, id: String): Array[Byte] =
    Seq("From: Bob <bob@example.org>", "To: Ada <ada@example.org>", s"Subject: $subject", s"Message-ID: <$id@example.org>",
      "Date: Tue, 8 Dec 2026 09:00:00 +0100", "Content-Type: text/plain; charset=utf-8", "", "Hallo", "")
      .mkString("\r\n").getBytes(StandardCharsets.UTF_8)

  private def serverWith(subject: String, startTls: Boolean = false): MemoryImapServer =
    val s = MemoryImapServer(if startTls then MemoryImapServer.Full + "STARTTLS" else MemoryImapServer.Full)
    s.create("INBOX")
    s.create("Gesendet", Some("\\Sent"))
    s.deliver("INBOX", message(subject, subject))
    s

  private def config(folder: String) =
    s"""{
      |  "version": 1,
      |  "accounts": [ { "id": "a1", "name": "Privat", "protocol": "imap",
      |    "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      |    "outgoing": { "host": "smtp.example.org", "port": 465, "security": "implicit" },
      |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a1" },
      |    "identities": [ { "name": "Ada", "address": "ada@example.org", "signature": "Ada" },
      |      { "name": "Ada L.", "address": "lovelace@example.org", "signature": "" } ] },
      |    { "id": "a2", "name": "Arbeit", "protocol": "imap",
      |    "incoming": { "host": "imap.work.example", "port": 993, "security": "implicit" },
      |    "auth": { "kind": "password", "user": "ada", "secret": "jmail/a2" } } ],
      |  "session": { "navigation": { "folder": $folder } }
      |}""".stripMargin

  private val unified = """{ "account": "*", "role": "inbox", "path": "" }"""
  private val first   = """{ "account": "a1", "role": "inbox", "path": "INBOX" }"""

  private final class Profile(folder: String):
    val files   = MemoryAppFiles()
    val secrets = MemorySecretStore()
    val log     = MemoryLog()
    files.files(AppDirectory.Config -> StateStore.FileName) = config(folder).getBytes(StandardCharsets.UTF_8)
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-accounts").toString)
    secrets.secrets("jmail/a1") = "secret"
    secrets.secrets("jmail/a2") = "secret"
    val servers = collection.mutable.Map("imap.example.org" -> serverWith("Privates"), "imap.work.example" -> serverWith("Dienstliches"))

    /** One run of JMail on this profile. */
    def run(test: (WorkspaceModel, StateStore, Accounts, (MailStore => Unit) => Unit, () => Unit) => Unit): Unit =
      val app   = ManualAppThread()
      val tasks = OffAppTasks(app)
      val connector = new TransportConnector:
        def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
          servers(endpoint.host).connector.connect(endpoint, security, timeouts, cancel)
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
          val accounts = container.select[Accounts].get
          val mail     = container.select[MailStore].get
          store.initialize()
          val ws = container.select[ViewModels].get.workspace()
          ws.start()
          app.runAll()
          // The store works off the app thread only.
          def inStore(work: MailStore => Unit): Unit =
            tasks.worker("test", () => work(mail))
            app.runAll()
          test(ws, store, accounts, inStore, () => app.runAll())
          ws.close()
          accounts.close()
          store.saveNow()
          mail.close()
          store.close()
        }

  private def names(ws: WorkspaceModel) =
    ws.folders.rows.snapshot.collect { case a: FolderRow.Account => a.name }

  test("an account renamed: at once in the tree, its session stays, its other identity too"):
    Profile(unified).run { (ws, store, accounts, _, settle) =>
      val session = accounts.session("a1").get
      val before  = ws.accountsModel.get("a1").get
      assert(before.address == "ada@example.org" && before.signature == "Ada" && before.user == "ada")
      ws.accountsModel.update(before.copy(name = "Zuhause", sender = "Ada Lovelace", signature = "Grüße"), None)
      settle()
      assert(names(ws) == Seq("Zuhause", "Arbeit"))
      assert(accounts.session("a1").exists(_ eq session), "no server changed")
      val ids = store.state.accounts(0).identities.snapshot
      assert(ids.map(_.name) == Seq("Ada Lovelace", "Ada L.") && ids.head.signature == "Grüße")
    }

  test("another server and password: the session starts anew with both, and the open folder works on the new session"):
    val profile = Profile(first)
    profile.servers("imap.new.example") = serverWith("Umgezogen", startTls = true)
    profile.run { (ws, store, accounts, _, settle) =>
      assert(ws.navigation.folder.get.contains(FolderKey("a1", "INBOX")))
      val old     = accounts.session("a1").get
      val current = ws.accountsModel.get("a1").get
      val typed   = "secret".toCharArray
      // The watch over the inbox logs in on a thread of its own; only what comes after that counts.
      def seen    = profile.servers("imap.example.org").commands.count(_.contains("AUTHENTICATE"))
      val late    = System.nanoTime() + 10000000000L
      while seen < 2 && System.nanoTime() < late do Thread.sleep(5)
      assert(seen == 2)
      val logins  = profile.servers("imap.example.org").commands.size
      ws.accountsModel.update(current.copy(incoming = ServerSettings("imap.new.example", 143, Security.StartTls)), Some(typed))
      assert(typed.forall(_ == '\u0000'))
      settle()
      val now = accounts.session("a1").get
      assert(!(now eq old) && old.status.get == AccountStatus.Idle)
      assert(now.status.get == AccountStatus.Connected, profile.log.lines)
      assert(!profile.servers("imap.example.org").commands.drop(logins).exists(_.contains("AUTHENTICATE")), "the new password stays away from the old server")
      assert(ws.navigation.folder.get.contains(FolderKey("a1", "INBOX")), "the folder is open again")
      val row = ws.messages.rows.snapshot.find(_.subject == "Umgezogen").getOrElse(fail(s"${ws.messages.rows.snapshot}"))
      assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Umgezogen"), "nothing of the old mailbox, though its ids are the same")
      ws.messages.markFlagged(Seq(row.id), flagged = true)
      settle()
      assert(profile.servers("imap.new.example").mailbox("INBOX").messages.head.flags.contains("\\Flagged"))
    }

  test("a server without STARTTLS, asked for it, is an error at the account and not a connection"):
    Profile(first).run { (ws, _, accounts, _, settle) =>
      val current = ws.accountsModel.get("a1").get
      ws.accountsModel.update(current.copy(incoming = current.incoming.copy(port = 143, security = Security.StartTls)), None)
      settle()
      assert(accounts.session("a1").get.status.get.isInstanceOf[AccountStatus.Failed])
      ws.accountsModel.update(current, None)
      settle()
      assert(accounts.session("a1").get.status.get == AccountStatus.Connected)
      assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Privates"))
    }

  test("an account removed: state, password and mail go, the navigation moves on, the server keeps everything"):
    val profile = Profile(first)
    profile.run { (ws, store, accounts, inStore, settle) =>
      ws.messages.open(ws.messages.rows(0))
      settle()
      ws.accountsModel.remove("a1")
      settle()
      assert(names(ws) == Seq("Arbeit"))
      assert(store.state.accounts.snapshot.map(_.id.get) == Vector("a2"))
      assert(store.state.removedAccounts.snapshot == Vector("a1"))
      assert(profile.secrets.secrets.keySet == Set("jmail/a2"))
      assert(ws.navigation.folder.get.contains(FolderKey("a2", "INBOX")) && ws.navigation.message.get.isEmpty)
      assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Dienstliches"))
      assert(store.state.session.get.navigation.get.folder.get == FolderRef("a2", "inbox", "INBOX"))
      assert(profile.servers("imap.example.org").mailbox("INBOX").messages.size == 1)
      inStore(m => assert(m.read(MailIndex.listed("a1")).isEmpty && m.read(MailIndex.listed("a2")).nonEmpty))

      // A new account takes another id, so it never meets what is left of the old one.
      val id = ws.addAccount(AccountForm("Neu", "ada@example.org", "imap.example.org", 993, Security.Implicit, "ada", "secret".toCharArray))
      settle()
      assert(id == "a3" && accounts.session("a3").exists(_.status.get == AccountStatus.Connected))
    }
    // The next start sweeps and forgets the id.
    profile.run { (ws, store, _, _, _) =>
      assert(store.state.removedAccounts.isEmpty && names(ws) == Seq("Arbeit", "Neu"))
    }

  test("the unified inbox goes with the second account; the last account leaves an empty window"):
    Profile(unified).run { (ws, _, _, _, settle) =>
      assert(ws.messages.rows.size == 2)
      ws.accountsModel.remove("a2")
      settle()
      assert(ws.navigation.folder.get.contains(FolderKey("a1", "INBOX")) && !ws.messages.unified.get)
      assert(ws.messages.rows.snapshot.map(_.subject) == Seq("Privates"))
      ws.accountsModel.remove("a1")
      settle()
      assert(ws.folders.rows.isEmpty && ws.navigation.folder.get.isEmpty && ws.messages.rows.isEmpty)
    }

  test("what waits to be sent is counted before an account goes"):
    Profile(unified).run { (ws, _, _, inStore, settle) =>
      def counted(): Long =
        var n = -1L
        ws.accountsModel.unsent("a1")(n = _)
        settle()
        n
      assert(counted() == 0)
      inStore { m =>
        val _ = m.write(Outbox.add("a1", "Gruß", SubmissionEnvelope("ada@example.org", Vector("bob@example.org"), false), Array[Byte](1),
          OutboxAfter(), Long.MaxValue))
      }
      assert(counted() == 1)
    }

  test("a second instance only looks: its changes would not be saved"):
    val profile = Profile(unified)
    val held    = profile.files.lock(AppDirectory.Config, StateStore.LockName).get
    profile.run { (ws, store, _, _, settle) =>
      assert(!ws.accountsModel.editable && ws.accountsModel.all.size == 2)
      ws.accountsModel.remove("a1")
      settle()
      assert(store.state.accounts.snapshot.size == 2 && profile.secrets.secrets.contains("jmail/a1"))
    }
    held.release()
