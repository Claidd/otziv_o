package com.hunt.otziv.worker_performance.service;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.config.settings.service.AppSettingService;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class StaffTaskDeadlinesTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 31);
    private static final LocalTime END = LocalTime.of(23, 59, 59, 999_999_000);
    private static final LocalDate BACK = StaffCalendar.nextWorkingDate(DAY.plusDays(1));

    private StaffTaskDeadlines policy(LocalDate date, boolean enabled) {
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.getBoolean("workload.shadow.observation-enabled", true)).thenReturn(enabled);
        when(settings.getString("workload.shadow.shift-end", "")).thenReturn("22:00");
        when(settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22)).thenReturn(22);
        return new StaffTaskDeadlines(settings, date);
    }

    @ParameterizedTest
    @CsvSource({"NEW,order", "CORRECTION,order", "PUBLISH,review_publish",
            "NAGUL,review_nagul", "BAD,bad_task", "RECOVERY,recovery_task"})
    void lateTaskExcludedOnceAndDueByEndOfNextWorkingDay(String section, String type) {
        for (LocalDate date : new LocalDate[]{DAY, BACK}) {
            var p = policy(date, true);
            var added = DAY.atTime(21, 14);
            p.record(7, DAY, section, section + ":23", section + ":27:time", "LATE", added, added.plusMinutes(1));
            long item = "NEW".equals(section) ? 27 : 23;
            var window = p.timing(7, type, item, DAY.atTime(10, 0), added);
            assertThat(window.deferred()).isEqualTo(date.equals(DAY));
            assertThat(window.due()).isEqualTo(BACK.atTime(END));
            assertThat(window.due()).isAfter(BACK.atTime(22, 0)).isBefore(BACK.plusDays(1).atStartOfDay());
        }
    }

    @Test
    void takesRealOrderIdFromCohortAndHonorsPartialCompletion() {
        var p = policy(DAY, true);
        var at = DAY.atTime(21, 27);
        p.record(7, DAY, "NEW", "NEW:20", "NEW:71:time", "LATE", null, at.plusMinutes(1));
        assertThat(p.timing(7, "order", 71, at, at).due()).isEqualTo(BACK.atTime(END));
        assertThat(p.timing(7, "order", 71, at, at).deferred()).isTrue();
        assertThat(p.timing(7, "order", 20, at, at).deferred()).isFalse();
        assertThat(p.timing(8, "order", 71, at, at).deferred()).isFalse();
        p.record(7, DAY, "NEW", "NEW:21", "NEW:71:time", "MANDATORY", null, at.plusMinutes(4));
        assertThat(p.timing(7, "order", 71, at, at).deferred()).isFalse();
        assertThat(p.timing(7, "order", 71, at, at).due()).isEqualTo(DAY.atTime(END));
    }

    @Test
    void exactlyAtCutoffBeforeNextObservation() {
        var p = policy(DAY, true);
        var at = DAY.atTime(22, 0);
        assertThat(p.timing(7, "order", 1, at, at).due()).isEqualTo(BACK.atTime(END));
        assertThat(p.timing(7, "review_publish", 1, at, at).due()).isEqualTo(BACK.atTime(END));
        assertThat(p.timing(7, "review_publish", 1, at.minusSeconds(1), at.minusSeconds(1)).due())
                .isEqualTo(DAY.atTime(END));
        assertThat(policy(DAY, false).timing(7, "order", 1, at, at).deferred()).isFalse();
    }

    @Test
    void lateCorrectionDoesNotExcuseAnotherEpisodeOrOldDebt() {
        var p = policy(DAY, true);
        var at = DAY.atTime(20, 0);
        p.record(7, DAY, "CORRECTION", "CORRECTION:51:20261231200000000000", null, "LATE", null, at);
        assertThat(p.timing(7, "order", 51, at, at).due()).isEqualTo(BACK.atTime(END));
        assertThat(p.timing(7, "order", 51, at.plusHours(1), at.plusHours(1)).deferred()).isFalse();
        assertThat(p.timing(7, "order", 51, at.minusDays(1), at.minusDays(1)).due())
                .isEqualTo(DAY.minusDays(1).atTime(END));
    }

    @Test
    void futureWalkKeepsItsOriginalDeadlineAndDoesNotEnterTodaysGoal() {
        var p = policy(DAY, true);
        var future = BACK.plusDays(9).atTime(10, 0);
        p.record(7, DAY, "NAGUL", "NAGUL:51", "NAGUL:30:time", "LATE", null, DAY.atTime(23, 5));
        var walk = p.timing(7, "review_nagul", 51, future, future);
        assertThat(walk.deferred()).isTrue();
        assertThat(walk.due()).isEqualTo(future.toLocalDate().atTime(END));
        assertThat(p.timing(7, "review_publish", 51, future, future).deferred()).isFalse();
    }

    @Test
    void onlyAProvenReopeningCanRestartAnOldDeadline() {
        var p = policy(DAY, true);
        var old = DAY.minusDays(5).atTime(16, 0);
        var again = DAY.atTime(23, 29);
        p.record(7, DAY, "PUBLISH", "PUBLISH:71", null, "LATE", again, again.plusMinutes(1));
        p.record(7, DAY, "PUBLISH", "PUBLISH:72", null, "LATE", old, again.plusMinutes(1));
        assertThat(p.timing(7, "review_publish", 71, old, old).deferred()).isTrue();
        assertThat(p.timing(7, "review_publish", 71, old, old).due()).isEqualTo(BACK.atTime(END));
        assertThat(p.timing(7, "review_publish", 71, old, old, again.minusHours(1)).due())
                .isEqualTo(old.toLocalDate().atTime(END));
        assertThat(p.timing(7, "review_publish", 72, old, old).due()).isEqualTo(old.toLocalDate().atTime(END));
    }

    @Test
    void capacityDecisionBeforeCutoffSurvivesDelayedLifecycleObservation() {
        var p = policy(BACK, true);
        var at = DAY.atTime(21, 45);
        p.record(7, DAY, "PUBLISH", "PUBLISH:75", null, "LATE", at, at.plusSeconds(3));
        assertThat(p.timing(7, "review_publish", 75, DAY.atTime(10, 0), at.plusSeconds(12)).due())
                .isEqualTo(BACK.atTime(END));
    }
}
