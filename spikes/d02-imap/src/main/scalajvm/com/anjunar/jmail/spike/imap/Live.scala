package com.anjunar.jmail.spike.imap

import com.anjunar.jmail.domain.{Cancel, MailException}
import com.anjunar.jmail.imap.*
import com.anjunar.jmail.platform.jvm.JsseTransportConnector
import com.anjunar.jmail.spi.*

object Runtime:
  val name: String =
    if System.getProperty("org.graalvm.nativeimage.imagecode") != null then "GraalVM Native Image"
    else s"HotSpot ${System.getProperty("java.version")}"

/** Part 3 of D0.2: a real server over implicit TLS (port 993). Without a user it stops after the capabilities, so it
  * sends nothing but CAPABILITY and LOGOUT. With a user (password from JMAIL_IMAP_PASSWORD) it logs in, lists the
  * folders, examines INBOX read-only and fetches the envelopes of the newest 500 messages, timing them (B-M4).
  */
object Live:
  def run(args: Seq[String]): Unit =
    val host = args.headOption.getOrElse(sys.error("--live host [port] [user]"))
    val port = args.lift(1).map(_.toInt).getOrElse(993)
    val user = args.lift(2)
    val trace = new ProtocolTrace:
      def sent(line: String): Unit = println(s"C: $line")
      def received(response: ImapResponse): Unit =
        val s = Show.response(response)
        println(s"S: ${if s.length > 160 then s.take(160) + " …" else s}")
    try
      val started   = System.nanoTime()
      val transport = JsseTransportConnector().connect(Endpoint(host, port), TransportSecurity.ImplicitTls, Timeouts.default, Cancel.none)
      val connected = System.nanoTime()
      transport.tls.foreach { t =>
        println(s"= tls ${t.protocol} ${t.cipherSuite} chain=${t.chain.size} leaf-sha256=${t.fingerprint.take(23)}…")
      }
      println(s"= trust store: ${Option(System.getProperty("javax.net.ssl.trustStore")).getOrElse("built-in (cacerts of the JDK/image)")}")
      println(s"= connect+handshake ${(connected - started) / 1000000} ms")
      val session = ImapSession.open(transport, trace = trace)
      session.capability()
      user match
        case None => ()
        case Some(u) =>
          val password = sys.env.getOrElse("JMAIL_IMAP_PASSWORD", sys.error("JMAIL_IMAP_PASSWORD is not set"))
          session.login(u, password)
          val folders = session.list()
          println(s"= ${folders.size} folders: ${folders.map(_.name).take(20).mkString(", ")}")
          val selected = session.select("INBOX")
          println(s"= INBOX $selected")
          if selected.exists > 0 then
            val from = math.max(1L, selected.exists - 499)
            val t0 = System.nanoTime()
            val items = session.fetch(s"$from:*", "UID FLAGS RFC822.SIZE ENVELOPE")
            val ms = math.max(1L, (System.nanoTime() - t0) / 1000000)
            println(s"= fetched ${items.size} envelopes in $ms ms (${items.size * 1000L / ms} per second, incl. network)")
            items.takeRight(3).foreach(i => println(s"=   ${i.uid.getOrElse(-1)} ${i.envelope.map(Show.envelope).getOrElse("-")}"))
      session.logout()
    catch case e: MailException => println(s"! ${e.error}")
