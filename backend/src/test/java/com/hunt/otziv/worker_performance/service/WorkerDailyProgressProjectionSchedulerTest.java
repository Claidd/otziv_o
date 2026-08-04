package com.hunt.otziv.worker_performance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import com.hunt.otziv.worker_performance.service.StaffDailyProgressService.WorkerProgressSubject;
import com.hunt.otziv.worker_performance.service.WorkerDailyProgressProjectionStore.Coverage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class WorkerDailyProgressProjectionSchedulerTest {

    @Test
    void startupTickUsesIrkutskDateLeaseAndBoundedProjection() {
        WorkerDailyProgressProjectionStore store = mock(WorkerDailyProgressProjectionStore.class);
        StaffDailyProgressService progress = mock(StaffDailyProgressService.class);
        SchedulerLeaseService leases = mock(SchedulerLeaseService.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Clock clock = Clock.fixed(Instant.parse("2026-08-03T16:01:00Z"), ZoneOffset.UTC);
        Lease lease = new Lease("worker-progress-current-day", "owner", 1L);
        LocalDate irkutskDate = LocalDate.of(2026, 8, 4);
        List<WorkerProgressSubject> subjects = List.of(
                new WorkerProgressSubject(7L, 70L, "worker-a"),
                new WorkerProgressSubject(9L, 90L, "worker-b")
        );
        when(leases.tryAcquire("worker-progress-current-day", Duration.ofMinutes(2)))
                .thenReturn(Optional.of(lease));
        when(store.findCurrentCandidates(eq(irkutskDate), eq(100), eq(Duration.ofMinutes(2))))
                .thenReturn(subjects);
        when(store.currentCoverage(irkutskDate, Duration.ofMinutes(2)))
                .thenReturn(new Coverage(2, 0, 0, 1));
        WorkerDailyProgressProjectionScheduler scheduler = new WorkerDailyProgressProjectionScheduler(
                store,
                progress,
                leases,
                registry,
                clock
        );

        scheduler.projectCurrentDay();

        verify(progress).materializeDailySnapshots(subjects, irkutskDate);
        verify(leases).release(lease);
        assertThat(scheduler.currentProgressDate()).isEqualTo(irkutskDate);
        assertThat(registry.get("otziv.worker_progress.snapshot.ready").gauge().value()).isEqualTo(1.0d);
        assertThat(registry.get("otziv.worker_progress.snapshot.coverage_ratio").gauge().value())
                .isEqualTo(1.0d);
    }

    @Test
    void replicaWithoutLeaseDoesNotReadCandidatesOrMaterialize() {
        WorkerDailyProgressProjectionStore store = mock(WorkerDailyProgressProjectionStore.class);
        StaffDailyProgressService progress = mock(StaffDailyProgressService.class);
        SchedulerLeaseService leases = mock(SchedulerLeaseService.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Clock clock = Clock.fixed(Instant.parse("2026-08-04T04:00:00Z"), ZoneOffset.UTC);
        LocalDate date = LocalDate.of(2026, 8, 4);
        when(store.currentCoverage(date, Duration.ofMinutes(2)))
                .thenReturn(new Coverage(2, 0, 0, 15));
        when(leases.tryAcquire("worker-progress-current-day", Duration.ofMinutes(2)))
                .thenReturn(Optional.empty());
        WorkerDailyProgressProjectionScheduler scheduler = new WorkerDailyProgressProjectionScheduler(
                store,
                progress,
                leases,
                registry,
                clock
        );

        scheduler.projectCurrentDay();

        verify(store).currentCoverage(date, Duration.ofMinutes(2));
        verify(store, never()).findCurrentCandidates(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(progress, never()).materializeDailySnapshots(any(), any());
        assertThat(registry.get("otziv.worker_progress.snapshot.ready").gauge().value()).isEqualTo(1.0d);
        assertThat(registry.get("otziv.worker_progress.snapshot.max_lag_seconds").gauge().value())
                .isEqualTo(15.0d);
    }

    @Test
    void unavailableDatabaseHealthFailsClosedBeforeLeaseAcquisition() {
        WorkerDailyProgressProjectionStore store = mock(WorkerDailyProgressProjectionStore.class);
        StaffDailyProgressService progress = mock(StaffDailyProgressService.class);
        SchedulerLeaseService leases = mock(SchedulerLeaseService.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Clock clock = Clock.fixed(Instant.parse("2026-08-04T04:00:00Z"), ZoneOffset.UTC);
        LocalDate date = LocalDate.of(2026, 8, 4);
        when(store.currentCoverage(date, Duration.ofMinutes(2)))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        WorkerDailyProgressProjectionScheduler scheduler = new WorkerDailyProgressProjectionScheduler(
                store,
                progress,
                leases,
                registry,
                clock
        );

        scheduler.projectCurrentDay();

        verify(leases, never()).tryAcquire(any(), any());
        verify(progress, never()).materializeDailySnapshots(any(), any());
        assertThat(registry.get("otziv.worker_progress.snapshot.missing_current").gauge().value())
                .isEqualTo(-1.0d);
        assertThat(registry.get("otziv.worker_progress.snapshot.coverage_ratio").gauge().value())
                .isEqualTo(-1.0d);
        assertThat(registry.get("otziv.worker_progress.snapshot.ready").gauge().value()).isZero();
    }

    @Test
    void failingBatchIsSplitSoOneWorkerCannotBlockTheOthers() {
        WorkerDailyProgressProjectionStore store = mock(WorkerDailyProgressProjectionStore.class);
        StaffDailyProgressService progress = mock(StaffDailyProgressService.class);
        SchedulerLeaseService leases = mock(SchedulerLeaseService.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Clock clock = Clock.fixed(Instant.parse("2026-08-04T04:00:00Z"), ZoneOffset.UTC);
        LocalDate date = LocalDate.of(2026, 8, 4);
        Lease lease = new Lease("worker-progress-current-day", "owner", 2L);
        List<WorkerProgressSubject> subjects = List.of(
                new WorkerProgressSubject(1L, 11L, "a"),
                new WorkerProgressSubject(2L, 22L, "b")
        );
        when(leases.tryAcquire("worker-progress-current-day", Duration.ofMinutes(2)))
                .thenReturn(Optional.of(lease));
        when(store.findCurrentCandidates(date, 100, Duration.ofMinutes(2))).thenReturn(subjects);
        when(store.currentCoverage(date, Duration.ofMinutes(2))).thenReturn(new Coverage(2, 1, 0, 0));
        AtomicInteger singletonAttempts = new AtomicInteger();
        doAnswer(invocation -> {
            List<?> batch = invocation.getArgument(0);
            if (batch.size() > 1) {
                throw new IllegalStateException("batch failure");
            }
            singletonAttempts.incrementAndGet();
            return 1;
        }).when(progress).materializeDailySnapshots(any(), eq(date));
        WorkerDailyProgressProjectionScheduler scheduler = new WorkerDailyProgressProjectionScheduler(
                store,
                progress,
                leases,
                registry,
                clock
        );

        scheduler.projectCurrentDay();

        assertThat(singletonAttempts).hasValue(2);
        assertThat(registry.get("otziv.worker_progress.snapshot.coverage_ratio").gauge().value())
                .isEqualTo(0.5d);
        verify(leases).release(lease);
    }

    @Test
    void systemicDatabaseFailureIsNotRecursivelyMultiplied() {
        WorkerDailyProgressProjectionStore store = mock(WorkerDailyProgressProjectionStore.class);
        StaffDailyProgressService progress = mock(StaffDailyProgressService.class);
        SchedulerLeaseService leases = mock(SchedulerLeaseService.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        LocalDate date = LocalDate.of(2026, 8, 4);
        Lease lease = new Lease("worker-progress-current-day", "owner", 3L);
        List<WorkerProgressSubject> subjects = List.of(
                new WorkerProgressSubject(1L, 11L, "a"),
                new WorkerProgressSubject(2L, 22L, "b")
        );
        when(leases.tryAcquire("worker-progress-current-day", Duration.ofMinutes(2)))
                .thenReturn(Optional.of(lease));
        when(store.findCurrentCandidates(date, 100, Duration.ofMinutes(2))).thenReturn(subjects);
        when(store.currentCoverage(date, Duration.ofMinutes(2))).thenReturn(Coverage.empty());
        org.mockito.Mockito.doThrow(new DataAccessResourceFailureException("database unavailable"))
                .when(progress).materializeDailySnapshots(subjects, date);
        WorkerDailyProgressProjectionScheduler scheduler = new WorkerDailyProgressProjectionScheduler(
                store,
                progress,
                leases,
                registry,
                Clock.fixed(Instant.parse("2026-08-04T04:00:00Z"), ZoneOffset.UTC)
        );

        scheduler.projectCurrentDay();

        verify(progress, times(1)).materializeDailySnapshots(subjects, date);
        assertThat(registry.get("otziv.worker_progress.snapshot.failures").counter().count())
                .isEqualTo(1.0d);
        verify(leases).release(lease);
    }
}
