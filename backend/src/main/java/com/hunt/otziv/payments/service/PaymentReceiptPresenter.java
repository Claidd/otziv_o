package com.hunt.otziv.payments.service;

import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory;
import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Check;
import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Period;
import com.hunt.otziv.payments.dto.PaymentReceiptView;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Receipt facts of a payment for the «Банк» page; nothing here is marked by hand and nothing changes a payment.
 * A bank payment: the bank's cash register sends the fiscal receipt to the payer's e-mail. A card transfer: the
 * picture or document the client sent to the recorded chat after the requisites were issued.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PaymentReceiptPresenter {

    /** A receipt often arrives right after the manager marks the payment. */
    static final Duration AFTER_PAYMENT = Duration.ofHours(2);
    /** Chat text is erased after about a month; an older transfer is not looked up at all. */
    static final Duration READABLE_HISTORY = Duration.ofDays(35);

    private static final Set<PaymentMethod> BANK_METHODS = Set.of(PaymentMethod.BANK_FORM, PaymentMethod.SBP_QR);
    private static final Set<PaymentMethod> CARD_TRANSFER_METHODS =
            Set.of(PaymentMethod.MANUAL_MOBILE_BANK, PaymentMethod.MANUAL_EXTERNAL_LINK);
    private static final Set<PaymentLinkStatus> BANK_PAID = Set.of(PaymentLinkStatus.CONFIRMED);
    /** A transfer that is still expected or was received; a cancelled, failed or returned one has no receipt to look for. */
    private static final Set<PaymentLinkStatus> TRANSFER_EXPECTED_OR_RECEIVED = Set.of(
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT, PaymentLinkStatus.MANUAL_REPORTED,
            PaymentLinkStatus.NEEDS_RECONCILIATION, PaymentLinkStatus.EXPIRED, PaymentLinkStatus.CONFIRMED);

    private final ClientChatFileHistory clientFiles;
    private final PaymentLinkPresenter presenter;

    /** The receipt the bank sends itself; needs no reading and is safe inside any transaction. */
    static PaymentReceiptView bankReceipt(PaymentLink link) {
        if (link == null || !BANK_METHODS.contains(link.getPaymentMethod()) || !BANK_PAID.contains(link.getStatus())) {
            return null;
        }
        String email = link.getPayerEmail() == null ? "" : link.getPayerEmail().trim();
        return email.isEmpty() ? null : PaymentReceiptView.bankEmail(email);
    }

    /**
     * Receipt facts of the given rows by payment link id; a row with nothing to say is absent. The chat is read in
     * one separate read-only transaction, and a failed read leaves the card transfers without the fact instead of
     * failing the page.
     */
    public Map<Long, PaymentReceiptView> receipts(Collection<PaymentLink> links) {
        Map<Long, PaymentReceiptView> result = new HashMap<>();
        if (links == null || links.isEmpty()) {
            return result;
        }
        LocalDateTime now = LocalDateTime.now();
        List<Long> transferIds = new ArrayList<>();
        List<Period> periods = new ArrayList<>();
        for (PaymentLink link : links) {
            if (link == null || link.getId() == null) {
                continue;
            }
            PaymentReceiptView bank = bankReceipt(link);
            if (bank != null) {
                result.put(link.getId(), bank);
                continue;
            }
            Period period = transferPeriod(link, now);
            if (period != null) {
                transferIds.add(link.getId());
                periods.add(period);
            }
        }
        if (periods.isEmpty()) {
            return result;
        }
        final List<Check> checks;
        try {
            checks = clientFiles.latestClientFiles(periods);
        } catch (RuntimeException failure) {
            log.warn("Client files of card transfers were not read: links={}, errorType={}",
                    periods.size(), failure.getClass().getSimpleName());
            return result;
        }
        if (checks == null || checks.size() != periods.size()) {
            return result;
        }
        for (int index = 0; index < checks.size(); index++) {
            Check check = checks.get(index);
            if (check == null || check.outcome() == null) {
                continue;
            }
            switch (check.outcome()) {
                case FILE_FOUND -> result.put(transferIds.get(index),
                        PaymentReceiptView.clientFile(check.fileAt(), check.platform()));
                case NO_FILE -> result.put(transferIds.get(index), PaymentReceiptView.clientNoFile());
                case UNKNOWN -> { }
            }
        }
        return result;
    }

    /** From the moment the requisites were issued until shortly after the payment was marked, or until now. */
    private Period transferPeriod(PaymentLink link, LocalDateTime now) {
        if (!CARD_TRANSFER_METHODS.contains(link.getPaymentMethod())
                || !TRANSFER_EXPECTED_OR_RECEIVED.contains(link.getStatus())
                || link.getCreatedAt() == null) {
            return null;
        }
        Long companyId = presenter.companyId(link);
        if (companyId == null) {
            return null;
        }
        LocalDateTime paid = link.getManualConfirmedAt() != null ? link.getManualConfirmedAt() : link.getPaidAt();
        LocalDateTime to = paid == null ? now : paid.plus(AFTER_PAYMENT);
        if (to.isAfter(now)) {
            to = now;
        }
        if (to.isBefore(link.getCreatedAt()) || to.isBefore(now.minus(READABLE_HISTORY))) {
            return null;
        }
        return new Period(companyId, link.getCreatedAt(), to);
    }
}
