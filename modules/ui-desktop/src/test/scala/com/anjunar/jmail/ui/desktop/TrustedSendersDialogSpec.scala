package com.anjunar.jmail.ui.desktop

import javafx.stage.Stage

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.domain.{MailError, Message}
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.presentation.TrustedSendersModel
import com.anjunar.jmail.state.{AppState, StateStore}
import com.anjunar.scalaee.property.Property

final class TrustedSendersDialogSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

  private final class Store(warning: Option[Message] = None) extends StateStore:
    val state                              = new AppState
    val saveFailure                        = Property(Option.empty[Message])
    var saves                              = 0
    def startupWarning: Option[Message]    = warning
    def initialize(): Unit                 = ()
    def initializeFrom(read: Either[MailError, Option[String]]): Unit = ()
    def scheduleSave(): Unit               = saves += 1
    def saveNow(): Unit                    = ()
    def queueFinalSave(): Unit             = ()
    def close(): Unit                      = ()

  private def showing(store: Store)(test: TrustedSendersDialog => Unit): Unit = OnFx {
    val theme = Theme(Property("light"))
    val owner = Stage()
    owner.setScene(javafx.scene.Scene(javafx.scene.layout.StackPane()))
    val d = TrustedSendersDialog(owner, theme, TrustedSendersModel(store, MimeCharsets.builtin))
    try test(d)
    finally
      d.close()
      theme.close()
  }

  private def shown(d: TrustedSendersDialog): Seq[String] = d.list.getItems.toArray(Array.empty[String]).toSeq

  test("the addresses in order; one is added and chosen, the chosen ones are removed"):
    val store = Store()
    store.state.trustedSenders.setAll(Seq("shop@example.org", "Bob@example.org"))
    showing(store) { d =>
      assert(shown(d) == Seq("Bob@example.org", "shop@example.org"))
      assert(d.add.isDisabled && d.remove.isDisabled)
      d.field.setText("News <news@example.org>")
      d.add.fire()
      assert(shown(d) == Seq("Bob@example.org", "news@example.org", "shop@example.org") && d.field.getText.isEmpty)
      assert(d.list.getSelectionModel.getSelectedItem == "news@example.org")
      d.list.getSelectionModel.select("shop@example.org")
      d.remove.fire()
      assert(shown(d) == Seq("Bob@example.org") && d.remove.isDisabled)
      assert(store.state.trustedSenders.snapshot == Vector("Bob@example.org"))
    }

  test("what is no address stays in the field, with the reason"):
    showing(Store()) { d =>
      d.field.setText("bob")
      d.add.fire()
      assert(d.field.getText == "bob" && d.error.getText.contains("„bob“") && shown(d).isEmpty)
      d.field.setText("bob@example.org")
      assert(d.error.getText.isEmpty)
    }

  test("a second instance only shows them"):
    val store = Store(Some(Message("state.secondInstance")))
    store.state.trustedSenders.add("a@example.org")
    showing(store) { d =>
      d.list.getSelectionModel.select(0)
      d.field.setText("b@example.org")
      assert(shown(d) == Seq("a@example.org") && d.add.isDisabled && d.remove.isDisabled)
    }
