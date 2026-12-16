package android.util;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Stub: sorted int-to-int map with the accessors of android.util.SparseIntArray. */
public class SparseIntArray {
    private final TreeMap<Integer, Integer> mMap = new TreeMap<>();

    public SparseIntArray(int initialCapacity) {}

    public int size() {
        return mMap.size();
    }

    public int get(int key, int valueIfKeyNotFound) {
        return mMap.getOrDefault(key, valueIfKeyNotFound);
    }

    public void put(int key, int value) {
        mMap.put(key, value);
    }

    public void delete(int key) {
        mMap.remove(key);
    }

    public int keyAt(int index) {
        return new ArrayList<>(mMap.keySet()).get(index);
    }

    public int valueAt(int index) {
        final List<Integer> values = new ArrayList<>(mMap.values());
        return values.get(index);
    }
}
