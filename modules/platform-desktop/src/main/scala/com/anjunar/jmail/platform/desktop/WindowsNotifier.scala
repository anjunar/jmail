package com.anjunar.jmail.platform.desktop

import java.lang.foreign.{Arena, Linker, MemorySegment, SymbolLookup}
import java.lang.foreign.ValueLayout.{ADDRESS, JAVA_CHAR, JAVA_INT}
import java.nio.charset.StandardCharsets.UTF_16LE
import java.util.concurrent.ConcurrentLinkedQueue
import scala.util.control.NonFatal

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.{Log, LogLevel, Notification, Notifier, Tasks}
import com.anjunar.scalaee.cdi.context.ApplicationScoped

/** Notifications of Windows (13.1, 14.2) over the notification area: JMail's icon appears there with the first one,
  * Windows shows the text as its own notification, and the icon goes when it is withdrawn. A click on either activates
  * it. Interim on shell32 directly; with jmail_native the same moves there, with actions.
  *
  * A hidden window receives the clicks. It, the icon and every call of the shell belong to one platform thread, which
  * starts with the first notification; the others post to it. Elsewhere than on Windows nothing shows.
  */
@ApplicationScoped
class WindowsNotifier(tasks: Tasks, log: Log) extends Notifier:
  import WindowsNotifier.*

  private val work    = ConcurrentLinkedQueue[ShellIcon => Unit]()
  // Guarded by `work`.
  private var started = false
  private var icon    = Option.empty[ShellIcon]

  def show(notification: Notification, activated: () => Unit): Unit =
    if windows then submit(start = true)(_.show(notification, activated))

  def withdraw(): Unit = if windows then submit(start = false)(_.remove())

  /** For the smoke test: the window, its thread and the way of a click, without showing anything. */
  def probe(clicked: () => Unit): Unit = submit(start = true)(_.probe(clicked))

  private def submit(start: Boolean)(job: ShellIcon => Unit): Unit = work.synchronized {
    if started || start then
      val _ = work.add(job)
      icon.foreach(_.wake())
      if !started then
        started = true
        tasks.platform("notifications", () => run())
  }

  private def run(): Unit =
    try
      val own = ShellIcon(() => drain())
      work.synchronized {
        icon = Some(own)
        own.wake()
      }
      own.loop()
    catch
      // `started` stays: what does not work once is not tried with every message.
      case NonFatal(e) => log.log(LogLevel.Warn, "notifier", "no notifications", Some(e))
    finally work.synchronized { icon = None }

  private def drain(): Unit =
    var job = work.poll()
    while job != null do
      try icon.foreach(job)
      catch case NonFatal(e) => log.log(LogLevel.Warn, "notifier", "notification failed", Some(e))
      job = work.poll()

object WindowsNotifier:
  private val windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")

  /** A text as a field of `NOTIFYICONDATAW` takes it: without control characters, cut to `size` characters with the
    * closing zero, never within a surrogate pair.
    */
  private[desktop] def field(text: String, size: Int): String =
    val clean = text.map(c => if Character.isISOControl(c) then ' ' else c).trim
    if clean.length < size then clean
    else
      val cut = clean.take(size - 2)
      (if cut.nonEmpty && Character.isHighSurrogate(cut.last) then cut.dropRight(1) else cut) + "…"

