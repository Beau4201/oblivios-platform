package com.android.server.art;

/** Host stub: the real class reads system properties. */
public class Constants {
    public static String getPreferredAbi() {
        return "arm64-v8a";
    }

    public static String getNative64BitAbi() {
        return "arm64-v8a";
    }

    public static String getNative32BitAbi() {
        return null;
    }

    public static boolean isBootImageProfilingEnabled() {
        return false;
    }
}
