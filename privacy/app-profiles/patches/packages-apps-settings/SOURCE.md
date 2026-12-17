# App Profiles — `packages/apps/Settings` patches

Base repository: `packages/apps/Settings`
Base HEAD: `339e9278af3` (emulator tree, 2026-12-15)
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`), ADR-456 (`2026-12-15-setup-style-screens-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-settings-add-name-manage-delete.patch` | Task 11, setup-style Task 5 | The App Profiles pages of Settings in the setup-style look, all Java in `com.android.settings.appprofiles` and two Compose rows in `spa/app/appinfo`. **Add:** `AddAppProfileActivity` is four steps in one activity (what it is, name and badge, what it may see, ready); the service creates nothing before `Create`, and `Create` runs off the main thread. The activity is exported only to a holder of `MANAGE_APP_PROFILES` (Launcher3). **Manage:** `ProfileNameFragment` (name with four suggestions, a badge picker of 12 glyphs and 8 colours) serves both the add flow and `EditAppProfileActivity`; `DeleteAppProfileActivity` asks first and names what stays; `AppProfilesOverviewActivity` lists the apps with profiles, the add row (an app picker) and the technical list of slots with the Google Play switch of each slot, present only when Play is installed for the owner. **App Info:** `AppProfilesPreference` shows "App profiles" on an app of the owner and "Edit name and badge" and "Delete profile" on a slot's copy; `AppUninstallButton` asks "Only Personal, keep Work" or "Every Messenger, with all data" for an app that has profiles and sends the slot copy's uninstall to the delete page. Every page finishes itself in a user other than the owner. The glyph set (`ic_app_profile_badge_00` to `_11`) and the eight colours are the contract with Launcher3 and SystemUI by index. |
| `0002-launcher-menu-starts-edit-and-delete.patch` | setup-style Task 6 | `EditAppProfileActivity` and `DeleteAppProfileActivity` become exported with `android:permission` `MANAGE_APP_PROFILES`, as the add page is, so the long-press menu of Launcher3 (`packages-apps-launcher3` 0001) starts them with `org.oblivios.extra.PROFILE_ID`. Both finish for an id that is no profile and for a user other than the owner. |
| `0003-dutch-text-of-the-screens.patch` | owner, 2026-12-15 | `res/values-nl/strings_app_profiles.xml`: the Dutch text of the 70 strings of `strings_app_profiles.xml`, written with the informal "je". New file only. A script checked that the Dutch file has every name of the English one and the same `%n$s` and `%n$d` placeholders in each string. Not read by a Dutch speaker other than the author; not seen on a screen. |
| `0004-divider-at-its-default.patch` | owner, 2026-12-15 | `AppProfileSetupFragment.onCreateRecyclerView` no longer calls `setDividerItemDecoration(new DividerItemDecoration())`. The first run of the page on the emulator image `2026121501` crashed Settings on the first layout: the no-argument decoration has no drawable, `RecyclerMixin.updateDivider` (`external/setupdesign/.../RecyclerMixin.java:296`) wraps that null in an inset drawable and `setDivider` (`DividerItemDecoration.java:187`) calls `getIntrinsicHeight()` on it (`NullPointerException`, logcat crash buffer 20:06:30 and 20:06:40). Stock Settings sets a decoration only outside the expressive style (`SetupChooseLockGeneric.java:130`). `ExitApp`'s `SetupPageFragment` had the same line and gets the same change. |
| `0005-expressive-switch-style-in-the-setup-theme.patch` | owner, 2026-12-15 | `Theme.AppProfiles.Setup` sets `expressiveSwitchStyle` to `SettingslibSwitchStyle.Expressive`. With the divider fixed, step 3 of the add flow (and every page with a switch row) crashed Settings on the emulator: `InflateException ... settingslib_expressive_preference_switch line #18: You must supply a layout_width attribute`. That layout is a `MaterialSwitch` with `style="?expressiveSwitchStyle"` (`SettingsTheme/res/layout-v36/settingslib_expressive_preference_switch.xml:18`); only `Theme.SettingsBase.Expressive` sets the attribute (`values-v36/themes_expressive.xml:47`) and a theme that descends from `SudThemeGlifV4` does not. `ExitApp`'s `Theme.Compartments.Setup` gets the same item. |
| `0006-identity-key-and-badge-grid-width.patch` | Fix (`PRF-012`) | Two defects of the emulator round of 2026-12-16. (1) The `ListPreference` of the identity row had no key, so its dialog threw `Key cannot be null` (`AddAppProfileActivity.java:292`); it gets `app_profile_identity`. (2) The badge dialog had six columns of 48 dp (864 px at density 3) in 786 px of free width, so the sixth column was 66 px wide (`ProfileNameFragment.java:144`); the glyph grid has four columns and both grids are centred. Source repository `.worktrees/groupa-settings` (made with `git init`, base the build tree's files at `f30aef6ef66`). Landed on the build tree on 2026-12-16 (head `9a576f786af`); not built, not run on an image. |
| `0007-uninstall-dialog-shows-both-choices.patch` | Fix (`PRF-014`) | `askWhichCopiesToUninstall` set a message and a list of two choices; `AlertController.setupContent` (`AlertController.java:782-801`) adds the list only when the message is null, so the dialog drew the message and no choice. The message is dropped; the two choices name the profiles. Same source repository. Landed on the build tree on 2026-12-16 (head `276f39733b3`); not built, not run on an image. |
| `0008-audit-fixes-uninstall-perms-contacts-lifecycle-nl.patch` | Audit fix (`AP-06`, `AP-08`, `AP-12`–`AP-16`) | Changes `Add`/`Edit`/`Delete` activity `android:permission` in `AndroidManifest.xml` to `READ_APP_PROFILES` (`AP-12`) and adds `configChanges` to `EditAppProfileActivity` and `DeleteAppProfileActivity` (`AP-16`); exposes `Settings ▸ Apps ▸ App profiles` for owner via `apps.xml` + `AppProfilesPreferenceController.java` (`AP-13`); skips `isAppSlotProfile()` in `AccountPreferenceController.java` and uses `usesSharedParentInfrastructure()` in `ProfileSelectDialog.java` (`AP-13`); rejects system/platform/GMS packages in `AppProfiles.canProfilePackage()`, `AddAppProfileActivity`, `AppProfilesOverviewActivity.pickApp`, and `AppProfilesPreference` (`AP-08`); fixes `AppUninstallButton.kt` Choice 0 (`forAllUsers = false`) and Choice 1 (checks `Utils.isProtectedPackage`, calls `deletePackageAsUser(..., USER_SYSTEM)` and deletes confirmed App Profiles only on `DELETE_SUCCEEDED`, never touching Work Profile or Private Space, `AP-06`); adds Step 4 "Choose contacts" row launching `ContactScopesApi.createConfigActivityIntent` when Contacts is enabled (`AP-14`); adds single-line/forbidden-char label validation, `ERROR_PROFILES_FULL`, clamped array indices, async `listForPackage()`, `setBusy()`/`OnBackPressedCallback`/`isStateSaved()`/`LifecycleEffect(onStart)` guards (`AP-15`, `AP-16`); adds missing Dutch `app_profile_badge_glyph_names` and `app_profile_badge_color_names` arrays and new strings (XML parity check: 74 strings, 2 arrays, all placeholders match, `AP-15`). Base `3a0f0b55f7f` (`368e6793c16`). Type-checked against `out-emulator` `Settings-core` (`javac` 10 files: `base=0 head=0`, probe `19`; `kotlinc` + Compose 3 files: `base=0 head=0`, probe `1`); `git apply --check` clean; not landed, not built. **Landing order (`AP-REV-14`):** lands with `packages-apps-launcher3/0003` and `frameworks-base/0018`; `launcher3/0003` needs it, see the note there. |
| `0009-change-error-text-and-one-uninstall-run.patch` | Re-review fix (`AP-REV-10`) | A failed uninstall, delete or save shows `app_profile_error_change` ("The profile could not be changed.", English and Dutch) instead of the create error; `AppUninstallButton` runs one "uninstall with all data" at a time (the run waits up to 15 s). Not changed: `AppProfiles.listForPackage` on the UI thread in `onUninstallClicked` and the `canProfilePackage` loop in `pickApp` (local calls; no Kotlin compile gate for this module here). Not landed, not built. |
| `0010-correct-the-export-statements-of-the-pages.patch` | Third-review fix (`AP-REV-19`) | The class comments of `DeleteAppProfileActivity` and `EditAppProfileActivity` said "not exported"; both are exported behind `READ_APP_PROFILES` since `0008`, so that Launcher3 can start them. Comment only, no behaviour change. Applies after `0009`; `git apply --check` clean on the state after `0009`. Not landed, not built. |
| `0011-delete-the-profiles-before-the-owner-copy.patch` | Third-review fix (`AP-REV-21`, owner choice "profiles first") | `AppUninstallButton.uninstallNow` deletes the profiles first and the owner's copy after them (still the same 15 s wait, one-run guard and `app_profile_error_change` toast). When a profile cannot be deleted, the owner's copy stays and the run can be repeated; before, the owner's copy was gone and a profile stayed behind with no row to retry from. A profile that was deleted does not come back when the removal of the owner's copy fails. Kotlin: no compile gate for this module here, so the change is read, not compiled; no host test reaches it. Applies after `0010`. Not landed, not built. |

The uninstall choice is in `AppUninstallButton` of Settings, not in `PackageInstaller` as `packages-modules-permission/SOURCE.md`
planned: Settings starts the uninstall and knows the profiles, and `PackageInstaller` has no reason to call the service.
The page of a profile in App Info still shows the app's own name as its header, not "Work Messenger": that header is drawn by
SettingsLib's `AppInfoProvider` and is not part of this patch.

## Landing 2026-12-15 `[measured]`

`0001` and `0002` landed on the emulator tree with `git am` (head `daf5f10a9e9`, from `339e9278af3`); not built, not run on an image.

2026-12-16: `0001` to `0005` landed on the build tree with `git am` (head `f30aef6ef66`, from `dc5f0800535e`); not built there.

2026-12-16: `0006` and `0007` landed on the build tree (`/srv/oblivios/platform-primary`) with `git am` after `git apply --check`
(head `276f39733b3`, from `f30aef6ef66`, clean tree, no build running); the three files equal those of the disposable repository
by checksum; not built.

2026-12-16: `0006` and `0007` landed on the emulator tree (`$HOME/aosp/platform-primary`, branch `oblivios-phase-c-emulator`) with `git am`
after `git apply --check` (head `3a0f0b55f7f`, from `5c3b14b7b1f1`, clean tree, no build running); not built.

## Checks `[measured]`

Written in a disposable repository (`.worktrees/settings-app-profiles`, base `339e9278af3`, made with `git init`), never on
the build server. Type-checked against the classpath of the emulator build's `Settings-core`: `javac` of every Java file and
`kotlinc` (the compiler and the Compose plugin of the build) of the three Kotlin files, with the R fields of the new
resources replaced by 0 in a copy, because the emulator build is older than the resources. A planted error in a Java file
and one in a Kotlin file each fail the check. The resources (layouts, drawables, theme, strings) and the manifest are not
checked by the compiler: the module build is their first compile. Not built, not seen on a screen.

`0006` and `0007` were type-checked on 2026-12-16 with a scratch script against the classpaths of the last `lynx` build
(`javac` and `kotlinc` of the changed files, base against head, only added errors count): `typecheck: OK`. The three Settings
files carry 179 errors at the base already (unresolved `R` and module symbols), so the check shows only that no error is added
there; with a planted error in every changed file it fails for all five files of the two series.

## Apply

```bash
git -C packages/apps/Settings am privacy/app-profiles/patches/packages-apps-settings/00*.patch
```
