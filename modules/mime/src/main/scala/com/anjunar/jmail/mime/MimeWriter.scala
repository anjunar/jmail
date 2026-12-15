package com.anjunar.jmail.mime

import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}

import com.anjunar.jmail.domain.Address

/** A file that goes with a message. `inline`: the Content-ID of an image the HTML shows (`cid:`), which puts it into
  * `multipart/related` instead of the attachments.
  */
final case class OutgoingAttachment(name: String, mimeType: String, bytes: Array[Byte], inline: Option[String] = None)

/** A message to be written (8.7, 10.6). `date` in milliseconds since the epoch, `offset` the sender's zone in minutes
  * east of UTC. `bcc` is not here: blind recipients live in the envelope only (8.5). Message-IDs without brackets.
  */
final case class OutgoingMessage(
    from: Seq[Address],
    to: Seq[Address],
    cc: Seq[Address],
    subject: String,
    date: Long,
    offset: Int,
    messageId: String,
    text: String,
    html: Option[String] = None,
    attachments: Seq[OutgoingAttachment] = Nil,
    replyTo: Seq[Address] = Nil,
    inReplyTo: Option[String] = None,
    references: Seq[String] = Nil,
    /** Further fields, already in their wire form or plain text (encoded where they need it). */
    extra: Seq[(String, String)] = Nil)

/** Writes a message as RFC 5322 bytes in 7 bits: header fields folded at 78 and encoded (RFC 2047, file names after
  * RFC 2231), text in quoted-printable, files in Base64. Structure: `alternative` for text and HTML, `related` for the
  * images the HTML shows, `mixed` for the attachments; the simplest that fits (8.7).
  */
