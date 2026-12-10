# App Profiles — `system/sepolicy` patches

Base repository: `system/sepolicy` (branch `oblivios-2026110200`)
Base HEAD: `9123771e56ce4e9c7683a4d60460b94abbc93592`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-add-SELinux-policy-for-oblivios_app_pro.patch` | Task 3 | Register `oblivios_app_profiles_service` in `private/service.te` and `private/service_contexts`, allow `find` only for `system_app`, `platform_app`, `priv_app`, and `exit_app`, exclude from `traceur_app`, and enforce `neverallow` against all other `appdomain` (including `untrusted_app`). |
| `0002-app-profiles-keep-shell-out-of-the-service-the-polic.patch` | Fix | Exclude the service from `shell`'s broad `service_manager find` rule (`private/shell.te`), which broke the `neverallow` of 0001, and register `oblivios_app_profiles` as a service without a fuzzer (`build/soong/service_fuzzer_bindings.go`). `cmd oblivios_app_profiles` therefore needs `adb root`. |

Landed with `git am` on the build server's tree on 2026-12-10 (head `796335817816`). The first full build of the tree
with 0001 failed in `plat_sepolicy`, `userdebug_plat_sepolicy`, `sepolicy_neverallows` and `fuzzer_bindings_test`
(emulator build, 2026-12-10); the earlier policy check had compiled the platform CIL without `shell.te`'s rule applying
to the new type.

## Apply

```bash
git -C system/sepolicy am privacy/app-profiles/patches/system-sepolicy/000*.patch
```
