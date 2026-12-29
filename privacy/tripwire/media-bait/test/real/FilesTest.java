package com.android.externalstorage;

import static com.android.externalstorage.RealFiles.CAMERA;
import static com.android.externalstorage.RealFiles.file;
import static com.android.externalstorage.RealFiles.later;
import static com.android.externalstorage.RealFiles.sAnswer;
import static com.android.externalstorage.RealFiles.sAsked;
import static com.android.externalstorage.RealFiles.sThrows;
import static com.android.externalstorage.RealFiles.told;

import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Point;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;

import com.android.providers.media.HostOs;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;

/** The Files app on the real storage provider, with a media provider that answers what the test says. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class, shadows = {HostOs.class, RealFiles.NoVolumes.class, RealFiles.NoWatching.class})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class FilesTest {
    private static final String PHOTO = CAMERA + "/IMG_1.jpg";

    private RealFiles mHost;
    private File mPhoto;

    @Before public void setUp() throws Exception {
        mHost = new RealFiles();
        mPhoto = file("DCIM/Camera/IMG_1.jpg", "the photo".getBytes());
        file("DCIM/Camera/own.jpg", "own".getBytes());
    }

    @After public void tearDown() throws Exception { RealFiles.clear(); }

    private void lists(String... names) throws Exception {
        for (boolean manage : new boolean[] {false, true}) {
            TreeSet<String> listed = mHost.listed(CAMERA, manage);
            if (!listed.equals(new TreeSet<>(List.of(names)))) throw new AssertionError("manage " + manage + " lists " + listed);
        }
    }

    private void isMissing(String id, boolean missing) {
        if (mHost.isMissing(id) != missing) throw new AssertionError(id + (missing ? " answers" : " is missing"));
    }

    @Test public void photoIsInNoList() throws Exception {
        sAnswer = told(mPhoto);
        lists("own.jpg");
        isMissing(PHOTO, true);
        isMissing(CAMERA + "/own.jpg", false);
        if (mHost.files.getDocumentMetadata(CAMERA).getLong(DocumentsContract.METADATA_TREE_COUNT) != 1) throw new AssertionError("counted");
    }

    @Test public void renamedPhotoAndFileInItsPlace() throws Exception {
        sAnswer = told(mPhoto);
        lists("own.jpg");
        Files.move(mPhoto.toPath(), mPhoto.toPath().resolveSibling("moved.jpg"));
        file("DCIM/Camera/IMG_1.jpg", "another".getBytes());
        lists("own.jpg", "IMG_1.jpg");
    }

    @Test public void editedPhoto() throws Exception {
        sAnswer = told(mPhoto);
        Files.writeString(mPhoto.toPath(), "more", StandardOpenOption.APPEND);
        lists("own.jpg");
    }

    @Test public void folderIsNoPhoto() throws Exception {
        sAnswer = told(mPhoto);
        long number = sAnswer.getLong("file");
        mPhoto.delete();
        mPhoto.mkdir();
        HostOs.NUMBERS.put(mPhoto.getPath(), number);
        lists("own.jpg", "IMG_1.jpg");
        isMissing(PHOTO, false);
    }

    /** The number of a deleted photo is given out again, here to a file of the same size. */
    @Test public void fileWithTheNumberOfTheDeletedPhoto() throws Exception {
        sAnswer = told(mPhoto);
        long number = sAnswer.getLong("file");
        mPhoto.delete();
        File own = file("DCIM/Camera/new.jpg", "not photo".getBytes());
        HostOs.NUMBERS.put(own.getPath(), number);
        lists("own.jpg", "new.jpg");
        isMissing(CAMERA + "/new.jpg", false);
    }

    @Test public void noAnswerIsNotAskedForEveryFile() throws Exception {
        for (int i = 0; i < 200; i++) file("DCIM/Camera/f" + i + ".jpg", ("" + i).getBytes());
        for (boolean fails : new boolean[] {true, false}) {
            sThrows = fails;
            sAsked = 0;
            later(5000);
            mHost.listed(CAMERA, true);
            if (sAsked > 1) throw new AssertionError("one listing asked " + sAsked + " times, throws " + fails);
        }
    }

    @Test public void firstAnswerCountsSoon() throws Exception {
        sThrows = true;
        mHost.listed(CAMERA, true);
        sThrows = false;
        sAnswer = told(mPhoto);
        later(101);
        lists("own.jpg");
    }

    /** A list on the screen: Files asks again when its cursor is told, and only then. */
    private final class Shown implements AutoCloseable {
        final Cursor cursor;
        int told;

        Shown(Cursor cursor) {
            this.cursor = cursor;
            cursor.registerContentObserver(new android.database.ContentObserver(null) {
                @Override public void onChange(boolean self) { told++; }
            });
        }

        @Override public void close() { cursor.close(); }
    }

    private List<Shown> onTheScreen() throws Exception {
        file(".trash-storage/.trashed-9999999999-old.jpg", "old".getBytes());
        return List.of(new Shown(mHost.files.queryChildDocumentsForManage(CAMERA, null, (String) null)),
                new Shown(mHost.files.queryChildDocuments(CAMERA, null, (String) null)),
                new Shown(mHost.files.querySearchDocuments("primary", null, search())),
                new Shown(mHost.files.querySearchDocuments(CAMERA, null, search(), null)),
                new Shown(mHost.files.queryTrashDocuments("primary", null, null, null)),
                new Shown(loaded(loading(FOLDER), FOLDER)),
                new Shown(loaded(loading(VOLUME_SEARCH), VOLUME_SEARCH)),
                new Shown(loaded(loading(FOLDER_SEARCH), FOLDER_SEARCH)));
    }

    /** A list that Files has made on a thread of the provider, and asks for again when it is ready. */
    private interface Async { Cursor query(RealFiles host, Bundle args) throws Exception; }

    private static final Async FOLDER = (host, args) -> host.files.queryChildDocuments(CAMERA, null, args);
    private static final Async VOLUME_SEARCH = (host, args) -> host.files.querySearchDocuments("primary", null, args);
    private static final Async FOLDER_SEARCH = (host, args) -> host.files.querySearchDocuments(CAMERA, null, args, null);

    /** What Files asks the second time, with the number of the list; it is made by now. */
    private Bundle loading(Async list) throws Exception {
        org.robolectric.Shadows.shadowOf((android.app.Application) org.robolectric.RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.MANAGE_DOCUMENTS);
        Bundle args = search();
        args.putBoolean("android:query-arg-use-async", true);
        Bundle again = search();
        try (Cursor loading = list.query(mHost, args)) {
            Bundle extras = loading.getExtras();
            if (!extras.getBoolean(DocumentsContract.EXTRA_LOADING)) throw new AssertionError("not made on a thread of the provider");
            java.util.concurrent.ThreadPoolExecutor loaders = org.robolectric.util.ReflectionHelpers.getField(mHost.files, "mFetchExecutor");
            while (loaders.getCompletedTaskCount() < loaders.getTaskCount()) Thread.sleep(1);
            extras.remove(DocumentsContract.EXTRA_LOADING);
            again.putAll(extras);
        }
        return again;
    }

    private Cursor loaded(Bundle again, Async list) throws Exception {
        Cursor made = list.query(mHost, again);
        if (made.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)) throw new AssertionError("the list was not kept");
        return made;
    }

    /** REB-98: the answer comes after the list was made and before the app has it: nobody listens at that moment. */
    @Test public void answerBeforeAnAsynchronousListIsTaken() throws Exception {
        for (Async list : List.of(FOLDER, VOLUME_SEARCH, FOLDER_SEARCH)) {
            mHost.start();
            sThrows = true;
            Bundle again = loading(list);
            sThrows = false;
            sAnswer = told(mPhoto);
            RealFiles.background(2000);
            try (Shown shown = new Shown(loaded(again, list))) {
                if (shown.cursor.getCount() != 0) throw new AssertionError("this list was made after the answer");
                RealFiles.background(1000);
                if (shown.told == 0) throw new AssertionError("an asynchronous list lacks the pictures and is not told");
            }
        }
    }

    /** TW3-REV-76: lists that were made before the first answer are told when it comes, without another question to Files. */
    @Test public void firstAnswerRefreshesTheListsOnTheScreen() throws Exception {
        for (boolean fails : new boolean[] {true, false}) {
            mHost.start();
            sThrows = fails;
            sAnswer = null;
            List<Shown> lists = onTheScreen();
            RealFiles.background(50);
            sThrows = false;
            sAnswer = told(mPhoto);
            for (Shown list : lists) if (list.told != 0) throw new AssertionError("told before the answer");
            RealFiles.background(1000);
            for (Shown list : lists) if (list.told == 0) throw new AssertionError("list " + lists.indexOf(list) + " lacks the pictures and is not told, throws " + fails);
            lists("own.jpg");
            int before = lists.get(0).told;
            RealFiles.background(200_000);
            if (lists.get(0).told != before) throw new AssertionError("told again");
            for (Shown list : lists) list.close();
        }
    }

    /** Runs this right after the provider noted that a question failed, which it writes to the log. */
    private static void afterAFailure(Callable<?> what) {
        PrintStream before = ShadowLog.stream;
        ShadowLog.stream = new PrintStream(OutputStream.nullOutputStream()) {
            @Override public void println(String line) {
                if (!line.contains("no answer on the decoy path")) return;
                ShadowLog.stream = before;
                try {
                    what.call();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        };
    }

    /**
     * TW3-REV-77: the answer comes while the list is made: it is told too, and not before somebody can listen to it. Each file is
     * the photo once, as the disk says which is listed first.
     */
    @Test public void answerInTheMiddleOfAList() throws Exception {
        answerInTheMiddle(false);
    }

    /** The same for a list that takes so long that those who were told of the answer asked again before its end. */
    @Test public void answerInTheMiddleOfALongList() throws Exception {
        answerInTheMiddle(true);
    }

    private void answerInTheMiddle(boolean isLong) throws Exception {
        List<File> photos = new ArrayList<>();
        for (int i = 0; i < 20; i++) photos.add(file("DCIM/Camera/f" + i + ".jpg", ("" + i).getBytes()));
        int incomplete = 0;
        for (File photo : photos) {
            mHost.start();
            sThrows = true;
            sAsked = 0;
            afterAFailure(() -> {
                later(101);
                sThrows = false;
                sAnswer = told(photo);
                // the first look at a file is after the answer, which counts for a second
                if (isLong) HostOs.sMeanwhile = new HostOs.Meanwhile("isTripwireDecoy", true, () -> RealFiles.behind(900));
                return null;
            });
            Cursor made = mHost.files.queryChildDocumentsForManage(CAMERA, null, (String) null);
            RealFiles.behind(50);  // on its way to the app, which listens only then
            try (Shown list = new Shown(made)) {
                if (sAsked != 2) throw new AssertionError("asked " + sAsked + " times, so the answer did not come in the middle");
                TreeSet<String> names = new TreeSet<>();
                while (list.cursor.moveToNext()) names.add(list.cursor.getString(list.cursor.getColumnIndexOrThrow("_display_name")));
                if (names.contains(photo.getName())) throw new AssertionError("lists the photo");
                RealFiles.background(1000);
                // The two of the set-up and the others of this test.
                if (names.size() == photos.size() + 1) continue;
                incomplete++;
                if (list.told == 0) throw new AssertionError("lacks a picture and is not told");
            }
        }
        if (incomplete == 0) throw new AssertionError("no list was made before the answer");
    }

    /** Without an answer the questions end; the answer that there is no photo brings the own pictures back (REB-55). */
    @Test public void noAnswerEver() throws Exception {
        sThrows = true;
        List<Shown> lists = onTheScreen();
        sAsked = 0;
        RealFiles.background(600_000);
        if (sAsked < 5 || sAsked > 12) throw new AssertionError("asked " + sAsked + " times");
        int asked = sAsked;
        RealFiles.background(6_000_000);
        if (sAsked != asked) throw new AssertionError("asked without an end");
        mHost.listed(CAMERA, true);
        sThrows = false;
        sAnswer = new Bundle();
        RealFiles.background(1000);
        for (Shown list : lists) if (list.told == 0) throw new AssertionError("list " + lists.indexOf(list) + " lacks the pictures and is not told");
        lists("own.jpg", "IMG_1.jpg");
    }

    /** The first list of a process that gets its answer is not made twice. */
    @Test public void answeredListIsNotRefreshed() throws Exception {
        sAnswer = told(mPhoto);
        for (Shown list : onTheScreen()) {
            RealFiles.background(1000);
            if (list.told != 0) throw new AssertionError("told");
        }
    }

    /** REB-55: another photo may have been planted since the last answer, so every picture stays away until the next one. */
    @Test public void noAnswerAfterAnAnswerHidesEveryPicture() throws Exception {
        file("DCIM/Camera/note.txt", "note".getBytes());
        sAnswer = told(mPhoto);
        lists("own.jpg", "note.txt");
        sThrows = true;
        sAsked = 0;
        later(5000);
        lists("note.txt");
        if (sAsked != 1) throw new AssertionError("asked " + sAsked);
        sThrows = false;
        later(101);
        lists("own.jpg", "note.txt");
        if (sAsked != 2) throw new AssertionError("asked again after " + sAsked);
    }

    @Test public void noPhotoHidesNothing() throws Exception {
        sAnswer = new Bundle();
        lists("own.jpg", "IMG_1.jpg");
    }

    // --- every door of the provider, read from its classes ---

    /** Methods that take a document in another place than the first too. */
    private static final Set<String> MORE_IDS = Set.of("copyDocument", "moveDocument", "removeDocument", "isChildDocument", "findDocumentPath");

    /** The public methods of the provider that take a document, a root or a folder by its id. */
    private static List<Method> doors() {
        List<Method> doors = new ArrayList<>();
        Set<String> seen = new TreeSet<>();
        for (Class<?> type = ExternalStorageProvider.class; type != DocumentsProvider.class.getSuperclass(); type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                String name = method.getName() + Arrays.toString(method.getParameterTypes());
                if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic() && !method.getName().contains("$")
                        && method.getParameterCount() > 0 && method.getParameterTypes()[0] == String.class
                        && !method.getName().equals("call") && !method.getName().equals("dump") && seen.add(name)) {
                    method.setAccessible(true);
                    doors.add(method);
                }
            }
        }
        return doors;
    }

    private Object[] arguments(Method door, int at, String id) {
        Object[] arguments = new Object[door.getParameterCount()];
        for (int i = 0; i < arguments.length; i++) {
            Class<?> type = door.getParameterTypes()[i];
            boolean isId = i == 0 || MORE_IDS.contains(door.getName());
            arguments[i] = i == at ? id
                    : type == String.class ? isId ? i == 0 ? CAMERA + "/own.jpg" : CAMERA
                            : i == 1 && door.getName().startsWith("open") ? door.getName().equals("openDocument") ? "r" : "image/*"
                            : i == 1 && door.getName().equals("createDocument") ? "image/png"
                            : door.getName().startsWith("querySearch") ? "IMG" : door.getName().startsWith("query") ? null : "x.png"
                    : type == Bundle.class ? search() : type == Point.class ? new Point(96, 96)
                    : type == int.class ? (Object) 0 : type == long.class ? (Object) 0L : type == boolean.class ? (Object) false : null;
        }
        return arguments;
    }

    private static Bundle search() {
        Bundle bundle = new Bundle();
        bundle.putString(DocumentsContract.QUERY_ARG_DISPLAY_NAME, "IMG");
        return bundle;
    }

    /** What the caller gets, in words: every row and column, or the exception. */
    private String answer(Method door, Object[] arguments) {
        try {
            Object answer = door.invoke(mHost.files, arguments);
            if (answer instanceof Cursor c) {
                try (c) {
                    StringBuilder rows = new StringBuilder("rows");
                    while (c.moveToNext()) {
                        rows.append(" |");
                        for (int i = 0; i < c.getColumnCount(); i++) {
                            // The size of a folder is that of its list on this disk, which no phone has.
                            boolean list = c.getColumnName(i).equals("_size") && rows.toString().contains("document/directory");
                            rows.append(' ').append(c.getColumnName(i)).append('=').append(list ? "#" : c.getString(i));
                        }
                    }
                    return rows.toString();
                }
            }
            if (answer instanceof Bundle b) {
                StringBuilder all = new StringBuilder("bundle");
                for (String key : new TreeSet<>(b.keySet())) all.append(' ').append(key).append('=').append(b.get(key));
                return all.toString();
            }
            if (answer instanceof ParcelFileDescriptor || answer instanceof AssetFileDescriptor) return "a file";
            return answer instanceof Object[] array ? Arrays.toString(array) : String.valueOf(answer);
        } catch (InvocationTargetException e) {
            return "throws " + e.getCause();
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    /** Asking by the id of the photo is asking by the id of a file that is not there, at every door. */
    @Test public void photoAnswersAsAMissingFile() throws Exception {
        sAnswer = told(mPhoto);
        List<String> wrong = new ArrayList<>();
        int asked = 0;
        boolean own = false;
        for (Method door : doors()) {
            for (int at = 0; at < door.getParameterCount(); at++) {
                if (door.getParameterTypes()[at] != String.class || (at > 0 && !MORE_IDS.contains(door.getName()))) continue;
                String missing = answer(door, arguments(door, at, CAMERA + "/IMG_2.jpg")).replace("IMG_2", "IMG_#");
                String photo = answer(door, arguments(door, at, PHOTO)).replace("IMG_1", "IMG_#");
                asked++;
                if (!missing.equals(photo)) wrong.add(door.getName() + " at " + at + ": the photo " + photo + ", a missing file " + missing);
                if (!mPhoto.exists()) throw new AssertionError(door.getName() + " at " + at + " deletes the photo");
                own |= !answer(door, arguments(door, at, CAMERA + "/own.jpg")).replace("own", "IMG_#").equals(photo);
                file("DCIM/Camera/own.jpg", "own".getBytes());
            }
        }
        System.out.println("PROBE " + asked + " questions at " + doors().size() + " doors");
        if (!wrong.isEmpty()) throw new AssertionError(wrong.size() + " doors tell of the photo: " + wrong);
        if (!own) throw new AssertionError("a file that is there answers as a missing one: this test asks nothing");
    }

    /** REB-55: the same without an answer, when nobody knows which picture the photo is. */
    @Test public void pictureAnswersAsAMissingFileWithoutAnAnswer() throws Exception {
        sThrows = true;
        List<String> wrong = new ArrayList<>();
        for (Method door : doors()) {
            String missing = answer(door, arguments(door, 0, CAMERA + "/IMG_2.jpg")).replace("IMG_2", "IMG_#");
            String photo = answer(door, arguments(door, 0, PHOTO)).replace("IMG_1", "IMG_#");
            if (!missing.equals(photo)) wrong.add(door.getName() + ": the photo " + photo + ", a missing file " + missing);
            if (!mPhoto.exists()) throw new AssertionError(door.getName() + " deletes the photo");
        }
        if (!wrong.isEmpty()) throw new AssertionError(wrong.size() + " doors tell of the photo: " + wrong);
    }

    /** An answer that breaks when it is read is no answer, and is not asked again for every file. */
    @Test public void brokenAnswerIsNoAnswer() throws Exception {
        android.os.Parcel content = android.os.Parcel.obtain();
        content.writeInt(1);
        content.writeString("path");
        content.writeInt(999);  // no type of a value
        android.os.Parcel parcel = android.os.Parcel.obtain();
        parcel.writeInt(content.dataSize());
        parcel.writeInt(0x4C444E42);  // the mark of a Bundle
        parcel.appendFrom(content, 0, content.dataSize());
        parcel.setDataPosition(0);
        sAnswer = parcel.readBundle(getClass().getClassLoader());
        lists();
        if (sAsked != 1) throw new AssertionError("asked " + sAsked);
    }

    /** The volume with the photo is the volume without it, at every door that shows more than one file. */
    @Test public void volumeAnswersAsWithoutThePhoto() throws Exception {
        file("DCIM/Camera/IMG_0.jpg", "a second own".getBytes());
        sAnswer = told(mPhoto);
        Map<String, String> with = world();
        Files.delete(mPhoto.toPath());
        sAnswer = new Bundle();
        later(5000);
        Map<String, String> without = world();
        List<String> wrong = new ArrayList<>();
        with.forEach((door, answer) -> { if (!answer.equals(without.get(door))) wrong.add(door + ": " + answer + ", without it " + without.get(door)); });
        if (Boolean.getBoolean("trace")) with.forEach((door, answer) -> System.out.println("PROBE " + door + ": " + answer));
        long shown = with.values().stream().filter(answer -> answer.contains("IMG_0.jpg")).count();
        System.out.println("PROBE " + with.size() + " questions, " + shown + " answers show the own files");
        if (!wrong.isEmpty()) throw new AssertionError(wrong.size() + " doors tell of the photo: " + wrong);
        if (shown < 3) throw new AssertionError("the own files are in " + shown + " answers: this test asks nothing");
    }

    private Map<String, String> world() throws Exception {
        // The time of the folder is that of its last change, which a file system keeps for every file.
        Files.setLastModifiedTime(mPhoto.getParentFile().toPath(), FileTime.fromMillis(1_000_000_000_000L));
        Map<String, String> world = new TreeMap<>();
        for (Method door : doors()) {
            if (!door.getName().matches("(query|get|find|is).*")) continue;
            for (String id : new String[] {"primary", "primary:", "primary:DCIM", CAMERA}) {
                Object[] arguments = arguments(door, 0, id);
                if (door.getName().equals("isChildDocument") || door.getName().equals("findDocumentPath")) arguments[1] = PHOTO;
                world.put(door.getName() + Arrays.toString(door.getParameterTypes()) + " of " + id, answer(door, arguments));
            }
        }
        return world;
    }
}
