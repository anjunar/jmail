package com.anjunar.jmail.ui.desktop

import javafx.scene.control.{Menu, MenuItem, SeparatorMenuItem}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.presentation.{ComposeKind, FolderKey, MessageKey, MessageState, MoveTarget}
import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime

final class MessageMenuSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

  private val key     = MessageKey(FolderKey("a1", "INBOX"), "m1")
  private val targets = Seq(MoveTarget(FolderKey("a1", "Trash"), FolderRole.Trash, Seq("Trash")),
    MoveTarget(FolderKey("a1", "Archiv/20_25"), FolderRole.None, Seq("Archiv", "20_25")))

  private def texts(items: Seq[MenuItem]): Seq[String] =
    items.map { case _: SeparatorMenuItem => "-"; case i => i.getText }

  test("the menu says what happens to this message and asks for it"):
    OnFx {
      var asked = Vector.empty[MessageCommand]
      val items = MessageMenu.items(MessageState(key, seen = false, flagged = true, draft = false), targets, archive = false)(asked :+= _)
      assert(texts(items) == Seq("Antworten", "Allen antworten", "Weiterleiten", "-", "Als gelesen markieren", "Markierung entfernen", "-",
        "Archivieren", "Verschieben nach", "Löschen", "-", "Quelltext anzeigen"))
      assert(items.filter(_.isDisable).map(_.getText) == Seq("Archivieren"), "without an archive")
      val move = items.collectFirst { case m: Menu => m }.get
      assert(move.getItems.toArray.toSeq.collect { case i: MenuItem => i.getText } == Seq("Papierkorb", "Archiv / 20_25"))
      assert(!move.getItems.get(1).isMnemonicParsing)
      move.getItems.get(1).fire()
      items.filterNot(i => i.isInstanceOf[Menu] || i.isInstanceOf[SeparatorMenuItem] || i.isDisable).foreach(_.fire())
      import MessageCommand.*
      assert(asked == Vector(Move(FolderKey("a1", "Archiv/20_25")), Write(ComposeKind.Reply), Write(ComposeKind.ReplyAll),
        Write(ComposeKind.Forward), Read(true), Flag(false), Delete, Source))
    }

  test("a draft is written on, not answered; the other way round for read and flagged; nowhere to move"):
    OnFx {
      val items = MessageMenu.items(MessageState(key, seen = true, flagged = false, draft = true), Nil, archive = true)(_ => ())
      assert(texts(items).take(4) == Seq("Bearbeiten", "-", "Als ungelesen markieren", "Markierung hinzufügen"))
      assert(items.filter(_.isDisable).map(_.getText) == Seq("Verschieben nach"))
    }
