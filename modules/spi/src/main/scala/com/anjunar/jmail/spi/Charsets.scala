package com.anjunar.jmail.spi

import com.anjunar.scalaee.reflection.annotation.reflect

/** Text in a named character set (ARCHITECTURE.md 8.7, 13): from the JDK on the desktop and Android, from the system on
  * iOS. Names are those found in mail (`charset=` parameters, RFC 2047 words), in any case and with the aliases mail
  * uses; the backend maps them as mail clients do (the WHATWG labels: `iso-8859-1` and `us-ascii` read as
  * windows-1252, `gb2312` as GBK, `ks_c_5601-1987` as windows-949).
  */
@reflect
trait Charsets:
  /** None when the set is unknown here; malformed input is replaced (U+FFFD), never refused. */
  def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String]

  /** None when the set is unknown or cannot encode `text`. */
  def encode(text: String, charset: String): Option[Array[Byte]]
