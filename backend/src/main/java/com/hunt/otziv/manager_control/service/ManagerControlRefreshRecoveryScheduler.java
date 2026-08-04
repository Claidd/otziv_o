package com.hunt.otziv.manager_control.service;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class ManagerControlRefreshRecoveryScheduler {

    private static final String LEASE_NAME = "manager-control-refresh-recovery";

    private final ManagerControlRefreshService refreshService;
    private final SchedulerLeaseService schedulerLeaseService;

    @Scheduled(
            fixedDelayString = "${manager-control.refresh.recovery-delay:PT30S}",
            initialDelayString = "${manager-control.refresh.recovery-initial-delay:PT1M}"
    )
    public void recover() {
        refreshService.observeQueueHealth();
        if (!refreshService.isEnabled()) {
            return;
        }
        Optional<Lease> lease = schedulerLeaseService.tryAcquire(LEASE_NAME, Duration.ofSeconds(20));
        if (lease.isEmpty()) {
            return;
        }
        try {
            int queued = refreshService.recoverPending();
            if (queued > 0) {
                log.info("MANAGER_CONTROL_REFRESH_RECOVERED count={}", queued);
            }
        } catch (RuntimeException exception) {
            log.error(
                    "MANAGER_CONTROL_REFRESH_RECOVERY_FAILED failureType={}",
                    exception.getClass().getSimpleName()
            );
        } finally {
            schedulerLeaseService.release(lease.get());
        }
    }
}
