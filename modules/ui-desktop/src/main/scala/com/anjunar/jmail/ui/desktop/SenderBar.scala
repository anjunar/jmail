package com.anjunar.jmail.ui.desktop

import javafx.geometry.Pos
import javafx.scene.control.{Button, Label}
import javafx.scene.layout.{HBox, Priority, VBox}

import com.anjunar.jmail.mime.SenderDoubt
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** The bar over a message whose sender is in doubt (DESIGN.md 7.6): red where the sender is probably forged, yellow
  * where a second look is due; each doubt in a sentence. It goes with the message and cannot be switched off.
  */
final class SenderBar(showSource: () => Unit)(using I18nRuntime) extends HBox:
  private val glyph    = HBox()
  private val headline = Label()
  headline.getStyleClass.add("sender-bar-title")
  private val reasons = VBox(2)
  private val words   = VBox(2, headline, reasons)
  HBox.setHgrow(words, Priority.ALWAYS)
  private val source = Button()
  source.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE)
  source.setOnAction(_ => showSource())
  getChildren.setAll(glyph, words, source)
  setAlignment(Pos.TOP_LEFT)
  managedProperty().bind(visibleProperty())
  show(Nil)

  def show(doubts: Seq[SenderDoubt]): Unit =
    source.setText(i18n"Show source".now)
    setVisible(doubts.nonEmpty)
    val forged = doubts.exists(_.forged)
    getStyleClass.setAll("sender-bar", if forged then "danger" else "warn")
    glyph.getChildren.setAll(Glyphs("warning", 16, if forged then "danger" else "warn"))
    headline.setText(SenderBar.headline(forged))
    reasons.getChildren.setAll(doubts.map { d =>
      val l = Label(SenderBar.reason(d))
      l.setWrapText(true)
      l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE)
      l
    }*)

object SenderBar:
  def headline(forged: Boolean)(using I18nRuntime): String =
    if forged then i18n"The sender is probably forged.".now else i18n"Be careful with this sender.".now

  def reason(doubt: SenderDoubt)(using I18nRuntime): String = doubt match
    case SenderDoubt.NotFromDomain(domain) =>
      i18n"Your mail server's check says: the message does not come from $domain. In rare cases a mailing list or forwarding causes this too.".now
    case SenderDoubt.ChecksFailed(domain, true) =>
      i18n"Your mail server could confirm neither the sending server nor the signature of $domain.".now
    case SenderDoubt.ChecksFailed(domain, false) =>
      i18n"Your mail server could not confirm that the message comes from $domain.".now
    case SenderDoubt.OwnAddress(address, _) =>
      i18n"The sender shown is your own address $address, but nothing proves that the message comes from your account.".now
    case SenderDoubt.NameShowsOther(shown, actual, _) =>
      i18n"The name shows $shown, but it was written by $actual.".now
    case SenderDoubt.LooksLike(domain, known, true)  => i18n"$domain looks like $known, but is a different address.".now
    case SenderDoubt.LooksLike(domain, known, false) => i18n"$domain is spelled almost like $known, but is a different address.".now
    case SenderDoubt.SeveralSenders                  => i18n"The message names several senders. That does not happen with genuine mail.".now
    case SenderDoubt.RepliesElsewhere(address)       => i18n"Replies go to a different address: $address.".now
