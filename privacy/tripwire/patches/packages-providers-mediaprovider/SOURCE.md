# Tripwire — `packages/providers/MediaProvider` patches

Base repository: `packages/providers/MediaProvider` (branch `oblivios-phase-c-emulator` of the emulator tree)
Base HEAD: `a4a7885b9fc2`
Design: ADR-449; the full record of the Tripwire patches is [`../../SOURCE.md`](../../SOURCE.md).

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-tripwire-note-every-media-AppOp-check-of-MediaProvid.patch` | Fix (`TRP-006`) | `config_disable_appop_optimisations` defaults to `true`, so MediaProvider notes the media AppOp at every data-delivery check and Tripwire counts every read of Files and media, not the first only. Landed on the emulator tree on 2026-12-15 (head `3cc7f6967`); not module-built, not run on an image. |

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/tripwire/patches/packages-providers-mediaprovider/000*.patch
```
