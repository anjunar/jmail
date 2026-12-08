package com.anjunar.jmail.imap

import com.anjunar.jmail.domain.{MailError, MailException}

/** Fixed upper bounds of the codec (ARCHITECTURE.md 8.3, B-M10). Exceeding one is the error LimitExceeded, never a
  * memory problem.
  */
final case class ImapLimits(
    maxLine: Int = 1 << 20,          // one line segment between literals
    maxLiteral: Int = 64 << 20,      // one literal
    maxResponse: Long = 128L << 20,  // a whole response, lines and literals
    maxLiterals: Int = 100000,       // literals in one response
    maxDepth: Int = 64)              // nesting of parenthesised lists

object ImapLimits:
  val default: ImapLimits = ImapLimits()

/** Cuts the byte stream of a server into complete responses: a line, and if it ends in `{n}` (or `~{n}`, `{n+}`), the
  * literal of n bytes and the next line, until a line ends without a literal. Pure: bytes in, frames out, no I/O.
  * Each frame keeps its CRLFs, so that the parser sees exactly what the server sent.
  */
final class ResponseFramer(limits: ImapLimits = ImapLimits.default):
  private var buffer        = new Array[Byte](8192)
  private var size          = 0      // bytes held in buffer
  private var lineStart     = 0      // start of the current line segment
  private var scan          = 0      // where the search for CRLF continues
  private var literalLeft   = 0L     // bytes of a literal still to come; while > 0 nothing is scanned
  private var literals      = 0

  /** Feeds bytes; returns every response that is complete now, in order. */
  def feed(bytes: Array[Byte], offset: Int, length: Int): Vector[Array[Byte]] =
    val out = Vector.newBuilder[Array[Byte]]
    var i   = offset
    val end = offset + length
    while i < end do
      val chunk = end - i
      ensure(chunk)
      System.arraycopy(bytes, i, buffer, size, chunk)
      size += chunk
      i = end
      drain(out)
    out.result()

  def feed(bytes: Array[Byte]): Vector[Array[Byte]] = feed(bytes, 0, bytes.length)

  /** True if bytes of an unfinished response are held. */
  def pending: Boolean = size > 0

  private def ensure(extra: Int): Unit =
    val needed = size.toLong + extra
    if needed > limits.maxResponse then MailException.raise(MailError.LimitExceeded("imap.response", needed))
    if needed > buffer.length then
      var capacity = buffer.length.toLong
      while capacity < needed do capacity *= 2
      val grown = new Array[Byte](math.min(capacity, Int.MaxValue - 16L).toInt)
      System.arraycopy(buffer, 0, grown, 0, size)
      buffer = grown

  private def drain(out: scala.collection.mutable.Builder[Array[Byte], Vector[Array[Byte]]]): Unit =
    var progress = true
    while progress do
      progress = false
      if literalLeft > 0 then
        val available = size - scan
        if available >= literalLeft then
          scan += literalLeft.toInt
          literalLeft = 0
          lineStart = scan
          progress = true
        else
          literalLeft -= available
          scan = size
      else
        val lf = indexOfLf(scan)
        if lf < 0 then
          scan = size
          if size - lineStart > limits.maxLine then
            MailException.raise(MailError.LimitExceeded("imap.line", (size - lineStart).toLong))
        else
          if lf + 1 - lineStart > limits.maxLine then
            MailException.raise(MailError.LimitExceeded("imap.line", (lf + 1 - lineStart).toLong))
          val literal = literalAtEnd(lineStart, lf)
          scan = lf + 1
          if literal >= 0 then
            literals += 1
            if literals > limits.maxLiterals then MailException.raise(MailError.LimitExceeded("imap.literals", literals.toLong))
            if literal > limits.maxLiteral then MailException.raise(MailError.LimitExceeded("imap.literal", literal))
            literalLeft = literal
            if literal == 0 then lineStart = scan
            progress = true
          else
            val frame = java.util.Arrays.copyOfRange(buffer, 0, scan)
            out += frame
            System.arraycopy(buffer, scan, buffer, 0, size - scan)
            size -= scan
            scan = 0
            lineStart = 0
            literals = 0
            progress = true

  private def indexOfLf(from: Int): Int =
    var i = from
    while i < size do
      if buffer(i) == '\n' then return i
      i += 1
    -1

  /** The announced length if the line [start, lf] ends in `{digits}` or `{digits+}` before its CRLF, else -1. */
  private def literalAtEnd(start: Int, lf: Int): Long =
    var j = lf - 1
    if j >= start && buffer(j) == '\r' then j -= 1
    if j < start || buffer(j) != '}' then return -1
    j -= 1
    if j >= start && buffer(j) == '+' then j -= 1
    val digitsEnd = j
    while j >= start && buffer(j) >= '0' && buffer(j) <= '9' do j -= 1
    if j == digitsEnd || j < start || buffer(j) != '{' then return -1
    if digitsEnd - j > 18 then MailException.raise(MailError.LimitExceeded("imap.literal", Long.MaxValue))
    var n = 0L
    var k = j + 1
    while k <= digitsEnd do
      n = n * 10 + (buffer(k) - '0')
      k += 1
    n
