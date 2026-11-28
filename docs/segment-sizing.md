# Sizing a hot segment business code

A segment reservation advances the database cursor before the service returns the IDs in that range. A larger step reduces trips to the writer. When a replica stops, its unused reserved IDs become permanent gaps. Size each new business code against both its tail-latency objective and its budget for those gaps.

## Local experiment

The experiment creates a disposable database and starts a fresh server for each trial. Each trial registers a fresh business code, then 32 client threads send HTTP/1.1 requests using the same generation token. The comparison uses 10,000 IDs per code. An additional 50,000-ID window checks repeated reservations at step 1,000. Across all 24 trials, the service returned 480,000 valid IDs with no duplicates within any key. The client reads each response, checks HTTP 200 and the SUCCESS envelope, parses the positive ID as a 64-bit integer and verifies uniqueness. Latency spans sending the request through reading its response, and throughput counts confirmed IDs over the entire timed window.

The application and driver run in the same Windows JDK 25 JVM on an Intel i7-11700K (8 cores, 16 logical processors), with a 256–512 MiB heap. The Docker Linux VM reports 16 logical CPUs and 15.6 GiB of memory. The service uses one normal token and one administrator token, 16 cached segments, a 40% refill threshold, 4 prefetch threads, a 3,000 ms wait budget and a Hikari maximum of 20 connections. Each invocation has an untimed 2,500-ID segment warm-up in a separate application context. Each trial also warms its HTTP path with 1,500 Snowflake requests. The timed segment key starts cold. Trial order rotates by round and vendor.

Measured on commit `8289a31c008cdac1a885f06af555f5b918b93955`. The step is the number of IDs per segment. Each row is one stopped replica after exactly 10,000 successful responses.

| Database | Round | Step | Success/s | p99 ms | Reservations | Segments | Reserved IDs | Unused IDs | Rejected IDs |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| MySQL 8.4.13 | 1 | 1 | 441.4 | 376.954 | 1,000 | 10,007 | 10,007 | 7 | 0 |
| MySQL 8.4.13 | 2 | 1 | 523.8 | 272.840 | 1,000 | 10,006 | 10,006 | 6 | 0 |
| MySQL 8.4.13 | 3 | 1 | 658.0 | 104.139 | 1,000 | 10,006 | 10,006 | 6 | 0 |
| MySQL 8.4.13 | 1 | 32 | 7,070.4 | 34.940 | 32 | 326 | 10,432 | 432 | 0 |
| MySQL 8.4.13 | 2 | 32 | 9,549.3 | 24.423 | 32 | 326 | 10,432 | 432 | 0 |
| MySQL 8.4.13 | 3 | 32 | 14,377.2 | 16.040 | 32 | 326 | 10,432 | 432 | 0 |
| MySQL 8.4.13 | 1 | 1,000 | 16,514.1 | 10.645 | 1 | 16 | 16,000 | 6,000 | 0 |
| MySQL 8.4.13 | 2 | 1,000 | 27,759.2 | 8.214 | 1 | 16 | 16,000 | 6,000 | 0 |
| MySQL 8.4.13 | 3 | 1,000 | 40,139.7 | 3.021 | 1 | 16 | 16,000 | 6,000 | 0 |
| PostgreSQL 18.7 | 1 | 1 | 3,839.6 | 32.850 | 999 | 10,008 | 10,008 | 8 | 0 |
| PostgreSQL 18.7 | 2 | 1 | 5,663.9 | 13.753 | 1,000 | 10,006 | 10,006 | 6 | 0 |
| PostgreSQL 18.7 | 3 | 1 | 7,046.4 | 9.772 | 1,000 | 10,006 | 10,006 | 6 | 0 |
| PostgreSQL 18.7 | 1 | 32 | 22,599.9 | 7.577 | 32 | 326 | 10,432 | 432 | 0 |
| PostgreSQL 18.7 | 2 | 32 | 36,508.0 | 3.316 | 32 | 326 | 10,432 | 432 | 0 |
| PostgreSQL 18.7 | 3 | 32 | 28,370.6 | 5.710 | 32 | 326 | 10,432 | 432 | 0 |
| PostgreSQL 18.7 | 1 | 1,000 | 5,765.4 | 21.789 | 1 | 16 | 16,000 | 6,000 | 0 |
| PostgreSQL 18.7 | 2 | 1,000 | 31,863.7 | 4.600 | 1 | 16 | 16,000 | 6,000 | 0 |
| PostgreSQL 18.7 | 3 | 1,000 | 44,772.6 | 3.678 | 1 | 16 | 16,000 | 6,000 | 0 |

### Sustained traffic at step 1,000

The initial reservation alone covers 16,000 IDs. The 10,000-ID runs measure a burst that fits in those ranges. These additional trials used the same concurrency and credentials for 50,000 successes per fresh key. Each crossed at least one refill. Rates and latencies cover the entire 50,000-request window.

