package com.anjunar.jmail.imap

import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}

/** An argument of a command, as the client writes it. */
enum Arg:
  /** Written as is: keywords, sequence sets, already-encoded parts. Must not contain CR, LF or a non-ASCII byte. */
  case Raw(text: String)
  /** A string: written quoted if that is possible, else as a literal. */
  case Text(value: String)
  /** A string of bytes, always as a literal (passwords with odd bytes, APPEND). */
  case Bytes(value: Array[Byte])
  /** A parenthesised list. */
  case Group(items: Seq[Arg])

/** One piece of an encoded command: text to send, or a literal that may have to wait for a continuation. */
enum Piece:
  case Line(bytes: Array[Byte])
  /** The literal's body. The announcement `{n}` or `{n+}` ends the preceding Line. */
  case Literal(bytes: Array[Byte], synchronizing: Boolean)

/** Encodes commands (RFC 3501 section 6, RFC 7888 for LITERAL+). Pure. */
object CommandEncoder:

  /** @param literalPlus the server announced LITERAL+ (or LITERAL- for literals up to 4096 bytes) */
  def encode(tag: String, name: String, args: Seq[Arg], literalPlus: Boolean): Vector[Piece] =
    val pieces  = Vector.newBuilder[Piece]
    val current = java.io.ByteArrayOutputStream()
    def text(s: String): Unit = current.write(s.getBytes(US_ASCII))

    def write(arg: Arg): Unit = arg match
      case Arg.Raw(t) =>
        require(t.forall(c => c >= ' ' && c < 127), s"raw argument with a control or non-ASCII character")
        text(t)
      case Arg.Text(v) =>
        if quotable(v) then
          text("\"")
          v.foreach { c => if c == '"' || c == '\\' then text("\\" + c) else text(c.toString) }
          text("\"")
        else literal(v.getBytes(UTF_8))
      case Arg.Bytes(v) => literal(v)
      case Arg.Group(items) =>
        text("(")
        items.zipWithIndex.foreach { (a, i) =>
          if i > 0 then text(" ")
          write(a)
        }
        text(")")

    def literal(bytes: Array[Byte]): Unit =
      val plus = literalPlus
      text(s"{${bytes.length}${if plus then "+" else ""}}\r\n")
      pieces += Piece.Line(current.toByteArray)
      current.reset()
      pieces += Piece.Literal(bytes, synchronizing = !plus)

    text(tag)
    text(" ")
    text(name)
    args.foreach { a =>
      text(" ")
      write(a)
    }
    text("\r\n")
    pieces += Piece.Line(current.toByteArray)
    pieces.result()

  /** A quoted string may hold 7-bit text without CR, LF and NUL (RFC 3501 section 4.3). */
  private def quotable(s: String): Boolean =
    s.length <= 1024 && s.forall(c => c >= 1 && c < 128 && c != '\r' && c != '\n')

/** Modified UTF-7 for mailbox names (RFC 3501 section 5.1.3). Pure; its own Base64 with `,` for `/`. */
object MailboxName:
  private val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+,"

  def encode(name: String): String =
    val out = StringBuilder()
    var i   = 0
    while i < name.length do
      val c = name.charAt(i)
      if c == '&' then
        out ++= "&-"
        i += 1
      else if c >= 0x20 && c <= 0x7e then
        out += c
        i += 1
      else
        val start = i
        while i < name.length && (name.charAt(i) < 0x20 || name.charAt(i) > 0x7e) do i += 1
        val units = name.substring(start, i)
        val bytes = new Array[Byte](units.length * 2)
        var k = 0
        while k < units.length do
          bytes(2 * k) = (units.charAt(k) >> 8).toByte
          bytes(2 * k + 1) = units.charAt(k).toByte
          k += 1
        out += '&'
        out ++= base64(bytes)
        out += '-'
    out.result()

  /** Decodes; a malformed name comes back unchanged, since a name the server sent must stay addressable. */
  def decode(name: String): String =
    if name.indexOf('&') < 0 then return name
    val out = StringBuilder()
    var i   = 0
    while i < name.length do
      val c = name.charAt(i)
      if c != '&' then
        out += c
        i += 1
      else
        val close = name.indexOf('-', i + 1)
        if close < 0 then return name
        if close == i + 1 then out += '&'
        else
          unbase64(name.substring(i + 1, close)) match
            case Some(bytes) if bytes.length % 2 == 0 =>
              var k = 0
              while k < bytes.length do
                out += (((bytes(k) & 0xff) << 8) | (bytes(k + 1) & 0xff)).toChar
                k += 2
            case _ => return name
        i = close + 1
    out.result()

  private def base64(bytes: Array[Byte]): String =
    val out  = StringBuilder()
    var bits = 0
    var acc  = 0
    bytes.foreach { b =>
      acc = (acc << 8) | (b & 0xff)
      bits += 8
      while bits >= 6 do
        bits -= 6
        out += alphabet.charAt((acc >> bits) & 0x3f)
    }
    if bits > 0 then out += alphabet.charAt((acc << (6 - bits)) & 0x3f)
    out.result()

  private def unbase64(s: String): Option[Array[Byte]] =
    val out  = java.io.ByteArrayOutputStream()
    var bits = 0
    var acc  = 0
    var i    = 0
    while i < s.length do
      val v = alphabet.indexOf(s.charAt(i))
      if v < 0 then return None
      acc = ((acc << 6) | v) & 0xffffff
      bits += 6
      if bits >= 8 then
        bits -= 8
        out.write((acc >> bits) & 0xff)
      i += 1
    Some(out.toByteArray)
