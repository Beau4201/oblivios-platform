// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32C;

/**
 * Host JVM tests for the Tripwire pure core (ADR-449, Slice 1).
 * Run via {@code bash test/run.sh} with {@code java -ea}.
 */
public final class TripwireCoreTest {
    private static int passed = 0;

    public static void main(String[] args) {
        surfaceCatalogMapsAll17ChannelsAndLabelsBackgroundMicCameraInferred();
        burstCoalescesAndEvictionPreservesBaitHits();
        activeTransitionMergesShortRestarts();
        decoyUserIgnoredAndAppSlotSeparated();
        enablingHistorySubtractsExistingMemoryBaseline();
        mergeLoadedHistoryAndBaselineSubtraction();
        codecRoundTripAndCorruptRecovery();
        removePackagePurgesOnlyTargetUser();
        decoySeedIsDeterministicAndIsolatedAcrossUserAndPackage();
        decoyPolicyValidationAndBounds();
        activeStopClearsAcrossFgBgTransition();
        strayActiveStopDoesNotSuppressFirstSession();
        evictionClearsCoalescerAndAvoidsZeroSessionZombie();
        activeAndDiscreteLocationCrossCoalesce();
        liveHistoryEnableIsolatesPreEnableTimestampAndLabel();
        decodeHistoryRejectsDuplicateChannelAndInvertedTimestamps();
        maxOverridesConfigEncodesAndRoundTrips();
        peopleDecoyFollowsOverrideAndSubstituted();
        clipboardDecoyFollowsOverrideAndGlobalSwitchOnly();
        sharedUidIsServedTheStrongestModeOfItsPackages();
        configKeepsClipboardDecoySwitch();
        retentionShorteningAndPersistableDeltasPruneExpired();
        identifiedAppsNeverReceiveDecoyBait();
        liveOptInBeforeProfileLoadKeepsBaseline();
        pendingWipesPersistAndStayPerUser();
        clipDecoyCountryPrefersTheSimThenTheLocale();
        clipDecoyTextIsOneSourcedPlaceOrNothing();
        clipDecoyPlacesCannotLookLikeASecret();
        updateReportsAChannelUnseenBeforeIt();
        updateClaimsNoNewAccessWithoutAnEarlierRecord();
        updateReportsAChannelThatMovedToTheBackground();
        updateReportsOnlyNewlyRequestedPermissions();
        updateLogDropsWithAppUserAndRetention();
        updateCodecRoundTripsAndFailsEmpty();
        updateWritesOnlyWhatHistoryHolds();
        updateFileStaysReadableAndBounded();
        updateAfterAnUndismissedOneKeepsItsFindings();
        System.out.println("TripwireCoreTest: " + passed + " tests PASSED");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
    }

    private static void checkThrows(Runnable r, Class<? extends Throwable> expected, String msg) {
        try {
            r.run();
        } catch (Throwable t) {
            if (expected.isInstance(t)) {
                return;
            }
            throw new AssertionError("FAIL (" + msg + "): expected " + expected.getSimpleName()
                    + ", got " + t.getClass().getSimpleName() + ": " + t.getMessage(), t);
        }
        throw new AssertionError("FAIL (" + msg + "): expected " + expected.getSimpleName() + " but nothing thrown");
    }

    private static TripwireStore.ChannelCounters counted(int channel, int fg, int bg) {
        return new TripwireStore.ChannelCounters(channel, fg, bg, 0, 0, 0, 10, 20,
                SurfaceCatalog.LABEL_OBSERVED);
    }

    private static UpdateLog.Entry updateAfter(List<TripwireStore.ChannelCounters> before) {
        return UpdateLog.entry(1, 2, 100, Set.of(), Set.of(), before, before);
    }

    private static void updateWritesOnlyWhatHistoryHolds() {
        UpdateLog.Entry e = UpdateLog.entry(1, 2, 100, Set.of(), Set.of(),
                List.of(counted(0, 1, 0), counted(4, 0, 1)), List.of(counted(0, 1, 0)));
        check(e.seenFg == 1 && e.seenBg == 1 << 4, "the page compares with all of memory");
        UpdateLog.Entry read = HistoryCodec.decodeUpdates(
                HistoryCodec.encodeUpdates(Map.of("a.b", e))).get("a.b");
        check(read.seenFg == 1 && read.seenBg == 0, "the file holds only what history holds");
        UpdateLog log = new UpdateLog();
        log.put(0, "a.b", e);
        log.forgetStored(0);
        UpdateLog.Entry kept = log.get(0, "a.b");
        check(kept.seenBg == 1 << 4 && kept.storedFg == 0 && kept.storedBg == 0,
                "history off: nothing of the entry may be written later");
        check(log.snapshot(0, Map.of()).isEmpty(),
                "history off: the entry itself is never written");
        log.put(0, "c.d", e);
        UpdateLog.Entry gone = log.snapshot(0, Map.of()).get("c.d");
        check(gone.storedFg == 0 && gone.storedBg == 0,
                "a channel history no longer holds is not written");
        UpdateLog.Entry held =
                log.snapshot(0, Map.of("c.d", List.of(counted(0, 1, 0)))).get("c.d");
        check(held.storedFg == 1 && held.storedBg == 0, "one it holds is");
        passed++;
    }

    private static void updateAfterAnUndismissedOneKeepsItsFindings() {
        UpdateLog log = new UpdateLog();
        List<TripwireStore.ChannelCounters> first = List.of(counted(0, 1, 0));
        List<TripwireStore.ChannelCounters> second = List.of(counted(0, 1, 1), counted(4, 1, 0));
        Set<String> then = Set.of("a.CAMERA", "a.MIC");
        Set<String> now = Set.of("a.MIC", "a.SMS");
        log.add(0, "a.b", UpdateLog.entry(1, 2, 100, Set.of(), then, first, first), then);
        log.add(0, "a.b", UpdateLog.entry(2, 3, 200, then, now, second, second), now);
        UpdateLog.Entry e = log.get(0, "a.b");
        check(e.oldVersion == 1 && e.newVersion == 3 && e.updatedSec == 200, "both updates");
        check(e.newPermissions.equals(List.of("a.MIC", "a.SMS")),
                "what an earlier update added and the app still asks stays: " + e.newPermissions);
        check(e.seenFg == 1 && e.seenBg == 0 && e.storedFg == 1 && e.storedBg == 0,
                "compared with what was recorded before the first of them");
        UpdateLog shrunk = new UpdateLog();
        shrunk.add(0, "a.b", UpdateLog.entry(1, 2, 100, Set.of(), then, first, first), then);
        shrunk.add(0, "a.b", UpdateLog.entry(2, 3, 200, then, now, second, second), now);
        check(shrunk.snapshot(0, Map.of()).get("a.b").newPermissions.equals(List.of("a.MIC", "a.SMS")),
                "a permission the app no longer asks is not written either");
        UpdateLog off = new UpdateLog();
        off.add(0, "a.b", UpdateLog.entry(1, 2, 100, Set.of(), then, first, first), then);
        off.forgetStored(0);
        off.add(0, "a.b", UpdateLog.entry(2, 3, 200, then, now, second, second), now);
        UpdateLog.Entry written = off.snapshot(0, Map.of("a.b", second)).get("a.b");
        check(written != null, "an update after history is on again is written");
        check(written.newPermissions.equals(List.of("a.SMS")),
                "what was kept with history off is not written later: " + written.newPermissions);
        // the start of the comparison is what history holds again and the old start had, so findings survive a reboot.
        // It tells which of the held channels the old start had too
        check(written.storedFg == 1 && written.storedBg == 0, "a start is written again: " + written.storedFg);
        check(Arrays.equals(HistoryCodec.decodeUpdates(HistoryCodec.encodeUpdates(Map.of("a.b", written)))
                        .get("a.b").newChannels(second), new int[] {4}),
                "a channel finding survives a reboot after history was off");
        UpdateLog other = new UpdateLog();
        other.add(0, "a.b", UpdateLog.entry(1, 2, 100, Set.of(), then, first, first), then);
        other.forgetStored(0);
        List<TripwireStore.ChannelCounters> only = List.of(counted(4, 1, 0));
        other.add(0, "a.b", UpdateLog.entry(2, 3, 200, then, now, second, only), now);
        check(other.snapshot(0, Map.of("a.b", only)).get("a.b").storedFg == 1 << 4,
                "with none of the old channels held again, what history holds is the start");
        check(off.get(0, "a.b").newPermissions.equals(List.of("a.MIC", "a.SMS")), "the page still lists both");
        log.remove(0, "a.b");
        log.add(0, "a.b", UpdateLog.entry(2, 3, 200, then, now, second, second), now);
        check(log.get(0, "a.b").oldVersion == 2, "a dismissed update is not brought back");
        UpdateLog blank = new UpdateLog();
        blank.add(0, "a.b",
                UpdateLog.entry(1, 2, 100, Set.of(), then, List.of(), List.of()), then);
        blank.add(0, "a.b", UpdateLog.entry(2, 3, 200, then, now, first, first), now);
        check(Arrays.equals(blank.get(0, "a.b").newChannels(second), new int[] {4}),
                "with nothing before the first update, the second is compared with its own start");
        passed++;
    }

