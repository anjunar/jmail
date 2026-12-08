package com.anjunar.jmail.state

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{MailError, Message}
import com.anjunar.jmail.spi.{AppDirectory, Scheduled, Tasks}
import com.anjunar.jmail.spi.testkit.{ManualAppThread, ManualTasks, MemoryAppFiles, MemoryLog}
import com.anjunar.scalaee.json.Json

final class StateSpec extends AnyFunSuite:

  /** The example of ARCHITECTURE.md 18.5. */
  private val example =
    """{
      |  "version": 1,
      |  "settings": { "reading": { "remoteContent": "blocked" }, "compose": { "undoSendSeconds": 10 } },
      |  "accounts": [
      |    {
      |      "id": "a1", "name": "Privat", "protocol": "imap",
      |      "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      |      "outgoing": { "host": "smtp.example.org", "port": 465, "security": "implicit" },
      |      "auth": { "kind": "oauth", "provider": "example", "secret": "jmail/a1" },
      |      "identities": [ { "name": "Ada Beispiel", "address": "ada@example.org" } ]
      |    }
      |  ],
      |  "session": { "navigation": { "folder": { "account": "a1", "role": "inbox" } } }
      |}""".stripMargin

  private def sample(): AppState =
    val state = AppState()
    state.settings.get.reading.get.remoteContent.set("trusted")
    state.settings.get.compose.get.undoSendSeconds.set(30)
    state.settings.get.platform.get.backends.put("secrets", "wincred")
    state.settings.get.keymap.setAll(Seq(KeyBindingOverride("Ctrl+R", "reply")))
    state.accounts.setAll(Seq(
      AccountState.of(
        "a1",
        "Privat",
        ServerSettings("imap.example.org", 993, Security.Implicit),
        ServerSettings("smtp.example.org", 587, Security.StartTls),
        OAuthAuth("example", "ada@example.org", "jmail/a1"),
        Seq(Identity("Ada Beispiel", "ada@example.org"))
      ),
      AccountState.of(
        "a2",
        "Arbeit",
        ServerSettings("mail.example.com", 143, Security.StartTls),
        ServerSettings("mail.example.com", 465, Security.Implicit),
        PasswordAuth("ada", "jmail/a2"),
        Nil
      )
    ))
    state.accounts(1).fingerprints.setAll(Seq("ab:cd"))
    state.trustedSenders.setAll(Seq("news@example.org"))
    state.session.get.window.set(WindowState(10, 20, 1400, 900, maximized = true))
    state.session.get.dividers.put("folders", 0.2)
    state.session.get.navigation.get.folder.set(FolderRef("a1", "inbox", "INBOX"))
    state

  test("write and merge are a round trip, polymorphic auth included"):
    val codec = JsonStateCodec()
    val json  = codec.write(sample())
    val back  = AppState()
    codec.merge(json, back)
    assert(codec.write(back) == json)
    assert(back.accounts(0).auth.get == OAuthAuth("example", "ada@example.org", "jmail/a1"))
    assert(back.accounts(1).auth.get == PasswordAuth("ada", "jmail/a2"))
    assert(back.accounts(1).incoming.get.security == Security.StartTls)
    assert(json.contains("\"kind\": \"oauth\""))
    assert(json.contains("\"security\": \"starttls\""))
    assert(!json.contains("password\":"), "no secret, only a reference")

  test("the example of 18.5 loads; missing fields keep their defaults, holders stay the same objects"):
    val codec   = JsonStateCodec()
    val state   = AppState()
    val reading = state.settings.get.reading.get
    state.settings.get.general.get.theme.set("dark")
    codec.merge(example, state)
    assert(state.settings.get.reading.get eq reading)
    assert(state.settings.get.general.get.theme.get == "dark", "not in the file: unchanged")
    assert(state.settings.get.compose.get.format.get == "html")
    val account = state.accounts(0)
    assert(account.name.get == "Privat")
    assert(account.auth.get == OAuthAuth("example", "", "jmail/a1"))
    assert(account.identities(0) == Identity("Ada Beispiel", "ada@example.org", ""))
    assert(state.session.get.navigation.get.folder.get == FolderRef("a1", "inbox", ""))

  test("a value the mapper refuses is dropped with its object; the rest loads"):
    val codec = JsonStateCodec()
    val state = AppState()
    val json = example
      .replace("\"port\": 993", "\"port\": \"neunhundert\"")
      .replace("\"kind\": \"oauth\"", "\"kind\": \"carrier-pigeon\"")
    codec.merge(json, state)
    val account = state.accounts(0)
    assert(account.name.get == "Privat")
    assert(account.incoming.get.port == 993, "refused: default")
    assert(account.incoming.get.security == Security.Implicit)
    assert(account.outgoing.get.host == "smtp.example.org")
    assert(account.auth.get == PasswordAuth(), "an unknown kind: default")

  test("migrations run on the tree before the merge, and only from older versions"):
    val renamed = new StateMigration:
      def fromVersion = 0
      def migrate(tree: Json.Obj): Json.Obj =
        new Json.Obj(tree.fields.map((k, v) => if k == "trusted" then "trustedSenders" -> v else k -> v))
    val codec = JsonStateCodec(Seq(renamed))
    val state = AppState()
    codec.merge("""{ "version": 0, "trusted": ["a@example.org"] }""", state)
    assert(state.trustedSenders.snapshot == Vector("a@example.org"))
    assert(state.version.get == AppState.CurrentVersion)
    val current = AppState()
    codec.merge("""{ "version": 1, "trusted": ["a@example.org"] }""", current)
    assert(current.trustedSenders.isEmpty)
    intercept[IllegalArgumentException](codec.merge("[1, 2]", AppState()))

  // --- the store ----------------------------------------------------------------------------------------------------

  private final class Fixture(val files: MemoryAppFiles = MemoryAppFiles()):
    val tasks  = ManualTasks()
    val thread = ManualAppThread()
    val log    = MemoryLog()
    val store  = DefaultStateStore(JsonStateCodec(), files, tasks, thread, log)
    def config: Option[String] = files.text(AppDirectory.Config, StateStore.FileName)

  private def withFile(json: String): MemoryAppFiles =
    val files = MemoryAppFiles()
    files.files(AppDirectory.Config -> StateStore.FileName) = json.getBytes(UTF_8)
    files

  test("the store merges the file on start and writes once per debounce window"):
    val f = Fixture(withFile(example))
    f.store.initialize()
    assert(f.store.startupWarning.isEmpty)
    assert(f.store.state.accounts(0).id.get == "a1")
    f.store.state.trustedSenders.add("x@example.org")
    f.store.scheduleSave()
    f.tasks.advance(200)
    f.store.scheduleSave()
    f.tasks.advance(StateStore.DebounceMillis - 1)
    assert(f.files.writes == 0)
    f.tasks.advance(1)
    assert(f.files.writes == 1)
    assert(f.config.exists(_.contains("x@example.org")))
    assert(f.files.text(AppDirectory.Config, "config.json.bak").contains(example), "the previous version stays")

  test("the snapshot is taken on the app thread; an older snapshot never overwrites a newer one"):
    val f = Fixture()
    f.store.initialize()
    f.thread.onAppThread = false
    f.store.state.trustedSenders.add("old@example.org")
    f.store.scheduleSave()
    f.tasks.advance(StateStore.DebounceMillis)
    assert(f.files.writes == 0 && f.thread.pending == 1, "handed to the app thread")
    f.thread.runAll()
    assert(f.tasks.queued == Seq("state-write"))
    f.thread.onAppThread = true
    f.store.state.trustedSenders.setAll(Seq("new@example.org"))
    f.store.saveNow()
    f.tasks.runWorkers()
    assert(f.files.writes == 1)
    assert(f.config.exists(c => c.contains("new@example.org") && !c.contains("old@example.org")))

  test("a defective file goes aside; JMail starts with defaults and says so"):
    val f = Fixture(withFile("{ \"version\": 1, \"accounts\": [ oops"))
    f.store.initialize()
    assert(f.store.startupWarning.map(_.key).contains("state.corrupt"))
    assert(f.files.text(AppDirectory.Config, "config.json.corrupt").exists(_.contains("oops")))
    assert(f.store.state.accounts.isEmpty)
    f.store.saveNow()
    assert(f.config.exists(_.contains("\"version\": 1")))

  test("a file that cannot be read is never overwritten"):
    val f = Fixture()
    f.store.initializeFrom(Left(MailError.Io("access denied")))
    assert(f.store.startupWarning.map(_.key).contains("state.readFailed"))
    f.store.scheduleSave()
    f.store.saveNow()
    f.tasks.advance(StateStore.DebounceMillis)
    assert(f.files.writes == 0 && f.tasks.queued.isEmpty)

  test("a second instance reads the file but leaves it alone"):
    val files  = withFile(example)
    val first  = Fixture(files)
    val second = Fixture(files)
    first.store.initialize()
    second.store.initialize()
    assert(second.store.state.accounts(0).id.get == "a1")
    assert(second.store.startupWarning.map(_.key).contains("state.secondInstance"))
    second.store.saveNow()
    assert(files.writes == 0)
    first.store.close()
    val third = Fixture(files)
    third.store.initialize()
    assert(third.store.startupWarning.isEmpty, "the lock is free again")

  test("a failed save shows; the next good one clears it"):
    val f = Fixture()
    f.store.initialize()
    f.files.failNextWrite = Some(MailError.StorageFull)
    f.store.saveNow()
    assert(f.store.saveFailure.get == Some(Message("state.saveFailed", Seq("storage full"))))
    assert(f.log.lines.exists(_._3.contains("could not be saved")))
    f.store.saveNow()
    assert(f.store.saveFailure.get.isEmpty)
    assert(f.files.writes == 1)

  test("the final save takes its snapshot now and ends the debouncing"):
    val f = Fixture()
    f.store.initialize()
    f.store.state.trustedSenders.add("last@example.org")
    f.store.scheduleSave()
    f.store.queueFinalSave()
    f.store.state.trustedSenders.add("after@example.org")
    f.store.scheduleSave()
    f.tasks.runWorkers()
    f.store.close()
    f.tasks.advance(StateStore.DebounceMillis)
    assert(f.files.writes == 1)
    assert(f.config.exists(c => c.contains("last@example.org") && !c.contains("after@example.org")))

  test("closing waits for the final save: workers do not keep the process alive"):
    val files  = MemoryAppFiles()
    val timers = ManualTasks()
    val slow = new Tasks:
      def worker(name: String, work: () => Unit): Unit =
        val _ = Thread.ofPlatform().daemon().start { () => Thread.sleep(300); work() }
      def platform(name: String, work: () => Unit): Unit = worker(name, work)
      def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled = timers.schedule(name, delayMillis, work)
    val store = DefaultStateStore(JsonStateCodec(), files, slow, ManualAppThread(), MemoryLog())
    store.initialize()
    store.state.trustedSenders.add("last@example.org")
    store.queueFinalSave()
    store.close()
    assert(files.text(AppDirectory.Config, StateStore.FileName).exists(_.contains("last@example.org")))
