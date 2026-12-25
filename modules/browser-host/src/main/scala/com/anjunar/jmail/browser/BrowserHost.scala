package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.Cancel
import com.anjunar.jmail.spi.{AppThread, Log, LogLevel, Tasks}
import com.anjunar.scalaee.json.Json

import java.util.concurrent.{ConcurrentHashMap, CountDownLatch}
import scala.collection.mutable

/** The three profiles of 11.1; they share nothing, not even cookies or cache. */
enum BrowserProfile(val id: String):
  case Mail extends BrowserProfile("mail")
  case App  extends BrowserProfile("app")
  case Web  extends BrowserProfile("web")

/** A place in the client area of the parent window, in physical pixels (11.5). */
final case class Bounds(x: Int, y: Int, width: Int, height: Int)

/** What the host asks before it loads anything (appendix A, `resourceRequest`). `kind`: document, frame, style,
  * image, favicon, font, media or other.
  */
final case class ResourceRequest(url: String, method: String, kind: String)

/** JMail's answer: the bytes, the network (only for a request outside `jmail-msg://`), or no. */
enum ResourceAnswer:
  case Serve(status: Int, mimeType: String, headers: Seq[(String, String)], bytes: Array[Byte])
  case Network
  case Deny

enum HostState:
  case Stopped
  case Starting
  case Running(chromium: String, sandbox: Boolean)
  /** Not running; `retrying` says whether the service starts it again by itself (11.7). */
  case Failed(reason: String, retrying: Boolean)

/** A key the page did not consume (11.5): the host's event type, DOM code and modifiers, for the keymap. */
final case class UnhandledKey(event: Int, code: Int, modifiers: Int)

/** A right click on the page, or the menu key (appendix A): the place in the browser, in units of the view, the link under it
  * and whether text is selected. JMail draws the menu; the host shows none.
  */
final case class PageMenu(x: Int, y: Int, link: Option[String], selection: Boolean)

/** What one browser reports. `resource` runs on a worker and may block; everything else runs on the app thread. */
trait BrowserListener:
  def resource(request: ResourceRequest, cancel: Cancel): ResourceAnswer = ResourceAnswer.Deny
  def created(): Unit                                                  = ()
  def loaded(url: String, error: Option[String]): Unit                 = ()
  /** A navigation the host did not do: in the profile `mail` every one (11.8). */
  def navigation(url: String, gesture: Boolean, newWindow: Boolean): Unit = ()
  def keyUnhandled(key: UnhandledKey): Unit                            = ()
  def focusLeft(forward: Boolean): Unit                                = ()
  /** A mouse button went down on the page; a menu it opens comes after. */
  def mousePressed(): Unit                                             = ()
  def contextMenu(menu: PageMenu): Unit                                = ()
  /** The renderer died, or the whole host; after a restart the view loads again by itself. */
  def rendererGone(): Unit                                             = ()

/** One browser of the host, as JMail wants it: profile, parent, place, visibility, document. The service keeps this
  * wish and sends it again when it starts a new host (11.7), so a view survives a crash of Chromium.
  */
final class BrowserView private[browser] (
    host: BrowserHost,
    val id: Int,
    val profile: BrowserProfile,
    private[browser] val parent: Long,
    private[browser] val listener: BrowserListener):
  private[browser] var bounds: Bounds          = Bounds(0, 0, 1, 1)
  private[browser] var visible: Boolean        = true
  private[browser] var document: Option[String] = None
  private[browser] var open: Boolean           = true

  /** Profile `mail` and `app`: the address of a document, whose bytes the host then asks for. */
  def load(url: String): Unit         = host.update(this)(_.document = Some(url))(Seq(BrowserHost.loadDocument(id, url)))
  def setBounds(b: Bounds): Unit      =
    host.update(this)(_.bounds = b)(Seq(BrowserHost.command("setBounds", id, BrowserHost.boundsFields(b)*)))
  def setVisible(v: Boolean): Unit    =
    host.update(this)(_.visible = v)(Seq(BrowserHost.command("setVisible", id, "visible" -> Json.Bool(v))))
  def focus(): Unit                   = host.update(this)(_ => ())(Seq(BrowserHost.command("focus", id)))
  /** The selected text of the page into the clipboard. */
  def copy(): Unit                    = host.update(this)(_ => ())(Seq(BrowserHost.command("copy", id)))
  def close(): Unit                   = host.close(this)

