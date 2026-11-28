package com.hunt.otziv.payments.api;

import java.time.LocalDate;

/** Payment-owned read-only verification inside administrator-authorized invoice reconciliation. */
public interface RecordedOrderPaymentEvidence {
    /** Locks the order, verifies its paid date and unique accounting receipt; never credits or sends. */
    void requireRecordedPayment(long orderId, long amountKopecks, LocalDate paidOn);
}
