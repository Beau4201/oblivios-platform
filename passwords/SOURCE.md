# Passwords app — Source Provenance

**Tree state (2026-12-28):** every patch file of this package and the app are on the emulator tree and on the build tree of the
phones, and in `lynx` image `2026122701` except `frameworks-base/0002` and `0003` (landed 2026-12-28), which are in no image. A "not landed"
below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

ADR-185. The local password manager of FreeholdOS: the app `PasswordsApp` (`app/`, Kotlin and Compose), the prebuilt Rust core
`libvault_core` (`core/`, built from `freeholdos-services/vault-core`, see `core/SOURCE.md`), the autofill service and the credential
provider service of the app, and two patches that make it part of the image and its default provider.

State: **landed on the build server and built as modules (2026-10-23); not on a device.**

## Patches

Authored in a disposable worktree (`.worktrees/passwords-authored/`, gitignored) that holds only the fetched files, read-only from the
build-server trees, as the repository rules require; exported with `git format-patch`.

| Tree | Baseline HEAD | Blob of the modified file at that HEAD | Patch | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `vendor/adevtool` | `e4aca7568bc7` | `config/mk/google_devices/common/device-common.mk` `fe456150e5c6` | `vendor-adevtool/0001` | `PRODUCT_PACKAGES += PasswordsApp` on every Pixel target, in the common file like AirPods and the Data Map. The module is defined in `vendor/freeholdos/passwords`. |
| `frameworks/base` | `3a3e6af27a53` | `core/res/res/values/config.xml` `9124ee97ec80` | `frameworks-base/0001` | Three resource values name the app as default: `config_defaultAutofillService`, `config_enabledCredentialProviderService` and `config_primaryCredentialProviderService` (read in `SettingsProvider.java` and `AutofillManagerServiceImpl.java` of the same tree). |
| `build/make` | `20bda264ec71` | `target/product/media_system.mk` `424844a` | `build-make/0001` | `PRODUCT_PACKAGES += PasswordsApp` next to `Seedvault`, so every product has the app, the emulator's `sdk_phone64_x86_64` included (it inherits `media_system.mk` through `generic_system.mk`, read in the tree, not measured on a built product). Written 2026-12-06 in the disposable repository `.worktrees/emu-passwords`, not landed. Needs the x86_64 core below. |

Both patches were checked with `git apply --check` against the live trees on 2026-10-22; nothing was changed there. The `vendor/adevtool` patch was authored on `fe4c53c7b8c8` first and re-authored on 2026-10-22 on `e4aca7568bc7` (the Compartments commit that added `exitd` and `ExitApp` to the same file moved the hunk); a later commit in that tree needs the same again.

## Landing

Landed on the build server on 2026-10-23, on the owner's word for the `lynx` image, with no build running and the trees clean:

| Tree | Landed as | What |
| --- | --- | --- |
| `vendor/freeholdos/passwords` (new repository, branch `freeholdos-2026100600`) | `7e3ac04` | `app/` and `core/` of this package without `tests/` and `tools/` (91 files); the `sha256sum` of every file equals the package. |
| `vendor/adevtool` | `e333ec2c` (base `e4aca7568bc7`) | patch `vendor-adevtool/0001` by `git am`. The pins `vendor/google_devices/{lynx,stallion}/adevtool-version-check.mk` name it now (the previous files are kept as `adevtool-version-check.mk.pre-passwords`). |
| `frameworks/base` | `94e9f26848c4` (base `3a3e6af27a53`) | patch `frameworks-base/0001` by `git am`. |

