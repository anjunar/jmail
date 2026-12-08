package com.anjunar.jmail.spike.browser

import com.anjunar.jmail.browser.BrowserHostProcess
import com.anjunar.scalaee.json.Json

import javafx.application.{Application, Platform}
import javafx.geometry.{Bounds, Insets}
import javafx.scene.Scene
import javafx.scene.control.{Button, Label, ListView, ToolBar}
import javafx.scene.image.WritableImage
import javafx.scene.input.KeyCode
import javafx.scene.layout.{BorderPane, Pane}
import javafx.scene.robot.Robot
import javafx.stage.Stage

import java.io.File
import java.lang.foreign.*
import java.lang.foreign.ValueLayout.*
import java.nio.charset.StandardCharsets
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}

/** D0.1, Chromium in the JavaFX window (ARCHITECTURE.md 23.1). Throw-away code.
  *
  * Starts jmail-browser.exe (CEF bootstrap with sandbox), puts a browser of the profile `mail` as a child window into
  * the placeholder of a JavaFX stage, follows size and scaling, and runs a scenario: a hostile test mail, a resize, the
  * keyboard path, repeated documents (B-M2), the sandbox page of Chromium in the profile `web`. Every message of the
  * host is logged; screen captures go to target/d01/. With --interactive the window stays open.
  */
object Main:
  def main(args: Array[String]): Unit = Application.launch(classOf[SpikeApp], args*)

