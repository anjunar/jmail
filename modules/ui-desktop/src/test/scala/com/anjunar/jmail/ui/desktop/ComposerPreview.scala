package com.anjunar.jmail.ui.desktop

import java.io.File
import javax.imageio.ImageIO

import javafx.application.Platform
import javafx.stage.Stage

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.property.Property
import com.anjunar.scalaee.ui.i18n.I18nRuntime

/** The composer window in light and dark, drawn by JavaFX itself into `<folder>/composer-{light,dark}.png`, and as plain
  * text into `composer-plain-{light,dark}.png`: only the scene of this window, never the screen.
  * `uiDesktop/Test/runMain com.anjunar.jmail.ui.desktop.ComposerPreview <folder> [language]`.
  */
object ComposerPreview:
  def main(args: Array[String]): Unit =
    val out = File(args.headOption.getOrElse("target/preview"))
    out.mkdirs()
    given I18nRuntime = Languages.createRuntime(Some(args.lift(1).getOrElse("de")))
    val finished = java.util.concurrent.CountDownLatch(1)
    Platform.startup { () =>
      try
        for look <- Seq("light", "dark"); (format, name) <- Seq("html" -> "composer", "plain" -> "composer-plain") do
          val theme = Theme(Property(look))
          val model = ComposerFixture.model(format)
          model.draft.to.set("Jonas Richter <jonas@example.org>")
          model.draft.cc.set("Lena Brandt <lena@example.org>")
          model.draft.subject.set("Re: Angebot Solaranlage: Rückfragen zum Speicher")
          model.draft.body.set("Hallo Herr Richter,\n\nvielen Dank für das überarbeitete Angebot. Donnerstag um 10 Uhr passt gut.\n\n" +
            "Viele Grüße\nAda Beispiel\n\n-- \nAda\n\nJonas Richter schrieb:\n> Hallo Frau Beispiel,\n> anbei das überarbeitete Angebot.\n")
          model.attach("Dachskizze.pdf", "application/pdf", Array.fill(412 * 1024)(0: Byte))
          val window = ComposerWindow(Stage(), model, theme, _ => ())
          window.show()
          window.mailEditor.foreach(_.focusStart())
          val root = window.window.getScene.getRoot
          for _ <- 1 to 2 do
            root.applyCss()
            root.layout()
          val image = window.window.getScene.snapshot(null)
          val w = image.getWidth.toInt
          val h = image.getHeight.toInt
          val buffer = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
          val pixels = image.getPixelReader
          for y <- 0 until h; x <- 0 until w do buffer.setRGB(x, y, pixels.getArgb(x, y))
          ImageIO.write(buffer, "png", File(out, s"$name-$look.png"))
          window.window.close()
          theme.close()
        println(s"preview: written to $out")
      catch case e: Throwable => e.printStackTrace()
      finally
        finished.countDown()
        Platform.exit()
    }
    finished.await()
