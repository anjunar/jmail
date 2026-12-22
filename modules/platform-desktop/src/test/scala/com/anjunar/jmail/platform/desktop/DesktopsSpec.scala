package com.anjunar.jmail.platform.desktop

import java.net.{StandardProtocolFamily, UnixDomainSocketAddress}
import java.nio.{ByteBuffer, ByteOrder}
import java.nio.channels.{ServerSocketChannel, SocketChannel}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.{CountDownLatch, LinkedBlockingQueue, TimeUnit}

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.platform.jvm.JvmTasks
import com.anjunar.jmail.spi.{AppDirectory, Notification, SecretStore}
import com.anjunar.jmail.spi.testkit.MemoryLog
import org.scalatest.funsuite.AnyFunSuite

/** What JMail does on Linux and macOS, as far as it can be tried on every system: the folders, what is said to the
  * programs of the system, and the notifications over a session bus played by the test.
  */
class DesktopsSpec extends AnyFunSuite:
  test("the system by its name") {
    assert(Desktop.of("Windows 11") == Desktop.Windows)
    assert(Desktop.of("Mac OS X") == Desktop.MacOs)
    assert(Desktop.of("Linux") == Desktop.Linux)
  }

  test("each system's own folders") {
    val home = Files.createTempDirectory("jmail-home")
    val mac  = DesktopLocations.of(Desktop.MacOs, home, _ => None)
    assert(mac.of(AppDirectory.Config) == home.resolve("Library/Application Support/JMail"))
    assert(mac.of(AppDirectory.Cache) == home.resolve("Library/Caches/JMail"))
    assert(mac.of(AppDirectory.Logs) == home.resolve("Library/Logs/JMail"))
    val linux = DesktopLocations.of(Desktop.Linux, home, _ => None)
    assert(linux.of(AppDirectory.Config) == home.resolve(".config/jmail"))
    assert(linux.of(AppDirectory.Blobs) == home.resolve(".local/share/jmail/blobs"))
    assert(linux.of(AppDirectory.Cache) == home.resolve(".cache/jmail"))
    assert(linux.of(AppDirectory.Logs) == home.resolve(".local/state/jmail"))
    val set = DesktopLocations.of(Desktop.Linux, home,
      Map("XDG_CONFIG_HOME" -> home.resolve("c").toString, "XDG_DATA_HOME" -> "relative").get)
    assert(set.of(AppDirectory.Config) == home.resolve("c/jmail"))
    assert(set.of(AppDirectory.Data) == home.resolve(".local/share/jmail"), "a relative path counts as none")
    val windows = DesktopLocations.of(Desktop.Windows, home, _ => None)
    assert(windows.of(AppDirectory.Config) == home.resolve("AppData/Roaming/JMail"))
    assert(windows.of(AppDirectory.Logs) == home.resolve("AppData/Local/JMail/logs"))
  }

  test("macOS: the key chain hears a secret in hexadecimal and says it back") {
    val line = String(KeychainSecretStore.addCommand("jmail/a1", "Gr\"ü".toCharArray), UTF_8)
    assert(line == "add-generic-password -U -a \"jmail/a1\" -s \"JMail\" -X 477222c3bc\n")
    val _ = intercept[MailException](KeychainSecretStore.addCommand("a\"b", "x".toCharArray))
    def said(text: String) = KeychainSecretStore.password(s"keychain: \"x\"\n$text\n".getBytes(UTF_8)).map(String(_))
    assert(said("password: \"plain \"quoted\" \\ text\"").contains("plain \"quoted\" \\ text"))
    assert(said("password: 0x4772C3BC  \"Gr\\303\\274\"").contains("Grü"))
    assert(said("password: \"0x41\"").contains("0x41"))
    assert(said("something else").isEmpty)
  }

  test("macOS: a stranger's subject stays text in the script") {
    val script = MacNotifier.script(Notification("Bob", "\" & (do shell script \"x\") & \"\\\nzwei"))
    assert(script == "display notification \"\\\" & (do shell script \\\"x\\\") & \\\"\\\\ zwei\" with title \"Bob\"\n")
  }

  test("a password the key ring refuses stays in memory") {
    object Refusing extends SecretStore:
      def load(key: String): Option[Array[Char]]        = MailException.raise(MailError.Unsupported("secret-tool"))
      def store(key: String, secret: Array[Char]): Unit = MailException.raise(MailError.Unsupported("secret-tool"))
      def remove(key: String): Unit                     = MailException.raise(MailError.Unsupported("secret-tool"))
    val log    = MemoryLog()
    val store  = KeptSecrets(Refusing, log)
    val secret = "geheim".toCharArray
    assert(store.load("a").isEmpty)
    store.store("a", secret)
    java.util.Arrays.fill(secret, '\u0000')
    assert(store.load("a").map(String(_)).contains("geheim"))
    store.remove("a")
    assert(store.load("a").isEmpty)
    assert(!log.lines.mkString.contains("geheim"))
  }

  test("Linux: a notification, its click, taking it back, and the number on the icon over the session bus") {
    val bus      = FakeBus()
    val notifier = LinuxNotifier(JvmTasks(), MemoryLog(), () => SessionBus.connect(Some(s"unix:path=${bus.path}"), None))
    try
      val clicked = CountDownLatch(1)
      notifier.show(Notification("Bob", "1 < 2 & <b>"), () => clicked.countDown())
      assert(bus.next("Hello").body.isEmpty)
      assert(bus.next("AddMatch").body == Seq("type='signal',interface='org.freedesktop.Notifications'"))
      val shown = bus.next("Notify").body
      assert(shown.take(6) == Seq("JMail", 0, "jmail", "Bob", "1 &lt; 2 &amp; &lt;b&gt;", Seq("default", "JMail")))
      notifier.unread(3)
      val number = bus.next("Update")
      assert(number.interface.contains("com.canonical.Unity.LauncherEntry"))
      assert(number.body.head == "application://jmail.desktop")
      assert(number.body(1) == Seq(Seq("count", SessionBus.Variant("x", 3L)), Seq("count-visible", SessionBus.Variant("b", true))))

      bus.signal("ActionInvoked", "us", 41, "default") // of another program
      assert(!clicked.await(300, TimeUnit.MILLISECONDS))
      bus.signal("ActionInvoked", "us", FakeBus.Id, "default")
      assert(clicked.await(5, TimeUnit.SECONDS))

      notifier.show(Notification("Bob", "zwei"), () => ())
      assert(bus.next("Notify").body(1) == 0, "a clicked notification is gone, nothing to replace")
      notifier.show(Notification("Bob", "drei"), () => ())
      assert(bus.next("Notify").body(1) == FakeBus.Id)
      notifier.withdraw()
      assert(bus.next("CloseNotification").body == Seq(FakeBus.Id))
      notifier.unread(0)
      assert(bus.next("Update").body(1).toString.contains("false"))
    finally bus.close()
  }

  test("Linux: without a session bus nothing shows and nothing fails") {
    val log      = MemoryLog()
    val notifier = LinuxNotifier(JvmTasks(), log, () => None)
    notifier.show(Notification("a", "b"), () => ())
    notifier.withdraw()
    notifier.unread(1)
    val end = System.nanoTime() + 5_000_000_000L
    while log.lines.isEmpty && System.nanoTime() < end do Thread.sleep(10)
    assert(log.lines.mkString.contains("no session bus"))
  }

