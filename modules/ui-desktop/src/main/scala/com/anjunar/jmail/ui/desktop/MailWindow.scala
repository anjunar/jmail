package com.anjunar.jmail.ui.desktop

import javafx.application.Platform
import javafx.collections.{ListChangeListener, ObservableList}
import javafx.css.PseudoClass
import javafx.geometry.{Insets, Orientation, Pos}
import javafx.scene.{Node, Scene}
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyCombination, MouseButton}
import javafx.scene.layout.{BorderPane, FlowPane, HBox, Priority, Region, StackPane, VBox}
import javafx.scene.shape.Circle
import javafx.stage.Stage

import com.anjunar.jmail.browser.BrowserHost
import com.anjunar.jmail.core.AccountStatus
import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.presentation.{AttachmentRow, ComposeKind, ComposerModel, ComposerState, FetchResult, FolderRow, MessageRow,
  ReaderHeader, WorkspaceModel}
import com.anjunar.jmail.spi.AppThread
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.property.javafx.*

/** The window of 12.7 in phase 1, dressed after DESIGN.md (section 7, as far as 13.1 reaches without the controls of
  * phase 6): on the canvas the bar on top, the folder tree and the status line; the list and the right area are cards.
  * The reading pane has its native head and the web area in the profile `mail` as paper on a table. Plain JavaFX
  * controls on the view models through the bridge of scala-ee-property; the lists follow the navigation, never the
  * other way round: choosing goes through the model (12.3). Light and dark follow `general.theme` ([[Theme]]).
  */
