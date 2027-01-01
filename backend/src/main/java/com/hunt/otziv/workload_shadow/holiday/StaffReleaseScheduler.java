package com.hunt.otziv.workload_shadow.holiday;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.scheduler.service.SchedulerLeaseService;
import java.time.Duration;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.workload_shadow.dto.WorkloadShadowSettingsResponse;
import com.hunt.otziv.workload_shadow.holiday.StaffReleasePlanner.Order;
import com.hunt.otziv.workload_shadow.holiday.StaffReleasePlanner.Slot;
import com.hunt.otziv.workload_shadow.holiday.StaffReleasePlanner.Window;
import com.hunt.otziv.workload_shadow.service.WorkloadShadowSettingsService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Slf4j
@RequiredArgsConstructor
public class StaffReleaseScheduler {
    private final NamedParameterJdbcTemplate jdbc;
    private final WorkloadShadowSettingsService workload;
    private final AppSettingService settings;
    private final TransactionTemplate transactions;
    private final SchedulerLeaseService leases;

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Irkutsk")
    @Scheduled(cron = "50 59 23 * * *", zone = "Asia/Irkutsk")
    public void refresh() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Irkutsk"));
        Window window = StaffReleasePlanner.window(now.toLocalDate(), StaffCalendar.daysOff());
        if (window == null) return;
        WorkloadShadowSettingsResponse rates = workload.current();
        boolean reopened = now.toLocalDate().equals(window.back());
        if (reopened && !now.toLocalTime().isBefore(workload.shiftStart(rates))) return;
        Duration duration = Duration.ofMinutes(2);
        var acquired = leases.tryAcquire("staff-order-releases", duration);
        if (acquired.isEmpty()) return;
        var lease = acquired.get();
        try {
            transactions.executeWithoutResult(status -> {
                leases.holdForTransaction(lease, duration);
                schedule(window, reopened, rates);
            });
        } finally {
            leases.release(lease);
        }
    }

    private static final String ORDERS = """
            SELECT o.order_id, o.order_worker, o.order_status, o.order_status_changed_at,
                   s.order_status_title = 'Коррекция' AS correction, rel.available_from,
                   CASE WHEN s.order_status_title = 'Коррекция' THEN 1 ELSE (
                       SELECT COUNT(*) FROM order_details d
                       JOIN reviews r ON r.review_order_details = d.order_detail_id
                       WHERE d.order_detail_order = o.order_id AND r.review_publish = 0
                         AND (r.review_text IS NULL OR TRIM(r.review_text) = '' OR
                              LOWER(TRIM(r.review_text)) REGEXP
                              '^(текст отзыва|нужно подставить|нужно подсавить|подставить текст|подсавить текст)')
                   ) END AS units
            FROM orders o JOIN order_statuses s ON s.order_status_id = o.order_status
            LEFT JOIN staff_order_releases rel ON rel.order_id = o.order_id
               AND rel.worker_id = o.order_worker AND rel.status_id = o.order_status
               AND rel.entered_at = o.order_status_changed_at
            WHERE o.order_worker IN (:workers) AND o.order_complete = 0 AND o.order_waiting_for_client = 0
              AND o.order_status_changed_at < :back AND s.order_status_title IN ('Новый', 'Коррекция')
            """;

    private void schedule(Window window, boolean reopened, WorkloadShadowSettingsResponse rates) {
        List<Long> workers = jdbc.getJdbcTemplate().queryForList("""
                SELECT DISTINCT w.worker_id FROM managers m JOIN workers_users ww ON ww.user_id = m.user_id
                JOIN workers w ON w.worker_id = ww.worker_id JOIN users u ON u.id = w.user_id WHERE u.active = 1
                """, Long.class);
        if (workers.isEmpty()) return;
        var params = new MapSqlParameterSource("workers", workers).addValue("back", window.back());
        Map<Long, LocalDate> previous = new HashMap<>();
        Map<Slot, Long> baseline = new HashMap<>();
        List<Order> orders = new ArrayList<>();
        jdbc.query(ORDERS, params, row -> {
            long units = row.getLong("units");
            if (units == 0) return;
            long worker = row.getLong("order_worker");
            LocalDateTime entered = row.getObject("order_status_changed_at", LocalDateTime.class);
            boolean correction = row.getBoolean("correction");
            long minutes = units * (correction ? rates.correctionMinutesPerOrder() : rates.newMinutesPerCard());
            LocalDate reserved = row.getObject("available_from", LocalDate.class);
            if (entered.toLocalDate().isBefore(window.start())) {
                LocalDate due = reserved == null || reserved.isBefore(window.back()) ? window.back() : reserved;
                baseline.merge(new Slot(worker, due), minutes, Long::sum);
                return;
            }
            long id = row.getLong("order_id");
            previous.put(id, reserved);
            // On reopening, only fill gaps (e.g. arrivals in the last seconds of the break).
            orders.add(new Order(id, worker, row.getLong("order_status"), entered, correction,
                    minutes, reopened ? reserved : null));
        });
        if (orders.stream().noneMatch(o -> o.reserved() == null)) return;
        Map<Long, Integer> sizes = new HashMap<>();
        for (Order o : orders) sizes.merge(o.worker(), 1, Integer::sum);
        int horizon = Math.max(3, java.util.Collections.max(sizes.values()));
        List<LocalDate> days = StaffReleasePlanner.dates(window.back(), StaffCalendar.daysOff(), horizon);
        reserveWork(params, days.getLast(), rates, baseline);
        int extra = Math.max(1, settings.getInt("workload.shadow.holiday-extra-minutes", 60));
        var changes = StaffReleasePlanner.plan(orders, baseline, days, workers.size(), extra);
        List<MapSqlParameterSource> updates = new ArrayList<>();
        changes.forEach((order, day) -> {
            if (!day.equals(previous.get(order.id()))) {
                updates.add(new MapSqlParameterSource("id", order.id()).addValue("worker", order.worker())
                        .addValue("status", order.status()).addValue("entered", order.enteredAt()).addValue("date", day));
            }
        });
        if (updates.isEmpty()) return;
        // Revalidate the exact episode on write. Do not touch any business field on orders.
        jdbc.batchUpdate("""
                INSERT INTO staff_order_releases (order_id, worker_id, status_id, entered_at, available_from)
                SELECT order_id, order_worker, order_status, order_status_changed_at, :date FROM orders
                WHERE order_id = :id AND order_worker = :worker AND order_status = :status
                  AND order_status_changed_at = :entered AND order_complete = 0 AND order_waiting_for_client = 0
                ON DUPLICATE KEY UPDATE worker_id = :worker, status_id = :status,
                    entered_at = :entered, available_from = :date
                """, updates.toArray(MapSqlParameterSource[]::new));
        log.info("Updated {} staff release dates for the break ending {}", updates.size(), window.back().minusDays(1));
    }

    private void reserveWork(MapSqlParameterSource params, LocalDate last, WorkloadShadowSettingsResponse rates,
                             Map<Slot, Long> baseline) {
        int lookahead = settings.getInt(AppSettingService.NAGUL_LOOKAHEAD_DAYS, 14);
        params.addValue("last", last).addValue("end", last.plusDays(lookahead))
                .addValue("lookahead", lookahead).addValue("publish", rates.publishMinutesPerCard())
                .addValue("walk", rates.walkMinutesPerCard()).addValue("bad", rates.badMinutesPerTask())
                .addValue("recovery", rates.recoveryMinutesPerTask());
        jdbc.query("""
                WITH recoveries AS (
                    SELECT t.review_recovery_task_order order_id, t.review_recovery_task_worker worker,
                           t.review_recovery_task_scheduled_date due
                    FROM review_recovery_tasks t JOIN review_recovery_batches b
                      ON b.review_recovery_batch_id = t.review_recovery_task_batch
                    WHERE t.review_recovery_task_status = 'PLANNED' AND b.review_recovery_batch_status = 'OPEN'
                ), holds AS (
                    SELECT order_id, MAX(due) last_recovery FROM recoveries GROUP BY order_id
                ), cards AS (
                    SELECT r.review_worker worker, r.review_publish_date pub, r.review_vigul walked,
                           r.review_walk_available_from walk_from, COALESCE(h.last_recovery, :back) ready
                    FROM reviews r JOIN order_details d ON d.order_detail_id = r.review_order_details
                    JOIN orders o ON o.order_id = d.order_detail_order
                    JOIN order_statuses s ON s.order_status_id = o.order_status
                    LEFT JOIN holds h ON h.order_id = o.order_id
                    WHERE r.review_worker IN (:workers) AND r.review_publish = 0 AND r.review_publish_date <= :end
                      AND s.order_status_title = 'Публикация' AND o.order_complete = 0 AND o.order_waiting_for_client = 0
                ), tasks AS (
                    SELECT worker, GREATEST(pub, ready) due, :publish cost FROM cards WHERE pub <= :last
                    UNION ALL
                    SELECT worker, GREATEST(ready, COALESCE(walk_from, :back), DATE_SUB(pub, INTERVAL :lookahead DAY)),
                        COALESCE((SELECT effective_minutes FROM workload_shadow_estimate_stats WHERE section_code='NAGUL'), :walk)
                    FROM cards WHERE walked = 0
                    UNION ALL
                    SELECT bad_review_task_worker, bad_review_task_scheduled_date, :bad
                    FROM bad_review_tasks WHERE bad_review_task_status = 'NEW' AND bad_review_task_worker IN (:workers)
                    UNION ALL
                    SELECT worker, due, :recovery FROM recoveries WHERE worker IN (:workers)
                )
                SELECT worker, GREATEST(:back, due) day_due, SUM(cost) minutes_due
                FROM tasks WHERE due <= :last GROUP BY worker, day_due
                """, params, row -> {
            var slot = new Slot(row.getLong("worker"), row.getDate("day_due").toLocalDate());
            baseline.merge(slot, row.getLong("minutes_due"), Long::sum);
        });
    }
}
