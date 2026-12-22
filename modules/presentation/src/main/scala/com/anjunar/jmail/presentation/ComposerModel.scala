package com.anjunar.jmail.presentation

import java.util.Locale

import com.anjunar.jmail.core.{AccountSession, Accounts}
import com.anjunar.jmail.domain.{Address, MailError, Message, Timestamp}
import com.anjunar.jmail.mime.{Addresses, MimeCharsets, MimeWriter, OutgoingAttachment, OutgoingMessage}
import com.anjunar.jmail.spi.{Clock, Crypto, RemoteEnvelope, RemoteFolder, Scheduled}
import com.anjunar.jmail.state.{AccountState, ComposeSettings, Identity}
import com.anjunar.scalaee.property.{ListProperty, Property, ReadOnlyProperty, Subscription}

enum ComposeKind:
  case New, Reply, ReplyAll, Forward
  /** A draft from the Drafts folder, to go on writing. */
  case Draft

/** The message a new one refers to: its key, its envelope and its text, as the reading pane has them. For a draft also
  * its HTML, where it has one, and its files.
  */
final case class ComposeSource(
    key: MessageKey,
    envelope: RemoteEnvelope,
    text: String,
    html: Option[String] = None,
    attachments: Seq[OutgoingAttachment] = Nil)

/** A sender: an account and one of its identities. */
final case class Sender(account: String, identity: Int, address: Address, signature: String):
  def label: String = MimeWriter.address(address)

/** The signature of the sender before and of the one chosen now; empty where an identity has none. */
final case class SignatureChange(before: String, after: String)

/** The draft as a property object (12.6). The recipients are the text the user types; they are read with the parser
  * that reads mail (`jmail-mime`) when the message is checked. The body is the plain text: all there is in a draft
  * without formatting ("Plain text"), and the text version of the editor's document in a formatted one (11.9).
  */
final class Draft:
  val sender      = Property(Option.empty[Sender])
  val to          = Property("")
  val cc          = Property("")
  val bcc         = Property("")
  val subject     = Property("")
  val body        = Property("")
  /** Whether the draft has formatting: the editor's document counts, and `body` follows it. */
  val formatted   = Property(false)
  /** The document of a formatted draft in the editor's own form (ember's JSON); None until an editor made one. */
  val document    = Property(Option.empty[String])
  /** The HTML version of that document, rendered by the editor; None where it has none. Without a document it is the
    * text of a draft from the server, which the editor reads.
    */
  val html        = Property(Option.empty[String])
  val attachments = ListProperty[OutgoingAttachment]()

/** Where the composer is. `Queued`: in the outbox, sending can be undone until `until`. */
enum ComposerState:
  case Editing
  case Saving
  case Queued(account: String, outboxId: Long, until: Long)
  case Sent

/** The composer (11.9, 12.2): the draft, its check, sending through the outbox with its pause to undo, saving to the
  * Drafts folder. On the app thread.
  */
