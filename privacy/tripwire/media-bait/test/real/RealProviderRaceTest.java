package com.android.providers.media;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** The gallery, the picker, an app that opens and the settings page, all while files are renamed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class,
        instrumentedPackages = {"com.android.providers.media.metrics", "com.android.providers.media.backupandrestore"},
        shadows = {HostOs.class, RealProvider.ShadowDrm.class, RealProvider.ShadowGos.class,
                RealProvider.ShadowBackup.class, RealProvider.ShadowMetrics.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class RealProviderRaceTest {
    private static final long END = 10_000_000_000L;
    private final AtomicReference<Throwable> mWrong = new AtomicReference<>();
    private final AtomicBoolean mDone = new AtomicBoolean();
    private final AtomicInteger mLooks = new AtomicInteger();
    private RealProvider mHost;

    interface Work { void run() throws Exception; }

    private Thread also(Work work) {
        Thread thread = new Thread(() -> {
            while (!mDone.get()) {
                try {
                    work.run();
                } catch (Throwable e) {
                    mWrong.compareAndSet(null, e);
                    return;
                }
            }
        });
        thread.start();
        return thread;
    }

    @Before public void setUp() throws Exception { HostOs.NUMBERS.clear(); mHost = new RealProvider(); }

    @After public void tearDown() { mDone.set(true); mHost.idle(); mHost.arm(false, true); }

    /** Runs the renames on this thread until the time is over, with the others beside it. */
    private int beside(Work renames, Work... others) throws Exception {
        List<Thread> threads = new ArrayList<>();
        for (Work other : others) threads.add(also(other));
        long end = System.nanoTime() + END;
        int turns = 0;
        while (System.nanoTime() < end && mWrong.get() == null) { renames.run(); turns++; Thread.sleep(3); }
        mDone.set(true);
        for (Thread thread : threads) thread.join();
        mHost.idle();
        if (mWrong.get() != null) throw new AssertionError("after " + turns + " turns: " + mWrong.get(), mWrong.get());
        return turns;
    }

    private final AtomicInteger mGlimpses = new AtomicInteger();

    /** The rows that the gallery is answered now: id and path. */
    private java.util.Map<Long, String> gallery() throws Exception {
        return mHost.as(RealProvider.GALLERY, "org.gallery", () -> {
            java.util.Map<Long, String> rows = new java.util.TreeMap<>();
            try (android.database.Cursor c = mHost.provider.query(android.net.Uri.parse("content://media/external/file"),
                    new String[] {"_id", "_data"}, null, null)) {
                while (c.moveToNext()) rows.put(c.getLong(0), c.getString(1));
            }
            return rows;
        });
    }

    private volatile Object mNumber;

    private boolean isPhoto(String path) {
        try {
            return Files.getAttribute(java.nio.file.Path.of(path), "unix:ino").equals(mNumber);
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private File planted() throws Exception {
        File photo = mHost.rename(mHost.plant(), "Pictures/photo.jpg");
        mNumber = Files.getAttribute(photo.toPath(), "unix:ino");
        mHost.idle();
        return photo;
    }

    /** When the photo lay at each path: from the start of the rename to it until the end of the rename away. */
    private final java.util.concurrent.ConcurrentHashMap<String, long[]> mPlaces = new java.util.concurrent.ConcurrentHashMap<>();

    private File move(File photo, String to) {
        mPlaces.put(new File(RealProvider.ROOT, to).getPath(), new long[] {System.nanoTime(), Long.MAX_VALUE});
        File moved = mHost.rename(photo, to);
        long[] left = mPlaces.get(photo.getPath());
        if (left != null) left[1] = System.nanoTime();
        return moved;
    }

    private boolean wasAt(String path, long from, long to) {
        long[] place = mPlaces.get(path);
        return place != null && place[0] <= to && place[1] >= from;
    }

    /**
     * The row of the photo that is seen in this list and again later is a leak. A row that a scan leaves for a file that
     * was renamed is no sight of the photo: any file gets one, and end() asks that the next scan takes it away.
     */
    private void galleryShows(String... always) throws Exception {
        long from = System.nanoTime();
        java.util.Map<Long, String> shown = gallery();
        long to = System.nanoTime();
        for (long id : shown.keySet()) {
            if (!shown.get(id).contains("/photo")) continue;
            boolean leak = false;
            boolean there = true;
            for (int i = 0; i < 6 && there; i++) {
                Thread.sleep(10);
                String again = gallery().get(id);
                there = again != null;
                leak |= there && isPhoto(again);
            }
            if (there && leak) throw new AssertionError("the gallery is shown the photo in row " + id);
            if (!there && wasAt(shown.get(id), from, to)) mGlimpses.incrementAndGet();
        }
        for (String own : always) if (!shown.containsValue(RealProvider.ROOT + "/" + own)) throw new AssertionError("not shown: " + own);
        mLooks.incrementAndGet();
    }

    private void pickerShows() throws Exception {
        for (int i = 0; i < 6; i++) {
            Picker picker = new Picker();
            picker.sync(mHost);
            if (picker.offers(mHost).stream().noneMatch(this::isPhoto)) { if (i > 0) mGlimpses.incrementAndGet(); return; }
            Thread.sleep(10);
        }
        throw new AssertionError("the picker is shown the photo");
    }

    @Test public void photoRenamed() throws Exception {
        File[] photo = {planted()};
        mHost.file("Pictures/own.jpg", new byte[] {1});
        int[] n = {0};
        String[] ends = {".jpg", ".png", ".mp4", ".mp3", ".pdf"};
        int turns = beside(() -> {
            photo[0] = move(photo[0], (n[0] % 2 == 0 ? "Download" : "Pictures") + "/photo" + n[0] + ends[n[0] % 5]);
            n[0]++;
        }, () -> galleryShows("Pictures/own.jpg"), this::pickerShows,
                () -> mHost.provider.onFileOpenForFuse(photo[0].getPath(), photo[0].getPath(), RealProvider.SPY, 0, 0, false, false, false),
                () -> { mHost.scanQuietly(photo[0]); });
        end(photo[0], turns);
    }

    @Test public void ownFileTakesThePlace() throws Exception {
        // Each turn the photo moves away and an own file takes its place: that file is shown, the photo is not.
        File[] photo = {planted()};
        int[] n = {0};
        int turns = beside(() -> {
            File old = photo[0];
            photo[0] = move(old, "Download/photo" + n[0] + ".jpg");
            File own = new File(RealProvider.ROOT, "Download/own.jpg");
            Files.write(own.toPath(), new byte[] {(byte) n[0], 2, 3});
            mHost.scanQuietly(own);
            File there = mHost.rename(own, RealProvider.ROOT.toPath().relativize(old.toPath()).toString());
            if (!gallery().containsValue(there.getPath())) throw new AssertionError("not shown: " + there);
            mHost.rename(there, "Movies/mine" + n[0] % 10 + ".jpg");
            n[0]++;
        }, () -> galleryShows(), this::pickerShows,
                () -> mHost.provider.onFileOpenForFuse(photo[0].getPath(), photo[0].getPath(), RealProvider.SPY, 0, 0, false, false, false));
        end(photo[0], turns);
    }

    @Test public void pageOpenedDuringRenames() throws Exception {
        File[] photo = {planted()};
        int[] n = {0};
        int turns = beside(() -> {
            photo[0] = move(photo[0], "Download/photo" + n[0] + ".jpg");
            if (n[0]++ % 5 == 0) mHost.configureQuietly(true, false);
        }, () -> galleryShows(), this::pickerShows);
        try (java.util.stream.Stream<java.nio.file.Path> all = Files.walk(RealProvider.ROOT.toPath())) {
            long photos = all.filter(p -> p.toString().endsWith(".jpg") && !p.toString().contains(".thumbnails")).count();
            if (photos != 1) throw new AssertionError(photos + " photos planted");
        }
        end(photo[0], turns);
    }

    @Test public void switchedOffDuringRenames() throws Exception {
        long end = System.nanoTime() + END;
        int turns = 0;
        for (; System.nanoTime() < end; turns++) {
            File[] photo = {planted()};
            mDone.set(false);
            int[] n = {0};
            Thread renames = new Thread(() -> {
                while (!mDone.get()) {
                    try { photo[0] = mHost.rename(photo[0], "Download/photo" + n[0]++ + ".jpg"); Thread.sleep(1); }
                    catch (AssertionError | InterruptedException gone) { return; }
                }
            });
            renames.start();
            Thread.sleep(new Random().nextInt(20));
            // system_server says it again until it is answered.
            int said = 0;
            while (mHost.arm(false, true) == null) if (++said > 200) throw new AssertionError("never removed");
            mDone.set(true);
            renames.join();
            mHost.idle();
            try (java.util.stream.Stream<java.nio.file.Path> all = Files.walk(RealProvider.ROOT.toPath())) {
                List<java.nio.file.Path> left = all.filter(p -> p.toString().endsWith(".jpg") && !p.toString().contains(".thumbnails")).toList();
                if (!left.isEmpty()) throw new AssertionError("turn " + turns + ": left " + left);
            }
        }
        System.out.println("PROBE switched off " + turns + " times");
    }

    private void end(File photo, int turns) throws Exception {
        if (!photo.getPath().equals(mHost.path())) throw new AssertionError("photo at " + photo + ", told " + mHost.path());
        if (!mHost.counts(photo)) throw new AssertionError("not counted");
        // A row of a file that was renamed while a scan read it stays until the next scan (owner, 2026-12-26).
        mHost.scan(RealProvider.ROOT); // as the idle maintenance does
        List<String> left = mHost.db(db -> {
            List<String> rows = new ArrayList<>();
            try (android.database.Cursor c = db.rawQuery("SELECT _data, _size, _modifier FROM files WHERE _data LIKE '%/photo%'", null)) {
                while (c.moveToNext()) if (!c.getString(0).equals(photo.getPath())) rows.add(c.getString(0) + ", size " + c.getLong(1) + ", modifier " + c.getInt(2));
            }
            return rows;
        });
        if (!left.isEmpty()) throw new AssertionError(left.size() + " rows are left at places that the photo had, after " + turns + " turns: " + left);
        if (gallery().values().stream().anyMatch(this::isPhoto) || mHost.picker().contains("=" + photo.getName())) throw new AssertionError("shown at the end");
        // One glimpse is a list that was made before the change and answered after it; a leak shows it each time.
        if (mGlimpses.get() * 2 > mLooks.get()) throw new AssertionError(mGlimpses.get() + " glimpses in " + mLooks.get() + " looks");
        System.out.println("PROBE " + turns + " turns, " + mLooks.get() + " looks of the gallery, " + mGlimpses.get() + " glimpses");
    }
}
