# Source record

## Base

GrapheneOS `platform_packages_inputmethods_LatinIME` as checked out on the build server on 2026-10-29: branch `freeholdos-2026100600` at `92692cfef` (manifest tag `2026100600`), which holds `keyboard/restyle` `0001` and `0002` as `731facff8` and `6f0d935ba`. The patch edits `LatinIME.java` next to the hunks of `0002`, so it applies on top of that package.

The patch was authored in a disposable local git repository (`.worktrees/keyboard-autofill-chips/`, gitignored) that held only `java/` and `common/` of that checkout, read-only from the server. The edits of existing files are made by `tools/keyboard/chips-latinime.py` of `freeholdos-foundation` (not published), which asserts that every old text exists exactly once and writes nothing on a conflict; the new files are plain files. Landed with `git am` on the live branch on 2026-10-29 (no build running, tree clean, `git apply --check` first; a rollback ref `freeholdos-2026100600-before-chips` points at `92692cfef`) as `7370e572a`. `git am` gives another hash than the local commit; the git tree hashes of `java/src`, `java/res` and `java/Android.bp` of the landed branch equal those of the local repository (`82733f82...`, `7f7802c3...`, `1fb372b7...`).

## Patch

| Patch | Subject | Files | Why it diverges from upstream |
| --- | --- | --- | --- |
| `0001` | show inline autofill suggestions as chips in the suggestion strip | New: `AutofillChipPolicy`, `AutofillChipStyle`, `AutofillChipRow`, `AutofillChipController` (package `suggestions`), `values/freeholdos_autofill_chips.xml`, two chip background drawables. Changed: `Android.bp`, `res/xml/method.xml`, `res/layout/suggestions_strip.xml`, `SuggestionStripPasteController`, `SuggestionStripView`, `LatinIME` | Upstream has no inline suggestion support and no row for it in the strip. The module links `androidx.autofill_autofill` (prebuilt of the tree) for the style of a chip; `method.xml` opts in with `supportsInlineSuggestions` and not with the touch-exploration variant; the strip layout gets a chip row in the cell of the suggestions and the paste actions; the paste controller gives the row priority over an automatic paste button and over the word suggestions; `LatinIME` builds the request, shows the response, tells the row about typed characters and keeps the strip visible on a password field while chips are there. |

| `0002` | offer the chips again when the field is empty | Changed: `AutofillChipPolicy`, `AutofillChipController`, `SuggestionStripView`, `LatinIME` (one comment) | ADR-207: a typed or deleted character ended the offer until the next request. The platform sends the unfiltered response when the text of the field is empty (`InlineFillUi.includeDataset`, `[verified-in-source]` in the tree of the build server), and the policy dropped it. `onFieldEmpty` forgets the typing; the controller calls it only after typing and only when `isTextFieldEmpty` of the editor says so, asked through a new method of the listener that `SuggestionStripView` answers with the existing `Listener.isTextFieldEmpty`. No new permission or call into the app on a response without typing. |

| `0003` | let the autofill chips take the strip from the contact notice | Changed: `SuggestionStripPasteController`, `SuggestionStripView` | ADR-453 (owner, 2026-12-15): the notice `Suggest contact names? Touch for info.` kept the strip from the chips, so a new phone offered no login chip until the notice was tapped or timed out. The notice now does not show while there are chips and chips that appear take its place. No new permission, and nothing of a suggestion is read. |

Authored in a disposable repository (`.worktrees/keyboard-chips-notice/`) on `java/` and `common/` of LatinIME at `12d25a60570e`, the head of the build server and of the emulator tree on 2026-12-15 (branch `oblivios-2026110200`, same blob hashes, trees clean). Host checks passed with the new guard `G7` (the unpatched files fail it twice); the type-check on the build server ends `typecheck: OK` and a planted error ends `typecheck: FAILED (javac)`. Landed with `git am` on the build server's branch on 2026-12-15 as `1ce6ce7b4` (head, clean tree and `git apply --check` first) and brought to the emulator tree by a fast-forward. `LatinIME` built for the emulator (`m LatinIME`, the dex of the APK holds the new call of `hasAutofillChips`), pushed into `/product` of the image `2026112300`: `ACH-007` passes and `ACH-005` is partial (validation matrix). No image holds the patch.

