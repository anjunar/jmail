package com.anjunar.jmail.spike.cross

import com.anjunar.jmail.platform.jvm.JdkCharsets
import com.anjunar.jmail.spi.Charsets

/** HotSpot and the Native Image: the port on java.nio.charset (the image is built with all sets, 14.1). */
object Platform:
  val charsets: Charsets = JdkCharsets
