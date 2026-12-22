package com.anjunar.jmail.app

import java.io.File
import java.util.Locale

import javafx.application.{Application, Platform}
import javafx.stage.Stage

import com.anjunar.jmail.browser.{BrowserHost, BrowserHostProcess}
import com.anjunar.jmail.core.Accounts
import com.anjunar.jmail.domain.MailError
import com.anjunar.jmail.platform.desktop.Desktop
import com.anjunar.jmail.presentation.{ViewModels, WorkspaceModel}
import com.anjunar.jmail.spi.{AppFiles, AppThread, Log, LogLevel, Tasks}
import com.anjunar.jmail.state.StateStore
import com.anjunar.jmail.store.MailStore
import com.anjunar.jmail.ui.desktop.{MailWindow, NativeWindow}
import com.anjunar.jmail.ui.desktop.i18n.Languages
import com.anjunar.scalaee.cdi.inject.Instance

/** What the application takes from its container (14.7); `close` ends the container. */
final class Beans(
    val store: StateStore,
    val accounts: Accounts,
    val mail: MailStore,
    val viewModels: ViewModels,
    val files: AppFiles,
    val tasks: Tasks,
    val appThread: AppThread,
    val log: Log,
    val close: () => Unit)

object Beans:
  def from(container: Instance[Any], close: () => Unit): Beans =
    Beans(
      container.select[StateStore].get,
      container.select[Accounts].get,
      container.select[MailStore].get,
      container.select[ViewModels].get,
      container.select[AppFiles].get,
      container.select[Tasks].get,
      container.select[AppThread].get,
      container.select[Log].get,
      close)

/** The JavaFX application (14.7, steps 3 to 7). The beans and `config.json` come from before the toolkit starts. */
final class JMailApp extends Application:
  private var beans: Beans               = null
  private var host: BrowserHost          = null
  private var workspace: WorkspaceModel  = null
  private var window: MailWindow         = null

  override def start(stage: Stage): Unit =
    val (prepared, read) = JMailApp.prepared.getOrElse(throw IllegalStateException("JMailApp.launch"))
    beans = prepared
    // 3. On the app thread the state tree, the file merged into it.
    beans.store.initializeFrom(read)
    // 4. The window with the place of the last session; the list reads the local store.
    val language = Languages.javaLocale(Languages.localeFor(beans.store.state.settings.get.general.get.locale.get))
    host = BrowserHost(BrowserHostProcess.launcher(JMailApp.hostExecutable()), beans.tasks, beans.appThread, beans.log,
      language.toLanguageTag)
    workspace = beans.viewModels.workspace()
    window = MailWindow(stage, workspace, host, beans.appThread, openExternal)
    window.show()
    // 5. The browser host in the background; none where its window cannot go into JMail's (macOS).
    if NativeWindow.embeds then host.start()
    // 6. The account sessions connect.
    workspace.start()
    JMailApp.afterStart.foreach(_(Started(stage, workspace, host)))

  /** 7. Quit: save the state, close the sessions, end the host, close the container. */
  override def stop(): Unit =
    def step(name: String)(work: => Unit): Unit =
      try work
      catch case e: Exception => System.err.println(s"stop $name: $e")
    if window != null then step("window")(window.close())
    if workspace != null then step("workspace")(workspace.close())
    if beans != null then
      step("save")(beans.store.queueFinalSave())
      step("accounts")(beans.accounts.close())
    if host != null then step("host")(whilePumping(host.shutdown()))
    if beans != null then
      step("mail")(beans.mail.close())
      step("store")(beans.store.close())
      step("container")(beans.close())

  /** Waits for `work` on another thread while this thread keeps handling window messages. The browsers are child
    * windows of this window, and Windows ties their threads together: a browser closing waits for this thread, so
    * blocking it while the host ends would hold both until the host is killed.
    */
  private def whilePumping(work: => Unit): Unit =
    val key     = new AnyRef
    val failure = java.util.concurrent.atomic.AtomicReference[Throwable]()
    val _ = Thread.ofPlatform().name("jmail-quit").start { () =>
      try work
      catch case e: Throwable => failure.set(e)
      finally Platform.runLater(() => Platform.exitNestedEventLoop(key, null))
    }
    val _ = Platform.enterNestedEventLoop(key)
    Option(failure.get).foreach(e => throw e)

  /** Only after the question of the window (11.8); only `http` and `https`. */
  private def openExternal(url: String): Unit =
    val lower = url.toLowerCase(Locale.ROOT)
    if lower.startsWith("https://") || lower.startsWith("http://") then getHostServices.showDocument(url)

/** The running window, for the smoke test and the trial run. */
final case class Started(stage: Stage, workspace: WorkspaceModel, host: BrowserHost)

object JMailApp:
  @volatile private var prepared = Option.empty[(Beans, Either[MailError, Option[String]])]

  /** Called on the app thread once the window shows and the sessions connect. */
  @volatile var afterStart: Option[Started => Unit] = None

  /** Starts the container, reads `config.json` (14.7, step 2) and hands over to JavaFX; returns when JMail ends. */
  def launch(boot: () => Beans): Unit =
    val beans = boot()
    prepared = Some(beans -> StateStore.read(beans.files))
    Platform.setImplicitExit(true)
    Application.launch(classOf[JMailApp])

  /** `jmail-browser` beside the application, or where `-Djmail.browser.host` points (development). */
  def hostExecutable(): File =
    Option(System.getProperty("jmail.browser.host")).filter(_.nonEmpty).map(File(_)).getOrElse {
      val command = ProcessHandle.current().info().command().map(File(_)).orElse(null)
      val folder  = if command == null then File(".") else command.getAbsoluteFile.getParentFile
      File(folder, if Desktop.current == Desktop.Windows then "jmail-browser.exe" else "jmail-browser")
    }
