package com.anjunar.jmail.ui.desktop

import java.lang.foreign.{Arena, MemorySegment, SymbolLookup}
import java.lang.foreign.ValueLayout.JAVA_INT
import java.nio.charset.StandardCharsets.UTF_16LE

import javafx.stage.Stage

/** The window a browser goes into (11.5). On Windows the Win32 handle of a shown JavaFX stage: its title is made unique
  * for a moment and looked up, and the window must belong to this process. On Linux the X11 id, which JavaFX knows itself;
  * it draws through X11 there, under Wayland too (XWayland). 0 when there is none, and on macOS, where no window of
  * another process can go into this one.
  */
object NativeWindow:
  private val system  = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT)
  private val windows = system.startsWith("windows")
  private val linux   = system.startsWith("linux")

  /** Whether this system can show the browser inside JMail's window. */
  val embeds: Boolean = windows || linux

  def handle(stage: Stage): Long =
    if !stage.isShowing then 0L
    else if linux then Option(com.sun.javafx.stage.WindowHelper.getPeer(stage)).fold(0L)(_.getRawHandle)
    else if !windows then 0L
    else
      val title  = stage.getTitle
      val unique = s"jmail-${ProcessHandle.current().pid()}-${System.nanoTime()}"
      stage.setTitle(unique)
      try find(unique) finally stage.setTitle(title)

  private def find(title: String): Long =
    val user32 = SymbolLookup.libraryLookup("user32", Arena.global())
    val arena  = Arena.ofConfined()
    try
      val found = (WindowDowncalls.P_PP.invokeExact(user32.find("FindWindowW").get, MemorySegment.NULL,
        arena.allocateFrom(title, UTF_16LE)): MemorySegment)
      if found == MemorySegment.NULL then 0L
      else
        val pid = arena.allocate(JAVA_INT)
        val _   = (WindowDowncalls.I_PP.invokeExact(user32.find("GetWindowThreadProcessId").get, found, pid): Int)
        if pid.get(JAVA_INT, 0) == ProcessHandle.current().pid().toInt then found.address() else 0L
    finally arena.close()
