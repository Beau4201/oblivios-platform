# Source record: Tripwire Slice 1 (ADR-449)

Design: `docs/superpowers/specs/2026-12-13-tripwire-design.md` in `oblivios-foundation` (ADR-449, amending ADR-311).
Open work: `docs/product/status-privacy-and-identity.md` in `oblivios-foundation`, section Tripwire.

State: Slice 1 patches and Compartments UI (`privacy/exit/app/`) are authored and verified by host unit tests, mutation tests, copy checks, SELinux static checks, and read-only remote type-checks against the exact module `javac` classpaths. Landed on the build tree and the emulator tree on 2026-12-14 (with `privacy/exit/app/` copied into `vendor/oblivios/exit`) and in the emulator images since; the first phone image that holds it is `lynx` `2026122701` (built and flashed 2026-12-27). The results of `TRP-001` to `TRP-014` are in `docs/quality/validation-matrix.md` of `oblivios-foundation`. A row below that says "not built" states the day of its landing; what an image holds is read with `tools/docs/image-contents.py --image <number>` there.

## Base

| Project | Revision |
| --- | --- |
| `frameworks/base` | `4a309cc22dc113bba179cdd9f251bd551a138301` |
| `system/sepolicy` | `796335817816ba69ea4739cb7909386fbafe6b1b` |

## Patches

