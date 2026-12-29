package com.android.externalstorage;

import static com.android.externalstorage.RealFiles.ROOT;
import static com.android.externalstorage.RealFiles.later;
import static com.android.externalstorage.RealFiles.number;
import static com.android.externalstorage.RealFiles.sAnswer;
import static com.android.externalstorage.RealFiles.sThrows;
import static com.android.externalstorage.RealFiles.told;

import android.os.Bundle;

import com.android.providers.media.HostOs;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.test.StateWalk;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;

/**
 * Any order of changes of the files, of answers of the media provider and of time (ADR-524). Files never hides a file of
 * the owner, and never shows the photo that it was told of; what changed since is right a second after the next answer.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class, shadows = {HostOs.class, RealFiles.NoVolumes.class, RealFiles.NoWatching.class})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class FilesWalkTest {
    private static final String[] FOLDERS = {"DCIM/Camera", "Pictures"};
    private static final long SEED = Long.getLong("seed", 1);

    enum Event {
        PHOTO_MOVED, PHOTO_EDITED, PHOTO_DELETED, PHOTO_COPIED, OWN_MOVED, OWN_AT_THE_OLD_PLACE, COPY_AT_THE_OLD_PLACE,
        FOLDER_AT_THE_OLD_PLACE, SILENT, ANSWERS, SOON, LATER, LISTED, RESTARTED, SWITCHED_OFF
    }

    @After public void tearDown() throws Exception { RealFiles.clear(); }

    @Test public void anyOrder() {
        int problems = StateWalk.run(Host::new, List.of(Event.values()), 20 * Integer.getInteger("walks", 60), 14, Map.of());
        if (problems != 0) throw new AssertionError(problems + " problems");
    }

    private static final class Host implements StateWalk.World<Event> {
        private final RealFiles mHost;
        private final Random mRandom = new Random(SEED);
        private int mName;
        private File mPhoto;
        private long mNumber;
        private byte[] mContent;
        /** A path that the photo had. */
        private File mOld;
        /** What the provider may know: every answer since the last one that it surely has, and null for no answer. */
        private final List<Bundle> mTold = new ArrayList<>();
        private String mBroken;

        Host() {
            try {
                mHost = new RealFiles();
                for (int i = 0; i < 3; i++) RealFiles.file(name(), content());
                mContent = content();
                mPhoto = RealFiles.file(name(), mContent);
                mNumber = number(mPhoto);
                say();
                settle();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        /** The media provider follows each change at once. */
        private void say() throws Exception {
            sAnswer = mContent == null ? new Bundle() : told(mPhoto, mNumber, mContent);
            mTold.add(sAnswer);
        }

        /** Asked again and answered: from here on only the last answer is known. */
        private void settle() throws Exception {
            later(1_001);
            mHost.isMissing("primary:DCIM");
            mHost.listed("primary:" + FOLDERS[0], false);
            if (!sThrows) mTold.subList(0, mTold.size() - 1).clear();
        }

        @Override public boolean step(Event event) throws Exception {
            File old = mPhoto;
            boolean free = mOld != null && !mOld.exists();
            switch (event) {
                case PHOTO_MOVED, PHOTO_EDITED, PHOTO_COPIED -> { if (mPhoto == null) return false; }
                case PHOTO_DELETED, SWITCHED_OFF -> { if (mPhoto == null) return false; mOld = mPhoto; }
                case OWN_AT_THE_OLD_PLACE, FOLDER_AT_THE_OLD_PLACE -> { if (!free) return false; }
                case COPY_AT_THE_OLD_PLACE -> { if (!free || mPhoto == null) return false; }
                default -> { }
            }
            switch (event) {
                case PHOTO_MOVED -> {
                    mPhoto = new File(ROOT, name());
                    mPhoto.getParentFile().mkdirs();
                    Files.move(old.toPath(), mPhoto.toPath());
                    mOld = old;
                }
                case PHOTO_EDITED -> {
                    Files.write(mPhoto.toPath(), content(), StandardOpenOption.APPEND);
                    mContent = Files.readAllBytes(mPhoto.toPath());
                }
                case PHOTO_DELETED -> {
                    Files.delete(mPhoto.toPath());
                    mPhoto = files().stream().map(File::new).filter(f -> Arrays.equals(read(f), mContent)).findFirst().orElse(null);
                    if (mPhoto != null) mNumber = number(mPhoto);
                }
                case PHOTO_COPIED -> RealFiles.file(name(), mContent);
                case OWN_MOVED -> {
                    TreeSet<String> own = files();
                    if (mPhoto != null) own.remove(mPhoto.getPath());
                    if (own.isEmpty()) return false;
                    File to = new File(ROOT, name());
                    to.getParentFile().mkdirs();
                    Files.move(Path.of(own.first()), to.toPath());
                }
                case OWN_AT_THE_OLD_PLACE -> Files.write(mOld.toPath(), content());
                case COPY_AT_THE_OLD_PLACE -> Files.write(mOld.toPath(), mContent);
                case FOLDER_AT_THE_OLD_PLACE -> Files.createDirectory(mOld.toPath());
                case SILENT -> { if (sThrows) return false; sThrows = true; mTold.add(null); }
                case ANSWERS -> { if (!sThrows) return false; sThrows = false; }
                case SOON -> later(101);
                case LATER -> later(1_001);
                case LISTED -> mHost.listed("primary:" + FOLDERS[mRandom.nextInt(2)], true);
                case RESTARTED -> {
                    mHost.start();
                    // Until the first answer it knows nothing, and leaves out every picture.
                    if (!sThrows) settle(); else mTold.add(null);
                }
                case SWITCHED_OFF -> { Files.delete(mPhoto.toPath()); mPhoto = null; mContent = null; }
            }
            say();
            return true;
        }

        @Override public String broken() throws Exception {
            if (mBroken != null) return mBroken;
            TreeSet<String> shown = shown();
            for (String path : all()) {
                File file = new File(path);
                boolean hidden = !shown.contains(path);
                if (hidden && mTold.stream().noneMatch(told -> isTold(told, file))) return mBroken = "a file that is not the photo is hidden";
                if (!hidden && mTold.stream().allMatch(told -> isTold(told, file))) return mBroken = "the photo is shown";
            }
            if (!sThrows) {
                settle();
                TreeSet<String> expected = all();
                if (mPhoto != null) expected.remove(mPhoto.getPath());
                shown = shown();
                if (!expected.equals(shown)) return mBroken = expected.containsAll(shown) ? "after an answer a file is hidden" : "after an answer the photo is shown";
            }
            return null;
        }

        /** The rule of ADR-522 for one answer; null is no answer, and then every picture is left out (REB-55). */
        private boolean isTold(Bundle told, File file) {
            if (told == null) return file.isFile();
            if (!told.containsKey("file") || !file.isFile()) return false;
            try {
                boolean place = file.getPath().equals(told.getString("path"));
                boolean sameNumber = number(file) == told.getLong("file");
                byte[] content = read(file);
                boolean same = content.length == told.getLong("size") && told(file).getString("sha256").equals(told.getString("sha256"));
                return place && sameNumber || (place || sameNumber) && same;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        /** What Files shows by its lists; each list and each question by id have to say the same. */
        private TreeSet<String> shown() throws Exception {
            TreeSet<String> shown = new TreeSet<>();
            for (String folder : FOLDERS) {
                if (!new File(ROOT, folder).isDirectory()) continue;
                TreeSet<String> names = mHost.listed("primary:" + folder, false);
                if (!names.equals(mHost.listed("primary:" + folder, true))) throw new AssertionError("two lists differ");
                for (String name : names) shown.add(ROOT + "/" + folder + "/" + name);
            }
            for (String path : all()) {
                if (mHost.isMissing("primary:" + path.substring(ROOT.getPath().length() + 1)) == shown.contains(path)) throw new AssertionError("a list and an id differ");
            }
            return shown;
        }

        private static TreeSet<String> all() throws Exception {
            TreeSet<String> all = new TreeSet<>();
            for (String folder : FOLDERS) {
                File[] files = new File(ROOT, folder).listFiles();
                if (files != null) for (File file : files) all.add(file.getPath());
            }
            return all;
        }

        private static TreeSet<String> files() throws Exception {
            TreeSet<String> files = all();
            files.removeIf(f -> !new File(f).isFile());
            return files;
        }

        private static byte[] read(File file) {
            try {
                return Files.readAllBytes(file.toPath());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        }

        private byte[] content() {
            byte[] content = new byte[5 + mRandom.nextInt(20)];
            mRandom.nextBytes(content);
            return content;
        }

        private String name() { return FOLDERS[mRandom.nextInt(2)] + "/f" + mName++ + ".jpg"; }
    }
}
