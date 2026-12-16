package com.android.settings.privatespace;

import android.content.Context;
import android.os.UserHandle;

public class PrivateSpaceMaintainer {
    static UserHandle handle;

    public static PrivateSpaceMaintainer getInstance(Context context) {
        return new PrivateSpaceMaintainer();
    }

    public UserHandle getPrivateProfileHandle() {
        return handle;
    }
}
