package com.anjunar.jmail.spike.mime

import jakarta.mail.internet.{ContentType, InternetAddress, MimeMessage, MimeMultipart, MimeUtility}
import jakarta.mail.util.SharedByteArrayInputStream
import jakarta.mail.{Address, Message, Multipart, Part, Session}

import java.io.InputStream
import java.util.Properties

/** The view of Angus Mail 2.0.5, the reference (8.10). Set up as a tolerant client would set it up: raw UTF-8 in
  * headers allowed, encoded words without the strict spacing rule, encoded words in file names decoded, lenient
  * parameters and addresses, broken base64 ignored, unknown transfer encodings read as they are.
  */
object Angus:
  val properties: Properties =
    val p = Properties()
    Seq(
      "mail.mime.allowutf8"                   -> "true",
      "mail.mime.decodetext.strict"           -> "false",
      "mail.mime.decodefilename"              -> "true",
      "mail.mime.decodeparameters"            -> "true",
      "mail.mime.parameters.strict"           -> "false",
      "mail.mime.address.strict"              -> "false",
      "mail.mime.base64.ignoreerrors"         -> "true",
      "mail.mime.ignoreunknownencoding"       -> "true",
      "mail.mime.multipart.ignoremissingendboundary"       -> "true",
      "mail.mime.multipart.ignoremissingboundaryparameter" -> "true"
    ).foreach((k, v) => p.setProperty(k, v))
    p

  // MimeUtility and ParameterList read some of these from the system properties only
  properties.forEach((k, v) => System.setProperty(k.toString, v.toString))

  private val session = Session.getInstance(properties)

  def view(bytes: Array[Byte]): View =
    val m     = MimeMessage(session, SharedByteArrayInputStream(bytes))
    val parts = Vector.newBuilder[PartView]
    walk(m, "", parts)
    View(attempt(Option(m.getSubject).getOrElse("")), addresses(m.getFrom), addresses(m.getRecipients(Message.RecipientType.TO)),
      addresses(m.getRecipients(Message.RecipientType.CC)), parts.result())

  private def attempt(f: => String): String = try f catch case e: Exception => View.failed(e)

  private def addresses(as: => Array[Address]): Vector[String] =
    try
      Option(as).toVector.flatten.flatMap {
        case a: InternetAddress if a.isGroup => Option(a.getGroup(false)).toVector.flatten.map(one)
        case a: InternetAddress              => Vector(one(a))
        case a                               => Vector(a.toString)
      }
    catch case e: Exception => Vector(View.failed(e))

  private def one(a: InternetAddress): String = View.address(Option(a.getPersonal), a.getAddress)

  private def child(path: String, n: Int) = if path.isEmpty then n.toString else s"$path.$n"

  private def walk(p: Part, path: String, out: scala.collection.mutable.Builder[PartView, Vector[PartView]]): Unit =
    val base = attempt(ContentType(p.getContentType).getBaseType.toLowerCase(java.util.Locale.ROOT))
    val disp = attempt(Option(p.getDisposition).map(_.toLowerCase(java.util.Locale.ROOT)).getOrElse(""))
    val name = attempt(Option(p.getFileName).getOrElse(""))
    if base.startsWith("multipart/") then
      out += PartView(path, base, disp, name, "")
      try
        val mp = p.getContent match
          case m: Multipart => m
          case _            => MimeMultipart(p.getDataHandler.getDataSource)
        (0 until mp.getCount).foreach(i => walk(mp.getBodyPart(i), child(path, i + 1), out))
      catch case e: Exception => out += PartView(child(path, 1), "<error>", "", "", View.failed(e))
    else if base == "message/rfc822" || base == "message/global" then
      out += PartView(path, base, disp, name, "")
      try
        p.getContent match
          case inner: Part => walk(inner, if path.isEmpty then "1" else path, out)
          case other       => out += PartView(path, "<error>", "", "", s"content is ${other.getClass.getName}")
      catch case e: Exception => out += PartView(path, "<error>", "", "", View.failed(e))
    else
      val content =
        try
          if base.startsWith("text/") then
            p.getContent match
              case s: String       => View.text(s)
              case in: InputStream =>
                val charset = Option(ContentType(p.getContentType).getParameter("charset")).getOrElse("us-ascii")
                View.text(String(in.readAllBytes(), MimeUtility.javaCharset(charset)))
              case other           => s"content is ${other.getClass.getName}"
          else View.bytes(p.getInputStream.readAllBytes())
        catch case e: Exception => View.failed(e)
      out += PartView(path, base, disp, name, content)
