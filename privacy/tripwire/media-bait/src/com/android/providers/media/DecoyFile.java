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
import java.util.ArrayList;
import java.util.List;

/**
 * ObliviOS (ADR-520): where the decoy photo is now. It is known by the file number, the size and the digest of what was
 * written, so that a rename or a move does not lose it.
 */
final class DecoyFile {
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

        /** Null when no regular file is there. */
        Stat stat(String path) throws IOException;

        String sha256(String path) throws IOException;

        /**
         * Puts every regular file of this size on the primary volume into the list. Throws when a part of the volume
         * could not be listed, after the rest is in the list.
         */
        void ofSize(long size, List<String> into) throws IOException;
    }

    private DecoyFile() {}

    /** Where the photo is now; null when it is nowhere. Throws when that cannot be told. */
    static String find(Disk disk, Identity identity, String stored, List<String> hints) throws IOException {
        if (!disk.mounted()) {
            throw new IOException("storage not mounted");
        }
        // Another file may have been renamed to the stored path: the switch must not delete a file of the owner. With
        // no identity, after a death between the write and the record, the path is all there is.
        if (stored != null) {
            Stat there = disk.stat(stored);
            if (there != null && (identity == null || there.number == identity.number
                    || (there.size == identity.size && identity.sha256.equals(disk.sha256(stored))))) {
                return stored;
            }
        }
        if (identity == null) {
            return null;
        }
        Search search = new Search(disk, identity);
        for (String path : hints) {
            if (search.isPhoto(path)) {
                return path;
            }
        }
        List<String> walked = new ArrayList<>();
        try {
            disk.ofSize(identity.size, walked);
        } catch (IOException e) {
            // A match elsewhere is certain whatever the unlisted part holds; without one the photo is not said gone.
            search.unread = e;
        }
        for (String path : walked) {
            if (search.isPhoto(path)) {
                return path;
            }
        }
        // A file that could not be read may be the photo: it is not said to be gone.
        if (search.unread != null) {
            throw search.unread;
        }
        return null;
    }

    private static final class Search {
        private final Disk mDisk;
        private final Identity mIdentity;
        IOException unread;

        Search(Disk disk, Identity identity) {
            mDisk = disk;
            mIdentity = identity;
        }

        boolean isPhoto(String path) {
            try {
                Stat stat = mDisk.stat(path);
                // The digest keeps a reused file number from naming a file of the owner; it is read last.
                return stat != null && stat.number == mIdentity.number && stat.size == mIdentity.size
                        && mIdentity.sha256.equals(mDisk.sha256(path));
            } catch (IOException e) {
                unread = e;
                return false;
            }
        }
    }
}
