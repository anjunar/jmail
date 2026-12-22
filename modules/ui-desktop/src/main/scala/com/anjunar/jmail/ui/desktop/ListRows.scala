package com.anjunar.jmail.ui.desktop

import javafx.scene.control.{ListCell, ListView}
import javafx.scene.control.skin.VirtualFlow

/** What the rows of JMail's lists have in common. */
private[desktop] object ListRows:
  /** The row is as wide as its list, and long words end in an ellipsis (DESIGN.md 7.4). A row that asks for more than the
    * list has is no matter of looks alone: JavaFX lays the rows out narrow, then wide, and with the lists of a real mailbox
    * that asked for the next layout every time, so an idle window drew sixty times a second.
    */
  def fit(cell: ListCell[?]): Unit = cell.setPrefWidth(0)

/** Tells when the last row of a list is on the screen: once, until the list grows, empties or scrolls away from its end.
  * The rows themselves cannot tell. JavaFX also fills a hidden cell with one row after the other, down to the last, to
  * learn their heights, and shows a cell it filled before without filling it again.
  */
private[desktop] final class ListEnd(list: ListView[?]):
  private var told = -1

  /** After a layout: whether the end came into sight and `wanted` holds; then it counts as told. */
  def reached(wanted: => Boolean): Boolean =
    val size = list.getItems.size
    if size == 0 || last != size - 1 then
      told = -1
      false
    else if told == size || !wanted then false
    else
      told = size
      true

  /** The index of the last row on the screen, -1 without one. */
  private def last: Int = list.lookup(".virtual-flow") match
    case flow: VirtualFlow[?] => Option(flow.getLastVisibleCell).fold(-1)(_.getIndex)
    case _                    => -1
