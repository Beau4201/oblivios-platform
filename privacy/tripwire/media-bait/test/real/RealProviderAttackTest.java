package com.android.providers.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.provider.MediaStore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/** Other ways to the photo, other states, and calls that fail halfway. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class,
        instrumentedPackages = {"com.android.providers.media.metrics", "com.android.providers.media.backupandrestore"},
        shadows = {HostOs.class, RealProvider.ShadowDrm.class, RealProvider.ShadowGos.class,
                RealProvider.ShadowBackup.class, RealProvider.ShadowMetrics.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class RealProviderAttackTest {
    private RealProvider mHost;

    @Before
    public void start() throws Exception {
        HostOs.FAILS.clear();
        HostOs.NUMBERS.clear();
        mHost = new RealProvider();
        mHost.file("Pictures/own.jpg", new byte[] {1, 2, 4});
        mHost.file("Download/own.jpg", new byte[] {1, 2, 5});
        mHost.file("Music/own.mp3", new byte[] {1, 2, 6});
    }

    @After
    public void quiet() {
        mHost.idle();
    }

    private void isPhoto(File file) throws Exception {
        assertEquals(file.getPath(), mHost.path());
        assertFalse("hidden", mHost.shown(file));
        assertTrue("counted", mHost.counts(file));
    }

    private void isOwn(File file) throws Exception {
        assertTrue("shown " + mHost.all(), mHost.shown(file));
        assertFalse("not counted", mHost.counts(file));
        assertTrue("shown after the open", mHost.shown(file));
    }

    private static File at(String name) {
        return new File(RealProvider.ROOT, name);
    }

    /** The switch goes off: the photo is gone, and nothing else is. */
    private void switchRemovesOnly(File photo) throws Exception {
        java.util.TreeSet<String> before = files();
        assertNotNull("confirmed", mHost.arm(false, true));
        if (photo != null) {
            assertTrue(before.remove(photo.getPath()));
        }
        assertEquals(before, files());
        assertNull(mHost.path());
        java.util.TreeSet<String> shown = new java.util.TreeSet<>(mHost.all());
        shown.removeIf(f -> new File(f).isDirectory());
        assertEquals(before, shown);
    }

    private static java.util.TreeSet<String> files() throws Exception {
        try (java.util.stream.Stream<Path> paths = Files.walk(RealProvider.ROOT.toPath())) {
            java.util.TreeSet<String> files = new java.util.TreeSet<>();
            paths.filter(Files::isRegularFile).map(Path::toString).filter(f -> !f.contains("/.thumbnails/") && !f.endsWith(".nomedia")).forEach(files::add);
            return files;
        }
    }

    /** No list names a place that the photo had: the scan wrote a row for a file that was gone by then. */
    private void leftNoRowAt(File old) throws Exception {
        assertFalse("a row is left at " + old, mHost.shown(old));
        assertFalse("the picker offers " + old, mHost.picker().contains("=" + old.getName() + " "));
    }

    @Test public void renamedBeforeAScanLooksForItsRow() throws Exception {
        File photo = mHost.plant();
        mHost.scanWhile(photo, () -> mHost.rename(photo, "Download/moved.jpg"), null);
        leftNoRowAt(photo);
        isPhoto(at("Download/moved.jpg"));
        switchRemovesOnly(at("Download/moved.jpg"));
    }

    @Test public void renamedBeforeAScanWritesItsRow() throws Exception {
        File photo = mHost.plant();
        assertTrue(photo.setLastModified(1_000_000_000_000L)); // or the scan writes nothing
        mHost.scanWhile(photo, null, () -> mHost.rename(photo, "Download/moved.jpg"));
        leftNoRowAt(photo);
        isPhoto(at("Download/moved.jpg"));
        switchRemovesOnly(at("Download/moved.jpg"));
    }

    @Test public void rowOfAnAppWithoutItsFileStays() throws Exception {
        long size = mHost.plant().length();
        Uri added = mHost.as(RealProvider.SPY, "org.spy", () -> {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, "coming.jpg");
            values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            return mHost.provider.insert(Uri.parse("content://media/external_primary/images/media"), values);
        });
        // Also when it has the size of the photo: only a scan writes a row for a file that it saw.
        mHost.db(db -> {
            db.execSQL("UPDATE files SET _size=" + size + " WHERE _id=" + added.getLastPathSegment());
            return null;
        });
        mHost.idle();
        String path = mHost.db(db -> android.database.DatabaseUtils.stringForQuery(db, "SELECT _data FROM files WHERE _id=?",
                new String[] {added.getLastPathSegment()}));
        assertTrue(path, path.endsWith("coming.jpg"));
        assertFalse("the app has not written it yet", new File(path).exists());
    }

    /** What an app is answered that adds files with these names, or at these paths; the numbers differ each time. */
    private List<String> answersToAdding(String... names) throws Exception {
        List<String> answers = new java.util.ArrayList<>();
        for (String name : names) {
            for (boolean asPath : new boolean[] {false, true}) {
                android.content.ContentValues values = new android.content.ContentValues();
                if (asPath) {
                    values.put(MediaStore.MediaColumns.DATA, at("Pictures").getPath() + "/" + name);
                } else {
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                }
                values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
                answers.add(mHost.as(RealProvider.SPY, "org.spy", () -> {
                    try {
                        Uri added = mHost.provider.insert(Uri.parse("content://media/external_primary/images/media"), values);
                        mHost.provider.delete(added, null, null);
                        return "added";
                    } catch (RuntimeException e) {
                        return e.toString();
                    }
                }));
            }
        }
        return answers;
    }

    /** An app chooses its names: one that is no path on this disk must not tell that there is a photo. */
    @Test public void nameThatIsNoPathIsAnsweredAsWithoutThePhoto() throws Exception {
        String[] names = {"a\uD800b.jpg", "\uDC00.jpg", "a\uD800", "a\0b.jpg", "a\uFFFFb.jpg", "ordinary.jpg"};
        List<String> without = answersToAdding(names);
        System.out.println("PROBE without the photo " + without);
        mHost.plant();
        assertEquals(without, answersToAdding(names));
    }

    @Test public void copyIsAnOrdinaryFile() throws Exception {
        File photo = mHost.plant();
        File copy = mHost.file("Pictures/copy.jpg", Files.readAllBytes(photo.toPath()));
        isOwn(copy);
        isPhoto(photo);
        switchRemovesOnly(photo);
    }

    @Test public void copyWhileThePhotoWasMovedOnDisk() throws Exception {
        File photo = mHost.plant();
        File moved = mHost.renameOnDisk(photo, "Documents/moved.jpg");
        mHost.file("Pictures/copy.jpg", Files.readAllBytes(moved.toPath()));
        mHost.idle();
        isPhoto(moved);
        isOwn(at("Pictures/copy.jpg"));
        switchRemovesOnly(moved);
    }

    @Test public void copyInTheFolderOfAnAppIsNoDecoy() throws Exception {
        File photo = mHost.plant();
        File copy = at("Android/data/org.spy/files/copy.jpg");
        copy.getParentFile().mkdirs();
        Files.copy(photo.toPath(), copy.toPath());
        Files.delete(photo.toPath());
        mHost.scan(photo);
        assertNull(mHost.path());
        // The next word plants a new one that can be opened, and the switch leaves the copy.
        File again = mHost.plant();
        isPhoto(again);
        mHost.arm(false, true);
        assertFalse(again.exists());
        assertTrue(copy.exists());
    }

    @Test public void anotherFileWithTheNumberOfTheDeletedPhoto() throws Exception {
        File photo = mHost.plant();
        long number = mHost.told().getLong(TripwireBait.EXTRA_FILE);
        Files.delete(photo.toPath());
        mHost.scan(photo);
        HostOs.NUMBERS.put(at("Pictures/new.jpg").getPath(), number);
        File own = mHost.file("Pictures/new.jpg", new byte[(int) mHost.told().getLong(TripwireBait.EXTRA_SIZE)]);
        isOwn(own);
        HostOs.NUMBERS.put(photo.getPath(), number);
        File there = mHost.file("DCIM/Camera/" + photo.getName(), new byte[] {4});
        isOwn(there);
        switchRemovesOnly(null);
    }

    @Test public void anotherFileWrittenAtThePlaceOfTheDeletedPhoto() throws Exception {
        File photo = mHost.plant();
        Files.delete(photo.toPath());
        File own = mHost.file("DCIM/Camera/" + photo.getName(), new byte[] {4});
        isOwn(own);
        switchRemovesOnly(null);
    }

    /** An editor that writes a new file and renames it over the photo: the owner's work, not the photo. */
    @Test public void savedOverByAnEditor() throws Exception {
        File photo = mHost.plant();
        File saved = mHost.file("DCIM/Camera/.tmp.jpg", new byte[] {4, 4});
        mHost.renameOnDisk(saved, "DCIM/Camera/" + photo.getName());
        mHost.scan(saved);
        mHost.scan(photo);
        isOwn(photo);
    }

    @Test public void editedInPlaceThenMovedOnDisk() throws Exception {
        File photo = mHost.plant();
        byte[] content = Files.readAllBytes(photo.toPath());
        content[content.length - 1] ^= 1;
        Files.write(photo.toPath(), content, StandardOpenOption.WRITE);
        photo.setLastModified(1_000_000_000_000L);
        mHost.scan(photo);
        isPhoto(photo);
        File moved = mHost.renameOnDisk(photo, "Pictures/moved.jpg");
        mHost.scan(photo);
        mHost.scan(moved);
        isPhoto(moved);
        switchRemovesOnly(moved);
    }

    @Test public void renamedByAnAppThroughMediaStore() throws Exception {
        File photo = mHost.plant();
        String id = mHost.rows(RealProvider.SPY, "org.spy", MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "_id").stream()
                .map(Long::parseLong).max(Long::compare).get().toString();
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("_display_name", "b.jpg");
        values.put("relative_path", "Pictures/");
        assertEquals(1, provider(values, id));
        assertFalse(photo.exists());
        isPhoto(at("Pictures/b.jpg"));
    }

    private int provider(android.content.ContentValues values, String id) throws Exception {
        int count = mHost.as(RealProvider.SPY, "org.spy", () -> mHost.provider.update(Uri.parse("content://media/external_primary/images/media/" + id), values, null));
        mHost.idle();
        return count;
    }

    @Test public void restartKeepsAllStates() throws Exception {
        File photo = mHost.plant();
        mHost = new RealProvider(false);
        isPhoto(photo);
        File moved = mHost.renameOnDisk(photo, "Pictures/a.jpg");
        mHost = new RealProvider(false);
        mHost.arm(true, false);
        isPhoto(moved);
        byte[] content = Files.readAllBytes(moved.toPath());
        Files.delete(moved.toPath());
        mHost.scan(moved);
        assertNull(mHost.path());
        mHost = new RealProvider(false);
        File back = mHost.file("DCIM/Camera/" + photo.getName(), content);
        isPhoto(back);
        mHost = new RealProvider(false);
        switchRemovesOnly(back);
    }

    @Test public void diedBetweenTheWriteAndTheRecord() throws Exception {
        File photo = mHost.plant();
        mHost.context.createDeviceProtectedStorageContext().getSharedPreferences("oblivios_tripwire", 0).edit()
                .remove("id").remove("number").remove("size").remove("sha256").commit();
        mHost = new RealProvider(false);
        assertFalse("hidden", mHost.shown(photo));
        assertTrue("counted", mHost.counts(photo));
        mHost.arm(true, false);
        assertNotNull(mHost.told().getString("sha256"));
        File moved = mHost.renameOnDisk(photo, "Pictures/a.jpg");
        mHost.scan(photo);
        mHost.scan(moved);
        isPhoto(moved);
    }

    @Test public void diedBeforeTheWrite() throws Exception {
        mHost.context.createDeviceProtectedStorageContext().getSharedPreferences("oblivios_tripwire", 0).edit()
                .putString("path", at("DCIM/Camera/IMG_1.jpg").getPath()).commit();
        mHost = new RealProvider(false);
        File photo = mHost.plant();
        isPhoto(photo);
        assertEquals(1, new File(RealProvider.ROOT, "DCIM/Camera").list().length);
    }

    /** TW3-REV-59. */
    @Test public void lockedFolderOfAnAppStopsNothing() throws Exception {
        File photo = mHost.plant();
        Path locked = Files.createDirectories(at("Android/data/org.spy").toPath());
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try {
            Files.delete(photo.toPath());
            mHost.scan(photo);
            assertNull("lost", mHost.path());
            assertNotNull("confirmed", mHost.arm(false, true));
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }

    /** TW3-REV-59: the folder of all apps is not in the hands of one. */
    @Test public void lockedRootOfTheAppFoldersIsAFailure() throws Exception {
        File photo = mHost.plant();
        Path locked = Files.createDirectories(at("Android/data").toPath());
        File moved = at("Android/data/moved.jpg");
        Files.move(photo.toPath(), moved.toPath());
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try {
            mHost.scan(photo);
            assertEquals("still known", photo.getPath(), mHost.path());
            assertNull("not confirmed", mHost.arm(false, true));
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
        assertNotNull("confirmed", mHost.arm(false, true));
        assertFalse(moved.exists());
    }

    @Test public void readFailureKeepsWhatIsKnown() throws Exception {
        File photo = mHost.plant();
        HostOs.FAILS.put(photo.getPath(), android.system.OsConstants.EIO);
        assertTrue("counted", mHost.counts(photo));
        assertFalse("hidden", mHost.shown(photo));
        assertNull("not confirmed", mHost.arm(false, true));
        HostOs.FAILS.clear();
        isPhoto(photo);
        switchRemovesOnly(photo);
    }

    @Test public void copyDoesNotTakeThePlaceOfAnUnreadablePhoto() throws Exception {
        File photo = mHost.plant();
        byte[] content = Files.readAllBytes(photo.toPath());
        HostOs.FAILS.put(photo.getPath(), android.system.OsConstants.EIO);
        File copy = mHost.file("Pictures/copy.jpg", content);
        HostOs.FAILS.clear();
        isPhoto(photo);
        isOwn(copy);
    }

    @Test public void unmountedVolume() throws Exception {
        File photo = mHost.plant();
        org.robolectric.shadows.ShadowEnvironment.setExternalStorageState(RealProvider.ROOT, "unmounted");
        mHost.arm(true, false);
        assertEquals("nothing is planted twice", photo.getPath(), mHost.path());
        assertNull("not confirmed", mHost.arm(false, true));
        org.robolectric.shadows.ShadowEnvironment.setExternalStorageState(RealProvider.ROOT, "mounted");
        isPhoto(photo);
    }

    /** TW3-REV-68 and the picker's other doors. */
    @Test public void pickerNeverShowsIt() throws Exception {
        String before = mHost.picker();
        assertTrue(before, before.contains("own.jpg") || before.contains("media_count"));
        File photo = mHost.plant();
        assertEquals(before, mHost.picker());
        File moved = mHost.rename(photo, "Download/a.jpg");
        assertEquals(before, mHost.picker());
        mHost.scan(moved);
        assertEquals(before, mHost.picker());
        mHost.rename(moved, "Movies/a.mp4");
        assertEquals(before, mHost.picker());
    }

    @Test public void memberOfAPlaylist() throws Exception {
        File list = mHost.file("Music/list.m3u", "own.mp3\na.mp3\n".getBytes());
        File photo = mHost.plant();
        mHost.rename(photo, "Music/a.mp3");
        list.setLastModified(1_000_000_000_000L);
        mHost.scan(list);
        String id = mHost.rows(RealProvider.SPY, "org.spy", Uri.parse("content://media/external/audio/playlists"), "_id").get(0);
        Uri members = Uri.parse("content://media/external/audio/playlists/" + id + "/members");
        assertEquals(2, mHost.rows(RealProvider.SPY, "org.spy", members, "audio_id").size());
        assertEquals(1, mHost.rows(RealProvider.GALLERY, "org.gallery", members, "audio_id").size());
    }

    @Test public void thumbnailRows() throws Exception {
        mHost.plant();
        long id = mHost.db(db -> android.database.DatabaseUtils.longForQuery(db, "SELECT MAX(_id) FROM images", null));
        mHost.db(db -> {
            db.execSQL("INSERT INTO thumbnails(_data,image_id,kind) VALUES('/t1'," + id + ",1)");
            db.execSQL("INSERT INTO thumbnails(_data,kind) VALUES('/t2',1)");
            db.execSQL("INSERT INTO videothumbnails(_data,video_id,kind) VALUES('/t3'," + id + ",1)");
            return null;
        });
        for (String[] kind : new String[][] {{"images/thumbnails", "2", "1"}, {"video/thumbnails", "1", "0"}}) {
            Uri uri = Uri.parse("content://media/external/" + kind[0]);
            assertEquals(Integer.parseInt(kind[1]), mHost.rows(RealProvider.SPY, "org.spy", uri, "_id").size());
            assertEquals(Integer.parseInt(kind[2]), mHost.rows(RealProvider.GALLERY, "org.gallery", uri, "_id").size());
        }
    }

    /** Asking by the id of the photo is asking by an id that is not used. */
    @Test public void genresOfTheIdOfThePhoto() throws Exception {
        mHost.rename(mHost.plant(), "Music/a.mp3");
        long id = mHost.db(db -> android.database.DatabaseUtils.longForQuery(db, "SELECT MAX(_id) FROM audio", null));
        mHost.db(db -> {
            db.execSQL("UPDATE files SET genre='x', genre_id=5 WHERE media_type=2");
            return null;
        });
        Uri uri = Uri.parse("content://media/external/audio/media/" + id + "/genres");
        assertEquals(1, mHost.rows(RealProvider.SPY, "org.spy", uri, "_id").size());
        assertEquals(0, mHost.rows(RealProvider.GALLERY, "org.gallery", uri, "_id").size());
        assertEquals(1, mHost.rows(RealProvider.GALLERY, "org.gallery", Uri.parse("content://media/external/audio/genres"), "_id").size());
    }

    /** A hidden app writes to all rows that it can name: the photo is none of them. */
    @Test public void writesOfAHiddenApp() throws Exception {
        File photo = mHost.plant();
        assertEquals(0, (int) mHost.as(RealProvider.GALLERY, "org.gallery", () -> mHost.provider.delete(
                Uri.parse("content://media/external/file"), "_data=?", new String[] {photo.getPath()})));
        assertTrue(photo.exists());
        isPhoto(photo);
    }

    /** A thumbnail shows the picture as an open does, by whichever address the row is named. */
    @Test public void everyThumbnailIsCounted() throws Exception {
        File photo = mHost.plant();
        String[][] places = {{"DCIM/Camera/a.jpg", "images/media", "file"}, {"Download/a.jpg", "downloads", "images/media", "file"},
                {"Movies/a.mp4", "video/media", "file"}, {"Music/a.mp3", "audio/media", "file"}};
        for (String[] place : places) {
            File old = photo;
            // On disk: a scan marks a file in Download as a download, a rename by an app does not.
            photo = mHost.renameOnDisk(old, place[0]);
            mHost.scan(old);
            mHost.scan(photo);
            String path = photo.getPath();
            long id = mHost.db(db -> android.database.DatabaseUtils.longForQuery(db, "SELECT _id FROM files WHERE _data=?", new String[] {path}));
            for (int i = 1; i < place.length; i++) {
                Uri uri = Uri.parse("content://media/external/" + place[i] + "/" + id);
                assertTrue(place[0] + " by " + uri, mHost.countsThumbnail(uri));
            }
        }
        File own = mHost.file("Download/own.jpg", new byte[] {1, 2});
        long id = mHost.db(db -> android.database.DatabaseUtils.longForQuery(db, "SELECT _id FROM files WHERE _data=?", new String[] {own.getPath()}));
        assertTrue("an own file", !mHost.countsThumbnail(Uri.parse("content://media/external/downloads/" + id)));
    }

    /** What the gallery is shown at the moment that a changed row is committed and not looked at yet. */
    private List<String> shownMeanwhile(RealProvider.Step change) throws Exception {
        java.util.concurrent.atomic.AtomicReference<List<String>> shown = new java.util.concurrent.atomic.AtomicReference<>();
        HostOs.sMeanwhile = new HostOs.Meanwhile("rowWritten", () -> {
            try {
                shown.set(mHost.all());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        change.run();
        assertNull("the moment came", HostOs.sMeanwhile);
        assertNotNull("the gallery was answered", shown.get());
        return shown.get();
    }

    @Test public void hiddenWhileItIsPlanted() throws Exception {
        List<String> shown = shownMeanwhile(mHost::plant);
        assertTrue("" + shown, shown.contains(at("Pictures/own.jpg").getPath()));
        assertTrue("" + shown, shown.stream().noneMatch(f -> f.contains("/IMG_")));
    }

    @Test public void hiddenWhileItIsRenamed() throws Exception {
        File photo = mHost.plant();
        List<String> shown = shownMeanwhile(() -> mHost.rename(photo, "Pictures/a.jpg"));
        assertTrue("" + shown, shown.contains(at("Pictures/own.jpg").getPath()));
        assertTrue("" + shown, !shown.contains(at("Pictures/a.jpg").getPath()));
    }

    /** TW3-REV-63: a search finds the photo at its new place while a file at the old one is looked at. */
    @Test public void foundElsewhereWhileItsOldPlaceIsLookedAt() throws Exception {
        File photo = mHost.plant();
        String moved = at("Pictures/moved.jpg").getPath();
        java.util.concurrent.Semaphore searches = new java.util.concurrent.Semaphore(0);
        Runnable hold = searches::acquireUninterruptibly;
        com.android.modules.utils.BackgroundThread.getHandler().post(hold);
        String told;
        try {
            Files.move(photo.toPath(), Path.of(moved));
            mHost.provider.scanFile(photo, com.android.providers.media.scan.MediaScanner.REASON_DEMAND);
            Files.write(photo.toPath(), new byte[] {1, 2, 3});
            // The name of the look in the code before 0031 and since. One search is let through; the next one waits, so it
            // does not make up for what is lost.
            HostOs.sMeanwhile = new HostOs.Meanwhile("isPictureAt|isPicture", () -> {
                com.android.modules.utils.BackgroundThread.getHandler().post(hold);
                searches.release();
                for (int i = 0; i < 500 && !moved.equals(mHost.path()); i++) {
                    java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);
                }
            });
            mHost.provider.scanFile(photo, com.android.providers.media.scan.MediaScanner.REASON_DEMAND);
            assertNull("the moment came", HostOs.sMeanwhile);
            told = mHost.path();
        } finally {
            searches.release(2);
        }
        assertEquals(moved, told);
        mHost.idle();
        isPhoto(new File(moved));
        assertTrue("the own file", mHost.shown(photo));
    }

    /** TW3-REV-70: what was known of the photo is older than the files when the process died before it was kept. */
    @Test public void diedBeforeTheSearch() throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        mHost = mHost.dieAfter(() -> mHost.rename(own, "DCIM/Camera/" + photo.getName()));
        assertTrue("shown at once", mHost.shown(photo));
        mHost.idle();
        assertTrue("shown", mHost.shown(photo));
        assertTrue("not counted", !mHost.counts(photo));
        assertNotNull(mHost.arm(false, true));
        assertTrue("the switch leaves it", photo.exists());
    }

    @Test public void diedAfterAnotherFileTookThePath() throws Exception {
        File photo = mHost.plant();
        mHost = mHost.dieAfter(() -> {
            Files.delete(photo.toPath());
            mHost.scan(photo);
            mHost.file("DCIM/Camera/" + photo.getName(), new byte[] {4, 4});
        });
        assertTrue("shown at once", mHost.shown(photo));
        mHost.idle();
        assertTrue("shown", mHost.shown(photo));
        assertTrue("not counted", !mHost.counts(photo));
    }

    /** The death comes between the rename on disk and the word of the database. */
    @Test public void diedInTheMiddleOfARename() throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        mHost = mHost.dieAfter(() -> mHost.renameOnDisk(own, "DCIM/Camera/" + photo.getName()));
        mHost.idle();
        assertTrue("shown", mHost.shown(photo));
        File next = mHost.plant();
        mHost = mHost.dieAfter(() -> mHost.renameOnDisk(next, "Pictures/a.jpg"));
        mHost.idle();
        isPhoto(at("Pictures/a.jpg"));
    }

    @Test public void diedAfterTheRenameOfThePhoto() throws Exception {
        File photo = mHost.plant();
        mHost = mHost.dieAfter(() -> mHost.rename(photo, "Pictures/a.jpg"));
        assertTrue("hidden at once", !mHost.shown(at("Pictures/a.jpg")));
        mHost.idle();
        isPhoto(at("Pictures/a.jpg"));
    }

    @Test public void diedAfterThePhotoCameBack() throws Exception {
        File photo = mHost.plant();
        byte[] content = Files.readAllBytes(photo.toPath());
        Files.delete(photo.toPath());
        mHost.scan(photo);
        assertNull(mHost.path());
        mHost = mHost.dieAfter(() -> mHost.file("Pictures/back.jpg", content));
        assertTrue("hidden at once", !mHost.shown(at("Pictures/back.jpg")));
        mHost.idle();
        isPhoto(at("Pictures/back.jpg"));
    }

    /** The picker holds the row of the own file, which is now the row of the photo: it has to be told that the row is gone. */
    @Test public void diedAfterThePhotoTookTheRowOfAFile() throws Exception {
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        File photo = mHost.plant();
        Picker picker = new Picker();
        picker.sync(mHost);
        assertTrue("offered", picker.offers(mHost).contains(own.getPath()));
        mHost = mHost.dieAfter(() -> {
            mHost.renameOnDisk(photo, "Pictures/own2.jpg");
            mHost.scan(photo);
            mHost.scan(own);
        });
        mHost.idle();
        picker.sync(mHost);
        assertTrue("not offered", !picker.offers(mHost).contains(own.getPath()));
        isPhoto(own);
    }

    /** A copy takes the place of a photo that is destroyed, also when the process died before it searched. */
    @Test public void diedWhileACopyIsAllThatIsLeft() throws Exception {
        File photo = mHost.plant();
        File copy = mHost.file("Pictures/copy.jpg", Files.readAllBytes(photo.toPath()));
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        mHost = mHost.dieAfter(() -> mHost.rename(own, "DCIM/Camera/" + photo.getName()));
        mHost.idle();
        assertTrue("shown", mHost.shown(photo));
        isPhoto(copy);
    }

    /** Written again with the same content, opened, edited by the app that opened it, and dead. */
    @Test public void diedAfterAnEditOfARewrittenPhoto() throws Exception {
        File photo = mHost.plant();
        byte[] content = Files.readAllBytes(photo.toPath());
        File other = new File(photo.getParentFile(), "x.tmp");
        Files.write(other.toPath(), content);
        Files.move(other.toPath(), photo.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        mHost = mHost.dieAfter(() -> {
            assertTrue("counted", mHost.counts(photo));
            Files.write(photo.toPath(), new byte[3], java.nio.file.StandardOpenOption.APPEND);
        });
        mHost.idle();
        isPhoto(photo);
    }

    /** A volume that says it is there and is not yet: nothing is said to be gone. */
    @Test public void theRootIsNotThereYet() throws Exception {
        File photo = mHost.plant();
        File away = new File(RealProvider.ROOT.getParentFile(), "away");
        Files.move(RealProvider.ROOT.toPath(), away.toPath());
        // As on a phone, nobody can make the missing folder.
        assertTrue(RealProvider.ROOT.getParentFile().setWritable(false));
        try {
            mHost = new RealProvider(false);
            mHost.idle();
        } finally {
            assertTrue(RealProvider.ROOT.getParentFile().setWritable(true));
            Files.move(away.toPath(), RealProvider.ROOT.toPath());
        }
        assertEquals(photo.getPath(), mHost.path());
        isPhoto(photo);
    }
}
