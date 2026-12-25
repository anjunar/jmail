package com.anjunar.jmail.ui.desktop

import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.collections.{ListChangeListener, ObservableList}
import javafx.css.PseudoClass
import javafx.geometry.{Insets, Orientation, Pos}
import javafx.scene.{Node, Scene}
import javafx.scene.control.*
import javafx.scene.input.{Clipboard, ClipboardContent, KeyCode, KeyCombination, MouseButton}
import javafx.scene.layout.{BorderPane, FlowPane, HBox, Priority, Region, StackPane, VBox}
import javafx.scene.shape.Circle
import javafx.stage.Stage
import javafx.util.Duration

import com.anjunar.jmail.browser.BrowserHost
import com.anjunar.jmail.core.AccountStatus
import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.presentation.{AttachmentRow, ComposeKind, ComposerModel, ComposerState, FetchResult, FolderRow, MessageKey,
  MessageRow, MessageState, QuoteWords, ReaderHeader, WorkspaceModel}
import com.anjunar.jmail.spi.AppThread
import com.anjunar.jmail.state.GeneralSettings
import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.property.javafx.*
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n, i18nc}
import com.anjunar.scalaee.ui.javafx.stage.WindowHeaderBar

/** The window of 12.7 in phase 1, dressed after DESIGN.md (section 7, as far as 13.1 reaches without the controls of
  * phase 6): on the canvas the bar on top, the folder tree and the status line; the list and the right area are cards.
  * The reading pane has its native head and the web area in the profile `mail` as paper on a table. Plain JavaFX
  * controls on the view models through the bridge of scala-ee-property; the lists follow the navigation, never the
  * other way round: choosing goes through the model (12.3). Light and dark follow `general.theme` ([[Theme]]),
  * the words `general.locale` ([[Languages]]): a change shows at once here, in other windows when they open next.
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

  // --- language (12.9) ----------------------------------------------------------------------------------------------

  private given runtime: I18nRuntime = Languages.createRuntime(Some(general.locale.get))
  // What puts each word of the window in its place; all of it runs again when the language changes.
  private var labels = Vector.empty[() => Unit]

  private def words(set: => Unit): Unit =
    labels :+= (() => set)
    set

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
  // The menu key and Shift+F10 ask at the list, a right click at the row (MessageCell).
  messageList.setOnContextMenuRequested { e =>
    if e.isKeyboardTrigger then
      e.consume()
      selected().foreach { row =>
        val cell = messageList.lookupAll(".list-cell").toArray.collectFirst { case c: MessageCell if !c.isEmpty && c.getItem.key == row.key => c }
        val at   = cell.map(c => c.localToScreen(26, c.getHeight))
        messageMenu(workspace.commands.state(row), at.fold(e.getScreenX)(_.getX), at.fold(e.getScreenY)(_.getY))
      }
  }
  // A draft is opened to be written on.
  private def isDraft: Boolean = workspace.reader.header.get.exists(_.draft)

  private val listTitle = Label()
  listTitle.getStyleClass.add("card-title")
  private val listMeta = Label()
  listMeta.getStyleClass.add("card-meta")
  // The search is the list with another query (7.9): Enter searches, Escape ends it.
  private val searchField = TextField()
  words(searchField.setPromptText(i18n"Search".now))
  searchField.getStyleClass.add("search-field")
  searchField.setPrefColumnCount(12)
  searchField.setOnAction(_ => workspace.messages.search(searchField.getText))
  searchField.setOnKeyPressed { e =>
    if e.getCode == KeyCode.ESCAPE then
      searchField.clear()
      workspace.messages.search("")
  }
  private val listHead = HBox(8, listTitle, listMeta, grow(), searchField,
    quiet("reload", i18n"Refresh this folder".now)(workspace.messages.refresh()))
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
  // The conversation above the message (11.8); a long one is folded, so that the message keeps the room.
  private val thread = ThreadList(workspace.reader.openInConversation,
    (row, x, y) => messageMenu(workspace.commands.state(row), x, y))
  // Answer and pass on, beside the subject (7.6); a draft is written on.
  private val resume = button(i18n"Edit".now)(resumeDraft())
  words(resume.setTooltip(Tooltip(i18n"Continue writing the draft".now)))
  resume.managedProperty().bind(resume.visibleProperty())
  resume.setVisible(false)
  private val answers = HBox(2, resume,
    quiet("reply", Texts.withKeys(i18n"Reply".now, Texts.ctrl("R")))(compose(ComposeKind.Reply)),
    quiet("replyAll", Texts.withKeys(i18n"Reply all".now, Texts.ctrl("R", shift = true)))(compose(ComposeKind.ReplyAll)),
    quiet("forward", Texts.withKeys(i18n"Forward".now, Texts.ctrl("L")))(compose(ComposeKind.Forward)))
  answers.setAlignment(Pos.TOP_RIGHT)
  private val subjectLine = HBox(8, subject, grow(), answers)
  HBox.setHgrow(subject, Priority.SOMETIMES)
  private val head = VBox(subjectLine, thread, sender, files, readerError)
  head.getStyleClass.add("reader-head")
  head.setOnContextMenuRequested(e => workspace.commands.openMessage.foreach(messageMenu(_, e.getScreenX, e.getScreenY)))

  private val remoteBar = HBox(Glyphs("shield", 16, "warn"),
    label(i18n"External content was blocked.".now),
    grow(),
    button(i18n"Show once".now)(workspace.reader.showRemoteOnce()),
    button(i18n"Trust sender".now)(workspace.reader.trustSender()))
  remoteBar.getStyleClass.add("remote-bar")
  remoteBar.visibleProperty().bind(workspace.reader.remoteBlocked.asObservableBoolean)
  remoteBar.managedProperty().bind(remoteBar.visibleProperty())

  // Before every other bar: a sender in doubt (17.4).
  private val senderBar = SenderBar(() => showSource())

  private val web = MailWebPane(workspace.reader.content, host, appThread)
  web.onMenu = pageMenu
  web.onPress = () => openMenu.foreach(_.hide())
  private val table = StackPane(web)
  table.getStyleClass.add("table")
  VBox.setVgrow(table, Priority.ALWAYS)
  private val reading = VBox(head, senderBar, remoteBar, table)

  private val empty = VBox(Glyphs("mail", 32, "muted"), label(i18n"No message selected".now, "empty-title"),
    label(i18n"Choose a message on the left to read it here.".now, "empty-text"))
  empty.getStyleClass.add("reader-empty")

  private val reader = StackPane(reading, empty)
  reader.getStyleClass.addAll("card", "reader")
  reader.setMinWidth(360)
  clip(reader)

  // --- frame --------------------------------------------------------------------------------------------------------

  private val notices = VBox()
  notices.getStyleClass.add("notices")
  // While a sent message waits out its pause (10.6): "… will be sent in n s · Undo".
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
  private val fetchButton = quiet("sync", Texts.withKeys(i18n"Fetch mail from all accounts".now, "F5"))(workspace.fetching.fetch())
  // In place of the system's title bar where JMail draws its own (WindowFrame), an ordinary bar elsewhere.
  private val topBar = WindowHeaderBar()
  topBar.getStyleClass.add("app-header")
  topBar.start.getChildren.addAll(brand, menus())
  topBar.end.getChildren.addAll(
    quiet("compose", Texts.withKeys(i18n"New message".now, Texts.ctrl("N")))(compose(ComposeKind.New)),
    fetchButton,
    quiet("plus", i18n"Add account…".now)(addAccount()),
    quiet("user", i18n"Manage accounts…".now)(manageAccounts()))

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

  stage.initStyle(WindowHeaderBar.stageStyle)
  stage.setTitle("JMail")
  stage.getIcons.setAll(Seq(16, 32, 48, 64, 256).flatMap(n =>
    Option(classOf[MailWindow].getResource(s"jmail-$n.png")).map(u => javafx.scene.image.Image(u.toExternalForm)))*)
  stage.setMinWidth(1024)
  stage.setMinHeight(640)
  stage.setScene(scene)

  // --- bindings -----------------------------------------------------------------------------------------------------

  // The end of the list asks for older messages (12.4). A layout comes with every scroll and every change, none while idle.
  private val listEnd = ListEnd(messageList)
  scene.addPostLayoutPulseListener(() =>
    if listEnd.reached(workspace.messages.more.get && !workspace.messages.loading.get) then
      Platform.runLater(() => workspace.messages.loadMore()))
  subscriptions :+= workspace.reader.header.observe(showHeader)
  subscriptions :+= workspace.reader.conversation.onChange(_ => thread.show(workspace.reader.conversation.snapshot))
  subscriptions :+= workspace.reader.error.observe(e => readerError.setText(e.fold("")(Texts.of)))
  subscriptions :+= workspace.inspect.doubts.observe(senderBar.show)
  subscriptions :+= workspace.reader.linkRequest.observe(_.foreach(askLink))
  subscriptions :+= workspace.notices.onChange(_ => showNotices())
  subscriptions :+= workspace.messages.loading.observe(_ => listChanged())
  subscriptions :+= workspace.messages.error.observe(_ => listChanged())
  subscriptions :+= workspace.fetching.running.observe { running =>
    fetchButton.setDisable(running)
    fetchLabel()
    listChanged()
  }
  subscriptions :+= workspace.messages.query.observe(_ => listChanged())
  subscriptions :+= workspace.messages.searchingServer.observe(_ => listChanged())
  subscriptions :+= workspace.messages.rows.onChange(_ => if workspace.messages.query.get.nonEmpty then listChanged())
  subscriptions :+= workspace.navigation.folder.observe(_ => listChanged())
  subscriptions :+= workspace.navigation.message.observe(_ => syncMessage())
  subscriptions :+= workspace.folders.selected.observe(_ => syncFolder())

  // The language of the state, also when it was read after the window was made. What the models show is put in place anew
  // like the words of the window.
  subscriptions :+= general.locale.onChange { (_, code) =>
    runtime.setLocale(Languages.localeFor(code))
    labels.foreach(_())
    relabel()
  }
  workspace.quoteWords = () => QuoteWords.of(runtime.locale.get.code)

  // New mail on the desktop (10.7). Whoever comes back to the window has seen it.
  workspace.newMail.announce(Texts.newMail)(() => raise())
  // The number of unread messages on the button in the taskbar.
  private val badge = UnreadBadge(stage)
  subscriptions :+= workspace.unread.count.observe(badge.show)
  stage.focusedProperty().addListener((_, _, focused) => if focused then
    workspace.newMail.seen()
    badge.refresh())

  private def fetchLabel(): Unit =
    fetchButton.setText(if workspace.fetching.running.get then i18n"Fetching…".now else i18n"Fetch".now)

  /** The words that come with what is shown: the open message, the lists, the notes, the states of the accounts. */
  private def relabel(): Unit =
    fetchLabel()
    showHeader(workspace.reader.header.get)
    thread.show(workspace.reader.conversation.snapshot)
    readerError.setText(workspace.reader.error.get.fold("")(Texts.of))
    senderBar.show(workspace.inspect.doubts.get)
    web.relabel()
    badge.refresh()
    showNotices()
    accountsChanged()
    folderList.refresh()
    messageList.refresh()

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
    // Windows takes the number only once the button is there, a moment after the window.
    val settled = PauseTransition(Duration.seconds(2))
    settled.setOnFinished(_ => badge.refresh())
    settled.play()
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

  /** The menu bar with every command of phase 1 (7.2); "View" chooses the theme and the language. */
  private def menus(): MenuBar =
    def named[A <: MenuItem](item: A)(text: => String): A =
      words(item.setText(text))
      item
    val add = named(MenuItem())(i18n"Add account…".now)
    add.setOnAction(_ => addAccount())
    val manage = named(MenuItem())(i18n"Manage accounts…".now)
    manage.setOnAction(_ => manageAccounts())
    val trusted = named(MenuItem())(i18n"Trusted addresses…".now)
    trusted.setOnAction(_ => modal(TrustedSendersDialog(stage, theme, workspace.trustedSenders).showAndWait()))
    val quit = named(MenuItem())(i18n"Quit".now)
    quit.setAccelerator(KeyCombination.keyCombination("Shortcut+Q"))
    quit.setOnAction(_ => stage.close())
    val outgoing = named(MenuItem())(i18n"Outgoing server of the account…".now)
    outgoing.setOnAction(_ => workspace.currentAccount.foreach(editOutgoing))
    val file = named(Menu("", null, add, manage, outgoing, trusted, SeparatorMenuItem(), quit))(i18n"File".now)

    val group = ToggleGroup()
    def look(text: => String, value: String): RadioMenuItem =
      val item = named(RadioMenuItem())(text)
      item.setToggleGroup(group)
      item.setSelected(general.theme.get == value)
      item.setOnAction(_ => general.theme.set(value))
      item
    val looks = Seq(look(i18n"Like the system".now, "system"), look(i18n"Light".now, "light"), look(i18n"Dark".now, "dark"))
    subscriptions :+= general.theme.observe(v =>
      looks.zip(Seq("system", "light", "dark")).foreach((item, value) => item.setSelected(v == value)))
    val darkMail = workspace.settings.reading.get.darkMail
    val mailGroup = ToggleGroup()
    def mailLook(text: => String, value: String): RadioMenuItem =
      val item = named(RadioMenuItem())(text)
      item.setToggleGroup(mailGroup)
      item.setSelected(darkMail.get == value)
      item.setOnAction(_ => darkMail.set(value))
      item
    val telling = workspace.settings.notifications.get.enabled
    val notify  = named(CheckMenuItem())(i18n"Notify about new email".now)
    subscriptions :+= telling.observe(on => notify.setSelected(on))
    notify.setOnAction(_ => telling.set(notify.isSelected))
    // The system's language first, then every language under its own name.
    val tongues = ToggleGroup()
    def tongue(code: String): RadioMenuItem =
      val item = RadioMenuItem()
      item.setToggleGroup(tongues)
      item.setOnAction(_ => general.locale.set(code))
      item
    val asSystem = named(tongue(GeneralSettings.SystemLocale)) {
      val language = Languages.nameOf(Languages.systemLocale)
      i18n"System default ($language)".now
    }
    val languages = Languages.all.map { l =>
      val item = tongue(l.locale.code)
      item.setText(l.languageName)
      l.locale -> item
    }
    subscriptions :+= general.locale.observe { code =>
      val system = GeneralSettings.followsSystem(code)
      asSystem.setSelected(system)
      languages.foreach((locale, item) => item.setSelected(!system && locale == Languages.localeFor(code)))
    }
    val view = named(Menu("", null,
      named(Menu("", null, looks*))(i18n"Appearance".now),
      named(Menu("", null,
        mailLook(i18n"Paper".now, "paper"), mailLook(i18n"Dimmed".now, "dimmed"), mailLook(i18n"Dark".now, "dark")))(i18n"HTML mail in the dark theme".now),
      named(Menu("", null, (asSystem +: SeparatorMenuItem() +: languages.map(_._2))*))(i18n"Language".now),
      SeparatorMenuItem(), notify))(i18nc"View"("menu").now)

    val refresh = named(MenuItem())(i18n"Fetch mail".now)
    refresh.setAccelerator(KeyCombination.keyCombination("F5"))
    refresh.setOnAction(_ => workspace.fetching.fetch())
    def command(text: => String, keys: String)(action: MessageRow => Unit): MenuItem =
      val item = named(MenuItem())(text)
      item.setAccelerator(KeyCombination.keyCombination(keys))
      item.setOnAction(_ => selected().foreach(action))
      item
    val read    = command(i18n"Read / unread".now, "Shortcut+U")(r => workspace.messages.markRead(Seq(r.id), !r.seen))
    val flag    = command(i18n"Flag / remove flag".now, "Shortcut+Shift+G")(r =>
      workspace.messages.markFlagged(Seq(r.id), !r.flagged))
    val archive = command(i18n"Archive".now, "Shortcut+E")(r => workspace.messages.archive(Seq(r.id)))
    val delete  = command(i18n"Delete".now, "Delete")(_ => deleteSelected())
    val find = named(MenuItem())(i18n"Search".now)
    find.setAccelerator(KeyCombination.keyCombination("Shortcut+F"))
    find.setOnAction(_ => searchField.requestFocus())
    def writing(text: => String, keys: String, kind: ComposeKind): MenuItem =
      val item = named(MenuItem())(text)
      item.setAccelerator(KeyCombination.keyCombination(keys))
      item.setOnAction(_ => compose(kind))
      item
    val source = named(MenuItem())(i18n"Show source".now)
    source.setAccelerator(KeyCombination.keyCombination("Shortcut+Shift+U"))
    source.setOnAction(_ => showSource())
    val message = named(Menu("", null,
      writing(i18n"New message".now, "Shortcut+N", ComposeKind.New), writing(i18n"Reply".now, "Shortcut+R", ComposeKind.Reply),
      writing(i18n"Reply all".now, "Shortcut+Shift+R", ComposeKind.ReplyAll), writing(i18n"Forward".now, "Shortcut+L", ComposeKind.Forward),
      SeparatorMenuItem(), refresh, find, SeparatorMenuItem(), read, flag, archive, delete,
      SeparatorMenuItem(), source))(i18n"Message".now)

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
      case Left(e) =>
        val reason = Texts.errorText(e)
        readerError.setText(i18n"The draft cannot be opened: $reason".now)
    }

  private var sourceComing = false

  /** The open message as it came, in a window of its own. */
  private def showSource(): Unit =
    if workspace.reader.header.get.isDefined then workspace.navigation.message.get.foreach(showSource)

  private def showSource(key: MessageKey): Unit =
    if !sourceComing then
      sourceComing = true
      val of = workspace.navigation.message.get
      workspace.inspect.source(key) { result =>
        sourceComing = false
        result match
          case Right(source) => SourceWindow(stage, source, theme).show()
          case Left(e) if workspace.navigation.message.get == of =>
            val reason = Texts.errorText(e)
            readerError.setText(i18n"The source cannot be loaded: $reason".now)
          case Left(_) => ()
      }

  /** The pause of a sent message: the bar counts down; "Undo" brings the composer back. */
  private def waitToUndo(model: ComposerModel): Unit =
    model.state.get match
      case ComposerState.Queued(_, _, until) =>
        undoTimer.foreach(_.stop())
        val text = Label()
        def left(): Long = math.max(0L, (until - System.currentTimeMillis() + 999) / 1000)
        def tick(): Unit =
          val subject = Option(model.draft.subject.get).filter(_.trim.nonEmpty).getOrElse(Texts.noSubject)
          val seconds = left()
          text.setText(i18n"“$subject” will be sent in $seconds s".now)
        tick()
        val undo = button(i18n"Undo".now, kept = false) {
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
        subject.setText(if h.subject.nonEmpty then h.subject else Texts.noSubject)
        resume.setVisible(h.draft)
        avatarText.setText(Texts.initials(h.from))
        fromName.setText(Texts.sender(h.from))
        fromAddress.setText(h.from.headOption.filter(_.name.exists(_.trim.nonEmpty)).fold("")(a => s"<${a.mailbox}>"))
        to.setText {
          val recipients = Texts.addresses(h.to)
          val copies =
            val recipients = Texts.addresses(h.cc)
            if h.cc.nonEmpty then " · " + i18n"Cc: $recipients".now else ""
          i18n"To: $recipients".now + copies
        }
        date.setText(Texts.longDate(h.date))
        files.getChildren.setAll(h.attachments.map(attachment)*)
        files.setVisible(h.attachments.nonEmpty)
        files.setManaged(h.attachments.nonEmpty)

  private def attachment(a: AttachmentRow): Node =
    val kind = mark(Texts.extension(a.name, a.mimeType), "file-type")
    val name = Label(if a.name.nonEmpty then a.name else a.mimeType)
    val size = mark(Texts.size(a.size), "file-size")
    val box  = HBox(kind, name, size)
    box.getStyleClass.add("attachment")
    box

  private def showNotices(): Unit =
    val rows = workspace.notices.snapshot.map { m =>
      val text = Label(Texts.of(m))
      text.setWrapText(true)
      text.setMaxWidth(Double.MaxValue)
      HBox.setHgrow(text, Priority.ALWAYS)
      val row = HBox(Glyphs("warning", 16, "warn"), text, button(i18n"Close".now, kept = false)(workspace.dismiss(m)))
      row.getStyleClass.add("notice")
      row
    }
    notices.getChildren.setAll(rows*)
    notices.setPadding(if rows.isEmpty then Insets.EMPTY else Insets(0, 8, 8, 8))

  private def listChanged(): Unit =
    listNote.setText(
      if workspace.navigation.folder.get.isEmpty then i18n"No folder selected".now
      else if workspace.messages.loading.get then i18n"Loading…".now
      else workspace.messages.error.get.fold(i18n"No messages".now)(Texts.of))
    val shown = workspace.navigation.folder.get.flatMap(key =>
      folderItems.toArray.iterator.collectFirst { case f: FolderRow.Folder if f.key == key => f })
    val unified = workspace.navigation.folder.get.exists(_.unified)
    listTitle.setText(if unified then Texts.allInboxes else shown.fold("")(f => Texts.role(f.role, f.name)))
    val query = workspace.messages.query.get
    if query.isEmpty && searchField.getText.nonEmpty && !searchField.isFocused then searchField.clear()
    listMeta.setText(
      if query.nonEmpty then
        val count = messageItems.size
        i18n"$count results for “$query”".now + (if workspace.messages.searchingServer.get then " · " + i18n"Searching the server…".now else "")
      else if unified then i18n"All accounts".now
      else shown.flatMap(f => accountName(f.key.account)).getOrElse(""))
    activity.setText(
      if workspace.fetching.running.get then i18n"Fetching mail…".now
      else if !workspace.messages.loading.get then workspace.fetching.last.get.fold("")(fetched)
      else if unified then i18n"Synchronizing inboxes…".now
      else shown.fold(i18n"Synchronizing…".now) { f =>
        val account = accountName(f.key.account).getOrElse("")
        val folder  = Texts.role(f.role, f.name)
        i18n"$account: synchronizing $folder…".now
      })

  /** "Fetched at 10:12", and which accounts failed; why is beside the account's name. */
  private def fetched(result: FetchResult): String =
    val failed = result.failed.map(id => accountName(id).getOrElse(id))
    val time   = Texts.clock(result.at.epochMillis)
    if failed.isEmpty then i18n"Fetched at $time".now
    else
      val accounts = failed.mkString(", ")
      i18n"Fetching at $time failed: $accounts".now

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
      if accounts.isEmpty then Seq(Label(i18n"No account".now))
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
    val edit   = item(i18n"Edit account…".now)(modal(AccountsDialog.editAccount(stage, theme, model, account)))
    val remove = item(i18n"Remove account…".now)(AccountsDialog.removeAccount(stage, theme, model, account, d => modal(d)))
    Seq(edit, remove).foreach(_.setDisable(!model.editable))
    ContextMenu(edit, remove, SeparatorMenuItem(), item(i18n"Manage accounts…".now)(manageAccounts()))

  // --- the menu on a message ----------------------------------------------------------------------------------------

  private var openMenu = Option.empty[ContextMenu]

  /** The menu on a message at a place of the screen; `before` comes first in it. */
  private def messageMenu(of: MessageState, x: Double, y: Double, before: Seq[MenuItem] = Nil): Unit =
    val commands = workspace.commands
    val items    = MessageMenu.items(of, commands.targets(of.key), commands.canArchive(of.key)) {
      case MessageCommand.Edit        => workspace.reader.whenLoaded(of.key)(() => resumeDraft())
      case MessageCommand.Write(kind) => workspace.reader.whenLoaded(of.key)(() => compose(kind))
      case MessageCommand.Read(on)    => commands.markRead(of.key, on)
      case MessageCommand.Flag(on)    => commands.markFlagged(of.key, on)
      case MessageCommand.Archive     => commands.archive(of.key)
      case MessageCommand.Move(to)    => commands.move(of.key, to)
      case MessageCommand.Delete      => commands.delete(of.key)
      case MessageCommand.Source      => showSource(of.key)
    }
    openMenu.foreach(_.hide())
    val menu = ContextMenu((if before.isEmpty then items else before ++ (SeparatorMenuItem() +: items))*)
    openMenu = Some(menu)
    menu.show(stage, x, y)

  /** On the text of the message: what is selected or linked there, then the message. */
  private def pageMenu(x: Double, y: Double, link: Option[String], copy: Option[() => Unit]): Unit =
    val before = copy.map(c => MessageMenu.item(i18n"Copy".now)(c())).toSeq ++ link.map(url =>
      MessageMenu.item(i18n"Copy link".now) {
        val content = ClipboardContent()
        content.putString(url)
        val _ = Clipboard.getSystemClipboard.setContent(content)
      })
    // The click gave the browser the keyboard: the menu closes with Esc and a click elsewhere only if the window has it.
    stage.requestFocus()
    workspace.commands.openMessage.foreach(messageMenu(_, x, y, before))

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

  /** `kept`: the button stays in the window and follows its language; others go soon. */
  private def button(text: => String, kept: Boolean = true)(action: => Unit): Button =
    val b = Button(text)
    if kept then words(b.setText(text))
    b.setOnAction(_ => action)
    b

  /** A quiet button with a glyph and a tooltip, for bars (section 12: every glyph button has a name). */
  private def quiet(glyph: String, name: => String)(action: => Unit): Button =
    val b = Button(null, Glyphs(glyph, 16))
    b.getStyleClass.add("quiet")
    words {
      b.setTooltip(Tooltip(name))
      b.setAccessibleText(name)
    }
    b.setOnAction(_ => action)
    b

  /** A label of the window that follows its language. */
  private def label(text: => String, styles: String*): Label =
    val l = Label()
    words(l.setText(text))
    l.getStyleClass.addAll(styles*)
    l

  private def mark(text: String, style: String): Label =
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
    ListRows.fit(this)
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
              case AccountStatus.LoginNeeded(_) => state.getChildren.add(label(i18n"Login needed".now, "account-state"))
              case AccountStatus.Failed(_)      => state.getChildren.add(label(i18n"Error".now, "account-state", "danger"))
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
            name.setText(Texts.allInboxes)
            name.getStyleClass.setAll("label", "folder-name")
            box.setPadding(Insets(0, 0, 0, 8))
        setGraphic(box)

    private def label(text: String, styles: String*): Label =
      val l = Label(text)
      l.getStyleClass.addAll(styles*)
      l

  private final class MessageCell extends ListCell[MessageRow]:
    ListRows.fit(this)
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
    private val group  = Label()
    group.getStyleClass.add("list-group")
    group.managedProperty().bind(group.visibleProperty())
    private val box    = VBox(group, line)
    setText(null)
    // The press before has chosen the row.
    setOnContextMenuRequested { e =>
      if !e.isKeyboardTrigger then
        e.consume()
        if !isEmpty && getItem != null then messageMenu(workspace.commands.state(getItem), e.getScreenX, e.getScreenY)
    }

    override def updateItem(row: MessageRow, empty: Boolean): Unit =
      super.updateItem(row, empty)
      setText(null)
      if empty || row == null then
        setGraphic(null)
        pseudoClassStateChanged(MailWindow.Unread, false)
      else
        sender.setText(Texts.sender(row.from))
        when.setText(Texts.shortDate(row.date))
        title.setText(if row.subject.nonEmpty then row.subject else Texts.noSubject)
        dot.setVisible(!row.seen)
        mark.setVisible(workspace.messages.unified.get)
        group.setText(i18n"From the server".now)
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

object MailWindow:
  /** The offset of the system's zone at a moment, in minutes (the composer's Date, 8.7). */
  def offset(millis: Long): Int =
    java.time.ZoneId.systemDefault().getRules.getOffset(java.time.Instant.ofEpochMilli(millis)).getTotalSeconds / 60

  private val Unread       = PseudoClass.getPseudoClass("unread")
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
  def stateWord(status: AccountStatus)(using I18nRuntime): (String, String) = status match
    case AccountStatus.Connected      => i18n"connected".now -> "ok"
    case AccountStatus.Connecting     => i18n"connecting…".now -> "muted"
    case AccountStatus.Idle           => "" -> "muted"
    case AccountStatus.Offline(_, _)  => i18n"offline".now -> "muted"
    case AccountStatus.LoginNeeded(_) => i18n"Login needed".now -> "warn"
    case AccountStatus.Failed(e) =>
      val detail = Texts.errorText(e)
      i18n"Error: $detail".now -> "danger"
