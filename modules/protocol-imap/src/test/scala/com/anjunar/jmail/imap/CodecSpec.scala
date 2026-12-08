package com.anjunar.jmail.imap

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.testkit.ScriptedTransport
import org.scalatest.funsuite.AnyFunSuite
import ImapResponse.*
import ImapValue.*
import java.nio.charset.StandardCharsets.UTF_8

class CodecSpec extends AnyFunSuite:

  private def frames(s: String, limits: ImapLimits = ImapLimits.default) = ResponseFramer(limits).feed(s.getBytes(UTF_8))
  private def parse(s: String) =
    val f = frames(s + "\r\n")
    assert(f.size == 1)
    ResponseParser.parse(f.head)

  test("the framer waits for literals and cuts responses at their last line") {
    val framer = ResponseFramer()
    assert(framer.feed("* 1 FETCH (BODY[] {5}\r\nab".getBytes(UTF_8)).isEmpty)
    assert(framer.feed("c\r\n".getBytes(UTF_8)).isEmpty)
    val out = framer.feed(")\r\n* 2 EXISTS\r\n".getBytes(UTF_8))
    assert(out.map(String(_, UTF_8)) == Vector("* 1 FETCH (BODY[] {5}\r\nabc\r\n)\r\n", "* 2 EXISTS\r\n"))
    assert(!framer.pending)
  }

  test("byte-by-byte feeding gives the same frames") {
    val text  = "* OK hi\r\n* 3 FETCH (X {3}\r\n\r\n\r)\r\nA1 OK done\r\n"
    val whole = frames(text).map(String(_, UTF_8))
    val framer = ResponseFramer()
    val single = text.getBytes(UTF_8).toVector.flatMap(b => framer.feed(Array(b))).map(String(_, UTF_8))
    assert(single == whole)
    assert(whole.size == 3)
  }

  test("status responses with codes, tagged and untagged") {
    assert(parse("A0001 OK [READ-ONLY] done") == Tagged("A0001", Status.Ok, Some(ResponseCode("READ-ONLY", Vector())), "done"))
    assert(parse("* NO [OVERQUOTA] full") == UntaggedStatus(Status.No, Some(ResponseCode("OVERQUOTA", Vector())), "full"))
    assert(parse("* OK [UIDVALIDITY 42] x") == UntaggedStatus(Status.Ok, Some(ResponseCode("UIDVALIDITY", Vector(Number(42)))), "x"))
    assert(parse("+ go on") == Continuation("go on"))
  }

  test("FETCH with lists, NIL, quoted strings, literals and bracketed atoms") {
    parse("* 7 FETCH (UID 9 FLAGS (\\Seen) BODY[HEADER.FIELDS (A B)]<0> {2}\r\nhi X NIL Y \"q\\\"s\")") match
      case Data(Some(7), "FETCH", Vector(ListV(items))) =>
        assert(items(0) == Atom("UID"))
        assert(items(1) == Number(9))
        assert(items(2) == Atom("FLAGS"))
        assert(items(3) == ListV(Vector(Atom("\\Seen"))))
        assert(items(4) == Atom("BODY[HEADER.FIELDS (A B)]<0>"))
        assert(items(5) == Str("hi".getBytes(UTF_8), literal = true))
        assert(items(7) == ImapValue.NilV)
        assert(items(9) == ImapValue.quoted("q\"s"))
      case other => fail(other.toString)
  }

  test("violations and limits are errors of the domain, never crashes") {
    def error(f: => Any): MailError =
      try
        f
        fail("no error")
      catch case e: MailException => e.error
    assert(error(parse("* 1 FETCH (FLAGS (\\Seen)")).isInstanceOf[MailError.ProtocolViolation])
    assert(error(frames("* OK " + "x" * 100 + "\r\n", ImapLimits(maxLine = 50))).isInstanceOf[MailError.LimitExceeded])
    assert(error(frames("* X {100}\r\n", ImapLimits(maxLiteral = 10))).isInstanceOf[MailError.LimitExceeded])
    val deep = ImapLimits(maxDepth = 3)
    assert(error(ResponseParser.parse(frames("* X ((((1))))\r\n").head, deep)).isInstanceOf[MailError.LimitExceeded])
  }

  test("commands quote what they can and fall back to literals") {
    def text(pieces: Vector[Piece]) = pieces.map {
      case Piece.Line(b)       => String(b, UTF_8)
      case Piece.Literal(b, s) => s"<${String(b, UTF_8)}${if s then "!" else ""}>"
    }.mkString
    assert(text(CommandEncoder.encode("A1", "LOGIN", Seq(Arg.Text("u"), Arg.Text("a\"b\\c")), literalPlus = false)) ==
      "A1 LOGIN \"u\" \"a\\\"b\\\\c\"\r\n")
    assert(text(CommandEncoder.encode("A2", "LOGIN", Seq(Arg.Text("u"), Arg.Text("pässwort")), literalPlus = false)) ==
      "A2 LOGIN \"u\" {9}\r\n<pässwort!>\r\n")
    assert(text(CommandEncoder.encode("A3", "LOGIN", Seq(Arg.Text("u"), Arg.Text("pässwort")), literalPlus = true)) ==
      "A3 LOGIN \"u\" {9+}\r\n<pässwort>\r\n")
  }

  test("modified UTF-7 round trip (RFC 3501 5.1.3 example)") {
    assert(MailboxName.encode("~peter/mail/台北/日本語") == "~peter/mail/&U,BTFw-/&ZeVnLIqe-")
    assert(MailboxName.decode("~peter/mail/&U,BTFw-/&ZeVnLIqe-") == "~peter/mail/台北/日本語")
    assert(MailboxName.encode("A&B") == "A&-B")
    assert(MailboxName.decode("Entw&APw-rfe") == "Entwürfe")
  }

  test("a session waits for the continuation of a synchronizing literal") {
    val t = ScriptedTransport(Seq(
      "S: * OK [CAPABILITY IMAP4rev1] hi",
      "C: A0001 LOGIN \"u\" {9}",
      "S: + go ahead",
      "C: pässwort",
      "S: A0001 OK [CAPABILITY IMAP4rev1 MOVE] in",
      "C: A0002 LOGOUT",
      "S: * BYE bye",
      "S: A0002 OK out"
    ), chunk = 3)
    val s = ImapSession.open(t)
    s.login("u", "pässwort")
    assert(s.has("MOVE"))
    s.logout()
    assert(t.finished)
  }

  test("data after the STARTTLS completion ends the session") {
    val t = ScriptedTransport(Seq(
      "S: * OK [CAPABILITY IMAP4rev1 STARTTLS] hi",
      "C: A0001 STARTTLS",
      "S: A0001 OK go",
      "S: * OK injected"
    ))
    val s = ImapSession.open(t)
    val e = intercept[MailException](s.startTls())
    assert(e.error.isInstanceOf[MailError.ProtocolViolation])
  }
