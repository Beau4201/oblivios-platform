# Source record: Tripwire Slice 1 (ADR-449)

Design: `docs/superpowers/specs/2026-12-13-tripwire-design.md` in `oblivios-foundation` (ADR-449, amending ADR-311).
Plan: `docs/superpowers/plans/2026-12-13-tripwire-slice1.md` in `oblivios-foundation`.

State: Slice 1 patches and Compartments UI (`privacy/exit/app/`) are authored and verified by host unit tests, mutation tests, copy checks, SELinux static checks, and read-only remote type-checks against the exact module `javac` classpaths. **Not landed** on the build tree, **not module-built**, **not image-built**, and **not tested on emulator or physical hardware** (`TRP-001`..`TRP-014` remain `NOT RUN`).

## Base

| Project | Revision |
| --- | --- |
| `frameworks/base` | `4a309cc22dc113bba179cdd9f251bd551a138301` |
| `system/sepolicy` | `796335817816ba69ea4739cb7909386fbafe6b1b` |

## Patches

| Patch | Subject | Why it diverges from upstream |
| --- | --- | --- |
| `frameworks-base/0001-tripwire-add-Binder-interface-permissions-and-EventL.patch` | tripwire: add Binder interface, permissions, and EventLog tags | Adds the private `ITripwireService` Binder AIDL and parcelables under `core/java/com/android/internal/tripwire/`, three `@hide` `signature|privileged` permissions (`org.oblivios.permission.MANAGE_TRIPWIRE`, `REPORT_TRIPWIRE`, `READ_TRIPWIRE_DECOY_CONFIG`) in `core/res/AndroidManifest.xml` with strings in `core/res/res/values/strings.xml`, and EventLog tags `51720` (`tripwire_history`), `51721` (`tripwire_cleared`), `51722` (`tripwire_decoy_changed`) in `EventLogTags.logtags`. |
| `frameworks-base/0002-tripwire-add-TripwireService-TripwireInternal-and-Sy.patch` | tripwire: add TripwireService, TripwireInternal, and SystemServer registration | Adds `TripwireService` (dedicated `system_server` recorder keeping Compartments log-free), `TripwireInternal` (`LocalServices`), byte-for-byte copies of the 5 host-checked core classes, and registration in `SystemServer.java` after `AppProfilesService`. Watches 14 AppOps operations passively across all 5 surfaces, excludes platform-signed and system UIDs, isolates `USER_TYPE_FULL_OBLIVIOS_DECOY`, and keeps counts memory-only by default (optional CE-encrypted `history.v1` under `/data/system_ce/<userId>/tripwire/`). |
| `frameworks-base/0003-tripwire-add-write-only-hooks-in-ComputerEngine-Acce.patch` | tripwire: add write-only hooks in ComputerEngine, Accessibility, and ClipboardService | Adds non-blocking, write-only `TripwireInternal` probes for installed-app queries (`ComputerEngine.java`), accessibility tree/focus queries (`AbstractAccessibilityServiceConnection.java`), and silent clipboard reads (`ClipboardService.java`). Never blocks, delays, or alters returned data. |
| `system-sepolicy/0001-sepolicy-add-tripwire_service-type-exit_app-find-rul.patch` | sepolicy: add tripwire_service type, exit_app find rule, and neverallow | Defines `tripwire_service` in `service.te` and `service_contexts`, allows only `exit_app` (`org.oblivios.exit`) to `find` it, adds `neverallow { appdomain -exit_app } tripwire_service:service_manager find`, excludes `-tripwire_service` from `shell.te`, `traceur_app.te`, and `system_app.te`, and adds `EXCEPTION_NO_FUZZER` in `build/soong/service_fuzzer_bindings.go`. |

## Conflict surface on upstream rebase

- `frameworks/base/core/res/AndroidManifest.xml` and `core/res/res/values/strings.xml`: additive `@hide` permission and string declarations.
- `frameworks/base/services/core/java/com/android/server/EventLogTags.logtags`: 3 tags (`51720`–`51722`).
- `frameworks/base/services/java/com/android/server/SystemServer.java`: single `startService(TripwireService.class)` call after `AppProfilesService`.
- `ComputerEngine.java`, `AbstractAccessibilityServiceConnection.java`, `ClipboardService.java`: minimal write-only hook calls after caller identity/permission checks.
- `system/sepolicy/private/{service.te,service_contexts,shell.te,traceur_app.te,system_app.te}` and `build/soong/service_fuzzer_bindings.go`: additive type, exclusions, and fuzzer exemption entry.

## Verification (2026-12-13)

- `system-server/test/run.sh`: `TripwireCoreTest: 11 tests PASSED` (`--release 17 -Xlint:all -Werror`).
- `system-server/test/mutate.py`: 30 of 30 mutants killed across all 5 core files (`SurfaceCatalog`, `SessionCoalescer`, `DecoyPolicy`, `TripwireStore`, `HistoryCodec`).
- `tools/check-copies.py`: `check-copies: OK (5 core files match byte-for-byte)`.
- `tools/check-sepolicy.py`: `sepolicy check: OK`.
- `tools/typecheck-frameworks-remote.sh`: `typecheck: OK (AIDL + all 3 modules compiled, probe caught in every file)` (`6` AIDL files 0 errors; `services.core` 9/9 probe; `tripwire.core` 21 emitted classes; `services.accessibility` 1/1 probe; `services` 1/1 probe; 0 new errors).
- `privacy/exit/app/` checks: `exit app host checks passed`, `TripwirePresenterChecks: 4 tests PASSED`, `exit app static checks passed`, `exit app resource checks passed`, remote `ExitApp` type-check passed (`52 files`).
