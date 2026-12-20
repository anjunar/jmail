package com.anjunar.jmail.ui.desktop

import javafx.event.Event
import javafx.scene.control.{ComboBox, TextArea, ToggleButton}
import javafx.scene.input.{KeyCode, KeyEvent}
import javafx.stage.Stage

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.mime.{MimeCharsets, MimeParser, MimeWriter}
import com.anjunar.jmail.presentation.{ComposerModel, DraftKeeper, KeptDraft, Sender}
import com.anjunar.jmail.spi.testkit.{ManualAppThread, MemoryAppFiles, MemoryLog, OffAppTasks}
import com.anjunar.jmail.store.SqliteMailStore
import com.anjunar.scalaee.property.Property
import ember.editor.core.{Point, RangeSelection, TextNode}
import ember.editor.richtext.{RichText, StandardMarks}

/** The composer's window with the editor of ember and with plain text (11.9). */
final class ComposerWindowSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

  private final class Open(val model: ComposerModel):
    val look          = Property("light")
    private val theme = Theme(look)
    val window = ComposerWindow(Stage(), model, theme, _ => ())
    window.show()
    layout()
    def layout(): Unit =
      window.window.getScene.getRoot.applyCss()
      window.window.getScene.getRoot.layout()
    def editor: MailEditor = window.mailEditor.get
    def mode(name: String): Unit =
      val button = window.window.getScene.getRoot.lookupAll(".toggle-button").toArray.collect {
        case b: ToggleButton if b.getText == name => b
      }.head
      button.fire()
      layout()
    def write(text: String): Unit =
      editor.focusStart()
      editor.component.session.dispatch(RichText.InsertText, text)
    /** Makes the first run of the text bold. */
    def bold(): Unit =
      val session = editor.component.session
      val first = session.document.inDocumentOrder.collectFirst { case t: TextNode => t }.get
      session.update(_.select(RangeSelection(Point.textAfter(first.id, 0), Point.textBefore(first.id, first.text.length))): Unit)
      session.dispatch(RichText.ToggleMark, StandardMarks.Strong)
    def isBold: Boolean = editor.component.session.document.inDocumentOrder.exists {
      case t: TextNode => t.marks.contains(StandardMarks.Strong.markId)
      case _           => false
    }
    /** Chooses the sender with this place in the list of senders. */
    def from(index: Int): Unit =
      window.window.getScene.getRoot.lookup(".sender-box").asInstanceOf[ComboBox[Sender]].setValue(model.senders.snapshot(index))
    def press(code: KeyCode): Unit =
      val target = window.window.getScene.getFocusOwner
      Event.fireEvent(target, KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, true, false, false))
    def close(): Unit =
      window.window.close()
      theme.close()

  private def opened[A](format: String, body: String = "")(test: Open => A): A = OnFx {
    val model = ComposerFixture.model(format)
    if body.nonEmpty then model.draft.body.set(body)
    val open = Open(model)
    try test(open) finally open.close()
  }

  test("a formatted draft opens in the editor with its text; what is written reaches the draft as document and text"):
    opened("html", "\n\n-- \nAda\n\nBob schrieb:\n> Kommst du?\n") { o =>
      assert(o.model.draft.formatted.get && o.window.mailEditor.isDefined)
      assert(o.model.draft.body.get == "\n\n-- \nAda\n\nBob schrieb:\n\n> Kommst du?")
      o.write("Ja, gern.")
      o.editor.component.flushChanges()
      assert(o.model.draft.body.get == "Ja, gern.\n\n-- \nAda\n\nBob schrieb:\n\n> Kommst du?")
      assert(o.model.draft.document.get.exists(_.contains("Ja, gern.")))
    }

  test("compose.format plain opens the text area, and the draft has no document"):
    opened("plain", "Hallo") { o =>
      assert(!o.model.draft.formatted.get && o.window.mailEditor.isEmpty && o.model.draft.document.get.isEmpty)
    }

  test("to plain text and back: the formatting returns while the text is the same, a changed text starts anew"):
    opened("html", "Hallo Bob") { o =>
      o.bold()
      o.mode("Nur Text")
      assert(!o.model.draft.formatted.get && o.window.mailEditor.isEmpty && o.model.draft.body.get == "Hallo Bob")
      o.mode("Formatiert")
      assert(o.model.draft.formatted.get && o.isBold)
      o.mode("Nur Text")
      o.model.draft.body.set("Hallo Eva")
      o.mode("Formatiert")
      assert(!o.isBold && o.editor.text == "Hallo Eva")
    }

  test("another sender: the signature changes in the editor's document and in the plain text"):
    opened("html") { o =>
      o.write("Hallo")
      o.editor.component.flushChanges()
      assert(o.model.draft.body.get == "Hallo\n\n-- \nAda")
      o.from(1)
      assert(o.model.draft.body.get == "Hallo" && o.editor.text == "Hallo", o.model.draft.body.get)
      o.from(0)
      assert(o.model.draft.body.get == "Hallo\n\n-- \nAda" && o.model.draft.document.get.exists(_.contains("Ada")))
      assert(o.model.draft.html.get.exists(_.contains("Ada")))
    }
    opened("plain") { o =>
      def area = o.window.window.getScene.getRoot.lookup(".composer-body").asInstanceOf[TextArea]
      assert(area.getText == "\n\n-- \nAda")
      o.from(1)
      assert(area.getText.isEmpty && o.model.draft.body.get.isEmpty)
      o.from(0)
      assert(area.getText == "\n\n-- \nAda" && o.model.draft.body.get == "\n\n-- \nAda")
    }

  test("the text stands in the colours of the theme, and follows it while one writes"):
    opened("html") { o =>
      o.write("Hallo")
      def page = o.editor.component.editor.view.theme
      assert(page.background == Theme.colour("panel", dark = false) && page.textColor == Theme.colour("text", dark = false))
      val before = o.editor.document
      o.look.set("dark")
      o.layout()
      assert(page.isDark && page.background == Theme.colour("panel", dark = true) && page.textColor == Theme.colour("text", dark = true))
      o.write("Und: ")
      assert(o.editor.text.startsWith("Und: Hallo") && before != o.editor.document)
      o.look.set("light")
      assert(!page.isDark)
    }

  test("a message taken back opens again with its formatting"):
    val model = OnFx {
      val o = Open(ComposerFixture.model("html"))
      o.write("Wichtig")
      o.bold()
      o.window.window.close()
      o.model
    }
    OnFx {
      val again = Open(model)
      try assert(again.isBold && again.editor.text.startsWith("Wichtig")) finally again.close()
    }

  test("from the editor to the bytes of the mail and back through JMail's own reader: text and HTML"):
    opened("html", "\n\nBob schrieb:\n> Kommst du?") { o =>
      o.write("Schöne Grüße")
      o.bold()
      o.editor.component.flushChanges()
      o.model.draft.to.set("bob@example.org")
      val message = o.model.check().fold(m => fail(m.key), _._2)
      val read = MimeParser.parse(MimeWriter.write(message), MimeCharsets.builtin)
      assert(read.root.contentType.mimeType == "multipart/alternative")
      assert(read.plainText.map(_.replace("\r\n", "\n").trim).contains("Schöne Grüße\n\nBob schrieb:\n\n> Kommst du?"))
      val html = read.htmlText.get
      assert(html.contains("<strong>Schöne Grüße</strong></p>") && html.contains(">Bob schrieb:</p>"))
      assert(html.contains("<blockquote type=\"cite\" style=\"margin:0 0 0 4px;") && html.contains(">Kommst du?</p></blockquote>"), html)
      assert(html.startsWith("<!DOCTYPE html>"))
      o.mode("Nur Text")
      assert(o.model.check().map(_._2.html) == Right(None))
    }

  test("a draft from the server opens from its HTML; what has no place in the editor is said"):
    def draft(html: String)(test: Open => Unit): Unit = OnFx {
      val model = ComposerFixture.model("html")
      model.draft.body.set("Hallo Bob")
      model.draft.html.set(Some(html))
      val o = Open(model)
      try test(o) finally o.close()
    }
    draft("<html><head><style>p { color: red }</style></head><body><p class=\"x\">Hallo <b>Bob</b></p><blockquote><p>Kommst du?</p></blockquote></body></html>") { o =>
      assert(o.isBold && o.editor.text == "Hallo Bob\n\n> Kommst du?" && o.window.problemText.isEmpty)
    }
    draft("<p>Hallo <b>Bob</b></p>") { o =>
      assert(o.isBold && o.window.problemText.isEmpty)
      o.mode("Nur Text")
      o.model.draft.body.set("Neu")
      o.mode("Formatiert")
      assert(o.editor.text == "Neu" && !o.isBold, "the HTML of before does not come back")
    }
    draft("<p>Hallo <img src=\"cid:i1\" alt=\"Dach\"></p>") { o =>
      assert(o.window.problemText.nonEmpty && o.editor.text.startsWith("Hallo"))
    }

  test("Ctrl+Enter sends from within the editor"):
    opened("html") { o =>
      o.write("Hallo")
      assert(o.window.window.getScene.getFocusOwner != null)
      o.press(KeyCode.ENTER)
      assert(o.model.problem.get.map(_.key).contains("compose.noRecipient"))
      assert(o.model.draft.body.get.startsWith("Hallo"))
    }

  test("the main window closes with a composer open: the composer goes with it, and nothing is thrown"):
    OnFx {
      val thrown = collection.mutable.Buffer[Throwable]()
      val thread = Thread.currentThread()
      val before = thread.getUncaughtExceptionHandler
      thread.setUncaughtExceptionHandler((_, e) => thrown += e)
      try
        val owner = Stage()
        owner.show()
        val theme  = Theme(Property("light"))
        val window = ComposerWindow(owner, ComposerFixture.model("html"), theme, _ => ())
        window.show()
        window.mailEditor.get.focusStart()
        owner.close()
        theme.close()
        assert(!window.window.isShowing && window.mailEditor.forall(_.component.isDisposed))
        assert(thrown.isEmpty, thrown.map(_.getMessage))
      finally thread.setUncaughtExceptionHandler(before)
    }

  test("JMail ends with a composer open: the last words are kept, and its next run opens them with their formatting"):
    val files = MemoryAppFiles()
    files.dataDirectory = Some(java.nio.file.Files.createTempDirectory("jmail-kept").toString)
    val app   = ManualAppThread()
    val tasks = OffAppTasks(app)
    val store = SqliteMailStore(files, tasks, app, MemoryLog())
    def keeper = DraftKeeper(store, tasks, app, MemoryLog(), _ => ())
    def kept(): Seq[KeptDraft] =
      var found = Seq.empty[KeptDraft]
      keeper.load(ds => found = ds)
      app.runAll()
      found
    try
      OnFx {
        val untouched = Open(ComposerFixture.model("html", Some(keeper)))
        untouched.close()
        val o = Open(ComposerFixture.model("html", Some(keeper)))
        o.write("Wichtig")
        o.bold()
        o.window.window.close()
      }
      app.runAll()
      val Seq(found) = kept(): @unchecked
      OnFx {
        val model = ComposerFixture.model("html", Some(keeper))
        model.restore(found)
        val again = Open(model)
        try assert(model.unsaved && again.isBold && again.editor.text.startsWith("Wichtig")) finally again.close()
      }
    finally store.close()

  test("a document the editor cannot read: the draft stays plain text"):
    OnFx {
      val model = ComposerFixture.model("html")
      model.draft.body.set("Hallo")
      model.draft.document.set(Some("{\"kein\": \"Dokument\"}"))
      val o = Open(model)
      try assert(o.window.mailEditor.isEmpty && !model.draft.formatted.get && model.draft.body.get == "Hallo")
      finally o.close()
    }
