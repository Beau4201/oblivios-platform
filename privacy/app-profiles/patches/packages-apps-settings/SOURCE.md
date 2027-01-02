# App Profiles — `packages/apps/Settings` patches

**Tree state (2026-12-28):** every patch file of this folder is on the emulator tree and on the build tree of the phones; those
up to `0041` are in `lynx` image `2026122701`, `0042` and `0043` (landed 2026-12-28) are in no image. A "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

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
| `0012-read-the-slot-package-on-the-notification-page.patch` | Delta-review fix (`AP-REV-26`) | `frameworks-base/0025` opens the notification page of a slot app in the owner's Settings, and `findPackageInfo` read the owner's copy there (`hsu_app_management` is off), so every switch wrote the owner's app. The package is now read for the user of the uid when that is not the current user, and the app's own "more settings" link is queried and started as that user (`AppLinkPreferenceController`). Type-checked: `javac` of the changed files against the emulator build's `Settings-core`, base and head clean, a planted error fails. No host test reaches it. Landed on the emulator tree 2026-12-17 (`packages/apps/Settings` `f2d4ea24f0c5` to `7c8e48145e03`); not built. |
| `0013-keep-the-sub-pages-of-a-slot-app-out-of-the-slot.patch` | Delta-review fix (`AP-REV-27`) | `SubSettingLauncher` started a sub-page as the user of the app; in a slot every Settings component is disabled (ADR-479), so a tap on a slot app's conversation crashed Settings. `AppSlotPageRouting`: the app, channel and conversation notification pages open in the current user (they read the uid of their arguments); every other sub-page asked for a slot does not open, because it reads the current user's package. Host copy and test in `privacy/app-profiles/settings/` (`7 checks passed`, `7 of 7 mutants killed`); `javac` as for `0012`. The wiring in `SubSettingLauncher` has no host test and `SubSettingLauncherTest` was not run. Landed on the emulator tree 2026-12-17 (`packages/apps/Settings` `f2d4ea24f0c5` to `7c8e48145e03`); not built. |
| `0014-app-profiles-pages-as-settings-pages.patch` | Design ADR-507 | The setup-style screens become Settings pages: overview, choice of an app, add page, profile page, delete dialog and two explanation pages (`AppProfilesPageActivity`, `AppProfilesPageFragment`). The exported activities keep their names, permission and extras; the new ones are not exported. The delete dialog no longer says that the files are erased. Applies after `0013`. Landed on the emulator tree 2026-12-24; not built. |

The choice which copies to uninstall is in `AppUninstallButton` of Settings, not in `PackageInstaller` as
`packages-modules-permission/SOURCE.md` planned: Settings starts that uninstall and knows the profiles. `PackageInstaller` asks
the service one thing since `frameworks-base` `0050`: which profile the copy in a slot is, to open "Delete profile" for it.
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

## Pages of ADR-507: patch `0014` (2026-12-24)

`0014` replaces the setup-style screens with Settings pages: one collapsing-toolbar page base and preference fragments.
Landed on the emulator tree 2026-12-24 (`packages/apps/Settings` `b1610113ffc` to `a10a3dace7b`); not on the build server's
tree, not built, not seen on a screen. Checks of 2026-12-24 `[measured]`: `javac` of 14 Java files and `kotlinc` of 3 Kotlin
files against the module jar of the emulator build with its old `appprofiles` classes removed, both failing on a planted
error; `aapt2 compile` of the 13 changed resource files; no reference left to the 40 removed resource names. The first run
found `@drawable/ic_smartphone`, which does not exist, in one class and two XML files: the module build would have failed.
`ProfilePageModel` has its host copy and test in `privacy/app-profiles/settings/` (`run.sh` passes, `mutate.py` 9 of 9
mutants killed). No test reaches the pages. The review of this patch is the owner's.

## Heading of a profile's copy: patch `0015` (2026-12-25)

`0015` heads the App Info page of a profile's copy with the profile and the app, through the title parameter of
`frameworks-base` `0030`. The name check and the uninstall choice move into `ProfilePageModel`, and the Play row condition
with them; behaviour is unchanged. Applies to the emulator tree after `frameworks-base` `0030`. Landed on the emulator tree on 2026-12-25
(`packages/apps/Settings` `daa853a2ab2` to `c1069a0a70f`, `0015` to `0018`); not built, not seen
on a screen. Host test `run.sh` passes and `mutate.py` kills 20 of 20 mutants; they cover the model, not that a page calls it.
No test reaches the heading.

## Three reported findings of the App Info uninstall: patches `0016` to `0018` (2026-12-25)

Each was reported by an automated review and confirmed by reading the source; none was run. `0016`: deleting one profile of a
package of `config_biometric_protected_package_names` asks for the screen lock, in `DeleteAppProfileActivity`, through which
App Info, the profile page and Launcher3 delete. The list is empty in the framework resources. `0017`: the dialog that asks
which copies to uninstall hides non-system overlays. `0018`: `AppProfiles.appLabel` returns the app's name trimmed to one line
and bidi-isolated; the pages, the dialog and the heading of `0015` use it. The app list of `ChooseAppActivity` keeps
`loadLabel`. No test reaches these three. Landed with `0015` (above); not built.

