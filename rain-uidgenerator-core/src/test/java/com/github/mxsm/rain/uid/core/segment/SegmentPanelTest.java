package com.github.mxsm.rain.uid.core.segment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SegmentPanelTest {

    @Test
    void refillsOnceWhenInventoryReachesThreshold() {
        AtomicInteger refillCount = new AtomicInteger();
        AtomicLong nextStart = new AtomicLong(100);
        SegmentPanel panel = new SegmentPanel("biz", 2, 50, List.of(new Segment(1, 2)), (segmentPanel, segmentNum) -> {
            refillCount.incrementAndGet();
            segmentPanel.addSegment(new Segment(nextStart.getAndAdd(100), 2));
            segmentPanel.refillFinished();
        });

        assertEquals(1, panel.getUid());
        assertEquals(2, panel.getUid());
        assertEquals(100, panel.getUid());
        assertTrue(refillCount.get() >= 1);
    }

    @Test
    void generatesUniqueIdsUnderConcurrency() throws Exception {
        AtomicLong nextStart = new AtomicLong(1);
        SegmentPanel panel = new SegmentPanel("biz", 8, 50, segments(nextStart, 8), (segmentPanel, segmentNum) -> {
            segmentPanel.addSegment(segments(nextStart, segmentNum));
            segmentPanel.refillFinished();
        });
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        ExecutorService executor = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 8; i++) {
            executor.submit(() -> {
                for (int j = 0; j < 100; j++) {
                    ids.add(panel.getUid());
                }
            });
        }
        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(800, ids.size());
        assertEquals(800, new HashSet<>(ids).size());
    }

    @Test
    void throwsUnavailableWhenNoSegmentArrivesBeforeTimeout() {
        SegmentPanel panel = new SegmentPanel("biz", 1, 50, List.of(), null, 10);

        assertThrows(UidUnavailableException.class, panel::getUid);
    }

    @Test
    void reportsRejectedSegmentsWhenQueueIsFull() {
        SegmentPanel panel = new SegmentPanel("biz", 1, 50, List.of(new Segment(1, 100)), null);

        assertTrue(panel.addSegment(new Segment(100, 100)));
        assertFalse(panel.addSegment(new Segment(200, 100)));
    }

    @Test
    void fullInventoryDoesNotReserveExtraSegmentsAtMaximumThreshold() {
        AtomicInteger allocated = new AtomicInteger(2);
        AtomicInteger discarded = new AtomicInteger();
        SegmentPanel panel = new SegmentPanel("full", 2, 100,
            List.of(new Segment(0, 1), new Segment(1, 1)), (owner, count) -> {
                assertTrue(count > 0);
                for (int i = 0; i < count; i++) {
                    if (!owner.addSegment(new Segment(allocated.getAndIncrement(), 1))) {
                        discarded.incrementAndGet();
                    }
                }
                owner.refillFinished();
            });
        assertEquals(0L, panel.getUid());
        assertEquals(2, allocated.get());
        for (int expected = 1; expected < 100; expected++) {
            assertEquals(expected, panel.getUid());
        }
        int unused = allocated.get() - 100;
        assertTrue(unused >= 0 && unused <= 2);
        assertEquals(0, discarded.get());
        System.out.printf("In-memory inventory: allocated=%d consumed=100 unused=%d discarded=%d%n",
            allocated.get(), unused, discarded.get());
    }

    private static List<Segment> segments(AtomicLong nextStart, int segmentNum) {
        return java.util.stream.IntStream.range(0, segmentNum)
            .mapToObj(index -> new Segment(nextStart.getAndAdd(100), 100))
            .toList();
    }
}
