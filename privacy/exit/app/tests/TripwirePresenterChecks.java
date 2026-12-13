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
        channelSurfacesAndSubstituteActionGating();
        System.out.println("TripwirePresenterChecks: " + passed + " tests PASSED");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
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
        check(part.recent.size() == 3, "zero-session app omitted from recent");
        check(part.recent.get(0).packageName.equals("com.example.new")
                && part.recent.get(0).userId == 11, "most recent app first with slot userId preserved");
        check(part.recent.get(1).packageName.equals("com.example.bait"), "second most recent");
        check(part.recent.get(2).packageName.equals("com.example.old"), "oldest last");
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
        check(!TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.PROFILE_ISOLATED, false),
                "Already Substituted hides action");
        check(!TripwirePresenter.shouldOfferSubstituteAction(ProfileRows.PROFILE_PROTECTED, true),
                "Platform-signed system app never gets action (ADR-211)");
        passed++;
    }
}
