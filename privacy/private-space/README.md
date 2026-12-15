# privacy/private-space

Hardening patches for Android's existing Private Space (`android.os.usertype.profile.PRIVATE`) in ObliviOS.
Slice 1 (Area A: `PS-01`, `PS-02`, `PS-12`) ensures locking Private Space evicts its credential-encrypted (CE)
storage key immediately with zero open file descriptors in `system_server`, keeps Private Space stopped after
reboot (`startWithParent=false`), defaults unset auto-lock fallbacks in `UserManagerService` to device lock
(including arming the keyguard listener on post-boot creation), and clarifies the separate-lock setup
guidance while preserving mid-setup resilience, all upstream Private Space protections, and per-space opt-out controls.

Design specification: `oblivios-foundation/docs/superpowers/specs/2026-12-15-private-space-hardening-design.md`
(§4.1, §5, §6). Provenance, patch index, and verification log live in [`SOURCE.md`](SOURCE.md).

## Host tests

Pure-JDK standalone logic-model tests mirroring Area A control flow (non-memoized per-user `BoolSetting`
defaults, fail-closed malformed value handling, same-user and cross-user `SecurityException` safety,
null-safe idempotent `AccountsDb.close()`, and post-boot auto-lock listener registration/deduplication).
These tests verify the standalone contract model without Android SDK jars; compilation against the AOSP
tree is verified separately via build-server `javac`/`aapt2` checks (see [`SOURCE.md`](SOURCE.md)):

```sh
bash privacy/private-space/test/run.sh
```
