package android.os;

/** Stub: whether the thread still runs under the identity of the calling app. */
public class Binder {
    public static boolean appIdentity;

    public static long clearCallingIdentity() {
        final long token = appIdentity ? 1 : 0;
        appIdentity = false;
        return token;
    }

    public static void restoreCallingIdentity(long token) {
        appIdentity = token == 1;
    }
}
