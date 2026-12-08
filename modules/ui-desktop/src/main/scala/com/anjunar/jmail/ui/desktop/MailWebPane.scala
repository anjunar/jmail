package com.anjunar.jmail.ui.desktop

import javafx.beans.value.ChangeListener
import javafx.geometry.Bounds as FxBounds
import javafx.scene.control.Label
import javafx.scene.layout.StackPane
import javafx.stage.{Stage, Window}

import com.anjunar.jmail.browser.{BrowserHost, BrowserListener, BrowserProfile, BrowserView, Bounds, HostState, ResourceAnswer, ResourceRequest}
import com.anjunar.jmail.domain.Cancel
import com.anjunar.jmail.presentation.{LoadState, LoadedPage, WebAnswer, WebContent, WebDocument, WebProfile, WebRequest, WebRules}
import com.anjunar.jmail.spi.AppThread
import com.anjunar.scalaee.property.Subscription

/** `webPane(content)` of the desktop (11.3, 11.5): binds the contract of a web view to a browser of the host, as a child
  * window over this placeholder. The placeholder reports place, size and scale in physical pixels of the window; the
  * browser follows. Every request of the page is decided here by [[WebRules]], on the worker the host service asks
  * on; navigation only ever reaches JMail as a click on a link. Without a running host it says so (11.7).
  */
final class MailWebPane(content: WebContent, host: BrowserHost, appThread: AppThread) extends StackPane:
  private val note = Label()
  note.getStyleClass.add("web-note")
  getChildren.add(note)
  getStyleClass.add("web-pane")
  setMinSize(0, 0)

  private var view     = Option.empty[BrowserView]
  private var sequence = 0
  private var placed   = Option.empty[Bounds]
  private var shown    = Option.empty[Boolean]
  private var iconified = false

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
    override def rendererGone(): Unit = content.events.loadState(LoadState.Failed("renderer"))

  private val follow: Subscription = content.document.observe(show)

  private val relayout: ChangeListener[AnyRef] = (_, _, _) => place()
  layoutBoundsProperty().addListener(relayout)
  localToSceneTransformProperty().addListener(relayout)
  sceneProperty().addListener((_, _, scene) =>
    if scene != null then
      scene.windowProperty().addListener((_, _, window) => attach(window))
      attach(scene.getWindow)
  )

  host.watch {
    case HostState.Running(_, _)     => note.setText("")
    case HostState.Starting          => note.setText("")
    case HostState.Failed(_, true)   => note.setText("Der Browser startet neu …")
    case HostState.Failed(reason, _) => note.setText(s"Der Browser ist nicht verfügbar ($reason).")
    case HostState.Stopped           => ()
  }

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
    case WebDocument.Blank =>
      page = None
      refresh()
      view.foreach(_.load("about:blank")) // the last message leaves the renderer
    case WebDocument.Address(_) => () // the profile `web` comes with phase 5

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
