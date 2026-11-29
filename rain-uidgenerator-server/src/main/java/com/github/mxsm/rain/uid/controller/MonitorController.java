package com.github.mxsm.rain.uid.controller;

import com.github.mxsm.rain.uid.core.common.Result;
import com.github.mxsm.rain.uid.generate.SegmentUidGeneratorServerImpl;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MonitorController {

    private final UidMetrics metrics;
    private final SegmentUidGeneratorServerImpl segmentGenerator;

    public MonitorController(UidMetrics metrics, SegmentUidGeneratorServerImpl segmentGenerator) {
        this.metrics = metrics;
        this.segmentGenerator = segmentGenerator;
    }

    @GetMapping("/api/v1/monitor")
    public Result<UidMetrics.Snapshot> snapshot() {
        return Result.buildSuccess(metrics.snapshot(segmentGenerator.cacheStats()));
    }
}
