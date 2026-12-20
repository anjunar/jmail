package com.anjunar.jmail.mime

import com.anjunar.jmail.spi.CharsetLabels.lower

/** One verdict of `Authentication-Results` (RFC 8601): `spf=fail smtp.mailfrom=…`. Names and values in lower case. */
final case class AuthVerdict(method: String, result: String, properties: Map[String, String]):
  def passed: Boolean = result == "pass"

  /** The domain of a property's value: what stands after the last `@`, without a closing dot. */
  def domain(property: String): Option[String] =
    properties.get(property).map { v =>
      val d = v.substring(v.lastIndexOf('@') + 1)
      if d.endsWith(".") then d.dropRight(1) else d
    }.filter(_.nonEmpty)

/** What the user's own mail server found out about a sender (ARCHITECTURE.md 17.4). */
final case class AuthResults(server: String, verdicts: Vector[AuthVerdict]):
  def of(method: String): Vector[AuthVerdict] = verdicts.filter(_.method == method)

object AuthResults:
  private val FieldName = "authentication-results"

  /** The results of the receiving server: a server puts its fields on top of those it received, so the first
    * `Authentication-Results` counts, with those of the same server that follow before the next `Received`. All others
    * came with the message, and whoever sent it may have written them.
    */
  def of(headers: Headers): Option[AuthResults] =
    val fields = headers.fields
    val first  = fields.indexWhere(f => lower(f.name) == FieldName)
    if first < 0 then None
    else
      val block = fields.drop(first).takeWhile(f => lower(f.name) != "received").filter(f => lower(f.name) == FieldName)
      val read  = block.map(f => parse(HeaderText.chars(f.raw, "windows-1252", MimeCharsets.builtin)))
      Some(AuthResults(read.head.server, read.filter(_.server == read.head.server).flatMap(_.verdicts)))

  /** One field's value. Microsoft leaves out the server's name and starts with the first verdict. */
  def parse(value: String): AuthResults =
    val segments = split(Parameters.stripComments(value))
    val named    = segments.headOption.exists(s => words(s).headOption.forall(!_.contains('=')))
    val server   = if named then words(segments.head).headOption.getOrElse("") else ""
    AuthResults(lower(server), (if named then segments.drop(1) else segments).flatMap(verdict))

  private def verdict(segment: String): Option[AuthVerdict] =
    val pairs = words(segment).flatMap { w =>
      val eq = w.indexOf('=')
      if eq <= 0 then None else Some(lower(w.substring(0, eq)) -> lower(unquoted(w.substring(eq + 1))))
    }
    pairs.headOption.map { (name, result) =>
      val slash = name.indexOf('/') // a version: "dkim/1=pass"
      AuthVerdict(if slash < 0 then name else name.substring(0, slash), result, pairs.drop(1).toMap)
    }

  private def unquoted(s: String): String =
    if s.length >= 2 && s.startsWith("\"") && s.endsWith("\"") then s.substring(1, s.length - 1) else s

  private def split(s: String): Vector[String] =
    val out  = Vector.newBuilder[String]
    var rest = s
    while rest.nonEmpty do
      val end = Parameters.firstSemicolon(rest)
      out += rest.substring(0, end)
      rest = rest.substring(math.min(end + 1, rest.length))
    out.result().map(_.trim).filter(_.nonEmpty)

  /** The words of a segment; no space stays around "=" (RFC 8601 allows it) and none splits a quoted value. */
  private def words(s: String): Vector[String] =
    val out    = Vector.newBuilder[String]
    val word   = new StringBuilder
    var quoted = false
    var gap    = false
    def flush(): Unit =
      if word.nonEmpty then out += word.toString
      word.clear()
    s.foreach { c =>
      if !quoted && c <= ' ' then gap = true
      else
        if gap && c != '=' && !(word.nonEmpty && word.charAt(word.length - 1) == '=') then flush()
        gap = false
        if c == '"' then quoted = !quoted
        word.append(c)
    }
    flush()
    out.result()