object MimeWriter:
  private val Crlf  = "\r\n"
  private val Width = 76

  def write(m: OutgoingMessage): Array[Byte] =
    val out = new StringBuilder(m.text.length * 2 + 1024)
    field(out, "Date", MimeWriter.date(m.date, m.offset))
    field(out, "From", addresses(m.from))
    if m.replyTo.nonEmpty then field(out, "Reply-To", addresses(m.replyTo))
    if m.to.nonEmpty then field(out, "To", addresses(m.to))
    if m.cc.nonEmpty then field(out, "Cc", addresses(m.cc))
    field(out, "Subject", unstructured(m.subject))
    field(out, "Message-ID", s"<${m.messageId}>")
    m.inReplyTo.foreach(id => field(out, "In-Reply-To", s"<$id>"))
    if m.references.nonEmpty then field(out, "References", m.references.map(r => s"<$r>").mkString(" "))
    m.extra.foreach((n, v) => field(out, n, if ascii(v) then v else unstructured(v)))
    field(out, "MIME-Version", "1.0")
    val boundaries = Iterator.from(1).map(n => s"=_jm${hash(m.messageId)}_$n")
    body(out, m, boundaries)
    out.toString.getBytes(US_ASCII)

  // ---- structure

  private def body(out: StringBuilder, m: OutgoingMessage, boundaries: Iterator[String]): Unit =
    val (inline, files) = m.attachments.partition(a => a.inline.isDefined && m.html.isDefined)
    def text(o: StringBuilder): Unit = textPart(o, "plain", m.text)
    def alternative(o: StringBuilder): Unit = m.html match
      case None => text(o)
      case Some(h) => multipart(o, "alternative", boundaries.next(), Seq(text, o2 => textPart(o2, "html", h)))
    def related(o: StringBuilder): Unit =
      if inline.isEmpty then alternative(o)
      else multipart(o, "related", boundaries.next(), (alternative: StringBuilder => Unit) +: inline.map(a => (o2: StringBuilder) => file(o2, a)))
    if files.isEmpty then related(out)
    else multipart(out, "mixed", boundaries.next(), (related: StringBuilder => Unit) +: files.map(a => (o2: StringBuilder) => file(o2, a)))

  private def multipart(out: StringBuilder, kind: String, boundary: String, parts: Seq[StringBuilder => Unit]): Unit =
    field(out, "Content-Type", s"multipart/$kind; boundary=\"$boundary\"")
    out.append(Crlf)
    parts.foreach { p =>
      out.append("--").append(boundary).append(Crlf)
      p(out)
      out.append(Crlf)
    }
    out.append("--").append(boundary).append("--").append(Crlf)

  private def textPart(out: StringBuilder, sub: String, text: String): Unit =
    val lines = normalize(text)
    if lines.forall(l => ascii(l) && l.length <= 998 && !l.endsWith(" ") && !l.startsWith("From ") && l != ".") then
      field(out, "Content-Type", s"text/$sub; charset=us-ascii")
      field(out, "Content-Transfer-Encoding", "7bit")
      out.append(Crlf)
      lines.foreach(l => out.append(l).append(Crlf))
    else
      field(out, "Content-Type", s"text/$sub; charset=utf-8")
      field(out, "Content-Transfer-Encoding", "quoted-printable")
      out.append(Crlf)
      lines.foreach(l => quotedPrintable(out, l.getBytes(UTF_8)))

  private def file(out: StringBuilder, a: OutgoingAttachment): Unit =
    val tpe = if a.mimeType.contains('/') && ascii(a.mimeType) then a.mimeType else "application/octet-stream"
    field(out, "Content-Type", s"$tpe; ${param("name", a.name)}")
    a.inline.foreach(id => field(out, "Content-ID", s"<$id>"))
    field(out, "Content-Disposition", s"${if a.inline.isDefined then "inline" else "attachment"}; ${param("filename", a.name)}")
    field(out, "Content-Transfer-Encoding", "base64")
    out.append(Crlf)
    val b64 = java.util.Base64.getEncoder.encodeToString(a.bytes)
    b64.grouped(Width).foreach(l => out.append(l).append(Crlf))

  // ---- header fields

  /** One field, folded at white space so that no line passes 78 characters where the value allows it. */
  private def field(out: StringBuilder, name: String, value: String): Unit =
    var line = name.length + 2
    out.append(name).append(": ")
    var first = true
    words(value).foreach { w =>
      if !first then
        if line + 1 + w.length > 78 then
          out.append(Crlf).append(' ')
          line = 1
        else
          out.append(' ')
          line += 1
      out.append(w)
      line += w.length
      first = false
    }
    out.append(Crlf)

  private def words(s: String): Seq[String] =
    val b = Vector.newBuilder[String]
    var from = 0
    var k = 0
    while k <= s.length do
      if k == s.length || s.charAt(k) == ' ' then
        if k > from then b += s.substring(from, k)
        from = k + 1
      k += 1
    b.result()

  /** Text of an unstructured field (Subject): as it is in ASCII, else encoded words of at most 75 characters, each
    * holding whole characters.
    */
  def unstructured(s: String): String =
    val clean = s.map(c => if c == '\r' || c == '\n' || c == '\t' then ' ' else c)
    if ascii(clean) && !clean.contains("=?") then clean else encodedWords(clean)

  private def encodedWords(s: String): String =
    val words = Vector.newBuilder[String]
    val chunk = new StringBuilder
    var bytes = 0
    var k = 0
    while k < s.length do
      val cp  = s.codePointAt(k)
      val ch  = new String(Character.toChars(cp))
      val len = ch.getBytes(UTF_8).length
      // 36 bytes are 48 Base64 characters, a word of 60: it fits a line beside "Subject: " or a name.
      if bytes + len > 36 then
        words += encodedWord(chunk.toString)
        chunk.clear()
        bytes = 0
      chunk.append(ch)
      bytes += len
      k += Character.charCount(cp)
    if chunk.nonEmpty then words += encodedWord(chunk.toString)
    words.result().mkString(" ")

  private def encodedWord(s: String): String =
    "=?utf-8?B?" + java.util.Base64.getEncoder.encodeToString(s.getBytes(UTF_8)) + "?="

  /** Addresses as a list: a name as atoms, quoted, or encoded. A name-less address is the bare mailbox. */
  def addresses(xs: Seq[Address]): String = xs.map(address).mkString(", ")

  def address(a: Address): String =
    val box = s"${a.local}@${a.domain}"
    a.name.map(_.trim).filter(_.nonEmpty) match
      case None => box
      case Some(n) if !ascii(n) || n.contains("=?") => s"${encodedWords(n)} <$box>"
      case Some(n) if n.forall(c => c.isLetterOrDigit || " !#$%&'*+-/=?^_`{|}~".indexOf(c) >= 0) => s"$n <$box>"
      case Some(n) => "\"" + n.flatMap(c => if c == '"' || c == '\\' then s"\\$c" else c.toString) + "\" <" + box + ">"

  /** A parameter: quoted in ASCII, else RFC 2231 in UTF-8 (`filename*=utf-8''…`). */
  private def param(name: String, value: String): String =
    if ascii(value) && value.forall(c => c >= ' ' && c != '"' && c != '\\') then s"$name=\"$value\""
    else
      val b = new StringBuilder
      value.getBytes(UTF_8).foreach { x =>
        val c = (x & 0xff).toChar
        if c.isLetterOrDigit && c < 128 || "!#$&+-.^_`|~".indexOf(c) >= 0 then b.append(c)
        else b.append('%').append(hex((x >> 4) & 0xf)).append(hex(x & 0xf))
      }
      s"$name*=utf-8''$b"

  // ---- body encodings

  private def normalize(text: String): Seq[String] =
    val lines = Vector.newBuilder[String]
    val b = new StringBuilder
    var k = 0
    while k < text.length do
      val c = text.charAt(k)
      if c == '\r' || c == '\n' then
        lines += b.toString
        b.clear()
        if c == '\r' && k + 1 < text.length && text.charAt(k + 1) == '\n' then k += 1
      else b.append(c)
      k += 1
    lines += b.toString
    lines.result()

  /** One line of text as quoted-printable (RFC 2045 6.7): soft breaks before 76, white space at the end encoded, a
    * leading dot and "From " encoded for servers that read them.
    */
  private def quotedPrintable(out: StringBuilder, line: Array[Byte]): Unit =
    var col = 0
    var k = 0
    while k < line.length do
      val b = line(k) & 0xff
      val last = k == line.length - 1
      val plain = b >= 33 && b <= 126 && b != '=' && !(col == 0 && (b == '.' || (b == 'F' && startsFrom(line, k)))) ||
        (b == ' ' || b == '\t') && !last
      val token = if plain then b.toChar.toString else s"=${hex(b >> 4)}${hex(b & 0xf)}"
      if col + token.length > Width - 1 then
        out.append('=').append(Crlf)
        col = 0
        val again = if b == '.' || b == 'F' && startsFrom(line, k) then s"=${hex(b >> 4)}${hex(b & 0xf)}" else token
        out.append(again)
        col += again.length
      else
        out.append(token)
        col += token.length
      k += 1
    out.append(Crlf)

  private def startsFrom(line: Array[Byte], k: Int): Boolean =
    k + 5 <= line.length && new String(line, k, 5, US_ASCII) == "From "

  // ---- values

  /** RFC 5322 3.3: `Tue, 08 Dec 2026 10:00:00 +0100`. */
  def date(millis: Long, offset: Int): String =
    val local   = millis + offset.toLong * 60000L
    val days    = Math.floorDiv(local, 86400000L)
    val inDay   = Math.floorMod(local, 86400000L) / 1000
    val (y, mo, d) = civil(days)
    val weekday = Vector("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed")(Math.floorMod(days, 7L).toInt)
    val month   = Vector("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")(mo - 1)
    val sign    = if offset < 0 then '-' else '+'
    val off     = Math.abs(offset)
    f"$weekday, $d%02d $month $y%04d ${inDay / 3600}%02d:${inDay / 60 % 60}%02d:${inDay % 60}%02d $sign${off / 60}%02d${off % 60}%02d"

  /** Days since 1970-01-01 to year, month, day (H. Hinnant's algorithm). */
  private def civil(days: Long): (Int, Int, Int) =
    val z   = days + 719468
    val era = Math.floorDiv(z, 146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp  = (5 * doy + 2) / 153
    val d   = (doy - (153 * mp + 2) / 5 + 1).toInt
    val m   = (if mp < 10 then mp + 3 else mp - 9).toInt
    ((yoe + era * 400 + (if m <= 2 then 1 else 0)).toInt, m, d)

  /** A Message-ID from random bytes and the sender's domain: `<32 hex>@domain` without brackets. */
  def messageId(random: Array[Byte], domain: String): String =
    random.map(b => s"${hex((b >> 4) & 0xf)}${hex(b & 0xf)}").mkString + "@" + (if domain.nonEmpty then domain else "jmail.invalid")

  private def ascii(s: String): Boolean = s.forall(c => c >= ' ' && c < 127 || c == '\t')

  private def hex(n: Int): Char = "0123456789ABCDEF".charAt(n & 0xf)

  private def hash(s: String): String =
    var h = 0x811c9dc5
    s.foreach(c => h = (h ^ c) * 0x01000193)
    Integer.toHexString(h)
