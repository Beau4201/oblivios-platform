// SPDX-License-Identifier: Apache-2.0
import org.oblivios.exit.ProfileRows;
import org.oblivios.exit.TripwirePresenter;

import java.util.Arrays;
import java.util.List;

/**
 * Host JVM tests for TripwirePresenter (overview partitioning, labels, Undo restoration; ADR-449).
 */
public final class TripwirePresenterChecks {
    private static int passed = 0;

    public static void main(String[] args) {
        undoRestoresExactPriorCustomPolicy();
        undoClearsAppEntryWhenAppFollowedDefault();
        overviewSortsBaitHitsFirstThenRecent();
        dataLensesListTheAppsOfEachKind();
        channelSurfacesAndSubstituteActionGating();
        everyChannelHasAnIcon();
        decoyCountryPrefersTheSimThenTheLocale();
        peopleRowShowsUnavailableWithoutPack();
        peopleRowNamesContactScopes();
        clipboardRowOffByDefault();
        updateSectionShowsOnlyWithAFinding();
        decoyRowWritesOnlyOffOrSubstitute();
        System.out.println("TripwirePresenterChecks: " + passed + " tests PASSED");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
    }

    private static void updateSectionShowsOnlyWithAFinding() {
        String[] none = new String[0];
        int[] empty = new int[0];
        check(!TripwirePresenter.hasUpdateFindings(none, empty, empty), "no finding, no section");
        check(!TripwirePresenter.hasUpdateFindings(null, null, null), "an old service gives no arrays");
        check(TripwirePresenter.hasUpdateFindings(new String[] {"a.P"}, empty, empty), "permission");
        check(TripwirePresenter.hasUpdateFindings(none, new int[] {5}, empty), "new access");
        check(TripwirePresenter.hasUpdateFindings(none, empty, new int[] {4}), "background");
        check(TripwirePresenter.isMediaChannel(14) && TripwirePresenter.isMediaChannel(15), "media channels");
        check(!TripwirePresenter.isMediaChannel(13) && !TripwirePresenter.isMediaChannel(16), "not media");
    }

    private static void undoRestoresExactPriorCustomPolicy() {
        // Prior Custom policy: Protected profile, Location=Real, Sensors=Substitute (override!),
        // Loopback=Blocked, Settings=Blocked, hadEntry=true.
        TripwirePresenter.UndoSnapshot snap = TripwirePresenter.captureUndo(
                ProfileRows.PROFILE_PROTECTED,
                ProfileRows.VALUE_SUBSTITUTE,
                ProfileRows.VALUE_BLOCKED,
                ProfileRows.VALUE_BLOCKED,
                ProfileRows.VALUE_REAL,
                true);
        List<TripwirePresenter.RestoreStep> steps = TripwirePresenter.restoreSteps(snap);
        check(steps.size() == 2, "expected setProfile + 1 class override, got " + steps.size());
        check(steps.get(0).kind == TripwirePresenter.RestoreStep.KIND_SET_PROFILE
                && steps.get(0).arg1 == ProfileRows.PROFILE_PROTECTED, "first step restores Protected profile");
        check(steps.get(1).kind == TripwirePresenter.RestoreStep.KIND_SET_CLASS
                && steps.get(1).arg1 == ProfileRows.CLASS_SENSORS
                && steps.get(1).arg2 == ProfileRows.VALUE_SUBSTITUTE, "second step restores Sensors=Substitute");

        // The service blocks other apps on this phone for Trusted too (ADR-374), so "Can reach" is an override.
        steps = TripwirePresenter.restoreSteps(TripwirePresenter.captureUndo(
                ProfileRows.PROFILE_TRUSTED,
                ProfileRows.VALUE_REAL,
                ProfileRows.VALUE_REAL,
                ProfileRows.VALUE_REAL,
                ProfileRows.VALUE_REAL,
                true));
        check(steps.size() == 2 && steps.get(1).arg1 == ProfileRows.CLASS_LOOPBACK
                && steps.get(1).arg2 == ProfileRows.VALUE_REAL, "undo restores Loopback=Real of a Trusted app");
        passed++;
    }

    private static void undoClearsAppEntryWhenAppFollowedDefault() {
        TripwirePresenter.UndoSnapshot snap = TripwirePresenter.captureUndo(
                ProfileRows.PROFILE_PROTECTED,
                ProfileRows.VALUE_REAL,
                ProfileRows.VALUE_BLOCKED,
                ProfileRows.VALUE_BLOCKED,
                ProfileRows.VALUE_REAL,
                false);
        List<TripwirePresenter.RestoreStep> steps = TripwirePresenter.restoreSteps(snap);
        check(steps.size() == 1 && steps.get(0).kind == TripwirePresenter.RestoreStep.KIND_CLEAR_APP,
                "follow-default app restores via clearApp");
        passed++;
    }

