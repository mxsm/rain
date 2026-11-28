package com.github.mxsm.rain.uid.controller;

import com.github.mxsm.rain.uid.core.SegmentUidGenerator;
import com.github.mxsm.rain.uid.core.common.Result;
import com.github.mxsm.rain.uid.core.segment.Segment;
import com.github.mxsm.rain.uid.dto.BizCodeRegisterReqDto;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import com.github.mxsm.rain.uid.security.AdminTokenRequired;
import com.github.mxsm.rain.uid.service.AllocationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Segment UID API.
 */
@RestController
@RequestMapping("/api")
@Validated
public class SegmentUidGeneratorController {

    private final AllocationService allocationService;

    private final SegmentUidGenerator segmentUidGenerator;

    private final UidMetrics uidMetrics;

    public SegmentUidGeneratorController(AllocationService allocationService, SegmentUidGenerator segmentUidGenerator,
        UidMetrics uidMetrics) {
        this.allocationService = allocationService;
        this.segmentUidGenerator = segmentUidGenerator;
        this.uidMetrics = uidMetrics;
    }

    @AdminTokenRequired
    @PostMapping("/v1/segment/rg")
    public Result<Boolean> registerBizCode(@RequestBody @Valid BizCodeRegisterReqDto params) {
        return Result.buildSuccess(allocationService.registerBizCode(params.getBizCode(), params.getStep()));
    }

    @PostMapping("/v1/segment/uid/{bizCode}")
    public Result<Long> createUid(@PathVariable("bizCode") @NotBlank String bizCode) {
        return Result.buildSuccess(generateUid(bizCode));
    }

    @PostMapping("/v2/segment/uid/{bizCode}")
    public Result<String> createExactUid(@PathVariable("bizCode") @NotBlank String bizCode) {
        return Result.buildSuccess(Long.toString(generateUid(bizCode)));
    }

    private long generateUid(String bizCode) {
        long uid = segmentUidGenerator.getUID(bizCode);
        uidMetrics.recordSegmentGenerated();
        return uid;
    }

    @PostMapping("/v1/segment/uid")
    public Result<Long> createUidByQuery(@RequestParam("bizCode") @NotBlank String bizCode) {
        return createUid(bizCode);
    }

    /**
     * @deprecated UID generation has side effects. Use POST /api/v1/segment/uid/{bizCode}.
     */
    @Deprecated(since = "1.0.1", forRemoval = false)
    @GetMapping("/v1/segment/uid/{bizCode}")
    public Result<Long> getUid(@PathVariable("bizCode") @NotBlank String bizCode) {
        return createUid(bizCode);
    }

    @GetMapping("/v1/segment/identity")
    public Result<String> allocationIdentity(@RequestParam("bizCode") @NotBlank String bizCode) {
        return Result.buildSuccess(Long.toString(allocationService.allocationId(bizCode)));
    }

    @GetMapping("/v1/segment/list/{bizCode}")
    public Result<List<Segment>> getStep(@PathVariable("bizCode") @NotBlank String bizCode,
        @RequestParam("segmentNum") @Min(1) @Max(10000) Integer segmentNum) {
        return Result.buildSuccess(allocationService.getSegments(bizCode, segmentNum));
    }

    @GetMapping("/v2/segment/list/{bizCode}")
    public Result<List<ExactSegment>> getExactSegments(@PathVariable("bizCode") @NotBlank String bizCode,
        @RequestParam("segmentNum") @Min(1) @Max(10000) Integer segmentNum) {
        List<ExactSegment> segments = allocationService.getSegments(bizCode, segmentNum).stream()
            .map(segment -> new ExactSegment(Long.toString(segment.getSegmentStartNum()), segment.getLength()))
            .toList();
        return Result.buildSuccess(segments);
    }

    public record ExactSegment(String segmentStartNum, int length) {
    }

    @GetMapping("/v1/segment/list")
    public Result<List<Segment>> getSegmentsByQuery(@RequestParam("bizCode") @NotBlank String bizCode,
        @RequestParam("segmentNum") @Min(1) @Max(10000) Integer segmentNum) {
        return getStep(bizCode, segmentNum);
    }

    @PostMapping("/v2/segment/uid")
    public Result<String> createExactUidByQuery(@RequestParam("bizCode") @NotBlank String bizCode) {
        return createExactUid(bizCode);
    }

    @GetMapping("/v2/segment/list")
    public Result<List<ExactSegment>> getExactSegmentsByQuery(@RequestParam("bizCode") @NotBlank String bizCode,
        @RequestParam("segmentNum") @Min(1) @Max(10000) Integer segmentNum) {
        return getExactSegments(bizCode, segmentNum);
    }
}
