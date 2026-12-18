package com.anjunar.jmail.ui.desktop

import ember.editor.core.DocumentRead
import ember.editor.html.{HtmlExport, HtmlFragment, HtmlSupport}

/** A document of ember as the HTML version of a mail (11.9): the markup of its export with every look inline, as a page
  * of its own. A mail client has no style sheet of the editor, so what the editor shows by one is written here: an empty
  * paragraph keeps its line, and spaces in a row stay.
  */
object MailHtml:
  /** The page, or None where a node of the document has no form in HTML. */
  def of(document: DocumentRead, support: HtmlSupport): Option[String] =
    HtmlExport.fragments(document, support).map { blocks =>
      val body = blocks.map(b => HtmlFragment.render(forMail(b))).mkString("\n")
      s"<!DOCTYPE html>\n<html>\n<head><meta charset=\"utf-8\"></head>\n<body>\n$body\n</body>\n</html>\n"
    }

  private val Lines  = Set("p", "h1", "h2", "h3", "h4", "h5", "h6")
  private val NoText = Set("br", "img", "hr", "input")

  private def forMail(fragment: HtmlFragment): HtmlFragment = fragment match
    case HtmlFragment.Text(value) => HtmlFragment.Text(value.replace("\t", "    ").replaceAll(" (?= )", "\u00a0"))
    case e: HtmlFragment.Element if e.tag == "pre" => e
    case e: HtmlFragment.Element if Lines(e.tag) && isEmpty(e) => e.copy(children = Vector(HtmlFragment.Element("br")))
    case e: HtmlFragment.Element => e.copy(children = e.children.map(forMail))

  private def isEmpty(fragment: HtmlFragment): Boolean = fragment match
    case HtmlFragment.Text(value) => value.isEmpty
    case e: HtmlFragment.Element  => !NoText(e.tag) && e.children.forall(isEmpty)
