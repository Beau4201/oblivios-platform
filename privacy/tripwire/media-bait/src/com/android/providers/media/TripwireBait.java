/*
 * Copyright (C) 2026 ObliviOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.providers.media;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Environment;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.ArraySet;
import android.util.Log;
import android.util.SparseBooleanArray;
import android.util.SparseLongArray;

import com.android.modules.utils.BackgroundThread;
import com.android.modules.utils.build.SdkLevel;
import com.android.providers.media.util.FileUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongFunction;

/**
 * ObliviOS (ADR-472): the decoy photo of Tripwire. A made-up picture with the name of a camera file lies in DCIM/Camera
 * of the owner's user. System apps, the photo picker and the apps that system_server names do not see it; an open of it
 * by another app is sent to Tripwire. It holds nothing of the owner and no metadata.
 */
public final class TripwireBait {
    private static final String TAG = "TripwireBait";

    static final String METHOD_ARM = "oblivios_tripwire_arm";
    static final String METHOD_PATH = "oblivios_tripwire_path";
    static final String EXTRA_ARM = "arm";
    static final String EXTRA_REMOVE = "remove";
    static final String EXTRA_HIDDEN = "hidden";
    static final String EXTRA_PATH = "path";
    static final String EXTRA_FILE = "file";
    static final String EXTRA_SIZE = "size";

    private static final String ACTION = "org.oblivios.action.TRIPWIRE_STORAGE_BAIT";
    private static final String EXTRA_UID = "org.oblivios.extra.TARGET_UID";
    private static final String STORAGE_PROVIDER = "com.android.externalstorage";
    private static final String PREFS = "oblivios_tripwire";
    private static final String KEY_PATH = "path";
    private static final String KEY_ID = "id";
    private static final String KEY_HIDDEN = "hidden";
    private static final String KEY_NUMBER = "number";
    private static final String KEY_SIZE = "size";
    private static final String KEY_SHA256 = "sha256";
    private static final long REPORT_INTERVAL_MS = 60_000L;

    private static final ThreadLocal<Boolean> sPlatformView = new ThreadLocal<>();
    @Nullable
    private static volatile String sPath;
    private static volatile long sRowId = -1;
    /** The row of a file that may be the picture under a new name, until its content is read; -1 when none. */
    private static volatile long sNewRowId = -1;

    private final Context mContext;
    private final Function<File, Uri> mScan;
    private final SharedPreferences mPrefs;
    private final SparseLongArray mReported = new SparseLongArray();
    private final SparseBooleanArray mHiddenUids = new SparseBooleanArray();
    private final Object mHiddenStore = new Object();
    private final AtomicLong mWords = new AtomicLong();
    private final LongFunction<String> mRowPath;
    private final DecoyFile.Disk mDisk = new DeviceDisk();
    @Nullable
    private volatile DecoyFile.Identity mIdentity;
    private volatile Set<String> mHidden;

    TripwireBait(@NonNull Context context, @NonNull Function<File, Uri> scan,
            @NonNull LongFunction<String> rowPath) {
        mContext = context;
        mScan = scan;
        mRowPath = rowPath;
        mPrefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sPath = mPrefs.getString(KEY_PATH, null);
        sRowId = mPrefs.getLong(KEY_ID, -1);
        mIdentity = storedIdentity();
        mHidden = new ArraySet<>(mPrefs.getStringSet(KEY_HIDDEN, Set.of()));
    }

    /** The path of the planted picture, or null: also while the picture is known and was found nowhere. */
    @Nullable
    public static String path() {
        return sPath;
    }

    /** The row of the planted picture, or -1. */
    public static long rowId() {
        return sRowId;
    }

    /** The row of a file that may be the picture under a new name, or -1. */
    public static long newRowId() {
        return sNewRowId;
    }

    /** While it is open, the queries of this thread are those of a platform screen, which never shows the picture. */
    static AutoScope platformView() {
        Boolean before = sPlatformView.get();
        sPlatformView.set(Boolean.TRUE);
        return () -> sPlatformView.set(before);
    }

    interface AutoScope extends AutoCloseable {
        @Override
        void close();
    }

