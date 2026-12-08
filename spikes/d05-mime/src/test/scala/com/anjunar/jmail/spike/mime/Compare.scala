package com.anjunar.jmail.spike.mime

import com.anjunar.jmail.mime.{MimeCharsets, MimeParser}
import com.anjunar.jmail.platform.jvm.JdkCharsets

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** D0.5: the corpus through the own reader and through Angus Mail; every field where they differ is listed, and both
  * are timed on the corpus and on one large message.
  *
  * Arguments: the corpus directory, the report file, optionally the number of rounds (default 1000). The view of Angus
  * is written next to the report as `angus-view.txt`.
  */
object Compare:
  private def esc(s: String) = (if s.length > 400 then s.take(400) + "…" else s).replace("\n", "⏎")

  def differences(a: View, b: View): Vector[String] =
    val d = Vector.newBuilder[String]
    def field(n: String, x: String, y: String): Unit =
      if x != y then d += s"  $n\n    ours:  ${esc(x)}\n    angus: ${esc(y)}"
    field("subject", a.subject, b.subject)
    field("from", a.from.mkString(" | "), b.from.mkString(" | "))
    field("to", a.to.mkString(" | "), b.to.mkString(" | "))
    field("cc", a.cc.mkString(" | "), b.cc.mkString(" | "))
    def structure(v: View) = v.parts.map(p => s"[${p.path}] ${p.mimeType}").mkString(", ")
    field("structure", structure(a), structure(b))
    def keyed(ps: Vector[PartView]) =
      val seen = scala.collection.mutable.Map[String, Int]()
      ps.map { p => val k = seen.getOrElse(p.path, 0); seen(p.path) = k + 1; (s"${p.path}#$k", p) }
    val kb = keyed(b.parts).toMap
    keyed(a.parts).foreach { (k, pa) =>
      kb.get(k).foreach { pb =>
        val at = s"part [${pa.path}]"
        field(s"$at disposition", pa.disposition, pb.disposition)
        field(s"$at filename", pa.filename, pb.filename)
        field(s"$at content", pa.content, pb.content)
      }
    }
    d.result()

  def main(args: Array[String]): Unit =
    val dir    = Path.of(args(0))
    val out    = Path.of(args(1))
    val rounds = args.lift(2).map(_.toInt).getOrElse(1000)
    val cs     = MimeCharsets(JdkCharsets)
    val files    = Files.list(dir).iterator().asScala.filter(_.toString.endsWith(".eml")).toVector.sortBy(_.getFileName.toString)
    val messages = files.map(f => f.getFileName.toString.stripSuffix(".eml") -> Files.readAllBytes(f))

    def ours(b: Array[Byte])  = try Ours.view(MimeParser.parse(b, cs)) catch case e: Exception => View(View.failed(e), Vector(), Vector(), Vector(), Vector())
    def angus(b: Array[Byte]) = try Angus.view(b) catch case e: Exception => View(View.failed(e), Vector(), Vector(), Vector(), Vector())

    val report    = new StringBuilder
    val angusView = new StringBuilder
    var same      = 0
    var fields    = 0
    messages.foreach { (name, bytes) =>
      val a = ours(bytes)
      val b = angus(bytes)
      angusView ++= b.render(name) + "\n"
      val d = differences(a, b)
      if d.isEmpty then { same += 1; report ++= s"== $name: same\n" }
      else
        fields += d.size
        report ++= s"== $name: ${d.size} field(s) differ\n${d.mkString("\n")}\n"
    }
    val summary = s"${messages.size} messages, $same read the same, ${messages.size - same} differ in $fields field(s) in all"
    println(summary)

    // timing: the corpus, and one large message (text plus attachments, as a mail with photos)
    def time(label: String, n: Int, work: () => Int): String =
      (1 to math.max(1, n / 10)).foreach(_ => work())
      val t0 = System.nanoTime(); var sink = 0
      (1 to n).foreach(_ => sink += work())
      val s = (System.nanoTime() - t0) / 1e9
      f"$label: ${s * 1000 / n}%.3f ms per round (sink $sink)"
    val corpusBytes = messages.map(_._2.length).sum
    val big         = large()
    val timings = Seq(
      time(s"corpus (${messages.size} messages, $corpusBytes bytes), own reader", rounds, () => messages.map((_, b) => ours(b).parts.size).sum),
      time(s"corpus, Angus Mail", rounds, () => messages.map((_, b) => angus(b).parts.size).sum),
      time(s"large message (${big.length / 1000000} MB), own reader", 20, () => ours(big).parts.size),
      time(s"large message, Angus Mail", 20, () => angus(big).parts.size)
    )
    timings.foreach(println)
    report.insert(0, s"$summary\n\n${timings.mkString("\n")}\n\n")
    Files.createDirectories(out.toAbsolutePath.getParent)
    Files.writeString(out, report.toString, StandardCharsets.UTF_8)
    Files.writeString(out.resolveSibling("angus-view.txt"), angusView.toString, StandardCharsets.UTF_8)
    println(s"report written to $out")

  /** About 23 MB: a long quoted-printable text, an HTML alternative, two attachments of 8 MB in base64. */
  def large(): Array[Byte] =
    val rnd  = java.util.Random(5)
    val text = (1 to 20000).map(i => s"Zeile $i: Grüße aus Köln, mit Umlauten und = Zeichen, damit quoted-printable etwas zu tun hat").mkString("\n")
    val html = "<html><body>" + (1 to 20000).map(i => s"<p>Zeile $i: Grüße</p>").mkString("\n") + "</body></html>"
    def blob() = { val a = new Array[Byte](8 << 20); rnd.nextBytes(a); a }
    val s =
      "From: a@example.org\r\nTo: b@example.net\r\nSubject: Fotos\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=big\r\n\r\n" +
        "--big\r\nContent-Type: multipart/alternative; boundary=alt\r\n\r\n" +
        "--alt\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n" +
        Corpus.qp(text.getBytes(StandardCharsets.UTF_8)) + "\r\n" +
        "--alt\r\nContent-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: base64\r\n\r\n" +
        Corpus.b64(html.getBytes(StandardCharsets.UTF_8)) + "\r\n--alt--\r\n" +
        (1 to 2).map(i => s"--big\r\nContent-Type: image/jpeg\r\nContent-Disposition: attachment; filename=foto$i.jpg\r\n" +
          s"Content-Transfer-Encoding: base64\r\n\r\n${Corpus.b64(blob())}\r\n").mkString + "--big--\r\n"
    s.getBytes(StandardCharsets.ISO_8859_1)
