package com.anjunar.jmail.spike.cross

import com.anjunar.jmail.domain.Address
import com.anjunar.jmail.mime.{MimeCharsets, MimeMessage, MimePart, MimeParser}
import com.anjunar.jmail.spike.imap

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** D0.4, the conformance program of the core (ARCHITECTURE.md 5.4). One protocol, which must be identical line for line
  * on HotSpot, in the Native Image and on Scala Native: the scripted IMAP session and codec corpus of D0.2, and every
  * message of the MIME corpus of D0.5 as the reader sees it. Character sets come from the platform's port (on Scala
  * Native: only what its runtime library has), so the protocol also shows what that port must add there.
  *
  * Arguments: the corpus directory, the protocol file, optionally the rounds of the MIME timing (default 2000).
  */
object Main:
  val labels: Seq[String] = Seq(
    "iso-8859-2", "iso-8859-5", "iso-8859-15", "windows-1250", "windows-1251", "koi8-r", "shift_jis", "euc-jp",
    "iso-2022-jp", "gb2312", "gb18030", "big5", "euc-kr", "ks_c_5601-1987", "utf-16le", "utf-16be")

  def main(args: Array[String]): Unit =
    val dir    = Path.of(args(0))
    val file   = Path.of(args(1))
    val rounds = args.lift(2).map(_.toInt).getOrElse(2000)
    val cs     = MimeCharsets(Platform.charsets)
    val out    = new StringBuilder

    out ++= "## imap (D0.2)\n"
    imap.Conformance.run().foreach(l => out ++= l + "\n")

    out ++= "## mime (D0.5)\n"
    val files    = Files.list(dir).iterator().asScala.filter(_.toString.endsWith(".eml")).toVector.sortBy(_.getFileName.toString)
    val messages = files.map(f => f.getFileName.toString.stripSuffix(".eml") -> Files.readAllBytes(f))
    messages.foreach { (name, bytes) =>
      try
        val m = MimeParser.parse(bytes, cs)
        out ++= render(name, m)
        out ++= s"defects: ${if m.defects.isEmpty then "none" else m.defects.mkString(", ")}\n"
      catch case e: Exception => out ++= s"== $name\n<${e.getClass.getSimpleName}: ${e.getMessage}>\n"
    }
    Files.createDirectories(file.toAbsolutePath.getParent)
    Files.writeString(file, out.toString, StandardCharsets.UTF_8)

    val missing = labels.filter(l => Platform.charsets.decode(Array[Byte](65), 0, 1, l).isEmpty)
    println(s"runtime: ${imap.Runtime.name}")
    println(s"charsets of the platform port: of ${labels.size} checked labels missing: ${if missing.isEmpty then "none" else missing.mkString(", ")}")
    println(s"protocol: ${out.length} characters written to $file")

    val total = messages.map(_._2.length.toLong).sum
    def round(): Int = messages.map((_, b) => MimeParser.parse(b, cs).root.walk.map(content(_).length).sum).sum
    (1 to math.max(1, rounds / 10)).foreach(_ => round())
    val t0   = System.nanoTime()
    var sink = 0
    (1 to rounds).foreach(_ => sink += round())
    val s = (System.nanoTime() - t0) / 1e9
    println(f"mime: read and decoded ${messages.size * rounds} messages in $s%.2f s: ${messages.size * rounds / s}%.0f messages/s, " +
      f"${total * rounds / s / 1e6}%.1f MB/s (sink $sink)")

  private def address(a: Address) =
    val spec = if a.domain.isEmpty then a.local else s"${a.local}@${a.domain}"
    a.name.fold(spec)(n => s"$n <$spec>")

  /** The same view as the comparison of D0.5 prints (spikes/d05-mime View), so both protocols can be read side by side. */
  private def render(name: String, m: MimeMessage): String =
    val b = new StringBuilder
    b ++= s"== $name\nsubject: ${m.subject.getOrElse("")}\nfrom: ${m.from.map(address).mkString(" | ")}\n"
    b ++= s"to: ${m.to.map(address).mkString(" | ")}\ncc: ${m.cc.map(address).mkString(" | ")}\n"
    m.root.walk.foreach { p =>
      b ++= s"part [${p.path}] ${p.contentType.mimeType}"
      p.disposition.foreach(d => b ++= s" disposition=${d.kind}")
      p.filename.foreach(f => b ++= s" filename=$f")
      b ++= "\n"
      val c = content(p)
      if c.nonEmpty then lines(c).foreach(l => b ++= s"  | $l\n")
    }
    b.toString

  private def content(p: MimePart): String =
    if p.isMultipart || p.message.isDefined then ""
    else if p.contentType.isText then trimEnd(p.text.replace("\r\n", "\n").replace('\r', '\n'))
    else
      val bytes = p.decodedBody.bytes
      f"${bytes.length} bytes, crc ${crc32(bytes)}%08x"

  /** CRC-32 by hand: java.util.zip needs zlib on Scala Native, which the Windows toolchain here does not have. */
  private val crcTable: Array[Int] = Array.tabulate(256) { n =>
    var c = n
    (0 until 8).foreach(_ => c = if (c & 1) != 0 then 0xedb88320 ^ (c >>> 1) else c >>> 1)
    c
  }

  private def crc32(bytes: Array[Byte]): Long =
    var c = 0xffffffff
    var i = 0
    while i < bytes.length do
      c = crcTable((c ^ bytes(i)) & 0xff) ^ (c >>> 8)
      i += 1
    (c ^ 0xffffffff).toLong & 0xffffffffL

  private def trimEnd(s: String): String =
    var e = s.length
    while e > 0 && Character.isWhitespace(s.charAt(e - 1)) do e -= 1
    s.substring(0, e)

  private def lines(s: String): Vector[String] =
    val out  = Vector.newBuilder[String]
    var from = 0
    while from <= s.length do
      val lf = s.indexOf('\n', from)
      val e  = if lf < 0 then s.length else lf
      out += s.substring(from, e)
      from = e + 1
    out.result()
