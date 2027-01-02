# Source record: network exit (ADR-178)

**Tree state (2026-12-27):** the patch files and the app are on the build tree of the phones and in `lynx` image
`2026122701`, except `build-make/0001`, `build-make/0002` and `device-generic-goldfish/0001`, which are for the emulator
only. A "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

## Written 2026-12-24: fixes of the Compartments audit (`CMP-AUD-*`)

Nothing below is landed, built or run on a device.

- `CMP-AUD-01`, `packages-modules-DnsResolver/0004`: both trees still read `/system/etc/freeholdos/exit-mask-list.tsv`, so the
  resolver loaded no list. The rename of 2026-11 had rewritten the text of `0001` and `0002` in place; both hold the landed text
  again and `0004` renames the path. `resolver/test/run.sh` now compares `ExitMaskList::kPath` with the install path of
  `daemon/Android.bp`: it failed on the file of the tree before `0004` and passes after it. `0001` to `0004` apply to the base of
  `0001`.
- `CMP-AUD-23`, `packages-modules-DnsResolver/0005` and `0006`, and `daemon/src/masklist.rs` of `oblivios-services`: a
  queried name is held to its length only, so a name below a listed domain is masked whatever bytes its labels hold, a dot
  inside a label included; the rows of the list file stay held to the host name grammar. Unit test, daemon tests and the
  comparison of daemon and resolver pass on the host; no device run. A limit the owner accepted on 2026-12-24
  (`CMP-AUD-27`): the resolver does not follow a compression pointer in the question, so such a query is not masked there,
  while the daemon decodes it.

## Written 2026-12-19: the Compartments and Tripwire pages as Settings pages (ADR-483, ADR-484; `CMP-024` to `CMP-031`, `TRP-013`)

Every page of `app/` runs under `PageActivity` (`CollapsingToolbarBaseActivity`) and `SettingsPageFragment` (a `PreferenceFragment`
with the intro as a `TopIntroPreference` of order -1 and the long text as a `FooterPreference`) instead of the Glif setup layout; the
theme file, `setup_preference.xml` and `SetupPageFragment` are gone and `setupdesign` and `setupcompat` leave `Android.bp`. The
24 `ic_*_24.xml` icons tint with `?android:attr/colorControlNormal`. Tripwire: App activity (`TripwireOverviewActivity`) has the lenses
Needs a look, By data and By app, whose logic is in `TripwirePresenter` (`appsByRecency`, `appsOfData`, `dataChannels`; host check
`dataLensesListTheAppsOfEachKind`); `TripwireAppsActivity` lists the apps of one kind of data or all apps with a search (the
sessions of a kind are read for the first 50 apps only, one service call each); `TripwireHowActivity`; `TripwireAppActivity` with
`AppHeaderPreference`, an Undo row and a Snackbar; `TripwireSettingsActivity` with the rows How Tripwire works and Clear all records.
`MAX_TOR_APPS` and `MAX_OPEN_APPS` stay (ADR-485 is its own change).

Checked: `check-static.py`, `check-resources.py`, `tests/test-check-static.py`, `run-host-checks.sh` (10 presenter checks) pass;
`tests/test-check-resources.py` fails on a case that was stale before (`Notifier.java`). Type-check on the build server's scratch
directory: `app type-check passed: 62 files`, and a planted type error was reported. Landed on the emulator tree only.

