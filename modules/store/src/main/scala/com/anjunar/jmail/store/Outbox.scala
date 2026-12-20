package com.anjunar.jmail.store

import com.anjunar.jmail.domain.{Flags, SystemFlag}
import com.anjunar.jmail.spi.SubmissionEnvelope
import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.orm.{Session, sql}

import MailIndex.{number, text}

/** What follows a sent message (10.6): the entries it answers (marked as answered) and the drafts it came from
  * (deleted), each as (store folder, store entry).
  */
final case class OutboxAfter(answered: Seq[(String, String)] = Nil, drafts: Seq[(String, String)] = Nil)

/** A message in the outbox. `state`: see [[Outbox]]. `due`: not before (the pause in which sending can be undone). */
final case class OutboxItem(
    id: Long,
    account: String,
    subject: String,
    envelope: SubmissionEnvelope,
    message: Array[Byte],
    after: OutboxAfter,
    state: Int,
    due: Long,
    attempts: Int,
    error: Option[String])

/** The outbox (10.6): the core freezes a message into bytes and puts it here; it leaves when the server took it and it
  * is filed. States: `Queued` waits for its time or for the network, `Sending` is in flight (back to queued after a
  * crash, so a message can go twice but is never lost), `Submitted` went out and waits to be filed in Sent, `Refused`
  * was refused for good and waits for the user. Every change touches the key `outbox:<account>` on the bus.
  */
