# AirPods — Source Provenance

## airpods-core.jar

- Source: `sovereignos-services` commit `b0672be` (`master`, "airpods: refuse names that end in a no-break space or draw nothing"). Re-vendored 2026-10-07 after the independent code review: `AapCodec.isValidName` now refuses a name that starts or ends in a separator such as a no-break space and a name with a Hangul filler or the Braille blank (it accepted names that look empty). Before that, `f1dee3f` of 2026-10-04 added `AirPodsControl`, `ControlReport`, `CallManagementReport` and `setControl`.
- Build command: `./gradlew :airpods-core:clean :airpods-core:test :airpods-core:jar --offline`
  (Java 21 toolchain, zero runtime dependencies: `airpods-core/build.gradle.kts`
  lists only test dependencies). Output `airpods-core-0.1.0-SNAPSHOT.jar`,
  vendored under the name `airpods-core.jar`.
- Tests at that commit: 57 tests, 0 failures (`AapCodecControlsTest` added: the frames of `AIR-180` and `AIR-182`, the ranges, the identifiers, an out-of-range report that stays unrecognised); three mutations of the new code each failed the suite (Task 3 step 5 of the Plan 9 plan).
- SHA-256 (current, re-vendored 2026-12-24): `049c0802a5feb0009dab6711f1043fec9cb9ef6e4c579574318afd1c17021e6f`,
  built twice with equal hashes at `oblivios-services` `ea576f6` (`AapCodec.decodeEarState` reports a pod in an ear when the
  other placement is unknown, `AIR-AUD-01`; `isValidName` refuses a name of only marks and spaces, `AIR-AUD-21`)
  with the command above, twice with the same hash; 57 tests, 0 failures.
- SHA-256 (superseded 2026-11-30, after the `org.freeholdos` -> `org.oblivios` package rename, ADR-224, re-vendored
  2026-11-10): `8658fb35e5c03f4c8741704886a1446e661a2b5abb253b02945aa59e4002f2f8`, built at
  `oblivios-services` `b5e73ab` with the command above, twice with the same hash; same entries as the
  jar below with the prefix mapped; the tests of `./gradlew :airpods-core:test --offline` pass.
- SHA-256 (superseded 2026-11-10, `org.freeholdos` prefix, re-vendored 2026-10-15): `e64df90ea02c567c8df6e71180575bac8254cf441cb34045230603ff9c011d92`, built at
  `freeholdos-services` `615caf8` with the command above, twice with the same hash; same entries as the
  jar below with the prefix mapped; the tests of `./gradlew test --offline` pass.
- SHA-256 of the jar of 2026-10-07 (`org.sovereignos` prefix, superseded): `edd9a799ba7fcf86a9800bf92add1dab17819b0668d09954e3dec9907b08739b` (2026-10-07; the jar of `f1dee3f` was `64f391a2...`).
  Rebuilt from clean a second time with the same command: same hash. 57 tests, 0 failures; the old `AapCodec` fails the new assertions of `AapCodecPlan7bTest.acceptsOnlyReasonableNames`.
- 31 classes in `org/oblivios/airpods/{contracts,platform,state,validation}`;
  class-file major version 65.
- Replaces the jar of 2026-09-29 (`324091f9...`), whose parser decoded an invented format that no AirPods sends.
  Vendored 2026-10-02. Re-vendor whenever `airpods-core` changes, and record the new commit and hash here.

## AirPodsApp (`app/`)

The product app, built by Soong into the images since `2026100102` (the sections below record each
part). It started as an empty scaffold (Plan 3 Task 5, ADR-118).

- `Android.bp`: `android_app` `AirPodsApp`, `privileged`, `sdk_version: "system_current"`, no
  `certificate:` line (release key at signing, never the platform key), no `platform_apis`.
- Permissions of `AndroidManifest.xml`: `BLUETOOTH_CONNECT`,
  `org.oblivios.permission.MANAGE_AIRPODS_IDENTITY`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_CONNECTED_DEVICE` and `START_FOREGROUND_SERVICES_FROM_BACKGROUND`. No network,
  no `BLUETOOTH_PRIVILEGED`, no `START_ACTIVITIES_FROM_BACKGROUND` (removed with the unregistered
  connection sheet of ADR-277, `AIR-AUD-18`).
- Privapp allow-list: `MANAGE_AIRPODS_IDENTITY` and `START_FOREGROUND_SERVICES_FROM_BACKGROUND`.
  `default-permissions-org.oblivios.airpods.xml` grants `BLUETOOTH_CONNECT` (not fixed).
  `hidden-api-whitelisted-app-org.oblivios.airpods.xml` lists this one package.
- Components: only `ConnectionReceiver` is exported; the services, the page activity and the icon
  provider are not. The two services also check the caller (`Callers.enforceSettings`: the system uid
  or the app itself).
- `PRODUCT_PACKAGES` wiring is `patches/vendor-adevtool/0001` (table below). The build resolves
  `AirPodsApp` only when this package is present on the build server under `vendor/`; a change here
  has to be copied there and verified by sha256 before a build.

## AirPodsApp real session (Plan 7A, ADR-124)

`app/src/org/oblivios/airpods/app/`: `AirPodsSocketOpener` (reflection on the hidden `BluetoothDevice#createL2capSocket(int)`, PSM `0x1001`, under the single-package
hidden-API allow-list), `AirPodsSession` (one reader thread, opening frames 200 ms apart, the notification request repeated until battery and listening mode arrived, nine malformed
frames in a row end it), `AirPodsSessionHost` (main-thread owner of the session, retry with backoff, the wait for the page request), `AirPodsSessionService` (foreground service of type
`connectedDevice`), `SessionCommandSink` (typed commands; Off first enables the AirPods' "Allow Off" option; the comfort settings show the written value), `EarDetectionStore` (the value the
phone last wrote, app-private, because this pair never reports it), `AirPodsStateStore.transform` (atomic read-modify-write). Pure logic in `app/src/.../ui/` (`SessionReducer`,
`AirPodsRecognition`, `Backoff`), host checks `tools/run-host-checks.sh` and `tools/run-store-stress.sh` (needs `BUILD_HOST`; runs once with the lock and once without, which must fail).
New permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, and the privileged `START_FOREGROUND_SERVICES_FROM_BACKGROUND` (named in the privapp allow-list).
Built into images `2026100202` to `2026100204` (`2026100204` not flashed at the time of writing). Threat review: the internal record "airpods session threat review" (not published). The codec it uses is `core/airpods-core.jar` (see its section above; frames are documented in the internal record "airpods aap protocol facts" (not published)).

