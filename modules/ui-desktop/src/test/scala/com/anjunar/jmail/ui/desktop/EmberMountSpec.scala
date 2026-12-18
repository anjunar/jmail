package com.anjunar.jmail.ui.desktop

import javafx.scene.Scene
import javafx.scene.layout.{BorderPane, Priority, VBox}
import javafx.stage.Stage

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.scalaee.ui.component.Runtime
import com.anjunar.scalaee.ui.javafx.component.FxRuntime
import ember.editor.actions.{ActionText, DocumentRibbon, DocumentViewOption, RibbonOptions}
import ember.editor.core.{Point, RangeSelection}
import ember.editor.document.DocumentProfile
import ember.editor.fxdocumentcontrol.{FxDocumentEditor, FxDocumentEditorOptions}
import ember.editor.fxribbon.FxEditorRibbon
import ember.editor.html.HtmlExport
import ember.editor.icons.EmberIcons
import ember.editor.richtext.{ParagraphNode, RichText}

/** E0 (HANDOVER-EMBER.md): the editor of ember, a component of Scala EE UI, as a node in a plain JavaFX window. */
final class EmberMountSpec extends AnyFunSuite:

  test("the editor with the mail ribbon stands in a plain JavaFX stage, takes text and gives HTML"):
    val profile = DocumentProfile()
    val (html, json, inScene, ribbon, disposed) = OnFx {
      val editor = FxDocumentEditor.create(None, FxDocumentEditorOptions(
        text = ActionText.German,
        view = DocumentViewOption.FlowOnly,
        profile = profile,
        additions = Vector(FxEditorRibbon.addition(RibbonOptions().withBase(DocumentRibbon.mail).withIcons(EmberIcons))))
      ).fold(e => fail(e), identity)
      FxRuntime.mountRoot(editor)
      val box = VBox(editor.node)
      VBox.setVgrow(editor.node, Priority.ALWAYS)
      val stage = Stage()
      stage.setScene(Scene(BorderPane(box), 860, 600))
      stage.show()
      stage.getScene.getRoot.applyCss()
      stage.getScene.getRoot.layout()
      val first = editor.session.document.inDocumentOrder.collectFirst { case p: ParagraphNode => p.id }.get
      editor.session.update(_.select(RangeSelection.caret(Point.childrenBefore(first, 0))): Unit)
      editor.session.dispatch(RichText.InsertText, "Grüße aus JMail")
      val result = (HtmlExport.render(editor.session.document, profile.html), editor.json,
        editor.node.getScene eq stage.getScene, FxEditorRibbon.of(editor).isDefined)
      stage.close()
      Runtime.unmount(editor)
      (result._1, result._2, result._3, result._4, editor.isDisposed)
    }
    info(html.toString)
    assert(html.exists(_.contains("Grüße aus JMail")), html)
    assert(json.contains("Grüße aus JMail"))
    assert(inScene && ribbon && disposed)
