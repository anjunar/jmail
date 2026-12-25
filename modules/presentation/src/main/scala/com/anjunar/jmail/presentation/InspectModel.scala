package com.anjunar.jmail.presentation

import java.io.ByteArrayOutputStream

import com.anjunar.jmail.core.{AccountSession, AccountStatus, Accounts}
import com.anjunar.jmail.domain.{FolderRole, MailError, SystemFlag}
import com.anjunar.jmail.mime.{HeaderText, MimeCharsets, MimeParser, SenderCheck, SenderDoubt}
import com.anjunar.jmail.spi.{ByteSink, PartPath, RemoteEnvelope, RemoteFolder}
import com.anjunar.scalaee.property.{Property, ReadOnlyProperty, Subscription}

/** A message as it came over the wire, for reading: its bytes, and their text with plain line ends. `head` is the
  * length of the header block in the text; `cut`: the text stops at [[MessageSource.MaxShown]] bytes, the bytes are all
  * there.
  */
final class MessageSource(val subject: String, val bytes: Array[Byte], val text: String, val head: Int, val cut: Boolean):
  def headers: String = text.substring(0, head)

object MessageSource:
  /** What a text field shows without stalling; the rest of a large message is encoded attachments. */
  final val MaxShown = 1024 * 1024

  def of(subject: String, bytes: Array[Byte], charsets: MimeCharsets): MessageSource =
    val shown = if bytes.length <= MaxShown then bytes else
      var end = MaxShown
      while end > 0 && (bytes(end) & 0xc0) == 0x80 do end -= 1 // not within a UTF-8 character
      java.util.Arrays.copyOfRange(bytes, 0, end)
    val chars = HeaderText.chars(shown, "windows-1252", charsets)
    val out   = new StringBuilder(chars.length)
    var i     = 0
    while i < chars.length do
      chars.charAt(i) match
        case '\r' => if i + 1 >= chars.length || chars.charAt(i + 1) != '\n' then out.append('\n')
        case '\u0000' => out.append('\ufffd')
        case c    => out.append(c)
      i += 1
    val text  = out.toString
    val blank = text.indexOf("\n\n")
    MessageSource(subject, bytes, text, if blank < 0 then text.length else blank + 1, shown.length < bytes.length)

/** Looks behind the open message: whether its sender seems forged (17.4), and its source. The check starts with the
  * envelope and goes on with the message's head, which carries what the user's own server found out; without a
  * connection it stays with the envelope. `own`: the user's addresses, `trusted`: those they trust.
  */
final class InspectModel(
    accounts: Accounts,
    navigation: Navigation,
    list: MessageListModel,
    charsets: MimeCharsets,
    own: () => Seq[String],
    trusted: () => Seq[String]):
  private final case class Open(envelope: RemoteEnvelope, folder: RemoteFolder, session: AccountSession)

  private val doubtsOf = Property(Vector.empty[SenderDoubt])
  /** What speaks against the sender of the open message, the gravest first. */
  val doubts: ReadOnlyProperty[Vector[SenderDoubt]] = doubtsOf

  // App thread only.
  private var current    = Option.empty[Open]
  private var generation = 0
  private val follow: Subscription = navigation.message.observe(show)

  /** The source of the open message, in full from the server; `done` on the app thread. */
  def source(done: Either[MailError, MessageSource] => Unit): Unit = current match
    case None    => done(Left(MailError.Unsupported("no open message")))
    case Some(o) => source(o)(done)

  /** The source of a message that need not be open. */
  def source(key: MessageKey)(done: Either[MailError, MessageSource] => Unit): Unit =
    val place = accounts.session(key.folder.account).flatMap(s => s.folders.iterator.find(_.id == key.folder.folder).map(s -> _))
    list.envelope(key.id) { found =>
      (found, place) match
        case (Some(envelope), Some((session, folder))) => source(Open(envelope, folder, session))(done)
        case _                                         => done(Left(MailError.Unsupported("no such message")))
    }

  private def source(of: Open)(done: Either[MailError, MessageSource] => Unit): Unit =
    load(of, PartPath.whole)(r => done(r.map(MessageSource.of(of.envelope.subject, _, charsets))))

  def close(): Unit =
    generation += 1
    follow.close()

  private def show(key: Option[MessageKey]): Unit =
    generation += 1
    current = None
    doubtsOf.set(Vector.empty)
    val mine = generation
    for
      k       <- key
      session <- accounts.session(k.folder.account)
      folder  <- session.folders.iterator.find(_.id == k.folder.folder)
    do
      list.envelope(k.id) { found =>
        if mine == generation then found.foreach { envelope =>
          val open = Open(envelope, folder, session)
          current = Some(open)
          // What the user wrote themself came over no server that could have checked it.
          val written = folder.role == FolderRole.Sent || folder.role == FolderRole.Drafts || envelope.flags.has(SystemFlag.Draft)
          if !written then check(open)
        }
      }

  private def check(open: Open): Unit =
    val e = open.envelope
    def found(headers: Option[com.anjunar.jmail.mime.Headers]) = SenderCheck.check(e.from, e.replyTo, headers, own(), trusted())
    doubtsOf.set(found(None))
    if InspectModel.inContact(open.session.status.get) then
      val mine = generation
      load(open, PartPath("HEADER")) { result =>
        if mine == generation then result.foreach { bytes =>
          // A head beyond the limits of the reader is left unread; the envelope's doubts stand.
          try doubtsOf.set(found(Some(MimeParser.parse(bytes, charsets).headers)))
          catch case _: com.anjunar.jmail.domain.MailException => ()
        }
      }

  private def load(open: Open, part: PartPath)(done: Either[MailError, Array[Byte]] => Unit): Unit =
    val buffer = ByteArrayOutputStream()
    val sink = new ByteSink:
      def write(bytes: Array[Byte], offset: Int, length: Int): Unit = buffer.write(bytes, offset, length)
    open.session.content(open.folder, open.envelope.id, part, sink)(r => done(r.map(_ => buffer.toByteArray)))

object InspectModel:
  /** Opening a message must not be what knocks at a server that is away or has refused the login. */
  private def inContact(status: AccountStatus): Boolean = status match
    case AccountStatus.Idle | AccountStatus.Connecting | AccountStatus.Connected => true
    case _ => false
