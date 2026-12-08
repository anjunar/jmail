package com.anjunar.jmail.ui.desktop

import java.nio.charset.StandardCharsets.UTF_8

import javafx.scene.Group
import javafx.scene.paint.Color
import javafx.scene.shape.{Rectangle, SVGPath}
import javafx.scene.transform.Scale

/** The line glyphs of the design (DESIGN.md, section 6) from `icons.json`: 16 × 16, stroke 1.5, round ends. Each glyph
  * is a group of `SVGPath`s, `glyph-stroke` for lines and `glyph-fill` for what is filled, so that the theme gives
  * the colour (`-fx-stroke`, `-fx-fill`). Circles and rectangles of the file become path data.
  */
object Glyphs:
  /** Per glyph its shapes: path data and whether it is filled. */
  private lazy val shapes: Map[String, Seq[(String, Boolean)]] =
    Option(classOf[MailWindow].getResourceAsStream("icons.json")).fold(Map.empty) { in =>
      val text = try String(in.readAllBytes(), UTF_8) finally in.close()
      parse(text)
    }

  private val Entry   = """(?s)"(\w+)"\s*:\s*\[(.*?)\]""".r
  private val Element = """<(path|circle|rect)([^>]*)>""".r
  private val Attr    = """([a-z-]+)=\\?"([^"\\]*)\\?"""".r

  private[desktop] def parse(json: String): Map[String, Seq[(String, Boolean)]] =
    val glyphs = json.indexOf("\"glyphs\"")
    if glyphs < 0 then Map.empty
    else
      Entry.findAllMatchIn(json.substring(glyphs)).map { m =>
        val elements = Element.findAllMatchIn(m.group(2)).flatMap { e =>
          val attrs  = Attr.findAllMatchIn(e.group(2)).map(a => a.group(1) -> a.group(2)).toMap
          val filled = attrs.get("fill").contains("currentColor")
          def num(k: String) = attrs.get(k).flatMap(_.toDoubleOption).getOrElse(0.0)
          val data = e.group(1) match
            case "path"   => attrs.get("d")
            case "circle" => Some(circle(num("cx"), num("cy"), num("r")))
            case _        => Some(rect(num("x"), num("y"), num("width"), num("height"), num("rx")))
          data.map(_ -> filled)
        }.toSeq
        m.group(1) -> elements
      }.toMap

  private def circle(cx: Double, cy: Double, r: Double): String =
    s"M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

  private def rect(x: Double, y: Double, w: Double, h: Double, rx: Double): String =
    if rx <= 0 then s"M$x ${y}h${w}v${h}h${-w}z"
    else
      s"M${x + rx} ${y}h${w - 2 * rx}a$rx $rx 0 0 1 $rx ${rx}v${h - 2 * rx}a$rx $rx 0 0 1 ${-rx} ${rx}" +
        s"h${-(w - 2 * rx)}a$rx $rx 0 0 1 ${-rx} ${-rx}v${-(h - 2 * rx)}a$rx $rx 0 0 1 $rx ${-rx}z"

  def exists(name: String): Boolean = shapes.contains(name)

  /** The glyph `name` at `size` pixels, with the style class `glyph` and `extra`; empty when it is not known. */
  def apply(name: String, size: Double = 16, extra: String*): Group =
    val scale = Scale(size / 16, size / 16, 0, 0)
    // a transparent square keeps the box of the glyph at its full size, whatever its lines cover
    val box = Rectangle(0, 0, 16, 16)
    box.setFill(Color.TRANSPARENT)
    box.setMouseTransparent(true)
    box.getTransforms.add(scale)
    val paths = shapes.getOrElse(name, Nil).map { (data, filled) =>
      val p = SVGPath()
      p.setContent(data)
      p.getStyleClass.add(if filled then "glyph-fill" else "glyph-stroke")
      p.getTransforms.add(scale)
      p
    }
    val group = Group((box +: paths)*)
    group.getStyleClass.add("glyph")
    group.getStyleClass.addAll(extra*)
    group.setMouseTransparent(true)
    group
