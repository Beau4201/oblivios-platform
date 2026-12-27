// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Pure presentation, sorting, label classification, and Compartments Undo logic for
 * Tripwire screens inside Compartments (ADR-449). Uses no Android framework classes so
 * host JVM checks verify it directly.
 */
public final class TripwirePresenter {
    private TripwirePresenter() {}

    public static final int SURFACE_SURROUNDINGS = 0;
    public static final int SURFACE_BEHAVIOUR = 1;
    public static final int SURFACE_PEOPLE = 2;
    public static final int SURFACE_SECRETS = 3;
    public static final int SURFACE_FILES_MEDIA = 4;
    public static final int SURFACE_COUNT = 5;

    public static final int LABEL_OBSERVED = 0;
    public static final int LABEL_INFERRED = 1;

    public static final int DECOY_OFF = 0;
    public static final int DECOY_BAIT = 1;
    public static final int DECOY_SUBSTITUTE = 2;

    public static final int CHANNEL_CLIPBOARD_SILENT = 11;

    /** Non-exclusive channel display flags preventing denied/bait counts from hiding allowed/bg sessions (TW-05). */
    public static final class ChannelDisplay {
        public final boolean showBait;
        public final boolean showDenied;
        public final boolean isSilentClipboard;
        public final boolean showSessions;
        public final int totalSessions;
        public final int bgSessions;
        public final int deniedAttempts;
        public final int decoyHits;
        public final boolean showSubstituted;
        public final int substituteSessions;

        ChannelDisplay(boolean showBait, boolean showDenied, boolean isSilentClipboard,
                boolean showSessions, int totalSessions, int bgSessions,
                int deniedAttempts, int decoyHits, int substituteSessions) {
            this.showBait = showBait;
            this.showDenied = showDenied;
            this.isSilentClipboard = isSilentClipboard;
            this.showSessions = showSessions;
            this.totalSessions = totalSessions;
            this.bgSessions = bgSessions;
            this.deniedAttempts = deniedAttempts;
            this.decoyHits = decoyHits;
            this.showSubstituted = substituteSessions > 0;
            this.substituteSessions = substituteSessions;
        }
    }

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

    /** The kinds of data the rows of the pages draw as an icon (ADR-456); {@link #ICON_NONE} is no icon. */
    public static final int ICON_NONE = 0;
    public static final int ICON_LOCATION = 1;
    public static final int ICON_NEARBY = 2;
    public static final int ICON_APPS = 3;
    public static final int ICON_MICROPHONE = 4;
    public static final int ICON_CAMERA = 5;
    public static final int ICON_SCREEN = 6;
    public static final int ICON_CONTACTS = 7;
    public static final int ICON_CALL_LOG = 8;
    public static final int ICON_MESSAGES = 9;
    public static final int ICON_CALENDAR = 10;
    public static final int ICON_CLIPBOARD = 11;
    public static final int ICON_PASSWORDS = 12;
    public static final int ICON_MEDIA = 13;
    public static final int ICON_FILES = 14;

    private static final int[] CHANNEL_TO_ICON = {
        ICON_LOCATION,   // 0 LOCATION
        ICON_NEARBY,     // 1 WIFI_SCAN
        ICON_NEARBY,     // 2 BLUETOOTH_SCAN
        ICON_APPS,       // 3 INSTALLED_APPS
        ICON_MICROPHONE, // 4 MICROPHONE_BG
        ICON_CAMERA,     // 5 CAMERA_BG
        ICON_SCREEN,     // 6 ACCESSIBILITY_SCREEN
        ICON_CONTACTS,   // 7 CONTACTS
        ICON_CALL_LOG,   // 8 CALL_LOG
        ICON_MESSAGES,   // 9 MESSAGES
        ICON_CALENDAR,   // 10 CALENDAR
        ICON_CLIPBOARD,  // 11 CLIPBOARD_SILENT
        ICON_CLIPBOARD,  // 12 CLIPBOARD_PASTE
        ICON_PASSWORDS,  // 13 PASSWORDS_DECOY
        ICON_MEDIA,      // 14 PHOTOS_MEDIA
        ICON_FILES,      // 15 DOCUMENTS_MEDIA
        ICON_FILES,      // 16 STORAGE_BAIT_FILE
    };

    /** The icon kind of a channel; {@link #ICON_NONE} for a channel that does not exist. */
    public static int channelIcon(int channel) {
        return channel < 0 || channel >= CHANNEL_TO_ICON.length ? ICON_NONE : CHANNEL_TO_ICON[channel];
    }

