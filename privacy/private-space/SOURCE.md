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
- `frameworks/base/services/core/java/com/android/server/pm/UserTypeFactory.java`: `fde247053bb7a9f452c25d099c25869c4f0e9098`
- `frameworks/base/services/core/java/com/android/server/pm/UserManagerService.java`: `1e3745d37bc2759c28b34378a4f06e8a6fa68717`
- `packages/apps/Settings/res/values/strings.xml`: `73e264d0a266d81261e86292ffb423cdc15294e2`

## Patches (Slice 1 — Area A: `PS-01`, `PS-02`, `PS-12`)

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0001-oblivios-close-accounts-CE-database-on-user-stop.patch` | `PS-12` (`PSP-010`) | Close `accounts_ce.db` on user stop | `AccountsDb.java`, `AccountsDbTest.java` | Upstream `AccountsDb.close()` only closes `mDeDatabase`, leaving `mCeDatabase` (`accounts_ce.db`, `-wal`, `-shm`) open in `system_server` after `AccountManagerService.purgeUserData` and blocking `vold` CE key eviction. Now clears `mDeDatabase.mCeAttached`, closes and nulls `mCeDatabase` in a `try`/`finally` before closing `mDeDatabase`, exposes package-private `getReadableCeDb()` for unit testing, and verifies `SQLiteDatabase.isOpen() == false` plus `SQLiteException` after `close()` in `AccountsDbTest.java`. |
| `frameworks-base/0002-oblivios-default-immediate-session-end-on-lock-for-p.patch` | `PS-01` (`PSP-001`, `PSP-002`) | Default immediate session end on lock for Private Space | `BoolSetting.java`, `ExtSettings.java` | Upstream `DISALLOW_DELAYED_LOCKING_ON_USER_STOP` defaults to `false` for all users. Adds a package-private non-caching factory `BoolSetting.withPerUserDefault` (zero `@SystemApi` changes, avoids constructor overload ambiguity with `SCRAMBLE_SIM_PIN_LAYOUT`) and wires `ExtSettings::isPrivateProfileUser` (catching `SecurityException` on both same-user `isPrivateProfile()` and cross-user `getUserInfo()`, logging warnings on fallback) so unset/malformed values default to `true` for `USER_TYPE_PROFILE_PRIVATE` and `false` for all other user types while preserving explicit `0`/`1` opt-outs. |
| `frameworks-base/0003-oblivios-disable-start-with-parent-and-default-auto-.patch` | `PS-02` (`PSP-011`) | Disable `startWithParent` and default auto-lock to device lock | `UserTypeFactory.java`, `UserManagerService.java` | Upstream sets `.setStartWithParent(true)` on `USER_TYPE_PROFILE_PRIVATE` (racing with `UserManagerService.systemReady()`'s async `autoLockPrivateSpace()`), falls back to `PRIVATE_SPACE_AUTO_LOCK_AFTER_DEVICE_RESTART` when `PRIVATE_SPACE_AUTO_LOCK` is unset, and does not arm the keyguard auto-lock listener on post-boot Private Space creation if `PRIVATE_SPACE_AUTO_LOCK` is never explicitly written. Sets `.setStartWithParent(false)`, changes the four unset fallbacks to `PRIVATE_SPACE_AUTO_LOCK_ON_DEVICE_LOCK`, arms auto-lock listeners via `mHandler.post()` on Private Space creation, and tracks `mIsKeyguardLockedStateListenerRegistered` to prevent duplicate registrations while preserving `UserManagerServiceMockedTest` expectations. `UserManagerServiceUserTypeTest.java` has no `USER_TYPE_PROFILE_PRIVATE` assertion and was left untouched. |
| `packages-apps-Settings/0001-oblivios-clarify-private-space-separate-lock-setup-c.patch` | `PS-02` (`PSP-011`) | Clarify Private Space separate-lock setup copy | `res/values/strings.xml` | Updates `private_space_lockscreen_summary` (English `values/strings.xml` only for Alpha; localized overlays retain upstream wording until localization) to state plainly that a separate lock protects Private Space's encryption key independently of the device screen lock while keeping both buttons selectable. `PrivateSpaceMaintainer.PRIVATE_SPACE_CREATE_AUTO_LOCK_VAL` is intentionally left at upstream `AFTER_DEVICE_RESTART` so locking the screen mid-wizard does not lock Private Space before separate-lock setup completes (`SetupPreFinishDelayFragment.java:107-108` already sets `PRIVATE_SPACE_AUTO_LOCK_DEFAULT_VAL = ON_DEVICE_LOCK` on setup completion). |

## Apply

With no build running and clean build trees:

```sh
git -C frameworks/base am <path>/privacy/private-space/patches/frameworks-base/000*.patch
git -C packages/apps/Settings am <path>/privacy/private-space/patches/packages-apps-Settings/000*.patch
```

## Verification

- Standalone logic-model host tests (`bash privacy/private-space/test/run.sh`, 2026-12-15): `PrivateSpaceAreaATest: 8/8 passed` / `ALL PASSED` (cross-user non-memoization, explicit override persistence, malformed fail-closed, same-user and cross-user `SecurityException`/null manager safety with warning logging, null-safe/idempotent/failure-path `AccountsDb.close()`, post-boot auto-lock listener arming/deduplication, and mutant controls). Note: these tests verify the standalone pure-JDK model, not the AOSP jars.
- Sequential `git apply --check` against clean base pre-images (2026-12-15, v2 patches): `fwb apply --check: OK` (`0001`..`0003`), `settings apply --check: OK` (`0001`).
- Prior v1 build-server `javac`/`aapt2` checks (2026-12-15) passed on the initial patches, but **v2 patches (`frameworks-base/0001..0003` including `AccountsDbTest.java`, and `packages-apps-Settings/0001`) are authored and have not yet been re-type-checked on the build server** (awaiting owner approval to run remote build-server type-check / landing).
- Not yet run: v2 build-server `javac`/`aapt2` type-check (including `AccountsDbTest.java`), landing via `git am`, module/emulator build (`framework-minus-apex`, `services`, `Settings`), and emulator validation (`PSP-001`, `PSP-002`, `PSP-010`, `PSP-011`) — awaiting owner approval after cause cards in the landing session.
