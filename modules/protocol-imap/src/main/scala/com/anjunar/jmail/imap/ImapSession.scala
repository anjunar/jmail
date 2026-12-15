package com.anjunar.jmail.imap

import com.anjunar.jmail.domain.{Cancel, MailError, MailException}
import com.anjunar.jmail.spi.{TlsInfo, Transport}
import ImapResponse.*
import ImapValue.*

/** The result of one command: the untagged responses it caused and its tagged completion. */
final case class Completion(untagged: Vector[ImapResponse], tagged: Tagged):
  def ok: Boolean = tagged.status == Status.Ok

  def data(name: String): Vector[Data] = untagged.collect { case d: Data if d.name == name => d }

/** A mailbox in a LIST response (RFC 3501 7.2.2, RFC 6154 for the roles). */
final case class ListEntry(attributes: Set[String], delimiter: Option[Char], encodedName: String):
  def name: String = MailboxName.decode(encodedName)

/** What SELECT or EXAMINE reports (RFC 3501 6.3.1, RFC 7162 for HIGHESTMODSEQ). */
final case class Selected(
    exists: Long,
    uidValidity: Option[Long],
    uidNext: Option[Long],
    highestModSeq: Option[Long],
    flags: Vector[String],
    readOnly: Boolean)

/** What COPYUID says (RFC 4315 3): the UID validity of the target and the new UID of each copied one. */
final case class CopyUid(uidValidity: Long, mapping: Map[Long, Long])

object CopyUid:
  /** From the tagged completion (COPY) or an untagged OK (MOVE). */
  def of(c: Completion): Option[CopyUid] =
    val codes = c.tagged.code.toVector ++ c.untagged.collect { case UntaggedStatus(Status.Ok, Some(code), _) => code }
    codes.find(code => Ascii.upper(code.name) == "COPYUID").flatMap { code =>
      code.values.map(_.text) match
        case Vector(Some(validity), Some(source), Some(target)) =>
          val from = sequence(source)
          val to   = sequence(target)
          if from.size != to.size || validity.toLongOption.isEmpty then None
          else Some(CopyUid(validity.toLong, from.zip(to).toMap))
        case _ => None
    }

  /** A UID set as the server wrote it, in its order: `4,2:3` gives 4, 2, 3 (RFC 4315: the sets correspond in order). */
  private def sequence(s: String): Vector[Long] =
    FolderRoles.splitOn(s, ',').flatMap { part =>
      part.indexOf(':') match
        case -1 => part.toLongOption.toVector
        case k =>
          (part.substring(0, k).toLongOption, part.substring(k + 1).toLongOption) match
            case (Some(a), Some(b)) => if a <= b then (a to b).toVector else (b to a).reverse.toVector
            case _                  => Vector.empty
    }

/** One FETCH response: its sequence number and its items by upper-case name. */
final case class FetchItem(sequence: Long, items: Map[String, ImapValue]):
  def uid: Option[Long] = items.get("UID").collect { case Number(n) => n }
  def flags: Vector[String] = items.get("FLAGS").collect { case ListV(vs) => vs.flatMap(_.text) }.getOrElse(Vector.empty)
  def size: Option[Long] = items.get("RFC822.SIZE").collect { case Number(n) => n }
  def envelope: Option[Envelope] = items.get("ENVELOPE").flatMap(Envelope.from)

/** The ENVELOPE structure (RFC 3501 7.4.2). Strings stay raw: decoding encoded words is the work of jmail-mime. */
final case class Envelope(
    date: Option[String],
    subject: Option[String],
    from: Vector[EnvelopeAddress],
    to: Vector[EnvelopeAddress],
    cc: Vector[EnvelopeAddress],
    inReplyTo: Option[String],
    messageId: Option[String])

final case class EnvelopeAddress(name: Option[String], mailbox: Option[String], host: Option[String])

object Envelope:
  def from(value: ImapValue): Option[Envelope] = value match
    case ListV(v) if v.size >= 10 =>
      def s(i: Int) = v(i) match
        case ImapValue.NilV => None
        case other         => other.text
      def addresses(i: Int) = v(i) match
        case ListV(as) => as.collect { case ListV(a) if a.size >= 4 =>
          def f(k: Int) = if a(k) == ImapValue.NilV then None else a(k).text
          EnvelopeAddress(f(0), f(2), f(3))
        }
        case _ => Vector.empty
      Some(Envelope(s(0), s(1), addresses(2), addresses(5), addresses(6), s(8), s(9)))
    case _ => None

