package com.anjunar.jmail.ui.desktop

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.domain.Address
import com.anjunar.jmail.presentation.{FolderKey, MessageKey, NewMessage}
import com.anjunar.jmail.spi.Notification

final class TextsSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))
  private def from(name: String, subject: String = "Hallo") =
    NewMessage(MessageKey(FolderKey("a1", "INBOX"), name), Seq(Address(Some(name), name.toLowerCase, "example.org")), subject)

  test("new mail: sender and subject of one, the number and senders of several"):
    assert(Texts.newMail(Seq(from("Bob", "Termin"))) == Notification("Bob", "Termin"))
    assert(Texts.newMail(Seq(from("Bob", " "))) == Notification("Bob", "(kein Betreff)"))
    assert(Texts.newMail(Seq(from("Bob"), from("Bob"), from("Carla"))) == Notification("3 neue E-Mails", "Von Bob, Carla"))
    assert(Texts.newMail("ABCD".map(c => from(c.toString))) == Notification("4 neue E-Mails", "Von A, B, C und einem weiteren"))
    assert(Texts.newMail("ABCDE".map(c => from(c.toString))) == Notification("5 neue E-Mails", "Von A, B, C und 2 weiteren"))
