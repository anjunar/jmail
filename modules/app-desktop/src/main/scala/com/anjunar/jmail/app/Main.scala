package com.anjunar.jmail.app

import java.util.Locale
import java.util.concurrent.{CountDownLatch, TimeUnit}

import javafx.application.Platform

import com.anjunar.jmail.browser.{BrowserHost, BrowserHostProcess, HostState}
import com.anjunar.jmail.platform.desktop.DesktopLocations
import com.anjunar.jmail.state.StateStore
import com.anjunar.jmail.ui.desktop.Theme
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import com.anjunar.scalaee.orm.sql

/** The start of the desktop application (14.7, step 1 and 2): the arguments, `config.json` as text, the container;
  * then JavaFX. Handing the arguments to a running instance, `mailto:` and `.eml` come with phase 3; a second instance
  * today opens read-only (the lock of the state store). `--smoke-test <folder>` checks the delivered program without a
  * window (14.5): container, state, the local store with its schema, the theme's resources and the browser host.
  */
object Main:
  def main(args: Array[String]): Unit =
    Arguments.parse(args.toSeq) match
      case Left(problem) =>
        System.err.println(problem)
        System.err.println("Aufruf: jmail [--profile <Ordner>] | jmail --smoke-test <Ordner>")
        System.exit(2)
      case Right(arguments) =>
        arguments.profile.orElse(arguments.smokeTest).foreach(p => System.setProperty(DesktopLocations.ProfileProperty, p))
        if arguments.smokeTest.isDefined then System.exit(SmokeTest.run())
        else
          JMailApp.launch(() =>
            val container = SeContainerInitializer().initialize()
            Beans.from(container, () => container.close()))

final case class Arguments(profile: Option[String], smokeTest: Option[String] = None)

object Arguments:
  def parse(args: Seq[String]): Either[String, Arguments] =
    def loop(rest: List[String], found: Arguments): Either[String, Arguments] = rest match
      case Nil                                    => Right(found)
      case "--profile" :: folder :: more if folder.nonEmpty && !folder.startsWith("--") =>
        loop(more, found.copy(profile = Some(folder)))
      case "--profile" :: _                       => Left("--profile braucht einen Ordner")
      case "--smoke-test" :: folder :: more if folder.nonEmpty && !folder.startsWith("--") =>
        loop(more, found.copy(smokeTest = Some(folder)))
      case "--smoke-test" :: _                    => Left("--smoke-test braucht einen Ordner")
      case other :: _                             => Left(s"Unbekanntes Argument: $other")
    loop(args.toList, Arguments(None))

/** The smoke test of 14.5, run by `sbt nativeImageSmoke` before the installer is built. Exit code 0 when it passed. */
object SmokeTest:
  def run(): Int =
    def step(name: String)(body: => Unit): Unit =
      body
      System.out.println(s"smoke: $name ok")
    try
      val container = SeContainerInitializer().initialize()
      val beans     = Beans.from(container, () => container.close())
      try
        step("state")(StateStore.read(beans.files).left.foreach(e => throw IllegalStateException(e.toString)))
        step("store") {
          val folders = beans.mail.read(summon[com.anjunar.scalaee.orm.Session].rows(sql"select count(*) as n from folder").size)
          require(folders == 1, s"store answered $folders rows")
        }
        val started = CountDownLatch(1)
        Platform.startup(() => started.countDown())
        require(started.await(20, TimeUnit.SECONDS), "JavaFX did not start")
        step("theme") {
          for name <- Seq("jmail.css", "jmail-tokens-light.css", "jmail-tokens-dark.css", "icons.json") do
            require(classOf[Theme].getResource(name) != null, s"missing resource $name")
          val _ = Theme.rules
        }
        step("browser host") {
          val host = BrowserHost(BrowserHostProcess.launcher(JMailApp.hostExecutable()), beans.tasks, beans.appThread,
            beans.log, Locale.getDefault.toLanguageTag)
          val running = CountDownLatch(1)
          host.watch {
            case HostState.Running(_, _) => running.countDown()
            case _                       => ()
          }
          host.start()
          try require(running.await(30, TimeUnit.SECONDS), s"browser host not running: ${host.state}")
          finally host.shutdown()
        }
        System.out.println("smoke: passed")
        0
      finally
        beans.mail.close()
        beans.store.close()
        beans.close()
        Platform.exit()
    catch
      case e: Throwable =>
        System.err.println(s"smoke: failed: $e")
        e.printStackTrace()
        1

