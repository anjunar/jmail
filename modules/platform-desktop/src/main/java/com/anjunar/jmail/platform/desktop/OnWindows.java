package com.anjunar.jmail.platform.desktop;

/**
 * Whether this is Windows, as a constant the Native Image knows while it is built: behind it the calls into Windows'
 * libraries are left out of an image for Linux or macOS, where GraalVM cannot compile them.
 */
public final class OnWindows {
    private OnWindows() {}

    public static final boolean YES = System.getProperty("os.name", "").startsWith("Windows");
}
