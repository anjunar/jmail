package com.anjunar.jmail.platform.desktop

import java.io.File
import java.nio.{ByteBuffer, CharBuffer}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.Arrays
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

import com.anjunar.jmail.domain.{MailError, MailException}

/** Programs of Linux and macOS that the backends use (`secret-tool`, `security`, `osascript`), as in JCommander: secrets
  * and texts travel over standard input, never on the command line, where others could read them.
  */
private[desktop] object SystemTools:
  final case class Result(exit: Int, out: Array[Byte], err: Array[Byte]):
    def ok: Boolean = exit == 0

  /** Whether the program `name` is on the `PATH`. */
  def onPath(name: String): Boolean =
    Option(System.getenv("PATH")).toSeq.flatMap(_.split(File.pathSeparator)).filter(_.nonEmpty)
      .exists(folder => Files.isExecutable(Path.of(folder, name)))

  /** Runs a program to its end; one that hangs, such as a key ring waiting for its password, is ended in time. */
  def run(command: Seq[String], input: Array[Byte] = Array.emptyByteArray, timeoutSeconds: Long = 60): Result =
    val process =
      try ProcessBuilder(command*).start()
      catch case _: java.io.IOException => MailException.raise(MailError.Unsupported(command.head))
    val out = read(process.getInputStream)
    val err = read(process.getErrorStream)
    try process.getOutputStream.write(input)
    catch case _: java.io.IOException => () // it ended without reading
    finally
      try process.getOutputStream.close()
      catch case _: java.io.IOException => ()
    if !process.waitFor(timeoutSeconds, TimeUnit.SECONDS) then
      process.destroyForcibly()
      MailException.raise(MailError.Io(s"${command.head} did not finish"))
    Result(process.exitValue(), out(), err())

  private def read(stream: java.io.InputStream): () => Array[Byte] =
    val bytes  = AtomicReference(Array.emptyByteArray)
    val reader = Thread.ofVirtual().start { () =>
      try bytes.set(stream.readAllBytes())
      catch case _: java.io.IOException => ()
    }
    () =>
      reader.join()
      bytes.get

  /** The secret as UTF-8 without a copy left behind; the caller overwrites the result. */
  def utf8(secret: Array[Char]): Array[Byte] =
    val buffer = UTF_8.encode(CharBuffer.wrap(secret))
    val bytes  = new Array[Byte](buffer.remaining())
    buffer.get(bytes)
    Arrays.fill(buffer.array(), 0.toByte)
    bytes

  /** The same back; `bytes` are overwritten. */
  def secret(bytes: Array[Byte]): Array[Char] =
    val buffer = UTF_8.decode(ByteBuffer.wrap(bytes))
    val chars  = new Array[Char](buffer.remaining())
    buffer.get(chars)
    Arrays.fill(buffer.array(), '\u0000')
    Arrays.fill(bytes, 0.toByte)
    chars
