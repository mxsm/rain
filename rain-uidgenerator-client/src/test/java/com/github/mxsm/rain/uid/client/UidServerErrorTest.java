package com.github.mxsm.rain.uid.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.mxsm.rain.uid.client.exception.UidServerException;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class UidServerErrorTest {

    @Test
    void preservesStatusAndBusinessCodesForAllGenerationPaths() throws IOException {
        check(404, "{\"status\":\"EXCEPTION\",\"code\":\"BIZ_CODE_NOT_FOUND\"}",
            client -> client.getSegmentUid("absent"), ErrorCode.BIZ_CODE_NOT_FOUND, "BIZ_CODE_NOT_FOUND");
        check(401, "{\"code\":\"UNAUTHORIZED\"}", UidClient::getSnowflakeUid, ErrorCode.UNAUTHORIZED, "UNAUTHORIZED");
        check(502, "<html>Bad gateway</html>", client -> client.getSegmentUid("orders", false),
            ErrorCode.UPSTREAM_UNAVAILABLE, null);
        check(503, "{\"code\":\"NEW_SERVER_CODE\"}", UidClient::getSnowflakeUid,
            ErrorCode.UPSTREAM_UNAVAILABLE, "NEW_SERVER_CODE");
        check(200, "{\"status\":\"EXCEPTION\",\"code\":\"UID_UNAVAILABLE\"}", UidClient::getSnowflakeUid,
            ErrorCode.UID_UNAVAILABLE, "UID_UNAVAILABLE");
    }

    private void check(int status, String body, Consumer<UidClient> operation, ErrorCode category, String serverCode)
        throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        UidClient client = UidClient.builder().setUidGeneratorServerUris("http://127.0.0.1:" + server.getAddress().getPort())
            .setMaxRetries(0).build();
        try {
            UidServerException error = assertThrows(UidServerException.class, () -> operation.accept(client));
            assertEquals(status, error.getHttpStatus());
            assertEquals(category, error.getErrorCode());
            assertEquals(serverCode, error.getServerCode());
        } finally {
            client.shutdown();
            server.stop(0);
        }
    }
}
