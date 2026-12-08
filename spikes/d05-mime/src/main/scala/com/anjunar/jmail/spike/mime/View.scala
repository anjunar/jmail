package com.anjunar.jmail.spike.mime

import com.anjunar.jmail.mime.{MimeMessage, MimePart}

import java.util.zip.CRC32

/** One part as both readers are compared on it: where it sits (IMAP part number), its type, disposition and file name,
  * and its content: the decoded text of a text part, the size and CRC of the decoded bytes of any other leaf, nothing
  * for a container.
  */
final case class PartView(path: String, mimeType: String, disposition: String, filename: String, content: String)

/** A message as both readers are compared on it: the decoded header fields a list shows and the tree of parts. */
final case class View(subject: String, from: Vector[String], to: Vector[String], cc: Vector[String], parts: Vector[PartView]):
  def render(name: String): String =
    val b = new StringBuilder
    b ++= s"== $name\nsubject: $subject\nfrom: ${from.mkString(" | ")}\nto: ${to.mkString(" | ")}\ncc: ${cc.mkString(" | ")}\n"
    parts.foreach { p =>
      b ++= s"part [${p.path}] ${p.mimeType}"
      if p.disposition.nonEmpty then b ++= s" disposition=${p.disposition}"
      if p.filename.nonEmpty then b ++= s" filename=${p.filename}"
      b ++= "\n"
      if p.content.nonEmpty then p.content.split("\n", -1).foreach(l => b ++= s"  | $l\n")
    }
    b.toString

object View:
  def address(name: Option[String], address: String): String = name.filter(_.nonEmpty) match
    case Some(n) => s"$n <$address>"
    case None    => address

  /** Text with line breaks as LF and without trailing whitespace at the end, as both readers differ only there. */
  def text(s: String): String = s.replace("\r\n", "\n").replace('\r', '\n').replaceAll("\\s+$", "")

  def bytes(b: Array[Byte]): String =
    val crc = CRC32(); crc.update(b)
    f"${b.length} bytes, crc ${crc.getValue}%08x"

  def failed(e: Throwable): String = s"<${e.getClass.getSimpleName}: ${e.getMessage}>"

/** The view of the own reader. */
object Ours:
  def view(m: MimeMessage): View =
    def addresses(as: Vector[com.anjunar.jmail.domain.Address]) =
      as.map(a => View.address(a.name, if a.domain.isEmpty then a.local else s"${a.local}@${a.domain}"))
    View(m.subject.getOrElse(""), addresses(m.from), addresses(m.to), addresses(m.cc), m.root.walk.map(part))

  private def part(p: MimePart): PartView =
    val content =
      if p.isMultipart || p.message.isDefined then ""
      else if p.contentType.isText then View.text(p.text)
      else View.bytes(p.decodedBody.bytes)
    PartView(p.path, p.contentType.mimeType, p.disposition.map(_.kind).getOrElse(""), p.filename.getOrElse(""), content)
