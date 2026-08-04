# MySQL buffer-pool rollout

Production sizing on 2026-08-04 showed a 7.8 GiB host, a 4 GiB MySQL cgroup
limit, roughly 952 MiB mysqld RSS, a roughly 1.02 GiB database, and only a
128 MiB InnoDB buffer pool. The reviewed candidate ceiling is 1536 MiB; it is
not a durable setting until the validation and promotion steps below are both
complete. Do not change `innodb_flush_log_at_trx_commit`, `sync_binlog`, redo
sizing or `max_connections` as part of this rollout.

## Online validation before any durable promotion

Use an authenticated administrative SQL session that does not expose a
password in process arguments or shell history. Change only
`innodb_buffer_pool_size`, in this order:

1. 512 MiB (`536870912` bytes), then observe for at least 30 minutes.
2. 1 GiB (`1073741824` bytes), then observe through at least one representative
   peak period.
3. 1536 MiB (`1610612736` bytes), then observe for at least 24 hours.

At each stage run `SET GLOBAL innodb_buffer_pool_size = <bytes>;` and verify the
actual rounded value with `SELECT @@GLOBAL.innodb_buffer_pool_size;`. Record the
baseline and stage timestamps. Do not combine a stage with a deploy, schema
migration, backup/restore drill, or another capacity change.

Watch both host and MySQL-cgroup memory, working-set/RSS, OOM events, host
`MemAvailable`, swap-in/swap-out, database error rate, lock waits, and READ
latency P50/P95/P99 with an adequate sample count. Also confirm that buffer-pool
reads fall without a new eviction or checkpoint stall pattern.

## Rollback

Immediately return to the previous proven stage with the same `SET GLOBAL`
statement if any of these occurs:

- MySQL cgroup memory stays above 80% of its 4 GiB limit for 10 minutes, an OOM
  event occurs, or host `MemAvailable` stays below 1 GiB;
- sustained swap-in/swap-out begins;
- sampled READ P95 or P99 regresses by more than 20% from the comparable
  baseline, or database errors/lock waits materially increase.

After rollback, observe until memory and latency return to baseline and record
the evidence before retrying. A container restart returns to MySQL's existing
or default startup configuration, so do not restart MySQL mid-validation. The
normal production and prod-like Compose files intentionally contain no
buffer-pool override.

## Controlled restart validation (not durable)

Only after the 1536 MiB online stage passes may the operator verify the tested
value across one controlled restart. Use the explicit overlay
`infrastructure/mysql/compose.buffer-pool-maintenance.yaml` and set
`MYSQL_INNODB_BUFFER_POOL_SIZE=1536M` in the protected process or env file only
for that separately approved maintenance operation:

```text
docker compose -f docker-compose.yaml \
  -f infrastructure/mysql/compose.buffer-pool-maintenance.yaml \
  --env-file .env.prod config
```

Review the rendered MySQL command and confirm the value before any recreation.
After the separate maintenance approval, a verified backup and a recorded
rollback point, apply that same two-file Compose command with
`up -d --no-deps mysql`; do not add the overlay to a general stack rollout.
The overlay has no default and is deliberately absent from deployment scripts,
self-heal units and normal Compose commands.

This overlay invocation is **not persistence**. Compose hashes the complete
file set: a later ordinary `docker compose -f docker-compose.yaml ... up mysql`
does not include the override, sees a different service configuration and may
recreate MySQL with its image/default buffer pool. Freeze ordinary deployments
and lifecycle automation for this bounded restart-validation window. If MySQL
must be recreated during the window, every command touching it must use the
same two Compose files and protected explicit value; otherwise stop the trial
and return to the last proven startup configuration. Do not rely on an exported
shell variable surviving a new session.

Verify `@@GLOBAL.innodb_buffer_pool_size`, health checks, memory headroom, swap
and latency after restart and through another representative peak. Then either
roll back/remove the trial or proceed to the durable promotion below.

## Durable promotion requires a separate repository review

After both the online stages and controlled-restart observation pass, open a
separate reviewed change that adds the exact tested value to the normal
production Compose model used by every deploy, restart, rollback and self-heal
command. Attach the recorded memory/latency/OOM evidence and an explicit
rollback value. Add a prod-like value only after validating that environment's
own memory limit; do not assume the production size fits a developer host.

That follow-up change must update the infrastructure contract which currently
forbids a premature normal-Compose override, review rendered `compose config`,
run the prod-like smoke, and receive a new maintenance approval before it is
deployed. Once promoted, ordinary lifecycle commands retain the value because
it is part of their normal Compose model; the temporary overlay is no longer
used. This repository change intentionally stops before that promotion and
must never apply the candidate to a live server.
