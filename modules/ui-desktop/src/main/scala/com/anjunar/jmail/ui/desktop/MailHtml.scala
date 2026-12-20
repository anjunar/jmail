package com.anjunar.jmail.ui.desktop

import com.anjunar.scalaee.ui.i18n.I18nRuntime
import ember.editor.core.{Document, DocumentRead, NodeIdGenerator, RootNode, Schema, TextNode}
import ember.editor.document.DocumentProfile
import ember.editor.html.{HtmlDiagnostic, HtmlExport, HtmlFragment, HtmlImport, HtmlLoss, HtmlSupport}
import ember.editor.richtext.{BreakNode, ParagraphNode}

/** A document of ember as the HTML version of a mail (11.9) and back: the markup of its export with every look inline,
  * as a page of its own. A mail client has no style sheet of the editor, so what the editor shows by one is written here:
  * an empty paragraph keeps its line, spaces in a row stay, and a quote has its line at the side.
  */
object MailHtml:
  /** The page, or None where a node of the document has no form in HTML. */
  def of(document: DocumentRead, support: HtmlSupport): Option[String] =
    HtmlExport.fragments(document, support).map { blocks =>
      // In rendered text every "<" is escaped, so this is the tag and nothing else.
      val body = blocks.map(b => HtmlFragment.render(forMail(b))).mkString("\n").replace("<blockquote>", Quote)
      s"<!DOCTYPE html>\n<html>\n<head><meta charset=\"utf-8\"></head>\n<body>\n$body\n</body>\n</html>\n"
    }

  /** The document for the HTML of a draft, which another program may have written, and whether something in it has no
    * place in the editor.
    */
  def document(html: String, schema: Schema, profile: DocumentProfile, ids: NodeIdGenerator)(using I18nRuntime): Either[String, (Document, Boolean)] =
    val root = ids.next(_ => false)
    for
      // The line beside a quote is the editor's own; JMail's style for it would become formatting of the quote.
      read <- HtmlImport.imported(html.replace(Quote, "<blockquote>"), schema, profile.htmlImport, ids, root, profile.htmlPolicy).left.map(_.render)
      nodes = read.document.inDocumentOrder.toVector
      // The break that keeps the line of an empty paragraph open in HTML.
      open = nodes.collect { case p: ParagraphNode if p.children.size == 1 => p.children.head }
        .filter(id => read.document.node(id).exists(_.isInstanceOf[BreakNode])).toSet
      body = nodes.flatMap {
        case _: RootNode                       => None
        case b: BreakNode if open(b.id)        => None
        case p: ParagraphNode if p.children.exists(open) => Some(p.copy(children = Vector.empty))
        case text: TextNode                    => Some(text.copy(text = text.text.replaceAll("\u00a0(?=[ \u00a0])", " ")))
        case node                              => Some(node)
      }
      made <- MailText.of(body, read.document.childrenOf(root), schema, root)
    yield made -> read.diagnostics.exists(isLoss)

  // An attribute that goes, such as a class, loses no content; neither does an element whose content stays, nor one that
  // shows nothing. The report names an element as "<tag>" first.
  private def isLoss(d: HtmlDiagnostic): Boolean = d.kind match
    case HtmlLoss.DroppedElement                          => !Unseen.exists(t => d.detail.startsWith(s"<$t>"))
    case HtmlLoss.RefusedUrl | HtmlLoss.LimitExceeded     => true
    case HtmlLoss.DroppedAttribute | HtmlLoss.UnwrappedElement => false

  private val Unseen = Set("head", "meta", "title", "style", "link", "base", "script")

  /** A quote with its line; `type` is how mail programs know it from an indented paragraph. */
  private val Quote = "<blockquote type=\"cite\" style=\"margin:0 0 0 4px;padding:0 0 0 12px;border-left:2px solid #b9bdc9\">"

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
