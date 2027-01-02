# Contributing

How this repository is organised and what a change has to respect.

## Status

This repository is published as source only. No builds, images or update
service are offered, and no device is supported. Issues can be opened where the
host enables them. Pull requests are not accepted yet.

## What this repository is

Isolated ObliviOS framework and platform patches layered over pinned
GrapheneOS revisions. Android source trees, build output, vendor blobs, signing
material and device logs do not belong here. The pinned upstream revisions are
in `oblivios-manifest`.

## How a package is laid out

Each directory with a `README.md` and a `SOURCE.md` is one package:

- `patches/<project>/NNNN-*.patch` are `git format-patch` files for one
  upstream project, named after its AOSP path with `/` replaced by `-`
  (`frameworks-base`, `packages-apps-settings`). Apply the patches of all
  packages for one project together, in the order of `patch-order.txt`, with
  `git am` on the base named in the package's `SOURCE.md`.
- `SOURCE.md` is the provenance record: the base revision, what each patch does
  and why, how it was verified, and what is not verified.
- Own source files (apps, tools, tests) sit beside the patches. Each carries an
  `SPDX-License-Identifier` line.

## Rules for a patch

- **A decision first.** No patch is added without a decision record that names
  it (`docs/governance/decision-log.md` in `oblivios-docs`).
- **Branches are the source.** The patch layer is one git branch per patched
  upstream project and tag, in a local source tree. A change is a commit there
  with the trailer `Patch-File: <package>/<NNNN-short-summary>`, and a repair of
  a change is `git commit --fixup=<commit>` with its own trailer. The patch
  files and `patch-order.txt` are written from the branches by
  `tools/build-vm/export-patches.py` of `oblivios-foundation`. The new commits
  land on the build branch with `git format-patch` and `git am`; upstream files
  are never edited in place on a build tree.
- **Patch files are never edited by hand.** The next export would drop the
  edit. Fix a patch by committing on its branch and exporting again. A patch
  file that a repair was folded into is listed in `retired-patches.tsv`.
- **Keep the diff against upstream small and explain it.** Say in `SOURCE.md`
  why each patch diverges, so a rebase onto a new GrapheneOS release stays
  tractable. Do not weaken a mitigation that GrapheneOS already has.
- **Assets need provenance.** Every image, font or generated file needs a
  documented source, licence and recorded hash in its package's `SOURCE.md`. Do
  not commit a generated file that the package's tools do not produce and its
  hash list does not cover.
- **State what is not verified.** A change that compiled is not a change that
  works. Say which checks ran, on what, and which did not.

## Licence

Apache-2.0 (see `LICENSE` and `NOTICE`). Each patch keeps the licence of the
upstream file it modifies; `NOTICE` lists them. The name ObliviOS and its
logo are not licensed.

## Commits

Plain, functional, English messages in conventional-commits style.
