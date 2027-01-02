package com.hunt.otziv.common_billing.service;

import com.hunt.otziv.client_messages.api.ClientMessageDelivery;
import com.hunt.otziv.common_billing.model.CommonInvoice;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import static com.hunt.otziv.common_billing.service.CommonInvoiceInitializationService.MESSAGE_SEND_IN_PROGRESS;

/** Retire only the current, provably undispatched reminder of an already delivered invoice. */
@Component
@RequiredArgsConstructor
@Slf4j
class CommonInvoiceWaitingReminders {
    private final CommonInvoiceMessageQueue queue;
    private final ClientMessageDelivery delivery;

    boolean automatic(CommonInvoice invoice) {
        return eligible(invoice, false);
    }

    private boolean eligible(CommonInvoice invoice, boolean recordingPayment) {
        if (invoice == null || invoice.getId() == null || invoice.isPaymentMessageConfirmed() || invoice.getSentAt() == null
                || !"REMINDER".equals(invoice.getPaymentMessageOperationKind())
                || !MESSAGE_SEND_IN_PROGRESS.equals(Objects.toString(invoice.getLastError(), "").trim())) {
            return false;
        }
        String operation = invoice.getPaymentMessageOperationId();
        if (operation == null || operation.isBlank() || !queue.isWaitingUndispatched(invoice.getId(), operation)) {
            return false;
        }
        try {
            var prepared = queue.snapshot(operation);
            return operation.equals(prepared.operationId()) && invoice.getId().equals(prepared.invoiceId())
                    && prepared.reminder() && !prepared.paymentRouteChanged() && !prepared.reviewedUpdate()
                    && !prepared.alreadyConfirmed() && !prepared.badReviewNotice() && !prepared.automaticRecovery()
                    && (!prepared.manual() || (recordingPayment && delivery.hasNoRecordedOperation(operation)));
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    boolean retireAutomatic(CommonInvoice invoice, String reason) {
        return automatic(invoice) && retire(invoice, reason);
    }

    void retireForPayment(CommonInvoice invoice, String reason) {
        if (eligible(invoice, true)) {
            retire(invoice, reason);
        }
    }

    // The caller owns the invoice lock. The update rechecks the lease and dispatch barrier
    // in the same transaction as the payment, including a rollback if attribution fails.
    private boolean retire(CommonInvoice invoice, String reason) {
        String operation = invoice.getPaymentMessageOperationId();
        if (!queue.retireWaitingUndispatched(invoice.getId(), operation, reason)) return false;
        invoice.setPaymentMessageOperationId(null);
        invoice.setPaymentMessageOperationKind(null);
        invoice.setPaymentMessageConfirmed(false);
        invoice.setPaymentMessageChannel(null);
        invoice.setLastError(null);
        log.info("Waiting common invoice reminder retired: invoiceId={}, operationId={}, reason={}",
                invoice.getId(), operation, reason);
        return true;
    }
}
