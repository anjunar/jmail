package com.anjunar.jmail.spi

import com.anjunar.scalaee.reflection.annotation.reflect

import com.anjunar.jmail.domain.Cancel

// jmail-spi: ports are blocking, without Properties and without platform types (13.4). Failures are raised as
// MailException carrying a MailError.

final case class Endpoint(host: String, port: Int)

enum TransportSecurity:
  /** TLS from the first byte (RFC 8314, preferred). */
  case ImplicitTls
  /** Plain until the protocol asks for STARTTLS. */
  case StartTls
  /** Plain text; only for tests and the loopback. */
  case Plain

/** Milliseconds. */
final case class Timeouts(connect: Int, read: Int)

object Timeouts:
  val default: Timeouts = Timeouts(connect = 15000, read = 60000)

/** What the TLS layer negotiated: protocol, cipher suite, the peer chain as DER, the SHA-256 fingerprint of the leaf. */
final case class TlsInfo(protocol: String, cipherSuite: String, chain: Seq[Array[Byte]], fingerprint: String)

@reflect
trait TransportConnector:
  def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport

/** A byte stream to a server. One reader, one writer. The core sees bytes, not sockets (13.2). */
trait Transport:
  /** Reads up to `length` bytes; -1 at the end of the stream. */
  def read(buffer: Array[Byte], offset: Int, length: Int): Int
  def write(buffer: Array[Byte], offset: Int, length: Int): Unit
  def flush(): Unit
  def startTls(): TlsInfo
  def tls: Option[TlsInfo]
  def close(): Unit
