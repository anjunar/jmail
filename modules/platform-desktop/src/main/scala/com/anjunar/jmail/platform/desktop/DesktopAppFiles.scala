package com.anjunar.jmail.platform.desktop

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.{FileChannel, OverlappingFileLockException}
import java.nio.file.{AtomicMoveNotSupportedException, Files, Path, StandardCopyOption, StandardOpenOption}

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{AppDirectory, AppFiles, FileLock}
import com.anjunar.scalaee.cdi.context.ApplicationScoped

/** Where the desktop keeps its files (14.4). Windows: what follows the user in `%APPDATA%\JMail`, what belongs to this
  * machine in `%LOCALAPPDATA%\JMail`. macOS: `~/Library/Application Support/JMail`, with `Caches` and `Logs` beside it.
  * Linux: the folders of the XDG specification. `--profile <folder>` (the system property `jmail.profile`) puts
  * everything into one folder: for tests, a second instance and the smoke test.
  */
final case class DesktopLocations(config: Path, local: Path, cache: Path, logs: Path):
  def of(directory: AppDirectory): Path = directory match
    case AppDirectory.Config => config
    case AppDirectory.Data   => local
    case AppDirectory.Blobs  => local.resolve("blobs")
    case AppDirectory.Cache  => cache
    case AppDirectory.Logs   => logs

object DesktopLocations:
  final val ProfileProperty = "jmail.profile"

  def current(): DesktopLocations =
    Option(System.getProperty(ProfileProperty)).filter(_.nonEmpty) match
      case Some(folder) =>
        val root = Path.of(folder).toAbsolutePath
        DesktopLocations(root, root)
      case None => of(Desktop.current, Path.of(System.getProperty("user.home")), name => Option(System.getenv(name)))

  /** Cache and logs inside the local folder. */
  def apply(config: Path, local: Path): DesktopLocations = DesktopLocations(config, local, local.resolve("cache"), local.resolve("logs"))

  private[desktop] def of(desktop: Desktop, home: Path, environment: String => Option[String]): DesktopLocations =
    // XDG: a relative path counts as none.
    def folder(variable: String, fallback: Path): Path =
      environment(variable).filter(_.nonEmpty).map(Path.of(_)).filter(_.isAbsolute).getOrElse(fallback)
    desktop match
      case Desktop.Windows =>
        DesktopLocations(folder("APPDATA", home.resolve("AppData/Roaming")).resolve("JMail"),
          folder("LOCALAPPDATA", home.resolve("AppData/Local")).resolve("JMail"))
      case Desktop.MacOs =>
        val library = home.resolve("Library")
        val support = library.resolve("Application Support/JMail")
        DesktopLocations(support, support, library.resolve("Caches/JMail"), library.resolve("Logs/JMail"))
      case Desktop.Linux =>
        DesktopLocations(folder("XDG_CONFIG_HOME", home.resolve(".config")).resolve("jmail"),
          folder("XDG_DATA_HOME", home.resolve(".local/share")).resolve("jmail"),
          folder("XDG_CACHE_HOME", home.resolve(".cache")).resolve("jmail"),
          folder("XDG_STATE_HOME", home.resolve(".local/state")).resolve("jmail"))

/** `AppFiles` on `java.nio.file` (13.1). Writes go to a temporary file that is forced to disk and then moved over the
  * old one; the old one stays as `name.bak` (18.5). Errors leave as `MailError`, never as an `IOException` (13.4).
  */
class FileAppFiles(locations: DesktopLocations) extends AppFiles:
  import FileAppFiles.*

  def read(directory: AppDirectory, name: String): Option[Array[Byte]] =
    val file = at(directory, name)
    io(s"read $name") {
      if Files.isRegularFile(file) then Some(Files.readAllBytes(file)) else None
    }

  def writeAtomically(directory: AppDirectory, name: String, bytes: Array[Byte]): Unit =
    val dir  = folder(directory)
    val file = at(directory, name)
    val temp = dir.resolve(s"$name.tmp")
    try
      val channel = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
      try
        val buffer = ByteBuffer.wrap(bytes)
        while buffer.hasRemaining do channel.write(buffer)
        channel.force(true)
      finally channel.close()
      if Files.isRegularFile(file) then Files.copy(file, dir.resolve(s"$name.bak"), StandardCopyOption.REPLACE_EXISTING)
      try Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
      catch case _: AtomicMoveNotSupportedException => Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
    catch
      case e: IOException =>
        try Files.deleteIfExists(temp)
        catch case _: IOException => ()
        val full = try Files.getFileStore(dir).getUsableSpace < bytes.length.toLong + 65536 catch case _: IOException => false
        MailException.raise(if full then MailError.StorageFull else MailError.Io(s"write $name: ${e.getClass.getSimpleName}"))

  def quarantine(directory: AppDirectory, name: String): Option[String] =
    val file = at(directory, name)
    io(s"quarantine $name") {
      if !Files.exists(file) then None
      else
        val aside = Iterator.from(0).map(i => if i == 0 then s"$name.corrupt" else s"$name.corrupt.$i")
          .find(n => !Files.exists(folder(directory).resolve(n))).get
        Files.move(file, folder(directory).resolve(aside))
        Some(aside)
    }

  def delete(directory: AppDirectory, name: String): Unit =
    val file = at(directory, name)
    io(s"delete $name") { val _ = Files.deleteIfExists(file) }

  def lock(directory: AppDirectory, name: String): Option[FileLock] =
    val file = at(directory, name)
    io(s"lock $name") {
      val channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
      val held =
        try Option(channel.tryLock())
        catch case _: OverlappingFileLockException => None
      held match
        case None =>
          channel.close()
          None
        case Some(lock) =>
          Some(new FileLock:
            def release(): Unit =
              try
                lock.release()
                channel.close()
              catch case _: IOException => ())
    }

  def path(directory: AppDirectory, name: String): String = at(directory, name).toString

  def freeSpace(directory: AppDirectory): Long =
    io("free space")(Files.getFileStore(folder(directory)).getUsableSpace)

  /** The directory, created on first use. */
  private def folder(directory: AppDirectory): Path =
    val dir = locations.of(directory)
    io(s"create $directory")(Files.createDirectories(dir))
    dir

  private def at(directory: AppDirectory, name: String): Path =
    if !plain(name) then MailException.raise(MailError.Io(s"not a plain file name: $name"))
    folder(directory).resolve(name)

object FileAppFiles:
  /** A name without separators, drive letters or `..`: the port takes names, not paths (13.1). */
  def plain(name: String): Boolean =
    name.nonEmpty && name != "." && name != ".." && !name.exists(c => c == '/' || c == '\\' || c == ':' || c < ' ')

  private def io[T](what: String)(body: => T): T =
    try body
    catch case e: IOException => MailException.raise(MailError.Io(s"$what: ${e.getClass.getSimpleName}"))

/** The bean: the locations of this start. */
@ApplicationScoped
class DesktopAppFiles extends FileAppFiles(DesktopLocations.current())
