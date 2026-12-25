package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.Cancel
import com.anjunar.jmail.spi.testkit.{ManualAppThread, ManualTasks, MemoryLog}
import com.anjunar.scalaee.json.Json
import org.scalatest.funsuite.AnyFunSuite

import scala.collection.mutable

class BrowserHostSpec extends AnyFunSuite:
  import BrowserHostSpec.*

  test("hello gets a welcome; views opened before it are made then, with place and document") {
    val f = Fixture()
    val view = f.host.open(BrowserProfile.Mail, 0x1234, Bounds(1, 2, 300, 200), Recorder())
    view.load("jmail-msg://m1/doc/1")
    f.host.start()
    assert(f.launcher.launches == 1 && f.host.state == HostState.Starting)
    assert(f.launcher.messages.isEmpty)
    f.launcher.say("type" -> Json.Str("hello"), "protocol" -> Json.Num(2), "oldest" -> Json.Num(1),
      "chromium" -> Json.Str("158.0"), "sandbox" -> Json.Bool(true))
    val sent = f.launcher.messages
    assert(sent.map(typeOf) == Seq("welcome", "createBrowser", "loadDocument"))
    assert(sent(0).get("protocol").contains(Json.Num(1)))
    assert(sent(1).get("profile").contains(Json.Str("mail")) && sent(1).get("parent").contains(Json.Num(0x1234)))
    assert(sent(1).get("width").contains(Json.Num(300)) && sent(1).get("height").contains(Json.Num(200)))
    assert(sent(2).get("url").contains(Json.Str("jmail-msg://m1/doc/1")))
    assert(f.host.state == HostState.Running("158.0", true))
    view.setBounds(Bounds(0, 0, 10, 10))
    assert(typeOf(f.launcher.messages.last) == "setBounds")
  }

  test("resource questions are answered on a worker: bytes in pieces, network, no") {
    val f = Fixture()
    val big = Array.tabulate[Byte](BrowserHost.Chunk * 2 + 5)(_.toByte)
    val view = f.host.open(BrowserProfile.Mail, 0, Bounds(0, 0, 1, 1), new Recorder:
      override def resource(request: ResourceRequest, cancel: Cancel): ResourceAnswer =
        seen += request
        request.url match
          case "jmail-msg://m1/doc/1"    => ResourceAnswer.Serve(200, "text/html", Seq("Content-Security-Policy" -> "default-src 'none'"), "<p>hi".getBytes)
          case "jmail-msg://m1/cid/big"  => ResourceAnswer.Serve(200, "image/png", Nil, big)
          case "https://example.org/a.png" => ResourceAnswer.Network
          case "jmail-msg://m1/boom"     => throw IllegalStateException("boom")
          case _                         => ResourceAnswer.Deny)
    f.running()
    f.launcher.clear()
    def ask(id: Int, url: String, browser: Int = view.id) =
      f.launcher.say("type" -> Json.Str("resourceRequest"), "request" -> Json.Num(id), "browser" -> Json.Num(browser),
        "url" -> Json.Str(url), "method" -> Json.Str("GET"), "kind" -> Json.Str("image"))
    ask(1, "jmail-msg://m1/doc/1")
    assert(f.launcher.sent.isEmpty, "nothing is answered on the reader thread")
    f.tasks.runWorkers()
    val doc = f.launcher.sent.toVector
    assert(doc.map(_.kind) == Seq(FrameKind.Message, FrameKind.Data, FrameKind.End))
    val head = doc.head.json.asInstanceOf[Json.Obj]
    assert(typeOf(head) == "resourceResponse" && head.get("request").contains(Json.Num(1)))
    assert(head.get("mimeType").contains(Json.Str("text/html")))
    assert(head.get("headers").contains(Json.Obj("Content-Security-Policy" -> Json.Str("default-src 'none'"))))
    assert(doc(1).id == 1 && String(doc(1).payload) == "<p>hi")

    f.launcher.clear()
    ask(2, "jmail-msg://m1/cid/big")
    f.tasks.runWorkers()
    val image = f.launcher.sent.toVector
    assert(image.count(_.kind == FrameKind.Data) == 3 && image.last.kind == FrameKind.End)
    assert(image.filter(_.kind == FrameKind.Data).flatMap(_.payload.toVector).toArray.sameElements(big))

    f.launcher.clear()
    ask(3, "https://example.org/a.png")
    ask(4, "https://tracker.example/p.gif")
    ask(5, "jmail-msg://m1/boom")
    ask(6, "jmail-msg://m1/doc/1", browser = 99)
    f.tasks.runWorkers()
    val answers = f.launcher.messages.map(m => (typeOf(m), m.get("request")))
    assert(answers.contains(("resourceResponse", Some(Json.Num(3)))))
    assert(f.launcher.messages.find(_.get("request").contains(Json.Num(3))).exists(_.get("network").contains(Json.Bool(true))))
    assert(answers.contains(("resourceDenied", Some(Json.Num(4)))))
    assert(answers.contains(("resourceDenied", Some(Json.Num(5)))), "a failing listener means no")
    assert(answers.contains(("resourceDenied", Some(Json.Num(6)))), "an unknown browser gets no")
    assert(f.log.lines.exists(_._3.contains("IllegalStateException")))

    f.launcher.clear()
    f.launcher.say("type" -> Json.Str("resourceRequest"), "request" -> Json.Num(1.5), "browser" -> Json.Num(view.id),
      "url" -> Json.Str("jmail-msg://m1/doc/1"))
    f.launcher.say("type" -> Json.Str("resourceRequest"), "request" -> Json.Str("7"))
    f.tasks.runWorkers()
    assert(f.launcher.sent.isEmpty, "malformed questions are passed over")
  }

  test("an abort from the host cancels the question; its answer is not sent") {
    val f = Fixture()
    var token = Option.empty[Cancel]
    val view = f.host.open(BrowserProfile.Mail, 0, Bounds(0, 0, 1, 1), new Recorder:
      override def resource(request: ResourceRequest, cancel: Cancel): ResourceAnswer =
        token = Some(cancel)
        ResourceAnswer.Serve(200, "image/png", Nil, Array[Byte](1)))
    f.running()
    f.launcher.clear()
    f.launcher.say("type" -> Json.Str("resourceRequest"), "request" -> Json.Num(9), "browser" -> Json.Num(view.id),
      "url" -> Json.Str("jmail-msg://m1/cid/x"))
    f.launcher.frame(Frame(FrameKind.Abort, 9, Array.emptyByteArray))
    f.tasks.runWorkers()
    assert(token.exists(_.isCancelled))
    assert(f.launcher.sent.isEmpty)
  }

  test("browser events reach the listener on the app thread") {
    val f = Fixture()
    val r = Recorder()
    val view = f.host.open(BrowserProfile.Mail, 0, Bounds(0, 0, 1, 1), r)
    f.running()
    def say(kind: String, fields: (String, Json)*) =
      f.launcher.say((Seq("type" -> Json.Str(kind), "browser" -> Json.Num(view.id)) ++ fields)*)
    say("created")
    say("loadState", "url" -> Json.Str("jmail-msg://m1/doc/1"), "status" -> Json.Num(200))
    say("loadState", "url" -> Json.Str("jmail-msg://m1/doc/2"), "error" -> Json.Num(-3), "text" -> Json.Str("ERR_ABORTED"))
    say("navigationRequest", "url" -> Json.Str("https://example.org/"), "gesture" -> Json.Bool(true), "newWindow" -> Json.Bool(false))
    say("keyUnhandled", "event" -> Json.Num(2), "code" -> Json.Num(65), "modifiers" -> Json.Num(4))
    say("focusLeft", "forward" -> Json.Bool(true))
    say("mousePressed")
    say("contextMenu", "x" -> Json.Num(12), "y" -> Json.Num(34), "link" -> Json.Str(""), "selection" -> Json.Bool(true))
    say("contextMenu", "x" -> Json.Num(1), "y" -> Json.Num(2), "link" -> Json.Str("https://example.org/"), "selection" -> Json.Str("x"))
    say("renderProcessGone")
    say("somethingNewer", "x" -> Json.Num(1))
    assert(r.events.isEmpty, "not on the reader thread")
    f.app.runAll()
    assert(r.events.toSeq == Seq(
      "created",
      "loaded jmail-msg://m1/doc/1 None",
      "loaded jmail-msg://m1/doc/2 Some(ERR_ABORTED)",
      "navigation https://example.org/ true false",
      "key UnhandledKey(2,65,4)",
      "focus true",
      "pressed",
      "menu PageMenu(12,34,None,true)",
      "menu PageMenu(1,2,Some(https://example.org/),false)",
      "gone"))
    f.launcher.clear()
    view.copy()
    assert(f.launcher.messages.map(typeOf) == Seq("copy"))
  }

  test("a crashed host is started again and the views come back with their document") {
    val f = Fixture()
    val r = Recorder()
    val view = f.host.open(BrowserProfile.Mail, 0x10, Bounds(0, 0, 50, 50), r)
    f.running()
    view.load("jmail-msg://m2/doc/1")
    view.setVisible(false)
    f.launcher.exit(3)
    f.app.runAll()
    assert(r.events.contains("gone"))
    assert(f.host.state == HostState.Failed("exit 3", true))
    f.tasks.advance(BrowserHost.RestartMillis)
    assert(f.launcher.launches == 2)
    f.launcher.clear()
    f.launcher.say("type" -> Json.Str("hello"), "protocol" -> Json.Num(1), "oldest" -> Json.Num(1), "sandbox" -> Json.Bool(true))
    assert(f.launcher.messages.map(typeOf) == Seq("welcome", "createBrowser", "setVisible", "loadDocument"))
    assert(f.launcher.messages.last.get("url").contains(Json.Str("jmail-msg://m2/doc/1")))
  }

  test("restarts slow down and stop after a few failures") {
    val f = Fixture()
    f.host.start()
    for i <- 1 to BrowserHost.MaxRestarts do
      f.launcher.exit(1)
      f.tasks.advance(BrowserHost.RestartMillis * (1L << math.min(i - 1, 5)))
      assert(f.launcher.launches == i + 1, s"restart $i")
    f.launcher.exit(1)
    f.tasks.advance(10 * 60 * 1000L)
    assert(f.launcher.launches == BrowserHost.MaxRestarts + 1)
    assert(f.host.state == HostState.Failed("exit 1", false))
  }

  test("a host of an unknown protocol version is ended and not started again") {
    val f = Fixture()
    f.host.start()
    f.launcher.say("type" -> Json.Str("hello"), "protocol" -> Json.Num(7), "oldest" -> Json.Num(5))
    assert(f.launcher.killed)
    assert(f.launcher.messages.isEmpty)
    f.launcher.exit(1)
    f.tasks.advance(10 * 60 * 1000L)
    assert(f.launcher.launches == 1)
    assert(f.host.state.isInstanceOf[HostState.Failed])
  }

  test("a host that stops answering pings, or never says hello, is ended") {
    val silent = Fixture()
    silent.host.start()
    silent.tasks.advance(BrowserHost.HelloMillis)
    assert(silent.launcher.killed)

    val f = Fixture()
    f.running()
    f.tasks.advance(BrowserHost.PingMillis)
    assert(f.launcher.messages.lastOption.map(typeOf).contains("ping"))
    f.launcher.say("type" -> Json.Str("pong"))
    for _ <- 1 to BrowserHost.MissedPongs do f.tasks.advance(BrowserHost.PingMillis)
    assert(!f.launcher.killed, "a pong resets the count")
    f.tasks.advance(BrowserHost.PingMillis)
    assert(f.launcher.killed)
  }

  test("shutdown ends the host in order and does not start it again") {
    val f = Fixture()
    f.host.open(BrowserProfile.Mail, 0, Bounds(0, 0, 1, 1), Recorder())
    f.running()
    f.host.shutdown() // the scripted host exits when its input closes, as the real one does
    assert(f.launcher.closed && !f.launcher.killed)
    f.tasks.advance(10 * 60 * 1000L)
    assert(f.launcher.launches == 1)
    assert(f.host.state == HostState.Stopped)
  }

  test("shutdown kills a host that does not end when asked") {
    val f = Fixture()
    f.running()
    f.launcher.exitOnClose = false
    f.launcher.exitOnKill = true
    val started = System.nanoTime()
    val quit    = Thread.ofPlatform().start(() => f.host.shutdown())
    quit.join(3 * BrowserHost.ShutdownMillis)
    assert(!quit.isAlive && f.launcher.killed)
    assert(System.nanoTime() - started >= BrowserHost.ShutdownMillis * 1000000L)
  }

