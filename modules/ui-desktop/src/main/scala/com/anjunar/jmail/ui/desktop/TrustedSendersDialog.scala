package com.anjunar.jmail.ui.desktop

import java.util.Locale

import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import javafx.stage.Stage

import com.anjunar.jmail.presentation.TrustedSendersModel
import com.anjunar.scalaee.property.Subscription

/** "Vertraute Adressen": whose external images show without asking (11.8), and the way to add and remove them. */
final class TrustedSendersDialog(owner: Stage, theme: Theme, model: TrustedSendersModel):
  import TrustedSendersDialog.*

  private val dialog = Dialog[ButtonType]()
  dialog.initOwner(owner)
  Dialogs.dress(dialog, theme)
  dialog.setTitle("Vertraute Adressen")
  dialog.setHeaderText("Absender, denen du vertraust")
  dialog.setResizable(true)

  private def note(text: String): Label =
    val l = Label(text)
    l.setWrapText(true)
    l.setPrefWidth(Width)
    l.setMinHeight(Region.USE_PREF_SIZE)
    l

  private[desktop] val list = ListView[String]()
  list.getStyleClass.add("account-list")
  list.getSelectionModel.setSelectionMode(SelectionMode.MULTIPLE)
  list.setPlaceholder(Label("Noch keine vertraute Adresse"))
  list.setPrefSize(Width, 220)
  VBox.setVgrow(list, Priority.ALWAYS)

  private[desktop] val field = TextField()
  field.setPromptText("name@example.org")
  HBox.setHgrow(field, Priority.ALWAYS)
  private[desktop] val add = Button("Hinzufügen")
  add.setOnAction(_ => addTyped())
  private[desktop] val error = Label()
  error.getStyleClass.add("error")
  error.setWrapText(true)
  error.setMaxWidth(Width)
  error.managedProperty().bind(error.textProperty().isNotEmpty)
  error.visibleProperty().bind(error.managedProperty())

  private[desktop] val remove = Button("Entfernen")
  remove.setOnAction(_ => removeSelected())

  private val content = VBox(10, note(Explanation), HBox(8, field, add), error, list, HBox(remove))
  if !model.editable then content.getChildren.add(0, note(ReadOnly))
  dialog.getDialogPane.setContent(content)
  dialog.getDialogPane.getButtonTypes.add(ButtonType("Schließen", ButtonBar.ButtonData.CANCEL_CLOSE))

  // Enter in the field adds; the dialog stays open.
  field.setOnKeyPressed { e =>
    if e.getCode == KeyCode.ENTER then
      addTyped()
      e.consume()
  }
  field.textProperty().addListener((_, _, _) =>
    error.setText("")
    enable())
  list.setOnKeyPressed { e =>
    if e.getCode == KeyCode.DELETE then
      removeSelected()
      e.consume()
  }
  list.getSelectionModel.selectedItemProperty().addListener((_, _, _) => enable())
  private val follow: Subscription = model.addresses.onChange(_ => show())
  show()
  javafx.application.Platform.runLater(() => field.requestFocus())

  def pane: DialogPane = dialog.getDialogPane

  def showAndWait(): Unit =
    try { val _ = dialog.showAndWait() }
    finally close()

  def close(): Unit = follow.close()

  private def addTyped(): Unit =
    if !add.isDisabled then
      model.add(field.getText) match
        case Left(part) => error.setText(s"„$part“ ist keine vollständige E-Mail-Adresse.")
        case Right(added) =>
          field.clear()
          list.getSelectionModel.clearSelection()
          list.getItems.toArray(Array.empty[String]).filter(i => TrustedSendersModel.covers(added, i))
            .foreach { i =>
              list.getSelectionModel.select(i)
              list.scrollTo(i)
            }

  private def removeSelected(): Unit =
    if !remove.isDisabled then model.remove(list.getSelectionModel.getSelectedItems.toArray(Array.empty[String]).toSeq)

  /** In the order of the alphabet, whatever the order they were added in. */
  private def show(): Unit =
    list.getSelectionModel.clearSelection()
    list.getItems.setAll(model.addresses.snapshot.sortBy(_.toLowerCase(Locale.ROOT))*)
    enable()

  private def enable(): Unit =
    field.setDisable(!model.editable)
    add.setDisable(!model.editable || field.getText.trim.isEmpty)
    remove.setDisable(!model.editable || list.getSelectionModel.getSelectedItem == null)

object TrustedSendersDialog:
  private final val Width = 460.0

  private val Explanation =
    "JMail zeigt externe Bilder in Nachrichten dieser Absender, ohne zu fragen. Nach dem Entfernen werden sie wieder blockiert."

  private val ReadOnly =
    "JMail kann seine Einstellungen gerade nicht speichern. Deshalb lässt sich die Liste jetzt nur ansehen."
