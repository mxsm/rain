package com.github.mxsm.rain.uid.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SnowflakeWorkerLeaseTest {
    @Test
    void rejectsPausedOwnerBeforeHeartbeatAndNeverRevivesIt() {
        SnowflakeWorkerRegistry registry = mock(SnowflakeWorkerRegistry.class);
        when(registry.claim(any(), any(), anyLong(), anyLong(), anyString(), anyLong())).thenReturn(7L);
        AtomicLong time = new AtomicLong();
        var lease = new SnowflakeWorkerLease(registry, time::get);
        try {
            lease.start(7L, null, 0, 1023, 15000);
            assertDoesNotThrow(lease::assertOwned);
            time.set(TimeUnit.SECONDS.toNanos(16));
            assertThrows(UidUnavailableException.class, lease::assertOwned);
            lease.renew();
            verify(registry, never()).renew(anyLong(), anyString(), anyLong());
        } finally {
            lease.close();
        }
    }

    @Test
    void fencesGenerationWhenRenewalReportsAnotherOwner() {
        SnowflakeWorkerRegistry registry = mock(SnowflakeWorkerRegistry.class);
        when(registry.claim(any(), any(), anyLong(), anyLong(), anyString(), anyLong())).thenReturn(7L);
        var lease = new SnowflakeWorkerLease(registry, () -> 0);
        try {
            lease.start(7L, null, 0, 1023, 15000);
            lease.renew();
            assertThrows(UidUnavailableException.class, lease::assertOwned);
        } finally {
            lease.close();
        }
    }
}
