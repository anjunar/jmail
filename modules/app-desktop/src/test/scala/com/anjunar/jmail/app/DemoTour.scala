package com.anjunar.jmail.app

import java.awt.image.BufferedImage
import java.io.File
import java.lang.foreign.{Arena, FunctionDescriptor, Linker, MemorySegment, SymbolLookup}
import java.lang.foreign.ValueLayout.{ADDRESS, JAVA_INT, JAVA_LONG, JAVA_SHORT}
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}
import javax.imageio.ImageIO

import javafx.application.Platform
import javafx.scene.control.Button
import javafx.scene.control.{ContextMenu, ListView, MenuItem}
import javafx.scene.input.ContextMenuEvent
import javafx.stage.{Stage, Window}

import com.anjunar.jmail.browser.HostState
import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.presentation.FolderRow
import com.anjunar.jmail.ui.desktop.NativeWindow

/** The trial run as a script: the demo window goes through a normal day and is captured after each step into
  * `target/demo/`. A capture is `PrintWindow` of JMail's own window: Windows renders that window's content, the
  * browser's child window included, and never pixels of the screen, so nothing of another window can appear and the
  * window need not be in front. The tour drives the view models as a click would.
  */
final class DemoTour(started: Started, out: File):
  private val stage     = started.stage
  private val workspace = started.workspace
  @volatile private var hostState: HostState = HostState.Stopped
  private var lines  = Vector.empty[String]
  private var window = 0L

  def run(onlyMenus: Boolean = false): Unit =
    try
      started.host.watch(s => hostState = s)
      def without = hostState match { case HostState.Failed(_, retry) => !retry; case _ => false }
      waitFor("browser host running, or given up", 45)(hostState.isInstanceOf[HostState.Running] || without)
      say(s"host: $hostState")
      window = onFx(NativeWindow.handle(stage))
      onFx(workspace.settings.general.get.locale.set("de")) // the tour presses buttons by their German names
      theme("light")
      waitFor("inbox listed", 30)(onFx(workspace.messages.rows.size > 0 && !workspace.messages.loading.get))
      // -Djmail.browser.host=<nothing>: a JMail without a browser shows the text of the messages, and that is the tour
      if without then textOnly() else if onlyMenus then menus() else everything()
      say("tour done")
    catch case e: Throwable => say(s"tour failed: $e")
    finally
      java.nio.file.Files.writeString(File(out, "tour.txt").toPath, lines.mkString("", "\n", "\n"))
      pause(500)
      Platform.runLater(() => Platform.exit())

  /** The first message of a start, opened as soon as the list shows, before the browser host is up; then another one and
    * the first again, which must look the same.
    */
  def first(): Unit =
    try
      started.host.watch(s => hostState = s)
      waitFor("window", 30) { window = onFx(NativeWindow.handle(stage)); window != 0 }
      waitFor("inbox listed", 30, 5)(onFx(workspace.messages.rows.size > 0))
      say(s"host when the first message opens: $hostState")
      open("Quartalsbericht mit Grafik")
      waitFor("browser host running", 45)(hostState.isInstanceOf[HostState.Running])
      pause(3000)
      capture("40-first-message")
      // Every renderer dies, as Windows ends them when memory is short: the page comes again by itself.
      val renderers = ProcessHandle.current().descendants().toList.toArray.toVector.collect { case p: ProcessHandle => p }
        .filter(p => DemoTour.commandLine(p.pid).contains("--type=renderer"))
      renderers.foreach(_.destroyForcibly())
      say(s"renderers ended: ${renderers.size}")
      pause(4000)
      capture("41-after-renderer-gone")
      open("Re: Wie geht's?")
      open("Quartalsbericht mit Grafik")
      capture("42-first-message-again")
      say("tour done")
    catch case e: Throwable => say(s"tour failed: $e")
    finally
      java.nio.file.Files.writeString(File(out, "first.txt").toPath, lines.mkString("", "\n", "\n"))
      Platform.runLater(() => Platform.exit())

  private def textOnly(): Unit =
    for look <- Seq("light", "dark") do
      theme(look)
      open("Quartalsbericht mit Grafik")
      capture(s"30-text-of-html-$look")
      open("Re: Wie geht's?")
      capture(s"31-text-of-plain-$look")

  private def everything(): Unit =
    say(s"inbox: ${onFx(workspace.messages.rows.size)} rows, more=${onFx(workspace.messages.more.get)}")
    pause(1500)
    capture("01-inbox")

    open("Quartalsbericht mit Grafik")
    capture("02-html-cid-image-attachment")

    // the header of JMail's own at the edges of the screen, the browser under it
    onFx(stage.setMaximized(true))
    pause(1500)
    say(s"maximised: ${onFx(s"${stage.getX} ${stage.getY} ${stage.getWidth}x${stage.getHeight}")}, screen ${javafx.stage.Screen.getPrimary.getVisualBounds}")
    capture("02-maximised")
    onFx(stage.setMaximized(false))
    pause(1500)
    capture("02-restored")

    open("Neuigkeiten im Dezember")
    say(s"remote blocked: ${onFx(workspace.reader.remoteBlocked.get)}")
    capture("03-external-images-blocked")
    onFx(workspace.reader.showRemoteOnce())
    pause(2000)
    say(s"remote blocked after release: ${onFx(workspace.reader.remoteBlocked.get)}")
    capture("04-external-images-once")

    // once is over with the next message; a trusted sender stays
    open("Re: Wie geht's?")
    open("Neuigkeiten im Dezember")
    say(s"remote blocked when opened again: ${onFx(workspace.reader.remoteBlocked.get)}")
    onFx(press("Absender vertrauen"))
    pause(1500)
    say(s"remote blocked after trust: ${onFx(workspace.reader.remoteBlocked.get)}")
    capture("04-external-images-trusted")
    open("Re: Wie geht's?")
    open("Neuigkeiten im Dezember")
    say(s"remote blocked from a trusted sender: ${onFx(workspace.reader.remoteBlocked.get)}")

    open("Bitte Konto bestätigen")
    capture("05-script-form-frame-inert")

    open("Re: Wie geht's?")
    capture("06-plain-flowed-quote")

    val before = onFx(workspace.messages.rows.size)
    onFx(workspace.messages.loadMore())
    waitFor("older messages", 20)(onFx(!workspace.messages.loading.get && workspace.messages.rows.size > before))
    say(s"after load more: ${onFx(workspace.messages.rows.size)} rows, more=${onFx(workspace.messages.more.get)}")

    onFx {
      workspace.folders.rows.snapshot.collectFirst { case f: FolderRow.Folder if f.name == "Archiv" => f }
        .foreach(workspace.folders.toggle)
    }
    pause(300)
    onFx {
      workspace.folders.rows.snapshot.collectFirst { case f: FolderRow.Folder if f.name == "2025" => f }
        .foreach(workspace.folders.select)
    }
    waitFor("archive listed", 20)(onFx(workspace.messages.rows.size > 0 && !workspace.messages.loading.get))
    pause(800)
    capture("07-archive-subfolder")
    say(s"folders: ${onFx(workspace.folders.rows.snapshot.map(rowText).mkString(" | "))}")

    // the dark theme (DESIGN.md): the same window in graphite, text mail dark, HTML mail dimmed paper
    theme("dark")
    capture("08-dark-archive")
    folder(FolderRole.Inbox)
    open("Re: Wie geht's?")
    capture("09-dark-plain")
    open("Quartalsbericht mit Grafik")
    capture("10-dark-html-dimmed")
    theme("light")

    // a draft of another program, written on in the composer (11.9)
    folder(FolderRole.Drafts)
    open("Re: Angebot")
    capture("11-draft")
    for look <- Seq("light", "dark") do
      theme(look)
      onFx(press("Bearbeiten"))
      waitFor("composer", 20)(onFx(composer.isDefined))
      pause(1500)
      val shown = onFx(composer.get)
      capture(s"12-draft-in-composer-$look", onFx(NativeWindow.handle(shown)))
      onFx(shown.close())
    theme("light")

    // a long conversation: folded, unfolded (the store knows the sent messages once their folder was open)
    folder(FolderRole.Sent)
    folder(FolderRole.Inbox)
    open("Anfrage zum Vertrag")
    say(s"conversation: ${onFx(workspace.reader.conversation.size)} messages")
    require(onFx(workspace.reader.conversation.size) == 22, "the conversation is not together")
    capture("17-conversation-folded")
    onFx(press("Alle 22 Nachrichten anzeigen"))
    pause(800)
    capture("18-conversation-unfolded")
    theme("dark")
    capture("18-conversation-unfolded-dark")
    onFx(press("Weniger anzeigen"))
    theme("light")

    menus()

    // a forged sender, and the source of the message
    open("Ihr Konto wurde eingeschränkt")
    say(s"doubts: ${onFx(workspace.inspect.doubts.get)}")
    for look <- Seq("light", "dark") do
      theme(look)
      capture(s"21-forged-sender-$look")
      onFx(press("Quelltext anzeigen"))
      waitFor("source", 20)(onFx(composer.isDefined))
      pause(800)
      val shown = onFx(composer.get)
      capture(s"22-source-$look", onFx(NativeWindow.handle(shown)))
      onFx(shown.close())
    theme("light")

    // the accounts: the list, the form, the question before one goes
    onFx(workspace.addAccount(com.anjunar.jmail.presentation.AccountForm("Arbeit", "ada@work.example", "imap.work.example", 993,
      com.anjunar.jmail.state.Security.Implicit, "ada", "falsch".toCharArray)))
    waitFor("the login of the second account", 20)(onFx(dialogs.nonEmpty))
    onFx(dialogs.last.close())
    for look <- Seq("light", "dark") do
      theme(look)
      Platform.runLater(() => menu("Konten verwalten …"))
      waitFor("accounts", 20)(onFx(dialogs.size == 1))
      pause(800)
      capture(s"13-accounts-$look", onFx(NativeWindow.handle(dialogs.last)))
      for (button, name) <- Seq("Bearbeiten …" -> "14-account-form", "Entfernen …" -> "15-account-remove") do
        Platform.runLater(() => pressIn(dialogs.last, button))
        waitFor(button, 20)(onFx(dialogs.size == 2))
        pause(800)
        capture(s"$name-$look", onFx(NativeWindow.handle(dialogs.last)))
        onFx(dialogs.last.close())
        waitFor(s"$button closed", 20)(onFx(dialogs.size == 1))
      onFx(dialogs.last.close())
      waitFor("accounts closed", 20)(onFx(dialogs.isEmpty))
    theme("light")
    onFx(workspace.accountsModel.remove("a2"))

    // the trusted senders: the list, and one more
    onFx(workspace.trustedSenders.add("shop@example.org, verein@example.org"))
    for look <- Seq("light", "dark") do
      theme(look)
      Platform.runLater(() => menu("Vertraute Adressen …"))
      waitFor("trusted senders", 20)(onFx(dialogs.size == 1))
      pause(800)
      capture(s"19-trusted-senders-$look", onFx(NativeWindow.handle(dialogs.last)))
      onFx(dialogs.last.close())
      waitFor("trusted senders closed", 20)(onFx(dialogs.isEmpty))
    theme("light")
    pause(1500)
    say(s"after removing: ${onFx(workspace.folders.rows.snapshot.map(rowText).mkString(" | "))}")
    capture("16-account-removed")

    // another language, at once
    for code <- Seq("en", "pl", "ja", "de") do
      onFx(workspace.settings.general.get.locale.set(code))
      pause(800)
      capture(s"23-language-$code")
    pause(1500)
    val config = java.nio.file.Files.readString(
      java.nio.file.Path.of(System.getProperty(com.anjunar.jmail.platform.desktop.DesktopLocations.ProfileProperty), "config.json"))
    say(s"the language is saved at once: ${config.linesIterator.find(_.contains("\"locale\"")).map(_.trim)}")

  /** The menus on messages: on a row of the list, on a line of the conversation, on the text in the browser. */
  private def menus(): Unit =
    // without an outgoing server an answer would ask for one first
    onFx(workspace.setOutgoing("a1", com.anjunar.jmail.state.ServerSettings("smtp.example.org", 465, com.anjunar.jmail.state.Security.Implicit)))
    pause(1500)
    folder(FolderRole.Sent)
    folder(FolderRole.Inbox)
    open("Anfrage zum Vertrag")
    for look <- Seq("light", "dark") do
      theme(look)
      onFx(ask(stage.getScene.getRoot.lookup(".messages .list-cell:selected")))
      popup(s"24-menu-list-$look")
      onFx(ask(stage.getScene.getRoot.lookup(".thread-item")))
      popup(s"25-menu-conversation-$look")
    theme("light")
    open("Neuigkeiten im Dezember")
    val page = DemoTour.pageWindow(window)
    say(s"the page's window: ${page != 0}")
    // in the browser's window, by messages to it alone: the mouse of the desktop is not moved
    for y <- 20 to 260 by 20 if !onFx(shownMenu.exists(texts(_).contains("Link kopieren"))) do
      onFx(shownMenu.foreach(_.hide()))
      DemoTour.rightClick(page, 60, y)
      pause(500)
    popup("26-menu-link")
    DemoTour.doubleClick(page, 60, 60)
    pause(400)
    DemoTour.rightClick(page, 60, 60)
    pause(700)
    popup("27-menu-selection")
    // a click into the page closes the menu
    DemoTour.rightClick(page, 60, 60)
    pause(700)
    val before = onFx(shownMenu.isDefined)
    DemoTour.click(page, 200, 200)
    pause(700)
    say(s"menu open: $before, after a click into the page: ${onFx(shownMenu.isDefined)}")
    onFx(shownMenu.foreach(_.hide()))
    // answering from the conversation opens the message and then the composer
    open("Anfrage zum Vertrag")
    onFx(ask(stage.getScene.getRoot.lookup(".thread-item")))
    onFx(choose("Antworten"))
    waitFor("the answer", 20)(onFx(composer.isDefined))
    pause(1500)
    capture("28-answer-from-conversation", onFx(NativeWindow.handle(composer.get)))
    onFx(composer.foreach(_.close()))
    open("Anfrage zum Vertrag")
    onFx(ask(stage.getScene.getRoot.lookup(".messages .list-cell:selected")))
    onFx(choose("Markierung hinzufügen"))
    pause(800)
    say(s"flagged: ${onFx(workspace.commands.openMessage.map(_.flagged))}")
    capture("29-flagged-by-menu")

  private def ask(on: javafx.scene.Node): Unit =
    val at = on.localToScreen(40, 12)
    on.fireEvent(ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 40, 12, at.getX, at.getY, false, null))

  private def shownMenu: Option[ContextMenu] =
    Window.getWindows.toArray.collectFirst { case m: ContextMenu if m.isShowing => m }

  private def texts(menu: ContextMenu): Vector[String] =
    menu.getItems.toArray.toVector.collect { case i: MenuItem => Option(i.getText).getOrElse("-") }

  private def choose(text: String): Unit =
    shownMenu.foreach { m =>
      m.getItems.toArray.collectFirst { case i: MenuItem if i.getText == text => i }.foreach(_.fire())
      m.hide()
    }

  /** Draws the open menu itself, in JavaFX: it is a window of its own. */
  private def popup(name: String): Unit =
    pause(500)
    onFx(shownMenu.map { m =>
      val shot  = m.getScene.snapshot(null)
      val (w, h) = (shot.getWidth.toInt, shot.getHeight.toInt)
      val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
      for x <- 0 until w; y <- 0 until h do image.setRGB(x, y, shot.getPixelReader.getArgb(x, y))
      ImageIO.write(image, "png", File(out, s"$name.png"))
      val words = texts(m).mkString(" | ")
      m.hide()
      words
    }) match
      case Some(words) => say(s"$name: $words")
      case None        => say(s"$name: no menu")

  private def theme(value: String): Unit =
    onFx(workspace.settings.general.get.theme.set(value))
    pause(1200)
    say(s"theme: $value")

  private def rowText(row: FolderRow): String = row match
    case a: FolderRow.Account => s"[${a.name}: ${a.status}]"
    case f: FolderRow.Folder  => ("  " * f.depth) + f.name + (if f.selectable then "" else " (x)")

  private def press(text: String): Unit =
    stage.getScene.getRoot.lookupAll(".button").toArray.collectFirst { case b: Button if b.getText == text && b.isVisible => b }
      .foreach(_.fire())

  private def folder(role: FolderRole): Unit =
    onFx(workspace.folders.rows.snapshot.collectFirst { case f: FolderRow.Folder if f.role == role => f }.foreach(workspace.folders.select))
    waitFor(s"$role listed", 20)(onFx(workspace.messages.rows.size > 0 && !workspace.messages.loading.get))

  private def composer: Option[Stage] =
    Window.getWindows.toArray.collectFirst { case s: Stage if (s ne stage) && s.isShowing && s.getOwner == stage => s }

  /** The open dialogs, the one opened last at the end. */
  private def dialogs: Vector[Stage] =
    Window.getWindows.toArray.toVector.collect { case s: Stage if (s ne stage) && s.isShowing && s.getScene.getRoot.isInstanceOf[javafx.scene.control.DialogPane] => s }

  private def pressIn(of: Stage, text: String): Unit =
    of.getScene.getRoot.lookupAll(".button").toArray.collectFirst { case b: Button if b.getText == text => b }.foreach(_.fire())

  private def menu(text: String): Unit =
    stage.getScene.getRoot.lookup(".menu-bar") match
      case bar: javafx.scene.control.MenuBar =>
        bar.getMenus.toArray.collect { case m: javafx.scene.control.Menu => m }.flatMap(_.getItems.toArray)
          .collectFirst { case i: javafx.scene.control.MenuItem if i.getText == text => i }.foreach(_.fire())
      case _ => ()

  private def open(subject: String): Unit =
    val row = onFx(workspace.messages.rows.snapshot.find(_.subject == subject))
    row match
      case None => say(s"not in the list: $subject")
      case Some(r) =>
        onFx(workspace.messages.open(r))
        waitFor(s"reader: $subject", 20)(onFx(workspace.reader.header.get.exists(_.subject == subject) && !workspace.reader.loading.get))
        pause(1800)
        say(s"opened: $subject (error ${onFx(workspace.reader.error.get)})")

  private def capture(name: String, of: Long = window): Unit =
    if of == 0 then say(s"skipped $name: no window handle")
    else
      DemoTour.printWindow(of) match
        case None    => say(s"skipped $name: PrintWindow failed")
        case Some(i) =>
          ImageIO.write(i, "png", File(out, s"$name.png"))
          say(s"captured $name (${i.getWidth}x${i.getHeight})")

  private def waitFor(what: String, seconds: Int, step: Long = 200)(condition: => Boolean): Unit =
    val end = System.nanoTime() + seconds * 1000000000L
    while !condition do
      if System.nanoTime() > end then throw IllegalStateException(s"timed out: $what")
      pause(step)

  private def pause(millis: Long): Unit = Thread.sleep(millis)

  private def say(line: String): Unit =
    System.out.println("tour: " + line)
    lines :+= line

  private def onFx[T](body: => T): T =
    val q = LinkedBlockingQueue[Either[Throwable, T]]()
    Platform.runLater(() => q.put(try Right(body) catch case e: Throwable => Left(e)))
    Option(q.poll(30, TimeUnit.SECONDS)).getOrElse(Left(IllegalStateException("app thread busy"))).fold(throw _, identity)

