package com.hunt.otziv.payments.service;

import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.hunt.otziv.payments.service.PaymentLinkPreparationWorkflow.REUSABLE_STATUSES;
import static com.hunt.otziv.payments.service.PaymentLinkPreparationWorkflow.ROUTE_CHANGE_CURRENT_STATUSES;
import static com.hunt.otziv.payments.service.ManualPaymentConfirmationWorkflow.PAID_STATUSES;
import static com.hunt.otziv.payments.service.PaymentBankObservationService.ProviderStateObservation;

@Service
@Slf4j
@RequiredArgsConstructor
/** Reconciles payment links with their order's amount, completion and expiry state. */
public class OrderPaymentLinkWorkflow {

    private final PaymentLinkAmountPolicy amountPolicy;

    private final PaymentLinkLifecycleService lifecycleService;

    private final PaymentLinkPreparationWorkflow preparationWorkflow;

    private final BankObservationApplicationService bankObservationApplication;

    private final PaymentLinkPresenter paymentPresenter;

    private final CommonInvoiceRouteSelector commonInvoiceRouteSelector;

    private final PaymentBankObservationService bankObservations;

    static final Set<PaymentLinkStatus> ORDER_RECONCILIATION_CANDIDATE_STATUSES = Set.of(PaymentLinkStatus.CREATED, PaymentLinkStatus.INITIATED, PaymentLinkStatus.AUTHORIZED, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, PaymentLinkStatus.MANUAL_REPORTED, PaymentLinkStatus.NEEDS_RECONCILIATION);

    /** A past-due link in these states has no client or bank action and may expire on schedule. */
    static final Set<PaymentLinkStatus> PAST_DUE_EXPIRABLE_STATUSES = Set.of(PaymentLinkStatus.CREATED, PaymentLinkStatus.WAITING_MANUAL_PAYMENT);

    private final PaymentLinkRepository paymentLinkRepository;

    private final OrderRepository orderRepository;

    private final ManualPaymentTaskReceiptIntegrationService taskReceiptIntegrationService;

    private final ContractorPaymentLiveRoutingService contractorPaymentLiveRoutingService;

    private final PaymentLinkTransactionExecutor transactionExecutor;

    private final SpecialistManualPaymentReviewGuard specialistReviewGuard;

