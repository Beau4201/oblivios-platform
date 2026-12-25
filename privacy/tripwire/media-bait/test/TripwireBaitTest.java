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
