package com.anjunar.jmail.ui.desktop;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * ole32, user32 and the COM object of the taskbar for the number on its button (ARCHITECTURE.md 14.2): static final
 * handles without a target, initialized at build time in the Native Image, as in {@link WindowDowncalls}. Interim until
 * jmail_native carries the counter.
 */
final class TaskbarDowncalls {
    private TaskbarDowncalls() {}

    private static final Linker LINKER = Linker.nativeLinker();

    /** HRESULT f(REFCLSID, IUnknown*, DWORD, REFIID, void**): CoCreateInstance */
    static final MethodHandle I_PPIPP = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    /** f(void*): ITaskbarList::HrInit, IUnknown::Release, DestroyIcon */
    static final MethodHandle I_P = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_INT, ADDRESS));
    /** HRESULT f(this, HWND, HICON, LPCWSTR): ITaskbarList3::SetOverlayIcon */
    static final MethodHandle I_PPPP = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    /** HICON f(BYTE*, DWORD, BOOL, DWORD, int, int, UINT): CreateIconFromResourceEx */
    static final MethodHandle P_PIIIIII = LINKER.downcallHandle(FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT,
        JAVA_INT, JAVA_INT, JAVA_INT));
}
