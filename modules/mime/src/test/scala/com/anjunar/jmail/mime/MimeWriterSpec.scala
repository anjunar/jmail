package com.anjunar.jmail.mime

import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.Address

/** The writer against JMail's own reader: what is written reads back as it was meant, in 7 bits, with short lines. */
class MimeWriterSpec extends AnyFunSuite:
  private val cs = MimeCharsets.builtin

  private val ada   = Address(Some("Ada Lovelace"), "ada", "example.org")
  private val bob   = Address(Some("Bob \"the\" Builder"), "bob", "example.org")
  private val jurgen = Address(Some("Jürgen Groß"), "juergen", "example.de")

  private val base = OutgoingMessage(
    from = Seq(ada), to = Seq(bob, jurgen), cc = Seq(Address(None, "carla", "example.org")),
    subject = "Grüße aus Köln, und ein recht langer Betreff, der über mehr als eine Zeile reicht 😀",
    date = 1796720400000L, offset = 60, messageId = "abc@example.org",
    text = "Hallo Jürgen,\n\nanbei der Plan.\n.\nFrom here on\nEnde mit Leerzeichen \n" + "x" * 200)

  private def lines(bytes: Array[Byte]): Seq[String] =
    new String(bytes, US_ASCII).split("\r\n", -1).toSeq

  test("headers: date, addresses, encoded subject, ids; seven bits and folded lines") {
    val m     = base.copy(inReplyTo = Some("p@example.org"), references = Seq("o@example.org", "p@example.org"))
    val bytes = MimeWriter.write(m)
    assert(bytes.forall(b => b >= 0), "only 7 bits")
    assert(lines(bytes).forall(_.length <= 78), lines(bytes).filter(_.length > 78))
    val r = MimeParser.parse(bytes, cs)
    assert(r.defects.isEmpty, r.defects)
    assert(r.subject.contains(base.subject))
    assert(r.from == Vector(ada))
    assert(r.to == Vector(bob, jurgen))
    assert(r.cc.map(_.mailbox) == Vector("carla@example.org"))
    assert(r.messageId.contains("<abc@example.org>"))
    assert(r.headers.raw("In-Reply-To").contains("<p@example.org>"))
    assert(r.headers.raw("References").contains("<o@example.org> <p@example.org>"))
    assert(MailDate.parse(r.date.get).contains(base.date))
    assert(r.headers.raw("Bcc").isEmpty)
  }

  test("text only: quoted-printable that keeps every line, the dot and From, white space at the end") {
    val r = MimeParser.parse(MimeWriter.write(base), cs)
    assert(r.root.contentType.mimeType == "text/plain")
    assert(r.plainText.map(_.replace("\r\n", "\n")).contains(base.text + "\n"), r.plainText)
    val ascii = MimeParser.parse(MimeWriter.write(base.copy(text = "Plain text.\nTwo lines.")), cs)
    assert(ascii.root.headers.raw("Content-Transfer-Encoding").contains("7bit"))
    assert(ascii.plainText.map(_.replace("\r\n", "\n")).contains("Plain text.\nTwo lines.\n"))
  }

  test("text, HTML, an inline image and two files: mixed over related over alternative") {
    val png  = Array.tabulate[Byte](3000)(i => (i * 7).toByte)
    val m = base.copy(
      text = "Siehe Bild.",
      html = Some("<p>Siehe <img src=\"cid:img1@x\"> Bild – schön.</p>"),
      attachments = Seq(
        OutgoingAttachment("bild.png", "image/png", png, inline = Some("img1@x")),
        OutgoingAttachment("Übersicht März.pdf", "application/pdf", "%PDF-1.4".getBytes(UTF_8)),
        OutgoingAttachment("notes.txt", "text/plain", "a\nb".getBytes(UTF_8))))
    val bytes = MimeWriter.write(m)
    assert(lines(bytes).forall(_.length <= 78), lines(bytes).filter(_.length > 78))
    val r = MimeParser.parse(bytes, cs)
    assert(r.defects.isEmpty, r.defects)
    assert(r.root.contentType.mimeType == "multipart/mixed")
    assert(r.root.children.map(_.contentType.mimeType) == Vector("multipart/related", "application/pdf", "text/plain"))
    val related = r.root.children.head
    assert(related.children.map(_.contentType.mimeType) == Vector("multipart/alternative", "image/png"))
    assert(r.plainText.map(_.trim).contains("Siehe Bild."))
    assert(r.htmlText.exists(_.contains("Bild – schön.")))
    val img = related.children(1)
    assert(img.headers.raw("Content-ID").contains("<img1@x>"))
    assert(img.decodedBody.bytes.sameElements(png))
    // The reader counts the inline image among the files too; it says so in its disposition.
    val files = r.attachments.filter(_.disposition.exists(_.isAttachment))
    assert(files.flatMap(_.filename) == Vector("Übersicht März.pdf", "notes.txt"))
    assert(new String(files(1).decodedBody.bytes, UTF_8) == "a\nb")
  }

  test("dates in other zones, and the end of a month") {
    assert(MimeWriter.date(0L, 0) == "Thu, 01 Jan 1970 00:00:00 +0000")
    assert(MimeWriter.date(951782400000L, -330) == "Mon, 28 Feb 2000 18:30:00 -0530")
    assert(MimeWriter.date(1709164800000L, 0) == "Thu, 29 Feb 2024 00:00:00 +0000")
    assert(MimeWriter.messageId(Array[Byte](1, -1), "example.org") == "01FF@example.org")
  }
