package com.anjunar.jmail.ui.desktop

import javafx.scene.control.{ButtonType, Dialog, Label}
import javafx.scene.layout.{BorderPane, StackPane}
import javafx.stage.{Stage, StageStyle}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.scalaee.property.Property

final class WindowFrameSpec extends AnyFunSuite:
  test("JMail draws its frame on Windows and macOS; an explicit choice stays"):
    assert(WindowFrame.ownFrame(None, "Windows 11") && WindowFrame.ownFrame(None, "Mac OS X"))
    assert(!WindowFrame.ownFrame(None, "Linux") && !WindowFrame.ownFrame(None, "FreeBSD"))
    assert(!WindowFrame.ownFrame(Some("false"), "Windows 11") && !WindowFrame.ownFrame(Some("true"), "Linux"))

  test("a window with a header shows its title there, and follows it"):
    OnFx {
      val stage   = Stage()
      val content = StackPane()
      stage.setTitle("Neue Nachricht")
      WindowFrame.titled(stage, content) match
        case root: BorderPane =>
          assert(root.getCenter eq content)
          val title = root.lookup(".window-title").asInstanceOf[Label]
          assert(title.getText == "Neue Nachricht")
          stage.setTitle("Angebot")
          assert(title.getText == "Angebot" && stage.getStyle == StageStyle.EXTENDED)
        case other => fail(s"no header: $other")
    }

  test("a dialog has its title in the header and its header text below, when it has one"):
    OnFx {
      val theme  = Theme(Property("light"))
      val dialog = Dialog[ButtonType]()
      try
        Dialogs.dress(dialog, theme)
        dialog.setTitle("Konto entfernen")
        val header  = dialog.getDialogPane.getHeader
        val heading = header.lookup(".dialog-heading").asInstanceOf[Label]
        assert(header.lookup(".window-title").asInstanceOf[Label].getText == "Konto entfernen")
        assert(!heading.isManaged)
        dialog.setHeaderText("„Privat“ entfernen?")
        assert(heading.isManaged && heading.getText == "„Privat“ entfernen?")
        assert(dialog.getDialogPane.getScene.getWindow.asInstanceOf[Stage].getStyle == StageStyle.EXTENDED)
      finally theme.close()
    }

  test("KDE is known by its desktop variables"):
    assert(WindowFrame.kde(Some("KDE"), None) && WindowFrame.kde(Some("ubuntu:kde"), None) && WindowFrame.kde(None, Some("true")))
    assert(!WindowFrame.kde(Some("GNOME"), None) && !WindowFrame.kde(None, None))
