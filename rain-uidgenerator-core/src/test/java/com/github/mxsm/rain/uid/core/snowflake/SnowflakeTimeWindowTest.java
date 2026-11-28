package com.github.mxsm.rain.uid.core.snowflake;

import static org.junit.jupiter.api.Assertions.*;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SnowflakeTimeWindowTest {
    @Test
    void restartAndRollbackCannotReuseAReservedOrUnreturnedTick() {
        AtomicLong durable = new AtomicLong(-1);
        var first = new SnowflakeTimeWindow(durable.get(), 100, 4, durable::set);
        first.check(10);
        first.check(11);
        assertEquals(13, durable.get());
        var next = new SnowflakeTimeWindow(durable.get(), 100, 4, durable::set);
        for (long tick : new long[] {9, 10, 11, 12, 13}) {
            assertThrows(UidUnavailableException.class, () -> next.check(tick));
        }
        next.check(14);
        assertEquals(17, durable.get());
    }

    @Test
    void sameSecondRestartAtAReusedWorkerCannotReturnAnyIdFromThePredecessor() {
        AtomicLong clock = new AtomicLong(System.currentTimeMillis());
        AtomicLong durable = new AtomicLong(-1);
        class Generator extends AbstractSnowflakeUidGenerator {
            Generator() {
                super("2022-05-01", true, 41, 10, 12);
                getBitsAllocator().setMachineId(7);
                initializeTimeWindow(durable.get(), durable::set);
            }
            @Override public long getMachineId() { return 7; }
            @Override protected long currentTimeMillis() { return clock.get(); }
        }
        var predecessor = new Generator();
        java.util.Set<Long> ids = new java.util.HashSet<>();
        assertTrue(ids.add(predecessor.getUID()));
        assertTrue(ids.add(predecessor.getUID()));
        var successor = new Generator();
        assertThrows(UidUnavailableException.class, successor::getUID);
        clock.addAndGet(-1000);
        assertThrows(UidUnavailableException.class, new Generator()::getUID);
        clock.addAndGet(2000);
        assertTrue(ids.add(successor.getUID()));
        assertTrue(ids.add(successor.getUID()));
    }

    @Test
    void writerFailureDoesNotPublishAnUncommittedWindow() {
        AtomicLong attempts = new AtomicLong();
        var window = new SnowflakeTimeWindow(-1, 15, 4, upper -> {
            if (attempts.getAndIncrement() == 1) { throw new IllegalStateException("writer unavailable"); }
        });
        window.check(10);
        window.check(13);
        assertThrows(IllegalStateException.class, () -> window.check(14));
        window.check(14);
        window.check(15);
        assertEquals(3, attempts.get());
    }
}