    private static void updateFileStaysReadableAndBounded() {
        Set<String> names = new HashSet<>();
        names.add("p." + "x".repeat(300));
        names.add("");
        names.add("a.MIC");
        UpdateLog.Entry e = UpdateLog.entry(1, 2, 100, Set.of(), names, List.of(), List.of());
        check(e.newPermissions.equals(List.of("a.MIC")), "a name the decoder refuses is not kept");
        Set<String> many = new HashSet<>();
        for (int i = 0; i < UpdateLog.MAX_PERMISSIONS; i++) {
            many.add("p." + i + "x".repeat(240));
        }
        Map<String, UpdateLog.Entry> big = new LinkedHashMap<>();
        for (int i = 0; i < TripwireStore.MAX_PACKAGES_PER_USER; i++) {
            big.put("a.b" + i, UpdateLog.entry(1, 2, 100, Set.of(), many, List.of(), List.of()));
        }
        byte[] raw = HistoryCodec.encodeUpdates(big);
        int read = HistoryCodec.decodeUpdates(raw).size();
        check(raw.length <= HistoryCodec.MAX_BYTES && read > 0 && read < big.size(),
                "an oversize log is cut, not thrown, and reads back: " + read);
        passed++;
    }

    private static void updateReportsAChannelUnseenBeforeIt() {
        UpdateLog.Entry e = updateAfter(List.of(counted(0, 3, 0)));
        List<TripwireStore.ChannelCounters> now = List.of(counted(0, 4, 0), counted(16, 0, 1));
        check(Arrays.equals(e.newChannels(now), new int[] {16}), "channel 16 is new");
        check(e.newBackgroundChannels(now).length == 0, "a new channel is not also a move");
        passed++;
    }

    private static void updateClaimsNoNewAccessWithoutAnEarlierRecord() {
        UpdateLog.Entry e = updateAfter(List.of());
        List<TripwireStore.ChannelCounters> now = List.of(counted(0, 1, 1));
        check(e.newChannels(now).length == 0, "nothing was observed before, so nothing is new");
        check(e.newBackgroundChannels(now).length == 0, "and nothing moved");
        passed++;
    }

    private static void updateReportsAChannelThatMovedToTheBackground() {
        UpdateLog.Entry e = updateAfter(List.of(counted(0, 2, 0), counted(1, 1, 1),
                counted(2, 0, 1)));
        List<TripwireStore.ChannelCounters> now = List.of(counted(0, 2, 1), counted(1, 1, 2),
                counted(2, 0, 3));
        check(Arrays.equals(e.newBackgroundChannels(now), new int[] {0}), "only channel 0 moved");
        check(e.newChannels(now).length == 0, "none is new");
        passed++;
    }

    private static void updateReportsOnlyNewlyRequestedPermissions() {
        UpdateLog.Entry e = UpdateLog.entry(1, 2, 100, Set.of("a.CAMERA"),
                Set.of("a.CAMERA", "a.MIC", "a.LOCATION"), List.of(), List.of());
        check(e.newPermissions.equals(List.of("a.LOCATION", "a.MIC")), "sorted new permissions");
        Set<String> flood = new HashSet<>();
        for (int i = 0; i < UpdateLog.MAX_PERMISSIONS; i++) {
            flood.add("a.p" + i);
        }
        flood.add("android.permission.CAMERA");
        UpdateLog.Entry cut =
                UpdateLog.entry(1, 2, 100, Set.of(), flood, List.of(), List.of());
        check(cut.newPermissions.contains("android.permission.CAMERA"),
                "a platform permission is not pushed out of a full list");
        check(e.oldVersion == 1 && e.newVersion == 2 && e.updatedSec == 100, "versions kept");
        passed++;
    }

    private static void updateLogDropsWithAppUserAndRetention() {
        UpdateLog log = new UpdateLog();
        log.put(0, "a.b", updateAfter(List.of()));
        log.put(0, "c.d",
                UpdateLog.entry(1, 2, 500, Set.of(), Set.of(), List.of(), List.of()));
        log.put(10, "a.b", updateAfter(List.of()));
        log.remove(0, "a.b");
        check(log.get(0, "a.b") == null && log.get(10, "a.b") != null, "one user's app removed");
        log.put(0, "a.b", updateAfter(List.of()));
        log.prune(0, 200);
        check(log.get(0, "a.b") == null && log.get(0, "c.d") != null, "older than retention");
        log.removeUser(10);
        check(log.get(10, "a.b") == null, "user removed");
        log.restore(0, Map.of("c.d", updateAfter(List.of()), "e.f", updateAfter(List.of())));
        check(log.get(0, "c.d").updatedSec == 500 && log.get(0, "e.f") != null,
                "a stored entry never replaces one made since the boot");
        passed++;
    }

    private static void updateCodecRoundTripsAndFailsEmpty() {
        Map<String, UpdateLog.Entry> in = new LinkedHashMap<>();
        List<TripwireStore.ChannelCounters> used = List.of(counted(0, 1, 0), counted(16, 0, 2));
        in.put("a.b", UpdateLog.entry(7, 8, 100, Set.of(), Set.of("a.MIC"), used, used));
        byte[] raw = HistoryCodec.encodeUpdates(in);
        UpdateLog.Entry out = HistoryCodec.decodeUpdates(raw).get("a.b");
        check(out != null && out.oldVersion == 7 && out.newVersion == 8 && out.updatedSec == 100,
                "versions round-trip");
        check(out.newPermissions.equals(List.of("a.MIC")), "permissions round-trip");
        check(out.seenFg == 1 && out.seenBg == 1 << 16, "masks round-trip");
        byte[] bad = raw.clone();
        bad[bad.length / 2] ^= 1;
        check(HistoryCodec.decodeUpdates(bad).isEmpty(), "a flipped byte reads as empty");
        check(HistoryCodec.decodeUpdates(HistoryCodec.encodeHistory(Map.of())).isEmpty(),
                "another file kind reads as empty");
        passed++;
    }

