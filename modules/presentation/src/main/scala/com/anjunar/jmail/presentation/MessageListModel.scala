package com.anjunar.jmail.presentation

import scala.util.control.NonFatal

import com.anjunar.jmail.core.{AccountSession, AccountStatus, Accounts}
import com.anjunar.jmail.domain.{Address, Flags, FolderRole, MailError, MailException, Message, SystemFlag, Timestamp}
import com.anjunar.jmail.spi.{AppThread, Log, LogLevel, RemoteEnvelope, RemoteFolder, Tasks}
import com.anjunar.jmail.store.{ListEntry, MailIndex, MailStore, StoreChange}
import com.anjunar.scalaee.property.{ListProperty, Property, ReadOnlyListProperty, ReadOnlyProperty, Subscription}

/** A row of the message list: an immutable value (12.4). `id` is the store's id of the entry. */
final case class MessageRow(
    id: String,
    from: Seq[Address],
    subject: String,
    date: Timestamp,
    seen: Boolean,
    flagged: Boolean,
    answered: Boolean,
    attachment: Boolean,
    size: Long)

object MessageRow:
  def of(e: ListEntry): MessageRow =
    MessageRow(
      e.id,
      e.from,
      e.subject,
      Timestamp(e.date),
      seen = (e.flags & SystemFlag.Seen.bit) != 0,
      flagged = (e.flags & SystemFlag.Flagged.bit) != 0,
      answered = (e.flags & SystemFlag.Answered.bit) != 0,
      attachment = e.attachment,
      size = e.size)

/** The message list of the chosen folder, newest first (12.4), from the local store: the newest `window` rows of the
  * index `entry_list`, read on a worker. The account session syncs the folder into the store step by step; the store's
  * bus says when the folder changed, and the list reads its window again. "More" first widens the window over what
  * the store holds, then asks the server for older messages.
  */