    @Transactional
    public int expireStaleLinksForOrder(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return 0;
        }
        expireStaleManualLinks(LocalDateTime.now());
        List<PaymentLink> links = paymentLinkRepository.findByOrder_IdAndStatusIn(orderId, REUSABLE_STATUSES);
        int expired = 0;
        for (PaymentLink link : links) {
            if (expireIfAmountChanged(link)) {
                expired++;
            }
        }
        return expired;
    }

    /**
     * Expires one past-due link nobody started paying, the same way opening its public page would,
     * so the recipient's reserve is freed on time. A link with a client report, a bank operation, a
     * paper document, a pending specialist check or a bad-review bank check is left as it is.
     */
    @Transactional
    public boolean expirePastDueLink(Long linkId, LocalDateTime now) {
        if (linkId == null || now == null) {
            return false;
        }
        Long orderId = paymentLinkRepository.findOrderIdById(linkId).orElse(null);
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return false;
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (link == null || link.getOrder() == null || !orderId.equals(link.getOrder().getId())
                || !PAST_DUE_EXPIRABLE_STATUSES.contains(link.getStatus())
                || link.getExpiresAt() == null || link.getExpiresAt().isAfter(now)
                || !canRetireStaleLink(link)
                || link.getManualReportedAt() != null
                || link.getManualActualRecipientFrozenAt() != null
                || link.getPaperInvoiceIssuedAt() != null
                || link.getBadReviewBankCheckAt() != null
                || (link.getBankCancelNonce() != null && !link.getBankCancelNonce().isBlank())
                || link.getBankCancelOriginStatus() != null
                || specialistReviewGuard.hasPendingReview(orderId)) {
            return false;
        }
        String reason = "Срок действия платежной ссылки истек";
        taskReceiptIntegrationService.release(link, reason);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setLastError(reason);
        paymentLinkRepository.save(link);
        releaseClosedPaymentLink(link);
        return true;
    }

    /** The order status that closes an order without payment. */
    static final String BANNED_ORDER_STATUS = "Бан";

    /** A banned order may be returned to work this long before its card instruction is closed. */
    static final java.time.Duration BANNED_ORDER_GRACE = java.time.Duration.ofHours(24);

    static final String BANNED_ORDER_REASON = "Заказ закрыт без оплаты: инструкция перевода снята";

    /**
     * Closes the card transfer instruction of a banned order. Nobody is expected to pay such an order, yet its
     * instruction stood among the awaited transfers for the whole 90 days of its term. The fences of a past-due
     * link apply unchanged. A late transfer is still credited through «оплатили», which accepts an expired card
     * instruction and asks for the recipient. A bank link is never closed here: the client can still pay by it.
     */
    @Transactional
    public boolean expireCardInstructionOfBannedOrder(Long linkId, LocalDateTime now) {
        if (linkId == null || now == null) {
            return false;
        }
        Long orderId = paymentLinkRepository.findOrderIdById(linkId).orElse(null);
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return false;
        }
        // Read under the order lock taken above: the status cannot change until this transaction ends.
        if (paymentLinkRepository.countLinkOfOrderInStatusSince(
                linkId, BANNED_ORDER_STATUS, now.minus(BANNED_ORDER_GRACE)) == 0) {
            return false;
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (link == null || link.getOrder() == null || !orderId.equals(link.getOrder().getId())
                || link.getStatus() != PaymentLinkStatus.WAITING_MANUAL_PAYMENT
                || !CARD_INSTRUCTION_METHODS.contains(link.getPaymentMethod())
                || !canRetireStaleLink(link)
                || link.getManualReportedAt() != null
                || link.getManualActualRecipientFrozenAt() != null
                || link.getPaperInvoiceIssuedAt() != null
                || link.getBadReviewBankCheckAt() != null
                || (link.getBankCancelNonce() != null && !link.getBankCancelNonce().isBlank())
                || link.getBankCancelOriginStatus() != null
                || specialistReviewGuard.hasPendingReview(orderId)) {
            return false;
        }
        taskReceiptIntegrationService.release(link, BANNED_ORDER_REASON);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setLastError(BANNED_ORDER_REASON);
        paymentLinkRepository.save(link);
        releaseClosedPaymentLink(link);
        return true;
    }

    /** A transfer to a card or by an outside link; a bank link and a paper invoice are not card instructions. */
    static final Set<com.hunt.otziv.payments.model.PaymentMethod> CARD_INSTRUCTION_METHODS = Set.of(
            com.hunt.otziv.payments.model.PaymentMethod.MANUAL_MOBILE_BANK,
            com.hunt.otziv.payments.model.PaymentMethod.MANUAL_EXTERNAL_LINK);

    /**
     * Fail-closed preflight for a task price entering or leaving an order.
     * Only a route with no client/bank evidence can be retired. The caller's
     * transaction keeps the order and link locks until the task, reward and
     * payable amount have changed together.
     */
    @Transactional
    public boolean awaitBankForBadReview(Long orderId) {
        if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) return false;
        var links = paymentLinkRepository.findByOrderIdForUpdate(orderId);
        var outstanding = links.stream().filter(link -> link.getBadReviewBankCheckAt() != null
                || link.getStatus() == PaymentLinkStatus.INITIATED || link.getStatus() == PaymentLinkStatus.AUTHORIZED
                || PaymentRouteReplacementWorkflow.awaitingBankInit(link)).toList();
        if (outstanding.size() != 1) return false;
        var link = outstanding.getFirst();
        if (PaymentRouteReplacementWorkflow.repricingSource(link) == null
                || paymentLinkRepository.pendingRecipientChanges(orderId) > 0) return false;
        if (links.stream().anyMatch(other -> other != link && !Set.of(PaymentLinkStatus.CANCELED,
                PaymentLinkStatus.REJECTED, PaymentLinkStatus.EXPIRED, PaymentLinkStatus.FAILED).contains(other.getStatus())))
            return false;
        if (link.getBadReviewBankCheckAt() == null) link.setBadReviewBankCheckAt(LocalDateTime.now());
        paymentLinkRepository.save(link);
        return true;
    }

    @Transactional
    public int retireOpenLinksBeforePayableChange(Long orderId, String reason) {
        if (orderId == null || orderId <= 0) {
            return 0;
        }
        if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден");
        }
        List<PaymentLink> links = paymentLinkRepository.findByOrderIdForUpdate(orderId);
        int retired = 0;
        for (PaymentLink link : links) {
            PaymentLinkStatus status = link.getStatus();
            if (status == PaymentLinkStatus.REJECTED || status == PaymentLinkStatus.CANCELED || status == PaymentLinkStatus.REVERSED || status == PaymentLinkStatus.REFUNDED || status == PaymentLinkStatus.EXPIRED || status == PaymentLinkStatus.FAILED) {
                continue;
            }
            if (link.getPaperInvoiceIssuedAt() != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Бумажный счёт уже выдан. Проверьте поступление и отзовите документ перед изменением суммы");
            }
            if (canRetireStaleLink(link)) {
                String retirementReason = limit(normalize(reason).isBlank() ? "Состав суммы заказа изменен до начала платежа" : normalize(reason), 512);
                // Release the source-bound task ledger/reservation while the
                // original route is still locked and identifiable. Merely
                // expiring the public link would otherwise leave a phantom
                // MANUAL_TASK commitment after the order amount is reduced.
                taskReceiptIntegrationService.release(link, retirementReason);
                link.setStatus(PaymentLinkStatus.EXPIRED);
                link.setLastError(retirementReason);
                paymentLinkRepository.save(link);
                releaseClosedPaymentLink(link);
                retired++;
                continue;
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "По счету уже есть действие клиента, банка или состояние сверки. " + "Сначала завершите ручную сверку платежа");
        }
        return retired;
    }

    /**
     * Refreshes the bank state of the current payment before an explicit
     * automation retry. A payment that has already finished is applied through
     * the normal bank-status path; an unstarted stale link may be retired. A
     * genuinely active payment is deliberately left untouched so the retry
     * cannot create a duplicate charge.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void reconcileActiveOrder(Long orderId) {
        reconcileActiveLinkForOrder(orderId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PaymentLinkReconcileResult reconcileActiveLinkForOrder(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return new PaymentLinkReconcileResult(null, null, null, false);
        }
        LocalDateTime now = LocalDateTime.now();
        Optional<PaymentLink> candidate = paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(orderId, ORDER_RECONCILIATION_CANDIDATE_STATUSES, now);
        if (candidate.isEmpty()) {
            return new PaymentLinkReconcileResult(null, null, null, false);
        }
        PaymentLink candidateLink = candidate.get();
        Long linkId = candidateLink.getId();
        PaymentLink snapshot = shouldObserveBankState(candidateLink) && linkId != null ? paymentLinkRepository.findByIdWithOrder(linkId).orElse(candidateLink) : candidateLink;
        ProviderStateObservation observation = observeBankState(snapshot);
        return transactionExecutor.required(() -> reconcileActiveLinkLocked(orderId, linkId, observation));
    }

    /**
     * Reconciles an ordinary unpaid payment link after the order payable has
     * changed. No provider request is made here. A pristine link is retired so
     * its stable public URL can resolve to a freshly routed link with the new
     * amount on the next open. A link with client/bank evidence is quarantined
     * instead of being silently rewritten. Paid links are immutable.
     */
    @Transactional
    public boolean refreshLinkedOrderAmount(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return false;
        }
        Order order = orderRepository.findByIdForCounterUpdate(orderId).orElse(null);
        if (order == null) {
            return false;
        }
        long payableKopecks = amountKopecks(payableSum(order));
        List<PaymentLink> links = paymentLinkRepository.findByOrderIdForUpdate(orderId);
        boolean linked = false;
        LocalDateTime now = LocalDateTime.now();
        for (PaymentLink link : links) {
            if (link == null || !ROUTE_CHANGE_CURRENT_STATUSES.contains(link.getStatus())) {
                continue;
            }
            linked = true;
            if (PAID_STATUSES.contains(link.getStatus()) || link.getPaidAt() != null || link.getConfirmedAmountKopecks() != null || link.getAmountKopecks() == payableKopecks) {
                continue;
            }
            if (canRetireStaleLink(link)) {
                expireIfAmountChanged(link);
                if (link.getContractorAllocationId() != null) {
                    releaseClosedPaymentLink(link);
                }
                continue;
            }
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
            link.setExpiresAt(now);
            link.setLastError(limit("Сумма заказа изменилась: было " + amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString() + " руб., стало " + amountRubles(payableKopecks).stripTrailingZeros().toPlainString() + " руб.; есть признаки платежного действия, нужна сверка", 512));
            paymentLinkRepository.save(link);
        }
        return linked;
    }

    private PaymentLinkReconcileResult reconcileActiveLinkLocked(Long orderId, Long linkId, ProviderStateObservation observation) {
        if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return new PaymentLinkReconcileResult(linkId, null, null, false);
        }
        PaymentLink link = linkId == null ? null : paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (!hasOrderBinding(link, orderId)) {
            return new PaymentLinkReconcileResult(linkId, null, null, false);
        }
        PaymentLinkStatus before = link.getStatus();
        applyObservedBankStateIfCurrent(link, observation, orderId);
        expireIfPastDue(link);
        if (REUSABLE_STATUSES.contains(link.getStatus()) && expireIfAmountChanged(link)) {
            link = paymentLinkRepository.findById(link.getId()).orElse(link);
        }
        return new PaymentLinkReconcileResult(link.getId(), before, link.getStatus(), before != link.getStatus());
    }

    private boolean canRetireStaleLink(PaymentLink link) {
        return lifecycleService.canRetireStaleLink(link);
    }

    private void expireStaleManualLinks(LocalDateTime now) {
        preparationWorkflow.expireStaleManualLinks(now);
    }

    private boolean shouldObserveBankState(PaymentLink link) {
        return bankObservations.shouldObserveBankState(link);
    }

    private ProviderStateObservation observeBankState(PaymentLink link) {
        return bankObservations.observeBankState(link);
    }

    private void applyObservedBankStateIfCurrent(PaymentLink link, ProviderStateObservation observation, Long lockedOrderId) {
        bankObservationApplication.applyObservedBankStateIfCurrent(link, observation, lockedOrderId);
    }

    private boolean hasOrderBinding(PaymentLink link, Long orderId) {
        return lifecycleService.hasOrderBinding(link, orderId);
    }

    void releaseClosedPaymentLink(PaymentLink link) {
        contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
    }

    PaymentLink lockForBadReviewBankCheck(long linkId) {
        Long orderId = paymentLinkRepository.findOrderIdById(linkId).orElse(null);
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) return null;
        return paymentLinkRepository.findByIdForUpdate(linkId).filter(link -> orderId.equals(link.getOrderId())).orElse(null);
    }

    private void expireIfPastDue(PaymentLink link) {
        lifecycleService.expireIfPastDue(link);
    }

    private boolean expireIfAmountChanged(PaymentLink link) {
        return lifecycleService.expireIfAmountChanged(link);
    }

    private BigDecimal payableSum(Order order) {
        return amountPolicy.payableSum(order);
    }

    private long amountKopecks(BigDecimal amount) {
        return amountPolicy.amountKopecks(amount);
    }

    private BigDecimal amountRubles(long amountKopecks) {
        return paymentPresenter.amountRubles(amountKopecks);
    }

    public record PaymentLinkReconcileResult(Long linkId, PaymentLinkStatus statusBefore, PaymentLinkStatus statusAfter, boolean changed) {
    }

    private String normalize(String value) {
        return paymentPresenter.normalize(value);
    }

    private String limit(String value, int maxLength) {
        return commonInvoiceRouteSelector.limit(value, maxLength);
    }
}
