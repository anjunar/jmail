package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.scalaee.json.Json
import java.nio.charset.StandardCharsets.UTF_8

// The wire format of the browser-host protocol, version 1 (ARCHITECTURE.md 11.6, appendix A):
//   u32 length | u8 kind | u32 id | payload      (little endian; length counts kind, id and payload)
// A frame is at most 1 MiB. An unknown kind or an over-long frame ends the connection.

enum FrameKind(val code: Int):
  /** A JSON object with `type`; unknown types and fields are skipped. */
  case Message extends FrameKind(1)
  /** A piece of a stream; the id names the stream. */
  case Data extends FrameKind(2)
  /** Ends a stream. */
  case End extends FrameKind(3)
  /** The receiver no longer wants the stream. */
  case Abort extends FrameKind(4)
  /** Flow control: the receiver grants more bytes; payload u32. */
  case Credit extends FrameKind(5)

object FrameKind:
  def of(code: Int): Option[FrameKind] = values.find(_.code == code)

final case class Frame(kind: FrameKind, id: Long, payload: Array[Byte]):
  def json: Json = Json.parse(String(payload, UTF_8))
  override def toString: String = kind match
    case FrameKind.Message => s"Frame(Message, $id, ${String(payload, UTF_8)})"
    case _                 => s"Frame($kind, $id, ${payload.length} bytes)"

object Frame:
  val MaxSize: Int  = 1 << 20
  val HeaderSize    = 9

  def message(id: Long, json: Json): Frame = Frame(FrameKind.Message, id, json.render.getBytes(UTF_8))

  def encode(frame: Frame): Array[Byte] =
    val length = 5 + frame.payload.length
    if length > MaxSize then MailException.raise(MailError.LimitExceeded("browser.frame", length.toLong))
    val out = new Array[Byte](4 + length)
    putU32(out, 0, length.toLong)
    out(4) = frame.kind.code.toByte
    putU32(out, 5, frame.id)
    System.arraycopy(frame.payload, 0, out, HeaderSize, frame.payload.length)
    out

  private def putU32(b: Array[Byte], at: Int, v: Long): Unit =
    b(at) = v.toByte; b(at + 1) = (v >> 8).toByte; b(at + 2) = (v >> 16).toByte; b(at + 3) = (v >> 24).toByte

/** Cuts the host's byte stream into frames. Pure; treats the host as foreign input (R-M16): every bound is checked
  * before anything is allocated.
  */
final class FrameReader:
  private val header = new Array[Byte](Frame.HeaderSize)
  private var have   = 0
  private var body: Array[Byte] = null
  private var bodyAt = 0
  private var kind: FrameKind = null
  private var id     = 0L

  def feed(bytes: Array[Byte], offset: Int, length: Int): Vector[Frame] =
    val out = Vector.newBuilder[Frame]
    var i   = offset
    val end = offset + length
    while i < end do
      if body == null then
        val n = math.min(Frame.HeaderSize - have, end - i)
        System.arraycopy(bytes, i, header, have, n)
        have += n
        i += n
        if have == Frame.HeaderSize then
          val len = u32(0)
          if len < 5 || len > Frame.MaxSize then MailException.raise(MailError.LimitExceeded("browser.frame", len))
          kind = FrameKind.of(header(4) & 0xff).getOrElse(
            MailException.raise(MailError.ProtocolViolation(s"unknown frame kind ${header(4) & 0xff}")))
          id = u32(5)
          body = new Array[Byte]((len - 5).toInt)
          bodyAt = 0
      if body != null then
        val n = math.min(body.length - bodyAt, end - i)
        System.arraycopy(bytes, i, body, bodyAt, n)
        bodyAt += n
        i += n
        if bodyAt == body.length then
          out += Frame(kind, id, body)
          body = null
          have = 0
    out.result()

  private def u32(at: Int): Long =
    (header(at) & 0xffL) | ((header(at + 1) & 0xffL) << 8) | ((header(at + 2) & 0xffL) << 16) | ((header(at + 3) & 0xffL) << 24)
