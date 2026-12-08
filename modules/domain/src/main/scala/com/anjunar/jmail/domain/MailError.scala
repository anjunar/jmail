package com.anjunar.jmail.domain

/** Errors are values (ARCHITECTURE.md 7). Adapters translate technical failures into this ADT; the core decides by kind,
  * the user interface translates into text.
  */
enum MailError:
  case Unreachable(detail: String)
  case Timeout(detail: String)
  case Untrusted(reason: String, chain: Seq[Array[Byte]])
  case AuthenticationFailed(serverText: String)
  case AccessExpired(serverText: String)
  case QuotaExceeded(serverText: String)
  case FolderNotFound(name: String)
  case MessageGone(detail: String)
  case Rejected(serverText: String)
  case ProtocolViolation(detail: String)
  case LimitExceeded(limit: String, value: Long)
  case Unsupported(feature: String)
  case Cancelled
  case StorageFull
  case Io(detail: String)

/** The one exception type that crosses module boundaries inside the core; ports return or raise only this. */
final class MailException(val error: MailError) extends RuntimeException(error.toString, null, false, false)

object MailException:
  def raise(error: MailError): Nothing = throw MailException(error)
