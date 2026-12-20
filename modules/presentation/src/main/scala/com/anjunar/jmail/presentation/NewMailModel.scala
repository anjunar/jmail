package com.anjunar.jmail.presentation

import com.anjunar.jmail.core.{Accounts, Arrival}
import com.anjunar.jmail.domain.Address
import com.anjunar.jmail.spi.{AppThread, Notification, Notifier, Scheduled, Tasks}
import com.anjunar.scalaee.property.Subscription

/** A message that just came, with where to open it. */
final case class NewMessage(key: MessageKey, from: Seq[Address], subject: String)

/** New mail on the desktop (10.7): what arrives in the inboxes within a moment becomes one notification, since a fetch
  * brings mail of several accounts in several steps. A click on it opens the message, or the inbox when there are
  * several. On the app thread.
  */
final class NewMailModel(
    accounts: Accounts,
    navigation: Navigation,
    folders: FolderTreeModel,
    notifier: Notifier,
    tasks: Tasks,
    appThread: AppThread,
    enabled: () => Boolean):
  import NewMailModel.*

  private var waiting      = Vector.empty[NewMessage]
  private var timer        = Option.empty[Scheduled]
  private var subscription = Option.empty[Subscription]

  /** Tells new mail from now on, in the words of the view; `raise` brings its window to the front after a click. */
  def announce(words: Seq[NewMessage] => Notification)(raise: () => Unit): Unit =
    subscription.foreach(_.close())
    subscription = Some(accounts.onArrival(arrived(_, words, raise)))

  /** The user is at the window: what was told is no news any more. */
  def seen(): Unit = notifier.withdraw()

  def close(): Unit =
    subscription.foreach(_.close())
    subscription = None
    timer.foreach(_.cancel())
    timer = None
    waiting = Vector.empty
    notifier.withdraw()

  private def arrived(arrival: Arrival, words: Seq[NewMessage] => Notification, raise: () => Unit): Unit =
    if enabled() then
      val folder = FolderKey(arrival.account, arrival.folder.id)
      waiting ++= arrival.messages.map(m => NewMessage(MessageKey(folder, m.entry), m.from, m.subject))
      if timer.isEmpty then
        timer = Some(tasks.schedule("new-mail", GatherMillis, () => appThread.execute(() => tell(words, raise))))

  private def tell(words: Seq[NewMessage] => Notification, raise: () => Unit): Unit =
    val news = waiting
    waiting = Vector.empty
    timer = None
    if news.nonEmpty && subscription.isDefined then
      notifier.show(words(news), () => appThread.execute { () =>
        if subscription.isDefined then
          raise()
          open(news)
      })

  /** In the unified inbox the user stays there: it holds every new message. */
  private def open(news: Vector[NewMessage]): Unit =
    if !navigation.folder.get.exists(_.unified) then
      news.map(_.key.folder).distinct match
        case Vector(one) => folders.select(one)
        case _           => folders.select(FolderKey.AllInboxes)
    if news.size == 1 then navigation.message.set(Some(news.head.key))

object NewMailModel:
  /** How long mail gathers before it is told. */
  final val GatherMillis = 1500L
