package com.anjunar.jmail.ui.desktop

import java.time.{Instant, LocalDate, ZoneId}
import java.time.format.{DateTimeFormatter, FormatStyle}
import java.util.Locale

import com.anjunar.jmail.core.AccountStatus
import com.anjunar.jmail.domain.{Address, FolderRole, MailError, Message, Timestamp}
import com.anjunar.jmail.presentation.NewMessage
import com.anjunar.jmail.spi.Notification

/** The words of the desktop view, German for now. The catalogs of 12.9 (German and English, beside the presentation
  * module, through the translation runtime of Scala EE UI) replace this object; the keys stay.
  */
object Texts:
  private val messages: Map[String, String] = Map(
    "state.corrupt"        -> "Die Einstellungen waren beschädigt und wurden beiseitegelegt ({0}). JMail beginnt mit den Vorgaben.",
    "state.readFailed"     -> "Die Einstellungen ließen sich nicht lesen ({0}). Änderungen werden in dieser Sitzung nicht gespeichert.",
    "state.secondInstance" -> "JMail läuft schon. Änderungen werden in diesem Fenster nicht gespeichert.",
    "state.saveFailed"     -> "Die Einstellungen ließen sich nicht speichern ({0}).",
    "list.failed"          -> "Die Nachrichten ließen sich nicht laden ({0}).",
    "reader.failed"        -> "Die Nachricht ließ sich nicht laden ({0}).",
    "operation.local"      -> "Die Änderung ließ sich nicht speichern.",
    "operation.refused"    -> "Der Server hat {0} abgelehnt ({1} Nachrichten, {2}). Die Änderung ist zurückgenommen.",
    "compose.noSender"     -> "Es gibt keinen Absender: Lege zuerst ein Konto an.",
    "compose.noRecipient"  -> "Die Nachricht hat keinen Empfänger.",
    "compose.badAddress"   -> "„{1}“ ist keine gültige Adresse.",
    "compose.noHtml"       -> "Die Formatierung lässt sich nicht als E-Mail schreiben. Mit „Nur Text“ geht die Nachricht ohne sie.",
    "compose.partly"       -> "Im Text fehlt ein Teil des Entwurfs; Bilder daraus stehen bei den Anhängen. Der Server behält ihn, bis du speicherst oder sendest.",
    "account.notMoved"     -> "Die Nachrichten des bisherigen Postfachs lassen sich nicht löschen. JMail verbindet das Konto erst nach einem Neustart.",
    "account.secretStays"  -> "Das Konto „{0}“ ist entfernt, aber Windows hat sein Passwort nicht gelöscht. Es steht noch in der Anmeldeinformationsverwaltung.",
    "compose.keptHere"     -> "Der Entwurf „{0}“ ist nicht auf dem Server. Er liegt auf diesem Rechner, und JMail öffnet ihn beim nächsten Start.",
    "compose.filesGone"    -> "Diese Anhänge sind nicht mehr da: {0}.",
    "compose.noAccount"    -> "Das Konto des Absenders ist nicht offen.",
    "compose.failed"       -> "Das ging nicht ({0}).",
    "send.refused"         -> "„{0}“ wurde nicht gesendet ({1}). Die Nachricht liegt im Postausgang.",
    "send.partly"          -> "„{0}“ ist gesendet, aber nicht an {1}.",
    "send.login"           -> "„{0}“ wartet im Postausgang: Der Postausgangsserver hat die Anmeldung abgelehnt."
  )

  private val operations: Map[String, String] =
    Map("flags" -> "das Markieren", "move" -> "das Verschieben", "destroy" -> "das Löschen")

  def of(message: Message): String =
    if message.key == "operation.refused" then
      return pattern(message.copy(args = message.args.updated(0, operations.getOrElse(String.valueOf(message.args.headOption.getOrElse("")), "eine Änderung"))))
    pattern(message)

  private def pattern(message: Message): String =
    messages.get(message.key) match
      case Some(pattern) =>
        message.args.zipWithIndex.foldLeft(pattern)((text, arg) => text.replace(s"{${arg._2}}", String.valueOf(arg._1)))
      case None => message.key + message.args.mkString(" (", ", ", ")")

  val AllInboxes = "Gemeinsamer Eingang"

  def role(role: FolderRole, name: String): String = role match
    case FolderRole.Inbox   => "Posteingang"
    case FolderRole.Drafts  => "Entwürfe"
    case FolderRole.Sent    => "Gesendet"
    case FolderRole.Archive => "Archiv"
    case FolderRole.Trash   => "Papierkorb"
    case FolderRole.Junk    => "Spam"
    case FolderRole.All     => "Alle Nachrichten"
    case FolderRole.Flagged => "Markiert"
    case FolderRole.None    => name

  def status(status: AccountStatus): String = status match
    case AccountStatus.Idle                => ""
    case AccountStatus.Connecting          => "verbindet …"
    case AccountStatus.Connected           => ""
    case AccountStatus.Offline(error, _)   => s"offline (${errorText(error)})"
    case AccountStatus.LoginNeeded(_)      => "Anmeldung nötig"
    case AccountStatus.Failed(error)       => s"Fehler: ${errorText(error)}"

  def errorText(error: MailError): String = error match
    case MailError.Unreachable(_)          => "Server nicht erreichbar"
    case MailError.Timeout(_)              => "Zeitüberschreitung"
    case MailError.Untrusted(reason, _)    => s"Zertifikat nicht vertrauenswürdig: $reason"
    case MailError.AuthenticationFailed(_) => "Anmeldung abgelehnt"
    case MailError.AccessExpired(_)        => "Zugang abgelaufen"
    case MailError.ProtocolViolation(d)    => s"Protokollfehler: $d"
    case MailError.Unsupported(f)          => s"nicht unterstützt: $f"
    case other                             => other.toString.takeWhile(_ != '(')

  def sender(from: Seq[Address]): String =
    from.headOption.map(a => a.name.filter(_.trim.nonEmpty).getOrElse(a.mailbox)).getOrElse("(kein Absender)")

  /** New mail as the desktop tells it: sender and subject of one message; the number of several and who wrote. */
  def newMail(news: Seq[NewMessage]): Notification = news match
    case Seq(one) => Notification(sender(one.from), if one.subject.trim.nonEmpty then one.subject else "(kein Betreff)")
    case several =>
      val names = several.map(m => sender(m.from)).distinct
      val rest  = names.size - 3
      Notification(s"${several.size} neue E-Mails",
        "Von " + names.take(3).mkString(", ") + (if rest > 0 then s" und ${if rest == 1 then "einem weiteren" else s"$rest weiteren"}" else ""))

  def addresses(all: Seq[Address]): String =
    all.map(a => a.name.filter(_.trim.nonEmpty).fold(a.mailbox)(n => s"$n <${a.mailbox}>")).mkString(", ")

  private val zone  = ZoneId.systemDefault()
  private val time  = DateTimeFormatter.ofPattern("HH:mm", Locale.GERMANY)
  private val weekday = DateTimeFormatter.ofPattern("EEE", Locale.GERMANY)
  private val day   = DateTimeFormatter.ofPattern("d. MMM", Locale.GERMANY)
  private val year  = DateTimeFormatter.ofPattern("d. MMM yyyy", Locale.GERMANY)
  private val full  = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.SHORT).withLocale(Locale.GERMANY)

  /** As a list shows it (DESIGN.md, section 4): today the time, in the last seven days the weekday, otherwise day and
    * month, in other years with the year.
    */
  def shortDate(t: Timestamp, today: LocalDate = LocalDate.now(zone)): String =
    val at   = Instant.ofEpochMilli(t.epochMillis).atZone(zone)
    val date = at.toLocalDate
    if date == today then at.format(time)
    else if date.isBefore(today) && date.isAfter(today.minusDays(7)) then at.format(weekday)
    else if date.getYear == today.getYear then at.format(day)
    else at.format(year)

  /** Up to two initials of a name or address, for the avatar. */
  def initials(from: Seq[Address]): String =
    val name  = from.headOption.map(a => a.name.filter(_.trim.nonEmpty).getOrElse(a.local)).getOrElse("?")
    val words = name.split("""[\s._-]+""").filter(_.nonEmpty)
    val picked = if words.length >= 2 then Seq(words.head, words.last) else words.take(1).toSeq
    picked.map(w => w.codePointAt(0)).map(cp => String(Character.toChars(cp)).toUpperCase(Locale.GERMANY)).mkString

  /** The extension of a file name, for its mark (DESIGN.md, section 6). */
  def extension(name: String, mimeType: String): String =
    val dot = name.lastIndexOf('.')
    if dot > 0 && dot < name.length - 1 && name.length - dot <= 6 then name.substring(dot + 1).toUpperCase(Locale.ROOT)
    else mimeType.drop(mimeType.indexOf('/') + 1).takeWhile(_.isLetterOrDigit).take(4).toUpperCase(Locale.ROOT)

  def longDate(t: Timestamp): String =
    if t.epochMillis <= 0 then "" else Instant.ofEpochMilli(t.epochMillis).atZone(zone).format(full)

  /** The time of day, as in the footer of the composer ("Entwurf gespeichert, 14:31"). */
  def clock(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).format(time)

  def size(bytes: Long): String =
    if bytes < 1024 then s"$bytes B"
    else if bytes < 1024 * 1024 then s"${(bytes + 512) / 1024} KB"
    else f"${bytes / 1048576.0}%.1f MB"
