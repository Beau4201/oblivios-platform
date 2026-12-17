# App Profiles — `packages/providers/MediaProvider` patches

Base repository: `packages/providers/MediaProvider` (branch `freeholdos-2026110200`)
Base HEAD: `7c513e77ed2ff178241639016e2200daea36507c`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-recognize-media-bind-mount.patch` | Task 5 | Add `/Android/media` to `FuseUtils::containsMount()` and `FuseUtilsTest` so `FuseDaemon` preserves kernel dentry mounts over per-slot `Android/media` bind mounts (`LocalCallingIdentity.java:144,184,896` already resolves `UserHandle.getUserHandleForUid(uid)` for Storage Scopes). |
| `0002-slot-and-user-share-no-file.patch` | Fix (`PRF-004`, `PRF-025`, ADR-442) | A slot and any other user reach no file of each other: refused at every path operation of the FUSE daemon, rows of the other side left out of every MediaStore query unless a URI grant names them, no insert or move into the other side's storage. A media-sharing user that is no clone profile counts as a slot; a real clone keeps the stock sharing. Decisions in `media-provider/src/` (host test and mutants in `media-provider/test/`). Base `d097a9efa`. Compile-checked with the emulator build's commands and planted-error controls. Landed and built on 2026-12-12; `PRF-004` and `PRF-025` pass on the emulator image. Known limits: cached attributes of a name another user looked up, and the artist, album and genre names of a slot in the other user's audio views. |
| `0003-refresh-usercache-guard-update-null-userid.patch` | Audit fix (`AP-09`, `AP-24`) | `UserCache.getSeparatedUserIds()` reads `UserManager.getEnabledProfiles()` on every call, so a slot that was added since is separated at once (no broadcast, no cached list, one Binder call per query); `updateInternal()` calls `assertPathUserNotSeparated` so a slot cannot overwrite another user's MediaStore rows; the query filter is `ifnull(_user_id, 0) NOT IN (...)`, so a row whose `_user_id` is SQL `NULL` counts as user 0's (`AP-09`, `AP-24`). Host test `UserSeparationTest` 10 checks passed; `media-provider/test/mutate.py` 10 of 10 mutants killed. Type-checked 3 Java files against `out-emulator` (`head=0`, planted-error probe `24`); `git apply --check` clean; not landed, not built. |

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/app-profiles/patches/packages-providers-mediaprovider/000*.patch
```
