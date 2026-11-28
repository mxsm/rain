package com.github.mxsm.rain.uid.controller;

import com.github.mxsm.rain.uid.core.SnowflakeUidGenerator;
import com.github.mxsm.rain.uid.core.common.Result;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Snowflake UID API.
 */
@RestController
@RequestMapping("/api")
public class SnowflakeUidGeneratorController {

    private final SnowflakeUidGenerator snowflakeUidGenerator;

    private final UidMetrics uidMetrics;

    public SnowflakeUidGeneratorController(SnowflakeUidGenerator snowflakeUidGenerator, UidMetrics uidMetrics) {
        this.snowflakeUidGenerator = snowflakeUidGenerator;
        this.uidMetrics = uidMetrics;
    }

    @PostMapping("/v1/snowflake/uid")
    public Result<Long> createUid() {
        return Result.buildSuccess(generateUid());
    }

    @PostMapping("/v2/snowflake/uid")
    public Result<String> createExactUid() {
        return Result.buildSuccess(Long.toString(generateUid()));
    }

    private long generateUid() {
        long uid = snowflakeUidGenerator.getUID();
        uidMetrics.recordSnowflakeGenerated();
        return uid;
    }

    /**
     * @deprecated UID generation has side effects. Use POST /api/v1/snowflake/uid.
     */
    @Deprecated(since = "1.0.1", forRemoval = false)
    @GetMapping("/v1/snowflake/uid")
    public Result<Long> getUid() {
        return createUid();
    }

    @GetMapping("/v1/snowflake/parse/{uid}")
    public Result<SnowflakeUidParsedResult> parseUid(@PathVariable("uid") Long uid) {
        return Result.buildSuccess(snowflakeUidGenerator.parseUID(uid));
    }

    @GetMapping("/v2/snowflake/parse/{uid}")
    public Result<ExactParsedUid> parseExactUid(@PathVariable("uid") long uid) {
        SnowflakeUidParsedResult parsed = snowflakeUidGenerator.parseUID(uid);
        return Result.buildSuccess(new ExactParsedUid(Long.toString(parsed.getUid()), parsed.getTimestamp(),
            parsed.getMachineId(), parsed.getSequence()));
    }

    public record ExactParsedUid(String uid, String timestamp, long machineId, long sequence) {
    }
}
