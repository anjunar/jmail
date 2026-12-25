package com.anjunar.jmail.ui.desktop

import javafx.beans.value.ChangeListener
import javafx.geometry.Bounds as FxBounds
import javafx.scene.control.{Label, TextArea}
import javafx.scene.input.{ContextMenuEvent, KeyCode, KeyEvent}
import javafx.scene.layout.{Priority, StackPane, VBox}
import javafx.stage.{Stage, Window}

import com.anjunar.jmail.browser.{BrowserHost, BrowserListener, BrowserProfile, BrowserView, Bounds, HostState, ResourceAnswer, ResourceRequest,
  PageMenu, UnhandledKey}
import com.anjunar.jmail.domain.Cancel
import com.anjunar.jmail.presentation.{LoadState, LoadedPage, MailDocument, WebAnswer, WebContent, WebDocument, WebProfile, WebRequest, WebRules}
import com.anjunar.jmail.spi.AppThread
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** `webPane(content)` of the desktop (11.3, 11.5): binds the contract of a web view to a browser of the host, as a child
  * window over this placeholder. The placeholder reports place, size and scale in physical pixels of the window; the
  * browser follows. Every request of the page is decided here by [[WebRules]], on the worker the host service asks
  * on; navigation only ever reaches JMail as a click on a link. Where no browser can run (macOS, which takes no window of
  * another process; a host that does not start) it shows the text of the page and says so (11.7).
  */
