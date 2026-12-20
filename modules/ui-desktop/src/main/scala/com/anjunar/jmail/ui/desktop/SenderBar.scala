package com.anjunar.jmail.ui.desktop

import javafx.geometry.Pos
import javafx.scene.control.{Button, Label}
import javafx.scene.layout.{HBox, Priority, VBox}

import com.anjunar.jmail.mime.SenderDoubt

/** The bar over a message whose sender is in doubt (DESIGN.md 7.6): red where the sender is probably forged, yellow
  * where a second look is due; each doubt in a sentence. It goes with the message and cannot be switched off.
  */
final class SenderBar(showSource: () => Unit) extends HBox:
  private val glyph    = HBox()
  private val headline = Label()
  headline.getStyleClass.add("sender-bar-title")
  private val reasons = VBox(2)
  private val words   = VBox(2, headline, reasons)
  HBox.setHgrow(words, Priority.ALWAYS)
  private val source = Button("Quelltext anzeigen")
  source.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE)
  source.setOnAction(_ => showSource())
  getChildren.setAll(glyph, words, source)
  setAlignment(Pos.TOP_LEFT)
  managedProperty().bind(visibleProperty())
  show(Nil)

  def show(doubts: Seq[SenderDoubt]): Unit =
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
  def headline(forged: Boolean): String =
    if forged then "Der Absender ist vermutlich gefälscht." else "Vorsicht bei diesem Absender."

  def reason(doubt: SenderDoubt): String = doubt match
    case SenderDoubt.NotFromDomain(domain) =>
      s"Die Prüfung deines Mailservers sagt: Die Nachricht kommt nicht von $domain. Selten löst das auch eine Mailingliste oder Weiterleitung aus."
    case SenderDoubt.ChecksFailed(domain, true) =>
      s"Dein Mailserver konnte weder den sendenden Server noch die Signatur von $domain bestätigen."
    case SenderDoubt.ChecksFailed(domain, false) =>
      s"Dein Mailserver konnte nicht bestätigen, dass die Nachricht von $domain kommt."
    case SenderDoubt.OwnAddress(address, _) =>
      s"Als Absender steht deine eigene Adresse $address da, aber nichts belegt, dass die Nachricht aus deinem Konto kommt."
    case SenderDoubt.NameShowsOther(shown, actual, _) =>
      s"Der Name zeigt $shown, geschrieben hat aber $actual."
    case SenderDoubt.LooksLike(domain, known, true)  => s"$domain sieht aus wie $known, ist aber eine andere Adresse."
    case SenderDoubt.LooksLike(domain, known, false) => s"$domain ist fast geschrieben wie $known, ist aber eine andere Adresse."
    case SenderDoubt.SeveralSenders                  => "Die Nachricht nennt mehrere Absender. Das kommt bei echter Post nicht vor."
    case SenderDoubt.RepliesElsewhere(address)       => s"Antworten gehen an eine andere Adresse: $address."
