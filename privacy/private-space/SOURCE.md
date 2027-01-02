# Source record

## Base

Build-server trees (read-only snapshot on 2026-12-15):

- `frameworks/base` at `3b5699edcb1ab257e578345709bb6154a93888ca`
- `packages/apps/Settings` at `3635d8faeb049a8ad5abb2ed56828b630875c16d`

Pre-image blob hashes verified against live build-tree `HEAD` on 2026-12-15:

- `frameworks/base/services/core/java/com/android/server/accounts/AccountsDb.java`: `338aee3aafcd7bd9e130fa3b6786ce3461f5bf21`
- `frameworks/base/services/tests/servicestests/src/com/android/server/accounts/AccountsDbTest.java`: `414080e780cc47df2136fb77fa3643bff90e122d`
- `frameworks/base/core/java/android/ext/settings/BoolSetting.java`: `fc6f808a7e73cd7356799fa5f5a3e2bcb06b85b5`
- `frameworks/base/core/java/android/ext/settings/ExtSettings.java`: `aed934422f6e6ce8ea8644fa1011e799522637d3`
- `packages/apps/Settings/res/values/strings.xml`: `73e264d0a266d81261e86292ffb423cdc15294e2`

## Patches (Slice 1 — Area A: `PS-01`, `PS-02`, `PS-12`)

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0001-close-accounts-ce-database-on-user-stop.patch` | `PS-12` (`PSP-010`) | Close `accounts_ce.db` on user stop | `AccountsDb.java`, `AccountsDbTest.java` | Upstream `AccountsDb.close()` only closes `mDeDatabase`, leaving `mCeDatabase` (`accounts_ce.db`, `-wal`, `-shm`) open in `system_server` after `AccountManagerService.purgeUserData` and blocking `vold` CE key eviction. Now clears `mDeDatabase.mCeAttached`, closes and nulls `mCeDatabase` in a `try`/`finally` before closing `mDeDatabase`, exposes package-private `getReadableCeDb()` for unit testing, and verifies `SQLiteDatabase.isOpen() == false` plus `SQLiteException` after `close()` in `AccountsDbTest.java`. |
| `frameworks-base/0002-end-session-on-lock-by-default.patch` | `PS-01` (`PSP-001`, `PSP-002`) | Default immediate session end on lock for Private Space | `BoolSetting.java`, `ExtSettings.java` | Upstream `DISALLOW_DELAYED_LOCKING_ON_USER_STOP` defaults to `false` for all users. Adds a package-private non-caching factory `BoolSetting.withPerUserDefault` (zero `@SystemApi` changes, avoids constructor overload ambiguity with `SCRAMBLE_SIM_PIN_LAYOUT`) and wires `ExtSettings::isPrivateProfileUser` (catching `SecurityException` on both same-user `isPrivateProfile()` and cross-user `getUserInfo()`, logging warnings on fallback) so unset/malformed values default to `true` for `USER_TYPE_PROFILE_PRIVATE` and `false` for all other user types while preserving explicit `0`/`1` opt-outs. |
| `packages-apps-Settings/0001-clarify-separate-lock-setup-copy.patch` | `PS-02` (`PSP-011`) | Clarify Private Space separate-lock setup copy | `res/values/strings.xml` | Updates `private_space_lockscreen_summary` (English `values/strings.xml` only for Alpha; localized overlays retain upstream wording until localization) to state plainly that a separate lock protects Private Space's encryption key independently of the device screen lock while keeping both buttons selectable. |

No patch changes `startWithParent` or the auto-lock default (owner, 2026-12-15): the design, §4.1.3, names what
upstream already does for both.

## Patches (Slice 2 — Areas B and F: `PS-13`, `PS-03`, `PS-08`, `PS-07`)

Base of this series: `frameworks/base` at `303192ade4678be10311109f9992099eebe0005b` (build tree, read 2026-12-16, with
the Slice 1 patches below it). Pre-image blobs read from that tree: `DomainVerificationLegacySettings.java`
`9fb82976da68`, `DomainVerificationService.java` `dee678e4d038`, `UserManagerService.java` `1e3745d37bc2` (all
abbreviated).

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0003-prune-legacy-domain-verification-on-removal.patch` | `PS-13` (`PSP-004`, `PSP-006`) | Prune legacy domain verification state of a removed user or package | `DomainVerificationLegacySettings.java`, `DomainVerificationService.java` | Upstream `clearUser`, `clearPackage` and `clearPackageForUser` clear `mSettings` and `mAttachedPkgStates` but never `mLegacySettings`, which has no method that deletes an entry, so `packages.xml` keeps the user id and the space-only packages of a removed Private Space for good (212 lines). Adds `removeUser`, `removePackage`, `removePackageForUser` and calls them in the same locked block. An entry goes when it has no user state and no info still waiting to attach, so a pending migration survives. `writeSettings` skips an entry with an empty user state array. `clearUser` also runs for a new user id and for reset of app preferences, so the legacy state of that user is dropped there too; it only feeds a one-time, best-effort migration. |
| `frameworks-base/0004-keep-no-activity-time-for-private-space.patch` | `PS-03`, `PS-08` (`PSP-003`, `PSP-004`) | Keep no time of use in the record of a Private Space and no removed id in the dump | `UserManagerService.java`, `UserManagerServicePrivateSpaceTest.java` | Upstream `onUserLoggedIn` stores the time of every unlock and `writeUserLP` the time of every lock (`lastLoggedIn`, `lastRequestQuietModeEnabledCall`) in `/data/system/users/<id>.xml`, readable before the first unlock after a reboot, and `dumpsys user` prints every id of `mRecentlyRemovedIds`. A Private Space takes the branch the Duress decoy already has (login time = creation time, never 0 because `UserDataPreparer` destroys the data of a user with login time 0 when preparing it fails; fingerprint kept current; boot loop replaces an older time), `writeUserLP` omits the quiet-mode request time of a Private Space (it stays in memory for the statistic at `UserManagerService.java:2517`), and a set `mRecentlyRemovedPrivateIds`, filled in `addRemovingUserIdLU` while the type is known, keeps the ids of removed spaces out of `dumpRecentlyRemovedIds`. The queue and `mRemovingUserIds` are unchanged, so id reuse is as before. The foreground time is left alone: inside `UserManagerService` `setLastEnteredForegroundTimeToNow` runs only for the system user and for a user that is switched to (`:1105`, `:1155`); callers of its public overload outside that file were not read. |

Verification of Slice 2 patch `0003` (2026-12-16):

- Host test (`bash privacy/private-space/test/run-legacy-settings.sh <frameworks/base at the Slice 2 base>`):
  `DomainVerificationLegacySettingsTest: OK`. With `PATCH=none` it does not compile (10 errors, `removeUser` is
  missing). Ten deliberate defects in the patched file (`isUnused` always false, pending info dropped, attached info
  kept, the empty-array guard of `writeSettings` removed, `removeAt` or any of the three removals or the per-user
  delete turned into a no-op) are each caught by it. The Slice 1 `run.sh` still prints `BoolSettingDefaultTest: OK`
  with the new stubs present.
- `git am` of `0003` on the two upstream pre-images in a local repository rooted at `frameworks/base`: applied.
- Build-server `javac` type-check (`typecheck-duress-frameworks.sh`, 2 production Java files):
  `errors in base: 0, in head: 0` -> `typecheck: OK`; planted-error control (`TC_PROBE_ALL=1`) ->
  `typecheck: FAILED`.
- Host test of the gate of `UserJourneyLogger` (`bash privacy/private-space/test/run-journey-logger.sh <frameworks/base at the base commit>`, 2026-12-16,
  `UserJourneyLogger.java` at `a47c401d0527` with `0005` applied, against the new stubs): `UserJourneyLoggerPrivateSpaceTest: OK (11 tests)`;
  `PATCH=none` does not compile (`setPrivateSpace` missing, 11 errors). Eight deliberate defects (`MUTANT=1` to `8`: type gate only
  or id gate only on the report, event gate removed, `setPrivateSpace(id, false)` keeps the id, create begin or null-user error
  ignoring the type, every id private, the set never filled) each make at least one test fail.
- `git apply --check` of `0005` on the build tree `frameworks/base` `7cbd2cda7dfc` (clean, read-only, 2026-12-16): OK.
- Build-server `javac` type-check of `UserJourneyLogger.java` and `UserManagerService.java` (`typecheck-duress-frameworks.sh`, 2 production
  Java files, base `7cbd2cda7dfc`): `errors in base: 0, in head: 0` -> `typecheck: OK`; planted-error control (`TC_PROBE_ALL=1`) ->
  `typecheck: FAILED`.
