package com.github.mxsm.rain.uid.core.snowflake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import org.junit.jupiter.api.Test;

class SnowflakeLayoutTest {
    @Test
    void decodesPersistedIdsInFullAndShortLayouts() {
        for (int timestampBits : new int[] {41, 40}) {
            var generator = generator(timestampBits, 10, 12);
            var fields = generator.parseUID(12293);
            assertEquals(3L, fields.getMachineId());
            assertEquals(5L, fields.getSequence());
            assertEquals("2022-05-01 00:00:00", fields.getTimestamp());
        }
    }

    @Test
    void fieldsRoundTripAtTheirBoundariesIncludingZeroWidth() {
        for (int[] layout : new int[][] {{41, 10, 12}, {40, 10, 12}, {41, 0, 8}, {41, 9, 0}}) {
            var generator = generator(layout[0], layout[1], layout[2]);
            BitsAllocator bits = generator.getBitsAllocator();
            for (long worker : new long[] {0, bits.getMaxMachineId()}) {
                for (long sequence : new long[] {0, bits.getMaxSequence()}) {
                    for (long timestamp : new long[] {0, bits.getMaxTimestamp()}) {
                        long uid = bits.allocate(timestamp, worker, sequence);
                        var fields = generator.parseUID(uid);
                        assertEquals(worker, fields.getMachineId());
                        assertEquals(sequence, fields.getSequence());
                        assertEquals(timestamp, uid >>> (layout[1] + layout[2]));
                        assertEquals(generator.parseUID(bits.allocate(timestamp, 0, 0)).getTimestamp(), fields.getTimestamp());
                    }
                }
            }
        }
        assertThrows(UidGenerateException.class, () -> new BitsAllocator(41, -1, 12));
        assertThrows(UidGenerateException.class, () -> new BitsAllocator(Integer.MAX_VALUE, 10, 12));
    }

    private static AbstractSnowflakeUidGenerator generator(int time, int worker, int sequence) {
        return new AbstractSnowflakeUidGenerator("2022-05-01", false, time, worker, sequence) {
            @Override public long getMachineId() { return 0; }
        };
    }
}
