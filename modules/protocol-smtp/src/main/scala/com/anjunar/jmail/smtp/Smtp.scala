package com.anjunar.jmail.smtp

import java.nio.charset.StandardCharsets.UTF_8

import com.anjunar.jmail.domain.{AccountId, Cancel, MailError, MailException}
import com.anjunar.jmail.sasl.{Sasl, SaslMechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.Instance

/** A reply of the server: its code and its lines without the code. */
final case class SmtpReply(code: Int, lines: Vector[String]):
  def positive: Boolean  = code >= 200 && code < 400
  def transient: Boolean = code >= 400 && code < 500
  def text: String       = s"$code ${lines.mkString(" ")}"

/** The SMTP protocol as a bean (8.5). */
@ApplicationScoped
class SmtpSubmissionFactory(connector: TransportConnector, mechanisms: Instance[SaslMechanism]) extends MailSubmissionFactory:
  def protocol: String = "smtp"

  def open(account: AccountId, server: ServerConfig, credentials: CredentialSource): MailSubmission =
    SmtpSubmission(server, credentials, connector, mechanisms.iterator.toVector)

/** Submission after RFC 6409 over one connection per message: implicit TLS or STARTTLS (RFC 8314), EHLO, the
  * strongest SASL mechanism both sides have, SIZE checked before sending, SMTPUTF8 where the envelope needs it,
  * PIPELINING for the envelope where the server allows it, the message dot-stuffed. Errors: 5xx is final (`Rejected`,
  * 535 `AuthenticationFailed`, 552 and SIZE `LimitExceeded`), 4xx and the connection's errors are worth a retry.
  */
final class SmtpSubmission(
    server: ServerConfig,
    credentials: CredentialSource,
    connector: TransportConnector,
    mechanisms: Seq[SaslMechanism],
    timeouts: Timeouts = Timeouts.default,
    /** The name in EHLO: an address literal tells the server nothing about the user's machine. */
    helo: String = "[127.0.0.1]",
    maxLine: Int = 16384) extends MailSubmission:

  def submit(envelope: SubmissionEnvelope, message: Array[Byte], cancel: Cancel): SubmissionOutcome =
    if envelope.recipients.isEmpty then MailException.raise(MailError.Rejected("no recipients"))
    val transport = connector.connect(Endpoint(server.host, server.port), server.security, timeouts, cancel)
    val c = Conn(transport, cancel)
    try
      c.expect(c.reply(), "greeting")
      var ext = c.ehlo()
      if server.security == TransportSecurity.StartTls then
        if !ext.contains("STARTTLS") then MailException.raise(MailError.Unsupported("STARTTLS (the server does not offer it)"))
        c.expect(c.command("STARTTLS"), "STARTTLS")
        transport.startTls()
        ext = c.ehlo()
      authenticate(c, ext, transport.tls.isDefined, cancel)
      ext.get("SIZE").flatMap(_.headOption).flatMap(_.toLongOption).filter(_ > 0).foreach { max =>
        if message.length > max then MailException.raise(MailError.LimitExceeded("SIZE", message.length.toLong))
      }
      if envelope.utf8 && !ext.contains("SMTPUTF8") then MailException.raise(MailError.Unsupported("SMTPUTF8"))
      val params = Seq(
        if ext.contains("SIZE") then s" SIZE=${message.length}" else "",
        if envelope.utf8 then " SMTPUTF8" else "").mkString
      val mail  = s"MAIL FROM:<${envelope.from}>$params"
      val rcpts = envelope.recipients.map(r => s"RCPT TO:<$r>")
      val replies =
        if ext.contains("PIPELINING") then
          (mail +: rcpts).foreach(c.send)
          c.flush()
          (mail +: rcpts).map(_ => c.reply())
        else (mail +: rcpts).map(c.command)
      c.expect(replies.head, "MAIL FROM")
      val refused = envelope.recipients.zip(replies.tail).collect { case (r, rep) if !rep.positive => r -> rep }
      if refused.size == envelope.recipients.size then
        c.command("RSET")
        val worst = refused.map(_._2).find(!_.transient).getOrElse(refused.head._2)
        failWith(worst, "RCPT TO")
      c.expect(c.command("DATA"), "DATA", 354)
      c.data(message)
      c.expect(c.reply(), "the message")
      try c.command("QUIT") catch case _: MailException => ()
      SubmissionOutcome(refused.map((r, rep) => r -> rep.text))
    finally transport.close()

  def close(): Unit = ()

  private def authenticate(c: Conn, ext: Map[String, Vector[String]], encrypted: Boolean, cancel: Cancel): Unit =
    ext.get("AUTH") match
      case None => () // a server that takes mail without a login (a relay in the local network)
      case Some(offered) =>
        val credential = credentials.current(cancel)
        val m = Sasl.choose(mechanisms, offered.toSet, credential, encrypted).getOrElse(
          MailException.raise(MailError.Unsupported(s"a way to log in with ${if encrypted then "this credential" else "a credential over plain text"}")))
        val exchange = m.start(credential, server.host, server.port)
        var reply = exchange.initial match
          case Some(bytes) => c.command(s"AUTH ${m.name} ${if bytes.isEmpty then "=" else base64(bytes)}")
          case None        => c.command(s"AUTH ${m.name}")
        var rounds = 0
        while reply.code == 334 do
          rounds += 1
          if rounds > 10 then MailException.raise(MailError.ProtocolViolation("too many SASL rounds"))
          val challenge = decode(reply.lines.headOption.getOrElse(""))
          reply = c.command(base64(exchange.respond(challenge)))
        // RFC 4954: a server's additional data comes as a last 334 challenge, answered above; 235 carries none.
        if reply.code != 235 then
          val error =
            if reply.code == 535 || reply.code == 534 || reply.code == 538 then MailError.AuthenticationFailed(reply.text)
            else if reply.transient then MailError.Unreachable(reply.text)
            else MailError.AuthenticationFailed(reply.text)
          error match
            case MailError.AuthenticationFailed(t) => credentials.rejected(credential, t)
            case _ =>
          MailException.raise(error)

  private def failWith(reply: SmtpReply, what: String): Nothing =
    if reply.transient then MailException.raise(MailError.Unreachable(s"$what: ${reply.text}"))
    else if reply.code == 552 then MailException.raise(MailError.LimitExceeded(s"$what: ${reply.text}", 0))
    else MailException.raise(MailError.Rejected(s"$what: ${reply.text}"))

  private def base64(bytes: Array[Byte]): String = java.util.Base64.getEncoder.encodeToString(bytes)

  private def decode(s: String): Array[Byte] =
    try java.util.Base64.getDecoder.decode(s.trim)
    catch case _: IllegalArgumentException => MailException.raise(MailError.ProtocolViolation("SASL challenge is not Base64"))

  /** The connection: lines out, replies in. */
  private final class Conn(t: Transport, cancel: Cancel):
    private val buffer = new Array[Byte](8192)
    private var start  = 0
    private var end    = 0
    private val out    = java.io.ByteArrayOutputStream()

    def send(line: String): Unit =
      out.write(line.getBytes(UTF_8))
      out.write('\r')
      out.write('\n')

    def flush(): Unit =
      val bytes = out.toByteArray
      out.reset()
      t.write(bytes, 0, bytes.length)
      t.flush()

    def command(line: String): SmtpReply =
      send(line)
      flush()
      reply()

    def expect(r: SmtpReply, what: String, code: Int = -1): SmtpReply =
      if code >= 0 && r.code == code || code < 0 && r.positive then r else failWith(r, what)

    /** EHLO's extensions by upper-case keyword, with their parameters. */
    def ehlo(): Map[String, Vector[String]] =
      val r = expect(command(s"EHLO $helo"), "EHLO")
      r.lines.drop(1).map { l =>
        val words = wordsOf(l)
        upper(words.headOption.getOrElse("")) -> words.drop(1)
      }.toMap

    /** The message, dot-stuffed (RFC 5321 4.5.2), with CRLF line ends and the final dot. */
    def data(message: Array[Byte]): Unit =
      var lineStart = true
      var k = 0
      var last = -1
      while k < message.length do
        val b = message(k)
        if b == '\n' && last != '\r' then out.write('\r')
        if lineStart && b == '.' then out.write('.')
        out.write(b)
        lineStart = b == '\n'
        last = b
        k += 1
        if out.size() > 65536 then flush()
      if !lineStart then
        out.write('\r')
        out.write('\n')
      send(".")
      flush()

    def reply(): SmtpReply =
      val lines = Vector.newBuilder[String]
      var code  = -1
      var more  = true
      var count = 0
      while more do
        cancel.check()
        val line = readLine()
        count += 1
        if count > 1000 then MailException.raise(MailError.LimitExceeded("reply lines", count))
        if line.length < 3 || !line.take(3).forall(_.isDigit) then
          MailException.raise(MailError.ProtocolViolation(s"not a reply: ${line.take(80)}"))
        val c = line.take(3).toInt
        if code >= 0 && c != code then MailException.raise(MailError.ProtocolViolation("reply codes differ within a reply"))
        code = c
        more = line.length > 3 && line.charAt(3) == '-'
        lines += (if line.length > 4 then line.substring(4) else "")
      SmtpReply(code, lines.result())

    private def readLine(): String =
      val b = java.io.ByteArrayOutputStream()
      var done = false
      while !done do
        if start >= end then
          val n = t.read(buffer, 0, buffer.length)
          if n < 0 then MailException.raise(MailError.Io("the server closed the connection"))
          start = 0
          end = n
        val nl = indexOf(buffer, '\n', start, end)
        val to = if nl < 0 then end else nl
        b.write(buffer, start, to - start)
        start = if nl < 0 then end else nl + 1
        done = nl >= 0
        if b.size() > maxLine then MailException.raise(MailError.LimitExceeded("reply line", b.size().toLong))
      val bytes = b.toByteArray
      val len = if bytes.nonEmpty && bytes.last == '\r' then bytes.length - 1 else bytes.length
      new String(bytes, 0, len, UTF_8)

  private def indexOf(a: Array[Byte], x: Byte, from: Int, to: Int): Int =
    var k = from
    while k < to && a(k) != x do k += 1
    if k < to then k else -1

  private def wordsOf(s: String): Vector[String] =
    val b = Vector.newBuilder[String]
    var from = 0
    var k = 0
    while k <= s.length do
      if k == s.length || s.charAt(k) == ' ' then
        if k > from then b += s.substring(from, k)
        from = k + 1
      k += 1
    b.result()

  private def upper(s: String): String = s.map(c => if c >= 'a' && c <= 'z' then (c - 32).toChar else c)
