package com.github.mxsm.rain.uid.observability;

import com.github.mxsm.rain.uid.generate.SegmentUidGeneratorServerImpl;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
public class SegmentCacheMetrics implements MeterBinder {

    private final ObjectProvider<SegmentUidGeneratorServerImpl> generator;

    public SegmentCacheMetrics(ObjectProvider<SegmentUidGeneratorServerImpl> generator) {
        this.generator = generator;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        registry.gauge("rain.uid.segment.cache.capacity", generator, g -> g.getObject().cacheStats().capacity());
        registry.gauge("rain.uid.segment.cache.panels", generator, g -> g.getObject().cacheStats().panels());
        registry.gauge("rain.uid.segment.cache.aliases", generator, g -> g.getObject().cacheStats().aliases());
        registry.gauge("rain.uid.segment.cache.panel.evictions", generator, g -> g.getObject().cacheStats().panelEvictions());
        registry.gauge("rain.uid.segment.cache.alias.evictions", generator, g -> g.getObject().cacheStats().aliasEvictions());
        registry.gauge("rain.uid.segment.cache.discarded.segments", generator, g -> g.getObject().cacheStats().discardedSegments());
    }
}
