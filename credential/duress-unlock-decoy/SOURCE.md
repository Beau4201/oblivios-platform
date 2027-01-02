# Source record

## Patch series squashed (2026-11-15, ADR-234) — read this before using any `frameworks-base` patch number

The 53 exported `frameworks-base` patches were regrouped into seven (`0017` had been withdrawn). Only
neighbouring patches were joined, so the order is unchanged. Every `frameworks-base` number in this
file, in `HISTORY.md`, in `README.md` and in the records that cite them (ADR-233, the rows `DUR-0xx`
of the foundation repository) is a number of the series as it stood on 2026-11-15 before this
squash; the table maps those to the exported patches. `packages-apps-settings`, `build-release` and
`packages-apps-multiuser` are unchanged.

| Exported patch | Former patches |
| --- | --- |
| `frameworks-base/0001` the decoy user type, its routing, the switch authorization and the hiding of the real user | `0001` to `0007` |
| `frameworks-base/0002` the finger link, the decoy administration and the hold on the decoy's boot and warm start | `0008` to `0016` |
| `frameworks-base/0003` mirror the owner's settings and wallpaper to the decoy at the lock | `0018` to `0025` |
| `frameworks-base/0004` the cold duress unlock at about 0.90 s, its start order, home start and exit | `0026` to `0036` |
| `frameworks-base/0005` the stage of an authorized switch, the decoy's launcher look and theme colours | `0037` to `0045` |
| `frameworks-base/0006` the life of the stage, the zoom hand-over and the length and end of the keyguard exit | `0046` to `0049` |
| `frameworks-base/0007` the findings D1 to D9 of the read of 2026-11-15 | `0050` to `0054` |

Each exported commit message lists its former patches. Base: `frameworks/base` `ef50701b0b59` (the
`duress-unlock-dummy` patch as landed), the parent of the first landed commit of the series on the
build server branch `oblivios-2026110200`. Checked on 2026-11-15:

- In a disposable repository (`.worktrees/squash-2611`, seeded from the repository of the second
  module build, whose history equals the build server's) the 53 old files applied with `git am
  --3way` on that base give the tree `fa01387781327a24568674296788d07182177b66`; the seven new
  files exported from the squashed commits and applied again from scratch give the same tree.
- 73 of the 78 files the series changes have the same blob as on the build server branch tip
  (`7bc79c21e815`); the other five are also changed by other packages, so they differ there by
  design.
- The seven files apply with plain `git am` on a tree that already holds the `frameworks-base`
  series of `memory/cached-process-cap`, `privacy/screenshot-detection`, `branding/boot`,
  `datamap`, `physical/grab-detection`, `privacy/linkability`, `passwords` and `airpods`
  (`privacy/compartments-profiles` does not apply there: its `0011` expects the import list of an
  older upstream in `LoadedApk.java`; not caused by this squash).

Not built, not run on a device. The build server branch was not rewritten, so its SHAs differ from
anything this package records.

## Export 2026-11-22: the landed range `7bc79c21e815..f37fb2df8d95` (`frameworks-base/0008` to `0027`)

The 20 `frameworks/base` commits landed on the build server branch `oblivios-2026110200` after the exported `0007`, exported
with `git format-patch --start-number=8 7bc79c21e815..f37fb2df8d95` on the build server (tree clean, head `f37fb2df8d95`, no
build running). The patch of ADR-239, exported as `0008` on 2026-11-16 and landed on 2026-12-12, is renumbered (`0028`, and `0031` after the
fix below) so that the order of the package is the order of the build tree with the unlanded patch last.

| Patches | Build server commits | Work (ADR-274 unless named) |
| --- | --- | --- |
| `0008` | `df45484fbd1a` | the early hint at the decoy's first-stage match; the exit is not held while the stage covers the display |
| `0009` | `cb61636661c2` | the deadlock fix of `DUR-033`: the user switcher query reads the current user before it takes `mUsersLock` |
| `0010` | `735725759547` | the early exit of a duress unlock is armed from `keyguardDone` and belongs to the decoy |
| `0011` to `0017` | `af9ea1e51ff2` to `70532eddce4d` | the picture work: the stage shows the incoming home, the owner's layout for the decoy, the release by the drawn home |
| `0018` to `0020` | `c86b249ab002` to `314b1bc66192` | module build 1: theme overlays registered only on a change (ADR-293), the stored decoy home picture (ADR-280) |
| `0021` to `0023` | `a695858ed00c` to `139b017b5997` | module build 2: the decoy home releases the stage, the translucent stage, the return's early match |
| `0024` to `0027` | `6e9f81f35f91` to `f37fb2df8d95` | build 3: `wrapToBitmap`, no switch time in the user records (ADR-294), the return timing log, the decoy's login time |
| `0028` | `d51d94ab697f` | the stage deletes stored pictures of users that are not of the decoy type (ADR-295) |
| `0029` | `5c229a93473a` | the return's early match at the first stage of the owner's check (ADR-295) |
| `0030` | `e8a409514b01` | a typed credential skips the check that cannot match when the decoy credential is in memory (ADR-295) |
| `0031` | `61e05a8ec980` (landed 2026-12-12) | ADR-239, see the D10 section below |
| `0032` to `0036` | `daec3d72ab60`, `2dbebf6c1434`, `a83ef9ed4dd2`, `41d009af25db`, `f14f297d88e1` | the kept gesture handle, its position and its end on a return, and the stage under the status bar (ADR-296, two sections below) |
| `0037`, `0038` | `ee08be82668c`, `58b299cf759f` | the kept handle placed by a container, and the keyguard of a held exit hidden at the end of the hold (ADR-296, three sections below) |
| `0039` to `0042` | `6e711c75ccc5`, `c44edce75068`, `c79f774acaee`, `64d5500760c3` | a failed authorized switch locks the device again (ADR-300); one Wi-Fi tracker outside headless system user mode, no region sample without its stop layer, a user change taken in after the pad flight (ADR-301); four sections below |
| `0043`, `0044` | `e268f6ac236b`, `16e2102e12f0` | `RegionSamplingHelper` upstream again, and only `onUserSwitching` held during the pad flight (ADR-302); five sections below |
| `0045` to `0051` | `e3e0f99f1ef9`, `7bf6ed021e72`, `c324b16b0a13`, `050bcad0016d`, `0913799473c7`, `e89fc0d5d63e`, `4097b1b9040d` | the forensic round of Duress Unlock (ADR-304, ADR-309, ADR-310); the section "Landed 2026-11-25" below, with the Wi-Fi and Telecom patches of the same round |

Checked on 2026-11-22: the sha256 of the 20 files equal on the build server and in this package; in a disposable repository
(`.worktrees/export-2611`) seeded with the 14 files the range and `0028` touch, read from the build tree at `7bc79c21e815`, the 20
patches apply with plain `git am` and give the blob of the build tree at `f37fb2df8d95` for every one of the 13 changed files;
`0028` then applies with plain `git am` (its hunks are unchanged, only the blob index of `LockSettingsService.java` differs). The
range was authored on the build tree with the other packages applied, so it applies after them, not on this package alone.
Built: module builds 1 to 3 of 2026-11-21 (`0018` to `0027`) and the module build of `70532eddce4d` (2026-11-20); none is in an
image. Reviewed: own reads only (foundation `docs/architecture/duress-engineering-notes.md`, rounds of 2026-11-20 and 2026-11-21);
no independent review. Device evidence: foundation rows `DUR-019` and `DUR-047`.

## Fix 2026-11-22: the owner's Wi-Fi across a duress switch (`packages-modules-wifi/0001`, `0002`, ADR-295)

`WifiServiceImpl.handleUserSwitch` (`packages/modules/Wifi`, the `com.android.wifi` APEX) no longer calls
`ActiveModeWarden.handleUserSwitch` for a switch between the system user and a user of the decoy type, in either direction
(`isOwnerDecoySwitch`: `UserManager#isUserOfType(USER_TYPE_FULL_OBLIVIOS_DECOY)` on a context of the other user). `0001` used
`getUserType`, which is not in the API surface the module builds against (`system_server_current`): the first module build
of the APEX failed on it, and `0002` (`1cb2f9416c`) replaces it with `isUserOfType`, a system API. Upstream that call
sends `CMD_USER_SWITCH`, whose `EnabledState` runs `shutdownWifi()` and starts Wi-Fi again after the new user's unlock (behind
the flag `multiUserWifiEnhancement`): on `lynx` on 2026-11-22 every duress unlock and return logged `Shutting down all mode
managers`, a deauthentication (`DEAUTH_LEAVING`), the stop of DHCP and of the IMS stack, and the status bar showed no Wi-Fi icon
until 2.5 s or later after the credential check. `ActiveModeWarden` keeps the owner as its user for the decoy session, so its
handlers of the decoy's unlock and stop return at their `userId != mCurrentUserId` check; `WifiConfigManager`, the SoftAp
configuration and the settings store still switch to the decoy. Authored in the disposable repository `.worktrees/duress-wifi`
on `WifiServiceImpl.java` as on the build tree (`packages/modules/Wifi` `a92b10758b2c`, branch `freeholdos-2026110200`, tree
clean), landed with `git apply --check` and `git am`: `1a62e118cd71` (36 insertions, 1 deletion) and `1cb2f9416c`, the blob
equal to the disposable repository after each; exported from the landed history (the sha256 equal on both sides). It applies after the Wi-Fi patches of
`privacy/compartments-profiles` and `privacy/identity-surface`, which the build tree carries. Compiled by the module build of the
APEX only; no host test.

## Fix 2026-11-22: the stored picture, the return's early match and the order of the checks (`frameworks-base/0028` to `0030`, ADR-295)

Three commits of the disposable repository `.worktrees/duress-return-hint` (branch `return-hint` from the build tree state
`f37fb2df8d95`), landed with `git apply --check` and `git am` patch by patch on `oblivios-2026110200` at `f37fb2df8d95`
(tree clean, no build running): `d51d94ab697f`, `5c229a93473a`, `e8a409514b01`; the sha256 of the three patches equal on
both sides; `git diff --shortstat f37fb2df8d95 HEAD` 5 files, 349 insertions, 24 deletions; the five touched files have the
blob of the disposable repository. Exported from the landed history with `git format-patch --start-number=28`; the 24 patches
`0008` to `0031` apply with plain `git am` on the 14 files at `7bc79c21e815` and give the blobs of `e8a409514b01` after
`0030`.

- `0028`: `AuthorizedSwitchStage` deletes, on its disk thread when it is created and before any load, every file of the store
  that is not the picture of a user of the decoy type (`storedPictureUser`, `home-<user>.png`); a picture whose user cannot be
  read is kept. The reset receiver exists only from the first use of the stage in a SystemUI process, so a removal while
  SystemUI was down left the file behind for a later decoy with the same user id.
- `0029`: `verifyPrimaryCredentialNoRouting` passes a progress callback to the owner's check; `ReturnToRealUserHelper`'s
  `ReturnHint` mints the switch back on a thread of its own at the first stage (Weaver) and then gives the early match, does
  not mint again after the full check, and on a failure after the hint burns the grants for user 0, ends the in-flight mark
  and the wallpaper hold and locks the device. `KeyguardViewMediator.maybeStartEarlyAuthorizedSwitch` redeems the grant for
  user 0 when the unlocking user is the decoy and arms the exit and the stage at the hint.
- `0030`: `DecoySessionCredential` (new, memory only) keeps the decoy credential from the decoy's match until the owner's
  match, any `setLockCredentialInternal` or the removal of Duress Unlock. `doVerifyCredentialInner` routes a typed credential
  equal to the decoy credential cached for the finger (ADR-217) straight to the decoy, and on the decoy's keyguard checks
  any credential that is not the session's decoy credential against the owner first; the decoy's own check follows when that
  fails. Gated by `oblivios_duress_fast`.

Checked: `typecheck-duress-frameworks.sh <worktree> 5bb40ab`: `files: services 3, systemui 2`, 0 errors in base and head,
`typecheck: OK`; a planted error in `KeyguardViewMediator` (`TC_PROBE=2`) and one in `ReturnToRealUserHelper` (a detached
commit) each gave `typecheck: FAILED`. JVM harnesses on the real code: `storedPictureUser` passes and four mutants fail it;
`DecoySessionCredential` passes and four of five mutants fail it (the fifth removes a null check that
`MessageDigest.isEqual` already covers). The SystemUI and services wiring is covered by the type check only.

## Landed 2026-11-22: the kept gesture handle and the stage under the status bar (`frameworks-base/0032` to `0034`, ADR-296)

Three commits of the disposable repository `.worktrees/duress-handle-statusbar` (branch `handle-statusbar`, base commit `1c2962b` =
the three touched files of `frameworks/base` `e8a409514b01`), landed with `git apply --check` and `git am` on `oblivios-2026110200`
at `e8a409514b01` (tree clean, no `soong_ui`, 39 GB free): `daec3d72ab60`, `2dbebf6c1434`, `a83ef9ed4dd2`; the sha256 of the three
patches equal on both sides before the landing; `git diff --stat e8a409514b01` 5 files, 264 insertions, 6 deletions; the five
blobs equal those of the disposable repository. Exported from the landed history with `git format-patch --start-number=32`
(sha256 equal on both sides); they differ from the disposable repository's patches only in the `From` line, the abbreviation
length of the `index` lines and the git version line, and applied with plain `git am` on the base commit they give the tree of
`handle-statusbar` (`239aafd7b11a`). All three touch only `services/core/java/com/android/server/wm/`, files that `0031` does not
touch, so the order of the package does not matter between them.

- `0032`: `AuthorizedSwitchRules`, the decisions as functions of plain values: whether the surface of a removed window is kept
  (`shouldKeep`: hold active, a `TYPE_NAVIGATION_BAR` window, default display, the outgoing user's, surface shown, view visible),
  whether a shown window ends the kept one (`isIncomingHandle`), whether a kept surface is from an earlier hold
  (`isFromEarlierHold`) and whether a window is SystemUI's stage (`isStage`: type `TYPE_STATUS_BAR_ADDITIONAL` and the title
  `SwitchStage`).
- `0033`: `AuthorizedSwitchHandle` (new) and three hooks in `WindowStateAnimator` and one in `WallpaperController`. While the hold of
  `DecoyWallpaperHold` is active, `destroySurface` does not remove the outgoing user's Taskbar surface: it replaces the window's
  input info by one with no token, moves the surface to the display's overlay layer at the window's position, and removes it in
  the transaction in which a navigation bar window of the incoming user is first shown, after `DecoyWallpaperHold.MAX_MS`, at the
  next hold or at a rotation. Log lines on debuggable builds only. `0035` and `0036` correct its position and its condition
  (section below).
- `0034`: `WindowToken.assignLayer` gives the token of the stage a relative layer of -1 against the status bar's token surface
  (`switchStageStatusBarToken`; the layer is assigned again when the stage window is added to its token), and the stage test in
  `WindowStateAnimator.prepareSurfaceLocked` uses the shared `isStage`.

Checked: a plain-JVM harness of `AuthorizedSwitchRules` (scratch directory, not committed) fails to compile before the class and
prints `rules: PASS` after it; 10 of 10 mutants are killed. `typecheck-duress-frameworks.sh <repo> 1c2962b`: `files: services 4`
after `0033` and `services 5` after `0034`, 0 errors in base and head, `typecheck: OK`; a planted error in
`AuthorizedSwitchHandle.java` and one in `WindowToken.java` (detached commits) each gave `typecheck: FAILED`. The window-manager
wiring is covered by the type check only. Built: module build `modbuild-20261122-154628.log` (`m -j6 services SystemUI`),
`MOD_EXIT_CODE:0` after 13 min; `services.jar` (sha256 `fcb10034b675`) and the dex hold the strings `kept the handle of` and
`dropped the kept handle`; the four files `services.jar` and `oat/arm64/services.{odex,vdex,art}` were pushed to `lynx`
`2026111501` (sha256 equal for 4 of 4), the phone rebooted, `boot_completed` 1, crash log empty, and `system_server` maps the new
files. Outputs in `modbuild-2026111501-a83ef9ed4dd2` next to the repositories; the rollback set is
`modbuild-2026111501-e8a409514b01`. Reviewed: own reads only; no independent review. Run on `lynx` in a first series of the owner (foundation rows
`DUR-056` to `DUR-058`): the Wi-Fi stays connected and the status bar icons of a duress unlock no longer wait for the stage, but
the kept handle was drawn at the top left of the display and a return kept nothing: `0035` and `0036` below.

## Fix 2026-11-22: the kept handle's position and its end on a return (`frameworks-base/0035` and `0036`, ADR-296)

Two more commits of the same disposable repository, landed with `git apply --check` and `git am` on `a83ef9ed4dd2` (tree clean, no
`soong_ui`): `41d009af25db`, `f14f297d88e1`; the sha256 of both patches equal on both sides; the two changed files have the blobs of
the disposable repository. Exported from the landed history with `git format-patch --start-number=35` (sha256 equal on both
sides); `0032` to `0036` applied with plain `git am` on the base commit give the tree of `handle-statusbar` (`899eab6b2972`).

- `0035`: `AuthorizedSwitchHandle.keep` reads the window's own offset from `mSurfacePosition`, not from `mLastSurfacePosition`. The
  Taskbar provides navigation insets, so its surface sits in an insets animation leash that carries the offset (SurfaceFlinger
  tree: leash, `Taskbar`, `VRI-Taskbar`) and `resetSurfacePositionForAnimationLeash` leaves `mLastSurfacePosition` at 0,0. Before
  it the log said `kept the handle ... at 0,0` and the bar was drawn at the top of the display; since it the log says `at 0,2337`
  (display 1080 by 2400).
