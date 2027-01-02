# App Profiles — `packages/providers/MediaProvider` patches

**Tree state (2026-12-27):** every patch file of this folder is on the build tree of the phones and in `lynx` image
`2026122701`; a "not landed" below states the day it was written. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `packages/providers/MediaProvider` (branch `freeholdos-2026110200`)
Base HEAD: `7c513e77ed2ff178241639016e2200daea36507c`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-recognize-media-bind-mount.patch` | Task 5 | Add `/Android/media` to `FuseUtils::containsMount()` and `FuseUtilsTest` so `FuseDaemon` preserves kernel dentry mounts over per-slot `Android/media` bind mounts (`LocalCallingIdentity.java:144,184,896` already resolves `UserHandle.getUserHandleForUid(uid)` for Storage Scopes). |
| `0002-slot-and-user-share-no-file.patch` | Fix (`PRF-004`, `PRF-025`, ADR-442) | A slot and any other user reach no file of each other: refused at every path operation of the FUSE daemon, rows of the other side left out of every MediaStore query unless a URI grant names them, no insert or move into the other side's storage. A media-sharing user that is no clone profile counts as a slot; a real clone keeps the stock sharing. Decisions in `media-provider/src/` (host test and mutants in `media-provider/test/`). Base `d097a9efa`. Compile-checked with the emulator build's commands and planted-error controls. Landed and built on 2026-12-12; `PRF-004` and `PRF-025` pass on the emulator image. Known limits: cached attributes of a name another user looked up, and the artist, album and genre names of a slot in the other user's audio views. |
| `0003-refresh-usercache-guard-update-null-userid.patch` | Audit fix (`AP-09`, `AP-24`) | `UserCache.getSeparatedUserIds()` reads `UserManager.getEnabledProfiles()` on every call, so a slot that was added since is separated at once (no broadcast, no cached list, one Binder call per query); `updateInternal()` calls `assertPathUserNotSeparated` so a slot cannot overwrite another user's MediaStore rows; the query filter is `ifnull(_user_id, 0) NOT IN (...)`, so a row whose `_user_id` is SQL `NULL` counts as user 0's (`AP-09`, `AP-24`). Host test `UserSeparationTest` 10 checks passed; `media-provider/test/mutate.py` 10 of 10 mutants killed. Type-checked 3 Java files against `out-emulator` (`head=0`, planted-error probe `24`); `git apply --check` clean; landed on the emulator tree (`bde1a0acf`) and held by emulator image 2026121801. |
| `0004-no-global-access-to-slot-files.patch` | Fix (`AP-REV-28`, ADR-442) | A manager of all files, or the owner of a row, passed `enforceCallingPermission` before the separation was asked. The item's path is asked about for them too, before a thumbnail, and per track for album art, where a grant on the album no longer counts. |
| `0005-caller-paths-ask-separation.patch` | Fix (`AP-REV-29`) | The trash, restore and scan calls took a path from the app without asking. The resolved path is asked about and used, both ends of each trash or restore rename, and the folder that restore makes. |
| `0006-drop-caller-redacted-uri.patch` | Fix (`AP-REV-30`) | A caller's `QUERY_ARG_REDACTED_URI` is removed where a call enters; `getDocumentUri` passed it to the permission check, which trusts it. |
| `0007-favorite-single-items.patch` | Fix (`AP-REV-31`) | `markIsFavorite` updated every URI as MediaProvider. Each URI has to name one item, not of a separated user without a write grant. |
| `0008-requests-ask-separation.patch` | Fix (`AP-REV-33`) | The write, trash, favorite and delete requests are applied as MediaProvider, without a dialog for a holder of `MANAGE_MEDIA`. A separated user's item is refused without a write grant. |
| `0009-no-raw-mount-paths.patch` | Fix (`AP-REV-29`) | A path under `/data/media` or `/mnt` names no user that the separation reads, and the scanner takes it as the internal volume: no app passes one to the scan, trash or restore calls. |
| `0010-keep-slot-audio-groups-from-others.patch` | `AP-AUD-02` | The artist, album and genre views name no group that only files of a separated user hold. `0010` to `0017`: base `d3ee739f8f9`, written 2026-12-25, apply in order, checked in a scratch clone; type-checked with `0018`, not reviewed, not landed, not built. The SQL runs only on an image. |
| `0011-refuse-slot-root-lookup-across-users.patch` | `AP-AUD-03` | The lookup of a slot root from another user is refused. It left the owner's root and the kernel cache of names, closed by `0021` and `0022`. |
| `0012-keep-a-removed-slot-separated.patch` | `AP-AUD-04` | A separated user stays separated while the process lives. |
| `0013-count-audio-groups-over-visible-files.patch` | `AP-AUD-02` | Group counts cover visible files only. |
| `0014-purge-removed-user-rows-at-start.patch` | `AP-AUD-04` | Rows of a removed user are purged at start. `0016` takes the purge at start out again and no later patch puts it back. |
| `0015-separate-after-table-is-chosen.patch` | `AP-AUD-02` | The separation is applied after the table of the query is chosen. |
| `0016-remember-separated-users.patch` | `AP-AUD-04` | Separated users persisted. Replaced by `0017`, which needs no stored set. |
| `0017-name-users-whose-rows-may-be-seen.patch` | `AP-AUD-04` | A row query names the users whose rows may be seen, so a removed slot stays hidden after a restart. The filter and the filtered audio views now apply to every app caller, also without a slot; the cost is not measured. It left the separated users as a list (`AP-AUD-12`), closed by `0019`. |
| `0018-keep-removed-slot-items-out-of-reach.patch` | `AP-AUD-11` | The item gate and the track choice of an album thumbnail name the users whose items may be reached (`UserSeparation.mayReach`), and the gate is asked also with no slot known. `media-provider/test/run.sh`: 21 checks pass, the removed-slot check failed on the old rule; `test/mutate.py` 15 of 15 killed (its mutants of the rule before `0017` are replaced). `javac` of the four files that `0010` to `0018` change, against the emulator module jar: OK, a planted type error is reported. Not reviewed, not landed, not built; no test reaches `MediaProvider`. |
| `0019-hold-each-separated-user-once.patch` | `AP-AUD-12` | The separated users are a set, so a refresh no longer adds an id a second time. `javac` of the four files of `0010` to `0019` against the emulator module jar: OK, a planted type error is reported. No run: `UserCache` needs the framework and has no host test. Not reviewed, not landed, not built. |
| `0020-name-the-unchecked-root-lookup.patch` | `AP-AUD-22` | Comment only: the root lookup check of `0011` is not asked for the root of the daemon's own user, so a slot app's lookup of the owner's root does not come to it. Closed by `0021`. |
| `0021-refuse-the-owners-storage-root.patch` | `AP-AUD-22` | The daemon refuses an app the storage root of a user that it is apart from, also the root of the daemon's own user, with the answer of an unused id. Measured before the fix on emulator image 2026121801: a slot app reads inode, link count and time of `/storage/emulated/0`; `media-provider/test/root-twin.sh` fails there. Only with FUSE BPF (`ro.fuse.bpf.is_running`): without it the roots carry bind mounts of `vold` that a refused lookup detaches, so there the lookup still answers (open; the phones are not read). Syntax-checked with the module's clang command and a planted error. Not run after the change, not reviewed, not landed, not built. |
| `0022-cache-a-storage-root-for-its-user.patch` | `AP-AUD-23` | A name in the kernel cache answers every uid, so a root that a system process looked up answered an app without a question to the daemon. The root of a user is cached only when an app of that user asked. A system process pays one lookup more per path until then. Only with FUSE BPF, as `0021`. `root-twin.sh` lets a system process look first. Syntax-checked with a planted error. Not run after the change, not reviewed, not landed, not built. |
| `0023-do-not-count-the-users.patch` | `AP-AUD-28` | `/storage/emulated` holds one directory per user, and every app read its link count and time from the kernel cache: the number of users that were started once, hidden ones included, and the second in which the last one was made or removed. The daemon answers link count 1 and no times. Stock behaviour of AOSP. Measured before the fix on image 2026121801: link count 5, and 6 with a stopped second user. Syntax-checked with a planted error. Not run after the change, not reviewed, not landed, not built. |

`0004` to `0009` landed on the emulator tree on 2026-12-25 (`167fd3a0f1c` to `d3ee739f8f9`), not built. They were made on
`167fd3a0f`, after the Tripwire patches: on a tree without them the `ensureThumbnail` hunk of `0004` needs a manual merge.
Checked: `javac` of `MediaProvider.java` against the emulator module jar, with a planted-error control.
No run of any of the six behaviours.

`0010` to `0023` landed on the emulator tree on 2026-12-26 (`d3ee739f8f9` to `537a2d9c0bfc`), not built; the "not landed" of their
rows is older than this.

Open: a refusal (`SecurityException`) differs from the answer for an id that holds nothing, so a
caller that names ids can learn that an id belongs to another user's item, not what it holds.

Not read: whether the query parameters of a URI given to `markIsFavorite` widen the update that
MediaProvider runs under its own identity (named by the automated security review).

## Apply

```bash
git -C packages/providers/MediaProvider am privacy/app-profiles/patches/packages-providers-mediaprovider/00*.patch
```

## Folded patches

Folded by the conversion to git branches on 2026122600 (ADR-575); `-`: a later patch took all of it back, so neither
is left. A number above that is listed here names a file that is gone; `retired-patches.tsv` holds the whole list.

| Gone | Now in |
|---|---|
| `patches/packages-providers-mediaprovider/0003-refresh-usercache-guard-update-null-userid.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0009-no-raw-mount-paths.patch` | `patches/packages-providers-mediaprovider/0005-caller-paths-ask-separation.patch` |
| `patches/packages-providers-mediaprovider/0010-keep-slot-audio-groups-from-others.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0012-keep-a-removed-slot-separated.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0014-purge-removed-user-rows-at-start.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0016-remember-separated-users.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0017-name-users-whose-rows-may-be-seen.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0019-hold-each-separated-user-once.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
| `patches/packages-providers-mediaprovider/0020-name-the-unchecked-root-lookup.patch` | `patches/packages-providers-mediaprovider/0011-refuse-slot-root-lookup-across-users.patch` |
| `patches/packages-providers-mediaprovider/0022-cache-a-storage-root-for-its-user.patch` | `patches/packages-providers-mediaprovider/0002-slot-and-user-share-no-file.patch` |
