// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

/**
 * Canonical definitions of the five Tripwire surfaces, seventeen channels,
 * observation labels, and package-name validation (ADR-449).
 */
public final class SurfaceCatalog {
    public static final int SURFACE_SURROUNDINGS = 0;
    public static final int SURFACE_BEHAVIOUR = 1;
    public static final int SURFACE_PEOPLE = 2;
    public static final int SURFACE_SECRETS = 3;
    public static final int SURFACE_FILES_MEDIA = 4;
    public static final int SURFACE_COUNT = 5;

    // Surface 0: Surroundings
    public static final int CHANNEL_LOCATION = 0;
    public static final int CHANNEL_WIFI_SCAN = 1;
    public static final int CHANNEL_BLUETOOTH_SCAN = 2;
    public static final int CHANNEL_INSTALLED_APPS = 3;

    // Surface 1: Behaviour
    public static final int CHANNEL_MICROPHONE_BG = 4;
    public static final int CHANNEL_CAMERA_BG = 5;
    public static final int CHANNEL_ACCESSIBILITY_SCREEN = 6;

    // Surface 2: People
    public static final int CHANNEL_CONTACTS = 7;
    public static final int CHANNEL_CALL_LOG = 8;
    public static final int CHANNEL_MESSAGES = 9;
    public static final int CHANNEL_CALENDAR = 10;

    // Surface 3: Secrets
    public static final int CHANNEL_CLIPBOARD_SILENT = 11;
    public static final int CHANNEL_CLIPBOARD_PASTE = 12;
    public static final int CHANNEL_PASSWORDS_DECOY = 13;

    // Surface 4: Files and media
    public static final int CHANNEL_PHOTOS_MEDIA = 14;
    public static final int CHANNEL_DOCUMENTS_MEDIA = 15;
    public static final int CHANNEL_STORAGE_BAIT_FILE = 16;

    public static final int CHANNEL_COUNT = 17;

    public static final int LABEL_OBSERVED = 0;
    public static final int LABEL_INFERRED = 1;

    public static final int MAX_PACKAGE_CHARS = 255;

    private static final int[] CHANNEL_TO_SURFACE = {
        SURFACE_SURROUNDINGS, // 0 LOCATION
        SURFACE_SURROUNDINGS, // 1 WIFI_SCAN
        SURFACE_SURROUNDINGS, // 2 BLUETOOTH_SCAN
        SURFACE_SURROUNDINGS, // 3 INSTALLED_APPS
        SURFACE_BEHAVIOUR,    // 4 MICROPHONE_BG
        SURFACE_BEHAVIOUR,    // 5 CAMERA_BG
        SURFACE_BEHAVIOUR,    // 6 ACCESSIBILITY_SCREEN
        SURFACE_PEOPLE,       // 7 CONTACTS
        SURFACE_PEOPLE,       // 8 CALL_LOG
        SURFACE_PEOPLE,       // 9 MESSAGES
        SURFACE_PEOPLE,       // 10 CALENDAR
        SURFACE_SECRETS,      // 11 CLIPBOARD_SILENT
        SURFACE_SECRETS,      // 12 CLIPBOARD_PASTE
        SURFACE_SECRETS,      // 13 PASSWORDS_DECOY
        SURFACE_FILES_MEDIA,  // 14 PHOTOS_MEDIA
        SURFACE_FILES_MEDIA,  // 15 DOCUMENTS_MEDIA
        SURFACE_FILES_MEDIA,  // 16 STORAGE_BAIT_FILE
    };

    private SurfaceCatalog() {}

    public static boolean isValidSurface(int surface) {
        return surface >= 0 && surface < SURFACE_COUNT;
    }

    public static boolean isValidChannel(int channel) {
        return channel >= 0 && channel < CHANNEL_COUNT;
    }

    public static boolean isValidLabel(int label) {
        return label == LABEL_OBSERVED || label == LABEL_INFERRED;
    }

    public static int surfaceOf(int channel) {
        if (!isValidChannel(channel)) {
            throw new IllegalArgumentException("invalid channel: " + channel);
        }
        return CHANNEL_TO_SURFACE[channel];
    }

    /**
     * Returns {@link #LABEL_INFERRED} for background microphone/camera captures
     * (derived from process state rather than foreground intent) and
     * {@link #LABEL_OBSERVED} for direct API/AppOp observations and bait hits.
     */
    public static int labelFor(int channel, boolean isBackground, boolean isDecoyHit) {
        if (!isValidChannel(channel)) {
            throw new IllegalArgumentException("invalid channel: " + channel);
        }
        if (isDecoyHit) {
            return LABEL_OBSERVED;
        }
        if (isBackground && (channel == CHANNEL_MICROPHONE_BG || channel == CHANNEL_CAMERA_BG)) {
            return LABEL_INFERRED;
        }
        return LABEL_OBSERVED;
    }

    /**
     * Validates an Android package name: at least two dot-separated ASCII identifier
     * segments, at most {@link #MAX_PACKAGE_CHARS} characters.
     */
    public static boolean validPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.length() > MAX_PACKAGE_CHARS) {
            return false;
        }
        int segments = 1;
        boolean segStart = true;
        for (int i = 0; i < pkg.length(); i++) {
            char c = pkg.charAt(i);
            if (c == '.') {
                if (segStart) {
                    return false;
                }
                segments++;
                segStart = true;
            } else if (segStart) {
                if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) {
                    return false;
                }
                segStart = false;
            } else {
                if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                        || (c >= '0' && c <= '9') || c == '_')) {
                    return false;
                }
            }
        }
        return !segStart && segments >= 2;
    }
}