/** The browser-host service (11.4, 11.7): starts the host, speaks the protocol of appendix A, answers its questions
  * through the listeners of the views, and starts it again when it crashes or stops answering. Messages of the host
  * are foreign input (R-M16): each field is checked, anything unexpected is passed over.
  */
final class BrowserHost(launcher: HostLauncher, tasks: Tasks, appThread: AppThread, log: Log, locale: String):
  import BrowserHost.*

  private val lock      = Object()
  private var current   = Option.empty[Link]
  private var running   = false
  private var stopping  = false
  private var failures  = 0
  private var missed    = 0
  private var nextView  = 0
  private var stateOf: HostState = HostState.Stopped
  private var watchers  = Vector.empty[HostState => Unit]
  private val views     = mutable.LinkedHashMap.empty[Int, BrowserView]
  private val questions = ConcurrentHashMap[Long, Cancel]()

  def state: HostState = lock.synchronized(stateOf)

  /** Called on the app thread with every new state, and at once with the current one. */
  def watch(watcher: HostState => Unit): Unit =
    val now = lock.synchronized { watchers :+= watcher; stateOf }
    appThread.runOrEnqueue(() => watcher(now))

  def start(): Unit =
    val go = lock.synchronized {
      val idle = current.isEmpty && !stopping
      if idle then failures = 0
      idle
    }
    if go then launch()

  /** A new browser; without a parent (0) it gets a hidden window of its own (a warm browser, tests). */
  def open(profile: BrowserProfile, parent: Long, bounds: Bounds, listener: BrowserListener): BrowserView =
    val (view, target) = lock.synchronized {
      nextView += 1
      val v = BrowserView(this, nextView, profile, parent, listener)
      v.bounds = bounds
      views(v.id) = v
      (v, live.map(c => (c, createFrames(v))))
    }
    target.foreach((c, frames) => c.send(frames))
    view

  /** Ends the host in order; the views are gone with it. */
  def shutdown(): Unit =
    val link = lock.synchronized {
      stopping = true
      views.values.foreach(_.open = false)
      views.clear()
      current
    }
    cancelQuestions()
    // Asked to end, the host closes its browsers and exits; JMail waits for it, so that its child windows are gone
    // before the window that holds them and its last word arrives before the container closes (14.7, step 7).
    link.flatMap(l => Option(l.await()).map(l -> _)) match
      case Some((l, c)) =>
        c.close()
        if !l.awaitEnd(ShutdownMillis) then
          log.log(LogLevel.Warn, "browser", "the host did not end when asked")
          c.kill()
          val _ = l.awaitEnd(ShutdownMillis)
      case None => setState(HostState.Stopped)

  // --- views ---------------------------------------------------------------------------------------------------------

  private[browser] def update(view: BrowserView)(change: BrowserView => Unit)(frames: Seq[Frame]): Unit =
    val target = lock.synchronized {
      if !view.open then None
      else
        change(view)
        live
    }
    target.foreach(_.send(frames))

  private[browser] def close(view: BrowserView): Unit =
    val target = lock.synchronized {
      if !view.open then None
      else
        view.open = false
        views.remove(view.id)
        live
    }
    target.foreach(_.send(Seq(command("closeBrowser", view.id))))

  /** The connection, once the host has said hello; under the lock. */
  private def live: Option[HostConnection] = if running then current.flatMap(l => Option(l.conn)) else None

  // --- the host ------------------------------------------------------------------------------------------------------

  private def launch(): Unit =
    setState(HostState.Starting)
    val link = Link()
    lock.synchronized {
      current = Some(link)
      running = false
      missed = 0
    }
    try
      link.set(launcher.launch(f => received(link, f), code => exited(link, code)))
      // No hello in time: the host hangs before its first word.
      schedule(HelloMillis) { () =>
        if lock.synchronized(current.contains(link) && !running) then
          log.log(LogLevel.Warn, "browser", "no hello from the host")
          link.conn.kill()
      }
    catch
      case e: java.io.IOException =>
        link.set(null)
        lost(link, s"start: ${e.getMessage}")

  private def exited(link: Link, code: Int): Unit =
    link.await()
    try
      if lock.synchronized(stopping && current.contains(link)) then
        lock.synchronized { current = None; running = false }
        cancelQuestions()
        setState(HostState.Stopped)
      else lost(link, s"exit $code")
    finally link.ended()

  /** The host is gone without being asked: views report it, and the service tries again, more slowly each time. */
  private def lost(link: Link, reason: String): Unit =
    val (mine, retry, delay, gone) = lock.synchronized {
      if !current.contains(link) then (false, false, 0L, Vector.empty)
      else
        current = None
        running = false
        failures += 1
        (true, failures <= MaxRestarts, RestartMillis * (1L << math.min(failures - 1, 5)), views.values.toVector)
    }
    if mine then
      cancelQuestions()
      log.log(LogLevel.Warn, "browser", s"host lost: $reason")
      gone.foreach(v => appThread.execute(() => v.listener.rendererGone()))
      setState(HostState.Failed(reason, retry))
      if retry then schedule(delay)(() => if lock.synchronized(current.isEmpty && !stopping) then launch())

  /** On the reader thread, in the order the host wrote. */
  private def received(link: Link, frame: Frame): Unit =
    val conn = link.await()
    if conn != null && lock.synchronized(current.contains(link)) then
      frame.kind match
        case FrameKind.Message => BrowserHostProcess.message(frame).foreach(m => message(link, conn, m))
        case FrameKind.Abort   => Option(questions.remove(frame.id)).foreach(_.cancel())
        case _                 => () // the host sends no streams in this version

  private def message(link: Link, conn: HostConnection, m: Json.Obj): Unit =
    str(m, "type").getOrElse("") match
      case "hello"           => hello(link, conn, m)
      case "resourceRequest" => resourceRequest(link, conn, m)
      case "pong"            => lock.synchronized { missed = 0 }
      case "log"             => log.log(LogLevel.Info, "browser", str(m, "text").getOrElse("").take(500))
      case other =>
        for
          id   <- int(m, "browser")
          view <- lock.synchronized(views.get(id))
        do event(view, other, m)

  private def hello(link: Link, conn: HostConnection, m: Json.Obj): Unit =
    val newest = int(m, "protocol").getOrElse(0)
    val oldest = int(m, "oldest").getOrElse(newest)
    val chosen = math.min(newest, Protocol)
    if chosen < OldestProtocol || chosen < oldest then
      // The host from the installer does not fit: starting it again changes nothing (appendix A).
      log.log(LogLevel.Error, "browser", s"host speaks $oldest..$newest, JMail $OldestProtocol..$Protocol")
      lock.synchronized { failures = MaxRestarts }
      conn.kill()
    else
      val chromium = str(m, "chromium").getOrElse("")
      val sandbox  = m.get("sandbox").contains(Json.Bool(true))
      val frames = lock.synchronized {
        running = true
        failures = 0
        Frame.message(0, Json.Obj("type" -> Json.Str("welcome"), "protocol" -> Json.Num(chosen),
          "locale" -> Json.Str(locale))) +: views.values.toVector.flatMap(createFrames)
      }
      conn.send(frames)
      log.log(LogLevel.Info, "browser", s"host running: Chromium $chromium, sandbox $sandbox")
      if !sandbox then log.log(LogLevel.Warn, "browser", "the host runs without sandbox")
      setState(HostState.Running(chromium, sandbox))
      heartbeat(link, conn)

  /** Every few seconds a ping; several without pong and the host counts as hung (11.7). */
  private def heartbeat(link: Link, conn: HostConnection): Unit =
    schedule(PingMillis) { () =>
      val (alive, hung) = lock.synchronized {
        val mine = current.contains(link) && running
        if mine then missed += 1
        (mine, missed > MissedPongs)
      }
      if alive then
        if hung then
          log.log(LogLevel.Warn, "browser", "host does not answer")
          conn.kill()
        else
          conn.send(Seq(Frame.message(0, Json.Obj("type" -> Json.Str("ping")))))
          heartbeat(link, conn)
    }

  private def resourceRequest(link: Link, conn: HostConnection, m: Json.Obj): Unit =
    (int(m, "request"), int(m, "browser"), str(m, "url")) match
      case (Some(request), Some(browser), Some(url)) if request > 0 && url.length <= MaxUrl =>
        val id     = request.toLong
        val method = str(m, "method").getOrElse("GET")
        val kind   = str(m, "kind").getOrElse("other")
        lock.synchronized(views.get(browser)) match
          case None => conn.send(Seq(denied(id)))
          case Some(view) =>
            val cancel = Cancel()
            questions.put(id, cancel)
            tasks.worker("browser-resource", () =>
              val answer =
                try view.listener.resource(ResourceRequest(url, method, kind), cancel)
                catch
                  case e: RuntimeException =>
                    log.log(LogLevel.Warn, "browser", s"resource failed: ${e.getClass.getSimpleName}")
                    ResourceAnswer.Deny
              questions.remove(id)
              if !cancel.isCancelled && lock.synchronized(current.contains(link)) then conn.send(answerFrames(id, answer))
            )
      case (Some(request), _, _) if request > 0 => conn.send(Seq(denied(request.toLong)))
      case _                                    => ()

  private def event(view: BrowserView, kind: String, m: Json.Obj): Unit =
    val l = view.listener
    kind match
      case "created" => appThread.execute(() => l.created())
      case "loadState" =>
        val url   = str(m, "url").getOrElse("")
        val error = int(m, "error").filter(_ != 0).map(code => str(m, "text").filter(_.nonEmpty).getOrElse(s"error $code"))
        appThread.execute(() => l.loaded(url, error))
      case "navigationRequest" =>
        str(m, "url").filter(_.length <= MaxUrl).foreach { url =>
          val gesture   = m.get("gesture").contains(Json.Bool(true))
          val newWindow = m.get("newWindow").contains(Json.Bool(true))
          appThread.execute(() => l.navigation(url, gesture, newWindow))
        }
      case "keyUnhandled" =>
        val key = UnhandledKey(int(m, "event").getOrElse(0), int(m, "code").getOrElse(0), int(m, "modifiers").getOrElse(0))
        appThread.execute(() => l.keyUnhandled(key))
      case "focusLeft"         => appThread.execute(() => l.focusLeft(m.get("forward").contains(Json.Bool(true))))
      case "mousePressed"      => appThread.execute(() => l.mousePressed())
      case "contextMenu" =>
        val menu = PageMenu(int(m, "x").getOrElse(0), int(m, "y").getOrElse(0),
          str(m, "link").filter(u => u.nonEmpty && u.length <= MaxUrl), m.get("selection").contains(Json.Bool(true)))
        appThread.execute(() => l.contextMenu(menu))
      case "renderProcessGone" => appThread.execute(() => l.rendererGone())
      case "permissionRequest" =>
        log.log(LogLevel.Info, "browser", s"permission refused: ${str(m, "origin").getOrElse("").take(200)}")
      case _                   => () // closed, titleChanged and anything newer

  private def cancelQuestions(): Unit =
    questions.values.forEach(_.cancel())
    questions.clear()

  private def setState(s: HostState): Unit =
    val all = lock.synchronized { stateOf = s; watchers }
    appThread.execute(() => all.foreach(_(s)))

  /** The timers check by themselves whether their host is still the current one; none needs cancelling. */
  private def schedule(millis: Long)(work: () => Unit): Unit =
    tasks.schedule("browser-host", millis, work)