- `0036`: `AuthorizedSwitchRules.isRecent` (new): an authorized switch began within `DecoyWallpaperHold.MAX_MS`; `keep` asks it
  instead of `DecoyWallpaperHold.isActive()`. On a return the warm owner's home draws and ends the hold (`Decoy stage released by
  the home`, +0.33 to +0.52 s after the check) 65 to 100 ms before SystemUI's unbind removes the decoy's Taskbar (+0.40 to
  +0.62 s), so a return kept nothing and had no handle for 0.07 to 0.10 s.

Checked: the `isRecent` cases of the harness fail to compile before the function and `rules: PASS` after it, 14 of 14 mutants
killed; `typecheck-duress-frameworks.sh <repo> 1c2962b`: `typecheck: OK` (`files: services 5`, 0 errors in base and head) after each
commit. Built: module build `modbuild-20261122-163141.log`, `MOD_EXIT_CODE:0` after 6 min; `services.jar` (sha256 `020ceb9eb0cd`)
holds `isRecent`; the four files were pushed to `lynx` (sha256 equal for 4 of 4), the phone rebooted, `boot_completed` 1, crash
log empty, `system_server` maps the new files. Outputs in `modbuild-2026111501-f14f297d88e1` next to the repositories; the rollback
set is `modbuild-2026111501-a83ef9ed4dd2`. Reviewed: own reads only. Device: in the log of the second series every one of the four
duress unlocks and four returns kept the handle at `0,2337`, but in the frames of the first duress unlock the handle bar is still at
the top of the display during the kept interval; the cause is not read, so ADR-296 stays `Proposed` and `DUR-057` open.

## Fix 2026-11-22: the kept handle placed by a container, the held exit without its fade (`frameworks-base/0037` and `0038`, ADR-296)

Disposable repository `.worktrees/duress-handle-statusbar` (branch `handle-statusbar`; the three SystemUI files added at
`f14f297d88e1` in a base commit of their own); the export branch `export-0037` holds the two fixes as single commits. Landed with
`git apply --check` and `git am` on `f14f297d88e1` (tree clean, no `soong_ui`, 39 GB free): `ee08be82668c`, `58b299cf759f`; the two
changed files have the blobs of the disposable repository. Exported from the landed history with `git format-patch
--start-number=37` (sha256 equal on both sides); applied with plain `git am` after the base commit they give the tree of
`handle-statusbar`.

- `0037`: the client's `BLASTBufferQueue` sets a destination frame at 0,0 on the window's buffer surface with every buffer
  (`ViewRootImpl` creates it with `updateDestinationFrame` true; with `use_client_surface` enabled on `lynx` the buffer surface is
  the client's own `VRI-Taskbar`, which `WindowState.setClientSurface` puts under the window's surface), and SurfaceFlinger takes
  a layer's offset from its destination frame and ignores its position (`RequestedLayerState::getTransform`). The position that
  `0035` set on the kept surface was therefore never drawn. `AuthorizedSwitchHandle.keep` now builds a container layer in the
  overlay (`DisplayContent.makeOverlay`, named `AuthorizedSwitchHandle`), positions it at the window's place and reparents the
  kept surface into it; `drop` removes both. The container is built before the input info is replaced.
- `0038`: the held exit of `KeyguardViewMediator` (an authorized switch with no app behind the keyguard) faded the shade root for
  250 ms after its 500 ms hold, then hid the keyguard. The home status bar shows its icons only once the keyguard is hidden
  (`StatusBarVisibilityInteractor.shouldHomeStatusBarBeVisible`: `!isKeyguardVisible` in the non-scene path), so a warm duress
  unlock showed them 0.27 s late (`DUR-058`). The fade is removed and the keyguard is hidden at the end of the hold, 20 to 25 ms
  before the bouncer to gone transition reports its end, as the ordinary exit hides before it. The fade covered a scrim that
  stood still at the end of the hold on 2026-11-15, the draw held by the colour overlays registered again at a switch (ADR-293).

Checked: `typecheck-duress-frameworks.sh <repo> 085ce47` on both fixes: `files: services 1, systemui 2 java and 1 kotlin`, 0 errors
in base and head, `typecheck: OK`; a planted `int probe = "x";` in `AuthorizedSwitchHandle.java` and `TC_PROBE=2` in
`KeyguardViewMediator.java` each gave `typecheck: FAILED`. No JVM test: both changes act on surfaces and on the timing of the
keyguard's hide; the evidence is the frames of a series (`DUR-057`, `DUR-058`, `DUR-047`). Reviewed: own reads only.

## Fix 2026-11-22: a failed switch fails closed, and three switch defects (`frameworks-base/0039` to `0042`, ADR-300, ADR-301)

Disposable repository `.worktrees/duress-fail-closed`, branch `land`: the eight touched files of `58b299cf759f` in three base commits
(`8252c0c`, `7a66756`, `cb5f9a7`, blobs equal to the build tree), then the four fixes. Landed with `git am` on `58b299cf759f` (tree
clean, no `soong_ui`, 39 GB free): `6e711c75ccc5`, `c44edce75068`, `c79f774acaee`, `64d5500760c3`; the eight files have the blobs of
the disposable repository. Exported from the landed history with `git format-patch --start-number=39` (sha256 equal on both sides).

- `0039` (ADR-300): a decoy switch whose credential already answered `OK` locks the device again when it does not happen:
  `DecoyProfileHelper.performDecoySwitch` when `switchToUserSilently` fails (with or without the early hint),
  `UserController.failAuthorizedSwitchClosed` when the started user cannot start, `ActivityTaskManagerService.expireHeldKeyguardGoingAway`
  when the hold of the going-away runs out (2 s), and `KeyguardViewMediator.endAuthorizedSwitchExitForLock` clears the marks of an
  authorized exit at a lock request.
- `0040` (ADR-301, `DUR-056`): `WifiRepositoryImpl` uses the per-user tracker of `multiuser_wifi_picker_tracker_support` only in
  headless system user mode. The per-user tracker is created again at every value of `selectedUserInfo` (twice per switch) and
  reports `isDefault` false until its own default-network callback, which hid the Wi-Fi icon after the exit of a cold switch.
- `0041` (ADR-301, `DUR-057`): `RegionSamplingHelper` (the shared Shell library `WindowManager-Shell-shared`, built into SystemUI and
  Launcher3) unregisters and waits for the next draw instead of sampling without a stop layer, a sample that includes the sampled
  view itself. Assumed, not proven, to be the light sample behind the grey handle; the device run of this build decides.
- `0042` (ADR-301, `DUR-058`): `UserTrackerImpl` waits on its binder thread, before `onBeforeUserSwitching` and `onUserSwitching`,
  while the keyguard's pad flight runs, at most 100 ms; `AuthorizedSwitchExit.setPadFlight` follows `mHideAnimationRunning` of
  `KeyguardViewMediator` and is cleared at `handleShow` and by `endAuthorizedSwitchExitForLock`. Work that reaches SystemUI by
  broadcast is not held.

Checked: `typecheck-duress-frameworks.sh <repo> cb5f9a7` (extended to the shared Shell library): `files: services 3, systemui 2 java
and 2 kotlin, shell-shared 1`, 0 errors in base and head, `typecheck: OK`; planted errors `TC_PROBE=4` (`RegionSamplingHelper`), `5`
(`UserTrackerImpl.kt`) and `2` (`KeyguardViewMediator`) each `typecheck: FAILED`. The fail-closed paths of `0039` need a switch that
fails, which no device step provokes: source and type-check only. Not run: the upstream tests `RegionSamplingHelperTest` and the
tests of `WifiRepositoryImpl`, which may expect the old behaviour. Reviewed: own reads only. The module build needs
`Launcher3QuickStep` beside `services` and `SystemUI`.
Built: module build `modbuild-20261122-173948.log`, `MOD_EXIT_CODE:0` after 13 min; the dex of `services.jar` (sha256
`c8bbdfbd71b3`) holds `AuthorizedSwitchHandle.keep`, that of `SystemUI.apk` (sha256 `302b2ed7ac2e`) no longer holds `held exit
canceled during the fade`; the seven files were pushed to `lynx` (sha256 equal for 7 of 7), the phone rebooted, `boot_completed` 1,
crash log empty. Outputs in `modbuild-2026111501-58b299cf759f` next to the repositories. Device (series 7 of 2026-11-22, foundation
rows `DUR-057` to `DUR-059` and ADR-298): the handle stays at the bottom of the display through every switch, but the incoming
Taskbar turns it grey for about 0.1 s in three of seven switches (its colour sampling, not this package); the status bar icons come
with the ordinary unlock's in the warm duress unlocks and the returns.

## Fix 2026-11-23: `0041` reverted, the hold of `0042` narrowed (`frameworks-base/0043` and `0044`, ADR-302)

The module build of `0039` to `0042` (`modbuild-20261122-224944.log`, `services`, `SystemUI` and `Launcher3QuickStep`, ten files
pushed to `lynx`, sha256 equal) ran on 2026-11-23 (series 12, foundation rows `DUR-056` to `DUR-058` and `DUR-060`): `0039` and `0040`
held; the handle still turned grey in the cold duress unlock, so the assumption of `0041` is refuted; `0042` held
`onBeforeUserSwitching` to its cap in every switch, which moved the window manager's switch of a return to the end of the pad flight,
and in one return of five the going-away came first and the exit waited 5 s for the sync timeout.

Disposable repository `.worktrees/duress-fail-closed`, branch `land`, two commits on `df24121`: `73c7b38` (`git revert` of `0041`, so
`RegionSamplingHelper.java` has the blob of the base commit `7a66756` again) and `f137b92` (`UserTrackerImpl.kt`). Landed with
`git am` on `64d5500760c3` (tree clean, no `soong_ui`, 39 GB free): `e268f6ac236b`, `16e2102e12f0`; both files have the blobs of the
disposable repository. Exported with `git format-patch --start-number=43` (sha256 equal on both sides).

- `0043` (ADR-302, `DUR-057`): `RegionSamplingHelper` as upstream again, in SystemUI and in Launcher3.
- `0044` (ADR-302, `DUR-058`, `DUR-060`): `UserTrackerImpl` waits for the pad flight only before `onUserSwitching`.
  `UserController.startUserInternal` posts `continueStartUserInternal`, which starts the window manager's switch transition
  (`startUserSwitchTransition`), only after the replies to `onBeforeUserSwitching`, and posts `REPORT_USER_SWITCH_MSG`
  (`dispatchUserSwitch`, which calls `onUserSwitching`) from it; the main-thread work that delayed the end of the flight comes with
  `onUserSwitching`.

Checked: `typecheck-duress-frameworks.sh <repo> df24121`: `files: services 0, systemui 0 java and 1 kotlin, shell-shared 1`, 0 errors
in base and head, `typecheck: OK`; `TC_PROBE=5` (`UserTrackerImpl.kt`) gave `typecheck: FAILED`. The module build needs `SystemUI`
alone; the launcher on the phone goes back to the image's (`Launcher3QuickStep.apk` `3a298289…`), which has the upstream helper.

## Landed 2026-11-25: the forensic round of Duress Unlock (`frameworks-base/0045` to `0051`, `packages-modules-wifi/0003`, `packages-services-telecomm/0001`, ADR-304, ADR-309, ADR-310)

The fixes of the forensic round of 2026-11-23 (foundation `docs/reviews/2026-11-duress-forensic-review.md`) were written in
disposable repositories (`.worktrees/duress-adr304`, `duress-adr309-wifi`, `duress-adr309-telecom`), landed with `git am` on the
emulator tree of ADR-305, built into the emulator image `emu64x` `2026112300` (`frameworks/base` `649771626818`) and run there.
On 2026-11-25 the same nine patches were landed on the build server in one command: trees clean, no `soong_ui`, 39 GB free,
`git apply --check` of the first patch of each repository, heads `16e2102e12f0` (`frameworks/base`), `1cb2f9416cf6`
(`packages/modules/Wifi`) and `21585d350141` (`packages/services/Telecomm`), equal to the base of the emulator commits. The
Telecomm repository was on a detached head; the branch `oblivios-2026110200` was created there before the landing. The authors
and subjects of the emulator commits behind `0047` to `0051`, `packages-modules-wifi/0003` and `packages-services-telecomm/0001`
were rewritten in the patch files (author, the `oblivios:` prefix, row ids); the diffs are equal by `git patch-id --stable`.
The tree of every repository on the build server equals the emulator tree after the fixes (`frameworks/base` `11e47098f015`,
`packages/modules/Wifi` `df1c3044fead`, `packages/services/Telecomm` `3586a6811f21`). Exported from the landed history with
`git format-patch` (sha256 equal on both sides).

| Patch | Build server commit | Work (foundation rows) |
| --- | --- | --- |
| `frameworks-base/0045` | `e3e0f99f1ef9` | ADR-304: a decoy match undoes the owner's software failure state (P1), a duplicate wrong guess takes the decoy route (P2), a switch during a switch fails closed (P3), a cleared finger link keeps a tombstone (P4), the verification lines name no user (P6), the decoy check runs without the return route (P7) (`DUR-028`, `DUR-068`, `DUR-089` to `DUR-092`) |
| `0046` | `7bf6ed021e72` | ADR-309: no foreground-user event and no screen-off for a switch to or from a decoy-type user; a refused duress finger reports a failed touch (`DUR-097`, `DUR-098`, `DUR-104`) |
| `0047` | `c324b16b0a13` | the fingerprint operation starts again after a refused duress finger (`DUR-104`) |
| `0048` | `050bcad0016d` | the software rate limiter writes its counter at every success (`DUR-089`) |
| `0049` | `0913799473c7` | fewer persisted traces of a switch: battery history uids, usage events, exit and start records, a settle window, stores written only when their bytes change, the zen etag without the user (`DUR-099`, `DUR-105` to `DUR-110`, `DUR-114`); creates `BatteryStatsHiddenUsers`, `UnchangedWrite` and their tests |
| `0050` | `e89fc0d5d63e` | the decoy that a refused route left started is stopped (`DUR-091`) |
| `0051` | `4097b1b9040d` | the switch stage draws a bitmap copy of its own (`DUR-115`) |
| `packages-modules-wifi/0003` | `fa28b4dd6d64` | the Wi-Fi config store is not rewritten with the bytes it holds (`DUR-111`) |
| `packages-services-telecomm/0001` | `e818fc57cbbc` | the phone account registrar is not rewritten with the bytes it holds (`DUR-112`) |

Checked on 2026-11-24 and 2026-11-25: JVM tests `BatteryStatsHiddenUsersTest` (7 cases, 8 mutants fail it) and `UnchangedWriteTest`
(11 cases, 7 mutants fail it); the rate limiter cases in a stub harness (8 cases, the new case fails on the old code); the
type-check of the series ends `typecheck: OK` and, with `TC_PROBE_ALL=1`, `typecheck: FAILED`. The Wi-Fi and Telecom files have no
host type-check: the module builds of the two APEXes on the emulator tree were their first compile. Not done: no module build on
the build server, no image, no run on `lynx` (`DUR-090` and `DUR-093` need `lynx` or a `user` build), no independent review. The
fixes of `DUR-116` and `DUR-119` (ADR-312) are not in this series.

## Fix 2026-11-16: D10, the routing failure marker is cleared at the next real unlock (`frameworks-base/0031`, exported as `0008`, then `0028`)

ADR-239 of the foundation repository; finding D10 in `docs/reviews/2026-11-duress-unlock-code-review.md`. The owner chose
\"clear at the next real unlock\" on 2026-11-16. `DecoyRoutingFailureMarker.clear` (new) removes the key; `LockSettingsService`
calls it where the real owner's credential just matched for user 0 on the primary domain, after
`decoyFingerHelper.onOwnerSyntheticPasswordUnlocked`. The patch applies after the exported `0002` (it needs the
`REASON_FINGER_ROUTE_FAILED` marker and the finger helper call) and was authored in a scratch repository on the two files as they
are on the build server branch tip (`frameworks/base` `7bc79c21e815`, tree clean). Checked: a plain-JVM harness with stubs of
`LockSettingsStorage`, `UserHandle` and `Slog` fails to compile before the change and passes after it; two mutants (wrong user id,
no removal) are killed; `typecheck-duress-frameworks.sh`: `typecheck: OK` (0 errors in base and head). The call site in
`LockSettingsService` is covered by the type check only. Landed on 2026-12-12, not run on a device. A finger unlock of the owner does not
clear it (it is not a credential check); the first unlock after a boot always is one. Renumbered `0028` on 2026-11-22 and moved
onto the landed range, then `0031` the same day after `0028` to `0030` landed: the same ten lines, its call now stands before
the clear of `DecoySessionCredential` in `LockSettingsService`; it applies with plain `git am` after `0030`.

## Fix 2026-11-15, read of all Duress Unlock code: D1 to D9 (`frameworks-base/0050` to `0054`, `packages-apps-settings/0005`)

ADR-233 of the foundation repository; findings and evidence in foundation `docs/reviews/2026-11-duress-unlock-code-review.md`
(ids D1 to D9). Six commits of two disposable repositories (`.worktrees/duress-ram-timing`, branch `duress-v4` from `8cf59de6`:
`0f8264db`, `5bcab0bf`, `41e536c0`, `2d6947af`, `51a8932d`; `.worktrees/duress-settings`, branch `duress-settings-v1`: `51a1ac3`),
landed on the build tree with `git am` (frameworks/base branch `oblivios-2026110200` from `e6ef77cba8cd`: `7477bc952ea4`,
`1844964e5604`, `6a0f670e4fe6`, `ff3aa1d987dd`, `7bc79c21e815`; Settings branch `oblivios-2026110200` from `20aaf50818e`:
`69945953b93`; both trees clean afterwards, no build running) and exported from the landed history with `git format-patch`
(`--start-number=50` and `--start-number=5`). Not built, not module-built, not run on a device.

- `0050` (D1, D4): `DecoyProfileHelper#onKeyguardLockedStateChanged` returns unless the current user is user 0, so the warm start, the
  three lock-time mirrors and the read of the launcher look run only in the owner's session (they wrote the owner's values over the
  decoy's live ones while the decoy was on screen and called the frozen launcher of user 0); `awaitDecoyUnlocked` sleeps 20 ms
  when its latch has fired and the user is still not unlocking, instead of spinning to the deadline.
- `0051` (D7): `DecoyFingerHelper` zeroizes the key of `deriveDecoyFingerKey()` in `set` and in the restore, and a generation counter
  (advanced by every `setCache` and `clearState`) makes a restore that read the link before a change drop its result.
- `0052` (D5, D6): `AuthorizedSwitchStage#show` catches a failure of `registerReceiver` (the fallback timer then removes the window
  and SystemUI does not end on the main thread); `preload` decodes the wallpaper once at a time (`AtomicBoolean`).
- `0053` (D2): `DuressPasswordHelper#setDuressCredentials` refuses a wipe PIN or password that unlocks the registered decoy
  (`unlockSyntheticPasswordWithCredential` against the decoy's protector, `IllegalArgumentException`, which
  `DuressPasswordSetupActivity` shows in its error dialog). One hardware attempt on the decoy per candidate of the decoy's own type
  (the other type is refused before the hardware); the attempts reset at the next decoy unlock. A pair that is already equal is not
  changed. `shortcut`: not a software comparison, because the decoy credential is stored only behind its protector; replace it if the
  decoy credential ever gets a software-verifiable form. A rule "the wipe wins over the decoy" in the routing was rejected: it
  would wipe the phone silently for an owner who has both equal today.
- `0054` (D8, third part): `RootWindowContainer#startHomeOnTaskDisplayArea` does not hold back a start that comes from the Home key.
- Settings `0005` (D3, D9): `DuressUnlockMainActivity` says so when Auto confirm unlock is on and the decoy PIN has another length
  than the owner's PIN (`duress_unlock_length_changed`); the owner credential is no longer in the saved instance state (it survives
  a configuration change through `onRetainNonConfigurationInstance`, after a process death the screen asks again) and the main,
  set-up and finger screens zeroize their copy in `onDestroy`, queued behind the work that uses it.

Verified: the type check of `tools/build/typecheck-duress-frameworks.sh` on the changed files of `frameworks/base` (4 services
files, 1 SystemUI file, base `8cf59de6`): no error added, "typecheck: OK". Not verified: Settings (parse check only: the syntax is
valid, symbols were not resolved, the server has no type check of Settings); no host test (the changed code uses Android types);
no build, no device (rows `DUR-048` to `DUR-051`). Not done: D8 first part (the mint that outlives a failed switch) and second part
(the silent switch queued behind a running one): both need a new method of `ActivityManagerInternal` or a coupling between
`locksettings` and `am`, which ADR-231 rejected for the module build; they need their own ADR.

## Fix 2026-11-15, second module build: the life of the stage, the zoom hand-over and the length of the exit (`frameworks-base/0046` to `0048`)

Measured on the module build of `0045` (foundation `duress-engineering-notes.md`, rows `DUR-045`, `DUR-019`): black for 0.6 s after
the stage in 3 of 5 duress unlocks; the home wallpaper is the stage picture scaled by 1.10; the exit of a switch ends after 17 ms.
Three commits of the same disposable repository, landed on the build tree with `git am` (`a040c3feae56`, `9d986535460f`,
`542a4928546a`), module-built together and pushed to the phone, not built into an image; not measured yet when this was written.
Exported with `git format-patch --start-number=46`:

- `0046` gives the stage window a window token of its own (`createWindowContext` of type `TYPE_STATUS_BAR_ADDITIONAL`). With the
  keyguard's context the stage layer was "hidden by parent or layer flag" in the layer sample in which the shade layer left,
  0.45 to 0.55 s after it was added and before the home had drawn; the gap was filled by a `transition snapshot: Display` layer
  that was black when taken after the stage had left. Cause of the layer hierarchy (child of the shade or hidden by policy) is
  not proven; the next measurement shows it.
- `0047` makes the stage follow the wallpaper zoom: `NotificationShadeDepthController#onZoomOutChanged` calls
  `AuthorizedSwitchStage.onZoomOut`, and the stage scales by `lerp(min, max, 1 - zoomOut) / min` with the window manager's own
  `config_wallpaperMinScale` and `config_wallpaperMaxScale` (`WallpaperController#zoomOutToScale`). The measured ratio home to
  stage was 1.10 (mean error 7.1 against 1.2 after scaling); the values of min and max are derived from that ratio, not read.
- `0048` holds the end of the keyguard exit of an authorized switch for 450 ms when there is no app behind it
  (`KeyguardViewMediator#handleStartKeyguardExitAnimationInner`, the "remote animation disabled" branch): the window manager's
  callback still goes out at once, `hide` and `onKeyguardExitFinished` wait, so the pad, the scrim, the blur and the zoom run
  their 0.5 s as in an ordinary unlock (logcat: "Keyguard exit without a corresponding app to show" 17 ms after the start, shade
  gone after 0.2 s). 450 ms is the ordinary exit of 447 ms (ADR-229); the ordinary unlock is not yet measured on this build.

Measured on the module build of `0046` to `0048` (5 duress unlocks, 4 returns, 4 ordinary unlocks; foundation `DUR-045`,
`DUR-019`): no black frame after the stage in duress unlocks 2 to 5 (`0046` works); the stage picture against the real home
wallpaper fits at scale 1.00 with a normalised error of 0.01 to 0.08 (`0047` works); the owner reported the unlock as much
slower and the blur as flashing. Cause of the slowness, from the logcat: the home was displayed 1.29 to 1.48 s after the
credential check (1.06 s on average before) because `onKeyguardExitFinished` carries the call that tells the window manager the
keyguard is gone (`setLockScreenShown(false)` through `updateActivityLockScreenState`), and the hold of `0048` delayed it by 450
ms, so the incoming home could not draw behind the keyguard's views. Cause of the flashing: the held hide came 37 ms before the
bouncer to gone transition finished (0.525 s from the going-away), so the scrim stayed at a random brightness (51 to 76 percent of
the final one in 4 unlocks) that jumped to full when the shade went.

- `0049` (squash of six commits, landed as `5dc70852`, `12c70e26`, `48470242`, `9bca330f`, `7de7e950`, `8cf59de6` of the
  disposable repository): the window manager is told at once that the keyguard is gone
  (`updateActivityLockScreenState(false, ...)`, flag `mAuthorizedExitWmNotified`, the one call that would follow is skipped); a
  held exit that does not finish (locked again, a new switch, a canceled exit, a canceled fade) calls
  `restoreWmKeyguardShownAfterHeldExit`, which tells the window manager that the keyguard is shown again and restores the alpha of
  the shade (an automated security review of 2026-11-15 named the desync as a fail-open risk); the views are held 500 ms from the
  going-away, until the transition has finished, then the root view of the shade fades out in 250 ms and the hide runs, so the
  scrim does not jump. The hold is a constant, not the end of the transition (`shortcut`: no `KeyguardTransitionInteractor` in
  the mediator; replace it by that signal if the constant ever hides too early or too late).

## Fix 2026-11-15: the stage of an authorized switch, the decoy's look and theme colours (`frameworks-base/0037` to `0045`)

ADR-230 and ADR-231 of the foundation repository (measurements: foundation `duress-engineering-notes.md`, "Round of 2026-11-15";
rows `DUR-019`, `DUR-036`, `DUR-038`, `DUR-043`, `DUR-044`). Module-built and pushed to the phone, not built into an image; the
rows of the last build are not run. Nine commits of `oblivios-platform/.worktrees/duress-ram-timing` (branch `duress-v3`, from
`ae91efc3`), landed on the build tree with `git am` and exported with `git format-patch --start-number=37`:

- `0037` adds `AuthorizedSwitchStage` to SystemUI and shows it from the before-switch callback of an authorized switch (first form:
  an empty window that asks for the wallpaper). Replaced by `0042` and `0044`.
- `0038` writes the owner's Launcher3 look (themed icons, icon shape, labels hidden) to the decoy through the launcher's own
  `grid_control` provider (`DecoyLauncherLook`): read at the lock on a thread of its own, written after the decoy's storage is
  unlocked and before its home starts; the window manager holds the deferred home start while that is pending (at most 1.5 s).
  Removes the lock-time launcher warm start (`0021`). System_server cannot edit the launcher's prefs file (mode 660, owner is the
  app, no DAC override), which is why the provider is used.
- `0039` reads the shape row `is_default` as a string (the provider's `MatrixCursor` holds a Boolean, which arrives as "true";
  `getInt` of it is 0, so the shape would never have been written), gates the warnings to debuggable builds, and reads the owner's
  look off the lock settings handler. `DecoySettingsMirror#launcherLookParts` has 1 JVM test, the class 17 tests, 1 mutation fails it.
- `0040` replaces the two methods that `0038` had added to `ActivityManagerInternal` by a static, `DecoyLookGate` in `services.jar`.
  `ActivityManagerInternal` is in `framework.jar`, which a module build of `services` does not replace: the phone had the new
  `services.jar` against the old `framework.jar` and the duress PIN ended system_server with `NoSuchMethodError`.
- `0041` gives the decoy the outgoing user's wallpaper colours in `ThemeOverlayController#onUserChanged` when it has none: the
  service keeps the colours from the copied `wallpaper_info.xml`, so the engine's report equals what it has and is not sent on,
  `mCurrentColors[decoy]` stays empty and the theme was built from no colours (the default blue).
- `0042` adds `DecoyWallpaperHold` (static, services.jar): while an authorized switch is under way `WallpaperController#hideWallpapers`
  does not hide the wallpaper because a window that is not an activity went off screen (the stage was counted as not drawn after
  SystemUI redrew it, and the wallpaper was hidden until the home drew, 0.2 to 0.7 s of black); it ends when an activity window
  becomes the wallpaper target.
- `0043` keeps the stage window shown while WindowManager counts it as not drawn (`WindowStateAnimator#prepareSurfaceLocked`).
- `0044` makes the stage draw the wallpaper bitmap itself (`getBitmapAsUser` with `FLAG_SYSTEM`, the engine's own call; `FLAG_LOCK`
  with `returnDefault` returned the empty default image and the first try was black), full screen, no insets, at the layer of the
  additional status bar (above the status bar, below the shade); preloaded when the keyguard is shown; kept until the home has drawn.
- `0045` signals that moment by a broadcast to the SystemUI package, received by a receiver that is not exported. A persisted
  setting (the first form of `0044`) was refused by the security review: its presence in the secure settings proves a duress
  switch. Warnings of the stage are debuggable builds only.

Open: the pad over black while the wallpaper service rebinds at the switch (0.10 to 0.16 s) is covered by the stage but not
removed; the home draws about 0.9 to 1.0 s after the credential check, behind the stage.