    private static void overviewSortsBaitHitsFirstThenRecent() {
        List<TripwirePresenter.OverviewItem> items = Arrays.asList(
                new TripwirePresenter.OverviewItem(0, "com.example.old", 100L, 2, 0, 0, new int[] {0}),
                new TripwirePresenter.OverviewItem(0, "com.example.bait", 150L, 1, 1, 2, new int[] {16}),
                new TripwirePresenter.OverviewItem(11, "com.example.new", 300L, 4, 2, 0, new int[] {3, 4}),
                new TripwirePresenter.OverviewItem(0, "com.example.empty", 400L, 0, 0, 0, new int[0]));
        TripwirePresenter.OverviewPartition part = TripwirePresenter.partitionOverview(items);
        check(part.baitHits.size() == 1 && part.baitHits.get(0).packageName.equals("com.example.bait"),
                "only bait-hit app in baitHits");
        // TW-10: bait-hit apps partition out of recent (no duplicate rows).
        check(part.recent.size() == 2, "bait-hit and zero-session apps omitted from recent, got " + part.recent.size());
        check(part.recent.get(0).packageName.equals("com.example.new")
                && part.recent.get(0).userId == 11, "most recent app first with slot userId preserved");
        check(part.recent.get(1).packageName.equals("com.example.old"), "oldest non-bait last");
        passed++;
    }

    /** The By data and By app lenses of App activity (ADR-484): an app is listed under each kind it touched, newest first. */
    private static void dataLensesListTheAppsOfEachKind() {
        List<TripwirePresenter.OverviewItem> items = Arrays.asList(
                new TripwirePresenter.OverviewItem(0, "com.example.maps", 500L, 4, 2, 0, new int[] {0, 3}),
                new TripwirePresenter.OverviewItem(0, "com.example.chat", 600L, 1, 0, 0, new int[] {9, 0}),
                new TripwirePresenter.OverviewItem(11, "com.example.notes", 100L, 1, 0, 0, new int[] {11}),
                new TripwirePresenter.OverviewItem(0, "com.example.bait", 50L, 0, 0, 1, new int[] {16}),
                new TripwirePresenter.OverviewItem(0, "com.example.idle", 900L, 0, 0, 0, new int[0]));
        List<TripwirePresenter.OverviewItem> byApp = TripwirePresenter.appsByRecency(items);
        check(byApp.size() == 4 && byApp.get(0).packageName.equals("com.example.chat")
                && byApp.get(3).packageName.equals("com.example.bait"),
                "By app lists an app with a session or a bait hit, newest first, and no idle app");
        List<TripwirePresenter.OverviewItem> loc = TripwirePresenter.appsOfData(items, TripwirePresenter.DATA_LOCATION);
        check(loc.size() == 2 && loc.get(0).packageName.equals("com.example.chat"), "two apps used the location, chat newest");
        check(TripwirePresenter.appsOfData(items, TripwirePresenter.DATA_PEOPLE).size() == 1, "messages count under people");
        check(TripwirePresenter.appsOfData(items, TripwirePresenter.DATA_CLIPBOARD).get(0).userId == 11,
                "a slot app keeps its user under clipboard");
        check(TripwirePresenter.appsOfData(items, TripwirePresenter.DATA_RECORDING).isEmpty(), "nobody used the microphone");
        check(TripwirePresenter.appsOfData(items, TripwirePresenter.DATA_COUNT).isEmpty()
                && TripwirePresenter.appsOfData(items, -1).isEmpty(), "a kind that does not exist lists no app");
        check(TripwirePresenter.dataChannels(TripwirePresenter.DATA_PEOPLE).length == 4, "people counts four channels");
        check(TripwirePresenter.dataIcon(TripwirePresenter.DATA_SCANS) == TripwirePresenter.ICON_NEARBY, "scans draw the nearby icon");
        check(TripwirePresenter.dataIcon(7) == TripwirePresenter.ICON_NONE, "no icon for a kind that does not exist");
        check(TripwirePresenter.isOffScreenChannel(4) && TripwirePresenter.isOffScreenChannel(6)
                && !TripwirePresenter.isOffScreenChannel(0), "microphone, camera and screen reads are the off-screen channels");
        passed++;
    }