## Probe (`probe/`, Plan 7A task 3)

A debug tool, never in an image: `m AirPodsProbe` builds it, `adb install` installs it on a userdebug device. It opens the accessory channel on the owner's pair and logs frame kinds
(hex, up to 64 bytes, for every opcode except 0x1D, 0x2E, 0x31, 0x0E, 0x10 and 0x11, which carry serial numbers, addresses or keys and are logged as their length only; 0x17 sensor descriptors also carry a serial number and stay at 64 bytes; the 0x53 equalizer frame is printed in full to resend it exactly). It reaches the hidden method only while the owner has set
`hidden_api_blacklist_exemptions` to `Landroid/bluetooth/BluetoothDevice;->createL2capSocket` and the probe process was started afterwards. `cmds` accepts `mode:1..3`, `ca:0|1`, `ear:0|1`
and `raw:<hex>` (a frame as hex without spaces). Used on 2026-10-02 for `AIR-121` to `AIR-123` and on 2026-10-04 for `AIR-179` to `AIR-185` with `tools/aap-capture-table.py` (parses the log into controls and opcodes) and `tools/aap-write-test.sh` (writes one control and reads it back through a new session).

## AirPodsApp native device page provider (Plan 6B, ADR-122)

`app/src/org/oblivios/airpods/ui/` (pure Java, host-tested with `app/test/.../UiLogicCheck.java`: `AirPodsUiState`,
`MetadataEncoder`, `ListeningModeToggles`, `NativePageLayout`, `DebugStateParser`) and
`app/src/org/oblivios/airpods/app/` (Kotlin: state store, command sink, runtime and receiver, debug observer,
metadata writer, icon provider, settings factory, the two bound services). Resources: strings, 12 row icons
generated from the approved design (the project's `tools/design/svg-icons-to-vector-drawables.py`, not published), three
ring artwork PNGs rendered once (`render-airpods-artwork.sh`, `assets/icons/`). Checks: `UiLogicCheck` (ten
mutations killed), `tools/check-no-hardcoded-text.sh`, `tools/check-devicesettings-vendoring.sh`.
Built (`AirPodsApp` compiled by Soong, images `2026100102` to `2026100104`) and seen on a `lynx` with a debug state:
see `AIR-111` to `AIR-115` in the validation matrix. No real AirPods session yet (Plan 6D). The debug input is the
global setting `airpods_debug_state`, read only when `Build.TYPE` is not `user`.
Deploy like `app/`: rsync to `vendor/sovereignos/airpods` (without `patches/` and `.git`), commit there, build.

2026-10-20: ADR-172 (`d135fbe`) was never copied to the build server. `EarDetectionController.kt`, `EarDetectionPolicy.java` and `EarDetectionCheck.java` were copied to `vendor/freeholdos/airpods` (commit `bb99376` there, sha256-identical, nothing else changed). The rest of the server copy differs from this repository only by the SPDX header lines and by references to internal records (the repository copy is the scrubbed one).

## Vendored DeviceSettings contract (`app/src/com/android/settingslib/bluetooth/devicesettings/`)

40 files copied byte-for-byte from `frameworks/base/packages/SettingsLib/src/com/android/settingslib/bluetooth/devicesettings/`
(top-level files only; the Settings-side `data/` and `shared/` packages are not needed), taken from the
tree after the Plan 6A patch (`frameworks/base` `f004903a08af`), so `DeviceSettingContract` carries
`TOGGLE_LABEL_IN_BUTTON`. Why vendored: `SettingsLib` is an `android_library` without `sdk_version`, and
Soong refuses it as a static dependency of the `system_current` `AirPodsApp`
(`build/soong/java/base.go`, `sdkLinkType` check). The AIDL descriptors and parcelable class names must
match Settings' own, so the files keep their package and content. Imports are limited to `android.*`,
`androidx.annotation` and Guava `ImmutableList` (`androidx.annotation_annotation` and `guava` in
`static_libs`). Compiled on the build server on 2026-10-01 (`AirPodsApp` only, 17 steps, exit 0; the
intermediate `javac` jar holds 75 `devicesettings` entries including the generated AIDL interfaces,
the `kotlin` jar 17; R8 removes them from the APK until a component uses them).
Drift check: `BUILD_HOST=<user@host> tools/check-devicesettings-vendoring.sh` (read-only; fails on any
changed, added or missing file; two mutations verified). Re-vendor and re-check after every rebase of
`frameworks/base` that touches that directory.

## Validation harness (`debug-harness/`)

Userdebug-only validation apps for `AIR-029` to `AIR-032` and `AIR-036` (ADR-120; plan:
the internal record "airpods debug harness" (not published)).
Not part of the product: they are installed through `PRODUCT_PACKAGES_DEBUG`
(landed `patches/vendor-adevtool/0002`, now part of `0001`) and the package gate refuses them in a
`user` image.

- One source file (`HarnessProvider`) and one parser (`HexBytes`) built into three
  `privileged` apps: `AirPodsDebugHarness` (holds `MANAGE_AIRPODS_IDENTITY`),
  `AirPodsProbeNoPerm` (`BLUETOOTH_CONNECT` only), `AirPodsProbeBtPriv`
  (`BLUETOOTH_PRIVILEGED`, not ours). All three carry the same single-package
  hidden-API exemption mechanism as `AirPodsApp`.
- The provider answers only to uid shell or root and is guarded by `DUMP`.
- Checked on 2026-10-01 without a full build: `HexBytesCheck` (plain `javac`/`java`, three
  mutations detected); the Java compiled against the build's own
  `android_system_stubs_current.jar` (`javac -source 8 -target 8`, exit 0); `bpfmt -d`
  clean; the three manifests link with the build's `aapt2` against `framework-res`.
  **Not compiled by Soong and not run on a device.**
- Deployed 2026-10-01 like `app/`: a byte-for-byte copy to `vendor/sovereignos/airpods`, 19 of 19
  files sha256-identical, committed there as `b522ca9`.

## AOSP source patches (`patches/`)

Applied to individual AOSP component checkouts, not vendored app code — see
this tree's row below for the exact base commit and patch count. Generated
via `git format-patch` directly from the real post-`git am` branch history
on the build server (not from the disposable worktree's own local commit,
whose SHA differs from what was actually built and verified — see
the note on this in `docs/research/build-and-signing-engineering-notes.md` in `sovereignos-docs`), author identity rewritten to the generic
`SovereignOS Build <build@sovereignos.local>` identity before committing
here. Real, dated commit on the
build server's `platform-primary` checkout.

The exported series were squashed on 2026-10-13. On the base of each tree the squashed patches
give the same tree as the landed patches applied in order, checked in a disposable repository
seeded from the build server (`git am` of the landed series, then of the squashed series, equal
tree hash). The commit hashes below are the landed commits; the sections of this record that speak
of "patch 00NN" use the landed numbers, mapped here:

| Tree | Exported patch | Landed patches |
| --- | --- | --- |
| `packages/modules/Bluetooth` | `0001` identity, SDP and L2CAP scoping, `setAirPodsIdentity` | `0001` to `0005` |
| `packages/modules/Bluetooth` | `0002` `setAirPodsMetadata` | `0006` |
| `packages/modules/Bluetooth` | `0003` `setAirPodsAudioRoute` | `0007`, `0008` |
| `packages/modules/Bluetooth` | `0004` `setAirPodsMusicDuck` | `0009` to `0011` |
| `packages/modules/Bluetooth` | `0005` `setAirPodsAlias` | `0012`, `0013` |
| `packages/modules/Bluetooth` | `0006` route, duck, watch and lock discipline fixes (2026-11-30 audit) | `0e5b4d6766`, landed 2026-12-12 |
| `packages/modules/Bluetooth` | `0007` stack-side ear gate, 4 s fallback and manual Output Switcher override (ADR-372) | `e5b95392d8`, landed 2026-12-12 |
| `packages/modules/Bluetooth` | `0008` the connect gate holds only in the system user's Bluetooth service (`AIR-AUD-03`) | `0a6a44a789`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0009` the registered pairs are forgotten when the adapter goes off (`AIR-AUD-07`) | `88d006124a`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0010` held or routed-away pods get no audio through the fallback or the sync timeout (`AIR-AUD-04`) | `db68167a2f`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0011` and `0012` the ear-gate route changes on the handler thread, and a route-away that did not start in time is dropped (`AIR-AUD-05`, `AIR-AUD-06`) | `48b58477cd`, `90c8c59c0c`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0013` a route or duck call that an unbond passed takes back its watch and records (`AIR-AUD-09`) | `da9de77422`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0014` a restore cuts off a fade down and keeps the saved volume (`AIR-AUD-10`) | `9aa75c9844`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0015` a manual selection is recorded only for connected pods (`AIR-AUD-23`) | `d46f010632`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0016` the Apple vendor id comes from the device-ID record only (`AIR-AUD-24`) | `fe5c4b68b8`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0017` an alias that draws nothing is refused (`AIR-AUD-21`) | `60869f0b4c`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0018` the A2DP and hands-free fallbacks leave gated pods out before they choose (`AIR-REV-01`, `AIR-REV-02`, `AIR-REV-05`) | `2664ae9af9`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0019` and `0020` the classic calls of a manual selection and an ear-gate route change do not interleave, and a selection that activated nothing is no override (`AIR-REV-03`, `AIR-REV-04`). Not covered: an LE audio selection that meets a route-back | `01f2d9b7d2`, `418ad220e7`, landed 2026-12-24 |
| `packages/modules/Bluetooth` | `0021` a selection that activates nothing keeps the ear hold, the away record and the death watch (`REB-138`), see below | written 2026-12-29 on `2026121600`, not landed |
| `packages/modules/Bluetooth` | `0022` a hearing aid or LE Audio device that refuses does not end the choice of the pods (`REB-159`); `0023` each selection has a mark of its own (`REB-157`); `0024` the gate stays closed while a selection can still fail (`REB-158`); `0025` tests, see below | written 2026-12-29 on `2026121600`, not landed |
| `vendor/adevtool` | `0001` | `0001`, `0002` |
| `frameworks/base` | `0001` | `0001` to `0003` |
| `frameworks/base` | `0003` a recycled segmented-button row gets its own button styling back (`AIR-AUD-26`), authored on `frameworks/base` `b1aa45c41e52` | `3f2bbb0fdb`, landed 2026-12-24 |
| `packages/apps/Settings` | `0001` | `0001` |

The hashes above are those of the phones' build tree. The local emulator tree has the same work since 2026-12-26
(`git am -3` on `oblivios-phase-c-emulator`, the patch ids equal to the files here): `packages/modules/Bluetooth` `0008` to
`0020` end at `0896cda1823b`, `frameworks/base` `0003` is `a238fd66a37e`, and `vendor/oblivios/airpods` is a copy of this
package from commit `20361c5f` (`69a6b45`).

The squashed `0001` of `packages/modules/Bluetooth` does not contain the interop feature and the
unscoped SDP hooks of the first landed patch: the fourth landed patch removed them, so they are not in
the end state.

| Tree | Base commit | Landed patch | Approving ADR |
| --- | --- | --- | --- |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0001` | ADR-109 (names this branch/commit literally: `sovereignos-airpods-identity`, `1102e506bdb774bf2a4ccb24d8057e3e370d6290`). **Must not ship alone**, see Corrections below. |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0002` | ADR-115: exact-match, bond-gated identity registry, header-only (`593ddedbad37e477737b83302f20b9825eb0c96f`) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0003` | ADR-115: register through a dedicated btif/JNI call; clear on unbond (`98c91e16d3ba08fa269c76dedb664e1c1f9e0478`) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0004` | ADR-115: non-mutating SDP vendor view; hooks gated on registry and bond; interop feature removed (`8a31c37d88e2536f5ea102e63d811f79453d73d5`) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0005` | ADR-115: `BluetoothDevice#setAirPodsIdentity` client wrapper (`b86ac07d9f3a81d450cb1bd8ff4e68f41a7545b2`) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0006` | ADR-119: `BluetoothDevice#setAirPodsMetadata`, the narrow metadata setter behind `MANAGE_AIRPODS_IDENTITY` (`e4b12de12490582d60b3c57832750a9c113ea9bd`; `git am` exit 0; the ten touched files sha256-identical to the authoring worktree) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0007` | ADR-125: `BluetoothDevice#setAirPodsAudioRoute`, the narrow audio-route call behind `MANAGE_AIRPODS_IDENTITY` (`237cae40557f` on branch `sovereignos-airpods-identity` on top of `e4b12de124`; `git am` exit 0; the nine touched files sha256-identical to the authoring worktree; not yet compiled, the module build is the first compile) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0008` | ADR-125: keep the caller's binder referenced in the route watch, so the death link survives garbage collection of the BinderProxy (`b8a00afbd2` on branch `sovereignos-airpods-identity` on top of `237cae4055`; `git am` exit 0; `AdapterService.java` sha256-identical to the authoring worktree; found on the device, `AIR-137`: force-stop while routed away did not restore the route) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0009` | ADR-127: `BluetoothDevice#setAirPodsMusicDuck`, the narrow music-volume call behind `MANAGE_AIRPODS_IDENTITY` (`cca0669ee0` on branch `sovereignos-airpods-identity` on top of `b8a00afbd2`; `git am` exit 0; the nine touched files sha256-identical to the authoring worktree; compiled only after patch `0010`) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0010` | ADR-127: rename the nested duck record that Error Prone rejected (`JavaLangClash`), found by the first module build of `0009` (`620cbdeef1`; `git am` exit 0; file sha256-identical; module build `Build Succeeded: 40 steps`, 0 failed) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0011` | ADR-129: `setAirPodsMusicDuck` accepts an integer percent from 10 to 90 instead of 20, 35, 50 or 70, for the continuous volume slider of Plan 7B (`97ef1dd24a` on branch `sovereignos-airpods-identity` on top of `620cbdeef1`; `git am` exit 0; the six files sha256-identical to the worktree commit; `run-duck-tracker-check.sh` 14 tests OK and four range mutations killed; module build in Task 9). |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0012` | ADR-135: `BluetoothDevice#setAirPodsAlias`, the narrow alias setter behind `MANAGE_AIRPODS_IDENTITY` (`aa99aa81f35e` on branch `sovereignos-airpods-identity`; authored from a fetch-only copy of the six touched files at `97ef1dd24a`; `git apply --check` and `git am` exit 0; the patch of the repository is regenerated from the server history, with its author line set to the build identity like patches 0001 to 0011, while the server commit carries the owner's git identity) |
| `packages/modules/Bluetooth` | `469799157dcd901470465b243f0ccc762de40d36` | `patches/packages-modules-bluetooth/0013` | Independent code review 2026-10-07: `AirPodsAliasPolicy` refuses an alias that starts or ends in a space separator (a no-break space survives `String.strip()`) and the code points that draw nothing (Hangul fillers, Khmer inherent vowels, the Braille blank), the same rule as `AapCodec.isValidName` (`70c30814dc` on branch `sovereignos-airpods-identity` on top of `aa99aa81f3`; authored from a fetch-only copy of the two touched files (sha256 equal to the server before and after); `git apply --check` and `git am` exit 0; `tools/run-alias-policy-check.sh` passes and fails against the old policy; the Gradle unit test `AirPodsAliasPolicyTest` is extended and not run (module build not run); the patch of the repository is regenerated from the server history). |
| `vendor/adevtool` | `6ebe8024291a5c003f0615a896574afbb9cbf29b` | `patches/vendor-adevtool/0001` | ADR-118: `AirPodsApp` and its two sysconfig modules in `common/device-common.mk` (`4438b3d305f765315672db8cc94e85923b692f9d`, branch `sovereignos-airpods-identity`, created from `sovereignos-2026091900`; authored from a fetch-only local copy of the one touched file, `git am` exit 0, resulting file sha256 equal to the worktree's) |
| `vendor/adevtool` | `4438b3d305f765315672db8cc94e85923b692f9d` | `patches/vendor-adevtool/0002` | ADR-120: `PRODUCT_PACKAGES_DEBUG += AirPodsDebugHarness AirPodsProbeNoPerm AirPodsProbeBtPriv` in `common/device-common.mk`, so the userdebug-only validation harness never reaches a `user` image (`9b0e6172643f76714f76b1be8c6ad986ae4dde35`, branch `sovereignos-airpods-identity`; authored from a fetch-only local copy of the one touched file; `git am` exit 0; resulting file sha256 `3451d24107b6de4e534d337036c90756911b83b25e5c1272a2953786c33fd336`, equal to the authoring worktree's; the lynx version pin was moved to this commit, backup `adevtool-version-check.mk.pre-harness`) |
| `frameworks/base` | `c013345b2161` | `patches/frameworks-base/0001` | ADR-121: opt-in `DeviceSettingContract.TOGGLE_LABEL_IN_BUTTON`, `ToggleModel.labelInsideButton`, `SegmentedButtonPreference.setLabelInsideButton` (`f004903a08af679cf5118e9a3946017150c716bb`, branch `sovereignos-2026091900-r2`; authored from a fetch-only local copy of the five touched files; `git am` exit 0; the five files sha256-identical to the authoring worktree; paths are relative to the `frameworks/base` repository root, first attempt with tree-root paths failed and was aborted cleanly) |
| `frameworks/base` | `f004903a08af` | `patches/frameworks-base/0002` | ADR-121: horizontal padding of 8 dp for a button in `labelInsideButton` mode, found on the device (the default 24 dp cut `Transparency` to `Transpare...`) (`bae295d23b6899567dcf7eec67d9ee9353164403`, branch `sovereignos-2026091900-r2`; one file, sha256-identical to the authoring worktree; `git am` exit 0) |
| `frameworks/base` | `bae295d23b68` | `patches/frameworks-base/0003` | ADR-123: a label in `labelInsideButton` mode may use two lines, hyphenates a word wider than the button and the row shares the tallest height; the label was cut at font scale 1.3 (`Transparen...`) and 2.0 (`Transp...`) (`d0e538f28aac`, branch `sovereignos-2026091900-r2`; one file, sha256-identical to the authoring worktree; `git am` exit 0; regenerated from the server history) |
| `frameworks/base` | `d0295a0f9830` | `patches/frameworks-base/0002` (exported series) | ADR-182: `DeviceSettingServiceConnection.getService` treats a `SecurityException` from `bindService` as a failed bind, so SystemUI's volume panel gets no setting from the unexported AirPods provider instead of an uncaught exception (`3a3e6af27a53`, branch `freeholdos-2026100600`; authored from a fetch-only copy of the two touched files; `git am` exit 0; both files sha256-identical to the authoring copy; regenerated from the server history; the changed Kotlin file compiles against the tree's classes and a planted unknown symbol fails it; the robolectric test is not run) |
| `packages/apps/Settings` | `c19f800e81f8` | `patches/packages-apps-settings/0001` | ADR-121: pass the opt-in to `SegmentedButtonPreference` in `BluetoothDetailsConfigurableFragment` (`d5b871d8aa32fb7873346a7c27c003407c710011`, branch `sovereignos-2026091900`; one file, sha256-identical to the authoring worktree; `git am` exit 0) |

Apply from the tree's own repository root:

```sh
cd packages/modules/Bluetooth && git am ../../airpods/patches/packages-modules-bluetooth/*.patch
```

### What patch 0006 does (ADR-117, ADR-119)

Adds `BluetoothDevice#setAirPodsMetadata(int key, byte[] value)` (`@SystemApi`),
backed by `IBluetooth#setAirPodsMetadata`. `AdapterServiceBinder` enforces
`org.oblivios.permission.MANAGE_AIRPODS_IDENTITY` (never
`BLUETOOTH_PRIVILEGED`). `AdapterService#setAirPodsMetadata` then:

- accepts only 18 keys (`AirPodsMetadataPolicy`): the untethered and main icon,
  battery, charging and low-battery-threshold keys, `IS_UNTETHERED_HEADSET`, and
  `FAST_PAIR_CUSTOMIZED_FIELDS`. `ENHANCED_SETTINGS_UI_URI`, `COMPANION_APP`,
  `DEVICE_TYPE` and the manufacturer, model and version keys are refused;
- accepts only a value of at most `METADATA_MAX_LENGTH` bytes;
- runs only for a device that is bonded and was registered through
  `setAirPodsIdentity` (`AirPodsIdentityTracker`, one lock shared with
  `setAirPodsIdentity` and the unbond hook, held across the storage write);
- reuses `setMetadata` for the write and returns true when the stored value
  already equals the request, so a false result means refused or failed.

New files: `AirPodsMetadataPolicy.java`, `AirPodsIdentityTracker.java`, their
host-runnable tests, and three binder tests in `AdapterServiceBinderTest.kt`.
Evidence: 17 host tests pass against the two new classes (fetched from the
server tree), and three mutation runs fail the tests as intended. Not
compiled: the Bluetooth module, the Kotlin tests, the API file. The
`setAirPodsMetadata` declaration was compiled on its own with the tree's `aidl`.

### What patch 0007 does (ADR-125)

Adds `BluetoothDevice#setAirPodsAudioRoute(boolean away)` (`@SystemApi`), backed by
`IBluetooth#setAirPodsAudioRoute`, so the AirPods app can take the AirPods out of the
active A2DP/HFP slots while both pods are out of the ears, without `MODIFY_AUDIO_ROUTING`.
Three guarantees:

- only a registered device: `AdapterServiceBinder` enforces
  `org.oblivios.permission.MANAGE_AIRPODS_IDENTITY`, and `AdapterService` runs the change
  only for a bonded device registered through `setAirPodsIdentity`
  (`AirPodsIdentityTracker.runIfRegistered`);
- only what it removed: `AirPodsRouteTracker` records the slots (A2DP, HFP) on which the
  device was active when removed; the restore touches only those, and only where the slot is
  still free (no other classic device, LE Audio device or hearing aid took it). It never selects
  another device;
- restored on every exit: the record is dropped on A2DP/HFP disconnect, unbond and adapter off
  (`ActiveDeviceManager.resetState`), and a binder death recipient restores the route when the
  calling process dies.

New files: `AirPodsRouteTracker.java` and its host-runnable test (12 tests, four mutations
fail them as intended, one of them caught by a neighbouring test, see the plan record), plus
three binder tests in `AdapterServiceBinderTest.kt`. Not compiled: the Bluetooth module, the
Kotlin tests, the API file.

### What patch 0008 does (ADR-125)

Fixes patch 0007: `AdapterService` linked a death recipient to the caller's binder but kept only the
recipient. The link lives on the `BinderProxy`, so it was lost when the proxy was garbage collected and
the route was never restored when the AirPods app died. The watch entry now keeps the token and unlinks
from it. Found on the device (`AIR-137`), not by a host check: the death semantics need a real binder.
Not compiled until the next module build.

### What exported patch `0006` does (2026-11-30 source audit fixes)

Authored in a disposable local worktree seeded read-only from `packages/modules/Bluetooth@8830c44438` (`git apply --check` passes cleanly against `8830c44438`; landed on the build tree on 2026-12-12, not run on hardware). No new permissions, capabilities, exported services, or IPC endpoints; `IBluetooth.aidl` is unchanged.

- Releases `AirPodsIdentityTracker.mLock` (`isRegistered`) before `ActiveDeviceManager`, `AudioManager` Binder IPC, and volume fade loops so unbond and metadata writes are never stalled up to 920 ms.
- Tracks ducked volume step-by-step in `AirPodsDuckTracker` (`planDuck`/`startFade`/`noteStep`/`abortFade`/`finishFade`/`pop`) so clamped or interrupted fades record the reached level rather than an unreached target, owner volume changes abort cleanly, and `handleA2dpDisconnected` restores `mStorage.setAvrcpVolume` when the stored value still equals the lowered index.
- Acquires `ActiveDeviceManager.mLock` in `forgetAirPodsRoute`.
- Replaces `AdapterService`'s watch map with `AirPodsDeathWatch<IBinder>`: replaces a restarted caller's token, guards death callbacks by entry identity so a delayed `binderDied` never undoes a live hold, installs watches only after route/duck holds state (undoing if `linkToDeath` fails), unwatches duck on `away=true`, and unwatches on profile disconnect, `resetState`, `BOND_NONE`, `setAirPodsIdentity(false)`, and `cleanup()`.
- Adds `AirPodsRouteTracker.forgetA2dp`/`forgetHfp`/`planBack`/`finishBack`: partial A2DP/HFP disconnect preserves the surviving profile bit; `routeAirPodsAway` and `routeAirPodsBack` release `mLock` around `setA2dpActiveDevice`/`setHfpActiveDevice`, record/drop bits only according to actual success, and check `mA2dpConnectedDevices`/`mHfpConnectedDevices`/`mPendingActiveDevice`.
- Verification (host-only): 54 JUnit tests pass (`AirPodsIdentityTrackerTest`, `AirPodsRouteTrackerTest`, `AirPodsDuckTrackerTest`, `AirPodsDeathWatchTest`), 4 of 4 targeted mutations killed, `javac` type-check against `BluetoothLib` intermediates passes and its planted-error control fails as expected.

### What exported patch `0007` does (ADR-372, AIR-205/AIR-206)

Exported patches `0008` to `0020` (2026-12-24 audit round, table above, landed 2026-12-24 with `git am` on branch `oblivios-2026110200`, patch-ids equal; no
module build and no device run yet) change parts of
this: the connect gate holds only in the system user's Bluetooth service, the route change runs on the
handler thread, and held pods get no audio through the fallback or the sync timeout.

Authored on top of patch `0006` in the same disposable worktree seeded from `packages/modules/Bluetooth@8830c44438` (`git am` of `0006` + `0007` verified cleanly onto `8830c44438`). Landed 2026-12-12 (`e5b95392d8`) and module-built; `AIR-205` and `AIR-206` await a device run. No new permissions, capabilities, exported services, or IPC endpoints; `IBluetooth.aidl` is unchanged.

- Adds `AdapterService.shouldGateAirPodsConnect(device)`: true only when `mUserManager.isUserForeground()` (`USER_SYSTEM` foreground, never Duress decoy user), the device is bonded, and it is registered or lists the AAP UUID `74ec2172-0bad-4d01-8f77-997b2be0722a`.
- Holds incoming A2DP/HFP auto-connects in `ActiveDeviceManager` (`AirPodsRouteTracker.holdConnectA2dp`/`holdConnectHfp`) with a 4000 ms fallback timeout (`AIRPODS_CONNECT_GATE_TIMEOUT_MS`) that releases the hold via `routeAirPodsBack` if `AirPodsApp` fails to respond. Suppresses cross-profile auto-activation while held or routed away.
- Records explicit manual selection in `ActiveDeviceManager.setActiveDevice(device, profiles)` (`AirPodsRouteTracker.onManualSelect`), cancelling any connect-gate hold and overriding auto-route-away (`routeAirPodsAway` returns `false`) until `AirPodsApp` reports `inEar >= 1` (`routeAirPodsBack`), another device is selected, or all classic audio profiles disconnect.
- Verification (host-only): 58 JUnit tests pass (`AirPodsIdentityTrackerTest`, `AirPodsRouteTrackerTest`, `AirPodsDuckTrackerTest`, `AirPodsDeathWatchTest`), `javac` type-check against `BluetoothLib` intermediates passes and its planted-error control fails as expected.

### What exported patch `0021` does (`REB-138`, 2026-12-29)

A selection opens the gate for its own calls only, and ends the hold, the away record and the death watch when one of
its two profiles was activated. Before it, these went before the activation and only the override came back on a failure.

`test/run-device-manager.sh <packages/modules/Bluetooth> [<walks>]` runs the real `ActiveDeviceManager` and
`AirPodsRouteTracker` in random orders of connects, selections that work or fail, ear reports, disconnects and the death of
the app; `SOURCES` names a checkout for the files that the first argument does not hold. The services around them are stubs.
`[measured 2026-12-29]` four promises broken on `0020`, none in 400,000 orders on `0021`. Not
built, not run on a device. What it left open is repaired in `0022` to `0024`.

### What exported patches `0022` to `0025` do (`REB-157` to `REB-159`, 2026-12-29)

- `0022`: the choice of the pods ends when the other device was activated, not before. An LE Audio device or a hearing aid that
  refuses changes nothing.
- `0023`: two selections can run at once on Binder threads, beside a report of the ears. Each has a `Selection` of its own in
  `AirPodsRouteTracker`: it knows on which profile it was the last to be done, and whether the pods were put in or went since it
  began. It changes the choices at its end only, by that.
- `0024`: a running selection opens no gate, since it can still fail. The profile that the gate held meanwhile follows on the
  handler when it is done.
- `0025`: three more cases of `AirPodsRouteTrackerTest`.

`[measured 2026-12-29]` on the host: `test/run-device-manager.sh` knows selections that cross and a hearing aid that refuses. It finds the
three in the code before and nothing in 4,000,000 orders of the code after (both forms of `adm_use_set_active_device_helpers`). The 29
tests of `AirPodsRouteTrackerTest` pass with JUnit, outside the module. Of 21 errors that were planted, these two find 18, one of
them only in 1,000,000 orders. Not found, so held by reading only, all in `ActiveDeviceManager`: a profile that connects after a
finished choice, the look at the gate of the second profile that follows a selection, and the record of a route-away that a selection crossed. Not built, not run on a device.

Open:

- The success and refusal of LE Audio is read only; the walk has no such device.
- With `adm_use_set_active_device_helpers` on, a hearing aid that refuses still stops the pods, as upstream; their choice stays.
- A selection of pods whose connection the class has not handled when it ends is no choice (`AIR-AUD-23`).
- `AdapterService.setAirPodsAudioRoute` can install its watch just after a selection has ended the route. The death of the app then
  ends the choice of the owner. Older than these patches.

### What exported patches `0026` and `0027` do (`REB-166`, `REB-167`, 2026-12-30)

- `0026`: an LE Audio device or a hearing aid is activated and marked as selected under the lock of the route changes, as the
  classic profiles are. Lock order, read in the built tree of the old base: that lock is taken before the locks of the LE
  Audio and hearing aid services; the one caller found that holds a lock of its own (`TbsGeneric`, a call that is being
  placed) took the same service locks before this patch, and nothing under the new lock takes it `[verified-in-source]`.
- `0027`: of selections that cross, only the one that activated last ends the choice of another device and makes its own.
  `0023` let each selection that still had one classic profile do both. An earlier one that still has a profile only drops the
  hold of its own device, and nothing follows it onto the other profile.
- `0028` (`REB-204`): a comment only. The comment on the lock of the route changes said it is never held around an LE
  Audio call; an activation runs under it, a removal does not.

`[measured 2026-12-30]` on the host: `test/run-device-manager.sh` runs three fixed orders, one per case, and 100,000 random
orders in both forms of `adm_use_set_active_device_helpers`; none breaks a promise, and `tools/review/fails-before.py` shows
that the fixed order of each patch fails without it. The 30 tests of `AirPodsRouteTrackerTest` pass with JUnit, outside the
module. Not built, not run on a device.

Open:

- Upstream's handler moves one classic profile after the other also when a later selection has taken it, for any two devices.
  No patch of this package changes that.
- The hearing aid order is run with `adm_use_set_active_device_helpers` off; with it on, the window is not reached by the test.

### What patches 0009 and 0010 do (ADR-127)

`BluetoothDevice#setAirPodsMusicDuck(boolean duck, int percent)` (`@SystemApi`), backed by
`IBluetooth#setAirPodsMusicDuck`. The audio hardening of this OS ignores an app's own volume calls
(`AIR-153`), so the AirPods app cannot lower the music while the owner speaks; the Bluetooth process is
exempt by uid. Guarantees: only a bonded device registered through `setAirPodsIdentity` and active as
A2DP; `percent` is one of 20, 35, 50, 70 in `0009` and any integer from 10 to 90 since `0011` (`AirPodsDuckTracker.isValidPercent`); the volume is only
lowered (target below the current volume, never below the stream minimum), one index at a time under
its own lock; it is given back only if the volume is still the value this call set (an owner change
wins); also on caller death (the death watch is shared with `0007`/`0008` and keeps the token), when the
AirPods are routed away (restore first), on A2DP disconnect, unbond and adapter off. Host-run tests
(13) and eight mutations cover `AirPodsDuckTracker`; the fade and the binder path are covered by the
module build and by `AIR-154` on the device. Patch `0010` only renames a nested class. Patch `0011` (ADR-129) widens the allowed percent from four constants to the integers 10 to 90; every other limit stays.

### What patch 0001 does (its registration and SDP mechanism is superseded, see Corrections)

Adds a bonded-device-scoped identity mechanism (design §6.2 of
the internal record "airpods compatibility and finding design" (not published), corrected per ADR-107/ADR-108 before this patch
was authored — the original design named the wrong hook point for the
Device-ID half):

- A new `org.oblivios.permission.MANAGE_AIRPODS_IDENTITY` `signature|privileged`
  permission (`android/app/AndroidManifest.xml`) and AIDL method
  `IBluetooth#setAirPodsIdentity` (`AdapterServiceBinder` enforces the
  permission at the binder boundary via `enforceCallingOrSelfPermission`,
  the same pattern as every other privileged method in this file).
- `AdapterService#setAirPodsIdentity` refuses to register a device that
  isn't currently bonded (`getBondState(device) != BOND_BONDED`) — a
  defense-in-depth check beyond the caller's own protocol validation.
- Registration forwards to the existing native interop-database mechanism
  (`AdapterNativeInterface#interopDatabaseAddRemoveAddr`, wrapping the
  already-JNI-wired but previously Java-unused
  `interopDatabaseAddRemoveAddrNative`) under a new `INTEROP_AIRPODS_IDENTITY`
  feature (`system/device/include/interop.h`/`interop.cc`) — reusing the
  existing enum/name-table/`btif_config` plumbing end to end, no new native
  storage mechanism.
- Two scoped hook patches consult this registration per-peer, never
  device-wide: `sdp_dynamic_change_airpods_vendor` in
  `system/stack/sdp/sdp_server.cc` (new function, modeled on the existing
  `sdp_dynamic_change_hfp_version` precedent, called from both
  `process_service_attr_req` and `process_service_search_attr_req`)
  overrides the outgoing PNP Information vendor attribute
  (`ATTR_ID_VENDOR_ID`) to Apple's registered Bluetooth SIG company ID
  (`LMP_COMPID_APPLE 0x004C`, added to `system/stack/include/hcidefs.h`)
  only in the SDP response to a registered peer; the `l2c_fcr_chk_chan_modes`
  extension in `system/stack/l2cap/l2c_fcr.cc` (modeled on the existing
  `l2c_should_skip_ertm` precedent) allows the same basic-mode-fallback
  path for a registered peer. The local Device-ID record
  `BTA_DmSetLocalDiRecord` sets is never touched, and no other Bluetooth
  peer or connection is affected.

### Corrections to 0001 (patches 0002-0005, ADR-115)

A pre-build review of `0001` against the live pinned tree (2026-09-29, read
only, nothing built) found five defects. Patches `0002`-`0005` are additive on
top of `0001` (no history rewrite of `sovereignos-airpods-identity`); `0001`
alone must not be shipped.

- **D1** `sdp_dynamic_change_airpods_vendor` wrote the Apple vendor ID into the
  shared SDP record with no restore, so after one AirPods query every peer saw
  Apple (a device-wide spoof). Now the vendor attribute is served from a
  per-response copy (`sdpu_airpods_vendor_view`); the shared record is never
  written.
- **D2** `AdapterService#setAirPodsIdentity` passed length 6 to
  `interop_database_add_addr`, which asserts `length < sizeof(RawAddress)` with a
  fatal log: the first registration would abort the Bluetooth process. Registration
  no longer uses the interop database.
- **D3** interop dynamic entries persist to
  `/data/misc/bluedroid/interop_database_dynamic.conf` and were never removed on
  unbond. The registry is now in memory only and cleared on `BOND_NONE`.
- **D4** `interop_match_addr_or_name` also matched by device name. Removed.
- **D5** no client path existed for `AirPodsApp`. Added
  `BluetoothDevice#setAirPodsIdentity(boolean)` (`@Hide @SystemApi`, modeled on
  `setMetadata`, with its `framework/api/system-current.txt` line).

Mechanism now: `system/device/include/airpods_identity.h` holds at most 16 exact
6-byte peers; `airpods_identity_applies()` is true only for a registered peer
that is also currently bonded (`BTM_IsBonded`, injected from `btif`, fails closed
when absent). Both native hooks (SDP, L2CAP) consult only that predicate.

**Not compiled yet.** Per the owner's directive (2026-09-29) there is one
rebuild after all planned AirPods work is applied. `0002`-`0005` are verified
only by standalone `g++ -Wall -Wextra -Werror` checks of the header and the pure
SDP view function, a gtest run of the registry tests against a stand-in
`RawAddress`, a `javac` parse-only gate on the edited Java files, and per-file
sha256 comparison between the worktree and the landed branch. The build plan
starts with a host compile of `net_test_device` and `net_test_stack_sdp`.
Validation on hardware: `AIR-021`, `AIR-029` to `AIR-032`.

### Real defect found and fixed before landing (patch 0001)

The first patch attempt used an AIDL `@JavaPassthrough`/`RequiresPermission`
annotation embedding the new permission as an escaped string literal
(`\"org.sovereignos.permission.MANAGE_AIRPODS_IDENTITY\"`). This failed a
real preflight build with a genuine AIDL compiler error (`Found invalid
character '\' at index 92`) — confirmed by searching this entire file for
any existing precedent of a literal, non-`android.Manifest.permission`
string in this annotation shape: none exists among 95 other
`RequiresPermission` usages in `IBluetooth.aidl`. Fixed by referencing only
the real `BLUETOOTH_CONNECT` constant in the annotation (which is lint/doc
metadata only, with zero runtime effect) and adding a comment noting the
custom permission is enforced at runtime in `AdapterServiceBinder`, which
was correct and unaffected by this failure. Full detail: ADR-109.

### Build verification

A fully-detached preflight build (`m com.android.bt`,
`sdk_phone64_x86_64-cp2a-userdebug`, `OUT_DIR=out-preflight`,
`USE_CCACHE=1`) on the build server, launched only after confirming the
server was idle (`uptime` load `0.00`, no build/emulator processes running).
First attempt failed on the AIDL error above; after the fix, the feature
branch was reset to the pinned baseline and the corrected patch re-applied
cleanly, and the rebuild succeeded: `ninja: 1h13m18.17s Build Succeeded:
15425 steps`, `AIRPODS_PREFLIGHT_BUILD_EXIT_CODE:0`. All warnings in the
build log are pre-existing `frameworks/base` telephony/API-lint warnings,
unrelated to this patch.

**This is compile-time verification only.** `AIR-021` (real-hardware,
two-peer validation — the scoped identity presentation observed only
toward the recognized AirPods BD_ADDR, confirmed on real hardware per
design §12) is **not yet done** and requires the owner's physical AirPods
and a flashed device — cannot be performed by an agent session. Do not
treat this patch as functionally validated until that evidence exists.

Full investigation and authoring trail:
the internal record "airpods bluetooth stack investigation" (not published),
the internal record "airpods nonsdk api exemption investigation" (not published), and
ADR-107/ADR-108/ADR-109 in `docs/governance/decision-log.md` in `sovereignos-docs`.

## Regenerated without Guardian (2026-11-16, ADR-240)

`vendor-adevtool/0001` was regenerated when Guardian left the product: the block that shipped Guardian and every mention of it left `device-common.mk`, so the context of the patch changed. The change is textual. The `index` lines of the changed hunks were removed, because the blob hashes of the new chain exist only after it is landed. The twelve `vendor-adevtool` patches that touch that file apply in landed order with `git am` on an offline skeleton of the file, and the final file equals the old final file minus the Guardian block (checked 2026-11-16). The hashes and landing commits recorded above describe the earlier landing. Not done: landing on a build-server tree, which needs the new blob hashes and the pin update of `adevtool-version-check.mk`.

## `0029`: no device is selected under the locks of call control (REB-212)

A request of a headset (accept, call a number or an address) selects its device after the locks of `TbsGeneric` are
left, because `ActiveDeviceManager` calls back into call control under its own locks. Test:
`test/run-call-control-lock.sh <packages/modules/Bluetooth>` (6 problems before, 0 in 40 checks after). `TbsGattTest` is changed and not run. Not compiled with the module, not run on a device.

## `0030`: a refused accept selects no device (REB-228)

The selection after the locks follows the judgment of the request: an accept or an originate that is refused selects
nothing, and a call that ends during the selection does not undo it. `test/run-call-control-lock.sh`: 4 problems
before, 0 in 45 checks after. Not compiled with the module, not run on a device; the audible order is not measured.

## Move to `2026122600`: the alias (2027-01-01)

Upstream moved the device properties to Kotlin, and `setAlias` there keeps and announces the name but no longer
writes it to the native stack. `packages-modules-bluetooth` `0031` writes it in `setAirPodsAlias`, as
`setRemoteAlias` of `AdapterServiceBinder` does. Not run on a device.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-modules-bluetooth/0002-set-airpods-metadata-api.patch` | `patches/packages-modules-bluetooth/0001-scope-device-id-to-registered-peers.patch` |
| `patches/packages-modules-bluetooth/0004-set-airpods-music-duck-api.patch` | `patches/packages-modules-bluetooth/0003-set-airpods-audio-route-api.patch` |
| `patches/packages-modules-bluetooth/0008-hold-only-in-system-user.patch` | `patches/packages-modules-bluetooth/0007-stack-side-ear-gate.patch` |
| `patches/packages-modules-bluetooth/0012-drop-late-route-away.patch` | `patches/packages-modules-bluetooth/0011-route-change-on-handler.patch` |
| `patches/packages-modules-bluetooth/0013-take-back-hold-after-unbond.patch` | `patches/packages-modules-bluetooth/0006-harden-route-duck-watch-lock.patch` |
| `patches/packages-modules-bluetooth/0015-manual-selection-for-connected-pods.patch` | `patches/packages-modules-bluetooth/0007-stack-side-ear-gate.patch` |
| `patches/packages-modules-bluetooth/0016-vendor-id-from-device-id-record.patch` | `patches/packages-modules-bluetooth/0001-scope-device-id-to-registered-peers.patch` |
| `patches/packages-modules-bluetooth/0017-refuse-alias-that-draws-nothing.patch` | `patches/packages-modules-bluetooth/0005-set-airpods-alias-api.patch` |
| `patches/packages-modules-bluetooth/0028-say-what-the-route-lock-holds.patch` | `patches/packages-modules-bluetooth/0020-narrow-selection-lock.patch` |
| `patches/packages-modules-bluetooth/0030-select-no-device-for-a-refused-accept.patch` | `patches/packages-modules-bluetooth/0029-select-no-device-under-call-locks.patch` |
| `patches/packages-modules-bluetooth/0031-write-alias-to-the-stack-again.patch` | `patches/packages-modules-bluetooth/0005-set-airpods-alias-api.patch` |