    /** True when the picture is not to be shown to this caller. */
    boolean isHiddenFrom(int uid) {
        if (sPlatformView.get() == Boolean.TRUE) {
            return true;
        }
        // MediaProvider itself has to see the row, or a scan would add it twice; shell and system are no apps.
        if (uid == Process.myUid() || UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID) {
            return false;
        }
        // Asked on every query of the images and files: the answer per uid is kept until the next word of the system.
        synchronized (mHiddenUids) {
            int known = mHiddenUids.indexOfKey(uid);
            if (known >= 0) {
                return mHiddenUids.valueAt(known);
            }
        }
        final Set<String> named = mHidden;
        boolean hidden = isSystemOrNamed(uid, named);
        synchronized (mHiddenUids) {
            // A newer word of the system came while this was asked: the answer is used once and not kept.
            if (named == mHidden) {
                mHiddenUids.put(uid, hidden);
            }
        }
        return hidden;
    }

    private boolean isSystemOrNamed(int uid, Set<String> named) {
        PackageManager pm = mContext.getPackageManager();
        final long token = Binder.clearCallingIdentity();
        try {
            String[] packages = pm.getPackagesForUid(uid);
            if (packages == null) {
                return false;
            }
            for (String name : packages) {
                if (named.contains(name)) {
                    return true;
                }
                try {
                    if ((pm.getApplicationInfo(name, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                        return true;
                    }
                } catch (PackageManager.NameNotFoundException ignored) {
                    // A package of another user: it decides nothing here.
                }
            }
            return false;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    /** Whether this caller may learn the path: the storage provider of the system, which keeps the file out of Files. */
    boolean mayKnowPath(int uid) {
        if (uid == Process.SYSTEM_UID) {
            return true;
        }
        String[] packages = mContext.getPackageManager().getPackagesForUid(uid);
        return packages != null && Arrays.asList(packages).contains(STORAGE_PROVIDER);
    }

    /**
     * The apps the picture is kept from, on disk before system_server is answered: a list that only this process knows is
     * gone with it, and system_server does not say an answered word again. False when the list is not on disk. It has a
     * lock of its own, so that the answer does not wait for a plant.
     */
    boolean setHidden(@NonNull String[] hidden) {
        synchronized (mHiddenStore) {
            Set<String> named = new ArraySet<>(hidden);
            mHidden = named;
            synchronized (mHiddenUids) {
                mHiddenUids.clear();
            }
            return mPrefs.edit().putStringSet(KEY_HIDDEN, named).commit();
        }
    }

    /**
     * The number of a word that plants or removes, taken on the thread that receives it. It takes no lock, so that it
     * does not wait for a plant.
     */
    long newWord() {
        return mWords.incrementAndGet();
    }

    /** The number of the newest word that plants or removes, for a call that does neither. */
    long newestWord() {
        return mWords.get();
    }

    /**
     * The word of system_server on the picture itself: with arm that it is to be there, and with remove that it is to be
     * gone. Only arm plants: at an unlock the storage may not be there yet. A plant waits for the background thread, so
     * it happens only while its word is the newest: the switch may have gone off since. Call a plant on a background
     * thread.
     */
    synchronized boolean configure(boolean arm, boolean remove, long word) {
        if (remove) {
            return remove();
        }
        if (arm && word == mWords.get()) {
            String found;
            try {
                found = find(null);
            } catch (IOException e) {
                // Where the photo is cannot be told: nothing is planted, and the next opening of the page asks again.
                Log.w(TAG, "decoy picture not looked up", e);
                return true;
            }
            if (found == null) {
                // What lies at the old path, if anything, is not the photo: a plant that fails must not leave it hidden.
                // A delete that skipped the database left a row, and the next path is another one.
                String stale = sPath;
                forget();
                if (stale != null) {
                    mScan.apply(new File(stale));
                }
                plant();
                return true;
            }
            moveTo(found);
        }
        String current = sPath;
        if (current != null && new File(current).isFile()) {
            // A death between the write and the record, or the scan: without them the photo is not followed, or a
            // thumbnail asked for by row is not counted.
            if (mIdentity == null) {
                record(new File(current));
            }
            if (sRowId < 0) {
                scan(new File(current));
            }
        }
        return true;
    }

    /**
     * The photo may have been renamed, moved, replaced or deleted: its new path is kept, or none. False when that cannot
     * be looked up, and then nothing changes. Call on a background thread.
     */
    synchronized boolean follow(@Nullable String hint) {
        if (hint == null && sPath == null && sRowId < 0 && !mPrefs.contains(KEY_PATH)) {
            // Lost before, and on disk so: a second word of the same change does not walk the volume again.
            return true;
        }
        try {
            String found = find(hint);
            if (found != null) {
                moveTo(found);
            } else {
                lose();
            }
            return true;
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not followed", e);
            return false;
        }
    }

    /**
     * The photo is nowhere: its path names no photo any more, so what lies there now is shown and not counted. What the
     * photo was stays known: when it turns up again it is recognised, and the switch still looks for it.
     */
    private void lose() {
        String stale = sPath;
        String row = sRowId < 0 ? null : mRowPath.apply(sRowId);
        sPath = null;
        // The row of a photo that was edited and then renamed has its new path, and still names it.
        if (row == null || row.equalsIgnoreCase(stale)) {
            sRowId = -1;
        }
        mPrefs.edit().remove(KEY_PATH).putLong(KEY_ID, sRowId).commit();
        if (stale != null) {
            mScan.apply(new File(stale));
        }
    }

    /** Where the photo is now; null when it is nowhere or none was planted. */
    @Nullable
    private String find(@Nullable String hint) throws IOException {
        String stored = sPath;
        if (stored == null && mIdentity == null) {
            return null;
        }
        List<String> hints = new ArrayList<>(2);
        if (hint != null) {
            hints.add(hint);
        }
        String row = sRowId < 0 ? null : mRowPath.apply(sRowId);
        if (row != null) {
            hints.add(row);
        }
        return DecoyFile.find(mDisk, mIdentity, stored, hints);
    }

    /** The photo was found at this path: that path is the decoy now, and has a row. */
    private void moveTo(String found) {
        String old = sPath;
        boolean moved = !found.equals(old);
        if (moved) {
            sPath = found;
            sRowId = -1;
            mPrefs.edit().putString(KEY_PATH, found).remove(KEY_ID).commit();
        }
        // Written again with the same bytes, the photo has another number, and a rename is followed by it.
        if (mIdentity != null && !hasNumberOfPicture(found)) {
            record(new File(found));
        }
        // A row that a delete and a new scan replaced has another id than the one that the queries leave out.
        if (moved || sRowId < 0 || !found.equalsIgnoreCase(mRowPath.apply(sRowId))) {
            scan(new File(found));
        }
        if (moved && old != null) {
            // A move that skipped the database left a row at the old path.
            mScan.apply(new File(old));
        }
    }

    /** What is kept of the written file, so that it is found again under another name. */
    private void record(File file) {
        String path = file.getAbsolutePath();
        try {
            DecoyFile.Stat stat = mDisk.stat(path);
            String sha256 = stat == null ? null : mDisk.sha256(path);
            if (sha256 == null) {
                return;
            }
            DecoyFile.Identity identity = new DecoyFile.Identity(stat.number, stat.size, sha256);
            mPrefs.edit().putLong(KEY_NUMBER, identity.number).putLong(KEY_SIZE, identity.size)
                    .putString(KEY_SHA256, identity.sha256).commit();
            mIdentity = identity;
        } catch (IOException e) {
            // The path still names it; the next word records it.
            Log.w(TAG, "decoy picture not identified", e);
        }
    }

    @Nullable
    private DecoyFile.Identity storedIdentity() {
        String sha256 = mPrefs.getString(KEY_SHA256, null);
        return sha256 == null ? null : new DecoyFile.Identity(
                mPrefs.getLong(KEY_NUMBER, -1), mPrefs.getLong(KEY_SIZE, -1), sha256);
    }

    /** The disk as this process sees it: MediaProvider reads the lower file system, so a walk leaves no app out. */
    private static final class DeviceDisk implements DecoyFile.Disk {
        private final File mRoot = Environment.getExternalStorageDirectory();

        @Override
        public boolean mounted() {
            return Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(mRoot));
        }

        @Override
        public DecoyFile.Stat stat(String path) throws IOException {
            try {
                StructStat stat = Os.lstat(path);
                return OsConstants.S_ISREG(stat.st_mode) ? new DecoyFile.Stat(stat.st_ino, stat.st_size) : null;
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENOTDIR || isInAppFolder(path)) {
                    return null;
                }
                throw new IOException(e);
            }
        }

        @Override
        public String sha256(String path) throws IOException {
            try (InputStream in = Files.newInputStream(Paths.get(path))) {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] buffer = new byte[8192];
                for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
                    digest.update(buffer, 0, read);
                }
                return new BigInteger(1, digest.digest()).toString(16);
            } catch (NoSuchAlgorithmException e) {
                throw new IOException(e);
            } catch (IOException e) {
                if (isInAppFolder(path)) {
                    return null;
                }
                throw e;
            }
        }

        private boolean isInAppFolder(String path) {
            return DecoyFile.isInAppFolder(mRoot.toPath(), Paths.get(path));
        }

        @Override
        public void ofSize(long size, List<String> into) throws IOException {
            DecoyFile.walk(mRoot.toPath(), size, into);
        }
    }

