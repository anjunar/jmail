package com.anjunar.jmail.ui.desktop

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import scala.jdk.CollectionConverters.*

import javafx.application.{ColorScheme, Platform}
import javafx.beans.property.{ReadOnlyBooleanProperty, ReadOnlyBooleanWrapper}
import javafx.beans.value.ChangeListener
import javafx.scene.Scene
import javafx.scene.paint.Color
import javafx.scene.text.Font

import com.anjunar.scalaee.property.{ReadOnlyProperty, Subscription}

/** Light (paper) and dark (graphite) for every scene of JMail (DESIGN.md, sections 3 and 13.1). The setting
  * `general.theme` says `system`, `light` or `dark`; `system` follows the colour scheme of Windows. A scene gets the
  * token sheet of the theme and the one rules sheet `jmail.css`, which knows only the token names; its fill is
  * `-jm-canvas`, and its colour scheme tells Windows to draw the frame of the window light or dark.
  */
final class Theme(setting: ReadOnlyProperty[String]):
  private val darkOf = ReadOnlyBooleanWrapper(false)
  private var scenes = Vector.empty[Scene]

  /** Whether the dark theme is in force; on the FX thread. */
  val dark: ReadOnlyBooleanProperty = darkOf.getReadOnlyProperty

  private val system: ChangeListener[ColorScheme] = (_, _, _) => update()
  Platform.getPreferences.colorSchemeProperty().addListener(system)
  private val follow: Subscription = setting.observe(_ => update())
  update()

  /** Gives `scene` the theme, now and whenever it changes. */
  def dress(scene: Scene): Unit =
    if !scenes.contains(scene) then scenes :+= scene
    apply(scene)

  def forget(scene: Scene): Unit = scenes = scenes.filterNot(_ eq scene)

  def close(): Unit =
    follow.close()
    Platform.getPreferences.colorSchemeProperty().removeListener(system)
    scenes = Vector.empty

  private def update(): Unit =
    val now = setting.get match
      case "dark"  => true
      case "light" => false
      case _       => Platform.getPreferences.getColorScheme == ColorScheme.DARK
    if now != darkOf.get || scenes.isEmpty then
      darkOf.set(now)
      scenes.foreach(apply)

  private def apply(scene: Scene): Unit =
    val isDark = darkOf.get
    scene.getStylesheets.setAll(Theme.tokens(isDark), Theme.rules)
    scene.setFill(Theme.canvas(isDark))
    scene.getPreferences.setColorScheme(if isDark then ColorScheme.DARK else ColorScheme.LIGHT)

object Theme:
  /** `-jm-canvas` of the two token sheets: the scene behind everything, and the frame of the window. */
  def canvas(dark: Boolean): Color = Color.web(if dark then "#101114" else "#eef0f4")

  /** A colour of the token sheet by its name without `-jm-`, for what is drawn without CSS. */
  def colour(name: String, dark: Boolean): Color =
    (if dark then darkColours else lightColours).getOrElse(name, throw IllegalArgumentException(s"no colour token $name"))

  private lazy val lightColours = colours(dark = false)
  private lazy val darkColours  = colours(dark = true)

  private def colours(dark: Boolean): Map[String, Color] =
    val in    = resource(if dark then "jmail-tokens-dark.css" else "jmail-tokens-light.css").openStream()
    val sheet = try String(in.readAllBytes(), UTF_8) finally in.close()
    """-jm-([a-z0-9-]+):\s*(#[0-9a-fA-F]{6})\s*;""".r.findAllMatchIn(sheet).map(m => m.group(1) -> Color.web(m.group(2))).toMap

  /** Code fonts in order of preference (DESIGN.md, section 4); JavaFX CSS takes one family. */
  val CodeFonts: Seq[String] = Seq("Cascadia Mono", "JetBrains Mono", "Consolas")

  def tokens(dark: Boolean): String =
    resource(if dark then "jmail-tokens-dark.css" else "jmail-tokens-light.css").toExternalForm

  /** `jmail.css` with the installed fonts: the code font for "Monospaced", and bold where Segoe UI Semibold is
    * missing. As a data URI, made once.
    */
  lazy val rules: String =
    val installed = Font.getFamilies.asScala.toSet
    val in        = resource("jmail.css").openStream()
    val css       = try String(in.readAllBytes(), UTF_8) finally in.close()
    val code      = CodeFonts.find(installed).getOrElse("Monospaced")
    val withCode  = css.replace("\"Monospaced\"", "\"" + code + "\"")
    val themed =
      if installed("Segoe UI Semibold") then withCode
      else withCode.replace("-fx-font-family: \"Segoe UI Semibold\";", "-fx-font-weight: bold;")
    "data:text/css;base64," + Base64.getEncoder.encodeToString(themed.getBytes(UTF_8))

  private def resource(name: String): java.net.URL =
    Option(classOf[MailWindow].getResource(name)).getOrElse(throw IllegalStateException(s"missing resource $name"))
