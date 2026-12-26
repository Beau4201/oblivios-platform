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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * ObliviOS (ADR-520): which file is the decoy photo, and where it is now. It is known by the file number, the size and
 * the digest of its content, so that a rename, a move or a copy back does not lose it.
 */
final class DecoyFile {
    /** The kernel takes no longer path, the closing zero included. */
    private static final int PATH_MAX = 4096;

    static final class Identity {
        final long number;
        final long size;
        final String sha256;

        Identity(long number, long size, String sha256) {
            this.number = number;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    static final class Stat {
        final long number;
        final long size;

        Stat(long number, long size) {
            this.number = number;
            this.size = size;
        }
    }

    interface Disk {
        boolean mounted();

        /** Null when no regular file of the primary volume is there, or when an app keeps it from everyone. */
        Stat stat(String path) throws IOException;

        /** Null when no file is there any more, or when an app keeps it from everyone. */
        String sha256(String path) throws IOException;

        /** Whether the path is in a folder that belongs to one app. */
        boolean isPrivate(String path);

        /**
         * Puts every regular file of this size on the primary volume into the list. Throws when a part of the volume
         * could not be listed, after the rest is in the list.
         */
        void ofSize(long size, List<String> into) throws IOException;
    }

    private DecoyFile() {}

    /**
     * Whether the path is below Android/data or Android/obb, where an app decides who may list and read its own folder,
     * also for MediaProvider. Those two folders themselves belong to no app.
     */
    static boolean isInAppFolder(Path root, Path path) {
        for (String folder : new String[] {"Android/data/", "Android/obb/"}) {
            String prefix = root + "/" + folder;
            if (path.toString().regionMatches(true, 0, prefix, 0, prefix.length())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Puts every regular file of this size under the root into the list. Throws when a part could not be listed, after
     * the rest is in the list. What an app can do to its own folder is no such part, or one app could stop every search:
     * it can lock the folder, and it can make a path that is too long for anyone to open.
     */
    static void walk(Path root, long size, List<String> into) throws IOException {
        IOException[] unlisted = new IOException[1];
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile() && attributes.size() == size) {
                    into.add(file.toString());
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                // An entry that vanished during the walk is no unlisted part of the volume; the volume itself is.
                if (!(e instanceof NoSuchFileException && !file.equals(root))
                        && !(e instanceof AccessDeniedException && isInAppFolder(root, file))
                        && file.toString().getBytes(StandardCharsets.UTF_8).length < PATH_MAX) {
                    unlisted[0] = e;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException e) {
                return e == null ? FileVisitResult.CONTINUE : visitFileFailed(directory, e);
            }
        });
        if (unlisted[0] != null) {
            throw unlisted[0];
        }
    }

    /** What the file at this path is known by; null when no file is there. */
    static Identity identify(Disk disk, String path) throws IOException {
        Stat stat = disk.stat(path);
        String sha256 = stat == null ? null : disk.sha256(path);
        return sha256 == null ? null : new Identity(stat.number, stat.size, sha256);
    }

    /**
     * Whether the file at this path is the photo. This is the one rule, for a row that is written, for an open and for a
     * search:
     * - At a place of the photo, its known path or the path of its row, the file number is enough: it was edited there.
     *   With no identity, after a death between the write and the record, the place is all there is.
     * - Anywhere else the content has to be that of the photo: a file number is given out again, and a file of the owner
     *   is never taken for the photo.
     * - A copy has the content and another number. It is an ordinary file as long as the photo is at its known path, and
     *   the photo itself when that is gone: it was moved to a computer and back. A copy that an app holds in its own
     *   folder is no decoy, because no other app can open it.
     */
    static boolean isPhoto(Disk disk, Identity identity, String known, String path, boolean place) throws IOException {
        Stat there = disk.stat(path);
        if (there == null || identity == null) {
            return there != null && place;
        }
        boolean sameNumber = there.number == identity.number;
        if (place && sameNumber) {
            return true;
        }
        if (there.size != identity.size || !identity.sha256.equals(disk.sha256(path))) {
            return false;
        }
        return place || sameNumber
                || (!disk.isPrivate(path) && (known == null || !isPhoto(disk, identity, known, known, true)));
    }

    /**
     * Where the photo is now; null when it is nowhere. The file with its number comes before a copy, wherever it is.
     * Throws when it cannot be told. The known path, the path of its row and the hint may each be null.
     */
    static String find(Disk disk, Identity identity, String known, String row, String hint) throws IOException {
        if (!disk.mounted()) {
            throw new IOException("storage not mounted");
        }
        Search search = new Search(disk, identity);
        if (search.isPhoto(known, true) || search.isPhoto(row, true) || search.isPhoto(hint, false)) {
            return search.photo;
        }
        if (identity != null) {
            List<String> walked = new ArrayList<>();
            try {
                disk.ofSize(identity.size, walked);
            } catch (IOException e) {
                // The file with the number is certain whatever the unlisted part holds; without it nothing is said.
                search.unread = e;
            }
            for (String path : walked) {
                if (search.isPhoto(path, false)) {
                    return search.photo;
                }
            }
        }
        // What could not be read may be the photo: it is not said to be gone, and no copy takes its place.
        if (search.unread != null) {
            throw search.unread;
        }
        return search.copy;
    }

    private static final class Search {
        private final Disk mDisk;
        private final Identity mIdentity;
        String photo;
        String copy;
        IOException unread;

        Search(Disk disk, Identity identity) {
            mDisk = disk;
            mIdentity = identity;
        }

        /** Whether the file at this path is the photo itself; a copy is kept for when there is none. */
        boolean isPhoto(String path, boolean place) {
            if (path == null) {
                return false;
            }
            try {
                if (!DecoyFile.isPhoto(mDisk, mIdentity, null, path, place)) {
                    return false;
                }
                Stat stat = mDisk.stat(path);
                if (mIdentity == null || (stat != null && stat.number == mIdentity.number)) {
                    photo = path;
                    return true;
                }
                if (copy == null) {
                    copy = path;
                }
            } catch (IOException e) {
                unread = e;
            }
            return false;
        }
    }
}