final class ComposerModel(
    accounts: Accounts,
    accountStates: () => Seq[AccountState],
    compose: ComposeSettings,
    crypto: Crypto,
    clock: Clock,
    charsets: MimeCharsets,
    /** The offset of the system's zone at a moment, in minutes: the view module knows zones (5.3). */
    offset: Long => Int,
    /** Keeps the draft on this computer while it is written (12.6). */
    keeper: Option[DraftKeeper] = None,
    /** The words around a quoted or forwarded message, in the user's language. */
    words: QuoteWords = QuoteWords.English):

  val draft = Draft()

  private val stateOf    = Property[ComposerState](ComposerState.Editing)
  private val problemOf  = Property(Option.empty[Message])
  private val sendersOf  = ListProperty[Sender]()

  val state: ReadOnlyProperty[ComposerState]  = stateOf
  /** Why the message cannot go: a catalogue key with its arguments. */
  val problem: ReadOnlyProperty[Option[Message]] = problemOf
  /** Every identity of every account, for the sender's choice. */
  val senders: ListProperty[Sender] = sendersOf

  // The context of a reply or forward.
  private var source     = Option.empty[ComposeSource]
  private var kind       = ComposeKind.New
  // The draft on the server this one replaces. Its folder is looked up when needed: a kept draft opens before the
  // account has listed its folders.
  private var savedDraft = Option.empty[MessageKey]

  // The copy on this computer (12.6).
  private var key       = newKey()
  private var kept      = Option.empty[KeptDraft]
  private var written   = false
  private var timer     = Option.empty[Scheduled]
  private var watching  = Vector.empty[Subscription]
  private var resumed   = false

  /** Whether the draft holds something that is neither sent nor saved on the server though nobody changed it since the
    * window opened: one kept from an earlier run of JMail, or a message taken back from the outbox.
    */
  def unsaved: Boolean = resumed

  /** Fills the draft for a new message, a reply, a reply to all or a forward. `account`: the account whose identity
    * sends a new message; for a reply the account of the message, its identity by the address it went to.
    */
  def start(kind: ComposeKind, from: Option[ComposeSource], account: Option[String]): Unit =
    this.kind = kind
    source = from
    sendersOf.setAll(allSenders())
    val accountOf = from.map(_.key.folder.account).orElse(account).filter(_.nonEmpty)
    val mine = from.toSeq.flatMap(s => if kind == ComposeKind.Draft then s.envelope.from else s.envelope.to ++ s.envelope.cc)
      .map(a => lower(a.mailbox)).toSet
    val chosen =
      sendersOf.iterator.find(s => accountOf.contains(s.account) && mine.contains(lower(s.address.mailbox)))
        .orElse(sendersOf.iterator.find(s => accountOf.contains(s.account)))
        .orElse(sendersOf.iterator.nextOption())
    draft.sender.set(chosen)
    val own = sendersOf.iterator.map(s => lower(s.address.mailbox)).toSet
    from.foreach { s =>
      val e = s.envelope
      kind match
        case ComposeKind.Reply =>
          draft.to.set(list(if e.replyTo.nonEmpty then e.replyTo else e.from))
          draft.subject.set(Quoting.reply(e.subject))
          draft.body.set(Quoting.quote(s.text, e.from.headOption, words))
        case ComposeKind.ReplyAll =>
          val first = if e.replyTo.nonEmpty then e.replyTo else e.from
          val toAll = (first ++ e.to).filterNot(a => own(lower(a.mailbox))).distinctBy(a => lower(a.mailbox))
          val ccAll = e.cc.filterNot(a => own(lower(a.mailbox)) || toAll.exists(t => lower(t.mailbox) == lower(a.mailbox)))
          draft.to.set(list(if toAll.nonEmpty then toAll else first))
          draft.cc.set(list(ccAll))
          draft.subject.set(Quoting.reply(e.subject))
          draft.body.set(Quoting.quote(s.text, e.from.headOption, words))
        case ComposeKind.Forward =>
          draft.subject.set(Quoting.forward(e.subject))
          draft.body.set(Quoting.forwarded(s.text, e, words))
        case ComposeKind.Draft =>
          draft.to.set(list(e.to))
          draft.cc.set(list(e.cc))
          draft.bcc.set(list(e.bcc))
          draft.subject.set(e.subject)
          draft.body.set(s.text)
          draft.attachments.setAll(s.attachments)
        case ComposeKind.New => ()
    }
    // A draft is as it was left: it has its signature, and formatting if it was written with it.
    val resumed = from.filter(_ => kind == ComposeKind.Draft)
    if resumed.isEmpty then
      chosen.filter(_.signature.nonEmpty).foreach(s => draft.body.set(Quoting.withSignature(draft.body.get, s.signature)))
    draft.formatted.set(resumed.fold(compose.format.get != "plain")(_.html.isDefined))
    draft.document.set(None)
    draft.html.set(resumed.flatMap(_.html))
    savedDraft = resumed.map(_.key)
    problemOf.set(None)
    stateOf.set(ComposerState.Editing)

  /** Goes on with a draft kept on this computer (12.6). */
  def restore(from: KeptDraft): Unit =
    kind = from.kind
    source = from.source
    savedDraft = from.saved
    sendersOf.setAll(allSenders())
    draft.sender.set(
      sendersOf.iterator.find(s => s.account == from.account && lower(s.address.mailbox) == lower(from.address))
        .orElse(sendersOf.iterator.find(_.account == from.account))
        .orElse(sendersOf.iterator.nextOption()))
    draft.to.set(from.to)
    draft.cc.set(from.cc)
    draft.bcc.set(from.bcc)
    draft.subject.set(from.subject)
    draft.body.set(from.body)
    draft.formatted.set(from.formatted)
    draft.document.set(from.document)
    draft.html.set(from.html)
    draft.attachments.setAll(from.files)
    key = from.key
    written = true
    resumed = true
    problemOf.set(Option.when(from.missing.nonEmpty)(Message("compose.filesGone", Seq(from.missing.mkString(", ")))))
    stateOf.set(ComposerState.Editing)

  /** From now on the draft is kept on this computer while it changes (12.6); what it holds now is where it starts. */
  def watch(): Unit =
    unwatch()
    if keeper.isDefined then
      if kept.isEmpty then kept = Some(content())
      def changed(): Unit = if timer.isEmpty then
        timer = keeper.map(_.later(DraftKeeper.PauseMillis) { () =>
          timer = None
          if watching.nonEmpty then keep()
        })
      watching = Vector(
        draft.sender.onChange((_, _) => changed()),
        draft.to.onChange((_, _) => changed()),
        draft.cc.onChange((_, _) => changed()),
        draft.bcc.onChange((_, _) => changed()),
        draft.subject.onChange((_, _) => changed()),
        draft.body.onChange((_, _) => changed()),
        draft.formatted.onChange((_, _) => changed()),
        draft.document.onChange((_, _) => changed()),
        draft.attachments.onChange(_ => changed()))

  /** The window is gone: what changed last is kept, unless the draft was sent or thrown away. */
  def leave(): Unit =
    if watching.nonEmpty then
      unwatch()
      keep()

  /** Thrown away: the copy on this computer goes too. */
  def discard(): Unit =
    unwatch()
    forget()

  private def unwatch(): Unit =
    timer.foreach(_.cancel())
    timer = None
    watching.foreach(_.close())
    watching = Vector.empty

  private def keep(): Unit =
    if stateOf.get == ComposerState.Editing || stateOf.get == ComposerState.Saving then
      val now = content()
      if !kept.contains(now) then
        kept = Some(now)
        written = true
        keeper.foreach(_.put(now))

  /** Sent, saved on the server or thrown away: what the draft holds now needs no copy here. */
  private def forget(): Unit =
    kept = Some(content())
    resumed = false
    if written then
      written = false
      keeper.foreach(_.remove(key))

  private def content(): KeptDraft =
    val sender = draft.sender.get
    // The text of the original is in the body by now.
    KeptDraft(key, kind, sender.fold("")(_.account), sender.fold("")(_.address.mailbox), source.map(_.copy(text = "", html = None, attachments = Nil)),
      savedDraft, draft.to.get, draft.cc.get, draft.bcc.get, draft.subject.get, draft.body.get, draft.formatted.get,
      draft.document.get, draft.html.get, draft.attachments.snapshot)

  private def newKey(): String = crypto.random(16).map(b => f"${b & 0xff}%02x").mkString

  private def replaced(session: AccountSession): Seq[(RemoteFolder, String)] =
    savedDraft.filter(_.folder.account == session.id)
      .flatMap(k => session.folders.iterator.find(_.id == k.folder.folder).map(_ -> k.id)).toSeq

  /** Another sender. Its signature takes the place of the one before where that still stands as it was put in; where the
    * draft had none, the new one goes above the quote. A plain draft's text changes here; a formatted one's document is
    * the editor's, which makes the same change with what this answers. None: both have the same signature.
    */
  def choose(sender: Option[Sender]): Option[SignatureChange] =
    val before = draft.sender.get.fold("")(_.signature)
    val after  = sender.fold("")(_.signature)
    draft.sender.set(sender)
    if before == after then None
    else
      if !draft.formatted.get then Quoting.swapSignature(draft.body.get, before, after).foreach(draft.body.set)
      Some(SignatureChange(before, after))

  def attach(name: String, mimeType: String, bytes: Array[Byte]): Unit =
    draft.attachments.add(OutgoingAttachment(name, if mimeType.nonEmpty then mimeType else Quoting.mimeTypeOf(name), bytes))

  def detach(index: Int): Unit =
    val now = draft.attachments.snapshot
    if index >= 0 && index < now.size then draft.attachments.setAll(now.patch(index, Nil, 1))

  /** The message as it would go, or why it cannot. */
  def check(): Either[Message, (Sender, OutgoingMessage, Seq[Address])] =
    for
      sender <- draft.sender.get.toRight(Message("compose.noSender"))
      to     <- parse(draft.to.get, "compose.to")
      cc     <- parse(draft.cc.get, "compose.cc")
      bcc    <- parse(draft.bcc.get, "compose.bcc")
      _      <- Either.cond((to ++ cc ++ bcc).nonEmpty, (), Message("compose.noRecipient"))
      // Formatting that would be lost is no message to send unasked.
      _      <- Either.cond(!draft.formatted.get || draft.document.get.isEmpty || draft.html.get.isDefined, (), Message("compose.noHtml"))
    yield (sender, message(sender, to, cc), bcc)

  /** Into the outbox; it goes after the pause of the settings, which `undo` can stop. */
  def send(): Unit =
    if stateOf.get == ComposerState.Editing then
      check() match
        case Left(m) => problemOf.set(Some(m))
        case Right((sender, message, bcc)) =>
          accounts.session(sender.account) match
            case None => problemOf.set(Some(Message("compose.noAccount")))
            case Some(session) =>
              problemOf.set(None)
              stateOf.set(ComposerState.Saving)
              val delay = math.max(compose.undoSendSeconds.get, 0) * 1000L
              session.send(message, bcc, answered(session), replaced(session), delay) {
                case Right(id) =>
                  // It waits in the outbox now, which survives the end of JMail too.
                  forget()
                  stateOf.set(ComposerState.Queued(sender.account, id, clock.now().epochMillis + delay))
                case Left(e) =>
                  stateOf.set(ComposerState.Editing)
                  problemOf.set(Some(Message("compose.failed", Seq(MessageListModel.kindOf(e)))))
              }

  /** Takes a queued message back for editing; false when it has gone already. */
  def undo(done: Boolean => Unit): Unit =
    stateOf.get match
      case ComposerState.Queued(account, id, _) =>
        accounts.session(account) match
          case Some(session) =>
            session.unsend(id) { item =>
              stateOf.set(if item.isDefined then ComposerState.Editing else ComposerState.Sent)
              if item.isDefined then
                // Out of the outbox, it is nowhere else.
                resumed = true
                kept = None
                keep()
              done(item.isDefined)
            }
          case None => done(false)
      case _ => done(false)

  /** The pause is over: the composer has nothing left to undo. */
  def settled(): Unit = stateOf.get match
    case _: ComposerState.Queued => stateOf.set(ComposerState.Sent)
    case _ => ()

  /** Into the Drafts folder of the sender's account, replacing the draft saved before or the one it came from. */
  def saveDraft(done: Either[MailError, Unit] => Unit): Unit =
    draft.sender.get.flatMap(s => accounts.session(s.account).map(s -> _)) match
      case None => done(Left(MailError.Unsupported("an account to save in")))
      case Some((sender, session)) =>
        val to  = parse(draft.to.get, "compose.to").getOrElse(Nil)
        val cc  = parse(draft.cc.get, "compose.cc").getOrElse(Nil)
        // Only a draft says who gets a blind copy.
        val bcc = parse(draft.bcc.get, "compose.bcc").getOrElse(Nil)
        val msg = message(sender, to, cc)
        val before = content()
        session.saveDraft(if bcc.isEmpty then msg else msg.copy(extra = msg.extra :+ ("Bcc" -> list(bcc))), replaced(session)) { r =>
          r.foreach { saved =>
            val unchanged = content() == before
            savedDraft = saved.map((folder, entry) => MessageKey(FolderKey(session.id, folder.id), entry))
            if stateOf.get == ComposerState.Editing then if unchanged then forget() else if watching.nonEmpty then keep()
          }
          done(r.map(_ => ()))
        }

  /** Into the Drafts folder, the window closing at once. Without the server the draft stays on this computer, and the
    * user is told.
    */
  def saveAndLeave(): Unit =
    saveDraft { r =>
      if r.isLeft then
        kept = None
        keep()
        keeper.foreach(_.keptHere(draft.subject.get.trim))
    }

  private def answered(session: AccountSession): Seq[(RemoteFolder, String)] =
    if kind == ComposeKind.Reply || kind == ComposeKind.ReplyAll then
      source.flatMap(s => session.folders.iterator.find(_.id == s.key.folder.folder).map(_ -> s.key.id)).toSeq
    else Nil

  private def message(sender: Sender, to: Seq[Address], cc: Seq[Address]): OutgoingMessage =
    val e   = source.map(_.envelope)
    val now = clock.now().epochMillis
    val reply = kind == ComposeKind.Reply || kind == ComposeKind.ReplyAll
    OutgoingMessage(
      from = Seq(sender.address),
      to = to,
      cc = cc,
      subject = draft.subject.get,
      date = now,
      offset = offset(now),
      messageId = MimeWriter.messageId(crypto.random(16), sender.address.domain),
      text = draft.body.get,
      html = if draft.formatted.get then draft.html.get else None,
      attachments = draft.attachments.snapshot,
      // A draft that was an answer stays one.
      inReplyTo =
        if reply then e.flatMap(_.messageId).map(Quoting.bare)
        else if kind == ComposeKind.Draft then e.flatMap(_.inReplyTo).map(Quoting.bare)
        else None,
      references =
        if reply then e.toSeq.flatMap(x => (x.references ++ x.messageId).map(Quoting.bare)).distinct
        else if kind == ComposeKind.Draft then e.toSeq.flatMap(_.references.map(Quoting.bare))
        else Nil)

  private def parse(text: String, field: String): Either[Message, Seq[Address]] =
    if text.trim.isEmpty then Right(Nil)
    else
      // One address per part the user separated; the parser of mail reads each (a group would be a list of its own).
      val parts = Quoting.splitRecipients(text).map(p => p -> Addresses.parse(p, charsets))
      parts.find((_, found) => found.size != 1 || found.exists(a => a.local.isEmpty || a.domain.isEmpty || !a.domain.contains('.'))) match
        case Some((part, _)) => Left(Message("compose.badAddress", Seq(field, part)))
        case None            => Right(parts.flatMap(_._2))

  private def allSenders(): Seq[Sender] =
    accountStates().flatMap { a =>
      val ids = a.identities.snapshot
      val usable = if ids.nonEmpty then ids else Seq(Identity(a.name.get, a.auth.get.user, ""))
      usable.zipWithIndex.flatMap { (i, n) =>
        Addresses.parse(i.address, charsets).headOption.filter(x => x.local.nonEmpty && x.domain.nonEmpty).map { x =>
          Sender(a.id.get, n, Address(Option(i.name).filter(_.nonEmpty).orElse(x.name), x.local, x.domain), i.signature)
        }
      }
    }

  private def list(xs: Seq[Address]): String = xs.map(MimeWriter.address).mkString(", ")
  private def lower(s: String): String = s.toLowerCase(Locale.ROOT)

