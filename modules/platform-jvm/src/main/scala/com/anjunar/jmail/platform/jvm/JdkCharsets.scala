package com.anjunar.jmail.platform.jvm

import com.anjunar.jmail.spi.{CharsetLabels, Charsets}

import java.nio.ByteBuffer
import java.nio.charset.{Charset, CodingErrorAction}
import java.util.concurrent.ConcurrentHashMap

/** `Charsets` on `java.nio.charset` (ARCHITECTURE.md 8.7). Labels go through [[CharsetLabels]] first; a few canonical
  * names have another name in the JDK. In the Native Image every set is there only with `-H:+AddAllCharsets` (14.1).
  */
object JdkCharsets extends Charsets:
  private val jdkNames = Map(
    "windows-949" -> "x-windows-949", "windows-874" -> "x-windows-874", "shift_jis" -> "windows-31j",
    "big5" -> "Big5-HKSCS", "gbk" -> "GBK")
  private val cache = ConcurrentHashMap[String, Option[Charset]]()

  private def lookup(label: String): Option[Charset] =
    val name = CharsetLabels.canonical(label)
    cache.computeIfAbsent(name, n =>
      val jdk = jdkNames.getOrElse(n, n)
      try if Charset.isSupported(jdk) then Some(Charset.forName(jdk)) else None
      catch case _: IllegalArgumentException => None)

  def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
    lookup(charset).map { cs =>
      cs.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
        .decode(ByteBuffer.wrap(bytes, offset, length)).toString
    }

  def encode(text: String, charset: String): Option[Array[Byte]] =
    lookup(charset).filter(_.canEncode).flatMap { cs =>
      val encoder = cs.newEncoder()
      if !encoder.canEncode(text) then None
      else
        val out = encoder.encode(java.nio.CharBuffer.wrap(text))
        val a   = new Array[Byte](out.remaining); out.get(a); Some(a)
    }
