package com.hunt.otziv.payments.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * «Требует решения»: every waiting payment matter, oldest first, and whether the list was cut at its limit.
 * {@code autoConfirming} are marked manual payments still inside their objection window: nobody has to act,
 * they confirm themselves at {@code deadlineAt}, nearest first. They are kept apart from {@code items} so a
 * client that only knows {@code items} never presents them as a decision to make.
 */
public record BankAttentionResponse(
        List<BankAttentionItemResponse> items,
        boolean truncated,
        LocalDateTime checkedAt,
        List<BankAttentionItemResponse> autoConfirming
) {
}
