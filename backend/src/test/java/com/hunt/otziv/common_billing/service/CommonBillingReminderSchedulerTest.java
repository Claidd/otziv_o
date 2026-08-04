package com.hunt.otziv.common_billing.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class CommonBillingReminderSchedulerTest {

    @Test
    void boardReconciliationRunsAsBoundedBatchInsideLongCrossNodeLease() {
        CommonBillingService billingService = mock(CommonBillingService.class);
        SchedulerLeaseService leaseService = mock(SchedulerLeaseService.class);
        Lease lease = new Lease("common-billing-manager-board-reconcile", "owner", 3L);
        when(leaseService.tryAcquire(
                "common-billing-manager-board-reconcile",
                Duration.ofMinutes(30)
        )).thenReturn(Optional.of(lease));
        when(billingService.reconcileManagerBoardState(10, 2L))
                .thenReturn(new CommonBillingService.BoardReconciliationResult(1, 10, 2));
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        CommonBillingReminderScheduler scheduler = new CommonBillingReminderScheduler(
                billingService,
                leaseService,
                meterRegistry
        );

        scheduler.reconcileManagerBoardState();

        verify(billingService).reconcileManagerBoardState(10, 2L);
        verify(leaseService).release(lease);
        org.assertj.core.api.Assertions.assertThat(meterRegistry.get(
                "otziv.common_billing.duplicate_reconciliation.quarantined"
        ).gauge().value()).isEqualTo(2.0d);
    }

    @Test
    void replicaWithoutLeaseStillPublishesDatabaseQuarantineHealth() {
        CommonBillingService billingService = mock(CommonBillingService.class);
        SchedulerLeaseService leaseService = mock(SchedulerLeaseService.class);
        when(billingService.quarantinedDuplicateAccountCount()).thenReturn(3L);
        when(leaseService.tryAcquire(
                "common-billing-manager-board-reconcile",
                Duration.ofMinutes(30)
        )).thenReturn(Optional.empty());
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        CommonBillingReminderScheduler scheduler = new CommonBillingReminderScheduler(
                billingService,
                leaseService,
                meterRegistry
        );

        scheduler.reconcileManagerBoardState();

        verify(billingService).quarantinedDuplicateAccountCount();
        verify(billingService, never()).reconcileManagerBoardState(
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyLong()
        );
        org.assertj.core.api.Assertions.assertThat(meterRegistry.get(
                "otziv.common_billing.duplicate_reconciliation.quarantined"
        ).gauge().value()).isEqualTo(3.0d);
    }

    @Test
    void reconciliationFailureResetsQuarantineHealthToUnknown() {
        CommonBillingService billingService = mock(CommonBillingService.class);
        SchedulerLeaseService leaseService = mock(SchedulerLeaseService.class);
        Lease lease = new Lease("common-billing-manager-board-reconcile", "owner", 4L);
        when(billingService.quarantinedDuplicateAccountCount()).thenReturn(0L);
        when(leaseService.tryAcquire(
                "common-billing-manager-board-reconcile",
                Duration.ofMinutes(30)
        )).thenReturn(Optional.of(lease));
        when(billingService.reconcileManagerBoardState(10, 3L))
                .thenThrow(new IllegalStateException("database unavailable"));
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        CommonBillingReminderScheduler scheduler = new CommonBillingReminderScheduler(
                billingService,
                leaseService,
                meterRegistry
        );

        scheduler.reconcileManagerBoardState();

        verify(leaseService).release(lease);
        org.assertj.core.api.Assertions.assertThat(meterRegistry.get(
                "otziv.common_billing.duplicate_reconciliation.quarantined"
        ).gauge().value()).isEqualTo(-1.0d);
    }
}
