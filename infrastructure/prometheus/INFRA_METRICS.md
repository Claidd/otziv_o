# Internal infrastructure metrics

The `infra-metrics` Compose profile adds node-exporter, cAdvisor and
mysqld-exporter. None of them publishes a host port; Prometheus reaches them
only over `internal_net`.

cAdvisor deliberately has neither the Docker socket, Docker data, host root,
`/dev/kmsg`, `/dev/disk`, nor all of `/sys`. It receives only the read-only
cgroup hierarchy, runs as UID/GID 65534 with no capabilities, disables
container labels and omits disk/network/process metrics. A `:ro` Docker socket
still grants control API access. This deployment accepts raw cgroup series with
fewer Docker-specific identities instead of that risk.

node-exporter also does not receive the host root or the complete host `/proc`
and `/sys`. It receives only the individual read-only files needed for CPU,
load, memory and VM/swap collectors plus the CPU topology directory. Filesystem
capacity metrics are intentionally unavailable. Verify `node_memory_*`,
`node_vmstat_*` and raw `container_memory_*`/`container_cpu_*` series on the
target host before enabling the profile; do not widen mounts as a workaround.

## MySQL credentials

Do not reuse the application or root account and do not put a password in
Compose environment variables or command-line arguments. Create a dedicated
account with at most three connections and only the privileges needed by the
enabled, non-statement collectors:

```sql
CREATE USER 'otziv_exporter'@'%' IDENTIFIED BY '<random-secret>'
  WITH MAX_USER_CONNECTIONS 3;
GRANT PROCESS, REPLICATION CLIENT ON *.* TO 'otziv_exporter'@'%';
GRANT SELECT ON performance_schema.* TO 'otziv_exporter'@'%';
```

The process-list, statement-digest and `mysql.user` collectors are explicitly
disabled. This prevents SQL text, bind values and account data from becoming
Prometheus labels or samples. If MySQL rejects an unused grant on a future
version, remove that grant instead of widening it to the business schema.

Copy `mysqld-exporter.cnf.example` to the ignored runtime path
`data/monitoring/mysqld-exporter.cnf` and replace the placeholder. The exporter
runs as the dedicated numeric UID/GID 65532, so an operator-owned mode-0600 file is not readable in
the container. On Linux install the final file as `root:65532`, mode 0440. Group
65532 is the exporter's dedicated numeric group, deliberately separate from the
shared `nobody`/`nogroup` identity:

```text
sudo install -o root -g 65532 -m 0440 /secure/staging/mysqld-exporter.cnf \
  data/monitoring/mysqld-exporter.cnf
sudo pwsh infrastructure/scripts/security/check-infra-metrics-preflight.ps1 \
  -CredentialFile data/monitoring/mysqld-exporter.cnf
```

The preflight rejects symlinks, unsafe permissions/ownership, missing fields
and the example placeholder without printing credentials. An alternative
absolute path can be selected with `MYSQLD_EXPORTER_CNF_FILE`; pass that same
path to the preflight.

Start the profile only after the account and secret file exist:

```text
docker compose -f docker-compose.yaml --env-file .env.prod --profile infra-metrics up -d node-exporter cadvisor mysql-exporter
```

Prometheus will show these three jobs as down until the opt-in profile is
started. No production database or VPS state is changed by the repository
configuration itself.

After startup, require all three `up` series to equal 1 and confirm the panels
in the provisioned `Otziv: infrastructure and SLO gates` dashboard before
relying on alerts. The raw-cgroup panel may show cgroup IDs instead of Compose
service names; this is the intentional consequence of withholding Docker
metadata.

## Worker progress snapshot rollout gate

The current-day worker progress projector publishes bounded, identifier-free
health metrics. Do not make snapshot-backed reads the only production path
until all of the following have held continuously for at least ten minutes:

```promql
otziv_worker_progress_snapshot_ready == 1
otziv_worker_progress_snapshot_missing_current == 0
otziv_worker_progress_snapshot_stale_current == 0
otziv_worker_progress_snapshot_last_success_age_seconds <= 180
```

Metric absence is a failed gate, not evidence of zero lag. The
`OtzivWorkerProgressProjectionNotReady` alert encodes that fail-closed rule.
During rollout, keep `WORKER_PROGRESS_SNAPSHOT_READ_ENABLED=false` until this
gate is satisfied, then enable it only for a controlled canary. Keep the
compatibility fallback available, compare returned
counts with the legacy path, and roll back the read switch if coverage drops or
the projector failure counter increases. These metrics contain counts and
timings only; worker identifiers must never be added as labels.

## Manager-control fast-path rollout gate

Manager-control has three independent server-side switches. All are stored as
application settings and must remain default-off after deployment:

```text
manager-control.summary-cache.enabled=false
manager-control.read-model.enabled=false
manager-control.async-refresh.enabled=false
```

The mobile background-refresh build control
`OTZIV_MANAGER_CONTROL_BACKGROUND_REFRESH` must also remain `false` until the
server-side queue canary has passed. Changing any control requires the normal
audited application-setting or release process; do not bypass it with an ad-hoc
database edit.

The Prometheus series below are deliberately identifier-free. They contain only
counts, ages and the bounded `outcome` values defined in code. Never add manager,
user, refresh-job, URI or business-data labels to these series, dashboard
legends or alert annotations.

