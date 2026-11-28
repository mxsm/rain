package com.github.mxsm.rain.uid.core.snowflake;

import com.github.mxsm.rain.uid.core.SnowflakeUidGenerator;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;
import com.github.mxsm.rain.uid.core.utils.DateUtils;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.Date;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author mxsm
 * @date 2022/5/3 16:09
 * @Since 1.0.0
 */
public abstract class AbstractSnowflakeUidGenerator implements SnowflakeUidGenerator {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractSnowflakeUidGenerator.class);

    private String epoch;

    private long epochTime;

    private volatile long lastTimestamp = -1L;

    private volatile long seqNum = 0;

    private AtomicLong lastTimestampAtomic = new AtomicLong(-1);

    private AtomicLong seqNumAtomic = new AtomicLong(0);

    private boolean timeBitsSecond;

    private BitsAllocator bitsAllocator;

    private SnowflakeTimeWindow timeWindow;

    protected final String layoutKey() {
        return (timeBitsSecond ? "seconds:" : "millis:") + epochTime + ":" + bitsAllocator.getTimestampBits()
            + ":" + bitsAllocator.getMachineIdBits() + ":" + bitsAllocator.getSequenceBits();
    }

    protected final void initializeTimeWindow(long previousUpperBound, java.util.function.LongConsumer persist) {
        timeWindow = new SnowflakeTimeWindow(previousUpperBound, bitsAllocator.getMaxTimestamp(),
            timeBitsSecond ? 1L : 1000L, persist);
    }

    private void reserveTimestamp(long timestamp) {
        if (timeWindow != null) {
            timeWindow.check(timestamp);
        }
    }

    private Object lockStandard = new Object();

    private Object lockExt = new Object();

    private Lock lock = new ReentrantLock();

    private final long maxBackwardMillis;

    private final long maxBackwardSeconds;

    public AbstractSnowflakeUidGenerator(String epoch, boolean timeBitsSecond, int timestampBits, int machineIdBits, int sequenceBits) {
        this(epoch, timeBitsSecond, timestampBits, machineIdBits, sequenceBits, 1000L);
    }

    public AbstractSnowflakeUidGenerator(String epoch, boolean timeBitsSecond, int timestampBits, int machineIdBits,
        int sequenceBits, long maxBackwardMillis) {
        this.epoch = epoch;
        this.timeBitsSecond = timeBitsSecond;
        long epochMill = DateUtils.parseDate(epoch, "yyyy-MM-dd").getTime();
        this.epochTime = timeBitsSecond ? TimeUnit.MILLISECONDS.toSeconds(epochMill) : epochMill;
        this.bitsAllocator = new BitsAllocator(timestampBits, machineIdBits, sequenceBits);
        this.maxBackwardMillis = Math.max(0, maxBackwardMillis);
        this.maxBackwardSeconds = TimeUnit.MILLISECONDS.toSeconds(this.maxBackwardMillis);
    }

    public BitsAllocator getBitsAllocator() {
        return bitsAllocator;
    }

    /**
     * Get a unique ID for snowflake
     *
     * @return UID
     * @throws UidGenerateException
     */
    @Override
    public long getUID() throws UidGenerateException {
        return timeBitsSecond ? nextIdExt() : nextIdStandard();
    }

    /**
     * parse uid to string
     *
     * @param uid
     * @return
     */
    @Override
    public SnowflakeUidParsedResult parseUID(long uid) {
        int sequenceBits = bitsAllocator.getSequenceBits();
        long sequence = uid & bitsAllocator.getMaxSequence();
        long machineId = (uid >>> sequenceBits) & bitsAllocator.getMaxMachineId();
        long deltaTime = uid >>> (bitsAllocator.getMachineIdBits() + sequenceBits);
        Date thatTime = new Date(
            timeBitsSecond ? TimeUnit.SECONDS.toMillis(epochTime + deltaTime) : epochTime + deltaTime);
        String thatTimeStr = DateUtils.formatByDateTimePattern(thatTime);

        // format as string
        return new SnowflakeUidParsedResult(uid, thatTimeStr, machineId, sequence);
    }

    public abstract long getMachineId();

    private long nextIdStandard() {

        synchronized (lockStandard) {
            long currentTimestamp = currentTimeMillis();
            //time the callback
            if (currentTimestamp < lastTimestamp) {
                long offset = lastTimestamp - currentTimestamp;
                if (offset <= maxBackwardMillis) {
                    onClockMovedBackwards(offset);
                    currentTimestamp = waitUntilMillis(lastTimestamp, maxBackwardMillis);
                } else {
                    onClockMovedBackwards(offset);
                    throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                        "Time rollback exceeds " + maxBackwardMillis + "ms");
                }
            }
            long nextSequence = 0;
            if (currentTimestamp == lastTimestamp) {
                nextSequence = (seqNum + 1) & bitsAllocator.getMaxSequence();
                if (nextSequence == 0) {
                    currentTimestamp = tillNextMillis(lastTimestamp);
                }
            }
            long delta = checkedDelta(currentTimestamp);
            reserveTimestamp(delta);
            seqNum = nextSequence;
            lastTimestamp = currentTimestamp;
            return bitsAllocator.allocate(delta, nextSequence);
        }
    }

    private long nextIdStandardLock() {

        try {
            lock.lock();
            long currentTimestamp = System.currentTimeMillis();
            //Time the callback
            if (currentTimestamp < lastTimestamp) {
                long offset = lastTimestamp - currentTimestamp;
                if (offset <= maxBackwardMillis) {
                    onClockMovedBackwards(offset);
                    currentTimestamp = waitUntilMillis(lastTimestamp, maxBackwardMillis);
                } else {
                    onClockMovedBackwards(offset);
                    throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                        "Time rollback exceeds " + maxBackwardMillis + "ms");
                }
            }
            if (currentTimestamp == lastTimestamp) {
                seqNum = (seqNum + 1) & bitsAllocator.getMaxSequence();
                if (seqNum == 0) {
                    currentTimestamp = tillNextMillis(lastTimestamp);
                }
            } else {
                //reset seqNum
                seqNum = 0;
            }
            lastTimestamp = currentTimestamp;
            return bitsAllocator.allocate(currentTimestamp - epochTime, seqNum);
        } finally {
            lock.unlock();
        }
    }

    private long nextIdStandardOptimisticLock() {

        for (; ; ) {
            long lastCurrent = lastTimestampAtomic.get();
            long headSeqNum = seqNumAtomic.get();
            long currentTimestamp = System.currentTimeMillis();

            //Time the callback
            if (currentTimestamp < lastCurrent) {
                long offset = lastCurrent - currentTimestamp;
                if (offset <= maxBackwardMillis) {
                    onClockMovedBackwards(offset);
                    currentTimestamp = waitUntilMillis(lastCurrent, maxBackwardMillis);
                } else {
                    onClockMovedBackwards(offset);
                    throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                        "Time rollback exceeds " + maxBackwardMillis + "ms");
                }
            }
            long nextSeqNum = 0;
            if (currentTimestamp == lastCurrent) {
                nextSeqNum = (headSeqNum + 1) & bitsAllocator.getMaxSequence();
                if (nextSeqNum == 0) {
                    currentTimestamp = tillNextMillis(lastCurrent);
                }
            }
            boolean flag = lastTimestampAtomic.compareAndSet(lastCurrent, currentTimestamp) &
                seqNumAtomic.compareAndSet(headSeqNum, nextSeqNum);
            if (!flag) {
                continue;
            }
            return bitsAllocator.allocate(currentTimestamp - epochTime, nextSeqNum);
        }
    }

    private long tillNextMillis(long lastCurrent) {
        long currentTimestamp;
        currentTimestamp = currentTimeMillis();
        while (currentTimestamp <= lastCurrent) {
            currentTimestamp = currentTimeMillis();
        }
        return currentTimestamp;
    }

    private long waitUntilMillis(long targetTimestamp, long maxWaitMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(1, maxWaitMillis));
        long currentTimestamp = currentTimeMillis();
        while (currentTimestamp <= targetTimestamp) {
            if (System.nanoTime() > deadline) {
                onClockMovedBackwards(targetTimestamp - currentTimestamp);
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Time rollback wait exceeds " + maxWaitMillis + "ms");
            }
            try {
                Thread.sleep(Math.min(5L, Math.max(1L, targetTimestamp - currentTimestamp)));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Interrupted while waiting for clock recovery", ex);
            }
            currentTimestamp = currentTimeMillis();
        }
        return currentTimestamp;
    }

    private long nextIdExt() {

        synchronized (lockExt) {
            long currentSecond = getCurrentSecond();

            // clock moved backwards, refuse to generate uid
            if (currentSecond < lastTimestamp) {
                long refusedSeconds = lastTimestamp - currentSecond;
                onClockMovedBackwards(TimeUnit.SECONDS.toMillis(refusedSeconds));
                if (refusedSeconds <= maxBackwardSeconds) {
                    currentSecond = waitUntilSecond(lastTimestamp, maxBackwardSeconds);
                } else {
                    throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                        "Time rollback exceeds " + maxBackwardSeconds + "s");
                }
            }

            long nextSequence = 0L;
            if (currentSecond == lastTimestamp) {
                nextSequence = (seqNum + 1) & bitsAllocator.getMaxSequence();
                if (nextSequence == 0) {
                    currentSecond = getNextSecond(lastTimestamp);
                }
            }
            // Waiting can be cancelled. Commit the sequence only after the wait succeeds.
            long delta = checkedDelta(currentSecond);
            reserveTimestamp(delta);
            seqNum = nextSequence;
            lastTimestamp = currentSecond;
            // Allocate bits for UID
            return bitsAllocator.allocate(delta, nextSequence);
        }
    }

    private long nextIdExtLock() {

        try {
            lock.lock();
            long currentSecond = getCurrentSecond();

            // Clock moved backwards, refuse to generate uid
            if (currentSecond < lastTimestamp) {
                long refusedSeconds = lastTimestamp - currentSecond;
                onClockMovedBackwards(TimeUnit.SECONDS.toMillis(refusedSeconds));
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Time rollback exceeds " + maxBackwardSeconds + "s");
            }

            // At the same second, increase sequence
            if (currentSecond == lastTimestamp) {
                LOGGER.info("currentSecond={}", currentSecond);
                seqNum = (seqNum + 1) & bitsAllocator.getMaxSequence();
                // Exceed the max sequence, we wait the next second to generate uid
                if (seqNum == 0) {
                    currentSecond = getNextSecond(lastTimestamp);
                }
            } else {
                // At the different second, sequence restart from zero
                seqNum = 0L;
            }
            lastTimestamp = currentSecond;
            // Allocate bits for UID
            return bitsAllocator.allocate(currentSecond - epochTime, seqNum);
        } finally {
            lock.unlock();
        }
    }

    private long nextIdExtOptimisticLock() {

        for (; ; ) {
            long lastCurrent = lastTimestampAtomic.get();
            long currentSecond = getCurrentSecond();
            long headSeqNum = seqNumAtomic.get();
            // Clock moved backwards, refuse to generate uid
            if (currentSecond < lastCurrent) {
                long refusedSeconds = lastCurrent - currentSecond;
                onClockMovedBackwards(TimeUnit.SECONDS.toMillis(refusedSeconds));
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Time rollback exceeds " + maxBackwardSeconds + "s");
            }

            long nextSeqNum = 0L;
            // At the same second, increase sequence
            if (currentSecond == lastCurrent) {
                nextSeqNum = (headSeqNum + 1) & bitsAllocator.getMaxSequence();
                // Exceed the max sequence, we wait the next second to generate uid
                if (nextSeqNum == 0) {
                    currentSecond = getNextSecond(lastCurrent);
                }
            } else {
                // At the different second, sequence restart from zero
                nextSeqNum = 0L;
            }
            boolean flag = lastTimestampAtomic.compareAndSet(lastCurrent, currentSecond) &
                seqNumAtomic.compareAndSet(headSeqNum, nextSeqNum);
            if (!flag) {
                continue;
            }
            // Allocate bits for UID
            return bitsAllocator.allocate(currentSecond - epochTime, nextSeqNum);
        }
    }


    /**
     * Get next millisecond
     */
    private long getNextSecond(long lastTimestamp) {
        long timestamp = getCurrentSecond();
        while (timestamp <= lastTimestamp) {
            try {
                Thread.sleep(1L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Interrupted while waiting for next second", ex);
            }
            timestamp = getCurrentSecond();
        }
        return timestamp;
    }

    private long waitUntilSecond(long targetSecond, long maxWaitSeconds) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(1, maxWaitSeconds));
        long currentSecond = getCurrentSecond();
        while (currentSecond <= targetSecond) {
            if (System.nanoTime() > deadline) {
                onClockMovedBackwards(TimeUnit.SECONDS.toMillis(targetSecond - currentSecond));
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Time rollback wait exceeds " + maxWaitSeconds + "s");
            }
            try {
                Thread.sleep(10L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new UidUnavailableException(ErrorCode.CLOCK_MOVED_BACKWARDS,
                    "Interrupted while waiting for clock recovery", ex);
            }
            currentSecond = getCurrentSecond();
        }
        return currentSecond;
    }

    /**
     * Get current second
     */
    private long getCurrentSecond() {
        long currentSecond = TimeUnit.MILLISECONDS.toSeconds(currentTimeMillis());
        checkedDelta(currentSecond);
        return currentSecond;
    }

    protected final void validateClockAtStartup() {
        long now = currentTimeMillis();
        checkedDelta(timeBitsSecond ? TimeUnit.MILLISECONDS.toSeconds(now) : now);
    }

    private long checkedDelta(long timestamp) {
        long delta;
        try {
            delta = Math.subtractExact(timestamp, epochTime);
        } catch (ArithmeticException ex) {
            throw rangeError();
        }
        if (delta < 0 || delta > bitsAllocator.getMaxTimestamp()) {
            throw rangeError();
        }
        return delta;
    }

    private UidUnavailableException rangeError() {
        return new UidUnavailableException(ErrorCode.UID_UNAVAILABLE,
            "Clock outside the configured Snowflake timestamp range for epoch " + epoch);
    }

    protected long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    protected void onClockMovedBackwards(long rollbackMillis) {
        LOGGER.error("Time rollback detected: {}ms", rollbackMillis);
    }

}
