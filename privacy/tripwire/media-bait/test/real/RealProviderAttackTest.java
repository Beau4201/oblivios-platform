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
        // Files knows a photo that was renamed by its number.
        assertEquals("told to Files", Files.getAttribute(file.toPath(), "unix:ino"), mHost.told().getLong(TripwireBait.EXTRA_FILE));
    }

    private long row(File file) {
        return mHost.db(db -> android.database.DatabaseUtils.longForQuery(db, "SELECT _id FROM files WHERE _data=?", new String[] {file.getPath()}));
    }

    private void edit(File file) throws Exception {
        Files.write(file.toPath(), new byte[] {1, 2, 3}, StandardOpenOption.APPEND);
    }

    private static List<String> camera() {
        String[] names = at("DCIM/Camera").list();
        return names == null ? List.of() : List.of(names);
    }

    private android.content.SharedPreferences record() {
        return mHost.context.createDeviceProtectedStorageContext().getSharedPreferences("oblivios_tripwire", 0);
    }

    /** Runs a step while nobody may look into this folder or file, or write into it. */
    private static void locked(File file, String mode, RealProvider.Step step) throws Exception {
        java.util.Set<java.nio.file.attribute.PosixFilePermission> before = Files.getPosixFilePermissions(file.toPath());
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(mode));
        try {
            step.run();
        } finally {
            Files.setPosixFilePermissions(file.toPath(), before);
        }
    }

    /** Does something on a thread of its own, and goes on when that is done or waits for the database. */
    private static Thread beside(RealProvider.Step step) {
        Thread thread = new Thread(() -> {
            try {
                step.run();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        thread.start();
        try {
            thread.join(1_000);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        return thread;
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

    /**
     * A scan that had read the photo writes a row for a file that is gone, as for any file. That row stays until the next scan of
     * its folder (owner, 2026-12-26, for TW3-REV-71, -75 and -78): a clean-up of it hid files of the owner. Then no list names
     * the place.
     */
    private void leftNoRowAt(File old) throws Exception {
        assertFalse(old.exists());
        mHost.scan(old);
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

    /** TW3-REV-75: the switch goes off while a scan has read the photo, which then writes the row of a file that is gone. */
    @Test public void switchedOffBeforeAScanLooksForItsRow() throws Exception {
        File photo = mHost.plant();
        mHost.scanWhile(photo, () -> assertNotNull("confirmed", mHost.arm(false, true)), null);
        leftNoRowAt(photo);
        assertNull(mHost.path());
    }

    /** As above, and the switch goes on again: what is known by then is another photo. */
    @Test public void switchedOffAndOnBeforeAScanLooksForItsRow() throws Exception {
        File photo = mHost.rename(mHost.plant(), "Pictures/first.jpg");
        edit(photo); // on this host every planted photo has the same size
        mHost.scan(photo);
        mHost.idle();
        mHost.scanWhile(photo, () -> {
            assertNotNull("confirmed", mHost.arm(false, true));
            mHost.plant();
        }, null);
        leftNoRowAt(photo);
        isPhoto(new File(mHost.path()));
    }

    /** An app deletes the photo while a scan has read it, and the owner opens the page, which plants another one. */
    @Test public void deletedAndPlantedAgainBeforeAScanLooksForItsRow() throws Exception {
        File photo = mHost.rename(mHost.plant(), "Pictures/first.jpg");
        edit(photo);
        mHost.scan(photo);
        mHost.idle();
        mHost.scanWhile(photo, () -> {
            assertTrue(photo.delete());
            mHost.plant();
        }, null);
        leftNoRowAt(photo);
        isPhoto(new File(mHost.path()));
    }

    /** TW3-REV-78: the row that an app adds at a place of the photo, before it writes its file, is not one of a scan. */
    @Test public void rowOfAnAppAtThePlaceOfThePhotoStays() throws Exception {
        File photo = mHost.plant();
        assertNotNull("confirmed", mHost.arm(false, true));
        Uri added = mHost.as(RealProvider.SPY, "org.spy", () -> {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(MediaStore.MediaColumns.DATA, photo.getPath());
            values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            return mHost.provider.insert(Uri.parse("content://media/external_primary/images/media"), values);
        });
        mHost.idle();
        assertFalse("the app has not written it yet", photo.exists());
        assertEquals("the row of the app", Long.parseLong(added.getLastPathSegment()), row(photo));
    }

    /** An own file that goes while it is scanned leaves its row until the next scan, as without Tripwire. */
    @Test public void ownFileThatWentWhileItWasScannedIsAsBefore() throws Exception {
        assertNotNull(mHost.plant());
        File own = at("Pictures/went.jpg");
        Files.write(own.toPath(), new byte[] {1, 2, 3});
        mHost.scanWhile(own, () -> assertTrue(own.delete()), null);
        assertTrue("the row of the scan", mHost.shown(own));
    }

    /** A place that the photo had, where a scan has just written the row of an own file that is not there at this moment. */
    private File rowWithoutItsFile(Step then) throws Exception {
        File place = mHost.plant();
        mHost.rename(place, "Download/moved.jpg");
        mHost.idle();
        Files.write(place.toPath(), new byte[] {1, 2, 3});
        File away = at("Download/away.tmp");
        mHost.beforeTheBackground(() -> {
            mHost.scanWhile(place, () -> Files.move(place.toPath(), away.toPath()), null);
            assertTrue("the row of the scan", row(place) > 0);
            then.run(place, away);
        });
        return place;
    }

    private interface Step {
        void run(File place, File away) throws Exception;
    }

    /** TW3-REV-79: the owner's file is moved with its row before the row at the old place is cleaned up. */
    @Test public void rowThatMovedWithItsFileStays() throws Exception {
        File own = at("Pictures/own.jpg");
        File place = rowWithoutItsFile((from, away) -> {
            Files.move(away.toPath(), from.toPath());
            long row = row(from);
            mHost.rename(from, "Pictures/own.jpg");
            assertEquals("the same row", row, row(own));
        });
        assertTrue(own.exists());
        assertTrue("the moved file left the gallery", mHost.shown(own));
        leftNoRowAt(place);
        isPhoto(at("Download/moved.jpg"));
    }

    /** TW3-REV-79: a rename that is halfway has the file away from its place, and puts it back when it fails. */
    @Test public void rowOfAFileThatCameBackStays() throws Exception {
        Thread[] halfway = new Thread[1];
        File place = rowWithoutItsFile((from, away) -> {
            java.util.concurrent.CountDownLatch open = new java.util.concurrent.CountDownLatch(1);
            halfway[0] = new Thread(() -> mHost.provider.getDatabaseHelper(DatabaseHelper.EXTERNAL_DATABASE_NAME).get().runWithTransaction(db -> {
                open.countDown();
                try {
                    Thread.sleep(1_000); // the clean-up starts meanwhile
                    return Files.move(away.toPath(), from.toPath());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
            halfway[0].start();
            open.await();
        });
        halfway[0].join();
        mHost.idle();
        assertTrue(place.exists());
        assertTrue("the file that came back left the gallery", mHost.shown(place));
    }

    /**
     * An app moves this file to Pictures/mine.jpg through MediaStore, which renames it first and changes its row later: what waits
     * for the background, which is held, runs in between.
     */
    private Thread movesThroughMediaStore(File from) throws Exception {
        return movesThroughMediaStore(from, () -> {});
    }

    /** As above, with this step in between as well. */
    private Thread movesThroughMediaStore(File from, RealProvider.Step between) throws Exception {
        java.util.concurrent.CountDownLatch renamed = new java.util.concurrent.CountDownLatch(1);
        Uri uri = Uri.parse("content://media/external_primary/images/media/" + row(from));
        HostOs.sMeanwhile = new HostOs.Meanwhile("updateInternal", true, () -> {
            renamed.countDown();
            try {
                between.run();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            com.android.modules.utils.BackgroundThread.getHandler().post(done::countDown);
            try {
                done.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        Thread move = new Thread(() -> {
            try {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/");
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, "mine.jpg");
                mHost.as(RealProvider.GALLERY, "org.gallery", () -> mHost.provider.update(uri, values, null, null));
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                renamed.countDown();
            }
        });
        move.start();
        renamed.await();
        return move;
    }

    private void movedToMine(File from, Thread move) throws Exception {
        move.join();
        mHost.idle();
        assertFalse(from.exists());
        assertTrue(at("Pictures/mine.jpg").exists());
        assertTrue("the moved file left the gallery", mHost.shown(at("Pictures/mine.jpg")));
    }

    /** TW3-REV-80: nothing drops the row of an own file because the file is not at its place at this moment. */
    @Test public void rowOfAFileThatMediaStoreMovesStays() throws Exception {
        Thread[] move = new Thread[1];
        File place = rowWithoutItsFile((from, away) -> {
            Files.move(away.toPath(), from.toPath());
            move[0] = movesThroughMediaStore(from);
        });
        movedToMine(place, move[0]);
    }

    /** TW3-REV-81: the place that the photo left is looked at while MediaStore moves an own file away from there. */
    @Test public void rowOfAFileThatMediaStoreMovesFromTheOldPlaceStays() throws Exception {
        Thread[] move = new Thread[1];
        long[] row = new long[1];
        File photo = mHost.plant();
        mHost.beforeTheBackground(() -> {
            mHost.rename(photo, "Download/moved.jpg");
            Files.write(photo.toPath(), new byte[] {1, 2, 3});
            mHost.scanQuietly(photo);
            row[0] = row(photo);
            move[0] = movesThroughMediaStore(photo);
        });
        movedToMine(photo, move[0]);
        assertEquals("the same row, with its favourite mark", row[0], row(at("Pictures/mine.jpg")));
    }

    /**
     * TW3-REV-82: the decoy has seen the own file at the place that the photo left, and its scan waits for another one in that
     * folder while MediaStore moves the file.
     */
    @Test public void rowOfAFileThatMediaStoreMovesWhileTheDecoyWaitsToScanStays() throws Exception {
        File photo = mHost.plant();
        File other = at("DCIM/Camera/other.jpg");
        Files.write(other.toPath(), new byte[] {5});
        java.util.concurrent.CountDownLatch scanning = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch renamed = new java.util.concurrent.CountDownLatch(1);
        Thread[] threads = new Thread[2];
        mHost.beforeTheBackground(() -> {
            mHost.rename(photo, "Download/moved.jpg");
            Files.write(photo.toPath(), new byte[] {1, 2, 3});
            mHost.scanQuietly(photo);
            threads[0] = new Thread(() -> mHost.scannedWhile(other, () -> {
                scanning.countDown();
                renamed.await();
            }, null, () -> mHost.scanQuietly(other)));
            threads[0].start();
            scanning.await();
            threads[1] = new Thread(() -> {
                try {
                    Thread decoy = com.android.modules.utils.BackgroundThread.getHandler().getLooper().getThread();
                    while (java.util.Arrays.stream(decoy.getStackTrace()).noneMatch(f -> f.getMethodName().equals("acquireDirectoryLock"))) {
                        Thread.sleep(10);
                    }
                    movesThroughMediaStore(photo, renamed::countDown).join();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            threads[1].start();
        });
        threads[0].join();
        movedToMine(photo, threads[1]);
        isPhoto(at("Download/moved.jpg"));
    }

    /** TW3-REV-83: another file took the place and the row of the photo while nothing ran, and MediaStore moves it at the start. */
    @Test public void rowOfAFileThatMediaStoreMovesAtTheStartStays() throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        Thread[] move = new Thread[1];
        mHost.beforeTheBackground(() -> {
            mHost.renameOnDisk(own, "DCIM/Camera/" + photo.getName());
            mHost = new RealProvider(false);
            move[0] = movesThroughMediaStore(photo);
        });
        movedToMine(photo, move[0]);
    }

    /** TW3-REV-84: a scan has read which row to delete, and MediaStore gives that row its new path before the delete. */
    @Test public void rowThatMediaStoreMovedBeforeAScanDeletesItStays() throws Exception {
        File own = mHost.file("Pictures/own.jpg", new byte[] {4, 4});
        long row = row(own);
        java.util.concurrent.CountDownLatch read = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch moved = new java.util.concurrent.CountDownLatch(1);
        Thread[] scan = new Thread[1];
        Thread move = movesThroughMediaStore(own, () -> {
            scan[0] = new Thread(() -> mHost.cleanedWhile(own, () -> {
                read.countDown();
                moved.await();
            }));
            scan[0].start();
            read.await();
        });
        move.join();
        assertEquals("the moment came", 0, read.getCount());
        moved.countDown();
        scan[0].join();
        movedToMine(own, move);
        assertEquals("the same row", row, row(at("Pictures/mine.jpg")));
    }

    /** The photo itself is what MediaStore moves while its row goes: it gets another one, and stays hidden and known. */
    @Test public void photoThatMediaStoreMovesWhileItsRowGoesStaysHidden() throws Exception {
        File photo = mHost.plant();
        movesThroughMediaStore(photo, () -> mHost.scanQuietly(photo)).join();
        mHost.idle();
        isPhoto(at("Pictures/mine.jpg"));
        assertFalse("the old place", mHost.all().contains(photo.getPath()));
    }

    /** An app deletes the file that another one is moving: nothing is shown that is not there. */
    @Test public void fileThatIsDeletedWhileMediaStoreMovesItIsNotShown() throws Exception {
        File own = mHost.file("Pictures/own.jpg", new byte[] {4, 4});
        File mine = at("Pictures/mine.jpg");
        movesThroughMediaStore(own, () -> {
            assertTrue(mine.delete());
            mHost.scanQuietly(own);
        }).join();
        mHost.idle();
        assertFalse(mHost.shown(own));
        assertFalse(mHost.shown(mine));
    }

    /** After the switch went off, a row that an app adds before it writes its file stays, also one of the size of the photo. */
    @Test public void rowOfAnAppStaysAfterTheSwitchWentOff() throws Exception {
        long size = mHost.plant().length();
        assertNotNull("confirmed", mHost.arm(false, true));
        String path = added(size);
        assertTrue(path, path.endsWith("coming.jpg"));
        assertFalse("the app has not written it yet", new File(path).exists());
    }

    /** The place that the photo left is scanned: the row of an own file that lay there for that moment goes with the next scan. */
    @Test public void ownFileLeavesTheOldPlaceWhileItIsScanned() throws Exception {
        ownFileLeaves(mHost.plant());
    }

    private void ownFileLeaves(File photo) throws Exception {
        File own = mHost.file("Pictures/own.jpg", new byte[] {1, 2, 3});
        mHost.scannedWhile(photo, () -> mHost.rename(photo, "Movies/own.jpg"), null, () -> mHost.beforeTheBackground(() -> {
            mHost.rename(photo, "Download/moved.jpg");
            mHost.rename(own, "DCIM/Camera/" + photo.getName());
        }));
        leftNoRowAt(photo);
        assertTrue("shown", mHost.shown(at("Movies/own.jpg")));
        isPhoto(at("Download/moved.jpg"));
    }

    @Test public void rowOfAnAppWithoutItsFileStays() throws Exception {
        String path = added(mHost.plant().length());
        assertTrue(path, path.endsWith("coming.jpg"));
        assertFalse("the app has not written it yet", new File(path).exists());
    }

    /** The path of a row that an app adds for a file of this size, which it has not written yet. */
    private String added(long size) throws Exception {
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
        return mHost.db(db -> android.database.DatabaseUtils.stringForQuery(db, "SELECT _data FROM files WHERE _id=?",
                new String[] {added.getLastPathSegment()}));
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

    /** Not the number of the photo: some disks give a freed one out again, and such a file is taken for the photo (ADR-522). */
    private static final long ANOTHER = 1;

    @Test public void anotherFileWrittenAtThePlaceOfTheDeletedPhoto() throws Exception {
        File photo = mHost.plant();
        Files.delete(photo.toPath());
        HostOs.NUMBERS.put(photo.getPath(), ANOTHER);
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
            HostOs.NUMBERS.put(photo.getPath(), ANOTHER);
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

    // --- who sees it, and who is reported ---

    /** The photo as a playlist: its members are those of a list that is not there. */
    @Test public void membersOfThePhotoAsAPlaylist() throws Exception {
        File list = mHost.rename(mHost.plant(), "Music/a.m3u");
        mHost.idle();
        long id = row(list);
        long own = row(at("Music/own.mp3"));
        mHost.db(db -> {
            db.execSQL("INSERT INTO audio_playlists_map(audio_id,playlist_id,play_order) VALUES(" + own + "," + id + ",1)");
            return null;
        });
        Uri members = Uri.parse("content://media/external/audio/playlists/" + id + "/members");
        assertEquals(1, mHost.rows(RealProvider.SPY, "org.spy", members, "audio_id").size());
        assertEquals(0, mHost.rows(RealProvider.GALLERY, "org.gallery", members, "audio_id").size());
    }

    /** The page of recent pictures of the system asks as this provider itself, which is shown every row. */
    @Test public void pageOfDocumentsNeverShowsIt() throws Exception {
        MediaDocumentsProvider page = new MediaDocumentsProvider();
        android.content.pm.ProviderInfo info = new android.content.pm.ProviderInfo();
        info.authority = MediaDocumentsProvider.AUTHORITY;
        info.exported = true;
        info.grantUriPermissions = true;
        info.readPermission = info.writePermission = android.Manifest.permission.MANAGE_DOCUMENTS;
        info.applicationInfo = mHost.context.getApplicationInfo();
        page.attachInfo(mHost.context, info);
        List<String> before = recent(page);
        assertTrue("" + before, before.contains("own.jpg"));
        File photo = mHost.plant();
        assertEquals(before, recent(page));
        assertTrue("this provider is shown it", mHost.rows(android.os.Process.myUid(), mHost.context.getPackageName(),
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "_data").contains(photo.getPath()));
    }

    private static List<String> recent(MediaDocumentsProvider page) throws Exception {
        List<String> names = new java.util.ArrayList<>();
        try (android.database.Cursor c = page.queryRecentDocuments("images_root", null, null, null)) {
            while (c.moveToNext()) {
                names.add(c.getString(c.getColumnIndexOrThrow(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)));
            }
        }
        java.util.Collections.sort(names);
        return names;
    }

    /** The answer for an app is kept; a new word of the system ends it, in both directions. */
    @Test public void appThatIsNamedLater() throws Exception {
        String photo = mHost.plant().getPath();
        Uri images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        assertTrue("shown", mHost.rows(RealProvider.SPY, "org.spy", images, "_data").contains(photo));
        mHost.arm(false, false, "org.spy");
        assertFalse("named", mHost.rows(RealProvider.SPY, "org.spy", images, "_data").contains(photo));
        mHost.arm(false, false);
        assertTrue("no longer named", mHost.rows(RealProvider.SPY, "org.spy", images, "_data").contains(photo));
    }

    /** The file system of a phone ignores code points that nobody sees, so this path opens the photo. */
    @Test public void openedByANameWithPointsThatNobodySees() throws Exception {
        File photo = mHost.plant();
        assertTrue(mHost.counts(new File(photo.getParent(), photo.getName().replace("IMG", "I\u200BMG"))));
        isPhoto(photo);
    }

    @Test public void openedByItsRow() throws Exception {
        File photo = mHost.plant();
        assertTrue("counted", mHost.countsOpen(Uri.parse("content://media/external/images/media/" + row(photo))));
        assertFalse("an own file", mHost.countsOpen(Uri.parse("content://media/external/images/media/" + row(at("Pictures/own.jpg")))));
    }

    /** A gallery of the system scans what it finds: that is no sign of an app that looks around. */
    @Test public void openByAnAppThatIsNotShownItIsNoSign() throws Exception {
        File photo = mHost.plant();
        assertEquals("a system app", 0, mHost.open(photo, mHost.newApp(android.content.pm.ApplicationInfo.FLAG_SYSTEM)));
        int named = mHost.newApp(0);
        mHost.arm(false, false, "org.spy" + named);
        assertEquals("a named app", 0, mHost.open(photo, named));
        assertEquals("another app", 1, mHost.open(photo, mHost.newApp(0)));
    }

    @Test public void oneSignInAMinute() throws Exception {
        File photo = mHost.plant();
        int uid = mHost.newApp(0);
        assertEquals(1, mHost.open(photo, uid));
        assertEquals("again", 0, mHost.open(photo, uid));
        assertEquals("another app", 1, mHost.open(photo, mHost.newApp(0)));
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(1));
        assertEquals("a minute later", 1, mHost.open(photo, uid));
    }

    /** A death before the id of the row was kept: the row is asked for before the first search of the next process. */
    @Test public void thumbnailBeforeItsRowIsKnown() throws Exception {
        long row = row(mHost.plant());
        record().edit().remove("id").commit();
        mHost.beforeTheBackground(() -> {
            RealProvider next = new RealProvider(false);
            assertTrue("counted", next.countsThumbnail(Uri.parse("content://media/external/images/media/" + row)));
            assertFalse("an own file", next.countsThumbnail(Uri.parse("content://media/external/images/media/" + row(at("Pictures/own.jpg")))));
        });
    }

    // --- where it is ---

    @Test public void switchedOffBeforeThePlantBegan() throws Exception {
        mHost.beforeTheBackground(() -> {
            mHost.arm(true, false);
            assertNotNull("confirmed", mHost.arm(false, true));
        });
        assertNull(mHost.path());
        assertEquals(List.of(), camera());
    }

    /** A photo that this process could not name after a death is not written. */
    @Test public void plantThatCannotBeRecorded() throws Exception {
        mHost.arm(false, false); // the list of apps is on disk, or nothing is planted for that reason
        File records = new File(mHost.context.createDeviceProtectedStorageContext().getDataDir(), "shared_prefs");
        locked(records, "r-xr-xr-x", () -> mHost.arm(true, false));
        assertEquals(List.of(), camera());
        assertNull(mHost.path());
        isPhoto(mHost.plant());
    }

    /** An unlock neither plants nor removes, and looks. */
    @Test public void movedOnDiskIsFoundAtTheUnlock() throws Exception {
        File photo = mHost.plant();
        File moved = mHost.renameOnDisk(photo, "Pictures/moved.jpg");
        mHost.arm(false, false);
        assertEquals(moved.getPath(), mHost.path());
        isPhoto(moved);
        leftNoRowAt(photo);
    }

    @Test public void movedOnDiskIsFoundByAnOpen() throws Exception {
        File photo = mHost.plant();
        File moved = mHost.renameOnDisk(photo, "Pictures/moved.jpg");
        assertTrue("counted", mHost.counts(moved));
        assertEquals(moved.getPath(), mHost.path());
        isPhoto(moved);
        leftNoRowAt(photo);
    }

    /** A rename moves the file before the database tells it: the photo keeps its row, by which an app knows it. */
    @Test public void lookedForInTheMiddleOfARename() throws Exception {
        File photo = mHost.plant();
        long row = row(photo);
        Thread[] page = new Thread[1];
        HostOs.sMeanwhile = new HostOs.Meanwhile("rename", true, () -> page[0] = beside(() -> mHost.configureQuietly(true, false)));
        File moved = mHost.rename(photo, "Pictures/a.jpg");
        assertNull("the moment came", HostOs.sMeanwhile);
        page[0].join();
        mHost.idle();
        assertEquals("its row", row, row(moved));
        isPhoto(moved);
        assertEquals("nothing else is planted", List.of(), camera());
    }

    /** An app that renames its file asks for it at once, and does not wait for a thread in the background. */
    @Test public void ownFileIsShownAsSoonAsItIsRenamedOverThePhoto() throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        mHost.beforeTheBackground(() -> {
            mHost.rename(own, "DCIM/Camera/" + photo.getName());
            assertTrue("shown", mHost.shown(photo));
        });
        isOwn(photo);
        assertNull(mHost.path());
    }

    /** The photo is renamed, and before the database tells it an own file lies at the new name: the row is that file's. */
    @Test public void ownFileTakesTheRowInTheMiddleOfARename() throws Exception {
        File photo = mHost.plant();
        File place = at("Pictures/a.jpg");
        HostOs.sMeanwhile = new HostOs.Meanwhile("rename", true, () -> beside(() -> {
            mHost.renameOnDisk(place, "Pictures/b.jpg");
            Files.write(place.toPath(), new byte[] {4, 4});
        }));
        mHost.rename(photo, "Pictures/a.jpg");
        assertNull("the moment came", HostOs.sMeanwhile);
        mHost.idle();
        assertTrue("shown", mHost.shown(place));
        isPhoto(at("Pictures/b.jpg"));
    }

    /** Photos of the camera have the name of their second, and the photo is written in one. */
    @Test public void photosOfTheCameraAreNotOverwritten() throws Exception {
        mHost.arm(false, false);
        java.text.SimpleDateFormat name = new java.text.SimpleDateFormat("'DCIM/Camera/IMG_'yyyyMMdd_HHmmss'.jpg'", java.util.Locale.US);
        long now = System.currentTimeMillis();
        for (int second = -1; second < 20; second++) {
            mHost.file(name.format(new java.util.Date(now + second * 1000)), new byte[] {4, 4});
        }
        File photo = mHost.plant();
        assertEquals(22, camera().size());
        for (File file : at("DCIM/Camera").listFiles()) {
            assertTrue(file.getName(), file.equals(photo) || file.length() == 2);
        }
        isPhoto(photo);
    }

    /** The name was free when it was chosen, and the camera takes a photo before the decoy is written. */
    @Test public void photoOfTheCameraIsTakenWhileThePhotoIsPlanted() throws Exception {
        mHost.arm(false, false);
        File[] taken = new File[1];
        android.content.SharedPreferences.OnSharedPreferenceChangeListener camera = (record, key) -> {
            if ("path".equals(key) && taken[0] == null) {
                taken[0] = new File(record.getString("path", null));
                try {
                    Files.write(taken[0].toPath(), new byte[] {4, 4});
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
            }
        };
        record().registerOnSharedPreferenceChangeListener(camera);
        mHost.configureQuietly(true, false);
        record().unregisterOnSharedPreferenceChangeListener(camera);
        mHost.idle();
        assertNotNull("the moment came", taken[0]);
        assertEquals("the photo of the camera is there", 2, taken[0].length());
        assertTrue("shown", mHost.shown(taken[0]));
        assertNull(mHost.path());
        isPhoto(mHost.plant());
        assertEquals(2, taken[0].length());
    }

    /** The switch has found the photo, and a file of the owner lies there before it is deleted. */
    @Test public void fileMovedOverThePhotoBeforeItIsDeleted() throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        HostOs.sMeanwhile = new HostOs.Meanwhile("delete", () -> beside(() -> mHost.renameOnDisk(own, "DCIM/Camera/" + photo.getName())));
        assertNotNull("confirmed", mHost.arm(false, true));
        assertNull("the moment came", HostOs.sMeanwhile);
        assertTrue("the file of the owner is there", photo.exists());
        assertEquals(2, photo.length());
        mHost.scan(photo);
        assertTrue("shown", mHost.shown(photo));
    }

    /** The switch has read that the photo is there, and an app puts a file of the owner in its place. */
    @Test public void fileRenamedOverThePhotoWhileItIsDeleted() throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[] {4, 4});
        Thread[] app = new Thread[1];
        HostOs.sMeanwhile = new HostOs.Meanwhile("delete", true, () -> app[0] = beside(() -> mHost.rename(own, "DCIM/Camera/" + photo.getName())));
        assertNotNull("confirmed", mHost.arm(false, true));
        assertNull("the moment came", HostOs.sMeanwhile);
        app[0].join();
        mHost.idle();
        assertTrue("the file of the owner is there", photo.exists());
        assertEquals(2, photo.length());
        assertTrue("shown", mHost.shown(photo));
    }

    /** What the photo holds after an edit is on disk before the process ends. */
    @Test public void editedThenMovedWhileNothingRuns() throws Exception {
        File photo = mHost.plant();
        edit(photo);
        mHost.scan(photo);
        File moved = mHost.renameOnDisk(photo, "Pictures/moved.jpg");
        mHost = new RealProvider(false);
        mHost.idle();
        isPhoto(moved);
    }

    /** A death before the id of the row was kept: the next process learns it, and by it follows an edit with a rename. */
    @Test public void diedBeforeTheRowWasKept() throws Exception {
        File photo = mHost.plant();
        record().edit().remove("id").commit();
        mHost = new RealProvider(false);
        mHost.idle();
        edit(photo);
        File moved = mHost.rename(photo, "Pictures/a.jpg");
        mHost.idle();
        isPhoto(moved);
    }

    /** The place is lost with its row and nothing was searched yet: the next process still knows that it has to. */
    @Test public void diedAfterAnotherFileTookThePlaceOfAMovedPhoto() throws Exception {
        File photo = mHost.plant();
        mHost = mHost.dieAfter(() -> {
            mHost.renameOnDisk(photo, "Pictures/moved.jpg");
            mHost.file("DCIM/Camera/" + photo.getName(), new byte[] {4, 4});
        });
        mHost.idle();
        assertTrue("shown", mHost.shown(photo));
        isPhoto(at("Pictures/moved.jpg"));
    }

    /** The picker was never told of the row of the photo, so the file that took its path needs one of its own. */
    @Test public void pickerIsToldOfAFileThatTookThePathWhileNothingRan() throws Exception {
        tookThePathWhileNothingRan(2, 0);
    }

    /** A scan writes nothing for a file with the size and the time of the row. */
    @Test public void pickerIsToldOfAFileOfTheSameSizeAndTimeThatTookThePath() throws Exception {
        File photo = mHost.plant();
        tookThePathWhileNothingRan((int) photo.length(), photo.lastModified());
    }

    private void tookThePathWhileNothingRan(int size, long time) throws Exception {
        File photo = mHost.plant();
        File own = mHost.file("Pictures/own2.jpg", new byte[size]);
        if (time != 0) {
            assertTrue(own.setLastModified(time));
        }
        Picker picker = new Picker();
        picker.sync(mHost);
        mHost = mHost.dieAfter(() -> mHost.renameOnDisk(own, "DCIM/Camera/" + photo.getName()));
        mHost.idle();
        picker.sync(mHost);
        assertTrue("" + picker.offers(mHost), picker.offers(mHost).contains(photo.getPath()));
    }

    /** The picker holds the row of the copy, which is now the row of the photo. */
    @Test public void copyIsRenamedOverThePhoto() throws Exception {
        copyOverThePhoto(rename -> run(rename));
    }

    /** walk4 found this order. */
    @Test public void diedAfterACopyWasRenamedOverThePhoto() throws Exception {
        copyOverThePhoto(rename -> mHost = mHost.dieAfter(rename));
    }

    /** The search of the next process kept the place without a row, and died before it dropped the row of the copy. */
    @Test public void diedAfterACopyWasRenamedOverThePhotoAndAgain() throws Exception {
        copyOverThePhoto(rename -> mHost = mHost.dieAfter(() -> {
            rename.run();
            record().edit().remove("id").commit();
        }));
    }

    private interface Way {
        void run(RealProvider.Step step) throws Exception;
    }

    private static void run(RealProvider.Step step) throws Exception {
        step.run();
    }

    private void copyOverThePhoto(Way way) throws Exception {
        File photo = mHost.plant();
        File copy = mHost.file("Pictures/copy.jpg", Files.readAllBytes(photo.toPath()));
        Picker picker = new Picker();
        picker.sync(mHost);
        assertTrue("offered", picker.offers(mHost).contains(copy.getPath()));
        way.run(() -> mHost.rename(copy, "DCIM/Camera/" + photo.getName()));
        mHost.idle();
        picker.sync(mHost);
        assertFalse("the picker offers the photo", picker.offers(mHost).contains(photo.getPath()));
        isPhoto(photo);
    }

    // --- what is not the photo, and what stops no search ---

    /** The numbers of another volume are its own, and a copy on a card is no decoy. */
    @Test public void copyOnAnotherVolume() throws Exception {
        File photo = mHost.plant();
        byte[] content = Files.readAllBytes(photo.toPath());
        Files.delete(photo.toPath());
        mHost.scan(photo);
        assertNull(mHost.path());
        Path card = Files.createDirectories(Path.of("/storage/1234-5678"));
        try {
            Path copy = Files.write(card.resolve("copy.jpg"), content);
            assertFalse("not counted", mHost.counts(copy.toFile()));
            assertNull(mHost.path());
        } finally {
            Files.deleteIfExists(card.resolve("copy.jpg"));
            Files.delete(card);
        }
    }

    /** A folder may get the number of the deleted photo: the switch leaves it. */
    @Test public void folderAtThePlaceOfThePhoto() throws Exception {
        File photo = mHost.plant();
        long number = mHost.told().getLong(TripwireBait.EXTRA_FILE);
        Files.delete(photo.toPath());
        HostOs.NUMBERS.put(photo.getPath(), number);
        assertTrue(photo.mkdir());
        assertNotNull("confirmed", mHost.arm(false, true));
        assertTrue("the folder is there", photo.isDirectory());
    }

    /** An app moves the photo into its own folder and locks that: it is out of reach for everybody, and stops nothing. */
    @Test public void photoInALockedFolderOfAnApp() throws Exception {
        File moved = mHost.renameOnDisk(mHost.plant(), "Android/data/org.spy/files/a.jpg");
        mHost.arm(false, false);
        assertEquals(moved.getPath(), mHost.path());
        locked(at("Android/data/org.spy"), "---------", () -> assertNotNull("confirmed", mHost.arm(false, true)));
    }

    /** A file of an app that nobody else may read has the size of the photo. */
    @Test public void lockedFileOfAnAppStopsNothing() throws Exception {
        File photo = mHost.plant();
        File held = at("Android/data/org.spy/files/a.jpg");
        assertTrue(held.getParentFile().mkdirs());
        Files.write(held.toPath(), new byte[(int) photo.length()]);
        locked(held, "---------", () -> {
            Files.delete(photo.toPath());
            mHost.scan(photo);
            assertNull("lost", mHost.path());
            assertNotNull("confirmed", mHost.arm(false, true));
        });
    }
}
