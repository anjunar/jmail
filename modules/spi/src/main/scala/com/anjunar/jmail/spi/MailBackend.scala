package com.anjunar.jmail.spi

import com.anjunar.scalaee.reflection.annotation.reflect

import com.anjunar.jmail.domain.{AccountId, Address, Cancel, Flags, FolderRole, Timestamp}

// The mail port (ARCHITECTURE.md 8.1): shaped like JMAP, not like IMAP. It knows a state token and the changes since
// that token; IMAP with QRESYNC maps onto it, JMAP, Microsoft Graph and the Gmail API are built that way. Blocking,
// without Properties; failures are raised as MailException carrying a MailError.

/** One server of an account, as `config.json` names it (18.5). */
final case class ServerConfig(host: String, port: Int, security: TransportSecurity)

/** What a backend needs to know of an account: no secrets, those come from the [[CredentialSource]]. */
final case class AccountConfig(id: AccountId, protocol: String, incoming: ServerConfig, user: String)

/** A secret the backend authenticates with. `Password` covers app passwords; `Token` an OAuth access token. */
sealed trait Credential:
  def user: String

object Credential:
  final case class Password(user: String, password: String) extends Credential:
    override def toString: String = s"Password($user, <hidden>)"

  final case class Token(user: String, accessToken: String) extends Credential:
    override def toString: String = s"Token($user, <hidden>)"

/** Where a backend gets its credential, and where it reports that the server refused one. An OAuth source refreshes
  * the token when asked again; a password source does not retry: the account goes to "login needed" (18.4).
  */
trait CredentialSource:
  def current(cancel: Cancel): Credential
  def rejected(credential: Credential, serverText: String): Unit

/** One bean per protocol, found over `Instance[MailBackendFactory]` (18.1). */
@reflect
trait MailBackendFactory:
  /** `"imap"`, later `"jmap"`, `"graph"`. */
  def protocol: String
  def open(account: AccountConfig, credentials: CredentialSource): MailBackend

/** What the server behind a backend can do; the core chooses its ways by it, the diagnosis shows it (18.6). */
final case class BackendCapabilities(
    /** How changes are found: for IMAP `qresync`, `condstore` or `windows` (10.3). */
    syncStrategy: String,
    /** Stable ids of contents and conversations (RFC 8474, X-GM-EXT-1). */
    objectIds: Boolean,
    /** Labels instead of folders (Gmail, 10.9). */
    labels: Boolean,
    /** New mail is announced without polling (IDLE). */
    push: Boolean,
    /** The server searches (10.8). */
    serverSearch: Boolean,
    /** The server's own words, for the diagnosis: IMAP capabilities, the greeting. */
    details: Seq[String])

/** A folder as the server knows it. `id` is the backend's key (for IMAP the mailbox name as sent on the wire), `path`
  * the decoded names from the root, `role` from SPECIAL-USE or the name of the inbox.
  */
final case class RemoteFolder(
    id: String,
    path: Seq[String],
    delimiter: Option[Char],
    role: FolderRole,
    selectable: Boolean,
    attributes: Set[String]):
  def name: String = path.lastOption.getOrElse("")

final case class FolderListing(folders: Seq[RemoteFolder])

/** A message's key within a remote folder: the UID with IMAP (decimal), an id with JMAP, Graph and the Gmail API. */
final case class RemoteId(value: String)

/** The backend's mark of how far a folder is known; the core keeps it with the folder, in the same transaction as the
  * changes it stands for (10.4), and hands it back unread.
  */
final case class SyncToken(value: String)

final case class RemoteFlagChange(id: RemoteId, flags: Flags)

/** One step of the changes of a folder. `created` comes newest first; `reset` says that the folder's entries are to be
  * rebuilt (the UID validity changed): the core drops them before it applies anything after this batch. `more`: call
  * again with `next`, there is more to report in this round.
  */
final case class ChangeBatch(
    created: Seq[RemoteId],
    updated: Seq[RemoteFlagChange],
    destroyed: Seq[RemoteId],
    next: SyncToken,
    more: Boolean,
    reset: Boolean,
    /** What was created came into the folder after its first sync: new mail (10.7), not the folder's history. */
    arrived: Boolean = false)

/** A path of a part within a message, as IMAP numbers them: `""` is the whole message, `"1.2"` a part, `"TEXT"`,
  * `"HEADER"` as in RFC 3501 6.4.5.
  */
final case class PartPath(value: String)

object PartPath:
  val whole: PartPath = PartPath("")

/** The structure of a message as the server describes it (BODYSTRUCTURE), without content. */
final case class RemotePart(
    path: PartPath,
    mimeType: String,
    params: Map[String, String],
    id: Option[String],
    description: Option[String],
    encoding: Option[String],
    size: Long,
    disposition: Option[String],
    filename: Option[String],
    children: Seq[RemotePart]):
  def walk: Seq[RemotePart] = this +: children.flatMap(_.walk)

/** What the core keeps of a message before its content: the head of the list and of the conversation (10.3). Text is
  * decoded (encoded words, charsets); the date is the `Date` header, the server's arrival time where it is missing.
  */
