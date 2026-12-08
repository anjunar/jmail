package com.anjunar.jmail.sasl

import java.nio.charset.StandardCharsets.UTF_8

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{Credential, Crypto}
import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.reflection.annotation.reflect

// SASL for IMAP and SMTP (ARCHITECTURE.md 8.6): OAUTHBEARER and XOAUTH2 for tokens; SCRAM-SHA-256, PLAIN and LOGIN for
// passwords, the last two only over TLS. No CRAM-MD5. Each mechanism is a bean, found over Instance[SaslMechanism].
// Messages are bytes; the protocol module encodes them (Base64 in IMAP and SMTP).

/** One exchange (RFC 4422): the client's initial response, then an answer to each challenge of the server. */
trait SaslExchange:
  /** The first message of the client; None for a mechanism that waits for the server's first challenge (LOGIN). */
  def initial: Option[Array[Byte]]

  /** The answer to a challenge. SCRAM checks the server's signature in its last challenge and raises when it is wrong. */
  def respond(challenge: Array[Byte]): Array[Byte]

  /** Additional data in the server's success (RFC 4422 5): SCRAM's signature where the server sends it there. */
  def success(data: Array[Byte]): Unit = ()

@reflect
trait SaslMechanism:
  /** The name the server announces: `AUTH=PLAIN` in IMAP. */
  def name: String

  /** Higher is preferred among the mechanisms the server offers and the credential fits. */
  def preference: Int

  /** Whether the mechanism can use the credential; `encrypted`: the connection runs over TLS. */
  def accepts(credential: Credential, encrypted: Boolean): Boolean

  def start(credential: Credential, host: String, port: Int): SaslExchange

object Sasl:
  /** The best mechanism the server offers (names in any case) for the credential, or None. */
  def choose(mechanisms: Iterable[SaslMechanism], offered: Set[String], credential: Credential, encrypted: Boolean): Option[SaslMechanism] =
    val upper = offered.map(upperAscii)
    mechanisms.filter(m => upper.contains(upperAscii(m.name)) && m.accepts(credential, encrypted)).toSeq.sortBy(-_.preference).headOption

  /** RFC 5802 5.1: `=` and `,` in a user name. */
  def saslName(user: String): String =
    val b = new StringBuilder
    user.foreach {
      case '=' => b ++= "=3D"
      case ',' => b ++= "=2C"
      case c   => b += c
    }
    b.toString

  private[sasl] def upperAscii(s: String): String = s.map(c => if c >= 'a' && c <= 'z' then (c - 32).toChar else c)

  private[sasl] def failed(detail: String): Nothing = MailException.raise(MailError.AuthenticationFailed(detail))

/** PLAIN (RFC 4616): `\0user\0password`. */
@ApplicationScoped
class PlainMechanism extends SaslMechanism:
  def name: String     = "PLAIN"
  def preference: Int  = 20
  def accepts(credential: Credential, encrypted: Boolean): Boolean = encrypted && credential.isInstanceOf[Credential.Password]

  def start(credential: Credential, host: String, port: Int): SaslExchange = credential match
    case Credential.Password(user, password) =>
      new SaslExchange:
        def initial: Option[Array[Byte]]                = Some(s"\u0000$user\u0000$password".getBytes(UTF_8))
        def respond(challenge: Array[Byte]): Array[Byte] = Array.emptyByteArray
    case _ => Sasl.failed("PLAIN needs a password")

/** LOGIN (draft-murchison-sasl-login): the user name, then the password, each on request. */
@ApplicationScoped
class LoginMechanism extends SaslMechanism:
  def name: String     = "LOGIN"
  def preference: Int  = 10
  def accepts(credential: Credential, encrypted: Boolean): Boolean = encrypted && credential.isInstanceOf[Credential.Password]

  def start(credential: Credential, host: String, port: Int): SaslExchange = credential match
    case Credential.Password(user, password) =>
      new SaslExchange:
        private var step                                 = 0
        def initial: Option[Array[Byte]]                = None
        def respond(challenge: Array[Byte]): Array[Byte] =
          step += 1
          step match
            case 1 => user.getBytes(UTF_8)
            case 2 => password.getBytes(UTF_8)
            case _ => Array.emptyByteArray
    case _ => Sasl.failed("LOGIN needs a password")

/** XOAUTH2 (Google, Microsoft): `user=…^Aauth=Bearer …^A^A`. A failure comes as a challenge with a JSON text, which
  * the client answers with an empty response.
  */
@ApplicationScoped
class XOAuth2Mechanism extends SaslMechanism:
  def name: String     = "XOAUTH2"
  def preference: Int  = 90
  def accepts(credential: Credential, encrypted: Boolean): Boolean = encrypted && credential.isInstanceOf[Credential.Token]

  def start(credential: Credential, host: String, port: Int): SaslExchange = credential match
    case Credential.Token(user, token) =>
      new SaslExchange:
        def initial: Option[Array[Byte]]                = Some(s"user=$user\u0001auth=Bearer $token\u0001\u0001".getBytes(UTF_8))
        def respond(challenge: Array[Byte]): Array[Byte] = Array.emptyByteArray
    case _ => Sasl.failed("XOAUTH2 needs a token")

/** OAUTHBEARER (RFC 7628): a GS2 header, host, port and the bearer token. A failure comes as a challenge with a JSON
  * text, which the client answers with `^A` (RFC 7628 3.2.3).
  */
