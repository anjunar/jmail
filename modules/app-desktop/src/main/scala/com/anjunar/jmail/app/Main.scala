package com.anjunar.jmail.app

import java.util.Locale
import java.util.concurrent.{CompletableFuture, CountDownLatch, ExecutionException, TimeUnit}

import javafx.application.{Application, Platform}
import javafx.stage.Stage

import com.anjunar.jmail.browser.{BrowserHost, BrowserHostProcess, HostState}
import com.anjunar.jmail.domain.Timestamp
import com.anjunar.jmail.mime.{MimeCharsets, MimeParser}
import com.anjunar.jmail.platform.desktop.{Desktop, DesktopLocations, SessionBus, WindowsNotifier}
import com.anjunar.jmail.presentation.ComposeKind
import com.anjunar.jmail.state.{AccountState, Identity, PasswordAuth, Security, ServerSettings, StateStore}
import com.anjunar.jmail.store.{DraftFile, LocalDraft, LocalDrafts, Outbox}
import com.anjunar.jmail.ui.desktop.{ComposerTrial, NativeWindow, Texts, Theme, UnreadBadge, WindowFrame}
import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import com.anjunar.scalaee.orm.sql
import com.anjunar.scalaee.ui.i18n.I18nRuntime

/** The start of the desktop application (14.7, step 1 and 2): the arguments, `config.json` as text, the container;
  * then JavaFX. Handing the arguments to a running instance, `mailto:` and `.eml` come with phase 3; a second instance
  * today opens read-only (the lock of the state store). `--smoke-test <folder>` checks the delivered program without a
  * main window (14.5): container, state, the local store with its schema, the theme's resources, the composer with its
  * editor up to the outbox, and what this system has of these: the way back from a notification, the number on the button
  * in the taskbar, the session bus and the browser host. `JMAIL_SMOKE_WITHOUT=browser` leaves the browser out, for a build
  * in a container, where Chromium's sandbox cannot start; the package is then tried outside of it.
  */
object Main:
  def main(args: Array[String]): Unit =
    Arguments.parse(args.toSeq) match
      case Left(problem) =>
        System.err.println(problem)
        System.err.println("Usage: jmail [--profile <folder>] | jmail --smoke-test <folder>")
        System.exit(2)
      case Right(arguments) =>
        arguments.profile.orElse(arguments.smokeTest).foreach(p => System.setProperty(DesktopLocations.ProfileProperty, p))
        WindowFrame.enable()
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
      case "--profile" :: _                       => Left("--profile needs a folder")
      case "--smoke-test" :: folder :: more if folder.nonEmpty && !folder.startsWith("--") =>
        loop(more, found.copy(smokeTest = Some(folder)))
      case "--smoke-test" :: _                    => Left("--smoke-test needs a folder")
      case other :: _                             => Left(s"Unknown argument: $other")
    loop(args.toList, Arguments(None))

