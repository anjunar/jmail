package com.anjunar.jmail.presentation

import java.util.Locale
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.collection.mutable

import com.anjunar.jmail.core.{AccountSession, AccountStatus, Accounts}
import com.anjunar.jmail.domain.{Address, Cancel, Flags, FolderRole, MailError, Message, SystemFlag, Timestamp}
import com.anjunar.jmail.mime.{Flowed, MimeCharsets, OutgoingAttachment, TransferEncoding}
import com.anjunar.jmail.spi.{AppThread, ByteSink, PartPath, RemoteEnvelope, RemoteFolder, RemoteId, RemotePart, Scheduled, Tasks}
import com.anjunar.jmail.state.ReadingSettings
import com.anjunar.scalaee.property.{ListProperty, Property, ReadOnlyListProperty, ReadOnlyProperty, Subscription}

final case class AttachmentRow(part: String, name: String, mimeType: String, size: Long)

/** A message of the conversation shown (10.8, 11.8: a native list; the chosen one shows in the page). */
final case class ConversationRow(key: MessageKey, from: Seq[Address], date: Timestamp, seen: Boolean, role: FolderRole,
    folderName: String, current: Boolean, flagged: Boolean = false, draft: Boolean = false)

/** The native head of the reading pane (12.7): it comes from JMail, never from the message, which cannot draw there. */
final case class ReaderHeader(
    subject: String,
    from: Seq[Address],
    to: Seq[Address],
    cc: Seq[Address],
    date: Timestamp,
    attachments: Seq[AttachmentRow],
    /** A draft, which can be written on. */
    draft: Boolean = false)

/** The reading pane for one message (12.2, the part of `ConversationModel` that needs no store): the head, the page in
  * the profile `mail` and the state of external content. External images load when the setting allows them, when the
  * sender is trusted, or once on request (11.8).
  */