## Fix 2026-11-14 (round of `lynx` `2026111401`): the decoy wallpaper and the early stop at the switch back (`frameworks-base/0035`, `0036`)

Measured on `2026111401` (`DUR-038`, `DUR-035`, `DUR-036`, `DUR-039`, `DUR-040`; foundation `duress-engineering-notes.md`, "Round of
2026-11-14").

- `0035` copies the owner's wallpaper as files (`wallpaper_orig`, `wallpaper`, the lock pair, `wallpaper_info.xml` last) to the
  decoy's system directory at the lock, instead of `WallpaperManager#setStream`: the wallpaper service finishes a static set in a file
  observer that exists only for the current and the unlocked user, so the decoy kept a source image, no crop and no colours, and its
  home and lock screen were black. New class `DecoyWallpaperFiles`; 8 JVM tests pass, 4 of 4 mutations fail them. Seen on the device:
  user 12 holds a crop of 265563 bytes and a `wallpaper_info.xml` of 8127 bytes (759 before), `dumpsys wallpaper` lists `mBindSource=SET_STATIC` for both users.
- `0036` does not kill the decoy's packages at the start of the switch back (`UserController#isEarlyPackageKillEnabledForUserSwitch`
  is false when the outgoing user is the decoy): `stopPreviousUserApps` killed the decoy launcher 0.18 s into the exit and the
  stage of the animation went with it. The stop of the switch still ends the decoy about 1.6 s after the return. One test in
  `UserControllerTest`, written, not run (it needs the Android test environment).

Authored in `oblivios-platform/.worktrees/duress-ram-timing` (branch `duress-v3`, base `83b9a7a2`, the `duress-v2` head), exported with
`git format-patch --start-number 35`, landed 2026-11-14 with `git am --3way` on `f26cefc13b00` as `f83ebf636926` and `de89c21728ad`;
the `git patch-id --stable` of each landed commit equals that of its file. Type-checked with `tools/build/typecheck-duress-frameworks.sh`
(no error beyond the three of the base). Module-built (`services`, `SystemUI`, 14 min) and pushed to the phone as `services.jar`
with its `oat` files after `adb disable-verity` (owner, 2026-11-14); not part of an image yet.

## Fix 2026-11-14: the cold duress unlock at about 0.90 s (`frameworks-base/0022` to `0034`)

ADR-229 of the foundation repository (design: `docs/superpowers/specs/2026-11-12-duress-unlock-timing-design.md`, plan:
`docs/superpowers/plans/2026-11-12-duress-unlock-timing.md`). The cold unlock was five serial waits (measured on `lynx` `2026111201`);
the thirteen commits remove them and the differences a second person could see at the switch.

- `0022` copies `ui_night_mode` and the dark-theme times (the display configuration changed at the switch); `0024` copies the
  volumes, refresh rate, theme setting and lock-screen and status-bar values by an allowlist; `0025` copies the owner's wallpaper
  at the lock, on the handler; `0031` copies the owner's Auto confirm unlock when both PINs have the same known length.
- `0023` binds the decoy's `KeyChain` on its own thread (the bind blocked the shared SystemUI thread for 1.4 s).
- `0026` starts the decoy's home after the keyguard has gone away and holds the going-away until the window manager has applied
  the user change; `0027` requests the exit as soon as the switch is released and keeps the ordinary unlock animation; `0028`
  does not wait for the decoy's unlock to end and starts its home 150 ms after the going-away; `0029` adds the global setting
  `oblivios_duress_fast` (0 turns 0026 to 0028 off without a build); `0030` posts the deferred home start only when one waits.
- `0032` keeps the notification stack hidden at the end of the bouncer-to-gone transition during an authorized switch
  (the cause of the card that showed for a few frames and stuck: the transition ended before the held exit started).
- `0033` and `0034` are stage logs for the timing rows (`Exit held`, `Exit released after N ms`, `Home start deferred`), on
  debuggable builds only.

Authored in `oblivios-platform/.worktrees/duress-ram-timing` (branch `duress-v2`, base `291321d9`), exported with
`git format-patch --start-number 22`, checked on the build server with `git apply --cached` onto a temporary index (all thirteen
apply), landed 2026-11-14 with `git am` on `291321d970d3` (tree clean, no build running); head `f26cefc13b00`; the
`git patch-id --stable` of each landed commit equals that of its file. Type-checked with `tools/build/typecheck-duress-frameworks.sh`
(Java and Kotlin against the jars of the previous build, a control on the base, planted errors found), 16 JVM tests of
`DecoySettingsMirror` pass, a mutation of the Auto confirm rule fails one. Built into `lynx` `2026111401`; SystemUI tests and the
module build are the first compile of the tests. What the device has to show: `DUR-019`, `DUR-035`, `DUR-036`, `DUR-038` to `DUR-040`.

## Spike 2026-11-12: the decoy launcher process while the decoy is locked (`frameworks-base/0021`, throwaway)

Design B of `docs/superpowers/specs/2026-11-12-duress-unlock-timing-design.md` in the foundation repository. The owner did not
accept the resident decoy key of `0017` (withdrawn, ADR-228). The spike series is `0018`, `0019`, `0020` and `0021`
(checked with `git am` onto the file of `026043e8`: the result is identical to the spike branch `duress-spike` in the scratch
repository, commits `dbd7105a`, `3d4eb67c`, `1dae54ec`, `e9ccee49`). `0021` requests the decoy's Launcher3 process through
`ActivityManagerInternal.startProcess` when the keyguard locks, with the decoy's CE key still evicted; it logs under `SpikeWarm`.
Verified in the source: the signature of `startProcess` (9 arguments), `IPackageManager.getApplicationInfo(String, long, int)`,
`AppGlobals.getPackageManager`, and that `ProcessList.startProcessLocked` has no locked-user check before the process
is requested. Landed 2026-11-12 with `git am -C1` on the build tree (`6cf16c743972`, `6b0fdd75fc8d`, `565288fd2c7b`,
`291321d970d3`, tree clean first, sha256 of the three touched files equal to the scratch repository), type-checked against the jars of
the previous build (0 errors, with a control of 1 error), compiled into `lynx` `2026111201` (build 16:13, markers `SpikeWarm` and
`DecoySettingsMirror` in `services.jar`), not signed, not flashed, not run. What the device has to show: the process exists after the lock
(`ps -A | grep u12_`), it is alive 30 s later, no `FATAL EXCEPTION` of `com.android.launcher3` for user 12 in `logcat`, the
decoy launcher's `Displayed` line after a duress credential is short, and the stage times of `DUR-019`.

## Fix 2026-11-12: the screen settings of the owner for the decoy (`frameworks-base/0018` to `0020`; `0017` withdrawn)

Measured on `lynx` `2026111101` (`DUR-019`, `docs/superpowers/specs/2026-11-12-duress-unlock-timing-design.md` in the
foundation repository): the duress unlock took 2.57 to 2.96 s after an owner unlock (3 s of black screen) against 0.79 s for the
ordinary one. vold evicts the decoy's CE key 0.2 s after every owner unlock because `0015` stops the decoy with
`stopUserWithCallback`, so the lock-time start stays `RUNNING_LOCKED` and the launcher starts after the duress credential.

- `0017` (withdrawn): `maybeStopUnusedWarmDecoy` would have stopped with `stopUserWithDelayedLocking` (verified in
  `ActivityManagerService.java:17424`), keeping the decoy's CE key resident so that the next warm start unlocks at once. The owner
  declined an open decoy storage while the device is locked (ADR-228); the file is removed, commit `89f0160` of this repository
  holds it. The spike `0021` takes its place.
- `0018`: `DecoySettingsMirror` (JVM-testable, `DecoySettingsMirrorTest`) copies the owner's brightness, screen timeout, rotation
  and lock-screen settings to the decoy; the owner's values are only read.
- `0019`: two findings of the automated security review of `0017` and `0018`. The quick-settings tile list holds
  `custom(package/service)` entries that name the owner's apps, so only built-in tiles are copied (a decoy must not learn the
  owner's apps); and the copy moved from before `switchToUserSilently` to the moment the keyguard locks (after the decoy is
  started), so it adds nothing to the duress unlock time. Residual gap: brightness changed from the lock screen's quick settings
  after the lock is not copied (measured in `DUR-037`).
- `0020`: a third review finding: a prefix check on `custom(` lets tile entries through by spelling (leading space, capitals,
  `intent(` forms, component names). The tile list is filtered by an allowlist: trimmed entries that are plain lower-case names.
  10 mirror tests, with the 24 existing decoy finger tests 34 of 34 pass on the JVM; mutations of the mirror (a key removed from
  the list, a write to the owner, a swallowed exception, a null written, the allowlist widened, the trim removed) were each
  killed by a test. The wiring in `DecoyProfileHelper` is not compiled and not run.

Authored in `oblivios-platform/.worktrees/duress-ram-timing` (branch `duress-timing`, `edad7c44`, `1b326ccf`, `112d9572`, `c7208946`), exported with
`git format-patch`, checked with `git am` onto the file of `026043e8` (result identical to the worktree file). `0018` to `0020`
were landed with `0021` (see the spike section); `0017` was never landed.

## Fix 2026-11-11: the API listing after the rename (`frameworks-base/0016`)

The first build after the rename (`lynx` `2026111101`, started 14:49) ran 2 h 18 min and stopped at 99 % with one failed target,
`check_current_api` of `system-api-stubs-docs-non-updatable`: the rename of `USER_TYPE_FULL_FREEHOLDOS_DECOY` to
`USER_TYPE_FULL_OBLIVIOS_DECOY` moves the constant behind `USER_TYPE_FULL_GUEST` in the generated listing, and
`core/api/system-current.txt` still had the old order (the only occurrence in any API file). `0016` swaps the two lines, no code
change. Authored in a scratch repository from the server's file, landed 2026-11-11 with `git am -C1` on `02bd4ccabea5` as
`a9cbbaac5325` (tree clean, no build running); the `git patch-id --stable` of the landed commit equals that of the file. The build was
started again at 17:11 and continues incrementally. Other renamed names that sort differently in a generated list are not
searched for; the build shows them.

## Fix 2026-11-05, exported 2026-11-11: choosing the finger and the owner check (`frameworks-base/0012`, `frameworks-base/0013`)

Two commits of the build tree that were built into `lynx` `2026110502` and never exported (found 2026-11-11 while landing the two
patches below, which had taken these numbers). Exported from the branch `oblivios-2026110200` as `ef65610d1f1b` (`0012`, choosing the
duress finger works for every biometric id: `DecoyFingerPolicy.isUsableFingerId`, a copy of the owner credential in
`DecoyFingerHelper.set`; row `DUR-027`) and `afc9ac07440e` (`0013`, the decoy administration accepts only the owner's own credential:
`LockSettingsService.isOwnerCredential`; the "DUR-032" of its message is the proof row of that time, since reassigned). Their
commit subjects on the branch still read `freeholdos:`; the files carry `oblivios:`, and no other text differs (the mapping of the
rename on the subject only). Proof that the files are the branch: on a temporary index of the server at `8b4fad9bb49b` (the head
before the two patches below) both applied in reverse and then forward again, and the tree equals `8b4fad9bb49b` again. Not
compiled by this export, and not run on a device beyond the build of `2026110502`.

## Fix 2026-11-10: decoy memory while locked and the FallbackHome route (`frameworks-base/0014`, `frameworks-base/0015`)

Numbered `0012` and `0013` until 2026-11-11, when the two patches above were found missing from the package and took those numbers
(the files were renamed and their `[PATCH 12/13]` marks reset; the commits on the branch are unchanged).

Owner requirement (2026-11-10): the decoy may not hold much memory, and the duress unlock must take as long as an
ordinary one. Measured on `lynx` `2026110502` the same day (logcat and `dumpsys meminfo`, charging, battery 3-4%, so
diagnostic and not a `DUR-019` result): with the device locked the decoy ran 38 processes, 2.0 GB PSS; about 30 of them
came from its `BOOT_COMPLETED`, one every 0.45 s for 14 s after the lock.

- `frameworks-base/0014`: `UserController.finishUserUnlockedCompleted` holds `BOOT_COMPLETED` back for a decoy-type user
  that is neither current nor the switch target (`UserState.bootCompletedDeferred`); `finishUserSwitch` sends it once the
  decoy is in the foreground and its home screen went idle. A stop discards the mark with its `UserState`.
- `frameworks-base/0015`: `DecoyProfileHelper` stops the warm decoy whenever the keyguard reports unlocked in the owner's
  own session with no switch pending (`getCurrentAndTargetUserIds`), so a finger unlock no longer leaves it running; and
  `awaitDecoyUnlocked` starts the decoy in the background and waits (bounded, 5 s) until it is unlocked before the
  switch, before OK for a typed credential and on the handler for the finger. Without it a switch to a decoy that is not
  yet unlocked resolves Settings' `FallbackHome` and unlocks the decoy only when that placeholder goes idle.
- Base: the public GrapheneOS `platform_frameworks_base` tag `2026110200` (`ad133394d443`) with the 83 tracked
  `frameworks-base` patches of all packages applied in author-date order with `git am -C1`, as `rebase-branches.sh`
  does; the build server was not reachable (no VPN) when the files were authored, so they were not compared with the live branch
  then; on 2026-11-11 they applied to its `oblivios-2026110200` without change (see the landing below). Authored in `.worktrees/duress-ram-timing`; the exported series re-applied from the tag gives
  the authored tree (`d2169c091944`).
- Landed 2026-11-11 on the build server, branch `oblivios-2026110200` of `<build-root>/platform-primary/frameworks/base`
  (tree clean, no build running, `git apply --check` clean first, then `git am -C1`): `0014` as `788c1f1fdd6c` and `0015` as
  `02bd4ccabea5` on top of `8b4fad9bb49b`; the `git patch-id --stable` of both landed commits equals that of the files in
  `patches/frameworks-base/`, so the files and the live branch agree. Not compiled (a parse-only pass over the three files reports no
  error; it is not a type-check), no unit test (no `UserControllerTest` case reaches `BOOT_COMPLETED`), not run on a device. Checks on the
  device: `Deferring BOOT_COMPLETED of background user` in logcat and the decoy's process count and PSS while locked;
  no `FallbackHome` in a duress unlock; `am get-started-user-state` of the decoy after a finger unlock.

## Fix 2026-11-04: review of the finger work (`frameworks-base/0009`, `frameworks-base/0010`)

Found by the independent review of `docs/reviews/2026-11-unreviewed-code-review.md` (B18) and by the automated review of the commit.

- `frameworks-base/0009` (`9a05f2351c7a`): `DecoyFingerHelper.onOwnerSyntheticPasswordUnlocked` runs inside the real owner's credential check
  and now catches a `RuntimeException`, leaves the cache empty and logs, so a failure of the storage read or the key derivation can never fail
  the owner's own unlock.
- `frameworks-base/0010` (`176cd70ae139`): `AuthenticationClient` no longer calls `resetLockoutTimeBound` for a match routed to the decoy.
- `frameworks-base/0011` (review finding B8, landed 2026-11-05 on branch `freeholdos-2026110200` as `eab40ba20392`, on top of the rebased series; not on the old branch): removing the linked finger ends the link. `FingerprintUtils.removeBiometricForUser` (the one place `RemovalClient` and the enumerate clean-up pass through) calls the new `LockSettingsInternal.onFingerprintRemoved`, which deletes the link and the cached credential when the removed finger is the linked one of the real user (`DecoyFingerPolicy.shouldClearOnRemoval`, pure); a failure never fails the removal. Authored test first in a disposable repository: four new `DecoyFingerPolicyTest` cases failed to compile before the change, 24 of 24 tests pass after, nine mutants of the rule all killed. Landed with `git am` in a work tree of the branch (no build running); `git diff --stat` of the commit shows the six files of the patch only. Not compiled with the framework: `services` is built by the next module or image build. Not run on a device: `DUR-031`.
- Landed 2026-11-04 on `ce630046aa54`, branch `freeholdos-2026100600`, tree clean, no build running, authored in a disposable repository
  from the touched files; the blobs of `DecoyFingerHelper.java` and `AuthenticationClient.java` equal the disposable repository's. Not
  compiled, not module-built. Not done from the same review: B8 (the link is not cleared when the enrolled finger is removed; needs a hook
  in `FingerprintService`), B19 to B23 (design questions).

## Feature 2026-11-04: one enrolled finger opens the decoy (`frameworks-base/0008`, `packages-apps-settings/0004`)

The owner asked for a second way into the decoy: a finger of the other hand, chosen in Settings, in place of
the decoy PIN. Design: the internal record "duress unlock finger design" (not published); plan: the internal
record "duress unlock finger" (not published).

- `frameworks-base/0008`: `AuthenticationClient.onAuthenticated` asks `LockSettingsInternal.routeDecoyFinger`
  about every fingerprint match before any token reaches the keystore. `DecoyFingerPolicy` (pure, JVM tests,
  16 mutations killed together with the codec) decides: not the duress finger is the ordinary path; the duress
  finger at the keyguard with a registered decoy, a cached credential and biometrics allowed routes; the
  duress finger anywhere else (a `BiometricPrompt`) or without those is refused as an unrecognised finger and
  never opens the real session. A routed match skips `addAuthToken` and reaches the keyguard as a success for
  `UserHandle.USER_NULL`, which `KeyguardUpdateMonitor.handleFingerprintAuthenticated` ignores, so the real
  lock screen is neither dismissed nor trusted `[verified-in-source]`. `DecoyFingerHelper` stores the finger's
  biometric id and the decoy credential wrapped (`SyntheticPasswordCrypto`) under a key derived from the real
  user's synthetic password (`SyntheticPassword.deriveDecoyFingerKey`), and keeps the unwrapped credential in
  system_server memory from the real credential's verification until reboot. `DecoyProfileHelper` shares the
  mint and switch with the typed credential (`mintAndSwitch`) and gains `routeToDecoyWithCredential`; the mint
  stays in that class. `setDecoyProfile` for another user and `clearDecoyProfile` clear the link.
  `ILockSettings` gains `setDecoyFinger`, `clearDecoyFinger`, `getDecoyFingerId`, appended last, write
  permission.
