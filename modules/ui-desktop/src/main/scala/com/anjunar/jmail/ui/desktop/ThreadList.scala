package com.anjunar.jmail.ui.desktop

import javafx.css.PseudoClass
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.{Button, Label, ScrollPane}
import javafx.scene.input.MouseButton
import javafx.scene.layout.{HBox, Priority, Region, VBox}

import com.anjunar.jmail.presentation.{ConversationRow, MessageKey}
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** The conversation as a native list above the message (11.8): one line per message, the open one in ink. The message
  * keeps the room: a long conversation shows the open message and its neighbours, and a line that unfolds the rest.
  * Unfolded, the list scrolls within [[ThreadList.OpenRows]] lines. It stays unfolded while one goes through the
  * conversation and folds with the next one.
  */
final class ThreadList(open: ConversationRow => Unit, menu: (ConversationRow, Double, Double) => Unit = (_, _, _) => ())(using I18nRuntime) extends VBox(2):
  import ThreadList.*

  private var rows     = Vector.empty[ConversationRow]
  private var unfolded = false

  private val toggle = Button()
  toggle.getStyleClass.addAll("link-button", "thread-toggle")
  toggle.setOnAction { _ =>
    unfolded = !unfolded
    render(reveal = true)
  }
  private val lines = VBox(2)
  // The limit is on the preferred height: the minimum follows it, and JavaFX puts a minimum before a maximum.
  private val pane = new ScrollPane(lines):
    override protected def computePrefHeight(width: Double): Double =
      math.min(super.computePrefHeight(width), OpenRows * RowHeight + (OpenRows - 1) * 2)
  pane.getStyleClass.add("thread-scroll")
  pane.setFitToWidth(true)
  pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
  pane.setMaxHeight(Region.USE_PREF_SIZE)
  pane.setMinHeight(Region.USE_PREF_SIZE)

  getStyleClass.add("thread")
  managedProperty().bind(visibleProperty())
  setVisible(false)

  def show(items: Seq[ConversationRow]): Unit =
    val before = rows.iterator.map(_.key).toSet[MessageKey]
    val same   = items.exists(r => before(r.key))
    if !same then unfolded = false
    rows = items.toVector
    setVisible(rows.nonEmpty)
    render(reveal = !same)

  private def render(reveal: Boolean): Unit =
    val long = rows.size > ShortRows
    if !long then
      lines.getChildren.clear()
      getChildren.setAll(rows.map(line)*)
    else if !unfolded then
      lines.getChildren.clear()
      val count = rows.size
      toggle.setText(i18n"Show all $count messages".now)
      toggle.setGraphic(Glyphs("chevronRight", 13, "muted"))
      getChildren.setAll((toggle +: around(rows, rows.indexWhere(_.current)).map(line))*)
    else
      toggle.setText(i18n"Show less".now)
      toggle.setGraphic(Glyphs("chevronDown", 13, "muted"))
      lines.getChildren.setAll(rows.map(line)*)
      if !getChildren.contains(pane) then getChildren.setAll(toggle, pane)
      if reveal then javafx.application.Platform.runLater(() => revealCurrent())

  /** Scrolls the open message into the middle of the unfolded list. */
  private def revealCurrent(): Unit =
    val at = rows.indexWhere(_.current)
    if unfolded && at >= 0 && at < lines.getChildren.size then
      // From the root: a list just unfolded has no height of its own yet.
      Option(getScene).foreach { s =>
        s.getRoot.applyCss()
        s.getRoot.layout()
      }
      val view = pane.getViewportBounds.getHeight
      val room = lines.getHeight - view
      val box  = lines.getChildren.get(at).getBoundsInParent
      if room > 0 then pane.setVvalue(math.max(0.0, math.min(1.0, (box.getCenterY - view / 2) / room)))

  private def line(r: ConversationRow): Node =
    val who = Label(Texts.sender(r.from))
    who.getStyleClass.add("thread-from")
    val where = Label(Texts.role(r.role, r.folderName))
    where.getStyleClass.add("thread-folder")
    val when = Label(Texts.shortDate(r.date))
    when.getStyleClass.add("thread-date")
    val gap = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    val box = HBox(8, Glyphs(MailWindow.folderGlyph(r.role), 13, "muted"), who, gap, where, when)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("thread-item")
    box.pseudoClassStateChanged(Current, r.current)
    box.pseudoClassStateChanged(Unread, !r.seen)
    box.setOnMouseClicked(e => if e == null || e.getButton == MouseButton.PRIMARY then open(r))
    box.setOnContextMenuRequested { e =>
      e.consume()
      menu(r, e.getScreenX, e.getScreenY)
    }
    box

object ThreadList:
  /** Up to here a conversation shows as a whole. */
  val ShortRows = 4
  /** Lines of a long conversation while it is folded. */
  val FoldedRows = 3
  /** Lines in sight while it is unfolded; the others scroll. */
  val OpenRows = 7
  private val RowHeight = 22.0

  private val Current = PseudoClass.getPseudoClass("current")
  private val Unread  = PseudoClass.getPseudoClass("unread")

  /** The open message with its neighbours, at the ends the nearest ones; without an open message the newest. */
  def around[A](all: Vector[A], current: Int): Vector[A] =
    val at   = if current < 0 then all.size - 1 else current
    val from = math.max(0, math.min(at - FoldedRows / 2, all.size - FoldedRows))
    all.slice(from, from + FoldedRows)
