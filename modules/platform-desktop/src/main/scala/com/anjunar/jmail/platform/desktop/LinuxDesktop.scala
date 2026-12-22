package com.anjunar.jmail.platform.desktop

import java.util.Arrays
import java.util.concurrent.TimeUnit
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{Log, LogLevel, Notification, Notifier, SecretStore, Tasks}

/** Secrets in the Secret Service of the session (GNOME Keyring, KWallet) through `secret-tool` of libsecret, as in
  * JCommander (13.1).
  */
final class LibsecretStore extends SecretStore:
  import LibsecretStore.*

  def load(key: String): Option[Array[Char]] =
    val found = SystemTools.run(Seq("secret-tool", "lookup") ++ attributes(key))
    Option.when(found.ok && found.out.nonEmpty)(SystemTools.secret(found.out))

  def store(key: String, secret: Array[Char]): Unit =
    val bytes = SystemTools.utf8(secret)
    try
      if !SystemTools.run(Seq("secret-tool", "store", s"--label=JMail: $key") ++ attributes(key), bytes).ok then
        MailException.raise(MailError.Io("secret service: write refused"))
    finally Arrays.fill(bytes, 0.toByte)

  def remove(key: String): Unit =
    val _ = SystemTools.run(Seq("secret-tool", "clear") ++ attributes(key))

object LibsecretStore:
  def attributes(key: String): Seq[String] = Seq("application", "jmail", "key", key)

/** Notifications of the Linux desktops (`org.freedesktop.Notifications`) and the number on the button in the taskbar
  * (the Unity LauncherEntry signal, which Plasma, Dash to Dock and Plank follow), over one [[SessionBus]] connection that
  * lives as long as the program: a desktop forgets the number once the connection that sent it is gone. A click on a
  * notification comes back as the signal `ActionInvoked`. The work runs on one worker at a time, in order.
  */
final class LinuxNotifier(tasks: Tasks, log: Log, connect: () => Option[SessionBus] = () => SessionBus.connect()) extends Notifier:
  import LinuxNotifier.*

  // Guarded by `work`.
  private val work    = scala.collection.mutable.Queue[() => Unit]()
  private var working = false

  // Only in the work, but for `shown` and `activated`, which the bus's reader reads.
  private var bus         = Option.empty[SessionBus]
  private var lastAttempt = Option.empty[Long]
  @volatile private var shown     = 0
  @volatile private var activated = () => ()

  def show(notification: Notification, onClick: () => Unit): Unit = submit {
    connection().foreach { c =>
      activated = onClick
      val reply = c.call(Service, Path, Service, "Notify", "susssasa{sv}i", arguments(notification, shown)).get(5, TimeUnit.SECONDS)
      shown = reply.body.headOption.collect { case id: Int => id }.getOrElse(0)
    }
  }

  def withdraw(): Unit = submit {
    if shown != 0 then
      val id = shown
      shown = 0
      bus.filter(_.isOpen).foreach(c => { val _ = c.call(Service, Path, Service, "CloseNotification", "u", Seq(id)) })
  }

  override def unread(count: Int): Unit = submit {
    connection().foreach(_.signal(LauncherPath, LauncherInterface, "Update", "sa{sv}", s"application://$DesktopFile", number(count)))
  }

  private def submit(job: => Unit): Unit = work.synchronized {
    work.enqueue(() => job)
    if !working then
      working = true
      tasks.worker("notifications", () => run())
  }

  private def run(): Unit =
    var job = next()
    while job.isDefined do
      try job.get()
      catch case NonFatal(e) => log.log(LogLevel.Warn, "notifier", "notification failed", Some(e))
      job = next()

  private def next(): Option[() => Unit] = work.synchronized {
    if work.isEmpty then
      working = false
      None
    else Some(work.dequeue())
  }

  /** The open connection, or a new one; after a failure the next attempt waits half a minute. */
  private def connection(): Option[SessionBus] =
    bus.filter(_.isOpen).orElse {
      val now = System.nanoTime()
      if lastAttempt.exists(now - _ < 30_000_000_000L) then None
      else
        lastAttempt = Some(now)
        shown = 0
        bus = connect()
        bus.foreach(_.listen(Service)(heard))
        if bus.isEmpty then log.log(LogLevel.Info, "notifier", "no session bus, no notifications")
        bus
    }

  private def heard(interface: String, name: String, body: Seq[Any]): Unit =
    if interface == Service && shown != 0 && body.headOption.contains(shown) then
      name match
        case "ActionInvoked" =>
          shown = 0
          activated()
        case "NotificationClosed" => shown = 0
        case _                    => ()

object LinuxNotifier:
  private[desktop] final val Service = "org.freedesktop.Notifications"
  private final val Path              = "/org/freedesktop/Notifications"
  private final val LauncherInterface = "com.canonical.Unity.LauncherEntry"
  private final val LauncherPath      = "/com/anjunar/jmail/launcherentry"
  /** What the packages install (project/Installers.scala). */
  private final val DesktopFile       = "jmail.desktop"

  /** The arguments of `Notify`. The text may be markup to the desktop: a stranger's subject stays text. */
  private[desktop] def arguments(n: Notification, replaces: Int): Seq[Any] =
    val text = n.text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    Seq("JMail", replaces, "jmail", n.title, text, Seq("default", "JMail"),
      Map("desktop-entry" -> SessionBus.Variant("s", "jmail"), "category" -> SessionBus.Variant("s", "email.arrived")), -1)

  private[desktop] def number(count: Int): Map[String, SessionBus.Variant] =
    Map("count" -> SessionBus.Variant("x", count.toLong), "count-visible" -> SessionBus.Variant("b", count > 0))
