# App Profiles — `packages/providers/MediaProvider` patches

Base repository: `packages/providers/MediaProvider` (branch `freeholdos-2026110200`)
Base HEAD: `7c513e77ed2ff178241639016e2200daea36507c`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-recognize-Android-media-bind-mount-in-F.patch` | Task 5 | Add `/Android/media` to `FuseUtils::containsMount()` and `FuseUtilsTest` so `FuseDaemon` preserves kernel dentry mounts over per-slot `Android/media` bind mounts (`LocalCallingIdentity.java:144,184,896` already resolves `UserHandle.getUserHandleForUid(uid)` for Storage Scopes). |

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/app-profiles/patches/packages-providers-mediaprovider/000*.patch
```
