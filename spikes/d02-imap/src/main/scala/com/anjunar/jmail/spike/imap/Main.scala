package com.anjunar.jmail.spike.imap

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.imap.*
import com.anjunar.jmail.spi.testkit.ScriptedTransport
import java.nio.charset.StandardCharsets.UTF_8

/** D0.2, IMAP on three runtimes (ARCHITECTURE.md 23.1). Throw-away code.
  *
  * Part 1 prints a protocol that must be identical, line for line, on HotSpot, in the Native Image and on Scala Native:
  * a scripted session of a Dovecot-like server through the real codec and session, the codec on a corpus of awkward
  * responses, and the limits. Part 2 measures the codec. Part 3 (JVM rows only) talks to a real server.
  *
  * Usage: d02-imap [--live host [port] [user]]   (password from the environment variable JMAIL_IMAP_PASSWORD)
  */
object Main:
  def main(args: Array[String]): Unit =
    println(s"# D0.2 IMAP spike on ${Runtime.name}")
    println("## conformance")
    Conformance.run().foreach(emit)
    println("## throughput")
    Throughput.run().foreach(emit)
    if args.headOption.contains("--live") then
      println("## live")
      Live.run(args.drop(1).toSeq)

object Conformance:
  def run(): Vector[String] =
    val out = Vector.newBuilder[String]
    out ++= session()
    out ++= corpus()
    out ++= limits()
    out ++= mailboxNames()
    out.result()

  /** A recorded-style session: greeting, CAPABILITY, LOGIN with a quoted password, LIST with a modified-UTF-7 name,
    * EXAMINE with QRESYNC codes, UID FETCH with ENVELOPE and a header literal, LOGOUT. Bytes come in 7-byte pieces.
    */
  def session(): Vector[String] =
    val header = "From: Ada <ada@example.org>\r\nSubject: =?UTF-8?Q?Gr=C3=BC=C3=9Fe?=\r\n\r\n"
    val script = Seq(
      "S: * OK [CAPABILITY IMAP4rev1 SASL-IR LOGIN-REFERRALS ID ENABLE IDLE LITERAL+ AUTH=PLAIN] Dovecot ready.",
      "C: A0001 CAPABILITY",
      "S: * CAPABILITY IMAP4rev1 SASL-IR LOGIN-REFERRALS ID ENABLE IDLE LITERAL+ AUTH=PLAIN",
      "S: A0001 OK Pre-login capabilities listed, post-login capabilities have more.",
      "C: A0002 LOGIN \"ada\" \"p\\\"w\\\\d\"",
      "S: A0002 OK [CAPABILITY IMAP4rev1 SASL-IR LOGIN-REFERRALS ID ENABLE IDLE SORT THREAD=REFERENCES MULTIAPPEND UNSELECT CHILDREN NAMESPACE UIDPLUS LIST-EXTENDED I18NLEVEL=1 CONDSTORE QRESYNC ESEARCH SPECIAL-USE MOVE LITERAL+] Logged in",
      "C: A0003 LIST \"\" \"*\"",
      "S: * LIST (\\HasNoChildren) \"/\" INBOX",
      "S: * LIST (\\HasNoChildren \\Sent) \"/\" \"Gesendete Objekte\"",
      "S: * LIST (\\HasNoChildren) \"/\" \"Entw&APw-rfe\"",
      "S: * LIST (\\HasChildren \\Noselect) NIL {6}",
      "S: Archiv",
      "S: A0003 OK List completed (0.001 + 0.000 secs).",
      "C: A0004 EXAMINE \"INBOX\"",
      "S: * FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft $Forwarded)",
      "S: * OK [PERMANENTFLAGS ()] Read-only mailbox.",
      "S: * 3 EXISTS",
      "S: * 0 RECENT",
      "S: * OK [UIDVALIDITY 1733650000] UIDs valid",
      "S: * OK [UIDNEXT 104] Predicted next UID",
      "S: * OK [HIGHESTMODSEQ 4711] Highest",
      "S: A0004 OK [READ-ONLY] Examine completed (0.001 + 0.000 secs).",
      "C: A0005 UID FETCH 1:* (UID FLAGS RFC822.SIZE ENVELOPE BODY.PEEK[HEADER.FIELDS (FROM SUBJECT)])",
      "S: * 1 FETCH (UID 101 FLAGS (\\Seen) RFC822.SIZE 2048 ENVELOPE (\"Mon, 7 Dec 2026 10:00:00 +0100\" \"=?UTF-8?Q?Gr=C3=BC=C3=9Fe?=\" ((\"Ada\" NIL \"ada\" \"example.org\")) ((\"Ada\" NIL \"ada\" \"example.org\")) NIL ((NIL NIL \"bob\" \"example.net\")) NIL NIL NIL \"<1@example.org>\") BODY[HEADER.FIELDS (FROM SUBJECT)] {" + header.getBytes(UTF_8).length + "}",
      "S: " + header + ")",
      "S: * 2 FETCH (UID 102 FLAGS () RFC822.SIZE 99 ENVELOPE (NIL \"no date\" NIL NIL NIL NIL NIL NIL NIL NIL) BODY[HEADER.FIELDS (FROM SUBJECT)] {0}",
      "S: )",
      "S: * 3 FETCH (UID 103 FLAGS (\\Flagged $Forwarded) RFC822.SIZE 1 ENVELOPE (NIL {11}",
      "S: line\r\nbreak NIL NIL NIL NIL NIL NIL NIL NIL) BODY[HEADER.FIELDS (FROM SUBJECT)] \"\")",
      "S: A0005 OK Fetch completed (0.001 + 0.000 secs).",
      "C: A0006 LOGOUT",
      "S: * BYE Logging out",
      "S: A0006 OK Logout completed."
    )
    val out       = Vector.newBuilder[String]
    val transport = ScriptedTransport(script, chunk = 7)
    val trace = new ProtocolTrace:
      def sent(line: String): Unit = out += s"C: $line"
      def received(response: ImapResponse): Unit = out += s"S: ${Show.response(response)}"
    try
      val session = ImapSession.open(transport, trace = trace)
      session.capability()
      session.login("ada", "p\"w\\d")
      out += s"= capabilities ${session.capabilities.toSeq.sorted.mkString(" ")}"
      session.list().foreach(e => out += s"= mailbox ${e.name} delimiter=${e.delimiter.getOrElse("NIL")} ${e.attributes.toSeq.sorted.mkString(" ")}")
      val selected = session.select("INBOX")
      out += s"= selected $selected"
      session.uidFetch("1:*", "UID FLAGS RFC822.SIZE ENVELOPE BODY.PEEK[HEADER.FIELDS (FROM SUBJECT)]").foreach { f =>
        out += s"= message seq=${f.sequence} uid=${f.uid.getOrElse(-1)} size=${f.size.getOrElse(-1)} flags=${f.flags.mkString(",")}"
        out += s"=   envelope ${f.envelope.map(Show.envelope).getOrElse("-")}"
        f.items.get("BODY[HEADER.FIELDS (FROM SUBJECT)]").foreach(v => out += s"=   header ${Show.value(v)}")
      }
      session.logout()
      out += s"= script finished: ${transport.finished}"
    catch case e: MailException => out += s"! ${e.error}"
    out.result()

  /** Single responses that real servers send and that have broken clients. */
  def corpus(): Vector[String] =
    val cases = Seq(
      "* 12 FETCH (FLAGS (\\Seen) UID 4827313 X-GM-LABELS (\\Inbox \"\\\\Important\" \"Fu&AN8-ball\"))",
      "* ok   [ALERT]   lower-case status and extra spaces",
      "* NO [OVERQUOTA] Quota exceeded",
      "+ Ready for literal data",
      "+",
      "* SEARCH",
      "* SEARCH 2 84 882",
      "* ESEARCH (TAG \"A282\") UID MIN 2 MAX 47 ALL 2,10:15,47",
      "* VANISHED (EARLIER) 41,43:116,118,120:211,214:540",
      "* STATUS \"Sent Items\" (MESSAGES 231 UIDNEXT 44292 HIGHESTMODSEQ 7011231777)",
      "* NAMESPACE ((\"\" \"/\")) NIL ((\"#shared/\" \"/\"))",
      "* ID (\"name\" \"Dovecot\" \"version\" NIL)",
      "* 5 FETCH (BODY[1.2.MIME]<0> {3}\r\nabc BINARY[2] ~{2}\r\n\u0000\u0001)",
      "A0042 BAD [PARSE] Unexpected ) in list",
      "* OK [COPYUID 38505 304,319:320 3956:3958] Done",
      "* BYE [UNAVAILABLE] Shutting down",
      "* 1 FETCH (ENVELOPE (\"date\" \"quote \\\" and backslash \\\\\" NIL NIL NIL NIL NIL NIL NIL NIL))",
      "* LIST (\\Noselect) \".\" \"\"",
      "* 99999999999999999999 EXISTS",
      "* 1 FETCH (FLAGS (\\Seen)",
      "* 1 FETCH (FLAGS \"unclosed)",
      "garbage-without-status"
    )
    cases.toVector.map { line =>
      val bytes = (line + "\r\n").getBytes(UTF_8)
      try
        val frames = ResponseFramer().feed(bytes)
        if frames.size != 1 then s"corpus ${Show.text(line)} -> ${frames.size} frames"
        else s"corpus ${Show.text(line)} -> ${Show.response(ResponseParser.parse(frames.head))}"
      catch case e: MailException => s"corpus ${Show.text(line)} -> ! ${e.error}"
    }

  def limits(): Vector[String] =
    val small = ImapLimits(maxLine = 64, maxLiteral = 16, maxResponse = 256, maxLiterals = 2, maxDepth = 4)
    val cases = Seq(
      "long line"        -> ("* OK " + "x" * 100),
      "big literal"      -> "* 1 FETCH (BODY[] {17}",
      "many literals"    -> "* 1 FETCH (A {1}\r\na B {1}\r\nb C {1}",
      "deep nesting"     -> "* X (((((((1)))))))",
      "huge literal len" -> "* 1 FETCH (BODY[] {99999999999999999999}"
    )
    cases.toVector.map { (name, line) =>
      try
        val frames = ResponseFramer(small).feed((line + "\r\n").getBytes(UTF_8))
        frames.headOption.map(f => ResponseParser.parse(f, small))
        s"limit $name -> accepted (frames: ${frames.size})"
      catch case e: MailException => s"limit $name -> ! ${e.error}"
    }

  def mailboxNames(): Vector[String] =
    Seq("INBOX", "Entwürfe", "Gesendete Objekte", "~peter/mail/台北/日本語", "A&B", "Ελληνικά").toVector.map { n =>
      val encoded = MailboxName.encode(n)
      s"mutf7 $n -> $encoded -> ${MailboxName.decode(encoded)}"
    } :+ s"mutf7 malformed &Jjo!- -> ${MailboxName.decode("&Jjo!-")}"