| Gate | Prometheus series | Pass condition |
| --- | --- | --- |
| Summary-cache reuse | `otziv_manager_control_summary_cache_requests_total{outcome=~"hit|miss"}` | At least 100 enabled-cache requests in 15 minutes and hit share at or above 50% |
| Read-model coverage | `otziv_manager_control_read_model_requests_total{outcome=~"hit|partial_fallback|live_fallback"}` | At least 100 total requests in 15 minutes and partial plus live fallback share no greater than 10% |
| Read-model publication | `otziv_manager_control_read_model_cas_rejected_total`, `otziv_manager_control_read_model_write_failed_total` | Both increases remain exactly zero |
| Queue readiness | `otziv_manager_control_refresh_ready` | Series is present and equals `1` after the queue is exercised |
| Queue health | `otziv_manager_control_refresh_pending`, `otziv_manager_control_refresh_in_progress`, `otziv_manager_control_refresh_oldest_active_age_seconds` | Values are non-negative and oldest active work remains at or below 900 seconds |
| Refresh completion | `otziv_manager_control_refresh_last_success_age_seconds` | Becomes non-negative after the canary and remains bounded by the expected refresh interval |
| Refresh safety | `otziv_manager_control_refresh_jobs_total{outcome=~"lease_lost|failed|executor_rejected"}` | Every increase remains exactly zero |

The fallback-share alert uses this sample gate:

```promql
(
  sum(increase(otziv_manager_control_read_model_requests_total{outcome=~"partial_fallback|live_fallback"}[15m]))
  /
  clamp_min(sum(increase(otziv_manager_control_read_model_requests_total{outcome=~"hit|partial_fallback|live_fallback"}[15m])), 1)
) <= 0.10
and
sum(increase(otziv_manager_control_read_model_requests_total{outcome=~"hit|partial_fallback|live_fallback"}[15m])) >= 100
```

Metric absence is a failed manager-control gate. A `ready` value of `0` before
the first successful refresh is expected and fail-closed: queue readiness cannot
become `1` while `last_success_age_seconds` is negative. Because async refresh is
intentionally disabled before its canary,
`OtzivManagerControlRefreshQueueNotReady` gates the not-ready value on an
observed `submitted` or `coalesced` job. The separate oldest-active alert
continues to catch stuck work after the submission window.

`OtzivHttp5xxRateHigh` blocks rollout when more than 1% of at least 100
non-actuator requests in 15 minutes return 5xx. Fewer than 100 requests is an
insufficient sample, not a passing gate; during a low-volume canary require the
absolute 5xx increase to remain zero and extend observation until the minimum
sample is reached.

Roll out in this order, advancing only while the existing HTTP latency/error
gates and every manager-control safety counter remain healthy:

1. Deploy with all three server settings and the client background-refresh control
   disabled. Confirm every metric family is present; `No data` is not zero.
2. Enable only `manager-control.summary-cache.enabled` for a controlled low-risk
   canary window. Compare responses with uncached live reads and require at least
   100 requests, hit share at or above 50%, no READ P95 regression, and an HTTP
   5xx share at or below 1% continuously for 15 minutes. Disable the cache if it
   does not provide reuse or changes response freshness beyond its bounded TTL.
3. Keep the summary-cache stage stable, then enable only
   `manager-control.read-model.enabled` for a controlled low-risk
   canary window. Keep live fallback available. Require at least 100 requests,
   fallback share at or below 10%, and zero CAS/write failures continuously for
   15 minutes before expanding exposure.
4. Keep the read-model stage stable, then enable
   `manager-control.async-refresh.enabled` while the client background-refresh
   control is still disabled. Exercise one normal refresh through the API and
   require `ready == 1`, non-negative queue gauges, oldest active age at or
   below 900 seconds, a recorded success, and zero lease/execution failures.
5. Only after those gates hold, enable the client background-refresh control
   for a controlled release. Re-check the same gates and the synchronous API
   fallback before broader rollout.

If any gate fails, first disable `manager-control.async-refresh.enabled` (and
keep the client background-refresh control disabled). The synchronous endpoint
remains the compatibility fallback. Do not delete, rewrite or force-complete
refresh jobs; retain them for fenced recovery and diagnosis. If read results or
publication safety are suspect, then disable
`manager-control.read-model.enabled` so reads return to the live path. Finally,
disable `manager-control.summary-cache.enabled` if cached live summaries are
suspect or the hit-share/HTTP gates fail. Capture only aggregate metrics and
sanitized error classes during investigation. Resume from the beginning of the
failed stage after the cause is fixed and all alerts have cleared.

## Common-billing duplicate reconciliation

`otziv_common_billing_duplicate_reconciliation_quarantined` must be `0`.
Transient database failures receive bounded retry backoff and do not enter
quarantine. Five consecutive deterministic failures defer that account for 24
hours, after which it is retried automatically; bookkeeping failures cannot
roll back an already committed normalization.

Before manually releasing a deferred resource, inspect the sanitized error
code and repair the underlying invariant. In an approved maintenance session,
release exactly one account without selecting or exporting business payloads:

```sql
UPDATE common_billing_reconciliation_failures
SET failure_count = 0,
    last_error_code = 'OPERATOR_RELEASE',
    retry_after = CURRENT_TIMESTAMP(6),
    quarantined_at = NULL
WHERE resource_type = 'duplicate_account'
  AND resource_id = ?;
```

Record the resource ID and reason in the maintenance audit. Never expose it as
a Prometheus label or place SQL payloads/exceptions into `last_error_code`.
