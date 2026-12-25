package com.android.providers.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Host test of which file is the decoy photo and where it is (ADR-520, ADR-522). It needs no Android. */
public final class DecoyFileTest {
    private static final DecoyFile.Identity PHOTO = new DecoyFile.Identity(7, 100, "aa");
    private static final String KNOWN = "/known";
    private static final String ROW = "/row";
    private static final String HINT = "/hint";
    private static int sRun;

    private record Held(long number, long size, String sha256) {}

    private static final class FakeDisk implements DecoyFile.Disk {
        final Map<String, Held> files = new LinkedHashMap<>();
        final Set<String> unreadable = new HashSet<>();
        boolean mounted = true;
        boolean failWalk;
        int walks;

        FakeDisk with(String path, long number, long size, String sha256) {
            files.put(path, new Held(number, size, sha256));
            return this;
        }

        FakeDisk unreadable(String path) {
            unreadable.add(path);
            return this;
        }

        @Override
        public boolean mounted() {
            return mounted;
        }

        @Override
        public DecoyFile.Stat stat(String path) throws IOException {
            if (unreadable.contains(path)) {
                throw new IOException("unreadable " + path);
            }
            Held held = files.get(path);
            return held == null ? null : new DecoyFile.Stat(held.number(), held.size());
        }

        @Override
        public String sha256(String path) {
            Held held = files.get(path);
            return held == null ? null : held.sha256();
        }

        @Override
        public boolean isPrivate(String path) {
            return path.startsWith("/private/");
        }

        @Override
        public void ofSize(long size, List<String> into) throws IOException {
            walks++;
            files.forEach((path, held) -> {
                if (held.size() == size) {
                    into.add(path);
                }
            });
            // A folder that cannot be listed: what was found elsewhere is already in the list.
            if (failWalk) {
                throw new IOException("walk");
            }
        }
    }

    public static void main(String[] args) throws IOException {
        atItsPlace();
        elsewhere();
        copies();
        notReadable();
        theRule();
        lockedAppFolderIsNoUnlistedPart();
        lockedOtherFolderIsUnlisted();
        aMissingRootIsUnlisted();
        aPathThatIsTooLongIsNoUnlistedPart();
        System.out.println("DecoyFileTest: " + sRun + " cases passed");
    }

    private static void atItsPlace() throws IOException {
        FakeDisk disk = new FakeDisk().with(KNOWN, 7, 100, "aa");
        is("untouched", KNOWN, find(disk, PHOTO));
        is("untouched, walks", 0, disk.walks);
        is("edited in place", KNOWN, find(new FakeDisk().with(KNOWN, 7, 90, "cc"), PHOTO));
        is("written again", KNOWN, find(new FakeDisk().with(KNOWN, 8, 100, "aa"), PHOTO));
        is("another file", null, find(new FakeDisk().with(KNOWN, 9, 100, "zz"), PHOTO));
        is("no identity yet", KNOWN, find(new FakeDisk().with(KNOWN, 9, 5, "zz"), null));
        is("no identity and no file", null, find(new FakeDisk().with("/w", 7, 100, "aa"), null));
        is("edited, and at the path of its row", ROW, find(new FakeDisk().with(ROW, 7, 90, "cc"), PHOTO));
    }

    private static void elsewhere() throws IOException {
        FakeDisk disk = new FakeDisk().with(HINT, 7, 100, "aa");
        is("hint", HINT, find(disk, PHOTO));
        is("hint, walks", 0, disk.walks);
        is("found by the walk", "/w", find(new FakeDisk().with("/w", 7, 100, "aa"), PHOTO));
        is("another file at its place", "/w", find(new FakeDisk().with(KNOWN, 9, 100, "bb").with("/w", 7, 100, "aa"), PHOTO));
        is("its number given out again", null, find(new FakeDisk().with("/w", 7, 100, "bb"), PHOTO));
        is("its number given out again, at the hint", null, find(new FakeDisk().with(HINT, 7, 90, "bb"), PHOTO));
        is("in the folder of an app", "/private/w", find(new FakeDisk().with("/private/w", 7, 100, "aa"), PHOTO));
    }

    private static void copies() throws IOException {
        is("a copy is all there is", "/w", find(new FakeDisk().with("/w", 8, 100, "aa"), PHOTO));
        is("the photo before a copy", "/w", find(new FakeDisk().with(HINT, 8, 100, "aa").with("/w", 7, 100, "aa"), PHOTO));
        is("the photo before a copy at its place", "/w", find(new FakeDisk().with(KNOWN, 8, 100, "aa").with("/w", 7, 100, "aa"), PHOTO));
        is("the copy at its place before another", KNOWN, find(new FakeDisk().with("/w", 8, 100, "aa").with(KNOWN, 9, 100, "aa"), PHOTO));
        is("the copy at its place, and another after it", KNOWN, find(new FakeDisk().with(KNOWN, 9, 100, "aa").with("/w", 8, 100, "aa"), PHOTO));
        is("a copy that an app holds", null, find(new FakeDisk().with("/private/w", 8, 100, "aa"), PHOTO));
    }