Run on the emulator on 2026-12-19 (`CMP-024` to `CMP-028`, `CMP-031` and `TRP-008` pass, `TRP-013` waits for the owner's look) two
defects were found and fixed. (1) `AppHeaderPreference` is a `GroupSectionDividerMixin`: without it SettingsLib puts the round card
behind the head of the Tripwire page of one app (`SettingsPreferenceGroupAdapter.kt:326-327`), and the 72 dp logo sat inside it; the
head is now a centred 48 dp logo, name and line with no card (`tripwire_app_header.xml`). (2) The Snackbar of the page cannot inflate
on this theme (`design_layout_snackbar_include` fails on the unresolved `android:textColorLink`), and the old catch held only
`IllegalArgumentException`, so "Give substitute data" ended the page; `confirmSwitched()` now catches `RuntimeException` and shows
the toast. In image 2026121801 the Snackbar action that ADR-484 names is not met and the Undo row is the way back. Both fixes are
replayed in the emulator tree and built there as the `ExitApp` module.

## Written 2026-12-24: the decoy photo switch and the Snackbar theme (ADR-510, ADR-484)

`TripwireSettingsActivity` has the switch "Decoy photo" in the Decoys group (`TripwireClient.setDefaultBaitEnabled`), and the footer
about the decoy file on `TripwireOverviewActivity` shows only while the switch is on. `TripwireAppActivity` gives the Snackbar a
context with `Theme.MaterialComponents.DayNight`: the Settings theme is not a Material theme.

Checked: `check-static.py`, `check-resources.py`, `tests/test-check-static.py`, `run-host-checks.sh` (10 presenter checks) pass;
`tests/test-check-resources.py` still fails on its stale `Notifier.java` case. Type-check on the build server: `app type-check
passed: 62 files`, and a planted wrong style name in `TripwireAppActivity` was reported. Not run: neither the switch nor the
Snackbar on a device or emulator.

## Written 2026-12-24: Contact Scopes on the People row (`TW2-REV-15`)

The People row of `TripwireAppActivity` says that Contact Scopes decide the contacts when the app has its own, with a row to
App info for the owner's apps. `TripwireAppDetail` has the field `contactScopes`, filled by `frameworks/base` patch `0031` of
the Tripwire package. Checked: `run-host-checks.sh` (11 presenter checks), `check-static.py`, type-check against the emulator
tree (62 files). Not run: module build, landing, the page on a device or emulator.

## Written 2026-12-16: the Compartments pages of a Private Space (`PS-11`, ADR-466)

`ExitAppsActivity`, `ExitAppActivity`, `ExitIdentityActivity` and `ExitPlaceActivity` take the user of the apps from the extra
`org.oblivios.exit.USER_ID` (`SpaceActivity`; `SpaceTarget` accepts the own user, and from the main user its own unlocked Private
Space only) and end themselves when the space locks. `ExitAppsActivity` is exported with `NETWORK_SETTINGS` for the row of
Settings. A space has no default of its own (an app without an entry reads Substituted) and no Tripwire row. No new
permission.

Checked: host, static and resource checks pass. Type-check: all app sources and the classes of the eight `.aidl` files, before
and after, give the same 170 errors against the class path of the build tree (resources and setupdesign newer than its last
build), and a type error planted in a method of six changed files was reported in each. The module build is the proof. Not
copied to the build tree, not built.

`packages-apps-Settings/0009-no-info-row-for-another-users-app.patch` (Settings `a2ffdb02d5f`, after the Private Space
`0004` and `0005`): the info page of an app of another user has no Compartments row, because the page it opened was that of
the owner's app of the same name. Not compiled (Kotlin), not landed.

## Written 2026-12-16: nothing of a Private Space for user 0 (`PS-24`, ADR-466)

The overview counts the Tor and Open apps of user 0 only, no notification names an app of a Private Space, and the
choices of a removed user are forgotten. Host checks pass; the four changed Java files type-check against the built
module with no added error and a probe caught in each (`ExitSettingsActivity` already has 66 errors against that class
path, so the check is weak for it). Not copied to the build tree, not built.

## Landing 2026-12-17: the app list of a user without the exit app (`NET-009`)

`app/` of this package asks the `android` context of another user for its packages, not `createContextAsUser`, which throws
for a user that does not hold `org.oblivios.exit`, as an App Slot. Landed with `git am` on `vendor/oblivios/exit` of both
trees (build tree `032dbad5039d`, emulator tree `96a355df3f06`; both files have the same `sha256sum` on both). Not built.
The patch was made on the tree files (`dce1f107820b`), so the unlanded Private Space changes (`PS-11`, `PS-24`) are not in
it; `SpaceActivity`, which only those add, takes the same call in this package.

## Landing 2026-12-16: the setup-style pages and the x86_64 `exitd` on the build tree

`vendor/oblivios/exit` of the build tree moved by fast-forward from `31bb9d80b33c` to `dce1f107820b`, the head of the emulator
tree (seven commits, as a `git bundle`), so both trees hold one commit. `app/` and `daemon/` equal this package. Not built there;
the x86_64 `exitd` is used by the emulator only.

## Landing 2026-12-09: the per-user and per-package choice of App Profiles (Task 9, ADR-371)

`app/` of this directory differed from `vendor/oblivios/exit/app` of the build tree in 14 files (`AndroidManifest.xml`,
`res/values/strings.xml`, `ICompartmentsPolicy.aidl` and eleven sources under `src/org/oblivios/exit/`: `ActionReceiver`,
`AndroidPlatform`, `Choices`, `ControlCodec`, `ExitController`, `ExitRuntime`, `Notifier`, `PlatformApi`, `Policy`,
`ProfileClient`, `UidRanges`); `tests` and `tools` exist only here. The 14 files were copied and committed once in the vendor
repository (14 files changed, 488 insertions, 94 deletions; the `exitd` peer-user check of ADR-198 is not among them). The
unit tests and the mutation run were not repeated after the copy; the first compile is the emulator build.

## Landing 2026-11-05: the Tor agent identity (review finding A10)

Platform commit `2a60084` (`app/src/org/freeholdos/exit/AndroidPlatform.java`: the gone Tor agent is an identity, not a flag a late callback can set on its successor) landed on `vendor/freeholdos/exit` as `ff3b24c` with a copy (tree clean at `87a78a1`, no job running, a dry-run `rsync -rlc --exclude tests --exclude tools` of `app/` showed this one file, its sha256 equals this repository's, a second dry run empty). Not compiled: the next module build or image build compiles it (hidden platform API).

## Fix 2026-11-04: the info row exists only for the owner (`packages-apps-Settings/0007`, `0008`)

Found by the independent review of `docs/reviews/2026-11-unreviewed-code-review.md` (A4, A6).

- `packages-apps-Settings/0007` (`205638ee63f`): `AppCompartmentsPreference` returns without a row when `UserHandle.myUserId()` is not the
  owner, as its comment always said; before, the row resolved wherever the exit app is installed, the Duress decoy user included.
- `packages-apps-Settings/0008` (`9d6decd08d5`): removes `out/0001-Settings-...patch`, an authoring leftover that patch `0001` added to the tree.
- Landed 2026-11-04 on `f9920122fdf`, branch `freeholdos-2026100600`, tree clean, no build running; the blob of `AppCompartmentsPreference.kt`
  equals the disposable repository's and `git ls-files out` is empty. Not compiled, not module-built.

## Fix 2026-11-03: the info row reads System (`packages-apps-Settings/0006`)

Same cause as the next entry, reported by the owner: the row read the profile for a package signed with the platform key, where the Compartments pages read System (ADR-211). It reads `IDENTITY_SYSTEM` of `getIdentity` (`privacy/compartments-profiles` `frameworks-base/0026`) and shows the new string `app_compartments_profile_system`. Landed with `git am` as `1fc2d361130a` after `ade153015958`, tree clean, sha256 of both files equal to the disposable repository. Compiled: no. Run on a device: no (row `CMP-048`).

## Fix 2026-11-03: the Tor network is registered again (`NET-009`)

`8f578e1` (the exit app registers the Tor network again after the platform tears it down following a preference change) landed on the build server with a copy as `vendor/freeholdos/exit` `87a78a1` on 2026-11-03 (tree clean at `0410818`, no build running, a dry-run `rsync -rlc --exclude tests --exclude tools` of `app/` showed `AndroidPlatform.java`, `ExitController.java`, `PlatformApi.java` and `ICompartmentsPolicy.aidl` only, the sha256 of each equals this repository, tree clean after the commit, a second dry run empty). The AIDL file is the exit app's copy of the framework interface: it gains `getIdentity`, `IDENTITY_CUSTOM` and `IDENTITY_SYSTEM` (platform `6d63535` and `68e8914`, `CMP-048`), appended after the existing methods, so no transaction code changes. Not compiled on the server and not on a device (the first module build is the check).

## Fix 2026-11-03: the info row reads Custom (`packages-apps-Settings/0005`)

Found by the owner on lynx `2026110203`: the Compartments row of the info page of an app read Unlinked where the Compartments pages read Custom. The row now reads `ICompartmentsPolicy.getIdentity` (`privacy/compartments-profiles` `frameworks-base/0025`) and shows the new string `app_compartments_profile_custom` (Custom) for `IDENTITY_CUSTOM`. Base: `packages/apps/Settings` `freeholdos-2026100600` at `dcb63695a6fb`; authored in `.worktrees/identity-custom-settings`, landed with `git am` as `ade153015958`, tree clean, sha256 of both files equal to the disposable repository. Compiled: no (Settings has no host-side type check, the first module build is the check). Run on a device: no (row `CMP-048`).

Design: `docs/superpowers/specs/2026-10-18-network-exit-design.md` in `freeholdos-foundation`. The patch was authored 2026-10-18 in the disposable repository `.worktrees/exit-oem-pref` from a read-only copy of the file and landed on the build server with `git am` (branch `freeholdos-2026100600` in `packages/modules/Connectivity`, commit `35b54c20e0`).

## Base

| Project | Revision | File | Blob ids (before, after) |
| --- | --- | --- | --- |
| `packages/modules/Connectivity` (branch `freeholdos-2026100600`, after `privacy/linkability` `packages-modules-connectivity/0001`) | `ffb9bb27dd` | `service/src/com/android/server/ConnectivityService.java` | see `git show 35b54c20e0` on the server |

## Patches

| Patch | Subject | Why it diverges from upstream |
| --- | --- | --- |
| `packages-modules-connectivity/0001` | Connectivity: allow the OEM network preference on phones | Upstream restricts the production values of `OemNetworkPreferences` to automotive devices (`enforceAutomotiveDevice()`), so the per-uid default-network selection cannot be used on a phone. The design routes each app to the Tor network or to the normal default network through that selection. The gate is removed; `enforceOemNetworkPreferencesPermission()` and the validation stay, so only a component with `CONTROL_OEM_PAID_NETWORK_PREFERENCE` can set it. `enforceAutomotiveDevice()` stays defined and unused. |

Conflict surface on a new upstream release: `setOemNetworkPreference` (the `else` branch of the test-preference check).

## Probe app and image wiring (NET-001b, ADR-184)

The app is new code, not a patch: `probe-app/` is deployed to `vendor/freeholdos/exit/probe-app/` on the build server
(a new repository, branch `freeholdos-2026100600`; commits `bd9ed81`, `9d05bd1` and `dddefdf`; the last two fix the first module build, which failed with 46 `cannot find symbol` errors because `module_current` alone does not put `android.net.*` on the class path, and then because Soong refuses a direct dependency on the `java_sdk_library`: `libs` names `framework-connectivity.stubs.module_lib`; `Android.bp`, `AndroidManifest.xml`, the allow-list
and `src/`, without `tests/` and `tools/`). `sha256sum` of the six deployed files equals the package, checked on
2026-10-20 (the first commit; `Android.bp` of the last one equals the package, `sha256sum` checked 2026-10-21).

| Patch | Project and branch | Subject | Why it diverges from upstream |
| --- | --- | --- | --- |
| `vendor-adevtool/0001` | `vendor/adevtool` (`freeholdos-2026100600`, base `b3c9caf46a17`, landed as `fe4c53c7`) | exit: ship ExitProbe on userdebug images via device-common.mk | Adds `PRODUCT_PACKAGES_DEBUG += ExitProbe` to the file that already ships the other FreeholdOS modules to every Pixel target. `PRODUCT_PACKAGES_DEBUG` is installed for userdebug and eng only; `check-required-packages.sh` refuses `ExitProbe.apk` and its allow-list in a `user` build. |
| `build-make/0001` | `build/make` (emulator tree, base `8d5e8b95fe`, 2026-12-15) | exit: ship the exit service, ExitApp and the place data on every product, the emulator's included | `PRODUCT_PACKAGES += exitd ExitApp compartments-places.tsv compartments-cells.tsv` in `target/product/media_system.mk`, the way `PasswordsApp` is added (ADR-432). The emulator product reads no file of `vendor/adevtool`, so the emulator image of 2026-12-14 held no Compartments page and no Tripwire page. The Pixel targets also get the modules from `device-common.mk`; a repeated entry is harmless. Needs `daemon/x86_64/exitd` (`daemon/SOURCE.md`) for `exitd` to exist for the emulator's architecture. Landed on the emulator tree only; the build tree needs no landing for a `lynx` image. The first emulator build with it (`2026121501`, 2026-12-15) stopped in the Soong analysis after 16 min: `generic_system.mk` (line 139, `require-artifacts-in-path`, allowed `root/*` and `system/*`) inherits this file and the two place data files install under `product/etc/compartments`. `build-make/0002` takes them out of this line and `device-generic-goldfish/0001` names them in the emulator product file. |
| `device-generic-goldfish/0001` | `device/generic/goldfish` (emulator tree, `oblivios-2026110200`, 2026-12-15) | exit: ship the Compartments place data on the emulator product | `PRODUCT_PACKAGES += compartments-places.tsv compartments-cells.tsv` in `64bitonly/product/sdk_phone64_x86_64.mk` itself, which no `require-artifacts-in-path` covers (the product sets `PRODUCT_ENFORCE_ARTIFACT_PATH_REQUIREMENTS := relaxed`). Emulator tree only. |

The blob of `device-common.mk` after the patch is `e9b9850` on the build server and in the disposable commit (the base
blob `37fb8c9` equalled the server's before). Landing moves the `vendor/adevtool` pin of `lynx` and `stallion`.

Conflict surface: the last lines of `device-common.mk`.

## Checks

`ExitProbe` module build 2026-10-21 (`build-exit-probe-module.sh`, `m -j6 -k ExitProbe`, `OFFICIAL_BUILD=true`): `build completed successfully (07:42 (mm:ss))`, `EXIT_PROBE_MODULE_EXIT_CODE:0`; `unzip -l` of `out-lynx/target/product/lynx/system/priv-app/ExitProbe/ExitProbe.apk` (24799 bytes) shows `classes.dex` and `AndroidManifest.xml`, and `aapt2 dump permissions` lists the seven declared permissions (`NETWORK_FACTORY`, `CONTROL_OEM_PAID_NETWORK_PREFERENCE`, `MANAGE_TEST_NETWORKS`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`); `privapp-permissions-org.freeholdos.exitprobe.xml` is in `system/etc/permissions`. The pins of `lynx` and `stallion` name `vendor/adevtool` `fe4c53c7` (the previous files are kept as `adevtool-version-check.mk.pre-exit-probe`).

`NET-001a` (current image, test preference) passed; `NET-001b` (production preference on an image with this patch) passed on `lynx` image `2026102101` on 2026-10-21 with `transport wifi` (a `TRANSPORT_TEST` network cannot carry the production preference); the evidence is the `NET-001b` row of the validation matrix in `freeholdos-foundation`. Module build: `build-exit-modules.sh` (`m -j6 -k com.android.tethering`) passed 2026-10-18 (`EXIT_MODULES_EXIT_CODE:0`, 03:39, no `FAILED:` line); `javap -c -p` of the built `service-connectivity-pre-jarjar.jar` shows no call to `enforceAutomotiveDevice`, and the permission checks of `setOemNetworkPreference` unchanged.

## Apply

On the build server, with no build running and the tree clean, after `privacy/linkability` is applied:

    cd packages/modules/Connectivity && git am <path>/privacy/exit/patches/packages-modules-connectivity/0001-*.patch

## Exit service (ADR-184, ADR-186)

The daemon is built from `freeholdos-services/exit-daemon` (`daemon/SOURCE.md` holds the commit, the toolchain and the hashes); the app and the
policy are new code and patches. They were authored in disposable repositories (`.worktrees/exit-sepolicy`,
`.worktrees/exit-adevtool2`) from read-only copies of the touched files and landed on the build server with `git am` on
2026-10-21; `vendor/freeholdos/exit` got `daemon/` and `app/` in one commit.

| Project | Base | Landed as | Subject |
| --- | --- | --- | --- |
| `system/sepolicy` (`freeholdos-2026100600`) | `9344ac271` | `4d297ef48` | sepolicy: add the domains of the Compartments exit service (`private/exitd.te`, `exitd_route.te`, `exit_app.te`, contexts; the blobs of the three context files equalled the server's before) |
| `system/sepolicy` | `4d297ef48` | `38f19ca1f` | sepolicy: make the neverallows of the exit service hold in the combined policy |
| `vendor/adevtool` (`freeholdos-2026100600`) | `fe4c53c7` (blob of `device-common.mk` `e9b98507`) | `e4aca756` (blob `fe456150`) | exit: ship the exit service on every Pixel target (`PRODUCT_PACKAGES += exitd ExitApp`) |
| `vendor/freeholdos/exit` (`freeholdos-2026100600`) | `cb444ef` | `569e0c8` | the daemon prebuilt, its init definition and mask list, and the exit app |
| `vendor/freeholdos/exit` | `569e0c8` | `06be330` | the speed guard, the never-hidden stand, the fixes of the review of 2026-10-22 and the `exitd` of `daemon/SOURCE.md` (2026-10-23: the files of this package were copied with `rsync -c` and compared again, 0 differences; the tree had held the previous package uncommitted and is clean now). Not module-built since. |
| `vendor/freeholdos/exit` | `06be330` | `29dd125` | the `exitd` of `daemon/SOURCE.md` (`eee939b2...`, 19 374 568 bytes) replaces `0ce3c5a4...`; landed 2026-10-23 on the owner's word, tree clean, no build running; a dry-run `rsync -c` of the 42 tracked files showed this one file differing, the hash on the server equals `SOURCE.md`, and the tree is clean after the commit. Module-built the same day (`NET-010`, `tools/build/build-exit-service-modules.sh`, exit code 0, 9 minutes 17 seconds): the installed `exitd` and mask list equal the hashes of `daemon/SOURCE.md`, `check-sepolicy.py` passes on the fresh `vendor/etc/selinux/precompiled_sepolicy`, and `check-neverallows.sh` (now also for the Data Map service) holds. |
| `vendor/freeholdos/exit` | `29dd125` | `42db4f4` | the five files of the exit app changed by the second review of Compartments (`ExitController`, `Notifier`, `Policy`, `Presenter`, `UidRanges`; platform `e30b29f`), landed 2026-10-23 with the image of `lynx` `2026102301` in mind; the dry-run `rsync -c` of the 42 tracked files showed these five files only, the tree is clean after the commit. Module-built the same day (`build-passwords-modules.sh`, exit code 0). |
| `system/sepolicy` | `4ecc94a1b` | `d8e045d2f` | `system-sepolicy/0003`: `init` may `listen` on the two service domains, and the two services may `write` to `kmsg_debug_device` (userdebug and eng). Authored 2026-10-24 in the disposable repository `.worktrees/exit-fixes-2301` from read-only copies of `private/exitd.te` and `private/exitd_route.te` (blobs `fe66f797` and `5c0b930d` equal the server's); `git apply --check` passed, landed with `git am`, the tree was clean and no build ran; the blobs after are `7335159b` and `e0ed035d`. Not built. Why: `NET-009` on image `2026102301` showed `init` denied `listen` on both sockets and the route helper denied the write to `/dev/kmsg_debug`. |
| `vendor/freeholdos/exit` | `42db4f4` | `819e626` | `ExitRuntime.java` (the user-event receiver is registered for all users, `IMG-014`) and `daemon/exit.rc` (no `memcg.limit_in_bytes`: `init` refuses a memory control without `ro.config.per_app_memcg`, `NET-009`); platform commit of the same files; both files equal the package by `sha256sum` (`95a8519b`, `9c48912b`) and were equal to the previous package commit on the server before; the tree is clean after the commit. Not built. |
| `vendor/freeholdos/exit` | `819e626` | `98da765` | `daemon/exit.rc`: `exitd` runs with the group `inet` (3003) as well as its own. Authored in this package and landed 2026-10-27 with a copy; the server tree was clean at `819e626`, no build ran, the file differed from the package in these three lines only, and the `sha256` of `daemon/exit.rc` is `3031e9f2...` on both sides. Not built. Why: on `lynx` image `2026102302` the self-check of `exitd` ended with `Os { code: 13 }` at `bind` on 127.0.0.1, no SELinux denial; a debug build run as uid and gid 2961 failed without a supplementary group and passed with only 3003 (`NET-009`). |
| `system/sepolicy` | `d8e045d2f` | `5c67042e2` | `system-sepolicy/0004`: the sockets `exitd_socket` and `exitd_route_socket` are `mlstrustedobject` and the domains `exitd` and `exitd_route` are `mlstrustedsubject`. Authored 2026-10-27 in the disposable repository `.worktrees/exit-mls-trust` from read-only copies of `private/exitd.te` and `private/exitd_route.te` (blobs `7335159b` and `e0ed035d` equal the server's); `git apply --check` passed, landed with `git am`, the tree was clean and no build ran; the blobs after are `c820f819` and `61fff3b9`, equal to the worktree's. The patch file carries the build author, the server commit the committer's. Not built, so the policy is not compiled and `check-sepolicy.py` has not run on it. Why: on `lynx` image `2026102302` `exit_app` (`s0:c202,c256,c512,c768`, `levelFrom=all`) was denied `write` on `exitd_route_socket` (`s0`) by the MLS constraint on `sock_file` write (`plat_sepolicy.cil`, equal levels or a trusted subject or object) and `connectto` is constrained the same way on the target domain. `levelFrom=none` was not chosen: with `exit_app` at `s0` every other app dominates its level, so `open` and `search` on its data (`dom l1 l2`) would pass MLS and only DAC would be left, for other users too; that is a regression of upstream MCS isolation. Conflict surface: the two `typeattribute` lines in each file. |
| `vendor/freeholdos/exit` | `98da765` | `4760de5` | the `exitd` of `daemon/SOURCE.md` (`bc743f02...`, 19 375 480 bytes) replaces `eee939b2...`: the control peer must have the type `exit_app` and a uid of user 0 (ADR-198). Landed 2026-10-28, tree clean, no build running, a dry-run `rsync -c` of the 42 tracked files showed this one file differing, the hash on the server equals `SOURCE.md`, tree clean after the commit. Not module-built, not on a device. |

| `system/sepolicy` | `5c67042e2` | `6807f5130` | `system-sepolicy/0005`: `exitd` has `create` on its own `tun_socket` (TUNSETIFF of a new interface; `netd` has the same rule for its tun) and `exitd_route` may send `RTM_SETLINK` (the message that brings the interface up). Authored 2026-10-29 in the disposable repository `.worktrees/exit-tun-fixes` from the two files fetched read-only (blobs equal the server's before: `c820f81` and `61fff3b`), landed with `git am --3way` on a clean tree, no build running; the blobs after (`997108d`, `56485aa`) equal the disposable repository's. Compiled on the build server from `plat_sepolicy.cil` with both rules and the exit neverallows kept: `check-sepolicy.py` and `check-syscall-policy.py` pass on it, both fail on the policy of the phone. |
| `vendor/freeholdos/exit` | `4760de5` | `da5b3b6` | `daemon/exit.rc` (`group 2961 inet vpn`), `daemon/arm64/exitd` (`0e3d50b9...`, `freeholdos-services` `f38113c`: the route helper reads an interface index by `RTM_GETLINK`, no `AF_INET` socket), and `app/AndroidManifest.xml` and `app/privapp-permissions-org.freeholdos.exit.xml` (`MANAGE_USERS` instead of `QUERY_USERS`). Landed 2026-10-29 with `rsync -c` after a dry run that listed exactly these four files; tree clean before, no build running; `sha256sum` of the four files on the server equals the package (ADR-199). |
| `vendor/freeholdos/exit` | `da5b3b6` | `5b46e0c` | The screens of `app/`: `ExitSettingsActivity`, `ExitAppsActivity` and `ExitOverridesActivity` are built on the collapsing toolbar, the preference widgets and the theme `Theme.SubSettingsBase` of SettingsLib, as `packages/apps/Updater` does (`Android.bp` static libraries, `AppIndex`, layouts, the search menu, `ExitRuntime.clearListener`); no IPC is added and the pages stay out of the recents list. Authored in this package, landed 2026-10-29 with `rsync -c` after a dry run of exactly these files, tree clean, no other build running. `build-exit-app-module.sh` (module `ExitApp` only): exit code 0 on the second run (the first failed on `Preference.setContentDescription`, which does not exist); `ExitApp.apk` holds the three activities, `MANAGE_USERS`, `classes.dex` of 2.5 MB with SettingsLib and the resources of the library. The host type-check cannot link SettingsLib: `tools/typecheck-on-server.sh` leaves the three screens out and the module build is their check. ADR-200. |
| `vendor/freeholdos/exit` | `5b46e0c` | `60b097f` | (1) The launcher icon of the app and the icon of the Settings entry: `res/mipmap-anydpi/ic_launcher.xml` with `ic_launcher_foreground.xml` (three tones of the system accent on `system_accent1_100`) and `ic_launcher_monochrome.xml`, `android:icon` in the manifest, and `ic_compartments.xml` (also the small icon of the notifications) redrawn as the same bricks in one colour; the bricks are the owner's choice (ADR-200); module build of `ExitApp` and `PasswordsApp`: exit code 0. (2) The page of one app, `ExitAppActivity` (exported with `NETWORK_SETTINGS`, the package as the data of the intent, radio rows from `SettingsLibSelectorWithWidgetPreference`, the hosts of the app); the list of apps opens it by a tap instead of a dialog (ADR-201). Landed with `rsync -c` after dry runs of exactly these files; trees clean, no other build running. Module build of `ExitApp` and `Settings` (`build-exit-app-module.sh ExitApp Settings`): exit code 0 in 13 minutes 19 seconds; `ExitApp.apk` names `ExitAppActivity` with the permission `NETWORK_SETTINGS`, and `Settings.apk` holds `AppCompartmentsPreference` in `classes3.dex` and the string `app_compartments_label`. |
| `packages/apps/Settings` (`freeholdos-2026100600`) | `290bc735639` | `fee9d093fdd` | `packages-apps-Settings/0001`: the row "Compartments" on the info page of an app, under data usage (`AppCompartmentsPreference.kt`, one line in `AppInfoSettings.kt`, one string in `strings_ext.xml`). It opens `ExitAppActivity` by an explicit component, reads no state of Compartments and resolves only among system apps (`MATCH_SYSTEM_ONLY`). Authored 2026-10-29 in the disposable repository `.worktrees/exit-settings-row` from the two files fetched read-only (blobs `a099606` and `c122640` equal the server's before); landed with `git am --3way` on a clean tree, no build running; the three blobs after (`77b72cd`, `957b2ec`, `9ff1827`) equal the disposable repository's (ADR-201). |
| `vendor/freeholdos/exit` | `60b097f` | `a9952f0` | Plain words for the Compartments pages (owner, 2026-10-29: usable by a person who does not know the technology): `res/values/strings.xml` (trackers, Standard, Extra private, Off, no class name of an exception), the status of `ExitSettingsActivity` without the error name (shown only on userdebug and eng builds), a summary under each choice on the page of an app, and no `IA_SETTINGS` tile in the manifest: the entry is a preference of Settings (`packages-apps-Settings/0002`) and `ExitSettingsActivity` needs `NETWORK_SETTINGS`. A dry-run `rsync -rlc` showed these four files, sha256 equal, tree clean after the commit. `d26cbc5` follows: `Build.TYPE` instead of `Build.IS_DEBUGGABLE`, which is not in the SDK of the module build (the host type check passes it, the module build does not). |
| `packages/apps/Settings` | `065a8bb9d72` | `be6b53668fa` | `packages-apps-Settings/0002`: "Compartments" is a preference of `network_provider_internet.xml` with a title, a summary and keywords that starts `ExitSettingsActivity` by its component; the Settings search does not index tiles that other apps inject (a search for Compartments or Atlas found nothing on `lynx` `2026102304`). Authored in `.worktrees/compartments-search`, `git apply --check` first, blobs equal. |
| `system/sepolicy` | `6807f5130` | `143d4d7c6` | `system-sepolicy/0006`: `exitd_route` has `nlmsg_readpriv` on its own route socket, because `RTM_GETLINK` needs it on a kernel before 6.13 (`NET-009`, 2026-10-29: `avc: denied { nlmsg_readpriv }` every 1 to 10 s on `2026102304`); the gate row of `exit-needs.tsv` has it. Authored in `.worktrees/sepolicy-readpriv`; the blob of `private/exitd_route.te` equals the worktree's; module-built, the compiled policy passes `check-syscall-policy.py` and `check-sepolicy.py` and the neverallows hold. |
| `vendor/freeholdos/exit` | `d26cbc5` | `e8efeb2` | Compartments profiles, the place and persona pages and `exitd` for control protocol 4 (ADR-208): the pages `ExitPlaceActivity` and the identity rows, the country sent per app, the `exitd` of `daemon/SOURCE.md` for protocol 4. Platform `12d3a1d` and `ceec3ed`. |
| `vendor/freeholdos/exit` | `e8efeb2` | `4a80fff` | The review fixes of the module build (platform `91a6b5f`): `AndroidPlatform.placeCountries` returns null when the policy service cannot be read and `ExitController` then sends and removes nothing, `ControlCodec.setCountry` refuses a uid outside 32 bits, the strings `identity_time_zone_note` and `identity_restart_note`. Landed 2026-10-30 with `rsync -c` of the six changed files (`res/values/strings.xml`, `AndroidPlatform`, `ControlCodec`, `ExitController`, `ExitSettingsActivity`, `PlatformApi`); the tree was clean at `e8efeb2`, no build ran, a dry-run `rsync -c` of `app/` (without `tests/` and `tools/`) shows 0 differences and the tree is clean after the commit. Type-checked on the server (39 files); the module build is the proof. |
| `vendor/freeholdos/exit` | `4a80fff` | `665ebc2` | The exit app files that the second review round and the third round of Compartments changed and that had not been copied to the server before (found by a dry-run `rsync -c`): `ICompartmentsPolicy.aidl` (`getPersonaPlaceId`), `AndroidPlatform` (the country follows the place the persona has now, X5), `ProfileClient` and `ExitPlaceActivity` (the reason of a refusal, X2), and the new edits: `ExitAppActivity` (a note when no place can be made for an Isolated app, P11/X7), `ExitSettingsActivity` (a note under the default Location row, D5), `strings.xml`. Authored in this package and landed 2026-10-31 with a copy; tree clean, dry-run `rsync -c` 0 differences. |
| `vendor/freeholdos/exit` | `665ebc2` | `72ce111` | `res/values/strings.xml`: the note under the default Location row says that an app for which no place can be made gets no location (it said that its permission is taken). Authored in this package and landed 2026-10-31 with a copy; dry-run `rsync -c` 0 differences. |
| `packages/apps/Settings` | `2d131805206` | `363826216c8` | `packages-apps-Settings/0004`: the three values of `app_compartments_profile_trusted`, `_protected` and `_isolated` in `res/values/strings_ext.xml` read Identified, Unlinked and Substituted, the names of the Compartments pages (ADR-209); the keys stay, so no Kotlin changes. Authored 2026-11-01 in the disposable repository `.worktrees/settings-names` from a read-only copy of the file (blob `c69d476a` equal to the server's), landed with `git am` on a clean tree; `git patch-id --stable` equal (`af3e07ad`), blob after `1d9f0f8f` equal on both sides. Module-built with `Settings` 2026-11-01 (`Settings.apk` of 14:27 holds Identified, Unlinked and Substituted and neither Protected nor Isolated); not imaged. |
| `vendor/freeholdos/exit` | `72ce111` | `0f1bb4d` | The Compartments pages of ADR-209 (platform `9aeb371` to `1801ead`): the row logic of `ProfileRows`, one vocabulary in `strings.xml`, `ExitIdentityActivity` with its layout (radio page, Follow default, default page of two rows), the app page, the app list, the main page with `TopIntroPreference` (`SettingsLibTopIntroPreference` in `Android.bp`, in place of the main switch), and the seven rows of What stays visible. Landed 2026-11-01 by `rsync -rc` after a dry run that listed 12 files; the dry run after it lists 0 lines and the tree is clean. Module-built 2026-11-01 14:27 with `ExitApp` and `Settings` (exit 0, 11:22; the type-check alone reported 3 missing-symbol lines for `TopIntroPreference`, the build resolves them: `ExitApp.apk` of 14:25 holds `ExitIdentityActivity` and `TopIntroPreference`, no `MainSwitchPreference`); not imaged, not on a device. |
| `vendor/freeholdos/exit` | `0f1bb4d` | `d6b8ec0` | `res/values/strings.xml`: `app_footer_no_place` no longer says that the air pressure stays real, which is false since `frameworks-native/0006` of `privacy/compartments-profiles` (`CMP-034`). Authored in a disposable repository, landed 2026-11-01 with `git am`; `check-static.py`, `check-resources.py` and the tests of the static check pass; the tree file and the package file have equal sha256; module-built 2026-11-02 and in `lynx` image `2026110201`. |
| `vendor/freeholdos/exit` | `d6b8ec0` | `fdcad4c` | The Compartments pages call the policy service off the main thread (review items X1 and G8, platform `e78f4e5`): `ProfileClient` looks the service up lazily and has `Reader` (reads on one worker thread, applied on the main thread, requests during a read collapse into one) and `write` (a change on the same thread); the five pages read into a small holder and render from it. Copied 2026-11-02 with `rsync -c` of `app/src` only and compared again (0 differences). Type-checked with the screens by `tools/typecheck-remote.sh` (40 files; a control run with a broken call is refused); host, static and resource checks pass. Module-built 2026-11-02 and in `lynx` image `2026110201`. |
| `vendor/freeholdos/exit` | `fdcad4c` | `5fcb1bb` | The place page shows Automatic, the place that is set and a hint to search, instead of "No place data on this phone", when nothing has been typed yet (found on lynx `2026110201`: the service lists places only for a typed name, and the page read the empty list as missing data). `ExitPlaceActivity` and `res/values/strings.xml` (`place_search_prompt`). Copied 2026-11-02 with `rsync -c` of `app/src` and `app/res` and compared again; type-checked with the screens by `tools/typecheck-remote.sh` (40 files). Module-built 2026-11-02 (`m -j6 -k libnetd_resolv com.android.resolv ExitApp`, exit code 0), in `lynx` image `2026110202`. |
| `vendor/freeholdos/exit` | `5fcb1bb` | `b9429a3` | An app signed with the platform key is listed as System in the apps list and its page offers no profile rows, only a note (`frameworks-base/0020` of `privacy/compartments-profiles` applies no profile to it). `AppIndex` (a `platform` set read on the worker thread), `ExitAppsActivity.summaries`, `ExitAppActivity.addIdentity`, `res/values/strings.xml` (`identity_system`, `system_app_summary`). Copied 2026-11-02 with `rsync -c` of the four files (a dry run showed those four only); host, resource and static checks passed, type-checked with the screens by `tools/typecheck-remote.sh` (40 files). Not module-built, in no image. |

Landing the adevtool patch moved its pin: `vendor/google_devices/{lynx,stallion}/adevtool-version-check.mk` name `e4aca7568bc7…`
now (the previous files are kept as `adevtool-version-check.mk.pre-exit-service`).

The Settings entry: the category key of "Network &amp; internet" is `com.android.settings.category.ia.wireless`
`[verified-in-source: frameworks/base/packages/SettingsLib/src/com/android/settingslib/drawer/CategoryKey.java:27]`, not the
`ia.network` that the plan named; the meta-data names are those of `TileUtils.java` (`com.android.settings.title`, `.summary`,
`.icon`, `.order`) and the action is `com.android.settings.action.IA_SETTINGS`.

Conflict surface on a new upstream release: the end of `private/seapp_contexts`, `private/file_contexts` and
`contexts/file_contexts_test_data` (one or two lines each); the last lines of `device-common.mk`.

## Resolver cache (NET-014, 2026-11-02)

The answer cache of the system resolver is shared by every uid of a network, and a cache hit sends no packet, so the steering rules and the exit daemon never see it: a real answer that another uid cached reached an app of class Masked, and a fake answer of the daemon reached an app that is not masked (`docs/architecture/network-exit-engineering-notes.md` of `freeholdos-foundation`, "The resolver cache is shared by every uid"). The patch makes the cache skip every name of the mask list. It was authored in the disposable repository `.worktrees/dnsresolver-cache/packages-modules-DnsResolver/` from a read-only copy of the two touched files, exported with `git format-patch`, checked with `git apply --check` and landed on the build server with `git am` on the new branch `freeholdos-2026100600` of `packages/modules/DnsResolver` (the project was at the unpatched upstream revision, detached). The library `libnetd_resolv` is shipped in the mainline module `com.android.tethering` in this tree; `com.android.resolv` is a manifest-only stub, so the module build of 2026-11-02 that named it did not package the change (measured on image `2026110202`: the tethering apex payload holds the mask-list code).

| Project | Base | Landed as | Subject |
| --- | --- | --- | --- |
| `packages/modules/DnsResolver` (`freeholdos-2026100600`) | `215bd613910d` (blobs `res_cache.cpp` `85a01ebe4132`, `Android.bp` `6ad4fa4c71a0`; sha256 `802dd214da0e...` and `b3aecffcdac4...` equal on the workstation and the server) | `6b183d27ca85` (tree `14535da36727`) | `patches/packages-modules-DnsResolver/0001`: resolver: never cache or serve an answer for a name of the exit mask list |

Why it diverges from upstream: `res_cache.cpp` asks the new `ExitMaskList` once per lookup and once per add; a query with a question name on the list gets `RESOLV_CACHE_SKIP` (the status that `ANDROID_RESOLV_NO_CACHE_STORE` already gives, so `res_send.cpp` neither reads nor adds) and `resolv_cache_add` refuses it with `-EPERM`. `ExitMaskList.h` and `.cpp` are new files (also in `resolver/src/`, equal to the landed files, sha256 `eff4cae0...` and `cd18ce20...`); `Android.bp` lists the `.cpp` in `libnetd_resolv`. The list is `/system/etc/freeholdos/exit-mask-list.tsv`, the file of the daemon, read once by a function-local static on the first query (3699 rows, 81 KB resident: 51 KB of domains and 8 bytes a row; the 119 KB of text is freed after the parse). Decisions: a missing or invalid list leaves the list empty and logs once at `WARNING`, because the daemon masks nothing without the same file, so the cache stays as it is; the matching is that of `masklist.rs` (the longest row decides, a protected row shields, one trailing dot, ASCII case, names outside letters, digits and hyphens never match); the file reader accepts every list the daemon accepts and may accept more (the name field is not read, a row of two fields is taken), so it can never leave the cache unprotected under a list the daemon runs with. SELinux needs no patch: `netd` is a `coredomain` and the policy of the phone has `allow coredomain system_file:file { execute getattr map open read }`; the list has the label `system_file` `[measured: sesearch on /sys/fs/selinux/policy and ls -Z of lynx 2026110201]`.

Conflict surface on a new upstream release: the two hooks in `resolv_cache_lookup` and `resolv_cache_add`, the include and the anonymous namespace before `resolv_cache_lookup`, and the `srcs` list of `libnetd_resolv`.

### Checks (2026-11-02)

- Host test (`resolver/test/run.sh`; g++ at `-std=gnu++20 -Wall -Wextra -Werror` with AddressSanitizer and UBSan): `ExitMaskList host test: ok`.
- Differential check against the daemon's `masklist.rs`, compiled with the AOSP rustc on the build server (`resolver/test/differential.py`): 79228 names (every domain of the real list, its parents, below it, beside it, other case, trailing dot, edge cases, 20000 random), 26964 masked, 0 mismatches; 70469 of them also as wire queries, 0 mismatches; 29 list files (header only, blank lines, two and four fields, control characters in the name, ids 0, 65535 and 65536, 8192 and 8193 rows, a duplicate, CRLF, no header, empty): every file the daemon accepts the resolver accepts, and the resolver takes six that the daemon refuses (two or four fields, a bad name).
- Mutation check (`resolver/test/mutate.py`, 65 mutants of `ExitMaskList.cpp`, each run against the host test with sanitizers, a looping mutant killed after 90 s): `61 of 61 mutants killed (4 equivalent, 0 survived, 0 invalid)`. The first run killed 39 of 63 and showed missing boundary cases (names of 253 and 254 bytes, packets cut at every byte and copied to their exact size so that AddressSanitizer sees an over-read, the high byte of the question count, a label of 64 bytes, a label in the middle that does not fit, a row without a tab, hyphens at the ends of a label); the second left one survivor (the guard for a name longer than 253 bytes), which a test now kills. The four equivalent mutants (an empty domain, the first line after the header, a read error of a regular file, the empty-list shortcut) are listed with their reasons in the runner.
- Type-check with the tree's own clang and the exact flags of the module build (`resolver/tools/typecheck-on-server.sh`; the command that `ninja -t commands` prints for `res_cache.o` of the `libnetd_resolv` variant `static_cfi_apex31`: `-Werror`, `-std=gnu++2b`, `-fsanitize=cfi`): the unpatched and the patched `res_cache.cpp` and `ExitMaskList.cpp` give no diagnostic; the control (a call of a method that does not exist) gives exactly one error, `no member named 'noSuchMethod' in 'android::net::ExitMaskList'`.
- Not done: a module build, a boot and any run on the phone. The behaviour on the phone is `NET-014`: with the module in an image, the run with the real answers cached first must pass.

### Company ids of 32 bits (ADR-223, `Proposed`, 2026-11-10)

`patches/packages-modules-DnsResolver/0002` applies on top of 0001 (made in a scratch repository from the two files of 0001 and checked with `git apply --check` on the result of 0001, whose files equal the committed `resolver/src/` of before). `ExitMaskList` reads a company id up to 4294967295 (the sum is 64 bits wide, so no digit string wraps), keeps it in a `uint32_t` and takes 262144 rows and 16 MiB, like `masklist.rs` of the daemon (control protocol version 5). `resolver/src/` is now the result of 0001 and 0002 (sha256 `31262d475e4f...` and `c7801ea7d0c5...`); landed on the build server on 2026-11-10 on the owner's word (trees clean, no build running): `packages/modules/DnsResolver` `725a7c0` (`git am` of 0002 on `freeholdos-2026110200`, the branch in use, where 0001 is `d68dcbc`; on `freeholdos-2026100600` 0001 is `6b183d2` and 0002 is not applied [measured: git on the server, 2026-11-10]; the `sha256` of both files equal those of `resolver/src/`) and `vendor/freeholdos/exit` `45cd0d5` (the four app files `ControlCodec`, `Ladder`, `Choices` and `CompanyNames` and `daemon/arm64/exitd` `ddf5ddd4…` of `daemon/SOURCE.md`, copied with `rsync -c`; a dry-run `rsync -c` after the copy showed 0 differences, the `sha256` of `exitd` on the server equals the record). The app and the daemon land together because the app refuses a daemon of another protocol version.

- Checks (2026-11-10): the host test passes (g++, `-Wall -Wextra -Werror`, AddressSanitizer and UBSan); the differential check against the changed `masklist.rs` gives 79228 names, 26964 masked, 0 mismatches, 70469 as wire queries, 0 mismatches, and daemon and resolver agree on the boundaries (ids 65535, 65536 and 4294967295 accepted, 4294967296, 42949672960 refused, leading zeros accepted, 262144 rows accepted, 262145 refused); the mutation check gives 62 of 62 mutants killed (4 equivalent, 0 survived, 0 invalid), among them the sum wrapped at 32 bits and the limit moved by one.
- Cost: `Row` grows from 8 to 12 bytes (a 4-byte company after a 2-byte length); at 91,573 rows that is about 1.1 MB of rows plus the domains. Computed from the layout, not measured on a device or in `netd`.
- The shipped list of 91,609 rows (`daemon/SOURCE.md`), `daemon/NOTICE`, the comment of `daemon/Android.bp` and the 16 MiB list limit of `ExitRuntime` landed on 2026-11-10 on the owner's yes as `vendor/freeholdos/exit` `9f8070f` (tree clean at `45cd0d5`, no build running, copied with `rsync -c`, a dry-run after the copy empty, the `sha256` of the list `d5c04f80…` equal to the record).
- Type-checks on the build server (2026-11-10): the resolver (`resolver/tools/typecheck-on-server.sh`: the tree's `res_cache.cpp`, the patched one and `ExitMaskList.cpp` give no diagnostic, the control gives exactly one error) and the app (`app/tools/typecheck-remote.sh`: `app type-check passed: 41 files`, with the screens compiled through the javac statement of the earlier module build). The first run of the app check ended with exit 141 (SIGPIPE under `pipefail`); the script is fixed (`27d4e4a`).
- Not done: a module build of `ExitApp` and `libnetd_resolv` with these files, an image, and a run on a phone with the full list (`NET-014`, `MSK-013`, `MSK-014`). The shipped list is still the 3699-row file, so the run with 91,500 rows (memory of `exitd` and `netd`, start-up time) is not measured.

### Audit fix round (C2, C4, H3, 2026-11-30, ADR-374)

`patches/packages-modules-DnsResolver/0003` (`resolver: fix audit findings C2, C4, H3`; landed 2026-11-30 as `bd3f795` on `freeholdos-2026110200` with `git am` after the rollback of ADR-374, which removed the agent's first version `859350b912`; not module-built): the resolver skips Private DNS for a name of the exit mask list unless the mode is strict, so the query takes the per-uid port-53 path of the daemon (C2, `res_send.cpp`; `resolv_exit_masks_query` is defined in `res_cache.cpp` and declared at file scope of `res_send.cpp`, not in a header); it never caches on `TorNet` and rejects answers in the fake range (C4, `res_cache.cpp`); query names with an underscore are accepted, list-file rows stay strict (H3, `ExitMaskList.cpp`). Re-exported 2026-11-30 by `privacy/compartments-profiles/tools/export-audit-patches.py`; `git apply --check` passes on the disposable snapshot. Type-checked on the build server 2026-11-30 (`privacy/compartments-profiles/tools/typecheck-audit/typecheck-resolver-remote.sh`: the module build's clang command with `-fsyntax-only`): `res_cache.cpp`, `res_send.cpp` and `ExitMaskList.cpp` of the patch give no diagnostic, and an unknown identifier planted in each of them gives exactly one error. Not run: `differential.py`, a module build.

### App Profiles audit fixes (2026-12-17, `AP-02`, `AP-07`, `AP-20`)

- `patches/packages-apps-Settings/0010-show-compartments-row-for-app-slots.patch` (landed in the local tree as `f2d4ea24f0c`, not on the build server, not built; applies on top of `packages-apps-Settings/0009`): enables the Compartments row on App Info for `APP_SLOT` copies in `AppCompartmentsPreference.kt` and passes `userId` to `ExitAppActivity` (`AP-02`). Type-checked together with `0009` and `app-profiles/packages-apps-settings/0008` against `out-emulator` `Settings-core` (`kotlinc` + Compose: `base=0 head=0`, planted-error probe `1`); `git apply --check` clean.
- `patches/packages-apps-Settings/0011-info-row-off-ui-thread.patch` (on the emulator tree since 2026-12-24, not built; `CMP-AUD-20`): the row asks whether the user is an app slot and which profile the app has on `Dispatchers.IO`, not on the UI thread; it shows no summary until the answer comes. The one file is compiled with `kotlinc` and Compose against the local `out-emulator` `Settings-core`: old and new clean, a planted error caught. No run reaches it.
- `patches/packages-apps-Settings/0012-key-info-row-on-app-and-user.patch` (on the emulator tree since 2026-12-24, not built; `CMP-REV-20`): the lifecycle observer of the row is keyed on the package and the user, so the summary of another app or user is not read with the first one's identity. Compiled with `kotlinc` and Compose against the local `out-emulator` `Settings-core`, old and new clean, a planted error caught; no run reaches it.
- `patches/packages-apps-Settings/0013-name-answers-asked-off-ui-thread.patch` (on the emulator tree since 2026-12-24, not built; `CMP-REV-21`): a comment only.
- `patches/packages-apps-Settings/0014-cancel-older-summary-read.patch` (on the emulator tree since 2026-12-24, not built; `CMP-REV-34`): the summary comes from `produceState` keyed on a count of page starts, so a new start cancels the read before it and an older answer cannot replace a newer one. Compiled with `kotlinc` and Compose against the local `out-emulator` `Settings-core`, old and new clean, a planted error caught; no run reaches it.
- `app/`: exposes `APP_SLOT` copies in `ExitAppsActivity`, `ExitAppActivity`, `ExitIdentityActivity`, and `TripwireAppActivity` with async badged labels via `AppProfilesClient`, fixes `ExitIdentityActivity` default to `ProfileRows.defaultOf(l.privateSpace, defaults.profile)` so `APP_SLOT` follows the owner default rather than Private Space's Substituted default, skips non-`APP_SLOT` secondary/Private Space users when User 0 enumerates apps in `ExitAppsActivity`, removes the choices of an uninstalled slot copy (a user above 0) on `ACTION_PACKAGE_REMOVED` (`AP-07`; `Choices.forgetApp` leaves the choices of user 0 alone since `AP-REV-16`, so an owner app set to Tor keeps its choice over an uninstall and a reinstall, a stale key of a removed owner app stays), and scopes Compartments notifications per user (`AP-20`). Host checks (`app/tools/run-host-checks.sh`, `TripwirePresenterChecks: 5 tests PASSED`), `check-static.py`, and `check-resources.py` pass; all 56 Java files type-checked against `out-emulator` (`head=0`, planted-error probe `17`). Not copied to build tree, not module-built.

### Apply

On the build server, with no build running: `cd packages/modules/DnsResolver && git switch -c freeholdos-2026100600 && git am <path>/privacy/exit/patches/packages-modules-DnsResolver/0001-*.patch`, then `git am <path>/privacy/exit/patches/packages-modules-DnsResolver/0002-*.patch` (done on the server on 2026-11-10, see above).

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-apps-Settings/0004-name-identity-on-info-row.patch` | `patches/packages-apps-Settings/0003-show-profile-on-info-row.patch` |
| `patches/packages-apps-Settings/0005-info-row-reads-custom-on-difference.patch` | `patches/packages-apps-Settings/0003-show-profile-on-info-row.patch` |
| `patches/packages-apps-Settings/0008-remove-leftover-patch-file.patch` | `patches/packages-apps-Settings/0001-row-on-app-info-page.patch` |
| `patches/packages-apps-Settings/0011-info-row-off-ui-thread.patch` | `patches/packages-apps-Settings/0010-show-compartments-row-for-app-slots.patch` |
| `patches/packages-apps-Settings/0012-key-info-row-on-app-and-user.patch` | `patches/packages-apps-Settings/0010-show-compartments-row-for-app-slots.patch` |
| `patches/packages-apps-Settings/0013-name-answers-asked-off-ui-thread.patch` | `patches/packages-apps-Settings/0010-show-compartments-row-for-app-slots.patch` |
| `patches/packages-modules-DnsResolver/0002-read-32-bit-company-ids-and-large-list.patch` | `patches/packages-modules-DnsResolver/0001-never-cache-mask-list-names.patch` |
| `patches/packages-modules-DnsResolver/0004-read-mask-list-at-installed-path.patch` | `patches/packages-modules-DnsResolver/0001-never-cache-mask-list-names.patch` |
| `patches/system-sepolicy/0002-neverallows-hold-in-combined-policy.patch` | `patches/system-sepolicy/0001-exit-service-domains.patch` |
| `patches/system-sepolicy/0005-daemon-creates-tun-helper-brings-link-up.patch` | `patches/system-sepolicy/0001-exit-service-domains.patch` |
| `patches/system-sepolicy/0006-route-helper-reads-interface-index.patch` | `patches/system-sepolicy/0001-exit-service-domains.patch` |
