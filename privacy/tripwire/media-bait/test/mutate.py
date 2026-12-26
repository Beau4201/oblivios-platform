#!/usr/bin/env python3
"""Mutation check of the decoy photo: each mutant changes one line of a patched class, and a test has to fail on it.

  mutate.py                 every mutant
  mutate.py DecoyFile look  the mutants whose class or text holds one of these words

A mutant of DecoyFile goes to DecoyFileTest first. The rest, and what that test cannot see, goes to the groups of real.py
that are named with it. Some runs are a race: a mutant with a race group may need a second run on a busy host.
"""
import pathlib
import shutil
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor

import real

MEDIA = "src/com/android/providers/media/"

#: file, what it breaks, the text, the text of the mutant, the groups that see it
MUTANTS = [
    ("DecoyFile", "no mounted check", "if (!disk.mounted()) {", "if (false) {", []),
    ("DecoyFile", "Android/data is no app folder", "\"Android/data/\", ", "", []),
    ("DecoyFile", "Android/obb is no app folder", ", \"Android/obb/\"", "", []),
    ("DecoyFile", "the case of an app folder counts", "regionMatches(true, 0, prefix", "regionMatches(false, 0, prefix", []),
    ("DecoyFile", "a locked app folder stops the walk", "&& !(e instanceof AccessDeniedException && isInAppFolder(root, file))",
     "", []),
    ("DecoyFile", "no locked folder stops the walk", "unlisted[0] = e;", "", []),
    ("DecoyFile", "a missing root is an empty volume", "NoSuchFileException && !file.equals(root))", "NoSuchFileException)", []),
    ("DecoyFile", "a path that is too long stops the walk", "\n                        && file.toString().getBytes(StandardCharsets.UTF_8).length < PATH_MAX",
     "", []),
    ("DecoyFile", "without an identity any file is the photo", "return there != null && place;", "return there != null;", []),
    ("DecoyFile", "the number is enough anywhere", "if (place && sameNumber) {", "if (sameNumber) {", []),
    ("DecoyFile", "the place is enough", "if (place && sameNumber) {", "if (place) {", []),
    ("DecoyFile", "the digest is not compared", " || !identity.sha256.equals(disk.sha256(path))", "", []),
    ("DecoyFile", "written again at its place is another file", "return place || sameNumber\n", "return sameNumber\n", []),
    ("DecoyFile", "a copy that an app holds is the photo", "!disk.isPrivate(path) && ", "", []),
    ("DecoyFile", "a copy beside the photo is the photo", "(known == null || !isPhoto(disk, identity, known, known, true))",
     "true", []),
    ("DecoyFile", "the path of its row is no place", " || search.isPhoto(row, true)", "", []),
    ("DecoyFile", "the hint is not looked at", " || search.isPhoto(hint, false)", "", []),
    ("DecoyFile", "an unlisted part of the volume is empty", "search.unread = e;", "", []),
    ("DecoyFile", "what could not be read is not the photo", "if (search.unread != null) {", "if (false) {", []),
    ("DecoyFile", "an unreadable candidate is absent", "                unread = e;", "", []),
    ("DecoyFile", "a copy is not the photo", "return search.copy;", "return null;", []),
    ("DecoyFile", "the last copy is taken", "if (copy == null) {", "if (true) {", []),

    ("TripwireBait", "rows: the row is not left out", "WHERE _id=\" + known.row", "WHERE _id=-1\"", ["attack"]),
    ("TripwireBait", "rows: the path is not left out", " OR _data=\" + DatabaseUtils.sqlEscapeString(known.path)", "\"", ["attack"]),
    ("TripwireBait", "isNot: an empty id is left out", ")) IS NOT 1\"", ")) = 0\"", ["attack"]),
    ("TripwireBait", "leaveOut: from everybody", "rows == null || !isHiddenFrom(uid)", "rows == null", ["world"]),
    ("TripwireBait", "leaveOut: thumbnails by their own id", "id = \"image_id\";", "", ["attack"]),
    ("TripwireBait", "leaveOut: video thumbnails by their own id", "id = \"video_id\";", "", ["attack"]),
    ("TripwireBait", "leaveOut: the playlist that the photo is", "qb.appendWhereStandalone(isNot(\"playlist_id\", rows));", "",
     ["attack:membersOf.*"]),
    ("TripwireBait", "leaveOut: the member that the photo is", "id = \"audio_id\";", "id = \"playlist_id\";", ["attack:memberOf.*"]),
    ("TripwireBait", "leaveOut: the genres of the photo", "qb.appendWhereStandalone(isNot(uri.getPathSegments().get(3), rows));", "", ["attack", "world"]),
    ("TripwireBait", "leaveOut: the lists of audio", "if (view != null) {", "if (false) {", ["world"]),
    ("TripwireBait", "a screen of the platform sees the photo", "if (sPlatformView.get() == Boolean.TRUE) {", "if (false) {", ["attack:pageOf.*"]),
    ("TripwireBait", "setHidden: old answers stay", "mHiddenUids.clear();", "", ["attack:appThat.*"]),
    ("TripwireBait", "configure: an older word plants", " && word == mWords.get()", "", ["attack:switchedOffBefore.*"]),
    ("TripwireBait", "configure: neither arms nor looks", "follow(null);\n            return true;", "return true;", ["attack:.*AtTheUnlock"]),
    ("TripwireBait", "look: a rename that is halfway", "if (row != null && !row.equalsIgnoreCase(found)) {", "if (false) {", ["attack:lookedFor.*"]),
    ("TripwireBait", "look: the row of another path stays", "found.equalsIgnoreCase(row) ? before.row : -1", "true ? before.row : -1", ["files", "attack"]),
    ("TripwireBait", "look: not kept", "keep();\n            if (before.path != null", "if (before.path != null", ["attack:editedThen.*"]),
    ("TripwireBait", "look: the row of a file renamed over the photo is taken over", "mMedia.drop(found);",
     "if (!found.equalsIgnoreCase(before.path)) { mMedia.drop(found); }", ["attack:diedAfterACopy.*"]),
    ("TripwireBait", "look: only the row of a file that took the row of the photo", "mMedia.drop(found);",
     "if (before.row >= 0 || !found.equalsIgnoreCase(before.path)) { mMedia.drop(found); }", ["attack:diedAfterACopy.*AndAgain"]),
    ("TripwireBait", "look: the old place is not scanned", "leave(before.path, row);", "", ["attack"]),
    ("TripwireBait", "look: the row of a shown file is taken over", "mMedia.drop(found);", "", ["attack:diedAfterACopy.*"]),
    ("TripwireBait", "look: no row for a found photo", "mMedia.scan(new File(found));", "", ["files", "attack"]),
    ("TripwireBait", "leave: the old row stays", "            mMedia.drop(path);\n        }\n        mMedia.scan", "        }\n        mMedia.scan", ["attack:pickerIsTold.*"]),
    ("TripwireBait", "keepPlace: a lost place is kept as lost", "if (known.path != null) {\n                write(known);", "if (true) {\n                write(known);", ["attack:diedAfterAnotherFile.*"]),
    ("TripwireBait", "keepPlace: nothing", "            if (known.path != null) {\n                write(known);\n            }", "", ["attack"]),
    ("TripwireBait", "stat: another volume counts", "if (!path.startsWith(mRoot + \"/\")) {", "if (false) {", ["attack:copyOn.*"]),
    ("TripwireBait", "stat: a locked folder of an app stops all", " || (e.errno == OsConstants.EACCES && isPrivate(path))", "",
     ["attack:photoInALocked.*"]),
    ("TripwireBait", "stat: a failure is an absent file", "throw new IOException(e);\n            }\n        }\n\n        @Override\n        public String sha256", "return null;\n            }\n        }\n\n        @Override\n        public String sha256", ["attack"]),
    ("TripwireBait", "stat: a folder is a file", "OsConstants.S_ISREG(stat.st_mode)", "true", ["attack:folderAt.*"]),
    ("TripwireBait", "sha256: a locked file of an app stops all", "if (isPrivate(path)) {\n                    return null;\n                }", "",
     ["attack:lockedFile.*"]),
    ("TripwireBait", "remove: gone without a search", "Known known = look(null);", "Known known = turn < 0 ? look(null) : sKnown.get();", ["attack", "files"]),
    ("TripwireBait", "remove: a rename that is halfway", "mMedia.<Boolean>alone(() -> delete(known))", "delete(known)", ["attack:fileRenamedOver.*"]),
    ("TripwireBait", "remove: the row stays", "mMedia.scan(new File(known.path));\n                    return forget();", "return forget();", ["files", "attack"]),
    ("TripwireBait", "remove: still known", "return forget();\n                }", "return true;\n                }", ["files", "attack"]),
    ("TripwireBait", "delete: whatever lies there", "known.path, known.path, true) && new File", "known.path, known.path, true) | true && new File",
     ["attack:fileMovedOver.*"]),
    ("TripwireBait", "plant: over a photo of this second", "while (file.exists()) {", "while (file == null) {", ["attack:photosOfTheCamera.*"]),
    ("TripwireBait", "plant: over a photo that was taken meanwhile", "StandardOpenOption.CREATE_NEW",
     "StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE", ["attack:photoOfTheCamera.*"]),
    ("TripwireBait", "plant: a photo that was taken meanwhile is not shown", "leave(file.getPath(), file.getPath());", "",
     ["attack:photoOfTheCamera.*"]),
    ("TripwireBait", "plant: not kept before it is written", "if (!keep()) {\n            Log.w(TAG, \"decoy picture not recorded\");",
     "if (false) {\n            Log.w(TAG, \"decoy picture not recorded\");", ["attack:plantThat.*"]),
    ("TripwireBait", "plant: not looked up", "        look(null);\n    }\n\n    /** What the storage", "    }\n\n    /** What the storage", ["files"]),
    ("TripwireBait", "describeTo: no number", "result.putLong(EXTRA_FILE, known.identity.number);", "", ["attack:restart.*"]),
    ("TripwireBait", "rowDeleted: not looked up", "BackgroundThread.getHandler().post(() -> follow(null));\n        }\n    }\n\n    /**\n     * A row", "}\n    }\n\n    /**\n     * A row", ["files", "attack"]),
    # Without any answer of isPicture the hook and the search undo each other without an end: only the new path is left out.
    ("TripwireBait", "rowWritten: the photo at a new path", "if (isPicture(before, path, atPath || ownRow)) {",
     "if ((atPath || ownRow) && isPicture(before, path, true)) {", ["files", "attack"]),
    ("TripwireBait", "rowWritten: another file at its path", "} else if (atPath || ownRow) {", "} else if (ownRow) {", ["files", "attack", "race:ownFile.*"]),
    ("TripwireBait", "rowWritten: another file with its row", "} else if (atPath || ownRow) {", "} else if (atPath) {", ["attack:ownFileTakes.*"]),
    ("TripwireBait", "rowWritten: the row of a shown file is kept", "if (!shown) {", "if (true) {", ["attack"]),
    ("TripwireBait", "rowWritten: the row of a shown file is not dropped", "            if (shown) {", "            if (false) {", ["attack:copyIsRenamed.*"]),
    ("TripwireBait", "rowWritten: the old place is not scanned", "leave(was.path, was.row < 0 ? null : mMedia.pathOf(was.row));\n            }\n            if (shown)", "}\n            if (shown)", ["attack"]),
    ("TripwireBait", "rowWritten: not followed", "            follow(path);\n        });\n    }\n\n    /**\n     * Drops the row", "        });\n    }\n\n    /**\n     * Drops the row", ["files", "attack"]),
    ("TripwireBait", "rowWritten: a place that was found meanwhile is lost", "} while (!sKnown.compareAndSet(before, now));", "} while (!sKnown.compareAndSet(sKnown.get(), now));", ["attack:foundElsewhere.*"]),
    ("TripwireBait", "a late row: stays", "mMedia.dropScanned(id, path);", "", ["attack:renamedBefore.*"]),
    ("TripwireBait", "a late row: looked at while a rename is halfway",
     "        mMedia.<Void>alone(() -> {\n            if (Files.notExists(Paths.get(path))) {\n                mMedia.dropScanned(id, path);\n            }\n            return null;\n        });",
     "        if (Files.notExists(Paths.get(path))) {\n            mMedia.dropScanned(id, path);\n        }", ["attack:rowOfAFileThat.*"]),
    ("TripwireBait", "a late row: not looked at without a photo", "identity == null && mMarks.isEmpty()) {", "identity == null) {",
     ["attack:switchedOffBeforeAScan.*"]),
    ("TripwireBait", "a late row: the place is not kept", "            mMarks.add(place(known.path));\n", "", ["attack:switchedOff.*"]),
    ("TripwireBait", "a late row: the size is not kept", "            mMarks.add(size(known.identity.size));\n", "", ["attack:scannedAtAPlace.*"]),
    ("TripwireBait", "a late row: only known at its place", "!mMarks.contains(place(path)) && !mMarks.contains(size(mMedia.sizeOf(id)))",
     "!mMarks.contains(place(path))", ["attack:scannedAtAPlace.*"]),
    ("TripwireBait", "a late row: only known by its size", "!mMarks.contains(place(path)) && !mMarks", "!mMarks", ["attack:switchedOffAfter.*"]),
    ("TripwireBait", "a late row: the photo of the last process is not known", "        mark(sKnown.get());\n", "", ["attack:photoOfTheLast.*"]),
    ("TripwireBait", "a late row: any row", "if (!mMarks.contains(place(path)) && !mMarks.contains(size(mMedia.sizeOf(id)))) {", "if (false) {",
     ["attack:ownFileThatWent.*"]),
    ("TripwireBait", "a late row: the case of a place counts", "return path.toLowerCase(Locale.ROOT).hashCode();", "return path.hashCode();", ["attack:placeInOther.*"]),
    ("TripwireBait", "a late row: marks without end", "return size() > MAX_MARKS;", "return false;", ["attack:marksAre.*"]),
    ("TripwireBait", "attached: what lies there is not looked at", "final boolean taken = isTaken(was) &&", "final boolean taken = false &&", ["attack"]),
    ("TripwireBait", "attached: the old row stays", "                leave(was.path, was.row < 0 ? null : mMedia.pathOf(was.row));\n            }\n            follow(taken", "            }\n            follow(taken", ["attack:pickerIsTold.*"]),
    ("TripwireBait", "attached: not followed", "follow(taken ? was.path : null);", "", ["attack"]),
    ("TripwireBait", "attached: any file is another one", "\n                    && !DecoyFile.isPhoto(mDisk, known.identity, known.path, known.path, true)", "", ["attack"]),
    ("TripwireBait", "isPicture: what cannot be read is no photo", "return place;\n        }\n    }", "return false;\n        }\n    }", ["attack"]),
    ("TripwireBait", "noteOpen: a name with invisible points", "FileUtils.normalizeAndFilterDefaultIgnorableCodepoints(opened)", "opened", ["attack:openedByAName.*"]),
    ("TripwireBait", "noteRow: a photo without a row", "id == known.row || (known.row < 0 && known.path != null)", "id == known.row", ["attack:thumbnailBefore.*"]),
    ("TripwireBait", "noteFile: each file is counted", "if (picture) {\n            report(uid);", "if (true) {\n            report(uid);", ["attack"]),
    ("TripwireBait", "noteFile: found by an open and not followed", "if (picture ? !path.equalsIgnoreCase(known.path) || known.row < 0 : place) {", "if (false) {", ["attack:.*FoundByAnOpen"]),
    ("TripwireBait", "renumber: the new number is not known", "stat.number != identity.number && ", "false && ", ["attack"]),
    ("TripwireBait", "report: a hidden app is counted", " || isHiddenFrom(uid)) {\n            return;", ") {\n            return;", ["attack:openByAnApp.*"]),
    ("TripwireBait", "report: each open of a minute", "if (now - last < REPORT_INTERVAL_MS) {", "if (false) {", ["attack:oneSign.*"]),

    ("MediaProvider", "a new row is not told", "helper.postBlocking(() -> mTripwireBait.rowWritten(insertedRow.getId(), insertedRow.getPath(), null));", "", ["files", "attack"]),
    ("MediaProvider", "a changed row is not told", "helper.postBlocking(() -> mTripwireBait.rowWritten(newRow.getId(), null, oldRow.getPath()));", "", ["files", "attack"]),
    ("MediaProvider", "a changed row is told late", "helper.postBlocking(() -> mTripwireBait.rowWritten(newRow", "helper.postBackground(() -> mTripwireBait.rowWritten(newRow", ["attack:ownFileIsShown.*"]),
    ("MediaProvider", "a deleted row is not told", "helper.postBackground(() -> mTripwireBait.rowDeleted(deletedRow.getId()));", "", ["files", "attack"]),
    ("MediaProvider", "a row of an app is one of a scan", "FileColumns._MODIFIER + \"=? AND \"", "FileColumns._MODIFIER + \"<=? AND \"",
     ["attack:rowOfAnAppAt.*"]),
    ("MediaProvider", "the row of a file that moved is a late one", "FileColumns._MODIFIER + \"=? AND \" + FileColumns.DATA + \"=?\"",
     "FileColumns._MODIFIER + \"=? AND \" + FileColumns.DATA + \"<>? || 'x'\"", ["attack:rowThatMoved.*"]),
    ("MediaProvider", "a file that went while it was scanned keeps its row",
     "if (scanFileAsMediaProvider(file) != null && java.nio.file.Files.notExists(file.toPath())) {", "scanFileAsMediaProvider(file);\n            if (false) {",
     ["attack:ownFileLeaves.*"]),
    ("MediaProvider", "a volume is not told", "            mTripwireBait.attached();", "", ["attack"]),
    ("MediaProvider", "a thumbnail of a download", "                || match == DOWNLOADS_ID) {\n            mTripwireBait", "                ) {\n            mTripwireBait", ["attack"]),
    ("MediaProvider", "a thumbnail of a video", "match == IMAGES_MEDIA_ID || match == VIDEO_MEDIA_ID || match == AUDIO_MEDIA_ID || match == FILES_ID\n", "match == IMAGES_MEDIA_ID || match == AUDIO_MEDIA_ID || match == FILES_ID\n", ["attack"]),
    ("MediaProvider", "an open by path", "mTripwireBait.noteOpen(path, originalUid);", "", ["files"]),
    ("MediaProvider", "an open by uri", "mTripwireBait.noteOpen(file.getPath(), Binder.getCallingUid());", "", ["attack:openedByItsRow"]),
    ("photopicker/data/ExternalDbFacade", "the picker is shown the photo", "qb.appendWhereStandalone(TripwireBait.condition());", "", ["attack"]),
    ("photopicker/data/ExternalDbFacade", "the picker counts the photo as a download", "                TripwireBait.condition());", "                \"1\");", ["attack"]),

    ("storage", "a folder is the photo", "if (!OsConstants.S_ISREG(stat.st_mode)) {", "if (false) {", ["storage"]),
    ("storage", "asked again for each file", "if (stale && !failedJustNow) {", "if (stale) {", ["storage"]),
    ("storage", "asked again after a second only", "(answered ? DECOY_PATH_TTL_MS : DECOY_FIRST_ANSWER_WAIT_MS)", "DECOY_PATH_TTL_MS", ["storage"]),
    ("storage", "listed", "return !isOnRemovableUsbStorage(documentId)\n                    && isTripwireDecoy", "return isOnRemovableUsbStorage(documentId)\n                    && isTripwireDecoy", ["storage"]),
    ("storage", "the number is enough anywhere", "(atPath && sameNumber) || ((atPath", "sameNumber || ((atPath", ["storage"]),
    ("storage", "first answer: nobody asks on", "askOnForDecoy(2 * DECOY_FIRST_ANSWER_WAIT_MS);", "", ["storage"]),
    ("storage", "first answer: asked on without an end", " || wait > DECOY_LAST_WAIT_MS", "", ["storage"]),
    ("storage", "first answer: the lists are not told", "if (!answered && mDecoyAskFailedAt != 0 && told != null) {", "if (false) {", ["storage"]),
    ("storage", "first answer: that there is no photo is told", "mDecoyAskFailedAt != 0 && told != null) {", "mDecoyAskFailedAt != 0) {", ["storage"]),
    ("storage", "first answer: a list that was being made is not told", "if (mDecoy != null) {\n                // The answer", "if (false) {\n                // The answer", ["storage"]),
    ("storage", "first answer: told before somebody listens", "                DECOY_LISTENING_AFTER_MS);", "                0);", ["storage"]),
    ("storage", "first answer: each list is told", "if (unanswered && mDecoyAskFailedAt != 0) {", "if (true) {", ["storage"]),
    ("storage", "first answer: a folder is not told", "return toldOfDecoy(unanswered,\n                super.queryChildDocuments(documentId, projection, sortOrder, includeHidden));",
     "return super.queryChildDocuments(documentId, projection, sortOrder, includeHidden);", ["storage"]),
    ("storage", "first answer: the trash is not told", "return toldOfDecoy(unanswered,\n                queryTrashDocuments(trashDir, rootInfo.volumeName, projection));",
     "return queryTrashDocuments(trashDir, rootInfo.volumeName, projection);", ["storage"]),
    ("storage", "first answer: a search is not told", "return toldOfDecoy(unanswered,\n                querySearchDocuments(parent, projection, Collections.emptySet(), queryArgs));",
     "return querySearchDocuments(parent, projection, Collections.emptySet(), queryArgs);", ["storage"]),
]

