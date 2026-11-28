package com.github.mxsm.rain.uid.core.segment;

import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.Function;

/** Concurrent lookups with per-key initialization and bounded insertion-order retention. */
final class BoundedCache<V> {

    private final ConcurrentHashMap<String, V> values = new ConcurrentHashMap<>();
    private final LinkedHashSet<String> order = new LinkedHashSet<>();
    private final LongAdder evictions = new LongAdder();
    private final int capacity;
    private final Consumer<V> onEvict;

    BoundedCache(int capacity, Consumer<V> onEvict) {
        if (capacity < 1) {
            throw new IllegalArgumentException("Cache capacity must be positive");
        }
        this.capacity = capacity;
        this.onEvict = onEvict;
    }

    V getIfPresent(String key) {
        return values.get(key);
    }

    V getOrLoad(String key, Function<String, V> loader) {
        V existing = getIfPresent(key);
        if (existing != null) {
            return existing;
        }
        V loaded = values.computeIfAbsent(key, loader);
        synchronized (order) {
            if (values.get(key) == loaded && order.add(key) && order.size() > capacity) {
                V evicted = values.remove(order.removeFirst());
                evictions.increment();
                onEvict.accept(evicted);
            }
        }
        return loaded;
    }

    int size() {
        return values.size();
    }

    long evictions() {
        return evictions.sum();
    }
}
