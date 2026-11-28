package com.github.mxsm.rain.uid.core.segment;

import com.github.mxsm.rain.uid.core.SegmentUidGenerator;
import java.util.function.Function;

/**
 * @author mxsm
 * @date 2022/5/1 16:13
 * @Since 1.0.0
 */
public abstract class AbstractSegmentUidGenerator implements SegmentUidGenerator {

    private final SegmentUidGeneratorCacheDefaultImpl uidGenerateCache;

    private final int cacheSize;
    private final Function<String, String> identityLookup;
    private final BoundedCache<String> aliases;
    private final int maxEntries;

    public AbstractSegmentUidGenerator(int cacheSize) {
        this(cacheSize, null);
    }

    protected AbstractSegmentUidGenerator(int cacheSize, Function<String, String> identityLookup) {
        this(cacheSize, identityLookup, SegmentUidGeneratorCacheDefaultImpl.DEFAULT_MAX_ENTRIES);
    }

    protected AbstractSegmentUidGenerator(int cacheSize, Function<String, String> identityLookup, int maxEntries) {
        this.aliases = new BoundedCache<>(maxEntries, ignored -> {});
        this.maxEntries = maxEntries;
        this.identityLookup = identityLookup;
        this.uidGenerateCache = new SegmentUidGeneratorCacheDefaultImpl(maxEntries);
        this.cacheSize = cacheSize;
    }

    @Override
    public long getUID(String bizCode) {
        String key = identityLookup == null ? bizCode : aliases.getOrLoad(bizCode, identityLookup);
        long cached = uidGenerateCache.getUidIfPresent(key);
        if (cached != Segment.EXHAUSTED) {
            return cached;
        }
        return uidGenerateCache.getUidFromCacheOrElse(key, () -> createSegmentPanel(bizCode, cacheSize));
    }

    public SegmentCacheStats cacheStats() {
        return uidGenerateCache.stats(maxEntries, aliases);
    }

    public abstract SegmentPanel createSegmentPanel(String bizCode, int segmentNum);

}
