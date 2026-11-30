package com.hunt.otziv.payments.dto;

import java.time.LocalDateTime;

/**
 * One payment matter in «Банк → Требует решения». {@code kind} is OWNER_APPROVAL, SPECIALIST_REVIEW,
 * LINK_RECONCILIATION or CLIENT_REPORTED for a matter that waits for a person, and AUTO_CONFIRMING for a marked
 * manual payment that confirms itself at {@code deadlineAt}; {@code since} is when the wait began.
 * {@code link} is the live journal row of the payment, so the list can show who receives the money and
 * open the same action windows as the journal; it is absent when the row left the live table.
 */
public record BankAttentionItemResponse(
        String kind,
        String title,
        String detail,
        Long orderId,
        String companyTitle,
        String orderStatus,
        Long paymentLinkId,
        Long approvalId,
        Long reviewId,
        Long amountKopecks,
        LocalDateTime since,
        LocalDateTime deadlineAt,
        AdminPaymentLinkResponse link
) {
}
