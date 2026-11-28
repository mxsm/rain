package com.github.mxsm.rain.uid.core.snowflake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import com.github.mxsm.rain.uid.core.utils.DateUtils;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SnowflakeTimestampRangeTest {
    private static final long EPOCH = DateUtils.parseDate("2022-05-01", "yyyy-MM-dd").getTime();

    @Test
    void validatesStartupAndGenerationAtEachBoundaryInBothModes() {
        for (boolean seconds : new boolean[] {false, true}) {
            long unit = seconds ? 1000 : 1;
            for (long delta : new long[] {-1, 0, 7, 8}) {
                AtomicLong clock = new AtomicLong(EPOCH + delta * unit);
                var generator = new TimedGenerator(seconds, clock);
                if (delta < 0 || delta > 7) {
                    assertEquals(ErrorCode.UID_UNAVAILABLE,
                        assertThrows(UidUnavailableException.class, generator::validateClockAtStartup).getErrorCode());
                    assertThrows(UidUnavailableException.class, generator::getUID);
                } else {
                    generator.validateClockAtStartup();
                    assertEquals(delta, generator.getUID() >>> 2);
                }
            }
        }
    }

    @Test
    void expiredThirtyTwoBitMillisecondLayoutIsRejected() {
        var generator = new AbstractSnowflakeUidGenerator("2022-05-01", false, 32, 19, 12) {
            @Override public long getMachineId() { return 3; }
            @Override protected long currentTimeMillis() { return EPOCH + (1L << 32); }
        };
        generator.getBitsAllocator().setMachineId(3);
        assertThrows(UidUnavailableException.class, generator::validateClockAtStartup);
        assertThrows(UidUnavailableException.class, generator::getUID);
    }

    @Test
    void rejectsRolloverAtTheLastUsableTickWithoutCorruptingSequenceState() {
        for (boolean seconds : new boolean[] {false, true}) {
            long unit = seconds ? 1000 : 1;
            AtomicLong clock = new AtomicLong(EPOCH + 7 * unit);
            var generator = new TimedGenerator(seconds, clock);
            long first = generator.getUID();
            assertEquals(first + 1, generator.getUID());
            generator.advanceDuringNextWait = unit;
            assertThrows(UidUnavailableException.class, generator::getUID);
            assertTrue(generator.reads > 3);
        }
    }

    private static final class TimedGenerator extends AbstractSnowflakeUidGenerator {
        final AtomicLong clock;
        long advanceDuringNextWait;
        int reads;

        TimedGenerator(boolean seconds, AtomicLong clock) {
            super("2022-05-01", seconds, 3, 1, 1);
            this.clock = clock;
            getBitsAllocator().setMachineId(0);
        }

        @Override public long getMachineId() { return 0; }
        @Override protected long currentTimeMillis() {
            if (++reads >= 4 && advanceDuringNextWait != 0) {
                clock.addAndGet(advanceDuringNextWait);
                advanceDuringNextWait = 0;
            }
            return clock.get();
        }
    }
}
