package com.github.mxsm.rain.uid.client.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import org.junit.jupiter.api.Test;

class SdkResponseReaderTest {

    @Test
    void readsOldAndExtendedResponsesAtFullPrecision() {
        assertEquals(Long.MAX_VALUE, SdkResponseReader.readId(
            "{\"status\":\"SUCCESS\",\"data\":9223372036854775807}"));
        var segments = SdkResponseReader.readSegments("""
            {"status":"SUCCESS","success":true,"anotherField":1,
             "data":[{"segmentStartNum":9007199254740993,"length":2,"ok":true}]}
            """);
        assertEquals(9007199254740993L, segments.getFirst().createSegmentUid());
        assertEquals(9007199254740994L, segments.getFirst().createSegmentUid());
    }

    @Test
    void rejectsIncompleteAndUnsuccessfulResponses() {
        for (String value : new String[] {"{}", "{\"status\":\"SUCCESS\"}",
            "{\"status\":\"EXCEPTION\",\"success\":true,\"data\":1}", "{\"status\":\"SUCCESS\",\"data\":1.5}"}) {
            assertEquals(ErrorCode.UPSTREAM_UNAVAILABLE,
                assertThrows(UidGenerateException.class, () -> SdkResponseReader.readId(value)).getErrorCode());
        }
        for (String ranges : new String[] {"[]", "[null]", "[{\"length\":1}]",
            "[{\"segmentStartNum\":2}]", "[{\"segmentStartNum\":null,\"length\":2}]"}) {
            String response = "{\"status\":\"SUCCESS\",\"data\":" + ranges + "}";
            assertThrows(UidGenerateException.class, () -> SdkResponseReader.readSegments(response));
        }
    }
}
