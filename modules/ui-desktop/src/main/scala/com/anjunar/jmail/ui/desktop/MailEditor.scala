package com.anjunar.jmail.ui.desktop

import javafx.geometry.Insets
import javafx.scene.layout.Region

import com.anjunar.scalaee.ui.component.Runtime
import com.anjunar.scalaee.ui.javafx.component.FxRuntime
import ember.editor.actions.{ActionText, DocumentRibbon, DocumentViewOption, RibbonOptions}
import ember.editor.core.{ExtensionResolver, NodeIdGenerator, Point, RangeSelection}
import ember.editor.document.DocumentProfile
import ember.editor.fx.FxTheme
import ember.editor.fxdocument.FxDocumentViews
import ember.editor.fxdocumentcontrol.{FxDocumentEditor, FxDocumentEditorOptions}
import ember.editor.fxribbon.FxEditorRibbon
import ember.editor.icons.EmberIcons
import ember.editor.json.DocumentJson

/** The editor of ember in the composer (11.9): one continuous text under the mail ribbon, in German. It is a component
  * of Scala EE UI without a window of its own (`FxRuntime.mountRoot`); its node goes into the composer's scene like any
  * other. On the FX thread; `close` takes it down.
  */
final class MailEditor private (private[desktop] val component: FxDocumentEditor):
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

  def close(): Unit = if !component.isDisposed then Runtime.unmount(component)

object MailEditor:
  /** The editor for a document it gave before, or for a plain text; or why there is none. */
  def open(document: Option[String], text: String, dark: Boolean): Either[String, MailEditor] =
    for
      source <- document.fold(documentOf(text))(Right(_))
      editor <- FxDocumentEditor.create(Some(source), options())
    yield
      editor.theme = look(dark)
      MailEditor(FxRuntime.mountRoot(editor))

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
  private def options(): FxDocumentEditorOptions = FxDocumentEditorOptions(
    text = ActionText.German,
    view = DocumentViewOption.FlowOnly,
    profile = DocumentProfile(),
    additions = Vector(FxEditorRibbon.addition(RibbonOptions().withBase(DocumentRibbon.mail).withIcons(EmberIcons))))

  private def documentOf(text: String): Either[String, String] =
    val profile = DocumentProfile()
    val ids     = NodeIdGenerator.random("d")
    for
      resolved <- ExtensionResolver.resolve(profile.extensions(ids)).left.map(_.map(_.render).mkString("; "))
      document <- MailText.document(text, resolved.schema, ids)
      json     <- DocumentJson.encodeToString(document, profile.json).left.map(_.map(_.message).mkString("; "))
    yield json
