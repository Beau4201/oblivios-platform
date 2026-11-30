# App Profiles — `system/sepolicy` patches

Base repository: `system/sepolicy` (branch `oblivios-2026110200`)
Base HEAD: `9123771e56ce4e9c7683a4d60460b94abbc93592`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-add-SELinux-policy-for-oblivios_app_pro.patch` | Task 3 | Register `oblivios_app_profiles_service` in `private/service.te` and `private/service_contexts`, allow `find` only for `system_app`, `platform_app`, `priv_app`, and `exit_app`, exclude from `traceur_app`, and enforce `neverallow` against all other `appdomain` (including `untrusted_app`). |

## Apply

```bash
git -C system/sepolicy am privacy/app-profiles/patches/system-sepolicy/000*.patch
```