- Rejected: an escrow token for the decoy (`activateEscrowTokens` calls `destroyEscrowData` for an unmanaged
  user at its first credential verification) and a keystore-bound credential (using the key needs the real
  user's hardware token in the keystore).
- `packages-apps-settings/0004`: `DuressUnlockFingerFlow` (pure rules, 10 JUnit tests, 10 mutations killed),
  `DuressUnlockFingerOps`, `DuressUnlockFingerActivity` (the chooser: enrolled fingers, then the second
  PIN or password), the Choose and Remove entries on the main screen, the relink after Change in
  `DuressUnlockSetupActivity`, strings in `strings_freeholdos.xml`, the manifest entry.
- Base: `frameworks/base` `freeholdos-2026100600` at `a32e09ce65a6`; `packages/apps/Settings`
  `freeholdos-2026100600` at `1fc2d361130a`. Authored in disposable local worktrees seeded from the build
  server (file checksums equal on both sides); the exported patches re-apply with `git am` onto the seeded
  base and give the tree the worktree has.
- Landed on the build server 2026-11-04: `git am` on `freeholdos-2026100600`, `frameworks/base` commit
  `ce630046aa54`, `packages/apps/Settings` commit `f9920122fdf`, both trees clean afterwards, every touched file's
  sha256 equal to the worktree. Compiled: no (the services module and Settings have no host-side type-check
  here; the files parse and the pure classes run on the JVM). Run on a device: no (rows `DUR-020` onward).

## Fix 2026-11-03: no user switching on a locked device (`frameworks-base/0007`)

Decision of the owner (2026-11-03, after `GRB-017` failed on `lynx` `2026110203`): a locked screen never
offers a user switch, with or without a decoy. Cause `[measured]`: after a grab lock the owner switched
from the lock screen to a second user without a secure lock screen; the log shows
`sendContinueUserSwitchLU-0-to-13` at 15:59:11 and `init: auto_reboot: on_device_unlocked: stopped timer`
at 15:59:12, so the 60 second restart of the grab lock never came. The earlier rule
(`frameworks-base/0002`) hid the switcher on a locked device only when a decoy existed, on purpose, so a
device without one stayed as stock.

- `frameworks-base/0007`: `UserManagerService.isUserSwitcherEnabled` returns false while the keyguard
  shows, whatever users exist; the helper `hasDecoyUser()` that only served the old condition is removed.
  The six surfaces of ADR-067 route through this method `[assumption]`: they were not audited again, the
  device run of `GRB-017` is the check.
- The method stays display-only: `UserController.switchUser` does not consult it, so a caller that may
  switch users still can. Enforcement at `switchUser` is not built; add it if a locked-screen path that
  skips this method is found.
- Tests in `UserManagerServiceTest`: a locked device without a decoy now gives false (it gave true), and
  an unlocked one without a decoy gives the real value. Host-side only a build runs them.
- Base: `frameworks/base` `freeholdos-2026100600` at `dac38e875e45`. Authored in a disposable local
  repository seeded from the build server (both files' sha256 equal to the tree before the edit); the
  patch applies with `git am` to that baseline and gives the identical diff.
- Landed on the build server 2026-11-03: `git am` on `freeholdos-2026100600`, commit `10000dab31e8` on top of
  `dac38e875e45`, tree clean afterwards, both files' sha256 equal to the disposable repository. Compiled:
  no (the first module build is the check). Run on a device: no (`GRB-017` re-run, then the lock-screen
  surfaces by eye).

## Feature 2026-11-02: a password as the second credential (`packages-apps-settings/0003`)

The owner asked for a password as the Duress Unlock second credential (ADR-145 had made it PIN-only
"until a password is built"). The second credential has the type of the screen lock: a PIN under a PIN
lock, a password under a password lock. Reason `[verified-in-source]`: `SyntheticPasswordManager.java`
(`Credential type mismatch`, around line 1729) rejects a typed credential whose type differs from the
stored one, and the keyguard types the lock's own type. `frameworks/base` needs no change: the routing
(`DecoyProfileHelper.maybeRouteToDecoy`) and the wipe check (`DuressPasswordHelper.isDuressCredential`)
already handle both types.

- `packages-apps-settings/0003`: the main and set-up screens follow the type of the owner credential
  (input type, wording through one `%1$s` noun, `createPassword` or `createPin`, "Passwords don't match");
  the Auto confirm unlock length rule applies to a PIN only. When the lock type changes after the
  set-up the old decoy never matches, so the main screen says so and Change types the current value as
  the type the decoy still has (`getCredentialTypeForUser`).
- Real branch: `packages/apps/Settings` `freeholdos-2026100600`, commit `dcb63695a6f` on top of
  `363826216c8`. Authored in a disposable local repository seeded from the build server and landed
  with `git am`.
- Compiled: no. Settings has no host-side type-check here; the first module build is the check.
  Run on a device: no (rows `DUR-014` to `DUR-018` of the validation matrix).

## Correction 2026-10-15: `system-current.txt` sort order after the FreeholdOS rename (`frameworks-base/0006`)

The rename of `USER_TYPE_FULL_SOVEREIGNOS_DECOY` to `USER_TYPE_FULL_FREEHOLDOS_DECOY` (ADR-170) left the line where
the old name sorted (after `..._SECONDARY`), so `check_current_api` failed at 96% of the first `lynx` build of the
renamed tree (`2026101407`, the only failed step of 10 732). The same defect had happened at the earlier rename (see
"Correction 2026-09-26" below). `frameworks-base/0006` moves the line before `..._GUEST`; one line, nothing else.
Verified: `core/api/system-current.txt` after the patch is byte-identical to the API file the build generated
(`diff` empty, blob `131a3e7ab661`), the build server's `freeholdos-2026100600` carries it as `e9f0c1e67143`. The
rename tool does not re-sort API files; any further renamed name in a `*-current.txt` needs the same check.

## Patch series squashed again (2026-10-13) — read this before using any patch number

The twelve `frameworks-base` and four `packages-apps-settings` patches were regrouped into five and
two. Only neighbouring patches were joined, so the order is unchanged. On the bases below the new
series gives the same tree as the old series applied in order (equal tree hash after `git am` of
each in a disposable repository seeded from the build server), so nothing in the end state
changed. Every number in this file and in the records that cite it is a number of the series as
it stood before this squash (the 2026-10-09 export, or older where the text says so); the table
maps those to the exported patches. `build-release/0001` and `packages-apps-multiuser/0001` are
unchanged.

| Exported patch | Former patches |
| --- | --- |
| `frameworks-base/0001` add the decoy user type, routing and keyguard hook, and quiesce the real user | `0001`, `0002` |
| `frameworks-base/0002` hide the real user from the decoy session's UI and conceal multi-user existence | `0003` to `0006` |
| `frameworks-base/0003` authorize a single-credential decoy switch and the return path, remove the swipe | `0007` to `0009` |
| `frameworks-base/0004` report real quiesce failures; ignore a registration whose user no longer exists | `0010`, `0011` |
| `frameworks-base/0005` let Settings ask whether a PIN is the duress wipe PIN | `0012` |
| `packages-apps-settings/0001` hide the real user from Settings and present the decoy as the owner | `0001`, `0002` |
| `packages-apps-settings/0002` the Duress Unlock set-up flow, screens and the Device unlock row | `0003`, `0004` |

Bases: `frameworks/base` `40ef3305fb73` (the second `duress-unlock-dummy` patch as landed),
`packages/apps/Settings` `4ed80d47c0f`. The Settings base sits before the AirPods Settings patch
that was landed between the two Settings pairs; the patches touch different files, so the order
does not matter.

## Feature 2026-10-07: Duress Unlock Settings UI (`frameworks-base/0012`, `packages-apps-settings/0003`, `0004`)

A Settings screen to set up, change and remove the decoy, as a second row below
"Duress password" on the Device unlock page. Design:
the internal record "duress unlock settings ui design" (not published), plan:
the internal record "duress unlock settings ui" (not published).

- `frameworks-base/0012`: `ILockSettings#isDuressWipeCredential(ownerCredential,
  candidate)`, appended last. Settings cannot tell whether a decoy PIN equals the
  duress wipe PIN, and a decoy PIN equal to it would silently disable the wipe
  because decoy routing replaces the verification response before the wipe hook
  sees it. Needs the write permission and the owner credential; runs no wipe and
  no routing; zeroizes both credentials.
- `packages-apps-settings/0003`: `DuressUnlockFlow` (the order of set-up, change and
  remove, no Android types) and `DuressUnlockFlowTest` (14 JUnit tests; ten
  mutations of the flow each fail at least one).
- `packages-apps-settings/0004`: the row (`order 1010`, system user only), the main
  screen, the set-up and change screen, the Android adapter, strings in
  `strings_sovereignos.xml` (not in the upstream `strings_ext.xml`), layout and
  manifest entries.
- Real branches: `frameworks/base` `sovereignos-2026091900-r2`, commit
  `887d69072797` on top of `d0e538f28aac`; `packages/apps/Settings`
  `sovereignos-2026091900`, commits `9e55d98fe45` and `54e69e46662` on top of
  `d5b871d8aa3`. Authored in disposable local worktrees and landed with `git am`;
  these patches are exported fresh from the landed commits and re-applied onto a
  pristine copy of the base files (identical tree hashes).
- Review: one independent reviewer, no blocking defect; its important findings
  (Auto confirm unlock PIN length, the process kept foreground while the work runs,
  rotation, zeroizing in system_server, a decoy left without a PIN, two surviving
  test mutants) are fixed in these patches. The plan records each finding.
- Compiled: yes, into the `lynx` `userdebug` image `2026100226` (built 2026-10-07 on the
  tree at the commits above; `DUR-002`). Run on a device: yes, on `lynx` on
  2026-10-07; rows `DUR-003` to `DUR-013` of the validation matrix have evidence, with
  the parts that were not run stated in each row.

## Fix 2026-09-29: wrong PIN crashed SystemUI when the decoy user had been removed (`frameworks-base/0011`)

Reported by the owner on `stallion` and `lynx`: after a wrong PIN the screen
turns off, and re-entering the same PIN shows "Already tried that PIN".

**Root cause, from logcat and the device's `locksettings.db` on `stallion`.**
`decoy_profile_state` was `0:10` while user 10 no longer existed: removing the
decoy user (`pm remove-user`) does not clear the registration. On every first
wrong PIN, `DecoyProfileHelper.maybeRouteToDecoy` called
`doVerifyCredentialInner` for user 10. A removed user has no protector, so its
`LskfIdentifier` reads as a special credential, and
`SyntheticPasswordManager.getSpecialUserPersistentData` threw
`IllegalArgumentException: Unknown special user id 10` out of
`SoftwareRateLimiter.writeStats`. That crossed Binder into
`LockPatternUtils.checkCredential` in SystemUI, which crashed and restarted
(`am_crash`, pid change), which is the screen going off. A repeated identical
guess is a duplicate wrong guess: it skips the hardware write, so it does not
crash, and the bouncer shows the upstream "Already tried that PIN" message.
That message is unmodified upstream behaviour and is deliberately untouched.

**Fix.** A registration whose user is missing or `partial` (being removed) is
treated as no decoy, including the equivalent-cost dummy check, so timing
matches a device with no decoy. One file, +16/-1.

- Real branch: `frameworks/base` `sovereignos-2026091900-r2`, commit
  `c013345b2161` on top of `8b9b021f5ff1`, landed with `git am` (authored in a
  disposable local worktree, then `git am`'d). This patch is exported fresh
  from that landed commit. Not yet on `sovereignos-duress-decoy-switch`.
- Compiled in: `javap` on the built class shows
  `private static boolean decoyUserExists(int)`.
- Hardware, `stallion`, `user` build `2026092802` (unlocked, before relock):
  - The three core Duress scenarios still pass (owner to decoy; decoy to owner
    with one owner-PIN entry; reboot then only the decoy PIN: user 0 CE
    storage was unlocked only by the later owner PIN, no second prompt).
  - Reproduction state (decoy removed, registration left): five
    verifications of user 0 and none of user 10, no `am_crash`, no
    `Unknown special user`, no SystemUI restart, and "Already tried that PIN"
    on the repeated guess.
- Limits: no unit test (no test file exists for `DecoyProfileHelper`). On a
  `user` build `locksettings.db` cannot be read, so the "registration is still
  stale" premise rests on the same procedure leaving `0:10` in place earlier
  the same day. Not tested on `lynx`. Follow-up not done: clear the
  registration when the decoy user is removed.

Apply after the series above:

```sh
cd frameworks/base && git am \
  ../../credential/duress-unlock-decoy/patches/frameworks-base/0011-*.patch
```

## Correction 2026-09-26: `system-current.txt` sort order after the rename

`frameworks-base/0001` added `USER_TYPE_FULL_SOVEREIGNOS_DECOY` to
`core/api/system-current.txt` in the position the old `..._AEGISOS_DECOY`
name sorted to (before `..._GUEST`). The API file is checked in sorted order,
so `check_current_api` failed at 99% of the first `2026091900` `lynx` build.
The hunk now places the line after `..._SECONDARY`, before `..._SYSTEM`; nothing
else in the patch changed. Verified with a fresh `git am` of the whole
`frameworks-base` series (10 patches, after `branding/boot` and
`duress-unlock-dummy`): old base `2026071500` tree `c243494ada68`, new base
`2026091900` tree `e0b2c4bf0727`; on both, only `system-current.txt` differs
from the previous series. The tree hashes in the squash section below predate
this correction.

## Patch series squashed (2026-09-25) — read this before using any old patch number

The decoy package's patches were consolidated from 107 fine-grained patches
into 13: `frameworks-base` 93 → 10, `packages-apps-settings` 10 → 2,
`packages-apps-multiuser` 4 → 1. `build-release` (already one squashed
patch) is unchanged. Every "patch `NNNN`" reference elsewhere in this file,
in `README.md`, and in the decision log (ADR-053 through ADR-096) uses the
**pre-squash** numbering; the table below maps each old number to its new
patch. Each new patch's commit message also lists the old subjects it
absorbed.

Scope: package files only. The real build-server branch
`sovereignos-duress-decoy-switch` was **not** rewritten and still carries
the fine-grained history (and its original SHAs) in `frameworks/base`,
`packages/apps/Settings` and `packages/apps/Multiuser`. The two forms are
tree-equivalent, not SHA-equivalent.

Equivalence evidence (all three re-run from a clean `git am` of the
exported files, not taken from the squash step):

- Seeded a disposable local repo from the real base at the build server
  (read-only `git archive`), applied the old series, and compared every
  touched file against the branch tip on the build server: 48/48
  `frameworks/base`, 14/14 Settings, 2/2 Multiuser identical apart from the
  `AegisOS`→`SovereignOS` rename applied to this package by ADR-093.
- Squashed by cherry-pick per group; final tree identical to the unsquashed
  tree before export. One group reorders `0028` behind `0029`-`0035` (new
  `frameworks-base/0005`); the tree comparison covers that.
- Fresh `git am` of the exported patches onto the same base reproduces
  these tree hashes:
  - `frameworks/base` (after the two `duress-unlock-dummy` patches):
    `2f1399b82be7513fbc852746732bd16f0b200887`
  - `packages/apps/Settings`: `3bb5dc8f7e35a78ef7e4e6d6adedbf3d4752b58b`
  - `packages/apps/Multiuser`: `c86730033a917895b001a31d2c2d97c96cf251bb`
- Bases: `frameworks/base` `7d7001f9c4e4` (GrapheneOS `2026071500` plus the
  boot-identity commit) plus `credential/duress-unlock-dummy`;
  `packages/apps/Settings` the parent of the ten former patches on the
  build-server branch (tag `2026072900` lineage); `packages/apps/Multiuser` `44f89da`.
- Not rebuilt: this is a source-tree-identity result, no `m` build or
  device run was done for the squashed form.

### Old → new patch map

| New patch | Former patches | Subject |
| --- | --- | --- |
| `frameworks-base/0001` | 0001-0007 | sovereignos: add the duress decoy user type, routing and keyguard hook |
| `frameworks-base/0002` | 0008-0016 | sovereignos: quiesce the real user during a decoy session and add the return path |
| `frameworks-base/0003` | 0017-0027 | sovereignos: hide real-user identity from the decoy session's UI surfaces |
| `frameworks-base/0004` | 0029-0035 | sovereignos: make the decoy session's UI match a single-owner device |
| `frameworks-base/0005` | 0028, 0036-0038 | sovereignos: use the actual target user for CE-storage checks in backup and storage |
| `frameworks-base/0006` | 0039-0042 | sovereignos: conceal multi-user existence on pre-unlock surfaces |
| `frameworks-base/0007` | 0043-0057 | sovereignos: authorize a single-credential decoy switch and warm-start the target |
| `frameworks-base/0008` | 0058-0070 | sovereignos: skip the re-armed bouncer and active-dismiss on an authorized switch |
| `frameworks-base/0009` | 0071-0084 | sovereignos: authorize the return path and remove the unlock swipe and delay |
| `frameworks-base/0010` | 0085-0093 | sovereignos: report real quiesce failures and re-evaluate the user-switcher state |
| `packages-apps-settings/0001` | 0001-0007 | sovereignos: hide real-user identity from Settings for the decoy session |
| `packages-apps-settings/0002` | 0008-0010 | sovereignos: make Settings present the decoy as the device owner |
| `packages-apps-multiuser/0001` | 0001-0004 | sovereignos: hide real-user identity from the Multiuser widget for the decoy session |


## Commits (verbatim from `git format-patch`)

### `frameworks/base`

- `b51bc3e0d4d9273164194eed5c97c1119ecc1710` — "aegisos: add
  USER_TYPE_FULL_AEGISOS_DECOY user type" (`patches/frameworks-base/0001`,
  real build-server history)
- `bc0f20e0166a8c75334dbf0e32e03d46b1a1ed71` — "aegisos: accept
  USER_TYPE_FULL_AEGISOS_DECOY into system-current.txt"
  (`patches/frameworks-base/0002`, real build-server history)
- `c05c6b25fae8` — "aegisos: add dialog-free silent user switch for duress
  decoy" (`patches/frameworks-base/0003`, **real build-server SHA** — the
  patch file itself was generated from local commit `591c7e526e6ee9de5941245f0d765defd0fee930`
  in a disposable worktree; `git am` reconstructs the commit against the
  real tree, so it gets a genuinely different SHA even for byte-identical
  content. Verify the real SHA with `git log` on the branch after `git am`
  — never assume the local worktree's own commit SHA carries over) —
  authored under `CONTRIBUTING.md`'s new local-first discipline (ADR-054): edited
  in a disposable local git repo seeded from the real branch HEAD, not on
  the build server directly, then landed there with `git am --3way` (applied
  cleanly, no conflicts).
- `204a46b432f3` — "aegisos: add decoy profile routing state storage"
  (`patches/frameworks-base/0004`, real build-server SHA) — authored
  under ADR-054's local-first discipline in a disposable local git repo
  (`aegisos-platform/.worktrees/duress-decoy-task3/`, seeded read-only from
  the real branch HEAD `c05c6b25fae8`) and landed on the real branch with
  `git am --3way` (applied cleanly, no conflicts).
- `10f858743765` — "aegisos: add DecoyProfileHelper keyguard hook and
  freeze/switch orchestration" (`patches/frameworks-base/0005`, real
  build-server SHA) — new `DecoyProfileHelper.java` plus
  `LockSettingsService.java`/`ILockSettings.aidl`/`LockPatternUtils.java`
  changes. Diverges from the plan's own literal sample code in two
  places, both found by checking real source rather than transcribing the
  brief: added `checkWritePermission()` to `setDecoyProfile`/
  `clearDecoyProfile` (every sibling `@Override` in the real
  `LockSettingsService.java` has this call; the plan's sample omitted it —
  a real gap in the plan, not a style choice), and added a guard rejecting
  `decoyUserId == UserHandle.USER_SYSTEM` in `setDecoyProfile` (closes an
  unbounded-recursion path the design's own recursion-prevention
  — "userId == decoyUserId != USER_SYSTEM" — silently assumed rather than
  enforced).
- `ed256ec87fb1` — "aegisos: wire decoy routing into
  doVerifyCredentialInner" (`patches/frameworks-base/0006`, real
  build-server SHA) — the `doVerifyCredentialInner` not-matched branch now
  calls `decoyProfileHelper.maybeRouteToDecoy`, matching the plan exactly.
- `41aeb66e0893` — "aegisos: add set-decoy-profile/clear-decoy-profile
  shell commands" (`patches/frameworks-base/0007`, real build-server SHA)
  — `LockSettingsShellCommand.java` dispatch + two handler methods. An
  earlier draft of this patch placed the file at the wrong path (repo root
  instead of `services/core/java/com/android/server/locksettings/`), which
  would have broken `git am` against the real tree — caught in review
  before landing, corrected before this SHA was produced.
- Base commit: `e6e5746502a3ea1b8970210cb9ccbfac979e490d` (`credential/duress-unlock-dummy`'s own HEAD — this branch continues that lineage)

**Build verification: all of Tasks 1-6 (`0001`-`0007`) compile together.**
Two real builds confirm this: Task 2's own build (`m systemimage`,
1h51m36s) covered `0001`-`0003` (the only files it could have, since its
ninja graph was generated before `0004` existed); a second, consolidated
build launched after `0005`-`0007` landed (1h29m45s) covered all of
`0001`-`0007` together, `#### build completed successfully ####` both
times, confirmed via the real build server's own log output, not assumed
from `git am`/exit codes.

`0001`/`0002` were generated via `git format-patch` from real build-server
history, author identity rewritten to a generic `AegisOS Build
<build@aegisos.local>` identity before committing here, then verified to
reproduce the real branch tree byte-for-byte via `git am` against the base
commit in a disposable worktree before being trusted. `0003`/`0004` were
authored directly under that same `AegisOS Build <build@aegisos.local>`
identity in a disposable local worktree
(`aegisos-platform/.worktrees/duress-decoy-task2/` and `-task3/`
respectively, each seeded read-only from the real branch HEAD at the time)
and landed on the real branch with `git am`. The commit SHA cited above for
each is the **real post-`git am` branch SHA**, confirmed via `git log` on
the remote — not the disposable worktree's own local commit SHA, which
differs (different parent/committer timestamp) even when the patch content
is byte-identical. An earlier version of this file incorrectly cited
`0003`'s local worktree SHA as if it were the real branch commit; corrected
here after discovering the mismatch while investigating Task 3's build.

## Apply

Apply `duress-unlock-dummy`'s `frameworks-base` patches first (this
package's base commit assumes them already applied), then this package's:

```sh
cd frameworks/base && git am ../../credential/duress-unlock-dummy/patches/frameworks-base/*.patch
cd frameworks/base && git am ../../credential/duress-unlock-decoy/patches/frameworks-base/*.patch
```

`build/release` has no prerequisite package — apply directly onto its real
HEAD (`8976d78feac337469081409228886065a4dfefab`, manifest tag
`2026071500`), on a branch (not detached HEAD):

```sh
cd build/release && git checkout -b aegisos-duress-decoy-switch && \
  git am ../../credential/duress-unlock-decoy/patches/build-release/*.patch
```

`packages/modules/Wifi` takes this package's patch after the Wi-Fi patches of `privacy/compartments-profiles` and
`privacy/identity-surface`:

```sh
cd packages/modules/Wifi && git am ../../../credential/duress-unlock-decoy/patches/packages-modules-wifi/*.patch
```

`packages/services/Telecomm` has no prerequisite package; its repository is on a detached head in the manifest checkout, so apply on a branch:

```sh
cd packages/services/Telecomm && git checkout -b oblivios-2026110200 && \
  git am ../../../credential/duress-unlock-decoy/patches/packages-services-telecomm/*.patch
```

## What the changes do

- `0001`: adds `USER_TYPE_FULL_AEGISOS_DECOY` to `UserManager.java` and a
  matching `UserTypeFactory.getDefaultTypeFullAegisosDecoy()` builder
  (`FLAG_FULL`, max 1, `allowStoppingUserWithDelayedLocking(true)`).
- `0002`: the matching `core/api/system-current.txt` entry (formal
  `@SystemApi` acceptance) — a one-line addition, confirmed by the commit's
  own message to add exactly that field and nothing else.
- `0003`: adds `UserController.switchToUserSilently`/
  `ActivityManagerInternal.switchToUserSilently`/`ActivityManagerService
  .LocalService.switchToUserSilently` — the dialog-free foreground-switch
  path Task 4's `DecoyProfileHelper` will call. No caller exists yet.
- `0004`: adds `DecoyProfileState` — off/registered routing state storage
  (int decoyUserId) using `LockSettingsStorage` with fail-closed parsing.
  Provides `maybeGet()`, `create()`, `save()`, `delete()` matching the
  `DuressCredentials` pattern. Task 4 consumes all these methods directly.
