package com.anjunar.jmail.ui.desktop

import java.text.NumberFormat
import java.time.{Instant, LocalDate, ZoneId}
import java.time.format.{DateTimeFormatter, FormatStyle}
import java.util.Locale

import com.anjunar.jmail.domain.{Address, FolderRole, MailError, Message, Timestamp}
import com.anjunar.jmail.presentation.NewMessage
import com.anjunar.jmail.spi.Notification
import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18n, I18nRuntime, RuntimeMessage, i18n, i18nc}

/** The words of the desktop view that several places share, and those for the messages of the model (12.9): the keys
  * the model names become `i18n"..."` messages here, translated by the languages in [[Languages.all]].
  */
object Texts:
  def of(message: Message)(using I18nRuntime): String = forKey(message).now

  /** The text of a message of the model. A key without one shows as it is. */
  private[desktop] def forKey(message: Message): RuntimeMessage =
    def arg(index: Int): String = message.args.lift(index).fold("")(String.valueOf)
    message.key match
      case "state.corrupt" =>
        val file = arg(0)
        i18n"The settings were damaged and have been set aside ($file). JMail starts with the defaults."
      case "state.readFailed" =>
        val reason = arg(0)
        i18n"The settings could not be read ($reason). Changes are not saved in this session."
      case "state.secondInstance" => i18n"JMail is already running. Changes made in this window are not saved."
      case "state.saveFailed" =>
        val reason = arg(0)
        i18n"The settings could not be saved ($reason)."
      case "list.failed" =>
        val reason = arg(0)
        i18n"The messages could not be loaded ($reason)."
      case "reader.failed" =>
        val reason = arg(0)
        i18n"The message could not be loaded ($reason)."
      case "operation.local" => i18n"The change could not be saved."
      case "operation.refused" =>
        val count  = arg(1).toLongOption.getOrElse(0L)
        val reason = arg(2)
        arg(0) match
          case "move"    => i18n"The server refused to move $count messages ($reason). The change has been undone."
          case "destroy" => i18n"The server refused to delete $count messages ($reason). The change has been undone."
          case _         => i18n"The server refused to mark $count messages ($reason). The change has been undone."
      case "compose.noSender"    => i18n"There is no sender: add an account first."
      case "compose.noRecipient" => i18n"The message has no recipient."
      case "compose.badAddress" =>
        val address = arg(1)
        i18n"“$address” is not a valid address."
      case "compose.noHtml" => i18n"The formatting cannot be written as an email. With “Plain text” the message goes without it."
      case "compose.partly" =>
        i18n"Part of the draft is missing from the text; its images are with the attachments. The server keeps the draft until you save or send."
      case "account.notMoved" =>
        i18n"The messages of the previous mailbox cannot be deleted. JMail connects the account only after a restart."
      case "account.secretStays" =>
        val name = arg(0)
        i18n"The account “$name” has been removed, but Windows did not delete its password. It is still in the Credential Manager."
      case "compose.keptHere" =>
        val subject = arg(0)
        i18n"The draft “$subject” is not on the server. It is on this computer, and JMail opens it at the next start."
      case "compose.filesGone" =>
        val files = arg(0)
        i18n"These attachments are no longer there: $files."
      case "compose.noAccount" => i18n"The sender's account is not open."
      case "compose.failed" =>
        val reason = arg(0)
        i18n"That did not work ($reason)."
      case "send.refused" =>
        val subject = arg(0)
        val reason  = arg(1)
        i18n"“$subject” was not sent ($reason). The message is in the outbox."
      case "send.partly" =>
        val subject    = arg(0)
        val recipients = arg(1)
        i18n"“$subject” has been sent, but not to $recipients."
      case "send.login" =>
        val subject = arg(0)
        i18n"“$subject” is waiting in the outbox: the outgoing server refused the login."
      case key => I18n.literal(key + message.args.mkString(" (", ", ", ")"))

  def allInboxes(using I18nRuntime): String = i18n"All inboxes".now
  def noSubject(using I18nRuntime): String  = i18n"(no subject)".now

  def role(role: FolderRole, name: String)(using I18nRuntime): String = role match
    case FolderRole.Inbox   => i18n"Inbox".now
    case FolderRole.Drafts  => i18n"Drafts".now
    case FolderRole.Sent    => i18n"Sent".now
    case FolderRole.Archive => i18nc"Archive"("folder").now
    case FolderRole.Trash   => i18n"Trash".now
    case FolderRole.Junk    => i18n"Junk".now
    case FolderRole.All     => i18n"All messages".now
    case FolderRole.Flagged => i18n"Flagged".now
    case FolderRole.None    => name

  def errorText(error: MailError)(using I18nRuntime): String = error match
    case MailError.Unreachable(_)          => i18n"Server unreachable".now
    case MailError.Timeout(_)              => i18n"Timed out".now
    case MailError.Untrusted(reason, _)    => i18n"Certificate not trusted: $reason".now
    case MailError.AuthenticationFailed(_) => i18n"Login refused".now
    case MailError.AccessExpired(_)        => i18n"Access expired".now
    case MailError.ProtocolViolation(detail) => i18n"Protocol error: $detail".now
    case MailError.Unsupported(feature)    => i18n"Not supported: $feature".now
    case other                             => other.toString.takeWhile(_ != '(')

  /** A command with its keys, as a tooltip shows it: "Reply (Ctrl+R)". */
  def withKeys(name: String, keys: String): String = s"$name ($keys)"

  private val mac = System.getProperty("os.name", "").startsWith("Mac")

  /** "Ctrl+R", "Ctrl+Shift+R", with the names this language's keyboards print; "⇧⌘R" on macOS. */
  def ctrl(key: String, shift: Boolean = false)(using I18nRuntime): String =
    if mac then (if shift then "⇧⌘" else "⌘") + key
    else (Seq(i18nc"Ctrl"("key").now) ++ Option.when(shift)(i18nc"Shift"("key").now) :+ key).mkString("+")

  def enterKey(using I18nRuntime): String = i18nc"Enter"("key").now

  def sender(from: Seq[Address])(using I18nRuntime): String =
    from.headOption.map(a => a.name.filter(_.trim.nonEmpty).getOrElse(a.mailbox)).getOrElse(i18n"(no sender)".now)

  /** New mail as the desktop tells it: sender and subject of one message; the number of several and who wrote. */
  def newMail(news: Seq[NewMessage])(using I18nRuntime): Notification = news match
    case Seq(one) => Notification(sender(one.from), if one.subject.trim.nonEmpty then one.subject else noSubject)
    case several =>
      val all   = several.map(m => sender(m.from)).distinct
      val names = all.take(3).mkString(", ")
      val who =
        val count = all.size - 3
        if count > 0 then i18n"From $names and $count more" else i18n"From $names"
      val count = several.size
      Notification(i18n"$count new emails".now, who.now)

  def addresses(all: Seq[Address]): String =
    all.map(a => a.name.filter(_.trim.nonEmpty).fold(a.mailbox)(n => s"$n <${a.mailbox}>")).mkString(", ")

  private val zone = ZoneId.systemDefault()

  private def locale(using runtime: I18nRuntime): Locale = Languages.javaLocale(runtime.locale.get)

  /** As a list shows it (DESIGN.md, section 4): today the time, in the last seven days the weekday, otherwise day and
    * month, in other years with the year.
    */
  def shortDate(t: Timestamp, today: LocalDate = LocalDate.now(zone))(using I18nRuntime): String =
    val at   = Instant.ofEpochMilli(t.epochMillis).atZone(zone)
    val date = at.toLocalDate
    if date == today then clock(t.epochMillis)
    else if date.isBefore(today) && date.isAfter(today.minusDays(7)) then at.format(DateTimeFormatter.ofPattern("EEE", locale))
    else at.format(DateTimeFormatter.ofLocalizedPattern(if date.getYear == today.getYear then "MMMd" else "yMMMd").withLocale(locale))

  /** Up to two initials of a name or address, for the avatar. */
  def initials(from: Seq[Address]): String =
    val name  = from.headOption.map(a => a.name.filter(_.trim.nonEmpty).getOrElse(a.local)).getOrElse("?")
    val words = name.split("""[\s._-]+""").filter(_.nonEmpty)
    val picked = if words.length >= 2 then Seq(words.head, words.last) else words.take(1).toSeq
    picked.map(w => w.codePointAt(0)).map(cp => String(Character.toChars(cp)).toUpperCase(Locale.ROOT)).mkString

  /** The extension of a file name, for its mark (DESIGN.md, section 6). */
  def extension(name: String, mimeType: String): String =
    val dot = name.lastIndexOf('.')
    if dot > 0 && dot < name.length - 1 && name.length - dot <= 6 then name.substring(dot + 1).toUpperCase(Locale.ROOT)
    else mimeType.drop(mimeType.indexOf('/') + 1).takeWhile(_.isLetterOrDigit).take(4).toUpperCase(Locale.ROOT)

  def longDate(t: Timestamp)(using I18nRuntime): String =
    if t.epochMillis <= 0 then ""
    else
      val full = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.SHORT).withLocale(locale)
      Instant.ofEpochMilli(t.epochMillis).atZone(zone).format(full)

  /** The time of day, as in the footer of the composer ("Draft saved, 14:31"). */
  def clock(millis: Long)(using I18nRuntime): String =
    Instant.ofEpochMilli(millis).atZone(zone).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

  def size(bytes: Long)(using I18nRuntime): String =
    if bytes < 1024 then s"$bytes B"
    else if bytes < 1024 * 1024 then s"${(bytes + 512) / 1024} KB"
    else
      val number = NumberFormat.getNumberInstance(locale)
      number.setMinimumFractionDigits(1)
      number.setMaximumFractionDigits(1)
      s"${number.format(bytes / 1048576.0)} MB"
