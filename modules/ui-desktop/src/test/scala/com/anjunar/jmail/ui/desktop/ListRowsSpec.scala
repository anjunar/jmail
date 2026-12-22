package com.anjunar.jmail.ui.desktop

import javafx.collections.FXCollections
import javafx.scene.Scene
import javafx.scene.control.{Label, ListCell, ListView, ScrollBar}
import javafx.scene.layout.{BorderPane, HBox}

import org.scalatest.funsuite.AnyFunSuite

/** An idle window draws nothing: long subjects and long lists come to rest after they are laid out. */
final class ListRowsSpec extends AnyFunSuite:
  private final class Shown(count: Int, words: String, fit: Boolean):
    private final class Cell extends ListCell[String]:
      if fit then ListRows.fit(this)
      private val label = Label()
      private val box   = HBox(label)
      override def updateItem(item: String, empty: Boolean): Unit =
        super.updateItem(item, empty)
        if empty || item == null then setGraphic(null)
        else
          label.setText(item)
          setGraphic(box)
    val list = ListView[String](FXCollections.observableArrayList((1 to count).map(i => s"$i $words")*))
    list.setCellFactory(_ => Cell())
    val root  = BorderPane(list)
    val scene = Scene(root, 300, 200)

    /** Layouts until nothing asks for another one; `limit` when it never ends. */
    def passes(limit: Int): Int =
      root.applyCss()
      var n = 0
      while n < limit && (n == 0 || root.isNeedsLayout) do
        root.applyCss()
        root.layout()
        n += 1
      n

  test("rows with long words come to rest, as wide as their list"):
    OnFx {
      val s = Shown(40, "a subject that is far longer than the list is wide " * 4, fit = true)
      assert(s.passes(200) < 200, "the list asks for a layout after every layout")
      val bars = s.list.lookupAll(".scroll-bar").toArray.collect { case b: ScrollBar => b }
      assert(!bars.exists(b => b.getOrientation == javafx.geometry.Orientation.HORIZONTAL && b.isVisible))
    }

  test("the end of a list is told when it comes into sight, once, and again after the list grew or was left"):
    OnFx {
      val s   = Shown(40, "row", fit = true)
      val end = ListEnd(s.list)
      s.passes(200)
      assert(!end.reached(true), "the last row is far below")
      def show(row: Int): Unit =
        s.list.scrollTo(row)
        s.passes(200)
      show(39)
      assert(!end.reached(false), "nothing older is there")
      assert(end.reached(true))
      assert(!end.reached(true), "told already")
      s.list.getItems.add("one more")
      show(40)
      assert(end.reached(true))
      show(0)
      assert(!end.reached(true))
      show(40)
      assert(end.reached(true))
    }