Changed upstream lines carry a `freeholdos:` comment saying why.

`0002` was authored in the same local repository as a second commit (`758ba89`); its four edits were made as exact single-occurrence text replacements. Packages `0001` and `0002` applied with `git am` to the base import give the same git tree (`0a76b36b...`) as the local repository, and `git apply --check` of `0002` on the live branch `freeholdos-2026100600` at `7370e572a` (tree clean) exits 0. It was landed on that branch with `git am` on 2026-10-30 as `8a5787c9f` (read back: four files changed, 25 insertions, 3 deletions, the stat of this patch).

## Rebase notes

Upstream lines touched: one `static_libs` entry of `Android.bp`, the root element of `method.xml`, one place in `suggestions_strip.xml` (before `paste_actions`), nine places in `SuggestionStripPasteController`, five in `SuggestionStripView` and ten imports and hooks in `LatinIME` (`onEvent`, `onTextInput`, `onStartBatchInput`, `onFinishInputInternal`, `updateSuggestionStripVisibility`, plus two new overrides). Re-run `tools/keyboard/chips-latinime.py` on a new base instead of resolving conflicts.

## Verification

- `checks/run-host-checks.sh <java dir>` on the local repository (its `java` tree has the same git hashes as the landed one): `host checks passed: AutofillChipPolicy 28`, the guard self-test catches all 12 broken trees and passes the clean one, `chip guards: OK`, `22 killed, 0 survived, 0 errors`, `all chip host checks passed`. The guards on the unpatched base fail with `G4` and `G5`.
- `tools/build/typecheck-latinime.sh` (with the `androidx.autofill` jar) on the local repository and on the landed tree: `typecheck: OK`; with the original script, 11 errors naming `UiVersions`.
- Module build `m -j6 -k LatinIME PasswordsApp` for `lynx-cur-userdebug` (`tools/build/build-chips-modules.sh`, `OFFICIAL_BUILD=true`, ccache), exit code 0: `LatinIME.apk` (`2ef4be5e...`) has `supportsInlineSuggestions` true in `method.xml`, no touch-exploration attribute, no permission beyond the stock list (no `INTERNET`), and its dex holds `androidx.autofill.inline.UiVersions`, `AutofillChipController`, `AutofillChipRow` and `onCreateInlineSuggestionsRequest`.
- With `0002` (local repository, 2026-10-30): `host checks passed: AutofillChipPolicy 35`, the guard self-test catches all 14 broken trees (new guard `G6`: the controller offers again after typing only when the editor is empty, and does so somewhere) and passes the clean one, `chip guards: OK`, `25 killed, 0 survived, 0 errors` (three new mutants of `onFieldEmpty`), and the two mutations of the real controller (the empty check removed, the call removed) are caught by `G6`; `typecheck: OK` on the tree, and a copy without the new `isFieldEmpty` override fails with `is not abstract and does not override` (`typecheck: FAILED (javac)`). The existing check `also after the field was emptied again` had pinned the old behaviour and now reads `also for one chip`.
- `ACH-007` passed on `lynx` `2026110203` with `0002` (2026-11-03). Not run for `0001` to `0003`: rows `ACH-006` and `ACH-008` to `ACH-016` of the validation matrix.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-inputmethods-latinime/0002-offer-chips-when-field-empty.patch` | `patches/packages-inputmethods-latinime/0001-inline-autofill-chips-in-strip.patch` |
| `patches/packages-inputmethods-latinime/0003-chips-take-strip-from-contact-notice.patch` | `patches/packages-inputmethods-latinime/0001-inline-autofill-chips-in-strip.patch` |