    /** All 17 channels give an icon kind; the same data kind shares one; a channel that does not exist gives none (ADR-456). */
    private static void everyChannelHasAnIcon() {
        for (int c = 0; c < 17; c++) {
            check(TripwirePresenter.channelIcon(c) != TripwirePresenter.ICON_NONE, "channel " + c + " has an icon");
        }
        check(TripwirePresenter.channelIcon(1) == TripwirePresenter.channelIcon(2), "Wi-Fi and Bluetooth scans share one icon");
        check(TripwirePresenter.channelIcon(11) == TripwirePresenter.channelIcon(12), "both clipboard channels share one icon");
        check(TripwirePresenter.channelIcon(0) != TripwirePresenter.channelIcon(7), "location and contacts differ");
        check(TripwirePresenter.channelIcon(-1) == TripwirePresenter.ICON_NONE, "channel -1 has no icon");
        check(TripwirePresenter.channelIcon(17) == TripwirePresenter.ICON_NONE, "channel 17 has no icon");
        int[] kinds = TripwirePresenter.iconKinds(new int[] {7, 9, 7, 1, 2, 0});
        check(java.util.Arrays.equals(kinds, new int[] {
            TripwirePresenter.channelIcon(7), TripwirePresenter.channelIcon(9),
            TripwirePresenter.channelIcon(1), TripwirePresenter.channelIcon(0)}),
                "the icons of an app list each kind once, in the order of the channels");
        passed++;
    }

    /** The region of the decoys is the SIM country, else the locale's, as the providers and the clipboard service read it (ADR-469, ADR-471). */
    private static void decoyCountryPrefersTheSimThenTheLocale() {
        check("NL".equals(TripwirePresenter.decoyCountry("nl", "DE")), "the SIM country wins, in capitals");
        check("DE".equals(TripwirePresenter.decoyCountry("", "de")), "an empty SIM country falls back to the locale");
        check("DE".equals(TripwirePresenter.decoyCountry(null, "DE")), "no SIM country falls back to the locale");
        check("NL".equals(TripwirePresenter.decoyCountry("  nl ", "")), "blanks around the SIM country are dropped");
        check("".equals(TripwirePresenter.decoyCountry(null, null)), "nothing known gives no country");
        check(TripwirePresenter.decoyRegionAvailable("NL"), "the Netherlands has the packs");
        check(!TripwirePresenter.decoyRegionAvailable("DE"), "Germany has none");
        check(!TripwirePresenter.decoyRegionAvailable(""), "no country has none");
        check(!TripwirePresenter.decoyRegionAvailable(null), "null has none");
        passed++;
    }

    /** A region without the packs shows the row as unavailable whatever the stored mode is: the app then sees the real data (ADR-470 point 3). */
    private static void peopleRowShowsUnavailableWithoutPack() {
        check(TripwirePresenter.decoyRowState(false, TripwirePresenter.DECOY_OFF) == TripwirePresenter.ROW_UNAVAILABLE,
                "off without a pack is unavailable");
        check(TripwirePresenter.decoyRowState(false, TripwirePresenter.DECOY_SUBSTITUTE) == TripwirePresenter.ROW_UNAVAILABLE,
                "a stored substitute without a pack is still unavailable");
        check(TripwirePresenter.decoyRowState(true, TripwirePresenter.DECOY_SUBSTITUTE) == TripwirePresenter.ROW_ON,
                "substitute with a pack is on");
        check(TripwirePresenter.decoyRowState(true, TripwirePresenter.DECOY_OFF) == TripwirePresenter.ROW_OFF,
                "off with a pack is off");
        check(TripwirePresenter.decoyRowState(true, TripwirePresenter.DECOY_BAIT) == TripwirePresenter.ROW_OFF,
                "there is no bait for people or the clipboard");
        passed++;
    }

    /** Contact Scopes wins over the People decoy, and the row then may not claim invented contacts (design 5.3). */
    private static void peopleRowNamesContactScopes() {
        check(TripwirePresenter.contactScopesDecide(TripwirePresenter.ROW_ON, true), "on with scopes: scopes decide");
        check(!TripwirePresenter.contactScopesDecide(TripwirePresenter.ROW_ON, false), "on without scopes: decoy");
        check(!TripwirePresenter.contactScopesDecide(TripwirePresenter.ROW_OFF, true), "off: the row already says real");
        check(!TripwirePresenter.contactScopesDecide(TripwirePresenter.ROW_UNAVAILABLE, true), "no pack: no decoy");
        passed++;
    }

    /** The clipboard decoy is off until the owner turns it on, per app and for all apps (ADR-471 point 2). */
    private static void clipboardRowOffByDefault() {
        check(TripwirePresenter.decoyRowState(true, TripwirePresenter.DECOY_OFF) == TripwirePresenter.ROW_OFF,
                "an app without an override has the clipboard decoy off");
        check(TripwirePresenter.globalClipboardRowState(true, false) == TripwirePresenter.ROW_OFF,
                "the switch for all apps is off by default");
        check(TripwirePresenter.globalClipboardRowState(true, true) == TripwirePresenter.ROW_ON, "the switch on shows on");
        check(TripwirePresenter.globalClipboardRowState(false, true) == TripwirePresenter.ROW_UNAVAILABLE,
                "the switch is unavailable in a region without places, also when it was left on");
        check(TripwirePresenter.globalClipboardRowState(false, false) == TripwirePresenter.ROW_UNAVAILABLE,
                "the switch is unavailable in a region without places");
        passed++;
    }