    /** The picture gets its row, and the id of that row is kept. */
    private void scan(File file) {
        Uri uri = mScan.apply(file);
        sRowId = uri == null ? -1 : parseId(uri);
        mPrefs.edit().putLong(KEY_ID, sRowId).commit();
    }

    /**
     * The switch of the Tripwire settings is off. False when the picture is not gone: it stays known, and the call is
     * not answered, so that system_server says it again.
     */
    private boolean remove() {
        String stored = sPath;
        if (stored == null && mIdentity == null) {
            return true;
        }
        String found;
        try {
            found = find(null);
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not removed", e);
            return false;
        }
        if (found != null) {
            File file = new File(found);
            if (!file.delete() && file.exists()) {
                Log.w(TAG, "decoy picture not removed");
                return false;
            }
            // The scan of a file that is gone drops its row.
            mScan.apply(file);
        }
        if (stored != null && !stored.equals(found)) {
            // A move that skipped the database left a row at the stored path.
            mScan.apply(new File(stored));
        }
        return forget();
    }

    /** No file is the decoy any more. False when that is not on disk. */
    private boolean forget() {
        sPath = null;
        sRowId = -1;
        sNewRowId = -1;
        mIdentity = null;
        return mPrefs.edit().remove(KEY_PATH).remove(KEY_ID).remove(KEY_NUMBER).remove(KEY_SIZE).remove(KEY_SHA256)
                .commit();
    }