object BrowserHostSpec:
  def typeOf(m: Json.Obj): String = m.get("type") match
    case Some(Json.Str(s)) => s
    case _                 => ""

  class Recorder extends BrowserListener:
    val events = mutable.ArrayBuffer[String]()
    val seen   = mutable.ArrayBuffer[ResourceRequest]()
    override def created(): Unit = events += "created"
    override def loaded(url: String, error: Option[String]): Unit = events += s"loaded $url $error"
    override def navigation(url: String, gesture: Boolean, newWindow: Boolean): Unit = events += s"navigation $url $gesture $newWindow"
    override def keyUnhandled(key: UnhandledKey): Unit = events += s"key $key"
    override def focusLeft(forward: Boolean): Unit = events += s"focus $forward"
    override def mousePressed(): Unit = events += "pressed"
    override def contextMenu(menu: PageMenu): Unit = events += s"menu $menu"
    override def rendererGone(): Unit = events += "gone"

  /** A host that says what the test tells it, and records what JMail sends. */
  final class ScriptedLauncher extends HostLauncher:
    var launches = 0
    var closed   = false
    var killed   = false
    /** A well-behaved host exits when its input closes; a hanging one only when killed. */
    var exitOnClose = true
    /** Most tests let the host's exit come when they say; one wants it as soon as the host is killed. */
    var exitOnKill  = false
    val sent     = mutable.ArrayBuffer[Frame]()
    private var onFrame: Frame => Unit = _ => ()
    private var onExit: Int => Unit    = _ => ()

    def launch(frame: Frame => Unit, exit: Int => Unit): HostConnection =
      launches += 1
      closed = false
      killed = false
      onFrame = frame
      onExit = exit
      new HostConnection:
        def send(frames: Seq[Frame]): Unit = sent ++= frames
        def close(): Unit =
          closed = true
          if exitOnClose then onExit(0)
        def kill(): Unit =
          killed = true
          if exitOnKill then onExit(1)

    def frame(f: Frame): Unit            = onFrame(f)
    def say(fields: (String, Json)*): Unit = frame(Frame.message(0, Json.Obj(fields*)))
    def exit(code: Int): Unit            = onExit(code)
    def clear(): Unit                    = sent.clear()
    def messages: Vector[Json.Obj] =
      sent.toVector.filter(_.kind == FrameKind.Message).map(_.json.asInstanceOf[Json.Obj])

  final class Fixture:
    val launcher = ScriptedLauncher()
    val tasks    = ManualTasks()
    val app      = ManualAppThread(onAppThread = false)
    val log      = MemoryLog()
    val host     = BrowserHost(launcher, tasks, app, log, "de")

    def running(): Unit =
      host.start()
      launcher.say("type" -> Json.Str("hello"), "protocol" -> Json.Num(1), "oldest" -> Json.Num(1),
        "chromium" -> Json.Str("158"), "sandbox" -> Json.Bool(true))