SOURCES = {
    "storage": (real.STORAGE / real.STORAGE_PROVIDER, real.compile_storage, "storage"),
}


def run_mutant(numbered):
    """None when a test failed on it, else what went wrong; a mutant that does not compile proves nothing."""
    number, (name, what, old, new, groups) = numbered
    source, compiler, classes = SOURCES.get(name, (real.MEDIA / MEDIA / f"{name}.java", real.compile_media, "media"))
    text = source.read_text(encoding="utf-8")
    if text.count(old) != 1:
        return f"ERROR {name}, {what}: expected 1 match, found {text.count(old)}"
    folder = real.WORK / "mutants" / str(number)
    shutil.rmtree(folder, ignore_errors=True)
    (folder / "src").mkdir(parents=True)
    changed = folder / "src" / source.name
    changed.write_text(text.replace(old, new), encoding="utf-8")
    if name == "DecoyFile":
        run = subprocess.run(["bash", str(real.HERE / "run.sh"), str(folder / "src")], capture_output=True, text=True, timeout=120)
        if "AssertionError" in run.stderr or "Exception in thread" in run.stderr:
            return None
        if run.returncode:
            return f"ERROR {name}, {what}: {run.stderr[-400:]}"
    try:
        compiler(folder / "classes", [changed], [real.WORK / classes])
    except SystemExit as e:
        return f"ERROR {name}, {what}: {e}"
    broken = ""
    for group in groups:
        lines, passed = real.run(group, [folder / "classes"], f"mutant{number}-", first=True)
        failed = [line for line in lines if line.startswith("FAILED")]
        if failed:
            print(f"killed: {name}, {what} | {failed[0][:160]}", flush=True)
            # The logs of 25 mutants were 3.7 GB, and /tmp is often in memory; those of a survivor stay to be read.
            for done in [folder, *(real.WORK / "runs").glob(f"mutant{number}_*")]:
                shutil.rmtree(done, ignore_errors=True)
            return None
        # A run that came to no end found nothing.
        broken += "" if passed else f"; {lines[-1]}"
    return f"SURVIVED: {name}, {what}{broken}"


def main():
    words = sys.argv[1:]
    mutants = [(number, mutant) for number, mutant in enumerate(MUTANTS)
               if not words or any(word in f"{mutant[0]} {mutant[1]}" for word in words)]
    real.build()
    # A group that fails without a mutant fails with each of them, and that proves nothing.
    groups = sorted({group.partition(":")[0] for _, mutant in mutants for group in mutant[4]})
    with ThreadPoolExecutor(real.JOBS) as pool:
        broken = [group for group, (_, passed) in zip(groups, pool.map(real.run, groups)) if not passed]
        if broken:
            sys.exit(f"fails without a mutant: {', '.join(broken)}")
        wrong = [result for result in pool.map(run_mutant, mutants) if result]
    for result in wrong:
        print(result)
    print(f"mutation check of the decoy photo: {len(mutants) - len(wrong)}/{len(mutants)} mutants killed")
    sys.exit(1 if wrong else 0)


if __name__ == "__main__":
    main()
