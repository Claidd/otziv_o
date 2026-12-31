package com.hunt.otziv.common_billing.service;

import com.hunt.otziv.common.StaffCalendar;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class CommonBillingReminderScheduler {

    private final CommonBillingService commonBillingService;
    private final PaperInvoiceManagerNotificationService paperInvoiceManagerNotificationService;

    @Scheduled(fixedDelayString = "${common-billing.reminders.fixed-delay:PT5M}")
    public void sendDueReminders() {
        if (StaffCalendar.todayOff()) return;
        int sent = commonBillingService.sendDueReminders(20);
        if (sent > 0) {
            log.info("Common billing reminders sent: {}", sent);
        }
    }

    @Scheduled(fixedDelayString = "${common-billing.unsent-invoices.fixed-delay:PT5M}")
    public void sendUnsentInvoices() {
        if (StaffCalendar.todayOff()) return;
        int sent = commonBillingService.sendUnsentActionInvoices(20);
        if (sent > 0) {
            log.info("Common billing unsent invoices sent: {}", sent);
        }
    }

    @Scheduled(
            fixedDelayString = "${common-billing.paper-invoice-manager-notifications.fixed-delay:PT5M}",
            initialDelayString = "${common-billing.paper-invoice-manager-notifications.initial-delay:PT30S}"
    )
    public void notifyManagersAboutPaperInvoices() {
        if (StaffCalendar.todayOff()) return;
        int processed = paperInvoiceManagerNotificationService.notifyPending(50);
        if (processed > 0) {
            log.debug("Common paper invoice manager notifications checked: {}", processed);
        }
    }

    @Scheduled(fixedDelayString = "${common-billing.payment-cancel.fixed-delay:PT1M}")
    public void cancelArchivedPaymentRefs() {
        int canceled = commonBillingService.cancelPendingArchivedPayments(20);
        if (canceled > 0) {
            log.info("Common billing archived payment cancel attempts: {}", canceled);
        }
    }

    @Scheduled(fixedDelayString = "${common-billing.tochka-reconcile.fixed-delay:PT1M}")
    public void reconcileTochkaPaymentRefs() {
        int reconciled = commonBillingService.reconcileTochkaPaymentRefs(20);
        if (reconciled > 0) {
            log.info("Common billing Tochka payment reconciliations: {}", reconciled);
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