object DemoTour:
  private val linker = Linker.nativeLinker()
  private val user32 = SymbolLookup.libraryLookup("user32", Arena.global())
  private val gdi32  = SymbolLookup.libraryLookup("gdi32", Arena.global())

  private def call(library: SymbolLookup, name: String, descriptor: FunctionDescriptor) =
    linker.downcallHandle(library.find(name).get, descriptor)

  private val getClientRect = call(user32, "GetClientRect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS))
  private val getDC         = call(user32, "GetDC", FunctionDescriptor.of(ADDRESS, ADDRESS))
  private val releaseDC     = call(user32, "ReleaseDC", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS))
  private val printWindowW  = call(user32, "PrintWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT))
  private val createDC      = call(gdi32, "CreateCompatibleDC", FunctionDescriptor.of(ADDRESS, ADDRESS))
  private val createBitmap  = call(gdi32, "CreateCompatibleBitmap", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT))
  private val selectObject  = call(gdi32, "SelectObject", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS))
  private val getDIBits     =
    call(gdi32, "GetDIBits", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT))
  private val deleteObject  = call(gdi32, "DeleteObject", FunctionDescriptor.of(JAVA_INT, ADDRESS))
  private val deleteDC      = call(gdi32, "DeleteDC", FunctionDescriptor.of(JAVA_INT, ADDRESS))

  private val findWindowEx = call(user32, "FindWindowExW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS))
  private val className    = call(user32, "GetClassNameW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT))
  private val postMessage  = call(user32, "PostMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG))

  /** Chromium's window for the page inside JMail's window, 0 without one. */
  def pageWindow(parent: Long): Long =
    val arena = Arena.ofConfined()
    try
      val name  = arena.allocate(512)
      def walk(of: Long): Long =
        var child = 0L
        var found = 0L
        while
          child = findWindowEx.invokeWithArguments(MemorySegment.ofAddress(of), MemorySegment.ofAddress(child), MemorySegment.NULL,
            MemorySegment.NULL).asInstanceOf[MemorySegment].address
          child != 0 && found == 0
        do
          val _ = className.invokeWithArguments(MemorySegment.ofAddress(child), name, Integer.valueOf(256))
          found = if name.getString(0, java.nio.charset.StandardCharsets.UTF_16LE) == "Chrome_RenderWidgetHostHWND" then child else walk(child)
        found
      walk(parent)
    finally arena.close()

  private def mouse(page: Long, message: Int, buttons: Long, x: Int, y: Int): Unit =
    val _ = postMessage.invokeWithArguments(MemorySegment.ofAddress(page), Integer.valueOf(message), java.lang.Long.valueOf(buttons),
      java.lang.Long.valueOf((y.toLong << 16) | x))

  def click(page: Long, x: Int, y: Int): Unit =
    mouse(page, 0x200, 0, x, y)
    mouse(page, 0x201, 1, x, y)
    mouse(page, 0x202, 0, x, y)
  def doubleClick(page: Long, x: Int, y: Int): Unit =
    click(page, x, y)
    mouse(page, 0x203, 1, x, y)
    mouse(page, 0x202, 0, x, y)
  def rightClick(page: Long, x: Int, y: Int): Unit =
    mouse(page, 0x200, 0, x, y)
    mouse(page, 0x204, 2, x, y)
    mouse(page, 0x205, 0, x, y)

  /** What Windows says a process was started with; Java does not tell it there. */
  private def commandLine(pid: Long): String =
    val p = ProcessBuilder("powershell", "-NoProfile", "-Command", s"(Get-CimInstance Win32_Process -Filter 'ProcessId=$pid').CommandLine")
      .redirectErrorStream(true).start()
    String(p.getInputStream.readAllBytes())

  /** PW_CLIENTONLY | PW_RENDERFULLCONTENT: the client area as the compositor has it, child windows included. */
  private val ClientFullContent = 3

  /** The client area of one window of this process, rendered by Windows; None if it cannot. */
  def printWindow(hwnd: Long): Option[BufferedImage] =
    val arena = Arena.ofConfined()
    try
      val window = MemorySegment.ofAddress(hwnd)
      val rect   = arena.allocate(16)
      val _      = getClientRect.invokeWithArguments(window, rect)
      val w      = rect.get(JAVA_INT, 8) - rect.get(JAVA_INT, 0)
      val h      = rect.get(JAVA_INT, 12) - rect.get(JAVA_INT, 4)
      if w <= 0 || h <= 0 then None
      else
        val screen = getDC.invokeWithArguments(window).asInstanceOf[MemorySegment]
        val memory = createDC.invokeWithArguments(screen).asInstanceOf[MemorySegment]
        val bitmap = createBitmap.invokeWithArguments(screen, Integer.valueOf(w), Integer.valueOf(h)).asInstanceOf[MemorySegment]
        try
          val before  = selectObject.invokeWithArguments(memory, bitmap).asInstanceOf[MemorySegment]
          val printed = printWindowW.invokeWithArguments(window, memory, Integer.valueOf(ClientFullContent)).asInstanceOf[Int]
          val _       = selectObject.invokeWithArguments(memory, before) // GetDIBits wants the bitmap out of the DC
          if printed == 0 then None
          else
            val info = arena.allocate(44) // BITMAPINFOHEADER, top-down 32 bits
            info.set(JAVA_INT, 0, 40)
            info.set(JAVA_INT, 4, w)
            info.set(JAVA_INT, 8, -h)
            info.set(JAVA_SHORT, 12, 1.toShort)
            info.set(JAVA_SHORT, 14, 32.toShort)
            val pixels = arena.allocate(JAVA_INT, w.toLong * h)
            val lines  = getDIBits.invokeWithArguments(memory, bitmap, Integer.valueOf(0), Integer.valueOf(h), pixels, info,
              Integer.valueOf(0)).asInstanceOf[Int]
            if lines != h then None
            else
              val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
              image.setRGB(0, 0, w, h, pixels.toArray(JAVA_INT), 0, w)
              Some(image)
        finally
          val _ = deleteObject.invokeWithArguments(bitmap)
          val _ = deleteDC.invokeWithArguments(memory)
          val _ = releaseDC.invokeWithArguments(window, screen)
    finally arena.close()
