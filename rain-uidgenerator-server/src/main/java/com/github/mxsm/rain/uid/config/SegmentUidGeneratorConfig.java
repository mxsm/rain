package com.github.mxsm.rain.uid.config;

import com.github.mxsm.rain.uid.core.segment.SegmentUidGeneratorCacheDefaultImpl;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * @author mxsm
 * @date 2022/4/30 7:48
 * @Since 1.0.0
 */
@ConfigurationProperties(prefix = "mxsm.uid.segment")
@Configuration
public class SegmentUidGeneratorConfig {

    private int maxCacheEntries = SegmentUidGeneratorCacheDefaultImpl.DEFAULT_MAX_ENTRIES;

    private int threshold;

    private int cacheSize;

    private int prefetchThreads = 4;

    private long waitTimeoutMillis = 3000L;

    public int getMaxCacheEntries() {
        return maxCacheEntries;
    }

    public void setMaxCacheEntries(int maxCacheEntries) {
        this.maxCacheEntries = maxCacheEntries;
    }

    public int getCacheSize() {
        return cacheSize;
    }

    public void setCacheSize(int cacheSize) {
        this.cacheSize = cacheSize;
    }

    public int getThreshold() {
        return threshold;
    }

    public void setThreshold(int threshold) {
        this.threshold = threshold;
    }

    public int getPrefetchThreads() {
        return prefetchThreads;
    }

    public void setPrefetchThreads(int prefetchThreads) {
        this.prefetchThreads = prefetchThreads;
    }

    public long getWaitTimeoutMillis() {
        return waitTimeoutMillis;
    }

    public void setWaitTimeoutMillis(long waitTimeoutMillis) {
        this.waitTimeoutMillis = waitTimeoutMillis;
    }
}
