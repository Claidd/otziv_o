package com.hunt.otziv.p_products.worker_flow.service;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.u_users.repository.WorkerRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class WorkerPublicationGateReconciliationScheduler {

    private final WorkerRepository workerRepository;
    private final WorkerPublicationGateService gateService;
    private final SchedulerLeaseService schedulerLeaseService;

    @Value("${worker.publication-gate.reconcile-batch-size:10}")
    private int configuredBatchSize = 10;

    @Scheduled(
            fixedDelayString = "${worker.publication-gate.reconcile-delay:PT2M}",
            initialDelayString = "${worker.publication-gate.reconcile-initial-delay:PT30S}"
    )
    public void reconcile() {
        Optional<Lease> lease = schedulerLeaseService.tryAcquire(
                "worker-publication-gate-reconcile",
                Duration.ofMinutes(30)
        );
        if (lease.isEmpty()) {
            return;
        }
        try {
            int batchSize = Math.max(1, Math.min(50, configuredBatchSize));
            long workerCount = workerRepository.countActiveWorkersForGateReconciliation();
            long pageCount = Math.max(1L, (workerCount + batchSize - 1L) / batchSize);
            int pageNumber = (int) Math.min(
                    Integer.MAX_VALUE,
                    Math.floorMod(lease.get().fencingToken() - 1L, pageCount)
            );
            List<Long> workerIds = workerRepository.findActiveWorkerIdsForGateReconciliation(
                    PageRequest.of(pageNumber, batchSize)
            );
            if (workerIds == null) {
                return;
            }
            for (Long workerId : workerIds) {
                Worker worker = workerId == null ? null : Worker.builder().id(workerId).build();
                try {
                    gateService.synchronizeWorker(worker);
                } catch (RuntimeException failure) {
                    log.warn(
                            "Worker publication gate reconciliation failed for workerId={}",
                            worker == null ? null : worker.getId(),
                            failure
                    );
                }
            }
        } finally {
            schedulerLeaseService.release(lease.get());
        }
    }
}
