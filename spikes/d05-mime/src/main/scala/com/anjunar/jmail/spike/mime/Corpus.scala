package com.anjunar.jmail.spike.mime

import java.io.ByteArrayOutputStream
import java.nio.charset.{Charset, StandardCharsets}
import java.nio.file.{Files, Path}
import java.util.Base64

/** D0.5: the corpus, written as bytes. Each message is one difficulty that circulates in real mail: character sets of
  * three continents, mislabeled sets, raw 8-bit headers, RFC 2047 and 2231 in their odd forms, every multipart kind
  * a client must show, and damaged structure. Generated rather than collected, so that it holds no one's mail; the
  * files under spikes/d05-mime/corpus are its output and are the golden input of the comparison.
  */
object Corpus:
  private def cs(name: String): Charset = Charset.forName(name)
  def b64(bytes: Array[Byte]): String = Base64.getMimeEncoder(76, "\r\n".getBytes).encodeToString(bytes)
  private def bw(text: String, charset: String): String = s"=?$charset?B?${Base64.getEncoder.encodeToString(text.getBytes(cs(charset)))}?="
  def qp(bytes: Array[Byte]): String =
    val b = new StringBuilder; var col = 0
    bytes.foreach { x =>
      val c = x & 0xff
      val piece = if (c >= 33 && c <= 126 && c != '=') || c == ' ' then c.toChar.toString else if c == '\n' then "\n" else if c == '\r' then "" else f"=$c%02X"
      if piece == "\n" then { b.append("\r\n"); col = 0 }
      else
        if col + piece.length > 75 then { b.append("=\r\n"); col = 0 }
        b.append(piece); col += piece.length
    }
    b.toString

  /** Builds a message from parts: strings are ASCII (CRLF from \n), byte arrays go in raw. */
  private final class Msg:
    private val out = ByteArrayOutputStream()
    def s(text: String): Msg   = { out.writeBytes(text.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.ISO_8859_1)); this }
    def raw(b: Array[Byte]): Msg = { out.writeBytes(b); this }
    def lf(text: String): Msg  = { out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1)); this }
    def bytes: Array[Byte] = out.toByteArray

  private val de = "Grüße aus Köln: „Anführungszeichen“, € 12,50 — Straße"
  private val ru = "Привет, мир! Съешь же ещё этих мягких французских булок"
  private val ja = "こんにちは、世界。日本語のメールです。"
  private val zh = "你好，世界。这是一封中文邮件。"
  private val tw = "你好，世界。這是一封繁體中文郵件。"
  private val ko = "안녕하세요, 세계. 한국어 메일입니다."
  private val pl = "Zażółć gęślą jaźń"

  private def head(subject: String, extra: String = "") =
    s"""From: Sender <sender@example.org>
       |To: Receiver <receiver@example.net>
       |Date: Tue, 08 Dec 2026 10:00:00 +0100
       |Message-ID: <${subject.hashCode.abs}@example.org>
       |Subject: $subject
       |MIME-Version: 1.0
       |$extra""".stripMargin

  def messages: Seq[(String, Array[Byte])] = Seq(
    "01-plain-ascii" -> Msg().s(head("Plain ASCII") + "Content-Type: text/plain\n\nHello,\nthis is plain.\n").bytes,
    "02-latin1-qp" -> Msg().s(head("=?ISO-8859-1?Q?Gr=FC=DFe_aus_K=F6ln?=") +
      "Content-Type: text/plain; charset=ISO-8859-1\nContent-Transfer-Encoding: quoted-printable\n\n" +
      qp("Grüße aus Köln, Straße\n".getBytes(cs("ISO-8859-1")))).bytes,
    "03-cp1252-labeled-latin1" -> Msg().s(head("Windows-1252 als Latin-1") +
      "Content-Type: text/plain; charset=iso-8859-1\nContent-Transfer-Encoding: 8bit\n\n").raw(s"$de\n".replace("\n", "\r\n").getBytes(cs("windows-1252"))).bytes,
    "04-utf8-base64-split-word" -> Msg().s(head("=?UTF-8?Q?Gr=C3?= =?UTF-8?Q?=BC=C3=9Fe_=E2=9C=93?=") +
      "Content-Type: text/plain; charset=UTF-8\nContent-Transfer-Encoding: base64\n\n" + b64(s"$de\n".getBytes(StandardCharsets.UTF_8)) + "\n").bytes,
    "05-koi8r-8bit" -> Msg().s(head(bw("Привет", "KOI8-R")) + "Content-Type: text/plain; charset=koi8-r\nContent-Transfer-Encoding: 8bit\n\n")
      .raw(s"$ru\r\n".getBytes(cs("KOI8-R"))).bytes,
    "06-shiftjis-iso2022jp-subject" -> Msg().s(head(bw("日本語の件名", "ISO-2022-JP")) +
      "Content-Type: text/plain; charset=Shift_JIS\nContent-Transfer-Encoding: base64\n\n" + b64(s"$ja\n".getBytes(cs("Shift_JIS"))) + "\n").bytes,
    "07-iso2022jp-7bit" -> Msg().s(head(bw("ISO-2022-JP", "ISO-2022-JP")) + "Content-Type: text/plain; charset=ISO-2022-JP\nContent-Transfer-Encoding: 7bit\n\n")
      .raw(s"$ja\r\n".getBytes(cs("ISO-2022-JP"))).bytes,
    "08-gb2312" -> Msg().s(head(bw("中文主题", "GBK").replace("GBK", "gb2312")) + "Content-Type: text/plain; charset=gb2312\nContent-Transfer-Encoding: base64\n\n" +
      b64(s"$zh\n".getBytes(cs("GBK"))) + "\n").bytes,
    "09-big5" -> Msg().s(head(bw("繁體主題", "Big5")) + "Content-Type: text/plain; charset=big5\nContent-Transfer-Encoding: base64\n\n" +
      b64(s"$tw\n".getBytes(cs("Big5"))) + "\n").bytes,
    "10-ks_c_5601" -> Msg().s(head(bw("한국어", "x-windows-949").replace("x-windows-949", "ks_c_5601-1987")) +
      "Content-Type: text/plain; charset=ks_c_5601-1987\nContent-Transfer-Encoding: base64\n\n" + b64(s"$ko\n".getBytes(cs("x-windows-949"))) + "\n").bytes,
    "11-utf7" -> Msg().s(head("=?utf-7?Q?Gr+APwA3w-e?=") + "Content-Type: text/plain; charset=utf-7\n\nGr+APwA3w-e aus K+APY-ln +- mehr\n").bytes,
    "12-unknown-charset" -> Msg().s(head("=?x-foobar?Q?unbekannt?=") + "Content-Type: text/plain; charset=x-foobar\n\nplain text in an unknown set\n").bytes,
    "13-raw-utf8-headers" -> Msg().raw(
      "From: Jürgen Müller <juergen@example.org>\r\nTo: Zoë <zoe@example.net>\r\nSubject: Grüße ✓ ohne Kodierung\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Transfer-Encoding: 8bit\r\n\r\nKörper\r\n"
        .getBytes(StandardCharsets.UTF_8)).bytes,
    "14-raw-latin1-headers" -> Msg().raw(
      "From: Jürgen <j@example.org>\r\nTo: x@example.net\r\nSubject: Grüße roh\r\nContent-Type: text/plain; charset=iso-8859-1\r\n\r\nKörper\r\n"
        .getBytes(StandardCharsets.ISO_8859_1)).bytes,
    "15-alternative" -> Msg().s(head("Alternative") + "Content-Type: multipart/alternative; boundary=\"alt\"\n\n--alt\n" +
      "Content-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: quoted-printable\n\n" + qp("Nur Text: Grüße\n".getBytes(StandardCharsets.UTF_8)) +
      "\n--alt\nContent-Type: text/html; charset=utf-8\nContent-Transfer-Encoding: quoted-printable\n\n" +
      qp("<html><body><p>HTML: <b>Grüße</b></p></body></html>\n".getBytes(StandardCharsets.UTF_8)) + "\n--alt--\n").bytes,
    "16-attachment-names" -> Msg().s(head("Dateinamen") + "Content-Type: multipart/mixed; boundary=mix\n\n--mix\nContent-Type: text/plain\n\nSiehe Anhänge.\n" +
      "--mix\nContent-Type: application/pdf\nContent-Disposition: attachment; filename*0*=utf-8''Rechnung%20f%C3%BCr%20; filename*1*=Dezember%202026.pdf\nContent-Transfer-Encoding: base64\n\nJVBERi0xLjQK\n" +
      "--mix\nContent-Type: application/octet-stream; name=\"=?utf-8?B?w5xiZXJzaWNodCDDhMOWw5wueGxzeA==?=\"\nContent-Disposition: attachment; filename=\"=?utf-8?B?w5xiZXJzaWNodCDDhMOWw5wueGxzeA==?=\"\nContent-Transfer-Encoding: base64\n\nUEsDBA==\n" +
      "--mix\nContent-Type: image/png; name=only-type-name.png\nContent-Transfer-Encoding: base64\n\niVBORw0KGgo=\n" +
      "--mix\nContent-Type: text/plain; name=notes.txt\nContent-Disposition: attachment\n\nattached text\n--mix--\n").bytes,
    "17-related-inline-image" -> Msg().s(head("Related") + "Content-Type: multipart/related; boundary=rel; type=\"text/html\"\n\n--rel\n" +
      "Content-Type: text/html; charset=us-ascii\n\n<p>Bild: <img src=\"cid:logo@x\"></p>\n--rel\nContent-Type: image/png\nContent-ID: <logo@x>\nContent-Disposition: inline\nContent-Transfer-Encoding: base64\n\niVBORw0KGgo=\n--rel--\n").bytes,
    "18-forwarded-message" -> Msg().s(head("Fwd: Weitergeleitet") + "Content-Type: multipart/mixed; boundary=fw\n\n--fw\nContent-Type: text/plain\n\nSiehe unten.\n--fw\n" +
      "Content-Type: message/rfc822\nContent-Disposition: inline\n\nFrom: Original <o@example.org>\nSubject: =?utf-8?q?Das_Original_=E2=9C=89?=\nContent-Type: multipart/alternative; boundary=inner\n\n--inner\nContent-Type: text/plain\n\nOriginaltext\n--inner\nContent-Type: text/html\n\n<p>Originaltext</p>\n--inner--\n--fw--\n").bytes,
    "19-digest" -> Msg().s(head("Digest") + "Content-Type: multipart/digest; boundary=dg\n\n--dg\n\nSubject: eins\n\nerste\n--dg\n\nSubject: zwei\n\nzweite\n--dg--\n").bytes,
    "20-signed" -> Msg().s(head("Signiert") + "Content-Type: multipart/signed; protocol=\"application/pkcs7-signature\"; micalg=sha-256; boundary=sig\n\n--sig\n" +
      "Content-Type: text/plain; charset=utf-8\n\nSignierter Text\n--sig\nContent-Type: application/pkcs7-signature; name=smime.p7s\nContent-Disposition: attachment; filename=smime.p7s\nContent-Transfer-Encoding: base64\n\nMIAGCSqGSIb3DQEHAqCAMIACAQEx\n--sig--\n").bytes,
    "21-delivery-report" -> Msg().s(head("Undelivered Mail Returned to Sender") + "Content-Type: multipart/report; report-type=delivery-status; boundary=rp\n\n--rp\n" +
      "Content-Type: text/plain\n\nThe message could not be delivered.\n--rp\nContent-Type: message/delivery-status\n\nReporting-MTA: dns; mx.example.org\n\nFinal-Recipient: rfc822; nobody@example.net\nAction: failed\nStatus: 5.1.1\n" +
      "--rp\nContent-Type: text/rfc822-headers\n\nFrom: sender@example.org\nSubject: lost\n--rp--\n").bytes,
    "22-missing-close-delimiter" -> Msg().s(head("Ohne Abschluss") + "Content-Type: multipart/mixed; boundary=open\n\n--open\nContent-Type: text/plain\n\nerster Teil\n--open\nContent-Type: text/plain; name=b.txt\nContent-Disposition: attachment\n\nzweiter Teil ohne Ende\n").bytes,
    "23-padding-and-lookalike" -> Msg().s(head("Grenzen") + "Content-Type: multipart/mixed; boundary=\"b=1\"\n\nPreamble --b=1 not at line start\n--b=1   \nContent-Type: text/plain\n\nText mit --b=1 mitten in der Zeile\n--b=1x is not a delimiter\n--b=1--  \nEpilog\n").bytes,
    "24-lf-only" -> Msg().lf("From: a@example.org\nTo: b@example.net\nSubject: Nur LF\nContent-Type: multipart/alternative; boundary=lf\n\n--lf\nContent-Type: text/plain\n\nZeilen nur mit LF\n--lf\nContent-Type: text/html\n\n<p>LF</p>\n--lf--\n").bytes,
    "25-malformed-headers" -> Msg().s("From: a@example.org\nThis line is no header\nSubject: Kaputte Kopfzeilen\nX-Empty:\nContent-Type: text/plain\n\nKörperlos\n").bytes,
    "26-no-content-type-8bit-utf8" -> Msg().raw("From: a@example.org\r\nSubject: kein Typ\r\n\r\nUTF-8 ohne Angabe: Grüße\r\n".getBytes(StandardCharsets.UTF_8)).bytes,
    "27-format-flowed" -> Msg().s(head("Flowed") + "Content-Type: text/plain; charset=us-ascii; format=flowed; delsp=yes\n\n" +
      // delsp=yes: the space before a soft break is not text; a word split at a break has one, a break between words two
      "Dies ist ein Ab \nsatz, der  \numbrochen wurde.\n> Ein Zitat, das  \n> weitergeht.\n>> Tiefer  \n>> zitiert.\n \n -- kein Trenner, gestopft\n\n-- \nSignatur\n").bytes,
    "28-broken-qp" -> Msg().s(head("QP kaputt") + "Content-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: quoted-printable\n\nGr=c3=bc=C3=9Fe =ZZ und = allein   \nweiter=\nzeile\n").bytes,
    "29-broken-base64" -> Msg().s(head("Base64 kaputt") + "Content-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: base64\n\nR3LDvMOfZSBhdXMgS8O2bG4h*\nIGRhcyBFbmRlIGZlaGx0\n").bytes,
    "30-address-forms" -> Msg().s(
      "From: \"Müller, Hans\" <hans@example.org>\nTo: undisclosed-recipients:;\nTo: team: a@example.org, \"B \\\"Bee\\\"\" <b@example.org>;\nCc: old@example.org (Old Style), =?utf-8?q?Z=C3=B6e?= <zoe@example.net>, <@r1,@r2:routed@example.org>\nSubject: Adressen\nContent-Type: text/plain\n\nx\n").bytes,
    "31-odd-content-type" -> Msg().s(head("Seltsamer Typ") + "Content-Type: TEXT/Plain (Kommentar) ; CHARSET = \"utf-8\" ; format = fixed\n\nText\n").bytes,
    "32-deep-nesting" -> Msg().s(head("Tief") + (1 to 10).map(i => s"Content-Type: multipart/mixed; boundary=d$i\n\n--d$i\n").mkString + "Content-Type: text/plain\n\nganz unten\n" + (10 to 1 by -1).map(i => s"--d$i--\n").mkString).bytes,
    "33-folded-encoded-words" -> Msg().s(head(s"${bw("Ein sehr langer Betreff mit Umlauten: Äpfel, Öl", "UTF-8")}\n ${bw(" und Übermut, über mehrere Zeilen gefaltet", "UTF-8")}\n plain tail")).s("Content-Type: text/plain\n\nx\n").bytes,
    "34-latin2" -> Msg().s(head(bw(pl, "ISO-8859-2")) + "Content-Type: text/plain; charset=iso-8859-2\nContent-Transfer-Encoding: quoted-printable\n\n" + qp(s"$pl\n".getBytes(cs("ISO-8859-2")))).bytes,
    "35-mislabeled-utf8-as-latin1" -> Msg().s(head("UTF-8 als Latin-1 deklariert") + "Content-Type: text/plain; charset=iso-8859-1\nContent-Transfer-Encoding: 8bit\n\n")
      .raw("Grüße\r\n".getBytes(StandardCharsets.UTF_8)).bytes
  )

  def write(dir: Path): Unit =
    Files.createDirectories(dir)
    messages.foreach((name, bytes) => Files.write(dir.resolve(name + ".eml"), bytes))

  def main(args: Array[String]): Unit =
    val dir = Path.of(args.headOption.getOrElse("spikes/d05-mime/corpus"))
    write(dir)
    println(s"${messages.size} messages written to $dir")
