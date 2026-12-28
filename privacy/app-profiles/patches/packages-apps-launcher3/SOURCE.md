# App Profiles — `packages/apps/Launcher3` patches

**Tree state (2026-12-28):** every patch file of this folder is on the emulator tree and on the build tree of the phones; those
up to `0006` are in `lynx` image `2026122701`, `0007` (landed 2026-12-28) is in no image. A "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `packages/apps/Launcher3`
Base HEAD: `d9f8ac2406ae` (emulator tree, 2026-12-15)
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`), ADR-456 (`2026-12-15-setup-style-screens-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-icon-badge-and-long-press-menu.patch` | Task 10, setup-style Task 6 | **Source.** `AppProfiles` (`appprofiles/AppProfiles.kt`) reads the profile list from `oblivios_app_profiles` (`READ_APP_PROFILES`) off the main thread, registers for `ACTION_PROFILES_CHANGED` (a receiver that is not exported, sender permission `READ_APP_PROFILES`) and reloads the model with `reloadIfActive` when the list differs from the one the icons were drawn with. Nothing is stored; the service is the only record. **Badge.** `ItemInfoWithIcon.newIcon` and `IconLoader` (the drag view) draw `bitmap.withProfileBadge(AppProfiles.badgeOf(...))`, so a renamed or deleted profile changes on the next draw and no icon cache entry has to be invalidated (`frameworks-libs-systemui/0001` draws it). **Label.** The label under the icon stays the app name; `IconCache.applyCacheEntry` words the spoken label `<profile> <app>` with the resource `app_profile_label_format`. **Menu.** `SystemShortcut.APP_PROFILE_ADD` (an app of the owner that is not a system app), `APP_PROFILE_EDIT` and `APP_PROFILE_DELETE` (the icon of a profile) are listed by `QuickstepLauncher.getSupportedShortcuts`; each starts the Settings page of `packages-apps-settings` 0001 and 0002 with `Intent.setClassName`, the add page with the package as `package:` data and the others with `org.oblivios.extra.PROFILE_ID`. The manifest declares `READ_APP_PROFILES` and `MANAGE_APP_PROFILES`; both are in the privapp allowlist of this app (`com.android.launcher3.xml`). |
| `0002-dutch-text-of-the-profile-actions.patch` | owner, 2026-12-15 | `res/values-nl/oblivios_app_profiles.xml`: the Dutch text of the three menu actions and the spoken label of a profile's icon. New file only; the English file is `res/values/oblivios_app_profiles.xml`. Not seen on a screen. |
| `0003-audit-fixes-decoy-perms-gms-refresh-shortcuts.patch` | Audit fix (`AP-05`, `AP-08`, `AP-12`, `AP-17`, `AP-26`) | Drops `MANAGE_APP_PROFILES` from `AndroidManifest-common.xml` (`AP-12`); guards `isOwner()` (`UserHandle.myUserId() == UserHandle.USER_SYSTEM`) in `AppProfiles.kt` (`start`, `profileOf`, `canAddFor`) so a Duress decoy user never queries or exposes owner profiles (`AP-05`); rejects GMS/Play Store, `FLAG_SYSTEM|FLAG_UPDATED_SYSTEM_APP`, and platform-signed packages in `canAddFor` (`AP-08`); keys slots by `user.identifier` instead of `user.hashCode()` (`AP-26`); serializes `refresh()` on a single-threaded executor with bounded cold-start retry while `!model.isActive()` (`AP-17`); restricts `APP_PROFILE_EDIT` and `APP_PROFILE_DELETE` in `SystemShortcut.java` to `ITEM_TYPE_APPLICATION` (`AP-17`). Base `6a0f36f486`. Type-checked with `kotlinc` and `javac` against `out-emulator` `Launcher3QuickStepLib` + `frameworks-libs-systemui/0002` (`base=0/0 head=0/0`; planted-error probes `l3kt=1`, `l3java=62`); `git apply --check` clean; not landed, not built. **Landing order (`AP-REV-14`):** lands with `frameworks-base/0018` (its allowlist hunks) and `packages-apps-settings/0008`: Launcher3 then holds `READ_APP_PROFILES` only, and until `settings/0008` the Add, Edit and Delete pages of Settings still ask `MANAGE_APP_PROFILES`, so the long-press actions fail with a `SecurityException`. |
| `0004-profile-badge-in-recents-and-taskbar.patch` | Task 10 | `TaskIconCache` puts the profile badge on the icons of running apps and rebuilds an entry whose profile name or badge changed; `IconLabelUtil` speaks a profile's task as `<profile> <app>` in place of the badge label of its user type; the icon that flies into split screen keeps the badge. A `Task` that already holds an icon keeps it until Recents drops it. Notification bubbles are not changed. Base `1ead351e9b`. Written 2026-12-24. Type-checked 2026-12-25 against the emulator build's jars with a planted-error control, tests excluded. Landed on the emulator tree on 2026-12-25 (head `bb4343dd68b`); not built, not run. |
| `0005-profile-actions-in-taskbar-and-recents.patch` | Task 10 | The three profile actions are generic methods of `SystemShortcut`, admit a Recents task (`ITEM_TYPE_TASK`) and are listed by the taskbar's menu and by `TaskShortcutFactory.APP_PROFILES`. Written 2026-12-24. Type-checked 2026-12-25 against the emulator build's jars with a planted-error control, tests excluded. Landed on the emulator tree on 2026-12-25 (head `bb4343dd68b`); not built, not run. |
| `0006-test-labels-badge-and-drawer.patch` | Task 10 tests | `AppProfilesTest` (launcher label, spoken label), one case in `AppGrouperTest`, and the seam `AppProfiles.setProfilesForTest`. Written 2026-12-24. Landed on the emulator tree on 2026-12-25 (head `bb4343dd68b`); not compiled, not run. |
| `0007-profiles-in-app-drawer.patch` | `PRF-039` | The main list of the app drawer also takes the app of each profile (`AppProfiles.profileOf`); it took only the apps of the launcher's own user. Written 2026-12-27 on `3f29651aa7bf`. `javac` against the emulator build's jars adds no error and finds a planted one (2026-12-27); no test, not landed, not built. |

A slot user stays `UserType.MAIN` in `UserCache`, so the stock clone or work badge is never drawn on a profile and no
site that tests `isCloned` or `isWork` changes; the badge is decided by the profile list and not by the user type. The
category drawer keys its items by user and package already (ADR-141), so the owner's copy and a profile of one app stay
two items of one category; no change was needed and none was made.

Not covered: `Launcher.getSupportedShortcuts` (the base class without Quickstep, not built in this product) and the
badge of notification bubbles. The badge and the actions of Recents and of the taskbar are written in `0004` and `0005`
and are not landed.

## Landing 2026-12-15 `[measured]`

`0001` landed on the emulator tree with `git am` (head `6a0f36f486`, from `d9f8ac2406`) after `frameworks-libs-systemui/0001`; not
built, not run on an image.

2026-12-16: `0001` and `0002` landed on the build tree with `git am` (head `549b94d544`, from `d9f8ac2406ae`); not built there.

## Checks `[measured]`

Written in a disposable repository (`.worktrees/launcher3-app-profiles`, base `d9f8ac2406ae`, made with `git init`) next to
`.worktrees/iconloaderlib-app-profiles`. Type-checked with the Kotlin compiler and `javac` of the tree against the
`Launcher3QuickStepLib` classes and the exact class path of its Kotlin build in the emulator build, the lib's changed files
compiled first and put in front: the unmodified base files give 0 errors, the changed files give 0 errors, and planted
errors in `AppProfiles.kt`, `ItemInfoWithIcon.java` and `BadgeProvider.kt` are found. The R fields of the new resources are
replaced by 0 in a copy, because the emulator build is older than the resources. The resources and the manifest are not
checked by a compiler: the module build is their first compile. Not built, not seen on a screen.

## Apply

```bash
git -C packages/apps/Launcher3 am privacy/app-profiles/patches/packages-apps-launcher3/000*.patch
```
