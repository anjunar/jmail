package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.scalaee.json.Json
import org.scalatest.funsuite.AnyFunSuite

class FramesSpec extends AnyFunSuite:
  test("frames survive any split of the stream") {
    val frames = Vector(
      Frame.message(1, Json.Obj("type" -> Json.Str("hello"), "protocol" -> Json.Num(1))),
      Frame(FrameKind.Data, 7, Array.tabulate[Byte](3000)(_.toByte)),
      Frame(FrameKind.End, 7, Array.emptyByteArray))
    val bytes = frames.flatMap(f => Frame.encode(f).toVector).toArray
    for chunk <- Seq(1, 2, 9, 10, 4096) do
      val reader = FrameReader()
      val got = bytes.grouped(chunk).flatMap(c => reader.feed(c, 0, c.length)).toVector
      assert(got.map(_.toString) == frames.map(_.toString), s"chunk $chunk")
      assert(got(1).payload.sameElements(frames(1).payload))
    assert(FrameReader().feed(bytes, 0, bytes.length).head.json == frames.head.json)
  }

  test("over-long frames and unknown kinds end the connection") {
    def error(bytes: Array[Byte]) = intercept[MailException](FrameReader().feed(bytes, 0, bytes.length)).error
    val huge = Array[Byte](0, 0, 0x20, 0, 1, 0, 0, 0, 0) // 2 MiB announced
    assert(error(huge).isInstanceOf[MailError.LimitExceeded])
    val unknown = Array[Byte](5, 0, 0, 0, 9, 0, 0, 0, 0)
    assert(error(unknown).isInstanceOf[MailError.ProtocolViolation])
    val tiny = Array[Byte](1, 0, 0, 0, 1, 0, 0, 0, 0)
    assert(error(tiny).isInstanceOf[MailError.LimitExceeded])
  }
