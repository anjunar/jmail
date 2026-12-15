package com.anjunar.jmail.store

import com.anjunar.jmail.domain.{Address, Flags, FolderRole, Timestamp}
import com.anjunar.jmail.spi.{PartPath, RemoteEnvelope, RemoteFolder, RemoteId, RemotePart}
import com.anjunar.scalaee.json.Json

/** An envelope with its structure as JSON, for the column `content.envelope`: what the reading pane needs of a message
  * before its content (10.3). Written by the store, read only by it; unknown fields are ignored, missing ones empty.
  */
object EnvelopeJson:
  def write(e: RemoteEnvelope): String =
    Json.Obj(
      "id"         -> Json.Str(e.id.value),
      "flags"      -> flags(e.flags),
      "received"   -> Json.Num(e.received.epochMillis),
      "date"       -> Json.Num(e.date.epochMillis),
      "size"       -> Json.Num(e.size),
      "subject"    -> Json.Str(e.subject),
      "from"       -> addressArr(e.from),
      "sender"     -> addressArr(e.sender),
      "replyTo"    -> addressArr(e.replyTo),
      "to"         -> addressArr(e.to),
      "cc"         -> addressArr(e.cc),
      "bcc"        -> addressArr(e.bcc),
      "messageId"  -> opt(e.messageId),
      "inReplyTo"  -> opt(e.inReplyTo),
      "references" -> Json.Arr(e.references.map(Json.Str(_)).toVector),
      "contentId"  -> opt(e.contentId),
      "threadId"   -> opt(e.threadId),
      "labels"     -> Json.Arr(e.labels.toVector.sorted.map(Json.Str(_))),
      "headers"    -> new Json.Obj(e.headers.toVector.sortBy(_._1).map((k, v) => k -> Json.Str(v))),
      "structure"  -> e.structure.fold(Json.Null)(part)
    ).render

  def read(text: String): RemoteEnvelope =
    val o = Json.parse(text).asInstanceOf[Json.Obj]
    RemoteEnvelope(
      id = RemoteId(str(o, "id")),
      flags = readFlags(o.get("flags")),
      received = Timestamp(long(o, "received")),
      date = Timestamp(long(o, "date")),
      size = long(o, "size"),
      subject = str(o, "subject"),
      from = readAddresses(o.get("from")),
      sender = readAddresses(o.get("sender")),
      replyTo = readAddresses(o.get("replyTo")),
      to = readAddresses(o.get("to")),
      cc = readAddresses(o.get("cc")),
      bcc = readAddresses(o.get("bcc")),
      messageId = optStr(o, "messageId"),
      inReplyTo = optStr(o, "inReplyTo"),
      references = strs(o.get("references")),
      contentId = optStr(o, "contentId"),
      threadId = optStr(o, "threadId"),
      labels = strs(o.get("labels")).toSet,
      headers = o.get("headers") match
        case Some(h: Json.Obj) => h.fields.collect { case (k, Json.Str(v)) => k -> v }.toMap
        case _                 => Map.empty,
      structure = o.get("structure") match
        case Some(p: Json.Obj) => Some(readPart(p))
        case _                 => None
    )

  /** A folder of the server's listing, for the column `folder.listing`. */
  def folder(f: RemoteFolder): String =
    Json.Obj(
      "id"         -> Json.Str(f.id),
      "path"       -> Json.Arr(f.path.map(Json.Str(_)).toVector),
      "delimiter"  -> opt(f.delimiter.map(_.toString)),
      "role"       -> Json.Str(f.role.toString),
      "selectable" -> Json.Bool(f.selectable),
      "attributes" -> Json.Arr(f.attributes.toVector.sorted.map(Json.Str(_)))
    ).render

  def readFolder(text: String): RemoteFolder =
    val o = Json.parse(text).asInstanceOf[Json.Obj]
    RemoteFolder(
      id = str(o, "id"),
      path = strs(o.get("path")),
      delimiter = optStr(o, "delimiter").flatMap(_.headOption),
      role = FolderRole.values.find(_.toString == str(o, "role")).getOrElse(FolderRole.None),
      selectable = o.get("selectable") match
        case Some(Json.Bool(b)) => b
        case _                  => false,
      attributes = strs(o.get("attributes")).toSet)

  /** Addresses alone, for the column `content.sender`. */
  def addresses(as: Seq[Address]): String = addressArr(as).render

  def readAddresses(text: String): Seq[Address] =
    if text.isEmpty then Nil else readAddresses(Some(Json.parse(text)))

  def flagsJson(f: Flags): String = Json.Arr(f.keywords.toVector.sorted.map(Json.Str(_))).render

  def keywords(text: String): Set[String] = if text.isEmpty then Set.empty else strs(Some(Json.parse(text))).toSet

  // --- parts --------------------------------------------------------------------------------------------------------

  private def part(p: RemotePart): Json =
    Json.Obj(
      "path"        -> Json.Str(p.path.value),
      "type"        -> Json.Str(p.mimeType),
      "params"      -> new Json.Obj(p.params.toVector.sortBy(_._1).map((k, v) => k -> Json.Str(v))),
      "id"          -> opt(p.id),
      "description" -> opt(p.description),
      "encoding"    -> opt(p.encoding),
      "size"        -> Json.Num(p.size),
      "disposition" -> opt(p.disposition),
      "filename"    -> opt(p.filename),
      "children"    -> Json.Arr(p.children.map(part).toVector)
    )

  private def readPart(o: Json.Obj): RemotePart =
    RemotePart(
      path = PartPath(str(o, "path")),
      mimeType = str(o, "type"),
      params = o.get("params") match
        case Some(h: Json.Obj) => h.fields.collect { case (k, Json.Str(v)) => k -> v }.toMap
        case _                 => Map.empty,
      id = optStr(o, "id"),
      description = optStr(o, "description"),
      encoding = optStr(o, "encoding"),
      size = long(o, "size"),
      disposition = optStr(o, "disposition"),
      filename = optStr(o, "filename"),
      children = o.get("children") match
        case Some(Json.Arr(cs)) => cs.collect { case c: Json.Obj => readPart(c) }
        case _                  => Nil
    )

  // --- values -------------------------------------------------------------------------------------------------------

  private def flags(f: Flags): Json =
    Json.Obj("system" -> Json.Num(f.system), "keywords" -> Json.Arr(f.keywords.toVector.sorted.map(Json.Str(_))))

  private def readFlags(j: Option[Json]): Flags = j match
    case Some(o: Json.Obj) => Flags(long(o, "system").toInt, strs(o.get("keywords")).toSet)
    case _                 => Flags.empty

  private def addressArr(as: Seq[Address]): Json.Arr =
    Json.Arr(as.map(a => Json.Obj("name" -> opt(a.name), "local" -> Json.Str(a.local), "domain" -> Json.Str(a.domain))).toVector)

  private def readAddresses(j: Option[Json]): Seq[Address] = j match
    case Some(Json.Arr(as)) => as.collect { case o: Json.Obj => Address(optStr(o, "name"), str(o, "local"), str(o, "domain")) }
    case _                  => Nil

  private def opt(v: Option[String]): Json = v.fold(Json.Null)(Json.Str(_))

  private def str(o: Json.Obj, name: String): String = o.get(name) match
    case Some(Json.Str(v)) => v
    case _                 => ""

  private def optStr(o: Json.Obj, name: String): Option[String] = o.get(name) match
    case Some(Json.Str(v)) => Some(v)
    case _                 => None

  private def long(o: Json.Obj, name: String): Long = o.get(name) match
    case Some(n: Json.Num) => n.toBigDecimal.toLong
    case _                 => 0L

  private def strs(j: Option[Json]): Seq[String] = j match
    case Some(Json.Arr(vs)) => vs.collect { case Json.Str(v) => v }
    case _                  => Nil
