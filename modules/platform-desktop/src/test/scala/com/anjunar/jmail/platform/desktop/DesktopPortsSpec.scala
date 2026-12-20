package com.anjunar.jmail.platform.desktop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.platform.jvm.JcaCrypto
import com.anjunar.jmail.spi.{AppDirectory, LogLevel}
import com.anjunar.jmail.spi.testkit.TestCrypto
import org.scalatest.funsuite.AnyFunSuite

class DesktopPortsSpec extends AnyFunSuite:
  private def profile() =
    val root = Files.createTempDirectory("jmail-profile")
    (root, FileAppFiles(DesktopLocations(root.resolve("roaming"), root.resolve("local"))))

  test("files: atomic writes keep the previous version, defective files go aside") {
    val (root, files) = profile()
    assert(files.read(AppDirectory.Config, "config.json").isEmpty)
    files.writeAtomically(AppDirectory.Config, "config.json", "one".getBytes(UTF_8))
    files.writeAtomically(AppDirectory.Config, "config.json", "two".getBytes(UTF_8))
    assert(files.read(AppDirectory.Config, "config.json").map(String(_, UTF_8)).contains("two"))
    assert(files.read(AppDirectory.Config, "config.json.bak").map(String(_, UTF_8)).contains("one"))
    assert(!Files.exists(root.resolve("roaming").resolve("config.json.tmp")))
    assert(files.quarantine(AppDirectory.Config, "config.json").contains("config.json.corrupt"))
    files.writeAtomically(AppDirectory.Config, "config.json", "three".getBytes(UTF_8))
    assert(files.quarantine(AppDirectory.Config, "config.json").contains("config.json.corrupt.1"))
    assert(files.quarantine(AppDirectory.Config, "config.json").isEmpty)
    assert(files.path(AppDirectory.Blobs, "x") == root.resolve("local").resolve("blobs").resolve("x").toString)
    assert(files.freeSpace(AppDirectory.Data) > 0)
    files.delete(AppDirectory.Config, "config.json.bak")
    assert(files.read(AppDirectory.Config, "config.json.bak").isEmpty)
  }

  test("files: names only, no paths") {
    val (_, files) = profile()
    for bad <- Seq("../x", "a/b", "a\\b", "C:x", "..", "", "a\u0000") do
      val e = intercept[MailException](files.read(AppDirectory.Config, bad))
      assert(e.error.isInstanceOf[MailError.Io], bad)
  }

  test("files: the lock is exclusive until released") {
    val (_, files) = profile()
    val first = files.lock(AppDirectory.Config, "config.json.lock")
    assert(first.isDefined)
    assert(files.lock(AppDirectory.Config, "config.json.lock").isEmpty)
    first.foreach(_.release())
    val again = files.lock(AppDirectory.Config, "config.json.lock")
    assert(again.isDefined)
    again.foreach(_.release())
  }

  test("notifications: the click comes back from the window of the notification area") {
    assume(System.getProperty("os.name").startsWith("Windows"))
    val log     = com.anjunar.jmail.spi.testkit.MemoryLog()
    val clicked = java.util.concurrent.CountDownLatch(1)
    WindowsNotifier(com.anjunar.jmail.platform.jvm.JvmTasks(), log).probe(() => clicked.countDown())
    assert(clicked.await(10, java.util.concurrent.TimeUnit.SECONDS), log.lines)
  }

  test("notifications: a text fits its field, without control characters or half a character") {
    assert(WindowsNotifier.field("Termin\r\nam Freitag", 64) == "Termin  am Freitag")
    assert(WindowsNotifier.field("x" * 63, 64) == "x" * 63)
    assert(WindowsNotifier.field("x" * 64, 64) == "x" * 62 + "…")
    assert(WindowsNotifier.field("x" * 61 + "😀😀", 64) == "x" * 61 + "…")
  }

  test("the log writes lines and keeps its threshold") {
    val (root, _) = profile()
    val log = FileLog(root.resolve("logs"), LogLevel.Info)
    log.log(LogLevel.Debug, "test", "hidden", None)
    log.log(LogLevel.Info, "test", "two\nlines", Some(IllegalStateException("x")))
    val text = String(Files.readAllBytes(root.resolve("logs").resolve("jmail.log")), UTF_8)
    assert(!text.contains("hidden"))
    assert(text.contains("INFO test: two lines [java.lang.IllegalStateException]"))
  }

  test("crypto on the JCA agrees with the reference, also for bytes beyond ASCII") {
    val jca = JcaCrypto()
    val ref = TestCrypto()
    val password = "pässwörd €".getBytes(UTF_8)
    val salt     = Array[Byte](1, 2, 3, 4, -1, -2)
    assert(jca.pbkdf2Sha256(password, salt, 4096, 32).sameElements(ref.pbkdf2Sha256(password, salt, 4096, 32)))
    assert(jca.pbkdf2Sha256(password, salt, 1, 40).sameElements(ref.pbkdf2Sha256(password, salt, 1, 40)))
    assert(jca.hmacSha256(Array.emptyByteArray, salt).sameElements(ref.hmacSha256(Array.emptyByteArray, salt)))
    assert(jca.hmacSha256(new Array[Byte](100), salt).sameElements(ref.hmacSha256(new Array[Byte](100), salt)))
    assert(jca.sha256(password).sameElements(ref.sha256(password)))
    assert(jca.random(16).length == 16)
  }

  // Writes one generic credential of this user and deletes it again; only with -Djmail.test.credentials=true.
  test("secrets make the round trip through the Credential Manager") {
    assume(System.getProperty("jmail.test.credentials") == "true", "-Djmail.test.credentials=true")
    val store = WindowsSecretStore()
    val key   = s"jmail-test/${java.util.UUID.randomUUID()}"
    try
      assert(store.load(key).isEmpty)
      store.store(key, "Grüße 😀 secret".toCharArray)
      assert(store.load(key).map(String(_)).contains("Grüße 😀 secret"))
      store.store(key, "neu".toCharArray)
      assert(store.load(key).map(String(_)).contains("neu"))
      val e = intercept[MailException](store.store(key, Array.fill(1281)('x')))
      assert(e.error.isInstanceOf[MailError.LimitExceeded])
    finally store.remove(key)
    assert(store.load(key).isEmpty)
  }
