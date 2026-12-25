package android.os;

import com.android.internal.compartments.PersonaProcess;

import java.lang.reflect.Constructor;

/**
 * The typed reads and handles of SystemProperties under a persona (CMP-AUD-09). No native library is loaded, so a read that
 * reaches the real property fails with UnsatisfiedLinkError: that is how the test tells the two apart.
 */
public final class SystemPropertiesPersonaTest {
    private static void check(boolean cond, String what) {
        if (!cond) {
            throw new AssertionError(what);
        }
    }

    private static void reachesTheRealProperty(Runnable read, String what) {
        try {
            read.run();
        } catch (UnsatisfiedLinkError expected) {
            return;
        }
        throw new AssertionError("did not read the real property: " + what);
    }

    private static SystemProperties.Handle handle(String name) throws Exception {
        Constructor<SystemProperties.Handle> constructor =
                SystemProperties.Handle.class.getDeclaredConstructor(long.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(1L, name);
    }

    public static void main(String[] args) throws Exception {
        android.os.Bundle core = new android.os.Bundle();
        PersonaProcess.putInto(core, "Europe/Amsterdam", "nl", "20408");
        PersonaProcess.setFrom(core, "org.example.app");
        final String operator = "gsm.operator.numeric";
        final String country = "gsm.operator.iso-country";
        try {
            check(SystemProperties.getInt(operator, -1) == 20408, "getInt reads the persona operator");
            check(SystemProperties.getLong(operator, -1L) == 20408L, "getLong reads the persona operator");
            check(SystemProperties.getBoolean(operator, true), "an operator is no boolean: the default");
            check(!SystemProperties.getBoolean(operator, false), "an operator is no boolean: the default");
            check(SystemProperties.getInt(country, 7) == 7, "a country is no number: the default");
            check(SystemProperties.getLong(country, 7L) == 7L, "a country is no number: the default");
            check("20408".equals(handle(operator).get()), "a handle reads the persona operator");
            check(handle(operator).getInt(-1) == 20408, "a handle reads the persona operator as int");
            check(handle(operator).getLong(-1L) == 20408L, "a handle reads the persona operator as long");
            check(handle(country).getBoolean(true), "a handle of a country is no boolean: the default");
        } catch (UnsatisfiedLinkError e) {
            throw new AssertionError("a typed read reached the real property of a persona key");
        }
        reachesTheRealProperty(() -> SystemProperties.getInt("ro.build.version.sdk", 0), "another key, getInt");
        reachesTheRealProperty(() -> SystemProperties.getLong("ro.build.date.utc", 0L), "another key, getLong");
        reachesTheRealProperty(() -> SystemProperties.getBoolean("ro.debuggable", false), "another key, getBoolean");
        SystemProperties.Handle other = handle("ro.debuggable");
        reachesTheRealProperty(() -> other.get(), "another key, handle");
        reachesTheRealProperty(() -> other.getInt(0), "another key, handle int");
        System.out.println("ok");
    }
}