final class MailWindow(stage: Stage, workspace: WorkspaceModel, host: BrowserHost, appThread: AppThread,
                       openExternal: String => Unit):
  private given scope: (FxScope & AutoCloseable) =
    FxScope.manual(error => System.err.println(s"view: ${error.getClass.getName}: ${error.getMessage}"))

  private var subscriptions = Vector.empty[Subscription]
  private var prompted      = Set.empty[String]
  private var syncing       = false
  private var modals        = 0

  private val general = workspace.settings.general.get
  val theme: Theme    = Theme(general.theme)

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
  private val folderPane = VBox(folderList)
  VBox.setVgrow(folderList, Priority.ALWAYS)
  folderPane.setPadding(Insets(4, 0, 0, 0))
  folderPane.setMinWidth(180)
  folderPane.setPrefWidth(236)

  // --- messages -----------------------------------------------------------------------------------------------------

  private val messageItems: ObservableList[MessageRow] = workspace.messages.rows.asObservableList
  private val messageList = ListView[MessageRow](messageItems)
  messageList.getStyleClass.add("messages")
  messageList.setCellFactory(_ => MessageCell())
  private val listNote = Label()
  listNote.getStyleClass.add("list-note")
  messageList.setPlaceholder(listNote)
  messageList.getSelectionModel.selectedItemProperty().addListener((_, _, row) =>
    if !syncing && row != null && !workspace.navigation.message.get.exists(_.id == row.id) then
      workspace.messages.open(row))
  messageItems.addListener((_: ListChangeListener.Change[? <: MessageRow]) => syncMessage())
  messageList.setOnKeyPressed { e =>
    e.getCode match
      case KeyCode.DELETE           => deleteSelected()
      case KeyCode.ENTER if isDraft => resumeDraft()
      case _                        => ()
  }
  messageList.setOnMouseClicked(e => if e.getButton == MouseButton.PRIMARY && e.getClickCount == 2 && isDraft then resumeDraft())
  // A draft is opened to be written on.
  private def isDraft: Boolean = workspace.reader.header.get.exists(_.draft)

  private val listTitle = Label()
  listTitle.getStyleClass.add("card-title")
  private val listMeta = Label()
  listMeta.getStyleClass.add("card-meta")
  // The search is the list with another query (7.9): Enter searches, Escape ends it.
  private val searchField = TextField()
  searchField.setPromptText("Suchen")
  searchField.getStyleClass.add("search-field")
  searchField.setPrefColumnCount(12)
  searchField.setOnAction(_ => workspace.messages.search(searchField.getText))
  searchField.setOnKeyPressed { e =>
    if e.getCode == KeyCode.ESCAPE then
      searchField.clear()
      workspace.messages.search("")
  }
  private val listHead = HBox(8, listTitle, listMeta, grow(), searchField,
    quiet("reload", "Diesen Ordner aktualisieren")(workspace.messages.refresh()))
  listHead.setAlignment(Pos.CENTER_LEFT)
  listHead.getStyleClass.add("card-head")
  private val listCard = VBox(listHead, messageList)
  listCard.getStyleClass.add("card")
  VBox.setVgrow(messageList, Priority.ALWAYS)
  listCard.setMinWidth(280)
  listCard.setPrefWidth(384)
  clip(listCard)

  // --- reading pane -------------------------------------------------------------------------------------------------

  private val subject = Label()
  subject.getStyleClass.add("reader-subject")
  subject.setWrapText(true)
  private val avatarText = Label()
  private val avatar     = StackPane(avatarText)
  avatar.getStyleClass.add("avatar")
  private val fromName    = Label()
  fromName.getStyleClass.add("reader-from")
  private val fromAddress = Label()
  fromAddress.getStyleClass.add("reader-address")
  private val to          = Label()
  to.getStyleClass.add("reader-to")
  to.setWrapText(true)
  private val date        = Label()
  date.getStyleClass.add("reader-date")
  private val sender = HBox(12, avatar,
    VBox(2, HBox(8, fromName, fromAddress, grow(), date), to))
  HBox.setHgrow(sender.getChildren.get(1), Priority.ALWAYS)
  sender.setAlignment(Pos.TOP_LEFT)
  private val files       = FlowPane(8, 8)
  private val readerError = Label()
  readerError.getStyleClass.add("error")
  readerError.managedProperty().bind(readerError.textProperty().isNotEmpty)
  readerError.visibleProperty().bind(readerError.managedProperty())
  // The conversation as a native list above the message (11.8): one line per message, the open one in ink.
  private val thread = VBox(2)
  thread.getStyleClass.add("thread")
  thread.managedProperty().bind(thread.visibleProperty())
  thread.setVisible(false)
  // Answer and pass on, beside the subject (7.6); a draft is written on.
  private val resume = button("Bearbeiten")(resumeDraft())
  resume.setTooltip(Tooltip("Entwurf weiterschreiben"))
  resume.managedProperty().bind(resume.visibleProperty())
  resume.setVisible(false)
  private val answers = HBox(2, resume,
    quiet("reply", "Antworten (Strg+R)")(compose(ComposeKind.Reply)),
    quiet("replyAll", "Allen antworten (Strg+Umschalt+R)")(compose(ComposeKind.ReplyAll)),
    quiet("forward", "Weiterleiten (Strg+L)")(compose(ComposeKind.Forward)))
  answers.setAlignment(Pos.TOP_RIGHT)
  private val subjectLine = HBox(8, subject, grow(), answers)
  HBox.setHgrow(subject, Priority.SOMETIMES)
  private val head = VBox(subjectLine, thread, sender, files, readerError)
  head.getStyleClass.add("reader-head")

  private val remoteBar = HBox(Glyphs("shield", 16, "warn"),
    Label("Externe Inhalte wurden blockiert."),
    grow(),
    button("Einmal anzeigen")(workspace.reader.showRemoteOnce()),
    button("Absender vertrauen")(workspace.reader.trustSender()))
  remoteBar.getStyleClass.add("remote-bar")
  remoteBar.visibleProperty().bind(workspace.reader.remoteBlocked.asObservableBoolean)
  remoteBar.managedProperty().bind(remoteBar.visibleProperty())

  // Before every other bar: a sender in doubt (17.4).
  private val senderBar = SenderBar(() => showSource())

  private val web = MailWebPane(workspace.reader.content, host, appThread)
  private val table = StackPane(web)
  table.getStyleClass.add("table")
  VBox.setVgrow(table, Priority.ALWAYS)
  private val reading = VBox(head, senderBar, remoteBar, table)

  private val empty = VBox(Glyphs("mail", 32, "muted"), label("Keine Nachricht gewählt", "empty-title"),
    label("Wähle links eine Nachricht, um sie hier zu lesen.", "empty-text"))
  empty.getStyleClass.add("reader-empty")

  private val reader = StackPane(reading, empty)
  reader.getStyleClass.addAll("card", "reader")
  reader.setMinWidth(360)
  clip(reader)

  // --- frame --------------------------------------------------------------------------------------------------------

  private val notices = VBox()
  notices.getStyleClass.add("notices")
  // While a sent message waits out its pause (10.6): "Gesendet in n s · Rückgängig".
  private val undoBar = HBox()
  undoBar.getStyleClass.add("undo-bar")
  undoBar.managedProperty().bind(undoBar.visibleProperty())
  undoBar.setVisible(false)
  private var undoTimer = Option.empty[javafx.animation.Timeline]

  private val activity = Label()
  private val accountStates = HBox(16)
  accountStates.setAlignment(Pos.CENTER_RIGHT)
  private val status = HBox(activity, grow(), accountStates)
  status.getStyleClass.add("status-bar")

  private val brand = StackPane(Glyphs("mail", 16))
  brand.getStyleClass.add("brand")
  private val fetchButton = quiet("sync", "Postfach aller Konten abrufen (F5)")(workspace.fetching.fetch())
  fetchButton.setText("Abrufen")
  private val topBar = HBox(brand, menus(), grow(),
    quiet("compose", "Neue Nachricht (Strg+N)")(compose(ComposeKind.New)),
    fetchButton,
    quiet("plus", "Konto hinzufügen …")(addAccount()),
    quiet("user", "Konten verwalten …")(manageAccounts()))
  topBar.getStyleClass.add("top-bar")

  private val split = SplitPane(folderPane, listCard, reader)
  split.getStyleClass.add("layout-split")
  split.setOrientation(Orientation.HORIZONTAL)
  split.setDividerPositions(0.19, 0.5)
  SplitPane.setResizableWithParent(folderPane, false)
  SplitPane.setResizableWithParent(listCard, false)

  private val undoRow = HBox(undoBar)
  undoRow.setAlignment(Pos.CENTER)
  undoRow.setPadding(Insets(0, 8, 6, 8))
  undoRow.managedProperty().bind(undoBar.visibleProperty())
  undoRow.visibleProperty().bind(undoBar.visibleProperty())
  private val root  = BorderPane(split, VBox(topBar, notices, undoRow), null, status, null)
  root.getStyleClass.add("workspace")
  private val scene = Scene(root, 1280, 800)
  theme.dress(scene)
  workspace.reader.setDark(theme.dark.get)
  theme.dark.addListener((_, _, now) => workspace.reader.setDark(now))

  stage.setTitle("JMail")
  stage.getIcons.setAll(Seq(16, 32, 48, 64, 256).flatMap(n =>
    Option(classOf[MailWindow].getResource(s"jmail-$n.png")).map(u => javafx.scene.image.Image(u.toExternalForm)))*)
  stage.setMinWidth(1024)
  stage.setMinHeight(640)
  stage.setScene(scene)

  // --- bindings -----------------------------------------------------------------------------------------------------

  subscriptions :+= workspace.reader.header.observe(showHeader)
  subscriptions :+= workspace.reader.conversation.onChange(_ => showThread())
  subscriptions :+= workspace.reader.error.observe(e => readerError.setText(e.fold("")(Texts.of)))
  subscriptions :+= workspace.inspect.doubts.observe(senderBar.show)
  subscriptions :+= workspace.reader.linkRequest.observe(_.foreach(askLink))
  subscriptions :+= workspace.notices.onChange(_ => showNotices())
  subscriptions :+= workspace.messages.loading.observe(_ => listChanged())
  subscriptions :+= workspace.messages.error.observe(_ => listChanged())
  subscriptions :+= workspace.fetching.running.observe { running =>
    fetchButton.setDisable(running)
    fetchButton.setText(if running then "Wird abgerufen …" else "Abrufen")
    listChanged()
  }
  subscriptions :+= workspace.messages.query.observe(_ => listChanged())
  subscriptions :+= workspace.messages.searchingServer.observe(_ => listChanged())
  subscriptions :+= workspace.messages.rows.onChange(_ => if workspace.messages.query.get.nonEmpty then listChanged())
  subscriptions :+= workspace.navigation.folder.observe(_ => listChanged())
  subscriptions :+= workspace.navigation.message.observe(_ => syncMessage())
  subscriptions :+= workspace.folders.selected.observe(_ => syncFolder())

  // New mail on the desktop (10.7). Whoever comes back to the window has seen it.
  workspace.newMail.announce(Texts.newMail)(() => raise())
  stage.focusedProperty().addListener((_, _, focused) => if focused then workspace.newMail.seen())

  /** The window in front, also out of the taskbar. */
  private def raise(): Unit =
    stage.setIconified(false)
    stage.toFront()
    stage.requestFocus()

  def show(): Unit =
    answers.disableProperty().bind(reading.visibleProperty().not())
    showNotices()
    accountsChanged()
    stage.show()
    // The first start asks for an account, once the sessions of the state are known (14.7: they open after the window).
    Platform.runLater { () =>
      if workspace.folders.rows.isEmpty then addAccount()
      workspace.keptDrafts(MailWindow.offset)(model => ComposerWindow(stage, model, theme, waitToUndo).show())
    }

  def close(): Unit =
    subscriptions.foreach(_.close())
    subscriptions = Vector.empty
    web.close()
    theme.close()
    scope.close()

  // --- parts --------------------------------------------------------------------------------------------------------

  /** The menu bar with every command of phase 1 (7.2); "Ansicht" chooses the theme. */
  private def menus(): MenuBar =
    val add = MenuItem("Konto hinzufügen …")
    add.setOnAction(_ => addAccount())
    val manage = MenuItem("Konten verwalten …")
    manage.setOnAction(_ => manageAccounts())
    val trusted = MenuItem("Vertraute Adressen …")
    trusted.setOnAction(_ => modal(TrustedSendersDialog(stage, theme, workspace.trustedSenders).showAndWait()))
    val quit = MenuItem("Beenden")
    quit.setAccelerator(KeyCombination.keyCombination("Shortcut+Q"))
    quit.setOnAction(_ => stage.close())
    val outgoing = MenuItem("Postausgang des Kontos …")
    outgoing.setOnAction(_ => workspace.currentAccount.foreach(editOutgoing))
    val file = Menu("Datei", null, add, manage, outgoing, trusted, SeparatorMenuItem(), quit)

    val group = ToggleGroup()
    def look(text: String, value: String): RadioMenuItem =
      val item = RadioMenuItem(text)
      item.setToggleGroup(group)
      item.setSelected(general.theme.get == value)
      item.setOnAction(_ => general.theme.set(value))
      item
    val looks = Seq(look("Wie das System", "system"), look("Hell", "light"), look("Dunkel", "dark"))
    subscriptions :+= general.theme.observe(v =>
      looks.zip(Seq("system", "light", "dark")).foreach((item, value) => item.setSelected(v == value)))
    val darkMail = workspace.settings.reading.get.darkMail
    val mailGroup = ToggleGroup()
    def mailLook(text: String, value: String): RadioMenuItem =
      val item = RadioMenuItem(text)
      item.setToggleGroup(mailGroup)
      item.setSelected(darkMail.get == value)
      item.setOnAction(_ => darkMail.set(value))
      item
    val telling = workspace.settings.notifications.get.enabled
    val notify  = CheckMenuItem("Bei neuer E-Mail benachrichtigen")
    subscriptions :+= telling.observe(on => notify.setSelected(on))
    notify.setOnAction(_ => telling.set(notify.isSelected))
    val view = Menu("Ansicht", null,
      Menu("Darstellung", null, looks*),
      Menu("HTML-Post im dunklen Thema", null,
        mailLook("Papier", "paper"), mailLook("Gedimmt", "dimmed"), mailLook("Dunkel", "dark")),
      SeparatorMenuItem(), notify)

    val refresh = MenuItem("Postfach abrufen")
    refresh.setAccelerator(KeyCombination.keyCombination("F5"))
    refresh.setOnAction(_ => workspace.fetching.fetch())
    def command(text: String, keys: String)(action: MessageRow => Unit): MenuItem =
      val item = MenuItem(text)
      item.setAccelerator(KeyCombination.keyCombination(keys))
      item.setOnAction(_ => selected().foreach(action))
      item
    val read    = command("Gelesen / ungelesen", "Shortcut+U")(r => workspace.messages.markRead(Seq(r.id), !r.seen))
    val flag    = command("Markieren / Markierung entfernen", "Shortcut+Shift+G")(r =>
      workspace.messages.markFlagged(Seq(r.id), !r.flagged))
    val archive = command("Archivieren", "Shortcut+E")(r => workspace.messages.archive(Seq(r.id)))
    val delete  = command("Löschen", "Delete")(_ => deleteSelected())
    val find = MenuItem("Suchen")
    find.setAccelerator(KeyCombination.keyCombination("Shortcut+F"))
    find.setOnAction(_ => searchField.requestFocus())
    def writing(text: String, keys: String, kind: ComposeKind): MenuItem =
      val item = MenuItem(text)
      item.setAccelerator(KeyCombination.keyCombination(keys))
      item.setOnAction(_ => compose(kind))
      item
    val source = MenuItem("Quelltext anzeigen")
    source.setAccelerator(KeyCombination.keyCombination("Shortcut+Shift+U"))
    source.setOnAction(_ => showSource())
    val message = Menu("Nachricht", null,
      writing("Neue Nachricht", "Shortcut+N", ComposeKind.New), writing("Antworten", "Shortcut+R", ComposeKind.Reply),
      writing("Allen antworten", "Shortcut+Shift+R", ComposeKind.ReplyAll), writing("Weiterleiten", "Shortcut+L", ComposeKind.Forward),
      SeparatorMenuItem(), refresh, find, SeparatorMenuItem(), read, flag, archive, delete,
      SeparatorMenuItem(), source)

    val bar = MenuBar(file, view, message)
    bar.setUseSystemMenuBar(false)
    bar

  /** A composer window: a new message, or an answer to or a forward of the open message (11.9). */
  private def compose(kind: ComposeKind): Unit =
    // An account from before phase 3 has no outgoing server yet: it is asked for first.
    workspace.currentAccount.filter(a => workspace.outgoing(a).exists(_._2.host.isEmpty)).foreach(editOutgoing)
    if kind == ComposeKind.New || workspace.reader.composeSource.isDefined then
      val model = workspace.composer(kind, MailWindow.offset)
      ComposerWindow(stage, model, theme, waitToUndo).show()

  /** The open draft in a composer, once its text and files are there (11.9). */
  private def resumeDraft(): Unit =
    workspace.resumeDraft(MailWindow.offset) {
      case Right(model) => ComposerWindow(stage, model, theme, waitToUndo).show()
      case Left(e)      => readerError.setText(s"Der Entwurf lässt sich nicht öffnen: ${Texts.errorText(e)}")
    }

  private var sourceComing = false

  /** The open message as it came, in a window of its own. */
  private def showSource(): Unit =
    if !sourceComing && workspace.reader.header.get.isDefined then
      sourceComing = true
      val of = workspace.navigation.message.get
      workspace.inspect.source { result =>
        sourceComing = false
        result match
          case Right(source) => SourceWindow(stage, source, theme).show()
          case Left(e) if workspace.navigation.message.get == of =>
            readerError.setText(s"Der Quelltext lässt sich nicht laden: ${Texts.errorText(e)}")
          case Left(_) => ()
      }

  /** The pause of a sent message: the bar counts down; "Rückgängig" brings the composer back. */
  private def waitToUndo(model: ComposerModel): Unit =
    model.state.get match
      case ComposerState.Queued(_, _, until) =>
        undoTimer.foreach(_.stop())
        val text = Label()
        def left(): Long = math.max(0L, (until - System.currentTimeMillis() + 999) / 1000)
        def tick(): Unit = text.setText(s"„${Option(model.draft.subject.get).filter(_.nonEmpty).getOrElse("Ohne Betreff")}“ wird gesendet in ${left()} s")
        tick()
        val undo = button("Rückgängig") {
          undoTimer.foreach(_.stop())
          undoBar.setVisible(false)
          model.undo(back => if back then ComposerWindow(stage, model, theme, waitToUndo).show())
        }
        undoBar.getChildren.setAll(Glyphs("send", 16, "accent"), text, undo)
        undoBar.setVisible(true)
        val timeline = javafx.animation.Timeline(javafx.animation.KeyFrame(javafx.util.Duration.millis(250), _ =>
          if left() <= 0 then
            undoTimer.foreach(_.stop())
            undoBar.setVisible(false)
            model.settled()
          else tick()))
        timeline.setCycleCount(javafx.animation.Animation.INDEFINITE)
        undoTimer = Some(timeline)
        timeline.play()
      case _ => ()

  private def showThread(): Unit =
    val items = workspace.reader.conversation.snapshot
    thread.setVisible(items.nonEmpty)
    thread.getChildren.setAll(items.map { r =>
      val who   = Label(Texts.sender(r.from))
      who.getStyleClass.add("thread-from")
      val where = Label(Texts.role(r.role, r.folderName))
      where.getStyleClass.add("thread-folder")
      val when  = Label(Texts.shortDate(r.date))
      when.getStyleClass.add("thread-date")
      val line  = HBox(8, Glyphs(MailWindow.folderGlyph(r.role), 13, "muted"), who, grow(), where, when)
      line.setAlignment(Pos.CENTER_LEFT)
      line.getStyleClass.add("thread-item")
      line.pseudoClassStateChanged(MailWindow.Current, r.current)
      line.pseudoClassStateChanged(MailWindow.Unread, !r.seen)
      line.setOnMouseClicked(_ => workspace.reader.openInConversation(r))
      line
    }*)

  private def showHeader(header: Option[ReaderHeader]): Unit =
    header match
      case None =>
        Seq(subject, fromName, fromAddress, to, date, avatarText).foreach(_.setText(""))
        files.getChildren.clear()
        reading.setVisible(false)
        empty.setVisible(true)
      case Some(h) =>
        reading.setVisible(true)
        empty.setVisible(false)
        subject.setText(if h.subject.nonEmpty then h.subject else "(kein Betreff)")
        resume.setVisible(h.draft)
        avatarText.setText(Texts.initials(h.from))
        fromName.setText(Texts.sender(h.from))
        fromAddress.setText(h.from.headOption.filter(_.name.exists(_.trim.nonEmpty)).fold("")(a => s"<${a.mailbox}>"))
        to.setText("An: " + Texts.addresses(h.to) + (if h.cc.nonEmpty then " · Kopie: " + Texts.addresses(h.cc) else ""))
        date.setText(Texts.longDate(h.date))
        files.getChildren.setAll(h.attachments.map(attachment)*)
        files.setVisible(h.attachments.nonEmpty)
        files.setManaged(h.attachments.nonEmpty)

  private def attachment(a: AttachmentRow): Node =
    val kind = label(Texts.extension(a.name, a.mimeType), "file-type")
    val name = Label(if a.name.nonEmpty then a.name else a.mimeType)
    val size = label(Texts.size(a.size), "file-size")
    val box  = HBox(kind, name, size)
    box.getStyleClass.add("attachment")
    box

  private def showNotices(): Unit =
    val rows = workspace.notices.snapshot.map { m =>
      val text = Label(Texts.of(m))
      text.setWrapText(true)
      text.setMaxWidth(Double.MaxValue)
      HBox.setHgrow(text, Priority.ALWAYS)
      val row = HBox(Glyphs("warning", 16, "warn"), text, button("Schließen")(workspace.dismiss(m)))
      row.getStyleClass.add("notice")
      row
    }
    notices.getChildren.setAll(rows*)
    notices.setPadding(if rows.isEmpty then Insets.EMPTY else Insets(0, 8, 8, 8))

  private def listChanged(): Unit =
    listNote.setText(
      if workspace.navigation.folder.get.isEmpty then "Kein Ordner gewählt"
      else if workspace.messages.loading.get then "Lädt …"
      else workspace.messages.error.get.fold("Keine Nachrichten")(Texts.of))
    val folder = workspace.navigation.folder.get.flatMap(key =>
      folderItems.toArray.iterator.collectFirst { case f: FolderRow.Folder if f.key == key => f })
    val unified = workspace.navigation.folder.get.exists(_.unified)
    listTitle.setText(if unified then Texts.AllInboxes else folder.fold("")(f => Texts.role(f.role, f.name)))
    val query = workspace.messages.query.get
    if query.isEmpty && searchField.getText.nonEmpty && !searchField.isFocused then searchField.clear()
    listMeta.setText(
      if query.nonEmpty then
        s"${messageItems.size} Treffer für „$query“" + (if workspace.messages.searchingServer.get then " · Server wird durchsucht …" else "")
      else if unified then "Alle Konten"
      else folder.flatMap(f => accountName(f.key.account)).getOrElse(""))
    activity.setText(
      if workspace.fetching.running.get then "Postfach wird abgerufen …"
      else if !workspace.messages.loading.get then workspace.fetching.last.get.fold("")(fetched)
      else if unified then "Posteingänge werden abgeglichen …"
      else folder.fold("Abgleich …")(f => s"${accountName(f.key.account).getOrElse("")}: ${Texts.role(f.role, f.name)} wird abgeglichen …"))

  /** "Abgerufen um 10:12", and which accounts failed; why is beside the account's name. */
  private def fetched(result: FetchResult): String =
    val failed = result.failed.map(id => accountName(id).getOrElse(id))
    if failed.isEmpty then s"Abgerufen um ${Texts.clock(result.at.epochMillis)}"
    else s"Abruf um ${Texts.clock(result.at.epochMillis)} fehlgeschlagen: ${failed.mkString(", ")}"

  private def selected(): Option[MessageRow] = Option(messageList.getSelectionModel.getSelectedItem)

  private def deleteSelected(): Unit = selected().foreach(r => workspace.messages.delete(Seq(r.id)))

  private def accountName(account: String): Option[String] =
    folderItems.toArray.iterator.collectFirst { case a: FolderRow.Account if a.account == account => a.name }

  private def syncFolder(): Unit =
    val key   = workspace.folders.selected.get
    var index = -1
    var i     = 0
    while index < 0 && i < folderItems.size do
      folderItems.get(i) match
        case f: FolderRow.Folder if key.contains(f.key) => index = i
        case a: FolderRow.All if key.contains(a.key)    => index = i
        case _                                          => ()
      i += 1
    val model = folderList.getSelectionModel
    if index < 0 then model.clearSelection() else if model.getSelectedIndex != index then model.select(index)
    listChanged()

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

  /** The position of an account among the accounts, for its marker (one of six colours). */
  private def accountIndex(account: String): Int =
    folderItems.toArray.iterator.collect { case a: FolderRow.Account => a.account }.indexOf(account) max 0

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
    val states: Seq[Node] =
      if accounts.isEmpty then Seq(Label("Kein Konto"))
      else accounts.map { a =>
        val (word, tone) = MailWindow.stateWord(a.status)
        val dot = Circle(4)
        dot.getStyleClass.addAll("state-dot", tone)
        val box = HBox(6, dot, Label(s"${a.name} $word".trim))
        box.setAlignment(Pos.CENTER_LEFT)
        box
      }
    accountStates.getChildren.setAll(states*)
    listChanged()

  private def promptLogin(account: String, name: String, serverText: String): Unit =
    modal(Dialogs.password(stage, theme, name, serverText)).foreach(pw => workspace.login(account, pw))

  private def editOutgoing(account: String): Unit =
    workspace.outgoing(account).foreach { (name, current) =>
      modal(Dialogs.outgoing(stage, theme, name, current)).foreach(s => workspace.setOutgoing(account, s))
    }

  private def addAccount(): Unit =
    modal(Dialogs.account(stage, theme)).foreach(form => workspace.addAccount(form))

  private def manageAccounts(): Unit = modal(AccountsDialog(stage, theme, workspace).showAndWait())

  /** The commands on an account's row in the folder tree. */
  private def accountMenu(account: String): ContextMenu =
    def item(text: String)(action: => Unit): MenuItem =
      val i = MenuItem(text)
      i.setOnAction(_ => action)
      i
    val model  = workspace.accountsModel
    val edit   = item("Konto bearbeiten …")(modal(AccountsDialog.editAccount(stage, theme, model, account)))
    val remove = item("Konto entfernen …")(AccountsDialog.removeAccount(stage, theme, model, account, d => modal(d)))
    Seq(edit, remove).foreach(_.setDisable(!model.editable))
    ContextMenu(edit, remove, SeparatorMenuItem(), item("Konten verwalten …")(manageAccounts()))

  /** A click on a link in a message opens nothing by itself (11.8): JMail asks, then the system's browser opens it. */
  private def askLink(url: String): Unit =
    Platform.runLater { () =>
      workspace.reader.linkHandled()
      if modal(Dialogs.confirmLink(stage, theme, url)) then openExternal(url)
    }

  /** The browser is a child window over the scene: while a dialog is open it steps aside (11.5). */
  private def modal[A](dialog: => A): A =
    modals += 1
    web.setBrowserVisible(false)
    try dialog
    finally
      modals -= 1
      // One dialog may open over another, such as the login over the accounts.
      if modals == 0 then web.setBrowserVisible(true)

  private def button(text: String)(action: => Unit): Button =
    val b = Button(text)
    b.setOnAction(_ => action)
    b

  /** A quiet button with a glyph and a tooltip, for bars (section 12: every glyph button has a name). */
  private def quiet(glyph: String, name: String)(action: => Unit): Button =
    val b = Button(null, Glyphs(glyph, 16))
    b.getStyleClass.add("quiet")
    b.setTooltip(Tooltip(name))
    b.setAccessibleText(name)
    b.setOnAction(_ => action)
    b

  private def label(text: String, style: String): Label =
    val l = Label(text)
    l.getStyleClass.add(style)
    l

  private def grow(): Region =
    val r = Region()
    HBox.setHgrow(r, Priority.ALWAYS)
    r

  /** A card keeps its content inside its round corners. */
  private def clip(card: Region): Unit =
    val shape = javafx.scene.shape.Rectangle()
    shape.setArcWidth(16)
    shape.setArcHeight(16)
    shape.widthProperty().bind(card.widthProperty())
    shape.heightProperty().bind(card.heightProperty())
    card.setClip(shape)

  // --- cells --------------------------------------------------------------------------------------------------------

  private final class FolderCell extends ListCell[FolderRow]:
    private val chevron = StackPane()
    chevron.setMinWidth(16)
    chevron.setPrefWidth(16)
    private val icon  = StackPane()
    private val name  = Label()
    name.getStyleClass.add("folder-name")
    private val state = HBox(4)
    state.setAlignment(Pos.CENTER_RIGHT)
    private val gap   = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    private val box   = HBox(8, chevron, icon, name, gap, state)
    box.setAlignment(Pos.CENTER_LEFT)
    setText(null)

    setOnMouseClicked { e =>
      Option(getItem).filter(_ => !isEmpty && e.getButton == MouseButton.PRIMARY).foreach {
        case a: FolderRow.Account =>
          a.status match
            case AccountStatus.LoginNeeded(text) if e.getClickCount == 2 => promptLogin(a.account, a.name, text)
            case _ => if e.getClickCount == 1 then workspace.folders.toggle(a)
        case f: FolderRow.Folder =>
          val onArrow = e.getX < 8 + f.depth * 16 + 20
          if f.children && (onArrow || e.getClickCount == 2) then workspace.folders.toggle(f)
          else workspace.folders.select(f)
        case all: FolderRow.All => workspace.folders.select(all)
      }
      syncFolder()
    }

    override def updateItem(row: FolderRow, empty: Boolean): Unit =
      super.updateItem(row, empty)
      setText(null)
      pseudoClassStateChanged(MailWindow.AccountRow, false)
      pseudoClassStateChanged(MailWindow.Unselectable, false)
      setContextMenu(null)
      if empty || row == null then setGraphic(null)
      else
        state.getChildren.clear()
        row match
          case a: FolderRow.Account =>
            pseudoClassStateChanged(MailWindow.AccountRow, true)
            setContextMenu(accountMenu(a.account))
            chevron.getChildren.setAll(Glyphs(if a.expanded then "chevronDown" else "chevronRight", 13, "muted"))
            val mark = Circle(4)
            mark.getStyleClass.addAll("account-mark", s"account-${accountIndex(a.account) % 6 + 1}")
            icon.getChildren.setAll(mark)
            icon.setMinWidth(16)
            name.setText(a.name)
            name.getStyleClass.setAll("label", "account-name")
            MailWindow.stateGlyph(a.status).foreach { (glyph, tone) =>
              state.getChildren.add(Glyphs(glyph, 13, tone))
            }
            a.status match
              case AccountStatus.LoginNeeded(_) => state.getChildren.add(label("Anmeldung nötig", "account-state"))
              case AccountStatus.Failed(_)      => state.getChildren.add(label("Fehler", "account-state", "danger"))
              case _                            => ()
            box.setPadding(Insets(0, 0, 0, 8))
          case f: FolderRow.Folder =>
            pseudoClassStateChanged(MailWindow.Unselectable, !f.selectable)
            val arrow: Seq[Node] =
              if f.children then Seq(Glyphs(if f.expanded then "chevronDown" else "chevronRight", 13, "muted")) else Nil
            chevron.getChildren.setAll(arrow*)
            icon.getChildren.setAll(Glyphs(MailWindow.folderGlyph(f.role), 16, "folder-glyph"))
            name.setText(Texts.role(f.role, f.name))
            name.getStyleClass.setAll("label", "folder-name")
            box.setPadding(Insets(0, 0, 0, 8 + f.depth * 16))
          case all: FolderRow.All =>
            chevron.getChildren.clear()
            icon.getChildren.setAll(Glyphs("layers", 16, "folder-glyph"))
            name.setText(Texts.AllInboxes)
            name.getStyleClass.setAll("label", "folder-name")
            box.setPadding(Insets(0, 0, 0, 8))
        setGraphic(box)

    private def label(text: String, styles: String*): Label =
      val l = Label(text)
      l.getStyleClass.addAll(styles*)
      l

  private final class MessageCell extends ListCell[MessageRow]:
    private val dot    = Circle(4)
    dot.getStyleClass.add("unread-dot")
    private val gutter = StackPane(dot)
    gutter.setMinWidth(26)
    gutter.setPrefWidth(26)
    gutter.setAlignment(Pos.TOP_CENTER)
    gutter.setPadding(Insets(6, 0, 0, 0))
    private val sender  = Label()
    private val when    = Label()
    private val title   = Label()
    private val marks   = HBox(6)
    marks.setAlignment(Pos.CENTER_RIGHT)
    private val replied = StackPane()
    sender.getStyleClass.add("sender")
    when.getStyleClass.add("when")
    when.setMinWidth(Region.USE_PREF_SIZE)
    title.getStyleClass.add("subject")
    sender.setMaxWidth(Double.MaxValue)
    title.setMaxWidth(Double.MaxValue)
    HBox.setHgrow(sender, Priority.ALWAYS)
    HBox.setHgrow(title, Priority.ALWAYS)
    // The account's mark, in a list over several accounts (DESIGN.md 7.4).
    private val mark   = Circle(4)
    mark.getStyleClass.add("account-mark")
    mark.managedProperty().bind(mark.visibleProperty())
    private val top    = HBox(6, mark, sender, replied, when)
    top.setAlignment(Pos.CENTER_LEFT)
    private val bottom = HBox(6, title, marks)
    bottom.setAlignment(Pos.CENTER_LEFT)
    private val lines  = VBox(3, top, bottom)
    HBox.setHgrow(lines, Priority.ALWAYS)
    private val line   = HBox(gutter, lines)
    // Above the first hit only the server found (7.9).
    private val group  = Label("Vom Server")
    group.getStyleClass.add("list-group")
    group.managedProperty().bind(group.visibleProperty())
    private val box    = VBox(group, line)
    setText(null)

    override def updateItem(row: MessageRow, empty: Boolean): Unit =
      super.updateItem(row, empty)
      setText(null)
      if empty || row == null then
        setGraphic(null)
        pseudoClassStateChanged(MailWindow.Unread, false)
      else
        sender.setText(Texts.sender(row.from))
        when.setText(Texts.shortDate(row.date))
        title.setText(if row.subject.nonEmpty then row.subject else "(kein Betreff)")
        dot.setVisible(!row.seen)
        mark.setVisible(workspace.messages.unified.get)
        group.setVisible(getIndex == workspace.messages.serverFrom.get)
        mark.getStyleClass.setAll("account-mark", s"account-${accountIndex(row.account) % 6 + 1}")
        val reply: Seq[Node] = if row.answered then Seq(Glyphs("reply", 13, "muted")) else Nil
        replied.getChildren.setAll(reply*)
        val count: Seq[Node] =
          if row.thread > 1 then
            val n = Label(row.thread.toString)
            n.getStyleClass.add("thread-count")
            Seq(n)
          else Nil
        val shown: Seq[Node] = count ++ (if row.attachment then Seq(Glyphs("clip", 13, "muted")) else Nil) ++
          (if row.flagged then Seq(Glyphs("flag", 13, "flag")) else Nil)
        marks.getChildren.setAll(shown*)
        pseudoClassStateChanged(MailWindow.Unread, !row.seen)
        setGraphic(box)
        // the end of the list asks for older messages (12.4)
        if getIndex == getListView.getItems.size - 1 && workspace.messages.more.get && !workspace.messages.loading.get then
          Platform.runLater(() => workspace.messages.loadMore())

