package com.anjunar.jmail.domain

// jmail-domain: Scala stdlib only, for the JVM, Scala Native and Scala.js (ARCHITECTURE.md 7). No java.time (5.3).

final case class AccountId(value: String)

final case class Address(name: Option[String], local: String, domain: String):
  def mailbox: String = s"$local@$domain"

enum FolderRole:
  case Inbox, Drafts, Sent, Archive, Trash, Junk, All, Flagged, None

final case class ContentId(value: Long)
final case class EntryId(value: Long)

/** System flags as bits, keywords as their names. */
final case class Flags(system: Int, keywords: Set[String]):
  def has(flag: SystemFlag): Boolean = (system & flag.bit) != 0

object Flags:
  val empty: Flags = Flags(0, Set.empty)

enum SystemFlag(val bit: Int, val imapName: String):
  case Seen     extends SystemFlag(1, "\\Seen")
  case Answered extends SystemFlag(2, "\\Answered")
  case Flagged  extends SystemFlag(4, "\\Flagged")
  case Deleted  extends SystemFlag(8, "\\Deleted")
  case Draft    extends SystemFlag(16, "\\Draft")

object SystemFlag:
  def fromImap(name: String): Option[SystemFlag] =
    values.find(_.imapName.equalsIgnoreCase(name))

final case class Timestamp(epochMillis: Long)

/** Text arises only in the user interface: a catalogue key with arguments. */
final case class Message(key: String, args: Seq[Any] = Nil)
