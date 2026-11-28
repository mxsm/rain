package com.github.mxsm.rain.uid.core.segment;

/** A point-in-time snapshot scoped to a single generator and writer domain. */
public record SegmentCacheStats(int capacity, int panels, int aliases, long panelEvictions, long aliasEvictions,
                                long discardedSegments) {
}
