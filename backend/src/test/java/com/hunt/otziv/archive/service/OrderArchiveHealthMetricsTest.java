package com.hunt.otziv.archive.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.archive.dto.ArchiveOrdersSettingsResponse;
import com.hunt.otziv.archive.repository.OrderArchiveDryRunRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

class OrderArchiveHealthMetricsTest {

    private final OrderArchiveDryRunRepository repository = mock(OrderArchiveDryRunRepository.class);
    private final OrderArchiveDryRunService service = mock(OrderArchiveDryRunService.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private void bind(boolean live) {
        when(service.settings()).thenReturn(new ArchiveOrdersSettingsResponse(
                90, 90, 99, 5000, true, true, true, live ? "live" : "dry-run",
                "scheduled-orders-retention-live", "04:15", "0 15 4 * * *", "Asia/Irkutsk"));
        new OrderArchiveHealthMetrics(repository, service,
                Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC)).bindTo(registry);
    }

    private double gauge(String name) {
        return registry.find(name).gauge().value();
    }

    @Test
    void publishesTheLastCompletedAndFailedLiveRunsInIrkutskTime() {
        when(repository.findLiveRunHealth()).thenReturn(new OrderArchiveDryRunRepository.LiveRunHealth(
                LocalDateTime.of(2026, 11, 22, 4, 15, 30),
                LocalDateTime.of(2026, 11, 30, 4, 15, 26),
                "archive completed; cutoffDate=2026-08-24; batchLimit=99; eligibleOrders=8; heldBackOrders=2; "
                        + "heldBackSample=25326,26061; deleted=ArchiveCandidateCounts[orders=8]"));
        bind(true);

        assertThat(gauge(OrderArchiveHealthMetrics.LAST_COMPLETED_METRIC))
                .isEqualTo(Instant.parse("2026-11-21T20:15:30Z").getEpochSecond());
        assertThat(gauge(OrderArchiveHealthMetrics.LAST_FAILED_METRIC))
                .isEqualTo(Instant.parse("2026-11-29T20:15:26Z").getEpochSecond());
        assertThat(gauge(OrderArchiveHealthMetrics.SCHEDULE_LIVE_METRIC)).isEqualTo(1.0);
        assertThat(gauge(OrderArchiveHealthMetrics.HELD_BACK_METRIC)).isEqualTo(2.0);
        // Four gauges, one journal read per five minutes.
        verify(repository, times(1)).findLiveRunHealth();
    }

    @Test
    void noRunsYetIsZeroAndADryRunScheduleIsNotLive() {
        when(repository.findLiveRunHealth()).thenReturn(new OrderArchiveDryRunRepository.LiveRunHealth(null, null, null));
        bind(false);

        assertThat(gauge(OrderArchiveHealthMetrics.LAST_COMPLETED_METRIC)).isZero();
        assertThat(gauge(OrderArchiveHealthMetrics.LAST_FAILED_METRIC)).isZero();
        assertThat(gauge(OrderArchiveHealthMetrics.SCHEDULE_LIVE_METRIC)).isZero();
        assertThat(gauge(OrderArchiveHealthMetrics.HELD_BACK_METRIC)).isNaN();
    }

    @Test
    void anUnreadableJournalIsNoDataNotAnOldRun() {
        when(repository.findLiveRunHealth()).thenThrow(new QueryTimeoutException("timeout"));
        bind(true);

        assertThat(gauge(OrderArchiveHealthMetrics.LAST_COMPLETED_METRIC)).isNaN();
        assertThat(gauge(OrderArchiveHealthMetrics.SCHEDULE_LIVE_METRIC)).isEqualTo(1.0);
    }

    @Test
    void heldBackIsReadOnlyFromItsOwnKey() {
        assertThat(OrderArchiveHealthMetrics.heldBack("archive completed; heldBackOrders=12; heldBackSample=1,2"))
                .isEqualTo(12.0);
        assertThat(OrderArchiveHealthMetrics.heldBack("archive completed; eligibleOrders=1005")).isNaN();
        assertThat(OrderArchiveHealthMetrics.heldBack("archive completed; xheldBackOrders=5")).isNaN();
    }
}
