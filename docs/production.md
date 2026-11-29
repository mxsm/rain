# Production Deployment

Point all Rain replicas in a deployment at the same MySQL 8 or PostgreSQL 18 writer.

A segment cache miss uses one monotonic wait budget across lock acquisition, segment switching, and waiting for replenishment. The default budget is 3000 ms. An interrupted wait preserves the thread interrupt flag and returns `UID_UNAVAILABLE`.

`RAIN_UID_SEGMENT_MAX_CACHE_ENTRIES` limits resident panels and aliases separately (default 1024 each). Eviction follows insertion order. An active call may finish with its original panel. Unused reservations and late deliveries on a retired panel are discarded. Monitor `rain.uid.segment.cache.*` gauges and database reservation rates when sizing the caches.

## Runtime Model

- Segment mode advances one row per business code. MySQL locks the row and reads the new cursor with `LAST_INSERT_ID()` on the same connection. PostgreSQL returns the cursor and step from one `UPDATE ... RETURNING`. For new hot business codes, measure writer traffic and unused IDs against the restart budget. [Segment sizing experiment](segment-sizing.md)
- Snowflake mode uses a deterministic worker ID. In Kubernetes production deployment, the StatefulSet pod ordinal is the worker ID.
- Service replicas can scale horizontally as long as the replica count is within the configured `machine-id-bits` range.

### Snowflake worker ownership

All server instances in one UID domain must use the same database writer. Each server claims a worker before issuing IDs, including explicit IDs and StatefulSet ordinals. Two servers requesting the same live ID cannot start together. The claim uses a unique process generation, database time and a local monotonic deadline. A server whose renewed lease cannot be confirmed stops issuing before expiry. A fenced process requires a restart. Keep the writer clock disciplined and prevent large forward time steps.

In non-container mode an optional `RAIN_UID_SNOWFLAKE_NODE_KEY` gives an instance a stable mapping independent of its listening address and port. Use a distinct key for each replica that needs a persistent mapping. With no key, the registry assigns a free worker. IPv4, IPv6 and dynamic HTTP ports do not affect selection. A worker allocated this way may change after restart. An explicit machine ID takes precedence over a logical key. The server-managed range defaults to all representable IDs. Set `RAIN_UID_SNOWFLAKE_MANAGED_MIN_ID` and `RAIN_UID_SNOWFLAKE_MANAGED_MAX_ID` consistently across replicas and reserve a disjoint range for offline SDK clients, which cannot participate in the database lease.

V2 reserves all legacy numeric assignments. Before upgrading a shared worker domain, drain earlier binaries that do not check claims. To adopt an existing physical worker mapping set the node key to `legacy:<host_name>:<port>` using the values in `mxsm_snowfalke_node`, or set the explicit historical machine ID. When transferring the service to another writer, stop all owners, preserve `rain_worker` and the legacy mappings, then start the new owners. The lease limits overlapping owners. For a restart on an old worker, establish that its clock has progressed beyond the last timestamp issued by the former process.

### Timestamp windows across worker handoff

V3 stores the domain layout and each worker's inclusive last reserved timestamp in ticks relative to the configured epoch. The first owner binds the precision, resolved epoch and field widths for the writer. Every new owner must advance beyond the previous window; while waiting it returns `CLOCK_MOVED_BACKWARDS`. Window extension is durable before the first ID in it is returned and failure to extend stops issuance beyond that window. Normal generation reserves up to one second at a time.

During the first upgrade, drain all generators that do not persist windows. Their past upper bound cannot be reconstructed; either verify their last issuing time before reusing the worker or select an unused worker. Transfer the registry lock row, worker records and high-water marks together when moving writers. Preserve the domain's resolved epoch/timezone on every replica.

## Required Environment

```bash
SPRING_PROFILES_ACTIVE=prod
RAIN_DATASOURCE_URL=jdbc:mysql://mysql-writer.example:3306/uidgenerator?useUnicode=true&characterEncoding=utf-8&useSSL=true&serverTimezone=UTC
RAIN_DATASOURCE_USERNAME=rain
RAIN_DATASOURCE_PASSWORD=...
RAIN_UID_SECURITY_ENABLED=true
RAIN_UID_TOKENS=...
RAIN_UID_ADMIN_TOKENS=...
RAIN_UID_SNOWFLAKE_CONTAINER=true
```

