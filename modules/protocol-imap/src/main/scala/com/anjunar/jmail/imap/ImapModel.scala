package com.anjunar.jmail.imap

import java.nio.charset.StandardCharsets.UTF_8

// The values of an IMAP response (RFC 3501 / RFC 9051 section 4), as the codec reads them. Strings keep their bytes:
// what they mean (UTF-8, modified UTF-7, an encoded word) is decided by whoever reads them.

sealed trait ImapValue:
  /** The value as text, if it is an atom, a number or a string; quoted strings and literals are read as UTF-8. */
  def text: Option[String] = None

object ImapValue:
  final case class Atom(value: String) extends ImapValue:
    override def text: Option[String] = Some(value)

  final case class Number(value: Long) extends ImapValue:
    override def text: Option[String] = Some(value.toString)

  final case class Str(bytes: Array[Byte], literal: Boolean) extends ImapValue:
    def utf8: String                    = String(bytes, UTF_8)
    override def text: Option[String]   = Some(utf8)
    override def equals(other: Any): Boolean = other match
      case Str(b, l) => l == literal && java.util.Arrays.equals(b, bytes)
      case _         => false
    override def hashCode: Int = java.util.Arrays.hashCode(bytes)
    override def toString: String =
      if literal then s"Literal(${bytes.length} bytes)" else s"Quoted(${ImapText.show(utf8)})"

  case object NilV extends ImapValue

  final case class ListV(items: Vector[ImapValue]) extends ImapValue

  def quoted(s: String): Str = Str(s.getBytes(UTF_8), literal = false)

enum Status:
  case Ok, No, Bad, Bye, PreAuth

object Status:
  def parse(word: String): Option[Status] = Ascii.upper(word) match
    case "OK"      => Some(Ok)
    case "NO"      => Some(No)
    case "BAD"     => Some(Bad)
    case "BYE"     => Some(Bye)
    case "PREAUTH" => Some(PreAuth)
    case _         => None

/** `[NAME values]` in front of the human-readable text of a status response. */
final case class ResponseCode(name: String, values: Vector[ImapValue])

sealed trait ImapResponse

object ImapResponse:
  /** `+ text`: the server waits for the rest of a command (a literal, an AUTHENTICATE step, DONE after IDLE). */
  final case class Continuation(text: String) extends ImapResponse

  /** `* OK|NO|BAD|BYE|PREAUTH [code] text` */
  final case class UntaggedStatus(status: Status, code: Option[ResponseCode], text: String) extends ImapResponse

  /** `* [number] NAME values`: EXISTS, EXPUNGE, FETCH, CAPABILITY, LIST, FLAGS, SEARCH, STATUS, VANISHED … */
  final case class Data(number: Option[Long], name: String, values: Vector[ImapValue]) extends ImapResponse

  /** `tag OK|NO|BAD [code] text`: the end of a command. */
  final case class Tagged(tag: String, status: Status, code: Option[ResponseCode], text: String) extends ImapResponse

private[imap] object ImapText:
  /** Printable form for protocols: control characters escaped, so that a log line stays one line. */
  def show(s: String): String =
    val b = StringBuilder()
    s.foreach {
      case '\r'                => b ++= "\\r"
      case '\n'                => b ++= "\\n"
      case c if c < ' '        => b ++= f"\\x${c.toInt}%02x"
      case c                   => b += c
    }
    b.result()

/** ASCII case folding: protocol keywords are ASCII, and the shared core uses no locale (ARCHITECTURE.md 5.3). */
private[imap] object Ascii:
  def upper(s: String): String =
    val chars = s.toCharArray
    var i     = 0
    while i < chars.length do
      val c = chars(i)
      if c >= 'a' && c <= 'z' then chars(i) = (c - 32).toChar
      i += 1
    String(chars)

  def equalsIgnoreCase(a: String, b: String): Boolean = a.length == b.length && upper(a) == upper(b)