- `0005`: adds `DecoyProfileHelper` — the keyguard-hook orchestration class
  (decoy credential check at symmetric cost, freeze the real user, silent
  switch to the decoy), plus the `ILockSettings`/`LockPatternUtils` plumbing
  Task 6's shell command needs. No caller in `doVerifyCredentialInner` yet
  (that's `0006`).
- `0006`: wires `decoyProfileHelper.maybeRouteToDecoy` into
  `doVerifyCredentialInner`'s not-matched path, scoped to
  `UserHandle.USER_SYSTEM`/`LockDomain.Primary` only — the actual real,
  end-to-end mechanism is live after this patch.
- `0007`: `set-decoy-profile`/`clear-decoy-profile` shell subcommands — the
  real setup-flow backend (not test scaffolding), mirroring
  `set-duress-credentials`'s existing dispatch pattern exactly.

## Decoy content seeding 2026-12-04 (`packages-apps-settings/0006` to `0008`)

Task 15 of the foundation plan `2026-11-25-duress-decoy-content.md`, in part. Written in the disposable repository
`.worktrees/decoy-seeder`, landed with `git am` on Settings branch `oblivios-2026110200` from `69945953b93`
(`6d6dde78b97`, `9071beab51e`, `6e8c970d6f3`; tree `ecf9d89b2756`) and exported with `git format-patch`.

- `0006`: the set-up seeds before it sets the decoy PIN, so an interrupted set-up leaves a user without a credential,
  which `changePin` refuses and `setUp` resumes; the screens show "set up" and "remove" for it. `VolumeCounter`.
  `Ops.seed` is still empty.
- `0007`: `SurfaceWriter` and `DecoySeeder`. No caller yet.
- `0008`: `Settings-core` links `oblivios-decoy-content-prebuilt`.

The module comes from the repository `vendor/oblivios/decoy-content` on the build server (`b24cf96`), which holds
`decoy-content-core.jar` from `oblivios-services` `8f29e68` (SHA-256 `9dc77848dc97c8d9563055717c8fd75a8d9a7f09433f3e63ee6559bf84e47c27`).
It is not exported: the jar holds the pool and the bundle, which are not published before a release (ADR-411). Without
that repository `0008` does not build.

## Decoy content, phase C, exported and landed 2026-12-09: 63 patches on branch `decoy-phase-c`

The platform code of phase C of the decoy content (foundation plan `2026-11-25-duress-decoy-content.md`, ADR-408,
ADR-418 to ADR-435) was written in disposable repositories under `.worktrees/`. Each commit that is neither a `base:`
commit nor already exported is exported with `git format-patch -1 <commit> --start-number <n>`, one patch per commit,
in the order of its repository. They live on this branch only; `main` does not hold them.

| Package directory | Numbers | Source repository (`.worktrees/`) | Patches |
| --- | --- | --- | --- |
| `packages-apps-settings` | `0009` to `0049` | `decoy-seeder` (branch `screen-2`) | 41 |
| `packages-modules-wifi` | `0004`, `0005` | `decoy-wifi` (branch `decoy-view`) | 2 |
| `packages-apps-deskclock` | `0001` | `decoy-clock` | 1 |
| `frameworks-base` | `0052` to `0054` | `decoy-sms/frameworks-base` | 3 |
| `frameworks-base` | `0055` | `decoy-calls/frameworks-base` | 1 |
| `frameworks-base` | `0056` | `decoy-usagejob` | 1 |
| `frameworks-base` | `0057` to `0066` | `decoy-history/frameworks-base` | 10 |
| `packages-services-telephony` | `0001` | `decoy-calls/telephony` | 1 |
| `frameworks-opt-telephony` | `0001` | `decoy-sms/telephony` | 1 |
| `packages-services-telecomm` | `0002` | `decoy-calls/telecomm` | 1 |
| `packages-services-mms` | `0001` | `decoy-sms/mms` | 1 |

State: written in the disposable repositories and landed on the build tree on 2026-12-09. The independent review of all
of phase C (owner, 2026-12-05) was made on 2026-12-09 and its fixes follow below. What has run is in the validation
matrix of `oblivios-foundation`.

Review fix round, 2026-12-09: 18 more patches after the independent review (its findings are numbered F-01 to F-28 in
the review record), so the series holds 82. Each is one commit of a disposable repository.

| Package directory | Numbers | Source repository (`.worktrees/`) | Findings |
| --- | --- | --- | --- |
| `frameworks-base` | `0067` to `0071` | `decoy-fixes` | F-01 (the future-time filters of the history rows no longer wrap), F-08 (`sendStoredMessage` is closed to a decoy), F-14 (only user 0 restores usage), F-15 (a job of an unknown user is not persisted), F-02 (`0070`: `addDecoyPastUse` answers with the begin of the daily file, the floor below which it drops stays), F-24 (`0071`: the hook comments) |
| `packages-modules-wifi` | `0006` to `0009` | `decoy-wifi` | F-04 (a backup in a decoy holds none of the owner's passwords), F-13 (log line only on a debuggable build), F-24; `0009`: the module has no `Build.IS_DEBUGGABLE` (the module build of 2026-12-09 failed at `WifiConfigManager.java:804`), so the line asks `mBuildProperties.isUserBuild()` (equal to `!Build.IS_DEBUGGABLE` on the user, userdebug and eng builds; they differ only for a user build with `ro.debuggable=1`, which is not built, so no `isDebuggable()` of its own in `BuildProperties`) |
| `packages-apps-settings` | `0050` to `0053` | `decoy-seeder` | F-05, F-06, F-10, F-12, F-13, F-17, F-19, F-20, F-21, F-22, F-25, F-27 and the hook comment of F-24 (`0050`, `0051`); F-02 (`0052`: the roll-forward drops the app-ops accesses that lie before that floor, so the two histories tell the same days); F-23 (`0053`: the largest list size of the Wi-Fi hand-over is refused) |
| `packages-services-mms` | `0002` | `decoy-fix-services-mms` | F-08 (a decoy's download tells no owner app), F-15 |
| `frameworks-opt-telephony` | `0002` | `decoy-fix-services-telephony` | F-15 |
| `packages-services-telephony` | `0004` | `decoy-fix-services-telephony` | F-24 |
| `packages-services-telecomm` | `0003`, `0004` | `decoy-fix-services-telecomm` | F-13, F-24 |
| `packages-apps-deskclock` | `0002` | `decoy-fix-apps-deskclock` | F-18 (the provider stays unexported), F-24 |

`decoy-fixes` and the four `decoy-fix-*` repositories are plain `git init` repositories seeded read-only from the build
server's files (`decoy-fixes`: the 14 `frameworks/base` files that `0052` to `0066` change, with those patches applied;
base commit `2dcf13a`). The Passwords app's seed provider checks `created_ms` before it takes the password array (F-25,
a commit of this repository, not a patch). F-03 is a clamp in `oblivios-services` (`UsageSurface`). Findings not
changed, with the reason, are in the plan `2026-12-08-decoy-usage-and-access-history.md` and the status record: F-07
(neutral file names, the files exist by ADR-434), F-11 and F-26 (limits of ADR-412 and ADR-421, to be checked on the
emulator) are left as they are; F-09 and F-16 do not hold on the upstream source. A rebase audit finds the hooks by
`ObliviOS (`: the hooks that cite a sub-ADR (`ADR-423`, `ADR-434`) keep it instead of `ADR-315`.
Before the module build of the series, `oblivios-services` is built at `9ec6527` or later and its jar replaces the
vendored one (recorded at `8f29e68`, F-28): `packages-apps-settings/0046` and `0047` need `UsageRestore`.

Landing and module build, 2026-12-09 `[measured]`: the 81 patches of `0001` to `0008` (Wi-Fi) and the others landed with `git am`
on the build server's tree, one project each (`frameworks/opt/telephony` as noted below), and the trees
were clean afterwards. The vendored `decoy-content` is at `6426f00c75ed`. One module build of the eight modules (`framework-minus-apex`,
`services`, `service-wifi`, `telephony-common`, `TeleService`, `Telecom`, `MmsService`, `DeskClock`, `Settings`; script
`tools/build-vm/build-decoy-phase-c-modules.sh`) built all but `service-wifi`, which failed at `WifiConfigManager.java:804`. `0009`
landed on `packages/modules/Wifi` (head `5890643776ca` to `a08972917ea3`) and `m -j6 service-wifi` ended with exit code 0 (1 min 14 s,
`wifi-service-pre-jarjar` javac ran, `service-wifi.jar` written). That second build used the same script with the module list cut
to `service-wifi`. Not run: nothing of this series on the emulator or a device, the service-level tests of usage stats, app-ops and the
Wi-Fi `isOwn` path, and F-11 and F-26. The seven patches added by this round were not replayed in a scratch clone.

`packages-services-telecomm/0005`, landed 2026-12-10 (head `bdc1ccad6840`): the two hooks of `0003` asked
`Build.IS_DEBUGGABLE`, which the module build of Telecom does not have. The image ships that variant
(`RELEASE_TELECOM_MAINLINE_MODULE` is true: `service-telecom` and `telecom-util-lib`), while the module build of
2026-12-09 compiled the app target `Telecom`; the emulator build failed on both lines. The hooks ask
`Build.TYPE` now, and the build script names the two module targets.

Bases:

- `packages-apps-settings`: `69945953b93` with `0006` to `0008` applied. Three `base:` commits of `decoy-seeder` stay out
  of the export because they hold the tree as it was: `Android.bp` (`9fc77c1dc`, before `0009`), and
  `strings_oblivios.xml` (`b542a3395`, between `0009` and `0010`). The numbers `0009` and later therefore need those two files as the
  build tree holds them.
- `frameworks-base` `0053`: needs `MmsServiceBroker.java` as the build tree holds it (`base: MmsServiceBroker as built`,
  `170b7b5c8` of `decoy-sms/frameworks-base`, between `0052` and `0053`).
- All other projects: the first commit of the source repository is `base: files as built` (or the named revision); the build
  server revision it was taken from was not recorded there, and the match with the build server is not checked.
- `frameworks-base/0052` to `0066` come from four repositories that change disjoint files. Their overlap with `0001` to
  `0051` is not checked.

Verified 2026-12-09: in a scratch clone of each of the 11 source repositories, reset to the parent of its first exported
commit, the exported files applied in order with `git am --3way` give the same tree as the source repository's head
(11 of 11; for `decoy-seeder` and `decoy-sms/frameworks-base` with the `base:` commits above replayed with
`git cherry-pick` at their place). This proves the files equal the source commits, not that they apply to the build
tree. The seven patches added afterwards (`frameworks-base/0070`, `0071`, `packages-modules-wifi/0008`,
`packages-apps-settings/0052`, `0053`, `packages-services-telephony/0004`, `packages-services-telecomm/0004`) are the
`git format-patch` output of the head commits and were not replayed in a scratch clone.

The two patches of `frameworks/opt/telephony` (files under `src/java/com/android/internal/telephony/`) are
`frameworks-opt-telephony/0001` and `0002`; until 2026-12-11 they were `packages-services-telephony/0002` and `0003`, and
were moved because the SBOM maps a patch directory to one manifest project. The landing of 2026-12-09 applied them to
`frameworks/opt/telephony`; the content is unchanged. `packages-services-telephony` keeps `0001` and `0004`.

Emulator round fixes, 2026-12-11 (ADR-438, ADR-440): 9 more patches, so the series holds 91 (the 82 above, plus eight in
existing package directories and `packages-modules-appsearch/0001`, a package directory of its own for the project
`packages/modules/AppSearch`). The fix of `PRF-001`, `PRF-022` and `PRF-023` is `privacy/app-profiles/patches/frameworks-base/0007`. Each is one commit of a disposable repository, exported with `git format-patch` and not replayed
in a scratch clone. Landed on the build tree on 2026-12-12, built into an emulator image and run there; no `lynx` image
holds them. The row results are in the validation matrix of `oblivios-foundation`.

| Package directory | Numbers | Source repository (`.worktrees/`) | Rows |
| --- | --- | --- | --- |
| `packages-apps-settings` | `0054` to `0059` | `decoy-setup-ui` (base `d01e0f4b3782`, which is `0053`) | `DUR-161` to `DUR-163` (`0054`); `DUR-050` (`0055`: Auto confirm unlock stays off while a decoy PIN of unknown or another length exists); `DUR-172` (`0056`, and `0057`, which sets the default face after the input type, as a password type sets a monospace one); `DUR-164` to `DUR-170` (`0058`: searchable country lists with the SIM's country first, no contradicting open choices next to an entry, the dialog theme for the time picker, even row spacing, the advice in a dialog, labelled mailbox fields, singular titles and full summaries); `DUR-069` (`0059`: the finger list uses the stock preference class and adapter) |
| `frameworks-base` | `0072`, `0073` | `duress-emu-fixes` (base `b28fa7cf41ba`) | `DUR-094` (`0072`: the settings mirror removes a key the owner does not have), `DUR-171` (`0073`: a switch into the decoy keeps the owner's brightness) |
| `frameworks-base` | `0074` | `emu-round-2` (base `b28fa7cf41ba`) | `DUR-024`: a match routed to the decoy sends no authentication success for user 0 to the state listeners (failed-attempt count, agent sessions) and finishes its client without success (lockout state of `AuthSessionCoordinator`). Type-checked against the emulator image's jars with planted-error controls. |
| `frameworks-base` | `0075` | `emu-round-2` (on `memory/decoy-stop-on-switch` `frameworks-base/0001` and `0072`) | `DUR-173`: no switch to a decoy that has no second credential yet; `DUR-093`: the failure lines of the decoy routes are written on debuggable builds only. Type-checked against the emulator image's jars with planted-error controls. |
| `packages-modules-appsearch` | `0001` | `duress-appsearch` (base `91ac55a`: the two maintenance services as in the emulator tree, `4a8ffaab447b`) | `DUR-119` (ADR-316: the indexer jobs of a decoy user are not persisted) |

Forensic fixes of ADR-312 and ADR-314, exported 2026-12-12 (ADR-443): 7 more patches. They were written on 2026-11-24
and 25, built into an emulator image of that time, and never exported. The base is the files of the build tree after the
landing of 2026-12-12 (copied from the emulator tree, whose projects have the same tree hashes): the fix commits of
`duress-dur116` and `duress-settings-0006` were replayed on it without a conflict, each comment fix-up folded into its
commit. The package copies give the same tree as the replay. Type-checked with `javac` against the emulator image's jars,
base against head with one planted type error per file as control: no new error in the six `frameworks/base` files; in
`DuressUnlockMainActivity` only the new string, which the old `R` lacks. Landed in the second landing of 2026-12-12 and
built; `DUR-116` to `DUR-119` pass on the emulator image, `DUR-028` and `DUR-120` are not run.

| Package directory | Numbers | Rows |
| --- | --- | --- |
| `frameworks-base` | `0076` to `0081` | `DUR-116` (`0076` graphics statistics, `0077` job store unchanged write), `DUR-117` (`0078`), `DUR-118` (`0079`), `DUR-028` and `DUR-120` (`0080`), `DUR-119` (`0081`) |
| `packages-apps-settings` | `0060` | `DUR-028` (the confirmation text of Remove Duress Unlock) |

`DUR-121` is not in this list: its patch is `frameworks-base` commit `f084347ea8a9` on the build tree, already landed there.
The `NOTICE` counts are as `build-sbom.py --notice` prints them. `DUR-160` is a fix in `oblivios-services` (`11d09d7`), not a patch.

Not exported: `emu-passwords` (its commit is `passwords/patches/build-make/0001` already), `decoy-content-vendor`
(the build server repository `vendor/oblivios/decoy-content`, see above). `NOTICE` counts the series since 2026-12-11 (its counts and table as `build-sbom.py --notice` prints them, with
`frameworks/opt/telephony`, `packages/services/Mms` and `packages/apps/DeskClock` added), because the SBOM is built from
this branch and checks those claims.

Fixes of the emulator round of 2026-12-12 (ADR-443, ADR-444): 4 more patches of `packages-apps-settings`, on `0060`,
which is on `05439ac152be`. Each is one commit of a disposable repository that held only the touched files; the package copies give
the same tree as that repository. Type-checked with `javac` against the emulator image's jars with one planted type error
per file as control: the only new error is the new string, which the old `R` lacks. Landed in the second landing of
2026-12-12, built and run on the emulator image: `DUR-174` passes; `DUR-069`, `DUR-167` and `DUR-175` fail (corrections
below), and `DUR-176` is a new defect of `0062`.

| Number | Row | Fix | Checked beside the type check |
| --- | --- | --- | --- |
| `0061` | `DUR-069` | `DuressUnlockFingerActivity` takes the expressive set-up wizard preference theme, as the rows of its adapter need it | none: a layout that fails to inflate shows only on a build |
| `0062` | `DUR-167` | every row of a choice dialog keeps 48 dp as its minimum height, in place of the row layout's larger one | none |
| `0063` | `DUR-174` | the set-up writes in a chosen language that has conversations, and says which language to choose where none has | `DecoySetupAnswersTest` (44 tests) passes; five mutations of the new method each fail it |
| `0064` | `DUR-175` | Settings holds `READ_SMS`, `READ_CALENDAR` and `WRITE_CALENDAR`; `DecoyAppOps` requires them and allows `WRITE_SMS` for the seeding only; an insert answered with a URI of row 0 is a refusal | `DecoyAppOpsTest` (3 tests) passes; six mutations each fail it. That the platform grants the three permissions to Settings is not shown before a build |

`0064` widens what the system uid holds: `0061` to `0063` do not depend on it.

### Corrections after the emulator run of the second landing (2026-12-12)

`DUR-069`, `DUR-167` and `DUR-175` still failed on the image that holds `0060` to `0064`; the rows carry the causes. Each
patch is one commit of a disposable repository that held only the touched files, on the build server's heads
(`frameworks/base` `4c3a7b872afd`, Settings `f1b5c8c7ef9e`). Landed on the build tree on 2026-12-13 (heads
`649b7825277b` and `02b5d03a1a20`); built (`lynx` modules and emulator image) the same day, not run.

| Number | Row | Fix | Checked |
| --- | --- | --- | --- |
| `frameworks-base/0082` | `DUR-175` | a client gets a message store without `FLAG_SINGLE_USER`, so it keeps the owner's and the decoy's instance apart (ADR-423); the process that runs the provider keeps the flag | `DecoyProviderRoutingTest` (6 tests) passes, does not compile against the old class, and three mutations each fail it; `typecheck-duress-frameworks.sh` `OK`, `FAILED` with a planted error. A change in the provider holder of `system_server` |
| `0065` | `DUR-167`, `DUR-176` | the spacing of a choice row is in a row style and a row layout on the dialog's theme, so a list measures the rows it draws; the check mark is inset to count as 20 dp; 14 dp above and below. It replaces an earlier `0065` that only inset the mark, on which the list was still cut off | `javac` of the changed activity with only the two new resource ids missing; a probe app on the emulator (heights in the engineering notes); the resources compile only in a build |
| `0066` | `DUR-069` | the finger list puts the two-target overlay on its theme before the set-up wizard layout copies it | `javac` with a planted error as control; the inflation shows only on a build |

### Corrections after the emulator run of the third landing (2026-12-13)

Written on the build server's heads (Settings `02b5d03a1a20`, DeskClock `a7578f7c2bbb`). Landed on the build tree on
2026-12-13 (heads DeskClock `6e3914f55984`, Settings `2c283c3cf9a6`); built into the emulator image
of 2026-12-13.

| Patch | Row | Fix | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0067` | `DUR-069` | the finger list adds the stock gap decoration of the expressive design, which the preference fragment adds and this list, without a fragment, did not | `javac` of the changed activity passes, and fails with a planted error; the gap shows only on a build |
| `packages-apps-deskclock/0003` | `DUR-175` | the clock provider is exported again behind the internal permission `WRITE_ALARMS`, as `0001` had it; `0002` had removed it on the assumption that the system uid reaches a provider that is not exported, which the set-up disproved (`SecurityException`) | the manifest equals the state of `0001` byte for byte and parses; a build with the provider exported (a probe without the permission) passed the alarm step on the emulator; the permission check itself is not run |

`0003` changes the permission boundary of the clock app: the provider is exported, and only a holder of an internal permission that no package can hold passes it.

### The writers after the alarms (2026-12-13)

Written on the build server's heads (Settings `02b5d03a1a20`, MediaProvider `edb17bb7d953`). Landed on the build tree
on 2026-12-13 (heads Settings `2c283c3cf9a6`, MediaProvider `a4a7885b9fc2`); built into the emulator image
of 2026-12-13.

| Patch | Row | Fix | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0068` | `DUR-179` | after the decoy's start the set-up has the trust service refresh the device-locked state, which defaults to locked and which a start and unlock do not refresh; the Keystore refused the key of the decoy's vault | `javac` against the built classes, and fails with a planted error; not run |
| `packages-apps-settings/0068`, `packages-providers-mediaprovider/0001` | `DUR-178` | the set-up sends the time of a picture with the publishing update and the media provider, which owns the file, sets it before its rename and scan; the set-up's own call was refused (`EPERM`) | `javac` against the module's own class path (19 classes; a planted error fails), and Settings as above; not run |

`DUR-179` has a second cause, fixed outside this package: the decoy vault's seeding call now waits for the start of the
Passwords app (`passwords/app`, `DecoyVaultSeedProvider`, commit `07e6160`; vendored into the tree by
`git am -p2` on `vendor/oblivios/passwords`). Vendored on 2026-12-13 (head `96df44d63bff`); built into the emulator
image of 2026-12-13, on which `DUR-175`, `DUR-177`, `DUR-178` and `DUR-179` pass.

Both patches change a boundary. `0068` changes the lock state the Keystore sees for a user without a credential, before the
decoy PIN is set. `mediaprovider/0001` lets the system uid set the modification time of a file it moves through the media
store; an app gets nothing.

### Phase C additions (ADR-446 to ADR-448)

Written on the build server's heads `frameworks/base` `10c19e249616`, `packages/apps/Settings` `2c283c3cf9a6` and
`packages/modules/Bluetooth` `e5b95392d881`. Landed with `git am` on 2026-12-13, heads after it `4a309cc22dc1`,
`2b53d47e2b59` and `5e46e19d7929`, and every touched file equal by `sha256sum` to the disposable repository. Built into
the emulator image of 2026-12-13; no row has run.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `frameworks-base/0083` | `DUR-180` | an app installed into a decoy that asks for the contacts gets Contact Scopes with no scope before it is visible there, so it believes it holds the permission and reads no contact (ADR-448) | `DecoyContactScopesTest` (2 tests) passes, does not compile against an empty class, and three mutations each fail it; `typecheck-duress-frameworks.sh` `OK`, `FAILED` with a planted error; not run |
| `packages-modules-bluetooth/0002` | `DUR-181` | `dumpsys bluetooth_manager` of a decoy prints the adapter's own section of the stack and nothing after it, so no saved device and no native dump (ADR-446). The part the system server prints stays and names the apps that switched Bluetooth | `typecheck-decoy-bluetooth.sh` `OK`, `FAILED` with a planted error; not run |
| `packages-apps-settings/0069` | `DUR-182` | the decoy's roll-forward also writes messages into the threads of its callees, read, and a use of the messaging app at each sent one; the message app op is allowed only while it writes (ADR-447). Needs the content library of `oblivios-services` `dbc31d1` or later, with its file of exchanges | the writer tests of `test-decoy-writers.sh` (181 tests) pass and do not compile against the old code; a mutation that ignores a thread's address and one that writes a message unread each fail one; type-check of the writers and the receiver `OK`, failing with a planted error; the app op around the write is in the receiver, which no JVM test runs; not run |
| `packages-apps-settings/0070` | `DUR-183` | the app op of `WRITE_SMS` is put back to its default, which removes the entry of the system uid, and not to what a check read before the write: a check of that uid always answers "allowed" (`AppOpsService.isOpAllowedForUid`) | `DecoyAppOpsTest` with a fake that answers as the platform does: 3 of 4 fail on the old code, 4 pass, three mutants of the put-back fail; compiles against the tree's classpath and fails with a planted error; landed on the build tree on 2026-12-14, not run |

`0083` changes what a picked app may read in the decoy. It takes nothing from another user and grants no runtime permission.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-modules-bluetooth/0001` | `DUR-181` | the stack that serves a decoy lists no paired device, holds quiet mode, is never connectable, refuses a pairing, and drops a link with a paired device without broadcasting it (ADR-446). Written on `packages/modules/Bluetooth` `e5b95392d881` | `typecheck-decoy-bluetooth.sh` `OK` with 0 errors in base, `FAILED` with a planted error; no JVM test, each change is one condition on a platform object; not run |

The Bluetooth patch changes a boundary of the Bluetooth stack for one user type. It writes nothing to the pairing store. The
stack's cleanup removes unbonded devices from its own store against the (now empty) list; that store is per user, in the
decoy's device-protected storage, so no record of the owner is touched.

### Phase C addition: the restore list of the standby controller (DUR-146)

Written on the emulator tree's `frameworks/base` `3b5699edcb1a`. Landed with `git am` on 2026-12-15, head after it
`14b333e4d45c`, both touched files equal by `sha256sum` to the disposable repository. Not built; no row has run.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `frameworks-base/0084` | `DUR-146` | `AppStandbyController.restoreAppsToRare` writes the list of restored apps that are still to be installed only when that list exists. The usage restore of a decoy drops every package that is not installed, so the list never exists, and the writer looped over `null`: the set-up with a history failed and the decoy was removed | `AppStandbyController` compiles against the jars of the last build with 0 errors in base and head and 1 error with a planted one (`typecheck-duress-frameworks.sh` does not cover `apex/jobscheduler`, so a javac run of the file was made by hand); `AppStandbyControllerTests.testRestoreAppsToRare_onlyInstalledApps` is written and not run, as no module test run was made; not run on an image |

The patch changes one guard in upstream code that no earlier ObliviOS patch touches. It takes nothing from another user.

### Phase C addition: the quiesce freeze holds (PRF-016)

Written on the emulator tree's `frameworks/base` `14b333e4d45c`. Landed with `git am` on 2026-12-15, head after it
`87d3148b215c`, the three touched files equal by `sha256sum` to the disposable repository. Not built; no row has run.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `frameworks-base/0085` | `PRF-016` | the OomAdj callback of `ActivityManagerService` no longer unfreezes an app process (appId from `FIRST_APPLICATION_UID`) of a quiesced user or slot: the first pass that found such a process not cached undid the freeze of the duress switch within a second in 2 of 4 switches. `RealUserQuiescer.holdsFreeze` is the test, and `quiesce` marks the user before the first freeze. System uids, explicit wakes (`unfreezeTemporarily`) and the file-lock and binder unfreezes are unchanged; the return still unfreezes everything | `typecheck-duress-frameworks.sh` `OK` (1 error in base and in head), `FAILED` with `TC_PROBE=9`; three tests added to `RealUserQuiescerTest`, not run (no module test run); not run on an image |
| `frameworks-base/0086` | `DUR-185` | `ActivityManagerService.inputDispatchingTimedOut(ProcessRecord, ...)` raises no ANR for a process whose freeze `RealUserQuiescer.holdsFreeze` holds: the frozen user-0 Launcher3 owns the `swipe-up` gesture monitor and the Taskbar window, the first touch of a decoy session is dispatched to them, and the dispatcher reported them unresponsive after 5 s (`system_app_anr` with `Frozen: true`). Other processes, and user-0 processes after the return, still raise their ANR | `typecheck-duress-frameworks.sh` `OK` on the patched file with `RealUserQuiescer.java` (1 error in base and in head, the same symbol of a stale jar), `FAILED` with `TC_PROBE=9`; no test (the guard needs the whole `ActivityManagerService`); landed 2026-12-16 on the build tree (`ffb3bbd8c5db`) and the emulator tree (`f033a2850b81`); not built, not run |

The patch holds a freeze that the quiesce already made. It does not freeze a process that the quiesce did not reach, and a process woken by an explicit wake during the decoy is frozen again only by the ordinary freezer.

### Phase C addition: a picked app without a versionName (DUR-180)

Written on the emulator tree's `packages/apps/Settings` `3635d8faeb04`. Landed with `git am` on 2026-12-15, head after it
`37f83ca1aa3`, `DecoyDevice.java` equal by `sha256sum` to the disposable repository. Not built; no row has run on it.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0071` | `DUR-180` | `DecoyDevice.facts` puts an empty version for a picked app whose manifest has no `versionName`, where it put none and `AppsSurface` then left the app out of the plan, so the decoy got no copy. Measured on the image of 2026-12-14: with both Harvest copies picked, the copy with versionName `1.0` was installed in the decoy and the one with none was not | a javac of the file on the build server: 0 errors in base and head, 1 with a planted error; no unit test (`DecoyDevice` has no test setup); not run on an image |

The version stays empty: none is invented. Nothing in the decoy shows it, and the content check `VVersion` compares it with the same empty value.

### Drawn screenshots in Dutch for a Dutch persona (ADR-455)

Written on the build server's `packages/apps/Settings` `3635d8faeb0`. Landed on 2026-12-15 (owner): `450cfe065395` on
`8f13c2e5e635` on the build tree (branch `oblivios-2026110200`), `339e9278af3f` on the emulator tree, the three changed
blobs equal on both; in no image. The content library of `oblivios-services` `5e7b040`, rebuilt after a 1000-seed harness
run (810 plans built, 190 refused, 53 rules, none reporting), is vendored on both trees (`bbc70bf5ecdb`, jar SHA-256
`8bc0f250d31548fbcf6b44fe2ba67dcc1d725415b95956c43c5ef3b4aee8eba3`).

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0072` | none yet | the words of the three drawn pages (boarding pass, booking or order confirmation, alarm list), the date and the day names follow the persona's language: Dutch for `nl`, English for every other (`DecoyScreens.words`); the owner chose the Dutch words | `DecoyScreensTest` 11 of 11 on the workstation; `tools/build-vm/test-decoy-writers.sh`: 186 tests pass, the type-check of the tree passes and fails with its planted error; not run on an image |

### The card margin of the duress finger list (DUR-069)

Written on the build tree's `packages/apps/Settings` `276f39733b3`. Landed by `git am` on both trees on 2026-12-16
(owner, no build), after the Private Space Settings patches `0002` and `0003`: build tree `a2ffdb02d5f`, emulator tree
`c28b1616ca5` (`privacy/private-space/SOURCE.md` has the whole landing). Not built.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0073` | `DUR-069` | the finger list sets the list padding of the stock expressive theme (16 dp) before its layout is built; the card drawable insets each row by `?android:attr/listPreferredItemPaddingStart`, which the set-up theme of the activity resolves to 24 dp | a javac of the activity on the build server: 0 errors in base and head, 1 with a planted error; the new resource compiles with `aapt2`; no unit test (a picture); not run |

### The page colour of the finger list (DUR-069)

Written on 2026-12-17 on the theme file of `packages/apps/Settings` `a2ffdb02d5f` (build tree, after `0073`). Landed on
2026-12-17 with `git am` on both trees (build tree head `683edeff417c`, emulator tree head `368e6793c160`); the theme
file has the same `sha256sum` on both. Not built.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0074` | `DUR-069` | the finger list sets `android:colorBackground` and `android:windowBackground` to `settingslib_materialColorSurfaceContainer`, the page colour of the stock fingerprint page; the set-up theme of the activity resolves the layout background to `system_neutral1_50` | `git apply --check` on the emulator tree; `aapt2 compile` of the file; no unit test (a picture); not run |

### No Bluetooth snoop log by default (DUR-100)

Written on `packages/modules/Bluetooth` `5e46e19d79` (equal on the build and emulator trees). Landed on 2026-12-17 with
`git am` on both trees (build tree head `0b70631c1796`, emulator tree head `bfef234cd2e9`); `snoop_logger.cc` has the
same `sha256sum` on both. Not built.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-modules-bluetooth/0003` | `DUR-100` | `GetBtSnoopMode` defaults to `disabled` also on userdebug and eng, where upstream writes a filtered log whose file carries the time and the user of the last run of Bluetooth; `persist.bluetooth.btsnoopdefaultmode` and the developer option still turn a log on. In `disabled` the logger deletes the existing filtered and unfiltered logs when it starts (`ADR-467`) | `clang -fsyntax-only` of `snoop_logger.cc` with the emulator build's flags: 0 errors in base and patched, 1 with a planted error; no unit test (one default); no upstream test names the default; not run |

### No etag at a user switch, and the storage service stays awake (DUR-101, DUR-186)

Written on the build tree's `frameworks/base` `48fb1cc5e772` in `.worktrees/return-fixes` (made with `git init`).
Landed on 2026-12-17 with `git am` on both trees, in one series with `app-profiles` `0016` and `0017` (build tree head
`63cefd4226a7`, emulator tree head `52d1101788db`); the touched files equal the disposable repository by `sha256sum` on
both. Not built.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `frameworks-base/0087` | `DUR-101` | `ZenModeHelper` writes no `zen_mode_config_etag` when the configuration's user changes; it notifies the observers of the setting instead. The etag hashes the condition state and the activation times of each rule, which differ between the owner and a decoy with the same rules | type-checked, `typecheck: OK` with 0 errors, `FAILED` with `TC_PROBE_ALL=1`; no test; not run |
| `frameworks-base/0088` | `DUR-186` | Changes what runs in a decoy session. The quiesce no longer freezes the media provider of a quiesced user (`StorageManagerInternal.isExternalStorageService`): it serves that user's storage over FUSE, and every process that touched it blocked. `AnrHelper` reports no ANR for a process whose freeze the quiesce holds | type-checked as above; `quiesceLeavesTheStorageServiceRunning` added to `RealUserQuiescerTest`, not compiled, not run |
| `frameworks-base/0089` | `DUR-101` | `ZenModeHelper.setZenModeSetting` writes nothing when `zen_mode` already holds the value. `evaluateZenModeLocked` writes it at every user switch; after a real change of the setting (which leaves it preserved in restore) the system writing the same value clears that flag, which SettingsProvider counts as an update (`SettingsState.Setting.update`, `shouldPreserveSetting`) and logs as `update zen_mode` with a new setting id. Measured on emulator `2026121801` (2026-12-20, `dumpsys settings`): after `set_dnd priority` and `off` the setting read `_id:195` without `notPreservedInRestore`; one switch to user 11 and back wrote `update zen_mode` and left `_id:196` with the flag; a second switch pair without a change in between wrote nothing. `0087` removed the etag write; this removes the one left | type-checked (1 file), `typecheck: OK`, `FAILED` with `TC_PROBE_ALL=1`; `git apply --check` on the build tree; `check-defects.py` `OK`; no test (the class needs the Android runtime); landed 2026-12-20 on the emulator tree and the build tree, not built or run |

## Fix 2026-12-22: the two calls of the return-path tests (`frameworks-base/0090`)

`LockSettingsServiceTests` passed two arguments to `verifyPrimaryCredentialNoRouting`, which takes a progress callback
since the early match of the return path, so `FrameworksServicesTests` did not compile. Test code only; both calls pass
`null`. Checked on 2026-12-22: `git apply --check` on the emulator tree (`frameworks/base` at `d0671f8fcaba`); `javac` of
the one file against the header jars of `out-emulator` reports `cannot be applied` at lines 652 and 669 without the patch
and at neither with it (other symbols stay unresolved, the module's libraries are not built). Landed on the emulator tree
on 2026-12-22 (owner; head `frameworks/base` `c8129b147191`). The module build of that day reports no error in this
file and fails on `AppProfilesControllerTest` (`privacy/app-profiles`, `0027`); no test run.

## Fix 2026-12-22: the set-up of two upstream test classes (`frameworks-base/0091`)

The first run of the classes that the patches touch (emulator, 2026-12-22): `LockSettingsShellCommandTest` failed 17 of
17, since it mocks the package-private `LockSettingsStorage` that `0001` added to the command (needs a shared class
loader), and `UserControllerTest` crashed on `LocalServices.getService(ActivityManagerInternal.class)` in a test that
did not register it, which ends the whole class. Test code only. Landed on the emulator tree on 2026-12-22 (owner; `git
am`, head `frameworks/base` `dced181ac949`).

## Fix 2026-12-22: the clock offset of the job store per store (`frameworks-base/0092`)

`JobStoreTest` failed 1 to 7 of 31 tests in 7 of 8 runs on the emulator (2026-12-22), and `testClearJobs_singleFile`
passed 3 of 3 runs alone. `0081` keeps the difference between the wall clock and the elapsed clock in a `static` field,
so a second `JobStore` of the process wrote with the offset that an earlier one had read; the restored delay and
deadline came out 1 ms off (measured with a temporary line in the failure message of the test), and `JobInfo` compares
the delay exactly. The system server holds one `JobStore`, where the offset behaves as before. `0092` makes the field
and the method members of the store. Landed on the emulator tree on 2026-12-22 (owner; `git am`, head `frameworks/base` `2256cbab46c5`). The module
built and `JobStoreTest` passed 31 of 31 in 8 of 8 runs on the emulator (image `2026121801`).

## The country without a SIM and the no-content notice (DUR-187, DUR-188)

Written on 2026-12-27 on `packages/apps/Settings` `8d0d1ae0f238` in `.worktrees/duress-footer`, after `lynx`
`2026122701` without a SIM showed an empty set-up page. Landed on the emulator tree and on the build tree of the phones on
2026-12-28, in no image.

| Patch | Row | Change | Checked |
| --- | --- | --- | --- |
| `packages-apps-settings/0075` | `DUR-187` | the set-up takes the SIM's country, else that of the mobile network (`getNetworkCountryIso`, which answers without a SIM), else the language's | `typecheck-decoy-setup.sh`: `head` exit 0, the control fails; `deviceCountryTakesTheNetworkWithoutSim` passes on the host and fails when the network is ignored; `aMailLoginHoldsTheAddressTheServerAndACopyOfThePassword` of the same class cannot run there, with or without the patch (`ClassFormatError`: `MailLogin` comes from a header jar) |
| `packages-apps-settings/0076` | `DUR-188` | the no-content path gives the page's list an empty adapter; title and notice are the header of that list and were not drawn | the same type check; no test reaches the drawing; not run |
| `packages-apps-settings/0077` | `DUR-188` | where the phone's country has no content, the page offers a country with content and warns about the difference (ADR-546) | written on the emulator tree (`packages/apps/Settings` `47afceed5f83`), where `0075` to `0077` apply in order; `javac` adds no error and finds a planted one; no test has run, not seen on a screen |

## The exit on the scene container, 2026-12-28 (`frameworks-base/0093` to `0103`, ADR-551)

Written on `2026121600`; findings `REB-26` and `REB-29` to `REB-35` of the upstream move review.

| Patch | Finding | What it does |
| --- | --- | --- |
| `0093` | `REB-29` | the hide of the lock screen waits while an authorized switch is in flight |
| `0094` | `REB-31` | an authorized switch passes the wait for the bouncer |
| `0095` | `REB-26` | the grant is redeemed before the unlock is published |
| `0096` | `REB-32` | no presence of the owner is reported for a duress credential |
| `0097` | `REB-30` | the opened user is told of the unlock |
| `0098` | `REB-26` | a switch without a credential check unlocks once, for its target |
| `0099` | `REB-26` | the exit keeps its two users over the user change |
| `0100` | `REB-26` | the exit runs and ends as usual, after the first frame of the stage |
| `0101` | `REB-33` | the display wakes for a finger that opens another user |
| `0102` | `REB-26` | every lock ends the exit |
| `0103` | `REB-35` | the return passes a lockdown of the owner |

`git am` applies the series; type-checked in part against the classes of the old base, not built, not run.

## The Weaver slot of the duress dummy, 2026-12-28 (`frameworks-base/0104` and `0105`, `REB-36`)

The dummy of ADR-040 holds a slot that no protector records, and `refreshActiveSlots` dropped its mark at the first
Weaver use after a reboot, so a later credential could take the slot. `getUsedWeaverSlots` now counts it, and a dummy
whose slot a protector holds is enrolled again in a free one at boot. Two host tests are written; the test storage now
redirects the dummy file. Not type-checked, not built, not run.

## The decoy PIN on the second factor screen, 2026-12-28 (`frameworks-base/0106` and `0107`, ADR-553)

The check of the biometric second factor PIN took the decoy PIN as a wrong one. It now runs the decoy route and answers
`PIN_OK`: the owner's software failure is rolled back as on the lock screen (ADR-304) and the auth token of the
fingerprint match is dropped. SystemUI redeems the grant, drops the match without completing it and requests the unlock
of the exit, whose request outlives the restart of the collector at the switch (`0108`). Open: a second factor PIN equal to the decoy PIN unlocks the owner. Two host tests and one
SystemUI test are written; not type-checked, not built, not run.

## A switch that wakes the device, 2026-12-28 (`frameworks-base/0109` and `0110`, `REB-34`)

The exit of a switch from a dark display or a dream woke the device without the unlock mode of a finger. The mediator
now hands that mode with its unlock request, before the wake, and `DeviceUnlockedInteractor` sets it; it is reset at the
next going to sleep, as for an ordinary finger. Three SystemUI tests read or use the request; not run, and the picture
against an ordinary finger is not judged.

## The wallpaper zoom of the stage, 2026-12-28 (`frameworks-base/0111`, `REB-37`)

With `depth_controller_cleanup` on (`cp4a`), the depth controller sends no zoom, and the stage kept zoomOut 1 while the
window manager draws the wallpaper of a home at 0. The stage takes 0 with that cleanup on. Read in source only; one
SystemUI test, not run.

## The pad flight under the scene container, 2026-12-28 (`frameworks-base/0112` and `0113`, `REB-38`)

The hold of the user change during the pad flight (ADR-302) was set only by the pre-hide animation of the old lock
screen. The unlock on the bouncer now marks the flight and clears it when the scenes are idle without the bouncer;
every end of the exit clears it too. One SystemUI test, not run; the timing (`DUR-058`) is not measured on this base.

## A second switch and a lock during a check, 2026-12-28 (`frameworks-base/0114` and `0115`)

- `0114` (`REB-39`): a switch while the stage of the one before was still up kept the picture of the other user's home,
  to be revealed in the new switch. `show` replaces it and undoes a fade; the settling and the release of an earlier
  switch leave the stage alone.
- `0115` (`REB-32`): a lock between the check and its report ended the exit, and the report then cleared the strong auth
  requirements of the owner after a duress PIN. The redeem records whose credential took a grant until the next check.

Two SystemUI tests, not run.

## Waiting actions at a duress unlock, 2026-12-28 (`frameworks-base/0116` and `0117`)

A dismiss action or dismiss callback that waited for the unlock, such as a tapped notification of the owner, ran or was
told of success after a duress or decoy PIN. During an authorized switch the action is cancelled and the callback hears
that the dismissal was cancelled, on the way to the decoy and back (`REB-40`). Two SystemUI tests, not run.

## Second review of the upstream move, 2026-12-28 (`frameworks-base/0118` to `0132`)

One patch per finding of the Gemini review, `REB-41` to `REB-54` and `REB-56`, in this order: `0118` `REB-41`, `0119`
`REB-44`, `0120` `REB-42`, `0121` `REB-49`, `0122` `REB-50`, `0123` `REB-47`, `0124` `REB-48`, `0125` `REB-43`, `0126`
`REB-45`, `0127` `REB-46`, `0128` `REB-51`, `0129` `REB-52`, `0130` `REB-53`, `0131` `REB-54`, `0132` `REB-56`. What each
changes is in its commit message. All apply with `git am` on `2026121600`. Compiled against the classes of the last
build, which is the old base: no new error but one that the old jar causes. No test was compiled or run.

## Third review of the upstream move, 2026-12-28 (`frameworks-base/0133` to `0145`)

Repairs of the second Gemini review of the repairs above (20 findings) and of a reading of those repairs (5). One patch
per group: `0133` `REB-43`, `0134` `REB-48`, `0135` `REB-43`/`51` (SIM lock), `0136` `REB-44`, `0137` `REB-46`, `0138`
`REB-42`/`49`, `0139` `REB-49`/`50`/`52`, `0140` and `0141` `REB-41`, `0142` `REB-54`, `0143` `REB-53`, `0144` a test
that passed on the old code, `0145` the findings of the reading, `0146` what was found missing before the next review
(a release that names no user, a setting that a test left set). `REB-55` is `0068` of `privacy/tripwire`.

All apply with `git am` on `2026121600`. No test was compiled or run. Open:

- A switch request that arrives while the SIM is locked stays active until the next lock (nothing unlocks).
- The type check runs against the classes of the old base and ends `FAILED` there also without these patches. Its new
  errors name types and a signature that the old jar does not hold; files with such errors are barely checked.

## One order for a switch and a lock, 2026-12-28 (`frameworks-base/0147` to `0171`, ADR-555)

Repairs of the third Gemini review (`REB-82` to `REB-100`) and of four defects found while they were written (`REB-101`
to `REB-104`). Every lock request and every authorized switch has a number. SystemUI sends the number of the last lock that
it knows with its report that the keyguard is gone; `KeyguardReportOrder` counts the report only when no later lock was
asked for and no switch is under way, and `AuthorizedSwitchInFlight` keeps the switch as one value. The waiting time of
`0141` (1000 ms) is gone. A switch that does not arrive within 5 s ends as a failed one and locks (ADR-300).

`0147` and `0148` the numbers, `0149` `REB-82`, `0150` `REB-83`, `0151` `REB-84`, `0152` `REB-86`, `0153` `REB-85`,
`0154` `REB-87`, `0155` `REB-88`, `0156` `REB-89`, `0157` `REB-90`, `0158` `REB-91`, `0159` `REB-92`, `0160` `REB-93`,
`0161` `REB-94`, `0162` `REB-96`, `0163` `REB-99`, `0164` `REB-102` and `REB-100`, `0165` comments and what earlier
messages left out, `0166` to `0168` `REB-101`, `0169` a comment, `0170` `REB-103`, `0171` `REB-104`. `REB-97` and
`REB-98` are `0069` of `privacy/tripwire`. `REB-95` is no defect. In order, `0147` to `0171` and that `0069` give the tree of the source
branch. The code comments and the messages name ADR-551, the move that this work belongs to.

An exit of the lock screen that waits for a switch waits, once that switch is given up, until SystemUI has carried out the
lock, however long that takes. The first unlock after a failed switch therefore shows its windows when the lock screen has
gone, not during the animation `[verified-in-source]` (`WindowManagerLockscreenVisibilityInteractor`).

Tests on the host, `test/run.sh <frameworks/base> [<walks>|REB-nn]` (`TESTS="ExitAnswers"` runs one of them):

- `SwitchOrderWalk`: random orders of locks, switches, reports, time-outs and crashes on the real `KeyguardReportOrder` and
  `AuthorizedSwitchInFlight`; `UserController`, the delegate, the window manager and SystemUI around them are a model.
- `HoldNames`: an older switch does not end the hold or the look of a newer one.
- `ExitAnswers`: what an exit and one credential check answer, in fixed orders.
- `TellOrder`: four threads on the real `OrderedCalls`: no call is lost, overtaken or made beside another (`0173`).
- `DeadReports`: reports of a SystemUI that has died, in fixed orders on the real `KeyguardReportOrder` (`0176`, `0177`).

`[measured 2026-12-29]` `SwitchOrderWalk` ran 40,000,000 orders of 30 events without a problem on `0171`. Of 13 changes that break the
two classes on purpose it finds 12; the other, `connected()` without a new number, changes nothing, because the number is
taken when SystemUI disconnects. Not built, not run on a device or an emulator; the unit tests of SystemUI and `services` that these patches change are not compiled before the sync. The type check against the classes of the
old base, with the changed interfaces generated, ends `FAILED` with 6 errors that the round adds: names that the old classes
do not hold (`revealShown`, `onKeyguardServiceRestored`, and `deviceUnlockedInteractor` in two test fixtures). None is in
`services`.

Open:

- A lock that SystemUI starts itself has no number, so an older report can count until its own report arrives.
- A lock request that SystemUI never answers leaves the keyguard counting as showing, and an exit that waits for it asks for
  one more lock each time it has waited 2 s.
- A finger can wait 5 s for a cold decoy, as long as a switch may take: such a switch ends on the lock screen of the decoy.
- A switch to the user who is in front already never arrives and locks after 5 s.
- `REB-88`: SystemUI that starts in the middle of a switch does not know who is left; that exit keeps nothing.
- `REB-89`: a user list that cannot be read at the early report fails the whole check. An early report that is published
  only after a next check has begun is possible for microseconds.
- `REB-91`: the mode of an ordinary finger that is set between the look and the write of the drop is lost.
- `REB-93`: a lock or a new check during the late switch (fast switch off) leaves the device locked.
- `REB-94`: no test reaches the scrim; the upstream tests of it are marked broken.

## The reading of that order, 2026-12-29 (`frameworks-base/0172` to `0183`)

Repairs of the reading of `0147` to `0171` by Gemini, in the design of ADR-555: `0172` `REB-109`, `0173` and `0174` `REB-107`
(`0174` holds the class that `0173` uses, so only the two together compile), `0175` `REB-108`, `0176` `REB-111`, `0177`
`REB-112`, `0178` `REB-110`, `0179` `REB-105`, `0180` `REB-106`, `0181` `REB-115`, `0182` and `0183` `REB-114`. In order,
`0147` to `0183` and `0069` of `privacy/tripwire` give the tree of the source branch.

- What Auto-Reboot, the USB ports and grab detection are told is queued under the lock that decides and told in that order.
- Whether a report ends the wait of a given-up switch is asked when the report counts, not when the receivers hear of it.
- An unlock is asked again where it takes effect: a duress credential whose exit a lock has ended opens nobody.
- A lock request is answered by the lock itself, also on a device that is locked already.

`[measured 2026-12-29]` `SwitchOrderWalk`, now with late notices and reports of a dead SystemUI, ran 40,000,000 orders of 30
events without a problem; the code before fails it for `REB-107`, `REB-108` and `REB-109`. All 18 changes that break these classes on
purpose are found. The type check on the classes of the old base has 4 errors more than on `0171`, names that only the new
base has. Not built, not run; the unit tests of SystemUI and `services` are not compiled.

Open:

- `REB-112`: the report on restricted input has no number, so a late one of a dead SystemUI counts until the next.
- `REB-113`, a mode of a wake that stays when its unlock is not collected, is repaired in `0205`.
- `REB-116`: the old lock screen (scene container off, which no build runs) numbers its reports too early, and an own unlock
  after a given-up switch waits for itself there. Repair it before a build turns the scene container off.

## The three classes around that order, 2026-12-29 (`frameworks-base/0184` to `0193`)

The classes that carry the order had only been read. Each has a test now that runs the real class in random orders of
events, in which another thread crosses it at each call that it makes. The tests found nine defects: `0184` `REB-120`,
`0185` `REB-118`, `0186` `REB-117`, `0187` `REB-119`, `0188` `REB-121`, `0189` and `0191` `REB-122`, `0190` `REB-123`, `0192`
`REB-124`, `0193` `REB-125`. In order, `0147` to `0193` and `0069` of `privacy/tripwire` give the tree of the source branch.

- `test/run-keyguard-delegate.sh <frameworks/base> [<walks>]`: `KeyguardServiceDelegate` with the real `KeyguardReportOrder`,
  `OrderedCalls` and `AuthorizedSwitchInFlight`. No defect.
- `test/run-lockscreen-visibility.sh`: `WindowManagerLockscreenVisibilityManager`. It found `REB-117` to `REB-120`: an exit that
  nobody finished, or finished twice, or that was animated after its end. `REB-120` was in the repair `0182`.
- `test/run-unlock-order.sh`: `DeviceUnlockedInteractor`, `AuthorizedSwitchExit` and the lock requests of
  `DeviceEntryInteractor` on the real coroutines. It found `REB-121`, a lock that is lost when the keyguard is disabled or the
  authentication method changes in the same moment, `REB-122`, a switch whose unlock is applied after a lock (`0189` knew only
  the last of two such unlocks, `0191` knows both), `REB-123`, a request that nobody answers because trust stopped it while
  another lock ran, and `REB-124`, a request that waits for a lock screen that its own decision did not show. `REB-123` and
  `REB-124` were in the repairs of `REB-105` and `REB-115`.
- `test/run.sh`: `SwitchOrderWalk` now runs the exit that `ActivityTaskManagerService` holds as its own code, where it had a
  model of it. It found `REB-125`, a lock screen that is hidden before the exit that is held for it starts.

The second and the third need the Kotlin compiler of an AOSP tree. The third also reads files that the patches do not touch: while
that tree is of an older base, `SOURCES` names a `frameworks/base` of `2026121600`, such as the `src` of a review packet. Two
million orders of the third took 19 minutes beside other runs. The window manager, the system server and the bouncer around the
classes are models. No type check ran on `0184` to `0193`. `0187` leaves two callers out of its message: `onKeyguardGoingAwayRemoteAnimationCancelled` and
`setUsingGoingAwayRemoteAnimation` call `endKeyguardGoingAwayAnimation` too; both were read and keep their behaviour.

Measured on the host, 30 events in each order; nothing was built or run on a device:

| Test | Orders | Problems | Planted errors found |
| --- | --- | --- | --- |
| `KeyguardDelegateWalk` | 20,000,000 | 0 | 17 of 18, one of them by `DeadReports` |
| `LockscreenVisibilityWalk` | 5,000,000 | 0 | 11 of 13 |
| `UnlockOrderWalk` | 2,000,000 | 2 orders, both `REB-126` | 23 of 29, two of them by `ExitAnswers` |
| `SwitchOrderWalk` | 3,000,000 | 0 | 11 of 11 in the held exit |

Not found, so held by reading only:

- Delegate: a "showing" report of another user counts. It fails closed.
- Visibility: a lock screen that shows again leaves the exit, and a cancel ends nothing. Each covers for the other.
- Unlock: the time limit of an unlock request, a request that outlives its exit, a mode that is set after the end of its exit, a
  lock that answers a request from after its status, an open device that answers before its lock screen, and a locked device that
  answers before its lock (`REB-105`).

Open:

- `REB-127` to `REB-130`, found by the reading of `0172` to `0193` on 2026-12-29, are repaired in `0199` to `0203` (next section).
- `REB-118`: an end that comes between the last look of the start and the first frame still finishes an exit that is then
  animated, as upstream.
- `REB-126`: a lock request that trust stops has no answer when the user enters again before the wait for the lock screen
  begins. The open device then counts as locked until the next lock. `UnlockOrderWalk` still shows it, once in some 1,000,000
  orders.
- `REB-121`: a lock of SystemUI itself has no number, so one that is lost in the same way is not made up, as upstream.
- As upstream, a finger or credential of the selected user that crosses a lock can open that user after it. After a SIM lock
  the mode of such a finger is still there, and opens the user when the SIM card is unlocked.

## Repairs of the readings on `2026121600`, 2026-12-29 (`frameworks-base/0194` to `0205`, ADR-558)

The findings of two readings by Gemini (`oblivios-foundation`, `docs/reviews/2026-12-28-upstream-move-review.md`): that of `0172` to
`0193` and that of the whole moved patch layer. Written on `2026121600`, not landed, not built.

| Patch | Finding | Change |
| --- | --- | --- |
| `frameworks-base/0194` | `REB-131` | A failed write of the dummy credential is caught, so `services` compiles and the boot goes on |
| `frameworks-base/0195` | `REB-143` | The dump and the pull of the frame statistics leave out a decoy app |
| `frameworks-base/0196` | `REB-140` | A pending event file of usage stats with the new name of upstream is dated by its wall time |
| `frameworks-base/0197` | `REB-133` | A check of a credential writes no line to the log, so the number of lines does not tell of a decoy |
| `frameworks-base/0198`, `0202` | `REB-132` | A return with the primary credential ends the software lockout of the second factor PIN; `0202` is its comment |
| `frameworks-base/0199` | `REB-128` | Auto-Reboot, the USB ports and grab detection are told that a dead SystemUI counts as locked |
| `frameworks-base/0200` | `REB-130` | An exit that ends while it starts leaves no mark of a keyguard that is going away |
| `frameworks-base/0201` | `REB-129` | An older lock request does not end the wait of a newer one |
| `frameworks-base/0203` | `REB-127` | The question about a switch has three answers; "refused" and an error open nobody |
| `frameworks-base/0204`, `packages-apps-settings/0078` | `REB-149` | The second factor PIN and the decoy PIN cannot be set to the same PIN, on either screen |
| `frameworks-base/0205` | `REB-113` | A switch that cannot open the device, in secure lock device mode or too late, draws no wake |
| `packages-services-mms/0003` | `REB-145` | An MMS of a decoy is not stored in the outbox of the owner |
| `packages-modules-appsearch/0002` | `REB-147` | The index job of a decoy is not written to the job store |

`0203` compares times: SystemUI sends when its check of the credential began, and a switch that was authorized since then without a
grant that can be used is refused. A later check has a later time, so an ordinary PIN after a duress PIN that failed is not refused.

`0204` changes `LockSettingsService` and `ILockSettings` (`isBiometricSecondFactorPin`, which asks for the primary credential).
While the hardware refuses to check the decoy's credential after wrong guesses, the new PIN counts as equal.

Checks on the host `[measured 2026-12-29]`; nothing was run on a device or an emulator:

- `test/run-unlock-order.sh` found `REB-127` and `REB-129` in the code before, and none after. For `REB-113` it knows secure lock
  device mode now, and 640,000 orders of the final code show no problem. `test/run-keyguard-delegate.sh` found `REB-128`, `test/run-lockscreen-visibility.sh` `REB-130`; none after in 100,000
  and 200,000 orders. The runs that fail without each repair are in `docs/quality/proofs.tsv` of the foundation repository.
- `typecheck-duress-frameworks.sh` with `TC_SYSTEMUI_CORE=1`: `typecheck: OK`, and `FAILED` with a planted error. Its classes are
  those of the last build, on the old base, so lines that name something new of `2026121600` are not checked. The tests, Settings, `Mms`
  and `AppSearch` are not compiled.

Open:

- A decoy PIN that is changed inside the decoy, or by the shell command `set-pin`, is not compared with the second factor PIN: a
  refusal there would tell whoever holds the phone the owner's PIN. A pair that was set before `0204` stays. On the second factor
  screen such a PIN opens the owner.
- The refusal of `0204` tells who knows the primary credential of the owner that a PIN is in use (accepted by the owner, 2026-12-29).
- A wipe PIN can equal the second factor PIN, as upstream has it; such a PIN does not wipe there.
- `dumpsys lock_settings` names the users of the rate limiter.
- Two of the three guards of `0205` are only read: the start of secure lock device mode that ends an exit, and the picture of a
  request that comes too late. The walk begins that mode only while nothing is under way, so an error planted in either is
  not found. Not covered by `0205`: the mode ends and starts again before the main thread of SystemUI has seen the end, with
  the finger of a switch in between; the picture of that wake then stays. An unlock that takes effect after the lock of
  that mode and before SystemUI knows the mode stays, as upstream.

### Repairs of the delta review, 2026-12-29 (`frameworks-base/0206` to `0210`)

Gemini read the repairs above. What it found, and `REB-153`, found while its findings were read again:

| Patch | Finding | Change |
| --- | --- | --- |
| `frameworks-base/0206` | `REB-150` | A second factor PIN or wipe credential that could not be compared with the decoy's is refused |
| `frameworks-base/0207` | `REB-151` | The decoy set-up takes a call that never reached Gatekeeper for no answer, not for "differs" |
| `frameworks-base/0208` | `REB-152` | A check whose switch a lock has ended prepares no user and publishes no unlock |
| `frameworks-base/0209`, `0210` | `REB-153` | A check of a credential writes no line in SystemUI and in the classes around it either; a line that only a decoy or an authorized switch causes is written on a debuggable build only (ADR-561, ADR-304 P6) |
| `packages-services-mms/0004` | `REB-155` | The message upgrade is not asked for an MMS of a decoy |
| `packages-modules-appsearch/0003` | `REB-156` | The index job of a user that is gone is not written to the job store |

Checks on the host `[measured 2026-12-29]`; not landed, not built, nothing run on a device or an emulator:

- `test/run-equal-pins.sh <frameworks/base>` runs the two questions that keep the PINs apart against every answer of the
  hardware: four cases failed before, none after.
- `test/run-unlock-order.sh` asks now who is reported present: `REB-152` in about 1 of 100 orders before, none in 320,000 after.
- `test/credential_log_lines.py <frameworks/base>` lists each log line of the check and of the decoy classes that breaks its rule:
  27 before, none after. It names the lines that may stay, with the reason.
- `test/run-decoy-services.sh mms|appsearch <repository>` runs `sendMessage` and `isPersistable` for each kind of user.
- `typecheck-duress-frameworks.sh` with `TC_SYSTEMUI_CORE=1`: `typecheck: OK`. `Mms`, `AppSearch` and the unit tests are not compiled.

Open:

- `SyntheticPasswordManager` has 17 lines, of upstream, for broken secure hardware or a damaged file. They are written once for each
  user that is checked, so twice where a duress check runs.
- Without Weaver an error that Gatekeeper answers itself has the code of a wrong PIN, so it still counts as "differs".
- A lock that arrives within the `userPresent` calls of a check is not covered by `0208` (`0220`, below).

## What a user build writes and names of a switch, 2026-12-30 (`frameworks-base/0211` to `0219`, ADR-568)

Written on `2026121600`; not landed, not built, not run on a device or an emulator. All nine change only what a user build
writes or shows; the system keeps the real type of the decoy for every rule.

| Patch | Finding | Change |
| --- | --- | --- |
| `0211` | `REB-168` | `dumpsys user` and `cmd user list -v` show the decoy as a secondary user |
| `0212` | `REB-169` | The shell, the stored Perfetto list, the atoms and two log lines are told no type of the decoy |
| `0213` | `REB-163` | SystemUI writes no line about a step of any unlock |
| `0214` | `REB-170` | The log buffer of SystemUI names no source of an unlock |
| `0215` | `REB-164` | No line for a silent switch that has to wait |
| `0216` | `REB-173` | No line for a process of the owner that could not be frozen or thawed |
| `0217` | `REB-174` | `check-credential-routing-status` is no command |
| `0218` | `REB-171` | The threads of a switch allow blocking calls and have plain names |
| `0219` | `REB-172` | The window of the stage has the name of its type |

Checks on the host `[measured 2026-12-30]`:

- `test/run-decoy-type-veil.sh <frameworks/base>` compiles the real `UserInfo` and `DecoyTypeVeil` and cuts the counting
  methods out of `UserManagerService`; a device with the decoy and one with a secondary user answer the shell alike.
- `test/switch_traces.py <frameworks/base>` reads the source for the other findings: no run reaches them without a tree.
  `0 tell of a switch or of the decoy`.
- `typecheck-duress-frameworks.sh` against the series before `0211` (tree `a279c1d04e0a`): `typecheck: OK`, and it fails
  with a planted error. The jars are of the old base, so 411 errors are shared by both runs. Unit tests are not compiled.

Open:

- No log of an ordinary and of a duress unlock on a user build has been compared; the lists of both tests were picked by
  reading. Lines of a fingerprint success and the reasons of a lock are those of every unlock and stay.
- The decoy has no `no_sms` and no `no_outgoing_calls` restriction where an added secondary user has them.
- The window of the stage exists only at an authorized switch: a reader who knows the source can still tell.
- What AppOps, the usage statistics and the battery history hold that differs for the decoy type was not read.
- `set-decoy-profile` and `clear-decoy-profile` answer on a user build.
- When `user.list` cannot be written, the file of before stays.
- `REB-175`: the owner's processes are frozen in one go, and each writes an `am_freeze` event (`0222`, below).

## A lock during a check or before a switch, and the freeze lines, 2026-12-30 (`frameworks-base/0220` to `0223`)

Written on `2026121600`; not landed, not built, not run on a device or an emulator.

| Patch | Finding | Change |
| --- | --- | --- |
| `0220`, `0221` | `REB-162` | A credential check during which a lock is carried out opens nobody |
| `0222` | `REB-175` | A user build writes no line of a freeze or a thaw of any process (ADR-568) |
| `0223` | `REB-176` | The lock listener takes the grants of a switch on its own thread, before it posts the lock |

Checks on the host `[measured 2026-12-30]`:

- `test/run-unlock-order.sh <frameworks/base>`: a lock during a check (`REB-162`) and between a grant and its switch
  (`REB-176`) each broke a walk without the change; 8 times 20,000 walks with 0 problems with it.
- `test/switch_traces.py <frameworks/base> REB-175`: 5 lines before, 0 after.
- `typecheck-duress-frameworks.sh` with `TC_SYSTEMUI_CORE=1`: `typecheck: OK`; with `TC_PROBE_ALL=1` it fails. Unit tests are
  not compiled.

Open:

- `adb` on a user build sees that the processes of the owner are frozen: `shell` reads the cgroup of each process
  (`REB-177`). No code of the framework decides that.
- The atom that a freeze sends to statsd, and a trace that runs before the switch.
- Whether a lock can arrive between a finger mint and the start of its switch on a device: not read.
- Whether two credential checks can run at once, where the second clears the mark of the first: not read.

## What the shell and the log are told of the decoy, 2026-12-30 (`frameworks-base/0224` to `0230`)

Written on `2026121600`; not landed, not built, not run on a device or an emulator.

| Patch | Finding | Change |
| --- | --- | --- |
| `0224` | `REB-180` | The Shell app of every user is answered as the shell is (ADR-568) |
| `0225` | `REB-181` | The switcher and the main user answer the shell as with a secondary user in front |
| `0226` | `REB-178` | The user dump prints the decoy's properties as those of an ordinary user |
| `0227` | `REB-179` | The shell is refused a decoy user before its identity is cleared, with or without a decoy |
| `0228` | `REB-186` | A shade that is gone already is hidden without a line on a user build |
| `0229` | `REB-187` | A user build writes no line of the silent switch |
| `0230` | `REB-188` | A user build writes no line of a held up freeze |

Checks on the host `[measured 2026-12-30]`:

- `test/run-decoy-type-veil.sh <frameworks/base>`: a Shell app of another user and the switcher answers each broke a test
  without the change (`REB-180`, `REB-181`); both pass with it.
- `test/switch_traces.py <frameworks/base> <finding>`: `REB-178`, `179` and `186` to `188` each listed their places
  without the change and none with it. These read the source, not the behaviour.
- `typecheck-duress-frameworks.sh`: `typecheck: OK`. Unit tests are not compiled.

Open: whether a creation by the shell, the dump and the log lines behave so on a user build is not run on a device.

## A lock around an authorized switch, 2026-12-30 (`frameworks-base/0231` to `0234`)

Written on `2026121600`; not landed, not built, not run on a device or an emulator.

| Patch | Finding | Change |
| --- | --- | --- |
| `0231` | `REB-183` | SystemUI reports the time of a lock through a new `ILockSettings` method, `dropDecoySwitchAuthorizations`, guarded as the consume calls are; the server clears a mint record that is not newer than the lock |
| `0232` | `REB-184` | A mint carries the start of its credential check; a check that began before a lock gets no grant |
| `0233` | `REB-185` | The end of a check that a lock crossed reports the lock outside the redeem lock |
| `0234` | `REB-182` | A lock during the calls of a redeem keeps the target from being reported present |
| `0237` | `REB-196` | A route that stops waiting closes its early hint: a late one authorizes nothing, or gives the switch up; a check that fails or throws drops what its hint authorized |

A switch that a lock crosses runs on behind the lock screen. `test/run-switch-grants.sh <frameworks/base> [lock | start]`
runs the grant methods of `UserController` cut from the source. `test/run-decoy-route.sh <frameworks/base>` walks the route
of `DecoyProfileHelper` and the return of `ReturnToRealUserHelper` with those locks and a hint thread that is late or
stands inside its authorization. Without `0232` a check from before a lock opens the keyguard; without `0237` a failed
check leaves a grant. Ten planted errors in the guards of `0237` each broke a walk `[measured 2026-12-30]`.

Checks on the host `[measured 2026-12-30]`:

- `test/run-switch-grants.sh`: 14 checks failed without `0231` and `0232`; `OK` with them.
- `test/run-unlock-order.sh`: `REB-182` to `REB-185` each broke a walk without their change; the runs are in
  `docs/quality/proofs.tsv` of the foundation repository.
- `test/run-equal-pins.sh`: `OK`.
- `typecheck-duress-frameworks.sh` with `TC_SYSTEMUI_CORE=1`: `typecheck: OK`; with `TC_PROBE_ALL=1` it fails. Unit tests,
  `UserControllerTest` and `SysuiTestCase` among them, are not compiled.

Open:

- The walk left a user open after a switch that was given up, also without these patches (`REB-190`, `REB-191`): repaired in
  `0235`, next section.
- No run on a device shows that an ordinary duress unlock and return carry out no lock that would drop their own grants.
- A switch whose user cannot start after a lock cleared its mint is not given up at once: the device is locked already,
  and the switch ends at its time limit.
- A lock that arrives while the `userPresent` call itself is under way is not held back.
- A report that fails is not retried: a grant from before the lock stays until its 30 s are over. SystemUI still refuses
  the unlock of the crossed check.
- The lock method is a Binder call on the main thread; not measured.

## A duress report and the check after it, 2026-12-30 (`frameworks-base/0235`)

Written on `2026121600`; not landed, not built, not run on a device or an emulator.

`0235` (`REB-190`, `REB-191`): a new credential check no longer forgets which credential had opened another user. The unlock
of a duress credential that is still on its way to the main thread therefore stays cut off. A check forgets it once it opens
somebody: it takes a grant, finds none to take, or there is no decoy. Before `0235` that report opened the user whose lock
screen took the credential when the next check matched nothing or had not matched yet, also with OK pressed a second time
before the report arrived.

Checks on the host `[measured 2026-12-30]`:

- `test/run.sh`: its stubs were older than `REB-127`, so none of its five tests compiled (`REB-192`); repaired. `ExitAnswers`
  fails 4 checks without `0235` and has none failing with it.
- `test/run-unlock-order.sh`, now with OK pressed a second time (`PRESSED_AGAIN`): without `0235` it leaves the owner open;
  with it one order stays in 1,000,000, `SECURE_LOCK_DEVICE` between the report and its delivery, which the walk models
  without the lock that the service carries out first.
- All five tests of `test/run.sh` pass with `0235`.
- `typecheck-duress-frameworks.sh` on the changed production files: `typecheck: OK`, and `FAILED` on a planted error.
- `AuthorizedSwitchExitTest` and `SysuiTestCase` are changed and not compiled.

Open:

- A report of the duress check that is told to `AuthenticationRepository` only after a later check has opened somebody can
  still count the owner as present.
- A second check ends the exit of the first: OK pressed twice on a duress PIN leaves the device locked (`REB-193`). Whether
  the pad takes a second press there is not read.

## The decoy's profiles, 2026-12-30 (`frameworks-base/0236` and four other projects, ADR-571)

Written on `2026121600`; not landed, not built, not run on a device or an emulator.

Patches: `frameworks-base/0236`, `frameworks-opt-telephony/0003`, `packages-services-mms/0005`,
`packages-services-telephony/0005`, `packages-apps-settings/0079`.

They land together: without one of the three telephony and MMS patches a profile of the decoy reaches what the
owner has, and `0079` does not compile without `0236` (`needs` lines of `round-areas.tsv`).

`privacy/app-profiles/settings-apps/test` compiles `Utils.java`, so it takes `DecoyWorld.java` too, and its made-up
phone gives a profile the id of its parent, as a phone does.

`REB-189`: the decoy was refused every profile but an app slot, while another user may have a Private Space, and the shell
could read the difference. The decoy now has the profiles of any full user, and its profiles are read as the decoy
(`DecoyWorld.holds`, the two `DecoyUsers` copies, the USSD hook):

- No record is kept of them: battery history, switch events in usage statistics, app start records, time of login.
- They reach nothing of the owner: a message store of their own, the stored message methods refused, no SMS or MMS of the
  owner, no USSD request.
- Tripwire treats their apps as those of the decoy.
- Asked for the decoy type, `isUserOfType` says yes for them, except to the shell. In the decoy session the list of users
  to show holds the decoy first and then its profiles.
- The Wallet tile and the storage wizards see the decoy session when it lists two users. `Utils.hasMultipleUsers` of
  Settings counts neither the decoy nor its profiles; in the decoy session it counts them (`packages-apps-settings/0080`,
  `REB-203`).

Contact Scopes stays on the decoy only: a profile has its own contacts, and the space of a second user shows none either.

The message of `0236` says that the stored message methods of `MmsServiceBroker` give a profile of the decoy a store of its
own. They refuse it, as they refuse the decoy.

Checks on the host `[measured 2026-12-30]`:

- `test/run-decoy-world.sh` (new) and `test/run-decoy-type-veil.sh`: pass; both fail without the code.
- `typecheck-duress-frameworks.sh` with `TC_CONTEXT=core/java/android/content/pm/DecoyTypeVeil.java`: `typecheck: OK`;
  with `TC_PROBE_ALL=1` an error in every changed file.
- `javac` on the changed files of the four other projects against the classes of the last build: no new error, and a
  planted one is found in each.

Open:

- No run shows that a Private Space can be set up, locked and opened in the decoy session, or what Settings shows there.
- Gates that ask for a Private Space apply to the decoy's as to any other; not run.

## Repairs of the delta review, 2026-12-30 (`frameworks-base/0238` to `0243`, `packages-apps-settings/0080`)

Written on `2026121600`; not landed, not built, not run on a device or an emulator. The repairs were not read by a
reader.

| Patch | Finding | Change |
| --- | --- | --- |
| `0238` | `REB-197` | The early hint is minted only while its route still waits for it, under the monitor of the hint |
| `0239` | `REB-198` | A redeem that has seen a lock begins no exit |
| `0240` | `REB-199` | The time of the lock of a locked check is taken before the next check can begin |
| `0241` | `REB-200` | A user build writes no log or trace line of the freezer that names a process |
| `0242` | `REB-200` | A user build traces no freeze or unfreeze with its uid |
| `0243` | `REB-201` | The shell's room for a user is asked, with its own identity, under the lock that makes the user |
| `packages-apps-settings/0080` | `REB-203` | In the decoy session the profiles of the decoy count as users of that session |

Checks on the host `[measured 2026-12-30]`: `test/run.sh` (`ExitAnswers`, `TellOrder`, `SwitchOrderWalk`),
`test/run-decoy-route.sh`, `test/run-decoy-type-veil.sh` with `DecoyCreationQuotaTest`, `test/run-decoy-world.sh` and
`test/switch_traces.py` end with no problem; the proofs that each fails without its repair are in
`docs/quality/proofs.tsv` of the foundation repository. `typecheck-duress-frameworks.sh` with `TC_SYSTEMUI_CORE=1`:
`typecheck: OK`, with `TC_PROBE_ALL=1` an error in every changed file.

Left as they are:

- `dumpsys` shell commands of the activity manager still name a frozen process, a failed binder call logs a pid without
  a name, and the atom of a freeze is that of upstream.

## Verification trail

- ADR-042 (design approval, 2026-08-21) — architecture rationale (why
  `FLAG_FULL` not `USER_TYPE_PROFILE_PRIVATE`, why delayed locking must be
  explicitly opted in) lives there, not repeated here.
- ADR-053 (2026-08-26) — Task 1's citation, plus the router correction
  noting Task 1 of 9 landed.
- ADR-054 (2026-08-26) — Task 2's citation, plus adoption of the local-first
  patch-authoring discipline this and all future patches now follow.
- ADR-055 (2026-08-26) — Task 3's citation, plus two process-defect
  findings (a wrong SHA citation; a patch landed mid-build) folded into
  `CONTRIBUTING.md`.
- ADR-056 (2026-08-27) — Tasks 4-6's citation, plus both real builds'
  results (Task 2's and the consolidated one) confirming `0001`-`0007`
  compile together. Tasks 7-9 (emulator validation, physical hardware
  validation, findings) remain not started.
- ADR-058 (2026-08-27) — the second plan's Tasks 1-8 (see below): Task 7 of
  the first plan found the freeze mechanism above (`stopUserWithDelayedLocking`)
  can never succeed for user 0 — a universal AOSP limitation, not a bug in
  this project's own code — and this second plan replaces it with app-level
  quiescing plus a new return path, then validates the whole mechanism on a
  real emulator.

## Landing history

The per-plan landing narratives (second plan, third plan, the swipe, the quiesce and cache fixes, the
closure tasks and their `atest` blockers) are in `HISTORY.md`. They describe the series as it stood
before the squashes and use its patch numbers.

## `0244` to `0247`: an exit a lock can refuse, and no freezer records on user builds

- `0244` (REB-208): the exit is begun in the step that asks whether a lock came, also at the return with the early
  match. Test `test/LockCrossing.java` through `test/run.sh`.
- `0245` to `0247` (REB-210, REB-211, REB-218): the freeze atom, the zram writeback records and the compaction records
  are written on debuggable builds only. Test `test/freezer_sinks.py <frameworks/base>`. `test/switch_traces.py` still
  lists the older set of freezer writers.

Type check: no new error. Not read by a second reader, not run on a device.

## `0248` and `0249`: no freeze state for a shell on user builds (REB-219)

- `0248`: the dumps of the activity manager, the error and dropbox report, the freezer snapshot of perfetto and
  `am isfrozen` for the quiesced user write no freeze or compaction state on a user build.
- `0249`: `isProcessFrozen` and `getUidFrozenState` answer a shell "not frozen" on a user build.
- Test `test/freezer_sinks.py <frameworks/base>`: 25 places on the code without the two patches, none with them.

Type check: no new error. Not read by a second reader, not run on a device. Open then: a `meminfo` of a frozen process still
holds the summary only, a registered frozen-state listener is told of a later change, an exit record keeps a freezer
reason (REB-221), and a shell reads `cgroup.freeze` from the kernel (REB-177).

## `0250`: no app is told of a freeze on a user build (REB-226)

- On a user build `registerUidFrozenStateChangedCallback` registers nothing for an app or a shell, and
  `getUidFrozenState` and `isProcessFrozen` answer them "not frozen". System uids are answered as before: alarms,
  connectivity and Bluetooth need the state. CTS tests of the frozen state fail on such a build.
- Test `test/run-freeze-told.sh <frameworks/base>` (7 problems before, none after); `test/freezer_sinks.py` asks the
  same gate of the three calls.

Type check: no new error. Not read by a second reader, not run on a device. This hides the state from apps. A shell
reads it from the cgroup files (REB-177), and the form of some dumps tells it too; that is not changed (REB-232, owner,
2026-12-31).

## Move to `2026122600` (2026-12-31, ADR-574)

`0098`, `0102`, `0125`, `0147`, `0179`, `0205` and `0213` conflicted with upstream and are resolved by hand. The
sections above name the tag they were written on.

The first compile of the moved patches (`lynx`, 2027-01-01) failed on upstream changes that no conflict showed.
`frameworks-base` `0251` uses `@Hide` where upstream's API check refuses the javadoc tag; `0252` reads the uid of a
window with `getUid`, as `mOwnerUid` is gone; `packages-apps-settings` `0081` keeps the credential over a configuration
change through the custom pair, as the activity is a `FragmentActivity` now. The fixes of that compile, here and in the
packages that name `2027-01-01`, are on the server branches `oblivios-2026122600`; not compiled yet.

- Both lock branches of `DeviceUnlockedInteractor` lock through upstream's `markLocked()`, which also schedules the
  new `KeyguardGc`.
- `KeyguardStateCallbackInteractor` takes upstream's lock around its callbacks. A new callback gets the last report
  that was sent, with its user and lock request, and gets none before the first one. Before the move it got a report
  computed at registration.

Not compiled, not run.

## `0253` and `0254`: a frozen launcher holds the transitions of a switch (DUR-192, DUR-194)

A duress switch froze the owner's launcher while its window was the navigation bar: no transition of the switch ended.
A home start for the incoming user before its tasks were in front waited for a cold launcher inside the switch
transition.

- `0253`: the process that owns the navigation bar is frozen once the bar is gone, checked every 100 ms, at the latest
  after 10 s. A late freeze that fails is not recorded as a failed quiesce.
- `0254`: no home start for the incoming user of an authorized switch until `switchUser` has put its tasks in front.
  A start refused meanwhile counts as a home in front, so a switch with nothing to restore still starts or defers it.
- Test `test/run-frozen-launcher.sh <frameworks/base>`: fails without either patch, `OK` with both.

Type check: no new error. Not read by a second reader, not run on a device. That the launcher removes its bar by itself
is an assumption.

## `0255`: no line at a held-back finger token (DUR-092)

Upstream writes a line when it holds back the token of a finger match until the second factor PIN. Only the ordinary
finger comes there, so the log told it apart from the duress finger. The line is gone (ADR-578). Not run on a device.

## `0256`: the duress finger is felt (DUR-195)

The duress finger is answered with a success for no user (`USER_NULL`), which the keyguard drops, so on `lynx`
`2027010101` it alone played no haptic. `KeyguardUpdateMonitor` reports that case to its callbacks apart, unlocks and
trusts nothing, and `DeviceEntryHapticsInteractor` plays the haptic of an accepted finger, behind the same filter.
`test/run-routed-finger-haptic.sh <frameworks/base>` fails without the keyguard part and passes with it; the haptics
flow is type-checked and not run. Not landed, not run on a device. The button that turns into a padlock (DUR-196) is
not part of it.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/frameworks-base/0009-user-switcher-reads-user-before-lock.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0011-release-stage-on-drawn-home.patch` | `patches/frameworks-base/0005-switch-stage-and-launcher-look.patch` |
| `patches/frameworks-base/0012-decoy-home-gets-owner-layout.patch` | `patches/frameworks-base/0005-switch-stage-and-launcher-look.patch` |
| `patches/frameworks-base/0014-stage-release-ignores-first-window-drawn.patch` | `patches/frameworks-base/0005-switch-stage-and-launcher-look.patch` |
| `patches/frameworks-base/0016-layout-export-with-timeout.patch` | `patches/frameworks-base/0005-switch-stage-and-launcher-look.patch` |
| `patches/frameworks-base/0017-reveal-home-picture-on-both-exits.patch` | `patches/frameworks-base/0013-stage-shows-incoming-home.patch` |
| `patches/frameworks-base/0020-resolve-stored-picture-on-disk-thread.patch` | `patches/frameworks-base/0019-store-decoy-home-picture.patch` |
| `patches/frameworks-base/0021-decoy-home-releases-stage.patch` | `patches/frameworks-base/0005-switch-stage-and-launcher-look.patch` |
| `patches/frameworks-base/0022-translucent-stage-window.patch` | `patches/frameworks-base/0015-stage-black-without-wallpaper.patch` |
| `patches/frameworks-base/0024-stage-uses-wrap-to-bitmap.patch` | `patches/frameworks-base/0013-stage-shows-incoming-home.patch` |
| `patches/frameworks-base/0027-decoy-keeps-creation-as-login-time.patch` | `patches/frameworks-base/0025-switch-leaves-no-user-record-time.patch` |
| `patches/frameworks-base/0035-kept-handle-at-surface-position.patch` | `patches/frameworks-base/0033-keep-gesture-handle-through-switch.patch` |
| `patches/frameworks-base/0036-keep-return-handle-after-hold.patch` | `patches/frameworks-base/0033-keep-gesture-handle-through-switch.patch` |
| `patches/frameworks-base/0037-kept-handle-in-overlay-container.patch` | `patches/frameworks-base/0033-keep-gesture-handle-through-switch.patch` |
| `patches/frameworks-base/0038-hide-keyguard-at-end-of-hold.patch` | `patches/frameworks-base/0006-stage-life-and-keyguard-exit.patch` |
| `patches/frameworks-base/0041-never-sample-region-without-stop-layer.patch` | - |
| `patches/frameworks-base/0043-sample-regions-as-upstream.patch` | - |
| `patches/frameworks-base/0044-hold-only-on-user-switching.patch` | `patches/frameworks-base/0042-systemui-takes-user-change-after-pad-flight.patch` |
| `patches/frameworks-base/0047-restart-fingerprint-after-refused-finger.patch` | `patches/frameworks-base/0046-fewer-traces-from-finger-and-switch.patch` |
| `patches/frameworks-base/0054-decoy-can-place-calls.patch` | `patches/frameworks-base/0052-decoy-own-message-store.patch` |
| `patches/frameworks-base/0059-tighten-decoy-usage-row-checks.patch` | `patches/frameworks-base/0058-usage-stats-takes-decoy-restore.patch` |
| `patches/frameworks-base/0060-decoy-usage-file-may-end-on-last-use.patch` | `patches/frameworks-base/0058-usage-stats-takes-decoy-restore.patch` |
| `patches/frameworks-base/0066-app-ops-takes-ops-of-real-call.patch` | `patches/frameworks-base/0062-app-ops-takes-decoy-past-accesses.patch` |
| `patches/frameworks-base/0069-name-earlier-boot-usage-hook.patch` | `patches/frameworks-base/0057-pending-usage-events-not-future-dated.patch` |
| `patches/frameworks-base/0072-settings-mirror-removes-decoy-only-key.patch` | `patches/frameworks-base/0003-mirror-settings-and-wallpaper-to-decoy.patch` |
| `patches/frameworks-base/0090-pass-callback-in-return-route-tests.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0092-job-store-offset-per-store.patch` | `patches/frameworks-base/0081-job-store-single-clock-offset.patch` |
| `patches/frameworks-base/0101-wake-the-display-for-a-switch.patch` | `patches/frameworks-base/0098-unlock-a-switch-without-a-check.patch` |
| `patches/frameworks-base/0105-name-the-decision-in-the-slot-comments.patch` | `patches/frameworks-base/0104-keep-the-slot-of-the-duress-dummy.patch` |
| `patches/frameworks-base/0113-drop-the-pad-flight-mark-with-the-exit.patch` | `patches/frameworks-base/0112-hold-the-user-change-for-the-pad-flight.patch` |
| `patches/frameworks-base/0123-mark-the-second-factor-screen-as-switched.patch` | `patches/frameworks-base/0108-ask-the-exit-for-the-second-factor-unlock.patch` |
| `patches/frameworks-base/0132-cancel-the-wait-of-an-earlier-pad-flight.patch` | `patches/frameworks-base/0112-hold-the-user-change-for-the-pad-flight.patch` |
| `patches/frameworks-base/0148-number-a-new-systemui-apart-from-a-lock.patch` | `patches/frameworks-base/0147-number-the-locks-and-the-switches.patch` |
| `patches/frameworks-base/0155-take-the-outgoing-user-from-the-tracker.patch` | `patches/frameworks-base/0138-keep-the-exit-pair-in-one-state.patch` |
| `patches/frameworks-base/0169-name-the-decision-at-a-held-exit.patch` | `patches/frameworks-base/0166-ask-which-switch-an-exit-awaits.patch` |
| `patches/frameworks-base/0177-lock-nobody-for-a-systemui-that-has-died.patch` | `patches/frameworks-base/0170-count-no-report-of-a-systemui-that-is-gone.patch` |
| `patches/frameworks-base/0181-answer-a-lock-without-a-lock-screen.patch` | `patches/frameworks-base/0179-answer-a-lock-only-once-it-is-carried-out.patch` |
| `patches/frameworks-base/0184-let-one-owner-finish-each-exit.patch` | `patches/frameworks-base/0182-finish-an-exit-once-when-its-end-is-first.patch` |
| `patches/frameworks-base/0190-answer-a-lock-that-trust-has-stopped.patch` | `patches/frameworks-base/0179-answer-a-lock-only-once-it-is-carried-out.patch` |
| `patches/frameworks-base/0191-know-every-unlock-of-a-switch.patch` | `patches/frameworks-base/0189-open-nobody-for-a-switch-that-a-lock-ended.patch` |
| `patches/frameworks-base/0196-read-the-boot-of-a-pending-event-file.patch` | `patches/frameworks-base/0057-pending-usage-events-not-future-dated.patch` |
| `patches/frameworks-base/0201-older-lock-request-ends-no-newer-wait.patch` | `patches/frameworks-base/0179-answer-a-lock-only-once-it-is-carried-out.patch` |
| `patches/frameworks-base/0202-say-what-a-return-ends.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0206-refuse-a-pin-that-could-not-be-compared.patch` | `patches/frameworks-base/0204-refuse-equal-second-factor-and-decoy-pins.patch` |
| `patches/frameworks-base/0215-log-no-queued-silent-switch.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0217-give-no-routing-status-command.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0221-count-a-lock-during-a-check-only.patch` | `patches/frameworks-base/0220-open-nobody-after-a-lock-in-a-check.patch` |
| `patches/frameworks-base/0224-veil-the-type-for-every-shell-user.patch` | `patches/frameworks-base/0212-tell-no-type-of-the-decoy-outside-the-system.patch` |
| `patches/frameworks-base/0225-answer-the-switcher-as-with-a-secondary.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0226-dump-the-decoy-properties-as-ordinary.patch` | `patches/frameworks-base/0211-show-the-decoy-as-secondary-in-the-user-dump.patch` |
| `patches/frameworks-base/0229-log-no-silent-switch-in-a-user-build.patch` | `patches/frameworks-base/0001-decoy-user-type-and-routing.patch` |
| `patches/frameworks-base/0234-report-nobody-present-after-a-lock.patch` | `patches/frameworks-base/0156-give-one-check-one-answer.patch` |
| `patches/frameworks-base/0250-tell-no-app-of-a-freeze.patch` | `patches/frameworks-base/0249-tell-a-shell-of-no-freeze.patch` |
| `patches/frameworks-base/0252-read-window-owner-through-getuid.patch` | `patches/frameworks-base/0033-keep-gesture-handle-through-switch.patch` |
| `patches/frameworks-opt-telephony/0002-unreadable-user-is-decoy-for-messages.patch` | `patches/frameworks-opt-telephony/0001-keep-owner-messages-and-sim-from-decoy.patch` |
| `patches/packages-apps-deskclock/0002-clock-provider-stays-unexported.patch` | `patches/packages-apps-deskclock/0001-let-system-write-clock-alarms.patch` |
| `patches/packages-apps-deskclock/0003-export-clock-provider-behind-permission.patch` | `patches/packages-apps-deskclock/0001-let-system-write-clock-alarms.patch` |
| `patches/packages-apps-settings/0003-second-credential-may-be-password.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0004-choose-and-remove-duress-finger.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0005-warn-when-decoy-pin-length-differs.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0006-seed-decoy-before-pin-and-resume.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0010-decoy-person-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0011-decoy-home-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0012-decoy-week-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0013-decoy-people-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0014-decoy-money-and-phone-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0015-decoy-who-may-look-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0016-decoy-app-picker-screen.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0017-decoy-camera-photo-picker.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0018-decoy-mailbox-row.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0020-question-rows-from-answers-holder.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0023-review-picture-ringtone-layout-counts.patch` | `patches/packages-apps-settings/0022-review-decoy-before-pin.patch` |
| `patches/packages-apps-settings/0025-ask-credential-after-photo-picker.patch` | `patches/packages-apps-settings/0019-start-decoy-questions-from-setup.patch` |
| `patches/packages-apps-settings/0027-write-decoy-apps-ringtone-dictionary.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0028-write-decoy-alarms-switched-off.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0029-write-decoy-sms.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0030-write-decoy-group-messages-and-dates.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0031-roll-call-log-forward-at-start.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0032-decoy-adds-saved-networks-at-first-start.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0035-write-chosen-photos-in-camera-shape.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0037-make-orientation-test-able-to-fail.patch` | `patches/packages-apps-settings/0036-test-photo-rewrite-segment-checks.patch` |
| `patches/packages-apps-settings/0038-draw-decoy-screenshots-like-system.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0048-call-use-follows-real-call.patch` | `patches/packages-apps-settings/0047-rolled-calls-bring-app-use-and-access.patch` |
| `patches/packages-apps-settings/0049-test-call-use-per-call-kind.patch` | `patches/packages-apps-settings/0047-rolled-calls-bring-app-use-and-access.patch` |
| `patches/packages-apps-settings/0051-name-content-generator-build-hook.patch` | `patches/packages-apps-settings/0008-link-decoy-content-generator.patch` |
| `patches/packages-apps-settings/0052-roll-forward-drops-accesses-before-floor.patch` | `patches/packages-apps-settings/0047-rolled-calls-bring-app-use-and-access.patch` |
| `patches/packages-apps-settings/0056-finger-dialog-field-and-error-line.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0057-finger-field-default-typeface.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0059-finger-list-stock-rows.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0060-remove-duress-explains-finger.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-apps-settings/0062-one-line-choice-rows-lose-height.patch` | `patches/packages-apps-settings/0058-setup-lists-pickers-and-labels.patch` |
| `patches/packages-apps-settings/0070-restore-write-sms-default.patch` | `patches/packages-apps-settings/0064-hold-sms-calendar-permissions-for-seeding.patch` |
| `patches/packages-apps-settings/0071-keep-picked-app-without-version-name.patch` | `patches/packages-apps-settings/0022-review-decoy-before-pin.patch` |
| `patches/packages-apps-settings/0072-screenshots-in-persona-language.patch` | `patches/packages-apps-settings/0026-write-decoy-contacts-calls-calendar.patch` |
| `patches/packages-apps-settings/0075-take-network-country-without-sim.patch` | `patches/packages-apps-settings/0009-decoy-setup-answers-holder.patch` |
| `patches/packages-apps-settings/0081-keep-credential-through-custom-instance.patch` | `patches/packages-apps-settings/0002-duress-setup-flow-and-screens.patch` |
| `patches/packages-modules-appsearch/0003-persist-no-index-job-of-a-removed-user.patch` | `patches/packages-modules-appsearch/0001-indexer-jobs-not-persisted.patch` |
| `patches/packages-modules-wifi/0002-read-decoy-type-with-is-user-of-type.patch` | `patches/packages-modules-wifi/0001-keep-owner-wifi-running-at-switch.patch` |
| `patches/packages-modules-wifi/0005-decoy-network-by-creator.patch` | `patches/packages-modules-wifi/0004-keep-owner-networks-from-decoy.patch` |
| `patches/packages-modules-wifi/0007-log-unreadable-type-on-debug-only.patch` | `patches/packages-modules-wifi/0004-keep-owner-networks-from-decoy.patch` |
| `patches/packages-modules-wifi/0009-wifi-build-properties-for-log-names.patch` | `patches/packages-modules-wifi/0004-keep-owner-networks-from-decoy.patch` |
| `patches/packages-services-telecomm/0003-log-unreadable-user-on-debug-only.patch` | `patches/packages-services-telecomm/0002-decoy-calls-stay-in-own-log.patch` |
| `patches/packages-services-telecomm/0005-build-type-where-no-debuggable-field.patch` | `patches/packages-services-telecomm/0002-decoy-calls-stay-in-own-log.patch` |
| `patches/packages-services-telephony/0004-name-ussd-decoy-hook.patch` | `patches/packages-services-telephony/0001-no-ussd-for-decoy.patch` |
