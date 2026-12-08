package com.anjunar.jmail.imap

/** A set of UIDs as sorted, disjoint, non-adjacent ranges (RFC 3501 9, `sequence-set` without `*`). Compact for the
  * mostly contiguous UIDs of a mailbox: the sync token of a server without QRESYNC carries one (10.3).
  */
final class UidSet private (val ranges: Vector[(Long, Long)]):
  def isEmpty: Boolean  = ranges.isEmpty
  def nonEmpty: Boolean = ranges.nonEmpty
  def size: Long        = ranges.foldLeft(0L)((n, r) => n + r._2 - r._1 + 1)
  def min: Option[Long] = ranges.headOption.map(_._1)
  def max: Option[Long] = ranges.lastOption.map(_._2)

  def contains(uid: Long): Boolean =
    var lo = 0
    var hi = ranges.length - 1
    while lo <= hi do
      val mid    = (lo + hi) >>> 1
      val (a, b) = ranges(mid)
      if uid < a then hi = mid - 1
      else if uid > b then lo = mid + 1
      else return true
    false

  def ++(other: UidSet): UidSet = UidSet.normalise(ranges ++ other.ranges)

  def --(other: UidSet): UidSet =
    if other.isEmpty || isEmpty then this
    else
      val out = Vector.newBuilder[(Long, Long)]
      var j   = 0
      ranges.foreach { (a0, b) =>
        var a = a0
        while j < other.ranges.length && other.ranges(j)._2 < a do j += 1
        var k = j
        while a <= b && k < other.ranges.length && other.ranges(k)._1 <= b do
          val (c, d) = other.ranges(k)
          if c > a then out += a -> (c - 1)
          a = math.max(a, d + 1)
          k += 1
        if a <= b then out += a -> b
      }
      UidSet(out.result())

  /** The UIDs from `from` to `to`, both included. */
  def within(from: Long, to: Long): UidSet =
    if from > to then UidSet.empty
    else UidSet(ranges.flatMap((a, b) => if b < from || a > to then None else Some(math.max(a, from) -> math.min(b, to))))

  /** The `n` largest UIDs. */
  def largest(n: Long): UidSet =
    val out  = List.newBuilder[(Long, Long)]
    var left = n
    var i    = ranges.length - 1
    while left > 0 && i >= 0 do
      val (a, b) = ranges(i)
      val take   = math.min(left, b - a + 1)
      out += (b - take + 1) -> b
      left -= take
      i -= 1
    UidSet(out.result().reverse.toVector)

  /** The UIDs one by one, largest first. */
  def descending: Iterator[Long] = ranges.reverseIterator.flatMap((a, b) => Iterator.iterate(b)(_ - 1).take((b - a + 1).toInt))

  def toVector: Vector[Long] = ranges.flatMap((a, b) => a to b)

  /** In IMAP's syntax: `1:3,5,9:12`; empty for the empty set. */
  def render: String =
    ranges.map((a, b) => if a == b then a.toString else s"$a:$b").mkString(",")

  override def equals(other: Any): Boolean = other match
    case o: UidSet => o.ranges == ranges
    case _         => false
  override def hashCode: Int    = ranges.hashCode
  override def toString: String = s"UidSet($render)"

object UidSet:
  val empty: UidSet = UidSet(Vector.empty)

  def of(uids: Iterable[Long]): UidSet = normalise(uids.iterator.map(u => u -> u).toVector)

  def range(from: Long, to: Long): UidSet = if from > to then empty else UidSet(Vector(from -> to))

  /** `1:3,5`; a part that is not a number or a range of numbers ends the reading with what was read so far. Hand-split:
    * `split` takes a regular expression (5.3).
    */
  def parse(s: String): UidSet =
    val out  = Vector.newBuilder[(Long, Long)]
    var from = 0
    var ok   = true
    while ok && from < s.length do
      val comma = s.indexOf(',', from) match
        case -1 => s.length
        case k  => k
      val part  = s.substring(from, comma)
      val colon = part.indexOf(':')
      val (a, b) = if colon < 0 then (part.toLongOption, part.toLongOption) else (part.substring(0, colon).toLongOption, part.substring(colon + 1).toLongOption)
      (a, b) match
        case (Some(x), Some(y)) => out += math.min(x, y) -> math.max(x, y)
        case _                  => ok = false
      from = comma + 1
    normalise(out.result())

  private def normalise(rs: Vector[(Long, Long)]): UidSet =
    if rs.isEmpty then empty
    else
      val sorted = rs.sortBy(_._1)
      val out    = Vector.newBuilder[(Long, Long)]
      var (a, b) = sorted.head
      sorted.tail.foreach { (c, d) =>
        if c <= b + 1 then b = math.max(b, d)
        else
          out += a -> b
          a = c; b = d
      }
      out += a -> b
      UidSet(out.result())
