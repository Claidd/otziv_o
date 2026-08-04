package com.hunt.otziv.worker_performance.service;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import com.hunt.otziv.worker_performance.service.StaffDailyProgressService.WorkerProgressSubject;
import com.hunt.otziv.worker_performance.service.WorkerDailyProgressProjectionStore.Coverage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.zone.ZoneRulesException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class WorkerDailyProgressProjectionScheduler {

    private static final String LEASE_NAME = "worker-progress-current-day";

    private final WorkerDailyProgressProjectionStore store;
    private final StaffDailyProgressService progressService;
    private final SchedulerLeaseService leaseService;
    private final Clock clock;
    private final Timer durationTimer;
    private final Counter failureCounter;
    private final AtomicLong activeWorkers = new AtomicLong(-1L);
    private final AtomicLong missingWorkers = new AtomicLong(-1L);
    private final AtomicLong staleWorkers = new AtomicLong(-1L);
    private final AtomicLong maxLagSeconds = new AtomicLong(-1L);
    private final AtomicLong lastSuccessEpochSecond = new AtomicLong(-1L);

    @Value("${worker.progress.projection.enabled:true}")
    private boolean enabled = true;

    @Value("${worker.progress.projection.zone:Asia/Irkutsk}")
    private String configuredZone = "Asia/Irkutsk";

    @Value("${worker.progress.projection.batch-size:25}")
    private int configuredBatchSize = 25;

    @Value("${worker.progress.projection.max-batches-per-run:4}")
    private int configuredMaxBatches = 4;

    @Value("${worker.progress.projection.max-run-time:PT25S}")
    private Duration configuredMaxRunTime = Duration.ofSeconds(25);

    @Value("${worker.progress.projection.stale-after:PT2M}")
    private Duration configuredStaleAfter = Duration.ofMinutes(2);

    @Value("${worker.progress.projection.lease-duration:PT2M}")
    private Duration configuredLeaseDuration = Duration.ofMinutes(2);

    @Value("${worker.progress.projection.readiness-max-age:PT3M}")
    private Duration configuredReadinessMaxAge = Duration.ofMinutes(3);

    @Autowired
    public WorkerDailyProgressProjectionScheduler(
            WorkerDailyProgressProjectionStore store,
            StaffDailyProgressService progressService,
            SchedulerLeaseService leaseService,
            MeterRegistry meterRegistry
    ) {
        this(store, progressService, leaseService, meterRegistry, Clock.systemUTC());
    }

    WorkerDailyProgressProjectionScheduler(
            WorkerDailyProgressProjectionStore store,
            StaffDailyProgressService progressService,
            SchedulerLeaseService leaseService,
            MeterRegistry meterRegistry,
            Clock clock
    ) {
        this.store = store;
        this.progressService = progressService;
        this.leaseService = leaseService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.durationTimer = meterRegistry.timer("otziv.worker_progress.snapshot.duration");
        this.failureCounter = meterRegistry.counter("otziv.worker_progress.snapshot.failures");
        Gauge.builder("otziv.worker_progress.snapshot.missing_current", missingWorkers, AtomicLong::get)
                .register(meterRegistry);
        Gauge.builder("otziv.worker_progress.snapshot.stale_current", staleWorkers, AtomicLong::get)
                .register(meterRegistry);
        Gauge.builder("otziv.worker_progress.snapshot.max_lag_seconds", maxLagSeconds, AtomicLong::get)
                .register(meterRegistry);
        Gauge.builder("otziv.worker_progress.snapshot.coverage_ratio", this, scheduler -> scheduler.coverageRatio())
                .register(meterRegistry);
        Gauge.builder("otziv.worker_progress.snapshot.last_success_age_seconds", this,
                        scheduler -> scheduler.lastSuccessAgeSeconds())
                .register(meterRegistry);
        Gauge.builder("otziv.worker_progress.snapshot.ready", this, scheduler -> scheduler.ready())
                .register(meterRegistry);
    }

    @Scheduled(
            fixedDelayString = "${worker.progress.projection.fixed-delay:PT1M}",
            initialDelayString = "${worker.progress.projection.initial-delay:PT5S}"
    )
    public void projectCurrentDay() {
        if (!enabled) {
            coverageUnavailable();
            return;
        }
        LocalDate today;
        Duration staleAfter = boundedStaleAfter();
        try {
            today = currentProgressDate();
            // Every replica publishes shared database health. Lease ownership
            // limits mutation only; it must not make non-owner metrics stale.
            refreshCoverage(today, staleAfter);
        } catch (RuntimeException failure) {
            coverageUnavailable();
            failureCounter.increment();
            log.warn(
                    "Worker daily progress projection health check failed; failureType={}",
                    failure.getClass().getSimpleName()
            );
            return;
        }
        Optional<Lease> acquired = leaseService.tryAcquire(LEASE_NAME, boundedLeaseDuration());
        if (acquired.isEmpty()) {
            return;
        }
        long started = System.nanoTime();
        try {
            int batchSize = Math.max(1, Math.min(100, configuredBatchSize));
            int maxBatches = Math.max(1, Math.min(8, configuredMaxBatches));
            int maxCandidates = Math.min(400, batchSize * maxBatches);
            List<WorkerProgressSubject> candidates = store.findCurrentCandidates(
                    today,
                    maxCandidates,
                    staleAfter
            );
            long deadline = started + boundedMaxRunTime().toNanos();
            for (int offset = 0; offset < candidates.size(); offset += batchSize) {
                if (System.nanoTime() >= deadline) {
                    break;
                }
                int end = Math.min(candidates.size(), offset + batchSize);
                List<WorkerProgressSubject> batch = candidates.subList(offset, end);
                materializeWithIsolation(
                        batch,
                        today,
                        deadline,
                        new AtomicInteger(Math.min(16, Math.max(3, batch.size() * 2 - 1)))
                );
            }
            refreshCoverage(today, staleAfter);
        } catch (RuntimeException failure) {
            coverageUnavailable();
            failureCounter.increment();
            log.warn(
                    "Worker daily progress projection failed; failureType={}",
                    failure.getClass().getSimpleName()
            );
        } finally {
            durationTimer.record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
            leaseService.release(acquired.get());
        }
    }

    private void materializeWithIsolation(
            List<WorkerProgressSubject> batch,
            LocalDate date,
            long deadline,
            AtomicInteger remainingAttempts
    ) {
        if (batch == null
                || batch.isEmpty()
                || System.nanoTime() >= deadline
                || remainingAttempts.getAndDecrement() <= 0) {
            return;
        }
        try {
            progressService.materializeDailySnapshots(batch, date);
        } catch (RuntimeException failure) {
            if (batch.size() == 1
                    || isSystemicFailure(failure)
                    || System.nanoTime() >= deadline
                    || remainingAttempts.get() <= 0) {
                failureCounter.increment();
                // Do not put worker identifiers or names into logs/metric tags.
                log.warn(
                        "One worker daily progress snapshot could not be projected; failureType={}",
                        failure.getClass().getSimpleName()
                );
                return;
            }
            int middle = batch.size() / 2;
            materializeWithIsolation(batch.subList(0, middle), date, deadline, remainingAttempts);
            materializeWithIsolation(batch.subList(middle, batch.size()), date, deadline, remainingAttempts);
        }
    }

    private boolean isSystemicFailure(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof DataAccessResourceFailureException
                    || current instanceof QueryTimeoutException
                    || current instanceof CannotAcquireLockException
                    || current instanceof PessimisticLockingFailureException
                    || current instanceof org.springframework.transaction.TransactionSystemException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    LocalDate currentProgressDate() {
        return LocalDate.ofInstant(clock.instant(), progressZone());
    }

    private ZoneId progressZone() {
        try {
            return ZoneId.of(configuredZone == null ? "Asia/Irkutsk" : configuredZone.trim());
        } catch (ZoneRulesException | IllegalArgumentException invalid) {
            throw new IllegalStateException("Invalid worker progress projection zone", invalid);
        }
    }

    private void updateCoverage(Coverage coverage) {
        activeWorkers.set(Math.max(0, coverage.activeWorkers()));
        missingWorkers.set(Math.max(0, coverage.missingWorkers()));
        staleWorkers.set(Math.max(0, coverage.staleWorkers()));
        long lagSeconds = Math.max(0, coverage.maxLagSeconds());
        maxLagSeconds.set(lagSeconds);
        // The shared row timestamps, rather than local lease ownership, define
        // projection freshness on every replica.
        lastSuccessEpochSecond.set(clock.instant().getEpochSecond() - lagSeconds);
    }

    private void refreshCoverage(LocalDate date, Duration staleAfter) {
        Coverage coverage = store.currentCoverage(date, staleAfter);
        if (coverage == null) {
            throw new IllegalStateException("Worker progress coverage is unavailable");
        }
        updateCoverage(coverage);
    }

    private void coverageUnavailable() {
        activeWorkers.set(-1L);
        missingWorkers.set(-1L);
        staleWorkers.set(-1L);
        maxLagSeconds.set(-1L);
        lastSuccessEpochSecond.set(-1L);
    }

    private double coverageRatio() {
        long active = activeWorkers.get();
        if (active < 0 || missingWorkers.get() < 0 || staleWorkers.get() < 0) {
            return -1.0d;
        }
        if (active <= 0) {
            return 1.0d;
        }
        long unavailable = Math.min(active, missingWorkers.get() + staleWorkers.get());
        return (double) (active - unavailable) / active;
    }

    private double lastSuccessAgeSeconds() {
        long success = lastSuccessEpochSecond.get();
        return success < 0 ? -1.0d : Math.max(0L, clock.instant().getEpochSecond() - success);
    }

    private double ready() {
        double age = lastSuccessAgeSeconds();
        return activeWorkers.get() >= 0
                && missingWorkers.get() == 0
                && staleWorkers.get() == 0
                && maxLagSeconds.get() >= 0
                && age >= 0
                && age <= boundedReadinessMaxAge().toSeconds()
                ? 1.0d
                : 0.0d;
    }

    private Duration boundedStaleAfter() {
        return bounded(configuredStaleAfter, Duration.ofMinutes(2), Duration.ofSeconds(30), Duration.ofMinutes(30));
    }

    private Duration boundedMaxRunTime() {
        return bounded(configuredMaxRunTime, Duration.ofSeconds(25), Duration.ofSeconds(5), Duration.ofSeconds(50));
    }

    private Duration boundedLeaseDuration() {
        return bounded(configuredLeaseDuration, Duration.ofMinutes(2), Duration.ofMinutes(1), Duration.ofMinutes(10));
    }

    private Duration boundedReadinessMaxAge() {
        return bounded(configuredReadinessMaxAge, Duration.ofMinutes(3), Duration.ofMinutes(1), Duration.ofMinutes(30));
    }

    private static Duration bounded(Duration value, Duration fallback, Duration minimum, Duration maximum) {
        Duration safe = value == null || value.isNegative() || value.isZero() ? fallback : value;
        if (safe.compareTo(minimum) < 0) {
            return minimum;
        }
        return safe.compareTo(maximum) > 0 ? maximum : safe;
    }
}
