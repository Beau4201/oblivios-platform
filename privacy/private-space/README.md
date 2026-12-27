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

`test/DomainVerificationLegacySettingsTest.java` applies patch `0003` (`PS-13`) to the upstream
`DomainVerificationLegacySettings.java`, runs it against the stubs in `test/stubs/` and reads what would be written to
`packages.xml` through a `SettingsXml` stub. `PATCH=none` compiles the unpatched file: the test must then fail to
compile. The call sites in `DomainVerificationService` are not covered on the host: row `PSP-006` covers them.

```sh
bash privacy/private-space/test/run-legacy-settings.sh <frameworks/base at the Slice 2 base commit of SOURCE.md>
```

`test/run-names-of-the-locked-space-test.sh` and `test/run-space-log-and-panel.sh` run the patched classes of the permission
app, the services and SystemUI in Robolectric (ADR-542). They need the output of an emulator build (`AOSP_TREE`, by default
`~/aosp/platform-primary`) and take a repository with the patches applied:

```sh
bash privacy/private-space/test/run-names-of-the-locked-space-test.sh <packages/modules/Permission> [<test method> ...]
bash privacy/private-space/test/run-space-log-and-panel.sh <frameworks/base> <stop|log|removed|panel|recent|dialog|dialog-v2> [<test method> ...]
```

`test/run-logd-test.sh` builds the unit tests of `logd` with the patched files for the host, under the address and
undefined-behaviour sanitizers, and adds `on-host-logd/CommandsTest.cpp`: what a client of the command socket gets
(ADR-544). Sources that the repository does not hold come from `AOSP` (by default `~/aosp/platform-primary`):

```sh
bash privacy/private-space/test/run-logd-test.sh <system/logging> [<gtest filter>]
```