final class MessageListModel(
    accounts: Accounts,
    navigation: Navigation,
    store: MailStore,
    tasks: Tasks,
    appThread: AppThread,
    log: Log,
    pageSize: Int = MessageListModel.PageSize):
  import MessageListModel.*

  private val rowsOf    = ListProperty[MessageRow]()
  private val loadingOf = Property(false)
  private val moreOf    = Property(false)
  private val errorOf   = Property(Option.empty[Message])

  val rows: ReadOnlyListProperty[MessageRow]   = rowsOf
  val loading: ReadOnlyProperty[Boolean]       = loadingOf
  /** Older messages remain, in the store or on the server. */
  val more: ReadOnlyProperty[Boolean]          = moreOf
  val error: ReadOnlyProperty[Option[Message]] = errorOf

  // App thread only: the folder shown, its id in the store, the size of the window.
  private var shown      = Option.empty[(AccountSession, RemoteFolder)]
  private var local      = Option.empty[String]
  private var window     = pageSize
  private var held       = 0L
  private var remoteMore = false
  private var syncing    = false
  private var generation = 0

  private val follow: Subscription  = navigation.folder.observe(show)
  private val changes: Subscription = store.observe(changed)

  /** The envelope behind a row, from the store; `done` runs on the app thread. */
  def envelope(id: String)(done: Option[RemoteEnvelope] => Unit): Unit =
    background(s => MailIndex.envelope(id)(using s)) { r =>
      r.left.foreach(e => log.log(LogLevel.Warn, "list", s"no envelope: ${kindOf(e)}"))
      done(r.toOption.flatten)
    }

  def folder: Option[RemoteFolder] = shown.map(_._2)

  def open(row: MessageRow): Unit =
    navigation.folder.get.foreach(f => navigation.message.set(Some(MessageKey(f, row.id))))

  /** Older messages: a wider window over the store, or the next steps from the server. */
  def loadMore(): Unit =
    if held > window then
      window += pageSize
      reload()
    else
      window += pageSize
      sync(StepsPerRequest)

  /** New mail and changed flags. */
  def refresh(): Unit = sync(StepsPerRequest)

  // --- commands on rows (10.5): at once in the store, the bus redraws the list, the server follows -------------------

  def markRead(ids: Seq[String], read: Boolean): Unit = flag(ids, SystemFlag.Seen, read)

  def markFlagged(ids: Seq[String], flagged: Boolean): Unit = flag(ids, SystemFlag.Flagged, flagged)

  /** Into another folder of the same account. */
  def moveTo(ids: Seq[String], target: FolderKey): Unit =
    shown.foreach { (session, folder) =>
      if target.account == session.id && target.folder != folder.id then
        session.folders.iterator.find(_.id == target.folder).foreach(t => session.move(folder, ids, t))
    }

  /** Into the archive folder of the account, if its server names one. */
  def archive(ids: Seq[String]): Unit =
    shown.foreach { (session, folder) =>
      session.folders.iterator.find(_.role == FolderRole.Archive).filter(_.id != folder.id)
        .foreach(t => if ids.nonEmpty then session.move(folder, ids, t))
    }

  /** Into the trash; in the trash for good. */
  def delete(ids: Seq[String]): Unit = shown.foreach((session, folder) => if ids.nonEmpty then session.delete(folder, ids))

  private def flag(ids: Seq[String], flag: SystemFlag, on: Boolean): Unit =
    shown.foreach { (session, folder) =>
      val bits = Flags(flag.bit, Set.empty)
      if ids.nonEmpty then session.setFlags(folder, ids, if on then bits else Flags.empty, if on then Flags.empty else bits)
    }

  def close(): Unit =
    follow.close()
    changes.close()
    generation += 1

  private def show(key: Option[FolderKey]): Unit =
    generation += 1
    rowsOf.clear()
    moreOf.set(false)
    errorOf.set(None)
    loadingOf.set(false)
    local = None
    window = pageSize
    held = 0
    remoteMore = false
    syncing = false
    shown = key.flatMap(k =>
      accounts.session(k.account).flatMap(s => s.folders.iterator.find(_.id == k.folder).map(s -> _)))
    shown.foreach { (session, folder) =>
      // What the store holds shows at once; the sync follows.
      val mine = generation
      background(s => MailIndex.folderId(session.id, folder)(using s)) {
        case Right(Some(id)) if mine == generation =>
          local = Some(id)
          reload()
        case _ => ()
      }
      sync(StepsPerRequest)
    }

  private def sync(budget: Int): Unit =
    shown.foreach { (session, folder) =>
      if !syncing then
        syncing = true
        loadingOf.set(true)
        val mine = generation
        def next(left: Int): Unit =
          session.sync(folder, pageSize) { result =>
            if mine == generation then
              result match
                case Right(step) =>
                  remoteMore = step.more
                  if local.isEmpty then
                    local = Some(step.folder)
                    reload()
                  if step.more && step.arrived == 0 && left > 1 then next(left - 1)
                  else finish()
                case Left(error) =>
                  finish()
                  // Without a network or a login the account's row says so, and the list shows what the store holds.
                  if AccountStatus.after(error, 0).isEmpty then
                    errorOf.set(Some(Message("list.failed", Seq(kindOf(error)))))
          }
        next(budget)
    }

  private def finish(): Unit =
    syncing = false
    loadingOf.set(false)
    moreOf.set(remoteMore || held > window)

  private def changed(change: StoreChange): Unit =
    if local.exists(change.folders.contains) then reload()

  /** Reads the window and the count of the folder on a worker. */
  private def reload(): Unit =
    local.foreach { id =>
      val mine = generation
      val size = window
      background { s =>
        given com.anjunar.scalaee.orm.Session = s
        (MailIndex.top(id, size), MailIndex.count(id))
      } {
        case Right((entries, count)) if mine == generation =>
          held = count
          rowsOf.setAll(entries.map(MessageRow.of))
          moreOf.set(remoteMore || held > window)
          errorOf.set(None)
          // A message that went away is no longer open.
          navigation.message.get.foreach(m => if !entries.exists(_.id == m.id) then navigation.message.set(None))
        case Left(error) if mine == generation =>
          errorOf.set(Some(Message("list.failed", Seq(kindOf(error)))))
        case _ => ()
      }
    }

  /** `read` on a worker, `done` on the app thread. */
  private def background[A](read: com.anjunar.scalaee.orm.Session => A)(done: Either[MailError, A] => Unit): Unit =
    tasks.worker("list-read", () =>
      val result =
        try Right(store.read(read(summon[com.anjunar.scalaee.orm.Session])))
        catch
          case e: MailException => Left(e.error)
          case NonFatal(e) =>
            log.log(LogLevel.Error, "list", s"store read failed: $e", Some(e))
            Left(MailError.Io(e.toString))
      appThread.execute(() => done(result))
    )

object MessageListModel:
  final val PageSize        = 100
  /** Steps of one request that may bring nothing new (a pass over flags); then the list waits for the next request. */
  final val StepsPerRequest = 8

  private[presentation] def kindOf(error: MailError): String = error.toString.takeWhile(_ != '(')
