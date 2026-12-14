# Source record

## ADR-450: Ink Press A1 boot, shutdown and fallback assets (2026-12-14)

Supersedes ADR-152 and ADR-156 (SovereignOS lighthouse) and amends ADR-219.

### Source vectors

Copied verbatim from `oblivios-foundation/branding/logo-cloud/variants/` (ADR-249, Roboto Flex weight 600 SIL OFL 1.1 no RFN, glyph outlines only — no runtime font loaded or shipped):

- `source/logo-dark.svg`: SHA-256 `328235f4e88fb3ad3e278569df8bbfdee70433697346842b98ae7b7ba35ec22f`
- `source/wordmark-dark.svg`: SHA-256 `8a63e881404ab4e01d9c6adce5fe00cbfe9517d9a09cd08d5b2338e393ba6139`

### Tool versions used to produce `expected-assets.sha256`

- Python 3.13.5 (stdlib only)
- ImageMagick 7.1.1-43 Q16 x86_64
- Chromium 156.0.8078.149 (Debian GNU/Linux 13, headless single-shot SVG rasterization)

Pixel output depends on the Chromium and ImageMagick rasterizer versions; exact SHA-256 hashes of all four generated files are pinned in `expected-assets.sha256` and verified by `tests/test_boot_assets.sh`:

| File | Bytes | SHA-256 |
| --- | --- | --- |
| `bootanimation.zip` | 7,519,371 | `5c29e9328b2588894cd7ca9b740a097b0a94d7f95544321647ef67df3b679765` |
| `shutdownanimation.zip` | 1,267,157 | `e7c8a30f7ca0a66fcdff1296cefe897dc68095604f40fa4d9d63cc7fdce68b93` |
| `android-logo-mask.png` | 60,947 | `dea1dc78c78513d09e2ab2ef2287b84ce2d3751835fc45ff192cb05ce3e67daa` |
| `android-logo-shine.png` | 81 | `aef44ad83ab5b15b385eb4c9c011783721a70dee99b61b31521553047efb3b86` |

### Measured host archive budgets

- `bootanimation.zip` (60 fps): `part0` 50 frames (`c 1 0`, single texture slot max `0.68 MiB`), `part1` 81 active sheen frames (`f 0 60 ... 18`, cached loop total `54.74 MiB` <= `63 MB` spec budget, freed via `glDeleteTextures` at exit).
- `shutdownanimation.zip` (60 fps): `part0` 42 frames (`p 1 0`, single texture slot max `0.68 MiB`), `part1` 1 frame (`16 x 16` `#000000`, `1,024` bytes).
- 30 fps fallback (`--fps 30`): `part0` 25 frames, `part1` 41 active sheen frames (`PAUSE 30`, `f` exit 9 frames), `shutdownanimation.zip` 21 + 1 frames.

### Patches and bases

Every patch was authored in a disposable `git init` repository from verified baseline blobs and checked with `git apply --check` before export.

| Patch | Target project | Baseline | Post-image blob(s) | Purpose |
| --- | --- | --- | --- | --- |
| `branding/0001-oblivios-do-not-install-the-upstream-boot-animation-.patch` | `branding` | tag `2026110200` (`c0115f61f1fe`) | `Android.bp` `4904342` (was `3791c47`) | Disable the upstream `bootanimation_zip` module (`enabled: false`): Soong writes the install rule of every enabled module, also of one that no product lists, and Kati refuses a second rule for `/product/media/bootanimation.zip`. |
| `build-make/0001-oblivios-do-not-ship-the-upstream-boot-animation-z.patch` | `build/make` | tag `2026110200` (`3ec7131c58`) | `base_product.mk`, `target/product/generic/Android.bp` | Exclude upstream GrapheneOS `bootanimation_zip` so it never collides with `oblivios_bootanimation` on `/product/media/bootanimation.zip`. |
| `frameworks-base/0001-oblivios-static-boot-fallback-assets-ADR-450.patch` | `frameworks/base` | stock tag `2026110200` (`ad133394d443`: `android-logo-mask.png` `5512c0ad8a83`, `android-logo-shine.png` `c5d126392eeb`) | `android-logo-mask.png` `9614ea3be823`, `android-logo-shine.png` `e26ba2147eca` | Replace upstream fallback PNGs with the static ObliviOS Ink Press lockup (`452 x 428`) and `16 x 16` `#000000` shine. Zero C++ diff against stock `BootAnimation.cpp`. |
| `vendor-adevtool/0001-oblivios-install-ink-press-boot-and-shutdown-animations.patch` | `vendor/adevtool` | post-Guardian-removal `device-common.mk` (`90c97be40e20`) | `device-common.mk` `abd32188982b` | Add `oblivios_bootanimation` and `oblivios_shutdownanimation` to `PRODUCT_PACKAGES` on every Pixel target. |
| `device-generic-goldfish/0001-oblivios-install-ink-press-boot-animation-in-emulator.patch` | `device/generic/goldfish` | post-Guardian-removal `product/base_phone.mk` (`b630dd1ea016`) | `product/base_phone.mk` `32d40299b77e` | Install `oblivios_bootanimation` and `oblivios_shutdownanimation` on the emulator phone product (ADR-306). |

