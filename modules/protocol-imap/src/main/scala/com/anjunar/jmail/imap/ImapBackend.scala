package com.anjunar.jmail.imap

import com.anjunar.jmail.domain.*
import com.anjunar.jmail.mime.{HeaderText, MailDate, MimeCharsets, MimeParser}
import com.anjunar.jmail.sasl.{Sasl, SaslMechanism}
import com.anjunar.jmail.spi.*
import com.anjunar.jmail.spi.CharsetLabels.lower
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.Instance

import ImapValue.*

/** What an IMAP backend is built with besides the account. */
final case class ImapSettings(
    limits: ImapLimits = ImapLimits.default,
    timeouts: Timeouts = Timeouts.default,
    trace: ProtocolTrace = ProtocolTrace.none,
    /** Header fields fetched with the envelope (10.3): for conversations and unsubscribe links. */
    headerFields: Seq[String] = Seq("References", "List-Unsubscribe", "List-Unsubscribe-Post", "List-Id"))

/** The IMAP protocol as a bean (8.3): one per application, found over `Instance[MailBackendFactory]`. */
@ApplicationScoped
class ImapBackendFactory(connector: TransportConnector, charsets: Charsets, mechanisms: Instance[SaslMechanism]) extends MailBackendFactory:
  def protocol: String = "imap"

  def open(account: AccountConfig, credentials: CredentialSource): MailBackend =
    ImapBackend(account, credentials, connector, MimeCharsets(charsets), mechanisms.iterator.toVector, ImapSettings())

/** [[MailBackend]] on IMAP, reading (8.2: "erst lesen"). One connection, opened on first use and again after a failure
  * of the connection; one thread at a time. How changes are found depends on the server (10.3): QRESYNC reports flags
  * and expunges since a modification sequence, CONDSTORE flags only (expunges by comparing UID sets), and without
  * either the flags are read again window by window. New mail and history come in UID windows, newest first, never
  * more than `limit` per step; see [[ImapToken]].
  */
