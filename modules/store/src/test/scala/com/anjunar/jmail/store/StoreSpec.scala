package com.anjunar.jmail.store

import java.nio.file.{Files, Path}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{Address, Flags, FolderRole, SystemFlag, Timestamp}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.{ManualAppThread, MemoryLog}

class StoreSpec extends AnyFunSuite:
  private final class TempFiles(dir: Path) extends AppFiles:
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
