package com.anjunar.jmail.spi.testkit

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

import com.anjunar.jmail.domain.{Cancel, MailError, MailException}
import com.anjunar.jmail.spi.{Endpoint, TlsInfo, Timeouts, Transport, TransportConnector, TransportSecurity}

/** An SMTP submission server in memory (6): EHLO, STARTTLS, AUTH PLAIN and LOGIN with one user, SIZE, PIPELINING,
  * SMTPUTF8, MAIL, RCPT, DATA, RSET, QUIT. What it takes lands in `received`. Recipients in `refuse` are refused (550);
  * `down` refuses connections; `failData` answers DATA with the reply given. Deterministic: a connection answers when
  * the client has written whole lines.
  */
final class MemorySmtpServer(
    val user: String = "ada",
    val password: String = "secret",
    var extensions: Set[String] = Set("AUTH PLAIN LOGIN", "SIZE 1000000", "PIPELINING", "SMTPUTF8", "8BITMIME", "STARTTLS")):

  final case class Received(from: String, recipients: Vector[String], params: String, bytes: Array[Byte]):
    def text: String = new String(bytes, UTF_8)

  val received: mutable.ArrayBuffer[Received] = mutable.ArrayBuffer()
  val commands: mutable.ArrayBuffer[String]   = mutable.ArrayBuffer()
  var refuse: Set[String]                     = Set.empty
  var down: Boolean                           = false
  var failData: Option[String]                = None
  private val lock = Object()

  def connector: TransportConnector = new TransportConnector:
    def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
      if down then MailException.raise(MailError.Unreachable("memory SMTP server is down"))
      Connection(security == TransportSecurity.ImplicitTls)

  private final class Connection(encrypted: Boolean) extends Transport:
    private val input   = java.io.ByteArrayOutputStream()
    private var output  = Array.emptyByteArray
    private var outPos  = 0
    private var tlsInfo = if encrypted then Some(TlsInfo("TLSv1.3", "memory", Nil, "00")) else None
    private var authed  = false
    private var greeted = false
    private var from    = Option.empty[(String, String)]
    private var rcpts   = Vector.empty[String]
    private var inData  = false
    private var data    = java.io.ByteArrayOutputStream()
    private var login   = Option.empty[String] // AUTH LOGIN: "user" while the user name is awaited, "pass" after it
    private var closed  = false

    send("220 memory ESMTP ready")

    def read(buffer: Array[Byte], offset: Int, length: Int): Int = lock.synchronized {
      if outPos >= output.length then
        if closed then return -1
        MailException.raise(MailError.ProtocolViolation("memory SMTP server: the client reads, but the server has nothing to say"))
      val n = math.min(length, output.length - outPos)
      System.arraycopy(output, outPos, buffer, offset, n)
      outPos += n
      n
    }

    def write(buffer: Array[Byte], offset: Int, length: Int): Unit = lock.synchronized {
      input.write(buffer, offset, length)
      process()
    }

    def flush(): Unit = ()
    def startTls(): TlsInfo =
      val info = TlsInfo("TLSv1.3", "memory", Nil, "00")
      tlsInfo = Some(info)
      info
    def tls: Option[TlsInfo] = tlsInfo
    def close(): Unit = lock.synchronized { closed = true }

    private def send(line: String): Unit =
      val bytes = (line + "\r\n").getBytes(UTF_8)
      val rest  = output.length - outPos
      val next  = new Array[Byte](rest + bytes.length)
      System.arraycopy(output, outPos, next, 0, rest)
      System.arraycopy(bytes, 0, next, rest, bytes.length)
      output = next
      outPos = 0

    private def process(): Unit =
      var bytes = input.toByteArray
      var nl = bytes.indexOf('\n'.toByte)
      while nl >= 0 do
        val line = new String(bytes, 0, if nl > 0 && bytes(nl - 1) == '\r' then nl - 1 else nl, UTF_8)
        input.reset()
        input.write(bytes, nl + 1, bytes.length - nl - 1)
        handle(line)
        bytes = input.toByteArray
        nl = bytes.indexOf('\n'.toByte)

    private def handle(line: String): Unit =
      if inData then
        if line == "." then
          inData = false
          failData match
            case Some(reply) => send(reply)
            case None =>
              val (f, params) = from.get
              received += Received(f, rcpts, params, data.toByteArray)
              send("250 2.0.0 queued")
          from = None
          rcpts = Vector.empty
        else
          val l = if line.startsWith(".") then line.substring(1) else line
          data.write(l.getBytes(UTF_8))
          data.write('\r')
          data.write('\n')
        return
      login match
        case Some("user") =>
          if decode(line) == user then
            login = Some("pass")
            send("334 " + encode("Password:"))
          else
            login = None
            send("535 5.7.8 authentication failed")
          return
        case Some(_) =>
          login = None
          if decode(line) == password then
            authed = true
            send("235 2.7.0 authenticated")
          else send("535 5.7.8 authentication failed")
          return
        case None =>
      commands += (if line.startsWith("AUTH ") then line.takeWhile(_ != ' ') + " " + line.drop(5).takeWhile(_ != ' ') else line)
      val upper = line.toUpperCase
      if upper.startsWith("EHLO ") then
        greeted = true
        val ext = extensions.toVector.sorted.filter(e => e != "STARTTLS" || tlsInfo.isEmpty)
        val all = "memory greets you" +: ext
        all.zipWithIndex.foreach((l, i) => send(s"250${if i == all.size - 1 then " " else "-"}$l"))
      else if upper == "STARTTLS" then send("220 2.0.0 go ahead")
      else if upper.startsWith("AUTH PLAIN") then
        val arg = line.drop(11).trim
        val parts = cut(new String(decodeBytes(arg), UTF_8), '\u0000')
        if tlsInfo.isEmpty then send("538 5.7.11 encryption required")
        else if parts.length == 3 && parts(1) == user && parts(2) == password then
          authed = true
          send("235 2.7.0 authenticated")
        else send("535 5.7.8 authentication failed")
      else if upper == "AUTH LOGIN" then
        login = Some("user")
        send("334 " + encode("Username:"))
      else if upper.startsWith("MAIL FROM:") then
        if extensions.exists(_.startsWith("AUTH")) && !authed then send("530 5.7.0 authentication required")
        else
          val rest = line.drop(10)
          val addr = rest.takeWhile(_ != '>').drop(1)
          val params = rest.dropWhile(_ != '>').drop(1).trim
          val size = cut(params, ' ').find(_.toUpperCase.startsWith("SIZE=")).flatMap(_.drop(5).toLongOption)
          val max  = extensions.find(_.startsWith("SIZE ")).flatMap(_.drop(5).toLongOption).filter(_ > 0) // SIZE 0: no limit (RFC 1870)
          if size.exists(s => max.exists(s > _)) then send("552 5.3.4 message too big")
          else
            from = Some(addr -> params)
            rcpts = Vector.empty
            send("250 2.1.0 ok")
      else if upper.startsWith("RCPT TO:") then
        val addr = line.drop(8).takeWhile(_ != '>').drop(1)
        if from.isEmpty then send("503 5.5.1 MAIL first")
        else if refuse.contains(addr) then send(s"550 5.1.1 <$addr> no such user")
        else
          rcpts :+= addr
          send("250 2.1.5 ok")
      else if upper == "DATA" then
        if rcpts.isEmpty then send("554 5.5.1 no valid recipients")
        else
          inData = true
          data = java.io.ByteArrayOutputStream()
          send("354 end with <CRLF>.<CRLF>")
      else if upper == "RSET" then
        from = None
        rcpts = Vector.empty
        send("250 2.0.0 ok")
      else if upper == "QUIT" then
        send("221 2.0.0 bye")
        closed = true
      else send("502 5.5.2 unknown command")

    private def cut(s: String, c: Char): Vector[String] =
      val b = Vector.newBuilder[String]
      var from = 0
      var k = 0
      while k <= s.length do
        if k == s.length || s.charAt(k) == c then
          b += s.substring(from, k)
          from = k + 1
        k += 1
      b.result()

    private def encode(s: String): String = java.util.Base64.getEncoder.encodeToString(s.getBytes(UTF_8))
    private def decodeBytes(s: String): Array[Byte] = java.util.Base64.getDecoder.decode(s)
    private def decode(s: String): String = new String(decodeBytes(s), UTF_8)