final class MailWebPane(content: WebContent, host: BrowserHost, appThread: AppThread)(using I18nRuntime) extends StackPane:
  private val note = Label()
  note.getStyleClass.add("web-note")
  private val text       = TextArea()
  private val withoutWeb = Label()
  private val asText     = VBox(withoutWeb, text)
  text.setEditable(false)
  text.setWrapText(true)
  text.getStyleClass.add("web-text")
  withoutWeb.getStyleClass.add("web-text-note")
  withoutWeb.setWrapText(true)
  VBox.setVgrow(text, Priority.ALWAYS)
  asText.setVisible(false)
  getChildren.addAll(note, asText)
  getStyleClass.add("web-pane")
  setMinSize(0, 0)

  private var view     = Option.empty[BrowserView]
  private var sequence = 0
  private var placed   = Option.empty[Bounds]
  private var shown    = Option.empty[Boolean]
  private var iconified = false

  /** A right click on the page: its place on the screen, the link under it, and how to copy the selection, if there is one. */
  var onMenu: (Double, Double, Option[String], Option[() => Unit]) => Unit = (_, _, _, _) => ()
  /** A click into the page, which the window itself does not see. */
  var onPress: () => Unit = () => ()
  // In place of the text area's own menu, which is one for writing.
  text.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, e =>
    e.consume()
    onMenu(e.getScreenX, e.getScreenY, None, Option.when(text.getSelection.getLength > 0)(() => text.copy())))

  // before the document is followed: showing one asks for it
  private var hostState = Option.empty[HostState]

  /** The page that was loaded again after its renderer had gone; once each, for a page may be what ends it. */
  private var reloaded = 0

  /** The page the host may load, read on the host's workers. */
  @volatile private var page = Option.empty[LoadedPage]

  private val profile = content.profile match
    case WebProfile.Mail => BrowserProfile.Mail
    case WebProfile.App  => BrowserProfile.App
    case WebProfile.Web  => BrowserProfile.Web

  private val listener = new BrowserListener:
    override def resource(request: ResourceRequest, cancel: Cancel): ResourceAnswer =
      WebRules.answer(content.profile, page, content.resources, WebRequest(request.url, request.method, request.kind), cancel) match
        case WebAnswer.Serve(resource, headers) => ResourceAnswer.Serve(200, resource.mimeType, headers, resource.bytes)
        case WebAnswer.Network                  => ResourceAnswer.Network
        case WebAnswer.Deny =>
          if request.kind != "document" then appThread.execute(() => content.events.blocked(request.url))
          ResourceAnswer.Deny
    override def loaded(url: String, error: Option[String]): Unit =
      content.events.loadState(error.fold(LoadState.Done)(LoadState.Failed(_)))
    override def navigation(url: String, gesture: Boolean, newWindow: Boolean): Unit =
      if gesture then content.events.linkActivated(url) // a refresh or a form without a click goes nowhere (11.8)
    override def rendererGone(): Unit =
      content.events.loadState(LoadState.Failed("renderer"))
      reload()
    // While the page has the focus the keys go to Chromium; what it leaves goes to the window's shortcuts (11.5).
    override def keyUnhandled(key: UnhandledKey): Unit = shortcut(key)
    override def mousePressed(): Unit = onPress()
    override def contextMenu(menu: PageMenu): Unit =
      Option(localToScreen(menu.x.toDouble, menu.y.toDouble)).filter(_ => page.isDefined).foreach(at =>
        onMenu(at.getX, at.getY, menu.link, Option.when(menu.selection)(() => view.foreach(_.copy()))))

  private val follow: Subscription = content.document.observe(show)

  private val relayout: ChangeListener[AnyRef] = (_, _, _) => place()
  layoutBoundsProperty().addListener(relayout)
  localToSceneTransformProperty().addListener(relayout)
  sceneProperty().addListener((_, _, scene) =>
    if scene != null then
      scene.windowProperty().addListener((_, _, window) => attach(window))
      attach(scene.getWindow)
  )

  host.watch { state =>
    hostState = Some(state)
    relabel()
  }

  /** What the placeholder says about the browser, in the language of now. */
  def relabel(): Unit =
    hostState.foreach {
      case HostState.Running(_, _)     => note.setText("")
      case HostState.Starting          => note.setText("")
      case HostState.Failed(_, true)   => note.setText(i18n"The browser is restarting…".now)
      case HostState.Failed(reason, _) =>
        note.setText("")
        withoutWeb.setText(i18n"The browser is not available ($reason).".now + " " + i18n"JMail shows the text of the email.".now)
      case HostState.Stopped           => ()
    }
    if !NativeWindow.embeds then withoutWeb.setText(i18n"JMail shows the text of the email.".now)
    readAsText()

  /** Whether no browser will come: the text of the page takes its place. */
  private def noBrowser: Boolean = !NativeWindow.embeds || hostState.exists { case HostState.Failed(_, retry) => !retry; case _ => false }

  private def readAsText(): Unit =
    val shown = Option.when(noBrowser)(page).flatten
    asText.setVisible(shown.isDefined)
    val words = shown.fold("")(p => MailDocument.text(p.html))
    if text.getText != words then text.setText(words)

  private var pressed = Option.empty[Int]

  /** A key the page left: the first press (not a repeat) runs the accelerator of the window it matches. */
  private def shortcut(key: UnhandledKey): Unit =
    key.event match
      case 0 | 1 if (key.modifiers & MailWebPane.Repeat) == 0 && !pressed.contains(key.code) =>
        pressed = Some(key.code)
        for
          scene <- Option(getScene)
          event <- MailWebPane.keyEvent(key)
        do
          scene.getAccelerators.entrySet().stream().filter(e => e.getKey.`match`(event)).findFirst()
            .ifPresent(e => e.getValue.run())
      case 2 => pressed = None
      case _ => ()

  def close(): Unit =
    follow.close()
    view.foreach(_.close())
    view = None

  /** While a dialog darkens the window or a divider moves, the child window steps aside (11.5). */
  def setBrowserVisible(visible: Boolean): Unit =
    shown = Some(visible)
    refresh()

  /** The child window shows only with a page, outside dialogs, and while the window is not minimised. */
  private def refresh(): Unit =
    view.foreach(_.setVisible(page.isDefined && shown.getOrElse(true) && !iconified && isVisible))


  private def attach(window: Window): Unit =
    window match
      case stage: Stage if view.isEmpty =>
        def open(): Unit =
          val hwnd = NativeWindow.handle(stage)
          if hwnd != 0 then
            val v = host.open(profile, hwnd, bounds(), listener)
            view = Some(v)
            page.foreach(p => v.load(p.url))
            refresh()
            stage.outputScaleXProperty().addListener(relayout)
            stage.iconifiedProperty().addListener((_, _, now) =>
              iconified = now
              refresh())
        if stage.isShowing then open()
        else stage.showingProperty().addListener((_, _, showing) => if showing && view.isEmpty then open())
      case _ => ()

  private def show(document: WebDocument): Unit = document match
    case WebDocument.Page(html, origin) =>
      sequence += 1
      val next = LoadedPage(WebRules.documentUrl(origin, sequence), html, origin, content.remoteContent.get)
      page = Some(next)
      view.foreach(_.load(next.url))
      refresh()
      readAsText()
    case WebDocument.Blank =>
      page = None
      refresh()
      readAsText()
      view.foreach(_.load("about:blank")) // the last message leaves the renderer
    case WebDocument.Address(_) => () // the profile `web` comes with phase 5

  /** The renderer of the page is gone, and the area with it: the page comes again in a new one (11.7). */
  private def reload(): Unit =
    for
      p <- page
      v <- view
      if reloaded != sequence
    do
      reloaded = sequence
      v.load(p.url)
      refresh()

  private def place(): Unit =
    view.foreach { v =>
      val b = bounds()
      if !placed.contains(b) then
        placed = Some(b)
        v.setBounds(b)
    }

  /** The placeholder in physical pixels of the window's client area. */
  private def bounds(): Bounds =
    val scene = getScene
    if scene == null || scene.getWindow == null then Bounds(0, 0, 1, 1)
    else
      val s: FxBounds = localToScene(getLayoutBounds)
      val k           = scene.getWindow.getOutputScaleX
      Bounds(math.round(s.getMinX * k).toInt, math.round(s.getMinY * k).toInt,
        math.max(1, math.round(s.getWidth * k).toInt), math.max(1, math.round(s.getHeight * k).toInt))

