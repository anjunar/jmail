package com.anjunar.jmail.platform.desktop

import java.lang.foreign.{Arena, MemorySegment, SymbolLookup}
import java.lang.foreign.ValueLayout.{ADDRESS, JAVA_BYTE, JAVA_INT}
import java.nio.charset.StandardCharsets.UTF_16LE

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.SecretStore
import com.anjunar.scalaee.cdi.context.ApplicationScoped

/** Secrets in the Windows Credential Manager (13.1, 14.2), as generic credentials of this user on this machine, under
  * `JMail:<key>`. The value is the secret as UTF-16, as Windows' own tools show it. Interim on advapi32 directly; with
  * jmail_native the same calls move there, together with the DPAPI file for values beyond the manager's 2560 bytes.
  * Every buffer that held the secret is overwritten before it is let go.
  */
@ApplicationScoped
class WindowsSecretStore extends SecretStore:
  import WindowsSecretStore.*
  import WindowsDowncalls as D

  private val advapi = SymbolLookup.libraryLookup("Advapi32", Arena.global())
  private def f(name: String): MemorySegment =
    advapi.find(name).orElseThrow(() => MailException(MailError.Unsupported(s"advapi32 $name")))
  private val readF   = f("CredReadW")
  private val writeF  = f("CredWriteW")
  private val deleteF = f("CredDeleteW")
  private val freeF   = f("CredFree")

  def load(key: String): Option[Array[Char]] =
    val arena = Arena.ofConfined()
    try
      val out = arena.allocate(ADDRESS)
      val ok  = (D.I_PIIP.invokeExact(readF, arena.allocateFrom(target(key), UTF_16LE), TypeGeneric, 0, out): Int)
      if ok == 0 then None
      else
        val credential = out.get(ADDRESS, 0).reinterpret(CredentialSize)
        try
          val size = credential.get(JAVA_INT, BlobSizeAt)
          val blob = credential.get(ADDRESS, BlobAt).reinterpret(size.toLong)
          val chars = new Array[Char](size / 2)
          var i = 0
          while i < chars.length do
            chars(i) = ((blob.get(JAVA_BYTE, 2L * i) & 0xff) | ((blob.get(JAVA_BYTE, 2L * i + 1) & 0xff) << 8)).toChar
            i += 1
          blob.fill(0)
          Some(chars)
        finally (D.V_P.invokeExact(freeF, credential): Unit)
    finally arena.close()

  def store(key: String, secret: Array[Char]): Unit =
    val size = secret.length * 2
    if size > MaxBlob then MailException.raise(MailError.LimitExceeded("credential", size.toLong))
    val arena = Arena.ofConfined()
    val blob  = arena.allocate(math.max(size, 1).toLong)
    try
      var i = 0
      while i < secret.length do
        blob.set(JAVA_BYTE, 2L * i, secret(i).toByte)
        blob.set(JAVA_BYTE, 2L * i + 1, (secret(i) >>> 8).toByte)
        i += 1
      val credential = arena.allocate(CredentialSize, 8)
      credential.set(JAVA_INT, TypeAt, TypeGeneric)
      credential.set(ADDRESS, TargetAt, arena.allocateFrom(target(key), UTF_16LE))
      credential.set(JAVA_INT, BlobSizeAt, size)
      credential.set(ADDRESS, BlobAt, blob)
      credential.set(JAVA_INT, PersistAt, PersistLocalMachine)
      credential.set(ADDRESS, UserNameAt, arena.allocateFrom(key, UTF_16LE))
      val ok = (D.I_PI.invokeExact(writeF, credential, 0): Int)
      if ok == 0 then MailException.raise(MailError.Io("credential manager: write refused"))
    finally
      blob.fill(0)
      arena.close()

  def remove(key: String): Unit =
    val arena = Arena.ofConfined()
    try
      val _ = (D.I_PII.invokeExact(deleteF, arena.allocateFrom(target(key), UTF_16LE), TypeGeneric, 0): Int)
    finally arena.close()

object WindowsSecretStore:
  def target(key: String): String = s"JMail:$key"

  private val TypeGeneric         = 1
  private val PersistLocalMachine = 2
  /** CRED_MAX_CREDENTIAL_BLOB_SIZE. */
  private val MaxBlob             = 5 * 512

  // CREDENTIALW on x64.
  private val CredentialSize = 80L
  private val TypeAt         = 4L
  private val TargetAt       = 8L
  private val BlobSizeAt     = 32L
  private val BlobAt         = 40L
  private val PersistAt      = 48L
  private val UserNameAt     = 72L