final class ImapBackend(
    account: AccountConfig,
    credentials: CredentialSource,
    connector: TransportConnector,
    cs: MimeCharsets,
    mechanisms: Seq[SaslMechanism],
    settings: ImapSettings)
    extends MailBackend:

  private var session: Option[ImapSession] = None
  private var selection: Option[(String, Selected)] = None
  private var qresync = false

  // --- Connection ----------------------------------------------------------------------------------------------

  private def connection(cancel: Cancel): ImapSession = session.getOrElse {
    val s = connect(cancel)
    session = Some(s)
    s
  }

  private def connect(cancel: Cancel): ImapSession =
    val s = handshake(settings.timeouts, cancel)
    try
      qresync = s.has("QRESYNC") && s.has("ENABLE") && s.enable(Seq("QRESYNC"), cancel).contains("QRESYNC")
      selection = None
      s
    catch
      case e: Throwable =>
        s.close()
        throw e

  /** A logged-in connection; the state of this backend stays as it is (a watch has a connection of its own). */
  private def handshake(timeouts: Timeouts, cancel: Cancel): ImapSession =
    val server    = account.incoming
    val transport = connector.connect(Endpoint(server.host, server.port), server.security, timeouts, cancel)
    val s         = ImapSession.open(transport, settings.limits, settings.trace, cancel)
    try
      if s.capabilities.isEmpty then s.capability(cancel)
      if server.security == TransportSecurity.StartTls then
        if !s.has("STARTTLS") then MailException.raise(MailError.Unsupported("STARTTLS (the server does not offer it)"))
        s.startTls(cancel)
      login(s, cancel)
      s
    catch
      case e: Throwable =>
        s.close()
        throw e

  /** The strongest mechanism both sides have (8.6); IMAP's own LOGIN only over TLS and only where the server allows. */
  private def login(s: ImapSession, cancel: Cancel): Unit =
    val credential = credentials.current(cancel)
    val encrypted  = s.tls.isDefined
    val offered    = s.capabilities.collect { case c if c.startsWith("AUTH=") => c.drop(5) }
    try
      Sasl.choose(mechanisms, offered, credential, encrypted) match
        case Some(m) =>
          val exchange = m.start(credential, account.incoming.host, account.incoming.port)
          s.authenticate(m.name, exchange.initial, exchange.respond, exchange.success, cancel)
        case None =>
          credential match
            case Credential.Password(user, password) if encrypted && !s.has("LOGINDISABLED") => s.login(user, password, cancel)
            case _ => MailException.raise(MailError.Unsupported(s"a way to log in with ${if encrypted then "this credential" else "a credential over plain text"}"))
    catch
      case e: MailException =>
        e.error match
          case MailError.AuthenticationFailed(text) => credentials.rejected(credential, text)
          case MailError.AccessExpired(text)        => credentials.rejected(credential, text)
          case _                                    =>
        throw e

  /** Runs `body`; a failure that leaves the connection in an unknown state drops it, so that the next call reconnects.
    * A refusal of the server (NO) leaves the connection as it is.
    */
  private def guarded[A](body: => A): A =
    try body
    catch
      case e: MailException =>
        e.error match
          case MailError.FolderNotFound(_) | MailError.Rejected(_) | MailError.MessageGone(_) | MailError.QuotaExceeded(_) =>
          case _ => drop()
        throw e

  /** For what only reads: a connection that was open before may be dead by now, for servers close one nobody used for
    * a while, and only the next command finds out. Then `body` runs once more, over a new connection.
    */
  private def renewed[A](body: => A): A =
    val before = session
    try guarded(body)
    catch case e: MailException if before.isDefined && ImapBackend.lost(e.error) => guarded(body)

  private def drop(): Unit =
    session.foreach(_.close())
    session = None
    selection = None

  private def select(s: ImapSession, folder: RemoteFolder, fresh: Boolean, cancel: Cancel): Selected =
    selection match
      case Some((name, sel)) if !fresh && name == folder.id => sel
      case _ =>
        val sel = s.open(folder.id, readOnly = true, cancel)
        selection = Some(folder.id -> sel)
        sel

  // --- The port ------------------------------------------------------------------------------------------------

  def capabilities: BackendCapabilities = guarded {
    val s = connection(Cancel.none)
    BackendCapabilities(
      syncStrategy = if qresync then "qresync" else if s.has("CONDSTORE") then "condstore" else "windows",
      objectIds = s.has("OBJECTID") || s.has("X-GM-EXT-1"),
      labels = s.has("X-GM-EXT-1"),
      push = s.has("IDLE"),
      serverSearch = true,
      details = s.capabilities.toVector.sorted)
  }

  def folders(cancel: Cancel): FolderListing = guarded {
    val entries = connection(cancel).listAll(cancel)
    FolderListing(FolderRoles.assign(entries.map(folder)))
  }

  private def folder(e: ListEntry): RemoteFolder =
    val attributes = e.attributes.map(Ascii.upper)
    val name       = e.name
    val path       = e.delimiter match
      case Some(d) => FolderRoles.splitOn(name, d)
      case None    => Vector(name)
    RemoteFolder(
      id = e.encodedName,
      path = path,
      delimiter = e.delimiter,
      role = FolderRoles.fromAttributes(attributes, name),
      selectable = !attributes.contains("\\NOSELECT") && !attributes.contains("\\NONEXISTENT"),
      attributes = attributes)

  def changes(folder: RemoteFolder, since: Option[SyncToken], limit: Int, cancel: Cancel): ChangeBatch = guarded {
    val s        = connection(cancel)
    val previous = since.flatMap(ImapToken.decode)
    val sel      = select(s, folder, fresh = previous.forall(!_.swept), cancel)
    val uidNext  = sel.uidNext.getOrElse(lastUid(s, sel, cancel) + 1)
    val validity = sel.uidValidity.getOrElse(0L)
    previous match
      case Some(t) if t.uidValidity == validity => step(s, sel, uidNext, t, math.max(1, limit), cancel)
      case Some(_) => ChangeBatch(Nil, Nil, Nil, initial(sel, uidNext).encode, more = true, reset = true)
      case None    => step(s, sel, uidNext, initial(sel, uidNext), math.max(1, limit), cancel)
  }

  /** A token that has not been swept selects the folder again and passes over flags and expunges. */
  override def newRound(token: SyncToken): SyncToken = ImapToken.decode(token).fold(token)(_.copy(swept = false).encode)

  private def initial(sel: Selected, uidNext: Long): ImapToken =
    ImapToken(
      uidValidity = sel.uidValidity.getOrElse(0L),
      next = uidNext,
      history = uidNext,
      pending = UidSet.range(1, uidNext - 1),
      modSeq = sel.highestModSeq,
      known = if qresync then None else Some(UidSet.empty),
      sweep = None,
      swept = false)

  private def lastUid(s: ImapSession, sel: Selected, cancel: Cancel): Long =
    if sel.exists == 0 then 0L else s.fetch("*", "UID", cancel).flatMap(_.uid).maxOption.getOrElse(0L)

  /** One unit of work: a window of new mail, a step of the pass over flags and expunges, or a window of history. */
  private def step(s: ImapSession, sel: Selected, uidNext: Long, previous: ImapToken, limit: Int, cancel: Cancel): ChangeBatch =
    var t = previous
    if uidNext > t.next then t = t.copy(pending = t.pending ++ UidSet.range(t.next, uidNext - 1), next = uidNext)
    val density = if uidNext <= 1 then 1.0 else math.max(sel.exists.toDouble / (uidNext - 1), 1.0 / (uidNext - 1))

    val newMail = t.pending.within(t.history, Long.MaxValue)
    if newMail.nonEmpty then return window(s, newMail, t, limit, density, cancel).copy(arrived = true)

    if !t.swept then
      val (batch, after, sweeping) = pass(s, sel, t, limit, cancel)
      t = after
      if batch.updated.nonEmpty || batch.destroyed.nonEmpty || sweeping then return finish(t, batch)

    val history = t.pending.within(1, t.history - 1)
    if history.nonEmpty then window(s, history, t, limit, density, cancel)
    else finish(t, ChangeBatch(Nil, Nil, Nil, t.encode, more = false, reset = false))

  /** Sets `more` and `next`; a round that ends clears `swept`, so that the next round passes again. */
  private def finish(t: ImapToken, batch: ChangeBatch): ChangeBatch =
    val more = t.pending.nonEmpty || !t.swept
    val next = if more then t else t.copy(swept = false)
    batch.copy(next = next.encode, more = more)

  /** Reports the newest UIDs of `region` (a part of `pending`): UID windows downward, sized by the density of the
    * mailbox and corrected by what each window held, until at least half a page is found; at most `limit`.
    */
  private def window(s: ImapSession, region: UidSet, t: ImapToken, limit: Int, density: Double, cancel: Cancel): ChangeBatch =
    var found   = Vector.empty[Long] // ascending
    var covered = UidSet.empty
    var left    = region
    var d       = density
    var rounds  = 0
    while left.nonEmpty && found.size < math.max(1, limit / 2) && rounds < 8 do
      val (ra, rb) = left.ranges.last
      val want     = limit - found.size
      val width    = math.max(want.toLong, math.ceil(want / d).toLong)
      val a        = math.max(ra, rb - width + 1)
      val (items, _) = s.uidFetchChanged(s"$a:$rb", "UID", "", cancel)
      val uids     = items.flatMap(_.uid).filter(u => u >= a && u <= rb).distinct.sorted
      found = uids ++ found
      covered = covered ++ UidSet.range(a, rb)
      left = left -- UidSet.range(a, rb)
      d = math.max(d, uids.size.toDouble / (rb - a + 1))
      rounds += 1
    if found.size > limit then
      found = found.takeRight(limit)
      covered = covered.within(found.head, Long.MaxValue)
    val reported = UidSet.of(found)
    val after    = t.copy(pending = t.pending -- covered, known = t.known.map(_ ++ reported))
    finish(after, ChangeBatch(found.reverse.map(u => RemoteId(u.toString)), Nil, Nil, after.encode, more = true, reset = false))

  /** One step of the pass over what has been reported: (changes, token after, whether the pass goes on). */
  private def pass(s: ImapSession, sel: Selected, t: ImapToken, limit: Int, cancel: Cancel): (ChangeBatch, ImapToken, Boolean) =
    def reported(uid: Long) = uid < t.next && !t.pending.contains(uid)
    def empty               = ChangeBatch(Nil, Nil, Nil, t.encode, more = true, reset = false)
    val all                 = if t.next > 1 then s"1:${t.next - 1}" else ""
    (sel.highestModSeq, t.modSeq) match
      case (Some(highest), Some(m)) if qresync =>
        if highest <= m || all.isEmpty then (empty, t.copy(modSeq = Some(highest), swept = true), false)
        else
          val (items, vanished) = s.uidFetchChanged(all, "UID FLAGS", s"CHANGEDSINCE $m VANISHED", cancel)
          val updated   = items.filter(_.uid.exists(reported)).map(i => RemoteFlagChange(RemoteId(i.uid.get.toString), flags(i)))
          val destroyed = vanished.filter(reported).map(u => RemoteId(u.toString))
          (empty.copy(updated = updated, destroyed = destroyed), t.copy(modSeq = Some(highest), swept = true), false)

      case (Some(highest), Some(m)) =>
        val known = t.known.getOrElse(UidSet.empty)
        val updated =
          if highest <= m || all.isEmpty then Vector.empty
          else
            s.uidFetchChanged(all, "UID FLAGS", s"CHANGEDSINCE $m", cancel)._1
              .filter(_.uid.exists(known.contains)).map(i => RemoteFlagChange(RemoteId(i.uid.get.toString), flags(i)))
        val gone =
          if known.isEmpty then UidSet.empty
          else known -- s.uidSearch(s"UID $all", cancel)
        val after = t.copy(modSeq = Some(highest), known = Some(known -- gone), swept = true)
        (empty.copy(updated = updated, destroyed = gone.toVector.map(u => RemoteId(u.toString))), after, false)

      case _ =>
        val known  = t.known.getOrElse(UidSet.empty)
        val cursor = t.sweep.getOrElse(t.next - 1)
        val batch  = known.within(1, cursor).largest(limit)
        if batch.isEmpty then (empty, t.copy(sweep = None, swept = true), false)
        else
          val a       = batch.min.get
          val items   = s.uidFetchChanged(s"$a:$cursor", "UID FLAGS", "", cancel)._1
          val present = UidSet.of(items.flatMap(_.uid))
          val updated = items.filter(_.uid.exists(batch.contains)).map(i => RemoteFlagChange(RemoteId(i.uid.get.toString), flags(i)))
          val gone    = batch -- present
          val done    = known.within(1, a - 1).isEmpty
          val after   = t.copy(known = Some(known -- gone), sweep = if done then None else Some(a - 1), swept = done)
          (empty.copy(updated = updated, destroyed = gone.toVector.map(u => RemoteId(u.toString))), after, !done)

  def envelopes(folder: RemoteFolder, ids: Seq[RemoteId], cancel: Cancel): Seq[RemoteEnvelope] =
    val uids = ids.flatMap(_.value.toLongOption)
    if uids.isEmpty then Nil
    else guarded {
      val s     = connection(cancel)
      select(s, folder, fresh = false, cancel)
      val items = Vector("UID", "FLAGS", "INTERNALDATE", "RFC822.SIZE", "ENVELOPE", "BODYSTRUCTURE",
        s"BODY.PEEK[HEADER.FIELDS (${settings.headerFields.map(Ascii.upper).mkString(" ")})]") ++
        (if s.has("OBJECTID") then Vector("EMAILID", "THREADID") else Vector.empty) ++
        (if s.has("X-GM-EXT-1") then Vector("X-GM-MSGID", "X-GM-THRID", "X-GM-LABELS") else Vector.empty)
      val fetched = s.uidFetchChanged(UidSet.of(uids).render, items.mkString(" "), "", cancel)._1
      val byUid   = fetched.flatMap(f => f.uid.map(_ -> f)).toMap
      uids.flatMap(byUid.get).map(envelope)
    }

  def content(folder: RemoteFolder, id: RemoteId, part: PartPath, sink: ByteSink, cancel: Cancel): Unit =
    val bytes = renewed(section(folder, id, part, cancel))
    sink.write(bytes, 0, bytes.length)

  private def section(folder: RemoteFolder, id: RemoteId, part: PartPath, cancel: Cancel): Array[Byte] =
    val uid   = id.value.toLongOption.getOrElse(MailException.raise(MailError.MessageGone(s"no message ${id.value}")))
    val s     = connection(cancel)
    select(s, folder, fresh = false, cancel)
    val items = s.uidFetchChanged(uid.toString, s"BODY.PEEK[${part.value}]", "", cancel)._1
    val item  = items.find(_.uid.contains(uid)).getOrElse(MailException.raise(MailError.MessageGone(s"message ${id.value}")))
    item.items.collectFirst { case (k, v) if k.startsWith("BODY[") => v } match
      case Some(Str(bytes, _)) => bytes
      case Some(NilV) | None   => MailException.raise(MailError.MessageGone(s"part ${part.value} of message ${id.value}"))
      case Some(other)         => MailException.raise(MailError.ProtocolViolation(s"body section as $other"))

  /** The operations in order (10.5). A refusal of the server fails the one operation; a failure of the connection
    * ends the call, and what was not done stays queued in the core.
    */
  def perform(operations: Seq[RemoteOperation], cancel: Cancel): Seq[OperationOutcome] = guarded {
    val s = connection(cancel)
    operations.map { op =>
      try OperationOutcome.Done(run(s, op, cancel))
      catch
        case e: MailException if ImapBackend.refusal(e.error) => OperationOutcome.Failed(e.error)
    }
  }

  private def run(s: ImapSession, op: RemoteOperation, cancel: Cancel): Seq[RemoteId] = op match
    case RemoteOperation.SetFlags(folder, ids, add, remove) =>
      val set = uidsOf(ids)
      if set.nonEmpty then
        writable(s, folder, cancel)
        if !ImapBackend.isEmpty(add) then s.uidStore(set.render, "+FLAGS", ImapBackend.names(add), cancel)
        if !ImapBackend.isEmpty(remove) then s.uidStore(set.render, "-FLAGS", ImapBackend.names(remove), cancel)
      Nil

    case RemoteOperation.Move(from, ids, to) =>
      val set = uidsOf(ids)
      if set.isEmpty then Nil
      else
        writable(s, from, cancel)
        val copied =
          if s.has("MOVE") then s.uidMove(set.render, to.id, cancel)
          else
            // RFC 6851 3.3 by hand: copy, mark, remove only these where UIDPLUS allows (10.5).
            val c = s.uidCopy(set.render, to.id, cancel)
            s.uidStore(set.render, "+FLAGS", Seq("\\Deleted"), cancel)
            if s.has("UIDPLUS") then s.uidExpunge(set.render, cancel)
            c
        copied.filter(c => to.id.nonEmpty && c.mapping.nonEmpty) match
          case Some(c) =>
            ids.map(id => RemoteId(id.value.toLongOption.flatMap(c.mapping.get).fold("")(_.toString)))
          case None => Nil

    case RemoteOperation.Destroy(folder, ids) =>
      val set = uidsOf(ids)
      if set.nonEmpty then
        writable(s, folder, cancel)
        s.uidStore(set.render, "+FLAGS", Seq("\\Deleted"), cancel)
        if s.has("UIDPLUS") then s.uidExpunge(set.render, cancel)
      Nil

    case RemoteOperation.Append(folder, message, flags) =>
      // Not in the selected folder: APPEND needs no selection (a selected target would report EXISTS, which is fine).
      s.append(folder.id, ImapBackend.names(flags), message, cancel).map(uid => RemoteId(uid.toString)).toSeq

  private def uidsOf(ids: Seq[RemoteId]): UidSet = UidSet.of(ids.flatMap(_.value.toLongOption))

  /** The folder selected for changes: SELECT, not EXAMINE. */
  private def writable(s: ImapSession, folder: RemoteFolder, cancel: Cancel): Selected =
    selection match
      case Some((name, sel)) if name == folder.id && !sel.readOnly => sel
      case _ =>
        val sel = s.open(folder.id, readOnly = false, cancel)
        if sel.readOnly then MailException.raise(MailError.Rejected(s"${folder.name} is read-only"))
        selection = Some(folder.id -> sel)
        sel

  def search(folder: RemoteFolder, text: String, limit: Int, cancel: Cancel): Seq[RemoteId] = guarded {
    val s = connection(cancel)
    val _ = select(s, folder, fresh = false, cancel)
    s.uidSearchText(text, cancel).descending.take(limit).map(uid => RemoteId(uid.toString)).toVector
  }

  /** IDLE on the inbox (10.7), or the first folder given, on a connection of its own; see [[ImapBackend.IdleWatch]]. */
  def watch(folders: Seq[RemoteFolder], hint: ChangeHint => Unit): Watch =
    val folder = folders.find(_.role == FolderRole.Inbox).orElse(folders.headOption)
      .getOrElse(MailException.raise(MailError.Unsupported("IDLE without a folder")))
    IdleWatch(folder, hint)

  /** Selects the folder read-only, hints once, then IDLEs in rounds of [[ImapBackend.IdleRound]]: the read timeout of
    * its connection ends a round, DONE and a new IDLE keep NAT and server from dropping it (RFC 2177: below 29 minutes).
    * `stop` closes the connection from any thread, which ends the blocked read.
    */
  private final class IdleWatch(folder: RemoteFolder, hint: ChangeHint => Unit) extends Watch:
    @volatile private var stopped = false
    @volatile private var current = Option.empty[ImapSession]

    def run(): Unit =
      try
        val s = handshake(Timeouts(settings.timeouts.connect, ImapBackend.IdleRound), Cancel.none)
        current = Some(s)
        if !stopped then
          if !s.has("IDLE") then MailException.raise(MailError.Unsupported("IDLE"))
          val _ = s.open(folder.id, readOnly = true, Cancel.none)
          hint(ChangeHint(Some(folder)))
          while !stopped do s.idle(() => hint(ChangeHint(Some(folder))), () => stopped)
      catch
        case _: MailException if stopped => ()
      finally current.foreach(_.close())

    def stop(): Unit =
      stopped = true
      current.foreach(_.close())

  def close(): Unit =
    session.foreach(_.logout())
    session = None
    selection = None

  // --- Envelopes -----------------------------------------------------------------------------------------------

  private def flags(item: FetchItem): Flags =
    var system   = 0
    val keywords = Set.newBuilder[String]
    item.flags.foreach { f =>
      SystemFlag.fromImap(f) match
        case Some(flag)                   => system |= flag.bit
        case None if !f.startsWith("\\")  => keywords += f
        case None                         => () // \Recent and unknown system flags
    }
    Flags(system, keywords.result())

  private def text(v: ImapValue): Option[String] = v match
    case Str(bytes, _) => Some(HeaderText.decode(HeaderText.chars(bytes, "windows-1252", cs), cs))
    case Atom(a)       => Some(a)
    case Number(n)     => Some(n.toString)
    case _             => None

  private def raw(v: ImapValue): Option[String] = v match
    case Str(bytes, _) => Some(HeaderText.chars(bytes, "windows-1252", cs).trim)
    case Atom(a)       => Some(a)
    case _             => None

  /** An address list of the envelope; group markers (RFC 3501 7.4.2: host NIL) are left out. */
  private def addresses(v: Option[ImapValue]): Seq[Address] = v match
    case Some(ListV(list)) =>
      list.collect {
        case ListV(a) if a.size >= 4 && a(3) != NilV =>
          Address(text(a(0)).filter(_.nonEmpty), raw(a(2)).getOrElse(""), raw(a(3)).getOrElse(""))
      }
    case _ => Nil

  private def envelope(item: FetchItem): RemoteEnvelope =
    val env      = item.items.get("ENVELOPE") match
      case Some(ListV(v)) => v
      case _              => Vector.empty
    def at(i: Int) = env.lift(i).filter(_ != NilV)
    val received = item.items.get("INTERNALDATE").flatMap(text).flatMap(MailDate.internalDate).getOrElse(0L)
    val headers  = item.items.collectFirst { case (k, Str(bytes, _)) if k.startsWith("BODY[HEADER.FIELDS") => bytes }
      .map(bytes => MimeParser.parse(bytes, cs).headers)
    val extra    = settings.headerFields.flatMap(name => headers.flatMap(_.raw(name)).map(v => name -> v.trim)).toMap
    def id(name: String) = item.items.get(name) match
      case Some(ListV(Vector(v))) => raw(v)
      case Some(v)                => raw(v).orElse(text(v))
      case None                   => None
    val from = addresses(at(2))
    RemoteEnvelope(
      id = RemoteId(item.uid.getOrElse(0L).toString),
      flags = flags(item),
      received = Timestamp(received),
      date = Timestamp(at(0).flatMap(raw).flatMap(MailDate.parse).getOrElse(received)),
      size = item.size.getOrElse(0L),
      subject = at(1).flatMap(text).getOrElse(""),
      from = from,
      sender = addresses(at(3)),
      replyTo = addresses(at(4)),
      to = addresses(at(5)),
      cc = addresses(at(6)),
      bcc = addresses(at(7)),
      messageId = at(9).flatMap(raw).filter(_.nonEmpty),
      inReplyTo = at(8).flatMap(raw).filter(_.nonEmpty),
      references = extra.get("References").map(MessageIds.parse).getOrElse(Nil),
      contentId = id("EMAILID").orElse(id("X-GM-MSGID")),
      threadId = id("THREADID").orElse(id("X-GM-THRID")),
      labels = item.items.get("X-GM-LABELS") match
        case Some(ListV(ls)) => ls.flatMap(l => raw(l)).map(MailboxName.decode).toSet
        case _               => Set.empty,
      headers = extra,
      structure = item.items.get("BODYSTRUCTURE").flatMap(BodyStructure.parse(_, cs)))

