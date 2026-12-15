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
| `frameworks-base/0001-oblivios-close-accounts-CE-database-on-user-stop.patch` | `PS-12` (`PSP-010`) | Close `accounts_ce.db` on user stop | `AccountsDb.java`, `AccountsDbTest.java` | Upstream `AccountsDb.close()` only closes `mDeDatabase`, leaving `mCeDatabase` (`accounts_ce.db`, `-wal`, `-shm`) open in `system_server` after `AccountManagerService.purgeUserData` and blocking `vold` CE key eviction. Now clears `mDeDatabase.mCeAttached`, closes and nulls `mCeDatabase` in a `try`/`finally` before closing `mDeDatabase`, exposes package-private `getReadableCeDb()` for unit testing, and verifies `SQLiteDatabase.isOpen() == false` plus `SQLiteException` after `close()` in `AccountsDbTest.java`. |
| `frameworks-base/0002-oblivios-default-immediate-session-end-on-lock-for-p.patch` | `PS-01` (`PSP-001`, `PSP-002`) | Default immediate session end on lock for Private Space | `BoolSetting.java`, `ExtSettings.java` | Upstream `DISALLOW_DELAYED_LOCKING_ON_USER_STOP` defaults to `false` for all users. Adds a package-private non-caching factory `BoolSetting.withPerUserDefault` (zero `@SystemApi` changes, avoids constructor overload ambiguity with `SCRAMBLE_SIM_PIN_LAYOUT`) and wires `ExtSettings::isPrivateProfileUser` (catching `SecurityException` on both same-user `isPrivateProfile()` and cross-user `getUserInfo()`, logging warnings on fallback) so unset/malformed values default to `true` for `USER_TYPE_PROFILE_PRIVATE` and `false` for all other user types while preserving explicit `0`/`1` opt-outs. |
| `packages-apps-Settings/0001-oblivios-clarify-private-space-separate-lock-setup-c.patch` | `PS-02` (`PSP-011`) | Clarify Private Space separate-lock setup copy | `res/values/strings.xml` | Updates `private_space_lockscreen_summary` (English `values/strings.xml` only for Alpha; localized overlays retain upstream wording until localization) to state plainly that a separate lock protects Private Space's encryption key independently of the device screen lock while keeping both buttons selectable. |

No patch changes `startWithParent` or the auto-lock default (owner, 2026-12-15): the design, §4.1.3, names what
upstream already does for both.

## Apply

With no build running and clean build trees:

```sh
git -C frameworks/base am <path>/privacy/private-space/patches/frameworks-base/000*.patch
git -C packages/apps/Settings am <path>/privacy/private-space/patches/packages-apps-Settings/000*.patch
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
