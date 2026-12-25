package com.anjunar.jmail.ui.desktop

import javafx.scene.control.{Menu, MenuItem, SeparatorMenuItem}

import com.anjunar.jmail.presentation.{ComposeKind, FolderKey, MessageState, MoveTarget}
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** What the menu on a message asks for. */
enum MessageCommand:
  /** Goes on writing a draft. */
  case Edit
  case Write(kind: ComposeKind)
  case Read(on: Boolean)
  case Flag(on: Boolean)
  case Archive
  case Move(to: FolderKey)
  case Delete
  case Source

/** The menu on a message (DESIGN.md 7.4), the same in the list, the conversation, the head and the text of the message.
  * It names what will happen to this message, so it is made anew each time.
  */
object MessageMenu:
  import MessageCommand.*

  def items(of: MessageState, targets: Seq[MoveTarget], archive: Boolean)(run: MessageCommand => Unit)(using I18nRuntime): Seq[MenuItem] =
    def item(text: String, command: MessageCommand): MenuItem = MessageMenu.item(text)(run(command))
    val writing =
      if of.draft then Seq(item(i18n"Edit".now, Edit))
      else Seq(item(i18n"Reply".now, Write(ComposeKind.Reply)), item(i18n"Reply all".now, Write(ComposeKind.ReplyAll)),
        item(i18n"Forward".now, Write(ComposeKind.Forward)))
    val read = if of.seen then item(i18n"Mark as unread".now, Read(false)) else item(i18n"Mark as read".now, Read(true))
    val flag = if of.flagged then item(i18n"Remove flag".now, Flag(false)) else item(i18n"Add flag".now, Flag(true))
    val away = item(i18n"Archive".now, Archive)
    away.setDisable(!archive)
    val move = Menu(i18n"Move to".now)
    targets.foreach { t =>
      val folder = item((t.path.dropRight(1) :+ Texts.role(t.role, t.path.lastOption.getOrElse(""))).mkString(" / "), Move(t.key))
      folder.setMnemonicParsing(false) // an underscore belongs to the name
      move.getItems.add(folder)
    }
    move.setDisable(targets.isEmpty)
    writing ++ Seq(SeparatorMenuItem(), read, flag, SeparatorMenuItem(), away, move, item(i18n"Delete".now, Delete),
      SeparatorMenuItem(), item(i18n"Show source".now, Source))

  def item(text: String)(action: => Unit): MenuItem =
    val i = MenuItem(text)
    i.setOnAction(_ => action)
    i