    private void plant() {
        Random random = new SecureRandom();
        File directory = new File(Environment.getExternalStorageDirectory(), "DCIM/Camera");
        String name = "IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        File file = new File(directory, name);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            Log.w(TAG, "no camera directory");
            return;
        }
        if (file.exists()) {
            return;
        }
        // Known as the decoy before it exists, so that no hidden caller sees it in between. It is on disk before the file
        // is: a picture that this process cannot name after it dies would stay in the gallery as one of the owner's.
        sPath = file.getAbsolutePath();
        sRowId = -1;
        mIdentity = null;
        if (!mPrefs.edit().putString(KEY_PATH, sPath).remove(KEY_ID)
                .remove(KEY_NUMBER).remove(KEY_SIZE).remove(KEY_SHA256).commit()) {
            Log.w(TAG, "decoy picture not recorded");
            sPath = null;
            return;
        }
        Bitmap bitmap = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(0, 0, random.nextInt(1024), 768,
                0xff000000 | random.nextInt(0x1000000), 0xff000000 | random.nextInt(0x1000000),
                Shader.TileMode.MIRROR));
        new Canvas(bitmap).drawPaint(paint);
        try (OutputStream out = new FileOutputStream(file)) {
            // A compressed bitmap carries no EXIF: no place, no time of taking, no device.
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not written", e);
            // A half file that stays is still the decoy: it keeps its name, and remove() finds it.
            if (file.delete() || !file.exists()) {
                sPath = null;
                mPrefs.edit().remove(KEY_PATH).apply();
            }
            return;
        } finally {
            bitmap.recycle();
        }
        record(file);
        scan(file);
    }

    private static long parseId(Uri uri) {
        try {
            return Long.parseLong(uri.getLastPathSegment());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** What the storage provider needs to keep the picture out of Files: its path, and what a rename leaves alone. */
    void describeTo(@NonNull Bundle result) {
        // No lock: a search of the volume holds it for seconds and Files asks while it lists a folder. The path is read
        // first: a plant sets it after the old identity is gone, so a new path never goes with the identity of another
        // picture. A picture that was found nowhere has an identity and no path.
        String path = sPath;
        DecoyFile.Identity identity = mIdentity;
        result.putString(EXTRA_PATH, path);
        if (identity != null) {
            result.putLong(EXTRA_FILE, identity.number);
            result.putLong(EXTRA_SIZE, identity.size);
            result.putString(KEY_SHA256, identity.sha256);
        }
    }

    /** The row of this id was updated or removed: when it is the row of the picture, the picture is looked up. */
    void rowChanged(long id) {
        if (id == sRowId) {
            BackgroundThread.getHandler().post(() -> follow(null));
        }
    }

    /**
     * A row was added or updated for the file at this path. When the file has the number of the picture, the picture is
     * there: the row is left out of the queries from here on, and the content is read later. When it took the path of the
     * picture, the path is dropped at once. Called after the commit and before the change is told: an app and the photo
     * picker look once when they are told, and a file that is still left out then stays out of their list.
     */
    void rowInserted(long id, @Nullable String path) {
        if (mIdentity == null || path == null) {
            return;
        }
        if (hasNumberOfPicture(path)) {
            sNewRowId = id;
            BackgroundThread.getHandler().post(() -> {
                if (follow(path) && sNewRowId == id) {
                    sNewRowId = -1;
                }
            });
        } else if (path.equalsIgnoreCase(sPath) && !isPictureAt(path)) {
            // No lock, which a search holds for seconds. Whatever a plant or a move sets meanwhile, the lookup finds the
            // picture by its identity.
            sPath = null;
            if (id == sRowId) {
                sRowId = -1;
            }
            BackgroundThread.getHandler().post(() -> follow(null));
        }
    }

    /** Whether the picture still lies at its path. True when that cannot be told: it stays hidden and counted. */
    private boolean isPictureAt(String path) {
        try {
            return DecoyFile.isStored(mDisk, mIdentity, path);
        } catch (IOException e) {
            return true;
        }
    }

    /** Whether the file at this path has the number and the size of the picture. */
    private boolean hasNumberOfPicture(String path) {
        DecoyFile.Identity identity = mIdentity;
        // Another volume counts its numbers by itself.
        if (identity == null || !path.startsWith(Environment.getExternalStorageDirectory().getPath() + "/")) {
            return false;
        }
        try {
            DecoyFile.Stat stat = mDisk.stat(path);
            return stat != null && stat.number == identity.number && stat.size == identity.size;
        } catch (IOException e) {
            return false;
        }
    }

    /** An app opened a file; when it is the picture, Tripwire hears of it. */
    void noteOpen(@Nullable String opened, int uid) {
        if (opened == null) {
            return;
        }
        String current = sPath;
        // The casefolded file system ignores invisible code points, so a name with them opens the same file.
        if (current != null
                && current.equalsIgnoreCase(FileUtils.normalizeAndFilterDefaultIgnorableCodepoints(opened))) {
            reportIfThere(current, uid);
        } else if (hasNumberOfPicture(opened)) {
            // Renamed or moved without the media database hearing of it.
            report(uid);
            BackgroundThread.getHandler().post(() -> follow(opened));
        }
    }

    /** As noteOpen, for a thumbnail that is asked for by its row. */
    void noteRow(long id, int uid) {
        String current = sPath;
        if (sRowId < 0) {
            if (current != null) {
                // A death before the id reached the disk: found again for the next read, this one is not counted.
                BackgroundThread.getHandler().post(() -> configure(false, false, newestWord()));
            }
        } else if (id == sRowId) {
            if (current == null) {
                report(uid);
            } else {
                reportIfThere(current, uid);
            }
        }
    }

    /** Another file may have taken the path without the media database hearing of it: an open of that one is no hit. */
    private void reportIfThere(String path, int uid) {
        if (isPictureAt(path)) {
            report(uid);
        } else {
            BackgroundThread.getHandler().post(() -> follow(null));
        }
    }

    private void report(int uid) {
        if (!SdkLevel.isAtLeastU() || UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID
                || uid == Process.myUid() || isHiddenFrom(uid)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (mReported) {
            long last = mReported.get(uid, -REPORT_INTERVAL_MS);
            if (now - last < REPORT_INTERVAL_MS) {
                return;
            }
            mReported.put(uid, now);
        }
        Intent intent = new Intent(ACTION)
                .setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra(EXTRA_UID, uid);
        final long token = Binder.clearCallingIdentity();
        try {
            mContext.sendBroadcast(intent, null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }
}
