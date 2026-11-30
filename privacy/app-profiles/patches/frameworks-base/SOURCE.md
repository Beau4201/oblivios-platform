# App Profiles — `frameworks/base` patches

Base repository: `frameworks/base` (branch `oblivios-2026110200`)
Base HEAD: `4097b1b9040dd40042e17dddbd2b6c3e8b7e25ec`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-add-USER_TYPE_PROFILE_APP_SLOT-and-zero.patch` | Task 2 | Define `USER_TYPE_PROFILE_APP_SLOT` (`@SystemApi`, `core/api/system-current.txt`), `UserInfo.isAppSlotProfile()` / `usesSharedParentInfrastructure()`, `UserTypeFactory.getDefaultTypeProfileAppSlot()` (`maxAllowedPerParent=8`, `deleteAppWithParent=false`), and strict zero-bloat allowlist branch in `UserSystemPackageInstaller`. |
| `0002-app-profiles-add-AppProfilesService-AIDL-permissions.patch` | Task 3 | Add `IAppProfilesService` AIDL, `AppProfileInfo`/`SlotInfo` Parcelables, `AppProfilesInternal`, `AppProfilesController`/`AppProfilesService` (`oblivios_app_profiles`), `MANAGE_APP_PROFILES`/`READ_APP_PROFILES` (`signature|privileged` + privapp allowlists), and `SystemServer` startup. |

## Apply

```bash
git -C frameworks/base am privacy/app-profiles/patches/frameworks-base/000*.patch
```
