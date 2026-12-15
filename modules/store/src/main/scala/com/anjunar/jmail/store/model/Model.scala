package com.anjunar.jmail.store.model

import com.anjunar.scalaee.orm.{BatchSize, Entity, Index, Ref, Root}
import com.anjunar.scalaee.property.{ListProperty, Property}

// The aggregates of the local store (ARCHITECTURE.md 9.3, appendix B) as Scala EE ORM maps them. Ids are UUID v7, every
// root carries the version of the ORM. What the ORM does not map is SQL in `Schema`: the list index in date order, the
// unique key of an entry in its folder and the full-text index without content.

/** An account by its key in `config.json`. */
final class Account extends Root:
  @Index val key = Property("")

/** A folder of an account: the server's id (`RemoteFolder.id`), its role and how far the sync got. */
@BatchSize(16)
final class Folder extends Root:
  val account  = Property(Ref.empty[Account])
  val remoteId = Property("")
  val path     = Property("")
  val role     = Property("")
  /** The backend's mark (`SyncToken`), written in the same transaction as the changes it stands for (10.4). */
  val syncToken = Property(Option.empty[String])
  /** The server reports older messages than the store holds. */
  val more = Property(true)
  /** The folder as the server's last listing showed it (`FolderJson`), so that the tree stands without a network;
    * None once the server no longer lists it (or before it listed it: a folder only synced).
    */
  val listing = Property(Option.empty[String])

/** A message's content, once per account however many folders hold it (9.3). The columns of the list are plain; the
  * whole envelope with its structure is JSON (`EnvelopeJson`), read by the reading pane.
  */
@BatchSize(64)
final class Content extends Root:
  val account       = Property(Ref.empty[Account])
  val remoteId      = Property(Option.empty[String])
  val messageId     = Property(Option.empty[String])
  val date          = Property(0L)
  val size          = Property(0L)
  val subject       = Property("")
  /** The From addresses as JSON (`EnvelopeJson.addresses`). */
  val sender        = Property("")
  val hasAttachment = Property(false)
  val envelope      = Property("")
  /** The row of `content_fts`: in the order of arrival, so that "newest first" needs no sort (D0.3). */
  @Index val ftsRow = Property(0L)
  @BatchSize(64)
  val parts = ListProperty[Part]()

/** A leaf of a content's structure: what it is and whether its bytes are here (`blob`, the SHA-256; later, 9.4). */
final class Part extends Entity:
  val path        = Property("")
  val mimeType    = Property("")
  val size        = Property(0L)
  val name        = Property(Option.empty[String])
  /** The `Content-ID` header (`cid:`); not `contentId`, which would be the owner's column. */
  val mimeId      = Property(Option.empty[String])
  val disposition = Property(Option.empty[String])
  val blob        = Property(Option.empty[String])

/** A copy of a content in a folder: the server's id there (the UID), the flags, the date for the list index. */
final class Entry extends Root:
  val folder   = Property(Ref.empty[Folder])
  val content  = Property(Ref.empty[Content])
  val remoteId = Property("")
  val flags    = Property(0)
  val keywords = Property("")
  val date     = Property(0L)
