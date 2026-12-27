package android.util;

/** Host stub: the real class calls native code. */
public final class Log {
    public static boolean isLoggable(String tag, int level) {
        return false;
    }

    public static int v(String tag, String message) {
        return 0;
    }

    public static int d(String tag, String message) {
        return 0;
    }

    public static int i(String tag, String message) {
        return 0;
    }

    public static int w(String tag, String message) {
        return 0;
    }

    public static int w(String tag, String message, Throwable cause) {
        return 0;
    }

    public static int e(String tag, String message) {
        return print(message, null);
    }

    public static int e(String tag, String message, Throwable cause) {
        return print(message, cause);
    }

    public static int wtf(String tag, String message) {
        return print(message, null);
    }

    public static int wtf(String tag, String message, Throwable cause) {
        return print(message, cause);
    }

    private static int print(String message, Throwable cause) {
        System.out.println(message + (cause == null ? "" : " " + cause));
        return 0;
    }
}
