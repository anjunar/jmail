package com.anjunar.jmail.ui.desktop

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import ember.editor.core.{Document, ExtensionResolver, NodeId, NodeIdGenerator}
import ember.editor.document.DocumentProfile
import ember.editor.html.HtmlImport
import ember.editor.richtext.QuoteNode

/** The text version of a formatted mail, and plain text as a document (11.9). */
final class MailTextSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))
  private val profile = DocumentProfile()
  private val ids     = NodeIdGenerator.sequential("t")
  private val schema  = ExtensionResolver.resolve(profile.extensions(ids)).fold(e => fail(e.toString), _.schema)

  private def text(document: Document): String = MailText.of(document, profile.labels)

  private def imported(html: String): String =
    HtmlImport.imported(html, schema, profile.htmlImport, NodeIdGenerator.sequential("h"), NodeId("root"), profile.htmlPolicy)
      .fold(e => fail(e.render), r => text(r.document))

  test("plain text becomes a document and comes back the same"):
    for plain <- Seq("", "Hallo", "a\nb", "a\n\nb\nc", "\n\n-- \nAda\n\nBob schrieb:\n\n> Kommst du?\n>\n>> alt\n\nGruß", "> nur\n> Zitat",
        "x\n\n\n\ny\n\n\nz", "Tab\tund  zwei Leerzeichen, 𝄞 und äöü") do
      assert(MailText.document(plain, schema, ids).map(text) == Right(plain))
    assert(MailText.document("a\r\nb\rc", schema, ids).map(text) == Right("a\nb\nc"))

  test("lines behind > become a quote, one in another for more of them"):
    def document(plain: String) = MailText.document(plain, schema, ids).fold(fail(_), identity)
    val reply = document("\n\nBob schrieb:\n> Kommst du?\n> Bis *dann*\n>> alt\n>> älter\n>\n> neu\n")
    assert(text(reply) == "\n\nBob schrieb:\n\n> Kommst du?\n> Bis *dann*\n>\n>> alt\n>> älter\n>\n> neu")
    val quotes = reply.inDocumentOrder.collect { case q: QuoteNode => q }.toVector
    assert(quotes.size == 2 && quotes.head.children.contains(quotes(1).id))
    assert(reply.childrenOf(reply.rootId).size == 3, "an empty paragraph, the line above the quote, the quote")
    assert(text(document("5 > 3 und\na > b")) == "5 > 3 und\na > b", "only at the start of a line")

  test("paragraphs, headings and breaks"):
    assert(imported("<h1>Plan</h1><p>Eins<br>zwei <b>fett</b></p><p>Drei</p>") == "Plan\n\nEins\nzwei fett\n\nDrei")

  test("lists have their marks, nested ones stand below them"):
    assert(imported("<ul><li>Brot</li><li>Käse<ul><li>jung</li></ul></li></ul>") == "- Brot\n- Käse\n  - jung")
    assert(imported("<ol start=\"3\"><li>drei</li><li>vier</li></ol>") == "3. drei\n4. vier")

  test("a quote, a rule, code"):
    assert(imported("<p>Er schrieb:</p><blockquote><p>Ja.</p><p>Nein.</p></blockquote>") == "Er schrieb:\n\n> Ja.\n>\n> Nein.")
    assert(imported("<p>a</p><hr><pre><code>x = 1\ny</code></pre>") == "a\n\n" + "-" * 40 + "\n\nx = 1\ny")

  test("a link shows its address where the text does not, a table its rows, a picture its description"):
    assert(imported("<p><a href=\"https://example.org/a\">hier</a> oder <a href=\"https://example.org\">example.org</a>" +
      " oder <a href=\"mailto:bob@example.org\">bob@example.org</a></p>") ==
      "hier <https://example.org/a> oder example.org oder bob@example.org")
    assert(imported("<table><tr><th>Was</th><th>Wer</th></tr><tr><td><p>Kuchen</p><p>Salat</p></td><td>Anna</td></tr></table>") ==
      "Was | Wer\nKuchen Salat | Anna")
    assert(imported("<p><img src=\"https://example.org/x.png\" alt=\"Dach\"></p>") == "[Dach]")
