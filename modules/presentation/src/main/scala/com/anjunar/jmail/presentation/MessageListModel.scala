package com.anjunar.jmail.presentation

import scala.util.control.NonFatal

import com.anjunar.jmail.core.{AccountSession, AccountStatus, Accounts}
import com.anjunar.jmail.domain.{Address, Flags, FolderRole, MailError, MailException, Message, SystemFlag, Timestamp}
import com.anjunar.jmail.spi.{AppThread, Log, LogLevel, RemoteEnvelope, RemoteFolder, Tasks}
import com.anjunar.jmail.store.{ListEntry, MailIndex, MailStore, StoreChange}
import com.anjunar.scalaee.property.{ListProperty, Property, ReadOnlyListProperty, ReadOnlyProperty, Subscription, computed}

/** A row of the message list: an immutable value (12.4). `id` is the store's id of the entry; `account` and `folder`
  * (the backend's key) say where it lives, which in the unified inbox differs from row to row.
  */
final case class MessageRow(
    id: String,
    from: Seq[Address],
    subject: String,
    date: Timestamp,
    seen: Boolean,
    flagged: Boolean,
    answered: Boolean,
    attachment: Boolean,
    size: Long,
    account: String = "",
    folder: String = "")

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

/** The message list of the chosen folder, or of the inboxes of all accounts together, newest first (12.4), from the
  * local store: the newest `window` rows of the index `entry_list`, read on a worker. The account sessions sync the
  * folders into the store step by step; the store's bus says when a folder changed, and the list reads its window
  * again. "More" first widens the window over what the store holds, then asks the servers for older messages.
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
  private val unifiedOf = Property(false)

  val rows: ReadOnlyListProperty[MessageRow]   = rowsOf
  val loading: ReadOnlyProperty[Boolean]       = loadingOf
  /** Older messages remain, in the store or on the server. */
  val more: ReadOnlyProperty[Boolean]          = moreOf
  val error: ReadOnlyProperty[Option[Message]] = errorOf
  /** The list spans several accounts: its rows carry the account's mark (DESIGN.md 7.4). */
  val unified: ReadOnlyProperty[Boolean]       = unifiedOf

  private type Target = (AccountSession, RemoteFolder)

  // App thread only: the folders shown, by their ids in the store, the size of the window.
  private var shown      = Vector.empty[Target]
  private var local      = Map.empty[String, Target]
  private var window     = pageSize
  private var held       = 0L
  private var remoteMore = Set.empty[(String, String)]
  private var running    = Set.empty[(String, String)]
  private var generation = 0
  private var inboxWatch = Option.empty[Subscription]

  /** The inbox of every account whose folders are known, for the unified inbox. */
  private val inboxes: ReadOnlyProperty[Vector[Target]] = computed {
    accounts.sessions().snapshot.flatMap(s => s.folders().snapshot.find(_.role == FolderRole.Inbox).map(f => (s, f)))
  }

  private val follow: Subscription  = navigation.folder.observe(show)
  private val changes: Subscription = store.observe(changed)

  /** The envelope behind a row, from the store; `done` runs on the app thread. */
  def envelope(id: String)(done: Option[RemoteEnvelope] => Unit): Unit =
    background(s => MailIndex.envelope(id)(using s)) { r =>
      r.left.foreach(e => log.log(LogLevel.Warn, "list", s"no envelope: ${kindOf(e)}"))
      done(r.toOption.flatten)
    }

  def open(row: MessageRow): Unit =
    if shown.nonEmpty then navigation.message.set(Some(MessageKey(FolderKey(row.account, row.folder), row.id)))

  /** Older messages: a wider window over the store, or the next steps from the servers. */
  def loadMore(): Unit =
    if held > window then
      window += pageSize
      reload()
    else
      window += pageSize
      sync(StepsPerRequest, shown)

  /** New mail and changed flags. */
  def refresh(): Unit = sync(StepsPerRequest, shown)

  // --- commands on rows (10.5): at once in the store, the bus redraws the list, the server follows -------------------

  def markRead(ids: Seq[String], read: Boolean): Unit = flag(ids, SystemFlag.Seen, read)

  def markFlagged(ids: Seq[String], flagged: Boolean): Unit = flag(ids, SystemFlag.Flagged, flagged)

  /** Into another folder of the same account. */
  def moveTo(ids: Seq[String], target: FolderKey): Unit =
    byFolder(ids).foreach { case ((session, folder), mine) =>
      if target.account == session.id && target.folder != folder.id then
        session.folders.iterator.find(_.id == target.folder).foreach(t => session.move(folder, mine, t))
    }

  /** Into the archive folder of each row's account, if its server names one. */
  def archive(ids: Seq[String]): Unit =
    byFolder(ids).foreach { case ((session, folder), mine) =>
      session.folders.iterator.find(_.role == FolderRole.Archive).filter(_.id != folder.id)
        .foreach(t => session.move(folder, mine, t))
    }

  /** Into the trash; in the trash for good. */
  def delete(ids: Seq[String]): Unit = byFolder(ids).foreach { case ((session, folder), mine) => session.delete(folder, mine) }

  private def flag(ids: Seq[String], flag: SystemFlag, on: Boolean): Unit =
    val bits = Flags(flag.bit, Set.empty)
    byFolder(ids).foreach { case ((session, folder), mine) =>
      session.setFlags(folder, mine, if on then bits else Flags.empty, if on then Flags.empty else bits)
    }

  /** The rows asked for, by the folder they live in. */
  private def byFolder(ids: Seq[String]): Vector[(Target, Seq[String])] =
    val wanted = ids.toSet
    rowsOf.snapshot.filter(r => wanted(r.id)).groupBy(r => (r.account, r.folder)).toVector.flatMap { case ((a, f), rs) =>
      shown.find(t => t._1.id == a && t._2.id == f).map(_ -> rs.map(_.id))
    }

  def close(): Unit =
    follow.close()
    changes.close()
    inboxWatch.foreach(_.close())
    inboxWatch = None
    generation += 1

  private def show(key: Option[FolderKey]): Unit =
    generation += 1
    inboxWatch.foreach(_.close())
    inboxWatch = None
    rowsOf.clear()
    moreOf.set(false)
    errorOf.set(None)
    loadingOf.set(false)
    shown = Vector.empty
    local = Map.empty
    window = pageSize
    held = 0
    remoteMore = Set.empty
    running = Set.empty
    unifiedOf.set(key.exists(_.unified))
    key.foreach { k =>
      if k.unified then inboxWatch = Some(inboxes.observe(retarget))
      else retarget(accounts.session(k.account).flatMap(s => s.folders.iterator.find(_.id == k.folder).map(s -> _)).toVector)
    }

  /** The folders shown change: an account came, went, or listed its folders. What the store holds shows at once; the
    * sync of each new folder follows.
    */
  private def retarget(targets: Vector[Target]): Unit =
    val added   = targets.filterNot(t => shown.exists(same(_, t)))
    val removed = shown.exists(t => !targets.exists(same(_, t)))
    shown = targets
    local = local.filter((_, t) => targets.exists(same(_, t)))
    val mine = generation
    added.foreach { (session, folder) =>
      background(s => MailIndex.folderId(session.id, folder)(using s)) {
        case Right(Some(id)) if mine == generation && shown.exists(same(_, (session, folder))) =>
          local += id -> (session, folder)
          reload()
        case _ => ()
      }
    }
    if removed then reload()
    sync(StepsPerRequest, added)

  private def same(a: Target, b: Target): Boolean = a._1.id == b._1.id && a._2.id == b._2.id

  private def sync(budget: Int, which: Vector[Target]): Unit =
    which.foreach { (session, folder) =>
      val key = session.id -> folder.id
      if !running(key) then
        running += key
        loadingOf.set(true)
        val mine = generation
        def next(left: Int): Unit =
          session.sync(folder, pageSize) { result =>
            if mine == generation then
              result match
                case Right(step) =>
                  remoteMore = if step.more then remoteMore + key else remoteMore - key
                  if !local.contains(step.folder) && shown.exists(same(_, (session, folder))) then
                    local += step.folder -> (session, folder)
                    reload()
                  if step.more && step.arrived == 0 && left > 1 then next(left - 1)
                  else finish(key)
                case Left(error) =>
                  finish(key)
                  // Without a network or a login the account's row says so, and the list shows what the store holds.
                  if AccountStatus.after(error, 0).isEmpty then
                    errorOf.set(Some(Message("list.failed", Seq(kindOf(error)))))
          }
        next(budget)
    }

  private def finish(key: (String, String)): Unit =
    running -= key
    loadingOf.set(running.nonEmpty)
    moreOf.set(remoteMore.nonEmpty || held > window)

  private def changed(change: StoreChange): Unit =
    if change.folders.exists(local.contains) then reload()

  /** Reads the window and the count of the folders on a worker. */
  private def reload(): Unit =
    if local.nonEmpty then
      val mine   = generation
      val size   = window
      val owners = local
      val ids    = owners.keys.toVector.sorted
      background { s =>
        given com.anjunar.scalaee.orm.Session = s
        (MailIndex.top(ids, size), MailIndex.count(ids))
      } {
        case Right((entries, count)) if mine == generation =>
          held = count
          rowsOf.setAll(entries.flatMap(e =>
            owners.get(e.folder).map((session, f) => MessageRow.of(e).copy(account = session.id, folder = f.id))))
          moreOf.set(remoteMore.nonEmpty || held > window)
          errorOf.set(None)
          // A message that went away is no longer open.
          navigation.message.get.foreach(m => if !entries.exists(_.id == m.id) then navigation.message.set(None))
        case Left(error) if mine == generation =>
          errorOf.set(Some(Message("list.failed", Seq(kindOf(error)))))
        case _ => ()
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
