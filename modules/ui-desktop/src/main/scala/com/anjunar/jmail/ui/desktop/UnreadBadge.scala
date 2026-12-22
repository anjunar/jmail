package com.anjunar.jmail.ui.desktop

import javafx.geometry.VPos
import javafx.scene.SnapshotParameters
import javafx.scene.canvas.Canvas
import javafx.scene.image.PixelFormat
import javafx.scene.paint.Color
import javafx.scene.text.{Font, FontSmoothingType, FontWeight, TextAlignment}
import javafx.stage.Stage

import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now

/** A square picture: blue, green, red and alpha for each pixel, from the top. */
private[desktop] final class BadgePicture(val size: Int, val bgra: Array[Byte])

/** The number of unread messages on the window's button in the taskbar (10.7, DESIGN.md 7.1); none at 0. On the FX thread. */
final class UnreadBadge(stage: Stage)(using I18nRuntime):
  private var unread = 0
  private var window = 0L

  def show(number: Int): Unit =
    if number != unread then
      unread = number
      refresh()

  /** Puts the number there again: Windows forgets it with the button, as when its Explorer starts anew, and takes none
    * before the button is there.
    */
  def refresh(): Unit =
    if stage.isShowing then
      val count = unread
      if window == 0 then window = NativeWindow.handle(stage)
      val _ = TaskbarButton.overlay(window, Option.when(count > 0)(UnreadBadge.picture(count, stage.getOutputScaleX)),
        if count > 0 then i18n"$count unread emails".now else "")

object UnreadBadge:
  def label(count: Int): String = if count > 99 then "99+" else count.toString

  /** A red disc with the number in white, as large as the taskbar shows it at this scale of the screen. */
  private[desktop] def picture(count: Int, scale: Double): BadgePicture =
    val size   = math.max(16, math.round(16 * scale).toInt)
    val text   = label(count)
    val canvas = Canvas(size, size)
    val g      = canvas.getGraphicsContext2D
    g.setFill(Theme.colour("danger-fill", dark = false))
    g.fillOval(0, 0, size, size)
    g.setFill(Theme.colour("on-danger", dark = false))
    g.setFontSmoothingType(FontSmoothingType.GRAY)
    g.setFont(Font.font("Segoe UI", FontWeight.BOLD, size * (text.length match
      case 1 => 0.75
      case 2 => 0.625
      case _ => 0.5)))
    g.setTextAlign(TextAlignment.CENTER)
    g.setTextBaseline(VPos.CENTER)
    g.fillText(text, size / 2.0, size / 2.0, size - 1.0)
    val clear = SnapshotParameters()
    clear.setFill(Color.TRANSPARENT)
    val image = canvas.snapshot(clear, null)
    val bytes = new Array[Byte](4 * size * size)
    image.getPixelReader.getPixels(0, 0, size, size, PixelFormat.getByteBgraInstance, bytes, 0, 4 * size)
    BadgePicture(size, bytes)

  /** For the smoke test (14.5): a window whose button takes a number and gives it back; throws what is wrong. */
  def probe(): Unit =
    val stage = Stage()
    stage.setTitle("JMail")
    stage.setWidth(200)
    stage.setHeight(100)
    stage.show()
    try
      val window = NativeWindow.handle(stage)
      require(window != 0, "the window has no handle")
      val seven = picture(7, stage.getOutputScaleX)
      require(seven.bgra.grouped(4).exists(p => p(3) == -1 && p.take(3).forall(_ == -1)), "the number is not drawn")
      for shown <- Seq(Some(seven), None) do
        val result = TaskbarButton.overlay(window, shown, "7")
        require(result == 0, s"the taskbar answers ${result.toHexString}")
    finally stage.close()
