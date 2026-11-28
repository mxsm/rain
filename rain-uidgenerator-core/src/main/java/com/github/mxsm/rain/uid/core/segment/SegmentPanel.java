package com.github.mxsm.rain.uid.core.segment;

import java.util.concurrent.atomic.LongAdder;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author mxsm
 * @date 2022/4/21 22:59
 * @Since 1.0.0
 */
public class SegmentPanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(SegmentPanel.class);

    private BlockingQueue<Segment> segmentQueue;

    private volatile Segment currentSegment;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition stockChanged = lock.newCondition();
    private LongAdder retiredDiscards;
    private boolean delivered;
    private long completedDeliveries;

    private SegmentConsumerListener listener;

    private String bizCode;

    private int threshold;

    private volatile int counter = 1;

    private int capacity;

    private final long waitTimeoutNanos;

    private final LongSupplier nanoTime;

    private final AtomicBoolean refillInProgress = new AtomicBoolean(false);

    public SegmentPanel(String bizCode, int capacity, int threshold, List<Segment> segments,
        SegmentConsumerListener listener) {
        this(bizCode, capacity, threshold, segments, listener, 3000L);
    }

    public SegmentPanel(String bizCode, int capacity, int threshold, List<Segment> segments,
        SegmentConsumerListener listener, long waitTimeoutMillis) {

        this(bizCode, capacity, threshold, segments, listener, waitTimeoutMillis, System::nanoTime);
    }

    SegmentPanel(String bizCode, int capacity, int threshold, List<Segment> segments,
        SegmentConsumerListener listener, long waitTimeoutMillis, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.bizCode = bizCode;
        this.capacity = capacity <= 0 ? 16 : capacity;
        this.segmentQueue = new ArrayBlockingQueue<>(this.capacity);
        if (segments != null) {
            this.segmentQueue.addAll(segments);
        }
        this.listener = listener;
        this.threshold = Math.max(0, Math.min(100, threshold));
        this.waitTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(waitTimeoutMillis <= 0 ? 3000L : waitTimeoutMillis);
        this.currentSegment = this.segmentQueue.poll();
    }

    public long getUid() {
        long deadline = 0;
        boolean waiting = false;
        while (true) {
            Segment segment = this.currentSegment;
            if (segment != null) {
                long uid = segment.tryCreateSegmentUid();
                if (uid != Segment.EXHAUSTED) {
                    maybeRequestRefill();
                    return uid;
                }
            }
            if (!waiting) {
                deadline = nanoTime.getAsLong() + waitTimeoutNanos;
                waiting = true;
            }
            switchSegment(deadline);
        }
    }

    private void switchSegment(long deadline) {
        try {
            long remaining = deadline - nanoTime.getAsLong();
            if (remaining <= 0 || !lock.tryLock(remaining, TimeUnit.NANOSECONDS)) {
                throw unavailable();
            }
            try {
                long observedDelivery = completedDeliveries;
                boolean checkedRefill = false;
                while (true) {
                    if (currentSegment != null && currentSegment.isOk()) {
                        return;
                    }
                    Segment next = segmentQueue.poll();
                    if (next != null) {
                        currentSegment = next;
                        ++counter;
                        maybeRequestRefill();
                        return;
                    }
                    if (!checkedRefill || completedDeliveries != observedDelivery) {
                        observedDelivery = completedDeliveries;
                        checkedRefill = true;
                        maybeRequestRefill();
                        // A synchronous listener may have delivered before returning.
                        if (!segmentQueue.isEmpty() || completedDeliveries != observedDelivery) {
                            continue;
                        }
                    }
                    remaining = deadline - nanoTime.getAsLong();
                    if (remaining <= 0) {
                        throw unavailable();
                    }
                    stockChanged.awaitNanos(remaining);
                }
            } finally {
                lock.unlock();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new UidUnavailableException(ErrorCode.UID_UNAVAILABLE,
                "Interrupted while waiting for segment for bizCode " + bizCode, ex);
        }
    }

    private UidUnavailableException unavailable() {
        return new UidUnavailableException(ErrorCode.UID_UNAVAILABLE, "No segment is available for bizCode " + bizCode);
    }

    private void maybeRequestRefill() {
        if (listener == null) {
            return;
        }
        int remaining = segmentQueue.size();
        if (currentSegment != null && currentSegment.isOk()) {
            remaining++;
        }
        if (remaining >= capacity || (remaining * 100L) / capacity > threshold) {
            return;
        }
        if (refillInProgress.compareAndSet(false, true)) {
            int segmentNum = capacity - remaining;
            try {
                listener.listener(this, segmentNum);
            } catch (RuntimeException ex) {
                refillFinished();
                throw ex;
            }
        }
    }

    public boolean addSegment(Segment segment) {
        lock.lock();
        try {
            if (retiredDiscards != null) {
                retiredDiscards.increment();
                return false;
            }
            if (segmentQueue.offer(segment)) {
                delivered = true;
                stockChanged.signalAll();
                return true;
            }
        } finally {
            lock.unlock();
        }
        LOGGER.warn("Segment queue is full, discard allocated segment. bizCode={}", bizCode);
        return false;
    }

    public int addSegment(List<Segment> segments) {
        if (segments == null) {
            return 0;
        }
        int added = 0;
        for (Segment segment : segments) {
            if (this.addSegment(segment)) {
                added++;
            }
        }
        return added;
    }

    public String getBizCode() {
        return bizCode;
    }

    public void resetCounter() {
        this.counter = 0;
    }

    public void refillFinished() {
        lock.lock();
        try {
            if (delivered) {
                ++completedDeliveries;
                delivered = false;
            }
            refillInProgress.set(false);
            stockChanged.signalAll();
        } finally {
            lock.unlock();
        }
    }

    void discardUnused(LongAdder discarded) {
        lock.lock();
        try {
            retiredDiscards = discarded;
            discarded.add(segmentQueue.size());
            segmentQueue.clear();
            if (currentSegment != null && currentSegment.hasUnusedIds()) {
                discarded.increment();
            }
            currentSegment = null;
        } finally {
            lock.unlock();
        }
    }

    public int availableSegments() {
        int available = segmentQueue.size();
        if (currentSegment != null && currentSegment.isOk()) {
            available++;
        }
        return available;
    }

}
