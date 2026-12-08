package com.anjunar.jmail.platform.desktop

import java.io.{IOException, OutputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardCopyOption, StandardOpenOption}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

import com.anjunar.jmail.spi.{Log, LogLevel}
import com.anjunar.scalaee.cdi.context.ApplicationScoped

/** The log of 18.6 in `logs\jmail.log`: one line per entry, never contents, subjects or credentials (the callers see to
  * that). At 4 MiB the file moves to `jmail.log.1`. Warnings and errors also go to the error stream. A log that cannot
  * be written stays silent: logging never takes JMail down.
  */
class FileLog(folder: Path, threshold: LogLevel) extends Log:
  import FileLog.*
  private val file             = folder.resolve("jmail.log")
  private var out: OutputStream = null
  private var size             = 0L

  def isEnabled(level: LogLevel): Boolean = level.ordinal >= threshold.ordinal

  def log(level: LogLevel, area: String, message: String, error: Option[Throwable]): Unit =
    if isEnabled(level) then
      val text = StringBuilder()
        .append(LocalDateTime.now().format(Stamp)).append(' ')
        .append(level.toString.toUpperCase(java.util.Locale.ROOT)).append(' ')
        .append(area).append(": ").append(message.replace('\n', ' ').replace('\r', ' '))
      error.foreach(e => text.append(" [").append(e.getClass.getName).append(']'))
      text.append(System.lineSeparator())
      val line = text.toString
      if level.ordinal >= LogLevel.Warn.ordinal then System.err.print(line)
      write(line.getBytes(UTF_8))

  private def write(bytes: Array[Byte]): Unit = synchronized {
    try
      if out == null then open()
      if size + bytes.length > MaxSize then
        out.close()
        Files.move(file, folder.resolve("jmail.log.1"), StandardCopyOption.REPLACE_EXISTING)
        open()
      out.write(bytes)
      out.flush()
      size += bytes.length
    catch case _: IOException => out = null
  }

  private def open(): Unit =
    Files.createDirectories(folder)
    out = Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    size = Files.size(file)

object FileLog:
  final val MaxSize = 4L << 20
  private val Stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS")

/** The bean: `logs\` of this start; `-Djmail.log=debug` shows more. */
@ApplicationScoped
class DesktopLog extends FileLog(
  DesktopLocations.current().of(com.anjunar.jmail.spi.AppDirectory.Logs),
  LogLevel.values.find(_.toString.equalsIgnoreCase(System.getProperty("jmail.log", "info"))).getOrElse(LogLevel.Info))
