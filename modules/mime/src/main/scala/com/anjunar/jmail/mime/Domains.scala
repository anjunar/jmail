package com.anjunar.jmail.mime

import com.anjunar.jmail.spi.CharsetLabels.lower

/** Domains as a reader tells them apart: who they belong to, and which look like each other. */
object Domains:
  /** Second levels under a country where anyone registers the third: `example.co.uk`. An approximation of the public
    * suffix list, which JMail does not carry: an unknown suffix makes two owners one, and a warning is missed.
    */
  private val SecondLevels = Set("co", "com", "org", "net", "gov", "ac", "edu", "or", "ne", "go", "gv", "gob", "nom")

  /** The domain someone registered: `example.org` for `mail.example.org` (RFC 7489 calls it the organizational one). */
  def registered(domain: String): String =
    val labels = splitOn(trimmed(domain), '.')
    val keep   = if labels.size >= 3 && labels.last.length == 2 && SecondLevels(labels(labels.size - 2)) then 3 else 2
    labels.takeRight(keep).mkString(".")

  def sameOwner(a: String, b: String): Boolean = registered(a) == registered(b)

  /** The registered name without its ending: `paypal` for `www.paypal.com`. */
  def name(domain: String): String = registered(domain).takeWhile(_ != '.')

  /** How two names look: equal for `paypal`, `paypa1`, `раураl` with Cyrillic letters (also as `xn--…`) and `pay-pal`. */
  def skeleton(name: String): String =
    val text = lower(name)
    val open = if text.startsWith("xn--") then punycode(text.substring(4)).getOrElse(text) else text
    val out  = new StringBuilder(open.length)
    open.foreach { c =>
      val at = Looks.indexOf(c.toInt)
      val l  = if at >= 0 then LooksLike.charAt(at) else c
      if l == 'n' && out.nonEmpty && out.charAt(out.length - 1) == 'r' then out.setCharAt(out.length - 1, 'm')
      else if l == 'v' && out.nonEmpty && out.charAt(out.length - 1) == 'v' then out.setCharAt(out.length - 1, 'w')
      else if l != '-' then out.append(l)
    }
    out.toString

  // Each character of the first line looks like the one below it.
  private val Looks     = "01i35" + "аеорсухіјѕһԁӏ" + "οανρτικ" + "áàâäãåąạéèêëęẹíìîïıóòôöõøọúùûüụçćñńśłżźý"
  private val LooksLike = "olles" + "aeopcyxljshdl" + "oavptlk" + "aaaaaaaaeeeeeelllllooooooouuuuuccnnslzzy"

  /** One letter too many, missing, other, or two in the wrong order. */
  def oneSlip(a: String, b: String): Boolean =
    if a == b || math.abs(a.length - b.length) > 1 then false
    else
      var i = 0
      while i < a.length && i < b.length && a.charAt(i) == b.charAt(i) do i += 1
      val (x, y) = (a.substring(i), b.substring(i))
      if x.length > y.length then x.substring(1) == y
      else if y.length > x.length then y.substring(1) == x
      else
        x.substring(1) == y.substring(1) ||
          (x.length >= 2 && x.charAt(0) == y.charAt(1) && x.charAt(1) == y.charAt(0) && x.substring(2) == y.substring(2))

  /** RFC 3492, the part after `xn--`; None for what is none. */
  private[mime] def punycode(input: String): Option[String] =
    val dash   = input.lastIndexOf('-')
    var points = input.substring(0, math.max(dash, 0)).map(_.toInt).toVector
    var n      = 128
    var i      = 0L
    var bias   = 72
    var at     = dash + 1
    var ok     = input.length <= 63
    while ok && at < input.length do
      val before = i
      var weight = 1L
      var k      = 36
      var more   = true
      while ok && more do
        val d = if at < input.length then digit(input.charAt(at)) else -1
        at += 1
        if d < 0 then ok = false
        else
          i += d * weight
          val t = math.min(math.max(k - bias, 1), 26)
          if d < t then more = false
          else
            weight *= 36 - t
            k += 36
          if i > Int.MaxValue || weight > Int.MaxValue then ok = false
      if ok then
        val count = points.size + 1
        var delta = if before == 0 then (i - before) / 700 else (i - before) / 2
        delta += delta / count
        var steps = 0
        while delta > 455 do
          delta /= 35
          steps += 36
        bias = (steps + 36 * delta / (delta + 38)).toInt
        n += (i / count).toInt
        i = i % count
        if n < 128 || n > 0x10ffff then ok = false
        else
          points = points.patch(i.toInt, Seq(n), 0)
          i += 1
    if !ok then None
    else
      val out = new StringBuilder
      points.foreach(p => Character.toChars(p).foreach(out.append(_)))
      Some(out.toString)

  private def digit(c: Char): Int =
    if c >= 'a' && c <= 'z' then c - 'a' else if c >= '0' && c <= '9' then c - '0' + 26 else -1

  private def trimmed(domain: String): String =
    val d = lower(domain.trim)
    if d.endsWith(".") then d.dropRight(1) else d

  private def splitOn(s: String, c: Char): Vector[String] =
    val out  = Vector.newBuilder[String]
    var from = 0
    var at   = s.indexOf(c.toInt)
    while at >= 0 do
      out += s.substring(from, at)
      from = at + 1
      at = s.indexOf(c.toInt, from)
    out += s.substring(from)
    out.result()
