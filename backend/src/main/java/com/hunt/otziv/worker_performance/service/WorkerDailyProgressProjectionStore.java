package com.hunt.otziv.worker_performance.service;

import com.hunt.otziv.worker_performance.service.StaffDailyProgressService.WorkerProgressSubject;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WorkerDailyProgressProjectionStore {

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Selects only server-owned active workers. Missing rows are always first;
     * existing rows rotate by oldest update time. The bounded LIMIT is never
     * derived from request data.
     */
    @Transactional(readOnly = true)
    public List<WorkerProgressSubject> findCurrentCandidates(
            LocalDate date,
            int requestedLimit,
            Duration staleAfter
    ) {
        if (date == null) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(400, requestedLimit));
        long staleSeconds = boundedStaleAfter(staleAfter).toSeconds();
        return jdbc.query("""
                SELECT w.worker_id, w.user_id, u.fio
                FROM workers w
                JOIN users u ON u.id = w.user_id
                LEFT JOIN worker_daily_performance d
                       ON d.worker_id = w.worker_id
                      AND d.progress_date = :progressDate
                WHERE u.active = TRUE
                  AND (
                        d.daily_id IS NULL
                        OR d.updated_at < TIMESTAMPADD(
                            SECOND,
                            -:staleSeconds,
                            CURRENT_TIMESTAMP(6)
                        )
                  )
                ORDER BY
                    CASE WHEN d.daily_id IS NULL THEN 0 ELSE 1 END,
                    d.updated_at ASC,
                    w.worker_id ASC
                LIMIT :rowLimit
                """, new MapSqlParameterSource()
                .addValue("progressDate", date)
                .addValue("staleSeconds", staleSeconds)
                .addValue("rowLimit", limit), (rs, rowNum) -> new WorkerProgressSubject(
                rs.getLong("worker_id"),
                nullableLong(rs, "user_id"),
                rs.getString("fio")
        ));
    }

    @Transactional(readOnly = true)
    public Coverage currentCoverage(LocalDate date, Duration staleAfter) {
        if (date == null) {
            return Coverage.empty();
        }
        long staleSeconds = boundedStaleAfter(staleAfter).toSeconds();
        List<Coverage> rows = jdbc.query("""
                SELECT
                    COUNT(*) AS active_workers,
                    COALESCE(SUM(CASE WHEN d.daily_id IS NULL THEN 1 ELSE 0 END), 0) AS missing_workers,
                    COALESCE(SUM(CASE
                        WHEN d.daily_id IS NOT NULL
                         AND d.updated_at < TIMESTAMPADD(
                            SECOND,
                            -:staleSeconds,
                            CURRENT_TIMESTAMP(6)
                         )
                        THEN 1 ELSE 0 END), 0) AS stale_workers,
                    COALESCE(MAX(CASE
                        WHEN d.daily_id IS NULL THEN 0
                        ELSE TIMESTAMPDIFF(SECOND, d.updated_at, CURRENT_TIMESTAMP(6))
                    END), 0) AS max_lag_seconds
                FROM workers w
                JOIN users u ON u.id = w.user_id
                LEFT JOIN worker_daily_performance d
                       ON d.worker_id = w.worker_id
                      AND d.progress_date = :progressDate
                WHERE u.active = TRUE
                """, new MapSqlParameterSource()
                .addValue("progressDate", date)
                .addValue("staleSeconds", staleSeconds), (rs, rowNum) -> new Coverage(
                rs.getLong("active_workers"),
                rs.getLong("missing_workers"),
                rs.getLong("stale_workers"),
                Math.max(0L, rs.getLong("max_lag_seconds"))
        ));
        return rows.isEmpty() ? Coverage.empty() : rows.getFirst();
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Duration boundedStaleAfter(Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            return Duration.ofMinutes(2);
        }
        if (value.compareTo(Duration.ofSeconds(30)) < 0) {
            return Duration.ofSeconds(30);
        }
        return value.compareTo(Duration.ofMinutes(30)) > 0
                ? Duration.ofMinutes(30)
                : value;
    }

    public record Coverage(
            long activeWorkers,
            long missingWorkers,
            long staleWorkers,
            long maxLagSeconds
    ) {
        static Coverage empty() {
            return new Coverage(0, 0, 0, 0);
        }
    }
}
