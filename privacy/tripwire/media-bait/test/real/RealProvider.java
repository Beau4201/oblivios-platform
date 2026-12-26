package com.android.providers.media;

import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Process;
import android.os.UserHandle;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;

import com.android.modules.utils.BackgroundThread;
import com.android.providers.media.dao.FileRow;

import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.shadows.ShadowEnvironment;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The class of MediaProvider itself, with its database, triggers and scanner, on files below /storage/emulated/0. */
final class RealProvider {
    static final File ROOT = new File("/storage/emulated/0");
    /** Robolectric draws the uid of this process between 10000 and 19999, and an open by itself does not count. */
    private static final int UIDS = Process.myUid() < 15000 ? 15000 : 10000;
    static final int GALLERY = UIDS + 201;
    static final int SPY = UIDS + 202;
    static final int SHELL = Process.SHELL_UID;
    private int mNextUid = UIDS + 1000;

    private static final java.util.concurrent.Executor BACKGROUND =
            ReflectionHelpers.getStaticField(DatabaseHelper.class, "sBackgroundThreadExecutor");

    /** The backup of the database is in a native library that this host does not have. */
    @Implements(com.android.providers.media.backupandrestore.BackupExecutor.class)
    public static class ShadowBackup {
        @Implementation
        protected void deleteBackupForPath(String path) {}
    }

    @Implements(android.content.pm.GosPackageState.class)
    public static class ShadowGos {
        @Implementation
        protected static android.content.pm.GosPackageState get(String name, int user) {
            return android.content.pm.GosPackageState.DEFAULT;
        }
    }

    final Context context;
    final MediaProvider provider;

    @Implements(android.drm.DrmManagerClient.class)
    public static class ShadowDrm {
        @Implementation
        protected java.util.Collection<android.drm.DrmSupportInfo> getAvailableDrmSupportInfo() {
            return List.of();
        }
    }

    @Implements(com.android.providers.media.metrics.PulledMetrics.class)
    public static class ShadowMetrics {
        @Implementation
        protected static void initialize(Context context) {}
    }

    RealProvider() throws Exception {
        this(true);
    }