/** How fast the codec frames and parses FETCH responses with ENVELOPE: the client side of budget B-M4. */
object Throughput:
  def run(): Vector[String] =
    val refs = "References: <0@example.org>\r\n\r\n"
    val one = ("* 1 FETCH (UID 4242 FLAGS (\\Seen $Junk) RFC822.SIZE 34567 INTERNALDATE \"07-Dec-2026 10:00:00 +0100\" " +
      "ENVELOPE (\"Mon, 7 Dec 2026 10:00:00 +0100\" \"=?UTF-8?Q?Re=3A_Gr=C3=BC=C3=9Fe?=\" ((\"Ada Lovelace\" NIL \"ada\" \"example.org\")) " +
      "((\"Ada Lovelace\" NIL \"ada\" \"example.org\")) NIL ((NIL NIL \"bob\" \"example.net\")(\"Carol\" NIL \"carol\" \"example.com\")) " +
      "NIL NIL \"<0@example.org>\" \"<1@example.org>\") BODY[HEADER.FIELDS (REFERENCES)] {" + refs.length + "}\r\n" + refs + ")\r\n").getBytes(UTF_8)
    val count = 20000
    val all   = java.io.ByteArrayOutputStream()
    (0 until count).foreach(_ => all.write(one, 0, one.length))
    val bytes = all.toByteArray
    def round(): (Int, Long) =
      val start  = System.nanoTime()
      val framer = ResponseFramer()
      var parsed = 0
      var at     = 0
      while at < bytes.length do
        val n = math.min(16384, bytes.length - at)
        framer.feed(bytes, at, n).foreach { f =>
          ResponseParser.parse(f) match
            case ImapResponse.Data(Some(_), "FETCH", _) => parsed += 1
            case _ =>
        }
        at += n
      (parsed, System.nanoTime() - start)
    (1 to 3).foreach(_ => round()) // warm-up
    val (parsed, nanos) = round()
    val perSecond = parsed * 1000000000L / math.max(nanos, 1L)
    Vector(
      s"throughput parsed=$parsed of $count in ${nanos / 1000000} ms",
      s"throughput ~${perSecond / 1000 * 1000} FETCH responses with ENVELOPE per second (${bytes.length / 1024} KiB)"
    )

