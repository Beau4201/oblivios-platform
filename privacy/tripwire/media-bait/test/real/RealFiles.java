package com.android.externalstorage;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.ArrayMap;

import com.android.providers.media.HostOs;

import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileNotFoundException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

/** The real storage provider on a folder of this host, with a media provider that answers what the test says. */
final class RealFiles {
    static final File ROOT = new File("/storage/emulated/0");
    static final String CAMERA = "primary:DCIM/Camera";

    static Bundle sAnswer;
    static boolean sThrows;
    static int sAsked;
    /** Runs once, right after the next question. */
    static java.util.concurrent.Callable<?> sAfterAsking;

    @org.robolectric.annotation.Implements(android.os.storage.StorageManager.class)
    public static final class NoVolumes extends org.robolectric.shadows.ShadowStorageManager {
        @org.robolectric.annotation.Implementation protected List<android.os.storage.VolumeInfo> getVolumes() { return List.of(); }
    }

    /** Nothing here waits for a change of a folder, and the watcher of Robolectric stays open for each list. */
    @org.robolectric.annotation.Implements(android.os.FileObserver.class)
    public static final class NoWatching {
        @org.robolectric.annotation.Implementation protected void startWatching() {}
        @org.robolectric.annotation.Implementation protected void stopWatching() {}
    }

    public static final class Media extends ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public Bundle call(String method, String arg, Bundle extras) {
            if (!"oblivios_tripwire_path".equals(method)) return null;
            sAsked++;
            boolean fails = sThrows;
            Bundle answer = sAnswer;
            if (sAfterAsking != null) {
                java.util.concurrent.Callable<?> after = sAfterAsking;
                sAfterAsking = null;
                try {
                    after.call();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
            if (fails) throw new IllegalStateException("not up yet");
            return answer;
        }
        @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { return null; }
        @Override public int delete(Uri u, String s, String[] a) { return 0; }
        @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
    }

    ExternalStorageProvider files;

    RealFiles() throws Exception {
        sAnswer = null;
        sThrows = false;
        sAsked = 0;
        sAfterAsking = null;
        HostOs.NUMBERS.clear();
        clear();
        later(60_000);
        Robolectric.buildContentProvider(Media.class).create("media");
        start();
    }

    /** A new process of the provider, on the same files. */
    void start() throws Exception {
        files = new ExternalStorageProvider();
        ProviderInfo info = new ProviderInfo();
        info.authority = ExternalStorageProvider.AUTHORITY;
        info.exported = true;
        info.grantUriPermissions = true;
        info.readPermission = info.writePermission = android.Manifest.permission.MANAGE_DOCUMENTS;
        info.applicationInfo = RuntimeEnvironment.getApplication().getApplicationInfo();
        files.attachInfo(RuntimeEnvironment.getApplication(), info);
        java.lang.reflect.Constructor<?> make = Class.forName("com.android.externalstorage.ExternalStorageProvider$RootInfo")
                .getDeclaredConstructor();
        make.setAccessible(true);
        Object root = make.newInstance();
        ReflectionHelpers.setField(root, "rootId", DocumentsContract.EXTERNAL_STORAGE_PRIMARY_EMULATED_ROOT_ID);
        ReflectionHelpers.setField(root, "path", ROOT);
        ReflectionHelpers.setField(root, "visiblePath", ROOT);
        ReflectionHelpers.setField(root, "docId", "primary:");
        ReflectionHelpers.setField(root, "volumeName", "external_primary");
        ArrayMap<String, Object> roots = ReflectionHelpers.getField(files, "mRoots");
        roots.put("primary", root);
    }

    static void clear() throws Exception {
        try (Stream<Path> all = Files.walk(ROOT.toPath())) {
            all.sorted(Comparator.reverseOrder()).filter(p -> !p.equals(ROOT.toPath())).forEach(p -> p.toFile().delete());
        }
    }

    static void later(long ms) { ShadowSystemClock.advanceBy(Duration.ofMillis(ms)); }

    /** This time goes by, and what the provider does by itself in it is done. */
    static void background(long ms) {
        org.robolectric.Shadows.shadowOf(com.android.internal.os.BackgroundThread.get().getLooper()).idleFor(Duration.ofMillis(ms));
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    static File file(String name, byte[] content) throws Exception {
        File file = new File(ROOT, name);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), content);
        return file;
    }

    static long number(File file) throws Exception { return (Long) Files.getAttribute(file.toPath(), "unix:ino"); }

    /** The answer of the media provider on the photo: where it is, null when it is nowhere, and what it held last. */
    static Bundle told(File photo, long number, byte[] content) throws Exception {
        Bundle told = new Bundle();
        told.putString("path", photo == null ? null : photo.getPath());
        told.putLong("file", number);
        told.putLong("size", content.length);
        told.putString("sha256", new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(content)).toString(16));
        return told;
    }

    static Bundle told(File photo) throws Exception { return told(photo, number(photo), Files.readAllBytes(photo.toPath())); }

    /** What Files lists in a folder, as the picker of an app and as the manager of the volume. */
    TreeSet<String> listed(String folder, boolean manage) throws Exception {
        TreeSet<String> names = new TreeSet<>();
        try (Cursor c = manage ? files.queryChildDocumentsForManage(folder, null, (String) null)
                : files.queryChildDocuments(folder, null, (String) null)) {
            while (c.moveToNext()) names.add(c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)));
        }
        return names;
    }

    boolean isMissing(String id) {
        try (Cursor c = files.queryDocument(id, null)) {
            return false;
        } catch (FileNotFoundException e) {
            return true;
        }
    }
}
