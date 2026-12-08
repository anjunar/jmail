package com.anjunar.jmail.imap

import com.anjunar.jmail.mime.{HeaderText, MimeCharsets, Parameters}
import com.anjunar.jmail.spi.CharsetLabels.lower
import com.anjunar.jmail.spi.{PartPath, RemotePart}

import ImapValue.*

/** BODYSTRUCTURE (RFC 3501 7.4.2) as a tree of [[RemotePart]]s, numbered as IMAP numbers parts (6.4.5): a single-part
  * message has only part 1; a multipart's children are 1, 2, …, the multipart itself is `TEXT`; inside an embedded
  * message (`message/rfc822` at `p`) the body is `p.1`, or `p.TEXT` with children `p.1`, `p.2` when it is a multipart.
  * Lenient: missing extension data is missing, an unreadable node is left out.
  */
object BodyStructure:
  def parse(value: ImapValue, cs: MimeCharsets): Option[RemotePart] = value match
    case ListV(items) if items.headOption.exists(_.isInstanceOf[ListV]) => multipart(items, "", top = true, cs)
    case ListV(items)                                                     => single(items, "1", cs)
    case _                                                                => None

  private def text(v: ImapValue, cs: MimeCharsets): Option[String] = v match
    case Str(bytes, _) => Some(HeaderText.decode(HeaderText.chars(bytes, "windows-1252", cs), cs))
    case Atom(a)       => Some(a)
    case Number(n)     => Some(n.toString)
    case _             => None

  private def number(v: ImapValue): Long = v match
    case Number(n) => n
    case _         => 0L

  private def params(v: Option[ImapValue], cs: MimeCharsets): Map[String, String] = v match
    case Some(ListV(kv)) =>
      val pairs = kv.grouped(2).collect { case Vector(k, x) => (text(k, cs).getOrElse(""), text(x, cs).getOrElse("")) }.toVector
      Parameters.fromPairs(pairs, cs)
    case _ => Map.empty

  private def disposition(v: Option[ImapValue], cs: MimeCharsets): (Option[String], Map[String, String]) = v match
    case Some(ListV(Vector(kind, ps, _*))) => (text(kind, cs).map(lower), params(Some(ps), cs))
    case _                                 => (None, Map.empty)

  private def child(prefix: String, n: Int): String = if prefix.isEmpty then n.toString else s"$prefix.$n"

  /** `prefix` is the path of the part whose body this multipart is: "" at the top, `p` inside a message at `p`. */
  private def multipart(items: Vector[ImapValue], prefix: String, top: Boolean, cs: MimeCharsets): Option[RemotePart] =
    val bodies   = items.takeWhile(_.isInstanceOf[ListV])
    val rest     = items.drop(bodies.size)
    val subtype  = rest.headOption.flatMap(text(_, cs)).map(lower).getOrElse("mixed")
    val children = bodies.zipWithIndex.flatMap { (b, i) =>
      val path = child(prefix, i + 1)
      b match
        case ListV(inner) if inner.headOption.exists(_.isInstanceOf[ListV]) => multipart(inner, path, top = false, cs).map(_.copy(path = PartPath(path)))
        case ListV(inner)                                                     => single(inner, path, cs)
        case _                                                                => None
    }
    val (dsp, dspParams) = disposition(rest.lift(2), cs)
    Some(RemotePart(
      path = PartPath(if prefix.isEmpty then "TEXT" else s"$prefix.TEXT"),
      mimeType = s"multipart/$subtype",
      params = params(rest.lift(1), cs),
      id = None,
      description = None,
      encoding = None,
      size = 0L,
      disposition = dsp,
      filename = dspParams.get("filename"),
      children = children))

  private def single(items: Vector[ImapValue], path: String, cs: MimeCharsets): Option[RemotePart] =
    if items.size < 7 then None
    else
      val primary = text(items(0), cs).map(lower).getOrElse("application")
      val sub     = text(items(1), cs).map(lower).getOrElse("octet-stream")
      val ps      = params(Some(items(2)), cs)
      // what follows the basic fields: lines for text, envelope, body and lines for an embedded message
      val (children, extensionAt) =
        if primary == "text" then (Vector.empty, 8)
        else if primary == "message" && (sub == "rfc822" || sub == "global") && items.size >= 10 then
          val nested = items(8) match
            case ListV(inner) if inner.headOption.exists(_.isInstanceOf[ListV]) => multipart(inner, path, top = false, cs)
            case ListV(inner)                                                     => single(inner, s"$path.1", cs)
            case _                                                                => None
          (nested.toVector, 10)
        else (Vector.empty, 7)
      // extension data: md5, disposition, language, location
      val (dsp, dspParams) = disposition(items.lift(extensionAt + 1), cs)
      Some(RemotePart(
        path = PartPath(path),
        mimeType = s"$primary/$sub",
        params = ps,
        id = text(items(3), cs),
        description = text(items(4), cs),
        encoding = text(items(5), cs).map(lower),
        size = number(items(6)),
        disposition = dsp,
        filename = dspParams.get("filename").orElse(ps.get("name")).map(_.trim).filter(_.nonEmpty),
        children = children))
