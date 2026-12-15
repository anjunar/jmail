package com.anjunar.jmail.ui.desktop

import java.nio.file.Files

import javafx.geometry.{Insets, Pos}
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyCodeCombination, KeyCombination}
import javafx.scene.layout.{BorderPane, FlowPane, HBox, Priority, Region, StackPane, VBox}
import javafx.stage.{FileChooser, Stage}

import com.anjunar.jmail.presentation.{ComposerModel, ComposerState, Sender}
import com.anjunar.scalaee.property.Subscription

/** The composer's window (11.9, phase 3): sender, recipients, subject and files native; the text in a plain-text area,
  * the fallback of 11.9 until ember runs in JavaFX (XR-M6), which takes its place without touching the rest. Ctrl+Enter
  * sends, Ctrl+S saves the draft. `queued` hands the model to the main window, which offers to undo while the pause
  * lasts; `reopen` brings an undone message back.
  */
final class ComposerWindow(owner: Stage, model: ComposerModel, theme: Theme, queued: ComposerModel => Unit):
  private val stage = Stage()
  stage.initOwner(owner)
  private val initialBody    = model.draft.body.get
  private val initialSubject = model.draft.subject.get
  private val initialTo      = model.draft.to.get
  private var subscriptions = Vector.empty[Subscription]
  private var done = false

  private val from = ComboBox[Sender]()
  from.getItems.setAll(model.senders.snapshot*)
  from.setButtonCell(senderCell())
  from.setCellFactory(_ => senderCell())
  model.draft.sender.get.foreach(from.getSelectionModel.select)
  from.valueProperty().addListener((_, _, s) => model.draft.sender.set(Option(s)))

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
  body.textProperty().addListener((_, _, now) => model.draft.body.set(now))
  VBox.setVgrow(body, Priority.ALWAYS)

  private val files = FlowPane(6, 6)
  files.setAlignment(Pos.CENTER_LEFT)
  // "Datei anhängen" is a dashed mark beside the files, and the window takes dropped files (7.7).
  private val addFile = Button("Datei anhängen", Glyphs("clip", 14, "muted"))
  addFile.getStyleClass.add("attach-add")
  addFile.setOnAction(_ => chooseFiles())

  private val problem = Label()
  problem.getStyleClass.add("error")
  problem.managedProperty().bind(problem.textProperty().isNotEmpty)
  problem.visibleProperty().bind(problem.managedProperty())

  private val note = Label()
  note.getStyleClass.add("card-meta")

  private val send = Button("Senden", Glyphs("send", 16))
  send.getStyleClass.add("send")
  private val sendKeys = Label("Strg+Enter")
  sendKeys.getStyleClass.add("kbd")
  send.setGraphic(HBox(8, Glyphs("send", 16), Label("Senden"), sendKeys))
  send.setText(null)
  send.setTooltip(Tooltip("Senden (Strg+Enter)"))
  send.setOnAction(_ => model.send())
  private val discard = Button("Verwerfen")
  discard.getStyleClass.add("plain")
  discard.setOnAction(_ =>
    done = true
    stage.close())
  private val save = Button("Entwurf speichern")
  save.getStyleClass.add("plain")
  save.setTooltip(Tooltip("Entwurf speichern (Strg+S)"))
  save.setOnAction(_ => saveDraft())
  private val saved = Glyphs("check", 14, "muted")
  saved.setVisible(false)
  private val bar = HBox(6, send, discard, save, grow(), saved, note)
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

  private val bccRow = row("Blindkopie", bcc)
  bccRow.setVisible(model.draft.bcc.get.nonEmpty)
  private val bccToggle = Button("Blindkopie")
  bccToggle.getStyleClass.add("link-button")
  bccToggle.setOnAction(_ =>
    bccRow.setVisible(!bccRow.isVisible)
    if bccRow.isVisible then bcc.requestFocus())
  private val sender = HBox(from)
  HBox.setHgrow(sender, Priority.ALWAYS)
  private val fileRow = HBox(files)
  files.getChildren.add(addFile)
  private val filesRow = row("Anhänge", fileRow)
  filesRow.getStyleClass.add("files-row")
  private val head = VBox(
    row("Von", sender, bccToggle),
    row("An", to),
    row("Kopie", cc),
    bccRow,
    row("Betreff", subject),
    filesRow)
  subject.getStyleClass.add("composer-subject")

  // The format strip of 7.7: what formats comes with the editor of ember; until then only "Nur Text" is there.
  private def formatButton(node: javafx.scene.Node, name: String): Button =
    val b = Button(null, node)
    b.getStyleClass.addAll("quiet", "format")
    b.setTooltip(Tooltip(s"$name: kommt mit dem neuen Editor"))
    b.setAccessibleText(name)
    b.setDisable(true)
    b
  private def letter(text: String, style: String): Label =
    val l = Label(text)
    l.getStyleClass.addAll("format-letter", style)
    l
  private val formatted = ToggleButton("Formatiert")
  formatted.setDisable(true)
  private val plain = ToggleButton("Nur Text")
  plain.setSelected(true)
  plain.setOnAction(_ => plain.setSelected(true))
  private val segments = HBox(formatted, plain)
  segments.getStyleClass.add("segments")
  private val strip = HBox(2,
    formatButton(letter("B", "bold"), "Fett"), formatButton(letter("I", "italic"), "Kursiv"),
    formatButton(letter("U", "underline"), "Unterstrichen"), formatButton(Glyphs("listBullet", 16), "Aufzählung"),
    formatButton(Glyphs("listNumber", 16), "Nummerierung"), formatButton(Glyphs("quote", 16), "Zitat"),
    formatButton(Glyphs("link", 16), "Link"), formatButton(Glyphs("image", 16), "Bild"),
    formatButton(Glyphs("eraser", 16), "Formatierung entfernen"), grow(), segments)
  strip.setAlignment(Pos.CENTER_LEFT)
  strip.getStyleClass.add("format-strip")

  private val content = VBox(head, strip, problem, body)
  problem.getStyleClass.add("composer-problem")
  private val card = BorderPane(content, null, null, bar, null)
  card.getStyleClass.addAll("card", "composer-card")
  private val root = StackPane(card)
  root.getStyleClass.add("composer")
  root.setOnDragOver { e =>
    if e.getDragboard.hasFiles then e.acceptTransferModes(javafx.scene.input.TransferMode.COPY)
    e.consume()
  }
  root.setOnDragDropped { e =>
    val board = e.getDragboard
    if board.hasFiles then board.getFiles.forEach(f => attachFile(f.toPath))
    e.setDropCompleted(board.hasFiles)
    e.consume()
  }

  private val scene = Scene(root, 860, 720)
  theme.dress(scene)
  stage.setScene(scene)
  stage.setTitle(title(model.draft.subject.get))
  stage.getIcons.setAll(owner.getIcons)

  scene.getAccelerators.put(KeyCodeCombination(KeyCode.ENTER, KeyCombination.SHORTCUT_DOWN), () => model.send())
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

  stage.setOnCloseRequest { e =>
    if !done && dirty && !confirmClose() then e.consume()
  }
  stage.setOnHidden(_ => close())

  def show(): Unit =
    stage.show()
    javafx.application.Platform.runLater(() =>
      if to.getText.isEmpty then to.requestFocus()
      else
        body.requestFocus()
        body.positionCaret(0))

  private def close(): Unit =
    subscriptions.foreach(_.close())
    subscriptions = Vector.empty
    theme.forget(scene)

  private def dirty: Boolean =
    model.draft.body.get != initialBody || model.draft.subject.get != initialSubject || model.draft.to.get != initialTo ||
      model.draft.attachments.size > 0

  /** Leaving with changes: save as a draft, throw away, or stay. */
  private def confirmClose(): Boolean =
    val dialog = Alert(Alert.AlertType.CONFIRMATION)
    dialog.initOwner(stage)
    theme.dress(dialog.getDialogPane.getScene)
    dialog.setTitle("Verfassen")
    dialog.setHeaderText("Die Nachricht ist nicht gesendet.")
    dialog.setContentText("Als Entwurf speichern?")
    val keep    = ButtonType("Entwurf speichern", ButtonBar.ButtonData.YES)
    val discard = ButtonType("Verwerfen", ButtonBar.ButtonData.NO)
    val stay    = ButtonType("Abbrechen", ButtonBar.ButtonData.CANCEL_CLOSE)
    dialog.getButtonTypes.setAll(keep, discard, stay)
    val answer = dialog.showAndWait()
    if answer.isPresent && answer.get == keep then
      model.saveDraft(_ => ())
      true
    else answer.isPresent && answer.get == discard

  private def saveDraft(): Unit =
    note.setText("Speichert …")
    saved.setVisible(false)
    model.saveDraft {
      case Right(()) =>
        saved.setVisible(true)
        note.setText(s"Entwurf gespeichert, ${Texts.clock(System.currentTimeMillis())}")
      case Left(e) => note.setText(s"Entwurf nicht gespeichert: ${Texts.errorText(e)}")
    }

  private def chooseFiles(): Unit =
    val chooser = FileChooser()
    chooser.setTitle("Datei anhängen")
    Option(chooser.showOpenMultipleDialog(stage)).foreach { list =>
      list.forEach(f => attachFile(f.toPath))
    }

  private def attachFile(path: java.nio.file.Path): Unit =
    try
      if Files.isRegularFile(path) then
        model.attach(path.getFileName.toString, Option(Files.probeContentType(path)).getOrElse(""), Files.readAllBytes(path))
    catch case e: java.io.IOException => problem.setText(s"„${path.getFileName}“ ließ sich nicht lesen.")

  private def showFiles(): Unit =
    val items = model.draft.attachments.snapshot
    val chips = items.zipWithIndex.map { (a, i) =>
      val kind = Label(Texts.extension(a.name, a.mimeType))
      kind.getStyleClass.add("file-type")
      val name = Label(a.name)
      val size = Label(Texts.size(a.bytes.length.toLong))
      size.getStyleClass.add("file-size")
      val drop = quiet("close", s"„${a.name}“ entfernen")(model.detach(i))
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

  private def title(subject: String): String = if subject.trim.isEmpty then "Neue Nachricht" else subject.trim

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
