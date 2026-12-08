package com.anjunar.jmail.spike.sqlite

import com.anjunar.jmail.platform.desktop.FfmSqliteDriver
import com.anjunar.jmail.spi.SqliteStatement
import com.anjunar.scalaee.property.ListProperty
import com.anjunar.scalaee.property.javafx.{FxScope, asObservableList}

import javafx.animation.AnimationTimer
import javafx.application.{Application, Platform}
import javafx.collections.{ObservableList, ObservableListBase}
import javafx.scene.Scene
import javafx.scene.control.{ListCell, ListView}
import javafx.stage.Stage

import java.io.File
import java.util.SplittableRandom
import scala.collection.mutable

/** D0.3, second half: a million ids in a JavaFX list (12.4, XR-M3). Throw-away code.
  *
  * Loads the folder's id index from the store of `Main`, then shows it in a `ListView` three ways and scrolls each by
  * program while counting frame times: (A) a `ListProperty[Long]` of Scala EE Property through its JavaFX bridge, (B) a
  * plain `FXCollections` list of boxed ids, (C) a virtual list over the `Array[Long]` (what XR-M3 would ask for). Rows
  * come from a page cache filled by id from SQLite, as 12.4 describes; here on the FX thread, in JMail in the background.
  */
object ListMain:
  def main(args: Array[String]): Unit = Application.launch(classOf[ListSpike], args*)

final class ListSpike extends Application:
  private val db     = FfmSqliteDriver.system().open("target/d03/mail.db", readOnly = true)
  private val byId   = db.prepare("SELECT e.id, c.sender, c.subject, e.date FROM entry e JOIN content c ON c.id = e.content WHERE e.id IN (SELECT value FROM json_each(?1))")
  private var ids    = Array.emptyLongArray
  private val pages  = mutable.LinkedHashMap[Int, Map[Long, String]]() // page of 64 positions -> rows, LRU-ish
  private val list   = ListView[Long]()
  private var stage: Stage = null

  private def heapMb(): Double =
    System.gc(); Thread.sleep(200)
    val r = java.lang.Runtime.getRuntime
    (r.totalMemory - r.freeMemory) / 1048576.0

  private def say(s: String): Unit = println(s)

  private def row(index: Int, id: Long): String =
    val page = index / 64
    val rows = pages.getOrElseUpdate(page, {
      if pages.size > 64 then pages.remove(pages.head._1)
      val from = page * 64
      val some = ids.slice(from, math.min(ids.length, from + 64))
      byId.bindText(1, some.mkString("[", ",", "]"))
      val b = Map.newBuilder[Long, String]
      while byId.step() do b += byId.long(0) -> s"${byId.text(1).takeWhile(_ != '<')} - ${byId.text(2)}"
      byId.reset()
      b.result()
    })
    rows.getOrElse(id, "…")

  override def start(primary: Stage): Unit =
    stage = primary
    val index = db.prepare("SELECT id FROM entry WHERE folder = 1 ORDER BY date DESC, id")
    val buf   = mutable.ArrayBuilder.make[Long]
    val t     = System.nanoTime()
    while index.step() do buf += index.long(0)
    index.close()
    ids = buf.result()
    say(f"RESULT id index: ${ids.length} ids in ${(System.nanoTime() - t) / 1e6}%.0f ms")
    list.setCellFactory(_ => new ListCell[Long]:
      override def updateItem(item: Long, empty: Boolean): Unit =
        super.updateItem(item, empty)
        setText(if empty then null else row(getIndex, item))
    )
    list.setFixedCellSize(24)
    primary.setTitle(s"JMail D0.3 ${ProcessHandle.current().pid()}")
    primary.setScene(Scene(list, 700, 800))
    primary.setAlwaysOnTop(true)
    primary.show()
    variants(List("A ListProperty + bridge" -> propertyList, "B FXCollections" -> fxList, "C virtual list" -> virtualList))

  private given scope: (FxScope & AutoCloseable) = FxScope.manual(e => e.printStackTrace())

  private def propertyList(): ObservableList[Long] =
    val p = ListProperty.from(ids.iterator)
    p.asObservableList

  private def fxList(): ObservableList[Long] =
    val l = javafx.collections.FXCollections.observableArrayList[Long]()
    val boxed = new java.util.ArrayList[Long](ids.length)
    ids.foreach(boxed.add)
    l.setAll(boxed)
    l

  private def virtualList(): ObservableList[Long] =
    val a = ids
    new ObservableListBase[Long]:
      def get(i: Int): Long = a(i)
      def size(): Int       = a.length

  /** Builds each variant, shows it, scrolls 600 frames in steps of 1500 rows and 120 frames of random jumps. */
  private def variants(rest: List[(String, () => ObservableList[Long])]): Unit = rest match
    case Nil =>
      scope.close(); byId.close(); db.close()
      Platform.exit()
    case (name, make) :: tail =>
      list.setItems(null)
      val before = heapMb()
      val t0     = System.nanoTime()
      val items  = make()
      val built  = (System.nanoTime() - t0) / 1e6
      val after  = heapMb()
      val t1     = System.nanoTime()
      list.setItems(items)
      list.scrollTo(0)
      Platform.runLater { () =>
        val shown = (System.nanoTime() - t1) / 1e6
        say(f"RESULT $name: built in $built%.0f ms, +${after - before}%.0f MB heap, first frame after ${shown}%.0f ms")
        val frames = mutable.ArrayBuffer[Double]()
        val rnd    = SplittableRandom(3)
        var last   = 0L
        var n      = 0
        new AnimationTimer:
          def handle(now: Long): Unit =
            if last != 0 then frames += (now - last) / 1e6
            last = now
            n += 1
            if n <= 600 then list.scrollTo((n * 1500) % ids.length)
            else if n <= 720 then list.scrollTo(rnd.nextInt(ids.length))
            else
              stop()
              val s = frames.sorted
              say(f"RESULT $name: ${s.size} frames, median ${s(s.size / 2)}%.1f ms, p99 ${s((s.size * 0.99).toInt)}%.1f ms, max ${s.last}%.1f ms, over 33 ms: ${s.count(_ > 33.4)}")
              Platform.runLater(() => variants(tail))
        .start()
      }
