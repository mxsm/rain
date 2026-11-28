package com.github.mxsm.rain.uid.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.mxsm.rain.uid.core.SegmentUidGenerator;
import com.github.mxsm.rain.uid.core.SnowflakeUidGenerator;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;
import com.github.mxsm.rain.uid.core.segment.Segment;
import com.github.mxsm.rain.uid.handler.CommonExceptionHandler;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import com.github.mxsm.rain.uid.service.AllocationService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UidControllerResponseTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        UidMetrics metrics = new UidMetrics(new SimpleMeterRegistry());
        SegmentUidGeneratorController segmentController = new SegmentUidGeneratorController(allocationService(),
            segmentUidGenerator(), metrics);
        SnowflakeUidGeneratorController snowflakeController = new SnowflakeUidGeneratorController(
            snowflakeUidGenerator(), metrics);

        mockMvc = MockMvcBuilders.standaloneSetup(segmentController, snowflakeController)
            .setControllerAdvice(new CommonExceptionHandler()).build();
    }

    @Test
    void segmentUidReturnsResultEnvelope() throws Exception {
        mockMvc.perform(post("/api/v1/segment/uid/biz"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data").value(576460752303423489L));
    }

    @Test
    void snowflakeUidReturnsResultEnvelope() throws Exception {
        mockMvc.perform(post("/api/v1/snowflake/uid"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data").value(576460752303423488L));
    }

    @Test
    void deprecatedGetUidStillWorks() throws Exception {
        mockMvc.perform(get("/api/v1/snowflake/uid"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").value(576460752303423488L));
    }

    @Test
    void versionTwoSerializesExactIdsAsDecimalStrings() throws Exception {
        mockMvc.perform(post("/api/v2/segment/uid/biz"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("576460752303423489"));
        mockMvc.perform(post("/api/v2/snowflake/uid"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("576460752303423488"));
        mockMvc.perform(get("/api/v2/snowflake/parse/{id}", Long.MAX_VALUE))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.uid").value(Long.toString(Long.MAX_VALUE)));
        mockMvc.perform(get("/api/v2/segment/list/biz").param("segmentNum", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].segmentStartNum").value("9223372036854775807"))
            .andExpect(jsonPath("$.data[0].length").isNumber());
        mockMvc.perform(get("/api/v1/snowflake/parse/{id}", Long.MAX_VALUE)).andExpect(jsonPath("$.data.uid").isNumber());
        mockMvc.perform(get("/api/v1/segment/list/biz").param("segmentNum", "1"))
            .andExpect(jsonPath("$.data[0].segmentStartNum").isNumber());
    }

    @Test
    void javascriptRoundTripsAdjacentIdsAndMaximumLong() throws Exception {
        String[] responses = {
            mockMvc.perform(post("/api/v2/snowflake/uid")).andReturn().getResponse().getContentAsString(),
            mockMvc.perform(post("/api/v2/segment/uid/biz")).andReturn().getResponse().getContentAsString(),
            mockMvc.perform(get("/api/v2/snowflake/parse/{id}", Long.MAX_VALUE)).andReturn().getResponse().getContentAsString(),
            mockMvc.perform(get("/api/v2/segment/list/biz").param("segmentNum", "1")).andReturn().getResponse().getContentAsString()
        };
        String script = """
            const assert = require('node:assert/strict');
            const [a,b,parsed,batch] = JSON.parse(require('node:fs').readFileSync(0, 'utf8')).map(v => v.data);
            assert.equal(a, '576460752303423488');
            assert.equal(b, '576460752303423489');
            assert.equal(BigInt(b) - BigInt(a), 1n);
            assert.equal(parsed.uid, '9223372036854775807');
            assert.equal(batch[0].segmentStartNum, parsed.uid);
            """;
        Process process;
        try {
            process = new ProcessBuilder("node", "-e", script).redirectErrorStream(true).start();
        } catch (IOException ex) {
            Assumptions.abort("Node.js is required for the JavaScript consumer test: " + ex.getMessage());
            return;
        }
        try {
            try (var input = process.getOutputStream()) {
                input.write(("[" + String.join(",", responses) + "]").getBytes(StandardCharsets.UTF_8));
            }
            assertTrue(process.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void bindingErrorsUseValidationEnvelope() throws Exception {
        for (var request : List.of(get("/api/v1/segment/list/biz"), get("/api/v1/snowflake/parse/text"),
            post("/api/v1/segment/rg").contentType("application/json"))) {
            mockMvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("EXCEPTION"))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
        }
    }

    @Test
    void unexpectedServiceErrorKeepsServerErrorEnvelope() throws Exception {
        mockMvc.perform(post("/api/v1/segment/uid/failing"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.msg").value("Internal server error"));
    }

    private AllocationService allocationService() {
        return new AllocationService() {
            @Override
            public long allocationId(String bizCode) {
                return 1L;
            }

            @Override
            public List<Segment> getSegments(String bizCode, int segmentNum) {
                return List.of(new Segment(Long.MAX_VALUE, 1));
            }

            @Override
            public boolean registerBizCode(String bizCode, int step) {
                return true;
            }
        };
    }

    private SegmentUidGenerator segmentUidGenerator() {
        return new SegmentUidGenerator() {
            @Override
            public long getUID(String bizCode) {
                if ("failing".equals(bizCode)) {
                    throw new IllegalStateException("test service failure");
                }
                return 576460752303423489L;
            }

            @Override
            public List<Segment> getSegments(String bizCode, int segmentNum) {
                return List.of(new Segment(Long.MAX_VALUE, 1));
            }
        };
    }

    private SnowflakeUidGenerator snowflakeUidGenerator() {
        return new SnowflakeUidGenerator() {
            @Override
            public long getUID() {
                return 576460752303423488L;
            }

            @Override
            public SnowflakeUidParsedResult parseUID(long uid) {
                return new SnowflakeUidParsedResult(uid, "2026-01-01 00:00:00", 1, 1);
            }
        };
    }
}
