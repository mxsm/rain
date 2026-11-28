package com.github.mxsm.rain.uid.service;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.List;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class SnowflakeWorkerRegistry {
    private final JdbcTemplate jdbc;
    private final String databaseClock;

    public SnowflakeWorkerRegistry(JdbcTemplate jdbc, SqlSessionFactory sessions) {
        this.jdbc = jdbc;
        this.databaseClock = "PostgreSQL".equals(sessions.getConfiguration().getDatabaseId())
            ? "SELECT floor(extract(epoch from clock_timestamp()) * 1000)::bigint"
            : "SELECT floor(unix_timestamp(current_timestamp(3)) * 1000)";
    }

    @Transactional
    public long claim(Long requestedId, String nodeKey, long minimum, long maximum, String owner, long durationMs) {
        // Registration is infrequent. Serialize claims, including claims for rows that do not yet exist.
        jdbc.queryForObject("SELECT id FROM rain_worker_registry_lock WHERE id = 1 FOR UPDATE", Integer.class);
        Long worker = requestedId;
        if (worker == null && nodeKey != null) {
            List<Long> known = jdbc.queryForList("SELECT worker_id FROM rain_worker WHERE node_key = ?", Long.class, nodeKey);
            if (!known.isEmpty()) {
                worker = known.getFirst();
            }
        }
        if (worker == null && nodeKey == null) {
            List<Long> reusable = jdbc.queryForList("""
                SELECT worker_id FROM rain_worker WHERE node_key IS NULL AND worker_id BETWEEN ? AND ?
                    AND (owner_id IS NULL OR lease_until_ms <= ?) ORDER BY worker_id LIMIT 1
                """, Long.class, minimum, maximum, now());
            if (!reusable.isEmpty()) {
                worker = reusable.getFirst();
            }
        }
        if (worker == null) {
            worker = firstUnused(minimum, maximum);
        }
        if (worker < minimum || worker > maximum) {
            throw unavailable("Worker is outside the managed range: " + worker);
        }
        // Renewals lock this same worker row. Recheck expiry after taking the lock.
        List<Long> existing = jdbc.queryForList("SELECT worker_id FROM rain_worker WHERE worker_id = ? FOR UPDATE", Long.class, worker);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO rain_worker (worker_id, node_key) VALUES (?, ?)", worker,
                requestedId != null ? "fixed:" + worker : nodeKey);
        }
        long current = now();
        int claimed = jdbc.update("""
            UPDATE rain_worker SET owner_id = ?, lease_until_ms = ?
            WHERE worker_id = ? AND (owner_id IS NULL OR lease_until_ms <= ?)
            """, owner, Math.addExact(current, durationMs), worker, current);
        if (claimed != 1) {
            throw unavailable("Worker already has an active owner: " + worker);
        }
        return worker;
    }

    private long firstUnused(long minimum, long maximum) {
        long candidate = minimum;
        for (long used : jdbc.queryForList(
            "SELECT worker_id FROM rain_worker WHERE worker_id BETWEEN ? AND ? ORDER BY worker_id",
            Long.class, minimum, maximum)) {
            if (used != candidate) {
                break;
            }
            if (candidate == maximum) {
                throw unavailable("No free worker in the managed range");
            }
            candidate++;
        }
        return candidate;
    }

    @Transactional
    public boolean renew(long worker, String owner, long durationMs) {
        jdbc.queryForObject("SELECT worker_id FROM rain_worker WHERE worker_id = ? FOR UPDATE", Long.class, worker);
        long current = now();
        return jdbc.update("""
            UPDATE rain_worker SET lease_until_ms = ? WHERE worker_id = ? AND owner_id = ? AND lease_until_ms > ?
            """, Math.addExact(current, durationMs), worker, owner, current) == 1;
    }

    public void release(long worker, String owner) {
        jdbc.update("UPDATE rain_worker SET owner_id = NULL, lease_until_ms = 0 WHERE worker_id = ? AND owner_id = ?", worker, owner);
    }

    private long now() {
        return jdbc.queryForObject(databaseClock, Long.class);
    }

    private static UidUnavailableException unavailable(String message) {
        return new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, message);
    }
}
