package com.anjunar.jmail.presentation

import com.anjunar.jmail.core.Accounts
import com.anjunar.jmail.domain.{MailError, Timestamp}
import com.anjunar.jmail.spi.Clock
import com.anjunar.scalaee.property.{Property, ReadOnlyProperty}

/** How the last fetch ended: when, and the accounts (their ids) that brought nothing because of an error. */
final case class FetchResult(at: Timestamp, failed: Seq[String])

/** Fetching mail by hand (`app.syncAll`, 12.5): the inbox of every account, and the folder on screen. One fetch at a
  * time; a second request while it runs is part of it. On the app thread.
  */
final class FetchModel(accounts: Accounts, navigation: Navigation, clock: Clock, refreshList: () => Unit):
  private val runningOf = Property(false)
  private val lastOf    = Property(Option.empty[FetchResult])
  private var closed    = false

  val running: ReadOnlyProperty[Boolean]          = runningOf
  val last: ReadOnlyProperty[Option[FetchResult]] = lastOf

  def fetch(): Unit =
    val sessions = accounts.sessions.snapshot
    if !closed && !runningOf.get && sessions.nonEmpty then
      runningOf.set(true)
      val shown  = navigation.folder.get.filterNot(_.unified)
      var left   = sessions.size
      var failed = Vector.empty[String]
      sessions.foreach { session =>
        session.fetch(shown.filter(_.account == session.id).map(_.folder)) { result =>
          // Cancelled: the account was closed or changed meanwhile.
          if result.left.exists(_ != MailError.Cancelled) then failed :+= session.id
          left -= 1
          if left == 0 && !closed then
            lastOf.set(Some(FetchResult(clock.now(), failed)))
            runningOf.set(false)
            // A folder the store did not know before shows its rows only after a sync of the list.
            if failed.size < sessions.size then refreshList()
        }
      }

  def close(): Unit = closed = true
