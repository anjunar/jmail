package com.anjunar.jmail.ui.desktop

import javafx.application.Platform
import javafx.collections.{ListChangeListener, ObservableList}
import javafx.css.PseudoClass
import javafx.geometry.{Insets, Orientation, Pos}
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, MouseButton}
import javafx.scene.layout.{BorderPane, FlowPane, HBox, Priority, Region, VBox}
import javafx.stage.Stage

import com.anjunar.jmail.browser.BrowserHost
import com.anjunar.jmail.core.AccountStatus
import com.anjunar.jmail.presentation.{FolderRow, MessageRow, ReaderHeader, WorkspaceModel}
import com.anjunar.jmail.spi.AppThread
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.property.javafx.*

/** The window of 12.7 in phase 1: folder tree, message list, reading pane with its native head and the web area in
  * the profile `mail`, notes on top, the state of the accounts below. Plain JavaFX controls on the view models through
  * the bridge of scala-ee-property; the own header bar and the controls of Scala EE UI come with phase 6. The lists
  * follow the navigation, never the other way round: choosing goes through the model (12.3).
  */
final class MailWindow(stage: Stage, workspace: WorkspaceModel, host: BrowserHost, appThread: AppThread,
                       openExternal: String => Unit):
  private given scope: (FxScope & AutoCloseable) =
    FxScope.manual(error => System.err.println(s"view: ${error.getClass.getName}: ${error.getMessage}"))

  private var subscriptions = Vector.empty[Subscription]
  private var prompted      = Set.empty[String]
  private var syncing       = false

  // --- folders ------------------------------------------------------------------------------------------------------

  private val folderItems: ObservableList[FolderRow] = workspace.folders.rows.asObservableList
  private val folderList = ListView[FolderRow](folderItems)
  folderList.getStyleClass.add("folders")
  folderList.setCellFactory(_ => FolderCell())
  folderList.setOnKeyPressed { e =>
    Option(folderList.getSelectionModel.getSelectedItem).foreach { row =>
      e.getCode match
        case KeyCode.ENTER                => workspace.folders.select(row)
        case KeyCode.LEFT | KeyCode.RIGHT => workspace.folders.toggle(row)
        case _                            => ()
    }
  }
  folderItems.addListener((_: ListChangeListener.Change[? <: FolderRow]) =>
    syncFolder()
    accountsChanged())

  // --- messages -----------------------------------------------------------------------------------------------------

  private val messageItems: ObservableList[MessageRow] = workspace.messages.rows.asObservableList
  private val messageList = ListView[MessageRow](messageItems)
  messageList.getStyleClass.add("messages")
  messageList.setCellFactory(_ => MessageCell())
  private val listNote = Label()
  messageList.setPlaceholder(listNote)
  messageList.getSelectionModel.selectedItemProperty().addListener((_, _, row) =>
    if !syncing && row != null && !workspace.navigation.message.get.exists(_.id == row.id) then
      workspace.messages.open(row))
  messageItems.addListener((_: ListChangeListener.Change[? <: MessageRow]) => syncMessage())

  // --- reading pane -------------------------------------------------------------------------------------------------

  private val subject = Label()
  subject.getStyleClass.add("reader-subject")
  subject.setWrapText(true)
  private val from        = Label()
  private val to          = Label()
  to.setWrapText(true)
  private val date        = Label()
  date.getStyleClass.add("reader-date")
  private val files       = FlowPane(8, 4)
  private val readerError = Label()
  readerError.getStyleClass.add("error")
  private val head = VBox(4, subject, from, to, date, files, readerError)
  head.getStyleClass.add("reader-head")
  head.setPadding(Insets(8, 10, 8, 10))

  private val remoteBar = HBox(8,
    Label("Externe Inhalte wurden blockiert."),
    button("Einmal anzeigen")(workspace.reader.showRemoteOnce()),
    button("Absender vertrauen")(workspace.reader.trustSender()))
  remoteBar.getStyleClass.add("remote-bar")
  remoteBar.setAlignment(Pos.CENTER_LEFT)
  remoteBar.setPadding(Insets(4, 10, 4, 10))
  remoteBar.visibleProperty().bind(workspace.reader.remoteBlocked.asObservableBoolean)
  remoteBar.managedProperty().bind(remoteBar.visibleProperty())

  private val web = MailWebPane(workspace.reader.content, host, appThread)
  VBox.setVgrow(web, Priority.ALWAYS)
  private val reader = VBox(head, remoteBar, web)
  reader.getStyleClass.add("reader")

  // --- frame --------------------------------------------------------------------------------------------------------

  private val notices = VBox()
  notices.getStyleClass.add("notices")
  private val status = Label()
  status.getStyleClass.add("status")
  status.setPadding(Insets(3, 8, 3, 8))

  private val toolbar = ToolBar(
    button("Konto hinzufügen …")(addAccount()),
    button("Aktualisieren")(workspace.messages.refresh()))

  private val split = SplitPane(folderList, messageList, reader)
  split.setOrientation(Orientation.HORIZONTAL)
  split.setDividerPositions(0.2, 0.5)
  SplitPane.setResizableWithParent(folderList, false)

  private val root  = BorderPane(split, VBox(toolbar, notices), null, status, null)
  private val scene = Scene(root, 1280, 800)
  Option(getClass.getResource("jmail.css")).foreach(css => scene.getStylesheets.add(css.toExternalForm))

  stage.setTitle("JMail")
  stage.setScene(scene)

  // --- bindings -----------------------------------------------------------------------------------------------------

  subscriptions :+= workspace.reader.header.observe(showHeader)
  subscriptions :+= workspace.reader.error.observe(e => readerError.setText(e.fold("")(Texts.of)))
  subscriptions :+= workspace.reader.linkRequest.observe(_.foreach(askLink))
  subscriptions :+= workspace.notices.onChange(_ => showNotices())
  subscriptions :+= workspace.messages.loading.observe(_ => listPlaceholder())
  subscriptions :+= workspace.messages.error.observe(_ => listPlaceholder())
  subscriptions :+= workspace.navigation.folder.observe(_ => listPlaceholder())
  subscriptions :+= workspace.navigation.message.observe(_ => syncMessage())
  subscriptions :+= workspace.folders.selected.observe(_ => syncFolder())

  def show(): Unit =
    showNotices()
    accountsChanged()
    stage.show()
    // The first start asks for an account, once the sessions of the state are known (14.7: they open after the window).
    Platform.runLater(() => if workspace.folders.rows.isEmpty then addAccount())

  def close(): Unit =
    subscriptions.foreach(_.close())
    subscriptions = Vector.empty
    web.close()
    scope.close()

  // --- parts --------------------------------------------------------------------------------------------------------

  private def showHeader(header: Option[ReaderHeader]): Unit =
    header match
      case None =>
        Seq(subject, from, to, date).foreach(_.setText(""))
        files.getChildren.clear()
        head.setVisible(false)
        head.setManaged(false)
      case Some(h) =>
        head.setVisible(true)
        head.setManaged(true)
        subject.setText(if h.subject.nonEmpty then h.subject else "(kein Betreff)")
        from.setText("Von: " + Texts.addresses(h.from))
        to.setText("An: " + Texts.addresses(h.to) + (if h.cc.nonEmpty then "    Kopie: " + Texts.addresses(h.cc) else ""))
        date.setText(Texts.longDate(h.date))
        files.getChildren.setAll(h.attachments.map { a =>
          val label = Label(s"${if a.name.nonEmpty then a.name else a.mimeType} (${Texts.size(a.size)})")
          label.getStyleClass.add("attachment")
          label
        }*)

  private def showNotices(): Unit =
    notices.getChildren.setAll(workspace.notices.snapshot.map { m =>
      val text = Label(Texts.of(m))
      text.setWrapText(true)
      text.setMaxWidth(Double.MaxValue)
      HBox.setHgrow(text, Priority.ALWAYS)
      val row = HBox(8, text, button("Schließen")(workspace.dismiss(m)))
      row.getStyleClass.add("notice")
      row.setAlignment(Pos.CENTER_LEFT)
      row.setPadding(Insets(6, 10, 6, 10))
      row
    }*)

  private def listPlaceholder(): Unit =
    listNote.setText(
      if workspace.navigation.folder.get.isEmpty then "Kein Ordner gewählt"
      else if workspace.messages.loading.get then "Lädt …"
      else workspace.messages.error.get.fold("Keine Nachrichten")(Texts.of))

  private def syncFolder(): Unit =
    val key   = workspace.folders.selected.get
    var index = -1
    var i     = 0
    while index < 0 && i < folderItems.size do
      folderItems.get(i) match
        case f: FolderRow.Folder if key.contains(f.key) => index = i
        case _                                          => ()
      i += 1
    val model = folderList.getSelectionModel
    if index < 0 then model.clearSelection() else if model.getSelectedIndex != index then model.select(index)

  private def syncMessage(): Unit =
    syncing = true
    try
      val open  = workspace.navigation.message.get.map(_.id)
      var index = -1
      var i     = 0
      while open.isDefined && index < 0 && i < messageItems.size do
        if open.contains(messageItems.get(i).id) then index = i
        i += 1
      val model = messageList.getSelectionModel
      if index < 0 then model.clearSelection() else if model.getSelectedIndex != index then model.select(index)
    finally syncing = false

  /** The state of the accounts below; an account that needs its password asks for it once per occasion. */
  private def accountsChanged(): Unit =
    val accounts = workspace.folders.rows.snapshot.collect { case a: FolderRow.Account => a }
    val needing  = accounts.filter(_.status.isInstanceOf[AccountStatus.LoginNeeded])
    prompted = prompted.filter(id => needing.exists(_.account == id))
    needing.filterNot(a => prompted(a.account)).foreach { a =>
      prompted += a.account
      val text = a.status match
        case AccountStatus.LoginNeeded(t) => t
        case _                            => ""
      Platform.runLater(() => promptLogin(a.account, a.name, text))
    }
    status.setText(
      if accounts.isEmpty then "Kein Konto"
      else accounts.map(a => a.name + Option(Texts.status(a.status)).filter(_.nonEmpty).fold("")(s => s": $s")).mkString("    ·    "))

  private def promptLogin(account: String, name: String, serverText: String): Unit =
    modal(Dialogs.password(stage, name, serverText)).foreach(pw => workspace.login(account, pw))

  private def addAccount(): Unit =
    modal(Dialogs.account(stage)).foreach(form => workspace.addAccount(form))

  /** A click on a link in a message opens nothing by itself (11.8): JMail asks, then the system's browser opens it. */
  private def askLink(url: String): Unit =
    Platform.runLater { () =>
      workspace.reader.linkHandled()
      if modal(Dialogs.confirmLink(stage, url)) then openExternal(url)
    }

  /** The browser is a child window over the scene: while a dialog is open it steps aside (11.5). */
  private def modal[A](dialog: => A): A =
    web.setBrowserVisible(false)
    try dialog
    finally web.setBrowserVisible(true)

  private def button(text: String)(action: => Unit): Button =
    val b = Button(text)
    b.setOnAction(_ => action)
    b

  // --- cells --------------------------------------------------------------------------------------------------------

  private final class FolderCell extends ListCell[FolderRow]:
    setOnMouseClicked { e =>
      Option(getItem).filter(_ => !isEmpty && e.getButton == MouseButton.PRIMARY).foreach {
        case a: FolderRow.Account =>
          a.status match
            case AccountStatus.LoginNeeded(text) if e.getClickCount == 2 => promptLogin(a.account, a.name, text)
            case _ => if e.getClickCount == 1 then workspace.folders.toggle(a)
        case f: FolderRow.Folder =>
          val onArrow = e.getX < 26 + f.depth * 14
          if f.children && (onArrow || e.getClickCount == 2) then workspace.folders.toggle(f)
          else workspace.folders.select(f)
      }
      syncFolder()
    }

    override def updateItem(row: FolderRow, empty: Boolean): Unit =
      super.updateItem(row, empty)
      pseudoClassStateChanged(MailWindow.AccountRow, false)
      pseudoClassStateChanged(MailWindow.Unselectable, false)
      if empty || row == null then
        setText(null)
        setGraphic(null)
      else row match
        case a: FolderRow.Account =>
          pseudoClassStateChanged(MailWindow.AccountRow, true)
          val state = Texts.status(a.status)
          setText((if a.expanded then "▾ " else "▸ ") + a.name + (if state.nonEmpty then s"  ($state)" else ""))
          setPadding(Insets(5, 6, 5, 6))
        case f: FolderRow.Folder =>
          pseudoClassStateChanged(MailWindow.Unselectable, !f.selectable)
          val arrow = if f.children then (if f.expanded then "▾ " else "▸ ") else "    "
          setText(arrow + Texts.role(f.role, f.name))
          setPadding(Insets(3, 6, 3, 12 + f.depth * 14))

  private final class MessageCell extends ListCell[MessageRow]:
    private val sender = Label()
    private val when   = Label()
    private val title  = Label()
    private val gap    = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    sender.getStyleClass.add("sender")
    when.getStyleClass.add("when")
    title.getStyleClass.add("subject")
    private val box = VBox(2, HBox(6, sender, gap, when), title)

    override def updateItem(row: MessageRow, empty: Boolean): Unit =
      super.updateItem(row, empty)
      setText(null)
      if empty || row == null then
        setGraphic(null)
        pseudoClassStateChanged(MailWindow.Unread, false)
      else
        sender.setText(Texts.sender(row.from))
        when.setText(Texts.shortDate(row.date))
        title.setText((if row.attachment then "📎 " else "") + (if row.subject.nonEmpty then row.subject else "(kein Betreff)"))
        pseudoClassStateChanged(MailWindow.Unread, !row.seen)
        setGraphic(box)
        // the end of the list asks for older messages (12.4)
        if getIndex == getListView.getItems.size - 1 && workspace.messages.more.get && !workspace.messages.loading.get then
          Platform.runLater(() => workspace.messages.loadMore())

object MailWindow:
  private val Unread       = PseudoClass.getPseudoClass("unread")
  private val AccountRow   = PseudoClass.getPseudoClass("account")
  private val Unselectable = PseudoClass.getPseudoClass("unselectable")
