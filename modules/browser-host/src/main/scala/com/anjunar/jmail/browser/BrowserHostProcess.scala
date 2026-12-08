package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.MailException
import com.anjunar.scalaee.json.Json

import java.io.{BufferedOutputStream, File}
import java.util.concurrent.atomic.AtomicBoolean

/** The browser host as a neighbouring process (ARCHITECTURE.md 11.4, 11.7): started with its standard input and output
  * as the two byte streams of the protocol (A-M3). Messages from the host arrive on a reader thread of its own; the
  * caller hands them to its own thread. Ordinary JDK: ProcessBuilder and pipes, no CEF header, no callback into the
  * image.
  */
final class BrowserHostProcess private (process: Process, onMessage: Json => Unit, onExit: Int => Unit):
  private val out    = BufferedOutputStream(process.getOutputStream, 65536)
  private val closed = AtomicBoolean(false)

  private val reader = Thread.ofPlatform().daemon().name("browser-host-reader").start { () =>
    val in     = process.getInputStream
    val frames = FrameReader()
    val buffer = new Array[Byte](65536)
    try
      var n = in.read(buffer)
      while n >= 0 do
        frames.feed(buffer, 0, n).foreach { f =>
          if f.kind == FrameKind.Message then
            f.json match
              case o: Json.Obj => onMessage(o)
              case _           => () // the host is foreign input (R-M16): anything but an object is skipped
        }
        n = in.read(buffer)
    catch case _: MailException | _: java.io.IOException => process.destroy()
    onExit(process.waitFor())
  }

  def pid: Long = process.pid()

  def send(message: Json.Obj): Unit = synchronized {
    if !closed.get then
      out.write(Frame.encode(Frame.message(0, message)))
      out.flush()
  }

  /** Orderly end; the host also ends by itself when its input closes. */
  def shutdown(): Unit =
    try send(Json.Obj("type" -> Json.Str("shutdown")))
    catch case _: java.io.IOException => ()
    closed.set(true)
    try out.close() catch case _: java.io.IOException => ()

object BrowserHostProcess:
  def start(executable: File, onMessage: Json => Unit, onExit: Int => Unit): BrowserHostProcess =
    val process = ProcessBuilder(executable.getAbsolutePath)
      .directory(executable.getParentFile)
      .redirectError(ProcessBuilder.Redirect.DISCARD)
      .start()
    BrowserHostProcess(process, onMessage, onExit)
