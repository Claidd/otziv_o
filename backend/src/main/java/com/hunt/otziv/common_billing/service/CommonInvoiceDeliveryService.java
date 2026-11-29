package com.hunt.otziv.common_billing.service;

import static com.hunt.otziv.common_billing.service.CommonInvoiceDetailsAssembler.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceInitializationService.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceCancellationService.*;
import static com.hunt.otziv.common_billing.service.CommonInvoicePresenter.*;
import static com.hunt.otziv.common_billing.service.CommonInvoiceSettlementService.*;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import com.hunt.otziv.client_messages.dto.TelegramTransferCopyButton;
import com.hunt.otziv.client_messages.service.ClientChatMessageSender;
import com.hunt.otziv.common_billing.api.CommonInvoiceMessageRecovery;
import com.hunt.otziv.common_billing.dto.CommonInvoiceDetailsResponse;
import com.hunt.otziv.common_billing.model.CommonInvoice;
import com.hunt.otziv.common_billing.model.CommonInvoiceOrder;
import com.hunt.otziv.common_billing.model.CommonInvoiceStatus;
import com.hunt.otziv.common_billing.repository.CommonInvoiceOrderRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoiceRepository;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.contractor_payments.dto.ContractorPaymentRequisitesSnapshot;
import com.hunt.otziv.manager.service.ManagerPermissionService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.status.service.OrderStatusTransitionService;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.ManualPaymentSource;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.u_users.repository.ManagerRepository;
import com.hunt.otziv.u_users.service.UserService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.CaughtFailureStage.CLOSE_ORDER;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.CaughtFailureStage.OPEN_NEXT_ORDER;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.TransactionFlow.COMMON_INVOICE_CLOSE;

@Service
@Slf4j
@RequiredArgsConstructor
public class CommonInvoiceDeliveryService {

    private final CommonInvoiceDetailsAssembler invoiceDetailsAssembler;

    private final CommonInvoiceInitializationService invoiceInitialization;

    private final CommonInvoicePresenter invoicePresenter;

    private final CommonInvoiceSettlementService settlementService;

    static final Set<CommonInvoiceStatus> REMINDER_STATUSES = Set.of(CommonInvoiceStatus.INVOICED, CommonInvoiceStatus.REMINDER, CommonInvoiceStatus.PARTIALLY_PAID);

    static final Set<CommonInvoiceStatus> UNSENT_ACTION_STATUSES = Set.of(CommonInvoiceStatus.READY, CommonInvoiceStatus.PARTIALLY_PAID);

    static final Set<CommonInvoiceStatus> SEND_INVOICE_STATUSES = Set.of(CommonInvoiceStatus.READY, CommonInvoiceStatus.INVOICED, CommonInvoiceStatus.REMINDER, CommonInvoiceStatus.PARTIALLY_PAID);

    static final String PAYMENT_ROUTE_CHANGED_MESSAGE_PENDING = "payment_route_changed_message_pending";

    private final CommonInvoiceRepository invoiceRepository;

    private final CommonInvoiceOrderRepository invoiceOrderRepository;

    private final ManagerRepository managerRepository;

    @Autowired
    @Lazy
    private OrderStatusTransitionService orderStatusTransitionService;

    private final ManagerPermissionService managerPermissionService;

    private final UserService userService;

    private final com.hunt.otziv.client_messages.api.ClientMessageDelivery messageSender;

    private final CommonInvoiceMessageQueue messageQueue;

    @Autowired
    @Lazy
    private CommonInvoiceFutureReminderRecovery futureReminderRecovery;

    private final PaperInvoiceManagerNotificationService paperInvoiceManagerNotificationService;

    private final AppSettingService appSettingService;

    @Autowired(required = false)
    @Lazy
    private com.hunt.otziv.client_messages.api.BackgroundDispatchBudget dispatchBudget;

    public CommonInvoiceDetailsResponse sendInvoice(Long invoiceId, boolean manual) {
        return sendInvoice(invoiceId, manual, false);
    }

