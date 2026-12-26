package com.android.providers.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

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
import java.util.List;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class, instrumentedPackages = {"com.android.providers.media.metrics", "com.android.providers.media.backupandrestore"},
        shadows = {HostOs.class, RealProvider.ShadowDrm.class, RealProvider.ShadowGos.class, RealProvider.ShadowBackup.class,
                RealProvider.ShadowMetrics.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class RealProviderTest {
    private RealProvider mHost;

    @Before
    public void files() throws Exception {
        mHost = new RealProvider();
        mHost.file("DCIM/Camera/own.jpg", new byte[] {1, 2, 3});
        mHost.file("Pictures/own.jpg", new byte[] {1, 2, 4});
        mHost.file("Download/own.jpg", new byte[] {1, 2, 5});
        mHost.file("Music/own.mp3", new byte[] {1, 2, 6});
        mHost.file("Music/list.m3u", "own.mp3\n".getBytes());
        mHost.file("Movies/own.mp4", new byte[] {1, 2, 7});
    }

    @After
    public void quiet() {
        mHost.idle();
    }

    private void sameWorld(String name) throws Exception {
        long last = 40;
        Map<String, String> before = mHost.world(RealProvider.GALLERY, "org.gallery", last);
        Map<String, String> spied = mHost.world(RealProvider.SPY, "org.spy", last);
        File photo = mHost.plant();
        assertEquals("planted", List.of(), RealProvider.differs(before, mHost.world(RealProvider.GALLERY, "org.gallery", last)));
        assertFalse("another app is shown the photo",
                RealProvider.differs(spied, mHost.world(RealProvider.SPY, "org.spy", last)).isEmpty());
        File moved = mHost.rename(photo, name);
        assertEquals("renamed", List.of(), RealProvider.differs(before, mHost.world(RealProvider.GALLERY, "org.gallery", last)));
        mHost.scan(moved);
        assertEquals("scanned", List.of(), RealProvider.differs(before, mHost.world(RealProvider.GALLERY, "org.gallery", last)));
        assertFalse("another app is shown the renamed photo",
                RealProvider.differs(spied, mHost.world(RealProvider.SPY, "org.spy", last)).isEmpty());
        assertTrue("an open is counted", mHost.counts(moved));
        assertNotNull("the switch is confirmed", mHost.arm(false, true));
        assertFalse("the switch removes it", moved.exists());
    }

    @Test public void worldImage() throws Exception { sameWorld("Pictures/a.jpg"); }
    @Test public void worldDownload() throws Exception { sameWorld("Download/a.jpg"); }
    @Test public void worldVideo() throws Exception { sameWorld("Movies/a.mp4"); }
    @Test public void worldAudio() throws Exception { sameWorld("Music/a.mp3"); }
    @Test public void worldAudioElsewhere() throws Exception { sameWorld("Podcasts/a.mp3"); }
    @Test public void worldPlaylist() throws Exception { sameWorld("Music/a.m3u"); }
    @Test public void worldDocument() throws Exception { sameWorld("Documents/a.pdf"); }

    /** TW3-REV-53: another file is renamed over the photo, through MediaProvider. */
    @Test public void fileRenamedOverThePhoto() throws Exception {
        File photo = mHost.plant();
        mHost.rename(new File(RealProvider.ROOT, "Pictures/own.jpg"), "DCIM/Camera/" + photo.getName());
        assertTrue("shown", mHost.shown(photo));
        assertFalse("not counted", mHost.counts(photo));
        mHost.idle();
        assertTrue("shown later", mHost.shown(photo));
        assertNotNull(mHost.arm(false, true));
        assertTrue("the switch leaves it", photo.exists());
    }

    /** A photo that moves on disk onto a path that has a row: the scan updates that row and adds none. */
    @Test public void photoMovedOnDiskOntoAFileThatHasARow() throws Exception {
        File photo = mHost.plant();
        File target = new File(RealProvider.ROOT, "Pictures/own.jpg");
        mHost.renameOnDisk(photo, "Pictures/own.jpg");
        mHost.scan(target);
        assertFalse("hidden", mHost.shown(target));
        assertTrue("counted", mHost.counts(target));
    }

    /** TW3-REV-60: edited and renamed before the edit is recorded. */
    @Test public void photoEditedAndRenamed() throws Exception {
        File photo = mHost.plant();
        Files.write(photo.toPath(), new byte[7], java.nio.file.StandardOpenOption.APPEND);
        File moved = mHost.rename(photo, "Pictures/a.jpg");
        mHost.idle();
        assertFalse("hidden", mHost.shown(moved));
        assertTrue("counted", mHost.counts(moved));
        assertNotNull(mHost.arm(false, true));
        assertFalse("the switch removes it", moved.exists());
    }

    /** TW3-REV-61: moved to a computer and copied back. */
    @Test public void photoCopiedBack() throws Exception {
        File photo = mHost.plant();
        byte[] content = Files.readAllBytes(photo.toPath());
        Files.delete(photo.toPath());
        mHost.scan(photo);
        // keeps its number from being used again
        mHost.file("DCIM/Camera/other.jpg", new byte[] {9});
        File back = mHost.file("Pictures/back.jpg", content);
        assertFalse("hidden", mHost.shown(back));
        assertTrue("counted", mHost.counts(back));
        assertNotNull(mHost.arm(false, true));
        assertFalse("the switch removes it", back.exists());
    }

    /** A row that a new database gives the old number of the photo is another file. */
    @Test public void photoGoneAndItsRowNumberUsedAgain() throws Exception {
        File photo = mHost.plant();
        Files.delete(photo.toPath());
        mHost.scan(photo);
        assertNull("no path", mHost.path());
        File own = mHost.file("Pictures/new.jpg", new byte[] {8, 8});
        assertTrue("shown", mHost.shown(own));
    }
}