    /** The icon kinds of a list of channels, each kind once, in the order of the channels. */
    public static int[] iconKinds(int[] channels) {
        List<Integer> kinds = new ArrayList<>();
        if (channels != null) {
            for (int c : channels) {
                int kind = channelIcon(c);
                if (kind != ICON_NONE && !kinds.contains(kind)) {
                    kinds.add(kind);
                }
            }
        }
        int[] out = new int[kinds.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = kinds.get(i);
        }
        return out;
    }

    /** Exact Compartments policy captured before one-tap Substituted mitigation. */
    public static final class UndoSnapshot {
        public final int profile;
        public final int sensors;
        public final int loopback;
        public final int settings;
        public final int location;
        public final boolean hadEntry;

        UndoSnapshot(int profile, int sensors, int loopback, int settings, int location, boolean hadEntry) {
            this.profile = profile;
            this.sensors = sensors;
            this.loopback = loopback;
            this.settings = settings;
            this.location = location;
            this.hadEntry = hadEntry;
        }
    }

    /** One ordered call to replay against ProfileClient when undoing a mitigation. */
    public static final class RestoreStep {
        public static final int KIND_CLEAR_APP = 0;
        public static final int KIND_SET_PROFILE = 1;
        public static final int KIND_SET_CLASS = 2;

        public final int kind;
        public final int arg1;
        public final int arg2;

        RestoreStep(int kind, int arg1, int arg2) {
            this.kind = kind;
            this.arg1 = arg1;
            this.arg2 = arg2;
        }
    }

    /** Android-free mirror of TripwireAppSummary for deterministic sorting and partitioning. */
    public static final class OverviewItem {
        public final int userId;
        public final String packageName;
        public final long lastSeenSec;
        public final int totalSessions;
        public final int bgSessions;
        public final int decoyHits;
        public final int[] channels;
        public final String profileLabel;

        public OverviewItem(int userId, String packageName, long lastSeenSec,
                int totalSessions, int bgSessions, int decoyHits, int[] channels) {
            this(userId, packageName, lastSeenSec, totalSessions, bgSessions, decoyHits, channels, null);
        }

        public OverviewItem(int userId, String packageName, long lastSeenSec,
                int totalSessions, int bgSessions, int decoyHits, int[] channels, String profileLabel) {
            this.userId = userId;
            this.packageName = packageName;
            this.lastSeenSec = lastSeenSec;
            this.totalSessions = totalSessions;
            this.bgSessions = bgSessions;
            this.decoyHits = decoyHits;
            this.channels = channels == null ? new int[0] : channels.clone();
            this.profileLabel = (profileLabel != null && !profileLabel.isEmpty()) ? profileLabel : null;
        }
    }

    public static final class OverviewPartition {
        public final List<OverviewItem> baitHits;
        public final List<OverviewItem> recent;

        OverviewPartition(List<OverviewItem> baitHits, List<OverviewItem> recent) {
            this.baitHits = Collections.unmodifiableList(baitHits);
            this.recent = Collections.unmodifiableList(recent);
        }
    }

    public static UndoSnapshot captureUndo(int profile, int sensors, int loopback,
            int settings, int location, boolean hadEntry) {
        return new UndoSnapshot(profile, sensors, loopback, settings, location, hadEntry);
    }

    /**
     * Computes the exact sequence of ProfileClient mutations that restores {@code prior},
     * including per-class Custom overrides or Follow-default removal.
     */
    public static List<RestoreStep> restoreSteps(UndoSnapshot prior) {
        if (prior == null) {
            return Collections.emptyList();
        }
        List<RestoreStep> out = new ArrayList<>();
        if (!prior.hadEntry) {
            out.add(new RestoreStep(RestoreStep.KIND_CLEAR_APP, 0, 0));
            return Collections.unmodifiableList(out);
        }
        out.add(new RestoreStep(RestoreStep.KIND_SET_PROFILE, prior.profile, 0));
        int[] classes = {
            ProfileRows.CLASS_LOCATION,
            ProfileRows.CLASS_SENSORS,
            ProfileRows.CLASS_LOOPBACK,
            ProfileRows.CLASS_SETTINGS,
        };
        int[] values = {
            prior.location,
            prior.sensors,
            prior.loopback,
            prior.settings,
        };
        for (int i = 0; i < classes.length; i++) {
            if (values[i] != ProfileRows.profileDefault(prior.profile, classes[i])) {
                out.add(new RestoreStep(RestoreStep.KIND_SET_CLASS, classes[i], values[i]));
            }
        }
        return Collections.unmodifiableList(out);
    }

