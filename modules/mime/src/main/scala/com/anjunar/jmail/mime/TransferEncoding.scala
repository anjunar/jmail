package com.anjunar.jmail.mime

/** Content-Transfer-Encoding (RFC 2045), read leniently as mail clients do: base64 skips what is not in its alphabet
  * and stops at padding; quoted-printable keeps a `=` that starts no valid escape, accepts lower-case hex and bare LF.
  * Both count what they had to forgive, so the comparison with the reference can tell repair from reading.
  */
object TransferEncoding:
  private val values: Array[Int] =
    val v = Array.fill(256)(-1)
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".zipWithIndex.foreach((c, i) => v(c) = i)
    v('-') = 62; v('_') = 63 // the URL-safe alphabet, which some senders use
    v

  final case class Decoded(bytes: Array[Byte], repaired: Int)

  /** A growing byte buffer without the locks of ByteArrayOutputStream, which are paid per byte. */
  private final class Buf(capacity: Int):
    private var a = new Array[Byte](math.max(16, capacity))
    private var n = 0
    def write(b: Int): Unit =
      if n == a.length then a = java.util.Arrays.copyOf(a, a.length * 2)
      a(n) = b.toByte
      n += 1
    def result: Array[Byte] = if n == a.length then a else java.util.Arrays.copyOf(a, n)

  def base64(src: Array[Byte], from: Int, to: Int): Decoded =
    val out      = Buf(((to - from) * 3) / 4 + 3)
    var acc      = 0
    var bits     = 0
    var i        = from
    var repaired = 0
    var done     = false
    while i < to && !done do
      val c = src(i) & 0xff
      if c == '=' then done = true
      else
        val v = values(c)
        if v >= 0 then
          acc = (acc << 6) | v
          bits += 6
          if bits >= 8 then
            bits -= 8
            out.write((acc >>> bits) & 0xff)
        else if c != '\r' && c != '\n' && c != ' ' && c != '\t' then repaired += 1
      i += 1
    if bits >= 6 then repaired += 1 // a dangling sextet: the sender cut the data
    Decoded(out.result, repaired)

  private def hex(c: Int): Int =
    if c >= '0' && c <= '9' then c - '0'
    else if c >= 'A' && c <= 'F' then c - 'A' + 10
    else if c >= 'a' && c <= 'f' then c - 'a' + 10
    else -1

  /** Quoted-printable; `header` is the Q encoding of RFC 2047, where `_` is a space. */
  def quotedPrintable(src: Array[Byte], from: Int, to: Int, header: Boolean = false): Decoded =
    val out      = Buf(to - from + 2)
    var i        = from
    var repaired = 0
    var pending  = 0 // spaces and tabs seen but not yet written: dropped at a line end (RFC 2045 rule 3)
    var pendFrom = 0
    def flush(): Unit = { var k = 0; while k < pending do { out.write(src(pendFrom + k)); k += 1 }; pending = 0 }
    while i < to do
      val c = src(i) & 0xff
      if (c == ' ' || c == '\t') && !header then
        if pending == 0 then pendFrom = i
        pending += 1
        i += 1
      else if c == '\r' || c == '\n' then
        pending = 0
        if c == '\r' && i + 1 < to && src(i + 1) == '\n' then i += 1
        out.write('\r'); out.write('\n')
        i += 1
      else
        flush()
        if c == '=' then
          if i + 1 < to && (src(i + 1) == '\r' || src(i + 1) == '\n') then // soft line break
            i += 2
            if src(i - 1) == '\r' && i < to && src(i) == '\n' then i += 1
          else if i + 2 < to && hex(src(i + 1) & 0xff) >= 0 && hex(src(i + 2) & 0xff) >= 0 then
            out.write(hex(src(i + 1) & 0xff) * 16 + hex(src(i + 2) & 0xff))
            i += 3
          else
            // "=" followed by spaces up to the line end is a soft break with trailing whitespace
            var k = i + 1
            while k < to && (src(k) == ' ' || src(k) == '\t') do k += 1
            if k < to && (src(k) == '\r' || src(k) == '\n') then
              i = k + 1
              if src(k) == '\r' && i < to && src(i) == '\n' then i += 1
              repaired += 1
            else if k == to then { i = to; repaired += 1 }
            else { out.write('='); i += 1; repaired += 1 }
        else
          out.write(if header && c == '_' then 32 else c)
          i += 1
    // whitespace at the very end is a line end too: dropped
    Decoded(out.result, repaired)