@ApplicationScoped
class OAuthBearerMechanism extends SaslMechanism:
  def name: String     = "OAUTHBEARER"
  def preference: Int  = 100
  def accepts(credential: Credential, encrypted: Boolean): Boolean = encrypted && credential.isInstanceOf[Credential.Token]

  def start(credential: Credential, host: String, port: Int): SaslExchange = credential match
    case Credential.Token(user, token) =>
      new SaslExchange:
        def initial: Option[Array[Byte]] =
          Some(s"n,a=${Sasl.saslName(user)},\u0001host=$host\u0001port=$port\u0001auth=Bearer $token\u0001\u0001".getBytes(UTF_8))
        def respond(challenge: Array[Byte]): Array[Byte] = Array[Byte](1)
    case _ => Sasl.failed("OAUTHBEARER needs a token")

/** SCRAM-SHA-256 (RFC 5802, RFC 7677) without channel binding. The server proves that it knows the password too: a
  * wrong signature ends the exchange as a failed login. Passwords are used as their UTF-8 bytes; SASLprep (RFC 4013)
  * is not applied, which matters only for passwords outside ASCII.
  */
@ApplicationScoped
class ScramSha256Mechanism(crypto: Crypto) extends SaslMechanism:
  def name: String     = "SCRAM-SHA-256"
  def preference: Int  = 50
  def accepts(credential: Credential, encrypted: Boolean): Boolean = credential.isInstanceOf[Credential.Password]

  def start(credential: Credential, host: String, port: Int): SaslExchange =
    exchange(credential, java.util.Base64.getEncoder.withoutPadding.encodeToString(crypto.random(18)))

  /** With a given client nonce: the test vectors of RFC 7677 use one. */
  def exchange(credential: Credential, clientNonce: String): SaslExchange = credential match
    case Credential.Password(user, password) => ScramExchange(crypto, user, password, clientNonce)
    case _ => Sasl.failed("SCRAM-SHA-256 needs a password")

private final class ScramExchange(crypto: Crypto, user: String, password: String, clientNonce: String) extends SaslExchange:
  private val b64              = java.util.Base64.getEncoder
  private val clientFirstBare  = s"n=${Sasl.saslName(user)},r=$clientNonce"
  private var serverSignature  = Option.empty[Array[Byte]]
  private var verified         = false

  def initial: Option[Array[Byte]] = Some(("n,," + clientFirstBare).getBytes(UTF_8))

  def respond(challenge: Array[Byte]): Array[Byte] =
    val text = String(challenge, UTF_8)
    serverSignature match
      case None    => clientFinal(text)
      case Some(_) =>
        verify(text)
        Array.emptyByteArray

  override def success(data: Array[Byte]): Unit =
    if !verified then
      if data.isEmpty then Sasl.failed("SCRAM: the server sent no signature")
      verify(String(data, UTF_8))

  private def attributes(message: String): Map[Char, String] =
    val out  = Map.newBuilder[Char, String]
    var from = 0
    while from < message.length do
      val comma = message.indexOf(',', from) match
        case -1 => message.length
        case k  => k
      if comma - from >= 2 && message.charAt(from + 1) == '=' then out += message.charAt(from) -> message.substring(from + 2, comma)
      from = comma + 1
    out.result()

  private def clientFinal(serverFirst: String): Array[Byte] =
    val a = attributes(serverFirst)
    a.get('e').foreach(e => Sasl.failed(s"SCRAM: $e"))
    val nonce      = a.getOrElse('r', Sasl.failed("SCRAM: no nonce"))
    val salt       = a.get('s').map(java.util.Base64.getDecoder.decode).getOrElse(Sasl.failed("SCRAM: no salt"))
    val iterations = a.get('i').flatMap(_.toIntOption).getOrElse(Sasl.failed("SCRAM: no iteration count"))
    if !nonce.startsWith(clientNonce) || nonce.length == clientNonce.length then Sasl.failed("SCRAM: the server's nonce does not extend ours")
    if iterations < 1 || iterations > 1_000_000 then Sasl.failed(s"SCRAM: iteration count $iterations")
    val salted          = crypto.pbkdf2Sha256(password.getBytes(UTF_8), salt, iterations, 32)
    val clientKey       = crypto.hmacSha256(salted, "Client Key".getBytes(UTF_8))
    val storedKey       = crypto.sha256(clientKey)
    val withoutProof    = s"c=${b64.encodeToString("n,,".getBytes(UTF_8))},r=$nonce"
    val authMessage     = s"$clientFirstBare,$serverFirst,$withoutProof".getBytes(UTF_8)
    val clientSignature = crypto.hmacSha256(storedKey, authMessage)
    val proof           = clientKey.indices.map(i => (clientKey(i) ^ clientSignature(i)).toByte).toArray
    val serverKey       = crypto.hmacSha256(salted, "Server Key".getBytes(UTF_8))
    serverSignature = Some(crypto.hmacSha256(serverKey, authMessage))
    s"$withoutProof,p=${b64.encodeToString(proof)}".getBytes(UTF_8)

  private def verify(serverFinal: String): Unit =
    val a = attributes(serverFinal)
    a.get('e').foreach(e => Sasl.failed(s"SCRAM: $e"))
    val v = a.get('v').map(java.util.Base64.getDecoder.decode).getOrElse(Sasl.failed("SCRAM: no server signature"))
    if !serverSignature.exists(java.util.Arrays.equals(_, v)) then Sasl.failed("SCRAM: the server's signature is wrong")
    verified = true
