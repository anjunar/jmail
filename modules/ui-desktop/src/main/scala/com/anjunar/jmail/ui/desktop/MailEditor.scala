package com.anjunar.jmail.ui.desktop

import javafx.geometry.Insets
import javafx.scene.layout.Region

import com.anjunar.jmail.presentation.Quoting
import com.anjunar.scalaee.ui.component.Runtime
import com.anjunar.scalaee.ui.i18n.I18nRuntime
import com.anjunar.scalaee.ui.javafx.component.FxRuntime
import ember.editor.actions.{DocumentRibbon, DocumentViewOption, RibbonOptions}
import ember.editor.core.{Document, ExtensionResolver, NodeId, NodeIdGenerator, Point, RangeSelection, Schema}
import ember.editor.document.DocumentProfile
import ember.editor.fx.FxTheme
import ember.editor.fxdocument.FxDocumentViews
import ember.editor.fxdocumentcontrol.{FxDocumentEditor, FxDocumentEditorOptions}
import ember.editor.fxribbon.FxEditorRibbon
import ember.editor.icons.EmberIcons
import ember.editor.json.DocumentJson
import ember.editor.languages.EditorLanguage
import ember.editor.richtext.QuoteNode

/** The editor of ember in the composer (11.9): one continuous text under the mail ribbon, in the
  * language JMail had when it opened. It is a component of Scala EE UI without a window of its own (`FxRuntime.mountRoot`); its node goes into the composer's scene like any
  * other. On the FX thread; `close` takes it down. `lost`: the HTML it was opened with has something the editor cannot
  * hold.
  */
final class MailEditor private (private[desktop] val component: FxDocumentEditor, val lost: Boolean)(using I18nRuntime):
  /** What stands in the window: the ribbon and the text below it. */
  def node: Region = component.node

  /** The document in ember's JSON, to go on writing with. */
  def document: String = component.json

  /** The document as plain text. */
  def text: String = MailText.of(component.session.document, component.options.profile.labels)

  /** The document as the HTML of a mail; None where something in it has no form in HTML. */
  def html: Option[String] = MailHtml.of(component.session.document, component.options.profile.html)

  /** Shows the text in the colours of the light or the dark theme (DESIGN.md 7.7); the document stays as it is. */
  def follow(dark: Boolean): Unit = component.theme = MailEditor.look(dark)

  /** Calls `listener` after changes, once typing pauses. */
  def onChange(listener: () => Unit): Unit = component.onChange(_ => listener())

  /** The caret to the start of the text, and the focus into it: an answer is written above what it quotes. */
  def focusStart(): Unit =
    val session = component.session
    session.document.childrenOf(session.document.rootId).headOption.foreach { first =>
      session.update(_.select(RangeSelection.caret(Point.childrenBefore(first, 0))): Unit)
    }
    component.focus()

  /** The signature `after` in place of `before`, in the document as `Quoting.swapSignature` does it in a text: the
    * paragraph "-- " with `before` goes or changes; without one, `after` goes above the quote or the forwarded message,
    * or at the end. One step to undo. False: nothing changed, as where the user changed the signature that stood there.
    */
  def swapSignature(before: String, after: String): Boolean =
    val session = component.session
    val doc     = session.document
    val root    = doc.rootId
    val blocks  = doc.childrenOf(root)
    val texts   = blocks.map(MailText.of(doc, component.options.profile.labels, _))
    val quote =
      val first = blocks.indices.find(i => doc.node(blocks(i)).exists(_.isInstanceOf[QuoteNode]) || Quoting.isForwardHead(texts(i)))
      first.fold(blocks.size)(i => if i > 0 && !Quoting.isForwardHead(texts(i)) && Quoting.isWroteLine(texts(i - 1)) then i - 1 else i)
    val place: Option[(Int, Boolean)] =
      if before == after then None
      else if before.nonEmpty then
        val found = texts.indices.filter(texts(_) == s"-- \n$before")
        found.find(_ < quote).orElse(found.headOption).map(_ -> true)
      else Option.when(after.nonEmpty)(quote -> false)
    place.exists { (at, replace) =>
      val ids  = NodeIdGenerator.random("s")
      val made = scala.collection.mutable.Set.empty[NodeId]
      def next(): NodeId =
        val id = ids.next(id => doc.contains(id) || made(id))
        made += id
        id
      session.update { tx =>
        if replace then tx.remove(blocks(at)): Unit
        if after.nonEmpty then
          val nodes = MailText.paragraph(s"-- \n$after".split("\n", -1).toVector, () => next())
          tx.insert(root, at, nodes.last, nodes.init): Unit
      }.isRight
    }

  def close(): Unit = if !component.isDisposed then Runtime.unmount(component)

object MailEditor:
  /** The editor for a document it gave before, else for the HTML of a draft, else for a plain text; or why there is
    * none.
    */
  def open(document: Option[String], html: Option[String], text: String, dark: Boolean)(using I18nRuntime): Either[String, MailEditor] =
    for
      source <- document match
        case Some(d) => Right(d -> false)
        case None    => html.fold(documentOf((schema, ids, _) => MailText.document(text, schema, ids).map(_ -> false)))(h =>
            documentOf((schema, ids, profile) => MailHtml.document(h, schema, profile, ids)))
      (json, lost) = source
      editor <- FxDocumentEditor.create(Some(json), options())
    yield
      editor.theme = look(dark)
      MailEditor(FxRuntime.mountRoot(editor), lost)

  /** The page of the editor in the colours of the tokens. What the document colours itself ember keeps readable on it. */
  private[desktop] def look(dark: Boolean): FxTheme =
    def token(name: String) = Theme.colour(name, dark)
    FxDocumentViews.theme.copy(
      textColor = token("text"),
      linkColor = token("accent-text"),
      codeColor = token("danger"),
      mutedColor = token("muted"),
      background = token("panel"),
      codeBackground = token("well"),
      ruleColor = token("edge"),
      selectionColor = token("accent").deriveColor(0, 1, 1, 0.3),
      nodeSelectionColor = token("accent").deriveColor(0, 1, 1, 0.2),
      caretColor = token("text"),
      padding = Insets(18, 24, 18, 24))

  // A profile follows the session of its editor, so every editor has its own.
  private def options()(using runtime: I18nRuntime): FxDocumentEditorOptions = FxDocumentEditorOptions(
    text = EditorLanguage.text(runtime.locale.get.code),
    view = DocumentViewOption.FlowOnly,
    profile = DocumentProfile(),
    additions = Vector(FxEditorRibbon.addition(RibbonOptions().withBase(DocumentRibbon.mail).withIcons(EmberIcons))))

  private def documentOf(make: (Schema, NodeIdGenerator, DocumentProfile) => Either[String, (Document, Boolean)]): Either[String, (String, Boolean)] =
    val profile = DocumentProfile()
    val ids     = NodeIdGenerator.random("d")
    for
      resolved <- ExtensionResolver.resolve(profile.extensions(ids)).left.map(_.map(_.render).mkString("; "))
      made     <- make(resolved.schema, ids, profile)
      json     <- DocumentJson.encodeToString(made._1, profile.json).left.map(_.map(_.message).mkString("; "))
    yield json -> made._2
