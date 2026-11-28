package com.github.mxsm.rain.uid.client;

import static org.junit.jupiter.api.Assertions.*;

import com.github.mxsm.rain.uid.client.service.SegmentUidGeneratorClientImpl;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import com.github.mxsm.rain.uid.core.segment.Segment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * @author mxsm
 * @date 2022/5/21 10:18
 * @Since 1.0.0
 */
class UidClientTest {

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path workerState;

    @Test
    void getSegmentUidReturnsConsecutiveLocalIds() {
        SegmentUidGeneratorClientImpl client = new LocalSegmentUidGeneratorClient(4, 20);

        long firstUid = client.getUIDFromLocalCache("test-biz-code");
        long secondUid = client.getUIDFromLocalCache("test-biz-code");
        long thirdUid = client.getUIDFromLocalCache("test-biz-code");

        assertEquals(firstUid + 1, secondUid);
        assertEquals(secondUid + 1, thirdUid);
        assertTrue(firstUid > 0);
    }

    @Test
    void getSegmentUidStartsFromFirstLocalSegment() {
        SegmentUidGeneratorClientImpl client = new LocalSegmentUidGeneratorClient(2, 50);

        assertEquals(1L, client.getUIDFromLocalCache("test-biz-code"));
        assertEquals(2L, client.getUIDFromLocalCache("test-biz-code"));
    }

    @Test
    void getSnowflakeUid() {
        UidClient client = localClient();
        try {
            long uid = client.getSnowflakeUid();

            assertTrue(uid > 0);
        } finally {
            client.shutdown();
        }
    }

    @Test
    void parseSnowflakeUid() {
        UidClient client = localClient();
        try {
            long uid = client.getSnowflakeUid();
            SnowflakeUidParsedResult result = client.parseSnowflakeUid(uid);

            assertEquals(uid, result.getUid());
            assertNotNull(result.getTimestamp());
            assertTrue(result.getMachineId() >= 0);
            assertTrue(result.getSequence() >= 0);
        } finally {
            client.shutdown();
        }
    }

    @Test
    void remoteClientsCanExplicitlyDecodeOfflineWithTheirConfiguredLayout() {
        UidClient client = UidClient.builder().setUidGeneratorServerUris("http://127.0.0.1:0")
            .setEpoch("2020-01-01").setMaxRetries(0).build();
        try {
            assertEquals("2020-01-01 00:00:00", client.parseSnowflakeUidLocally(0L).getTimestamp());
            assertThrows(com.github.mxsm.rain.uid.core.exception.UidGenerateException.class,
                () -> client.parseSnowflakeUid(0L));
        } finally {
            client.shutdown();
        }
    }

    @Test
    void builder() {
        UidClient client = localClient();
        try {
            assertNotNull(client);
        } finally {
            client.shutdown();
        }
    }

    @Test
    void localSnowflakeRequiresDeterministicMachineId() {
        assertThrows(UidUnavailableException.class, () -> UidClient.builder()
            .isSnowflakeUidFromRemote(false)
            .setSnowflakeStateDirectory(workerState)
            .build());
    }

    @Test
    void localSnowflakeCanUseStatefulSetPodOrdinal() {
        UidClient client = UidClient.builder()
            .isSnowflakeUidFromRemote(false)
            .setSnowflakeStateDirectory(workerState)
            .isSegmentUidFromRemote(false)
            .isContainer(true)
            .setPodName("rain-uidgenerator-3")
            .build();
        try {
            SnowflakeUidParsedResult result = client.parseSnowflakeUid(client.getSnowflakeUid());

            assertEquals(3, result.getMachineId());
        } finally {
            client.shutdown();
        }
    }

    private UidClient localClient() {
        return UidClient.builder()
            .isSegmentUidFromRemote(false)
            .isSnowflakeUidFromRemote(false)
            .setSnowflakeStateDirectory(workerState)
            .setMachineId(1)
            .build();
    }

    private static class LocalSegmentUidGeneratorClient extends SegmentUidGeneratorClientImpl {

        private final AtomicLong nextSegmentStart = new AtomicLong(1);

        LocalSegmentUidGeneratorClient(int segmentNum, int threshold) {
            super(config(segmentNum, threshold));
        }

        @Override
        public List<Segment> getSegments(String bizCode, int segmentNum) {
            List<Segment> segments = new ArrayList<>(segmentNum);
            for (int i = 0; i < segmentNum; i++) {
                segments.add(new Segment(nextSegmentStart.getAndAdd(100), 100));
            }
            return segments;
        }

        private static Config config(int segmentNum, int threshold) {
            Config config = new Config();
            config.setSegmentNum(segmentNum);
            config.setThreshold(threshold);
            config.setSegmentUidFromRemote(false);
            config.setSnowflakeUidFromRemote(false);
            return config;
        }
    }
}
