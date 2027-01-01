package com.hunt.otziv.common_billing.service;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.client_messages.api.ClientMessageDelivery;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class CommonInvoiceMessageWorker {
    private final CommonInvoiceMessageQueue queue;
    private final CommonInvoiceDeliveryService invoices;
    private final ClientMessageDelivery delivery;
    /** Autoresponder admission for automatic reminders (field-injected; absent in narrow tests). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hunt.otziv.client_messages.api.BackgroundDispatchBudget dispatchBudget;

    @Scheduled(fixedDelayString = "${common-billing.message-queue-delay-ms:5000}", scheduler = "commonInvoiceMessageScheduler")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void tick() {
        if (StaffCalendar.todayOff()) return;
        for (int i = 0; i < 5; i++) {
            var next = queue.claim();
            if (next.isEmpty()) return;
            var claim = next.get();
            try {
                var prepared = queue.snapshot(claim.operationId());
                ClientMessageSendResult result;
                boolean paused = false;
                java.time.LocalDateTime retryAt = null;
                if (!claim.mayDispatch()) {
                    // A restarted or timed-out claim can only consult an existing receipt.
                    result = delivery.recordedOutcome(claim.operationId());
                    if (result == null || (!result.sent() && !ClientMessageDelivery.isKnownUnsent(result))) {
                        result = delivery.recoverRecordedOutcomeFromChat(claim.operationId(), queue.preparedAt(claim.operationId()));
                    }
                } else if (StaffCalendar.todayOff()) {
                    paused = true;
                    result = ClientMessageSendResult.failed("staff_day_off", "Delivery deferred until a working day");
                } else if (!invoices.messageDeliveryEnabled()
                        || (prepared.automaticRecovery() && !invoices.invoiceRecoveryEnabled())) {
                    paused = true;
                    result = ClientMessageSendResult.failed("live_disabled", "Delivery paused");
                } else if (!invoices.queuedMessageMayDispatch(prepared)) {
                    // Business state changed. Hold for review; never send obsolete billing text.
                    result = ClientMessageSendResult.failed("invoice_changed", "Delivery requires review");
                } else {
                    var admission = automaticMessageAdmission(prepared);
                    if (admission != null && !admission.allowed()) {
                        // Pause, master switch, business window, shared daily limit or interval:
                        // keep the frozen message queued and retry later; nothing was sent. Come back exactly
                        // when the autoresponder names the next free slot: a fixed five-minute recheck lost every
                        // slot to the ordinary autoresponder, which takes each one as soon as it opens.
                        paused = true;
                        retryAt = admission.nextAttemptAt();
                        result = ClientMessageSendResult.failed(admission.code(), admission.reason());
                    } else {
                        queue.markDispatchStarted(claim);
                        result = invoices.sendPreparedPaymentMessage(prepared);
                    }
                }
                invoices.finishQueuedMessage(claim, prepared, result, paused, retryAt);
            } catch (RuntimeException failure) {
                // Leave the lease/barrier committed. Recovery is receipt-only after expiry.
                log.warn("Common invoice delivery held: invoiceId={}, errorType={}", claim.invoiceId(), failure.getClass().getSimpleName());
            }
        }
    }

    private boolean carriedAcrossDayOff(String operationId) {
        if (StaffCalendar.daysOff().isEmpty()) return false;
        var created = queue.preparedAt(operationId);
        if (created == null) return true;
        var today = StaffCalendar.today();
        return StaffCalendar.daysOff().stream().anyMatch(day ->
                !day.isBefore(created.toLocalDate()) && !day.isAfter(today));
    }

    private com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Admission automaticMessageAdmission(
            PreparedCommonInvoiceMessage prepared) {
        if (prepared == null || prepared.alreadyConfirmed() || prepared.invoiceId() == null) return null;
        boolean repricing = prepared.badReviewNotice();
        if (!repricing && !prepared.automaticRecovery()) {
            if (!prepared.reminder()) return null;
            // A manual reminder normally goes out immediately. Once carried across a staff
            // holiday it is background work, including on every later retry of the same ID.
            if (prepared.manual() && !carriedAcrossDayOff(prepared.operationId())) return null;
        }
        if (dispatchBudget == null) return new com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Admission(
                false, "automation_paused", "Правила автоответчика недоступны", null);
        return dispatchBudget.reserveForSender(
                prepared.automaticRecovery() ? com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Purpose.INVOICE_RECOVERY
                        : prepared.reminder() ? com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Purpose.PAYMENT_REMINDER
                        : com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Purpose.BAD_REVIEW_INVOICE,
                "COMMON_INVOICE",
                prepared.invoiceId(),
                prepared.chatCompany(),
                prepared.managerClientId()
        );
    }
}
