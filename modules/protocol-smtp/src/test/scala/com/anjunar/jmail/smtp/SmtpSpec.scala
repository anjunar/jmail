package com.anjunar.jmail.smtp

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{Cancel, MailError, MailException}
import com.anjunar.jmail.sasl.{LoginMechanism, PlainMechanism, ScramSha256Mechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.testkit.{MemorySmtpServer, TestCrypto}

class SmtpSpec extends AnyFunSuite:

  private final class Password(password: String) extends CredentialSource:
    var rejected = Vector.empty[String]
    def current(cancel: Cancel): Credential = Credential.Password("ada", password)
    def rejected(credential: Credential, serverText: String): Unit = rejected :+= serverText

  private def submission(s: MemorySmtpServer, security: TransportSecurity = TransportSecurity.ImplicitTls,
      credentials: CredentialSource = Password("secret")): MailSubmission =
    SmtpSubmission(ServerConfig("smtp.example.org", 465, security), credentials, s.connector,
      Seq(PlainMechanism(), LoginMechanism(), ScramSha256Mechanism(TestCrypto())))

  private val message =
    Seq("From: Ada <ada@example.org>", "To: Bob <bob@example.org>", "Subject: Test", "", "Hallo.", ".dot", "..two", "Ende")
      .mkString("\r\n").getBytes(UTF_8)

  private val envelope = SubmissionEnvelope("ada@example.org", Seq("bob@example.org", "blind@example.org"))

  test("implicit TLS, AUTH PLAIN, pipelined envelope; Bcc only in the envelope; dots stuffed and back") {
    val s = MemorySmtpServer()
    val out = submission(s).submit(envelope, message, Cancel.none)
    assert(out.refused.isEmpty)
    assert(s.received.size == 1)
    val r = s.received.head
    assert(r.from == "ada@example.org" && r.recipients == Vector("bob@example.org", "blind@example.org"))
    assert(r.params == s"SIZE=${message.length}")
    assert(r.text == new String(message, UTF_8) + "\r\n")
    assert(s.commands.take(3) == Seq("EHLO [127.0.0.1]", "AUTH PLAIN", s"MAIL FROM:<ada@example.org> SIZE=${message.length}"))
    assert(s.commands.last == "QUIT")
  }

  test("STARTTLS first, then EHLO again; LOGIN where PLAIN is not offered; no PIPELINING") {
    val s = MemorySmtpServer(extensions = Set("AUTH LOGIN", "STARTTLS", "SIZE 0"))
    submission(s, TransportSecurity.StartTls).submit(envelope, message, Cancel.none)
    assert(s.commands.take(4) == Seq("EHLO [127.0.0.1]", "STARTTLS", "EHLO [127.0.0.1]", "AUTH LOGIN"))
    assert(s.received.size == 1)
  }

  test("a wrong password is reported to the credential source and raised as such") {
    val s = MemorySmtpServer()
    val p = Password("wrong")
    val e = intercept[MailException](submission(s, credentials = p).submit(envelope, message, Cancel.none))
    assert(e.error.isInstanceOf[MailError.AuthenticationFailed])
    assert(p.rejected.size == 1 && s.received.isEmpty)
  }

  test("refused recipients: some are reported, all refused is a rejection") {
    val s = MemorySmtpServer()
    s.refuse = Set("blind@example.org")
    val out = submission(s).submit(envelope, message, Cancel.none)
    assert(out.refused.map(_._1) == Seq("blind@example.org") && out.refused.head._2.startsWith("550"))
    assert(s.received.head.recipients == Vector("bob@example.org"))
    s.refuse = Set("bob@example.org", "blind@example.org")
    val e = intercept[MailException](submission(s).submit(envelope, message, Cancel.none))
    assert(e.error.isInstanceOf[MailError.Rejected])
    assert(s.received.size == 1)
  }

  test("too big for the server: refused before sending; a transient DATA failure is worth a retry") {
    val s = MemorySmtpServer(extensions = Set("AUTH PLAIN", "SIZE 10", "PIPELINING"))
    val e = intercept[MailException](submission(s).submit(envelope, message, Cancel.none))
    assert(e.error.isInstanceOf[MailError.LimitExceeded])
    assert(!s.commands.exists(_.startsWith("MAIL")))
    val t = MemorySmtpServer()
    t.failData = Some("451 4.3.0 try later")
    val f = intercept[MailException](submission(t).submit(envelope, message, Cancel.none))
    assert(f.error.isInstanceOf[MailError.Unreachable], f.error)
    t.failData = Some("554 5.7.1 spam")
    assert(intercept[MailException](submission(t).submit(envelope, message, Cancel.none)).error.isInstanceOf[MailError.Rejected])
  }

  test("SMTPUTF8 where the envelope needs it; a server without it refuses up front") {
    val s = MemorySmtpServer()
    submission(s).submit(SubmissionEnvelope("ada@example.org", Seq("jürgen@example.de"), utf8 = true), message, Cancel.none)
    assert(s.received.head.params.endsWith("SMTPUTF8") && s.received.head.recipients == Vector("jürgen@example.de"))
    val t = MemorySmtpServer(extensions = Set("AUTH PLAIN"))
    val e = intercept[MailException](submission(t).submit(SubmissionEnvelope("ada@example.org", Seq("jürgen@example.de"), utf8 = true), message, Cancel.none))
    assert(e.error == MailError.Unsupported("SMTPUTF8"))
  }

  test("a server that is down") {
    val s = MemorySmtpServer()
    s.down = true
    assert(intercept[MailException](submission(s).submit(envelope, message, Cancel.none)).error.isInstanceOf[MailError.Unreachable])
  }
