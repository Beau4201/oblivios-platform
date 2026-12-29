package org.oblivios.test;

import com.android.server.DecoyLookGate;
import com.android.server.DecoyWallpaperHold;

import java.lang.reflect.Method;

/**
 * REB-87: the end of an older authorized switch leaves the hold and the look of a newer one alone, also when
 * both began in the same millisecond. The clock of the stub stands still. Reflection, because the classes had
 * other signatures before the fix (a hold was named by its time, the look by nothing) and the test has to run
 * on both; tools/review/fails-before.py shows that it fails there.
 */
public final class HoldNames {
    private static final int USER = 10;
    private static final int OLDER = 1;
    private static final int NEWER = 2;

    private static int sFailures;

    public static void main(String[] args) throws Exception {
        final long older = begin(DecoyWallpaperHold.class, OLDER);
        final long newer = begin(DecoyWallpaperHold.class, NEWER);
        release(older);
        check(DecoyWallpaperHold.isActive(), "a home of an older switch ends a newer hold");
        end(DecoyWallpaperHold.class, OLDER);
        check(DecoyWallpaperHold.isActive(), "an older switch ends a newer hold");
        begin(DecoyWallpaperHold.class, NEWER);
        release(newer);
        check(!DecoyWallpaperHold.isActive(), "a hold does not end by its own name");

        begin(DecoyLookGate.class, OLDER);
        begin(DecoyLookGate.class, NEWER);
        end(DecoyLookGate.class, OLDER);
        check(DecoyLookGate.isPending(USER), "an older switch ends the look of a newer one");
        end(DecoyLookGate.class, NEWER);
        check(!DecoyLookGate.isPending(USER), "a look does not end by its own name");

        System.out.println("HoldNames: 5 checks, " + sFailures + " problems");
        System.exit(sFailures == 0 ? 0 : 1);
    }

    /** Begins for {@code switchId} and returns the name that the class gives the hold. */
    private static long begin(Class<?> c, int switchId) throws Exception {
        final Method m = method(c, "begin");
        if (m.getParameterCount() == 2) {
            m.invoke(null, switchId, USER);
            return switchId;
        }
        m.invoke(null, USER);
        return DecoyWallpaperHold.sinceMillis();
    }

    private static void end(Class<?> c, int switchId) throws Exception {
        final Method m = method(c, "end");
        if (m.getParameterCount() == 1) {
            m.invoke(null, switchId);
        } else {
            m.invoke(null);
        }
    }

    private static void release(long name) throws Exception {
        final Method m = method(DecoyWallpaperHold.class, "release");
        if (m.getParameterTypes()[1] == int.class) {
            m.invoke(null, 5 /* taskId */, (int) name);
        } else {
            m.invoke(null, 5 /* taskId */, name);
        }
    }

    private static Method method(Class<?> c, String name) {
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        throw new AssertionError(c + " has no " + name);
    }

    private static void check(boolean holds, String problem) {
        if (!holds) {
            sFailures++;
            System.out.println("PROBLEM: " + problem);
        }
    }
}
