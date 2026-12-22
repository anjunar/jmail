package com.anjunar.jmail.platform.desktop

import java.nio.charset.StandardCharsets.UTF_8
import java.util.{Arrays, HexFormat}
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{Log, LogLevel, Notification, Notifier, SecretStore, Tasks}

/** Secrets in the login key chain of macOS through `security`, as in JCommander (13.1). Its interactive mode reads the
  * command from standard input, so the secret never appears in the list of processes.
  */
final class KeychainSecretStore extends SecretStore:
  import KeychainSecretStore.*

  // `-g` says the password on the error stream; `-w` would leave open whether it answers in hexadecimal.
  def load(key: String): Option[Array[Char]] =
    val found = SystemTools.run(Seq(Program, "find-generic-password", "-a", key, "-s", Service, "-g"))
    if found.ok then password(found.err) else None

  def store(key: String, secret: Array[Char]): Unit =
    val line = addCommand(key, secret)
    try if !SystemTools.run(Seq(Program, "-i"), line).ok then MailException.raise(MailError.Io("key chain: write refused"))
    finally Arrays.fill(line, 0.toByte)

  def remove(key: String): Unit =
    val _ = SystemTools.run(Seq(Program, "delete-generic-password", "-a", key, "-s", Service))

object KeychainSecretStore:
  private final val Program = "/usr/bin/security"
  private final val Service = "JMail"

  /** One line for `security -i`: add or update, the secret as UTF-8 in hexadecimal. */
  private[desktop] def addCommand(key: String, secret: Array[Char]): Array[Byte] =
    if key.exists(c => c == '"' || c == '\\' || c < ' ') then MailException.raise(MailError.Io("not a plain key"))
    val bytes = SystemTools.utf8(secret)
    val hex   = HexFormat.of().formatHex(bytes).getBytes(UTF_8)
    Arrays.fill(bytes, 0.toByte)
    val line = s"""add-generic-password -U -a "$key" -s "$Service" -X """.getBytes(UTF_8) ++ hex ++ "\n".getBytes(UTF_8)
    Arrays.fill(hex, 0.toByte)
    line

  /** What `-g` says: `password: "text"`, or `password: 0x4772C3BC  "Gr\303\274"` for what is not plain ASCII. */
  private[desktop] def password(said: Array[Byte]): Option[Array[Char]] =
    try
      String(said, UTF_8).linesIterator.collectFirst { case s"password: $value" => value }.flatMap { value =>
        if value.startsWith("0x") then
          Some(SystemTools.secret(HexFormat.of().parseHex(value.drop(2).takeWhile(c => Character.digit(c, 16) >= 0))))
        else Option.when(value.length >= 2 && value.startsWith("\"") && value.endsWith("\""))(value.substring(1, value.length - 1).toCharArray)
      }
    finally Arrays.fill(said, 0.toByte)

/** Notifications of macOS through `osascript` (13.1), until jmail_native speaks to the notification centre: the system
  * shows them, but reports no click, and none can be taken back.
  */
final class MacNotifier(tasks: Tasks, log: Log) extends Notifier:
  def show(notification: Notification, activated: () => Unit): Unit =
    tasks.worker("notifications", () =>
      try
        val said = SystemTools.run(Seq("/usr/bin/osascript", "-"), MacNotifier.script(notification).getBytes(UTF_8), timeoutSeconds = 20)
        if !said.ok then log.log(LogLevel.Warn, "notifier", s"osascript ended with ${said.exit}")
      catch case NonFatal(e) => log.log(LogLevel.Warn, "notifier", "notification failed", Some(e)))

  def withdraw(): Unit = ()

object MacNotifier:
  private[desktop] def script(n: Notification): String =
    s"display notification ${quoted(n.text)} with title ${quoted(n.title)}\n"

  /** A string of AppleScript: a stranger's subject stays text. */
  private def quoted(text: String): String =
    "\"" + text.map(c => if Character.isISOControl(c) then ' ' else c).replace("\\", "\\\\").replace("\"", "\\\"") + "\""
