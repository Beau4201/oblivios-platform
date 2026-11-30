# App Profiles — `system/vold` patches

Base repository: `system/vold`
Base HEAD: `a47ab7c0d4be9e89459a268eab314cd3c758ec77`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-bind-mount-per-slot-Android-media-and-t.patch` | Task 5 | Bind-mount `/data/media/<slot>/Android/media` onto `/mnt/user/<slot>/<label>/<slot>/Android/media` (with symmetric unmount) for shared-storage profiles (`APP_SLOT`/`CLONE`), and replace single `mSharedStorageMountPath` string with `std::map<int, std::string> mSharedStorageMountPaths` keyed by peer userId so up to 8 `APP_SLOT` profiles sharing user 0 do not overwrite each other's mount records. |

## Apply

```bash
git -C system/vold am privacy/app-profiles/patches/system-vold/000*.patch
```
