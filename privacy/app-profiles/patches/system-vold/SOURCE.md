# App Profiles — `system/vold` patches

**Tree state (2026-12-27):** every patch file of this folder is on the build tree of the phones and in `lynx` image
`2026122701`; a "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `system/vold`
Base HEAD: `a47ab7c0d4be9e89459a268eab314cd3c758ec77`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-bind-mount-per-slot-media.patch` | Task 5 | Bind-mount `/data/media/<slot>/Android/media` onto `/mnt/user/<slot>/<label>/<slot>/Android/media` (with symmetric unmount) for shared-storage profiles (`APP_SLOT`/`CLONE`), and replace single `mSharedStorageMountPath` string with `std::map<int, std::string> mSharedStorageMountPaths` keyed by peer userId so up to 8 `APP_SLOT` profiles sharing user 0 do not overwrite each other's mount records. |
| `0002-clear-peer-mounts-on-parent-unmount.patch` | Audit fix (`AP-25`) | Clears every peer volume's shared-storage mount record on parent User 0 unmount in `EmulatedVolume::unmountFuseBindMounts()` (with sign-safe `peerUserId >= 0 && vol.getMountUserId() == static_cast<userid_t>(peerUserId)`) and documents the FUSE-BPF path where ADR-442 MediaProvider separation enforces isolation. Syntax-checked with `clang++ -fsyntax-only -Werror` against `out-emulator` (`head rc=0`, planted-error probe `rc=1`); `git apply --check` clean; not landed, not built. |
| `0003-forget-bind-path-on-failed-bind.patch` | `AP-AUD-06` | When the second bind of a slot volume fails, the peer volume forgets the path of the first one. Base `8f06da6`; written 2026-12-25; applies to the emulator tree. `EmulatedVolume.cpp` checked with the module's clang command (`-fsyntax-only`): 0 errors, a planted error reported. Landed on the emulator tree on 2026-12-26 (head `614151ceb8bc`); not built. |

## Apply

```bash
git -C system/vold am privacy/app-profiles/patches/system-vold/000*.patch
```
