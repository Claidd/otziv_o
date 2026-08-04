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
                        5, 7, 0, 0, 71, false, false, null, null
                )), false));
        StaffDailyProgressService localService = new StaffDailyProgressService(localJdbc, settings, workload);
        DailyWorkProgressResponse progress = localService
                .workerProgressSnapshotByWorkerIds(List.of(7L, 7L), date)
                .get(7L);

        assertEquals(5, progress.completed());
        assertEquals(2, progress.active());
        assertEquals(7, progress.total());
        assertEquals(71, progress.percent());
        assertEquals(9, progress.activityEvents());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(localJdbc).queryForList(sql.capture(), any(MapSqlParameterSource.class));
        assertTrue(sql.getValue().contains("FROM worker_daily_performance"));
        verify(localJdbc, never()).update(anyString(), any(MapSqlParameterSource.class));
        verify(localJdbc, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));
    }

    @Test
    void missingBoardSnapshotIsHiddenAndUpdatingInsteadOfFalseHundredPercent() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );

        DailyWorkProgressResponse progress = localService
                .workerProgressSnapshotByWorkerIds(List.of(7L), date)
                .get(7L);

        assertFalse(progress.visible());
        assertTrue(progress.updating());
        assertEquals(0, progress.percent());
        assertFalse(progress.checked());
        assertFalse(progress.reached100());
    }

    @Test
    void currentWorkloadProjectionProvidesFastFallbackUntilDailyRowExists() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        WorkloadShadowProgressReadService workload = mock(WorkloadShadowProgressReadService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        when(workload.findCurrentProgressWithState(eq(List.of(7L)), eq(date)))
                .thenReturn(new CurrentProgress(Map.of(7L, new Progress(
                        4, 5, 0, 0, 80, false, false, null, null
                )), false));
        StaffDailyProgressService localService = new StaffDailyProgressService(localJdbc, settings, workload);

        DailyWorkProgressResponse progress = localService
                .workerProgressSnapshotByWorkerIds(List.of(7L), date)
                .get(7L);

        assertTrue(progress.visible());
        assertFalse(progress.updating());
        assertEquals(4, progress.completed());
        assertEquals(5, progress.total());
        assertEquals(80, progress.percent());
        verify(localJdbc, never()).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    void missingHistoricalSnapshotIsHiddenWithoutEndlessUpdatingState() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        LocalDate date = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk")).minusDays(2);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
        StaffDailyProgressService localService = new StaffDailyProgressService(
                localJdbc,
                settings,
                mock(WorkloadShadowProgressReadService.class)
        );

        DailyWorkProgressResponse progress = localService
                .workerProgressSnapshotByWorkerIds(List.of(7L), date)
                .get(7L);

        assertFalse(progress.visible());
        assertFalse(progress.updating());
        assertEquals(0, progress.percent());
    }

    @Test
    void teamSnapshotRemainsUpdatingWhenOneWorkerSnapshotIsMissing() {
        LocalDate date = LocalDate.of(2026, 7, 4);
        DailyWorkProgressResponse complete = progress(2, 0, true);
        DailyWorkProgressResponse missing = DailyWorkProgressResponse
                .hidden("WORKER", date)
                .withUpdating(true);

        DailyWorkProgressResponse team = service.aggregateTeamProgressResponses(
                List.of(complete, missing),
                List.of(1L, 2L),
                date,
                "WORKER_TEAM"
        );

        assertTrue(team.visible());
        assertTrue(team.updating());
    }

    @Test
    void teamSnapshotIsHiddenAndUpdatingWhenEveryWorkerSnapshotIsMissing() {
        LocalDate date = LocalDate.of(2026, 7, 4);
        DailyWorkProgressResponse missing = DailyWorkProgressResponse
                .hidden("WORKER", date)
                .withUpdating(true);

        DailyWorkProgressResponse team = service.aggregateTeamProgressResponses(
                List.of(missing, missing),
                List.of(1L, 2L),
                date,
                "WORKER_TEAM"
        );

        assertFalse(team.visible());
        assertTrue(team.updating());
        assertEquals(0, team.percent());
        assertFalse(team.reached100());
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
    void endOfDayProgressKeepsWorkCompletedBeforeCutoffEvenWithFutureAvailability() {
        NamedParameterJdbcTemplate localJdbc = mock(NamedParameterJdbcTemplate.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (!sql.contains("completed_items")) {
                return List.of();
            }
            LocalDate date = LocalDate.of(2026, 7, 17);
            return List.of(
                    completedItem(7L, 1L, date.atTime(21, 50), date.atTime(21, 50), date.atTime(23, 30)),
                    completedItem(7L, 2L, date.atTime(22, 20), date.atTime(22, 20), date.atTime(23, 40)),
                    completedItem(7L, 3L, date.plusDays(2).atTime(10, 0), date.plusDays(2).atTime(10, 0),
                            date.atTime(18, 54))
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

        assertEquals(2, progress.completed());
        assertEquals(2, progress.total());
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
                        "added_at", Timestamp.valueOf(date.atTime(12, 0))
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
        when(localJdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenReturn(List.of());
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
        verify(localJdbc).update(updateSql.capture(), any(MapSqlParameterSource.class));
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
                "added_at", Timestamp.valueOf(openedAt)
        );
    }
}