/** The icon with its hidden window. Every method but `wake` runs on the thread that made it. */
private final class ShellIcon(drain: () => Unit):
  import ShellIcon.*
  import NotifierDowncalls as D

  private val arena   = Arena.global()
  private val user32  = SymbolLookup.libraryLookup("user32", arena)
  private val shell32 = SymbolLookup.libraryLookup("shell32", arena)
  private val kernel  = SymbolLookup.libraryLookup("kernel32", arena)
  private def f(library: SymbolLookup, name: String): MemorySegment =
    library.find(name).orElseThrow(() => MailException(MailError.Unsupported(name)))
  private val defaultF  = f(user32, "DefWindowProcW")
  private val postF     = f(user32, "PostMessageW")
  private val getF      = f(user32, "GetMessageW")
  private val dispatchF = f(user32, "DispatchMessageW")
  private val notifyF   = f(shell32, "Shell_NotifyIconW")
  private val frontF    = f(user32, "SetForegroundWindow")

  private var present   = false
  private var activated = () => ()

  private val window: MemorySegment =
    D.procedure = (w, message, wParam, lParam) => received(w, message, wParam, lParam)
    val module = (D.P_P.invokeExact(f(kernel, "GetModuleHandleW"), MemorySegment.NULL): MemorySegment)
    val name   = arena.allocateFrom("JMailNotifications", UTF_16LE)
    val kind   = arena.allocate(80, 8) // WNDCLASSEXW
    kind.set(JAVA_INT, 0, 80)
    kind.set(ADDRESS, 8, Linker.nativeLinker().upcallStub(D.CALLED, D.WINDOW_PROCEDURE, arena))
    kind.set(ADDRESS, 24, module)
    kind.set(ADDRESS, 64, name)
    val _ = (D.I_P.invokeExact(f(user32, "RegisterClassExW"), kind): Int)
    val made = (D.P_IPPIIIIIPPPP.invokeExact(f(user32, "CreateWindowExW"), 0, name, name, 0, 0, 0, 0, 0, MemorySegment.NULL,
      MemorySegment.NULL, module, MemorySegment.NULL): MemorySegment)
    if made == MemorySegment.NULL then MailException.raise(MailError.Unsupported("notification window"))
    made

  /** The icons of the program, small and large: JMail.exe carries them; another program's, such as Java's, stand in. */
  private val (small, large) =
    val slots   = arena.allocate(16, 8)
    val program = ProcessHandle.current().info().command().orElse("")
    val _ = (D.I_PIPPI.invokeExact(f(shell32, "ExtractIconExW"), arena.allocateFrom(program, UTF_16LE), 0, slots.asSlice(0, 8),
      slots.asSlice(8, 8), 1): Int)
    def or(icon: MemorySegment): MemorySegment =
      if icon != MemorySegment.NULL then icon
      else (D.P_PP.invokeExact(f(user32, "LoadIconW"), MemorySegment.NULL, MemorySegment.ofAddress(IdiApplication)): MemorySegment)
    (or(slots.get(ADDRESS, 8)), or(slots.get(ADDRESS, 0)))

  /** From any thread: the work waiting runs on the icon's thread. */
  def wake(): Unit =
    val _ = (D.I_PILL.invokeExact(postF, window, WmWork, 0L, 0L): Int)

  /** Handles the messages of the window, as long as the process lives. */
  def loop(): Unit =
    val message = arena.allocate(48, 8) // MSG
    while (D.I_PPII.invokeExact(getF, message, MemorySegment.NULL, 0, 0): Int) > 0 do
      val _ = (D.L_P.invokeExact(dispatchF, message): Long)

  def show(notification: Notification, onClick: () => Unit): Unit =
    activated = onClick
    // The shell forgets the icon when it starts anew: then it is added again.
    if !(present && tell(notification)) then
      add()
      if !tell(notification) then MailException.raise(MailError.Unsupported("notification refused"))

  def remove(): Unit =
    if present then
      present = false
      val _ = shell(NimDelete)(_ => ())

  def probe(onClick: () => Unit): Unit =
    activated = onClick
    val _ = shell(NimDelete)(_ => ())
    val _ = (D.I_PILL.invokeExact(postF, window, WmIcon, 0L, NinBalloonUserClick.toLong): Int)

  private def add(): Unit =
    present = shell(NimAdd) { data =>
      data.set(JAVA_INT, FlagsAt, NifMessage | NifIcon | NifTip | NifShowTip)
      data.set(JAVA_INT, CallbackAt, WmIcon)
      data.set(ADDRESS, IconAt, small)
      put(data, TipAt, "JMail", TipSize)
    }
    if present then
      val _ = shell(NimSetVersion)(_.set(JAVA_INT, VersionAt, Version4))

  private def tell(notification: Notification): Boolean =
    shell(NimModify) { data =>
      data.set(JAVA_INT, FlagsAt, NifInfo)
      put(data, InfoAt, notification.text, InfoSize)
      put(data, TitleAt, notification.title, TitleSize)
      data.set(JAVA_INT, InfoFlagsAt, NiifUser | NiifLargeIcon)
      data.set(ADDRESS, BalloonIconAt, large)
    }

  private def put(data: MemorySegment, at: Long, text: String, size: Int): Unit =
    WindowsNotifier.field(text, size).iterator.zipWithIndex.foreach((c, i) => data.set(JAVA_CHAR, at + 2L * i, c))

  private def shell(command: Int)(fill: MemorySegment => Unit): Boolean =
    val own = Arena.ofConfined()
    try
      val data = own.allocate(DataSize, 8)
      data.set(JAVA_INT, 0, DataSize.toInt)
      data.set(ADDRESS, WindowAt, window)
      data.set(JAVA_INT, IdAt, 1)
      fill(data)
      (D.I_IP.invokeExact(notifyF, command, data): Int) != 0
    finally own.close()

  private def received(w: MemorySegment, message: Int, wParam: Long, lParam: Long): Long =
    message match
      case WmWork =>
        drain()
        0L
      case WmIcon =>
        (lParam & 0xffff).toInt match
          case NinBalloonUserClick | NinSelect | NinKeySelect =>
            // The click lets this process come to the front, as long as it does so now; its own window can follow then.
            val _ = (D.I_P.invokeExact(frontF, window): Int)
            remove()
            activated()
          case _ => ()
        0L
      case _ => (D.L_PILL.invokeExact(defaultF, w, message, wParam, lParam): Long)

private object ShellIcon:
  final val WmWork = 0x8001 // WM_APP + 1
  final val WmIcon = 0x8002

  final val NinSelect           = 0x400
  final val NinKeySelect        = 0x401
  final val NinBalloonUserClick = 0x405

  final val NimAdd        = 0
  final val NimModify     = 1
  final val NimDelete     = 2
  final val NimSetVersion = 4
  final val Version4      = 4

  final val NifMessage = 0x01
  final val NifIcon    = 0x02
  final val NifTip     = 0x04
  final val NifInfo    = 0x10
  final val NifShowTip = 0x80

  final val NiifUser      = 0x04
  final val NiifLargeIcon = 0x20

  final val IdiApplication = 32512L

  // NOTIFYICONDATAW on x64; sizes in characters.
  final val DataSize      = 976L
  final val WindowAt      = 8L
  final val IdAt          = 16L
  final val FlagsAt       = 20L
  final val CallbackAt    = 24L
  final val IconAt        = 32L
  final val TipAt         = 40L
  final val TipSize       = 128
  final val InfoAt        = 304L
  final val InfoSize      = 256
  final val VersionAt     = 816L
  final val TitleAt       = 820L
  final val TitleSize     = 64
  final val InfoFlagsAt   = 948L
  final val BalloonIconAt = 968L
