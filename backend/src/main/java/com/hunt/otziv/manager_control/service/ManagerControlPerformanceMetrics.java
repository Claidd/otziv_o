package com.hunt.otziv.manager_control.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** Identifier-free rollout signals for the manager-control fast paths. */
@Component
public class ManagerControlPerformanceMetrics {

    private final Counter readModelHit;
    private final Counter readModelPartialFallback;
    private final Counter readModelLiveFallback;
    private final Counter readModelCasRejected;
    private final Counter readModelWriteFailed;
    private final Counter summaryCacheHit;
    private final Counter summaryCacheMiss;
    private final Counter refreshSubmitted;
    private final Counter refreshCoalesced;
    private final Counter refreshSucceeded;
    private final Counter refreshFailed;
    private final Counter refreshLeaseLost;
    private final Counter refreshQueueRejected;
    private final AtomicLong pendingJobs = new AtomicLong(-1L);
    private final AtomicLong inProgressJobs = new AtomicLong(-1L);
    private final AtomicLong oldestActiveAgeSeconds = new AtomicLong(-1L);
    private final AtomicLong lastSuccessAgeSeconds = new AtomicLong(-1L);
    private final AtomicLong queueReady = new AtomicLong(0L);

    public ManagerControlPerformanceMetrics(MeterRegistry registry) {
        readModelHit = counter(registry, "otziv.manager_control.read_model.requests", "hit");
        readModelPartialFallback = counter(registry, "otziv.manager_control.read_model.requests", "partial_fallback");
        readModelLiveFallback = counter(registry, "otziv.manager_control.read_model.requests", "live_fallback");
        readModelCasRejected = registry.counter("otziv.manager_control.read_model.cas_rejected");
        readModelWriteFailed = registry.counter("otziv.manager_control.read_model.write_failed");
        summaryCacheHit = counter(registry, "otziv.manager_control.summary_cache.requests", "hit");
        summaryCacheMiss = counter(registry, "otziv.manager_control.summary_cache.requests", "miss");
        refreshSubmitted = counter(registry, "otziv.manager_control.refresh.jobs", "submitted");
        refreshCoalesced = counter(registry, "otziv.manager_control.refresh.jobs", "coalesced");
        refreshSucceeded = counter(registry, "otziv.manager_control.refresh.jobs", "succeeded");
        refreshFailed = counter(registry, "otziv.manager_control.refresh.jobs", "failed");
        refreshLeaseLost = counter(registry, "otziv.manager_control.refresh.jobs", "lease_lost");
        refreshQueueRejected = counter(registry, "otziv.manager_control.refresh.jobs", "executor_rejected");
        gauge(registry, "otziv.manager_control.refresh.pending", pendingJobs);
        gauge(registry, "otziv.manager_control.refresh.in_progress", inProgressJobs);
        gauge(registry, "otziv.manager_control.refresh.oldest_active_age_seconds", oldestActiveAgeSeconds);
        gauge(registry, "otziv.manager_control.refresh.last_success_age_seconds", lastSuccessAgeSeconds);
        gauge(registry, "otziv.manager_control.refresh.ready", queueReady);
    }

    public void readModelHit() { readModelHit.increment(); }
    public void readModelPartialFallback() { readModelPartialFallback.increment(); }
    public void readModelLiveFallback() { readModelLiveFallback.increment(); }
    public void readModelCasRejected(long count) { increment(readModelCasRejected, count); }
    public void readModelWriteFailed() { readModelWriteFailed.increment(); }
    public void summaryCacheHit() { summaryCacheHit.increment(); }
    public void summaryCacheMiss() { summaryCacheMiss.increment(); }
    public void refreshSubmitted(boolean newlyCreated) {
        (newlyCreated ? refreshSubmitted : refreshCoalesced).increment();
    }
    public void refreshSucceeded() { refreshSucceeded.increment(); }
    public void refreshFailed() { refreshFailed.increment(); }
    public void refreshLeaseLost() { refreshLeaseLost.increment(); }
    public void refreshQueueRejected() { refreshQueueRejected.increment(); }

    public void updateQueueHealth(ManagerControlRefreshJobStore.QueueHealth health) {
        if (health == null) {
            queueUnavailable();
            return;
        }
        pendingJobs.set(Math.max(0L, health.pending()));
        inProgressJobs.set(Math.max(0L, health.inProgress()));
        oldestActiveAgeSeconds.set(Math.max(0L, health.oldestActiveAgeSeconds()));
        lastSuccessAgeSeconds.set(health.lastSuccessAgeSeconds());
        boolean healthy = health.pending() >= 0L
                && health.inProgress() >= 0L
                && health.oldestActiveAgeSeconds() >= 0L
                && health.oldestActiveAgeSeconds() <= 900L
                && health.lastSuccessAgeSeconds() >= 0L;
        queueReady.set(healthy ? 1L : 0L);
    }

    public void queueUnavailable() {
        pendingJobs.set(-1L);
        inProgressJobs.set(-1L);
        oldestActiveAgeSeconds.set(-1L);
        lastSuccessAgeSeconds.set(-1L);
        queueReady.set(0L);
    }

    private static Counter counter(MeterRegistry registry, String name, String outcome) {
        return registry.counter(name, "outcome", outcome);
    }

    private static void gauge(MeterRegistry registry, String name, AtomicLong value) {
        Gauge.builder(name, value, AtomicLong::get).register(registry);
    }

    private static void increment(Counter counter, long count) {
        if (count > 0) {
            counter.increment(count);
        }
    }
}
