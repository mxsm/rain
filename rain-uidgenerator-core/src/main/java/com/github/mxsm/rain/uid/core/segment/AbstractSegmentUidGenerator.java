package com.github.mxsm.rain.uid.core.segment;

import com.github.mxsm.rain.uid.core.SegmentUidGenerator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * @author mxsm
 * @date 2022/5/1 16:13
 * @Since 1.0.0
 */
public abstract class AbstractSegmentUidGenerator implements SegmentUidGenerator {

    private SegmentUidGeneratorCache uidGenerateCache;

    private final int cacheSize;
    private final Function<String, String> identityLookup;
    private final ConcurrentHashMap<String, String> aliases = new ConcurrentHashMap<>();

    public AbstractSegmentUidGenerator(int cacheSize) {
        this(cacheSize, null);
    }

    protected AbstractSegmentUidGenerator(int cacheSize, Function<String, String> identityLookup) {
        this.identityLookup = identityLookup;
        this.uidGenerateCache = new SegmentUidGeneratorCacheDefaultImpl();
        this.cacheSize = cacheSize;
    }

    @Override
    public long getUID(String bizCode) {
        String key = identityLookup == null ? bizCode : aliases.computeIfAbsent(bizCode, identityLookup);
        long uid = uidGenerateCache.getUidFromCacheOrElse(key,
            () -> createSegmentPanel(bizCode, this.cacheSize));
        return uid;
    }

    public abstract SegmentPanel createSegmentPanel(String bizCode, int segmentNum);

}
