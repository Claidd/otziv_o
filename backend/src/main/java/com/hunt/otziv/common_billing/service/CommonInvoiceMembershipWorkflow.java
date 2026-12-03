package com.hunt.otziv.common_billing.service;

import static com.hunt.otziv.common_billing.service.CommonInvoicePaymentRouteWorkflow.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceManualPaymentWorkflow.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceTochkaReconciliationService.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceDeliveryService.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceDetailsAssembler.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceInitializationService.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceCancellationService.*;
import static com.hunt.otziv.common_billing.service.CommonInvoicePresenter.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceSettlementService.*;
import com.hunt.otziv.bad_reviews.service.BadReviewTaskService;
import com.hunt.otziv.common_billing.dto.CommonInvoiceDetailsResponse;
import com.hunt.otziv.common_billing.dto.CommonInvoicePaymentRefResponse;
import com.hunt.otziv.common_billing.dto.CommonInvoiceSummaryResponse;
import com.hunt.otziv.common_billing.model.CommonBillingAccount;
import com.hunt.otziv.common_billing.model.CommonBillingAccountCompany;
import com.hunt.otziv.common_billing.model.CommonInvoice;
import com.hunt.otziv.common_billing.model.CommonInvoiceOrder;
import com.hunt.otziv.common_billing.model.CommonInvoicePaymentRef;
import com.hunt.otziv.common_billing.model.CommonInvoiceStatus;
import com.hunt.otziv.common_billing.repository.CommonBillingAccountCompanyRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoiceOrderRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoicePaymentRefRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoiceRepository;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.api.NextOrderRequests;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.p_products.review.service.OrderAggregateMutationLockService;
import com.hunt.otziv.p_products.service.OrderStatusService;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.InvoicePaymentMode;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import com.hunt.otziv.payments.api.SpecialistPaymentReviewGate;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.CaughtFailureStage.CLOSE_ORDER;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.CaughtFailureStage.OPEN_NEXT_ORDER;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.TransactionFlow.COMMON_INVOICE_CLOSE;

