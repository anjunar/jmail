package com.anjunar.jmail.platform.desktop;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * The downcall handles of SQLite's C API, one per signature and without a target address: the function's address is
 * the first argument of every call. Static final and free of native state, so the Native Image initializes this class
 * at build time and folds every handle into a constant (META-INF/native-image/.../native-image.properties). A handle
 * that is not a constant goes through the generic method-handle path there, which measured about 2 µs per call
 * (D0.3); HotSpot folds either.
 *
 * Java, because a Scala object's vals are instance fields of the module, not static final fields.
 */
final class SqliteDowncalls {
    private SqliteDowncalls() {}

    private static final Linker LINKER = Linker.nativeLinker();

    private static MethodHandle of(FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(descriptor);
    }

    /** int f(void*): close, step, reset, finalize, compileoption_used */
    static final MethodHandle I_P = of(FunctionDescriptor.of(JAVA_INT, ADDRESS));
    /** void* f(void*): errmsg */
    static final MethodHandle P_P = of(FunctionDescriptor.of(ADDRESS, ADDRESS));
    /** void* f(void): libversion */
    static final MethodHandle P_V = of(FunctionDescriptor.of(ADDRESS));
    /** int f(void*, void*, int, void*): open_v2 */
    static final MethodHandle I_PPIP = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
    /** int f(void*, void*, void*, void*, void*): exec */
    static final MethodHandle I_PPPPP = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    /** int f(void*, void*, int, void*, void*): prepare_v2 */
    static final MethodHandle I_PPIPP = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    /** int f(void*, int, long): bind_int64 */
    static final MethodHandle I_PIJ = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG));
    /** int f(void*, int, void*, int, void*): bind_text, bind_blob */
    static final MethodHandle I_PIPIP = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    /** int f(void*, int): bind_null, column_bytes, column_type */
    static final MethodHandle I_PI = of(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    /** long f(void*, int): column_int64 */
    static final MethodHandle J_PI = of(FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT));
    /** void* f(void*, int): column_text, column_blob */
    static final MethodHandle P_PI = of(FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT));
}