final case class RemoteEnvelope(
    id: RemoteId,
    flags: Flags,
    received: Timestamp,
    date: Timestamp,
    size: Long,
    subject: String,
    from: Seq[Address],
    sender: Seq[Address],
    replyTo: Seq[Address],
    to: Seq[Address],
    cc: Seq[Address],
    bcc: Seq[Address],
    messageId: Option[String],
    inReplyTo: Option[String],
    references: Seq[String],
    /** The server's id of the content and of its conversation (EMAILID and THREADID, X-GM-MSGID and X-GM-THRID). */
    contentId: Option[String],
    threadId: Option[String],
    /** Gmail's labels (10.9); empty elsewhere. */
    labels: Set[String],
    /** Further header fields the core asked for in their raw form: List-Unsubscribe and the like. */
    headers: Map[String, String],
    structure: Option[RemotePart])

/** Receives the bytes of a content as they arrive. */
trait ByteSink:
  def write(bytes: Array[Byte], offset: Int, length: Int): Unit

/** A change the user made, to be carried to the server (10.5). */
enum RemoteOperation:
  case SetFlags(folder: RemoteFolder, ids: Seq[RemoteId], add: Flags, remove: Flags)
  case Move(from: RemoteFolder, ids: Seq[RemoteId], to: RemoteFolder)
  /** Removes messages for good (the trash emptied, a delete in the trash). Without a way to remove them alone the
    * backend may leave them marked as deleted; the core hides such messages.
    */
  case Destroy(folder: RemoteFolder, ids: Seq[RemoteId])
  /** Puts a finished message into a folder (a sent message into Sent, a draft into Drafts, 10.6). `Done.newIds`: its id
    * there where the server says it (UIDPLUS), else empty.
    */
  case Append(folder: RemoteFolder, message: Array[Byte], flags: Flags)

/** The result of one operation. `Done.newIds`: for a move, the ids in the target in the order of `ids` (an empty value
  * where the server did not say), or empty when the server reports none (IMAP without UIDPLUS); the sync finds them.
  * `Failed`: the server refused this operation for good; errors of the connection are thrown instead, and the operation
  * stays queued.
  */
enum OperationOutcome:
  case Done(newIds: Seq[RemoteId])
  case Failed(error: com.anjunar.jmail.domain.MailError)

/** A hint that a folder may have changed; the core answers with a round of `changes`. */
final case class ChangeHint(folder: Option[RemoteFolder])

/** A watch over folders (IDLE) on a connection of its own. `run` blocks on the caller's thread and calls the hint on
  * it whenever the server reports a change; it returns when `stop` is called (from any thread) and throws a
  * MailException when the connection fails. The first hint comes once the watch stands: whatever happened before it
  * is worth a round of `changes`.
  */
trait Watch:
  def run(): Unit
  def stop(): Unit

/** One object per account, not a bean (18.1). One thread at a time: the account session serialises calls. */
trait MailBackend:
  def capabilities: BackendCapabilities
  def folders(cancel: Cancel): FolderListing
  def changes(folder: RemoteFolder, since: Option[SyncToken], limit: Int, cancel: Cancel): ChangeBatch
  /** The token with which the next `changes` asks the server anew, for new mail first, even when the round of `token`
    * still has older messages to bring.
    */
  def newRound(token: SyncToken): SyncToken = token
  def envelopes(folder: RemoteFolder, ids: Seq[RemoteId], cancel: Cancel): Seq[RemoteEnvelope]
  def content(folder: RemoteFolder, id: RemoteId, part: PartPath, sink: ByteSink, cancel: Cancel): Unit
  def perform(operations: Seq[RemoteOperation], cancel: Cancel): Seq[OperationOutcome]
  /** The server's search over header and text of a folder (10.8): the newest `limit` hits, newest first. */
  def search(folder: RemoteFolder, text: String, limit: Int, cancel: Cancel): Seq[RemoteId]
  def watch(folders: Seq[RemoteFolder], hint: ChangeHint => Unit): Watch
  def close(): Unit

// ---- Submission (8.5, 10.6)

/** The envelope of a submission: who sends, who receives (To, Cc and Bcc alike; Bcc lives here only). Mailboxes as
  * `local@domain`. `utf8`: an address or the header needs SMTPUTF8 (RFC 6531).
  */
final case class SubmissionEnvelope(from: String, recipients: Seq[String], utf8: Boolean = false)

/** What the server took: the message went to every recipient but `refused` (mailbox and the server's words). A
  * submission none of whose recipients is taken raises `Rejected`.
  */
final case class SubmissionOutcome(refused: Seq[(String, String)])

/** Hands a finished message to the outgoing server. Raises `Rejected`, `AuthenticationFailed` or `LimitExceeded` when
  * the server refuses it for good; any other error leaves it worth another try.
  */
trait MailSubmission:
  def submit(envelope: SubmissionEnvelope, message: Array[Byte], cancel: Cancel): SubmissionOutcome
  def close(): Unit

/** One bean per protocol of the outgoing side: `"smtp"`. */
@reflect
trait MailSubmissionFactory:
  def protocol: String
  def open(account: AccountId, server: ServerConfig, credentials: CredentialSource): MailSubmission
