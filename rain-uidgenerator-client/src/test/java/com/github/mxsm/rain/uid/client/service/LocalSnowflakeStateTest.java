package com.github.mxsm.rain.uid.client.service;

import static org.junit.jupiter.api.Assertions.*;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalSnowflakeStateTest {
    @Test
    void locksPersistsAndRejectsChangedOrDamagedState(@TempDir Path directory) throws Exception {
        try (var first = LocalSnowflakeState.open(directory, 7, "layout-A")) {
            assertEquals(-1, first.reservedThrough());
            first.reserve(99);
            assertThrows(UidUnavailableException.class, () -> LocalSnowflakeState.open(directory, 7, "layout-A"));
            assertEquals(2, tryFromAnotherJvm(directory));
        }
        assertEquals(0, tryFromAnotherJvm(directory));
        assertThrows(UidUnavailableException.class, () -> LocalSnowflakeState.open(directory, 7, "layout-B"));
        try (var next = LocalSnowflakeState.open(directory, 7, "layout-A")) {
            assertEquals(99, next.reservedThrough());
        }
        Files.write(directory.resolve("worker-7.state"), new byte[0]);
        assertThrows(UidUnavailableException.class, () -> LocalSnowflakeState.open(directory, 7, "layout-A"));
    }

    private int tryFromAnotherJvm(Path directory) throws Exception {
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", classpath, getClass().getName(), directory.toString()).redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(15, java.util.concurrent.TimeUnit.SECONDS));
            return child.exitValue();
        } finally {
            if (child.isAlive()) { child.destroyForcibly(); }
        }
    }

    public static void main(String[] args) {
        try (var state = LocalSnowflakeState.open(Path.of(args[0]), 7, "layout-A")) {
            if (state.reservedThrough() != 99) { System.exit(3); }
        } catch (UidUnavailableException ex) {
            System.exit(2);
        }
    }
}