final class SpikeApp extends Application:
  private val events     = LinkedBlockingQueue[Json.Obj]()
  private val started    = System.nanoTime()
  private val title      = s"JMail D0.1 ${ProcessHandle.current().pid()}"
  private val log        = ListView[String]()
  private val status     = Label("")
  private val place      = Pane()
  private var stage: Stage = null
  private var hwnd       = 0L
  @volatile private var host: BrowserHostProcess = null
  @volatile private var current = -1
  private val outDir     = File("target/d01")

  private def ms: Long = (System.nanoTime() - started) / 1000000

  def say(line: String): Unit =
    val text = f"$ms%6d ms  $line"
    println(text)
    Platform.runLater(() => { log.getItems.add(text); log.scrollTo(log.getItems.size - 1) })

  override def start(primary: Stage): Unit =
    stage = primary
    place.setStyle("-fx-background-color: #ddd;")
    place.setMinSize(200, 200)
    val bar = ToolBar(
      Button("Testmail").tap(_.setOnAction(_ => createMail(nextId(), testMail))),
      Button("chrome://sandbox").tap(_.setOnAction(_ => createWeb(nextId(), "chrome://sandbox"))),
      Button("Fokus in den Browser").tap(_.setOnAction(_ => send("focus", "browser" -> Json.Num(current)))))
    log.setPrefWidth(420)
    val root = BorderPane(place, bar, log, status, null)
    BorderPane.setMargin(place, Insets(4))
    primary.setTitle(title)
    primary.setScene(Scene(root, 1200, 760))
    primary.setAlwaysOnTop(true) // captures and synthetic input must only ever hit this window
    primary.show()
    primary.toFront()
    hwnd = Win32.findWindow(title)
    say(s"JavaFX window: hwnd=0x${hwnd.toHexString} scale=${primary.getOutputScaleX} dpi=${Win32.dpi(hwnd)}")
    place.layoutBoundsProperty().addListener((_, _, _) => pushBounds())
    place.localToSceneTransformProperty().addListener((_, _, _) => pushBounds())
    primary.outputScaleXProperty().addListener((_, _, _) => pushBounds())

    val exe = File(System.getProperty("jmail.browser.host", "target/native/browser/out/jmail-browser.exe"))
    say(s"starting ${exe.getName}")
    host = BrowserHostProcess.start(exe, m => m match
      case o: Json.Obj =>
        say("host: " + o.render)
        events.put(o)
      case _ => (), code => say(s"host exited with $code"))
    val interactive = getParameters.getRaw.contains("--interactive")
    Thread.ofPlatform().daemon().name("scenario").start(() =>
      try Scenario.run(this, interactive)
      catch
        case e: Throwable =>
          say("scenario failed: " + e)
          e.printStackTrace()
    )

  override def stop(): Unit = if host != null then host.shutdown()

  // --- used by the scenario ------------------------------------------------------------------------------------------

  private var ids = 0
  def nextId(): Int = synchronized { ids += 1; ids }

  def send(kind: String, fields: (String, Json)*): Unit =
    host.send(Json.Obj((("type" -> Json.Str(kind)) +: fields)*))

  /** The placeholder in physical pixels of the window's client area (11.5: position, size and scale). */
  def bounds(): (Int, Int, Int, Int) =
    val s: Bounds = place.localToScene(place.getLayoutBounds)
    val k = stage.getOutputScaleX
    (math.round(s.getMinX * k).toInt, math.round(s.getMinY * k).toInt,
      math.round(s.getWidth * k).toInt, math.round(s.getHeight * k).toInt)

  @volatile var lastBounds = (0, 0, 0, 0)

  private def pushBounds(): Unit =
    if host != null && current > 0 then
      val (x, y, w, h) = bounds()
      lastBounds = (x, y, w, h)
      send("setBounds", "browser" -> Json.Num(current), "x" -> Json.Num(x), "y" -> Json.Num(y), "width" -> Json.Num(w), "height" -> Json.Num(h))

  private def create(id: Int, profile: String, extra: (String, Json)*): Unit =
    if current > 0 then send("closeBrowser", "browser" -> Json.Num(current))
    current = id
    val (x, y, w, h) = bounds()
    send("createBrowser", (Seq("browser" -> Json.Num(id), "profile" -> Json.Str(profile), "parent" -> Json.Num(hwnd),
      "x" -> Json.Num(x), "y" -> Json.Num(y), "width" -> Json.Num(w), "height" -> Json.Num(h)) ++ extra)*)

  def createMail(id: Int, html: String, csp: Boolean = true): Unit =
    create(id, "mail", "html" -> Json.Str(html), "csp" -> Json.Bool(csp))

  def loadDocument(id: Int, html: String): Unit =
    send("loadDocument", "browser" -> Json.Num(id), "html" -> Json.Str(html))
  def createWeb(id: Int, url: String): Unit   = create(id, "web", "url" -> Json.Str(url))

  /** Waits for a host message of a type (and browser), returns it with its arrival time, or None on timeout. */
  def await(kind: String, browser: Int = -1, seconds: Int = 15): Option[Json.Obj] =
    val deadline = System.nanoTime() + seconds * 1000000000L
    var found: Option[Json.Obj] = None
    while found.isEmpty && System.nanoTime() < deadline do
      val m = events.poll(100, TimeUnit.MILLISECONDS)
      if m != null then
        if m.get("type").contains(Json.Str(kind)) &&
          (browser < 0 || m.get("browser").exists { case n: Json.Num => n.lexeme == browser.toString; case _ => false })
        then found = Some(m)
        else skipped.synchronized(skipped += m) // kept for drain(): denials may arrive before the load ends
    found

  private val skipped = scala.collection.mutable.ArrayBuffer[Json.Obj]()

  def drain(): Vector[Json.Obj] =
    val out = java.util.ArrayList[Json.Obj]()
    events.drainTo(out)
    val before = skipped.synchronized { val v = skipped.toVector; skipped.clear(); v }
    before ++ scala.jdk.CollectionConverters.ListHasAsScala(out).asScala.toVector

  def onFx[T](body: => T): T =
    val q = LinkedBlockingQueue[Either[Throwable, T]]()
    Platform.runLater(() => q.put(try Right(body) catch case e: Throwable => Left(e)))
    q.take().fold(throw _, identity)

  /** A screen capture of the whole window, as the user sees it, child window included. */
  def ownsForeground: Boolean = Win32.foreground() == hwnd

  def capture(name: String): Unit = onFx {
    if !ownsForeground then say(s"skipped $name.png: window not in front") else
      val sx = stage.getX; val sy = stage.getY; val w = stage.getWidth; val h = stage.getHeight
      val image = Robot().getScreenCapture(null, sx, sy, w, h, false)
      Png.write(image, File(outDir, name + ".png"))
      say(s"captured $name.png")
  }

  def resize(w: Double, h: Double): Unit = onFx { stage.setWidth(w); stage.setHeight(h) }

  def pressKey(code: KeyCode): Unit = onFx {
    if ownsForeground then
      val r = Robot()
      r.keyPress(code)
      r.keyRelease(code)
    else say("skipped key: window not in front")
  }

  def clickPlace(dx: Double, dy: Double): Unit = onFx {
    if ownsForeground then
      val p = place.localToScreen(dx, dy)
      val r = Robot()
      r.mouseMove(p.getX, p.getY)
      r.mouseClick(javafx.scene.input.MouseButton.PRIMARY)
    else say("skipped click: window not in front")
  }

  def showing: Boolean = stage.isShowing
  def stageSize: (Double, Double, Double) = (stage.getWidth, stage.getHeight, stage.getOutputScaleX)

  def exit(): Unit =Platform.runLater(() => Platform.exit())

  val testMail: String = Scenario.hostileMail

  extension [T](t: T) private def tap(f: T => Unit): T = { f(t); t }

