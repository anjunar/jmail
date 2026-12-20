package com.anjunar.jmail.ui.desktop

import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}
import ember.editor.code.CodeBlockNode
import ember.editor.core.*
import ember.editor.format.{DefaultTemplate, Language, LanguageTag, StyleSheetNode}
import ember.editor.image.ImageNode
import ember.editor.link.LinkNode
import ember.editor.list.{ListItemNode, ListKind, ListNode, NumberingLabels}
import ember.editor.richtext.{BreakNode, ParagraphNode, QuoteNode, ThematicBreakNode}
import ember.editor.table.{TableCellNode, TableNode, TableRowNode}

/** A document of ember as plain text and back (11.9): the text version of a formatted mail, for who reads no HTML, and
  * the document a plain text starts with. Paragraphs stand between blank lines, quotes behind "> ", list items behind
  * their mark, a link with its address; what is left has no look. `of(document(text)) == text`, but for a blank line
  * around a quote.
  */
object MailText:
  private val Rule = "-" * 40

  def of(document: DocumentRead, labels: NumberingLabels)(using I18nRuntime): String = Writer(document, labels).blocks(document.rootId)

  /** One block of the document as text, as `of` writes it. */
  def of(document: DocumentRead, labels: NumberingLabels, block: NodeId)(using I18nRuntime): String =
    document.node(block).fold("")(Writer(document, labels).block(_, labelled = true))

  private final class Writer(document: DocumentRead, labels: NumberingLabels)(using I18nRuntime):
    private def children(id: NodeId): Vector[EditorNode] = document.childrenOf(id).flatMap(document.node)

    def blocks(id: NodeId): String = children(id).map(block(_, labelled = true)).mkString("\n\n")

    /** `labelled`: whether the block shows its number; that of a list item is the item's mark. */
    def block(node: EditorNode, labelled: Boolean): String = node match
      case list: ListNode          => items(list)
      case quote: QuoteNode        => blocks(quote.id).split("\n", -1).map(l => if l.isEmpty || l.startsWith(">") then s">$l" else s"> $l").mkString("\n")
      case table: TableNode        => rows(table)
      case code: CodeBlockNode     => CodeBlockNode.textOf(code, document)
      case _: ThematicBreakNode    => Rule
      case element: ElementNode if holdsBlocks(element) => blocks(element.id)
      case element: ElementNode =>
        val label = if labelled then labels.labelOf(document, element.id).map(_.text + " ").getOrElse("") else ""
        label + inlined(element.id)
      case other => inlined(Vector(other))

    private def holdsBlocks(element: ElementNode): Boolean = children(element.id).exists {
      case _: InlineElementNode => false
      case _: ElementNode       => true
      case _                    => false
    }

    private def items(list: ListNode): String =
      val marked = children(list.id).zipWithIndex.map {
        case (item: ListItemNode, i) =>
          val mark = list.kind match
            case ListKind.Unordered => "- "
            case ListKind.Ordered =>
              item.children.headOption.flatMap(labels.labelOf(document, _)).map(_.text).getOrElse(s"${list.start + i}.") + " "
          val text = children(item.id).map(block(_, labelled = false)).mkString("\n")
          mark + text.replace("\n", "\n" + " " * mark.length)
        case (other, _) => block(other, labelled = false)
      }
      marked.mkString(if list.tight then "\n" else "\n\n")

    private def rows(table: TableNode): String =
      children(table.id).collect { case row: TableRowNode =>
        children(row.id).collect {
          case cell: TableCellNode if !cell.covered => blocks(cell.id).split("\n+").map(_.trim).filter(_.nonEmpty).mkString(" ")
        }.mkString(" | ")
      }.mkString("\n")

    private def inlined(id: NodeId): String = inlined(children(id))

    private def inlined(nodes: Vector[EditorNode]): String = nodes.map {
      case text: TextNode   => text.text
      case _: BreakNode     => "\n"
      case link: LinkNode   => linked(inlined(link.id), link.url.value)
      case image: ImageNode => if image.alt.trim.isEmpty then s"[${i18n"Image".now}]" else s"[${image.alt.trim}]"
      case element: ElementNode => inlined(element.id)
      case _                => ""
    }.mkString

    private def linked(text: String, url: String): String =
      def bare(s: String) = s.trim.stripPrefix("mailto:").stripPrefix("https://").stripPrefix("http://").stripSuffix("/")
      if bare(text) == bare(url) then text else if text.trim.isEmpty then url else s"$text <$url>"

  /** The document for a plain text: a paragraph per block between blank lines with a line break per line in it, and a
    * quote for lines behind ">", one in another where there are more of them (RFC 3676, 4.5).
    */
  def document(text: String, schema: Schema, ids: NodeIdGenerator)(using I18nRuntime): Either[String, Document] =
    val nodes = Vector.newBuilder[EditorNode]
    def next(): NodeId = ids.next(_ => false)
    def paragraph(lines: Vector[String]): NodeId =
      val made = MailText.paragraph(lines, () => next())
      nodes ++= made
      made.last.id
    def blocks(lines: Vector[String]): Vector[NodeId] =
      val quoted = lines.indexWhere(_.startsWith(">"))
      if quoted < 0 then lines.mkString("\n").split("\n\n", -1).toVector.map(b => paragraph(b.split("\n", -1).toVector))
      else
        // The blank line around a quote is the space between blocks, no paragraph.
        val before = lines.take(quoted)
        val above  = if before.lastOption.contains("") then before.init else before
        val (quote, rest) = lines.drop(quoted).span(_.startsWith(">"))
        val below  = if rest.headOption.contains("") then rest.tail else rest
        val first  = if above.isEmpty then Vector.empty else blocks(above)
        val inner  = blocks(quote.map(l => if l.startsWith("> ") then l.drop(2) else l.drop(1)))
        val id     = next()
        nodes += QuoteNode(id, inner)
        (first :+ id) ++ (if below.isEmpty then Vector.empty else blocks(below))
    val body = blocks(text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1).toVector)
    of(nodes.result(), body, schema, next())

  /** A paragraph of these lines with a line break between them: the nodes in it, and the paragraph last. */
  private[desktop] def paragraph(lines: Vector[String], next: () => NodeId): Vector[EditorNode] =
    val inlines = lines.zipWithIndex.flatMap { (line, i) =>
      val before = if i == 0 then Nil else Seq(BreakNode.hard(next()))
      before ++ (if line.isEmpty then Nil else Seq(TextNode(next(), line, MarkSet.empty)))
    }
    inlines :+ ParagraphNode(next(), inlines.map(_.id))

  /** A document of these nodes under ember's default template, in the language of JMail. */
  private[desktop] def of(body: Vector[EditorNode], blocks: Vector[NodeId], schema: Schema, root: NodeId)(using runtime: I18nRuntime): Either[String, Document] =
    val nodes = Vector.newBuilder[EditorNode]
    val head  = NodeId(s"${root.value}-head")
    nodes ++= body
    nodes += RootNode(root, blocks)
    nodes += DefaultTemplate.headOf(head)
    val defaults = DefaultTemplate.defaults
    nodes += StyleSheetNode.of(defaults.copy(marks = defaults.marks + Language(LanguageTag(Languages.javaLocale(runtime.locale.get).toLanguageTag))), DefaultTemplate.styles)
    nodes ++= DefaultTemplate.nodes.filterNot(_.isInstanceOf[StyleSheetNode])
    Document.build(schema, root, nodes.result(), Some(head)).left.map(_.map(_.render).mkString("; "))
