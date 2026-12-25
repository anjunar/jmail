package com.anjunar.jmail.ui.desktop

import java.io.File
import javax.imageio.ImageIO

import javafx.scene.Scene
import javafx.scene.control.{Button, ScrollPane}
import javafx.scene.input.ContextMenuEvent
import javafx.scene.layout.{Region, VBox}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.domain.{Address, FolderRole, Timestamp}
import com.anjunar.jmail.presentation.{ConversationRow, FolderKey, MessageKey}

final class ThreadListSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

  private def talk(id: String, size: Int, current: Int): Seq[ConversationRow] =
    (0 until size).map { i =>
      val sent = i % 2 == 1
      ConversationRow(MessageKey(FolderKey("a1", if sent then "Sent" else "INBOX"), s"$id$i"),
        Seq(Address(Some(if sent then "Ada" else "Bob"), "x", "example.org")), Timestamp(1796000000000L + i * 3600000L), true,
        if sent then FolderRole.Sent else FolderRole.Inbox, "", i == current)
    }

  private final class Shown:
    var opened = Vector.empty[String]
    var asked  = Vector.empty[(String, Double)]
    val list   = ThreadList(r => opened :+= r.key.id, (r, x, _) => asked :+= (r.key.id, x))
    val root   = VBox(list)
    val scene  = Scene(root, 700, 600)
    scene.getStylesheets.setAll(Seq("jmail-tokens-light.css", "jmail.css").map(n => classOf[MailWindow].getResource(n).toExternalForm)*)
    def show(rows: Seq[ConversationRow]): Unit =
      list.show(rows)
      settle()
    def settle(): Unit =
      root.applyCss()
      root.layout()
    def lines: Int     = list.lookupAll(".thread-item").size
    def toggle: Button = list.lookup(".thread-toggle").asInstanceOf[Button]
    def pane: ScrollPane = list.lookup(".thread-scroll").asInstanceOf[ScrollPane]

  test("around the open message: its neighbours, at the ends the nearest, without one the newest"):
    val all = (0 until 22).toVector
    assert(ThreadList.around(all, 10) == Vector(9, 10, 11))
    assert(ThreadList.around(all, 0) == Vector(0, 1, 2))
    assert(ThreadList.around(all, 21) == Vector(19, 20, 21))
    assert(ThreadList.around(all, -1) == Vector(19, 20, 21))

  test("a short conversation shows as a whole, a message on its own shows none"):
    OnFx {
      val s = Shown()
      s.show(talk("m", 4, 3))
      assert(s.lines == 4 && s.toggle == null && s.list.isVisible)
      s.list.getChildren.get(1).fireEvent(ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 1, 1, 200, 300, false, null))
      assert(s.asked == Vector("m1" -> 200.0) && s.opened.isEmpty, "a right click asks for the menu and opens nothing")
      s.show(Nil)
      assert(!s.list.isVisible && !s.list.isManaged)
    }

  test("a long conversation is folded; unfolded it scrolls, stays so within it and folds with the next"):
    val s = OnFx {
      val s = Shown()
      s.show(talk("m", 22, 20))
      assert(s.lines == 3 && s.toggle.getText == "Alle 22 Nachrichten anzeigen")
      assert(s.list.getHeight < 120, s.list.getHeight)
      s.toggle.fire() // no layout here: the scroll has to see to it
      s
    }
    OnFx { // after the scroll to the open message
      assert(s.lines == 22)
      assert(s.list.getHeight < 230, s.list.getHeight)
      assert(s.pane.getVvalue == 1.0, s.pane.getVvalue)
      val rows = s.pane.getContent.asInstanceOf[VBox].getChildren
      assert(s.pane.getViewportBounds.getHeight >= ThreadList.OpenRows * rows.get(0).asInstanceOf[Region].getHeight - 8)
      rows.get(18).getOnMouseClicked.handle(null)
      assert(s.opened == Vector("m18"))
      val at = s.pane.getVvalue
      s.show(talk("m", 22, 18))
      assert(s.lines == 22 && s.pane.getVvalue == at)
      s.toggle.fire()
      s.settle()
      assert(s.lines == 3)
      s.toggle.fire()
      s.show(talk("n", 9, 8))
      assert(s.lines == 3 && s.toggle.getText == "Alle 9 Nachrichten anzeigen")
    }