final class ReaderModel(
    accounts: Accounts,
    navigation: Navigation,
    list: MessageListModel,
    reading: ReadingSettings,
    trustedSenders: ListProperty[String],
    charsets: MimeCharsets,
    tasks: Tasks,
    appThread: AppThread):
  import ReaderModel.*

  private val headerOf   = Property(Option.empty[ReaderHeader])
  private val loadingOf  = Property(false)
  private val errorOf    = Property(Option.empty[Message])
  private val documentOf = Property[WebDocument](WebDocument.Blank)
  private val policyOf   = Property(RemoteContentPolicy.Blocked)
  private val remoteOf   = Property(false)
  private val linkOf     = Property(Option.empty[String])
  private val darkOf     = Property(false)

  val header: ReadOnlyProperty[Option[ReaderHeader]] = headerOf
  val loading: ReadOnlyProperty[Boolean]             = loadingOf
  val error: ReadOnlyProperty[Option[Message]]       = errorOf
  /** The message would load external content that is blocked: the bar offers to show it. */
  val remoteBlocked: ReadOnlyProperty[Boolean]       = remoteOf
  /** The last link the user clicked; the view asks where to open it (11.8). */
  val linkRequest: ReadOnlyProperty[Option[String]]  = linkOf
  /** Whether the window shows the dark theme; a text message follows it, HTML mail after `reading.darkMail`. */
  val dark: ReadOnlyProperty[Boolean]                = darkOf
  private val threadOf = ListProperty[ConversationRow]()
  /** The messages of the open message's conversation, oldest first; empty for a message on its own. */
  val conversation: ReadOnlyListProperty[ConversationRow] = threadOf

  /** The open message as the source of a reply or forward: its key, envelope and text (HTML as text). None while it
    * loads.
    */
  def composeSource: Option[ComposeSource] =
    for
      key  <- navigation.message.get
      c    <- current
      body <- c.body
    yield ComposeSource(key, c.envelope, body match
      case MailDocument.Body.Plain(t) => t
      case MailDocument.Body.Html(h)  => Quoting.htmlText(h))

  /** The open message as a draft to go on writing (11.9): its text with and without formatting and its files, loaded in
    * full, since what is saved or sent next replaces it. Images its text embeds come as files: the editor shows none of
    * them, and none is to be lost. `done` on the app thread.
    */
  def draftSource(done: Either[MailError, ComposeSource] => Unit): Unit =
    (navigation.message.get, current, parts) match
      case (Some(key), Some(c), Some(p)) =>
        val root  = p.structure.toSeq
        val html  = root.flatMap(MessageParts.body(_, preferPlain = false)).find(MessageParts.isHtml)
        val plain = root.flatMap(MessageParts.body(_, preferPlain = true)).find(MessageParts.isPlain)
        val shown = html.orElse(plain)
        val files = root.flatMap(MessageParts.attachments(_, shown))
        val embedded = root.flatMap(MessageParts.embedded).filterNot(e => files.exists(_.path == e.path))
        def load(open: List[RemotePart], loaded: Map[PartPath, Array[Byte]]): Unit = open match
          case Nil =>
            def text(part: Option[RemotePart]) = part.map(x => decodeText(x, loaded(x.path), charsets))
            val rich  = text(html).collect { case MailDocument.Body.Html(h) => h }
            val words = text(plain).collect { case MailDocument.Body.Plain(t) => t }
            done(Right(ComposeSource(key, c.envelope, words.orElse(rich.map(Quoting.htmlText)).getOrElse(""), rich,
              (files ++ embedded).map(f => OutgoingAttachment(fileName(f), f.mimeType.toLowerCase(Locale.ROOT), decodeBytes(f, loaded(f.path)))))))
          case part :: rest =>
            val sink = Collect()
            p.session.content(p.folder, p.id, part.path, sink) {
              case Right(()) => load(rest, loaded + (part.path -> sink.bytes))
              case Left(e)   => done(Left(e))
            }
        load((html ++ plain ++ files ++ embedded).toList.distinctBy(_.path), Map.empty)
      case _ => done(Left(MailError.Unsupported("no open message")))

  /** Another message of the conversation into the reading pane. */
  def openInConversation(row: ConversationRow): Unit = if !row.current then navigation.message.set(Some(row.key))

  /** Opens a message and runs `ready` once its text is there, so that it can be answered or written on. Another message
    * opened meanwhile, or a text that does not load, drops the wish; the pane says why.
    */
  def whenLoaded(key: MessageKey)(ready: () => Unit): Unit =
    val open = navigation.message.get.contains(key)
    if open && composeSource.isDefined then ready()
    else if !open || errorOf.get.isEmpty then
      waiting = Some(key -> ready)
      if !open then navigation.message.set(Some(key))

  // App thread only.
  private var waiting    = Option.empty[(MessageKey, () => Unit)]
  /** The store's ids of the folders the conversation lies in. */
  private var threadIn   = Set.empty[String]
  private var current    = Option.empty[Current]
  private var generation = 0
  private var allowOnce  = false
  private var markTimer  = Option.empty[Scheduled]
  /** While the open message could not be loaded: waits for its account to be connected again. */
  private var contact    = Option.empty[Subscription]

  /** Read on the resolver's thread: the message whose parts may be served. */
  @volatile private var parts = Option.empty[Parts]

  val content: WebContent = WebContent(
    WebProfile.Mail,
    documentOf,
    policyOf,
    new ResourceResolver:
      def resolve(url: String, cancel: Cancel): Option[WebResource] = resolvePart(url, cancel),
    new WebEvents:
      override def linkActivated(url: String): Unit = linkOf.set(Some(url))
  )

  private val follow: Subscription = navigation.message.observe(show)
  private val darkMail: Subscription = reading.darkMail.onChange((_, _) => if darkOf.get then render())
  // Trust given or taken while the message is open shows at once.
  private val trust: Subscription = trustedSenders.onChange(_ =>
    if current.exists(c => policyFor(c.envelope) != policyOf.get) then render())

  // A message of the conversation was read, flagged, moved or deleted, here or elsewhere.
  private val changes: Subscription = list.onStoreChange { folders =>
    if folders.exists(threadIn) then
      for
        key     <- navigation.message.get
        session <- accounts.session(key.folder.account)
      do showConversation(key, session)
  }

  /** The view says which theme is in force. */
  def setDark(dark: Boolean): Unit =
    if dark != darkOf.get then
      darkOf.set(dark)
      render()

  /** Shows the external content of this message, once. */
  def showRemoteOnce(): Unit =
    allowOnce = true
    render()

  /** Trusts the sender: from now on their external content shows (11.8). */
  def trustSender(): Unit =
    current.flatMap(_.envelope.from.headOption).foreach { a =>
      if !TrustedSendersModel.covers(trustedSenders.snapshot, a.mailbox) then trustedSenders.add(a.mailbox)
    }

  def linkHandled(): Unit = linkOf.set(None)

  def close(): Unit =
    markTimer.foreach(_.cancel())
    forgetContact()
    follow.close()
    darkMail.close()
    trust.close()
    changes.close()
    waiting = None
    generation += 1
    parts = None

  private def show(key: Option[MessageKey]): Unit =
    generation += 1
    allowOnce = false
    waiting = waiting.filter((wanted, _) => key.contains(wanted))
    threadIn = Set.empty
    markTimer.foreach(_.cancel())
    markTimer = None
    forgetContact()
    current = None
    parts = None
    errorOf.set(None)
    remoteOf.set(false)
    loadingOf.set(false)
    val target = for
      k       <- key
      session <- accounts.session(k.folder.account)
      folder  <- session.folders.iterator.find(_.id == k.folder.folder)
    yield (k, folder, session)
    target match
      case None =>
        headerOf.set(None)
        documentOf.set(WebDocument.Blank)
        threadOf.clear()
      case Some((k, folder, session)) =>
        // The envelope comes from the store, off the app thread.
        val mine = generation
        list.envelope(k.id) { found =>
          if mine == generation then
            found match
              case Some(envelope) =>
                showEnvelope(envelope, folder, session)
                markLater(k.id, envelope, folder, session)
                showConversation(k, session)
              case None =>
                waiting = None
                headerOf.set(None)
                documentOf.set(WebDocument.Blank)
        }

  private def showEnvelope(envelope: RemoteEnvelope, folder: RemoteFolder, session: AccountSession): Unit =
    {
        val shownPart = envelope.structure.flatMap(MessageParts.body(_, reading.preferPlainText.get))
        val files     = envelope.structure.toSeq.flatMap(MessageParts.attachments(_, shownPart))
        headerOf.set(Some(ReaderHeader(envelope.subject, envelope.from, envelope.to, envelope.cc, envelope.date, files.map(attachmentRow),
          draft = folder.role == FolderRole.Drafts || envelope.flags.has(SystemFlag.Draft))))
        val token = s"m$generation"
        parts = Some(Parts(token, session, folder, envelope.id, envelope.structure))
        current = Some(Current(token, envelope, None))
        shownPart match
          case None =>
            current = Some(Current(token, envelope, Some(MailDocument.Body.Plain(""))))
            render()
            loaded()
          case Some(part) => load(token, envelope, part, folder, session)
    }

  /** The text of the open message. Without a connection it says so, and loads again by itself once there is one. */
  private def load(token: String, envelope: RemoteEnvelope, part: RemotePart, folder: RemoteFolder, session: AccountSession): Unit =
    loadingOf.set(true)
    val mine = generation
    val sink = Collect()
    session.content(folder, envelope.id, part.path, sink) { result =>
      if mine == generation then
        loadingOf.set(false)
        result match
          case Right(()) =>
            errorOf.set(None)
            current = Some(Current(token, envelope, Some(decodeText(part, sink.bytes, charsets))))
            render()
            loaded()
          case Left(error) =>
            waiting = None
            errorOf.set(Some(Message("reader.failed", Seq(MessageListModel.kindOf(error)))))
            documentOf.set(WebDocument.Blank)
            if session.status.get != AccountStatus.Connected then
              contact = Some(session.status.onChange { (_, now) =>
                if mine == generation && contact.isDefined && now == AccountStatus.Connected then
                  forgetContact()
                  load(token, envelope, part, folder, session)
              })
    }

  /** The text is there: what waited for it. */
  private def loaded(): Unit =
    val ready = waiting
    waiting = None
    ready.foreach(_._2())

  private def forgetContact(): Unit =
    contact.foreach(_.close())
    contact = None

  /** An unread message counts as read after `reading.markReadAfter` seconds open (-1: never by itself). */
  private def markLater(entry: String, envelope: RemoteEnvelope, folder: RemoteFolder, session: AccountSession): Unit =
    val after = reading.markReadAfter.get
    if !envelope.flags.has(SystemFlag.Seen) && after >= 0 then
      val mine = generation
      def mark(): Unit =
        if mine == generation then session.setFlags(folder, Seq(entry), Flags(SystemFlag.Seen.bit, Set.empty), Flags.empty)
      if after == 0 then mark()
      else markTimer = Some(tasks.schedule("mark-read", after * 1000L, () => appThread.runOrEnqueue(() => mark())))

  private def showConversation(k: MessageKey, session: AccountSession): Unit =
    val mine = generation
    list.conversation(k.id) { items =>
      if mine == generation then
        threadIn = items.iterator.map(_.entry.folder).toSet
        if items.size < 2 then threadOf.clear()
        else
          val rows = items.map { item =>
            val role = FolderRole.values.find(_.toString == item.role).getOrElse(FolderRole.None)
            val name = session.folders.iterator.find(_.id == item.folder).flatMap(_.path.lastOption).getOrElse(item.folder)
            ConversationRow(MessageKey(FolderKey(session.id, item.folder), item.entry.id), item.entry.from,
              Timestamp(item.entry.date), (item.entry.flags & SystemFlag.Seen.bit) != 0, role, name, item.entry.id == k.id,
              flagged = (item.entry.flags & SystemFlag.Flagged.bit) != 0, draft = (item.entry.flags & SystemFlag.Draft.bit) != 0)
          }
          if threadOf.snapshot != rows then threadOf.setAll(rows)
    }

  private def render(): Unit =
    current.foreach { c =>
      c.body.foreach { body =>
        val policy = policyFor(c.envelope)
        val page   = MailDocument.page(body, c.token, policy,
          MailDocument.Look(darkOf.get, MailDocument.DarkMail.of(reading.darkMail.get)))
        policyOf.set(policy)
        remoteOf.set(page.hasRemoteContent && policy == RemoteContentPolicy.Blocked)
        documentOf.set(WebDocument.Page(page.html, MailDocument.origin(c.token)))
      }
    }

  private def policyFor(envelope: RemoteEnvelope): RemoteContentPolicy =
    if allowOnce || allowedFor(envelope) then RemoteContentPolicy.ImagesAllowed else RemoteContentPolicy.Blocked

  /** Whoever the user trusted is let through under every setting: "blocked" is the default, and the button is there. */
  private def allowedFor(envelope: RemoteEnvelope): Boolean =
    reading.remoteContent.get == "allowed" ||
      envelope.from.exists(a => TrustedSendersModel.covers(trustedSenders.snapshot, a.mailbox))

  /** On the resolver's thread: `jmail-msg://<token>/cid/<id>` to the bytes of that part, waiting for the session. */
  private def resolvePart(url: String, cancel: Cancel): Option[WebResource] =
    parts.flatMap { p =>
      val prefix = MailDocument.origin(p.token) + "cid/"
      if !url.startsWith(prefix) then None
      else
        val contentId = percentDecoded(url.substring(prefix.length))
        p.structure.flatMap(MessageParts.byContentId(_, contentId)).flatMap { part =>
          val sink  = Collect()
          val done  = CountDownLatch(1)
          var bytes = Option.empty[Array[Byte]]
          p.session.content(p.folder, p.id, part.path, sink) { result =>
            bytes = result.toOption.map(_ => decodeBytes(part, sink.bytes))
            done.countDown()
          }
          var waited = 0
          while !done.await(100, TimeUnit.MILLISECONDS) && !cancel.isCancelled && waited < ResolveTimeoutMillis do waited += 100
          bytes.map(WebResource(part.mimeType.toLowerCase(Locale.ROOT), _))
        }
    }

