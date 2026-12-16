package android.content.pm;

import android.content.Intent;

public abstract class PackageManager {
    public static final int MATCH_SYSTEM_ONLY = 0x00100000;

    public abstract Object resolveActivity(Intent intent, int flags);
}
