package com.anjunar.jmail.ui.desktop

import java.util.Locale

import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import javafx.stage.Stage

import com.anjunar.jmail.presentation.TrustedSendersModel
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** "Trusted addresses": whose external images show without asking (11.8), and the way to add and remove them. */
final class TrustedSendersDialog(owner: Stage, theme: Theme, model: TrustedSendersModel)(using I18nRuntime):
  import TrustedSendersDialog.*

  private val dialog = Dialog[ButtonType]()
  dialog.initOwner(owner)
  Dialogs.dress(dialog, theme)
  dialog.setTitle(i18n"Trusted addresses".now)
  dialog.setHeaderText(i18n"Senders you trust".now)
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
  list.setPlaceholder(Label(i18n"No trusted address yet".now))
  list.setPrefSize(Width, 220)
  VBox.setVgrow(list, Priority.ALWAYS)

  private[desktop] val field = TextField()
  field.setPromptText("name@example.org")
  HBox.setHgrow(field, Priority.ALWAYS)
  private[desktop] val add = Button(i18n"Add".now)
  add.setOnAction(_ => addTyped())
  private[desktop] val error = Label()
  error.getStyleClass.add("error")
  error.setWrapText(true)
  error.setMaxWidth(Width)
  error.managedProperty().bind(error.textProperty().isNotEmpty)
  error.visibleProperty().bind(error.managedProperty())

  private[desktop] val remove = Button(i18n"Remove".now)
  remove.setOnAction(_ => removeSelected())

  private val content = VBox(10, note(explanation), HBox(8, field, add), error, list, HBox(remove))
  if !model.editable then content.getChildren.add(0, note(readOnly))
  dialog.getDialogPane.setContent(content)
  dialog.getDialogPane.getButtonTypes.add(ButtonType(i18n"Close".now, ButtonBar.ButtonData.CANCEL_CLOSE))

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
        case Left(address) => error.setText(i18n"“$address” is not a complete email address.".now)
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

  private def explanation(using I18nRuntime): String =
    i18n"JMail shows external images in messages from these senders without asking. Once removed, they are blocked again.".now

  private def readOnly(using I18nRuntime): String =
    i18n"JMail cannot save its settings right now, so the list can only be viewed.".now
