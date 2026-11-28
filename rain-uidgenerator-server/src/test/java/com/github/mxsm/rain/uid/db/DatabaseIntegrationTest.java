package com.github.mxsm.rain.uid.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.mxsm.rain.uid.UidGeneratorBootstrap;
import com.github.mxsm.rain.uid.client.UidClient;
import com.github.mxsm.rain.uid.common.DeployEnvType;
import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import com.github.mxsm.rain.uid.core.segment.Segment;
import com.github.mxsm.rain.uid.dao.SnowflakeNodeDao;
import com.github.mxsm.rain.uid.entity.SnowflakeNodeEntity;
import com.github.mxsm.rain.uid.service.AllocationService;
import com.github.mxsm.rain.uid.service.DefaultSnowflakeServerUidGeneratorImpl;
import com.github.mxsm.rain.uid.service.SnowflakeWorkerRegistry;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.JdbcDatabaseContainer;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class DatabaseIntegrationTest {

    private ConfigurableApplicationContext application;
    private AllocationService allocations;
    private JdbcTemplate jdbc;

    abstract JdbcDatabaseContainer<?> database();

    static ConfigurableApplicationContext startApplication(JdbcDatabaseContainer<?> database, String... overrides) {
        return startAtAddress(database, "127.0.0.1", overrides);
    }

    static ConfigurableApplicationContext startAtAddress(JdbcDatabaseContainer<?> database, String address, String... overrides) {
        String[] defaults = {
            "--spring.profiles.active=local", "--server.address=" + address, "--server.port=0",
            "--RAIN_DATASOURCE_URL=" + database.getJdbcUrl(), "--RAIN_DATASOURCE_USERNAME=" + database.getUsername(),
            "--RAIN_DATASOURCE_PASSWORD=" + database.getPassword()};
        return new SpringApplicationBuilder(UidGeneratorBootstrap.class).run(
            java.util.stream.Stream.concat(java.util.Arrays.stream(defaults), java.util.Arrays.stream(overrides))
                .toArray(String[]::new));
    }

    @BeforeAll
    void startServer() {
        application = startApplication(database());
        allocations = application.getBean(AllocationService.class);
        jdbc = application.getBean(JdbcTemplate.class);
    }

    @AfterAll
    void stopServer() {
        if (application != null) {
            application.close();
        }
    }

    @Test
    void verifiesDatabaseVersion() throws SQLException {
        try (var connection = database().createConnection("")) {
            var metadata = connection.getMetaData();
            String product = metadata.getDatabaseProductName();
            System.out.printf("Rain integration database: %s %s%n", product, metadata.getDatabaseProductVersion());
            switch (product) {
                case "PostgreSQL" -> assertEquals(18, metadata.getDatabaseMajorVersion());
                case "MySQL" -> {
                    assertEquals(8, metadata.getDatabaseMajorVersion());
                    assertEquals(4, metadata.getDatabaseMinorVersion());
                }
                default -> throw new AssertionError("Unexpected database: " + product);
            }
        }
    }

    @Test
    void reservesDisjointSegmentsInConcurrentTransactions() throws Exception {
        allocations.registerBizCode("orders", 100);
        List<List<Segment>> batches = concurrently(32, () -> allocations.getSegments("orders", 3));
        List<Segment> segments = batches.stream().flatMap(List::stream)
            .sorted(Comparator.comparingLong(Segment::getSegmentStartNum)).toList();
        assertEquals(96, segments.size());
        for (int i = 0; i < segments.size(); i++) {
            assertEquals(1 + i * 100L, segments.get(i).getSegmentStartNum());
            assertEquals(100, segments.get(i).getLength());
        }
        assertEquals(9601L, cursor("orders"));
    }

    @Test
    void appliesTheSameBusinessKeyEqualityToRegistrationAndAllocation() {
        allocations.registerBizCode("Café ", 10);
        assertThrows(DuplicateKeyException.class, () -> allocations.registerBizCode("CAFE", 20));
        assertEquals(1, allocations.getSegments("cafe", 1).getFirst().getSegmentStartNum());
        assertEquals(11, allocations.getSegments("Café  ", 1).getFirst().getSegmentStartNum());
        UidGenerateException missing = assertThrows(UidGenerateException.class,
            () -> allocations.getSegments("unregistered", 1));
        assertEquals(ErrorCode.BIZ_CODE_NOT_FOUND, missing.getErrorCode());
    }

    @Test
    void sdkUsesTheExactRegisteredBusinessNameAcrossBothHttpRoutes() {
        String url = "http://127.0.0.1:" + application.getEnvironment().getProperty("local.server.port");
        allocations.registerBizCode("path-prefix", 10);
        UidClient client = UidClient.builder().setUidGeneratorServerUris(url).setSegmentNum(2).setThreshold(0).build();
        try {
            for (String key : List.of("path-prefix west", "path-prefix?west", "path-prefix#west",
                "path-prefix%20", "path-prefix中文", "path-prefix/west", "path-prefix\\west", "..")) {
                allocations.registerBizCode(key, 10);
                assertEquals(1L, client.getSegmentUid(key));
                long reservationStart = cursor(key);
                assertTrue(reservationStart > 1);
                assertEquals(reservationStart, client.getSegmentUid(key, false));
                assertEquals(reservationStart + 20, cursor(key));
                assertEquals(1L, cursor("path-prefix"));
            }
        } finally {
            client.shutdown();
        }
    }

    @Test
    void advancesLargeStepsAndRollsBackAnOverflow() {
        allocations.registerBizCode("large", Integer.MAX_VALUE);
        List<Segment> segments = allocations.getSegments("large", 2);
        assertEquals(1L + Integer.MAX_VALUE, segments.getLast().getSegmentStartNum());
        assertEquals(1L + 2L * Integer.MAX_VALUE, cursor("large"));

        jdbc.update("UPDATE mxsm_allocation SET max_id = ? WHERE biz_code = ?", Long.MAX_VALUE - 1, "large");
        UidGenerateException overflow = assertThrows(UidGenerateException.class,
            () -> allocations.getSegments("large", 1));
        assertEquals(ErrorCode.SEGMENT_ALLOCATE_FAILED, overflow.getErrorCode());
        assertEquals(Long.MAX_VALUE - 1, cursor("large"));
    }

    @Test
    void reservesFreshRangesWithinOneTransactionAndRollsThemBackTogether() {
        allocations.registerBizCode("rollback", 10);
        application.getBean(TransactionTemplate.class).executeWithoutResult(transaction -> {
            assertEquals(1, allocations.getSegments("rollback", 1).getFirst().getSegmentStartNum());
            assertEquals(11, allocations.getSegments("rollback", 1).getFirst().getSegmentStartNum());
            transaction.setRollbackOnly();
        });
        assertEquals(1, cursor("rollback"));
    }

    @Test
    void servicesWithIdenticalListenersAcquireDistinctWorkersAndRejectLiveConflicts() {
        var first = application.getBean(DefaultSnowflakeServerUidGeneratorImpl.class);
        try (var other = startApplication(database(), "--mxsm.uid.snowflake.node-key=other-instance")) {
            var second = other.getBean(DefaultSnowflakeServerUidGeneratorImpl.class);
            assertNotEquals(first.getMachineId(), second.getMachineId());
            assertNotEquals(first.getUID(), second.getUID());
            assertThrows(org.springframework.beans.factory.BeanCreationException.class,
                () -> startApplication(database(), "--mxsm.uid.snowflake.machine-id=" + first.getMachineId()));
        }
    }

    @Test
    void reusesLogicalIdentityAcrossIpv6AndIpv4Bindings() {
        long worker;
        try (var ipv6 = startAtAddress(database(), "::1", "--mxsm.uid.snowflake.node-key=dual-stack")) {
            worker = ipv6.getBean(DefaultSnowflakeServerUidGeneratorImpl.class).getMachineId();
        }
        try (var ipv4 = startApplication(database(), "--mxsm.uid.snowflake.node-key=dual-stack")) {
            assertEquals(worker, ipv4.getBean(DefaultSnowflakeServerUidGeneratorImpl.class).getMachineId());
        }
    }

    @Test
    void handoffRetainsCommittedWindowAndRejectsIncompatibleLayouts() {
        var registry = application.getBean(SnowflakeWorkerRegistry.class);
        String layout = jdbc.queryForObject("SELECT layout_key FROM rain_worker_registry_lock WHERE id = 1", String.class);
        long worker = registry.claim(300L, null, 0, 1023, "first-generation", 15000);
        assertEquals(-1, registry.bindLayout(worker, "first-generation", layout));
        registry.reserveThrough(worker, "first-generation", 250);
        // The first process may die immediately after committing without returning an ID.
        jdbc.update("UPDATE rain_worker SET lease_until_ms = 0 WHERE worker_id = ?", worker);
        registry.claim(worker, null, 0, 1023, "second-generation", 15000);
        assertEquals(250, registry.bindLayout(worker, "second-generation", layout));
        assertThrows(UidGenerateException.class, () -> registry.reserveThrough(worker, "first-generation", 260));
        assertThrows(UidGenerateException.class, () -> registry.reserveThrough(worker, "second-generation", 249));
        assertThrows(UidGenerateException.class, () -> registry.bindLayout(worker, "second-generation", "different-layout"));
        registry.reserveThrough(worker, "second-generation", 300);
        registry.reserveThrough(worker, "second-generation", 300);
        assertEquals(300, registry.bindLayout(worker, "second-generation", layout));
        application.getBean(TransactionTemplate.class).executeWithoutResult(outer -> {
            registry.reserveThrough(worker, "second-generation", 350);
            outer.setRollbackOnly();
        });
        assertEquals(350, registry.bindLayout(worker, "second-generation", layout));
        registry.release(worker, "second-generation");
    }

    @Test
    void expiredOwnershipCannotRenewOrReleaseItsSuccessor() {
        var registry = application.getBean(SnowflakeWorkerRegistry.class);
        long id = registry.claim(223L, null, 0, 1023, "previous", 15000);
        assertThrows(UidGenerateException.class, () -> registry.claim(id, null, 0, 1023, "next", 15000));
        jdbc.update("UPDATE rain_worker SET lease_until_ms = 0 WHERE worker_id = ?", id);
        assertEquals(id, registry.claim(id, null, 0, 1023, "next", 15000));
        assertEquals(false, registry.renew(id, "previous", 15000));
        registry.release(id, "previous");
        assertTrue(registry.renew(id, "next", 15000));
        registry.release(id, "next");
    }

    @Test
    void concurrentRegistrationsReturnOneWorkerIdPerAddressAndPort() throws Exception {
        SnowflakeNodeDao nodes = application.getBean(SnowflakeNodeDao.class);
        List<Long> ids = concurrently(16, () -> registerNode(nodes, 9001));
        assertNotNull(ids.getFirst());
        assertTrue(ids.stream().allMatch(ids.getFirst()::equals));
        assertEquals(ids.getFirst(), nodes.selectSnowflakeNode(123L, 9001).getId());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mxsm_snowfalke_node WHERE host_name = 123 AND port = 9001",
            Integer.class));
        assertNotEquals(ids.getFirst(), registerNode(nodes, 9002));
    }

    @Test
    void enforcesRegistrationRolesBeforeUpdatingTheDatabase() {
        RestClient http = RestClient.create("http://127.0.0.1:" + application.getEnvironment().getProperty("local.server.port"));
        Map<String, Object> registration = Map.of("bizCode", "roles", "step", 10);
        UidSecurityProperties security = application.getBean(UidSecurityProperties.class);
        boolean previouslyEnabled = security.isEnabled();
        List<String> previousTokens = security.getTokens();
        List<String> previousAdmins = security.getAdminTokens();
        try {
            security.setTokens(List.of("generate"));
            security.setAdminTokens(List.of("admin"));
            security.setEnabled(true);
            assertThrows(HttpClientErrorException.Unauthorized.class, () -> http.post().uri("/api/v1/segment/rg")
                .body(registration).retrieve().toBodilessEntity());
            assertThrows(HttpClientErrorException.Unauthorized.class, () -> http.post().uri("/api/v1/segment/rg")
                .header("X-API-Key", "generate").body(registration).retrieve().toBodilessEntity());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mxsm_allocation WHERE biz_code = 'roles'", Integer.class));
            assertEquals("UP", http.get().uri("/actuator/health/readiness").retrieve().body(Map.class).get("status"));
            assertEquals(true, http.post().uri("/api/v1/segment/rg").header("Authorization", "Bearer admin")
                .body(registration).retrieve().body(Map.class).get("data"));
            assertEquals(1, http.post().uri("/api/v1/segment/uid/roles").header("X-API-Key", "generate")
                .retrieve().body(Map.class).get("data"));
            assertEquals("SUCCESS", http.get().uri("/api/v1/segment/list/roles?segmentNum=1")
                .header("X-API-Key", "generate").retrieve().body(Map.class).get("code"));
        } finally {
            security.setEnabled(previouslyEnabled);
            security.setTokens(previousTokens);
            security.setAdminTokens(previousAdmins);
        }
    }

    @Test
    void sdkUsesTheGeneratingServersSnowflakeLayout() {
        // Use a fresh worker so a restart-fencing test cannot leave this issuer in its recovery window.
        try (var issuer = startApplication(database(), "--mxsm.uid.snowflake.node-key=sdk-default-layout")) {
            assertSdkParseMatches(issuer);
        }
    }

    static void assertSdkParseMatches(ConfigurableApplicationContext server) {
        String base = "http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port");
        UidClient client = UidClient.builder().setUidGeneratorServerUris(base).build();
        try {
            long uid = client.getSnowflakeUid();
            var expected = server.getBean(DefaultSnowflakeServerUidGeneratorImpl.class).parseUID(uid);
            var actual = client.parseSnowflakeUid(uid);
            assertEquals(expected.getUid(), actual.getUid());
            assertEquals(expected.getTimestamp(), actual.getTimestamp());
            assertEquals(expected.getMachineId(), actual.getMachineId());
            assertEquals(expected.getSequence(), actual.getSequence());
        } finally {
            client.shutdown();
        }
    }

    @Test
    void servesIdsOverHttpAndReusesTheWorkerAfterRestart() {
        RestClient http = RestClient.create("http://127.0.0.1:" + application.getEnvironment().getProperty("local.server.port"));
        assertEquals(true, http.post().uri("/api/v1/segment/rg").body(Map.of("bizCode", "http", "step", 10))
            .retrieve().body(Map.class).get("data"));
        assertEquals(1, http.post().uri("/api/v1/segment/uid/http").retrieve().body(Map.class).get("data"));
        Number snowflake = (Number) http.post().uri("/api/v1/snowflake/uid").retrieve().body(Map.class).get("data");
        assertTrue(snowflake.longValue() > 0);

        long worker = application.getBean(DefaultSnowflakeServerUidGeneratorImpl.class).getMachineId();
        stopServer();
        startServer();
        assertEquals(worker, application.getBean(DefaultSnowflakeServerUidGeneratorImpl.class).getMachineId());
    }

    @Test
    void servesRemoteAndCachedIdsThroughThePublicSdk() {
        String url = "http://127.0.0.1:" + application.getEnvironment().getProperty("local.server.port");
        RestClient http = RestClient.create(url);
        for (String key : List.of("sdk-remote", "sdk-cache")) {
            assertEquals(true, http.post().uri("/api/v1/segment/rg").body(Map.of("bizCode", key, "step", 10))
                .retrieve().body(Map.class).get("data"));
        }
        UidClient client = UidClient.builder().setUidGeneratorServerUris(url).setSegmentNum(2).setThreshold(0).build();
        try {
            assertTrue(client.getSnowflakeUid() > 0);
            assertEquals(1L, client.getSegmentUid("sdk-remote"));
            assertEquals(1L, client.getSegmentUid("sdk-cache", false));
            assertEquals(21L, cursor("sdk-cache"));
            assertEquals(2L, client.getSegmentUid("sdk-cache", false));
            assertEquals(21L, cursor("sdk-cache"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    void equivalentDatabaseKeysUseOneInitialReservationPerCache() throws Exception {
        String name = "identity-cafe";
        allocations.registerBizCode(name, 500);
        allocations.registerBizCode("identity-other", 500);
        List<String> aliases = List.of(name, "IDENTITY-CAFE", "identity-café", "identity-cafe  ");
        var call = new java.util.concurrent.atomic.AtomicInteger();
        var generator = application.getBean(com.github.mxsm.rain.uid.core.SegmentUidGenerator.class);
        var ids = concurrently(16, () -> generator.getUID(aliases.get(call.getAndIncrement() % aliases.size())));
        assertEquals(16, new java.util.HashSet<>(ids).size());
        int capacity = application.getBean(com.github.mxsm.rain.uid.config.SegmentUidGeneratorConfig.class).getCacheSize();
        long initial = 1L + capacity * 500L;
        assertEquals(initial, cursor(name));
        assertNotEquals(allocations.allocationId(name), allocations.allocationId("identity-other"));

        String url = "http://127.0.0.1:" + application.getEnvironment().getProperty("local.server.port");
        UidClient sdk = UidClient.builder().setUidGeneratorServerUris(url).setSegmentNum(2)
            .setThreshold(0).setResolveSegmentIdentity(true).build();
        try {
            for (int i = 0; i < aliases.size(); i++) {
                assertEquals(initial + i, sdk.getSegmentUid(aliases.get(i), false));
            }
            assertEquals(initial + 1000, cursor(name));
        } finally {
            sdk.shutdown();
        }
    }

    private long cursor(String bizCode) {
        return jdbc.queryForObject("SELECT max_id FROM mxsm_allocation WHERE biz_code = ?", Long.class, bizCode);
    }

    private static Long registerNode(SnowflakeNodeDao nodes, int port) {
        SnowflakeNodeEntity node = new SnowflakeNodeEntity();
        node.setHostName(123L);
        node.setPort(port);
        node.setDeployEnvType(DeployEnvType.ACTUAL);
        nodes.insertSnowflakeNode(node);
        return node.getId();
    }

    private static <T> List<T> concurrently(int count, Callable<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
