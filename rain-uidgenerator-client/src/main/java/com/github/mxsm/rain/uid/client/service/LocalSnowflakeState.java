package com.github.mxsm.rain.uid.client.service;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** One process holds the file lock for the lifetime of the worker. A damaged record fences startup. */
final class LocalSnowflakeState implements AutoCloseable {
    private static final int RECORD_SIZE = Long.BYTES + 32;
    private static final Set<Path> ACTIVE_FILES = ConcurrentHashMap.newKeySet();
    private final FileChannel file;
    private final FileLock lock;
    private final Path path;
    private final String domain;
    private long reservedThrough;
    private boolean released;

    private LocalSnowflakeState(FileChannel file, FileLock lock, Path path, String domain) {
        this.file = file;
        this.lock = lock;
        this.path = path;
        this.domain = domain;
    }

    static LocalSnowflakeState open(Path directory, long worker, String layout) {
        FileChannel channel = null;
        Path path = null;
        boolean registered = false;
        try {
            Files.createDirectories(directory);
            path = directory.toRealPath().resolve("worker-" + worker + ".state");
            registered = ACTIVE_FILES.add(path);
            if (!registered) {
                throw new IOException("Worker state is already used in this JVM");
            }
            boolean fresh = true;
            try {
                channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException ex) {
                fresh = false;
                channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE);
            }
            FileLock lock = channel.tryLock();
            if (lock == null) {
                throw new IOException("Worker state is already in use");
            }
            LocalSnowflakeState state = new LocalSnowflakeState(channel, lock, path, layout + ":" + worker);
            if (fresh) {
                state.write(-1);
            } else {
                state.read();
            }
            return state;
        } catch (IOException | OverlappingFileLockException ex) {
            if (channel != null) {
                try { channel.close(); } catch (IOException closeError) { ex.addSuppressed(closeError); }
            }
            if (registered && (channel == null || !channel.isOpen())) { ACTIVE_FILES.remove(path); }
            throw unavailable(ex);
        }
    }

    private byte[] digest(long value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest((domain + ":" + value).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void read() throws IOException {
        if (file.size() != RECORD_SIZE) {
            throw new IOException("Incomplete Snowflake state record");
        }
        ByteBuffer record = ByteBuffer.allocate(RECORD_SIZE);
        while (record.hasRemaining()) {
            if (file.read(record) < 0) { throw new IOException("Truncated Snowflake state record"); }
        }
        record.flip();
        reservedThrough = record.getLong();
        byte[] stored = new byte[32];
        record.get(stored);
        if (reservedThrough < -1 || !MessageDigest.isEqual(stored, digest(reservedThrough))) {
            throw new IOException("Worker state checksum or layout mismatch");
        }
    }

    private void write(long upper) throws IOException {
        ByteBuffer record = ByteBuffer.allocate(RECORD_SIZE);
        record.putLong(upper).put(digest(upper)).flip();
        file.position(0);
        while (record.hasRemaining()) { file.write(record); }
        file.force(true);
        reservedThrough = upper;
    }

    long reservedThrough() { return reservedThrough; }

    void reserve(long upper) {
        try {
            write(upper);
        } catch (IOException ex) {
            throw unavailable(ex);
        }
    }

    @Override
    public synchronized void close() {
        if (released) { return; }
        try {
            try {
                if (lock.isValid()) { lock.release(); }
            } finally {
                file.close();
            }
        } catch (IOException ex) {
            throw unavailable(ex);
        } finally {
            if (!file.isOpen()) {
                ACTIVE_FILES.remove(path);
                released = true;
            }
        }
    }

    private static UidUnavailableException unavailable(Exception ex) {
        return new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, "Offline Snowflake worker state is unavailable", ex);
    }
}