Useful tuning variables:

```bash
RAIN_DATASOURCE_MAX_POOL_SIZE=20
RAIN_DATASOURCE_MIN_IDLE=4
RAIN_DATASOURCE_CONNECTION_TIMEOUT_MS=3000
RAIN_UID_SEGMENT_CACHE_SIZE=32
RAIN_UID_SEGMENT_THRESHOLD=40
RAIN_UID_SEGMENT_PREFETCH_THREADS=4
RAIN_UID_SEGMENT_WAIT_TIMEOUT_MS=3000
RAIN_UID_SNOWFLAKE_MAX_BACKWARD_MILLIS=1000
```

## Security

Enable token authentication in production:

- `RAIN_UID_TOKENS`: generation/read tokens.
- `RAIN_UID_ADMIN_TOKENS`: admin tokens. Required for `POST /api/v1/segment/rg`.

The container and distribution launcher default to the prod profile. When starting the JAR directly, set `SPRING_PROFILES_ACTIVE=prod`. Production token authentication requires issued values for both roles. Missing values, unresolved placeholders and example tokens stop startup before readiness. Replace the sample Secret with credentials from your secret store before starting pods.

Do not store real secrets in Kubernetes manifests. Use External Secrets, Sealed Secrets, your cloud secret manager, or manually created Kubernetes Secrets.

## Kubernetes

Start from [deploy/kubernetes/rain.yaml](../deploy/kubernetes/rain.yaml).

The manifest includes:

- Namespace
- ConfigMap
- Secret placeholder
- Headless Service for StatefulSet identity
- ClusterIP Service for normal clients
- StatefulSet
- readiness/liveness/startup probes
- PodDisruptionBudget
- HorizontalPodAutoscaler
- NetworkPolicy

Important production adjustments:

- Replace `ghcr.io/mxsm/rain:1.0.1` with your immutable image tag or digest.
- Replace `change-me` secret placeholders.
- Scope NetworkPolicy egress to your writer endpoint and its port (3306 for MySQL or 5432 for PostgreSQL).
- Keep `replicas <= 2^machineIdBits - 1`.
- Use PodAntiAffinity or topology spread constraints if your cluster spans zones.

## Database

Flyway migrations live in:

```text
rain-uidgenerator-server/src/main/resources/db/migration/{mysql,postgresql}
```

The first migration creates:

- `mxsm_allocation`
- `mxsm_snowfalke_node`

For PostgreSQL, use a URL such as `jdbc:postgresql://pg-writer.example:5432/uidgenerator?sslmode=verify-full`. Flyway needs permission to create tables and an ICU collation in the target schema. Business keys ignore case, accents, and trailing ASCII spaces. When importing Unicode keys from MySQL, check their uniqueness under PostgreSQL's ICU collation. Its Unicode weights can differ from `utf8mb4_general_ci`.

MySQL databases with a recorded Flyway V1 upgrade in place. For databases initialized manually with the legacy bootstrap script, verify both table definitions against MySQL V1. On the first startup set `SPRING_FLYWAY_BASELINE_ON_MIGRATE=true` and `SPRING_FLYWAY_BASELINE_VERSION=0` so Flyway records the existing idempotent V1. Remove the overrides after startup. [MySQL bootstrap script](../scripts/mxsm-uidgenerator.sql)

For a MySQL-to-PostgreSQL cutover, stop allocation on the old writer and drain the old replicas. Copy each business code, step and stored `max_id` (the exclusive upper bound of all reserved segments, including client caches). Copy the Snowflake node IDs and advance both identity sequences past the imported IDs before starting Rain against PostgreSQL. After issuing new ranges, a rollback must carry the latest cursors back to the old writer.

## API Compatibility

UID generation should use POST:

- `POST /api/v1/segment/uid/{bizCode}`
- `POST /api/v1/snowflake/uid`

Legacy GET endpoints remain available for compatibility but are deprecated. All `/api/v1/**` responses include `Cache-Control: no-store`.

## Observability

