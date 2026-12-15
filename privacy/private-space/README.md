# privacy/private-space

Hardening patches for Android's existing Private Space (`android.os.usertype.profile.PRIVATE`) in ObliviOS.
Slice 1 (Area A: `PS-01`, `PS-02`, `PS-12`) makes locking Private Space evict its credential-encrypted (CE)
storage key by default, closes the accounts database `system_server` kept open, and states at setup what a
separate lock protects. Upstream Private Space protections and the per-space opt-out stay as they are.

Design specification: `oblivios-foundation/docs/superpowers/specs/2026-12-15-private-space-hardening-design.md`
(§4.1, §5, §6). Provenance, patch index, and verification log live in [`SOURCE.md`](SOURCE.md).

## Host test

`test/BoolSettingDefaultTest.java` applies patch `0002` to the upstream `BoolSetting.java` and runs the result
against small stubs. `ExtSettings.isPrivateProfileUser` and `AccountsDb.close()` are not covered on the host:
rows `PSP-001` and `PSP-010` and `AccountsDbTest` of patch `0001` cover them.

```sh
bash privacy/private-space/test/run.sh <frameworks/base at the base commit of SOURCE.md>
```
