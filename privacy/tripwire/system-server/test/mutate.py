#!/usr/bin/env python3
"""Mutation check for the Tripwire pure core: every mutant must make a test fail.
Usage: mutate.py [FILE.java ...]"""
import concurrent.futures
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent

MUTANTS = [
    # UpdateLog
    ("UpdateLog.java", "claims new access with no earlier record",
     "if (before == 0) {", "if (before < 0) {"),
    ("UpdateLog.java", "a background-only channel of before counts as new",
     "return channels(mask(now, true) | mask(now, false), ~before);",
     "return channels(mask(now, true) | mask(now, false), ~seenFg);"),
    ("UpdateLog.java", "moved to background ignores the earlier background use",
     "seenFg & ~seenBg);", "seenFg);"),
    ("UpdateLog.java", "old permissions reported as new",
     "added.removeAll(oldPermissions);", ""),
    ("UpdateLog.java", "retention does not prune",
     "e.updatedSec < oldestSec", "e.updatedSec < 0"),
    ("UpdateLog.java", "user removal keeps entries",
     "mByUser.remove(userId);", ""),
    ("UpdateLog.java", "app removal keeps the entry",
     "apps.remove(packageName);", ""),
    ("UpdateLog.java", "a name the decoder refuses is kept",
     "|| name.getBytes(StandardCharsets.UTF_8).length > MAX_PERMISSION_BYTES);", ");"),
    ("UpdateLog.java", "history off keeps the stored masks",
     "e.newPermissions, e.seenFg, e.seenBg, 0, 0, false));",
     "e.newPermissions, e.seenFg, e.seenBg, e.storedFg, e.storedBg, false));"),
    ("UpdateLog.java", "a full list cuts platform permissions",
     'kept.sort(Comparator.comparing((String name) -> !name.startsWith("android.")));', ""),
    ("UpdateLog.java", "an empty first baseline hides later channels",
     "(old.seenFg | old.seenBg) == 0 ? next : old;", "false ? next : old;"),
    ("UpdateLog.java", "a pruned channel is written again",
     "e.storedFg & mask(kept, true), e.storedBg & mask(kept, false), true));",
     "e.storedFg, e.storedBg, true));"),
    ("UpdateLog.java", "a second update replaces the first",
     "if (old == null) {", "if (true) {"),
    ("UpdateLog.java", "a permission the app dropped stays listed",
     "added.retainAll(requested);", ""),
    ("UpdateLog.java", "a merged entry writes what history off added",
     "stored.addAll(next.storedPermissions);", "stored.addAll(added);"),
    ("UpdateLog.java", "a dropped permission stays in the file",
     "stored.retainAll(requested);", ""),
    ("UpdateLog.java", "a forgotten start stays empty",
     "if (from == old && (storedFg | storedBg) == 0) {", "if (false) {"),
    ("UpdateLog.java", "the new start replaces the old one",
     "storedFg = next.storedFg & old.seenFg;", "storedFg = next.storedFg;"),
    ("UpdateLog.java", "no old channel held leaves no start",
     "if ((storedFg | storedBg) == 0) {", "if (false) {"),
    ("UpdateLog.java", "history off before history on blocks the write",
     "next.persistable, capped(stored)", "old.persistable && next.persistable, capped(stored)"),
    ("UpdateLog.java", "the file takes the permissions of memory",
     "e.storedPermissions, e.seenFg", "e.newPermissions, e.seenFg"),
    ("UpdateLog.java", "history off leaves the entry writable",
     "if (e.persistable) {", "if (true) {"),
    ("UpdateLog.java", "the file takes the masks of memory",
     "mask(before, false), mask(persisted, true), mask(persisted, false), true);",
     "mask(before, false), mask(before, true), mask(before, false), true);"),
    ("HistoryCodec.java", "an oversize update log is not cut",
     "if (body.size() + one.length + UPDATE_FRAME_BYTES > MAX_BYTES) {",
     "if (false) {"),
    ("UpdateLog.java", "a stored entry replaces a newer one",
     "if (get(userId, e.getKey()) == null) {", "if (true) {"),

    # SurfaceCatalog
    ("SurfaceCatalog.java", "accepts channel 17",
     "return channel >= 0 && channel < CHANNEL_COUNT;",
     "return channel >= 0 && channel <= CHANNEL_COUNT;"),
    ("SurfaceCatalog.java", "accepts surface 5",
     "return surface >= 0 && surface < SURFACE_COUNT;",
     "return surface >= 0 && surface <= SURFACE_COUNT;"),
    ("SurfaceCatalog.java", "bg mic labeled OBSERVED instead of INFERRED",
     "if (isBackground && (channel == CHANNEL_MICROPHONE_BG || channel == CHANNEL_CAMERA_BG))",
     "if (isBackground && channel == CHANNEL_CAMERA_BG)"),
    ("SurfaceCatalog.java", "bg cam labeled OBSERVED instead of INFERRED",
     "if (isBackground && (channel == CHANNEL_MICROPHONE_BG || channel == CHANNEL_CAMERA_BG))",
     "if (isBackground && channel == CHANNEL_MICROPHONE_BG)"),
    ("SurfaceCatalog.java", "fg mic labeled INFERRED",
     "if (isBackground && (channel == CHANNEL_MICROPHONE_BG || channel == CHANNEL_CAMERA_BG))",
     "if (channel == CHANNEL_MICROPHONE_BG || channel == CHANNEL_CAMERA_BG)"),
    ("SurfaceCatalog.java", "validPackage accepts single-segment name",
     "return !segStart && segments >= 2;",
     "return !segStart && segments >= 1;"),

    # SessionCoalescer
    ("SessionCoalescer.java", "coalescer window off-by-one fails to start new session at 60s",
     "|| (nowMs - prev) >= SESSION_WINDOW_MS;",
     "|| (nowMs - prev) > SESSION_WINDOW_MS + 1000;"),
    ("SessionCoalescer.java", "coalescer counts every burst call as a new session",
     "boolean isNew = prev == null || nowMs < prev || (nowMs - prev) >= SESSION_WINDOW_MS;",
     "boolean isNew = true;"),
    ("SessionCoalescer.java", "active restart within 60s erroneously starts new session",
     "boolean isNew = !recentDiscrete && (st.lastFinishMs < 0L || nowMs < st.lastFinishMs\n                || (nowMs - st.lastFinishMs) >= SESSION_WINDOW_MS);",
     "boolean isNew = true;"),
    ("SessionCoalescer.java", "active restart after 60s erroneously merges",
     "boolean isNew = !recentDiscrete && (st.lastFinishMs < 0L || nowMs < st.lastFinishMs\n                || (nowMs - st.lastFinishMs) >= SESSION_WINDOW_MS);",
     "boolean isNew = false;"),
    ("SessionCoalescer.java", "stray active stop suppresses first real start",
     "if (st != null && st.active) {\n                st.active = false;\n                st.lastFinishMs = nowMs;\n            }",
     "if (st == null) { st = new ActiveState(); mActiveStates.put(key, st); }\n            st.active = false; st.lastFinishMs = nowMs;"),
    ("SessionCoalescer.java", "discrete event fails to cross-coalesce with active session",
     "if (act != null && (act.active || (act.lastFinishMs >= 0L\n                    && nowMs >= act.lastFinishMs && (nowMs - act.lastFinishMs) < SESSION_WINDOW_MS))) {",
     "if (false) {"),
    ("SessionCoalescer.java", "active start fails to cross-coalesce with recent discrete session",
     "return !recentDiscrete;",
     "return true;"),

    # TripwireStore
    ("TripwireStore.java", "eviction ignores MAX_PACKAGES_PER_USER cap",
     "if (u.apps.size() >= MAX_PACKAGES_PER_USER) {\n                evictOne(userId, u);",
     "if (false) {\n                evictOne(userId, u);"),
    ("TripwireStore.java", "eviction drops bait-hit app instead of oldest non-bait app",
     "String victim = victimNoBait != null ? victimNoBait : victimAny;",
     "String victim = victimAny;"),
    ("TripwireStore.java", "eviction forgets to clear coalescer for evicted app",
     "mCoalescer.clearApp(userId, victim);",
     "// omitted"),
    ("TripwireStore.java", "recent event ring ignores MAX_RECENT_EVENTS cap",
     "if (u.recent.size() >= MAX_RECENT_EVENTS) {",
     "if (false) {"),
    ("TripwireStore.java", "enabling history leaks pre-enable memory baseline to disk",
     "u.baseline = snapshotBaseline(u);",
     "u.baseline.clear();"),
    ("TripwireStore.java", "persistableDeltas leaks pre-enable firstSeenSec",
     "long first = live.persistFirstSeenSec >= 0L ? live.persistFirstSeenSec : live.firstSeenSec;",
     "long first = live.firstSeenSec;"),
    ("TripwireStore.java", "persistableDeltas leaks pre-enable label",
     "first, last, live.persistLabel));",
     "first, last, live.label));"),
    ("TripwireStore.java", "ChannelCounters accepts firstSeenSec > lastSeenSec",
     "|| firstSeenSec < 0L || lastSeenSec < 0L || firstSeenSec > lastSeenSec) {",
     "|| firstSeenSec < 0L || lastSeenSec < 0L) {"),
    ("TripwireStore.java", "unlock restore wrongly subtracts pre-unlock BFU baseline",
     "u.baseline.clear();\n        for (AppRecord r : u.apps.values()) {",
     "u.baseline = snapshotBaseline(u);\n        for (AppRecord r : u.apps.values()) {"),
    ("TripwireStore.java", "shortening retention fails to prune expired entries",
     "} else {\n            pruneExpired(userId, u, nowMs);\n        }",
     "} else {\n            // omitted\n        }"),
    ("TripwireStore.java", "persistableDeltas returns data when history is off",
     "if (u == null || !u.historyEnabled) {",
     "if (u == null) {"),
    ("TripwireStore.java", "persistableDeltas ignores retention cutoff",
     "if (last < cutoffSec) {\n                        continue;\n                    }",
     "if (false) {\n                        continue;\n                    }"),
    ("TripwireStore.java", "mergePersistedHistory keeps expired entries",
     "if (cc != null && cc.lastSeenSec >= cutoffSec) {",
     "if (cc != null) {"),
    ("TripwireStore.java", "clearApp skips recent event purge",
     "if (it.next().packageName.equals(packageName)) {",
     "if (false) {"),

    ("TripwireStore.java", "unlock restore drops the baseline of a live opt-in",
     "if (u.historyEnabled) {\n            // The owner opted in",
     "if (false) {\n            // The owner opted in"),

    # PendingWipes
    ("PendingWipes.java", "app marks leak between users sharing a digit prefix",
     "return marked(name(userId) + \"-\");",
     "return marked(name(userId));"),
    ("PendingWipes.java", "app mark accepts a path",
     "if (!SurfaceCatalog.validPackage(packageName)) {\n            throw new IllegalArgumentException(\"invalid package name\");\n        }\n        // the whole",
     "if (false) {\n            throw new IllegalArgumentException(\"invalid package name\");\n        }\n        // the whole"),
    ("PendingWipes.java", "dismiss mark accepts a path",
     "if (!SurfaceCatalog.validPackage(packageName)) {\n            throw new IllegalArgumentException(\"invalid package name\");\n        }\n        if (isUserMarked(userId)) {",
     "if (false) {\n            throw new IllegalArgumentException(\"invalid package name\");\n        }\n        if (isUserMarked(userId)) {"),
    ("PendingWipes.java", "app mark written for a wiped user",
     "if (isUserMarked(userId)) {\n            return;\n        }\n        new File(mDir, name(userId)",
     "if (false) {\n            return;\n        }\n        new File(mDir, name(userId)"),
    ("PendingWipes.java", "dismiss mark written for a wiped user",
     "if (isUserMarked(userId)) {\n            return;\n        }\n        new File(mDir, dismissed(userId)",
     "if (false) {\n            return;\n        }\n        new File(mDir, dismissed(userId)"),
    ("PendingWipes.java", "done keeps the dismiss marks",
     "new File(mDir, dismissed(userId) + app).delete();",
     "// omitted"),
    ("PendingWipes.java", "dismiss marks of another user are read",
     "return \"seen-\" + name(userId).substring(PREFIX.length()) + \"-\";",
     "return \"seen-\" + name(userId).substring(PREFIX.length());"),
    ("PendingWipes.java", "done keeps the user mark",
     "new File(mDir, name(userId)).delete();",
     "// omitted"),
    ("PendingWipes.java", "done keeps the app marks",
     "new File(mDir, name(userId) + \"-\" + app).delete();",
     "// omitted"),
    ("PendingWipes.java", "user mark never written",
     "new File(mDir, name(userId)).createNewFile();",
     "// omitted"),

    # DecoyPolicy
    ("DecoyPolicy.java", "default history enabled instead of memory-only",
     "new DecoyPolicy(false, DEFAULT_RETENTION_DAYS, true, Collections.emptyMap(), false);",
     "new DecoyPolicy(true, DEFAULT_RETENTION_DAYS, true, Collections.emptyMap(), false);"),
    ("DecoyPolicy.java", "default bait disabled instead of enabled",
     "new DecoyPolicy(false, DEFAULT_RETENTION_DAYS, true, Collections.emptyMap(), false);",
     "new DecoyPolicy(false, DEFAULT_RETENTION_DAYS, false, Collections.emptyMap(), false);"),
    ("DecoyPolicy.java", "clipboard decoy on by default",
     "new DecoyPolicy(false, DEFAULT_RETENTION_DAYS, true, Collections.emptyMap(), false);",
     "new DecoyPolicy(false, DEFAULT_RETENTION_DAYS, true, Collections.emptyMap(), true);"),
    ("DecoyPolicy.java", "People ignores Substituted",
     "? isSubstituted : mClipboardDecoyGlobal;",
     "? false : mClipboardDecoyGlobal;"),
    ("DecoyPolicy.java", "clipboard follows Substituted",
     "? isSubstituted : mClipboardDecoyGlobal;",
     "? isSubstituted : (isSubstituted || mClipboardDecoyGlobal);"),
    ("DecoyPolicy.java", "an override off does not win",
     "boolean on = explicit != null ? explicit == DECOY_SUBSTITUTE : unset;",
     "boolean on = unset || (explicit != null && explicit == DECOY_SUBSTITUTE);"),
    ("DecoyPolicy.java", "equality ignores the clipboard switch",
     "&& mClipboardDecoyGlobal == other.mClipboardDecoyGlobal;",
     ";"),
    ("HistoryCodec.java", "encodeConfig drops the clipboard switch",
     "dos.writeByte(safe.clipboardDecoyGlobal() ? 1 : 0);",
     "dos.writeByte(0);"),
    ("HistoryCodec.java", "decodeConfig accepts an unknown switch value",
     "if (clipByte != 0 && clipByte != 1) {",
     "if (false) {"),
    ("HistoryCodec.java", "decodeConfig rejects a config without the switch",
     "int clipByte = bais.available() == 0 ? 0 : dis.readUnsignedByte();",
     "int clipByte = dis.readUnsignedByte();"),
    ("DecoyPolicy.java", "retentionDays accepts 0",
     "if (retentionDays < MIN_RETENTION_DAYS || retentionDays > MAX_RETENTION_DAYS)",
     "if (retentionDays < 0 || retentionDays > MAX_RETENTION_DAYS)"),
    ("DecoyPolicy.java", "retentionDays accepts 91",
     "if (retentionDays < MIN_RETENTION_DAYS || retentionDays > MAX_RETENTION_DAYS)",
     "if (retentionDays < MIN_RETENTION_DAYS || retentionDays > MAX_RETENTION_DAYS + 1)"),
    ("DecoyPolicy.java", "modeFor ignores defaultBaitEnabled for FILES_MEDIA",
     "if (!isIdentified && mDefaultBaitEnabled && surface == SurfaceCatalog.SURFACE_FILES_MEDIA)",
     "if (false && surface == SurfaceCatalog.SURFACE_FILES_MEDIA)"),
    ("DecoyPolicy.java", "modeFor gives default DECOY_BAIT to Identified app",
     "if (!isIdentified && mDefaultBaitEnabled && surface == SurfaceCatalog.SURFACE_FILES_MEDIA)",
     "if (mDefaultBaitEnabled && surface == SurfaceCatalog.SURFACE_FILES_MEDIA)"),
    ("DecoyPolicy.java", "modeFor gives explicit DECOY_BAIT override to Identified app",
     "return (isIdentified && explicit == DECOY_BAIT) ? DECOY_OFF : explicit;",
     "return explicit;"),
    ("DecoyPolicy.java", "modeForUid takes the last package instead of the strongest mode",
     "mode = Math.max(mode, modeFor(userId, packageName, surface, isIdentified, isSubstituted));",
     "mode = modeFor(userId, packageName, surface, isIdentified, isSubstituted);"),
    ("DecoyPolicy.java", "seedFor ignores userId",
     "bb.putInt(userId);",
     "bb.putInt(0);"),
    ("DecoyPolicy.java", "seedFor ignores deviceSalt",
     "bb.putLong(deviceSalt);",
     "bb.putLong(0L);"),

    # HistoryCodec
    ("HistoryCodec.java", "verifyFrame skips CRC check",
     "if ((int) crc.getValue() != expectedCrc) {",
     "if (false) {"),
    ("HistoryCodec.java", "verifyFrame skips magic check",
     "if (magic != expectedMagic) {",
     "if (false) {"),
    ("HistoryCodec.java", "verifyFrame skips version check",
     "if (version != VERSION) {",
     "if (false) {"),
    ("HistoryCodec.java", "verifyFrame accepts oversize frame",
     "if (raw == null || raw.length < 9 || raw.length > MAX_BYTES)",
     "if (raw == null || raw.length < 9)"),
    ("HistoryCodec.java", "decodeHistory accepts duplicate channel id",
     "if (!SurfaceCatalog.isValidChannel(ch) || (seenChannelMask & (1 << ch)) != 0)",
     "if (!SurfaceCatalog.isValidChannel(ch))"),

    ("HistoryCodec.java", "decodeHistory ignores trailing bytes",
     "if (bais.available() != 0) {\n                return Collections.emptyMap();",
     "if (false) {\n                return Collections.emptyMap();"),
    ("HistoryCodec.java", "decodeConfig ignores trailing bytes",
     "if (bais.available() != 0) {\n                return DecoyPolicy.DEFAULT;",
     "if (false) {\n                return DecoyPolicy.DEFAULT;"),

    # ClipDecoy, ClipDecoyPlaces
    ("ClipDecoy.java", "SIM country ignored",
     "if (simCountries != null) {", "if (false) {"),
    ("ClipDecoy.java", "blank SIM entry taken as the country",
     "if (!sim.isBlank()) {", "if (true) {"),
    ("ClipDecoy.java", "SIM country not upper-cased",
     "return sim.trim().toUpperCase(Locale.ROOT);", "return sim.trim();"),
    ("ClipDecoy.java", "locale country not upper-cased",
     "localeCountry.trim().toUpperCase(Locale.ROOT)", "localeCountry.trim()"),
    ("ClipDecoy.java", "unknown locale not empty",
     "return localeCountry == null ? \"\" :", "return localeCountry == null ? \"NL\" :"),
    ("ClipDecoy.java", "negative seed gives a negative index",
     "(int) Math.floorMod(seed, (long) places.length)", "(int) (seed % places.length)"),
    ("ClipDecoy.java", "always the first place",
     "places[(int) Math.floorMod(seed, (long) places.length)]", "places[0]"),
    ("ClipDecoy.java", "a country without places is not refused",
     "return places == null || places.length == 0 ? null :", "return places.length == 0 ? null :"),
    ("ClipDecoyPlaces.java", "every country gets the Netherlands",
     "return \"NL\".equals(country) ? NL : null;", "return NL;"),
]


