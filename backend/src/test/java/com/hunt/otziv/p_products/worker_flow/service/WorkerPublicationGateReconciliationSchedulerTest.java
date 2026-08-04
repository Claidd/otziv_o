package com.hunt.otziv.p_products.worker_flow.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import com.hunt.otziv.u_users.repository.WorkerRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class WorkerPublicationGateReconciliationSchedulerTest {

    @Test
    void reconciliationUsesBoundedRotatingPageAndLongLease() {
        WorkerRepository repository = mock(WorkerRepository.class);
        WorkerPublicationGateService gateService = mock(WorkerPublicationGateService.class);
        SchedulerLeaseService leaseService = mock(SchedulerLeaseService.class);
        Lease lease = new Lease("worker-publication-gate-reconcile", "owner", 2L);
        when(leaseService.tryAcquire("worker-publication-gate-reconcile", Duration.ofMinutes(30)))
                .thenReturn(Optional.of(lease));
        when(repository.countActiveWorkersForGateReconciliation()).thenReturn(25L);
        when(repository.findActiveWorkerIdsForGateReconciliation(PageRequest.of(1, 10)))
                .thenReturn(List.of(11L, 12L));
        WorkerPublicationGateReconciliationScheduler scheduler =
                new WorkerPublicationGateReconciliationScheduler(repository, gateService, leaseService);

        scheduler.reconcile();

        verify(repository).findActiveWorkerIdsForGateReconciliation(PageRequest.of(1, 10));
        verify(gateService).synchronizeWorker(
                org.mockito.ArgumentMatchers.argThat(worker -> Long.valueOf(11L).equals(worker.getId()))
        );
        verify(gateService).synchronizeWorker(
                org.mockito.ArgumentMatchers.argThat(worker -> Long.valueOf(12L).equals(worker.getId()))
        );
        verify(leaseService).release(lease);
    }
}
