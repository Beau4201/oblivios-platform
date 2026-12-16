package android.util;

import java.util.ArrayList;
import java.util.TreeMap;

/** Stub: sorted int-keyed map with the accessors of android.util.SparseArray that the tests need. */
public class SparseArray<E> {
    private final TreeMap<Integer, E> mMap = new TreeMap<>();

    public int size() {
        return mMap.size();
    }

    public E get(int key) {
        return mMap.get(key);
    }

    public void put(int key, E value) {
        mMap.put(key, value);
    }

    public void append(int key, E value) {
        mMap.put(key, value);
    }

    public void remove(int key) {
        mMap.remove(key);
    }

    public boolean contains(int key) {
        return mMap.containsKey(key);
    }

    public int keyAt(int index) {
        return new ArrayList<>(mMap.keySet()).get(index);
    }

    public E valueAt(int index) {
        return new ArrayList<>(mMap.values()).get(index);
    }
}
