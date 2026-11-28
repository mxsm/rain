package com.github.mxsm.rain.uid.core.snowflake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SnowflakeCancellationTest {
    @Test
    void cancellationAtSequenceExhaustionPreservesTheLastIssuedPair() throws Exception {
        AtomicLong millis = new AtomicLong(System.currentTimeMillis());
        CountDownLatch waiting = new CountDownLatch(1);
        CountDownLatch nextWait = new CountDownLatch(1);
        AtomicLong reads = new AtomicLong();
        AtomicLong nextCallerReads = new AtomicLong();
        var generator = new AbstractSnowflakeUidGenerator("2022-05-01", true, 41, 10, 1) {
            @Override public long getMachineId() { return 3; }
            @Override protected long currentTimeMillis() {
                long read = reads.incrementAndGet();
                if (read == 4) { waiting.countDown(); }
                if (Thread.currentThread().isVirtual() && nextCallerReads.incrementAndGet() == 2) { nextWait.countDown(); }
                return millis.get();
            }
        };
        generator.getBitsAllocator().setMachineId(3L);
        long first = generator.getUID();
        long second = generator.getUID();
        assertEquals(first + 1, second);
        var interrupted = new java.util.concurrent.CompletableFuture<Boolean>();
        Thread caller = Thread.ofPlatform().daemon().start(() -> {
            try {
                generator.getUID();
                interrupted.complete(false);
            } catch (UidUnavailableException expected) {
                interrupted.complete(Thread.currentThread().isInterrupted());
            }
        });
        try {
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            caller.interrupt();
            assertTrue(interrupted.get(5, TimeUnit.SECONDS));
            var next = new java.util.concurrent.CompletableFuture<Long>();
            Thread.startVirtualThread(() -> next.complete(generator.getUID()));
            assertTrue(nextWait.await(5, TimeUnit.SECONDS));
            millis.addAndGet(1000);
            long after = next.get(5, TimeUnit.SECONDS);
            assertTrue(after > second);
            assertEquals(0, generator.parseUID(after).getSequence());
        } finally {
            millis.addAndGet(1000);
            caller.interrupt();
        }
    }
}