/** One start of the host. Frames may arrive before `launch` has returned; their handler waits for the connection. */
private final class Link:
  private val ready = CountDownLatch(1)
  @volatile var conn: HostConnection = null
  def set(c: HostConnection): Unit =
    conn = c
    ready.countDown()
  def await(): HostConnection =
    ready.await()
    conn
  private val gone = CountDownLatch(1)
  /** The process of this start has exited and its exit is handled. */
  def ended(): Unit = gone.countDown()
  def awaitEnd(millis: Long): Boolean = gone.await(millis, java.util.concurrent.TimeUnit.MILLISECONDS)

object BrowserHost:
  final val Protocol       = 1
  final val OldestProtocol = 1
  final val HelloMillis    = 20000L
  final val PingMillis     = 5000L
  final val MissedPongs    = 3
  final val RestartMillis  = 1000L
  final val MaxRestarts    = 5
  /** How long quitting waits for the host to end when asked, and again after killing it. */
  final val ShutdownMillis = 5000L
  final val MaxUrl         = 1 << 16
  /** Bytes per data frame, well below the frame limit of 1 MiB. */
  final val Chunk          = 256 * 1024

  private[browser] def command(kind: String, browser: Int, fields: (String, Json)*): Frame =
    Frame.message(0, Json.Obj((Seq("type" -> Json.Str(kind), "browser" -> Json.Num(browser)) ++ fields)*))

  private[browser] def boundsFields(b: Bounds): Seq[(String, Json)] =
    Seq("x" -> Json.Num(b.x), "y" -> Json.Num(b.y), "width" -> Json.Num(b.width), "height" -> Json.Num(b.height))

  private[browser] def loadDocument(browser: Int, url: String): Frame =
    command("loadDocument", browser, "url" -> Json.Str(url))

  /** Everything the host needs to make the view as it is now. */
  private def createFrames(v: BrowserView): Seq[Frame] =
    val create = command("createBrowser", v.id,
      (Seq("profile" -> Json.Str(v.profile.id), "parent" -> Json.Num(v.parent)) ++ boundsFields(v.bounds))*)
    val visible = if v.visible then Nil else Seq(command("setVisible", v.id, "visible" -> Json.Bool(false)))
    (create +: visible) ++ v.document.map(loadDocument(v.id, _))

  private[browser] def denied(request: Long): Frame =
    Frame.message(0, Json.Obj("type" -> Json.Str("resourceDenied"), "request" -> Json.Num(request)))

  private[browser] def answerFrames(request: Long, answer: ResourceAnswer): Seq[Frame] = answer match
    case ResourceAnswer.Deny => Seq(denied(request))
    case ResourceAnswer.Network =>
      Seq(Frame.message(0, Json.Obj("type" -> Json.Str("resourceResponse"), "request" -> Json.Num(request),
        "network" -> Json.Bool(true))))
    case ResourceAnswer.Serve(status, mimeType, headers, bytes) =>
      val head = Frame.message(0, Json.Obj("type" -> Json.Str("resourceResponse"), "request" -> Json.Num(request),
        "status" -> Json.Num(status), "mimeType" -> Json.Str(mimeType),
        "headers" -> Json.Obj(headers.map((k, v) => k -> (Json.Str(v): Json))*)))
      val data = bytes.grouped(Chunk).map(c => Frame(FrameKind.Data, request, c)).toVector
      (head +: data) :+ Frame(FrameKind.End, request, Array.emptyByteArray)

  private def str(m: Json.Obj, key: String): Option[String] = m.get(key) match
    case Some(Json.Str(s)) => Some(s)
    case _                 => None

  /** An integer field within Int; fractions, huge numbers and anything else count as missing. */
  private def int(m: Json.Obj, key: String): Option[Int] = m.get(key) match
    case Some(n: Json.Num) if n.isIntegerLexeme && n.lexeme.length <= 11 => n.lexeme.toIntOption
    case _                                                                => None
