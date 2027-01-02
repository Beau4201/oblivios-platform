# App Profiles — `packages/modules/Permission` patches

**Tree state (2026-12-27):** every patch file of this folder is on the build tree of the phones and in `lynx` image
`2026122701`; a "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `packages/modules/Permission`
Base HEAD: `1539b4b9d7492b3bfac6a61f8413a6632a0cce56`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-permission-controller-clone-checks.patch` | Task 4 | Add `UserUtils.isAppSlotProfile()`, include it in `UserUtils.isProfile()` and `SmsRoleBehavior.isAvailableAsUser()`, and route `KotlinUtils.kt:639` photo picker requests from `APP_SLOT` users to the parent profile's MediaProvider. |
| `0002-keep-photo-picker-on-slot-user.patch` | Audit fix (`AP-09`) | Keeps Photo Picker requests for `APP_SLOT` users in the slot user instead of redirecting them to parent user 0 in `KotlinUtils.kt`, matching ADR-442 per-slot media isolation. Type-checked with `kotlinc` against `out-emulator` `PermissionController-lib` (`head=0`, planted-error probe `rc=1 errors=1`); `git apply --check` clean; not landed, not built. |
| `0003-no-photo-picker-start-in-a-bare-slot.patch` | Re-review fix (`AP-REV-04`) | A slot installs no MediaProvider module (`APP_SLOT_ALLOWLIST`, `UserSystemPackageInstaller.java`), so `ACTION_USER_SELECT_IMAGES_FOR_APP` resolves nothing there and the start of `0002` threw `ActivityNotFoundException`. `openPhotoPickerForApp` now returns whether it started (it checks `resolveActivity` as the slot user) and `GrantPermissionsViewModel.openPhotoPicker` drops its pending result callback when it did not. Safety net behind `0004`: the choice is not offered, so the start is not reached from the dialog. Not landed, not built, not run. |
| `0004-no-select-photos-prompt-in-a-bare-slot.patch` | Re-review fix (`AP-REV-04`, owner decision 2026-12-17: hide the choice) | `KotlinUtils.isPhotoPickerPromptEnabledForUser(user)` is false for an App Profile user; `StorageGrantBehavior` and `AppPermissionViewModel.shouldShowPhotoPickerPromptForApp` use it, so the grant dialog and the app permission page offer only allow all / don't allow for a slot app. `isPartialStorageGrant` and the compat-revoke check still use the global flag (they read existing state). Not compiled: no `PermissionController` Kotlin module jar exists in `out-lynx` of the build server; `git apply --check` clean on the state after `0003`. Not landed, not built, not run. |

## Clone-profile site sweep classification (Task 4 Step 1)

Every `isCloneProfile`, `USER_TYPE_PROFILE_CLONE`, `isMediaSharedWithParent`, and `getUseParentsContacts` hit across the 7 audited repositories (`frameworks/base`, `packages/modules/Permission`, `packages/providers/MediaProvider`, `packages/providers/ContactsProvider`, `packages/apps/Launcher3`, `packages/apps/Settings`, `packages/modules/Connectivity`):

| Location | Classification | Action / Reason |
| --- | --- | --- |
| `frameworks/base/services/core/java/com/android/server/StorageManagerService.java:916,1194` | Delegation | Replaced with `usesSharedParentInfrastructure()` (`frameworks-base/0003`). |
| `frameworks/base/services/core/java/com/android/server/am/ContentProviderHelper.java:1148,1171` | Delegation | Replaced with `usesSharedParentInfrastructure()` (`frameworks-base/0003`). |
| `frameworks/base/services/core/java/com/android/server/pm/ComputerEngine.java:4873` | Delegation | Replaced with `usesSharedParentInfrastructure()` (`frameworks-base/0003`). |
| `frameworks/base/services/core/java/com/android/server/am/BroadcastController.java:1206` | Delegation | Replaced with `usesSharedParentInfrastructure()` (`frameworks-base/0003`). |
| `frameworks/base/packages/SettingsLib/src/com/android/settingslib/Utils.java:741` | Delegation | Replaced with `usesSharedParentInfrastructure()` (`frameworks-base/0003`). |
| `frameworks/base/packages/SystemUI/src/com/android/systemui/screenshot/data/repository/ProfileTypeRepositoryImpl.kt:49` | Delegation | Mapped `USER_TYPE_PROFILE_APP_SLOT -> ProfileType.CLONE` (`frameworks-base/0003`). |
| `packages/modules/Permission/PermissionController/role-controller/java/com/android/role/controller/util/UserUtils.java:51,75,81` | Delegation | Added `isAppSlotProfile()` and included in `isProfile()` (`packages-modules-permission/0001`). |
| `packages/modules/Permission/PermissionController/role-controller/java/com/android/role/controller/behavior/SmsRoleBehavior.java:62` | Delegation | Excluded `APP_SLOT` from SMS role (`packages-modules-permission/0001`). |
| `packages/modules/Permission/PermissionController/src/com/android/permissioncontroller/permission/utils/KotlinUtils.kt:639` | Delegation | Redirected photo picker to parent user (`packages-modules-permission/0001`). |
| `packages/apps/Launcher3/src/com/android/launcher3/pm/UserCache.kt:147` | Delegation | Handled in Task 10 (`packages-apps-launcher3/0001`). |
| `packages/apps/Settings/src/com/android/settings/accounts/AccountPreferenceController.java:379,405` | Delegation | Handled in Task 11 (`packages-apps-settings/0001`). |
| `packages/apps/Settings/src/com/android/settings/dashboard/profileselector/ProfileSelectDialog.java:188,221` | Delegation | Handled in Task 11 (`packages-apps-settings/0001`). |
| `frameworks/base/core/java/com/android/internal/app/ResolverActivity.java:828` | Stock single-clone | Kept: `fetchCloneProfileUserHandle()` returns a single `UserHandle` slot; sharing surfaces use `UserProperties.SHOW_IN_SHARING_SURFACES_WITH_PARENT`. |
| `frameworks/base/packages/SettingsLib/src/com/android/settingslib/applications/AppUtils.java:378` | Stock single-clone | Kept: `getCloneUserId()` returns one int for stock Clone Apps UI. |
| `frameworks/base/packages/SettingsLib/src/com/android/settingslib/applications/ApplicationsState.java:1725` | Stock single-clone | Kept: stock Cloned Apps tab filter. |
| `frameworks/base/packages/SettingsLib/SpaPrivileged/.../AppRepository.kt:57` | Stock single-clone | Kept: stock single-clone SPA helper. |
| `frameworks/base/packages/PackageInstaller/.../{UninstallUninstalling,UninstallAlertDialogFragment,UninstallRepository}` | Stock single-clone | Kept: stock single-clone uninstall; `APP_SLOT` uninstall choice handled in Task 11. |
| `frameworks/base/packages/SystemUI/.../{RecentTaskListProvider.kt:145,ScreenCaptureIconRepository.kt:115}` & `WindowManager/Shell/.../UserManagerBubbleUserResolver.kt:39` | Not relevant / deferred | Stock clone icon badging; SystemUI notification & Launcher3 badges handle `APP_SLOT` per-profile in Task 10. |
| `frameworks/base/services/core/java/com/android/server/pm/UserJourneyLogger.java:262` | Not relevant | Statsd telemetry enum (no telemetry in ObliviOS). |
| `frameworks/base/services/core/java/com/android/server/pm/UserTypeFactory.java:124,142` | Stock single-clone | Defines stock `USER_TYPE_PROFILE_CLONE`. |
| `packages/apps/Settings/.../{CloneBackend.java,ManageApplications.java:763,SettingsInitialize.java:113,Utils.java:1457,AppUninstallButton.kt:92}` | Stock single-clone | Stock Clone Apps page / Settings init (`Settings` is not installed in `APP_SLOT`). |
| `StorageSessionController.java:87`, `StorageManagerService.java:1271,1681`, `ContentProvider.java:947`, `ContentProviderHelper.java:211,224`, `MediaProvider/.../UserCache.java:116`, `RingtonePreference.java:337`, `SyncManager.java:926`, `ContactsProvider/.../UserUtils.java:90,103` | Not relevant (already property-based) | Already check `isMediaSharedWithParent()` or `getUseParentsContacts()`, both `true` on `APP_SLOT`. |

## Apply

```bash
git -C packages/modules/Permission am privacy/app-profiles/patches/packages-modules-permission/000*.patch
```

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-modules-permission/0002-keep-photo-picker-on-slot-user.patch` | `patches/packages-modules-permission/0001-permission-controller-clone-checks.patch` |
