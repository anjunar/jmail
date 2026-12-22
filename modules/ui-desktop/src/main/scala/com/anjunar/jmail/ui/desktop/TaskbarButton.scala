package com.anjunar.jmail.ui.desktop

import java.lang.foreign.{Arena, MemorySegment, SymbolLookup}
import java.lang.foreign.ValueLayout.{ADDRESS, JAVA_BYTE, JAVA_INT, JAVA_SHORT}
import java.nio.charset.StandardCharsets.UTF_16LE

/** The small picture on a window's button in the taskbar of Windows (`ITaskbarList3::SetOverlayIcon`), over FFM until
  * jmail_native does it (14.2). On the FX thread, which JavaFX has made a COM apartment. The methods answer the HRESULT,
  * 0 when it worked.
  */
private[desktop] object TaskbarButton:
  import TaskbarDowncalls as D

  private val windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")
  private final val Failed = 0x80004005 // E_FAIL

  // CLSID_TaskbarList and IID_ITaskbarList3, as they lie in memory.
  private val ClassId     = Array(0x44, 0xf3, 0xfd, 0x56, 0x6d, 0xfd, 0xd0, 0x11, 0x95, 0x8a, 0x00, 0x60, 0x97, 0xc9, 0xa0, 0x90).map(_.toByte)
  private val InterfaceId = Array(0x91, 0xfb, 0x1a, 0xea, 0x28, 0x9e, 0x86, 0x4b, 0x90, 0xe9, 0x9e, 0x9f, 0x8a, 0x5e, 0xef, 0xaf).map(_.toByte)

  // Places in the table of ITaskbarList3.
  private final val Release        = 2
  private final val HrInit         = 3
  private final val SetOverlayIcon = 18

  /** Shows `picture`, or nothing; `description` is what a screen reader says for it. */
  def overlay(window: Long, picture: Option[BadgePicture], description: String): Int =
    if !windows || window == 0 then Failed
    else
      val arena = Arena.ofConfined()
      try
        val ole32  = SymbolLookup.libraryLookup("ole32", arena)
        val user32 = SymbolLookup.libraryLookup("user32", arena)
        val slot   = arena.allocate(ADDRESS)
        val made = (D.I_PPIPP.invokeExact(ole32.find("CoCreateInstance").get, arena.allocateFrom(JAVA_BYTE, ClassId*),
          MemorySegment.NULL, 1, arena.allocateFrom(JAVA_BYTE, InterfaceId*), slot): Int)
        if made != 0 then made
        else
          val list  = slot.get(ADDRESS, 0).reinterpret(8)
          val table = list.get(ADDRESS, 0).reinterpret(8L * (SetOverlayIcon + 1))
          def method(at: Int): MemorySegment = table.get(ADDRESS, 8L * at)
          try
            val ready = (D.I_P.invokeExact(method(HrInit), list): Int)
            if ready != 0 then ready
            else
              val icon = picture.fold(MemorySegment.NULL)(p => iconOf(p, user32, arena))
              if picture.isDefined && icon == MemorySegment.NULL then Failed
              else
                // The taskbar keeps a copy of the icon.
                try (D.I_PPPP.invokeExact(method(SetOverlayIcon), list, MemorySegment.ofAddress(window), icon,
                  arena.allocateFrom(description, UTF_16LE)): Int)
                finally
                  if icon != MemorySegment.NULL then
                    val _ = (D.I_P.invokeExact(user32.find("DestroyIcon").get, icon): Int)
          finally
            val _ = (D.I_P.invokeExact(method(Release), list): Int)
      finally arena.close()

  /** The picture as an icon of Windows: a DIB of 32 bits, its rows from the bottom, with an empty mask behind it. */
  private def iconOf(p: BadgePicture, user32: SymbolLookup, arena: Arena): MemorySegment =
    val row    = 4 * p.size
    val mask   = (p.size + 31) / 32 * 4 * p.size
    val length = 40 + row * p.size + mask
    val data   = arena.allocate(length, 4)
    data.set(JAVA_INT, 0, 40)
    data.set(JAVA_INT, 4, p.size)
    data.set(JAVA_INT, 8, 2 * p.size)
    data.set(JAVA_SHORT, 12, 1.toShort)
    data.set(JAVA_SHORT, 14, 32.toShort)
    for y <- 0 until p.size do
      MemorySegment.copy(p.bgra, (p.size - 1 - y) * row, data, JAVA_BYTE, 40L + y * row, row)
    (D.P_PIIIIII.invokeExact(user32.find("CreateIconFromResourceEx").get, data, length, 1, 0x00030000, p.size, p.size, 0): MemorySegment)