## Number `0019` is not used (`AP-AUD-32`, `AP-AUD-36`, 2026-12-25)

It made the result of `DeleteAppProfileActivity` the one of a refused uninstall, because the uninstall screen of
PackageInstaller forwarded it to the app that asked. That screen asks by itself since `frameworks-base` `0057` and forwards
nothing, so the patch was taken out before it landed.

## What Settings tells of a hidden user: patches `0020` to `0025` (2026-12-25, 2026-12-26)

A hidden user is a locked Private Space, and each Private Space or slot of another owner (ADR-534). The six ask `HiddenUsers` of
SettingsLib and do not compile without `frameworks-base` `0074`, and `0023` and `0025` not without `0076`. Base `c1069a0a70f`; read by a reader on 2026-12-26. `0020` to `0041` landed on the emulator tree on 2026-12-26 (head `74d2d341d1f6`, `../frameworks-base/SOURCE.md`); not built.

- `0020` (`AP-AUD-52`): "Uninstall for all users" in App Info was offered to another administrator because the owner's open Private
  Space or a slot has the app; the older page counted a locked space for the owner as well. `Utils.shouldHideUser` asks the one
  rule and the older page asks `shouldHideUser`. For the callers that walk their own profiles the answer is as before.
- `0021` (`AP-AUD-55`): App Info opens for a package name that any app sends, and showed the owner an app that only the locked
  space has. It shows nothing, as for an unknown name. `AppLaunchApiScreen` throws the exception of an unknown name; that file is
  compiled by the host test and not run.
- `0022` (`AP-AUD-54`): the number in "See all apps" counted a locked space, and an app that only a profile has twice. The
  difference with the list told that there is a space and how many apps it has. It counts what the list shows.
- `0023` (`AP-AUD-58`): "Add account" told the account app that the phone has several users when the only other one is a locked
  space. The same count switched off the uninstall button of an archived app, offered the removal for all users on the old App Info
  page, marked a Wi-Fi network as shared or as somebody else's, showed the fields for sharing and chose the words of the VPN row.
  All take the users that the screen may tell of; the account app hears of no open space, slot or decoy either. With only a locked
  space beside the owner, the owner may edit and share a network that the space made. `WifiConfigController2` and
  `WifiDetailPreferenceController2` are compiled by the host test and not run. Three mocks of the upstream test
  `AppInfoDashboardFragmentTest` follow the new call; that test was not run.
- `0024` (`AP-AUD-59`): the wizards that move an app or all data to adopted storage asked for the lock of a hidden user by name. They
  ask nothing for that user. Left: a locked space makes the move of all data fail, and that of an app that the space has too, with
  the text "Not enough storage space."; the owner opens the space and tries again. That there is a failure without a lack of
  storage can be noticed.
- `0025` (`AP-AUD-60`): "Running services" of the developer options listed the open space or a slot of another owner by name. What
  runs for a hidden user is in no row, count or total of apps; its memory is part of "System" or "Used".


## Every page that asks for profiles: patches `0026` to `0038` (2026-12-26)

The reader of `0020` to `0025` found one more page of this kind (`AP-AUD-64`); the author then read every place in Settings and
SettingsLib that asks for profiles or for all users, and found `AP-AUD-65` to `76`. All of it is behaviour of AOSP. Base `c1069a0a70f`; `0027`,
`0028` and `0038` do not compile without `frameworks-base` `0080`. A reader has read
them and found `AP-AUD-81` in `0037` and `AP-AUD-82` in `0038`; `0039` and `0040` repair them, and `0037` does not land without `0039`.

- `0026` (`AP-AUD-64`): Memory of the developer options named the apps of a locked space, of a slot of another owner and of a removed user.
- `0027` (`AP-AUD-65`): the title of the accounts and the switch for automatic sync had the form for several profiles because of a
  locked space.
- `0028` (`AP-AUD-66`): the page of the factory reset got a heading, and its warning about other users, because of a hidden one.
- `0029` (`AP-AUD-67`): data usage had a row for a space or slot of another owner, for the owner in the decoy, and an empty row for an app
  of the locked space whose background data is restricted.
- `0030` (`AP-AUD-68`): the background check of the developer options listed the apps of every user.
- `0031` (`AP-AUD-69`): speech recognition, content capture and the contacts of a mode asked to choose among one profile, and the list
  to switch between profiles was there for one.
- `0032` (`AP-AUD-70`): the number of restricted apps on the battery page counted those of a locked space.
- `0033` (`AP-AUD-71`): the NFC service answers from a cache after the lock, so the payment apps of a locked space stayed in the list.
- `0034` (`AP-AUD-72`): the line under "Manage apps" of the notification bundles and summaries changed with an app of a locked space.
- `0035` (`AP-AUD-73`): the notification log showed title and text of dismissed notifications of a locked space.
- `0036` (`AP-AUD-74`): the developer options named the mock location app of a hidden user.
- `0037` (`AP-AUD-75`): the page of trusted credentials made a group for a locked space, and so gave the owner's certificates a heading.
  The result of the load still had that group (`AP-AUD-81`); `0039` repairs it.

