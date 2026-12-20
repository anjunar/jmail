package com.anjunar.jmail.platform.desktop;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * user32 and shell32 for the notifications (ARCHITECTURE.md 14.2): the downcall handles as in {@link WindowsDowncalls},
 * and the window procedure, the one place where Windows calls JMail. Initialized at build time in the Native Image;
 * {@code procedure} is set at run time, before the window exists. Interim until jmail_native carries the notifications.
 */
final class NotifierDowncalls {
    private NotifierDowncalls() {}

    /** What a window does with a message. */
    interface Procedure {
        long handle(MemorySegment window, int message, long wParam, long lParam);
    }

    private static final Linker LINKER = Linker.nativeLinker();

    private static MethodHandle of(FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(descriptor);
    }

    /** f(void*): GetModuleHandleW */
    static final MethodHandle P_P = of(FunctionDescriptor.of(ADDRESS, ADDRESS));
    /** f(void*, void*): LoadIconW */
    static final MethodHandle P_PP = of(FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    /** f(void*): RegisterClassExW (its ATOM is not read), SetForegroundWindow */
    static final MethodHandle I_P = of(FunctionDescriptor.of(JAVA_INT, ADDRESS));
    /** CreateWindowExW */
    static final MethodHandle P_IPPIIIIIPPPP = of(FunctionDescriptor.of(ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT,
        JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    /** LRESULT f(HWND, UINT, WPARAM, LPARAM): DefWindowProcW, and the window procedure itself */
    static final FunctionDescriptor WINDOW_PROCEDURE = FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG);
    static final MethodHandle L_PILL = of(WINDOW_PROCEDURE);
    /** BOOL f(HWND, UINT, WPARAM, LPARAM): PostMessageW */
    static final MethodHandle I_PILL = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG));
    /** BOOL f(MSG*, HWND, UINT, UINT): GetMessageW */
    static final MethodHandle I_PPII = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT));
    /** LRESULT f(MSG*): DispatchMessageW */
    static final MethodHandle L_P = of(FunctionDescriptor.of(JAVA_LONG, ADDRESS));
    /** BOOL f(DWORD, void*): Shell_NotifyIconW */
    static final MethodHandle I_IP = of(FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS));
    /** UINT f(LPCWSTR, int, HICON*, HICON*, UINT): ExtractIconExW */
    static final MethodHandle I_PIPPI = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));

    static volatile Procedure procedure;

    static final MethodHandle CALLED = called();

    private static MethodHandle called() {
        try {
            return MethodHandles.lookup().findStatic(NotifierDowncalls.class, "called",
                MethodType.methodType(long.class, MemorySegment.class, int.class, long.class, long.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** The target of the upcall. Nothing may be thrown into Windows: it would end the process. */
    private static long called(MemorySegment window, int message, long wParam, long lParam) {
        try {
            return procedure.handle(window, message, wParam, lParam);
        } catch (Throwable e) {
            return 0;
        }
    }
}
