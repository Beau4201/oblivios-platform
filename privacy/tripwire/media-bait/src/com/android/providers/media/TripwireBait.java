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
import android.database.DatabaseUtils;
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
import com.android.providers.media.util.SQLiteQueryBuilder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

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

    /** How often a search starts again when something changes under it; the change is followed by itself later. */
    private static final int MAX_TURNS = 3;

    /** An app can rename the picture without end, every few milliseconds, and a late row is looked at seconds later. */
    private static final int MAX_MARKS = 4096;

    /**
     * What is known of the picture at one moment. It is never changed, only replaced as a whole, so that no reader mixes
     * the path of one moment with the row or the content of another. A picture that was found nowhere has an identity and
     * no path; one whose writing was cut off has a path and no identity.
     */
    private static final class Known {
        static final Known NOTHING = new Known(null, -1, null);

        @Nullable
        final String path;
        /** The id in the table files of the external database, or -1. */
        final long row;
        @Nullable
        final DecoyFile.Identity identity;

        Known(@Nullable String path, long row, @Nullable DecoyFile.Identity identity) {
            this.path = path;
            this.row = row;
            this.identity = identity;
        }

        boolean isNothing() {
            return path == null && identity == null;
        }
    }

    private static final ThreadLocal<Boolean> sPlatformView = new ThreadLocal<>();
    /** Set by a search, which holds the lock, and by a written row, which does not wait for it: both compare first. */
    private static final AtomicReference<Known> sKnown = new AtomicReference<>(Known.NOTHING);

    /** What this class asks of the media database. */
    interface Media {
        /** Brings the row of this path in line with the file that is there; without a file it goes. */
        void scan(@NonNull File file);

        /** The path of a row, or null. */
        @Nullable
        String pathOf(long row);

        /** The size that a row tells, or -1. */
        long sizeOf(long row);

        /**
         * Drops the row of a path and leaves its file. The picture never takes over the row of a file that was shown: the
         * gallery and the photo picker let go of a file only when they are told that its row is gone.
         */
        void drop(@NonNull String path);

        /** Drops this row when a scan wrote it and it still has this path: a file that is moved takes its row along. */
        void dropScanned(long row, @NonNull String path);

        /**
         * Runs a short task in a transaction of its own. A rename moves the file inside one, before the new path can be
         * read here: in this task no rename is halfway, so the database and the disk tell the same.
         */
        <T> T alone(@NonNull Supplier<T> task);
    }

    private final Context mContext;
    private final Media mMedia;
    private final SharedPreferences mPrefs;
    private final SparseLongArray mReported = new SparseLongArray();
    private final SparseBooleanArray mHiddenUids = new SparseBooleanArray();
    private final Object mHiddenStore = new Object();
    /** Held from the read of what is known to its write, so that the last write is of the newest. */
    private final Object mKnownStore = new Object();
    private final AtomicLong mWords = new AtomicLong();
    private final DecoyFile.Disk mDisk = new DeviceDisk();
    private volatile Set<String> mHidden;
    /**
     * The places and the sizes of the pictures of this process, the last of them: a scan that had read one can still write
     * its row when it is gone. One mark is enough. The place alone misses a picture that was renamed again before its
     * place was told, and the size alone a file that was half written when the scan read it (TW3-REV-78). Not on disk,
     * for such a scan ends with this process.
     */
    private final Set<Integer> mMarks = Collections.synchronizedSet(Collections.newSetFromMap(
            new LinkedHashMap<Integer, Boolean>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) {
                    return size() > MAX_MARKS;
                }
            }));

    TripwireBait(@NonNull Context context, @NonNull Media media) {
        mContext = context;
        mMedia = media;
        mPrefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String sha256 = mPrefs.getString(KEY_SHA256, null);
        sKnown.set(new Known(mPrefs.getString(KEY_PATH, null), mPrefs.getLong(KEY_ID, -1), sha256 == null ? null
                : new DecoyFile.Identity(mPrefs.getLong(KEY_NUMBER, -1), mPrefs.getLong(KEY_SIZE, -1), sha256)));
        mark(sKnown.get());
        mHidden = new ArraySet<>(mPrefs.getStringSet(KEY_HIDDEN, Set.of()));
    }

    /** The select of the ids of the picture in the table files; null when no picture has a path or a row. */
    @Nullable
    private static String rows() {
        Known known = sKnown.get();
        if (known.path == null && known.row < 0) {
            return null;
        }
        // By its row too: a rename changes the path in the database a moment before the new one is known here.
        return "SELECT _id FROM files WHERE _id=" + known.row
                + (known.path == null ? "" : " OR _data=" + DatabaseUtils.sqlEscapeString(known.path));
    }

    /** The condition that a row whose file has this id is not the picture. An empty id is no picture. */
    private static String isNot(String id, String rows) {
        return "(" + id + " IN (" + rows + ")) IS NOT 1";
    }

    /** The condition on the table files of the external database that leaves the picture out: for the photo picker. */
    @NonNull
    public static String condition() {
        String rows = rows();
        return rows == null ? "1" : isNot("_id", rows);
    }

    /**
     * Leaves the picture out of what this query of the external database answers, when this caller is not to see it. A
     * collection that is not named here is filtered by its own id: a new one is not open until somebody thinks of it.
     *
     * @param ask answers the first column of the first row of a select on the external database, or null
     */
    void leaveOut(@NonNull SQLiteQueryBuilder qb, int match, @NonNull Uri uri, int uid,
            @NonNull UnaryOperator<String> ask) {
        String rows = rows();
        if (rows == null || !isHiddenFrom(uid)) {
            return;
        }
        String id = "_id";
        switch (match) {
            case LocalUriMatcher.IMAGES_THUMBNAILS:
            case LocalUriMatcher.IMAGES_THUMBNAILS_ID:
                id = "image_id";
                break;
            case LocalUriMatcher.VIDEO_THUMBNAILS:
            case LocalUriMatcher.VIDEO_THUMBNAILS_ID:
                id = "video_id";
                break;
            case LocalUriMatcher.AUDIO_PLAYLISTS_ID_MEMBERS:
            case LocalUriMatcher.AUDIO_PLAYLISTS_ID_MEMBERS_ID:
                // The picture as the playlist, and the picture as a member: a rename can make it either.
                qb.appendWhereStandalone(isNot("playlist_id", rows));
                id = "audio_id";
                break;
            case LocalUriMatcher.AUDIO_ALBUMART:
            case LocalUriMatcher.AUDIO_ALBUMART_ID:
                // A table that nothing fills, by album.
                return;
            case LocalUriMatcher.AUDIO_MEDIA_ID_GENRES:
            case LocalUriMatcher.AUDIO_MEDIA_ID_GENRES_ID:
                // The matcher takes digits only.
                qb.appendWhereStandalone(isNot(uri.getPathSegments().get(3), rows));
                // fall-through
            case LocalUriMatcher.AUDIO_GENRES:
            case LocalUriMatcher.AUDIO_GENRES_ID:
            case LocalUriMatcher.AUDIO_ARTISTS:
            case LocalUriMatcher.AUDIO_ARTISTS_ID:
            case LocalUriMatcher.AUDIO_ARTISTS_ID_ALBUMS:
            case LocalUriMatcher.AUDIO_ALBUMS:
            case LocalUriMatcher.AUDIO_ALBUMS_ID: {
                // A list that groups and counts the view audio. Its rows are no files, so while a rename has made the
                // picture an audio file, the same list is made of that view without it.
                String list = qb.getTables();
                String view = ask.apply("SELECT sql FROM sqlite_master WHERE name='" + list
                        + "' AND EXISTS (SELECT 1 FROM audio WHERE _id IN (" + rows + "))");
                if (view != null) {
                    qb.setTables("(" + view.substring(view.indexOf(" AS SELECT") + 4).replace(" FROM audio",
                            " FROM (SELECT * FROM audio WHERE " + isNot("_id", rows) + ")") + ") AS " + list);
                }
                return;
            }
            default:
                break;
        }
        qb.appendWhereStandalone(isNot(id, rows));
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
        if (!arm) {
            follow(null);
            return true;
        }
        try {
            if (look(null).path == null && word == mWords.get()) {
                plant();
            }
        } catch (IOException e) {
            // Where the photo is cannot be told: nothing is planted, and the next opening of the page asks again.
            Log.w(TAG, "decoy picture not looked up", e);
        }
        return true;
    }

    /** The photo may have been renamed, moved, replaced or deleted. Call on a background thread. */
    private synchronized void follow(@Nullable String hint) {
        Known known = sKnown.get();
        if (hint == null && known.path == null && known.row < 0 && !mPrefs.contains(KEY_PATH)) {
            // Lost before, and on disk so: a second word of the same change does not walk the volume again.
            return;
        }
        try {
            look(hint);
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not followed", e);
        }
    }

    /**
     * Looks where the photo is, and keeps that: its path, its row and what it is known by now, all of the file that was
     * found. When it is nowhere, its path names no photo any more, so what lies there now is shown and not counted. What
     * the photo was stays known: when it turns up again it is recognised, and the switch still looks for it. When it
     * cannot be told where the photo is, this throws and nothing changes. The caller holds the lock.
     */
    private Known look(@Nullable String hint) throws IOException {
        for (int turn = 0; turn < MAX_TURNS; turn++) {
            Known before = sKnown.get();
            if (before.isNothing()) {
                return before;
            }
            String row = before.row < 0 ? null : mMedia.pathOf(before.row);
            String found = DecoyFile.find(mDisk, before.identity, before.path, row, hint);
            if (row != null && !row.equalsIgnoreCase(found)) {
                String settled = mMedia.alone(() -> mMedia.pathOf(before.row));
                if (!row.equals(settled)) {
                    // Renamed while this looked: the file was at its new name before the database told that.
                    continue;
                }
            }
            DecoyFile.Identity identity = found == null ? before.identity : DecoyFile.identify(mDisk, found);
            Known now = new Known(found, found != null && found.equalsIgnoreCase(row) ? before.row : -1, identity);
            // The file went, or a row was written, while this looked.
            if ((found != null && identity == null) || !sKnown.compareAndSet(before, now)) {
                continue;
            }
            keep();
            if (before.path != null && !before.path.equalsIgnoreCase(found)) {
                leave(before.path, row);
            }
            if (found != null && now.row < 0) {
                // A row that is there already may be one of an ordinary file, which was shown: also at the path that the
                // picture had, when a copy was renamed over it and this process died before that row was dropped.
                mMedia.drop(found);
                // The new row is told to rowWritten, which keeps its id.
                mMedia.scan(new File(found));
            }
            return sKnown.get();
        }
        throw new IOException("the photo changes while it is looked for");
    }

    /**
     * The picture is no longer at this path: a move or a delete that skipped the database left its row there. When that
     * row is still the one of the picture, it goes, and another file that lies there now gets a row of its own.
     */
    private void leave(String path, @Nullable String row) {
        if (path.equalsIgnoreCase(row)) {
            mMedia.drop(path);
        }
        mMedia.scan(new File(path));
    }

    /** Puts what is known on disk. False when it is not there. */
    private boolean keep() {
        synchronized (mKnownStore) {
            return write(sKnown.get());
        }
    }

    /**
     * As keep, by a hook, which does not wait for a search: this process may die before the one that follows. A picture
     * whose place is not known keeps its old one on disk, so that the next start searches for it.
     */
    private void keepPlace() {
        synchronized (mKnownStore) {
            Known known = sKnown.get();
            if (known.path != null) {
                write(known);
            }
        }
    }

    private void mark(Known known) {
        if (known.path != null) {
            mMarks.add(place(known.path));
        }
        if (known.identity != null) {
            mMarks.add(size(known.identity.size));
        }
    }

    /**
     * The volume does not tell upper from lower case. A number, for an app chooses how long a path is; another path with
     * the same one only loses a row that a scan wrote for a file that is not there.
     */
    private static Integer place(String path) {
        return path.toLowerCase(Locale.ROOT).hashCode();
    }

    /** No path is written like this: each starts with a slash. */
    private static Integer size(long bytes) {
        return Long.toString(bytes).hashCode();
    }

    private boolean write(Known known) {
        mark(known);
        SharedPreferences.Editor edit = mPrefs.edit();
        if (known.path == null) {
            edit.remove(KEY_PATH);
        } else {
            edit.putString(KEY_PATH, known.path);
        }
        if (known.row < 0) {
            edit.remove(KEY_ID);
        } else {
            edit.putLong(KEY_ID, known.row);
        }
        if (known.identity == null) {
            edit.remove(KEY_NUMBER).remove(KEY_SIZE).remove(KEY_SHA256);
        } else {
            edit.putLong(KEY_NUMBER, known.identity.number).putLong(KEY_SIZE, known.identity.size)
                    .putString(KEY_SHA256, known.identity.sha256);
        }
        return edit.commit();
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
            // Another volume counts its file numbers by itself.
            if (!path.startsWith(mRoot + "/")) {
                return null;
            }
            try {
                StructStat stat = Os.lstat(path);
                return OsConstants.S_ISREG(stat.st_mode) ? new DecoyFile.Stat(stat.st_ino, stat.st_size) : null;
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENOTDIR
                        || (e.errno == OsConstants.EACCES && isPrivate(path))) {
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
            } catch (NoSuchFileException e) {
                return null;
            } catch (AccessDeniedException e) {
                if (isPrivate(path)) {
                    return null;
                }
                throw e;
            }
        }

        @Override
        public boolean isPrivate(String path) {
            return DecoyFile.isInAppFolder(mRoot.toPath(), Paths.get(path));
        }

        @Override
        public void ofSize(long size, List<String> into) throws IOException {
            DecoyFile.walk(mRoot.toPath(), size, into);
        }
    }

    /**
     * The switch of the Tripwire settings is off. False when the picture is not gone: it stays known, and the call is
     * not answered, so that system_server says it again.
     */
    private boolean remove() {
        try {
            for (int turn = 0; turn < MAX_TURNS; turn++) {
                Known known = look(null);
                if (known.path == null) {
                    // Found nowhere, unless a row was written since: then it was on its way to another folder.
                    if (sKnown.compareAndSet(known, Known.NOTHING)) {
                        return keep();
                    }
                } else if (mMedia.<Boolean>alone(() -> delete(known))) {
                    // A scan of a file that is gone drops its row.
                    mMedia.scan(new File(known.path));
                    return forget();
                }
            }
            Log.w(TAG, "decoy picture not removed");
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not removed", e);
        }
        return false;
    }

    /** Deletes the picture. Read again right before: since the search another file may lie there. */
    private boolean delete(Known known) {
        try {
            return DecoyFile.isPhoto(mDisk, known.identity, known.path, known.path, true) && new File(known.path).delete();
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not read", e);
            return false;
        }
    }

    /** No file is the decoy any more. False when that is not on disk. */
    private boolean forget() {
        sKnown.set(Known.NOTHING);
        return keep();
    }

    private void plant() throws IOException {
        Random random = new SecureRandom();
        File directory = new File(Environment.getExternalStorageDirectory(), "DCIM/Camera");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            Log.w(TAG, "no camera directory");
            return;
        }
        SimpleDateFormat name = new SimpleDateFormat("'IMG_'yyyyMMdd_HHmmss'.jpg'", Locale.US);
        long taken = System.currentTimeMillis();
        File file = new File(directory, name.format(new Date(taken)));
        while (file.exists()) {
            // The camera took a photo in this second.
            taken -= 1000;
            file = new File(directory, name.format(new Date(taken)));
        }
        // Known as the decoy before it exists, so that no hidden caller sees it in between. It is on disk before the file
        // is: a picture that this process cannot name after it dies would stay in the gallery as one of the owner's. What
        // was known of a photo that is nowhere goes with it.
        sKnown.set(new Known(file.getAbsolutePath(), -1, null));
        if (!keep()) {
            Log.w(TAG, "decoy picture not recorded");
            sKnown.set(Known.NOTHING);
            return;
        }
        Bitmap bitmap = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(0, 0, random.nextInt(1024), 768,
                0xff000000 | random.nextInt(0x1000000), 0xff000000 | random.nextInt(0x1000000),
                Shader.TileMode.MIRROR));
        new Canvas(bitmap).drawPaint(paint);
        try (OutputStream out = Files.newOutputStream(file.toPath(), StandardOpenOption.CREATE_NEW)) {
            // A compressed bitmap carries no EXIF: no place, no time of taking, no device.
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (FileAlreadyExistsException e) {
            // The camera took a photo since the name was chosen. It was left out for a moment, so it gets a new row. The
            // next opening of the page plants.
            forget();
            leave(file.getPath(), file.getPath());
            return;
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not written", e);
            // A half file that stays is still the decoy: it keeps its name, and remove() finds it.
            if (file.delete() || !file.exists()) {
                forget();
            }
            return;
        } finally {
            bitmap.recycle();
        }
        // Its content and its row are recorded as those of any photo that is found.
        look(null);
    }

    /** What the storage provider needs to keep the picture out of Files: its path, and what a rename leaves alone. */
    void describeTo(@NonNull Bundle result) {
        // No lock: a search of the volume holds it for seconds and Files asks while it lists a folder.
        Known known = sKnown.get();
        result.putString(EXTRA_PATH, known.path);
        if (known.identity != null) {
            result.putLong(EXTRA_FILE, known.identity.number);
            result.putLong(EXTRA_SIZE, known.identity.size);
            result.putString(KEY_SHA256, known.identity.sha256);
        }
    }

    /** The row of this id was removed: when it is the row of the picture, the picture is looked up. */
    void rowDeleted(long id) {
        if (id == sKnown.get().row) {
            BackgroundThread.getHandler().post(() -> follow(null));
        }
    }

    /**
     * A row was added or updated. When its file is the picture, the row is left out of the queries from here on; when it
     * is another file that took the path or the row of the picture, it is shown from here on. Called after the commit and
     * before the change is told: an app and the photo picker look once when they are told, and a file that is still left
     * out then stays out of their list. It does not wait for a search, which holds its lock for seconds.
     *
     * @param told the path of the file; null for an update, whose trigger does not tell the new one
     * @param left the path that the row had before an update; null for a row that was added
     */
    void rowWritten(long id, @Nullable String told, @Nullable String left) {
        if (sKnown.get().identity == null && mMarks.isEmpty()) {
            return;
        }
        String path = told != null ? told : mMedia.pathOf(id);
        if (path == null) {
            return;
        }
        // Not when it cannot be told, and not for a folder.
        if (Files.notExists(Paths.get(path))) {
            BackgroundThread.getHandler().post(() -> dropLeftByScan(id, path));
        }
        if (sKnown.get().identity == null) {
            // No picture, or one that is being written: its path is left out, and the search that follows finds its row.
            return;
        }
        Known before;
        Known now;
        do {
            before = sKnown.get();
            boolean atPath = path.equalsIgnoreCase(before.path);
            boolean ownRow = id == before.row;
            if (isPicture(before, path, atPath || ownRow)) {
                now = new Known(path, id, before.identity);
            } else if (atPath || ownRow) {
                now = new Known(atPath ? null : before.path, ownRow ? -1 : before.row, before.identity);
            } else {
                return;
            }
        } while (!sKnown.compareAndSet(before, now));
        final Known was = before;
        // The row of an ordinary file became that of the picture.
        final boolean shown = left != null && id != was.row && !left.equalsIgnoreCase(was.path) && id == now.row;
        if (!shown) {
            // Else a start after a death would not know that this row has to go: it searches instead, and drops it.
            keepPlace();
        }
        BackgroundThread.getHandler().post(() -> {
            if (was.path != null && !was.path.equalsIgnoreCase(path)) {
                leave(was.path, was.row < 0 ? null : mMedia.pathOf(was.row));
            }
            if (shown) {
                mMedia.drop(path);
            }
            // Kept on disk, and searched when it is no longer known where the photo is.
            follow(path);
        });
    }

    /**
     * Drops the row that a scan wrote for the picture after a rename or the switch had taken the picture away. A scan reads the file
     * before it looks for its row, so it can write one for a file that is gone, and that row would stay in the gallery
     * until the next scan of its folder. A row that an app adds before it writes its file is not one of a scan.
     */
    private void dropLeftByScan(long id, String path) {
        if (!mMarks.contains(place(path)) && !mMarks.contains(size(mMedia.sizeOf(id)))) {
            return;
        }
        mMedia.<Void>alone(() -> {
            if (Files.notExists(Paths.get(path))) {
                mMedia.dropScanned(id, path);
            }
            return null;
        });
    }

    /**
     * The primary volume is there, after a start of this process too, and nobody was told yet. What this process read
     * from its settings may be older than the files: it may have died between a change and its record. Another file at
     * the path of the picture is shown from here on, and the picture is looked up.
     */
    void attached() {
        final Known was = sKnown.get();
        final boolean taken = isTaken(was) && sKnown.compareAndSet(was, new Known(null, -1, was.identity));
        BackgroundThread.getHandler().post(() -> {
            if (taken) {
                leave(was.path, was.row < 0 ? null : mMedia.pathOf(was.row));
            }
            follow(taken ? was.path : null);
        });
    }

    /** Whether another file lies at the path of the picture. False when that cannot be told. */
    private boolean isTaken(Known known) {
        try {
            return known.path != null && mDisk.stat(known.path) != null
                    && !DecoyFile.isPhoto(mDisk, known.identity, known.path, known.path, true);
        } catch (IOException e) {
            return false;
        }
    }

    /** Whether the file at this path is the picture. When that cannot be told, what was known of the place stays true. */
    private boolean isPicture(Known known, String path, boolean place) {
        try {
            return DecoyFile.isPhoto(mDisk, known.identity, known.path, path, place);
        } catch (IOException e) {
            return place;
        }
    }

    /** An app opened a file; when it is the picture, Tripwire hears of it. */
    void noteOpen(@Nullable String opened, int uid) {
        Known known = sKnown.get();
        if (opened == null || known.isNothing()) {
            return;
        }
        // The casefolded file system ignores invisible code points, so a name with them opens the same file.
        boolean place = known.path != null
                && known.path.equalsIgnoreCase(FileUtils.normalizeAndFilterDefaultIgnorableCodepoints(opened));
        noteFile(known, place ? known.path : opened, place, uid);
    }

    /** As noteOpen, for a thumbnail that is asked for by its row. */
    void noteRow(long id, int uid) {
        Known known = sKnown.get();
        // A death before the id reached the disk leaves a path without a row.
        if (id == known.row || (known.row < 0 && known.path != null)) {
            String path = mMedia.pathOf(id);
            if (path != null) {
                noteFile(known, path, id == known.row || path.equalsIgnoreCase(known.path), uid);
            }
        }
    }

    private void noteFile(Known known, String path, boolean place, int uid) {
        boolean picture = isPicture(known, path, place);
        if (picture) {
            report(uid);
            if (place) {
                renumber(known, path);
            }
        }
        // Renamed, moved, replaced or found again without the media database hearing of it.
        if (picture ? !path.equalsIgnoreCase(known.path) || known.row < 0 : place) {
            BackgroundThread.getHandler().post(() -> follow(path));
        }
    }

    /**
     * The picture was written again with the same content, without the media database hearing of it: it has another
     * number. That is kept at the open, because the app may be about to edit it, and then the number is all that is left.
     */
    private void renumber(Known known, String path) {
        DecoyFile.Identity identity = known.identity;
        if (identity == null) {
            return;
        }
        try {
            DecoyFile.Stat stat = mDisk.stat(path);
            if (stat != null && stat.number != identity.number && sKnown.compareAndSet(known, new Known(known.path,
                    known.row, new DecoyFile.Identity(stat.number, identity.size, identity.sha256)))) {
                keepPlace();
                BackgroundThread.getHandler().post(() -> follow(path));
            }
        } catch (IOException e) {
            Log.w(TAG, "decoy picture not read", e);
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
