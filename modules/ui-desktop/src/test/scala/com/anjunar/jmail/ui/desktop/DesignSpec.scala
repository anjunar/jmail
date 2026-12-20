package com.anjunar.jmail.ui.desktop

import java.nio.charset.StandardCharsets.UTF_8
import java.time.{LocalDate, LocalTime, ZoneId}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.jmail.domain.{Address, FolderRole, Timestamp}

final class DesignSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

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

  test("keys the mail view leaves reach the window's shortcuts: Ctrl+R, Ctrl+Shift+R, Delete, F5"):
    import javafx.scene.input.{KeyCode, KeyCombination}
    import com.anjunar.jmail.browser.UnhandledKey
    def event(code: Int, modifiers: Int) = MailWebPane.keyEvent(UnhandledKey(0, code, modifiers)).get
    assert(MailWebPane.keyCode(0x070015).contains(KeyCode.R) && MailWebPane.keyCode(0x070004).contains(KeyCode.A))
    assert(MailWebPane.keyCode(0x070027).contains(KeyCode.DIGIT0) && MailWebPane.keyCode(0x07003e).contains(KeyCode.F5))
    assert(MailWebPane.keyCode(0x07004c).contains(KeyCode.DELETE) && MailWebPane.keyCode(0x0700e0).isEmpty)
    assert(KeyCombination.keyCombination("Ctrl+R").`match`(event(0x070015, 4)))
    assert(!KeyCombination.keyCombination("Ctrl+R").`match`(event(0x070015, 4 | 2)))
    assert(KeyCombination.keyCombination("Ctrl+Shift+R").`match`(event(0x070015, 4 | 2)))
    assert(KeyCombination.keyCombination("Delete").`match`(event(0x07004c, 0)))
    assert(KeyCombination.keyCombination("F5").`match`(event(0x07003e, 0)))