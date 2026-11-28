package com.github.mxsm.rain.uid.client.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.mxsm.rain.uid.client.exception.ClientHttpRequestException;
import com.github.mxsm.rain.uid.client.exception.UidServerException;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.common.Result;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import com.github.mxsm.rain.uid.core.segment.Segment;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class SdkResponseReader {

    private static final ObjectMapper MAPPER = new ObjectMapper()
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    private SdkResponseReader() {
    }

    static String readAllocationIdentity(String response) {
        String identity = readData(response, new TypeReference<Result<String>>() {});
        if (identity.isBlank()) {
            throw invalidResponse("Missing allocation identity");
        }
        return identity;
    }

    static long readId(String response) {
        return readData(response, new TypeReference<Result<Long>>() {});
    }

    static SnowflakeUidParsedResult readParsedUid(String response, long requestedUid) {
        ParsedUid data = readData(response, new TypeReference<Result<ParsedUid>>() {});
        if (data.uid() != requestedUid || data.timestamp() == null) {
            throw invalidResponse("Server returned an incomplete or mismatched parsed UID");
        }
        return new SnowflakeUidParsedResult(data.uid(), data.timestamp(), data.machineId(), data.sequence());
    }

    private record ParsedUid(@JsonProperty(value = "uid", required = true) long uid,
                             @JsonProperty(value = "timestamp", required = true) String timestamp,
                             @JsonProperty(value = "machineId", required = true) long machineId,
                             @JsonProperty(value = "sequence", required = true) long sequence) {
    }

    static List<Segment> readSegments(String response) {
        List<ReservedSegment> reserved = readData(response, new TypeReference<Result<List<ReservedSegment>>>() {});
        if (reserved.isEmpty()) {
            throw invalidResponse("An allocated segment list must contain at least one segment");
        }
        List<Segment> segments = new ArrayList<>(reserved.size());
        for (ReservedSegment range : reserved) {
            if (range == null || range.length() <= 0) {
                throw invalidResponse("Every allocated segment must have a positive length");
            }
            segments.add(new Segment(range.segmentStartNum(), range.length()));
        }
        return segments;
    }

    private static <T> T readData(String response, TypeReference<Result<T>> type) {
        try {
            Result<T> envelope = MAPPER.readValue(response, type);
            if (envelope == null || envelope.getStatus() == null) {
                throw invalidResponse("Server response is missing its status");
            }
            if (!envelope.isSuccess()) {
                throw new UidServerException(200, envelope.getCode(), envelope.getMsg(), null);
            }
            if (envelope.getData() == null) {
                throw invalidResponse("Successful server response is missing its data");
            }
            return envelope.getData();
        } catch (IOException ex) {
            throw new UidGenerateException(ErrorCode.UPSTREAM_UNAVAILABLE, "Invalid server response", ex);
        }
    }

    static UidGenerateException requestFailure(ClientHttpRequestException ex) {
        if (ex.isOutcomeUnknown()) {
            return new UidGenerateException(ErrorCode.OUTCOME_UNKNOWN, ex.getMessage(), ex);
        }
        if (ex.getHttpStatus() == 0) {
            return new UidGenerateException(ErrorCode.UPSTREAM_UNAVAILABLE, ex.getMessage(), ex);
        }
        String code = null;
        String message = null;
        try {
            JsonNode body = MAPPER.readTree(ex.getResponseBody());
            if (body != null && body.isObject()) {
                code = body.path("code").textValue();
                message = body.path("msg").textValue();
            }
        } catch (IOException ignored) {
            // A proxy may supply a non-JSON response; the HTTP status is still meaningful.
        }
        return new UidServerException(ex.getHttpStatus(), code, message, ex);
    }

    private static UidGenerateException invalidResponse(String message) {
        return new UidGenerateException(ErrorCode.UPSTREAM_UNAVAILABLE, message);
    }

    private record ReservedSegment(@JsonProperty(value = "segmentStartNum", required = true) long segmentStartNum,
                                   @JsonProperty(value = "length", required = true) int length) {
    }
}
