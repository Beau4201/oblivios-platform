package com.android.settings.core;

import android.content.Context;

import androidx.preference.Preference;

public abstract class BasePreferenceController {
    public static final int AVAILABLE = 0;
    public static final int UNSUPPORTED_ON_DEVICE = 3;

    protected final Context mContext;
    private final String mKey;

    public BasePreferenceController(Context context, String preferenceKey) {
        mContext = context;
        mKey = preferenceKey;
    }

    public String getPreferenceKey() {
        return mKey;
    }

    public abstract int getAvailabilityStatus();

    public boolean handlePreferenceTreeClick(Preference preference) {
        return false;
    }
}
