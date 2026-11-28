package com.github.mxsm.rain.uid.service;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SnowflakeWorkerLease {
    private static final Logger LOG = LoggerFactory.getLogger(SnowflakeWorkerLease.class);
    private final SnowflakeWorkerRegistry registry;
    private final LongSupplier ticker;
    private final String owner = UUID.randomUUID().toString();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().name("snowflake-worker-lease").daemon().factory());
    private volatile boolean active;
    private volatile long deadline;
    private Long worker;
    private long duration;

    @Autowired
    public SnowflakeWorkerLease(SnowflakeWorkerRegistry registry) {
        this(registry, System::nanoTime);
    }

    SnowflakeWorkerLease(SnowflakeWorkerRegistry registry, LongSupplier ticker) {
        this.registry = registry;
        this.ticker = ticker;
    }

    public synchronized long start(Long requested, String nodeKey, long minimum, long maximum, long durationMs) {
        if (worker != null || minimum < 0 || maximum < minimum || durationMs < 1000 || durationMs > 300000) {
            throw new IllegalArgumentException("Invalid Snowflake ownership configuration");
        }
        long started = ticker.getAsLong();
        worker = registry.claim(requested, nodeKey, minimum, maximum, owner, durationMs);
        duration = durationMs;
        // Anchor the deadline before the database round trip. Keep one quarter of the lease as a safety margin.
        deadline = deadlineFrom(started);
        active = true;
        assertOwned();
        heartbeat.scheduleWithFixedDelay(this::renew, duration / 4, duration / 4, TimeUnit.MILLISECONDS);
        return worker;
    }

    public long previousTimeWindow(String layout) {
        assertOwned();
        return registry.bindLayout(worker, owner, layout);
    }

    public void reserveThrough(long upper) {
        assertOwned();
        try {
            registry.reserveThrough(worker, owner, upper);
        } catch (org.springframework.dao.DataAccessException ex) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, "Cannot persist Snowflake time window", ex);
        }
        assertOwned();
    }

    private long deadlineFrom(long started) {
        return started + TimeUnit.MILLISECONDS.toNanos(duration * 3 / 4);
    }

    public void assertOwned() {
        if (!active || ticker.getAsLong() - deadline >= 0) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, "Snowflake worker ownership is unavailable");
        }
    }

    synchronized void renew() {
        if (!active) {
            return;
        }
        long started = ticker.getAsLong();
        if (started - deadline >= 0) {
            active = false;
            return;
        }
        try {
            if (!registry.renew(worker, owner, duration) || ticker.getAsLong() - deadline >= 0) {
                active = false;
                return;
            }
            deadline = deadlineFrom(started);
        } catch (RuntimeException ex) {
            LOG.warn("Could not renew Snowflake worker {}", worker, ex);
            // Readers stop at the last confirmed deadline even while the next database call is blocked.
        }
    }

    @PreDestroy
    public synchronized void close() {
        active = false;
        heartbeat.shutdownNow();
        if (worker != null) {
            registry.release(worker, owner);
        }
    }
}