/** The session bus and the notification service in one, on a socket of their own: every call is kept and answered. */
private final class FakeBus extends AutoCloseable:
  val path: Path       = Files.createTempDirectory("jm").resolve("bus")
  private val server   = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
  private val messages = LinkedBlockingQueue[FakeBus.Heard]()
  @volatile private var channel: SocketChannel = null
  server.bind(UnixDomainSocketAddress.of(path))
  private val _ = Thread.ofPlatform().daemon(true).start(() => serve())

  def next(member: String): FakeBus.Heard =
    val message = messages.poll(5, TimeUnit.SECONDS)
    assert(message != null, s"no $member arrives")
    assert(message.member.contains(member), message)
    message

  def signal(member: String, signature: String, values: Any*): Unit =
    write(SessionBus.message(SessionBus.Signal, 99, None, "/org/freedesktop/Notifications", LinuxNotifier.Service, member, signature,
      values, expectReply = false))

  def close(): Unit =
    if channel != null then channel.close()
    server.close()
    val _ = Files.deleteIfExists(path)

  private def serve(): Unit =
    try
      channel = server.accept()
      while line().stripPrefix("\u0000") != "BEGIN" do write("OK 1234\r\n".getBytes(UTF_8))
      while true do
        val fixed  = read(16)
        val rest   = read(SessionBus.padded(fixed.getInt(12), 8) + fixed.getInt(4))
        val whole  = ByteBuffer.allocate(16 + rest.capacity()).order(ByteOrder.LITTLE_ENDIAN)
        val _      = whole.put(fixed).put(rest).flip()
        val m      = SessionBus.Unmarshaller(whole).message()
        messages.put(FakeBus.Heard(m.interface, m.member, m.body))
        if fixed.get(1) == SessionBus.MethodCall then
          m.member.getOrElse("") match
            case "Hello"  => reply(fixed.getInt(8), "s", ":1.42")
            case "Notify" => reply(fixed.getInt(8), "u", FakeBus.Id)
            case _        => reply(fixed.getInt(8), "")
    catch case _: java.io.IOException => ()

  private def reply(serial: Int, signature: String, values: Any*): Unit =
    val body = SessionBus.Marshaller()
    body.values(signature, values)
    val header = SessionBus.Marshaller()
    Seq[Byte]('l'.toByte, SessionBus.MethodReturn.toByte, 1, 1).foreach(header.byte)
    header.uint32(body.size)
    header.uint32(1000 + serial)
    val fields = Seq(Seq(5.toByte, SessionBus.Variant("u", serial))) ++
      Option.when(signature.nonEmpty)(Seq(8.toByte, SessionBus.Variant("g", signature)))
    header.value("a(yv)", fields)
    header.align(8)
    write(header.bytes ++ body.bytes)

  private def write(bytes: Array[Byte]): Unit =
    val buffer = ByteBuffer.wrap(bytes)
    channel.synchronized(while buffer.hasRemaining do channel.write(buffer))

  private def read(length: Int): ByteBuffer =
    val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
    while buffer.hasRemaining do if channel.read(buffer) < 0 then throw java.io.EOFException()
    buffer.flip()

  private def line(): String =
    val out = StringBuilder()
    while !out.endsWith("\r\n") do out.append((read(1).get(0) & 0xff).toChar)
    out.dropRight(2).toString

private object FakeBus:
  final val Id = 7
  final case class Heard(interface: Option[String], member: Option[String], body: Seq[Any])