    /** Internal completion after both immutable bank PDFs have confirmed delivery receipts. */
    @Transactional
    public void markBankPaperDocumentsDelivered(Long invoiceId, String documentId) {
        var invoice = lockedInvoiceAfterStandalonePaymentPrelude(invoiceId).invoice();
        if (!isOwnerPaperInvoice(invoice) || !java.util.Objects.equals(documentId, invoice.getPaperBankDocumentId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Банковские документы не соответствуют общему счёту");
        LocalDateTime now = LocalDateTime.now();
        if (invoice.getStatus() != CommonInvoiceStatus.PAID) {
            if (!SEND_INVOICE_STATUSES.contains(invoice.getStatus()))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Состояние общего счёта изменилось; нужна сверка доставки");
            ensureAllItemsReady(invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId), "Общий счёт ещё не готов");
            if (invoice.getSentAt() == null) {
                invoice.setStatus(CommonInvoiceStatus.INVOICED);
                markInvoiceOrdersToPay(invoice);
            }
            if (invoice.getNextReminderAt() == null) invoice.setNextReminderAt(nextAutomaticPaymentReminderAt(now));
        }
        if (invoice.getSentAt() == null) invoice.setSentAt(now);
        if (invoice.getPaperInvoiceIssuedAt() == null) invoice.setPaperInvoiceIssuedAt(now);
        invoiceRepository.save(invoice);
        paperInvoiceManagerNotificationService.closeAfterCommit(invoiceId);
    }

    /** Existing-operation repair. All network reads run outside invoice/order locks. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public CommonInvoiceMessageRecovery recoverPendingMessageReceipt(Long invoiceId) {
        String operationId = writeTransaction(() -> {
            var invoice = lockedInvoiceAfterStandalonePaymentPrelude(invoiceId).invoice();
            ensureCommonInvoiceVisibleForCurrentUser(invoice);
            return invoice.getPaymentMessageOperationId();
        });
        // Visibility was checked above. Restore a future reminder without asserting that the old send succeeded.
        if (futureReminderRecovery != null) {
            var next = futureReminderRecovery.recover(invoiceId);
            if (next.isPresent()) return new CommonInvoiceMessageRecovery(false, false,
                    "Очередь плановых напоминаний по общему счёту восстановлена. Следующий срок — "
                    + next.get().atZone(java.time.ZoneId.systemDefault()).withZoneSameInstant(java.time.ZoneId.of("Asia/Irkutsk"))
                        .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm"))
                    + " (Иркутск). Старая неподтверждённая отправка сохранена без повтора; оплата не изменялась.", next.get());
        }
        if (operationId == null || operationId.isBlank() || messageQueue.status(operationId) == null) {
            return new CommonInvoiceMessageRecovery(false, false,
                    "Данные исходной отправки счёта недоступны. Повторное сообщение заблокировано.");
        }
        var claim = messageQueue.claimRecovery(invoiceId, operationId);
        if (claim.isPresent()) {
            var prepared = messageQueue.snapshot(operationId);
            ClientMessageSendResult result;
            try { result = recoverPreparedMessageReceipt(operationId); }
            catch (RuntimeException unavailable) {
                log.warn("Common invoice receipt history unavailable: invoiceId={}, errorType={}",
                        invoiceId, unavailable.getClass().getSimpleName());
                result = ClientMessageSendResult.failed("receipt_history_unavailable", "Receipt history unavailable");
            }
            finishQueuedMessage(claim.orElseThrow(), prepared, result, false);
        }
        return writeTransaction(() -> {
            var invoice = lockedInvoiceAfterStandalonePaymentPrelude(invoiceId).invoice();
            var operation = messageQueue.status(operationId);
            boolean confirmed = java.util.Objects.equals(invoice.getPaymentMessageOperationId(), operationId)
                    && invoice.isPaymentMessageConfirmed() && normalize(invoice.getLastError()).isBlank()
                    && operation != null && "SENT".equals(operation.status());
            boolean pending = operation != null && Set.of("QUEUED", "RETRYABLE", "SENDING", "UNKNOWN").contains(operation.status());
            boolean heldByAutoresponder = !confirmed && messageQueue.autoresponderWait(operationId).isPresent();
            return new CommonInvoiceMessageRecovery(confirmed, pending, confirmed
                    ? "Отправка счёта подтверждена по WhatsApp. Повторного сообщения не было."
                    : heldByAutoresponder ? "Сообщение по счёту ещё не отправлялось: оно ждёт в очереди автоответчика "
                        + "(рабочее окно, дневной лимит, интервал или пауза) и уйдёт автоматически в ближайший свободный слот. "
                        + "Чтобы напомнить клиенту сейчас, нажмите «Напомнить»: ожидающее напоминание отменится."
                    : pending ? "Система сверяет исходную отправку счёта с историей WhatsApp и продолжит проверку автоматически. Повторное сообщение заблокировано."
                    : "Отправка проверена, но в счёте осталось расхождение. Повторное сообщение не отправлялось.");
        });
    }

    ClientMessageSendResult recoverPreparedMessageReceipt(String operationId) {
        var receipt = messageSender.recordedOutcome(operationId);
        if (receipt != null && (receipt.sent() || com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(receipt))) return receipt;
        return messageSender.recoverRecordedOutcomeFromChat(operationId, messageQueue.preparedAt(operationId));
    }

    CommonInvoiceDetailsResponse sendInvoice(Long invoiceId, boolean manual, boolean paymentRouteChanged) {
        sendInvoiceMessage(invoiceId, manual, paymentRouteChanged, true);
        return writeTransaction(() -> invoice(invoiceId));
    }

    /** Joins the durable paper-cancellation handoff; provider delivery runs after commit. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void queueAfterPaperCancellation(long invoiceId) {
        if(messageQueue.unresolved(invoiceId).isPresent())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Прежняя отправка общего счёта требует сверки");
        var prepared=preparePaymentMessage(invoiceId,false,false,false,null,false);
        if(prepared==null || prepared.alreadyConfirmed())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Отправка обычного счёта пока недоступна; будет повторена автоматически");
        messageQueue.enqueue(prepared.paymentRouteChanged()?prepared:prepared.asPaymentRouteChanged(paymentRouteChangedMessage(prepared.message())));
    }

    void sendInvoiceMessage(Long invoiceId, boolean manual, boolean paymentRouteChanged, boolean checkVisibility) {
        queuePaymentMessage(invoiceId, false, manual, false, null, paymentRouteChanged, checkVisibility);
    }

    void enqueueReviewedRevision(Long invoiceId, LockedInvoicePaymentPrelude prelude, PreparedCommonInvoiceMessage old) {
        if (messageQueue.unresolved(invoiceId).isPresent())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "По счёту осталась другая незавершённая отправка");
        var prepared = preparePaymentMessage(invoiceId, false, false, false, null, true, prelude);
        if (prepared == null || prepared.alreadyConfirmed() || !prepared.badReviewNotice()
                || !Objects.equals(old.groupId(), prepared.groupId()) || !Objects.equals(old.managerClientId(), prepared.managerClientId())
                || !Objects.equals(old.chatCompany(), prepared.chatCompany()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Проверьте доступность отправки и привязку чата");
        messageQueue.enqueue(prepared.asReviewedUpdate());
    }

    boolean queuePaymentMessage(Long invoiceId, boolean reminder, boolean manual, boolean dueOnly,
            LocalDateTime dueNow, boolean routeChanged, boolean checkVisibility) {
        return writeTransaction(() -> {
            var prelude = lockedInvoiceAfterStandalonePaymentPrelude(invoiceId);
            var invoice = prelude.invoice();
            if(invoice.isPaperInvoiceAutomationHold()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Банковский счёт отменяется или отменён. Для новой отправки сначала выпустите новый комплект");
            if (checkVisibility) ensureCommonInvoiceVisibleForCurrentUser(invoice);
            if (invoice.getStatus() == CommonInvoiceStatus.NEEDS_ATTENTION
                    && normalize(invoice.getLastError()).startsWith("previous_delivery_context_changed:")) {
                ensureCommonInvoiceNotNeedsAttention(invoice);
            }
            var existing = messageQueue.unresolved(invoiceId);
            // The manager's own invoice or reminder goes out now; an automatic reminder that still waits for
            // the autoresponder and never reached the messenger is retired instead of blocking it.
            if (existing.isPresent() && manual
                    && invoiceInitialization.retireWaitingReminder(invoice, "manager_message_requested")) {
                existing = messageQueue.unresolved(invoiceId);
            }
            if (existing.isPresent()) {
                var saved = existing.get();
                if (SEND_INVOICE_STATUSES.contains(invoice.getStatus()) && remainingKopecks(invoice) > 0
                        && (saved.remainingKopecks() != remainingKopecks(invoice)
                        || !Objects.equals(saved.operationId(), invoice.getPaymentMessageOperationId()))) {
                    // A previous frozen command still owns the queue after a composition repair.
                    // Surface the reconciliation hold; never retry its obsolete amount or erase its receipt.
                    invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
                    invoice.setNextReminderAt(null);
                    invoice.setLastError(limit("previous_delivery_context_changed: старая операция отправки на "
                            + BigDecimal.valueOf(saved.remainingKopecks(), 2).toPlainString()
                            + " ₽ блокирует текущий счёт на " + BigDecimal.valueOf(remainingKopecks(invoice), 2).toPlainString()
                            + " ₽. Сверьте результат прежней операции; новая отправка не создана", 512));
                    invoiceRepository.save(invoice);
                    return false;
                }
                if (saved.reminder() != reminder || (routeChanged && !saved.paymentRouteChanged()))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Предыдущая отправка счета ещё не завершена");
                if (manual) {
                    messageQueue.retryKnownUnsent(saved.operationId());
                    invoice.setLastError(saved.paymentRouteChanged() ? PAYMENT_ROUTE_CHANGED_MESSAGE_IN_PROGRESS : MESSAGE_SEND_IN_PROGRESS);
                    invoiceRepository.save(invoice);
                }
                return false;
            }
            var prepared = preparePaymentMessage(invoiceId, reminder, manual, dueOnly, dueNow, checkVisibility, prelude);
            if (prepared != null) {
                if (routeChanged && !prepared.paymentRouteChanged())
                    prepared = prepared.asPaymentRouteChanged(paymentRouteChangedMessage(prepared.message()));
                messageQueue.enqueue(prepared);
            }
            return prepared != null && !prepared.alreadyConfirmed();
        });
    }

    void resetToReadyOnlyBeforeFirstSend(CommonInvoice invoice) {
        if (invoice == null) {
            return;
        }
        if (invoice.getStatus() == CommonInvoiceStatus.COLLECTING || invoice.getStatus() == CommonInvoiceStatus.READY) {
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoice.setSentAt(null);
        }
    }

    boolean shouldManualMarkInvoiceToPay(CommonInvoice invoice) {
        return invoice != null && (invoice.getStatus() == CommonInvoiceStatus.COLLECTING || invoice.getStatus() == CommonInvoiceStatus.READY);
    }

    public int sendDueReminders(int limit) {
        if (!automaticPaymentRemindersEnabled()) return 0;
        LocalDateTime now = LocalDateTime.now();
        var candidates = invoiceRepository.findReminderCandidates(REMINDER_STATUSES, now, PageRequest.of(0, Math.max(1, limit)));
        int queued = 0;
        for (var candidate : candidates) {
            try { if (queuePaymentMessage(candidate.getId(), true, false, true, now, false, false)) queued++; }
            catch (RuntimeException failure) { log.warn("Common reminder queue preparation failed: invoiceId={}, reason={}", candidate.getId(), failureReason(failure)); }
        }
        return queued;
    }

    public int sendUnsentActionInvoices(int limit) {
        var page = PageRequest.of(0, Math.max(1, limit));
        var before = LocalDateTime.now().minusMinutes(5);
        var candidates = immediateClientMessagesEnabled()
                ? invoiceRepository.findUnsentActionCandidates(UNSENT_ACTION_STATUSES, before, page)
                : invoiceRepository.findPendingPaymentRouteChangeCandidates(UNSENT_ACTION_STATUSES, before, page);
        int queued = 0;
        if (invoiceRecoveryEnabled()) {
            for (long id : invoiceRepository.pendingUnstartedDeliveryRecovery(page)) {
                try { if (recoverUnstartedInvoice(id)) queued++; }
                catch (RuntimeException failure) { log.warn("Common invoice recovery held: invoiceId={}, reason={}", id, failureReason(failure)); }
            }
        }
        if (immediateClientMessagesEnabled() && badReviewNoticesEnabled()) {
            for (long id : invoiceRepository.pendingBadReviewNotices(page)) {
                try { if (queuePaymentMessage(id, false, false, false, null, false, false)) queued++; }
                catch (RuntimeException failure) { log.warn("Bad review invoice notice deferred: invoiceId={}, reason={}", id, failureReason(failure)); }
            }
        }
        for (var candidate : candidates) {
            try { if (queuePaymentMessage(candidate.getId(), false, false, false, null, false, false)) queued++; }
            catch (RuntimeException failure) { log.warn("Common invoice queue preparation failed: invoiceId={}, reason={}", candidate.getId(), failureReason(failure)); }
        }
        return queued;
    }

    boolean invoiceRecoveryEnabled() {
        return messageDeliveryEnabled()
                && appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true);
    }

    /** Repairs only a reset, unpaid first invoice; existing issued requisites/uncertain delivery stay protected. */
    boolean recoverUnstartedInvoice(long invoiceId) {
        if (!invoiceRecoveryEnabled() || dispatchBudget == null) return false;
        var candidate = messageQueue.unresolved(invoiceId).orElse(null);
        if (candidate == null) return false;
        var candidateState = messageQueue.status(candidate.operationId());
        if (candidateState == null) return false;
        // The gateway lookup is outside the invoice transaction. The queue state, lease and operation
        // are rechecked under its row lock before any business mutation.
        boolean gatewayRejected = "FAILED".equals(candidateState.status())
                && "gateway_not_ready".equals(candidateState.errorCode())
                && messageSender.confirmsUnsentGatewayRejection(candidate.operationId());
        return writeTransaction(() -> {
            var prelude = lockedInvoiceAfterStandalonePaymentPrelude(invoiceId);
            var invoice = prelude.invoice();
            if (invoice.getStatus() != CommonInvoiceStatus.NEEDS_ATTENTION
                    || !normalize(invoice.getLastError()).startsWith("previous_delivery_context_changed:")
                    || !invoice.getAccount().isEnabled() || invoice.isPaperInvoiceAutomationHold()
                    || invoice.getSentAt() != null || invoice.getPaidKopecks() != 0 || invoice.getClientReportedAt() != null
                    || invoice.getManualConfirmedAt() != null || invoice.getPaidAt() != null
                    || invoice.getContractorAllocationId() != null || invoice.getPaymentRouteType() != null
                    || invoice.getPaymentMessageOperationId() != null || invoice.isPaymentMessageConfirmed()
                    || isOwnerPaperInvoice(invoice)) {
                log.debug("Unstarted invoice recovery held: invoiceId={}, gate=invoice_state", invoiceId);
                return false;
            }
            var old = messageQueue.unresolved(invoiceId).orElse(null);
            var company = chatCompany(invoice);
            var currentManager = manager(invoice);
            if (old == null || old.reminder() || old.badReviewNotice() || old.alreadyConfirmed()
                    || old.paymentRouteChanged() || old.remainingKopecks() == remainingKopecks(invoice)
                    || company == null || currentManager == null
                    || !Objects.equals(old.managerClientId(), currentManager.getClientId())
                    || !Objects.equals(old.groupId(), company.getGroupId())
                    || !Objects.equals(old.chatCompany(), deliveryTarget(company))) {
                log.debug("Unstarted invoice recovery held: invoiceId={}, gate=original_route", invoiceId);
                return false;
            }
            var admission = dispatchBudget.previewForSender(
                    com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Purpose.INVOICE_RECOVERY,
                    old.chatCompany(), old.managerClientId());
            if (admission == null || !admission.allowed() || !invoiceRecoveryEnabled()) {
                log.debug("Unstarted invoice recovery held: invoiceId={}, gate=autoresponder, code={}",
                        invoiceId, admission == null ? "unavailable" : admission.code());
                return false;
            }
            if (!messageQueue.retireUnstarted(invoiceId, old.operationId(), messageSender,
                    gatewayRejected && candidate.operationId().equals(old.operationId()))) {
                log.debug("Unstarted invoice recovery held: invoiceId={}, gate=unsent_proof", invoiceId);
                return false;
            }
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoice.setLastError(null);
            var prepared = preparePaymentMessage(invoiceId, false, false, false, null, false, prelude, true);
            if (prepared == null || prepared.alreadyConfirmed())
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Восстановление отправки ожидает готовности счёта");
            String operation = "invoice-recovery:" + invoiceId + ":" + java.util.UUID.randomUUID();
            invoice.setPaymentMessageOperationId(operation);
            invoiceRepository.save(invoice);
            messageQueue.enqueue(new PreparedCommonInvoiceMessage(prepared.invoiceId(), prepared.chatCompany(),
                    prepared.managerClientId(), prepared.groupId(), prepared.message(), prepared.telegramCopyTransferNumber(),
                    false, false, prepared.paymentRouteChanged(), operation, false, null, prepared.remainingKopecks()));
            messageQueue.linkRetiredReplacement(invoiceId, old.operationId(), operation);
            log.info("Unstarted common invoice command retired: invoiceId={}, previousOperation={}, replacement={}",
                    invoiceId, old.operationId(), operation);
            return true;
        });
    }

    /**
     * What a background preparation stopped on, for the log. A refusal of the application keeps its
     * own text; any other failure gives only its type, because its message may carry client data.
     */
    static String failureReason(RuntimeException failure) {
        if (failure instanceof ResponseStatusException refusal) {
            String reason = refusal.getReason();
            return refusal.getStatusCode().value() + (reason == null || reason.isBlank() ? "" : " " + reason.trim());
        }
        return failure.getClass().getSimpleName();
    }

    @Transactional
    public CommonInvoiceDetailsResponse invoice(Long invoiceId) {
        CommonInvoice invoice = lockedInvoice(invoiceId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Общий счет не найден"));
        ensureCommonInvoiceVisibleForCurrentUser(invoice);
        List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
        // Read after the locks, in one batch: the row locks are held for a few
        // queries instead of two queries per order.
        settlementService.refreshInvoiceAmounts(List.of(invoice), Map.of(invoice.getId(), items));
        return invoiceDetails(invoice, items);
    }

    boolean isOwnerPaperInvoice(CommonInvoice invoice) {
        return CommonInvoiceRouteState.isOwnerPaperInvoice(invoice);
    }

    Optional<CommonInvoice> lockedInvoice(Long invoiceId) {
        return settlementService.lockedInvoice(invoiceId);
    }

    /**
     * Establishes the same lock order used by standalone payment mutations:
     * Order aggregates, their PaymentLink rows, and only then the common invoice.
     * Membership is checked again while all locks are held so a pre-lock snapshot
     * can never authorize or reconcile a different invoice composition.
     */
    LockedInvoicePaymentPrelude lockedInvoiceAfterStandalonePaymentPrelude(Long invoiceId) {
        Set<Long> lockedOrderIds = lockInvoiceOrderAggregates(invoiceId);
        Map<Long, List<PaymentLink>> paymentLinksByOrder = lockPaymentLinksForOrders(lockedOrderIds);
        CommonInvoice invoice = lockedInvoiceAfterOrderPrelude(invoiceId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Общий счет не найден"));
        ensureInvoiceMembershipUnchanged(invoiceId, lockedOrderIds);
        return new LockedInvoicePaymentPrelude(invoice, paymentLinksByOrder);
    }

    Optional<CommonInvoice> lockedInvoiceAfterOrderPrelude(Long invoiceId) {
        return settlementService.lockedInvoiceAfterOrderPrelude(invoiceId);
    }

    Set<Long> lockInvoiceOrderAggregates(Long invoiceId) {
        return settlementService.lockInvoiceOrderAggregates(invoiceId);
    }

    Map<Long, List<PaymentLink>> lockPaymentLinksForOrders(Collection<Long> orderIds) {
        return invoiceInitialization.lockPaymentLinksForOrders(orderIds);
    }

    Map<Long, List<PaymentLink>> paymentLinksRequiringCommonInvoiceRouteCheck(Map<Long, List<PaymentLink>> paymentLinksByOrder, Collection<CommonInvoiceOrder> items, Set<PaymentLink> appliedStandalonePayments) {
        return settlementService.paymentLinksRequiringCommonInvoiceRouteCheck(paymentLinksByOrder, items, appliedStandalonePayments);
    }

    int closeProvablyUnstartedStandaloneRoutesOrThrow(Map<Long, List<PaymentLink>> paymentLinksByOrder, Long invoiceId) {
        return invoiceInitialization.closeProvablyUnstartedStandaloneRoutesOrThrow(paymentLinksByOrder, invoiceId);
    }

    Set<PaymentLink> synchronizeConfirmedStandalonePaymentsOrThrow(CommonInvoice invoice, List<CommonInvoiceOrder> items, Map<Long, List<PaymentLink>> paymentLinksByOrder) {
        return settlementService.synchronizeConfirmedStandalonePaymentsOrThrow(invoice, items, paymentLinksByOrder);
    }

    void markStandalonePaymentRouteConflict(CommonInvoice invoice, ResponseStatusException conflict) {
        settlementService.markStandalonePaymentRouteConflict(invoice, conflict);
    }

    void ensureInvoiceMembershipUnchanged(Long invoiceId, Set<Long> lockedOrderIds) {
        settlementService.ensureInvoiceMembershipUnchanged(invoiceId, lockedOrderIds);
    }

    <T> T writeTransaction(Supplier<T> action) {
        return settlementService.writeTransaction(action);
    }

    PreparedCommonInvoiceMessage preparePaymentMessage(Long invoiceId, boolean reminder, boolean manual, boolean dueOnly, LocalDateTime dueNow, boolean checkVisibility) {
        return preparePaymentMessage(invoiceId, reminder, manual, dueOnly, dueNow, checkVisibility, null);
    }

    private PreparedCommonInvoiceMessage preparePaymentMessage(Long invoiceId, boolean reminder, boolean manual,
            boolean dueOnly, LocalDateTime dueNow, boolean checkVisibility, LockedInvoicePaymentPrelude prelocked) {
        return preparePaymentMessage(invoiceId, reminder, manual, dueOnly, dueNow, checkVisibility, prelocked, false);
    }

    private PreparedCommonInvoiceMessage preparePaymentMessage(Long invoiceId, boolean reminder, boolean manual,
            boolean dueOnly, LocalDateTime dueNow, boolean checkVisibility, LockedInvoicePaymentPrelude prelocked,
            boolean verifiedUnstartedRecovery) {
        if (reminder && dueOnly && !automaticPaymentRemindersEnabled()) {
            return null;
        }
        LockedInvoicePaymentPrelude paymentPrelude = prelocked == null ? lockedInvoiceAfterStandalonePaymentPrelude(invoiceId) : prelocked;
        CommonInvoice invoice = paymentPrelude.invoice();
        if (dueOnly && !isStillDueReminderCandidate(invoice, dueNow)) {
            return null;
        }
        if (checkVisibility) {
            ensureCommonInvoiceVisibleForCurrentUser(invoice);
        }
        if (invoice.isRepricedUnpaid() && (reminder || !invoice.isBadReviewNoticePending()
                || !badReviewNoticesEnabled() || !immediateClientMessagesEnabled())) return null;
        if (invoiceInitialization.hasUnresolvedLegacyMessage(invoice)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Историческая отправка не имеет сохранённого идентификатора. Требуется сверка до новой отправки");
        }
        ensureCommonInvoiceNotNeedsAttention(invoice);
        ensureCommonInvoiceCanSendPaymentMessages(invoice);
        ensureNoOperationInProgress(invoice);
        boolean paymentRouteChangedRetry = isPaymentRouteChangedMessagePending(invoice);
        List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
        try {
            Set<PaymentLink> appliedStandalonePayments = synchronizeConfirmedStandalonePaymentsOrThrow(invoice, items, paymentPrelude.paymentLinksByOrder());
            closeProvablyUnstartedStandaloneRoutesOrThrow(paymentLinksRequiringCommonInvoiceRouteCheck(paymentPrelude.paymentLinksByOrder(), items, appliedStandalonePayments), invoice.getId());
        } catch (ResponseStatusException conflict) {
            markStandalonePaymentRouteConflict(invoice, conflict);
            return null;
        }
        refreshInvoiceAmounts(invoice, items);
        ensureCommonInvoiceNotNeedsAttention(invoice);
        if (hasActiveRecovery(items)) {
            if (dueOnly) {
                postponeInvoiceForRecovery(invoice);
                return null;
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Общий счет ждет завершения задач восстановления отзывов");
        }
        if (reminder) {
            ensureCommonInvoiceReadyForReminder(invoice, items);
        } else {
            ensureCommonInvoiceReadyForInvoiceSend(invoice, items);
        }
        if (remainingKopecks(invoice) <= 0) {
            closePaidInvoice(invoice, items);
            return null;
        }
        if (!appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)) {
            if (paymentRouteChangedRetry && !reminder) {
                invoice.setStatus(invoice.getPaidKopecks() > 0 ? CommonInvoiceStatus.PARTIALLY_PAID : CommonInvoiceStatus.READY);
                invoice.setSentAt(null);
            } else if (reminder && manual) {
                invoice.setStatus(CommonInvoiceStatus.REMINDER);
                invoice.setLastReminderAt(LocalDateTime.now());
                markInvoiceOrdersReminder(invoice);
            } else if (!reminder && manual && shouldManualMarkInvoiceToPay(invoice)) {
                invoice.setStatus(CommonInvoiceStatus.INVOICED);
                invoice.setSentAt(LocalDateTime.now());
                markInvoiceOrdersToPay(invoice);
            } else if (!reminder) {
                resetToReadyOnlyBeforeFirstSend(invoice);
            }
            invoice.setNextReminderAt(null);
            invoice.setLastError(paymentRouteChangedRetry ? normalize(invoice.getLastError()) : reminder ? "dry_run: напоминание общего счета не отправлено, live-режим выключен" : "dry_run: сообщение общего счета не отправлено, live-режим выключен");
            invoiceRepository.save(invoice);
            return null;
        }
        if (!isOwnerPaperInvoice(invoice)) {
            if (verifiedUnstartedRecovery)
                invoiceInitialization.ensureUnstartedRecoveryPaymentRouteSelected(invoice, remainingKopecks(invoice));
            else ensureCommonPaymentRouteSelected(invoice, remainingKopecks(invoice));
        }
        Company chatCompany = chatCompany(invoice);
        Manager messageManager = manager(invoice, items);
        String operationKind = invoice.isRepricedUnpaid() ? "BAD_REVIEW" : paymentRouteChangedRetry ? "ROUTE_CHANGE" : reminder ? "REMINDER" : "INVOICE";
        if (invoice.getPaymentMessageOperationId() != null && !invoice.isPaymentMessageConfirmed()
                && !operationKind.equals(invoice.getPaymentMessageOperationKind())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Предыдущая отправка общего счета ещё не подтверждена; сначала требуется сверка");
        }
        boolean confirmedReplay = invoice.isPaymentMessageConfirmed() && !reminder && !paymentRouteChangedRetry
                && operationKind.equals(invoice.getPaymentMessageOperationKind());
        if (invoice.getPaymentMessageOperationId() == null || (invoice.isPaymentMessageConfirmed() && !confirmedReplay)) {
            invoice.setPaymentMessageOperationId(invoice.isRepricedUnpaid()
                    ? "bad-review-invoice:" + invoice.getId() + ":" + invoice.getBadReviewRevision()
                    : "invoice-message:" + invoice.getId() + ":" + java.util.UUID.randomUUID());
            invoice.setPaymentMessageOperationKind(operationKind);
            invoice.setPaymentMessageConfirmed(false);
            invoice.setPaymentMessageChannel(null);
        }
        if (confirmedReplay) {
            return new PreparedCommonInvoiceMessage(invoice.getId(), deliveryTarget(chatCompany),
                    messageManager == null ? null : messageManager.getClientId(),
                    chatCompany == null ? null : chatCompany.getGroupId(), "", null, reminder, manual,
                    paymentRouteChangedRetry, invoice.getPaymentMessageOperationId(), true, invoice.getPaymentMessageChannel(), remainingKopecks(invoice));
        }
        if (!invoice.isRepricedUnpaid())
            invoice.setLastError(paymentRouteChangedRetry ? PAYMENT_ROUTE_CHANGED_MESSAGE_IN_PROGRESS : MESSAGE_SEND_IN_PROGRESS);
        invoiceRepository.save(invoice);
        return new PreparedCommonInvoiceMessage(invoice.getId(), deliveryTarget(chatCompany), messageManager == null ? null : messageManager.getClientId(), chatCompany == null ? null : chatCompany.getGroupId(), paymentRouteChangedRetry ? paymentRouteChangedMessage(invoiceMessage(invoice, items, reminder)) : invoiceMessage(invoice, items, reminder), telegramCopyTransferNumber(invoice), reminder, manual, paymentRouteChangedRetry, invoice.getPaymentMessageOperationId(), false, null, remainingKopecks(invoice));
    }

    ClientMessageSendResult sendPreparedPaymentMessage(PreparedCommonInvoiceMessage prepared) {
        if (prepared.alreadyConfirmed()) return ClientMessageSendResult.sent(prepared.confirmedChannel());
        try {
            TelegramTransferCopyButton copyButton = prepared.reviewedUpdate() ? null
                    : TelegramTransferCopyButton.fromFrozenTransferNumber(prepared.telegramCopyTransferNumber()).orElse(null);
            return messageSender.deliverWithOperationId(prepared.chatCompany(), prepared.managerClientId(),
                    prepared.groupId(), prepared.message(), copyButton, prepared.operationId());
        } catch (RuntimeException e) {
            return ClientMessageSendResult.failed("send_exception", readableException(e));
        }
    }

    private boolean badReviewNoticesEnabled() {
        return appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_BAD_REVIEW_INVOICE_ENABLED, true);
    }

    private boolean sendable(CommonInvoice invoice) {
        return SEND_INVOICE_STATUSES.contains(invoice.getStatus()) || (invoice.isRepricedUnpaid() && invoice.isBadReviewNoticePending()
                && invoice.getPaidKopecks() == 0 && invoice.getClientReportedAt() == null && invoice.getManualConfirmedAt() == null);
    }

    boolean messageDeliveryEnabled() {
        try { return appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true); }
        catch (RuntimeException unavailable) { return false; }
    }

    boolean queuedMessageMayDispatch(PreparedCommonInvoiceMessage prepared) {
        return writeTransaction(() -> {
            var invoice = lockedInvoiceAfterStandalonePaymentPrelude(prepared.invoiceId()).invoice();
            refreshInvoiceAmounts(invoice, invoiceOrderRepository.findByInvoiceIdWithOrders(prepared.invoiceId()));
            return !invoice.isPaperInvoiceAutomationHold() && java.util.Objects.equals(invoice.getPaymentMessageOperationId(), prepared.operationId())
                    && !invoice.isPaymentMessageConfirmed() && sendable(invoice)
                    && remainingKopecks(invoice) > 0 && remainingKopecks(invoice) == prepared.remainingKopecks();
        });
    }

    void finishQueuedMessage(CommonInvoiceMessageQueue.Claim claim, PreparedCommonInvoiceMessage prepared,
            ClientMessageSendResult result, boolean pausedBeforeDispatch) {
        finishQueuedMessage(claim, prepared, result, pausedBeforeDispatch, null);
    }

    /** Seconds until a held message is checked again: the slot the autoresponder named, at most five minutes. */
    static int heldRecheckDelaySeconds(LocalDateTime retryAt, LocalDateTime now) {
        if (retryAt == null || now == null) return HELD_RECHECK_MAX_SECONDS;
        long seconds = java.time.Duration.between(now, retryAt).toSeconds();
        return (int) Math.max(1, Math.min(HELD_RECHECK_MAX_SECONDS, seconds + 1));
    }

    static final int HELD_RECHECK_MAX_SECONDS = 300;

    /**
     * @param retryAt when the autoresponder lets a held message go (its next free slot or window start);
     *        null keeps the five-minute recheck
     */
    void finishQueuedMessage(CommonInvoiceMessageQueue.Claim claim, PreparedCommonInvoiceMessage prepared,
            ClientMessageSendResult result, boolean pausedBeforeDispatch, LocalDateTime retryAt) {
        writeTransaction(() -> {
            // Preserve the same order as preparation and payment mutations: orders, payments, invoice, queue.
            var invoice = lockedInvoiceAfterStandalonePaymentPrelude(prepared.invoiceId()).invoice();
            if (!messageQueue.owns(claim)) return null;
            String state;
            String code = result == null ? "operation_unknown" : result.errorCode();
            boolean held = pausedBeforeDispatch || (claim.mayDispatch() && "gateway_not_ready".equals(code));
            if (result != null && result.sent() && result.messageId() != null && !result.messageId().isBlank() && result.messageId().length() <= 512) {
                if (invoice != null && java.util.Objects.equals(invoice.getPaymentMessageOperationId(), prepared.operationId())) {
                    if (prepared.badReviewNotice() && invoice.isRepricedUnpaid() && remainingKopecks(invoice) == prepared.remainingKopecks()) {
                        // The notice has its own durable identity. Never overwrite a concurrent bank-init marker.
                        invoice.setPaymentMessageConfirmed(true);
                        invoice.setPaymentMessageChannel(result.channel());
                        invoice.setBadReviewNoticePending(false);
                        invoice.setSentAt(LocalDateTime.now());
                        invoiceRepository.save(invoice);
                    } else if (!prepared.badReviewNotice() && sendable(invoice) && remainingKopecks(invoice) == prepared.remainingKopecks()) {
                        // Restore only the marker belonging to this exact frozen operation.
                        invoice.setLastError(prepared.paymentRouteChanged() ? PAYMENT_ROUTE_CHANGED_MESSAGE_IN_PROGRESS : MESSAGE_SEND_IN_PROGRESS);
                        finishPaymentMessageSend(prepared, result);
                    } else {
                        // A paid/closed invoice is never reopened by a late receipt.
                        invoice.setPaymentMessageConfirmed(true);
                        invoice.setPaymentMessageChannel(result.channel());
                        if (sendable(invoice)) {
                            code = "finalization_required";
                            invoice.setLastError("delivery_confirmed_amount_changed: отправка подтверждена, сумма счета изменилась; требуется сверка");
                        }
                        invoiceRepository.save(invoice);
                    }
                }
                state = "SENT";
            } else if (claim.mayDispatch() && "invoice_changed".equals(code)) {
                // This claim was refused before dispatch. Payment makes this notice obsolete,
                // not an unpaid/delivery incident. An UNKNOWN claim never enters this branch.
                boolean paid = invoice.getStatus() == CommonInvoiceStatus.PAID
                        && invoice.getAmountKopecks() > 0 && remainingKopecks(invoice) == 0;
                state = paid ? "SUPERSEDED" : "FAILED";
                code = paid ? "invoice_paid_before_dispatch" : "context_changed";
            } else if (held) {
                state = "RETRYABLE";
            } else if (claim.mayDispatch() && com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(result)) {
                state = claim.previousAttempts() + (claim.mayDispatch() ? 1 : 0) < 5 ? "RETRYABLE" : "FAILED";
                if ("FAILED".equals(state) && invoice != null && java.util.Objects.equals(invoice.getPaymentMessageOperationId(), prepared.operationId())) {
                    invoice.setLastError("delivery_failed: сообщение не отправлено; можно повторить сохранённую операцию");
                    invoiceRepository.save(invoice);
                }
            } else {
                state = "UNKNOWN";
            }
            // A hold is not a send attempt: only real sends count towards the retry limit.
            int delaySeconds = held && "RETRYABLE".equals(state) ? heldRecheckDelaySeconds(retryAt, LocalDateTime.now())
                    : held || "UNKNOWN".equals(state) ? 300 : Math.min(300, 15 << Math.min(claim.previousAttempts(), 4));
            messageQueue.finish(claim, state, code, delaySeconds, held && "RETRYABLE".equals(state));
            return null;
        });
    }

    boolean finishPaymentMessageSend(PreparedCommonInvoiceMessage prepared, ClientMessageSendResult result) {
        CommonInvoice invoice = lockedInvoice(prepared.invoiceId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Общий счет не найден"));
        if (!java.util.Objects.equals(invoice.getPaymentMessageOperationId(), prepared.operationId())) return false;
        if (invoice.isPaymentMessageConfirmed()) return prepared.alreadyConfirmed() || result.sent();
        String inProgressState = normalize(invoice.getLastError());
        boolean expectedInProgressState = MESSAGE_SEND_IN_PROGRESS.equals(inProgressState) || (prepared.paymentRouteChanged() && PAYMENT_ROUTE_CHANGED_MESSAGE_IN_PROGRESS.equals(inProgressState));
        if (!expectedInProgressState) {
            return false;
        }
        if (result.sent()) {
            invoice.setPaymentMessageConfirmed(true);
            invoice.setPaymentMessageChannel(result.channel());
            if (prepared.reminder()) {
                invoice.setStatus(invoice.isBadReviewPayable() ? CommonInvoiceStatus.UNPAID
                        : invoice.getPaidKopecks() > 0 ? CommonInvoiceStatus.PARTIALLY_PAID : CommonInvoiceStatus.REMINDER);
                invoice.setLastReminderAt(LocalDateTime.now());
                markInvoiceOrdersReminder(invoice);
            } else {
                invoice.setStatus(invoice.isBadReviewPayable() ? CommonInvoiceStatus.UNPAID
                        : invoice.getPaidKopecks() > 0 ? CommonInvoiceStatus.PARTIALLY_PAID : CommonInvoiceStatus.INVOICED);
                invoice.setSentAt(LocalDateTime.now());
                markInvoiceOrdersToPay(invoice);
            }
            invoice.setNextReminderAt(isOwnerPaperInvoice(invoice) && invoice.getPaperInvoiceIssuedAt() == null ? null : nextAutomaticPaymentReminderAt(LocalDateTime.now()));
            invoice.setLastError(null);
            invoiceRepository.save(invoice);
            if (!prepared.reminder() && isOwnerPaperInvoice(invoice) && invoice.getPaperInvoiceIssuedAt() == null) {
                paperInvoiceManagerNotificationService.notifyAfterCommit(invoice.getId());
            }
            return true;
        }
        if (prepared.reminder()) {
            if (prepared.manual()) {
                invoice.setStatus(invoice.getPaidKopecks() > 0 ? CommonInvoiceStatus.PARTIALLY_PAID : CommonInvoiceStatus.REMINDER);
                invoice.setLastReminderAt(LocalDateTime.now());
                markInvoiceOrdersReminder(invoice);
            }
            invoice.setNextReminderAt(LocalDateTime.now().plusDays(1));
        } else if (prepared.paymentRouteChanged()) {
            invoice.setStatus(invoice.getPaidKopecks() > 0 ? CommonInvoiceStatus.PARTIALLY_PAID : CommonInvoiceStatus.READY);
            invoice.setSentAt(null);
            invoice.setNextReminderAt(null);
        } else if (prepared.manual()) {
            invoice.setStatus(CommonInvoiceStatus.INVOICED);
            invoice.setSentAt(LocalDateTime.now());
            markInvoiceOrdersToPay(invoice);
        } else {
            resetToReadyOnlyBeforeFirstSend(invoice);
        }
        String sendFailure = result.errorCode() + ": [operationId=" + prepared.operationId() + "] " + result.errorMessage();
        invoice.setLastError(limit(prepared.paymentRouteChanged() ? PAYMENT_ROUTE_CHANGED_MESSAGE_RETRY + sendFailure : sendFailure, 512));
        if (!prepared.reminder()) {
            if (!prepared.manual()) {
                log.warn("Common invoice {} was ready but not sent: {}", prepared.invoiceId(), invoice.getLastError());
            }
        }
        invoiceRepository.save(invoice);
        return false;
    }

    boolean isStillDueReminderCandidate(CommonInvoice invoice, LocalDateTime now) {
        return invoice != null && !invoice.isPaperInvoiceAutomationHold() && REMINDER_STATUSES.contains(invoice.getStatus()) && invoice.getNextReminderAt() != null && !invoice.getNextReminderAt().isAfter(now);
    }

    boolean isPaymentRouteChangedMessagePending(CommonInvoice invoice) {
        String state = normalize(invoice == null ? null : invoice.getLastError());
        return PAYMENT_ROUTE_CHANGED_MESSAGE_PENDING.equals(state) || state.startsWith(PAYMENT_ROUTE_CHANGED_MESSAGE_RETRY);
    }

    void ensureCommonInvoiceNotNeedsAttention(CommonInvoice invoice) {
        ensureNoOperationInProgress(invoice);
        if (invoice != null && invoice.getStatus() == CommonInvoiceStatus.NEEDS_ATTENTION) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Общий счет требует ручной проверки. Обычные действия оплаты и напоминаний временно заблокированы.");
        }
    }

    void ensureNoOperationInProgress(CommonInvoice invoice) {
        invoiceInitialization.ensureNoOperationInProgress(invoice);
    }

    /** See {@link CommonInvoiceInitializationService#retireWaitingReminder}; the invoice must be locked. */
    boolean retireWaitingReminder(CommonInvoice invoice, String reason) {
        return invoiceInitialization.retireWaitingReminder(invoice, reason);
    }

    void ensureCommonInvoiceCanSendPaymentMessages(CommonInvoice invoice) {
        if (invoice == null) {
            return;
        }
        if (invoice.getStatus() == CommonInvoiceStatus.PAID) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Оплаченный общий счет нельзя отправлять клиенту");
        }
        if (invoice.getStatus() == CommonInvoiceStatus.UNPAID && !invoice.isRepricedUnpaid()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Общий счет в статусе Не оплачено нельзя отправлять клиенту");
        }
        if (invoice.getStatus() == CommonInvoiceStatus.BAN) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Общий счет в статусе Бан нельзя отправлять клиенту");
        }
        if (invoice.getStatus() == CommonInvoiceStatus.DISABLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Отключенный общий счет нельзя отправлять клиенту");
        }
    }

    void ensureCommonInvoiceReadyForInvoiceSend(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        if (invoice == null) {
            return;
        }
        if (!sendable(invoice)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Общий счет еще не готов к отправке");
        }
        ensureAllItemsReady(items, "Общий счет еще собирается: не все заказы готовы к оплате");
    }

    void ensureCommonInvoiceReadyForReminder(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        if (invoice == null) {
            return;
        }
        if (!REMINDER_STATUSES.contains(invoice.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Напоминание можно отправить только по уже выставленному счету");
        }
        if (isOwnerPaperInvoice(invoice) && invoice.getPaperInvoiceIssuedAt() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Сначала отметьте, что бумажный счёт отправлен клиенту");
        }
        ensureAllItemsReady(items, "Общий счет еще собирается: не все заказы готовы к напоминанию");
    }

    void ensureAllItemsReady(List<CommonInvoiceOrder> items, String message) {
        if (items == null || items.isEmpty() || items.stream().anyMatch(item -> !item.isReady())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
    }

    void closePaidInvoice(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        settlementService.closePaidInvoice(invoice, items);
    }

    void closePaidInvoice(CommonInvoice invoice, List<CommonInvoiceOrder> items, Set<Long> alreadyClosedOrderIds) {
        settlementService.closePaidInvoice(invoice, items, alreadyClosedOrderIds);
    }

    void closePaidInvoice(CommonInvoice invoice, List<CommonInvoiceOrder> items, Set<Long> alreadyClosedOrderIds, Runnable finalAttribution) {
        settlementService.closePaidInvoice(invoice, items, alreadyClosedOrderIds, finalAttribution);
    }

    /**
     * Performs one provider attempt for the durable common-invoice outbox.
     * Snapshot reads use a short transaction; chat I/O happens only after it
     * has completed. Final durable state is fenced by the outbox claim service.
     */
    public ClientPaymentNotificationAttempt deliverPaymentSuccessNotificationFromOutbox(Long invoiceId) {
        PreparedClientPaymentNotification prepared = writeTransaction(() -> {
            CommonInvoice invoice = invoiceRepository.findByIdWithAccount(invoiceId).orElse(null);
            if (invoice == null) {
                return PreparedClientPaymentNotification.skipped("invoice_missing");
            }
            if (invoice.getPaymentSuccessNotifiedAt() != null) {
                return PreparedClientPaymentNotification.skipped("already_notified");
            }
            if (invoice.getStatus() != CommonInvoiceStatus.PAID || invoice.getPaidKopecks() < invoice.getAmountKopecks()) {
                return PreparedClientPaymentNotification.skipped("invoice_not_paid");
            }
            if (!immediateClientMessagesEnabled()) {
                return PreparedClientPaymentNotification.failed("immediate_messages_disabled: моментальные клиентские сообщения выключены");
            }
            List<CommonInvoiceOrder> items = invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId);
            Company company = chatCompany(invoice, items);
            Manager manager = manager(invoice, items);
            return PreparedClientPaymentNotification.ready(company, manager == null ? null : manager.getClientId(), company == null ? null : company.getGroupId(), paymentSuccessMessage(invoice, items));
        });
        if (prepared.skipped()) {
            return ClientPaymentNotificationAttempt.skipped(prepared.error());
        }
        if (!normalize(prepared.error()).isBlank()) {
            return ClientPaymentNotificationAttempt.failed(prepared.error());
        }
        try {
            ClientMessageSendResult result = messageSender.deliverWithOperationId(deliveryTarget(prepared.company()), prepared.managerClientId(),
                    prepared.groupId(), prepared.message(), null, "invoice-payment-success:" + invoiceId);
            if (result != null && result.sent()) {
                return ClientPaymentNotificationAttempt.sent(result.channel());
            }
            return ClientPaymentNotificationAttempt.failed(clientMessageError(result));
        } catch (RuntimeException exception) {
            return ClientPaymentNotificationAttempt.failed(readableException(exception));
        }
    }

    String paymentSuccessMessage(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        String payerEmail = normalize(invoice.getPayerEmail());
        boolean manualRequisites = isManualMobileBankCommonRoute(invoice);
        StringBuilder message = new StringBuilder().append(manualRequisites ? "Оплата по реквизитам подтверждена." : "Оплата прошла успешно.");
        if (manualRequisites) {
            message.append("\n\nМенеджер сверил перевод по реквизитам. Заказы приняты в работу.");
        }
        message.append("\n\nОбщий счет: ").append(invoice.getAccount().getName()).append("\nЗаказов: ").append(items == null ? 0 : items.size()).append("\nСумма: ").append(money(amountRubles(invoice.getPaidKopecks()))).append(" руб.");
        if (!manualRequisites) {
            message.append("\nСтраница оплаты: ").append(publicInvoiceUrl(invoice));
        }
        return message.append("\n\n").append(payerEmail.isBlank() ? "Чек будет отправлен на e-mail." : "Чек будет отправлен на e-mail: " + payerEmail + ".").toString();
    }

    String clientMessageError(ClientMessageSendResult result) {
        if (result == null) {
            return "notification_result_empty";
        }
        String code = normalize(result.errorCode());
        String message = normalize(result.errorMessage());
        if (code.isBlank()) {
            return message.isBlank() ? "notification_not_sent" : message;
        }
        return message.isBlank() ? code : code + ": " + message;
    }

    String orderFailureLabel(CommonInvoiceOrder item) {
        return settlementService.orderFailureLabel(item);
    }

    String orderFailureLabel(Order order) {
        return settlementService.orderFailureLabel(order);
    }

    void refreshInvoiceAmounts(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        settlementService.refreshInvoiceAmounts(invoice, items);
    }

    CommonInvoiceDetailsResponse invoiceDetails(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        return invoiceDetailsAssembler.invoiceDetails(invoice, items);
    }

    boolean visibleToManager(CommonInvoice invoice, List<CommonInvoiceOrder> items, Set<Long> visibleManagerIds) {
        if (visibleManagerIds == null) {
            return true;
        }
        if (visibleManagerIds.isEmpty()) {
            return false;
        }
        Manager accountManager = invoice.getAccount().getManager();
        if (accountManager != null && visibleManagerIds.contains(accountManager.getId())) {
            return true;
        }
        return items != null && !items.isEmpty() && items.stream().map(item -> item.getOrder() == null ? null : item.getOrder().getManager()).allMatch(manager -> manager != null && manager.getId() != null && visibleManagerIds.contains(manager.getId()));
    }

    void ensureCommonInvoiceVisibleForCurrentUser(CommonInvoice invoice) {
        Set<Long> visibleManagerIds = visibleManagerIdsForCurrentUser();
        if (visibleManagerIds == null) {
            return;
        }
        List<CommonInvoiceOrder> items = invoice == null || invoice.getId() == null ? List.of() : invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId());
        if (!visibleToManager(invoice, items, visibleManagerIds)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Общий счет недоступен текущему пользователю");
        }
    }

    Set<Long> visibleManagerIdsForCurrentUser() {
        Authentication authentication = currentAuthentication();
        if (authentication == null) {
            return null;
        }
        if (managerPermissionService.hasRole(authentication, "ADMIN")) {
            return null;
        }
        if (managerPermissionService.hasRole(authentication, "OWNER")) {
            return userService.findManagerIdsByUserName(authentication.getName());
        }
        if (managerPermissionService.hasRole(authentication, "MANAGER")) {
            return userService.findByUserName(authentication.getName()).flatMap(user -> managerRepository.findByUserId(user.getId())).map(Manager::getId).map(Set::of).orElse(Set.of());
        }
        return Set.of();
    }

    Authentication currentAuthentication() {
        return SecurityContextHolder.getContext() == null ? null : SecurityContextHolder.getContext().getAuthentication();
    }

    boolean hasActiveRecovery(List<CommonInvoiceOrder> items) {
        return settlementService.hasActiveRecovery(items);
    }

    boolean hasActiveRecovery(CommonInvoiceOrder item) {
        return settlementService.hasActiveRecovery(item);
    }

    void postponeInvoiceForRecovery(CommonInvoice invoice) {
        if (invoice == null) {
            return;
        }
        invoice.setNextReminderAt(LocalDateTime.now().plusDays(1));
        invoice.setLastError("review_recovery_active: есть активные задачи восстановления отзывов");
        invoiceRepository.save(invoice);
    }

    String invoiceMessage(CommonInvoice invoice, List<CommonInvoiceOrder> items, boolean reminder) {
        StringBuilder builder = new StringBuilder();
        builder.append(invoice.getAccount().getName()).append("\n\n");
        builder.append(invoice.isRepricedUnpaid() ? "Сумма общего счёта обновлена после выполнения дополнительной задачи." : reminder ? "Напоминаем об оплате общего счета." : "Все заказы из общего счета выполнены.");
        builder.append("\n\nЗаказов: ").append(items.size());
        builder.append("\nК оплате: ").append(money(amountRubles(remainingKopecks(invoice)))).append(" руб.");
        if (isOwnerPaperInvoice(invoice)) {
            builder.append("\n\n");
            if (reminder) {
                builder.append("Напоминаем об оплате по выставленному бумажному счёту.");
            } else {
                builder.append("Оплата производится по выставленному счёту. Документ будет отправлен в этот чат.");
            }
            builder.append("\nПосле оплаты отправьте платёжное поручение в этот чат.");
        } else if (isManualMobileBankCommonRoute(invoice)) {
            builder.append("\n\n").append(commonPaymentInstructionText(invoice));
            builder.append("\n\nПосле оплаты отправьте чек в этот чат.");
        } else if (isManagerTextCommonRoute(invoice)) {
            builder.append("\n\n").append(commonPaymentInstructionText(invoice));
            builder.append("\nСтраница общего счета: ").append(publicInvoiceUrl(invoice));
        } else {
            builder.append("\nСсылка на оплату: ").append(publicInvoiceUrl(invoice));
        }
        builder.append("\n\nСостав:");
        items.stream().limit(12).forEach(item -> builder.append("\n- №").append(item.getOrder().getId()).append(" ").append(item.getOrder().getCompany() == null ? "" : item.getOrder().getCompany().getTitle()).append(item.getOrder().getFilial() == null ? "" : " / " + item.getOrder().getFilial().getTitle()).append(" - ").append(money(amountRubles(item.getAmountKopecks()))).append(" руб."));
        if (items.size() > 12) {
            builder.append("\n- еще ").append(items.size() - 12).append(" заказов");
        }
        return builder.toString();
    }

    String paymentRouteChangedMessage(String invoiceMessage) {
        return "⚠️ Способ оплаты изменён. Не оплачивайте по ранее отправленным реквизитам или ссылке. " + "Используйте только новый способ оплаты ниже.\n\n" + normalize(invoiceMessage);
    }

    String commonPaymentInstructionText(CommonInvoice invoice) {
        if (invoice != null && invoice.getContractorAllocationId() != null && invoice.getPaymentRouteManualSource() == ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE) {
            return commonContractorPaymentInstruction(requiredPreparedCommonContractorRequisites(invoice));
        }
        return normalize(invoice == null ? null : invoice.getPaymentRouteInstructionText());
    }

    ContractorPaymentRequisitesSnapshot requiredPreparedCommonContractorRequisites(CommonInvoice invoice) {
        return invoicePresenter.requiredPreparedCommonContractorRequisites(invoice);
    }

    String commonContractorPaymentInstruction(ContractorPaymentRequisitesSnapshot snapshot) {
        if (snapshot == null) {
            return "";
        }
        String transfer = normalize(snapshot.paymentPhone());
        StringBuilder instruction = new StringBuilder("Оплата по мобильному банку: ").append(transfer).append("\nПолучатель: ").append(normalize(snapshot.recipientName()));
        if (!normalize(snapshot.bankName()).isBlank()) {
            instruction.append("\nБанк: ").append(normalize(snapshot.bankName()));
        }
        if (!normalize(snapshot.paymentComment()).isBlank()) {
            instruction.append("\nКомментарий: ").append(normalize(snapshot.paymentComment()));
        }
        return instruction.toString();
    }

    String telegramCopyTransferNumber(CommonInvoice invoice) {
        if (invoice == null || !isManualMobileBankCommonRoute(invoice)) {
            return null;
        }
        String value;
        if (invoice.getContractorAllocationId() != null && invoice.getPaymentRouteManualSource() == ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE) {
            value = requiredPreparedCommonContractorRequisites(invoice).paymentPhone();
        } else {
            value = invoice.getPaymentRouteManualPhone();
        }
        return com.hunt.otziv.contractor_payments.service.ContractorPaymentTransferNumber.isValid(value) ? com.hunt.otziv.contractor_payments.service.ContractorPaymentTransferNumber.normalize(value) : null;
    }

    void ensureCommonPaymentRouteSelected(CommonInvoice invoice, long remainingKopecks) {
        invoiceInitialization.ensureCommonPaymentRouteSelected(invoice, remainingKopecks);
    }

    boolean isManagerTextCommonRoute(CommonInvoice invoice) {
        return invoicePresenter.isManagerTextCommonRoute(invoice);
    }

    boolean isManualMobileBankCommonRoute(CommonInvoice invoice) {
        return invoicePresenter.isManualMobileBankCommonRoute(invoice);
    }

    Company chatCompany(CommonInvoice invoice) {
        return invoiceInitialization.chatCompany(invoice);
    }

    Company chatCompany(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        return invoiceInitialization.chatCompany(invoice, items);
    }

    Manager manager(CommonInvoice invoice) {
        return invoiceInitialization.manager(invoice);
    }

    Manager manager(CommonInvoice invoice, List<CommonInvoiceOrder> items) {
        return invoiceInitialization.manager(invoice, items);
    }

    boolean immediateClientMessagesEnabled() {
        return settlementService.immediateClientMessagesEnabled();
    }

    boolean automaticPaymentRemindersEnabled() {
        return settlementService.automaticPaymentRemindersEnabled();
    }

    LocalDateTime nextAutomaticPaymentReminderAt(LocalDateTime from) {
        return settlementService.nextAutomaticPaymentReminderAt(from);
    }

    void markInvoiceOrdersToPay(CommonInvoice invoice) {
        if (invoice == null || invoice.getId() == null || invoice.isBadReviewPayable() || isBadReviewSuccessor(invoice)) {
            return;
        }
        markInvoiceOrdersToStatus(invoice.getId(), STATUS_TO_PAY);
    }

    void markInvoiceOrdersReminder(CommonInvoice invoice) {
        if (invoice == null || invoice.getId() == null || invoice.isBadReviewPayable() || isBadReviewSuccessor(invoice)) {
            return;
        }
        markInvoiceOrdersToStatus(invoice.getId(), STATUS_REMINDER);
    }

    boolean isBadReviewSuccessor(CommonInvoice invoice) {
        return invoice != null && "BAD_REVIEW_SUCCESSOR".equals(invoice.getInvoicePurpose());
    }

    void markInvoiceOrdersToStatus(Long invoiceId, String status) {
        List<String> failures = new ArrayList<>();
        for (CommonInvoiceOrder item : invoiceOrderRepository.findByInvoiceIdWithOrders(invoiceId)) {
            if (item == null || item.isPaid() || item.isOrdinaryAfterPaperCancel()) {
                continue;
            }
            Order order = item.getOrder();
            if (order == null || order.getId() == null || status.equals(statusTitle(order))) {
                continue;
            }
            try {
                orderStatusTransitionService.changeStatusForCommonBillingOrder(order.getId(), status);
            } catch (Exception e) {
                failures.add(orderFailureLabel(item));
                log.warn("Не удалось перевести заказ {} из общего счета {} в {}", order.getId(), invoiceId, status, e);
            }
        }
        if (!failures.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Не все заказы общего счета удалось перевести в " + status + ": " + String.join(", ", failures));
        }
    }

    BigDecimal amountRubles(long kopecks) {
        return settlementService.amountRubles(kopecks);
    }

    long remainingKopecks(CommonInvoice invoice) {
        return settlementService.remainingKopecks(invoice);
    }

    String money(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount.stripTrailingZeros();
        return value.scale() < 0 ? value.setScale(0).toPlainString() : value.toPlainString();
    }

    String statusTitle(Order order) {
        return settlementService.statusTitle(order);
    }

    String publicInvoiceUrl(CommonInvoice invoice) {
        return invoicePresenter.publicInvoiceUrl(invoice);
    }

    String normalize(String value) {
        return settlementService.normalize(value);
    }

    String limit(String value, int max) {
        return settlementService.limit(value, max);
    }

    String readableException(RuntimeException e) {
        return settlementService.readableException(e);
    }

    private static com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target deliveryTarget(Company company) {
        return company == null ? null : new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(
                company.getId(), company.getTitle(), company.getUrlChat(), company.getTelegramGroupChatId(), company.getMaxGroupChatId());
    }

    record PreparedClientPaymentNotification(boolean skipped, String error, Company company, String managerClientId, String groupId, String message) {

        private static PreparedClientPaymentNotification ready(Company company, String managerClientId, String groupId, String message) {
            return new PreparedClientPaymentNotification(false, "", company, managerClientId, groupId, message);
        }

        private static PreparedClientPaymentNotification skipped(String reason) {
            return new PreparedClientPaymentNotification(true, reason, null, null, null, null);
        }

        private static PreparedClientPaymentNotification failed(String error) {
            return new PreparedClientPaymentNotification(false, error, null, null, null, null);
        }
    }

    public record ClientPaymentNotificationAttempt(boolean sent, boolean skipped, String channel, String error) {

        private static ClientPaymentNotificationAttempt sent(String channel) {
            return new ClientPaymentNotificationAttempt(true, false, channel, "");
        }

        private static ClientPaymentNotificationAttempt skipped(String reason) {
            return new ClientPaymentNotificationAttempt(false, true, "", reason);
        }

        private static ClientPaymentNotificationAttempt failed(String error) {
            String clean = error == null || error.isBlank() ? "notification_delivery_failed" : error.trim();
            return new ClientPaymentNotificationAttempt(false, false, "", clean);
        }
    }
}