/** FFM downcalls into user32, only for the spike: the real thing is jmail_native (14.2, jmn_window_find). */
object Win32:
  private val linker = Linker.nativeLinker()
  private val user32 = SymbolLookup.libraryLookup("user32", Arena.global())
  private val findW  = linker.downcallHandle(user32.find("FindWindowW").get, FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS))
  private val fgWin  = linker.downcallHandle(user32.find("GetForegroundWindow").get, FunctionDescriptor.of(ADDRESS))
  private val dpiFor = linker.downcallHandle(user32.find("GetDpiForWindow").get, FunctionDescriptor.of(JAVA_INT, ADDRESS))

  def findWindow(title: String): Long =
    val arena = Arena.ofConfined()
    try findW.invokeWithArguments(MemorySegment.NULL, arena.allocateFrom(title, StandardCharsets.UTF_16LE))
      .asInstanceOf[MemorySegment].address()
    finally arena.close()

  def foreground(): Long = fgWin.invokeWithArguments().asInstanceOf[MemorySegment].address()

  def dpi(hwnd: Long): Int = dpiFor.invokeWithArguments(MemorySegment.ofAddress(hwnd)).asInstanceOf[Int]

/** A PNG writer without AWT, so that the Native Image needs no java.desktop: RGBA rows, deflated, with CRC. */
object Png:
  def write(image: WritableImage, file: File): Unit =
    file.getParentFile.mkdirs()
    val w = image.getWidth.toInt; val h = image.getHeight.toInt
    val reader = image.getPixelReader
    val raw = java.io.ByteArrayOutputStream(h * (w * 4 + 1))
    for y <- 0 until h do
      raw.write(0)
      for x <- 0 until w do
        val p = reader.getArgb(x, y)
        raw.write(p >>> 16 & 0xff); raw.write(p >>> 8 & 0xff); raw.write(p & 0xff); raw.write(p >>> 24 & 0xff)
    val zipped = java.io.ByteArrayOutputStream()
    val z      = java.util.zip.DeflaterOutputStream(zipped)
    raw.writeTo(z); z.close()
    val out = java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(file)))
    def chunk(kind: String, data: Array[Byte]): Unit =
      val crc = java.util.zip.CRC32()
      crc.update(kind.getBytes(StandardCharsets.US_ASCII)); crc.update(data)
      out.writeInt(data.length); out.writeBytes(kind); out.write(data); out.writeInt(crc.getValue.toInt)
    out.write(Array[Byte](-119, 80, 78, 71, 13, 10, 26, 10))
    val header = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8.toByte).put(6.toByte).put(0.toByte).put(0.toByte).put(0.toByte)
    chunk("IHDR", header.array())
    chunk("IDAT", zipped.toByteArray)
    chunk("IEND", Array.emptyByteArray)
    out.close()
