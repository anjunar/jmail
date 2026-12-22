package com.anjunar.jmail.platform.desktop

import java.util.Locale

import com.anjunar.jmail.spi.{Log, LogLevel, Notification, Notifier, SecretStore, Tasks}
import com.anjunar.scalaee.cdi.context.ApplicationScoped

/** The desktops JMail runs on. */
enum Desktop:
  case Windows, MacOs, Linux

object Desktop:
  val current: Desktop = of(System.getProperty("os.name", ""))

  def of(osName: String): Desktop =
    val name = osName.toLowerCase(Locale.ROOT)
    if name.startsWith("windows") then Windows else if name.startsWith("mac") || name.startsWith("darwin") then MacOs else Linux

/** The bean of the secrets: the store of this system (13.1). */
@ApplicationScoped
class DesktopSecretStore(log: Log) extends SecretStore:
  private val store: SecretStore = Desktop.current match
    case Desktop.Windows => WindowsSecretStore()
    case Desktop.MacOs   => KeptSecrets(KeychainSecretStore(), log)
    case Desktop.Linux   => KeptSecrets(LibsecretStore(), log)

  def load(key: String): Option[Array[Char]]        = store.load(key)
  def store(key: String, secret: Array[Char]): Unit = store.store(key, secret)
  def remove(key: String): Unit                     = store.remove(key)

/** The bean of the notifications: those of this system (13.1). */
@ApplicationScoped
class DesktopNotifier(tasks: Tasks, log: Log) extends Notifier:
  private val notifier: Notifier = Desktop.current match
    case Desktop.Windows => WindowsNotifier(tasks, log)
    case Desktop.MacOs   => MacNotifier(tasks, log)
    case Desktop.Linux   => LinuxNotifier(tasks, log)

  def show(notification: Notification, activated: () => Unit): Unit = notifier.show(notification, activated)
  def withdraw(): Unit                                              = notifier.withdraw()
  override def unread(count: Int): Unit                             = notifier.unread(count)

/** A Linux without a key ring, or one that is locked, takes no password: then JMail keeps it in memory until it ends,
  * and asks again at the next start. It never goes into a file.
  */
final class KeptSecrets(store: SecretStore, log: Log) extends SecretStore:
  private val kept = scala.collection.mutable.Map[String, Array[Char]]()

  def load(key: String): Option[Array[Char]] =
    synchronized(kept.get(key).map(_.clone())).orElse {
      try store.load(key)
      catch case e: com.anjunar.jmail.domain.MailException => { refused("read", e); None }
    }

  def store(key: String, secret: Array[Char]): Unit =
    try
      store.store(key, secret)
      forget(key)
    catch
      case e: com.anjunar.jmail.domain.MailException =>
        refused("write", e)
        synchronized {
          forget(key)
          kept(key) = secret.clone()
        }

  def remove(key: String): Unit =
    forget(key)
    try store.remove(key)
    catch case e: com.anjunar.jmail.domain.MailException => refused("remove", e)

  private def forget(key: String): Unit = synchronized(kept.remove(key).foreach(java.util.Arrays.fill(_, '\u0000')))

  private def refused(what: String, e: Throwable): Unit =
    log.log(LogLevel.Warn, "secrets", s"$what refused, passwords stay in memory", Some(e))