/** Quoting and subjects of replies and forwards (11.9): the original's text below, quoted with "> ". */
object Quoting:
  def reply(subject: String): String = if prefixed(subject, Seq("re:", "aw:")) then subject else s"Re: $subject"
  def forward(subject: String): String = if prefixed(subject, Seq("fwd:", "fw:", "wg:")) then subject else s"Fwd: $subject"

  private def prefixed(s: String, ps: Seq[String]): Boolean =
    val l = s.trim.toLowerCase(Locale.ROOT)
    ps.exists(l.startsWith)

  def quote(text: String, from: Option[Address], words: QuoteWords): String =
    val who = from.map(a => a.name.filter(_.nonEmpty).getOrElse(a.mailbox)).getOrElse("")
    val head = s"$who${words.wrote}"
    val body = lines(text).map(l => if l.startsWith(">") then s">$l" else if l.isEmpty then ">" else s"> $l").mkString("\n")
    s"\n\n$head\n$body\n"

  def forwarded(text: String, e: RemoteEnvelope, words: QuoteWords): String =
    val head = Seq(
      words.forwarded,
      s"${words.subject}: ${e.subject}",
      s"${words.from}: ${e.from.map(MimeWriter.address).mkString(", ")}",
      s"${words.to}: ${e.to.map(MimeWriter.address).mkString(", ")}") ++
      (if e.cc.nonEmpty then Seq(s"${words.cc}: ${e.cc.map(MimeWriter.address).mkString(", ")}") else Nil)
    s"\n\n${head.mkString("\n")}\n\n$text\n"

  /** The signature below the text, after the separator of RFC 3676 4.3 ("-- "), above a quote. */
  def withSignature(body: String, signature: String): String =
    val sig = s"\n\n-- \n$signature"
    if body.startsWith("\n\n") then sig + body else body + sig

  /** The text with the signature `after` in place of `before` (11.9): the block "-- " with `before` below it goes or
    * changes; without one, `after` goes above the quote or the forwarded message, or at the end. None: nothing to change,
    * as where the user changed the signature that stood there.
    */
  def swapSignature(body: String, before: String, after: String): Option[String] =
    if before == after then None
    else if before.nonEmpty then
      signatureAt(body, before).map { at =>
        val end = at + Separator.length + before.length
        if after.nonEmpty then body.substring(0, at) + Separator + after + body.substring(end)
        else
          val head = body.substring(0, at)
          (if head.endsWith("\n\n") then head.dropRight(2) else head) + body.substring(end)
      }
    else if after.isEmpty then None
    else
      val sig = Separator + after
      Some(quoteStart(body) match
        case Some(at) =>
          val head = body.substring(0, at)
          val above = if head.isEmpty || head == "\n" then "\n\n" else if head.endsWith("\n\n") then head else head.stripSuffix("\n") + "\n\n"
          above + sig + "\n\n" + body.substring(at)
        case None => body.reverse.dropWhile(_ == '\n').reverse + "\n\n" + sig)

  private val Separator = "-- \n"

  /** Where the signature block starts: "-- " on a line of its own, `signature` below it to the end of a line. */
  private def signatureAt(body: String, signature: String): Option[Int] =
    val block = Separator + signature
    val found = Iterator.iterate(body.indexOf(block))(i => body.indexOf(block, i + 1)).takeWhile(_ >= 0)
      .filter(i => (i == 0 || body.charAt(i - 1) == '\n') && (i + block.length == body.length || body.charAt(i + block.length) == '\n'))
      .toVector
    // One's own above the quote, before one that came with a forwarded message.
    val quote = quoteStart(body).getOrElse(Int.MaxValue)
    found.find(_ < quote).orElse(found.headOption)

  /** Where what an answer quotes begins: the line "… wrote:" above the first quoted line, that line itself, or the head
    * of a forwarded message.
    */
  private[presentation] def quoteStart(body: String): Option[Int] =
    // No String.split: the shared core has no regular expressions (5.3).
    val starts = 0 +: body.indices.filter(body.charAt(_) == '\n').map(_ + 1)
    val ls = starts.zip(starts.drop(1).map(_ - 1) :+ body.length).map(body.substring(_, _))
    val first = ls.indexWhere(l => l.startsWith(">") || isForwardHead(l))
    Option.when(first >= 0) {
      val line = if first > 0 && !ls(first).startsWith("-") && isWroteLine(ls(first - 1)) then first - 1 else first
      starts(line)
    }

  /** Whether a line is the head of a forwarded message, in any language of JMail: a draft may be older than the choice. */
  def isForwardHead(line: String): Boolean = QuoteWords.all.exists(_._2.forwarded == line)

  /** Whether a line says who wrote what is quoted below it, in any language of JMail. */
  def isWroteLine(line: String): Boolean =
    val end = line.trim
    QuoteWords.all.exists((_, words) => end.endsWith(words.wrote.trim))

  def bare(id: String): String = id.trim.stripPrefix("<").stripSuffix(">")

  /** Recipients as the user separated them (comma or semicolon outside quotes and angle brackets). */
  def splitRecipients(text: String): Seq[String] =
    val parts = Vector.newBuilder[String]
    val b = new StringBuilder
    var quoted = false
    var angle = 0
    text.foreach { c =>
      if c == '"' then quoted = !quoted
      if !quoted && c == '<' then angle += 1
      if !quoted && c == '>' && angle > 0 then angle -= 1
      if !quoted && angle == 0 && (c == ',' || c == ';') then
        parts += b.toString
        b.clear()
      else b.append(c)
    }
    parts += b.toString
    parts.result().map(_.trim).filter(_.nonEmpty)

  /** Text from HTML for a quote: blocks become lines, tags go, the common entities are read. Tolerant, no tree. */
  def htmlText(html: String): String =
    val out = new StringBuilder
    var i = 0
    val lowerHtml = html.toLowerCase(Locale.ROOT)
    while i < html.length do
      val c = html.charAt(i)
      if c == '<' then
        val end = html.indexOf('>', i)
        if end < 0 then i = html.length
        else
          val tag = lowerHtml.substring(i + 1, end).trim
          val name = tag.stripPrefix("/").takeWhile(ch => ch.isLetterOrDigit)
          if (name == "script" || name == "style") && !tag.startsWith("/") then
            val close = lowerHtml.indexOf(s"</$name", end)
            i = if close < 0 then html.length else html.indexOf('>', close) + 1
          else
            if Set("br", "p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "table")(name) then out.append('\n')
            else if tag.startsWith("/") && (name == "td" || name == "th") then out.append("  ") // cells stay apart
            i = end + 1
      else if c == '&' then
        val end = html.indexOf(';', i)
        val entity = if end > i && end - i < 10 then html.substring(i + 1, end) else ""
        val decoded = entity match
          case "amp" => "&"
          case "lt" => "<"
          case "gt" => ">"
          case "quot" => "\""
          case "nbsp" => " "
          case "apos" | "#39" => "'"
          case e if e.startsWith("#x") || e.startsWith("#X") =>
            scala.util.Try(Integer.parseInt(e.drop(2), 16)).toOption.filter(Character.isValidCodePoint).map(cp => new String(Character.toChars(cp))).getOrElse("")
          case e if e.startsWith("#") => e.drop(1).toIntOption.filter(Character.isValidCodePoint).map(cp => new String(Character.toChars(cp))).getOrElse("")
          case _ => ""
        if decoded.nonEmpty then
          out.append(decoded)
          i = end + 1
        else
          out.append('&')
          i += 1
      else
        out.append(if c == '\r' || c == '\n' || c == '\t' then ' ' else c)
        i += 1
    lines(out.toString).map(_.trim).mkString("\n").replace("\n\n\n", "\n\n").trim

  def mimeTypeOf(name: String): String =
    name.toLowerCase(Locale.ROOT).reverse.takeWhile(_ != '.').reverse match
      case "pdf" => "application/pdf"
      case "png" => "image/png"
      case "jpg" | "jpeg" => "image/jpeg"
      case "gif" => "image/gif"
      case "txt" => "text/plain"
      case "html" | "htm" => "text/html"
      case "zip" => "application/zip"
      case "doc" => "application/msword"
      case "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
      case "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
      case "csv" => "text/csv"
      case "ics" => "text/calendar"
      case _ => "application/octet-stream"

  private def lines(text: String): Seq[String] =
    val b = Vector.newBuilder[String]
    val cur = new StringBuilder
    var k = 0
    while k < text.length do
      val c = text.charAt(k)
      if c == '\n' then
        b += cur.toString
        cur.clear()
      else if c != '\r' then cur.append(c)
      k += 1
    b += cur.toString
    b.result()