object ReaderModel:
  final val ResolveTimeoutMillis = 30000

  private final case class Current(token: String, envelope: RemoteEnvelope, body: Option[MailDocument.Body])
  private final case class Parts(token: String, session: AccountSession, folder: RemoteFolder, id: RemoteId, structure: Option[RemotePart])

  /** Collects the bytes of a part; written on the session's worker, read after its callback. */
  private final class Collect extends ByteSink:
    private val buffer = mutable.ArrayBuilder.ofByte()
    def write(bytes: Array[Byte], offset: Int, length: Int): Unit = synchronized {
      var i = offset
      while i < offset + length do
        buffer += bytes(i)
        i += 1
    }
    def bytes: Array[Byte] = synchronized(buffer.result())

  private def attachmentRow(p: RemotePart): AttachmentRow =
    AttachmentRow(p.path.value, p.filename.orElse(p.params.get("name")).getOrElse(""), p.mimeType.toLowerCase(Locale.ROOT), p.size)

  /** A name for a file that has none: what it is, and the ending of its kind. */
  private def fileName(p: RemotePart): String =
    p.filename.orElse(p.params.get("name")).filter(_.nonEmpty).getOrElse {
      val kind = p.mimeType.toLowerCase(Locale.ROOT)
      if kind == "message/rfc822" then "message.eml"
      else if kind.startsWith("image/") then s"Bild.${kind.stripPrefix("image/").takeWhile(_.isLetterOrDigit)}"
      else "Datei"
    }

  /** The transfer encoding undone. */
  private[presentation] def decodeBytes(part: RemotePart, raw: Array[Byte]): Array[Byte] =
    part.encoding.map(_.toLowerCase(Locale.ROOT)) match
      case Some("base64")           => TransferEncoding.base64(raw, 0, raw.length).bytes
      case Some("quoted-printable") => TransferEncoding.quotedPrintable(raw, 0, raw.length).bytes
      case _                        => raw

  /** A text part as text: transfer encoding, character set, `format=flowed` (RFC 3676). */
  private[presentation] def decodeText(part: RemotePart, raw: Array[Byte], charsets: MimeCharsets): MailDocument.Body =
    val bytes  = decodeBytes(part, raw)
    val params = part.params.map((k, v) => k.toLowerCase(Locale.ROOT) -> v)
    val text   = charsets.text(bytes, params.getOrElse("charset", "us-ascii"))
    if part.mimeType.equalsIgnoreCase("text/html") then MailDocument.Body.Html(text)
    else if params.get("format").exists(_.equalsIgnoreCase("flowed")) then
      MailDocument.Body.Plain(Flowed.join(text, params.get("delsp").exists(_.equalsIgnoreCase("yes"))))
    else MailDocument.Body.Plain(text)

  /** `%3C` and the like in a `cid:` reference, as RFC 2392 allows. */
  private[presentation] def percentDecoded(s: String): String =
    if s.indexOf('%') < 0 then s
    else
      val out = java.io.ByteArrayOutputStream()
      var i   = 0
      while i < s.length do
        if s(i) == '%' && hex(s, i + 1) >= 0 && hex(s, i + 2) >= 0 then
          out.write(hex(s, i + 1) * 16 + hex(s, i + 2))
          i += 3
        else
          out.writeBytes(s.substring(i, i + 1).getBytes(java.nio.charset.StandardCharsets.UTF_8))
          i += 1
      String(out.toByteArray, java.nio.charset.StandardCharsets.UTF_8)

  private def hex(s: String, i: Int): Int =
    if i >= s.length then -1 else Character.digit(s(i), 16)