/** Owns order membership, payable changes and attachment readiness under the existing canonical locks. */
@Service
@Slf4j
@RequiredArgsConstructor
public class CommonInvoiceMembershipWorkflow implements com.hunt.otziv.common_billing.api.PublicationInvoiceCompletion,
        com.hunt.otziv.common_billing.api.CommonInvoiceOrderDeletion,
        com.hunt.otziv.common_billing.api.RestoredOrderInvoiceMembership {

    private final CommonInvoiceManualPaymentWorkflow manualPaymentWorkflow;

    private final CommonInvoiceCompositionService compositionService;

    private final CommonInvoiceDetailsAssembler invoiceDetailsAssembler;

    private final CommonInvoiceInitializationService invoiceInitialization;

    private final CommonInvoicePresenter invoicePresenter;

    public static final String STATUS_WAITING_COMMON_INVOICE = CommonInvoiceSettlementService.STATUS_WAITING_COMMON_INVOICE;

    private final CommonInvoiceSettlementService settlementService;

    static final Set<CommonInvoiceStatus> ATTACHABLE_INVOICE_STATUSES = Set.of(CommonInvoiceStatus.COLLECTING, CommonInvoiceStatus.READY);

    static final Set<String> DELETION_DETACH_BLOCKING_PAYMENT_REF_STATUSES = Set.of(PAYMENT_REF_CONFIRMED, PAYMENT_REF_PREPAID, PAYMENT_REF_APPLYING, PAYMENT_REF_APPLIED, PAYMENT_REF_CANCEL_PENDING, PAYMENT_REF_CANCELING, PAYMENT_REF_CANCEL_FAILED, PAYMENT_REF_CANCEL_FAILED_FINAL, PAYMENT_REF_INIT_PREPARED, PAYMENT_REF_INIT_CONFLICT, PAYMENT_REF_CURRENT);

    /** Work statuses before publication from which a paper payment cancellation may take back an auto-created next order. */
    static final Set<String> UNPUBLISHED_WORK_STATUSES_FOR_DELETION = Set.of("Новый", "В проверку", "На проверке", "Коррекция");
    static final String BAD_REVIEW_SUPPLEMENT_REQUIRED = "bad_review_supplement_required:";

    /** A payment that is confirmed, applied or being initialized makes a delivered successor untouchable. */
    static final Set<String> SUCCESSOR_SUPERSEDE_BLOCKING_PAYMENT_REF_STATUSES = Set.of(PAYMENT_REF_CONFIRMED, PAYMENT_REF_PREPAID, PAYMENT_REF_APPLYING, PAYMENT_REF_APPLIED, PAYMENT_REF_INIT_PREPARED, PAYMENT_REF_INIT_CONFLICT);

    static final String PAYABLE_CHANGE_REQUIRES_SUPPLEMENT = "payable_change_requires_supplement:";

    static final String COMMON_INVOICE_ROUTE_ATTACHED_PREFIX = "common_invoice_route_attached; ";

    static final String MANUAL_PAYMENT_ABSENT_VERIFIED_PREFIX = "manual_payment_absent_verified";

    private final EntityManager entityManager;

    private final CommonBillingAccountCompanyRepository accountCompanyRepository;

    private final CommonInvoiceRepository invoiceRepository;

    private final CommonInvoiceOrderRepository invoiceOrderRepository;

    private final CommonInvoicePaymentRefRepository paymentRefRepository;

    private final OrderRepository orderRepository;

    private final OrderAggregateMutationLockService orderAggregateMutationLockService;

    private final NextOrderRequests nextOrderRequests;

    private final PaymentLinkRepository paymentLinkRepository;

    private final OrderStatusService orderStatusService;

    private final BadReviewTaskService badReviewTaskService;

    private final AppSettingService appSettingService;

    private final CommonInvoicePublicationBlockerService publicationBlockerService;

    private final SpecialistPaymentReviewGate specialistReviewGuard;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private CommonInvoiceBadReviewBankRepricing bankRepricing;

    @Transactional
    public boolean attachOrderIfNeeded(Order order) {
        return attachOrderByIdIfNeeded(order == null ? null : order.getId());
    }

    @Override
    @Transactional
    public boolean attachOrderByIdIfNeeded(Long orderId) {
        if (orderId == null) {
            return false;
        }
        Long companyId = orderRepository.findCompanyIdByOrderId(orderId).orElse(null);
        if (companyId == null) {
            return false;
        }
        if (invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId).isPresent()) {
            return true;
        }
        Optional<CommonBillingAccount> account = enabledAccountForCompany(companyId);
        if (account.isEmpty()) {
            return false;
        }
        CommonInvoiceOrder item = attachOrderToCurrentInvoice(account.get(), orderId, companyId);
        log.info("Order {} attached to common invoice {} for account {}", orderId, item.getInvoice().getId(), account.get().getId());
        return true;
    }

    @Transactional
    public boolean refreshLinkedOrderAmount(Long orderId) {
        if (orderId == null) {
            return false;
        }
        Optional<CommonInvoiceOrder> optionalItem = invoiceOrderRepository.findByOrderIdWithInvoice(orderId);
        if (optionalItem.isEmpty()) {
            return false;
        }
        CommonInvoiceOrder item = optionalItem.get();
        CommonInvoice invoice = item.getInvoice();
        // An archived cycle was never sent or paid; restoring it recalculates every amount, so a
        // review edit on its restored orders must not turn it into a "supplement needed" invoice.
        if (item.isPaid() || invoice.getStatus() == CommonInvoiceStatus.PAID || invoice.getStatus() == CommonInvoiceStatus.BAN
                || invoice.getStatus() == CommonInvoiceStatus.DISABLED || invoice.getStatus() == CommonInvoiceStatus.ARCHIVED) {
            return true;
        }
        if (!refreshableBadReviewSuccessor(invoice) && (invoice.getStatus() != CommonInvoiceStatus.COLLECTING || invoice.getSentAt() != null || invoice.getClientReportedAt() != null || hasFrozenCommonPaymentRoute(invoice))) {
            if (payableUnchanged(item)) {
                // Re-created reviews with the same sum do not change what the client was billed.
                return true;
            }
            if (invoice.getStatus() == CommonInvoiceStatus.NEEDS_ATTENTION) {
                // Keep the first recorded reason and the status to return to.
                return true;
            }
            CommonInvoiceStatus previous = invoice.getStatus();
            invoice.setPreviousStatus(previous == null ? null : previous.name());
            invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
            invoice.setNextReminderAt(null);
            invoice.setLastError(limit(PAYABLE_CHANGE_REQUIRES_SUPPLEMENT + " source_invoice=" + invoice.getId() + ";order=" + orderId + ";previous=" + (previous == null ? "unknown" : previous.name()), 512));
            invoiceRepository.save(invoice);
            return true;
        }
        Long payable = payableKopecksOrMarkAttention(invoice, item.getOrder());
        if (payable == null) {
            return true;
        }
        item.setAmountKopecks(payable);
        invoiceOrderRepository.save(item);
        List<CommonInvoiceOrder> currentItems = invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId());
        recalculateInvoice(invoice, currentItems);
        promoteBadReviewSuccessorIfReady(invoice, currentItems);
        return true;
    }

    @Transactional
    public boolean completePublishedOrderIntoCommonInvoice(Order order) {
        if (order == null || order.getId() == null) {
            return false;
        }
        attachOrderIfNeeded(order);
        Optional<CommonInvoiceOrder> optionalItem = invoiceOrderRepository.findByOrderIdWithInvoice(order.getId());
        if (optionalItem.isEmpty()) {
            return false;
        }
        CommonInvoiceOrder item = optionalItem.get();
        CommonInvoice invoice = item.getInvoice();
        CommonInvoiceStatus invoiceStatus = invoice == null ? null : invoice.getStatus();
        if (invoiceStatus == CommonInvoiceStatus.NEEDS_ATTENTION) {
            markOrderWaitingCommonInvoice(order);
            return true;
        }
        if (invoiceStatus == null || invoiceStatus == CommonInvoiceStatus.PAID || invoiceStatus == CommonInvoiceStatus.UNPAID || invoiceStatus == CommonInvoiceStatus.BAN || invoiceStatus == CommonInvoiceStatus.ARCHIVED || invoiceStatus == CommonInvoiceStatus.DISABLED) {
            return false;
        }
        Long payable = payableKopecksOrMarkAttention(invoice, item.getOrder());
        if (payable == null) {
            markOrderWaitingCommonInvoice(order);
            return true;
        }
        item.setReady(true);
        item.setAmountKopecks(payable);
        invoiceOrderRepository.save(item);
        if (item.isOrdinaryAfterPaperCancel()) {
            // The regular publication flow owns its status and individual invoice.
            return false;
        }
        markOrderWaitingCommonInvoice(order);
        recalculateInvoice(invoice);
        List<CommonInvoiceOrder> currentItems = invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId());
        if (allOrdersReady(currentItems)) {
            // This entry point is called while the publication transaction
            // already owns one Order row. Never lock any sibling Order here:
            // two last publications for the same invoice could otherwise hold
            // A/B and wait for B/A. Finalize after commit in a fresh canonical
            // Orders(id ASC) -> account -> invoice transaction.
            if (deferReadyCommonInvoiceFinalizationUntilAfterCommit(invoice)) {
                return true;
            }
            if (applyCommonInvoicePrepaymentIfReady(invoice, currentItems)) {
                return true;
            }
        }
        if (isInvoiceReady(invoice.getId())) {
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoiceRepository.save(invoice);
            markInvoiceOrdersPublished(invoice.getId());
            if (immediateClientMessagesEnabled()) {
                sendInvoiceAfterCommit(invoice.getId(), false);
            } else {
                invoice.setLastError("auto_send_disabled: моментальные клиентские сообщения выключены");
                invoiceRepository.save(invoice);
            }
        }
        return true;
    }

    CommonInvoiceDetailsResponse invoiceAfterOrderPrelude(Long invoiceId) {
        return manualPaymentWorkflow.invoiceAfterOrderPrelude(invoiceId);
    }

    /**
     * Locks and validates a linked common invoice before a bad-review task can
     * change the payable amount. The task transaction retains the lock while
     * recalculating the existing unpaid invoice or recording a payment hold.
     */
    @Transactional
    public CommonPayableChangeDisposition prepareLinkedOrderPayableChange(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return CommonPayableChangeDisposition.NOT_LINKED;
        }
        CommonInvoiceOrder snapshot = invoiceOrderRepository.findByOrderIdWithInvoice(orderId).orElse(null);
        if (snapshot == null || snapshot.getInvoice() == null || snapshot.getInvoice().getId() == null) {
            return CommonPayableChangeDisposition.NOT_LINKED;
        }
        CommonInvoice invoice = lockedInvoice(snapshot.getInvoice().getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Связанный общий счет изменился. Обновите данные и повторите действие"));
        CommonInvoiceOrder item = invoiceOrderRepository.findByOrderIdWithInvoice(orderId).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Заказ больше не входит в ожидаемый общий счет"));
        if (!Objects.equals(invoice.getId(), item.getInvoice().getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Состав общего счета изменился. Обновите данные и повторите действие");
        }
        boolean unpaidCycle = !item.isPaid() && item.isUnpaid() && (invoice.getStatus() == CommonInvoiceStatus.UNPAID || (invoice.getStatus() == CommonInvoiceStatus.NEEDS_ATTENTION && attentionError(invoice).startsWith(BAD_REVIEW_SUPPLEMENT_REQUIRED)));
        if (unpaidCycle || (!item.isPaid() && (invoice.getBadReviewBankRefId() != null || invoice.getSentAt() != null
                || BAD_REVIEW_SUCCESSOR_PURPOSE.equals(invoice.getInvoicePurpose()) || invoice.isBadReviewPayable())
                && Set.of(CommonInvoiceStatus.COLLECTING, CommonInvoiceStatus.READY, CommonInvoiceStatus.INVOICED, CommonInvoiceStatus.REMINDER,
                        CommonInvoiceStatus.UNPAID, CommonInvoiceStatus.PARTIALLY_PAID, CommonInvoiceStatus.NEEDS_ATTENTION).contains(invoice.getStatus())))
            return CommonPayableChangeDisposition.REPRICE_UNPAID;
        if (item.isPaid() || invoice.getStatus() != CommonInvoiceStatus.COLLECTING || invoice.getSentAt() != null || invoice.getClientReportedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Сумма общего счета уже зафиксирована или содержит платежные признаки. " + "Нужен дополнительный счет либо ручная сверка");
        }
        ensureCommonPaymentRouteAllowsCompositionChange(invoice);
        return CommonPayableChangeDisposition.REFRESH_CURRENT_INVOICE;
    }

    /** Called after the task changes the authoritative order amount, under the order and invoice locks. */
    @Transactional
    public boolean repriceBadReviewInvoice(Long orderId, Long taskId) {
        var binding = invoiceOrderRepository.findByOrderIdWithInvoice(orderId).orElse(null);
        if (binding == null || taskId == null) return false;
        var invoice = lockedInvoice(binding.getInvoice().getId()).orElseThrow();
        var items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId());
        if ((invoice.getPaymentRouteProfileId() != null || invoice.getBadReviewBankRefId() != null)
                && bankRepricing.arm(invoice, items, orderId, taskId)) return true;
        boolean unpaid = invoice.getStatus() == CommonInvoiceStatus.UNPAID;
        boolean unsentSuccessor = refreshableBadReviewSuccessor(invoice);
        if ((!unpaid && !unsentSuccessor) || items.isEmpty()
                || items.stream().noneMatch(item -> item.isActiveMembership() && orderId.equals(item.orderId()))
                || items.stream().anyMatch(item -> !item.isActiveMembership() || (unpaid && !item.isUnpaid()) || hasBadReviewSuccessorPaymentEvidence(item))
                || !safeToReprice(invoice)) {
            markBadReviewSupplementAttention(invoice, orderId, taskId, "Оплата, документы или незавершённая операция: проверьте перед изменением суммы");
            return true;
        }
        Map<Long, Long> amounts = new LinkedHashMap<>();
        for (var item : items) {
            Long payable = payableKopecksOrMarkAttention(invoice, item.getOrder());
            if (payable == null || payable <= 0) {
                markBadReviewSupplementAttention(invoice, orderId, taskId, "Не удалось пересчитать заказ");
                return true;
            }
            amounts.put(item.orderId(), payable);
        }
        if (invoice.isRepricedUnpaid() && items.stream().allMatch(item -> item.getAmountKopecks() == amounts.get(item.orderId()))) return true;
        if (invoice.getPaymentMessageOperationId() != null && !invoice.isPaymentMessageConfirmed()
                && !messageQueue.supersedeUnsentRepricing(invoice.getId(), invoice.getPaymentMessageOperationId())) {
            markBadReviewSupplementAttention(invoice, orderId, taskId, "Результат предыдущей отправки требует проверки");
            return true;
        }
        applyRepricedAmounts(invoice, items, amounts);
        if (immediateClientMessagesEnabled() && appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_BAD_REVIEW_INVOICE_ENABLED, true))
            sendInvoiceAfterCommit(invoice.getId(), false);
        return true;
    }

    void applyReviewedAmounts(CommonInvoice invoice, List<CommonInvoiceOrder> items, long expectedTotal) {
        if (invoice.getBadReviewBankRefId() != null || !safeToReprice(invoice) || items.isEmpty()
                || items.stream().anyMatch(i -> !i.isActiveMembership() || !i.isUnpaid() || hasBadReviewSuccessorPaymentEvidence(i)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Проверьте поступления, документы и состав счёта");
        Map<Long, Long> amounts = new LinkedHashMap<>();
        long total = 0;
        for (var item : items) {
            long amount = amountKopecks(payableSum(item.getOrder()));
            if (amount <= 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Сумма заказа изменилась");
            total = Math.addExact(total, amount);
            amounts.put(item.orderId(), amount);
        }
        if (total != expectedTotal || total == invoice.getAmountKopecks())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Обновите сумму и повторите сверку");
        applyRepricedAmounts(invoice, items, amounts);
    }

    private void applyRepricedAmounts(CommonInvoice invoice, List<CommonInvoiceOrder> items, Map<Long, Long> amounts) {
        invoiceInitialization.releaseReservationForRepricing(invoice);
        CommonInvoiceRouteState.clearPaymentRoute(invoice);
        for (var item : items) {
            item.setAmountKopecks(amounts.get(item.orderId()));
            item.setUnpaid(true);
            item.setReady(true);
        }
        invoiceOrderRepository.saveAll(items);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        invoice.setNextReminderAt(null);
        invoice.setLastError(null);
        invoice.setBadReviewRevision(Math.incrementExact(invoice.getBadReviewRevision()));
        invoice.setBadReviewPayable(true);
        invoice.setBadReviewNoticePending(true);
        invoice.setPaymentMessageOperationId(null);
        invoice.setPaymentMessageOperationKind(null);
        invoice.setPaymentMessageConfirmed(false);
        invoice.setPaymentMessageChannel(null);
        recalculateInvoice(invoice, items);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private CommonInvoiceMessageQueue messageQueue;

    private boolean safeToReprice(CommonInvoice invoice) {
        if (invoice.getPaidKopecks() != 0 || invoice.getPaidAt() != null || invoice.getClientReportedAt() != null
                || invoice.getManualConfirmedAt() != null || invoice.getPaperBankDocumentId() != null
                || invoice.getPaperInvoiceIssuedAt() != null || CommonInvoiceRouteState.isOwnerPaperInvoice(invoice)
                || invoice.isPaperInvoiceReviewHold() || invoice.isPaperInvoiceAutomationHold()
                || invoice.getTbankOrderId() != null || invoice.getTbankPaymentId() != null || invoice.getPaymentUrl() != null
                || invoiceInitialization.hasUnresolvedLegacyMessage(invoice) || invoiceRepository.pendingRecipientChanges(invoice.getId()) > 0)
            return false;
        return paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId()).stream().allMatch(ref ->
                Set.of("CANCELED","EXPIRED","DEADLINE_EXPIRED","REJECTED").contains(normalize(ref.getStatus())));
    }

    /**
     * Finishes preparation of a collecting successor created by an older version.
     */
    void promoteBadReviewSuccessorIfReady(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        if (invoice == null || !BAD_REVIEW_SUCCESSOR_PURPOSE.equals(invoice.getInvoicePurpose()) || invoice.getStatus() != CommonInvoiceStatus.COLLECTING || items == null || items.isEmpty()) {
            return;
        }
        boolean stable = items.stream().allMatch(item -> {
            Order order = item.getOrder();
            return order != null && order.getId() != null && !hasActiveRecovery(item);
        });
        if (!stable) {
            return;
        }
        items.forEach(item -> item.setReady(true));
        invoiceOrderRepository.saveAll(items);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setLastError(null);
        invoiceRepository.save(invoice);
        // A successor is a new financial presentation. Keep it READY for the
        // canonical common-invoice send action; task completion must not send
        // an independently assembled message, bypass normal approval or move
        // the source order out of "Не оплачено" before actual payment.
        if (appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_BAD_REVIEW_INVOICE_ENABLED, true) && immediateClientMessagesEnabled()) {
            sendInvoiceAfterCommit(invoice.getId(), false);
        }
    }

    /**
     * A bad-review successor nobody has seen yet: not sent, no client report, no payment route,
     * no paper bank document and no operation in flight. It takes a new amount in place.
     */
    boolean refreshableBadReviewSuccessor(CommonInvoice invoice) {
        return invoice != null && BAD_REVIEW_SUCCESSOR_PURPOSE.equals(invoice.getInvoicePurpose())
                && (invoice.getStatus() == CommonInvoiceStatus.COLLECTING || invoice.getStatus() == CommonInvoiceStatus.READY)
                && invoice.getSentAt() == null && invoice.getClientReportedAt() == null
                && normalize(invoice.getLastError()).isBlank() && normalize(invoice.getPaperBankDocumentId()).isBlank()
                && !hasFrozenCommonPaymentRoute(invoice);
    }

    /**
     * Allows a legacy delivered successor to enter the normal unpaid repricing cycle only
     * when it has no started payment, issued document, or unresolved delivery.
     */
    public boolean canRepriceDeliveredSuccessor(CommonInvoice invoice) {
        if (invoice == null || invoice.getId() == null
                || !safeToReprice(invoice)
                || (invoice.getStatus() != CommonInvoiceStatus.INVOICED && invoice.getStatus() != CommonInvoiceStatus.REMINDER)
                || invoice.getSentAt() == null || invoice.getPaidKopecks() > 0 || invoice.getClientReportedAt() != null
                || !normalize(invoice.getLastError()).isBlank() || !normalize(invoice.getPaperBankDocumentId()).isBlank()
                || paymentRefRepository.existsByInvoice_IdAndStatusIn(invoice.getId(), SUCCESSOR_SUPERSEDE_BLOCKING_PAYMENT_REF_STATUSES)) {
            return false;
        }
        List<CommonInvoiceOrder> active = invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId()).stream()
                .filter(CommonInvoiceOrder::isActiveMembership).toList();
        return !active.isEmpty() && active.stream().noneMatch(this::hasBadReviewSuccessorPaymentEvidence);
    }

    /** The active legacy successor whose first in-place repricing starts the unpaid cycle. */
    public Long deliveredSuccessorForRepricing(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return null;
        }
        CommonInvoice invoice = invoiceOrderRepository.findByOrderIdWithInvoice(orderId)
                .map(CommonInvoiceOrder::getInvoice).orElse(null);
        return canRepriceDeliveredSuccessor(invoice) ? invoice.getId() : null;
    }

    void markBadReviewSupplementAttention(CommonInvoice invoice, Long orderId, Long taskId, String reason) {
        if (invoice.getStatus() == CommonInvoiceStatus.UNPAID) {
            invoice.setPreviousStatus(CommonInvoiceStatus.UNPAID.name());
        }
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setNextReminderAt(null);
        invoice.setLastError(limit(BAD_REVIEW_SUPPLEMENT_REQUIRED + " source_invoice=" + invoice.getId() + ";order=" + orderId + ";task=" + taskId + ";reason=" + reason, 512));
        invoiceRepository.save(invoice);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Long lockForOrderDeletion(Long orderId) {
        var membership = invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId);
        if (membership.isEmpty()) {
            orderAggregateMutationLockService.lock(orderId);
            if (invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId).isPresent()) {
                throw invoiceMembershipChanged("заказ включён в общий счёт во время удаления; обновите карточку");
            }
            return null;
        }
        Long invoiceId = membership.get().getInvoice().getId();
        Set<Long> orderIds = settlementService.lockInvoiceOrderAggregates(invoiceId);
        if (!orderIds.contains(orderId)) throw invoiceMembershipChanged("состав общего счёта изменился");
        lockPaymentLinksForOrders(orderIds);
        lockedInvoiceAfterOrderPrelude(invoiceId).orElseThrow(() -> invoiceMembershipChanged("общий счёт исчез"));
        settlementService.ensureInvoiceMembershipUnchanged(invoiceId, orderIds);
        return invoiceId;
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void detachForOrderDeletion(Long orderId, Long expectedInvoiceId) {
        var membership = invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId);
        Long currentInvoiceId = membership.map(CommonInvoiceOrder::getInvoice).map(CommonInvoice::getId).orElse(null);
        if (!Objects.equals(expectedInvoiceId, currentInvoiceId)) {
            throw invoiceMembershipChanged("заказ относится к другому общему счёту; обновите карточку");
        }
        if (currentInvoiceId != null) detachOrder(currentInvoiceId, orderId);
        if (invoiceOrderRepository.existsByOrder_Id(orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Заказ сохранён в истории общего счёта. Для сохранения платёжной истории используйте архивирование");
        }
    }

    @Transactional
    public CommonInvoiceDetailsResponse detachOrder(Long invoiceId, Long orderId) {
        return detachOrder(invoiceId, orderId, true);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public CommonInvoiceDetailsResponse detachOrderForArchive(Long invoiceId, Long orderId) {
        return detachOrder(invoiceId, orderId, false);
    }

    private CommonInvoiceDetailsResponse detachOrder(Long invoiceId, Long orderId, boolean restoreStandaloneStatus) {
        Set<Long> orderIds = settlementService.lockInvoiceOrderAggregates(invoiceId);
        Map<Long, List<PaymentLink>> paymentLinks = lockPaymentLinksForOrders(orderIds);
        CommonInvoice invoice = lockedInvoiceAfterOrderPrelude(invoiceId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Общий счет не найден"));
        settlementService.ensureInvoiceMembershipUnchanged(invoiceId, orderIds);
        ensureCommonInvoiceVisibleForCurrentUser(invoice);
        ensureCommonInvoiceCanChangePositions(invoice);
        settlementService.ensureNoCompetingStandaloneRoutesOrThrow(paymentLinks);
        CommonInvoiceOrder item = invoiceOrderRepository.findByOrderIdWithInvoice(orderId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден в общем счете"));
        if (!invoice.getId().equals(item.getInvoice().getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ относится к другому общему счету");
        }
        for (CommonInvoiceOrder position : invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId)) {
            String reason = CommonInvoiceCompositionService.itemBlockReason(position);
            if (reason != null || position.getOrder().isComplete() || position.getOrder().getPayDay() != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "В составе счёта есть платёжные данные. Сначала выполните сверку оплаты");
            }
        }
        compositionService.prepareChange(invoice, item);
        boolean publicationAttention = CommonInvoiceCompositionService.isPublicationAttention(invoice);
        Order order = item.getOrder();
        if (item.isPaid()) {
            try {
                closeOrderAsPaidWithoutNextOrder(order, true);
            } catch (Exception e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ отмечен оплаченным, но не удалось закрыть его отдельно", e);
            }
        } else if (restoreStandaloneStatus) {
            restoreDetachedOrderStatus(order, item.getOriginalOrderStatusTitle());
        }
        invoiceOrderRepository.delete(item);
        entityManager.flush();
        List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
        if (publicationAttention && publicationFailureRemoved(invoice, items)) {
            invoice.setStatus(CommonInvoiceStatus.COLLECTING);
            invoice.setLastError(null);
        }
        settlementService.refreshInvoiceAmounts(invoice, items);
        if (attentionError(invoice).startsWith("amount_calc_failed:")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Не удалось пересчитать оставшиеся заказы. Состав счёта и резерв не изменены");
        }
        publicationBlockerService.reconcileInvoice(invoiceId);
        if (items.isEmpty()) {
            invoice.setStatus(CommonInvoiceStatus.DISABLED);
            invoice.setNextReminderAt(null);
            invoice.setLastError("empty: в общем счете нет заказов");
            invoiceRepository.save(invoice);
            List<CommonInvoicePaymentRef> paymentRefs = paymentRefEvidenceRows(invoice);
            return new CommonInvoiceDetailsResponse(toInvoiceSummary(invoice, List.of()), List.of(), List.of(), List.of(), toPaymentRefEvidence(paymentRefs, Map.of()), paymentEvidenceToken(invoice, paymentRefs));
        }
        if (isInvoiceReady(invoiceId) && invoice.getStatus() == CommonInvoiceStatus.COLLECTING) {
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoiceRepository.save(invoice);
            markInvoiceOrdersPublished(items);
        }
        return invoiceAfterOrderPrelude(invoiceId);
    }

    boolean publicationFailureRemoved(CommonInvoice invoice, List<CommonInvoiceOrder> remaining) {
        var failedOrder = java.util.regex.Pattern.compile("\\border=(\\d+)(?:;|\\s|$)").matcher(normalize(invoice.getLastError()));
        if (failedOrder.find()) {
            String id = failedOrder.group(1);
            return remaining.stream().noneMatch(item -> item.getOrder() != null
                    && id.equals(String.valueOf(item.getOrder().getId()))
                    && Set.of("В проверку", "На проверке", "Коррекция").contains(statusTitle(item.getOrder())));
        }
        return remaining.stream().noneMatch(item -> Set.of("В проверку", "На проверке", "Коррекция").contains(statusTitle(item.getOrder())));
    }

    /** Internal server policy. The caller archives the locked order in the same transaction.
     * Membership stays in history; only current composition changes. Payment evidence aborts the operation. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Map<String, Object> archiveReviewMembershipAfterReminders(Long orderId) {
        var original = invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId);
        if (original.isEmpty()) return Map.of();
        Long invoiceId = original.get().getInvoice().getId();
        var invoice = lockedInvoiceAfterOrderPrelude(invoiceId).orElseThrow();
        var item = invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId).orElseThrow();
        String sourceStatus = statusTitle(item.getOrder());
        boolean waitingForClientText = "Новый".equals(sourceStatus) && item.getOrder().isWaitingForClient();
        if (!invoiceId.equals(item.getInvoice().getId()) || !("На проверке".equals(sourceStatus) || waitingForClientText)
                || item.getOrder().isComplete() || item.getOrder().getPayDay() != null
                || invoice.getPaidKopecks() != 0 || invoice.getSentAt() != null || invoice.getClientReportedAt() != null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Общий счёт уже изменён или содержит оплату; автоархив остановлен");
        ensureNoOperationInProgress(invoice);
        ensureDeletionDetachHasNoPaymentState(invoice, item);
        var snapshot = Map.<String,Object>of("invoiceId",invoiceId,"membershipId",item.getId(),
                "orderId",orderId,"amountKopecks",item.getAmountKopecks(),"invoiceAmountKopecks",invoice.getAmountKopecks(),
                "invoiceStatus",invoice.getStatus().name(),"originalStatus",normalize(item.getOriginalOrderStatusTitle()));
        item.setArchiveSourceOrderStatusTitle(sourceStatus);
        item.setSilenceArchivedAt(LocalDateTime.now());
        item.setActiveMembership(false);
        invoiceOrderRepository.save(item);
        entityManager.flush();
        var remaining = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
        if (remaining.isEmpty()) {
            invoice.setPreviousStatus(invoice.getStatus().name());
            invoice.setStatus(CommonInvoiceStatus.ARCHIVED);
            invoice.setClosedAt(LocalDateTime.now());
            invoice.setClosedBy("system:seven_client_reminders");
            invoice.setCloseReason("Нет ответа после 7 напоминаний");
            invoice.setNextReminderAt(null);
            invoice.setLastError(null);
            invoiceRepository.save(invoice);
        } else {
            recalculateInvoice(invoice, remaining);
            publicationBlockerService.reconcileInvoice(invoiceId);
        }
        return snapshot;
    }

    /**
     * Narrow compatibility path for deleting an untouched order created by the
     * next-order automation after cancellation of its source payment. This is
     * not a hard-delete bypass: it locks and revalidates the order, invoice and
     * membership, and refuses to detach anything carrying payment state.
     */
    @Transactional
    public boolean detachOrderForDeletion(Long orderId) {
        return detachOrderForDeletion(orderId, false);
    }

    /**
     * {@code allowUnpublishedWork}: a paper invoice payment cancelled by the owner also takes back an auto-created
     * next order already sent to the client for text approval. The caller has checked that nothing of it was
     * published, paid or issued by the bank; the payment-state checks below still apply.
     */
    @Transactional
    public boolean detachOrderForDeletion(Long orderId, boolean allowUnpublishedWork) {
        Order order = orderAggregateMutationLockService.lock(orderId);
        boolean autoCreated = nextOrderRequests.lockCreatedOrigin(orderId);
        boolean statusAllowed = allowUnpublishedWork
                ? UNPUBLISHED_WORK_STATUSES_FOR_DELETION.contains(statusTitle(order)) && order.getPayDay() == null
                : "Новый".equals(statusTitle(order));
        if (!autoCreated || !statusAllowed || order.getCounter() > 0 || order.isComplete()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Автосозданный следующий заказ уже изменен и не может быть безопасно удален");
        }
        Optional<CommonInvoiceOrder> snapshot = invoiceOrderRepository.findByOrderIdWithInvoice(orderId);
        if (snapshot.isEmpty()) {
            return false;
        }
        Long invoiceId = snapshot.map(CommonInvoiceOrder::getInvoice).map(CommonInvoice::getId).orElseThrow(() -> invoiceMembershipChanged("у позиции отсутствует общий счет"));
        CommonInvoice invoice = lockedInvoiceAfterOrderPrelude(invoiceId).orElseThrow(() -> invoiceMembershipChanged("общий счет исчез во время удаления заказа"));
        CommonInvoiceOrder item = invoiceOrderRepository.findMembershipByOrderIdForRead(orderId).orElseThrow(() -> invoiceMembershipChanged("позиция исчезла во время удаления заказа"));
        Long currentInvoiceId = item.getInvoice() == null ? null : item.getInvoice().getId();
        if (!Objects.equals(invoiceId, currentInvoiceId)) {
            throw invoiceMembershipChanged("позиция перешла в другой общий счет");
        }
        ensureNoOperationInProgress(invoice);
        ensureDeletionDetachHasNoPaymentState(invoice, item);
        int deleted = invoiceOrderRepository.deleteByOrderId(orderId);
        if (deleted != 1) {
            throw invoiceMembershipChanged("позиция не была отвязана");
        }
        List<CommonInvoiceOrder> remainingItems = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
        if (remainingItems.isEmpty()) {
            invoice.setStatus(CommonInvoiceStatus.DISABLED);
            invoice.setAmountKopecks(0);
            invoice.setPaidKopecks(0);
            invoice.setNextReminderAt(null);
            invoice.setLastError("empty: автосозданный заказ удален после отмены оплаты");
            invoiceRepository.save(invoice);
        } else {
            recalculateInvoice(invoice, remainingItems);
            promoteCollectingInvoiceToReadyIfPossible(invoice, remainingItems);
        }
        publicationBlockerService.reconcileInvoice(invoiceId);
        return true;
    }

    void ensureDeletionDetachHasNoPaymentState(CommonInvoice invoice, CommonInvoiceOrder item) {
        boolean itemHasPayment = item.isPaid() || item.isUnpaid() || item.getPaidAt() != null || !normalize(item.getPaymentMethod()).isBlank() || !normalize(item.getManualPaidBy()).isBlank() || !normalize(item.getManualPaymentComment()).isBlank() || !normalize(item.getManualPaymentReceiptUrl()).isBlank();
        boolean invoiceHasInitOrBinding = PAYMENT_INIT_IN_PROGRESS.equals(normalize(invoice.getLastError())) || !normalize(invoice.getTbankOrderId()).isBlank() || !normalize(invoice.getTbankPaymentId()).isBlank() || !normalize(invoice.getTbankTerminalKey()).isBlank() || invoice.getTbankPaymentAmountKopecks() != null || invoice.getTbankPaymentCreatedAt() != null || !normalize(invoice.getPaymentUrl()).isBlank();
        boolean invoiceCanChange = invoice.getStatus() == CommonInvoiceStatus.COLLECTING || invoice.getStatus() == CommonInvoiceStatus.READY;
        boolean activeRefs = paymentRefRepository.existsByInvoice_IdAndStatusIn(invoice.getId(), DELETION_DETACH_BLOCKING_PAYMENT_REF_STATUSES);
        if (itemHasPayment || invoiceHasInitOrBinding || !invoiceCanChange || activeRefs || hasFrozenCommonPaymentRoute(invoice)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ связан с общим счетом, который уже содержит платежные данные; нужна ручная проверка");
        }
    }

    Optional<CommonBillingAccount> enabledAccountForCompany(Long companyId) {
        return accountCompanyRepository.findEnabledLinksForCompany(companyId).stream().map(CommonBillingAccountCompany::getAccount).findFirst();
    }

    Optional<CommonInvoice> lockedInvoice(Long invoiceId) {
        return settlementService.lockedInvoice(invoiceId);
    }

    Optional<CommonInvoice> lockedInvoiceAfterOrderPrelude(Long invoiceId) {
        return settlementService.lockedInvoiceAfterOrderPrelude(invoiceId);
    }

    Map<Long, Order> lockOrderAggregatesWithEntities(Collection<Long> orderIds) {
        return settlementService.lockOrderAggregatesWithEntities(orderIds);
    }

    Map<Long, List<PaymentLink>> lockPaymentLinksForOrders(Collection<Long> orderIds) {
        return invoiceInitialization.lockPaymentLinksForOrders(orderIds);
    }

    int closeProvablyUnstartedStandaloneRoutesOrThrow(Map<Long, List<PaymentLink>> paymentLinksByOrder, Long invoiceId) {
        return invoiceInitialization.closeProvablyUnstartedStandaloneRoutesOrThrow(paymentLinksByOrder, invoiceId);
    }

    /**
     * An UNPAID marker is the expected source state for a bad-review successor,
     * not evidence that money moved. Only durable settlement/evidence fields
     * make cloning that position unsafe.
     */
    boolean hasBadReviewSuccessorPaymentEvidence(CommonInvoiceOrder item) {
        return item != null && (item.isPaid() || item.getPaidAt() != null || item.getSourcePaymentLinkId() != null || !normalize(item.getPaymentMethod()).isBlank() || !normalize(item.getManualPaidBy()).isBlank() || !normalize(item.getManualPaymentComment()).isBlank() || !normalize(item.getManualPaymentReceiptUrl()).isBlank());
    }

    boolean isManualPayment(PaymentLink link) {
        return settlementService.isManualPayment(link);
    }

    <T> T writeTransaction(Supplier<T> action) {
        return settlementService.writeTransaction(action);
    }

    void sendInvoiceAfterCommit(Long invoiceId, boolean manual) {
        settlementService.sendInvoiceAfterCommit(invoiceId, manual);
    }

    boolean deferReadyCommonInvoiceFinalizationUntilAfterCommit(CommonInvoice invoice) {
        if (invoice == null || invoice.getId() == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return false;
        }
        Long invoiceId = invoice.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

            @Override
            public void afterCommit() {
                try {
                    finalizeReadyPublicationInvoice(invoiceId, null);
                } catch (RuntimeException e) {
                    // Ready flags and any PREPAID ref are durable. A later
                    // refresh retries under the same canonical lock order.
                    log.warn("Не удалось завершить готовый общий счет {} после коммита", invoiceId, e);
                }
            }
        });
        return true;
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public boolean finalizePublishedInvoiceForOrder(long orderId) {
        // Scalar discovery precedes a fresh transaction which locks every member
        // Order in ascending order, then account/invoice and revalidates membership.
        var binding = invoiceOrderRepository.findCurrentInvoiceBindingsByOrderIds(List.of(orderId)).stream().findFirst();
        return binding.isEmpty() || finalizeReadyPublicationInvoice(binding.orElseThrow().getInvoiceId(), orderId);
    }

    boolean finalizeReadyPublicationInvoice(Long invoiceId, Long expectedOrderId) {
        return writeTransaction(() -> {
            CommonInvoice locked = lockedInvoice(invoiceId).orElse(null);
            if (locked == null) return true;
            List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
            if (expectedOrderId != null && items.stream().noneMatch(item -> item.isActiveMembership()
                    && item.getOrder() != null && Objects.equals(expectedOrderId, item.getOrder().getId()))) return false;
            // Replaying an acknowledged phase must never resurrect a terminal,
            // attention or already delivered invoice or re-send an existing READY one.
            if (locked.getStatus() != CommonInvoiceStatus.COLLECTING) return true;
            if (items.stream().map(CommonInvoiceOrder::getOrder).filter(Objects::nonNull)
                    .map(this::statusTitle)
                    .anyMatch(title -> Set.of("Не оплачено", "Бан", "Архив").contains(title == null ? "" : title))) return true;
            if (!allOrdersReady(items)) return false;
            recalculateInvoice(locked, items);
            if (applyCommonInvoicePrepaymentIfReady(locked, items)) return true;
            if (!isInvoiceReady(invoiceId)) return false;
            locked.setStatus(CommonInvoiceStatus.READY);
            invoiceRepository.save(locked);
            markInvoiceOrdersPublished(items);
            if (immediateClientMessagesEnabled()) sendInvoiceAfterCommit(invoiceId, false);
            else {
                locked.setLastError("auto_send_disabled: моментальные клиентские сообщения выключены");
                invoiceRepository.save(locked);
            }
            // READY/PARTIALLY_PAID are already durable sources for the existing
            // unsent-invoice scheduler if its immediate-send callback is lost.
            return true;
        });
    }

    void ensureCompanyNotEnabledInAnotherAccount(Long accountId, Long companyId) {
        accountCompanyRepository.findConfiguredEnabledLinksForCompany(companyId).stream().filter(link -> !link.getAccount().getId().equals(accountId)).findFirst().ifPresent(link -> {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Компания уже включена в общий счет: " + link.getAccount().getName());
        });
    }

    boolean isEnabledCompanyLink(Long accountId, Long companyId, CommonBillingAccount account) {
        if (account == null || !account.isEnabled() || !Objects.equals(accountId, account.getId())) {
            return false;
        }
        return accountCompanyRepository.findByAccount_IdAndCompany_Id(accountId, companyId).map(CommonBillingAccountCompany::isEnabled).orElse(false);
    }

    List<CommonInvoice> currentInvoiceSnapshots(Long accountId) {
        if (accountId == null) {
            return List.of();
        }
        return invoiceRepository.findCurrentForAccount(accountId, ATTACHABLE_INVOICE_STATUSES, PageRequest.of(0, 50));
    }

    Set<Long> invoiceIds(Collection<CommonInvoice> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return Set.of();
        }
        return invoices.stream().filter(Objects::nonNull).map(CommonInvoice::getId).filter(Objects::nonNull).collect(Collectors.toCollection(TreeSet::new));
    }

    Map<Long, InvoiceOrderBinding> invoiceBindings(Collection<Long> invoiceIds) {
        return settlementService.invoiceBindings(invoiceIds);
    }

    Map<Long, CommonInvoice> loadInvoiceSnapshots(Collection<Long> invoiceIds) {
        return settlementService.loadInvoiceSnapshots(invoiceIds);
    }

    Map<Long, CommonBillingAccount> lockAccountsInCanonicalOrder(Map<Long, CommonBillingAccount> snapshots) {
        return settlementService.lockAccountsInCanonicalOrder(snapshots);
    }

    Map<Long, CommonInvoice> lockInvoicesInCanonicalOrder(Map<Long, CommonInvoice> snapshots) {
        return settlementService.lockInvoicesInCanonicalOrder(snapshots);
    }

    ResponseStatusException invoiceMembershipChanged(String detail) {
        return settlementService.invoiceMembershipChanged(detail);
    }

    CommonInvoiceOrder attachOrderToCurrentInvoice(CommonBillingAccount accountSnapshot, Long orderId, Long expectedCompanyId) {
        if (accountSnapshot == null || accountSnapshot.getId() == null || orderId == null || expectedCompanyId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Не выбраны заказ, компания или общий плательщик");
        }
        Long accountId = accountSnapshot.getId();
        List<CommonInvoice> invoiceSnapshots = currentInvoiceSnapshots(accountId);
        Set<Long> expectedInvoiceIds = invoiceIds(invoiceSnapshots);
        Map<Long, InvoiceOrderBinding> expectedBindings = invoiceBindings(expectedInvoiceIds);
        Set<Long> orderIdsToLock = new TreeSet<>(expectedBindings.keySet());
        orderIdsToLock.add(orderId);
        Map<Long, Order> lockedOrders = lockOrderAggregatesWithEntities(orderIdsToLock);
        specialistReviewGuard.requireNoPendingReview(orderId);
        Map<Long, List<PaymentLink>> lockedPaymentLinks = lockPaymentLinksForOrders(Set.of(orderId));
        closeProvablyUnstartedStandaloneRoutesOrThrow(lockedPaymentLinks, null);
        Map<Long, CommonBillingAccount> lockedAccounts = lockAccountsInCanonicalOrder(Map.of(accountId, accountSnapshot));
        Map<Long, CommonInvoice> lockedInvoices = lockInvoicesInCanonicalOrder(loadInvoiceSnapshots(expectedInvoiceIds));
        Order lockedOrder = lockedOrders.get(orderId);
        if (lockedOrder == null || lockedOrder.getCompany() == null || !Objects.equals(expectedCompanyId, lockedOrder.getCompany().getId())) {
            throw invoiceMembershipChanged("компания заказа изменилась");
        }
        if (invoiceOrderRepository.findMembershipByOrderIdForRead(orderId).isPresent()) {
            throw invoiceMembershipChanged("заказ уже привязан к общему счету");
        }
        CommonBillingAccount lockedAccount = lockedAccounts.get(accountId);
        if (!isEnabledCompanyLink(accountId, expectedCompanyId, lockedAccount)) {
            throw invoiceMembershipChanged("связь компании с общим плательщиком изменилась");
        }
        ensureCompanyNotEnabledInAnotherAccount(accountId, expectedCompanyId);
        Set<Long> currentInvoiceIds = invoiceIds(currentInvoiceSnapshots(accountId));
        if (!currentInvoiceIds.equals(expectedInvoiceIds) || !invoiceBindings(currentInvoiceIds).equals(expectedBindings)) {
            throw invoiceMembershipChanged("топология открытого общего счета изменилась");
        }
        List<CommonInvoice> currentInvoices = currentInvoiceIds.stream().sorted().map(lockedInvoices::get).filter(Objects::nonNull).toList();
        CommonInvoice invoice = currentInvoices.isEmpty() ? createInvoice(lockedAccount) : normalizeAttachableInvoices(lockedAccount, currentInvoices);
        CommonInvoiceOrder item = attachOrderWithoutInvoiceRefresh(invoice, lockedOrder);
        consumeVerifiedManualRouteAfterAttach(invoice, lockedPaymentLinks);
        List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId());
        recalculateInvoice(invoice, items);
        alignAttachedOrderStatuses(invoice, items);
        publicationBlockerService.reconcileInvoice(invoice.getId());
        return item;
    }

    CommonInvoiceOrder attachOrderWithoutInvoiceRefresh(CommonInvoice invoice, Order order) {
        ensureCommonPaymentRouteAllowsCompositionChange(invoice);
        CommonInvoiceOrder item = new CommonInvoiceOrder();
        item.setInvoice(invoice);
        item.setOrder(order);
        item.setOrdinaryAfterPaperCancel(order.isAutomaticInvoicePaymentMode()
                && order.getPaperBillingPayerChoiceId()!=null
                && CommonInvoiceRouteState.isOwnerPaperInvoice(invoice));
        Long payable = payableKopecksOrMarkAttention(invoice, order);
        item.setAmountKopecks(payable == null ? 0 : payable);
        item.setOriginalOrderStatusTitle(limit(statusTitle(order), 64));
        item.setReady(payable != null && READY_ON_ATTACH_STATUSES.contains(statusTitle(order))
                && !hasActiveRecovery(item));
        return invoiceOrderRepository.save(item);
    }

    /** The caller owns the order and invoice locks for the changed composition. */
    void alignAttachedOrderStatuses(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        if (!ATTACHABLE_INVOICE_STATUSES.contains(invoice.getStatus()) || !"STANDARD".equals(invoice.getInvoicePurpose())) {
            return;
        }
        if (invoice.getStatus() == CommonInvoiceStatus.READY && !areInvoiceItemsReady(items)) {
            invoice.setStatus(CommonInvoiceStatus.COLLECTING);
            invoiceRepository.save(invoice);
        }
        String target = invoice.getStatus() == CommonInvoiceStatus.READY ? STATUS_PUBLIC : STATUS_WAITING_COMMON_INVOICE;
        for (CommonInvoiceOrder item : items) {
            Order order = item.getOrder();
            if (!item.isActiveMembership() || !item.isReady() || item.isPaid() || item.isUnpaid()
                    || item.isOrdinaryAfterPaperCancel() || order == null || order.isComplete()) continue;
            String current = statusTitle(order);
            if (READY_ON_ATTACH_STATUSES.contains(current) && !target.equals(current)) {
                order.setStatus(orderStatusService.getOrderStatusByTitle(target));
                orderRepository.save(order);
            }
        }
    }

    void consumeVerifiedManualRouteAfterAttach(CommonInvoice invoice, Map<Long, List<PaymentLink>> paymentLinksByOrder) {
        if (invoice == null || invoice.getId() == null || paymentLinksByOrder == null || paymentLinksByOrder.isEmpty()) {
            return;
        }
        paymentLinksByOrder.values().stream().flatMap(Collection::stream).filter(Objects::nonNull).filter(link -> link.getStatus() == PaymentLinkStatus.CANCELED).filter(this::isManualPayment).filter(link -> normalize(link.getLastError()).startsWith(MANUAL_PAYMENT_ABSENT_VERIFIED_PREFIX)).forEach(link -> {
            link.setLastError(limit(COMMON_INVOICE_ROUTE_ATTACHED_PREFIX + "invoice=" + invoice.getId() + "; " + normalize(link.getLastError()), 512));
            paymentLinkRepository.save(link);
        });
    }

    CommonInvoice normalizeAttachableInvoices(CommonBillingAccount account, List<CommonInvoice> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return createInvoice(account);
        }
        invoices.forEach(this::ensureCommonPaymentRouteAllowsCompositionChange);
        CommonInvoice target = invoices.stream().min(Comparator.comparing(invoice -> invoice.getId() == null ? Long.MAX_VALUE : invoice.getId())).orElseGet(() -> createInvoice(account));
        List<CommonInvoice> duplicates = invoices.stream().filter(invoice -> invoice.getId() != null && !invoice.getId().equals(target.getId())).toList();
        if (duplicates.isEmpty()) {
            return target;
        }
        List<Long> duplicateIds = duplicates.stream().map(CommonInvoice::getId).toList();
        List<CommonInvoiceOrder> movedItems = invoiceOrderRepository.findByInvoiceIdsWithOrders(duplicateIds);
        LocalDateTime movedAt = LocalDateTime.now();
        for (CommonInvoiceOrder item : movedItems) {
            item.setInvoice(target);
            item.setInvoiceLinkedAt(movedAt);
            item.setPublicationBlockerSince(null);
        }
        if (!movedItems.isEmpty()) {
            invoiceOrderRepository.saveAll(movedItems);
        }
        for (CommonInvoice duplicate : duplicates) {
            duplicate.setStatus(CommonInvoiceStatus.DISABLED);
            duplicate.setNextReminderAt(null);
            duplicate.setLastError("merged_into: common_invoice_" + target.getId());
            invoiceRepository.save(duplicate);
        }
        List<CommonInvoiceOrder> targetItems = invoiceOrderRepository.findByInvoiceIdWithOrders(target.getId());
        recalculateInvoice(target, targetItems);
        promoteCollectingInvoiceToReadyIfPossible(target, targetItems);
        publicationBlockerService.reconcileInvoice(target.getId());
        log.warn("Объединены дубли открытых общих счетов accountId={}, targetInvoice={}, duplicates={}", account == null ? null : account.getId(), target.getId(), duplicateIds);
        return target;
    }

    CommonInvoice createInvoice(CommonBillingAccount account) {
        CommonInvoice invoice = new CommonInvoice();
        invoice.setAccount(account);
        // «Номер карты сотрудника» chosen for an earlier invoice is not a company setting: a new invoice starts with the
        // ordinary choice. Paper invoices and the owner's bank link stay the company's preference.
        invoice.setInvoicePaymentMode(account == null || account.getInvoicePaymentMode() == null
                || account.getInvoicePaymentMode() == InvoicePaymentMode.EMPLOYEE_REQUISITES
                ? InvoicePaymentMode.AUTO_ROUTING : account.getInvoicePaymentMode());
        invoice.setToken(randomToken());
        invoice.setTitle(account.getName() + " - общий счет");
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        return invoiceRepository.save(invoice);
    }

    boolean isInvoiceReady(Long invoiceId) {
        List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
        return areInvoiceItemsReady(items);
    }

    void promoteCollectingInvoiceToReadyIfPossible(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        manualPaymentWorkflow.promoteCollectingInvoiceToReadyIfPossible(invoice, items);
    }

    boolean areInvoiceItemsReady(List<CommonInvoiceOrder> items) {
        return settlementService.areInvoiceItemsReady(items);
    }

    void ensureCommonInvoiceNotNeedsAttention(CommonInvoice invoice) {
        manualPaymentWorkflow.ensureCommonInvoiceNotNeedsAttention(invoice);
    }

    void ensureNoOperationInProgress(CommonInvoice invoice) {
        invoiceInitialization.ensureNoOperationInProgress(invoice);
    }

    void ensureCommonInvoiceCanChangePositions(CommonInvoice invoice) {
        if (invoice == null) {
            return;
        }
        if (invoice.getStatus() == CommonInvoiceStatus.PAID || invoice.getStatus() == CommonInvoiceStatus.UNPAID || invoice.getStatus() == CommonInvoiceStatus.BAN || invoice.getStatus() == CommonInvoiceStatus.DISABLED || invoice.getStatus() == CommonInvoiceStatus.ARCHIVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Закрытый общий счет нельзя менять");
        }
    }

    String attentionError(CommonInvoice invoice) {
        return settlementService.attentionError(invoice);
    }

    boolean applyCommonInvoicePrepaymentIfReady(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        return settlementService.applyCommonInvoicePrepaymentIfReady(invoice, items);
    }

    void closeOrderAsPaidWithoutNextOrder(Order order) throws Exception {
        settlementService.closeOrderAsPaidWithoutNextOrder(order);
    }

    void closeOrderAsPaidWithoutNextOrder(Order order, boolean standalonePaymentAlreadyConfirmed) throws Exception {
        settlementService.closeOrderAsPaidWithoutNextOrder(order, standalonePaymentAlreadyConfirmed);
    }

    String orderFailureLabel(CommonInvoiceOrder item) {
        return settlementService.orderFailureLabel(item);
    }

    String orderFailureLabel(Order order) {
        return settlementService.orderFailureLabel(order);
    }

    void recalculateInvoice(CommonInvoice invoice) {
        settlementService.recalculateInvoice(invoice);
    }

    void recalculateInvoice(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        settlementService.recalculateInvoice(invoice, items);
    }

    private boolean payableUnchanged(CommonInvoiceOrder item) {
        if (item == null || item.getOrder() == null) {
            return false;
        }
        try {
            return amountKopecks(payableSum(item.getOrder())) == item.getAmountKopecks();
        } catch (RuntimeException e) {
            // Unknown amount: keep the conservative path (manual supplement check).
            return false;
        }
    }

    Long payableKopecksOrMarkAttention(CommonInvoice invoice, Order order) {
        try {
            return amountKopecks(payableSum(order));
        } catch (AmountCalculationException e) {
            log.warn("Не удалось посчитать сумму общего счета {} для заказа {}", invoice == null ? null : invoice.getId(), order == null ? null : order.getId(), e);
            markAmountCalculationFailed(invoice, List.of(orderFailureLabel(order)));
            return null;
        }
    }

    void markAmountCalculationFailed(CommonInvoice invoice, List<String> amountFailures) {
        settlementService.markAmountCalculationFailed(invoice, amountFailures);
    }

    List<CommonInvoicePaymentRef> paymentRefEvidenceRows(CommonInvoice invoice) {
        return invoiceDetailsAssembler.paymentRefEvidenceRows(invoice);
    }

    List<CommonInvoicePaymentRefResponse> toPaymentRefEvidence(List<CommonInvoicePaymentRef> paymentRefs, Map<String, String> terminalLabels) {
        return invoiceDetailsAssembler.toPaymentRefEvidence(paymentRefs, terminalLabels);
    }

    String paymentEvidenceToken(CommonInvoice invoice, List<CommonInvoicePaymentRef> paymentRefs) {
        return invoiceDetailsAssembler.paymentEvidenceToken(invoice, paymentRefs);
    }

    CommonInvoiceSummaryResponse toInvoiceSummary(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        return invoicePresenter.toInvoiceSummary(invoice, items);
    }

    CommonInvoiceSummaryResponse toInvoiceSummary(CommonInvoice invoice, List<CommonInvoiceOrder> items, String tbankTerminalLabel) {
        return invoicePresenter.toInvoiceSummary(invoice, items, tbankTerminalLabel);
    }

    void ensureCommonInvoiceVisibleForCurrentUser(CommonInvoice invoice) {
        manualPaymentWorkflow.ensureCommonInvoiceVisibleForCurrentUser(invoice);
    }

    boolean allOrdersReady(List<CommonInvoiceOrder> items) {
        return settlementService.allOrdersReady(items);
    }

    boolean hasActiveRecovery(List<CommonInvoiceOrder> items) {
        return settlementService.hasActiveRecovery(items);
    }

    boolean hasActiveRecovery(CommonInvoiceOrder item) {
        return settlementService.hasActiveRecovery(item);
    }

    boolean hasFrozenCommonPaymentRoute(CommonInvoice invoice) {
        return manualPaymentWorkflow.hasFrozenCommonPaymentRoute(invoice);
    }

    void ensureCommonPaymentRouteAllowsCompositionChange(CommonInvoice invoice) {
        if (hasFrozenCommonPaymentRoute(invoice)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Состав общего счета уже зафиксирован платежным маршрутом. Создайте следующий общий счет.");
        }
    }

    boolean immediateClientMessagesEnabled() {
        return settlementService.immediateClientMessagesEnabled();
    }

    void restoreDetachedOrderStatus(Order order, String originalStatus) {
        if (order == null || order.getId() == null) {
            return;
        }
        String targetStatus = normalize(originalStatus);
        if (targetStatus.isBlank() || STATUS_WAITING_COMMON_INVOICE.equals(targetStatus)) {
            targetStatus = STATUS_PUBLIC;
        }
        if (STATUS_PUBLIC.equals(statusTitle(order)) && ACTIVE_WORK_STATUSES.contains(targetStatus)) {
            // The order may have finished publication while it belonged to the
            // common invoice. Its pre-invoice work status is no longer current.
            return;
        }
        order.setStatus(orderStatusService.getOrderStatusByTitle(targetStatus));
        orderRepository.save(order);
    }

    void markOrderWaitingCommonInvoice(Order order) {
        if (order == null || STATUS_WAITING_COMMON_INVOICE.equals(statusTitle(order))) {
            return;
        }
        order.setStatus(orderStatusService.getOrderStatusByTitle(STATUS_WAITING_COMMON_INVOICE));
        orderRepository.save(order);
    }

    void markInvoiceOrdersPublished(Long invoiceId) {
        settlementService.markInvoiceOrdersPublished(invoiceId);
    }

    void markInvoiceOrdersPublished(List<CommonInvoiceOrder> items) {
        settlementService.markInvoiceOrdersPublished(items);
    }

    BigDecimal payableSum(Order order) {
        return settlementService.payableSum(order);
    }

    long amountKopecks(BigDecimal amount) {
        return settlementService.amountKopecks(amount);
    }

    String statusTitle(Order order) {
        return settlementService.statusTitle(order);
    }

    String randomToken() {
        return CommonInvoicePaymentIdentity.randomToken();
    }

    String normalize(String value) {
        return settlementService.normalize(value);
    }

    String limit(String value, int max) {
        return settlementService.limit(value, max);
    }

    static final String ORDER_NOT_RETURNED = "Заказ не возвращён, счёт не изменён. ";

    static final String RETURN_KEEP_SEPARATE = "Что делать: ведите заказ отдельно — он оплачивается своим счётом.";

    /**
     * The «Вернуть заказ в счёт» window: unattached orders of this link's enabled companies in the
     * statuses the company backfill takes. Nothing is offered once the composition is fixed.
     */
    @Transactional(readOnly = true)
    public com.hunt.otziv.common_billing.dto.CommonInvoiceReturnableOrdersResponse returnableOrders(Long invoiceId) {
        CommonInvoice invoice = invoiceRepository.findByIdWithAccount(invoiceId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Общий счет не найден"));
        ensureCommonInvoiceVisibleForCurrentUser(invoice);
        String blocked = returnBlockReason(invoice);
        return new com.hunt.otziv.common_billing.dto.CommonInvoiceReturnableOrdersResponse(invoice.getId(), blocked == null, blocked,
                blocked == null ? invoiceDetailsAssembler.toReturnableOrders(returnableOrderIds(invoice.getAccount())) : List.of());
    }

    /**
     * Puts an order of this invoice's link back into exactly this collecting invoice through the
     * canonical attach path. Every refusal rolls the transaction back: the order, its payment
     * routes and the invoice stay as they were.
     */
    @Transactional
    public CommonInvoiceDetailsResponse returnOrder(Long invoiceId, Long orderId) {
        CommonInvoice snapshot = invoiceRepository.findByIdWithAccount(invoiceId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Общий счет не найден"));
        ensureCommonInvoiceVisibleForCurrentUser(snapshot);
        String blocked = returnBlockReason(snapshot);
        if (blocked != null) {
            throw returnRefused(blocked);
        }
        CommonBillingAccount account = snapshot.getAccount();
        Long companyId = orderId == null ? null : orderRepository.findCompanyIdByOrderId(orderId).orElse(null);
        if (companyId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ORDER_NOT_RETURNED + "Заказ не найден. Что делать: обновите страницу и откройте окно возврата заново.");
        }
        if (accountCompanyRepository.findEnabledLinksForCompany(companyId).stream().noneMatch(link -> link.getAccount() != null && Objects.equals(account.getId(), link.getAccount().getId()))) {
            throw returnRefused("Компания этого заказа не входит в связь общего счёта. Что делать: возвращайте только заказы компаний из блока «Компании в связи»; другую компанию сначала добавьте в связь.");
        }
        Optional<CommonInvoiceOrder> membership = invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(orderId);
        if (membership.isPresent()) {
            Long memberInvoiceId = membership.get().getInvoice() == null ? null : membership.get().getInvoice().getId();
            throw returnRefused(Objects.equals(invoiceId, memberInvoiceId)
                    ? "Заказ уже входит в этот общий счёт. Что делать: обновите страницу — заказ есть в составе счёта."
                    : "Заказ уже входит в общий счёт" + (memberInvoiceId == null ? "" : " №" + memberInvoiceId) + ". Что делать: откройте тот счёт — заказ оплачивается в его составе.");
        }
        if (!orderRepository.findCommonBillingBackfillOrderIds(companyId, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES).contains(orderId)) {
            throw returnRefused(returnStatusRefusal(orderRepository.findById(orderId).orElse(null)));
        }
        CommonInvoiceOrder item;
        try {
            item = attachOrderToCurrentInvoice(account, orderId, companyId);
        } catch (ResponseStatusException refused) {
            String reason = normalize(refused.getReason());
            if (reason.isBlank() || reason.startsWith(INVOICE_MEMBERSHIP_CHANGED)) {
                reason = "Состав счёта или связь изменились во время операции. Что делать: обновите страницу и повторите возврат.";
            } else if (!reason.contains("Что делать")) {
                reason = (reason.endsWith(".") ? reason : reason + ".") + " Что делать: устраните указанную причину и повторите возврат; до этого заказ оплачивается отдельно.";
            }
            throw new ResponseStatusException(refused.getStatusCode(), ORDER_NOT_RETURNED + reason, refused);
        }
        // Checked under the order, account and invoice locks taken by the attach path.
        CommonInvoice target = item.getInvoice();
        if (target == null || !Objects.equals(invoiceId, target.getId())) {
            throw returnRefused("Заказ попал бы в другой общий счёт" + (target == null || target.getId() == null ? "" : " №" + target.getId()) + ": собираемый счёт связи сменился. Что делать: обновите страницу и откройте текущий собираемый счёт связи.");
        }
        if (attentionError(target).startsWith("amount_calc_failed:")) {
            throw returnRefused("Не удалось посчитать сумму заказа. Что делать: откройте заказ, проверьте его сумму и задачи по плохим отзывам, затем повторите возврат.");
        }
        Order lockedOrder = item.getOrder();
        if (lockedOrder == null || lockedOrder.isComplete() || !CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES.contains(statusTitle(lockedOrder))) {
            throw returnRefused(returnStatusRefusal(lockedOrder));
        }
        String lockedBlock = returnBlockReason(target);
        if (lockedBlock != null) {
            throw returnRefused(lockedBlock);
        }
        CommonInvoiceDetailsResponse details;
        try {
            details = invoiceAfterOrderPrelude(invoiceId);
        } catch (ResponseStatusException hidden) {
            if (hidden.getStatusCode().value() != HttpStatus.FORBIDDEN.value()) {
                throw hidden;
            }
            throw returnRefused("Этот заказ ведёт другой менеджер: после возврата счёт перестал бы быть вам доступен. Что делать: попросите вернуть заказ ответственного менеджера связи, владельца или администратора.");
        }
        log.info("Order {} returned to common invoice {} for account {}", orderId, invoiceId, account.getId());
        return details;
    }

    /** Why this invoice cannot take an order back, with the next step; null while its composition can change. */
    String returnBlockReason(CommonInvoice invoice) {
        CommonBillingAccount account = invoice.getAccount();
        if (invoice.getSentAt() != null || invoice.getLastReminderAt() != null || invoice.isPaymentMessageConfirmed() || invoice.getPaperInvoiceIssuedAt() != null) {
            return "Общий счёт уже отправлен клиенту, его состав зафиксирован. " + RETURN_KEEP_SEPARATE;
        }
        if (hasFrozenCommonPaymentRoute(invoice)) {
            return "Для общего счёта уже выбран получатель оплаты, его состав зафиксирован. " + RETURN_KEEP_SEPARATE;
        }
        if (!ATTACHABLE_INVOICE_STATUSES.contains(invoice.getStatus())) {
            return "Вернуть заказ можно только в счёт, который ещё собирается («Собирается» или «Готов к счёту»). Что делать: если счёт «Требует внимания», сначала решите проблему из красного блока; иначе ведите заказ отдельно.";
        }
        if (account == null || !account.isEnabled()) {
            return "Связь общего счёта выключена, новые заказы в её счёт не добавляются. Что делать: включите «Связь активна для новых заказов» в настройках связи и повторите возврат.";
        }
        if (CommonInvoiceRouteState.isOwnerPaperInvoice(invoice)) {
            return "Счёт выставляется счётом и актом Точки, вручную его состав не меняется. " + RETURN_KEEP_SEPARATE;
        }
        // The attach path takes the oldest open invoice of the payer; only that one can receive the order.
        Long current = currentInvoiceSnapshots(account.getId()).stream().map(CommonInvoice::getId).filter(Objects::nonNull).min(Long::compare).orElse(null);
        if (!Objects.equals(invoice.getId(), current)) {
            return current == null
                    ? "Этот счёт не является текущим собираемым счётом связи. " + RETURN_KEEP_SEPARATE
                    : "У связи собирается другой общий счёт №" + current + ". Что делать: откройте счёт №" + current + " и верните заказ в него.";
        }
        // The same invoice-level rule that enables the «Исключить заказ» button.
        String composition = normalize(compositionService.previewBlockReason(invoice));
        if (composition.isBlank()) {
            return null;
        }
        return (composition.endsWith(".") ? composition : composition + ".") + " Что делать: после сверки откройте окно возврата ещё раз.";
    }

    /** Unattached orders of the link's enabled companies, by the query and statuses of the company backfill. */
    List<Long> returnableOrderIds(CommonBillingAccount account) {
        List<Long> orderIds = new ArrayList<>();
        if (account == null || account.getId() == null || !account.isEnabled()) {
            return orderIds;
        }
        for (CommonBillingAccountCompany link : accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(account.getId())) {
            Long companyId = link.getCompany() == null ? null : link.getCompany().getId();
            if (companyId == null || !link.isEnabled() || link.isReconcilePending()) {
                continue;
            }
            orderIds.addAll(orderRepository.findCommonBillingBackfillOrderIds(companyId, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES));
        }
        return orderIds;
    }

    private String returnStatusRefusal(Order order) {
        String status = order == null ? "" : statusTitle(order);
        return "Заказ" + (status.isBlank() ? "" : " в статусе «" + status + "»") + (order != null && order.isComplete() ? ", уже завершённый," : "")
                + " вернуть нельзя: в счёт возвращаются незавершённые заказы в статусах от «Новый» до «Напоминание» и «Ожидает общего счета». Что делать: продолжайте вести заказ отдельно в его текущем статусе.";
    }

    private ResponseStatusException returnRefused(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, ORDER_NOT_RETURNED + reason);
    }
}