/** Message ids in `References` and `In-Reply-To` (RFC 5322 3.6.4): the `<…>` tokens, in order. */
object MessageIds:
  def parse(value: String): Seq[String] =
    val out  = Vector.newBuilder[String]
    var from = value.indexOf('<')
    while from >= 0 do
      val end = value.indexOf('>', from)
      if end < 0 then from = -1
      else
        out += value.substring(from, end + 1)
        from = value.indexOf('<', end)
    out.result()

/** Roles of folders (RFC 6154), and where the server names none, the names mail clients and servers use. */
object FolderRoles:
  def fromAttributes(attributes: Set[String], name: String): FolderRole =
    if Ascii.upper(name) == "INBOX" then FolderRole.Inbox
    else if attributes.contains("\\DRAFTS") then FolderRole.Drafts
    else if attributes.contains("\\SENT") then FolderRole.Sent
    else if attributes.contains("\\ARCHIVE") then FolderRole.Archive
    else if attributes.contains("\\TRASH") then FolderRole.Trash
    else if attributes.contains("\\JUNK") then FolderRole.Junk
    else if attributes.contains("\\ALL") then FolderRole.All
    else if attributes.contains("\\FLAGGED") then FolderRole.Flagged
    else FolderRole.None

  private val byName: Map[String, FolderRole] = Map(
    "drafts" -> FolderRole.Drafts, "draft" -> FolderRole.Drafts, "entwürfe" -> FolderRole.Drafts,
    "sent" -> FolderRole.Sent, "sent items" -> FolderRole.Sent, "sent mail" -> FolderRole.Sent,
    "sent messages" -> FolderRole.Sent, "gesendet" -> FolderRole.Sent, "gesendete objekte" -> FolderRole.Sent,
    "gesendete elemente" -> FolderRole.Sent,
    "trash" -> FolderRole.Trash, "deleted items" -> FolderRole.Trash, "deleted messages" -> FolderRole.Trash,
    "papierkorb" -> FolderRole.Trash, "gelöschte elemente" -> FolderRole.Trash, "gelöschte objekte" -> FolderRole.Trash,
    "junk" -> FolderRole.Junk, "spam" -> FolderRole.Junk, "junk e-mail" -> FolderRole.Junk, "junk-e-mail" -> FolderRole.Junk,
    "spamverdacht" -> FolderRole.Junk,
    "archive" -> FolderRole.Archive, "archiv" -> FolderRole.Archive)

  /** Roles by name for those roles no folder has from its attributes; the first folder of a name wins. */
  def assign(folders: Seq[RemoteFolder]): Seq[RemoteFolder] =
    val fromAttributes = folders.map(_.role).filter(_ != FolderRole.None).toSet
    var taken = fromAttributes
    folders.map { f =>
      if f.role != FolderRole.None || !f.selectable then f
      else byName.get(lower(f.name)) match
        case Some(role) if !taken.contains(role) =>
          taken += role
          f.copy(role = role)
        case _ => f
    }

  /** Splits at a character, by hand: `split` takes a regular expression (5.3). */
  def splitOn(s: String, c: Char): Vector[String] =
    val out  = Vector.newBuilder[String]
    var from = 0
    var at   = s.indexOf(c)
    while at >= 0 do
      out += s.substring(from, at)
      from = at + 1
      at = s.indexOf(c, from)
    out += s.substring(from)
    out.result()

object ImapBackend:
  /** The length of one IDLE round: the read timeout of a watch's connection. */
  final val IdleRound = 25 * 60 * 1000

  /** Errors that refuse one operation and leave the connection as it is (a NO of the server). */
  def refusal(error: MailError): Boolean = error match
    case MailError.Rejected(_) | MailError.MessageGone(_) | MailError.FolderNotFound(_) | MailError.QuotaExceeded(_) => true
    case _                                                                                                          => false

  /** Errors of the connection itself, which a new one may cure. */
  def lost(error: MailError): Boolean = error match
    case MailError.Unreachable(_) | MailError.Timeout(_) | MailError.Io(_) => true
    case _                                                                 => false

  def isEmpty(flags: Flags): Boolean = flags.system == 0 && flags.keywords.isEmpty

  /** Flags as IMAP names: the system flags with their backslash, keywords as they are. */
  def names(flags: Flags): Seq[String] =
    SystemFlag.values.toSeq.filter(flags.has).map(_.imapName) ++ flags.keywords.toSeq.sorted
