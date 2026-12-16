package android.util;

import java.util.TreeMap;

/** Stub: int-to-boolean map with the accessors of android.util.SparseBooleanArray that the tests need. */
public class SparseBooleanArray {
    private final TreeMap<Integer, Boolean> mMap = new TreeMap<>();

    public boolean get(int key) {
        return mMap.getOrDefault(key, false);
    }

    public void put(int key, boolean value) {
        mMap.put(key, value);
    }

    public void delete(int key) {
        mMap.remove(key);
    }
}
