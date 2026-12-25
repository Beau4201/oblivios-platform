#!/usr/bin/env python3
"""Mutation check for the App Profiles pure core: every mutant must make a test fail.
Usage: mutate.py [FILE.java ...]"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
TEST_CLASSES = ("AppProfilesStoreTest", "AppProfilesControllerTest")

MUTANTS = [
    # AppProfilesStore: validation bounds
    ("AppProfilesStore.java", "accepts slotUserId 0 in SlotRecord",
     "if (slotUserId <= 0) {\n                throw new IllegalArgumentException(\"slotUserId must be positive: \" + slotUserId);\n            }\n            if (createdAtEpochMs < 0) {\n                throw new IllegalArgumentException(\"createdAtEpochMs must be non-negative\");\n            }\n            this.slotUserId",
     "if (slotUserId < 0) {\n                throw new IllegalArgumentException(\"slotUserId must be positive: \" + slotUserId);\n            }\n            if (createdAtEpochMs < 0) {\n                throw new IllegalArgumentException(\"createdAtEpochMs must be non-negative\");\n            }\n            this.slotUserId"),
    ("AppProfilesStore.java", "accepts negative SlotRecord createdAtEpochMs",
     "if (createdAtEpochMs < 0) {\n                throw new IllegalArgumentException(\"createdAtEpochMs must be non-negative\");\n            }\n            this.slotUserId",
     "if (false) {\n                throw new IllegalArgumentException(\"createdAtEpochMs must be non-negative\");\n            }\n            this.slotUserId"),
    ("AppProfilesStore.java", "accepts zero profileId",
     "if (profileId == 0L) {", "if (false) {"),
    ("AppProfilesStore.java", "accepts invalid packageName in AppProfileRecord",
     "if (!validPackage(packageName)) {\n                throw new IllegalArgumentException(\"invalid packageName: \" + packageName);",
     "if (false) {\n                throw new IllegalArgumentException(\"invalid packageName: \" + packageName);"),
    ("AppProfilesStore.java", "accepts badgeColor < 0",
     "if (badgeColor < 0 || badgeColor > MAX_BADGE_COLOR)", "if (badgeColor > MAX_BADGE_COLOR)"),
    ("AppProfilesStore.java", "accepts badgeColor > MAX_BADGE_COLOR",
     "if (badgeColor < 0 || badgeColor > MAX_BADGE_COLOR)", "if (badgeColor < 0)"),
    ("AppProfilesStore.java", "rejects MAX_BADGE_COLOR",
     "if (badgeColor < 0 || badgeColor > MAX_BADGE_COLOR)", "if (badgeColor < 0 || badgeColor >= MAX_BADGE_COLOR)"),
    ("AppProfilesStore.java", "accepts badgeIcon < 0",
     "if (badgeIcon < 0 || badgeIcon > MAX_BADGE_ICON)", "if (badgeIcon > MAX_BADGE_ICON)"),
    ("AppProfilesStore.java", "accepts badgeIcon > MAX_BADGE_ICON",
     "if (badgeIcon < 0 || badgeIcon > MAX_BADGE_ICON)", "if (badgeIcon < 0)"),
    ("AppProfilesStore.java", "rejects MAX_BADGE_ICON",
     "if (badgeIcon < 0 || badgeIcon > MAX_BADGE_ICON)", "if (badgeIcon < 0 || badgeIcon >= MAX_BADGE_ICON)"),
    ("AppProfilesStore.java", "sanitizeLabel skips stripAllWhitespace",
     "String trimmed = stripAllWhitespace(raw);", "String trimmed = raw;"),
    ("AppProfilesStore.java", "sanitizeLabel skips leading Unicode SpaceChar strip",
     "int cp = s.codePointAt(start);\n            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp))",
     "int cp = s.codePointAt(start);\n            if (!Character.isWhitespace(cp))"),
    ("AppProfilesStore.java", "sanitizeLabel skips trailing Unicode SpaceChar strip",
     "int cp = s.codePointBefore(end);\n            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp))",
     "int cp = s.codePointBefore(end);\n            if (!Character.isWhitespace(cp))"),
    ("AppProfilesStore.java", "sanitizeLabel allows 25 code points",
     "if (codePoints > MAX_LABEL_CHARS)", "if (codePoints > MAX_LABEL_CHARS + 1)"),
    ("AppProfilesStore.java", "sanitizeLabel rejects 24 code points",
     "if (codePoints > MAX_LABEL_CHARS)", "if (codePoints >= MAX_LABEL_CHARS)"),
    ("AppProfilesStore.java", "sanitizeLabel skips ISO control check",
     "if (Character.isISOControl(cp)\n                    || type == Character.LINE_SEPARATOR",
     "if (false\n                    || type == Character.LINE_SEPARATOR"),
    ("AppProfilesStore.java", "sanitizeLabel allows line separator 0x2028",
     "|| type == Character.LINE_SEPARATOR", "|| false"),
    ("AppProfilesStore.java", "sanitizeLabel allows paragraph separator 0x2029",
     "|| type == Character.PARAGRAPH_SEPARATOR", "|| false"),
    ("AppProfilesStore.java", "sanitizeLabel allows format/Bidi characters",
     "|| type == Character.FORMAT", "|| false"),
    ("AppProfilesStore.java", "sanitizeLabel allows unpaired surrogates",
     "|| type == Character.SURROGATE", "|| false"),
    ("AppProfilesStore.java", "validPackage allows 256 chars",
     "&& pkg.length() <= MAX_PACKAGE_CHARS", "&& pkg.length() <= MAX_PACKAGE_CHARS + 1"),
    ("AppProfilesStore.java", "validPackage rejects 255 chars",
     "&& pkg.length() <= MAX_PACKAGE_CHARS", "&& pkg.length() < MAX_PACKAGE_CHARS"),
    # Store mutation invariants
    ("AppProfilesStore.java", "withSlot skips MAX_SLOTS check",
     "if (!slots.containsKey(slot.slotUserId) && slots.size() >= MAX_SLOTS)", "if (false)"),
    ("AppProfilesStore.java", "withSlot blocks updating existing slot at MAX_SLOTS",
     "if (!slots.containsKey(slot.slotUserId) && slots.size() >= MAX_SLOTS)", "if (slots.size() >= MAX_SLOTS)"),
    ("AppProfilesStore.java", "withoutSlot allows removing non-empty slot",
     "if (rec.slotUserId == slotUserId) {\n                throw new IllegalStateException(\"slot still has profiles: \" + slotUserId);",
     "if (false) {\n                throw new IllegalStateException(\"slot still has profiles: \" + slotUserId);"),
    ("AppProfilesStore.java", "withProfile skips unknown slot check",
     "if (!slots.containsKey(rec.slotUserId)) {", "if (false) {"),
    ("AppProfilesStore.java", "withProfile skips duplicate profileId check",
     "if (profiles.containsKey(rec.profileId)) {", "if (false) {"),
    ("AppProfilesStore.java", "withProfile skips duplicate (pkg, slot) check",
     "if (existing.slotUserId == rec.slotUserId) {", "if (false) {"),
    ("AppProfilesStore.java", "withProfile skips duplicate label check",
     "if (labelKey(existing.label).equals(key)) {", "if (false) {"),
    ("AppProfilesStore.java", "labelKey becomes case-sensitive",
     "return label.toLowerCase(Locale.ROOT);", "return label;"),
    ("AppProfilesStore.java", "withUpdatedMetadata skips sibling duplicate check",
     "&& labelKey(existing.label).equals(key)) {", "&& false) {"),
    ("AppProfilesStore.java", "withUpdatedMetadata rejects self label unchanged",
     "if (existing.profileId != profileId", "if (true"),
    # Codec integrity
    ("AppProfilesStore.java", "withProfile skips MAX_PROFILES check",
     "if (profiles.size() >= MAX_PROFILES)", "if (false)"),
    # Equivalent DoS fast-reject guards not listed: MAX_ENCODED_BYTES (262144) is strictly above
    # the mathematical max valid store size (121 + 512 * 377 = 193145 B), so both encode()'s cap
    # and decode()'s upfront length guard are also enforced by the per-field bounds + trailing-byte check.
    ("AppProfilesStore.java", "decode skips CRC verification",
     "if ((int) crc.getValue() != expectedCrc)", "if (false)"),
    ("AppProfilesStore.java", "decode skips magic verification",
     "if (magic != MAGIC)", "if (false)"),
    ("AppProfilesStore.java", "decode skips version verification",
     "if (version != VERSION)", "if (false)"),
    # Equivalent mutants not listed: slotCount > MAX_SLOTS and profileCount > MAX_PROFILES in decode()
    # are fast-reject DoS guards before reading; withSlot() and withProfile() enforce the same bounds.
    ("AppProfilesStore.java", "decode accepts invalid gmsByte",
     "if (gmsByte != 0 && gmsByte != 1)", "if (false)"),
    ("AppProfilesStore.java", "decode ignores trailing bytes",
     "if (bais.available() != 0)", "if (false)"),
    # Reconcile
    ("AppProfilesStore.java", "reconcile drops existing slot createdAt",
     "long createdAt = prev != null ? prev.createdAtEpochMs : safeNow;", "long createdAt = safeNow;"),
    ("AppProfilesStore.java", "reconcile ignores live gmsEnabled update",
     "new SlotRecord(slotId, e.getValue(), createdAt)", "new SlotRecord(slotId, prev != null && prev.gmsEnabled, createdAt)"),
    ("AppProfilesStore.java", "reconcile fails to prune uninstalled packages",
     "if (pkgs != null && !pkgs.contains(rec.packageName)) {", "if (pkgs == null) {"),
    # AP-REV-18
    ("AppProfilesStore.java", "reconcile drops the profiles of a slot that could not be listed",
     "if (pkgs != null && !pkgs.contains(rec.packageName)) {", "if (pkgs == null || !pkgs.contains(rec.packageName)) {"),
    ("AppProfilesStore.java", "reconcile starts fallback numbering at 1",
     "for (int n = 2; ; n++) {", "for (int n = 1; ; n++) {"),
    ("AppProfilesStore.java", "nextUniqueId accepts zero id",
     "if (candidate != 0L && !usedIds.contains(candidate))", "if (!usedIds.contains(candidate))"),
    # SlotAllocator
    ("SlotAllocator.java", "pickSlot ignores wantsGms separation",
     "if (slot.gmsEnabled == wantsGms && store.profileFor(packageName, slot.slotUserId) == null)",
     "if (store.profileFor(packageName, slot.slotUserId) == null)"),
    ("SlotAllocator.java", "pickSlot reuses slot already containing package",
     "if (slot.gmsEnabled == wantsGms && store.profileFor(packageName, slot.slotUserId) == null)",
     "if (slot.gmsEnabled == wantsGms)"),
    ("SlotAllocator.java", "pickSlot skips MAX_SLOTS full check",
     "if (store.slotCount() >= AppProfilesStore.MAX_SLOTS)", "if (false)"),
    ("SlotAllocator.java", "pickSlot allows MAX_SLOTS + 1",
     "if (store.slotCount() >= AppProfilesStore.MAX_SLOTS)", "if (store.slotCount() > AppProfilesStore.MAX_SLOTS)"),
    ("SlotAllocator.java", "pickSlot skips validPackage check",
     "if (!AppProfilesStore.validPackage(packageName))", "if (false)"),
    # AppProfilesController
    ("AppProfilesController.java", "enforceSystemUser allows non-zero caller",
     "if (callingUserId != 0)", "if (false)"),
    ("AppProfilesController.java", "createProfile skips installed-in-user-0 check",
     "if (!mPorts.isInstalledInUser0(packageName))", "if (false)"),
    ("AppProfilesController.java", "createProfile allows platform-signed package",
     "if (mPorts.isPlatformSigned(packageName))", "if (false)"),
    ("AppProfilesController.java", "createProfile skips early duplicate label check",
     "if (existing.label.toLowerCase(Locale.ROOT).equals(labelLower))", "if (false)"),
    ("AppProfilesController.java", "createProfile skips GMS user-0 check",
     "if (wantsGms && !mPorts.isGmsInstalledInUser0())", "if (false)"),
    ("AppProfilesController.java", "createProfile skips rollback on start failure",
     "if (!mPorts.startAndUnlockSlotUser(slotUserId)) {\n                mPorts.stopAndRemoveSlotUser(slotUserId);",
     "if (!mPorts.startAndUnlockSlotUser(slotUserId)) {"),
    ("AppProfilesController.java", "createProfile skips rollback on GMS install failure",
     "if (wantsGms && !mPorts.installGmsInSlot(slotUserId)) {\n                mPorts.stopAndRemoveSlotUser(slotUserId);",
     "if (wantsGms && !mPorts.installGmsInSlot(slotUserId)) {"),
    ("AppProfilesController.java", "createProfile skips rollback on package install failure",
     "if (createdSlot) {\n                mPorts.stopAndRemoveSlotUser(slotUserId);\n            }",
     "if (false) {\n                mPorts.stopAndRemoveSlotUser(slotUserId);\n            }"),
    ("AppProfilesController.java", "createProfile removes reused slot on package install failure",
     "if (createdSlot) {\n                mPorts.stopAndRemoveSlotUser(slotUserId);\n            }",
     "if (true) {\n                mPorts.stopAndRemoveSlotUser(slotUserId);\n            }"),
    ("AppProfilesController.java", "createProfile skips storage policy default",
     "mPorts.applyInitialStoragePolicy(packageName, slotUserId, sharedFiles);", ""),
    ("AppProfilesController.java", "createProfile skips contacts policy default",
     "mPorts.applyInitialContactsPolicy(packageName, slotUserId);", ""),
    ("AppProfilesController.java", "createProfile skips compartments policy default",
     "mPorts.applyInitialCompartmentsPolicy(packageName, slotUserId, compartmentsProfile);", ""),
    ("AppProfilesController.java", "deleteProfile skips compartments cleanup",
     "        mPorts.removeCompartmentsPolicy(rec.packageName, rec.slotUserId);\n\n        AppProfilesStore next = mStore.withoutProfile(profileId);",
     "        AppProfilesStore next = mStore.withoutProfile(profileId);"),
    ("AppProfilesController.java", "onPackageRemovedFromSlot skips compartments cleanup",
     "        mPorts.removeCompartmentsPolicy(rec.packageName, rec.slotUserId);\n        AppProfilesStore next = mStore.withoutProfile(rec.profileId);",
     "        AppProfilesStore next = mStore.withoutProfile(rec.profileId);"),
    ("AppProfilesController.java", "createProfile allows system or GMS package",
     "if (mPorts.isSystemOrGmsPackage(packageName))", "if (false)"),
    ("AppProfilesController.java", "createProfile skips upfront MAX_PROFILES check",
     "if (mStore.profileCount() >= AppProfilesStore.MAX_PROFILES)", "if (false)"),
    ("AppProfilesController.java", "createProfile skips starting reused slot",
     "if (!mPorts.startAndUnlockSlotUser(slotUserId)) {\n                throw new ServiceException(ERROR_SLOT_CREATE_FAILED,\n                        \"Failed to start reused APP_SLOT user \" + slotUserId);\n            }",
     ""),
    ("AppProfilesController.java", "createProfile skips rollback on post-install failure",
     "rollbackInstalledProfile(packageName, slotUserId, createdSlot);", ""),
    ("AppProfilesController.java", "createProfile uses slotCount+1 instead of monotonic slot number",
     "int slotNumber = mNextSlotNumber++;", "int slotNumber = mStore.slotCount() + 1;"),
    ("AppProfilesController.java", "deleteProfile ignores uninstall failure",
     "if (!uninstallOwn(rec.packageName, rec.slotUserId))", "if (false)"),
    ("AppProfilesController.java", "deleteProfile fails to remove empty slot",
     "if (next.profilesInSlot(rec.slotUserId).isEmpty()\n                && mPorts.stopAndRemoveSlotUser(rec.slotUserId))", "if (false)"),
    ("AppProfilesController.java", "deleteProfile removes non-empty slot",
     "if (next.profilesInSlot(rec.slotUserId).isEmpty()\n                && mPorts.stopAndRemoveSlotUser(rec.slotUserId))",
     "if (mPorts.stopAndRemoveSlotUser(rec.slotUserId))"),
    ("AppProfilesController.java", "deleteProfile drops slot when stopAndRemoveSlotUser fails",
     "if (next.profilesInSlot(rec.slotUserId).isEmpty()\n                && mPorts.stopAndRemoveSlotUser(rec.slotUserId))",
     "if (next.profilesInSlot(rec.slotUserId).isEmpty())"),
    ("AppProfilesController.java", "onPackageRemovedFromSlot ignores removal",
     "if (rec == null) {\n            return false;\n        }\n        if (mPorts.isPackageInstalledInSlot",
     "if (true) {\n            return false;\n        }\n        if (mPorts.isPackageInstalledInSlot"),
    ("AppProfilesController.java", "a removal is not checked against what is installed",
     "if (mPorts.isPackageInstalledInSlot(packageName, slotUserId)) {", "if (false) {"),
    ("AppProfilesController.java", "our own reinstall is closed again",
     "if (ours || closeInSlot(rec, true)) {", "if (closeInSlot(rec, true)) {"),
    ("AppProfilesController.java", "an outside reinstall is not closed",
     "if (ours || closeInSlot(rec, true)) {", "if (true) {"),
    ("AppProfilesController.java", "our own uninstall is not noted",
     "mOwnRemovals.add(key);", ""),
    ("AppProfilesController.java", "a second uninstall of one package is not noted",
     "mOwnRemovals.add(key);", "if (!mOwnRemovals.contains(key)) mOwnRemovals.add(key);"),
    ("AppProfilesController.java", "an outside reinstall keeps the old Compartments entry",
     "if (ours || closeInSlot(rec, true)) {", "if (ours || closeInSlot(rec, false)) {"),
    ("AppProfilesController.java", "boot drops the entry of the installation",
     "if (!closeInSlot(rec, false)) {", "if (!closeInSlot(rec, true)) {"),
    ("AppProfilesController.java", "setSlotGmsEnabled ignores GMS uninstall failure",
     "if (!mPorts.uninstallGmsFromSlot(slotUserId))", "if (false)"),
    ("AppProfilesController.java", "setSlotGmsEnabled skips user-0 GMS check",
     "if (!mPorts.isGmsInstalledInUser0()) {\n                return ERROR_GMS_NOT_INSTALLED;",
     "if (false) {\n                return ERROR_GMS_NOT_INSTALLED;"),
    ("AppProfilesController.java", "startSlots starts nothing",
     "mPorts.startAndUnlockSlotUser(slot.slotUserId);\n        }", "}"),
    ("AppProfilesController.java", "startSlots stops at the first failure",
     "mPorts.startAndUnlockSlotUser(slot.slotUserId);\n        }",
     "if (!mPorts.startAndUnlockSlotUser(slot.slotUserId)) break;\n        }"),
    ("AppProfilesController.java", "startSlots removes a slot that fails",
     "mPorts.startAndUnlockSlotUser(slot.slotUserId);\n        }",
     "if (!mPorts.startAndUnlockSlotUser(slot.slotUserId)) mPorts.stopAndRemoveSlotUser(slot.slotUserId);\n        }"),
    ("AppProfilesController.java", "reconcileOnBoot fails to prune empty non-GMS slot",
     "if (!slot.gmsEnabled && reconciled.profilesInSlot(slot.slotUserId).isEmpty())", "if (false)"),
    # AP-REV-13: a read must not take the write monitor
    ("AppProfilesController.java", "listProfiles waits for the write monitor",
     'public List<AppProfileRecord> listProfiles(int callingUserId)', 'public synchronized List<AppProfileRecord> listProfiles(int callingUserId)'),
    ("AppProfilesController.java", "listProfilesForPackage waits for the write monitor",
     'public List<AppProfileRecord> listProfilesForPackage(', 'public synchronized List<AppProfileRecord> listProfilesForPackage('),
    ("AppProfilesController.java", "getProfile waits for the write monitor",
     'public AppProfileRecord getProfile(int callingUserId', 'public synchronized AppProfileRecord getProfile(int callingUserId'),
    ("AppProfilesController.java", "listSlots waits for the write monitor",
     'public List<SlotRecord> listSlots(', 'public synchronized List<SlotRecord> listSlots('),
    ("AppProfilesController.java", "getActiveSlotUserIds waits for the write monitor",
     'public int[] getActiveSlotUserIds()', 'public synchronized int[] getActiveSlotUserIds()'),
    ("AppProfilesController.java", "isAppSlotUser waits for the write monitor",
     'public boolean isAppSlotUser(', 'public synchronized boolean isAppSlotUser('),
    ("AppProfilesController.java", "getProfileInternal waits for the write monitor",
     'public AppProfileRecord getProfileInternal(', 'public synchronized AppProfileRecord getProfileInternal('),
]

if len(sys.argv) > 1:
    MUTANTS = [m for m in MUTANTS if m[0] in sys.argv[1:]]


def run_tests(src_dir: pathlib.Path, test_dir: pathlib.Path):
    out = test_dir.parent / "out"
    out.mkdir(exist_ok=True)
    c = subprocess.run(
        ["javac", "-d", str(out)]
        + [str(p) for p in sorted(src_dir.glob("*.java"))]
        + [str(p) for p in sorted(test_dir.glob("*.java"))],
        capture_output=True,
        text=True,
    )
    if c.returncode != 0:
        return c, True
    worst = None
    for cls in TEST_CLASSES:
        r = subprocess.run(
            ["java", "-ea", "-cp", str(out), "com.android.server.appprofiles." + cls],
            capture_output=True,
            text=True,
        )
        if worst is None or r.returncode > worst.returncode:
            worst = r
    return worst, False


with tempfile.TemporaryDirectory() as d_str:
    d = pathlib.Path(d_str)
    shutil.copytree(ROOT / "src" / "com" / "android" / "server" / "appprofiles", d / "src")
    shutil.copytree(ROOT / "test", d / "test", ignore=shutil.ignore_patterns("*.py", "*.sh"))
    base, compile_err = run_tests(d / "src", d / "test")
    if compile_err or base.returncode != 0:
        print("BASELINE FAILS, no mutant counts:", (base.stdout + base.stderr)[:500])
        sys.exit(2)

survived = 0
for name, what, old, new in MUTANTS:
    with tempfile.TemporaryDirectory() as d_str:
        d = pathlib.Path(d_str)
        shutil.copytree(ROOT / "src" / "com" / "android" / "server" / "appprofiles", d / "src")
        shutil.copytree(ROOT / "test", d / "test", ignore=shutil.ignore_patterns("*.py", "*.sh"))
        f = d / "src" / name
        text = f.read_text()
        cnt = text.count(old)
        if cnt != 1:
            print(f"INVALID MUTANT (pattern count={cnt}): {name}: {what}")
            survived += 1
            continue
        f.write_text(text.replace(old, new, 1))
        r, compile_err = run_tests(d / "src", d / "test")
        if compile_err:
            print(f"INVALID MUTANT (compile error): {name}: {what}: {r.stderr[:200]}")
            survived += 1
        elif r.returncode == 0:
            print(f"SURVIVED: {name}: {what}")
            survived += 1
        else:
            print(f"killed:   {name}: {what}")

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
