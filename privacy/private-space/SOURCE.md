# Source record

## Base

Build-server trees (read-only snapshot on 2026-12-15):

- `frameworks/base` at `3b5699edcb1ab257e578345709bb6154a93888ca`
- `packages/apps/Settings` at `3635d8faeb049a8ad5abb2ed56828b630875c16d`

## Patches (Slice 1 — Area A: `PS-01`, `PS-02`, `PS-12`)

| Patch | Target | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- | --- |
| `frameworks-base/0001` | `PS-12` (`PSP-010`) | Close `accounts_ce.db` on user stop | `AccountsDb.java`, `AccountsDbTest.java` | Pending export (Task 2) |
| `frameworks-base/0002` | `PS-01` (`PSP-001`, `PSP-002`) | Default immediate session end on lock for Private Space | `BoolSetting.java`, `ExtSettings.java` | Pending export (Task 3) |
| `frameworks-base/0003` | `PS-02` (`PSP-011`) | Disable `startWithParent` and default auto-lock to device lock | `UserTypeFactory.java`, `UserManagerService.java` | Pending export (Task 4) |
| `packages-apps-settings/0001` | `PS-02` (`PSP-011`) | Default Private Space creation auto-lock to device lock and clarify setup copy | `PrivateSpaceMaintainer.java`, `res/values/strings.xml` | Pending export (Task 4) |

## Apply

With no build running and clean build trees:

```sh
git -C frameworks/base am <path>/privacy/private-space/patches/frameworks-base/000*.patch
git -C packages/apps/Settings am <path>/privacy/private-space/patches/packages-apps-settings/000*.patch
```

## Verification

- Host tests (`bash privacy/private-space/test/run.sh`): pending run.
- Build-server `javac` type-checks with planted-error controls: pending Tasks 2–4.
- Emulator validation (`PSP-001`, `PSP-002`, `PSP-010`, `PSP-011`): pending Task 5 landing and build.
