package com.github.mxsm.rain.uid.client;

import com.github.mxsm.rain.uid.core.segment.SegmentCacheStats;
import java.util.Optional;
import com.github.mxsm.rain.uid.client.service.SegmentUidGeneratorClientImpl;
import com.github.mxsm.rain.uid.client.service.SnowflakeUidGeneratorClientImpl;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;

/**
 * @author mxsm
 * @date 2022/4/30 20:46
 * @Since 1.0.0
 */
public class UidClientImpl implements UidClient {

    private final SegmentUidGeneratorClientImpl segmentService;

    private final SnowflakeUidGeneratorClientImpl snowflakeService;

    private final boolean segmentUidFromRemote;

    public UidClientImpl(Config config) {

        Config settings = new Config(config);
        this.segmentService = new SegmentUidGeneratorClientImpl(settings);
        this.snowflakeService = new SnowflakeUidGeneratorClientImpl(settings);
        this.segmentUidFromRemote = settings.isSegmentUidFromRemote();
    }


    /**
     * obtain segment id
     *
     * @param bizCode    segment id biz code
     * @param fromRemote if true obtain segment id from remote or local
     * @return segment id
     */
    @Override
    public long getSegmentUid(String bizCode, boolean fromRemote) {
        return fromRemote ? segmentService.getUID(bizCode) : segmentService.getUIDFromLocalCache(bizCode);
    }

    /**
     * obtain segment id from remote or local depend on {@link Config} field segmentUidFromRemote is ture or false
     * segmentUidFromRemote default value is true
     *
     * @param bizCode segment id biz code
     * @return segment id
     */
    @Override
    public long getSegmentUid(String bizCode) {
        return getSegmentUid(bizCode, this.segmentUidFromRemote);
    }

    /**
     * obtain snowflake id from remote or local depend on {@link Config} field snowflakeUidFromRemote is ture or false.
     * snowflakeUidFromRemote default value is true
     *
     * @return snowflake id
     */
    @Override
    public long getSnowflakeUid() {
        return snowflakeService.getUID();
    }

    /**
     * parse uid to  {@link SnowflakeUidParsedResult}
     *
     * @param uid
     * @return
     */
    @Override
    public SnowflakeUidParsedResult parseSnowflakeUid(long uid) {
        return snowflakeService.parseUID(uid);
    }

    @Override
    public SnowflakeUidParsedResult parseSnowflakeUidLocally(long uid) {
        return snowflakeService.parseLocally(uid);
    }

    @Override
    public Optional<SegmentCacheStats> segmentCacheStats() {
        return Optional.of(segmentService.cacheStats());
    }

    @Override
    public void shutdown() {
        try {
            segmentService.shutdown();
        } finally {
            snowflakeService.shutdown();
        }
    }
}
