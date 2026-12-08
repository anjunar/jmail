package com.anjunar.jmail.platform.jvm

import com.anjunar.jmail.domain.{Cancel, MailError, MailException}
import com.anjunar.jmail.spi.*

import java.io.{IOException, InputStream, OutputStream, BufferedOutputStream}
import java.net.{InetSocketAddress, Socket, SocketTimeoutException, UnknownHostException}
import java.security.MessageDigest
import java.security.cert.CertificateException
import javax.net.ssl.{SSLContext, SSLHandshakeException, SSLSocket, SSLSocketFactory}

/** The transport of Desktop and Android: sockets and TLS of the JDK (ARCHITECTURE.md 13.1, platform-jvm). Trust is the
  * JDK's default trust manager for now; checking chains against the store of the operating system is D0.2's question
  * (A-M5) and comes with jmail_native.
  */
final class JsseTransportConnector(context: SSLContext = SSLContext.getDefault) extends TransportConnector:

  def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
    cancel.check()
    guarded {
      val plain = Socket()
      try
        plain.connect(InetSocketAddress(endpoint.host, endpoint.port), timeouts.connect)
        plain.setSoTimeout(timeouts.read)
        plain.setTcpNoDelay(true)
        val transport = JsseTransport(plain, endpoint, context.getSocketFactory)
        if security == TransportSecurity.ImplicitTls then transport.startTls()
        transport
      catch
        case e: Throwable =>
          plain.close()
          throw e
    }

  private[jvm] def guarded[T](body: => T): T =
    try body
    catch
      case e: MailException          => throw e
      case e: UnknownHostException   => MailException.raise(MailError.Unreachable(s"unknown host ${e.getMessage}"))
      case e: SocketTimeoutException => MailException.raise(MailError.Timeout(String.valueOf(e.getMessage)))
      case e: SSLHandshakeException if isTrustFailure(e) =>
        MailException.raise(MailError.Untrusted(String.valueOf(e.getMessage), Nil))
      case e: IOException            => MailException.raise(MailError.Io(s"${e.getClass.getSimpleName}: ${e.getMessage}"))

  private def isTrustFailure(e: Throwable): Boolean =
    Iterator.iterate(e)(_.getCause).takeWhile(_ != null).exists(_.isInstanceOf[CertificateException])

private final class JsseTransport(plain: Socket, endpoint: Endpoint, factory: SSLSocketFactory) extends Transport:
  private var socket: Socket        = plain
  private var in: InputStream       = plain.getInputStream
  private var out: OutputStream     = BufferedOutputStream(plain.getOutputStream, 16384)
  private var info: Option[TlsInfo] = None

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = io(in.read(buffer, offset, length))
  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = io(out.write(buffer, offset, length))
  def flush(): Unit = io(out.flush())
  def tls: Option[TlsInfo] = info

  def startTls(): TlsInfo =
    if info.isDefined then MailException.raise(MailError.ProtocolViolation("TLS is already active"))
    io {
      out.flush()
      val ssl = factory.createSocket(plain, endpoint.host, endpoint.port, true).asInstanceOf[SSLSocket]
      val parameters = ssl.getSSLParameters
      parameters.setEndpointIdentificationAlgorithm("HTTPS") // host name check, RFC 6125 as for HTTPS (RFC 8314 5.5)
      parameters.setProtocols(Array("TLSv1.3", "TLSv1.2"))
      ssl.setSSLParameters(parameters)
      ssl.startHandshake()
      val session = ssl.getSession
      val chain   = session.getPeerCertificates.toSeq.map(_.getEncoded)
      val digest  = MessageDigest.getInstance("SHA-256").digest(chain.head)
      val tlsInfo = TlsInfo(session.getProtocol, session.getCipherSuite, chain, digest.map(b => f"${b & 0xff}%02X").mkString(":"))
      socket = ssl
      in = ssl.getInputStream
      out = BufferedOutputStream(ssl.getOutputStream, 16384)
      info = Some(tlsInfo)
      tlsInfo
    }

  def close(): Unit =
    try socket.close()
    catch case _: IOException => ()

  private def io[T](body: => T): T =
    try body
    catch
      case e: MailException          => throw e
      case e: SocketTimeoutException => MailException.raise(MailError.Timeout(String.valueOf(e.getMessage)))
      case e: SSLHandshakeException if e.getCause != null || e.getMessage != null =>
        val trust = Iterator.iterate[Throwable](e)(_.getCause).takeWhile(_ != null).exists(_.isInstanceOf[CertificateException])
        if trust then MailException.raise(MailError.Untrusted(String.valueOf(e.getMessage), Nil))
        else MailException.raise(MailError.Io(s"TLS: ${e.getMessage}"))
      case e: IOException => MailException.raise(MailError.Io(s"${e.getClass.getSimpleName}: ${e.getMessage}"))
