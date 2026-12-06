# Passwords core — Source Provenance

## arm64/libvault_core.so

| Item | Value |
| --- | --- |
| Source | `oblivios-services`, directory `vault-core`, tree of commit `b5e73ab` (`master`; the services working tree was clean when it was copied to the build server). Since then `vault-core` changed only in its `README.md` (checked 2026-11-16, `git diff b5e73ab HEAD -- vault-core`) |
| Toolchain | AOSP `prebuilts/rust-toolchain` 1.93.1, target `aarch64-linux-android`, `cargo build --release --locked --offline`, `panic = "abort"`, `lto`, `opt-level = "z"`, the AOSP clang as linker (`vault-core/tools/env.sh`) |
| Build command | `vault-core/tools/build-android.sh` (copies the tree to the build server, builds, then checks the library itself) |
| SHA-256 | `2f5d7f2f19c643211df3700b9af8e4ad74c10341914fc8a38199fdb5c5f525a3` |
| Size | 1 879 960 bytes |
| Built | 2026-11-10 |
| Reproduced | rebuilt for the rename to ObliviOS (ADR-224): the package prefix of the JNI symbols and the vault format labels changed, no other code (the library of 2026-10-23 was `bfff899f8e21...`, 1 880 168 bytes, `org.freeholdos`); built twice from the clean working tree (`rsync` copy without `.git` and `target`), into two cargo target directories: same SHA-256. The previous library (`0a02361b52ed...`, 1 854 288 bytes, from `7e92361`) lacked the field caps of a CSV record and of a CSV file, the size check of an export, the lock around the temp file of a write and the overflow checks of the release profile (review of 2026-10-23, P-14, P-19, P-21, P-22). |
| Needed libraries | `libc.so`, `libdl.so`, `libm.so` (`readelf -d`, read on the workstation) |
| Exports | the 23 `Java_org_oblivios_passwords_core_VaultCore_*` functions of `jni.rs` and nothing else (checked by `build-android.sh`) |
| Imports | no network function (`socket`, `connect`, `getaddrinfo` and the like); checked by the build script |
| Dependencies | `vault-core/Cargo.lock` (73 crates); versions, checksums and licences in `vault-core/SOURCE.md` |

## x86_64/libvault_core.so

For the emulator image (the decoy's vault is made by the app, ADR-432, and the emulator is x86_64); lynx and stallion use
the arm64 library above.

| Item | Value |
| --- | --- |
| Source | `oblivios-services`, directory `vault-core`, tree of commit `fa8a99a` (`master`; the services working tree was clean when it was copied to the build server). The library code is that of the arm64 library: `vault-core` changed since `b5e73ab` only in its `README.md` and in the two x86_64 build scripts |
| Toolchain | AOSP `prebuilts/rust-toolchain` 1.93.1, target `x86_64-linux-android`, `cargo build --release --locked --offline`, `panic = "abort"`, `lto`, `opt-level = "z"`, the AOSP clang as linker. The link stubs and the bionic start files (`crtbegin_so.o` and the others) are the checked-in prebuilts `prebuilts/runtime/mainline/runtime/sdk/android/x86_64/lib`, the `liblog.so` stub is `prebuilts/vndk/v34/x86_64/arch-x86_64/shared/llndk-stub/liblog.so` (`vault-core/tools/env-x86_64.sh`); no AOSP out directory holds an x86_64 build |
| Build command | `vault-core/tools/build-android-x86_64.sh` (copies the tree to the build server, builds, then checks the library itself) |
| SHA-256 | `c5e82042c6c9120c7f31bb9705dbc5bd37fd8b11c3d699d7dbd6182b9cbefb0d` |
| Size | 1 791 472 bytes |
| Built | 2026-12-06 |
| Reproduced | built twice from the clean working tree (`rsync` copy without `.git` and `target`), into two cargo target directories: same SHA-256 and `cmp` identical. Not run: the library on an emulator (`selfTest` and the vault rows wait for the first emulator image) |
| Needed libraries | `libc.so`, `libdl.so`, `libm.so` (`llvm-readelf -d`, read on the build server) |
| Exports | the 23 `Java_org_oblivios_passwords_core_VaultCore_*` functions of `jni.rs` and nothing else (checked by the build script) |
| Imports | no network function; checked by the build script |
| Dependencies | `vault-core/Cargo.lock` (73 crates), as for arm64 |

`check-prebuilt.sh` compares each file with the hash of its section and fails on a mismatch, so a library cannot change
without this record changing. A new `libvault_core.so` is made only by `build-android.sh` (arm64) or
`build-android-x86_64.sh` (x86_64) from a commit of `oblivios-services`; its section then gets the new commit, hash and
size, and the two-build comparison is repeated.

The licences of the crates (MIT, Apache-2.0, BSD-3-Clause) and the notice of the SecLists word list (MIT) ship with the
app; Task 17 of the plan adds them to the notices.
