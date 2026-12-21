package io.gitlab.icestom.icestom.util;

import java.util.HashMap;
import java.util.Map;

public class BiMap<K, V> {
    private final Map<K, V> forward = new HashMap<>();
    private final Map<V, K> backward = new HashMap<>();

    public void put(K key, V value) {
        if (forward.containsKey(key)) {
            backward.remove(forward.get(key));
        }

        if (backward.containsKey(value)) {
            forward.remove(backward.get(value));
        }

        forward.put(key, value);
        backward.put(value, key);
    }

    public V getByKey(K key) {
        return forward.get(key);
    }

    public K getByValue(V value) {
        return backward.get(value);
    }

    public V removeByKey(K key) {
        V value = forward.remove(key);
        if (value != null) {
            backward.remove(value);
        }
        return value;
    }

    public K removeByValue(V value) {
        K key = backward.remove(value);
        if (key != null) {
            forward.remove(key);
        }
        return key;
    }

    public boolean containsKey(K key) {
        return forward.containsKey(key);
    }

    public boolean containsValue(V value) {
        return backward.containsKey(value);
    }

    public int size() {
        return forward.size();
    }
}