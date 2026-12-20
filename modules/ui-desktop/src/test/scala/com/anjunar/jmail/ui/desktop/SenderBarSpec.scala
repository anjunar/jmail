package com.anjunar.jmail.ui.desktop

import java.nio.charset.StandardCharsets.UTF_8

import javafx.scene.control.{Button, Label, TextArea, ToggleButton}
import javafx.stage.Stage

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.mime.{MimeCharsets, SenderDoubt}
import com.anjunar.jmail.presentation.MessageSource
import com.anjunar.scalaee.property.Property

final class SenderBarSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))
  test("the bar: away without a doubt, red for a forged sender, yellow for a second look"):
    OnFx {
      var asked = 0
      val bar   = SenderBar(() => asked += 1)
      assert(!bar.isVisible && !bar.isManaged)
      bar.show(Seq(SenderDoubt.NotFromDomain("bank.example"), SenderDoubt.RepliesElsewhere("x@evil.example")))
      val words = bar.lookupAll(".label").toArray.collect { case l: Label => l.getText }.toSeq
      assert(bar.isVisible && bar.getStyleClass.contains("danger") && words.contains("Der Absender ist vermutlich gefälscht."))
      assert(words.exists(_.contains("nicht von bank.example")) && words.exists(_.contains("x@evil.example")))
      bar.getChildren.get(2).asInstanceOf[Button].fire()
      assert(asked == 1)
      bar.show(Seq(SenderDoubt.RepliesElsewhere("x@evil.example")))
      assert(bar.getStyleClass.contains("warn") && !bar.getStyleClass.contains("danger"))
      bar.show(Nil)
      assert(!bar.isVisible)
    }

  test("the source window: everything or the head alone, never to be edited"):
    OnFx {
      val source = MessageSource.of("Hallo", "From: a@b.example\r\nSubject: Hallo\r\n\r\n<b>Text</b>\r\n".getBytes(UTF_8), MimeCharsets.builtin)
      val theme  = Theme(Property("light"))
      val window = SourceWindow(Stage(), source, theme)
      val root   = window.stage.getScene.getRoot
      val area   = root.lookup(".source-text").asInstanceOf[TextArea]
      assert(!area.isEditable && area.getText == "From: a@b.example\nSubject: Hallo\n\n<b>Text</b>\n")
      val heads = root.lookupAll(".toggle-button").toArray.collect { case b: ToggleButton => b }.find(_.getText == "Nur Kopfzeilen").get
      heads.fire()
      assert(area.getText == "From: a@b.example\nSubject: Hallo\n")
      heads.fire()
      assert(heads.isSelected)
      theme.close()
    }

  test("the file name comes from a subject a stranger wrote"):
    assert(SourceWindow.fileName("Re: Angebot / Frage?") == "Re Angebot Frage.eml")
    assert(SourceWindow.fileName("..\\..\\x") == "x.eml" || !SourceWindow.fileName("..\\..\\x").contains("\\"))
    assert(Seq("", " ", "CON", "com1", "\u202e").map(SourceWindow.fileName).forall(_ == "Nachricht.eml"))
    assert(SourceWindow.fileName("a" * 300).length == 84)
