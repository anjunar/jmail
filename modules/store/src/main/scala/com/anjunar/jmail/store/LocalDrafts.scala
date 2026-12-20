package com.anjunar.jmail.store

import com.anjunar.jmail.spi.RemoteEnvelope
import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.orm.{Session, sql}

import MailIndex.text

/** A message of the store as a draft refers to it: the account, the folder by its server's id, the entry. */
final case class DraftRef(account: String, folder: String, entry: String)

/** A file of a draft: its bytes are in the blob store under `hash`. */
final case class DraftFile(name: String, mimeType: String, hash: String, inline: Option[String])

/** A message being written, as it stands on this computer (12.6): everything the composer needs to go on with it.
  * `kind`: what it is (a new message, a reply, …); `source`: the message it refers to; `saved`: the draft on the server
  * it replaces; `document`: the editor's own form of the text.
  */
final case class LocalDraft(
    key: String,
    kind: String,
    account: String,
    address: String,
    source: Option[(DraftRef, RemoteEnvelope)],
    saved: Option[DraftRef],
    to: String,
    cc: String,
    bcc: String,
    subject: String,
    body: String,
    formatted: Boolean,
    document: Option[String],
    html: Option[String],
    files: Seq[DraftFile])

/** The drafts that exist on this computer only (9.8, 12.6), each under its own key until it is sent, saved on the
  * server or thrown away.
  */
object LocalDrafts:
  def put(d: LocalDraft)(using w: Writing): Unit =
    given Session = w.session
    val payload = json(d).render
    val now     = System.currentTimeMillis()
    val _ = summon[Session].rows(sql"insert into draft (key, payload, updated) values (${d.key}, $payload, $now) on conflict (key) do update set payload = excluded.payload, updated = excluded.updated")

  def remove(key: String)(using w: Writing): Unit =
    given Session = w.session
    val _ = summon[Session].rows(sql"delete from draft where key = $key")

  /** Every draft, the one changed last at the end. */
  def all(using s: Session): Vector[LocalDraft] =
    s.rows(sql"select key, payload from draft order by updated, key").map(r => read(text(r, "key"), text(r, "payload"))).toVector

  private def json(d: LocalDraft): Json.Obj =
    Json.Obj(
      "kind"      -> Json.Str(d.kind),
      "account"   -> Json.Str(d.account),
      "address"   -> Json.Str(d.address),
      "source"    -> d.source.fold(Json.Null)((r, _) => ref(r)),
      "envelope"  -> d.source.fold(Json.Null)((_, e) => Json.Str(EnvelopeJson.write(e))),
      "saved"     -> d.saved.fold(Json.Null)(ref),
      "to"        -> Json.Str(d.to),
      "cc"        -> Json.Str(d.cc),
      "bcc"       -> Json.Str(d.bcc),
      "subject"   -> Json.Str(d.subject),
      "body"      -> Json.Str(d.body),
      "formatted" -> Json.Bool(d.formatted),
      "document"  -> opt(d.document),
      "html"      -> opt(d.html),
      "files"     -> Json.Arr(d.files.map(f => Json.Obj("name" -> Json.Str(f.name), "type" -> Json.Str(f.mimeType),
        "hash" -> Json.Str(f.hash), "inline" -> opt(f.inline))).toVector)
    )

  private def read(key: String, payload: String): LocalDraft =
    val o = Json.parse(payload) match
      case o: Json.Obj => o
      case _           => Json.Obj()
    LocalDraft(
      key = key,
      kind = str(o, "kind"),
      account = str(o, "account"),
      address = str(o, "address"),
      source = for r <- readRef(o, "source"); e <- optStr(o, "envelope") yield r -> EnvelopeJson.read(e),
      saved = readRef(o, "saved"),
      to = str(o, "to"),
      cc = str(o, "cc"),
      bcc = str(o, "bcc"),
      subject = str(o, "subject"),
      body = str(o, "body"),
      formatted = o.get("formatted").contains(Json.Bool(true)),
      document = optStr(o, "document"),
      html = optStr(o, "html"),
      files = o.get("files") match
        case Some(Json.Arr(fs)) =>
          fs.collect { case f: Json.Obj => DraftFile(str(f, "name"), str(f, "type"), str(f, "hash"), optStr(f, "inline")) }
        case _ => Nil)

  private def ref(r: DraftRef): Json =
    Json.Obj("account" -> Json.Str(r.account), "folder" -> Json.Str(r.folder), "entry" -> Json.Str(r.entry))

  private def readRef(o: Json.Obj, name: String): Option[DraftRef] = o.get(name) match
    case Some(r: Json.Obj) => Some(DraftRef(str(r, "account"), str(r, "folder"), str(r, "entry")))
    case _                 => None

  private def opt(v: Option[String]): Json = v.fold(Json.Null)(Json.Str(_))

  private def optStr(o: Json.Obj, name: String): Option[String] = o.get(name) match
    case Some(Json.Str(v)) => Some(v)
    case _                 => None

  private def str(o: Json.Obj, name: String): String = optStr(o, name).getOrElse("")
