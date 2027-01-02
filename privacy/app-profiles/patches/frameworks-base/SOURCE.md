# App Profiles — `frameworks/base` patches

**Tree state (2027-01-02):** the patch files up to `0101` are on the emulator tree, on the build tree of the phones and in
`lynx` image `2027010101`; `0102` to `0104` are in no tree and no image. A "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `frameworks/base` (branch `oblivios-2026110200`)
Base HEAD: `4097b1b9040dd40042e17dddbd2b6c3e8b7e25ec`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-slot-user-type-and-allowlist.patch` | Task 2 | Define `USER_TYPE_PROFILE_APP_SLOT` (`@SystemApi`, `core/api/system-current.txt`), `UserInfo.isAppSlotProfile()` / `usesSharedParentInfrastructure()`, `UserTypeFactory.getDefaultTypeProfileAppSlot()` (`maxAllowedPerParent=8`, `deleteAppWithParent=false`), and strict zero-bloat allowlist branch in `UserSystemPackageInstaller`. |
| `0002-service-aidl-permissions-wiring.patch` | Task 3 | Add `IAppProfilesService` AIDL, `AppProfileInfo`/`SlotInfo` Parcelables, `AppProfilesInternal`, `AppProfilesController`/`AppProfilesService` (`oblivios_app_profiles`), `MANAGE_APP_PROFILES`/`READ_APP_PROFILES` (`signature|privileged` + privapp allowlists), and `SystemServer` startup. |
| `0003-shared-parent-infrastructure.patch` | Task 4 | Replace `isCloneProfile()` with `usesSharedParentInfrastructure()` at verified parent-delegation sites (`StorageManagerService`, `ContentProviderHelper`, `ComputerEngine`, `BroadcastController`, `SettingsLib/Utils`) and map `USER_TYPE_PROFILE_APP_SLOT` in SystemUI `ProfileTypeRepositoryImpl`. |
| `0004-contacts-redirect-to-parent.patch` | Task 6 | Redirect `ContactsContract.AUTHORITY` and `ContactScopesApi.SCOPED_CONTACTS_PROVIDER_AUTHORITY` to parent user 0 in `ContentProvider.isAuthorityRedirectedForCloneProfile()` (zero `ContactsProvider` process in `APP_SLOT`). |
| `0005-quiesce-slots-on-duress-switch.patch` | Task 7 | Freeze and quiesce all `APP_SLOT` children of user 0 atomically in `RealUserQuiescer.quiesce(0)`/`unquiesce(0)` on Duress switch (including slots already stopped by the framework). |
| `0006-clear-policy-on-profile-delete.patch` | Task 8 | Clear the slot's per-`(userId, packageName)` Compartments policy via `CompartmentsInternal.removeAppPolicy(slotUserId, packageName)` in `AppProfilesService.PlatformBridge.uninstallPackageFromSlot`. |
| `0007-start-slots-visible-without-idle-process.patch` | Fix (`PRF-001`, `PRF-022`, `PRF-023`) | Start a slot with `startProfileWithListener` so it is visible with its parent (`PRF-022`); `com.android.systemui` joins `APP_SLOT_ALLOWLIST` and SystemUI's `BootReceiver` becomes `systemUserOnly`, so a slot has no second SystemUI (`PRF-023`); the OomAdjuster kills a system app process of an `APP_SLOT` user as soon as it is cached-empty (`PRF-001`). Source repository `.worktrees/app-profiles-slots` (base `b28fa7cf41ba`). Written and type-checked against the emulator image's jars with a planted-error control (ADR-440). Landed on the build tree and built on 2026-12-12; `PRF-001`, `PRF-022` and `PRF-023` pass on the emulator image. |
| `0008-start-slots-when-owner-unlocks.patch` | Fix (`PRF-024`) | The service starts every slot when user 0 is unlocked (`AppProfilesController.startSlots`, host test and mutants in `system-server/test/`). The framework starts only initialized profiles (`UserController.startProfiles`), so a slot whose `ACTION_USER_INITIALIZE` a reboot cut off never started again. Source repository `.worktrees/emu-round-2` (on `0007`). Type-checked against the emulator image's jars with planted-error controls. Landed and built on 2026-12-12; `PRF-024` passes on the emulator image. |
| `0009-no-user0-provider-without-shared-media.patch` | Fix (`DUR-177`) | `ContentProviderHelper.getContentProviderImpl` keeps user 0's record of a redirected authority only for a user with `mediaSharedWithParent`. Without this a user that shares nothing, the decoy among them, got user 0's contacts provider while its own was not published, and a system caller read and wrote the owner's contacts (`0004`). Source repository `.worktrees/dur-177-contacts-redirect` (base `649b7825277b`). Type-checked with a planted-error control. Landed on 2026-12-13 (head `10c19e249616`); built into the emulator image of that day, on which `DUR-177` passes. |
| `0010` (removed) | Fix (`DUR-184`) | `RemotePrintSpooler.bindLocked` fails at once when the bind returns false. GrapheneOS `2026121600` does this itself, so the patch was dropped on 2026-12-28 when the layer moved to it. It was part of the images on `2026110200`. |
## Move to `2026122600`: the API check (2027-01-01)

`0101` uses `@Hide` for the added APIs, as upstream's API check refuses the javadoc tag.

## Fixes of the test round on `lynx` `2027010101` (2027-01-02)

Written on `frameworks/base` `eb05e6bcc9cc`; not landed, in no image, read by nobody but the author.

| Patch | Row | Summary |
| --- | --- | --- |
| `0102-fabricated-overlay-for-a-slot-user.patch` | `PRF-044` | `OverlayManagerServiceImpl` also counts the users that the service was started for. A slot has no overlay package, so it was missing from `OverlayManagerSettings.getUsers()`; the theme transaction failed for it and took the colours of the owner's apps along. Left: a theme change between the creation of a slot and `ACTION_USER_ADDED` can fail once, as in stock Android. |
| `0103-let-contacts-read-scopes-of-a-slot-app.patch` | `PRF-036` | The contacts provider of user 0 may read the package state of an app in a profile (`ALLOW_CROSS_USER_PROFILE_READS`, the read that ADR-371 allows), so Contact Scopes of a slot app no longer end in a `SecurityException`. |
| `0104-let-media-read-scopes-of-a-slot-app.patch` | `PRF-045` | The same for the media provider and Storage Scopes, which fail the same way; found in source, not measured on a device. |

Checks: each test fails without its fix (`docs/quality/proofs.tsv` of `oblivios-foundation`, run by
`test-support/framework-tests/run.sh`); `check-defects.py` OK; `typecheck-duress-frameworks.sh` ends `typecheck: OK`. Not done: a
planted-error control of that type-check for these files, a mutation run, the reader of the round and
the entry in `patch-order.txt`, which the landing writes.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/frameworks-base/0013-profile-first-in-notification-header.patch` | `patches/frameworks-base/0011-notification-head-with-app-and-profile.patch` |
| `patches/frameworks-base/0022-keep-a-slot-that-could-not-be-listed.patch` | `patches/frameworks-base/0002-service-aidl-permissions-wiring.patch` |
| `patches/frameworks-base/0027-test-sync-the-controller-test.patch` | `patches/frameworks-base/0002-service-aidl-permissions-wiring.patch` |
| `patches/frameworks-base/0028-test-allow-settings-in-an-app-slot.patch` | `patches/frameworks-base/0001-app-slot-user-type-and-allowlist.patch` |
| `patches/frameworks-base/0029-test-give-the-app-slot-test-its-package-states.patch` | `patches/frameworks-base/0001-app-slot-user-type-and-allowlist.patch` |
| `patches/frameworks-base/0041-unreadable-install-state-changes-nothing.patch` | `patches/frameworks-base/0036-decide-removal-by-what-is-installed.patch` |
| `patches/frameworks-base/0050-delete-a-profile-from-the-uninstall-screen.patch` | `patches/frameworks-base/0002-service-aidl-permissions-wiring.patch` |
| `patches/frameworks-base/0055-answer-a-locked-space-like-an-unused-id.patch` | `patches/frameworks-base/0053-name-no-package-of-another-user.patch` |
| `patches/frameworks-base/0060-say-when-the-closed-defaults-come.patch` | `patches/frameworks-base/0045-run-a-slot-app-only-with-its-policies.patch` |
| `patches/frameworks-base/0065-name-the-profile-that-a-takeover-closes.patch` | `patches/frameworks-base/0061-keep-the-policies-of-an-earlier-build.patch` |
| `patches/frameworks-base/0066-name-the-creation-that-closes-an-app.patch` | `patches/frameworks-base/0045-run-a-slot-app-only-with-its-policies.patch` |
| `patches/frameworks-base/0067-name-the-list-in-the-check-of-the-target.patch` | `patches/frameworks-base/0053-name-no-package-of-another-user.patch` |
| `patches/frameworks-base/0068-tell-nothing-of-a-space-of-another-user.patch` | `patches/frameworks-base/0064-tell-another-administrator-nothing-of-a-slot.patch` |
| `patches/frameworks-base/0077-keep-data-in-a-slot-for-a-stored-archive-only.patch` | `patches/frameworks-base/0071-erase-the-data-of-a-slot-when-its-app-leaves.patch` |
| `patches/frameworks-base/0088-let-a-slot-app-save-files-and-open-links.patch` | `patches/frameworks-base/0001-app-slot-user-type-and-allowlist.patch` |
| `patches/frameworks-base/0090-name-the-decision-first-in-slot-comment.patch` | `patches/frameworks-base/0086-give-a-slot-the-packages-apps-need.patch` |
| `patches/frameworks-base/0091-test-the-packages-a-slot-now-has.patch` | `patches/frameworks-base/0001-app-slot-user-type-and-allowlist.patch` |
| `patches/frameworks-base/0092-hold-back-a-slot-where-a-user-starts.patch` | `patches/frameworks-base/0086-give-a-slot-the-packages-apps-need.patch` |
| `patches/frameworks-base/0093-keep-slot-intents-out-of-owner-settings.patch` | `patches/frameworks-base/0089-open-settings-pages-of-a-slot-app.patch` |
| `patches/frameworks-base/0097-start-no-slot-without-its-service.patch` | `patches/frameworks-base/0086-give-a-slot-the-packages-apps-need.patch` |
| `patches/frameworks-base/0098-narrow-a-slot-share-to-mail-only.patch` | `patches/frameworks-base/0089-open-settings-pages-of-a-slot-app.patch` |
| `patches/frameworks-base/0100-start-no-slot-with-a-refused-sms-mark.patch` | `patches/frameworks-base/0096-start-no-slot-without-its-sms-mark.patch` |