def main():
    wanted = set(sys.argv[1:])
    mutants = [m for m in MUTANTS if not wanted or m[0] in wanted]
    src_dir = ROOT / "src" / "com" / "android" / "server" / "tripwire"
    test_dir = ROOT / "test"

    survived = []
    with tempfile.TemporaryDirectory(prefix="tripwire-mut-") as td:
        base = pathlib.Path(td)
        shutil.copytree(src_dir, base / "src")
        shutil.copytree(test_dir, base / "test")
        # Compile baseline once so each mutant recompiles only the one mutated file.
        base_out = base / "base_out"
        base_out.mkdir()
        base_srcs = [str(p) for p in sorted((base / "src").glob("*.java"))]
        base_tests = [str(p) for p in sorted((base / "test").glob("*.java"))]
        bp = subprocess.run(["javac", "--release", "17", "-d", str(base_out)] + base_srcs + base_tests,
                            capture_output=True, text=True, timeout=30)
        if bp.returncode != 0:
            print("ERROR baseline compile failed:\n" + bp.stderr)
            sys.exit(2)

        def run_one(item):
            idx, (fname, desc, old, new) = item
            work = base / f"m{idx}"
            work.mkdir()
            src_copy = work / fname
            text = (base / "src" / fname).read_text(encoding="utf-8")
            count = text.count(old)
            if count != 1:
                return ("error", idx, fname, f"{desc}: expected 1 match, found {count}")
            src_copy.write_text(text.replace(old, new, 1), encoding="utf-8")
            out = work / "out"
            out.mkdir()
            cp = subprocess.run(["javac", "--release", "17", "-cp", str(base_out), "-d", str(out), str(src_copy)],
                                capture_output=True, text=True, timeout=20)
            if cp.returncode != 0:
                return ("killed", idx, fname, desc)
            try:
                rp = subprocess.run(["java", "-ea", f"-Djava.io.tmpdir={out}", "-cp", f"{out}:{base_out}",
                                     "com.android.server.tripwire.TripwireCoreTest"],
                                    capture_output=True, text=True, timeout=15)
            except subprocess.TimeoutExpired:
                return ("killed", idx, fname, desc)
            if rp.returncode == 0:
                return ("survived", idx, fname, desc)
            return ("killed", idx, fname, desc)

        workers = min(8, os.cpu_count() or 4)
        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
            for status, idx, fname, desc in ex.map(run_one, enumerate(mutants, 1)):
                if status == "error":
                    print(f"ERROR mutant #{idx} ({fname}): {desc}", flush=True)
                    sys.exit(2)
                if status == "survived":
                    survived.append((idx, fname, desc))
                    print(f"SURVIVED #{idx} ({fname}): {desc}", flush=True)

    total = len(mutants)
    killed = total - len(survived)
    print(f"Tripwire core mutation check: {killed}/{total} mutants killed")
    if survived:
        sys.exit(1)


if __name__ == "__main__":
    main()