`settings-apps/test/profile-sites.tsv` holds every file that asks for profiles, for all users or for what all users did, each with a
decision and its reason: 113 files. `profile_sites.py` compares it with the source, so a new place in a later AOSP fails until somebody
has decided it. It finds a place by the name of the call and knows no other way to a user: a new kind of question needs a line in `CALLS`.

`0038` (`AP-AUD-77`) closes a page of Settings that was on the screen while the Private Space was open, at the lock or when the page
comes back to the screen, and keeps such a page out of the pictures of recent apps. AOSP closes only the own tasks of Settings that are
not visible, and the broadcast reaches a process in the background late. `PrivateSpacePages` watches every page from the start of
`SettingsApplication`; the setup of the space is left out, because it locks the space itself. After the
removal of the space such a page closes too, so Settings closes when the owner removes the space there. What stays: the card of a
process that has ended stays in recent apps, without a picture, and its page closes when it is opened (`0040`); and a page can be seen for a moment before it closes. How it looks on a
screen was not measured.

## Repairs of the sixth reading: patches `0039` to `0041` (2026-12-26)

Base: the state after `0038`. A reader has read them on 2026-12-26 and found no defect in them.

- `0039` (`AP-AUD-81`, repairs `0037`): the page of trusted credentials makes its groups once, and a load only fills their lists. Before it, the
  load put a group for the locked space back, and a work profile or slot with a higher id lost its certificates on that page. A load that
  fails leaves empty sections; a profile that comes while the page is there has no section until the page is opened again, as in AOSP.
- `0040` (`AP-AUD-82`, repairs `0038`): the mark on a page that saw the open space goes into the saved state of the page, so a page that the
  system makes again after its process has ended closes too. That state also serves a page that is made again for a new configuration. App Info
  and the pages for the notifications of one app take the user from that state or from an intent; for a hidden user they answer as for an id
  that nobody has. Does not compile without `frameworks-base` `0074`.
- `0041` (`AP-AUD-80`): data use counts a profile that goes while the page loads as a removed user. It goes with `frameworks-base` `0084`: with
  that patch and without this one the row of the removed users is gone.

Host test `privacy/app-profiles/settings-apps/test/run.sh <Settings> <frameworks/base>` on the real classes (Robolectric): red on the
code before each patch, `61 of 61` with all of them, and `mutate.py` kills all 101 `[measured]` 2026-12-26 (24 of them with `frameworks-base` `0085`, 77 before it). It has all sets of users with
the owner, a second user and the decoy in front, the space locked and open. The upstream tests of these pages, which mock `UserManager`,
were not run: a mock that has no answer for `getUserInfo` now makes that user hidden.

## The pages a slot app opens and the SMS switch: patches `0042` and `0043` (2026-12-27)

Base: `packages/apps/Settings` `47afceed5f83` (emulator tree). They go with `frameworks-base` `0089` (`PRF-043`) and the SMS
restriction of `0086` (ADR-547).

- `0042` (`PRF-043`): `AppSlotPageActivity`, not exported, opens the owner's Settings page for the app of a slot: app details, app
  and channel notifications and the permission to install apps. It opens a package only when the slot has it.
- `0043` (`PRF-041`, ADR-547): a switch on the profile page lifts `DISALLOW_SMS` for the slot user, off until the owner turns it on.

`javac` against the emulator build's jars adds no error and finds a planted one `[measured]` 2026-12-27. No test has run, not
landed, not built, not seen on a screen. Read once by the reader of the round; open limits are in
`2026-12-27-app-profiles-lynx-rows-review.md` of the foundation repository.

## Apply

```bash
git -C packages/apps/Settings am privacy/app-profiles/patches/packages-apps-settings/00*.patch
```

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-apps-settings/0002-launcher-menu-starts-edit-and-delete.patch` | `patches/packages-apps-settings/0001-settings-add-name-manage-delete.patch` |
| `patches/packages-apps-settings/0004-divider-at-its-default.patch` | `patches/packages-apps-settings/0001-settings-add-name-manage-delete.patch` |
| `patches/packages-apps-settings/0006-identity-key-and-badge-grid-width.patch` | `patches/packages-apps-settings/0001-settings-add-name-manage-delete.patch` |
| `patches/packages-apps-settings/0007-uninstall-dialog-shows-both-choices.patch` | `patches/packages-apps-settings/0001-settings-add-name-manage-delete.patch` |
| `patches/packages-apps-settings/0010-correct-the-export-statements-of-the-pages.patch` | `patches/packages-apps-settings/0001-settings-add-name-manage-delete.patch` |
| `patches/packages-apps-settings/0016-app-profiles-screen-lock-before-profile-delete.patch` | `patches/packages-apps-settings/0014-app-profiles-pages-as-settings-pages.patch` |
| `patches/packages-apps-settings/0041-count-the-data-of-a-removed-user-as-removed.patch` | `patches/packages-apps-settings/0029-leave-hidden-users-out-of-the-data-usage.patch` |