| Database | Round | Success/s | p99 ms | Reservations (total / per 10k) | Reserved IDs (total / per 10k) | Unused on stop (total / per 10k) | Rejected IDs |
|---|---:|---:|---:|---:|---:|---:|---:|
| MySQL 8.4.13 | 1 | 14,460.8 | 14.591 | 5 / 1.0 | 56,000 / 11,200.0 | 6,000 / 1,200.0 | 0 |
| MySQL 8.4.13 | 2 | 32,274.9 | 4.443 | 5 / 1.0 | 56,000 / 11,200.0 | 6,000 / 1,200.0 | 0 |
| MySQL 8.4.13 | 3 | 37,687.3 | 3.310 | 5 / 1.0 | 56,000 / 11,200.0 | 6,000 / 1,200.0 | 0 |
| PostgreSQL 18.7 | 1 | 15,615.2 | 17.362 | 5 / 1.0 | 56,000 / 11,200.0 | 6,000 / 1,200.0 | 0 |
| PostgreSQL 18.7 | 2 | 43,369.7 | 3.125 | 5 / 1.0 | 56,000 / 11,200.0 | 6,000 / 1,200.0 | 0 |
| PostgreSQL 18.7 | 3 | 53,555.8 | 2.425 | 5 / 1.0 | 56,000 / 11,200.0 | 6,000 / 1,200.0 | 0 |

### Accounting

- **Reservations** counts completed allocation calls recorded by the service timer. One successful call reserves one batch in the writer. A trial uses a fresh meter registry and only its timed business code requests segments.
- **Reserved IDs** is the persisted exclusive upper bound `max_id` minus the initial cursor of 1, read from the database after the application closes. **Reserved segments** is this amount divided by the step.
- **Unused IDs** is reserved IDs minus all unique successes in that trial. It counts the outstanding range abandoned on controlled shutdown and any IDs lost earlier in the trial. The service's discarded-segment counter independently measures ranges that prefetch could not enqueue. These counts have different units until discarded segments are multiplied by the step.
- Registration, startup, HTTP warm-up, waiting for prefetch to settle and shutdown are outside the timed window. For a 50,000-ID run, divide totals by five to express them per 10,000 successes. Use the unscaled unused count when budgeting a single stop. Production replicas and SDK caches may each retain additional ranges.

## Choosing a registration step

For a new PostgreSQL key with a target p99 below 10 ms at 32 concurrent requests, step 32 is a candidate for a workload-specific trial. It met that target in all three local runs, used 32 reservations per 10,000 successful IDs and left 432 IDs unused when its replica stopped. On MySQL the same step improved throughput and tail latency over step 1, but all three p99 values exceeded 10 ms. Step 1 used about 1,000 writer reservations per 10,000 IDs on either database.

Step 1,000 reduced sustained writer reservations to one per 10,000 IDs. Both databases had a sustained p99 above 10 ms in the first round. The observed shutdown gap was 6,000 IDs per stopped replica. Determine the acceptable gap for the business before adopting either larger step. The initial reservation alone covers 16 × step IDs (512 for step 32 and 16,000 for step 1,000). A stop immediately after reserving can abandon nearly the entire initial batch. Add the independent holdings of other replicas and SDK caches, and repeat the experiment at the expected stop frequency and writer latency.

After the owner has accepted that budget and the candidate meets the latency objective on the intended deployment, an administrator can register a **new** business code with the chosen step. For the PostgreSQL step-32 case the body for `POST /api/v1/segment/rg` is shown below.

```json
{"bizCode": "orders-v2", "step": 32}
```

The v1 registration endpoint inserts a new allocation row. Changing an existing code requires a separate migration that accounts for the durable cursor and every outstanding reservation.

## Repeat

From the repository root, use JDK 25 and start Docker. Prepare the server test classpath with the Maven wrapper. The probe starts only its own MySQL 8.4 or PostgreSQL 18 Testcontainer and connects the service to that database.

```sh
sh mvnw -Dflatten.skip=true -pl rain-uidgenerator-server -am \
  -Dtest=UidControllerResponseTest -Dsurefire.failIfNoSpecifiedTests=false test
CP="$(python3 -c 'import xml.etree.ElementTree as E; print(E.parse("rain-uidgenerator-server/target/surefire-reports/TEST-com.github.mxsm.rain.uid.controller.UidControllerResponseTest.xml").find(".//property[@name=\"java.class.path\"]").get("value"))')"
java -Xms256m -Xmx512m -cp "$CP" scripts/perf/SegmentSizing.java mysql
java -Xms256m -Xmx512m -cp "$CP" scripts/perf/SegmentSizing.java postgresql
java -Xms256m -Xmx512m -cp "$CP" scripts/perf/SegmentSizing.java mysql sustained
java -Xms256m -Xmx512m -cp "$CP" scripts/perf/SegmentSizing.java postgresql sustained
```

On PowerShell, run the same Maven arguments with `.\mvnw.cmd` and obtain the classpath with the built-in XML reader.

```powershell
[xml]$report = Get-Content -Raw rain-uidgenerator-server/target/surefire-reports/TEST-com.github.mxsm.rain.uid.controller.UidControllerResponseTest.xml
$cp = ($report.testsuite.properties.property | Where-Object name -eq 'java.class.path').value
java -Xms256m -Xmx512m -cp $cp scripts/perf/SegmentSizing.java mysql
java -Xms256m -Xmx512m -cp $cp scripts/perf/SegmentSizing.java postgresql
java -Xms256m -Xmx512m -cp $cp scripts/perf/SegmentSizing.java mysql sustained
java -Xms256m -Xmx512m -cp $cp scripts/perf/SegmentSizing.java postgresql sustained
```

Each completed trial prints a CSV line beginning with `SIZING`. Record the runtime versions, writer topology and competing loads along with the results. A failed request, duplicate ID or inconsistent cursor invalidates that trial.
