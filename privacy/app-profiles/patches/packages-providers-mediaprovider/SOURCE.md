# App Profiles — `packages/providers/MediaProvider` patches

Base repository: `packages/providers/MediaProvider` (branch `freeholdos-2026110200`)
Base HEAD: `7c513e77ed2ff178241639016e2200daea36507c`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-recognize-Android-media-bind-mount-in-F.patch` | Task 5 | Add `/Android/media` to `FuseUtils::containsMount()` and `FuseUtilsTest` so `FuseDaemon` preserves kernel dentry mounts over per-slot `Android/media` bind mounts (`LocalCallingIdentity.java:144,184,896` already resolves `UserHandle.getUserHandleForUid(uid)` for Storage Scopes). |
| `0002-security-an-app-profile-slot-and-another-user-reach-.patch` | Fix (`PRF-004`, `PRF-025`, ADR-442) | A slot and any other user reach no file of each other: refused at every path operation of the FUSE daemon, rows of the other side left out of every MediaStore query unless a URI grant names them, no insert or move into the other side's storage. A media-sharing user that is no clone profile counts as a slot; a real clone keeps the stock sharing. Decisions in `media-provider/src/` (host test and mutants in `media-provider/test/`). Base `d097a9efa`. Compile-checked with the emulator build's commands and planted-error controls. Landed and built on 2026-12-12; `PRF-004` and `PRF-025` pass on the emulator image. Known limits: cached attributes of a name another user looked up, and the artist, album and genre names of a slot in the other user's audio views. |

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/app-profiles/patches/packages-providers-mediaprovider/000*.patch
```
