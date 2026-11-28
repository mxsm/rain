package com.github.mxsm.rain.uid.core.snowflake;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.function.LongConsumer;

/** Accessed under the generator lock. Only publish a larger window after the writer confirms durability. */
final class SnowflakeTimeWindow {
    private final long previousGenerationUpperBound;
    private final long maximum;
    private final long width;
    private final LongConsumer persist;
    private long reservedThrough;

    SnowflakeTimeWindow(long previousGenerationUpperBound, long maximum, long width, LongConsumer persist) {
        if (previousGenerationUpperBound < -1 || previousGenerationUpperBound > maximum) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, "Invalid durable Snowflake time window");
        }
        this.previousGenerationUpperBound = previousGenerationUpperBound;
        this.reservedThrough = previousGenerationUpperBound;
        this.maximum = maximum;
        this.width = width;
        this.persist = persist;
    }

    void check(long tick) {
        if (tick < 0 || tick > maximum) {
            throw new UidUnavailableException(ErrorCode.UID_UNAVAILABLE, "Snowflake timestamp is outside the layout");
        }
        if (tick <= previousGenerationUpperBound) {
            throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                "The previous worker generation reserved timestamps through " + previousGenerationUpperBound);
        }
        if (tick > reservedThrough) {
            long upper = tick + Math.min(width - 1, maximum - tick);
            persist.accept(upper);
            reservedThrough = upper;
        }
    }
}
