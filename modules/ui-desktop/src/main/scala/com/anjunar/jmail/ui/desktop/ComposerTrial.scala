package com.anjunar.jmail.ui.desktop

import javafx.scene.image.Image
import javafx.scene.paint.Color
import javafx.stage.Stage

import com.anjunar.jmail.presentation.ComposerModel
import com.anjunar.scalaee.property.Property
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import ember.editor.core.{CommandResult, EditorCommand, Point, RangeSelection, TextNode}
import ember.editor.list.{ListCommands, ListKind}
import ember.editor.richtext.{RichText, StandardMarks}
import ember.editor.table.{TableCommands, TableSize}

/** The composer of the delivered program, tried by its smoke test (14.5): the window opens with the editor of ember,
  * takes a bold word, a list and a table, is drawn in the light and the dark theme, and sends. On the FX thread;
  * throws what is wrong. `queued` is called once the message is in the outbox.
  */
object ComposerTrial:
  final val Greeting = "Schöne Grüße"
  final val Item     = "Ein Punkt der Liste"

  def run(model: ComposerModel)(queued: ComposerModel => Unit)(using I18nRuntime): Unit =
    val look   = Property("light")
    val theme  = Theme(look)
    val window = ComposerWindow(Stage(), model, theme, queued)
    window.show()
    try write(model, window, look)
    catch case e: Throwable => { window.window.close(); throw e }

  private def write(model: ComposerModel, window: ComposerWindow, look: Property[String]): Unit =
    val editor  = window.mailEditor.getOrElse(throw IllegalStateException(s"the editor did not open: ${window.problemText}"))
    val session = editor.component.session
    def dispatch[A](command: EditorCommand[A], value: A): Unit =
      val answer = session.dispatch(command, value).map(_.result)
      require(answer == Right(CommandResult.Handled), s"the editor refused ${command.name}: $answer")

    editor.focusStart()
    dispatch(RichText.InsertText, Greeting)
    val first = session.document.inDocumentOrder.collectFirst { case t: TextNode => t }.get
    session.update(_.select(RangeSelection(Point.textAfter(first.id, 0), Point.textBefore(first.id, first.text.length))): Unit)
    dispatch(RichText.ToggleMark, StandardMarks.Strong)
    session.update(_.select(RangeSelection.caret(Point.textBefore(first.id, first.text.length))): Unit)
    dispatch(RichText.InsertParagraph, ())
    dispatch(ListCommands.ToggleList, ListKind.Unordered)
    dispatch(RichText.InsertText, Item)
    dispatch(RichText.InsertParagraph, ())
    dispatch(ListCommands.ToggleList, ListKind.Unordered)
    dispatch(TableCommands.InsertTable, TableSize(2, 2, header = false))

    for dark <- Seq(false, true) do
      look.set(if dark then "dark" else "light")
      val root = window.window.getScene.getRoot
      for _ <- 1 to 2 do
        root.applyCss()
        root.layout()
      val place = editor.component.editor.view.scrollPane
      val seen  = colours(place.snapshot(null, null))
      val name  = if dark then "dark" else "light"
      require(seen.contains(Theme.colour("panel", dark)), s"the page is not drawn in the $name theme")
      require(seen.contains(Theme.colour("text", dark)), s"the text is not drawn in the $name theme")
    window.trySend()
    require(model.problem.get.isEmpty, s"the message cannot go: ${window.problemText}")

  private def colours(image: Image): Set[Color] =
    val pixels = image.getPixelReader
    (for y <- 0 until image.getHeight.toInt; x <- 0 until image.getWidth.toInt yield pixels.getArgb(x, y)).toSet
      .map(p => Color.rgb(p >> 16 & 0xff, p >> 8 & 0xff, p & 0xff))
