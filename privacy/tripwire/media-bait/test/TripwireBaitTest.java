package com.android.providers.media;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;

import com.android.modules.utils.BackgroundThread;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Host test of what is hidden, counted, planted and removed when files are renamed, replaced and deleted (ADR-520). The
 * class under test is the one of MediaProvider; the media database here says what MediaProvider says of its rows, in its
 * order: the row that is written before the change is told, the row that changed or went on the background thread.
 */
public final class TripwireBaitTest {
    private static int sRun;

    private Context mContext = new Context();
    private final Path mRoot;
    private final Map<Long, String> mRows = new LinkedHashMap<>();
    private long mNextRow = 50;
    private int mNextUid = 10100;
    private TripwireBait mBait;

    private TripwireBaitTest() throws IOException {
        mRoot = Files.createTempDirectory("bait");
        Environment.root = mRoot.toFile();
        Environment.state = Environment.MEDIA_MOUNTED;
        restart();
    }

    public static void main(String[] args) throws Exception {
        plantedPhotoIsHiddenAndCounted();
        movedPhotoIsFollowed();
        photoMovedWithoutTheDatabaseIsFollowed();
        switchRemovesAMovedPhoto();
        photoEditedInPlaceStaysThePhoto();
        photoEditedAndRenamedStaysHidden();
        unmountedStorageChangesNothing();
        fileRenamedOverThePhotoIsShown();
        fileAddedAtThePathOfADeletedPhotoIsShown();
        fileWithTheRowOfADeletedPhotoIsShown();
        fileThatTookThePathOnDiskOnlyIsShown();
        lostPhotoIsRecognisedWhenItIsBack();
        switchRemovesALostPhotoThatIsBackOnDiskOnly();
        switchLeavesTheFileThatTookThePath();
        armingAfterAReplacementPlantsAnotherPhoto();
        unreadableFileAtThePathStaysThePhoto();
        switchRemovesAPhotoInAnAppFolder();
        lockedAppFolderStopsNothing();
        photoInAFolderThatIsLockedLaterStopsNothing();
        unreadableFileOfAnAppStopsNothing();
        System.out.println("TripwireBaitTest: " + sRun + " checks passed");
    }

