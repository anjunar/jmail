package com.anjunar.jmail.spike.cross

import com.anjunar.jmail.spi.{CharsetLabels, Charsets}

import java.nio.ByteBuffer
import java.nio.charset.{Charset, CodingErrorAction}

/** Scala Native: what its runtime library has, nothing more. On iOS the port will use the system's conversions
  * (8.7, D0.8); this shows how much is missing without them.
  */
object Platform:
  val charsets: Charsets = new Charsets:
    private def lookup(label: String): Option[Charset] =
      val name = CharsetLabels.canonical(label)
      try if Charset.isSupported(name) then Some(Charset.forName(name)) else None
      catch case _: IllegalArgumentException => None

    def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
      lookup(charset).map(cs =>
        cs.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
          .decode(ByteBuffer.wrap(bytes, offset, length)).toString)

    def encode(text: String, charset: String): Option[Array[Byte]] =
      lookup(charset).filter(_.canEncode).map(cs => text.getBytes(cs))
