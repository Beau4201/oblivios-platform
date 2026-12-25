package com.android.providers.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Host test of where the decoy photo is (ADR-520). */
public final class DecoyFileTest {
    private static final DecoyFile.Identity PHOTO = new DecoyFile.Identity(7, 100, "aa");
    private static final String STORED = "/s";
    private static int sRun;

    private record Held(long number, long size, String sha256) {}

    private static final class FakeDisk implements DecoyFile.Disk {
        final Map<String, Held> files = new HashMap<>();
        final Set<String> unreadable = new HashSet<>();
        boolean mounted = true;
        boolean failWalk;
        int walks;

        FakeDisk with(String path, long number, long size, String sha256) {
            files.put(path, new Held(number, size, sha256));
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
        public String sha256(String path) throws IOException {
            Held held = files.get(path);
            if (held == null) {
                throw new IOException("gone " + path);
            }
            return held.sha256();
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
        storedFileIsTheAnswer();
        anotherFileAtTheStoredPathIsNotThePhoto();
        anotherFileAtTheStoredPathAndThePhotoElsewhere();
        storedPhotoEditedInPlaceIsThePhoto();
        storedPhotoWrittenAgainIsThePhoto();
        withoutIdentityTheStoredFileIsTheAnswer();
        hintFindsAMovedPhoto();
        walkFindsAMovedPhoto();
        reusedNumberIsNotThePhoto();
        copyIsNotThePhoto();
        otherSizeIsNotThePhoto();
        noIdentityAndNoFileIsGone();
        unmountedThrows();
        unreadableAndNoMatchThrows();
        unreadableAndAMatchAnswers();
        storedUnreadableThrows();
        failedWalkThrows();
        failedWalkWithAMatchAnswers();
        lockedAppFolderIsNoUnlistedPart();
        lockedOtherFolderIsUnlisted();
        System.out.println("DecoyFileTest: " + sRun + " cases passed");
    }

    private static void storedFileIsTheAnswer() throws IOException {
        FakeDisk disk = new FakeDisk().with(STORED, 7, 100, "aa");
        is("storedFileIsTheAnswer", STORED, find(disk, PHOTO));
        is("storedFileIsTheAnswer walks", 0, disk.walks);
    }

    private static void anotherFileAtTheStoredPathIsNotThePhoto() throws IOException {
        is("anotherFileAtTheStoredPathIsNotThePhoto", null,
                find(new FakeDisk().with(STORED, 9, 5, "zz"), PHOTO));
    }

    private static void anotherFileAtTheStoredPathAndThePhotoElsewhere() throws IOException {
        is("anotherFileAtTheStoredPathAndThePhotoElsewhere", "/w",
                find(new FakeDisk().with(STORED, 9, 100, "bb").with("/w", 7, 100, "aa"), PHOTO));
    }

    private static void storedPhotoEditedInPlaceIsThePhoto() throws IOException {
        is("storedPhotoEditedInPlaceIsThePhoto", STORED, find(new FakeDisk().with(STORED, 7, 90, "cc"), PHOTO));
    }

    private static void storedPhotoWrittenAgainIsThePhoto() throws IOException {
        is("storedPhotoWrittenAgainIsThePhoto", STORED, find(new FakeDisk().with(STORED, 8, 100, "aa"), PHOTO));
    }

    private static void withoutIdentityTheStoredFileIsTheAnswer() throws IOException {
        is("withoutIdentityTheStoredFileIsTheAnswer", STORED, find(new FakeDisk().with(STORED, 9, 5, "zz"), null));
    }

    private static void hintFindsAMovedPhoto() throws IOException {
        FakeDisk disk = new FakeDisk().with("/h", 7, 100, "aa");
        is("hintFindsAMovedPhoto", "/h", find(disk, PHOTO, "/h"));
        is("hintFindsAMovedPhoto walks", 0, disk.walks);
    }

    private static void walkFindsAMovedPhoto() throws IOException {
        is("walkFindsAMovedPhoto", "/w", find(new FakeDisk().with("/w", 7, 100, "aa"), PHOTO));
    }

    private static void reusedNumberIsNotThePhoto() throws IOException {
        is("reusedNumberIsNotThePhoto", null, find(new FakeDisk().with("/w", 7, 100, "bb"), PHOTO));
    }

    private static void copyIsNotThePhoto() throws IOException {
        is("copyIsNotThePhoto", null, find(new FakeDisk().with("/w", 8, 100, "aa"), PHOTO));
    }

    private static void otherSizeIsNotThePhoto() throws IOException {
        is("otherSizeIsNotThePhoto", null, find(new FakeDisk().with("/h", 7, 99, "aa"), PHOTO, "/h"));
    }

    private static void noIdentityAndNoFileIsGone() throws IOException {
        is("noIdentityAndNoFileIsGone", null, find(new FakeDisk().with("/w", 7, 100, "aa"), null));
    }

    private static void unmountedThrows() {
        FakeDisk disk = new FakeDisk().with(STORED, 7, 100, "aa");
        disk.mounted = false;
        fails("unmountedThrows", disk);
    }

    private static void unreadableAndNoMatchThrows() {
        FakeDisk disk = new FakeDisk();
        disk.unreadable.add("/bad");
        fails("unreadableAndNoMatchThrows", disk, "/bad");
    }

    private static void unreadableAndAMatchAnswers() throws IOException {
        FakeDisk disk = new FakeDisk().with("/w", 7, 100, "aa");
        disk.unreadable.add("/bad");
        is("unreadableAndAMatchAnswers", "/w", find(disk, PHOTO, "/bad"));
    }

    private static void storedUnreadableThrows() {
        FakeDisk disk = new FakeDisk().with("/w", 7, 100, "aa");
        disk.unreadable.add(STORED);
        fails("storedUnreadableThrows", disk);
    }

    private static void failedWalkThrows() {
        FakeDisk disk = new FakeDisk();
        disk.failWalk = true;
        fails("failedWalkThrows", disk);
    }

    private static void failedWalkWithAMatchAnswers() throws IOException {
        FakeDisk disk = new FakeDisk().with("/w", 7, 100, "aa");
        disk.failWalk = true;
        is("failedWalkWithAMatchAnswers", "/w", find(disk, PHOTO));
    }

    // The real walk on real directories: an app can take the right to list its own folder, also from MediaProvider.
    private static void lockedAppFolderIsNoUnlistedPart() throws IOException {
        for (String folder : new String[] {"Android/data/an.app/locked", "android/OBB/an.app/locked"}) {
            Path root = Files.createTempDirectory("decoy");
            Path photo = Files.createDirectories(root.resolve("DCIM")).resolve("photo");
            Files.write(photo, new byte[100]);
            Path moved = Files.createDirectories(root.resolve(folder).getParent()).resolve("readable");
            Files.write(moved, new byte[100]);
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
            try {
                DecoyFile.walk(root, 100, new ArrayList<>());
                throw new AssertionError("lockedOtherFolderIsUnlisted " + folder + ": no IOException");
            } catch (IOException expected) {
                sRun++;
            }
            remove(root, locked);
        }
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

    private static String find(FakeDisk disk, DecoyFile.Identity identity, String... hints) throws IOException {
        return DecoyFile.find(disk, identity, STORED, List.of(hints));
    }

    private static void is(String name, Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(name + ": expected " + expected + ", got " + actual);
        }
        sRun++;
    }

    private static void fails(String name, FakeDisk disk, String... hints) {
        try {
            String found = find(disk, PHOTO, hints);
            throw new AssertionError(name + ": expected an IOException, got " + found);
        } catch (IOException expected) {
            sRun++;
        }
    }
}
