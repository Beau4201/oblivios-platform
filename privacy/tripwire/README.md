# tripwire

Slice 1 of ObliviOS Tripwire (ADR-449, amending ADR-311; design in `docs/superpowers/specs/2026-12-13-tripwire-design.md` in `oblivios-foundation`): dedicated `TripwireService` in `system_server`, passive AppOps counting across all 5 data surfaces, three write-only hooks (installed apps, accessibility, silent clipboard probe), SELinux isolation to Compartments (`org.oblivios.exit` / `exit_app`), and Compartments UI (`privacy/exit/app/`).

State: Slices 1 to 3 are written and checked without a build (`SOURCE.md`, "Verification"). Slices 1 and 2 are landed on the build tree and the emulator tree ("Landing of Slice 2"), Slice 3 on the emulator tree only ("Landing of Slice 3"). Slice 3 is not module-built, and no run on an image or on hardware is recorded for it. Further decoy classes stay gated on per-class ADRs (ADR-168).

| Path | Content |
| --- | --- |
| `system-server/src/com/android/server/tripwire/` | Pure Android-free core: `SurfaceCatalog` (5 surfaces, 17 channels, observation labels), `SessionCoalescer` (60-second quiet-window session coalescing, bounded LRU), `DecoyPolicy` (per-app mode and invisible-bait defaults), `TripwireStore` (in-memory state, baseline subtraction, eviction bounds), `HistoryCodec` (CRC-32C binary codec with 2 MiB ceiling and strict trailing-byte checks), `PendingWipes` (marker files for history deletes of a profile that is not reachable). |
| `system-server/test/` | `TripwireCoreTest.java` (21 host tests under `--release 17 -Xlint:all -Werror`), `run.sh`, `mutate.py` (49 parallel mutants across all 6 core files). |
| `media-bait/` | Copies of `DecoyFile` and `TripwireBait` of MediaProvider and their tests: `test/run.sh` (the search alone), `test/real.py` (the real providers on the host: fixed cases, attacks, renames beside queries, and random walks), `test/mutate.py`. |
| `decoy-provider/` | What the providers use to serve a decoy in place of the owner's people, calls, messages and calendar, and the tests. `test/twin.py` asks the real providers about real rows and about the decoy and fails on a difference: the people without a word, then `calls`, `calendar`, `messages` and `types` (ADR-530, ADR-533). `door` asks the library alone, and `life` walks through calls, drops and restarts in any order (`DecoyWalkTest`, ADR-524). `test/twin_mutate.py` runs the mutants of all seven. |
| `patches/frameworks-base/` | `0001` (AIDL, `@hide` permissions, EventLog tags `51720`–`51722`), `0002` (`TripwireService`, `TripwireInternal`, core copies, `SystemServer`), `0003` (write-only hooks in `ComputerEngine`, `AbstractAccessibilityServiceConnection`, `ClipboardService`). |
| `patches/system-sepolicy/` | `0001` (`tripwire_service` type, `service_contexts`, `exit_app`-only `find` + `neverallow`, `shell`/`traceur_app`/`system_app` exclusions, `service_fuzzer_bindings.go` exemption). |
| `tools/` | `check-copies.py` (verifies byte-for-byte match between `system-server/src/` and `patches/frameworks-base/0002`, and between the ExitApp AIDL copies and `0001`), `check-sepolicy.py` (verifies required rules and exclusions in `patches/system-sepolicy/0001`), `typecheck-frameworks-remote.sh` (read-only remote type-check against exact ninja `javac` classpaths with per-file error probes). |

Run locally:

```sh
privacy/tripwire/system-server/test/run.sh
python3 privacy/tripwire/system-server/test/mutate.py
python3 privacy/tripwire/tools/check-copies.py
python3 privacy/tripwire/tools/check-sepolicy.py
```

Run read-only remote type-check (pass host/paths via environment variables):

```sh
TRIPWIRE_BUILD_SSH=<ssh-host> TRIPWIRE_SCRATCH=<remote-scratch-root> AOSP_TREE=<remote-tree> \
  privacy/tripwire/tools/typecheck-frameworks-remote.sh <disposable-fwb-repo> <base-commit>
```
