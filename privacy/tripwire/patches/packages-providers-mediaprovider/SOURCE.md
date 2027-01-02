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
| `0010` to `0014` | Review findings of the delta review (`TW3-REV-25`, `-26`, `-32` to `-34`) | The hidden apps are stored before the call is answered, a photo without a row is scanned, and the arm call and the plant answer to what is on disk; each row is in [`../../SOURCE.md`](../../SOURCE.md). Base: the tree with `0009`. Type-checked only; landed on 2026-12-26. |
| `0015` to `0019` | ADR-520 (`TW3-REV-37`, `-41`) | A renamed or moved photo is followed, hidden and counted, and a plant that was overtaken is dropped. Base: the tree with `0014`. `DecoyFile` has a host test, the rest is type-checked only; landed on 2026-12-26. |
| `0020` to `0027` | Delta review of 2026-12-25 (`TW3-REV-42` to `-45`, `-47`, `-51`; ADR-522) | Only the photo counts at its stored path, the walk skips `Android/data` and `obb`, a new scan is followed by its row id, video and audio queries leave it out, a new row is left out before it is told, and the path answer holds the digest (with `frameworks/base` `0055`). Base: the tree with `0019`. `DecoyFile` has a host test, the rest is type-checked only; landed on 2026-12-26. |
| `0028` to `0030` | Second delta review of 2026-12-25 (`TW3-REV-53` to `-55`; ADR-522) | A photo that is nowhere loses its path, so the file that took it is shown and not reported; the walk enters the folders of apps; genre and playlist members leave the photo out. Base: the tree with `0027`. `DecoyFile` and `TripwireBait` have a host test, the queries of `0030` are type-checked only; landed on 2026-12-26. |
| `0031` to `0039` | Findings of the runs on the real classes, 2026-12-25 (`TW3-REV-58` to `-64`, `-67` to `-75`; ADR-540) | The photo is one value with one rule that says which file it is, thumbnails count by each address, the record is compared with the files after a start, three rows that should not be there are dropped (the one that a scan leaves for the photo, the one of a copy that took its place, the one that our own scan leaves for another file), and the decoy is never written over a file that is there. Base: the tree with `0030`. Run on the host against the real `MediaProvider` (`../../media-bait/test/real.py`); landed on 2026-12-26. |
| `0040` to `0042` | Findings of two readers, 2026-12-26 (`TW3-REV-78`, `-79`) | A late row of a scan is known by a place or a size that a photo had, and is dropped only while it has the path that was looked at. Base: the tree with `0039`. Run as the row above; landed on 2026-12-26. |
| `0043`, `0044` | A finding of a reader and one of its test, 2026-12-26 (`TW3-REV-80`, `-81`, ADR-536) | The clean-up of `0034` and `0039` to `0042` and the second scan of `0036` are taken back: nothing of the decoy drops a row because its file is not there. Base: the tree with `0042`. Run as the row above; landed on 2026-12-26. |
| `0045`, `0046` | Findings of a reader and one of their repair, 2026-12-26 (`TW3-REV-82` to `-84`, ADR-537) | A file that an app moves through MediaStore gets a row when the move changed none, and a scan deletes a row only while it did not change since the scan began. Both change what Android does for every app. Base: the tree with `0044`. Run as the row above; landed on 2026-12-26. |

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/tripwire/patches/packages-providers-mediaprovider/00*.patch
```

All patches are on the emulator tree (head `3334d610fb38`, [`../../SOURCE.md`](../../SOURCE.md), "Landing of the repairs of Slices 2
and 3"). `0010` to `0046` apply one after another on `167fd3a0f`. On a tree with the App Profiles patches (`537a2d9c0`) `0030` to `0032`
need `git am -3`, because both change the same lines of `MediaProvider.java`; the merge has no conflict. The merged code is compiled
and run on the host (`../../media-bait/test/real.py`), not on a device.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-providers-mediaprovider/0003-cache-who-the-decoy-photo-is-hidden-from.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0004-compare-the-decoy-path-as-the-file-system-does.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0005-remove-the-decoy-photo-with-its-switch.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0006-answer-the-arm-call.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0008-drop-an-answer-of-an-older-list.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0009-record-the-decoy-path-first.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0010-store-the-hidden-apps-before-answering.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0011-scan-a-decoy-photo-without-a-row.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0012-answer-the-arm-call-after-a-removal.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0013-plant-only-with-the-hidden-apps-stored.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0014-find-a-missing-row-id-again.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0015-drop-a-plant-of-an-overtaken-word.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0019-follow-the-decoy-after-the-transaction.patch` | `patches/packages-providers-mediaprovider/0018-hide-and-count-the-decoy-by-row-and-number.patch` |
| `patches/packages-providers-mediaprovider/0021-move-the-volume-walk-into-decoyfile.patch` | `patches/packages-providers-mediaprovider/0017-follow-a-moved-decoy-photo.patch` |
| `patches/packages-providers-mediaprovider/0022-let-no-app-folder-stop-the-walk.patch` | `patches/packages-providers-mediaprovider/0017-follow-a-moved-decoy-photo.patch` |
| `patches/packages-providers-mediaprovider/0023-leave-the-app-folders-out-of-the-walk.patch` | `patches/packages-providers-mediaprovider/0017-follow-a-moved-decoy-photo.patch` |
| `patches/packages-providers-mediaprovider/0025-leave-the-decoy-out-of-video-and-audio.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0032-count-a-thumbnail-by-each-address.patch` | `patches/packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` |
| `patches/packages-providers-mediaprovider/0035-drop-the-row-of-a-copy.patch` | `patches/packages-providers-mediaprovider/0031-know-the-photo-as-one-value.patch` |
| `patches/packages-providers-mediaprovider/0036-leave-no-row-for-a-file-that-went.patch` | `patches/packages-providers-mediaprovider/0031-know-the-photo-as-one-value.patch` |
| `patches/packages-providers-mediaprovider/0041-know-a-late-row-by-its-place-or-its-size.patch` | `patches/packages-providers-mediaprovider/0040-know-a-late-row-by-its-place.patch` |
