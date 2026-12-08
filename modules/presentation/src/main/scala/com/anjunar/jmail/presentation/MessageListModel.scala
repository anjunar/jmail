package com.anjunar.jmail.presentation

import scala.collection.mutable

import com.anjunar.jmail.core.{AccountSession, Accounts, FolderPage}
import com.anjunar.jmail.domain.{Address, Flags, MailError, Message, SystemFlag, Timestamp}
import com.anjunar.jmail.spi.{RemoteEnvelope, RemoteFolder, SyncToken}
import com.anjunar.scalaee.property.{ListProperty, Property, ReadOnlyListProperty, ReadOnlyProperty, Subscription}

/** A row of the message list: an immutable value (12.4). */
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
  def of(e: RemoteEnvelope): MessageRow =
    MessageRow(
      e.id.value,
      e.from,
      e.subject,
      e.date,
      seen = e.flags.has(SystemFlag.Seen),
      flagged = e.flags.has(SystemFlag.Flagged),
      answered = e.flags.has(SystemFlag.Answered),
      attachment = e.structure.exists(s => MessageParts.attachments(s, MessageParts.body(s, preferPlain = false)).nonEmpty),
      size = e.size)

/** The message list of the chosen folder, newest first (12.4), here still without the store (XR-M8): the rows come page
  * by page from the account session and live in memory. With the store, the index of ids and the page cache take over;
  * the holders stay the same.
  */
final class MessageListModel(accounts: Accounts, navigation: Navigation, pageSize: Int = MessageListModel.PageSize):
  import MessageListModel.*

  private val rowsOf    = ListProperty[MessageRow]()
  private val loadingOf = Property(false)
  private val moreOf    = Property(false)
  private val errorOf   = Property(Option.empty[Message])

  val rows: ReadOnlyListProperty[MessageRow] = rowsOf
  val loading: ReadOnlyProperty[Boolean]     = loadingOf
  /** Older messages remain on the server. */
  val more: ReadOnlyProperty[Boolean]        = moreOf
  val error: ReadOnlyProperty[Option[Message]] = errorOf

  // App thread only: the folder shown, its envelopes, the token of the next step.
  private var shown      = Option.empty[(AccountSession, RemoteFolder)]
  private val envelopes  = mutable.Map[String, RemoteEnvelope]()
  private var token      = Option.empty[SyncToken]
  private var generation = 0

  private val follow: Subscription = navigation.folder.observe(show)

  /** The envelope behind a row: the reader takes header and structure from it. */
  def envelope(id: String): Option[RemoteEnvelope] = envelopes.get(id)

  def folder: Option[RemoteFolder] = shown.map(_._2)

  def open(row: MessageRow): Unit =
    navigation.folder.get.foreach(f => navigation.message.set(Some(MessageKey(f, row.id))))

  /** Older messages: steps until some arrive or the round ends. */
  def loadMore(): Unit = step(StepsPerRequest)

  /** New mail and changed flags. */
  def refresh(): Unit = step(StepsPerRequest)

  def close(): Unit =
    follow.close()
    generation += 1

  private def show(key: Option[FolderKey]): Unit =
    generation += 1
    envelopes.clear()
    token = None
    rowsOf.clear()
    moreOf.set(false)
    errorOf.set(None)
    loadingOf.set(false)
    shown = key.flatMap(k =>
      accounts.session(k.account).flatMap(s => s.folders.iterator.find(_.id == k.folder).map(s -> _)))
    if shown.isDefined then step(StepsPerRequest)

  private def step(budget: Int): Unit =
    shown.foreach { (session, folder) =>
      if !loadingOf.get then
        loadingOf.set(true)
        val mine = generation
        def next(left: Int): Unit =
          session.browse(folder, token, pageSize) { result =>
            if mine == generation then
              result match
                case Right(page) =>
                  apply(page)
                  if page.more && page.envelopes.isEmpty && left > 1 then next(left - 1)
                  else loadingOf.set(false)
                case Left(error) =>
                  loadingOf.set(false)
                  errorOf.set(Some(Message("list.failed", Seq(kindOf(error)))))
          }
        next(budget)
    }

  private def apply(page: FolderPage): Unit =
    if page.reset then envelopes.clear()
    page.envelopes.foreach(e => envelopes(e.id.value) = e)
    page.destroyed.foreach(id => envelopes.remove(id.value))
    page.updated.foreach(c => envelopes.get(c.id.value).foreach(e => envelopes(c.id.value) = e.copy(flags = c.flags)))
    token = Some(page.next)
    moreOf.set(page.more)
    errorOf.set(None)
    rowsOf.setAll(envelopes.valuesIterator.toVector.sortWith(newer).map(MessageRow.of))
    // A message that went away is no longer open.
    navigation.message.get.foreach(m => if !envelopes.contains(m.id) then navigation.message.set(None))

object MessageListModel:
  final val PageSize        = 100
  /** Steps of one request that may bring nothing new (a pass over flags); then the list waits for the next request. */
  final val StepsPerRequest = 8

  /** Newest first: by arrival, then by id, numerically where both are numbers (IMAP UIDs). */
  private[presentation] def newer(a: RemoteEnvelope, b: RemoteEnvelope): Boolean =
    if a.received.epochMillis != b.received.epochMillis then a.received.epochMillis > b.received.epochMillis
    else
      val (x, y) = (a.id.value, b.id.value)
      if x.nonEmpty && y.nonEmpty && x.forall(_.isDigit) && y.forall(_.isDigit) && x.length != y.length then x.length > y.length
      else x > y

  private[presentation] def kindOf(error: MailError): String = error.toString.takeWhile(_ != '(')
