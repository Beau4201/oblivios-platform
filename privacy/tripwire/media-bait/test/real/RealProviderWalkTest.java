package com.android.providers.media;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.test.StateWalk;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeSet;

/**
 * Any order of the things that people, apps and computers do to files, on the real class (ADR-524). After each event: the
 * gallery and the photo picker are shown every file but the photo, also when they look only once, only an open of the
 * photo is counted, and the photo is the file that the rule of ADR-522 names.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class,
        instrumentedPackages = {"com.android.providers.media.metrics", "com.android.providers.media.backupandrestore"},
        shadows = {HostOs.class, RealProvider.ShadowDrm.class, RealProvider.ShadowGos.class,
                RealProvider.ShadowBackup.class, RealProvider.ShadowMetrics.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class RealProviderWalkTest {
    private static final String[] FOLDERS = {"DCIM/Camera", "Pictures", "Download", "Music", "Movies", "Documents"};
    private static final String[] ENDS = {".jpg", ".png", ".mp4", ".mp3", ".m3u", ".pdf"};
    private static final int LENGTH = 12;
    /** Other names, folders and contents for the same events. */
    private static final long SEED = Long.getLong("seed", 1);
    /** The same events with an ordinary file in the place of the photo: what the provider does by itself. */
    private static final boolean BARE = Boolean.getBoolean("bare");

    enum Kind {
        PHOTO_RENAMED, OWN_RENAMED, OWN_OVER_PHOTO, PHOTO_OVER_OWN, PHOTO_MOVED_ON_DISK, PHOTO_OVER_OWN_ON_DISK,
        OWN_OVER_PHOTO_ON_DISK, PHOTO_EDITED, PHOTO_COPIED, PHOTO_DELETED, PHOTO_BACK, SWITCHED_OFF, PAGE_OPENED, RESTARTED
    }

    /** With dies, what the event left for the background threads is never done: the process dies right after it. */
    record Event(Kind kind, int variant, boolean dies) {
        @Override public String toString() { return kind + "" + variant + (dies ? "_AND_DIES" : ""); }
    }

    private static List<Event> events() {
        List<Event> events = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            if (BARE && kind == Kind.SWITCHED_OFF) continue;
            // A photo can only come back while it is nowhere, which is seldom.
            int times = kind == Kind.PHOTO_BACK ? 5 : kind == Kind.PHOTO_DELETED ? 2 : 1;
            for (int i = 0; i < times; i++) {
                events.add(new Event(kind, 1, false));
                events.add(new Event(kind, 2, false));
                // A word that plants is said again when the page opens again, so a death there leaves nothing to ask.
                if (kind.compareTo(Kind.PAGE_OPENED) < 0) events.add(new Event(kind, 1, true));
            }
        }
        Collections.shuffle(events, new Random(SEED));
        return events;
    }

    @Test public void anyOrder() {
        int problems = StateWalk.run(Host::new, events(), Integer.getInteger("walks", 60), LENGTH, Map.of());
        System.out.println("PROBE the gallery was told " + Watch.sTold + " times");
        if (problems != 0) throw new AssertionError(problems + " problems");
    }

    private static final class Host implements StateWalk.World<Event> {
        private static RealProvider sLast;

        private RealProvider mHost;
        private Random mRandom = new Random(SEED);
        private int mName;
        /** Where the photo is; null when it is nowhere. */
        private File mPhoto;
        /** What the photo holds or held; null when nothing is the photo any more. */
        private byte[] mContent;
        /** The one gallery that looks: that of a walk before this one would look at each change too. */
        private static Watch sWatch;
        private final Picker mPicker = new Picker();
        private boolean mDying;
        private boolean mGone;
        private boolean mDied;
        private String mBroken;

        Host() {
            try {
                HostOs.NUMBERS.clear();
                if (sLast != null) sLast.arm(false, true);
                sLast = mHost = new RealProvider();
                for (int i = 0; i < 3; i++) write(name(), own());
                plant();
                watch();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        @Override public boolean step(Event event) {
            try {
                if (!can(event.kind)) return false;
                mRandom = new Random(SEED * 7919 + event.kind.ordinal() * 31L + event.variant + 1009L * mName);
                before();
                if (event.dies) {
                    mDying = true;
                    mDied = true;
                    mGone = false;
                    try {
                        sLast = mHost = mHost.dieAfter(() -> act(event));
                    } finally {
                        mDying = false;
                    }
                    mHost.idle();
                    if (mGone) gone();
                    watch();
                } else {
                    act(event);
                }
                mHost.idle();
            } catch (Exception | AssertionError e) {
                fail(e);
            }
            return true;
        }

        @Override public String broken() {
            try {
                if (mBroken == null) {
                    if (!BARE) sWatch.check();
                    check();
                }
            } catch (Exception | AssertionError e) {
                fail(e);
            }
            return mBroken;
        }

        /** In words without values: the words before the colon. */
        private void fail(Throwable e) {
            if (Boolean.getBoolean("trace")) System.out.println("TRACE " + e);
            mBroken = e instanceof AssertionError && e.getMessage() != null ? e.getMessage().split(":")[0] : "throws " + e.getClass().getSimpleName();
        }

        private boolean can(Kind kind) throws Exception {
            return switch (kind) {
                case PHOTO_RENAMED, PHOTO_MOVED_ON_DISK, PHOTO_EDITED, PHOTO_COPIED, PHOTO_DELETED -> mPhoto != null;
                case OWN_RENAMED -> !owned().isEmpty();
                case OWN_OVER_PHOTO, PHOTO_OVER_OWN, PHOTO_OVER_OWN_ON_DISK, OWN_OVER_PHOTO_ON_DISK -> mPhoto != null && !owned().isEmpty();
                case PHOTO_BACK -> mPhoto == null && mContent != null;
                case SWITCHED_OFF, PAGE_OPENED, RESTARTED -> true;
            };
        }

        private void act(Event event) throws Exception {
            File own = pick(owned());
            File old = mPhoto;
            switch (event.kind) {
                case PHOTO_RENAMED -> mPhoto = mHost.rename(mPhoto, name());
                case OWN_RENAMED -> mHost.rename(own, name());
                case OWN_OVER_PHOTO -> { mHost.rename(own, below(mPhoto)); gone(); }
                case PHOTO_OVER_OWN -> mPhoto = mHost.rename(mPhoto, below(own));
                case PHOTO_MOVED_ON_DISK -> { mPhoto = mHost.renameOnDisk(old, name()); scanBoth(old, mPhoto); }
                case PHOTO_OVER_OWN_ON_DISK -> { mPhoto = mHost.renameOnDisk(old, below(own)); scanBoth(old, mPhoto); }
                case OWN_OVER_PHOTO_ON_DISK -> { mHost.renameOnDisk(own, below(old)); scanBoth(own, old); gone(); }
                case PHOTO_EDITED -> {
                    mHost.counts(mPhoto); // an edit begins with an open
                    Files.write(mPhoto.toPath(), new byte[1 + mRandom.nextInt(9)], StandardOpenOption.APPEND);
                    if (event.variant == 2) mPhoto = mHost.rename(mPhoto, name());
                    mHost.scan(mPhoto);
                    mContent = Files.readAllBytes(mPhoto.toPath());
                }
                case PHOTO_COPIED -> write(name(), mContent);
                case PHOTO_DELETED -> {
                    if (event.variant == 2) {
                        int errno = mHost.provider.deleteFileForFuse(mPhoto.getPath(), RealProvider.SHELL);
                        if (errno != 0) throw new AssertionError("a delete is refused: " + errno);
                        mHost.idle();
                    } else {
                        Files.delete(mPhoto.toPath());
                        mHost.scan(mPhoto);
                    }
                    gone();
                }
                case PHOTO_BACK -> { sWatch.back(); mPhoto = write(name(), mContent); }
                case SWITCHED_OFF -> {
                    TreeSet<String> left = files();
                    if (mPhoto != null) left.remove(mPhoto.getPath());
                    if (mHost.arm(false, true) == null) throw new AssertionError("the switch is not confirmed");
                    if (!left.equals(files())) throw new AssertionError("the switch leaves other files: " + files() + " of " + left);
                    mPhoto = null;
                    mContent = null;
                }
                case PAGE_OPENED -> {
                    if (mPhoto == null) {
                        plant();
                        before();
                    } else if (!BARE) {
                        mHost.arm(true, false);
                    }
                }
                case RESTARTED -> { mHost.idle(); sLast = mHost = new RealProvider(false); watch(); }
            }
        }

        private void watch() throws Exception {
            if (sWatch != null) {
                mHost.context.getContentResolver().unregisterContentObserver(sWatch);
            }
            sWatch = new Watch(mHost);
            before();
        }

        private void before() throws Exception {
            sWatch.before(mPhoto == null ? null : Files.getAttribute(mPhoto.toPath(), "unix:ino"), mContent);
        }

        private void plant() throws Exception {
            if (BARE) {
                mContent = own();
                mPhoto = write(name(), mContent);
                return;
            }
            mHost.arm(true, false);
            String told = mHost.path();
            if (told == null) throw new AssertionError("nothing is planted");
            mPhoto = new File(told);
            mContent = Files.readAllBytes(mPhoto.toPath());
        }

        /** The photo is destroyed: a copy of its content takes its place, whichever is found; without one it is nowhere. */
        private void gone() throws Exception {
            mPhoto = null;
            mGone = true;
            if (BARE || mDying) return;
            mHost.idle();
            List<File> copies = new ArrayList<>();
            for (String file : files()) {
                if (Arrays.equals(mContent, Files.readAllBytes(Path.of(file)))) copies.add(new File(file));
            }
            String told = mHost.path();
            if (copies.isEmpty() ? told != null : told == null || !copies.contains(new File(told))) {
                throw new AssertionError("a destroyed photo is told to be somewhere else than at a copy: " + told + " of " + copies);
            }
            if (told != null) mPhoto = new File(told);
        }

        private void check() throws Exception {
            if (BARE) {
                offers();
                return;
            }
            String told = mHost.path();
            if (!Objects.equals(told, mPhoto == null ? null : mPhoto.getPath())) {
                throw new AssertionError("the photo is told to be somewhere else: " + told + " for " + mPhoto);
            }
            TreeSet<String> expected = files();
            if (mPhoto != null && !expected.remove(mPhoto.getPath())) throw new AssertionError("the model lost the photo");
            TreeSet<String> shown = new TreeSet<>(mHost.all());
            shown.removeIf(f -> new File(f).isDirectory());
            if (!expected.equals(shown)) throw new AssertionError("the gallery is shown other files: " + shown + " of " + expected);
            if (mPhoto != null && mHost.picker().contains("=" + mPhoto.getName())) throw new AssertionError("the picker is shown the photo");
            TreeSet<String> media = offers();
            if (mPhoto != null && media.contains(mPhoto.getPath())) throw new AssertionError("the picker offers the photo");
            if (mPhoto != null && !mHost.counts(mPhoto)) throw new AssertionError("an open of the photo is not counted");
            File own = pick(owned());
            if (own != null && mHost.counts(own)) throw new AssertionError("an open of an own file is counted: " + own);
            if (!Objects.equals(told, mHost.path())) throw new AssertionError("an open moved the photo: " + mHost.path());
        }

        private TreeSet<String> offers() {
            mPicker.sync(mHost);
            Picker fresh = new Picker();
            fresh.sync(mHost);
            TreeSet<String> media = fresh.offers(mHost);
            TreeSet<String> offers = mPicker.offers(mHost);
            if (mDied) {
                // The provider keeps its list of what the picker has to drop in the background: a death before that leaves
                // the picker wrong about any file, so only the photo is asked for (-Dbare=true shows it).
                media.addAll(offers);
                return media;
            }
            if (!media.equals(offers)) throw new AssertionError("the picker offers other files: " + offers + " of " + media);
            return media;
        }

        private void scanBoth(File a, File b) {
            boolean first = mRandom.nextBoolean();
            mHost.scan(first ? a : b);
            mHost.scan(first ? b : a);
        }

        private byte[] own() {
            byte[] content = new byte[1 + mRandom.nextInt(50)];
            mRandom.nextBytes(content);
            return content;
        }

        private File write(String name, byte[] content) throws Exception { return mHost.file(name, content); }

        private String name() { return FOLDERS[mRandom.nextInt(6)] + "/f" + mName++ + ENDS[mRandom.nextInt(6)]; }

        private List<File> owned() throws Exception {
            List<File> owned = new ArrayList<>();
            for (String file : files()) if (mPhoto == null || !file.equals(mPhoto.getPath())) owned.add(new File(file));
            return owned;
        }

        private File pick(List<File> files) { return files.isEmpty() ? null : files.get(mRandom.nextInt(files.size())); }
    }

    private static String below(File file) { return RealProvider.ROOT.toPath().relativize(file.toPath()).toString(); }

    private static TreeSet<String> files() throws Exception {
        try (java.util.stream.Stream<Path> paths = Files.walk(RealProvider.ROOT.toPath())) {
            TreeSet<String> files = new TreeSet<>();
            paths.filter(Files::isRegularFile).map(Path::toString)
                    .filter(f -> !f.contains("/.thumbnails/") && !f.endsWith(".nomedia")).forEach(files::add);
            return files;
        }
    }
}
