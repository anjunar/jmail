package com.anjunar.jmail.ui.desktop;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * user32 for the window handle of a JavaFX stage, which the browser host needs as parent (11.5). Static final handles
 * without a target, initialized at build time in the Native Image, as in the platform module. Interim until jmail_native
 * finds the handle (14.2).
 */
final class WindowDowncalls {
    private WindowDowncalls() {}

    private static final Linker LINKER = Linker.nativeLinker();

    /** HWND f(LPCWSTR, LPCWSTR): FindWindowW */
    static final MethodHandle P_PP = LINKER.downcallHandle(FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    /** DWORD f(HWND, LPDWORD): GetWindowThreadProcessId */
    static final MethodHandle I_PP = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
}
