package com.anjunar.jmail.app

import com.anjunar.jmail.platform.desktop.DesktopLocations
import com.anjunar.scalaee.cdi.se.SeContainerInitializer

/** The start of the desktop application (14.7, step 1 and 2): the arguments, `config.json` as text, the container;
  * then JavaFX. Handing the arguments to a running instance, `--smoke-test`, `mailto:` and `.eml` come later in
  * phase 1 and with phase 3; a second instance today opens read-only (the lock of the state store).
  */
object Main:
  def main(args: Array[String]): Unit =
    Arguments.parse(args.toSeq) match
      case Left(problem) =>
        System.err.println(problem)
        System.err.println("Aufruf: jmail [--profile <Ordner>]")
        System.exit(2)
      case Right(arguments) =>
        arguments.profile.foreach(p => System.setProperty(DesktopLocations.ProfileProperty, p))
        JMailApp.launch(() =>
          val container = SeContainerInitializer().initialize()
          Beans.from(container, () => container.close()))

final case class Arguments(profile: Option[String])

object Arguments:
  def parse(args: Seq[String]): Either[String, Arguments] =
    def loop(rest: List[String], found: Arguments): Either[String, Arguments] = rest match
      case Nil                                    => Right(found)
      case "--profile" :: folder :: more if folder.nonEmpty && !folder.startsWith("--") =>
        loop(more, found.copy(profile = Some(folder)))
      case "--profile" :: _                       => Left("--profile braucht einen Ordner")
      case other :: _                             => Left(s"Unbekanntes Argument: $other")
    loop(args.toList, Arguments(None))
