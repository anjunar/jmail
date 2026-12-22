package com.anjunar.jmail.presentation

import scala.util.control.NonFatal

import com.anjunar.jmail.core.Accounts
import com.anjunar.jmail.domain.FolderRole
import com.anjunar.jmail.spi.{AppThread, Log, LogLevel, RemoteFolder, Tasks}
import com.anjunar.jmail.store.{MailIndex, MailStore, StoreChange}
import com.anjunar.scalaee.property.{Property, ReadOnlyProperty, Subscription, computed}

/** The unread mail in the inboxes of all accounts (10.7), for the number on the icon of the taskbar: what the store holds,
  * so it stands without a network and follows every change at once, whether made here or on the server. On the app thread.
  */
final class UnreadModel(accounts: Accounts, store: MailStore, tasks: Tasks, appThread: AppThread, log: Log):
  private val countOf = Property(0)
  // One count at a time, so that an older one never comes last.
  private var running = false
  private var again   = false
  private var closed  = false

  val count: ReadOnlyProperty[Int] = countOf

  private val inboxes: ReadOnlyProperty[Vector[(String, RemoteFolder)]] = computed {
    accounts.sessions().snapshot.flatMap(s => s.folders().snapshot.filter(_.role == FolderRole.Inbox).map(s.id -> _))
  }

  private val follow: Subscription  = inboxes.observe(_ => recount())
  // Any folder: an inbox may be new to the store, and the changes of several commits come as one.
  private val changes: Subscription = store.observe((_: StoreChange) => recount())

  private def recount(): Unit =
    if !closed then
      if running then again = true
      else
        val wanted = inboxes.get
        if wanted.isEmpty then countOf.set(0)
        else
          running = true
          tasks.worker("unread-count", () =>
            val counted =
              try Some(store.read(MailIndex.unread(wanted.flatMap((account, folder) => MailIndex.folderId(account, folder)))))
              catch
                case NonFatal(e) =>
                  log.log(LogLevel.Warn, "unread", s"not counted: ${e.getClass.getSimpleName}")
                  None
            appThread.execute(() => finished(counted)))

  private def finished(counted: Option[Long]): Unit =
    running = false
    if !closed then
      if again then
        again = false
        recount()
      else counted.foreach(n => countOf.set(math.min(n, Int.MaxValue.toLong).toInt))

  def close(): Unit =
    closed = true
    follow.close()
    changes.close()