    /** A row writes an explicit off or substitute, never bait: an explicit off is what keeps a Substituted app or the switch away. */
    private static void decoyRowWritesOnlyOffOrSubstitute() {
        check(TripwirePresenter.decoyModeToSet(true) == TripwirePresenter.DECOY_SUBSTITUTE, "on writes substitute");
        check(TripwirePresenter.decoyModeToSet(false) == TripwirePresenter.DECOY_OFF, "off writes off");
        passed++;
    }

    private static void channelSurfacesAndSubstituteActionGating() {
        check(TripwirePresenter.isInferred(TripwirePresenter.LABEL_INFERRED), "inferred true");
        check(!TripwirePresenter.isInferred(TripwirePresenter.LABEL_OBSERVED), "observed false");
        check(TripwirePresenter.surfaceOfChannel(0) == TripwirePresenter.SURFACE_SURROUNDINGS, "loc");
        check(TripwirePresenter.surfaceOfChannel(4) == TripwirePresenter.SURFACE_BEHAVIOUR, "mic");
        check(TripwirePresenter.surfaceOfChannel(7) == TripwirePresenter.SURFACE_PEOPLE, "contacts");
        check(TripwirePresenter.surfaceOfChannel(11) == TripwirePresenter.SURFACE_SECRETS, "clip");
        check(TripwirePresenter.surfaceOfChannel(16) == TripwirePresenter.SURFACE_FILES_MEDIA, "bait");

        check(TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.PROFILE_PROTECTED, false),
                "Unlinked third-party gets Substitute action");
        check(TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.PROFILE_TRUSTED, false),
                "Identified third-party gets Substitute action");
        check(TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.IDENTITY_CUSTOM, false),
                "Custom policy based on Substituted still offers Give substitute data (TW-10)");
        check(!TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.PROFILE_ISOLATED, false),
                "Already Substituted hides action");
        check(!TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.PROFILE_PROTECTED, true),
                "Platform-signed system app never gets action (ADR-211)");

        // TW-05: denied attempts and bait hits must not hide allowed or background sessions.
        TripwirePresenter.ChannelDisplay locMixed = TripwirePresenter.describeChannel(0, 31, 20, 1, 0, 0);
        check(locMixed.showSessions && locMixed.totalSessions == 51 && locMixed.bgSessions == 20
                && locMixed.showDenied && !locMixed.isSilentClipboard && !locMixed.showBait,
                "location mixed denied+allowed shows both sessions/bg and neutral denied");

        TripwirePresenter.ChannelDisplay clipSilent = TripwirePresenter.describeChannel(11, 0, 3, 3, 0, 0);
        check(!clipSilent.showSessions && clipSilent.showDenied && clipSilent.isSilentClipboard,
                "silent clipboard denied uses silent-reads wording only");

        TripwirePresenter.ChannelDisplay contactsDeniedOnly = TripwirePresenter.describeChannel(7, 1, 0, 1, 0, 0);
        check(!contactsDeniedOnly.showSessions && contactsDeniedOnly.showDenied
                && !contactsDeniedOnly.isSilentClipboard,
                "contacts fg denied uses neutral denied wording");

        TripwirePresenter.ChannelDisplay baitMixed = TripwirePresenter.describeChannel(14, 5, 1, 0, 2, 0);
        check(baitMixed.showBait && baitMixed.showSessions && baitMixed.totalSessions == 6
                && baitMixed.bgSessions == 1,
                "bait hits with normal sessions shows both");

        TripwirePresenter.ChannelDisplay baitOnly = TripwirePresenter.describeChannel(16, 2, 0, 0, 2, 0);
        check(baitOnly.showBait && !baitOnly.showSessions,
                "bait-only channel does not duplicate count as regular sessions");

        // A read under Storage Scopes can be denied and substituted at once (TRP-029, ADR-508).
        TripwirePresenter.ChannelDisplay scoped = TripwirePresenter.describeChannel(15, 2, 0, 2, 0, 1);
        check(scoped.showSubstituted && scoped.substituteSessions == 1 && scoped.showDenied && scoped.deniedAttempts == 2
                && !scoped.showSessions, "substituted reads are shown beside the denied ones");
        check(!TripwirePresenter.describeChannel(15, 2, 0, 0, 0, 0).showSubstituted, "no substituted read, no such part");
        check(!TripwirePresenter.describeChannel(15, 2, 0, 0, 0, -1).showSubstituted, "a negative count is no read");
        passed++;
    }
}
