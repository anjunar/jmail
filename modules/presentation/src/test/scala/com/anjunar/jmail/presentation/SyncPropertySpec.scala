package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.AccountSession
import com.anjunar.jmail.domain.*
import com.anjunar.jmail.imap.{ImapBackend, ImapSettings}
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.sasl.PlainMechanism
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.*
import com.anjunar.jmail.store.{MailIndex, MailStore, Operations, SqliteMailStore}

/** The property of phase 2 (23.2): whatever the server and the user do, online or not, in any order, once the account
  * is in contact again and its queue and folders are through, the store shows what the server holds, flag for flag,
  * and nothing waits. Seeds make each run repeatable; a failure names its seed and mode.
  */
final class SyncPropertySpec extends AnyFunSuite:

  private val account = AccountConfig(AccountId("a1"), "imap", ServerConfig("imap.example.org", 993, TransportSecurity.ImplicitTls), "ada")

  private object Password extends CredentialSource:
    def current(cancel: Cancel): Credential = Credential.Password("ada", "secret")
    def rejected(credential: Credential, serverText: String): Unit = ()

  private def message(i: Int): Array[Byte] =
    Vector(s"From: Bob <bob$i@example.org>", "To: Ada <ada@example.org>", s"Subject: Nachricht $i",
      s"Message-ID: <p$i@example.org>", "Date: Tue, 08 Dec 2026 10:00:00 +0100", "", s"Text $i", "").mkString("\r\n").getBytes(UTF_8)

  private def flagsOf(names: Set[String]): Flags =
    Flags(names.flatMap(SystemFlag.fromImap).foldLeft(0)(_ | _.bit), names.filterNot(_.startsWith("\\")))

  private val modes = Seq("qresync" -> (MemoryImapServer.Full - "IDLE"), "windows" -> (MemoryImapServer.Plain - "IDLE"),
    "no-move" -> (MemoryImapServer.Plain - "IDLE" - "MOVE"))

  test("server changes and local commands, online and offline, in any order: the store ends where the server is") {
    // The runs must have done what they claim: commands reached the servers, and some waited without a network.
    var stores, moves, waited = 0
    for (mode, caps) <- modes; seed <- 1 to 12 do
      val random = scala.util.Random(seed)
      val server = MemoryImapServer(caps)
      server.create("INBOX")
      server.create("Archiv", Some("\\Archive"))
      server.create("Papierkorb", Some("\\Trash"))
      var next = 0
      def deliver(): Unit =
        next += 1
        val _ = server.deliver("INBOX", message(next), if random.nextInt(3) == 0 then Set("\\Seen") else Set.empty)
      (1 to 15).foreach(_ => deliver())

      var offline = false
      val connector = new TransportConnector:
        def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
          if offline then MailException.raise(MailError.Unreachable("no network"))
          else
            // An open connection breaks too when the network goes.
            val t = server.connector.connect(endpoint, security, timeouts, cancel)
            new Transport:
              private def check(): Unit = if offline then MailException.raise(MailError.Unreachable("no network"))
              def read(buffer: Array[Byte], offset: Int, length: Int): Int = { check(); t.read(buffer, offset, length) }
              def write(buffer: Array[Byte], offset: Int, length: Int): Unit = { check(); t.write(buffer, offset, length) }
              def flush(): Unit = t.flush()
              def startTls(): TlsInfo = t.startTls()
              def tls: Option[TlsInfo] = t.tls
              def close(): Unit = t.close()

      val files = MemoryAppFiles()
      files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-property").toString)
      val app   = ManualAppThread()
      val tasks = OffAppTasks(app)
      val log   = MemoryLog()
      val store: MailStore = SqliteMailStore(files, tasks, app, log)
      val session = AccountSession("a1",
        () => ImapBackend(account, Password, connector, MimeCharsets.builtin, Seq(PlainMechanism()), ImapSettings()),
        tasks, app, log, store)
      def off[A](body: => A): A =
        app.onAppThread = false
        try body
        finally app.onAppThread = true
      def folder(role: FolderRole): RemoteFolder = session.folders.iterator.find(_.role == role).get
      def entries(role: FolderRole): Map[String, Flags] =
        off(store.read(MailIndex.folderId("a1", folder(role)).fold(Vector.empty)(id => MailIndex.top(id, 10000))))
          .filterNot(e => Operations.provisional(e.remoteId))
          .map(e => e.remoteId -> Flags(e.flags, Set.empty)).toMap
      def serverView(name: String): Map[String, Flags] =
        server.mailbox(name).messages.map(m => m.uid.toString -> flagsOf(m.flags)).toMap
      def syncAll(): Unit =
        for role <- Seq(FolderRole.Inbox, FolderRole.Archive, FolderRole.Trash) do
          var more = true
          var steps = 0
          while more && steps < 50 do
            steps += 1
            var done = false
            session.sync(folder(role), 1 + random.nextInt(20)) { r =>
              more = r.exists(_.more)
              done = true
            }
            app.runAll()
            assert(done, s"$mode/$seed: a sync step did not end")
      val where = s"$mode, seed $seed"

      try
        session.connect()
        app.runAll()
        syncAll()
        for _ <- 1 to 8 do
          offline = random.nextInt(3) == 0
          (1 to 1 + random.nextInt(6)).foreach { _ =>
            val uids  = server.mailbox("INBOX").uids
            val local = entries(FolderRole.Inbox).keys.toVector.sorted
            def anyLocal: Option[String] =
              if local.isEmpty then None
              else
                val remote = local(random.nextInt(local.size))
                off(store.read(MailIndex.folderId("a1", folder(FolderRole.Inbox)).flatMap(id =>
                  MailIndex.entryIds(id, Seq(RemoteId(remote))).get(RemoteId(remote)))))
            random.nextInt(7) match
              case 0 => deliver()
              case 1 if uids.nonEmpty =>
                server.setFlags("INBOX", uids(random.nextInt(uids.size)), if random.nextBoolean() then Set("\\Seen") else Set.empty)
              case 2 if uids.nonEmpty => server.expunge("INBOX", uids(random.nextInt(uids.size)))
              case 3 => anyLocal.foreach(e =>
                  session.setFlags(folder(FolderRole.Inbox), Seq(e), Flags(SystemFlag.Seen.bit, Set.empty), Flags.empty))
              case 4 => anyLocal.foreach(e =>
                  session.setFlags(folder(FolderRole.Inbox), Seq(e), Flags.empty, Flags(SystemFlag.Seen.bit, Set.empty)))
              case 5 => anyLocal.foreach(e => session.move(folder(FolderRole.Inbox), Seq(e), folder(FolderRole.Archive)))
              case 6 => anyLocal.foreach(e => session.delete(folder(FolderRole.Inbox), Seq(e)))
              case _ => ()
            app.runAll()
            if offline && off(store.read(Operations.count("a1"))) > 0 then waited += 1
          }
          if !offline && random.nextBoolean() then syncAll()

        // In contact again: the queue goes, then every folder is synced through.
        offline = false
        session.retryNow()
        app.runAll()
        session.flushOperations()
        app.runAll()
        syncAll()
        assert(off(store.read(Operations.count("a1"))) == 0, s"$where: operations left; ${log.lines.takeRight(5)}")
        assert(entries(FolderRole.Inbox) == serverView("INBOX"), s"$where: inbox")
        assert(entries(FolderRole.Archive) == serverView("Archiv"), s"$where: archive")
        assert(entries(FolderRole.Trash) == serverView("Papierkorb"), s"$where: trash")
        stores += server.commands.count(_.startsWith("UID STORE"))
        moves += server.commands.count(c => c.startsWith("UID MOVE") || c.startsWith("UID COPY"))
      finally
        session.close()
        app.runAll()
        store.close()
    assert(stores > 20 && moves > 20 && waited > 5, s"stores $stores, moves $moves, waited $waited")
  }
