# Tripwire — `packages/providers/MediaProvider` patches

Base repository: `packages/providers/MediaProvider` (branch `oblivios-phase-c-emulator` of the emulator tree)
Base HEAD: `a4a7885b9fc2`
Design: ADR-449; the full record of the Tripwire patches is [`../../SOURCE.md`](../../SOURCE.md).

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-note-media-appop-checks.patch` | Fix (`TRP-006`) | `config_disable_appop_optimisations` defaults to `true`, so MediaProvider notes the media AppOp at every data-delivery check and Tripwire counts every read of Files and media, not the first only. Landed on the emulator tree on 2026-12-15 (head `3cc7f6967`); not module-built, not run on an image. |
| `0002-keep-a-decoy-photo-and-report-opens.patch` | Slice 3 (ADR-472) | `TripwireBait`: a made-up camera-folder photo, armed by system_server through `call()`, left out of the image and files queries of system apps, the picker and the screens of Files; an open by another app is broadcast to system_server. Base `bde1a0acf` (the head with the App Profiles patches). Type-checked only; landed on the emulator tree on 2026-12-24 ([`../../SOURCE.md`](../../SOURCE.md), "Landing of Slice 3"). |
| `0003` to `0009` | Slice 3 (ADR-472, ADR-510) and its review findings | Cache of who the photo is hidden from, path comparison, removal with the switch, the answer of the arm call, thumbnails, a stale cache answer and the order of planting; each row is in [`../../SOURCE.md`](../../SOURCE.md). Base: the tree with `0002`. Type-checked only; landed with `0002`. |

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/tripwire/patches/packages-providers-mediaprovider/000*.patch
```