### Build-tree landing (2026-12-14: build tree and emulator tree; emulator image built)

1. **`frameworks/base` delta on existing build trees (done).** The build-server branches carried the superseded ADR-019/152 commits touching `cmds/bootanimation/BootAnimation.cpp` and the lighthouse PNGs. A revert of the ADR-152 commit did not apply, because the rename commit changed the comment lines of the same hunks. The landing restored the three files to tag `2026110200` in one commit (`git checkout 2026110200 -- <files>`, blobs equal to the tag), then applied `frameworks-base/0001` (post-image blobs `9614ea3be823` and `e26ba2147eca` as predicted).
2. **`vendor/oblivios/bootanimation/` (done).** A repository of its own on the build tree, branch `oblivios-2026100600`, holding `vendor/Android.bp` as `Android.bp` and the two archives generated on the workstation; the SHA-256 of both equal `expected-assets.sha256` before the commit.
3. **`vendor/adevtool` version pins (done).** `vendor-adevtool/0001` changed the head of `vendor/adevtool`; both `vendor/google_devices/{lynx,stallion}/adevtool-version-check.mk` now name the new head, with the old files kept beside them as `.pre-ink-press`.
4. **Release gate:** Sync the updated `check-required-packages.sh` (requiring `/product/media/{bootanimation,bootanimation-dark,userspace-reboot,shutdownanimation}.zip` with `ZIP_STORED` and `452 646` `desc.txt`) to `/srv/oblivios/tools/` before building or signing a release candidate (not done).
5. **`build/make` on a tree that already dropped the package.** `build-make/0001` did not apply to the build tree, which has not listed `bootanimation_zip` since ADR-152; only the comment block of `target/product/base_product.mk` differs, and the landing replaced those three lines.
6. **The upstream module still wrote an install rule (found and landed 2026-12-14).** Soong writes the install rule of every enabled module, also of `bootanimation_zip` of the project `branding`, which no product lists, so the emulator build stopped in Kati with `overriding commands for target .../product/media/bootanimation.zip`, and a `lynx` build would too. `branding/0001` (`Android.bp`, `enabled: false` on `bootanimation_zip`, 4 lines, MIT) was landed on the branch `oblivios-2026110200` of `branding` on the build tree (commit `5886c57`, tree `27254aeb6928`, `Android.bp` `4904342`) and fetched into the emulator tree with the same values. The author line of the package file is the one of the other patches of this package; the diff equals the landed commit. With items 1 to 6 the emulator tree builds (`m -k -j8`, 1 h 36 min).

### Not checked

- Logo trademark and resemblance review remains tracked in `oblivios-foundation/docs/research/licensing-and-branding-review.md` (ADR-249).
- Emulator functional replay (`BOOT-009`) and on-device `lynx`/`stallion` validation (`BOOT-003`–`BOOT-007`): the emulator image of 2026-12-14 holds the archives (byte equal to the files of `vendor/oblivios/bootanimation`, which equal `expected-assets.sha256` by the landing check) and a replay of the animation service shows the ObliviOS cloud logo with its wordmark; it is not compared with the reference, and no `lynx` image holds the package.
