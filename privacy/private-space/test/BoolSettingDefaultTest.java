package android.ext.settings;

import android.content.Context;

/** Runs the patched BoolSetting itself; only Context, Setting and the annotations are stubs. */
public class BoolSettingDefaultTest {
    private static final int OWNER = 0;
    private static final int PRIVATE = 10;
    private static final int WORK = 11;

    public static void main(String[] args) {
        Context ctx = new Context(OWNER);
        BoolSetting setting = BoolSetting.withPerUserDefault(Setting.Scope.PER_USER, "key",
                (c, userId) -> userId == PRIVATE);

        // Unset: the default follows the user asked for, on one shared instance.
        check(!setting.get(ctx, OWNER), "owner unset");
        check(setting.get(ctx, PRIVATE), "private space unset");
        check(!setting.get(ctx, OWNER), "owner again, the default is not cached");
        check(!setting.get(ctx, WORK), "work profile unset");
        check(setting.get(new Context(PRIVATE)), "no user id, the context's own user");

        // A stored value wins over the default.
        for (String off : new String[] {"0", "false"}) {
            Setting.RAW.put(PRIVATE, off);
            check(!setting.get(ctx, PRIVATE), "opt-out " + off);
        }
        for (String on : new String[] {"1", "true"}) {
            Setting.RAW.put(OWNER, on);
            check(setting.get(ctx, OWNER), "opt-in " + on);
        }

        // A value that is neither falls back to the default of that user, not to false.
        for (String bad : new String[] {"7", "yes"}) {
            Setting.RAW.put(PRIVATE, bad);
            Setting.RAW.put(OWNER, bad);
            check(setting.get(ctx, PRIVATE), "private space malformed " + bad);
            check(!setting.get(ctx, OWNER), "owner malformed " + bad);
        }

        // The upstream constructors behave as before.
        Setting.RAW.clear();
        check(new BoolSetting(Setting.Scope.PER_USER, "key", true).get(ctx, PRIVATE), "constant");
        check(new BoolSetting(Setting.Scope.PER_USER, "key", c -> true).get(ctx, OWNER), "supplier");
        System.out.println("BoolSettingDefaultTest: OK");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
