package com.hunt.otziv.payments.service;

import com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary;
import com.hunt.otziv.bad_reviews.service.BadReviewTaskService;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.model.Filial;
import com.hunt.otziv.client_messages.service.PaymentInvoiceRetryScheduler;
import com.hunt.otziv.client_messages.service.ScheduledClientMessageService;
import com.hunt.otziv.common_billing.service.CommonBillingService;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.contractor_payments.dto.ContractorPaymentRequisitesSnapshot;
import com.hunt.otziv.contractor_payments.dto.ManualCardPaymentContextResponse;
import com.hunt.otziv.contractor_payments.dto.ManualCardPaymentRecipientResponse;
import com.hunt.otziv.contractor_payments.model.ContractorCashDestinationKind;
import com.hunt.otziv.contractor_payments.model.ContractorPaymentAllocation;
import com.hunt.otziv.contractor_payments.model.ContractorRecipientType;
import com.hunt.otziv.contractor_payments.service.ContractorActualPaymentAttributionService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService.FrozenPaymentLinkAction;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentRuntimeSwitch;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentShadowService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentTargetAccessPolicy;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentTransferNumber;
import com.hunt.otziv.manager.service.ManagerAccessService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.p_products.service.OrderTransactionService;
import com.hunt.otziv.review_recovery.service.ReviewRecoveryGateService;
import com.hunt.otziv.payments.config.TbankPaymentProperties;
import com.hunt.otziv.payments.dto.AdminPaymentLinkResponse;
import com.hunt.otziv.payments.dto.AdminPaymentLinksPageResponse;
import com.hunt.otziv.payments.dto.AdminPaymentLinkSummaryResponse;
import com.hunt.otziv.payments.dto.ManagerPaymentLinkResponse;
import com.hunt.otziv.payments.dto.ManagerManualCardPaymentResultResponse;
import com.hunt.otziv.payments.dto.PaymentRouteChangeContextResponse;
import com.hunt.otziv.payments.dto.PaymentRouteChangeTarget;
import com.hunt.otziv.payments.dto.PaymentLinkAdminSummary;
import com.hunt.otziv.payments.dto.PaymentLinkArchiveRunResponse;
import com.hunt.otziv.payments.dto.PaymentRouteSelection;
import com.hunt.otziv.payments.dto.PublicPaymentInitResponse;
import com.hunt.otziv.payments.dto.PublicPaymentLinkResponse;
import com.hunt.otziv.payments.dto.PublicSbpBankResponse;
import com.hunt.otziv.payments.dto.TbankCancelCommand;
import com.hunt.otziv.payments.dto.TbankCancelResponse;
import com.hunt.otziv.payments.dto.TbankGetQrBankListCommand;
import com.hunt.otziv.payments.dto.TbankGetQrBankListResponse;
import com.hunt.otziv.payments.dto.TbankGetQrCommand;
import com.hunt.otziv.payments.dto.TbankGetQrResponse;
import com.hunt.otziv.payments.dto.TbankGetStateResponse;
import com.hunt.otziv.payments.dto.TbankInitCommand;
import com.hunt.otziv.payments.dto.TbankInitResponse;
import com.hunt.otziv.payments.dto.TbankPaymentProfile;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.CreatePaymentResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentInfoResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentOperation;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.RefundResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaCreatePaymentCommand;
import com.hunt.otziv.payments.tochka.dto.TochkaAcquiringInternetPaymentWebhook;
import com.hunt.otziv.payments.tochka.dto.TochkaPaymentProfile;
import com.hunt.otziv.payments.tochka.dto.TochkaRefundCommand;
import com.hunt.otziv.payments.tochka.dto.TochkaWebhookExpectation;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentMode;
import com.hunt.otziv.payments.tochka.service.TochkaClient;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentOperationMapper;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentOperationMapper.ExpectedPayment;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentOperationMapper.MappedPayment;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentProfileResolver;
import com.hunt.otziv.payments.tochka.service.TochkaProviderException;
import com.hunt.otziv.payments.tochka.service.TochkaWebhookJwtVerifier;
import com.hunt.otziv.payments.tochka.service.TochkaWebhookVerificationException;
import com.hunt.otziv.payments.model.ManualPaymentSource;
import com.hunt.otziv.payments.model.ManualPaymentTask;
import com.hunt.otziv.payments.dto.ManualPaymentTaskRouteSnapshot;
import com.hunt.otziv.payments.repository.ManualPaymentTaskRepository;
import com.hunt.otziv.payments.model.ManualPaymentType;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import com.hunt.otziv.payments.model.InvoicePaymentMode;
import com.hunt.otziv.payments.model.PaymentPolicy;
import com.hunt.otziv.payments.model.PaymentProfile;
import com.hunt.otziv.payments.model.PaymentReceiptStatus;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApproval;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApprovalStatus;
import com.hunt.otziv.payments.model.TbankPaymentPageMode;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import com.hunt.otziv.payments.repository.OwnerManualCardPaymentApprovalRepository;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.u_users.model.Role;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.hunt.otziv.logs.util.LogMasking.maskPaymentId;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import com.hunt.otziv.z_zp.service.PaymentCheckService;
import com.hunt.otziv.z_zp.service.PaymentCheckSourceContext;

@Service
@Slf4j
@RequiredArgsConstructor
public class PaymentLinkService {

    private static final String PAYMENT_SERVICE_NAME = "Репутационное сопровождение компании в сети Интернет";
    private static final String OFFER_PATH = "/offer";
    private static final String PRIVACY_PATH = "/privacy";
    private static final String RECEIPT_CONSENT_PATH = "/receipt-consent";
    private static final String STATUS_PAYMENT = "Оплачено";
    private static final String MANUAL_PAID_RETIRED_REASON = "Заказ отмечен оплаченным вручную; старая ссылка закрыта";
    private static final String MANUAL_CARD_PAYMENT_AUDIT_PREFIX = "Оплачено переводом на карту после отмены T-Bank";
    private static final String MANUAL_CARD_PAYMENT_EVIDENCE_PREFIX = "Проверен перевод на карту; ожидается закрытие T-Bank";
    private static final String MANAGER_REPORTED_CARD_PAYMENT_AUDIT_PREFIX =
            "Заявлено менеджером: оплата переводом после отмены T-Bank";
    private static final String MANAGER_REPORTED_CARD_PAYMENT_EVIDENCE_PREFIX =
            "Заявлено менеджером: ожидается закрытие T-Bank";
    private static final String MANUAL_CARD_PAYMENT_PENDING_PREFIX = "manual_card_payment_pending:";
    private static final String MANUAL_CARD_PAYMENT_COMPLETED_PREFIX = "manual_card_payment_completed:";
    private static final String MANUAL_UNPAID_CLOSED_AUDIT_PREFIX = "manual_payment_absent_verified";
    private static final String HISTORICAL_PRE_CUTOVER_MANUAL_CARD_RECIPIENT_KEY =
            "LEGACY_PRE_CUTOVER_MANUAL_CARD";
    private static final String CONTRACTOR_SOURCE_CONFIRMATION_AUDIT_PREFIX =
            "contractor_source_confirmation";
    private static final String LIVE_ROUTING_MISSING_ALLOCATION_PREFIX =
            "contractor_live_routing_missing_allocation:";
    private static final String LIVE_ROUTING_FAIL_CLOSED_REMINDER_SOURCE =
            "PAYMENT_LIVE_ROUTING_FAIL_CLOSED";
    static final String PREPAID_WAITING_ORDER_COMPLETION = "prepaid_waiting_order_completion";
    private static final String PREPAID_APPLY_FAILED = "prepaid_apply_failed:";
    private static final String PROVIDER_CONFIRMED_APPLY_FAILED =
            "provider_confirmed_apply_failed:";
    private static final String BANK_STATUS_APPLY_FAILED = "bank_status_apply_failed:";
    private static final Set<PaymentLinkStatus> REUSABLE_STATUSES = Set.of(
            PaymentLinkStatus.CREATED,
            PaymentLinkStatus.INITIATED,
            PaymentLinkStatus.AUTHORIZED,
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT,
            PaymentLinkStatus.MANUAL_REPORTED
    );
    private static final Set<PaymentLinkStatus> ROUTE_CHANGE_CURRENT_STATUSES = Set.of(
            PaymentLinkStatus.CREATED,
            PaymentLinkStatus.INITIATED,
            PaymentLinkStatus.AUTHORIZED,
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT,
            PaymentLinkStatus.MANUAL_REPORTED,
            PaymentLinkStatus.NEEDS_RECONCILIATION
    );
    private static final Set<PaymentLinkStatus> RECREATABLE_STALE_STATUSES = Set.of(
            PaymentLinkStatus.CREATED,
            PaymentLinkStatus.INITIATED,
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT
    );
    private static final Set<PaymentLinkStatus> REFUNDABLE_STATUSES = Set.of(
            PaymentLinkStatus.AUTHORIZED,
            PaymentLinkStatus.TEST_CONFIRMED,
            PaymentLinkStatus.CONFIRMED,
            PaymentLinkStatus.AMOUNT_MISMATCH
    );
    private static final Set<PaymentLinkStatus> PAID_STATUSES = Set.of(
            PaymentLinkStatus.AUTHORIZED,
            PaymentLinkStatus.TEST_CONFIRMED,
            PaymentLinkStatus.CONFIRMED,
            PaymentLinkStatus.AMOUNT_MISMATCH
    );
    private static final Set<PaymentLinkStatus> REFUNDED_STATUSES = Set.of(
            PaymentLinkStatus.REVERSED,
            PaymentLinkStatus.PARTIAL_REVERSED,
            PaymentLinkStatus.REFUNDED,
            PaymentLinkStatus.PARTIAL_REFUNDED,
            PaymentLinkStatus.CANCELED
    );
    private static final Set<PaymentLinkStatus> FAILED_STATUSES = Set.of(
            PaymentLinkStatus.REJECTED,
            PaymentLinkStatus.FAILED,
            PaymentLinkStatus.NEEDS_RECONCILIATION,
            PaymentLinkStatus.EXPIRED
    );
    private static final Set<PaymentLinkStatus> REJECTED_STATUSES = Set.of(
            PaymentLinkStatus.REJECTED,
            PaymentLinkStatus.FAILED,
            PaymentLinkStatus.NEEDS_RECONCILIATION
    );
    private static final Set<PaymentLinkStatus> SYNCABLE_BANK_STATUSES = Set.of(
            PaymentLinkStatus.INITIATED,
            PaymentLinkStatus.AUTHORIZED,
            PaymentLinkStatus.NEEDS_RECONCILIATION,
            PaymentLinkStatus.PARTIAL_REVERSED,
            PaymentLinkStatus.PARTIAL_REFUNDED
    );
    private static final Set<PaymentLinkStatus> CONFIRMED_LIKE_BANK_STATUSES = Set.of(
            PaymentLinkStatus.CONFIRMED,
            PaymentLinkStatus.TEST_CONFIRMED,
            PaymentLinkStatus.AMOUNT_MISMATCH
    );
    private static final Set<PaymentLinkStatus> REFUND_OR_REVERSAL_BANK_STATUSES = Set.of(
            PaymentLinkStatus.REVERSED,
            PaymentLinkStatus.PARTIAL_REVERSED,
            PaymentLinkStatus.REFUNDED,
            PaymentLinkStatus.PARTIAL_REFUNDED
    );
    private static final Set<PaymentLinkStatus> ORDER_RECONCILIATION_CANDIDATE_STATUSES = Set.of(
            PaymentLinkStatus.CREATED,
            PaymentLinkStatus.INITIATED,
            PaymentLinkStatus.AUTHORIZED,
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT,
            PaymentLinkStatus.MANUAL_REPORTED,
            PaymentLinkStatus.NEEDS_RECONCILIATION
    );
    private static final Set<PaymentLinkStatus> RECONCILIATION_BLOCKING_STATUSES = Set.of(
            PaymentLinkStatus.NEEDS_RECONCILIATION
    );
    private static final Set<PaymentLinkStatus> MANUAL_USAGE_STATUSES = Set.of(
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT,
            PaymentLinkStatus.MANUAL_REPORTED,
            PaymentLinkStatus.CONFIRMED
    );
    private static final Set<PaymentLinkStatus> MANUAL_PENDING_STATUSES = Set.of(
            PaymentLinkStatus.WAITING_MANUAL_PAYMENT,
            PaymentLinkStatus.MANUAL_REPORTED
    );
    private static final Set<PaymentMethod> MANUAL_METHODS = Set.of(
            PaymentMethod.MANUAL_MOBILE_BANK,
            PaymentMethod.MANUAL_EXTERNAL_LINK,
            PaymentMethod.OWNER_PAPER_INVOICE
    );
    private static final Set<PaymentMethod> MANUAL_PAYMENT_METHODS = Set.of(
            PaymentMethod.MANUAL_MOBILE_BANK,
            PaymentMethod.MANUAL_EXTERNAL_LINK,
            PaymentMethod.OWNER_PAPER_INVOICE
    );
    private static final List<String> FEATURED_SBP_BANK_PATTERNS = List.of(
            "сбер",
            "т-банк",
            "t-bank",
            "тинькофф",
            "альфа",
            "втб",
            "газпром",
            "райфф",
            "совком",
            "мтс",
            "ozon",
            "озон",
            "яндекс",
            "псб",
            "промсвяз"
    );
    private static final ZoneId MOSCOW_ZONE = ZoneId.of("Europe/Moscow");
    private static final Duration BANK_INIT_LEASE = Duration.ofMinutes(5);
    private static final String BANK_INIT_AMBIGUOUS_PREFIX = "bank_init_ambiguous:";
    private static final Duration BANK_CANCEL_LEASE = Duration.ofMinutes(5);
    private static final Duration BANK_CANCEL_WATCH = Duration.ofHours(24);
    private static final Duration PUBLIC_BANK_STATE_MIN_INTERVAL = Duration.ofSeconds(10);
    private static final String BANK_CANCEL_IN_PROGRESS_PREFIX = "bank_cancel_in_progress:";
    private static final String BANK_CANCEL_AMBIGUOUS_PREFIX = "bank_cancel_ambiguous:";

    private final PaymentLinkRepository paymentLinkRepository;
    private final OrderRepository orderRepository;
    private final BadReviewTaskService badReviewTaskService;
    private final ReviewRecoveryGateService reviewRecoveryGateService;
    private final OrderTransactionService orderTransactionService;
    private final PaymentCheckService paymentCheckService;
    private final TbankPaymentProperties properties;
    private final TbankRuntimeSettingsService runtimeSettingsService;
    private final PaymentProfileService paymentProfileService;
    private final TbankClient tbankClient;
    private final TochkaPaymentProfileResolver tochkaPaymentProfileResolver;
    private final TochkaClient tochkaClient;
    private final TochkaPaymentOperationMapper tochkaPaymentOperationMapper;
    private final TochkaWebhookJwtVerifier tochkaWebhookJwtVerifier;
    private final TbankTokenSigner tokenSigner;
    private final PaymentSuccessNotificationDeliveryService paymentSuccessNotificationDeliveryService;
    private final ManualPaymentRecipientTelegramNotificationService manualPaymentRecipientTelegramNotificationService;
    private final ManualPaymentTaskService manualPaymentTaskService;
    private final ManualPaymentTaskReceiptIntegrationService taskReceiptIntegrationService;
    private final ManualPaymentTaskRepository manualPaymentTaskRepository;
    private final PaymentInvoiceRetryScheduler paymentInvoiceRetryScheduler;
    private final PaymentLinkArchiveService paymentLinkArchiveService;
    private final AppSettingService appSettingService;
    private final ObjectProvider<CommonBillingService> commonBillingServiceProvider;
    private final OrderPaymentIntegrityService orderPaymentIntegrityService;
    private final ManagerAccessService managerAccessService;
    private final ManualCardPaymentReviewNotificationService manualCardPaymentReviewNotificationService;
    private final OwnerManualCardPaymentApprovalRepository ownerManualCardPaymentApprovalRepository;
    private final ContractorPaymentLiveRoutingService contractorPaymentLiveRoutingService;
    private final ContractorPaymentShadowService contractorPaymentShadowService;
    private final ContractorPaymentRuntimeSwitch contractorPaymentRuntimeSwitch;
    private final PaymentLinkReturnOutboxService paymentLinkReturnOutboxService;
    private final ContractorActualPaymentAttributionService actualPaymentAttributionService;
    private final ContractorPaymentTargetAccessPolicy contractorPaymentTargetAccessPolicy;
    private final PaymentIssueReminderService paymentIssueReminderService;
    private final PaymentLinkTransactionExecutor transactionExecutor;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentMap<String, LocalDateTime> publicBankStateClaims = new ConcurrentHashMap<>();

    @Transactional
    public ManagerPaymentLinkResponse createForOrder(Long orderId) {
        requirePaymentLinksEnabled();
        return prepareForOrder(orderId, null, false).response();
    }

    public ManagerPaymentLinkResponse createForOrderInNewTransaction(Long orderId) {
        return transactionExecutor.required(() -> {
            requirePaymentLinksEnabled();
            return prepareForOrder(orderId, null, false).response();
        });
    }

    /**
     * Manager-facing entry point. The current order row is locked before the
     * object-scope check, so a concurrent reassignment cannot invalidate the
     * authorization between the check and payment-link creation.
     */
    @Transactional
    public ManagerPaymentLinkResponse createForOrderAuthorized(
            Long orderId,
            Authentication authentication
    ) {
        return prepareForOrder(orderId, authentication, true).response();
    }

    @Transactional
    public PaymentInstructionPreparation prepareForOrderAuthorized(
            Long orderId,
            Authentication authentication
    ) {
        return prepareForOrder(orderId, authentication, true);
    }

    @Transactional
    public ManagerPaymentLinkResponse markPaperInvoiceIssuedAuthorized(
            Long orderId,
            Authentication authentication
    ) {
        requireOwnerOrAdmin(authentication);
        Order order = orderRepository.findByIdForCounterUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
        managerAccessService.requireOrderAccess(orderId, authentication);
        PaymentLink link = currentRouteChangeLink(paymentLinkRepository.findByOrderIdForUpdate(orderId))
                .filter(this::isPaperInvoice)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Для заказа не подготовлен бумажный счёт"
                ));
        if (link.getPaperInvoiceIssuedAt() == null) {
            if (link.getStatus() != PaymentLinkStatus.CREATED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Бумажный счёт уже находится в обработке или требует сверки"
                );
            }
            LocalDateTime now = LocalDateTime.now();
            link.setPaperInvoiceIssuedAt(now);
            link.setInitiatedAt(now);
            link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
            link.setLastError(null);
            paymentLinkRepository.save(link);
            log.info("Paper invoice marked as issued: orderId={}, linkId={}, actor={}",
                    orderId, link.getId(), authentication.getName());
        }
        return toManagerResponseWithShadowRoute(link);
    }

    @Transactional(readOnly = true)
    public PaymentRouteChangeContextResponse paymentRouteChangeContextAuthorized(
            Long orderId,
            Authentication authentication
    ) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
        managerAccessService.requireOrderAccess(orderId, authentication);
        List<PaymentLink> links = paymentLinkRepository.findByOrderIdInForRead(Set.of(orderId));
        PaymentLink current = currentRouteChangeLink(links).orElse(null);
        Long expectedTargetPaymentProfileId = targetPaymentProfileId(order);
        if (current == null) {
            InvoicePaymentMode configuredMode = invoicePaymentMode(order);
            return new PaymentRouteChangeContextResponse(
                    null,
                    configuredPaymentModeLabel(configuredMode),
                    configuredPaymentModeRecipient(configuredMode),
                    "NOT_CREATED",
                    true,
                    "",
                    configuredMode.name(),
                    false,
                    expectedTargetPaymentProfileId
            );
        }
        String blockReason = routeChangeBlockReason(current);
        String currentRoute = isPaperInvoice(current)
                ? "Бумажный счёт владельца"
                : isManualPayment(current)
                    ? "Оплата по реквизитам"
                    : isTochkaPaymentLink(current)
                        ? "Эквайринг · Точка Банк"
                        : "Эквайринг · T‑Bank";
        String currentRecipient = isPaperInvoice(current)
                ? "Владелец"
                : isManualPayment(current)
                    ? manualRouteRecipientContext(current, order)
                    : normalize(current.getPaymentProfileName());
        if (currentRecipient.isBlank()) {
            currentRecipient = "Владелец";
        }
        return new PaymentRouteChangeContextResponse(
                current.getId(), currentRoute, currentRecipient, current.getStatus().name(),
                blockReason == null, blockReason == null ? "" : blockReason,
                invoicePaymentMode(order).name(),
                current.getPaperInvoiceIssuedAt() != null,
                expectedTargetPaymentProfileId
        );
    }

    @Transactional
    public PaymentRouteReplacement replacePaymentRouteAuthorized(
            Long orderId,
            Long expectedPaymentLinkId,
            PaymentRouteChangeTarget target,
            boolean confirmedUnpaid,
            Long expectedTargetPaymentProfileId,
            Authentication authentication
    ) {
        if (!confirmedUnpaid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Подтвердите, что клиент еще не оплатил по прежним реквизитам");
        }
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный запрос смены способа оплаты");
        }
        if (target == PaymentRouteChangeTarget.OWNER_PAPER_INVOICE) {
            requireOwnerOrAdmin(authentication);
        }

        requirePaymentLinksEnabled();
        Order order = orderRepository.findByIdForCounterUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
        managerAccessService.requireOrderAccess(orderId, authentication);
        ensureOrderNotCoveredByActiveCommonInvoice(orderId);
        orderPaymentIntegrityService.assertPaymentCycleAllowed(order);

        LocalDateTime now = LocalDateTime.now();
        List<PaymentLink> links = paymentLinkRepository.findByOrderIdForUpdate(orderId);
        PaymentLink current = currentRouteChangeLink(links).orElse(null);
        if (current == null) {
            if (expectedPaymentLinkId != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Активный счет уже изменился. Обновите заказ и повторите");
            }
            Manager manager = paymentProfileService.lockManagerForRouting(orderManager(order));
            PaymentProfile profile = target == PaymentRouteChangeTarget.OWNER_PAPER_INVOICE
                    ? null
                    : paymentProfileService.lockForRouting(paymentProfileService.selectForManager(manager));
            validateExpectedTargetPaymentProfile(target, expectedTargetPaymentProfileId, profile);
            InvoicePaymentMode mode = paymentModeForTarget(target);
            order.setInvoicePaymentMode(mode);
            orderRepository.save(order);
            log.info("Invoice payment mode configured before invoice creation: orderId={}, mode={}, actor={}",
                    orderId, mode, authentication == null ? "system" : authentication.getName());
            return new PaymentRouteReplacement(null, null, target, null);
        }
        if (expectedPaymentLinkId == null || expectedPaymentLinkId <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Укажите актуальный счет перед сменой способа оплаты");
        }
        if (!expectedPaymentLinkId.equals(current.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Способ оплаты уже изменен другим пользователем. Обновите заказ");
        }
        String blockReason = routeChangeBlockReason(current);
        if (blockReason != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, blockReason);
        }

        long amountKopecks = amountKopecks(payableSum(order));
        if (amountKopecks <= 0 || amountKopecks != current.getAmountKopecks()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Сумма заказа изменилась. Сначала обновите счет обычным способом");
        }

        // Keep the global mutation order aligned with prepareForOrder:
        // Order -> PaymentLinks -> Manager -> PaymentProfile.  Besides avoiding
        // a deadlock, this freezes the recipient only after the link CAS and
        // payment-evidence checks have succeeded.
        Manager manager = paymentProfileService.lockManagerForRouting(orderManager(order));
        PaymentProfile profile = target == PaymentRouteChangeTarget.OWNER_PAPER_INVOICE
                ? null
                : paymentProfileService.lockForRouting(paymentProfileService.selectForManager(manager));
        validateExpectedTargetPaymentProfile(target, expectedTargetPaymentProfileId, profile);

        String replacementReason = "Способ оплаты изменен по просьбе клиента";
        taskReceiptIntegrationService.release(current, replacementReason);
        current.setStatus(PaymentLinkStatus.CANCELED);
        current.setExpiresAt(now);
        current.setLastError(replacementReason);
        paymentLinkRepository.save(current);
        if (current.getContractorAllocationId() != null) {
            contractorPaymentLiveRoutingService.releaseClosedPaymentLink(current);
        }

        PaymentLink replacement = paymentLinkRepository.saveAndFlush(newPaymentLink(order, amountKopecks, now));

        order.setInvoicePaymentMode(paymentModeForTarget(target));
        orderRepository.save(order);

        if (target == PaymentRouteChangeTarget.OWNER_PAPER_INVOICE) {
            applyOwnerPaperInvoiceRoute(replacement);
        } else if (target == PaymentRouteChangeTarget.EMPLOYEE_REQUISITES) {
            Objects.requireNonNull(manager, "manager");
            Objects.requireNonNull(profile, "profile");
            Optional<ManualPaymentTaskRouteSnapshot> taskRoute =
                    actualPaymentAttributionService.actualRecipientAccountingEnabled()
                            ? taskReceiptIntegrationService.reserveForPaymentLink(
                                    replacement, manager.getId(), profile.getId())
                            : Optional.empty();
            if (taskRoute.isPresent()) {
                applyManualTaskPayment(replacement, taskRoute.get());
            } else {
                requireLiveRouteChangeEnabled();
                prepareLivePaymentLinkSourceOrFail(replacement, now);
                ContractorPaymentAllocation allocation = requireLiveRoutingAllocation(
                        replacement,
                        contractorPaymentLiveRoutingService.reserveContractorForPaymentLink(replacement),
                        "route_change_contractor_returned_null"
                );
                if (!isContractorRecipient(allocation)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "Не удалось выбрать специалиста или менеджера для оплаты");
                }
                applyContractorPaymentRoute(replacement, allocation);
            }
        } else {
            Objects.requireNonNull(profile, "profile");
            requireLiveRouteChangeEnabled();
            prepareLivePaymentLinkSourceOrFail(replacement, now);
            ContractorPaymentAllocation allocation = requireLiveRoutingAllocation(
                    replacement,
                    contractorPaymentLiveRoutingService.reserveOwnerForPaymentLink(replacement),
                    "route_change_owner_returned_null"
            );
            applyPaymentProfile(replacement, profile);
            applyBankPaymentRoute(replacement);
            replacement.setContractorAllocationId(allocation.getId());
        }

        replacement = paymentLinkRepository.save(replacement);
        current.setLastError(limit(replacementReason + "; новый счет #" + replacement.getId(), 512));
        paymentLinkRepository.save(current);
        ManagerPaymentLinkResponse response = toManagerResponseWithShadowRoute(replacement);
        log.info("Payment route replaced: orderId={}, oldLinkId={}, newLinkId={}, target={}, actor={}",
                orderId, current.getId(), replacement.getId(), target,
                authentication == null ? "system" : authentication.getName());
        return new PaymentRouteReplacement(current.getId(), replacement.getId(), target, response);
    }

    private void validateExpectedTargetPaymentProfile(
            PaymentRouteChangeTarget target,
            Long expectedTargetPaymentProfileId,
            PaymentProfile profile
    ) {
        if (target != PaymentRouteChangeTarget.OWNER_TBANK) {
            return;
        }
        if (expectedTargetPaymentProfileId == null || expectedTargetPaymentProfileId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Обновите заказ и подтвердите актуального получателя банковского платежа"
            );
        }
        if (profile == null || !Objects.equals(expectedTargetPaymentProfileId, profile.getId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Получатель банковского платежа уже изменился. Обновите заказ и повторите"
            );
        }
    }

    private void requireLiveRouteChangeEnabled() {
        if (!contractorPaymentLiveRoutingService.enabledForNewRoutes()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Смена способа оплаты доступна только при активном LIVE-routing");
        }
    }

    private Optional<PaymentLink> currentRouteChangeLink(List<PaymentLink> links) {
        return (links == null ? List.<PaymentLink>of() : links).stream()
                .filter(Objects::nonNull)
                .filter(link -> ROUTE_CHANGE_CURRENT_STATUSES.contains(link.getStatus()))
                .max(Comparator.comparing(PaymentLink::getCreatedAt,
                                Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(PaymentLink::getId,
                                Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private String routeChangeBlockReason(PaymentLink link) {
        if (link == null) {
            return "Активный счет не найден";
        }
        if (link.getStatus() != PaymentLinkStatus.CREATED
                && link.getStatus() != PaymentLinkStatus.WAITING_MANUAL_PAYMENT) {
            return "Платеж уже начат или требует сверки; менять реквизиты автоматически нельзя";
        }
        if (hasStartedBankPayment(link) || link.getManualReportedAt() != null
                || link.getConfirmedAmountKopecks() != null || link.getPaidAt() != null) {
            return "По счету уже есть признаки оплаты; сначала выполните сверку";
        }
        if (isPaperInvoice(link) && link.getPaperInvoiceIssuedAt() != null) {
            return "Бумажный счёт уже отправлен клиенту; менять способ оплаты автоматически нельзя";
        }
        return null;
    }

    private void requireOwnerOrAdmin(Authentication authentication) {
        boolean allowed = authentication != null && authentication.getAuthorities().stream()
                .map(authority -> authority == null ? "" : normalize(authority.getAuthority()))
                .anyMatch(role -> "ROLE_OWNER".equals(role) || "ROLE_ADMIN".equals(role));
        if (!allowed) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Бумажный счёт может включить только владелец или администратор"
            );
        }
    }

    public record PaymentRouteReplacement(
            Long previousPaymentLinkId,
            Long paymentLinkId,
            PaymentRouteChangeTarget target,
            ManagerPaymentLinkResponse response
    ) {
    }

    /** Releases only the exact pristine source created for a definitely-unsent external message. */
    @Transactional
    public boolean cancelFreshUnsentPreparationAuthorized(
            String token,
            Long orderId,
            Authentication authentication
    ) {
        if (token == null || token.isBlank() || orderId == null || orderId <= 0) {
            return false;
        }
        Order order = orderRepository.findByIdForCounterUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
        managerAccessService.requireOrderAccess(order.getId(), authentication);
        PaymentLink link = paymentLinkRepository.findByTokenForUpdate(token).orElse(null);
        if (link == null || link.getOrder() == null || !orderId.equals(link.getOrder().getId())) {
            return false;
        }
        boolean pristine = (link.getStatus() == PaymentLinkStatus.CREATED
                || link.getStatus() == PaymentLinkStatus.WAITING_MANUAL_PAYMENT)
                && link.getConfirmedAmountKopecks() == null
                && link.getTbankPaymentId() == null
                && link.getManualReportedAt() == null
                && link.getPaidAt() == null;
        if (!pristine) {
            return false;
        }
        link.setStatus(PaymentLinkStatus.CANCELED);
        link.setLastError("Внешнее сообщение достоверно не отправлено");
        taskReceiptIntegrationService.release(link, link.getLastError());
        paymentLinkRepository.save(link);
        if (link.getContractorAllocationId() != null) {
            contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
        }
        return true;
    }

    private PaymentInstructionPreparation prepareForOrder(
            Long orderId,
            Authentication authentication,
            boolean requireAuthorization
    ) {
        Optional<Order> lockedOrder = orderRepository.findByIdForCounterUpdate(orderId);
        Order order = (requireAuthorization
                ? lockedOrder
                : lockedOrder.or(() -> orderRepository.findByIdForMutation(orderId)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));

        if (requireAuthorization) {
            managerAccessService.requireOrderAccess(orderId, authentication);
            requirePaymentLinksEnabled();
        }

        ensureOrderNotCoveredByActiveCommonInvoice(orderId);

        LocalDateTime now = LocalDateTime.now();
        expireStaleManualLinks(now);
        // expireManualLinks is a bulk update with clearAutomatically=true. Reload the
        // order after that clear so its lazy status/manager/company proxies remain
        // attached for payment-integrity checks and payment-link construction.
        order = orderRepository.findByIdForCounterUpdate(orderId)
                .or(() -> orderRepository.findByIdForMutation(orderId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
        List<PaymentLink> lockedOrderLinks = paymentLinkRepository.findByOrderIdForUpdate(orderId);
        recoverOrderBankInitReservationsBeforeCreation(lockedOrderLinks, now);
        ensureNoPendingVerifiedManualRouteTransition(lockedOrderLinks);
        synchronizeClosedContractorRoutes(lockedOrderLinks);

        orderPaymentIntegrityService.assertPaymentCycleAllowed(order);
        if (paymentLinkRepository.existsByOrder_IdAndStatusIn(orderId, RECONCILIATION_BLOCKING_STATUSES)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Предыдущий платеж уже создан в банке и требует сверки. Новый счет заблокирован."
            );
        }

        long amountKopecks = amountKopecks(payableSum(order));
        if (amountKopecks <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "У заказа нет суммы к оплате");
        }

        InvoicePaymentMode configuredMode = invoicePaymentMode(order);
        if (configuredMode == InvoicePaymentMode.OWNER_PAPER_INVOICE) {
            return prepareOwnerPaperInvoice(order, lockedOrderLinks, amountKopecks, now);
        }

        Manager manager = orderManager(order);
        PaymentProfile profile = null;

        Optional<PaymentLink> existing = paymentLinkRepository
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(orderId, REUSABLE_STATUSES, now);
        if (existing.isPresent()) {
            PaymentLink link = existing.get();
            if (hasCompetingBlockingPayment(link, lockedOrderLinks)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "У заказа уже есть другой банковский платеж. Проверьте его статус перед продолжением."
                );
            }
            FrozenPaymentLinkAction linkedRouteAction = link.getContractorAllocationId() == null
                    ? FrozenPaymentLinkAction.KEEP
                    : contractorPaymentLiveRoutingService.frozenPaymentLinkAction(
                            link.getId(),
                            link.getContractorAllocationId()
                    );
            if (linkedRouteAction == FrozenPaymentLinkAction.BLOCK_RECONCILIATION) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Предыдущий платеж требует сверки перед созданием нового счета"
                );
            }
            if (linkedRouteAction == FrozenPaymentLinkAction.START_NEW_ATTEMPT) {
                if (!canRetireStaleLink(link)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Предыдущий платеж уже закрыт для назначения получателя, но банковская операция "
                                    + "еще требует сверки"
                    );
                }
                retireStaleReusableLink(link);
                contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
            } else if (isExplicitElectronicPaymentMode(configuredMode)) {
                if (canReuseExplicitPaymentRoute(link, configuredMode, amountKopecks)) {
                    return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), false);
                }
                if (canRetireStaleLink(link)) {
                    retireStaleReusableLink(link);
                    if (link.getContractorAllocationId() != null) {
                        contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
                    }
                } else {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "У заказа уже есть платеж в процессе по другому способу оплаты. "
                                    + "Проверьте платеж в журнале перед созданием нового счета."
                    );
                }
            } else if (isFrozenContractorRoute(link)) {
                if (canReuseContractorLink(link, amountKopecks)) {
                    return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), false);
                }
                if (canRetireStaleLink(link)) {
                    retireStaleReusableLink(link);
                    contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
                } else {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "У заказа уже есть платеж в процессе по ранее зафиксированным реквизитам. "
                                    + "Проверьте платеж в журнале перед созданием нового счета."
                    );
                }
            } else {
                // A started payment is already bound to its frozen provider/profile.
                // Do not make continued access depend on the manager still being active.
                if (canReuseStartedBankLink(link, amountKopecks)) {
                    return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), false);
                }
                if (canReuseFrozenPaymentRoute(link, amountKopecks)) {
                    return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), false);
                }

                // From here on we may replace or reconfigure the route. Lock and
                // validate the manager only after Order and PaymentLinks are locked.
                manager = paymentProfileService.lockManagerForRouting(manager);
                profile = paymentProfileService.lockForRouting(
                        paymentProfileService.selectForManager(manager)
                );
                PaymentLink candidate = preparedCandidate(order, manager, profile, amountKopecks, now, link.getId());
                if (canReuseLink(link, candidate)) {
                    return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), false);
                }

                if (canRetireStaleLink(link)) {
                    retireStaleReusableLink(link);
                    if (link.getContractorAllocationId() != null) {
                        contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
                    }
                } else {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "У заказа уже есть платеж в процессе по старым реквизитам или сумме. Проверьте платеж в журнале перед созданием нового счета."
                    );
                }
            }
        }

        if (lockedOrderLinks.stream().anyMatch(this::blocksCreationOfAnotherBankPayment)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У заказа уже есть созданный банковский платеж. Проверьте его статус перед новым счетом."
            );
        }

        if (profile == null) {
            manager = paymentProfileService.lockManagerForRouting(manager);
            profile = paymentProfileService.lockForRouting(
                    paymentProfileService.selectForManager(manager)
            );
        }
        PaymentLink link = paymentLinkRepository.save(newPaymentLink(order, amountKopecks, now));
        if (configuredMode == InvoicePaymentMode.OWNER_TBANK) {
            requireLiveRouteChangeEnabled();
            prepareLivePaymentLinkSourceOrFail(link, now);
            ContractorPaymentAllocation allocation = requireLiveRoutingAllocation(
                    link,
                    contractorPaymentLiveRoutingService.reserveOwnerForPaymentLink(link),
                    "explicit_owner_tbank_returned_null"
            );
            applyPaymentProfile(link, profile);
            applyBankPaymentRoute(link);
            link.setContractorAllocationId(allocation.getId());
            link = paymentLinkRepository.save(link);
            return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), true);
        }

        boolean typedActualRecipientEnabled =
                actualPaymentAttributionService.actualRecipientAccountingEnabled();
        Optional<ManualPaymentTaskRouteSnapshot> taskRoute = typedActualRecipientEnabled
                ? taskReceiptIntegrationService.reserveForPaymentLink(
                        link, manager.getId(), profile.getId())
                : Optional.empty();
        if (taskRoute.isPresent()) {
            applyManualTaskPayment(link, taskRoute.get());
            link = paymentLinkRepository.save(link);
        } else if (configuredMode == InvoicePaymentMode.EMPLOYEE_REQUISITES) {
            requireLiveRouteChangeEnabled();
            prepareLivePaymentLinkSourceOrFail(link, now);
            ContractorPaymentAllocation allocation = requireLiveRoutingAllocation(
                    link,
                    contractorPaymentLiveRoutingService.reserveContractorForPaymentLink(link),
                    "explicit_employee_requisites_returned_null"
            );
            if (!isContractorRecipient(allocation)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Не удалось выбрать специалиста или менеджера для оплаты");
            }
            applyContractorPaymentRoute(link, allocation);
            link = paymentLinkRepository.save(link);
        } else {
            boolean liveRoutingEnabled = contractorPaymentLiveRoutingService.enabledForNewRoutes();
            if (liveRoutingEnabled) {
                try {
                    prepareLivePaymentLinkSourceOrFail(link, now);
                    ContractorPaymentAllocation liveAllocation = requireLiveRoutingAllocation(
                            link,
                            contractorPaymentLiveRoutingService.reserveForPaymentLink(link),
                            "reserve_returned_null"
                    );
                    if (isContractorRecipient(liveAllocation)) {
                        applyContractorPaymentRoute(link, liveAllocation);
                    } else {
                        applyPaymentProfile(link, profile);
                        applyBankPaymentRoute(link);
                        link.setContractorAllocationId(liveAllocation.getId());
                    }
                    link = paymentLinkRepository.save(link);
                } catch (RuntimeException exception) {
                    if (!isKnownLiveRoutingFailClosed(exception)) {
                        notifyLiveRoutingFailClosedIssue(
                                link,
                                "live_routing_exception",
                                readableRoutingException(exception)
                        );
                    }
                    throw exception;
                }
            } else if (contractorPaymentLiveRoutingService.configuredButBlockedForNewRoutes()) {
                failClosedLiveRoutingWithoutAllocation(link, "configured_but_blocked");
            } else {
                applyPaymentProfile(link, profile);
                routePaymentWithoutTask(link, profile, amountKopecks, now, null);
                link = paymentLinkRepository.save(link);
            }
        }
        return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), true);
    }

    private void synchronizeClosedContractorRoutes(List<PaymentLink> links) {
        (links == null ? List.<PaymentLink>of() : links).stream()
                .filter(Objects::nonNull)
                .filter(link -> link.getContractorAllocationId() != null)
                .forEach(contractorPaymentLiveRoutingService::releaseClosedPaymentLink);
    }

    private ManagerPaymentLinkResponse toManagerResponseWithShadowRoute(PaymentLink link) {
        Long linkId = link == null ? null : link.getId();
        String routeGeneration = link == null ? null : link.getShadowRouteGeneration();
        if (shouldReserveShadowRoute(link) && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    reserveContractorShadowRouteSafely(linkId, routeGeneration);
                }
            });
        } else if (shouldReserveShadowRoute(link)) {
            reserveContractorShadowRouteSafely(linkId, routeGeneration);
        }
        return toManagerResponse(link);
    }

    /**
     * Rebuilds delivery text from the frozen payment-link/allocation route.
     * Decrypted contractor requisites therefore never need to be copied into
     * the notification outbox in plaintext.
     */
    @Transactional(readOnly = true)
    public ManagerPaymentLinkResponse paymentRouteChangeNotificationDetails(Long paymentLinkId) {
        if (paymentLinkId == null || paymentLinkId <= 0) {
            return null;
        }
        return paymentLinkRepository.findById(paymentLinkId)
                .map(this::toManagerResponse)
                .orElse(null);
    }

    private boolean shouldReserveShadowRoute(PaymentLink link) {
        return link != null
                && link.getId() != null
                && link.getContractorAllocationId() == null
                && !isPaperInvoice(link)
                && link.getManualSource() != ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE
                && link.getManualSource() != ManualPaymentSource.MANUAL_TASK;
    }

    private PaymentInstructionPreparation prepareOwnerPaperInvoice(
            Order order,
            List<PaymentLink> lockedOrderLinks,
            long amountKopecks,
            LocalDateTime now
    ) {
        PaymentLink current = currentRouteChangeLink(lockedOrderLinks).orElse(null);
        if (current != null) {
            if (isPaperInvoice(current)
                    && current.getAmountKopecks() == amountKopecks
                    && current.getExpiresAt() != null
                    && current.getExpiresAt().isAfter(now)) {
                return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(current), false);
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У заказа уже есть другой активный способ оплаты. Смените его через карточку заказа после сверки"
            );
        }
        if (lockedOrderLinks.stream().anyMatch(this::blocksCreationOfAnotherBankPayment)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У заказа уже есть платеж, требующий сверки. Бумажный счёт пока создать нельзя"
            );
        }
        paymentProfileService.lockManagerForRouting(orderManager(order));
        PaymentLink link = newPaymentLink(order, amountKopecks, now);
        applyOwnerPaperInvoiceRoute(link);
        link = paymentLinkRepository.save(link);
        return new PaymentInstructionPreparation(toManagerResponseWithShadowRoute(link), true);
    }

    private void applyOwnerPaperInvoiceRoute(PaymentLink link) {
        link.setPaymentProfile(null);
        link.setPaymentProfileCode("OWNER_PAPER_INVOICE");
        link.setPaymentProfileName("Бумажный счёт владельца");
        link.setPaymentMethod(PaymentMethod.OWNER_PAPER_INVOICE);
        link.setManualPaymentType(null);
        link.setManualSource(ManualPaymentSource.OWNER_PAPER_INVOICE);
        link.setManualPaymentTask(null);
        link.setManualPhone(null);
        link.setManualRecipientName(null);
        link.setManualBankName(null);
        link.setManualPaymentUrl(null);
        link.setManualPaymentButtonLabel(null);
        link.setManualComment(null);
        link.setContractorAllocationId(null);
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setPaperInvoiceIssuedAt(null);
        link.setLastError(null);
    }

    private InvoicePaymentMode invoicePaymentMode(Order order) {
        return order == null || order.getInvoicePaymentMode() == null
                ? InvoicePaymentMode.AUTO_ROUTING
                : order.getInvoicePaymentMode();
    }

    private InvoicePaymentMode paymentModeForTarget(PaymentRouteChangeTarget target) {
        return switch (target) {
            case EMPLOYEE_REQUISITES -> InvoicePaymentMode.EMPLOYEE_REQUISITES;
            case OWNER_TBANK -> InvoicePaymentMode.OWNER_TBANK;
            case OWNER_PAPER_INVOICE -> InvoicePaymentMode.OWNER_PAPER_INVOICE;
        };
    }

    private String configuredPaymentModeLabel(InvoicePaymentMode mode) {
        return switch (mode) {
            case EMPLOYEE_REQUISITES -> "Реквизиты специалиста/менеджера";
            case OWNER_TBANK -> "Эквайринг банка владельца";
            case OWNER_PAPER_INVOICE -> "Бумажный счёт владельца";
            case AUTO_ROUTING -> "Автоматическое распределение";
        };
    }

    private String configuredPaymentModeRecipient(InvoicePaymentMode mode) {
        return switch (mode) {
            case EMPLOYEE_REQUISITES -> "Специалист/менеджер";
            case OWNER_TBANK, OWNER_PAPER_INVOICE -> "Владелец";
            case AUTO_ROUTING -> "";
        };
    }

    private boolean isExplicitElectronicPaymentMode(InvoicePaymentMode mode) {
        return mode == InvoicePaymentMode.EMPLOYEE_REQUISITES
                || mode == InvoicePaymentMode.OWNER_TBANK;
    }

    private boolean canReuseExplicitPaymentRoute(
            PaymentLink link,
            InvoicePaymentMode mode,
            long currentAmountKopecks
    ) {
        if (link == null
                || link.getAmountKopecks() != currentAmountKopecks
                || (link.getReservedAmountKopecks() != null
                && link.getReservedAmountKopecks() != currentAmountKopecks)) {
            return false;
        }
        if (mode == InvoicePaymentMode.OWNER_TBANK) {
            return link.getPaymentMethod() == PaymentMethod.BANK_FORM
                    || link.getPaymentMethod() == PaymentMethod.SBP_QR;
        }
        return mode == InvoicePaymentMode.EMPLOYEE_REQUISITES
                && (link.getManualSource() == ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE
                || link.getManualSource() == ManualPaymentSource.MANUAL_TASK);
    }

    private boolean isPaperInvoice(PaymentLink link) {
        return link != null && link.getPaymentMethod() == PaymentMethod.OWNER_PAPER_INVOICE;
    }

    private void reserveContractorShadowRouteSafely(Long linkId, String routeGeneration) {
        try {
            contractorPaymentShadowService.reserveForPaymentLinkId(linkId, routeGeneration);
        } catch (RuntimeException e) {
            log.error(
                    "Не удалось записать тестовый маршрут платежной ссылки: linkId={}, code={}",
                    linkId,
                    e.getClass().getSimpleName()
            );
        }
    }

    @Transactional
    public PaymentRouteSelection selectCommonInvoiceRoute(Manager manager, long amountKopecks) {
        return selectCommonInvoiceRoute(manager, amountKopecks, false);
    }

    @Transactional
    public PaymentRouteSelection selectCommonInvoiceOwnerAcquiringRoute(Manager manager, long amountKopecks) {
        return selectCommonInvoiceRoute(manager, amountKopecks, true);
    }

    private PaymentRouteSelection selectCommonInvoiceRoute(
            Manager manager,
            long amountKopecks,
            boolean forceTbankAcquiring
    ) {
        if (amountKopecks <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "У общего счета нет суммы к оплате");
        }
        if (!forceTbankAcquiring && TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT.equals(
                runtimeSettingsService.paymentInstructionSource()
        )) {
            return new PaymentRouteSelection(
                    TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT,
                    null,
                    "",
                    "",
                    "",
                    null,
                    null,
                    null,
                    "",
                    "",
                    "",
                    "",
                    "",
                    commonInvoiceManagerText(manager)
            );
        }
        PaymentProfile profile = paymentProfileService.lockForRouting(
                paymentProfileService.selectForManager(manager)
        );
        boolean tochkaProvider = paymentProfileService.isTochkaProvider(profile);
        TbankPaymentProfile runtimeProfile = tochkaProvider
                ? null
                : paymentProfileService.toRuntime(profile);
        TochkaPaymentProfile tochkaProfile = tochkaProvider
                ? tochkaPaymentProfileResolver.resolve(profile)
                : null;
        PaymentLink route = new PaymentLink();
        route.setAmountKopecks(amountKopecks);
        route.setReservedAmountKopecks(amountKopecks);
        route.setDescription("Общий счет");
        applyPaymentProfile(route, profile);

        // Common-invoice tasks are reserved exclusively through the typed
        // task ledger in selectCommonInvoiceTaskRoute. Falling back here must
        // never rediscover a legacy task without source generation/binding.
        if (!forceTbankAcquiring
                && allowLegacyManualProfileRoute()
                && shouldUseManualPayment(profile, amountKopecks, LocalDateTime.now(), null)) {
            applyManualProfilePayment(route, profile);
        } else {
            applyBankPaymentRoute(route);
        }

        return new PaymentRouteSelection(
                route.getPaymentMethod() == PaymentMethod.BANK_FORM
                        || route.getPaymentMethod() == PaymentMethod.SBP_QR
                        ? TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK
                        : route.getPaymentMethod().name(),
                profile.getId(),
                normalize(profile.getCode()),
                normalize(profile.getName()),
                normalize(tochkaProfile == null
                        ? runtimeProfile == null ? null : runtimeProfile.terminalKey()
                        : tochkaProfile.merchantId()),
                manualSourceName(route),
                route.getManualPaymentTask() == null ? null : route.getManualPaymentTask().getId(),
                manualPaymentTypeName(route),
                normalize(route.getManualPhone()),
                manualRecipientName(route),
                isManualPayment(route) ? manualPaymentUrlForRead(route.getManualPaymentUrl()) : "",
                manualButtonLabel(route),
                normalize(route.getManualComment()),
                isManualPayment(route) ? paymentInstructionText(route, "") : ""
        );
    }

    @Transactional
    public Optional<PaymentRouteSelection> selectCommonInvoiceTaskRoute(
            com.hunt.otziv.common_billing.model.CommonInvoice invoice,
            Manager manager,
            long amountKopecks
    ) {
        // A new task route is safe only while the typed actual-recipient flow
        // is authoritative. Existing frozen routes are handled by the caller
        // before this selector is reached.
        if (!actualPaymentAttributionService.actualRecipientAccountingEnabled()) {
            invoice.setPaymentRouteManualTaskSourceGeneration(null);
            return Optional.empty();
        }
        PaymentProfile profile = paymentProfileService.lockForRouting(
                paymentProfileService.selectForManager(manager));
        Optional<ManualPaymentTaskRouteSnapshot> snapshot = taskReceiptIntegrationService
                .reserveForCommonInvoice(invoice, manager.getId(), profile.getId(), amountKopecks);
        if (snapshot.isEmpty()) {
            invoice.setPaymentRouteManualTaskSourceGeneration(null);
            return Optional.empty();
        }
        ManualPaymentTaskRouteSnapshot task = snapshot.get();
        String transferNumber = manualTaskTransferNumber(task.manualPhone());
        return Optional.of(new PaymentRouteSelection(
                PaymentMethod.MANUAL_MOBILE_BANK.name(), profile.getId(),
                normalize(profile.getCode()), normalize(profile.getName()), "",
                ManualPaymentSource.MANUAL_TASK.name(), task.taskId(), ManualPaymentType.MOBILE_BANK.name(),
                transferNumber, manualRecipientName(task.bankRecipientName()), limit(task.bankName(), 120),
                "", "",
                "Платёжное задание #" + task.taskId(),
                paymentInstructionTextForTask(task), task.source().sourceGeneration(), task.taskGeneration()
        ));
    }

    private String commonInvoiceManagerText(Manager manager) {
        String text = normalize(manager == null ? null : manager.getPayText());
        return limit(
                text.isBlank()
                        ? "Здравствуйте, напоминаем об оплате выполненных заказов. Пришлите чек после оплаты."
                        : text,
                1000
        );
    }

    private void ensureOrderNotCoveredByActiveCommonInvoice(Long orderId) {
        CommonBillingService commonBillingService = commonBillingServiceProvider.getIfAvailable();
        if (commonBillingService == null) {
            return;
        }
        final boolean covered;
        try {
            covered = commonBillingService.isOrderInActiveCommonInvoice(orderId);
        } catch (RuntimeException e) {
            log.warn("Не удалось проверить общий счет заказа {} перед созданием отдельной ссылки", orderId, e);
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Не удалось безопасно проверить общий счет заказа. Отдельная платежная ссылка не создана.",
                    e
            );
        }
        if (covered) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Заказ уже включен в активный общий счет. Используйте единую ссылку общего счета;"
                            + " отдельная ссылка для этого заказа заблокирована."
            );
        }
    }

    private void requirePaymentLinksEnabled() {
        if (!runtimeSettingsService.isPaymentLinksEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платежные ссылки выключены в настройках");
        }
    }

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
     * Fail-closed preflight for a task price entering or leaving an order.
     * Only a route with no client/bank evidence can be retired. The caller's
     * transaction keeps the order and link locks until the task, reward and
     * payable amount have changed together.
     */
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
            if (status == PaymentLinkStatus.REJECTED
                    || status == PaymentLinkStatus.CANCELED
                    || status == PaymentLinkStatus.REVERSED
                    || status == PaymentLinkStatus.REFUNDED
                    || status == PaymentLinkStatus.EXPIRED
                    || status == PaymentLinkStatus.FAILED) {
                continue;
            }
            if (canRetireStaleLink(link)) {
                String retirementReason = limit(
                        normalize(reason).isBlank()
                                ? "Состав суммы заказа изменен до начала платежа"
                                : normalize(reason),
                        512
                );
                // Release the source-bound task ledger/reservation while the
                // original route is still locked and identifiable. Merely
                // expiring the public link would otherwise leave a phantom
                // MANUAL_TASK commitment after the order amount is reduced.
                taskReceiptIntegrationService.release(link, retirementReason);
                link.setStatus(PaymentLinkStatus.EXPIRED);
                link.setLastError(retirementReason);
                paymentLinkRepository.save(link);
                contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
                retired++;
                continue;
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "По счету уже есть действие клиента, банка или состояние сверки. "
                            + "Сначала завершите ручную сверку платежа"
            );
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
    public PaymentLinkReconcileResult reconcileActiveLinkForOrder(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return new PaymentLinkReconcileResult(null, null, null, false);
        }
        LocalDateTime now = LocalDateTime.now();
        Optional<PaymentLink> candidate = paymentLinkRepository
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        orderId,
                        ORDER_RECONCILIATION_CANDIDATE_STATUSES,
                        now
                );
        if (candidate.isEmpty()) {
            return new PaymentLinkReconcileResult(null, null, null, false);
        }

        PaymentLink candidateLink = candidate.get();
        Long linkId = candidateLink.getId();
        PaymentLink snapshot = shouldObserveBankState(candidateLink) && linkId != null
                ? paymentLinkRepository.findByIdWithOrder(linkId).orElse(candidateLink)
                : candidateLink;
        ProviderStateObservation observation = observeBankState(snapshot);
        return transactionExecutor.required(() ->
                reconcileActiveLinkLocked(orderId, linkId, observation)
        );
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
            if (PAID_STATUSES.contains(link.getStatus())
                    || link.getPaidAt() != null
                    || link.getConfirmedAmountKopecks() != null
                    || link.getAmountKopecks() == payableKopecks) {
                continue;
            }
            if (canRetireStaleLink(link)) {
                expireIfAmountChanged(link);
                if (link.getContractorAllocationId() != null) {
                    contractorPaymentLiveRoutingService.releaseClosedPaymentLink(link);
                }
                continue;
            }
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
            link.setExpiresAt(now);
            link.setLastError(limit(
                    "Сумма заказа изменилась: было "
                            + amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString()
                            + " руб., стало "
                            + amountRubles(payableKopecks).stripTrailingZeros().toPlainString()
                            + " руб.; есть признаки платежного действия, нужна сверка",
                    512
            ));
            paymentLinkRepository.save(link);
        }
        return linked;
    }

    private PaymentLinkReconcileResult reconcileActiveLinkLocked(
            Long orderId,
            Long linkId,
            ProviderStateObservation observation
    ) {
        if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return new PaymentLinkReconcileResult(linkId, null, null, false);
        }
        PaymentLink link = linkId == null
                ? null
                : paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (!hasOrderBinding(link, orderId)) {
            return new PaymentLinkReconcileResult(linkId, null, null, false);
        }

        PaymentLinkStatus before = link.getStatus();
        applyObservedBankStateIfCurrent(link, observation, orderId);
        expireIfPastDue(link);
        if (REUSABLE_STATUSES.contains(link.getStatus()) && expireIfAmountChanged(link)) {
            link = paymentLinkRepository.findById(link.getId()).orElse(link);
        }
        return new PaymentLinkReconcileResult(
                link.getId(),
                before,
                link.getStatus(),
                before != link.getStatus()
        );
    }

    private PaymentLink preparedCandidate(
            Order order,
            Manager manager,
            PaymentProfile profile,
            long amountKopecks,
            LocalDateTime now,
            Long excludedLinkId
    ) {
        PaymentLink link = newPaymentLink(order, amountKopecks, now);
        applyPaymentProfile(link, profile);
        routePayment(link, manager, profile, amountKopecks, now, excludedLinkId);
        return link;
    }

    private PaymentLink newPaymentLink(Order order, long amountKopecks, LocalDateTime now) {
        PaymentLink link = new PaymentLink();
        link.setToken(newToken());
        link.setOrder(order);
        link.setAmountKopecks(amountKopecks);
        link.setReservedAmountKopecks(amountKopecks);
        link.setDescription(description(order));
        String defaultEmail = defaultPayerEmail(order);
        if (!defaultEmail.isBlank()) {
            link.setPayerEmail(defaultEmail);
        }
        link.setExpiresAt(now.plus(properties.getLinkTtl()));
        contractorPaymentShadowService.preparePaymentLinkSource(link, now);
        return link;
    }

    private void routePayment(
            PaymentLink link,
            Manager manager,
            PaymentProfile profile,
            long amountKopecks,
            LocalDateTime now,
            Long excludedLinkId
    ) {
        routePaymentWithoutTask(link, profile, amountKopecks, now, excludedLinkId);
    }

    private void routePaymentWithoutTask(
            PaymentLink link, PaymentProfile profile, long amountKopecks,
            LocalDateTime now, Long excludedLinkId
    ) {
        if (allowLegacyManualProfileRoute() && shouldUseManualPayment(profile, amountKopecks, now, excludedLinkId)) {
            applyManualProfilePayment(link, profile);
        } else {
            applyBankPaymentRoute(link);
        }
    }

    private boolean allowLegacyManualProfileRoute() {
        return !contractorPaymentLiveRoutingService.configuredButBlockedForNewRoutes();
    }

    private void applyBankPaymentRoute(PaymentLink link) {
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setManualSource(null);
        link.setManualPaymentTask(null);
        link.setManualPaymentType(null);
        link.setManualPaymentUrl(null);
        link.setManualPaymentButtonLabel(null);
    }

    private boolean canReuseLink(PaymentLink current, PaymentLink candidate) {
        return current.getAmountKopecks() == candidate.getAmountKopecks()
                && current.getReservedAmountKopecks() == candidate.getReservedAmountKopecks()
                && current.getPaymentMethod() == candidate.getPaymentMethod()
                && sameId(current.getPaymentProfile(), candidate.getPaymentProfile())
                && current.getManualSource() == candidate.getManualSource()
                && sameId(current.getManualPaymentTask(), candidate.getManualPaymentTask())
                && current.getManualPaymentType() == candidate.getManualPaymentType()
                && normalize(current.getManualPhone()).equals(normalize(candidate.getManualPhone()))
                && normalize(current.getManualRecipientName()).equals(normalize(candidate.getManualRecipientName()))
                && normalize(current.getManualPaymentUrl()).equals(normalize(candidate.getManualPaymentUrl()))
                && normalize(current.getManualPaymentButtonLabel()).equals(normalize(candidate.getManualPaymentButtonLabel()))
                && normalize(current.getManualComment()).equals(normalize(candidate.getManualComment()));
    }

    private boolean canReuseFrozenPaymentRoute(PaymentLink link, long currentAmountKopecks) {
        if (link == null || link.getAmountKopecks() != currentAmountKopecks) {
            return false;
        }
        Long reserved = link.getReservedAmountKopecks();
        if (reserved != null && reserved != currentAmountKopecks) {
            return false;
        }
        if (link.getPaymentMethod() == PaymentMethod.BANK_FORM
                || link.getPaymentMethod() == PaymentMethod.SBP_QR) {
            return (link.getPaymentProfile() != null && link.getPaymentProfile().getId() != null)
                    || !normalize(link.getPaymentProfileCode()).isBlank()
                    || !normalize(link.getTbankTerminalKey()).isBlank();
        }
        if (link.getPaymentMethod() == PaymentMethod.MANUAL_MOBILE_BANK
                || link.getPaymentMethod() == PaymentMethod.MANUAL_EXTERNAL_LINK) {
            return (link.getManualPaymentTask() != null && link.getManualPaymentTask().getId() != null)
                    || (link.getPaymentProfile() != null && link.getPaymentProfile().getId() != null)
                    || link.getContractorAllocationId() != null;
        }
        return false;
    }

    private boolean isFrozenContractorRoute(PaymentLink link) {
        return link != null
                && link.getContractorAllocationId() != null
                && link.getManualSource() == ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE;
    }

    private boolean canReuseContractorLink(PaymentLink link, long currentAmountKopecks) {
        if (!isFrozenContractorRoute(link) || link.getAmountKopecks() != currentAmountKopecks) {
            return false;
        }
        Long reserved = link.getReservedAmountKopecks();
        return reserved == null || reserved == currentAmountKopecks;
    }

    private boolean isContractorRecipient(ContractorPaymentAllocation allocation) {
        return allocation != null
                && (allocation.getRecipientType() == ContractorRecipientType.SPECIALIST
                || allocation.getRecipientType() == ContractorRecipientType.MANAGER);
    }

    private void prepareLivePaymentLinkSourceOrFail(PaymentLink link, LocalDateTime now) {
        contractorPaymentShadowService.prepareLivePaymentLinkSource(link, now);
        if (!paymentLinkSourceSnapshotReady(link)) {
            failClosedLiveRoutingWithoutAllocation(link, "source_snapshot_not_ready");
        }
    }

    private boolean paymentLinkSourceSnapshotReady(PaymentLink link) {
        Order order = link == null ? null : link.getOrder();
        return link != null
                && order != null
                && link.getShadowRouteGeneration() != null
                && !link.getShadowRouteGeneration().isBlank()
                && link.getShadowRoutePreparedAt() != null
                && Objects.equals(link.getShadowRouteOrderId(), order.getId())
                && Objects.equals(link.getShadowRouteAmountKopecks(), link.getAmountKopecks());
    }

    private ContractorPaymentAllocation requireLiveRoutingAllocation(
            PaymentLink link,
            ContractorPaymentAllocation allocation,
            String reason
    ) {
        if (allocation == null) {
            failClosedLiveRoutingWithoutAllocation(link, reason);
        }
        if (allocation.getId() == null) {
            failClosedLiveRoutingWithoutAllocation(link, "allocation_without_id");
        }
        return allocation;
    }

    private void failClosedLiveRoutingWithoutAllocation(PaymentLink link, String reason) {
        String cleanReason = normalize(reason).isBlank() ? "unknown" : normalize(reason);
        String runtimeStatus = liveRoutingRuntimeStatusSummary();
        String error = LIVE_ROUTING_MISSING_ALLOCATION_PREFIX + cleanReason + "; " + runtimeStatus;
        if (link != null) {
            link.setStatus(PaymentLinkStatus.FAILED);
            link.setLastError(limit(error, 512));
        }
        Long orderId = link == null || link.getOrder() == null ? null : link.getOrder().getId();
        Long linkId = link == null ? null : link.getId();
        Long amount = link == null ? null : link.getAmountKopecks();
        notifyLiveRoutingFailClosedIssue(link, cleanReason, error);
        log.error(
                "LIVE contractor routing failed closed: reason={}, runtime={}, orderId={}, linkId={}, amountKopecks={}, shadowGeneration={}",
                cleanReason,
                runtimeStatus,
                orderId,
                linkId,
                amount,
                link == null ? null : link.getShadowRouteGeneration()
        );
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Новая система оплат включена, но маршрут получателя не зафиксирован. "
                        + "Счет не отправлен; проверьте LIVE-routing: " + cleanReason
        );
    }

    private boolean isKnownLiveRoutingFailClosed(RuntimeException exception) {
        if (!(exception instanceof ResponseStatusException responseStatusException)) {
            return false;
        }
        String reason = normalize(responseStatusException.getReason()).toLowerCase(Locale.ROOT);
        return reason.contains("live-routing")
                || reason.contains("маршрут получателя не зафиксирован");
    }

    private void notifyLiveRoutingFailClosedIssue(PaymentLink link, String reason, String details) {
        Order order = link == null ? null : link.getOrder();
        Long orderId = order == null ? null : order.getId();
        if (orderId == null || orderId <= 0) {
            return;
        }
        String cleanReason = normalize(reason);
        if (cleanReason.isBlank()) {
            cleanReason = "unknown";
        }
        String cleanDetails = normalize(details);
        String amount = link == null
                ? "не указана"
                : amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString() + " ₽";
        paymentIssueReminderService.notifyOrderIssue(
                orderId,
                LIVE_ROUTING_FAIL_CLOSED_REMINDER_SOURCE,
                orderId,
                "Платёж требует внимания: заказ №" + orderId,
                limit(
                        "Система остановила выставление счёта: не удалось безопасно зафиксировать LIVE-маршрут оплаты."
                                + "\nЗаказ: №" + orderId
                                + "\nСумма: " + amount
                                + "\nПричина: " + cleanReason
                                + (cleanDetails.isBlank() ? "" : "\nДетали: " + cleanDetails)
                                + "\nКлиенту сомнительный счёт не отправлен. Проверьте реквизиты, допуск и лимиты специалиста/менеджера.",
                        1000
                )
        );
    }

    private String readableRoutingException(RuntimeException exception) {
        if (exception instanceof ResponseStatusException responseStatusException) {
            String reason = normalize(responseStatusException.getReason());
            if (!reason.isBlank()) {
                return reason;
            }
        }
        String message = normalize(exception == null ? null : exception.getMessage());
        if (!message.isBlank()) {
            return message;
        }
        return exception == null ? "unknown" : exception.getClass().getSimpleName();
    }

    private String liveRoutingRuntimeStatusSummary() {
        try {
            ContractorPaymentRuntimeSwitch.RuntimeStatus status = contractorPaymentRuntimeSwitch.status();
            if (status == null) {
                return "runtime_status=unavailable";
            }
            return "routingMaster=" + status.liveRoutingMasterEnabled()
                    + ",routingDb=" + status.liveRoutingDatabaseEnabled()
                    + ",routingEnabled=" + status.liveRoutingEnabled()
                    + ",rewardMaster=" + status.rewardAttributionMasterEnabled()
                    + ",rewardDb=" + status.rewardAttributionDatabaseEnabled()
                    + ",rewardLive=" + status.rewardAttributionLiveEnabled()
                    + ",blockers=" + contractorPaymentRuntimeSwitch.liveRoutingBlockers();
        } catch (RuntimeException exception) {
            return "runtime_status_error=" + exception.getClass().getSimpleName();
        }
    }

    private void applyContractorPaymentRoute(
            PaymentLink link,
            ContractorPaymentAllocation allocation
    ) {
        String recipient = normalize(allocation.getRecipientNameSnapshot());
        String phone = normalize(allocation.getPaymentPhoneSnapshot());
        if (recipient.isBlank() || phone.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "В зафиксированном платежном профиле отсутствуют обязательные реквизиты"
            );
        }
        link.setContractorAllocationId(allocation.getId());
        link.setPaymentProfile(null);
        link.setPaymentProfileCode("CONTRACTOR");
        link.setPaymentProfileName(allocation.getRecipientType() == ContractorRecipientType.SPECIALIST
                ? "Платёжный профиль специалиста"
                : "Платёжный профиль менеджера");
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setManualPaymentTask(null);
        // Contractor PII has one encrypted source of truth: the allocation
        // snapshot. Legacy payment-link columns must stay empty.
        link.setManualPhone(null);
        link.setManualRecipientName(null);
        link.setManualBankName(limit(allocation.getBankNameSnapshot(), 120));
        link.setManualPaymentUrl(null);
        link.setManualPaymentButtonLabel(null);
        // The custom comment may contain personal data. It is rendered only
        // from the encrypted allocation snapshot and never copied to this
        // legacy plaintext column.
        link.setManualComment(null);
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
    }

    private boolean canReuseStartedBankLink(PaymentLink link, long currentAmountKopecks) {
        if (link == null
                || (link.getPaymentMethod() != PaymentMethod.BANK_FORM
                && link.getPaymentMethod() != PaymentMethod.SBP_QR)
                || normalize(link.getTbankPaymentId()).isBlank()
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null
                || link.getAmountKopecks() != currentAmountKopecks) {
            return false;
        }
        Long reservedAmountKopecks = link.getReservedAmountKopecks();
        return reservedAmountKopecks == null || reservedAmountKopecks == currentAmountKopecks;
    }

    private boolean canRetireStaleLink(PaymentLink link) {
        return link != null
                && RECREATABLE_STALE_STATUSES.contains(link.getStatus())
                && !hasStartedBankPayment(link);
    }

    private boolean hasStartedBankPayment(PaymentLink link) {
        if (link == null) {
            return false;
        }
        if (hasBankInitReservation(link)) {
            return true;
        }
        return (link.getPaymentMethod() == PaymentMethod.BANK_FORM || link.getPaymentMethod() == PaymentMethod.SBP_QR)
                && !normalize(link.getTbankPaymentId()).isBlank();
    }

    private boolean hasBankInitReservation(PaymentLink link) {
        return link != null && !normalize(link.getBankInitNonce()).isBlank();
    }

    private boolean sameId(PaymentProfile left, PaymentProfile right) {
        Long leftId = left == null ? null : left.getId();
        Long rightId = right == null ? null : right.getId();
        return leftId == null ? rightId == null : leftId.equals(rightId);
    }

    private boolean sameId(ManualPaymentTask left, ManualPaymentTask right) {
        Long leftId = left == null ? null : left.getId();
        Long rightId = right == null ? null : right.getId();
        return leftId == null ? rightId == null : leftId.equals(rightId);
    }

    private void retireStaleReusableLink(PaymentLink link) {
        taskReceiptIntegrationService.release(link,
                "Платежная ссылка пересоздана из-за изменения суммы или маршрута оплаты");
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setLastError("Платежная ссылка пересоздана из-за изменения суммы или маршрута оплаты");
        paymentLinkRepository.save(link);
    }

    private void expireStaleManualLinks(LocalDateTime now) {
        String reason = "Срок действия ручной платежной ссылки истек";
        paymentLinkRepository.findExpiredManualLinksForUpdate(
                MANUAL_PAYMENT_METHODS,
                Set.of(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, PaymentLinkStatus.MANUAL_REPORTED), now
        ).forEach(link -> {
            taskReceiptIntegrationService.release(link, reason);
            link.setStatus(PaymentLinkStatus.EXPIRED);
            link.setLastError(reason);
            paymentLinkRepository.save(link);
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PublicPaymentLinkResponse publicLink(String token) {
        PaymentLink snapshot = findPublicLink(token);
        PublicBankStateProbe probe = observePublicBankState(snapshot);
        Long snapshotOrderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();

        PublicLinkRefresh refreshed = transactionExecutor.required(() ->
                refreshPublicLink(token, probe, snapshotOrderId)
        );
        if (!refreshed.replacementRequired() || refreshed.orderId() == null) {
            return refreshed.response();
        }

        Long replacementId = transactionExecutor.required(() ->
                resolveReplacementOrderFirst(refreshed.orderId(), refreshed.linkId())
        );
        if (replacementId == null || replacementId.equals(refreshed.linkId())) {
            return refreshed.response();
        }

        PaymentLink replacementSnapshot = paymentLinkRepository
                .findByIdWithOrder(replacementId)
                .orElse(null);
        if (replacementSnapshot == null) {
            return refreshed.response();
        }
        PublicBankStateProbe replacementProbe = observePublicBankState(replacementSnapshot);
        PublicPaymentLinkResponse currentReplacement = transactionExecutor.required(() ->
                refreshPublicReplacement(replacementId, replacementProbe)
        );
        return currentReplacement == null ? refreshed.response() : currentReplacement;
    }

    private PublicLinkRefresh refreshPublicLink(
            String token,
            PublicBankStateProbe probe,
            Long snapshotOrderId
    ) {
        ProviderStateObservation observation = probe.observation();
        Long lockedOrderId = snapshotOrderId == null
                ? lockObservedOrderFirst(observation)
                : orderRepository.findByIdForCounterUpdate(snapshotOrderId).map(Order::getId).orElse(null);
        PaymentLink link = findPublicLinkForUpdateStrict(token);
        markPublicBankStateAttempt(link, probe);
        if (hasOrderBinding(link, lockedOrderId)) {
            recoverExpiredBankInitReservationLocked(link, LocalDateTime.now(), "public_get");
        }
        applyObservedBankStateIfCurrent(link, observation, lockedOrderId);
        expireIfPastDue(link);
        expireIfAmountChanged(link);
        LocalDateTime now = LocalDateTime.now();
        return new PublicLinkRefresh(
                toPublicResponse(link),
                link.getId(),
                link.getOrder() == null ? null : link.getOrder().getId(),
                shouldResolveReplacementPublicLink(link, now)
        );
    }

    /**
     * Runs only after the old payment-link transaction has committed. The
     * canonical order is therefore the first write lock in the replacement
     * flow, matching manager-side creation and avoiding link/order inversion.
     */
    private Long resolveReplacementOrderFirst(Long orderId, Long sourceLinkId) {
        if (orderId == null || orderId <= 0) {
            return null;
        }
        if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return null;
        }

        LocalDateTime now = LocalDateTime.now();
        Optional<PaymentLink> existing = paymentLinkRepository
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        orderId,
                        REUSABLE_STATUSES,
                        now
                )
                .filter(candidate -> candidate.getId() == null || !candidate.getId().equals(sourceLinkId));
        if (existing.isPresent()) {
            return existing.get().getId();
        }
        return createReplacementPublicLink(orderId, now)
                .map(PaymentLink::getId)
                .orElse(null);
    }

    private PublicPaymentLinkResponse refreshPublicReplacement(
            Long linkId,
            PublicBankStateProbe probe
    ) {
        ProviderStateObservation observation = probe.observation();
        Long lockedOrderId = lockObservedOrderFirst(observation);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (link == null) {
            return null;
        }
        markPublicBankStateAttempt(link, probe);
        applyObservedBankStateIfCurrent(link, observation, lockedOrderId);
        expireIfPastDue(link);
        expireIfAmountChanged(link);
        return toPublicResponse(link);
    }

    /**
     * Performs the provider request without a surrounding database transaction.
     * Its result is only an observation; all changes are applied after a fresh
     * pessimistic read of the payment-link row.
     */
    private BankStateObservation observeTbankState(PaymentLink link) {
        if (!shouldObserveTbankState(link)) {
            return null;
        }

        return requestTbankState(link);
    }

    private BankStateObservation observeTbankStateForManualCardPayment(PaymentLink link) {
        if (link == null
                || !runtimeSettingsService.isTbankEnabled()
                || isTochkaPaymentLink(link)
                || (link.getPaymentMethod() != PaymentMethod.BANK_FORM
                    && link.getPaymentMethod() != PaymentMethod.SBP_QR)
                || normalize(link.getTbankPaymentId()).isBlank()) {
            return null;
        }
        return requestTbankState(link);
    }

    private BankStateObservation requestTbankState(PaymentLink link) {
        String paymentId = normalize(link.getTbankPaymentId());
        try {
            PaymentProfile profile = resolvePaymentProfile(link);
            TbankPaymentProfile runtimeProfile = runtimeProfileForLink(profile, link);
            TbankGetStateResponse state = tbankClient.getState(runtimeProfile, paymentId);
            return new BankStateObservation(
                    link.getId(),
                    link.getOrder() == null ? null : link.getOrder().getId(),
                    normalize(link.getToken()),
                    paymentId,
                    normalize(link.getTbankOrderId()),
                    normalize(runtimeProfile.terminalKey()),
                    link.getAmountKopecks(),
                    link.getStatus(),
                    state
            );
        } catch (ResponseStatusException e) {
            log.warn(
                    "T-Bank GetState sync skipped: linkId={}, paymentId={}, status={}, reason={}",
                    link.getId(),
                    maskPaymentId(paymentId),
                    e.getStatusCode(),
                    normalize(e.getReason())
            );
        } catch (RuntimeException e) {
            log.warn(
                    "T-Bank GetState sync failed: linkId={}, paymentId={}",
                    link.getId(),
                    maskPaymentId(paymentId),
                    e
            );
        }
        return null;
    }

    /**
     * A public payment page may be reloaded several times at once (focus,
     * pageshow and a manual refresh). Keep those reads public, but do not turn
     * every reload into another provider request. The durable timestamp also
     * coordinates the public path with scheduled reconciliation; the local
     * atomic claim closes the gap before that timestamp is committed.
     */
    private PublicBankStateProbe observePublicBankState(PaymentLink link) {
        if (!shouldObserveBankState(link)) {
            return PublicBankStateProbe.skipped();
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime eligibleBefore = now.minus(PUBLIC_BANK_STATE_MIN_INTERVAL);
        if (link.getBankReconciliationAttemptedAt() != null
                && link.getBankReconciliationAttemptedAt().isAfter(eligibleBefore)) {
            return PublicBankStateProbe.skipped();
        }

        String claimKey = link.getId() == null
                ? "token:" + normalize(link.getToken())
                : "id:" + link.getId();
        AtomicBoolean claimed = new AtomicBoolean(false);
        publicBankStateClaims.compute(claimKey, (ignored, previous) -> {
            if (previous != null && previous.isAfter(eligibleBefore)) {
                return previous;
            }
            claimed.set(true);
            return now;
        });
        if (!claimed.get()) {
            return PublicBankStateProbe.skipped();
        }
        if (publicBankStateClaims.size() > 10_000) {
            publicBankStateClaims.entrySet().removeIf(entry -> !entry.getValue().isAfter(eligibleBefore));
        }
        return new PublicBankStateProbe(true, now, observeBankState(link));
    }

    private void markPublicBankStateAttempt(PaymentLink link, PublicBankStateProbe probe) {
        if (link != null && probe.attempted() && probe.attemptedAt() != null) {
            link.setBankReconciliationAttemptedAt(probe.attemptedAt());
        }
    }

    private boolean shouldObserveTbankState(PaymentLink link) {
        return link != null
                && runtimeSettingsService.isTbankEnabled()
                && !isTochkaPaymentLink(link)
                && (SYNCABLE_BANK_STATUSES.contains(link.getStatus())
                    || link.getBankCancelOriginStatus() != null)
                && !normalize(link.getTbankPaymentId()).isBlank();
    }

    private boolean shouldObserveBankState(PaymentLink link) {
        if (isTochkaPaymentLink(link)) {
            return link != null
                    && (SYNCABLE_BANK_STATUSES.contains(link.getStatus())
                        || link.getBankCancelOriginStatus() != null)
                    && !normalize(link.getTbankPaymentId()).isBlank();
        }
        return shouldObserveTbankState(link);
    }

    private ProviderStateObservation observeBankState(PaymentLink link) {
        return isTochkaPaymentLink(link) ? observeTochkaState(link) : observeTbankState(link);
    }

    private boolean isTochkaPaymentLink(PaymentLink link) {
        return link != null
                && link.getPaymentProfile() != null
                && paymentProfileService.isTochkaProvider(link.getPaymentProfile());
    }

    private TochkaStateObservation observeTochkaState(PaymentLink link) {
        if (!shouldObserveBankState(link) || !isTochkaPaymentLink(link)) {
            return null;
        }

        String operationId = normalize(link.getTbankPaymentId());
        PaymentProfile entityProfile = link.getPaymentProfile();
        Long profileId = entityProfile == null ? null : entityProfile.getId();
        TochkaPaymentMode expectedMode;
        TochkaPaymentProfile runtimeProfile;
        try {
            expectedMode = expectedTochkaMode(link.getPaymentMethod());
            runtimeProfile = tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile);
            if (!normalize(link.getTbankTerminalKey()).equals(runtimeProfile.merchantId())) {
                return failedTochkaObservation(
                        link,
                        profileId,
                        expectedMode,
                        "tochka_profile_merchant_binding_mismatch"
                );
            }
        } catch (RuntimeException failure) {
            return failedTochkaObservation(
                    link,
                    profileId,
                    null,
                    "tochka_profile_or_mode_validation_failed: " + tochkaProviderFailureReason(failure)
            );
        }

        PaymentInfoResponse response;
        try {
            response = tochkaClient.getPaymentInfo(runtimeProfile, operationId);
        } catch (ResponseStatusException failure) {
            log.warn(
                    "Tochka payment status sync skipped: linkId={}, operationId={}, status={}, reason={}",
                    link.getId(),
                    maskPaymentId(operationId),
                    failure.getStatusCode(),
                    normalize(failure.getReason())
            );
            return null;
        } catch (RuntimeException failure) {
            log.warn(
                    "Tochka payment status sync failed: linkId={}, operationId={}",
                    link.getId(),
                    maskPaymentId(operationId),
                    failure
            );
            return null;
        }

        try {
            PaymentOperation operation = requireSingleTochkaOperation(response);
            MappedPayment mapped = tochkaPaymentOperationMapper.map(
                    operation,
                    new ExpectedPayment(
                            operationId,
                            normalize(link.getTbankOrderId()),
                            runtimeProfile.customerCode(),
                            runtimeProfile.merchantId(),
                            link.getAmountKopecks(),
                            expectedMode
                    ),
                    false
            );
            return new TochkaStateObservation(
                    link.getId(),
                    link.getOrder() == null ? null : link.getOrder().getId(),
                    normalize(link.getToken()),
                    operationId,
                    normalize(link.getTbankOrderId()),
                    runtimeProfile.merchantId(),
                    runtimeProfile.customerCode(),
                    runtimeProfile.testMode(),
                    link.getAmountKopecks(),
                    link.getStatus(),
                    link.getPaymentMethod(),
                    profileId,
                    expectedMode,
                    mapped,
                    null
            );
        } catch (RuntimeException failure) {
            return failedTochkaObservation(
                    link,
                    profileId,
                    expectedMode,
                    "tochka_state_identity_or_status_validation_failed: "
                            + tochkaProviderFailureReason(failure)
            );
        }
    }

    private PaymentOperation requireSingleTochkaOperation(PaymentInfoResponse response) {
        List<PaymentOperation> operations = response == null
                || response.data() == null
                || response.data().operations() == null
                ? List.of()
                : response.data().operations().stream().filter(Objects::nonNull).toList();
        if (operations.size() != 1) {
            throw new TochkaProviderException(
                    "Точка API не вернула единственную ожидаемую платежную операцию",
                    false,
                    null
            );
        }
        return operations.getFirst();
    }

    private TochkaStateObservation failedTochkaObservation(
            PaymentLink link,
            Long profileId,
            TochkaPaymentMode expectedMode,
            String failureReason
    ) {
        return new TochkaStateObservation(
                link.getId(),
                link.getOrder() == null ? null : link.getOrder().getId(),
                normalize(link.getToken()),
                normalize(link.getTbankPaymentId()),
                normalize(link.getTbankOrderId()),
                normalize(link.getTbankTerminalKey()),
                "",
                false,
                link.getAmountKopecks(),
                link.getStatus(),
                link.getPaymentMethod(),
                profileId,
                expectedMode,
                null,
                limit(failureReason, 512)
        );
    }

    private TochkaPaymentMode expectedTochkaMode(PaymentMethod paymentMethod) {
        return switch (paymentMethod) {
            case BANK_FORM -> TochkaPaymentMode.CARD;
            case SBP_QR -> TochkaPaymentMode.SBP;
            default -> throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Способ оплаты платежной ссылки не соответствует Точке"
            );
        };
    }

    private TochkaPaymentMode tochkaMode(BankInitMode mode) {
        return mode == BankInitMode.SBP_QR ? TochkaPaymentMode.SBP : TochkaPaymentMode.CARD;
    }

    private void requireTochkaModeAllowed(TochkaPaymentProfile profile, BankInitMode mode) {
        TochkaPaymentMode requested = tochkaMode(mode);
        if (profile == null || !profile.paymentModes().contains(requested)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Способ оплаты " + requested.code() + " выключен в платежном профиле Точки"
            );
        }
    }

    private void applyObservedBankStateIfCurrent(
            PaymentLink link,
            ProviderStateObservation observation,
            Long lockedOrderId
    ) {
        if (observation instanceof BankStateObservation tbankObservation) {
            applyObservedTbankStateIfCurrent(link, tbankObservation, lockedOrderId);
            return;
        }
        if (observation instanceof TochkaStateObservation tochkaObservation) {
            applyObservedTochkaStateIfCurrent(link, tochkaObservation, lockedOrderId);
        }
    }

    private void applyObservedTochkaStateIfCurrent(
            PaymentLink link,
            TochkaStateObservation observation,
            Long lockedOrderId
    ) {
        if (!matchesTochkaObservationBinding(link, observation, lockedOrderId)) {
            return;
        }
        if (!normalize(observation.failureReason()).isBlank()) {
            if (!isFinalStatus(link.getStatus())) {
                link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
                link.setLastError(observation.failureReason());
            }
            return;
        }

        MappedPayment mapped = observation.mapped();
        if (mapped == null) {
            return;
        }
        if (shouldIgnoreStaleTochkaStatus(link, mapped.status())) {
            log.info(
                    "Stale Tochka status ignored for payment: linkId={}, current={}, incoming={}",
                    link.getId(),
                    link.getStatus(),
                    mapped.providerStatus()
            );
            return;
        }
        boolean unchangedSnapshot = link.getStatus() == observation.status();
        boolean monotonicRefundProgress = isTochkaRefundStatus(mapped.status())
                && isAllowedTochkaRefundProgress(link.getStatus(), mapped.status());
        boolean alreadyApplied = link.getStatus() == mapped.status();
        if (!unchangedSnapshot && !monotonicRefundProgress && !alreadyApplied) {
            return;
        }

        PaymentProfile entityProfile = link.getPaymentProfile();
        TochkaPaymentProfile runtimeProfile =
                tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile);
        if (!Objects.equals(observation.profileId(), entityProfile == null ? null : entityProfile.getId())
                || !observation.merchantId().equals(runtimeProfile.merchantId())
                || !observation.customerCode().equals(runtimeProfile.customerCode())
                || observation.testMode() != runtimeProfile.testMode()) {
            quarantineTochkaState(link, "tochka_profile_changed_after_status_observation");
            return;
        }

        // Never catch a financial transition failure in this joined transaction.
        // A nested @Transactional participant may already have marked it rollback-only;
        // the caller must observe the failure and quarantine it in a fresh transaction.
        applyValidatedTochkaState(link, mapped, entityProfile, runtimeProfile);
    }

    private void applyValidatedTochkaState(
            PaymentLink link,
            MappedPayment mapped,
            PaymentProfile entityProfile,
            TochkaPaymentProfile runtimeProfile
    ) {
        PaymentLinkStatus before = link.getStatus();
        link.setProviderTerminalStatus(mapped.providerStatus());
        link.setTbankTerminalKey(runtimeProfile.merchantId());
        applyPaymentProfile(link, entityProfile);

        if (link.getBankCancelOriginStatus() != null || hasBankCancelReservation(link)) {
            if (isTochkaRefundStatus(mapped.status())) {
                markFinalBankStatus(link, mapped.status(), mapped.providerStatus());
                clearBankCancelContext(link);
            } else {
                link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
                link.setLastError(limit(
                        BANK_CANCEL_IN_PROGRESS_PREFIX + " tochka_refund_awaiting_terminal_status; observed="
                                + mapped.providerStatus(),
                        512
                ));
            }
        } else {
            applyTochkaMappedStatus(link, mapped, runtimeProfile.testMode());
        }

        if (isTochkaRefundStatus(link.getStatus()) && before != link.getStatus()) {
            paymentLinkReturnOutboxService.enqueue(link);
            reconcileContractorPaymentRouteAfterCommit(link.getId());
        }
    }

    private boolean matchesTochkaObservationBinding(
            PaymentLink link,
            TochkaStateObservation observation,
            Long lockedOrderId
    ) {
        return link != null
                && observation != null
                && isTochkaPaymentLink(link)
                && sameObservedLink(link, observation)
                && lockedOrderId != null
                && lockedOrderId.equals(observation.orderId())
                && link.getOrder() != null
                && lockedOrderId.equals(link.getOrder().getId())
                && link.getAmountKopecks() == observation.amountKopecks()
                && link.getPaymentMethod() == observation.paymentMethod()
                && normalize(link.getTbankOrderId()).equals(observation.paymentLinkId())
                && normalize(link.getTbankPaymentId()).equals(observation.operationId())
                && normalize(link.getTbankTerminalKey()).equals(observation.merchantId())
                && Objects.equals(
                        link.getPaymentProfile() == null ? null : link.getPaymentProfile().getId(),
                        observation.profileId()
                );
    }

    private void applyTochkaMappedStatus(
            PaymentLink link,
            MappedPayment mapped,
            boolean providerTestMode
    ) {
        switch (mapped.status()) {
            case INITIATED -> {
                if (link.getStatus() == PaymentLinkStatus.CREATED
                        || link.getStatus() == PaymentLinkStatus.INITIATED) {
                    link.setStatus(PaymentLinkStatus.INITIATED);
                    link.setLastError(null);
                }
            }
            case CONFIRMED -> confirmPayment(link, providerTestMode);
            case EXPIRED -> markFinalBankStatus(link, PaymentLinkStatus.EXPIRED, mapped.providerStatus());
            case REFUNDED, PARTIAL_REFUNDED ->
                    markFinalBankStatus(link, mapped.status(), mapped.providerStatus());
            case NEEDS_RECONCILIATION -> quarantineTochkaState(
                    link,
                    "tochka_status_requires_reconciliation: " + mapped.providerStatus()
            );
            default -> quarantineTochkaState(
                    link,
                    "tochka_status_not_supported_for_one_stage_flow: " + mapped.providerStatus()
            );
        }
    }

    private void quarantineTochkaState(PaymentLink link, String reason) {
        if (link != null && !isFinalStatus(link.getStatus())) {
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
            link.setLastError(limit(reason, 512));
        }
    }

    private boolean isTochkaRefundStatus(PaymentLinkStatus status) {
        return status == PaymentLinkStatus.REFUNDED || status == PaymentLinkStatus.PARTIAL_REFUNDED;
    }

    private boolean isAllowedTochkaRefundProgress(PaymentLinkStatus current, PaymentLinkStatus incoming) {
        if (current == incoming) {
            return true;
        }
        if (incoming == PaymentLinkStatus.REFUNDED) {
            return current == PaymentLinkStatus.PARTIAL_REFUNDED
                    || CONFIRMED_LIKE_BANK_STATUSES.contains(current)
                    || current == PaymentLinkStatus.NEEDS_RECONCILIATION;
        }
        return incoming == PaymentLinkStatus.PARTIAL_REFUNDED
                && (CONFIRMED_LIKE_BANK_STATUSES.contains(current)
                    || current == PaymentLinkStatus.NEEDS_RECONCILIATION);
    }

    private boolean shouldIgnoreStaleTochkaStatus(PaymentLink link, PaymentLinkStatus incoming) {
        PaymentLinkStatus current = link == null ? null : link.getStatus();
        if (current == PaymentLinkStatus.REFUNDED) {
            return incoming != PaymentLinkStatus.REFUNDED;
        }
        if (current == PaymentLinkStatus.PARTIAL_REFUNDED) {
            return incoming != PaymentLinkStatus.PARTIAL_REFUNDED
                    && incoming != PaymentLinkStatus.REFUNDED;
        }
        if (CONFIRMED_LIKE_BANK_STATUSES.contains(current)) {
            return incoming != PaymentLinkStatus.CONFIRMED && !isTochkaRefundStatus(incoming);
        }
        if (current == PaymentLinkStatus.EXPIRED) {
            // Preserve the existing late-confirmation semantics: an exact APPROVED
            // observation can still identify money received after local expiry.
            return incoming != PaymentLinkStatus.CONFIRMED;
        }
        return false;
    }

    private void applyObservedTbankStateIfCurrent(
            PaymentLink link,
            BankStateObservation observation,
            Long lockedOrderId
    ) {
        if (link == null
                || observation == null
                || !sameObservedLink(link, observation)
                || lockedOrderId == null
                || !lockedOrderId.equals(observation.orderId())
                || link.getOrder() == null
                || !lockedOrderId.equals(link.getOrder().getId())
                || link.getAmountKopecks() != observation.amountKopecks()
                || !normalize(link.getTbankOrderId()).equals(observation.tbankOrderId())
                || !normalize(link.getTbankPaymentId()).equals(observation.paymentId())) {
            return;
        }

        String incomingStatus = normalize(observation.state().status()).toUpperCase();
        boolean unchangedSnapshot = link.getStatus() == observation.status();
        boolean monotonicRefundProgress = isRefundOrReversalBankStatus(incomingStatus)
                && !shouldIgnoreStaleBankStatus(link, incomingStatus);
        boolean delayedCancelResolution = "CANCELED".equals(incomingStatus)
                && link.getBankCancelOriginStatus() != null;
        if (!unchangedSnapshot && !monotonicRefundProgress && !delayedCancelResolution) {
            return;
        }

        PaymentProfile profile = resolvePaymentProfile(link);
        TbankPaymentProfile runtimeProfile = runtimeProfileForLink(profile, link);
        if (!normalize(runtimeProfile.terminalKey()).equals(observation.terminalKey())) {
            log.warn(
                    "T-Bank GetState observation ignored after payment profile changed: linkId={}",
                    link.getId()
            );
            return;
        }
        if (!isStateConsistent(link, observation.state(), runtimeProfile)) {
            paymentLinkRepository.save(link);
            return;
        }

        TbankGetStateResponse state = observation.state();
        link.setTbankTerminalKey(runtimeProfile.terminalKey());
        if (!normalize(state.paymentId()).isBlank()) {
            link.setTbankPaymentId(state.paymentId());
        }
        if (normalize(link.getTbankOrderId()).isBlank() && !normalize(state.orderId()).isBlank()) {
            link.setTbankOrderId(state.orderId());
        }
        applyPaymentProfile(link, profile);
        if (holdActiveCancelQuarantine(link, incomingStatus)) {
            paymentLinkRepository.save(link);
            return;
        }
        if (applyCancelRecoveryObservationIfNeeded(link, incomingStatus)) {
            paymentLinkRepository.save(link);
            return;
        }
        // As with Tochka, a financial transition exception must leave this
        // transaction instead of being swallowed after a nested rollback-only.
        applyBankStatus(
                link,
                incomingStatus,
                state.success(),
                normalize(state.errorCode())
        );
        clearResolvedCancelReservation(link, incomingStatus);
        paymentLinkRepository.save(link);
    }

    private boolean sameObservedLink(PaymentLink link, ProviderStateObservation observation) {
        if (link.getId() != null && observation.linkId() != null) {
            return link.getId().equals(observation.linkId());
        }
        return normalize(link.getToken()).equals(observation.token());
    }

    private Long lockObservedOrderFirst(ProviderStateObservation observation) {
        if (observation == null || observation.orderId() == null) {
            return null;
        }
        return orderRepository.findByIdForCounterUpdate(observation.orderId())
                .map(Order::getId)
                .orElse(null);
    }

    private boolean hasOrderBinding(PaymentLink link, Long orderId) {
        return link != null
                && orderId != null
                && link.getOrder() != null
                && orderId.equals(link.getOrder().getId());
    }

    private boolean matchesWebhookBinding(PaymentLink link, Map<String, String> payload) {
        String orderId = normalize(payload.get("OrderId"));
        if (!orderId.isBlank() && !orderId.equals(normalize(link.getTbankOrderId()))) {
            return false;
        }
        String paymentId = normalize(payload.get("PaymentId"));
        String currentPaymentId = normalize(link.getTbankPaymentId());
        return paymentId.isBlank() || currentPaymentId.isBlank() || paymentId.equals(currentPaymentId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<PublicSbpBankResponse> publicSbpBanks(String token, String deviceType, String os) {
        SbpBankListRequest request = transactionExecutor.readOnly(() -> {
            PaymentLink link = resolveReplacementPublicLink(findPublicLink(token), LocalDateTime.now(), false);
            validatePayable(link);
            validateTbankPayment(link);

            PaymentProfile profile = resolvePaymentProfile(link);
            if (paymentProfileService.isTochkaProvider(profile)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Выбор банка СБП не используется для платежной страницы Точки"
                );
            }
            return new SbpBankListRequest(
                    runtimeProfileForLink(profile, link),
                    new TbankGetQrBankListCommand(
                            "qr",
                            cleanDeviceType(deviceType),
                            limit(os, 255)
                    )
            );
        });
        TbankGetQrBankListResponse response = tbankClient.getQrBankList(
                request.runtimeProfile(),
                request.command()
        );

        return response.safeBanks().stream()
                .map(this::toPublicSbpBankResponse)
                .filter(bank -> !bank.bankId().isBlank() && !bank.name().isBlank())
                .sorted(Comparator
                        .comparingInt((PublicSbpBankResponse bank) -> featuredBankRank(bank.name()))
                        .thenComparing(bank -> bank.order() == null ? Integer.MAX_VALUE : bank.order())
                        .thenComparing(PublicSbpBankResponse::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional
    public AdminPaymentLinksPageResponse adminLinks(
            int page,
            int size,
            String statusFilter,
            String search,
            LocalDate from,
            LocalDate to,
            String source
    ) {
        boolean excludePrivilegedTargets = contractorPaymentTargetAccessPolicy.excludePrivilegedTargets();
        if (!excludePrivilegedTargets) {
            expireStaleManualLinks(LocalDateTime.now());
        }

        int resolvedPage = Math.max(0, page);
        int resolvedSize = Math.max(10, Math.min(size, 100));
        String resolvedFilter = normalizeStatusFilter(statusFilter);
        String resolvedSearch = normalize(search);
        String resolvedSource = normalizeSource(source);
        String searchText = resolvedSearch.isBlank() ? null : "%" + resolvedSearch.toLowerCase(Locale.ROOT) + "%";
        Long searchId = parseLongOrNull(resolvedSearch);
        LocalDateTime fromAt = from == null ? null : from.atStartOfDay();
        LocalDateTime toAt = to == null ? null : to.plusDays(1).atStartOfDay();
        if ("ARCHIVE".equals(resolvedSource)) {
            return paymentLinkArchiveService.archivedLinks(
                    resolvedPage,
                    resolvedSize,
                    resolvedFilter,
                    resolvedSearch,
                    searchId,
                    from,
                    to,
                    excludePrivilegedTargets
            );
        }

        Page<PaymentLink> links = paymentLinkRepository.findAdminPage(
                resolvedFilter,
                searchText,
                searchId,
                fromAt,
                toAt,
                REUSABLE_STATUSES,
                PAID_STATUSES,
                REFUNDED_STATUSES,
                FAILED_STATUSES,
                MANUAL_METHODS,
                excludePrivilegedTargets,
                PageRequest.of(resolvedPage, resolvedSize)
        );
        PaymentLinkAdminSummary summary = paymentLinkRepository.summarizeAdminPage(
                resolvedFilter,
                searchText,
                searchId,
                fromAt,
                toAt,
                REUSABLE_STATUSES,
                PAID_STATUSES,
                REFUNDED_STATUSES,
                FAILED_STATUSES,
                MANUAL_METHODS,
                MANUAL_PENDING_STATUSES,
                REFUNDABLE_STATUSES,
                REJECTED_STATUSES,
                PaymentReceiptStatus.PENDING,
                LocalDateTime.now().minusHours(24),
                excludePrivilegedTargets
        );

        return new AdminPaymentLinksPageResponse(
                links.stream().map(this::toAdminResponse).toList(),
                links.getNumber(),
                links.getSize(),
                links.getTotalElements(),
                links.getTotalPages(),
                resolvedSource,
                toSummaryResponse(summary)
        );
    }

    @Transactional
    public PaymentLinkArchiveRunResponse archiveClosedLinks(boolean dryRun, Integer batchSize) {
        contractorPaymentTargetAccessPolicy.requireCanManageAllPaymentLinks();
        return paymentLinkArchiveService.run(dryRun, batchSize);
    }

    private String normalizeStatusFilter(String statusFilter) {
        String value = normalize(statusFilter).toLowerCase(Locale.ROOT);
        return switch (value) {
            case "active", "paid", "refunded", "failed", "created", "manual" -> value;
            default -> "all";
        };
    }

    private String normalizeSource(String source) {
        String value = normalize(source).toUpperCase(Locale.ROOT);
        return "ARCHIVE".equals(value) ? "ARCHIVE" : "LIVE";
    }

    private Long parseLongOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private AdminPaymentLinkSummaryResponse toSummaryResponse(PaymentLinkAdminSummary summary) {
        PaymentLinkAdminSummary safe = summary == null
                ? new PaymentLinkAdminSummary(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
                : summary;
        return new AdminPaymentLinkSummaryResponse(
                safe.safeTotalElements(),
                amountRubles(safe.safeTotalAmountKopecks()),
                safe.safeTotalAmountKopecks(),
                safe.safePaid(),
                safe.safeManualPending(),
                safe.safeConfirmed(),
                safe.safeNotificationsSent(),
                safe.safeNotificationErrors(),
                safe.safeRefundable(),
                safe.safeRefunded(),
                safe.safeRejected(),
                safe.safeReceiptPending(),
                safe.safeReceiptOverdue()
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse cancel(Long linkId) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        CancelReservation reservation = transactionExecutor.requiredNoRollback(() ->
                reserveCancelLocked(linkId, orderId)
        );

        if (reservation.tochkaProfile() != null) {
            try {
                RefundResponse response = tochkaClient.refund(
                        reservation.tochkaProfile(),
                        new TochkaRefundCommand(reservation.paymentId(), reservation.amountKopecks())
                );
                return transactionExecutor.requiredNoRollback(() ->
                        applyTochkaRefundAccepted(reservation, response)
                );
            } catch (RuntimeException failure) {
                recordTochkaRefundFailure(reservation, failure);
                log.warn(
                        "Tochka refund request failed: linkId={}, orderId={}, operationId={}, status={}, reason={}",
                        reservation.linkId(),
                        reservation.orderId(),
                        maskPaymentId(reservation.paymentId()),
                        failure instanceof ResponseStatusException statusException
                                ? statusException.getStatusCode()
                                : HttpStatus.BAD_GATEWAY,
                        tochkaProviderFailureReason(failure)
                );
                throw failure;
            }
        }

        PaymentLinkStatus incoming;
        try {
            TbankCancelResponse response = tbankClient.cancel(
                    reservation.runtimeProfile(),
                    new TbankCancelCommand(reservation.paymentId(), reservation.amountKopecks())
            );
            validateCancelResponse(reservation, response);
            incoming = statusAfterCancel(response.status());
        } catch (RuntimeException failure) {
            recordAmbiguousCancelFailure(reservation, failure);
            log.warn(
                    "T-Bank Cancel outcome is ambiguous: linkId={}, orderId={}, paymentId={}, status={}, reason={}",
                    reservation.linkId(),
                    reservation.orderId(),
                    maskPaymentId(reservation.paymentId()),
                    failure instanceof ResponseStatusException statusException
                            ? statusException.getStatusCode()
                            : HttpStatus.BAD_GATEWAY,
                    providerFailureReason(failure)
            );
            throw failure;
        }
        PaymentLinkStatus observedStatus = incoming;
        return transactionExecutor.requiredNoRollback(() ->
                applyCancelObservation(reservation, observedStatus)
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ManualCardPaymentContextResponse manualCardPaymentContextForOrder(
            Long orderId,
            Authentication authentication
    ) {
        OrderManualCardRoute route = selectManualCardPaymentRouteForOrder(orderId, authentication);
        return transactionExecutor.required(() -> {
            Order order = orderRepository.findByIdForCounterUpdate(orderId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
            managerAccessService.requireOrderAccess(orderId, authentication);
            ensureOrderNotCoveredByActiveCommonInvoice(orderId);
            PaymentLink link = paymentLinkRepository.findByIdForUpdate(route.linkId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Платежная ссылка не найдена"
                    ));
            if (!hasOrderBinding(link, orderId) || link.getAmountKopecks() != route.amountKopecks()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Платёжный источник заказа изменился");
            }
            return manualCardPaymentContextForRoute(order, link);
        });
    }

    /**
     * Safely settles an order that was paid by a direct transfer while its
     * T-Bank payment page was still open. The provider state is read first. A
     * NEW payment session is canceled through T-Bank and the order is credited
     * only after an explicit CANCELED response. Any paid, authorized,
     * inconsistent or unknown provider state fails closed.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse confirmPaidByManualCardTransferForOrder(
            Long orderId,
            boolean recipientStatementChecked,
            boolean paymentReceived,
            Long receivedAmountKopecks,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication
    ) {
        OrderManualCardRoute route = selectManualCardPaymentRouteForOrder(orderId, authentication);
        return confirmPaidByManualCardTransfer(
                route.linkId(),
                recipientStatementChecked,
                paymentReceived,
                receivedAmountKopecks,
                note,
                receiptUrl,
                null,
                null,
                null,
                actor,
                authentication
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse reportPaidByManualCardTransferForOrder(
            Long orderId,
            String reason,
            String actor,
            Authentication authentication
    ) {
        return reportPaidByManualCardTransferForOrder(
                orderId, reason, null, null, null, null, actor, authentication
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse reportPaidByManualCardTransferForOrder(
            Long orderId,
            String reason,
            String receiptUrl,
            ContractorRecipientType recipientType,
            Long recipientProfileId,
            String recipientKey,
            String actor,
            Authentication authentication
    ) {
        String cleanReason = normalize(reason);
        if (cleanReason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите причину ручной оплаты");
        }
        if (cleanReason.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Причина не должна превышать 500 символов");
        }
        String cleanReceiptUrl = validatedReceiptUrl(receiptUrl);
        if (cleanReceiptUrl.length() > 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ссылка на чек не должна превышать 1024 символа");
        }
        OrderManualCardRoute route = selectManualCardPaymentRouteForOrder(orderId, authentication);
        return confirmPaidByManualCardTransferInternal(
                route.linkId(),
                route.amountKopecks(),
                "Причина менеджера: " + cleanReason,
                cleanReceiptUrl,
                actor,
                authentication,
                new ManualCardPaymentContext(ManualCardPaymentMode.MANAGER_REPORTED, cleanReason),
                recipientType,
                recipientProfileId,
                recipientKey
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ManagerManualCardPaymentResultResponse submitManagerManualCardPaymentForOrder(
            Long orderId,
            String reason,
            String receiptUrl,
            ContractorRecipientType recipientType,
            Long recipientProfileId,
            String recipientKey,
            String actor,
            Authentication authentication
    ) {
        String cleanReason = normalize(reason);
        if (cleanReason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите причину ручной оплаты");
        }
        if (cleanReason.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Причина не должна превышать 500 символов");
        }
        String cleanReceiptUrl = validatedReceiptUrl(receiptUrl);
        if (cleanReceiptUrl.length() > 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ссылка на чек не должна превышать 1024 символа");
        }
        String cleanActor = normalize(actor);
        OrderManualCardRoute route = selectManualCardPaymentRouteForOrder(orderId, authentication);
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(route.linkId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Платежная ссылка не найдена"
                ));
        if (!isCompletedManualCardPayment(snapshot)
                && recipientType == ContractorRecipientType.OWNER) {
            return requestOwnerManualCardPaymentApproval(
                    orderId,
                    route,
                    cleanReason,
                    cleanReceiptUrl,
                    recipientType,
                    recipientProfileId,
                    recipientKey,
                    cleanActor,
                    authentication
            );
        }
        AdminPaymentLinkResponse completed = confirmPaidByManualCardTransferInternal(
                route.linkId(),
                route.amountKopecks(),
                "Причина менеджера: " + cleanReason,
                cleanReceiptUrl,
                cleanActor,
                authentication,
                new ManualCardPaymentContext(ManualCardPaymentMode.MANAGER_REPORTED, cleanReason),
                recipientType,
                recipientProfileId,
                recipientKey
        );
        return ManagerManualCardPaymentResultResponse.completed(orderId, completed.id());
    }

    private ManagerManualCardPaymentResultResponse requestOwnerManualCardPaymentApproval(
            Long orderId,
            OrderManualCardRoute route,
            String reason,
            String receiptUrl,
            ContractorRecipientType recipientType,
            Long recipientProfileId,
            String recipientKey,
            String actor,
            Authentication authentication
    ) {
        return transactionExecutor.required(() -> {
            Order order = orderRepository.findByIdForCounterUpdate(orderId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
            managerAccessService.requireOrderAccess(orderId, authentication);
            ensureOrderNotCoveredByActiveCommonInvoice(orderId);
            PaymentLink link = paymentLinkRepository.findByIdForUpdate(route.linkId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Платежная ссылка не найдена"
                    ));
            if (!hasOrderBinding(link, orderId)
                    || link.getAmountKopecks() != route.amountKopecks()
                    || !isOwnerApprovalEligibleRoute(link)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Маршрут оплаты изменился. Запрос владельцу не отправлен."
                );
            }
            requireManualCardPaymentLocalEligibility(order, link, orderId);
            if (actor.isBlank() || actor.length() > 150) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный исполнитель операции");
            }
            freezeActualRecipientIntentIfRequired(
                    order,
                    link,
                    recipientType,
                    recipientProfileId,
                    recipientKey,
                    reason,
                    receiptUrl,
                    actor
            );
            if (link.getManualActualRecipientType() != ContractorRecipientType.OWNER
                    || link.getManualActualRecipientProfileId() != null
                    || link.getManualActualCashDestinationKind() != ContractorCashDestinationKind.OWNER) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Для подтверждения владельца должен быть выбран именно владелец"
                );
            }

            String callbackToken = newOwnerApprovalToken();
            OwnerManualCardPaymentApproval approval = ownerManualCardPaymentApprovalRepository
                    .findByPaymentLinkIdForUpdate(link.getId())
                    .orElseGet(OwnerManualCardPaymentApproval::new);
            approval.setPaymentLinkId(link.getId());
            approval.setOrderId(orderId);
            approval.setAmountKopecks(link.getAmountKopecks());
            approval.setRecipientKey(normalize(recipientKey));
            approval.setRecipientType(ContractorRecipientType.OWNER);
            approval.setRecipientProfileId(null);
            approval.setReason(reason);
            approval.setReceiptUrl(receiptUrl);
            approval.setRequestedBy(actor);
            approval.setCallbackTokenHash(ownerApprovalTokenHash(callbackToken));
            approval.setStatus(OwnerManualCardPaymentApprovalStatus.PENDING);
            approval.setRequestedAt(LocalDateTime.now());
            approval.setAttemptCount(0);
            approval.setLastAttemptAt(null);
            approval.setLastError(null);
            approval.setApprovedByUserId(null);
            approval.setApprovedBy(null);
            approval.setApprovedAt(null);
            approval = ownerManualCardPaymentApprovalRepository.saveAndFlush(approval);
            paymentLinkRepository.save(link);

            Company company = order.getCompany();
            Manager companyManager = company == null ? null : company.getManager();
            manualCardPaymentReviewNotificationService.notifyOwnerApprovalAfterCommit(
                    new ManualCardPaymentReviewNotificationService.OwnerApprovalRequest(
                            approval.getId(),
                            callbackToken,
                            link.getId(),
                            orderId,
                            company == null ? null : company.getTitle(),
                            link.getAmountKopecks(),
                            actor,
                            reason,
                            link.getStatus() == null ? null : link.getStatus().name(),
                            companyManager == null ? null : companyManager.getId(),
                            companyManager == null ? null : companyManager.getAuditTelegramGroupChatId()
                    )
            );
            return ManagerManualCardPaymentResultResponse.ownerApprovalPending(orderId, link.getId());
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public OwnerManualCardPaymentApprovalOutcome approveOwnerManualCardPayment(
            Long approvalId,
            String callbackToken,
            Long callbackChatId,
            User approver,
            Authentication authentication
    ) {
        requireOwnerManualCardPaymentApprover(approver, authentication);
        OwnerManualCardPaymentApprovalCommand command = transactionExecutor.required(() ->
                prepareOwnerManualCardPaymentApproval(
                        approvalId,
                        callbackToken,
                        callbackChatId,
                        authentication
                ));
        if (command.alreadyCompleted()) {
            return command.outcome(true);
        }
        try {
            confirmPaidByManualCardTransferInternal(
                    command.paymentLinkId(),
                    command.amountKopecks(),
                    "Причина менеджера: " + command.reason(),
                    command.receiptUrl(),
                    command.requestedBy(),
                    authentication,
                    new ManualCardPaymentContext(ManualCardPaymentMode.MANAGER_REPORTED, command.reason()),
                    command.recipientType(),
                    command.recipientProfileId(),
                    command.recipientKey(),
                    true
            );
        } catch (RuntimeException exception) {
            transactionExecutor.requiredNoRollback(() -> {
                recordOwnerApprovalFailure(approvalId, callbackToken, exception);
                return null;
            });
            throw exception;
        }
        transactionExecutor.required(() -> {
            OwnerManualCardPaymentApproval approval = requireOwnerApproval(approvalId, callbackToken);
            if (approval.getStatus() != OwnerManualCardPaymentApprovalStatus.CONFIRMED) {
                approval.setStatus(OwnerManualCardPaymentApprovalStatus.CONFIRMED);
                approval.setApprovedByUserId(approver == null ? null : approver.getId());
                approval.setApprovedBy(approver == null ? null : limit(normalize(approver.getUsername()), 150));
                approval.setApprovedAt(LocalDateTime.now());
                approval.setLastError(null);
                ownerManualCardPaymentApprovalRepository.save(approval);
            }
            return null;
        });
        return command.outcome(false);
    }

    private void requireOwnerManualCardPaymentApprover(User approver, Authentication authentication) {
        boolean privileged = approver != null
                && approver.getId() != null
                && approver.isActive()
                && approver.getRoles() != null
                && approver.getRoles().stream()
                        .map(Role::getName)
                        .filter(Objects::nonNull)
                        .map(value -> value.trim().toUpperCase(Locale.ROOT))
                        .anyMatch(value -> "ROLE_OWNER".equals(value) || "ROLE_ADMIN".equals(value));
        boolean sameAuthenticatedUser = authentication != null
                && !normalize(authentication.getName()).isBlank()
                && normalize(authentication.getName()).equalsIgnoreCase(normalize(
                        approver == null ? null : approver.getUsername()
                ));
        if (!privileged || !sameAuthenticatedUser) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Подтвердить поступление может только активный владелец или администратор"
            );
        }
    }

    private OwnerManualCardPaymentApprovalCommand prepareOwnerManualCardPaymentApproval(
            Long approvalId,
            String callbackToken,
            Long callbackChatId,
            Authentication authentication
    ) {
        OwnerManualCardPaymentApproval approval = requireOwnerApproval(approvalId, callbackToken);
        Order order = orderRepository.findByIdForCounterUpdate(approval.getOrderId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Заказ запроса больше не существует. Оплата не зачислена."
                ));
        requireOwnerApprovalManagerGroup(order, callbackChatId);
        managerAccessService.requireOrderAccess(approval.getOrderId(), authentication);
        if (approval.getStatus() == OwnerManualCardPaymentApprovalStatus.CONFIRMED) {
            return OwnerManualCardPaymentApprovalCommand.from(approval, true);
        }
        if (approval.getStatus() == OwnerManualCardPaymentApprovalStatus.SUPERSEDED) {
            throw new ResponseStatusException(HttpStatus.GONE,
                    "Запрос закрыт: заказ уже оплачен по другому счёту. Повторное зачисление не требуется");
        }
        if (approval.getStatus() != OwnerManualCardPaymentApprovalStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Запрос уже не действует");
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(approval.getPaymentLinkId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "T-Bank-ссылка больше не существует. Оплата не зачислена."
                ));
        if (!hasOrderBinding(link, approval.getOrderId())
                || link.getAmountKopecks() != approval.getAmountKopecks()
                || !isOwnerApprovalEligibleRoute(link)
                || link.getManualActualRecipientFrozenAt() == null
                || link.getManualActualRecipientType() != ContractorRecipientType.OWNER
                || link.getManualActualRecipientProfileId() != null
                || link.getManualActualCashDestinationKind() != ContractorCashDestinationKind.OWNER) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Счёт или получатель изменился после запроса. Оплата не зачислена."
            );
        }
        approval.setAttemptCount(approval.getAttemptCount() + 1);
        approval.setLastAttemptAt(LocalDateTime.now());
        approval.setLastError(null);
        ownerManualCardPaymentApprovalRepository.save(approval);
        return OwnerManualCardPaymentApprovalCommand.from(approval, false);
    }

    private void requireOwnerApprovalManagerGroup(Order order, Long callbackChatId) {
        Company company = order == null ? null : order.getCompany();
        Manager manager = company == null ? null : company.getManager();
        Long expectedChatId = manager == null ? null : manager.getAuditTelegramGroupChatId();
        if (callbackChatId == null
                || callbackChatId >= 0
                || expectedChatId == null
                || expectedChatId >= 0
                || !expectedChatId.equals(callbackChatId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Подтверждение доступно только в чате назначенного компании менеджера"
            );
        }
    }

    private OwnerManualCardPaymentApproval requireOwnerApproval(Long approvalId, String callbackToken) {
        OwnerManualCardPaymentApproval approval = ownerManualCardPaymentApprovalRepository
                .findByIdForUpdate(approvalId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Запрос подтверждения не найден"));
        byte[] expected = approval.getCallbackTokenHash() == null
                ? new byte[0]
                : approval.getCallbackTokenHash().getBytes(StandardCharsets.US_ASCII);
        byte[] actual = ownerApprovalTokenHash(normalize(callbackToken)).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Запрос подтверждения недействителен");
        }
        return approval;
    }

    private void recordOwnerApprovalFailure(Long approvalId, String callbackToken, RuntimeException exception) {
        try {
            OwnerManualCardPaymentApproval approval = requireOwnerApproval(approvalId, callbackToken);
            if (approval.getStatus() == OwnerManualCardPaymentApprovalStatus.PENDING) {
                String message = exception instanceof ResponseStatusException response
                        ? response.getReason()
                        : exception.getMessage();
                approval.setLastError(limit(normalize(message), 512));
                ownerManualCardPaymentApprovalRepository.save(approval);
            }
        } catch (RuntimeException auditFailure) {
            log.warn("Не удалось записать ошибку подтверждения владельца approvalId={}", approvalId, auditFailure);
        }
    }

    private String newOwnerApprovalToken() {
        byte[] token = new byte[18];
        secureRandom.nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    private String ownerApprovalTokenHash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalize(token).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 недоступен", impossible);
        }
    }

    public record OwnerManualCardPaymentApprovalOutcome(
            Long approvalId,
            Long orderId,
            Long paymentLinkId,
            long amountKopecks,
            boolean alreadyCompleted
    ) {
    }

    private record OwnerManualCardPaymentApprovalCommand(
            Long approvalId,
            Long orderId,
            Long paymentLinkId,
            long amountKopecks,
            String recipientKey,
            ContractorRecipientType recipientType,
            Long recipientProfileId,
            String reason,
            String receiptUrl,
            String requestedBy,
            boolean alreadyCompleted
    ) {
        private static OwnerManualCardPaymentApprovalCommand from(
                OwnerManualCardPaymentApproval approval,
                boolean alreadyCompleted
        ) {
            return new OwnerManualCardPaymentApprovalCommand(
                    approval.getId(),
                    approval.getOrderId(),
                    approval.getPaymentLinkId(),
                    approval.getAmountKopecks(),
                    approval.getRecipientKey(),
                    approval.getRecipientType(),
                    approval.getRecipientProfileId(),
                    approval.getReason(),
                    approval.getReceiptUrl(),
                    approval.getRequestedBy(),
                    alreadyCompleted
            );
        }

        private OwnerManualCardPaymentApprovalOutcome outcome(boolean replay) {
            return new OwnerManualCardPaymentApprovalOutcome(
                    approvalId,
                    orderId,
                    paymentLinkId,
                    amountKopecks,
                    replay
            );
        }
    }

    private ManualCardPaymentContextResponse manualCardPaymentContextForRoute(Order order, PaymentLink link) {
        if (isPaperInvoice(link)) {
            ManualCardPaymentRecipientResponse recipient = new ManualCardPaymentRecipientResponse(
                    ContractorRecipientType.OWNER,
                    null,
                    null,
                    "Владелец — оплата по бумажному счёту",
                    link == null ? 0L : link.getAmountKopecks(),
                    0L,
                    true
            );
            return new ManualCardPaymentContextResponse(
                    order == null ? null : order.getId(),
                    link == null ? 0L : link.getAmountKopecks(),
                    recipient,
                    List.of(recipient),
                    "Оплата будет учтена владельцу как поступление по бумажному счёту. Резервы сотрудников не изменятся.",
                    true,
                    recipient,
                    "Оплата по бумажному счёту",
                    null,
                    "TASK_RECIPIENT_V1",
                    "OWNER_PAPER_INVOICE:" + (link == null ? "" : link.getId())
            );
        }
        if (isHistoricalPreCutoverManualCardRoute(link)) {
            ManualCardPaymentRecipientResponse recipient = historicalPreCutoverManualCardRecipient(link);
            return new ManualCardPaymentContextResponse(
                    order == null ? null : order.getId(),
                    link == null ? 0L : link.getAmountKopecks(),
                    recipient,
                    List.of(recipient),
                    "Старая оплата до запуска новой системы будет закрыта без нового учёта выплат.",
                    false,
                    null,
                    null,
                    null,
                    "TASK_RECIPIENT_V1",
                    HISTORICAL_PRE_CUTOVER_MANUAL_CARD_RECIPIENT_KEY + ":" + (link == null ? "" : link.getId())
            );
        }
        return actualPaymentAttributionService.manualCardPaymentContext(order, link);
    }

    private ManualCardPaymentRecipientResponse historicalPreCutoverManualCardRecipient(PaymentLink link) {
        long amountKopecks = link == null ? 0L : link.getAmountKopecks();
        String bankRecipient = link == null ? "" : normalize(link.getManualRecipientName());
        String displayName = bankRecipient.isBlank()
                ? "Историческая оплата до запуска"
                : bankRecipient;
        return new ManualCardPaymentRecipientResponse(
                null,
                null,
                null,
                displayName,
                amountKopecks,
                0L,
                true,
                HISTORICAL_PRE_CUTOVER_MANUAL_CARD_RECIPIENT_KEY,
                null,
                null,
                null,
                null,
                null,
                "Без нового учёта выплат",
                "Заказ будет отмечен оплаченным; новые выплаты, лимиты и резервы сотрудников не изменятся. "
                        + "Если клиенту были выданы реквизиты платёжного задания, используйте маршрут задания — он будет засчитан отдельно."
        );
    }

    private boolean isHistoricalPreCutoverManualCardRecipientKey(String recipientKey) {
        return HISTORICAL_PRE_CUTOVER_MANUAL_CARD_RECIPIENT_KEY.equals(normalize(recipientKey));
    }

    private boolean isHistoricalPreCutoverManualCardSettlement(PaymentLink link, String recipientKey) {
        return isHistoricalPreCutoverManualCardRecipientKey(recipientKey)
                && isHistoricalPreCutoverManualCardRoute(link);
    }

    private void requireHistoricalPreCutoverManualCardSelectionIfNeeded(PaymentLink link, String recipientKey) {
        boolean historicalRoute = isHistoricalPreCutoverManualCardRoute(link);
        boolean historicalSelection = isHistoricalPreCutoverManualCardRecipientKey(recipientKey);
        if (!historicalRoute && !historicalSelection) {
            return;
        }
        if (historicalRoute && historicalSelection) {
            return;
        }
        if (historicalSelection) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Историческое подтверждение доступно только для ссылок, созданных до запуска новой системы."
            );
        }
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Эта ссылка создана до запуска новой системы. Выберите историческую оплату до запуска; "
                        + "новый учёт выплат для неё не применяется."
        );
    }

    private boolean isHistoricalPreCutoverManualCardRoute(PaymentLink link) {
        if (link == null
                || link.getCreatedAt() == null
                || link.getManualActualRecipientFrozenAt() != null
                || (!isSafeHistoricalBankRoute(link)
                    && !isRecoverableExpiredManualRoute(link)
                    && !isCompletedHistoricalDirectManualRoute(link))) {
            return false;
        }
        Optional<LocalDateTime> activatedAt = safeCompletionAccountingActivatedAt();
        if (activatedAt.isPresent()) {
            return link.getCreatedAt().isBefore(activatedAt.get());
        }
        Optional<LocalDate> startDate = safeCompletionAttributionStartDate();
        return startDate.isPresent() && link.getCreatedAt().toLocalDate().isBefore(startDate.get());
    }

    private boolean isCompletedHistoricalDirectManualRoute(PaymentLink link) {
        return link != null
                && isManualPayment(link)
                && link.getStatus() == PaymentLinkStatus.CONFIRMED
                && link.getManualActualRecipientFrozenAt() == null
                && link.getManualConfirmedAt() != null
                && link.getConfirmedAmountKopecks() != null
                && link.getConfirmedAmountKopecks() == link.getAmountKopecks();
    }

    private Optional<LocalDateTime> safeCompletionAccountingActivatedAt() {
        try {
            Optional<LocalDateTime> value = contractorPaymentRuntimeSwitch.completionAccountingActivatedAt();
            return value == null ? Optional.empty() : value;
        } catch (RuntimeException exception) {
            log.warn(
                    "Не удалось прочитать точное время запуска новой системы оплат: failure={}",
                    exception.getClass().getSimpleName()
            );
            return Optional.empty();
        }
    }

    private Optional<LocalDate> safeCompletionAttributionStartDate() {
        try {
            Optional<LocalDate> value = contractorPaymentRuntimeSwitch.completionAttributionStartDate();
            return value == null ? Optional.empty() : value;
        } catch (RuntimeException exception) {
            log.warn(
                    "Не удалось прочитать дату запуска новой системы оплат: failure={}",
                    exception.getClass().getSimpleName()
            );
            return Optional.empty();
        }
    }

    private OrderManualCardRoute selectManualCardPaymentRouteForOrder(
            Long orderId,
            Authentication authentication
    ) {
        reconcileLegacyTerminalBankRoutesForManualCardPayment(orderId, authentication);
        return transactionExecutor.required(() -> {
            if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден");
            }
            managerAccessService.requireOrderAccess(orderId, authentication);
            List<PaymentLink> orderLinks = paymentLinkRepository.findByOrderIdForUpdate(orderId);
            PaymentLink selected = selectManualCardPaymentRoute(orderLinks);
            if (!isCompletedManualCardPayment(selected)) {
                ensureOrderNotCoveredByActiveCommonInvoice(orderId);
                boolean competingPayment = orderLinks.stream()
                        .filter(candidate -> !sameLinkId(selected, candidate))
                        .anyMatch(this::isCompetingManualCardPaymentRoute);
                if (competingPayment) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "У заказа найден другой активный или подтвержденный способ оплаты. "
                                    + "Оплата переводом не зачислена; нужна ручная сверка."
                    );
                }
            }
            return new OrderManualCardRoute(selected.getId(), selected.getAmountKopecks());
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse confirmPaidByManualCardTransfer(
            Long linkId,
            boolean recipientStatementChecked,
            boolean paymentReceived,
            Long receivedAmountKopecks,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication
    ) {
        return confirmPaidByManualCardTransfer(
                linkId, recipientStatementChecked, paymentReceived, receivedAmountKopecks,
                note, receiptUrl, null, null, null, actor, authentication
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse confirmPaidByManualCardTransfer(
            Long linkId,
            boolean recipientStatementChecked,
            boolean paymentReceived,
            Long receivedAmountKopecks,
            String note,
            String receiptUrl,
            ContractorRecipientType recipientType,
            Long recipientProfileId,
            String recipientKey,
            String actor,
            Authentication authentication
    ) {
        String cleanNote = normalize(note);
        String cleanReceiptUrl = validatedReceiptUrl(receiptUrl);
        String cleanActor = normalize(actor);
        if (cleanNote.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Заметка не должна превышать 500 символов");
        }
        if (cleanReceiptUrl.length() > 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ссылка на чек не должна превышать 1024 символа");
        }
        if (!recipientStatementChecked
                || !paymentReceived
                || receivedAmountKopecks == null
                || receivedAmountKopecks <= 0
                || cleanNote.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Подтвердите проверку выписки получателя, поступление перевода, точную сумму и укажите обязательную заметку"
            );
        }

        return confirmPaidByManualCardTransferInternal(
                linkId,
                receivedAmountKopecks,
                cleanNote,
                cleanReceiptUrl,
                cleanActor,
                authentication,
                new ManualCardPaymentContext(ManualCardPaymentMode.OWNER_VERIFIED, cleanNote),
                recipientType,
                recipientProfileId,
                recipientKey
        );
    }

    private AdminPaymentLinkResponse confirmPaidByManualCardTransferInternal(
            Long linkId,
            Long receivedAmountKopecks,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication,
            ManualCardPaymentContext context,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey
    ) {
        return confirmPaidByManualCardTransferInternal(
                linkId,
                receivedAmountKopecks,
                note,
                receiptUrl,
                actor,
                authentication,
                context,
                requestedRecipientType,
                requestedRecipientProfileId,
                requestedRecipientKey,
                false
        );
    }

    private AdminPaymentLinkResponse confirmPaidByManualCardTransferInternal(
            Long linkId,
            Long receivedAmountKopecks,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication,
            ManualCardPaymentContext context,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey,
            boolean signedOwnerApproval
    ) {
        if (!signedOwnerApproval) {
            contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        }
        String cleanNote = normalize(note);
        String cleanReceiptUrl = validatedReceiptUrl(receiptUrl);
        String cleanActor = normalize(actor);

        PaymentLink initialSnapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        Long orderId = initialSnapshot.getOrder() == null ? null : initialSnapshot.getOrder().getId();
        if (orderId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }
        if (isActiveOrAmbiguousTochkaRouteForManualCardPayment(initialSnapshot)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Активный или неоднозначный платеж Точки нельзя автоматически закрыть для ручного перевода. "
                            + "Сначала завершите сверку платежа в Точке."
            );
        }
        reconcileLegacyTerminalBankRoutesForManualCardPayment(orderId, authentication);
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(snapshot, orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ платежной ссылки изменился во время сверки");
        }
        boolean actualRecipientAccountingRequired = snapshot.getManualActualRecipientFrozenAt() != null
                || snapshot.getManualSource() == ManualPaymentSource.MANUAL_TASK
                || transactionExecutor.required(actualPaymentAttributionService::actualRecipientAccountingEnabled);
        if (!isCompletedManualCardPayment(snapshot)
                && actualRecipientAccountingRequired
                && requestedRecipientType == null && normalize(requestedRecipientKey).isBlank()) {
            throw ManualPaymentTaskRouteErrors.actualRecipientRequired();
        }
        transactionExecutor.required(() -> {
            if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
            }
            managerAccessService.requireOrderAccess(orderId, authentication);
            return null;
        });
        if (receivedAmountKopecks != snapshot.getAmountKopecks()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Сумма перевода не равна полной сумме заказа. Оплата не зачислена; проверьте выписку и заказ."
            );
        }
        if (isDirectManualAttributionRoute(snapshot) || isRecoverableExpiredManualRoute(snapshot)) {
            return transactionExecutor.required(() -> applyDirectManualPayment(
                    linkId, orderId, receivedAmountKopecks, cleanNote, cleanReceiptUrl, cleanActor,
                    authentication, context, requestedRecipientType, requestedRecipientProfileId,
                    requestedRecipientKey));
        }
        if (isCompletedManualCardPayment(snapshot)) {
            return transactionExecutor.required(() -> {
                PaymentLink locked = paymentLinkRepository.findByIdForUpdate(linkId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
                requireCompletedManualCardPaymentReplay(
                        locked,
                        receivedAmountKopecks,
                        requestedRecipientKey,
                        requestedRecipientType,
                        requestedRecipientProfileId,
                        context.reason(),
                        cleanReceiptUrl
                );
                return toAdminResponse(locked);
            });
        }
        ensureOrderNotCoveredByActiveCommonInvoice(orderId);
        AdminPaymentLinkResponse completedDuringPreflight = preflightManualCardPaymentRecipientIntent(
                linkId,
                orderId,
                receivedAmountKopecks,
                context.reason(),
                cleanReceiptUrl,
                cleanActor.isBlank() ? "system" : cleanActor,
                requestedRecipientType,
                requestedRecipientProfileId,
                requestedRecipientKey,
                authentication
        );
        if (completedDuringPreflight != null) {
            return completedDuringPreflight;
        }

        ManualCardPaymentPlan plan;
        if (isPendingManualCardPayment(snapshot)) {
            plan = manualCardPaymentPlan(snapshot, null);
            ManualCardPaymentPlan pendingPlan = plan;
            transactionExecutor.requiredNoRollback(() -> {
                markManualCardPaymentPending(
                        pendingPlan,
                        cleanNote,
                        cleanReceiptUrl,
                        cleanActor,
                        authentication,
                        context,
                        requestedRecipientType,
                        requestedRecipientProfileId,
                        requestedRecipientKey
                );
                return null;
            });
        } else if (isUnstartedCreatedBankRoute(snapshot)) {
            plan = transactionExecutor.requiredNoRollback(() ->
                    prepareUnstartedManualCardPayment(
                            linkId,
                            orderId,
                            cleanNote,
                            cleanReceiptUrl,
                            cleanActor,
                            authentication,
                            context,
                            requestedRecipientType,
                            requestedRecipientProfileId,
                            requestedRecipientKey
                    )
            );
        } else if (isSafeHistoricalBankRoute(snapshot)) {
            plan = manualCardPaymentPlan(snapshot, null);
            ManualCardPaymentPlan verifiedPlan = plan;
            transactionExecutor.requiredNoRollback(() -> {
                markManualCardPaymentPending(
                        verifiedPlan,
                        cleanNote,
                        cleanReceiptUrl,
                        cleanActor,
                        authentication,
                        context,
                        requestedRecipientType,
                        requestedRecipientProfileId,
                        requestedRecipientKey
                );
                return null;
            });
        } else {
            BankStateObservation observation = observeTbankStateForManualCardPayment(snapshot);
            if (observation == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Не удалось получить свежий статус платежа в T-Bank. Ручная оплата не зачислена."
                );
            }
            plan = transactionExecutor.requiredNoRollback(() ->
                    prepareManualCardPayment(
                            linkId,
                            orderId,
                            observation,
                            cleanNote,
                            cleanReceiptUrl,
                            cleanActor,
                            authentication,
                            context,
                            requestedRecipientType,
                            requestedRecipientProfileId,
                            requestedRecipientKey
                    )
            );
        }
        CancelReservation reservation = plan.cancelReservation();
        if (reservation != null) {
            PaymentLinkStatus incoming;
            try {
                TbankCancelResponse response = tbankClient.cancel(
                        reservation.runtimeProfile(),
                        new TbankCancelCommand(reservation.paymentId(), reservation.amountKopecks())
                );
                validateCancelResponse(reservation, response);
                incoming = statusAfterCancel(response.status());
            } catch (RuntimeException failure) {
                recordAmbiguousCancelFailure(reservation, failure);
                throw failure;
            }
            PaymentLinkStatus observedStatus = incoming;
            transactionExecutor.requiredNoRollback(() -> {
                applyCancelObservation(reservation, observedStatus);
                if (observedStatus == PaymentLinkStatus.CANCELED) {
                    markManualCardPaymentPending(
                            plan,
                            cleanNote,
                            cleanReceiptUrl,
                            cleanActor,
                            authentication,
                            context,
                            requestedRecipientType,
                            requestedRecipientProfileId,
                            requestedRecipientKey
                    );
                }
                return null;
            });
            if (incoming != PaymentLinkStatus.CANCELED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "T-Bank не подтвердил простое закрытие неоплаченной сессии. "
                                + "Получен статус " + incoming + "; ручная оплата не зачислена, нужна сверка."
                );
            }
        }

        return transactionExecutor.required(() -> applyManualCardPayment(
                plan,
                cleanNote,
                cleanReceiptUrl,
                cleanActor,
                authentication,
                context,
                requestedRecipientType,
                requestedRecipientProfileId,
                requestedRecipientKey
        ));
    }

    private void reconcileLegacyTerminalBankRoutesForManualCardPayment(
            Long orderId,
            Authentication authentication
    ) {
        List<Long> legacyLinkIds = transactionExecutor.required(() -> {
            if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден");
            }
            managerAccessService.requireOrderAccess(orderId, authentication);
            return paymentLinkRepository.findByOrderIdForUpdate(orderId).stream()
                    .filter(this::isSelectableTerminalBankRouteForVerification)
                    .filter(link -> !isSafeHistoricalBankRoute(link))
                    .map(PaymentLink::getId)
                    .filter(Objects::nonNull)
                    .toList();
        });

        for (Long legacyLinkId : legacyLinkIds) {
            PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(legacyLinkId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Старая T-Bank ссылка изменилась до сверки. Ручная оплата не зачислена."
                    ));
            BankStateObservation observation = observeTbankStateForManualCardPayment(snapshot);
            if (observation == null || observation.state() == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Не удалось получить свежий статус старой T-Bank ссылки. Ручная оплата не зачислена."
                );
            }
            transactionExecutor.requiredNoRollback(() -> {
                applyLegacyTerminalObservationForManualCardPayment(
                        orderId,
                        legacyLinkId,
                        observation,
                        authentication
                );
                return null;
            });
        }
    }

    private void applyLegacyTerminalObservationForManualCardPayment(
            Long orderId,
            Long linkId,
            BankStateObservation observation,
            Authentication authentication
    ) {
        if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден");
        }
        managerAccessService.requireOrderAccess(orderId, authentication);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Старая T-Bank ссылка изменилась до применения сверки."
                ));
        if (!hasOrderBinding(link, orderId)
                || !sameObservedLink(link, observation)
                || observation.orderId() == null
                || !observation.orderId().equals(orderId)
                || link.getStatus() != observation.status()
                || link.getAmountKopecks() != observation.amountKopecks()
                || !normalize(link.getTbankPaymentId()).equals(observation.paymentId())
                || !normalize(link.getTbankOrderId()).equals(observation.tbankOrderId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Старая T-Bank ссылка изменилась во время сверки. Ручная оплата не зачислена."
            );
        }
        if (isSafeHistoricalBankRoute(link)) {
            return;
        }
        if (!isSelectableTerminalBankRouteForVerification(link)) {
            throw ambiguousManualCardPaymentRoute();
        }

        applyObservedTbankStateIfCurrent(link, observation, orderId);
        if (hasAuthoritativeProviderTerminalStatus(link)) {
            return;
        }

        String providerStatus = normalize(observation.state().status()).toUpperCase(Locale.ROOT);
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Старая T-Bank ссылка имеет статус "
                        + (providerStatus.isBlank() ? "UNKNOWN" : providerStatus)
                        + ". Ручная оплата не зачислена: платеж может быть активен, оплачен или требовать возврата."
        );
    }

    private ManualCardPaymentPlan prepareUnstartedManualCardPayment(
            Long linkId,
            Long orderId,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication,
            ManualCardPaymentContext context,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey
    ) {
        Order order = orderRepository.findByIdForCounterUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Заказ платежной ссылки не найден"
                ));
        managerAccessService.requireOrderAccess(orderId, authentication);
        ensureOrderNotCoveredByActiveCommonInvoice(orderId);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(link, orderId) || !isUnstartedCreatedBankRoute(link)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Платежная ссылка изменилась до закрытия. Оплата переводом не зачислена."
            );
        }
        freezeActualRecipientIntentIfRequired(
                order,
                link,
                requestedRecipientType,
                requestedRecipientProfileId,
                requestedRecipientKey,
                context.reason(),
                receiptUrl,
                actor.isBlank() ? "system" : actor
        );
        link.setStatus(PaymentLinkStatus.CANCELED);
        setManualCardPaymentComment(link, manualCardPaymentEvidence(note, receiptUrl, context.mode()));
        link.setLastError(limit(
                MANUAL_CARD_PAYMENT_PENDING_PREFIX + " local_route_closed; " + actorAuditKey(context.mode()) + "="
                        + limit(actor.isBlank() ? "admin" : actor, 80),
                512
        ));
        paymentLinkRepository.save(link);
        return manualCardPaymentPlan(link, null);
    }

    private ManualCardPaymentPlan prepareManualCardPayment(
            Long linkId,
            Long orderId,
            BankStateObservation observation,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication,
            ManualCardPaymentContext context,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey
    ) {
        Order order = orderRepository.findByIdForCounterUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден"));
        managerAccessService.requireOrderAccess(orderId, authentication);
        ensureOrderNotCoveredByActiveCommonInvoice(orderId);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(link, orderId)
                || !sameObservedLink(link, observation)
                || observation.orderId() == null
                || !observation.orderId().equals(orderId)
                || link.getStatus() != observation.status()
                || link.getAmountKopecks() != observation.amountKopecks()
                || !normalize(link.getTbankPaymentId()).equals(observation.paymentId())
                || !normalize(link.getTbankOrderId()).equals(observation.tbankOrderId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Платеж изменился во время сверки. Ручная оплата не зачислена; обновите журнал."
            );
        }
        if (link.getPaymentMethod() != PaymentMethod.BANK_FORM
                && link.getPaymentMethod() != PaymentMethod.SBP_QR) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Выбрана не банковская платежная ссылка");
        }
        boolean stableOpenSession = link.getStatus() == PaymentLinkStatus.INITIATED;
        boolean stableSafeTerminalSession = isSafeTerminalBeforeManualCardPayment(link.getStatus());
        if ((!stableOpenSession && !stableSafeTerminalSession)
                || normalize(link.getTbankPaymentId()).isBlank()
                || hasBankInitReservation(link)
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Безопасное зачисление доступно только для стабильной открытой T-Bank сессии"
            );
        }

        TbankGetStateResponse state = observation.state();
        String errorCode = normalize(state == null ? null : state.errorCode());
        if (state == null || !state.success() || (!errorCode.isBlank() && !"0".equals(errorCode))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "T-Bank не подтвердил актуальное состояние платежа. Ручная оплата не зачислена."
            );
        }
        PaymentProfile profile = resolvePaymentProfile(link);
        TbankPaymentProfile runtimeProfile = runtimeProfileForLink(profile, link);
        if (!normalize(runtimeProfile.terminalKey()).equals(observation.terminalKey())
                || !isStateConsistent(link, state, runtimeProfile)) {
            paymentLinkRepository.save(link);
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Реквизиты ответа T-Bank не совпали со ссылкой. Ручная оплата не зачислена."
            );
        }

        String providerStatus = normalize(state.status()).toUpperCase(Locale.ROOT);
        applyObservedTbankStateIfCurrent(link, observation, orderId);
        ManualCardPaymentPlan plan = manualCardPaymentPlan(link, null);
        if (isCancellableUnpaidProviderStatus(providerStatus)
                && link.getStatus() == PaymentLinkStatus.INITIATED) {
            requireManualCardPaymentLocalEligibility(order, link, orderId);
            // This evidence marker is stored before the remote Cancel call. If
            // that call times out but later reconciliation observes CANCELED,
            // a manager retry can safely resume instead of leaving a permanent
            // NEEDS_RECONCILIATION record.
            freezeActualRecipientIntentIfRequired(
                    order,
                    link,
                    requestedRecipientType,
                    requestedRecipientProfileId,
                    requestedRecipientKey,
                    context.reason(),
                    receiptUrl,
                    actor.isBlank() ? "system" : actor
            );
            setManualCardPaymentComment(link, manualCardPaymentEvidence(note, receiptUrl, context.mode()));
            return manualCardPaymentPlan(link, reserveBankCancel(link, orderId));
        }
        if (("CANCELED".equals(providerStatus) && link.getStatus() == PaymentLinkStatus.CANCELED)
                || ("REJECTED".equals(providerStatus) && link.getStatus() == PaymentLinkStatus.REJECTED)
                || ("DEADLINE_EXPIRED".equals(providerStatus) && link.getStatus() == PaymentLinkStatus.EXPIRED)) {
            markManualCardPaymentPending(
                    plan,
                    note,
                    receiptUrl,
                    actor,
                    authentication,
                    context,
                    requestedRecipientType,
                    requestedRecipientProfileId,
                    requestedRecipientKey
            );
            return plan;
        }

        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "T-Bank вернул статус " + (providerStatus.isBlank() ? "UNKNOWN" : providerStatus)
                        + ". Банковский платеж может быть активен, оплачен или требовать возврата; "
                        + "ручная оплата не зачислена."
        );
    }

    private boolean isCancellableUnpaidProviderStatus(String providerStatus) {
        // FORM_SHOWED means that the customer reached the payment form, not
        // that money was authorized. It is still settled only after T-Bank
        // explicitly accepts Cancel and returns CANCELED.
        return "NEW".equals(providerStatus) || "FORM_SHOWED".equals(providerStatus);
    }

    private AdminPaymentLinkResponse preflightManualCardPaymentRecipientIntent(
            Long linkId,
            Long orderId,
            long amountKopecks,
            String reason,
            String receiptUrl,
            String actor,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey,
            Authentication authentication
    ) {
        return transactionExecutor.required(() -> {
            Order order = orderRepository.findByIdForCounterUpdate(orderId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Заказ платежной ссылки не найден"
                    ));
            managerAccessService.requireOrderAccess(orderId, authentication);
            ensureOrderNotCoveredByActiveCommonInvoice(orderId);
            PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Платежная ссылка не найдена"
                    ));
            if (!hasOrderBinding(link, orderId) || link.getAmountKopecks() != amountKopecks) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Платёжный источник заказа изменился");
            }
            if (isCompletedManualCardPayment(link)) {
                requireCompletedManualCardPaymentReplay(
                        link,
                        amountKopecks,
                        requestedRecipientKey,
                        requestedRecipientType,
                        requestedRecipientProfileId,
                        reason,
                        receiptUrl
                );
                return toAdminResponse(link);
            }
            requireManualCardPaymentLocalEligibility(order, link, orderId);
            if (actor.isBlank() || actor.length() > 150) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный исполнитель операции");
            }
            requireHistoricalPreCutoverManualCardSelectionIfNeeded(link, requestedRecipientKey);
            if (!isHistoricalPreCutoverManualCardSettlement(link, requestedRecipientKey)) {
                actualPaymentAttributionService.manualCardPaymentContext(order, link);
            }
            return null;
        });
    }

    private void requireCompletedManualCardPaymentReplay(
            PaymentLink link,
            long requestedAmountKopecks,
            String requestedRecipientKey,
            ContractorRecipientType requestedType,
            Long requestedProfileId,
            String reason,
            String receiptUrl
    ) {
        if (isHistoricalPreCutoverManualCardSettlement(link, requestedRecipientKey)) {
            return;
        }
        actualPaymentAttributionService.requireCompletedPaymentReplay(
                link,
                requestedAmountKopecks,
                requestedRecipientKey,
                requestedType,
                requestedProfileId,
                reason,
                receiptUrl
        );
    }

    private void freezeActualRecipientIntentIfRequired(
            Order order,
            PaymentLink link,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey,
            String reason,
            String receiptUrl,
            String actor
    ) {
        requireHistoricalPreCutoverManualCardSelectionIfNeeded(link, requestedRecipientKey);
        if (isHistoricalPreCutoverManualCardSettlement(link, requestedRecipientKey)) {
            return;
        }
        boolean required = link.getManualActualRecipientFrozenAt() != null
                || link.getManualSource() == ManualPaymentSource.MANUAL_TASK
                || actualPaymentAttributionService.actualRecipientAccountingEnabled();
        if (!required) {
            boolean legacyOwnerShape = requestedRecipientType == null
                    && requestedRecipientProfileId == null;
            legacyOwnerShape = legacyOwnerShape || (requestedRecipientType == ContractorRecipientType.OWNER
                    && requestedRecipientProfileId == null);
            if (!legacyOwnerShape) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Учет фактических получателей выключен; получателем может быть только владелец"
                );
            }
            return;
        }
        if (requestedRecipientType == null && normalize(requestedRecipientKey).isBlank()) {
            throw ManualPaymentTaskRouteErrors.actualRecipientRequired();
        }
        actualPaymentAttributionService.freezePaymentLinkRecipientIntent(
                order,
                link,
                requestedRecipientKey,
                requestedRecipientType,
                requestedRecipientProfileId,
                reason,
                receiptUrl,
                actor
        );
    }
    /** Repeated under Order + target link + every order-link lock immediately before remote Cancel. */
    private void requireManualCardPaymentLocalEligibility(Order order, PaymentLink link, Long orderId) {
        ensureOrderNotCoveredByActiveCommonInvoice(orderId);
        if (!canApplyOrderPaymentNow(order)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Заказ еще не выполнен полностью; ручную оплату нельзя зачислить"
            );
        }
        if (isAmountChanged(link)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Сумма заказа изменилась до сверки T-Bank. Ручная оплата не зачислена."
            );
        }
        if (orderPaymentIntegrityService.hasSettledPaymentEvidence(order)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Заказ уже имеет признаки оплаты. Автоматическое повторное зачисление заблокировано."
            );
        }
        boolean competingPayment = paymentLinkRepository.findByOrderIdForUpdate(orderId).stream()
                .filter(candidate -> !sameLinkId(link, candidate))
                .anyMatch(this::isCompetingManualCardPaymentRoute);
        if (competingPayment) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У заказа найден другой активный или подтвержденный способ оплаты. Нужна ручная сверка."
            );
        }
    }
    private void markManualCardPaymentPending(
            ManualCardPaymentPlan plan,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication,
            ManualCardPaymentContext context,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey
    ) {
        Order order = orderRepository.findByIdForCounterUpdate(plan.orderId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Заказ платежной ссылки не найден"
                ));
        managerAccessService.requireOrderAccess(plan.orderId(), authentication);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(plan.linkId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        requireManualCardPlanBinding(link, plan);
        if (!isSafeHistoricalBankRoute(link)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "T-Bank сессия не имеет подтвержденного безопасного завершения. Ручная оплата не зачислена."
            );
        }
        freezeActualRecipientIntentIfRequired(
                order,
                link,
                requestedRecipientType,
                requestedRecipientProfileId,
                requestedRecipientKey,
                context.reason(),
                receiptUrl,
                actor.isBlank() ? "system" : actor
        );
        setManualCardPaymentComment(link, manualCardPaymentEvidence(note, receiptUrl, context.mode()));
        link.setLastError(limit(
                MANUAL_CARD_PAYMENT_PENDING_PREFIX + " " + actorAuditKey(context.mode()) + "="
                        + limit(actor.isBlank() ? "admin" : actor, 80),
                512
        ));
        paymentLinkRepository.save(link);
    }

    private AdminPaymentLinkResponse applyManualCardPayment(
            ManualCardPaymentPlan plan,
            String note,
            String receiptUrl,
            String actor,
            Authentication authentication,
            ManualCardPaymentContext context,
            ContractorRecipientType requestedRecipientType,
            Long requestedRecipientProfileId,
            String requestedRecipientKey
    ) {
        Order order = orderRepository.findByIdForCounterUpdate(plan.orderId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден"));
        managerAccessService.requireOrderAccess(plan.orderId(), authentication);
        ensureOrderNotCoveredByActiveCommonInvoice(plan.orderId());
        paymentInvoiceRetryScheduler.assertPaymentAutomationMutable(plan.orderId());
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(plan.linkId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        requireManualCardPlanBinding(link, plan);
        if (isCompletedManualCardPayment(link)) {
            requireCompletedManualCardPaymentReplay(
                    link,
                    plan.amountKopecks(),
                    requestedRecipientKey,
                    requestedRecipientType,
                    requestedRecipientProfileId,
                    context.reason(),
                    receiptUrl
            );
            return toAdminResponse(link);
        }
        if (!isPendingManualCardPayment(link) || !isSafeHistoricalBankRoute(link)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Закрытие T-Bank сессии не подтверждено. Ручная оплата не зачислена."
            );
        }
        if (!canApplyOrderPaymentNow(order)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Заказ еще не выполнен полностью; ручную оплату нельзя зачислить"
            );
        }
        if (isAmountChanged(link)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Сумма заказа изменилась после сверки T-Bank. Ручная оплата не зачислена."
            );
        }
        if (orderPaymentIntegrityService.hasSettledPaymentEvidence(order)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Заказ уже имеет признаки оплаты. Автоматическое повторное зачисление заблокировано."
            );
        }

        List<PaymentLink> links = paymentLinkRepository.findByOrderIdForUpdate(plan.orderId());
        boolean competingPayment = links.stream()
                .filter(candidate -> !sameLinkId(link, candidate))
                .anyMatch(this::isCompetingManualCardPaymentRoute);
        if (competingPayment) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У заказа найден другой активный или подтвержденный способ оплаты. Нужна ручная сверка."
            );
        }

        LocalDateTime now = LocalDateTime.now();
        PaymentLink manualEvidence = manualCardPaymentEvidenceLink(
                link,
                order,
                note,
                receiptUrl,
                actor,
                now,
                context.mode()
        );
        manualEvidence = paymentLinkRepository.saveAndFlush(manualEvidence);
        try {
            // The check must belong to the actual cash evidence, not to the
            // historical bank route that was closed before the card transfer.
            handlePaymentStatusWithoutPrematureRepeat(order, manualEvidence.getId());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Не удалось зачислить ручную оплату заказа", e);
        }
        setManualCardPaymentComment(link, manualCardPaymentAudit(note, receiptUrl, context.mode()));
        link.setManualConfirmedAt(null);
        link.setManualConfirmedBy(null);
        link.setConfirmedAmountKopecks(null);
        link.setReceiptStatus(null);
        link.setLastError(limit(
                MANUAL_CARD_PAYMENT_COMPLETED_PREFIX + " evidence_token=" + manualEvidence.getToken(),
                512
        ));
        paymentLinkRepository.saveAndFlush(link);
        boolean historicalPreCutoverManualCard = isHistoricalPreCutoverManualCardSettlement(
                link, requestedRecipientKey);
        if (link.getManualActualRecipientFrozenAt() != null) {
            actualPaymentAttributionService.recordPaymentLinkFinalAttribution(
                    order,
                    link,
                    manualEvidence
            );
            notifyManualPaymentRecipientAfterCommit(manualEvidence);
            boolean toTask = link.getManualActualCashDestinationKind()
                    == com.hunt.otziv.contractor_payments.model.ContractorCashDestinationKind.MANUAL_PAYMENT_TASK;
            String selectedKey = toTask
                    ? ManualPaymentTaskLedgerService.candidateKey(
                            link.getManualActualTaskId(), link.getManualActualTaskGeneration())
                    : link.getManualActualRecipientType() == ContractorRecipientType.OWNER
                            ? "OWNER" : "PROFILE:" + link.getManualActualRecipientProfileId();
            taskReceiptIntegrationService.settle(
                    link, selectedKey, toTask ? manualEvidence.getAmountKopecks() : 0L,
                    "TASK:SETTLE:PAYMENT_LINK:" + link.getId(),
                    link.getManualActualActor(), link.getManualActualReason());
        } else if (!historicalPreCutoverManualCard
                && actualPaymentAttributionService.actualRecipientAccountingEnabled()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Режим учёта изменился после закрытия банковской сессии; повторите операцию с выбором получателя"
            );
        }

        closeManualPaymentAutomationAfterCommit(order);
        log.warn(
                "Order paid by manual card transfer after bank-route reconciliation: orderId={}, linkId={}, actor={}",
                plan.orderId(),
                plan.linkId(),
                actor
        );
        return toAdminResponse(link);
    }

    private AdminPaymentLinkResponse applyDirectManualPayment(
            Long linkId, Long orderId, long amountKopecks, String note, String receiptUrl,
            String actor, Authentication authentication, ManualCardPaymentContext context,
            ContractorRecipientType requestedType, Long requestedProfileId, String requestedRecipientKey
    ) {
        Order order = orderRepository.findByIdForCounterUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден"));
        managerAccessService.requireOrderAccess(orderId, authentication);
        ensureOrderNotCoveredByActiveCommonInvoice(orderId);
        paymentInvoiceRetryScheduler.assertPaymentAutomationMutable(orderId);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(link, orderId)
                || (!isDirectManualAttributionRoute(link) && !isRecoverableExpiredManualRoute(link))
                || link.getAmountKopecks() != amountKopecks) {
            throw ManualPaymentTaskRouteErrors.stale();
        }
        boolean historicalPreCutoverManualCard = isHistoricalPreCutoverManualCardSettlement(
                link, requestedRecipientKey);
        if (link.getStatus() == PaymentLinkStatus.CONFIRMED) {
            requireCompletedManualCardPaymentReplay(
                    link, amountKopecks, requestedRecipientKey, requestedType, requestedProfileId,
                    context.reason(), receiptUrl);
            if (!historicalPreCutoverManualCard) {
                settleTaskReceipt(link);
            }
            return toAdminResponse(link);
        }
        validateManualConfirmable(link);
        validateAmountCurrentForManualConfirm(link);
        freezeActualRecipientIntentIfRequired(
                order, link, requestedType, requestedProfileId, requestedRecipientKey,
                context.reason(), receiptUrl, actor.isBlank() ? "system" : actor);
        if (orderPaymentIntegrityService.hasSettledPaymentEvidence(order)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Заказ уже имеет признаки оплаты. Повторное зачисление заблокировано.");
        }
        boolean updated = false;
        try {
            if (canApplyOrderPaymentNow(order)) {
                updated = handlePaymentStatusWithoutPrematureRepeat(order, link.getId());
            }
        } catch (Exception failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Не удалось зачислить ручную оплату", failure);
        }
        LocalDateTime now = LocalDateTime.now();
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaidAt(now);
        link.setManualConfirmedAt(now);
        link.setManualConfirmedBy(limit(actor, 160));
        link.setConfirmedAmountKopecks(amountKopecks);
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        setManualCardPaymentComment(link, manualCardPaymentAudit(note, receiptUrl, context.mode()));
        link.setLastError(canApplyOrderPaymentNow(order) ? null : PREPAID_WAITING_ORDER_COMPLETION);
        prepareSuccessNotificationRetry(link);
        paymentLinkRepository.saveAndFlush(link);
        if (!historicalPreCutoverManualCard) {
            settleTaskReceipt(link);
            actualPaymentAttributionService.recordPaymentLinkFinalAttribution(order, link, link);
            notifyManualPaymentRecipientAfterCommit(link);
            manualPaymentTaskService.completeIfConfirmedTargetReached(link.getManualPaymentTask());
        }
        if (updated) cancelBadReviewAutoBanAfterCommit(order, "Ручная оплата подтверждена");
        syncCommonInvoiceOrderPayment(link, "Ручная оплата заказа");
        closeManualPaymentAutomationAfterCommit(order);
        return toAdminResponse(link);
    }

    private void settleTaskReceipt(PaymentLink link) {
        if (link == null || link.getManualSource() != ManualPaymentSource.MANUAL_TASK) return;
        boolean selectedTask = link.getManualActualCashDestinationKind()
                == ContractorCashDestinationKind.MANUAL_PAYMENT_TASK;
        String selectedKey = selectedTask
                ? ManualPaymentTaskLedgerService.candidateKey(
                        link.getManualActualTaskId(), link.getManualActualTaskGeneration())
                : link.getManualActualRecipientType() == ContractorRecipientType.OWNER
                        ? "OWNER" : "PROFILE:" + link.getManualActualRecipientProfileId();
        taskReceiptIntegrationService.settle(
                link, selectedKey, selectedTask ? link.getAmountKopecks() : 0L,
                "TASK:SETTLE:PAYMENT_LINK:" + link.getId(),
                link.getManualActualActor(), link.getManualActualReason());
    }

    private void recordContractorManualEvidenceAfterCommit(
            Long originalLinkId,
            Long evidenceLinkId,
            LocalDateTime paidAt
    ) {
        if (originalLinkId == null || evidenceLinkId == null) {
            return;
        }
        Runnable record = () -> {
            try {
                contractorPaymentShadowService.recordManualCardPaymentEvidence(
                        originalLinkId,
                        evidenceLinkId,
                        paidAt
                );
            } catch (RuntimeException exception) {
                // The evidence and original payment rows are durable retry
                // sources for ContractorShadowRouteBackfillService.
                log.error(
                        "Не удалось записать тестовое подтверждение ручной оплаты: originalLinkId={}, evidenceLinkId={}, code={}",
                        originalLinkId,
                        evidenceLinkId,
                        exception.getClass().getSimpleName()
                );
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    record.run();
                }
            });
            return;
        }
        record.run();
    }

    private void requireManualCardPlanBinding(PaymentLink link, ManualCardPaymentPlan plan) {
        if (!hasOrderBinding(link, plan.orderId())
                || !normalize(link.getTbankPaymentId()).equals(plan.paymentId())
                || !normalize(link.getTbankOrderId()).equals(plan.tbankOrderId())
                || link.getAmountKopecks() != plan.amountKopecks()
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Платеж изменился после сверки. Ручная оплата не зачислена."
            );
        }
    }

    private ManualCardPaymentPlan manualCardPaymentPlan(PaymentLink link, CancelReservation reservation) {
        if (link == null || link.getOrder() == null || link.getOrder().getId() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }
        return new ManualCardPaymentPlan(
                link.getId(),
                link.getOrder().getId(),
                normalize(link.getTbankPaymentId()),
                normalize(link.getTbankOrderId()),
                link.getAmountKopecks(),
                reservation
        );
    }

    private boolean isPendingManualCardPayment(PaymentLink link) {
        return isBankPaymentRoute(link)
                && (isSafeTerminalBeforeManualCardPayment(link.getStatus())
                    || isProvablyUnissuedFailedBankRoute(link))
                && link.getManualConfirmedAt() == null
                && link.getConfirmedAmountKopecks() == null
                && (normalize(link.getLastError()).startsWith(MANUAL_CARD_PAYMENT_PENDING_PREFIX)
                    || normalize(link.getManualComment()).startsWith(MANUAL_CARD_PAYMENT_EVIDENCE_PREFIX)
                    || normalize(link.getManualComment()).startsWith(MANAGER_REPORTED_CARD_PAYMENT_EVIDENCE_PREFIX));
    }

    private boolean isCompletedManualCardPayment(PaymentLink link) {
        if (!isBankPaymentRoute(link)
                || (!isSafeTerminalBeforeManualCardPayment(link.getStatus())
                    && !isProvablyUnissuedFailedBankRoute(link))
                || !normalize(link.getLastError()).startsWith(MANUAL_CARD_PAYMENT_COMPLETED_PREFIX)
                || (!normalize(link.getManualComment()).startsWith(MANUAL_CARD_PAYMENT_AUDIT_PREFIX)
                    && !normalize(link.getManualComment()).startsWith(MANAGER_REPORTED_CARD_PAYMENT_AUDIT_PREFIX))) {
            return false;
        }
        // The order transition and these immutable audit fields are committed
        // in one transaction. The audit marker therefore makes retries
        // idempotent without dereferencing a possibly detached/lazy order.
        return true;
    }

    private PaymentLink selectManualCardPaymentRoute(List<PaymentLink> orderLinks) {
        List<PaymentLink> links = orderLinks == null ? List.of() : orderLinks;
        List<PaymentLink> marked = links.stream()
                .filter(link -> isCompletedManualCardPayment(link) || isPendingManualCardPayment(link))
                .toList();
        if (marked.size() > 1) {
            throw ambiguousManualCardPaymentRoute();
        }

        List<PaymentLink> terminalToVerify = links.stream()
                .filter(this::isSelectableTerminalBankRouteForVerification)
                .filter(link -> !isSafeHistoricalBankRoute(link))
                .toList();
        if (terminalToVerify.size() > 1) {
            throw ambiguousManualCardPaymentRoute();
        }

        boolean unsafeBankState = links.stream().anyMatch(this::isUnsafeManualCardPaymentBankRoute);
        if (unsafeBankState) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У заказа есть оплаченная, возвратная или неоднозначная T-Bank ссылка. "
                            + "Оплата переводом не зачислена; нужна ручная сверка."
            );
        }

        List<PaymentLink> directManual = links.stream()
                .filter(this::isDirectManualAttributionRoute)
                .toList();
        if (directManual.size() > 1) throw ambiguousManualCardPaymentRoute();

        // A live manual route is the current client instruction. Older manual
        // reminders with the same amount can become "recoverable" again after
        // the payable amount cycles back, but they are history rather than a
        // second active payment route. Recover an expired row only when there
        // is no live manual route to settle.
        PaymentLink recoverableExpiredManual = directManual.isEmpty()
                ? links.stream()
                        .filter(this::isRecoverableExpiredManualRoute)
                        .max(Comparator
                                .comparing(PaymentLink::getUpdatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(PaymentLink::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(PaymentLink::getId, Comparator.nullsFirst(Comparator.naturalOrder())))
                        .orElse(null)
                : null;

        List<PaymentLink> active = links.stream()
                .filter(this::isActivePublicBankRouteForManualCardPayment)
                .toList();
        int selectedRouteKinds = (marked.isEmpty() ? 0 : 1)
                + (active.isEmpty() ? 0 : 1)
                + (terminalToVerify.isEmpty() ? 0 : 1)
                + (directManual.isEmpty() ? 0 : 1)
                + (recoverableExpiredManual == null ? 0 : 1);
        if (active.size() > 1 || selectedRouteKinds > 1) {
            throw ambiguousManualCardPaymentRoute();
        }
        if (!directManual.isEmpty()) {
            return directManual.getFirst();
        }
        if (recoverableExpiredManual != null) {
            return recoverableExpiredManual;
        }
        if (!marked.isEmpty()) {
            return marked.getFirst();
        }
        if (!active.isEmpty()) {
            return active.getFirst();
        }
        if (!terminalToVerify.isEmpty()) {
            return terminalToVerify.getFirst();
        }

        return links.stream()
                .filter(this::isSafeHistoricalBankRoute)
                .max(Comparator
                        .comparing(PaymentLink::getUpdatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(PaymentLink::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(PaymentLink::getId, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "У заказа нет активной или проверяемой завершенной T-Bank ссылки. "
                                + "Оплата переводом не зачислена; откройте журнал платежей для сверки."
                ));
    }

    private boolean isDirectManualAttributionRoute(PaymentLink link) {
        return link != null && isManualPayment(link)
                && (link.getStatus() == PaymentLinkStatus.WAITING_MANUAL_PAYMENT
                || link.getStatus() == PaymentLinkStatus.MANUAL_REPORTED
                || (link.getStatus() == PaymentLinkStatus.CONFIRMED
                    && link.getManualActualRecipientFrozenAt() != null));
    }

    /**
     * A client can report a transfer after an issued manual instruction was
     * retired by TTL or by a later payable correction. Reusing such a row is
     * safe only when it has no payment evidence and its frozen amount is once
     * again exactly the current payable amount. The manager still has to pick
     * the actual recipient before the order is credited.
     */
    private boolean isRecoverableExpiredManualRoute(PaymentLink link) {
        return link != null
                && isManualPayment(link)
                && link.getStatus() == PaymentLinkStatus.EXPIRED
                && link.getPaidAt() == null
                && link.getManualConfirmedAt() == null
                && normalize(link.getManualConfirmedBy()).isBlank()
                && (link.getConfirmedAmountKopecks() == null || link.getConfirmedAmountKopecks() <= 0)
                && link.getReceiptStatus() != PaymentReceiptStatus.MARKED
                && link.getReceiptStatus() != PaymentReceiptStatus.LEGACY_NOT_REQUIRED
                && normalize(link.getTbankPaymentId()).isBlank()
                && !hasBankInitReservation(link)
                && !hasBankCancelReservation(link)
                && link.getBankCancelOriginStatus() == null
                && !isAmountChanged(link);
    }

    private ResponseStatusException ambiguousManualCardPaymentRoute() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "У заказа найдено несколько активных или неоднозначных T-Bank ссылок. "
                        + "Оплата переводом не зачислена; нужна ручная сверка."
        );
    }

    private boolean isActivePublicBankRouteForManualCardPayment(PaymentLink link) {
        return isBankPaymentRoute(link)
                && !hasBankInitReservation(link)
                && !hasBankCancelReservation(link)
                && link.getBankCancelOriginStatus() == null
                && (link.getStatus() == PaymentLinkStatus.CREATED
                    || link.getStatus() == PaymentLinkStatus.INITIATED);
    }

    private boolean isSelectableTerminalBankRouteForVerification(PaymentLink link) {
        return isBankPaymentRoute(link)
                && isSafeTerminalBeforeManualCardPayment(link.getStatus())
                && !normalize(link.getTbankPaymentId()).isBlank()
                && !hasBankInitReservation(link)
                && !hasBankCancelReservation(link)
                && link.getBankCancelOriginStatus() == null;
    }

    private boolean isSafeHistoricalBankRoute(PaymentLink link) {
        if (isProvablyUnissuedFailedBankRoute(link)) {
            return true;
        }
        if (!isBankPaymentRoute(link)
                || !isSafeTerminalBeforeManualCardPayment(link.getStatus())
                || hasBankInitReservation(link)
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null) {
            return false;
        }
        if (isPendingManualCardPayment(link) || isCompletedManualCardPayment(link)) {
            return true;
        }
        if (normalize(link.getTbankPaymentId()).isBlank()) {
            return true;
        }
        return hasAuthoritativeProviderTerminalStatus(link);
    }

    /** A routing failure before T-Bank Init cannot represent a bank payment. */
    private boolean isProvablyUnissuedFailedBankRoute(PaymentLink link) {
        return isBankPaymentRoute(link)
                && link.getStatus() == PaymentLinkStatus.FAILED
                && normalize(link.getTbankPaymentId()).isBlank()
                && normalize(link.getTbankOrderId()).isBlank()
                && normalize(link.getPaymentUrl()).isBlank()
                && normalize(link.getSbpQrPayload()).isBlank()
                && normalize(link.getProviderTerminalStatus()).isBlank()
                && link.getInitiatedAt() == null
                && link.getPaidAt() == null
                && link.getManualConfirmedAt() == null
                && (link.getConfirmedAmountKopecks() == null || link.getConfirmedAmountKopecks() <= 0)
                && !hasBankInitReservation(link)
                && !hasBankCancelReservation(link)
                && link.getBankCancelOriginStatus() == null;
    }

    private boolean hasAuthoritativeProviderTerminalStatus(PaymentLink link) {
        if (link == null) {
            return false;
        }
        String providerStatus = normalize(link.getProviderTerminalStatus());
        return switch (link.getStatus()) {
            case CANCELED -> "CANCELED".equalsIgnoreCase(providerStatus);
            case REJECTED -> "REJECTED".equalsIgnoreCase(providerStatus);
            case EXPIRED -> isTochkaPaymentLink(link)
                    ? "EXPIRED".equals(providerStatus)
                    : "DEADLINE_EXPIRED".equalsIgnoreCase(providerStatus);
            default -> false;
        };
    }

    private boolean isUnsafeManualCardPaymentBankRoute(PaymentLink link) {
        if (!isBankPaymentRoute(link)) {
            return false;
        }
        if (hasBankInitReservation(link)
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null) {
            return true;
        }
        if (isCompletedManualCardPayment(link)
                || isPendingManualCardPayment(link)
                || isActivePublicBankRouteForManualCardPayment(link)
                || isSelectableTerminalBankRouteForVerification(link)
                || isSafeHistoricalBankRoute(link)) {
            return false;
        }
        // Every remaining bank status is paid, refund/reversal-related,
        // reconciliation-only, failed without authoritative proof, or an
        // otherwise unexpected state. All of them stay fail-closed.
        return true;
    }

    private boolean isCompetingManualCardPaymentRoute(PaymentLink link) {
        if (link == null || isSafeHistoricalBankRoute(link)) {
            return false;
        }
        if (isBankPaymentRoute(link)) {
            return true;
        }
        return switch (link.getStatus()) {
            case CANCELED, REJECTED, EXPIRED, FAILED -> false;
            default -> true;
        };
    }

    private boolean isBankPaymentRoute(PaymentLink link) {
        return link != null
                && (link.getPaymentMethod() == PaymentMethod.BANK_FORM
                    || link.getPaymentMethod() == PaymentMethod.SBP_QR);
    }

    /**
     * Owner receipt is never self-proving: the customer can transfer to an
     * old owner account while the current client instruction points either to
     * T-Bank or to a contractor. In both cases the manager only reports the
     * receipt; an owner/admin must confirm it before the order is settled.
     */
    private boolean isOwnerApprovalEligibleRoute(PaymentLink link) {
        return isBankPaymentRoute(link)
                || isDirectManualAttributionRoute(link)
                || isRecoverableExpiredManualRoute(link);
    }

    private boolean isUnstartedCreatedBankRoute(PaymentLink link) {
        return link != null
                && (link.getPaymentMethod() == PaymentMethod.BANK_FORM
                    || link.getPaymentMethod() == PaymentMethod.SBP_QR)
                && link.getStatus() == PaymentLinkStatus.CREATED
                && normalize(link.getTbankPaymentId()).isBlank()
                && !hasBankInitReservation(link)
                && !hasBankCancelReservation(link)
                && link.getBankCancelOriginStatus() == null;
    }

    private boolean isActiveOrAmbiguousTochkaRouteForManualCardPayment(PaymentLink link) {
        return isTochkaPaymentLink(link)
                && !isUnstartedCreatedBankRoute(link)
                && !isSafeHistoricalBankRoute(link)
                && (hasBankInitReservation(link)
                    || hasBankCancelReservation(link)
                    || link.getBankCancelOriginStatus() != null
                    || !normalize(link.getTbankPaymentId()).isBlank()
                    || link.getStatus() == PaymentLinkStatus.INITIATED
                    || link.getStatus() == PaymentLinkStatus.AUTHORIZED
                    || link.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION);
    }

    private boolean isSafeTerminalBeforeManualCardPayment(PaymentLinkStatus status) {
        return status == PaymentLinkStatus.CANCELED
                || status == PaymentLinkStatus.REJECTED
                || status == PaymentLinkStatus.EXPIRED;
    }

    private String manualCardPaymentAudit(
            String note,
            String receiptUrl,
            ManualCardPaymentMode mode
    ) {
        return limit(
                manualCardPaymentAuditPrefix(mode) + ": " + normalize(note),
                255
        );
    }

    private String manualCardPaymentEvidence(
            String note,
            String receiptUrl,
            ManualCardPaymentMode mode
    ) {
        return limit(
                manualCardPaymentEvidencePrefix(mode) + ": " + normalize(note),
                255
        );
    }

    private String manualCardPaymentAuditPrefix(ManualCardPaymentMode mode) {
        return mode == ManualCardPaymentMode.MANAGER_REPORTED
                ? MANAGER_REPORTED_CARD_PAYMENT_AUDIT_PREFIX
                : MANUAL_CARD_PAYMENT_AUDIT_PREFIX;
    }

    private String manualCardPaymentEvidencePrefix(ManualCardPaymentMode mode) {
        return mode == ManualCardPaymentMode.MANAGER_REPORTED
                ? MANAGER_REPORTED_CARD_PAYMENT_EVIDENCE_PREFIX
                : MANUAL_CARD_PAYMENT_EVIDENCE_PREFIX;
    }

    private void setManualCardPaymentComment(PaymentLink link, String comment) {
        if (link == null) {
            return;
        }
        if (link.getManualSource() == ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE) {
            // Contractor routes keep recipient/payment PII only in the encrypted
            // allocation snapshot/evidence link. The legacy payment_links
            // plaintext fields are protected by ck_payment_links_contractor_pii_blank.
            link.setManualComment(null);
            return;
        }
        link.setManualComment(comment);
    }

    private String actorAuditKey(ManualCardPaymentMode mode) {
        return mode == ManualCardPaymentMode.MANAGER_REPORTED ? "reported_by" : "checked_by";
    }

    private PaymentLink manualCardPaymentEvidenceLink(
            PaymentLink bankLink,
            Order order,
            String note,
            String receiptUrl,
            String actor,
            LocalDateTime now,
            ManualCardPaymentMode mode
    ) {
        PaymentLink evidence = new PaymentLink();
        evidence.setToken(newToken());
        evidence.setOrder(order);
        evidence.setContractorEvidenceOriginalLinkId(bankLink.getId());
        evidence.setAmountKopecks(bankLink.getAmountKopecks());
        evidence.setConfirmedAmountKopecks(bankLink.getAmountKopecks());
        evidence.setDescription(limit("Оплата переводом на карту: " + description(order), 140));
        evidence.setStatus(PaymentLinkStatus.CONFIRMED);
        evidence.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        evidence.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        evidence.setManualComment(manualCardPaymentAudit(note, receiptUrl, mode));
        evidence.setManualConfirmedAt(now);
        evidence.setManualConfirmedBy(limit(actor.isBlank() ? "admin" : actor, 160));
        evidence.setPaidAt(now);
        evidence.setReceiptStatus(PaymentReceiptStatus.PENDING);
        evidence.setPaymentSuccessNotificationRetryEligible(false);
        evidence.setExpiresAt(now.plus(properties.getLinkTtl()));
        copyManualActualRecipientContext(bankLink, evidence);
        return evidence;
    }

    private void copyManualActualRecipientContext(PaymentLink source, PaymentLink target) {
        if (source == null || target == null) {
            return;
        }
        target.setManualActualAccountingMode(source.getManualActualAccountingMode());
        target.setManualActualOriginalCashDestinationKind(source.getManualActualOriginalCashDestinationKind());
        target.setManualActualOriginalAllocationId(source.getManualActualOriginalAllocationId());
        target.setManualActualClientFacingAllocationId(source.getManualActualClientFacingAllocationId());
        target.setManualActualOriginalRecipientType(source.getManualActualOriginalRecipientType());
        target.setManualActualOriginalRecipientProfileId(source.getManualActualOriginalRecipientProfileId());
        target.setManualActualOriginalRecipientUserId(source.getManualActualOriginalRecipientUserId());
        target.setManualActualOriginalRecipientNameSnapshot(source.getManualActualOriginalRecipientNameSnapshot());
        target.setManualActualOriginalTaskId(source.getManualActualOriginalTaskId());
        target.setManualActualOriginalTaskGeneration(source.getManualActualOriginalTaskGeneration());
        target.setManualActualOriginalTaskTargetKind(source.getManualActualOriginalTaskTargetKind());
        target.setManualActualCashDestinationKind(source.getManualActualCashDestinationKind());
        target.setManualActualRecipientType(source.getManualActualRecipientType());
        target.setManualActualRecipientProfileId(source.getManualActualRecipientProfileId());
        target.setManualActualRecipientUserId(source.getManualActualRecipientUserId());
        target.setManualActualRecipientNameSnapshot(source.getManualActualRecipientNameSnapshot());
        target.setManualActualTaskId(source.getManualActualTaskId());
        target.setManualActualTaskGeneration(source.getManualActualTaskGeneration());
        target.setManualActualTaskTargetKind(source.getManualActualTaskTargetKind());
        target.setManualActualCurrentWorkerId(source.getManualActualCurrentWorkerId());
        target.setManualActualCurrentManagerId(source.getManualActualCurrentManagerId());
        target.setManualActualReason(source.getManualActualReason());
        target.setManualActualReceiptUrl(source.getManualActualReceiptUrl());
        target.setManualActualActor(source.getManualActualActor());
        target.setManualActualRecipientFrozenAt(source.getManualActualRecipientFrozenAt());
    }

    private void notifyManualCardPaymentReviewAfterCommit(
            Order order,
            PaymentLink bankLink,
            PaymentLink evidence,
            String actor,
            String reason
    ) {
        try {
            Company company = order == null ? null : order.getCompany();
            manualCardPaymentReviewNotificationService.notifyAfterCommit(
                    new ManualCardPaymentReviewNotificationService.ReviewRequest(
                            evidence == null ? null : evidence.getId(),
                            order == null ? null : order.getId(),
                            company == null ? null : company.getTitle(),
                            bankLink == null ? 0L : bankLink.getAmountKopecks(),
                            actor,
                            reason,
                            bankLink == null ? null : bankLink.getId(),
                            bankLink == null ? null : bankLink.getTbankPaymentId(),
                            bankLink == null || bankLink.getStatus() == null ? null : bankLink.getStatus().name(),
                            bankLink == null ? null : bankLink.getProviderTerminalStatus()
                    )
            );
        } catch (RuntimeException exception) {
            log.warn(
                    "Не удалось запланировать проверку ручной оплаты orderId={}",
                    order == null ? null : order.getId(),
                    exception
            );
        }
    }

    private void closeManualPaymentAutomationAfterCommit(Order order) {
        Long orderId = order == null ? null : order.getId();
        Runnable cleanup = () -> {
            try {
                paymentInvoiceRetryScheduler.cancelPaymentAutomation(
                        orderId,
                        "Заказ оплачен переводом на карту; T-Bank сессия закрыта"
                );
            } catch (RuntimeException e) {
                log.error("Не удалось закрыть платежные расписания после ручной оплаты orderId={}", orderId, e);
            }
        };
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            cleanup.run();
            return;
        }
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_COMMITTED) {
                            cleanup.run();
                        }
                    }
                }
        );
    }

    private void cancelBadReviewAutoBanAfterCommit(Order order, String reason) {
        Long orderId = order == null ? null : order.getId();
        if (orderId == null) {
            return;
        }
        Runnable cleanup = () -> {
            try {
                paymentInvoiceRetryScheduler.cancelBadReviewAutoBanInNewTransaction(orderId, reason);
            } catch (RuntimeException e) {
                // Payment has already committed. The scheduler remains
                // idempotent and can be reconciled independently; never turn a
                // successful payment into FAILED because reminder cleanup was
                // temporarily unavailable.
                log.error("Не удалось закрыть расписание авто-бана после оплаты orderId={}", orderId, e);
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            // Payment mutations hold Order/PaymentLink. The scheduler worker
            // may hold ScheduledState before reading Order, so touch scheduled
            // state only after the payment transaction releases its locks.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_COMMITTED) {
                        cleanup.run();
                    }
                }
            });
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            log.warn(
                    "Пропущена синхронная очистка авто-бана без transaction synchronization orderId={}",
                    orderId
            );
            return;
        }
        cleanup.run();
    }

    private CancelReservation reserveCancelLocked(Long linkId, Long orderId) {
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ платежной ссылки изменился до возврата");
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(link, orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платежная ссылка сменила заказ до возврата");
        }
        if (hasBankCancelReservation(link)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Предыдущий возврат еще выполняется или требует сверки"
            );
        }
        if (link.getBankCancelOriginStatus() != null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Предыдущий возврат принят банком и ожидает финальной сверки"
            );
        }
        if (!isRefundable(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платеж не готов к возврату через банк");
        }
        if (hasBankInitReservation(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Инициализация платежа еще не завершена");
        }

        return reserveBankCancel(link, orderId);
    }

    private CancelReservation reserveBankCancel(PaymentLink link, Long orderId) {
        PaymentProfile profile = resolvePaymentProfile(link);
        TochkaPaymentProfile tochkaProfile = isTochkaPaymentLink(link)
                ? tochkaPaymentProfileResolver.resolveForExistingPayment(profile)
                : null;
        TbankPaymentProfile runtimeProfile = tochkaProfile == null
                ? runtimeProfileForLink(profile, link)
                : null;
        if (tochkaProfile != null) {
            expectedTochkaMode(link.getPaymentMethod());
            if (!normalize(link.getTbankTerminalKey()).equals(tochkaProfile.merchantId())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "MerchantId платежа Точки не совпадает с закрепленным профилем"
                );
            }
            if ((link.getStatus() != PaymentLinkStatus.CONFIRMED
                    && link.getStatus() != PaymentLinkStatus.TEST_CONFIRMED
                    && link.getStatus() != PaymentLinkStatus.AMOUNT_MISMATCH)
                    || !"APPROVED".equals(normalize(link.getProviderTerminalStatus()))) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Возврат Точки разрешен только для платежа с подтвержденным статусом APPROVED"
                );
            }
        }
        PaymentLinkStatus originalStatus = link.getStatus();
        String nonce = UUID.randomUUID().toString();
        link.setBankCancelNonce(nonce);
        link.setBankCancelLeaseUntil(LocalDateTime.now().plus(BANK_CANCEL_LEASE));
        link.setBankCancelOriginStatus(originalStatus);
        link.setBankCancelOriginError(link.getLastError());
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setBankReconciliationAttemptedAt(null);
        link.setLastError(limit(
                BANK_CANCEL_IN_PROGRESS_PREFIX + " previous_status=" + originalStatus.name(),
                512
        ));
        paymentLinkRepository.save(link);
        return new CancelReservation(
                link.getId(),
                orderId,
                originalStatus,
                nonce,
                normalize(link.getTbankPaymentId()),
                normalize(link.getTbankOrderId()),
                link.getAmountKopecks(),
                normalize(link.getTbankTerminalKey()),
                link.getPaymentProfile() == null ? null : link.getPaymentProfile().getId(),
                link.getPaymentMethod(),
                runtimeProfile,
                tochkaProfile
        );
    }

    private AdminPaymentLinkResponse applyTochkaRefundAccepted(
            CancelReservation reservation,
            RefundResponse response
    ) {
        PaymentLink link = lockCancelBinding(reservation);
        if (link == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Состояние платежа изменилось во время возврата Точки; требуется сверка"
            );
        }
        if (!reservation.nonce().equals(normalize(link.getBankCancelNonce()))) {
            if (normalize(link.getBankCancelNonce()).isBlank()
                    && isTochkaRefundStatus(link.getStatus())) {
                return toAdminResponse(link);
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Состояние платежа изменилось во время возврата Точки; требуется сверка"
            );
        }
        if (response == null
                || response.data() == null
                || !Boolean.TRUE.equals(response.data().isRefund())
                || !reservation.paymentId().equals(normalize(response.data().operationId()))
                || response.data().amount() == null
                || BigDecimal.valueOf(reservation.amountKopecks(), 2)
                        .compareTo(response.data().amount()) != 0) {
            quarantineAmbiguousCancel(link, "tochka_refund_acceptance_identity_mismatch");
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Точка вернула несогласованное подтверждение возврата"
            );
        }

        clearBankCancelAttempt(link);
        link.setBankCancelLeaseUntil(LocalDateTime.now().plus(BANK_CANCEL_WATCH));
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setBankReconciliationAttemptedAt(null);
        link.setLastError(limit(
                BANK_CANCEL_IN_PROGRESS_PREFIX + " tochka_refund_accepted; refund_order_id="
                        + normalize(response.data().orderId()),
                512
        ));
        paymentLinkRepository.save(link);
        return toAdminResponse(link);
    }

    private void recordTochkaRefundFailure(CancelReservation reservation, RuntimeException failure) {
        transactionExecutor.required(() -> {
            PaymentLink link = lockCancelBinding(reservation);
            if (link == null || !reservation.nonce().equals(normalize(link.getBankCancelNonce()))) {
                return null;
            }
            boolean outcomeUnknown = !(failure instanceof TochkaProviderException providerFailure)
                    || providerFailure.isOutcomeUnknown();
            if (outcomeUnknown) {
                quarantineAmbiguousCancel(link, "tochka_refund_failed: " + tochkaProviderFailureReason(failure));
                return null;
            }

            link.setStatus(reservation.status());
            link.setLastError(link.getBankCancelOriginError());
            clearBankCancelContext(link);
            link.setBankReconciliationAttemptedAt(null);
            paymentLinkRepository.save(link);
            return null;
        });
    }

    private AdminPaymentLinkResponse applyCancelObservation(
            CancelReservation reservation,
            PaymentLinkStatus incoming
    ) {
        PaymentLink link = lockCancelBinding(reservation);
        if (link == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Состояние платежа изменилось во время возврата; требуется повторная сверка"
            );
        }

        String currentNonce = normalize(link.getBankCancelNonce());
        boolean ownsReservation = reservation.nonce().equals(currentNonce);
        if (!ownsReservation) {
            if (!currentNonce.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Начат другой возврат; ответ предыдущего запроса не применен"
                );
            }
            if (link.getStatus() == incoming || link.getStatus() == PaymentLinkStatus.CANCELED) {
                if (incoming == PaymentLinkStatus.CANCELED
                        && link.getStatus() == PaymentLinkStatus.CANCELED) {
                    link.setProviderTerminalStatus("CANCELED");
                    paymentLinkRepository.save(link);
                }
                return toAdminResponse(link);
            }
            if (REFUND_OR_REVERSAL_BANK_STATUSES.contains(link.getStatus())) {
                if (incoming == PaymentLinkStatus.CANCELED
                        || !isAllowedRefundProgress(link.getStatus(), incoming.name())) {
                    return toAdminResponse(link);
                }
            }
            boolean delayedCanceledResolution = incoming == PaymentLinkStatus.CANCELED
                    && link.getBankCancelOriginStatus() != null;
            if (!REFUND_OR_REVERSAL_BANK_STATUSES.contains(incoming)
                    && !delayedCanceledResolution) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Ответ возврата устарел; сохранено более новое состояние банка"
                );
            }
        }

        PaymentLinkStatus current = link.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION
                ? reservation.status()
                : link.getStatus();
        PaymentLinkStatus merged = mergeCancelObservation(
                reservation.status(),
                current,
                incoming
        );
        if (merged == null) {
            quarantineAmbiguousCancel(link, "payment_state_changed_before_cancel_result");
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Статус платежа изменился во время возврата; платеж оставлен на сверке"
            );
        }
        link.setStatus(merged);
        if (merged == PaymentLinkStatus.CANCELED && incoming == PaymentLinkStatus.CANCELED) {
            link.setProviderTerminalStatus("CANCELED");
        }
        clearBankCancelContext(link);
        link.setBankReconciliationAttemptedAt(null);
        link.setLastError(null);
        paymentLinkRepository.save(link);
        if (REFUNDED_STATUSES.contains(merged)) {
            paymentLinkReturnOutboxService.enqueue(link);
            reconcileContractorPaymentRouteAfterCommit(link.getId());
        }
        return toAdminResponse(link);
    }

    private PaymentLink lockCancelBinding(CancelReservation reservation) {
        if (reservation.orderId() == null
                || orderRepository.findByIdForCounterUpdate(reservation.orderId()).isEmpty()) {
            return null;
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(reservation.linkId()).orElse(null);
        if (!hasOrderBinding(link, reservation.orderId())
                || !normalize(link.getTbankPaymentId()).equals(reservation.paymentId())
                || !normalize(link.getTbankOrderId()).equals(reservation.tbankOrderId())
                || link.getAmountKopecks() != reservation.amountKopecks()
                || !normalize(link.getTbankTerminalKey()).equals(reservation.terminalKey())
                || !Objects.equals(
                        link.getPaymentProfile() == null ? null : link.getPaymentProfile().getId(),
                        reservation.profileId()
                )
                || link.getPaymentMethod() != reservation.paymentMethod()) {
            return null;
        }
        return link;
    }

    private void recordAmbiguousCancelFailure(CancelReservation reservation, RuntimeException failure) {
        transactionExecutor.required(() -> {
            PaymentLink link = lockCancelBinding(reservation);
            if (link != null && reservation.nonce().equals(normalize(link.getBankCancelNonce()))) {
                quarantineAmbiguousCancel(link, providerFailureReason(failure));
            }
            return null;
        });
    }

    private void quarantineAmbiguousCancel(PaymentLink link, String reason) {
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setBankReconciliationAttemptedAt(null);
        link.setLastError(limit(BANK_CANCEL_AMBIGUOUS_PREFIX + " " + normalize(reason), 512));
        paymentLinkRepository.save(link);
    }

    private void clearBankCancelAttempt(PaymentLink link) {
        link.setBankCancelNonce(null);
        link.setBankCancelLeaseUntil(null);
    }

    private void clearBankCancelContext(PaymentLink link) {
        clearBankCancelAttempt(link);
        link.setBankCancelOriginStatus(null);
        link.setBankCancelOriginError(null);
    }

    private boolean hasBankCancelReservation(PaymentLink link) {
        return link != null && !normalize(link.getBankCancelNonce()).isBlank();
    }

    /**
     * Merges an explicit Cancel result with webhooks that arrived while the
     * provider request was in flight. A final refund may advance a concurrent
     * confirmation/partial refund, while a delayed less-specific result never
     * overwrites a more advanced refund state.
     */
    private PaymentLinkStatus mergeCancelObservation(
            PaymentLinkStatus snapshot,
            PaymentLinkStatus current,
            PaymentLinkStatus incoming
    ) {
        if (current == incoming) {
            return current;
        }
        if (current == snapshot) {
            return incoming;
        }
        if (REFUND_OR_REVERSAL_BANK_STATUSES.contains(current)) {
            if (incoming == PaymentLinkStatus.CANCELED) {
                return current;
            }
            return isAllowedRefundProgress(current, incoming.name()) ? incoming : current;
        }
        if (CONFIRMED_LIKE_BANK_STATUSES.contains(current)
                && REFUND_OR_REVERSAL_BANK_STATUSES.contains(incoming)) {
            return incoming;
        }
        if (current == PaymentLinkStatus.CANCELED) {
            return current;
        }
        return null;
    }

    /**
     * Recovery for the intentionally conservative no-PaymentId quarantine.
     * The endpoint requires an explicit administrator assertion that the
     * stable T-Bank OrderId was checked and no payment exists.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public AdminPaymentLinkResponse releaseAmbiguousBankInit(
            Long linkId,
            boolean bankPaymentAbsent,
            String note,
            String actor
    ) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        String cleanNote = normalize(note);
        if (!hasOrderBinding(link, orderId)
                || !bankPaymentAbsent
                || cleanNote.isBlank()
                || link.getStatus() != PaymentLinkStatus.NEEDS_RECONCILIATION
                || !normalize(link.getTbankPaymentId()).isBlank()
                || !normalize(link.getLastError()).startsWith(BANK_INIT_AMBIGUOUS_PREFIX)
                || (!normalize(link.getBankInitNonce()).isBlank()
                    && link.getBankInitLeaseUntil() != null
                    && link.getBankInitLeaseUntil().isAfter(LocalDateTime.now()))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Снять блокировку можно только после подтвержденной сверки неоднозначного Init без PaymentId"
            );
        }

        String previousOrderId = normalize(link.getTbankOrderId());
        clearBankInitReservation(link);
        link.setTbankOrderId(null);
        link.setPaymentUrl(null);
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setInitiatedAt(null);
        link.setLastError(limit(
                "bank_init_released_by=" + normalize(actor)
                        + "; checked_order_id=" + previousOrderId
                        + "; note=" + cleanNote,
                512
        ));
        paymentLinkRepository.save(link);
        log.warn(
                "Ambiguous T-Bank Init released after operator verification: linkId={}, orderId={}, actor={}",
                linkId,
                orderId,
                normalize(actor)
        );
        return toAdminResponse(link);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse confirmManual(Long linkId, String confirmedBy) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        transactionExecutor.required(() -> {
            confirmManualLocked(linkId, orderId, confirmedBy);
            return null;
        });
        reconcileContractorPaymentRouteAfterCommit(linkId);
        notifyManualPaymentRecipientAfterCommit(linkId);
        // afterCommit delivery has completed (or durably remained retryable)
        // before the executor returns, so preserve the previous response
        // contract by reading the final notification fields.
        return paymentLinkRepository.findByIdWithOrder(linkId)
                .map(this::toAdminResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AdminPaymentLinkResponse confirmContractorPaymentSource(
            Long linkId,
            long confirmedTotalKopecks,
            LocalDateTime effectiveAt,
            String reason,
            String confirmedBy
    ) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        SourceConfirmationResult result = transactionExecutor.required(() ->
                confirmContractorPaymentSourceLocked(
                        linkId,
                        orderId,
                        confirmedTotalKopecks,
                        effectiveAt,
                        reason,
                        confirmedBy
                )
        );
        // Each competing source is reconciled by its own immutable id. This
        // prevents a late transfer for A from ever confirming active source B.
        result.sourceIds().forEach(this::reconcileContractorPaymentRouteAfterCommit);
        result.recipientNotificationSourceIds().forEach(this::notifyManualPaymentRecipientAfterCommit);
        return paymentLinkRepository.findByIdWithOrder(linkId)
                .map(this::toAdminResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
    }

    private SourceConfirmationResult confirmContractorPaymentSourceLocked(
            Long linkId,
            Long orderId,
            long confirmedTotalKopecks,
            LocalDateTime effectiveAt,
            String reason,
            String confirmedBy
    ) {
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }
        List<PaymentLink> links = paymentLinkRepository.findByOrderIdForUpdate(orderId);
        PaymentLink source = links.stream()
                .filter(link -> Objects.equals(link.getId(), linkId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        validateContractorSourceConfirmation(source, confirmedTotalKopecks, effectiveAt, reason);

        long previousTotal = source.getConfirmedAmountKopecks() == null
                ? 0L
                : Math.max(0L, source.getConfirmedAmountKopecks());
        if (confirmedTotalKopecks < previousTotal) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Подтвержденная сумма не может уменьшаться; возврат отражается отдельной операцией"
            );
        }
        if (confirmedTotalKopecks == previousTotal) {
            return new SourceConfirmationResult(List.of(source.getId()), List.of());
        }

        List<Long> reconciledSourceIds = new java.util.ArrayList<>();
        for (PaymentLink competing : links) {
            if (Objects.equals(competing.getId(), source.getId()) || isClosedWithoutPaymentSource(competing)) {
                continue;
            }
            if (hasStartedBankPayment(competing)
                    || competing.getStatus() == PaymentLinkStatus.MANUAL_REPORTED
                    || PAID_STATUSES.contains(competing.getStatus())
                    || competing.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "У заказа есть другая ссылка с платежным действием; сначала выполните её сверку"
                );
            }
            if (canRetireStaleLink(competing)) {
                competing.setStatus(PaymentLinkStatus.CANCELED);
                competing.setLastError(limit(
                        "Закрыта при подтверждении перевода по источнику " + source.getId(),
                        512
                ));
                paymentLinkRepository.save(competing);
                contractorPaymentLiveRoutingService.releaseClosedPaymentLink(competing);
                reconciledSourceIds.add(competing.getId());
                continue;
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Другая платежная ссылка заказа имеет неоднозначное состояние"
            );
        }

        LocalDateTime observedAt = effectiveAt == null ? LocalDateTime.now() : effectiveAt;
        source.setConfirmedAmountKopecks(confirmedTotalKopecks);
        source.setPaidAt(observedAt);
        source.setManualConfirmedAt(observedAt);
        source.setManualConfirmedBy(limit(confirmedBy, 160));
        source.setReceiptStatus(PaymentReceiptStatus.PENDING);
        source.setStatus(confirmedTotalKopecks == source.getAmountKopecks()
                && currentAmountKopecks(source) == source.getAmountKopecks()
                ? PaymentLinkStatus.CONFIRMED
                : PaymentLinkStatus.AMOUNT_MISMATCH);
        source.setLastError(limit(
                CONTRACTOR_SOURCE_CONFIRMATION_AUDIT_PREFIX
                        + "; total=" + confirmedTotalKopecks
                        + "; confirmed_by=" + limit(confirmedBy, 120)
                        + "; reason=" + normalize(reason),
                512
        ));
        paymentLinkRepository.save(source);
        reconciledSourceIds.add(source.getId());

        if (source.getStatus() == PaymentLinkStatus.CONFIRMED && canApplyOrderPaymentNow(source.getOrder())) {
            try {
                boolean updated = handlePaymentStatusWithoutPrematureRepeat(source.getOrder(), source.getId());
                if (updated) {
                    cancelBadReviewAutoBanAfterCommit(source.getOrder(), "Перевод подтвержден по конкретному счету");
                }
                syncCommonInvoiceOrderPayment(source, "Перевод подтвержден по конкретному счету");
            } catch (Exception exception) {
                throw new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Перевод сохранен не был: не удалось применить полную оплату заказа",
                        exception
                );
            }
        } else if (source.getStatus() == PaymentLinkStatus.CONFIRMED) {
            String sourceAudit = normalize(source.getLastError());
            source.setLastError(limit(
                    PREPAID_WAITING_ORDER_COMPLETION
                            + (sourceAudit.startsWith(CONTRACTOR_SOURCE_CONFIRMATION_AUDIT_PREFIX)
                                ? "; " + sourceAudit
                                : ""),
                    512
            ));
            paymentLinkRepository.save(source);
        }
        List<Long> recipientNotificationSourceIds = source.getStatus() == PaymentLinkStatus.CONFIRMED
                ? List.of(source.getId())
                : List.of();
        return new SourceConfirmationResult(List.copyOf(reconciledSourceIds), recipientNotificationSourceIds);
    }

    private void validateContractorSourceConfirmation(
            PaymentLink source,
            long confirmedTotalKopecks,
            LocalDateTime effectiveAt,
            String reason
    ) {
        if (!isFrozenContractorRoute(source)
                || source.getManualSource() != ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE
                || source.getPaymentMethod() != PaymentMethod.MANUAL_MOBILE_BANK) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Операция доступна только для зафиксированного платежного профиля специалиста или менеджера"
            );
        }
        if (confirmedTotalKopecks <= 0 || confirmedTotalKopecks > source.getAmountKopecks()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Подтвержденная сумма должна быть в пределах счета");
        }
        if (effectiveAt != null && effectiveAt.isAfter(LocalDateTime.now().plusMinutes(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Время поступления не может быть в будущем");
        }
        if (normalize(reason).isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите основание сверки");
        }
        if (REFUND_OR_REVERSAL_BANK_STATUSES.contains(source.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "По источнику уже отражен возврат");
        }
    }

    private boolean isClosedWithoutPaymentSource(PaymentLink link) {
        return link != null && (link.getStatus() == PaymentLinkStatus.CANCELED
                || link.getStatus() == PaymentLinkStatus.EXPIRED
                || link.getStatus() == PaymentLinkStatus.FAILED
                || link.getStatus() == PaymentLinkStatus.REJECTED);
    }

    /**
     * Retires only the selected manual payment instruction after an operator
     * has checked the recipient statement and explicitly asserted that the
     * transfer is absent. This operation deliberately does not mutate the
     * order status and does not apply any payment to a common invoice.
     */
    @Transactional
    public AdminPaymentLinkResponse closeManualAsUnpaid(
            Long linkId,
            boolean recipientStatementChecked,
            boolean paymentAbsent,
            String note,
            String actor,
            Authentication authentication
    ) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        String cleanNote = normalize(note);
        String cleanActor = normalize(actor);
        if (!recipientStatementChecked || !paymentAbsent || cleanNote.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Подтвердите проверку выписки получателя, отсутствие перевода и укажите обязательную заметку"
            );
        }

        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }
        managerAccessService.requireOrderAccess(orderId, authentication);
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(link, orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ платежной ссылки изменился");
        }
        ensureManualPayment(link);
        validateManualUnpaidClosable(link);
        taskReceiptIntegrationService.release(link, "Перевод не поступил");

        link.setStatus(PaymentLinkStatus.CANCELED);
        link.setLastError(limit(
                MANUAL_UNPAID_CLOSED_AUDIT_PREFIX
                        + ": перевод не поступил; checked_by=" + limit(cleanActor.isBlank() ? "admin" : cleanActor, 160)
                        + "; note=" + cleanNote,
                512
        ));
        paymentLinkRepository.save(link);
        reconcileContractorPaymentRouteAfterCommit(link.getId());
        log.warn(
                "Manual payment instruction closed after recipient statement verification: linkId={}, orderId={}, actor={}",
                linkId,
                orderId,
                cleanActor
        );
        return toAdminResponse(link);
    }

    /**
     * The source row is still locked by the payment mutation, while the
     * contractor reconciler starts by taking the same source lock. Run it only
     * after commit so SHADOW and LIVE allocation states are updated without a
     * self-deadlock. The durable PaymentLink state remains available to the
     * periodic claim worker if this best-effort fast path fails.
     */
    private void reconcileContractorPaymentRouteAfterCommit(Long paymentLinkId) {
        if (paymentLinkId == null) {
            return;
        }
        Runnable reconcile = () -> {
            try {
                contractorPaymentShadowService.reconcilePaymentLinkId(paymentLinkId);
            } catch (RuntimeException exception) {
                log.error(
                        "Не удалось сразу сверить назначение платежной ссылки linkId={}, code={}",
                        paymentLinkId,
                        exception.getClass().getSimpleName()
                );
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    reconcile.run();
                }
            });
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            log.warn(
                    "Пропущена немедленная сверка платежной ссылки без transaction synchronization linkId={}",
                    paymentLinkId
            );
            return;
        }
        reconcile.run();
    }

    private void confirmManualLocked(Long linkId, Long orderId, String confirmedBy) {
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        if (!hasOrderBinding(link, orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ платежной ссылки изменился");
        }
        ensureManualPayment(link);
        if (link.getManualSource() == ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Поступление по профилю получателя подтверждается только сверкой конкретного счета"
            );
        }
        if (link.getManualSource() == ManualPaymentSource.MANUAL_TASK
                || actualPaymentAttributionService.actualRecipientAccountingEnabled()) {
            throw ManualPaymentTaskRouteErrors.actualRecipientRequired();
        }
        validateManualConfirmable(link);
        validateAmountCurrentForManualConfirm(link);

        try {
            if (!canApplyOrderPaymentNow(link.getOrder())) {
                markOrderPrepaid(link);
                prepareSuccessNotificationRetry(link);
                paymentLinkRepository.save(link);
                manualPaymentTaskService.completeIfConfirmedTargetReached(link.getManualPaymentTask());
                return;
            }
            boolean updated = handlePaymentStatusWithoutPrematureRepeat(link.getOrder(), link.getId());
            LocalDateTime now = LocalDateTime.now();
            link.setStatus(PaymentLinkStatus.CONFIRMED);
            link.setPaidAt(now);
            link.setManualConfirmedAt(now);
            link.setManualConfirmedBy(limit(confirmedBy, 160));
            link.setConfirmedAmountKopecks(link.getAmountKopecks());
            link.setReceiptStatus(PaymentReceiptStatus.PENDING);
            link.setLastError(null);
            prepareSuccessNotificationRetry(link);
            paymentLinkRepository.save(link);
            manualPaymentTaskService.completeIfConfirmedTargetReached(link.getManualPaymentTask());
            if (updated) {
                cancelBadReviewAutoBanAfterCommit(link.getOrder(), "Ручная оплата подтверждена");
            }
            syncCommonInvoiceOrderPayment(link, "Ручная оплата заказа");
        } catch (Exception e) {
            link.setStatus(PaymentLinkStatus.FAILED);
            link.setLastError("Manual payment transition failed");
            paymentLinkRepository.save(link);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Не удалось подтвердить ручную оплату", e);
        }
    }

    @Transactional
    public AdminPaymentLinkResponse markManualReceipt(Long linkId, String confirmedBy) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        PaymentLink link = findLinkByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        ensureManualPayment(link);
        if (link.getStatus() != PaymentLinkStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Сначала подтвердите ручную оплату");
        }
        if (normalize(link.getManualConfirmedBy()).isBlank()) {
            link.setManualConfirmedBy(limit(confirmedBy, 160));
        }
        link.setReceiptStatus(PaymentReceiptStatus.MARKED);
        link.setLastError(null);
        paymentLinkRepository.save(link);
        return toAdminResponse(link);
    }

    @Transactional
    public AdminPaymentLinkResponse markManualReceiptLegacyNotRequired(Long linkId, String confirmedBy) {
        contractorPaymentTargetAccessPolicy.requireCanManagePaymentLink(linkId);
        PaymentLink link = findLinkByIdForUpdate(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
        ensureManualPayment(link);
        if (link.getStatus() != PaymentLinkStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Статус без чека доступен только для подтвержденной ручной оплаты");
        }
        if (link.getPaidAt() == null || link.getPaidAt().isAfter(LocalDateTime.now().minusDays(30))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Без чека можно закрыть только старую ручную оплату старше 30 дней"
            );
        }
        link.setReceiptStatus(PaymentReceiptStatus.LEGACY_NOT_REQUIRED);
        if (normalize(link.getManualConfirmedBy()).isBlank()) {
            link.setManualConfirmedBy(limit(confirmedBy, 160));
        }
        link.setLastError(null);
        paymentLinkRepository.save(link);
        return toAdminResponse(link);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public PublicPaymentLinkResponse reportManualPayment(String token) {
        PaymentLink link = findPublicLinkForUpdateStrict(token);
        if (isFrozenContractorRoute(link)) {
            contractorPaymentLiveRoutingService.validatePaymentLinkClientReportedRoute(link);
        }
        validatePayable(link, true);
        ensureManualPayment(link);
        validateManualPaymentTargetAvailable(link);
        if (link.getStatus() == PaymentLinkStatus.WAITING_MANUAL_PAYMENT) {
            LocalDateTime now = LocalDateTime.now();
            link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
            link.setManualReportedAt(now);
            if (link.getInitiatedAt() == null) {
                link.setInitiatedAt(now);
            }
            link.setLastError(null);
            paymentLinkRepository.save(link);
            reconcileContractorPaymentRouteAfterCommit(link.getId());
        }
        return toPublicResponse(link);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PublicPaymentInitResponse init(
            String token,
            String email,
            boolean offerConsent,
            boolean privacyConsent,
            boolean receiptConsent,
            String clientIp,
            String userAgent
    ) {
        String cleanEmail = normalizeEmail(email);
        if (cleanEmail.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите e-mail для электронного чека");
        }
        BankInitReservation reservation = reserveBankInitialization(
                token,
                cleanEmail,
                offerConsent,
                privacyConsent,
                receiptConsent,
                null,
                clientIp,
                userAgent,
                BankInitMode.BANK_FORM
        );
        if (reservation.cachedResponse() != null) {
            return reservation.cachedResponse();
        }
        if (reservation.tochkaProfile() != null) {
            return initTochka(reservation);
        }

        TbankInitResponse response;
        try {
            response = tbankClient.init(reservation.runtimeProfile(), new TbankInitCommand(
                    reservation.tbankOrderId(),
                    reservation.amountKopecks(),
                    reservation.description(),
                    reservation.email(),
                    properties.notificationUrl(),
                    properties.successUrl(),
                    properties.failUrl(),
                    OffsetDateTime.now(MOSCOW_ZONE).plus(properties.getRedirectDue())
            ));
        } catch (RuntimeException e) {
            recordAmbiguousBankInitFailure(reservation, e);
            log.warn(
                    "T-Bank Init failed: linkId={}, orderId={}, profile={}, terminal={}, status={}, reason={}",
                    reservation.linkId(),
                    reservation.orderId(),
                    reservation.runtimeProfile().code(),
                    reservation.terminalKey(),
                    e instanceof ResponseStatusException statusException
                            ? statusException.getStatusCode()
                            : HttpStatus.BAD_GATEWAY,
                    providerFailureReason(e)
            );
            throw e;
        }
        return requireSuccessfulBankInit(transactionExecutor.required(() ->
                applyBankInitResponse(reservation, response, false)
        ));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PublicPaymentInitResponse initSbp(
            String token,
            String email,
            boolean offerConsent,
            boolean privacyConsent,
            boolean receiptConsent,
            String sbpBankId,
            String clientIp,
            String userAgent
    ) {
        String cleanEmail = normalizeEmail(email);
        if (cleanEmail.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите e-mail для электронного чека");
        }
        String cleanBankId = normalize(sbpBankId);
        BankInitReservation reservation = reserveBankInitialization(
                token,
                cleanEmail,
                offerConsent,
                privacyConsent,
                receiptConsent,
                cleanBankId,
                clientIp,
                userAgent,
                BankInitMode.SBP_QR
        );
        if (reservation.cachedResponse() != null) {
            return reservation.cachedResponse();
        }
        if (reservation.tochkaProfile() != null) {
            return initTochka(reservation);
        }

        String paymentId = reservation.paymentId();
        String paymentUrl = reservation.paymentUrl();
        if (paymentId.isBlank()) {
            TbankInitResponse response;
            try {
                response = tbankClient.init(reservation.runtimeProfile(), new TbankInitCommand(
                        reservation.tbankOrderId(),
                        reservation.amountKopecks(),
                        reservation.description(),
                        reservation.email(),
                        properties.notificationUrl(),
                        properties.successUrl(),
                        properties.failUrl(),
                        OffsetDateTime.now(MOSCOW_ZONE).plus(properties.getRedirectDue())
                ));
            } catch (RuntimeException e) {
                recordAmbiguousBankInitFailure(reservation, e);
                log.warn(
                        "T-Bank Init before SBP payload failed: linkId={}, orderId={}, profile={}, terminal={}, status={}, reason={}",
                        reservation.linkId(),
                        reservation.orderId(),
                        reservation.runtimeProfile().code(),
                        reservation.terminalKey(),
                        e instanceof ResponseStatusException statusException
                                ? statusException.getStatusCode()
                                : HttpStatus.BAD_GATEWAY,
                        providerFailureReason(e)
                );
                throw e;
            }
            BankInitApplyResult initResult = transactionExecutor.required(() ->
                    applyBankInitResponse(reservation, response, true)
            );
            requireSuccessfulBankInit(initResult);
            paymentId = initResult.paymentId();
            paymentUrl = initResult.paymentUrl();
        }

        TbankGetQrResponse qrResponse;
        try {
            qrResponse = tbankClient.getQr(reservation.runtimeProfile(), new TbankGetQrCommand(
                    paymentId,
                    "PAYLOAD",
                    cleanBankId.isBlank() ? null : cleanBankId
            ));
        } catch (RuntimeException e) {
            recordQrFailure(reservation, paymentId, e);
            log.warn(
                    "T-Bank GetQr failed: linkId={}, orderId={}, paymentId={}, profile={}, terminal={}, status={}, reason={}",
                    reservation.linkId(),
                    reservation.orderId(),
                    maskPaymentId(paymentId),
                    reservation.runtimeProfile().code(),
                    reservation.terminalKey(),
                    e instanceof ResponseStatusException statusException
                            ? statusException.getStatusCode()
                            : HttpStatus.BAD_GATEWAY,
                    providerFailureReason(e)
            );
            throw e;
        }
        String finalPaymentId = paymentId;
        String finalPaymentUrl = paymentUrl;
        return requireSuccessfulBankInit(transactionExecutor.required(() ->
                applyQrResponse(reservation, finalPaymentId, finalPaymentUrl, qrResponse)
        ));
    }

    private PublicPaymentInitResponse initTochka(BankInitReservation reservation) {
        TochkaPaymentMode paymentMode = tochkaMode(reservation.mode());
        CreatePaymentResponse response = null;
        try {
            response = tochkaClient.createPaymentWithReceipt(
                    reservation.tochkaProfile(),
                    new TochkaCreatePaymentCommand(
                            reservation.tbankOrderId(),
                            reservation.amountKopecks(),
                            reservation.description(),
                            reservation.email(),
                            properties.successUrl(),
                            properties.failUrl(),
                            List.of(paymentMode)
                    )
            );
            CreatePaymentResponse providerResponse = response;
            return requireSuccessfulBankInit(transactionExecutor.required(() ->
                    applyTochkaBankInitResponse(reservation, providerResponse, paymentMode)
            ));
        } catch (RuntimeException failure) {
            String operationId = response == null || response.data() == null
                    ? ""
                    : normalize(response.data().operationId());
            recordTochkaBankInitFailure(reservation, operationId, failure);
            log.warn(
                    "Tochka payment-link create failed: linkId={}, orderId={}, profile={}, merchant={}, mode={}, status={}, reason={}",
                    reservation.linkId(),
                    reservation.orderId(),
                    reservation.tochkaProfile().code(),
                    maskPaymentId(reservation.terminalKey()),
                    paymentMode.code(),
                    failure instanceof ResponseStatusException statusException
                            ? statusException.getStatusCode()
                            : HttpStatus.BAD_GATEWAY,
                    tochkaProviderFailureReason(failure)
            );
            throw failure;
        }
    }

    private BankInitApplyResult applyTochkaBankInitResponse(
            BankInitReservation reservation,
            CreatePaymentResponse response,
            TochkaPaymentMode paymentMode
    ) {
        PaymentLink link = lockBankInitReservation(reservation);
        if (link == null) {
            return BankInitApplyResult.error(
                    HttpStatus.CONFLICT,
                    "Платежная ссылка изменилась во время инициализации в Точке"
            );
        }
        String operationId = response == null || response.data() == null
                ? ""
                : normalize(response.data().operationId());
        if (!reservation.nonce().equals(normalize(link.getBankInitNonce()))) {
            if (normalize(link.getTbankPaymentId()).isBlank() && !operationId.isBlank()) {
                quarantineAmbiguousBankInit(link, operationId, "stale_tochka_create_response");
            }
            return BankInitApplyResult.error(
                    HttpStatus.CONFLICT,
                    "Получен устаревший ответ Точки; платеж отправлен на сверку"
            );
        }
        if (!canApplyBankInitResponseTo(link.getStatus())) {
            quarantineAmbiguousBankInit(link, operationId, "link_retired_while_tochka_create_in_flight");
            return BankInitApplyResult.error(
                    HttpStatus.CONFLICT,
                    "Платежная ссылка закрылась во время обращения в Точку; платеж отправлен на сверку"
            );
        }

        ExpectedPayment expected = new ExpectedPayment(
                operationId,
                reservation.tbankOrderId(),
                reservation.tochkaProfile().customerCode(),
                reservation.tochkaProfile().merchantId(),
                reservation.amountKopecks(),
                paymentMode
        );
        MappedPayment mapped = tochkaPaymentOperationMapper.map(response, expected, false);
        if (mapped.status() != PaymentLinkStatus.INITIATED
                || mapped.paymentMethod() != reservation.mode().paymentMethod()) {
            quarantineAmbiguousBankInit(link, operationId, "unexpected_tochka_create_state");
            return BankInitApplyResult.error(
                    HttpStatus.BAD_GATEWAY,
                    "Точка вернула неподдерживаемое состояние созданного платежа"
            );
        }

        String paymentUrl;
        try {
            paymentUrl = PaymentUrlPolicy.require(
                    response.data().paymentLink(),
                    PaymentUrlPolicy.Purpose.TOCHKA_PAYMENT,
                    HttpStatus.BAD_GATEWAY,
                    "Точка вернула недопустимую ссылку оплаты"
            );
        } catch (ResponseStatusException exception) {
            quarantineAmbiguousBankInit(
                    link,
                    operationId,
                    "unsafe_tochka_payment_url: " + normalize(exception.getReason())
            );
            return BankInitApplyResult.error(HttpStatus.BAD_GATEWAY, normalize(exception.getReason()));
        }

        String currentPaymentId = normalize(link.getTbankPaymentId());
        if (!currentPaymentId.isBlank() && !currentPaymentId.equals(operationId)) {
            quarantineAmbiguousBankInit(link, currentPaymentId, "tochka_operation_binding_changed");
            return BankInitApplyResult.error(
                    HttpStatus.CONFLICT,
                    "Идентификатор операции Точки изменился во время инициализации"
            );
        }
        BankInitApplyResult invalidated = rejectLateBankInitResultIfOrderChanged(
                link,
                operationId,
                "tochka_create_response"
        );
        if (invalidated != null) {
            return invalidated;
        }

        PaymentLinkStatus statusBeforeApply = link.getStatus();
        link.setTbankPaymentId(operationId);
        link.setTbankTerminalKey(reservation.tochkaProfile().merchantId());
        link.setPaymentUrl(paymentUrl);
        link.setPaymentMethod(mapped.paymentMethod());
        link.setProviderTerminalStatus(mapped.providerStatus());
        link.setSbpQrPayload(null);
        link.setSbpQrImage(null);
        link.setSbpQrDataType(null);
        link.setSbpQrCreatedAt(null);
        if (statusBeforeApply == PaymentLinkStatus.CREATED
                || statusBeforeApply == PaymentLinkStatus.INITIATED) {
            link.setStatus(mapped.status());
        }
        if (link.getInitiatedAt() == null) {
            link.setInitiatedAt(LocalDateTime.now());
        }
        if (!isBankInitBusinessStateAuthoritative(statusBeforeApply)) {
            link.setLastError(null);
        }
        clearBankInitReservation(link);
        paymentLinkRepository.save(link);
        return BankInitApplyResult.success(
                new PublicPaymentInitResponse(
                        paymentUrl,
                        operationId,
                        link.getStatus().name(),
                        mapped.paymentMethod().name(),
                        null,
                        null
                ),
                operationId,
                paymentUrl
        );
    }

    private BankInitReservation reserveBankInitialization(
            String token,
            String email,
            boolean offerConsent,
            boolean privacyConsent,
            boolean receiptConsent,
            String bankId,
            String clientIp,
            String userAgent,
            BankInitMode mode
    ) {
        validateConsents(offerConsent, privacyConsent, receiptConsent);
        PaymentLink snapshot = findPublicLink(token);
        Long observedOrderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        return transactionExecutor.requiredNoRollback(() -> reserveBankInitializationLocked(
                observedOrderId,
                token,
                email,
                bankId,
                clientIp,
                userAgent,
                mode
        ));
    }

    private BankInitReservation reserveBankInitializationLocked(
            Long observedOrderId,
            String token,
            String email,
            String bankId,
            String clientIp,
            String userAgent,
            BankInitMode mode
    ) {
        if (observedOrderId == null || orderRepository.findByIdForCounterUpdate(observedOrderId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ платежной ссылки не найден");
        }

        // The order lock serializes this check with common-invoice attachment.
        // A disclosed legacy token must not be able to create a second bank
        // payment after the order has moved under one common payment route.
        ensureOrderNotCoveredByActiveCommonInvoice(observedOrderId);

        PaymentLink source = findPublicLinkForUpdate(token);
        if (!hasOrderBinding(source, observedOrderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платежная ссылка изменилась; повторите запрос");
        }
        PaymentLink resolved = resolveReplacementPublicLink(source, LocalDateTime.now(), true);
        PaymentLink link = sameLinkId(source, resolved)
                ? source
                : lockResolvedPublicLink(resolved);
        if (!hasOrderBinding(link, observedOrderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платежная ссылка изменилась; повторите запрос");
        }

        LocalDateTime now = LocalDateTime.now();
        ensureNoCompetingBankPaymentForInit(
                link,
                paymentLinkRepository.findByOrderIdForUpdate(observedOrderId),
                now
        );
        handleExistingBankInitReservationBeforePayableValidation(link, now);
        validatePayable(link);
        validateTbankPayment(link);
        PaymentProfile profile = ensurePaymentProfile(link);
        TochkaPaymentProfile tochkaProfile = resolveActivatedTochkaProfile(profile);
        TbankPaymentProfile runtimeProfile = tochkaProfile == null
                ? normalize(link.getTbankPaymentId()).isBlank()
                    ? paymentProfileService.toRuntime(profile)
                    : runtimeProfileForLink(profile, link)
                : null;
        if (tochkaProfile != null) {
            requireTochkaModeAllowed(tochkaProfile, mode);
        }
        if (tochkaProfile != null
                && mode == BankInitMode.SBP_QR
                && !normalize(bankId).isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Для платежной ссылки Точки нельзя выбирать банк СБП заранее"
            );
        }

        rejectUnsafeCachedBankTargets(link, mode, tochkaProfile != null);
        PublicPaymentInitResponse cached = cachedBankInitResponse(
                link,
                bankId,
                clientIp,
                userAgent,
                mode,
                tochkaProfile != null
        );
        if (cached != null) {
            return bankInitReservation(
                    link,
                    runtimeProfile,
                    tochkaProfile,
                    email,
                    bankId,
                    mode,
                    null,
                    cached
            );
        }

        link.setPayerEmail(email);
        applyConsentTrace(link, clientIp, userAgent);
        if (normalize(link.getTbankOrderId()).isBlank()) {
            link.setTbankOrderId(tbankOrderId(link));
        }
        link.setTbankTerminalKey(tochkaProfile == null
                ? runtimeProfile.terminalKey()
                : tochkaProfile.merchantId());
        if (tochkaProfile != null) {
            // The provider POST can succeed even when the client times out. Persist the
            // requested mode before that call so paymentLinkId recovery can validate the
            // recovered operation without guessing card versus SBP.
            link.setPaymentMethod(mode.paymentMethod());
            // The link may have existed for weeks before the customer pressed Pay. Recovery
            // must search around this POST attempt, not around PaymentLink.createdAt.
            link.setInitiatedAt(now);
        }
        String nonce = UUID.randomUUID().toString();
        link.setBankInitNonce(nonce);
        link.setBankInitLeaseUntil(now.plus(BANK_INIT_LEASE));
        paymentLinkRepository.save(link);
        return bankInitReservation(
                link,
                runtimeProfile,
                tochkaProfile,
                email,
                bankId,
                mode,
                nonce,
                null
        );
    }

    private void handleExistingBankInitReservationBeforePayableValidation(
            PaymentLink link,
            LocalDateTime now
    ) {
        BankInitReservationRecovery recovery = recoverExpiredBankInitReservationLocked(
                link,
                now,
                "public_retry"
        );
        if (recovery == BankInitReservationRecovery.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Инициализация платежа уже выполняется. Повторите запрос через несколько секунд."
            );
        }
        if (recovery == BankInitReservationRecovery.QUARANTINED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Результат предыдущей инициализации неизвестен. Платеж требует сверки администратором."
            );
        }
    }

    private void recoverOrderBankInitReservationsBeforeCreation(
            List<PaymentLink> orderLinks,
            LocalDateTime now
    ) {
        boolean quarantined = false;
        for (PaymentLink link : orderLinks == null ? List.<PaymentLink>of() : orderLinks) {
            BankInitReservationRecovery recovery = recoverExpiredBankInitReservationLocked(
                    link,
                    now,
                    "manager_create"
            );
            if (recovery == BankInitReservationRecovery.ACTIVE) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Инициализация предыдущего платежа еще выполняется. Новый счет заблокирован."
                );
            }
            quarantined |= recovery == BankInitReservationRecovery.QUARANTINED;
        }
        if (quarantined) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Предыдущая инициализация платежа требует сверки. Новый счет заблокирован."
            );
        }
    }

    private void ensureNoCompetingBankPaymentForInit(
            PaymentLink current,
            List<PaymentLink> orderLinks,
            LocalDateTime now
    ) {
        boolean quarantined = false;
        List<PaymentLink> safeLinks = orderLinks == null ? List.of() : orderLinks;
        for (PaymentLink link : safeLinks) {
            BankInitReservationRecovery recovery = recoverExpiredBankInitReservationLocked(
                    link,
                    now,
                    "public_order_guard"
            );
            if (recovery == BankInitReservationRecovery.ACTIVE) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Инициализация платежа по заказу уже выполняется"
                );
            }
            quarantined |= recovery == BankInitReservationRecovery.QUARANTINED;
        }
        if (quarantined) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Предыдущий платеж по заказу требует сверки администратором"
            );
        }
        boolean competingPayment = safeLinks.stream()
                .filter(link -> !sameLinkId(current, link))
                .anyMatch(this::blocksCreationOfAnotherBankPayment);
        if (competingPayment) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "По заказу уже существует другой банковский платеж"
            );
        }
    }

    private BankInitReservationRecovery recoverExpiredBankInitReservationLocked(
            PaymentLink link,
            LocalDateTime now,
            String source
    ) {
        if (!hasBankInitReservation(link)) {
            return BankInitReservationRecovery.NONE;
        }
        if (link.getBankInitLeaseUntil() != null && link.getBankInitLeaseUntil().isAfter(now)) {
            return BankInitReservationRecovery.ACTIVE;
        }

        boolean missingPaymentId = normalize(link.getTbankPaymentId()).isBlank();
        boolean expired = link.getExpiresAt() != null && link.getExpiresAt().isBefore(now);
        boolean amountChanged = isAmountChanged(link);
        if (missingPaymentId && isTochkaPaymentLink(link)) {
            if (isBankInitBusinessStateAuthoritative(link.getStatus())) {
                clearBankInitReservation(link);
                paymentLinkRepository.save(link);
                return BankInitReservationRecovery.RETRYABLE_RECOVERED;
            }
            // Do not clear the reservation: a successful POST with a lost response must be
            // recovered by the scheduler using the stable paymentLinkId. Public/manager
            // transactions intentionally do not perform provider I/O.
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
            link.setPaymentUrl(null);
            link.setLastError(limit(
                    BANK_INIT_AMBIGUOUS_PREFIX
                            + " tochka_create_requires_get_recovery; source=" + normalize(source),
                    512
            ));
            paymentLinkRepository.save(link);
            return BankInitReservationRecovery.QUARANTINED;
        }
        if (missingPaymentId || expired || amountChanged) {
            String reason = missingPaymentId
                    ? "reservation_expired_without_provider_result"
                    : expired
                            ? "reservation_expired_after_link_deadline"
                            : "reservation_expired_after_amount_change";
            quarantineAmbiguousBankInit(
                    link,
                    link.getTbankPaymentId(),
                    reason + "; source=" + normalize(source)
            );
            return BankInitReservationRecovery.QUARANTINED;
        }

        // Init already supplied a PaymentId and only a follow-up operation
        // (for example GetQr) was interrupted. Retrying that follow-up on the
        // same immutable payment binding is safe.
        clearBankInitReservation(link);
        paymentLinkRepository.save(link);
        return BankInitReservationRecovery.RETRYABLE_RECOVERED;
    }

    private boolean blocksCreationOfAnotherBankPayment(PaymentLink link) {
        if (link == null) {
            return false;
        }
        if (hasBankInitReservation(link)
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null) {
            return true;
        }
        if (link.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION) {
            return true;
        }
        if (normalize(link.getTbankPaymentId()).isBlank()) {
            return false;
        }
        return switch (link.getStatus()) {
            case REJECTED, REVERSED, REFUNDED -> false;
            case CANCELED, EXPIRED -> !normalize(link.getLastError()).isBlank();
            default -> true;
        };
    }

    private boolean hasCompetingBlockingPayment(PaymentLink current, List<PaymentLink> orderLinks) {
        return (orderLinks == null ? List.<PaymentLink>of() : orderLinks).stream()
                .filter(link -> !sameLinkId(current, link))
                .anyMatch(this::blocksCreationOfAnotherBankPayment);
    }

    private void rejectUnsafeCachedBankTargets(
            PaymentLink link,
            BankInitMode mode,
            boolean tochkaProvider
    ) {
        PaymentUrlPolicy.Purpose paymentUrlPurpose = tochkaProvider
                ? PaymentUrlPolicy.Purpose.TOCHKA_PAYMENT
                : PaymentUrlPolicy.Purpose.TBANK_PAYMENT;
        boolean unsafeCachedPaymentUrl = PaymentUrlPolicy.isUnsafeConfigured(
                link.getPaymentUrl(),
                paymentUrlPurpose
        );
        boolean missingCachedPaymentUrl = (tochkaProvider || mode == BankInitMode.BANK_FORM)
                && link.getStatus() == PaymentLinkStatus.INITIATED
                && !normalize(link.getTbankPaymentId()).isBlank()
                && PaymentUrlPolicy.safe(link.getPaymentUrl(), paymentUrlPurpose).isBlank();
        if (unsafeCachedPaymentUrl || missingCachedPaymentUrl) {
            quarantineUnsafeProviderTarget(
                    link,
                    mode.paymentMethod(),
                    tochkaProvider
                            ? "unsafe_cached_tochka_payment_url"
                            : "unsafe_cached_tbank_payment_url",
                    tochkaProvider
                            ? "Сохраненная ссылка Точки отсутствует или имеет недопустимый формат"
                            : "Сохраненная резервная ссылка Т-Банка отсутствует или имеет недопустимый формат"
            );
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    tochkaProvider
                            ? "Сохраненная ссылка Точки отсутствует или имеет недопустимый формат"
                            : "Сохраненная резервная ссылка Т-Банка отсутствует или имеет недопустимый формат"
            );
        }
        if (!tochkaProvider && mode == BankInitMode.SBP_QR && PaymentUrlPolicy.isUnsafeConfigured(
                link.getSbpQrPayload(),
                PaymentUrlPolicy.Purpose.SBP_PAYLOAD
        )) {
            quarantineUnsafeProviderTarget(
                    link,
                    PaymentMethod.SBP_QR,
                    "unsafe_cached_tbank_sbp_payload",
                    "Сохраненная ссылка СБП имеет недопустимый формат"
            );
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Сохраненная ссылка СБП имеет недопустимый формат");
        }
    }

    private PublicPaymentInitResponse cachedBankInitResponse(
            PaymentLink link,
            String bankId,
            String clientIp,
            String userAgent,
            BankInitMode mode,
            boolean tochkaProvider
    ) {
        if (tochkaProvider) {
            return cachedTochkaBankInitResponse(link, bankId, clientIp, userAgent, mode);
        }
        if (mode == BankInitMode.BANK_FORM
                && !normalize(link.getPaymentUrl()).isBlank()
                && link.getStatus() == PaymentLinkStatus.INITIATED) {
            String paymentUrl = PaymentUrlPolicy.require(
                    link.getPaymentUrl(),
                    PaymentUrlPolicy.Purpose.TBANK_PAYMENT,
                    HttpStatus.BAD_GATEWAY,
                    "Сохраненная ссылка Т-Банка имеет недопустимый формат"
            );
            applyConsentTrace(link, clientIp, userAgent);
            link.setPaymentMethod(PaymentMethod.BANK_FORM);
            paymentLinkRepository.save(link);
            return new PublicPaymentInitResponse(paymentUrl, link.getTbankPaymentId(), link.getStatus().name());
        }
        if (mode == BankInitMode.SBP_QR
                && link.getPaymentMethod() == PaymentMethod.SBP_QR
                && !normalize(link.getSbpQrPayload()).isBlank()
                && PaymentUrlPolicy.isGenericSbpPayload(link.getSbpQrPayload())
                && normalize(bankId).isBlank()
                && link.getStatus() == PaymentLinkStatus.INITIATED) {
            String paymentUrl = PaymentUrlPolicy.optional(
                    link.getPaymentUrl(),
                    PaymentUrlPolicy.Purpose.TBANK_PAYMENT,
                    HttpStatus.BAD_GATEWAY,
                    "Сохраненная резервная ссылка Т-Банка имеет недопустимый формат"
            );
            String qrPayload = PaymentUrlPolicy.require(
                    link.getSbpQrPayload(),
                    PaymentUrlPolicy.Purpose.SBP_PAYLOAD,
                    HttpStatus.BAD_GATEWAY,
                    "Сохраненная ссылка СБП имеет недопустимый формат"
            );
            applyConsentTrace(link, clientIp, userAgent);
            paymentLinkRepository.save(link);
            return new PublicPaymentInitResponse(
                    paymentUrl,
                    link.getTbankPaymentId(),
                    link.getStatus().name(),
                    PaymentMethod.SBP_QR.name(),
                    qrPayload,
                    null
            );
        }
        return null;
    }

    private PublicPaymentInitResponse cachedTochkaBankInitResponse(
            PaymentLink link,
            String bankId,
            String clientIp,
            String userAgent,
            BankInitMode mode
    ) {
        if (link.getStatus() != PaymentLinkStatus.INITIATED
                || normalize(link.getTbankPaymentId()).isBlank()
                || normalize(link.getPaymentUrl()).isBlank()) {
            return null;
        }
        if (mode == BankInitMode.SBP_QR && !normalize(bankId).isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Для платежной ссылки Точки нельзя выбирать банк СБП заранее"
            );
        }
        if (link.getPaymentMethod() != mode.paymentMethod()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Платежная ссылка Точки уже создана для другого способа оплаты"
            );
        }
        String paymentUrl = PaymentUrlPolicy.require(
                link.getPaymentUrl(),
                PaymentUrlPolicy.Purpose.TOCHKA_PAYMENT,
                HttpStatus.BAD_GATEWAY,
                "Сохраненная ссылка Точки имеет недопустимый формат"
        );
        applyConsentTrace(link, clientIp, userAgent);
        paymentLinkRepository.save(link);
        return new PublicPaymentInitResponse(
                paymentUrl,
                link.getTbankPaymentId(),
                link.getStatus().name(),
                mode.paymentMethod().name(),
                null,
                null
        );
    }

    private BankInitReservation bankInitReservation(
            PaymentLink link,
            TbankPaymentProfile runtimeProfile,
            TochkaPaymentProfile tochkaProfile,
            String email,
            String bankId,
            BankInitMode mode,
            String nonce,
            PublicPaymentInitResponse cachedResponse
    ) {
        return new BankInitReservation(
                link.getId(),
                link.getOrder() == null ? null : link.getOrder().getId(),
                normalize(link.getToken()),
                nonce,
                normalize(link.getTbankOrderId()),
                normalize(link.getTbankPaymentId()),
                normalize(link.getPaymentUrl()),
                link.getAmountKopecks(),
                normalize(link.getDescription()),
                email,
                normalize(bankId),
                normalize(tochkaProfile == null
                        ? runtimeProfile.terminalKey()
                        : tochkaProfile.merchantId()),
                runtimeProfile,
                tochkaProfile,
                mode,
                cachedResponse
        );
    }

    private BankInitApplyResult applyBankInitResponse(
            BankInitReservation reservation,
            TbankInitResponse response,
            boolean keepLeaseForQr
    ) {
        PaymentLink link = lockBankInitReservation(reservation);
        if (link == null) {
            return BankInitApplyResult.error(HttpStatus.CONFLICT, "Платежная ссылка изменилась во время инициализации");
        }
        String responsePaymentId = normalize(response == null ? null : response.paymentId());
        if (!reservation.nonce().equals(normalize(link.getBankInitNonce()))) {
            if (normalize(link.getTbankPaymentId()).isBlank() && !responsePaymentId.isBlank()) {
                quarantineAmbiguousBankInit(link, responsePaymentId, "stale_init_response");
            }
            return BankInitApplyResult.error(
                    HttpStatus.CONFLICT,
                    "Получен устаревший ответ банка; платеж отправлен на сверку"
            );
        }
        if (!canApplyBankInitResponseTo(link.getStatus())) {
            quarantineAmbiguousBankInit(link, responsePaymentId, "link_retired_while_init_in_flight");
            return BankInitApplyResult.error(
                    HttpStatus.CONFLICT,
                    "Платежная ссылка закрылась во время инициализации; платеж отправлен на сверку"
            );
        }

        if (!consistentInitResponse(reservation, response) || responsePaymentId.isBlank()) {
            quarantineAmbiguousBankInit(link, responsePaymentId, "inconsistent_provider_response");
            return BankInitApplyResult.error(HttpStatus.BAD_GATEWAY, "Т-Банк вернул несогласованный ответ Init");
        }

        String paymentUrl;
        try {
            paymentUrl = reservation.mode() == BankInitMode.BANK_FORM
                    ? PaymentUrlPolicy.require(
                            response.paymentUrl(),
                            PaymentUrlPolicy.Purpose.TBANK_PAYMENT,
                            HttpStatus.BAD_GATEWAY,
                            "Т-Банк вернул недопустимую ссылку оплаты"
                    )
                    : PaymentUrlPolicy.optional(
                            response.paymentUrl(),
                            PaymentUrlPolicy.Purpose.TBANK_PAYMENT,
                            HttpStatus.BAD_GATEWAY,
                            "Т-Банк вернул недопустимую резервную ссылку оплаты"
                    );
        } catch (ResponseStatusException e) {
            boolean quarantined = quarantineAmbiguousBankInit(
                    link,
                    responsePaymentId,
                    "unsafe_tbank_payment_url: " + normalize(e.getReason())
            );
            if (quarantined) {
                link.setPaymentMethod(reservation.mode().paymentMethod());
                link.setPaymentUrl(null);
                link.setLastError(limit("unsafe_tbank_payment_url: " + normalize(e.getReason()), 512));
                paymentLinkRepository.save(link);
            }
            return BankInitApplyResult.error(HttpStatus.BAD_GATEWAY, normalize(e.getReason()));
        }

        String currentPaymentId = normalize(link.getTbankPaymentId());
        if (!currentPaymentId.isBlank() && !currentPaymentId.equals(responsePaymentId)) {
            quarantineAmbiguousBankInit(link, currentPaymentId, "provider_payment_binding_changed");
            return BankInitApplyResult.error(HttpStatus.CONFLICT, "PaymentId изменился во время инициализации");
        }
        BankInitApplyResult invalidated = rejectLateBankInitResultIfOrderChanged(
                link,
                responsePaymentId,
                "init_response"
        );
        if (invalidated != null) {
            return invalidated;
        }
        PaymentLinkStatus statusBeforeApply = link.getStatus();
        link.setTbankPaymentId(responsePaymentId);
        link.setPaymentUrl(paymentUrl);
        link.setPaymentMethod(reservation.mode().paymentMethod());
        if (link.getStatus() == PaymentLinkStatus.CREATED) {
            link.setStatus(PaymentLinkStatus.INITIATED);
        }
        if (link.getInitiatedAt() == null) {
            link.setInitiatedAt(LocalDateTime.now());
        }
        if (!isBankInitBusinessStateAuthoritative(statusBeforeApply)) {
            link.setLastError(null);
        }
        if (keepLeaseForQr) {
            link.setBankInitLeaseUntil(LocalDateTime.now().plus(BANK_INIT_LEASE));
        } else {
            clearBankInitReservation(link);
        }
        paymentLinkRepository.save(link);
        PublicPaymentInitResponse publicResponse = keepLeaseForQr
                ? null
                : new PublicPaymentInitResponse(paymentUrl, responsePaymentId, link.getStatus().name());
        return BankInitApplyResult.success(publicResponse, responsePaymentId, paymentUrl);
    }

    private BankInitApplyResult applyQrResponse(
            BankInitReservation reservation,
            String paymentId,
            String paymentUrl,
            TbankGetQrResponse response
    ) {
        PaymentLink link = lockBankInitReservation(reservation);
        if (link == null
                || !reservation.nonce().equals(normalize(link.getBankInitNonce()))
                || !normalize(link.getTbankPaymentId()).equals(normalize(paymentId))) {
            return BankInitApplyResult.error(HttpStatus.CONFLICT, "Платеж изменился во время получения СБП-ссылки");
        }

        String responseTerminal = normalize(response == null ? null : response.terminalKey());
        String responsePaymentId = normalize(response == null ? null : response.paymentId());
        String responseErrorCode = normalize(response == null ? null : response.errorCode());
        if (response == null
                || !response.success()
                || (!responseErrorCode.isBlank() && !"0".equals(responseErrorCode))
                || (!responseTerminal.isBlank() && !responseTerminal.equals(reservation.terminalKey()))
                || (!responsePaymentId.isBlank() && !responsePaymentId.equals(normalize(paymentId)))) {
            quarantineAmbiguousBankInit(link, paymentId, "inconsistent_get_qr_response");
            return BankInitApplyResult.error(HttpStatus.BAD_GATEWAY, "Т-Банк вернул несогласованный ответ GetQr");
        }

        String qrPayload = normalize(response == null ? null : response.data());
        try {
            qrPayload = PaymentUrlPolicy.require(
                    qrPayload,
                    PaymentUrlPolicy.Purpose.SBP_PAYLOAD,
                    HttpStatus.BAD_GATEWAY,
                    qrPayload.isBlank() ? "Т-Банк не вернул ссылку СБП" : "Т-Банк вернул недопустимую ссылку СБП"
            );
            paymentUrl = PaymentUrlPolicy.optional(
                    paymentUrl,
                    PaymentUrlPolicy.Purpose.TBANK_PAYMENT,
                    HttpStatus.BAD_GATEWAY,
                    "Т-Банк вернул недопустимую резервную ссылку оплаты"
            );
        } catch (ResponseStatusException e) {
            boolean quarantined = quarantineAmbiguousBankInit(
                    link,
                    paymentId,
                    "unsafe_tbank_sbp_payload: " + normalize(e.getReason())
            );
            if (quarantined) {
                link.setPaymentMethod(PaymentMethod.SBP_QR);
                link.setSbpQrPayload(null);
                link.setSbpQrImage(null);
                link.setSbpQrDataType(null);
                link.setSbpQrCreatedAt(null);
                link.setLastError(limit("unsafe_tbank_sbp_payload: " + normalize(e.getReason()), 512));
                paymentLinkRepository.save(link);
            }
            return BankInitApplyResult.error(HttpStatus.BAD_GATEWAY, normalize(e.getReason()));
        }

        BankInitApplyResult invalidated = rejectLateBankInitResultIfOrderChanged(
                link,
                paymentId,
                "get_qr_response"
        );
        if (invalidated != null) {
            return invalidated;
        }
        PaymentLinkStatus statusBeforeApply = link.getStatus();
        if (statusBeforeApply == PaymentLinkStatus.CREATED) {
            link.setStatus(PaymentLinkStatus.INITIATED);
        }
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankTerminalKey(reservation.terminalKey());
        link.setPaymentUrl(paymentUrl);
        link.setSbpQrImage(null);
        link.setSbpQrPayload(qrPayload);
        link.setSbpQrDataType("PAYLOAD");
        link.setSbpQrCreatedAt(LocalDateTime.now());
        if (!isBankInitBusinessStateAuthoritative(statusBeforeApply)) {
            link.setLastError(null);
        }
        clearBankInitReservation(link);
        paymentLinkRepository.save(link);
        return BankInitApplyResult.success(
                new PublicPaymentInitResponse(
                        paymentUrl,
                        paymentId,
                        link.getStatus().name(),
                        PaymentMethod.SBP_QR.name(),
                        qrPayload,
                        null
                ),
                paymentId,
                paymentUrl
        );
    }

    private BankInitApplyResult rejectLateBankInitResultIfOrderChanged(
            PaymentLink link,
            String paymentId,
            String phase
    ) {
        boolean expired = link.getExpiresAt() != null && link.getExpiresAt().isBefore(LocalDateTime.now());
        boolean amountChanged = isAmountChanged(link);
        ResponseStatusException settledOrder = null;
        if (!isSameConfirmedBankPayment(link, paymentId)) {
            try {
                orderPaymentIntegrityService.assertPaymentCycleAllowed(link.getOrder());
            } catch (ResponseStatusException conflict) {
                settledOrder = conflict;
            }
        }
        if (!expired && !amountChanged && settledOrder == null) {
            return null;
        }
        String reason = expired
                ? "link_expired_during_" + normalize(phase)
                : amountChanged
                    ? "order_amount_changed_during_" + normalize(phase)
                    : "order_settled_during_" + normalize(phase);
        quarantineAmbiguousBankInit(link, paymentId, reason);
        return BankInitApplyResult.error(
                HttpStatus.CONFLICT,
                expired
                        ? "Срок платежной ссылки истек во время обращения к банку; платеж отправлен на сверку"
                        : amountChanged
                            ? "Сумма заказа изменилась во время обращения к банку; платеж отправлен на сверку"
                : "Заказ был оплачен во время обращения к банку; новый платеж отправлен на сверку"
        );
    }

    /**
     * A verified webhook may confirm this exact payment before the synchronous
     * Init response reaches us. In that case the order is already settled by
     * this link, so the generic order-cycle guard must not misclassify the
     * matching response as a competing late payment.
     */
    private boolean isSameConfirmedBankPayment(PaymentLink link, String paymentId) {
        if (link == null || link.getStatus() != PaymentLinkStatus.CONFIRMED) {
            return false;
        }
        String currentPaymentId = normalize(link.getTbankPaymentId());
        return !currentPaymentId.isBlank() && currentPaymentId.equals(normalize(paymentId));
    }

    private PaymentLink lockBankInitReservation(BankInitReservation reservation) {
        if (reservation == null
                || reservation.orderId() == null
                || orderRepository.findByIdForCounterUpdate(reservation.orderId()).isEmpty()) {
            return null;
        }
        PaymentLink link = reservation.linkId() == null
                ? findPublicLinkForUpdate(reservation.token())
                : paymentLinkRepository.findByIdForUpdate(reservation.linkId()).orElse(null);
        if (!hasOrderBinding(link, reservation.orderId())
                || link.getAmountKopecks() != reservation.amountKopecks()
                || !normalize(link.getToken()).equals(reservation.token())
                || !normalize(link.getTbankOrderId()).equals(reservation.tbankOrderId())
                || !normalize(link.getTbankTerminalKey()).equals(reservation.terminalKey())) {
            return null;
        }
        return link;
    }

    private boolean consistentInitResponse(BankInitReservation reservation, TbankInitResponse response) {
        if (response == null) {
            return false;
        }
        String responseOrderId = normalize(response.orderId());
        String responseTerminal = normalize(response.terminalKey());
        return (responseOrderId.isBlank() || responseOrderId.equals(reservation.tbankOrderId()))
                && (responseTerminal.isBlank() || responseTerminal.equals(reservation.terminalKey()))
                && (response.amount() == null || response.amount() == reservation.amountKopecks());
    }

    private void recordAmbiguousBankInitFailure(BankInitReservation reservation, RuntimeException failure) {
        transactionExecutor.required(() -> {
            PaymentLink link = lockBankInitReservation(reservation);
            if (link != null && reservation.nonce().equals(normalize(link.getBankInitNonce()))) {
                quarantineAmbiguousBankInit(link, null, providerFailureReason(failure));
            }
            return null;
        });
    }

    private void recordTochkaBankInitFailure(
            BankInitReservation reservation,
            String observedOperationId,
            RuntimeException failure
    ) {
        transactionExecutor.required(() -> {
            PaymentLink link = lockBankInitReservation(reservation);
            if (link == null || !reservation.nonce().equals(normalize(link.getBankInitNonce()))) {
                return null;
            }
            boolean outcomeUnknown = !normalize(observedOperationId).isBlank()
                    || !(failure instanceof TochkaProviderException providerFailure)
                    || providerFailure.isOutcomeUnknown();
            if (outcomeUnknown) {
                // Never bind the operation id from a failed/invalid create response. The
                // stable merchant-generated paymentLinkId is the only trustworthy recovery
                // key. Keep the durable reservation so the scheduler can perform GET-list
                // recovery and, critically, never repeat the POST.
                if (isBankInitBusinessStateAuthoritative(link.getStatus())) {
                    // A concurrent verified observation (typically APPROVED) won the race.
                    // Never regress a paid/refunded/closed state to reconciliation merely
                    // because the original HTTP client did not receive its create response.
                    clearBankInitReservation(link);
                } else {
                    link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
                    link.setPaymentUrl(null);
                    link.setLastError(limit(
                            BANK_INIT_AMBIGUOUS_PREFIX + " tochka_create_failed: "
                                    + tochkaProviderFailureReason(failure),
                            512
                    ));
                    if (link.getBankInitLeaseUntil() == null) {
                        link.setBankInitLeaseUntil(LocalDateTime.now().plus(BANK_INIT_LEASE));
                    }
                }
                paymentLinkRepository.save(link);
                return null;
            }

            clearBankInitReservation(link);
            if (!isBankInitBusinessStateAuthoritative(link.getStatus())) {
                link.setInitiatedAt(null);
                link.setLastError(limit(
                        "tochka_create_rejected: " + tochkaProviderFailureReason(failure),
                        512
                ));
            }
            paymentLinkRepository.save(link);
            return null;
        });
    }

    private void recordQrFailure(
            BankInitReservation reservation,
            String paymentId,
            RuntimeException failure
    ) {
        transactionExecutor.required(() -> {
            PaymentLink link = lockBankInitReservation(reservation);
            if (link != null
                    && reservation.nonce().equals(normalize(link.getBankInitNonce()))
                    && normalize(link.getTbankPaymentId()).equals(normalize(paymentId))) {
                clearBankInitReservation(link);
                if (!isBankInitBusinessStateAuthoritative(link.getStatus())) {
                    link.setLastError(limit("tbank_get_qr_failed: " + providerFailureReason(failure), 512));
                }
                paymentLinkRepository.save(link);
            }
            return null;
        });
    }

    private boolean quarantineAmbiguousBankInit(PaymentLink link, String paymentId, String reason) {
        String observedPaymentId = normalize(paymentId);
        if (normalize(link.getTbankPaymentId()).isBlank() && !observedPaymentId.isBlank()) {
            link.setTbankPaymentId(observedPaymentId);
        }
        boolean quarantined = !isBankInitBusinessStateAuthoritative(link.getStatus());
        if (quarantined) {
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        }
        if (link.getInitiatedAt() == null && !observedPaymentId.isBlank()) {
            link.setInitiatedAt(LocalDateTime.now());
        }
        if (quarantined) {
            link.setPaymentUrl(null);
        }
        clearBankInitReservation(link);
        if (quarantined) {
            link.setLastError(limit(BANK_INIT_AMBIGUOUS_PREFIX + " " + normalize(reason), 512));
        }
        paymentLinkRepository.save(link);
        return quarantined;
    }

    private void clearBankInitReservation(PaymentLink link) {
        link.setBankInitNonce(null);
        link.setBankInitLeaseUntil(null);
    }

    private boolean canApplyBankInitResponseTo(PaymentLinkStatus status) {
        return status == PaymentLinkStatus.CREATED
                || status == PaymentLinkStatus.INITIATED
                || status == PaymentLinkStatus.AUTHORIZED
                || CONFIRMED_LIKE_BANK_STATUSES.contains(status)
                || REFUND_OR_REVERSAL_BANK_STATUSES.contains(status);
    }

    private boolean isBankInitBusinessStateAuthoritative(PaymentLinkStatus status) {
        return status == PaymentLinkStatus.AUTHORIZED
                || status == PaymentLinkStatus.CANCELED
                || status == PaymentLinkStatus.EXPIRED
                || status == PaymentLinkStatus.REJECTED
                || CONFIRMED_LIKE_BANK_STATUSES.contains(status)
                || REFUND_OR_REVERSAL_BANK_STATUSES.contains(status);
    }

    private String providerFailureReason(RuntimeException failure) {
        if (failure instanceof ResponseStatusException statusException) {
            String reason = normalize(statusException.getReason());
            return reason.isBlank() ? "T-Bank provider call failed" : reason;
        }
        return failure == null || normalize(failure.getMessage()).isBlank()
                ? "T-Bank provider call failed"
                : normalize(failure.getMessage());
    }

    private String tochkaProviderFailureReason(RuntimeException failure) {
        if (failure instanceof ResponseStatusException statusException) {
            String reason = normalize(statusException.getReason());
            return reason.isBlank() ? "Tochka provider call failed" : reason;
        }
        return failure == null || normalize(failure.getMessage()).isBlank()
                ? "Tochka provider call failed"
                : normalize(failure.getMessage());
    }

    private PublicPaymentInitResponse requireSuccessfulBankInit(BankInitApplyResult result) {
        if (result == null || result.errorStatus() != null) {
            HttpStatus status = result == null ? HttpStatus.CONFLICT : result.errorStatus();
            String reason = result == null ? "Платеж изменился во время инициализации" : result.errorReason();
            throw new ResponseStatusException(status, reason);
        }
        return result.response();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void handleTbankWebhook(Map<String, String> payload) {
        VerifiedWebhookProfile verified = verifyWebhook(payload);

        String orderId = normalize(payload.get("OrderId"));
        String paymentId = normalize(payload.get("PaymentId"));
        Optional<PaymentLink> linkCandidate = !orderId.isBlank()
                ? paymentLinkRepository.findByTbankOrderIdWithOrder(orderId)
                : Optional.empty();
        if (linkCandidate.isEmpty() && !paymentId.isBlank()) {
            linkCandidate = paymentLinkRepository.findByTbankPaymentIdWithOrder(paymentId);
        }

        if (linkCandidate.isEmpty()) {
            CommonBillingService commonBillingService = commonBillingServiceProvider.getIfAvailable();
            if (commonBillingService != null && commonBillingService.handleTbankWebhook(payload)) {
                return;
            }
            log.warn("T-Bank webhook ignored: payment link not found for OrderId={}, PaymentId={}",
                    maskPaymentId(orderId), maskPaymentId(paymentId));
            return;
        }

        PaymentLink snapshot = linkCandidate.get();
        Long linkId = snapshot.getId();
        Long canonicalOrderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        transactionExecutor.required(() -> {
            applyTbankWebhookLocked(linkId, canonicalOrderId, payload, verified);
            return null;
        });
    }

    /**
     * Applies a signed Tochka acquiring webhook to one exact, already-created payment attempt.
     * Signature verification intentionally happens before the first repository lookup.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void handleTochkaWebhook(String rawJwt) {
        TochkaAcquiringInternetPaymentWebhook claims = tochkaWebhookJwtVerifier.verify(rawJwt);

        String paymentLinkId = safeTochkaWebhookLookupId(claims.paymentLinkId());
        String operationId = safeTochkaWebhookLookupId(claims.operationId());
        if (paymentLinkId.isBlank() && operationId.isBlank()) {
            log.info("Signed Tochka test webhook acknowledged without a payment identity");
            return;
        }
        Optional<PaymentLink> linkCandidate = paymentLinkId.isBlank()
                ? Optional.empty()
                : paymentLinkRepository.findByTbankOrderIdWithOrder(paymentLinkId);
        if (linkCandidate.isEmpty() && !operationId.isBlank()) {
            linkCandidate = paymentLinkRepository.findByTbankPaymentIdWithOrder(operationId);
        }
        if (linkCandidate.isEmpty()) {
            CommonBillingService commonBillingService = commonBillingServiceProvider.getIfAvailable();
            if (commonBillingService != null && commonBillingService.handleTochkaWebhook(claims)) {
                return;
            }
            log.warn(
                    "Signed Tochka webhook ignored: payment link not found for paymentLinkId={}, operationId={}",
                    maskPaymentId(claims.paymentLinkId()),
                    maskPaymentId(claims.operationId())
            );
            return;
        }

        PaymentLink snapshot = linkCandidate.get();
        Long linkId = snapshot.getId();
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        Long profileId = snapshot.getPaymentProfile() == null
                ? null
                : snapshot.getPaymentProfile().getId();
        transactionExecutor.required(() -> {
            applyTochkaWebhookLocked(linkId, orderId, profileId, claims);
            return null;
        });
    }

    private void applyTochkaWebhookLocked(
            Long linkId,
            Long orderId,
            Long profileId,
            TochkaAcquiringInternetPaymentWebhook claims
    ) {
        if (linkId == null || orderId == null || profileId == null
                || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            throw new TochkaWebhookVerificationException(
                    "Tochka webhook payment binding disappeared before locking"
            );
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElseThrow(() ->
                new TochkaWebhookVerificationException(
                        "Tochka webhook payment binding disappeared before applying"
                )
        );
        PaymentProfile entityProfile = link.getPaymentProfile();
        if (!hasOrderBinding(link, orderId)
                || entityProfile == null
                || !Objects.equals(profileId, entityProfile.getId())) {
            throw new TochkaWebhookVerificationException(
                    "Tochka webhook payment or pinned profile binding changed"
            );
        }
        try {
            if (!PaymentProfile.PROVIDER_TOCHKA.equals(entityProfile.normalizedProvider())) {
                throw new TochkaWebhookVerificationException(
                        "Tochka webhook cannot be applied to another provider"
                );
            }
        } catch (IllegalArgumentException failure) {
            throw new TochkaWebhookVerificationException(
                    "Tochka webhook pinned profile provider is invalid",
                    failure
            );
        }

        TochkaPaymentProfile runtimeProfile;
        try {
            runtimeProfile = tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile);
        } catch (RuntimeException failure) {
            throw new TochkaWebhookVerificationException(
                    "Tochka webhook pinned profile cannot be resolved",
                    failure
            );
        }
        if (!Objects.equals(runtimeProfile.id(), entityProfile.getId())
                || !normalize(link.getTbankTerminalKey()).equals(runtimeProfile.merchantId())
                || entityProfile.isTestMode() != runtimeProfile.testMode()) {
            throw new TochkaWebhookVerificationException(
                    "Tochka webhook pinned profile identity or test mode changed"
            );
        }

        TochkaPaymentMode expectedMode = expectedTochkaMode(link.getPaymentMethod());
        TochkaWebhookExpectation expectedWebhook = new TochkaWebhookExpectation(
                runtimeProfile.customerCode(),
                runtimeProfile.merchantId(),
                BigDecimal.valueOf(link.getAmountKopecks(), 2),
                normalize(link.getTbankPaymentId()),
                normalize(link.getTbankOrderId()),
                expectedMode.code()
        );
        tochkaWebhookJwtVerifier.requireMatches(claims, expectedWebhook);

        MappedPayment mapped = tochkaPaymentOperationMapper.map(
                tochkaWebhookOperation(claims),
                new ExpectedPayment(
                        normalize(link.getTbankPaymentId()),
                        normalize(link.getTbankOrderId()),
                        runtimeProfile.customerCode(),
                        runtimeProfile.merchantId(),
                        link.getAmountKopecks(),
                        expectedMode
                ),
                false
        );
        if (mapped.paymentMethod() != link.getPaymentMethod()) {
            throw new TochkaWebhookVerificationException(
                    "Tochka webhook payment type does not match the persisted payment method"
            );
        }
        if (shouldIgnoreStaleTochkaStatus(link, mapped.status())) {
            log.info(
                    "Stale Tochka webhook ignored for terminal payment: linkId={}, current={}, incoming={}",
                    link.getId(),
                    link.getStatus(),
                    mapped.providerStatus()
            );
            return;
        }

        clearBankInitReservation(link);
        applyValidatedTochkaState(link, mapped, entityProfile, runtimeProfile);
        paymentLinkRepository.save(link);
    }

    private PaymentOperation tochkaWebhookOperation(TochkaAcquiringInternetPaymentWebhook claims) {
        return new PaymentOperation(
                claims.customerCode(),
                null,
                claims.paymentType(),
                null,
                claims.transactionId(),
                null,
                claims.amount(),
                claims.status(),
                claims.operationId(),
                null,
                claims.merchantId(),
                null,
                claims.paymentLinkId(),
                List.of()
        );
    }

    private String safeTochkaWebhookLookupId(String value) {
        if (value == null || value.isBlank() || value.length() > 256 || !value.equals(value.trim())) {
            return "";
        }
        return value;
    }

    private void applyTbankWebhookLocked(
            Long linkId,
            Long orderId,
            Map<String, String> payload,
            VerifiedWebhookProfile verified
    ) {
        if (linkId == null || orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            log.warn("T-Bank webhook ignored because canonical payment binding disappeared: linkId={}, orderId={}",
                    linkId, orderId);
            return;
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (link == null || !hasOrderBinding(link, orderId) || !matchesWebhookBinding(link, payload)) {
            log.warn("T-Bank webhook ignored after payment binding changed: linkId={}, orderId={}", linkId, orderId);
            return;
        }

        PaymentProfile profile = verified.profile();
        TbankPaymentProfile runtimeProfile = verified.runtimeProfile();
        validateWebhookTerminal(link, runtimeProfile);
        validateWebhookAmount(link, payload);
        String paymentId = normalize(payload.get("PaymentId"));
        link.setTbankPaymentId(paymentId.isBlank() ? link.getTbankPaymentId() : paymentId);
        link.setTbankTerminalKey(runtimeProfile.terminalKey());
        applyPaymentProfile(link, profile);

        String status = normalize(payload.get("Status")).toUpperCase();
        boolean success = "true".equalsIgnoreCase(normalize(payload.get("Success")));
        String errorCode = normalize(payload.get("ErrorCode"));

        if (holdActiveCancelQuarantine(link, status)) {
            paymentLinkRepository.save(link);
            return;
        }
        if (applyCancelRecoveryObservationIfNeeded(link, status)) {
            paymentLinkRepository.save(link);
            return;
        }
        applyBankStatus(link, status, success, errorCode);
        clearResolvedCancelReservation(link, status);

        paymentLinkRepository.save(link);
    }

    /**
     * A non-terminal observation received while Cancel is still in flight
     * cannot prove that the refund failed. Keep the durable quarantine until
     * the request finishes or its lease expires. Explicit refund/reversal
     * states are safe to apply immediately.
     */
    private boolean holdActiveCancelQuarantine(PaymentLink link, String incomingStatus) {
        String status = normalize(incomingStatus).toUpperCase(Locale.ROOT);
        boolean initiatedCancelAuthoritativeState = link != null
                && link.getBankCancelOriginStatus() == PaymentLinkStatus.INITIATED
                && ("CONFIRMED".equals(status)
                    || "AUTHORIZED".equals(status)
                    || "REJECTED".equals(status)
                    || "DEADLINE_EXPIRED".equals(status));
        if (!hasBankCancelReservation(link)
                || isExplicitCancelTerminalStatus(incomingStatus)
                || initiatedCancelAuthoritativeState
                || link.getBankCancelLeaseUntil() == null
                || !link.getBankCancelLeaseUntil().isAfter(LocalDateTime.now())) {
            return false;
        }
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setLastError(limit(
                BANK_CANCEL_IN_PROGRESS_PREFIX + " awaiting_explicit_bank_result; observed="
                        + normalize(incomingStatus).toUpperCase(),
                512
        ));
        return true;
    }

    /**
     * Restores a previously paid local state without replaying order-payment
     * side effects when GetState merely confirms that an ambiguous Cancel did
     * not change the bank payment. Regressive or unknown observations remain
     * quarantined until the bank reports a conclusive state.
     */
    private boolean applyCancelRecoveryObservationIfNeeded(PaymentLink link, String incomingStatus) {
        PaymentLinkStatus origin = link.getBankCancelOriginStatus();
        if (origin == null) {
            return false;
        }

        String status = normalize(incomingStatus).toUpperCase();
        if (CONFIRMED_LIKE_BANK_STATUSES.contains(origin)) {
            if ("CONFIRMED".equals(status)) {
                restoreCancelOriginAndContinueWatch(link, origin);
                return true;
            }
            if (isExplicitCancelTerminalStatus(status)) {
                return false;
            }
            keepCancelRecoveryQuarantined(link, status);
            return true;
        }

        if (origin == PaymentLinkStatus.AUTHORIZED) {
            if ("AUTHORIZED".equals(status)) {
                restoreCancelOriginAndContinueWatch(link, origin);
                return true;
            }
            if ("CONFIRMED".equals(status) || isExplicitCancelTerminalStatus(status)
                    || "REJECTED".equals(status) || "DEADLINE_EXPIRED".equals(status)) {
                return false;
            }
            keepCancelRecoveryQuarantined(link, status);
            return true;
        }

        if (origin == PaymentLinkStatus.INITIATED) {
            // A manual-card settlement may cancel a provider NEW session. An
            // explicit terminal observation is authoritative and must release
            // the quarantine. CONFIRMED is applied by the regular bank path,
            // which closes the order from provider evidence and therefore
            // prevents a second manual credit. NEW/unknown remains ambiguous.
            if ("CANCELED".equals(status)
                    || "REJECTED".equals(status)
                    || "DEADLINE_EXPIRED".equals(status)
                    || "CONFIRMED".equals(status)
                    || "AUTHORIZED".equals(status)
                    || isRefundOrReversalBankStatus(status)) {
                return false;
            }
            keepCancelRecoveryQuarantined(link, status);
            return true;
        }

        keepCancelRecoveryQuarantined(link, status);
        return true;
    }

    private void restoreCancelOriginAndContinueWatch(PaymentLink link, PaymentLinkStatus origin) {
        link.setStatus(origin);
        link.setLastError(link.getBankCancelOriginError());
        LocalDateTime now = LocalDateTime.now();
        if (hasBankCancelReservation(link) || link.getBankCancelLeaseUntil() == null) {
            link.setBankCancelNonce(null);
            link.setBankCancelLeaseUntil(now.plus(BANK_CANCEL_WATCH));
            return;
        }
        if (!link.getBankCancelLeaseUntil().isAfter(now)) {
            clearBankCancelContext(link);
        }
    }

    private void keepCancelRecoveryQuarantined(PaymentLink link, String observedStatus) {
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setLastError(limit(
                BANK_CANCEL_AMBIGUOUS_PREFIX + " inconclusive_bank_status=" + normalize(observedStatus),
                512
        ));
    }

    private void clearResolvedCancelReservation(PaymentLink link, String incomingStatus) {
        if (!hasBankCancelReservation(link) && link.getBankCancelOriginStatus() == null) {
            return;
        }
        String status = normalize(incomingStatus).toUpperCase();
        if (isExplicitCancelTerminalStatus(status)
                || "REJECTED".equals(status)
                || "DEADLINE_EXPIRED".equals(status)) {
            clearBankCancelContext(link);
            return;
        }
        if ("CONFIRMED".equals(status) || "AUTHORIZED".equals(status)) {
            link.setBankCancelOriginStatus(link.getStatus());
            link.setBankCancelOriginError(link.getLastError());
            if (hasBankCancelReservation(link) || link.getBankCancelLeaseUntil() == null) {
                link.setBankCancelNonce(null);
                link.setBankCancelLeaseUntil(LocalDateTime.now().plus(BANK_CANCEL_WATCH));
            }
        }
    }

    private boolean isExplicitCancelTerminalStatus(String status) {
        String normalizedStatus = normalize(status).toUpperCase();
        return "CANCELED".equals(normalizedStatus) || isRefundOrReversalBankStatus(normalizedStatus);
    }

    private boolean isStateConsistent(PaymentLink link, TbankGetStateResponse state, TbankPaymentProfile runtimeProfile) {
        String responseTerminal = normalize(state.terminalKey());
        if (!responseTerminal.isBlank() && !responseTerminal.equals(runtimeProfile.terminalKey())) {
            link.setLastError("TerminalKey GetState не совпадает с платежной ссылкой");
            log.warn(
                    "T-Bank GetState terminal mismatch: linkId={}, expected={}, actual={}",
                    link.getId(),
                    runtimeProfile.terminalKey(),
                    responseTerminal
            );
            return false;
        }

        if (state.amount() != null && state.amount() != link.getAmountKopecks()) {
            link.setLastError("Сумма GetState не совпадает с платежной ссылкой");
            log.warn(
                    "T-Bank GetState amount mismatch: linkId={}, expected={}, actual={}",
                    link.getId(),
                    link.getAmountKopecks(),
                    state.amount()
            );
            return false;
        }

        String responsePaymentId = normalize(state.paymentId());
        if (!responsePaymentId.isBlank()
                && !responsePaymentId.equals(normalize(link.getTbankPaymentId()))) {
            link.setLastError("PaymentId GetState не совпадает с платежной ссылкой");
            log.warn("T-Bank GetState payment binding mismatch: linkId={}", link.getId());
            return false;
        }

        String responseOrderId = normalize(state.orderId());
        String currentOrderId = normalize(link.getTbankOrderId());
        if (!responseOrderId.isBlank()
                && !currentOrderId.isBlank()
                && !responseOrderId.equals(currentOrderId)) {
            link.setLastError("OrderId GetState не совпадает с платежной ссылкой");
            log.warn("T-Bank GetState order binding mismatch: linkId={}", link.getId());
            return false;
        }

        return true;
    }

    private void applyBankStatus(PaymentLink link, String status, boolean success, String errorCode) {
        if (shouldIgnoreStaleBankStatus(link, status)) {
            log.info(
                    "Stale T-Bank status ignored for terminal payment: linkId={}, current={}, incoming={}",
                    link.getId(),
                    link.getStatus(),
                    status
            );
            return;
        }
        switch (status) {
            case "CONFIRMED" -> confirmPayment(link);
            case "AUTHORIZED" -> {
                if (!isFinalStatus(link.getStatus())) {
                    link.setStatus(PaymentLinkStatus.AUTHORIZED);
                    link.setLastError(null);
                }
            }
            case "NEW" -> {
                if (link.getStatus() == PaymentLinkStatus.CREATED) {
                    link.setStatus(PaymentLinkStatus.INITIATED);
                }
            }
            case "REJECTED" -> {
                link.setStatus(PaymentLinkStatus.REJECTED);
                link.setProviderTerminalStatus("REJECTED");
                link.setLastError(errorCode);
            }
            case "CANCELED" -> markFinalBankStatus(link, PaymentLinkStatus.CANCELED, status);
            case "REVERSED" -> markFinalBankStatus(link, PaymentLinkStatus.REVERSED, status);
            case "PARTIAL_REVERSED" -> markFinalBankStatus(link, PaymentLinkStatus.PARTIAL_REVERSED, status);
            case "REFUNDED" -> markFinalBankStatus(link, PaymentLinkStatus.REFUNDED, status);
            case "PARTIAL_REFUNDED" -> markFinalBankStatus(link, PaymentLinkStatus.PARTIAL_REFUNDED, status);
            case "DEADLINE_EXPIRED" -> markFinalBankStatus(link, PaymentLinkStatus.EXPIRED, status);
            default -> {
                if (!success && !errorCode.isBlank() && !"0".equals(errorCode)) {
                    if (link.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION) {
                        // An unknown/non-terminal webhook response must not release
                        // a payment that the bank has already created from its
                        // reconciliation quarantine. Only an explicit bank status
                        // above is allowed to make a retry/new invoice safe.
                        link.setLastError(limit("bank_status_reconciliation_error: " + errorCode, 512));
                    } else {
                        link.setStatus(PaymentLinkStatus.FAILED);
                        link.setLastError(errorCode);
                    }
                }
                log.info("T-Bank status stored without final transition: linkId={}, status={}", link.getId(), status);
            }
        }
        if (REFUNDED_STATUSES.contains(link.getStatus())) {
            paymentLinkReturnOutboxService.enqueue(link);
            // The provider state is now durable. Reconcile after commit even
            // for OWNER/EXTERNAL_TASK task receipts that have no contractor
            // allocation and therefore no periodic allocation claim.
            reconcileContractorPaymentRouteAfterCommit(link.getId());
        }
    }

    private void confirmPayment(PaymentLink link) {
        confirmPayment(link, (Boolean) null);
    }

    private void confirmPayment(PaymentLink link, boolean providerTestPayment) {
        confirmPayment(link, Boolean.valueOf(providerTestPayment));
    }

    private void confirmPayment(PaymentLink link, Boolean providerTestModeOverride) {
        if (link.getStatus() == PaymentLinkStatus.CONFIRMED) {
            rememberCompanyPayerEmail(link);
            prepareSuccessNotificationRetry(link);
            return;
        }
        if (link.getStatus() == PaymentLinkStatus.AMOUNT_MISMATCH) {
            rememberCompanyPayerEmail(link);
            return;
        }
        if (link.getStatus() == PaymentLinkStatus.TEST_CONFIRMED) {
            rememberCompanyPayerEmail(link);
            return;
        }
        if (hasAnotherConfirmedPayment(link)) {
            markDuplicateConfirmedPayment(link);
            return;
        }
        if (link.getStatus() == PaymentLinkStatus.CANCELED || link.getStatus() == PaymentLinkStatus.EXPIRED) {
            markClosedLinkConfirmed(link);
            return;
        }
        if (markAmountMismatchIfNeeded(link)) {
            return;
        }
        boolean providerTestPayment = providerTestModeOverride != null
                ? providerTestModeOverride
                : isProviderTestPayment(link);
        if (!runtimeSettingsService.isApplyConfirmedPayments() || providerTestPayment) {
            link.setStatus(PaymentLinkStatus.TEST_CONFIRMED);
            link.setPaidAt(LocalDateTime.now());
            link.setConfirmedAmountKopecks(link.getAmountKopecks());
            link.setLastError(null);
            rememberCompanyPayerEmail(link);
            log.info(
                    "T-Bank payment confirmed in test mode without applying order transition: linkId={}, orderId={}",
                    link.getId(),
                    link.getOrder() == null ? null : link.getOrder().getId()
            );
            return;
        }
        if (!canApplyOrderPaymentNow(link.getOrder())) {
            markOrderPrepaid(link);
            prepareSuccessNotificationRetry(link);
            return;
        }
        try {
            boolean updated = handlePaymentStatusWithoutPrematureRepeat(link.getOrder(), link.getId());
            link.setStatus(PaymentLinkStatus.CONFIRMED);
            link.setPaidAt(LocalDateTime.now());
            link.setConfirmedAmountKopecks(link.getAmountKopecks());
            link.setLastError(null);
            rememberCompanyPayerEmail(link);
            prepareSuccessNotificationRetry(link);
            if (updated) {
                cancelBadReviewAutoBanAfterCommit(link.getOrder(), "T-Bank/SBP оплата подтверждена");
            }
            syncCommonInvoiceOrderPayment(link, "T-Bank/SBP оплата заказа");
        } catch (Exception e) {
            link.setStatus(PaymentLinkStatus.FAILED);
            link.setLastError("Order payment transition failed");
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Не удалось перевести заказ в оплату", e);
        }
    }

    private boolean isProviderTestPayment(PaymentLink link) {
        if (!isTochkaPaymentLink(link)) {
            return paymentProfileService.isTestTerminal(link.getTbankTerminalKey());
        }
        PaymentProfile pinnedProfile = link.getPaymentProfile();
        TochkaPaymentProfile runtimeProfile =
                tochkaPaymentProfileResolver.resolveForExistingPayment(pinnedProfile);
        if (!normalize(link.getTbankTerminalKey()).equals(runtimeProfile.merchantId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "MerchantId платежа Точки не совпадает с закрепленным профилем"
            );
        }
        return runtimeProfile.testMode();
    }

    private boolean shouldIgnoreStaleBankStatus(PaymentLink link, String incomingStatus) {
        PaymentLinkStatus current = link == null ? null : link.getStatus();
        String incoming = normalize(incomingStatus).toUpperCase();
        if (CONFIRMED_LIKE_BANK_STATUSES.contains(current)) {
            if ("CANCELED".equals(incoming)
                    && link.getBankCancelOriginStatus() != null) {
                return false;
            }
            return !"CONFIRMED".equals(incoming) && !isRefundOrReversalBankStatus(incoming);
        }
        if (!REFUND_OR_REVERSAL_BANK_STATUSES.contains(current)) {
            return false;
        }
        return !isAllowedRefundProgress(current, incoming);
    }

    private boolean isRefundOrReversalBankStatus(String status) {
        return "REVERSED".equals(status)
                || "PARTIAL_REVERSED".equals(status)
                || "REFUNDED".equals(status)
                || "PARTIAL_REFUNDED".equals(status);
    }

    private boolean isAllowedRefundProgress(PaymentLinkStatus current, String incoming) {
        if (current.name().equals(incoming)) {
            return true;
        }
        return switch (current) {
            case PARTIAL_REVERSED -> "REVERSED".equals(incoming)
                    || "PARTIAL_REFUNDED".equals(incoming)
                    || "REFUNDED".equals(incoming);
            case REVERSED -> "PARTIAL_REFUNDED".equals(incoming) || "REFUNDED".equals(incoming);
            case PARTIAL_REFUNDED -> "REFUNDED".equals(incoming);
            case REFUNDED -> false;
            default -> false;
        };
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean reconcileBankLink(Long linkId) {
        return reconcileBankLink(linkId, LocalDateTime.now().minusMinutes(5));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean recoverExpiredBankInitReservation(Long linkId, LocalDateTime expiredBefore) {
        if (linkId == null || linkId <= 0) {
            return false;
        }
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId).orElse(null);
        Long orderId = snapshot == null || snapshot.getOrder() == null
                ? null
                : snapshot.getOrder().getId();
        LocalDateTime cutoff = expiredBefore == null ? LocalDateTime.now() : expiredBefore;
        if (isAmbiguousTochkaCreate(snapshot, cutoff)) {
            return recoverAmbiguousTochkaCreate(snapshot, cutoff);
        }
        return transactionExecutor.requiredNoRollback(() -> {
            if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
                return false;
            }
            PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
            if (!hasOrderBinding(link, orderId)
                    || !hasBankInitReservation(link)
                    || (link.getBankInitLeaseUntil() != null
                        && link.getBankInitLeaseUntil().isAfter(cutoff))) {
                return false;
            }
            BankInitReservationRecovery recovery = recoverExpiredBankInitReservationLocked(
                    link,
                    cutoff,
                    "scheduled_recovery"
            );
            return recovery == BankInitReservationRecovery.RETRYABLE_RECOVERED
                    || recovery == BankInitReservationRecovery.QUARANTINED;
        });
    }

    private boolean isAmbiguousTochkaCreate(PaymentLink link, LocalDateTime cutoff) {
        return link != null
                && isTochkaPaymentLink(link)
                && hasBankInitReservation(link)
                && normalize(link.getTbankPaymentId()).isBlank()
                && (link.getBankInitLeaseUntil() == null
                    || !link.getBankInitLeaseUntil().isAfter(cutoff));
    }

    private boolean recoverAmbiguousTochkaCreate(PaymentLink snapshot, LocalDateTime cutoff) {
        TochkaInitRecoveryObservation observation = requestAmbiguousTochkaCreateRecovery(snapshot);
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        return transactionExecutor.requiredNoRollback(() -> applyAmbiguousTochkaCreateRecovery(
                snapshot,
                orderId,
                cutoff,
                observation
        ));
    }

    private TochkaInitRecoveryObservation requestAmbiguousTochkaCreateRecovery(PaymentLink snapshot) {
        String nonce = normalize(snapshot.getBankInitNonce());
        String paymentLinkId = normalize(snapshot.getTbankOrderId());
        try {
            if (nonce.isBlank() || paymentLinkId.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Не сохранена привязка неоднозначного платежа Точки"
                );
            }
            PaymentProfile entityProfile = snapshot.getPaymentProfile();
            TochkaPaymentProfile runtimeProfile =
                    tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile);
            TochkaPaymentMode expectedMode = expectedTochkaMode(snapshot.getPaymentMethod());
            if (!normalize(snapshot.getTbankTerminalKey()).equals(runtimeProfile.merchantId())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "MerchantId профиля Точки изменился до сверки"
                );
            }

            LocalDate attemptDate = tochkaCreateAttemptDate(snapshot);
            LocalDate fromDate = attemptDate.minusDays(1);
            LocalDate toDate = fromDate.plusDays(6);
            Optional<PaymentOperation> recovered = tochkaClient.findPaymentByPaymentLinkId(
                    runtimeProfile,
                    paymentLinkId,
                    snapshot.getAmountKopecks(),
                    fromDate,
                    toDate
            );
            if (recovered.isEmpty()) {
                return TochkaInitRecoveryObservation.notFound(
                        nonce,
                        snapshot.getBankInitLeaseUntil(),
                        entityProfile == null ? null : entityProfile.getId(),
                        expectedMode,
                        runtimeProfile
                );
            }

            PaymentOperation operation = recovered.get();
            MappedPayment mapped = tochkaPaymentOperationMapper.map(
                    operation,
                    new ExpectedPayment(
                            normalize(operation.operationId()),
                            paymentLinkId,
                            runtimeProfile.customerCode(),
                            runtimeProfile.merchantId(),
                            snapshot.getAmountKopecks(),
                            expectedMode
                    ),
                    false
            );
            String paymentUrl = mapped.status() == PaymentLinkStatus.INITIATED
                    ? PaymentUrlPolicy.require(
                            operation.paymentLink(),
                            PaymentUrlPolicy.Purpose.TOCHKA_PAYMENT,
                            HttpStatus.BAD_GATEWAY,
                            "Точка вернула недопустимую ссылку восстановленного платежа"
                    )
                    : PaymentUrlPolicy.optional(
                            operation.paymentLink(),
                            PaymentUrlPolicy.Purpose.TOCHKA_PAYMENT,
                            HttpStatus.BAD_GATEWAY,
                            "Точка вернула недопустимую ссылку восстановленного платежа"
                    );
            return TochkaInitRecoveryObservation.found(
                    nonce,
                    snapshot.getBankInitLeaseUntil(),
                    entityProfile == null ? null : entityProfile.getId(),
                    expectedMode,
                    runtimeProfile,
                    operation,
                    mapped,
                    paymentUrl
            );
        } catch (RuntimeException failure) {
            return TochkaInitRecoveryObservation.failed(
                    nonce,
                    snapshot.getBankInitLeaseUntil(),
                    snapshot.getPaymentProfile() == null ? null : snapshot.getPaymentProfile().getId(),
                    "tochka_create_recovery_failed: " + tochkaProviderFailureReason(failure)
            );
        }
    }

    private LocalDate tochkaCreateAttemptDate(PaymentLink link) {
        if (link != null && link.getInitiatedAt() != null) {
            return link.getInitiatedAt().toLocalDate();
        }
        if (link != null && link.getBankInitLeaseUntil() != null) {
            // Compatibility for reservations created before initiatedAt became the durable
            // attempt timestamp. A fresh lease was persisted immediately before the POST.
            return link.getBankInitLeaseUntil().minus(BANK_INIT_LEASE).toLocalDate();
        }
        return link == null || link.getCreatedAt() == null
                ? LocalDate.now()
                : link.getCreatedAt().toLocalDate();
    }

    private boolean applyAmbiguousTochkaCreateRecovery(
            PaymentLink snapshot,
            Long orderId,
            LocalDateTime cutoff,
            TochkaInitRecoveryObservation observation
    ) {
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return false;
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(snapshot.getId()).orElse(null);
        if (!matchesTochkaInitRecoveryBinding(link, snapshot, observation, orderId, cutoff)) {
            return false;
        }

        link.setBankReconciliationAttemptedAt(LocalDateTime.now());
        if (isBankInitBusinessStateAuthoritative(link.getStatus())) {
            clearBankInitReservation(link);
            paymentLinkRepository.save(link);
            return true;
        }
        if (!normalize(observation.failureReason()).isBlank() || !observation.found()) {
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
            link.setPaymentUrl(null);
            link.setBankInitLeaseUntil(LocalDateTime.now().plus(BANK_INIT_LEASE));
            link.setLastError(limit(
                    BANK_INIT_AMBIGUOUS_PREFIX + " "
                            + (normalize(observation.failureReason()).isBlank()
                                ? "tochka_payment_not_found_by_payment_link_id"
                                : observation.failureReason()),
                    512
            ));
            paymentLinkRepository.save(link);
            return true;
        }

        TochkaPaymentProfile currentRuntimeProfile;
        try {
            currentRuntimeProfile = tochkaPaymentProfileResolver.resolveForExistingPayment(
                    link.getPaymentProfile()
            );
        } catch (RuntimeException failure) {
            currentRuntimeProfile = null;
        }
        if (currentRuntimeProfile == null
                || observation.runtimeProfile() == null
                || !currentRuntimeProfile.customerCode().equals(observation.runtimeProfile().customerCode())
                || !currentRuntimeProfile.merchantId().equals(observation.runtimeProfile().merchantId())
                || currentRuntimeProfile.testMode() != observation.runtimeProfile().testMode()) {
            link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
            link.setPaymentUrl(null);
            link.setBankInitLeaseUntil(LocalDateTime.now().plus(BANK_INIT_LEASE));
            link.setLastError(limit(
                    BANK_INIT_AMBIGUOUS_PREFIX + " tochka_profile_changed_during_create_recovery",
                    512
            ));
            paymentLinkRepository.save(link);
            return true;
        }

        PaymentOperation operation = observation.operation();
        MappedPayment mapped = observation.mapped();
        BankInitApplyResult invalidated = rejectLateBankInitResultIfOrderChanged(
                link,
                operation.operationId(),
                "tochka_create_recovery"
        );
        if (invalidated != null) {
            return true;
        }
        PaymentLinkStatus before = link.getStatus();
        link.setTbankPaymentId(operation.operationId());
        link.setTbankTerminalKey(currentRuntimeProfile.merchantId());
        link.setPaymentMethod(mapped.paymentMethod());
        link.setProviderTerminalStatus(mapped.providerStatus());
        link.setPaymentUrl(normalize(observation.paymentUrl()).isBlank()
                ? null
                : observation.paymentUrl());
        if (link.getInitiatedAt() == null) {
            link.setInitiatedAt(LocalDateTime.now());
        }
        clearBankInitReservation(link);
        applyPaymentProfile(link, link.getPaymentProfile());
        if (mapped.status() == PaymentLinkStatus.INITIATED) {
            // This is the one safe NEEDS -> INITIATED transition: the durable
            // paymentLinkId lookup found and strictly validated the exact operation.
            link.setStatus(PaymentLinkStatus.INITIATED);
            link.setLastError(null);
        } else {
            applyTochkaMappedStatus(link, mapped, currentRuntimeProfile.testMode());
        }
        paymentLinkRepository.save(link);
        if (isTochkaRefundStatus(link.getStatus()) && before != link.getStatus()) {
            paymentLinkReturnOutboxService.enqueue(link);
            reconcileContractorPaymentRouteAfterCommit(link.getId());
        }
        return true;
    }

    private boolean matchesTochkaInitRecoveryBinding(
            PaymentLink link,
            PaymentLink snapshot,
            TochkaInitRecoveryObservation observation,
            Long orderId,
            LocalDateTime cutoff
    ) {
        return link != null
                && observation != null
                && hasOrderBinding(link, orderId)
                && isTochkaPaymentLink(link)
                && hasBankInitReservation(link)
                && normalize(link.getTbankPaymentId()).isBlank()
                && normalize(link.getBankInitNonce()).equals(observation.nonce())
                && Objects.equals(link.getBankInitLeaseUntil(), observation.leaseUntil())
                && (link.getBankInitLeaseUntil() == null
                    || !link.getBankInitLeaseUntil().isAfter(cutoff))
                && normalize(link.getTbankOrderId()).equals(normalize(snapshot.getTbankOrderId()))
                && link.getAmountKopecks() == snapshot.getAmountKopecks()
                && link.getPaymentMethod() == snapshot.getPaymentMethod()
                && normalize(link.getTbankTerminalKey()).equals(normalize(snapshot.getTbankTerminalKey()))
                && Objects.equals(
                        link.getPaymentProfile() == null ? null : link.getPaymentProfile().getId(),
                        observation.profileId()
                )
                && (observation.expectedMode() == null
                    || observation.expectedMode() == expectedTochkaMode(link.getPaymentMethod()));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean reconcileBankLink(Long linkId, LocalDateTime attemptBefore) {
        if (linkId == null || linkId <= 0) {
            return false;
        }
        PaymentLink snapshot = paymentLinkRepository.findByIdWithOrder(linkId).orElse(null);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime eligibleBefore = attemptBefore == null ? now.minusMinutes(5) : attemptBefore;
        if (!isReconciliationEligible(snapshot, eligibleBefore)) {
            return false;
        }
        ProviderStateObservation observation = observeBankState(snapshot);
        Long orderId = snapshot.getOrder() == null ? null : snapshot.getOrder().getId();
        try {
            return transactionExecutor.required(() ->
                    applyReconciliationObservation(linkId, orderId, eligibleBefore, observation)
            );
        } catch (RuntimeException failure) {
            log.error(
                    "Provider status apply rolled back: linkId={}, orderId={}, providerStatus={}",
                    linkId,
                    orderId,
                    providerStatus(observation),
                    failure
            );
            if (quarantineObservedBankApplyFailure(
                    linkId,
                    orderId,
                    eligibleBefore,
                    observation,
                    failure
            )) {
                return true;
            }
            throw failure;
        }
    }

    /**
     * Persists the failed observation audit only after the state transaction
     * has fully rolled back. For an exact confirmation it also preserves the
     * bank's payment evidence. Keeping this boundary outside the failed
     * transaction prevents an inner rollback-only marker from turning the
     * useful cause into an anonymous UnexpectedRollbackException, and the
     * attempt timestamp rotates a broken row out of scheduler page zero.
     */
    private boolean quarantineObservedBankApplyFailure(
            Long linkId,
            Long orderId,
            LocalDateTime eligibleBefore,
            ProviderStateObservation observation,
            RuntimeException failure
    ) {
        if (observation == null) {
            return false;
        }
        boolean providerConfirmed = isProviderConfirmedObservation(observation);
        try {
            return transactionExecutor.required(() -> {
                if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
                    return false;
                }
                PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
                if (!hasOrderBinding(link, orderId)
                        || !isReconciliationEligible(link, eligibleBefore)
                        || !matchesObservedBankBinding(link, observation, orderId)) {
                    return false;
                }

                LocalDateTime now = LocalDateTime.now();
                link.setBankReconciliationAttemptedAt(now);
                link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
                String observedStatus = providerStatus(observation);
                if (!observedStatus.isBlank()) {
                    link.setProviderTerminalStatus(observedStatus);
                }
                if (providerConfirmed) {
                    if (link.getPaidAt() == null) {
                        link.setPaidAt(now);
                    }
                    link.setConfirmedAmountKopecks(link.getAmountKopecks());
                }
                clearBankInitReservation(link);
                link.setLastError(limit(
                        (providerConfirmed
                                ? PROVIDER_CONFIRMED_APPLY_FAILED
                                : BANK_STATUS_APPLY_FAILED)
                                + " " + paymentFailureReason(failure),
                        512
                ));
                paymentLinkRepository.save(link);
                return true;
            });
        } catch (RuntimeException quarantineFailure) {
            log.error(
                    "Failed to persist bank-status apply quarantine: linkId={}, orderId={}",
                    linkId,
                    orderId,
                    quarantineFailure
            );
            return false;
        }
    }

    private boolean isProviderConfirmedObservation(ProviderStateObservation observation) {
        if (observation instanceof TochkaStateObservation tochka) {
            return normalize(tochka.failureReason()).isBlank()
                    && tochka.mapped() != null
                    && tochka.mapped().status() == PaymentLinkStatus.CONFIRMED;
        }
        if (observation instanceof BankStateObservation tbank) {
            return tbank.state() != null
                    && tbank.state().success()
                    && "CONFIRMED".equals(normalize(tbank.state().status()).toUpperCase());
        }
        return false;
    }

    private boolean matchesObservedBankBinding(
            PaymentLink link,
            ProviderStateObservation observation,
            Long orderId
    ) {
        if (observation instanceof TochkaStateObservation tochka) {
            return matchesTochkaObservationBinding(link, tochka, orderId);
        }
        if (!(observation instanceof BankStateObservation tbank)) {
            return false;
        }
        TbankGetStateResponse state = tbank.state();
        boolean baseBinding = sameObservedLink(link, tbank)
                && orderId != null
                && orderId.equals(tbank.orderId())
                && hasOrderBinding(link, orderId)
                && link.getAmountKopecks() == tbank.amountKopecks()
                && normalize(link.getTbankPaymentId()).equals(tbank.paymentId())
                && normalize(link.getTbankOrderId()).equals(tbank.tbankOrderId())
                && normalize(link.getTbankTerminalKey()).equals(tbank.terminalKey());
        if (!baseBinding || state == null) {
            return baseBinding;
        }
        String responsePaymentId = normalize(state.paymentId());
        String responseOrderId = normalize(state.orderId());
        String responseTerminalKey = normalize(state.terminalKey());
        return (state.amount() == null || state.amount() == link.getAmountKopecks())
                && (responsePaymentId.isBlank() || responsePaymentId.equals(tbank.paymentId()))
                && (responseOrderId.isBlank() || responseOrderId.equals(tbank.tbankOrderId()))
                && (responseTerminalKey.isBlank() || responseTerminalKey.equals(tbank.terminalKey()));
    }

    private String providerStatus(ProviderStateObservation observation) {
        if (observation instanceof TochkaStateObservation tochka && tochka.mapped() != null) {
            return normalize(tochka.mapped().providerStatus()).toUpperCase();
        }
        if (observation instanceof BankStateObservation tbank && tbank.state() != null) {
            return normalize(tbank.state().status()).toUpperCase();
        }
        return "";
    }

    private boolean applyReconciliationObservation(
            Long linkId,
            Long orderId,
            LocalDateTime eligibleBefore,
            ProviderStateObservation observation
    ) {
        if (orderId == null || orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
            return false;
        }
        PaymentLink link = paymentLinkRepository.findByIdForUpdate(linkId).orElse(null);
        if (!hasOrderBinding(link, orderId) || !isReconciliationEligible(link, eligibleBefore)) {
            return false;
        }

        LocalDateTime now = LocalDateTime.now();
        // This field is changed even when the bank state is unchanged or the
        // provider call fails. Page zero therefore rotates instead of starving
        // newer links behind the same oldest rows.
        link.setBankReconciliationAttemptedAt(now);
        PaymentLinkStatus before = link.getStatus();
        applyObservedBankStateIfCurrent(link, observation, orderId);
        paymentLinkRepository.save(link);
        return before != link.getStatus();
    }

    private boolean isReconciliationEligible(PaymentLink link, LocalDateTime eligibleBefore) {
        return link != null
                && (SYNCABLE_BANK_STATUSES.contains(link.getStatus())
                    || link.getBankCancelOriginStatus() != null)
                && !normalize(link.getTbankPaymentId()).isBlank()
                && (link.getBankReconciliationAttemptedAt() == null
                    || !link.getBankReconciliationAttemptedAt().isAfter(eligibleBefore));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean applyConfirmedPrepaymentIfReady(Long orderId) {
        if (orderId == null || orderId <= 0) {
            return false;
        }
        try {
            return transactionExecutor.required(() -> {
                Order lockedOrder = orderRepository.findByIdForCounterUpdate(orderId).orElse(null);
                return applyConfirmedPrepaymentIfReadyLocked(lockedOrder);
            });
        } catch (RuntimeException failure) {
            recordConfirmedPrepaymentApplyFailure(orderId, failure);
            log.error("Confirmed prepayment recovery failed: orderId={}", orderId, failure);
            return false;
        }
    }

    @Transactional
    public boolean applyConfirmedPrepaymentIfReady(Order order) {
        if (order == null || order.getId() == null) {
            return false;
        }
        Order lockedOrder = orderRepository.findByIdForCounterUpdate(order.getId()).orElse(null);
        return applyConfirmedPrepaymentIfReadyLocked(lockedOrder);
    }

    private boolean applyConfirmedPrepaymentIfReadyLocked(Order order) {
        if (order == null || order.getId() == null) {
            return false;
        }
        Optional<PaymentLink> optionalLink = paymentLinkRepository
                .findFirstByOrder_IdAndStatusAndLastErrorStartingWithOrderByPaidAtDesc(
                        order.getId(),
                        PaymentLinkStatus.CONFIRMED,
                        PREPAID_WAITING_ORDER_COMPLETION
                );
        if (optionalLink.isEmpty()) {
            return false;
        }

        PaymentLink link = optionalLink.get();
        if (!canApplyOrderPaymentNow(order)) {
            return false;
        }
        if (markAmountMismatchIfNeeded(link)) {
            paymentLinkRepository.save(link);
            return false;
        }

        try {
            boolean updated = handlePaymentStatusWithoutPrematureRepeat(order, link.getId());
            String linkAudit = normalize(link.getLastError());
            int sourceAuditIndex = linkAudit.indexOf(CONTRACTOR_SOURCE_CONFIRMATION_AUDIT_PREFIX);
            link.setLastError(sourceAuditIndex >= 0 ? linkAudit.substring(sourceAuditIndex) : null);
            paymentLinkRepository.save(link);
            if (updated) {
                cancelBadReviewAutoBanAfterCommit(order, "Предоплата применена после завершения заказа");
            }
            syncCommonInvoiceOrderPayment(link, "Предоплата заказа применена после завершения");
            log.info("Предоплата по ссылке {} применена после завершения заказа {}", link.getId(), order.getId());
            return true;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Не удалось применить предоплату заказа", e);
        }
    }

    private void recordConfirmedPrepaymentApplyFailure(Long orderId, RuntimeException failure) {
        try {
            transactionExecutor.requiredNoRollback(() -> {
                if (orderRepository.findByIdForCounterUpdate(orderId).isEmpty()) {
                    return null;
                }
                Optional<PaymentLink> candidate = paymentLinkRepository
                        .findFirstByOrder_IdAndStatusAndLastErrorStartingWithOrderByPaidAtDesc(
                                orderId,
                                PaymentLinkStatus.CONFIRMED,
                                PREPAID_WAITING_ORDER_COMPLETION
                        );
                candidate.ifPresent(link -> {
                    String audit = normalize(link.getLastError());
                    int previousFailure = audit.indexOf(PREPAID_APPLY_FAILED);
                    if (previousFailure >= 0) {
                        audit = audit.substring(0, previousFailure).stripTrailing();
                        if (audit.endsWith(";")) {
                            audit = audit.substring(0, audit.length() - 1).stripTrailing();
                        }
                    }
                    link.setLastError(limit(
                            audit + "; " + PREPAID_APPLY_FAILED + " " + paymentFailureReason(failure),
                            512
                    ));
                    paymentLinkRepository.save(link);
                });
                return null;
            });
        } catch (RuntimeException quarantineFailure) {
            log.error(
                    "Failed to persist confirmed prepayment recovery error: orderId={}",
                    orderId,
                    quarantineFailure
            );
        }
    }

    private String paymentFailureReason(Throwable failure) {
        Throwable current = failure;
        String detail = "";
        while (current != null) {
            if (current instanceof ResponseStatusException response
                    && response.getReason() != null
                    && !response.getReason().isBlank()) {
                detail = response.getReason();
            } else if (current.getMessage() != null && !current.getMessage().isBlank()) {
                detail = current.getMessage();
            }
            current = current.getCause();
        }
        String type = failure == null ? "RuntimeException" : failure.getClass().getSimpleName();
        return detail.isBlank() ? type : type + ": " + detail;
    }

    private boolean canApplyOrderPaymentNow(Order order) {
        return order != null
                && order.getId() != null
                && (order.isComplete() || order.getAmount() <= order.getCounter())
                && !reviewRecoveryGateService.hasActiveRecoveryTasks(order.getId());
    }

    private boolean handlePaymentStatusWithoutPrematureRepeat(Order order, Long paymentLinkId) throws Exception {
        CommonBillingService commonBillingService = commonBillingServiceProvider.getIfAvailable();
        Long orderId = order == null ? null : order.getId();
        boolean updated = PaymentCheckSourceContext.withPaymentLink(paymentLinkId, () -> {
            if (commonBillingService == null || orderId == null) {
                return orderTransactionService.handlePaymentStatus(order);
            }
            if (commonBillingService.isOrderInActiveCommonInvoice(orderId)) {
                return orderTransactionService.handlePaymentStatus(order, false);
            }
            return orderTransactionService.handlePaymentStatus(order);
        });
        if (updated) {
            paymentCheckService.assertActiveCheckBoundToPaymentLink(orderId, paymentLinkId);
        }
        return updated;
    }

    private void syncCommonInvoiceOrderPayment(PaymentLink link, String reason) {
        CommonBillingService commonBillingService = commonBillingServiceProvider.getIfAvailable();
        Order order = link == null ? null : link.getOrder();
        Long orderId = order == null ? null : order.getId();
        if (commonBillingService == null || orderId == null) {
            return;
        }
        commonBillingService.applyConfirmedOrderPayment(orderId, link.getPaidAt(), reason);
    }

    private void markOrderPrepaid(PaymentLink link) {
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaidAt(LocalDateTime.now());
        link.setConfirmedAmountKopecks(link.getAmountKopecks());
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        link.setLastError(PREPAID_WAITING_ORDER_COMPLETION);
        rememberCompanyPayerEmail(link);
        log.info(
                "Платеж по заказу {} принят как предоплата: linkId={}, amount={}",
                link.getOrder() == null ? null : link.getOrder().getId(),
                link.getId(),
                link.getAmountKopecks()
        );
    }

    private void markClosedLinkConfirmed(PaymentLink link) {
        link.setStatus(PaymentLinkStatus.AMOUNT_MISMATCH);
        link.setPaidAt(LocalDateTime.now());
        link.setConfirmedAmountKopecks(link.getAmountKopecks());
        link.setLastError("Платеж пришел по закрытой ссылке: заказ уже закрыт вручную или ссылка была недоступна");
        rememberCompanyPayerEmail(link);
        log.warn(
                "Payment confirmed for retired link: linkId={}, orderId={}, amount={}",
                link.getId(),
                link.getOrder() == null ? null : link.getOrder().getId(),
                link.getAmountKopecks()
        );
    }

    private boolean markAmountMismatchIfNeeded(PaymentLink link) {
        long currentAmount = currentAmountKopecks(link);
        if (currentAmount == link.getAmountKopecks()) {
            return false;
        }

        link.setStatus(PaymentLinkStatus.AMOUNT_MISMATCH);
        link.setPaidAt(LocalDateTime.now());
        link.setConfirmedAmountKopecks(link.getAmountKopecks());
        link.setLastError("Платеж пришел по устаревшей сумме: оплачено "
                + amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString()
                + " руб., актуально "
                + amountRubles(currentAmount).stripTrailingZeros().toPlainString()
                + " руб. Заказ не переведен в оплату.");
        rememberCompanyPayerEmail(link);
        log.warn(
                "Payment amount mismatch: linkId={}, orderId={}, paidAmount={}, currentAmount={}",
                link.getId(),
                link.getOrder() == null ? null : link.getOrder().getId(),
                link.getAmountKopecks(),
                currentAmount
        );
        return true;
    }

    private void prepareSuccessNotificationRetry(PaymentLink link) {
        if (link != null && link.getPaymentSuccessNotifiedAt() == null) {
            link.setPaymentSuccessNotificationRetryEligible(true);
            paymentSuccessNotificationDeliveryService.deliverAfterCommit(link.getId());
        }
    }

    private void notifyManualPaymentRecipientAfterCommit(PaymentLink link) {
        manualPaymentRecipientTelegramNotificationService.notifyAfterCommit(link);
    }

    private void notifyManualPaymentRecipientAfterCommit(Long paymentLinkId) {
        manualPaymentRecipientTelegramNotificationService.notifyAfterCommit(paymentLinkId);
    }

    private boolean hasAnotherConfirmedPayment(PaymentLink link) {
        Order order = link == null ? null : link.getOrder();
        Long orderId = order == null ? null : order.getId();
        if (orderId == null) {
            return false;
        }
        LocalDateTime currentLinkCreatedAt = link.getCreatedAt();
        return paymentLinkRepository.findByOrder_IdAndStatusIn(orderId, Set.of(PaymentLinkStatus.CONFIRMED))
                .stream()
                .anyMatch(existing -> !sameLinkId(existing, link)
                        && (currentLinkCreatedAt == null
                        || existing.getPaidAt() == null
                        || !existing.getPaidAt().isBefore(currentLinkCreatedAt)));
    }

    private void markDuplicateConfirmedPayment(PaymentLink link) {
        link.setStatus(PaymentLinkStatus.AMOUNT_MISMATCH);
        link.setPaidAt(LocalDateTime.now());
        link.setConfirmedAmountKopecks(link.getAmountKopecks());
        link.setLastError(
                "duplicate_confirmed_payment: по заказу уже есть другой подтвержденный платеж; "
                        + "сумма не зачислена повторно, требуется сверка и при необходимости возврат"
        );
        rememberCompanyPayerEmail(link);
        log.error(
                "Duplicate confirmed payment detected: linkId={}, orderId={}, amount={}",
                link.getId(),
                link.getOrder() == null ? null : link.getOrder().getId(),
                link.getAmountKopecks()
        );
    }

    private VerifiedWebhookProfile verifyWebhook(Map<String, String> payload) {
        String terminalKey = normalize(payload.get("TerminalKey"));
        PaymentProfile profile = paymentProfileService.findByTerminalKey(terminalKey)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "TerminalKey не совпадает с настройками"));
        TbankPaymentProfile runtimeProfile = paymentProfileService.toRuntimeForTerminal(profile, terminalKey);
        if (!runtimeProfile.hasCredentials()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Не заданы TerminalKey или Password Т-Банка");
        }
        if (!tokenSigner.matches(payload, runtimeProfile.password(), payload.get("Token"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректная подпись уведомления Т-Банка");
        }
        return new VerifiedWebhookProfile(profile, runtimeProfile);
    }

    private void validateWebhookTerminal(PaymentLink link, TbankPaymentProfile runtimeProfile) {
        String linkTerminal = normalize(link.getTbankTerminalKey());
        String profileTerminal = normalize(runtimeProfile.terminalKey());
        if (!linkTerminal.isBlank() && !linkTerminal.equals(profileTerminal)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "TerminalKey webhook не совпадает с платежной ссылкой");
        }
    }

    private void validateWebhookAmount(PaymentLink link, Map<String, String> payload) {
        String amount = normalize(payload.get("Amount"));
        if (amount.isBlank()) {
            return;
        }
        try {
            long webhookAmount = Long.parseLong(amount);
            if (webhookAmount != link.getAmountKopecks()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Сумма webhook не совпадает с платежной ссылкой");
            }
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректная сумма webhook", e);
        }
    }

    private void validateCancelResponse(
            CancelReservation reservation,
            TbankCancelResponse response
    ) {
        if (response == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Т-Банк вернул пустой ответ на Cancel");
        }
        String errorCode = normalize(response.errorCode());
        if (!response.success() || (!errorCode.isBlank() && !"0".equals(errorCode))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, response.errorText());
        }
        String responseTerminal = normalize(response.terminalKey());
        if (!responseTerminal.isBlank()
                && !responseTerminal.equals(normalize(reservation.runtimeProfile().terminalKey()))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "TerminalKey Cancel не совпадает с платежной ссылкой");
        }
        String responsePaymentId = normalize(response.paymentId());
        if (!responsePaymentId.isBlank() && !responsePaymentId.equals(reservation.paymentId())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "PaymentId Cancel не совпадает с платежной ссылкой");
        }
        String responseOrderId = normalize(response.orderId());
        String linkOrderId = reservation.tbankOrderId();
        if (!responseOrderId.isBlank() && !linkOrderId.isBlank() && !responseOrderId.equals(linkOrderId)) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OrderId Cancel не совпадает с платежной ссылкой");
        }
        if (response.amount() != null && response.amount() != reservation.amountKopecks()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Сумма Cancel не совпадает с платежной ссылкой");
        }
    }

    private PaymentLink findPublicLink(String token) {
        String cleanToken = normalize(token);
        if (cleanToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена");
        }
        return paymentLinkRepository.findByTokenWithOrder(cleanToken)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
    }

    private PaymentLink findPublicLinkForUpdate(String token) {
        String cleanToken = normalize(token);
        if (cleanToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена");
        }
        return paymentLinkRepository.findByTokenForUpdate(cleanToken)
                .or(() -> paymentLinkRepository.findByTokenWithOrder(cleanToken))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
    }

    private PaymentLink findPublicLinkForUpdateStrict(String token) {
        String cleanToken = normalize(token);
        if (cleanToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена");
        }
        return paymentLinkRepository.findByTokenForUpdate(cleanToken)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежная ссылка не найдена"));
    }

    private PaymentLink lockResolvedPublicLink(PaymentLink link) {
        if (link == null || link.getId() == null) {
            return link;
        }
        return paymentLinkRepository.findByIdForUpdate(link.getId()).orElse(link);
    }

    private Optional<PaymentLink> findLinkByIdForUpdate(Long linkId) {
        return paymentLinkRepository.findByIdForUpdate(linkId)
                .or(() -> paymentLinkRepository.findByIdWithOrder(linkId));
    }

    private PaymentLink resolveReplacementPublicLink(PaymentLink link, LocalDateTime now, boolean createIfMissing) {
        if (!shouldResolveReplacementPublicLink(link, now)) {
            return link;
        }

        Long orderId = link.getOrder() == null ? null : link.getOrder().getId();
        Optional<PaymentLink> replacement = paymentLinkRepository
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(orderId, REUSABLE_STATUSES, now)
                .filter(candidate -> !sameLinkId(candidate, link));
        if (replacement.isPresent() || !createIfMissing) {
            return replacement.orElse(link);
        }

        return createReplacementPublicLink(orderId, now).orElse(link);
    }

    private Optional<PaymentLink> createReplacementPublicLink(Long orderId, LocalDateTime now) {
        if (orderId == null || orderId <= 0 || !runtimeSettingsService.isPaymentLinksEnabled()) {
            return Optional.empty();
        }
        try {
            createForOrder(orderId);
        } catch (ResponseStatusException e) {
            log.warn(
                    "Public payment link replacement skipped: orderId={}, status={}, reason={}",
                    orderId,
                    e.getStatusCode(),
                    normalize(e.getReason())
            );
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Public payment link replacement failed: orderId={}", orderId, e);
            return Optional.empty();
        }

        return paymentLinkRepository
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(orderId, REUSABLE_STATUSES, now)
                .filter(candidate -> candidate.getExpiresAt() != null && candidate.getExpiresAt().isAfter(now));
    }

    private boolean shouldResolveReplacementPublicLink(PaymentLink link, LocalDateTime now) {
        if (link == null || link.getOrder() == null || link.getOrder().getId() == null) {
            return false;
        }
        if (hasBankInitReservation(link)) {
            return false;
        }
        if (isManualPaidRetiredLink(link)) {
            return true;
        }
        if (link.getStatus() == PaymentLinkStatus.CONFIRMED
                || link.getStatus() == PaymentLinkStatus.TEST_CONFIRMED
                || link.getStatus() == PaymentLinkStatus.AMOUNT_MISMATCH
                || link.getStatus() == PaymentLinkStatus.AUTHORIZED
                || link.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION
                || (REFUNDED_STATUSES.contains(link.getStatus())
                    && !isProviderCanceledBankAttempt(link))) {
            return false;
        }
        return link.getStatus() == PaymentLinkStatus.EXPIRED
                || link.getStatus() == PaymentLinkStatus.FAILED
                || link.getStatus() == PaymentLinkStatus.REJECTED
                || isProviderCanceledBankAttempt(link)
                || (link.getExpiresAt() != null && !link.getExpiresAt().isAfter(now));
    }

    /**
     * A public link may outlive the provider-side payment/QR session created
     * from it. Once T-Bank has explicitly confirmed CANCELED, that immutable
     * bank attempt can no longer accept money and it is safe to resolve the
     * public URL to a fresh payment link for the still-unpaid order.
     *
     * Internal cancellations deliberately do not qualify: they may represent
     * an unsent message, a manual-payment transition or another operational
     * decision that must not be silently reopened by a public page visit.
     */
    private boolean isProviderCanceledBankAttempt(PaymentLink link) {
        if (link == null
                || link.getStatus() != PaymentLinkStatus.CANCELED
                || link.getPaidAt() != null
                || (link.getPaymentMethod() != PaymentMethod.BANK_FORM
                    && link.getPaymentMethod() != PaymentMethod.SBP_QR)
                || normalize(link.getTbankPaymentId()).isBlank()) {
            return false;
        }
        return "CANCELED".equals(normalize(link.getProviderTerminalStatus()).toUpperCase(Locale.ROOT));
    }

    private boolean isManualPaidRetiredLink(PaymentLink link) {
        if (link.getStatus() != PaymentLinkStatus.CANCELED
                || !MANUAL_PAID_RETIRED_REASON.equals(normalize(link.getLastError()))
                || !normalize(link.getTbankPaymentId()).isBlank()) {
            return false;
        }
        Order order = link.getOrder();
        String statusTitle = order.getStatus() == null ? "" : normalize(order.getStatus().getTitle());
        return !STATUS_PAYMENT.equals(statusTitle);
    }

    private boolean sameLinkId(PaymentLink left, PaymentLink right) {
        Long leftId = left == null ? null : left.getId();
        Long rightId = right == null ? null : right.getId();
        return leftId != null && leftId.equals(rightId);
    }

    private void validatePayable(PaymentLink link) {
        validatePayable(link, false);
    }

    private void validatePayable(PaymentLink link, boolean releaseTaskReservationOnExpiry) {
        orderPaymentIntegrityService.assertPaymentCycleAllowed(link == null ? null : link.getOrder());
        if (link.getStatus() == PaymentLinkStatus.NEEDS_RECONCILIATION) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Платеж уже создан в банке и требует сверки. Повторная оплата заблокирована."
            );
        }
        if (link.getStatus() == PaymentLinkStatus.AUTHORIZED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Платеж уже авторизован банком. Повторная инициализация заблокирована."
            );
        }
        if (link.getExpiresAt().isBefore(LocalDateTime.now())) {
            if (releaseTaskReservationOnExpiry) {
                taskReceiptIntegrationService.release(
                        link,
                        "Срок действия платёжной ссылки истек"
                );
            }
            link.setStatus(PaymentLinkStatus.EXPIRED);
            throw new ResponseStatusException(HttpStatus.GONE, "Срок действия платежной ссылки истек");
        }
        if (expireIfAmountChanged(link)) {
            throw new ResponseStatusException(HttpStatus.GONE, "Сумма заказа изменилась. Создайте новую ссылку на оплату.");
        }
        if (isAmountChanged(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Сумма заказа изменилась, а платеж уже в процессе. Проверьте платеж вручную.");
        }
        if (link.getStatus() == PaymentLinkStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ уже оплачен");
        }
        if (link.getStatus() == PaymentLinkStatus.AMOUNT_MISMATCH) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платеж пришел по устаревшей сумме и требует ручной сверки");
        }
        if (link.getStatus() == PaymentLinkStatus.TEST_CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Тестовый платеж по ссылке уже подтвержден");
        }
        if (link.getStatus() == PaymentLinkStatus.CANCELED
                || link.getStatus() == PaymentLinkStatus.REVERSED
                || link.getStatus() == PaymentLinkStatus.PARTIAL_REVERSED
                || link.getStatus() == PaymentLinkStatus.REFUNDED
                || link.getStatus() == PaymentLinkStatus.PARTIAL_REFUNDED
                || link.getStatus() == PaymentLinkStatus.REJECTED
                || link.getStatus() == PaymentLinkStatus.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Платежная ссылка недоступна");
        }
    }

    private void expireIfPastDue(PaymentLink link) {
        if (link.getExpiresAt() != null
                && link.getExpiresAt().isBefore(LocalDateTime.now())
                && !hasBankInitReservation(link)
                && (link.getStatus() == PaymentLinkStatus.WAITING_MANUAL_PAYMENT
                || link.getStatus() == PaymentLinkStatus.MANUAL_REPORTED
                || link.getStatus() == PaymentLinkStatus.CREATED)) {
            taskReceiptIntegrationService.release(link, "Срок действия платежной ссылки истек");
            link.setStatus(PaymentLinkStatus.EXPIRED);
            link.setLastError("Срок действия платежной ссылки истек");
            paymentLinkRepository.save(link);
        }
    }

    private boolean expireIfAmountChanged(PaymentLink link) {
        if (!canRetireStaleLink(link) || !isAmountChanged(link)) {
            return false;
        }
        taskReceiptIntegrationService.release(link, "Сумма заказа изменилась; старый резерв освобожден");
        long currentAmount = currentAmountKopecks(link);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setLastError("Сумма заказа изменилась: было "
                + amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString()
                + " руб., стало "
                + amountRubles(currentAmount).stripTrailingZeros().toPlainString()
                + " руб.");
        paymentLinkRepository.save(link);
        return true;
    }

    private boolean isAmountChanged(PaymentLink link) {
        return link != null && currentAmountKopecks(link) != link.getAmountKopecks();
    }

    private long currentAmountKopecks(PaymentLink link) {
        if (link == null || link.getOrder() == null || link.getOrder().getId() == null) {
            return link == null ? 0 : link.getAmountKopecks();
        }
        return amountKopecks(payableSum(link.getOrder()));
    }

    private void validateTbankPayment(PaymentLink link) {
        if (isManualPayment(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Эта ссылка создана для ручной оплаты");
        }
    }

    private TochkaPaymentProfile resolveActivatedTochkaProfile(PaymentProfile profile) {
        if (!paymentProfileService.isTochkaProvider(profile)) {
            return null;
        }
        TochkaPaymentProfile resolved = tochkaPaymentProfileResolver.resolve(profile);
        if (resolved == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Интернет-эквайринг Точки выключен или не настроен"
            );
        }
        return resolved;
    }

    private void ensureManualPayment(PaymentLink link) {
        if (!isManualPayment(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Это не ручной платеж");
        }
    }

    private void ensureNoPendingVerifiedManualRouteTransition(List<PaymentLink> links) {
        boolean pendingCommonInvoiceTransition = links != null && links.stream().anyMatch(link ->
                link != null
                        && link.getStatus() == PaymentLinkStatus.CANCELED
                        && isManualPayment(link)
                        && normalize(link.getLastError()).startsWith(MANUAL_UNPAID_CLOSED_AUDIT_PREFIX + ":")
        );
        if (pendingCommonInvoiceTransition) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Ручная инструкция закрыта после проверки отсутствия перевода. "
                            + "Сначала завершите перенос заказа в общий счет; "
                            + "до этого новый отдельный способ оплаты заблокирован."
            );
        }
    }

    private void validateManualPaymentTargetAvailable(PaymentLink link) {
        if (isPaperInvoice(link)) {
            if (link.getPaperInvoiceIssuedAt() == null) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Сначала отметьте, что бумажный счёт отправлен клиенту"
                );
            }
            return;
        }
        ManualRouteReadView requisites = manualRouteReadView(link);
        boolean external = link.getPaymentMethod() == PaymentMethod.MANUAL_EXTERNAL_LINK
                || link.getManualPaymentType() == ManualPaymentType.EXTERNAL_LINK;
        boolean mobileBank = link.getPaymentMethod() == PaymentMethod.MANUAL_MOBILE_BANK
                || link.getManualPaymentType() == ManualPaymentType.MOBILE_BANK;

        if (external && requisites.paymentUrl().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Ссылка ручной оплаты отсутствует или имеет недопустимый формат"
            );
        }
        if (mobileBank && requisites.phone().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Телефон для ручной оплаты через мобильный банк не указан"
            );
        }
    }

    private void validateManualConfirmable(PaymentLink link) {
        if (link.getStatus() == PaymentLinkStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ручная оплата уже подтверждена");
        }
        if (link.getStatus() != PaymentLinkStatus.WAITING_MANUAL_PAYMENT
                && link.getStatus() != PaymentLinkStatus.MANUAL_REPORTED
                && !isRecoverableExpiredManualRoute(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ручная оплата недоступна для подтверждения");
        }
    }

    private void validateManualUnpaidClosable(PaymentLink link) {
        if (link.getStatus() != PaymentLinkStatus.WAITING_MANUAL_PAYMENT
                && link.getStatus() != PaymentLinkStatus.MANUAL_REPORTED
                && link.getStatus() != PaymentLinkStatus.EXPIRED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "С результатом «перевод не поступил» можно закрыть только ожидающую или истекшую ручную инструкцию"
            );
        }
        boolean hasPaidEvidence = link.getPaidAt() != null
                || link.getManualConfirmedAt() != null
                || !normalize(link.getManualConfirmedBy()).isBlank()
                || (link.getConfirmedAmountKopecks() != null && link.getConfirmedAmountKopecks() > 0)
                || link.getReceiptStatus() == PaymentReceiptStatus.MARKED
                || link.getReceiptStatus() == PaymentReceiptStatus.LEGACY_NOT_REQUIRED
                || !normalize(link.getTbankPaymentId()).isBlank();
        if (hasPaidEvidence) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У инструкции уже есть признаки оплаты или банковского платежа; требуется отдельная сверка"
            );
        }
    }

    private void validateAmountCurrentForManualConfirm(PaymentLink link) {
        if (expireIfAmountChanged(link) || isAmountChanged(link)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Сумма ручной оплаты изменилась. Создайте новый счет и сверяйте оплату вручную.");
        }
    }

    private void validateConsents(boolean offerConsent, boolean privacyConsent, boolean receiptConsent) {
        if (!offerConsent || !privacyConsent || !receiptConsent) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Подтвердите оферту, политику персональных данных и согласие на электронный чек");
        }
    }

    private void applyConsentTrace(PaymentLink link, String clientIp, String userAgent) {
        LocalDateTime now = LocalDateTime.now();
        link.setOfferConsentAt(now);
        link.setPrivacyConsentAt(now);
        link.setReceiptConsentAt(now);
        link.setConsentIp(limit(clientIp, 128));
        link.setConsentUserAgent(limit(userAgent, 512));
        link.setOfferDocumentUrl(publicDocumentUrl(OFFER_PATH));
        link.setPrivacyDocumentUrl(publicDocumentUrl(PRIVACY_PATH));
        link.setReceiptConsentDocumentUrl(publicDocumentUrl(RECEIPT_CONSENT_PATH));
    }

    private PublicPaymentLinkResponse toPublicResponse(PaymentLink link) {
        Order order = link.getOrder();
        ManualRouteReadView requisites = manualRouteReadView(link);
        boolean payable = isPayable(link, requisites);
        boolean contractorRequisitesVisible = !requisites.contractorRoute()
                || (requisites.available() && payable);
        String provider = publicPaymentProvider(link);
        boolean tochkaProvider = PaymentProfile.PROVIDER_TOCHKA.equals(provider);
        TochkaPaymentProfile publicTochkaProfile = tochkaProvider
                ? resolvePublicTochkaProfile(link.getPaymentProfile())
                : null;
        boolean tochkaEnabled = publicTochkaProfile != null
                && (publicTochkaProfile.paymentModes().contains(TochkaPaymentMode.CARD)
                    || publicTochkaProfile.paymentModes().contains(TochkaPaymentMode.SBP));
        boolean providerPayable = payable && (!tochkaProvider || tochkaEnabled);
        return new PublicPaymentLinkResponse(
                link.getToken(),
                order == null ? null : order.getId(),
                companyTitle(order),
                filialTitle(order),
                link.getDescription(),
                amountRubles(link.getAmountKopecks()),
                link.getAmountKopecks(),
                link.getDescription(),
                "",
                link.getStatus().name(),
                paymentMethodName(link),
                provider,
                link.getExpiresAt(),
                providerPayable,
                tochkaProvider
                        ? (tochkaEnabled
                            ? publicTochkaPaymentPageMode(publicTochkaProfile).name()
                            : TbankPaymentPageMode.BANK_ONLY.name())
                        : paymentPageModeName(),
                !tochkaProvider,
                !tochkaProvider && runtimeSettingsService.isTpayEnabled(),
                !tochkaProvider && runtimeSettingsService.isSberpayEnabled(),
                !tochkaProvider && runtimeSettingsService.isMirpayEnabled(),
                manualPaymentTypeName(link),
                contractorRequisitesVisible ? requisites.phone() : "",
                contractorRequisitesVisible ? requisites.recipientName() : "",
                contractorRequisitesVisible ? requisites.bankName() : "",
                contractorRequisitesVisible && isManualPayment(link)
                        ? requisites.paymentUrl()
                        : "",
                manualButtonLabel(link),
                contractorRequisitesVisible ? requisites.comment() : "",
                link.getReceiptStatus() == null ? null : link.getReceiptStatus().name()
        );
    }

    private TochkaPaymentProfile resolvePublicTochkaProfile(PaymentProfile profile) {
        try {
            return profile == null ? null : tochkaPaymentProfileResolver.resolve(profile);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private TbankPaymentPageMode publicTochkaPaymentPageMode(TochkaPaymentProfile profile) {
        boolean card = profile != null && profile.paymentModes().contains(TochkaPaymentMode.CARD);
        boolean sbp = profile != null && profile.paymentModes().contains(TochkaPaymentMode.SBP);
        if (sbp && card) {
            return TbankPaymentPageMode.SBP_PRIMARY;
        }
        if (sbp) {
            return TbankPaymentPageMode.SBP_ONLY;
        }
        return TbankPaymentPageMode.BANK_ONLY;
    }

    private PublicSbpBankResponse toPublicSbpBankResponse(TbankGetQrBankListResponse.TbankSbpBank bank) {
        String name = normalize(bank.bankName());
        return new PublicSbpBankResponse(
                normalize(bank.bankId()),
                normalize(bank.nspkBankId()),
                name,
                normalize(bank.bankLogo()),
                bank.bankOrder(),
                featuredBankRank(name) < FEATURED_SBP_BANK_PATTERNS.size()
        );
    }

    private String paymentPageModeName() {
        TbankPaymentPageMode mode = runtimeSettingsService.paymentPageMode();
        return (mode == null ? TbankRuntimeSettingsService.DEFAULT_PAYMENT_PAGE_MODE : mode).name();
    }

    private String publicPaymentProvider(PaymentLink link) {
        PaymentProfile linkedProfile = link == null ? null : link.getPaymentProfile();
        return linkedProfile == null
                ? PaymentProfile.PROVIDER_TBANK
                : paymentProfileService.provider(linkedProfile);
    }

    private ManagerPaymentLinkResponse toManagerResponse(PaymentLink link) {
        String url = publicPaymentUrl(link);
        ManualRouteReadView requisites = manualRouteReadView(link);
        return new ManagerPaymentLinkResponse(
                link.getToken(),
                url,
                link.getOrder() == null ? null : link.getOrder().getId(),
                amountRubles(link.getAmountKopecks()),
                link.getAmountKopecks(),
                link.getStatus().name(),
                paymentMethodName(link),
                link.getExpiresAt(),
                paymentInstructionText(link, url, requisites),
                paymentCopyText(link, url, requisites),
                telegramCopyTransferNumber(link, requisites)
        );
    }

    private String telegramCopyTransferNumber(PaymentLink link, ManualRouteReadView requisites) {
        if (!isManualPayment(link)
                || manualPaymentType(link) != ManualPaymentType.MOBILE_BANK
                || requisites == null
                || !requisites.available()) {
            return null;
        }
        return ContractorPaymentTransferNumber.isValid(requisites.phone())
                ? ContractorPaymentTransferNumber.normalize(requisites.phone())
                : null;
    }

    private AdminPaymentLinkResponse toAdminResponse(PaymentLink link) {
        Order order = link.getOrder();
        ManualRouteReadView requisites = manualRouteReadView(link);
        return new AdminPaymentLinkResponse(
                link.getId(),
                link.getToken(),
                publicPaymentUrl(link),
                order == null ? null : order.getId(),
                companyTitle(order),
                filialTitle(order),
                link.getDescription(),
                amountRubles(link.getAmountKopecks()),
                link.getAmountKopecks(),
                link.getReservedAmountKopecks(),
                link.getConfirmedAmountKopecks(),
                link.getStatus().name(),
                paymentMethodName(link),
                paymentProfileCode(link),
                paymentProfileName(link),
                manualSourceName(link),
                manualTaskId(link),
                manualTaskTitle(link),
                normalize(link.getTbankTerminalKey()),
                link.getTbankPaymentId(),
                link.getTbankOrderId(),
                link.getPayerEmail(),
                PaymentUrlPolicy.safe(
                        link.getPaymentUrl(),
                        isTochkaPaymentLink(link)
                                ? PaymentUrlPolicy.Purpose.TOCHKA_PAYMENT
                                : PaymentUrlPolicy.Purpose.TBANK_PAYMENT
                ),
                manualPaymentTypeName(link),
                requisites.phone(),
                requisites.recipientName(),
                orderSpecialistName(order),
                requisites.bankName(),
                isManualPayment(link) ? requisites.paymentUrl() : "",
                manualButtonLabel(link),
                requisites.comment(),
                link.getManualReportedAt(),
                normalize(link.getManualConfirmedBy()),
                link.getManualConfirmedAt(),
                link.getReceiptStatus() == null ? null : link.getReceiptStatus().name(),
                link.getPaymentSuccessNotifiedAt(),
                normalize(link.getPaymentSuccessNotificationError()),
                clientChatPlatform(order),
                clientChatReady(order),
                clientChatWarning(order),
                link.getLastError(),
                link.getCreatedAt(),
                link.getUpdatedAt(),
                link.getExpiresAt(),
                link.getInitiatedAt(),
                link.getPaidAt(),
                link.getSbpQrCreatedAt(),
                false,
                null,
                null,
                isRefundable(link)
        );
    }

    private String clientChatPlatform(Order order) {
        Company company = order == null ? null : order.getCompany();
        String value = company == null ? "" : normalize(company.getUrlChat());
        if (value.isBlank()) {
            return "UNKNOWN";
        }

        String normalized = value.toLowerCase(Locale.ROOT);
        if (normalized.matches("^(?:https?://)?chat\\.whatsapp\\.com/.+")) {
            return "WHATSAPP";
        }
        if (normalized.matches("^(?:https?://)?(?:t\\.me|telegram\\.me|telegram\\.dog)/.+")
                || normalized.startsWith("tg://resolve?")) {
            return "TELEGRAM";
        }
        if (normalized.matches("^(?:https?://)?(?:web\\.)?max\\.ru/.+")) {
            return "MAX";
        }
        return "UNKNOWN";
    }

    private boolean clientChatReady(Order order) {
        Company company = order == null ? null : order.getCompany();
        return switch (clientChatPlatform(order)) {
            case "WHATSAPP" -> company != null
                    && !normalize(company.getGroupId()).isBlank()
                    && !normalize(clientChatManager(order, company).map(Manager::getClientId).orElse(null)).isBlank();
            case "TELEGRAM" -> company != null && company.getTelegramGroupChatId() != null;
            case "MAX" -> company != null && company.getMaxGroupChatId() != null;
            default -> false;
        };
    }

    private String clientChatWarning(Order order) {
        Company company = order == null ? null : order.getCompany();
        String platform = clientChatPlatform(order);
        if ("UNKNOWN".equals(platform)) {
            return company == null || normalize(company.getUrlChat()).isBlank()
                    ? "ссылка на чат не указана"
                    : "ссылка на чат не распознана";
        }
        if (clientChatReady(order)) {
            return "";
        }
        return switch (platform) {
            case "WHATSAPP" -> {
                boolean hasGroup = company != null && !normalize(company.getGroupId()).isBlank();
                boolean hasClient = !normalize(clientChatManager(order, company).map(Manager::getClientId).orElse(null)).isBlank();
                if (!hasGroup && !hasClient) {
                    yield "для WhatsApp нужны groupId компании и clientId менеджера";
                }
                yield hasGroup ? "для WhatsApp не задан clientId менеджера" : "для WhatsApp не задан groupId компании";
            }
            case "TELEGRAM" -> "для Telegram не сохранен chatId группы";
            case "MAX" -> "для MAX не сохранен chatId группы";
            default -> "чат не готов";
        };
    }

    private Optional<Manager> clientChatManager(Order order, Company company) {
        if (order != null && order.getManager() != null) {
            return Optional.of(order.getManager());
        }
        return Optional.ofNullable(company == null ? null : company.getManager());
    }

    private boolean isPayable(PaymentLink link, ManualRouteReadView requisites) {
        return !isPaperInvoice(link)
                && !link.getExpiresAt().isBefore(LocalDateTime.now())
                && (!isManualPayment(link) || hasEffectiveManualPaymentTarget(link, requisites))
                && link.getStatus() != PaymentLinkStatus.CONFIRMED
                && link.getStatus() != PaymentLinkStatus.AMOUNT_MISMATCH
                && link.getStatus() != PaymentLinkStatus.TEST_CONFIRMED
                && link.getStatus() != PaymentLinkStatus.CANCELED
                && link.getStatus() != PaymentLinkStatus.REVERSED
                && link.getStatus() != PaymentLinkStatus.PARTIAL_REVERSED
                && link.getStatus() != PaymentLinkStatus.REFUNDED
                && link.getStatus() != PaymentLinkStatus.PARTIAL_REFUNDED
                && link.getStatus() != PaymentLinkStatus.REJECTED
                && link.getStatus() != PaymentLinkStatus.EXPIRED
                && link.getStatus() != PaymentLinkStatus.AUTHORIZED
                && link.getStatus() != PaymentLinkStatus.NEEDS_RECONCILIATION
                && link.getStatus() != PaymentLinkStatus.FAILED;
    }

    private boolean isRefundable(PaymentLink link) {
        if (link == null
                || normalize(link.getTbankPaymentId()).isBlank()
                || hasBankCancelReservation(link)
                || link.getBankCancelOriginStatus() != null) {
            return false;
        }
        if (isTochkaPaymentLink(link)) {
            return (link.getStatus() == PaymentLinkStatus.CONFIRMED
                    || link.getStatus() == PaymentLinkStatus.TEST_CONFIRMED
                    || link.getStatus() == PaymentLinkStatus.AMOUNT_MISMATCH)
                    && "APPROVED".equals(normalize(link.getProviderTerminalStatus()));
        }
        return REFUNDABLE_STATUSES.contains(link.getStatus());
    }

    private PaymentProfile ensurePaymentProfile(PaymentLink link) {
        PaymentProfile profile = resolvePaymentProfile(link);
        applyPaymentProfile(link, profile);
        return profile;
    }

    private PaymentProfile resolvePaymentProfile(PaymentLink link) {
        if (link.getPaymentProfile() != null) {
            return link.getPaymentProfile();
        }

        String terminalKey = normalize(link.getTbankTerminalKey());
        if (!terminalKey.isBlank()) {
            return paymentProfileService.findByTerminalKey(terminalKey)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "TerminalKey платежной ссылки не найден в настройках T-Bank"
                    ));
        }

        String profileCode = normalize(link.getPaymentProfileCode());
        if (!profileCode.isBlank()) {
            return paymentProfileService.findByCode(profileCode)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Платежный профиль T-Bank не найден в настройках"
                    ));
        }

        return selectProfile(link.getOrder());
    }

    private TbankPaymentProfile runtimeProfileForLink(PaymentProfile profile, PaymentLink link) {
        String terminalKey = normalize(link.getTbankTerminalKey());
        if (terminalKey.isBlank()) {
            return paymentProfileService.toRuntime(profile);
        }
        return paymentProfileService.toRuntimeForTerminal(profile, terminalKey);
    }

    private PaymentProfile selectProfile(Order order) {
        return paymentProfileService.selectForManager(orderManager(order));
    }

    private Manager orderManager(Order order) {
        Manager manager = order == null ? null : order.getManager();
        if (manager == null && order != null) {
            Company company = order.getCompany();
            manager = company == null ? null : company.getManager();
        }
        return manager;
    }

    private Long targetPaymentProfileId(Order order) {
        PaymentProfile profile = paymentProfileService.selectForManagerForNewRoute(orderManager(order));
        return profile == null ? null : profile.getId();
    }

    private boolean shouldUseManualPayment(
            PaymentProfile profile,
            long amountKopecks,
            LocalDateTime now,
            Long excludedLinkId
    ) {
        if (profile == null
                || profile.getPaymentPolicy() != PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK
                || !hasManualPaymentTarget(profile)) {
            return false;
        }
        long monthlyLimit = manualMonthlyHardLimit(profile);
        if (monthlyLimit <= 0 || amountKopecks <= 0 || profile.getId() == null) {
            return false;
        }

        LocalDateTime periodStart = now.toLocalDate().withDayOfMonth(1).atStartOfDay();
        LocalDateTime periodEnd = periodStart.plusMonths(1);
        long alreadyUsed = paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                profile.getId(),
                MANUAL_PAYMENT_METHODS,
                MANUAL_USAGE_STATUSES,
                periodStart,
                periodEnd,
                now,
                PaymentLinkStatus.CONFIRMED,
                excludedLinkId
        );
        alreadyUsed += manualPaymentTaskService.commonInvoiceProfileUsageForPeriod(
                profile.getId(),
                periodStart,
                periodEnd
        );
        return alreadyUsed + amountKopecks <= monthlyLimit;
    }

    private long manualMonthlyHardLimit(PaymentProfile profile) {
        Long hardLimit = profile.getManualMonthlyHardLimitKopecks();
        if (hardLimit != null && hardLimit > 0) {
            return hardLimit;
        }
        Long softLimit = profile.getManualMonthlySoftLimitKopecks();
        return softLimit == null || softLimit <= 0
                ? PaymentProfile.DEFAULT_MANUAL_MONTHLY_LIMIT_KOPECKS
                : softLimit;
    }

    private boolean hasManualPaymentTarget(PaymentProfile profile) {
        if (manualPaymentType(profile) == ManualPaymentType.MOBILE_BANK) {
            return !normalize(profile.getManualPhone()).isBlank()
                    && !normalize(profile.getManualRecipientName()).isBlank();
        }
        return !manualPaymentUrlForRead(profile.getManualPaymentUrl()).isBlank();
    }

    private ManualPaymentType manualPaymentType(PaymentProfile profile) {
        return profile.getManualPaymentType() == null ? ManualPaymentType.MOBILE_BANK : profile.getManualPaymentType();
    }

    private ManualPaymentType manualPaymentType(ManualPaymentTask task) {
        return task.getManualPaymentType() == null ? ManualPaymentType.MOBILE_BANK : task.getManualPaymentType();
    }

    private String manualTaskTransferNumber(String value) {
        String transferNumber = limit(value, 32);
        if (transferNumber.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "У платежного задания нет телефона или номера карты для отправки клиенту"
            );
        }
        return transferNumber;
    }

    private PaymentMethod paymentMethodFor(ManualPaymentType type) {
        return type == ManualPaymentType.MOBILE_BANK
                ? PaymentMethod.MANUAL_MOBILE_BANK
                : PaymentMethod.MANUAL_EXTERNAL_LINK;
    }

    private String manualPaymentUrl(String value) {
        return PaymentUrlPolicy.requireOrDefault(
                value,
                ManualPaymentType.DEFAULT_EXTERNAL_PAYMENT_URL,
                PaymentUrlPolicy.Purpose.MANUAL_EXTERNAL,
                HttpStatus.BAD_GATEWAY,
                "Сохраненная ссылка ручной оплаты имеет недопустимый формат"
        );
    }

    private String manualPaymentUrlForRead(String value) {
        return PaymentUrlPolicy.safeOrDefault(
                value,
                ManualPaymentType.DEFAULT_EXTERNAL_PAYMENT_URL,
                PaymentUrlPolicy.Purpose.MANUAL_EXTERNAL
        );
    }

    private boolean hasEffectiveManualPaymentTarget(
            PaymentLink link,
            ManualRouteReadView requisites
    ) {
        if (isPaperInvoice(link)) {
            return false;
        }
        boolean external = link.getPaymentMethod() == PaymentMethod.MANUAL_EXTERNAL_LINK
                || link.getManualPaymentType() == ManualPaymentType.EXTERNAL_LINK;
        if (external) {
            return !requisites.paymentUrl().isBlank();
        }
        boolean mobileBank = link.getPaymentMethod() == PaymentMethod.MANUAL_MOBILE_BANK
                || link.getManualPaymentType() == ManualPaymentType.MOBILE_BANK;
        return !mobileBank || !requisites.phone().isBlank();
    }

    private String manualButtonLabel(String value) {
        String clean = limit(value, 80);
        return clean.isBlank() ? ManualPaymentType.DEFAULT_EXTERNAL_PAYMENT_BUTTON_LABEL : clean;
    }

    private String manualButtonLabel(PaymentLink link) {
        if (!isManualPayment(link)) {
            return "";
        }
        return manualButtonLabel(link.getManualPaymentButtonLabel());
    }

    private String manualRecipientName(String value) {
        String clean = limit(value, 160);
        return clean.isBlank() || ManualPaymentType.DEFAULT_EXTERNAL_PAYMENT_BUTTON_LABEL.equals(clean)
                ? ManualPaymentType.DEFAULT_MANUAL_RECIPIENT_NAME
                : clean;
    }

    private String manualRecipientName(PaymentLink link) {
        if (!isManualPayment(link)) {
            return "";
        }
        return manualRouteReadView(link).recipientName();
    }

    private String manualRouteRecipientContext(PaymentLink link, Order order) {
        String specialist = orderSpecialistName(order);
        String recipient = isFrozenContractorRoute(link)
                ? contractorPaymentLiveRoutingService.activePaymentLinkRequisites(link)
                    .map(ContractorPaymentRequisitesSnapshot::recipientName)
                    .map(this::normalize)
                    .orElse("")
                : normalize(link == null ? null : link.getManualRecipientName());
        if (recipient.isBlank()) {
            recipient = specialist;
        }
        if (recipient.isBlank()) {
            recipient = manualRecipientName(link);
        }
        if (specialist.isBlank()) {
            return "Получатель: " + recipient;
        }
        if (recipient.equalsIgnoreCase(specialist)) {
            return "Получатель и специалист: " + recipient;
        }
        return "Получатель: " + recipient + " · Специалист: " + specialist;
    }

    private String orderSpecialistName(Order order) {
        User user = order == null || order.getWorker() == null
                ? null
                : order.getWorker().getUser();
        String fio = normalize(user == null ? null : user.getFio());
        return fio.isBlank() ? normalize(user == null ? null : user.getUsername()) : fio;
    }

    private ManualRouteReadView manualRouteReadView(PaymentLink link) {
        if (isPaperInvoice(link)) {
            return ManualRouteReadView.empty();
        }
        boolean contractorRoute = isFrozenContractorRoute(link);
        if (contractorRoute) {
            return contractorPaymentLiveRoutingService.activePaymentLinkRequisites(link)
                    .map(snapshot -> ManualRouteReadView.activeContractor(
                            snapshot,
                            manualRecipientName(snapshot.recipientName())
                    ))
                    .orElseGet(() -> ManualRouteReadView.redactedContractor());
        }
        if (link == null || !isManualPayment(link)) {
            return ManualRouteReadView.empty();
        }
        return new ManualRouteReadView(
                false,
                true,
                normalize(link.getManualPhone()),
                manualRecipientName(link.getManualRecipientName()),
                normalize(link.getManualBankName()),
                manualPaymentUrlForRead(link.getManualPaymentUrl()),
                normalize(link.getManualComment())
        );
    }

    private void applyManualProfilePayment(PaymentLink link, PaymentProfile profile) {
        ManualPaymentType type = manualPaymentType(profile);
        link.setPaymentMethod(paymentMethodFor(type));
        link.setManualPaymentType(type);
        link.setManualSource(ManualPaymentSource.PROFILE_MONTHLY_LIMIT);
        link.setManualPaymentTask(null);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setManualPhone(limit(profile.getManualPhone(), 32));
        link.setManualRecipientName(manualRecipientName(profile.getManualRecipientName()));
        link.setManualPaymentUrl(manualPaymentUrl(profile.getManualPaymentUrl()));
        link.setManualPaymentButtonLabel(manualButtonLabel(profile.getManualPaymentButtonLabel()));
        link.setManualComment(manualComment(profile.getManualComment(), link));
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
    }

    private void applyManualTaskPayment(PaymentLink link, ManualPaymentTask task) {
        String transferNumber = manualTaskTransferNumber(task.getManualPhone());
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.MANUAL_TASK);
        link.setManualPaymentTask(task);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setManualPhone(transferNumber);
        link.setManualRecipientName(manualRecipientName(task.getManualRecipientName()));
        link.setManualBankName(limit(task.getManualBankName(), 120));
        link.setManualPaymentUrl(null);
        link.setManualPaymentButtonLabel(null);
        link.setManualComment(manualComment(task.getComment(), link));
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
    }

    private void applyManualTaskPayment(PaymentLink link, ManualPaymentTaskRouteSnapshot snapshot) {
        ManualPaymentTask task = manualPaymentTaskRepository.findByIdForUpdate(snapshot.taskId())
                .orElseThrow(ManualPaymentTaskRouteErrors::stale);
        applyManualTaskPayment(link, task);
        link.setManualTaskSourceGeneration(snapshot.source().sourceGeneration());
        link.setManualTaskGeneration(snapshot.taskGeneration());
        link.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPhone(manualTaskTransferNumber(snapshot.manualPhone()));
        link.setManualRecipientName(manualRecipientName(snapshot.bankRecipientName()));
        link.setManualBankName(limit(snapshot.bankName(), 120));
        link.setManualPaymentUrl(null);
        link.setManualPaymentButtonLabel(null);
    }

    private String paymentInstructionTextForTask(ManualPaymentTaskRouteSnapshot task) {
        PaymentLink view = new PaymentLink();
        view.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        view.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        view.setManualPhone(manualTaskTransferNumber(task.manualPhone()));
        view.setManualRecipientName(task.bankRecipientName());
        view.setManualBankName(limit(task.bankName(), 120));
        view.setManualPaymentUrl(null);
        view.setManualPaymentButtonLabel(null);
        return paymentInstructionText(view, "");
    }

    private void applyPaymentProfile(PaymentLink link, PaymentProfile profile) {
        link.setPaymentProfile(profile);
        link.setPaymentProfileCode(profile.getCode());
        link.setPaymentProfileName(profile.getName());
    }

    private String paymentProfileCode(PaymentLink link) {
        String profileCode = normalize(link.getPaymentProfileCode());
        if (!profileCode.isBlank()) {
            return profileCode;
        }
        return profileForDisplay(link).getCode();
    }

    private String paymentProfileName(PaymentLink link) {
        String profileName = normalize(link.getPaymentProfileName());
        if (!profileName.isBlank()) {
            return profileName;
        }
        return profileForDisplay(link).getName();
    }

    private String manualSourceName(PaymentLink link) {
        return link.getManualSource() == null ? null : link.getManualSource().name();
    }

    private String manualPaymentTypeName(PaymentLink link) {
        if (!isManualPayment(link) || isPaperInvoice(link)) {
            return null;
        }
        return manualPaymentType(link).name();
    }

    private ManualPaymentType manualPaymentType(PaymentLink link) {
        if (isPaperInvoice(link)) {
            return null;
        }
        if (link.getManualPaymentType() != null) {
            return link.getManualPaymentType();
        }
        return link.getPaymentMethod() == PaymentMethod.MANUAL_EXTERNAL_LINK
                ? ManualPaymentType.EXTERNAL_LINK
                : ManualPaymentType.MOBILE_BANK;
    }

    private Long manualTaskId(PaymentLink link) {
        ManualPaymentTask task = link.getManualPaymentTask();
        return task == null ? null : task.getId();
    }

    private String manualTaskTitle(PaymentLink link) {
        ManualPaymentTask task = link.getManualPaymentTask();
        if (task == null) {
            return "";
        }
        String recipient = normalize(task.getManualRecipientName());
        if (!recipient.isBlank()) {
            return recipient;
        }
        String label = normalize(task.getManualPaymentButtonLabel());
        return label.isBlank() ? "Ручное задание #" + task.getId() : label;
    }

    private PaymentProfile profileForDisplay(PaymentLink link) {
        if (link.getPaymentProfile() != null) {
            return link.getPaymentProfile();
        }
        String terminalKey = normalize(link.getTbankTerminalKey());
        if (!terminalKey.isBlank()) {
            Optional<PaymentProfile> byTerminal = paymentProfileService.findByTerminalKey(terminalKey);
            if (byTerminal.isPresent()) {
                return byTerminal.get();
            }
        }
        String profileCode = normalize(link.getPaymentProfileCode());
        if (!profileCode.isBlank()) {
            Optional<PaymentProfile> byCode = paymentProfileService.findByCode(profileCode);
            if (byCode.isPresent()) {
                return byCode.get();
            }
        }
        return selectProfile(link.getOrder());
    }

    private void markFinalBankStatus(
            PaymentLink link,
            PaymentLinkStatus status,
            String providerTerminalStatus
    ) {
        link.setStatus(status);
        link.setProviderTerminalStatus(normalize(providerTerminalStatus).toUpperCase(Locale.ROOT));
        link.setLastError(null);
        scheduleCommonInvoiceStandalonePaymentReversal(link, status);
    }

    private void scheduleCommonInvoiceStandalonePaymentReversal(
            PaymentLink link,
            PaymentLinkStatus terminalStatus
    ) {
        if (terminalStatus != PaymentLinkStatus.REVERSED
                && terminalStatus != PaymentLinkStatus.PARTIAL_REVERSED
                && terminalStatus != PaymentLinkStatus.REFUNDED
                && terminalStatus != PaymentLinkStatus.PARTIAL_REFUNDED) {
            return;
        }
        CommonBillingService commonBillingService = commonBillingServiceProvider.getIfAvailable();
        Order order = link == null ? null : link.getOrder();
        if (commonBillingService == null || link == null || link.getId() == null
                || order == null || order.getId() == null) {
            return;
        }
        Long orderId = order.getId();
        Long paymentLinkId = link.getId();
        Runnable reconciliation = () -> {
            try {
                commonBillingService.applyStandalonePaymentReversal(
                        orderId,
                        paymentLinkId,
                        terminalStatus
                );
            } catch (RuntimeException ex) {
                // The durable source link and provider status remain available for
                // the next common-invoice operation to fail closed. Do not roll
                // back an already committed provider webhook acknowledgement.
                log.error(
                        "Failed to quarantine common invoice after terminal payment reversal: orderId={}, linkId={}, status={}",
                        orderId,
                        paymentLinkId,
                        terminalStatus,
                        ex
                );
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            // Provider reconciliation owns PaymentLink first. Running the common
            // invoice path before commit would invert the global Order ->
            // PaymentLink -> CommonInvoice lock order.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    reconciliation.run();
                }
            });
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            log.warn(
                    "Skipped immediate common-invoice reversal quarantine because transaction synchronization is unavailable: orderId={}, linkId={}",
                    orderId,
                    paymentLinkId
            );
            return;
        }
        reconciliation.run();
    }

    private PaymentLinkStatus statusAfterUnsafeProviderUrl(String paymentId) {
        return normalize(paymentId).isBlank()
                ? PaymentLinkStatus.FAILED
                : PaymentLinkStatus.NEEDS_RECONCILIATION;
    }

    private void quarantineUnsafeProviderTarget(
            PaymentLink link,
            PaymentMethod paymentMethod,
            String errorCode,
            String reason
    ) {
        link.setStatus(statusAfterUnsafeProviderUrl(link.getTbankPaymentId()));
        link.setPaymentMethod(paymentMethod);
        link.setPaymentUrl(null);
        if (paymentMethod == PaymentMethod.SBP_QR) {
            link.setSbpQrPayload(null);
            link.setSbpQrImage(null);
            link.setSbpQrDataType(null);
            link.setSbpQrCreatedAt(null);
        }
        if (link.getInitiatedAt() == null && !normalize(link.getTbankPaymentId()).isBlank()) {
            link.setInitiatedAt(LocalDateTime.now());
        }
        link.setLastError(limit(errorCode + ": " + normalize(reason), 512));
        paymentLinkRepository.save(link);
    }

    private boolean isFinalStatus(PaymentLinkStatus status) {
        return status == PaymentLinkStatus.TEST_CONFIRMED
                || status == PaymentLinkStatus.CONFIRMED
                || status == PaymentLinkStatus.AMOUNT_MISMATCH
                || status == PaymentLinkStatus.REJECTED
                || status == PaymentLinkStatus.CANCELED
                || status == PaymentLinkStatus.REVERSED
                || status == PaymentLinkStatus.PARTIAL_REVERSED
                || status == PaymentLinkStatus.REFUNDED
                || status == PaymentLinkStatus.PARTIAL_REFUNDED
                || status == PaymentLinkStatus.EXPIRED;
    }

    private PaymentLinkStatus statusAfterCancel(String status) {
        return switch (normalize(status).toUpperCase()) {
            case "REFUNDED" -> PaymentLinkStatus.REFUNDED;
            case "PARTIAL_REFUNDED" -> PaymentLinkStatus.PARTIAL_REFUNDED;
            case "REVERSED" -> PaymentLinkStatus.REVERSED;
            case "PARTIAL_REVERSED" -> PaymentLinkStatus.PARTIAL_REVERSED;
            case "CANCELED" -> PaymentLinkStatus.CANCELED;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Т-Банк вернул неподтвержденный статус возврата"
            );
        };
    }

    private BigDecimal payableSum(Order order) {
        BigDecimal baseSum = order.getSum() == null ? BigDecimal.ZERO : order.getSum();
        BadReviewTaskSummary summary = badReviewTaskService.getSummaryForOrder(order.getId());
        BigDecimal extra = summary == null ? BigDecimal.ZERO : summary.doneSum();
        return baseSum.add(extra);
    }

    private long amountKopecks(BigDecimal amount) {
        return amount
                .setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2)
                .longValue();
    }

    private BigDecimal amountRubles(long amountKopecks) {
        return BigDecimal.valueOf(amountKopecks, 2);
    }

    private String description(Order order) {
        return PAYMENT_SERVICE_NAME;
    }

    private String paymentCopyText(
            PaymentLink link,
            String url,
            ManualRouteReadView requisites
    ) {
        if (isPaperInvoice(link)) {
            String text = "Здравствуйте, ваш заказ выполнен. К оплате: "
                    + amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString()
                    + " руб.\n\n"
                    + paymentInstructionText(link, "", requisites)
                    + "\n\n"
                    + paymentAfterword(link);
            return withOrderHeading(link.getOrder(), text);
        }
        if (isDirectRecipientMobileBankPayment(link, requisites)) {
            return withOrderHeading(
                    link == null ? null : link.getOrder(),
                    directRecipientMobileBankPaymentCopyText(link, requisites)
            );
        }
        String template = appSettingService.getString(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_LINK_COPY_TEXT,
                ScheduledClientMessageService.DEFAULT_PAYMENT_LINK_COPY_TEXT
        );
        if (template == null || template.isBlank()) {
            template = ScheduledClientMessageService.DEFAULT_PAYMENT_LINK_COPY_TEXT;
        }
        String afterword = paymentAfterword(link);
        String text = renderPaymentTemplate(template, Map.ofEntries(
                Map.entry("company", companyTitle(link.getOrder())),
                Map.entry("filial", filialTitle(link.getOrder())),
                Map.entry("companyAndFilial", heading(link.getOrder())),
                Map.entry("sum", amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString()),
                Map.entry("paymentInstruction", paymentInstructionText(link, url, requisites)),
                Map.entry("paymentLink", paymentLinkValue(link, url, requisites)),
                Map.entry("tbankPaymentLink", url),
                Map.entry("recipient", requisites.recipientName()),
                Map.entry("comment", requisites.comment()),
                Map.entry("paymentAfterword", afterword),
                Map.entry("afterword", afterword)
        ));
        String clientText = isManualPayment(link) ? text : removeReceiptRequest(text);
        return withOrderHeading(link == null ? null : link.getOrder(), clientText);
    }

    private boolean isDirectRecipientMobileBankPayment(PaymentLink link, ManualRouteReadView requisites) {
        return isManualPayment(link)
                && manualPaymentType(link) == ManualPaymentType.MOBILE_BANK
                && requisites != null
                && requisites.available()
                && (requisites.contractorRoute() || link.getManualSource() == ManualPaymentSource.MANUAL_TASK);
    }

    private String directRecipientMobileBankPaymentCopyText(PaymentLink link, ManualRouteReadView requisites) {
        StringBuilder text = new StringBuilder()
                .append("Здравствуйте, ваш заказ выполнен. К оплате: ")
                .append(amountRubles(link.getAmountKopecks()).stripTrailingZeros().toPlainString())
                .append(" руб.")
                .append("\n\n")
                .append(mobileBankPaymentLine(requisites.phone()))
                .append('\n')
                .append("Получатель: ")
                .append(requisites.recipientName());
        String bankName = normalize(requisites.bankName());
        if (!bankName.isBlank()) {
            text.append('\n').append("Банк: ").append(bankName);
        }
        text.append("\n\n").append(paymentAfterword(link));
        return normalizeText(text.toString());
    }

    public record PaymentInstructionPreparation(
            ManagerPaymentLinkResponse response,
            boolean createdFresh
    ) {
    }

    public record PaymentLinkReconcileResult(
            Long linkId,
            PaymentLinkStatus statusBefore,
            PaymentLinkStatus statusAfter,
            boolean changed
    ) {
    }

    private String paymentInstructionText(PaymentLink link, String url) {
        return paymentInstructionText(link, url, manualRouteReadView(link));
    }

    private String paymentInstructionText(
            PaymentLink link,
            String url,
            ManualRouteReadView requisites
    ) {
        if (isPaperInvoice(link)) {
            return "Оплата производится по выставленному счёту. Документ будет отправлен в этот чат.";
        }
        if (!isManualPayment(link)) {
            return "Ссылка на оплату: " + url;
        }
        if (requisites.contractorRoute() && !requisites.available()) {
            return "";
        }
        String bankName = requisites.bankName();
        String comment = requisites.comment();
        if (manualPaymentType(link) == ManualPaymentType.EXTERNAL_LINK) {
            return manualPaymentInstruction(
                    "Ссылка на оплату: " + requisites.paymentUrl(),
                    requisites.recipientName(),
                    bankName,
                    comment
            );
        }
        return manualPaymentInstruction(
                mobileBankPaymentLine(requisites.phone()),
                requisites.recipientName(),
                bankName,
                comment
        );
    }

    private String mobileBankPaymentLine(String rawValue) {
        String value = normalize(rawValue);
        return "Оплата по мобильному банку: " + value;
    }

    private boolean looksLikeCardNumber(String value) {
        String normalized = ContractorPaymentTransferNumber.normalize(value);
        return normalized.matches("[0-9]{16,19}");
    }

    private String manualPaymentInstruction(
            String paymentLine,
            String recipient,
            String bankName,
            String comment
    ) {
        String cleanBankName = normalize(bankName);
        String cleanComment = normalize(comment);
        StringBuilder instruction = new StringBuilder()
                .append(paymentLine)
                .append('\n')
                .append("Получатель: ")
                .append(recipient);
        if (!cleanBankName.isBlank()) {
            instruction.append('\n').append("Банк: ").append(cleanBankName);
        }
        if (!cleanComment.isBlank()) {
            instruction.append('\n').append("Комментарий: ").append(cleanComment);
        }
        return instruction.toString();
    }

    private String paymentAfterword(PaymentLink link) {
        if (isPaperInvoice(link)) {
            return "После оплаты отправьте платёжное поручение в этот чат.";
        }
        if (!isManualPayment(link)) {
            return "";
        }
        return "После оплаты отправьте чек в этот чат.";
    }

    private String removeReceiptRequest(String text) {
        return normalizeText(text
                .replaceAll("(?iu)\\n?\\s*После оплаты отправьте чек в этот чат\\.?", "")
                .replaceAll("(?iu)\\n?\\s*Пришлите чек,? пожалуйста,? как оплатите\\.?", ""));
    }

    private String paymentLinkValue(
            PaymentLink link,
            String url,
            ManualRouteReadView requisites
    ) {
        if (isPaperInvoice(link)) {
            return "";
        }
        if (!isManualPayment(link)) {
            return url;
        }
        if (manualPaymentType(link) == ManualPaymentType.EXTERNAL_LINK) {
            return requisites.paymentUrl();
        }
        return requisites.phone();
    }

    private String renderPaymentTemplate(String template, Map<String, String> variables) {
        String result = template == null ? "" : template;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue() == null ? "" : entry.getValue());
        }
        return result
                .replace("\r\n", "\n")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private String normalizeText(String result) {
        return (result == null ? "" : result)
                .replace("\r\n", "\n")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private String withOrderHeading(Order order, String text) {
        String cleanText = normalizeText(text);
        String orderHeading = heading(order);
        if (orderHeading.isBlank()
                || cleanText.equals(orderHeading)
                || cleanText.startsWith(orderHeading + "\n")) {
            return cleanText;
        }
        return normalizeText(orderHeading + "\n\n" + cleanText);
    }

    private String manualComment(PaymentLink link) {
        String stored = manualRouteReadView(link).comment();
        if (!stored.isBlank()) {
            return stored;
        }
        return "";
    }

    private String manualComment(String template, PaymentLink link) {
        String clean = limit(template, 255);
        if (clean.isBlank()) {
            return null;
        }
        String comment = limit(clean.replace("{orderId}", orderIdText(link)), 255);
        return comment.isBlank() ? null : comment;
    }

    private String orderIdText(PaymentLink link) {
        Long orderId = link.getOrder() == null ? null : link.getOrder().getId();
        return orderId == null ? "" : String.valueOf(orderId);
    }

    private String heading(Order order) {
        String company = companyTitle(order);
        String filial = filialTitle(order);
        if (company.isBlank()) {
            return filial;
        }
        if (filial.isBlank()) {
            return company;
        }
        return company + " - " + filial;
    }

    private String companyTitle(Order order) {
        Company company = order == null ? null : order.getCompany();
        return company == null ? "" : normalize(company.getTitle());
    }

    private String filialTitle(Order order) {
        Filial filial = order == null ? null : order.getFilial();
        return filial == null ? "" : normalize(filial.getTitle());
    }

    private String defaultPayerEmail(Order order) {
        Company company = order == null ? null : order.getCompany();
        return company == null ? "" : normalizeEmail(company.getLastPayerEmail());
    }

    private void rememberCompanyPayerEmail(PaymentLink link) {
        Order order = link.getOrder();
        Company company = order == null ? null : order.getCompany();
        String payerEmail = normalizeEmail(link.getPayerEmail());
        if (company == null || payerEmail.isBlank()) {
            return;
        }
        company.setLastPayerEmail(payerEmail);
        company.setLastPayerEmailAt(LocalDateTime.now());
    }

    private String publicPaymentUrl(PaymentLink link) {
        return properties.getPublicBaseUrl() + "/pay/" + link.getToken();
    }

    private String publicDocumentUrl(String path) {
        String baseUrl = normalize(properties.getPublicBaseUrl());
        if (baseUrl.isBlank()) {
            return path;
        }
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl + path;
    }

    private String tbankOrderId(PaymentLink link) {
        if (link.getTbankOrderId() != null && !link.getTbankOrderId().isBlank()) {
            return link.getTbankOrderId();
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Long orderId = link.getOrder() == null ? 0L : link.getOrder().getId();
        return ("o" + orderId + "-" + suffix).substring(0, Math.min(36, ("o" + orderId + "-" + suffix).length()));
    }

    private String paymentMethodName(PaymentLink link) {
        return link.getPaymentMethod() == null ? PaymentMethod.BANK_FORM.name() : link.getPaymentMethod().name();
    }

    private boolean isManualPayment(PaymentLink link) {
        return link != null && MANUAL_PAYMENT_METHODS.contains(link.getPaymentMethod());
    }

    private String newToken() {
        byte[] bytes = new byte[24];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String normalizeEmail(String email) {
        return normalize(email).toLowerCase();
    }

    private String validatedReceiptUrl(String value) {
        String normalized = normalize(value);
        if (normalized.isBlank()) {
            return "";
        }
        if (normalized.length() > 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ссылка на чек не должна превышать 1024 символа");
        }
        try {
            URI uri = URI.create(normalized);
            String scheme = normalize(uri.getScheme()).toLowerCase(Locale.ROOT);
            if (!("http".equals(scheme) || "https".equals(scheme))
                    || normalize(uri.getHost()).isBlank()
                    || uri.getUserInfo() != null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Ссылка на чек должна быть безопасной ссылкой http/https"
                );
            }
            return normalized;
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ссылка на чек имеет неверный формат");
        }
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private String cleanDeviceType(String value) {
        String clean = normalize(value).toLowerCase(Locale.ROOT);
        return "desktop".equals(clean) ? "desktop" : "mobile";
    }

    private int featuredBankRank(String bankName) {
        String clean = normalize(bankName).toLowerCase(Locale.ROOT);
        for (int i = 0; i < FEATURED_SBP_BANK_PATTERNS.size(); i++) {
            if (clean.contains(FEATURED_SBP_BANK_PATTERNS.get(i))) {
                return i;
            }
        }
        return FEATURED_SBP_BANK_PATTERNS.size();
    }

    private String limit(String value, int maxLength) {
        String clean = normalize(value);
        if (clean.length() <= maxLength) {
            return clean;
        }
        return clean.substring(0, maxLength);
    }

    private record VerifiedWebhookProfile(PaymentProfile profile, TbankPaymentProfile runtimeProfile) {
    }

    private record SbpBankListRequest(
            TbankPaymentProfile runtimeProfile,
            TbankGetQrBankListCommand command
    ) {
    }

    private interface ProviderStateObservation {
        Long linkId();

        Long orderId();

        String token();

        long amountKopecks();

        PaymentLinkStatus status();
    }

    private record BankStateObservation(
            Long linkId,
            Long orderId,
            String token,
            String paymentId,
            String tbankOrderId,
            String terminalKey,
            long amountKopecks,
            PaymentLinkStatus status,
            TbankGetStateResponse state
    ) implements ProviderStateObservation {
    }

    private record TochkaStateObservation(
            Long linkId,
            Long orderId,
            String token,
            String operationId,
            String paymentLinkId,
            String merchantId,
            String customerCode,
            boolean testMode,
            long amountKopecks,
            PaymentLinkStatus status,
            PaymentMethod paymentMethod,
            Long profileId,
            TochkaPaymentMode expectedMode,
            MappedPayment mapped,
            String failureReason
    ) implements ProviderStateObservation {
    }

    private record PublicBankStateProbe(
            boolean attempted,
            LocalDateTime attemptedAt,
            ProviderStateObservation observation
    ) {
        private static PublicBankStateProbe skipped() {
            return new PublicBankStateProbe(false, null, null);
        }
    }

    private record CancelReservation(
            Long linkId,
            Long orderId,
            PaymentLinkStatus status,
            String nonce,
            String paymentId,
            String tbankOrderId,
            long amountKopecks,
            String terminalKey,
            Long profileId,
            PaymentMethod paymentMethod,
            TbankPaymentProfile runtimeProfile,
            TochkaPaymentProfile tochkaProfile
    ) {
    }

    private record ManualCardPaymentPlan(
            Long linkId,
            Long orderId,
            String paymentId,
            String tbankOrderId,
            long amountKopecks,
            CancelReservation cancelReservation
    ) {
    }

    private record OrderManualCardRoute(Long linkId, long amountKopecks) {
    }

    private record SourceConfirmationResult(
            List<Long> sourceIds,
            List<Long> recipientNotificationSourceIds
    ) {
    }

    private record ManualCardPaymentContext(ManualCardPaymentMode mode, String reason) {
    }

    private enum ManualCardPaymentMode {
        OWNER_VERIFIED,
        MANAGER_REPORTED
    }

    private enum BankInitReservationRecovery {
        NONE,
        ACTIVE,
        RETRYABLE_RECOVERED,
        QUARANTINED
    }

    private enum BankInitMode {
        BANK_FORM(PaymentMethod.BANK_FORM),
        SBP_QR(PaymentMethod.SBP_QR);

        private final PaymentMethod paymentMethod;

        BankInitMode(PaymentMethod paymentMethod) {
            this.paymentMethod = paymentMethod;
        }

        private PaymentMethod paymentMethod() {
            return paymentMethod;
        }
    }

    private record BankInitReservation(
            Long linkId,
            Long orderId,
            String token,
            String nonce,
            String tbankOrderId,
            String paymentId,
            String paymentUrl,
            long amountKopecks,
            String description,
            String email,
            String bankId,
            String terminalKey,
            TbankPaymentProfile runtimeProfile,
            TochkaPaymentProfile tochkaProfile,
            BankInitMode mode,
            PublicPaymentInitResponse cachedResponse
    ) {
    }

    private record TochkaInitRecoveryObservation(
            boolean found,
            String nonce,
            LocalDateTime leaseUntil,
            Long profileId,
            TochkaPaymentMode expectedMode,
            TochkaPaymentProfile runtimeProfile,
            PaymentOperation operation,
            MappedPayment mapped,
            String paymentUrl,
            String failureReason
    ) {
        private static TochkaInitRecoveryObservation notFound(
                String nonce,
                LocalDateTime leaseUntil,
                Long profileId,
                TochkaPaymentMode expectedMode,
                TochkaPaymentProfile runtimeProfile
        ) {
            return new TochkaInitRecoveryObservation(
                    false, nonce, leaseUntil, profileId, expectedMode, runtimeProfile,
                    null, null, null, null
            );
        }

        private static TochkaInitRecoveryObservation found(
                String nonce,
                LocalDateTime leaseUntil,
                Long profileId,
                TochkaPaymentMode expectedMode,
                TochkaPaymentProfile runtimeProfile,
                PaymentOperation operation,
                MappedPayment mapped,
                String paymentUrl
        ) {
            return new TochkaInitRecoveryObservation(
                    true, nonce, leaseUntil, profileId, expectedMode, runtimeProfile,
                    operation, mapped, paymentUrl, null
            );
        }

        private static TochkaInitRecoveryObservation failed(
                String nonce,
                LocalDateTime leaseUntil,
                Long profileId,
                String failureReason
        ) {
            return new TochkaInitRecoveryObservation(
                    false, nonce, leaseUntil, profileId, null, null,
                    null, null, null, failureReason
            );
        }
    }

    private record BankInitApplyResult(
            PublicPaymentInitResponse response,
            String paymentId,
            String paymentUrl,
            HttpStatus errorStatus,
            String errorReason
    ) {
        private static BankInitApplyResult success(
                PublicPaymentInitResponse response,
                String paymentId,
                String paymentUrl
        ) {
            return new BankInitApplyResult(response, paymentId, paymentUrl, null, null);
        }

        private static BankInitApplyResult error(HttpStatus status, String reason) {
            return new BankInitApplyResult(null, null, null, status, reason);
        }
    }

    private record PublicLinkRefresh(
            PublicPaymentLinkResponse response,
            Long linkId,
            Long orderId,
            boolean replacementRequired
    ) {
    }

    private record ManualRouteReadView(
            boolean contractorRoute,
            boolean available,
            String phone,
            String recipientName,
            String bankName,
            String paymentUrl,
            String comment
    ) {
        private static ManualRouteReadView activeContractor(
                ContractorPaymentRequisitesSnapshot snapshot,
                String normalizedRecipientName
        ) {
            return new ManualRouteReadView(
                    true,
                    true,
                    normalizeValue(snapshot.paymentPhone()),
                    normalizeValue(normalizedRecipientName),
                    normalizeValue(snapshot.bankName()),
                    "",
                    normalizeValue(snapshot.paymentComment())
            );
        }

        private static ManualRouteReadView redactedContractor() {
            return new ManualRouteReadView(true, false, "", "", "", "", "");
        }

        private static ManualRouteReadView empty() {
            return new ManualRouteReadView(false, false, "", "", "", "", "");
        }

        private static String normalizeValue(String value) {
            return value == null ? "" : value.trim();
        }
    }
}
