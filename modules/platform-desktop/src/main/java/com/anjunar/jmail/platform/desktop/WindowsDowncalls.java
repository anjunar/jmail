package com.anjunar.jmail.platform.desktop;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * The downcall handles for the Windows Credential Manager (advapi32), one per signature and without a target address,
 * as in {@link SqliteDowncalls}: static final, initialized at build time in the Native Image. Interim until
 * jmail_native carries the secrets (ARCHITECTURE.md 14.2).
 */
final class WindowsDowncalls {
    private WindowsDowncalls() {}

    private static final Linker LINKER = Linker.nativeLinker();

    private static MethodHandle of(FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(descriptor);
    }

    /** BOOL f(void*, DWORD): CredWriteW */
    static final MethodHandle I_PI = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    /** BOOL f(void*, DWORD, DWORD, void**): CredReadW */
    static final MethodHandle I_PIIP = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    /** BOOL f(void*, DWORD, DWORD): CredDeleteW */
    static final MethodHandle I_PII = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT));
    /** void f(void*): CredFree */
    static final MethodHandle V_P = of(FunctionDescriptor.ofVoid(ADDRESS));
}
