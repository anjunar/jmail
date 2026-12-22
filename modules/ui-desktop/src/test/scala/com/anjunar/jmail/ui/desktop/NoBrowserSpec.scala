package com.anjunar.jmail.ui.desktop

import javafx.scene.Scene
import javafx.scene.control.{Label, TextArea}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.browser.{BrowserHost, Frame, HostConnection, HostLauncher, HostState}
import com.anjunar.jmail.presentation.{MailDocument, RemoteContentPolicy, ResourceResolver, WebContent, WebDocument, WebEvents, WebProfile}
import com.anjunar.jmail.spi.testkit.{ManualAppThread, ManualTasks, MemoryLog}
import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.property.Property
import com.anjunar.scalaee.ui.i18n.I18nRuntime

/** A host that will not come (Linux without a sandbox, a damaged installation) leaves the text of the message to read. */
final class NoBrowserSpec extends AnyFunSuite:
  private given I18nRuntime = Languages.createRuntime(Some("de"))

  /** A host too new for this JMail: starting it again would change nothing. */
  private object TooNew extends HostLauncher:
    def launch(onFrame: Frame => Unit, onExit: Int => Unit): HostConnection =
      val connection = new HostConnection:
        def send(frames: Seq[Frame]): Unit = ()
        def close(): Unit                  = onExit(0)
        def kill(): Unit                   = onExit(1)
      said = () => onFrame(Frame.message(0, Json.Obj("type" -> Json.Str("hello"), "protocol" -> Json.Num(99), "oldest" -> Json.Num(99))))
      connection
    var said: () => Unit = () => ()

  test("without a browser the pane shows the text of the message"):
    OnFx {
      val app      = ManualAppThread(onAppThread = false)
      val host     = BrowserHost(TooNew, ManualTasks(), app, MemoryLog(), "de")
      val document = Property[WebDocument](WebDocument.Blank)
      val pane = MailWebPane(WebContent(WebProfile.Mail, document, Property(RemoteContentPolicy.Blocked), ResourceResolver.none, WebEvents.none),
        host, app)
      val _    = Scene(pane, 600, 400)
      val area = pane.lookup(".web-text").asInstanceOf[TextArea]
      def page(body: MailDocument.Body) = WebDocument.Page(MailDocument.page(body, "m1", RemoteContentPolicy.Blocked).html, MailDocument.origin("m1"))

      host.start()
      app.runAll()
      document.set(page(MailDocument.Body.Plain("Hallo\n\n> zitiert")))
      assert(!area.getParent.isVisible, "a host that starts gets its time")
      TooNew.said()
      app.runAll()
      assert(host.state match { case HostState.Failed(_, retry) => !retry; case _ => false })
      assert(area.getParent.isVisible && !area.isEditable && area.getText == "Hallo\n\n> zitiert")
      val note = pane.lookup(".web-text-note").asInstanceOf[Label]
      assert(note.getText.contains("nicht verfügbar") && note.getText.endsWith("JMail zeigt den Text der E-Mail."))
      document.set(page(MailDocument.Body.Html("<style>p{color:red}</style><p>Eins</p><p>Zwei &amp; drei</p>")))
      assert(area.getText == "Eins\n\nZwei & drei" || area.getText == "Eins\nZwei & drei", area.getText)
      document.set(page(MailDocument.Body.Html("<table><tr><td>Q1</td><td>12</td></tr></table>")))
      assert(area.getText == "Q1  12", area.getText)
      document.set(WebDocument.Blank)
      assert(!area.getParent.isVisible && area.getText.isEmpty, "the last message does not stay behind")
      pane.close()
    }
