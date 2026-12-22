package com.anjunar.jmail.ui.desktop

import java.util.Locale
import scala.jdk.CollectionConverters.*

import javafx.scene.Parent
import javafx.scene.control.{ButtonBar, Dialog, DialogEvent, Label}
import javafx.scene.layout.{BorderPane, VBox}
import javafx.stage.Stage

import com.anjunar.scalaee.ui.javafx.control.dialog.DialogHeader
import com.anjunar.scalaee.ui.javafx.stage.{WindowHeaderBar, WindowHeaderLayout}

/** The frame of JMail's windows (DESIGN.md 7.2, 7.11), as in JCommander: on Windows and macOS a header of its own takes
  * the place of the title bar, and the system only draws its buttons in it (JavaFX's `HeaderBar`, a preview). On Linux
  * the preview would draw the whole frame itself, and the window manager's shadow, buttons and window menu would be
  * gone; so there the title bar stays, and only the main window has its bar, below it.
  */
object WindowFrame:
  private val Preview = "javafx.enablePreview"

  /** Turns the preview on; before JavaFX starts. `-Djavafx.enablePreview=true` or `false` decides otherwise. */
  def enable(): Unit =
    if ownFrame(Option(System.getProperty(Preview)), System.getProperty("os.name", "")) then
      System.setProperty(Preview, "true")
      System.setProperty("javafx.suppressPreviewWarning", "true")

  private[desktop] def ownFrame(explicit: Option[String], osName: String): Boolean =
    explicit.isEmpty && WindowHeaderLayout.forOs(osName) != WindowHeaderLayout.Linux

  /** `content` below a header with the title of `stage`; as it is where the system's title bar shows the title. Before
    * the stage is shown.
    */
  def titled(stage: Stage, content: Parent): Parent =
    if !WindowHeaderBar.nativeAvailable then content
    else
      stage.initStyle(WindowHeaderBar.stageStyle)
      val header = WindowHeaderBar()
      header.getStyleClass.add("title-header")
      val title = Label()
      title.getStyleClass.add("window-title")
      title.textProperty().bind(stage.titleProperty())
      WindowHeaderBar.draggable(title)
      val section = if header.headerLayout == WindowHeaderLayout.MacOS then header.center else header.start
      section.getChildren.add(title)
      val root = BorderPane(content)
      root.setTop(header)
      root.getStyleClass.add("titled")
      root

  /** The same for a dialog: its title in the header, its header text below. */
  def install(dialog: Dialog[?]): Unit =
    if WindowHeaderBar.nativeAvailable then
      val header  = DialogHeader.install(dialog)
      val heading = Label()
      heading.getStyleClass.add("dialog-heading")
      heading.setWrapText(true)
      heading.setMaxWidth(Double.MaxValue)
      heading.textProperty().bind(dialog.headerTextProperty())
      heading.visibleProperty().bind(heading.textProperty().isNotEmpty)
      heading.managedProperty().bind(heading.visibleProperty())
      dialog.getDialogPane.setHeader(VBox(header, heading))
    buttonOrder.foreach { order =>
      dialog.addEventHandler(DialogEvent.DIALOG_SHOWING, _ =>
        dialog.getDialogPane.lookupAll(".button-bar").asScala.foreach {
          case bar: ButtonBar => bar.setButtonOrder(order)
          case _              => ()
        })
    }

  /** KDE's order (Plasma HIG): the affirmative action before Cancel. JavaFX knows one order for all of Linux, GNOME's. */
  private val KdeButtonOrder = "L_HE+U+FBXI_YNOAC_R"

  private lazy val buttonOrder: Option[String] =
    Option.when(WindowHeaderLayout.current == WindowHeaderLayout.Linux &&
      kde(sys.env.get("XDG_CURRENT_DESKTOP"), sys.env.get("KDE_FULL_SESSION")))(KdeButtonOrder)

  private[desktop] def kde(currentDesktop: Option[String], fullSession: Option[String]): Boolean =
    currentDesktop.exists(_.split(':').exists(_.trim.toUpperCase(Locale.ROOT) == "KDE")) ||
      fullSession.exists(_.trim.equalsIgnoreCase("true"))
