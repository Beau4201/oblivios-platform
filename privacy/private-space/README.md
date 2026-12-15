# privacy/private-space

Hardening patches for Android's existing Private Space (`android.os.usertype.profile.PRIVATE`) in ObliviOS.
Slice 1 (Area A: `PS-01`, `PS-02`, `PS-12`) ensures locking Private Space evicts its credential-encrypted (CE)
storage key immediately with zero open file descriptors in `system_server`, keeps Private Space stopped after
reboot (`startWithParent=false`), defaults auto-lock to device lock, and clarifies the separate-lock setup
guidance while preserving all upstream Private Space protections and per-space opt-out controls.

Design specification: `oblivios-foundation/docs/superpowers/specs/2026-12-15-private-space-hardening-design.md`
(§4.1, §5, §6). Provenance, patch index, and verification log live in [`SOURCE.md`](SOURCE.md).

## Host tests

Pure-JDK contract tests for Area A logic (non-memoized per-user `BoolSetting` defaults, fail-closed malformed
value handling, cross-user `SecurityException` safety, null-safe idempotent `AccountsDb.close()`, and
auto-lock fallback preservation):

```sh
bash privacy/private-space/test/run.sh
```
