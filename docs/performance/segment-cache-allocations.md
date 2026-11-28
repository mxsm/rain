# Segment cache hit allocations

The capture that created a panel on demand also allocated an object on some cache hits. On the measured baseline, one single-thread fork allocated about 24 bytes per ID and another allocated about 0.006. The fast path now acquires an existing panel before constructing the supplier. If the panel is missing or has just retired, the existing per-key loader initializes or acquires its replacement.

## Results

| Threads | Before, M IDs/s | After, M IDs/s | Before, B/ID | After, B/ID |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 32.51 | 33.62 | 12.0065 | 0.0062 |
| 8 | 19.56 | 19.65 | 0.3253 | 0.3562 |

The single-thread baseline fork means were **0.0065 and 24.0065 B/ID**. The corresponding candidate means were **0.0062 and 0.0061**. At eight threads normalized allocation rose by 0.031 B/ID on this run. The throughput difference at eight threads was under 0.5%. With two forks per case these measurements do not establish a general throughput gain. [Per-iteration measurements and sampled stacks](segment-cache-allocations.json)

## Allocation evidence

In three additional baseline single-thread forks with simultaneous GC and JFR profiling, two runs measured about 0.089 B/ID and returned no cache-stack allocation samples. The third measured 24.101 B/ID. All 1,701 cache-stack samples in that recording were captures from `AbstractSegmentUidGenerator.getUID`, called by `SegmentUidGeneratorClientImpl.getUIDFromLocalCache`. The sampled weight was about 5.70 GB. The three matched candidate runs measured 0.093–0.097 B/ID and returned no cache-stack allocation samples. JFR weights estimate allocated bytes and include more allocations than the number of sampled events.

At eight threads, 174 of the 175 baseline cache-stack samples were `AbstractQueuedSynchronizer$ExclusiveNode`; 173 lead through `ArrayBlockingQueue.size` from `SegmentPanel.maybeRequestRefill`. The candidate's separate eight-thread recording had 167 cache-stack samples, all at that queue lock. This change targets supplier creation. The concurrent cold-access regression starts 32 SDK callers together and asserts one initial reservation and 32 distinct IDs. Existing eviction and late-refill tests still run against the same entry acquire/release logic.

## Reproduction

The reference commit was `43d4f129f14b52b88fde2d4fcb96ff53df1a30c2`, after bounded panel and alias caches landed. Both variants ran on the same Windows 11 machine (build 26300), Intel Core i7-11700K, 8 cores/16 logical processors, Oracle JDK 25.0.5.0.3 and JMH 1.37. The cached SDK benchmark uses one business key, capacity 64, threshold 30%, and 10,000 IDs per in-memory segment. It exercises asynchronous prefetch and excludes HTTP and database time.

Build each revision in its own checkout, run from the repository root and use distinct output directories. Run the GC matrix before profiling allocation stacks.

```powershell
.\mvnw.cmd "-Dflatten.skip=true" -pl rain-uidgenerator-jmh -am package
$jar = 'rain-uidgenerator-jmh/target/benchmarks.jar'
$cases = 'SegmentClientCachedBenchmark\.segmentCacheThread(1|8)$'
$timing = @('-wi','2','-w','1s','-i','3','-r','2s','-foe','true','-jvmArgs','-Xms256m -Xmx512m')
java -jar $jar $cases @timing -f 2 -prof gc -rf json -rff gc.json
java -jar $jar $cases @timing -f 1 -prof 'jfr:dir=jfr;configName=profile;stackDepth=64'
```

For the three matched single-thread diagnostic runs on each revision, select `SegmentClientCachedBenchmark\.segmentCacheThread1$`, run one fork per fresh output directory and pass both profiler options. Inspect `jdk.ObjectAllocationSample` events with `jfr print --events jdk.ObjectAllocationSample <recording>`. Count a cache sample when its stack contains the benchmark method or its generated measurement stub. The JSON includes the GC fork arrays, weights and the top allocation stacks from the separate and combined profiles.