    public static OverviewPartition partitionOverview(List<OverviewItem> items) {
        List<OverviewItem> bait = new ArrayList<>();
        List<OverviewItem> recent = new ArrayList<>();
        if (items != null) {
            for (OverviewItem item : items) {
                if (item == null) {
                    continue;
                }
                if (item.decoyHits > 0) {
                    bait.add(item);
                } else if (item.totalSessions > 0) {
                    recent.add(item);
                }
            }
        }
        bait.sort(MOST_RECENT_FIRST);
        recent.sort(MOST_RECENT_FIRST);
        return new OverviewPartition(bait, recent);
    }

    /** The kinds of data of the "By data" lens of App activity (ADR-484), in the order the page lists them. */
    public static final int DATA_LOCATION = 0;
    /** Contacts, call log, messages and calendar. */
    public static final int DATA_PEOPLE = 1;
    public static final int DATA_CLIPBOARD = 2;
    /** Microphone and camera. */
    public static final int DATA_RECORDING = 3;
    public static final int DATA_APPS = 4;
    /** Wi-Fi and Bluetooth scans. */
    public static final int DATA_SCANS = 5;
    public static final int DATA_COUNT = 6;

    private static final int[][] DATA_CHANNELS = {
        {0},            // location
        {7, 8, 9, 10},  // contacts, call log, messages, calendar
        {11, 12},       // clipboard read silently, clipboard pasted
        {4, 5},         // microphone, camera
        {3},            // installed apps
        {1, 2},         // Wi-Fi and Bluetooth scans
    };

    private static final int[] DATA_ICON = {
        ICON_LOCATION, ICON_CONTACTS, ICON_CLIPBOARD, ICON_MICROPHONE, ICON_APPS, ICON_NEARBY,
    };

    /** The channels that one kind of data counts; empty for a kind that does not exist. */
    public static int[] dataChannels(int kind) {
        return kind < 0 || kind >= DATA_COUNT ? new int[0] : DATA_CHANNELS[kind].clone();
    }

    /** The icon kind of one kind of data, {@link #ICON_NONE} for a kind that does not exist. */
    public static int dataIcon(int kind) {
        return kind < 0 || kind >= DATA_COUNT ? ICON_NONE : DATA_ICON[kind];
    }

    private static final Comparator<OverviewItem> MOST_RECENT_FIRST = Comparator
            .comparingLong((OverviewItem i) -> i.lastSeenSec).reversed()
            .thenComparing(Comparator.comparingInt((OverviewItem i) -> i.bgSessions).reversed())
            .thenComparingInt(i -> i.userId)
            .thenComparing(i -> i.packageName);

    /** The apps that have a record (a session or a bait hit), the most recent first: the "By app" lens and its page of all apps. */
    public static List<OverviewItem> appsByRecency(List<OverviewItem> items) {
        List<OverviewItem> out = new ArrayList<>();
        if (items != null) {
            for (OverviewItem item : items) {
                if (item != null && (item.totalSessions > 0 || item.decoyHits > 0)) {
                    out.add(item);
                }
            }
        }
        out.sort(MOST_RECENT_FIRST);
        return out;
    }

    /** The apps that touched one kind of data (a channel of the kind in their record), the most recent first. */
    public static List<OverviewItem> appsOfData(List<OverviewItem> items, int kind) {
        int[] wanted = dataChannels(kind);
        List<OverviewItem> out = new ArrayList<>();
        for (OverviewItem item : appsByRecency(items)) {
            if (touches(item.channels, wanted)) {
                out.add(item);
            }
        }
        return out;
    }