    private static void surfaceCatalogMapsAll17ChannelsAndLabelsBackgroundMicCameraInferred() {
        check(SurfaceCatalog.SURFACE_COUNT == 5, "5 surfaces");
        check(SurfaceCatalog.CHANNEL_COUNT == 17, "17 channels");
        for (int ch = 0; ch < SurfaceCatalog.CHANNEL_COUNT; ch++) {
            check(SurfaceCatalog.isValidChannel(ch), "channel valid " + ch);
            int surf = SurfaceCatalog.surfaceOf(ch);
            check(SurfaceCatalog.isValidSurface(surf), "surface valid " + surf);
        }
        check(!SurfaceCatalog.isValidChannel(-1), "-1 invalid");
        check(!SurfaceCatalog.isValidChannel(17), "17 invalid");
        check(!SurfaceCatalog.isValidSurface(-1), "surface -1 invalid");
        check(!SurfaceCatalog.isValidSurface(5), "surface 5 invalid");
        checkThrows(() -> SurfaceCatalog.surfaceOf(-1), IllegalArgumentException.class, "surfaceOf(-1)");
        checkThrows(() -> SurfaceCatalog.surfaceOf(17), IllegalArgumentException.class, "surfaceOf(17)");

        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_LOCATION) == SurfaceCatalog.SURFACE_SURROUNDINGS, "loc surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_INSTALLED_APPS) == SurfaceCatalog.SURFACE_SURROUNDINGS, "apps surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_MICROPHONE_BG) == SurfaceCatalog.SURFACE_BEHAVIOUR, "mic surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_CAMERA_BG) == SurfaceCatalog.SURFACE_BEHAVIOUR, "cam surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_ACCESSIBILITY_SCREEN) == SurfaceCatalog.SURFACE_BEHAVIOUR, "a11y surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_CONTACTS) == SurfaceCatalog.SURFACE_PEOPLE, "contacts surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_CLIPBOARD_SILENT) == SurfaceCatalog.SURFACE_SECRETS, "clip surface");
        check(SurfaceCatalog.surfaceOf(SurfaceCatalog.CHANNEL_STORAGE_BAIT_FILE) == SurfaceCatalog.SURFACE_FILES_MEDIA, "bait surface");

        check(SurfaceCatalog.labelFor(SurfaceCatalog.CHANNEL_MICROPHONE_BG, true, false) == SurfaceCatalog.LABEL_INFERRED,
                "bg mic inferred");
        check(SurfaceCatalog.labelFor(SurfaceCatalog.CHANNEL_CAMERA_BG, true, false) == SurfaceCatalog.LABEL_INFERRED,
                "bg cam inferred");
        check(SurfaceCatalog.labelFor(SurfaceCatalog.CHANNEL_MICROPHONE_BG, false, false) == SurfaceCatalog.LABEL_OBSERVED,
                "fg mic observed");
        check(SurfaceCatalog.labelFor(SurfaceCatalog.CHANNEL_CAMERA_BG, false, false) == SurfaceCatalog.LABEL_OBSERVED,
                "fg cam observed");
        check(SurfaceCatalog.labelFor(SurfaceCatalog.CHANNEL_INSTALLED_APPS, true, false) == SurfaceCatalog.LABEL_OBSERVED,
                "bg installed apps observed");
        check(SurfaceCatalog.labelFor(SurfaceCatalog.CHANNEL_STORAGE_BAIT_FILE, true, true) == SurfaceCatalog.LABEL_OBSERVED,
                "bait hit observed");
        passed++;
    }

    private static void burstCoalescesAndEvictionPreservesBaitHits() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        for (int i = 0; i < 500; i++) {
            store.record(0, "com.example.noisy", SurfaceCatalog.CHANNEL_INSTALLED_APPS,
                    false, false, false, false, t0 + (i * 60L));
        }
        TripwireStore.AppSnapshot noisy = store.snapshotApp(0, "com.example.noisy");
        check(noisy != null, "noisy present");
        check(noisy.channels.size() == 1, "one channel");
        check(noisy.channels.get(0).fgSessions == 1, "500 burst calls coalesce into 1 fg session");
        check(noisy.channels.get(0).bgSessions == 0, "0 bg sessions");

        // After >= 60 s gap, new session starts.
        store.record(0, "com.example.noisy", SurfaceCatalog.CHANNEL_INSTALLED_APPS,
                false, false, false, false, t0 + 30_000L + SessionCoalescer.SESSION_WINDOW_MS);
        noisy = store.snapshotApp(0, "com.example.noisy");
        check(noisy.channels.get(0).fgSessions == 2, "second session after 60s gap");

        // Eviction test: package 0 has a bait hit, then 1030 non-bait packages arrive.
        TripwireStore evictStore = new TripwireStore();
        evictStore.record(0, "com.example.bait0", SurfaceCatalog.CHANNEL_STORAGE_BAIT_FILE,
                true, false, true, false, t0);
        for (int i = 1; i <= TripwireStore.MAX_PACKAGES_PER_USER + 6; i++) {
            evictStore.record(0, "com.example.pkg" + i, SurfaceCatalog.CHANNEL_LOCATION,
                    false, false, false, false, t0 + (i * 1000L));
        }
        List<TripwireStore.AppSnapshot> all = evictStore.snapshotForUsers(Set.of(0));
        check(all.size() <= TripwireStore.MAX_PACKAGES_PER_USER, "capped at MAX_PACKAGES_PER_USER: " + all.size());
        check(evictStore.snapshotApp(0, "com.example.bait0") != null, "bait-hit package preserved across eviction");
        check(evictStore.snapshotApp(0, "com.example.pkg1") == null, "oldest non-bait package evicted");
        check(evictStore.recentForUsers(Set.of(0)).size() <= TripwireStore.MAX_RECENT_EVENTS,
                "recent ring bounded at MAX_RECENT_EVENTS");
        passed++;
    }

    private static void activeTransitionMergesShortRestarts() {
        SessionCoalescer c = new SessionCoalescer();
        long t0 = 1_700_000_000_000L;
        check(c.consumeActiveStart(0, "com.example.cam", SurfaceCatalog.CHANNEL_CAMERA_BG, true, t0),
                "first active start counts");
        c.onActiveTransition(0, "com.example.cam", SurfaceCatalog.CHANNEL_CAMERA_BG, false, true, t0 + 5_000L);
        check(!c.consumeActiveStart(0, "com.example.cam", SurfaceCatalog.CHANNEL_CAMERA_BG, true, t0 + 20_000L),
                "restart within 60s of finish merges");
        c.onActiveTransition(0, "com.example.cam", SurfaceCatalog.CHANNEL_CAMERA_BG, false, true, t0 + 25_000L);
        check(c.consumeActiveStart(0, "com.example.cam", SurfaceCatalog.CHANNEL_CAMERA_BG, true, t0 + 85_000L),
                "restart >= 60s after finish starts new session");
        passed++;
    }

    private static void decoyUserIgnoredAndAppSlotSeparated() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        store.record(0, "com.example.chat", SurfaceCatalog.CHANNEL_CONTACTS, false, false, false, false, t0);
        store.record(11, "com.example.chat", SurfaceCatalog.CHANNEL_CONTACTS, true, false, false, false, t0);
        store.record(11, "com.example.chat", SurfaceCatalog.CHANNEL_CLIPBOARD_SILENT, true, true, false, false, t0);

        TripwireStore.AppSnapshot u0 = store.snapshotApp(0, "com.example.chat");
        TripwireStore.AppSnapshot u11 = store.snapshotApp(11, "com.example.chat");
        check(u0 != null && u11 != null, "both user 0 and slot 11 present");
        check(u0.totalSessions == 1 && u0.bgSessions == 0, "user 0 has 1 fg session");
        check(u11.totalSessions == 2 && u11.bgSessions == 2, "slot 11 has 2 bg sessions");
        check(store.snapshotForUsers(Set.of(0)).size() == 1, "user 0 query sees only user 0");
        check(store.snapshotForUsers(Set.of(0, 11)).size() == 2, "combined query sees user 0 and slot 11");
        passed++;
    }

    private static void enablingHistorySubtractsExistingMemoryBaseline() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        for (int i = 0; i < 3; i++) {
            store.record(0, "com.example.app", SurfaceCatalog.CHANNEL_LOCATION,
                    false, false, false, true, t0 + (i * 120_000L));
        }
        check(store.persistableDeltas(0, t0 + 300_000L).isEmpty(), "history off -> nothing persistable");

        store.setHistoryEnabled(0, true, 14, t0 + 400_000L);
        check(store.persistableDeltas(0, t0 + 400_000L).isEmpty(), "just enabled -> pre-existing memory baseline excluded");

        store.record(0, "com.example.app", SurfaceCatalog.CHANNEL_LOCATION,
                false, false, false, true, t0 + 500_000L);
        store.record(0, "com.example.app", SurfaceCatalog.CHANNEL_LOCATION,
                false, false, false, true, t0 + 620_000L);
        Map<String, List<TripwireStore.ChannelCounters>> deltas = store.persistableDeltas(0, t0 + 620_000L);
        check(deltas.size() == 1 && deltas.containsKey("com.example.app"), "1 app in delta");
        TripwireStore.ChannelCounters cc = deltas.get("com.example.app").get(0);
        check(cc.fgSessions == 2 && cc.substituteSessions == 2, "exactly 2 post-enable sessions persisted, got " + cc.fgSessions);

        // Live view still shows all 5 sessions.
        TripwireStore.AppSnapshot live = store.snapshotApp(0, "com.example.app");
        check(live.totalSessions == 5, "live view keeps all 5 sessions");

        // Disabling history clears persistable deltas immediately.
        store.setHistoryEnabled(0, false, 14, t0 + 700_000L);
        check(store.persistableDeltas(0, t0 + 700_000L).isEmpty(), "history disabled -> persistable empty");
        passed++;
    }

    private static void mergeLoadedHistoryAndBaselineSubtraction() {
        TripwireStore store = new TripwireStore();
        long nowMs = 1_700_000_000_000L;
        long nowSec = nowMs / 1000L;
        // Pre-unlock touch arrived in RAM before history loaded.
        store.record(0, "com.example.pre", SurfaceCatalog.CHANNEL_WIFI_SCAN, true, false, false, false, nowMs - 5_000L);

        // Persisted history has 1 recent entry (2 days old) and 1 expired entry (20 days old, retention = 7 days).
        Map<String, List<TripwireStore.ChannelCounters>> loaded = new LinkedHashMap<>();
        loaded.put("com.example.pre", List.of(new TripwireStore.ChannelCounters(
                SurfaceCatalog.CHANNEL_WIFI_SCAN, 1, 4, 0, 0, 0,
                nowSec - 2 * 86400L, nowSec - 2 * 86400L, SurfaceCatalog.LABEL_OBSERVED)));
        loaded.put("com.example.old", List.of(new TripwireStore.ChannelCounters(
                SurfaceCatalog.CHANNEL_BLUETOOTH_SCAN, 3, 0, 0, 0, 0,
                nowSec - 20 * 86400L, nowSec - 20 * 86400L, SurfaceCatalog.LABEL_OBSERVED)));

        store.restoreHistoryEnabledOnUnlock(0, 7, nowMs);
        store.mergePersistedHistory(0, loaded, nowMs);

        TripwireStore.AppSnapshot merged = store.snapshotApp(0, "com.example.pre");
        check(merged != null, "merged app present");
        TripwireStore.ChannelCounters cc = merged.channels.get(0);
        check(cc.fgSessions == 1 && cc.bgSessions == 5, "persisted (1 fg, 4 bg) + pre-unlock (1 bg) merged");
        check(store.snapshotApp(0, "com.example.old") == null, "expired history pruned");

        // Unlock restoration preserves pre-unlock BFU touches as well as merged persisted history (TW-03).
        Map<String, List<TripwireStore.ChannelCounters>> persisted = store.persistableDeltas(0, nowMs);
        check(persisted.containsKey("com.example.pre"), "merged history stays persistable");
        TripwireStore.ChannelCounters pcc = persisted.get("com.example.pre").get(0);
        check(pcc.fgSessions == 1 && pcc.bgSessions == 5,
                "unlock restore must keep pre-unlock BFU touch in persistable deltas, got bg=" + pcc.bgSessions);
        check(!persisted.containsKey("com.example.old"), "expired not re-persisted");
        passed++;
    }

    private static void codecRoundTripAndCorruptRecovery() {
        Map<String, List<TripwireStore.ChannelCounters>> hist = new LinkedHashMap<>();
        hist.put("com.example.a", List.of(
                new TripwireStore.ChannelCounters(SurfaceCatalog.CHANNEL_LOCATION, 4, 2, 1, 0, 3, 1000L, 2000L,
                        SurfaceCatalog.LABEL_OBSERVED),
                new TripwireStore.ChannelCounters(SurfaceCatalog.CHANNEL_CAMERA_BG, 0, 1, 0, 0, 0, 1500L, 1600L,
                        SurfaceCatalog.LABEL_INFERRED)));
        byte[] encoded = HistoryCodec.encodeHistory(hist);
        Map<String, List<TripwireStore.ChannelCounters>> decoded = HistoryCodec.decodeHistory(encoded);
        check(decoded.equals(hist), "history round-trip matches");

        // Flip CRC, truncate, null -> all return empty without throwing.
        byte[] badCrc = encoded.clone();
        badCrc[badCrc.length - 1] = (byte) (badCrc[badCrc.length - 1] ^ 0x01);
        check(HistoryCodec.decodeHistory(badCrc).isEmpty(), "bad crc -> empty");
        byte[] trunc = new byte[encoded.length - 5];
        System.arraycopy(encoded, 0, trunc, 0, trunc.length);
        check(HistoryCodec.decodeHistory(trunc).isEmpty(), "truncated -> empty");
        check(HistoryCodec.decodeHistory(null).isEmpty(), "null -> empty");

        // Re-sign CRC-32C so magic, version, trailing-byte, and oversize guards are exercised directly.
        byte[] badMagic = resign(encoded, 0, (byte) (encoded[0] ^ 0xFF));
        check(HistoryCodec.decodeHistory(badMagic).isEmpty(), "crc-valid bad magic -> empty");
        byte[] badVer = resign(encoded, 4, (byte) (encoded[4] ^ 0x01));
        check(HistoryCodec.decodeHistory(badVer).isEmpty(), "crc-valid bad version -> empty");
        byte[] trailingHist = appendAndSign(encoded, (byte) 0x7F);
        check(HistoryCodec.decodeHistory(trailingHist).isEmpty(), "crc-valid trailing byte -> empty");
        // Build a CRC-signed frame exceeding MAX_BYTES (2 MiB) and verify verifyFrame rejects it directly.
        byte[] oversizeCfg = buildOversizeSignedFrame();
        check(oversizeCfg.length > HistoryCodec.MAX_BYTES, "oversize test frame > MAX_BYTES");
        check(HistoryCodec.verifyFrame(oversizeCfg, HistoryCodec.CONFIG_MAGIC) == null,
                "verifyFrame must reject frame > MAX_BYTES");
        check(HistoryCodec.decodeConfig(oversizeCfg).equals(DecoyPolicy.DEFAULT), "crc-valid oversize -> DEFAULT");

        // Config round-trip & corrupt recovery (including CRC-valid trailing byte).
        DecoyPolicy cfg = DecoyPolicy.DEFAULT
                .withHistory(true, 30)
                .withDefaultBait(false)
                .withAppOverride(0, "com.example.a", SurfaceCatalog.SURFACE_PEOPLE, DecoyPolicy.DECOY_SUBSTITUTE)
                .withAppOverride(11, "com.example.a", SurfaceCatalog.SURFACE_SECRETS, DecoyPolicy.DECOY_BAIT);
        byte[] cfgBytes = HistoryCodec.encodeConfig(cfg);
        DecoyPolicy cfgDecoded = HistoryCodec.decodeConfig(cfgBytes);
        check(cfgDecoded.equals(cfg), "config round-trip matches");
        byte[] badCfg = cfgBytes.clone();
        badCfg[badCfg.length - 1] = (byte) (badCfg[badCfg.length - 1] ^ 0x55);
        check(HistoryCodec.decodeConfig(badCfg).equals(DecoyPolicy.DEFAULT), "corrupt config -> DEFAULT");
        byte[] trailingCfg = appendAndSign(cfgBytes, (byte) 0x01);
        check(HistoryCodec.decodeConfig(trailingCfg).equals(DecoyPolicy.DEFAULT), "crc-valid trailing cfg -> DEFAULT");
        passed++;
    }

    private static byte[] resign(byte[] frame, int index, byte newVal) {
        byte[] copy = frame.clone();
        copy[index] = newVal;
        writeCrc(copy);
        return copy;
    }

    private static byte[] appendAndSign(byte[] frame, byte extra) {
        int payloadLen = frame.length - 4;
        byte[] out = new byte[payloadLen + 1 + 4];
        System.arraycopy(frame, 0, out, 0, payloadLen);
        out[payloadLen] = extra;
        writeCrc(out);
        return out;
    }

    private static byte[] buildOversizeSignedFrame() {
        byte[] out = new byte[HistoryCodec.MAX_BYTES + 16];
        out[0] = (byte) (HistoryCodec.CONFIG_MAGIC >>> 24);
        out[1] = (byte) (HistoryCodec.CONFIG_MAGIC >>> 16);
        out[2] = (byte) (HistoryCodec.CONFIG_MAGIC >>> 8);
        out[3] = (byte) HistoryCodec.CONFIG_MAGIC;
        out[4] = (byte) HistoryCodec.VERSION;
        writeCrc(out);
        return out;
    }

    private static void writeCrc(byte[] frame) {
        int payloadLen = frame.length - 4;
        CRC32C crc = new CRC32C();
        crc.update(frame, 0, payloadLen);
        int v = (int) crc.getValue();
        frame[payloadLen] = (byte) (v >>> 24);
        frame[payloadLen + 1] = (byte) (v >>> 16);
        frame[payloadLen + 2] = (byte) (v >>> 8);
        frame[payloadLen + 3] = (byte) v;
    }

    private static void removePackagePurgesOnlyTargetUser() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        store.record(0, "com.example.chat", SurfaceCatalog.CHANNEL_LOCATION, false, false, false, false, t0);
        store.record(11, "com.example.chat", SurfaceCatalog.CHANNEL_LOCATION, false, false, false, false, t0);
        store.clearApp(11, "com.example.chat");
        check(store.snapshotApp(11, "com.example.chat") == null, "user 11 purged");
        check(store.snapshotApp(0, "com.example.chat") != null, "user 0 untouched");
        check(store.recentForUsers(Set.of(11)).isEmpty(), "user 11 recent events purged");
        check(store.recentForUsers(Set.of(0)).size() == 1, "user 0 recent event kept");
        passed++;
    }

    private static void decoySeedIsDeterministicAndIsolatedAcrossUserAndPackage() {
        long salt = 0x123456789ABCDEF0L;
        long s1 = DecoyPolicy.seedFor(salt, 0, "com.example.a");
        long s2 = DecoyPolicy.seedFor(salt, 0, "com.example.a");
        long sSlot = DecoyPolicy.seedFor(salt, 11, "com.example.a");
        long sOther = DecoyPolicy.seedFor(salt, 0, "com.example.b");
        long sSalt = DecoyPolicy.seedFor(salt ^ 1L, 0, "com.example.a");
        check(s1 == s2, "seed deterministic");
        check(s1 != sSlot, "seed isolated per userId");
        check(s1 != sOther, "seed isolated per package");
        check(s1 != sSalt, "seed depends on device salt");
        passed++;
    }

    private static void decoyPolicyValidationAndBounds() {
        check(!DecoyPolicy.DEFAULT.historyEnabled(), "history off by default");
        check(DecoyPolicy.DEFAULT.defaultBaitEnabled(), "invisible bait on by default");
        check(DecoyPolicy.DEFAULT.retentionDays() == 7, "default retention 7 days");
        checkThrows(() -> DecoyPolicy.DEFAULT.withHistory(true, 0), IllegalArgumentException.class, "days 0");
        checkThrows(() -> DecoyPolicy.DEFAULT.withHistory(true, 91), IllegalArgumentException.class, "days 91");
        checkThrows(() -> DecoyPolicy.DEFAULT.withAppOverride(-1, "com.a.b", 0, 1),
                IllegalArgumentException.class, "negative userId");
        checkThrows(() -> DecoyPolicy.DEFAULT.withAppOverride(0, "invalid", 0, 1),
                IllegalArgumentException.class, "single segment pkg");
        checkThrows(() -> DecoyPolicy.DEFAULT.withAppOverride(0, "com.a.b", 5, 1),
                IllegalArgumentException.class, "invalid surface");
        checkThrows(() -> DecoyPolicy.DEFAULT.withAppOverride(0, "com.a.b", 0, 3),
                IllegalArgumentException.class, "invalid mode");

        DecoyPolicy withOv = DecoyPolicy.DEFAULT
                .withAppOverride(0, "com.a.b", SurfaceCatalog.SURFACE_PEOPLE, DecoyPolicy.DECOY_SUBSTITUTE);
        check(withOv.modeFor(0, "com.a.b", SurfaceCatalog.SURFACE_PEOPLE) == DecoyPolicy.DECOY_SUBSTITUTE,
                "override returned");
        check(withOv.modeFor(0, "com.a.b", SurfaceCatalog.SURFACE_FILES_MEDIA) == DecoyPolicy.DECOY_BAIT,
                "files_media defaults to bait when defaultBaitEnabled");
        check(withOv.withDefaultBait(false).modeFor(0, "com.a.b", SurfaceCatalog.SURFACE_FILES_MEDIA)
                == DecoyPolicy.DECOY_OFF, "files_media off when defaultBait disabled");
        check(withOv.withoutApp(0, "com.a.b").modeFor(0, "com.a.b", SurfaceCatalog.SURFACE_PEOPLE)
                == DecoyPolicy.DECOY_OFF, "withoutApp clears overrides");
        passed++;
    }

    private static void activeStopClearsAcrossFgBgTransition() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        // Start recording mic in foreground, transition to background before stopping, then start in foreground >60s later.
        store.recordActiveStart(0, "com.example.rec", SurfaceCatalog.CHANNEL_MICROPHONE_BG, false, false, t0);
        store.recordActiveStop(0, "com.example.rec", SurfaceCatalog.CHANNEL_MICROPHONE_BG, true, t0 + 10_000L);
        store.recordActiveStart(0, "com.example.rec", SurfaceCatalog.CHANNEL_MICROPHONE_BG, false, false, t0 + 80_000L);
        TripwireStore.AppSnapshot snap = store.snapshotApp(0, "com.example.rec");
        check(snap != null && snap.totalSessions == 2, "fg->bg->stop must not leave fg active stuck");
        passed++;
    }

    private static void strayActiveStopDoesNotSuppressFirstSession() {
        SessionCoalescer c = new SessionCoalescer();
        long t0 = 1_700_000_000_000L;
        // Stray stop with no prior active start must not suppress the first real start within 60 s (TW-09).
        c.onActiveTransition(0, "com.example.mic", SurfaceCatalog.CHANNEL_MICROPHONE_BG, false, false, t0);
        check(c.consumeActiveStart(0, "com.example.mic", SurfaceCatalog.CHANNEL_MICROPHONE_BG, false, t0 + 5_000L),
                "first active start after stray stop must count");
        passed++;
    }

    private static void evictionClearsCoalescerAndAvoidsZeroSessionZombie() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        // Fill store to MAX_PACKAGES_PER_USER with com.example.p0 strictly oldest (2 s earlier in epoch seconds).
        store.record(0, "com.example.p0", SurfaceCatalog.CHANNEL_LOCATION,
                false, false, false, false, t0);
        for (int i = 1; i < TripwireStore.MAX_PACKAGES_PER_USER; i++) {
            store.record(0, "com.example.p" + i, SurfaceCatalog.CHANNEL_LOCATION,
                    false, false, false, false, t0 + 2_000L);
        }
        // Trigger eviction of com.example.p0.
        store.record(0, "com.example.extra", SurfaceCatalog.CHANNEL_LOCATION,
                false, false, false, false, t0 + 5_000L);
        check(store.snapshotApp(0, "com.example.p0") == null, "p0 evicted");
        // p0 touches same channel within 60 s of its original touch: must start a fresh session, never a 0-session zombie (TW-09).
        store.record(0, "com.example.p0", SurfaceCatalog.CHANNEL_LOCATION,
                false, false, false, false, t0 + 10_000L);
        TripwireStore.AppSnapshot revived = store.snapshotApp(0, "com.example.p0");
        check(revived != null && revived.totalSessions == 1,
                "revived package after eviction must have 1 session, not 0-session zombie");
        passed++;
    }

    private static void activeAndDiscreteLocationCrossCoalesce() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        // Active listener start (OP_MONITOR_LOCATION) followed by fix delivery (OP_FINE_LOCATION) must be 1 session (TW-08).
        store.recordActiveStart(0, "com.example.maps", SurfaceCatalog.CHANNEL_LOCATION, false, false, t0);
        store.record(0, "com.example.maps", SurfaceCatalog.CHANNEL_LOCATION, false, false, false, false, t0 + 5_000L);
        store.recordActiveStop(0, "com.example.maps", SurfaceCatalog.CHANNEL_LOCATION, false, t0 + 10_000L);
        store.record(0, "com.example.maps", SurfaceCatalog.CHANNEL_LOCATION, false, false, false, false, t0 + 20_000L);
        TripwireStore.AppSnapshot snap = store.snapshotApp(0, "com.example.maps");
        check(snap != null && snap.totalSessions == 1,
                "active start + discrete fix within quiet window must coalesce into 1 session, got "
                        + (snap == null ? -1 : snap.totalSessions));
        // After >= 60 s quiet, a new active start begins session 2.
        store.recordActiveStart(0, "com.example.maps", SurfaceCatalog.CHANNEL_LOCATION, false, false, t0 + 90_000L);
        snap = store.snapshotApp(0, "com.example.maps");
        check(snap.totalSessions == 2, "session 2 after 60 s quiet");
        // Discrete call followed shortly by active start also coalesces.
        store.record(0, "com.example.nav", SurfaceCatalog.CHANNEL_LOCATION, true, false, false, false, t0);
        store.recordActiveStart(0, "com.example.nav", SurfaceCatalog.CHANNEL_LOCATION, true, false, t0 + 10_000L);
        check(store.snapshotApp(0, "com.example.nav").totalSessions == 1,
                "discrete then active within 60 s must coalesce into 1 session");
        passed++;
    }

    private static void liveHistoryEnableIsolatesPreEnableTimestampAndLabel() {
        TripwireStore store = new TripwireStore();
        long t0 = 1_700_000_000_000L;
        // Pre-opt-in background mic session sets firstSeen = t0/1000 and LABEL_INFERRED.
        store.recordActiveStart(0, "com.example.voice", SurfaceCatalog.CHANNEL_MICROPHONE_BG, true, false, t0);
        store.recordActiveStop(0, "com.example.voice", SurfaceCatalog.CHANNEL_MICROPHONE_BG, true, t0 + 5_000L);
        // Live opt-in at t0 + 200 s.
        long enableMs = t0 + 200_000L;
        store.setHistoryEnabled(0, true, 7, enableMs);
        // Post-opt-in foreground mic session at t0 + 300 s (OBSERVED, not INFERRED).
        long postMs = t0 + 300_000L;
        store.recordActiveStart(0, "com.example.voice", SurfaceCatalog.CHANNEL_MICROPHONE_BG, false, false, postMs);
        Map<String, List<TripwireStore.ChannelCounters>> deltas = store.persistableDeltas(0, postMs);
        TripwireStore.ChannelCounters cc = deltas.get("com.example.voice").get(0);
        check(cc.fgSessions == 1 && cc.bgSessions == 0, "only post-enable fg session persisted");
        check(cc.firstSeenSec == postMs / 1000L,
                "persisted firstSeenSec must not leak pre-opt-in timestamp: got " + cc.firstSeenSec);
        check(cc.label == SurfaceCatalog.LABEL_OBSERVED,
                "persisted label must not leak pre-opt-in LABEL_INFERRED: got " + cc.label);
        passed++;
    }

    private static void decodeHistoryRejectsDuplicateChannelAndInvertedTimestamps() {
        // Build a CRC-valid history frame with duplicate channel 0 (TW-09).
        byte[] dupFrame = buildRawHistoryFrame("com.example.dup", new long[][] {
                {0, 1, 0, 0, 0, 0, 1000L, 2000L, 0},
                {0, 2, 0, 0, 0, 0, 1500L, 2500L, 0},
        });
        check(HistoryCodec.decodeHistory(dupFrame).isEmpty(), "duplicate channel in history must be rejected");
        // Build a CRC-valid history frame with firstSeenSec > lastSeenSec (TW-09).
        byte[] invFrame = buildRawHistoryFrame("com.example.inv", new long[][] {
                {0, 1, 0, 0, 0, 0, 3000L, 2000L, 0},
        });
        check(HistoryCodec.decodeHistory(invFrame).isEmpty(), "firstSeenSec > lastSeenSec must be rejected");
        passed++;
    }

    private static byte[] buildRawHistoryFrame(String pkg, long[][] rows) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream dos = new java.io.DataOutputStream(baos);
            dos.writeInt(HistoryCodec.HISTORY_MAGIC);
            dos.writeByte(HistoryCodec.VERSION);
            dos.writeInt(1);
            byte[] utf8 = pkg.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            dos.writeShort(utf8.length);
            dos.write(utf8);
            dos.writeInt(rows.length);
            for (long[] r : rows) {
                dos.writeInt((int) r[0]);
                dos.writeInt((int) r[1]);
                dos.writeInt((int) r[2]);
                dos.writeInt((int) r[3]);
                dos.writeInt((int) r[4]);
                dos.writeInt((int) r[5]);
                dos.writeLong(r[6]);
                dos.writeLong(r[7]);
                dos.writeByte((int) r[8]);
            }
            dos.flush();
            byte[] payload = baos.toByteArray();
            byte[] out = new byte[payload.length + 4];
            System.arraycopy(payload, 0, out, 0, payload.length);
            writeCrc(out);
            return out;
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private static int served(DecoyPolicy p, int surface, boolean substituted) {
        return p.modeFor(0, "com.a.b", surface, false, substituted);
    }

    private static void peopleDecoyFollowsOverrideAndSubstituted() {
        int people = SurfaceCatalog.SURFACE_PEOPLE;
        DecoyPolicy p = DecoyPolicy.DEFAULT;
        check(served(p, people, false) == DecoyPolicy.DECOY_OFF, "people off by default");
        check(served(p, people, true) == DecoyPolicy.DECOY_SUBSTITUTE, "people served to a Substituted app");
        check(served(p.withAppOverride(0, "com.a.b", people, DecoyPolicy.DECOY_SUBSTITUTE), people, false)
                == DecoyPolicy.DECOY_SUBSTITUTE, "people served by override");
        check(served(p.withAppOverride(0, "com.a.b", people, DecoyPolicy.DECOY_OFF), people, true)
                == DecoyPolicy.DECOY_OFF, "an override off wins over Substituted");
        check(served(p.withAppOverride(0, "com.a.b", people, DecoyPolicy.DECOY_BAIT), people, false)
                == DecoyPolicy.DECOY_OFF, "there is no bait for people");
        check(served(p, SurfaceCatalog.SURFACE_SURROUNDINGS, true) == DecoyPolicy.DECOY_OFF,
                "Substituted turns on no other surface");
        passed++;
    }

    private static void sharedUidIsServedTheStrongestModeOfItsPackages() {
        int people = SurfaceCatalog.SURFACE_PEOPLE;
        String[] uid = {"com.a.b", "com.a.c"};
        DecoyPolicy p = DecoyPolicy.DEFAULT.withAppOverride(0, "com.a.c", people, DecoyPolicy.DECOY_SUBSTITUTE);
        check(p.modeForUid(0, uid, people, false, false) == DecoyPolicy.DECOY_SUBSTITUTE,
                "an override on the second package of a uid serves the uid");
        check(p.modeForUid(0, new String[] {"com.a.c", "com.a.b"}, people, false, false)
                == DecoyPolicy.DECOY_SUBSTITUTE, "the order of the packages does not matter");
        check(DecoyPolicy.DEFAULT.modeForUid(0, uid, people, false, false) == DecoyPolicy.DECOY_OFF,
                "no override and not Substituted stays off");
        check(DecoyPolicy.DEFAULT.modeForUid(0, new String[0], people, false, true) == DecoyPolicy.DECOY_OFF,
                "a uid without packages is served nothing");
        check(p.modeForUid(0, new String[] {"android", "com.a.c"}, people, false, false)
                == DecoyPolicy.DECOY_SUBSTITUTE, "a name that is not a package name does not end the decision");
        passed++;
    }

    private static void clipboardDecoyFollowsOverrideAndGlobalSwitchOnly() {
        int secrets = SurfaceCatalog.SURFACE_SECRETS;
        DecoyPolicy p = DecoyPolicy.DEFAULT;
        check(!p.clipboardDecoyGlobal(), "clipboard decoy off by default");
        check(served(p, secrets, true) == DecoyPolicy.DECOY_OFF, "clipboard does not follow Substituted");
        DecoyPolicy on = p.withClipboardDecoyGlobal(true);
        check(served(on, secrets, false) == DecoyPolicy.DECOY_SUBSTITUTE, "global switch serves");
        check(served(on.withAppOverride(0, "com.a.b", secrets, DecoyPolicy.DECOY_OFF), secrets, false)
                == DecoyPolicy.DECOY_OFF, "an override off wins over the global switch");
        check(served(p.withAppOverride(0, "com.a.b", secrets, DecoyPolicy.DECOY_SUBSTITUTE), secrets, false)
                == DecoyPolicy.DECOY_SUBSTITUTE, "clipboard served by override");
        check(served(on, SurfaceCatalog.SURFACE_PEOPLE, false) == DecoyPolicy.DECOY_OFF,
                "the clipboard switch serves no people");
        check(on.withHistory(true, 7).withDefaultBait(false).withoutApp(0, "com.a.b").withoutUser(10)
                .withAppOverride(0, "com.a.b", secrets, DecoyPolicy.DECOY_OFF).clipboardDecoyGlobal(),
                "every copy keeps the switch");
        check(!on.equals(p) && !on.withClipboardDecoyGlobal(false).clipboardDecoyGlobal(), "switch is part of equality");
        passed++;
    }

    private static void configKeepsClipboardDecoySwitch() {
        DecoyPolicy on = DecoyPolicy.DEFAULT.withClipboardDecoyGlobal(true);
        byte[] flagged = HistoryCodec.encodeConfig(on);
        check(HistoryCodec.decodeConfig(flagged).equals(on), "switch survives a round trip");
        // a config written before the switch existed: the same frame without the last payload byte
        DecoyPolicy before = DecoyPolicy.DEFAULT.withHistory(true, 7);
        byte[] now = HistoryCodec.encodeConfig(before);
        byte[] old = new byte[now.length - 1];
        System.arraycopy(now, 0, old, 0, now.length - 5);
        writeCrc(old);
        check(HistoryCodec.decodeConfig(old).equals(before), "a config without the switch keeps its settings, switch off");
        // on top of settings that differ from DEFAULT, so that accepting the value would show
        byte[] bad = HistoryCodec.encodeConfig(before.withClipboardDecoyGlobal(true));
        bad[bad.length - 5] = 2;
        writeCrc(bad);
        check(HistoryCodec.decodeConfig(bad).equals(DecoyPolicy.DEFAULT), "unknown flag value resets");
        passed++;
    }

    private static void clipDecoyCountryPrefersTheSimThenTheLocale() {
        check(ClipDecoy.country("nl", "US").equals("NL"), "the SIM country wins over the locale");
        check(ClipDecoy.country("", "nl").equals("NL"), "no SIM: the locale");
        check(ClipDecoy.country(null, "NL").equals("NL"), "no property: the locale");
        check(ClipDecoy.country(",de", "NL").equals("DE"), "an empty first SIM entry is skipped");
        check(ClipDecoy.country("nl,de", "US").equals("NL"), "the first SIM entry counts");
        check(ClipDecoy.country(" ", "").isEmpty() && ClipDecoy.country(null, null).isEmpty(), "nothing known is empty");
        passed++;
    }

    private static void clipDecoyTextIsOneSourcedPlaceOrNothing() {
        List<String> places = List.of(ClipDecoyPlaces.of("NL"));
        check(places.size() > 100, "the Netherlands has more than 100 places, has " + places.size());
        Set<String> seen = new java.util.HashSet<>();
        for (long seed = -300; seed < 300; seed++) {
            String text = ClipDecoy.text("NL", seed);
            check(text != null && places.contains(text), "seed " + seed + " gives a sourced place");
            check(text.equals(ClipDecoy.text("NL", seed)), "the same seed gives the same place");
            seen.add(text);
        }
        check(seen.size() > 100, "different seeds give different places, " + seen.size());
        check(ClipDecoy.text("NL", Long.MIN_VALUE) != null && ClipDecoy.text("NL", Long.MAX_VALUE) != null,
                "the extreme seeds give a place");
        check(ClipDecoy.text("GB", 1) == null && ClipDecoy.text("XX", 1) == null && ClipDecoy.text("", 1) == null
                && ClipDecoy.text(null, 1) == null && ClipDecoy.text("nl", 1) == null,
                "a country without places gives nothing");
        passed++;
    }

    private static void clipDecoyPlacesCannotLookLikeASecret() {
        for (String name : ClipDecoyPlaces.of("NL")) {
            check(name.matches("[\\p{L} ',.()-]{2,60}") && !name.isBlank(), "a plain place name: " + name);
        }
        passed++;
    }

    private static void maxOverridesConfigEncodesAndRoundTrips() {
        DecoyPolicy p = DecoyPolicy.DEFAULT;
        String pad = "a".repeat(235);
        for (int i = 0; i < DecoyPolicy.MAX_OVERRIDES; i++) {
            p = p.withAppOverride(0, "com.example.p" + i + "." + pad, 0, DecoyPolicy.DECOY_BAIT);
        }
        byte[] encoded = HistoryCodec.encodeConfig(p);
        check(HistoryCodec.decodeConfig(encoded).equals(p), "full MAX_OVERRIDES config must encode and round-trip");
        passed++;
    }

    private static void retentionShorteningAndPersistableDeltasPruneExpired() {
        TripwireStore store = new TripwireStore();
        long dayMs = 86_400_000L;
        long nowMs = 1_700_000_000_000L;
        // History enabled at 30 days; merge a 10-day-old app and a 1-day-old app.
        store.restoreHistoryEnabledOnUnlock(0, 30, nowMs);
        Map<String, List<TripwireStore.ChannelCounters>> loaded = new LinkedHashMap<>();
        long nowSec = nowMs / 1000L;
        loaded.put("com.example.ten", List.of(new TripwireStore.ChannelCounters(
                SurfaceCatalog.CHANNEL_CONTACTS, 2, 0, 0, 0, 0,
                nowSec - 10 * 86400L, nowSec - 10 * 86400L, SurfaceCatalog.LABEL_OBSERVED)));
        loaded.put("com.example.one", List.of(new TripwireStore.ChannelCounters(
                SurfaceCatalog.CHANNEL_CONTACTS, 1, 0, 0, 0, 0,
                nowSec - 86400L, nowSec - 86400L, SurfaceCatalog.LABEL_OBSERVED)));
        store.mergePersistedHistory(0, loaded, nowMs);
        check(store.persistableDeltas(0, nowMs).size() == 2, "both within 30d window");

        // Shortening retention to 7 days immediately prunes the 10-day-old app from RAM and deltas (TW-03).
        store.setHistoryEnabled(0, true, 7, nowMs);
        check(store.snapshotApp(0, "com.example.ten") == null, "10-day-old app pruned on retention shrink");
        check(store.snapshotApp(0, "com.example.one") != null, "1-day-old app kept");
        check(store.persistableDeltas(0, nowMs).size() == 1, "only 1-day-old app remains persistable");

        // Advancing clock by 8 days makes the 1-day-old app expire inside persistableDeltas(0, futureMs) (TW-03).
        check(store.persistableDeltas(0, nowMs + 8 * dayMs).isEmpty(),
                "persistableDeltas must enforce retentionDays against nowMs");
        passed++;
    }

    private static void liveOptInBeforeProfileLoadKeepsBaseline() {
        TripwireStore store = new TripwireStore();
        long nowMs = 1_700_000_000_000L;
        // A slot records while history is off, the owner opts in, and only then is the slot loaded (TW-03).
        store.record(10, "com.example.slot", SurfaceCatalog.CHANNEL_CONTACTS, false, false, false, false, nowMs);
        store.setHistoryEnabled(10, true, 7, nowMs);
        store.restoreHistoryEnabledOnUnlock(10, 7, nowMs);
        check(store.persistableDeltas(10, nowMs).isEmpty(), "pre-opt-in counts of an unloaded profile stay off disk");
        passed++;
    }

    private static void pendingWipesPersistAndStayPerUser() {
        try {
            File dir = Files.createTempDirectory("tripwire-wipes").toFile();
            PendingWipes wipes = new PendingWipes(dir);
            wipes.markDismissed(10, "com.example.seen");
            check(new PendingWipes(dir).dismissedApps(10).equals(Set.of("com.example.seen"))
                    && new PendingWipes(dir).markedApps(10).isEmpty()
                    && new PendingWipes(dir).dismissedApps(1).isEmpty(),
                    "a dismiss survives a reboot and clears no history");
            wipes.done(10);
            check(wipes.dismissedApps(10).isEmpty(), "done drops the dismiss marks");
            wipes.markDismissed(10, "com.example.seen");
            wipes.markUser(10);
            check(wipes.dismissedApps(10).isEmpty(), "history off or clear all drops the package names of dismisses");
            wipes.markApp(10, "com.example.cleared");
            wipes.markApp(1, "com.example.other");
            wipes.markUser(10);
            check(wipes.markedApps(10).isEmpty(), "history off or clear all drops the package names of clears");
            check(wipes.markedApps(1).equals(Set.of("com.example.other")), "and keeps those of another user");
            wipes.done(1);
            wipes.done(10);
            wipes.markUser(1);
            wipes.markApp(1, "com.example.one");
            wipes.markDismissed(1, "com.example.one");
            check(wipes.markedApps(1).isEmpty() && wipes.dismissedApps(1).isEmpty(),
                    "a user marked for a wipe takes no package name again");
            wipes.markApp(10, "com.example.ten");
            // A new instance reads the same files: the marks survive a reboot (TW-03).
            PendingWipes reread = new PendingWipes(dir);
            check(reread.isUserMarked(1) && !reread.isUserMarked(10), "user mark is per user");
            check(reread.markedApps(1).isEmpty(), "user 1 must not see user 10's app");
            check(reread.markedApps(10).equals(Set.of("com.example.ten")), "app mark kept for user 10");
            boolean rejected = false;
            try {
                reread.markApp(1, "../config.v1");
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            check(rejected, "a mark never names a path");
            rejected = false;
            try {
                reread.markDismissed(1, "../config.v1");
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            check(rejected, "a dismiss mark never names a path");
            reread.done(1);
            check(!reread.isUserMarked(1) && reread.markedApps(1).isEmpty(), "done drops user 1's marks");
            check(reread.markedApps(10).size() == 1, "done leaves user 10's marks");
            reread.done(10);
            check(dir.delete(), "no marker left behind");
        } catch (IOException e) {
            throw new AssertionError("FAIL: " + e);
        }
        passed++;
    }

    private static void identifiedAppsNeverReceiveDecoyBait() {
        DecoyPolicy p = DecoyPolicy.DEFAULT
                .withAppOverride(0, "com.example.bank", SurfaceCatalog.SURFACE_FILES_MEDIA, DecoyPolicy.DECOY_BAIT)
                .withAppOverride(0, "com.example.bank", SurfaceCatalog.SURFACE_PEOPLE, DecoyPolicy.DECOY_SUBSTITUTE);
        // Non-identified app gets default DECOY_BAIT on FILES_MEDIA.
        check(p.modeFor(0, "com.example.regular", SurfaceCatalog.SURFACE_FILES_MEDIA, false) == DecoyPolicy.DECOY_BAIT,
                "non-identified app receives default bait");
        // Identified app never gets DECOY_BAIT (neither default nor stale override, TW-06).
        check(p.modeFor(0, "com.example.regular", SurfaceCatalog.SURFACE_FILES_MEDIA, true) == DecoyPolicy.DECOY_OFF,
                "identified app must not receive default bait");
        check(p.modeFor(0, "com.example.bank", SurfaceCatalog.SURFACE_FILES_MEDIA, true) == DecoyPolicy.DECOY_OFF,
                "identified app must not receive DECOY_BAIT from override");
        // Non-bait explicit override still respects explicit mode.
        check(p.modeFor(0, "com.example.bank", SurfaceCatalog.SURFACE_PEOPLE, true) == DecoyPolicy.DECOY_SUBSTITUTE,
                "explicit substitute override unaffected");
        passed++;
    }
}
