package com.github.mxsm.rain.uid.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.mxsm.rain.uid.config.SegmentUidGeneratorConfig;
import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import com.github.mxsm.rain.uid.core.segment.SegmentConsumerListener;
import com.github.mxsm.rain.uid.generate.SegmentUidGeneratorServerImpl;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import com.github.mxsm.rain.uid.security.NoStoreCacheControlFilter;
import com.github.mxsm.rain.uid.security.TokenAuthenticationFilter;
import com.github.mxsm.rain.uid.service.AllocationService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

class MonitorControllerTest {

    @Test
    void returnsProtectedReadOnlyInstanceMetricsAcrossPolls() throws Exception {
        var config = new SegmentUidGeneratorConfig();
        config.setMaxCacheEntries(32);
        var allocation = mock(AllocationService.class);
        var prefetch = mock(SegmentConsumerListener.class);
        var segmentGenerator = new SegmentUidGeneratorServerImpl(config, allocation, prefetch);
        var security = new UidSecurityProperties();
        security.setEnabled(true);
        security.setTokens(List.of("read-token"));
        var metrics = new UidMetrics(new SimpleMeterRegistry());
        metrics.recordSegmentGenerated();
        metrics.recordSegmentAllocation(1_250_000);
        metrics.recordSegmentAllocationFailure();
        metrics.recordSegmentDiscarded(3);
        metrics.recordClockRollback();
        metrics.recordSnowflakeGenerated();
        metrics.setWorkerId(0);

        var mvc = MockMvcBuilders.standaloneSetup(new MonitorController(metrics, segmentGenerator))
            .addFilters(new NoStoreCacheControlFilter(), new TokenAuthenticationFilter(security, new ObjectMapper()))
            .build();
        mvc.perform(get("/api/v1/monitor"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        var request = get("/api/v1/monitor").header(HttpHeaders.AUTHORIZATION, "Bearer read-token");
        String response = mvc.perform(request)
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, max-age=0"))
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.timestamp").isNumber())
            .andExpect(jsonPath("$.data.instanceId").isNotEmpty())
            .andExpect(jsonPath("$.data.uptimeSeconds").isNumber())
            .andExpect(jsonPath("$.data.segment.generated").value(1))
            .andExpect(jsonPath("$.data.segment.allocationFailures").value(1))
            .andExpect(jsonPath("$.data.segment.allocationCount").value(1))
            .andExpect(jsonPath("$.data.segment.allocationTotalMillis").value(1.25))
            .andExpect(jsonPath("$.data.segment.discarded").value(3))
            .andExpect(jsonPath("$.data.segment.cache.capacity").value(32))
            .andExpect(jsonPath("$.data.segment.cache.panels").value(0))
            .andExpect(jsonPath("$.data.snowflake.generated").value(1))
            .andExpect(jsonPath("$.data.snowflake.clockRollbacks").value(1))
            .andExpect(jsonPath("$.data.snowflake.workerId").value(0))
            .andReturn().getResponse().getContentAsString();
        String instanceId = new ObjectMapper().readTree(response).at("/data/instanceId").asString();
        metrics.recordSnowflakeGenerated();
        mvc.perform(request)
            .andExpect(jsonPath("$.data.instanceId").value(instanceId))
            .andExpect(jsonPath("$.data.snowflake.generated").value(2));
        verifyNoInteractions(allocation, prefetch);
    }
}
