package com.hunt.otziv.payments.service;

import com.hunt.otziv.p_products.api.PaymentAttentionOrderReader;
import com.hunt.otziv.p_products.api.PaymentAttentionOrderReader.OrderLabel;
import com.hunt.otziv.payments.dto.AdminPaymentLinkResponse;
import com.hunt.otziv.payments.dto.BankAttentionItemResponse;
import com.hunt.otziv.payments.dto.BankAttentionResponse;
import com.hunt.otziv.payments.dto.PaymentReceiptView;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApproval;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApprovalStatus;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.SpecialistManualPaymentReview;
import com.hunt.otziv.payments.model.SpecialistManualPaymentReviewStatus;
import com.hunt.otziv.payments.repository.OwnerManualCardPaymentApprovalRepository;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import com.hunt.otziv.payments.repository.SpecialistManualPaymentReviewRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * «Требует решения»: one list of every payment matter waiting for a person, oldest first, so nothing hides
 * behind a counter or below the journal. Read-only; each entry carries the order and, while the payment row is
 * still live, that journal row, so the list opens the same action windows as the journal. Marked manual payments
 * that confirm themselves are returned apart, as {@code autoConfirming}: they are information, not a decision.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankAttentionService {

    static final int LIMIT_PER_KIND = 100;
    static final int CLIENT_REPORTED_AFTER_HOURS = 24;
    static final String AUTO_CONFIRMING = "AUTO_CONFIRMING";

    /** Stopped checks: a person has to compare the recipient's statement. */
    private static final Set<SpecialistManualPaymentReviewStatus> STOPPED = EnumSet.of(
            SpecialistManualPaymentReviewStatus.NEEDS_ATTENTION, SpecialistManualPaymentReviewStatus.DISPUTED);
    /** Open checks that end by themselves when the objection window closes. */
    private static final Set<SpecialistManualPaymentReviewStatus> SELF_CONFIRMING = EnumSet.of(
            SpecialistManualPaymentReviewStatus.PENDING_DELIVERY, SpecialistManualPaymentReviewStatus.WAITING,
            SpecialistManualPaymentReviewStatus.SETTLING, SpecialistManualPaymentReviewStatus.ADMIN_SETTLING);

    private final OwnerManualCardPaymentApprovalRepository approvals;
    private final SpecialistManualPaymentReviewRepository reviews;
    private final PaymentLinkRepository links;
    private final PaymentAttentionOrderReader orders;
    private final PaymentLinkPresenter presenter;
    private final PaymentReceiptPresenter receiptPresenter;

    @Transactional(readOnly = true)
    public BankAttentionResponse attention() {
        LocalDateTime now = LocalDateTime.now();
        PageRequest page = PageRequest.of(0, LIMIT_PER_KIND);
        List<OwnerManualCardPaymentApproval> pendingApprovals = approvals.findByStatusOrderByRequestedAtAscIdAsc(
                OwnerManualCardPaymentApprovalStatus.PENDING, page);
        List<SpecialistManualPaymentReview> stoppedReviews =
                reviews.findByStatusInAndResolvedAtIsNullOrderByRequestedAtAscIdAsc(STOPPED, page);
        List<SpecialistManualPaymentReview> waitingReviews =
                reviews.findByStatusInAndResolvedAtIsNullOrderByRequestedAtAscIdAsc(SELF_CONFIRMING, page);
        List<PaymentLink> reconciliation = links.findAttentionLinks(
                EnumSet.of(PaymentLinkStatus.NEEDS_RECONCILIATION, PaymentLinkStatus.AMOUNT_MISMATCH), page);
        List<PaymentLink> reported = links.findClientReportedBefore(
                now.minusHours(CLIENT_REPORTED_AFTER_HOURS), page);
        boolean truncated = pendingApprovals.size() >= LIMIT_PER_KIND || stoppedReviews.size() >= LIMIT_PER_KIND
                || waitingReviews.size() >= LIMIT_PER_KIND
                || reconciliation.size() >= LIMIT_PER_KIND || reported.size() >= LIMIT_PER_KIND;

        Set<Long> orderIds = new LinkedHashSet<>();
        pendingApprovals.forEach(approval -> orderIds.add(approval.getOrderId()));
        stoppedReviews.forEach(review -> orderIds.add(review.getOrderId()));
        waitingReviews.forEach(review -> orderIds.add(review.getOrderId()));
        reconciliation.forEach(link -> orderIds.add(link.getOrderId()));
        reported.forEach(link -> orderIds.add(link.getOrderId()));
        orderIds.remove(null);
        Map<Long, OrderLabel> byId = orders.labels(orderIds);
        Set<Long> referencedLinkIds = new LinkedHashSet<>();
        pendingApprovals.forEach(approval -> referencedLinkIds.add(approval.getPaymentLinkId()));
        stoppedReviews.forEach(review -> referencedLinkIds.add(review.getPaymentLinkId()));
        waitingReviews.forEach(review -> referencedLinkIds.add(review.getPaymentLinkId()));
        Map<Long, AdminPaymentLinkResponse> rows = journalRows(liveLinks(referencedLinkIds, reconciliation, reported));

        List<BankAttentionItemResponse> items = new ArrayList<>();
        for (OwnerManualCardPaymentApproval approval : pendingApprovals) {
            OrderLabel order = label(byId, approval.getOrderId());
            boolean paid = order != null && "Оплачено".equals(order.statusTitle());
            items.add(item("OWNER_APPROVAL", "Запрос владельцу: подтвердить поступление",
                    paid ? "Заказ уже оплачен: запрос закроется автоматически при следующей сверке."
                            : "Менеджер сообщил о переводе владельцу. Подтвердите поступление в Telegram или отклоните запрос.",
                    order, approval.getOrderId(), approval.getPaymentLinkId(), approval.getId(), null,
                    approval.getAmountKopecks(), approval.getRequestedAt(), null, rows));
        }
        for (SpecialistManualPaymentReview review : stoppedReviews) {
            boolean disputed = review.getStatus() == SpecialistManualPaymentReviewStatus.DISPUTED;
            items.add(item("SPECIALIST_REVIEW",
                    disputed ? "Получатель оспорил ручную оплату" : "Ручная оплата остановлена",
                    blankToDefault(review.getLastError(), disputed
                            ? "Сверьте выписку получателя и решите, было ли поступление."
                            : "Автоматическое зачисление остановлено; нужна сверка."),
                    label(byId, review.getOrderId()), review.getOrderId(), review.getPaymentLinkId(), null, review.getId(),
                    review.getAmountKopecks(), review.getRequestedAt(), review.getDeadlineAt(), rows));
        }
        for (PaymentLink link : reconciliation) {
            items.add(item("LINK_RECONCILIATION",
                    link.getStatus() == PaymentLinkStatus.AMOUNT_MISMATCH ? "Оплата пришла не на ту сумму" : "Платёж требует сверки",
                    blankToDefault(link.getLastError(), "Проверьте операцию в банке и журнале платежей."),
                    label(byId, link.getOrderId()), link.getOrderId(), link.getId(), null, null,
                    link.getAmountKopecks(), link.getUpdatedAt() != null ? link.getUpdatedAt() : link.getCreatedAt(),
                    null, rows));
        }
        for (PaymentLink link : reported) {
            items.add(item("CLIENT_REPORTED", "Клиент сообщил об оплате",
                    "Сверьте поступление с выпиской получателя и отметьте оплату или отсутствие перевода.",
                    label(byId, link.getOrderId()), link.getOrderId(), link.getId(), null, null,
                    link.getAmountKopecks(), link.getManualReportedAt(), null, rows));
        }
        items.sort(Comparator.comparing(BankAttentionItemResponse::since, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(BankAttentionItemResponse::kind)
                .thenComparing(item -> Objects.requireNonNullElse(item.orderId(), 0L)));

        List<BankAttentionItemResponse> autoConfirming = new ArrayList<>();
        for (SpecialistManualPaymentReview review : waitingReviews) {
            boolean marked = review.getCreditedAt() != null;
            // The detail is a remark worth a look (an undelivered notice, an unfinished mark); an ordinary
            // marked payment has none, and the client then keeps its block of calm rows closed.
            autoConfirming.add(item(AUTO_CONFIRMING,
                    marked ? "Оплата отмечена" : "Отметка оплаты ещё не завершена",
                    blankToDefault(review.getLastError(), marked
                            ? ""
                            : "Сервер пока не подтвердил зачисление. Обновите список позже."),
                    label(byId, review.getOrderId()), review.getOrderId(), review.getPaymentLinkId(), null, review.getId(),
                    review.getAmountKopecks(), review.getRequestedAt(), review.getDeadlineAt(), rows));
        }
        autoConfirming.sort(Comparator
                .comparing(BankAttentionItemResponse::deadlineAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(item -> Objects.requireNonNullElse(item.reviewId(), 0L)));
        return new BankAttentionResponse(List.copyOf(items), truncated, now, List.copyOf(autoConfirming));
    }

    /** The rows already read for the list plus the rows owner requests and manual payment checks point to. */
    private Map<Long, PaymentLink> liveLinks(Set<Long> referencedLinkIds, List<PaymentLink> reconciliation,
            List<PaymentLink> reported) {
        Map<Long, PaymentLink> live = new HashMap<>();
        reconciliation.forEach(link -> live.put(link.getId(), link));
        reported.forEach(link -> live.put(link.getId(), link));
        Set<Long> missing = new LinkedHashSet<>(referencedLinkIds);
        missing.remove(null);
        missing.removeAll(live.keySet());
        if (!missing.isEmpty()) {
            List<PaymentLink> found = links.findAttentionLinksByIdIn(missing);
            if (found != null) {
                found.forEach(link -> live.put(link.getId(), link));
            }
        }
        return live;
    }

    private BankAttentionItemResponse item(String kind, String title, String detail, OrderLabel order,
            Long orderId, Long paymentLinkId, Long approvalId, Long reviewId, long amountKopecks, LocalDateTime since,
            LocalDateTime deadlineAt, Map<Long, AdminPaymentLinkResponse> rows) {
        return new BankAttentionItemResponse(kind, title, detail, orderId,
                order == null ? null : order.companyTitle(), order == null ? null : order.statusTitle(),
                paymentLinkId, approvalId, reviewId, amountKopecks, since, deadlineAt,
                paymentLinkId == null ? null : rows.get(paymentLinkId));
    }

    /**
     * The journal row of every live link, with what is known about its receipt. One row that cannot be presented
     * must not hide the whole list: the entry stays, without its action buttons, and still leads to the journal.
     * Receipt facts are an addition: when they cannot be read the rows are shown without them.
     */
    private Map<Long, AdminPaymentLinkResponse> journalRows(Map<Long, PaymentLink> liveLinks) {
        Map<Long, PaymentReceiptView> receipts = receipts(liveLinks);
        Map<Long, AdminPaymentLinkResponse> rows = new HashMap<>();
        liveLinks.forEach((id, link) -> {
            try {
                AdminPaymentLinkResponse row = presenter.toAdminResponse(link);
                PaymentReceiptView receipt = receipts.get(id);
                rows.put(id, receipt == null || row == null ? row : row.withReceipt(receipt));
            } catch (RuntimeException failure) {
                log.warn("Bank attention entry shown without its journal row: paymentLinkId={}, errorType={}",
                        id, failure.getClass().getSimpleName());
            }
        });
        return rows;
    }

    private Map<Long, PaymentReceiptView> receipts(Map<Long, PaymentLink> liveLinks) {
        try {
            Map<Long, PaymentReceiptView> receipts = receiptPresenter.receipts(liveLinks.values());
            return receipts == null ? Map.of() : receipts;
        } catch (RuntimeException failure) {
            log.warn("Bank attention list shown without receipt facts: errorType={}",
                    failure.getClass().getSimpleName());
            return Map.of();
        }
    }

    /** A link without an order (or an order that left the live table) simply has no label. */
    private static OrderLabel label(Map<Long, OrderLabel> labels, Long orderId) {
        return orderId == null || labels == null ? null : labels.get(orderId);
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
