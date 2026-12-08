package com.anjunar.jmail.imap

import com.anjunar.jmail.domain.{MailError, MailException}
import ImapValue.*
import java.nio.charset.StandardCharsets.UTF_8

/** Reads one complete response, as the framer cut it, into an [[ImapResponse]]. Pure and hand-written, without regular
  * expressions (ARCHITECTURE.md 5.3); tolerant where real servers deviate (extra spaces, lower-case keywords, brackets
  * inside atoms such as `BODY[HEADER.FIELDS (FROM)]`), strict about bounds.
  */
object ResponseParser:

  def parse(frame: Array[Byte], limits: ImapLimits = ImapLimits.default): ImapResponse =
    Cursor(frame, limits).response()

  private def violation(detail: String): Nothing = MailException.raise(MailError.ProtocolViolation(detail))

  private final class Cursor(b: Array[Byte], limits: ImapLimits):
    private var pos = 0
    private val end =
      var e = b.length
      if e > 0 && b(e - 1) == '\n' then e -= 1
      if e > 0 && b(e - 1) == '\r' then e -= 1
      e

    def response(): ImapResponse =
      if end == 0 then violation("empty response")
      b(pos) match
        case '+' =>
          pos += 1
          skipSpaces()
          ImapResponse.Continuation(rest())
        case '*' =>
          pos += 1
          expectSpace()
          untagged()
        case _ =>
          val tag = word()
          if tag.isEmpty then violation("no tag")
          expectSpace()
          val statusWord = word()
          val status = Status.parse(statusWord).getOrElse(violation(s"tagged response with status $statusWord"))
          val (code, text) = codeAndText()
          ImapResponse.Tagged(tag, status, code, text)

    private def untagged(): ImapResponse =
      val first = word()
      if first.isEmpty then violation("untagged response without a name")
      Status.parse(first) match
        case Some(status) =>
          val (code, text) = codeAndText()
          ImapResponse.UntaggedStatus(status, code, text)
        case None if isDigits(first) =>
          val number = toNumber(first)
          expectSpace()
          val name = Ascii.upper(word())
          if name.isEmpty then violation("numbered response without a name")
          ImapResponse.Data(Some(number), name, values(0))
        case None =>
          ImapResponse.Data(None, Ascii.upper(first), values(0))

    /** Values until the end of the response, separated by spaces. */
    private def values(depth: Int): Vector[ImapValue] =
      val out = Vector.newBuilder[ImapValue]
      skipSpaces()
      while pos < end do
        out += value(depth)
        skipSpaces()
      out.result()

    private def value(depth: Int): ImapValue =
      if depth > limits.maxDepth then MailException.raise(MailError.LimitExceeded("imap.depth", depth.toLong))
      b(pos) match
        case '(' =>
          pos += 1
          val items = Vector.newBuilder[ImapValue]
          skipSpaces()
          while pos < end && b(pos) != ')' do
            items += value(depth + 1)
            skipSpaces()
          if pos >= end then violation("unclosed list")
          pos += 1
          ListV(items.result())
        case '"' => quoted()
        case '{' => literal()
        case '~' if pos + 1 < end && b(pos + 1) == '{' =>
          pos += 1
          literal()
        case ')' => violation("unexpected )")
        case _ =>
          val a = atom()
          if a.isEmpty then violation(s"unexpected byte ${b(pos) & 0xff} at $pos")
          if isDigits(a) && a.length <= 19 then Number(toNumber(a))
          else if a.length == 3 && Ascii.upper(a) == "NIL" then ImapValue.NilV
          else Atom(a)

    private def quoted(): Str =
      pos += 1
      val out   = java.io.ByteArrayOutputStream()
      var close = false
      while !close do
        if pos >= end then violation("unclosed quoted string")
        val c = b(pos)
        if c == '"' then close = true
        else if c == '\\' && pos + 1 < end then
          pos += 1
          out.write(b(pos).toInt)
        else out.write(c.toInt)
        pos += 1
      Str(out.toByteArray, literal = false)

    /** `{n}` or `{n+}` CRLF and n bytes; the framer has checked that they are there. */
    private def literal(): Str =
      pos += 1
      val start = pos
      while pos < end && b(pos) >= '0' && b(pos) <= '9' do pos += 1
      if pos == start || pos - start > 18 then violation("bad literal length")
      val n = toNumber(String(b, start, pos - start, UTF_8))
      if n > limits.maxLiteral then MailException.raise(MailError.LimitExceeded("imap.literal", n))
      if pos < end && b(pos) == '+' then pos += 1
      if pos >= end || b(pos) != '}' then violation("bad literal")
      pos += 1
      if pos < b.length && b(pos) == '\r' then pos += 1
      if pos >= b.length || b(pos) != '\n' then violation("literal without CRLF")
      pos += 1
      if pos + n > b.length then violation("literal longer than the response")
      val bytes = java.util.Arrays.copyOfRange(b, pos, pos + n.toInt)
      pos += n.toInt
      Str(bytes, literal = true)

    /** An atom in the lenient sense: anything up to a space, a paren, a quote or the end; a `[` takes everything up to
      * its matching `]` with it, spaces and parens included (`BODY[HEADER.FIELDS (FROM TO)]<0>`).
      */
    private def atom(): String =
      val start   = pos
      var stop    = false
      while !stop && pos < end do
        b(pos) match
          case ' ' | '(' | ')' | '"' | '{' => stop = true
          case ']'                         => stop = true // closes a response code
          case '[' =>
            var depth = 0
            var done  = false
            while !done && pos < end do
              if b(pos) == '[' then depth += 1
              else if b(pos) == ']' then
                depth -= 1
                if depth == 0 then done = true
              pos += 1
            if !done then violation("unclosed [")
          case c if c < ' ' || c == 127    => stop = true
          case _                           => pos += 1
      String(b, start, pos - start, UTF_8)

    /** A keyword or tag: up to the next space. */
    private def word(): String =
      val start = pos
      while pos < end && b(pos) != ' ' do pos += 1
      String(b, start, pos - start, UTF_8)

    /** `[CODE values] text` or just `text`, after a status word. */
    private def codeAndText(): (Option[ResponseCode], String) =
      skipSpaces()
      if pos < end && b(pos) == '[' then
        pos += 1
        val nameStart = pos
        while pos < end && b(pos) != ' ' && b(pos) != ']' do pos += 1
        val name = Ascii.upper(String(b, nameStart, pos - nameStart, UTF_8))
        val vs   = Vector.newBuilder[ImapValue]
        skipSpaces()
        while pos < end && b(pos) != ']' do
          vs += value(1)
          skipSpaces()
        if pos >= end then violation("unclosed response code")
        pos += 1
        skipSpaces()
        (Some(ResponseCode(name, vs.result())), rest())
      else (None, rest())

    private def rest(): String =
      val s = String(b, pos, end - pos, UTF_8)
      pos = end
      s

    private def skipSpaces(): Unit = while pos < end && b(pos) == ' ' do pos += 1

    private def expectSpace(): Unit =
      if pos >= end || b(pos) != ' ' then violation(s"space expected at $pos")
      pos += 1

  private def isDigits(s: String): Boolean =
    s.nonEmpty && s.forall(c => c >= '0' && c <= '9')

  private def toNumber(s: String): Long =
    if s.length > 19 then violation(s"number too long: $s")
    var n = 0L
    var i = 0
    while i < s.length do
      val next = n * 10 + (s.charAt(i) - '0')
      if next < n then violation(s"number out of range: $s")
      n = next
      i += 1
    n