/** The smoke test of 14.5, run by `sbt nativeImageSmoke` before the installer is built. Exit code 0 when it passed. */
object SmokeTest:
  private val result = CompletableFuture[Int]()

  /** JavaFX starts as for JMail itself, on the first thread of the process: macOS wants that, and a native image has no
    * other way there (Platform.startup). The steps run beside it.
    */
  def run(): Int =
    try
      Application.launch(classOf[SmokeApp])
      result.getNow(1)
    catch
      case e: Throwable =>
        System.err.println(s"smoke: failed: $e")
        e.printStackTrace()
        1

  /** JavaFX is there: the steps on a thread of their own, then its end. */
  private[app] def started(): Unit =
    // The composer's window is the only one, and JavaFX must outlive it.
    Platform.setImplicitExit(false)
    val _ = Thread.ofPlatform().daemon().name("smoke").start { () =>
      try { val _ = result.complete(steps()) }
      finally Platform.exit()
    }

  private def steps(): Int =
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
          val draft = LocalDraft("smoke", "New", "", "", None, None, "probe@example.org", "", "", "Probe", "Grüße", false, None, None,
            Seq(DraftFile("probe.txt", "text/plain", beans.mail.keep("Probe".getBytes("UTF-8")), None)))
          beans.mail.write(LocalDrafts.put(draft))
          require(beans.mail.read(LocalDrafts.all) == Vector(draft), "a draft kept on this computer does not come back")
          beans.mail.write(LocalDrafts.remove(draft.key))
        }
        step("theme") {
          for name <- Seq("jmail.css", "jmail-tokens-light.css", "jmail-tokens-dark.css", "icons.json") do
            require(classOf[Theme].getResource(name) != null, s"missing resource $name")
          val _ = Theme.rules
        }
        step("languages") {
          // The dates come from the JDK's data for each language, which the image must carry.
          val shown = Languages.all.map { language =>
            given I18nRuntime = Languages.createRuntime(Some(language.locale.code))
            Texts.longDate(Timestamp(1796720400000L)) + Texts.shortDate(Timestamp(1764500000000L)) + Texts.noSubject
          }
          require(shown.distinct.size == Languages.all.size, s"languages that look the same: $shown")
        }
        step("composer")(composer(beans))
        if Desktop.current == Desktop.Linux then
          step("session bus")(SessionBus.connect() match
            case Some(bus) => bus.close()
            case None      => System.out.println("smoke: no session bus here"))
        if Desktop.current == Desktop.Windows then step("notifications") {
          val clicked = CountDownLatch(1)
          WindowsNotifier(beans.tasks, beans.log).probe(() => clicked.countDown())
          require(clicked.await(10, TimeUnit.SECONDS), "a click on a notification does not arrive")
        }
        if Desktop.current == Desktop.Windows then step("unread number") {
          val tried = CompletableFuture[Unit]()
          Platform.runLater { () =>
            try { UnreadBadge.probe(); val _ = tried.complete(()) }
            catch case e: Throwable => { val _ = tried.completeExceptionally(e) }
          }
          try tried.get(20, TimeUnit.SECONDS)
          catch case e: ExecutionException => throw e.getCause
        }
        if !NativeWindow.embeds || Option(System.getenv("JMAIL_SMOKE_WITHOUT")).contains("browser") then
          System.out.println("smoke: browser host left out")
        else step("browser host") {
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
        beans.accounts.close()
        beans.mail.close()
        beans.store.close()
        beans.close()
    catch
      case e: Throwable =>
        System.err.println(s"smoke: failed: $e")
        e.printStackTrace()
        1

  /** The composer with the editor (11.9): it opens, is written in and sends; the message then waits in the outbox as
    * text and HTML. Its account is one of the smoke test's own folder, with a server that is not there.
    */
  private def composer(beans: Beans): Unit =
    val queued = CompletableFuture[Unit]()
    val before = Thread.getDefaultUncaughtExceptionHandler
    Platform.runLater { () =>
      // What fails while JavaFX lays out or draws reaches no caller.
      Thread.currentThread().setUncaughtExceptionHandler((_, e) => { val _ = queued.completeExceptionally(e) })
      try
        beans.store.initializeFrom(StateStore.read(beans.files))
        beans.store.state.accounts.add(AccountState.of(TrialAccount, "Probe", ServerSettings("127.0.0.1", 9, Security.Plain),
          ServerSettings("127.0.0.1", 9, Security.Plain), PasswordAuth("probe"), Seq(Identity("Probe", "probe@example.org", ""))))
        beans.accounts.refresh()
        val model = beans.viewModels.workspace().composer(ComposeKind.New, _ => 0)
        model.draft.to.set("probe@example.org")
        model.draft.subject.set("Probe")
        given I18nRuntime = Languages.createRuntime(None)
        ComposerTrial.run(model)(_ => { val _ = queued.complete(()) })
      catch case e: Throwable => { val _ = queued.completeExceptionally(e) }
    }
    try queued.get(30, TimeUnit.SECONDS)
    catch case e: ExecutionException => throw e.getCause
    finally Platform.runLater(() => Thread.currentThread().setUncaughtExceptionHandler(before))
    val waiting = beans.mail.read(Outbox.list(TrialAccount))
    require(waiting.size == 1, s"${waiting.size} messages in the outbox")
    val message = MimeParser.parse(waiting.head.message, MimeCharsets.builtin)
    require(message.root.contentType.mimeType == "multipart/alternative", s"the message is ${message.root.contentType.mimeType}")
    require(message.plainText.exists(t => t.contains(ComposerTrial.Greeting) && t.contains(ComposerTrial.Item)), "its text is not what was written")
    require(message.htmlText.exists(t => t.contains(s"<strong>${ComposerTrial.Greeting}</strong>") && t.contains("<li") && t.contains("<table")),
      "its HTML lacks what was written")

  private final val TrialAccount = "probe"

/** The JavaFX application of the smoke test: no window of its own. */
final class SmokeApp extends Application:
  override def start(stage: Stage): Unit = SmokeTest.started()