object MailWindow:
  /** The offset of the system's zone at a moment, in minutes (the composer's Date, 8.7). */
  def offset(millis: Long): Int =
    java.time.ZoneId.systemDefault().getRules.getOffset(java.time.Instant.ofEpochMilli(millis)).getTotalSeconds / 60

  private val Unread       = PseudoClass.getPseudoClass("unread")
  private val Current      = PseudoClass.getPseudoClass("current")
  private val AccountRow   = PseudoClass.getPseudoClass("account")
  private val Unselectable = PseudoClass.getPseudoClass("unselectable")

  /** The glyph of a folder by its role (DESIGN.md, section 6). */
  def folderGlyph(role: FolderRole): String = role match
    case FolderRole.Inbox   => "inbox"
    case FolderRole.Drafts  => "draft"
    case FolderRole.Sent    => "sent"
    case FolderRole.Archive => "archive"
    case FolderRole.Trash   => "trash"
    case FolderRole.Junk    => "junk"
    case FolderRole.All     => "layers"
    case FolderRole.Flagged => "flag"
    case FolderRole.None    => "folder"

  /** The glyph beside an account in the tree (7.3): nothing while it is connected. */
  def stateGlyph(status: AccountStatus): Option[(String, String)] = status match
    case AccountStatus.Connecting     => Some("sync" -> "muted")
    case AccountStatus.Offline(_, _)  => Some("cloudOff" -> "muted")
    case AccountStatus.LoginNeeded(_) => Some("warning" -> "warn")
    case AccountStatus.Failed(_)      => Some("warning" -> "danger")
    case _                            => None

  /** The word and tone of an account in the status line (7.10): never colour alone. */
  def stateWord(status: AccountStatus): (String, String) = status match
    case AccountStatus.Connected      => "verbunden" -> "ok"
    case AccountStatus.Connecting     => "verbindet …" -> "muted"
    case AccountStatus.Idle           => "" -> "muted"
    case AccountStatus.Offline(_, _)  => "ohne Netz" -> "muted"
    case AccountStatus.LoginNeeded(_) => "Anmeldung nötig" -> "warn"
    case AccountStatus.Failed(e)      => s"Fehler: ${Texts.errorText(e)}" -> "danger"
