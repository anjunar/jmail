package com.anjunar.jmail.ui.desktop

import java.nio.file.Files

import javafx.geometry.{Insets, Pos}
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyCodeCombination, KeyCombination}
import javafx.scene.layout.{BorderPane, ColumnConstraints, FlowPane, GridPane, HBox, Priority, Region, VBox}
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
    f.setPromptText(prompt)
    f.textProperty().addListener((_, _, now) => value.set(now))
    f

  private val to      = field(model.draft.to, "name@example.org, …")
  private val cc      = field(model.draft.cc, "")
  private val bcc     = field(model.draft.bcc, "")
  private val subject = field(model.draft.subject, "")
  subject.textProperty().addListener((_, _, now) => stage.setTitle(title(now)))

  private val body = TextArea(model.draft.body.get)
  body.getStyleClass.add("composer-body")
  body.setWrapText(true)
  body.textProperty().addListener((_, _, now) => model.draft.body.set(now))
  VBox.setVgrow(body, Priority.ALWAYS)

  private val files = FlowPane(8, 8)
  files.managedProperty().bind(files.visibleProperty())

  private val problem = Label()
  problem.getStyleClass.add("error")
  problem.managedProperty().bind(problem.textProperty().isNotEmpty)
  problem.visibleProperty().bind(problem.managedProperty())

  private val note = Label()
  note.getStyleClass.add("card-meta")

  private val send = Button("Senden", Glyphs("send", 16, "on-accent"))
  send.getStyleClass.add("send")
  send.setTooltip(Tooltip("Senden (Strg+Eingabe)"))
  send.setOnAction(_ => model.send())
  private val save   = quiet("draft", "Entwurf speichern (Strg+S)")(saveDraft())
  private val attach = quiet("clip", "Datei anhängen …")(chooseFiles())
  private val bar = HBox(8, send, save, attach, grow(), note)
  bar.setAlignment(Pos.CENTER_LEFT)
  bar.getStyleClass.add("composer-bar")

  private val grid = GridPane()
  grid.setHgap(10)
  grid.setVgap(6)
  private val wide = ColumnConstraints()
  wide.setHgrow(Priority.ALWAYS)
  grid.getColumnConstraints.addAll(ColumnConstraints(), wide)
  Seq("Von" -> from, "An" -> to, "Kopie" -> cc, "Blindkopie" -> bcc, "Betreff" -> subject).zipWithIndex.foreach {
    case ((text, control), i) =>
      control.setMaxWidth(Double.MaxValue)
      val l = Label(text)
      l.getStyleClass.add("form-label")
      grid.add(l, 0, i)
      grid.add(control, 1, i)
  }
  grid.getStyleClass.add("composer-head")

  private val content = VBox(8, grid, files, problem, body)
  content.setPadding(Insets(12))
  private val root = BorderPane(content, bar, null, null, null)
  root.getStyleClass.add("composer")
  private val scene = Scene(root, 820, 680)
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
    model.saveDraft {
      case Right(()) => note.setText("Als Entwurf gespeichert")
      case Left(e)   => note.setText(s"Entwurf nicht gespeichert: ${Texts.errorText(e)}")
    }

  private def chooseFiles(): Unit =
    val chooser = FileChooser()
    chooser.setTitle("Datei anhängen")
    Option(chooser.showOpenMultipleDialog(stage)).foreach { list =>
      list.forEach { f =>
        val path = f.toPath
        try model.attach(path.getFileName.toString, Option(Files.probeContentType(path)).getOrElse(""), Files.readAllBytes(path))
        catch case e: java.io.IOException => problem.setText(s"„${path.getFileName}“ ließ sich nicht lesen.")
      }
    }

  private def showFiles(): Unit =
    val items = model.draft.attachments.snapshot
    files.setVisible(items.nonEmpty)
    files.getChildren.setAll(items.zipWithIndex.map { (a, i) =>
      val name = Label(s"${a.name}  ${Texts.size(a.bytes.length.toLong)}")
      val drop = quiet("close", s"„${a.name}“ entfernen")(model.detach(i))
      val chip = HBox(6, Glyphs("clip", 13, "muted"), name, drop)
      chip.setAlignment(Pos.CENTER_LEFT)
      chip.getStyleClass.add("attachment")
      chip
    }*)

  private def title(subject: String): String = if subject.trim.isEmpty then "Neue Nachricht" else subject.trim

  private def senderCell(): ListCell[Sender] = new ListCell[Sender]:
    override def updateItem(item: Sender, empty: Boolean): Unit =
      super.updateItem(item, empty)
      setText(if empty || item == null then null else item.label)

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
