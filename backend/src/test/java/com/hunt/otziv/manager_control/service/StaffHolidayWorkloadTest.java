package com.hunt.otziv.manager_control.service;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.manager_daily_summary.service.ManagerDailySummaryService;
import com.hunt.otziv.manager_daily_summary.service.ManagerDebtTaskDetailsService;
import com.hunt.otziv.p_products.board.service.WorkerOverdueOrdersQuery;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.worker_performance.service.StaffDailyProgressService;
import com.hunt.otziv.workload_shadow.service.WorkloadShadowProjectionService;
import com.hunt.otziv.workload_shadow.service.WorkloadShadowProgressReadService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StaffHolidayWorkloadTest {
    @Test
    void noCarryOverOrDailyControlOnEachOfTheSixDays() {
        try (var calendar = mockStatic(StaffCalendar.class, CALLS_REAL_METHODS)) {
            checkDays(calendar);
        }
    }

    private void checkDays(org.mockito.MockedStatic<StaffCalendar> calendar) {
        var overdue = mock(WorkerOverdueOrdersQuery.class, CALLS_REAL_METHODS);
        var managers = mock(ManagerControlDailySnapshotWorkflow.class, CALLS_REAL_METHODS);
        var settings = mock(AppSettingService.class);
        when(settings.getBoolean(AppSettingService.WORKER_PROGRESS_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(true);
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class))).thenAnswer(call -> {
            assertFalse(call.<String>getArgument(0).contains(") active_items"), "No carry-over query on days off");
            return List.of();
        });
        var daily = new StaffDailyProgressService(jdbc, settings, mock(WorkloadShadowProgressReadService.class));
        var worker = new StaffDailyProgressService.WorkerProgressSubject(1L, 2L, "Специалист");
        var shadow = mock(WorkloadShadowProjectionService.class, CALLS_REAL_METHODS);
        var manager = mock(Manager.class);
        var queue = mock(ManagerQueueStateService.class, CALLS_REAL_METHODS);
        var reminders = mock(ManagerControlReminderWorkflow.class, CALLS_REAL_METHODS);
        var debts = mock(ManagerDebtTaskDetailsService.class, CALLS_REAL_METHODS);
        var summaries = mock(ManagerDailySummaryService.class, CALLS_REAL_METHODS);
        doReturn("Manager").when(managers).managerName(manager);
        for (int day = 1; day <= 6; day++) {
            var date = LocalDate.of(2027, 1, day);
            calendar.when(() -> StaffCalendar.isDayOff(date)).thenReturn(true);
            calendar.when(() -> StaffCalendar.isDayOff(LocalDate.now())).thenReturn(true);
            assertEquals(0, overdue.query(null, null).total());
            // Existing controls from before activation cannot create reminders or count as debt.
            reminders.runTestModeNotifications(date.atTime(15, 0));
            var state = queue.aggregate(manager, date, date.atTime(15, 0));
            assertFalse(state.enabled());
            assertEquals(0, state.openActionCount());
            assertEquals(0, state.overdueCount());
            assertTrue(debts.tasks(date, List.of(2L, 3L)).isEmpty());
            assertTrue(summaries.summaries(date).isEmpty());
            if (day > 1) assertTrue(summaries.calculate(date, true).isEmpty());
            var view = managers.managerControl(manager, date, null, true, true);
            assertEquals("DAY_OFF", view.dailyControlStatus());
            assertNull(view.dailyControlId());
            assertFalse(view.canCloseDay());
            assertEquals(0, view.actionTotalCount());
            assertEquals(0, view.workloadCount());
            assertEquals(0, view.actionUnansweredRemainingCount());
            var progress = daily.workerProgressBySubjects(List.of(worker), date).get(1L);
            List<?> batches = ReflectionTestUtils.invokeMethod(shadow, "activeBatches",
                    List.of(1L), date, date.atTime(12, 0), null, 3);
            assertEquals(0, progress.active());
            assertEquals(0, progress.total());
            assertEquals(0, progress.totalOverdueCount());
            assertEquals(List.of(), batches);
        }
    }
}