    private static boolean touches(int[] channels, int[] wanted) {
        for (int c : channels) {
            for (int w : wanted) {
                if (c == w) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether a channel is one that Tripwire shows an off-screen use of under "Needs a look" (microphone, camera, screen reads). */
    public static boolean isOffScreenChannel(int channel) {
        return channel == 4 || channel == 5 || channel == 6;
    }

    public static boolean isInferred(int label) {
        return label == LABEL_INFERRED;
    }

    /** Photos and media (14) or documents (15): what Storage Scopes can hide. */
    public static boolean isMediaChannel(int channel) {
        return channel == 14 || channel == 15;
    }

    public static int surfaceOfChannel(int channel) {
        if (channel < 0 || channel >= CHANNEL_TO_SURFACE.length) {
            return SURFACE_SURROUNDINGS;
        }
        return CHANNEL_TO_SURFACE[channel];
    }

    /**
     * Computes non-exclusive display flags for a channel row so denied attempts or bait hits
     * never hide allowed or background sessions, and "silent reads denied" stays scoped to
     * {@link #CHANNEL_CLIPBOARD_SILENT} (TW-05). A session that got substitute data is one of the sessions and can also be a
     * denied one, so its count stands beside the others and changes none of them (TRP-029).
     */
    public static ChannelDisplay describeChannel(int channel, int fgSessions, int bgSessions,
            int deniedAttempts, int decoyHits, int substituteSessions) {
        int total = Math.max(0, fgSessions) + Math.max(0, bgSessions);
        int bg = Math.max(0, bgSessions);
        int denied = Math.max(0, deniedAttempts);
        int bait = Math.max(0, decoyHits);
        boolean showBait = bait > 0;
        boolean showDenied = denied > 0;
        boolean isSilentClip = channel == CHANNEL_CLIPBOARD_SILENT;
        boolean showSessions = total > 0 && (total > denied + bait || (bg > 0 && !isSilentClip));
        return new ChannelDisplay(showBait, showDenied, isSilentClip, showSessions,
                total, bg, denied, bait, substituteSessions);
    }

    /** The state of a decoy row: the region has no packs, or the decoy is off or on for the app. */
    public static final int ROW_UNAVAILABLE = 0;
    public static final int ROW_OFF = 1;
    public static final int ROW_ON = 2;

    // shortcut: one list for the country packs and the places of the clipboard decoy, mirrored from the services; a second
    // country needs its pack, its places and an entry here, and tools/check-static.py compares the list with the places file
    // of the clipboard decoy.
    private static final String[] DECOY_COUNTRIES = {"NL"};

    /**
     * The region the decoys read: the SIM country, else the country of the locale, in capitals; empty when neither is known
     * (the order of {@code Packs.forDevice} for the People decoy and of {@code ClipDecoy.country} for the clipboard decoy).
     */
    public static String decoyCountry(String simCountry, String localeCountry) {
        String sim = simCountry == null ? "" : simCountry.trim();
        if (!sim.isEmpty()) {
            return sim.toUpperCase(java.util.Locale.ROOT);
        }
        String locale = localeCountry == null ? "" : localeCountry.trim();
        return locale.toUpperCase(java.util.Locale.ROOT);
    }

    /** Whether the region has the country pack and the places of the decoys; without them an app sees the real data (ADR-470, ADR-471). */
    public static boolean decoyRegionAvailable(String country) {
        if (country == null) {
            return false;
        }
        for (String c : DECOY_COUNTRIES) {
            if (c.equals(country)) {
                return true;
            }
        }
        return false;
    }

    /** The state of the People or Clipboard row of one app from its effective decoy mode; People and Secrets have no bait. */
    public static int decoyRowState(boolean regionAvailable, int effectiveMode) {
        if (!regionAvailable) {
            return ROW_UNAVAILABLE;
        }
        return effectiveMode == DECOY_SUBSTITUTE ? ROW_ON : ROW_OFF;
    }

    /** An app with Contact Scopes of its own keeps the contacts picked there, also with the People row on (design 5.3). */
    public static boolean contactScopesDecide(int rowState, boolean contactScopes) {
        return rowState == ROW_ON && contactScopes;
    }

    /** The state of the switch of the clipboard decoy for all apps. */
    public static int globalClipboardRowState(boolean regionAvailable, boolean switchedOn) {
        return decoyRowState(regionAvailable, switchedOn ? DECOY_SUBSTITUTE : DECOY_OFF);
    }

    /** The mode a row writes: always an explicit one, so that turning a row off also stops a Substituted app or the global switch. */
    public static int decoyModeToSet(boolean on) {
        return on ? DECOY_SUBSTITUTE : DECOY_OFF;
    }

    /**
     * Offers one-tap switch to Substituted only for non-platform-signed apps whose effective
     * Compartments identity ({@link ProfileRows#identityOf}) is not already Substituted
     * (ADR-211, ADR-311, ADR-449). Never offers blocking.
     */
    public static boolean shouldOfferSubstituteAction(int currentIdentity, boolean isPlatformSigned) {
        return !isPlatformSigned && currentIdentity != ProfileRows.PROFILE_ISOLATED;
    }

    /** Whether the page shows the section "After the last update" (design 5.6). */
    public static boolean hasUpdateFindings(String[] permissions, int[] channels, int[] background) {
        return permissions != null && permissions.length > 0
                || channels != null && channels.length > 0
                || background != null && background.length > 0;
    }
}
