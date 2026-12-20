package com.anjunar.jmail.store

import java.nio.file.{Files, Path}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{Address, Flags, FolderRole, SystemFlag, Timestamp}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.{ManualAppThread, MemoryLog}

class StoreSpec extends AnyFunSuite:
  private class TempFiles(dir: Path) extends AppFiles:
    def read(directory: AppDirectory, name: String): Option[Array[Byte]] = None
    def writeAtomically(directory: AppDirectory, name: String, bytes: Array[Byte]): Unit = ()
    def quarantine(directory: AppDirectory, name: String): Option[String] = None
    def delete(directory: AppDirectory, name: String): Unit = ()
    def lock(directory: AppDirectory, name: String): Option[FileLock] = None
    def path(directory: AppDirectory, name: String): String = dir.resolve(name).toString
    def freeSpace(directory: AppDirectory): Long = Long.MaxValue

  /** Real threads: the writer is one. */
  private object Threads extends Tasks:
    def worker(name: String, work: () => Unit): Unit   = Thread.ofVirtual().start(() => work())
    def platform(name: String, work: () => Unit): Unit = Thread.ofPlatform().daemon(true).start(() => work())
    def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled = () => ()

  private val inbox = RemoteFolder("INBOX", Seq("INBOX"), Some('/'), FolderRole.Inbox, selectable = true, Set.empty)

  private def envelope(uid: Int, subject: String, minute: Int, flags: Int = 0, attachment: Boolean = false): RemoteEnvelope =
    val text = RemotePart(PartPath("1"), "text/plain", Map("charset" -> "utf-8"), None, None, Some("7bit"), 120, None, None, Nil)
    val file = RemotePart(PartPath("2"), "application/pdf", Map.empty, None, None, Some("base64"), 4000, Some("attachment"), Some("plan.pdf"), Nil)
    val structure =
      if attachment then RemotePart(PartPath(""), "multipart/mixed", Map("boundary" -> "b"), None, None, None, 4200, None, None, Seq(text, file))
      else text.copy(path = PartPath(""))
    RemoteEnvelope(RemoteId(uid.toString), Flags(flags, Set.empty), Timestamp(minute * 60000L), Timestamp(minute * 60000L),
      1000L + uid, subject, Seq(Address(Some("Ada Lovelace"), "ada", "example.org")), Nil, Nil,
      Seq(Address(None, "bob", "example.org")), Nil, Nil, Some(s"<m$uid@example.org>"), None, Nil, None, None, Set.empty,
      Map.empty, Some(structure))

  private def withStore(test: (MailStore, ManualAppThread, Path) => Unit): Unit =
    val dir   = Files.createTempDirectory("jmail-store")
    val app   = ManualAppThread(onAppThread = false)
    val store = SqliteMailStore(TempFiles(dir), Threads, app, MemoryLog())
    try test(store, app, dir)
    finally store.close()

  test("the folder listing stands without the server; a folder no longer listed leaves it, a synced one keeps its id"):
    withStore { (store, _, _) =>
      val sent  = RemoteFolder("Sent", Seq("Sent"), Some('/'), FolderRole.Sent, selectable = true, Set("\\Sent"))
      val old   = RemoteFolder("Alt/2019", Seq("Alt", "2019"), Some('/'), FolderRole.None, selectable = false, Set("\\Noselect"))
      val synced = store.write(MailIndex.folder("acc", inbox))
      store.write(MailIndex.list("acc", Seq(inbox, sent, old)))
      assert(store.read(MailIndex.listed("acc")).toSet == Set(inbox, sent, old))
      assert(store.read(MailIndex.listed("other")).isEmpty)
      store.write(MailIndex.list("acc", Seq(inbox, sent.copy(attributes = Set("\\Sent", "\\HasNoChildren")))))
      assert(store.read(MailIndex.listed("acc")).toSet == Set(inbox, sent.copy(attributes = Set("\\Sent", "\\HasNoChildren"))))
      assert(store.read(MailIndex.folderId("acc", inbox)).contains(synced))
    }

  test("read content goes into the blob store under its hash and is noted with its part"):
    val dir   = Files.createTempDirectory("jmail-blobs")
    val blobs = collection.mutable.Map[String, Array[Byte]]()
    val files = new TempFiles(dir):
      override def read(directory: AppDirectory, name: String): Option[Array[Byte]] =
        if directory == AppDirectory.Blobs then blobs.get(name).map(_.clone()) else None
      override def writeAtomically(directory: AppDirectory, name: String, bytes: Array[Byte]): Unit =
        if directory == AppDirectory.Blobs then blobs(name) = bytes.clone()
    val store = SqliteMailStore(files, Threads, ManualAppThread(onAppThread = false), MemoryLog())
    try
      val folder = store.write(MailIndex.folder("acc", inbox))
      store.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(4, "Vier", 40, attachment = true)), Nil, Nil,
        SyncToken("t1"), more = false, reset = false)))
      assert(store.read(MailIndex.knowsPart("acc", "INBOX", "4", "2")))
      assert(!store.read(MailIndex.knowsPart("acc", "INBOX", "4", "TEXT")))
      assert(store.read(MailIndex.partBlob("acc", "INBOX", "4", "2")).isEmpty)
      val bytes = "JVBERi0=".getBytes
      val hash  = store.keep(bytes)
      assert(hash == MailStore.sha256(bytes) && blobs.keySet == Set(hash))
      assert(store.write(MailIndex.keepPart("acc", "INBOX", "4", "2", hash)))
      assert(!store.write(MailIndex.keepPart("acc", "INBOX", "5", "2", hash)), "no such message")
      assert(store.read(MailIndex.partBlob("acc", "INBOX", "4", "2")).contains(hash))
      assert(store.blob(hash).exists(_.sameElements(bytes)))
      blobs(hash) = "verdorben".getBytes
      assert(store.blob(hash).isEmpty, "a blob whose bytes no longer match its hash is not served")
      assert(store.blob("../mail.db").isEmpty)
    finally store.close()

  test("an account dropped: its folders, mail, search, queue and outbox go, another account and shared blobs stay"):
    withStore { (store, _, _) =>
      val shared = "a" * 64
      val own    = "b" * 64
      val inDraft = "c" * 64
      for account <- Seq("a1", "a2") do
        val f = store.write(MailIndex.folder(account, inbox))
        store.write(MailIndex.apply(f, FolderChanges(
          Seq(envelope(1, "Plan", 10, attachment = true), envelope(2, "Bild", 20, attachment = true), envelope(3, "Rest", 30, attachment = true)),
          Nil, Nil, SyncToken("t"), more = false, reset = false)))
        store.write(MailIndex.list(account, Seq(inbox)))
        assert(store.write(MailIndex.keepPart(account, "INBOX", "1", "2", shared)))
        store.write(Operations.setFlags(f, Seq(store.read(MailIndex.top(f, 1)).head.id), Flags(SystemFlag.Seen.bit, Set.empty), Flags.empty))
        store.write(Outbox.add(account, "Gruß", SubmissionEnvelope("ada@example.org", Vector("bob@example.org"), false), Array[Byte](1), OutboxAfter(), 0L))
      assert(store.write(MailIndex.keepPart("a1", "INBOX", "2", "2", own)))
      assert(store.write(MailIndex.keepPart("a1", "INBOX", "3", "2", inDraft)))
      store.write(LocalDrafts.put(LocalDraft("d1", "New", "a1", "ada@example.org", None, None, "", "", "", "Entwurf", "", false, None, None,
        Seq(DraftFile("plan.pdf", "application/pdf", inDraft, None)))))

      assert(store.write(MailIndex.dropAccount("a1")) == Vector(own))
      assert(store.read(MailIndex.listed("a1")).isEmpty && store.read(MailIndex.folderId("a1", inbox)).isEmpty)
      assert(store.read(Operations.count("a1")) == 0 && store.read(Outbox.count("a1")) == 0)
      assert(store.read(LocalDrafts.all).map(_.key) == Vector("d1"), "what the user was writing stays")
      val other = store.read(MailIndex.folderId("a2", inbox)).get
      assert(store.read(MailIndex.count(other)) == 3 && store.read(MailIndex.search(other, "Plan", 10)).size == 3)
      assert(store.read(Operations.count("a2")) == 1 && store.read(Outbox.count("a2")) == 1)
      assert(store.write(MailIndex.dropAccount("a1")).isEmpty, "a second time does nothing")

      // The same key again starts empty.
      val again = store.write(MailIndex.folder("a1", inbox))
      assert(store.read(MailIndex.count(again)) == 0 && store.read(MailIndex.syncState(again))._1.isEmpty)
    }

  test("operations: flags at once and queued; read then unread sends nothing; the sync keeps open flags"):
    withStore { (store, _, _) =>
      val folder = store.write(MailIndex.folder("acc", inbox))
      store.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(2, "Zwei", 20), envelope(1, "Eins", 10)), Nil, Nil,
        SyncToken("t1"), more = false, reset = false)))
      val ids  = store.read(MailIndex.top(folder, 10)).map(_.id)
      val seen = Flags(SystemFlag.Seen.bit, Set.empty)
      assert(store.write(Operations.setFlags(folder, ids, seen, Flags.empty)) == 2)
      assert(store.read(MailIndex.top(folder, 10)).forall(e => (e.flags & SystemFlag.Seen.bit) != 0))
      // The server still says unread: the open operation wins (10.5).
      store.write(MailIndex.apply(folder, FolderChanges(Nil, Seq(RemoteFlagChange(RemoteId("1"), Flags.empty)), Nil,
        SyncToken("t2"), more = false, reset = false)))
      assert(store.read(MailIndex.top(folder, 10)).forall(e => (e.flags & SystemFlag.Seen.bit) != 0))
      // Unread again on one of them: only the other one goes to the server.
      store.write(Operations.setFlags(folder, Seq(ids(0)), Flags.empty, seen))
      val op = store.write(Operations.next("acc")).get
      assert(op.kind == OperationKind.SetFlags && op.folder.id == "INBOX" && op.folder.role == FolderRole.Inbox)
      assert(op.steps == Seq(FlagStep(Seq(RemoteId("1")), seen, Flags.empty)))
      assert(store.write(Operations.next("acc")).isEmpty, "one operation in flight, none queued")
      store.write(Operations.done(op.id, Nil))
      assert(store.read(Operations.count("acc")) == 0)
      // Done: the sync speaks again.
      store.write(MailIndex.apply(folder, FolderChanges(Nil, Seq(RemoteFlagChange(RemoteId("1"), Flags.empty)), Nil,
        SyncToken("t3"), more = false, reset = false)))
      assert(store.read(MailIndex.top(folder, 10)).forall(e => (e.flags & SystemFlag.Seen.bit) == 0))
      // A refused operation is taken back.
      store.write(Operations.setFlags(folder, ids, Flags(SystemFlag.Flagged.bit, Set("$Work")), Flags.empty))
      val flagged = store.write(Operations.next("acc")).get
      assert(store.write(Operations.failed(flagged.id)).contains(OperationKind.SetFlags -> 2))
      assert(store.read(MailIndex.top(folder, 10)).forall(_.flags == 0))
    }

  test("operations: a move shows at once, takes the new ids, or comes back when refused; back home cancels it"):
    withStore { (store, _, _) =>
      val archive = RemoteFolder("Archiv", Seq("Archiv"), Some('/'), FolderRole.Archive, selectable = true, Set.empty)
      val trash   = RemoteFolder("Trash", Seq("Trash"), Some('/'), FolderRole.Trash, selectable = true, Set.empty)
      val folder  = store.write(MailIndex.folder("acc", inbox))
      val target  = store.write(MailIndex.folder("acc", archive))
      val bin     = store.write(MailIndex.folder("acc", trash))
      store.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(3, "Drei", 30), envelope(2, "Zwei", 20), envelope(1, "Eins", 10)),
        Nil, Nil, SyncToken("t1"), more = false, reset = false)))
      val ids = store.read(MailIndex.top(folder, 10)).map(_.id)
      assert(store.write(Operations.move(folder, ids.take(2), target)) == 2)
      assert(store.read(MailIndex.top(folder, 10)).map(_.subject) == Seq("Eins"))
      val copies = store.read(MailIndex.top(target, 10))
      assert(copies.map(_.subject) == Seq("Drei", "Zwei") && copies.forall(c => Operations.provisional(c.remoteId)))
      // The source sync still sees them: they stay out of the list.
      store.write(MailIndex.apply(folder, FolderChanges(Nil, Nil, Nil, SyncToken("t2"), more = false, reset = false)))
      assert(store.read(MailIndex.count(folder)) == 1)
      // One of the copies goes home again before the move starts: that part of the move is gone.
      assert(store.write(Operations.move(target, Seq(copies(1).id), folder)) == 1)
      assert(store.read(MailIndex.top(folder, 10)).map(_.subject) == Seq("Zwei", "Eins"))
      val op = store.write(Operations.next("acc")).get
      assert(op.kind == OperationKind.Move && op.target.map(_.id).contains("Archiv") && op.ids == Seq(RemoteId("3")))
      store.write(Operations.done(op.id, Seq(RemoteId("41"))))
      assert(store.read(MailIndex.top(target, 10)).map(e => e.subject -> e.remoteId) == Seq("Drei" -> "41"))
      assert(store.read(MailIndex.ids(folder)).size == 2)
      // A move the server refuses comes back.
      val zwei = store.read(MailIndex.top(folder, 10)).head.id
      store.write(Operations.move(folder, Seq(zwei), bin))
      val refused = store.write(Operations.next("acc")).get
      assert(store.write(Operations.failed(refused.id)).contains(OperationKind.Move -> 1))
      assert(store.read(MailIndex.count(folder)) == 2 && store.read(MailIndex.count(bin)) == 0)
      // A delete for good of a copy whose move waits: a delete in the source.
      store.write(Operations.move(folder, Seq(zwei), bin))
      val copy = store.read(MailIndex.top(bin, 10)).head.id
      assert(store.write(Operations.destroy(bin, Seq(copy))) == 1)
      val gone = store.write(Operations.next("acc")).get
      assert(gone.kind == OperationKind.Destroy && gone.folder.id == "INBOX" && gone.ids == Seq(RemoteId("2")))
      store.write(Operations.done(gone.id, Nil))
      assert(store.read(MailIndex.count(bin)) == 0 && store.read(MailIndex.top(folder, 10)).map(_.subject) == Seq("Eins"))
      assert(store.read(Operations.count("acc")) == 0)
    }

  test("search: words as prefixes over several folders; what the server found joins the folder, not its token"):
    withStore { (store, _, _) =>
      val sent  = RemoteFolder("Sent", Seq("Sent"), Some('/'), FolderRole.Sent, selectable = true, Set.empty)
      val one   = store.write(MailIndex.folder("acc", inbox))
      val two   = store.write(MailIndex.folder("other", sent))
      store.write(MailIndex.apply(one, FolderChanges(Seq(envelope(2, "Angebot Küche", 20), envelope(1, "Rechnung", 10)), Nil, Nil,
        SyncToken("t1"), more = true, reset = false)))
      store.write(MailIndex.apply(two, FolderChanges(Seq(envelope(7, "Re: Angebot", 30)), Nil, Nil,
        SyncToken("s1"), more = false, reset = false)))
      assert(MailIndex.ftsQuery("  ") .isEmpty)
      assert(MailIndex.ftsQuery("Ang \"x") .contains("\"Ang\"* \"\"\"x\"*"))
      val q = MailIndex.ftsQuery("ange").get
      assert(store.read(MailIndex.search(Seq(one, two), q, 10)).map(_.subject) == Seq("Re: Angebot", "Angebot Küche"))
      assert(store.read(MailIndex.search(Seq(one), MailIndex.ftsQuery("angebot kü").get, 10)).map(_.subject) == Seq("Angebot Küche"))
      // An older message the server found: into the list, the token stays.
      store.write(MailIndex.found(one, Seq(envelope(1, "Rechnung", 10), envelope(0, "Alt", 1))))
      assert(store.read(MailIndex.top(one, 10)).map(_.subject) == Seq("Angebot Küche", "Rechnung", "Alt"))
      assert(store.read(MailIndex.syncState(one))._1.contains(SyncToken("t1")))
      val ids = store.read(MailIndex.entryIds(one, Seq(RemoteId("0"), RemoteId("9"))))
      assert(ids.keySet == Set(RemoteId("0")))
    }

  test("conversations: the server's thread, else references; a reply before its parent; counted in the list"):
    withStore { (store, _, _) =>
      val sent   = RemoteFolder("Sent", Seq("Sent"), Some('/'), FolderRole.Sent, selectable = true, Set.empty)
      val in     = store.write(MailIndex.folder("acc", inbox))
      val out    = store.write(MailIndex.folder("acc", sent))
      val other  = store.write(MailIndex.folder("b", inbox))
      def msg(uid: Int, subject: String, minute: Int, id: String, refs: Seq[String] = Nil, thread: Option[String] = None) =
        envelope(uid, subject, minute).copy(messageId = Some(id), references = refs, inReplyTo = refs.lastOption, threadId = thread)
      // The reply comes first, then its parent; the answer in the sent folder; a stranger with the same subject.
      store.write(MailIndex.apply(in, FolderChanges(Seq(msg(2, "Re: Plan", 20, "<b@x>", Seq("<a@x>"))), Nil, Nil,
        SyncToken("t1"), more = false, reset = false)))
      store.write(MailIndex.apply(in, FolderChanges(Seq(msg(1, "Plan", 10, "<a@x>"), msg(3, "Plan", 15, "<z@x>")), Nil, Nil,
        SyncToken("t2"), more = false, reset = false)))
      store.write(MailIndex.apply(out, FolderChanges(Seq(msg(9, "Re: Re: Plan", 30, "<c@x>", Seq("<a@x>", "<b@x>"))), Nil, Nil,
        SyncToken("s1"), more = false, reset = false)))
      // Another account with the same Message-IDs is another conversation; a server thread wins over references.
      store.write(MailIndex.apply(other, FolderChanges(Seq(msg(1, "Plan", 10, "<a@x>", thread = Some("T7")),
        msg(2, "Anders", 11, "<q@x>", Seq("<a@x>"), thread = Some("T8"))), Nil, Nil, SyncToken("o1"), more = false, reset = false)))
      val list = store.read(MailIndex.top(in, 10))
      assert(list.map(e => e.subject -> e.thread) == Seq("Re: Plan" -> 3, "Plan" -> 1, "Plan" -> 3))
      val talk = store.read(MailIndex.conversation(list.head.id))
      assert(talk.map(i => (i.entry.subject, i.role)) == Seq(("Plan", "Inbox"), ("Re: Plan", "Inbox"), ("Re: Re: Plan", "Sent")))
      assert(store.read(MailIndex.top(other, 10)).map(_.thread) == Seq(1, 1))
    }

  test("a sync step lands in the list newest first, with its envelope and structure"):
    withStore { (store, app, _) =>
      val changes = collection.mutable.ArrayBuffer[StoreChange]()
      app.onAppThread = true
      store.observe(changes += _)
      app.onAppThread = false
      val folder = store.write(MailIndex.folder("acc", inbox))
      store.write(MailIndex.apply(folder, FolderChanges(
        Seq(envelope(3, "Drei", 30, attachment = true), envelope(2, "Zwei", 20), envelope(1, "Eins", 10, SystemFlag.Seen.bit)),
        Nil, Nil, SyncToken("t1"), more = true, reset = false)))
      val top = store.read(MailIndex.top(folder, 10))
      assert(top.map(_.subject) == Seq("Drei", "Zwei", "Eins"))
      assert(top.head.attachment && !top(1).attachment)
      assert(top.head.from.head.name.contains("Ada Lovelace"))
      assert(top(2).flags == SystemFlag.Seen.bit)
      val e = store.read(MailIndex.envelope(top.head.id)).get
      assert(e.id == RemoteId("3") && e.subject == "Drei")
      assert(e.structure.get.children.map(_.filename) == Seq(None, Some("plan.pdf")))
      assert(store.read(MailIndex.syncState(folder)) == (Some(SyncToken("t1")), true))
      assert(store.read(MailIndex.ids(folder)) == top.map(_.id))
      app.runAll()
      assert(changes.toSeq == Seq(StoreChange(Set(folder))))
    }

  test("changed flags, removed entries, a repeated envelope and a reset"):
    withStore { (store, _, _) =>
      val folder = store.write(MailIndex.folder("acc", inbox))
      store.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(1, "Eins", 10), envelope(2, "Zwei", 20)), Nil, Nil,
        SyncToken("t1"), more = false, reset = false)))
      store.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(2, "Zwei", 20), envelope(3, "Drei", 30)),
        Seq(RemoteFlagChange(RemoteId("1"), Flags(SystemFlag.Flagged.bit, Set("$label1")))), Nil, SyncToken("t2"), more = false, reset = false)))
      val rows = store.read(MailIndex.top(folder, 10))
      assert(rows.map(_.remoteId) == Seq("3", "2", "1"))
      assert(rows.last.flags == SystemFlag.Flagged.bit)
      assert(store.read(MailIndex.envelope(rows.last.id)).get.flags.keywords == Set("$label1"))
      store.write(MailIndex.apply(folder, FolderChanges(Nil, Nil, Seq(RemoteId("2")), SyncToken("t3"), more = false, reset = false)))
      assert(store.read(MailIndex.top(folder, 10)).map(_.remoteId) == Seq("3", "1"))
      store.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(9, "Neu", 90)), Nil, Nil, SyncToken("t4"), more = false, reset = true)))
      assert(store.read(MailIndex.top(folder, 10)).map(_.remoteId) == Seq("9"))
    }

  test("full text over subject, people and file names, newest first"):
    withStore { (store, _, _) =>
      val folder = store.write(MailIndex.folder("acc", inbox))
      store.write(MailIndex.apply(folder, FolderChanges(
        Seq(envelope(1, "Quartalsbericht Mai", 10), envelope(2, "Einladung", 20, attachment = true), envelope(3, "Bericht Juni", 30)),
        Nil, Nil, SyncToken("t1"), more = false, reset = false)))
      assert(store.read(MailIndex.search(folder, "bericht", 10)).map(_.subject) == Seq("Bericht Juni"))
      assert(store.read(MailIndex.search(folder, "bericht*", 10)).map(_.subject) == Seq("Bericht Juni"))
      assert(store.read(MailIndex.search(folder, "plan", 10)).map(_.subject) == Seq("Einladung"))
      assert(store.read(MailIndex.search(folder, "lovelace", 10)).size == 3)
    }

  test("the store opens again with what it held; the schema is not touched twice"):
    val dir = Files.createTempDirectory("jmail-store")
    val app = ManualAppThread(onAppThread = false)
    val first = SqliteMailStore(TempFiles(dir), Threads, app, MemoryLog())
    val folder = first.write(MailIndex.folder("acc", inbox))
    first.write(MailIndex.apply(folder, FolderChanges(Seq(envelope(1, "Eins", 10)), Nil, Nil, SyncToken("t1"), more = false, reset = false)))
    first.close()
    val second = SqliteMailStore(TempFiles(dir), Threads, app, MemoryLog())
    try
      assert(second.read(MailIndex.folderId("acc", inbox)).contains(folder))
      assert(second.write(MailIndex.folder("acc", inbox)) == folder)
      assert(second.read(MailIndex.top(folder, 10)).map(_.subject) == Seq("Eins"))
    finally second.close()

  test("never on the app thread"):
    withStore { (store, app, _) =>
      app.onAppThread = true
      intercept[IllegalStateException](store.read(MailIndex.count("x")))
      intercept[IllegalStateException](store.write(MailIndex.folder("acc", inbox)))
    }