object Outbox:
  final val Queued    = 0
  final val Sending   = 1
  final val Submitted = 2
  final val Refused   = 3

  def bus(account: String): String = s"outbox:$account"

  def add(account: String, subject: String, envelope: SubmissionEnvelope, message: Array[Byte], after: OutboxAfter, due: Long)(using
      w: Writing): Long =
    given Session = w.session
    val env  = envelopeJson(envelope).render
    val aft  = afterJson(after).render
    val body = java.util.Base64.getEncoder.encodeToString(message)
    val now  = System.currentTimeMillis()
    val _ = summon[Session].rows(sql"insert into outbox (account, subject, envelope, message, after, due, created) values ($account, $subject, $env, $body, $aft, $due, $now)")
    w.touched(bus(account))
    summon[Session].rows(sql"select last_insert_rowid() as id").headOption.map(number(_, "id")).getOrElse(0L)

  /** Undo send: the message out of the outbox while it still waits; None once it is on its way or gone. */
  def cancel(id: Long)(using w: Writing): Option[OutboxItem] =
    given Session = w.session
    val item = load(id).filter(i => i.state == Queued || i.state == Refused)
    item.foreach { i =>
      val _ = summon[Session].rows(sql"delete from outbox where id = $id")
      w.touched(bus(i.account))
    }
    item

  /** The next message that is due, now in flight. */
  def take(account: String, now: Long)(using w: Writing): Option[OutboxItem] =
    given Session = w.session
    summon[Session].rows(sql"select id from outbox where account = $account and state = 0 and due <= $now order by due, id limit 1")
      .headOption.flatMap(r => load(number(r, "id"))).map { i =>
        val _ = summon[Session].rows(sql"update outbox set state = 1, attempts = attempts + 1 where id = ${i.id}")
        w.touched(bus(account))
        i.copy(state = Sending, attempts = i.attempts + 1)
      }

  /** The earliest time a queued message of the account is due, if one is. */
  def nextDue(account: String)(using s: Session): Option[Long] =
    s.rows(sql"select due from outbox where account = $account and state = 0 order by due limit 1").headOption.map(number(_, "due"))

  /** In flight again after a crash. */
  def recover(account: String)(using w: Writing): Unit =
    given Session = w.session
    val _ = summon[Session].rows(sql"update outbox set state = 0 where account = $account and state = 1")

  /** Not now (no network, the server asks to wait): queued again. */
  def back(id: Long, error: String)(using w: Writing): Unit = setState(id, Queued, Some(error))

  /** Refused for good; stays until the user edits or drops it. */
  def refused(id: Long, error: String)(using w: Writing): Unit = setState(id, Refused, Some(error))

  /** The server took it; filing follows. */
  def submitted(id: Long)(using w: Writing): Unit = setState(id, Submitted, None)

  /** Submitted messages that wait to be filed. */
  def unfiled(account: String)(using s: Session): Vector[OutboxItem] =
    s.rows(sql"select id from outbox where account = $account and state = 2 order by id").flatMap(r => load(number(r, "id"))).toVector

  /** Filed (or not to be filed): the message leaves; the entries it answers are marked, its drafts deleted, both as
    * operations of the queue (10.5).
    */
  def filed(id: Long)(using w: Writing): Unit =
    given Session = w.session
    load(id).foreach { i =>
      // A folder may be gone with the mailbox its account had before.
      def there(folder: String) = Operations.accountOfOption(folder).isDefined
      i.after.answered.groupBy(_._1).filter((folder, _) => there(folder)).foreach { (folder, xs) =>
        val _ = Operations.setFlags(folder, xs.map(_._2), Flags(SystemFlag.Answered.bit, Set.empty), Flags.empty)
      }
      i.after.drafts.groupBy(_._1).filter((folder, _) => there(folder)).foreach { (folder, xs) =>
        val _ = Operations.destroy(folder, xs.map(_._2))
      }
      val _ = summon[Session].rows(sql"delete from outbox where id = $id")
      w.touched(bus(i.account))
    }

  /** What the outbox of an account holds, oldest first: for the view. */
  def list(account: String)(using s: Session): Vector[OutboxItem] =
    s.rows(sql"select id from outbox where account = $account order by id").flatMap(r => load(number(r, "id"))).toVector

  def count(account: String)(using s: Session): Long =
    s.rows(sql"select count(*) as n from outbox where account = $account").headOption.map(number(_, "n")).getOrElse(0L)

  private def setState(id: Long, state: Int, error: Option[String])(using w: Writing): Unit =
    given Session = w.session
    val e = error.orNull
    val _ = summon[Session].rows(sql"update outbox set state = $state, error = $e where id = $id")
    load(id).foreach(i => w.touched(bus(i.account)))

  private def load(id: Long)(using s: Session): Option[OutboxItem] =
    s.rows(sql"select id, account, subject, envelope, message, after, state, due, attempts, error from outbox where id = $id").headOption.map { r =>
      val env = obj(text(r, "envelope"))
      val aft = obj(text(r, "after"))
      OutboxItem(
        id = number(r, "id"),
        account = text(r, "account"),
        subject = text(r, "subject"),
        envelope = SubmissionEnvelope(text(env, "from"), strings(env, "recipients"), env.get("utf8").contains(Json.Bool(true))),
        message = java.util.Base64.getDecoder.decode(text(r, "message")),
        after = OutboxAfter(pairs(aft, "answered"), pairs(aft, "drafts")),
        state = number(r, "state").toInt,
        due = number(r, "due"),
        attempts = number(r, "attempts").toInt,
        error = Option(text(r, "error")).filter(_.nonEmpty))
    }

  private def obj(s: String): Json.Obj = Json.parse(s) match
    case o: Json.Obj => o
    case _           => Json.Obj()

  private def strings(o: Json.Obj, name: String): Vector[String] = o.get(name) match
    case Some(Json.Arr(vs)) => vs.collect { case Json.Str(s) => s }
    case _                  => Vector.empty

  private def pairs(o: Json.Obj, name: String): Vector[(String, String)] = o.get(name) match
    case Some(Json.Arr(vs)) => vs.collect { case Json.Arr(Vector(Json.Str(a), Json.Str(b))) => a -> b }
    case _                  => Vector.empty

  private def envelopeJson(e: SubmissionEnvelope): Json.Obj =
    Json.Obj("from" -> Json.Str(e.from), "recipients" -> Json.Arr(e.recipients.map(Json.Str(_)).toVector), "utf8" -> Json.Bool(e.utf8))

  private def afterJson(a: OutboxAfter): Json.Obj =
    def arr(xs: Seq[(String, String)]) = Json.Arr(xs.map((f, e) => Json.Arr(Vector(Json.Str(f), Json.Str(e)))).toVector)
    Json.Obj("answered" -> arr(a.answered), "drafts" -> arr(a.drafts))