Three more commits of `vendor/freeholdos/passwords` landed on 2026-10-26 with `git am` (trees clean, no build running; the authored files were fetched from the server first and their sha256 equalled this repository's earlier state): `6af111a` (the app's own screens out of autofill and the save offer, platform `9448cc8`), `ba763ce` (stock action bar gone, one spacing rhythm, cards in the checkup, user name on the detail screen, motion, inset of the passphrase field, platform `7bc818b`) and `6f7dc25` (every Activity excludes its views from autofill in `SecureActivity`, the save request refuses the app's own package, checkup spacing as in the settings, platform `329c32a`). The sha256 of the 12 touched files equals this repository at `329c32a`; module build exit code 0 (`PasswordsApp`, 1:09 for the last one).

One more commit landed on 2026-10-27 with a copy (tree clean at `6f7dc25`, no build running, a dry-run `rsync -rc` of `app/` and `core/` showed these seven files only): `83cc347` (the biometric switch no longer crashes without an enrolled biometric, the checkup summary is centred, the screens use the framework activity animation, platform `bfac860`). A second dry run afterwards was empty and the tree is clean. Type check on the server passed (40 Kotlin files, 0 errors); not module-built, not on a device.

Two more commits landed on 2026-10-28 with a copy (no build running, a dry-run `rsync -rlc` showed the listed files only, the sha256 of each equals this repository's, tree clean after each commit): `e69aa16` (platform `d2f3eb6`: the classifier reads the HTML attributes that Vanadium sends, `PWM-004`; two files) and `8e42d6c` (platform `bbfd00e`: the fixes of the review of the changes after image `2026102302`, in `docs/reviews/2026-10-post-2302-review.md` of `freeholdos-foundation`; four files). Not module-built and not seen on a device.

One more commit landed on 2026-10-29 with a copy as `ca45395` (tree clean at `8e42d6c`, no build running, a dry-run `rsync -rc` of `app/` showed these files only; the module build of `PasswordsApp` and `ExitApp` passed with exit code 0 and the APK names `mipmap-anydpi-v21/ic_launcher.xml` as its icon): the launcher icon, an adaptive icon with a foreground, a monochrome layer and the ground `system_accent1_100` (`res/mipmap-anydpi/ic_launcher.xml`, `res/drawable/ic_launcher_foreground.xml` and `ic_launcher_monochrome.xml`, and `android:icon` of the manifest); the shield of the owner's choice in two tones of the system accent, so that the icon takes the wallpaper colours (ADR-200, `docs/design/app-logos-2026-10-29.html` of `freeholdos-foundation`). `tools/check-resources.py` names the two layers as hand-drawn and no longer takes them for icons missing from `icons.txt`.
One more commit landed on 2026-10-29 with a copy as `989f78b` (tree clean at `ca45395`, no build running, a dry-run `rsync -rlc` of `app/` and `core/` showed `FillPlanner.kt`, `Origin.kt` and `PasswordsAutofillService.kt` only, the sha256 of each equals this repository's, tree clean after the commit): an app of the system image gets no fill and no save, and an app's form is offered for saving only with a username field (`PWM-023`); module-built the same day. A further commit the same day, `80d4ae8` (no save offer when the domain index has an account for the site or app, ADR-202; a dry-run `rsync -rlc` showed `FillPlanner.kt` and `PasswordsAutofillService.kt` only, sha256 equal, tree clean after the commit), module-built with exit code 0 at 17:19. A third commit the same day, `974fa92` (switching tabs is a fade through and the tab bar is drawn by the host and stays; a dry-run `rsync -rlc` showed `ListScreens.kt`, `OtherScreens.kt`, `PasswordsRoot.kt` and `Widgets.kt` only, sha256 equal, tree clean after the commit), module-built with exit code 0 at 17:26 (`PasswordsApp.apk` `353b02b1...`). A fourth commit the same day, `fbe89c9` (the launcher icon is a password field in fixed greys, ADR-203; a dry-run `rsync -rlc` showed `ic_launcher_background.xml` (new), `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml` and `mipmap-anydpi/ic_launcher.xml` only, sha256 equal, tree clean after the commit), module-built with exit code 0 at 17:56; the APK holds the four launcher files.

One more commit landed on 2026-11-03 with a copy as `263f237` (tree clean at `7663544`, no build running, a dry-run `rsync -rlc --exclude tests --exclude tools` of `app/` showed `LockPolicy.kt`, `SessionManager.kt` and `AppController.kt` only, the sha256 of each equals this repository's at `2b6447c`, tree clean after the commit, a second dry run empty): the confirmation window of 60 seconds after an unlock or a confirmation (ADR-215, `PWM-025`). Host checks on the build server pass (12 classes), the type check passed on the same source (44 Kotlin files), the 13 `grace:` mutants are killed; not module-built, not on a device.

One more commit landed on 2026-11-04 as `b8221b0` (tree clean at `263f237`, no build running, `git apply --check -p2` then `git apply -p2` of the patch of the platform commit `300efcf`, committer `FreeholdOS Build`, tree clean after the commit, the sha256 of `fill/UnlockFlow.kt`, `fill/PassphraseDialog.kt` and `ui/StartScreens.kt` equal to this repository's): the passphrase prompt of autofill and of the credential provider names why only the passphrase opens the vault (`PWM-026`; the reason of `LockState.NeedsPassphrase` was dropped there, `LockedScreen` showed it). The type check passed on the same source (44 Kotlin files) and fails on a copy with a broken symbol, `check-static.sh` and `check-resources.py` pass; no host check or mutant covers the change (the files are Android-side); not module-built, not on a device.

One more commit landed on 2026-11-05 as `158fdf9` (tree clean at `b8221b0`, no job running, a dry-run `rsync -rlc --exclude tests --exclude tools` of `app/` and `core/` showed `fill/CredentialAuthActivity.kt`, `lock/SessionManager.kt` and `ui/AppController.kt` only, the sha256 of each equals this repository's at `485a5ad`, a second dry run empty): the review findings B9, B12 and B14 (the passphrase button and a biometric lockout end the confirmation, an export-file import confirms first, a credential entry cannot share a `PendingIntent`). The type check and the 12 host check classes passed on a scratch copy on 2026-11-04; not module-built.

The module build (`tools/build/build-passwords-modules.sh` of `freeholdos-foundation`: `libvault_core PasswordsApp ExitApp DataMapApp`, `OFFICIAL_BUILD=true`, ccache) passed with exit code 0 in 10 minutes 22 seconds: Soong parsed both `Android.bp` files, the installed `libvault_core.so` has the SHA-256 of `core/SOURCE.md`, and the APK declares `USE_BIOMETRIC` and `USE_FINGERPRINT` (added by a library), the signature permission `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (androidx) and no network or radio permission. The merged manifest has three exported components of the app (the launcher activity and the two services, each behind its `BIND_*` permission) and one of a library: `androidx.profileinstaller.ProfileInstallReceiver`, behind `android.permission.DUMP`. `check-required-packages.sh` requires `PasswordsApp.apk` and `libvault_core.so` since the same day.

The chips in the strip of the system keyboard (ADR-191, ADR-192; plan `2026-10-22-keyboard-autofill-chips`, written 2026-10-29: `fill/ChipPolicy.kt`, `ChipSettings.kt`, `InlineChips.kt`, the service, `FillAuthActivity` and the two switches in `AppController`) add one dependency, `androidx.autofill_autofill` of the tree's own `prebuilts/sdk/current/androidx` (version 1.4.0-alpha01, the module of `m2repository/androidx/autofill/autofill/1.4.0-alpha01/Android.bp`; `Android.bp` and `tools/compose-classpath.sh` name it). No download, no new permission and no new exported component. They need the LatinIME patch package `keyboard/autofill-chips` to have a source of chips; without it every keyboard shows the system list. Landed on 2026-10-29 as `cefe344` (platform `6e763e1`; tree clean at `fbe89c9`, no build running, a dry-run `rsync -rlc` of `app/` showed these eight files only, the sha256 of each equals this repository's, a second dry run empty) and module-built with `LatinIME` (exit code 0; `PasswordsApp.apk` `2bb8d720...` has `supportsInlineSuggestions` true in `pm_autofill_service.xml`, no new permission, and `ChipPolicy`, `InlineChips` and `InlineSuggestionUi` in its dex). The commit on the server carries the author `beau4201` with an empty e-mail, unlike the earlier build commits; it is not pushed anywhere. Not in an image and not on a device.

The defaults the frameworks patch sets apply when the secure setting is still empty (a new user or a new install): on an existing device the owner picks the app once under Settings, Passwords and accounts.

One more commit landed on 2026-11-03 with `git apply` and `git commit` (tree clean at `cefe344` before, no build running, the sha256 of `app/src/main/kotlin/org/freeholdos/passwords/ui/AppController.kt` equal to this package before the edit): `7663544ec628` (`PWM-014`: the clipboard is cleared 30 seconds after a copy although the platform reports one copy twice). New pure class `core/ClipGuard.kt` (only a change a second or more after our own set counts as a copy of somebody else) and `AppController.copy` uses it; the sha256 of both files equals this package. Checks: `tools/run-host-checks.sh` through `remote.sh host-checks` (12 test classes passed, `ClipGuard` 7 checks), `tools/run-mutations.py "clip:"` (5 of 5 mutants killed), `remote.sh typecheck` (44 Kotlin files, no error). Not built, not on a device (`PWM-014` is to be rerun after the next image). The tests and tools are in this package only, as before.

One more commit landed on 2026-11-09 as `7c98905` (tree clean at `158fdf9`, no build running, `git apply --check -p2` then `git apply -p2` of the patch of the platform commit `8349021`, committer `FreeholdOS Build`, tree clean after the commit; the sha256 of `keys/AndroidKeyGateway.kt` (`026c7e3e…`) and `keys/KeyGateway.kt` (`d85e53a7…`) equal this repository's): `PWM-028`, a locked device no longer makes `biometricsStillValid` throw (Keystore `DEVICE_LOCKED`, seen on `stallion` `2026110503`, `STALLION-009`). The type check passed on a scratch copy (44 Kotlin files) and fails on a copy with a broken symbol; no host check covers the change (the file is Android-side); not module-built, not on a device.

## Emulator image (2026-12-06, ADR-432)

The decoy's vault is made by the app at the set-up, so the emulator image needs the app, and the emulator is x86_64. Two
parts, landed on the build tree on 2026-12-12 and built into the emulator image of that day:

- `core/x86_64/libvault_core.so`, a second prebuilt of the Rust core (hash, size, toolchain and the two-build comparison in
  `core/SOURCE.md`), with `x86_64` enabled in `core/Android.bp` and both libraries checked by `core/check-prebuilt.sh`.
- the `build/make` patch above.

The decoy's set-up skips the vault when the package is missing. No `lynx` image holds these two parts.

`DUR-179` (2026-12-13): the seeding call waits until `Application.onCreate` has run
(`seed/DecoyVaultSeedProvider`, platform commit `07e6160`), as the call that starts the process arrives before it and the
seeding then answered `FAILED`. Vendored into the build tree and the emulator tree the same day with `git am -p2` (head
`96df44d63bff`, from `880d7e19aae1`, tree clean); the file equals this package. Type-checked against the built classes
with a planted-error control; not built.

## Decoy logins of Tripwire (2026-12-23, ADR-473)

On the emulator tree and in emulator image `2026122601`, not run. A new screen under Settings lists the launchable apps of the
user (no browser, no app of the system image); a chosen app gets a made-up login (`tripwire/DecoyLogins`, kept in the file
`tripwire-decoys` beside the vault, so that it is offered without an unlock). The autofill service and the credential
provider offer it to that app only, `fill/DecoyFillActivity` and `CredentialAuthActivity` answer the pick, a save request
with its password is ignored, and `tripwire/TripwireReport` sends each offer and fill to Tripwire by a broadcast to the
system with the identity of the sender. No permission and no exported component is added. The names are a generated copy
of the Dutch table of `freeholdos-services/decoy-content-core` (`tools/gen-decoy-names.py`, `--check` compares).

Checked: 14 host check classes, 7 of 7 `tripwire decoy` mutants (run locally), `check-static.sh`, `check-resources.py`, the
type check (50 Kotlin files). No check runs the services or the screen.

## Stored values that still name an earlier package (PWM-029, 2026-12-27)

On a phone that came from an image of before a rename, the autofill and credential settings of user 0 still named the
old package of this app (`lynx` `2026122701`).

| Patch | Change |
| --- | --- |
| `frameworks-base/0002` | The settings upgrade of `SettingsProvider` rewrites the old project names in the stored values once and removes the four global keys of before the rename. |
| `frameworks-base/0003` | `UpgradeControllerTest` covers the rewrite. |

Written on the files of the emulator tree (`frameworks/base` `8518b07cf1c8`). The provider and its test compile with
`javac` against the build's jars and a planted error is found `[measured]` 2026-12-27. No test has run, not
built; the device row is the proof.

## Not shipped

`app/tests/` (host checks, guard tests) and `app/tools/` (the checks, the type check, the mutation run) stay in this repository.

## Regenerated without Guardian (2026-11-16, ADR-240)

`vendor-adevtool/0001` was regenerated when Guardian left the product: the block that shipped Guardian and every mention of it left `device-common.mk`, so the context of the patch changed. The change is textual. The `index` lines of the changed hunks were removed, because the blob hashes of the new chain exist only after it is landed. The twelve `vendor-adevtool` patches that touch that file apply in landed order with `git am` on an offline skeleton of the file, and the final file equals the old final file minus the Guardian block (checked 2026-11-16). The hashes and landing commits recorded above describe the earlier landing. Not done: landing on a build-server tree, which needs the new blob hashes and the pin update of `adevtool-version-check.mk`.
