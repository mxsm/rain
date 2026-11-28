package com.github.mxsm.rain.uid.core.segment;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

public class SegmentUidGeneratorCacheDefaultImpl implements SegmentUidGeneratorCache {

    public static final int DEFAULT_MAX_ENTRIES = 1024;
    private final LongAdder discardedSegments = new LongAdder();
    private final BoundedCache<Entry> panels;

    public SegmentUidGeneratorCacheDefaultImpl() {
        this(DEFAULT_MAX_ENTRIES);
    }

    public SegmentUidGeneratorCacheDefaultImpl(int capacity) {
        panels = new BoundedCache<>(capacity, Entry::retire);
    }

    /** A missing or concurrently retired entry returns the same sentinel as an exhausted segment. */
    long getUidIfPresent(String key) {
        Entry entry = panels.getIfPresent(key);
        return entry == null ? Segment.EXHAUSTED : entry.tryGetUid();
    }

    @Override
    public long getUidFromCacheOrElse(String key, Supplier<SegmentPanel> supplier) {
        while (true) {
            Entry entry = panels.getOrLoad(key, ignored -> new Entry(supplier.get()));
            long uid = entry.tryGetUid();
            if (uid != Segment.EXHAUSTED) {
                return uid;
            }
        }
    }

    SegmentCacheStats stats(int capacity, BoundedCache<String> aliases) {
        return new SegmentCacheStats(capacity, panels.size(), aliases.size(), panels.evictions(),
            aliases.evictions(), discardedSegments.sum());
    }

    private final class Entry {
        private final SegmentPanel panel;
        // The sign bit marks eviction. Remaining bits count calls that may finish on this panel.
        private static final int RETIRED = Integer.MIN_VALUE;
        private final AtomicInteger users = new AtomicInteger();

        Entry(SegmentPanel panel) {
            this.panel = panel;
        }

        long tryGetUid() {
            if (!acquire()) {
                return Segment.EXHAUSTED;
            }
            try {
                return panel.getUid();
            } finally {
                release();
            }
        }

        boolean acquire() {
            int count;
            do {
                count = users.get();
                if (count < 0) {
                    return false;
                }
            } while (!users.compareAndSet(count, count + 1));
            return true;
        }

        void retire() {
            if (users.getAndUpdate(count -> count | RETIRED) == 0) {
                panel.discardUnused(discardedSegments);
            }
        }

        void release() {
            if (users.decrementAndGet() == RETIRED) {
                panel.discardUnused(discardedSegments);
            }
        }
    }
}
