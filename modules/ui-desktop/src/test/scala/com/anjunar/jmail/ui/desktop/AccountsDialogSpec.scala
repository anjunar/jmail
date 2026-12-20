package com.anjunar.jmail.ui.desktop

import javafx.stage.Stage

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.presentation.AccountDetails
import com.anjunar.jmail.state.{Security, ServerSettings}
import com.anjunar.scalaee.property.Property

final class AccountsDialogSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

  private val details = AccountDetails("a1", "Privat", "Ada Beispiel", "ada@example.org", "Ada", "ada",
    ServerSettings("imap.example.org", 993, Security.Implicit), ServerSettings("smtp.example.org", 587, Security.StartTls))

  private def editing(of: AccountDetails)(test: AccountEditor => Unit): Unit = OnFx {
    val theme = Theme(Property("light"))
    val owner = Stage()
    owner.setScene(javafx.scene.Scene(javafx.scene.layout.StackPane()))
    try test(AccountEditor(owner, theme, of))
    finally theme.close()
  }

  test("the form shows an account and, untouched, gives it back"):
    editing(details) { e =>
      assert(e.result.contains(details) && !e.ok.isDisabled)
      assert(e.password.getText.isEmpty)
    }
    val plain = details.copy(incoming = ServerSettings("localhost", 1143, Security.Plain))
    editing(plain)(e => assert(e.result.contains(plain), "an unencrypted server stays as it is"))

    val old = details.copy(outgoing = ServerSettings("", 465, Security.Implicit))
    editing(old)(e => assert(e.result.contains(old), "an account without an outgoing server can still be changed"))

  test("the port follows the security, a typed one stays; what is missing cannot be saved"):
    editing(details) { e =>
      e.incoming.choose(Security.StartTls)
      assert(e.result.get.incoming == ServerSettings("imap.example.org", 143, Security.StartTls))
      e.outgoing.port.setText("2525")
      e.outgoing.choose(Security.Implicit)
      assert(e.result.get.outgoing == ServerSettings("smtp.example.org", 2525, Security.Implicit))
      e.address.setText("ada")
      assert(e.result.isEmpty && e.ok.isDisabled)
      e.address.setText(" ada@example.org ")
      assert(e.result.exists(_.address == "ada@example.org") && !e.ok.isDisabled)
      e.incoming.port.setText("99999")
      assert(e.ok.isDisabled)
    }

  test("the question before removing names what is lost"):
    assert(AccountsDialog.removalText(0).contains("Auf dem Server bleibt alles"))
    assert(!AccountsDialog.removalText(0).contains("Postausgang"))
    assert(AccountsDialog.removalText(1).contains("Eine Nachricht im Postausgang"))
    assert(AccountsDialog.removalText(3).contains("3 Nachrichten im Postausgang"))
