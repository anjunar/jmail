package com.anjunar.jmail.spi.testkit

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{TlsInfo, Transport}
import java.nio.charset.StandardCharsets.UTF_8

/** A server in memory that follows a script (ARCHITECTURE.md 6, jmail-spi-testkit). Lines starting with `S: ` are sent
  * by the server, lines starting with `C: ` are what the client must send next, byte for byte. Every line ends in CRLF
  * on the wire. Deterministic and single-threaded: when the client reads while the script waits for the client, the
  * script is wrong, and the transport says so instead of blocking.
  *
  * @param chunk the server's bytes are handed out in pieces of at most this size, to exercise the framing
  */
final class ScriptedTransport(script: Seq[String], chunk: Int = Int.MaxValue) extends Transport:
  private enum Step:
    case Server(bytes: Array[Byte])
    case Client(line: String)

  private var steps: List[Step] = script.toList.map { line =>
    if line.startsWith("S: ") then Step.Server((line.drop(3) + "\r\n").getBytes(UTF_8))
    else if line.startsWith("C: ") then Step.Client(line.drop(3))
    else throw IllegalArgumentException(s"script line without S: or C: $line")
  }
  private var outgoing  = Array.emptyByteArray
  private var outPos    = 0
  private val written   = java.io.ByteArrayOutputStream()
  private var closed    = false
  private var tlsInfo: Option[TlsInfo] = None

  def finished: Boolean = steps.isEmpty && outPos >= outgoing.length

  def read(buffer: Array[Byte], offset: Int, length: Int): Int =
    if outPos >= outgoing.length then
      val server = steps.takeWhile(_.isInstanceOf[Step.Server]).collect { case Step.Server(b) => b }
      if server.isEmpty then
        if steps.isEmpty then return -1
        fail(s"client reads, but the script waits for: ${steps.head}")
      steps = steps.drop(server.size)
      outgoing = server.foldLeft(Array.emptyByteArray)(_ ++ _)
      outPos = 0
    val n = math.min(math.min(length, chunk), outgoing.length - outPos)
    System.arraycopy(outgoing, outPos, buffer, offset, n)
    outPos += n
    n

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit =
    if closed then fail("write after close")
    written.write(buffer, offset, length)
    var text = String(written.toByteArray, UTF_8)
    var crlf = text.indexOf("\r\n")
    while crlf >= 0 do
      val line = text.substring(0, crlf)
      steps match
        case Step.Client(expected) :: rest if expected == line => steps = rest
        case next :: _ => fail(s"client sent [$line], script expects $next")
        case Nil       => fail(s"client sent [$line] after the end of the script")
      text = text.substring(crlf + 2)
      crlf = text.indexOf("\r\n")
    written.reset()
    written.write(text.getBytes(UTF_8))

  def flush(): Unit = ()

  def startTls(): TlsInfo =
    val info = TlsInfo("scripted", "none", Nil, "00")
    tlsInfo = Some(info)
    info

  def tls: Option[TlsInfo] = tlsInfo

  def close(): Unit = closed = true

  private def fail(detail: String): Nothing =
    MailException.raise(MailError.ProtocolViolation("script: " + detail))