private[imap] object Show:
  def text(s: String): String =
    s.flatMap {
      case '\r'         => "\\r"
      case '\n'         => "\\n"
      case c if c < ' ' => "\\x" + Integer.toHexString(c.toInt)
      case c            => c.toString
    }

  def value(v: ImapValue): String = v match
    case ImapValue.Atom(a)            => a
    case ImapValue.Number(n)          => n.toString
    case s: ImapValue.Str if s.literal => s"{${s.bytes.length}}" + text(s.utf8)
    case s: ImapValue.Str             => "\"" + text(s.utf8) + "\""
    case ImapValue.NilV                => "NIL"
    case ImapValue.ListV(items)       => items.map(value).mkString("(", " ", ")")

  def code(c: Option[ResponseCode]): String =
    c.map(rc => "[" + (rc.name +: rc.values.map(value)).mkString(" ") + "] ").getOrElse("")

  def response(r: ImapResponse): String = r match
    case ImapResponse.Continuation(t)            => s"continuation \"${text(t)}\""
    case ImapResponse.UntaggedStatus(s, c, t)    => s"status $s ${code(c)}\"${text(t)}\""
    case ImapResponse.Data(n, name, vs)          => s"data ${n.map(_.toString + " ").getOrElse("")}$name ${vs.map(value).mkString(" ")}".trim
    case ImapResponse.Tagged(tag, s, c, t)       => s"tagged $tag $s ${code(c)}\"${text(t)}\""

  def envelope(e: Envelope): String =
    def addrs(as: Vector[EnvelopeAddress]) =
      as.map(a => s"${a.name.getOrElse("")}<${a.mailbox.getOrElse("")}@${a.host.getOrElse("")}>").mkString(",")
    s"date=${e.date.getOrElse("-")} subject=${e.subject.map(text).getOrElse("-")} from=${addrs(e.from)} to=${addrs(e.to)} " +
      s"cc=${addrs(e.cc)} id=${e.messageId.getOrElse("-")}"

/** One line of the protocol, ASCII only, so that consoles of every runtime print it the same way. */
def emit(line: String): Unit =
  val b = StringBuilder()
  line.foreach { c => if c < 128 then b += c else b ++= "\\" + "u" + Integer.toHexString(c.toInt).reverse.padTo(4, '0').reverse }
  println(b.result())
