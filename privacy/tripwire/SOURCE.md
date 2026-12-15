# Source record: Tripwire Slice 1 (ADR-449)

Design: `docs/superpowers/specs/2026-12-13-tripwire-design.md` in `oblivios-foundation` (ADR-449, amending ADR-311).
Open work: `docs/product/status-privacy-and-identity.md` in `oblivios-foundation`, section Tripwire.

State: Slice 1 patches and Compartments UI (`privacy/exit/app/`) are authored and verified by host unit tests, mutation tests, copy checks, SELinux static checks, and read-only remote type-checks against the exact module `javac` classpaths. Landed on the build tree and the emulator tree on 2026-12-14 (with `privacy/exit/app/` copied into `vendor/oblivios/exit`); **not module-built**, **not image-built**, and **not tested on emulator or physical hardware** (`TRP-001`..`TRP-014` remain `NOT_RUN`).

## Base

| Project | Revision |
| --- | --- |
| `frameworks/base` | `4a309cc22dc113bba179cdd9f251bd551a138301` |
| `system/sepolicy` | `796335817816ba69ea4739cb7909386fbafe6b1b` |

## Patches

| Patch | Subject | Why it diverges from upstream |
| --- | --- | --- |
| `frameworks-base/0001-tripwire-add-Binder-interface-permissions-and-EventL.patch` | tripwire: add Binder interface, permissions, and EventLog tags | Adds the private `ITripwireService` Binder AIDL and parcelables under `core/java/com/android/internal/tripwire/`, three `@hide` `signature|privileged` permissions (`org.oblivios.permission.MANAGE_TRIPWIRE`, `REPORT_TRIPWIRE`, `READ_TRIPWIRE_DECOY_CONFIG`) in `core/res/AndroidManifest.xml` with strings in `core/res/res/values/strings.xml`, and EventLog tags `51720` (`tripwire_history`), `51721` (`tripwire_cleared`), `51722` (`tripwire_decoy_changed`) in `EventLogTags.logtags`. |
| `frameworks-base/0002-tripwire-add-TripwireService-TripwireInternal-and-Sy.patch` | tripwire: add TripwireService, TripwireInternal, and SystemServer registration | Adds `TripwireService` (dedicated `system_server` recorder keeping Compartments log-free), `TripwireInternal` (`LocalServices`), byte-for-byte copies of the 6 host-checked core classes, `isIdentified` in `CompartmentsInternal`/`CompartmentsPolicyService` (no invisible bait for an identified app), and registration in `SystemServer.java` after `AppProfilesService`. Watches 17 AppOps operations passively (13 noted, 4 started/active), excludes platform-signed and system UIDs, isolates `USER_TYPE_FULL_OBLIVIOS_DECOY`, and keeps counts memory-only by default (optional CE-encrypted `history.v1` under `/data/system_ce/<userId>/tripwire/`; a delete for a profile that is not reachable is recorded as a marker file and applied at its unlock). |
| `frameworks-base/0003-tripwire-add-write-only-hooks-in-ComputerEngine-Acce.patch` | tripwire: add write-only hooks in ComputerEngine, Accessibility, and ClipboardService | Adds non-blocking, write-only `TripwireInternal` probes for installed-app queries (`ComputerEngine.java`), accessibility node, tree, focus and screenshot queries (`AbstractAccessibilityServiceConnection.java`), and clipboard reads, pastes and unfocused `hasPrimaryClip`/description probes (`ClipboardService.java`), plus the per-app record removal when a slot app is uninstalled (`AppProfilesService.java`). Never blocks, delays, or alters returned data. |
| `system-sepolicy/0001-sepolicy-add-tripwire_service-type-exit_app-find-rul.patch` | sepolicy: add tripwire_service type, exit_app find rule, and neverallow | Defines `tripwire_service` in `service.te` and `service_contexts`, allows only `exit_app` (`org.oblivios.exit`) to `find` it, adds `neverallow { appdomain -exit_app } tripwire_service:service_manager find`, excludes `-tripwire_service` from `shell.te`, `traceur_app.te`, and `system_app.te`, and adds `EXCEPTION_NO_FUZZER` in `build/soong/service_fuzzer_bindings.go`. |
| `packages-providers-mediaprovider/0001-tripwire-note-every-media-AppOp-check-of-MediaProvid.patch` | tripwire: note every media AppOp check of MediaProvider (`TRP-006`) | Sets `config_disable_appop_optimisations` to `true` in `packages/providers/MediaProvider/res/values/config.xml`. The stock optimisation notes a media AppOp only on the first check of a uid while the process lives (`LocalCallingIdentity.shouldNoteAppOp`), so Tripwire counted the first read of Files and media and no later one (measured: the `READ_MEDIA_IMAGES` time of Harvest `a` stayed on the first read across a second run). Base `a4a7885b9fc2` (the emulator tree's head). Landed on the emulator tree on 2026-12-15 (head `3cc7f6967`); not module-built, not run on an image. |

## Conflict surface on upstream rebase

- `frameworks/base/core/res/AndroidManifest.xml` and `core/res/res/values/strings.xml`: additive `@hide` permission and string declarations.
- `frameworks/base/services/core/java/com/android/server/EventLogTags.logtags`: 3 tags (`51720`–`51722`).
- `frameworks/base/services/java/com/android/server/SystemServer.java`: single `startService(TripwireService.class)` call after `AppProfilesService`.
- `ComputerEngine.java`, `AbstractAccessibilityServiceConnection.java`, `ClipboardService.java`: write-only hook calls after caller identity/permission checks; in `ClipboardService.java` the access check of three methods is moved into a local so a denial can be recorded.
- `CompartmentsInternal.java`, `CompartmentsPolicyService.java`, `AppProfilesService.java` (files of `privacy/compartments-profiles` and `privacy/app-profiles`, which must be applied first): two `isIdentified` methods and one `removeAppRecords` call.
- `system/sepolicy/private/{service.te,service_contexts,shell.te,traceur_app.te,system_app.te}` and `build/soong/service_fuzzer_bindings.go`: additive type, exclusions, and fuzzer exemption entry.

## Verification (2026-12-13)

- `system-server/test/run.sh`: `TripwireCoreTest: 21 tests PASSED` (`--release 17 -Xlint:all -Werror`).
- `system-server/test/mutate.py`: 49 of 49 mutants killed across all 6 core files (`SurfaceCatalog`, `SessionCoalescer`, `DecoyPolicy`, `TripwireStore`, `HistoryCodec`, `PendingWipes`).
- `tools/check-copies.py`: `check-copies: OK (6 core files + 6 ExitApp AIDL files match byte-for-byte)`.
- `tools/check-sepolicy.py`: `sepolicy check: OK`.
- Against the `Base` revisions, read-only: 10 `frameworks/base` and 6 `system/sepolicy` pre-image blobs match, `git apply --check` passes for all 4 patches, both trees stay clean.
- `tools/typecheck-frameworks-remote.sh`: `core/res` `aapt2` compile OK; 6 AIDL stubs, 0 errors; `services.core` 13 files, probe caught 13/13, errors base 13 = head 13; `tripwire.core` 24 emitted classes; `services.accessibility` 1 file, probe 1/1, errors 0 = 0; `services` 1 file, probe 1/1, errors base 27 = head 27. The base errors are those of the check environment; the patches add none.
- `privacy/exit/app/` checks: `exit app host checks passed`, `TripwirePresenterChecks: 4 tests PASSED`, `exit app static checks passed`, `exit app resource checks passed`, remote `ExitApp` type-check passed (`52 files`).
- Not run: module build, `checkpolicy` build, image build, emulator, hardware.
