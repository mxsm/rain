# Java SDK

Dependency:

```xml
<dependency>
  <groupId>com.github.mxsm</groupId>
  <artifactId>rain-uidgenerator-client</artifactId>
  <version>1.0.1</version>
</dependency>
```

A segment cache miss uses one monotonic wait budget across lock acquisition, segment switching, and waiting for replenishment. The default budget is 3000 ms. An interrupted wait preserves the thread interrupt flag and returns `UID_UNAVAILABLE`.

Enable `setResolveSegmentIdentity(true)` after all configured endpoints support the identity query and share one database writer. The client resolves each new spelling and reuses one local panel per allocation row. The default uses the original v1 calls and works with older servers.

`setMaxCacheEntries(n)` limits resident panels and aliases separately (default 1024 each). Read `segmentCacheStats()` for current sizes, evictions and discarded segments.

## Remote Mode

Remote mode is the default. The SDK calls Rain server APIs and supports endpoint round-robin, failure failover, timeouts, finite retries, token headers, and graceful shutdown.

```java
import com.github.mxsm.rain.uid.client.UidClient;
import java.time.Duration;

UidClient client = UidClient.builder()
    .setUidGeneratorServerUris(
        "http://rain-uidgenerator-0.rain-uidgenerator-headless:8080",
        "http://rain-uidgenerator-1.rain-uidgenerator-headless:8080",
        "http://rain-uidgenerator-2.rain-uidgenerator-headless:8080")
    .setToken(System.getenv("RAIN_UID_TOKEN"))
    .setConnectTimeout(Duration.ofSeconds(1))
    .setReadTimeout(Duration.ofSeconds(2))
    .setMaxRetries(2)
    .setRetryBackoff(Duration.ofMillis(50))
    .setFailurePenalty(Duration.ofSeconds(1))
    .build();

try {
    long segmentId = client.getSegmentUid("orders");
    long snowflakeId = client.getSnowflakeUid();
} finally {
    client.shutdown();
}
```

The SDK reads generation results from the response status and 64-bit ID or reserved ranges. Additional server response fields are accepted. A successful response missing its ID or range bounds raises an upstream error.

`setUidGeneratorServerUir` is kept for compatibility but is deprecated. Use `setUidGeneratorServerUris`.

Each client takes a snapshot at construction. To reuse a builder, build the first client, set the second endpoint and token on the builder, then call `build()` again. The first client keeps its own endpoint list, token and timeouts. Shut down both clients when finished.

## Local Segment Cache

Local segment mode fetches batches from the server and generates IDs in-process:

```java
UidClient client = UidClient.builder()
    .setUidGeneratorServerUris("http://rain-uidgenerator:8080")
    .setToken(System.getenv("RAIN_UID_TOKEN"))
    .isSegmentUidFromRemote(false)
    .setSegmentNum(32)
    .setThreshold(30)
    .setPrefetchThreads(2)
    .setSegmentWaitTimeoutMillis(3000)
    .build();
```

This mode reduces request latency. The server reserves each segment atomically in the configured MySQL or PostgreSQL database. If all local segments are exhausted and refill does not arrive before `segmentWaitTimeoutMillis`, the SDK throws `UidUnavailableException`.

## Local Snowflake Mode

Local Snowflake mode no longer uses random worker IDs. Configure one deterministic source.

Explicit machine ID:

```java
UidClient client = UidClient.builder()
    .isSnowflakeUidFromRemote(false)
    .setMachineId(7)
    .setMaxBackwardMillis(1000)
    .build();
```

Kubernetes StatefulSet pod ordinal:

```java
UidClient client = UidClient.builder()
    .isSnowflakeUidFromRemote(false)
    .isContainer(true)
    .setPodName(System.getenv("HOSTNAME"))
    .build();
```

The worker ID must be within the configured `machineIdBits` range. Invalid or missing worker IDs fail fast.

### Offline worker restart state

A local Snowflake generator exclusively locks one durable state file for its machine ID. The default directory is `${user.home}/.rain/snowflake`. Use `UidClient.builder().setSnowflakeStateDirectory(path)` to select the persistent volume for the worker. Reattach the same volume when the worker moves, and use identical bit counts, precision, epoch and epoch timezone. Call `shutdown()` to release ownership. Remote-only clients do not open state files.

The file stores a checksummed upper timestamp before IDs are returned. A replacement instance reports `CLOCK_MOVED_BACKWARDS` until its clock passes the previous upper bound (up to one second ahead under normal clocks). Missing state may only be bootstrapped for an unused worker or after independently verifying the historical upper bound; never restart a reused worker on an empty volume. Damaged or incompatible records reject startup. Use a storage system with exclusive file locking and durable synchronous writes. Keep offline IDs disjoint from the server-managed range.

## Parsing Snowflake IDs

In remote mode, `parseSnowflakeUid(uid)` calls `GET /api/v1/snowflake/parse/{uid}` using the configured credentials and endpoints. All endpoints for the client must use the layout that issued the ID. An unavailable server raises an upstream error. Local Snowflake mode parses in process. To retain offline parsing in a remote client, configure the issuing epoch, time unit and bit layout, then call `parseSnowflakeUidLocally(uid)`.

## Error Handling

When a Rain endpoint returns an error, the SDK throws `UidServerException`, a subtype of `UidGenerateException`. Use these accessors for diagnostics:

```java
try {
    client.getSegmentUid("orders");
} catch (UidServerException ex) {
    int httpStatus = ex.getHttpStatus();
    ErrorCode category = ex.getErrorCode();
    String serverCode = ex.getServerCode();
}
```

Known codes such as BIZ_CODE_NOT_FOUND retain their existing enum. A new server code keeps its original spelling in getServerCode() and maps to UPSTREAM_UNAVAILABLE. A gateway response without a Rain code has a null serverCode and retains its HTTP status.

Other generation failures are converted to `UidGenerateException` or `UidUnavailableException`. Remote server error envelopes are parsed with Jackson, not fastjson.

## Retry behavior

| Outcome | SDK behavior |
| --- | --- |
| A connection is refused or times out before it is established | Try another configured endpoint within the retry budget. |
| 400, 401, 403, 404 or another permanent HTTP error | Return the server error on the first attempt. The endpoint remains eligible. |
| 500, 502, 503, 504 | For a read-only request, apply the client-local endpoint penalty and retry within the budget. For ID generation or segment reservation, return the response immediately. |
| A response times out or the connection is lost after an allocation may have been sent | Return OUTCOME_UNKNOWN. The SDK does not issue a second allocation request. |

The retry budget is at most maxRetries additional attempts. Both the POST generation endpoints and the GET segment-list endpoint allocate IDs. An unknown outcome means the server may already have consumed an ID or reserved a range.
