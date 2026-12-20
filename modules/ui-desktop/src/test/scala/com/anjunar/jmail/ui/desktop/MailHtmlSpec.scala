package com.anjunar.jmail.ui.desktop

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import ember.editor.core.{ExtensionResolver, NodeId, NodeIdGenerator}
import ember.editor.document.DocumentProfile
import ember.editor.html.HtmlImport

/** The HTML version of a formatted mail (11.9). */
final class MailHtmlSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))
  private val profile = DocumentProfile()
  private val schema  = ExtensionResolver.resolve(profile.extensions(NodeIdGenerator.sequential("t"))).fold(e => fail(e.toString), _.schema)

  private def ofText(text: String): String =
    MailText.document(text, schema, NodeIdGenerator.sequential("d")).flatMap(d => MailHtml.of(d, profile.html).toRight("no form")).fold(fail(_), identity)

  private def ofHtml(html: String): String =
    val read = HtmlImport.imported(html, schema, profile.htmlImport, NodeIdGenerator.sequential("h"), NodeId("root"), profile.htmlPolicy)
      .fold(e => fail(e.render), _.document)
    MailHtml.of(read, profile.html).getOrElse(fail("no form"))

  /** The markup without its looks. */
  private def bare(html: String): String = html.replaceAll(" style=\"[^\"]*\"", "")

  test("a page of its own with the looks inline"):
    val html = ofText("Hallo\nBob")
    assert(html.startsWith("<!DOCTYPE html>\n<html>") && html.contains("charset=\"utf-8\"") && html.contains("<p style=\""))
    assert(!html.contains("data-ember") && !html.contains("class="))

  test("an empty paragraph keeps its line, spaces in a row and tabs stay, markup in the text is text"):
    val html = bare(ofText("a\n\n\n\nb   c\td <b>&amp;"))
    assert(html.contains("<p>a</p>\n<p><br></p>\n<p>b"), html)
    assert(html.contains("b\u00a0\u00a0 c\u00a0\u00a0\u00a0 d") && html.contains("&lt;b>&amp;amp;"), html)

  test("a draft of JMail comes back from its HTML as it was"):
    val ids = NodeIdGenerator.sequential("b")
    for plain <- Seq("Hallo\nBob\n\n\n\nzwei  Leerzeichen", "Ja.\n\n-- \nAda\n\nBob schrieb:\n\n> Kommst du?\n>\n>> alt\n\nGruß") do
      val html = ofText(plain)
      val (document, lost) = MailHtml.document(html, schema, profile, ids).fold(fail(_), identity)
      assert(MailText.of(document, profile.labels) == plain && !lost)
      assert(MailHtml.of(document, profile.html).contains(html))

  test("lists, links, tables and code come out as such"):
    val html = bare(ofHtml("<ul><li>Brot</li></ul><p><a href=\"https://example.org/a\">hier</a></p>" +
      "<table><tr><td>Kuchen</td></tr></table><pre><code>x  = 1</code></pre><p><b>fett</b></p>"))
    assert(html.contains("<ul") && html.contains("<li") && html.contains("href=\"https://example.org/a\""))
    assert(html.contains("<table") && html.contains("<td") && html.contains("<pre") && html.contains("x  = 1"))
    assert(html.contains("<strong>fett</strong>"))
