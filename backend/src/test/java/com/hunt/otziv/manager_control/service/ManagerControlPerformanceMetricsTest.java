package com.hunt.otziv.manager_control.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class ManagerControlPerformanceMetricsTest {

    @Test
    void exposesOnlyBoundedOutcomeLabelsAndQueueGates() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ManagerControlPerformanceMetrics metrics = new ManagerControlPerformanceMetrics(registry);

        metrics.readModelHit();
        metrics.readModelPartialFallback();
        metrics.readModelLiveFallback();
        metrics.readModelCasRejected(2L);
        metrics.readModelWriteFailed();
        metrics.summaryCacheHit();
        metrics.summaryCacheMiss();
        metrics.refreshSubmitted(true);
        metrics.refreshSubmitted(false);
        metrics.refreshSucceeded();
        metrics.refreshFailed();
        metrics.refreshLeaseLost();
        metrics.refreshQueueRejected();

        assertThat(counter(registry, "otziv.manager_control.read_model.requests", "hit"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.read_model.requests", "partial_fallback"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.read_model.requests", "live_fallback"))
                .isEqualTo(1.0d);
        assertThat(registry.get("otziv.manager_control.read_model.cas_rejected").counter().count())
                .isEqualTo(2.0d);
        assertThat(registry.get("otziv.manager_control.read_model.write_failed").counter().count())
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.summary_cache.requests", "hit"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.summary_cache.requests", "miss"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.refresh.jobs", "submitted"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.refresh.jobs", "coalesced"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.refresh.jobs", "succeeded"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.refresh.jobs", "failed"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.refresh.jobs", "lease_lost"))
                .isEqualTo(1.0d);
        assertThat(counter(registry, "otziv.manager_control.refresh.jobs", "executor_rejected"))
                .isEqualTo(1.0d);

        metrics.updateQueueHealth(new ManagerControlRefreshJobStore.QueueHealth(2L, 1L, 120L, 15L));
        assertThat(gauge(registry, "otziv.manager_control.refresh.pending")).isEqualTo(2.0d);
        assertThat(gauge(registry, "otziv.manager_control.refresh.in_progress")).isEqualTo(1.0d);
        assertThat(gauge(registry, "otziv.manager_control.refresh.oldest_active_age_seconds"))
                .isEqualTo(120.0d);
        assertThat(gauge(registry, "otziv.manager_control.refresh.last_success_age_seconds"))
                .isEqualTo(15.0d);
        assertThat(gauge(registry, "otziv.manager_control.refresh.ready")).isEqualTo(1.0d);

        metrics.updateQueueHealth(new ManagerControlRefreshJobStore.QueueHealth(0L, 0L, 0L, -1L));
        assertThat(gauge(registry, "otziv.manager_control.refresh.ready")).isZero();

        metrics.updateQueueHealth(new ManagerControlRefreshJobStore.QueueHealth(1L, 0L, 901L, 15L));
        assertThat(gauge(registry, "otziv.manager_control.refresh.ready")).isZero();

        metrics.queueUnavailable();
        assertThat(gauge(registry, "otziv.manager_control.refresh.pending")).isEqualTo(-1.0d);
        assertThat(gauge(registry, "otziv.manager_control.refresh.ready")).isZero();
    }

    private double counter(SimpleMeterRegistry registry, String name, String outcome) {
        return registry.get(name).tag("outcome", outcome).counter().count();
    }

    private double gauge(SimpleMeterRegistry registry, String name) {
        return registry.get(name).gauge().value();
    }
}