    private static void notReadable() throws IOException {
        FakeDisk away = new FakeDisk().with(KNOWN, 7, 100, "aa");
        away.mounted = false;
        fails("not mounted", away);
        fails("the hint", new FakeDisk().unreadable(HINT));
        is("the hint, and the photo elsewhere", "/w", find(new FakeDisk().with("/w", 7, 100, "aa").unreadable(HINT), PHOTO));
        fails("its place, and a copy", new FakeDisk().with("/w", 8, 100, "aa").unreadable(KNOWN));
        FakeDisk walk = new FakeDisk();
        walk.failWalk = true;
        fails("a part of the volume", walk);
        walk.with("/w", 8, 100, "aa");
        fails("a part of the volume, and a copy", walk);
        walk.with("/w", 7, 100, "aa");
        is("a part of the volume, and the photo", "/w", find(walk, PHOTO));
    }

    /** For one file, as a hook asks it. */
    private static void theRule() throws IOException {
        FakeDisk disk = new FakeDisk().with(KNOWN, 7, 100, "aa").with("/copy", 8, 100, "aa").with("/edited", 7, 90, "cc");
        is("a copy beside the photo", false, DecoyFile.isPhoto(disk, PHOTO, KNOWN, "/copy", false));
        is("a copy without the photo", true, DecoyFile.isPhoto(disk, PHOTO, "/nowhere", "/copy", false));
        is("a copy, no place known", true, DecoyFile.isPhoto(disk, PHOTO, null, "/copy", false));
        is("written again, at its place", true, DecoyFile.isPhoto(new FakeDisk().with(KNOWN, 8, 100, "aa"), PHOTO, KNOWN, KNOWN, true));
        is("edited, at a place", true, DecoyFile.isPhoto(disk, PHOTO, KNOWN, "/edited", true));
        is("edited, elsewhere", false, DecoyFile.isPhoto(disk, PHOTO, KNOWN, "/edited", false));
        is("no identity, elsewhere", false, DecoyFile.isPhoto(disk, null, KNOWN, "/copy", false));
        is("no file", false, DecoyFile.isPhoto(disk, PHOTO, KNOWN, "/nowhere", true));
        is("identified", 8L, DecoyFile.identify(disk, "/copy").number);
        is("nothing to identify", null, DecoyFile.identify(disk, "/nowhere"));
    }

    // The real walk on real directories: an app can take the right to list its own folder, also from MediaProvider.
    private static void lockedAppFolderIsNoUnlistedPart() throws IOException {
        for (String folder : new String[] {"Android/data/an.app/locked", "android/OBB/an.app/locked"}) {
            Path root = Files.createTempDirectory("decoy");
            Path photo = Files.createDirectories(root.resolve("DCIM")).resolve("photo");
            Files.write(photo, new byte[100]);
            Path moved = Files.createDirectories(root.resolve(folder).getParent()).resolve("readable");
            Files.write(moved, new byte[100]);
            Files.write(root.resolve("DCIM/other"), new byte[99]);
            Path locked = lock(root, folder);
            List<String> found = new ArrayList<>();
            DecoyFile.walk(root, 100, found);
            is("lockedAppFolderIsNoUnlistedPart " + folder, Set.of(photo.toString(), moved.toString()),
                    new HashSet<>(found));
            remove(root, locked);
        }
    }

    private static void lockedOtherFolderIsUnlisted() throws IOException {
        for (String folder : new String[] {"Pictures/locked", "Android/media/an.app/locked", "Android/database/locked",
                "DCIM/Android/data/locked"}) {
            Path root = Files.createTempDirectory("decoy");
            Path locked = lock(root, folder);
            unlisted("lockedOtherFolderIsUnlisted " + folder, root);
            remove(root, locked);
        }
    }

    private static void aMissingRootIsUnlisted() throws IOException {
        Path root = Files.createTempDirectory("decoy");
        Files.delete(root);
        unlisted("aMissingRootIsUnlisted", root);
    }

    /** Nobody can open a file there by its path, MediaProvider neither; an app makes such a folder by a move. */
    private static void aPathThatIsTooLongIsNoUnlistedPart() throws IOException {
        Path root = Files.createTempDirectory("decoy");
        Path photo = root.resolve("photo");
        Files.write(photo, new byte[100]);
        String half = "/d".repeat(1100);
        Path first = Files.createDirectories(Path.of(root + "/a" + half));
        Path second = root.resolve("b");
        Files.createDirectories(Path.of(second + half));
        Files.move(second, first.resolve("b"));
        List<String> found = new ArrayList<>();
        DecoyFile.walk(root, 100, found);
        is("aPathThatIsTooLongIsNoUnlistedPart", List.of(photo.toString()), found);
        Files.move(first.resolve("b"), second);
        remove(root, root);
    }

    private static void unlisted(String name, Path root) {
        try {
            DecoyFile.walk(root, 100, new ArrayList<>());
        } catch (IOException expected) {
            sRun++;
            return;
        }
        throw new AssertionError(name + ": no IOException");
    }

    private static Path lock(Path root, String folder) throws IOException {
        Path locked = Files.createDirectories(root.resolve(folder));
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        if (locked.toFile().canRead()) {
            throw new AssertionError("run this test as a user that a mode can stop, not as root");
        }
        return locked;
    }

    private static void remove(Path root, Path locked) throws IOException {
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static String find(FakeDisk disk, DecoyFile.Identity identity) throws IOException {
        return DecoyFile.find(disk, identity, KNOWN, ROW, HINT);
    }

    private static void is(String name, Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(name + ": expected " + expected + ", got " + actual);
        }
        sRun++;
    }

    private static void fails(String name, FakeDisk disk) {
        try {
            String found = find(disk, PHOTO);
            throw new AssertionError(name + ": expected an IOException, got " + found);
        } catch (IOException expected) {
            sRun++;
        }
    }
}
