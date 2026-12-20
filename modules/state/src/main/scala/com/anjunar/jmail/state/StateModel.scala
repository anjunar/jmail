package com.anjunar.jmail.state

import com.anjunar.scalaee.json.mapper.annotation.JsonTypeName
import com.anjunar.scalaee.property.{ListProperty, MapProperty, Property}
import com.anjunar.scalaee.reflection.annotation.reflect

// The state model of `config.json` (ARCHITECTURE.md 18.5): what the user decided. Small, readable, portable to another
// machine. What can be fetched from the server again lives in the database; secrets live in neither (only a reference
// into the SecretStore). One tree of Property objects, owned by the app thread; view models and forms hang on its
// holders. Loading merges into the existing objects, so missing fields keep their defaults and bindings survive.

/** How a server is reached (RFC 8314: implicit TLS preferred). */
@reflect
enum Security:
  case Implicit, StartTls, Plain

  def id: String = this match
    case Implicit => "implicit"
    case StartTls => "starttls"
    case Plain    => "plain"

object Security:
  def fromId(id: String): Option[Security] = values.find(_.id == id)

@reflect
final case class ServerSettings(host: String = "", port: Int = 993, security: Security = Security.Implicit)

/** How an account logs in; `secret` names the entry in the SecretStore (`jmail/<account>`), never the secret itself.
  * Polymorphic through `"kind"`: a new way to log in extends the format without the codec knowing it.
  */
@reflect
sealed trait AuthSettings:
  def user: String
  def secret: String

@reflect
@JsonTypeName("password")
final case class PasswordAuth(user: String = "", secret: String = "") extends AuthSettings

@reflect
@JsonTypeName("oauth")
final case class OAuthAuth(provider: String = "", user: String = "", secret: String = "") extends AuthSettings

/** A sender identity of an account. */
@reflect
final case class Identity(name: String = "", address: String = "", signature: String = "")

/** An account without secrets (18.5). */
@reflect
final class AccountState:
  /** Stable key, also the account's key in the database (Anhang B). */
  val id           = Property[String]("")
  val name         = Property[String]("")
  /** `imap`; later `jmap`, `graph` (8.9). */
  val protocol     = Property[String]("imap")
  val incoming     = Property[ServerSettings](ServerSettings())
  val outgoing     = Property[ServerSettings](ServerSettings(port = 465))
  val auth         = Property[AuthSettings](PasswordAuth())
  val identities   = ListProperty[Identity]()
  /** SHA-256 fingerprints of certificates the user confirmed (13.2): an exception holds for a certificate, not a server. */
  val fingerprints = ListProperty[String]()

object AccountState:
  def of(id: String, name: String, incoming: ServerSettings, outgoing: ServerSettings, auth: AuthSettings, identities: Seq[Identity]): AccountState =
    val a = AccountState()
    a.id.set(id)
    a.name.set(name)
    a.incoming.set(incoming)
    a.outgoing.set(outgoing)
    a.auth.set(auth)
    a.identities.setAll(identities)
    a

@reflect
final class GeneralSettings:
  /** `system` or the code of a language of the view, such as `de` or `pt-BR` (12.9). */
  val locale = Property[String]("system")
  /** `system`, `light`, `dark`. */
  val theme  = Property[String]("system")

object GeneralSettings:
  /** The `locale` that follows the language of the system, also the default. */
  val SystemLocale: String = "system"

  /** Whether a `locale` setting follows the system (also when it is missing). */
  def followsSystem(code: String | Null): Boolean =
    code == null || code.isBlank || code.equalsIgnoreCase(SystemLocale)

@reflect
final class ReadingSettings:
  /** External content in HTML mail (11.8): `blocked`, except from the senders in `trustedSenders`, or `allowed`. Any
    * other value, such as the `trusted` of older files, counts as `blocked`.
    */
  val remoteContent      = Property[String]("blocked")
  val preferPlainText    = Property[Boolean](false)
  /** Seconds a message is open before it counts as read; -1: never by itself. */
  val markReadAfter      = Property[Int](2)
  /** HTML mail in the dark theme (DESIGN.md, section 8): `paper`, `dimmed`, `dark`. */
  val darkMail           = Property[String]("dimmed")

@reflect
final class ComposeSettings:
  /** Seconds in which sending can be undone (10.6). */
  val undoSendSeconds = Property[Int](10)
  /** `html` or `plain`. */
  val format          = Property[String]("html")

@reflect
final class NotificationSettings:
  val enabled = Property[Boolean](true)

@reflect
final class SyncSettings:
  /** Minutes between checks where the server cannot push. */
  val pollMinutes = Property[Int](10)
  /** Days of headers kept on a phone (9.9); 0: everything. */
  val keepDays    = Property[Int](0)

/** Backends by hand (13.3): port key to backend id. */
@reflect
final class PlatformSettings:
  val backends = MapProperty[String, String]()

@reflect
final case class KeyBindingOverride(key: String = "", command: String = "")

@reflect
final class Settings:
  val general       = Property[GeneralSettings](new GeneralSettings)
  val reading       = Property[ReadingSettings](new ReadingSettings)
  val compose       = Property[ComposeSettings](new ComposeSettings)
  val notifications = Property[NotificationSettings](new NotificationSettings)
  val sync          = Property[SyncSettings](new SyncSettings)
  val platform      = Property[PlatformSettings](new PlatformSettings)
  val keymap        = ListProperty[KeyBindingOverride]()

@reflect
final case class WindowState(x: Double = -1, y: Double = -1, width: Double = 1280, height: Double = 800, maximized: Boolean = false)

/** A folder of an account: by role (`inbox`), which survives a rename on the server, else by path. Empty for none. */
@reflect
final case class FolderRef(account: String = "", role: String = "", path: String = "")

@reflect
final class NavigationState:
  val folder = Property[FolderRef](FolderRef())

@reflect
final class Session:
  val window     = Property[WindowState](WindowState())
  /** Divider positions by name: `folders`, `list`. */
  val dividers   = MapProperty[String, Double]()
  val navigation = Property[NavigationState](new NavigationState)

/** The root of `config.json`. */
@reflect
final class AppState:
  val version        = Property[Int](AppState.CurrentVersion)
  val settings       = Property[Settings](new Settings)
  val accounts       = ListProperty[AccountState]()
  /** Ids of removed accounts whose mail may still be in the database: no new account takes one of them, and the next
    * start deletes what is left and forgets the id.
    */
  val removedAccounts = ListProperty[String]()
  /** Ids of accounts that stand for another mailbox now, until the old one's mail is out of the database. */
  val movedAccounts = ListProperty[String]()
  /** Senders whose external content is shown (11.8). */
  val trustedSenders = ListProperty[String]()
  val session        = Property[Session](new Session)

object AppState:
  final val CurrentVersion = 1
