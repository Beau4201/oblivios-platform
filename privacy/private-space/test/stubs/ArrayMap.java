package android.util;

import java.util.ArrayList;
import java.util.List;

/** Stub: insertion-ordered map with the index accessors of android.util.ArrayMap. */
public class ArrayMap<K, V> {
    private final List<K> mKeys = new ArrayList<>();
    private final List<V> mValues = new ArrayList<>();

    public int size() {
        return mKeys.size();
    }

    public K keyAt(int index) {
        return mKeys.get(index);
    }

    public V valueAt(int index) {
        return mValues.get(index);
    }

    public V get(Object key) {
        final int i = mKeys.indexOf(key);
        return i < 0 ? null : mValues.get(i);
    }

    public V put(K key, V value) {
        final int i = mKeys.indexOf(key);
        if (i >= 0) {
            return mValues.set(i, value);
        }
        mKeys.add(key);
        mValues.add(value);
        return null;
    }

    public V remove(Object key) {
        final int i = mKeys.indexOf(key);
        return i < 0 ? null : removeAt(i);
    }

    public V removeAt(int index) {
        mKeys.remove(index);
        return mValues.remove(index);
    }
}
