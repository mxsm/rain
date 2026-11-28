package com.github.mxsm.rain.uid.core.segment;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SegmentCacheEvictionTest {

    @Test
    void manyKeysAndAliasesReturnToTheConfiguredBound() {
        AtomicInteger cursor = new AtomicInteger();
        var generator = new TestGenerator(key -> key.toLowerCase(Locale.ROOT), 4) {
            @Override
            public SegmentPanel createSegmentPanel(String key, int count) {
                return new SegmentPanel(key, count, 0, List.of(new Segment(cursor.getAndAdd(10), 10)), null);
            }
        };
        var ids = new HashSet<Long>();
        for (int i = 0; i < 100; i++) {
            assertTrue(ids.add(generator.getUID("key" + i)));
            assertTrue(ids.add(generator.getUID("KEY" + i)));
        }
        var stats = generator.cacheStats();
        assertEquals(4, stats.panels());
        assertEquals(4, stats.aliases());
        assertEquals(96, stats.panelEvictions());
        assertEquals(196, stats.aliasEvictions());
        assertEquals(96, stats.discardedSegments());
    }

    @Test
    void activeCallFinishesAfterEvictionAndLateDeliveryStaysWithRetiredPanel() throws Exception {
        AtomicInteger generation = new AtomicInteger();
        AtomicReference<SegmentPanel> original = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        var generator = new TestGenerator(null, 1) {
            @Override
            public SegmentPanel createSegmentPanel(String key, int count) {
                int index = generation.incrementAndGet();
                if (index == 1) {
                    return new SegmentPanel(key, count, 0, List.of(), (owner, requested) -> {
                        original.set(owner);
                        started.countDown();
                    }, 5_000);
                }
                return new SegmentPanel(key, count, 0, List.of(new Segment(index * 100L, 10)), null);
            }
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> generator.getUID("first"));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertEquals(200, generator.getUID("second"));
            assertEquals(300, generator.getUID("first"));
            SegmentPanel old = original.get();
            assertTrue(old.addSegment(new Segment(100, 10)));
            old.refillFinished();
            assertEquals(100L, first.get(2, TimeUnit.SECONDS));
            assertFalse(old.addSegment(new Segment(1000, 10)));
            assertEquals(301, generator.getUID("first"));
            assertEquals(3, generator.cacheStats().discardedSegments());
        }
    }
    private abstract static class TestGenerator extends AbstractSegmentUidGenerator {
        TestGenerator(java.util.function.Function<String, String> lookup, int capacity) {
            super(1, lookup, capacity);
        }

        @Override
        public List<Segment> getSegments(String key, int count) {
            throw new UnsupportedOperationException();
        }
    }
}