    private static void plantedPhotoIsHiddenAndCounted() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        check(t.hidden(photo), "a planted photo is hidden");
        check(t.counts(photo), "an open of the photo is counted");
        Path other = t.file("DCIM/Camera/other.jpg", "other");
        check(!t.hidden(other), "another file is shown");
        check(!t.counts(other), "an open of another file is not counted");
    }

    private static void movedPhotoIsFollowed() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Path moved = t.rename(photo, t.path("Pictures/a.jpg"));
        check(t.hidden(moved), "a moved photo is hidden before it is looked up");
        t.idle();
        check(t.hidden(moved), "a moved photo is hidden");
        check(t.counts(moved), "an open of a moved photo is counted");
        t.restart();
        check(t.hidden(moved), "a moved photo is hidden after a restart");
    }

    private static void photoMovedWithoutTheDatabaseIsFollowed() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Path moved = t.renameOnDisk(photo, t.path("Pictures/a.jpg"));
        check(t.counts(moved), "an open of a photo that moved without the database is counted");
        t.idle();
        check(t.hidden(moved), "a photo that moved without the database is hidden");
    }

    private static void switchRemovesAMovedPhoto() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path moved = t.renameOnDisk(t.plant(), t.path("Pictures/a.jpg"));
        check(t.remove() && !Files.exists(moved), "the switch removes a moved photo");
        check(TripwireBait.path() == null && TripwireBait.rowId() == -1, "a removed photo is forgotten");
    }

    private static void photoEditedInPlaceStaysThePhoto() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Files.write(photo, new byte[7], StandardOpenOption.APPEND);
        t.wrote(photo);
        t.idle();
        check(t.hidden(photo) && t.counts(photo), "a photo edited in place stays the photo");
    }

    private static void photoEditedAndRenamedStaysHidden() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Files.write(photo, new byte[7], StandardOpenOption.APPEND);
        Path moved = t.rename(photo, t.path("Pictures/a.jpg"));
        t.idle();
        check(t.hidden(moved), "a photo that was edited and renamed keeps its row");
    }

    private static void unmountedStorageChangesNothing() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Environment.state = "unmounted";
        t.mBait.rowChanged(TripwireBait.rowId());
        t.idle();
        check(photo.toString().equals(TripwireBait.path()), "unmounted storage changes no path");
        check(!t.remove(), "unmounted storage confirms no removal");
    }

    private static void fileRenamedOverThePhotoIsShown() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        t.rename(t.file("DCIM/Camera/own.jpg", "a file of the owner"), photo);
        check(!t.hidden(photo), "a file renamed over the photo is shown before the change is told");
        check(!t.counts(photo), "an open of a file that was renamed over the photo is not counted");
        t.idle();
        check(!t.hidden(photo), "a file renamed over the photo is shown");
        t.restart();
        check(!t.hidden(photo) && !t.counts(photo), "a file renamed over the photo is shown after a restart");
    }

    private static void fileAddedAtThePathOfADeletedPhotoIsShown() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Files.delete(photo);
        t.scan(photo.toFile());
        Path own = t.file("DCIM/Camera/" + photo.getFileName(), "a file of the owner");
        check(!t.hidden(own), "a file added at the path of a deleted photo is shown before the change is told");
        t.idle();
        check(!t.hidden(own) && !t.counts(own), "a file added at the path of a deleted photo is shown");
    }

    /** A file that is made at a path right after a delete gets the row number of the deleted one back. */
    private static void fileWithTheRowOfADeletedPhotoIsShown() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        long row = TripwireBait.rowId();
        Files.delete(photo);
        t.scan(photo.toFile());
        t.mNextRow = row;
        Path own = t.file("DCIM/Camera/" + photo.getFileName(), "a file of the owner");
        check(t.rowOf(own) == row && !t.hidden(own), "a file with the row of a deleted photo is shown at once");
        t.idle();
        check(!t.hidden(own) && !t.counts(own), "a file with the row of a deleted photo is shown");
    }

    private static void fileThatTookThePathOnDiskOnlyIsShown() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        t.renameOnDisk(t.file("DCIM/Camera/own.jpg", "a file of the owner"), photo);
        check(!t.counts(photo), "an open of a file that took the path on disk only is not counted");
        t.idle();
        check(!t.hidden(photo), "a file that took the path on disk only is shown after an open");
    }

    private static void lostPhotoIsRecognisedWhenItIsBack() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        byte[] content = Files.readAllBytes(photo);
        Path away = t.path("Pictures/kept.jpg").resolveSibling("kept.jpg");
        Files.createLink(away, photo);
        Path outside = Files.createTempDirectory(t.mRoot.getParent(), "outside").resolve("kept.jpg");
        Files.move(away, outside);
        t.rename(t.file("DCIM/Camera/own.jpg", "a file of the owner"), photo);
        t.idle();
        check(TripwireBait.path() == null, "a photo that is nowhere has no path");
        t.restart();
        Files.move(outside, away);
        t.scan(away.toFile());
        check(t.hidden(away), "a lost photo that is back is hidden before it is looked up");
        t.idle();
        check(t.hidden(away) && t.counts(away), "a lost photo that is back is hidden and counted");
        check(content.length == Files.size(away), "the photo that is back has its bytes");
        check(!t.hidden(photo), "the file that took the path stays shown");
        check(t.remove() && !Files.exists(away) && Files.exists(photo), "the switch removes the photo that is back only");
    }

    private static void switchRemovesALostPhotoThatIsBackOnDiskOnly() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Path outside = Files.move(photo, Files.createTempDirectory(t.mRoot.getParent(), "outside").resolve("kept.jpg"));
        t.scan(photo.toFile());
        t.idle();
        check(TripwireBait.path() == null, "a photo that left the volume has no path");
        Path back = t.renameOnDisk(outside, t.path("Pictures/a.jpg"));
        check(t.remove() && !Files.exists(back), "the switch removes a lost photo that is back on disk only");
    }

    private static void switchLeavesTheFileThatTookThePath() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        t.rename(t.file("DCIM/Camera/own.jpg", "a file of the owner"), photo);
        check(t.remove() && Files.exists(photo), "the switch leaves the file that took the path");
        t.idle();
        check(!t.hidden(photo), "the file that took the path is shown after the switch");
    }

    private static void armingAfterAReplacementPlantsAnotherPhoto() throws Exception {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        t.rename(t.file("DCIM/Camera/own.jpg", "a file of the owner"), photo);
        t.idle();
        // The name of a photo is the second it is planted in.
        Thread.sleep(1100);
        Path second = t.plant();
        check(!second.equals(photo) && t.hidden(second), "arming after a replacement plants another photo");
        check(!t.hidden(photo) && Files.exists(photo), "arming after a replacement leaves the file of the owner");
    }

    private static void unreadableFileAtThePathStaysThePhoto() throws IOException {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        // Of the size of the photo and unreadable: whether it is the photo written again cannot be told.
        Path other = t.path("DCIM/Camera/own.jpg");
        Files.write(other, new byte[(int) Files.size(photo)]);
        Files.setPosixFilePermissions(other, PosixFilePermissions.fromString("---------"));
        t.renameOnDisk(other, photo);
        t.wrote(photo);
        check(t.hidden(photo) && t.counts(photo), "what cannot be read at the path stays hidden and counted");
    }

    private static void switchRemovesAPhotoInAnAppFolder() throws IOException {
        for (String folder : new String[] {"Android/data/an.app/files/a.jpg", "Android/obb/an.app/a.jpg"}) {
            TripwireBaitTest t = new TripwireBaitTest();
            Path moved = t.renameOnDisk(t.plant(), t.path(folder));
            t.mBait.rowChanged(TripwireBait.rowId());
            t.idle();
            check(t.remove() && !Files.exists(moved), "the switch removes a photo in " + folder);
        }
    }

    private static void lockedAppFolderStopsNothing() throws Exception {
        TripwireBaitTest t = new TripwireBaitTest();
        Path photo = t.plant();
        Path locked = Files.createDirectories(t.mRoot.resolve("Android/data/an.app/locked"));
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        Files.delete(photo);
        t.scan(photo.toFile());
        t.idle();
        Thread.sleep(1100);
        photo = t.plant();
        check(t.hidden(photo), "a locked app folder does not stop a new photo");
        Files.delete(photo);
        check(t.remove(), "a locked app folder does not stop the switch");
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
    }

    private static void photoInAFolderThatIsLockedLaterStopsNothing() throws Exception {
        TripwireBaitTest t = new TripwireBaitTest();
        Path moved = t.renameOnDisk(t.plant(), t.path("Android/data/an.app/files/a.jpg"));
        check(t.counts(moved), "an open of a photo in an app folder is counted");
        t.idle();
        check(moved.toString().equals(TripwireBait.path()), "a photo in an app folder is followed");
        Files.setPosixFilePermissions(moved.getParent(), PosixFilePermissions.fromString("---------"));
        check(t.remove(), "a photo in a folder that was locked later does not stop the switch");
        Files.setPosixFilePermissions(moved.getParent(), PosixFilePermissions.fromString("rwx------"));
    }

    /** An app gives its own file the number, the size and no right to read: a search must not stop at it for good. */
    private static void unreadableFileOfAnAppStopsNothing() throws Exception {
        TripwireBaitTest t = new TripwireBaitTest();
        Path moved = t.renameOnDisk(t.plant(), t.path("Android/obb/an.app/a.jpg"));
        Files.setPosixFilePermissions(moved, PosixFilePermissions.fromString("---------"));
        check(t.remove(), "an unreadable file in an app folder does not stop the switch");
        Path other = t.renameOnDisk(t.plant(), t.path("Pictures/a.jpg"));
        Files.setPosixFilePermissions(other, PosixFilePermissions.fromString("---------"));
        check(!t.remove(), "an unreadable file elsewhere stops the switch");
    }

    /** MediaProvider starts: what it knew in memory is gone. */
    private void restart() {
        mBait = new TripwireBait(mContext, this::scan, mRows::get);
        idle();
    }

    private Path plant() {
        mBait.configure(true, false, mBait.newWord());
        idle();
        check(TripwireBait.path() != null && Files.exists(Path.of(TripwireBait.path())), "a photo is planted");
        return Path.of(TripwireBait.path());
    }

    private boolean remove() {
        return mBait.configure(false, true, mBait.newWord());
    }

    private static void idle() {
        BackgroundThread.getHandler().drain();
    }

    private Path path(String name) throws IOException {
        Path path = mRoot.resolve(name);
        Files.createDirectories(path.getParent());
        return path;
    }

    /** An app writes a file and it gets a row. */
    private Path file(String name, String content) throws IOException {
        Path path = path(name);
        Files.writeString(path, content);
        scan(path.toFile());
        return path;
    }

    /** A rename through MediaProvider: the row at the target goes, the row of the file gets the new path. */
    private Path rename(Path from, Path to) throws IOException {
        Long replaced = rowOf(to);
        long id = rowOf(from);
        mRows.remove(replaced);
        mRows.put(id, to.toString());
        renameOnDisk(from, to);
        wrote(to);
        if (replaced != null) {
            mBait.rowChanged(replaced);
        }
        return to;
    }

    private Path renameOnDisk(Path from, Path to) throws IOException {
        return Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    /** The row of this file was updated. */
    private void wrote(Path path) {
        mBait.rowInserted(rowOf(path), path.toString());
        mBait.rowChanged(rowOf(path));
    }

    private Uri scan(File file) {
        Path path = file.toPath();
        Long id = rowOf(path);
        if (!Files.exists(path)) {
            if (id != null) {
                mRows.remove(id);
                mBait.rowChanged(id);
            }
            return null;
        }
        if (id == null) {
            id = mNextRow++;
            mRows.put(id, path.toString());
            mBait.rowInserted(id, path.toString());
        }
        return new Uri(id);
    }

    private Long rowOf(Path path) {
        for (Map.Entry<Long, String> row : mRows.entrySet()) {
            if (row.getValue().equals(path.toString())) {
                return row.getKey();
            }
        }
        return null;
    }

    /** What the queries of MediaProvider leave out for an app that the photo is hidden from. */
    private boolean hidden(Path path) {
        long id = rowOf(path);
        return path.toString().equals(TripwireBait.path()) || id == TripwireBait.rowId() || id == TripwireBait.newRowId();
    }

    /** Whether Tripwire hears of an open of this file. Each open is of another app: one app is heard once a minute. */
    private boolean counts(Path path) {
        int uid = mNextUid++;
        mBait.noteOpen(path.toString(), uid);
        return mContext.reported.contains(uid);
    }

    private static void check(boolean holds, String what) {
        if (!holds) {
            throw new AssertionError("not so: " + what);
        }
        sRun++;
    }
}
