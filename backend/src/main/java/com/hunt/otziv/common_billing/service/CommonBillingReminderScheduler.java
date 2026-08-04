package com.hunt.otziv.common_billing.service;

import com.hunt.otziv.scheduler.SchedulerLeaseService;
import com.hunt.otziv.scheduler.SchedulerLeaseService.Lease;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class CommonBillingReminderScheduler {

    private final CommonBillingService commonBillingService;
    private final SchedulerLeaseService schedulerLeaseService;
    private final AtomicLong quarantinedDuplicateAccounts = new AtomicLong(-1L);

    public CommonBillingReminderScheduler(
            CommonBillingService commonBillingService,
            SchedulerLeaseService schedulerLeaseService,
            MeterRegistry meterRegistry
    ) {
        this.commonBillingService = commonBillingService;
        this.schedulerLeaseService = schedulerLeaseService;
        Gauge.builder(
                        "otziv.common_billing.duplicate_reconciliation.quarantined",
                        quarantinedDuplicateAccounts,
                        AtomicLong::get
                )
                .description("Duplicate billing accounts currently deferred after deterministic failures; -1 means unavailable")
                .register(meterRegistry);
    }

    @Value("${common-billing.board-reconcile.batch-size:10}")
    private int configuredBoardReconcileBatchSize = 10;

    @Scheduled(
            fixedDelayString = "${common-billing.board-reconcile.fixed-delay:PT2M}",
            initialDelayString = "${common-billing.board-reconcile.initial-delay:PT45S}"
    )
    public void reconcileManagerBoardState() {
        observeQuarantineHealth();
        Optional<Lease> lease = schedulerLeaseService.tryAcquire(
                "common-billing-manager-board-reconcile",
                Duration.ofMinutes(30)
        );
        if (lease.isEmpty()) {
            return;
        }
        try {
            CommonBillingService.BoardReconciliationResult result =
                    commonBillingService.reconcileManagerBoardState(
                            Math.max(1, Math.min(50, configuredBoardReconcileBatchSize)),
                            Math.max(0L, lease.get().fencingToken() - 1L)
                    );
            quarantinedDuplicateAccounts.set(result.quarantinedDuplicateAccounts());
            if (result.normalizedAccounts() > 0 || result.refreshedInvoices() > 0) {
                log.info(
                        "Common billing board reconciled: normalizedAccounts={}, refreshedInvoices={}",
                        result.normalizedAccounts(),
                        result.refreshedInvoices()
                );
            }
        } catch (RuntimeException failure) {
            quarantinedDuplicateAccounts.set(-1L);
            log.error("Common billing board reconciliation failed", failure);
        } finally {
            schedulerLeaseService.release(lease.get());
        }
    }

    private void observeQuarantineHealth() {
        try {
            long count = commonBillingService.quarantinedDuplicateAccountCount();
            quarantinedDuplicateAccounts.set(Math.max(-1L, count));
        } catch (RuntimeException failure) {
            quarantinedDuplicateAccounts.set(-1L);
            log.warn(
                    "Common billing quarantine health check failed; failureType={}",
                    failure.getClass().getSimpleName()
            );
        }
    }

    @Scheduled(fixedDelayString = "${common-billing.reminders.fixed-delay:PT5M}")
    public void sendDueReminders() {
        int sent = commonBillingService.sendDueReminders(20);
        if (sent > 0) {
            log.info("Common billing reminders sent: {}", sent);
        }
    }

    @Scheduled(fixedDelayString = "${common-billing.unsent-invoices.fixed-delay:PT5M}")
    public void sendUnsentInvoices() {
        int sent = commonBillingService.sendUnsentActionInvoices(20);
        if (sent > 0) {
            log.info("Common billing unsent invoices sent: {}", sent);
        }
    }

    @Scheduled(fixedDelayString = "${common-billing.payment-cancel.fixed-delay:PT1M}")
    public void cancelArchivedPaymentRefs() {
        int canceled = commonBillingService.cancelPendingArchivedPayments(20);
        if (canceled > 0) {
            log.info("Common billing archived payment cancel attempts: {}", canceled);
        }
    }

    @Scheduled(
            fixedDelayString = "${common-billing.company-reconcile.fixed-delay:PT1M}",
            initialDelayString = "${common-billing.company-reconcile.initial-delay:PT30S}"
    )
    public void reconcilePendingCompanyLinks() {
        int reconciled = commonBillingService.reconcilePendingCompanyLinks(20);
        if (reconciled > 0) {
            log.info("Common billing company links reconciled: {}", reconciled);
        }
    }
}
