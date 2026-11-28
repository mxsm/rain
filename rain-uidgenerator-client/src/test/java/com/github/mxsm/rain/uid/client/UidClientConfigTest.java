package com.github.mxsm.rain.uid.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class UidClientConfigTest {

    @Test
    void builderAndDirectConstructorIsolateEndpointListsAndCredentials() throws IOException {
        HttpServer firstServer = startEndpoint("first", 101);
        HttpServer secondServer = startEndpoint("second", 202);
        try {
            String a = "http://127.0.0.1:" + firstServer.getAddress().getPort();
            String b = "http://127.0.0.1:" + secondServer.getAddress().getPort();
            UidClientBuilder builder = UidClient.builder().setUidGeneratorServerUris(a).setToken("first");
            UidClient first = builder.build();
            UidClient second = builder.setUidGeneratorServerUris(b).setToken("second").build();
            Config config = new Config();
            config.setUidGeneratorServerUris(List.of(a));
            config.setToken("first");
            UidClient direct = new UidClientImpl(config);
            try {
                config.getUidGeneratorServerUris().clear();
                config.setToken("second");
                assertEquals(101L, first.getSnowflakeUid());
                assertEquals(202L, second.getSnowflakeUid());
                assertEquals(101L, direct.getSnowflakeUid());
            } finally {
                first.shutdown();
                second.shutdown();
                direct.shutdown();
            }
        } finally {
            firstServer.stop(0);
            secondServer.stop(0);
        }
    }

    private HttpServer startEndpoint(String token, long value) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/snowflake/uid", exchange -> {
            boolean authorized = ("Bearer " + token).equals(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = ("{\"status\":\"SUCCESS\",\"data\":" + value + "}").getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(authorized ? 200 : 401, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        return server;
    }
}