- Build-server `javac` of the patched `UserJourneyLogger.java` with the patched `UserJourneyLoggerTest.java` against the jars of the last
  build (services, framework, Truth, Guava, JUnit, Mockito 5.14.2, flag-junit, platform-test-annotations, androidx test runner): `0`
  errors; a planted type error in the test gives 1 error. Not run: the eleven new JUnit tests (they need a `FrameworksServicesTests`
  build, a module build with the owner's yes); the host test above runs the same cases against stubs. Not read: whether statsd on the
  image keeps these atoms (row `PSP-012` measures it); every call path of `UserManagerService.addUserDataLU` after a user is removed
  and its id reused, covered by the host test `removedPrivateIdLeavesTheSet` only.
- Landed `0005` by `git am` on 2026-12-16 (owner, no build): build tree `bb277b9ab71e` on `7cbd2cda7dfc` (series in
  `/srv/oblivios/landing-20261216-ps07/`), emulator tree `90ab4d64019e` on `685d3ed7fd91`, both clean; the blobs of the three
  files equal those of the disposable repository (`UserJourneyLogger.java` `9768bbedd435`, `UserManagerService.java`
  `80a7e0c9b040`, `UserJourneyLoggerTest.java` `5e4a42cdc4e8`). Not built.
- Landed with `0004` by `git am` on 2026-12-16 (owner): build tree `7cbd2cda7dfc` on `303192ade467`, emulator tree
  `685d3ed7fd91` on `329a71e36745`, both clean. Not yet run: module and emulator build, and rows `PSP-004`, `PSP-006` on a device.
  The call sites in `DomainVerificationService` are covered by the type-check only.

Verification of Slice 2 patch `0004` (2026-12-16):

- `git am` of `0004` on the upstream `UserManagerService.java` (`1e3745d37bc2`) in a local repository: applied; the
  result equals the blob of the disposable repository.
- Build-server `javac` type-check of `UserManagerService.java` (`typecheck-duress-frameworks.sh`, 1 production Java
  file): `errors in base: 0, in head: 0` -> `typecheck: OK`; planted-error control (`TC_PROBE_ALL=1`) ->
  `typecheck: FAILED`.
- Build-server `javac` of the patched `UserManagerService.java` with `UserManagerServicePrivateSpaceTest.java` against
  the jars of the last build (services, framework, Truth, Guava, JUnit, androidx test): head `errors=0`; the
  unpatched `UserManagerService.java` with the same test gives 1 error (`dumpRecentlyRemovedIds` missing); a planted
  type error in the test gives 1 error.
- Not run: the ten tests of `UserManagerServicePrivateSpaceTest` (they need a `FrameworksServicesTests` build, which
  is a module build and needs the owner's yes), so no mutation run either. The boot loop that replaces a stored time
  is covered by row `PSP-003` on a device only. Not read: whether the mtime of `<id>.xml` still shows the last
  lock or unlock (a write follows each quiet-mode change); to be stat-ed on a device.

| `frameworks-base/0005-skip-lifecycle-stats-for-private-space.patch` | `PS-07` (`PSP-012`) | Write no user-lifecycle statistics for a Private Space | `UserJourneyLogger.java`, `UserManagerService.java`, `UserJourneyLoggerTest.java` | Upstream writes the atoms `USER_LIFECYCLE_JOURNEY_REPORTED` and `USER_LIFECYCLE_EVENT_OCCURRED` for create, start, unlock, stop and removal of every user with its id; the event atom has no type. `UserJourneyLogger` keeps a leaf-locked set of Private Space ids (`setPrivateSpace`); `UserManagerService.addUserDataLU`, the one place every load, create and `putUserInfo` passes, sets or clears the id from the type while it is known, so an id taken by another type leaves the set. `logUserLifecycleJourneyReported` returns for a private type or id, `logUserLifecycleEventOccurred` for a private id, and the create journey passes its type string (`logUserJourneyBegin(-1, CREATE, type)`) so its begin atom with id -1 is not written either; `logNullUserJourneyError` skips its event for a private type. Sessions are kept as before, so no journey of another user changes. The `write*` helpers stay as the spy points of the tests. Not covered: the `USER_INFO` pull atom (`UserManagerService.onPullAtom`, `PS-19`) and the type-only `BootCompletedBroadcastCompletionLatencyReported` atom. |

## Patches (Slice 3 — Area C: `PS-18`, `PS-14` to `PS-16`, `PS-10`; carry-over `PS-19`)

Base of this series: `frameworks/base` at `bb277b9ab71e` (build tree, read 2026-12-16, with `0001` to `0005` below it).
Pre-image blob read from that tree: `UserManagerService.java` `80a7e0c9b040`.

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0006-hide-private-space-from-profile-list.patch` | `PS-18` (`PSP-008`) | Tell a hidden profile (Private Space) only to the callers that may know it | `HiddenProfileGate.java` (new), `UserManagerService.java` | Upstream answers every app of the profile group about a profile with `PROFILE_API_VISIBILITY_HIDDEN`: `getProfileIds` and `getProfiles` list it, `isQuietModeEnabled` and `getUserSerialNumber` answer for its id with no check, `getUserHandle(serial)` returns its id, and the three `check*IfCallerInOtherProfileGroup` helpers let a caller of the same group pass without a permission (`isUserUnlocked`, `isUserRunning`, `isProfile`, `getProfileType`, `getUserPropertiesCopy`, badge and label ids). For a Binder transaction whose caller is none of system or root, `MANAGE_USERS`, `INTERACT_ACROSS_USERS`, `ACCESS_HIDDEN_PROFILES_FULL` (Launcher3, the Private Space app) or a `ROLE_HOME` holder with `ACCESS_HIDDEN_PROFILES` (the rule of `LauncherAppsService.canAccessHiddenProfile`), a hidden profile now answers like an id that does not exist: absent from the lists, `-1`, `false`, or the `SecurityException` of an unrelated user. The caller's own id is kept. The decision lives in `HiddenProfileGate` and applies only to real Binder transactions: `UserManagerService.onTransact` (new) sets a per-thread marker that the first gate of the transaction takes, so the in-process calls of about 35 system services (and the per-process cache keyed by the user id) keep the full answer. `isQuietModeEnabled` keeps its body as `isQuietModeEnabledUnchecked`, used by the auto-lock alarm. No permission is added to Launcher3. |

Verification of Slice 3 patch `0006` (2026-12-16):

- Host test (`bash privacy/private-space/test/run-profile-visibility.sh`, the new file extracted from the patch):
  `HiddenProfileGateTest: OK (16 tests)`. With `PATCH=none` it does not compile (55 errors, `HiddenProfileGate`
  missing). Twenty-two deliberate defects (`MUTANT=1` to `22`: an in-process call filtered, the caller's own id
  hidden, every profile hidden, no caller class exempt, each of the five caller classes dropped one by one, the
  permission or the role alone enough, the role lookup first, the marker not taken, not restored after a nested
  transaction, not cleared, not reported, shared with other threads, and the list variants filtering in-process
  calls, asking the caller once per hidden id, handing back a copy, dropping nothing) each end in an `AssertionError`
  of the test, none in a compile error.
- `git am` of `0006` on the base commit in a second local repository: applied; the blobs equal those of the
  disposable repository (`UserManagerService.java` `ee01dc92cf48`, `HiddenProfileGate.java` `0ff7e3cd72ac`). The base
  blob equals the one of the build tree (`80a7e0c9b040`, tree clean, read 2026-12-16).
- Build-server `javac` type-check (`typecheck-duress-frameworks.sh`, 2 production Java files, base `3e0e6b3` of the
  disposable repository = tree `bb277b9ab71e`): `errors in base: 2, in head: 2` (both are upstream gaps of the jars:
  `logUserJourneyBegin` of `0005` and one `cannot find symbol`) -> `typecheck: OK`; planted-error control
  (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`.
- Not covered by a test: the wiring in `UserManagerService` (eight gates and the `onTransact` override) is covered by
  the type-check only; `PSP-008` measures it on an image. Not read: that a local-interface call never passes
  `onTransact` (general Binder behaviour, to be shown by the emulator run), whether `UserManagerCache` is active in
  `system_server` (generated code), `getUserCreationTime` and `isUserNameSet` (their guards were read only to the first lines
  and they are not gated by `0006`).
- `NOTICE`: `UserManagerService.java` is counted since `0004`; `HiddenProfileGate.java` is a new file and was added to
  the count of created files (418 to 419) together with `0007`.

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0007-block-private-space-clipboard-by-default.patch` | `PS-14` (`PSP-013`) | An unset cross-profile clipboard setting of a Private Space blocks both directions | `IntSetting.java`, `CrossProfileClipboardAccessSettings.java`, `ExtSettings.java` | Upstream (GrapheneOS) resolves an unset `cross_profile_clipboard_access` to `FOLLOW_DEFAULT` for every user: `ClipboardService.java:1091` and `:1126` then copy a clip made in the Private Space into user 0 and the reverse. `IntSetting` could not carry a default per user (its supplier has no user id and caches its result), so it gets the package-private `withPerUserDefault`, the twin of the one `0002` added to `BoolSetting`. The setting now resolves `BLOCK` for a Private Space and `FOLLOW_DEFAULT` for the others. A stored value, also `0`, is the owner's choice and wins. `ExtSettings.isPrivateProfileUser` (from `0002`) becomes package-private for the second reader. The page of the Private Space in Settings reads the same setting through a context of the space and needs no change. The drag path (`DragState.java:515-519`) reads only the export side of the source user, so a drag from user 0 into a window of the space is not stopped by this patch (finding `PS-20`). |

Verification of Slice 3 patch `0007` (2026-12-16):

- Host test (`bash privacy/private-space/test/run-clipboard-default.sh <frameworks/base at the base commit>`, the two
  upstream files patched, `ExtSettings` a stub): `CrossProfileClipboardDefaultTest: OK (9 tests)`. With
  `PATCH=none` the first test fails (`private space unset is BLOCK`). Fifteen deliberate defects (`MUTANT=1` to `15`:
  the Private Space default not `BLOCK`, every user `BLOCK`, the type check inverted, the owner default changed, the
  user of the context in place of the user asked for, each of the three fallbacks (unset, unparsable, invalid) not
  asking the per-user default, the default cached, ignored, the valid values dropped, the supplier cache lost, a
  stored `0` read as unset, and the export or import gate of `BLOCK` opened) each end in an `AssertionError` of the
  test, none in a compile error.
- `git am` of `0007` on the base commit in a second local repository: applied; the blobs equal those of the
  disposable repository (`IntSetting.java` `a448276bd0d5`, `CrossProfileClipboardAccessSettings.java`
  `9d9bb02d6144`, `ExtSettings.java` `a4e7ae9b87bf`); the base blobs equal those of the build tree
  (`bffc35ae75cc`, `5e70abf069cb`, `ca6e1fe47c92`, tree clean at `bb277b9ab71e`).
- Build-server `javac` type-check (`typecheck-duress-frameworks.sh`, 3 production Java files, base `2637139`):
  `errors in base: 1, in head: 1` (the same `cannot find symbol` of `ExtSettings.java`, an upstream gap of the jars)
  -> `typecheck: OK`; planted-error control (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`.
- Not covered by a test: that `ExtSettings.isPrivateProfileUser` answers `true` for the space inside
  `system_server`, where `ClipboardService` and `DragState` call it with the system context (`getUserInfo` of
  another user); it returns `false` on a `SecurityException`, which would leave the old default of `FOLLOW_DEFAULT`
  (fail open). `PSP-013` measures it on an image. Not read: any other reader of the setting outside the three found
  by a search of `frameworks/base`, `packages/apps/Settings` and `packages/providers`.
- `NOTICE`: `IntSetting.java` (header) and `CrossProfileClipboardAccessSettings.java` (no header) are counted as
  modified files for the first time; `ExtSettings.java` was counted before.

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0008-hide-private-space-notifications-from-main-listeners.patch` | `PS-15` (`PSP-014`) | No listener of another user receives the notifications of a Private Space | `PrivateSpaceListenerGate.java` (new), `ManagedServices.java` | Upstream's `ManagedServiceInfo.isPermittedForProfile` asks only `DevicePolicyManager.isNotificationListenerServicePermitted`, which allows every listener of a profile that has no profile owner, and a Private Space has none; `enabledAndUserMatches` (`ManagedServices.java:2294-2312`), which every delivery path of `NotificationManagerService` goes through (`isVisibleToListener`, `:13762`), then lets a third-party `NotificationListenerService` or assistant of user 0 read the notifications of an unlocked space. `isPermittedForProfile` now returns `false` first when the target is a Private Space of another user than the listener's and the listener is neither `isSystem` nor `isSystemUi`; the type is read from the cached `UserInfo` of `UserProfiles` (new `isPrivateProfileUser`, no `UserManager` call). SystemUI and the system services (registered by `registerListener` with `isSystem`, `:2101-2105`) return at `:2298` before this method and stay allowed. A listener inside the space is not affected (`nid == userid`, `:2299`). Side effect: a notification assistant app of user 0 no longer sees the space. |

Verification of Slice 3 patch `0008` (2026-12-16):

- Host test (`bash privacy/private-space/test/run-listener-visibility.sh`, the new file extracted from the patch):
  `ListenerSpaceVisibilityTest: OK (8 tests)`. With `PATCH=none` it does not compile (12 errors, the gate missing).
  Eight deliberate defects (`MUTANT=1` to `8`: nobody denied, every target a space, the listener's own user denied,
  system services denied, SystemUI denied, the system exemption needing SystemUI as well, the user compared with
  itself, SystemUI exempt only in user 0) each end in an `AssertionError`; the first run left `MUTANT=8` alive, the
  test of SystemUI of another user was added and it is killed.
- `git am` of `0008` on the base commit in a second local repository: applied; the blobs equal those of the
  disposable repository (`ManagedServices.java` `2ceab1d25396`, `PrivateSpaceListenerGate.java` `4549e1d7451b`). The
  base blob equals the one of the build tree (`5029e777ccb6`, tree clean at `bb277b9ab71e`).
- Build-server `javac` type-check (2 production Java files, base `e714cb8`): `errors in base: 0, in head: 0` ->
  `typecheck: OK`; planted-error control (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`.
- Not covered by a test: the wiring in `ManagedServices` (one call and the `UserProfiles` reader) is covered by the
  type-check only; `PSP-014` measures it on an image. Not read: the bodies of the twelve `isVisibleToListener`
  callers (the gate is below all of them by `enabledAndUserMatches`), the `ConditionProviders` subclass that shares
  `isPermittedForProfile`, and whether the cached `UserInfo` of `UserProfiles` is refreshed when a space is created
  while the listener is bound (`updateCache` is called on user events; not read).
- `NOTICE`: `ManagedServices.java` is counted as a modified file for the first time and `PrivateSpaceListenerGate.java`
  as a created one.

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0009-add-private-space-calls-and-accessibility-settings.patch` | `PS-10`, `PS-16` (consumers `0010`, `0011`) | Two per-user switches of the Private Space, off by default | `Settings.java`, `ExtSettings.java` | Adds `Settings.Secure.PRIVATE_SPACE_ALLOW_CROSS_PROFILE_CALLS_SMS` and `PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY` (`@Protected(readWrite = SETTINGS)`, the form of `CROSS_PROFILE_CLIPBOARD_ACCESS`) and the two `BoolSetting` entries of `ExtSettings` (`PER_USER`, default `false`). A search of `frameworks/base`, `packages/providers/SettingsProvider` and `packages/apps/Settings` finds no validator, backup or protected list that names `CROSS_PROFILE_CLIPBOARD_ACCESS` or `DISALLOW_DELAYED_LOCKING_ON_USER_STOP` besides the annotation and `ExtSettings` (the same holds for `SCREENSHOT_TIMESTAMP_EXIF`), so nothing else needs the keys. The patch has no behaviour of its own: `0010` and `0011` read the switches. |

Verification of Slice 3 patch `0009` (2026-12-16):

- Check (`bash privacy/private-space/test/run-private-space-settings.sh <frameworks/base at the base commit>`): it
  reads the two patched files and asserts that each key is declared once, protected for Settings only, with a unique
  key string, and that its `ExtSettings` entry is a per-user `BoolSetting` of that constant with default `false`:
  `private-space settings check: OK (2 keys)`. With `PATCH=none` it fails (`declared 0 times`). Six deliberate defects
  (`MUTANT=1` to `6`: a different key string, one constant unprotected, protected for another package, one entry on
  by default, one entry not per user, one entry missing) each end in `FAIL`. The patch holds no logic to run; the
  switches are exercised by the tests of `0010` and `0011`.
- `git am`: the `ExtSettings.java` hunk checks against the tree after `0007` (`git apply --check` rc 0); the base
  blobs equal those of the build tree (`Settings.java` `cc6d878a7f67`, `ExtSettings.java` `ca6e1fe47c92`, tree clean
  at `bb277b9ab71e`).
- Build-server `javac` type-check (2 production Java files, base `684b97e`): `errors in base: 1, in head: 1` (the
  same `cannot find symbol` of `ExtSettings.java` that `0007` met) -> `typecheck: OK`; planted-error control
  (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`.
- `NOTICE` is unchanged: both files are counted (three other patches modify `Settings.java`, `0002` and `0007`
  `ExtSettings.java`).

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0010-keep-private-space-calls-in-the-space.patch` | `PS-10` (`PSP-005`) | Calls and SMS of a Private Space reach the parent only when the owner allows it | `PrivateProfileCallFilters.java` (new), `DefaultCrossProfileIntentFiltersUtils.java`, `UserManagerService.java` | Upstream installs eight default cross-profile intent filters for a Private Space (`DIAL` three times, `CALL`, `CALL_BUTTON`, two emergency, `SMS/MMS`), all to the parent; `PSP-005` measured the forwarding to the dialer and messaging app of user 0 (`FAIL`), which stores the call history and the messages in the parent. The default list is split into the emergency pair and six calls-and-SMS filters; `PrivateProfileCallFilters.select` drops the six unless `ExtSettings.PRIVATE_SPACE_ALLOW_CROSS_PROFILE_CALLS_SMS` (`0009`) of the space is on, and `UserManagerService.setDefaultCrossProfileIntentFilters` uses it for a private profile. The emergency pair is never dropped. The switch is read only after `UserManagerService.systemReady` (`mCallFilterSettingsReady`): on an OTA `PackageManagerService.main` (`SystemServer.java:1392`) reinstalls the defaults before `installSystemProviders` (`:1678`), so only the pair is installed then and `systemReady` restores the full set for each space whose switch is on. A `ContentObserver` of the key for all users clears both directions and reinstalls the default set at once when the switch changes (`reapplyPrivateProfileCallFilters`, one at a time). This differs from the plan, which named a `MANAGE_USERS`-gated method `applyPrivateProfileCallFilters` on `UserManagerService`: that needs a new method of `IUserManager`, which the type-check jars cannot resolve, and adds an IPC endpoint; the observer adds none, and Settings only writes the key. |
| `packages-apps-Settings/0002-add-private-space-calls-and-sms-switch.patch` | `PS-10` (`PSP-005`) | Switch on the Private Space page, off by default | `PsBoolSettingPrefController.java` (new), `PsAllowCallsSmsPrefController.java` (new), `private_space_settings.xml`, `strings_ext.xml` | One `SwitchPreferenceCompat` after "End session immediately on lock", bound to `ExtSettings.PRIVATE_SPACE_ALLOW_CROSS_PROFILE_CALLS_SMS` of the space; the summary says that turning it on stores the call history and the messages of the space in the personal profile. `PsBoolSettingPrefController` is the availability rule of `PsDisallowDelayedLockingPrefController` (no space present: unavailable) as a base for the switches of `0003`. |

Verification of Slice 3 patches `0010` and `Settings 0002` (2026-12-16):

- Host test (`bash privacy/private-space/test/run-private-filters.sh <frameworks/base at the base commit>`, the new
  file extracted from the patch, the patched `DefaultCrossProfileIntentFiltersUtils.java` read as text):
  `PrivateFilterSplitTest: OK (6 tests)` (emergency always installed, the six only when allowed, eight on and two off,
  order and inputs kept, empty and unrelated lists, and the three lists of the Utils file: the emergency pair, six
  calls and SMS filters, no overlap, union equal to the upstream set of eight). With `PATCH=none` it does not compile
  (11 errors). Ten deliberate defects (`MUTANT=1` to `10`: the switch ignored in both directions, the emergency
  filters dropped, the groups swapped, the allowed case handing back the caller's list, another order, and in the
  Utils file an emergency filter missing, an emergency filter in the six, SMS missing from the six, a filter missing
  from the upstream list) each end in an `AssertionError`, none in a compile error.
- `git am` on a clone at the base of the series (`0006`, `0007`, `0009` applied before it): applied; the blobs equal
  those of the disposable repository (`UserManagerService.java` `641c63e3437d`,
  `DefaultCrossProfileIntentFiltersUtils.java` `3db78d46d0df`, `PrivateProfileCallFilters.java` `37521e02faa8`). The
  base blobs equal those of the build tree (`bb277b9ab71e`, clean). Settings: `git am` of `0002` on the base
  `f30aef6ef66d`: applied, the four blobs equal the disposable repository.
- Build-server `javac` type-check of the series `0006`, `0007`, `0009`, `0010` together (8 production Java files, base
  `d297368`): `errors in base: 3, in head: 3` (`logUserJourneyBegin` of `0005`, one `cannot find symbol` in
  `UserManagerService.java` and the one of `ExtSettings.java`: gaps of the jars, not new) -> `typecheck: OK`;
  planted-error control (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`. The series compiles as a whole, so `0006` and `0010`
  do not conflict in `UserManagerService.java` either.
- Settings resources: build-server `aapt2 compile` of `res/values/strings_ext.xml` and `res/xml/private_space_settings.xml`:
  base `aapt2 OK`, head `aapt2 OK`, planted-error control (an unescaped apostrophe) `aapt2 rc=1: unescaped apostrophe`.
- Not covered by a test: the wiring in `UserManagerService` (the install branch, the observer, the boot restore) and
  both Settings Java classes. The Settings Java files could not be compiled: the type-check script covers only
  `frameworks/base`, and the build server holds no Settings jar; the two classes repeat the imports and calls of
  `PsDisallowDelayedLockingPrefController`. Not read: whether the settings provider answers for a user created a
  moment before (the read falls back to off on an exception), whether the observer's four-argument `onChange` receives
  the user id when registered for `UserHandle.ALL` (read in `ContentObserver.java:175-240`: for the system uid the
  user id is passed through), and where the stored call-log entry lands (`PSP-005` step 3).
- `NOTICE`: `DefaultCrossProfileIntentFiltersUtils.java` and `private_space_settings.xml` are counted as modified files
  for the first time (both with a header); `PrivateProfileCallFilters.java` and the two Settings classes as created.

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0011-hide-private-space-windows-from-main-accessibility.patch` | `PS-16` (`PSP-015`) | The accessibility services of the main user do not see a Private Space unless its owner allows it | `PrivateSpaceA11yGate.java` (new), `AccessibilitySecurityPolicy.java`, `AccessibilityWindowManager.java`, `AbstractAccessibilityServiceConnection.java`, `WindowManagerInternal.java`, `WindowManagerService.java`, `NotificationAttentionHelper.java` | Upstream shares the accessibility state of a profile with its parent: the app of the space is resolved to user 0 at `AccessibilityManagerService.java:1647`, so every service of user 0 gets its events, its windows (`AccessibilityWindowManager.updateWindowsLocked`), its node trees (`canGetAccessibilityNodeInfoLocked` allows any window of the list), and can capture it with `takeScreenshot(display)`. `PrivateSpaceA11yGate.blocks(serviceUser, ownerUser, ownerIsSpace, ownerAllows)` decides (the owner's own user and every non-space owner pass; the two answers are asked lazily because it runs for each event). The wiring: `AccessibilityWindowManager` records the real owner user of the windows of a space at registration (`addAccessibilityInteractionConnection`, the connection itself is stored under the parent) and forgets it when the connection goes; `AccessibilitySecurityPolicy` refuses an event of a blocked window for every sender (the system included) and of a blocked sender user for an app, before the always-dispatched event types, and refuses node retrieval and actions for a blocked window; the window list drops, at update time, every `WindowInfo` whose owner according to `WindowManagerInternal.getWindowOwnerUserId` is a blocked space (also a window without an accessibility connection) and again at read time per service (`getWindows`, `getWindow`) so a changed switch applies at once to registered windows; `takeScreenshotOfWindow` and `attachAccessibilityOverlayToWindow` treat a blocked window as invalid; `takeScreenshot(display)` excludes the layers of the blocked users' windows (new `WindowManagerInternal.copyWindowSurfacesOfUsers`: windows chosen by the user they are shown for, by the user of their app and by the user of their task, so a starting window or a system dialog inside a space task counts; the copies are released after the call; an exception fails the capture, no image is returned without the exclusion). `NotificationAttentionHelper.sendAccessibilityEvent` sends the `TYPE_NOTIFICATION_STATE_CHANGED` event, with the whole `Notification` as parcelable data, as user 0 from `system_server`, so no window test could catch it: it now returns before the event is made when the notification belongs to a space whose switch is off. \"Blocked\" = the owner is a Private Space and `ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY` (`0009`) of that space is off. The system's own screenshot path (the user's power and volume keys, SystemUI) is not an accessibility call and is not touched, as the owner asked. The owner stated that no service runs inside the space. |
| `packages-apps-Settings/0003-add-private-space-accessibility-switch.patch` | `PS-16` (`PSP-015`) | Switch on the Private Space page, off by default | `PsAllowMainAccessibilityPrefController.java` (new), `private_space_settings.xml`, `strings_ext.xml` | One `SwitchPreferenceCompat` after the calls-and-SMS switch, bound to `ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY` of the space through `PsBoolSettingPrefController` (`0002`). The summary says what is hidden when it is off, that the user's own screenshots are not affected, and what turning it on lets the services read. |

Verification of Slice 3 patches `0011` and `Settings 0003` (2026-12-16):

- Host test of the gate (`bash privacy/private-space/test/run-a11y-gate.sh`, the new file extracted from the patch):
  `PrivateSpaceA11yGateTest: OK (10 checks)`. With `PATCH=none` it does not compile (10 errors, the gate missing).
  Seven deliberate defects (`MUTANT=1` to `7`: nobody blocked, everybody blocked, the switch ignored or inverted, the
  owner's own services blocked, the owner type ignored, the type asked before the user comparison, the switch read
  before the type is known) each end in an `AssertionError`, none in a compile error.
- Wiring check (`bash privacy/private-space/test/run-a11y-wiring.sh <frameworks/base at the base commit>`, seven
  files patched, the call read inside the right method): `a11y wiring check: OK (27 points)`: events (before the
  always-dispatch switch, the window for every sender, the sender's user for an app only), notification events,
  node retrieval, window list (update time, owner from the window manager, read time in two places), registration
  and removal of the owner, `takeScreenshotOfWindow`, the overlay, the display screenshot (ask, copy, exclude,
  release), `copyWindowSurfacesOfUsers` (three ways to belong to a user). With `PATCH=none` it fails (`events are not
  gated`). Twenty-four deliberate defects (`MUTANT=1` to `24`, each removes or weakens one call) each end in a `FAIL`
  that names the delivery point. The check reads text; the behaviour is `PSP-015` on an image.
- `git am` of `0007`, `0009` and `0011` in order on the base commit `15335e7` of the disposable repository in a second
  local repository: applied; its tree `5433289a1707` equals that of the disposable repository. Each of `0006` to
  `0011` also passes `git apply --check` alone on the build tree (`bb277b9ab71e`, clean, read 2026-12-16). Base blobs
  equal those of the build tree (`AccessibilitySecurityPolicy.java` `0a3d37b2fd14`, `AccessibilityWindowManager.java`
  `c9d965ff2d67`, `AbstractAccessibilityServiceConnection.java` `a6387c2f93ef`, `WindowManagerInternal.java`
  `e12ad800ab47`, `WindowManagerService.java` `825d3132e4e8`, `NotificationAttentionHelper.java` `f0768f2ae393`); the
  patched blobs are `8e98e756fc45`, `fdecb38fc997`, `bad626698a4b`, `fbbade33a6c9`, `37bce0d1c057`, `8a83c2f82406`
  and `PrivateSpaceA11yGate.java` `9a81fa0ae845`.
- Build-server `javac` type-check of the series `0007`, `0009`, `0011` (11 production Java files, base `15335e7`):
  `errors in base: 34, in head: 34` (the accessibility files are compiled without their sibling classes, so the base
  already has 34 `cannot find symbol` and `does not exist` errors; none is new) -> `typecheck: OK`; planted-error
  control (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`. This check is weak for the accessibility files because their
  siblings are not on the class path: a wrong call between them is not seen. The first run, against base `eff3df3`
  (without `ExtSettings.java` among the compiled files), showed two new `cannot find symbol` errors in
  `AccessibilitySecurityPolicy.java`; with the two reads of the key replaced by an upstream key the run ended
  `typecheck: OK`, which shows that they were the key (the jar predates `0009`).
- Settings resources: build-server `aapt2 compile`: base OK, head OK, planted-error control (an unescaped
  apostrophe) `rc=1: unescaped apostrophe`. `git am` of `0003` on `0002`: applied, blobs `strings_ext.xml`
  `e2c2e22fafd4`, `private_space_settings.xml` `b082a6924f48`, `PsAllowMainAccessibilityPrefController.java`
  `e86c52034fd1`. The Settings Java class was not compiled (no Settings jar on the build server, as for `0002`).
- Review: an automated security review of the first commit named three gaps, all real and fixed before export: an
  event sent by the system skipped the window test (the test now runs for every sender); the notification event of
  `NotificationAttentionHelper` is sent as user 0 and was not covered (new gate, see above); the window list used the
  accessibility registration for ownership (now the window manager's owner, plus a read-time filter), and the
  display screenshot chose windows by app uid only (now also by the user shown for and by the task's user).
- A second automated review of the committed patch named three more points: the owner recorded at registration
  now is the user the window manager shows the window for, or the caller's user if that is not a space (both sources
  are read, the window manager's outside `mLock`); the copy of the layers and the capture are two calls (a window
  created between them is not excluded: acknowledged, the same thread calls them back to back and the window is a
  few milliseconds wide; the alternative, choosing the layers inside `captureDisplay` under the window manager lock,
  needs a new capture entry and was not written); and the content of a space that SystemUI itself shows (the
  notification shade, heads-up, toasts) is a window of SystemUI, so the services of user 0 read it there (below).
- Open findings, not fixed by this patch: `PS-21` gesture injection (`dispatchGesture`) and key events of a service
  are attributed to no window, so a service of user 0 can still tap into an open space blind and read key events typed
  while a space app has focus; `PS-22` the notification shade, heads-up and toasts of SystemUI show the text of a
  space's notifications inside SystemUI windows, which the gate does not touch (the rows would need
  `accessibilityDataSensitive` or a redaction in SystemUI); toasts of a space app are shown by SystemUI as user 0 and their text reaches the
  services of user 0 as `TYPE_NOTIFICATION_STATE_CHANGED` events (`[assumption]`: `ToastUI` of SystemUI sends them; its source was not read). The cached
  window list of unregistered windows is refreshed at the next window-manager callback after the switch changes.
- Not covered by a test: every wiring point beyond the text check; `getWindowOwnerUserId` answers `mShowUserId`
  (`WindowManagerService.java:8826`), which `ActivityTaskManagerService.java:4149` also treats as the profile of a
  window, but the value for an app of a space was not read on a device; that `SurfaceFlinger` leaves the children of
  an excluded layer out of a capture (read: `CaptureArgs.mExcludeLayers`, not the native code); a window created
  between the copy of the layers and the capture; the lock order (`mLock` of the accessibility service, then the
  window manager lock and a `UserManager` call) in `getBlockedPrivateSpaceUserIdsLocked`, which the existing
  `isShellAllowedToRetrieveWindowLocked` also takes. `PSP-015` measures all of it on an image.
- `NOTICE`: `AccessibilitySecurityPolicy.java`, `AccessibilityWindowManager.java`, `WindowManagerInternal.java` and
  `NotificationAttentionHelper.java` are counted as modified files for the first time (all with a header);
  `AbstractAccessibilityServiceConnection.java` and `WindowManagerService.java` were counted by other patches.
  `PrivateSpaceA11yGate.java` and `PsAllowMainAccessibilityPrefController.java` are created files.

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0012-skip-private-space-in-statsd-user-atoms.patch` | `PS-19` (`PSP-012`) | The user statistics that statsd pulls or receives at boot do not name a Private Space | `PrivateSpaceStats.java` (new), `UserManagerService.java`, `BroadcastQueueImpl.java` | `0005` silenced the two journey atoms of `UserJourneyLogger`. `UserManagerService.onPullAtom` (the `USER_INFO` pull callback registered at `:7123`) still wrote one row per user of the device with its id, type (`PROFILE_PRIVATE`), flags, creation time, last login time and whether it runs unlocked, and its `size > 1` test counted the space, so a device with only a space beside user 0 produced rows at all. The list is now filtered by `PrivateSpaceStats.withoutPrivate(users, UserInfo::isPrivateProfile)` before the count, so a space is neither a row nor part of the count. `BroadcastQueueImpl.logBootCompletedBroadcastCompletionLatencyIfPossible` wrote the user id and the statsd user type of the user whose `BOOT_COMPLETED` finished, and a `Slog.i` line with the user id and type string; it now returns before both for a Private Space. `MULTI_USER_INFO` carries no user and is unchanged. |

Verification of Slice 3 patch `0012` (2026-12-16):

- Host test and wiring check (`bash privacy/private-space/test/run-private-stats.sh <frameworks/base at the base commit>`):
  `PrivateSpaceStatsTest: OK (9 checks)` (a space dropped and the order kept, nothing to drop, only spaces, the empty
  list, the count after filtering for main plus a space and for main, a space and a work profile, the input
  untouched and the result a separate list, one question per user) and `wiring: OK (2 call sites)` (the filter comes
  before the `size` test; the boot atom and its log line are skipped for a space before the log line). With `PATCH=none`
  it fails at the wiring check. Ten deliberate defects (`MUTANT=1` to `10`: the filter inverted, nothing or everything
  dropped, the order reversed, the input handed back, each user asked twice, the call removed, the predicate
  never true, the boot guard disabled or turned into a no-op) each fail, six in an `AssertionError` of the test and
  four in the wiring check.
- `git am` of `0006`, `0010` and `0012` in order on the base commit in a second local repository: applied; its tree
  `78102e7ae987` equals that of the disposable repository. `0012` alone also passes `git apply --check` on the build
  tree (`bb277b9ab71e`, clean). Base blobs equal those of the build tree (`UserManagerService.java` `80a7e0c9b040`,
  `BroadcastQueueImpl.java` `9a270af73739`); the patched blobs after `0006` and `0010` are `UserManagerService.java`
  `100a9ca27c0a`, `BroadcastQueueImpl.java` `0079350e077d`, `PrivateSpaceStats.java` `f13b2274d8d7`.
- Build-server `javac` type-check (3 production Java files, base `2fb650e` = the base with `0006` and `0010`):
  `errors in base: 25, in head: 25` (gaps of the jars, none new) -> `typecheck: OK`; planted-error control
  (`TC_PROBE_ALL=1`) -> `typecheck: FAILED`.
- `[assumption]`: whether a statsd configuration on the image pulls `USER_INFO` or subscribes to the boot atom is not
  measured (`PSP-012` reads the pull on an image). Not read: other statsd atoms that carry a user id of a Private
  Space (a search of `FrameworkStatsLog` calls in `services/core` for user ids was not made).
- `NOTICE`: `BroadcastQueueImpl.java` is counted as a modified file for the first time (with a header);
  `PrivateSpaceStats.java` is a created file.

## Patches (review of Slices 2 and 3: `PS-REV-16`, `PS-REV-17`)

| Patch | Finding (row) | Change |
| --- | --- | --- |
| `frameworks-base/0013-read-clipboard-setting-as-system.patch` | `PS-REV-16` (`PSP-013`) | `isExportAccessAllowed` and `isImportAccessAllowed` read the setting under the identity of the system server. The clipboard service asks them while it serves an app, whose identity is refused both the type of the user (so the `0007` default fell back to `FOLLOW_DEFAULT`) and another user's stored value. The answer is one boolean of a policy decision; the app gets no data from it |
| `frameworks-base/0014-hide-private-space-creation-time.patch` | `PS-REV-17` (`PSP-008`) | `getUserCreationTime` answers for a hidden profile like for an id that does not exist, through the gate of `0006`, decided before the users lock |

Verification (2026-12-16):

- `0013`: `run-clipboard-default.sh` `OK (10 tests)`; with `PATCH=no13` the new test fails (`an app's copy does not
  reach the space`); seventeen deliberate defects, two of them of `0013` (no identity cleared, not restored), each end in
  an `AssertionError`. `typecheck-duress-frameworks.sh` on the scratch repository with `0007` and `0013`:
  `errors in base: 1, in head: 1` -> `OK`; `TC_PROBE_ALL=1` -> `FAILED`.
- `0014`: no host test of its own (the method is inside the service); type-check with `0006` and `0014` -> `OK`,
  `TC_PROBE_ALL=1` -> `FAILED`. The effect is measured by `PSP-008`, not run.
- `0006` to `0014` and Settings `0002`, `0003` apply in this order to a temporary index of the build tree
  (`frameworks/base` `ffb3bbd8c5db`, Settings `276f39733b3`).
- Landed by `git am` on 2026-12-16 (owner, no build), with `packages-apps-settings/0073` of `duress-unlock-decoy` after
  Settings `0002` and `0003`: build tree `frameworks/base` `48fb1cc5e772` on `ffb3bbd8c5db`, Settings `a2ffdb02d5f` on
  `276f39733b3` (series in `/srv/oblivios/landing-20261216-private-space-c/`); emulator tree `frameworks/base`
  `f9cf3ca16279` on `f033a2850b81`, Settings `c28b1616ca5` on `3a0f0b55f7f`. All clean after the landing, with equal tree
  hashes on both sides (`frameworks/base` `3d5135d83b2b`, Settings `83ca169d3237`). The added and removed lines of
  `ExtSettings.java` and `UserManagerService.java` equal those of the patches (their authoring bases lack the other
  changes of the same file); the other 17 files of `frameworks/base` and the 7 of Settings have the blobs the patches
  name. `image-contents.py` says `COMPLETE` for the emulator tree and the build tree. Not built. The review of `0013`
  and `0014` is not finished.

## Patch (`PSP-010`: files still busy after the key is removed)

`system-vold/0001-retry-busy-files-after-50-ms.patch`, base `system/vold` `5d36b77` (equal on the build and emulator
trees). `waitForBusyFiles` makes its first new removal try 50 ms after the eviction instead of 3200 ms and keeps
doubling to the same last wait of 51200 ms (ADR-464). Landed by `git am` on 2026-12-16 (owner, no build): build tree
`system/vold` `a11eb0d` on `5d36b77` (series in `/srv/oblivios/landing-20261216-psp010/`), emulator tree `b02c757` on
`5d36b77`, both clean, tree `2ce7a6702769`. Not built.

- Cause `[measured]` (`PSP-010`, 2026-12-16): processes of the stopped user exit up to 19 ms after `vold` removes the
  CE key; the inodes they hold stay unlocked until the next try.
- It holds for every CE and DE key eviction, not only for Private Space. The first `Files still open` line stays.
- `clang -fsyntax-only` of `KeyUtil.cpp` with the flags of the emulator build: base 0 errors, patched 0, a planted
  error 1. No host test (one constant); the effect is measured by `PSP-010` on an image.
- `NOTICE`: `KeyUtil.cpp` of `system/vold` is counted as a modified file for the first time (with a header).

## Patches (Slice 4: `PS-11`, ADR-466)

| Patch | Project and base | Change |
| --- | --- | --- |
| `packages-apps-Settings/0004-add-compartments-row-to-private-space.patch` | Settings `a2ffdb02d5f` | A "Compartments" row on the Private Space settings page (`PsCompartmentsPrefController`): it starts `ExitAppsActivity` with `org.oblivios.exit.USER_ID` of the space, and is absent without a space or without the page of the system image |
| `packages-apps-Settings/0005-say-that-vpn-does-not-cover-private-space.patch` | on `0004` | A footer of its own, so that no translation of the upstream footer hides it: a VPN of the main profile does not cover Private space |
| `packages-modules-DnsResolver/0001-split-the-dns-cache-per-user.patch` | `packages/modules/DnsResolver` `bd3f795`, on the exit patches | An entry of the answer cache belongs to the user of the app that asked (`statp->uid / AID_USER_OFFSET`): userId in the entry, its hash and its comparison, so a pending request waits for the same user only |

- `frameworks-base/0015-ask-the-import-side-for-a-cross-user-drag.patch` (`frameworks/base` `48fb1cc5e772`): a drag of
  another user drops into a window only when the source may export and the target's user may import
  (`CrossUserDragGate`, asked in `DragState.isValidDropTarget`, once per user and drag); a window that intercepts global
  drags is unchanged. `test/run-drag-gate.sh` passes, fails without the patch and on five deliberate defects;
  type-check adds no error and the planted error fails. No device or emulator run.
- DnsResolver: `res_cache.cpp`, `res_send.cpp` and `ExitMaskList.cpp` pass a syntax-only compile with the module build's
  command and the planted error fails; without the patched header `res_send.cpp` does not compile. The new test
  `CachePartitionedByUser` is not compiled (no test target in the build tree's last build) and not run: the module build
  and `resolv_cache_unit_test` are its check. Not split: the reverse lookup `resolv_gethostbyaddr_from_cache` and
  `resolv_cache_get_expiration` have no caller outside tests.

- `test/run-compartments-row.sh`: the controller of `0004` against stubs passes; without the patch it fails; six
  deliberate defects each fail it. The controller compiles against the Settings class path of the build tree and a
  planted unknown method fails. XML and strings: the module build is the check.
- The info page of an app of another user gets no Compartments row: `privacy/exit`
  `packages-apps-Settings/0009`.
- Landed with `0015` to `0037` on 2026-12-17 (the branch section below); no image built.

## Patches (Slice 4: `PS-21`, `PS-23`)

Base: `frameworks/base` `63cefd4226a7` (build tree, 2026-12-17); `git apply --check` of both passes there.

| Patch | Change | Why it diverges from upstream |
| --- | --- | --- |
| `frameworks-base/0016-close-accessibility-input-to-a-private-space.patch` | While a window of a closed space is visible: no gesture injection (`onPerformGestureResult` false), no key to a service (the key goes on to the app), no DPAD, menu or headset-hook global action, and a new gesture goes past the touch explorer and the motion event observers (`PrivateSpaceMotionGate`, between them and magnification). `WindowManagerInternal.hasVisibleWindowOfUsers` answers, with the ownership test of `0011`. | Upstream attributes none of these to a window, so the window test of `0011` cannot stop them. |
| `frameworks-base/0017-no-accessibility-input-method-in-a-private-space.patch` | A client of a closed space gets no accessibility input method session and the services no input connection or `EditorInfo` of it: none is requested, a late one is finished, the services get `unbindInput`. | Upstream gives every IME client, also one of a profile, the input method sessions of the main user's services. |

Closed: a Private Space whose switch of `PS-16` (`0009`) is off. Two statements of the Slice 4 plan did not hold in
source and the patches differ from it: a `false` of `notifyKeyEvent` alone drops the key (`KeyboardInterceptor` ignores
it), and a `startInput` with nulls crashes a service in `EditorInfo#makeCompatible`, while the client app also hands its
input to the sessions itself (`InputMethodManager.invalidateInput`).

- `test/run-a11y-gate.sh`: `OK (41 checks)`; fourteen deliberate defects each end in an `AssertionError`.
- `test/run-a11y-input-wiring.sh <frameworks/base at the base>`: `OK (19 points)`; fails with `PATCH=none` and on
  nineteen deliberate defects. It reads text.
- Type-check (`typecheck-duress-frameworks.sh` with the `services.accessibility` jar on the class path and the unchanged
  `AccessibilitySecurityPolicy.java`, `AccessibilityWindowManager.java`, `ExtSettings.java` and `Settings.java` of the
  build tree compiled in both runs, since the jars of the last build predate `0009` and `0011`): base 4 errors, head 4,
  `OK`; with a planted error in every changed file it fails in each.
- `NOTICE`: `KeyEventDispatcher.java`, `AccessibilityInputFilter.java`, `AccessibilityServiceConnection.java`,
  `AccessibilityManagerService.java` and `InputMethodManagerService.java` are counted as modified files for the first
  time (all with a header); `PrivateSpaceMotionGate.java` is a created file.
- Not read: the order of passed-on keys on a device; behaviour with a touch exploration service on; an accessibility
  overlay of a service that lies over the space takes the touches itself, outside this gate.
- Landed with `0015` to `0037` on 2026-12-17 (the branch section below); the behaviour is `PSP-020` on an image.

## Patches (Slice 4: `PS-22`)

Base: `frameworks/base` `52d1101788db` (emulator tree, branch `oblivios-phase-c-emulator`, 2026-12-17); `git apply --check`
of both passes there. The build tree (`lynx`) is not read: its head is not checked.

| Patch | Change | Why it diverges from upstream |
| --- | --- | --- |
| `frameworks-base/0018-let-a-view-be-withheld-from-accessibility.patch` | `View.setWithheldFromAccessibility` (hidden): the view and everything below it is no node (`AccessibilityInteractionController.isShown`, `ViewGroup.addChildrenForAccessibility`, which skips it and does not look through it, and `includeForAccessibility`, before the importance test), puts no text into an event (`View.dispatchPopulateAccessibilityEvent`, and the loop of `ViewGroup.dispatchPopulateAccessibilityEventInternal`), sends no event (`sendAccessibilityEventUncheckedInternal`) and announces no change (`notifyViewAccessibilityStateChangedIfNeeded`); `ToastPresenter.trySendAccessibilityEvent` sends nothing for it. A change of the flag is announced by the parent, so that a service drops what it cached. `WithheldViewTest` (coretests). | Upstream decides what a service sees by importance and data sensitivity, and a service that asks for the unimportant views, or an accessibility tool, sees the rest. Neither can hold back what a window of another user shows. |
| `frameworks-base/0019-withhold-private-space-notifications-from-accessibility.patch` | `PrivateSpaceA11y` (SystemUI): `isClosed` (a private profile whose switch of `PS-16` is off) and `apply` (sets the flag on a view, remembers it, and a content observer of the switch for every user applies a change to the views shown). Used for the notification row (`NotificationRowBinderImpl.updateRow`: shade, heads-up card and lock screen show this row), the status bar icon of a notification (`StatusBarIconView.setNotification`) and the toast (`ToastUI.showToast`). | The views of SystemUI belong to a window of user 0, so the window test of `0011` cannot tell whose they are. |

Closed: a Private Space whose switch of `PS-16` (`0009`) is off, as for `0008` and `0011`. Two points differ from the
Slice 4 plan: `ViewGroup.dispatchPopulateAccessibilityEventInternal` also needs the guard (a parent builds the text
of its event from its children, so a withheld child would otherwise put its text into the event of the shade), and the
content description of the icon is not emptied (the withheld icon is no node, so nothing reads it).

- `test/run-withheld-wiring.sh <frameworks/base at the base>`: `OK (18 points)`; fails with `PATCH=none` and on
  eighteen deliberate defects. It reads text.
- Type-check (`typecheck-duress-frameworks.sh` with `TC_CONTEXT` for the unchanged `ExtSettings.java` and `Settings.java`
  of the emulator tree and `TC_SYSTEMUI_CORE=1`, which compiles the changed `core/` files into the SystemUI run, since
  the jars of the last build lack the new `View` methods and predate `0009`): base 3 errors, head 3 (the jar gaps
  `withPerUserDefault` and `XmlPullParser`), `OK`; a planted error in `View.java` and in `PrivateSpaceA11y.java` fails
  it, and with a planted error in every changed file it fails in each.
- `NOTICE`: `View.java`, `ViewGroup.java`, `AccessibilityInteractionController.java`, `ToastPresenter.java`,
  `StatusBarIconView.java`, `ToastUI.java` and `NotificationRowBinderImpl.java` are counted as modified files for the
  first time (all with a header); `PrivateSpaceA11y.java` and `WithheldViewTest.java` are created files.
- Not run: `WithheldViewTest` (needs the module build of Task 9). Not read: the heads-up card and lock screen paths
  beyond the shared row class, a custom `AccessibilityDelegate` of a SystemUI view that overrides
  `sendAccessibilityEventUnchecked` (the default delegate calls the internal method), the media controls, bubbles,
  running-apps list and the microphone and camera indicator of SystemUI (the plan's open list), and a service that
  cached the text before the flag was set (the parent announces the change; the cache drop is not measured).
- Landed with `0015` to `0037` on 2026-12-17 (the branch section below); the behaviour is `PSP-021` on an image.

## Patches (Audit fixes: `PS-REV-19`..`PS-REV-36` and `PS-25`)

Base: `frameworks/base` `52d1101788db` (after `0015`..`0019`) and `packages/modules/DnsResolver` `bd3f795` (after `0001`),
branch `oblivios-phase-c-emulator` (2026-12-17). All patches apply cleanly via `git apply --check` on top of the
unlanded Slice 4 series.

| Patch | Findings | Change | Why it diverges from upstream |
| --- | --- | --- | --- |
| `frameworks-base/0020-allow-systemui-read-private-space-a11y-setting.patch` | `PS-REV-19` | Grants `read = KnownSystemPackage.SYSTEM_UI` on `Settings.Secure.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY`. | `0009` left the setting readable only by `Settings`; SystemUI's `PrivateSpaceA11y` (added in `0019`) needs read access to avoid failing closed even when the owner opts in. |
| `frameworks-base/0021-close-private-space-ams-ums-visibility-oracles.patch` | `PS-REV-20`, `PS-REV-21` | Adds `UserManagerInternal.hidesProfileFromCaller(callingUid, targetUserId)`, fail-closed gates `ActivityManagerService.isUserRunning`, and gates `UserManagerService.ensureCanModifyQuietMode` with `HiddenProfileGate.takeRemote()` + `hidesProfile`. | Closes the two remaining cross-user Private Space existence/unlock oracles in AMS and UMS. |
| `frameworks-base/0022-close-a11y-screenshot-and-queued-gestures.patch` | `PS-REV-22`, `PS-REV-23` | Adds `GLOBAL_ACTION_TAKE_SCREENSHOT` and `GLOBAL_ACTION_MEDIA_PLAY_PAUSE` to `PrivateSpaceA11yGate.closesGlobalAction`; adds `BooleanSupplier mIsClosedPrivateSpaceVisible` to `MotionEventInjector` (checked at injection and per-queued `MESSAGE_SEND_MOTION_EVENT` with `cancelBlockedInjectedEvents()` + `motionEvent.recycle()`), wired from `AccessibilityInputFilter`. | Prevents accessibility services from triggering global screenshots, media-key injection, or pre-queued gestures that fire after Private Space enters foreground. |
| `frameworks-base/0023-suppress-private-space-quiet-and-package-stats.patch` | `PS-REV-26` | Returns early in `UserManagerService.logQuietModeEnabled` for Private Space; filters/suppresses Private Space in `PackageMetrics` (`reportInstallationStats`, `onUninstallSucceeded`, `onVerificationFailed`, `onDependencyInstallationFailure`, `reportComponentStateChanged`). | Suppresses logcat and statsd quiet-mode / package-install telemetry for Private Space (`PS-07`, `PS-19`). |
| `frameworks-base/0024-keep-private-space-quiet-mode-in-memory.patch` | `PS-REV-27` | Keeps Private Space `FLAG_QUIET_MODE` in memory only (skips `writeUserLP` on lock/unlock, calls `UserManager.invalidateCacheOnUserDataChanged`), normalizes `FLAG_QUIET_MODE` set on disk in `writeUserLP(UserData, OutputStream)`, and initializes non-partial Private Space with `FLAG_QUIET_MODE` on boot in `readUserLP` (ADR-481). | Eliminates the `users/<id>.xml` `mtime`/`ctime` forensic timestamp leak on every Private Space lock/unlock. |
| `frameworks-base/0025-update-private-profile-journey-logger-tests.patch` | `PS-REV-28` | Updates `UserJourneyLoggerTest` (`testCreatePrivateProfileUserJourney`, `testRemovePrivateProfileUserJourneyWithError`) to assert no event/journey atom. | Matches the intentional suppression of Private Space journey atoms (`0005`, `PS-19`). |
| `frameworks-base/0026-quiesce-and-lock-private-space-on-duress.patch` | `PS-REV-29` | Includes `info.isPrivateProfile()` in `RealUserQuiescer.resolveSystemAppSlotUserIds`; adds `UserManagerInternal.lockPrivateSpaceOnDuressAsync(parentUserId)` (`alwaysLockImmediately=true`) called in `DecoyProfileHelper.performDecoySwitch` after `quiesceUserApps` (ADR-481). | Ensures an unlocked Private Space is immediately frozen and asynchronously locked with CE key eviction on Duress Unlock without exceeding the ADR-274 0.85 s unlock budget. |
| `frameworks-base/0027-exclude-private-space-from-tripwire.patch` | `PS-REV-30` | Adds cached `isPrivateProfileUser` + `isExcludedUser` to `TripwireService` across lifecycle, touch-enqueue, decoy-mode/seed (undone by `0034`), and history-flush paths. | Prevents Tripwire from recording Private Space package names, UIDs, or access history (`PS-18`). |
| `frameworks-base/0034-serve-tripwire-decoys-to-a-private-space.patch` | `PS-REV-38` | `resolveDecoyMode` and `resolveDecoySeed` exclude decoy users only again. | An app of a Private Space is served decoys like any other app (owner, 2026-12-17); records and history still leave the space out. |
| `frameworks-base/0035-do-not-name-a-hidden-profile-in-handleincominguser.patch` | `PS-REV-39` | In `UserController.handleIncomingUser` a hidden profile does not count as the same profile group for the `INTERACT_ACROSS_PROFILES` branch and for the refusal text. | A refused caller reads the same text for the id of a Private Space and for an unused id (`PS-18`). |
| `frameworks-base/0036-send-a-channel-group-to-listeners-under-the-apps-user.patch` | `PS-REV-33` | `createNotificationChannelGroup` gives the listeners the app's user, not the caller's. | `0030` gates on that user: when Settings of user 0 edits a group of a space app, a listener of user 0 is not told (`PS-15`). |
| `frameworks-base/0037-hide-the-withheld-tree-check-from-the-public-API.patch` | `PS-REV-40` | The `@hide` tag of `View.isWithheldFromAccessibilityTree` starts its own line. | A tag behind other text is not read: the method of `0028` was public API and `check_current_api` failed the module build. |
| `frameworks-base/0038-keep-a-private-space-listener-in-its-space.patch` | `PSP-014` (ADR-462, `PS-15`) | A notification listener inside a Private Space reads that space only. | `ManagedServices.java` (`enabledAndUserMatches`), `PrivateSpaceListenerGate.java` (`deniesPrivateListener`) | `0008` gates the target; on the emulator image `2026121801` the listener copy inside the space still listed `pkg=android user=UserHandle{0}` and `user=UserHandle{-1}`, because `enabledAndUserMatches` returns `true` for `nid == USER_ALL` and for a current profile that `isProfileUser` finds none (user 0) before any space check. The new check runs first and returns `false` for a listener of a space that is neither `isSystem` nor `isSystemUi` and a target other than its own user. The type of the listener's user is read from the cached `UserInfo` of `UserProfiles` as in `0008`: a listener whose user is not in `mCurrentProfiles` is not recognised (not read how long that window lasts). `isSameUser` (assistants, hints) is not changed. Verified 2026-12-20: host test `bash privacy/private-space/test/run-listener-visibility.sh` `OK (11 tests)`, `PATCH=none` 22 errors, `MUTANT=1` to `13` each end in an `AssertionError`; `typecheck-duress-frameworks.sh` on 2 files `typecheck: OK`, `TC_PROBE_ALL=1` `typecheck: FAILED`. Landed 2026-12-20 on the emulator tree and the build tree; not built or run on an image. |
| `frameworks-base/0039-stop-strictmode-reporting-a-locked-user-removal.patch` | `PSP-006` (ADR-462, `PS-05`, `PS-06`) | After a removal no dropbox report names the user id or an app of the space. | `StrictMode.java` (`onCredentialProtectedPathAccess`), `LocaleManagerService.java` (`deleteOverrideLocaleConfig`) | `getAndDisableCredentialProtectedWhileLocked` (`StrictMode.java:1703-1717`), which `UserDataPreparer.destroyUserDataLI` calls (`:188`) to delete a locked user's data, only clears the policy mask; `VM_ANDROID_POLICY.onPathAccess` (`:2083-2106`) and `onCredentialProtectedPathAccess` never read it. On emulator `2026121801` (2026-12-20) the removal of a space gave 114 `system_server_strictmode` reports, 107 with `destroyUserDataLI:204` as first frame, naming `/data/system_ce/<id>/...`. `onCredentialProtectedPathAccess` now returns while `vmCredentialProtectedWhileLockedEnabled()` is false, and `deleteOverrideLocaleConfig` (the one report that named an app, 2026-12-18) disables the detection around its check and delete, as `destroyUserDataLI` does. `privacy/tripwire` `0008` does the same for `TripwireService.deleteHistoryFileLocked`. The change reaches every process whose VM policy has the detection off after it was on; it stays on for a process that enabled it and is not inside a guarded region. The disable is process-wide and not nested across threads (as upstream's): a report from another thread in the same window is lost. Verified 2026-12-20: type-check on the build server (3 files) `typecheck: OK`, planted-error control `typecheck: FAILED`; `git apply --check` on the build tree; `check-defects.py` `OK`. No host test: the hook needs the Android runtime. Not read: a service other than these that touches a CE path of a locked or removed user (the 4 reports at the lock of 2026-12-18 did not recur). Landed 2026-12-20 on the emulator tree and the build tree; not built or run. |
| `frameworks-base/0040-tell-a-service-overlay-by-its-entry-point.patch` | `PS-REV-44` (ADR-462, `PS-25`) | A service overlay of a display is told by the entry point that was called, not by a non-null callback. | `AccessibilityManagerService.java` (`attachAccessibilityOverlayToDisplayInternal` and its two senders) | `0033` read `callback != null` as "this is a service", but `AbstractAccessibilityServiceConnection.attachAccessibilityOverlayToDisplay` (`@RequiresNoPermission`) takes a null callback from any service, so such an overlay was reparented onto the system container `mA11yOverlayLayers` with `setTrustedOverlay(true)`, which `updatePrivateSpaceOverlayVisibility` never hides. The service entry now passes `serviceOverlay = true` and the system entry (`INTERNAL_SYSTEM_WINDOW`, magnification) `false`; the callback only carries the result. Verified 2026-12-20: `PS_REV=44 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=1` to `5` each fail; type-check of `0040` to `0043` on the build server `typecheck: OK`, `TC_PROBE_ALL=1` `typecheck: FAILED`; the pre-image blob of the file equals the build tree's. No JVM test reaches the service. Landed on the emulator tree on 2026-12-22 (owner; `git am` of `0040` to `0044`, head `frameworks/base` `f43f0a7a9cac`); no image built, the behaviour not run. |
| `frameworks-base/0041-hide-a-private-space-in-the-profile-permission.patch` | `PS-REV-45` (ADR-462, `PS-18`) | `ComputerEngine.enforceCrossUserOrProfilePermission` treats a profile that is hidden from the caller as outside the profile group. | `ComputerEngine.java` | `0035` closed this for `UserController.handleIncomingUser`; this method still took `isSameProfileGroup(callingUserId, userId)` at face value, so an `INTERACT_ACROSS_PROFILES` holder passed for the Private Space and the refusal text named the permission only for a real group member, which told the id of a space from an unused id (public `PackageManager.getPackagesForUid`). The group now counts only while `UserManagerInternal.hidesProfileFromCaller` (`0021`, the O4 caller classes of `HiddenProfileGate.mayKnow`) is false. The four callers are `getPackagesForUid` and `getPropertyAsUser` (`IPackageManagerBase.java:650`, `:715`) and the internal `queryIntentServicesInternal` and `getServiceInfo`. Not fixed here: those two call `mUserManager.exists(userId)` first, so an unused id answers with an empty result and the space with a refusal (`PS-REV-61`). Verified 2026-12-20: `PS_REV=45 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (4 points)`, `PATCH=none` fails, `MUTANT=6` to `9` each fail; type-check as for `0040`; the pre-image blob equals the build tree's. No JVM test reaches `ComputerEngine`. Landed on the emulator tree on 2026-12-22 (owner; `git am` of `0040` to `0044`, head `frameworks/base` `f43f0a7a9cac`); no image built, the behaviour not run. |
| `frameworks-base/0042-skip-withheld-views-in-a-focus-search.patch` | `PS-REV-46` (ADR-462, `PS-22`) | A view found by an accessibility focus search is tested like the start view before its node is made. | `AccessibilityInteractionController.java` (`focusSearchUiThread`) | `0018` put `!isWithheldFromAccessibilityTree()` into `isShown`, but `focusSearchUiThread` tested only `root`; `root.focusSearch(direction)` (`FocusFinder` does not know the flag) could return a withheld row next to it, and `createAccessibilityNodeInfo` does not test the flag, so a service read the row's text and actions. The result is now `nextView != null && isShown(nextView)`; `isVisibleToAccessibilityService` (data sensitivity) is not added, because upstream does not test it here. Every other `createAccessibilityNodeInfo` site of the file has an `isShown` test (read 2026-12-20). Verified 2026-12-20: `PS_REV=46 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (1 point)`, `PATCH=none` fails, `MUTANT=10`, `11` fail; type-check as for `0040`; the pre-image blob equals the build tree's. Not read: whether the shade rows of SystemUI are focusable for `FocusFinder` (a device row). Landed on the emulator tree on 2026-12-22 (owner; `git am` of `0040` to `0044`, head `frameworks/base` `f43f0a7a9cac`); no image built, the behaviour not run. |
| `frameworks-base/0043-owner-of-a-window-from-the-window-manager.patch` | `PS-REV-47` (ADR-462, `PS-16`) | The Private Space that owns an accessibility window is the one `WindowManagerInternal.isWindowOfUsers` names, the test the window list and the screenshot exclusion already use. | `AccessibilityWindowManager.java` (`addAccessibilityInteractionConnection`, `getPrivateSpaceUserOfWindowToken`), `AccessibilitySecurityPolicy.java` (`getPrivateSpaceUserIds`) | `0011` and `0029` recorded the owner of a window in `mPrivateSpaceWindowOwners` only when the user it is shown for (`mShowUserId`, the client's own user) or the calling user is a space, so the Exit app's `SpaceActivity` (`org.oblivios.exit`, user 0, `FLAG_SECURE`) and a window of a space task shown for user 0 were never recorded: their events, nodes, `takeScreenshotOfWindow` and `attachAccessibilityOverlayToWindow` were open although the window list hid them. The owner is now the first space of the caller's profile group for which `isWindowOfUsers(token, {space})` is true, read outside `mLock` as `getWindowOwnerUserId` is; the old two-value rule stays as the fall-back when the window manager does not know the token. All spaces are listed, whatever the owner's switch says, because the switch is read when a request is decided. Contract changes: every `FLAG_SECURE` window of `org.oblivios.exit` counts as a space window once a space exists, so a service of user 0 (TalkBack) gets no events or nodes of those pages unless the owner allows it, as it already got no window list entry; registration makes two more calls (`getProfiles`, `isWindowOfUsers`). An overlay that was attached while the switch was on and stays after it is turned off is `PS-REV-62`, fixed in `0044`. Verified 2026-12-20: `PS_REV=47 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=12` to `18` each fail; type-check as for `0040`; the pre-image blobs equal the build tree's. Not read: whether the window is in the window manager's map when its connection registers (the same assumption as `getWindowOwnerUserId`), and the lock order of `isWindowOfUsers` against `AccessibilityManagerService.mLock` (the call is made outside `mLock`). Landed on the emulator tree on 2026-12-22 (owner; `git am` of `0040` to `0044`, head `frameworks/base` `f43f0a7a9cac`); no image built, the behaviour not run. |
| `frameworks-base/0044-detach-the-overlays-of-a-closed-space.patch` | `PS-REV-62` (ADR-462, `PS-16`) | A service overlay on a window of a Private Space is detached when the owner closes the space to the services of the main user, not only refused for a new attach. | `AccessibilityWindowManager.java` (`mWindowOverlays`, `addWindowOverlayLocked`, `detachOverlaysOfBlockedWindows`, `onAccessibilityInteractionConnectionRemovedLocked`), `AbstractAccessibilityServiceConnection.java` (`attachAccessibilityOverlayToWindow`), `AccessibilityManagerService.java` (`updatePrivateSpaceOverlayVisibility`) | The window overlay of a service is a child of the window's own surface (`AccessibilityInteractionController.attachAccessibilityOverlayToWindowUiThread` reparents it under `mViewRootImpl.getSurfaceControl()`), so `updatePrivateSpaceOverlayVisibility`, which hides the container layers of the display overlays, never reached it, and `mOverlays` of the connection holds no window id. The window manager now lists the overlays per accessibility window id, the connection tells it after the remote attach, and `updatePrivateSpaceOverlayVisibility` calls `detachOverlaysOfBlockedWindows` when a space is closed: for each listed window that `isPrivateSpaceWindowBlockedLocked` names it hides, unparents and releases the overlays (the order of `detachAllOverlays`) under `mLock` and applies the transaction outside it. Contract changes: an overlay on a window of a closed space is gone and the service attaches again once the owner allows it, the service is not told; one more `mLock` section on the main handler for each visibility change of a space while one is closed; the entry of a window is dropped with its interaction connection like its owner (`ViewRootImpl` calls `ensureNoConnection` at window death and when accessibility is switched off, and a switch-off removes every service, whose `onRemoved` detaches its overlays). Verified 2026-12-20: `PS_REV=62 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (8 points)`, `PATCH=none` fails, `MUTANT=19` to `30` each fail; type-check of the commit on the build server `typecheck: OK` (one error in the base and the same one in the head), `TC_PROBE_ALL=1` `typecheck: FAILED`; `check-defects.py --repo` `OK`; the pre-image blobs equal the build tree's. No JVM test reaches the service; `AccessibilityWindowManagerTest` and `AccessibilitySecurityPolicyTest` use the changed classes and were not run. Open: the remote attach is asynchronous (`[verified-in-source]`: the call to the app's `ViewRootImpl` is one-way and the reparent runs on its UI thread). When the switch is turned off after the attach was sent and before that thread ran, the detach comes first, the app's reparent then puts the hidden overlay under the window, and the service, which holds the handle, can show it again (`[assumption]`: the hidden flag survives the reparent). A detach after the app's `OVERLAY_RESULT_SUCCESS` is not written; the case is `PS-REV-64` (MINOR, open). Not read: the SurfaceFlinger side of `reparent(null)` and `release()` (the same calls as `detachAllOverlays`). Landed on the emulator tree on 2026-12-22 (owner; `git am` of `0040` to `0044`, head `frameworks/base` `f43f0a7a9cac`); no image built, the behaviour not run. |
| `frameworks-base/0040-tell-a-service-overlay-by-its-entry-point.patch` | `PS-REV-44` (ADR-462, `PS-25`) | A service overlay of a display is told by the entry point that was called, not by a non-null callback. | `AccessibilityManagerService.java` (`attachAccessibilityOverlayToDisplayInternal` and its two senders) | `0033` read `callback != null` as "this is a service", but `AbstractAccessibilityServiceConnection.attachAccessibilityOverlayToDisplay` (`@RequiresNoPermission`) takes a null callback from any service, so such an overlay was reparented onto the system container `mA11yOverlayLayers` with `setTrustedOverlay(true)`, which `updatePrivateSpaceOverlayVisibility` never hides. The service entry now passes `serviceOverlay = true` and the system entry (`INTERNAL_SYSTEM_WINDOW`, magnification) `false`; the callback only carries the result. Verified 2026-12-20: `PS_REV=44 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=1` to `5` each fail; type-check of `0040` to `0043` on the build server `typecheck: OK`, `TC_PROBE_ALL=1` `typecheck: FAILED`; the pre-image blob of the file equals the build tree's. No JVM test reaches the service. Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0041-hide-a-private-space-in-the-profile-permission.patch` | `PS-REV-45` (ADR-462, `PS-18`) | `ComputerEngine.enforceCrossUserOrProfilePermission` treats a profile that is hidden from the caller as outside the profile group. | `ComputerEngine.java` | `0035` closed this for `UserController.handleIncomingUser`; this method still took `isSameProfileGroup(callingUserId, userId)` at face value, so an `INTERACT_ACROSS_PROFILES` holder passed for the Private Space and the refusal text named the permission only for a real group member, which told the id of a space from an unused id (public `PackageManager.getPackagesForUid`). The group now counts only while `UserManagerInternal.hidesProfileFromCaller` (`0021`, the O4 caller classes of `HiddenProfileGate.mayKnow`) is false. The four callers are `getPackagesForUid` and `getPropertyAsUser` (`IPackageManagerBase.java:650`, `:715`) and the internal `queryIntentServicesInternal` and `getServiceInfo`. Not fixed here: those two call `mUserManager.exists(userId)` first, so an unused id answers with an empty result and the space with a refusal (`PS-REV-61`). Verified 2026-12-20: `PS_REV=45 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (4 points)`, `PATCH=none` fails, `MUTANT=6` to `9` each fail; type-check as for `0040`; the pre-image blob equals the build tree's. No JVM test reaches `ComputerEngine`. Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0042-skip-withheld-views-in-a-focus-search.patch` | `PS-REV-46` (ADR-462, `PS-22`) | A view found by an accessibility focus search is tested like the start view before its node is made. | `AccessibilityInteractionController.java` (`focusSearchUiThread`) | `0018` put `!isWithheldFromAccessibilityTree()` into `isShown`, but `focusSearchUiThread` tested only `root`; `root.focusSearch(direction)` (`FocusFinder` does not know the flag) could return a withheld row next to it, and `createAccessibilityNodeInfo` does not test the flag, so a service read the row's text and actions. The result is now `nextView != null && isShown(nextView)`; `isVisibleToAccessibilityService` (data sensitivity) is not added, because upstream does not test it here. Every other `createAccessibilityNodeInfo` site of the file has an `isShown` test (read 2026-12-20). Verified 2026-12-20: `PS_REV=46 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (1 point)`, `PATCH=none` fails, `MUTANT=10`, `11` fail; type-check as for `0040`; the pre-image blob equals the build tree's. Not read: whether the shade rows of SystemUI are focusable for `FocusFinder` (a device row). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0043-owner-of-a-window-from-the-window-manager.patch` | `PS-REV-47` (ADR-462, `PS-16`) | The Private Space that owns an accessibility window is the one `WindowManagerInternal.isWindowOfUsers` names, the test the window list and the screenshot exclusion already use. | `AccessibilityWindowManager.java` (`addAccessibilityInteractionConnection`, `getPrivateSpaceUserOfWindowToken`), `AccessibilitySecurityPolicy.java` (`getPrivateSpaceUserIds`) | `0011` and `0029` recorded the owner of a window in `mPrivateSpaceWindowOwners` only when the user it is shown for (`mShowUserId`, the client's own user) or the calling user is a space, so the Exit app's `SpaceActivity` (`org.oblivios.exit`, user 0, `FLAG_SECURE`) and a window of a space task shown for user 0 were never recorded: their events, nodes, `takeScreenshotOfWindow` and `attachAccessibilityOverlayToWindow` were open although the window list hid them. The owner is now the first space of the caller's profile group for which `isWindowOfUsers(token, {space})` is true, read outside `mLock` as `getWindowOwnerUserId` is; the old two-value rule stays as the fall-back when the window manager does not know the token. All spaces are listed, whatever the owner's switch says, because the switch is read when a request is decided. Contract changes: every `FLAG_SECURE` window of `org.oblivios.exit` counts as a space window once a space exists, so a service of user 0 (TalkBack) gets no events or nodes of those pages unless the owner allows it, as it already got no window list entry; registration makes two more calls (`getProfiles`, `isWindowOfUsers`). An overlay that was attached while the switch was on and stays after it is turned off is `PS-REV-62`, fixed in `0044`. Verified 2026-12-20: `PS_REV=47 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=12` to `18` each fail; type-check as for `0040`; the pre-image blobs equal the build tree's. Not read: whether the window is in the window manager's map when its connection registers (the same assumption as `getWindowOwnerUserId`), and the lock order of `isWindowOfUsers` against `AccessibilityManagerService.mLock` (the call is made outside `mLock`). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0044-detach-the-overlays-of-a-closed-space.patch` | `PS-REV-62` (ADR-462, `PS-16`) | A service overlay on a window of a Private Space is detached when the owner closes the space to the services of the main user, not only refused for a new attach. | `AccessibilityWindowManager.java` (`mWindowOverlays`, `addWindowOverlayLocked`, `detachOverlaysOfBlockedWindows`, `onAccessibilityInteractionConnectionRemovedLocked`), `AbstractAccessibilityServiceConnection.java` (`attachAccessibilityOverlayToWindow`), `AccessibilityManagerService.java` (`updatePrivateSpaceOverlayVisibility`) | The window overlay of a service is a child of the window's own surface (`AccessibilityInteractionController.attachAccessibilityOverlayToWindowUiThread` reparents it under `mViewRootImpl.getSurfaceControl()`), so `updatePrivateSpaceOverlayVisibility`, which hides the container layers of the display overlays, never reached it, and `mOverlays` of the connection holds no window id. The window manager now lists the overlays per accessibility window id, the connection tells it after the remote attach, and `updatePrivateSpaceOverlayVisibility` calls `detachOverlaysOfBlockedWindows` when a space is closed: for each listed window that `isPrivateSpaceWindowBlockedLocked` names it hides, unparents and releases the overlays (the order of `detachAllOverlays`) under `mLock` and applies the transaction outside it. Contract changes: an overlay on a window of a closed space is gone and the service attaches again once the owner allows it, the service is not told; one more `mLock` section on the main handler for each visibility change of a space while one is closed; the entry of a window is dropped with its interaction connection like its owner (`ViewRootImpl` calls `ensureNoConnection` at window death and when accessibility is switched off, and a switch-off removes every service, whose `onRemoved` detaches its overlays). Verified 2026-12-20: `PS_REV=62 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (8 points)`, `PATCH=none` fails, `MUTANT=19` to `30` each fail; type-check of the commit on the build server `typecheck: OK` (one error in the base and the same one in the head), `TC_PROBE_ALL=1` `typecheck: FAILED`; `check-defects.py --repo` `OK`; the pre-image blobs equal the build tree's. No JVM test reaches the service; `AccessibilityWindowManagerTest` and `AccessibilitySecurityPolicyTest` use the changed classes and were not run. Open: the remote attach is asynchronous (`[verified-in-source]`: the call to the app's `ViewRootImpl` is one-way and the reparent runs on its UI thread). When the switch is turned off after the attach was sent and before that thread ran, the detach comes first, the app's reparent then puts the hidden overlay under the window, and the service, which holds the handle, can show it again (`[assumption]`: the hidden flag survives the reparent). A detach after the app's `OVERLAY_RESULT_SUCCESS` is not written; the case is `PS-REV-64` (MINOR, open). Not read: the SurfaceFlinger side of `reparent(null)` and `release()` (the same calls as `detachAllOverlays`). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0045-gate-listener-cancel-all-on-visibility.patch` | `PS-REV-48` (ADR-462, `PS-15`) | `NotificationListenerService.cancelAllNotifications()` cancels only active, enqueued and snoozed notifications visible to the listener under `isVisibleToListener`. | `NotificationManagerService.java` (`cancelNotificationsFromListener`, `cancelAllLocked`, `cancelAllNotificationsByListLocked`, `cancelSnoozedForListenerLocked`, `maybeNotifySystemUiListenerLifetimeExtendedListLocked`), `SnoozeHelper.java` (`cancelByKeys`) | `cancelNotificationsFromListener(token, null)` passed only `String listenerName` to `cancelAllNotificationsByListLocked` and called `mSnoozeHelper.cancel(userId, includeCurrentProfiles)`, so a user-0 listener dismissed unlocked Private Space active/enqueued/snoozed notifications and a Private Space listener dismissed user-0 and `USER_ALL` notifications (`0038`, `PSP-014`). `ManagedServiceInfo` is now passed to `cancelAllNotificationsByListLocked`, `cancelSnoozedForListenerLocked` (which reads `mSnoozeHelper.getSnoozed()`, filters under `mNotificationLock` outside `SnoozeHelper.mLock`, and cancels only matched keys via `SnoozeHelper.cancelByKeys`), and `maybeNotifySystemUiListenerLifetimeExtendedListLocked`, and the rapid-clear loop skips non-visible records. `onClearAll` and `cancelAllNotificationsInt` pass `null` and keep existing behavior. Verified 2026-12-20: `PS_REV=48 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (8 points)`, `PATCH=none` fails, `MUTANT=31` to `40` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. No JVM test reaches `NotificationManagerService`; `NotificationManagerServiceTest` and `SnoozeHelperTest` were not run. Build-server type-check of `0045` to `0049` (8 files): `typecheck: OK` (`errors in base: 5, in head: 5`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 8 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0046-make-strictmode-ce-suppression-per-thread.patch` | `PS-REV-49` (ADR-462, `PSP-006`) | `StrictMode` CE-while-locked suppression is scoped per thread via `ThreadLocal<Boolean>` instead of toggling the process-wide `sVmPolicy.mask` bit. | `StrictMode.java` (`sCredentialProtectedWhileLockedSuppressed`, `getAndDisableCredentialProtectedWhileLocked`, `enableCredentialProtectedWhileLocked`, `setVmPolicy`, `vmCredentialProtectedWhileLockedEnabled`) | During `pm remove-user <P>`, `UserDataPreparer.destroyUserDataLI`, `TripwireService.deleteHistoryFileLocked` (`BackgroundThread`), and `LocaleManagerService.deleteOverrideLocaleConfig` (`PackageMonitor` handler) run concurrently; clearing and restoring one global bit in `sVmPolicy.mask` allowed the first finishing thread to re-enable detection while another thread was still deleting `/data/system_ce/<P>`, producing dropbox reports naming the removed user. Suppression now lives in `ThreadLocal<Boolean> sCredentialProtectedWhileLockedSuppressed`, honored by `vmCredentialProtectedWhileLockedEnabled()` (and thus `onCredentialProtectedPathAccess`), cleared on `enableCredentialProtectedWhileLocked()` and `setVmPolicy()`; same-thread re-entry still returns `false` and unpaired `enableCredentialProtectedWhileLocked()` still enables the VM bit (preserving `StrictModeTest.testCredentialProtectedWhileLockedMask`), while unrelated threads keep full StrictMode detection. Verified 2026-12-20: `PS_REV=49 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (6 points)`, `PATCH=none` fails, `MUTANT=41` to `47` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. `StrictModeTest` was read and not run on Android. Build-server type-check of `0045` to `0049` (8 files): `typecheck: OK` (`errors in base: 5, in head: 5`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 8 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0047-flush-private-space-dns-cache-on-user-stopped.patch` | `PS-REV-50` (ADR-481, `PS-REV-35`) | `UserManagerService.LifeCycle.onUserStopped` flushes Private Space DNS entries in `netd` after user processes have terminated on lock and removal. | `UserManagerService.java` (`LifeCycle.onUserStopped`) | `setQuietModeEnabled` and `removeUserUnchecked` called `flushPrivateSpaceDnsCache(userId)` before `UserController.finishUserStopped` ran `stopPackagesOfStoppedUser`, so a Private Space app resolving a hostname during shutdown could repopulate `netd`'s cache after the flush. `LifeCycle.onUserStopped` now runs after `stopPackagesOfStoppedUser`, checks `user != null ? user.info.isPrivateProfile() : mUms.mRecentlyRemovedPrivateIds.contains(userId)` under `mUsersLock` (handling both lock and removal without false-matching recycled IDs), and calls `flushPrivateSpaceDnsCache(userId)` outside `mUsersLock`; existing early flushes stay for already-stopped removal. Verified 2026-12-20: `PS_REV=50 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (2 points)`, `PATCH=none` fails, `MUTANT=48` to `53` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. No JVM test reaches `UserManagerService.LifeCycle`. Build-server type-check of `0045` to `0049` (8 files): `typecheck: OK` (`errors in base: 5, in head: 5`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 8 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0048-evict-delayed-locked-private-space-on-duress.patch` | `PS-REV-51` (ADR-481, `PS-REV-29`) | `UserManagerService.LocalService.lockPrivateSpaceOnDuressAsync` and `UserController` evict Private Space CE keys on Duress Unlock both when delayed locking already completed and when a delayed-locking stop is still in flight (`STATE_STOPPING`/`STATE_SHUTDOWN`). | `UserManagerService.java` (`LocalService.lockPrivateSpaceOnDuressAsync`), `UserController.java` (`stopSingleUserLU`, `finishUserStopped`), `UserState.java` (`forceLockOnStop`, `setState`) | `0026` returned early whenever `isQuietModeEnabledUnchecked(privateProfileUserId)` was `true`, so when the owner disabled `End session immediately on lock` (`DISALLOW_DELAYED_LOCKING_ON_USER_STOP = 0`), locked Private Space (quiet mode true, CE key still in RAM), and unlocked with the Duress PIN, `lockPrivateSpaceOnDuressAsync` did nothing and the CE key stayed in RAM. It now checks `!isQuietModeEnabledUnchecked(privateProfileUserId) || ceUnlocked` with `ceUnlocked = StorageManager.isCeStorageUnlocked(privateProfileUserId)` (defaulting to `true` on `RuntimeException`), calling `setQuietModeEnabledAsync(..., true, ..., new QuietModeEnabledParams(true))`. In addition (Batch 1 delta review Defect #1), `UserController.stopSingleUserLU` sets `uss.forceLockOnStop = true` whenever `allowDelayedLocking` is `false` while `uss != null`, `finishUserStopped` honors `uss.forceLockOnStop` to force `allowDelayedLocking = false`, and `UserState.setState` clears `forceLockOnStop` outside `STATE_STOPPING`/`STATE_SHUTDOWN` — closing the in-flight race where screen-lock auto-lock (`stopUserWithDelayedLocking`) is still draining broadcasts when Duress PIN is entered. Depends on `0047` (same `UserManagerService.java`). Verified 2026-12-20: `PS_REV=51 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (7 points)`, `PATCH=none` fails, `MUTANT=54..59, 69..72` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0045` to `0049` (8 files): `typecheck: OK` (`errors in base: 5, in head: 5`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 8 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0049-suppress-private-space-install-metrics-and-security-log.patch` | `PS-REV-52` (ADR-481, `PS-REV-26`) | `PackageMetrics` and `PackageInstallerSession` suppress statsd atoms for verification, dependency, and dataloader/incremental installs targeting Private Space and gate `reportInstallationToSecurityLog` on Private Space. | `PackageMetrics.java` (`isPrivateProfileUser`, `onVerificationFailed`, `onDependencyInstallationFailure`, `reportInstallationToSecurityLog`), `PackageInstallerSession.java` (`handleDependencyResolutionFailure`, `logDataLoaderInstallationSession`) | `0023` checked only `installerPackageUid` in `onVerificationFailed` and `onDependencyInstallationFailure`, missing `verifyingSession.getUser()` and `PackageInstallerSession.userId` when `adb install --user <P>` or a user-0 installer failed verification or shared-library resolution; `onInstallSucceed()` also called `reportInstallationToSecurityLog` without checking Private Space; and `PackageInstallerSession.logDataLoaderInstallationSession` (Batch 1 delta review Defect #2) emitted `PACKAGE_INSTALLER_V2_REPORTED` with Private Space `packageName` and `packageUid`. All four paths now fail closed when `UserManagerInternal` is null and suppress when target `userId`, installer's user, or all `newUsers` belong to a Private Space; `PackageInstallerSession.handleDependencyResolutionFailure` (only caller) passes `userId`. Verified 2026-12-20: `PS_REV=52 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=60..68, 73..75` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0045` to `0049` (8 files): `typecheck: OK` (`errors in base: 5, in head: 5`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 8 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0050-isolate-private-space-in-cross-profile-apps.patch` | `PS-REV-53` (ADR-462, `PS-18`) | `CrossProfileAppsServiceImpl` excludes hidden profiles (Private Space) in both directions across all profile-id lookups and `isSameProfileGroup`. | `CrossProfileAppsServiceImpl.java` (`getCrossProfileIds`, `isHiddenProfile`, `isSameProfileGroup`, and all five `getProfileIdsExcludingHidden` callers) | `UserManagerService.getProfileIdsExcludingHidden(userId, enabled)` only excludes hidden candidate profiles and still returned parent/work profiles when the queried `userId` itself was a Private Space (`UserManagerService.java:2199`), letting a Private Space app enumerate user-0 packages via `getTargetUserProfiles()` and launch user-0 activities via `startMainActivity`/`startActivityAsUser`, and `isSameProfileGroup` treated hidden profiles as part of the group (`CrossProfileAppsServiceImpl.java:736`). All five profile-id lookups now route through `getCrossProfileIds` (returning `int[0]` for hidden profiles) and `isSameProfileGroup` returns `false` when either user is hidden, preserving `CrossProfileAppsServiceImplTest` mocks when `UserManagerInternal` is absent. Verified 2026-12-20: `PS_REV=53 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (8 points)`, `PATCH=none` fails, `MUTANT=76..82` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0050` to `0054` (13 files: 12 services, 1 SystemUI): `typecheck: OK` (`errors in base: 1, in head: 1`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 13 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0051-gate-is-ce-storage-unlocked-on-hidden-profile.patch` | `PS-REV-63` (ADR-462, `PS-18`) | `StorageManagerService.isCeStorageUnlocked` returns `false` to Binder callers for hidden profiles (Private Space), matching an unused user id, while internal callers keep the full answer via `isCeStorageUnlockedInternal`. | `StorageManagerService.java` (`isCeStorageUnlocked`, `isCeStorageUnlockedInternal`, and its four internal callers) | `IStorageManager.isCeStorageUnlocked(userId)` had no permission or hidden-profile check, letting any unprivileged user-0 app probe whether a Private Space exists and is currently unlocked. The four in-process callers (`movePrimaryStorage`, `lockCeStorage`, `mkdirs`, `getVolumeList`) now call `isCeStorageUnlockedInternal` directly (avoiding calling `UserManagerInternal` under `mLock`), while Binder `isCeStorageUnlocked` checks `UserManagerInternal.hidesProfileFromCaller(Binder.getCallingUid(), userId)` outside `mLock` and fails closed (`false`) for non-system/root callers if `UserManagerInternal` is absent. Verified 2026-12-20: `PS_REV=63 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (7 points)`, `PATCH=none` fails, `MUTANT=83..89` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0050` to `0054` (13 files: 12 services, 1 SystemUI): `typecheck: OK` (`errors in base: 1, in head: 1`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 13 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0052-gate-window-transformation-spec-on-private-space.patch` | `PS-REV-65` (ADR-462, `PS-16`) | `AccessibilityManagerService.getWindowTransformationSpec` returns the same identity matrix and nop `MagnificationSpec` as an unknown window for Private Space windows queried by non-system cross-user callers. | `AccessibilityManagerService.java` (`getWindowTransformationSpec`) | `IAccessibilityManager.getWindowTransformationSpec(windowId)` is `@RequiresNoPermission` and returned the real transformation matrix and `MagnificationSpec` of any window, leaking Private Space window existence and geometry. It now reads Private Space ownership (`getPrivateSpaceOwnerOfWindowLocked`, covering `SpaceActivity` via `0043`) and `isPrivateSpaceWindowBlockedLocked` under `mLock`, checks `UserManagerInternal.hidesProfileFromCaller` outside `mLock` for non-system/root/self callers (failing closed on null `UserManagerInternal`), and returns an identity `float[9]` plus nop `MagnificationSpec` matching `AccessibilityController.getWindowTransformationMatrixAndMagnificationSpec(null)`. Depends on `0040`, `0043`, `0044` for `SpaceActivity` ownership coverage. Verified 2026-12-20: `PS_REV=65 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=90..95` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0050` to `0054` (13 files: 12 services, 1 SystemUI): `typecheck: OK` (`errors in base: 1, in head: 1`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 13 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0053-hide-private-space-in-pm-exists-before-permission.patch` | `PS-REV-61` (ADR-462, `PS-18`) | All 30 `mUserManager.exists(userId)`-before-permission sites across `ComputerEngine` (18), `PackageManagerService` (7), and `ResolveIntentHelper` (5) treat a hidden profile identically to a non-existent user. | `ComputerEngine.java`, `PackageManagerService.java`, `ResolveIntentHelper.java` | Checking `mUserManager.exists(userId)` before `enforceCrossUser[OrProfile]Permission` (or `setEnabledSettings`/`updateFlagsForResolve`) let an unprivileged user-0 app tell a Private Space userId (throws `SecurityException`) from an unused userId (returns empty/null/`-1`/`DISABLED` or `"User doesn't exist"`). Each class now uses `isUserVisibleToCaller(callingUid, userId)` (`mUserManager.exists(userId)` plus `!umi.hidesProfileFromCaller(callingUid, userId)`), returning the exact `!exists` result for hidden profiles while preserving Recents child-profile access (`getActivityInfoInternal`, `getApplicationInfoInternal`), `forceAllowCrossUser` (`getInstalledApplications`), explicit Share cross-user URI grants (`resolveContentProvider`, gating after `checkAuthorityGrants` and before `enforceCrossUserPermission`), and `forSend` `queryingUid` (`queryIntentReceiversInternal`). Also covers five sibling sites found in the same pass (`setApplicationEnabledSetting`, `setComponentEnabledSetting`, `setComponentEnabledSettings`, `resolveServiceInternal`, `queryIntentContentProvidersInternal`). Depends on `0041` (`ComputerEngine.java`). Verified 2026-12-20: `PS_REV=61 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (11 points)`, `PATCH=none` fails, `MUTANT=96..103` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0050` to `0054` (13 files: 12 services, 1 SystemUI): `typecheck: OK` (`errors in base: 1, in head: 1`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 13 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0054-remove-sync-ipc-under-locks-and-hot-paths.patch` | `PS-REV-54` (ADR-462, `PS-14`, `PS-16`, `PS-22`, `PS-23`) | Remove synchronous SettingsProvider, WindowManager, and UserManager IPC from core system-server locks (`mGlobalLock`, `ImfLock.class`, `AccessibilityManagerService.mLock`) and input/SystemUI hot paths. | `DragDropController.java`, `DragState.java`, `WindowManagerInternal.java`, `WindowManagerService.java`, `InputMethodManagerService.java`, `AccessibilitySecurityPolicy.java`, `AccessibilityManagerService.java`, `PrivateSpaceA11y.java` | Preloads `CrossProfileClipboardAccessSettings` in `DragDropController.performDrag` outside `mService.mGlobalLock` (failing closed on miss in `DragState.isImportAllowed`); caches `PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY` via `SecureSettingsChangeCallback` outside `ImfLock.class` in `InputMethodManagerService` and outside `mLock` in `AccessibilitySecurityPolicy` (using `UserManagerInternal` in-process lookups, failing closed with deduplicated async refresh on miss, and evicting on user removal); mirrors visible Private Space windows in `WindowManagerService`'s volatile `mHasVisiblePrivateSpaceWindow` (`WindowManagerInternal.hasVisiblePrivateSpaceWindow`) paired with `AccessibilityManagerService.mHasClosedPrivateSpace` so `isClosedPrivateSpaceVisible()` on the input thread (`PrivateSpaceMotionGate`) is lock-free and IPC-free; fast-paths `userId <= USER_SYSTEM` in `PrivateSpaceA11y` (skipping `UserManager` IPC and `sViews` insertion, removing recycled user-0 views from `sViews`) and caches per-user closed state cleared on observer change and `ACTION_USER_REMOVED`. Depends on `0040`, `0043`, `0044`, `0052`. Verified 2026-12-20: `PS_REV=54 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (18 points)`, `PATCH=none` fails, `MUTANT=104..115` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Build-server type-check of `0050` to `0054` (13 files: 12 services, 1 SystemUI): `typecheck: OK` (`errors in base: 1, in head: 1`), `TC_PROBE_ALL=1` `typecheck: FAILED` (all 13 files). Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0055-guard-null-ime-client-and-fail-closed-systemui-a11y.patch` | `PS-REV-55` (ADR-462, `PS-22`, `PS-23`) | Guard null `userData.mCurClient` in `InputMethodManagerService` and fail closed on `RuntimeException` in `PrivateSpaceA11y.isClosed`. | `InputMethodManagerService.java`, `PrivateSpaceA11y.java` | `attachNewInputLocked` and `attachNewAccessibilityLocked` passed `userData.mCurClient` directly to `isClientOfClosedPrivateSpaceLocked` without null checks, and `PrivateSpaceA11y.isClosed` could propagate `RuntimeException` from `UserManager`/`SettingsProvider` on SystemUI's main thread. Both call sites and `isClientOfClosedPrivateSpaceLocked(@Nullable ClientState)` now guard null `cs`, and `PrivateSpaceA11y.isClosed` catches `RuntimeException` and returns `true` (withheld, uncached). Depends on `0054`. Verified 2026-12-20: `PS_REV=55 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (4 points)`, `PATCH=none` fails, `MUTANT=116..119` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Landing and module build: "Delta review and its fixes". |
| `packages-apps-Settings/0006-guard-null-private-space-handle-in-ps-bool-pref.patch` | `PS-REV-56` (ADR-462, `PS-10`, `PS-16`) | `PsBoolSettingPrefController` falls back to `ctx.getUser()` when no Private Space exists instead of throwing NPE in `BoolSettingPrefController`, and blocks availability and writes unless `user` matches the live Private Space handle. | `PsBoolSettingPrefController.java` | Settings search indexing instantiates `PreferenceController`s even when no Private Space exists, where `PrivateSpaceMaintainer.getPrivateProfileHandle()` returns `null` and `BoolSettingPrefController`'s `ctx.createContextAsUser(user, 0)` threw NPE. `resolveUserHandle` now falls back to `ctx.getUser()`, and both `getAvailabilityStatus()` and `setChecked()` require `privateSpaceUserHandle != null && privateSpaceUserHandle.equals(user)`. Verified 2026-12-20: `git apply --check` clean against live Settings tree; `check-defects.py --repo` `OK`. Not built or run on device. |
| `frameworks-base/0056-recycle-queued-motion-events-on-cancel.patch` | `PS-REV-58` (ADR-462, `PS-21`) | `MotionEventInjector` tracks queued `MESSAGE_SEND_MOTION_EVENT` `MotionEvent`s and recycles them when `cancelBlockedInjectedEvents` or `cancelAnyPendingInjectedEvents` removes pending messages. | `MotionEventInjector.java` | Dropping `MESSAGE_SEND_MOTION_EVENT` via `mHandler.removeMessages` left the `MotionEvent` objects inside removed `Message.obj` unrecycled. `mQueuedEvents` now records each queued event, removes it upon dequeue in `handleMessage`, and recycles and clears remaining events in `recycleQueuedEvents()`. Verified 2026-12-20: `PS_REV=58 bash privacy/private-space/test/run-audit-2-wiring.sh <frameworks/base>` `OK (5 points)`, `PATCH=none` fails, `MUTANT=120..123` each fail; `fails-before.py` `OK`; `check-defects.py --repo` `OK`. Landing and module build: "Delta review and its fixes". |
| `frameworks-base/0028-harden-private-space-a11y-and-withheld-view.patch` | `PS-REV-31` | Guards null `context`/`view`/`userManager`/`appContext`/`WeakHashMap` entries in `PrivateSpaceA11y`; switches `View.dispatchPopulateAccessibilityEvent` and `View.includeForAccessibility` to `isWithheldFromAccessibilityTree()`; adds descendant regression test in `WithheldViewTest`. | Prevents SystemUI NPEs and closes the descendant-of-withheld-parent accessibility traversal gap (`PS-22`). |
| `frameworks-base/0029-align-a11y-window-ownership-and-javadoc.patch` | `PS-REV-25`, `PS-REV-32`, `PS-REV-36` | Adds `WindowManagerInternal.isWindowOfUsers(IBinder, int[])`; extends `WindowManagerService.isWindowOfUsers` to cover `FLAG_SECURE` `org.oblivios.exit` windows (`SpaceActivity`) when a closed space exists; updates `AccessibilityWindowManager` to use it and restores Javadoc attachment on `onAccessibilityInteractionConnectionRemovedLocked`. | Closes `SpaceActivity` screen-capture/window leaks and aligns `AccessibilityWindowManager` ownership with WM. |
| `frameworks-base/0030-gate-notification-channel-callbacks-by-target-user.patch` | `PS-REV-33` | Gates `NotificationManagerService.notifyNotificationChannelChanged` and `notifyNotificationChannelGroupChanged` on the target `user` parameter (falling back to calling user only when null). | Prevents system-UID channel mutations on Private Space from bypassing the listener visibility gate. |
| `frameworks-base/0031-fix-extsettings-private-profile-log-message.patch` | `PS-REV-34` | Fixes `ExtSettings.isPrivateProfileUser` fallback warning text. | Avoids misleading diagnostics. |
| `frameworks-base/0032-flush-private-space-dns-cache-on-lock.patch` | `PS-REV-35` | Adds `UserManagerService.flushPrivateSpaceDnsCache(userId)` invoking `dnsresolver` `flushNetworkCache` with sentinel `-(1000 + userId)` on Private Space lock and removal (ADR-481). | Purges Private Space DNS entries from `netd` immediately on lock/removal. |
| `frameworks-base/0033-hide-overlays-over-private-space-windows.patch` | `PS-25` | Tracks visible Private Space and `SpaceActivity` windows in `WindowManagerService` to hide cross-user non-system overlays (`TYPE_APPLICATION_OVERLAY`, `TYPE_SYSTEM_ALERT`, `TYPE_TOAST`) and third-party `TYPE_ACCESSIBILITY_OVERLAY` windows (`WindowState.setForceHideAccessibilityOverlayForPrivateSpace`), gates `AbstractAccessibilityServiceConnection.attachAccessibilityOverlayToDisplay`, and hides a per-display third-party `mServiceA11yOverlayLayers` `SurfaceControl` container in `AccessibilityManagerService` while keeping system overlays (magnification) unaffected (ADR-481). | Prevents tapjacking and visual/input overlays from main-user apps or third-party accessibility services over Private Space windows. |
| `packages-modules-DnsResolver/0002-isolate-dns-lru-and-flush-user-cache.patch` | `PS-REV-35` | Isolates `res_cache.cpp` LRU eviction per user (`user_entries`, `_cache_remove_oldest_for_user`, global cap `max_cache_entries * 4`), scrubs freed heap payloads in `entry_free`, adds `resolv_flush_cache_for_user(userId)`, dispatches negative sentinel `-(1000 + userId)` in `DnsResolverService::flushNetworkCache` (preserving `-1 -> ENONET`), and adds two GTests (`CacheLruIsolatedPerUser`, `CacheFlushForUserLeavesOtherUsersIntact`) (ADR-481). | Eliminates cross-user DNS cache eviction side-channels and enables per-user cache purge on Private Space lock/removal. |

Exit app changes on the same branch (`privacy/exit/app/`):
- `PS-REV-24`: `Presenter.overrideRows(Choices, Set<Integer>, CompanyNames)` and `Presenter.ownerPromotions(List<Status.Promoted>, Set<Integer>)` list only the users of the set `AppIndex.users()` (user 0 and the App Profile slots the index lists), so Private Space package names and UIDs never appear on the main Compartments / Tripwire pages; `ExitOverridesActivity` and `ExitSettingsActivity` pass the set. On the App Profiles line the one set replaces the user-0-only filter of the first landing, which would have hidden the slot rows (`AP-REV-03`).
- `PS-REV-25`: `SpaceActivity` sets `FLAG_SECURE`, `setFilterTouchesWhenObscured(true)`, and calls `View.setWithheldFromAccessibility(true)` via `AndroidPlatform` reflection when `isPrivateSpace()`; an App Profile slot page is not secured, because `frameworks-base` `0029` and `0033` read a secure Exit window as a Private Space window.

Verification on host (2026-12-17, branch `agy/private-space-fixes`):
- `test/run-a11y-gate.sh`: `OK (43 checks)`, 16/16 mutants killed (`PrivateSpaceA11yGateTest` updated for `GLOBAL_ACTION_TAKE_SCREENSHOT` and `GLOBAL_ACTION_MEDIA_PLAY_PAUSE`).
- `test/run-a11y-input-wiring.sh`: `OK (22 points)`, 22/22 mutants killed.
- `test/run-audit-blockers.sh`: `OK (5 points)`, 6/6 mutants killed.
- `test/run-withheld-wiring.sh`: `OK (18 points)`, 18/18 mutants killed.
- `test/run-audit-fixes.sh`: `OK (28 points)`, 26/26 mutants killed (applies `0015..0037` + `DnsResolver/0001..0002` cleanly against `63cefd4226a7` and `bd3f795`).
- `privacy/exit/app/tools/run-host-checks.sh`: `exit app host checks passed`, `TripwirePresenterChecks: 5 tests PASSED`.
- Build-server `javac` type-check (`typecheck-duress-frameworks.sh`, `0015..0036`, main sources): `typecheck: OK`; a planted error fails it.
- `PS-REV-37`: the stale mutation patterns are repaired. `privacy/exit/app/tools/run-mutations.py` (14), the resolver and persona process runners and `compartments-profiles/system-server/test/mutate.py` (28) apply every pattern; the mutants of the changed files are all killed or listed as equivalent.
- Landed on the primary tree on 2026-12-17, `0015..0037` with Settings `0004`, `0005`, DnsResolver `0001`, `0002` and the Exit app: heads `frameworks/base` `9c72c2a48f93`, Settings `56162b926a73`, DnsResolver `8a4d3dca2f6d`, `vendor/oblivios/exit` `fde3e7ca1619`. The module build (`tools/build-vm/build-private-space-modules.sh` of foundation) passes, the `clang` compile of the resolver included.
- Not yet run: GTests and module tests, image build, emulator and physical-device validation.

## Upstream accessibility tests and the gates (`frameworks-base/0057`, 2026-12-22)

The first run of the upstream classes on the gates (emulator, 2026-12-22): `AccessibilityWindowManagerTest` failed 58 of
58, `AbstractAccessibilityServiceConnectionTest` 11 of 49, `AccessibilityInputFilterTest` 2 of 24. The mocks of the
policy ran its package-private methods, and the expected chain of the input filter lacked `PrivateSpaceMotionGate`. Test
code only. The number follows `0056` of the branch `agy/ps-audit-fixes-20261220`. Landed on the emulator tree on
2026-12-22 (owner; `git am`, head `frameworks/base` `dced181ac949`). `0058` stubs the second array method of the same
mock (`getBlockedPrivateSpaceUserIdsLocked`), landed the same day (head `3f1ed56c8e75`).

## Permission calls (2026-12-22, `frameworks-base/0059`)

`PS-REV-70`: ten methods of `IPermissionManager` answered an unused id at once and refused the Private Space with a
`SecurityException`, because the test that the user exists stands before the cross-user check. They now ask
`existsForCaller`, which also answers no for a hidden profile that the caller may not know
(`UserManagerInternal.hidesProfileFromCaller`). Every caller that the cross-user check lets through is the same user or
holds an interact-across-users permission, so only a refused caller gets another answer. `checkPermission` and
`checkUidPermission` keep the plain test: they answer denied for both. The same form in `AppFunctionAccessService` is
not measured and not changed. Checked: `git apply --check` on the emulator tree, `check-defects.py`,
`selfcheck.py --verify`. Not run; landing and module build are below.

## Null callback of the app functions (2026-12-22, `frameworks-base/0060`)

`AFN-01`, upstream code, found by the two-world probe of this package: `setAppFunctionEnabled` with a `null` callback
ended `system_server`, from any app. The method now requires the callback before it dispatches, as the three other
callback methods of the class do. A test is added to `AppFunctionManagerServiceImplTest` (module
`FrameworksAppFunctionsTests`); it has not run, so it is not seen to fail without the fix. The patch is in this package because its finding is in the record of this package's
audit. Checked: `git apply --check` on the emulator tree, `check-defects.py`, `selfcheck.py --verify`. Not run; landing and module build are below.

## Launcher calls (2026-12-22, `frameworks-base/0061`)

`PS-REV-72`: `getShortcutConfigActivities` and `pinShortcuts` reached the home screen test, which throws for an id that
no user has, before the access test; `getActivityLaunchIntentForAllApps` gave an empty list for such an id and threw
for the space. The access test `canAccessProfile` now stands first in the four methods (`getAvailableShortcuts` had the
same form). A caller that could pass before still passes. The flag `disable_private_space_items_on_home` that selects
the home screen test was not read (the measured exception means it is on), and `ShortcutManagerTest` has not run. Checked: `git apply --check` on the emulator tree,
`check-defects.py`, `selfcheck.py --verify`. Not run; landing and module build are below.

## Calls about another user's package (2026-12-22, `frameworks-base/0062`)

`PS-REV-75`: `isAutoRevokeExempted` and `setAutoRevokeExempted` tested no user, so an installer of record read and set
the auto revoke state of a package of any user; `isPackageAllowedToAccessCalendarForUser` looked the package up before
it refused a foreign caller. All three now ask for the cross-user permission first. `startViewCalendarEventInManagedProfile`
calls the calendar method with a cleared identity and is not affected. Checked: `git apply --check` on the emulator
tree, `check-defects.py`, `selfcheck.py --verify`. Not run; landing and module build are below.

## Fix round of the reading attack (2026-12-23, `frameworks-base/0063`..`0081`, `packages-apps-Launcher3/0001`)

One commit per finding of the reading attack and its probe
([foundation record](https://github.com/Beau4201/oblivios-foundation/blob/master/docs/reviews/2026-12-22-private-space-attack-audit.md)).
The commit message inside each patch states the behaviour, the callers and what stays open. Base: `frameworks/base`
`2256cbab46c5` with `0045`..`0056` and `0059`..`0062`, `packages/apps/Launcher3` `4493e6d80f3d`.

| Patch | Finding | Change |
| --- | --- | --- |
| `0063-answer-permission-questions-as-no-user` | `PS-REV-76` | A permission or app op question of an app about a hidden profile is answered as for a user that no id can be |
| `0064-tell-space-events-only-who-may-know` | `PS-REV-77` | Profile and user broadcasts about a hidden profile go through a receiver filter |
| `0065-leave-space-volume-out-of-storage` | `PS-REV-78` | `getVolumes` and storage listeners answer only about users the caller may know |
| `0066-report-no-op-change-of-a-space` | `PS-REV-81` | An op mode watcher that may not know the profile gets no notification |
| `0067-keep-space-media-session-from-parent` | `PS-REV-82` | The media button session and its listeners skip a session the caller may not know |
| `0068-treat-space-only-package-as-absent` | `PS-REV-83` | A package held only by a hidden profile is filtered like an invisible package. It also hid `com.android.privatespace`, an app of the image that only a space gets, which told every app that there is a space, and it left out Settings of another user: repaired by `frameworks-base` `0072` and `0073` of `privacy/app-profiles` (`AP-AUD-53`, `AP-AUD-57`, landed on the emulator tree on 2026-12-26) |
| `0069-tell-launcher-which-space-to-withhold` | `PS-REV-79` | `AccessibilityManager.isProfileWithheldFromAccessibility(userId)`, for the launcher |
| `0070-withhold-keyboard-while-space-types` | `PS-REV-80` | The keyboard is withheld from accessibility while a window of a closed space takes its input |
| `0071-withhold-space-media-and-bubbles` | `PS-REV-84`, `BGT-REV-06` | Media cards, bubbles and privacy rows of a closed space are withheld |
| `0072-storage-io-of-hidden-uid-not-blocked` | `PS-REV-66` | `isAppIoBlocked` answers false for a hidden profile |
| `0073-no-archived-icon-of-hidden-profile` | `PS-REV-67` | No archived icon and no borrowed archive of a hidden profile |
| `0074-default-captioning-for-hidden-profile` | `PS-REV-68` | The captioning setting of a hidden profile reads as the default |
| `0075-no-a11y-state-for-a-named-user` | `PS-REV-69` | No accessibility state is created for a user id an app names |
| `0076-count-space-toasts-and-overlays` | `PS-REV-85` | A toast or overlay window of a space counts as visible for screenshot and gesture blocks |
| `0077-empty-list-for-unrelated-user` | `PS-REV-86` | Two launcher calls answer an unrelated user with an empty list |
| `0078-widget-service-as-on-unused-id` | `PS-REV-73` | The widget service answers a hidden profile like an unused id |
| `0079-close-further-existence-oracles` | `PS-REV-74` | Slices, private compute, game state, published providers, profile owner, contextual mode and URI checks |
| `0080-attach-window-overlay-through-holder` | `PS-REV-64` | A window overlay of a service hangs in a layer that only `system_server` holds |
| `0081-close-drag-clipboard-policy-until-set` | `BGT-REV-05` | A drag state refuses export and import until its policy is set |
| `packages-apps-Launcher3/0001-withhold-closed-space-from-accessibility` | `PS-REV-79` | Drawer, taskbar, recents and app pair views of a closed space are withheld |

Checked on 2026-12-23:

- `git apply --cached` of `0045`..`0056` and `0059`..`0081` on `frameworks/base` `2256cbab46c5` and of the Launcher3
  patch on `4493e6d80f3d`: all apply in order.
- Build-server `javac` type-check (`typecheck-duress-frameworks.sh`, `TC_SYSTEMUI_CORE=1`): the only new errors are
  the missing classpath of the check itself (the new accessibility call, `AppWidgetServiceImpl`); errors planted in six
  modules were all reported. The one line added last to `0080` was not checked again.
- WM Shell Java and Launcher3 Java and Kotlin, compiled against the module output of the `lynx` build: the only errors
  name the new accessibility call.
- Not compiled: the added cases in `UserControllerTest`, `AccessibilitySecurityPolicyTest` and
  `AccessibilityWindowManagerTest` (`FrameworksServicesTests` does not compile). `DisplayContentTests` compiles with the
  module build below and was not run.
- The host test of `RemoteUidQuery` that the message of `0063` names is not in this package; it was run on the draft of
  the class only.
- No image holds the code and no row was run, so no finding is `Fixed`.

## Delta review and its fixes (2026-12-23, `frameworks-base/0082`..`0093` and four other projects)

One reader read the round, a second pass of the reader read the first repairs, and the repairs of that pass are not
read (ADR-497; record section "Delta review of the fix round"). Base: the round above; `packages/apps/Settings`
`4a28f130fa0`, `packages/modules/DnsResolver` `61d7da1f`, `system/core` `ae6ebcb0d1c6`.

| Patch | Finding | Change |
| --- | --- | --- |
| `0082-keep-service-keyboard-out-of-closed-space` | `PS-REV-80` | A closed space is served by a system keyboard when the chosen one belongs to the app of an accessibility service |
| `0083-leave-launcher-out-of-service-captures` | `PS-REV-79` | A service capture leaves out the launcher while a closed space is unlocked |
| `0084-answer-full-uri-check-as-for-unused-id` | `PS-REV-87` | A full URI check answers a hidden profile like an unused id |
| `0085-keep-app-media-keys-from-space-player` | `PS-REV-88` | A media or volume key that an app sends does not reach the player of a space |
| `0086-borrow-archived-icon-only-in-profile-group` | `PS-REV-89` | An archived icon is borrowed only inside the profile group |
| `0087-route-real-media-keys-to-space-player` | `PS-REV-88` | A media key that was not injected goes from the input policy to the player of the space |
| `0088`, `0089`, Settings `0007`, DnsResolver `0003` | `PS-REV-59` | Comment lines only: `ObliviOS (ADR-462)` |
| `0090-tell-only-own-grant-about-hidden-profile` | `PS-REV-87` | Only the caller's own held grant is told before the unused id answer |
| `0091-refuse-archived-icon-of-unrelated-user` | `PS-REV-89` | An archived icon of a user outside the profile group needs the cross user permission |
| `0092-ask-keyboard-gate-again-on-change` | `PS-REV-80` | A change of the switch or of the enabled services restarts the input of a space client |
| `0093-refuse-service-screenshot-of-open-space` | `PS-REV-79` | No global screenshot for a service while a closed space is unlocked |
| `packages-apps-Launcher3/0002-withhold-staged-split-view` | `PS-REV-79` | The staged view of split select is withheld |
| `packages-apps-Launcher3/0003-leave-withheld-space-out-of-drawer-counts` | `PS-REV-79` | The drawer's accessibility counts leave the space out |
| `system-core/0001-tell-no-app-another-users-secure-id` | `PS-REV-71` | `gatekeeperd` answers a caller that may not know another user like an unused id |

Checked on 2026-12-23:

- `git apply --cached` on the built tree: `0045`..`0056` and `0059`..`0093` (47 of 47), Launcher3 `0001`..`0003`,
  Settings `0007`, DnsResolver `0003`, `system-core/0001`.
- Build-server `javac` type-check, `TC_SYSTEMUI_CORE=1`: against the base of the round, before the comment patches,
  the only new errors name the new accessibility call, and errors planted in the eight files changed then were all
  reported; from the commit that brought in the comment files to the head, `errors in base: 21, in head: 21`.
- `PrivateSpaceKeyboardGateTest` on the host: 4 tests pass, and each of 6 mutants of the class fails it.
- Landed with `git am` on the emulator tree: `frameworks/base` `b1aa45c41e52`, `packages/apps/Launcher3` `1ead351e9b`,
  `packages/apps/Settings` `b1610113ffc` (with `0006`, which the tree did not hold), `packages/modules/DnsResolver`
  `6a88360f`, `system/core` `86efb40ee`, `vendor/oblivios/exit` `08b9bd3`. `image-contents.py emulator`: `COMPLETE`.
- Module build of those heads (`sdk_phone64_x86_64-cur-userdebug`): `framework-minus-apex`, `services`, `SystemUI`,
  `Settings`, `Launcher3QuickStep`, `ExitApp`, `gatekeeperd`, `com.android.resolv`, `WmTests` and
  `FrameworksInputMethodSystemServerTests` build. No image was made and neither test module was run.
- No test reaches the changes of `0083` to `0087` and `0090` to `0093`, the two Launcher3 patches or `system-core/0001`.

Limits: with cast playback in a space, a volume key pressed over an app of the main user changes the local stream.
An app in front does not receive a real media key while the space's player takes the keys.

## No service capture while a space is unlocked (2026-12-23, `frameworks-base/0094`)

| Patch | Finding | Change |
| --- | --- | --- |
| `0094-refuse-service-captures-of-an-open-space` | `PS-REV-90` | Both screenshot calls of an accessibility service fail while a closed space is unlocked; the launcher exclusion of `0083` is removed (owner, ADR-498) |

Checked on 2026-12-23: the patch applies to `frameworks/base` `b1aa45c41e52`; the `javac` type-check of its three
production files ends `errors in base: 1, in head: 1`, `typecheck: OK`, and with `TC_PROBE_ALL=1` `typecheck: FAILED`.
The test cases added to `AbstractAccessibilityServiceConnectionTest` were not compiled or run. Landed on 2026-12-26 (next section), not built.

Limits: a space whose owner turned off the end of its session on lock keeps its storage unlocked, so service
screenshots fail while it is locked too. A failing screenshot tells an enabled service that a closed space is unlocked,
as the refused screenshot action does already. Assist and contextual search screenshots and screen recording are not
calls of a service and were not read.

## Second reading and its repairs (2026-12-23, `frameworks-base/0095`..`0101`, `packages-apps-Launcher3/0004`)

The findings `PS-REV-91` to `-100` are in the
[foundation record](https://github.com/Beau4201/oblivios-foundation/blob/master/docs/reviews/2026-12-22-private-space-attack-audit.md).
Base: `frameworks/base` `b1aa45c41e52` with `0094`, `packages/apps/Launcher3` `1ead351e9b`.

| Patch | Finding | Change |
| --- | --- | --- |
| `0095-system-keyboards-for-a-closed-space` | `PS-REV-92` | A closed space is served by system keyboards only (ADR-500) |
| `0096-reply-to-a-space-is-its-client` | `PS-REV-93` | A reply typed for a space counts as its client, and a shown keyboard of a space is withheld |
| `0097-end-stand-in-before-owner-choice` | `PS-REV-99` | A stand-in keyboard ends before the owner's choice is read or written |
| `0098-editor-user-only-from-its-request` | `PS-REV-93` | The editor's user counts only where it is the user of the request |
| `0099-count-a-space-being-removed` | `PS-REV-91` | A space that is being removed stays in the blocked list |
| `0100-drop-lookup-that-did-nothing`, `0101-private-compute-plain-lookup` | `PS-REV-74` | A helper of `0079` that reached the same object as the plain call is removed |
| `packages-apps-Launcher3/0004-report-as-if-the-space-is-absent` | `PS-REV-94`, `-95`, `-96` | Counts, indexes and rows of the drawer and recents as if the withheld space were absent |
| `packages-apps-Launcher3/0005-count-no-withheld-row-before-an-item` | `PS-REV-96` | Nor does the row index of an item below the space count its rows (the spacer at the bottom; found by the author before the reading of the repairs) |
| `privacy/exit/app` (source, no patch) | `PS-REV-97` | A page of a space that is being removed is refused |
| `0102-gate-a-stylus-before-input-is-started` | `PS-REV-101` | A stylus that writes before input is started asks the keyboard gate as well |
| `0103-keep-a-stand-in-through-an-empty-reset` | `PS-REV-102` | A reset that keeps the owner's choice keeps the stand-in too |
| `0104-keep-the-space-a-waiting-request-names` | `PS-REV-107` | The space a request names is kept at once, also when the request waits for a user switch or is refused |

`0102` and `0103` came from the reading of the repairs: type-check of `0094`..`0103`'s keyboard files `errors in base: 4,
in head: 4`, `typecheck: OK`, with a planted error `typecheck: FAILED`; `git apply --cached` of `0094`..`0103` at
`b1aa45c41e52`. Not run. Not read: a stylus session that was asked for by the client before a focus change and is taken up
by the keyboard after it.

Not covered by `0004` and `0005`: what is drawn keeps its place, so the bounds of the neighbouring nodes and the range of
a scroll are those of a list with the withheld cards and rows (`[assumption]`: not measured on a device).

`packages-apps-Launcher3/0006-leave-a-withheld-space-out-of-search` (`PS-REV-103`, `-104`, ADR-502): while a service
runs, the apps of a withheld space are not searched; the search shares no rows and no "no results" answer with them.
`launcher-drawer-typecheck` compiles `DefaultAppSearchAlgorithm` (0 unexpected errors, 1 with a planted one),
`git apply --cached` of `0004`..`0006` at `1ead351e9b`. Not run. Results already on screen when a service is turned on
are searched again by `0008`.

`packages-apps-Launcher3/0007-list-no-withheld-task-in-quick-switcher` (`PS-REV-105`, ADR-504): each card of the task
switcher said "item i of N" and its overflow card a number, both with the tasks of a space in them. While a service runs,
the tasks of a withheld space are not listed there; a desk keeps its other windows; a loaded list is loaded again when
that answer changes. The switcher shows on large screens and on every connected display (`OverviewCommandHelper`).
`launcher-drawer-typecheck` compiles the controller (`typecheck: OK`; `FAILED` with a planted error). No test reaches it,
not run. A change while the switcher is shown closes it (`0009`). Open: whether the taskbar shows its overflow button
still depends on the recent apps of a space.

`0104`, `packages-apps-Launcher3/0008` to `0010` (`PS-REV-107` to `-109`, from the fourth reading):

- A request for input keeps the editor's user before it can be refused or wait for a user switch, so that the stylus
  gate asks about the space in that moment too. Nothing is cleared there.
- `ApiWrapper.addWithheldChangeListener` tells the launcher of a change of the services, once the cached answers are new.
  The search field runs a shown search again on its own thread (`0010`), and a shown task switcher closes when its list
  would differ.

Type-check of `0094`..`0104`'s keyboard files: `errors in base: 4, in head: 4`, `typecheck: OK`, with a planted error
`typecheck: FAILED`. The launcher files against the module output of the `lynx` build, base against head: no new error,
and a planted one was reported in each of the three changed classes. `git apply --cached` of `0094`..`0104` at
`b1aa45c41e52` and of `0006`..`0010` at `1ead351e9b`. No test reaches them, not run, and not read by a second reader
(owner, 2026-12-23).

Checked on 2026-12-23:

- `git am` of `0094`..`0101` on copies of the files they touch at `b1aa45c41e52` and `git apply --cached` of the
  Launcher3 patches at `1ead351e9b`: all apply in order. The build tree was not changed.
- Build-server `javac` type-check of `0094`..`0101` together (production files of `services`): `errors in base: 4, in
  head: 4`, `typecheck: OK`. No test file was compiled.
- `PrivateSpaceKeyboardGateTest` on the host, `0095`: 3 tests pass and each of 4 mutants of the class fails it.
- Launcher3: `AllAppsGridAdapter` compiles with `launcher-drawer-typecheck` (foundation); `RecentsView` and `TaskView`
  were compiled against the module output of the `lynx` build, base against head: no new error, and a planted one was
  reported.
- Exit app: `run-host-checks.sh` passes, `run-mutations.py` kills 428 of 428 (the new one of `PS-REV-97` with them),
  `typecheck-remote.sh` compiles 62 files and fails on a planted error.
- In emulator image `2026122601` (2026-12-27), not run (ADR-500: no module build for this round alone). The Exit app changes are on the emulator tree since
  2026-12-24, taken along by the Compartments landing.
- Landed with `git am` on the emulator tree on 2026-12-26 (owner), after `privacy/app-profiles`, with which they share no
  file: `0094`..`0104` on `frameworks/base` `a25960f269e3`, head `ca34fc052f75`; `packages-apps-Launcher3/0004`..`0010` on
  `packages/apps/Launcher3` `bb4343dd68bf`, head `8e8df66070d4`. `PrivateSpaceKeyboardGateTest` of the landed source passes
  on the host (3 tests). Not on the build server's tree.

Callers that `selfcheck.py --verify` lists beyond the commit message:

- The reset paths of the selected keyboard (`chooseNewDefaultIMELocked`, `chooseNewIMELocked`,
  `onFinishPackageChangesInternal`, `onHandleForceStop`, `postInputMethodSettingUpdatedLocked`,
  `resetInputMethodsInternal`, `setInputMethodEnabledLocked`, `onActionLocaleChanged`, `switchUserOnHandlerLocked`) end
  a stand-in and bind nothing.
- The switch paths (`enforceDevicePolicyLocked`, `setInputMethodWithSubtypeIndexLocked`, `switchKeyboardLayoutLocked`,
  `switchToInputMethodLocked`, `updateInputMethodsFromSettingsLocked`) go through `setInputMethodLocked`, which unbinds,
  so the start of input asks the gate again.
- `postWindowRemoveCleanupLocked`, `relayoutWindow` and `setShown` reach `updateImeInputTargetUsersLocked`, which posts
  its callback and calls nothing back.
- `checkAccess`, `checkSlicePermission`, `isOutgoingTransactionsAuditable`, `isPccTrustedSystemComponent`,
  `isPrivateSpaceOwnerBlocked` and `refreshPrivateSpaceAllowMainA11y` get the same answer as before.
- `onInitializeAccessibilityNodeInfoForItem` subtracts `getRowsNotForAccessibility`, which counts over the whole
  reported list whatever the position, as upstream; since Launcher3 `0014` it counts up to the item.
- The other names (`View`, `RecyclerView`, `IncidentService` and the like) are methods of the same name in other classes.

## Fixes of the rows that fail on emulator image `2026122601` (2026-12-27, `frameworks-base/0105`..`0115`, `packages-apps-Launcher3/0011`..`0014`, `art/0001`, `art/0002`)

Base: the emulator tree of that image, `frameworks/base` `a238fd66a37e`, `packages/apps/Launcher3` `8e8df66070d4`,
`art` `6a459adafb78`. `art` is a project that no package patched before.

| Patch | Finding or row | Change |
| --- | --- | --- |
| `0105-refuse-hidden-profile-like-unused-id` | `PS-REV-110` (`PSP-008`) | `CrossProfileApps` asks the user manager first, so a hidden profile is refused like an unused id |
| `0106-native-package-query-of-hidden-user`, `0107-native-package-query-by-remote-uid`, `0108-make-visibility-check-private-again` | `PS-REV-61` (`PSP-008`) | `getPackageInfoWithSigningInfoForUid` and `checkPermission` of `package_native` answer an app about a hidden user through `RemoteUidQuery`; `0107` replaces the way of `0106`, and the net change of the three is `PackageManagerNative.java` |
| `0109-forget-app-op-history-of-removed-users` | `PSP-006` | The app op history drops each user that is gone, at the removal and at each boot, and truncates its log; `appops_accesses.xml` is written within ten seconds |
| `0110-test-hidden-profile-in-second-copy` | `PS-REV-110` | The test of `0105` in the second copy of `CrossProfileAppsServiceImplTest` |
| `0111-keep-private-space-out-of-frame-stats` | `PSP-006` | `graphicsstats` neither saves, pulls nor dumps the frames of a Private Space |
| `0112-empty-drop-box-when-a-space-goes` | `PS-REV-111`, `-114`, `-118` (`PSP-006`) | The removal of a Private Space empties the drop box, before the user leaves the list and again two minutes later |
| `0113-forget-critical-events-of-removed-users` | `PS-REV-112` (`PSP-006`) | The same step drops the events of the user from `critical_event_log.pb`, in memory and in the file |
| `0114-empty-tombstones-and-traces-at-a-removal` | `PS-REV-113`, `-117`, `-119` (`PSP-006`) | The same step empties both files of each tombstone of the user and, for a Private Space, deletes all ANR traces |
| `0115-forget-app-ops-when-the-processes-are-gone` | `PS-REV-115`, `-116` (`PSP-006`) | The same step asks the app op service again to remove the user, after its processes are gone |
| `packages-apps-Launcher3/0011-withhold-bottom-view-of-the-space` | `PSP-029` | The view at the bottom of the drawer is left out of the counts where only the space brings it, so no row index is -1 |
| `packages-apps-Launcher3/0012-withhold-a-space-that-is-being-removed` | `PS-REV-123` (`PSP-029`) | A profile that is not known any more counts as closed |
| `packages-apps-Launcher3/0013-withhold-divider-and-bottom-view` | `PS-REV-121` (`PSP-029`) | The divider and the bottom view of the space are withheld as nodes too, not only in the counts |
| `packages-apps-Launcher3/0014-count-extra-rows-up-to-the-item` | `PS-REV-124` (`PSP-029`) | The row of an item subtracts the extra rows above it, not those of the whole list |
| `art/0001-forget-dex-use-of-removed-users` | `PSP-006` | `package-dex-usage.pb` forgets the apps of a removed user 30 s after the removal, not at the next daily job |
| `art/0002-forget-removed-users-after-a-boot` | `PS-REV-120` (`PSP-006`) | The same 30 s after each boot, by package and user names only: the files of a user that is still locked look deleted |

`0112` to `0115`, Launcher3 `0012` to `0014` and `art/0002` are the repairs of what the reader of this round found. No
second reader has read them (ADR-497). Two earlier patches, a check at the drop box writers and a clean-up of the
tombstones at the broadcast of the removal, were taken out for `0112` and `0114`; they never landed.

Checked on 2026-12-27, nothing landed and nothing run on a device:

- `git apply --cached` of every patch in order on the heads above, in an index of its own: all apply.
- Build-server `javac` type-check of `frameworks-base` (16 production files of `services`): `errors in base: 14, in head: 0`,
  `typecheck: OK`; with planted errors `typecheck: FAILED`. The script does not cover `graphics/java`.
- `GraphicsStatsService` with the local `javac` against the jars of the emulator build: the same error in base and head, a
  missing symbol of the class path.
- Launcher3 on the build server: `javac unexpected errors: 0`, `typecheck: OK`; with a planted error in each of five files
  all five are reported. One Kotlin error is expected, the method `isProfileWithheldFromAccessibility` that the built
  framework there lacks.
- The real class of `art` on the host (`bash privacy/private-space/test/run-dex-use.sh <AOSP tree at the base commit>`, against
  the jars of the emulator build). `PATCH=none`: `names left after the removal [com.example.owner, com.example.space]`.
  `PATCH=0001`: `names left after a restart [com.example.owner, com.example.space]`. With both:
  `DexUseRemovedUserTest: OK [com.example.owner]`, with the records of a user whose files cannot be seen yet kept. The proofs
  of `PSP-006` and `PS-REV-120` name this test `DexUseHost`, its name before it was put here.
- The JUnit tests of `0105`, `0109`, `0110`, `0112`, `0113`, Launcher3 `0011`, `0013`, `0014` and of `art` build only in the
  tree and were not run. No test reaches `0106` to `0108`, `0111`, `0114`, `0115` or Launcher3 `0012`.

Open:

- While a space exists, the drop box, `/data/tombstones`, `/data/anr` and `critical_event_log.pb` hold what its apps wrote
  there, and a bug report of the owner shows it. The apps read their own through `getHistoricalProcessExitReasons`.
- The drop box and the ANR traces go as a whole at the removal of a space, with those of the owner and of the two minutes
  after it. An empty folder can tell that something was cleared.
- A restart within the two minutes loses the second run: a report or crash that was being written then stays.
- A tombstone text that never had a proto, and a crash of a system process that worked for the space, cannot be told by
  user and stay.
- `package-dex-usage.pb` keeps the time of the last load of a package that the owner has too, whoever loaded it. A package
  that is deleted later than 30 s after the removal stays until the next boot or daily job; the delay is not measured.
- `PS-REV-122`: whether the drawer says that it can scroll still depends on the rows of the withheld space, a limit that
  the owner accepted (ADR-543).

Callers that `selfcheck.py --verify` lists beyond the commit messages:

- `0109`: `addHistoricalOps`, `dump`, `dumpAggregatedData`, `dumpDiscreteData`, `getHistoricalOps`,
  `getHistoricalOpsFromDiskRaw`, `getOpCodes`, `getRecentlyUsedPackageNames`, `increaseOpAccessDuration`,
  `incrementOpAccessedCount`, `incrementOpRejectedCount`, `offsetDiscreteHistory`, `offsetHistory`, `rebootHistory`,
  `resetHistoryParameters`, `setHistoryParameters`, `writeAndClearDiscreteHistory` and `onUserCreated` are unchanged and
  read or write what is left. `PackageManagerService` has a `systemReady` of its own.
- `0110`: `getCrossProfileIds` and `UserManagerInternal` are read by the test and unchanged.
- `0111`: `finalize` of the buffer closes it as before, recorded or not.
- Launcher3 `0011` and `0013`, states: no space, a locked, an open and a hidden space, search results; the mark is set on
  the new item in each update. `addPrivateSpaceItems`, `dump`, `getAdapterItems`, `getFastScrollerSections`,
  `getFocusedChild`, `getFocusedChildIndex`, `getNumAppRows`, `getNumFilteredApps`, `getPrivateProfileManager`,
  `hasSearchResults`, `setAdapter`, `setNumAppsPerRowAllApps` and `updateItemFilter` are unchanged and do not read it.
  `isSameAs` goes by the view type, so a bottom view whose mark changes is the same item and is bound again.
- Launcher3 `0012`: `applyFromWorkspaceItem`, `applyFromApplicationInfo` and `applyFromItemInfoWithIcon` reach
  `applyIconAndLabel`; `updateView` and `onBindViewHolder` reach the header.
- `art`: `calculateDecayedPackageScore`, `createInstance`, `getPrimaryDexLoaders`, `getSecondaryClassLoaderContext`,
  `getSecondaryDexContainerFileUseInfo`, `isLoaderOtherApp`, `isPrimaryDexUsedByOtherApps` and
  `notifyDexContainersLoaded` are unchanged; a record that goes is made anew at the next load.

## No app of a locked space on the owner's side (2026-12-27, ADR-542, `frameworks-base/0116`..`0118`, `packages-modules-permission/0001`..`0005`)

Base: `frameworks/base` `a238fd66a37e` with `0105` to `0115` applied, `packages/modules/Permission` `960b368b1c99`.
`packages/modules/Permission` is a project that no patch of this package changed before. The rule and the
bounds are in ADR-542, the findings and what still tells of a space in
`oblivios-foundation/docs/reviews/2026-12-27-private-space-names-audit.md`.

| Patch | Finding | Change |
| --- | --- | --- |
| `0116-empty-log-when-a-space-stops` | `PS-REV-125` | `SystemLogs` (new) runs `logcat -c` over six buffers (replaced by `0119`, and that by `0125`) and closes the pages of the log viewer when a Private Space has stopped, and again 10 s later |
| `0117-keep-locked-space-out-of-active-apps` | `PS-REV-130` | Active apps neither counts nor lists a locked space, and an open dialog drops its apps |
| `0118-keep-locked-space-out-of-recent-sensor-use` | `PS-REV-132` | `PermissionUsageHelper` gives no use of the microphone, camera or location by a locked space |
| `packages-modules-permission/0001-keep-locked-space-out-of-unused-apps` | `PS-REV-126` | Each reader of the unused apps and of the data sharing notices filters what the live data kept (`ofShownUsers`) |
| `packages-modules-permission/0002-keep-locked-space-out-of-custom-groups` | `PS-REV-131` | The names and the number of custom groups leave out those that only a locked space uses |
| `packages-modules-permission/0003-log-no-names-of-unused-apps` | `PS-REV-127` | Three log lines and one failure line name no app |
| `packages-modules-permission/0004-close-pages-that-showed-the-space` | `PS-REV-128` | `PrivateSpacePages` (new) closes each page that was on the screen while the space was open, and keeps it without a picture in recents; four dialogs that an app waits for stay |
| `packages-modules-permission/0005-post-no-location-notice-about-a-locked-space` | `PS-REV-129` | No notice about location in the background names an app of a locked space |

Checked on 2026-12-27, nothing landed and nothing run on an image:

- `git apply --cached` of every patch in order on the heads above, in an index of its own: all apply.
- The real classes on the host, against the jars of the emulator build. `bash privacy/private-space/test/run-names-of-the-locked-space-test.sh
  <packages/modules/Permission>`: `NamesOfTheLockedSpaceTest: 14 of 14 passed`. `bash privacy/private-space/test/run-space-log-and-panel.sh
  <frameworks/base> <part>`: `panel` 16 of 16, `log` 3 of 3, `stop` with the three tests of `0116` 3 of 3, `recent` with the test of
  `0118` 1 of 1. The other tests of `PermissionUsageHelperTest` mock a class that Mockito cannot change on the host.
- The whole `UserControllerTest` fails now and then in a test that differs from run to run, with and without the tests of
  `0116` (each 3 of the first 17 rounds): upstream tests that race on the host.
- `fails-before.py` for each finding except `PS-REV-129`: the test passes with its patch and fails without it (`proofs.tsv`).
- Mutation, one planted defect at a time in the guards that a run reaches: 39 of 39 make a test fail (14 in `frameworks-base`,
  25 in `packages-modules-permission`). The set is not kept as a script. Not planted: the second clear after 10 s, and the catch
  for a user that goes while `PrivateSpacePages` asks about it.
- Build-server type-check of `frameworks-base` (`typecheck-duress-frameworks.sh`): the files of `0116` and `0117` with no error;
  `PermissionUsageHelper.java` with 2 errors in base and head, a library that the class path of the script lacks:
  `typecheck: OK`. With planted errors `typecheck: FAILED`.
- All changed files of `packages-modules-permission` with `kotlinc` and `javac` against the class path of the built module: 0 errors.
- A policy patch that opened the control socket of `logd` to the system server was part of this round. It was never landed and is
  out of the package since `0125`.

No run reaches: the clear of the real log, `onCountUnusedApps`, `DeviceStateAppFunctionService`, the filter of
`SafetyLabelChangesJobService`, `AppDataSharingUpdatesViewModel`, the check of `0005` in `LocationAccessCheck` and the log lines of
`HibernationPolicy` and `HibernatedPackagesLiveData`. The rows `PSP-036` to `PSP-038` are for an image.

Corrections of the commit messages, which are not amended: `packages-modules-permission/0001` says that `onCountPermissionAppsLiveData`
was read; it answers for the user of its process only. The check of `0005` stands in
`LocationAccessCheck.addLocationNotificationIfNeeded`; the job of that class is its only caller.

### Repairs after the reading of that round (2026-12-27, ADR-544, `frameworks-base/0119`..`0124`, `packages-modules-permission/0006`..`0009`, `system-logging/0001`)

Base: as above, and `system/logging` `cb7d51609c1b`, a project that no patch changed before. The findings are in the section
"Delta review of the fix round" of the audit. A second reader found ten defects in them, which the next section repairs: land the
two together, because `system-logging/0001` and `0119` alone leave the clear to any app that blocks the control socket of `logd`.

| Patch | Finding | Change |
| --- | --- | --- |
| `system-logging/0001-clear-lines-of-chosen-uids` | `PS-REV-133` | `logd` gets `clearUids <log> <ranges>`, for a client with log credentials only: the lines of those uids go, and a chunk counts the size it had, so the rest is pruned when it would have been. A client without the credentials gets the size of the log in place of how full it is, and no statistics |
| `frameworks-base/0119-clear-log-unnoticed-by-an-app` | `PS-REV-133` | `SystemLogs` sends that command in place of `logcat -c`, for all uids but those of the apps that were installed in the other users, their sandboxes and isolated processes. System apps, updated ones and the launcher are cleared |
| `frameworks-base/0120-empty-log-when-a-locked-space-goes` | `PS-REV-134` | `UserManagerService.removeUserState` posts the clear behind the deletions of the apps of a Private Space. Needs `0112` to `0115` below it |
| `frameworks-base/0121-try-a-failed-log-clear-again` | `PS-REV-135` | A clear that failed is tried again every 30 s, twenty times |
| `frameworks-base/0122-close-privacy-dialog-at-the-lock` | `PS-REV-136` | Both versions of the privacy dialog leave a locked space out right before they show, and close when a space whose app they name locks or goes |
| `frameworks-base/0123-check-each-part-of-the-log-clear` | `PS-REV-135` | Tests only: each buffer has to succeed, the viewer of the parent closes, an installed app with the uid of the system is cleared |
| `frameworks-base/0124-clear-log-after-a-system-crash` | `PS-REV-141`, found by the author | `logd` outlives the system server: when that starts again after a crash, `UserManagerService` clears the log for each Private Space, or once without one (since `0129` once always), on every phone. The pages of the log viewer close when the recents of a user are loaded from storage, at each start |
| `packages-modules-permission/0006-keep-two-more-dialogs-open` | `PS-REV-140` | `RequestReadScreenContextActivity` and `ReviewPermissionsActivity` stay open at the lock |
| `packages-modules-permission/0007-forget-notices-of-a-removed-space` | `PS-REV-138` | `LocationAccessCheck` drops the entries of an unknown user from its file and does not log them |
| `packages-modules-permission/0008-name-no-app-in-safety-label-job` | `PS-REV-137` | The log lines of `SafetyLabelChangesJobService` hold numbers, no names |
| `packages-modules-permission/0009-store-no-log-lines` | `PS-REV-139` | `DumpableLog` stores nothing any more and the start of the app deletes its file. The lines of the owner and the work profile are gone from the dump too: a line does not say whose app it names |

Checked on 2026-12-27, nothing landed and nothing run on an image:

- `git apply --cached` of `frameworks-base/0105` to `0124` in order on `a238fd66a37e`, in an index of its own: all apply, and the
  changed files are byte for byte the tested ones. The patches of the other three projects apply on the heads above.
- `bash privacy/private-space/test/run-logd-test.sh <system/logging>`: 53 of 53 tests of `logd` under the address and
  undefined-behaviour sanitizers.
- `run-names-of-the-locked-space-test.sh`: 18 of 18. `run-space-log-and-panel.sh`: `log` 8 of 8, `removed` 7 of 7, `stop` with the four
  tests of `0116` and `0124` 4 of 4, `dialog` 37 of 37, `dialog-v2` 39 of 41; the other two need the layouts of SystemUI.
- `RemovedSpaceLogTest` holds a walk (`StateWalk`): 300 random orders of 14 events out of new users, removals, keys that cannot be destroyed, crashes of the
  system and restarts, on the real `UserManagerService` and its real files, in the text format of them. `SystemLogs` is replaced
  there and has its own test.
- `fails-before.py` for each finding: the test passes with its patch and fails without it (`proofs.tsv`).
- Mutation, one planted defect at a time: 67 of 67 make a test fail (14 in `logd`, 45 in `frameworks/base`, 8 in the permission
  app). The set is not kept as a script. Three defects of the log clear and one of the removal passed at first; `0123` and a test of
  an unknown user are for them.
- Build-server type-check of `frameworks/base`: `0119` and `0121` to `0123`, and `0112` to `0121` with `0123` and `0124` for the services:
  0 errors, `typecheck: OK`. With planted errors 2000 errors in head.

No run reaches: `clearUids` from the system server to the running `logd` through the policy, the pages of the log viewer in the real
recents, a real crash of the system server, and the line of `SafetyLabelChangesJobService` for an app that is not found. They are
steps of `PSP-036`.

### Repairs after the second reading (2026-12-27, ADR-542, ADR-544, `frameworks-base/0125`..`0128`, `packages-modules-permission/0010`..`0012`, `system-logging/0002`..`0004`)

Base: the patches above on the same heads. The findings are in the section "Delta review of the repairs" of the audit. No reader has
read these patches.

| Patch | Finding | Change |
| --- | --- | --- |
| `system-logging/0002-clear-lines-through-binder` | `PS-REV-144` | `ILogd.clearUids(logId, uidRanges)` in place of the text command, for the system server only. The policy of upstream lets it find and call the service already, and no app |
| `system-logging/0003-clear-own-lines-in-place` | `PS-REV-143` | The clear that an app makes of its own lines leaves the size of the log as it was |
| `system-logging/0004-share-the-lock-during-a-clear` | `PS-REV-145` | The clear takes the lock of the log for one chunk at a time |
| `frameworks-base/0125-ask-logd-over-binder` | `PS-REV-142` | `SystemLogs` calls that service in place of the socket, whose connect had no time limit. Needs `system-logging/0002` |
| `frameworks-base/0126-close-log-viewer-of-the-first-user` | `PS-REV-146` | The log viewer of user 0 closes too when the space of another user locks |
| `frameworks-base/0127-keep-lines-of-other-home-apps` | `PS-REV-147` | Only the home app of the parent of the space loses its lines |
| `frameworks-base/0128-keep-one-privacy-dialog` | `PS-REV-148` | Both privacy dialog controllers show one dialog at a time and forget only the one that closed |
| `packages-modules-permission/0010-count-no-lock-as-an-answer` | `PS-REV-149` | A page that a permission request opened and that a lock closed counts as no answer and opens again. The dialogs about a restricted permission and about another device stay when a request opened them |
| `packages-modules-permission/0011-name-no-app-that-goes-meanwhile` | `PS-REV-150` | Four log lines of three helpers name no app and no user |
| `packages-modules-permission/0012-lose-no-location-notice` | `PS-REV-151` | The refresh of the notices takes the lock, and the file is replaced as a whole (`AtomicFile`) |

Callers that `selfcheck.py --verify` lists beyond the commit messages:

- `system-logging/0002`: `service_status` of `LogReader` is the one of upstream.
- `0125`: `forgetSystemLogs` of `UserController`, `forgetSpacesAfterRuntimeRestart` and `removeUserState` of `UserManagerService` call
  `SystemLogs.forget` as before, which calls `schedule`.
- `0126`: `continueStartUserInternal`, `processScheduledStopOfBackgroundUser`, `rescheduleStopOfBackgroundUser`,
  `scheduleAlarmToAutoLockPrivateSpace`, `getUserFile`, `getUserListFile` and `saveLogToFile` call a `schedule` or a file of
  another class.
- `0128`: `FgsManagerController` has a `showDialog` of its own; `getDefaultManageAppPermissionsIntent` is unchanged. Doors: the dialog
  is shown by `showDialog` only.
- `packages-modules-permission/0010`: `sendDirectlyToSettings` runs again for the same group and finds no callback. `isAllowButton`,
  `onCreate`, `onPause`, `dispatchTouchEvent`, `onKeyDown`, `onKeyUp`, `onBackPressed`, `onSaveInstanceState`, `saveInstanceState`,
  `onPermissionRationaleClicked`, `finishAfterTransition`, `onEnterAnimationComplete`, `onDestroy`, `autoGrantNotify`,
  `shouldReturnPermissionState`, `isExpressiveDesignEnabled`, `logClickedButtons`, `logRequestedPermissionGroups` and the other
  lifecycle callbacks of `PrivateSpacePages` (`onActivityPreCreated`, `onActivityCreated`, `onActivityResumed`, `onActivityPaused`,
  `onActivityStopped`, `onActivitySaveInstanceState`, `onActivityPostSaveInstanceState`, `onActivityDestroyed`) are unchanged. The
  session number of a request is in its saved state, so a request that the system makes again still finds its mark.
- `packages-modules-permission/0011`: `updateAsync`, `setValue`, `onActive`, `onInactive`, `onPackageUpdate`, `onPermissionChange` and
  `getSafetyLabelSharingPurposesForGroup` are unchanged. Doors: the log lines of the three helpers that the job calls; the values
  that they give for a missing app stay.

Checked on 2026-12-27, nothing landed and nothing run on an image:

- `git apply --cached` in order, in an index of its own: `frameworks-base/0105` to `0128` on `a238fd66a37e`,
  `packages-modules-permission/0001` to `0012` on `960b368b1c99` and `system-logging/0001` to `0004` on `cb7d51609c1b`. The changed
  files are byte for byte the tested ones.
- `run-names-of-the-locked-space-test.sh`: 22 of 22, in three processes side by side. `PermissionAppWalkTest` holds two walks
  (`StateWalk`), 600 of the permission request and its pages and 400 of the notices, and the job of the safety labels with an app
  that goes at each call to the package manager. On the code before `0010` to `0012` its four tests fail.
- `run-logd-test.sh`: 58 of 58. `run-space-log-and-panel.sh`: `log` 8 of 8, `service` 4 of 4, `removed` 7 of 7.
- `fails-before.py` for each finding: the test passes with its patch and fails without it (`proofs.tsv`). For `0003` and `0004` of
  `system-logging` it needs `--keep logd/ClearUidsTest.cpp`: it does not take a `Test.cpp` for a test.
- Mutation of `0010` and `0012`, one planted defect at a time: 15 of 15 make a test fail. One passed at first; the event
  `END_REQUEST` of the walk is for it. The set is not kept as a script. For the other eight patches no
  mutation run is recorded.
- The changed classes are compiled by these runs against the jars of the emulator build; no type-check on the build server.

No run reaches: a page that the system really starts again for the request, `logd` behind the policy of a running phone, and the time
that an app waits during a clear. They are steps of `PSP-036` and `PSP-038`, the last one is not measured.

### Repairs after the third reading (2026-12-27, `frameworks-base/0129`..`0131`, `packages-modules-permission/0013`, `0014`)

Base: the patches above on the same heads. The findings are in the section "Delta review of the second repairs" of the audit. No
reader has read these patches.

| Patch | Finding | Change |
| --- | --- | --- |
| `frameworks-base/0129-clear-home-lines-at-each-restart` | `PS-REV-152` | After a restart of the system server the home app of every user loses its lines, with and without a space |
| `frameworks-base/0130-show-the-refused-privacy-dialog` | `PS-REV-155` | The second version of the privacy dialog shows its dialog itself when the animator refuses it |
| `frameworks-base/0131-let-the-animator-show-in-its-tests` | `PS-REV-155` | Test code: the mock of the animator of the two tests of `PrivacyDialogControllerV2Test` with a chip view says that it showed the dialog. Without this they fail on `0130` |
| `packages-modules-permission/0013-name-no-user-that-goes` | `PS-REV-153` | The job of the safety labels and the live data of the install source take a user that is gone as a missing app |
| `packages-modules-permission/0014-say-what-a-lock-leaves-open` | `PS-REV-154` | A comment only |

`selfcheck.py --verify` lists beyond the commit message of `0014`: `isAllowButton`, `onCreate`, `onPause`, `onKeyDown`, `onKeyUp`,
`onSaveInstanceState`, `onPermissionGrantResult`, `onPermissionRationaleClicked`, `onBackPressed`, `finishAfterTransition`,
`onDestroy`, `isExpressiveDesignEnabled`, `onEnterAnimationComplete` and `dispatchTouchEvent` are unchanged. Doors: none, no
behaviour changes. Same pattern: none. The two test methods of `0131` have no caller but the test runner.

`getInstallSourceInfo` of `0013` is private and called by `loadDataAndPostValue` only; other methods of that name are of other
classes. Doors of `0130`: `dismissDialog` closes what `dialog` holds, `getDefaultManageAppPermissionsIntent` shows nothing. Failures
of `0013`: both catches answer as for an app that is gone and keep nothing; the next run of the job makes its list anew.

Checked on 2026-12-27, nothing landed and nothing run on an image:

- `git apply --cached` in order, in an index of its own: `frameworks-base/0105` to `0131` on `a238fd66a37e` and
  `packages-modules-permission/0001` to `0014` on `960b368b1c99`. The changed files are byte for byte the tested ones.
- `run-names-of-the-locked-space-test.sh`: 23 of 23; `jobNamesNoUserThatGoesWhileItRuns` is new.
- `run-space-log-and-panel.sh`: `removed` 7 of 7, `log` 8 of 8, `service` 4 of 4, `dialog-walk` 3 of 3, `dialog` 37 of 37,
  `dialog-v2` 39 of 41. The two that fail are the tests of `0131`: they need the layouts of SystemUI, so they are compiled and not run.
- `fails-before.py` for `PS-REV-152`, `-153` and `-155`: the test passes with its patch and fails without it (`proofs.tsv`).
  `PS-REV-154` is a comment.

No run reaches: a real restart of the system server, a real removal of a user while the job runs, and the dialog on a phone. The
`stop` part (`UserControllerTest`) was not run: these patches change nothing of it. No mutation run and no type-check on the
build server. On `lynx` (`adb shell aflags list`, 2026-12-27) `fix_dialog_anim_collapse_flicker`, `grouped_privacy_chip` and
`expand_collapse_privacy_dialog` are enabled.

### A user that is removed while its data are made (`frameworks-base/0136`, `packages-modules-permission/0015` to `0022`)

Written on 2026-12-28 on `frameworks/base` `8518b07cf1c8` and `packages/modules/Permission` `62c0d92dea11`. Landed on both
trees the same day, in no image. A reading on 2026-12-28 found no defect in `0136` and `0015`, and that four more loaders of the permission
app still end it for a removed user (`PS-REV-157`); `0016` repairs those, and `0017` to `0019` every other call that makes the
context of a user (`PS-REV-158`; owner, 2026-12-28: patch them too). A reader of `0016` to `0019` found two defects on the same day,
and the author one more; `0020` to `0022` repair them and nobody else has read these.

| Patch | Finding | Change |
| --- | --- | --- |
| `frameworks-base/0136-no-user-in-context-error` | `PS-REV-156` | The exception of `createContextAsUser` for a user that is gone names no user number |
| `packages-modules-permission/0015-end-data-of-a-removed-user` | `PS-REV-156` | `PermStateLiveData` and `UserSensitivityLiveData` make the context of the user when they load, and give null for a user that is gone |
| `packages-modules-permission/0016-end-no-list-over-a-removed-user` | `PS-REV-157` | The special location and storage state of an app of a removed user are those of an app without them; the lists of hibernated apps and of the use of apps leave that user out and keep the others |
| `packages-modules-permission/0017-answer-for-a-removed-user` | `PS-REV-158` | `Utils.getUserContext` gives a context for a user that is gone too, through which the system finds no apps; `getUserContextOrNull` gives null, for what writes, starts or lists. All makers go through the two, and the catches of `0015` and `0016` became that null. The log lines that such a user reaches name nothing |
| `packages-modules-permission/0018-log-no-app-of-a-removed-user` | `PS-REV-158` | `disableApp` asks for the user before it logs the app |
| `packages-modules-permission/0019-answer-in-the-role-library` | `PS-REV-158` | `UserUtils.getUserContext` of `role-controller`, which the pages of the default apps use, gives the same context for a user that is gone |
| `packages-modules-permission/0020-no-context-of-a-user-seen-before` | `PS-REV-159` | `getUserContextOrNull` asks for the serial number of the user first, so the context that was made while the user was there is not given out after its removal |
| `packages-modules-permission/0021-store-no-notice-of-a-removed-user` | `PS-REV-160` | The writer of the file of the location notices leaves out an entry whose user has no serial number |
| `packages-modules-permission/0022-show-no-removed-user` | `PS-REV-161` | `Utils.shouldShowInSettings` and `UserRepository.shouldShowInQuietMode` answer no for a user that is gone, for which `getUserProperties` throws |

The context for a user that is gone is that of the package `android`, which `ContextImpl.createPackageContextAsUser` makes without a
lookup. Its files are those of the own user, so no file goes through it: `BackupHelper` keeps the throw, inside the `try` of each
caller, and so does `LegacyRoleFallbackEnabledUtils`, which runs only without `system_server_role_controller_enabled`, a flag that
every release configuration of the tree has on. `LightInstallSourceInfoLiveData` and `SafetyLabelChangesJobService` keep the catch of `0013`. The services of the module in
the system server run as `android`, so their `createContextAsUser` never throws. A locked space
keeps its serial number for the app, which holds `MANAGE_USERS`, and a user counts as there until its removal ends. Open: a user that
goes between the check and the call that follows; the hibernation job then counts its apps in one notice, and the location check can
log its number when the notice is refused. `SmartAsyncMediatorLiveData` runs `loadDataAndPostValue` in its
coroutine and takes the early return; the other consumers are in the patch messages.

- `git apply --cached` on those two heads: all apply in order.
- `run-names-of-the-locked-space-test.sh`: all pass, with `permissionStateOfAUserThatGoesIsThatOfAMissingApp` and
  `sensitivityOfAUserThatGoesIsThatOfAMissingApp` new; `fails-before.py`: both fail without `0015` (`proofs.tsv`).
- `0016`: 29 of 29 tests pass, with `groupOfAUserThatGoesIsNoSpecialOne`, `storageOfAUserThatGoesIsNotGranted`,
  `hibernatedAppsOfTheOtherUsersStayWhenOneGoes` and `useOfTheOtherUsersStaysWhenOneGoes` new; all four fail without it.
- `0017` to `0019`: 32 of 32 tests pass. `aUserThatGoesIsAskedInVain` asks the app in 38 ways about an app of a user that is gone
  and of a user that lacks the app, and compares the answers and the log; `aUserThatGoesGetsNothing` and
  `marksOfTheOwnerStayWhenAUserGoes` are new too. All three fail without `0017`, the second also without `0018` and the first without `0019`. The whole
  app compiles with the flags of the module, and no warning is about a changed file (the module fails on a warning). Ten changes that
  undo one choice each, in one copy, are each named by the failing tests. Read and not run: the two preferences of the
  safety center, `WorkPolicyInfo` and `EnhancedConfirmationDialogActivity`. The test makes up the packages and the services of the
  phone; that the real ones answer a user that is gone in the same way was read in their source.
- `0020` to `0022`: 34 of 34 tests pass, with `aUserThatWasSeenAndGoesGetsNothing` and `aUserThatIsGoneIsNotShown` new;
  `noMarkOfTheOwnerIsLost` now also dismisses a notice of a removed user. Each patch has a test that fails without it
  (`proofs.tsv`), and the whole app compiles as above.
- `0136` changes the text of an exception and no run reaches it. `typecheck-duress-frameworks.sh` ends `typecheck: OK`,
  and with `TC_PROBE_ALL=1` it ends `typecheck: FAILED`.

### Landing on the emulator tree (2026-12-27, owner)

Landed with `git am`, everything of the package that the tree did not hold:

| Patches | Project | From | Head |
| --- | --- | --- | --- |
| `frameworks-base/0105` to `0131` | `frameworks/base` | `a238fd66a37e` | `8518b07cf1c8` |
| `packages-apps-Launcher3/0011` to `0014` | `packages/apps/Launcher3` | `8e8df66070d4` | `1a62f8621ed8` |
| `packages-apps-Settings/0008` | `packages/apps/Settings` | `74d2d341d1f6` | `47afceed5f83` |
| `packages-modules-permission/0001` to `0014` | `packages/modules/Permission` | `960b368b1c99` | `62c0d92dea11` |
| `art/0001`, `0002` | `art` | `6a459adafb78` | `f49824e78324` |
| `system-logging/0001` to `0004` | `system/logging` | `cb7d51609c1b` | `d2b91c376b19` |

`art` and `system/logging` stood on a detached head and are on the branch `oblivios-2026110200`. In each project the tree after
`git am` equals that of a dry run in an index of its own, and each commit equals its patch by `git patch-id --stable`. No module
and no image was built and nothing was run. The build server's tree was not touched.

### Landing on both trees (2026-12-28, owner)

The emulator tree got `frameworks-base/0132` to `0136` and `packages-modules-permission/0015` to `0022`. The build tree of the
phones got everything it did not hold: `frameworks-base/0116` to `0136`, `packages-apps-Settings/0008`,
`packages-modules-permission/0001` to `0022` and `system-logging/0001` to `0004`. Both trees now hold the whole package. The
heads, which other packages share, and the checks are in the foundation repository
(`docs/research/build-and-signing-engineering-notes.md`, "The landing on both trees of 2026-12-28"). No module and no image
was built and nothing was run.

## Apply

With no build running and clean build trees:

```sh
git -C frameworks/base am <path>/privacy/private-space/patches/frameworks-base/0*.patch
git -C packages/apps/Settings am <path>/privacy/private-space/patches/packages-apps-Settings/00*.patch
git -C packages/apps/Launcher3 am <path>/privacy/private-space/patches/packages-apps-Launcher3/00*.patch
git -C system/vold am <path>/privacy/private-space/patches/system-vold/00*.patch
git -C system/core am <path>/privacy/private-space/patches/system-core/00*.patch
git -C packages/modules/DnsResolver am <path>/privacy/private-space/patches/packages-modules-DnsResolver/00*.patch
git -C art am <path>/privacy/private-space/patches/art/00*.patch
git -C packages/modules/Permission am <path>/privacy/private-space/patches/packages-modules-permission/00*.patch
git -C system/logging am <path>/privacy/private-space/patches/system-logging/00*.patch
git -C packages/modules/StatsD am <path>/privacy/private-space/patches/packages-modules-StatsD/00*.patch
```

## Verification

- Host test (`bash privacy/private-space/test/run.sh <frameworks/base at the base above>`, 2026-12-15):
  `BoolSettingDefaultTest: OK`. Three deliberate defects in patch `0002` (the old default on the unset path, the old
  default on the malformed path, the caller's user in place of the asked one) each make it fail.
- `git am` of `frameworks-base/0001` and `0002` on the unpatched pre-images, in a local repository (2026-12-15): applied.
  `git apply --check` of `packages-apps-Settings/0001`: OK.
- Build-server `javac` type-check of `frameworks-base/0001` and `0002` (2026-12-15, `typecheck-duress-frameworks.sh`,
  3 production Java files): `errors in base: 0, in head: 0` -> `typecheck: OK`; planted-error control
  (`TC_PROBE_ALL=1`) -> `typecheck: FAILED` (621 new errors, in all 3 files).
- Build-server v2 `AccountsDbTest.java` + `AccountsDb.java` `javac` type-check (2026-12-15, against `services.core.unboosted.jar`, `framework.jar`, `junit`, `mockito`, and `androidx.test`): clean `base rc=0 errors=0`, `head rc=0 errors=0`, `0 new errors -> OK`; planted-error control (`nonExistentMethodForControl()`) -> `rc=1 errors=1`.
- Build-server v2 `aapt2 compile` check for `packages-apps-Settings/0001` (`res/values/strings.xml`, 2026-12-15): clean `aapt2 base: OK`, `aapt2 head: OK`; planted-error control (unescaped apostrophe) -> `aapt2 control: FAILED (expected)`.
- Landed on the build tree with `git am` on 2026-12-15 (owner): `frameworks/base` `1b9e56b5a28b` (tree
  `d1548b48d15c`) on `3b5699edcb1a`, `packages/apps/Settings` `8f13c2e5e635` (tree `03a271b11cc2`) on
  `3635d8faeb04`, branch `oblivios-2026110200` of each, both clean; the blobs of the four `frameworks/base` files equal
  those of the disposable repository and `strings.xml` is `0f0e4d0` as the patch says. The series lie in
  `/srv/oblivios/landing-20261215-private-space/`.
- Not yet run: module and emulator build (owner, 2026-12-15: no build yet), `AccountsDbTest`, and the emulator rows
  `PSP-001`, `PSP-002`, `PSP-010` and `PSP-011`.
- Landed on the emulator tree on 2026-12-15 (owner): `frameworks/base` `2e225a9483b3` (tree `ed89b2453fbc`),
  `packages/apps/Settings` `79ddd02ced4a`; the blobs of the changed files equal those of the build tree. Not built there.

## One note on the Private space page (PSP-039, 2026-12-27)

`packages-apps-Settings/0008`, written on `packages/apps/Settings` `8d0d1ae0f238`, after the page on `lynx`
`2026122701` showed two information icons. The VPN sentence leaves its own footer preference (`0005`) and the
controller of the stock footer adds it to the stock text. Type check of the controller with the decoy set-up sources
(`typecheck-decoy-setup.sh`): `head` exit 0. `setUpFooter_addsTheVpnSentenceToTheStockText` needs a module build and
was not run. On the emulator tree since 2026-12-27 and on the build tree of the phones since 2026-12-28, in no image.

## Traces that a removal and an uninstall leave (PSP-040 to PSP-043, 2026-12-27)

Written against the files of the emulator tree (`frameworks/base` `8518b07cf1c8`, a disposable repository
`.worktrees/lynx-fail-rows/emu/frameworks-base`), after `PSP-006` and these rows failed on `lynx` `2026122701`.

| Patch | Row | Change |
| --- | --- | --- |
| `frameworks-base/0132` | `PSP-040` | Do Not Disturb access and its rules are cleared only for the user that the app left; upstream cleared them for the owner too. |
| `frameworks-base/0133` | `PSP-041` | The app-op service makes no entry for a user that does not have the app. |
| `frameworks-base/0134` | `PSP-042` | The Compartments files are written again after a removal, also when the removed user or app had no setting of its own. |
| `frameworks-base/0135` | `PSP-043` | No registered-services cache is written for a user that is being removed. |

`typecheck-duress-frameworks.sh` ends `typecheck: OK` and fails with a planted error `[measured]` 2026-12-27. The device
rows have not run. Landed on both trees on 2026-12-28, in no image. Read once by one reader, which reported nothing on them.

`0132` on `2026121600` (moved 2026-12-28, not compiled there): upstream added the contextual mode service
(`Flags.refactorModesCode`), under which `NotificationManagerService` has no zen mode helper and no condition providers
of its own. The patch now removes the rules only where the helper exists, and takes the call that cleared the policy
access of the current user out of `ContextualModeManagerService` too. The flag is on under `cp4a` (read in
`build/release`, not on a device).

## Universal Clipboard off (ADR-550, `REB-12`)

`build-release/0001`, written on `2026121600`: `android.companion.universal_clipboard` is `DISABLED` under `cp4a`.
Upstream's service reads and sets the clipboard through `ClipboardManagerInternal`, past the clipboard gates. With the
flag off `TaskContinuityManagerService` registers no listener and enables no controller. `git am` applies it; not built.

## Repairs of the reading on `2026121600` (2026-12-29, ADR-558)

Gemini read the moved patch layer; the findings are in the foundation repository
(`docs/reviews/2026-12-28-upstream-move-review.md`). Written on `2026121600`, not landed, not built.

| Patch | Finding | Change |
| --- | --- | --- |
| `frameworks-base/0137` | `REB-142` | `MediaSessionService` compiles again, and a listener for the media key session gets its first call |
| `frameworks-base/0138` | `REB-141` | The start of input that upstream posts is dropped when the session, the client, the connection or the editor has changed, so a keyboard gets no editor of a closed space |
| `frameworks-base/0139` | `REB-134` | A failed install for all users is not written to the security log while a space exists, as a failed uninstall |
| `frameworks-base/0140` | `REB-139` | The holder of an accessibility overlay is released also for a surface that is absent or released |
| `frameworks-base/0141` | `REB-135` | The whole view of an open bubble of a closed space and its menu are withheld from the services of user 0 |
| `frameworks-base/0142` | `REB-136` | Such a bubble is not counted in the label of the stack, not chained in the order of the open row and not listed in the overflow while a service runs |
| `packages-modules-DnsResolver/0004` | `REB-137` | An answer that the cache refuses ends the request that later lookups wait for |
| `packages-apps-Launcher3/0015` | `REB-144` | The new containers of the taskbar withhold an app of a closed space, as `TaskbarView` does |
| `frameworks-base/0143` | `REB-154` | A failed install or uninstall of a user that is gone is not written to the security log (delta review) |
| `frameworks-base/0144` | `REB-160` | The deletions that follow the removal of a space name no package in the security log or an atom |
| `frameworks-base/0145` | `REB-165` | A failed install or uninstall asks about a space when it happens, and counts one that is being made or removed |
| `frameworks-base/0146` | `REB-205` | The two statsd atoms of a failed install name no package where it can be about a space |
| `frameworks-base/0147` | `REB-202` | A failed uninstall for all users asks about every space, whatever user id its report carries |
| `frameworks-base/0148` | `REB-202` | The per-user removals that a delete for all users makes (app slots first, or the other users where one blocks it) report as that delete |

What `0147` and `0148` leave as before: an uninstall for one user that names a package of a space only is reported
under that user, with the name that the caller gave; a space that is gone between the request and a report that waits on
the main handler is not counted. The `EventLog` and `Slog` lines beside these reports were not read. Beside a space, the
two removals that the system itself makes for all users (an unused package, a data loader that cannot recover) now
report no failure.

Checks:

- `test/run-package-failures.sh <frameworks/base>` runs the writers of `PackageMetrics` for each kind of user and installer. Three
  cases failed before `0143`, four before `0144`, none after `[measured 2026-12-29]`; two failed before `0145`, none after, and
  its type check ends `typecheck: OK`, `FAILED` with an error planted in each file `[measured 2026-12-30]`. `test/run-doors.sh`
  ends with no problem on the tree with `0145`. `dph-doors.tsv` holds the gates of `DeletePackageHelper`; on the
  code before the repairs of `REB-202` it reports three gates gone `[measured 2026-12-30]`. Its list holds the three entries of `UserController` that `REB-183`,
  `REB-184` and `REB-189` changed; with those and the repairs of the delta review it ends with no problem.
- `test/run-package-failures.sh` also runs the two splits of `DeletePackageHelper`, cut out of its source; before
  `0146`, `0147` and `0148` it failed, with them `OK` `[measured 2026-12-30]`. `typecheck-duress-frameworks.sh` with
  `TC_SYSTEMUI_CORE=1` on these and the patches of `duress-unlock-decoy` of the same day: `typecheck: OK`.
  `SlotKeepsNoDataTest` was not run: it compiles against the build output of the old base, which lacks what the new
  `DeletePackageHelper` uses.
- `typecheck-duress-frameworks.sh` on the six `frameworks-base` patches and those of `duress-unlock-decoy`, Shell library
  included: `typecheck: OK`, and `typecheck: FAILED` with an error planted in `BubbleStackView` `[measured 2026-12-29]`. The classes
  are those of the last build, on the old base, so lines that name something new of `2026121600` are not checked.
  `DnsResolver`, `Launcher3` and every test are not compiled. `ResolvCacheTest.PendingRequest_AnswerRefused` has not run.
- `test/run-doors.sh <frameworks/base>` holds each entry of five classes against a decision: `WindowManagerService`,
  `UserController`, `PackageMetrics` (each writer of a log or an atom), `AbstractAccessibilityServiceConnection` (each call to the
  service) and `InputMethodManagerService` (each method that gives an editor away). No problem with the patches; without them it
  names `REB-134`, `REB-139` and `REB-141` `[measured 2026-12-29]`. A list holds that the text of a gate is there, not what it does.

Open:

- `0142` leaves a gap where a withheld icon lies in the open row. The overflow icon itself would tell that there is a row if
  `enable_optional_bubble_overflow` is ever turned on.
- `REB-148`: the launcher names and counts the bubbles of the bubble bar without a gate. A phone does not show that bar.
- `0144` also leaves out the late deletions of an ordinary user that was removed: nothing tells the two apart by then.

## `0149` to `0156`: statistics and logs that name a Private Space

Statistics, failure events and `uiderrors.txt` lines for all users are left out while a Private Space is or was there
since the start (owner, 2026-12-30). REB-206, REB-207, REB-195, REB-213 to REB-217. `0149` keeps that answer from the
registration of a space. Tests: `test/run-package-failures.sh` and `test/run-doors.sh`, whose list
`test/statistics-doors.tsv` holds the decision for every writer of `pm/` and `apphibernation/`.

Open: the native key events of keystore. Type check: no new error. Not read by a second reader, not run on a device.

## No statsd data on a `user` build (ADR-573, REB-220)

`packages-modules-StatsD/0001`, a project that no patch of the layer changed before. A pulled or pushed atom holds a
uid, and a uid holds the user number. Where `ro.build.type` is not `eng` or `userdebug` (or cannot be read),
`StatsService` refuses the shell commands before the dispatch, adding a configuration and adding a subscription, answers
`dump` and `getMetadata` with nothing, keeps no list of packages, and at start deletes the stored configurations,
reports and metadata instead of loading them. So there is no `cmd stats`, no statsd part of a bug report, no statsd data
source in perfetto, and the CTS tests that read atoms fail. `lynx` is built `userdebug`: statsd is open there.

On `f0f5008cd9d9` (tag 2026121600); written on `dfbb692f4c2a` (tag 2026110200) and merged three-way onto the new base
without a conflict, tree `cc8f0acbbb31` after `git am` (`patch-order.txt`). Upstream opened the subscriptions to the
system uid there, which the gate of `addSubscription` covers; its new suspend callback counts wake-ups and no uid. The
build server has no ObliviOS branch of the project: `rebase-branches.sh` makes it from the recorded tree.

- `test/statsd_doors.py <packages/modules/StatsD>` holds each method of `StatsService` against a decision: 9 problems
  before the patch, none after `[measured 2026-12-30]`. It holds that a gate is there, not what it does.
- Two cases in `statsd/tests/StatsService_test.cpp`. Nothing was compiled or run: no `protoc` on the workstation.

Read at the first image, on `stallion`: `cmd stats print-uid-map` says `statsd is off on this build`, `dumpsys stats
--metadata` gives nothing, a perfetto trace with the statsd source ends, `pidof statsd` stays the same, Settings >
Battery and Safety Center work.

## `packages-modules-StatsD/0002` to `0004`: a `user` build keeps nothing (REB-229 to REB-231)

- `0002` (REB-229): no removed package is noted in the uid map.
- `0003` (REB-230): the event queue is read empty and no atom is processed, so no isolated uid map and no train info.
  Start also deletes `/data/misc/train-info`; no experiment id is answered.
- `0004` (REB-231): a report is empty, a query is answered with a failure, and a shutdown, the end of statsd and a
  restart of `system_server` write nothing.
- `test/run-statsd-user-build.sh <packages/modules/StatsD> [finding]` compiles nine methods of `StatsService` against
  stubs and runs them as a `user` and as a `userdebug` build: 10 problems before the three patches, none after. The
  rest of statsd is not compiled, and nothing runs on a device. `test/statsd_doors.py` asks the gate of these methods
  too: 8 problems with `0001` alone, none with `0004`.

## Move to `2026122600`: build fixes (2027-01-01)

The first compile of the moved patches (`lynx`) failed on upstream changes that no conflict showed.
`frameworks-base` `0157` uses `@Hide` where upstream's API check refuses the javadoc tag; `0158` passes the PCC flag
that `getNonDefaultPackageModes` takes now; `packages-modules-permission` `0023` marks the unused parameter of
`DumpableLog.initialize`, which the build treats as an error. Not run on a device.

`packages-modules-permission` `0024` imports `RequestAccessActivity` from `appinteraction.ui`, where that tag has it. The
new dialog asks about the apps of its own user and an app waits for its answer, so it stays open at a lock as before
(`RequestAccessViewModel` takes `Process.myUserHandle()`). `javac` of the whole `PermissionController-lib` on the build
tree ends 0 with the changed file. Landed as `c8a568893`, not run on a device. `test/NamesOfTheLockedSpaceTest.kt` imports the new
package and does not compile against a tree of an older tag; it was not run.

`art` `0003` hides `USER_REMOVAL_CLEANUP_DELAY_MS` of `DexUseManagerLocal` with `@Hide`, as upstream does for the other
constants of that file; the API check of ART refused the javadoc tag. Landed as `836195d863`; the `lynx` image
build `2027010101` of the same day passed with it. Not run on a device.

## `0159`: no space app in the battery statistics (2027-01-02, `PSP-006`)

On `lynx` `2027010101` the name of an app of a removed space stayed in `batterystats-daily.xml` (7 times) and in the
battery history (10 times). `BroadcastController` records every package added or removed by name, for every user, and
the history takes the events of each uid with the package name. `0159` records no package of a Private Space
(`PackageMetrics.mayTellOfPrivateSpace`, ADR-481) and marks the space in `BatteryStatsHistory` as the decoy is marked
(`UserController.startUserInternal`). The same mark keeps the space out of the wakeup and graphics statistics.

Price: Settings attributes the battery use of a space app less exactly, because the history leaves out its sensor and
process events. Not read: whether an event of a uid of user 0 carries a package name of a space, and process
statistics (`ProcessStatsService`, `/data/system/procstats`), which have no gate and which a search for the plain name
does not find.

Checks: `test/run-package-history.sh <frameworks/base>` and the battery history check of
`credential/duress-unlock-decoy/test/run-decoy-world.sh` failed without the patch and pass with it. Not landed, not
run on a device.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/frameworks-base/0034-serve-tripwire-decoys-to-a-private-space.patch` | `patches/frameworks-base/0027-exclude-private-space-from-tripwire.patch` |
| `patches/frameworks-base/0077-empty-list-for-unrelated-user.patch` | `patches/frameworks-base/0061-launcher-calls-hide-the-profile.patch` |
| `patches/frameworks-base/0086-borrow-archived-icon-only-in-profile-group.patch` | `patches/frameworks-base/0073-no-archived-icon-of-hidden-profile.patch` |
| `patches/frameworks-base/0090-tell-only-own-grant-about-hidden-profile.patch` | `patches/frameworks-base/0084-answer-full-uri-check-as-for-unused-id.patch` |
| `patches/frameworks-base/0093-refuse-service-screenshot-of-open-space.patch` | `patches/frameworks-base/0083-leave-launcher-out-of-service-captures.patch` |
| `patches/frameworks-base/0098-editor-user-only-from-its-request.patch` | `patches/frameworks-base/0096-reply-to-a-space-is-its-client.patch` |
| `patches/frameworks-base/0100-drop-lookup-that-did-nothing.patch` | `patches/frameworks-base/0079-close-further-existence-oracles.patch` |
| `patches/frameworks-base/0101-private-compute-plain-lookup.patch` | `patches/frameworks-base/0079-close-further-existence-oracles.patch` |
| `patches/frameworks-base/0108-make-visibility-check-private-again.patch` | `patches/frameworks-base/0106-native-package-query-of-hidden-user.patch` |
| `patches/frameworks-base/0119-clear-log-unnoticed-by-an-app.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0121-try-a-failed-log-clear-again.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0123-check-each-part-of-the-log-clear.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0124-clear-log-after-a-system-crash.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0125-ask-logd-over-binder.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0126-close-log-viewer-of-the-first-user.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0127-keep-lines-of-other-home-apps.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0129-clear-home-lines-at-each-restart.patch` | `patches/frameworks-base/0116-empty-log-when-a-space-stops.patch` |
| `patches/frameworks-base/0140-release-the-overlay-holder.patch` | `patches/frameworks-base/0080-attach-window-overlay-through-holder.patch` |
| `patches/frameworks-base/0149-keep-the-space-answer-after-removal.patch` | `patches/frameworks-base/0145-ask-about-a-space-at-a-package-failure.patch` |
| `patches/packages-apps-Launcher3/0010-search-again-on-the-views-thread.patch` | `patches/packages-apps-Launcher3/0008-search-again-when-withholding-changes.patch` |
| `patches/packages-apps-Launcher3/0011-withhold-bottom-view-of-the-space.patch` | `patches/packages-apps-Launcher3/0004-report-as-if-the-space-is-absent.patch` |
| `patches/packages-apps-Settings/0006-guard-null-private-space-handle-in-ps-bool-pref.patch` | `patches/packages-apps-Settings/0002-add-private-space-calls-and-sms-switch.patch` |
| `patches/packages-modules-StatsD/0003-keep-no-atom.patch` | `patches/packages-modules-StatsD/0001-hand-out-no-statsd-data-on-user-builds.patch` |
| `patches/packages-modules-permission/0006-keep-two-more-dialogs-open.patch` | `patches/packages-modules-permission/0004-close-pages-that-showed-the-space.patch` |
| `patches/packages-modules-permission/0010-count-no-lock-as-an-answer.patch` | `patches/packages-modules-permission/0004-close-pages-that-showed-the-space.patch` |
| `patches/packages-modules-permission/0014-say-what-a-lock-leaves-open.patch` | `patches/packages-modules-permission/0004-close-pages-that-showed-the-space.patch` |
| `patches/packages-modules-permission/0018-log-no-app-of-a-removed-user.patch` | `patches/packages-modules-permission/0017-answer-for-a-removed-user.patch` |
| `patches/packages-modules-permission/0020-no-context-of-a-user-seen-before.patch` | `patches/packages-modules-permission/0017-answer-for-a-removed-user.patch` |
| `patches/packages-modules-permission/0023-mark-unused-context-of-log.patch` | `patches/packages-modules-permission/0009-store-no-log-lines.patch` |
| `patches/packages-modules-permission/0024-follow-moved-request-dialog.patch` | `patches/packages-modules-permission/0004-close-pages-that-showed-the-space.patch` |