Open `/monitor/index.html` on a Rain instance to view its server-side segment and Snowflake generation counters. When authentication is enabled, enter a generation/read token from `RAIN_UID_TOKENS`. The page keeps the token in memory until you reload or close it.

Select **生成器详情** or open `/monitor/index.html#generators` for cache occupancy and evictions, segment allocation failures, and the Snowflake worker ID and clock rollback count. The monitor opens in dark mode by default. Use the theme button to save a light or dark preference in the browser.

The monitor samples every five seconds by default. The throughput chart starts when the tab opens and needs two samples from the same process to calculate IDs per second. For a stable view in Kubernetes, connect to one pod directly. For fleet-wide trends or history across restarts, scrape each replica's Prometheus endpoint.

Actuator endpoints:

- `/actuator/health/liveness`
- `/actuator/health/readiness`
- `/actuator/prometheus`

Custom metrics:

- `rain_uid_segment_generated_total`
- `rain_uid_snowflake_generated_total`
- `rain_uid_segment_allocation_duration`
- `rain_uid_segment_allocation_failed_total`
- `rain_uid_segment_discarded_total`
- `rain_uid_snowflake_clock_rollback_total`
- `rain_uid_snowflake_worker_id`

Recommended alerts:

- Readiness failures > 0 for more than 2 minutes.
- Segment allocation failures > 0.
- Segment discarded count > 0.
- Clock rollback count > 0.
- Database connection pool saturation.
- HTTP 5xx rate above baseline.

## Rollout And Rollback

Use rolling deployment for normal backward-compatible releases. For risky changes, use canary traffic through your ingress/service mesh.

Rollback checklist:

- Previous image tag/digest is available.
- Flyway migration is backward-compatible.
- The configured database writer is healthy.
- Prometheus and logs are available during rollout.

## Verification

```bash
java -version
./mvnw -q -Dflatten.skip=true clean verify
./mvnw -q -Dflatten.skip=true -DskipTests -Prelease-rain-server install
docker build -t rain-uidgenerator:ci .
# Use a disposable test cluster with a rain namespace, as in the Kubernetes CI job.
python3 scripts/ci/validate-kubernetes.py
```

Testcontainers runs the MySQL 8.4 and PostgreSQL 18 integration suites when Docker is available.

## Release event policy

| Event | Maven, container and manifest verification | Package and Central jobs |
| --- | --- | --- |
| Repository or fork pull request into main | Run with read-only contents access | Skipped |
| Push to main | Run with read-only contents access | Skipped |
| Push of an unprotected v* tag | Run | Skipped |
| Push of a protected v* tag | Run | Eligible after both verification jobs pass |

Configure a GitHub tag ruleset for `v*` that restricts creation, update and deletion to the release maintainers. Protect the `release` environment with reviewers and a deployment tag rule for `v*`. Store publishing credentials in that environment. Only the GitHub Packages job requests `packages: write`. The Central job uses separate publishing credentials.

### Maven Central staging

Generate a signed release candidate with the reactor wrapper. The release-central profile defaults to local bundling. Use a dedicated GnuPG home and test key for rehearsals.

```sh
sh mvnw --batch-mode -Prelease-central -DskipTests -Dcentral.skipUpload=true clean deploy
```

Inspect target/central-publishing/central-bundle.zip. Verify every component POM, each main JAR, sources and Javadoc JARs, their detached signatures and checksums. The root and distribution modules have POM packaging. With the trusted release public key in your keyring, run `python scripts/ci/verify-central-bundle.py target/central-publishing/central-bundle.zip <version>`. Local verification requires no Portal credentials.

The protected tag workflow sets central.skipUpload=false. It uses the release environment's CENTRAL_USERNAME and CENTRAL_TOKEN (the generated Portal user-token pair) and GPG_PRIVATE_KEY (ASCII-armored private key) and GPG_PASSPHRASE. The build supplies the key directly to the Maven GPG plugin’s in-memory signer. Release maintainers rotate Portal user tokens and signing material in that environment. The Portal stage waits for VALIDATED with autoPublish disabled. A release maintainer makes the separate publication decision in Central Portal. [Portal Maven plugin](https://central.sonatype.org/publish/publish-portal-maven/)
