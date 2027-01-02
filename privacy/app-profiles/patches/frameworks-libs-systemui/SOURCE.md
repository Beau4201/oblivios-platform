# App Profiles — `frameworks/libs/systemui` patches

**Tree state (2026-12-27):** every patch file of this folder is on the build tree of the phones and in `lynx` image
`2026122701`; a "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `frameworks/libs/systemui` (the icon loader `iconloaderlib`)
Base HEAD: `2b48d4c9eeaf` (emulator tree, 2026-12-15)
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`), ADR-456 (`2026-12-15-setup-style-screens-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-profile-badge-in-icon-loader.patch` | Task 10, setup-style Task 6 | `BitmapInfo` gets the field `profileBadge` (`PROFILE_BADGE_NONE` or `BitmapInfo.profileBadgeOf(glyph, color)`, twelve glyphs and eight colours), `withProfileBadge`, and `getBadgeDrawable` draws it ahead of the user-type badge. It is not in the persisted flags and the cache release version is not bumped: the owner can rename a profile, so the caller sets the field at draw time (`packages-apps-launcher3` 0001). `BadgeProvider.getProfileDrawable` builds a `UserBadgeDrawable` of the glyph on the chosen colour, white glyph on the colour, and the themed colours for a themed icon. The twelve glyph drawables (`ic_app_profile_badge_00` to `_11`, the stock badge's 0.6 scale in a 24 viewport) and the two lists (`app_profile_badge_glyphs`, `app_profile_badge_colors`) are in their own files; their order is the contract with `packages-apps-settings` (`ic_app_profile_badge_00..11`, `app_profile_badge_color_0..7`). |
| `0002-harden-badge-provider-bounds-and-cache.patch` | Audit fix (`AP-26`) | Bounds-checks `profileBadge` glyph and color indices in `BitmapInfo.kt` and `BadgeProvider.kt`, returns a non-null fallback drawable on out-of-range or missing resource IDs, and caches the glyph resource IDs and color values in `AppProfileBadgeCache` so `getProfileDrawable` does not allocate and recycle two `TypedArray`s on every icon draw. Base `ca50cf6` (`0001`). Type-checked with `kotlinc` against `out-emulator` `Launcher3QuickStepLib` (`base=0 head=0`, planted-error probe `rc=1 errors=1`); `git apply --check` clean; not landed, not built. |

SystemUI uses the same lib; this patch changes nothing for it until it sets `profileBadge`. The notification badge of a slot
app is drawn by SystemUI as before and is not part of this series.

## Landing 2026-12-15 `[measured]`

`0001` landed on the emulator tree with `git am` (head `ca50cf6`, from `2b48d4c`; the project stands on a detached head); not built,
not run on an image. The first `git am` failed because the patch was made with paths from `iconloaderlib/`, one level too deep: the
repository is `frameworks/libs/systemui`, so the patch names `iconloaderlib/src/...`. `am --abort` left the tree as it was, and the
patch in this package is the corrected one.

2026-12-16: landed on the build tree with `git am` (head `94dae51`, from `2b48d4c9eeaf`) on the new branch `oblivios-2026110200`;
the project stood on a detached head. Not built there.

## Checks `[measured]`

Written in a disposable repository (`.worktrees/iconloaderlib-app-profiles`, base `2b48d4c9eeaf`, made with `git init`).
`BitmapInfo.kt` and `BadgeProvider.kt` are compiled with the Kotlin compiler of the tree against the class path of
`Launcher3QuickStepLib`'s Kotlin build in the emulator build (base: 0 errors, changed: 0 errors, a planted error in
`BadgeProvider.kt` is found), and the Launcher3 files that use them are compiled against the result. The resources are not
checked by a compiler: the module build is their first compile. Not built, not seen on a screen.

## Apply

```bash
git -C frameworks/libs/systemui am privacy/app-profiles/patches/frameworks-libs-systemui/000*.patch
```

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/frameworks-libs-systemui/0002-harden-badge-provider-bounds-and-cache.patch` | `patches/frameworks-libs-systemui/0001-profile-badge-in-icon-loader.patch` |
