package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.MailException
import com.anjunar.scalaee.json.Json

import java.io.{BufferedOutputStream, File}
import java.util.concurrent.atomic.AtomicBoolean

/** The two byte streams to a running host, as the service sees them; a test puts a host of its own behind it. */
trait HostConnection:
  /** Writes the frames in one piece: no other frame comes between them. */
  def send(frames: Seq[Frame]): Unit
  /** Orderly end: `shutdown`, then the input closes; the host ends by itself (11.7). */
  def close(): Unit
  /** The host hangs or speaks nonsense: it is ended without asking. */
  def kill(): Unit

/** Starts a host. `onFrame` runs on the reader thread, in the order the host wrote; `onExit` once, at the end. */
trait HostLauncher:
  def launch(onFrame: Frame => Unit, onExit: Int => Unit): HostConnection

/** The browser host as a neighbouring process (ARCHITECTURE.md 11.4, 11.7): started with its standard input and output
  * as the two byte streams of the protocol (A-M3). Frames from the host arrive on a reader thread of its own; the
  * caller hands them on. Ordinary JDK: ProcessBuilder and pipes, no CEF header, no callback into the image.
  */
final class BrowserHostProcess private (process: Process, onFrame: Frame => Unit, onExit: Int => Unit)
    extends HostConnection:
  private val out    = BufferedOutputStream(process.getOutputStream, 65536)
  private val closed = AtomicBoolean(false)

  private val reader = Thread.ofPlatform().daemon().name("browser-host-reader").start { () =>
    val in     = process.getInputStream
    val frames = FrameReader()
    val buffer = new Array[Byte](65536)
    try
      var n = in.read(buffer)
      while n >= 0 do
        frames.feed(buffer, 0, n).foreach(onFrame)
        n = in.read(buffer)
    catch case _: MailException | _: java.io.IOException => process.destroy() // a bad frame ends the connection
    onExit(process.waitFor())
  }

  def pid: Long = process.pid()

  def send(frames: Seq[Frame]): Unit = synchronized {
    if !closed.get then
      try
        frames.foreach(f => out.write(Frame.encode(f)))
        out.flush()
      catch case _: java.io.IOException => () // the host is gone; the reader reports its end
  }

  /** A message without stream; kept for the spike of D0.1. */
  def send(message: Json.Obj): Unit = send(Seq(Frame.message(0, message)))

  def close(): Unit =
    send(Seq(Frame.message(0, Json.Obj("type" -> Json.Str("shutdown")))))
    synchronized {
      closed.set(true)
      try out.close() catch case _: java.io.IOException => ()
    }

  def shutdown(): Unit = close()

  def kill(): Unit =
    closed.set(true)
    process.destroyForcibly()

object BrowserHostProcess:
  /** Messages only, for the spike of D0.1. */
  def start(executable: File, onMessage: Json => Unit, onExit: Int => Unit): BrowserHostProcess =
    BrowserHostProcess(spawn(executable), f => if f.kind == FrameKind.Message then message(f).foreach(onMessage), onExit)

  /** `arguments`: switches for Chromium; JMail passes none, a test may. */
  def launcher(executable: File, arguments: Seq[String] = Nil): HostLauncher = new HostLauncher:
    def launch(onFrame: Frame => Unit, onExit: Int => Unit): HostConnection =
      BrowserHostProcess(spawn(executable, arguments), onFrame, onExit)

  private def spawn(executable: File, arguments: Seq[String] = Nil): Process =
    ProcessBuilder((executable.getAbsolutePath +: arguments)*)
      .directory(executable.getParentFile)
      .redirectError(ProcessBuilder.Redirect.DISCARD)
      .start()

  /** The host is foreign input (R-M16): anything but a JSON object is skipped. */
  private[browser] def message(frame: Frame): Option[Json.Obj] =
    try
      frame.json match
        case o: Json.Obj => Some(o)
        case _           => None
    catch case _: RuntimeException => None
