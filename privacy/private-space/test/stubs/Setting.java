package android.ext.settings;

import android.content.Context;

import java.util.HashMap;
import java.util.Map;

/** Stub: stored values per user in a map instead of the settings provider. */
public abstract class Setting<SelfType extends Setting> {
    public enum Scope { SYSTEM_PROPERTY, GLOBAL, PER_USER }

    static final Map<Integer, String> RAW = new HashMap<>();

    protected Setting(Scope scope, String key) {}

    protected final String getRaw(Context ctx, int userId) {
        return RAW.get(userId);
    }

    protected final boolean putRaw(Context ctx, String val) {
        RAW.put(ctx.getUserId(), val);
        return true;
    }
}
