package com.anjunar.jmail.ui.desktop

import java.io.IOException
import java.nio.file.Files

import javafx.geometry.Pos
import javafx.scene.Scene
import javafx.scene.control.{Button, Label, TextArea, ToggleButton, ToggleGroup}
import javafx.scene.input.{Clipboard, ClipboardContent, KeyCode, KeyEvent}
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import javafx.stage.{FileChooser, Stage}

import com.anjunar.jmail.presentation.MessageSource

/** The source of a message in a window of its own: every header field and the body as they came, as text and nothing
  * else. The whole of it can be saved as `.eml`, byte for byte.
  */
final class SourceWindow(owner: Stage, source: MessageSource, theme: Theme):
  val stage: Stage = Stage()

  private val text = TextArea()
  text.setEditable(false)
  text.getStyleClass.add("source-text")
  VBox.setVgrow(text, Priority.ALWAYS)

  private val group = ToggleGroup()
  private val all   = choice("Alles")(source.text)
  private val heads = choice("Nur Kopfzeilen")(source.headers)
  private val parts = HBox(all, heads)
  parts.getStyleClass.add("segments")
  parts.setMaxHeight(Region.USE_PREF_SIZE)

  private val note = Label(if source.cut then s"Zu sehen ist der Anfang; die Nachricht hat ${Texts.size(source.bytes.length)}." else Texts.size(source.bytes.length))
  note.getStyleClass.add("card-meta")
  private val gap = Region()
  HBox.setHgrow(gap, Priority.ALWAYS)
  private val copy = Button("Kopieren")
  copy.setOnAction { _ =>
    val content = ClipboardContent()
    content.putString(text.getText)
    Clipboard.getSystemClipboard.setContent(content)
  }
  private val save = Button("Speichern …")
  save.setOnAction(_ => saveAs())
  private val bar = HBox(8, parts, note, gap, copy, save)
  bar.setAlignment(Pos.CENTER_LEFT)

  private val root = VBox(8, bar, text)
  root.getStyleClass.add("source")
  private val scene = Scene(root, 860, 640)
  scene.addEventFilter(KeyEvent.KEY_PRESSED, e => if e.getCode == KeyCode.ESCAPE then stage.close())
  theme.dress(scene)

  stage.initOwner(owner)
  stage.getIcons.setAll(owner.getIcons)
  stage.setTitle(s"Quelltext: ${if source.subject.trim.nonEmpty then source.subject else "(kein Betreff)"}")
  stage.setMinWidth(560)
  stage.setMinHeight(320)
  stage.setScene(scene)
  stage.setOnHidden(_ => theme.forget(scene))
  all.fire()

  def show(): Unit =
    stage.show()
    text.requestFocus()

  private def choice(name: String)(shown: => String): ToggleButton =
    val b = ToggleButton(name)
    b.setToggleGroup(group)
    b.setOnAction { _ =>
      b.setSelected(true) // one of the two is always chosen
      text.setText(shown)
      text.positionCaret(0)
      text.setScrollTop(0)
    }
    b

  private def saveAs(): Unit =
    val chooser = FileChooser()
    chooser.setTitle("Quelltext speichern")
    chooser.setInitialFileName(SourceWindow.fileName(source.subject))
    chooser.getExtensionFilters.add(FileChooser.ExtensionFilter("E-Mail (*.eml)", "*.eml"))
    Option(chooser.showSaveDialog(stage)).foreach { file =>
      try
        val _ = Files.write(file.toPath, source.bytes)
        note.setText(s"Gespeichert: ${file.getName}")
      catch case _: IOException => note.setText(s"„${file.getName}“ ließ sich nicht speichern.")
    }

object SourceWindow:
  /** A file name from a subject, which a stranger wrote: no paths, no control characters, no endless names. */
  def fileName(subject: String): String =
    val clean = subject.map(c => if c < ' ' || Character.getType(c) == Character.FORMAT || "\\/:*?\"<>|".indexOf(c.toInt) >= 0 then ' ' else c)
      .trim.replaceAll(" +", " ").take(80).dropWhile(_ == '.').trim
    val device = clean.takeWhile(_ != '.').trim.toUpperCase(java.util.Locale.ROOT)
    val taken  = Set("CON", "PRN", "AUX", "NUL")(device) || (device.length == 4 && (device.startsWith("COM") || device.startsWith("LPT")))
    (if clean.isEmpty || taken then "Nachricht" else clean) + ".eml"
