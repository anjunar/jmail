package com.anjunar.jmail.ui.desktop

import java.nio.file.Files

import javafx.beans.value.ChangeListener
import javafx.geometry.{Insets, Pos}
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.input.{DragEvent, KeyCode, KeyCodeCombination, KeyCombination, TransferMode}
import javafx.scene.layout.{BorderPane, FlowPane, HBox, Priority, Region, StackPane, VBox}
import javafx.stage.{FileChooser, Stage}

import com.anjunar.jmail.domain.Message
import com.anjunar.jmail.presentation.{ComposerModel, ComposerState, Sender, SignatureChange}
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** The composer's window (11.9, phase 3): sender, recipients, subject and files native; the text in the editor of ember
  * with its ribbon, or in a plain-text area ("Plain text"), which is also the fallback where the editor does not open.
  * Ctrl+Enter sends, Ctrl+S saves the draft. `queued` hands the model to the main window, which offers to undo while the
  * pause lasts; `reopen` brings an undone message back.
  */
final class ComposerWindow(owner: Stage, model: ComposerModel, theme: Theme, queued: ComposerModel => Unit)(using I18nRuntime):
  private val stage = Stage()
  stage.initOwner(owner)
  private var initialBody     = model.draft.body.get
  private var initialDocument = model.draft.document.get
  private val initialSubject = model.draft.subject.get
  private val initialTo      = model.draft.to.get
  private var subscriptions = Vector.empty[Subscription]
  private var done = false

  private val from = ComboBox[Sender]()
  from.getItems.setAll(model.senders.snapshot*)
  from.setButtonCell(senderCell())
  from.setCellFactory(_ => senderCell())
  model.draft.sender.get.foreach(from.getSelectionModel.select)
  from.valueProperty().addListener((_, _, s) => model.choose(Option(s)).foreach(signed))

  private def field(value: com.anjunar.scalaee.property.Property[String], prompt: String): TextField =
    val f = TextField(value.get)
    f.getStyleClass.add("composer-field")
    f.setPromptText(prompt)
    f.textProperty().addListener((_, _, now) => value.set(now))
    f

  private val to      = field(model.draft.to, "name@example.org, …")
  private val cc      = field(model.draft.cc, "")
  private val bcc     = field(model.draft.bcc, "")
  private val subject = field(model.draft.subject, "")
  subject.textProperty().addListener((_, _, now) => stage.setTitle(title(now)))

  from.getStyleClass.add("sender-box")
  from.setMaxWidth(Region.USE_PREF_SIZE)

  private val body = TextArea(model.draft.body.get)
  body.getStyleClass.add("composer-body")
  body.setWrapText(true)
  body.textProperty().addListener((_, _, now) => if editor.isEmpty then model.draft.body.set(now))

  // Where the text stands: the editor of a formatted draft or the plain-text area.
  private var editor = Option.empty[MailEditor]
  private val text   = StackPane(body)
  VBox.setVgrow(text, Priority.ALWAYS)
  // The plain text a formatted draft became: unchanged, its document comes back with "Formatted".
  private var left = ""

  private val files = FlowPane(6, 6)
  files.setAlignment(Pos.CENTER_LEFT)
  // "Attach file" is a dashed mark beside the files, and the window takes dropped files (7.7).
  private val addFile = Button(i18n"Attach file".now, Glyphs("clip", 14, "muted"))
  addFile.getStyleClass.add("attach-add")
  addFile.setOnAction(_ => chooseFiles())

  private val problem = Label()
  problem.getStyleClass.add("error")
  problem.managedProperty().bind(problem.textProperty().isNotEmpty)
  problem.visibleProperty().bind(problem.managedProperty())

  private val note = Label()
  note.getStyleClass.add("card-meta")

  private val send = Button(i18n"Send".now, Glyphs("send", 16))
  send.getStyleClass.add("send")
  private val sendKeys = Label(Texts.ctrl(Texts.enterKey))
  sendKeys.getStyleClass.add("kbd")
  send.setGraphic(HBox(8, Glyphs("send", 16), Label(i18n"Send".now), sendKeys))
  send.setText(null)
  send.setTooltip(Tooltip(Texts.withKeys(i18n"Send".now, Texts.ctrl(Texts.enterKey))))
  send.setOnAction(_ => sendNow())
  private val discard = Button(i18n"Discard".now)
  discard.getStyleClass.add("plain")
  discard.setOnAction(_ =>
    done = true
    model.discard()
    stage.close())
  private val save = Button(i18n"Save draft".now)
  save.getStyleClass.add("plain")
  save.setTooltip(Tooltip(Texts.withKeys(i18n"Save draft".now, Texts.ctrl("S"))))
  save.setOnAction(_ => saveDraft())
  private val saved = Glyphs("check", 14, "muted")
  saved.setVisible(false)
  private val formatted = ToggleButton(i18n"Formatted".now)
  formatted.setTooltip(Tooltip(i18n"Write with fonts, lists, tables and links".now))
  formatted.setOnAction(_ =>
    if editor.isDefined then showMode()
    else
      if model.draft.body.get != left then
        model.draft.document.set(None)
        model.draft.html.set(None)
      openEditor())
  private val plain = ToggleButton(i18n"Plain text".now)
  plain.setTooltip(Tooltip(i18n"Write and send without formatting".now))
  plain.setOnAction(_ => if editor.isDefined then leaveEditor() else showMode())
  private val segments = HBox(formatted, plain)
  segments.getStyleClass.add("segments")
  segments.setMaxHeight(Region.USE_PREF_SIZE)
  private val bar = HBox(6, send, discard, save, grow(), saved, note, segments)
  bar.setAlignment(Pos.CENTER_LEFT)
  bar.getStyleClass.add("composer-foot")

  /** A row of the head: label, field, hairline below (7.7). */
  private def row(text: String, control: javafx.scene.Node, extra: javafx.scene.Node*): HBox =
    val l = Label(text)
    l.getStyleClass.add("composer-label")
    l.setMinWidth(Region.USE_PREF_SIZE)
    HBox.setHgrow(control, Priority.ALWAYS)
    val r = HBox(l, control)
    r.getChildren.addAll(extra*)
    r.getStyleClass.add("composer-row")
    r.setAlignment(Pos.CENTER_LEFT)
    r.managedProperty().bind(r.visibleProperty())
    r

  private val bccRow = row(i18n"Bcc".now, bcc)
  bccRow.setVisible(model.draft.bcc.get.nonEmpty)
  private val bccToggle = Button(i18n"Bcc".now)
  bccToggle.getStyleClass.add("link-button")
  bccToggle.setOnAction(_ =>
    bccRow.setVisible(!bccRow.isVisible)
    if bccRow.isVisible then bcc.requestFocus())
  private val sender = HBox(from)
  sender.setAlignment(Pos.CENTER_LEFT)
  HBox.setHgrow(sender, Priority.ALWAYS)
  private val fileRow = HBox(files)
  files.getChildren.add(addFile)
  private val filesRow = row(i18n"Attachments".now, fileRow)
  filesRow.getStyleClass.add("files-row")
  private val head = VBox(
    row(i18n"From".now, sender, bccToggle),
    row(i18n"To".now, to),
    row(i18n"Cc".now, cc),
    bccRow,
    row(i18n"Subject".now, subject),
    filesRow)
  subject.getStyleClass.add("composer-subject")

  private val content = VBox(head, problem, text)
  problem.getStyleClass.add("composer-problem")
  private val card = BorderPane(content, null, null, bar, null)
  card.getStyleClass.addAll("card", "composer-card")
  private val area = StackPane(card)
  area.getStyleClass.add("composer")
  private val root = WindowFrame.titled(stage, area)
  // Files dropped anywhere are attached, over the text too: before the editor sees them, which takes no files itself.
  root.addEventFilter(DragEvent.DRAG_OVER, (e: DragEvent) =>
    if e.getDragboard.hasFiles then
      e.acceptTransferModes(TransferMode.COPY)
      e.consume())
  root.addEventFilter(DragEvent.DRAG_DROPPED, (e: DragEvent) =>
    if e.getDragboard.hasFiles then
      e.getDragboard.getFiles.forEach(f => attachFile(f.toPath))
      e.setDropCompleted(true)
      e.consume())

  private val scene = Scene(root, 860, 720)
  theme.dress(scene)
  stage.setScene(scene)
  stage.setTitle(title(model.draft.subject.get))
  stage.getIcons.setAll(owner.getIcons)

  scene.getAccelerators.put(KeyCodeCombination(KeyCode.ENTER, KeyCombination.SHORTCUT_DOWN), () => sendNow())
  scene.getAccelerators.put(KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN), () => saveDraft())

  subscriptions :+= model.problem.observe(p => problem.setText(p.fold("")(Texts.of)))
  subscriptions :+= model.state.observe {
    case ComposerState.Queued(_, _, _) =>
      done = true
      queued(model)
      stage.close()
    case ComposerState.Saving =>
      send.setDisable(true)
    case _ =>
      send.setDisable(false)
  }
  subscriptions :+= model.draft.attachments.onChange(_ => showFiles())
  showFiles()
  if model.draft.formatted.get then openEditor() else showMode()
  initialBody = model.draft.body.get
  initialDocument = model.draft.document.get
  if model.unsaved then note.setText(i18n"Not sent".now)
  model.watch()

  private val look: ChangeListener[java.lang.Boolean] = (_, _, dark) => editor.foreach(_.follow(dark))
  theme.dark.addListener(look)

  stage.setOnCloseRequest { e =>
    store()
    if !done then
      if !dirty then model.discard()
      else if !confirmClose() then e.consume()
  }
  stage.setOnHidden(_ => close())

  /** For the tests and the trial of the delivered program: the window, the editor while the draft is formatted, what the
    * window says is wrong, and "Send".
    */
  private[desktop] def window: Stage                  = stage
  private[desktop] def mailEditor: Option[MailEditor] = editor
  private[desktop] def problemText: String            = problem.getText
  private[desktop] def trySend(): Unit                = sendNow()

  def show(): Unit =
    stage.show()
    javafx.application.Platform.runLater(() =>
      if to.getText.isEmpty then to.requestFocus()
      else
        editor match
          case Some(e) => e.focusStart()
          case None =>
            body.requestFocus()
            body.positionCaret(0))

  /** The editor over the draft's document, or over its HTML or text where there is none yet. If it does not open, the draft
    * stays plain text and the window says why.
    */
  private def openEditor(): Unit =
    MailEditor.open(model.draft.document.get, model.draft.html.get, model.draft.body.get, theme.dark.get) match
      case Right(e) =>
        e.onChange(() => store())
        editor = Some(e)
        text.getChildren.setAll(e.node)
        store()
        if e.lost then problem.setText(Texts.of(Message("compose.partly")))
      case Left(reason) => problem.setText(i18n"The editor does not open, the message stays plain text: $reason".now)
    showMode()

  /** From the editor to the plain text of its document. */
  private def leaveEditor(): Unit =
    store()
    val open = editor
    editor = None
    left = model.draft.body.get
    body.setText(left)
    text.getChildren.setAll(body)
    open.foreach(_.close())
    showMode()

  private def showMode(): Unit =
    model.draft.formatted.set(editor.isDefined)
    formatted.setSelected(editor.isDefined)
    plain.setSelected(editor.isEmpty)

  /** What stands in the editor, into the draft: after a pause in typing, and before anything reads the draft. */
  private def store(): Unit = editor.foreach { e =>
    model.draft.document.set(Some(e.document))
    model.draft.html.set(e.html)
    model.draft.body.set(e.text)
  }

  /** The signature of another sender, where the old one stood: the model changed a plain text, the editor its document. */
  private def signed(change: SignatureChange): Unit = editor match
    case Some(e) => if e.swapSignature(change.before, change.after) then store()
    case None    => if body.getText != model.draft.body.get then body.setText(model.draft.body.get)

  private def sendNow(): Unit =
    store()
    model.send()

  private def close(): Unit =
    // The end of JMail closes the window unasked: the last words are kept (12.6).
    if !done then store()
    model.leave()
    theme.dark.removeListener(look)
    subscriptions.foreach(_.close())
    subscriptions = Vector.empty
    theme.forget(scene)
    editor.foreach(_.close())

  private def dirty: Boolean =
    model.unsaved || model.draft.body.get != initialBody || model.draft.formatted.get && model.draft.document.get != initialDocument ||
      model.draft.subject.get != initialSubject || model.draft.to.get != initialTo || model.draft.attachments.size > 0

  /** Leaving with changes: save as a draft, throw away, or stay. */
  private def confirmClose(): Boolean =
    val dialog = Alert(Alert.AlertType.CONFIRMATION)
    dialog.initOwner(stage)
    Dialogs.dress(dialog, theme)
    dialog.setTitle(i18n"Compose".now)
    dialog.setHeaderText(i18n"The message has not been sent.".now)
    dialog.setContentText(i18n"Save it as a draft?".now)
    val keep    = ButtonType(i18n"Save draft".now, ButtonBar.ButtonData.YES)
    val discard = ButtonType(i18n"Discard".now, ButtonBar.ButtonData.NO)
    val stay    = ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE)
    dialog.getButtonTypes.setAll(keep, discard, stay)
    val answer = dialog.showAndWait()
    if answer.isPresent && answer.get == keep then
      model.saveAndLeave()
      true
    else if answer.isPresent && answer.get == discard then
      done = true
      model.discard()
      true
    else false

  private def saveDraft(): Unit =
    store()
    note.setText(i18n"Saving…".now)
    saved.setVisible(false)
    model.saveDraft {
      case Right(()) =>
        saved.setVisible(true)
        val time = Texts.clock(System.currentTimeMillis())
        note.setText(i18n"Draft saved, $time".now)
      case Left(e) =>
        val reason = Texts.errorText(e)
        note.setText(i18n"Draft not saved: $reason".now)
    }

  private def chooseFiles(): Unit =
    val chooser = FileChooser()
    chooser.setTitle(i18n"Attach file".now)
    Option(chooser.showOpenMultipleDialog(stage)).foreach { list =>
      list.forEach(f => attachFile(f.toPath))
    }

  private def attachFile(path: java.nio.file.Path): Unit =
    try
      if Files.isRegularFile(path) then
        model.attach(path.getFileName.toString, Option(Files.probeContentType(path)).getOrElse(""), Files.readAllBytes(path))
    catch case e: java.io.IOException =>
      val file = path.getFileName.toString
      problem.setText(i18n"“$file” could not be read.".now)

  private def showFiles(): Unit =
    val items = model.draft.attachments.snapshot
    val chips = items.zipWithIndex.map { (a, i) =>
      val kind = Label(Texts.extension(a.name, a.mimeType))
      kind.getStyleClass.add("file-type")
      val name = Label(a.name)
      val size = Label(Texts.size(a.bytes.length.toLong))
      size.getStyleClass.add("file-size")
      val file = a.name
      val drop = quiet("close", i18n"Remove “$file”".now)(model.detach(i))
      drop.getStyleClass.add("chip-close")
      val chip = HBox(6, kind, name, size, drop)
      chip.setAlignment(Pos.CENTER_LEFT)
      chip.getStyleClass.addAll("attachment", "chip")
      chip
    }
    files.getChildren.setAll((chips :+ addFile)*)

  /** The mark of an account: its place among the accounts of the senders, six colours round (DESIGN.md 3). */
  private def accountMark(account: String): Int =
    val order = model.senders.snapshot.map(_.account).distinct
    order.indexOf(account) % 6 + 1

  private def title(subject: String): String = if subject.trim.isEmpty then i18n"New message".now else subject.trim

  private def senderCell(): ListCell[Sender] = new ListCell[Sender]:
    override def updateItem(item: Sender, empty: Boolean): Unit =
      super.updateItem(item, empty)
      if empty || item == null then
        setText(null)
        setGraphic(null)
      else
        setText(item.label)
        val dot = javafx.scene.shape.Circle(4)
        dot.getStyleClass.addAll("account-dot", s"account-${accountMark(item.account)}")
        setGraphic(dot)

  private def quiet(glyph: String, name: String)(action: => Unit): Button =
    val b = Button(null, Glyphs(glyph, 16))
    b.getStyleClass.add("quiet")
    b.setTooltip(Tooltip(name))
    b.setAccessibleText(name)
    b.setOnAction(_ => action)
    b

  private def grow(): Region =
    val r = Region()
    HBox.setHgrow(r, Priority.ALWAYS)
    r