    /** With fresh, on an empty volume; else as after a death of the process, with its files, database and settings. */
    RealProvider(boolean fresh) throws Exception {
        ShadowApplication.setProcessName("com.android.providers.media.tests");
        context = RuntimeEnvironment.getApplication();
        app("org.gallery", GALLERY, ApplicationInfo.FLAG_SYSTEM);
        app("org.spy", SPY, 0);
        app("com.android.shell", SHELL, 0);
        app("android", Process.SYSTEM_UID, ApplicationInfo.FLAG_SYSTEM);
        if (fresh) {
            clear(ROOT);
            for (String name : context.databaseList()) {
                context.deleteDatabase(name);
            }
        }
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        ShadowEnvironment.setExternalStorageState(ROOT, Environment.MEDIA_MOUNTED);
        ReflectionHelpers.setStaticField(ShadowEnvironment.class, "EXTERNAL_CACHE_DIR", ROOT.toPath());
        StorageVolume volume = new StorageVolume("emulated;0", ROOT, ROOT, "Internal", true, false, true, false, false,
                0L, UserHandle.of(0), null, null, Environment.MEDIA_MOUNTED);
        shadowOf(context.getSystemService(StorageManager.class)).addStorageVolume(volume);
        provider = new MediaProvider() {
            @Override
            public boolean isFuseThread() {
                return false;
            }

            @Override
            protected ConfigStore provideConfigStore() {
                return new TestConfigStore();
            }

            @Override
            protected DatabaseBackupAndRecovery createDatabaseBackupAndRecovery() {
                return new TestDatabaseBackupAndRecovery(new TestConfigStore(), getVolumeCache());
            }

            @Override
            protected void storageNativeBootPropertyChangeListener() {}

            @Override
            protected void updateQuotaTypeForUri(FileRow row) {}

            @Override
            public Cursor query(Uri uri, String[] projection, Bundle args, android.os.CancellationSignal signal) {
                Step before = beforeLookup;
                Step after = afterLookup;
                String[] of = args == null ? null : args.getStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS);
                if ((before == null && after == null) || of == null || !String.join("|", of).equals(lookedUp)) {
                    return super.query(uri, projection, args, signal);
                }
                beforeLookup = null;
                afterLookup = null;
                run(before);
                Cursor rows = super.query(uri, projection, args, signal);
                rows.getCount(); // SQLite reads only now
                run(after);
                return rows;
            }
        };
        // The app Downloads is told of each delete.
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("downloads", new NoDownloads());
        ProviderInfo info = new ProviderInfo();
        info.authority = MediaStore.AUTHORITY;
        info.exported = true;
        info.applicationInfo = context.getApplicationInfo();
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider);
        provider.attachInfo(context, info);
    }

    private static void clear(File folder) throws Exception {
        for (File file : folder.listFiles()) {
            if (file.isDirectory()) {
                clear(file);
            }
            java.nio.file.Files.delete(file.toPath());
        }
    }

    private void app(String name, int uid, int flags) {
        PackageInfo info = new PackageInfo();
        info.packageName = name;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = name;
        info.applicationInfo.uid = uid;
        info.applicationInfo.flags = flags;
        info.applicationInfo.targetSdkVersion = 36;
        shadowOf(context.getPackageManager()).installPackage(info);
        shadowOf(context.getPackageManager()).setPackagesForUid(uid, name);
    }

    /** Runs as this app, which holds every media permission. */
    <T> T as(int uid, String name, java.util.concurrent.Callable<T> task) throws Exception {
        LocalCallingIdentity caller = LocalCallingIdentity.fromExternal(context, null, uid, name, null);
        LocalCallingIdentity self = LocalCallingIdentity.fromSelf(context);
        int mask = ReflectionHelpers.getField(self, "hasPermission");
        ReflectionHelpers.setField(caller, "hasPermission", mask & ~LocalCallingIdentity.PERMISSION_IS_SELF);
        ReflectionHelpers.setField(caller, "hasPermissionResolved", ~0);
        LocalCallingIdentity token = provider.clearLocalCallingIdentity(caller);
        try {
            return task.call();
        } finally {
            provider.restoreLocalCallingIdentity(token);
        }
    }

    /** The word of system_server, with the apps that the photo is kept from. */
    Bundle arm(boolean arm, boolean remove, String... hidden) {
        Bundle extras = new Bundle();
        extras.putBoolean(TripwireBait.EXTRA_ARM, arm);
        extras.putBoolean(TripwireBait.EXTRA_REMOVE, remove);
        extras.putStringArray(TripwireBait.EXTRA_HIDDEN, hidden);
        ShadowBinder.setCallingUid(Process.SYSTEM_UID);
        try {
            return provider.call(TripwireBait.METHOD_ARM, null, extras);
        } finally {
            ShadowBinder.setCallingUid(Process.myUid());
            idle();
        }
    }

    private static boolean await(java.util.concurrent.CountDownLatch done) {
        try {
            return done.await(60, java.util.concurrent.TimeUnit.SECONDS); // a race leaves over a thousand tasks
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    interface Step {
        void run() throws Exception;
    }

    /**
     * Runs a step in a process that dies right after it: what the step left for the background threads is never done. The
     * answer is the provider of the next process.
     */
    RealProvider dieAfter(Step step) throws Exception {
        idle();
        List<android.os.Handler> threads = new ArrayList<>();
        java.util.concurrent.CountDownLatch dead = new java.util.concurrent.CountDownLatch(1);
        for (java.util.concurrent.Executor thread : java.util.Set.of(com.android.providers.media.util.ForegroundThread.getExecutor(), BACKGROUND, BackgroundThread.getExecutor())) {
            threads.add(ReflectionHelpers.getField(thread, "mHandler"));
            java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
            thread.execute(() -> {
                held.countDown();
                await(dead);
            });
            if (!await(held)) {
                throw new AssertionError("a background thread is dead or busy");
            }
        }
        sHeld = true;
        try {
            step.run();
        } finally {
            for (android.os.Handler thread : threads) {
                thread.removeCallbacksAndMessages(null);
            }
            sHeld = false;
            dead.countDown();
        }
        return new RealProvider(false);
    }

    /** Runs a step before the thread that plants and searches, and that of the database, get to what the step leaves. */
    void beforeTheBackground(Step step) throws Exception {
        java.util.concurrent.CountDownLatch over = new java.util.concurrent.CountDownLatch(1);
        BackgroundThread.getHandler().post(() -> await(over));
        BACKGROUND.execute(() -> await(over));
        sHeld = true;
        try {
            step.run();
        } finally {
            sHeld = false;
            over.countDown();
        }
        idle();
    }

    /** While a background thread is held, nothing waits for it. The threads are those of the process, not of one provider. */
    private static volatile boolean sHeld;

    void idle() {
        for (int i = 0; i < 3 && !sHeld; i++) {
            provider.getDatabaseHelper(DatabaseHelper.EXTERNAL_DATABASE_NAME).get();
            for (java.util.concurrent.Executor thread : List.of(com.android.providers.media.util.ForegroundThread.getExecutor(), BACKGROUND, BackgroundThread.getExecutor())) {
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                thread.execute(done::countDown);
                if (!await(done)) {
                    Thread busy = ReflectionHelpers.<android.os.Handler>getField(thread, "mHandler").getLooper().getThread();
                    throw new AssertionError("a background thread is dead or busy: " + busy + " " + busy.getState() + " "
                            + java.util.Arrays.toString(busy.getStackTrace()));
                }
            }
            if (android.os.Looper.getMainLooper().isCurrentThread()) {
                shadowOf(android.os.Looper.getMainLooper()).idle();
            }
        }
    }

    List<String> rows(int uid, String name, Uri uri, String column) throws Exception {
        return as(uid, name, () -> {
            List<String> rows = new ArrayList<>();
            try (Cursor c = provider.query(uri, new String[] {column}, null, null)) {
                while (c.moveToNext()) {
                    rows.add(c.getString(0));
                }
            }
            return rows;
        });
    }

    // --- what apps and computers do to files ---

    /** An app writes a file, and MediaProvider scans it. */
    File file(String name, byte[] content) throws Exception {
        File file = new File(ROOT, name);
        file.getParentFile().mkdirs();
        java.nio.file.Files.write(file.toPath(), content);
        scan(file);
        return file;
    }

    Uri scan(File file) {
        Uri uri = provider.scanFile(file, com.android.providers.media.scan.MediaScanner.REASON_DEMAND);
        idle();
        return uri;
    }

    /** The word of the settings page, on this thread and without waiting for what follows it. */
    void configureQuietly(boolean arm, boolean remove) {
        TripwireBait bait = ReflectionHelpers.getField(provider, "mTripwireBait");
        bait.configure(arm, remove, bait.newWord());
    }

    private volatile String lookedUp;
    private volatile Step beforeLookup;
    private volatile Step afterLookup;

    private static void run(Step step) {
        try {
            if (step != null) {
                step.run();
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** A scan of this file during which something happens once it has read the file: before or after it looks for the row. */
    void scanWhile(File file, Step before, Step after) {
        scannedWhile(file, before, after, () -> scan(file));
    }

    /** As scanWhile, for a scan that the photo itself has started by this step. */
    void scannedWhile(File file, Step before, Step after, Step scan) {
        askedWhile(file.getPath(), before, after, scan);
    }

    /** A scan of this missing file, without a name that LIKE escapes, between its look for the rows to delete and the delete. */
    void cleanedWhile(File file, Step step) {
        askedWhile(file.getPath() + "/%|" + file.getPath(), null, step, () -> scanQuietly(file));
    }

    private void askedWhile(String file, Step before, Step after, Step scan) {
        lookedUp = file;
        beforeLookup = before;
        afterLookup = after;
        run(scan);
        idle();
        if (beforeLookup != null || afterLookup != null) {
            throw new AssertionError("the scan did not look for the row of " + file);
        }
    }

    /** A scan that does not wait for what follows it. */
    void scanQuietly(File file) {
        provider.scanFile(file, com.android.providers.media.scan.MediaScanner.REASON_DEMAND);
    }

    /** A rename by an app through FUSE: the entry that the FUSE daemon calls. */
    File rename(File from, String to) {
        File target = new File(ROOT, to);
        target.getParentFile().mkdirs();
        int errno = provider.renameForFuse(from.getPath(), target.getPath(), SHELL);
        if (errno != 0) {
            throw new AssertionError("rename to " + to + " gave errno " + errno);
        }
        return target;
    }

    /** A rename that the media database does not hear of. */
    File renameOnDisk(File from, String to) throws Exception {
        File target = new File(ROOT, to);
        target.getParentFile().mkdirs();
        java.nio.file.Files.move(from.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    /** What Files is told of the photo. */
    Bundle told() {
        ShadowBinder.setCallingUid(Process.SYSTEM_UID);
        try {
            return provider.call(TripwireBait.METHOD_PATH, null, null);
        } finally {
            ShadowBinder.setCallingUid(Process.myUid());
        }
    }

    String path() {
        return told().getString(TripwireBait.EXTRA_PATH);
    }

    File plant() {
        arm(true, false);
        if (path() == null) {
            throw new AssertionError("no photo was planted");
        }
        return new File(path());
    }

    /** Whether Tripwire hears of an open of this file by a new app. */
    boolean counts(File file) {
        return open(file, newApp(0)) > 0;
    }

    /** An app that has asked nothing yet, with these flags. */
    int newApp(int flags) {
        int uid = mNextUid++;
        app("org.spy" + uid, uid, flags);
        return uid;
    }

    /** An open of this path through FUSE; how often Tripwire hears of it. */
    int open(File file, int uid) {
        return heard(uid, () -> provider.onFileOpenForFuse(file.getPath(), file.getPath(), uid, 0, 0, false, false, false));
    }

    /** Whether Tripwire hears of a new app that asks for the thumbnail of this row. */
    boolean countsThumbnail(Uri uri) throws Exception {
        Bundle opts = new Bundle();
        opts.putParcelable(android.content.ContentResolver.EXTRA_SIZE, new android.graphics.Point(96, 96));
        return countsByRow(uri, () -> provider.openTypedAssetFile(uri, "image/*", opts, null));
    }

    /** Whether Tripwire hears of a new app that opens this row. */
    boolean countsOpen(Uri uri) throws Exception {
        return countsByRow(uri, () -> provider.openFile(uri, "r"));
    }

    /** What the app is given does not count: this host has no decoder and no FUSE. */
    private boolean countsByRow(Uri uri, java.util.concurrent.Callable<Object> ask) {
        int uid = newApp(0);
        return heard(uid, () -> {
            ShadowBinder.setCallingUid(uid);
            try {
                as(uid, "org.spy" + uid, ask);
            } catch (Exception | LinkageError notOnThisHost) {
                if (Boolean.getBoolean("trace")) System.out.println("PROBE " + uri + " " + notOnThisHost + " at " + notOnThisHost.getStackTrace()[0]);
            } finally {
                ShadowBinder.setCallingUid(Process.myUid());
            }
        }) > 0;
    }

    private int heard(int uid, Step step) {
        shadowOf((android.app.Application) context).clearBroadcastIntents();
        run(step);
        int heard = 0;
        for (android.content.Intent intent : shadowOf((android.app.Application) context).getBroadcastIntents()) {
            if ("org.oblivios.action.TRIPWIRE_STORAGE_BAIT".equals(intent.getAction())
                    && intent.getIntExtra("org.oblivios.extra.TARGET_UID", -1) == uid) {
                heard++;
            }
        }
        idle();
        return heard;
    }

    // --- what an app is answered ---

    /** Every match of the provider that getQueryBuilder answers a query for. */
    static final int[] MATCHES = {1, 2, 4, 5, 100, 101, 102, 103, 106, 107, 108, 109, 110, 111, 112, 113, 114, 115, 116,
            117, 118, 119, 120, 200, 201, 203, 204, 700, 701, 800, 801};

    static final String[] LISTS = {"images/media", "images/thumbnails", "audio/media", "audio/genres",
            "audio/genres/all/members", "audio/playlists", "audio/artists", "audio/albums", "audio/albumart",
            "video/media", "video/thumbnails", "file", "downloads"};
    static final String[] ITEMS = {"images/media/#", "audio/media/#", "audio/media/#/genres", "audio/genres/#",
            "audio/genres/#/members", "audio/playlists/#", "audio/playlists/#/members", "audio/artists/#",
            "audio/artists/#/albums", "audio/albums/#", "audio/albumart/#", "video/media/#", "file/#", "downloads/#"};

    /** Every column of every row of every collection that this app is answered, also the lists that hang on an id. */
    java.util.Map<String, String> world(int uid, String name, long lastId) throws Exception {
        java.util.Map<String, String> world = new java.util.TreeMap<>();
        for (String list : LISTS) {
            dump(uid, name, list, world);
        }
        for (String item : ITEMS) {
            for (long id = 1; id <= lastId; id++) {
                dump(uid, name, item.replace("#", Long.toString(id)), world);
            }
        }
        return world;
    }

    private void dump(int uid, String name, String path, java.util.Map<String, String> world) throws Exception {
        String rows = as(uid, name, () -> {
            java.util.TreeSet<String> all = new java.util.TreeSet<>();
            try (Cursor c = provider.query(Uri.parse("content://media/external/" + path), null, null, null)) {
                while (c != null && c.moveToNext()) {
                    StringBuilder row = new StringBuilder();
                    for (int i = 0; i < c.getColumnCount(); i++) {
                        row.append(c.getColumnName(i)).append('=').append(c.getType(i) == Cursor.FIELD_TYPE_BLOB
                                ? java.util.Arrays.toString(c.getBlob(i)) : c.getString(i)).append(' ');
                    }
                    all.add(row.toString());
                }
            } catch (IllegalArgumentException e) {
                return "refused";
            }
            return String.join("\n", all);
        });
        if (!rows.isEmpty()) {
            world.put(path, rows);
        }
    }

    /** The collections in which the second world differs from the first. */
    static List<String> differs(java.util.Map<String, String> a, java.util.Map<String, String> b) {
        java.util.TreeSet<String> paths = new java.util.TreeSet<>(a.keySet());
        paths.addAll(b.keySet());
        List<String> differs = new ArrayList<>();
        for (String path : paths) {
            if (!java.util.Objects.equals(a.get(path), b.get(path))) {
                differs.add(path);
            }
        }
        return differs;
    }

    /** The rows that the photo picker takes from this provider: its media, its albums and its sets. */
    String picker() throws Exception {
        com.android.providers.media.photopicker.data.ExternalDbFacade facade =
                ReflectionHelpers.getField(provider, "mExternalDbFacade");
        StringBuilder all = new StringBuilder();
        for (Cursor c : new Cursor[] {facade.queryMedia(0, null, null, 100, null, 0), facade.queryAlbums(null, new TestConfigStore()),
                facade.queryMediaSets(android.provider.CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS, null, 100, null, new TestConfigStore())}) {
            all.append("--\n");
            while (c != null && c.moveToNext()) {
                for (int i = 0; i < c.getColumnCount(); i++) {
                    if (!c.getColumnName(i).contains("generation")) {
                        all.append(c.getColumnName(i)).append('=').append(c.getString(i)).append(' ');
                    }
                }
                all.append('\n');
            }
        }
        return all.toString();
    }

    <T> T db(java.util.function.Function<android.database.sqlite.SQLiteDatabase, T> task) {
        return provider.getDatabaseHelper(DatabaseHelper.EXTERNAL_DATABASE_NAME).get().runWithoutTransaction(task::apply);
    }

    List<String> all() throws Exception {
        return rows(GALLERY, "org.gallery", Uri.parse("content://media/external/file"), "_data");
    }

    boolean shown(File file) throws Exception {
        return rows(GALLERY, "org.gallery", Uri.parse("content://media/external/file"), "_data").contains(file.getPath());
    }
}
