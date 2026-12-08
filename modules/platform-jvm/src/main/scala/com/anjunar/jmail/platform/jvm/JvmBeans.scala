package com.anjunar.jmail.platform.jvm

import java.security.{MessageDigest, SecureRandom}
import java.util.concurrent.{Executors, ScheduledExecutorService, TimeUnit}
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

import com.anjunar.jmail.domain.{Cancel, Timestamp}
import com.anjunar.jmail.spi.{Charsets, Clock, Crypto, Endpoint, Scheduled, Tasks, Timeouts, Transport, TransportConnector, TransportSecurity}
import com.anjunar.scalaee.cdi.context.ApplicationScoped

// The ports every JVM platform shares (13.1): the desktop and, later, Android take them as they are.

@ApplicationScoped
class JvmCharsets extends Charsets:
  def decode(bytes: Array[Byte], offset: Int, length: Int, charset: String): Option[String] =
    JdkCharsets.decode(bytes, offset, length, charset)
  def encode(text: String, charset: String): Option[Array[Byte]] = JdkCharsets.encode(text, charset)

@ApplicationScoped
class JvmTransportConnector extends TransportConnector:
  private val connector = JsseTransportConnector()
  def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport =
    connector.connect(endpoint, security, timeouts, cancel)

/** SCRAM, the blob store and PKCE on the JCA (13.1). */
@ApplicationScoped
class JcaCrypto extends Crypto:
  private val random = SecureRandom()

  def sha256(bytes: Array[Byte]): Array[Byte] = MessageDigest.getInstance("SHA-256").digest(bytes)

  def hmacSha256(key: Array[Byte], data: Array[Byte]): Array[Byte] =
    val mac = Mac.getInstance("HmacSHA256")
    // An empty key is legal in HMAC, but not in SecretKeySpec; HMAC pads it with zeros to one block either way.
    mac.init(SecretKeySpec(if key.isEmpty then new Array[Byte](1) else key, "HmacSHA256"))
    mac.doFinal(data)

  /** PBKDF2 over the bytes as they are (RFC 8018). The JCA's own takes chars and encodes them as UTF-8 itself, which
    * would change a SCRAM password that is already normalized and encoded.
    */
  def pbkdf2Sha256(password: Array[Byte], salt: Array[Byte], iterations: Int, bytes: Int): Array[Byte] =
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(if password.isEmpty then new Array[Byte](1) else password, "HmacSHA256"))
    val out   = new Array[Byte](bytes)
    var block = 1
    var at    = 0
    while at < bytes do
      mac.update(salt)
      var u = mac.doFinal(Array((block >>> 24).toByte, (block >>> 16).toByte, (block >>> 8).toByte, block.toByte))
      val t = u.clone()
      var i = 1
      while i < iterations do
        u = mac.doFinal(u)
        var j = 0
        while j < t.length do
          t(j) = (t(j) ^ u(j)).toByte
          j += 1
        i += 1
      val n = math.min(t.length, bytes - at)
      System.arraycopy(t, 0, out, at, n)
      at += n
      block += 1
    out

  def random(bytes: Int): Array[Byte] =
    val out = new Array[Byte](bytes)
    random.nextBytes(out)
    out

/** Blocking work on virtual threads, native calls on platform threads, timers on one daemon thread (13.1). */
@ApplicationScoped
class JvmTasks extends Tasks:
  private val virtual = Thread.ofVirtual().name("jmail-worker-", 0).factory()
  private val native  = Thread.ofPlatform().daemon().name("jmail-platform-", 0).factory()
  private val timers: ScheduledExecutorService =
    Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("jmail-timer").factory())

  def worker(name: String, work: () => Unit): Unit   = virtual.newThread(() => work()).start()
  def platform(name: String, work: () => Unit): Unit = native.newThread(() => work()).start()

  def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled =
    val future = timers.schedule((() => worker(name, work)): Runnable, delayMillis, TimeUnit.MILLISECONDS)
    new Scheduled:
      def cancel(): Unit = future.cancel(false)

@ApplicationScoped
class SystemClock extends Clock:
  def now(): Timestamp       = Timestamp(System.currentTimeMillis())
  def monotonicNanos(): Long = System.nanoTime()
