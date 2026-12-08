package com.anjunar.jmail.spike.mime

import com.anjunar.jmail.mime.{MimeCharsets, MimeParser}
import com.anjunar.jmail.platform.jvm.JdkCharsets

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** D0.5 with the own reader alone, on HotSpot and in the Native Image: which character sets the platform has, the view
  * of every corpus message (written to a file, so that the runtimes can be compared byte for byte), and how fast the
  * corpus is read.
  *
  * Arguments: the corpus directory, the output file, optionally the number of rounds (default 2000).
  */
object Main:
  val labels: Seq[String] = Seq(
    "iso-8859-2", "iso-8859-5", "iso-8859-7", "iso-8859-15", "windows-1250", "windows-1251", "windows-1253", "windows-1254",
    "windows-1255", "windows-1256", "windows-1257", "windows-1258", "koi8-r", "koi8-u", "ibm866", "shift_jis", "euc-jp",
    "iso-2022-jp", "gb2312", "gb18030", "big5", "euc-kr", "ks_c_5601-1987", "tis-620", "utf-16le", "utf-16be", "utf-32")

  def main(args: Array[String]): Unit =
    val dir    = Path.of(args(0))
    val out    = Path.of(args(1))
    val rounds = args.lift(2).map(_.toInt).getOrElse(2000)
    val cs     = MimeCharsets(JdkCharsets)

    val missing = labels.filter(l => JdkCharsets.decode(Array[Byte](65), 0, 1, l).isEmpty)
    println(s"runtime: ${sys.props.getOrElse("java.vm.name", "?")} ${sys.props.getOrElse("java.vm.version", "?")}")
    println(s"charsets: ${java.nio.charset.Charset.availableCharsets().size} available, of ${labels.size} checked labels missing: " +
      (if missing.isEmpty then "none" else missing.mkString(", ")))

    val files    = Files.list(dir).iterator().asScala.filter(_.toString.endsWith(".eml")).toVector.sortBy(_.getFileName.toString)
    val messages = files.map(f => f.getFileName.toString.stripSuffix(".eml") -> Files.readAllBytes(f))
    val report   = new StringBuilder
    messages.foreach { (name, bytes) =>
      try
        val m = MimeParser.parse(bytes, cs)
        report ++= Ours.view(m).render(name)
        report ++= s"defects: ${if m.defects.isEmpty then "none" else m.defects.mkString(", ")}\n\n"
      catch case e: Exception => report ++= s"== $name\n${View.failed(e)}\n\n"
    }
    Files.createDirectories(out.toAbsolutePath.getParent)
    Files.writeString(out, report.toString, StandardCharsets.UTF_8)
    println(s"${messages.size} messages, view written to $out")

    val total = messages.map(_._2.length.toLong).sum
    def round(): Int = messages.map((_, b) => Ours.view(MimeParser.parse(b, cs)).parts.size).sum
    (1 to math.max(1, rounds / 10)).foreach(_ => round())
    val t0 = System.nanoTime()
    var sink = 0
    (1 to rounds).foreach(_ => sink += round())
    val s = (System.nanoTime() - t0) / 1e9
    println(f"read and viewed ${messages.size * rounds} messages in $s%.2f s: ${messages.size * rounds / s}%.0f messages/s, " +
      f"${total * rounds / s / 1e6}%.1f MB/s (sink $sink)")
