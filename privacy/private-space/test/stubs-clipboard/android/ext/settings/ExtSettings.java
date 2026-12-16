package android.ext.settings;

import android.content.Context;

import java.util.HashSet;
import java.util.Set;

/** Stub: which users are a Private Space is a set, not a UserManager call; same signature as the patched original. */
public class ExtSettings {
    static final Set<Integer> PRIVATE = new HashSet<>();

    /** As the original: under an app's identity the lookup is refused and answers false (PS-REV-16). */
    static boolean isPrivateProfileUser(Context ctx, int userId) {
        return !android.os.Binder.appIdentity && PRIVATE.contains(userId);
    }
}