object MailWebPane:
  private val Shift   = 1 << 1
  private val Control = 1 << 2
  private val Alt     = 1 << 3
  private val Command = 1 << 7
  private[desktop] val Repeat = 1 << 13

  /** The key code of JavaFX for Chromium's DomCode, the USB HID usage of the key (page 7) - the keys of the keymap. */
  def keyCode(domCode: Int): Option[KeyCode] =
    val usage = domCode - 0x070000
    if usage >= 0x04 && usage <= 0x1d then Option(KeyCode.getKeyCode(('A' + usage - 0x04).toChar.toString))
    else if usage >= 0x1e && usage <= 0x26 then Option(KeyCode.getKeyCode(('1' + usage - 0x1e).toChar.toString))
    else if usage >= 0x3a && usage <= 0x45 then Option(KeyCode.getKeyCode(s"F${usage - 0x39}"))
    else usage match
      case 0x27 => Some(KeyCode.DIGIT0)
      case 0x28 => Some(KeyCode.ENTER)
      case 0x29 => Some(KeyCode.ESCAPE)
      case 0x2a => Some(KeyCode.BACK_SPACE)
      case 0x2b => Some(KeyCode.TAB)
      case 0x2c => Some(KeyCode.SPACE)
      case 0x4a => Some(KeyCode.HOME)
      case 0x4b => Some(KeyCode.PAGE_UP)
      case 0x4c => Some(KeyCode.DELETE)
      case 0x4d => Some(KeyCode.END)
      case 0x4e => Some(KeyCode.PAGE_DOWN)
      case 0x4f => Some(KeyCode.RIGHT)
      case 0x50 => Some(KeyCode.LEFT)
      case 0x51 => Some(KeyCode.DOWN)
      case 0x52 => Some(KeyCode.UP)
      case _    => None

  def keyEvent(key: UnhandledKey): Option[KeyEvent] =
    keyCode(key.code).map(code =>
      KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, (key.modifiers & Shift) != 0, (key.modifiers & Control) != 0,
        (key.modifiers & Alt) != 0, (key.modifiers & Command) != 0))