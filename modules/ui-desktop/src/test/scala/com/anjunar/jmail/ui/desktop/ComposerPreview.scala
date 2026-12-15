package com.anjunar.jmail.ui.desktop

import java.io.File
import javax.imageio.ImageIO

import javafx.application.Platform
import javafx.stage.{Stage, Window}

import com.anjunar.jmail.core.{AccountSession, Accounts}
import com.anjunar.jmail.domain.Message
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.presentation.{ComposeKind, ComposerModel}
import com.anjunar.jmail.spi.testkit.{ManualClock, TestCrypto}
import com.anjunar.jmail.state.{AccountState, ComposeSettings, Identity, PasswordAuth, ServerSettings}
import com.anjunar.scalaee.property.{ListProperty, Property}

/** The composer window in light and dark, drawn by JavaFX itself into `<folder>/composer-{light,dark}.png`: only the
  * scene of this window, never the screen. `uiDesktop/Test/runMain com.anjunar.jmail.ui.desktop.ComposerPreview <folder>`.
  */
object ComposerPreview:
  def main(args: Array[String]): Unit =
    val out = File(args.headOption.getOrElse("target/preview"))
    out.mkdirs()
    val finished = java.util.concurrent.CountDownLatch(1)
    Platform.startup { () =>
      try
        for look <- Seq("light", "dark") do
          val theme   = Theme(Property(look))
          val owner   = Stage()
          val states  = Seq(
            AccountState.of("a1", "Privat", ServerSettings("imap.example.org"), ServerSettings("smtp.example.org", 465),
              PasswordAuth("ada"), Seq(Identity("Ada Beispiel", "ada@example.org", "Ada"))),
            AccountState.of("a2", "Arbeit", ServerSettings("imap.example.com"), ServerSettings("smtp.example.com", 465),
              PasswordAuth("ada"), Seq(Identity("Ada Beispiel", "ada@example.com", ""))))
          val accounts = new Accounts:
            val sessions = ListProperty[AccountSession]()
            def session(id: String) = None
            val notices = ListProperty[Message]()
            def refresh(): Unit = ()
            def setPassword(id: String, password: Array[Char]): Unit = ()
            def close(): Unit = ()
          val model = ComposerModel(accounts, () => states, ComposeSettings(), TestCrypto(), ManualClock(1796720400000L),
            MimeCharsets.builtin, _ => 60)
          model.start(ComposeKind.New, None, Some("a1"))
          model.draft.to.set("Jonas Richter <jonas@example.org>")
          model.draft.cc.set("Lena Brandt <lena@example.org>")
          model.draft.subject.set("Re: Angebot Solaranlage: Rückfragen zum Speicher")
          model.draft.body.set("Hallo Herr Richter,\n\nvielen Dank für das überarbeitete Angebot. Donnerstag um 10 Uhr passt gut.\n\n" +
            "Viele Grüße\nAda Beispiel\n\n-- \nAda\n\nJonas Richter schrieb:\n> Hallo Frau Beispiel,\n> anbei das überarbeitete Angebot.\n")
          model.attach("Dachskizze.pdf", "application/pdf", Array.fill(412 * 1024)(0: Byte))
          val window = ComposerWindow(owner, model, theme, _ => ())
          window.show()
          val stage = Window.getWindows.toArray.collect { case s: Stage if s ne owner => s }.last
          stage.getScene.getRoot.applyCss()
          stage.getScene.getRoot.layout()
          val image = stage.getScene.snapshot(null)
          val w = image.getWidth.toInt
          val h = image.getHeight.toInt
          val buffer = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
          val pixels = image.getPixelReader
          for y <- 0 until h; x <- 0 until w do buffer.setRGB(x, y, pixels.getArgb(x, y))
          ImageIO.write(buffer, "png", File(out, s"composer-$look.png"))
          stage.close()
          theme.close()
        println(s"preview: written to $out")
      catch case e: Throwable => e.printStackTrace()
      finally
        finished.countDown()
        Platform.exit()
    }
    finished.await()
