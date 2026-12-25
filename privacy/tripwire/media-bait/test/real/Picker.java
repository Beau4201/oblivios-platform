package com.android.providers.media;

import android.database.Cursor;

import com.android.providers.media.photopicker.data.ExternalDbFacade;

import org.robolectric.util.ReflectionHelpers;

import java.util.TreeMap;
import java.util.TreeSet;

/** What the photo picker keeps of this provider: it adds what changed since the last time, then removes what was deleted. */
final class Picker {
    private final TreeSet<Long> mKept = new TreeSet<>();
    private long mGeneration;

    void sync(RealProvider host) {
        ExternalDbFacade facade = ReflectionHelpers.getField(host.provider, "mExternalDbFacade");
        long now = host.db(DatabaseHelper::getGeneration);
        read(facade.queryMedia(mGeneration, null, null, 1000, null, 0), mKept, true);
        read(facade.queryDeletedMedia(mGeneration), mKept, false);
        mGeneration = now;
    }

    private static void read(Cursor rows, TreeSet<Long> kept, boolean add) {
        try (Cursor c = rows) {
            c.moveToPosition(-1); // the facade leaves it on a row; another process starts before the first
            while (c.moveToNext()) {
                long id = c.getLong(0);
                if (add) {
                    kept.add(id);
                } else {
                    kept.remove(id);
                }
            }
        }
    }

    /** The files that the picker offers now. */
    TreeSet<String> offers(RealProvider host) {
        TreeMap<Long, String> files = host.db(db -> {
            TreeMap<Long, String> all = new TreeMap<>();
            try (Cursor c = db.rawQuery("SELECT _id, _data FROM files WHERE media_type IN (1, 3)", null)) {
                while (c.moveToNext()) {
                    all.put(c.getLong(0), c.getString(1));
                }
            }
            return all;
        });
        TreeSet<String> offers = new TreeSet<>();
        for (long id : mKept) {
            offers.add(files.getOrDefault(id, "a row that is gone: " + id));
        }
        return offers;
    }
}
