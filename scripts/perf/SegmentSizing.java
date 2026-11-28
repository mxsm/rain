import com.github.mxsm.rain.uid.UidGeneratorBootstrap;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Opt-in hot-key sizing experiment. Launch with the server module's test classpath. */
public class SegmentSizing {
    private static final int CONCURRENCY = 32;
    private static final Pattern ID = Pattern.compile("\"data\"\\s*:\\s*([1-9][0-9]*)");

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equals("sustained"))) {
            throw new IllegalArgumentException("Usage: SegmentSizing.java mysql|postgresql [sustained]");
        }
        String vendor = args[0];
        boolean sustained = args.length == 2;
        try (JdbcDatabaseContainer<?> database = switch (vendor) {
            case "mysql" -> new MySQLContainer("mysql:8.4");
            case "postgresql" -> new PostgreSQLContainer("postgres:18");
            default -> throw new IllegalArgumentException("Unknown database vendor");
        }) {
            database.start();
            try (var sql = database.createConnection("")) {
                System.out.println("Database version: " + sql.getMetaData().getDatabaseProductVersion());
            }
            try (var application = openServer(database); var client = openClient()) {
                URI base = baseUri(application);
                register(client, base, "warmup", 32);
                issue(client, base.resolve("/api/v1/segment/uid/warmup"), 2500);
            }

            int[][] order = vendor.equals("mysql")
                ? new int[][] {{1, 32, 1000}, {32, 1000, 1}, {1000, 1, 32}}
                : new int[][] {{1000, 32, 1}, {32, 1, 1000}, {1, 1000, 32}};
            if (sustained) {
                order = new int[][] {{1000}, {1000}, {1000}};
            }
            System.out.println("trial,vendor,round,step,key,unique,errors,success_per_s,p99_ms,reservations,"
                + "segments,reserved_ids,unused_on_stop,rejected_ids");
            for (int round = 0; round < order.length; round++) {
                for (int step : order[round]) {
                    runTrial(database, vendor, round + 1, step, sustained ? 50_000 : 10_000);
                }
            }
        }
    }

    private static void runTrial(JdbcDatabaseContainer<?> database, String vendor, int round, int step, int count)
        throws Exception {
        String key = "sizing_" + round + "_" + step;
        Sample sample;
        Timer reservations;
        Counter discarded;
        try (var application = openServer(database); var client = openClient()) {
            URI base = baseUri(application);
            register(client, base, key, step);
            issue(client, base.resolve("/api/v1/snowflake/uid"), 1500);
            var registry = application.getBean(MeterRegistry.class);
            reservations = registry.get("rain_uid_segment_allocation_duration").timer();
            discarded = registry.get("rain_uid_segment_discarded_total").counter();
            if (reservations.count() != 0 || discarded.count() != 0) {
                throw new IllegalStateException("Unexpected segment activity before trial");
            }
            sample = issue(client, base.resolve("/api/v1/segment/uid/" + key), count);
            waitForRefill(reservations);
            if (count == 50_000 && reservations.count() < 2) {
                throw new IllegalStateException("Sustained trial did not cross a refill");
            }
        }

        long reserved;
        try (var sql = database.createConnection("");
             var statement = sql.prepareStatement("SELECT max_id FROM mxsm_allocation WHERE biz_code = ?")) {
            statement.setString(1, key);
            try (var result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new IllegalStateException("Allocation row missing for " + key);
                }
                reserved = result.getLong(1) - 1;
            }
        }
        if (reserved % step != 0 || reserved < sample.unique()) {
            throw new IllegalStateException("Cursor inconsistent with reserved segments");
        }
        System.out.printf(Locale.ROOT, "SIZING,%s,%d,%d,%s,%d,%d,%.1f,%.3f,%d,%d,%d,%d,%d%n",
            vendor, round, step, key, sample.unique(), sample.errors(), sample.unique() * 1e9 / sample.elapsedNanos(),
            sample.p99Millis(), reservations.count(), reserved / step, reserved, reserved - sample.unique(),
            Math.round(discarded.count()) * step);
    }

    private static ConfigurableApplicationContext openServer(JdbcDatabaseContainer<?> database) {
        return new SpringApplicationBuilder(UidGeneratorBootstrap.class).run(
            "--server.address=127.0.0.1", "--server.port=0", "--spring.profiles.active=local",
            "--mxsm.uid.security.enabled=true", "--mxsm.uid.security.tokens=sizing-read",
            "--mxsm.uid.security.admin-tokens=sizing-admin", "--mxsm.uid.snowflake.machine-id=7",
            "--mxsm.uid.segment.cache-size=16", "--mxsm.uid.segment.threshold=40",
            "--mxsm.uid.segment.prefetch-threads=4", "--mxsm.uid.segment.wait-timeout-millis=3000",
            "--spring.datasource.hikari.maximum-pool-size=20", "--logging.level.root=ERROR",
            "--RAIN_DATASOURCE_URL=" + database.getJdbcUrl(), "--RAIN_DATASOURCE_USERNAME=" + database.getUsername(),
            "--RAIN_DATASOURCE_PASSWORD=" + database.getPassword());
    }

    private static URI baseUri(ConfigurableApplicationContext application) {
        return URI.create("http://127.0.0.1:" + application.getEnvironment().getRequiredProperty("local.server.port"));
    }

    private static HttpClient openClient() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    }

    private static void register(HttpClient client, URI base, String key, int step) throws Exception {
        String json = "{\"bizCode\":\"" + key + "\",\"step\":" + step + "}";
        var request = HttpRequest.newBuilder(base.resolve("/api/v1/segment/rg")).timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json").header("X-API-Key", "sizing-admin")
            .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || !response.body().contains("\"data\":true")) {
            throw new IllegalStateException("Business code registration failed for " + key);
        }
    }

    private record Sample(int unique, int errors, long elapsedNanos, double p99Millis) {
    }

    private static Sample issue(HttpClient client, URI endpoint, int count) throws Exception {
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(15))
            .header("X-API-Key", "sizing-read").POST(HttpRequest.BodyPublishers.noBody()).build();
        var ids = ConcurrentHashMap.<Long>newKeySet();
        var errors = new AtomicInteger();
        var next = new AtomicInteger();
        var ready = new CountDownLatch(CONCURRENCY);
        var start = new CountDownLatch(1);
        long[] latency = new long[count];
        long elapsed;
        try (var pool = Executors.newFixedThreadPool(CONCURRENCY)) {
            var workers = new ArrayList<Future<Void>>();
            for (int worker = 0; worker < CONCURRENCY; worker++) {
                workers.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    int index;
                    while ((index = next.getAndIncrement()) < count) {
                        long begin = System.nanoTime();
                        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                        latency[index] = System.nanoTime() - begin;
                        var match = ID.matcher(response.body());
                        if (response.statusCode() != 200 || !response.body().contains("\"status\":\"SUCCESS\"")
                            || !response.body().contains("\"code\":\"SUCCESS\"") || !match.find()) {
                            errors.incrementAndGet();
                        } else if (!ids.add(Long.parseLong(match.group(1)))) {
                            throw new IllegalStateException("Duplicate UID within " + endpoint.getPath());
                        }
                    }
                    return null;
                }));
            }
            ready.await();
            long begin = System.nanoTime();
            start.countDown();
            for (var worker : workers) {
                worker.get();
            }
            elapsed = System.nanoTime() - begin;
        }
        if (ids.size() != count || errors.get() != 0) {
            throw new IllegalStateException("Incomplete trial: successes=" + ids.size() + ", errors=" + errors.get());
        }
        Arrays.sort(latency);
        return new Sample(ids.size(), errors.get(), elapsed, latency[(int) Math.ceil(0.99 * count) - 1] / 1e6);
    }

    private static void waitForRefill(Timer reservations) throws InterruptedException {
        long previous = -1;
        int stable = 0;
        for (int attempt = 0; attempt < 40; attempt++) {
            Thread.sleep(100);
            long current = reservations.count();
            stable = current == previous ? stable + 1 : 0;
            if (stable == 5) {
                return;
            }
            previous = current;
        }
        throw new IllegalStateException("Prefetch activity did not settle before shutdown");
    }
}
