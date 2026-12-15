# App Profiles — `frameworks/base` patches

Base repository: `frameworks/base` (branch `oblivios-2026110200`)
Base HEAD: `4097b1b9040dd40042e17dddbd2b6c3e8b7e25ec`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-add-USER_TYPE_PROFILE_APP_SLOT-and-zero.patch` | Task 2 | Define `USER_TYPE_PROFILE_APP_SLOT` (`@SystemApi`, `core/api/system-current.txt`), `UserInfo.isAppSlotProfile()` / `usesSharedParentInfrastructure()`, `UserTypeFactory.getDefaultTypeProfileAppSlot()` (`maxAllowedPerParent=8`, `deleteAppWithParent=false`), and strict zero-bloat allowlist branch in `UserSystemPackageInstaller`. |
| `0002-app-profiles-add-AppProfilesService-AIDL-permissions.patch` | Task 3 | Add `IAppProfilesService` AIDL, `AppProfileInfo`/`SlotInfo` Parcelables, `AppProfilesInternal`, `AppProfilesController`/`AppProfilesService` (`oblivios_app_profiles`), `MANAGE_APP_PROFILES`/`READ_APP_PROFILES` (`signature|privileged` + privapp allowlists), and `SystemServer` startup. |
| `0003-app-profiles-wire-shared-parent-infrastructure-for-A.patch` | Task 4 | Replace `isCloneProfile()` with `usesSharedParentInfrastructure()` at verified parent-delegation sites (`StorageManagerService`, `ContentProviderHelper`, `ComputerEngine`, `BroadcastController`, `SettingsLib/Utils`) and map `USER_TYPE_PROFILE_APP_SLOT` in SystemUI `ProfileTypeRepositoryImpl`. |
| `0004-app-profiles-redirect-ContactsContract-and-ContactSc.patch` | Task 6 | Redirect `ContactsContract.AUTHORITY` and `ContactScopesApi.SCOPED_CONTACTS_PROVIDER_AUTHORITY` to parent user 0 in `ContentProvider.isAuthorityRedirectedForCloneProfile()` (zero `ContactsProvider` process in `APP_SLOT`). |
| `0005-app-profiles-quiesce-APP_SLOT-children-on-Duress-swi.patch` | Task 7 | Freeze and quiesce all `APP_SLOT` children of user 0 atomically in `RealUserQuiescer.quiesce(0)`/`unquiesce(0)` on Duress switch (including slots already stopped by the framework). |
| `0006-app-profiles-clear-Compartments-policy-on-profile-de.patch` | Task 8 | Clear the slot's per-`(userId, packageName)` Compartments policy via `CompartmentsInternal.removeAppPolicy(slotUserId, packageName)` in `AppProfilesService.PlatformBridge.uninstallPackageFromSlot`. |
| `0007-app-profiles-start-slots-visible-SystemUI-in-slots-w.patch` | Fix (`PRF-001`, `PRF-022`, `PRF-023`) | Start a slot with `startProfileWithListener` so it is visible with its parent (`PRF-022`); `com.android.systemui` joins `APP_SLOT_ALLOWLIST` and SystemUI's `BootReceiver` becomes `systemUserOnly`, so a slot has no second SystemUI (`PRF-023`); the OomAdjuster kills a system app process of an `APP_SLOT` user as soon as it is cached-empty (`PRF-001`). Source repository `.worktrees/app-profiles-slots` (base `b28fa7cf41ba`). Written and type-checked against the emulator image's jars with a planted-error control (ADR-440). Landed on the build tree and built on 2026-12-12; `PRF-001`, `PRF-022` and `PRF-023` pass on the emulator image. |
| `0008-app-profiles-start-every-slot-when-the-owner-user-is.patch` | Fix (`PRF-024`) | The service starts every slot when user 0 is unlocked (`AppProfilesController.startSlots`, host test and mutants in `system-server/test/`). The framework starts only initialized profiles (`UserController.startProfiles`), so a slot whose `ACTION_USER_INITIALIZE` a reboot cut off never started again. Source repository `.worktrees/emu-round-2` (on `0007`). Type-checked against the emulator image's jars with planted-error controls. Landed and built on 2026-12-12; `PRF-024` passes on the emulator image. |
| `0009-security-give-a-user-that-shares-no-media-with-its-p.patch` | Fix (`DUR-177`) | `ContentProviderHelper.getContentProviderImpl` keeps user 0's record of a redirected authority only for a user with `mediaSharedWithParent`. Without this a user that shares nothing, the decoy among them, got user 0's contacts provider while its own was not published, and a system caller read and wrote the owner's contacts (`0004`). Source repository `.worktrees/dur-177-contacts-redirect` (base `649b7825277b`). Type-checked with a planted-error control. Landed on 2026-12-13 (head `10c19e249616`); built into the emulator image of that day, on which `DUR-177` passes. |
| `0010-app-profiles-fail-a-print-spooler-bind-at-once-when-.patch` | Fix (`DUR-184`) | `RemotePrintSpooler.bindLocked` fails at once when `bindServiceAsUser` returns false. A slot has no PrintSpooler, so the bind waited its whole 10 s timeout twice per slot start on the shared `android.bg` thread, which starved the `USER_REMOVED` receiver of `RegisteredServicesCache` and the `ACTION_SHUTDOWN` receiver of `TripwireService` into an ANR of the system process (three ANRs on 2026-12-15, same stack; `Unable to start service ... U=10: not found` then `Cannot get spooler!` 10.001 s later, measured on a fresh emulator disk). Source repository `.worktrees/fix-dur184` (base `87d3148b215c`). Type-checked with a planted-error control (`typecheck: OK`, `TC_PROBE_ALL=1` gives `FAILED`). Landed on the emulator tree on 2026-12-15 (head `95aa9d92b0d6`); not built, not run on an image. |

## Apply

```bash
git -C frameworks/base am privacy/app-profiles/patches/frameworks-base/000*.patch
```

## Landing 2026-12-09 `[measured]`

The twelve patches of the six App Profiles packages (`frameworks-base` 0001 to 0006, `packages-modules-permission`,
`packages-providers-contactsprovider`, `packages-providers-mediaprovider`, `system-sepolicy` and `system-vold` 0001 each)
landed on the build tree with `git am`, one project each, on top of the decoy series (`credential/duress-unlock-decoy`).
The dry-run before it (each patch `git apply --cached` to a temporary index, the work tree untouched) refused none. Heads
after the landing: `frameworks/base` `b28fa7cf41ba` (from `ca8139f2109b`), Permission `d508f5addc07`, ContactsProvider
`8147819b9ee4`, MediaProvider `d097a9efa32f`, `system/sepolicy` `124fe4b631ec`, `system/vold` `5d36b773963c`; every work tree
clean. Permission, ContactsProvider and vold stood on a detached head and now have the branch `oblivios-2026110200`. The series
is not module-built: the first emulator build of the tree is its first compile (ADR-416).