/** Something that watches the protocol: every line the client sends (passwords masked) and every response. */
trait ProtocolTrace:
  def sent(line: String): Unit
  def received(response: ImapResponse): Unit

object ProtocolTrace:
  val none: ProtocolTrace = new ProtocolTrace:
    def sent(line: String): Unit                = ()
    def received(response: ImapResponse): Unit = ()

/** A connection to an IMAP server: a state machine over a blocking [[Transport]] (ARCHITECTURE.md 8.3). One thread at
  * a time. It knows the protocol, not the account: which commands to run is the backend's business.
  */
final class ImapSession private (transport: Transport, limits: ImapLimits, trace: ProtocolTrace):
  private val framer                = ResponseFramer(limits)
  private val readBuffer            = new Array[Byte](16384)
  private var queue                 = Vector.empty[Array[Byte]]
  private var tagCounter            = 0
  private var caps: Set[String]     = Set.empty
  private var greetingResponse: ImapResponse = null

  def capabilities: Set[String]             = caps
  def has(capability: String): Boolean      = caps.contains(Ascii.upper(capability))
  def greeting: ImapResponse                = greetingResponse
  def tls: Option[TlsInfo]                  = transport.tls

  private def open(cancel: Cancel): Unit =
    greetingResponse = next(cancel)
    greetingResponse match
      case UntaggedStatus(Status.Ok | Status.PreAuth, code, _) => code.foreach(learn)
      case UntaggedStatus(Status.Bye, _, text) => MailException.raise(MailError.Rejected(text))
      case other => MailException.raise(MailError.ProtocolViolation(s"greeting expected, got $other"))

  /** Runs a command to its tagged completion. Synchronizing literals wait for the server's continuation. */
  def execute(name: String, args: Seq[Arg] = Nil, cancel: Cancel = Cancel.none, sensitive: Boolean = false): Completion =
    cancel.check()
    tagCounter += 1
    val tag    = f"A$tagCounter%04d"
    val pieces = CommandEncoder.encode(tag, name, args, literalPlus = has("LITERAL+"))
    trace.sent(if sensitive then s"$tag $name <hidden>" else describe(pieces))
    val untagged = Vector.newBuilder[ImapResponse]
    var done: Tagged = null // set early if the server refuses a synchronizing literal
    val parts        = pieces.iterator
    while done == null && parts.hasNext do
      parts.next() match
        case Piece.Line(bytes) =>
          transport.write(bytes, 0, bytes.length)
        case Piece.Literal(bytes, synchronizing) =>
          var waiting = synchronizing
          if waiting then transport.flush()
          while waiting do
            next(cancel) match
              case Continuation(_)            => waiting = false
              case t: Tagged if t.tag == tag => done = t; waiting = false
              case other                      => untagged += other
          if done == null then transport.write(bytes, 0, bytes.length)
    transport.flush()
    while done == null do
      next(cancel) match
        case t: Tagged if t.tag == tag => done = t
        case t: Tagged => MailException.raise(MailError.ProtocolViolation(s"completion for unknown tag ${t.tag}"))
        case UntaggedStatus(Status.Bye, _, text) if name != "LOGOUT" =>
          MailException.raise(MailError.Unreachable(s"server closed the connection: $text"))
        case other => untagged += other
    done.code.foreach(learn)
    untagged.result().foreach {
      case Data(None, "CAPABILITY", vs) => caps = vs.flatMap(_.text).map(Ascii.upper).toSet
      case _ =>
    }
    Completion(untagged.result(), done)

  /** Runs a command and turns NO and BAD into the error kinds of the domain. */
  def require(name: String, args: Seq[Arg] = Nil, cancel: Cancel = Cancel.none, sensitive: Boolean = false): Completion =
    val c = execute(name, args, cancel, sensitive)
    c.tagged.status match
      case Status.Ok => c
      case _ =>
        val text = c.tagged.text
        c.tagged.code.map(_.name) match
          case Some("AUTHENTICATIONFAILED" | "AUTHORIZATIONFAILED") => MailException.raise(MailError.AuthenticationFailed(text))
          case Some("EXPIRED")                                     => MailException.raise(MailError.AccessExpired(text))
          case Some("OVERQUOTA")                                   => MailException.raise(MailError.QuotaExceeded(text))
          case Some("NONEXISTENT")                                 => MailException.raise(MailError.FolderNotFound(text))
          case _ if name == "LOGIN" || name == "AUTHENTICATE"      => MailException.raise(MailError.AuthenticationFailed(text))
          case _                                                   => MailException.raise(MailError.Rejected(text))

  // --- Commands of the first stage: reading (ARCHITECTURE.md 8.2, "erst lesen") -----------------------------------

  def capability(cancel: Cancel = Cancel.none): Set[String] =
    require("CAPABILITY", cancel = cancel)
    caps

  /** STARTTLS (RFC 3501 6.2.1): upgrades the connection; capabilities from before do not count afterwards. Bytes the
    * server sent after the completion would be an injection attack (CVE-2011-0411 class), so they end the session.
    */
  def startTls(cancel: Cancel = Cancel.none): TlsInfo =
    require("STARTTLS", cancel = cancel)
    if queue.nonEmpty || framer.pending then
      MailException.raise(MailError.ProtocolViolation("data after the STARTTLS completion"))
    val info = transport.startTls()
    caps = Set.empty
    capability(cancel)
    info

  def login(user: String, password: String, cancel: Cancel = Cancel.none): Unit =
    if has("LOGINDISABLED") then MailException.raise(MailError.Unsupported("LOGIN (the server announced LOGINDISABLED)"))
    require("LOGIN", Seq(Arg.Text(user), Arg.Text(password)), cancel, sensitive = true)
    if caps.isEmpty || !caps.contains("IMAP4REV1") && !caps.contains("IMAP4REV2") then capability(cancel)

  def list(reference: String = "", pattern: String = "*", cancel: Cancel = Cancel.none): Vector[ListEntry] =
    listEntries(require("LIST", Seq(Arg.Text(reference), Arg.Text(pattern)), cancel))

  private def listEntries(c: Completion): Vector[ListEntry] =
    c.data("LIST").flatMap { d =>
      d.values match
        case Vector(ListV(attrs), delim, mailbox, _*) =>
          val delimiter = delim match
            case s: Str if s.bytes.length == 1 => Some(s.bytes(0).toChar)
            case _                             => None
          mailbox.text.map(n => ListEntry(attrs.flatMap(_.text).toSet, delimiter, n))
        case _ => None
    }

  def select(mailbox: String, readOnly: Boolean = true, cancel: Cancel = Cancel.none): Selected =
    selected(require(if readOnly then "EXAMINE" else "SELECT", Seq(Arg.Text(MailboxName.encode(mailbox))), cancel))

  private def selected(c: Completion): Selected =
    var exists                    = 0L
    var uidValidity: Option[Long] = None
    var uidNext: Option[Long]     = None
    var modSeq: Option[Long]      = None
    var flags                     = Vector.empty[String]
    def number(code: ResponseCode) = code.values.headOption.collect { case Number(n) => n }
    c.untagged.foreach {
      case Data(Some(n), "EXISTS", _)           => exists = n
      case Data(None, "FLAGS", Vector(ListV(f))) => flags = f.flatMap(_.text)
      case UntaggedStatus(Status.Ok, Some(code), _) =>
        code.name match
          case "UIDVALIDITY"   => uidValidity = number(code)
          case "UIDNEXT"       => uidNext = number(code)
          case "HIGHESTMODSEQ" => modSeq = number(code)
          case _               =>
      case _ =>
    }
    val ro = c.tagged.code.exists(_.name == "READ-ONLY")
    Selected(exists, uidValidity, uidNext, modSeq, flags, ro)

  /** UID FETCH of a set (`1:*`, `100:200`) with the given items (`UID FLAGS RFC822.SIZE ENVELOPE`). */
  def uidFetch(set: String, items: String, cancel: Cancel = Cancel.none): Vector[FetchItem] =
    val c = require("UID FETCH", Seq(Arg.Raw(set), Arg.Raw(s"($items)")), cancel)
    fetchItems(c)

  def fetch(set: String, items: String, cancel: Cancel = Cancel.none): Vector[FetchItem] =
    val c = require("FETCH", Seq(Arg.Raw(set), Arg.Raw(s"($items)")), cancel)
    fetchItems(c)

  // --- Commands of the backend (8.4) -----------------------------------------------------------------------------

  /** AUTHENTICATE (RFC 3501 6.2.2) with the initial response in the command where the server allows it (SASL-IR,
    * RFC 4959). Challenges and responses are Base64 lines; `respond` answers each challenge, `success` sees the data
    * of the tagged OK.
    */
  def authenticate(
      mechanism: String,
      initial: Option[Array[Byte]],
      respond: Array[Byte] => Array[Byte],
      success: Array[Byte] => Unit = _ => (),
      cancel: Cancel = Cancel.none): Unit =
    cancel.check()
    tagCounter += 1
    val tag     = f"A$tagCounter%04d"
    val b64     = java.util.Base64.getEncoder
    val inlined = initial.filter(_ => has("SASL-IR"))
    val line    = inlined match
      case Some(bytes) => s"$tag AUTHENTICATE $mechanism ${if bytes.isEmpty then "=" else b64.encodeToString(bytes)}"
      case None        => s"$tag AUTHENTICATE $mechanism"
    trace.sent(s"$tag AUTHENTICATE $mechanism <hidden>")
    writeLine(line)
    var pendingInitial = if inlined.isDefined then None else initial
    var done: Tagged   = null
    val untagged       = Vector.newBuilder[ImapResponse]
    while done == null do
      next(cancel) match
        case Continuation(text) =>
          val answer = pendingInitial match
            case Some(bytes) =>
              pendingInitial = None
              bytes
            case None =>
              val challenge =
                try java.util.Base64.getDecoder.decode(text.trim)
                catch case _: IllegalArgumentException => MailException.raise(MailError.ProtocolViolation("challenge is not Base64"))
              respond(challenge)
          trace.sent("<sasl response>")
          writeLine(b64.encodeToString(answer))
        case t: Tagged if t.tag == tag => done = t
        case other                     => untagged += other
    done.code.foreach(learn)
    val c = Completion(untagged.result(), done)
    if !c.ok then
      if done.code.exists(_.name == "EXPIRED") then MailException.raise(MailError.AccessExpired(done.text))
      MailException.raise(MailError.AuthenticationFailed(done.text))
    if caps.isEmpty || !caps.contains("IMAP4REV1") && !caps.contains("IMAP4REV2") then capability(cancel)

  /** ENABLE (RFC 5161); the extensions the server enabled. */
  def enable(extensions: Seq[String], cancel: Cancel = Cancel.none): Set[String] =
    val c = require("ENABLE", extensions.map(Arg.Raw(_)), cancel)
    c.data("ENABLED").flatMap(_.values.flatMap(_.text)).map(Ascii.upper).toSet

  /** LIST with RETURN (SPECIAL-USE) where the server has LIST-EXTENDED and SPECIAL-USE (RFC 5258, RFC 6154). */
  def listAll(cancel: Cancel = Cancel.none): Vector[ListEntry] =
    val args =
      if has("LIST-EXTENDED") && has("SPECIAL-USE") then Seq(Arg.Text(""), Arg.Text("*"), Arg.Raw("RETURN (SPECIAL-USE)"))
      else Seq(Arg.Text(""), Arg.Text("*"))
    listEntries(require("LIST", args, cancel))

  /** EXAMINE or SELECT of a mailbox by its name on the wire (modified UTF-7 already applied); `(CONDSTORE)` asks for
    * HIGHESTMODSEQ where the server has CONDSTORE (RFC 7162 3.1.8).
    */
  def open(encodedName: String, readOnly: Boolean, cancel: Cancel = Cancel.none): Selected =
    val args = Seq(Arg.Text(encodedName)) ++ (if has("CONDSTORE") then Seq(Arg.Raw("(CONDSTORE)")) else Nil)
    selected(require(if readOnly then "EXAMINE" else "SELECT", args, cancel))

  /** UID FETCH with modifiers (`CHANGEDSINCE 7 VANISHED`, RFC 7162); the items and the UIDs a VANISHED reported. */
  def uidFetchChanged(set: String, items: String, modifiers: String, cancel: Cancel = Cancel.none): (Vector[FetchItem], Vector[Long]) =
    val args = Seq(Arg.Raw(set), Arg.Raw(s"($items)")) ++ (if modifiers.isEmpty then Nil else Seq(Arg.Raw(s"($modifiers)")))
    val c    = require("UID FETCH", args, cancel)
    val vanished = c.data("VANISHED").flatMap { d =>
      d.values.lastOption.flatMap(_.text).toVector.flatMap(UidSet.parse(_).toVector)
    }
    (fetchItems(c), vanished)

  /** UID SEARCH; with ESEARCH (RFC 4731) the result comes as compact ranges. */
  def uidSearch(criteria: String, cancel: Cancel = Cancel.none): UidSet = uidSearchArgs(Seq(Arg.Raw(criteria)), cancel)

  /** Messages whose header or body contains `text` (RFC 3501 6.4.4 TEXT); UTF-8 is named only where it is needed. */
  def uidSearchText(text: String, cancel: Cancel = Cancel.none): UidSet =
    val charset = if text.forall(_ < 128) then Nil else Seq(Arg.Raw("CHARSET UTF-8"))
    uidSearchArgs(charset ++ Seq(Arg.Raw("TEXT"), Arg.Text(text)), cancel)

  private def uidSearchArgs(criteria: Seq[Arg], cancel: Cancel): UidSet =
    if has("ESEARCH") then
      val c = require("UID SEARCH", Arg.Raw("RETURN (ALL)") +: criteria, cancel)
      c.data("ESEARCH").foldLeft(UidSet.empty) { (acc, d) =>
        val i = d.values.indexWhere(_.text.exists(t => Ascii.upper(t) == "ALL"))
        if i < 0 then acc else acc ++ d.values.lift(i + 1).flatMap(_.text).map(UidSet.parse).getOrElse(UidSet.empty)
      }
    else
      val c = require("UID SEARCH", criteria, cancel)
      UidSet.of(c.data("SEARCH").flatMap(_.values.collect { case Number(n) => n }))

  // --- Commands of the second stage: changing (8.2) ---------------------------------------------------------------

  /** UID STORE with `.SILENT` (RFC 3501 6.4.6): `change` is `+FLAGS`, `-FLAGS` or `FLAGS`. */
  def uidStore(set: String, change: String, flags: Seq[String], cancel: Cancel = Cancel.none): Completion =
    require("UID STORE", Seq(Arg.Raw(set), Arg.Raw(change + ".SILENT"), Arg.Raw(flags.mkString("(", " ", ")"))), cancel)

  /** UID COPY to a mailbox by its name on the wire; the new UIDs where the server reports them (RFC 4315 COPYUID). */
  def uidCopy(set: String, encodedName: String, cancel: Cancel = Cancel.none): Option[CopyUid] =
    CopyUid.of(require("UID COPY", Seq(Arg.Raw(set), Arg.Text(encodedName)), cancel))

  /** UID MOVE (RFC 6851); COPYUID comes in an untagged OK before the expunges. */
  def uidMove(set: String, encodedName: String, cancel: Cancel = Cancel.none): Option[CopyUid] =
    CopyUid.of(require("UID MOVE", Seq(Arg.Raw(set), Arg.Text(encodedName)), cancel))

  /** APPEND (RFC 3501 6.3.11): the new UID where the server reports it (RFC 4315 APPENDUID). */
  def append(encodedName: String, flags: Seq[String], message: Array[Byte], cancel: Cancel = Cancel.none): Option[Long] =
    val done = require("APPEND", Seq(Arg.Text(encodedName)) ++ (if flags.isEmpty then Nil else Seq(Arg.Raw(flags.mkString("(", " ", ")")))) :+
      Arg.Bytes(message), cancel)
    done.tagged.code.filter(code => Ascii.upper(code.name) == "APPENDUID").flatMap(_.values.lift(1)).flatMap(_.text).flatMap(_.toLongOption)

  /** UID EXPUNGE (RFC 4315): removes only the given messages marked `\Deleted`. */
  def uidExpunge(set: String, cancel: Cancel = Cancel.none): Completion =
    require("UID EXPUNGE", Seq(Arg.Raw(set)), cancel)

  /** NOOP: what the server reports meanwhile (EXISTS, EXPUNGE, FETCH, VANISHED). */
  def noop(cancel: Cancel = Cancel.none): Completion = require("NOOP", cancel = cancel)

  /** One round of IDLE (RFC 2177): every untagged report of a change calls `changed`. The round ends with DONE when
    * the read times out (the caller's keep-alive, below the server's 30 minutes) and returns; while `stopped` holds,
    * it ends without DONE, as the caller closes the connection. A failure of the connection is thrown.
    */
  def idle(changed: () => Unit, stopped: () => Boolean): Unit =
    tagCounter += 1
    val tag = f"A$tagCounter%04d"
    trace.sent(s"$tag IDLE")
    writeLine(s"$tag IDLE")
    var waiting = true
    while waiting do
      next(Cancel.none) match
        case Continuation(_) => waiting = false
        case t: Tagged if t.tag == tag =>
          MailException.raise(MailError.Unsupported(s"IDLE (${t.status}: ${t.text})"))
        case other => if change(other) then changed()
    var round = true
    while round && !stopped() do
      try
        next(Cancel.none) match
          case UntaggedStatus(Status.Bye, _, text) => MailException.raise(MailError.Unreachable(s"server closed the connection: $text"))
          case t: Tagged => MailException.raise(MailError.ProtocolViolation(s"completion ${t.tag} during IDLE"))
          case other     => if change(other) then changed()
      catch
        case e: MailException if !stopped() && e.error.isInstanceOf[MailError.Timeout] => round = false
    if !stopped() then
      trace.sent("DONE")
      writeLine("DONE")
      var done = false
      while !done do
        next(Cancel.none) match
          case t: Tagged if t.tag == tag => done = true
          case other                    => if change(other) then changed()

  private def change(r: ImapResponse): Boolean = r match
    case Data(_, name, _) => name == "EXISTS" || name == "EXPUNGE" || name == "FETCH" || name == "VANISHED" || name == "RECENT"
    case _                => false

  def logout(): Unit =
    try execute("LOGOUT")
    catch case _: MailException => ()
    finally transport.close()

  def close(): Unit = transport.close()

  // --- Reading ---------------------------------------------------------------------------------------------------

  private def fetchItems(c: Completion): Vector[FetchItem] =
    c.data("FETCH").map { d =>
      val pairs = d.values match
        case Vector(ListV(vs)) => vs
        case other             => other
      val map = pairs.grouped(2).collect { case Vector(k, v) => Ascii.upper(k.text.getOrElse("")) -> v }.toMap
      FetchItem(d.number.getOrElse(0L), map)
    }

  private def learn(code: ResponseCode): Unit =
    if code.name == "CAPABILITY" then caps = code.values.flatMap(_.text).map(Ascii.upper).toSet

  private def next(cancel: Cancel): ImapResponse =
    while queue.isEmpty do
      cancel.check()
      val n =
        try transport.read(readBuffer, 0, readBuffer.length)
        catch case e: MailException => throw e
      if n < 0 then MailException.raise(MailError.Unreachable("the server closed the connection"))
      queue = framer.feed(readBuffer, 0, n)
    val frame = queue.head
    queue = queue.tail
    val response = ResponseParser.parse(frame, limits)
    trace.received(response)
    response

  private def writeLine(line: String): Unit =
    val bytes = (line + "\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII)
    transport.write(bytes, 0, bytes.length)
    transport.flush()

  private def describe(pieces: Vector[Piece]): String =
    pieces.map {
      case Piece.Line(bytes)        => String(bytes, java.nio.charset.StandardCharsets.UTF_8).stripSuffix("\r\n")
      case Piece.Literal(bytes, _)  => s"<${bytes.length} bytes>"
    }.mkString

object ImapSession:
  /** Reads the greeting of a freshly opened transport. With implicit TLS the transport is already encrypted. */
  def open(
      transport: Transport,
      limits: ImapLimits = ImapLimits.default,
      trace: ProtocolTrace = ProtocolTrace.none,
      cancel: Cancel = Cancel.none): ImapSession =
    val session = ImapSession(transport, limits, trace)
    try session.open(cancel)
    catch
      case e: Throwable =>
        transport.close()
        throw e
    session
