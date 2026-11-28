package com.github.mxsm.rain.uid.client.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.mxsm.rain.uid.client.Config;
import com.github.mxsm.rain.uid.core.segment.Segment;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConcurrentSegmentCacheHitTest {
    @Test
    void concurrentFirstAccessReservesOnceAndEveryCallerReceivesADifferentId() throws Exception {
        int callers = 32;
        Config options = new Config();
        options.setSegmentNum(1);
        options.setThreshold(0);
        AtomicInteger reservations = new AtomicInteger();
        var sdk = new SegmentUidGeneratorClientImpl(options) {
            @Override
            public List<Segment> getSegments(String name, int count) {
                reservations.incrementAndGet();
                return List.of(new Segment(1, callers + 1));
            }
        };
        var ready = new CountDownLatch(callers);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = new ArrayList<Future<Long>>();
            for (int index = 0; index < callers; index++) {
                pending.add(workers.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("test start timed out"); }
                    return sdk.getUIDFromLocalCache("orders");
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            var ids = new HashSet<Long>();
            for (var result : pending) {
                assertTrue(ids.add(result.get(5, TimeUnit.SECONDS)));
            }
            assertEquals(callers, ids.size());
            assertEquals(1, reservations.get());
        } finally {
            start.countDown();
            sdk.shutdown();
        }
    }
}
