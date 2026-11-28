package com.github.mxsm.rain.uid.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.mxsm.rain.uid.client.exception.ClientHttpRequestException;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SdkRetryPolicyTest {

    @Test
    void permanentErrorsDoNotRetryOrPenalizeTheEndpoint() throws IOException {
        try (var first = new Endpoint(401); var second = new Endpoint(200)) {
            Config config = config(first.uri(), second.uri());
            for (int status : new int[] {401, 404}) {
                first.status = status;
                assertEquals(status, assertThrows(ClientHttpRequestException.class,
                    () -> Http2Requester.executeGET(config, "/read")).getHttpStatus());
                Http2Requester.executeGET(config, "/read"); // normal round-robin selects the second endpoint
            }
            assertEquals(2, first.calls.get());
            assertEquals(2, second.calls.get());
        }
    }

    @Test
    void onlyTheFailingClientPenalizesAnEndpointAndSafeReadsFailOver() throws IOException {
        try (var first = new Endpoint(503); var second = new Endpoint(200)) {
            Config a = config(first.uri(), second.uri());
            Config b = config(first.uri(), second.uri());
            Http2Requester.executeGET(a, "/api/v1/snowflake/parse/42");
            first.status = 200;
            Http2Requester.executeGET(b, "/api/v1/snowflake/parse/42");
            assertEquals(2, first.calls.get());
            assertEquals(1, second.calls.get());
        }
    }

    @Test
    void allocationCanFailOverWhenTheConnectionIsRefused() throws IOException {
        try (var live = new Endpoint(200)) {
            int unused;
            try (var socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
                unused = socket.getLocalPort();
            }
            Http2Requester.executePOST(config("http://127.0.0.1:" + unused, live.uri()), "/allocate");
            assertEquals(1, live.calls.get());
        }
    }

    @Test
    void uncertainAllocationTimeoutIsReportedWithoutReplay() throws IOException {
        for (boolean remote : new boolean[] {true, false}) {
            try (var first = new Endpoint(200); var spare = new Endpoint(200)) {
                first.delayMillis = 1200;
                UidClient client = UidClient.builder().setUidGeneratorServerUris(first.uri(), spare.uri())
                    .setReadTimeout(Duration.ofMillis(400)).setRetryBackoff(Duration.ZERO).setMaxRetries(2).build();
                try {
                    UidGenerateException error = assertThrows(UidGenerateException.class,
                        () -> client.getSegmentUid("orders", remote));
                    assertEquals(ErrorCode.OUTCOME_UNKNOWN, error.getErrorCode());
                    assertEquals(1, first.calls.get());
                    assertEquals(0, spare.calls.get());
                } finally {
                    client.shutdown();
                }
            }
        }
    }

    private Config config(String... uris) {
        Config config = new Config();
        config.setUidGeneratorServerUris(List.of(uris));
        config.setFailurePenalty(Duration.ofMinutes(1));
        config.setRetryBackoff(Duration.ZERO);
        return config;
    }

    private static class Endpoint implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger calls = new AtomicInteger();
        volatile int status;
        volatile long delayMillis;

        Endpoint(int status) throws IOException {
            this.status = status;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    if (delayMillis > 0) {
                        try {
                            Thread.sleep(delayMillis);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    byte[] body = "{\"status\":\"SUCCESS\",\"data\":42}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(this.status, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
        }

        String uri() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
