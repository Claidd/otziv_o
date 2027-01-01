package com.hunt.otziv.worker_performance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.worker_performance.dto.DailyWorkProgressResponse;
import com.hunt.otziv.workload_shadow.service.WorkloadShadowProgressReadService;
import com.hunt.otziv.workload_shadow.service.WorkloadShadowProgressReadService.Progress;
import com.hunt.otziv.workload_shadow.service.WorkloadShadowProgressReadService.CurrentProgress;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class StaffDailyProgressServiceTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final StaffDailyProgressService service = new StaffDailyProgressService(
            jdbc,
            mock(AppSettingService.class),
            mock(WorkloadShadowProgressReadService.class)
    );

    @Test
    void incidentExcusedHistoryRetainsActualWorkAndDoesNotRecreatePenalties() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk")).minusDays(1);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        Map<String, Object> saved = new HashMap<>();
        saved.put("worker_id", 7L);
        saved.put("completed_count", 12L);
        saved.put("total_count", 12L);
        saved.put("active_count", 0L);
        saved.put("progress_percent", 100);
        saved.put("checked", true);
        saved.put("reached_100", true);
        saved.put("order_overdue_count", 0L);
        saved.put("total_overdue_count", 0L);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            assertTrue(sql.contains("aggregation_status = 'INCIDENT_EXCUSED'"));
            assertTrue(sql.contains("finalized_at IS NOT NULL"));
            MapSqlParameterSource params = invocation.getArgument(1);
            assertEquals(date, params.getValue("date"));
            assertEquals(List.of(7L), params.getValue("workerIds"));
            return List.of(saved);
        });
        StaffDailyProgressService localService = new StaffDailyProgressService(localJdbc, settings, workload);

        DailyWorkProgressResponse result = localService.workerProgressByWorkers(
                List.of(Worker.builder().id(7L).build()), date).get(7L);

        assertEquals(12, result.completed());
        assertEquals(0, result.active());
        assertEquals(100, result.percent());
        assertTrue(result.reached100());
        assertEquals(0, result.totalOverdueCount());
        verify(localJdbc, never()).update(anyString(), any(MapSqlParameterSource.class));
        verify(localJdbc, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));
    }

    @Test
    void incidentAdjustmentDoesNotSuppressCurrentDayWork() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            assertFalse(((String) invocation.getArgument(0)).contains("INCIDENT_EXCUSED"));
            return List.of();
        });
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc, settings, mock(WorkloadShadowProgressReadService.class));

        localService.workerProgressByWorkers(List.of(Worker.builder().id(7L).build()),
                LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk")));

        verify(localJdbc, atLeastOnce()).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    void datedIncidentExtensionPreservesDeadlineTimeAndRejectsUnboundedChanges() {
        LocalDateTime deadline = LocalDate.of(2026, 9, 17).atTime(23, 59, 59, 999_999_999);
        assertEquals(deadline.plusDays(1), StaffDailyProgressService.incidentAdjustedDeadline(deadline, "2026-09-18"));
        assertEquals(deadline, StaffDailyProgressService.incidentAdjustedDeadline(deadline, "2026-09-19"));
        assertEquals(deadline, StaffDailyProgressService.incidentAdjustedDeadline(deadline, "2026-09-16"));
        assertEquals(deadline, StaffDailyProgressService.incidentAdjustedDeadline(deadline, "invalid"));
        assertEquals(deadline, StaffDailyProgressService.incidentAdjustedDeadline(deadline, null));
    }

    @Test
    void incidentExtensionRemovesOverdueWithoutClosingTheTask() {
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        LocalDate yesterday = today.minusDays(1);
        for (boolean extend : List.of(false, true)) {
            NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
            AppSettingService settings = mock(AppSettingService.class);
            when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
            when(settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22)).thenReturn(22);
            when(settings.getString("worker.progress.deadline-extension." + yesterday, ""))
                    .thenReturn(extend ? today.toString() : "");
            when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
                String sql = invocation.getArgument(0);
                return sql.contains(") active_items") ? List.of(Map.of(
                        "worker_id", 7L, "item_type", "order", "item_id", 55L,
                        "opened_at", Timestamp.valueOf(yesterday.atTime(11, 0)),
                        "added_at", Timestamp.valueOf(yesterday.atTime(11, 0)),
                        "first_seen_at", Timestamp.valueOf(yesterday.atTime(11, 0)),
                        "lifecycle_worker_id", 7L)) : List.of();
            });
            StaffDailyProgressService localService = new StaffDailyProgressService(
                    localJdbc, settings, mock(WorkloadShadowProgressReadService.class));

            DailyWorkProgressResponse result = localService.workerProgressByWorkers(
                    List.of(Worker.builder().id(7L).build()), today).get(7L);

            assertEquals(1, result.active());
            assertEquals(0, result.completed());
            assertEquals(extend ? 0 : 1, result.totalOverdueCount());
        }
    }

    @Test
    void averageDailyActivityIncludesCalendarDaysWithoutActions() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of(
                Map.of("worker_id", 7L, "active_work_seconds", 7_200L)
        ));
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );

        Map<Long, Long> averages = localService.averageDailyActiveWorkSecondsByWorkerIds(
                List.of(7L),
                LocalDate.of(2026, 7, 4)
        );

        assertEquals(1_800L, averages.get(7L));
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(localJdbc).queryForList(anyString(), params.capture());
        assertEquals(LocalDate.of(2026, 7, 1), params.getValue().getValue("from"));
        assertEquals(LocalDate.of(2026, 7, 5), params.getValue().getValue("to"));
    }

    @Test
    void boardSnapshotReadUsesPreparedRowsWithoutLifecycleOrAggregateWrites() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of(Map.of(
                "worker_id", 7L,
                "completed_count", 3L,
                "active_count", 1L,
                "total_count", 4L,
                "progress_percent", 75,
                "checked", false,
                "activity_events", 9L
        )));
        when(workload.findCurrentProgressWithState(eq(List.of(7L)), eq(date)))
                .thenReturn(new CurrentProgress(Map.of(7L, new Progress(
                        5, 7, 3, 1, 71, false, false, null, null
                )), false));
        StaffDailyProgressService localService = new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder().id(7L).build();

        DailyWorkProgressResponse progress = localService.aggregateWorkerProgressSnapshot(List.of(worker), date);

        assertEquals(5, progress.completed());
        assertEquals(2, progress.active());
        assertEquals(7, progress.total());
        assertEquals(71, progress.percent());
        assertEquals(9, progress.activityEvents());
        assertEquals(1, progress.externalBlockedCount());
        assertEquals(3, progress.lateExcludedCount());
        DailyWorkProgressResponse copied = progress.withUpdating(true)
                .withCalculatedAt(java.time.Instant.now()).withActiveWorkSeconds(50);
        assertEquals(1, copied.externalBlockedCount());
        assertEquals(3, copied.lateExcludedCount());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(localJdbc).queryForList(sql.capture(), any(MapSqlParameterSource.class));
        assertTrue(sql.getValue().contains("FROM worker_daily_performance"));
        verify(localJdbc, never()).update(anyString(), any(MapSqlParameterSource.class));
        verify(localJdbc, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));
    }

    @Test
    void endOfDayCutoffUsesActualQueueAppearanceTime() {
        LocalDate date = LocalDate.of(2026, 7, 17);
        LocalDateTime cutoff = date.atTime(22, 0);

        assertTrue(StaffDailyProgressService.includedInEndOfDay(date.atTime(21, 59, 59), cutoff));
        assertFalse(StaffDailyProgressService.includedInEndOfDay(date.atTime(22, 0), cutoff));
        assertFalse(StaffDailyProgressService.includedInEndOfDay(date.atTime(23, 58), cutoff));
    }

    @Test
    void firstAppearanceTimeWinsOverBackdatedSourceAndOldWorkerLifecycle() {
        LocalDateTime sourceDate = LocalDate.of(2026, 2, 25).atTime(10, 0);
        LocalDateTime observedAt = LocalDate.of(2026, 10, 17).atTime(23, 9);
        Map<String, Object> row = new HashMap<>();
        row.put("worker_id", 1L);
        row.put("added_at", Timestamp.valueOf(sourceDate));
        row.put("opened_at", Timestamp.valueOf(sourceDate));

        assertEquals(observedAt, StaffDailyProgressService.effectiveAddedAt(row, observedAt));

        row.put("first_seen_at", Timestamp.valueOf(sourceDate));
        row.put("lifecycle_worker_id", 2L);
        assertEquals(observedAt, StaffDailyProgressService.effectiveAddedAt(row, observedAt));

        row.put("lifecycle_worker_id", 1L);
        assertEquals(sourceDate, StaffDailyProgressService.effectiveAddedAt(row, observedAt));

        LocalDateTime scheduledTomorrow = observedAt.plusDays(1);
        row.put("added_at", Timestamp.valueOf(scheduledTomorrow));
        assertEquals(scheduledTomorrow, StaffDailyProgressService.effectiveAddedAt(row, observedAt));
        row.put("added_at", Timestamp.valueOf(sourceDate));

        row.put("lifecycle_excluded", true);
        row.put("lifecycle_exclusion_reason", "waiting_for_client");
        assertEquals(observedAt, StaffDailyProgressService.effectiveAddedAt(row, observedAt));
    }

    @Test
    void completedAvailabilityNeverFollowsCompletionEvenWhenLifecycleIsMissingOrLate() {
        LocalDateTime sourceDate = LocalDate.of(2026, 10, 15).atTime(10, 0);
        LocalDateTime doneAt = LocalDate.of(2026, 10, 17).atTime(23, 30);
        Map<String, Object> row = new HashMap<>();
        row.put("worker_id", 1L);
        row.put("added_at", Timestamp.valueOf(sourceDate));
        row.put("opened_at", Timestamp.valueOf(sourceDate));

        assertEquals(sourceDate, StaffDailyProgressService.effectiveCompletedAddedAt(row, doneAt));

        row.put("first_seen_at", Timestamp.valueOf(doneAt.plusMinutes(34)));
        row.put("lifecycle_worker_id", 1L);
        assertEquals(sourceDate, StaffDailyProgressService.effectiveCompletedAddedAt(row, doneAt));

        row.put("first_seen_at", Timestamp.valueOf(doneAt.minusMinutes(21)));
        assertEquals(doneAt.minusMinutes(21), StaffDailyProgressService.effectiveCompletedAddedAt(row, doneAt));

        row.put("lifecycle_worker_id", 2L);
        assertEquals(doneAt, StaffDailyProgressService.effectiveCompletedAddedAt(row, doneAt));

        row.remove("first_seen_at");
        row.remove("lifecycle_worker_id");
        row.put("added_at", Timestamp.valueOf(doneAt.plusDays(1)));
        assertEquals(sourceDate, StaffDailyProgressService.effectiveCompletedAddedAt(row, doneAt));
        row.put("opened_at", Timestamp.valueOf(doneAt.plusDays(2)));
        assertEquals(doneAt, StaffDailyProgressService.effectiveCompletedAddedAt(row, doneAt));
    }

    @Test
    void completedOrderWithoutLifecycleRetainsWorkDurationAndValidLifecycleDates() {
        LocalDate date = LocalDate.of(2026, 10, 17);
        LocalDateTime openedAt = date.minusDays(2).atTime(10, 0);
        LocalDateTime doneAt = date.atTime(23, 30);
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22)).thenReturn(22);
        when(settings.getInt(AppSettingService.WORKER_PROGRESS_NIGHT_WINDOW_END_HOUR, 10)).thenReturn(10);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (!sql.contains(") completed_items")) {
                return List.of();
            }
            Map<String, Object> row = completedItem(1L, 42001L, openedAt, openedAt, doneAt);
            row.remove("first_seen_at");
            row.remove("lifecycle_worker_id");
            return List.of(row);
        });
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc, settings, mock(WorkloadShadowProgressReadService.class));

        DailyWorkProgressResponse progress = localService.workerProgressBySubjects(
                List.of(new StaffDailyProgressService.WorkerProgressSubject(1L, 5L, "Тестовый специалист")), date).get(1L);
        assertEquals(1, progress.completed());
        assertTrue(progress.averageCloseSeconds() > 0);
        assertEquals(1, progress.totalOverdueCount());

        ArgumentCaptor<SqlParameterSource[]> batchCaptor = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(localJdbc).batchUpdate(anyString(), batchCaptor.capture());
        SqlParameterSource lifecycle = batchCaptor.getValue()[0];
        assertEquals(openedAt, lifecycle.getValue("availableAt"));
        assertEquals(doneAt, lifecycle.getValue("closedAt"));
        assertTrue(((LocalDateTime) lifecycle.getValue("availableAt"))
                .isBefore((LocalDateTime) lifecycle.getValue("closedAt")));
    }

    @Test
    void latePublicationDoesNotReduceDisciplineAtCloseOrWhenCompletedNextDay() {
        LocalDate day = LocalDate.of(2026, 11, 23);
        LocalDateTime added = day.atTime(23, 14);
        LocalDateTime done = day.plusDays(1).atTime(18, 30);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22)).thenReturn(22);
        for (boolean closed : List.of(false, true)) {
            NamedParameterJdbcTemplate local = mock(NamedParameterJdbcTemplate.class);
            when(local.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(call -> {
                String sql = call.getArgument(0);
                if (sql.contains(") active_items") && !closed) {
                    return List.of(activeItem(7L, "review_publish", 21L, added));
                }
                if (!sql.contains(") completed_items")) return List.of();
                if (!closed) return List.of(completedItem(7L, 11L, day.atTime(10, 0),
                        day.atTime(10, 0), day.atTime(11, 0)));
                var row = completedItem(7L, 21L, day.atTime(10, 0), added, done);
                row.put("item_type", "review_publish");
                return List.of(row);
            });
            var calculator = new StaffDailyProgressService(local, settings, mock(WorkloadShadowProgressReadService.class));
            var response = calculator.workerProgressBySubjects(List.of(
                    new StaffDailyProgressService.WorkerProgressSubject(7L, 15L, "Тест")), closed ? done.toLocalDate() : day).get(7L);
            assertEquals(1, response.completed());
            assertEquals(0, response.active());
            assertEquals(0, response.totalOverdueCount());
            assertEquals(100, response.disciplineScore());
            assertEquals(100, response.percent());
            var batch = ArgumentCaptor.forClass(SqlParameterSource[].class);
            verify(local).batchUpdate(anyString(), batch.capture());
            var publication = java.util.Arrays.stream(batch.getValue())
                    .filter(row -> "review_publish:21".equals(row.getValue("workItemKey"))).findFirst().orElseThrow();
            assertEquals(!closed, publication.getValue("active"));
            assertEquals(false, publication.getValue("overdue"));
            assertEquals(done.toLocalDate().atTime(23, 59, 59, 999_999_000), publication.getValue("dueAt"));
        }
    }

    @Test
    void lateOrderCanBeFinishedAfterWorkThroughTheLastMicrosecondButNotAtMidnight() {
        LocalDateTime issued = LocalDate.of(2026, 12, 31).atTime(22, 15);
        LocalDate back = StaffCalendar.nextWorkingDate(issued.toLocalDate().plusDays(1));
        LocalDateTime deadline = back.atTime(23, 59, 59, 999_999_000);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22)).thenReturn(22);
        for (var done : List.of(back.atTime(12, 1), back.atTime(21, 45), deadline, back.plusDays(1).atStartOfDay())) {
            var local = mock(NamedParameterJdbcTemplate.class);
            when(local.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(call ->
                    call.<String>getArgument(0).contains(") completed_items")
                            ? List.of(completedItem(7L, 21L, issued, issued, done)) : List.of());
            var calculator = new StaffDailyProgressService(local, settings, mock(WorkloadShadowProgressReadService.class));
            var result = calculator.workerProgressBySubjects(List.of(
                    new StaffDailyProgressService.WorkerProgressSubject(7L, 15L, "Тест")), done.toLocalDate()).get(7L);
            boolean overdue = done.isAfter(deadline);
            assertEquals(1, result.completed());
            assertEquals(overdue ? 1 : 0, result.orderOverdueCount());
            assertEquals(overdue ? 1 : 0, result.totalOverdueCount());
            assertEquals(overdue ? 0 : 100, result.disciplineScore());
            var batch = ArgumentCaptor.forClass(SqlParameterSource[].class);
            verify(local).batchUpdate(anyString(), batch.capture());
            assertEquals(deadline, batch.getValue()[0].getValue("dueAt"));
            assertEquals(overdue, batch.getValue()[0].getValue("overdue"));
        }
    }

    @Test
    void legacyDayCloseExcludesOnlyTheCardWaitingForAnAccount() {
        LocalDate date = LocalDate.of(2026, 12, 20);
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (!sql.contains(") active_items")) return List.of();
            assertTrue(sql.contains("LEFT JOIN bots bot ON bot.bot_id = active_items.bot_id"));
            return List.of(
                    Map.of("worker_id", 16L, "item_type", "bad_task", "item_id", 1891L,
                            "opened_at", date.atTime(10, 0), "account_blocked", 1,
                            "first_seen_at", date.atTime(10, 0), "lifecycle_worker_id", 16L),
                    Map.of("worker_id", 16L, "item_type", "review_publish", "item_id", 123L,
                            "opened_at", date.atTime(10, 0), "account_blocked", 0,
                            "first_seen_at", date.atTime(10, 0), "lifecycle_worker_id", 16L));
        });
        var service = new StaffDailyProgressService(localJdbc, settings, mock(WorkloadShadowProgressReadService.class));
        var result = service.workerEndOfDayProgressByWorkers(
                List.of(Worker.builder().id(16L).build()), date, date.atTime(22, 0)).get(16L);
        assertEquals(1, result.active());
        assertEquals(1, result.externalBlockedCount());
        assertEquals(0, result.lateExcludedCount());
        assertFalse(result.reached100());
        var live = service.workerProgressByWorkers(List.of(Worker.builder().id(16L).build()), date).get(16L);
        assertEquals(result.total(), live.total());
        assertEquals(1, live.externalBlockedCount());
        ArgumentCaptor<SqlParameterSource[]> items = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(localJdbc).batchUpdate(anyString(), items.capture());
        assertEquals(2, items.getValue().length);
    }

    @Test
    void backdatedOrderFirstSeenAfterCutoffDoesNotBreakFinishedDay() {
        LocalDate date = LocalDate.of(2026, 10, 17);
        LocalDateTime sourceOpenedAt = LocalDate.of(2026, 2, 25).atTime(10, 0);
        LocalDateTime firstSeenAt = date.atTime(23, 9);
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(false);
        when(settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22)).thenReturn(22);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (!sql.contains(") active_items")) {
                return List.of();
            }
            assertTrue(sql.contains("lifecycle.created_at AS first_seen_at"));
            assertTrue(sql.contains("lifecycle.worker_id AS lifecycle_worker_id"));
            return List.of(Map.of(
                    "worker_id", 1L,
                    "item_type", "order",
                    "item_id", 42001L,
                    "opened_at", Timestamp.valueOf(sourceOpenedAt),
                    "added_at", Timestamp.valueOf(sourceOpenedAt),
                    "first_seen_at", Timestamp.valueOf(firstSeenAt),
                    "lifecycle_worker_id", 1L
            ));
        });
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc, settings, mock(WorkloadShadowProgressReadService.class));
        Worker worker = Worker.builder().id(1L).build();

        DailyWorkProgressResponse endOfDay = localService.workerEndOfDayProgressByWorkers(
                List.of(worker), date, date.atTime(22, 0)).get(1L);
        assertEquals(0, endOfDay.active());

        DailyWorkProgressResponse live = localService.workerProgressBySubjects(
                List.of(new StaffDailyProgressService.WorkerProgressSubject(1L, 5L, "Тестовый специалист")), date).get(1L);
        assertEquals(1, live.active());
        assertEquals(0, live.totalOverdueCount());
        ArgumentCaptor<SqlParameterSource[]> batchCaptor = ArgumentCaptor.forClass(SqlParameterSource[].class);
        ArgumentCaptor<String> upsertCaptor = ArgumentCaptor.forClass(String.class);
        verify(localJdbc).batchUpdate(upsertCaptor.capture(), batchCaptor.capture());
        assertEquals(sourceOpenedAt, batchCaptor.getValue()[0].getValue("openedAt"));
        assertEquals(firstSeenAt, batchCaptor.getValue()[0].getValue("availableAt"));
        assertEquals(date.plusDays(1).atTime(23, 59, 59, 999_999_000), batchCaptor.getValue()[0].getValue("dueAt"));
        String upsert = upsertCaptor.getValue();
        assertTrue(upsert.contains("WHEN worker_id <> VALUES(worker_id)"));
        assertTrue(upsert.indexOf("available_at = CASE") < upsert.indexOf("worker_id = VALUES(worker_id)"));
    }

    @Test
    void newOrderContainerIsActiveOnlyWhileItHasPendingReviewCards() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(false);
        AtomicBoolean activeQueryChecked = new AtomicBoolean();
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains(") active_items")) {
                activeQueryChecked.set(true);
                assertTrue(sql.contains("s.order_status_title = 'Коррекция'"));
                assertTrue(sql.contains("JOIN reviews pending_review"));
                assertTrue(sql.contains("pending_review.review_text IS NULL"));
            }
            return List.of();
        });
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );
        Worker worker = Worker.builder()
                .id(17L)
                .user(User.builder().id(33L).fio("Татьяна").build())
                .build();

        DailyWorkProgressResponse progress = localService.workerProgressByWorkers(
                List.of(worker),
                LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"))
        ).get(17L);

        assertTrue(activeQueryChecked.get());
        assertEquals(0, progress.active());
        assertEquals(0, progress.orderOverdueCount());
    }

    @Test
    void endOfDayProgressCreditsCompletionsOnTheirActionDateWithoutLosingLateWork() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (!sql.contains("completed_items")) {
                return List.of();
            }
            LocalDate date = LocalDate.of(2026, 7, 17);
            Map<String, Object> completedWithoutLifecycle = completedItem(
                    7L, 3L, date.plusDays(2).atTime(10, 0), date.plusDays(2).atTime(10, 0),
                    date.atTime(18, 54));
            completedWithoutLifecycle.remove("first_seen_at");
            completedWithoutLifecycle.remove("lifecycle_worker_id");
            return List.of(
                    completedItem(7L, 1L, date.atTime(21, 50), date.atTime(21, 50), date.atTime(23, 30)),
                    completedItem(7L, 2L, date.atTime(22, 20), date.atTime(22, 20), date.atTime(23, 40)),
                    completedWithoutLifecycle
            );
        });
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Анна").build())
                .build();
        LocalDate date = LocalDate.of(2026, 7, 17);

        DailyWorkProgressResponse progress = localService.workerEndOfDayProgressByWorkers(
                List.of(worker),
                date,
                date.atTime(22, 0)
        ).get(7L);

        assertEquals(3, progress.completed());
        assertEquals(3, progress.total());
        assertEquals(100, progress.percent());
    }

    @Test
    void liveWorkerProgressUsesCurrentWorkloadSnapshot() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains(") active_items")) {
                return List.of(Map.of(
                        "worker_id", 7L,
                        "item_type", "order",
                        "item_id", 99L,
                        "opened_at", Timestamp.valueOf(date.atTime(12, 0)),
                        "added_at", Timestamp.valueOf(date.atTime(12, 0)),
                        "first_seen_at", Timestamp.valueOf(date.atTime(12, 0)),
                        "lifecycle_worker_id", 7L
                ));
            }
            return List.of();
        });
        when(workload.findCurrentProgressWithState(any(), eq(date)))
                .thenReturn(new CurrentProgress(Map.of(7L, new Progress(
                        46,
                        46,
                        5,
                        0,
                        100,
                        true,
                        true,
                        date.atTime(18, 54),
                        date.atTime(18, 54)
                )), false));
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Елена").build())
                .build();

        DailyWorkProgressResponse progress =
                localService.workerProgressByWorkers(List.of(worker), date).get(7L);

        assertEquals(46, progress.completed());
        assertEquals(46, progress.total());
        assertEquals(100, progress.percent());
        assertTrue(progress.checked());
        assertTrue(progress.reached100());
        assertEquals(date.atTime(18, 54), progress.firstReached100At());
    }

    @Test
    void dirtyWorkloadSnapshotDoesNotOverrideLiveCompletedWork() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (!sql.contains(") completed_items")) {
                return List.of();
            }
            return List.of(
                    completedItem(7L, 1L, date.atTime(10, 0), date.atTime(10, 0), date.atTime(18, 0)),
                    completedItem(7L, 2L, date.atTime(10, 0), date.atTime(10, 0), date.atTime(18, 5)),
                    completedItem(7L, 3L, date.atTime(10, 0), date.atTime(10, 0), date.atTime(18, 10))
            );
        });
        when(workload.findCurrentProgressWithState(any(), eq(date)))
                .thenReturn(new CurrentProgress(Map.of(7L, new Progress(
                        2,
                        3,
                        0,
                        0,
                        67,
                        false,
                        false,
                        null,
                        null
                )), true));
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Альфия").build())
                .build();

        DailyWorkProgressResponse progress =
                localService.workerProgressByWorkers(List.of(worker), date).get(7L);

        assertEquals(3, progress.completed());
        assertEquals(3, progress.total());
        assertEquals(100, progress.percent());
        assertTrue(progress.checked());
        assertTrue(progress.updating());
    }

    @Test
    void disabledObservationModeUsesLiveProgressWithoutUpdatingState() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(false);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Альфия").build())
                .build();

        DailyWorkProgressResponse progress =
                localService.workerProgressByWorkers(List.of(worker), date).get(7L);

        assertEquals(100, progress.percent());
        assertFalse(progress.updating());
        verify(workload, never()).findCurrentProgressWithState(any(), any());
    }

    @Test
    void aggregateProgressKeepsUpdatingStateFromAnyWorker() {
        DailyWorkProgressResponse worker = progress(2, 0, false);
        when(worker.updating()).thenReturn(true);

        DailyWorkProgressResponse team = service.aggregateProgressResponses(
                List.of(worker),
                LocalDate.of(2026, 7, 31),
                "WORKER_TEAM"
        );

        assertTrue(team.updating());
    }

    @Test
    void liveWorkerProgressKeepsReachedOnceAfterNewFeasibleWorkArrives() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        LocalDateTime reachedAt = date.atTime(20, 0);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        when(workload.findCurrentProgressWithState(any(), eq(date)))
                .thenReturn(new CurrentProgress(Map.of(7L, new Progress(
                        30,
                        35,
                        0,
                        0,
                        86,
                        false,
                        true,
                        reachedAt,
                        reachedAt
                )), false));
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Елена").build())
                .build();

        DailyWorkProgressResponse progress =
                localService.workerProgressByWorkers(List.of(worker), date).get(7L);

        assertEquals(30, progress.completed());
        assertEquals(35, progress.total());
        assertEquals(86, progress.percent());
        assertFalse(progress.checked());
        assertTrue(progress.reached100());
        assertEquals(reachedAt, progress.firstReached100At());
    }

    @Test
    void endOfDayUsesFreshCurrentSnapshotInsteadOfEarlierFinalizedSnapshot() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        when(workload.findCurrentProgressWithState(any(), eq(date)))
                .thenReturn(new CurrentProgress(Map.of(7L, new Progress(
                        40,
                        40,
                        2,
                        0,
                        100,
                        true,
                        true,
                        date.atTime(23, 59, 29),
                        date.atTime(23, 59, 29)
                )), false));
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Татьяна").build())
                .build();

        DailyWorkProgressResponse progress = localService.workerEndOfDayProgressByWorkers(
                List.of(worker),
                date,
                date.atTime(22, 0)
        ).get(7L);

        assertEquals(40, progress.completed());
        assertEquals(40, progress.total());
        assertEquals(100, progress.percent());
        assertTrue(progress.reached100());
        verify(workload).findCurrentProgressWithState(any(), eq(date));
        verify(workload, never()).findFinalizedProgress(any(), eq(date));
    }

    @Test
    void endOfDayResultUsesFinalPercentAfterLaterFeasibleWorkArrives() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.of(2026, 7, 28);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        when(workload.findFinalizedProgress(any(), eq(date)))
                .thenReturn(Map.of(7L, new Progress(
                        30,
                        35,
                        0,
                        0,
                        86,
                        false,
                        true,
                        date.atTime(20, 0),
                        date.atTime(20, 0)
                )));
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Елена").build())
                .build();

        DailyWorkProgressResponse progress = localService.workerEndOfDayProgressByWorkers(
                List.of(worker),
                date,
                date.atTime(23, 0)
        ).get(7L);

        assertEquals(86, progress.percent());
        assertEquals(5, progress.active());
        assertFalse(progress.reached100());
        assertNull(progress.firstReached100At());
        verify(workload).reconcileFinalizedProgress(date);
    }

    @Test
    void endOfDayExternalBlockerPreventsFalseHundredPercentResult() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.of(2026, 7, 30);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        when(workload.findFinalizedProgress(any(), eq(date)))
                .thenReturn(Map.of(7L, new Progress(
                        2,
                        3,
                        0,
                        1,
                        67,
                        false,
                        true,
                        date.atTime(17, 19),
                        date.atTime(20, 59)
                )));
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);
        Worker worker = Worker.builder()
                .id(7L)
                .user(User.builder().id(70L).fio("Люба").build())
                .build();

        DailyWorkProgressResponse progress = localService.workerEndOfDayProgressByWorkers(
                List.of(worker),
                date,
                date.atTime(23, 0)
        ).get(7L);

        assertEquals(2, progress.completed());
        assertEquals(1, progress.active());
        assertEquals(3, progress.total());
        assertEquals(67, progress.percent());
        assertFalse(progress.checked());
        assertFalse(progress.reached100());
        assertNull(progress.firstReached100At());
    }

    @Test
    void individualAchievementDoesNotBecomeTeamAchievement() {
        DailyWorkProgressResponse worker = progress(4, 1, true);

        DailyWorkProgressResponse team = service.aggregateProgressResponses(
                List.of(worker),
                LocalDate.of(2026, 7, 15),
                "WORKER_TEAM"
        );

        assertFalse(team.reached100());
        assertNull(team.firstReached100At());
        assertNull(team.lastReached100At());
    }

    @Test
    void teamAchievementIsRecordedOnlyWhenWholeQueueWasEmptyAtOnce() {
        LocalDate date = LocalDate.of(2026, 7, 14);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of(
                lifecycle(date.atTime(9, 0), date.atTime(11, 0)),
                lifecycle(date.atTime(9, 30), date.atTime(10, 0)),
                lifecycle(date.atTime(12, 0), null)
        ));

        DailyWorkProgressResponse team = service.aggregateTeamProgressResponses(
                List.of(progress(2, 1, false)),
                List.of(1L, 2L),
                date,
                "WORKER_TEAM"
        );

        assertTrue(team.reached100());
        assertEquals(date.atTime(11, 0), team.firstReached100At());
        assertEquals(date.atTime(11, 0), team.lastReached100At());
    }

    @Test
    void overlappingOpenWorkDoesNotProduceFalseTeamAchievement() {
        LocalDate date = LocalDate.of(2026, 7, 14);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of(
                lifecycle(date.atTime(9, 0), date.atTime(11, 0)),
                lifecycle(date.atTime(10, 0), null)
        ));

        DailyWorkProgressResponse team = service.aggregateTeamProgressResponses(
                List.of(progress(1, 1, true)),
                List.of(1L, 2L),
                date,
                "WORKER_TEAM"
        );

        assertFalse(team.reached100());
        assertNull(team.firstReached100At());
    }

    @Test
    void waitingForClientOrdersAreExcludedFromRealtimeProgressAndLifecycle() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(call ->
                ((String) call.getArgument(0)).contains("AS work_item_key FROM orders")
                        ? List.of(Map.of("work_item_key", "order:903")) : List.of());
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );

        localService.workerProgressBySubjects(
                List.of(new StaffDailyProgressService.WorkerProgressSubject(7L, 70L, "worker")),
                LocalDate.of(2026, 7, 15)
        );

        ArgumentCaptor<String> querySql = ArgumentCaptor.forClass(String.class);
        verify(localJdbc, atLeastOnce()).queryForList(querySql.capture(), any(MapSqlParameterSource.class));
        assertTrue(querySql.getAllValues().stream().anyMatch(sql ->
                sql.contains("o.order_waiting_for_client = FALSE")
        ));
        assertTrue(querySql.getAllValues().stream().anyMatch(sql ->
                sql.contains("COALESCE(lifecycle.available_at, lifecycle.opened_at")
        ));

        ArgumentCaptor<String> updateSql = ArgumentCaptor.forClass(String.class);
        verify(localJdbc, atLeastOnce()).update(updateSql.capture(), any(MapSqlParameterSource.class));
        assertTrue(updateSql.getAllValues().stream().anyMatch(sql ->
                sql.contains("exclusion_reason = 'waiting_for_client'")
        ));
    }

    @Test
    void lifecycleUpsertUsesDeterministicKeyOrderAndKeepsCompletionAfterActiveDuplicate() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.of(2026, 7, 15);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains(") active_items")) {
                return List.of(
                        activeItem(7L, "review_nagul", 11L, date.atTime(10, 0)),
                        activeItem(7L, "order", 3L, date.atTime(10, 0)),
                        activeItem(7L, "bad_task", 20L, date.atTime(10, 0))
                );
            }
            if (sql.contains(") completed_items")) {
                return List.of(
                        completedItem(7L, 3L, date.atTime(10, 0), date.atTime(10, 0), date.atTime(12, 0)),
                        completedItem(7L, 2L, date.atTime(10, 0), date.atTime(10, 0), date.atTime(11, 0))
                );
            }
            return List.of();
        });
        StaffDailyProgressService localService =
                new StaffDailyProgressService(localJdbc, settings, workload);

        localService.workerProgressBySubjects(
                List.of(new StaffDailyProgressService.WorkerProgressSubject(7L, 70L, "worker")),
                date
        );

        ArgumentCaptor<SqlParameterSource[]> batchCaptor = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(localJdbc).batchUpdate(anyString(), batchCaptor.capture());
        SqlParameterSource[] batch = batchCaptor.getValue();
        assertEquals(List.of(
                "bad_task:20",
                "order:2",
                "order:3",
                "order:3",
                "review_nagul:11"
        ), java.util.Arrays.stream(batch)
                .map(params -> String.valueOf(params.getValue("workItemKey")))
                .toList());
        assertTrue((Boolean) batch[2].getValue("active"));
        assertFalse((Boolean) batch[3].getValue("active"));
        assertEquals(date.atTime(12, 0), batch[3].getValue("closedAt"));
    }

    @Test
    void openMonthUsesPrimarySourcesForPublicationRates() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_MONTHLY_AGGREGATE_ENABLED, true)).thenReturn(true);
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );

        localService.rebuildMonthlyAggregates(LocalDate.of(2026, 7, 1), false);

        ArgumentCaptor<String> updateSql = ArgumentCaptor.forClass(String.class);
        verify(localJdbc).query(updateSql.capture(), any(MapSqlParameterSource.class),
                org.mockito.ArgumentMatchers.any(org.springframework.jdbc.core.RowMapper.class));
        String sql = updateSql.getValue();
        assertTrue(sql.contains("FROM reviews monthly_review"));
        assertTrue(sql.contains("FROM review_recovery_tasks monthly_recovery"));
        assertTrue(sql.contains("monthly_block.action = 'REVIEW_BOT_DEACTIVATE'"));
        assertTrue(sql.contains("COALESCE(shadow_daily.reached_100, d.reached_100)"));
        assertFalse(sql.contains("shadow_daily.reached_100_once"));
        assertTrue(sql.matches("(?s).*SELECT COUNT\\(\\*\\)\\s+FROM reviews monthly_review.*"));
        assertFalse(sql.contains("SUBSTRING_INDEX(monthly_block.details"));
        assertFalse(sql.contains("monthly_block.action = 'BAD_TASK_BOT_DEACTIVATE'"));
    }

    private DailyWorkProgressResponse progress(long completed, long active, boolean reached100) {
        DailyWorkProgressResponse response = mock(DailyWorkProgressResponse.class);
        when(response.visible()).thenReturn(true);
        when(response.completed()).thenReturn(completed);
        when(response.active()).thenReturn(active);
        when(response.total()).thenReturn(completed + active);
        when(response.reached100()).thenReturn(reached100);
        return response;
    }

    private Map<String, Object> lifecycle(LocalDateTime openedAt, LocalDateTime closedAt) {
        Map<String, Object> row = new HashMap<>();
        row.put("opened_at", Timestamp.valueOf(openedAt));
        row.put("closed_at", closedAt == null ? null : Timestamp.valueOf(closedAt));
        return row;
    }

    private Map<String, Object> completedItem(
            Long workerId,
            Long itemId,
            LocalDateTime openedAt,
            LocalDateTime addedAt,
            LocalDateTime doneAt
    ) {
        Map<String, Object> row = new HashMap<>();
        row.put("worker_id", workerId);
        row.put("item_type", "order");
        row.put("item_id", itemId);
        row.put("opened_at", Timestamp.valueOf(openedAt));
        row.put("added_at", Timestamp.valueOf(addedAt));
        row.put("first_seen_at", Timestamp.valueOf(addedAt));
        row.put("lifecycle_worker_id", workerId);
        row.put("done_at", Timestamp.valueOf(doneAt));
        return row;
    }

    private Map<String, Object> activeItem(
            Long workerId,
            String itemType,
            Long itemId,
            LocalDateTime openedAt
    ) {
        return Map.of(
                "worker_id", workerId,
                "item_type", itemType,
                "item_id", itemId,
                "opened_at", Timestamp.valueOf(openedAt),
                "added_at", Timestamp.valueOf(openedAt),
                "first_seen_at", Timestamp.valueOf(openedAt),
                "lifecycle_worker_id", workerId
        );
    }
}