| Patch | Subject | Why it diverges from upstream |
| --- | --- | --- |
| `frameworks-base/0001-binder-interface-permissions-event-log.patch` | tripwire: add Binder interface, permissions, and EventLog tags | Adds the private `ITripwireService` Binder AIDL and parcelables under `core/java/com/android/internal/tripwire/`, three `@hide` `signature|privileged` permissions (`org.oblivios.permission.MANAGE_TRIPWIRE`, `REPORT_TRIPWIRE`, `READ_TRIPWIRE_DECOY_CONFIG`) in `core/res/AndroidManifest.xml` with strings in `core/res/res/values/strings.xml`, and EventLog tags `51720` (`tripwire_history`), `51721` (`tripwire_cleared`), `51722` (`tripwire_decoy_changed`) in `EventLogTags.logtags`. |
| `frameworks-base/0002-service-internal-and-registration.patch` | tripwire: add TripwireService, TripwireInternal, and SystemServer registration | Adds `TripwireService` (dedicated `system_server` recorder keeping Compartments log-free), `TripwireInternal` (`LocalServices`), byte-for-byte copies of the 6 host-checked core classes, `isIdentified` in `CompartmentsInternal`/`CompartmentsPolicyService` (no invisible bait for an identified app), and registration in `SystemServer.java` after `AppProfilesService`. Watches 17 AppOps operations passively (13 noted, 4 started/active), excludes platform-signed and system UIDs, isolates `USER_TYPE_FULL_OBLIVIOS_DECOY`, and keeps counts memory-only by default (optional CE-encrypted `history.v1` under `/data/system_ce/<userId>/tripwire/`; a delete for a profile that is not reachable is recorded as a marker file and applied at its unlock). |
| `frameworks-base/0003-write-only-hooks.patch` | tripwire: add write-only hooks in ComputerEngine, Accessibility, and ClipboardService | Adds non-blocking, write-only `TripwireInternal` probes for installed-app queries (`ComputerEngine.java`), accessibility node, tree, focus and screenshot queries (`AbstractAccessibilityServiceConnection.java`), and clipboard reads, pastes and unfocused `hasPrimaryClip`/description probes (`ClipboardService.java`), plus the per-app record removal when a slot app is uninstalled (`AppProfilesService.java`). Never blocks, delays, or alters returned data. |
| `system-sepolicy/0001-service-type-find-rule-neverallows.patch` | sepolicy: add tripwire_service type, exit_app find rule, and neverallow | Defines `tripwire_service` in `service.te` and `service_contexts`, allows only `exit_app` (`org.oblivios.exit`) to `find` it, adds `neverallow { appdomain -exit_app } tripwire_service:service_manager find`, excludes `-tripwire_service` from `shell.te`, `traceur_app.te`, and `system_app.te`, and adds `EXCEPTION_NO_FUZZER` in `build/soong/service_fuzzer_bindings.go`. |
| `packages-providers-mediaprovider/0001-note-media-appop-checks.patch` | tripwire: note every media AppOp check of MediaProvider (`TRP-006`) | Sets `config_disable_appop_optimisations` to `true` in `packages/providers/MediaProvider/res/values/config.xml`. The stock optimisation notes a media AppOp only on the first check of a uid while the process lives (`LocalCallingIdentity.shouldNoteAppOp`), so Tripwire counted the first read of Files and media and no later one (measured: the `READ_MEDIA_IMAGES` time of Harvest `a` stayed on the first read across a second run). Base `a4a7885b9fc2` (the emulator tree's head). Landed on the emulator tree on 2026-12-15 (head `3cc7f6967`); not module-built, not run on an image. |
| `packages-providers-mediaprovider/0002-keep-a-decoy-photo-and-report-opens.patch` | tripwire: keep a decoy photo in the camera folder and report who opens it | ADR-472 with ADR-509. A made-up picture without metadata, `IMG_<date>_<time>.jpg` in `DCIM/Camera` (the naming is assumed, the camera app's source was not read). system_server arms it through `call()`; the image and files queries of system apps and of the apps the system names, the picker and the screens of Files leave it out; an open by another app is broadcast to system_server with the identity of the module. Base `bde1a0acf`. Type-checked, with a planted-error control; no test reaches it. |
| `frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` | tripwire: keep the decoy photo out of the listing of Files | `ExternalStorageProvider` asks MediaProvider for the path (at most once in five seconds) and hides that document. Base `b1aa45c41e52`. Type-checked; no test reaches it. Its review findings are fixed in `0019` to `0021`. |
| `frameworks-base/0004-decoy-mode-people-clipboard.patch` | tripwire: serve People to Substituted apps and add the clipboard decoy switch | Slice 2 (ADR-470, ADR-471): `DecoyPolicy` and the config codec gain the global clipboard decoy switch (a trailing byte; a config without it decodes to off); People is served by override or for an app under the Substituted base profile, Custom or not (`CompartmentsInternal.isSubstituted`), Secrets by override or the switch; `ContactsProvider`, `CalendarProvider` and `TelephonyProvider` get `READ_TRIPWIRE_DECOY_CONFIG` and `REPORT_TRIPWIRE` in `data/etc/privapp-permissions-platform.xml`. Base: the tree with 0001 to 0003. |
| `system-sepolicy/0002-provider-find-rules.patch` | sepolicy: let the data providers find the tripwire service | `priv_app` (contacts, calendar; also every other privileged app without a domain of its own) and `radio` (telephony) may `find` it; every method stays behind a `signature|privileged` permission. |
| `packages-providers-contactsprovider/0001-request-tripwire-permissions.patch`, the same for `telephonyprovider` and `calendarprovider` | tripwire: request the decoy config and report permissions | A permission in the allowlist is granted only to a package that asks for it. Lands in the same build as 0004: with an enforced privapp allowlist, a request without its entry stops the boot. |
| `frameworks-base/0005-keep-own-apps-out-of-substituted.patch` | tripwire: keep the owner's own apps out of the Substituted rule | A preinstalled app, the default dialer and the default SMS app are served People only by a per-app override, never because they are Substituted (ADR-475; a device default of Substituted would otherwise show the owner invented contacts). The state is read for the People surface only, because the clipboard asks the decoy mode inside its own lock (`TW2-REV-01`); `tools/check-substituted-surface.py` holds that and the rule itself. |
| `frameworks-base/0006-return-a-decoy-clip-on-a-silent-denied-read.patch` | tripwire: return a decoy clip on a silent denied read | Slice 2 (ADR-471): at the two denial returns of `getPrimaryClip` in `ClipboardService` an app that is served the Secrets decoy gets a plain-text place name instead of nothing; `TripwireInternal.decoyClipText` and the core classes `ClipDecoy` and `ClipDecoyPlaces` make the text. Base: the tree with 0001 to 0005. |
| `frameworks-base/0007-clipboard-decoy-switch-for-all-apps.patch` | tripwire: let the owner turn the clipboard decoy on for all apps | Slice 2 (ADR-471): the binder method `setClipboardDecoyGlobal` of `ITripwireService` (permission `MANAGE_TRIPWIRE`, writes `DecoyPolicy.withClipboardDecoyGlobal` to the config and logs the change) and `clipboardDecoyGlobal` in `TripwireSettings`, which the Exit app shows as a switch. Base: the tree with 0001 to 0006. |
| `frameworks-base/0008-do-not-report-the-tripwire-history-delete.patch` | do not report the removal of the Tripwire history of a locked user (`PSP-006`) | `TripwireService.deleteHistoryFileLocked` runs from `removeUserOnWorker` while the CE storage of the removed user is locked, and StrictMode reported its `isDirectory` check in a dropbox report that names the user id (`/data/system_ce/<id>/...`, measured on emulator `2026121801` on 2026-12-20, `TripwireService.java:1123`). The check and the delete are wrapped in `StrictMode.getAndDisableCredentialProtectedWhileLocked` and `enableCredentialProtectedWhileLocked` as `UserDataPreparer.destroyUserDataLI` does; the hook of `privacy/private-space` `0039` makes that guard effective. Verified 2026-12-20: type-check on the build server `typecheck: OK` with the planted-error control `typecheck: FAILED`; `git apply --check` on the build tree. Landed 2026-12-20 on the emulator tree and the build tree; not built or run. |
| `frameworks-base/0009-compare-app-with-last-update.patch` | tripwire: show what an app update newly asks or touches | Slice 3, design 5.6: `UpdateLog` (core class), a memory-only baseline of version and requested permissions per package (read at user unlock and on `ACTION_PACKAGE_ADDED`), `TripwireAppDetail` gains `updatedSec`, `newPermissions`, `newChannels` and `newBackgroundChannels`, `ITripwireService.dismissUpdate` (`MANAGE_TRIPWIRE`); `update.v1` beside `history.v1`, written only while history is on and deleted with it. Base: the tree at `b1aa45c41e52` (it holds `privacy/private-space` changes to `TripwireService`). |
| `frameworks-base/0010-keep-update-file-within-history.patch` | tripwire: keep what the update file holds within what history holds | The file holds only channels that `history.v1` holds, so activity from before history was turned on stays in memory; history off clears the stored masks; a full log is cut at the file limit and a permission name over 255 bytes is not kept; a reinstall of the same version with more permissions counts as an update. Base: the tree with 0009. |
| `frameworks-base/0011-never-write-an-update-made-with-history-off.patch` | tripwire: hold the storage lock over an update entry and never write one made with history off | History off and clear could run between the read of the records and the new entry; an entry made or kept with history off was written once history was on again. Base: the tree with 0010. |
| `frameworks-base/0012-keep-platform-permissions-in-the-update-list.patch` | tripwire: keep platform permissions in a full update list | Names starting with `android.` come first under the cap of 64, and a permission the app declares itself is not listed, so that an app cannot push a real permission off the page. Base: the tree with 0011. |
| `frameworks-base/0013-keep-findings-until-dismissed.patch` | tripwire: keep the findings of an update until they are dismissed | A further update adds to an entry that was not dismissed instead of replacing it (owner, 2026-12-23): the comparison still starts before the first of them, and a permission stays listed while the app asks for it. Base: the tree with 0012. |
| `frameworks-base/0014-close-three-gaps-of-the-merged-update-entry.patch` | tripwire: close three gaps of the merged update entry | With nothing recorded before the first update the comparison starts at the later one; the file holds only channels that history holds at the write, so a pruned channel does not return; an `android.*` permission name counts only when a platform-signed package declares it; the cap is 256, above the 79 permissions of the tree's `core/res` with a dangerous or app-op level. Base: the tree with 0013. |
| `frameworks-base/0015-count-the-decoy-login-passwords-reports.patch` | tripwire: count the decoy login that Passwords reports | Slice 3 (ADR-473): the service takes the broadcast `org.oblivios.action.TRIPWIRE_PASSWORDS_DECOY` only from `org.oblivios.passwords` of the system image, by the identity the system gives, and records channel `PASSWORDS_DECOY` for the named app in the same user; a fill is a decoy hit. The choice per app lives in Passwords, so Passwords needs no permission and the Secrets override key needs no split. Type-checked (`typecheck: OK`); no test reaches it. Base: the tree with 0014. |
| `frameworks-base/0016-count-media-reads-under-storage-scopes.patch` | tripwire: count media reads under Storage Scopes as substituted | ADR-472 point 3 with the owner's choice of 2026-12-23: substitute media is Storage Scopes of the platform, not a filter of our own. A read of the media or documents channel by a package with `STORAGE_SCOPES_ENABLED` counts as substituted. The app page of Compartments offers App info for it, for the owner's user. Type-checked (`typecheck: OK`); no test reaches it. Base: the tree with 0015. |
| `frameworks-base/0017-arm-the-decoy-photo-and-count-an-open.patch` | tripwire: arm the decoy photo and count an app that opens it | ADR-472 with ADR-509: the Tripwire overview arms the photo (its page states what it is), an unlock of the owner refreshes the Identified apps it is kept from, and a report of the media module records `STORAGE_BAIT_FILE` as a decoy hit. The switch and the Identified change are `0022` and `0023`. Type-checked (`typecheck: OK`); no test reaches it. Base: the tree with 0016. |
| `packages-providers-mediaprovider/0003-cache-who-the-decoy-photo-is-hidden-from.patch` | tripwire: cache who the decoy photo is hidden from | A per-uid answer cached until the next arming, a restore that survives nesting, and `mayKnowPath` for the system and `com.android.externalstorage`. It was written with `0002` and not in its export. |
| `packages-providers-mediaprovider/0004-compare-the-decoy-path-as-the-file-system-does.patch` | tripwire: compare the decoy path as the file system does (`TW3-REV-01`) | An open by a path with ignorable code points is counted. |
| `packages-providers-mediaprovider/0005-remove-the-decoy-photo-with-its-switch.patch` | tripwire: remove the decoy photo when its switch is off (ADR-510) | The arm call carries `remove`: the file and its row go, and what is known stays if the delete fails. The photo is planted only by an arming call, not by the unlock, when storage may not be mounted yet. |
| `frameworks-base/0019` to `0021` | tripwire: compare the path, offer no trash, ask outside a lock (`TW3-REV-01`, `-02`, `-06`) | `ExternalStorageProvider` hides the photo under every spelling of its document id, does not offer to trash it and no longer holds a lock over the call to MediaProvider. Base: the tree with `0018`. |
| `frameworks-base/0022-hide-the-decoy-photo-from-a-newly-identified-app.patch` | tripwire: keep the decoy photo from an app as soon as it is Identified (`TW3-REV-04`) | A change of the Compartments policy tells Tripwire (`TripwireInternal.onCompartmentsPolicyChanged`), which sends the hidden apps again. Base: the tree with `0017`. |
| `frameworks-base/0023-remove-or-plant-the-decoy-photo-with-its-switch.patch` | tripwire: remove or plant the decoy photo with its switch (ADR-510) | `setDefaultBaitEnabled` sends the new state to MediaProvider; off removes the photo and no later unlock or opening plants it. Base: the tree with `0022`. |
| `frameworks-base/0024-serve-one-decoy-answer-per-shared-uid.patch` | tripwire: serve one decoy answer to all packages of a shared uid (`TW2-REV-04`) | The strongest mode of the packages of a uid counts, Substituted is followed only when every package may follow it, and the app page shows the same. Base: the tree with `0023`. |
| `frameworks-base/0025-skip-a-name-without-an-override-key.patch` | tripwire: keep an unusual package name from ending the shared-uid decision (`TW3-REV-07`) | A name of a shared uid that no override can be keyed on is skipped instead of throwing, which made the providers serve the real data. Base: the tree with `0024`. |
| `frameworks-base/0026-keep-what-history-off-added-out-of-the-file.patch` | tripwire: keep what history off added out of the update file (`TW3-REV-08`) | An entry keeps the permissions the file may hold apart from those the page lists: an update made with history off adds only to the second. Base: the tree with `0025`. |
| `frameworks-base/0027-keep-a-dismiss-of-a-closed-profile.patch` | tripwire: keep a dismiss of a finding whose profile is closed (`TW3-REV-10`) | A dismiss that cannot reach the profile's file leaves a mark in the owner's storage and is applied when the profile is loaded. Base: the tree with `0026`. |
| `frameworks-base/0028-say-the-decoy-word-again.patch` | tripwire: say the word to MediaProvider again when it got no answer (`TW3-REV-12`) | Said again after a minute, five tries; a new arm stays asked for until one call is answered. Base: the tree with `0027`. |
| `frameworks-base/0029-plant-the-decoy-photo-from-its-own-call.patch` | tripwire: plant the decoy photo from its own call, not from any overview (`TW3-REV-17`) | `armDecoyPhoto` is appended to the interface; Exit calls it from the Tripwire overview, whose foot states the photo. `getOverview` no longer plants. Base: the tree with `0028`. |
| `frameworks-base/0030-ask-again-soon-for-a-missing-decoy-path.patch` | tripwire: ask again soon when there is no decoy path (`TW3-REV-13`) | Files keeps "no path" for one second, a path for five. Base: the tree with `0029`. |
| `frameworks-base/0031-tell-the-app-page-about-contact-scopes.patch` | tripwire: tell the app page when Contact Scopes decide the contacts (`TW2-REV-15`) | One field, the last one of `TripwireAppDetail`. Base: the tree with `0030`. Landed on 2026-12-26. |
| `frameworks-base/0032-answer-a-clipboard-probe-as-the-decoy-read.patch` | tripwire: answer a clipboard probe as the decoy read does (`TW2-REV-12`) | `ClipboardService` only. Base: the tree with `0006`. Landed on 2026-12-26. |
| `frameworks-base/0033-stamp-and-classify-the-clipboard-decoy.patch` | fix: give the clipboard decoy a time and a classification (`TW2-REV-16`) | `ClipboardService` only. Base: the tree with `0032`. Landed on 2026-12-26. |
| `frameworks-base/0034-hold-the-decoy-for-an-accessibility-paste.patch` | fix: give no clipboard decoy to an accessibility paste (`TW2-REV-17`) | `ClipboardService`, `ClipboardManagerInternal`, `ClipboardAccess`, `SecurePasteAccessibility`. Base: the tree with `0033`. Landed on 2026-12-26. |
| `frameworks-base/0035-classify-the-decoy-and-count-a-held-read.patch` | fix: classify the decoy from its first read, record a held read (`TW2-REV-19`, `-21`) | `ClipboardService` only. Base: the tree with `0034`. Landed on 2026-12-26. |
| `frameworks-base/0036-write-a-start-again-after-history-was-off.patch` | fix: write a start of comparison again after history was off (`TW3-REV-19`) | `UpdateLog`. Landed on 2026-12-26. |
| `frameworks-base/0037-drop-dismiss-marks-with-a-wiped-history.patch` | fix: drop the dismiss marks with a wiped history (`TW3-REV-22`) | `PendingWipes`. Landed on 2026-12-26. |
| `frameworks-base/0038-retry-the-decoy-word-until-answered.patch` | fix: tell MediaProvider about the decoy until it answers (`TW3-REV-21`) | `TripwireService.pushDecoyFile`: a minute longer each time, at most an hour apart. Landed on 2026-12-26. |
| `frameworks-base/0039-hide-the-decoy-photo-in-manage-mode.patch` | tripwire: hide the decoy photo in the manage mode of Files too (`TW3-REV-23`) | `FileSystemProvider.shouldHideInEveryListing`, a new hook for the manage mode and the folder count, overridden by `ExternalStorageProvider`. Base: the tree with `0030`. Landed on 2026-12-26. |
| `frameworks-base/0040-ask-for-the-decoy-path-again-after-a-second.patch` | tripwire: ask for the decoy path again after a second (`TW3-REV-24`) | One cache time of 1 s instead of the 5 s of `0030`. Base: the tree with `0039`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0010-store-the-hidden-apps-before-answering.patch` | tripwire: store the hidden apps before system_server is answered (`TW3-REV-25`) | `TripwireBait.setHidden` commits on the call; no answer when that fails. Base: the tree with `0009`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0011-scan-a-decoy-photo-without-a-row.patch` | tripwire: scan a decoy photo that has no row (`TW3-REV-26`) | Base: the tree with `0010`. Landed on 2026-12-26. |
| `frameworks-base/0041-drop-clear-marks-with-a-wiped-history.patch` | fix: drop the clear marks with a wiped history (`TW3-REV-27`) | `PendingWipes`. Landed on 2026-12-26. |
| `frameworks-base/0042-count-the-retries-of-each-decoy-word.patch` | fix: count the retries of each decoy word (`TW3-REV-28`) | `TripwireService`. Landed on 2026-12-26. |
| `frameworks-base/0043-say-what-is-written-of-a-forgotten-start.patch` | fix: say what a later update writes of a forgotten start (`TW3-REV-29`) | A comment of `UpdateLog`. Landed on 2026-12-26. |
| `frameworks-base/0044-give-the-clipboard-decoy-no-late-scores.patch` | fix: give the clipboard decoy no late scores (`TW2-REV-24`) | `ClipboardService.doClassification` leaves a decoy clip as it was handed out. Landed on 2026-12-26. |
| `frameworks-base/0045-hide-the-decoy-photo-by-document-id.patch` | fix: answer for the decoy photo by document id as for a missing file (`TW3-REV-30`) | One gate in `ExternalStorageProvider.buildFile`, under every operation by id. Base: the tree with `0040`. Landed on 2026-12-26. |
| `frameworks-base/0046-keep-the-decoy-path-without-an-answer.patch` | fix: keep the known decoy path when MediaProvider does not answer (`TW3-REV-31`) | Base: the tree with `0045`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0012-answer-the-arm-call-after-a-removal.patch` | fix: answer the arm call only when a picture to remove is gone (`TW3-REV-32`) | The removal runs on the call. Base: the tree with `0011`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0013-plant-only-with-the-hidden-apps-stored.patch` | fix: plant the decoy photo only when the hidden apps are stored (`TW3-REV-33`) | Base: the tree with `0012`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0014-find-a-missing-row-id-again.patch` | fix: find the row id of the decoy photo again when it is missing (`TW3-REV-34`) | Base: the tree with `0013`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0015-drop-a-plant-of-an-overtaken-word.patch` | tripwire: drop a plant that a later arm or removal overtook (`TW3-REV-41`) | A counter of words; a posted plant runs only with the newest one. Base: the tree with `0014`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0016-find-the-decoy-photo-as-a-file.patch` | tripwire: find the decoy photo as a file (ADR-520) | `DecoyFile`, the copy of `media-bait/`: file number, size and SHA-256. Base: the tree with `0015`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0017-follow-a-moved-decoy-photo.patch` | tripwire: follow a renamed or moved decoy photo (`TW3-REV-37`) | `TripwireBait` keeps the identity, finds the file before an arm or a removal and stores the new path. Base: the tree with `0016`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0018-hide-and-count-the-decoy-by-row-and-number.patch` | tripwire: hide and count the decoy photo at any path (`TW3-REV-37`) | Queries also leave out its row id, downloads included; an open is counted by number and size. Base: the tree with `0017`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0019-follow-the-decoy-after-the-transaction.patch` | tripwire: follow the decoy photo only after the transaction (`TW3-REV-37`) | A row trigger runs inside the transaction of a rename, before the file is moved, so the photo is looked up after the commit. Base: the tree with `0018`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0020` to `0026` | tripwire: repairs of the delta review (`TW3-REV-42` to `-45`, `-47`) | Only the photo counts at its stored path; the walk moved into `DecoyFile` and skips `Android/data` and `obb`; a new scan is followed by its row id; video and audio queries leave it out; a new row is left out before it is told. Base: the tree with `0019`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0027-tell-the-digest-of-the-decoy.patch` | tripwire: tell the digest of the decoy photo with its number (`TW3-REV-51`) | The path answer holds the digest. Lands with `frameworks-base/0055`. Base: the tree with `0026`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0028-show-a-file-that-took-the-path.patch` | tripwire: show a file that took the path of the decoy photo (`TW3-REV-53`) | A photo that is nowhere has no path and no row any more, only its number, size and digest: what lies at its old path is shown and not reported, and the photo is recognised when it is back with its file number; a copy that comes back is recognised since `0031` (`TW3-REV-61`). Base: the tree with `0027`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0029-look-for-the-photo-in-app-folders.patch` | tripwire: look for the decoy photo in the folders of apps (`TW3-REV-55`) | The walk enters `Android/data` and `obb`; what cannot be read there counts as not there. Base: the tree with `0028`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0030-keep-the-decoy-out-of-members.patch` | tripwire: keep the decoy photo out of genre and playlist members (`TW3-REV-54`) | The three member queries have the filter of the audio queries. Base: the tree with `0029`. Landed on 2026-12-26. |
| `frameworks-base/0059-list-a-file-that-took-the-path.patch` | tripwire: list a file that took the path of the decoy photo (`TW3-REV-56`) | Files hides a file at the path only with the number, or the size and digest, of the photo. Base: the tree with `0058`. Landed on 2026-12-26. |
| `frameworks-base/0060-ask-on-until-the-first-answer.patch` | tripwire: ask on until MediaProvider has answered once (`TW3-REV-57`) | The wait after an unanswered question starts with the first answer. Base: the tree with `0059`. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0009-file-the-decoy-people-by-the-provider.patch` | tripwire: file the decoy people as the provider files real ones (`TW2-REV-34`) | Hands the letters of `ContactLocaleUtils` to `decoy-provider/`. Lands with the library of the same commit: a contacts query without them throws. Base: the tree with `0008` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0010-key-the-decoy-people-by-their-letters.patch` | tripwire: tell the decoy which letters it was filed under (`TW2-REV-35`) | The key of the kept decoy rows holds every locale of the device, not the first only. Lands with the library of the same commit. Base: the tree with `0009` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0011-tell-no-type-of-a-hidden-row.patch` | tripwire: tell no app the type of a contact row that it may not read (`TW2-REV-36`, ADR-530) | `getType` reads the row for `data/<id>`, `contact_methods/<id>` and `people/<id>/contact_methods/<id>`. A served app is told the type of the decoy's row, or null; a caller without the permission is told null, with or without Tripwire. The second half changes upstream behaviour for every app. Base: the tree with `0010` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0012-answer-from-a-database-of-the-decoy.patch` | tripwire: let the provider answer a served app from a contacts database of its decoy (`TW2-REV-37`, ADR-533) | New `TripwirePeople`: a contacts database in memory per served app, filled with the persona by the row handlers, the aggregator and the search index of the provider. A served query runs through `queryInternal` with that database on the thread; the work profile, the parent profile, the directories of other apps, the kept letters of the list and the state of the provider are not asked. It replaces the rows and routes of `0002`, `0004`, `0009` and `0010`. Lands with the library of the same commit. Base: the tree with `0011` of this project. Landed on 2026-12-26. |
| `packages-providers-telephonyprovider/0004-tell-no-type-of-a-hidden-part.patch` | tripwire: tell no app the type of an MMS part that it may not read (`TW2-REV-36`, ADR-530) | The same for `mms/part/<id>`; the answer is `*/*`, that of an unused id. Base: the tree with `0003` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0013-answer-calls-from-a-database-of-the-decoy.patch` | tripwire: answer a served app from a call log of its decoy (`TW2-REV-40`, ADR-533) | `TripwireCallLog` is a call log database in memory that holds what Telecom and the phone app write for the calls of the persona; `queryInternal` is handed that database or the real one. The locations of calls come from an empty database in memory. It replaces the rows and routes of `0003` and `0006`. Lands with the library and the decoy content jar of the same day. Base: the tree with `0012` of this project. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0005-answer-from-a-calendar-of-the-decoy.patch` | tripwire: answer a served app from a calendar of its decoy (`TW2-REV-41`, ADR-533) | `TripwireCalendar` is a `CalendarProvider2` over a database in memory, filled through its own `insert`; it sets no alarm, starts no sync, registers no receiver and notifies nobody. It replaces the rows and routes of `0002`. The manifest names the calendar app in `<queries>`: the decoy calendar has its name. Lands with the library and the jar of the same day. Base: the tree with `0004` of this project. Landed on 2026-12-26. |
| `packages-providers-telephonyprovider/0005-answer-from-providers-of-the-decoy.patch` | tripwire: answer a served app from message providers of its decoy (`TW2-REV-42`, ADR-533) | `TripwireMessages` holds an `SmsProvider`, an `MmsProvider` and an `MmsSmsProvider` over one empty database in memory, asked under the name of the calling app; the SIM card reads as empty. `call()` tells a served app what a phone without messages tells it. It replaces the rows and routes of `0002`. Lands with the library of the same day. Base: the tree with `0004` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0014-tell-the-system-no-type-of-a-row.patch` | tripwire: tell the system no type of a contact row (`TW2-REV-38`, ADR-530) | The check for a caller without a name moves from `getTypeAnonymous` into `getType`, where the system arrives without a name too. Changes upstream behaviour for every app; one assertion of `LegacyContactsProviderTest` follows it. Base: the tree with `0013` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0015-keep-the-lookup-keys-of-the-decoy.patch` | tripwire: keep the lookup keys of the decoy in one language (`TW2-REV-39`, ADR-533) | A real lookup key keeps the language in which the contact was written. The decoy is made anew in each language, so its aggregator and `TripwireCallLog` end the key in the name as the main language of the persona's country encodes it. `NameNormalizer` gets a form that takes the collator; its answer for real people does not change. Base: the tree with `0014` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0016-index-the-decoy-people-with-handlers-of-their-own.patch` | tripwire: index the decoy people with handlers of their own (`TW2-REV-45`, ADR-533) | The provider has no row handlers before its first background task is over, and none for a moment when the languages change. The search index of a decoy now takes the handlers that wrote its rows. The index of the owner keeps those of the provider. Base: the tree with `0015` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0017-open-the-files-of-the-decoy-people.patch` | tripwire: open the files of the decoy people as real ones (`TW2-REV-46`, ADR-533) | `openAssetFile` of a served app runs on the database of the decoy, as `query` does: a decoy person opens as a vCard, and every other address gives the answer or the error of the real provider. A picture that a served app writes is read and thrown away. No file of the owner and no work profile is asked. Base: the tree with `0016` of this project. Landed on 2026-12-26. |
| `packages-providers-telephonyprovider/0006-tell-the-system-no-type-of-a-part.patch` | tripwire: tell the system no type of an MMS part (`TW2-REV-38`, ADR-530) | The same for `mms/part/<id>`. Base: the tree with `0005` of this project. Landed on 2026-12-26. |
| `frameworks-base/0064-let-a-provider-put-a-door-before-itself.patch` | tripwire: let a provider put a door before itself (ADR-535) | Framework change on the path of every provider call: an `@hide` setter for the interface that `ContentProvider.Transport` calls. Only a provider calls it, on itself, and no app reaches it; without a call nothing changes. Lands in the same build as the three below. Base: the tree with `0063` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0018-put-the-door-before-the-contacts-and-the-calls.patch` | tripwire: put the door before the contacts and the calls (`TW2-REV-47`, `TW2-REV-48`, ADR-535) | A served app meets a second `ContactsProvider2`, `CallLogProvider` and `CallComposerLocationProvider` over databases in memory. It replaces the hooks in each method of the patches before it, and the ways of `0016` and `0017`. Base: the tree with `0017` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0019-write-the-decoy-people-in-a-profile-of-a-parent-too.patch` | tripwire: write the decoy people in a profile of a parent too (`TW2-REV-51`, ADR-535) | A profile that uses the contacts of its parent, as a clone does, refuses every write to its own provider, and the people of a decoy made there were refused too. They are written now; a write of the app is refused as a real one is. Base: the tree with `0018` of this project. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0006-put-the-door-before-the-calendar.patch` | tripwire: put the door before the calendar (`TW2-REV-50`, ADR-535) | The hooks in each method go; a served app writes into the calendar of its decoy. Base: the tree with `0005` of this project. Landed on 2026-12-26. |
| `packages-providers-telephonyprovider/0007-put-the-door-before-the-messages.patch` | tripwire: put the door before the messages (`TW2-REV-49`, ADR-535) | The same for the three message providers; the SIM card of the owner is neither read nor written. Base: the tree with `0006` of this project. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0031-know-the-photo-as-one-value.patch` | tripwire: know the photo as one value and one rule (`TW3-REV-58` to `-64`, `-67`, `-68`) | Path, row and identity are one value, replaced as a whole; one rule says which file is the photo; the query filter covers every collection unless it is named as one without file ids. Replaces the approach of `0010` to `0030`. Base: the tree with `0030`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0032-count-a-thumbnail-by-each-address.patch` | tripwire: count a thumbnail of the photo by each address (`TW3-REV-69`) | Images, videos, audio, files and downloads. Base: the tree with `0031`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0033-look-at-the-files-after-a-start.patch` | tripwire: look at the files again after a start (`TW3-REV-70`) | The record of the photo is compared with the files when a volume is attached. Base: the tree with `0032`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0034-drop-the-row-that-a-scan-left.patch` | tripwire: drop the row that a scan left for the photo (`TW3-REV-71`) | A row that a scan wrote after a rename had taken the photo away is dropped. Base: the tree with `0033`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0035-drop-the-row-of-a-copy.patch` | tripwire: drop the row of a copy that took the place of the photo (`TW3-REV-72`) | A photo without a row never takes over the row that lies at its path. Base: the tree with `0034`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0036-leave-no-row-for-a-file-that-went.patch` | tripwire: leave no row for a file that went during our own scan (`TW3-REV-73`) | The scan of the place that the photo left is done again when the file there went meanwhile. Base: the tree with `0035`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0037-never-write-over-a-camera-photo.patch` | tripwire: never write the decoy over a photo of the camera (`TW3-REV-74`) | The file is created only when none is there. Base: the tree with `0036`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0038-let-rowwritten-keep-the-row.patch` | tripwire: let rowWritten alone keep the row of the photo (`TW3-REV-72`) | Takes away code that `0035` left without an effect. Base: the tree with `0037`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0039-drop-a-late-row-of-a-photo-that-is-gone.patch` | tripwire: drop a late row of a photo that is gone (`TW3-REV-75`) | The photo that the switch or a new one took away is remembered until the process ends, so that the row which a running scan still writes for it is dropped. Base: the tree with `0038`. Landed on 2026-12-26. |
| `frameworks-base/0063-tell-the-lists-of-the-first-answer.patch` | tripwire: tell the lists of Files of the first answer (`TW3-REV-76`) | After a first question without an answer Files asks on in the background, and the lists that were made meanwhile are told when the answer comes. Base: the tree with `0062`. Landed on 2026-12-26. |
| `frameworks-base/0065-tell-a-list-when-somebody-listens.patch` | tripwire: tell a list of Files when somebody listens to it (`TW3-REV-77`) | An app listens to a list after the query has returned, so a list that was told before that kept the photo. The lists are told half a second later. Base: the tree with `0063`; it does not touch what `0064` changes. Landed on 2026-12-26. |
| `packages-providers-telephonyprovider/0008-serve-the-app-for-messages-without-read-sms.patch` | tripwire: serve the app for messages without READ_SMS too (`TW2-REV-52`) | The providers have no write permission in the manifest, so a write that the framework let through by the app-op is served without asking for one again. Lands with the library of the same commit. Base: the tree with `0007` of this project. Landed on 2026-12-26. |
| `packages-providers-telephonyprovider/0009-leave-what-waits-for-the-owner-alone.patch` | tripwire: leave what waits for a message of the owner alone (`TW2-REV-53`) | An update in a decoy no longer reaches `MessageUpgradeController`, which knows a message by its number alone. Base: the tree with `0008`. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0020-start-no-sync-for-a-group-of-the-decoy.patch` | tripwire: start no sync for a group of the decoy (`TW2-REV-54`) | `requestSync` does nothing in a decoy. Base: the tree with `0019`. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0021-ask-the-country-of-the-phone-for-the-profile.patch` | tripwire: let the profile of the decoy ask the country of the phone (`TW2-REV-56`) | Its own monitor registered a listener that kept the decoy. The constructor of `ProfileDatabaseHelper` is package-private for it. Base: the tree with `0020`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0007-list-the-alerts-of-the-decoy.patch` | tripwire: list the alerts of the decoy as the phone does (`TW2-REV-55`) | The check that fills `calendar_alerts` runs in a thread of the provider, sets no alarm and ends no process. Lands with the library of the same commit. Base: the tree with `0006` of this project. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0008-say-when-the-check-of-a-decoy-comes-late.patch` | tripwire: say when the check of a decoy comes late (`TW2-REV-55`) | A comment only. Base: the tree with `0007`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0040-know-a-late-row-by-its-place.patch` | tripwire: know a late row of the photo by its place (`TW3-REV-78`) | Replaces the size of `0039`: a scan can have read a half-written photo or one before the last. Base: the tree with `0039`. Landed on 2026-12-26; lands with `0041` only, because an app that renames the photo fast leaves rows with it that `0039` alone did not. |
| `packages-providers-mediaprovider/0041-know-a-late-row-by-its-place-or-its-size.patch` | tripwire: know a late row by its place or its size (`TW3-REV-78`) | The photo can be renamed again before its place was told, and then only the size knows its row. The last 4096 places and sizes of the time of the process are kept, as numbers. Base: the tree with `0040`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0042-leave-the-row-of-a-file-that-moved-on.patch` | tripwire: leave the row of a file that moved on (`TW3-REV-79`) | A late row is dropped only while it has the path that was looked at, and the look and the drop are one step under the lock of a rename. Base: the tree with `0041`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0009-list-the-next-alert-when-one-goes-off.patch` | tripwire: list the next alert when one goes off (`TW2-REV-59`) | The decoy remembers the time of each alarm that the phone would set and checks again then. Base: the tree with `0008` of this project. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0010-check-the-alerts-of-a-decoy-on-time.patch` | tripwire: check the alerts of a decoy on time (`TW2-REV-60`) | A call of an app first runs the checks that fell due while the phone slept, each as at its own time, and the real provider passes a change of the clock on. `CalendarAlarmManager` gets a method for the time. Base: the tree with `0009`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0011-say-why-a-decoy-has-no-late-check.patch` | tripwire: say why a decoy has no late check (`TW2-REV-60`) | A comment only. Base: the tree with `0010`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0012-read-the-clock-of-a-decoy-in-one-place.patch` | tripwire: read the clock of a decoy in one place (`TW2-REV-64`) | No change of what it does; a test can set the clock. Base: the tree with `0011`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0013-let-a-past-alarm-wait-as-on-the-phone.patch` | tripwire: let a past alarm of a decoy wait as on the phone (`TW2-REV-63`, `TW2-REV-64`) | An alarm whose time has passed goes off 5 s later, as the alarm manager has it. Base: the tree with `0012`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0014-keep-the-alarms-by-the-time-since-the-start.patch` | tripwire: keep the alarms of a decoy by the time since the start (`TW2-REV-66`, `TW2-REV-68`) | What fell due runs by the clock as it was then; after that a clock that was set moves the alarms. Each check comes a moment after its alarm. Base: the tree with `0013`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0015-keep-no-more-alarms-than-the-phone.patch` | tripwire: keep no more alarms for a decoy than the phone (`TW2-REV-67`) | 500, and the next one undoes its check, as the alarm manager has it. Base: the tree with `0014`. Landed on 2026-12-26. |
| `packages-providers-calendarprovider/0016-run-every-check-that-fell-due-in-a-sleep.patch` | tripwire: run every check that fell due in a sleep (`TW2-REV-65`) | The bound of one go is 2 s and no longer a hundred checks. Base: the tree with `0015`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0043-leave-the-row-of-a-scan-that-comes-late.patch` | tripwire: leave the row of a scan that comes late (`TW3-REV-80`, ADR-536) | Takes back `0034` and `0039` to `0042`: nothing drops a row because its file is not there. Base: the tree with `0042`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0044-scan-only-a-place-where-a-file-lies.patch` | tripwire: scan only a place where a file lies (`TW3-REV-81`, ADR-536) | Takes back the second scan of `0036`; the switch drops the row of the photo by its path. Base: the tree with `0043`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0045-give-a-moved-file-its-row-back.patch` | tripwire: give a moved file its row back (`TW3-REV-82`, `-83`, ADR-537) | `updateInternal` scans the new place when a move changed no row; for every app. Base: the tree with `0044`. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0046-delete-a-scanned-row-only-if-it-did-not-change.patch` | tripwire: delete a scanned row only if it did not change (`TW3-REV-84`, ADR-537) | One condition in `ModernMediaScanner.reconcileAndClean`, for every scan. Base: the tree with `0045`. Landed on 2026-12-26. |
| `frameworks-base/0061-never-take-a-folder-for-the-photo.patch` | tripwire: a folder is never the decoy photo (`TW3-REV-65`) | Files reads the file type with the number. Base: the tree with `0060`. Landed on 2026-12-26. |
| `frameworks-base/0062-do-not-ask-at-every-file.patch` | tripwire: do not ask for the decoy at every file (`TW3-REV-66`) | Before the first answer a failed question waits a tenth of a second. Base: the tree with `0061`. Landed on 2026-12-26. |
| `frameworks-base/0047-hide-the-decoy-photo-by-file-number.patch` | fix: hide the decoy photo in Files by its file number (`TW3-REV-37`) | `ExternalStorageProvider` compares the number and size where the path differs. Base: the tree with `0046`. Landed on 2026-12-26. |
| `frameworks-base/0048-set-the-ask-time-only-with-an-answer.patch` | fix: ask for the decoy photo again after a call without an answer (`TW3-REV-39`) | While MediaProvider gives no answer, each check asks again. Base: the tree with `0047`. Landed on 2026-12-26. |
| `frameworks-base/0049-keep-the-newer-answer-on-the-decoy-photo.patch` | fix: keep the newer answer on the decoy photo (`TW3-REV-40`) | The answer is stored under a short lock that is not held over the call. Base: the tree with `0048`. Landed on 2026-12-26. |
| `frameworks-base/0050-mark-no-app-of-a-user-marked-for-a-wipe.patch` | fix: mark no app of a user marked for a wipe (`TW3-REV-36`) | `PendingWipes`. Base: the tree with `0049`. Landed on 2026-12-26. |
| `frameworks-base/0051-say-what-status-the-clipboard-decoy-gets.patch` | fix: say what status the clipboard decoy gets (`TW2-REV-27`) | A comment of `ClipboardService`. Landed on 2026-12-26. |
| `frameworks-base/0052-say-what-is-written-when-no-channel-was-there.patch` | fix: say what is written when the old start had no channel (`TW3-REV-35`) | A comment of `UpdateLog`. Landed on 2026-12-26. |
| `frameworks-base/0053` to `0056`, `0058` | tripwire: repairs of the delta review (`TW3-REV-49` to `-52`) | Files leaves the photo out of the trash views, resolves its path under the volume, compares the digest (with MediaProvider `0027`) and waits after an unanswered question. Base: the tree with `0052`. Landed on 2026-12-26. |
| `frameworks-base/0057-say-when-the-clipboard-decoy-is-made-again.patch` | docs: say when the clipboard decoy is made again (`TW2-REV-31`) | A comment of `ClipboardService`. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0007-give-an-empty-cursor-for-every-uri.patch` | tripwire: an empty cursor for every URI of a served app (`TW2-REV-14`) | Base: the tree with `0006` of this project. Landed on 2026-12-26. |
| `packages-providers-contactsprovider/0008-answer-the-account-attributes-query.patch` | tripwire: answer the account attributes query of a served app (`TW2-REV-22`) | Base: the tree with `0007` of this project. Landed on 2026-12-26. |
| `packages-providers-mediaprovider/0006-answer-the-arm-call.patch` | tripwire: answer the arm call of system_server (`TW3-REV-12`) | The other half of `0028`. |
| `packages-providers-mediaprovider/0007-keep-the-decoy-photo-out-of-thumbnails.patch` | tripwire: keep the decoy photo out of document thumbnails (`TW3-REV-14`) | `openDocumentThumbnail` opens the platform view, as the documents queries do. |
| `packages-providers-mediaprovider/0008-drop-an-answer-of-an-older-list.patch` | tripwire: do not keep an answer made with an older list of hidden apps (`TW3-REV-15`) | |
| `packages-providers-mediaprovider/0009-record-the-decoy-path-first.patch` | tripwire: record the path of the decoy photo before it is written (`TW3-REV-16`) | A process death while planting leaves no picture that is not known as the decoy. |

`decoy-provider/` is not a patch: the library `oblivios-tripwire-decoy` that the three data providers take as a static library. `TripwireDecoy` asks the service about the caller, keeps the decoy of each served app and counts the call. `TripwireDoor` stands before the provider (`0064` of `frameworks-base`, ADR-535) and sends every method of `ContentInterface` of a served app to a second instance of the same provider, which the provider makes itself over a database in memory of its own schema (ADR-533). `DecoyContext` is what that second provider has around it: a folder of its own, only the providers of the same decoy, only the accounts of the asking app, no work profile and no parent, and no alarm, job, notification, receiver, service or broadcast. `checkUriPermission` always asks the real provider; `getTypeAnonymous` and `rejectInsert` do not pass the door. It is copied to `vendor/oblivios/tripwire-decoy` at landing and needs a `decoy-content-core.jar` with `TripwirePersona` in `vendor/oblivios/decoy-content`: `./gradlew :decoy-content-core:jar --offline` in `oblivios-services` builds it, and the tests take it as `DECOY_JAR`. The library, the jar and the patches `frameworks-base` `0064`, contacts `0012` to `0018`, calendar `0005` and `0006` and telephony `0005` to `0007` land together: none of them compiles with the landed copy of the others (see "Landing of Slice 2" for that copy).

## Contacts provider (`packages-providers-contactsprovider/0002-serve-the-people-decoy.patch`)

Base `8147819b9ee4`, on top of `0001`. Landed (see "Landing of Slice 2").

- `query` of a served app is the query of the provider on the database of the decoy (`0012`, ADR-533), for every URI. Before `0012` it answered six URIs from tables of its own and the others with an empty cursor.
- Every other method of a served app goes to that second provider too (`0018`, ADR-535): a write is kept in the decoy and has the answer or the error of the real provider, `call` answers as that provider does, and a file is opened from the decoy. Nothing reaches a database, a file, a sync or an alarm of the owner.
- Served means: the People override or `Substituted`, the app holds the contacts permission the call needs, and it has no Contact Scopes. An app that is here through a grant for one picked contact reads that contact (ADR-475).
- A device without a country pack serves the real data and takes the real writes (ADR-470).
- Every query of an app now asks `system_server` for its decoy mode; the cost is not measured (plan Task 11).
- `getType` reads the real row for three addresses (`TW2-REV-36`). `0011` answers a served app from the decoy there, and `0014` a caller without a name with null (ADR-530). The system has no name there either: it asks for the intent of any app, for the share screen, the open-with screen, a shortcut or a start in a task fragment, and that app sees which of its activities starts (`TW2-REV-38`). An app that opens or shares such an address without stating the type therefore no longer finds the app for that kind of row, or shows no preview.
- The answers of the decoy are those of the real provider for the same people: `decoy-provider/test/twin.py all` asks both and finds no difference (`TW2-REV-37`), also after a change of the languages: the lookup keys are of the main language of the persona's country (`0015`, `TW2-REV-39`).
- The old `contacts` authority shows the people of the default account of the phone. The decoy people are local, so on a phone with a Google account a served app sees none of them there, as it would on a phone whose contacts are local; that the account exists is then told, not its name.
- With a work profile whose owner allows its contacts, the list of enterprise directories of a served app lacks those of the work profile, as if the policy forbade it.

### Call log (`0003-serve-the-people-decoy-in-the-call-log.patch`)

On top of `0002`. Landed.

- `query` of a served app is the query of the provider on the call log of the decoy (`0013`, ADR-533), for every URI: `calls/voip` holds no row, so a served app does not see its own VoIP log entries. Before `0013` it answered three URIs from a table of its own and the others with an empty cursor.
- The place of a call is in the language that the provider has when it makes the decoy. After a change between Dutch and another language and a restart, the old calls of a contact in The Hague name it otherwise, which those of a real log do not (`TW2-REV-44`, accepted by the owner, ADR-533).
- The decoy holds the last 500 calls of the persona, as many as a phone keeps per SIM, from 1 January 2024 to yesterday. A call has the number it would have in a real log, so it keeps it as the days pass. It is written as Telecom writes it when a call ends and the phone app completes it when it shows the call: country, place, name, lookup address and formatted number of the caller, and the SIM of the phone. The owner has seen every missed call. The telephone number of the owner's SIM is not told (`phone_account_address` is empty, as with a SIM that does not know its number).
- The writes and the call pictures of a served app stay in its decoy (`0018`, ADR-535), with the answers and errors of the real provider.
- `CallComposerLocationProvider` (the location of a call, its own database; reachable by the default dialer) has a door of its own: a served app meets an empty one over a database in memory, and finds back the places it wrote.
- `call` of the provider is reserved for its own uid. `VoicemailContentProvider` is not hooked: without the system permission an app reads only the voicemail it added itself.
- The persona has incoming, outgoing and missed calls only, no voicemail and no VoIP row.

## Messages (`packages-providers-telephonyprovider/0002-serve-the-messages-decoy.patch`)

Base `511aa6a0c863`, on top of `0001`. Landed. It covers `SmsProvider`, `MmsSmsProvider` and `MmsProvider`, not only the `SmsProvider` that the plan names: an app that holds `READ_SMS` reads messages through all three authorities (`sms`, `mms-sms`, `mms`), and `content://mms-sms/conversations`, the plan's `threads`, is answered by `MmsSmsProvider`, not by `SmsProvider`. Hooking one would leave the real messages open through the others.

- `query` of a served app is the query of a second provider of each kind on one empty database in memory (`0005`, ADR-533), for every URI and under the name of the app: an app for messages sees more than another one, as on a phone without messages. The SIM card of the owner reads as empty. Asking `mms-sms/threadID` makes a thread, as on a phone, in the database of the decoy only: after the next day or a restart of the provider the numbers start again. Before `0005` five URIs were answered from tables of our own and the others with an empty cursor.
- The persona holds no message (no message text has a source, ADR-470 point 3), so there is no message to serve.
- The writes, the parts of an MMS and `call` of a served app stay in its decoy (`0007`, ADR-535), with the answers of the real providers. A message for the SIM card is refused as by a full card, and a delete there succeeds and touches nothing. `MmsSmsDatabaseHelper.getInstanceForCe` and `getInstanceForDe` give the decoy's database to whatever works for the decoy.
- The permission that makes an app served is `READ_SMS` for a read. The providers declare no write permission in the manifest, and all three set `OP_WRITE_SMS` as the write app-op in `onCreate` (read in the build tree), which the platform gives the default SMS app, also when the owner takes `READ_SMS` back. A write that comes to the door has passed that check, so it is served without asking for a permission again (`TW2-REV-52`); a `call` and a batch without a write are served when the app may write by `ProviderUtil.isAccessRestricted`. ADR-475 serves that app only by a per-app choice.
- `SmsChangesProvider` (`sms-changes`) is not hooked: it answers nothing outside an automotive build (`isAutoFeatureSet`) and no row of messages. `getType` answers from the address alone, but for an MMS part: there a served app is told the type of a part of its decoy, and `0006` tells `*/*` to a caller without a name, the system among them (`TW2-REV-36`, `TW2-REV-38`, ADR-530).
- `TelephonyProviderTests` shares the sources of the provider, so its `static_libs` link the library too, and both apps (`TelephonyProvider` and `TelephonyProviderHsum`) link it.
- Every query of an app now asks `system_server` for its decoy mode (also here the cost is not measured, plan Task 11). The provider runs in `com.android.phone` as `radio`, which `0002-provider-find-rules` of `system/sepolicy` lets find the service; the privapp allowlist entry of the telephony package is not read here.

## Calendar provider (`packages-providers-calendarprovider/0002-serve-the-calendar-decoy.patch`)

Base `5c74ede4c457`, on top of `0001`. Landed.

- `query` of a served app is the query of a second `CalendarProvider2` on a database in memory (`0005`, ADR-533), for every URI. It holds one calendar without an account, with the name that the calendar app has in the language of the phone, and the public and school holidays of the persona from 2024 to next year. The `enterprise/` URIs answer as on a phone without a work profile. Before `0005` six URIs were answered from tables of our own, without the join of the calendar, and the others with an empty cursor.
- The writes and batches of a served app stay in its decoy (`0006`, ADR-535), with the answers and errors of the real provider. The door asks who calls before the provider clears its calling identity.
- The permission that makes an app served is `READ_CALENDAR` for a read and `WRITE_CALENDAR` for a write. `getType` is not hooked: it answers from the address alone.
- `CalendarDatabaseHelper` gets a constructor that takes the name of the database, null for one in memory. The tests of `CalendarProvider` compile their own sources only, so they need no library.
- The decoy provider overrides what reaches outside a database: the alarms, the sync, the receiver of clock changes, the notifications, the accounts and the work profile. A new Android release that adds another needs the same. The checks that those alarms would start run in the decoy itself (`0007`, `0009`, `0010`): `CalendarAlarmManager.currentTimeMillis` gives the time of such a check, and the receiver of the real provider calls `TripwireCalendar.onPhoneChanged`.

## Clipboard decoy (`frameworks-base/0006-return-a-decoy-clip-on-a-silent-denied-read.patch`)

Base `frameworks/base` `c156fb52692d` with `0004` and `0005`. Landed.

- `getPrimaryClip` asks `tripwireDeniedRead` at its two denial returns: the access is not allowed (a background or unfocused read) and the payload read is `DENIED`. The helper counts the read once (the call that the denial sites made before) and returns a decoy clip only when `TripwireInternal.getDecoyMode(uid, SURFACE_SECRETS)` is `DECOY_SUBSTITUTE` and `decoyClipText` has a text; the count then carries the decoy-hit and substitute flags. A read that is allowed, a paste grant and the lock-screen refusal are as before, and `setPrimaryClip` and `clearPrimaryClip` are not touched. `0006` left `getPrimaryClipDescription` and `hasPrimaryClip` silent until measured (ADR-471); `TRP-021` showed that a served app in the background could tell the decoy from an empty clipboard, so with `0032` (landed on 2026-12-26) the access refusal of `getPrimaryClipDescription`, `hasPrimaryClip` and `hasClipboardText` asks the same helper and answers from the same clip (`TW2-REV-12`). A focused app without the read right keeps the answer of `privacy/linkability` `0002` (five types, true), which does not match the one type of the decoy: narrowing it would hide Paste for images. With `0033` (not landed) an app gets one decoy clip while its text is the same: stamped 1 to 20 minutes back and never before the boot, made anew after the auto-clear hour and classified by the code that classifies a copied clip; it lives in the user's clipboard object, in memory only (`TW2-REV-16`). The decoy does not follow later copies of the owner. With `0034` (not landed) each accessibility `ACTION_PASTE` holds the decoy of the target uid for as long as a paste grant may wait (5 s): a refused read in that time gets nothing, so a paste into a window without focus puts no decoy name in the field (`TW2-REV-17`); with `0035` (landed on 2026-12-26) that read is recorded and the decoy is classified from its first read (`TW2-REV-19`, `-21`). A paste that an accessibility service sends through the input connection gets no hold and is not seen by `system_server` (`TW2-REV-20`, accepted by the owner, ADR-471). The hold is called under `AccessibilityManagerService.mLock` (`onPasteAction`), the lock order that the paste grant already takes. A paste from a menu that runs in the app's own process (the mouse or keyboard context menu) gets no paste grant and is not seen by `system_server`: a served app without the read switch puts the decoy name in the field there (`TW2-REV-18`, accepted by the owner, ADR-471).
- The decoy is `ClipData.newPlainText(null, text)`: `text/plain`, no label, one item without URI or `Intent`, never stored in the clipboard. The second denial site is inside `mLock`, where the code already calls the notification and app-ops services; the decoy lookup there does the same package reads that `getDecoyConfigForUid` does.
- The text is one place name of the device's country (the first SIM country of `gsm.sim.operator.iso-country`, else the locale's), chosen by the per-app seed: the same for one app. `system_server` links no content jar and must not load `PlaceData` (it parses 3.4 MB of points and venues into a map that is never freed), so `ClipDecoyPlaces` holds the municipality names of `places/NL/cities.tsv` of `decoy-content-core` as a generated source, with the licence lines of the data (CBS, PDOK, CC BY 4.0). `tools/gen-clip-places.py <cities.tsv> --check` fails when the file and the data differ. A country without a places file gets no decoy clip (the owner chose this copy over linking the 5.7 MB jar, 2026-12-17); an owner who turns the switch on in another country sees no effect, which Task 10 shows as unavailable.
- The two new classes are core classes: `system-server/src` holds the copy that `tools/check-copies.py` compares with the patches `0002` to `0006` applied.

The switch of `0007` is the one write path of the global clipboard decoy: `DecoyPolicy.withClipboardDecoyGlobal` existed since `0004` and had no caller. The Exit app (`TripwireSettingsActivity`) calls `setClipboardDecoyGlobal` and the per-app rows call `setAppDecoyMode`; both compile against the two AIDL copies in `privacy/exit/app/src/com/android/internal/tripwire`, which `tools/check-copies.py` compares with the patches `0001` and `0007` applied. The app shows the rows only for a region that has the packs and places (`TripwirePresenter.DECOY_COUNTRIES`, compared with `ClipDecoyPlaces` by the static checks of the app).

## Landing of Slice 2

Landed by `git am` on 2026-12-18 (owner: "Yes, land them"), no build. The series is in `/srv/oblivios/landing-20261218-tripwire-slice2/` of the build host; the two detached providers (`TelephonyProvider`, `CalendarProvider`) got the branch `oblivios-2026110200` first. Both trees were clean, no build process ran, and the 12 patches had applied before in throw-away indexes on those heads.

| Project | Patches | Build tree, new head on base | Emulator tree, new head on base |
| --- | --- | --- | --- |
| `frameworks/base` | `0004` to `0007` | `d2cba800b332` on `9c72c2a48f93` | `9c2aded0b61d` on `c945aefef58a` |
| `system/sepolicy` | `0002` | `39c573b4e1b4` on `abbe7f926259` | `0c0628e4f995` on `abbe7f926259` |
| `ContactsProvider` | `0001` to `0003` | `9242ff933b9c` on `8147819b9ee4` | `74801dd030fe` on `8147819b9ee4` |
| `TelephonyProvider` | `0001`, `0002` | `3d15d1ee51f9` on `511aa6a0c863` | `35198a619e96` on `511aa6a0c863` |
| `CalendarProvider` | `0001`, `0002` | `86f13714e53e` on `5c74ede4c457` | `c3272d1b4bbf` on `5c74ede4c457` |
| `vendor/oblivios/decoy-content` | jar from `oblivios-services` `6690127` | `a425a63` | `a8809ae` |
| `vendor/oblivios/tripwire-decoy` | new repository, `decoy-provider` of `1294b24` | `321fbd5` | `321fbd5` |

Read after the landing: the patch-id of every one of the 12 landed commits equals the patch-id of its file, on both trees; all projects report 0 changed paths; the jar has SHA-256 `60c46d4d51751eb0fb7b8d880c6da64823601ec13594d5bd094ef8846bf9da69` on both trees and holds `TripwirePersona`, `TripwirePersonaFactory` and `TripwireNumbers`. `tools/docs/round-areas.tsv` has the `vendor` line of `tripwire-decoy`. Not built: the module builds, the emulator image and rows `TRP-015` to `TRP-021` each need the owner's yes.

`android.uid.shared` and `android.uid.phone` are shared uids, so the other system packages of those uids hold the two permissions too.

## Landing of Slice 3

Landed on the emulator tree on 2026-12-24 (owner: "code built and landed. no build"), no image build. On the build tree of the
phones since 2026-12-27.

| Project | From this repository | Emulator tree, new head on base |
| --- | --- | --- |
| `frameworks/base` | `0009` to `0030` | `410a286ad397` on `b1aa45c41e52` |
| `packages/providers/MediaProvider` | `0002` to `0009` | `167fd3a0f1c6` on `bde1a0acf` |
| `vendor/oblivios/tripwire-decoy` | `decoy-provider/` (`TripwireDecoy.java`) | `361ea17` on `321fbd5` |
| `vendor/oblivios/exit` | `privacy/exit/app`, the Tripwire changes from `3ca706c` | `c5d4cda` on `08b9bd3` |
| `vendor/oblivios/passwords` | `passwords/app` of `b5ce2ae`, without `tools` and `tests` | `6282866` on `753e0a2` |

Read after the landing: each of the 30 patches has a landed commit with the same patch-id, the five projects report no changed
tracked file, and `image-contents.py emulator` lists no file of Tripwire as missing (it lists other areas and stays `NOT
COMPLETE`).

Slice 3 and its repairs are in emulator image `2026122601` (2026-12-27) and have run on no emulator and no phone.

## Landing of the repairs of Slices 2 and 3

Landed on the emulator tree on 2026-12-26 (owner: "Rehearse and land") and built into emulator image `2026122601`, not run
there. On the build tree of the phones since 2026-12-27.

| Project | From this repository | Emulator tree, new head on base |
| --- | --- | --- |
| `frameworks/base` | `0031` to `0065` | `ca7a9434c1dc` on `ca34fc052f75` |
| `packages/providers/ContactsProvider` | `0004` to `0021` | `6a0b7a714b0c` on `74801dd030fe` |
| `packages/providers/TelephonyProvider` | `0003` to `0009` | `e38d87c324a4` on `35198a619e96` |
| `packages/providers/CalendarProvider` | `0003` to `0016` | `66a1950d5ccc` on `c3272d1b4bbf` |
| `packages/providers/MediaProvider` | `0010` to `0046`, with `git am -3` | `3334d610fb38` on `537a2d9c0bfc` |
| `vendor/oblivios/tripwire-decoy` | `decoy-provider/` of `3a40857a`; `DecoyRoutes.java` and `DecoyRows.java` are removed | `42f7094` on `361ea17` |
| `vendor/oblivios/decoy-content` | jar from `oblivios-services` `4e83e72` | `ae4da8b` on `a8809ae` |
| `vendor/oblivios/exit` | the Tripwire changes of `privacy/exit/app` up to `2117b96f` | `03643c6` on `f972a3d` |

Rehearsed first on clones of the live heads; the tree of each of the five patched projects equals that of its clone. The code that
landed was run on the host from those clones, with the new jar:

- `real.py`: 10 of 10 groups, on MediaProvider with the App Profiles patches (`attack` 85, `storage` 16, `world` 7, `files` 5, the
  two walks and four races).
- `twin.py`: people 38, calls 14, calendar 27, messages 19, types 6, door 11, life 1, all passed; no difference.
- `UserSeparationTest` of App Profiles: 21 checks, on its source in `oblivios-platform`.
- The changed files of `system_server` compile against the emulator jars, and a planted error is reported.
- The Exit app: static and host checks, `TripwirePresenterChecks` 11.

Read after the landing: 108 of the 111 commits have the patch-id of their file. MediaProvider `0030` to `0032` have other context
lines from the merge and the same changed lines, and `MediaProvider.java` differs from the Tripwire line alone by the App Profiles
changes only. The jar has SHA-256 `c62c974057916ac74b4dec3d623681dfc0c54f7790edd23f1977b2af3dd7bba0`; against the jar before it
only `TripwirePersona` and `TripwirePersonaFactory` changed. `TripwireAppDetail.aidl` of the Exit app equals that of the framework. No tracked file is changed.
`image-contents.py emulator` prints `COMPLETE`; the registry names `media-bait` as a folder that is not copied by itself, because
its two files are part of the MediaProvider patches (`check-copies.py`).

Not run: module build, image build, emulator, hardware.

## Conflict surface on upstream rebase

- `frameworks/base/core/res/AndroidManifest.xml` and `core/res/res/values/strings.xml`: additive `@hide` permission and string declarations.
- `frameworks/base/services/core/java/com/android/server/EventLogTags.logtags`: 3 tags (`51720`–`51722`).
- `frameworks/base/services/java/com/android/server/SystemServer.java`: single `startService(TripwireService.class)` call after `AppProfilesService`.
- `ComputerEngine.java`, `AbstractAccessibilityServiceConnection.java`, `ClipboardService.java`: write-only hook calls after caller identity/permission checks; in `ClipboardService.java` the access check of three methods is moved into a local so a denial can be recorded, and the two denial returns of `getPrimaryClip` call `tripwireDeniedRead` (`0006`), as do the access refusals of `getPrimaryClipDescription`, `hasPrimaryClip` and `hasClipboardText` (`0032`).
- `core/java/com/android/internal/tripwire/ITripwireService.aidl` and `TripwireSettings.aidl`: one method and one field appended after the existing ones (`0007`); a binder method added at the end keeps the transaction codes of the older ones, and the Exit app is built from the same tree.
- `CompartmentsInternal.java`, `CompartmentsPolicyService.java`, `AppProfilesService.java` (files of `privacy/compartments-profiles` and `privacy/app-profiles`, which must be applied first): two `isIdentified` methods and one `removeAppRecords` call.
- `core/java/com/android/internal/content/storage/FileSystemProvider.java` (`0039`): one added hook method and two lines that ask it, in the manage listing and the folder count.
- `system/sepolicy/private/{service.te,service_contexts,shell.te,traceur_app.te,system_app.te}` and `build/soong/service_fuzzer_bindings.go`: additive type, exclusions, and fuzzer exemption entry.

## Verification (2026-12-13)

- `system-server/test/run.sh`: `TripwireCoreTest: 21 tests PASSED` (`--release 17 -Xlint:all -Werror`).
- `system-server/test/mutate.py`: 49 of 49 mutants killed across all 6 core files (`SurfaceCatalog`, `SessionCoalescer`, `DecoyPolicy`, `TripwireStore`, `HistoryCodec`, `PendingWipes`).
- `tools/check-copies.py`: `check-copies: OK (6 core files + 6 ExitApp AIDL files match byte-for-byte)`.
- `tools/check-sepolicy.py`: `sepolicy check: OK`.
- Against the `Base` revisions, read-only: 10 `frameworks/base` and 6 `system/sepolicy` pre-image blobs match, `git apply --check` passes for all 4 patches, both trees stay clean.
- `tools/typecheck-frameworks-remote.sh`: `core/res` `aapt2` compile OK; 6 AIDL stubs, 0 errors; `services.core` 13 files, probe caught 13/13, errors base 13 = head 13; `tripwire.core` 24 emitted classes; `services.accessibility` 1 file, probe 1/1, errors 0 = 0; `services` 1 file, probe 1/1, errors base 27 = head 27. The base errors are those of the check environment; the patches add none.
- `privacy/exit/app/` checks: `exit app host checks passed`, `TripwirePresenterChecks: 4 tests PASSED`, `exit app static checks passed`, `exit app resource checks passed`, remote `ExitApp` type-check passed (`52 files`).
- Not run: module build, `checkpolicy` build, image build, emulator, hardware.

## Verification (2026-12-17, Slice 2 Task 3)

- `system-server/test/run.sh`: `TripwireCoreTest: 24 tests PASSED`. `mutate.py DecoyPolicy.java HistoryCodec.java`: 24 of 24 mutants killed.
- `tools/check-copies.py`: OK (the core copies against 0002 and 0004 applied). `tools/check-sepolicy.py`: OK.
- `tools/typecheck-frameworks-remote.sh` over the pre-Slice-1 files against the tree head with 0004: OK; `services.core` errors base 13 = head 13 with the same symbols, probe 13/13; `services` 27 = 27, probe 1/1. `AbstractAccessibilityServiceConnection.java` of 0003 was left out: Slice 2 does not touch it, and its head version fails on Private Space symbols that the built jar does not have.
- The edited manifests and the privapp allowlist parse as XML; they are not built.
- Not run: any landing, module build, `checkpolicy` build, image build, emulator, hardware.
- With `0005`: the same type-check is OK (`services.core` 13 = 13, probe 13/13).
- Task 4, `decoy-provider/test/run-remote.sh mutate`: `DecoyRowsTest: 6 tests PASSED`; type-check of 2 sources against `framework.jar` and the AIDL OK with a planted error caught; 12 of 12 mutants of `DecoyRows` killed. `tools/check-decoy-provider.py`: OK, and it fails on a planted source. The in-memory SQLite calls of `TripwireDecoy` are not run anywhere yet, and Soong has not built the module.
- Task 5, `tools/check-contacts-decoy.py <patched checkout> --mutate`: OK and 13 of 13 mutants killed (22 failures on the unpatched provider); `tools/typecheck-provider-remote.sh` of `ContactsProvider2.java` OK with a planted error caught; `0001` and `0002` apply on `8147819b9ee4` in a throw-away index; the library test is then 9 tests, 19 of 19 mutants.
- Not run for Task 5: module build, R8 (`ContactsProvider` is shrunk, and the country pack data is read from resources of the jar), emulator, hardware.
- Task 6: `tools/check-calllog-decoy.py --mutate` OK and 12 of 12 mutants killed (20 failures on the unpatched files); `tools/check-contacts-decoy.py --mutate` now 15 of 15; the type-check of the 4 provider files OK with a planted error caught; `0001` to `0003` apply on `8147819b9ee4` in a throw-away index; the library test 12 tests, 22 of 22 mutants. Not run: module build, emulator, hardware.
- Task 7: `tools/check-messages-decoy.py --mutate` OK and 28 of 28 mutants killed (25 failures on the unpatched files); the library test 14 tests, 30 of 30 mutants (eight new, for the message routes); `tools/typecheck-provider-remote.sh` of the 4 provider files OK with a planted error caught (it takes `TC_EXTRA_JARS` for the libraries that the combined jar of the telephony provider leaves out: `telephony-common`, the telephony flags and `android.view.flags`); `0001` and `0002` apply on `511aa6a0c863` in a throw-away index. Not run: the unit test of `TelephonyProviderTests`, module build, R8, emulator, hardware.
- Task 8: `tools/check-calendar-decoy.py --mutate` OK and 19 of 19 mutants killed (17 failures on the unpatched files); the library test 16 tests, 38 of 38 mutants (eight more, for the calendar routes); `tools/typecheck-provider-remote.sh` of the 2 provider files OK with a planted error caught; `0001` and `0002` apply on `5c74ede4c457` in a throw-away index. Not run: module build, the unit tests of `CalendarProvider`, emulator, hardware.
- Task 9: `tools/check-clipboard-decoy.py --mutate` OK and 17 of 17 mutants killed (14 failures on the files without `0006`); `system-server/test/run.sh` `TripwireCoreTest: 27 tests PASSED` (three new), `mutate.py ClipDecoy.java ClipDecoyPlaces.java` 9 of 9 killed; `tools/gen-clip-places.py --check` OK (and it fails on a file that differs); `tools/check-copies.py` OK with 8 core files; `tools/typecheck-frameworks-remote.sh` against the tree head with `0004` to `0006`: `services.core` 9 files, errors base 4 = head 4, probe 9/9, `tripwire.core` compiled, `typecheck: OK`; `0006` applies on `c156fb52692d` with `0004` and `0005`. Not run: module build, `ClipboardServiceTest`, emulator (whether a decoy answer raises the Paste prompt, `TRP-021`), hardware.
- Task 10: `tools/check-clipboard-switch.py` OK and 10 of 10 mutants killed (8 failures on the files without `0007`); `0004` to `0007` apply in order on the tree-head files; `tools/typecheck-frameworks-remote.sh` against the tree head with `0004` to `0007`: AIDL stubs compiled, `services.core` 9 files, errors base 5 = head 4 (one fewer than base), probe 9/9, `tripwire.core` compiled, `typecheck: OK`; `tools/check-copies.py` OK with 8 core files and 6 Exit app AIDL files; the Exit app: host checks with `TripwirePresenterChecks` 9 tests, `run-mutations.py decoy` 13 of 13 mutants killed, `check-static.py`, `test-check-static.py` and `check-resources.py` pass, `typecheck-on-server.sh` of 56 files passes and fails on a planted error in `TripwireAppActivity`. Not run: module build, emulator, hardware, a second SIM country.
- Task 11, review fix `TW2-REV-01` (`0005` re-exported): `tools/check-substituted-surface.py` fails on the old `0005` and passes on the new one, 10 of 10 mutants killed; `0004` to `0007` apply in order on the tree-head files; `check-clipboard-switch.py`, `check-clipboard-decoy.py` and `check-copies.py` OK; `tools/typecheck-frameworks-remote.sh` against the tree head with `0004` to `0007`: AIDL stubs compiled, `services.core` 9 files, errors base 5 = head 4 (one fewer), probe 9/9, `tripwire.core` compiled, `typecheck: OK`. The record of the whole-branch review is `docs/reviews/2026-12-18-tripwire-slice-2-whole-branch-review.md` of the foundation repository.
- Slice 3, update comparison (`0009`, `0010`, 2026-12-23): `system-server/test/run.sh` `TripwireCoreTest: 35 tests PASSED` (eight new), `mutate.py` 78 of 78 killed; `tools/check-copies.py` OK with 9 core files and 6 Exit app AIDL files; type-check of the 11 `tripwire` sources with the generated AIDL classes against the jars of the emulator build of that day: no error, and a planted error is caught; both patches apply in order on `b1aa45c41e52` in a throw-away index; Exit app: host checks with `TripwirePresenterChecks` 10 tests, `check-static.py`, `check-resources.py` and `typecheck-on-server.sh` with the emulator tree (62 files) pass. No test reaches the service code itself (baseline, broadcast, files). Known limits: records of the new version that arrive before the update broadcast count as old; a dismissed entry of a stopped profile comes back if the phone restarts before the profile starts again. Not run: module build, landing, emulator (`TRP-025`, `TRP-026`), hardware.
- With `0011` to `0013` (2026-12-23): `TripwireCoreTest: 36 tests PASSED`, `mutate.py` 83 of 83 killed, `check-copies` OK, the same type-check OK. The lock of `0011` has no test.
- With `0014`: the same three checks OK, `mutate.py` 85 of 85 killed. The service side of the `android.*` rule has no test.
- Known limit of `0014`: once history has dropped every channel an entry was compared with, a restart leaves it without a baseline, so no new access is claimed and a later update starts the comparison again. Keeping the computed findings instead would hold activity longer than the retention the owner chose.
- Slice 3, decoy login and decoy photo (`0015` to `0018`, MediaProvider `0002`, 2026-12-23): Passwords host checks pass (14 test classes), the "tripwire decoy" mutants 7 of 7 killed, its static, resource and type checks pass (50 Kotlin files); Exit app host checks with `TripwirePresenterChecks` 10 tests, static, resource and type checks pass (62 files); the service type-check is OK. MediaProvider and `ExternalStorageProvider` are type-checked only. Not run: module build, landing, emulator, the `platform-review` reader, hardware.
- Type-check recipes against the local emulator tree. MediaProvider: `javac` of the JDK 21 prebuilt over the module's `*.java` with `-proc:none -implicit:none`, on the class path the `framework-mediaprovider` turbine jar, the combined jar of the built `MediaProvider`, the `framework` turbine jar and `prebuilts/sdk/current/module-lib/android.jar` (without the last, `OsConstants` is not found). `ExternalStorageProvider`: the same compiler over that one file, with its own combined jar, the `framework` turbine jar and the module-lib jar. Exit app: `privacy/exit/app/tools/typecheck-on-server.sh` with `AOSP_OUT` set to a directory that links `host` to `out-emulator/host` and `soong/build.lynx.1.ninja` to the emulator's ninja file; with `AOSP_OUT=out-emulator` it reports 13 errors.

## Findings fixed on 2026-12-24 and known limits

The automated security review of 2026-12-23 named two defects of `0018` (the path compared as text, trash offered): confirmed and
fixed as `TW3-REV-01` and `-02`. Of the Slice 2 review, `TW2-REV-02` (one log line per process) and `TW2-REV-03` (the permission
is checked before the service is asked) are fixed in `decoy-provider/`, `TW2-REV-04` in `0024`, and `TW2-REV-06` is not a defect:
`SQLiteDatabase` holds its open databases weakly (`SQLiteDatabase.java:106`) and `finalize` closes one (`:526-551`); closing at
eviction would break a cursor that still reads. `TW2-REV-05` (`priv_app` may find the service) is accepted by the owner (ADR-512).

Limits, not fixed (a renamed, moved or trashed decoy photo is followed since ADR-520, see the last section): records of a new version that arrive before the update broadcast count as old; an Identified app that holds
all-files or legacy storage access can still find the photo in the directory listing of shared storage (ADR-509 does not cover the
listing). By the owner's decision of 2026-12-24 (ADR-512): a finding of an update expires with history, so after a restart an
access older than the history can be listed as new (`TW3-REV-09`); the baseline of an update is kept in memory only, so an update
applied across a restart gives no finding (`TW3-REV-11`); and `priv_app` may find the service (`TW2-REV-05`).

Checked on 2026-12-24: `TripwireCoreTest: 37 tests PASSED`, the new test failed first with the one-package rule, `mutate.py
DecoyPolicy.java` 15 of 15 killed; `check-copies`, `check-decoy-provider` and `check-sepolicy` OK; `typecheck-frameworks-remote.sh`
of `0009` to `0017` with `0022` to `0024` against a base of the upstream files: `typecheck: OK`, probe 6 of 6; `ExternalStorageProvider`
and MediaProvider compile against the emulator jars and a control error is reported; `decoy-provider/test/run-remote.sh`:
`DecoyRowsTest: 16 tests PASSED`, type-check OK with the planted error. All patches apply in order in throw-away indexes. No test
reaches the service, provider or Files code. Not run: module build, landing, emulator, hardware.

With `0026` to `0030` and MediaProvider `0006` to `0009` (the delta review of 2026-12-24): `TripwireCoreTest: 37 tests PASSED`,
`mutate.py` of `UpdateLog.java` 21 of 21 and of `PendingWipes.java` 8 of 8 killed, `check-copies` OK;
`typecheck-frameworks-remote.sh`: `typecheck: OK`, probe 7 of 7; `ExternalStorageProvider` and MediaProvider compile against the
emulator jars with a control error caught (two files of MediaProvider that need classes these jars lack are taken from its jar);
Exit app host, static, resource and type checks pass (62 files). `0009` to `0030` apply in order on `b1aa45c41e52` and MediaProvider
`0002` to `0009` on `bde1a0acf` in throw-away indexes. Not run: module build, landing, emulator, hardware.

## Two Slice 2 defects of 2026-12-24

`TW2-REV-07`: a provider that queries itself under its own identity, as the calendar does on every insert, asked
`getCallingPackage`, which threw, so no app could write an event. `TripwireDecoy.callingPackage` answers null for the own uid
(all four wrappers), and the calendar's `applyBatch` asks the decoy for read access too, because its operations query as the
provider (CalendarProvider `0003`, `0004`, ContactsProvider `0004`, TelephonyProvider `0003`). `TW2-REV-08`: a served app with
read access alone opened a raw contact's real display photo with mode `r+` (ContactsProvider `0005`).

Checked: the four provider checks with every mutant killed, `check-decoy-provider` OK, type-check of each provider against the
emulator tree with the planted error caught, and the patches apply on CalendarProvider `c3272d1`, ContactsProvider `74801dd0`
and TelephonyProvider `35198a61`. Both defects were measured on emulator 2026121801 without these patches. Not run: module
build, landing, any run with the patches, hardware.

`TW2-REV-09`: the decoy rows left the columns that the real tables declare `NOT NULL` with a default NULL or absent, so a
filter such as `deleted = 0` or `selfAttendeeStatus != 2` dropped every row or failed, and the phone app showed no calls
(`DecoyRows`; `DecoyRowsTest` failed without the fix). `TW2-REV-10`: `call()` answered the default account query with an empty
bundle, on which the framework throws, so the contacts app stopped at start (ContactsProvider `0006`). Checked: the host test
and its mutants, `check-contacts-decoy` with its mutants, the type-check against the emulator tree. Not run: module build,
landing, any run with these changes, hardware.

`TW2-REV-11`: the cache of the decoy tables was keyed on kind, seed and day, so a change to a region without a country pack
kept serving the decoy until the provider restarted. The SIM country, time zone and locale are part of the key. No run: the
class needs Android. `database` is called by `forCaller` of the same class, which the four providers reach. Open: with no
SIM country the region is the locale's, as on the settings page, so removing the SIM while the locale has no pack now shows a
served app the real data at once; before, the cached decoy stayed until the provider restarted or the UTC day changed.

## Fixes for the rows that did not pass (2026-12-24)

`TW2-REV-13`: the contacts app asks `provider_status` before it shows its list and the decoy had no route for it; the library
now answers one ready row. `TW2-REV-09`, further: `calls.last_modified`, by which the phone app syncs its log, was NULL.
`TW2-REV-14`: a contacts URI without a route and without default columns, asked without a projection, answered null
(ContactsProvider `0007`). `TW2-REV-15`: the People row of the app page claimed invented data for an app with Contact Scopes;
`TripwireAppDetail` carries that flag (`frameworks/base` `0031`, the Exit app). Checked: `DecoyRowsTest` failed without the
library changes, 40 of 40 mutants, `check-contacts-decoy` with 19 of 19, the Exit app host checks, `check-copies`, and
type-checks of the Exit app, the contacts provider and the Tripwire service against the emulator tree. Not run: module build,
landing, image, any device or emulator run.

`TW2-REV-12` (`frameworks/base` `0032`): see the clipboard section. Checked: `check-clipboard-decoy.py` failed on the old
`ClipboardService` (8 failures), passes with the patch and kills 20 of 20 mutants. No run of the code: it needs a module build.

## A renamed or moved decoy photo (ADR-520, 2026-12-24)

`TW3-REV-37` and `-41`: MediaProvider `0015` to `0019`, `frameworks/base` `0047`, `media-bait/`. The photo is known by its
file number, size and SHA-256. A file away from the stored path is taken for it only with all three the same, so a copy, and
a move to another volume, is not the photo.

Checked: `media-bait/test/run.sh` `DecoyFileTest: 16 cases passed` and `media-bait/test/mutate.py` 7 of 7 mutants killed;
`tools/check-copies.py` OK (9 core files, 6 Exit app AIDL files and `DecoyFile`); `tools/typecheck-bait-local.sh mp` and `esp`:
`typecheck: OK`, and with `--probe` `typecheck: FAILED`; `check-defects.py` OK on both patch series; MediaProvider `0010` to
`0019` apply in order on `167fd3a0f` and `frameworks-base` `0031` to `0052` on `9c67514112ce` in throw-away indexes. No test
reaches `TripwireBait`, `MediaProvider` or `ExternalStorageProvider`. Not run: module build, landing, emulator, hardware.

The same day, in `decoy-provider/`: the contacts, data and `phone_lookup` rows carry the columns that the real contacts view
fills (`TW2-REV-29`, `-30`), checked with `DecoyRowsTest: 17 tests PASSED` compiled against the local `android.jar`, the new
checks failing without the change. `DecoyRows`, `DecoyRoutes`, their test and `run-remote.sh` are gone since ADR-533 covers all
four providers; `decoy-provider/test/twin.py` asks the providers themselves.

`TripwireCoreTest: 37 tests PASSED` and `mutate.py PendingWipes.java` 10 of 10 killed
(`TW3-REV-36`).

Repairs after the delta review of 2026-12-25 (`TW3-REV-42` to `-52`, `TW2-REV-31` to `-33`; MediaProvider `0020` to
`0027`, `frameworks-base` `0053` to `0058`; the decoy rows have no patch). Checked: `DecoyFileTest: 24 cases passed` and 13
of 13 mutants killed; `DecoyRowsTest: 17 tests PASSED`; `fails-before` for `TW3-REV-42`, `-44`, `TW2-REV-32` and `-33`;
`check-copies` OK; `typecheck-bait-local.sh mp` and `esp` OK and, with `--probe`, FAILED; MediaProvider `0010` to `0027`,
`frameworks-base` `0053` to `0056` with `0058` and `0057` applied in order give the files of their source repositories byte
for byte. No run for `-43`, `-45`, `-47`, `-49` to `-52` and `TW2-REV-31`: no test reaches `TripwireBait`, the providers or
`ClipboardService`. MediaProvider `0027` and `frameworks-base` `0055` land together: without the digest in the answer Files
hides a renamed photo by path only. Not run: module build, landing, emulator, hardware.

Repairs after the second delta review of 2026-12-25 (`TW3-REV-53` to `-57`, `TW2-REV-34`; MediaProvider `0028` to `0030`,
`frameworks-base` `0059` and `0060`, ContactsProvider `0009` with `decoy-provider/`). `media-bait/` now holds a copy of
`TripwireBait` too, which its host test runs against stand-ins of the Android classes. Checked: `DecoyFileTest: 26 cases
passed`, `TripwireBaitTest: 72 checks passed`, `media-bait/test/mutate.py` 28 of 28 mutants killed; `DecoyRowsTest: 17
tests PASSED` and 42 of 42 mutants killed, `check-contacts-decoy --mutate` 21 of 21; `fails-before` for `TW3-REV-53`,
`-55` and `TW2-REV-34`; `check-copies` OK; `typecheck-bait-local.sh mp` and `esp` OK and, with `--probe`, FAILED; the six
patches applied in order give the files of their source repositories. No run for `-54`, `-56` and `-57`: no host test
reaches `MediaProvider` or `ExternalStorageProvider`; the SQL of `-54` was tried in sqlite3. Not run: module build,
landing, emulator, hardware. An Antigravity session read them on
2026-12-25 and found `TW3-REV-58` to `-66` and `TW2-REV-35`.

Repairs of those findings and of `TW3-REV-67` to `-74` (MediaProvider `0031` to `0038`, `frameworks-base` `0061` and `0062`,
ContactsProvider `0010` with `decoy-provider/`). `0031` replaces the approach of the rounds before it, which closed one
site at a time. `media-bait/test/real.py` runs the real `MediaProvider`, `ExternalStorageProvider` and their database on
the host, in Robolectric against the classes of the emulator tree; it takes the place of `TripwireBaitTest`, whose
stand-ins modelled calls that the provider never makes (`TW3-REV-67`). Checked on 2026-12-25: `DecoyFileTest: 46 cases
passed`; `real.py` 16 of 16 groups: every collection asked in two worlds, the fixed cases, 70 attacks, six times 60 walks
of 12 events over MediaProvider and 1200 of 14 over Files with 0 problems, and the four tests that rename beside readers.
One of them, `race:photoRenamed`, failed in three of four runs before `0034` and passed over the rows that a scan leaves for good;
it asks for those now, left 235 of them after 628 renames without `0034`, and passes with it (`TW3-REV-71`).
`decoy-provider/test/twin.py` fails with 395 differences (`TW2-REV-37`, open). `typecheck-bait-local.sh mp` and `esp` OK
and, with `--probe`, FAILED. `fails-before.py` for `TW3-REV-58` to `-63` and `-65` to `-74`; no run reaches `-64`, two
reads side by side that are one read now.
`selfcheck.py --verify` of the disposable commits still names two sites of the word `keep` in comments of `MediaProvider`,
`buildFile` of `ExternalStorageProvider` (it asks `shouldHideInEveryListing`), and for the decoy rows a `Doors:` line and
`createTable` of `DecoyRows`. Not run: a module build, landing, emulator, hardware.

The whole run of `media-bait/test/mutate.py` on `0038` (2026-12-25): 103 of 104 mutants killed. The one that was left, a
changed row that is told late, had been killed by a race test that failed by itself; it has a test since and is killed. In
the whole run before it 69 of 100 were killed: how each of the other 31 was judged is in
`docs/reviews/2026-12-24-tripwire-slice-3-review.md` of `oblivios-foundation`. The script names survivors only at its end,
so a stopped run says nothing about them.

Repair of `TW2-REV-36` (ContactsProvider `0011`, TelephonyProvider `0004`), checked on 2026-12-25 on the real
`ContactsProvider2` and `MmsProvider` on the host: `twin.py '.*Types?.*|nobody.*'` 6 of 6 and `twin.py messages` 5 of 5,
`fails-before.py` for both, `twin_mutate.py` 14 of 14 mutants killed; the patches applied in order on the files of the
emulator tree give the files of their source repositories. `TW2-REV-35` has its `fails-before.py` run since. Not run: the
activity manager and the share screen, which are read in source only; a module build, landing, emulator, hardware.

Repair of `TW2-REV-37` (ContactsProvider `0012` with `decoy-provider/`), checked on 2026-12-25 on the real `ContactsProvider2`
on the host: `twin.py all` 22 of 22, 2776 questions without a difference, where the code before it gave 1600 differences on
366 questions; `twin_mutate.py` 51 of 51 mutants killed; `check-contacts-decoy.py --mutate` 16 of 16 and
`check-calllog-decoy.py --mutate` 12 of 12; `DecoyRowsTest: 14 tests PASSED` and 31 of 31 mutants killed; `twin.py messages` 5
of 5; `TripwireCalendar` compiles with the library; `real.py` 10 of 10 groups, its default ones, without the one that
`PeopleTwinTest` took over; `fails-before.py`; patches `0004` to `0012` applied in order on the files of the emulator tree give
the files of their source repository. One decoy takes 79 to 163 ms and 315 KB on the host. Not run: the time and memory on a
phone, a module build, landing, emulator, hardware.

Repair of `TW2-REV-40` to `-43` (ContactsProvider `0013`, CalendarProvider `0005`, TelephonyProvider `0005`, the library and
`decoy-content-core` of `oblivios-services` `4e83e72`), checked on 2026-12-25 on the real providers on the host:

| `twin.py` | Before | After | Tests |
| --- | --- | --- | --- |
| the people | 0 differences | 0 on 2776 questions | 22 of 22 |
| `calls` | 648 | 0 on 134 | 12 of 12 |
| `calendar` | 3800 | 0 on 1224 | 9 of 9 |
| `messages` | 585 on 596 questions | 0 on 1420 | 12 of 12 |

`twin.py types` 5 of 5; `twin_mutate.py` 149 of 149 mutants killed; `fails-before.py` for each of the four;
`TripwirePersonaFactoryTest` 13 of 13; `check-contacts-decoy.py --mutate` 16 of 16, `check-decoy-provider.py` and
`check-copies.py` OK; a planted type error in each of the three providers fails the build of the test; `real.py` 9 of 10
groups in one run beside three other heavy runs, where `race:photoRenamed` ran into its time limit (`a background thread is
dead or busy`), and that group passed alone. The patches applied in order on the files of the emulator tree give the files
of their source repositories. `DecoyRows`, `DecoyRoutes`, their test and the three text checks of the providers are removed
with the code that they checked. Not run: the time and memory on a phone, a module build, landing, emulator, hardware. The
reader of the round found `TW2-REV-45` to `-50`, `TW3-REV-75` and `-76` (2026-12-26).

The door (ADR-535: `frameworks-base` `0064`, ContactsProvider `0018`, CalendarProvider `0006`, TelephonyProvider `0007` and the
library), the written fix of `TW2-REV-47` to `-50` and the new way of `-45` and `-46`, run on 2026-12-26 on the real providers on
the host while it was written: `twin.py door` 3 of 3, `people` 32 of 32 and the four tests that were added after that run 4 of 4,
`calls` 14 of 14, `calendar` 11 of 11, `types` 6 of 6; of `messages` 15 of 16 passed, the last one had a wrong expectation and
passes since. The vCard of a decoy person is written from the decoy through its own resolver (3 of 3; with the resolver of
the host in its place the owner's number shows). The four patches have the patch-ids of their commits. All six words on
the last state of the tests, the same day: `door` 3 of 3, `people` 32 of 32, `calls` 14 of 14, `messages` 16 of 16, `types` 6 of 6
and `calendar` 10 of 11. The one that failed, `sameWrites` of the calendar, asked a doubled address; with the test repaired it
passes (812 questions, 0 differences). These counts of `people` left out `sameFiles`, `sameCalls` and `sameWrites`: `twin.py` runs a
long test class in parts, and no part named those three. The last part is now every test that no other part names.

Finished later on 2026-12-26, on the last state of the tests and the sources, with ContactsProvider `0019` (`TW2-REV-51`) and
`frameworks-base` `0065` (`TW3-REV-77`), two defects that surviving mutants led to:

- `twin.py`: `door` 4 of 4, `people` 36 of 36, `calls` 14 of 14, `calendar` 11 of 11, `messages` 16 of 16, `types` 6 of 6.
- `twin_mutate.py`: 155 of 155 mutants killed; the storage mutants of `media-bait/test/mutate.py`: 15 of 15.
- `fails-before.py` for `TW2-REV-45` to `-51` and `TW3-REV-77`. The code without a fix is that of before the finding was repaired, with
  the library of that time; the tests are built for it by the Eclipse compiler (`TRIPWIRE_ECJ`), because they name classes
  that it does not have. There `call` gives 4284 differences, the writes of the calls 712, of the messages 5168 and of the calendar 18388.
- Three attacks for `TW2-REV-49`, all tests of `messages`: the SIM card addresses, another way to the owner's messages
  (`simCardOfTheOwnerIsNotWritten`); a decoy of an earlier process, whose folder is swept (`folderOfAnEarlierProcessIsRemoved`); a
  decoy that fails or is full in the middle of a write (`failingDecoyTellsNothingReal`, `fullDecoyIsAFullPhone`).
- `real.py`: 8 of 10 groups in one run. `race:photoRenamed` ran into its time limit beside other heavy runs and passed alone. Two tests of
  `attack` failed because the work directory was on a disk that gives a freed file number out again, which is the accepted
  limit of ADR-522 and not what they test; they now set the number, and `attack` passes 74 of 74.
- `real.py` had looked for the patched `FileSystemProvider` in the wrong package since `8f0513b2`, so in a new work directory the storage
  tests ran on the class of the tree; in an old one the class of an earlier run was still there. It stops now when a class is missing.
- `check-defects.py` has no hit on the five source commits of the door. `selfcheck.py --verify` names nearly every method of the
  three providers there, since the door changes who is asked and not one method. What was read instead is every method of
  `ContentProvider.Transport`: each that carries data asks `mInterface`. Past the door go `getTypeAnonymous`, which tells the type of no row
  (`TW2-REV-36`, `-38`); `rejectInsert`, the answer to an app that lacks the app-op; `checkUriPermission`, which goes to the real provider
  about a grant; and `ScopedContactsProvider`, which takes the local provider, because Contact Scopes wins.
- `tools/check-contacts-decoy.py` read the hooks that `0018` removed and is deleted; `twin.py door` and `people` cover it.

Not run: a module build, landing, emulator, hardware. The reader of 2026-12-26 read these patches and the library and found
`TW2-REV-52` to `-58` and `TW3-REV-78`.

The fixes of those eight (TelephonyProvider `0008` and `0009`, ContactsProvider `0020` and `0021`, CalendarProvider `0007`,
MediaProvider `0040` and `0041`, and the library), run on 2026-12-26 on the real providers on the host:

- `twin.py`: `door` 8 of 8, `people` 38 of 38, `calls` 14 of 14, `calendar` 15 of 15, `messages` 18 of 18, `types` 6 of 6.
- `twin_mutate.py`: 169 of 173 mutants killed in the full run; the four that were left, all of the calendar, are killed since
  by steps that were added to `CalendarTwinTest`, each run by itself.
- `media-bait/test/mutate.py`: 121 of 122 mutants killed in the full run. The one that was left is the second look of a scan
  that the photo itself starts: since `0041` its row is also known by its place. It is still needed when that place is no longer
  kept; `ownFileLeavesAForgottenPlaceWhileItIsScanned` tests that and kills it.
- `real.py`, on the code with `0041`: `attack` 84 of 84, `files` 5 of 5, `storage` 16 of 16, `world` 7 of 7, and `walk1`, `storagewalk1` and the
  four tests of `race` each 1 of 1.
- `fails-before.py` for each of the eight, for `TW3-REV-78` on each of its two patches.
- MediaProvider `0040` alone passed `attack` and failed `race:photoRenamed`, which the code before it passed. With `0041` that
  race passes three times of three, each run by itself.

Not run: a module build, landing, emulator, hardware. A reader read these fixes on 2026-12-26 and found `TW2-REV-59` to `-62` and
`TW3-REV-79`.

The fixes of those five (CalendarProvider `0009` to `0011`, MediaProvider `0042`, and the library), run on 2026-12-26 on the real
providers on the host. A reader read them that day and found `TW2-REV-63` to `-67` and `TW3-REV-80`:

- `twin.py`: `door` 11 of 11, `people` 38 of 38, `calls` 14 of 14, `calendar` 23 of 23, `messages` 19 of 19, `types` 6 of 6.
- `twin_mutate.py`: 191 of 194 mutants killed in the full run; the three that were left, all of the calendar, are killed since by
  tests that were added or extended, each run by itself.
- `real.py`, on the code with `0042`: `attack` 86 of 86, `files` 5 of 5, `storage` 16 of 16, `world` 7 of 7, and `walk1`, `storagewalk1` and the
  four tests of `race` each 1 of 1. `race:photoRenamed` failed twice beside other runs on a loaded host (a background thread
  was busy). By itself it passes three times of three, and with 24 busy processes beside it the code before and after `0042`
  passes three times of three each, in the same time.
- `media-bait/test/mutate.py`: 124 of 124 mutants killed.
- `fails-before.py` for each of the five.
- `twin.py life`, written after these fixes: 60 walks of 30 events without a broken promise. On the library before `TW2-REV-57`,
  `-62` and `-61` the same walks find a call that lost its files, a call that cannot write and a folder that stays.
  `twin_mutate.py life`: 7 of 7 mutants killed.
- A sleep of the phone and a change of its clock are simulated by the clock of the test; no phone slept.

The repairs after that reading (CalendarProvider `0012` to `0016`; MediaProvider `0043` and `0044`, which take the clean-up of late rows
back, ADR-536), run on 2026-12-26 on the real providers on the host. Two more defects came out of their own tests and are repaired
here too, `TW2-REV-68` and `TW3-REV-81`. A reader read these repairs that day and found `TW2-REV-69`, `-70`, which the owner
accepted (ADR-538), and `TW3-REV-82`, `-83`, which are repaired below:

- `twin.py`: `calendar` 27 of 27, with a walk of writes, sleeps and settings of the clock against a model of the alarm manager;
  `door` 11 of 11. The contacts, calls and messages have no change and were not run again.
- `twin_mutate.py calendar`: 46 of 50 mutants killed in the full run; the four that were left are killed since, by steps that
  were added to two tests and by two entries of the script that were corrected.
- `real.py`, on the code with `0044`: `attack` 80 of 80 (eight that asked for the clean-up are gone, two are new),
  `files` 5 of 5, `storage` 16 of 16, `world` 7 of 7, and `walk1`, `storagewalk1` and the four tests of `race` each 1 of 1.
- `media-bait/test/mutate.py`: 110 of 112 mutants killed in the full run. The two others did not fit the changed code: one was
  a double and is deleted, one is corrected and killed since.
- `fails-before.py` for each of the eight.

The repairs of `TW3-REV-82` to `-84` (MediaProvider `0045` and `0046`, ADR-537), run on 2026-12-26 on the real provider on the host.
A reader read them that day and found `TW3-REV-85` to `-87`, which the owner accepted (ADR-539):

- `real.py`: `attack` 85 of 85 (five are new), `files` 5 of 5, `storage` 16 of 16, `world` 7 of 7, and `walk1`, `storagewalk1` and three of
  the four tests of `race` each 1 of 1. `race:photoRenamed` failed once, on a wait of 20 s for the background thread after 1325
  renames; its log shows the thread at work up to the last of them. The wait is 60 s now. The same test passed 8 of 8 on this code and
  8 of 8 on the code before it, and once more after the change of the wait.
- `media-bait/test/mutate.py` for `TripwireBait`, `MediaProvider`, `ModernMediaScanner` and `ExternalDbFacade`: 75 of 76 mutants killed; the
  last, a scan of a place without a file, is killed since its test asks that the file keeps its own row.
- `fails-before.py` for each of the three.

Not run: a module build, landing, emulator, hardware.

Limits and assumptions:

- Assumption, not measured: MediaProvider and `ExternalStorageProvider` see the same file number for the photo.
- A question that was built just before the photo got a new row, and runs just after, can show the photo once, until the
  next notification; the photo picker keeps it until its next full sync.
- A scan that races with a rename or a delete leaves a row without a file until the next scan of its folder; the provider does
  this for any file. For the photo too (owner, 2026-12-26; `TW3-REV-71`, `-73`, `-75`, `-78`): the gallery and the photo picker
  can then list its name at a place where nothing lies. The repairs that dropped such a row looked whether a file was there,
  and dropped the row of a file of the owner that an app was moving through MediaStore (`TW3-REV-79`, `-80`, `-81`). So the
  decoy drops the row of the photo only, by its path, and scans a place only when a file lies there.
- A file whose row goes while an app moves it through MediaStore, by a scan of Android, by one of the decoy (`TW3-REV-82`) or by
  that drop (`TW3-REV-83`), gets a new row at the end of the move (ADR-537): it has another number, no favourite mark and, outside the folders of apps,
  no owner app (`TW3-REV-86`). Accepted with it (ADR-539): a move that fails after the rename, in a batch or by an exception or a death of the process,
  gets no such row (`TW3-REV-85`), and a scan can delete the row of an expired trashed or pending file while idle maintenance
  gives it a new date (`TW3-REV-87`). Both are in Android without the decoy too.
- The name of the photo is that of the second in which the page opens. A camera app that adds a row of the same name in
  that second, not as a pending item, and writes its file after the decoy was written, writes into the decoy: that photo
  is then taken for the decoy. Read in source, not run. A file that is there already is never written over (`TW3-REV-74`).
- Copies of the photo stay ordinary files while the photo is there, and the switch removes the one photo only. When the
  photo is gone, a file with its content is the photo again (`TW3-REV-61`), except below `Android/data` and `Android/obb`.
- After a death of MediaProvider at the moment the photo took the row of a file that was shown, it is listed until the
  search at the next attach ends. The delete list of the photo picker is wrong after such a death for any file.
- A change of the place of the photo costs one settings write on the thread that makes it, and the removal reads and
  deletes the file under the lock of the database. Not measured on a phone.
- The walk enters `Android/data` and `Android/obb` (`TW3-REV-55`, ADR-522), and what an app may not let us read there
  counts as not there: an app that locks its own folder can keep the photo in it, and the switch then reports it removed. An open by an
  app in its own folder there does not pass MediaProvider and is not counted. Assumption, not measured: an app cannot
  rename the photo there across its bind mount.
- A folder elsewhere that cannot be listed makes the walk fail: while the photo is not found, no new one is planted and the
  removal is not confirmed, so `system_server` keeps asking.
- The walk runs under the lock of `TripwireBait`, and a removal runs on the calling thread. Its duration is not measured.
- An open of another app costs one extra `lstat`; a file that cannot be examined is not counted by number. An inserted or
  updated row costs one `lstat` on the committing thread while the photo is known. Not measured.
- A later file that gets the freed number with the same size is counted as the photo at an open; MediaProvider leaves its
  row out only until its digest is read, and Files compares the digest before it hides it (`TW3-REV-51`).
- A new file with other content at the stored path is not the photo, is shown and is not reported (`TW3-REV-53`, `-56`,
  ADR-522). One that got the file number of the deleted photo cannot be told from a photo that was edited in place, and
  is taken for it. What cannot be read at the path stays hidden and counted. An open of a file of the same size at the
  path costs one digest on the calling thread.
- The lists of artists, albums and genres leave the photo out like every other collection (`TW3-REV-62`); a thumbnail asked
  by the address of an album is not counted, because that address names no file.
- A question of Files that MediaProvider does not answer leaves what is known and is asked again after
  `DECOY_PATH_TTL_MS` (`TW3-REV-52`), before the first answer after a tenth of a second (`TW3-REV-66`). Until the first
  answer the photo can be listed; Files asks on for 100 seconds, and a list on the screen is made again when the answer comes
  (`TW3-REV-76`). A folder count, and an open by id in the tenth of a second after a failure, still take the photo for a file.
  Hiding everything until then was rejected: every listing of Files would be empty.
- Accepted by the owner (ADR-520, `TW3-REV-38`): an app with write access to the folder of the photo can learn that its
  name is taken, because a create under that name gets a suffix and a move answers that it exists.
- The time and memory of a decoy with 500 calls, of the second calendar provider and of the second message providers are not
  measured on a phone. Each decoy is made under a lock of its own, so an app waits for no decoy of another one (`TW2-REV-58`).
- What a served app writes is gone after the next day, a restart of the provider, 32 newer decoys, or a change of the languages,
  the SIM country or the time zone (ADR-535).
- A database of a decoy holds 16 MB; a write beyond it gets the error of a phone without room (for a text message a null
  address, as the real provider gives). A process keeps up to 32 decoys, only of apps that the owner chose to serve.
- Contact photos, parts of an MMS and pictures of calls lie in a folder of the decoy below `no_backup/store` of the provider, on
  the disk and not within the 16 MB. The folder goes with the decoy or when a provider starts, also when the decoy is dropped
  while it is made or while an app writes into it (`TW2-REV-57`): it goes after the last call that runs on it (`TW2-REV-62`),
  under another name first, so that a thread that still writes finds no folder (`TW2-REV-61`). Three files on their way at
  three moments of that removal, by threads that outlive their call, would leave it until the provider starts.
- The alerts of a decoy calendar are listed as on a phone: 5 seconds after a change or after the clock was set, when a listed
  alert goes off, and every 6 hours since the start of the phone (`TW2-REV-55`, `-59`, `-60`). No alarm is set for it: a thread of the
  provider waits, and after a sleep the next call of the app runs what fell due first, for at most 2 seconds; what is left then
  goes on in the thread. The decoy keeps the rules of the alarm manager (`TW2-REV-63` to `-68`): an alarm whose time has passed
  goes off 5 seconds later, a clock that is set moves the alarms, and with 500 alarms waiting a check fails. The alarm manager
  adds up steps of the clock of less than a second until they are more than one; the decoy leaves its alarms where they are.
  Accepted by the owner (ADR-538): when the clock is set while the process is frozen, an alarm that falls due before the decoy looks runs by the old clock
  (`TW2-REV-69`), and with more checks due than fit in the 2 seconds the first answers miss alerts (`TW2-REV-70`).
  An app that waits for the notification of a new alert, and does not ask, hears it when the phone wakes up. No alert of a
  decoy is marked as fired when its time comes, and in deep Doze the check of the phone itself can be later than that of the
  decoy. Read in source, not run on a phone.
- What still tells the decoy: `_data` of a part that the app wrote and the link of an open file name that folder; the SIM card
  is empty and refuses a message; the `person` of a message that the app wrote is never filled; no broadcast follows a write
  of the decoy.
- The notifications of the real calls, entries and messages still reach the observers of a served app: it learns that
  something changed, not what. Read in source, not run.
- A served phone app that asks `CallComposerLocationProvider` for an address that it does not support gets the error of the
  provider, and that read is not counted.

`TW2-REV-16` and `-17` (`frameworks/base` `0033`, `0034`): see the clipboard section. Checked: `check-clipboard-decoy.py` passes
on the tree files with the patches and kills 27 of 27 mutants; type-check of the four changed Java files against the last
build's classes OK, and the same run with planted errors fails. No run of the code: the tree has no clipboard unit test and
it needs a module build.

Repairs after the delta reviews of 2026-12-24: `TW2-REV-19`, `-21` (`frameworks/base` `0035`), `-22` (ContactsProvider
`0008`), `-23` (the decoy rows hold the NOT NULL columns of the real tables), `TW3-REV-19`, `-21`, `-22` (`frameworks/base`
`0036` to `0038`). Checked: `TripwireCoreTest: 37 tests PASSED`, core mutants 32 of 32 killed, `DecoyRowsTest: 17 tests
PASSED` (failed on the old rows), `check-contacts-decoy --mutate` 20 of 20, `check-clipboard-decoy --mutate` 28 of 28,
`check-copies`, type-check of `ClipboardService` OK; `fails-before` for `TW2-REV-23`, `TW3-REV-19` and `-22`. The
`TripwireService` change is type-checked with the repairs below. Not run: module build, emulator, hardware. `TW2-REV-20`
has no fix: accepted by the owner (ADR-471).

`TW3-REV-23` to `-26` (`frameworks-base` `0039`, `0040`, MediaProvider `0010`, `0011`): the Files app no longer lists or counts
the decoy photo in manage mode, the path is kept 1 s, the hidden apps are on disk before the arm call is answered, and a photo
without a row is scanned. Checked: `ExternalStorageProvider` with `FileSystemProvider`, and MediaProvider with `TripwireBait`,
compile against the emulator jars; each fails against the old base class (`-23`) and the old `TripwireBait` (`-25`); the four
patches pass `git apply --check` on the emulator tree. No test reaches this code. Not run: module build, landing, emulator,
hardware. Limits: the 1 s cache of `-24` narrows the window and does not close it; MTP and the FUSE listing are not covered
(ADR-509).

Repairs after the second delta review of 2026-12-24 (`frameworks-base` `0041` to `0046`, MediaProvider `0012` to `0014`; the
decoy rows have no patch): `TW2-REV-24` no classifier run fills the clipboard decoy after it is handed out; `-25`, `-26` the
decoy rows hold the column names and joined columns of the real tables; `TW3-REV-27` history off or clear drops the clear
markers too; `-28` the retry count starts again for each new word; `-29` the comment of `forgetStored` says what a later
update writes (the mask stays, ADR-512); `-30` the decoy photo answers as a missing file by document id; `-31` a call without an
answer keeps the known path; `-32` a removal is done before the arm call is answered; `-33` the photo is planted only with
the hidden apps stored; `-34` a missing row id is found again on a read by row. Checked: `TripwireCoreTest: 37 tests PASSED`,
core mutants 95 of 95 killed, `DecoyRowsTest: 17 tests PASSED`, `check-clipboard-decoy` with 28 of 28 mutants,
`check-copies`; `fails-before` for `TW2-REV-25`, `-26` and `TW3-REV-27`; the changed service files,
`ExternalStorageProvider` with `FileSystemProvider`, and MediaProvider with `TripwireBait` compile against the emulator jars,
each with a failing control; the `frameworks-base` patches from `0031` and the MediaProvider patches from `0010` apply in
order on the heads of the emulator tree in a throw-away index. Not run: module build, landing, emulator, hardware; no test
reaches the service, the providers or the clipboard code. Open after the reading of these repairs: `TW2-REV-27` to `-30` and
`TW3-REV-35` to `-41`, none with a fix. Limits of `-30`: a delete of a folder that holds the photo deletes it, and after a
rename or move of that folder the photo is listed and the switch does not remove it (`TW3-REV-37`); before MediaProvider has answered once, the storage provider knows no path and the photo answers by
its id. Limit of `-31`: two threads may finish out of order, until the next ask.

## People provider off (ADR-550, `REB-20`)

`build-release/0001`, written on `2026121600`: `android.provider.enable_people_contract` is `DISABLED` under `cp4a`.
Upstream's maintenance job of `ContactsProvider` reads the real numbers and addresses and asks every people directory
app with `READ_CONTACTS` about them, a served app included. The manifest keeps the provider and the job service behind
this flag. `git am` applies it; not built, and the manifest of a build without them was not read.

## List of deleted files off (ADR-552, `REB-27`)

`build-release/0002`, written on `2026121600`: `com.android.providers.media.flags.enable_deleted_files_api` is `DISABLED`
under `cp4a`, over the `ENABLED` of `cp3a`. A query of `MediaStore` `deleted_files` returns before `getQueryBuilder`,
past the separation of app profiles and the filter of the decoy photo. With the flag off `DeletedFilesHelper.query`
refuses, and nothing is recorded. `git am` applies it; not built and not run.

## A search of one folder is told of the answer (`REB-28`)

`frameworks-base/0066`, written on `2026121600`: the new upstream `querySearchDocuments` by document id goes through
`toldOfDecoy` like the other three lists. No test reaches `toldOfDecoy`; not built, not run. Open: the asynchronous lists
behind `espAsyncLoadingSequence` (off) would have their loading URI replaced by it.

## No picture while the decoy photo is unknown (`REB-55`)

`frameworks-base/0067`, written on `2026121600`: without an answer of `MediaProvider`, and after an answer "none" that a
newer failed question made old, no file with a picture name on the built-in storage is listed, opened or trashed. The
list is told when the answer comes. It replaces the limit of `TW3-REV-57`, where every file was listed. Limit: a photo
renamed to a name that is no picture name is listed while there is no answer. Compiled against the old base, where a
planted error is found; no test reaches it; not built, not run.

`frameworks-base/0068` (`REB-55`): a picture is judged by the canonical name of the file, so a trailing slash or dot no
longer passes; a folder is never one; a question that failed since the last answer closes the gate also when a photo
was known.

`frameworks-base/0069` (`REB-97`, `REB-98`): the questions to `MediaProvider` are numbered and the last answer is one value,
so a late failure does not replace a newer answer and time decides nothing. Every list is told of a later answer, also one
that is loaded asynchronously. On the host (`media-bait/test/real.py`, 2026-12-28): `storage` 19 of 19, `storagewalk1` and
the new `storageanswers` 1200 walks each without a problem, `mutate.py storage` 17 of 17 killed; on the code before it the
two findings fail. Whether the asynchronous lists are on on a device is not read. Not built, not run on a device.

## Move to `2026122600`: the API check (2027-01-01)

`frameworks-base` `0070` uses `@Hide` for the provider door, as upstream's API check refuses the javadoc tag.

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/frameworks-base/0019-compare-the-decoy-path-in-files-too.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0021-ask-the-decoy-path-outside-a-lock.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0023-remove-or-plant-the-decoy-photo-with-its-switch.patch` | `patches/frameworks-base/0017-arm-the-decoy-photo-and-count-an-open.patch` |
| `patches/frameworks-base/0028-say-the-decoy-word-again.patch` | `patches/frameworks-base/0017-arm-the-decoy-photo-and-count-an-open.patch` |
| `patches/frameworks-base/0030-ask-again-soon-for-a-missing-decoy-path.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0038-retry-the-decoy-word-until-answered.patch` | `patches/frameworks-base/0017-arm-the-decoy-photo-and-count-an-open.patch` |
| `patches/frameworks-base/0040-ask-for-the-decoy-path-again-after-a-second.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0042-count-the-retries-of-each-decoy-word.patch` | `patches/frameworks-base/0017-arm-the-decoy-photo-and-count-an-open.patch` |
| `patches/frameworks-base/0046-keep-the-decoy-path-without-an-answer.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0047-hide-the-decoy-photo-by-file-number.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0048-set-the-ask-time-only-with-an-answer.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0049-keep-the-newer-answer-on-the-decoy-photo.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0051-say-what-status-the-clipboard-decoy-gets.patch` | `patches/frameworks-base/0033-stamp-and-classify-the-clipboard-decoy.patch` |
| `patches/frameworks-base/0055-compare-the-digest-of-the-decoy.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0056-wait-after-an-unanswered-decoy-question.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0057-say-when-the-clipboard-decoy-is-made-again.patch` | `patches/frameworks-base/0033-stamp-and-classify-the-clipboard-decoy.patch` |
| `patches/frameworks-base/0058-stamp-a-failed-question-after-the-call.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0059-list-a-file-that-took-the-path.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0060-ask-on-until-the-first-answer.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0062-do-not-ask-at-every-file.patch` | `patches/frameworks-base/0018-keep-the-decoy-photo-out-of-files.patch` |
| `patches/frameworks-base/0065-tell-a-list-when-somebody-listens.patch` | `patches/frameworks-base/0063-tell-the-lists-of-the-first-answer.patch` |
| `patches/frameworks-base/0070-hide-provider-door-with-the-annotation.patch` | `patches/frameworks-base/0064-let-a-provider-put-a-door-before-itself.patch` |
| `patches/packages-providers-calendarprovider/0007-list-the-alerts-of-the-decoy.patch` | `patches/packages-providers-calendarprovider/0006-put-the-door-before-the-calendar.patch` |
| `patches/packages-providers-calendarprovider/0008-say-when-the-check-of-a-decoy-comes-late.patch` | `patches/packages-providers-calendarprovider/0006-put-the-door-before-the-calendar.patch` |
| `patches/packages-providers-calendarprovider/0009-list-the-next-alert-when-one-goes-off.patch` | `patches/packages-providers-calendarprovider/0006-put-the-door-before-the-calendar.patch` |
| `patches/packages-providers-calendarprovider/0011-say-why-a-decoy-has-no-late-check.patch` | `patches/packages-providers-calendarprovider/0006-put-the-door-before-the-calendar.patch` |
| `patches/packages-providers-contactsprovider/0010-key-the-decoy-people-by-their-letters.patch` | `patches/packages-providers-contactsprovider/0009-file-the-decoy-people-by-the-provider.patch` |
| `patches/packages-providers-telephonyprovider/0006-tell-the-system-no-type-of-a-part.patch` | `patches/packages-providers-telephonyprovider/0004-tell-no-type-of-a-hidden-part.patch` |
| `patches/packages-providers-telephonyprovider/0008-serve-the-app-for-messages-without-read-sms.patch` | `patches/packages-providers-telephonyprovider/0007-put-the-door-before-the-messages.patch` |
