package com.anjunar.jmail.spi.testkit

import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}

import scala.collection.mutable.ArrayBuffer

import com.anjunar.jmail.domain.{Cancel, MailError, MailException}
import com.anjunar.jmail.mime.{MimeCharsets, MimeParser, MimePart}
import com.anjunar.jmail.spi.{Endpoint, TlsInfo, Timeouts, Transport, TransportConnector, TransportSecurity}

/** An IMAP server in memory (ARCHITECTURE.md 6, `jmail-spi-testkit`): mailboxes with messages, UIDs, flags and
  * modification sequences, enough of IMAP4rev1 with CONDSTORE, QRESYNC, ESEARCH, SPECIAL-USE and LIST-EXTENDED for the
  * three ways of synchronising (10.3). Which of them it offers is set by `capabilities`; the test changes the mailboxes
  * between rounds through the methods below.
  *
  * Single-threaded and deterministic: a connection answers when the client has written a whole command, and a client
  * that reads while the server has nothing to say is told so instead of blocked. ENVELOPE and BODYSTRUCTURE come from
  * `jmail-mime`, so the server describes a message the way the own reader sees it.
  */
final class MemoryImapServer(
    var capabilities: Set[String] = MemoryImapServer.Full,
    val user: String = "ada",
    val password: String = "secret"):

  final class Message private[MemoryImapServer] (
      val uid: Long,
      val bytes: Array[Byte],
      var flags: Set[String],
      var modSeq: Long,
      val internalDate: String,
      val emailId: String,
      val threadId: String):
    private var parsed: MimePart = null // no lazy val in the shared core (5.3)
    def mime: MimePart =
      if parsed == null then parsed = MimeParser.parse(bytes, MimeCharsets.builtin).root
      parsed

  final class Mailbox private[MemoryImapServer] (val name: String, val specialUse: Option[String]):
    var uidValidity: Long                 = 1000L + mailboxes.size
    var uidNext: Long                     = 1
    var highestModSeq: Long               = 1
    val messages: ArrayBuffer[Message]    = ArrayBuffer()
    /** Expunged UIDs with the modification sequence of their removal, for VANISHED (EARLIER). */
    val vanished: ArrayBuffer[(Long, Long)] = ArrayBuffer()

    def uids: Vector[Long] = messages.map(_.uid).toVector

  private val mailboxes = ArrayBuffer[Mailbox]()
  private var ids       = 0

  /** Every command the server received, without the tag and with LOGIN's password hidden: a test sees the strategy. */
  val commands: ArrayBuffer[String] = ArrayBuffer()

  def mailbox(name: String): Mailbox = mailboxes.find(_.name == name).getOrElse(throw IllegalArgumentException(name))

  def create(name: String, specialUse: Option[String] = None): Mailbox =
    val m = Mailbox(name, specialUse)
    mailboxes += m
    m

  /** Guards the mailboxes: a connection in IDLE reads on a thread of its own while the test delivers. */
  private val lock = Object()

  /** `thread`: the THREADID it gets; by default a thread of its own. */
  def deliver(name: String, bytes: Array[Byte], flags: Set[String] = Set.empty, internalDate: String = "08-Dec-2026 10:00:00 +0100",
      thread: String = ""): Long =
    lock.synchronized(deliverLocked(name, bytes, flags, internalDate, thread))

  private def deliverLocked(name: String, bytes: Array[Byte], flags: Set[String], internalDate: String, thread: String): Long =
    val m = mailbox(name)
    ids += 1
    m.highestModSeq += 1
    val msg = Message(m.uidNext, bytes, flags, m.highestModSeq, internalDate, s"M$ids", if thread.nonEmpty then thread else s"T$ids")
    m.messages += msg
    m.uidNext += 1
    msg.uid

  def setFlags(name: String, uid: Long, flags: Set[String]): Unit = lock.synchronized {
    val m = mailbox(name)
    m.messages.find(_.uid == uid).foreach { msg =>
      m.highestModSeq += 1
      msg.flags = flags
      msg.modSeq = m.highestModSeq
    }
  }

  def expunge(name: String, uid: Long): Unit = lock.synchronized {
    val m = mailbox(name)
    val i = m.messages.indexWhere(_.uid == uid)
    if i >= 0 then
      m.highestModSeq += 1
      m.messages.remove(i)
      m.vanished += uid -> m.highestModSeq
  }

  /** A new UID validity: every message gets a new UID, as after the server rebuilt its index. */
  def renumber(name: String): Unit =
    val m   = mailbox(name)
    val old = m.messages.toVector
    m.messages.clear()
    m.vanished.clear()
    m.uidValidity += 1
    m.uidNext = 1
    old.foreach { msg =>
      m.highestModSeq += 1
      m.messages += Message(m.uidNext, msg.bytes, msg.flags, m.highestModSeq, msg.internalDate, msg.emailId, msg.threadId)
      m.uidNext += 1
    }

  /** A connection; `encrypted` as after implicit TLS. */
  def connect(encrypted: Boolean = true): Transport = Connection(encrypted)

  /** A connector that hands out connections to this server, whatever the endpoint. */
  def connector: TransportConnector = new TransportConnector:
    def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
      MemoryImapServer.this.connect(encrypted = security == TransportSecurity.ImplicitTls)

  private def has(capability: String): Boolean = capabilities.contains(capability)

  // --- One connection -------------------------------------------------------------------------------------------

  private enum Token:
    case Atom(value: String)
    case Str(value: String)
    case Group(items: Vector[Token])

    def text: String = this match
      case Atom(v)  => v
      case Str(v)   => v
      case Group(_) => ""

  private final class Connection(encrypted: Boolean) extends Transport:
    private val input        = java.io.ByteArrayOutputStream()
    private var output       = Array.emptyByteArray
    private var outPos       = 0
    private var tlsInfo      = if encrypted then Some(TlsInfo("TLSv1.3", "memory", Nil, "00")) else None
    private var authenticated = false
    private var selected     = Option.empty[(Mailbox, Boolean)]
    private var qresync      = false
    private var reported     = (0, 0L) // EXISTS and HIGHESTMODSEQ as last told to this connection
    private var awaitingAuth = Option.empty[String] // the tag of an AUTHENTICATE that waits for the client's response
    private var continued    = -1 // the buffer position up to which a continuation for a literal has been sent
    private var closed       = false
    private var idling       = Option.empty[String] // the tag of a running IDLE

    send(s"* OK [CAPABILITY ${capabilityLine}] memory IMAP ready")

    private def capabilityLine: String =
      val base = capabilities.toVector.sorted
      (if !encrypted && tlsInfo.isEmpty && has("STARTTLS") then base else base.filterNot(_ == "STARTTLS")).mkString(" ")

    def read(buffer: Array[Byte], offset: Int, length: Int): Int = lock.synchronized {
      // In IDLE the client waits: for a change of the mailbox (from the test or another connection), or for its close.
      // A client forgotten by its test is let go after half a minute, as a server would (with BYE), so that no thread
      // stays behind.
      val since = System.nanoTime()
      while outPos >= output.length && idling.isDefined && !closed do
        if System.nanoTime() - since > 30_000_000_000L then
          send("* BYE idle too long")
          closed = true
        selected.foreach { (m, _) =>
          if reported != (m.messages.size, m.highestModSeq) then
            send(s"* ${m.messages.size} EXISTS")
            reported = (m.messages.size, m.highestModSeq)
        }
        if outPos >= output.length then lock.wait(10)
      if outPos >= output.length then
        if closed then return -1
        fail("the client reads, but the server has nothing to say")
      val n = math.min(length, output.length - outPos)
      System.arraycopy(output, outPos, buffer, offset, n)
      outPos += n
      n
    }

    def write(buffer: Array[Byte], offset: Int, length: Int): Unit = lock.synchronized {
      if closed then fail("write after close")
      input.write(buffer, offset, length)
      process()
      lock.notifyAll()
    }

    def flush(): Unit = ()

    def startTls(): TlsInfo =
      val info = TlsInfo("TLSv1.3", "memory", Nil, "00")
      tlsInfo = Some(info)
      info

    def tls: Option[TlsInfo] = tlsInfo

    def close(): Unit = lock.synchronized {
      closed = true
      lock.notifyAll()
    }

    private def send(line: String): Unit = sendBytes((line + "\r\n").getBytes(UTF_8))

    private def sendBytes(bytes: Array[Byte]): Unit =
      val rest = output.length - outPos
      val next = new Array[Byte](rest + bytes.length)
      System.arraycopy(output, outPos, next, 0, rest)
      System.arraycopy(bytes, 0, next, rest, bytes.length)
      output = next
      outPos = 0

    /** Runs every complete command in the input. A command is complete at a CRLF that does not announce a literal. */
    private def process(): Unit =
      var progress = true
      while progress do
        val bytes = input.toByteArray
        commandEnd(bytes) match
          case Some(end) =>
            val command = java.util.Arrays.copyOfRange(bytes, 0, end)
            input.reset()
            input.write(bytes, end, bytes.length - end)
            continued = -1
            if idling.isDefined then
              val tag = idling.get
              idling = None
              if upper(String(command, UTF_8).trim) == "DONE" then
                commands += "DONE"
                send(s"$tag OK IDLE terminated")
              else send(s"$tag BAD DONE expected")
            else awaitingAuth match
              case Some(tag) =>
                awaitingAuth = None
                authResponse(tag, String(command, UTF_8).stripSuffix("\r\n"))
              case None => run(command)
          case None => progress = false

    private def commandEnd(b: Array[Byte]): Option[Int] =
      var i = 0
      while i + 1 < b.length do
        if b(i) == '\r' && b(i + 1) == '\n' then
          literalBefore(b, i) match
            case Some((size, synchronizing)) =>
              if synchronizing && continued < i then
                continued = i
                send("+ go ahead")
              if i + 2 + size > b.length then return None
              i = i + 2 + size
            case None => return Some(i + 2)
        else i += 1
      None

    private def literalBefore(b: Array[Byte], crlf: Int): Option[(Int, Boolean)] =
      if crlf == 0 || b(crlf - 1) != '}' then None
      else
        var j = crlf - 2
        val plus = j >= 0 && b(j) == '+'
        if plus then j -= 1
        val digitsEnd = j
        while j >= 0 && b(j) >= '0' && b(j) <= '9' do j -= 1
        if j < 0 || b(j) != '{' || j == digitsEnd then None
        else Some((String(b, j + 1, digitsEnd - j, ISO_8859_1).toInt, !plus))

    // --- Parsing a command --------------------------------------------------------------------------------------

    private def tokens(b: Array[Byte]): Vector[Token] =
      var i = 0
      def list(close: Byte): Vector[Token] =
        val out = Vector.newBuilder[Token]
        var done = false
        while !done && i < b.length do
          b(i) match
            case ' ' => i += 1
            case '\r' | '\n' => i += 1
            case c if c == close => i += 1; done = true
            case '(' => i += 1; out += Token.Group(list(')'))
            case '"' =>
              val s = java.io.ByteArrayOutputStream()
              i += 1
              while b(i) != '"' do
                if b(i) == '\\' then i += 1
                s.write(b(i)); i += 1
              i += 1
              out += Token.Str(String(s.toByteArray, UTF_8))
            case '{' =>
              val close = b.indexOf('}'.toByte, i)
              val size  = String(b, i + 1, close - i - 1, ISO_8859_1).stripSuffix("+").toInt
              val start = close + 3 // "}\r\n"
              out += Token.Str(String(b, start, size, UTF_8))
              i = start + size
            case _ =>
              val start = i
              var depth = 0
              while i < b.length && (depth > 0 || (b(i) != ' ' && b(i) != ')' && b(i) != '\r' && b(i) != '(')) do
                if b(i) == '[' then depth += 1
                if b(i) == ']' then depth -= 1
                i += 1
              out += Token.Atom(String(b, start, i - start, UTF_8))
        out.result()
      list(0)

    private def run(command: Array[Byte]): Unit =
      val t = tokens(command)
      if t.size < 2 then { send("* BAD empty command"); return }
      val tag  = t(0).text
      var name = upper(t(1).text)
      var args = t.drop(2)
      if name == "UID" && args.nonEmpty then
        name = "UID " + upper(args.head.text)
        args = args.tail
      commands += (if name == "LOGIN" then "LOGIN <hidden>"
        else if name == "APPEND" then (name +: args.dropRight(1).map(show)).mkString(" ")
        else (name +: args.map(show)).mkString(" "))
      try execute(tag, name, args)
      catch case e: IllegalArgumentException => send(s"$tag BAD ${e.getMessage}")

    private def show(t: Token): String = t match
      case Token.Atom(v)   => v
      case Token.Str(v)    => "\"" + v + "\""
      case Token.Group(vs) => vs.map(show).mkString("(", " ", ")")

    // --- Commands -----------------------------------------------------------------------------------------------

    private def execute(tag: String, name: String, args: Vector[Token]): Unit = name match
      case "CAPABILITY" =>
        send(s"* CAPABILITY $capabilityLine")
        send(s"$tag OK CAPABILITY completed")
      case "NOOP" =>
        selected.foreach { (m, _) =>
          if reported != (m.messages.size, m.highestModSeq) then
            send(s"* ${m.messages.size} EXISTS")
            reported = (m.messages.size, m.highestModSeq)
        }
        send(s"$tag OK NOOP completed")
      case "LOGOUT" =>
        send("* BYE logging out")
        send(s"$tag OK LOGOUT completed")
      case "ID" =>
        send("* ID (\"name\" \"memory\")")
        send(s"$tag OK ID completed")
      case "STARTTLS" =>
        send(s"$tag OK begin TLS")
      case "LOGIN" =>
        if has("LOGINDISABLED") && tlsInfo.isEmpty then send(s"$tag NO [PRIVACYREQUIRED] LOGIN disabled")
        else if args.size == 2 && args(0).text == user && args(1).text == password then
          authenticated = true
          send(s"$tag OK [CAPABILITY $capabilityLine] LOGIN completed")
        else send(s"$tag NO [AUTHENTICATIONFAILED] invalid credentials")
      case "AUTHENTICATE" =>
        val mechanism = upper(args.headOption.map(_.text).getOrElse(""))
        if mechanism != "PLAIN" || !has("AUTH=PLAIN") then send(s"$tag NO unsupported mechanism")
        else if args.size >= 2 then authResponse(tag, args(1).text)
        else
          awaitingAuth = Some(tag)
          send("+ ")
      case "ENABLE" =>
        val enabled = args.map(a => upper(a.text)).filter(c => has(c))
        if enabled.contains("QRESYNC") then qresync = true
        send(s"* ENABLED ${enabled.mkString(" ")}".trim)
        send(s"$tag OK ENABLE completed")
      case _ if !authenticated => send(s"$tag BAD not authenticated")
      case "LIST" => list(tag, args)
      case "SELECT" | "EXAMINE" => select(tag, name == "EXAMINE", args)
      case "UID FETCH" => fetch(tag, args)
      case "UID SEARCH" => search(tag, args)
      case "UID STORE" => store(tag, args)
      case "APPEND" if authenticated =>
        // APPEND mailbox [(flags)] ["date"] literal (RFC 3501 6.3.11), APPENDUID as UIDPLUS says (RFC 4315).
        val name  = args.head.text
        val flags = args.collectFirst { case Token.Group(fs) => fs.map(_.text).toSet }.getOrElse(Set.empty[String])
        mailboxes.find(_.name == name) match
          case None => send(s"$tag NO [TRYCREATE] no such mailbox")
          case Some(m) =>
            val uid = deliverLocked(name, args.last.text.getBytes(UTF_8), flags, "08-Dec-2026 10:00:00 +0100", "")
            send(s"$tag OK [APPENDUID ${m.uidValidity} $uid] APPEND completed")
      case "UID COPY" => copy(tag, args, move = false)
      case "UID MOVE" if has("MOVE") => copy(tag, args, move = true)
      case "UID EXPUNGE" if has("UIDPLUS") => current(tag).foreach(m => expunge(tag, m, Some(uidSet(args(0).text, m))))
      case "EXPUNGE" => current(tag).foreach(m => expunge(tag, m, None))
      case "IDLE" if has("IDLE") =>
        idling = Some(tag)
        send("+ idling")
      case _ => send(s"$tag BAD unknown command $name")

    private def authResponse(tag: String, base64: String): Unit =
      val decoded = try String(java.util.Base64.getDecoder.decode(base64), UTF_8) catch case _: IllegalArgumentException => ""
      val parts   = splitOn(decoded, '\u0000')
      if parts.length == 3 && parts(1) == user && parts(2) == password then
        authenticated = true
        send(s"$tag OK [CAPABILITY $capabilityLine] AUTHENTICATE completed")
      else send(s"$tag NO [AUTHENTICATIONFAILED] invalid credentials")

    private def list(tag: String, args: Vector[Token]): Unit =
      val specialUse = has("SPECIAL-USE")
      mailboxes.foreach { m =>
        val children = mailboxes.exists(o => o.name.startsWith(m.name + "/"))
        val attrs    = Vector(if children then "\\HasChildren" else "\\HasNoChildren") ++ (if specialUse then m.specialUse.toVector else Vector.empty)
        send(s"* LIST (${attrs.mkString(" ")}) \"/\" ${quote(m.name)}")
      }
      send(s"$tag OK LIST completed")

    private def select(tag: String, readOnly: Boolean, args: Vector[Token]): Unit =
      val name = args.headOption.map(_.text).getOrElse("")
      mailboxes.find(m => m.name == name || (upper(name) == "INBOX" && upper(m.name) == "INBOX")) match
        case None => send(s"$tag NO [NONEXISTENT] no such mailbox")
        case Some(m) =>
          selected = Some(m -> readOnly)
          reported = (m.messages.size, m.highestModSeq)
          send("* FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)")
          send(s"* ${m.messages.size} EXISTS")
          send(s"* OK [UIDVALIDITY ${m.uidValidity}] UIDs valid")
          send(s"* OK [UIDNEXT ${m.uidNext}] next UID")
          if has("CONDSTORE") then send(s"* OK [HIGHESTMODSEQ ${m.highestModSeq}] modification sequences")
          send(s"$tag OK [${if readOnly then "READ-ONLY" else "READ-WRITE"}] ${if readOnly then "EXAMINE" else "SELECT"} completed")

    private def current(tag: String): Option[Mailbox] =
      if selected.isEmpty then send(s"$tag BAD no mailbox selected")
      selected.map(_._1)

    private def fetch(tag: String, args: Vector[Token]): Unit = current(tag).foreach { m =>
      val set      = uidSet(args(0).text, m)
      val items    = args(1) match
        case Token.Group(vs) => vs.map(_.text)
        case other           => Vector(other.text)
      val modifiers = args.lift(2).collect { case Token.Group(vs) => vs.map(_.text) }.getOrElse(Vector.empty)
      val since     = modifiers.indexWhere(upper(_) == "CHANGEDSINCE") match
        case -1 => None
        case i  => modifiers.lift(i + 1).map(_.toLong)
      val vanishedAsked = modifiers.exists(upper(_) == "VANISHED")
      if vanishedAsked && !qresync then send(s"$tag BAD VANISHED without QRESYNC enabled")
      else fetchItems(tag, m, set, items, since, vanishedAsked)
    }

    private def fetchItems(tag: String, m: Mailbox, set: Long => Boolean, items: Vector[String], since: Option[Long], vanishedAsked: Boolean): Unit =
      if vanishedAsked then
        val gone = m.vanished.collect { case (uid, mod) if set(uid) && since.forall(mod > _) => uid }
        if gone.nonEmpty then send(s"* VANISHED (EARLIER) ${ranges(gone.toVector.sorted)}")
      m.messages.zipWithIndex.foreach { (msg, i) =>
        if set(msg.uid) && since.forall(msg.modSeq > _) then
          val out = java.io.ByteArrayOutputStream()
          def text(s: String): Unit = out.write(s.getBytes(UTF_8))
          text(s"* ${i + 1} FETCH (UID ${msg.uid}")
          items.foreach { item => upper(item) match
            case "UID" => ()
            case "FLAGS" => text(s" FLAGS (${msg.flags.toVector.sorted.mkString(" ")})")
            case "MODSEQ" => text(s" MODSEQ (${msg.modSeq})")
            case "RFC822.SIZE" => text(s" RFC822.SIZE ${msg.bytes.length}")
            case "INTERNALDATE" => text(s" INTERNALDATE \"${msg.internalDate}\"")
            case "EMAILID" => text(s" EMAILID (${msg.emailId})")
            case "THREADID" => text(s" THREADID (${msg.threadId})")
            case "ENVELOPE" => text(" ENVELOPE "); text(envelope(msg.mime))
            case "BODYSTRUCTURE" => text(" BODYSTRUCTURE "); text(structure(msg.mime, top = true))
            case section if section.startsWith("BODY.PEEK[") || section.startsWith("BODY[") =>
              val spec  = section.substring(section.indexOf('[') + 1, section.lastIndexOf(']'))
              val bytes = sectionBytes(msg, spec)
              text(s" BODY[$spec] {${bytes.length}}\r\n")
              out.write(bytes)
            case other => throw IllegalArgumentException(s"fetch item $other")
          }
          if since.isDefined && !items.exists(upper(_) == "MODSEQ") then text(s" MODSEQ (${msg.modSeq})")
          text(")\r\n")
          sendBytes(out.toByteArray)
      }
      send(s"$tag OK UID FETCH completed")

    private def search(tag: String, args: Vector[Token]): Unit = current(tag).foreach { m =>
      var rest    = args
      var esearch = false
      if rest.headOption.exists(a => upper(a.text) == "RETURN") then
        esearch = true
        rest = rest.drop(2)
      if rest.headOption.exists(a => upper(a.text) == "CHARSET") then rest = rest.drop(2)
      val set = rest match
        case Vector(Token.Atom(a), Token.Atom(s)) if upper(a) == "UID" => uidSet(s, m)
        case Vector(Token.Atom(a)) if upper(a) == "ALL"                => (_: Long) => true
        case Vector(Token.Atom(a), t) if upper(a) == "TEXT" =>
          // Header and body, without regard to case (RFC 3501 6.4.4), over the decoded text of every part.
          val wanted = t.text.toLowerCase(java.util.Locale.ROOT)
          (uid: Long) => m.messages.find(_.uid == uid).exists(msg => searchable(msg).contains(wanted))
        case other => throw IllegalArgumentException(s"search criteria ${other.map(show).mkString(" ")}")
      val found = m.uids.filter(set)
      if esearch then send(s"* ESEARCH (TAG \"$tag\") UID${if found.isEmpty then "" else " ALL " + ranges(found)}")
      else send(("* SEARCH" +: found.map(_.toString)).mkString(" "))
      send(s"$tag OK UID SEARCH completed")
    }

    private def searchable(msg: Message): String =
      val raw   = String(msg.bytes, UTF_8)
      val texts = msg.mime.walk.filter(p => p.contentType.isText).map(_.text).mkString(" ")
      val heads = msg.mime.headers.fields.map(f => msg.mime.headers.text(f.name).getOrElse("")).mkString(" ")
      (raw + " " + heads + " " + texts).toLowerCase(java.util.Locale.ROOT)

    // --- Changing (RFC 3501 6.4.6 to 6.4.8, RFC 4315 UIDPLUS, RFC 6851 MOVE) ----------------------------------

    private def writable(tag: String): Option[Mailbox] =
      current(tag).flatMap { m =>
        if selected.exists(_._2) then
          send(s"$tag NO [READ-ONLY] mailbox is read-only")
          None
        else Some(m)
      }

    private def store(tag: String, args: Vector[Token]): Unit = writable(tag).foreach { m =>
      val set    = uidSet(args(0).text, m)
      val op     = upper(args(1).text)
      val silent = op.endsWith(".SILENT")
      val flags  = args(2) match
        case Token.Group(vs) => vs.map(_.text).toSet
        case other           => Set(other.text)
      m.messages.zipWithIndex.foreach { (msg, i) =>
        if set(msg.uid) then
          val next =
            if op.startsWith("+") then msg.flags ++ flags
            else if op.startsWith("-") then msg.flags -- flags
            else flags
          if next != msg.flags then
            m.highestModSeq += 1
            msg.flags = next
            msg.modSeq = m.highestModSeq
          if !silent then send(s"* ${i + 1} FETCH (UID ${msg.uid} FLAGS (${msg.flags.toVector.sorted.mkString(" ")}))")
      }
      if !silent then reported = (m.messages.size, m.highestModSeq)
      send(s"$tag OK STORE completed")
    }

    private def copy(tag: String, args: Vector[Token], move: Boolean): Unit =
      (if move then writable(tag) else current(tag)).foreach { m =>
        val set = uidSet(args(0).text, m)
        named(args(1).text) match
          case None => send(s"$tag NO [TRYCREATE] no such mailbox")
          case Some(target) =>
            val chosen = m.messages.filter(msg => set(msg.uid)).toVector
            val copied = chosen.map { msg =>
              target.highestModSeq += 1
              val c = Message(target.uidNext, msg.bytes, msg.flags, target.highestModSeq, msg.internalDate, msg.emailId, msg.threadId)
              target.messages += c
              target.uidNext += 1
              c.uid
            }
            val code =
              if has("UIDPLUS") && chosen.nonEmpty then
                s"[COPYUID ${target.uidValidity} ${ranges(chosen.map(_.uid))} ${ranges(copied)}] "
              else ""
            if move then
              if code.nonEmpty then send(s"* OK $code moved")
              remove(m, chosen.map(_.uid))
              send(s"$tag OK MOVE completed")
            else send(s"$tag OK ${code}COPY completed")
      }

    private def expunge(tag: String, m: Mailbox, within: Option[Long => Boolean]): Unit =
      if selected.exists(_._2) then send(s"$tag NO [READ-ONLY] mailbox is read-only")
      else
        val gone = m.messages.filter(msg => msg.flags.exists(f => upper(f) == "\\DELETED") && within.forall(_(msg.uid)))
        remove(m, gone.map(_.uid).toVector)
        send(s"$tag OK EXPUNGE completed")

    /** Removes messages and tells this connection: VANISHED with QRESYNC, else EXPUNGE from the highest number down. */
    private def remove(m: Mailbox, uids: Vector[Long]): Unit =
      if uids.nonEmpty then
        val gone = uids.toSet
        if qresync then send(s"* VANISHED ${ranges(uids.sorted)}")
        else
          m.messages.zipWithIndex.filter((msg, _) => gone(msg.uid)).map(_._2).sortBy(-_).foreach(i => send(s"* ${i + 1} EXPUNGE"))
        uids.foreach { uid =>
          val i = m.messages.indexWhere(_.uid == uid)
          if i >= 0 then
            m.highestModSeq += 1
            m.messages.remove(i)
            m.vanished += uid -> m.highestModSeq
        }
        reported = (m.messages.size, m.highestModSeq)

    private def named(name: String): Option[Mailbox] =
      mailboxes.find(m => m.name == name || (upper(name) == "INBOX" && upper(m.name) == "INBOX"))

    /** A UID set (RFC 3501 9, `sequence-set`). `n:*` with n above the largest UID still holds the largest (6.4.8). */
    private def uidSet(s: String, m: Mailbox): Long => Boolean =
      val max   = m.messages.lastOption.map(_.uid).getOrElse(0L)
      val parts = splitOn(s, ',').map { p =>
        def value(v: String) = if v == "*" then max else v.toLong
        p.indexOf(':') match
          case -1 => val v = value(p); (v, v)
          case k  =>
            val a = value(p.substring(0, k)); val b = value(p.substring(k + 1))
            (math.min(a, b), math.max(a, b))
      }
      uid => parts.exists((a, b) => uid >= a && uid <= b)

    // --- Describing messages ------------------------------------------------------------------------------------

    private def sectionBytes(msg: Message, spec: String): Array[Byte] =
      val upperSpec = upper(spec)
      if spec.isEmpty then msg.bytes
      else if upperSpec.startsWith("HEADER.FIELDS") then
        val wanted = splitOn(upperSpec.substring(upperSpec.indexOf('(') + 1, upperSpec.indexOf(')')).trim, ' ').toSet
        val fields = msg.mime.headers.fields.filter(f => wanted.contains(upper(f.name)))
        fields.map(f => (f.name + ":").getBytes(UTF_8) ++ f.raw ++ "\r\n".getBytes(UTF_8)).foldLeft(Array.emptyByteArray)(_ ++ _) ++ "\r\n".getBytes(UTF_8)
      else if upperSpec == "HEADER" then
        val end = indexOf(msg.bytes, "\r\n\r\n".getBytes(ISO_8859_1))
        if end < 0 then msg.bytes else java.util.Arrays.copyOfRange(msg.bytes, 0, end + 4)
      else if upperSpec == "TEXT" then
        val end = indexOf(msg.bytes, "\r\n\r\n".getBytes(ISO_8859_1))
        if end < 0 then Array.emptyByteArray else java.util.Arrays.copyOfRange(msg.bytes, end + 4, msg.bytes.length)
      else part(msg.mime, spec).map(_.rawBody).getOrElse(Array.emptyByteArray)

    /** A part by its IMAP number (RFC 3501 6.4.5): a single-part message has only part 1. */
    private def part(root: MimePart, path: String): Option[MimePart] =
      val numbers = splitOn(path, '.').map(_.toInt)
      numbers.foldLeft(Option(root)) { (at, n) =>
        at.flatMap { p =>
          val inner = p.message.getOrElse(p)
          if inner.children.nonEmpty then inner.children.lift(n - 1)
          else if n == 1 then Some(inner)
          else None
        }
      }

    private def envelope(p: MimePart): String =
      val h = p.headers
      def str(name: String) = h.raw(name).map(v => quote(v.trim)).getOrElse("NIL")
      def addresses(name: String): String =
        val all = h.addresses(name)
        if all.isEmpty then "NIL"
        else all.map(a => s"(${a.name.map(quote).getOrElse("NIL")} NIL ${quote(a.local)} ${quote(a.domain)})").mkString("(", "", ")")
      val from   = addresses("From")
      def orFrom(name: String) = if h.raw(name).isDefined then addresses(name) else from
      Vector(str("Date"), str("Subject"), from, orFrom("Sender"), orFrom("Reply-To"), addresses("To"), addresses("Cc"),
        addresses("Bcc"), str("In-Reply-To"), str("Message-ID")).mkString("(", " ", ")")

    private def structure(p: MimePart, top: Boolean): String =
      val ct = p.contentType
      def params(m: Map[String, String]) = if m.isEmpty then "NIL" else m.toVector.sorted.map((k, v) => s"${quote(k)} ${quote(v)}").mkString("(", " ", ")")
      val disposition = p.disposition.map(d => s"(${quote(d.kind)} ${params(d.params)})").getOrElse("NIL")
      if p.children.nonEmpty then
        s"(${p.children.map(structure(_, top = false)).mkString} ${quote(upper(ct.sub))} ${params(ct.params)} $disposition NIL NIL)"
      else
        val body  = p.rawBody
        val lines = body.count(_ == '\n')
        val id    = p.headers.raw("Content-ID").map(v => quote(v.trim)).getOrElse("NIL")
        val enc   = quote(upper(p.transferEncoding))
        val base  = s"${quote(upper(ct.primary))} ${quote(upper(ct.sub))} ${params(ct.params)} $id NIL $enc ${body.length}"
        val extra =
          if ct.isText then s" $lines"
          else p.message match
            case Some(inner) => s" ${envelope(inner)} ${structure(inner, top = false)} $lines"
            case None        => ""
        s"($base$extra NIL $disposition NIL NIL)"

    private def quote(s: String): String =
      if s.exists(c => c == '\r' || c == '\n' || c > 127) then
        val bytes = s.getBytes(UTF_8)
        s"{${bytes.length}}\r\n$s"
      else "\"" + s.flatMap(c => if c == '"' || c == '\\' then "\\" + c else c.toString) + "\""

  private def ranges(uids: Vector[Long]): String =
    val out = Vector.newBuilder[String]
    var i   = 0
    while i < uids.length do
      var j = i
      while j + 1 < uids.length && uids(j + 1) == uids(j) + 1 do j += 1
      out += (if j == i then uids(i).toString else s"${uids(i)}:${uids(j)}")
      i = j + 1
    out.result().mkString(",")

  private def upper(s: String): String = s.map(c => if c >= 'a' && c <= 'z' then (c - 32).toChar else c)

  /** Splits at a character, by hand: `split` takes a regular expression (5.3). */
  private def splitOn(s: String, c: Char): Vector[String] =
    val out  = Vector.newBuilder[String]
    var from = 0
    var at   = s.indexOf(c)
    while at >= 0 do
      out += s.substring(from, at)
      from = at + 1
      at = s.indexOf(c, from)
    out += s.substring(from)
    out.result()

  private def indexOf(b: Array[Byte], what: Array[Byte]): Int =
    var i = 0
    while i + what.length <= b.length do
      var j = 0
      while j < what.length && b(i + j) == what(j) do j += 1
      if j == what.length then return i
      i += 1
    -1

  private def fail(detail: String): Nothing = MailException.raise(MailError.ProtocolViolation("memory server: " + detail))

object MemoryImapServer:
  /** A modern server: Dovecot's set without COMPRESS and NOTIFY. */
  val Full: Set[String] = Set("IMAP4rev1", "LITERAL+", "SASL-IR", "ID", "ENABLE", "IDLE", "NAMESPACE", "UIDPLUS", "MOVE",
    "SPECIAL-USE", "LIST-EXTENDED", "CONDSTORE", "QRESYNC", "ESEARCH", "OBJECTID", "AUTH=PLAIN")

  /** Only CONDSTORE (10.3, second row). */
  val CondStore: Set[String] = Full -- Set("QRESYNC", "OBJECTID")

  /** Neither CONDSTORE nor QRESYNC nor ESEARCH (10.3, third row). */
  val Plain: Set[String] = Full -- Set("QRESYNC", "CONDSTORE", "ESEARCH", "OBJECTID", "SPECIAL-USE", "LIST-EXTENDED")
