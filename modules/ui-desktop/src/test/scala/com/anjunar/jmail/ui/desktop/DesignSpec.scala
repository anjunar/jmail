package com.anjunar.jmail.ui.desktop

import java.nio.charset.StandardCharsets.UTF_8
import java.time.{LocalDate, LocalTime, ZoneId}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{Address, FolderRole, Timestamp}

final class DesignSpec extends AnyFunSuite:

  private def resource(name: String): String =
    val in = classOf[MailWindow].getResourceAsStream(name)
    assert(in != null, s"$name is on the class path")
    try String(in.readAllBytes(), UTF_8) finally in.close()

  test("the glyphs of the design: every one parses, circles and rectangles become paths"):
    val glyphs = Glyphs.parse(resource("icons.json"))
    assert(glyphs.size >= 70)
    for name <- Seq("inbox", "draft", "sent", "archive", "trash", "junk", "flag", "folder", "layers", "clip", "shield",
                    "warning", "sync", "cloudOff", "mail", "reply", "plus", "reload", "chevronDown", "chevronRight")
    do assert(glyphs.get(name).exists(_.nonEmpty), name)
    FolderRole.values.foreach(r => assert(glyphs.contains(MailWindow.folderGlyph(r)), r))
    assert(glyphs.values.flatten.forall((d, _) => d.startsWith("M") || d.startsWith("m")))
    // "more" is three filled dots
    assert(glyphs("more").count(_._2) == 3)

  test("both token sheets name the same tokens, and the rules use no others"):
    val Token = """-jm-[a-z0-9-]+""".r
    def declared(css: String) = """(-jm-[a-z0-9-]+)\s*:""".r.findAllMatchIn(css).map(_.group(1)).toSet
    val light = declared(resource("jmail-tokens-light.css"))
    val dark  = declared(resource("jmail-tokens-dark.css"))
    assert(light == dark)
    val used = Token.findAllIn(resource("jmail.css")).toSet
    assert(used.diff(light).isEmpty, used.diff(light))

  test("the date in the list: today the time, this week the weekday, then day and month, other years with the year"):
    val zone  = ZoneId.systemDefault()
    val today = LocalDate.of(2026, 12, 8)
    def at(d: LocalDate, h: Int = 14, m: Int = 7) = Timestamp(d.atTime(LocalTime.of(h, m)).atZone(zone).toInstant.toEpochMilli)
    assert(Texts.shortDate(at(today), today) == "14:07")
    assert(Texts.shortDate(at(today.minusDays(1)), today) == "Mo.")
    assert(Texts.shortDate(at(LocalDate.of(2026, 11, 30)), today) == "30. Nov.")
    assert(Texts.shortDate(at(LocalDate.of(2025, 11, 30)), today) == "30. Nov. 2025")

  test("initials and file marks"):
    assert(Texts.initials(Seq(Address(Some("Jonas Richter"), "jonas", "example.org"))) == "JR")
    assert(Texts.initials(Seq(Address(None, "ada.beispiel", "example.org"))) == "AB")
    assert(Texts.initials(Nil) == "?")
    assert(Texts.extension("Angebot_v2.pdf", "application/pdf") == "PDF")
    assert(Texts.extension("", "application/pdf") == "PDF")
