package com.hunt.otziv.archive.service;

import com.hunt.otziv.archive.dto.ArchiveOrdersSettingsResponse;
import com.hunt.otziv.archive.repository.OrderArchiveDryRunRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Health of the nightly order archive for the alerts and the daily server report. The archive failed silently twice
 * (08.10-04.11 and 23.11-30.11.2026): a failed run left one log line. Published:
 * {@code otziv_archive_orders_last_completed_epoch} (end of the last completed live run, 0 when there is none),
 * {@code otziv_archive_orders_last_failed_epoch} (end of the last FAILED live run, 0 when there is none),
 * {@code otziv_archive_orders_schedule_live} (1 while the nightly live run is switched on) and
 * {@code otziv_archive_orders_held_back} (orders the last completed run left live for an accounting decision).
 * A value that cannot be read is NaN, so the report says «нет данных» instead of showing a wrong time.
 */
@Slf4j
@Component
public class OrderArchiveHealthMetrics implements MeterBinder {

    static final String LAST_COMPLETED_METRIC = "otziv.archive.orders.last.completed.epoch";
    static final String LAST_FAILED_METRIC = "otziv.archive.orders.last.failed.epoch";
    static final String SCHEDULE_LIVE_METRIC = "otziv.archive.orders.schedule.live";
    static final String HELD_BACK_METRIC = "otziv.archive.orders.held.back";
    static final Duration CACHE_TTL = Duration.ofMinutes(5);
    // archive_batches times are written with the archive service clock (Asia/Irkutsk).
    private static final ZoneId ARCHIVE_ZONE = ZoneId.of("Asia/Irkutsk");
    private static final Pattern HELD_BACK = Pattern.compile(
            "(?:^|;\\s*)" + OrderArchiveDryRunService.HELD_BACK_ORDERS_KEY + "=(\\d+)"
    );

    private final OrderArchiveDryRunRepository repository;
    private final OrderArchiveDryRunService archiveService;
    private final Clock clock;
    private final AtomicReference<Reading> cached = new AtomicReference<>();

    @Autowired
    public OrderArchiveHealthMetrics(OrderArchiveDryRunRepository repository, OrderArchiveDryRunService archiveService) {
        this(repository, archiveService, Clock.systemUTC());
    }

    OrderArchiveHealthMetrics(OrderArchiveDryRunRepository repository, OrderArchiveDryRunService archiveService,
                              Clock clock) {
        this.repository = repository;
        this.archiveService = archiveService;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        gauge(registry, LAST_COMPLETED_METRIC, Reading::lastCompletedEpoch,
                "Epoch seconds when the last completed live order archive run finished; 0 when there is none");
        gauge(registry, LAST_FAILED_METRIC, Reading::lastFailedEpoch,
                "Epoch seconds when the last failed live order archive run finished; 0 when there is none");
        gauge(registry, SCHEDULE_LIVE_METRIC, Reading::scheduleLive,
                "1 while the nightly live order archive is switched on, otherwise 0");
        gauge(registry, HELD_BACK_METRIC, Reading::heldBack,
                "Orders the last completed live archive run left live for a payment accounting decision");
    }

    private void gauge(MeterRegistry registry, String name, ToDoubleFunction<Reading> value, String description) {
        Gauge.builder(name, this, metrics -> value.applyAsDouble(metrics.reading()))
                .description(description)
                .register(registry);
    }

    Reading reading() {
        Instant now = clock.instant();
        // Scrapes come every 15 s; the alerts work in hours.
        return cached.updateAndGet(previous ->
                previous != null && previous.readAt().plus(CACHE_TTL).isAfter(now) ? previous : read(now));
    }

    private Reading read(Instant now) {
        double scheduleLive;
        try {
            ArchiveOrdersSettingsResponse settings = archiveService.settings();
            scheduleLive = settings.scheduleWorkerEnabled() && settings.scheduleEnabled() && settings.applyEnabled()
                    && "live".equals(settings.runMode()) ? 1.0 : 0.0;
        } catch (RuntimeException unreadable) {
            log.warn("Order archive settings are unreadable for the health metrics: {}",
                    unreadable.getClass().getSimpleName());
            scheduleLive = Double.NaN;
        }
        try {
            OrderArchiveDryRunRepository.LiveRunHealth health = repository.findLiveRunHealth();
            return new Reading(
                    now,
                    epoch(health.lastCompletedAt()),
                    epoch(health.lastFailedAt()),
                    scheduleLive,
                    heldBack(health.lastCompletedMessage())
            );
        } catch (RuntimeException unreadable) {
            log.warn("Order archive journal is unreadable for the health metrics: {}",
                    unreadable.getClass().getSimpleName());
            return new Reading(now, Double.NaN, Double.NaN, scheduleLive, Double.NaN);
        }
    }

    private static double epoch(LocalDateTime time) {
        return time == null ? 0.0 : time.atZone(ARCHIVE_ZONE).toEpochSecond();
    }

    static double heldBack(String message) {
        if (message == null) {
            return Double.NaN;
        }
        Matcher matcher = HELD_BACK.matcher(message);
        return matcher.find() ? Double.parseDouble(matcher.group(1)) : Double.NaN;
    }

    record Reading(Instant readAt, double lastCompletedEpoch, double lastFailedEpoch, double scheduleLive,
                   double heldBack) {
    }
}
