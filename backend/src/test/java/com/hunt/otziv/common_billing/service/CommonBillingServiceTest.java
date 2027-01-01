package com.hunt.otziv.common_billing.service;

import com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary;
import com.hunt.otziv.bad_reviews.service.BadReviewTaskService;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.repository.CompanyRepository;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import com.hunt.otziv.client_messages.dto.TelegramTransferCopyButton;
import com.hunt.otziv.client_messages.service.ClientChatMessageSender;
import com.hunt.otziv.client_messages.service.PaymentInvoiceRetryScheduler;
import com.hunt.otziv.common_billing.dto.CommonBillingAccountRequest;
import com.hunt.otziv.common_billing.dto.CommonBillingAccountResponse;
import com.hunt.otziv.common_billing.dto.CommonManualPaymentAttributionRequest;
import com.hunt.otziv.common_billing.dto.CommonManualPaymentAttributionRowRequest;
import com.hunt.otziv.common_billing.dto.CommonInvoiceDetailsResponse;
import com.hunt.otziv.common_billing.dto.CommonInvoiceCloseRequest;
import com.hunt.otziv.common_billing.dto.CommonInvoiceManualCardPaymentRequest;
import com.hunt.otziv.common_billing.dto.InvoicePaymentModeChangeRequest;
import com.hunt.otziv.common_billing.dto.CommonInvoiceSummaryResponse;
import com.hunt.otziv.common_billing.dto.CommonInvoicePaymentInitCheckRequest;
import com.hunt.otziv.common_billing.dto.CommonInvoicePaymentRouteChangeRequest;
import com.hunt.otziv.common_billing.dto.CommonInvoicePaymentRouteChangeTarget;
import com.hunt.otziv.common_billing.dto.ManualPaymentConfirmationRequest;
import com.hunt.otziv.common_billing.model.CommonBillingAccount;
import com.hunt.otziv.common_billing.model.CommonBillingAccountCompany;
import com.hunt.otziv.common_billing.model.CommonInvoice;
import com.hunt.otziv.common_billing.model.CommonInvoiceOrder;
import com.hunt.otziv.common_billing.model.CommonInvoicePaymentRef;
import com.hunt.otziv.common_billing.model.CommonInvoiceStatus;
import com.hunt.otziv.common_billing.repository.CommonBillingAccountCompanyRepository;
import com.hunt.otziv.common_billing.repository.CommonBillingAccountRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoiceBoardQueryRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoiceOrderRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoicePaymentRefRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoicePaymentNotificationOutboxRepository;
import com.hunt.otziv.common_billing.repository.CommonInvoiceRepository;
import com.hunt.otziv.config.metrics.R0ObservabilityMetrics;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.contractor_payments.dto.ContractorPaymentRequisitesSnapshot;
import com.hunt.otziv.contractor_payments.model.ContractorPaymentAllocation;
import com.hunt.otziv.contractor_payments.model.ContractorRecipientType;
import com.hunt.otziv.contractor_payments.service.ContractorActualPaymentAttributionFlowPolicy;
import com.hunt.otziv.contractor_payments.service.ContractorCompletionRewardService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService.FrozenCommonRouteAction;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentShadowService;
import com.hunt.otziv.manager.service.ManagerPermissionService;
import com.hunt.otziv.p_products.dto.OrderDTOList;
import com.hunt.otziv.p_products.deletion.service.OrderDeletionService;
import com.hunt.otziv.p_products.mapper.OrderDtoMapper;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.model.OrderStatus;
import com.hunt.otziv.p_products.next_order.service.NextOrderRequestService;
import com.hunt.otziv.p_products.api.NextOrderRequests;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.p_products.review.service.OrderAggregateMutationLockService;
import com.hunt.otziv.p_products.review.service.OrderPublicationApprovalService;
import com.hunt.otziv.p_products.service.OrderStatusService;
import com.hunt.otziv.p_products.service.OrderTransactionService;
import com.hunt.otziv.p_products.status.service.OrderStatusTransitionService;
import com.hunt.otziv.payments.config.TbankPaymentProperties;
import com.hunt.otziv.payments.dto.TbankCancelResponse;
import com.hunt.otziv.payments.dto.TbankGetStateResponse;
import com.hunt.otziv.payments.dto.TbankInitCommand;
import com.hunt.otziv.payments.dto.TbankInitResponse;
import com.hunt.otziv.payments.dto.TbankPaymentProfile;
import com.hunt.otziv.payments.dto.PaymentRouteSelection;
import com.hunt.otziv.payments.model.PaymentProfile;
import com.hunt.otziv.payments.model.ManualPaymentSource;
import com.hunt.otziv.payments.model.ManualPaymentType;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import com.hunt.otziv.payments.model.InvoicePaymentMode;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import com.hunt.otziv.payments.service.PaymentProfileService;
import com.hunt.otziv.payments.service.PaymentLinkService;
import com.hunt.otziv.payments.service.PaymentIssueReminderService;
import com.hunt.otziv.payments.service.ManualPaymentTaskService;
import com.hunt.otziv.payments.service.ManualPaymentTaskReceiptIntegrationService;
import com.hunt.otziv.payments.service.TbankClient;
import com.hunt.otziv.payments.service.TbankRuntimeSettingsService;
import com.hunt.otziv.payments.service.TbankTokenSigner;
import com.hunt.otziv.payments.service.ManualPaymentAutoConfirmationService;
import com.hunt.otziv.payments.service.ManualCardPaymentReviewNotificationService;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.ApiMeta;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.CreatePaymentResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.CreatePaymentResponseData;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentInfoData;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentInfoResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentOperation;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.RefundResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.RefundResponseData;
import com.hunt.otziv.payments.tochka.dto.TochkaCreatePaymentCommand;
import com.hunt.otziv.payments.tochka.dto.TochkaAcquiringInternetPaymentWebhook;
import com.hunt.otziv.payments.tochka.dto.TochkaPaymentProfile;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentMethod;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentMode;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentObject;
import com.hunt.otziv.payments.tochka.model.TochkaTaxSystemCode;
import com.hunt.otziv.payments.tochka.model.TochkaVatType;
import com.hunt.otziv.payments.tochka.service.TochkaClient;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentOperationMapper;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentOperationMapper.MappedPayment;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentProfileResolver;
import com.hunt.otziv.payments.tochka.service.TochkaProviderException;
import com.hunt.otziv.review_recovery.service.ReviewRecoveryGateService;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.u_users.model.Role;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.u_users.repository.ManagerRepository;
import com.hunt.otziv.u_users.service.UserService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.security.cert.CertPathBuilderException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.ResourceAccessException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.CaughtFailureStage.CLOSE_ORDER;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.CaughtFailureStage.OPEN_NEXT_ORDER;
import static com.hunt.otziv.config.metrics.R0ObservabilityMetrics.TransactionFlow.COMMON_INVOICE_CLOSE;

@ExtendWith(MockitoExtension.class)
class CommonBillingServiceTest {

    @Mock
    private CommonBillingAccountRepository accountRepository;
    @Mock
    private CommonBillingAccountCompanyRepository accountCompanyRepository;
    @Mock
    private CommonInvoiceBoardQueryRepository invoiceBoardQueryRepository;
    @Mock
    private CommonInvoiceRepository invoiceRepository;
    @Mock
    private CommonInvoiceOrderRepository invoiceOrderRepository;
    @Mock
    private CommonInvoicePaymentRefRepository paymentRefRepository;

    private CommonInvoiceBadReviewBankRepricing badReviewBank;
    @Mock
    private CommonInvoicePaymentNotificationOutboxRepository paymentNotificationOutboxRepository;
    @Mock
    private CompanyRepository companyRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderAggregateMutationLockService orderAggregateMutationLockService;
    @Mock
    private PaymentLinkRepository paymentLinkRepository;
    @Mock
    private PaymentLinkService paymentLinkService;
    @Mock
    private PaymentIssueReminderService paymentIssueReminderService;
    @Mock
    private ManualPaymentTaskService manualPaymentTaskService;
    @Mock
    private ManualPaymentTaskReceiptIntegrationService taskReceiptIntegrationService;
    @Mock
    private ManagerRepository managerRepository;
    @Mock
    private OrderDtoMapper orderDtoMapper;
    @Mock
    private OrderStatusService orderStatusService;
    @Mock
    private OrderTransactionService orderTransactionService;
    @Mock
    private OrderStatusTransitionService orderStatusTransitionService;
    @Mock
    private NextOrderRequestService nextOrderRequestService;
    @Mock
    private NextOrderRequests nextOrderRequests;
    @Mock
    private BadReviewTaskService badReviewTaskService;
    @Mock
    private ManagerPermissionService managerPermissionService;
    @Mock
    private UserService userService;
    @Mock
    private com.hunt.otziv.client_messages.api.ClientMessageDelivery messageSender;
    @Mock
    private CommonInvoiceMessageQueue messageQueue;
    @Mock
    private PaymentInvoiceRetryScheduler paymentInvoiceRetryScheduler;
    @Mock
    private CommonInvoicePublicationBlockerService publicationBlockerService;
    @Mock
    private ManualPaymentAutoConfirmationService manualPaymentAutoConfirmationService;
    @Mock
    private ManualCardPaymentReviewNotificationService manualCardPaymentReviewNotificationService;
    @Mock
    private PaperInvoiceManagerNotificationService paperInvoiceManagerNotificationService;
    @Mock
    private AppSettingService appSettingService;
    @Mock
    private ContractorCompletionRewardService contractorCompletionRewardService;
    @Mock
    private ContractorPaymentLiveRoutingService contractorPaymentLiveRoutingService;
    @Mock
    private ContractorPaymentShadowService contractorPaymentShadowService;
    @Mock
    private CommonManualPaymentAttributionCoordinator commonManualPaymentAttributionCoordinator;
    private CommonOwnerReceiptApprovals ownerReceipts;
    @Mock
    private ContractorActualPaymentAttributionFlowPolicy actualPaymentAttributionFlowPolicy;
    @Mock
    private TbankRuntimeSettingsService runtimeSettingsService;
    @Mock
    private PaymentProfileService paymentProfileService;
    @Mock
    private TbankClient tbankClient;
    @Mock
    private TbankTokenSigner tokenSigner;
    @Mock
    private TochkaPaymentProfileResolver tochkaPaymentProfileResolver;
    @Mock
    private TochkaClient tochkaClient;
    @Mock
    private TochkaPaymentOperationMapper tochkaPaymentOperationMapper;
    @Mock
    private TbankPaymentProperties properties;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private EntityManager entityManager;
    @Mock
    private ReviewRecoveryGateService recoveryGateService;
    @Mock
    private OrderPublicationApprovalService publicationApprovalService;
    @Mock
    private ObjectProvider<OrderPublicationApprovalService> publicationApprovalServiceProvider;
    @Mock
    private ObjectProvider<OrderDeletionService> orderDeletionServiceProvider;
    @Mock
    private OrderDeletionService orderDeletionService;
    @Mock
    private R0ObservabilityMetrics observabilityMetrics;

    @Test
    void paidCommonInvoicePositionCompletesOnlyMatchingFailClosedWarning() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setPaymentMethod(CommonInvoiceSettlementService.PAYMENT_METHOD_MANUAL);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        CommonInvoiceOrder settled = item(invoice, order(101L));
        settled.setPaid(true);
        settled.setPaidAt(LocalDateTime.now());
        settled.getOrder().setStatus(status("Оплачено"));
        CommonInvoiceOrder sibling = item(invoice, order(102L));
        CommonInvoiceSettlementService settlement =
                (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");

        settlement.completePaidCommonInvoiceOrderIssue(invoice, settled);
        settlement.completePaidCommonInvoiceOrderIssue(invoice, sibling);

        verify(paymentIssueReminderService).completePaidCommonInvoiceOrderIssueInCurrentTransaction(10L, 101L);
        verify(paymentIssueReminderService, never()).completePaidCommonInvoiceOrderIssueInCurrentTransaction(10L, 102L);
    }

    @Test
    void disputedOrMixedCommonInvoiceLeavesFailClosedWarningOpen() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setPaymentMethod(CommonInvoiceSettlementService.PAYMENT_METHOD_MANUAL);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(101L));
        item.setPaid(true);
        item.setPaidAt(LocalDateTime.now());
        item.getOrder().setStatus(status("Оплачено"));
        CommonInvoiceSettlementService settlement =
                (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");

        settlement.completePaidCommonInvoiceOrderIssue(invoice, item);
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setPaymentMethod(CommonInvoiceSettlementService.PAYMENT_METHOD_MIXED);
        settlement.completePaidCommonInvoiceOrderIssue(invoice, item);
        invoice.setPaymentMethod(CommonInvoiceSettlementService.PAYMENT_METHOD_MANUAL);
        invoice.setPaidKopecks(90_000L);
        settlement.completePaidCommonInvoiceOrderIssue(invoice, item);

        verify(paymentIssueReminderService, never())
                .completePaidCommonInvoiceOrderIssueInCurrentTransaction(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
    }

    @InjectMocks
    private CommonBillingService service;
    @Mock
    private com.hunt.otziv.payments.service.CommonInvoiceRouteSelector invoiceRouteSelector;
    private final Map<Long, CommonInvoicePaymentRef> paymentRefStore = new LinkedHashMap<>();
    private long nextPaymentRefId;

    private final Map<String, PreparedCommonInvoiceMessage> queuedMessages = new LinkedHashMap<>();
    private final Map<String, String> queuedStates = new LinkedHashMap<>();
    private final java.util.ArrayDeque<CommonInvoiceMessageQueue.Claim> queuedClaims = new java.util.ArrayDeque<>();
    private CommonInvoiceMessageWorker messageWorker;

    private void drainMessages() { messageWorker.tick(); }

    @BeforeEach
    void setUpLazyDependencies() {
        lenient().when(badReviewTaskService.prepareOrderAmounts(any())).thenReturn(new BadReviewTaskService.OrderAmounts(Map.of(), Map.of()));
        paymentRefStore.clear();
        queuedMessages.clear(); queuedStates.clear(); queuedClaims.clear();
        nextPaymentRefId = 10_000L;
        CommonInvoiceAfterCommitSender afterCommitSender = new CommonInvoiceAfterCommitSender(event -> {
            CommonInvoiceAfterCommitSender.Request request = (CommonInvoiceAfterCommitSender.Request) event;
            service.sendInvoiceAutomatically(request.invoiceId(), request.manual());
        });
        var waitingReminders = new CommonInvoiceWaitingReminders(messageQueue, messageSender);
        CommonInvoiceSettlementService settlement = new CommonInvoiceSettlementService(
                transactionManager, entityManager, accountRepository, invoiceRepository,
                invoiceOrderRepository, paymentRefRepository, paymentNotificationOutboxRepository,
                orderRepository, orderAggregateMutationLockService, paymentLinkRepository,
                new com.hunt.otziv.payments.service.StandalonePaymentStateService(paymentLinkRepository), afterCommitSender, waitingReminders,
                manualPaymentTaskService, paymentIssueReminderService, orderStatusService, badReviewTaskService, paymentInvoiceRetryScheduler,
                manualPaymentAutoConfirmationService, appSettingService, contractorPaymentShadowService,
                commonManualPaymentAttributionCoordinator, paymentProfileService, tokenSigner,
                tochkaPaymentProfileResolver, tochkaPaymentOperationMapper, recoveryGateService, observabilityMetrics
        );
        ReflectionTestUtils.setField(settlement, "orderTransactionService", orderTransactionService);
        ReflectionTestUtils.setField(settlement, "nextOrderRequestService", nextOrderRequestService);
        ReflectionTestUtils.setField(service, "settlementService", settlement);
        CommonInvoicePresenter presenter = new CommonInvoicePresenter(
                settlement, contractorPaymentLiveRoutingService, paymentProfileService, properties);
        CommonInvoiceCancellationService cancellation = new CommonInvoiceCancellationService(
                settlement, invoiceRepository, paymentRefRepository, paymentProfileService, tbankClient);
        ReflectionTestUtils.setField(service, "invoicePresenter", presenter);
        ReflectionTestUtils.setField(service, "invoiceCancellation", cancellation);
        CommonInvoiceInitializationService initialization = new CommonInvoiceInitializationService(
                messageQueue, waitingReminders, invoiceRouteSelector, presenter, settlement, entityManager,
                invoiceRepository, invoiceOrderRepository, paymentRefRepository, paymentLinkRepository,
                paymentIssueReminderService, contractorPaymentLiveRoutingService, contractorPaymentShadowService,
                taskReceiptIntegrationService, runtimeSettingsService, paymentProfileService, properties,
                tbankClient, tochkaPaymentProfileResolver, tochkaClient);
        ReflectionTestUtils.setField(service, "invoiceInitialization", initialization);
        CommonInvoiceCompositionService composition = new CommonInvoiceCompositionService(
                initialization, paymentRefRepository);
        CommonInvoiceDetailsAssembler detailsAssembler = new CommonInvoiceDetailsAssembler(
                presenter, composition, messageQueue, settlement, invoiceOrderRepository, paymentRefRepository,
                orderRepository, nextOrderRequests, orderDtoMapper, badReviewTaskService, paymentProfileService);
        ReflectionTestUtils.setField(service, "invoiceDetailsAssembler", detailsAssembler);
        CommonInvoiceDeliveryService delivery = new CommonInvoiceDeliveryService(
                detailsAssembler, initialization, presenter, settlement, invoiceRepository, invoiceOrderRepository,
                managerRepository, managerPermissionService, userService, messageSender, messageQueue,
                paperInvoiceManagerNotificationService, appSettingService);
        ReflectionTestUtils.setField(delivery, "orderStatusTransitionService", orderStatusTransitionService);
        ReflectionTestUtils.setField(service, "invoiceDelivery", delivery);
        messageWorker = new CommonInvoiceMessageWorker(messageQueue, delivery, messageSender);
        lenient().when(appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        lenient().doAnswer(inv -> {
            PreparedCommonInvoiceMessage prepared = inv.getArgument(0);
            if (!prepared.alreadyConfirmed() && queuedMessages.putIfAbsent(prepared.operationId(), prepared) == null) {
                queuedStates.put(prepared.operationId(), "QUEUED");
                queuedClaims.add(new CommonInvoiceMessageQueue.Claim(prepared.operationId(), prepared.invoiceId(), "QUEUED", 0, "claim"));
            }
            return null;
        }).when(messageQueue).enqueue(any());
        lenient().when(messageQueue.claim()).thenAnswer(inv -> Optional.ofNullable(queuedClaims.poll()));
        lenient().when(messageQueue.snapshot(anyString())).thenAnswer(inv -> queuedMessages.get(inv.getArgument(0)));
        lenient().when(messageQueue.unresolved(anyLong())).thenAnswer(inv -> queuedMessages.values().stream()
                .filter(p -> p.invoiceId().equals(inv.getArgument(0)) && !List.of("SENT", "SUPERSEDED").contains(queuedStates.get(p.operationId()))).findFirst());
        lenient().when(messageQueue.owns(any())).thenReturn(true);
        lenient().doAnswer(inv -> {
            CommonInvoiceMessageQueue.Claim claim = inv.getArgument(0);
            queuedStates.put(claim.operationId(), inv.getArgument(1)); return null;
        }).when(messageQueue).finish(any(), anyString(), nullable(String.class), anyInt(), anyBoolean());
        lenient().when(messageQueue.status(nullable(String.class))).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return queuedStates.containsKey(id) ? new com.hunt.otziv.client_messages.api.DeliveryOperation(id, queuedStates.get(id), 1, null) : null;
        });
        CommonInvoiceTochkaReconciliationService reconciliation = new CommonInvoiceTochkaReconciliationService(
                cancellation, settlement, entityManager, invoiceRepository, paymentRefRepository,
                paymentProfileService, tochkaPaymentProfileResolver, tochkaClient, tochkaPaymentOperationMapper);
        ReflectionTestUtils.setField(service, "invoiceReconciliation", reconciliation);
        ownerReceipts = org.mockito.Mockito.mock(CommonOwnerReceiptApprovals.class);
        org.mockito.Mockito.lenient().when(ownerReceipts.attach(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> call.getArgument(0));
        CommonInvoiceManualPaymentWorkflow manualPayments = new CommonInvoiceManualPaymentWorkflow(
                paymentLinkService, cancellation, delivery, detailsAssembler, settlement,
                invoiceRepository, invoiceOrderRepository, paymentRefRepository, paymentLinkRepository,
                manualCardPaymentReviewNotificationService, commonManualPaymentAttributionCoordinator,
                actualPaymentAttributionFlowPolicy, taskReceiptIntegrationService, paymentProfileService, tbankClient, ownerReceipts);
        ReflectionTestUtils.setField(service, "manualPaymentWorkflow", manualPayments);
        ReflectionTestUtils.setField(service, "invoiceRouteWorkflow", new CommonInvoicePaymentRouteWorkflow(
                org.mockito.Mockito.mock(com.hunt.otziv.p_products.api.PaperInvoiceOrderAutomation.class),manualPayments, delivery, detailsAssembler, invoiceRouteSelector, initialization, cancellation,
                presenter, settlement, accountRepository, invoiceRepository, invoiceOrderRepository,
                paymentRefRepository, paperInvoiceManagerNotificationService, contractorPaymentLiveRoutingService,
                taskReceiptIntegrationService, paymentProfileService, tbankClient));
        CommonInvoiceMembershipWorkflow membership = new CommonInvoiceMembershipWorkflow(
                manualPayments, composition, detailsAssembler, initialization, presenter, settlement, entityManager,
                accountCompanyRepository, invoiceRepository, invoiceOrderRepository, paymentRefRepository,
                orderRepository, orderAggregateMutationLockService, nextOrderRequests,
                paymentLinkRepository, orderStatusService, badReviewTaskService, appSettingService,
                publicationBlockerService,
                org.mockito.Mockito.mock(com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard.class));
        ReflectionTestUtils.setField(service, "invoiceMembershipWorkflow", membership);
        var billingProvider = org.mockito.Mockito.<org.springframework.beans.factory.ObjectProvider<CommonBillingService>>mock();
        var membershipProvider = org.mockito.Mockito.<org.springframework.beans.factory.ObjectProvider<CommonInvoiceMembershipWorkflow>>mock();
        lenient().when(billingProvider.getObject()).thenReturn(service);
        lenient().when(membershipProvider.getObject()).thenReturn(membership);
        badReviewBank = new CommonInvoiceBadReviewBankRepricing(invoiceRepository, invoiceOrderRepository, paymentRefRepository,
                (CommonInvoicePaymentRouteWorkflow) ReflectionTestUtils.getField(service, "invoiceRouteWorkflow"), settlement,
                billingProvider, membershipProvider);
        ReflectionTestUtils.setField(membership, "bankRepricing", badReviewBank);
        CommonBillingCompanyReconciliationWorkflow companyReconciliation = new CommonBillingCompanyReconciliationWorkflow(
                membership, manualPayments, initialization, settlement, accountRepository,
                accountCompanyRepository, invoiceRepository, invoiceOrderRepository, orderRepository,
                publicationBlockerService);
        ReflectionTestUtils.setField(service, "companyReconciliation", companyReconciliation);
        ReflectionTestUtils.setField(service, "accountWorkflow", new CommonBillingAccountWorkflow(
                companyReconciliation, membership, delivery, initialization, presenter, settlement,
                accountRepository, accountCompanyRepository, invoiceRepository, invoiceOrderRepository,
                companyRepository, managerRepository));
        CommonInvoiceBoardWorkflow boardWorkflow = new CommonInvoiceBoardWorkflow(
                membership, manualPayments, delivery, initialization, presenter, settlement,
                invoiceBoardQueryRepository, invoiceRepository, invoiceOrderRepository,
                badReviewTaskService, publicationBlockerService);
        ReflectionTestUtils.setField(service, "invoiceBoardWorkflow", boardWorkflow);
        CommonInvoiceArchiveWorkflow archiveWorkflow = new CommonInvoiceArchiveWorkflow(
                boardWorkflow, manualPayments, delivery, settlement, invoiceRepository, invoiceOrderRepository,
                nextOrderRequests, badReviewTaskService, managerPermissionService,
                contractorPaymentShadowService, taskReceiptIntegrationService, recoveryGateService);
        ReflectionTestUtils.setField(archiveWorkflow, "orderStatusTransitionService", orderStatusTransitionService);
        ReflectionTestUtils.setField(service, "invoiceArchiveWorkflow", archiveWorkflow);
        CommonInvoiceReviewApprovalWorkflow reviewApproval = new CommonInvoiceReviewApprovalWorkflow(
                membership, manualPayments, settlement, invoiceOrderRepository, publicationApprovalServiceProvider);
        ReflectionTestUtils.setField(service, "invoiceReviewApprovalWorkflow", reviewApproval);
        CommonInvoiceRecoveryWorkflow recoveryWorkflow = new CommonInvoiceRecoveryWorkflow(
                reviewApproval, membership, manualPayments, delivery, detailsAssembler, initialization,
                settlement, entityManager, invoiceRepository, invoiceOrderRepository, paymentRefRepository,
                paymentLinkService, contractorPaymentLiveRoutingService);
        ReflectionTestUtils.setField(service, "invoiceRecoveryWorkflow", recoveryWorkflow);
        ReflectionTestUtils.setField(service, "invoiceCheckoutWorkflow", new CommonInvoiceCheckoutWorkflow(
                boardWorkflow, manualPayments, detailsAssembler, initialization, settlement, entityManager,
                invoiceRepository, invoiceOrderRepository, contractorPaymentLiveRoutingService));
        ReflectionTestUtils.setField(service, "invoiceDeletionWorkflow", new CommonInvoiceDeletionWorkflow(
                recoveryWorkflow, manualPayments, delivery, initialization, invoiceRepository,
                invoiceOrderRepository, paymentRefRepository, orderDeletionServiceProvider));
        ReflectionTestUtils.setField(service, "invoicePositionPaymentWorkflow", new CommonInvoicePositionPaymentWorkflow(
                membership, manualPayments, settlement, invoiceRepository, invoiceOrderRepository,
                actualPaymentAttributionFlowPolicy));
        lenient().when(publicationApprovalServiceProvider.getObject()).thenReturn(publicationApprovalService);
        lenient().when(orderDeletionServiceProvider.getObject()).thenReturn(orderDeletionService);
        lenient().when(appSettingService.getBoolean(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_REMINDER_ENABLED,
                true
        )).thenReturn(true);
        lenient().when(appSettingService.getInt(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_REMINDER_INTERVAL_DAYS,
                2
        )).thenReturn(2);
        lenient().when(invoiceRouteSelector.selectCommonInvoiceRoute(any(), anyLong())).thenReturn(
                new PaymentRouteSelection(
                        TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK,
                        1L,
                        TbankPaymentProfile.PRIMARY_CODE,
                        "Основной магазин",
                        "",
                        null,
                        null,
                        null,
                        "",
                        "",
                        "",
                        "",
                        "",
                        ""
                )
        );
        lenient().when(paymentProfileService.lockByIdForRouting(1L)).thenAnswer(ignored -> paymentProfile());
        lenient().when(paymentProfileService.lockManagerForRouting(any(Manager.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(paymentProfileService.lockForRouting(any(PaymentProfile.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
        lenient().when(accountRepository.findByIdWithRelationsForUpdate(anyLong())).thenAnswer(invocation -> {
            CommonBillingAccount locked = account();
            locked.setId(invocation.getArgument(0));
            return Optional.of(locked);
        });
        lenient().when(paymentRefRepository.save(any(CommonInvoicePaymentRef.class))).thenAnswer(invocation -> {
            CommonInvoicePaymentRef ref = invocation.getArgument(0);
            if (ref.getId() == null) {
                ref.setId(nextPaymentRefId++);
            }
            paymentRefStore.put(ref.getId(), ref);
            return ref;
        });
        lenient().when(paymentRefRepository.findByIdForUpdate(anyLong())).thenAnswer(invocation ->
                Optional.ofNullable(paymentRefStore.get(invocation.getArgument(0)))
        );
        lenient().when(paymentRefRepository.findByTbankOrderId(anyString())).thenAnswer(invocation -> {
            String orderId = invocation.getArgument(0);
            return paymentRefStore.values().stream()
                    .filter(ref -> orderId.equals(ref.getTbankOrderId()))
                    .findFirst();
        });
        lenient().when(paymentRefRepository.findByTbankPaymentId(anyString())).thenAnswer(invocation -> {
            String paymentId = invocation.getArgument(0);
            return paymentRefStore.values().stream()
                    .filter(ref -> paymentId.equals(ref.getTbankPaymentId()))
                    .findFirst();
        });
        lenient().doAnswer(invocation -> {
            CommonInvoicePaymentRef ref = invocation.getArgument(0);
            if (ref != null && ref.getId() != null) {
                paymentRefStore.remove(ref.getId());
            }
            return null;
        }).when(paymentRefRepository).delete(any(CommonInvoicePaymentRef.class));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void newCommonInvoiceInheritsOwnerPaperInvoiceModeWithoutSelectingRoute() {
        CommonBillingAccount account = account();
        account.setInvoicePaymentMode(InvoicePaymentMode.OWNER_PAPER_INVOICE);
        when(invoiceRepository.save(any(CommonInvoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CommonInvoice invoice = ReflectionTestUtils.invokeMethod(service, "createInvoice", account);

        assertNotNull(invoice);
        assertEquals(InvoicePaymentMode.OWNER_PAPER_INVOICE, invoice.getInvoicePaymentMode());
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
        assertNull(invoice.getPaymentRouteType());
        assertNull(invoice.getContractorAllocationId());
        verifyNoInteractions(contractorPaymentLiveRoutingService);
        verify(invoiceRouteSelector, never()).selectCommonInvoiceRoute(any(), anyLong());
    }

    @Test
    void paperInvoiceReminderRequiresDocumentToBeMarkedAsIssued() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.OWNER_PAPER_INVOICE);
        CommonInvoiceOrder item = item(invoice, order(8_902L));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "ensureCommonInvoiceReadyForReminder",
                        invoice,
                        List.of(item)
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("бумажный счёт отправлен"));

        invoice.setPaperInvoiceIssuedAt(LocalDateTime.of(2026, 8, 27, 12, 0));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(
                service,
                "ensureCommonInvoiceReadyForReminder",
                invoice,
                List.of(item)
        ));
    }

    @Test
    void existingPublicCommonInvoiceLinkCanSwitchToPaperModeWithoutBankSession() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setSentAt(LocalDateTime.of(2026, 8, 27, 12, 0));
        invoice.setPaymentRouteType("TBANK_LINK");
        invoice.setPaymentRouteProfileId(1L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 11, 55));
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);

        CommonInvoiceDetailsResponse response = service.changeInvoicePaymentMode(
                invoice.getId(),
                new InvoicePaymentModeChangeRequest(InvoicePaymentMode.OWNER_PAPER_INVOICE, true),
                () -> "owner"
        );

        assertNotNull(response);
        assertEquals(InvoicePaymentMode.OWNER_PAPER_INVOICE, invoice.getInvoicePaymentMode());
        assertEquals(InvoicePaymentMode.OWNER_PAPER_INVOICE, account.getInvoicePaymentMode());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getSentAt());
        assertNull(invoice.getPaymentRouteType());
        assertNull(invoice.getPaymentRouteProfileId());
        assertNull(invoice.getPaymentRouteSelectedAt());
        assertNull(invoice.getLastError());
        verifyNoInteractions(tbankClient);
    }

    @Test
    void closedTbankSessionAllowsPaperWithoutCancelOrRefund() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("provider-order");
        invoice.setTbankPaymentId("provider-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.of(2026, 8, 27, 12, 0));
        invoice.setPaymentUrl("https://securepay.tbank.ru/provider-payment");
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                501L,
                invoice,
                "CURRENT",
                "provider-order",
                "provider-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(paymentProfile()));
        when(paymentProfileService.toRuntimeForTerminal(any(), eq("terminal"))).thenReturn(runtimeProfile());
        when(tbankClient.getState(any(), eq("provider-payment"))).thenReturn(new TbankGetStateResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "DEADLINE_EXPIRED",
                "provider-payment",
                "provider-order",
                100_000L
        ));
        CommonInvoiceDetailsResponse response = service.changeInvoicePaymentMode(
                invoice.getId(),
                new InvoicePaymentModeChangeRequest(InvoicePaymentMode.OWNER_PAPER_INVOICE, true),
                () -> "owner"
        );

        assertNotNull(response);
        assertEquals(InvoicePaymentMode.OWNER_PAPER_INVOICE, invoice.getInvoicePaymentMode());
        assertEquals(InvoicePaymentMode.OWNER_PAPER_INVOICE, account.getInvoicePaymentMode());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertEquals("DEADLINE_EXPIRED", ref.getStatus());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getTbankTerminalKey());
        assertNull(invoice.getTbankPaymentAmountKopecks());
        assertNull(invoice.getPaymentUrl());
        var bankOrder = inOrder(tbankClient);
        bankOrder.verify(tbankClient).getState(any(), eq("provider-payment"));
        verify(tbankClient, never()).cancel(any(), any());
    }

    @Test
    void activeTochkaAttemptNeverUsesTbankLookupWhenSwitchingToPaperMode() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("tochka-link");
        invoice.setTbankPaymentId("tochka-operation");
        invoice.setTbankTerminalKey("tochka-merchant");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                503L,
                invoice,
                "CURRENT",
                "tochka-link",
                "tochka-operation",
                "tochka-merchant",
                100_000L
        );
        ref.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        ref.setProviderOrderId("tochka-link");
        ref.setProviderPaymentId("tochka-operation");
        ref.setProviderMerchantId("tochka-merchant");
        paymentRefStore.put(ref.getId(), ref);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.changeInvoicePaymentMode(
                        invoice.getId(),
                        new InvoicePaymentModeChangeRequest(InvoicePaymentMode.OWNER_PAPER_INVOICE, true),
                        () -> "owner"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("попытку Точки"));
        verify(paymentProfileService, never()).findByTerminalKey("tochka-merchant");
        verifyNoInteractions(tbankClient);
    }

    @Test
    void activeTochkaAttemptNeverUsesTbankLookupForManualCardReconciliation() {
        CommonInvoice invoice = invoice(account());
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("tochka-link");
        invoice.setTbankPaymentId("tochka-operation");
        invoice.setTbankTerminalKey("tochka-merchant");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        CommonInvoicePaymentRef ref = paymentRef(
                504L,
                invoice,
                "CURRENT",
                "tochka-link",
                "tochka-operation",
                "tochka-merchant",
                100_000L
        );
        ref.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        ref.setProviderOrderId("tochka-link");
        ref.setProviderPaymentId("tochka-operation");
        ref.setProviderMerchantId("tochka-merchant");
        paymentRefStore.put(ref.getId(), ref);
        when(invoiceRepository.findByIdWithAccountForUpdate(invoice.getId()))
                .thenReturn(Optional.of(invoice));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "prepareManualPaymentBankReconciliation",
                        invoice.getId()
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("попытку Точки"));
        verify(paymentProfileService, never()).findByTerminalKey("tochka-merchant");
        verifyNoInteractions(tbankClient);
    }

    @Test
    void confirmedTbankSessionBlocksPaperModeAndKeepsDurableAttentionState() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("provider-order");
        invoice.setTbankPaymentId("provider-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.of(2026, 8, 27, 12, 0));
        invoice.setPaymentUrl("https://securepay.tbank.ru/provider-payment");
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                502L,
                invoice,
                "CURRENT",
                "provider-order",
                "provider-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(paymentProfile()));
        when(paymentProfileService.toRuntimeForTerminal(any(), eq("terminal"))).thenReturn(runtimeProfile());
        when(tbankClient.getState(any(), eq("provider-payment"))).thenReturn(new TbankGetStateResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CONFIRMED",
                "provider-payment",
                "provider-order",
                100_000L
        ));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.changeInvoicePaymentMode(
                        invoice.getId(),
                        new InvoicePaymentModeChangeRequest(InvoicePaymentMode.OWNER_PAPER_INVOICE, true),
                        () -> "owner"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, invoice.getInvoicePaymentMode());
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, account.getInvoicePaymentMode());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("paper_invoice_mode_switch_payment_detected:"));
        assertEquals("CONFIRMED", ref.getStatus());
        assertNull(invoice.getPaymentUrl());
        verify(tbankClient, never()).cancel(any(), any());
    }

    @Test
    void commonInvoiceRouteCanSwitchFromOwnerTbankToEmployeeRequisitesAtomically() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(501L);
        account.setManager(routeManager);
        account.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        invoice.setContractorAllocationId(501L);
        invoice.setSentAt(LocalDateTime.of(2026, 8, 27, 14, 1));
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(invoice.getId(), 501L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(invoiceRouteSelector.selectCommonInvoiceTaskRoute(invoice, routeManager, 100_000L, com.hunt.otziv.payments.service.ManualPaymentTaskRoutingFilter.NUMBER))
                .thenReturn(Optional.empty());
        ContractorPaymentAllocation replacement = new ContractorPaymentAllocation();
        replacement.setId(502L);
        replacement.setRecipientType(ContractorRecipientType.SPECIALIST);
        replacement.setRecipientNameSnapshot("Елена Ч.");
        replacement.setPaymentPhoneSnapshot("89149528806");
        replacement.setBankNameSnapshot("Альфа банк");
        when(contractorPaymentLiveRoutingService.reserveContractorForCommonInvoice(
                eq(invoice), eq(List.of(order)), eq(routeManager), eq(100_000L), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(replacement);
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of());

        Boolean changed = ReflectionTestUtils.invokeMethod(
                service,
                "replaceCommonInvoicePaymentRouteLocked",
                invoice.getId(),
                new CommonInvoicePaymentRouteChangeRequest(
                                CommonInvoicePaymentRouteChangeTarget.EMPLOYEE_REQUISITES, true, token),
                "manager"
        );

        assertEquals(Boolean.TRUE, changed);
        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK.name(), invoice.getPaymentRouteType());
        assertEquals(502L, invoice.getContractorAllocationId());
        assertEquals(100_000L, invoice.getPaymentRouteAmountKopecks());
        assertNull(invoice.getSentAt());
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, account.getInvoicePaymentMode());
        verify(contractorPaymentLiveRoutingService).releaseCommonInvoiceRouteForReplacement(
                eq(invoice), eq("Способ оплаты общего счёта изменён по просьбе клиента"),
                eq("LIVE_COMMON:ROUTE_REPLACED"));
        verify(contractorPaymentLiveRoutingService).reserveContractorForCommonInvoice(
                eq(invoice), eq(List.of(order)), eq(routeManager), eq(100_000L), org.mockito.ArgumentMatchers.isNull());
    }

    @Test
    void commonInvoiceRouteIssuesCardNumberOfRecipientNamedByManager() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(501L);
        account.setManager(routeManager);
        account.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        invoice.setContractorAllocationId(501L);
        invoice.setSentAt(LocalDateTime.of(2026, 8, 27, 14, 1));
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(invoice.getId(), 501L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        ContractorPaymentAllocation named = new ContractorPaymentAllocation();
        named.setId(503L);
        named.setRecipientType(ContractorRecipientType.SPECIALIST);
        named.setRecipientNameSnapshot("Юлия Ф.");
        named.setPaymentPhoneSnapshot("89149528807");
        named.setBankNameSnapshot("Сбер");
        when(contractorPaymentLiveRoutingService.reserveChosenContractorForCommonInvoice(
                invoice, List.of(order), routeManager, 100_000L, 77L)).thenReturn(named);
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of());

        Boolean changed = ReflectionTestUtils.invokeMethod(
                service,
                "replaceCommonInvoicePaymentRouteLocked",
                invoice.getId(),
                new CommonInvoicePaymentRouteChangeRequest(
                        CommonInvoicePaymentRouteChangeTarget.EMPLOYEE_REQUISITES, true, token, null, 77L),
                "manager"
        );

        assertEquals(Boolean.TRUE, changed);
        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK.name(), invoice.getPaymentRouteType());
        assertEquals(503L, invoice.getContractorAllocationId());
        // The client must receive the new requisites as a fresh invoice.
        assertNull(invoice.getSentAt());
        // The reserve of the previous recipient is released before the named person is reserved.
        var order_ = org.mockito.Mockito.inOrder(contractorPaymentLiveRoutingService);
        order_.verify(contractorPaymentLiveRoutingService).releaseCommonInvoiceRouteForReplacement(
                eq(invoice), eq("Способ оплаты общего счёта изменён по просьбе клиента"),
                eq("LIVE_COMMON:ROUTE_REPLACED"));
        order_.verify(contractorPaymentLiveRoutingService).reserveChosenContractorForCommonInvoice(
                invoice, List.of(order), routeManager, 100_000L, 77L);
        // A named person bypasses both the payment task and the automatic specialist/manager choice.
        verify(invoiceRouteSelector, never()).selectCommonInvoiceTaskRoute(any(), any(), anyLong(), any());
        verify(contractorPaymentLiveRoutingService, never()).reserveContractorForCommonInvoice(
                any(), any(), any(), anyLong(), any());
    }

    @Test
    void commonInvoiceRouteCanSwitchFromOwnerMonthlyManualToEmployeeRequisites() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(551L);
        account.setManager(routeManager);
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualSource(ManualPaymentSource.PROFILE_MONTHLY_LIMIT);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 10, 13, 14, 0));
        invoice.setContractorAllocationId(551L);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, item, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(invoice.getId(), 551L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(invoiceRouteSelector.selectCommonInvoiceTaskRoute(invoice, routeManager, 100_000L, com.hunt.otziv.payments.service.ManualPaymentTaskRoutingFilter.NUMBER))
                .thenReturn(Optional.empty());
        ContractorPaymentAllocation employee = new ContractorPaymentAllocation();
        employee.setId(552L);
        employee.setRecipientType(ContractorRecipientType.SPECIALIST);
        employee.setRecipientNameSnapshot("Елена Ч.");
        employee.setPaymentPhoneSnapshot("89149528806");
        when(contractorPaymentLiveRoutingService.reserveContractorForCommonInvoice(
                eq(invoice), eq(List.of(order)), eq(routeManager), eq(100_000L), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(employee);
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of());

        Boolean changed = ReflectionTestUtils.invokeMethod(
                service, "replaceCommonInvoicePaymentRouteLocked", invoice.getId(),
                new CommonInvoicePaymentRouteChangeRequest(
                        CommonInvoicePaymentRouteChangeTarget.EMPLOYEE_REQUISITES, true, token),
                "manager");

        assertEquals(Boolean.TRUE, changed);
        assertEquals(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE,
                invoice.getPaymentRouteManualSource());
        assertEquals(552L, invoice.getContractorAllocationId());
    }

    @Test
    void commonInvoiceRouteCanSwitchFromEmployeeRequisitesToOwnerTbankWithoutChangingFutureMode() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(601L);
        account.setManager(routeManager);
        account.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        invoice.setContractorAllocationId(601L);
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(invoice.getId(), 601L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        ContractorPaymentAllocation owner = new ContractorPaymentAllocation();
        owner.setId(602L);
        owner.setRecipientType(ContractorRecipientType.OWNER);
        when(contractorPaymentLiveRoutingService.reserveOwnerForCommonInvoice(
                eq(invoice), eq(List.of(order)), eq(routeManager), eq(100_000L)))
                .thenReturn(owner);
        when(invoiceRouteSelector.selectCommonInvoiceOwnerAcquiringRoute(routeManager, 100_000L))
                .thenReturn(new PaymentRouteSelection(
                        TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK,
                        1L,
                        "OWNER",
                        "Владелец",
                        "terminal",
                        null,
                        null,
                        null,
                        "",
                        "",
                        "",
                        "",
                        "",
                        ""
                ));
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of());

        Boolean changed = ReflectionTestUtils.invokeMethod(
                service,
                "replaceCommonInvoicePaymentRouteLocked",
                invoice.getId(),
                new CommonInvoicePaymentRouteChangeRequest(
                                CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, true, token),
                "manager"
        );

        assertEquals(Boolean.TRUE, changed);
        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK, invoice.getPaymentRouteType());
        assertEquals(602L, invoice.getContractorAllocationId());
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, invoice.getInvoicePaymentMode());
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, account.getInvoicePaymentMode());
        verify(contractorPaymentLiveRoutingService).releaseCommonInvoiceRouteForReplacement(
                eq(invoice), eq("Способ оплаты общего счёта изменён по просьбе клиента"),
                eq("LIVE_COMMON:ROUTE_REPLACED"));
        verify(paymentProfileService).lockManagerForRouting(routeManager);
        verify(invoiceRouteSelector).selectCommonInvoiceOwnerAcquiringRoute(routeManager, 100_000L);
    }

    @Test
    void commonInvoiceOwnerBankRouteCanBeReissuedForCurrentManagerProfileBeforePaymentStarts() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(651L);
        account.setManager(routeManager);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(1L);
        invoice.setPaymentRouteProfileCode("OLD");
        invoice.setPaymentRouteProfileName("Старый банк");
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        invoice.setContractorAllocationId(651L);
        invoice.setSentAt(LocalDateTime.of(2026, 8, 27, 14, 1));
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(invoice.getId(), 651L))
                .thenReturn(FrozenCommonRouteAction.KEEP);

        PaymentProfile targetProfile = paymentProfile();
        targetProfile.setId(2L);
        targetProfile.setCode("TOCHKA");
        targetProfile.setName("Точка Банк");
        targetProfile.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        when(paymentProfileService.selectForManager(routeManager)).thenReturn(targetProfile);
        ContractorPaymentAllocation owner = new ContractorPaymentAllocation();
        owner.setId(652L);
        owner.setRecipientType(ContractorRecipientType.OWNER);
        when(contractorPaymentLiveRoutingService.reserveOwnerForCommonInvoice(
                eq(invoice), eq(List.of(order)), eq(routeManager), eq(100_000L)))
                .thenReturn(owner);
        when(invoiceRouteSelector.selectCommonInvoiceOwnerAcquiringRoute(routeManager, 100_000L))
                .thenReturn(new PaymentRouteSelection(
                        TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK,
                        2L,
                        "TOCHKA",
                        "Точка Банк",
                        "merchant",
                        null,
                        null,
                        null,
                        "",
                        "",
                        "",
                        "",
                        "",
                        ""
                ));
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of());

        Boolean changed = ReflectionTestUtils.invokeMethod(
                service,
                "replaceCommonInvoicePaymentRouteLocked",
                invoice.getId(),
                new CommonInvoicePaymentRouteChangeRequest(
                        CommonInvoicePaymentRouteChangeTarget.OWNER_BANK_REISSUE,
                        true,
                        token,
                        2L
                ),
                "manager"
        );

        assertEquals(Boolean.TRUE, changed);
        assertEquals(2L, invoice.getPaymentRouteProfileId());
        assertEquals("TOCHKA", invoice.getPaymentRouteProfileCode());
        assertEquals("Точка Банк", invoice.getPaymentRouteProfileName());
        assertEquals(652L, invoice.getContractorAllocationId());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getSentAt());
        assertEquals("payment_route_changed_message_pending", invoice.getLastError());
        verify(contractorPaymentLiveRoutingService).releaseCommonInvoiceRouteForReplacement(
                eq(invoice), eq("Способ оплаты общего счёта изменён по просьбе клиента"),
                eq("LIVE_COMMON:ROUTE_REPLACED"));
        verify(paymentProfileService).lockManagerForRouting(routeManager);
        verify(paymentProfileService).lockForRouting(targetProfile);
        verify(invoiceRouteSelector).selectCommonInvoiceOwnerAcquiringRoute(routeManager, 100_000L);
    }

    @Test
    void commonInvoiceOwnerBankReissueRejectsProfileChangedAfterUiConfirmation() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(701L);
        account.setManager(routeManager);
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(1L);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());
        PaymentProfile profileSelectedAfterConfirmation = paymentProfile();
        profileSelectedAfterConfirmation.setId(3L);
        profileSelectedAfterConfirmation.setCode("CHANGED");
        when(paymentProfileService.selectForManager(routeManager))
                .thenReturn(profileSelectedAfterConfirmation);
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "replaceCommonInvoicePaymentRouteLocked",
                        invoice.getId(),
                        new CommonInvoicePaymentRouteChangeRequest(
                                CommonInvoicePaymentRouteChangeTarget.OWNER_BANK_REISSUE,
                                true,
                                token,
                                2L
                        ),
                        "manager"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("Платежный профиль менеджера изменился"));
        verify(paymentProfileService).lockManagerForRouting(routeManager);
        verify(contractorPaymentLiveRoutingService, never()).releaseCommonInvoiceRouteForReplacement(
                any(), any(), any());
        verify(contractorPaymentLiveRoutingService, never()).reserveOwnerForCommonInvoice(
                any(), any(), any(), anyLong());
    }

    @Test
    void commonInvoiceOwnerBankReissueIsBlockedWhenProviderAttemptEvidenceExists() {
        CommonInvoice invoice = invoice(account());
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(1L);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        ref.setStatus("CURRENT");
        ref.setProviderOrderId("existing-provider-order");
        when(invoiceRepository.findByIdWithAccountForUpdate(invoice.getId())).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of(ref));
        String token = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeToken", invoice, List.of(ref));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "replaceCommonInvoicePaymentRouteLocked",
                        invoice.getId(),
                        new CommonInvoicePaymentRouteChangeRequest(
                                CommonInvoicePaymentRouteChangeTarget.OWNER_BANK_REISSUE,
                                true,
                                token
                        ),
                        "manager"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(contractorPaymentLiveRoutingService, never()).releaseCommonInvoiceRouteForReplacement(
                any(), any(), any());
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void commonInvoiceRouteChangeIsBlockedAfterTbankSessionStarts() {
        CommonBillingAccount account = account();
        account.setManager(eligibleManager(702L));
        CommonInvoice invoice = invoice(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        invoice.setTbankPaymentId("payment-1");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);

        String reason = ReflectionTestUtils.invokeMethod(
                service, "commonInvoiceRouteChangeBlockReason", invoice, List.of());

        assertNotNull(reason);
        assertTrue(reason.contains("активная сессия T-Bank"));
        assertTrue(reason.contains("«Оплачен»"));
        verifyNoInteractions(contractorPaymentLiveRoutingService);
    }

    @Test
    void invoiceRouteChangeCannotReplaceRecipientAfterUnknownDelivery() {
        CommonInvoice invoice = invoice(account());
        invoice.setPaymentMessageOperationId("invoice-message:10:unresolved");
        invoice.setPaymentMessageOperationKind("INVOICE");
        invoice.setLastError("operation_unknown: timeout");
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        String token = ReflectionTestUtils.invokeMethod(service, "commonInvoiceRouteChangeToken", invoice, List.of());
        var request = new CommonInvoicePaymentRouteChangeRequest(CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, true, token);
        ResponseStatusException refusal = assertThrows(ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "replaceCommonInvoicePaymentRouteLocked", 10L, request, "manager"));
        assertTrue(refusal.getReason().contains("сверку сообщения"));
        verifyNoInteractions(contractorPaymentLiveRoutingService, tbankClient, messageSender);
        verify(invoiceRepository, never()).save(any());
    }

    private static final String WAITING_REMINDER = "invoice-message:10:waiting-reminder";

    /** An invoice delivered earlier whose next automatic reminder waits for the autoresponder (ТопБанкрот, 28–29.11.2026). */
    private CommonInvoice invoiceWithWaitingReminder() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.REMINDER);
        invoice.setSentAt(LocalDateTime.of(2026, 11, 14, 10, 19));
        invoice.setPaymentMessageOperationId(WAITING_REMINDER);
        invoice.setPaymentMessageOperationKind("REMINDER");
        invoice.setLastError("message_send_in_progress");
        lenient().when(messageQueue.isWaitingUndispatched(10L, WAITING_REMINDER)).thenReturn(true);
        lenient().when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(waitingReminderSnapshot(false, false, WAITING_REMINDER));
        lenient().when(messageQueue.retireWaitingUndispatched(eq(10L), eq(WAITING_REMINDER), anyString())).thenReturn(true);
        return invoice;
    }

    @Test
    void bankClosureAlsoRetiresTheWaitingReminderAndClearsTheSchedule() {
        var invoice = invoiceWithWaitingReminder();
        invoice.setNextReminderAt(LocalDateTime.now().plusDays(1));
        when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(waitingReminderSnapshot(true, false, WAITING_REMINDER));
        when(messageSender.hasNoRecordedOperation(WAITING_REMINDER)).thenReturn(true);
        var settlement = (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");
        settlement.markInvoicePaidClosed(invoice);
        verify(messageQueue).retireWaitingUndispatched(10L, WAITING_REMINDER, "invoice_paid_before_dispatch");
        assertNull(invoice.getPaymentMessageOperationId());
        assertNull(invoice.getNextReminderAt());
        assertNull(invoice.getLastError());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
    }

    @Test
    void recordReceiptRetiresUnsentManualReminderForTheSameInvoice() {
        var invoice = invoiceWithWaitingReminder();
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(waitingReminderSnapshot(true, false, WAITING_REMINDER));
        when(messageSender.hasNoRecordedOperation(WAITING_REMINDER)).thenReturn(true);
        manualPayments().ensurePaymentMayBeRecorded(invoice);
        verify(messageQueue).retireWaitingUndispatched(10L, WAITING_REMINDER, "manual_payment_recorded");
        assertNull(invoice.getPaymentMessageOperationId());
        assertNull(invoice.getPaymentMessageOperationKind());
        assertNull(invoice.getLastError());
        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertNull(invoice.getPaidAt());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"provider", "unreadable", "lease", "dispatch", "revision", "route", "different"})
    void receiptCannotRetireUncertainOrDifferentManualReminder(String risk) {
        var invoice = invoiceWithWaitingReminder();
        var reminder = waitingReminderSnapshot(true, false, WAITING_REMINDER);
        lenient().when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(reminder);
        lenient().when(messageSender.hasNoRecordedOperation(WAITING_REMINDER)).thenReturn(!risk.equals("provider"));
        when(messageQueue.status(WAITING_REMINDER)).thenReturn(
                new com.hunt.otziv.client_messages.api.DeliveryOperation(WAITING_REMINDER, "QUEUED", 0, null));
        switch (risk) {
            case "unreadable" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenThrow(new IllegalStateException());
            case "lease" -> when(messageQueue.retireWaitingUndispatched(10L, WAITING_REMINDER, "manual_payment_recorded")).thenReturn(false);
            case "dispatch" -> when(messageQueue.isWaitingUndispatched(10L, WAITING_REMINDER)).thenReturn(false);
            case "revision" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(reminder.asReviewedUpdate());
            case "route" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(reminder.asPaymentRouteChanged("new details"));
            case "different" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(waitingReminderSnapshot(true, false, "other"));
            default -> { }
        }
        var refusal = assertThrows(ResponseStatusException.class, () -> manualPayments().ensurePaymentMayBeRecorded(invoice));
        assertEquals(409, refusal.getStatusCode().value());
        assertEquals(WAITING_REMINDER, invoice.getPaymentMessageOperationId());
        if (!risk.equals("lease")) verify(messageQueue, never()).retireWaitingUndispatched(anyLong(), anyString(), anyString());
    }

    private static PreparedCommonInvoiceMessage waitingReminderSnapshot(boolean manual, boolean routeChanged, String operation) {
        return new PreparedCommonInvoiceMessage(10L, null, "whatsapp_vika", "group", "Напоминаем об оплате общего счета", null,
                true, manual, routeChanged, operation, false, null, 790_000L);
    }

    /**
     * Which pending messages hold a change of the payment method. Only an automatic reminder that never reached the
     * messenger stays out of the way (the change retires it); an unconfirmed invoice, a manual or route-change message,
     * a started dispatch, a recovery or bad-review command still require the reconciliation.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"waitingReminder", "manualReminder", "routeChangeMessage",
            "invoiceKind", "dispatchStarted", "neverDelivered", "recovery", "otherOperation"})
    void onlyAnAutomaticReminderThatNeverReachedTheMessengerLetsTheMethodChange(String condition) {
        CommonInvoice invoice = invoiceWithWaitingReminder();
        switch (condition) {
            case "manualReminder" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(waitingReminderSnapshot(true, false, WAITING_REMINDER));
            case "routeChangeMessage" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(waitingReminderSnapshot(false, true, WAITING_REMINDER));
            case "invoiceKind" -> invoice.setPaymentMessageOperationKind("INVOICE");
            case "dispatchStarted" -> when(messageQueue.isWaitingUndispatched(10L, WAITING_REMINDER)).thenReturn(false);
            case "neverDelivered" -> invoice.setSentAt(null);
            case "recovery" -> when(messageQueue.snapshot(WAITING_REMINDER)).thenReturn(
                    waitingReminderSnapshot(false, false, "invoice-recovery:10:one"));
            case "otherOperation" -> invoice.setLastError("operation_unknown: timeout");
            default -> { }
        }
        String reason = ReflectionTestUtils.invokeMethod(service, "commonInvoiceRouteChangeBlockReason", invoice, List.of());
        if (condition.equals("waitingReminder")) {
            assertTrue(reason == null || !reason.contains("не подтверждена"), reason);
        } else {
            assertNotNull(reason, condition);
            assertTrue(reason.contains("не подтверждена"), condition + ": " + reason);
        }
        verify(messageQueue, never()).retireWaitingUndispatched(anyLong(), anyString(), anyString());
    }

    @Test
    void routeChangeRetiresTheWaitingReminderBeforeItsMessageFence() {
        CommonInvoice invoice = invoiceWithWaitingReminder();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        String token = ReflectionTestUtils.invokeMethod(service, "commonInvoiceRouteChangeToken", invoice, List.of());
        var request = new CommonInvoicePaymentRouteChangeRequest(CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, true, token);
        try {
            ReflectionTestUtils.invokeMethod(service, "replaceCommonInvoicePaymentRouteLocked", 10L, request, "manager");
        } catch (ResponseStatusException later) {
            // This fixture has no frozen route; any later refusal is fine, the message fence is not.
            assertFalse(later.getReason().contains("не подтверждена"), later.getReason());
        }
        verify(messageQueue).retireWaitingUndispatched(10L, WAITING_REMINDER, "payment_route_change");
        assertNull(invoice.getPaymentMessageOperationId());
        assertNull(invoice.getPaymentMessageOperationKind());
        assertNotEquals("message_send_in_progress", invoice.getLastError());
    }

    @Test
    void reminderTakenByAWorkerMeanwhileKeepsTheRouteChangeFence() {
        CommonInvoice invoice = invoiceWithWaitingReminder();
        when(messageQueue.retireWaitingUndispatched(eq(10L), eq(WAITING_REMINDER), anyString())).thenReturn(false);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        // The worker claimed it between the preview and the click: it is no longer «waiting».
        String token = ReflectionTestUtils.invokeMethod(service, "commonInvoiceRouteChangeToken", invoice, List.of());
        when(messageQueue.isWaitingUndispatched(10L, WAITING_REMINDER)).thenReturn(true, false);
        var request = new CommonInvoicePaymentRouteChangeRequest(CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, true, token);
        ResponseStatusException refusal = assertThrows(ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "replaceCommonInvoicePaymentRouteLocked", 10L, request, "manager"));
        assertTrue(refusal.getReason().contains("сверку сообщения"), refusal.getReason());
        assertEquals(WAITING_REMINDER, invoice.getPaymentMessageOperationId());
        verifyNoInteractions(contractorPaymentLiveRoutingService, tbankClient, messageSender);
    }

    @Test
    void paperModeSwitchRetiresAReminderStillWaitingForTheAutoresponder() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoiceWithWaitingReminder();
        invoice.setAccount(account);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setPaymentRouteType("TBANK_LINK");
        invoice.setPaymentRouteProfileId(1L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 11, 14, 10, 0));
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);

        service.changeInvoicePaymentMode(invoice.getId(),
                new InvoicePaymentModeChangeRequest(InvoicePaymentMode.OWNER_PAPER_INVOICE, true), () -> "owner");

        verify(messageQueue).retireWaitingUndispatched(10L, WAITING_REMINDER, "payment_mode_change");
        assertEquals(InvoicePaymentMode.OWNER_PAPER_INVOICE, invoice.getInvoicePaymentMode());
        assertNull(invoice.getPaymentMessageOperationId());
    }

    @Test
    void messageStartingAfterRoutePreviewInvalidatesThePreviewToken() {
        CommonInvoice invoice = invoice(account());
        String previewToken = ReflectionTestUtils.invokeMethod(service, "commonInvoiceRouteChangeToken", invoice, List.of());
        invoice.setPaymentMessageOperationId("invoice-message:10:started-after-preview");
        invoice.setLastError("message_send_in_progress");
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        var request = new CommonInvoicePaymentRouteChangeRequest(CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, true, previewToken);
        ResponseStatusException refusal = assertThrows(ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "replaceCommonInvoicePaymentRouteLocked", 10L, request, "manager"));
        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        verifyNoInteractions(contractorPaymentLiveRoutingService, tbankClient, messageSender);
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void changedPaymentRouteMessageExplicitlyInvalidatesPreviousInstructions() {
        String message = ReflectionTestUtils.invokeMethod(
                service,
                "paymentRouteChangedMessage",
                "Новый способ оплаты"
        );

        assertNotNull(message);
        assertTrue(message.contains("Способ оплаты изменён"));
        assertTrue(message.contains("Не оплачивайте по ранее отправленным реквизитам или ссылке"));
        assertTrue(message.endsWith("Новый способ оплаты"));
    }

    @Test
    void commonInvoiceRouteChangeContextUsesReadOnlyFrozenRoutePreview() {
        CommonBillingAccount account = account();
        account.setManager(eligibleManager(703L));
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 19, 0));
        invoice.setContractorAllocationId(801L);
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice.getId()))
                .thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.previewFrozenCommonRouteAction(invoice.getId(), 801L))
                .thenReturn(FrozenCommonRouteAction.KEEP);

        var context = service.commonInvoicePaymentRouteChangeContext(invoice.getId());

        assertTrue(context.canChange());
        verify(contractorPaymentLiveRoutingService)
                .previewFrozenCommonRouteAction(invoice.getId(), 801L);
        verify(contractorPaymentLiveRoutingService, never())
                .frozenCommonRouteAction(anyLong(), anyLong());
    }

    @Test
    void commonInvoiceRouteChangeContextIdentifiesOwnerMonthlyManualRoute() {
        CommonBillingAccount account = account();
        account.setManager(eligibleManager(705L));
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualSource(ManualPaymentSource.PROFILE_MONTHLY_LIMIT);
        invoice.setPaymentRouteManualRecipient("Мария Р.");
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 10, 13, 19, 0));
        invoice.setContractorAllocationId(803L);
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice.getId()))
                .thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.previewFrozenCommonRouteAction(invoice.getId(), 803L))
                .thenReturn(FrozenCommonRouteAction.KEEP);

        var context = service.commonInvoicePaymentRouteChangeContext(invoice.getId());

        assertEquals(CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, context.currentTarget());
        assertTrue(context.ownerManualRoute());
        assertTrue(context.canChange());
    }

    @Test
    void commonInvoiceRouteChangeContextShowsActualRequisitesRecipientAndOrderSpecialist() {
        CommonBillingAccount account = account();
        account.setManager(eligibleManager(704L));
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualType(ManualPaymentType.MOBILE_BANK);
        invoice.setPaymentRouteProfileName("Платёжный профиль специалиста");
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 19, 0));
        invoice.setContractorAllocationId(802L);
        Order order = order(101L);
        Worker specialist = new Worker();
        specialist.setId(77L);
        User specialistUser = user(177L, "lika");
        specialistUser.setFio("Лика");
        specialist.setUser(specialistUser);
        order.setWorker(specialist);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId()))
                .thenReturn(List.of(invoiceItem));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice.getId()))
                .thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.previewFrozenCommonRouteAction(invoice.getId(), 802L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.of(new ContractorPaymentRequisitesSnapshot(
                        802L,
                        "Анна Получатель",
                        "+79990000000",
                        "Банк",
                        ""
                )));
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        var context = service.commonInvoicePaymentRouteChangeContext(invoice.getId());
        CommonInvoiceSummaryResponse summary = ReflectionTestUtils.invokeMethod(
                service,
                "toInvoiceSummary",
                invoice,
                List.of(invoiceItem)
        );

        assertEquals("Анна Получатель · специалист заказа: Лика", context.currentRecipient());
        assertNotNull(summary);
        assertEquals("Анна Получатель · специалист заказа: Лика", summary.paymentRouteRecipient());
    }

    @Test
    void commonInvoiceRouteChangeContextFallsBackToSpecialistWhenRecipientNameIsBlank() {
        CommonBillingAccount account = account();
        account.setManager(eligibleManager(705L));
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualType(ManualPaymentType.MOBILE_BANK);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 19, 0));
        invoice.setContractorAllocationId(803L);
        Order order = order(101L);
        Worker specialist = new Worker();
        specialist.setId(78L);
        User specialistUser = user(178L, "lika");
        specialistUser.setFio("Лика");
        specialist.setUser(specialistUser);
        order.setWorker(specialist);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId()))
                .thenReturn(List.of(invoiceItem));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice.getId()))
                .thenReturn(List.of());
        when(contractorPaymentLiveRoutingService.previewFrozenCommonRouteAction(invoice.getId(), 803L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.of(new ContractorPaymentRequisitesSnapshot(
                        803L,
                        "",
                        "+79990000000",
                        "Банк",
                        ""
                )));

        var context = service.commonInvoicePaymentRouteChangeContext(invoice.getId());

        assertEquals("Лика (специалист заказа)", context.currentRecipient());
    }

    @Test
    void commonInvoiceRouteChangeContextShowsFrozenBankProviderAndProfile() {
        CommonBillingAccount account = account();
        Manager routeManager = eligibleManager(706L);
        account.setManager(routeManager);
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(2L);
        invoice.setPaymentRouteProfileName("Основной магазин");
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 19, 0));
        PaymentProfile frozenProfile = paymentProfile();
        frozenProfile.setId(2L);
        frozenProfile.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice.getId()))
                .thenReturn(List.of());
        when(paymentProfileService.findById(2L)).thenReturn(Optional.of(frozenProfile));
        when(paymentProfileService.provider(frozenProfile)).thenReturn(PaymentProfile.PROVIDER_TOCHKA);
        when(paymentProfileService.selectForManager(routeManager)).thenReturn(frozenProfile);

        var context = service.commonInvoicePaymentRouteChangeContext(invoice.getId());

        assertEquals("Точка Банк · Основной магазин", context.currentRecipient());
        assertEquals(2L, context.currentPaymentProfileId());
    }

    @Test
    void commonInvoiceRouteChangeRejectsStaleContextBeforeReleasingReservation() {
        CommonInvoice invoice = invoice(account());
        invoice.setInvoicePaymentMode(InvoicePaymentMode.AUTO_ROUTING);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 14, 0));
        invoice.setContractorAllocationId(701L);
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubPaymentModeChangeInvoice(invoice, invoiceItem, order);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "replaceCommonInvoicePaymentRouteLocked",
                        invoice.getId(),
                        new CommonInvoicePaymentRouteChangeRequest(
                                CommonInvoicePaymentRouteChangeTarget.OWNER_TBANK, true, "stale"),
                        "manager"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("уже изменился"));
        verify(contractorPaymentLiveRoutingService, never()).releaseCommonInvoiceRouteForReplacement(
                any(), any(), any());
    }

    @Test
    void shadowReservationFailureDoesNotEscapeAfterCommitCallback() {
        doThrow(new IllegalStateException("test shadow failure"))
                .when(contractorPaymentShadowService)
                .reserveForCommonInvoiceId(8_902L, "generation");

        TransactionSynchronizationManager.initSynchronization();
        ReflectionTestUtils.invokeMethod(
                service,
                "scheduleContractorShadowRoute",
                8_902L,
                "generation"
        );
        verify(contractorPaymentShadowService, never())
                .reserveForCommonInvoiceId(anyLong(), any());
        List<org.springframework.transaction.support.TransactionSynchronization> synchronizations =
                TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, synchronizations.size());

        assertDoesNotThrow(synchronizations.getFirst()::afterCommit);

        verify(contractorPaymentShadowService)
                .reserveForCommonInvoiceId(8_902L, "generation");
    }

    @Test
    void activeCommonInvoiceLookupUsesBoundedBulkQueries() {
        List<Long> orderIds = java.util.stream.LongStream.rangeClosed(1, 501)
                .boxed()
                .toList();
        when(invoiceOrderRepository.findLinkedOrderIds(any(), any())).thenAnswer(invocation -> {
            Collection<Long> chunk = invocation.getArgument(0);
            return chunk.stream()
                    .filter(id -> id == 1L || id == 501L)
                    .toList();
        });

        Set<Long> linked = service.findOrderIdsInActiveCommonInvoices(orderIds);

        assertEquals(Set.of(1L, 501L), linked);
        verify(invoiceOrderRepository, times(2)).findLinkedOrderIds(any(), any());
    }

    @Test
    void accountsBulkLoadsLatestInvoicesAndItemsWithoutPerAccountQueries() {
        CommonBillingAccount firstAccount = account();
        CommonBillingAccount secondAccount = account();
        secondAccount.setId(2L);
        secondAccount.setName("Второй плательщик");

        CommonInvoice firstInvoice = invoice(firstAccount);
        CommonInvoice secondInvoice = invoice(secondAccount);
        secondInvoice.setId(20L);
        secondInvoice.setToken("second-token");
        CommonInvoice secondPredecessor = invoice(secondAccount);
        secondPredecessor.setId(19L);
        secondInvoice.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        secondInvoice.setSupersedesInvoice(secondPredecessor);
        CommonInvoiceOrder firstItem = item(firstInvoice, order(101L));
        CommonInvoiceOrder secondItem = item(secondInvoice, order(202L));
        firstItem.setPaid(true);
        secondItem.setPaid(true);

        when(accountRepository.findAllForAdmin()).thenReturn(List.of(firstAccount, secondAccount));
        when(accountCompanyRepository.findByAccountIds(List.of(1L, 2L))).thenReturn(List.of());
        when(invoiceRepository.findLatestCurrentForAccounts(eq(List.of(1L, 2L)), any()))
                .thenReturn(List.of(firstInvoice, secondInvoice));
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(10L, 20L)))
                .thenReturn(List.of(firstItem, secondItem));

        List<CommonBillingAccountResponse> responses = service.accounts();

        assertEquals(List.of(1L, 2L), responses.stream().map(CommonBillingAccountResponse::id).toList());
        assertEquals(List.of(10L, 20L), responses.stream()
                .map(CommonBillingAccountResponse::currentInvoice)
                .map(CommonInvoiceSummaryResponse::id)
                .toList());
        assertEquals("BAD_REVIEW_SUCCESSOR", responses.get(1).currentInvoice().invoicePurpose());
        assertEquals(19L, responses.get(1).currentInvoice().supersedesInvoiceId());
        verify(invoiceRepository, times(1)).findLatestCurrentForAccounts(eq(List.of(1L, 2L)), any());
        verify(invoiceOrderRepository, times(1)).findByInvoiceIdsWithOrders(List.of(10L, 20L));
        verify(invoiceRepository, never()).findCurrentForAccount(any(), any(), any(Pageable.class));
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(any());
    }

    @Test
    void closePaidInvoiceFailsFastWithoutSavingNeedsAttentionWhenOrderCloseFails() throws Exception {
        CommonInvoice invoice = new CommonInvoice();
        invoice.setId(501L);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setAmountKopecks(10_000L);

        Order order = new Order();
        order.setId(601L);
        CommonInvoiceOrder item = new CommonInvoiceOrder();
        item.setInvoice(invoice);
        item.setOrder(order);
        item.setAmountKopecks(10_000L);

        IllegalStateException persistenceFailure = new IllegalStateException("synthetic close failure");
        doThrow(persistenceFailure)
                .when(orderTransactionService).handlePaymentStatus(order, false);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () ->
                ReflectionTestUtils.invokeMethod(service, "closePaidInvoice", invoice, List.of(item))
        );

        assertSame(persistenceFailure, thrown.getCause());
        assertTrue(thrown.getMessage().contains("operation=close_order"));
        assertTrue(thrown.getMessage().contains("invoiceId=501"));
        assertTrue(thrown.getMessage().contains("orderId=601"));
        verify(observabilityMetrics).observeTransactionCompletion(COMMON_INVOICE_CLOSE);
        verify(observabilityMetrics).recordCaughtFailure(COMMON_INVOICE_CLOSE, CLOSE_ORDER);
        verify(invoiceRepository, never()).save(invoice);
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
    }

    @Test
    void confirmedItemCloseFailsFastWithoutSavingNeedsAttention() throws Exception {
        CommonInvoice invoice = new CommonInvoice();
        invoice.setId(503L);
        invoice.setStatus(CommonInvoiceStatus.READY);

        Order order = new Order();
        order.setId(603L);
        CommonInvoiceOrder item = new CommonInvoiceOrder();
        item.setOrder(order);
        item.setInvoice(invoice);
        IllegalStateException persistenceFailure = new IllegalStateException("synthetic confirmed close failure");
        doThrow(persistenceFailure).when(orderTransactionService).handlePaymentStatus(order, false);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () ->
                ReflectionTestUtils.invokeMethod(
                        service,
                        "closeOrderAsPaidForConfirmedItem",
                        invoice,
                        item
                )
        );

        assertSame(persistenceFailure, thrown.getCause());
        assertTrue(thrown.getMessage().contains("operation=close_confirmed_order"));
        assertTrue(thrown.getMessage().contains("invoiceId=503"));
        assertTrue(thrown.getMessage().contains("orderId=603"));
        verify(observabilityMetrics).recordCaughtFailure(COMMON_INVOICE_CLOSE, CLOSE_ORDER);
        verify(invoiceRepository, never()).save(invoice);
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
    }

    @Test
    void openNextOrdersFailsFastWithoutSavingNeedsAttention() {
        CommonBillingAccount account = new CommonBillingAccount();
        account.setAutoRepeatOrders(true);
        CommonInvoice invoice = new CommonInvoice();
        invoice.setId(502L);
        invoice.setAccount(account);
        invoice.setStatus(CommonInvoiceStatus.READY);

        Order order = new Order();
        order.setId(602L);
        CommonInvoiceOrder item = new CommonInvoiceOrder();
        item.setOrder(order);
        item.setInvoice(invoice);
        IllegalStateException persistenceFailure = new IllegalStateException("synthetic next-order failure");
        doThrow(persistenceFailure)
                .when(nextOrderRequestService).openForPaidOrder(order);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () ->
                ReflectionTestUtils.invokeMethod(
                        service,
                        "openNextOrdersIfEnabled",
                        invoice,
                        List.of(item)
                )
        );

        assertSame(persistenceFailure, thrown.getCause());
        assertTrue(thrown.getMessage().contains("operation=open_next_order"));
        assertTrue(thrown.getMessage().contains("invoiceId=502"));
        assertTrue(thrown.getMessage().contains("orderId=602"));
        verify(observabilityMetrics).recordCaughtFailure(COMMON_INVOICE_CLOSE, OPEN_NEXT_ORDER);
        verify(invoiceRepository, never()).save(invoice);
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
    }

    @Test
    void markOrderPaidClosesOnlySelectedOrderAndKeepsInvoicePartiallyPaid() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem);

        invoice.setAmountKopecks(200_000L);
        invoice.setPaidKopecks(0L);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(102L, 101L, 102L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(items);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(firstItem));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(secondOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse response = service.markOrderPaid(10L, 101L);

        assertTrue(firstItem.isPaid());
        assertFalse(secondItem.isPaid());
        assertEquals("MANUAL", firstItem.getPaymentMethod());
        assertEquals("system", firstItem.getManualPaidBy());
        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        assertEquals(BigDecimal.valueOf(1000).setScale(2), response.summary().paid());
        assertEquals(BigDecimal.valueOf(1000).setScale(2), response.summary().remaining());
        verify(orderTransactionService).handlePaymentStatus(firstOrder, false);
        verify(orderTransactionService, never()).handlePaymentStatus(secondOrder, false);
        verify(manualPaymentAutoConfirmationService).retireOpenLinksForPaidOrder(firstOrder);
        verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBan(firstOrder, "Оплата общего счета");
        verify(nextOrderRequestService, never()).openForPaidOrder(any());

        var lockOrder = inOrder(
                invoiceOrderRepository,
                orderAggregateMutationLockService,
                invoiceRepository,
                paymentLinkRepository,
                actualPaymentAttributionFlowPolicy,
                orderTransactionService
        );
        lockOrder.verify(invoiceOrderRepository).findOrderIdsByInvoiceId(10L);
        lockOrder.verify(orderAggregateMutationLockService).lock(101L);
        lockOrder.verify(orderAggregateMutationLockService).lock(102L);
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(102L);
        lockOrder.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        lockOrder.verify(actualPaymentAttributionFlowPolicy).requireLegacyFlowLocked();
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        lockOrder.verify(orderTransactionService).handlePaymentStatus(firstOrder, false);
    }

    @Test
    void markOrderPaidRejectsBankInitReservedWhileWaitingForOrderLock() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink reservedLink = new PaymentLink();
        reservedLink.setOrder(order);
        reservedLink.setStatus(PaymentLinkStatus.CREATED);
        reservedLink.setBankInitNonce("active-init");

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(reservedLink));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.markOrderPaid(10L, 101L)
        );

        assertEquals(409, exception.getStatusCode().value());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());

        var lockOrder = inOrder(
                orderAggregateMutationLockService,
                invoiceRepository,
                paymentLinkRepository
        );
        lockOrder.verify(orderAggregateMutationLockService).lock(101L);
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        lockOrder.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
    }

    @Test
    void markOrderPaidRejectsNeedsReconciliationWithoutProviderPaymentId() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink quarantinedLink = new PaymentLink();
        quarantinedLink.setOrder(order);
        quarantinedLink.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(quarantinedLink));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.markOrderPaid(10L, 101L)
        );

        assertEquals(409, exception.getStatusCode().value());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
        verify(paymentLinkRepository, times(2)).findByOrderIdForUpdate(101L);
    }

    @Test
    void invoiceMutationRejectsMembershipDriftInsteadOfLockingNewOrderAfterInvoice() throws Exception {
        CommonInvoice invoice = invoice(account());
        CommonInvoiceOrder observedItem = item(invoice, order(101L));
        CommonInvoiceOrder concurrentlyAttachedItem = item(invoice, order(102L));

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L))
                .thenReturn(List.of(observedItem, concurrentlyAttachedItem));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.invoice(10L)
        );

        assertEquals(409, exception.getStatusCode().value());
        assertTrue(exception.getReason().contains("common_invoice_membership_changed"));
        verify(orderAggregateMutationLockService).lock(101L);
        verify(orderAggregateMutationLockService, never()).lock(102L);
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(10L);
        verify(paymentLinkRepository, never()).findByOrderIdForUpdate(any());
    }

    @Test
    void fullPrepaymentSettlementIsDeferredUntilOwningTransactionCommits() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setAmountKopecks(100_000L);
        TransactionSynchronizationManager.initSynchronization();

        Boolean deferred = ReflectionTestUtils.invokeMethod(
                service,
                "deferReadyCommonInvoiceFinalizationUntilAfterCommit",
                invoice
        );

        assertTrue(Boolean.TRUE.equals(deferred));
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void manualPaymentRequiresCommentOrReceipt() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        CommonInvoiceOrder invoiceItem = item(invoice, order(101L));

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(invoiceItem));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.markPaid(
                        10L,
                        new ManualPaymentConfirmationRequest(" ", " "),
                        () -> "alex"
                )
        );

        assertEquals(400, exception.getStatusCode().value());
        assertFalse(invoiceItem.isPaid());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void applyConfirmedOrderPaymentMarksOnlyLinkedItemPaidAndClosesLinkedOrder(boolean ordinaryAfterPaperCancel) throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.REMINDER);
        Order paidOrder = order(101L);
        paidOrder.setStatus(status("Оплачено"));
        Order openOrder = order(102L);
        CommonInvoiceOrder paidItem = item(invoice, paidOrder);
        CommonInvoiceOrder openItem = item(invoice, openOrder);
        if (ordinaryAfterPaperCancel) {
            paidItem.setOrdinaryAfterPaperCancel(true);
            invoice.setPaperBankDocumentId("preserved-sibling-bank-document");
            invoice.setPaperInvoiceAutomationHold(true);
        }
        List<CommonInvoiceOrder> items = List.of(paidItem, openItem);
        LocalDateTime paidAt = LocalDateTime.of(2026, 6, 10, 18, 54, 53);
        PaymentLink confirmed = confirmedStandaloneBankPayment(501L, paidOrder, 100_000L);
        confirmed.setPaidAt(paidAt);

        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(confirmed));
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(paidItem));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(paidOrder)).thenReturn(BigDecimal.valueOf(1000));
        if (!ordinaryAfterPaperCancel) when(badReviewTaskService.getPayableSum(openOrder)).thenReturn(BigDecimal.valueOf(1000));

        boolean applied = service.applyConfirmedOrderPayment(101L, paidAt, "T-Bank/SBP оплата заказа");

        assertTrue(applied);
        assertTrue(paidItem.isPaid());
        assertFalse(openItem.isPaid());
        assertEquals(paidAt, paidItem.getPaidAt());
        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        assertEquals(200_000L, invoice.getAmountKopecks());
        assertEquals(100_000L, invoice.getPaidKopecks());
        if (ordinaryAfterPaperCancel) assertNull(invoice.getNextReminderAt());
        assertEquals(501L, paidItem.getSourcePaymentLinkId());
        assertNull(confirmed.getLastError());
        verify(orderTransactionService, never()).handlePaymentStatus(paidOrder, false);
        verify(orderTransactionService, never()).handlePaymentStatus(openOrder, false);
        verify(manualPaymentAutoConfirmationService).retireOpenLinksForPaidOrder(paidOrder);
        verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBan(paidOrder, "Оплата общего счета");
        verify(nextOrderRequestService, never()).openForPaidOrder(any());
        verify(invoiceOrderRepository, never()).findOrderIdsByInvoiceId(10L);
        verify(paymentLinkRepository, never())
                .findFirstByOrder_IdAndStatusAndLastErrorIsNullOrderByPaidAtDesc(
                        102L,
                        PaymentLinkStatus.CONFIRMED
                );

        var lockOrder = inOrder(
                orderAggregateMutationLockService,
                paymentLinkRepository,
                invoiceOrderRepository,
                invoiceRepository
        );
        lockOrder.verify(orderAggregateMutationLockService).lock(101L);
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        lockOrder.verify(invoiceOrderRepository).findByOrderIdWithInvoice(101L);
        lockOrder.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
    }

    @Test
    void ordinaryInvoiceRefreshDoesNotApplyStandalonePaymentWithoutPaymentLinkLocks() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.REMINDER);
        Order paidOrder = order(101L);
        Order openOrder = order(102L);
        CommonInvoiceOrder paidItem = item(invoice, paidOrder);
        CommonInvoiceOrder openItem = item(invoice, openOrder);
        List<CommonInvoiceOrder> items = List.of(paidItem, openItem);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(paidOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(badReviewTaskService.getPayableSum(openOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse response = service.invoice(10L);

        assertFalse(paidItem.isPaid());
        assertNull(paidItem.getPaidAt());
        assertFalse(openItem.isPaid());
        assertEquals(CommonInvoiceStatus.REMINDER, invoice.getStatus());
        assertEquals(BigDecimal.ZERO.setScale(2), response.summary().paid());
        assertEquals(BigDecimal.valueOf(2000).setScale(2), response.summary().remaining());
        verify(orderTransactionService, never()).handlePaymentStatus(paidOrder, false);
        verify(orderTransactionService, never()).handlePaymentStatus(openOrder, false);
        verify(manualPaymentAutoConfirmationService, never()).retireOpenLinksForPaidOrder(paidOrder);
        verify(paymentInvoiceRetryScheduler, never()).cancelBadReviewAutoBan(paidOrder, "Оплата общего счета");
        verify(nextOrderRequestService, never()).openForPaidOrder(any());
        verify(paymentLinkRepository, never())
                .findFirstByOrder_IdAndStatusAndLastErrorIsNullOrderByPaidAtDesc(anyLong(), any());
    }

    @Test
    void invoiceReadKeepsInactivePredecessorAmountImmutable() {
        CommonBillingAccount account = account();
        CommonInvoice predecessor = invoice(account);
        predecessor.setStatus(CommonInvoiceStatus.UNPAID);
        predecessor.setAmountKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder historicalItem = item(predecessor, order);
        historicalItem.setActiveMembership(false);
        historicalItem.setUnpaid(true);
        historicalItem.setAmountKopecks(100_000L);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(predecessor));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(historicalItem));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse response = service.invoice(10L);

        assertEquals(100_000L, historicalItem.getAmountKopecks());
        assertEquals(100_000L, predecessor.getAmountKopecks());
        assertEquals(100_000L, response.summary().amountKopecks());
        verify(badReviewTaskService, never()).getPayableSum(order);
        verify(invoiceOrderRepository, never()).saveAll(any());
    }

    @Test
    void genericMarkPaidRejectsFrozenLiveContractorCommonSource() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setContractorAllocationId(701L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        CommonInvoiceOrder invoiceItem = item(invoice, order(101L));
        stubLockedInvoice(invoice, invoiceItem, invoiceItem.getOrder());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.markPaid(
                        10L,
                        new ManualPaymentConfirmationRequest("Выписка", ""),
                        () -> "manager"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertFalse(invoiceItem.isPaid());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }


    @Test
    void attributedMarkPaidCancelsUnpaidTbankSessionBeforeCreditingActualRecipient() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("active-order");
        invoice.setTbankPaymentId("active-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay.example/active");
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                811L,
                invoice,
                "CURRENT",
                "active-order",
                "active-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubLockedInvoice(invoice, invoiceItem, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(invoiceItem));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(paymentProfile()));
        when(paymentProfileService.toRuntimeForTerminal(any(), eq("terminal"))).thenReturn(runtimeProfile());
        when(tbankClient.getState(any(), eq("active-payment"))).thenReturn(new TbankGetStateResponse(
                true, "0", null, null, "terminal", "FORM_SHOWED",
                "active-payment", "active-order", 100_000L
        ));
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                true, "0", null, null, "terminal", "CANCELED",
                "active-payment", "active-order", 100_000L, 100_000L, 0L
        ));
        CommonManualPaymentAttributionRequest request = new CommonManualPaymentAttributionRequest(
                "active-tbank",
                true,
                true,
                LocalDateTime.of(2026, 8, 15, 12, 0),
                "Клиент перевёл другому получателю",
                "",
                List.of(new CommonManualPaymentAttributionRowRequest(
                        "specialist",
                        ContractorRecipientType.SPECIALIST,
                        7L,
                        100_000L
                ))
        );

        CommonInvoiceDetailsResponse response = service.markPaidWithAttributions(
                10L,
                request,
                () -> "manager"
        );

        assertNotNull(response);
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertTrue(invoiceItem.isPaid());
        assertEquals("CANCELED", ref.getStatus());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getPaymentUrl());
        verify(commonManualPaymentAttributionCoordinator).recordFinalReceipt(
                eq(invoice), eq(List.of(invoiceItem)), eq(100_000L), serverTimed(request), any()
        );
        verify(paymentNotificationOutboxRepository).enqueueRecipients(10L);
        verify(paymentNotificationOutboxRepository).enqueueClient(10L);
        var bankOrder = inOrder(tbankClient);
        bankOrder.verify(tbankClient).getState(any(), eq("active-payment"));
        bankOrder.verify(tbankClient).cancel(any(), any());
    }

    @Test
    void attributedMarkPaidAcceptsConcurrentCanceledWebhookBeforeCreditingActualRecipient() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("active-order");
        invoice.setTbankPaymentId("active-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay.example/active");
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                815L,
                invoice,
                "CURRENT",
                "active-order",
                "active-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubLockedInvoice(invoice, invoiceItem, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(invoiceItem));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(paymentProfile()));
        when(paymentProfileService.toRuntimeForTerminal(any(), eq("terminal"))).thenReturn(runtimeProfile());
        when(tbankClient.getState(any(), eq("active-payment"))).thenReturn(new TbankGetStateResponse(
                true, "0", null, null, "terminal", "FORM_SHOWED",
                "active-payment", "active-order", 100_000L
        ));
        when(tbankClient.cancel(any(), any())).thenAnswer(ignored -> {
            assertTrue(invoice.getLastError().startsWith("manual_payment_tbank_reconciliation_in_progress:INVOICED"));
            ref.setStatus("CANCELED");
            invoice.setTbankOrderId(null);
            invoice.setTbankPaymentId(null);
            invoice.setTbankTerminalKey(null);
            invoice.setTbankPaymentAmountKopecks(null);
            invoice.setPaymentUrl(null);
            return new TbankCancelResponse(
                    true, "0", null, null, "terminal", "CANCELED",
                    "active-payment", "active-order", 100_000L, 100_000L, 0L
            );
        });
        CommonManualPaymentAttributionRequest request = new CommonManualPaymentAttributionRequest(
                "concurrent-canceled-webhook",
                true,
                true,
                LocalDateTime.of(2026, 8, 28, 15, 31),
                "Клиент перевёл специалисту",
                "",
                List.of(new CommonManualPaymentAttributionRowRequest(
                        "specialist-1",
                        ContractorRecipientType.SPECIALIST,
                        1L,
                        100_000L
                ))
        );

        CommonInvoiceDetailsResponse response = service.markPaidWithAttributions(
                10L,
                request,
                () -> "manager"
        );

        assertNotNull(response);
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertTrue(invoiceItem.isPaid());
        assertEquals("CANCELED", ref.getStatus());
        assertNull(invoice.getTbankPaymentId());
        verify(commonManualPaymentAttributionCoordinator).recordFinalReceipt(
                eq(invoice), eq(List.of(invoiceItem)), eq(100_000L), serverTimed(request), any()
        );
    }

    @Test
    void attributedMarkPaidDoesNotOverwriteConcurrentConfirmedWebhookWithCanceledState() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("active-order");
        invoice.setTbankPaymentId("active-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay.example/active");
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                814L,
                invoice,
                "CURRENT",
                "active-order",
                "active-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubLockedInvoice(invoice, invoiceItem, order);
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(paymentProfile()));
        when(paymentProfileService.toRuntimeForTerminal(any(), eq("terminal"))).thenReturn(runtimeProfile());
        when(tbankClient.getState(any(), eq("active-payment"))).thenReturn(new TbankGetStateResponse(
                true, "0", null, null, "terminal", "FORM_SHOWED",
                "active-payment", "active-order", 100_000L
        ));
        when(tbankClient.cancel(any(), any())).thenAnswer(ignored -> {
            ref.setStatus("CONFIRMED");
            return new TbankCancelResponse(
                    true, "0", null, null, "terminal", "CANCELED",
                    "active-payment", "active-order", 100_000L, 100_000L, 0L
            );
        });
        CommonManualPaymentAttributionRequest request = new CommonManualPaymentAttributionRequest(
                "concurrent-confirmed-webhook",
                true,
                true,
                LocalDateTime.of(2026, 8, 15, 12, 0),
                "Клиент оплатил по прежним реквизитам",
                "",
                List.of(new CommonManualPaymentAttributionRowRequest(
                        "specialist",
                        ContractorRecipientType.SPECIALIST,
                        7L,
                        100_000L
                ))
        );

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.markPaidWithAttributions(10L, request, () -> "manager")
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("manual_payment_tbank_payment_detected:INVOICED"));
        assertEquals("CONFIRMED", ref.getStatus());
        assertFalse(invoiceItem.isPaid());
        verify(commonManualPaymentAttributionCoordinator, never()).recordFinalReceipt(
                any(), anyList(), anyLong(), any(), any()
        );
    }

    @Test
    void attributedMarkPaidStopsWhenTbankReportsFinancialMovement() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("active-order");
        invoice.setTbankPaymentId("active-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay.example/active");
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                812L,
                invoice,
                "CURRENT",
                "active-order",
                "active-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubLockedInvoice(invoice, invoiceItem, order);
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(paymentProfile()));
        when(paymentProfileService.toRuntimeForTerminal(any(), eq("terminal"))).thenReturn(runtimeProfile());
        when(tbankClient.getState(any(), eq("active-payment"))).thenReturn(new TbankGetStateResponse(
                true, "0", null, null, "terminal", "CONFIRMED",
                "active-payment", "active-order", 100_000L
        ));
        CommonManualPaymentAttributionRequest request = new CommonManualPaymentAttributionRequest(
                "active-tbank-confirmed",
                true,
                true,
                LocalDateTime.of(2026, 8, 15, 12, 0),
                "Клиент перевёл другому получателю",
                "",
                List.of(new CommonManualPaymentAttributionRowRequest(
                        "specialist",
                        ContractorRecipientType.SPECIALIST,
                        7L,
                        100_000L
                ))
        );

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.markPaidWithAttributions(10L, request, () -> "manager")
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("платёжное движение"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("CONFIRMED", ref.getStatus());
        assertFalse(invoiceItem.isPaid());
        verify(tbankClient, never()).cancel(any(), any());
        verify(commonManualPaymentAttributionCoordinator, never()).recordFinalReceipt(
                any(), anyList(), anyLong(), any(), any()
        );
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void attributedMarkPaidResumesAfterBackgroundCancellationClosedTheTbankSession() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("manual_payment_tbank_reconciliation_retry:INVOICED: timeout");
        invoice.setAmountKopecks(100_000L);
        invoice.setTbankOrderId("active-order");
        invoice.setTbankPaymentId("active-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        CommonInvoicePaymentRef ref = paymentRef(
                813L,
                invoice,
                "CANCELED",
                "active-order",
                "active-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        stubLockedInvoice(invoice, invoiceItem, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(invoiceItem));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        CommonManualPaymentAttributionRequest request = new CommonManualPaymentAttributionRequest(
                "retry-after-background-cancel",
                true,
                true,
                LocalDateTime.of(2026, 8, 15, 12, 0),
                "Клиент оплатил по прежним реквизитам",
                "",
                List.of(new CommonManualPaymentAttributionRowRequest(
                        "specialist",
                        ContractorRecipientType.SPECIALIST,
                        7L,
                        100_000L
                ))
        );

        CommonInvoiceDetailsResponse response = service.markPaidWithAttributions(
                10L,
                request,
                () -> "manager"
        );

        assertNotNull(response);
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertTrue(invoiceItem.isPaid());
        assertEquals("CANCELED", ref.getStatus());
        assertNull(invoice.getTbankPaymentId());
        verifyNoInteractions(tbankClient);
        verify(commonManualPaymentAttributionCoordinator).recordFinalReceipt(
                eq(invoice), eq(List.of(invoiceItem)), eq(100_000L), serverTimed(request), any()
        );
    }

    @Test
    void finalAttributionFailureStopsSuccessSideEffects() throws Exception {
        CommonBillingAccount account = account();
        account.setAutoRepeatOrders(true);
        Manager manager = manager(7L);
        manager.setClientId("whatsapp-manager");
        Company company = company();
        company.setManager(manager);
        company.setGroupId("120363@test");
        account.setInvoiceCompany(company);

        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteManualTaskId(900L);
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        stubLockedInvoice(invoice, invoiceItem, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(invoiceItem));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        CommonManualPaymentAttributionRequest request = new CommonManualPaymentAttributionRequest(
                "attribution-failure-before-effects",
                true,
                true,
                LocalDateTime.of(2026, 8, 15, 12, 0),
                "Клиент перевёл другому получателю",
                "",
                List.of(new CommonManualPaymentAttributionRowRequest(
                        "owner",
                        ContractorRecipientType.OWNER,
                        null,
                        100_000L
                ))
        );
        when(commonManualPaymentAttributionCoordinator.recordFinalReceipt(
                any(), anyList(), anyLong(), any(), any()
        )).thenThrow(new IllegalStateException("attribution failed"));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> service.markPaidWithAttributions(10L, request, () -> "manager")
        );

        assertEquals("attribution failed", exception.getMessage());
        verify(entityManager).flush();
        verify(commonManualPaymentAttributionCoordinator).recordFinalReceipt(
                any(), anyList(), anyLong(), any(), any()
        );
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        verify(manualPaymentTaskService, never()).completeCommonInvoiceTaskIfTargetReached(any());
        verify(nextOrderRequestService, never()).openForPaidOrder(any());
        verify(contractorPaymentShadowService, never()).reconcileCommonInvoiceId(anyLong());
    }

    @Test
    void genericPerOrderPaidRejectsFrozenLiveContractorCommonSource() {
        CommonInvoice invoice = invoice(account());
        invoice.setContractorAllocationId(702L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        CommonInvoiceOrder invoiceItem = item(invoice, order(101L));
        stubLockedInvoice(invoice, invoiceItem, invoiceItem.getOrder());

        assertThrows(
                ResponseStatusException.class,
                () -> service.markOrderPaid(
                        10L,
                        101L,
                        new ManualPaymentConfirmationRequest("Выписка", ""),
                        () -> "manager"
                )
        );

        verify(invoiceOrderRepository, never()).save(invoiceItem);
    }

    @Test
    void exactLatePredecessorConfirmationRetiresProvablyUnstartedSuccessor() {
        CommonBillingAccount account = account();
        CommonInvoice predecessor = invoice(account);
        predecessor.setStatus(CommonInvoiceStatus.UNPAID);
        predecessor.setContractorAllocationId(703L);
        predecessor.setPaymentRouteType("MANUAL_MOBILE_BANK");
        predecessor.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        predecessor.setAmountKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder predecessorItem = item(predecessor, order);
        predecessorItem.setActiveMembership(false);

        CommonInvoice successor = invoice(account);
        successor.setId(11L);
        successor.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        successor.setSupersedesInvoice(predecessor);
        successor.setStatus(CommonInvoiceStatus.READY);
        successor.setAmountKopecks(100_000L);
        CommonInvoiceOrder successorItem = item(successor, order);
        successorItem.setActiveMembership(true);

        ContractorPaymentAllocation allocation = new ContractorPaymentAllocation();
        allocation.setId(703L);
        allocation.setAmountKopecks(100_000L);
        stubLockedInvoice(predecessor, predecessorItem, order);
        when(invoiceRepository.findSuccessorsForUpdate(10L)).thenReturn(List.of(successor));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(predecessorItem));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(11L)).thenReturn(List.of(successorItem));
        when(invoiceRepository.existsBySupersedesInvoice_Id(11L)).thenReturn(false);
        when(invoiceOrderRepository.deleteByInvoiceId(11L)).thenReturn(1);
        when(contractorPaymentLiveRoutingService.validatedCommonConfirmationSource(10L, 703L))
                .thenReturn(allocation);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.confirmContractorPaymentSource(
                10L,
                100_000L,
                LocalDateTime.of(2026, 8, 13, 12, 0),
                "Поступление найдено в выписке получателя",
                () -> "admin"
        );

        assertEquals(CommonInvoiceStatus.PAID, predecessor.getStatus());
        assertEquals(LocalDateTime.of(2026, 8, 13, 12, 0), predecessor.getPaidAt());
        assertTrue(predecessorItem.isActiveMembership());
        verify(invoiceRepository).deleteById(11L);
        verify(contractorPaymentShadowService, never()).reconcileCommonInvoiceId(11L);
    }

    @Test
    void exactLatePredecessorConfirmationFailsWhenSuccessorWasStarted() throws Exception {
        CommonInvoice predecessor = invoice(account());
        predecessor.setStatus(CommonInvoiceStatus.UNPAID);
        predecessor.setContractorAllocationId(704L);
        predecessor.setPaymentRouteType("MANUAL_MOBILE_BANK");
        predecessor.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        predecessor.setAmountKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder predecessorItem = item(predecessor, order);
        predecessorItem.setActiveMembership(false);
        CommonInvoice successor = invoice(predecessor.getAccount());
        successor.setId(12L);
        successor.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        successor.setSupersedesInvoice(predecessor);
        successor.setSentAt(LocalDateTime.now().minusMinutes(1));
        CommonInvoiceOrder successorItem = item(successor, order);

        ContractorPaymentAllocation allocation = new ContractorPaymentAllocation();
        allocation.setId(704L);
        allocation.setAmountKopecks(100_000L);
        stubLockedInvoice(predecessor, predecessorItem, order);
        when(invoiceRepository.findSuccessorsForUpdate(10L)).thenReturn(List.of(successor));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(12L)).thenReturn(List.of(successorItem));
        when(contractorPaymentLiveRoutingService.validatedCommonConfirmationSource(10L, 704L))
                .thenReturn(allocation);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmContractorPaymentSource(
                        10L,
                        100_000L,
                        null,
                        "Поступление найдено",
                        () -> "admin"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertEquals(CommonInvoiceStatus.UNPAID, predecessor.getStatus());
        verify(invoiceRepository, never()).deleteById(12L);
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void approveReviewOrdersMovesCheckOrdersToPublication() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order toCheckOrder = order(101L);
        toCheckOrder.setStatus(status("В проверку"));
        Order inCheckOrder = order(102L);
        inCheckOrder.setStatus(status("На проверке"));
        Order newOrder = order(103L);
        newOrder.setStatus(status("Новый"));
        List<CommonInvoiceOrder> items = List.of(
                item(invoice, toCheckOrder),
                item(invoice, inCheckOrder),
                item(invoice, newOrder)
        );

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.approveReviewOrders(10L);

        verify(publicationApprovalService).validateExistingOrder(101L);
        verify(publicationApprovalService).validateExistingOrder(102L);
        verify(publicationApprovalService).approveExistingOrder(
                101L,
                "invoiceId=10;source=approve_all"
        );
        verify(publicationApprovalService).approveExistingOrder(
                102L,
                "invoiceId=10;source=approve_all"
        );
        verify(publicationApprovalService, never()).approveExistingOrder(
                eq(103L),
                any()
        );
    }

    @Test
    void approveReviewOrdersPrevalidatesEveryOrderBeforeChangingAnyOrder() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order firstOrder = order(101L);
        firstOrder.setStatus(status("В проверку"));
        Order secondOrder = order(102L);
        secondOrder.setStatus(status("На проверке"));
        List<CommonInvoiceOrder> items = List.of(
                item(invoice, firstOrder),
                item(invoice, secondOrder)
        );

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        doAnswer(invocation -> {
            Long orderId = invocation.getArgument(0);
            if (Long.valueOf(102L).equals(orderId)) {
                throw new com.hunt.otziv.p_products.review.exception.PublicationApprovalException(
                        102L,
                        "есть пустой текст",
                        "заполните текст"
                );
            }
            return null;
        }).when(publicationApprovalService).validateExistingOrder(any());

        assertThrows(
                com.hunt.otziv.p_products.review.exception.PublicationApprovalException.class,
                () -> service.approveReviewOrders(10L)
        );

        verify(publicationApprovalService).validateExistingOrder(101L);
        verify(publicationApprovalService).validateExistingOrder(102L);
        verify(publicationApprovalService, never()).approveExistingOrder(any(), any());
    }

    @Test
    void approveReviewOrdersRejectsInvoiceWithoutCheckOrders() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order order = order(101L);
        order.setStatus(status("Новый"));

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item(invoice, order)));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.approveReviewOrders(10L)
        );

        assertEquals(409, exception.getStatusCode().value());
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(any(), any());
    }

    @Test
    void markPaidOpensNextOrdersOnlyAfterWholeInvoiceIsClosed() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem);

        invoice.setAmountKopecks(200_000L);
        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(firstOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(badReviewTaskService.getPayableSum(secondOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse response = service.markPaid(10L);

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertNotNull(invoice.getClosedAt());
        assertEquals(invoice.getPaidAt(), invoice.getClosedAt());
        assertEquals("PAID", invoice.getCloseReason());
        assertEquals("system", invoice.getClosedBy());
        assertEquals(BigDecimal.valueOf(2000).setScale(2), response.summary().paid());
        assertEquals("MANUAL", invoice.getPaymentMethod());
        assertEquals("system", invoice.getManualPaidBy());
        assertEquals("MANUAL", firstItem.getPaymentMethod());
        assertEquals("Внутреннее подтверждение", firstItem.getManualPaymentComment());
        verify(orderTransactionService).handlePaymentStatus(firstOrder, false);
        verify(orderTransactionService).handlePaymentStatus(secondOrder, false);
        verify(manualPaymentAutoConfirmationService).retireOpenLinksForPaidOrder(firstOrder);
        verify(manualPaymentAutoConfirmationService).retireOpenLinksForPaidOrder(secondOrder);
        verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBan(firstOrder, "Оплата общего счета");
        verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBan(secondOrder, "Оплата общего счета");
        verify(nextOrderRequestService).openForPaidOrder(firstOrder);
        verify(nextOrderRequestService).openForPaidOrder(secondOrder);
    }

    @Test
    void markPaidDoesNotOpenNextOrdersWhenAutoRepeatDisabled() throws Exception {
        CommonBillingAccount account = account();
        account.setAutoRepeatOrders(false);
        CommonInvoice invoice = invoice(account);
        CommonInvoiceOrder item = item(invoice, order(101L));
        List<CommonInvoiceOrder> items = List.of(item);

        invoice.setAmountKopecks(100_000L);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markPaid(10L);

        verify(nextOrderRequestService, never()).openForPaidOrder(any());
    }

    @Test
    void markPaidPropagatesOrderClosingFailureForAtomicRollback() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        List<CommonInvoiceOrder> items = List.of(item);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        RuntimeException persistenceFailure = new RuntimeException("zp");
        when(orderTransactionService.handlePaymentStatus(order, false)).thenThrow(persistenceFailure);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> service.markPaid(10L));

        assertSame(persistenceFailure, thrown.getCause());
        assertTrue(thrown.getMessage().contains("operation=close_order"));
        assertTrue(thrown.getMessage().contains("invoiceId=10"));
        assertTrue(thrown.getMessage().contains("orderId=101"));
        assertFalse(item.isPaid());
        assertTrue(invoice.getStatus() != CommonInvoiceStatus.NEEDS_ATTENTION);
        assertTrue(invoice.getLastError() == null || !invoice.getLastError().contains("close_failed"));
        verify(nextOrderRequestService, never()).openForPaidOrder(any());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void markPaidPropagatesNextOrderFailureWithoutInlineSuccessNotification() throws Exception {
        CommonBillingAccount account = account();
        account.setAutoRepeatOrders(true);
        CommonInvoice invoice = invoice(account);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        List<CommonInvoiceOrder> items = List.of(item);

        invoice.setAmountKopecks(100_000L);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        RuntimeException persistenceFailure = new RuntimeException("next");
        when(nextOrderRequestService.openForPaidOrder(order)).thenThrow(persistenceFailure);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> service.markPaid(10L));

        assertSame(persistenceFailure, thrown.getCause());
        assertTrue(thrown.getMessage().contains("operation=open_next_order"));
        assertTrue(thrown.getMessage().contains("invoiceId=10"));
        assertTrue(thrown.getMessage().contains("orderId=101"));
        assertTrue(item.isPaid());
        assertTrue(invoice.getStatus() != CommonInvoiceStatus.NEEDS_ATTENTION);
        assertTrue(invoice.getLastError() == null || !invoice.getLastError().contains("next_order_failed"));
        verify(paymentNotificationOutboxRepository).enqueueClient(10L);
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void managerCanCloseStandaloneRouteConflictWhenCommonInvoiceWasPaidToCard() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError(
                "standalone_payment_route_conflict: Заказ #23987 нельзя включить в общий счет: ссылка #3967 EXPIRED"
        );
        Order firstOrder = order(23_489L);
        Order secondOrder = order(23_490L);
        Order thirdOrder = order(23_987L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        CommonInvoiceOrder thirdItem = item(invoice, thirdOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem, thirdItem);

        PaymentLink localBankDraft = new PaymentLink();
        localBankDraft.setId(4_778L);
        localBankDraft.setOrder(firstOrder);
        localBankDraft.setStatus(PaymentLinkStatus.CREATED);
        localBankDraft.setPaymentMethod(PaymentMethod.BANK_FORM);
        localBankDraft.setAmountKopecks(200_000L);
        PaymentLink expiredManual = new PaymentLink();
        expiredManual.setId(3_967L);
        expiredManual.setOrder(thirdOrder);
        expiredManual.setStatus(PaymentLinkStatus.EXPIRED);
        expiredManual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        expiredManual.setAmountKopecks(120_000L);
        expiredManual.setLastError("Платежная ссылка пересоздана из-за изменения суммы или маршрута оплаты");
        PaymentLink waitingManual = new PaymentLink();
        waitingManual.setId(4_640L);
        waitingManual.setOrder(thirdOrder);
        waitingManual.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        waitingManual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        waitingManual.setAmountKopecks(120_000L);
        List<PaymentLink> links = List.of(localBankDraft, expiredManual, waitingManual);
        List<Long> orderIds = List.of(23_489L, 23_490L, 23_987L);

        invoice.setAmountKopecks(640_000L);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(orderIds);
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(items);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(orderAggregateMutationLockService.lock(23_489L)).thenReturn(firstOrder);
        when(orderAggregateMutationLockService.lock(23_490L)).thenReturn(secondOrder);
        when(orderAggregateMutationLockService.lock(23_987L)).thenReturn(thirdOrder);
        when(paymentLinkRepository.findByOrderIdInForRead(orderIds)).thenReturn(links);
        when(paymentLinkRepository.findByOrderIdForUpdate(23_489L)).thenReturn(List.of(localBankDraft));
        when(paymentLinkRepository.findByOrderIdForUpdate(23_490L)).thenReturn(List.of());
        when(paymentLinkRepository.findByOrderIdForUpdate(23_987L)).thenReturn(List.of(expiredManual, waitingManual));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        when(badReviewTaskService.getPayableSum(firstOrder)).thenReturn(BigDecimal.valueOf(2000));
        when(badReviewTaskService.getPayableSum(secondOrder)).thenReturn(BigDecimal.valueOf(3200));
        when(badReviewTaskService.getPayableSum(thirdOrder)).thenReturn(BigDecimal.valueOf(1200));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse response = service.reportPaidByManualCardTransfer(
                10L,
                new CommonInvoiceManualCardPaymentRequest("Клиент перевел всю сумму менеджеру на карту"),
                () -> "manager@example.ru"
        );

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertEquals(640_000L, invoice.getPaidKopecks());
        assertEquals("MANUAL", invoice.getPaymentMethod());
        assertEquals("manager@example.ru", invoice.getManualPaidBy());
        assertEquals("Клиент перевел всю сумму менеджеру на карту", invoice.getManualPaymentComment());
        assertEquals(PaymentLinkStatus.CANCELED, localBankDraft.getStatus());
        assertEquals(PaymentLinkStatus.CANCELED, expiredManual.getStatus());
        assertEquals(PaymentLinkStatus.CANCELED, waitingManual.getStatus());
        assertEquals("PAID", response.summary().status());
        verify(taskReceiptIntegrationService).release(
                localBankDraft,
                "Отдельный маршрут отменен после ручной оплаты общего счета"
        );
        verify(taskReceiptIntegrationService).release(
                expiredManual,
                "Отдельный маршрут отменен после ручной оплаты общего счета"
        );
        verify(taskReceiptIntegrationService).release(
                waitingManual,
                "Отдельный маршрут отменен после ручной оплаты общего счета"
        );
        ArgumentCaptor<ManualCardPaymentReviewNotificationService.CommonInvoiceReviewRequest> notification =
                ArgumentCaptor.forClass(ManualCardPaymentReviewNotificationService.CommonInvoiceReviewRequest.class);
        verify(manualCardPaymentReviewNotificationService).notifyCommonInvoiceAfterCommit(notification.capture());
        assertEquals(640_000L, notification.getValue().amountKopecks());
        assertEquals(orderIds, notification.getValue().orderIds());
        assertEquals(Set.of(4_778L, 3_967L, 4_640L), Set.copyOf(notification.getValue().closedRouteIds()));
    }

    @Test
    void managerManualCommonPaymentFailsClosedForAuthorizedStandaloneBankPayment() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("standalone_payment_route_conflict: active bank route");
        Order order = order(23_987L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink authorized = confirmedStandaloneBankPayment(3_967L, order, 100_000L);
        authorized.setStatus(PaymentLinkStatus.AUTHORIZED);
        authorized.setProviderTerminalStatus("AUTHORIZED");
        authorized.setPaidAt(null);
        authorized.setConfirmedAmountKopecks(null);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(23_987L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(orderAggregateMutationLockService.lock(23_987L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdInForRead(List.of(23_987L))).thenReturn(List.of(authorized));
        when(paymentLinkRepository.findByOrderIdForUpdate(23_987L)).thenReturn(List.of(authorized));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.reportPaidByManualCardTransfer(
                        10L,
                        new CommonInvoiceManualCardPaymentRequest("Оплачено менеджеру"),
                        () -> "manager@example.ru"
                )
        );

        assertTrue(exception.getReason().contains("не закрыт безопасно"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertFalse(item.isPaid());
        verify(manualCardPaymentReviewNotificationService, never()).notifyCommonInvoiceAfterCommit(any());
    }

    @Test
    void managerManualCommonPaymentCannotCancelStandaloneContractorRoute() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("standalone_payment_route_conflict: contractor route");
        Order order = order(23_988L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink contractorRoute = new PaymentLink();
        contractorRoute.setId(3_968L);
        contractorRoute.setOrder(order);
        contractorRoute.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        contractorRoute.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        contractorRoute.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        contractorRoute.setAmountKopecks(100_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(23_988L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(orderAggregateMutationLockService.lock(23_988L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdInForRead(List.of(23_988L)))
                .thenReturn(List.of(contractorRoute));
        when(paymentLinkRepository.findByOrderIdForUpdate(23_988L))
                .thenReturn(List.of(contractorRoute));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.reportPaidByManualCardTransfer(
                        10L,
                        new CommonInvoiceManualCardPaymentRequest("Оплачено менеджеру"),
                        () -> "manager@example.ru"
                )
        );

        assertTrue(exception.getReason().contains("не закрыт безопасно"));
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, contractorRoute.getStatus());
        assertFalse(item.isPaid());
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void managerManualCommonPaymentCancelsFormShowedBankRouteBeforeClosingInvoice() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("standalone_payment_route_conflict: form showed");
        Order order = order(25_047L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink bankLink = new PaymentLink();
        bankLink.setId(5_208L);
        bankLink.setOrder(order);
        bankLink.setStatus(PaymentLinkStatus.INITIATED);
        bankLink.setPaymentMethod(PaymentMethod.SBP_QR);
        bankLink.setAmountKopecks(100_000L);
        bankLink.setTbankPaymentId("8959416400");
        bankLink.setTbankOrderId("o25047-f0354eff3ce1");
        bankLink.setTbankTerminalKey("terminal");
        bankLink.setProviderTerminalStatus("FORM_SHOWED");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(25_047L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(orderAggregateMutationLockService.lock(25_047L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdInForRead(List.of(25_047L))).thenReturn(List.of(bankLink));
        when(paymentLinkRepository.findByOrderIdForUpdate(25_047L)).thenReturn(List.of(bankLink));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        doAnswer(invocation -> {
            bankLink.setStatus(PaymentLinkStatus.CANCELED);
            bankLink.setProviderTerminalStatus("CANCELED");
            return null;
        }).when(paymentLinkService).cancel(5_208L);

        service.reportPaidByManualCardTransfer(
                10L,
                new CommonInvoiceManualCardPaymentRequest("Клиент оплатил переводом на карту"),
                () -> "manager@example.ru"
        );

        verify(paymentLinkService).reconcileBankLink(eq(5_208L), any(LocalDateTime.class));
        verify(paymentLinkService).cancel(5_208L);
        verify(actualPaymentAttributionFlowPolicy).requireLegacyFlowLocked();
        assertEquals(PaymentLinkStatus.CANCELED, bankLink.getStatus());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertTrue(item.isPaid());
    }

    @Test
    void markUnpaidMovesAllOpenItemsThroughOrderBusinessLogic() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markUnpaid(10L);

        assertEquals(CommonInvoiceStatus.UNPAID, invoice.getStatus());
        assertTrue(firstItem.isUnpaid());
        assertTrue(secondItem.isUnpaid());
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Не оплачено");
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(102L, "Не оплачено");
        verify(badReviewTaskService).createTasksForUnpaidOrder(firstOrder);
        verify(badReviewTaskService).createTasksForUnpaidOrder(secondOrder);
    }

    @Test
    void markUnpaidRejectsPaidInvoice() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PAID);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        assertThrows(ResponseStatusException.class, () -> service.markUnpaid(10L));
        verify(orderStatusTransitionService, never()).changeStatusForOrder(any(), any());
    }

    @Test
    void markUnpaidRejectsInvoiceWithoutUnpaidItems() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        CommonInvoiceOrder item = item(invoice, order(101L));
        item.setPaid(true);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        assertThrows(ResponseStatusException.class, () -> service.markUnpaid(10L));
        verify(orderStatusTransitionService, never()).changeStatusForOrder(any(), any());
    }

    @Test
    void markUnpaidDoesNotSetInvoiceUnpaidWhenAnyOrderTransitionFails() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        doAnswer(invocation -> {
            Long orderId = invocation.getArgument(0);
            if (Long.valueOf(102L).equals(orderId)) {
                throw new RuntimeException("status");
            }
            return true;
        }).when(orderStatusTransitionService).changeStatusForCommonBillingOrder(any(), any());

        assertThrows(ResponseStatusException.class, () -> service.markUnpaid(10L));

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertFalse(firstItem.isUnpaid());
        assertFalse(secondItem.isUnpaid());
        verify(invoiceRepository, never()).save(invoice);
        verify(invoiceOrderRepository, never()).saveAll(any());
    }

    @Test
    void markBanRejectsManagerWhenBadReviewTasksAreStillPending() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L)))
                .thenReturn(Map.of(101L, new com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary(
                        2,
                        1,
                        1,
                        0,
                        BigDecimal.valueOf(300),
                        BigDecimal.valueOf(300)
                )));

        assertThrows(ResponseStatusException.class, () -> service.markBan(10L));

        assertEquals(CommonInvoiceStatus.UNPAID, invoice.getStatus());
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(any(), any());
        verify(orderStatusTransitionService, never()).changeStatusForPrivilegedCommonBillingOrder(any(), any());
    }

    @Test
    void markBanMovesAllUnpaidItemsToBanWhenBadReviewTasksAreDone() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(firstItem, secondItem));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L, 102L)))
                .thenReturn(Map.of(
                        101L, new com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(300), BigDecimal.ZERO),
                        102L, new com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(400), BigDecimal.ZERO)
                ));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markBan(10L);

        assertEquals(CommonInvoiceStatus.BAN, invoice.getStatus());
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Бан");
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(102L, "Бан");
    }

    @Test
    void privilegedMarkBanCancelsPendingBadReviewTasks() throws Exception {
        authenticateAdmin();
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L)))
                .thenReturn(Map.of(101L, new com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary(
                        2,
                        1,
                        1,
                        0,
                        BigDecimal.valueOf(300),
                        BigDecimal.valueOf(300)
                )));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markBan(10L);

        assertEquals(CommonInvoiceStatus.BAN, invoice.getStatus());
        verify(badReviewTaskService).cancelPendingTasksForOrder(order);
        verify(orderStatusTransitionService).changeStatusForPrivilegedCommonBillingOrder(101L, "Бан");
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(any(), any());
    }

    @Test
    void terminalInvoicesRejectPaymentMessagesAndPositionChanges() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice paidInvoice = invoice(account);
        paidInvoice.setStatus(CommonInvoiceStatus.PAID);
        CommonInvoice unpaidInvoice = invoice(account);
        unpaidInvoice.setStatus(CommonInvoiceStatus.UNPAID);
        CommonInvoice banInvoice = invoice(account);
        banInvoice.setStatus(CommonInvoiceStatus.BAN);
        CommonInvoice disabledInvoice = invoice(account);
        disabledInvoice.setStatus(CommonInvoiceStatus.DISABLED);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(paidInvoice))
                .thenReturn(Optional.of(paidInvoice))
                .thenReturn(Optional.of(paidInvoice))
                .thenReturn(Optional.of(paidInvoice))
                .thenReturn(Optional.of(unpaidInvoice))
                .thenReturn(Optional.of(unpaidInvoice))
                .thenReturn(Optional.of(unpaidInvoice))
                .thenReturn(Optional.of(unpaidInvoice))
                .thenReturn(Optional.of(banInvoice))
                .thenReturn(Optional.of(banInvoice))
                .thenReturn(Optional.of(banInvoice))
                .thenReturn(Optional.of(banInvoice))
                .thenReturn(Optional.of(disabledInvoice))
                .thenReturn(Optional.of(disabledInvoice))
                .thenReturn(Optional.of(disabledInvoice))
                .thenReturn(Optional.of(disabledInvoice));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
        assertThrows(ResponseStatusException.class, () -> service.sendManualReminder(10L));
        assertThrows(ResponseStatusException.class, () -> service.markPaid(10L));
        assertThrows(ResponseStatusException.class, () -> service.markOrderPaid(10L, 101L));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
        assertThrows(ResponseStatusException.class, () -> service.sendManualReminder(10L));
        assertThrows(ResponseStatusException.class, () -> service.markOrderPaid(10L, 101L));
        assertThrows(ResponseStatusException.class, () -> service.detachOrder(10L, 101L));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
        assertThrows(ResponseStatusException.class, () -> service.sendManualReminder(10L));
        assertThrows(ResponseStatusException.class, () -> service.markPaid(10L));
        assertThrows(ResponseStatusException.class, () -> service.detachOrder(10L, 101L));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
        assertThrows(ResponseStatusException.class, () -> service.sendManualReminder(10L));
        assertThrows(ResponseStatusException.class, () -> service.markPaid(10L));
        assertThrows(ResponseStatusException.class, () -> service.detachOrder(10L, 101L));

        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void removingDemidovReviewPositionsRecalculatesSevenToFourAndLatePublicationJoinsCurrentOrNextInvoice(boolean previousInvoiceFrozen) {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("review_approval_failed: order=27391; problem=duplicate text in an earlier attempt");
        invoice.setAmountKopecks(140_000L);
        List<CommonInvoiceOrder> positions = new ArrayList<>();
        for (long id : List.of(27390L, 27391L, 27394L, 27392L, 27393L, 27395L, 27396L)) {
            Order order = order(id);
            boolean ready = positions.size() >= 3;
            order.setStatus(status(ready ? "Ожидает общего счета" : "На проверке"));
            order.setSum(BigDecimal.valueOf(200));
            CommonInvoiceOrder position = item(invoice, order);
            position.setReady(ready); position.setAmountKopecks(20_000);
            position.setOriginalOrderStatusTitle(order.getStatus().getTitle());
            positions.add(position);
            when(orderAggregateMutationLockService.lock(id)).thenReturn(order);
            if (!ready) when(invoiceOrderRepository.findByOrderIdWithInvoice(id)).thenAnswer(ignored ->
                    positions.stream().filter(p -> p.getOrder().getId().equals(id)).findFirst());
        }
        Order lateOrder = positions.getFirst().getOrder();
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenAnswer(ignored ->
                positions.stream().map(p -> p.getOrder().getId()).toList());
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenAnswer(ignored -> List.copyOf(positions));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenAnswer(ignored ->
                positions.stream().filter(p -> p.getInvoice().getId().equals(10L)).toList());
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(invoice.getAccount().getId())).thenReturn(Optional.of(invoice.getAccount()));
        when(orderStatusService.getOrderStatusByTitle(anyString())).thenAnswer(call -> status(call.getArgument(0)));
        when(badReviewTaskService.getPayableSum(any())).thenReturn(BigDecimal.valueOf(200));
        doAnswer(call -> { positions.remove(call.getArgument(0)); return null; }).when(invoiceOrderRepository).delete(any());

        service.detachOrder(10L, 27390L);
        assertEquals(120_000L, invoice.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("27391"));
        service.detachOrder(10L, 27391L);
        assertEquals(100_000L, invoice.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
        service.detachOrder(10L, 27394L);
        assertEquals(80_000L, invoice.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
        assertEquals(0L, invoice.getPaidKopecks());
        assertEquals(4, positions.size());
        verifyNoInteractions(publicationApprovalService, messageSender);

        // Approval/publication can finish later, after the remaining four positions have already been invoiced.
        lateOrder.setStatus(status("Опубликовано"));
        invoice.getAccount().setEnabled(true);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(invoice.getAccount()); link.setCompany(lateOrder.getCompany()); link.setEnabled(true);
        when(orderRepository.findCompanyIdByOrderId(27390L)).thenReturn(Optional.of(20L));
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L,20L)).thenReturn(Optional.of(link));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(27390L)).thenAnswer(ignored ->
                positions.stream().filter(p -> p.getOrder().getId().equals(27390L)).findFirst());
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(27390L)).thenReturn(Optional.empty());
        when(invoiceOrderRepository.save(any(CommonInvoiceOrder.class))).thenAnswer(call -> {
            CommonInvoiceOrder position = call.getArgument(0);
            if (!positions.contains(position)) positions.add(position);
            return position;
        });
        if (previousInvoiceFrozen) {
            invoice.setStatus(CommonInvoiceStatus.INVOICED);
            invoice.setPaymentRouteType("MANUAL_MOBILE_BANK"); invoice.setPaymentRouteSelectedAt(LocalDateTime.now());
            when(invoiceRepository.findCurrentForAccount(any(),any(),any())).thenReturn(List.of());
            when(invoiceRepository.save(any(CommonInvoice.class))).thenAnswer(call -> {
                CommonInvoice saved = call.getArgument(0); if (saved.getId()==null) saved.setId(11L); return saved;
            });
            when(invoiceOrderRepository.findByInvoiceIdWithOrders(11L)).thenAnswer(ignored ->
                    positions.stream().filter(p -> p.getInvoice().getId().equals(11L)).toList());
        } else {
            when(invoiceRepository.findCurrentForAccount(any(),any(),any())).thenReturn(List.of(invoice));
            when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenAnswer(ignored ->
                    positions.stream().map(p -> binding(p.getOrder().getId(),10L,1L)).toList());
        }
        assertTrue(service.completePublishedOrderIntoCommonInvoice(lateOrder));
        CommonInvoiceOrder reattached = positions.stream().filter(p -> p.getOrder()==lateOrder).findFirst().orElseThrow();
        assertEquals(previousInvoiceFrozen ? 11L : 10L, reattached.getInvoice().getId());
        assertEquals(previousInvoiceFrozen ? 80_000L : 100_000L, invoice.getAmountKopecks());
        assertEquals(previousInvoiceFrozen ? 20_000L : 100_000L, reattached.getInvoice().getAmountKopecks());
        assertEquals(0L, invoice.getPaidKopecks());
        verifyNoInteractions(messageSender);
    }

    @Test
    void detachingFromCommonInvoiceDoesNotReturnPublishedOrderToItsOriginalWorkStatus() {
        CommonInvoiceMembershipWorkflow membership =
                (CommonInvoiceMembershipWorkflow) ReflectionTestUtils.getField(service, "invoiceMembershipWorkflow");
        assertNotNull(membership);

        Order published = order(101L);
        published.setStatus(status("Опубликовано"));
        membership.restoreDetachedOrderStatus(published, "Новый");
        assertEquals("Опубликовано", published.getStatus().getTitle());
        verify(orderRepository, never()).save(published);

        Order unfinished = order(102L);
        unfinished.setStatus(status("На проверке"));
        when(orderStatusService.getOrderStatusByTitle("Новый")).thenReturn(status("Новый"));
        membership.restoreDetachedOrderStatus(unfinished, "Новый");
        assertEquals("Новый", unfinished.getStatus().getTitle());
        verify(orderRepository).save(unfinished);
    }

    @Test
    void returnOrderPutsExcludedOrderBackIntoTheSameCollectingInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order member = order(100L);
        Order excluded = order(101L);
        excluded.setStatus(status("Опубликовано"));
        List<CommonInvoiceOrder> positions = new ArrayList<>(List.of(item(invoice, member)));
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account); link.setCompany(excluded.getCompany()); link.setEnabled(true);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(orderRepository.findCommonBillingBackfillOrderIds(20L, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES))
                .thenReturn(List.of(101L));
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenAnswer(ignored ->
                positions.stream().map(p -> binding(p.getOrder().getId(), 10L, 1L)).toList());
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenAnswer(ignored -> List.copyOf(positions));
        when(invoiceOrderRepository.save(any(CommonInvoiceOrder.class))).thenAnswer(call -> {
            CommonInvoiceOrder position = call.getArgument(0);
            if (!positions.contains(position)) positions.add(position);
            return position;
        });
        when(orderAggregateMutationLockService.lock(100L)).thenReturn(member);
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(excluded);
        when(orderStatusService.getOrderStatusByTitle(anyString())).thenAnswer(call -> status(call.getArgument(0)));
        when(badReviewTaskService.getPayableSum(any())).thenReturn(BigDecimal.valueOf(1000));

        CommonInvoiceDetailsResponse response = service.returnOrder(10L, 101L);

        CommonInvoiceOrder returned = positions.stream().filter(p -> p.getOrder() == excluded).findFirst().orElseThrow();
        assertEquals(10L, returned.getInvoice().getId());
        assertEquals("Опубликовано", returned.getOriginalOrderStatusTitle());
        assertTrue(returned.isReady());
        assertEquals(100_000L, returned.getAmountKopecks());
        assertEquals(2, positions.size());
        assertEquals(200_000L, invoice.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertEquals(10L, response.summary().id());
        assertTrue(response.orders().stream().anyMatch(position -> position.orderId().equals(101L)));
        verify(publicationBlockerService).reconcileInvoice(10L);
        verifyNoInteractions(messageSender);
    }

    @Test
    void returnOrderRefusesOrderOfCompanyOutsideTheInvoiceLink() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        CommonBillingAccount foreignAccount = account();
        foreignAccount.setId(2L);
        CommonBillingAccountCompany foreignLink = new CommonBillingAccountCompany();
        foreignLink.setAccount(foreignAccount); foreignLink.setCompany(company(30L, manager(700L))); foreignLink.setEnabled(true);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice));
        when(orderRepository.findCompanyIdByOrderId(301L)).thenReturn(Optional.of(30L));
        when(accountCompanyRepository.findEnabledLinksForCompany(30L)).thenReturn(List.of(foreignLink));

        ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.returnOrder(10L, 301L));

        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertTrue(refusal.getReason().startsWith("Заказ не возвращён, счёт не изменён."));
        assertTrue(refusal.getReason().contains("не входит в связь общего счёта"));
        assertTrue(refusal.getReason().contains("Что делать"));
        verify(orderAggregateMutationLockService, never()).lock(any());
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void returnOrderRefusesInvoiceWhoseCompositionIsAlreadyFixed(boolean sent) {
        CommonInvoice invoice = invoice(account());
        if (sent) {
            invoice.setStatus(CommonInvoiceStatus.INVOICED);
            invoice.setSentAt(LocalDateTime.now());
        } else {
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
            invoice.setPaymentRouteSelectedAt(LocalDateTime.now());
        }
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.returnOrder(10L, 101L));
        var window = service.returnableOrders(10L);

        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertTrue(refusal.getReason().contains(sent ? "уже отправлен клиенту" : "уже выбран получатель оплаты"));
        assertTrue(refusal.getReason().contains("Что делать"));
        assertFalse(window.canReturn());
        assertTrue(window.orders().isEmpty());
        assertEquals("Заказ не возвращён, счёт не изменён. " + window.blockReason(), refusal.getReason());
        verify(orderRepository, never()).findCompanyIdByOrderId(any());
        verify(orderRepository, never()).findCommonBillingBackfillOrderIds(any(), any());
        verify(orderAggregateMutationLockService, never()).lock(any());
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
    }

    @Test
    void returnOrderRefusesOrderWhoseStatusIsOutsideTheBackfillList() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order paid = order(101L);
        paid.setStatus(status("Оплачено"));
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account); link.setCompany(paid.getCompany()); link.setEnabled(true);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice));
        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(orderRepository.findCommonBillingBackfillOrderIds(20L, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES))
                .thenReturn(List.of());
        when(orderRepository.findById(101L)).thenReturn(Optional.of(paid));

        ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.returnOrder(10L, 101L));

        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertTrue(refusal.getReason().startsWith("Заказ не возвращён, счёт не изменён."));
        assertTrue(refusal.getReason().contains("«Оплачено»"));
        assertTrue(refusal.getReason().contains("Что делать"));
        assertFalse(CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES.contains("Оплачено"));
        verify(orderAggregateMutationLockService, never()).lock(any());
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
    }

    @Test
    void returnOrderRefusesOrderThatAlreadyBelongsToACommonInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order member = order(101L);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account); link.setCompany(member.getCompany()); link.setEnabled(true);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice));
        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(101L)).thenReturn(Optional.of(item(invoice, member)));

        ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.returnOrder(10L, 101L));

        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertTrue(refusal.getReason().startsWith("Заказ не возвращён, счёт не изменён."));
        assertTrue(refusal.getReason().contains("уже входит в этот общий счёт"));
        assertTrue(refusal.getReason().contains("Что делать"));
        verify(orderRepository, never()).findCommonBillingBackfillOrderIds(any(), any());
        verify(orderAggregateMutationLockService, never()).lock(any());
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
    }

    @Test
    void returnOrderRefusesWhenTheAttachPathWouldUseAnotherInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        invoice.setAmountKopecks(100_000L);
        Order excluded = order(101L);
        excluded.setStatus(status("Опубликовано"));
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account); link.setCompany(excluded.getCompany()); link.setEnabled(true);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        // The invoice stops being the payer's open invoice between the window's check and the locks.
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice)).thenReturn(List.of());
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(orderRepository.findCommonBillingBackfillOrderIds(20L, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES))
                .thenReturn(List.of(101L));
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(excluded);
        when(badReviewTaskService.getPayableSum(excluded)).thenReturn(BigDecimal.valueOf(1000));
        when(invoiceRepository.save(any(CommonInvoice.class))).thenAnswer(call -> {
            CommonInvoice saved = call.getArgument(0);
            if (saved.getId() == null) saved.setId(11L);
            return saved;
        });
        when(invoiceOrderRepository.save(any(CommonInvoiceOrder.class))).thenAnswer(call -> call.getArgument(0));

        ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.returnOrder(10L, 101L));

        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertTrue(refusal.getReason().startsWith("Заказ не возвращён, счёт не изменён."));
        assertTrue(refusal.getReason().contains("другой общий счёт №11"));
        assertTrue(refusal.getReason().contains("Что делать"));
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
        assertEquals(100_000L, invoice.getAmountKopecks());
    }

    @Test
    void returnableOrdersOffersOnlyUnattachedOrdersOfEnabledCompaniesOfTheInvoiceLink() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order excluded = order(101L);
        excluded.setStatus(status("На проверке"));
        CommonBillingAccountCompany enabled = new CommonBillingAccountCompany();
        enabled.setAccount(account); enabled.setCompany(excluded.getCompany()); enabled.setEnabled(true);
        CommonBillingAccountCompany removed = new CommonBillingAccountCompany();
        removed.setAccount(account); removed.setCompany(company(21L, manager(700L))); removed.setEnabled(false);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(1L)).thenReturn(List.of(enabled, removed));
        when(orderRepository.findCommonBillingBackfillOrderIds(20L, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES))
                .thenReturn(List.of(101L));
        when(orderRepository.findAllById(List.of(101L))).thenReturn(List.of(excluded));
        when(badReviewTaskService.getPayableSum(excluded)).thenReturn(BigDecimal.valueOf(1500));

        var window = service.returnableOrders(10L);

        assertEquals(10L, window.invoiceId());
        assertTrue(window.canReturn());
        assertNull(window.blockReason());
        assertEquals(1, window.orders().size());
        var row = window.orders().getFirst();
        assertEquals(101L, row.orderId());
        assertEquals(20L, row.companyId());
        assertEquals("Компания", row.companyTitle());
        assertEquals("Заказ №101", row.orderTitle());
        assertEquals("На проверке", row.status());
        assertEquals(150_000L, row.amountKopecks());
        verify(orderRepository, never()).findCommonBillingBackfillOrderIds(eq(21L), any());
        verify(orderAggregateMutationLockService, never()).lock(any());
    }

    @Test
    void returnOrderRefusesOrderOfAnotherManagerInsteadOfHidingTheInvoiceFromItsManager() {
        Manager ownManager = manager(700L);
        authenticateManager(ownManager);
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order member = order(100L);
        member.setManager(ownManager);
        Order foreign = order(101L);
        foreign.setStatus(status("Опубликовано"));
        foreign.setManager(manager(701L));
        List<CommonInvoiceOrder> positions = new ArrayList<>(List.of(item(invoice, member)));
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account); link.setCompany(foreign.getCompany()); link.setEnabled(true);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(orderRepository.findCommonBillingBackfillOrderIds(20L, CommonBillingCompanyReconciliationWorkflow.BACKFILL_STATUSES))
                .thenReturn(List.of(101L));
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenAnswer(ignored ->
                positions.stream().map(p -> binding(p.getOrder().getId(), 10L, 1L)).toList());
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenAnswer(ignored -> List.copyOf(positions));
        when(invoiceOrderRepository.save(any(CommonInvoiceOrder.class))).thenAnswer(call -> {
            CommonInvoiceOrder position = call.getArgument(0);
            if (!positions.contains(position)) positions.add(position);
            return position;
        });
        when(orderAggregateMutationLockService.lock(100L)).thenReturn(member);
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(foreign);
        when(badReviewTaskService.getPayableSum(foreign)).thenReturn(BigDecimal.valueOf(1000));
        when(orderStatusService.getOrderStatusByTitle("Ожидает общего счета")).thenReturn(status("Ожидает общего счета"));

        ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.returnOrder(10L, 101L));

        // The invoice would stop being visible to this manager; the transaction rolls back instead.
        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertTrue(refusal.getReason().startsWith("Заказ не возвращён, счёт не изменён."));
        assertTrue(refusal.getReason().contains("ведёт другой менеджер"));
        assertTrue(refusal.getReason().contains("Что делать"));
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
    }

    @Test
    void publicInvoiceIsPayableWhileInvoiceIsCollecting() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        var response = service.publicInvoice("token");

        assertTrue(response.payable());
        assertEquals(CommonInvoiceStatus.COLLECTING.name(), response.status());
        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK, response.paymentRouteType());
        assertNotNull(invoice.getPaymentRouteSelectedAt());
    }

    @Test
    void publicInvoiceFreezesManagerTextRouteAndReusesItAfterSettingsChange() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder item = item(invoice, order(101L));
        PaymentRouteSelection managerText = new PaymentRouteSelection(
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
                "Оплатите единый счет по реквизитам менеджера."
        );

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(invoiceRouteSelector.selectCommonInvoiceRoute(any(), eq(100_000L))).thenReturn(managerText);

        var first = service.publicInvoice("token");
        var second = service.publicInvoice("token");

        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT, first.paymentRouteType());
        assertEquals("Оплатите единый счет по реквизитам менеджера.", first.paymentInstructionText());
        assertEquals(first.paymentRouteType(), second.paymentRouteType());
        verify(invoiceRouteSelector, times(1)).selectCommonInvoiceRoute(any(), eq(100_000L));
    }

    @Test
    void managerTextCommonInvoiceSendRetainsCustomInstructionWithoutCopyButton() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT);
        invoice.setPaymentRouteInstructionText("Оплатите единый счет по реквизитам менеджера.");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(1));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.sent("Telegram", "fixture-provider-message"));

        service.sendInvoice(10L, true);
        drainMessages();

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(messageSender).deliverWithOperationId(any(), any(), any(), text.capture(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        assertTrue(text.getValue().contains("Оплатите единый счет по реквизитам менеджера."));
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNotNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void newContractorCommonRouteKeepsLegacyPiiBlankAndRendersEncryptedSnapshot() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setShadowRouteContractorEligible(true);
        CommonInvoiceOrder item = item(invoice, order(101L));

        ContractorPaymentAllocation allocation = new ContractorPaymentAllocation();
        allocation.setId(499L);
        allocation.setRecipientType(ContractorRecipientType.SPECIALIST);
        allocation.setRecipientNameSnapshot("Получатель snapshot");
        allocation.setPaymentPhoneSnapshot("+79990000499");
        allocation.setBankNameSnapshot("Snapshot банк");
        allocation.setPaymentCommentSnapshot("Snapshot комментарий");

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForCommonInvoice(
                eq(invoice), any(), any(), eq(100_000L)
        )).thenReturn(allocation);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.of(requisites(
                        499L,
                        "Получатель snapshot",
                        "+79990000499",
                        "Snapshot банк",
                        "Snapshot комментарий"
                )));

        var response = service.publicInvoice("token");

        assertEquals(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE,
                invoice.getPaymentRouteManualSource());
        assertNull(invoice.getPaymentRouteManualPhone());
        assertNull(invoice.getPaymentRouteManualRecipient());
        assertNull(invoice.getPaymentRouteManualComment());
        assertNull(invoice.getPaymentRouteInstructionText());
        assertEquals("+79990000499", response.manualPhone());
        assertEquals("Получатель snapshot", response.manualRecipientName());
        assertEquals("Snapshot банк", response.manualBankName());
        assertEquals("Snapshot комментарий", response.manualComment());
    }

    @Test
    void liveCommonRouteUsesExplicitOwnerAllocationWhenContractorIsIneligible() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setShadowRouteContractorEligible(false);
        CommonInvoiceOrder item = item(invoice, order(101L));

        ContractorPaymentAllocation allocation = new ContractorPaymentAllocation();
        allocation.setId(501L);
        allocation.setRecipientType(ContractorRecipientType.OWNER);
        PaymentRouteSelection ownerRoute = new PaymentRouteSelection(
                TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK,
                1L,
                TbankPaymentProfile.PRIMARY_CODE,
                "Основной магазин",
                "",
                null,
                null,
                null,
                "",
                "",
                "",
                "",
                "",
                ""
        );

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForCommonInvoice(
                eq(invoice), any(), any(), eq(100_000L)
        )).thenReturn(allocation);
        when(invoiceRouteSelector.selectCommonInvoiceOwnerAutomaticRoute(any(), eq(100_000L)))
                .thenReturn(ownerRoute);

        var response = service.publicInvoice("token");

        assertEquals(501L, invoice.getContractorAllocationId());
        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK, response.paymentRouteType());
        verify(contractorPaymentLiveRoutingService).reserveForCommonInvoice(
                eq(invoice), any(), any(), eq(100_000L));
        verify(invoiceRouteSelector).selectCommonInvoiceOwnerAutomaticRoute(any(), eq(100_000L));
        verify(invoiceRouteSelector, never()).selectCommonInvoiceRoute(any(), anyLong());
    }

    @Test
    void employeeRequisitesCommonInvoiceGoesToTheOwnerWhenNoEmployeeCanAcceptInsteadOfRefusing() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setInvoicePaymentMode(InvoicePaymentMode.EMPLOYEE_REQUISITES);
        CommonInvoiceOrder item = item(invoice, order(101L));
        ContractorPaymentAllocation owner = new ContractorPaymentAllocation();
        owner.setId(503L);
        owner.setRecipientType(ContractorRecipientType.OWNER);
        PaymentRouteSelection ownerRoute = new PaymentRouteSelection(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK,
                1L, TbankPaymentProfile.PRIMARY_CODE, "Основной магазин", "", null, null, null, "", "", "", "", "", "");
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveContractorElseOwnerForCommonInvoice(
                eq(invoice), any(), any(), eq(100_000L), org.mockito.ArgumentMatchers.isNull())).thenReturn(owner);
        when(invoiceRouteSelector.selectCommonInvoiceOwnerAutomaticRoute(any(), eq(100_000L))).thenReturn(ownerRoute);

        var response = service.publicInvoice("token");

        assertEquals(503L, invoice.getContractorAllocationId());
        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK, response.paymentRouteType());
        // The invoice returns to the ordinary choice, so the explicit mode does not replace this owner's route.
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, invoice.getInvoicePaymentMode());
        verify(contractorPaymentLiveRoutingService, never()).reserveContractorForCommonInvoice(any(), any(), any(), anyLong());
        verify(invoiceRouteSelector).selectCommonInvoiceOwnerAutomaticRoute(any(), eq(100_000L));
    }

    @Test
    void newCommonInvoiceDoesNotInheritAnEarlierEmployeeCardNumberChoice() {
        CommonBillingAccount account = account();
        account.setInvoicePaymentMode(InvoicePaymentMode.EMPLOYEE_REQUISITES);
        when(invoiceRepository.save(any(CommonInvoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CommonInvoice invoice = ReflectionTestUtils.invokeMethod(service, "createInvoice", account);

        assertNotNull(invoice);
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, invoice.getInvoicePaymentMode());
        account.setInvoicePaymentMode(InvoicePaymentMode.OWNER_TBANK);
        CommonInvoice bank = ReflectionTestUtils.invokeMethod(service, "createInvoice", account);
        assertEquals(InvoicePaymentMode.OWNER_TBANK, bank.getInvoicePaymentMode());
    }

    @Test
    void liveCommonOwnerAcquiringFailureCreatesReminder() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder item = item(invoice, order(101L));

        ContractorPaymentAllocation allocation = new ContractorPaymentAllocation();
        allocation.setId(502L);
        allocation.setRecipientType(ContractorRecipientType.OWNER);

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForCommonInvoice(
                eq(invoice), any(), any(), eq(100_000L)
        )).thenReturn(allocation);
        when(invoiceRouteSelector.selectCommonInvoiceOwnerAutomaticRoute(any(), eq(100_000L)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "T-Bank недоступен"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.publicInvoice("token")
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(paymentIssueReminderService).notifyOrderIssue(
                eq(101L),
                eq(PaymentIssueReminderService.SOURCE_PAYMENT_FAIL_CLOSED),
                eq(10L),
                anyString(),
                anyString()
        );
    }

    @Test
    void configuredButBlockedLiveCommonRouteFailsClosedWithoutLegacyFallback() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(false);
        when(contractorPaymentLiveRoutingService.configuredButBlockedForNewRoutes()).thenReturn(true);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.publicInvoice("token")
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(invoiceRouteSelector, never()).selectCommonInvoiceRoute(any(), anyLong());
        verify(invoiceRouteSelector, never()).selectCommonInvoiceOwnerAcquiringRoute(any(), anyLong());
        verify(invoiceRouteSelector, never()).selectCommonInvoiceOwnerAutomaticRoute(any(), anyLong());
        verify(paymentIssueReminderService).notifyOrderIssue(
                eq(101L),
                eq(PaymentIssueReminderService.SOURCE_PAYMENT_FAIL_CLOSED),
                eq(10L),
                anyString(),
                anyString()
        );
    }

    @Test
    void missingLiveCommonAllocationFailsClosedAndCreatesReminder() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForCommonInvoice(
                eq(invoice), any(), any(), eq(100_000L)
        )).thenReturn(null);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.publicInvoice("token")
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(invoiceRouteSelector, never()).selectCommonInvoiceRoute(any(), anyLong());
        verify(invoiceRouteSelector, never()).selectCommonInvoiceOwnerAcquiringRoute(any(), anyLong());
        verify(invoiceRouteSelector, never()).selectCommonInvoiceOwnerAutomaticRoute(any(), anyLong());
        verify(paymentIssueReminderService).notifyOrderIssue(
                eq(101L),
                eq(PaymentIssueReminderService.SOURCE_PAYMENT_FAIL_CLOSED),
                eq(10L),
                anyString(),
                anyString()
        );
    }

    @Test
    void contractorCommonInvoiceSendUsesFrozenSnapshotInTextAndTelegramCopyButton() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(4_990L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualType(ManualPaymentType.MOBILE_BANK);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(1));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 4_990L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.of(requisites(
                        4_990L,
                        "Получатель snapshot",
                        "2202208238396676",
                        "Snapshot банк",
                        "Snapshot комментарий"
                )));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.sent("Telegram", "fixture-provider-message"));

        service.sendInvoice(10L, true);
        drainMessages();

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<TelegramTransferCopyButton> button =
                ArgumentCaptor.forClass(TelegramTransferCopyButton.class);
        verify(messageSender).deliverWithOperationId(any(), any(), any(), text.capture(), button.capture(), org.mockito.ArgumentMatchers.anyString());
        assertTrue(text.getValue().contains("Оплата по мобильному банку: 2202208238396676"));
        assertTrue(text.getValue().contains("Получатель: Получатель snapshot"));
        assertTrue(text.getValue().contains("После оплаты отправьте чек в этот чат."));
        assertFalse(text.getValue().contains("Страница общего счета:"));
        assertEquals("Скопировать номер карты", button.getValue().text());
        assertEquals("2202208238396676", button.getValue().copyText());
    }

    @Test
    void contractorCommonInvoiceSendFailsClosedWhenFrozenRequisitesCannotBeResolved() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(4_991L);
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualType(ManualPaymentType.MOBILE_BANK);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(1));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 4_991L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.empty());
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.sendInvoice(10L, true)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("сообщение не отправлено"));
        verifyNoInteractions(messageSender);
    }

    @Test
    void disabledLiveMasterKeepsAlreadyPublishedContractorRouteUnchanged() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(500L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualPhone("+79990001122");
        invoice.setPaymentRouteManualRecipient("Старый получатель");
        invoice.setPaymentRouteManualBankName("Старый банк");
        invoice.setPaymentRouteManualComment("Старый комментарий");
        CommonInvoiceOrder item = item(invoice, order(101L));
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 500L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.of(requisites(
                        500L,
                        "Получатель из snapshot",
                        "+79990009900",
                        "Snapshot банк",
                        "Snapshot комментарий"
                )));

        var response = service.publicInvoice("token");

        assertEquals("MANUAL_MOBILE_BANK", response.paymentRouteType());
        assertEquals("+79990009900", response.manualPhone());
        assertEquals("Получатель из snapshot", response.manualRecipientName());
        assertEquals("Snapshot банк", response.manualBankName());
        assertEquals(500L, invoice.getContractorAllocationId());
        verify(contractorPaymentLiveRoutingService, never()).enabledForNewRoutes();
        verify(contractorPaymentLiveRoutingService, never()).reserveForCommonInvoice(any(), any(), any(), anyLong());
    }

    @Test
    void publicInvoiceRedactsTerminalContractorRequisitesButKeepsEncryptedSourceState() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(506L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualPhone("+79990001122");
        invoice.setPaymentRouteManualRecipient("Закрытый получатель");
        invoice.setPaymentRouteManualBankName("Закрытый банк");
        invoice.setPaymentRouteManualComment("Закрытый комментарий");
        CommonInvoiceOrder item = item(invoice, order(101L));
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 506L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.empty());

        var response = service.publicInvoice("token");

        assertTrue(response.payable());
        assertEquals("", response.manualPhone());
        assertEquals("", response.manualRecipientName());
        assertEquals("", response.manualBankName());
        assertEquals("", response.manualComment());
        assertFalse(response.clientReportable());
        assertEquals("Закрытый получатель", invoice.getPaymentRouteManualRecipient());
    }

    @Test
    void publicInvoiceRedactsContractorRequisitesWhenFrozenAmountNoLongerMatches() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(507L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        invoice.setPaymentRouteAmountKopecks(120_000L);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualPhone("+79990001123");
        invoice.setPaymentRouteManualRecipient("Получатель старой суммы");
        CommonInvoiceOrder item = item(invoice, order(101L));
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 507L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.empty());

        var response = service.publicInvoice("token");

        assertTrue(response.payable());
        assertEquals("", response.manualPhone());
        assertEquals("", response.manualRecipientName());
        verify(contractorPaymentLiveRoutingService).activeCommonInvoiceRequisites(invoice, 100_000L);
    }

    @Test
    void publicInvoiceKeepsFrozenContractorRequisitesAfterLegitimatePartialPayment() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.PARTIALLY_PAID);
        invoice.setContractorAllocationId(508L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualPhone("+79990001124");
        invoice.setPaymentRouteManualRecipient("Получатель остатка");
        invoice.setPaymentRouteManualBankName("Банк остатка");
        CommonInvoiceOrder paidItem = item(invoice, order(101L));
        paidItem.setAmountKopecks(50_000L);
        paidItem.setPaid(true);
        CommonInvoiceOrder openItem = item(invoice, order(102L));
        openItem.setAmountKopecks(50_000L);
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L))
                .thenReturn(List.of(paidItem, openItem));
        when(badReviewTaskService.getPayableSum(openItem.getOrder())).thenReturn(BigDecimal.valueOf(500));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 508L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 50_000L))
                .thenReturn(Optional.of(requisites(
                        508L,
                        "Получатель остатка snapshot",
                        "+79990001125",
                        "Банк остатка snapshot",
                        ""
                )));

        var response = service.publicInvoice("token");

        assertTrue(response.payable());
        assertEquals(50_000L, response.remainingKopecks());
        assertEquals("+79990001125", response.manualPhone());
        assertEquals("Получатель остатка snapshot", response.manualRecipientName());
        assertEquals("Банк остатка snapshot", response.manualBankName());
        assertFalse(response.clientReportable());
    }

    @Test
    void publicReportedPaidDelegatesTokenOnlyEvidenceAndReturnsReportedTimestamp() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(505L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualPhone("+79990001122");
        invoice.setPaymentRouteManualRecipient("Получатель");
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(1));
        CommonInvoiceOrder item = item(invoice, order(101L));
        LocalDateTime reportedAt = LocalDateTime.now();

        doAnswer(invocation -> {
            invoice.setClientReportedAt(reportedAt);
            return reportedAt;
        }).when(contractorPaymentLiveRoutingService).recordCommonClientReported("token");
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 505L))
                .thenReturn(FrozenCommonRouteAction.KEEP);
        when(contractorPaymentLiveRoutingService.activeCommonInvoiceRequisites(invoice, 100_000L))
                .thenReturn(Optional.of(requisites(
                        505L,
                        "Получатель",
                        "+79990001122",
                        "",
                        ""
                )));

        var response = service.reportPublicCommonPayment("token");

        verify(contractorPaymentLiveRoutingService).recordCommonClientReported("token");
        assertEquals(reportedAt, response.clientReportedAt());
        assertFalse(response.clientReportable());
        assertEquals(0L, response.paidKopecks());
    }

    @Test
    void terminalPublicReportFailsBeforeAnyPublicRequisitesAreRendered() {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Маршрут уже закрыт"))
                .when(contractorPaymentLiveRoutingService)
                .recordCommonClientReported("terminal-token");

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.reportPublicCommonPayment("terminal-token")
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(invoiceRepository, never()).findByTokenWithAccount("terminal-token");
        verify(invoiceRepository, never()).findByTokenWithAccountForUpdate("terminal-token");
    }

    @Test
    void returnedCommonRouteBlocksAutomaticReissueWithoutAttemptBoundEvidence() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(501L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setPaymentRouteManualPhone("+70000000000");
        invoice.setPaymentRouteManualRecipient("Предыдущий получатель");
        CommonInvoiceOrder item = item(invoice, order(101L));
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 501L))
                .thenReturn(FrozenCommonRouteAction.BLOCK_RECONCILIATION);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.publicInvoice("token")
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("автоматическая повторная выдача"));
        assertEquals(501L, invoice.getContractorAllocationId());
        assertEquals("+70000000000", invoice.getPaymentRouteManualPhone());
        assertEquals("Предыдущий получатель", invoice.getPaymentRouteManualRecipient());
        verify(contractorPaymentLiveRoutingService, never()).enabledForNewRoutes();
        verify(contractorPaymentLiveRoutingService, never())
                .reserveForCommonInvoice(any(), any(), any(), anyLong());
    }

    @Test
    void unresolvedReturnAmountBlocksCommonRouteReissue() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setContractorAllocationId(503L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        CommonInvoiceOrder item = item(invoice, order(101L));
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(contractorPaymentLiveRoutingService.frozenCommonRouteAction(10L, 503L))
                .thenReturn(FrozenCommonRouteAction.BLOCK_RECONCILIATION);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.publicInvoice("token")
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("требует сверки"));
        verify(contractorPaymentLiveRoutingService, never()).enabledForNewRoutes();
    }

    @Test
    void frozenCommonPaymentRouteRejectsCompositionChanges() {
        CommonInvoice invoice = invoice(account());
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "attachOrderWithoutInvoiceRefresh",
                        invoice,
                        order(101L)
                )
        );

        assertTrue(error.getReason().contains("Состав общего счета уже зафиксирован"));
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
    }

    @Test
    void publicInvoiceLocksOrdersInCanonicalOrderBeforeInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceToken("token")).thenReturn(List.of(102L, 101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L))
                .thenReturn(List.of(item, item(invoice, order(102L))));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        service.publicInvoice("token");

        verify(invoiceRepository).findByTokenWithAccountForUpdate("token");

        var lockOrder = inOrder(
                invoiceOrderRepository,
                orderAggregateMutationLockService,
                accountRepository,
                invoiceRepository
        );
        lockOrder.verify(invoiceOrderRepository).findOrderIdsByInvoiceToken("token");
        lockOrder.verify(orderAggregateMutationLockService).lock(101L);
        lockOrder.verify(orderAggregateMutationLockService).lock(102L);
        lockOrder.verify(accountRepository).findByIdWithRelationsForUpdate(1L);
        lockOrder.verify(invoiceRepository).findByTokenWithAccountForUpdate("token");
    }

    @Test
    void deleteInvoiceDetachesMembershipBeforeDelegatingStandaloneOrderDeletion() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        CommonInvoiceOrder first = item(invoice, order(101L));
        CommonInvoiceOrder second = item(invoice, order(102L));
        List<CommonInvoiceOrder> items = List.of(first, second);
        java.security.Principal principal = () -> "admin";

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(102L, 101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(items);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(invoiceOrderRepository.deleteByInvoiceId(10L)).thenReturn(2);
        when(orderDeletionService.deleteOrder(any(), eq(principal))).thenReturn(true);

        service.deleteInvoiceWithOrders(10L, principal);

        var deleteOrder = inOrder(invoiceOrderRepository, orderDeletionService);
        deleteOrder.verify(invoiceOrderRepository).deleteByInvoiceId(10L);
        deleteOrder.verify(orderDeletionService).deleteOrder(101L, principal);
        deleteOrder.verify(orderDeletionService).deleteOrder(102L, principal);
        verify(invoiceRepository).deleteById(10L);
    }

    @Test
    void deleteUnsentSuccessorRestoresPredecessorMembershipWithoutDeletingOrder() {
        CommonBillingAccount account = account();
        CommonInvoice predecessor = invoice(account);
        predecessor.setStatus(CommonInvoiceStatus.UNPAID);
        CommonInvoice successor = invoice(account);
        successor.setId(11L);
        successor.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        successor.setSupersedesInvoice(predecessor);
        successor.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder predecessorItem = item(predecessor, order);
        predecessorItem.setActiveMembership(false);
        CommonInvoiceOrder successorItem = item(successor, order);
        successorItem.setActiveMembership(true);

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(11L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(11L)).thenReturn(List.of(successorItem));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(predecessorItem));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccount(11L)).thenReturn(Optional.of(successor));
        when(invoiceRepository.findByIdWithAccountForUpdate(11L)).thenReturn(Optional.of(successor));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(predecessor));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(predecessor));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(11L)).thenReturn(List.of(successorItem));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(predecessorItem));
        when(invoiceOrderRepository.deleteByInvoiceId(11L)).thenReturn(1);

        service.deleteInvoiceWithOrders(11L, () -> "admin");

        assertTrue(predecessorItem.isActiveMembership());
        verify(invoiceRepository).deleteById(11L);
        verify(orderDeletionService, never()).deleteOrder(any(), any());
        verify(entityManager).flush();
    }

    @Test
    void deleteInvoiceFailsClosedForRawInProgressOperationMarkers() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        for (String marker : List.of("message_send_in_progress", "payment_init_in_progress")) {
            invoice.setLastError(marker);
            ResponseStatusException error = assertThrows(
                    ResponseStatusException.class,
                    () -> service.deleteInvoiceWithOrders(10L, () -> "admin")
            );
            assertEquals(409, error.getStatusCode().value());
        }

        verify(invoiceOrderRepository, never()).deleteByInvoiceId(any());
        verify(orderDeletionService, never()).deleteOrder(any(), any());
        verify(invoiceRepository, never()).deleteById(any());
    }

    @Test
    void detachOrderForDeletionUsesCanonicalLocksAndDisablesEmptyInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order createdOrder = order(101L);
        createdOrder.setStatus(status("Новый"));
        CommonInvoiceOrder item = item(invoice, createdOrder);
        item.setReady(false);
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(createdOrder);
        when(nextOrderRequests.lockCreatedOrigin(101L)).thenReturn(true);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(101L)).thenReturn(Optional.of(item));
        when(paymentRefRepository.existsByInvoice_IdAndStatusIn(eq(10L), any())).thenReturn(false);
        when(invoiceOrderRepository.deleteByOrderId(101L)).thenReturn(1);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());

        assertTrue(service.detachOrderForDeletion(101L));

        assertEquals(CommonInvoiceStatus.DISABLED, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("empty:"));
        var lockOrder = inOrder(
                orderAggregateMutationLockService,
                nextOrderRequests,
                invoiceOrderRepository,
                invoiceRepository,
                accountRepository,
                paymentRefRepository
        );
        lockOrder.verify(orderAggregateMutationLockService).lock(101L);
        lockOrder.verify(nextOrderRequests).lockCreatedOrigin(101L);
        lockOrder.verify(invoiceOrderRepository).findByOrderIdWithInvoice(101L);
        lockOrder.verify(invoiceRepository).findByIdWithAccount(10L);
        lockOrder.verify(accountRepository).findByIdWithRelationsForUpdate(1L);
        lockOrder.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        lockOrder.verify(invoiceOrderRepository).findMembershipByOrderIdForRead(101L);
        lockOrder.verify(paymentRefRepository).existsByInvoice_IdAndStatusIn(eq(10L), any());
        lockOrder.verify(invoiceOrderRepository).deleteByOrderId(101L);
    }

    @Test
    void paperCorrectionDetachesANextOrderSentForTextApprovalAndDisablesTheEmptyInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order createdOrder = order(101L);
        createdOrder.setStatus(status("На проверке"));
        CommonInvoiceOrder item = item(invoice, createdOrder);
        item.setReady(false);
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(createdOrder);
        when(nextOrderRequests.lockCreatedOrigin(101L)).thenReturn(true);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(101L)).thenReturn(Optional.of(item));
        when(paymentRefRepository.existsByInvoice_IdAndStatusIn(eq(10L), any())).thenReturn(false);
        when(invoiceOrderRepository.deleteByOrderId(101L)).thenReturn(1);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());

        assertTrue(service.detachOrderForDeletion(101L, true));

        assertEquals(CommonInvoiceStatus.DISABLED, invoice.getStatus());
        verify(invoiceOrderRepository).deleteByOrderId(101L);
    }

    @Test
    void ordinaryDeletionDetachStillRefusesANextOrderAlreadySentForTextApproval() {
        Order createdOrder = order(101L);
        createdOrder.setStatus(status("На проверке"));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(createdOrder);
        when(nextOrderRequests.lockCreatedOrigin(101L)).thenReturn(true);

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.detachOrderForDeletion(101L));

        assertEquals(HttpStatus.CONFLICT, refused.getStatusCode());
        verify(invoiceOrderRepository, never()).deleteByOrderId(any());
    }

    @Test
    void paperCorrectionNeverDetachesANextOrderInPublication() {
        Order createdOrder = order(101L);
        createdOrder.setStatus(status("Публикация"));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(createdOrder);
        when(nextOrderRequests.lockCreatedOrigin(101L)).thenReturn(true);

        assertThrows(ResponseStatusException.class, () -> service.detachOrderForDeletion(101L, true));

        verify(invoiceOrderRepository, never()).deleteByOrderId(any());
    }

    @Test
    void managerBoardCardShowsWaitingAndReopensReadyInvoiceWhenAnyOrderIsNotReady() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        order.setAmount(5);
        order.setCounter(4);
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceRepository.findBoardInvoices(any())).thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(10L))).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        List<OrderDTOList> cards = service.managerBoardCards("Все", "", null, null, "desc");

        assertEquals(1, cards.size());
        assertEquals("Ожидает общего счета", cards.get(0).getStatus());
        assertEquals(1, cards.get(0).getAmount());
        assertEquals(0, cards.get(0).getCounter());
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
    }

    @Test
    void managerBoardDoesNotAliasCollectingCommonInvoiceAsNewOrder() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        order.setAmount(5);
        order.setCounter(4);
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceRepository.findBoardInvoices(any())).thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(10L))).thenReturn(List.of(item));

        List<OrderDTOList> cards = service.managerBoardCards("Новый", "", null, null, "desc");

        assertTrue(cards.isEmpty());
    }

    @Test
    void managerBoardShowsCollectingInvoiceWithOverduePublicationBlockerAsAttention() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        CommonInvoiceOrder advanced = item(invoice, order(101L));
        advanced.getOrder().setStatus(status("Публикация"));
        advanced.setReady(false);
        CommonInvoiceOrder blocker = item(invoice, order(102L));
        blocker.getOrder().setStatus(status("На проверке"));
        blocker.setReady(false);
        blocker.setPublicationBlockerSince(LocalDateTime.now().minusHours(49));
        List<CommonInvoiceOrder> items = List.of(advanced, blocker);

        when(invoiceRepository.findBoardInvoices(any())).thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(10L))).thenReturn(items);
        when(publicationBlockerService.hasOverdueBlockers(eq(items), any())).thenReturn(true);

        List<OrderDTOList> cards = service.managerBoardCards("Требует внимания", "", null, null, "desc");

        assertEquals(1, cards.size());
        assertEquals("Требует внимания", cards.getFirst().getStatus());
        assertEquals(CommonInvoiceStatus.COLLECTING.name(), cards.getFirst().getCommonInvoiceStatus());
    }

    @Test
    void managerBoardCardsMergeDuplicateAttachableInvoicesBeforeRendering() {
        CommonBillingAccount account = account();
        CommonInvoice target = invoice(account);
        target.setId(35L);
        target.setStatus(CommonInvoiceStatus.COLLECTING);
        CommonInvoice duplicateA = invoice(account);
        duplicateA.setId(36L);
        duplicateA.setStatus(CommonInvoiceStatus.COLLECTING);
        CommonInvoice duplicateB = invoice(account);
        duplicateB.setId(37L);
        duplicateB.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder targetItem = item(target, order(101L));
        CommonInvoiceOrder movedItemA = item(duplicateA, order(102L));
        CommonInvoiceOrder movedItemB = item(duplicateB, order(103L));
        List<CommonInvoiceOrder> mergedItems = List.of(targetItem, movedItemA, movedItemB);

        when(invoiceRepository.findBoardInvoices(any()))
                .thenReturn(List.of(duplicateB, duplicateA, target))
                .thenReturn(List.of(target));
        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of(duplicateB, duplicateA, target));
        when(invoiceRepository.findByIdWithAccount(35L)).thenReturn(Optional.of(target));
        when(invoiceRepository.findByIdWithAccount(36L)).thenReturn(Optional.of(duplicateA));
        when(invoiceRepository.findByIdWithAccount(37L)).thenReturn(Optional.of(duplicateB));
        when(invoiceRepository.findByIdWithAccountForUpdate(35L)).thenReturn(Optional.of(target));
        when(invoiceRepository.findByIdWithAccountForUpdate(36L)).thenReturn(Optional.of(duplicateA));
        when(invoiceRepository.findByIdWithAccountForUpdate(37L)).thenReturn(Optional.of(duplicateB));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenReturn(List.of(
                binding(101L, 35L, 1L),
                binding(102L, 36L, 1L),
                binding(103L, 37L, 1L)
        ));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(targetItem.getOrder());
        when(orderAggregateMutationLockService.lock(102L)).thenReturn(movedItemA.getOrder());
        when(orderAggregateMutationLockService.lock(103L)).thenReturn(movedItemB.getOrder());
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(36L, 37L)))
                .thenReturn(List.of(movedItemA, movedItemB));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(35L)).thenReturn(mergedItems);
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(35L))).thenReturn(mergedItems);

        List<OrderDTOList> cards = service.managerBoardCards("Все", "", null, null, "desc");

        assertEquals(1, cards.size());
        assertEquals(3, cards.get(0).getAmount());
        assertEquals(target, movedItemA.getInvoice());
        assertEquals(target, movedItemB.getInvoice());
        assertEquals(CommonInvoiceStatus.DISABLED, duplicateA.getStatus());
        assertEquals(CommonInvoiceStatus.DISABLED, duplicateB.getStatus());
        verify(invoiceOrderRepository).saveAll(List.of(movedItemA, movedItemB));
    }

    @Test
    void duplicateNormalizationSkipsWholeBatchWhenOneRouteFreezesAfterDiscovery() {
        assertDuplicateNormalizationSkipsFrozenRoute(false);
    }

    @Test
    void duplicateNormalizationSkipsWholeBatchWhenBothRoutesFreezeAfterDiscovery() {
        assertDuplicateNormalizationSkipsFrozenRoute(true);
    }

    @Test
    void managerBoardPageLoadsOnlyIdsSelectedAndCountedBySql() {
        CommonBillingAccount firstAccount = account();
        CommonBillingAccount secondAccount = account();
        secondAccount.setId(2L);
        secondAccount.setName("Второй плательщик");
        CommonInvoice firstInvoice = invoice(firstAccount);
        firstInvoice.setStatus(CommonInvoiceStatus.INVOICED);
        CommonInvoice secondInvoice = invoice(secondAccount);
        secondInvoice.setId(20L);
        secondInvoice.setToken("second-board-token");
        secondInvoice.setStatus(CommonInvoiceStatus.INVOICED);
        CommonInvoiceOrder firstItem = item(firstInvoice, order(101L));
        CommonInvoiceOrder secondItem = item(secondInvoice, order(202L));
        firstItem.setPaid(true);
        secondItem.setPaid(true);

        when(invoiceRepository.findAccountIdsWithDuplicateCurrentInvoices(any())).thenReturn(List.of());
        when(invoiceBoardQueryRepository.findPage(
                eq("Все"),
                eq(""),
                eq(null),
                org.mockito.ArgumentMatchers.<Set<Long>>isNull(),
                eq(false),
                eq(1),
                eq(1),
                any(LocalDateTime.class)
        )).thenReturn(new CommonInvoiceBoardQueryRepository.PageSelection(List.of(20L), 2L, 2));
        when(invoiceRepository.findBoardInvoicesByIds(List.of(20L))).thenReturn(List.of(secondInvoice));
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(20L))).thenReturn(List.of(secondItem));

        CommonBillingService.ManagerBoardPage page = service.managerBoardPage(
                "Все",
                "",
                null,
                null,
                "desc",
                1,
                1
        );

        assertEquals(2L, page.totalCards());
        assertEquals(2, page.linkedOrderCount());
        assertEquals(List.of(20L), page.cards().stream().map(OrderDTOList::getCommonInvoiceId).toList());
        verify(invoiceRepository).findBoardInvoicesByIds(List.of(20L));
        verify(invoiceOrderRepository).findByInvoiceIdsWithOrders(List.of(20L));
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(any());
        verify(invoiceRepository, never()).findBoardInvoices(any());
        verify(invoiceRepository, never()).findBoardInvoices(any(), any(Pageable.class));
    }

    @Test
    void managerBoardBatchAmountsPreserveInvoiceMoneyAndOnlyReadSelectedOrders() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        CommonInvoiceOrder first = item(invoice, order(101L));
        CommonInvoiceOrder second = item(invoice, order(102L));
        first.setReady(false);
        second.setReady(false);
        first.getOrder().setStatus(status(CommonInvoiceSettlementService.STATUS_PUBLIC));
        second.getOrder().setStatus(status(CommonInvoiceSettlementService.STATUS_PUBLIC));
        when(invoiceRepository.findAccountIdsWithDuplicateCurrentInvoices(any())).thenReturn(List.of());
        when(invoiceBoardQueryRepository.findPage(any(),any(),any(),any(),eq(false),eq(0),eq(10),any()))
                .thenReturn(new CommonInvoiceBoardQueryRepository.PageSelection(List.of(10L),1,2));
        when(invoiceRepository.findBoardInvoicesByIds(List.of(10L))).thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(10L))).thenReturn(List.of(first,second));
        when(badReviewTaskService.prepareOrderAmounts(List.of(first.getOrder(),second.getOrder())))
                .thenReturn(new BadReviewTaskService.OrderAmounts(Map.of(101L,new BigDecimal("1125.50"),102L,new BigDecimal("1000.00")), Map.of()));
        when(recoveryGateService.activeRecoveryOrderIds(List.of(101L,102L))).thenReturn(Set.of(102L));
        var page = service.managerBoardPage("Все","",null,null,"desc",0,10);
        assertEquals(1,page.cards().size());
        assertEquals(new BigDecimal("2125.50"),page.cards().getFirst().getCommonInvoiceAmount());
        assertEquals(new BigDecimal("2125.50"),page.cards().getFirst().getCommonInvoiceRemaining());
        verify(badReviewTaskService,never()).getPayableSum(any());
        verify(badReviewTaskService).prepareOrderAmounts(List.of(first.getOrder(),second.getOrder()));
        verify(badReviewTaskService, never()).getSummaryByOrderIds(any());
        assertTrue(first.isReady());
        assertFalse(second.isReady());
        verify(recoveryGateService,never()).hasActiveRecoveryTasks(any());
    }

    @Test
    void deleteInvoiceRejectsClientReportedContractorRouteBeforeDetachingAnything() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setContractorAllocationId(7_001L);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(2));
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setClientReportedAt(LocalDateTime.now().minusMinutes(1));
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.deleteInvoiceWithOrders(10L, () -> "admin")
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(invoiceOrderRepository, never()).deleteByInvoiceId(any());
        verify(orderDeletionService, never()).deleteOrder(any(), any());
        verify(invoiceRepository, never()).deleteById(any());
    }

    @Test
    void managerBoardMetricsUsesSqlAggregatesWithoutLoadingInvoiceGraphs() {
        Set<Long> visibleManagers = Set.of(7L);
        when(invoiceRepository.findAccountIdsWithDuplicateCurrentInvoices(any())).thenReturn(List.of());
        when(invoiceBoardQueryRepository.metrics(eq(visibleManagers), any(LocalDateTime.class)))
                .thenReturn(new CommonInvoiceBoardQueryRepository.BoardMetrics(
                        Map.of("Опубликовано", 3),
                        Map.of("В проверку", 5)
                ));

        CommonBillingService.ManagerBoardMetrics metrics = service.managerBoardMetrics(visibleManagers);

        assertEquals(Map.of("Опубликовано", 3), metrics.cardCounts());
        assertEquals(Map.of("В проверку", 5), metrics.linkedOrderCounts());
        verify(invoiceRepository, never()).findBoardInvoices(any());
        verify(invoiceRepository, never()).findBoardInvoices(any(), any(Pageable.class));
        verify(invoiceOrderRepository, never()).findByInvoiceIdsWithOrders(any());
    }

    @Test
    void initPublicPaymentAcceptsCollectingInvoiceAsPrepayment() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        stubSuccessfulTbankInit("payment-collecting", "https://pay/collecting");

        var response = service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        );

        assertEquals("https://pay/collecting", response.paymentUrl());
        verify(tbankClient).init(any(), any());
    }

    @Test
    void initPublicPaymentCreatesTochkaLinkWithSbpPrimaryAndCardFallback() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder item = item(invoice, order(101L));
        TochkaPaymentProfile runtime = stubTochkaCommonPayment(invoice, item);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any())).thenAnswer(invocation -> {
            TochkaCreatePaymentCommand command = invocation.getArgument(1);
            assertEquals(List.of(TochkaPaymentMode.SBP, TochkaPaymentMode.CARD), command.paymentModes());
            return validTochkaCreateResponse(command.paymentLinkId());
        });

        var response = service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        );

        assertEquals("https://merch.securepaytb.ru/pay/common-10", response.paymentUrl());
        assertEquals("tochka-operation-10", response.paymentId());
        CommonInvoicePaymentRef ref = paymentRefStore.values().stream().findFirst().orElseThrow();
        assertEquals(PaymentProfile.PROVIDER_TOCHKA, ref.getProvider());
        assertEquals("sbp,card", ref.getProviderPaymentMode());
        assertEquals("CURRENT", ref.getStatus());
        assertEquals("tochka-operation-10", ref.getProviderPaymentId());
        verify(tbankClient, never()).init(any(), any());
    }

    @Test
    void commonInvoiceDigitalRubleRequiresApprovedSbpInTheFrozenModes() {
        CommonInvoiceSettlementService settlement =
                (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");
        assertNotNull(settlement);

        assertEquals(TochkaPaymentMode.SBP, settlement.observedTochkaPaymentMode(
                "digitalRuble", "APPROVED", List.of(TochkaPaymentMode.SBP, TochkaPaymentMode.CARD)
        ));
        assertEquals(TochkaPaymentMode.SBP, settlement.observedTochkaPaymentMode(
                "digitalRuble", "REFUNDED_PARTIALLY", List.of(TochkaPaymentMode.SBP)
        ));
        assertEquals(TochkaPaymentMode.SBP, settlement.observedTochkaPaymentMode(
                "digitalRuble", "REFUNDED", List.of(TochkaPaymentMode.SBP)
        ));
        assertThrows(TochkaProviderException.class, () -> settlement.observedTochkaPaymentMode(
                "digitalRuble", "APPROVED", List.of(TochkaPaymentMode.CARD)
        ));
        assertThrows(IllegalArgumentException.class, () -> settlement.observedTochkaPaymentMode(
                "digitalRuble", "AUTHORIZED", List.of(TochkaPaymentMode.SBP)
        ));
        assertThrows(IllegalArgumentException.class, () -> settlement.observedTochkaPaymentMode(
                "DigitalRuble", "APPROVED", List.of(TochkaPaymentMode.SBP)
        ));
    }

    @Test
    void tochkaCreateResponseRejectsEveryFrozenIdentityMismatchAsOutcomeUnknown() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoiceOrder item = item(invoice, order(101L));
        stubTochkaCommonPayment(invoice, item);
        Object prepared = ReflectionTestUtils.invokeMethod(
                service,
                "preparePaymentInit",
                "token",
                "client@example.com"
        );
        assertNotNull(prepared);
        String paymentLinkId = paymentRefStore.values().stream()
                .findFirst()
                .map(CommonInvoicePaymentRef::getProviderOrderId)
                .orElseThrow();
        CreatePaymentResponse valid = validTochkaCreateResponse(paymentLinkId);

        List<CreatePaymentResponse> mismatches = List.of(
                createResponse(valid, "", null, null, null, null, null),
                createResponse(valid, null, "another-link", null, null, null, null),
                createResponse(valid, null, null, "OTHER0001", null, null, null),
                createResponse(valid, null, null, null, "999999999999999", null, null),
                createResponse(valid, null, null, null, null, BigDecimal.valueOf(999, 2), null),
                createResponse(valid, null, null, null, null, null, List.of("card", "sbp")),
                new CreatePaymentResponse(new CreatePaymentResponseData(
                        valid.data().purpose(),
                        "APPROVED",
                        valid.data().amount(),
                        valid.data().operationId(),
                        valid.data().paymentLink(),
                        valid.data().merchantId(),
                        valid.data().paymentLinkId(),
                        valid.data().paymentMode(),
                        valid.data().customerCode()
                ))
        );

        for (CreatePaymentResponse mismatch : mismatches) {
            TochkaProviderException failure = assertThrows(
                    TochkaProviderException.class,
                    () -> ReflectionTestUtils.invokeMethod(service, "mapTochkaCreate", prepared, mismatch)
            );
            assertTrue(failure.isOutcomeUnknown(), failure.getReason());
        }
    }

    @Test
    void outcomeUnknownTochkaInitMarkedUnpaidKeepsCancelIntentAndRefundsLateApprovalOnce() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        TochkaPaymentProfile runtime = stubTochkaCommonPayment(invoice, item);
        Object prepared = ReflectionTestUtils.invokeMethod(
                service,
                "preparePaymentInit",
                "token",
                "client@example.com"
        );
        assertNotNull(prepared);
        CommonInvoicePaymentRef ref = paymentRefStore.values().stream().findFirst().orElseThrow();
        String paymentLinkId = ref.getProviderOrderId();
        CreatePaymentResponse response = validTochkaCreateResponse(paymentLinkId);
        MappedPayment mapped = ReflectionTestUtils.invokeMethod(
                service,
                "mapTochkaCreate",
                prepared,
                response
        );
        ReflectionTestUtils.invokeMethod(
                service,
                "failTochkaPaymentInit",
                prepared,
                null,
                new TochkaProviderException("ambiguous create", true, null)
        );
        assertEquals("INIT_CONFLICT", ref.getStatus());

        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setLastError(null);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findProviderRefsForUpdate(
                eq(10L),
                eq(PaymentProfile.PROVIDER_TOCHKA),
                any()
        )).thenReturn(List.of(ref));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markUnpaid(10L);

        assertEquals(CommonInvoiceStatus.UNPAID, invoice.getStatus());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertTrue(ref.getReason().startsWith("tochka_archive_pending:manual_unpaid"));

        assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "finishTochkaPaymentInit",
                        prepared,
                        response,
                        mapped,
                        response.data().paymentLink()
                )
        );
        ReflectionTestUtils.invokeMethod(
                service,
                "failTochkaPaymentInit",
                prepared,
                response,
                new TochkaProviderException("late finish", true, null)
        );
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertEquals("tochka-operation-10", ref.getProviderPaymentId());
        assertEquals("CREATED", ref.getProviderStatus());
        assertEquals(response.data().paymentLink(), ref.getProviderPaymentUrl());

        PaymentProfile entityProfile = tochkaEntityProfile();
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(List.of(ref));
        PaymentOperation approved = new PaymentOperation(
                "CUST00001",
                "usn_income",
                "sbp",
                "provider-payment-10",
                "transaction-10",
                "2026-08-30T04:00:00Z",
                BigDecimal.valueOf(1000),
                "APPROVED",
                "tochka-operation-10",
                response.data().paymentLink(),
                "123456789012345",
                "2026-08-30T04:01:00Z",
                paymentLinkId,
                List.of()
        );
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(approved)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(approved), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR, "APPROVED", "sbp")
        );
        when(tochkaClient.refund(eq(runtime), any())).thenReturn(new RefundResponse(
                new RefundResponseData(
                        true,
                        "tochka-operation-10",
                        BigDecimal.valueOf(1000),
                        "2026-08-30T04:30:00Z",
                        "refund-10"
                )
        ));

        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertTrue(ref.getReason().startsWith("tochka_refund_submitting:"));
        verify(tochkaClient, times(1)).refund(eq(runtime), any());
    }

    @Test
    void digitalRubleCommonInvoiceCancellationRequiresBankCabinetAndNeverPostsRefund() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        paymentRefStore.put(ref.getId(), ref);

        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(List.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        PaymentOperation approved = tochkaOperation("APPROVED", "digitalRuble");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(approved)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(approved), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR,
                        "APPROVED", "digitalRuble")
        );

        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals("digitalRuble", ref.getProviderPaymentType());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("кабинете Точки"));
        verify(tochkaClient, never()).refund(any(), any());

        PaymentOperation onRefund = tochkaOperation("ON-REFUND", "digitalRuble");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(onRefund)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(onRefund), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.NEEDS_RECONCILIATION, PaymentMethod.SBP_QR,
                        "ON-REFUND", "digitalRuble")
        );
        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        verify(tochkaClient, never()).refund(any(), any());

        PaymentOperation refunded = tochkaOperation("REFUNDED", "digitalRuble");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(refunded)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(refunded), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.REFUNDED, PaymentMethod.SBP_QR,
                        "REFUNDED", "digitalRuble")
        );
        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals("CANCELED", ref.getStatus());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void conflictingActualTochkaPaymentTypeQuarantinesCommonInvoiceWithoutCrediting() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        ref.setStatus("CURRENT");
        ref.setProviderPaymentType("sbp");
        CommonInvoiceSettlementService settlement =
                (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");
        assertNotNull(settlement);

        assertFalse(settlement.recordTochkaActualPaymentType(invoice, ref, "digitalRuble"));

        assertEquals("INIT_CONFLICT", ref.getStatus());
        assertEquals("sbp", ref.getProviderPaymentType());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void reconcileTochkaRefundPersistsClaimBeforePostAndNeverRepeatsAfterFinishCrash() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        paymentRefStore.put(ref.getId(), ref);

        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(List.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        PaymentOperation approved = tochkaOperation("APPROVED", "sbp");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(approved)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(approved), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR, "APPROVED", "sbp")
        );
        when(tochkaClient.refund(eq(runtime), any())).thenReturn(new RefundResponse(
                new RefundResponseData(
                        true,
                        "tochka-operation-10",
                        BigDecimal.valueOf(1000),
                        "2026-08-30T04:30:00Z",
                        "refund-10"
                )
        ));

        AtomicInteger lockCalls = new AtomicInteger();
        when(paymentRefRepository.findByIdForUpdate(700L)).thenAnswer(ignored -> {
            if (lockCalls.incrementAndGet() == 3) {
                throw new IllegalStateException("simulated crash after Refund POST");
            }
            return Optional.of(ref);
        });

        assertEquals(0, service.reconcileTochkaPaymentRefs(10));
        assertEquals("CANCELING", ref.getStatus());
        assertTrue(ref.getReason().startsWith("tochka_refund_submitting:"));
        verify(tochkaClient, times(1)).refund(eq(runtime), any());

        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertTrue(ref.getReason().startsWith("tochka_refund_submitting:"));
        verify(tochkaClient, times(1)).refund(eq(runtime), any());
    }

    @Test
    void claimedTochkaRefundSurvivesGetFailureAndLaterApprovedWithoutSecondPost() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        String durableClaim = "tochka_refund_submitting:"
                + System.currentTimeMillis()
                + ":claimed-once";
        ref.setReason(durableClaim);
        paymentRefStore.put(ref.getId(), ref);

        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(List.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        PaymentOperation approved = tochkaOperation("APPROVED", "sbp");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10"))
                .thenThrow(new TochkaProviderException("temporary GET failure", false, null))
                .thenReturn(new PaymentInfoResponse(new PaymentInfoData(List.of(approved)), new ApiMeta(1)));
        when(tochkaPaymentOperationMapper.map(eq(approved), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR, "APPROVED", "sbp")
        );

        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals(durableClaim, ref.getReason());
        assertEquals(1, service.reconcileTochkaPaymentRefs(10));

        assertEquals(durableClaim, ref.getReason());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void claimedTochkaRefundSurvivesCreatedObservationWithoutSecondPost() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        String durableClaim = "tochka_refund_submitting:"
                + System.currentTimeMillis()
                + ":created-observation";
        ref.setReason(durableClaim);
        paymentRefStore.put(ref.getId(), ref);

        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(List.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        PaymentOperation created = tochkaOperation("CREATED", "sbp");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(created)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(created), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.INITIATED, PaymentMethod.SBP_QR, "CREATED")
        );

        assertEquals(1, service.reconcileTochkaPaymentRefs(10));

        assertEquals(durableClaim, ref.getReason());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void claimedTochkaRefundSurvivesLateApprovedWebhookAndReconciliation() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        String durableClaim = "tochka_refund_submitting:"
                + System.currentTimeMillis()
                + ":late-webhook";
        ref.setReason(durableClaim);
        paymentRefStore.put(ref.getId(), ref);
        TochkaAcquiringInternetPaymentWebhook webhook = new TochkaAcquiringInternetPaymentWebhook(
                "CUST00001",
                BigDecimal.valueOf(1000),
                "sbp",
                "tochka-operation-10",
                "transaction-10",
                "Репутационные услуги",
                null,
                "123456789012345",
                "acquiringInternetPayment",
                null,
                null,
                "APPROVED",
                "ci-10-refund",
                null,
                null,
                null
        );

        when(paymentRefRepository.findByProviderAndProviderOrderId(
                PaymentProfile.PROVIDER_TOCHKA,
                "ci-10-refund"
        )).thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        when(tochkaPaymentOperationMapper.map(any(PaymentOperation.class), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR, "APPROVED", "sbp")
        );

        assertTrue(service.handleTochkaWebhook(webhook));
        assertEquals(durableClaim, ref.getReason());

        PaymentOperation approved = tochkaOperation("APPROVED", "sbp");
        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(List.of(ref));
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(approved)), new ApiMeta(1))
        );

        assertEquals(1, service.reconcileTochkaPaymentRefs(10));
        assertEquals(durableClaim, ref.getReason());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void brokenTochkaProfilesAreQuarantinedSoLaterCandidateCanReconcile() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        List<CommonInvoicePaymentRef> broken = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
            ref.setId(800L + index);
            ref.setPaymentProfileId(999L);
            ref.setProviderOrderId("broken-link-" + index);
            ref.setProviderPaymentId("broken-operation-" + index);
            ref.setStatus("CURRENT");
            if (index == 0) {
                ref.setProviderExpiresAt(null);
            }
            broken.add(ref);
            paymentRefStore.put(ref.getId(), ref);
        }
        CommonInvoicePaymentRef valid = tochkaCancelPendingRef(invoice);
        valid.setId(900L);
        valid.setStatus("CURRENT");
        valid.setReason("provider_init_active");
        paymentRefStore.put(valid.getId(), valid);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();

        when(paymentRefRepository.findProviderReconciliationCandidates(
                eq(PaymentProfile.PROVIDER_TOCHKA), any(), any(LocalDateTime.class), any(Pageable.class)
        )).thenReturn(broken, List.of(valid));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(999L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "profile deleted"));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        PaymentOperation created = tochkaOperation("CREATED", "sbp");
        when(tochkaClient.getPaymentInfo(runtime, "tochka-operation-10")).thenReturn(
                new PaymentInfoResponse(new PaymentInfoData(List.of(created)), new ApiMeta(1))
        );
        when(tochkaPaymentOperationMapper.map(eq(created), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.INITIATED, PaymentMethod.SBP_QR, "CREATED")
        );

        assertEquals(0, service.reconcileTochkaPaymentRefs(20));
        assertTrue(broken.stream().allMatch(ref -> "CANCEL_FAILED_FINAL".equals(ref.getStatus())));
        assertTrue(invoice.getLastError().startsWith("payment_cancel_failed_final"));

        assertEquals(1, service.reconcileTochkaPaymentRefs(20));
        assertEquals("CURRENT", valid.getStatus());
        verify(tochkaClient).getPaymentInfo(runtime, "tochka-operation-10");
    }

    @Test
    void invoiceSummaryUsesFrozenRouteProfileProviderInsteadOfCurrentManagerAssignment() {
        CommonInvoice invoice = invoice(account());
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(2L);
        PaymentProfile frozenTochka = tochkaEntityProfile();
        when(paymentProfileService.findById(2L)).thenReturn(Optional.of(frozenTochka));
        when(paymentProfileService.provider(frozenTochka)).thenReturn(PaymentProfile.PROVIDER_TOCHKA);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceSummaryResponse summary = ReflectionTestUtils.invokeMethod(
                service,
                "toInvoiceSummary",
                invoice,
                List.of()
        );

        assertNotNull(summary);
        assertEquals(PaymentProfile.PROVIDER_TOCHKA, summary.paymentRouteProvider());
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void sendInvoiceRejectsReadyInvoiceWhenAnyOrderIsNotReady() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));

        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void markPaidAcceptsReadyInvoiceButMarkUnpaidStillRequiresSentInvoice() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice readyInvoice = invoice(account);
        readyInvoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(readyInvoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(readyInvoice))
                .thenReturn(Optional.of(readyInvoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markPaid(10L);

        assertTrue(item.isPaid());
        assertEquals(CommonInvoiceStatus.PAID, readyInvoice.getStatus());
        assertThrows(ResponseStatusException.class, () -> service.markUnpaid(10L));

        verify(actualPaymentAttributionFlowPolicy).requireLegacyFlowLocked();
        verify(orderTransactionService).handlePaymentStatus(order, false);
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(any(), any());
    }

    @Test
    void markPaidPromotesReadyCollectingInvoiceBeforeClosing() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markPaid(10L);

        assertTrue(item.isPaid());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        verify(orderTransactionService).handlePaymentStatus(order, false);
    }

    @Test
    void markPaidEnqueuesCommonPaymentSuccessWithoutInlineNotification() throws Exception {
        CommonBillingAccount account = account();
        account.setAutoRepeatOrders(false);
        Manager manager = manager(7L);
        manager.setClientId("whatsapp_vika");
        Company company = company();
        company.setGroupId("120363@test");
        company.setManager(manager);
        account.setInvoiceCompany(company);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setPayerEmail("client@example.com");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());

        service.markPaid(10L);

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertNull(invoice.getPaymentSuccessNotifiedAt());
        assertNull(invoice.getPaymentSuccessNotificationError());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        verify(paymentNotificationOutboxRepository).enqueueClient(10L);
    }

    @Test
    void settledManualCommonInvoiceCompletesItsFailClosedWarning() throws Exception {
        CommonBillingAccount account = account();
        account.setAutoRepeatOrders(false);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        doAnswer(invocation -> {
            order.setStatus(status("Оплачено"));
            return true;
        }).when(orderTransactionService).handlePaymentStatus(order, false);

        service.markPaid(10L);

        verify(paymentIssueReminderService)
                .completePaidCommonInvoiceOrderIssueInCurrentTransaction(10L, 101L);
    }

    @Test
    void manualCommonPaymentSuccessUsesRequisitesConfirmationWithoutPaymentPage() {
        CommonInvoice invoice = invoice(account());
        invoice.setPaymentRouteType(PaymentMethod.MANUAL_MOBILE_BANK.name());
        invoice.setPaymentRouteManualType(ManualPaymentType.MOBILE_BANK);
        invoice.setPaidKopecks(100_000L);
        invoice.setPayerEmail("client@example.com");
        CommonInvoiceOrder item = item(invoice, order(101L));

        String message = ReflectionTestUtils.invokeMethod(
                service,
                "paymentSuccessMessage",
                invoice,
                List.of(item)
        );

        assertNotNull(message);
        assertTrue(message.contains("Оплата по реквизитам подтверждена."));
        assertTrue(message.contains("Менеджер сверил перевод по реквизитам."));
        assertTrue(message.contains("Сумма: 1000 руб."));
        assertFalse(message.contains("Страница оплаты:"));
        assertFalse(message.contains("/pay/"));
    }

    @Test
    void outboxClientDeliverySendsPaidInvoiceFromCommittedSnapshot() {
        CommonBillingAccount account = account();
        Manager manager = manager(7L);
        manager.setClientId("whatsapp_vika");
        Company company = company();
        company.setGroupId("120363@test");
        company.setManager(manager);
        account.setInvoiceCompany(company);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(101L));
        item.setPaid(true);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true))
                .thenReturn(true);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(eq(new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(company.getId(),company.getTitle(),company.getUrlChat(),company.getTelegramGroupChatId(),company.getMaxGroupChatId())), eq("whatsapp_vika"), eq("120363@test"), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "fixture-provider-message"));

        var attempt = service.deliverPaymentSuccessNotificationFromOutbox(10L);

        assertTrue(attempt.sent());
        assertFalse(attempt.skipped());
        assertEquals("WhatsApp", attempt.channel());
        assertNull(invoice.getPaymentSuccessNotifiedAt());
    }

    @Test
    void outboxClientDeliverySkipsInvoiceAlreadyMarkedNotified() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        invoice.setPaymentSuccessNotifiedAt(LocalDateTime.of(2026, 8, 28, 21, 1));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        var attempt = service.deliverPaymentSuccessNotificationFromOutbox(10L);

        assertTrue(attempt.skipped());
        assertEquals("already_notified", attempt.error());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void initPublicPaymentLocksInvoiceBeforeCheckingPayability() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        stubSuccessfulTbankInit("payment-lock", "https://pay/lock");

        service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        );

        verify(invoiceRepository).findByTokenWithAccountForUpdate("token");
    }

    @Test
    void initPublicPaymentMarksInProgressOnlyAroundTbankInit() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        doAnswer(invocation -> {
            assertEquals("payment_init_in_progress", invoice.getLastError());
            TbankInitCommand command = invocation.getArgument(1);
            return new TbankInitResponse(
                    true,
                    "0",
                    null,
                    null,
                    "terminal",
                    "NEW",
                    "payment-1",
                    command.orderId(),
                    command.amountKopecks(),
                    "https://pay/new"
            );
        }).when(tbankClient).init(any(), any());

        var response = service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        );

        assertEquals("https://pay/new", response.paymentUrl());
        assertEquals("payment-1", invoice.getTbankPaymentId());
        assertEquals("terminal", invoice.getTbankTerminalKey());
        assertEquals(100_000L, invoice.getTbankPaymentAmountKopecks());
        assertEquals(null, invoice.getLastError());
    }

    @Test
    void initPublicPaymentPersistsTypedMarkerOnlyForCertificateHandshakeCauseChain() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));

        CertPathBuilderException certPathFailure =
                new CertPathBuilderException("unable to find valid certification path");
        SSLHandshakeException handshakeFailure = new SSLHandshakeException("certificate_unknown");
        handshakeFailure.initCause(certPathFailure);
        ResourceAccessException transportFailure =
                new ResourceAccessException("I/O error during TLS handshake", handshakeFailure);
        doThrow(transportFailure).when(tbankClient).init(any(), any());

        assertThrows(
                ResourceAccessException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertTrue(invoice.getLastError().startsWith(
                CommonPaymentInitFailureClassifier.TLS_BEFORE_HTTP_ERROR_CODE + ":"
        ));
        CommonInvoicePaymentRef preparedRef = paymentRefStore.values().stream().findFirst().orElseThrow();
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        assertEquals(
                CommonPaymentInitFailureClassifier.TLS_BEFORE_HTTP_REF_REASON,
                preparedRef.getReason()
        );

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(preparedRef));
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of());
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.recoverUnsentPaymentInitTlsFailure(10L);

        assertEquals("ARCHIVED", preparedRef.getStatus());
        assertNull(invoice.getLastError());
    }

    @Test
    void initPublicPaymentDoesNotMarkHttpErrorBodyWithPkixWordsAsSafeToRetry() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        ResponseStatusException httpResponseFailure = new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "proxy response body: certificate_unknown; PKIX path building failed: "
                        + "unable to find valid certification path"
        );
        doThrow(httpResponseFailure).when(tbankClient).init(any(), any());

        assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertTrue(invoice.getLastError().startsWith("payment_init_exception:"));
        assertFalse(invoice.getLastError().startsWith(
                CommonPaymentInitFailureClassifier.TLS_BEFORE_HTTP_ERROR_CODE
        ));
        CommonInvoicePaymentRef preparedRef = paymentRefStore.values().stream().findFirst().orElseThrow();
        assertEquals(
                CommonPaymentInitFailureClassifier.LEGACY_TLS_BEFORE_HTTP_REF_REASON,
                preparedRef.getReason()
        );

        ResponseStatusException recoveryError = assertThrows(
                ResponseStatusException.class,
                () -> service.recoverUnsentPaymentInitTlsFailure(10L)
        );
        assertEquals(409, recoveryError.getStatusCode().value());
        verify(paymentRefRepository, never()).findByInvoiceIdForUpdate(anyLong());
    }

    @Test
    void initPublicPaymentCommitsDurablePreparedAnchorBeforeCallingProvider() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        CommonInvoicePaymentRef[] preparedAnchor = new CommonInvoicePaymentRef[1];

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceOrderRepository.findOrderIdsByInvoiceToken("token")).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        doAnswer(invocation -> {
            CommonInvoicePaymentRef ref = invocation.getArgument(0);
            if ("INIT_PREPARED".equals(ref.getStatus()) && ref.getId() == null) {
                ref.setId(77L);
                preparedAnchor[0] = ref;
            }
            return ref;
        }).when(paymentRefRepository).save(any(CommonInvoicePaymentRef.class));
        when(paymentRefRepository.findByIdForUpdate(77L))
                .thenAnswer(ignored -> Optional.ofNullable(preparedAnchor[0]));
        doAnswer(invocation -> {
            TbankInitCommand command = invocation.getArgument(1);
            assertNotNull(preparedAnchor[0]);
            assertEquals("INIT_PREPARED", preparedAnchor[0].getStatus());
            assertEquals(command.orderId(), preparedAnchor[0].getTbankOrderId());
            assertEquals(command.orderId(), invoice.getTbankOrderId());
            assertEquals("payment_init_in_progress", invoice.getLastError());
            verify(transactionManager, atLeastOnce()).commit(any());
            return new TbankInitResponse(
                    true,
                    "0",
                    null,
                    null,
                    "terminal",
                    "NEW",
                    "payment-durable",
                    command.orderId(),
                    command.amountKopecks(),
                    "https://pay/durable"
            );
        }).when(tbankClient).init(any(), any());

        var response = service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        );

        assertEquals("https://pay/durable", response.paymentUrl());
        assertEquals("payment-durable", invoice.getTbankPaymentId());
        assertEquals("payment-durable", preparedAnchor[0].getTbankPaymentId());
        assertEquals("CURRENT", preparedAnchor[0].getStatus());
        verify(paymentRefRepository, never()).delete(preparedAnchor[0]);
    }

    @Test
    void initPublicPaymentQuarantinesPaymentIdAlreadyBoundToForeignReference() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        CommonInvoicePaymentRef[] preparedAnchor = new CommonInvoicePaymentRef[1];
        CommonInvoicePaymentRef foreignRef = new CommonInvoicePaymentRef();
        foreignRef.setId(88L);
        CommonInvoice foreignInvoice = invoice(account());
        foreignInvoice.setId(11L);
        foreignRef.setInvoice(foreignInvoice);
        foreignRef.setTbankPaymentId("payment-collision");

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceOrderRepository.findOrderIdsByInvoiceToken("token")).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        doAnswer(invocation -> {
            CommonInvoicePaymentRef ref = invocation.getArgument(0);
            if (ref.getId() == null) {
                ref.setId(77L);
                preparedAnchor[0] = ref;
            }
            return ref;
        }).when(paymentRefRepository).save(any(CommonInvoicePaymentRef.class));
        when(paymentRefRepository.findByIdForUpdate(77L))
                .thenAnswer(ignored -> Optional.ofNullable(preparedAnchor[0]));
        when(paymentRefRepository.findByTbankPaymentId("payment-collision"))
                .thenReturn(Optional.of(foreignRef));
        stubSuccessfulTbankInit("payment-collision", "https://pay/collision");

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getPaymentUrl());
        assertEquals("INIT_CONFLICT", preparedAnchor[0].getStatus());
        assertTrue(preparedAnchor[0].getReason().contains("payment-collision"));
    }

    @Test
    void initPublicPaymentQuarantinesCurrentRegistryConstraintAsConflict() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        int[] flushAttempts = {0};

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        stubSuccessfulTbankInit("payment-current-collision", "https://pay/current-collision");
        doAnswer(invocation -> {
            if (flushAttempts[0]++ == 0) {
                throw new DataIntegrityViolationException(
                        "Duplicate entry for key uk_common_invoice_payment_refs_current_invoice"
                );
            }
            return null;
        }).when(entityManager).flush();

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getPaymentUrl());
        assertNull(invoice.getTbankPaymentId());
        CommonInvoicePaymentRef ref = paymentRefStore.values().stream().findFirst().orElseThrow();
        assertEquals("INIT_CONFLICT", ref.getStatus());
        assertEquals("payment-current-collision", ref.getTbankPaymentId());
        assertTrue(ref.getReason().startsWith("current_payment_registry_collision"));
        assertTrue(invoice.getLastError().startsWith("payment_registry_collision"));
        assertEquals(2, flushAttempts[0]);
    }

    @Test
    void initPublicPaymentQuarantinesConcurrentPaymentIdUniqueCollision() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        CommonInvoice foreignInvoice = invoice(account());
        foreignInvoice.setId(11L);
        CommonInvoicePaymentRef foreignRef = paymentRef(
                88L,
                foreignInvoice,
                "CURRENT",
                "foreign-order",
                "payment-race",
                "terminal",
                100_000L
        );

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        when(paymentRefRepository.findByTbankPaymentId("payment-race"))
                .thenReturn(Optional.empty(), Optional.of(foreignRef));
        stubSuccessfulTbankInit("payment-race", "https://pay/race");
        doAnswer(invocation -> {
            CommonInvoicePaymentRef preparedRef = paymentRefStore.values().stream()
                    .filter(ref -> Objects.equals(invoice.getId(), ref.getInvoice().getId()))
                    .findFirst()
                    .orElseThrow();
            preparedRef.setTbankPaymentId(null);
            preparedRef.setStatus("INIT_PREPARED");
            throw new DataIntegrityViolationException(
                    "Duplicate entry for key uk_common_invoice_payment_ref_payment"
            );
        }).when(entityManager).flush();

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getPaymentUrl());
        assertNull(invoice.getTbankPaymentId());
        CommonInvoicePaymentRef losingRef = paymentRefStore.values().stream()
                .filter(ref -> Objects.equals(invoice.getId(), ref.getInvoice().getId()))
                .findFirst()
                .orElseThrow();
        assertEquals("INIT_CONFLICT", losingRef.getStatus());
        assertNull(losingRef.getTbankPaymentId());
        assertTrue(losingRef.getReason().contains("payment-race"));
    }

    @Test
    void initPublicPaymentAcceptsConfirmedWebhookArrivingBeforeInitResponse() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        CommonInvoicePaymentRef[] preparedAnchor = new CommonInvoicePaymentRef[1];

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccount("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceOrderRepository.findOrderIdsByInvoiceToken("token")).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(any(), eq("password"), eq("token"))).thenReturn(true);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        doAnswer(invocation -> {
            CommonInvoicePaymentRef ref = invocation.getArgument(0);
            if ("INIT_PREPARED".equals(ref.getStatus()) && ref.getId() == null) {
                ref.setId(77L);
                preparedAnchor[0] = ref;
            }
            return ref;
        }).when(paymentRefRepository).save(any(CommonInvoicePaymentRef.class));
        when(paymentRefRepository.findByIdForUpdate(77L)).thenAnswer(ignored ->
                Optional.ofNullable(preparedAnchor[0])
        );
        when(paymentRefRepository.findByTbankOrderId(any())).thenAnswer(ignored ->
                Optional.ofNullable(preparedAnchor[0])
        );
        doAnswer(invocation -> {
            TbankInitCommand command = invocation.getArgument(1);
            Map<String, String> payload = confirmedWebhookPayload();
            payload.put("OrderId", command.orderId());
            payload.put("PaymentId", "payment-early");
            assertTrue(service.handleTbankWebhook(payload));
            return new TbankInitResponse(
                    true,
                    "0",
                    null,
                    null,
                    "terminal",
                    "NEW",
                    "payment-early",
                    command.orderId(),
                    command.amountKopecks(),
                    "https://pay/early"
            );
        }).when(tbankClient).init(any(), any());

        var response = service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        );

        assertEquals("payment-early", response.paymentId());
        assertEquals("https://pay/early", response.paymentUrl());
        assertEquals("CONFIRMED", response.status());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getLastError());
        assertEquals("payment-early", preparedAnchor[0].getTbankPaymentId());
        assertEquals("CONFIRMED", preparedAnchor[0].getStatus());
        verify(paymentRefRepository, never()).delete(preparedAnchor[0]);
    }

    @Test
    void initPublicPaymentRejectsUnsafeUrlAndKeepsCreatedPaymentForReconciliation() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        stubSuccessfulTbankInit("payment-unsafe-url", "javascript:alert(document.cookie)");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(502, exception.getStatusCode().value());
        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository, atLeastOnce()).save(captor.capture());
        CommonInvoicePaymentRef savedRef = captor.getAllValues().getLast();
        assertEquals("payment-unsafe-url", savedRef.getTbankPaymentId());
        assertEquals("CANCEL_PENDING", savedRef.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_init_invalid_url"));
        assertEquals(null, invoice.getPaymentUrl());
    }

    @Test
    void initPublicPaymentQuarantinesProviderResponseWithMismatchedBinding() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        doAnswer(invocation -> {
            TbankInitCommand command = invocation.getArgument(1);
            return new TbankInitResponse(
                    true,
                    "0",
                    null,
                    null,
                    "terminal",
                    "NEW",
                    "provider-payment",
                    "different-order-id",
                    command.amountKopecks(),
                    "https://pay/must-not-be-returned"
            );
        }).when(tbankClient).init(any(), any());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(502, exception.getStatusCode().value());
        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository, atLeastOnce()).save(captor.capture());
        CommonInvoicePaymentRef savedRef = captor.getAllValues().getLast();
        assertTrue(savedRef.getTbankOrderId().startsWith("g10-"));
        assertEquals("provider-payment", savedRef.getTbankPaymentId());
        assertEquals("CANCEL_PENDING", savedRef.getStatus());
        assertTrue(savedRef.getReason().contains("provider_order_mismatch=different-order-id"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_init_response_mismatch"));
        assertNull(invoice.getPaymentUrl());
        assertNull(invoice.getTbankPaymentId());

        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        Map<String, String> webhook = confirmedWebhookPayload();
        webhook.put("OrderId", "different-order-id");
        webhook.put("PaymentId", "provider-payment");
        webhook.put("Status", "AUTHORIZED");
        when(tokenSigner.matches(webhook, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(webhook));
        assertEquals("CANCEL_PENDING", savedRef.getStatus());
        assertTrue(savedRef.getReason().contains("provider_order_mismatch=different-order-id"));
        assertTrue(savedRef.getReason().contains("cancel_lifecycle_webhook:AUTHORIZED"));
    }

    @Test
    void initPublicPaymentQuarantinesExpiredUnsafeCachedUrlBeforeStartingAnotherPayment() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setTbankOrderId("cached-order");
        invoice.setTbankPaymentId("cached-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now().minusHours(2));
        invoice.setPaymentUrl("javascript:cached-recipient()");
        CommonInvoiceOrder item = item(invoice, order(101L));

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(502, exception.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getPaymentUrl());
        assertTrue(invoice.getLastError().startsWith("payment_cached_invalid_url"));
        verify(tbankClient, never()).init(any(), any());
        // The recalculated total and frozen route are persisted before the
        // durable NEEDS_ATTENTION quarantine.
        verify(invoiceRepository, times(3)).save(invoice);
    }

    @Test
    void initPublicPaymentDefersReplacementWhileExpiredPaymentIsBeingCancelled() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now().minusHours(2));
        invoice.setPaymentUrl("https://pay/old");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        when(paymentRefRepository.findByTbankOrderId(any())).thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals(502, error.getStatusCode().value());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getPaymentUrl());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("payment_init_conflict"));
        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository, atLeastOnce()).save(captor.capture());
        CommonInvoicePaymentRef ref = captor.getAllValues().getLast();
        assertEquals("old-order", ref.getTbankOrderId());
        assertEquals("old-payment", ref.getTbankPaymentId());
        assertEquals("terminal", ref.getTbankTerminalKey());
        assertEquals(100_000L, ref.getAmountKopecks());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertEquals("payment_link_expired_before_replacement", ref.getReason());
        verify(tbankClient, never()).init(any(), any());
    }

    @Test
    void initPublicPaymentStoresCreatedBankLinkWhenAmountChangesBeforeFinish() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(runtimeSettingsService.isTbankEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order))
                .thenReturn(BigDecimal.valueOf(1000))
                .thenReturn(BigDecimal.valueOf(2000));
        when(paymentProfileService.lockByIdForRouting(1L)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(runtimeProfile);
        when(properties.getRedirectDue()).thenReturn(Duration.ofMinutes(20));
        when(paymentRefRepository.findByTbankOrderId(any())).thenReturn(Optional.empty());
        when(paymentRefRepository.findByTbankPaymentId("payment-1")).thenReturn(Optional.empty());
        stubSuccessfulTbankInit("payment-1", "https://pay/new");

        assertThrows(ResponseStatusException.class, () -> service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        ));

        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository, atLeastOnce()).save(captor.capture());
        CommonInvoicePaymentRef ref = captor.getAllValues().getLast();
        assertTrue(ref.getTbankOrderId().startsWith("g10-"));
        assertEquals("payment-1", ref.getTbankPaymentId());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertEquals(100_000L, ref.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_init_conflict"));
    }

    @Test
    void attachOrderAutoClosesCreatedStandaloneTokenBeforeContinuing() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        Order order = order(101L);
        PaymentLink pristineStandaloneLink = new PaymentLink();
        pristineStandaloneLink.setId(501L);
        pristineStandaloneLink.setOrder(order);
        pristineStandaloneLink.setStatus(PaymentLinkStatus.CREATED);
        pristineStandaloneLink.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        pristineStandaloneLink.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(101L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(pristineStandaloneLink));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.attachOrderIfNeeded(order)
        );

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(PaymentLinkStatus.CANCELED, pristineStandaloneLink.getStatus());
        assertTrue(pristineStandaloneLink.getLastError().startsWith("common_invoice_unstarted_route_auto_closed:"));
        verify(paymentLinkRepository).saveAll(List.of(pristineStandaloneLink));
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
        verify(accountRepository).findByIdWithRelationsForUpdate(1L);
    }

    @Test
    void attachOrderWithoutPreexistingRouteIsIdempotentAndDoesNotDoubleAmount() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        Order order = order(101L);
        CommonInvoiceOrder[] attachedItem = new CommonInvoiceOrder[1];
        CommonInvoice[] createdInvoice = new CommonInvoice[1];

        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(101L))
                .thenAnswer(ignored -> Optional.ofNullable(attachedItem[0]));
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(101L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of());
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of());
        doAnswer(invocation -> {
            CommonInvoice created = invocation.getArgument(0);
            created.setId(99L);
            createdInvoice[0] = created;
            return created;
        }).when(invoiceRepository).save(any(CommonInvoice.class));
        doAnswer(invocation -> {
            CommonInvoiceOrder saved = invocation.getArgument(0);
            attachedItem[0] = saved;
            return saved;
        }).when(invoiceOrderRepository).save(any(CommonInvoiceOrder.class));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(99L)).thenAnswer(ignored ->
                attachedItem[0] == null ? List.of() : List.of(attachedItem[0])
        );

        assertTrue(service.attachOrderIfNeeded(order));
        assertTrue(service.attachOrderIfNeeded(order));

        assertEquals(100_000L, attachedItem[0].getAmountKopecks());
        assertEquals(100_000L, createdInvoice[0].getAmountKopecks());
        verify(invoiceOrderRepository).save(any(CommonInvoiceOrder.class));
        verify(badReviewTaskService).getPayableSum(order);
    }

    @Test
    void attachOrderBlocksAlreadySentManualPaymentRouteUntilExplicitReconciliation() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        CommonBillingAccountCompany accountCompany = new CommonBillingAccountCompany();
        accountCompany.setAccount(account);
        accountCompany.setCompany(company());
        accountCompany.setEnabled(true);
        Order order = order(102L);
        PaymentLink manualLink = new PaymentLink();
        manualLink.setId(502L);
        manualLink.setOrder(order);
        manualLink.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        manualLink.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.MANUAL_MOBILE_BANK);
        manualLink.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(orderRepository.findCompanyIdByOrderId(102L)).thenReturn(Optional.of(20L));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(102L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(accountCompany));
        when(orderAggregateMutationLockService.lock(102L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(102L)).thenReturn(List.of(manualLink));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.attachOrderIfNeeded(order)
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("ручным реквизитам"));
        verify(paymentLinkRepository, never()).save(manualLink);
        verify(invoiceOrderRepository, never()).save(any(CommonInvoiceOrder.class));
        verify(accountRepository, never()).findByIdWithRelationsForUpdate(anyLong());
    }

    @Test
    void attachOrderConsumesVerifiedAbsentManualRouteOnlyAfterMembershipIsSaved() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        CommonBillingAccountCompany accountCompany = new CommonBillingAccountCompany();
        accountCompany.setAccount(account);
        accountCompany.setCompany(company());
        accountCompany.setEnabled(true);
        Order order = order(103L);
        PaymentLink manuallyClosedRoute = new PaymentLink();
        manuallyClosedRoute.setId(503L);
        manuallyClosedRoute.setOrder(order);
        manuallyClosedRoute.setStatus(PaymentLinkStatus.CANCELED);
        manuallyClosedRoute.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.MANUAL_MOBILE_BANK);
        manuallyClosedRoute.setLastError("manual_payment_absent_verified: checked_by=owner; checked_at=2026-08-04T12:00");
        CommonInvoiceOrder[] attachedItem = new CommonInvoiceOrder[1];

        when(orderRepository.findCompanyIdByOrderId(103L)).thenReturn(Optional.of(20L));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(103L)).thenReturn(Optional.empty());
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(103L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(accountCompany));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L)).thenReturn(List.of(accountCompany));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(accountCompany));
        when(orderAggregateMutationLockService.lock(103L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(103L)).thenReturn(List.of(manuallyClosedRoute));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of());
        doAnswer(invocation -> {
            CommonInvoice created = invocation.getArgument(0);
            created.setId(99L);
            return created;
        }).when(invoiceRepository).save(any(CommonInvoice.class));
        doAnswer(invocation -> {
            CommonInvoiceOrder saved = invocation.getArgument(0);
            attachedItem[0] = saved;
            return saved;
        }).when(invoiceOrderRepository).save(any(CommonInvoiceOrder.class));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(99L)).thenAnswer(ignored ->
                attachedItem[0] == null ? List.of() : List.of(attachedItem[0])
        );

        assertTrue(service.attachOrderIfNeeded(order));

        assertEquals(PaymentLinkStatus.CANCELED, manuallyClosedRoute.getStatus());
        assertTrue(manuallyClosedRoute.getLastError().startsWith("common_invoice_route_attached; invoice=99; "));
        assertTrue(manuallyClosedRoute.getLastError().contains("manual_payment_absent_verified:"));
        var persistenceOrder = inOrder(invoiceOrderRepository, paymentLinkRepository);
        persistenceOrder.verify(invoiceOrderRepository).save(any(CommonInvoiceOrder.class));
        persistenceOrder.verify(paymentLinkRepository).save(manuallyClosedRoute);
    }

    @Test
    void commonInvoiceRouteCheckDoesNotIgnoreConfirmedWithoutProvenance() {
        CommonInvoice invoice = invoice(account());
        Order paidOrder = order(201L);
        Order unpaidOrder = order(202L);
        CommonInvoiceOrder paidItem = item(invoice, paidOrder);
        paidItem.setPaid(true);
        CommonInvoiceOrder unpaidItem = item(invoice, unpaidOrder);
        unpaidItem.setPaid(false);

        PaymentLink historicalConfirmed = new PaymentLink();
        historicalConfirmed.setId(601L);
        historicalConfirmed.setOrder(paidOrder);
        historicalConfirmed.setStatus(PaymentLinkStatus.CONFIRMED);
        historicalConfirmed.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        historicalConfirmed.setTbankPaymentId("paid-payment");

        PaymentLink stillActive = new PaymentLink();
        stillActive.setId(604L);
        stillActive.setOrder(paidOrder);
        stillActive.setStatus(PaymentLinkStatus.INITIATED);
        stillActive.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        stillActive.setTbankPaymentId("still-active-payment");

        PaymentLink pristineUnpaidRoute = new PaymentLink();
        pristineUnpaidRoute.setId(602L);
        pristineUnpaidRoute.setOrder(unpaidOrder);
        pristineUnpaidRoute.setStatus(PaymentLinkStatus.CREATED);
        pristineUnpaidRoute.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        pristineUnpaidRoute.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<Long, List<PaymentLink>> allLinks = Map.of(
                201L, List.of(historicalConfirmed, stillActive),
                202L, List.of(pristineUnpaidRoute)
        );
        @SuppressWarnings("unchecked")
        Map<Long, List<PaymentLink>> routeLinks = ReflectionTestUtils.invokeMethod(
                service,
                "paymentLinksRequiringCommonInvoiceRouteCheck",
                allLinks,
                List.of(paidItem, unpaidItem),
                Set.of()
        );

        assertEquals(Set.of(201L, 202L), routeLinks.keySet());
        assertEquals(List.of(historicalConfirmed, stillActive), routeLinks.get(201L));
        assertEquals(List.of(pristineUnpaidRoute), routeLinks.get(202L));
        assertEquals(PaymentLinkStatus.CONFIRMED, historicalConfirmed.getStatus());
        assertEquals(PaymentLinkStatus.INITIATED, stillActive.getStatus());
        assertEquals(PaymentLinkStatus.CREATED, pristineUnpaidRoute.getStatus());
        verify(paymentLinkRepository, never()).save(pristineUnpaidRoute);
        verify(paymentLinkRepository, never()).save(historicalConfirmed);
    }

    @Test
    void competingRouteValidationNeverExpiresCreatedTokenBeforeFindingAnotherBlocker() {
        Order firstOrder = order(201L);
        PaymentLink created = new PaymentLink();
        created.setId(601L);
        created.setOrder(firstOrder);
        created.setStatus(PaymentLinkStatus.CREATED);
        created.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);

        Order secondOrder = order(202L);
        PaymentLink initiated = new PaymentLink();
        initiated.setId(602L);
        initiated.setOrder(secondOrder);
        initiated.setStatus(PaymentLinkStatus.INITIATED);
        initiated.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        initiated.setTbankPaymentId("provider-payment");

        Map<Long, List<PaymentLink>> routes = new LinkedHashMap<>();
        routes.put(201L, List.of(created));
        routes.put(202L, List.of(initiated));

        assertThrows(ResponseStatusException.class, () -> ReflectionTestUtils.invokeMethod(
                service,
                "ensureNoCompetingStandaloneRoutesOrThrow",
                routes
        ));

        assertEquals(PaymentLinkStatus.CREATED, created.getStatus());
        assertNull(created.getLastError());
        assertEquals(PaymentLinkStatus.INITIATED, initiated.getStatus());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void commonInvoiceRouteRepairClosesOnlyProvablyUnstartedBankRoutes() {
        Order firstOrder = order(201L);
        PaymentLink first = new PaymentLink();
        first.setId(601L);
        first.setOrder(firstOrder);
        first.setStatus(PaymentLinkStatus.CREATED);
        first.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        first.setExpiresAt(LocalDateTime.now().plusDays(30));

        Order secondOrder = order(202L);
        PaymentLink second = new PaymentLink();
        second.setId(602L);
        second.setOrder(secondOrder);
        second.setStatus(PaymentLinkStatus.CREATED);
        second.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        second.setExpiresAt(LocalDateTime.now().plusDays(30));

        int closed = ReflectionTestUtils.invokeMethod(
                service,
                "closeProvablyUnstartedStandaloneRoutesOrThrow",
                Map.of(201L, List.of(first), 202L, List.of(second)),
                10L
        );

        assertEquals(2, closed);
        assertEquals(PaymentLinkStatus.CANCELED, first.getStatus());
        assertEquals(PaymentLinkStatus.CANCELED, second.getStatus());
        assertTrue(first.getLastError().contains("invoice=10"));
        assertTrue(first.getLastError().contains("order=201"));
        verify(taskReceiptIntegrationService).release(
                first, "Отдельный маршрут отменен при создании общего счета");
        verify(taskReceiptIntegrationService).release(
                second, "Отдельный маршрут отменен при создании общего счета");
        verify(paymentLinkRepository).saveAll(org.mockito.ArgumentMatchers.argThat(saved -> {
            if (saved == null) {
                return false;
            }
            List<PaymentLink> actual = java.util.stream.StreamSupport.stream(saved.spliterator(), false).toList();
            return actual.size() == 2 && actual.containsAll(List.of(first, second));
        }));
    }

    @Test
    void commonInvoiceRouteRepairIsAtomicWhenAnyRouteHasProviderEvidence() {
        Order firstOrder = order(201L);
        PaymentLink closable = new PaymentLink();
        closable.setId(601L);
        closable.setOrder(firstOrder);
        closable.setStatus(PaymentLinkStatus.CREATED);
        closable.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        closable.setExpiresAt(LocalDateTime.now().plusDays(30));

        Order secondOrder = order(202L);
        PaymentLink started = new PaymentLink();
        started.setId(602L);
        started.setOrder(secondOrder);
        started.setStatus(PaymentLinkStatus.INITIATED);
        started.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        started.setTbankPaymentId("provider-payment");

        assertThrows(ResponseStatusException.class, () -> ReflectionTestUtils.invokeMethod(
                service,
                "closeProvablyUnstartedStandaloneRoutesOrThrow",
                Map.of(201L, List.of(closable), 202L, List.of(started)),
                10L
        ));

        assertEquals(PaymentLinkStatus.CREATED, closable.getStatus());
        assertNull(closable.getLastError());
        assertEquals(PaymentLinkStatus.INITIATED, started.getStatus());
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void confirmedStandaloneSynchronizationRejectsTwoConfirmedPaymentsWithoutPartialMutation() {
        CommonInvoice invoice = invoice(account());
        Order order = order(201L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink first = confirmedStandaloneBankPayment(601L, order, 100_000L);
        PaymentLink second = confirmedStandaloneBankPayment(602L, order, 100_000L);

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                ReflectionTestUtils.invokeMethod(
                        service,
                        "synchronizeConfirmedStandalonePaymentsOrThrow",
                        invoice,
                        List.of(item),
                        Map.of(201L, List.of(first, second))
                )
        );

        assertTrue(conflict.getReason().contains("несколько подтвержденных"));
        assertFalse(item.isPaid());
        assertNull(first.getLastError());
        assertNull(second.getLastError());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void confirmedStandaloneSynchronizationRejectsAmountMismatchWithoutPartialMutation() {
        CommonInvoice invoice = invoice(account());
        Order order = order(201L);
        order.setStatus(status("Оплачено"));
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink link = confirmedStandaloneBankPayment(601L, order, 100_000L);
        link.setConfirmedAmountKopecks(90_000L);
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                ReflectionTestUtils.invokeMethod(
                        service,
                        "synchronizeConfirmedStandalonePaymentsOrThrow",
                        invoice,
                        List.of(item),
                        Map.of(201L, List.of(link))
                )
        );

        assertTrue(conflict.getReason().contains("сумма не совпадает"));
        assertFalse(item.isPaid());
        assertNull(link.getLastError());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void confirmedStandaloneSynchronizationRejectsExistingCommonPaymentSource() {
        CommonInvoice invoice = invoice(account());
        invoice.setPaymentUrl("https://securepayments.tinkoff.ru/common-payment");
        invoice.setTbankPaymentId("common-payment-id");
        Order order = order(201L);
        order.setStatus(status("Оплачено"));
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink link = confirmedStandaloneBankPayment(601L, order, 100_000L);
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                ReflectionTestUtils.invokeMethod(
                        service,
                        "synchronizeConfirmedStandalonePaymentsOrThrow",
                        invoice,
                        List.of(item),
                        Map.of(201L, List.of(link))
                )
        );

        assertTrue(conflict.getReason().contains("в общем счете уже есть платежный источник"));
        assertFalse(item.isPaid());
        assertNull(link.getLastError());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void confirmedStandaloneSynchronizationRejectsPaidItemWithoutDurableSource() {
        CommonInvoice invoice = invoice(account());
        Order order = order(201L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setPaid(true);
        item.setPaidAt(LocalDateTime.of(2026, 8, 4, 12, 30));
        item.setPaymentMethod("TBANK");
        PaymentLink link = confirmedStandaloneBankPayment(601L, order, 100_000L);

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                ReflectionTestUtils.invokeMethod(
                        service,
                        "synchronizeConfirmedStandalonePaymentsOrThrow",
                        invoice,
                        List.of(item),
                        Map.of(201L, List.of(link))
                )
        );

        assertTrue(conflict.getReason().contains("недоказанный источник оплаты"));
        assertNull(link.getLastError());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(paymentLinkRepository, never()).saveAll(any());
    }

    @Test
    void providerConfirmedDeadlineExpiryClosesRouteButLocalExpiryWithProviderIdsDoesNot() {
        Order order = order(201L);
        PaymentLink providerExpired = new PaymentLink();
        providerExpired.setId(601L);
        providerExpired.setOrder(order);
        providerExpired.setStatus(PaymentLinkStatus.EXPIRED);
        providerExpired.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        providerExpired.setTbankPaymentId("payment-601");
        providerExpired.setTbankOrderId("order-601");
        providerExpired.setProviderTerminalStatus("DEADLINE_EXPIRED");

        PaymentLink locallyExpired = new PaymentLink();
        locallyExpired.setId(602L);
        locallyExpired.setOrder(order);
        locallyExpired.setStatus(PaymentLinkStatus.EXPIRED);
        locallyExpired.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        locallyExpired.setTbankPaymentId("payment-602");
        locallyExpired.setTbankOrderId("order-602");

        Boolean providerClosed = ReflectionTestUtils.invokeMethod(
                service,
                "isSafelyClosedStandaloneRoute",
                providerExpired
        );
        Boolean localClosed = ReflectionTestUtils.invokeMethod(
                service,
                "isSafelyClosedStandaloneRoute",
                locallyExpired
        );

        assertTrue(Boolean.TRUE.equals(providerClosed));
        assertFalse(Boolean.TRUE.equals(localClosed));
    }

    @Test
    void canceledManualCardAttributionIntentRemainsUnsafeUntilCompleted() {
        PaymentLink frozen = new PaymentLink();
        frozen.setStatus(PaymentLinkStatus.CANCELED);
        frozen.setManualActualRecipientFrozenAt(LocalDateTime.of(2026, 8, 15, 12, 0));

        PaymentLink legacyPending = new PaymentLink();
        legacyPending.setStatus(PaymentLinkStatus.CANCELED);
        legacyPending.setLastError("manual_card_payment_pending: local_route_closed");

        PaymentLink completed = new PaymentLink();
        completed.setStatus(PaymentLinkStatus.CANCELED);
        completed.setManualActualRecipientFrozenAt(LocalDateTime.of(2026, 8, 15, 12, 1));
        completed.setLastError("manual_card_payment_completed: evidence_token=test");

        Boolean frozenClosed = ReflectionTestUtils.invokeMethod(
                service,
                "isSafelyClosedStandaloneRoute",
                frozen
        );
        Boolean pendingClosed = ReflectionTestUtils.invokeMethod(
                service,
                "isSafelyClosedStandaloneRoute",
                legacyPending
        );
        Boolean completedClosed = ReflectionTestUtils.invokeMethod(
                service,
                "isSafelyClosedStandaloneRoute",
                completed
        );

        assertFalse(Boolean.TRUE.equals(frozenClosed));
        assertFalse(Boolean.TRUE.equals(pendingClosed));
        assertTrue(Boolean.TRUE.equals(completedClosed));
    }

    @ParameterizedTest
    @EnumSource(value = CommonInvoiceStatus.class, names = {"PAID", "ARCHIVED"})
    void reversalOfDurableStandaloneSourceQuarantinesInvoiceWithoutClearingPaidEvidence(CommonInvoiceStatus status) {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(status);
        invoice.setNextReminderAt(LocalDateTime.now().plusDays(1));
        Order order = order(201L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setPaid(true);
        item.setPaidAt(LocalDateTime.of(2026, 8, 4, 12, 30));
        item.setPaymentMethod("TBANK");
        item.setSourcePaymentLinkId(601L);
        PaymentLink refunded = confirmedStandaloneBankPayment(601L, order, 100_000L);
        refunded.setStatus(PaymentLinkStatus.REFUNDED);
        refunded.setProviderTerminalStatus("REFUNDED");

        when(paymentLinkRepository.findByOrderIdForUpdate(201L)).thenReturn(List.of(refunded));
        when(invoiceOrderRepository.findByOrderIdWithInvoice(201L)).thenReturn(Optional.of(item));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));

        boolean quarantined = service.applyStandalonePaymentReversal(
                201L,
                601L,
                PaymentLinkStatus.REFUNDED
        );

        assertTrue(quarantined);
        assertTrue(item.isPaid());
        assertEquals(601L, item.getSourcePaymentLinkId());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getNextReminderAt());
        assertTrue(invoice.getLastError().startsWith("standalone_payment_reversed:"));
        verify(invoiceRepository).save(invoice);

        var lockOrder = inOrder(
                orderAggregateMutationLockService,
                paymentLinkRepository,
                invoiceRepository
        );
        lockOrder.verify(orderAggregateMutationLockService).lock(201L);
        lockOrder.verify(paymentLinkRepository).findByOrderIdForUpdate(201L);
        lockOrder.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
    }

    @Test
    void attachOrderMergesDuplicateAttachableInvoicesBeforeAddingNewOrder() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        CommonInvoice target = invoice(account);
        target.setId(35L);
        target.setStatus(CommonInvoiceStatus.COLLECTING);
        CommonInvoice duplicate = invoice(account);
        duplicate.setId(36L);
        duplicate.setStatus(CommonInvoiceStatus.COLLECTING);
        Order movedOrder = order(201L);
        CommonInvoiceOrder movedItem = item(duplicate, movedOrder);
        Order newOrder = order(101L);

        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(101L)).thenReturn(Optional.empty());
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(101L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of(duplicate, target));
        when(invoiceRepository.findByIdWithAccount(35L)).thenReturn(Optional.of(target));
        when(invoiceRepository.findByIdWithAccount(36L)).thenReturn(Optional.of(duplicate));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(35L)).thenReturn(Optional.of(target));
        when(invoiceRepository.findByIdWithAccountForUpdate(36L)).thenReturn(Optional.of(duplicate));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any()))
                .thenReturn(List.of(binding(201L, 36L, 1L)));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(newOrder);
        when(orderAggregateMutationLockService.lock(201L)).thenReturn(movedOrder);
        when(invoiceOrderRepository.findByInvoiceIdsWithOrders(List.of(36L))).thenReturn(List.of(movedItem));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(35L)).thenReturn(List.of(movedItem));
        when(badReviewTaskService.getPayableSum(newOrder)).thenReturn(BigDecimal.valueOf(1000));
        doAnswer(invocation -> invocation.getArgument(0))
                .when(invoiceOrderRepository).save(any(CommonInvoiceOrder.class));

        assertTrue(service.attachOrderIfNeeded(newOrder));

        assertEquals(target, movedItem.getInvoice());
        assertEquals(CommonInvoiceStatus.DISABLED, duplicate.getStatus());
        assertTrue(duplicate.getLastError().startsWith("merged_into"));
        ArgumentCaptor<CommonInvoiceOrder> itemCaptor = ArgumentCaptor.forClass(CommonInvoiceOrder.class);
        verify(invoiceOrderRepository).save(itemCaptor.capture());
        assertEquals(target, itemCaptor.getValue().getInvoice());
    }

    @Test
    void addCompanyMovesDetachedOpenItemsFromOldAccountIntoCurrentInvoice() {
        CommonBillingAccount oldAccount = account();
        oldAccount.setId(56L);
        oldAccount.setEnabled(true);
        CommonBillingAccount newAccount = account();
        newAccount.setId(57L);
        newAccount.setEnabled(true);
        Company company = company(3041L, null);

        CommonBillingAccountCompany oldDisabledLink = new CommonBillingAccountCompany();
        oldDisabledLink.setAccount(oldAccount);
        oldDisabledLink.setCompany(company);
        oldDisabledLink.setEnabled(false);
        CommonBillingAccountCompany targetLink = new CommonBillingAccountCompany();
        targetLink.setId(700L);
        targetLink.setAccount(newAccount);
        targetLink.setCompany(company);
        targetLink.setEnabled(false);

        CommonInvoice oldInvoice = invoice(oldAccount);
        oldInvoice.setId(90L);
        oldInvoice.setStatus(CommonInvoiceStatus.COLLECTING);
        oldInvoice.setAmountKopecks(25_000L);
        CommonInvoice newInvoice = invoice(newAccount);
        newInvoice.setId(91L);
        newInvoice.setStatus(CommonInvoiceStatus.COLLECTING);
        newInvoice.setAmountKopecks(100_000L);

        Order movedOrder = order(24670L);
        movedOrder.setCompany(company);
        CommonInvoiceOrder movedItem = item(oldInvoice, movedOrder);
        movedItem.setAmountKopecks(25_000L);
        Order existingOrder = order(24667L);
        CommonInvoiceOrder existingItem = item(newInvoice, existingOrder);
        existingItem.setAmountKopecks(100_000L);

        when(accountRepository.findByIdWithRelations(57L)).thenReturn(Optional.of(newAccount));
        when(accountRepository.findByIdWithRelations(56L)).thenReturn(Optional.of(oldAccount));
        when(companyRepository.findById(3041L)).thenReturn(Optional.of(company));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(3041L))
                .thenAnswer(ignored -> targetLink.isEnabled() ? List.of(targetLink) : List.of());
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(57L, 3041L))
                .thenReturn(Optional.of(targetLink));
        when(accountCompanyRepository.findByIdForUpdate(700L)).thenReturn(Optional.of(targetLink));
        when(accountRepository.findByIdWithRelationsForUpdate(56L)).thenReturn(Optional.of(oldAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(57L)).thenReturn(Optional.of(newAccount));
        when(invoiceRepository.findCurrentForAccount(eq(57L), any(), any(Pageable.class)))
                .thenReturn(List.of(newInvoice));
        when(invoiceRepository.findByIdWithAccount(90L)).thenReturn(Optional.of(oldInvoice));
        when(invoiceRepository.findByIdWithAccount(91L)).thenReturn(Optional.of(newInvoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(90L)).thenReturn(Optional.of(oldInvoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(91L)).thenReturn(Optional.of(newInvoice));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any()))
                .thenReturn(List.of(binding(24667L, 91L, 57L)));
        when(invoiceOrderRepository.findMovableOpenBindingsForCompany(eq(3041L), eq(57L), any()))
                .thenReturn(List.of(binding(24670L, 90L, 56L)));
        when(invoiceOrderRepository.findMovableOpenItemsForCompany(eq(3041L), eq(57L), any()))
                .thenReturn(List.of(movedItem));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(91L)).thenReturn(List.of(existingItem, movedItem));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(90L)).thenReturn(List.of());
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(56L)).thenReturn(List.of(oldDisabledLink));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(57L)).thenReturn(List.of(targetLink));
        when(orderRepository.findCommonBillingBackfillOrderIds(eq(3041L), any())).thenReturn(List.of());
        when(orderAggregateMutationLockService.lock(24667L)).thenReturn(existingOrder);
        when(orderAggregateMutationLockService.lock(24670L)).thenReturn(movedOrder);

        service.addCompany(57L, 3041L);

        assertEquals(newInvoice, movedItem.getInvoice());
        assertEquals(125_000L, newInvoice.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.DISABLED, oldInvoice.getStatus());
        assertEquals(0L, oldInvoice.getAmountKopecks());
        assertEquals("merged_into: common_invoice_91", oldInvoice.getLastError());
        assertFalse(oldAccount.isEnabled());
        assertFalse(targetLink.isReconcilePending());
        verify(invoiceOrderRepository).saveAll(List.of(movedItem));
        verify(accountRepository).save(oldAccount);
        var moveLocks = inOrder(
                invoiceOrderRepository,
                orderAggregateMutationLockService,
                accountRepository,
                invoiceRepository
        );
        moveLocks.verify(invoiceOrderRepository)
                .findMovableOpenBindingsForCompany(eq(3041L), eq(57L), any());
        moveLocks.verify(orderAggregateMutationLockService).lock(24667L);
        moveLocks.verify(orderAggregateMutationLockService).lock(24670L);
        moveLocks.verify(accountRepository).findByIdWithRelationsForUpdate(56L);
        moveLocks.verify(accountRepository).findByIdWithRelationsForUpdate(57L);
        moveLocks.verify(invoiceRepository).findByIdWithAccountForUpdate(90L);
        moveLocks.verify(invoiceRepository).findByIdWithAccountForUpdate(91L);
        moveLocks.verify(invoiceOrderRepository)
                .findMovableOpenItemsForCompany(eq(3041L), eq(57L), any());
    }

    @Test
    void pendingCompanyReconcileReclaimsExpiredLeaseAfterCrash() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        Company company = company();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setId(701L);
        link.setAccount(account);
        link.setCompany(company);
        link.setEnabled(true);
        link.setReconcilePending(true);
        link.setReconcileAttempts(3);
        link.setReconcileNextAttemptAt(LocalDateTime.now().minusMinutes(5));
        link.setReconcileLeaseToken("abandoned-lease");
        link.setReconcileLeaseUntil(LocalDateTime.now().minusMinutes(1));

        when(accountCompanyRepository.findPendingReconciliationIds(any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(701L));
        when(accountCompanyRepository.findByIdForUpdate(701L)).thenReturn(Optional.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));

        int processed = service.reconcilePendingCompanyLinks(20);

        assertEquals(1, processed);
        assertFalse(link.isReconcilePending());
        assertEquals(0, link.getReconcileAttempts());
        assertNull(link.getReconcileLeaseToken());
        assertNull(link.getReconcileLeaseUntil());
        verify(accountCompanyRepository, times(2)).findByIdForUpdate(701L);
    }

    @Test
    void pendingCompanyReconcileDefersReadyTaskRouteWithoutMovingItsItems() {
        CommonBillingAccount targetAccount = account();
        targetAccount.setEnabled(true);
        CommonBillingAccount sourceAccount = account();
        sourceAccount.setId(56L);
        sourceAccount.setEnabled(true);
        Company company = company(20L, null);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setId(703L);
        link.setAccount(targetAccount);
        link.setCompany(company);
        link.setEnabled(true);
        link.setReconcilePending(true);
        link.setReconcileNextAttemptAt(LocalDateTime.now().minusMinutes(1));

        CommonInvoice frozen = invoice(sourceAccount);
        frozen.setId(90L);
        frozen.setStatus(CommonInvoiceStatus.READY);
        frozen.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(5));
        frozen.setPaymentRouteType("MANUAL_EXTERNAL_LINK");
        frozen.setPaymentRouteManualSource(ManualPaymentSource.MANUAL_TASK);
        frozen.setPaymentRouteManualTaskId(900L);
        frozen.setPaymentRouteManualTaskGeneration(4L);
        frozen.setPaymentRouteManualTaskSourceGeneration("source-90");
        Order sourceOrder = order(24_670L);
        sourceOrder.setCompany(company);
        CommonInvoiceOrder sourceItem = item(frozen, sourceOrder);

        when(accountCompanyRepository.findPendingReconciliationIds(
                any(LocalDateTime.class), any(Pageable.class))).thenReturn(List.of(703L));
        when(accountCompanyRepository.findByIdForUpdate(703L)).thenReturn(Optional.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L))
                .thenReturn(Optional.of(link));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L))
                .thenReturn(List.of(link));
        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(targetAccount));
        when(accountRepository.findByIdWithRelations(56L)).thenReturn(Optional.of(sourceAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(targetAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(56L)).thenReturn(Optional.of(sourceAccount));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(invoiceRepository.findFrozenCompositionInvoiceIdsForCompanyReconcile(
                eq(20L), eq(1L), any())).thenReturn(List.of(90L));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any()))
                .thenReturn(List.of(binding(24_670L, 90L, 56L)));
        when(invoiceRepository.findByIdWithAccount(90L)).thenReturn(Optional.of(frozen));
        when(invoiceRepository.findByIdWithAccountForUpdate(90L)).thenReturn(Optional.of(frozen));
        when(orderAggregateMutationLockService.lock(24_670L)).thenReturn(sourceOrder);

        int processed = service.reconcilePendingCompanyLinks(20);

        assertEquals(1, processed);
        assertTrue(link.isReconcilePending());
        assertEquals(0, link.getReconcileAttempts());
        assertNull(link.getReconcileLeaseToken());
        assertNull(link.getReconcileLeaseUntil());
        assertNotNull(link.getReconcileNextAttemptAt());
        assertTrue(link.getReconcileLastError()
                .startsWith("company_reconcile_deferred_frozen_route"));
        assertSame(frozen, sourceItem.getInvoice());
        assertEquals(CommonInvoiceStatus.READY, frozen.getStatus());
        assertEquals(ManualPaymentSource.MANUAL_TASK, frozen.getPaymentRouteManualSource());
        assertEquals("source-90", frozen.getPaymentRouteManualTaskSourceGeneration());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(invoiceRepository, never()).save(any(CommonInvoice.class));
        verify(invoiceOrderRepository, never())
                .findMovableOpenItemsForCompany(any(), any(), any());
        verifyNoInteractions(taskReceiptIntegrationService);
    }

    @Test
    void pendingCompanyReconcileDisablesLinkAfterBoundedFinalFailure() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        Company company = company();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setId(702L);
        link.setAccount(account);
        link.setCompany(company);
        link.setEnabled(true);
        link.setReconcilePending(true);
        link.setReconcileAttempts(19);
        link.setReconcileNextAttemptAt(LocalDateTime.now().minusMinutes(1));

        when(accountCompanyRepository.findPendingReconciliationIds(any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(702L));
        when(accountCompanyRepository.findByIdForUpdate(702L)).thenReturn(Optional.of(link));
        when(accountRepository.findByIdWithRelations(1L)).thenThrow(new IllegalStateException("database unavailable"));

        int processed = service.reconcilePendingCompanyLinks(20);

        assertEquals(0, processed);
        assertFalse(link.isEnabled());
        assertFalse(link.isReconcilePending());
        assertNull(link.getReconcileLeaseToken());
        assertTrue(link.getReconcileLastError().startsWith("company_reconcile_failed_final"));
    }

    @Test
    void dueReminderReloadsInvoiceUnderLockBeforeSending() {
        CommonBillingAccount account = account();
        CommonInvoice candidate = invoice(account);
        candidate.setStatus(CommonInvoiceStatus.INVOICED);
        candidate.setNextReminderAt(LocalDateTime.now().minusMinutes(5));
        CommonInvoice locked = invoice(account);
        locked.setStatus(CommonInvoiceStatus.PAID);
        locked.setNextReminderAt(candidate.getNextReminderAt());

        when(invoiceRepository.findReminderCandidates(any(), any(), any())).thenReturn(List.of(candidate));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(locked));

        assertEquals(0, service.sendDueReminders(10));
        drainMessages();

        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(10L);
    }

    @Test
    void dueReminderSchedulerDoesNothingWhenOrdinaryPaymentRemindersAreDisabled() {
        when(appSettingService.getBoolean(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_REMINDER_ENABLED,
                true
        )).thenReturn(false);

        assertEquals(0, service.sendDueReminders(10));
        drainMessages();

        verify(invoiceRepository, never()).findReminderCandidates(any(), any(), any());
        verifyNoInteractions(messageSender);
    }

    @Test
    void commonInvoiceReminderDateUsesConfiguredOrdinaryPaymentInterval() {
        when(appSettingService.getInt(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_REMINDER_INTERVAL_DAYS,
                2
        )).thenReturn(7);
        LocalDateTime base = LocalDateTime.of(2026, 8, 30, 10, 15);

        LocalDateTime next = ReflectionTestUtils.invokeMethod(
                service,
                "nextAutomaticPaymentReminderAt",
                base
        );

        assertEquals(base.plusDays(7), next);
    }

    @Test
    void dueReminderPostponesWhileReviewRecoveryIsActive() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setNextReminderAt(LocalDateTime.now().minusMinutes(5));
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findReminderCandidates(any(), any(), any())).thenReturn(List.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(recoveryGateService.hasActiveRecoveryTasks(101L)).thenReturn(true);

        assertEquals(0, service.sendDueReminders(10));
        drainMessages();

        assertTrue(invoice.getLastError().contains("review_recovery_active"));
        assertNotNull(invoice.getNextReminderAt());
        verify(invoiceRepository, times(2)).save(invoice);
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void dueReminderPersistsAttentionAndDoesNotSendForLegacyDualPaymentRoute() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.REMINDER);
        invoice.setNextReminderAt(LocalDateTime.now().minusMinutes(5));
        invoice.setPaymentUrl("https://securepayments.tinkoff.ru/common-active");
        invoice.setTbankPaymentId("common-payment-117");
        invoice.setTbankOrderId("g117-active");
        Order order = order(23_824L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink manualRoute = new PaymentLink();
        manualRoute.setId(11_700L);
        manualRoute.setOrder(order);
        manualRoute.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        manualRoute.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.MANUAL_MOBILE_BANK);
        manualRoute.setAmountKopecks(100_000L);

        when(invoiceRepository.findReminderCandidates(any(), any(), any())).thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(23_824L));
        when(orderAggregateMutationLockService.lock(23_824L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(23_824L)).thenReturn(List.of(manualRoute));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        assertEquals(0, service.sendDueReminders(10));
        drainMessages();

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getNextReminderAt());
        assertTrue(invoice.getLastError().startsWith("standalone_payment_route_conflict:"));
        assertTrue(invoice.getLastError().contains("Заказ #23824"));
        assertEquals("common-payment-117", invoice.getTbankPaymentId());
        assertEquals("g117-active", invoice.getTbankOrderId());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, manualRoute.getStatus());
        verify(invoiceRepository).save(invoice);
        verify(paymentLinkRepository, never()).save(manualRoute);
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void dueReminderSynchronizesLockedConfirmedStandalonePaymentBeforeRouteValidation() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.REMINDER);
        invoice.setNextReminderAt(LocalDateTime.now().minusMinutes(5));
        Order paidOrder = order(101L);
        paidOrder.setStatus(status("Оплачено"));
        Order unpaidOrder = order(102L);
        CommonInvoiceOrder paidItem = item(invoice, paidOrder);
        CommonInvoiceOrder unpaidItem = item(invoice, unpaidOrder);
        PaymentLink confirmed = confirmedStandaloneBankPayment(501L, paidOrder, 100_000L);
        List<CommonInvoiceOrder> items = List.of(paidItem, unpaidItem);

        when(invoiceRepository.findReminderCandidates(any(), any(), any())).thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L, 102L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(paidOrder);
        when(orderAggregateMutationLockService.lock(102L)).thenReturn(unpaidOrder);
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(confirmed));
        when(paymentLinkRepository.findByOrderIdForUpdate(102L)).thenReturn(List.of());
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(items);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(paidOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(badReviewTaskService.getPayableSum(unpaidOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);

        assertEquals(0, service.sendDueReminders(10));
        drainMessages();

        assertTrue(paidItem.isPaid());
        assertFalse(paidItem.isUnpaid());
        assertEquals(confirmed.getPaidAt(), paidItem.getPaidAt());
        assertEquals("TBANK", paidItem.getPaymentMethod());
        assertEquals(501L, paidItem.getSourcePaymentLinkId());
        assertNull(confirmed.getLastError());
        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        assertEquals(100_000L, invoice.getPaidKopecks());
        assertFalse(invoice.getLastError().startsWith("standalone_payment_route_conflict:"));
        verify(invoiceOrderRepository).saveAll(List.of(paidItem));
        verify(paymentLinkRepository, never()).saveAll(any());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void manualInvoiceSendRejectsActiveReviewRecovery() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(true);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(recoveryGateService.hasActiveRecoveryTasks(101L)).thenReturn(true);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));

        assertEquals("Общий счет ждет завершения задач восстановления отзывов", exception.getReason());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void managerCannotCreateAccountForHiddenManager() {
        Manager visibleManager = manager(11L);
        Manager hiddenManager = manager(12L);
        User hiddenUser = user(112L, "hidden-manager");
        hiddenUser.setActive(true);
        Role hiddenManagerRole = new Role();
        hiddenManagerRole.setName("ROLE_MANAGER");
        hiddenUser.setRoles(List.of(hiddenManagerRole));
        hiddenManager.setUser(hiddenUser);
        authenticateManager(visibleManager);

        when(managerRepository.findById(12L)).thenReturn(Optional.of(hiddenManager));

        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Чужой общий счет",
                true,
                true,
                12L,
                null,
                List.of()
        );

        assertThrows(ResponseStatusException.class, () -> service.createAccount(request));

        verify(accountRepository, never()).save(any());
    }

    @Test
    void commonBillingAccountRejectsUnknownInactiveAndNonManagerAssignments() {
        Manager inactiveManager = manager(12L);
        User inactiveUser = user(112L, "inactive");
        inactiveUser.setActive(false);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        inactiveUser.setRoles(List.of(managerRole));
        inactiveManager.setUser(inactiveUser);

        Manager worker = manager(13L);
        User workerUser = user(113L, "worker");
        workerUser.setActive(true);
        Role workerRole = new Role();
        workerRole.setName("ROLE_WORKER");
        workerUser.setRoles(List.of(workerRole));
        worker.setUser(workerUser);

        when(managerRepository.findById(99L)).thenReturn(Optional.empty());
        when(managerRepository.findById(12L)).thenReturn(Optional.of(inactiveManager));
        when(managerRepository.findById(13L)).thenReturn(Optional.of(worker));

        for (Long managerId : List.of(99L, 12L, 13L)) {
            CommonBillingAccount target = account();
            CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                    "Общий счёт",
                    true,
                    true,
                    managerId,
                    null,
                    null
            );

            ResponseStatusException exception = assertThrows(
                    ResponseStatusException.class,
                    () -> ReflectionTestUtils.invokeMethod(service, "applyAccountRequest", target, request)
            );

            assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
            assertNull(target.getManager());
        }
    }

    @Test
    void commonBillingAccountAcceptsOnlyActiveRoleManagerAssignment() {
        Manager eligible = manager(14L);
        User managerUser = user(114L, "eligible-manager");
        managerUser.setActive(true);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        managerUser.setRoles(List.of(managerRole));
        eligible.setUser(managerUser);
        when(managerRepository.findById(14L)).thenReturn(Optional.of(eligible));
        CommonBillingAccount target = account();
        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Общий счёт",
                true,
                true,
                14L,
                null,
                null
        );

        ReflectionTestUtils.invokeMethod(service, "applyAccountRequest", target, request);

        assertSame(eligible, target.getManager());
    }

    @Test
    void existingInactiveCommonBillingManagerBlocksRouteChangeWithReassignmentHint() {
        Manager inactiveManager = manager(15L);
        User inactiveUser = user(115L, "former-manager");
        inactiveUser.setActive(false);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        inactiveUser.setRoles(List.of(managerRole));
        inactiveManager.setUser(inactiveUser);
        CommonBillingAccount account = account();
        account.setManager(inactiveManager);
        CommonInvoice invoice = invoice(account);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 19, 0));
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId())).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice.getId()))
                .thenReturn(List.of());

        var context = service.commonInvoicePaymentRouteChangeContext(invoice.getId());

        assertFalse(context.canChange());
        assertFalse(context.canReissueOwnerBank());
        assertTrue(context.blockReason().contains("неактивен"));
        assertTrue(context.blockReason().contains("Переназначьте менеджера в настройках связи"));
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void existingInactiveCommonBillingManagerDoesNotInvalidateFrozenPayableRoute() {
        Manager inactiveManager = manager(16L);
        User inactiveUser = user(116L, "former-manager");
        inactiveUser.setActive(false);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        inactiveUser.setRoles(List.of(managerRole));
        inactiveManager.setUser(inactiveUser);
        CommonBillingAccount account = account();
        account.setManager(inactiveManager);
        CommonInvoice invoice = invoice(account);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(91L);
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.of(2026, 8, 27, 19, 0));

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(
                service,
                "ensureCommonPaymentRouteSelected",
                invoice,
                100_000L
        ));

        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(invoice.getId());
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void existingInactiveCommonBillingManagerBlocksOnlyNewPaymentRouteSelection() {
        Manager inactiveManager = manager(17L);
        User inactiveUser = user(117L, "former-manager");
        inactiveUser.setActive(false);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        inactiveUser.setRoles(List.of(managerRole));
        inactiveManager.setUser(inactiveUser);
        CommonBillingAccount account = account();
        account.setManager(inactiveManager);
        CommonInvoice invoice = invoice(account);
        Order order = order(101L);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId()))
                .thenReturn(List.of(invoiceItem));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "ensureCommonPaymentRouteSelected",
                        invoice,
                        100_000L
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("Переназначьте менеджера в настройках связи"));
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void commonInvoiceWithoutManagerBlocksNewPaymentRouteSelection() {
        CommonInvoice invoice = invoice(account());
        Order order = order(101L);
        order.getCompany().setManager(null);
        CommonInvoiceOrder invoiceItem = item(invoice, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId()))
                .thenReturn(List.of(invoiceItem));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        service,
                        "ensureCommonPaymentRouteSelected",
                        invoice,
                        100_000L
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("Назначьте менеджера в настройках связи"));
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void frozenCommonInvoiceProfileSurvivesManagerProfileMappingChange() {
        CommonInvoice invoice = invoice(account());
        invoice.setPaymentRouteProfileId(91L);
        PaymentProfile frozen = paymentProfile();
        frozen.setId(91L);
        when(paymentProfileService.lockByIdForRouting(91L)).thenReturn(frozen);

        PaymentProfile resolved = ReflectionTestUtils.invokeMethod(
                service,
                "lockedCommonPaymentProfile",
                invoice
        );

        assertSame(frozen, resolved);
        verify(paymentProfileService).lockByIdForRouting(91L);
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void managerCannotCreateAccountWithHiddenCompany() {
        Manager visibleManager = manager(11L);
        Manager hiddenManager = manager(12L);
        authenticateManager(visibleManager);

        when(companyRepository.findById(22L)).thenReturn(Optional.of(company(22L, hiddenManager)));

        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Чужой общий счет",
                true,
                true,
                null,
                null,
                List.of(22L)
        );

        assertThrows(ResponseStatusException.class, () -> service.createAccount(request));

        verify(accountRepository, never()).save(any());
    }

    @Test
    void managerCannotAddHiddenCompanyToVisibleAccount() {
        Manager visibleManager = manager(11L);
        Manager hiddenManager = manager(12L);
        authenticateManager(visibleManager);
        CommonBillingAccount account = account();
        account.setManager(visibleManager);

        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(1L)).thenReturn(List.of());
        when(companyRepository.findById(22L)).thenReturn(Optional.of(company(22L, hiddenManager)));

        assertThrows(ResponseStatusException.class, () -> service.addCompany(1L, 22L));

        verify(accountCompanyRepository, never()).save(any());
    }

    @Test
    void manualReminderRespectsClientMessagesDryRun() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.sendManualReminder(10L);
        drainMessages();

        assertEquals(CommonInvoiceStatus.REMINDER, invoice.getStatus());
        assertNotNull(invoice.getLastReminderAt());
        assertEquals(null, invoice.getNextReminderAt());
        assertTrue(invoice.getLastError().contains("dry_run"));
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Напоминание");
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void sendInvoiceDryRunKeepsAlreadySentStatus() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.REMINDER);
        LocalDateTime sentAt = LocalDateTime.now().minusDays(1);
        invoice.setSentAt(sentAt);
        invoice.setNextReminderAt(LocalDateTime.now());
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.sendInvoice(10L, true);
        drainMessages();

        assertEquals(CommonInvoiceStatus.REMINDER, invoice.getStatus());
        assertEquals(sentAt, invoice.getSentAt());
        assertEquals(null, invoice.getNextReminderAt());
        assertTrue(invoice.getLastError().contains("dry_run"));
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void manualSendInvoiceDryRunMarksReadyInvoiceAsInvoiced() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.sendInvoice(10L, true);
        drainMessages();

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertEquals(null, invoice.getNextReminderAt());
        assertTrue(invoice.getLastError().contains("dry_run"));
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Выставлен счет");
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void automaticInvoiceSendUsesTrustedPathWithoutWeakeningManualVisibility() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "worker",
                        "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_WORKER"))
                )
        );
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, false));
        assertDoesNotThrow(() -> service.sendInvoiceAutomatically(10L, false));

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("dry_run"));
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void manualInvoiceRequestPersistsQueueWithoutWaitingForProvider() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        doAnswer(invocation -> {
            assertEquals("message_send_in_progress", invoice.getLastError());
            return ClientMessageSendResult.sent("test", "fixture-provider-message");
        }).when(messageSender).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());

        var response = service.sendInvoice(10L, true);
        assertEquals("QUEUED", response.delivery().status());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        verifyNoInteractions(messageSender);
        verifyNoInteractions(orderStatusTransitionService);
        drainMessages();

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Выставлен счет");
    }

    @Test
    void staleInvoiceEnvelopeSurfacesAttentionWithoutRetryingOrReplacingHistory() {
        for (String state : List.of("FAILED", "UNKNOWN", "SENDING", "QUEUED")) {
            CommonInvoice invoice = invoice(account());
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoice.setAmountKopecks(250_000L);
            invoice.setPaidKopecks(0L);
            invoice.setPaymentMessageOperationId(null);
            invoice.setLastError(null);
            var old = new PreparedCommonInvoiceMessage(10L, null, "whatsapp_vika", "group", "old 1250",
                    null, false, false, false, "invoice-message:10:old", false, null, 125_000L);
            queuedMessages.put(old.operationId(), old);
            queuedStates.put(old.operationId(), state);
            when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
            when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
            when(invoiceRepository.findUnsentActionCandidates(any(), any(), any(Pageable.class))).thenReturn(List.of(invoice));

            assertEquals(0, service.sendUnsentActionInvoices(20));

            assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
            assertTrue(invoice.getLastError().startsWith("previous_delivery_context_changed:"));
            assertTrue(invoice.getLastError().contains("1250.00 ₽"));
            assertTrue(invoice.getLastError().contains("2500.00 ₽"));
            assertEquals(250_000L, invoice.getAmountKopecks());
            assertNull(invoice.getPaymentMessageOperationId());
            assertEquals(old, queuedMessages.get(old.operationId()));
            assertEquals(state, queuedStates.get(old.operationId()));
            assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
            assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
            assertTrue(invoice.getLastError().startsWith("previous_delivery_context_changed:"));
            verify(messageQueue, never()).retryKnownUnsent(anyString());
            verify(messageQueue, never()).enqueue(any());
            verifyNoInteractions(messageSender);
        }
    }

    @Test
    void pendingInvoiceWithMatchingEnvelopeRemainsQueuedWithoutFalseAttention() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setAmountKopecks(250_000L);
        invoice.setPaidKopecks(0L);
        invoice.setPaymentMessageOperationId("invoice-message:10:current");
        var current = new PreparedCommonInvoiceMessage(10L, null, "whatsapp_vika", "group", "2500",
                null, false, false, false, invoice.getPaymentMessageOperationId(), false, null, 250_000L);
        queuedMessages.put(current.operationId(), current);
        queuedStates.put(current.operationId(), "QUEUED");
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
        when(invoiceRepository.findUnsentActionCandidates(any(), any(), any(Pageable.class))).thenReturn(List.of(invoice));
        assertEquals(0, service.sendUnsentActionInvoices(20));
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        verify(messageQueue, never()).enqueue(any());
        verifyNoInteractions(messageSender);
    }

    private CommonInvoice unstartedRecoveryInvoice() {
        var invoice = invoice(account());
        invoice.getAccount().setEnabled(true);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("previous_delivery_context_changed: 1250 -> 2500");
        invoice.setAmountKopecks(250000L);
        var order = order(101L);
        order.setSum(BigDecimal.valueOf(2500));
        order.getCompany().setGroupId("original-group");
        order.getCompany().getManager().setClientId("original-client");
        invoice.getAccount().setInvoiceCompany(order.getCompany());
        var item = item(invoice, order);
        item.setAmountKopecks(250000L);
        lenient().when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        lenient().when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(2500));
        lenient().when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        lenient().when(appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
        lenient().when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        var budget = org.mockito.Mockito.mock(com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.class);
        lenient().when(budget.previewForSender(any(), any(), any())).thenReturn(
                com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Admission.allow());
        var delivery = (CommonInvoiceDeliveryService) ReflectionTestUtils.getField(service, "invoiceDelivery");
        ReflectionTestUtils.setField(delivery, "dispatchBudget", budget);
        var old = new PreparedCommonInvoiceMessage(10L,
                new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(20L, "Компания", null, null, null),
                "original-client", "original-group", "old 1250", null, false, false, false,
                "invoice-message:10:old-recovery", false, null, 125000L);
        queuedMessages.put(old.operationId(), old);
        queuedStates.put(old.operationId(), "FAILED");
        lenient().when(messageQueue.status(old.operationId())).thenReturn(
                new com.hunt.otziv.client_messages.api.DeliveryOperation(old.operationId(), "FAILED", 5, "gateway_not_ready"));
        lenient().when(messageSender.confirmsUnsentGatewayRejection(old.operationId())).thenReturn(true);
        lenient().when(messageQueue.retireUnstarted(eq(10L), eq(old.operationId()), eq(messageSender), eq(true)))
                .thenAnswer(inv -> { queuedStates.put(old.operationId(), "SUPERSEDED"); return true; });
        return invoice;
    }

    @Test
    void recoveryPreparesCurrentAmountOnceAndPreservesOldCommandWithoutSending() {
        var invoice = unstartedRecoveryInvoice();
        var delivery = (CommonInvoiceDeliveryService) ReflectionTestUtils.getField(service, "invoiceDelivery");
        assertTrue(delivery.recoverUnstartedInvoice(10L));
        assertEquals(250000L, invoice.getAmountKopecks());
        assertEquals(0L, invoice.getPaidKopecks());
        var current = queuedMessages.get(invoice.getPaymentMessageOperationId());
        assertTrue(current.automaticRecovery());
        assertEquals(250000L, current.remainingKopecks());
        assertEquals("original-client", current.managerClientId());
        assertEquals("original-group", current.groupId());
        assertEquals("old 1250", queuedMessages.get("invoice-message:10:old-recovery").message());
        verify(messageQueue).linkRetiredReplacement(10L, "invoice-message:10:old-recovery", current.operationId());
        assertFalse(delivery.recoverUnstartedInvoice(10L));
        verify(messageQueue, times(1)).enqueue(any());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"paid", "reported", "confirmed", "sent", "route", "allocation", "operation", "paper", "account", "amount", "chat", "sender", "budget", "disabled", "receipt"})
    void recoveryLeavesIssuedPaidChangedOrUncertainInvoiceUntouched(String condition) {
        var invoice = unstartedRecoveryInvoice();
        var delivery = (CommonInvoiceDeliveryService) ReflectionTestUtils.getField(service, "invoiceDelivery");
        switch (condition) {
            case "paid" -> invoice.setPaidKopecks(1L);
            case "reported" -> invoice.setClientReportedAt(LocalDateTime.now());
            case "confirmed" -> invoice.setManualConfirmedAt(LocalDateTime.now());
            case "sent" -> invoice.setSentAt(LocalDateTime.now());
            case "route" -> invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
            case "allocation" -> invoice.setContractorAllocationId(99L);
            case "operation" -> invoice.setPaymentMessageOperationId("other-operation");
            case "paper" -> invoice.setPaperInvoiceAutomationHold(true);
            case "account" -> invoice.getAccount().setEnabled(false);
            case "amount" -> invoice.setAmountKopecks(125000L);
            case "chat" -> invoice.getAccount().getInvoiceCompany().setGroupId("changed-group");
            case "sender" -> invoice.getAccount().getInvoiceCompany().getManager().setClientId("changed-client");
            case "budget" -> {
                var budget = (com.hunt.otziv.client_messages.api.BackgroundDispatchBudget) ReflectionTestUtils.getField(delivery, "dispatchBudget");
                when(budget.previewForSender(any(), any(), any())).thenReturn(
                        new com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Admission(false, "paused", "", null));
            }
            case "disabled" -> when(appSettingService.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);
            case "receipt" -> when(messageSender.confirmsUnsentGatewayRejection("invoice-message:10:old-recovery")).thenReturn(false);
            default -> throw new AssertionError(condition);
        }
        assertFalse(delivery.recoverUnstartedInvoice(10L));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("FAILED", queuedStates.get("invoice-message:10:old-recovery"));
        verify(messageQueue, never()).enqueue(any());
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test
    void unsentPartiallyPaidInvoiceIsSentForRemainingAmountAndGetsReminderDate() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PARTIALLY_PAID);
        invoice.setSentAt(null);
        invoice.setNextReminderAt(null);
        Order paidOrder = order(101L);
        Order unpaidOrder = order(102L);
        CommonInvoiceOrder paidItem = item(invoice, paidOrder);
        paidItem.setPaid(true);
        CommonInvoiceOrder unpaidItem = item(invoice, unpaidOrder);

        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true))
                .thenReturn(true);
        when(invoiceRepository.findUnsentActionCandidates(any(), any(), any(Pageable.class)))
                .thenReturn(List.of(invoice));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L))
                .thenReturn(List.of(paidItem, unpaidItem));
        when(badReviewTaskService.getPayableSum(unpaidOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString())).thenReturn(ClientMessageSendResult.sent("test", "fixture-provider-message"));
        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);

        assertEquals(1, service.sendUnsentActionInvoices(20));
        drainMessages();

        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        assertNotNull(invoice.getSentAt());
        assertNotNull(invoice.getNextReminderAt());
        verify(messageSender).deliverWithOperationId(any(), any(), any(), messageCaptor.capture(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        String compactMessage = messageCaptor.getValue().replace(" ", "").replace("\u00A0", "");
        assertTrue(compactMessage.contains("Коплате:1000"));
        verify(orderStatusTransitionService, never())
                .changeStatusForCommonBillingOrder(101L, "Выставлен счет");
        verify(orderStatusTransitionService)
                .changeStatusForCommonBillingOrder(102L, "Выставлен счет");
    }

    @Test
    void unsentInvoiceBatchContinuesAfterOneCandidateFailsClosed() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice blocked = invoice(account);
        blocked.setStatus(CommonInvoiceStatus.READY);
        CommonInvoice healthy = invoice(account);
        healthy.setId(11L);
        healthy.setStatus(CommonInvoiceStatus.READY);
        Order healthyOrder = order(102L);
        CommonInvoiceOrder healthyItem = item(healthy, healthyOrder);

        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true))
                .thenReturn(true);
        when(invoiceRepository.findUnsentActionCandidates(any(), any(), any(Pageable.class)))
                .thenReturn(List.of(blocked, healthy));
        when(invoiceRepository.findByIdWithAccount(10L))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "LIVE route unavailable"));
        when(invoiceRepository.findByIdWithAccount(11L)).thenReturn(Optional.of(healthy));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(11L)).thenReturn(List.of(healthyItem));
        when(badReviewTaskService.getPayableSum(healthyOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString())).thenReturn(ClientMessageSendResult.sent("test", "fixture-provider-message"));

        assertEquals(1, service.sendUnsentActionInvoices(20));
        drainMessages();

        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        assertNotNull(healthy.getSentAt());
    }

    @Test
    void reminderChangesStatusOnlyForUnpaidInvoiceOrders() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PARTIALLY_PAID);
        invoice.setAmountKopecks(200_000L);
        invoice.setPaidKopecks(100_000L);
        Order paidOrder = order(101L);
        Order unpaidOrder = order(102L);
        CommonInvoiceOrder paidItem = item(invoice, paidOrder);
        paidItem.setPaid(true);
        CommonInvoiceOrder unpaidItem = item(invoice, unpaidOrder);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L))
                .thenReturn(List.of(paidItem, unpaidItem));
        when(badReviewTaskService.getPayableSum(unpaidOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString())).thenReturn(ClientMessageSendResult.sent("test", "fixture-provider-message"));

        service.sendManualReminder(10L);
        drainMessages();

        verify(orderStatusTransitionService, never())
                .changeStatusForCommonBillingOrder(101L, "Напоминание");
        verify(orderStatusTransitionService)
                .changeStatusForCommonBillingOrder(102L, "Напоминание");
    }

    @Test
    void manualSendFailureKeepsInvoiceReadyAndDoesNotChangeOrders() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.failed("no_chat", "чат не найден"));

        service.sendInvoice(10L, true);
        drainMessages();

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertEquals("UNKNOWN", queuedStates.get(invoice.getPaymentMessageOperationId()));
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(101L, "Выставлен счет");
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void failedRouteChangeMessageRetriesWithSafetyWarningEvenWhenImmediateMessagesAreDisabled() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setSentAt(null);
        invoice.setPaymentRouteType(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK);
        invoice.setPaymentRouteProfileId(2L);
        invoice.setPaymentRouteProfileCode("TOCHKA");
        invoice.setPaymentRouteProfileName("Точка Банк");
        invoice.setPaymentRouteAmountKopecks(100_000L);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(10));
        invoice.setLastError("payment_route_changed_message_pending");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(false);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.failed("gateway_not_ready", "До отправки"))
                .thenReturn(ClientMessageSendResult.sent("retry", "fixture-provider-message"));
        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);

        service.sendInvoice(10L, true);
        drainMessages();

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getSentAt());
        assertNull(invoice.getNextReminderAt());
        assertEquals("RETRYABLE", queuedStates.get(invoice.getPaymentMessageOperationId()));

        when(invoiceRepository.findPendingPaymentRouteChangeCandidates(any(), any(), any(Pageable.class)))
                .thenReturn(List.of(invoice));
        assertEquals(0, service.sendUnsentActionInvoices(20));
        queuedClaims.add(new CommonInvoiceMessageQueue.Claim(invoice.getPaymentMessageOperationId(), 10L, "RETRYABLE", 1, "retry-claim"));
        drainMessages();

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertNotNull(invoice.getSentAt());
        assertNull(invoice.getLastError());
        verify(invoiceRepository, never()).findUnsentActionCandidates(any(), any(), any(Pageable.class));
        verify(messageSender, times(2)).deliverWithOperationId(any(), any(), any(), messageCaptor.capture(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        for (String message : messageCaptor.getAllValues()) {
            assertTrue(message.contains("Способ оплаты изменён"));
            assertTrue(message.contains("Не оплачивайте по ранее отправленным реквизитам или ссылке"));
            assertEquals(1, message.split("Способ оплаты изменён", -1).length - 1);
        }
    }

    @Test
    void manualReminderFailureDoesNotFalselyMarkInvoiceReminded() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.failed("no_chat", "чат не найден"));

        service.sendManualReminder(10L);
        drainMessages();

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertNull(invoice.getLastReminderAt());
        assertNull(invoice.getNextReminderAt());
        assertEquals("UNKNOWN", queuedStates.get(invoice.getPaymentMessageOperationId()));
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(101L, "Напоминание");
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void unknownReminderOnlyReconcilesReceiptAndKeepsIdentity() {
        CommonInvoice invoice = liveMessageInvoice();
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), anyString()))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "timeout"));
        service.sendManualReminder(10L);
        String id = invoice.getPaymentMessageOperationId();
        verifyNoInteractions(messageSender);
        drainMessages();
        assertNull(invoice.getLastReminderAt());
        assertFalse(invoice.isPaymentMessageConfirmed());
        service.sendManualReminder(10L);
        drainMessages();
        assertEquals(id, invoice.getPaymentMessageOperationId());
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), any(), eq(id));
        when(messageSender.recordedOutcome(id)).thenReturn(ClientMessageSendResult.sent("WhatsApp", "receipt"));
        queuedClaims.add(new CommonInvoiceMessageQueue.Claim(id, 10L, "UNKNOWN", 1, "recovery-claim"));
        drainMessages();
        assertTrue(invoice.isPaymentMessageConfirmed());
        verify(messageSender).recordedOutcome(id);
        verifyNoMoreInteractions(messageSender);
    }

    @Test
    void nominalSuccessWithoutProviderIdDoesNotConfirmAnInvoice() {
        CommonInvoice invoice = liveMessageInvoice();
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), anyString()))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp"));
        service.sendInvoice(10L, true); drainMessages();
        assertFalse(invoice.isPaymentMessageConfirmed());
        assertEquals("UNKNOWN", queuedStates.get(invoice.getPaymentMessageOperationId()));
    }

    @Test
    void uncertainInvoiceReceiptReadCannotRearmDispatchOnAnAdmissionError() {
        CommonInvoice invoice = liveMessageInvoice();
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), anyString()))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "timeout"));
        service.sendManualReminder(10L);
        drainMessages();
        String id = invoice.getPaymentMessageOperationId();
        when(messageSender.recordedOutcome(id)).thenReturn(ClientMessageSendResult.failed("gateway_not_ready", "unavailable"));
        for (int i = 0; i < 2; i++) {
            queuedClaims.add(new CommonInvoiceMessageQueue.Claim(id, 10L, "UNKNOWN", 1, "receipt-" + i));
            drainMessages();
            assertEquals("UNKNOWN", queuedStates.get(id));
        }
        assertFalse(invoice.isPaymentMessageConfirmed());
        assertEquals(id, invoice.getPaymentMessageOperationId());
        verify(messageSender, times(1)).deliverWithOperationId(any(), any(), any(), any(), any(), eq(id));
    }

    @Test
    void uncertainInvoiceRecoversFromChatHistoryWithoutAnotherSend() {
        CommonInvoice invoice = liveMessageInvoice();
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), anyString()))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "timeout"));
        service.sendManualReminder(10L);
        drainMessages();
        String id = invoice.getPaymentMessageOperationId();
        LocalDateTime preparedAt = LocalDateTime.now().minusHours(5);
        when(messageQueue.preparedAt(id)).thenReturn(preparedAt);
        when(messageSender.recordedOutcome(id)).thenReturn(ClientMessageSendResult.failed("operation_unknown", "unknown"));
        when(messageSender.recoverRecordedOutcomeFromChat(id, preparedAt)).thenReturn(ClientMessageSendResult.sent("WhatsApp", "history-receipt"));
        queuedClaims.add(new CommonInvoiceMessageQueue.Claim(id, 10L, "UNKNOWN", 1, "history-claim"));
        drainMessages();
        assertTrue(invoice.isPaymentMessageConfirmed());
        assertEquals("SENT", queuedStates.get(id));
        verify(messageSender, times(1)).deliverWithOperationId(any(), any(), any(), any(), any(), eq(id));
    }

    @Test
    void confirmedReminderAllowsNewOccurrenceButConfirmedInvoiceReplayDoesNotSendAgain() {
        CommonInvoice invoice = liveMessageInvoice();
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), anyString()))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "fixture-provider-message"));
        service.sendInvoice(10L, true);
        drainMessages();
        String invoiceOperation = invoice.getPaymentMessageOperationId();
        LocalDateTime firstSentAt = invoice.getSentAt();
        service.sendInvoice(10L, true);
        drainMessages();
        assertEquals(firstSentAt, invoice.getSentAt());
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), any(), eq(invoiceOperation));

        service.sendManualReminder(10L);
        drainMessages();
        String firstReminder = invoice.getPaymentMessageOperationId();
        assertNotEquals(invoiceOperation, firstReminder);
        service.sendManualReminder(10L);
        drainMessages();
        assertNotEquals(firstReminder, invoice.getPaymentMessageOperationId());
        verify(messageSender, times(3)).deliverWithOperationId(any(), any(), any(), any(), any(), anyString());
    }

    @Test
    void differentMessageKindCannotReplaceUnresolvedInvoiceOperation() {
        CommonInvoice invoice = liveMessageInvoice();
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), any(), anyString()))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "timeout"));
        service.sendInvoice(10L, true);
        drainMessages();
        String unresolved = invoice.getPaymentMessageOperationId();
        assertThrows(ResponseStatusException.class, () -> service.sendManualReminder(10L));
        assertEquals(unresolved, invoice.getPaymentMessageOperationId());
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), any(), eq(unresolved));
    }

    @Test
    void lateCompletionCannotConfirmDifferentSavedOccurrence() {
        CommonInvoice invoice = liveMessageInvoice();
        CommonInvoiceDeliveryService delivery = (CommonInvoiceDeliveryService)
                ReflectionTestUtils.getField(service, "invoiceDelivery");
        var oldPrepared = delivery.preparePaymentMessage(10L, true, true, false, null, true);
        invoice.setPaymentMessageOperationId("invoice-message:10:new-occurrence");
        assertFalse(delivery.finishPaymentMessageSend(oldPrepared, ClientMessageSendResult.sent("WhatsApp", "fixture-provider-message")));
        assertFalse(invoice.isPaymentMessageConfirmed());
        assertEquals("message_send_in_progress", invoice.getLastError());
        verifyNoInteractions(messageSender);
    }

    @Test
    void automaticReminderHeldForTheBusinessWindowGivesItsAttemptBack() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setNextReminderAt(LocalDateTime.now().minusMinutes(5));
        Order order = order(101L);
        when(invoiceRepository.findReminderCandidates(any(), any(), any())).thenReturn(List.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item(invoice, order)));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        lenient().when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        lenient().when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        lenient().when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        var budget = org.mockito.Mockito.mock(com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.class);
        when(budget.reserveForSender(any(), anyString(), anyLong(),
                any(com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target.class), nullable(String.class)))
                .thenReturn(new com.hunt.otziv.client_messages.api.BackgroundDispatchBudget.Admission(
                        false, "outside_business_window", "Вне рабочего окна автоответчика", null));
        ReflectionTestUtils.setField(messageWorker, "dispatchBudget", budget);

        service.sendDueReminders(10);
        drainMessages();

        // Waiting for the window is not a send: the queue gets the claim's attempt back.
        verify(messageQueue).finish(any(), eq("RETRYABLE"), eq("outside_business_window"), eq(300), eq(true));
        assertEquals("RETRYABLE", queuedStates.get(invoice.getPaymentMessageOperationId()));
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    private CommonInvoice liveMessageInvoice() {
        CommonInvoice invoice = invoice(account());
        Order order = order(101L);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item(invoice, order)));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        lenient().when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        return invoice;
    }

    @Test
    void legacyAmbiguousSendCannotCreateANewIdentityJustBecauseItsMarkerExpired() {
        CommonInvoiceInitializationService initialization = (CommonInvoiceInitializationService)
                ReflectionTestUtils.getField(service, "invoiceInitialization");
        for (String marker : List.of("message_send_in_progress", "payment_route_changed_message_in_progress",
                "message_send_stale: old timeout", "operation_unknown: timeout", "send_exception: no receipt",
                "payment_route_changed_message_retry:stale: old timeout",
                "payment_route_changed_message_retry:operation_unknown: timeout")) {
            CommonInvoice invoice = invoice(account());
            invoice.setStatus(CommonInvoiceStatus.READY);
            invoice.setLastError(marker);
            invoice.setUpdatedAt(LocalDateTime.now().minusHours(3));
            when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
            // Simulate a preceding read/route operation running the shared stale recovery.
            initialization.recoverStaleOperationInProgress(invoice);
            assertEquals(marker, invoice.getLastError());
            ResponseStatusException refusal = assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
            assertTrue(refusal.getReason().contains("Историческая отправка"));
            assertNull(invoice.getPaymentMessageOperationId());
        }
        verifyNoInteractions(messageSender);
    }

    @Test
    void sendInvoiceRecoversStaleMessageSendMarker() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setLastError("message_send_in_progress");
        invoice.setPaymentMessageOperationId("invoice-message:10:stale-attempt");
        invoice.setPaymentMessageOperationKind("INVOICE");
        invoice.setUpdatedAt(LocalDateTime.now().minusMinutes(31));
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
        when(messageSender.deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString())).thenReturn(ClientMessageSendResult.sent("test", "fixture-provider-message"));

        service.sendInvoice(10L, true);
        drainMessages();

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        verify(messageSender).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void sendInvoiceMovesInvoiceToAttentionWhenAmountCannotBeCalculated() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenThrow(new RuntimeException("bad tasks down"));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("amount_calc_failed"));
        verify(messageSender, never()).deliverWithOperationId(any(), any(), any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString());
        verify(tbankClient, never()).init(any(), any());
    }

    @Test
    void attachOrderMovesInvoiceToAttentionWhenAmountCannotBeCalculated() {
        CommonBillingAccount account = account();
        account.setEnabled(true);
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        Order order = order(101L);

        when(orderRepository.findCompanyIdByOrderId(101L)).thenReturn(Optional.of(20L));
        when(invoiceOrderRepository.findByOrder_IdAndActiveMembershipTrue(101L)).thenReturn(Optional.empty());
        when(invoiceOrderRepository.findMembershipByOrderIdForRead(101L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.findEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(20L)).thenReturn(List.of(link));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findCurrentForAccount(any(), any(), any())).thenReturn(List.of());
        when(badReviewTaskService.getPayableSum(order)).thenThrow(new RuntimeException("bad tasks down"));
        CommonInvoice[] createdInvoice = new CommonInvoice[1];
        doAnswer(invocation -> {
            CommonInvoice saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(99L);
            }
            createdInvoice[0] = saved;
            return saved;
        }).when(invoiceRepository).save(any(CommonInvoice.class));
        doAnswer(invocation -> invocation.getArgument(0))
                .when(invoiceOrderRepository).save(any(CommonInvoiceOrder.class));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(99L)).thenAnswer(invocation -> {
            CommonInvoiceOrder item = new CommonInvoiceOrder();
            item.setInvoice(createdInvoice[0]);
            item.setOrder(order);
            item.setAmountKopecks(0);
            return List.of(item);
        });

        assertTrue(service.attachOrderIfNeeded(order));

        CommonInvoice invoice = createdInvoice[0];
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("amount_calc_failed"));
        ArgumentCaptor<CommonInvoiceOrder> itemCaptor = ArgumentCaptor.forClass(CommonInvoiceOrder.class);
        verify(invoiceOrderRepository).save(itemCaptor.capture());
        assertEquals(0, itemCaptor.getValue().getAmountKopecks());
    }

    @Test
    void refreshLinkedOrderAmountMovesInvoiceToAttentionWhenAmountCannotBeCalculated() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenThrow(new RuntimeException("bad tasks down"));

        assertTrue(service.refreshLinkedOrderAmount(101L));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("amount_calc_failed"));
        verify(invoiceOrderRepository, never()).save(item);
    }

    @Test
    void refreshDoesNotRewriteDeliveredCommonInvoiceAmount() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setSentAt(LocalDateTime.of(2026, 8, 7, 10, 0));
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));

        assertTrue(service.refreshLinkedOrderAmount(101L));

        assertEquals(100_000L, item.getAmountKopecks());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payable_change_requires_supplement:"));
        verify(invoiceOrderRepository, never()).save(item);
    }

    @Test
    void recreatedReviewsWithTheSameSumDoNotFlagADeliveredInvoice() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setSentAt(LocalDateTime.of(2026, 8, 7, 10, 0));
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        assertTrue(service.refreshLinkedOrderAmount(101L));

        assertEquals(CommonInvoiceStatus.INVOICED, invoice.getStatus());
        assertNull(invoice.getLastError());
    }

    @Test
    void reviewEditOnRestoredOrdersLeavesTheArchivedCycleAlone() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.ARCHIVED);
        invoice.setCloseReason("MANUAL_ARCHIVE");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));

        assertTrue(service.refreshLinkedOrderAmount(101L));

        assertEquals(CommonInvoiceStatus.ARCHIVED, invoice.getStatus());
        assertNull(invoice.getPreviousStatus());
        verify(invoiceRepository, never()).save(invoice);
    }

    @Test
    void secondPayableChangeKeepsTheFirstAttentionReason() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setPreviousStatus("INVOICED");
        invoice.setSentAt(LocalDateTime.of(2026, 8, 7, 10, 0));
        invoice.setLastError("payable_change_requires_supplement: source_invoice=10;order=101;previous=INVOICED");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1500));

        assertTrue(service.refreshLinkedOrderAmount(101L));

        assertEquals("INVOICED", invoice.getPreviousStatus());
        assertTrue(invoice.getLastError().endsWith("previous=INVOICED"));
    }

    @Test
    void archivedCycleRevivedByItsOrdersIsReturnableOnlyWithoutMoneyOrDeliveryEvidence() {
        CommonInvoiceArchiveWorkflow archive = (CommonInvoiceArchiveWorkflow)
                ReflectionTestUtils.getField(service, "invoiceArchiveWorkflow");
        ReflectionTestUtils.setField(archive, "paymentRefRepository", paymentRefRepository);
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setPreviousStatus("NEEDS_ATTENTION");
        invoice.setLastError("payable_change_requires_supplement: source_invoice=10;order=101;previous=ARCHIVED");
        invoice.setCloseReason("MANUAL_ARCHIVE");
        invoice.setClosedAt(LocalDateTime.of(2026, 9, 1, 23, 30));
        Order order = order(101L);
        order.setStatus(status("На проверке"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);
        when(paymentRefRepository.existsByInvoice_Id(invoice.getId())).thenReturn(false);

        assertTrue(service.archivedCycleRevivedByOrders(invoice, List.of(item)));

        invoice.setSentAt(LocalDateTime.of(2026, 9, 1, 10, 0));
        assertFalse(service.archivedCycleRevivedByOrders(invoice, List.of(item)));
        invoice.setSentAt(null);
        invoice.setPaidKopecks(1);
        assertFalse(service.archivedCycleRevivedByOrders(invoice, List.of(item)));
        invoice.setPaidKopecks(0);
        order.setStatus(status("Архив"));
        assertFalse(service.archivedCycleRevivedByOrders(invoice, List.of(item)));
        order.setStatus(status("На проверке"));
        when(paymentRefRepository.existsByInvoice_Id(invoice.getId())).thenReturn(true);
        assertFalse(service.archivedCycleRevivedByOrders(invoice, List.of(item)));
        invoice.setCloseReason(null);
        assertFalse(service.archivedCycleRevivedByOrders(invoice, List.of(item)));
    }

    @Test
    void unpaidCommonInvoiceLocksCurrentCycleForRepricing() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setUnpaid(true);
        stubLockedInvoice(invoice, item, order);

        assertEquals(
                CommonPayableChangeDisposition.REPRICE_UNPAID,
                service.prepareLinkedOrderPayableChange(101L)
        );

        assertEquals(CommonInvoiceStatus.UNPAID, invoice.getStatus());
        assertEquals(100_000L, item.getAmountKopecks());
        verify(invoiceRepository, never()).save(invoice);
    }

    @Test
    void unsafeUnpaidMembershipFailsClosedWithoutStandaloneCycle() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setUnpaid(false);
        stubLockedInvoice(invoice, item, order);

        assertTrue(service.repriceBadReviewInvoice(101L, 77L));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals(CommonInvoiceStatus.UNPAID.name(), invoice.getPreviousStatus());
        assertTrue(invoice.getLastError().startsWith("bad_review_supplement_required:"));
        assertTrue(invoice.getLastError().contains("task=77"));
        assertEquals(100_000L, item.getAmountKopecks());
    }

    @Test
    void repeatedBadReviewsUpdateOneInvoiceAndKeepItsPublicTokenAndMembership() {
        CommonInvoice current = invoice(account());
        current.setStatus(CommonInvoiceStatus.UNPAID);
        current.setTitle("Общий счёт");
        current.setToken("original-public-link");
        Order order = order(101L);
        order.setStatus(status("Не оплачено"));
        CommonInvoiceOrder position = item(current, order);
        position.setActiveMembership(true);
        position.setUnpaid(true);
        stubLockedInvoice(current, position, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(position));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1200), BigDecimal.valueOf(1400), BigDecimal.valueOf(1400));

        assertTrue(service.repriceBadReviewInvoice(101L, 77L));
        assertEquals(120_000L, current.getAmountKopecks());
        assertTrue(service.repriceBadReviewInvoice(101L, 78L));
        assertTrue(service.repriceBadReviewInvoice(101L, 78L));
        assertEquals(2L, current.getBadReviewRevision());
        assertTrue(current.isBadReviewNoticePending());
        assertEquals(140_000L, position.getAmountKopecks());
        assertTrue(position.isActiveMembership());
        assertEquals(CommonInvoiceStatus.UNPAID, current.getStatus());
        assertEquals("original-public-link", current.getToken());
        assertEquals("Общий счёт", current.getTitle());
        verify(invoiceRepository, never()).save(argThat(other -> other != current));
    }

    private CommonInvoice deliveredBadReviewSuccessor(CommonBillingAccount account) {
        CommonInvoice delivered = invoice(account);
        delivered.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        delivered.setStatus(CommonInvoiceStatus.INVOICED);
        delivered.setSentAt(LocalDateTime.now().minusDays(2));
        delivered.setNextReminderAt(LocalDateTime.now().plusDays(1));
        return delivered;
    }

    @Test
    void bankClosureResumesLatestOfTwoBadReviewsWithoutReplacingTheInvoiceOrPayingTwice() {
        var invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        invoice.setToken("stable-public-token");
        invoice.setPaymentRouteType("BANK_LINK");
        invoice.setPaymentRouteProfileId(1L);
        invoice.setPaymentRouteAmountKopecks(100000L);
        invoice.setTbankPaymentId("bank-1");
        var order = order(101L);
        var item = item(invoice, order);
        item.setUnpaid(true);
        item.setActiveMembership(true);
        stubLockedInvoice(invoice, item, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId())).thenReturn(List.of(item));
        var ref = paymentRef(43L, invoice, "CURRENT", "bank-order-1", "bank-1", "merchant-1", 100000L);
        ref.setPaymentProfileId(1L);
        when(paymentRefRepository.findByInvoiceIdForUpdate(invoice.getId())).thenReturn(List.of(ref));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1200), BigDecimal.valueOf(1400));
        service.repriceBadReviewInvoice(101L, 11L);
        var observed = badReviewBank.claim(invoice.getId());
        assertNotNull(observed);
        service.repriceBadReviewInvoice(101L, 12L);
        assertEquals(140000L, invoice.getAmountKopecks());
        assertEquals(100000L, ref.getAmountKopecks());
        assertFalse(invoice.isBadReviewNoticePending());
        var closed = new com.hunt.otziv.payments.api.UnpaidBankObservation.Result(
                com.hunt.otziv.payments.api.UnpaidBankObservation.Outcome.CLOSED, "DEADLINE_EXPIRED");
        badReviewBank.finish(observed, closed);
        badReviewBank.finish(observed, closed);
        assertEquals("stable-public-token", invoice.getToken());
        assertEquals(140000L, invoice.getAmountKopecks());
        assertEquals(0L, invoice.getPaidKopecks());
        assertEquals(CommonInvoiceStatus.UNPAID, invoice.getStatus());
        assertNull(invoice.getBadReviewBankRefId());
        assertTrue(invoice.isBadReviewNoticePending());
        assertEquals(1L, invoice.getBadReviewRevision());
    }

    @Test
    void nextBadReviewKeepsTheDeliveredSuccessorAndQueuesTheNewAmount() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice delivered = deliveredBadReviewSuccessor(account);
        Order order = order(101L);
        order.setStatus(status("Не оплачено"));
        CommonInvoiceOrder item = item(delivered, order);
        item.setActiveMembership(true);
        stubLockedInvoice(delivered, item, order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1500));
        assertTrue(service.repriceBadReviewInvoice(101L, 78L));

        assertEquals(CommonInvoiceStatus.UNPAID, delivered.getStatus());
        assertNull(delivered.getNextReminderAt());
        assertTrue(item.isActiveMembership());
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Не оплачено");
        assertEquals(150_000L, delivered.getAmountKopecks());
        assertTrue(delivered.isBadReviewNoticePending());
        verify(invoiceRepository, never()).save(argThat(other -> other != delivered));
        assertEquals("Не оплачено", order.getStatus().getTitle());
    }

    @Test
    void deliveredSuccessorWithAReportedPaymentStaysForManualReview() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice delivered = deliveredBadReviewSuccessor(account);
        delivered.setClientReportedAt(LocalDateTime.now().minusHours(1));
        Order order = order(101L);
        CommonInvoiceOrder item = item(delivered, order);
        item.setActiveMembership(true);
        stubLockedInvoice(delivered, item, order);

        assertTrue(service.repriceBadReviewInvoice(101L, 78L));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, delivered.getStatus());
        assertTrue(delivered.getLastError().startsWith("bad_review_supplement_required:"));
        assertTrue(item.isActiveMembership());
        verify(orderStatusTransitionService, never()).changeStatusForCommonBillingOrder(any(), any());
    }

    @Test
    void bothUnsentAndDeliveredSuccessorsUseTheSameRepricingPath() {
        CommonBillingAccount account = account();
        CommonInvoice successor = invoice(account);
        successor.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        successor.setStatus(CommonInvoiceStatus.READY);
        Order order = order(101L);
        CommonInvoiceOrder item = item(successor, order);
        item.setActiveMembership(true);
        stubLockedInvoice(successor, item, order);

        assertEquals(CommonPayableChangeDisposition.REPRICE_UNPAID, service.prepareLinkedOrderPayableChange(101L));

        successor.setStatus(CommonInvoiceStatus.INVOICED);
        successor.setSentAt(LocalDateTime.now().minusHours(3));
        assertEquals(CommonPayableChangeDisposition.REPRICE_UNPAID, service.prepareLinkedOrderPayableChange(101L));
    }

    @Test
    void successorPositionsKeepTheirUnpaidOrdersWhenTheInvoiceIsPromoted() {
        CommonBillingAccount account = account();
        CommonInvoice successor = invoice(account);
        successor.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        Order order = order(101L);
        order.setStatus(status("Не оплачено"));
        CommonInvoiceOrder item = item(successor, order);
        CommonInvoiceSettlementService settlement =
                (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");

        settlement.markInvoiceOrdersPublished(List.of(item));

        assertEquals("Не оплачено", order.getStatus().getTitle());
        verify(orderRepository, never()).save(order);
    }

    private CommonInvoiceArchiveWorkflow archiveWorkflow() {
        return (CommonInvoiceArchiveWorkflow) ReflectionTestUtils.getField(service, "invoiceArchiveWorkflow");
    }

    private CommonInvoice unpaidWithPositions(CommonInvoiceOrder... positions) {
        CommonInvoice unpaid = invoice(account());
        unpaid.setStatus(CommonInvoiceStatus.UNPAID);
        when(invoiceRepository.findById(10L)).thenReturn(Optional.of(unpaid));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(positions));
        return unpaid;
    }

    private CommonInvoiceOrder unpaidPosition(long orderId, boolean active) {
        CommonInvoiceOrder position = item(invoice(account()), order(orderId));
        position.setActiveMembership(active);
        position.setUnpaid(true);
        return position;
    }

    private BadReviewTaskSummary tasks(int pending, int done) {
        return new BadReviewTaskSummary(pending + done, pending, done, 0, BigDecimal.valueOf(200L * done), BigDecimal.valueOf(200L * pending));
    }

    @Test
    void unpaidInvoiceNeedsNoManagerWhileItsBadReviewsRunOnSchedule() {
        unpaidWithPositions(unpaidPosition(101L, true));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L))).thenReturn(Map.of(101L, tasks(11, 1)));
        when(badReviewTaskService.countOverdueTasks(eq(List.of(101L)), any())).thenReturn(0L);

        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).isEmpty());
    }

    @Test
    void repricedInvoiceWhoseNewAmountDoesNotReachTheClientForADayNeedsTheManager() {
        CommonInvoice unpaid = unpaidWithPositions(unpaidPosition(101L, true));
        unpaid.setBadReviewPayable(true);
        unpaid.setBadReviewNoticePending(true);
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L))).thenReturn(Map.of(101L, tasks(11, 1)));
        when(badReviewTaskService.countOverdueTasks(eq(List.of(101L)), any())).thenReturn(0L);

        // The scheduler is still inside its day of retries.
        unpaid.setUpdatedAt(LocalDateTime.now().minusHours(3));
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).isEmpty());

        unpaid.setUpdatedAt(LocalDateTime.now().minusHours(30));
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).orElseThrow().contains("не уходит клиенту больше суток"));

        // A queued message is on its way: the queue reports its own outcome.
        unpaid.setPaymentMessageOperationId("bad-review-invoice:10:1");
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).isEmpty());

        // The notice was delivered: the cycle runs on.
        unpaid.setPaymentMessageOperationId(null);
        unpaid.setBadReviewNoticePending(false);
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).isEmpty());
    }

    @Test
    void backgroundFailureKeepsARefusalTextAndHidesOtherMessagesInTheLog() {
        assertEquals("409 Повторный маршрут общего счета требует явной сверки старой попытки",
                CommonInvoiceDeliveryService.failureReason(new ResponseStatusException(HttpStatus.CONFLICT,
                        "Повторный маршрут общего счета требует явной сверки старой попытки")));
        assertEquals("423", CommonInvoiceDeliveryService.failureReason(new ResponseStatusException(HttpStatus.LOCKED)));
        assertEquals("IllegalStateException",
                CommonInvoiceDeliveryService.failureReason(new IllegalStateException("Клиент Иванов +79990000000")));
    }

    @Test
    void overdueBadReviewsBringTheUnpaidInvoiceBack() {
        unpaidWithPositions(unpaidPosition(101L, true));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L))).thenReturn(Map.of(101L, tasks(11, 1)));
        when(badReviewTaskService.countOverdueTasks(eq(List.of(101L)), any())).thenReturn(2L);

        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).orElseThrow().contains("просрочены: 2"));
    }

    @Test
    void unpaidInvoiceWithoutBadReviewsOrWithTheCycleFinishedNeedsTheManager() {
        unpaidWithPositions(unpaidPosition(101L, true));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L))).thenReturn(Map.of());
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).orElseThrow().contains("не созданы"));

        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L))).thenReturn(Map.of(101L, tasks(0, 12)));
        when(badReviewTaskService.countOverdueTasks(eq(List.of(101L)), any())).thenReturn(0L);
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).orElseThrow().contains("«Бан»"));
    }

    @Test
    void supersededUnpaidInvoiceReturnsOnlyWhenTheNewAmountDidNotReachTheClient() {
        unpaidWithPositions(unpaidPosition(101L, false));
        CommonInvoice successor = invoice(account());
        successor.setId(11L);
        successor.setInvoicePurpose("BAD_REVIEW_SUCCESSOR");
        successor.setStatus(CommonInvoiceStatus.READY);
        successor.setCreatedAt(LocalDateTime.now().minusHours(3));
        when(invoiceRepository.findFirstBySupersedesInvoice_IdOrderByIdDesc(10L)).thenReturn(Optional.of(successor));

        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).isEmpty());

        successor.setCreatedAt(LocalDateTime.now().minusHours(30));
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).orElseThrow().contains("не отправлен клиенту больше суток"));

        successor.setStatus(CommonInvoiceStatus.INVOICED);
        successor.setSentAt(LocalDateTime.now().minusHours(29));
        assertTrue(archiveWorkflow().attention(10L, LocalDateTime.now()).isEmpty());
        verifyNoInteractions(badReviewTaskService);
    }

    @Test
    void attentionInvoiceRejectsNormalAndPositionActions() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        assertThrows(ResponseStatusException.class, () -> service.sendInvoice(10L, true));
        assertThrows(ResponseStatusException.class, () -> service.sendManualReminder(10L));
        assertThrows(ResponseStatusException.class, () -> service.markPaid(10L));
        assertThrows(ResponseStatusException.class, () -> service.markUnpaid(10L));
        assertThrows(ResponseStatusException.class, () -> service.markOrderPaid(10L, 101L));
        assertThrows(ResponseStatusException.class, () -> service.detachOrder(10L, 101L));
    }

    @Test
    void retryAttentionClosesInvoiceAfterIssueIsFixed() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("next_order_failed");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        List<CommonInvoiceOrder> items = List.of(item);

        invoice.setAmountKopecks(100_000L);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.retryAttention(10L);

        assertTrue(item.isPaid());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        verify(orderTransactionService).handlePaymentStatus(order, false);
        verify(nextOrderRequestService).openForPaidOrder(order);
    }

    @Test
    void retryAttentionRejectsLateArchivedPaymentConflict() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        assertThrows(ResponseStatusException.class, () -> service.retryAttention(10L));
        assertFalse(item.isPaid());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void genericResolutionCannotHideAnUnreconciledPreviousDelivery() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("previous_delivery_context_changed: old 1250 current 2500");
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        var failure = assertThrows(ResponseStatusException.class, () -> service.resolveAttention(10L));
        assertTrue(failure.getReason().contains("прежнюю операцию"));
        assertThrows(ResponseStatusException.class, () -> service.retryAttention(10L));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        verifyNoInteractions(messageSender);
    }

    @Test
    void resolveAttentionRejectsLateArchivedPaymentConflict() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());

        assertThrows(ResponseStatusException.class, () -> service.resolveAttention(10L));
    }

    @Test
    void resolveAttentionDoesNotDropRecordedFullPaymentWhenOrderStillOpen() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("close_failed: платеж получен, но заказы не закрылись: 101");
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        assertThrows(ResponseStatusException.class, () -> service.resolveAttention(10L));
        assertEquals(100_000L, invoice.getPaidKopecks());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
    }

    @Test
    void invoiceRefreshPreservesRecordedFullAttentionPayment() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("close_failed: платеж получен, но заказы не закрылись: 101");
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.invoice(10L);

        assertEquals(100_000L, invoice.getPaidKopecks());
        assertEquals(0L, invoice.getAmountKopecks() - invoice.getPaidKopecks());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
    }

    @Test
    void resolveAttentionClearsNextOrderFailureAfterManualCheckWhenItemsArePaid() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("next_order_failed: платеж закрыт, но следующие заказы не создались: Компания #101");
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setPaid(true);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.resolveAttention(10L);

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
    }

    @Test
    void completePublishedOrderDoesNotUnlockAttentionInvoice() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        OrderStatus waitingStatus = status("Ожидает общего счета");
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(orderStatusService.getOrderStatusByTitle("Ожидает общего счета")).thenReturn(waitingStatus);

        assertTrue(service.completePublishedOrderIntoCommonInvoice(order));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals(waitingStatus, order.getStatus());
        assertFalse(item.isPaid());
        verify(orderRepository).save(order);
        verify(invoiceOrderRepository, never()).save(item);
        verify(invoiceRepository, never()).save(invoice);
    }

    @Test
    void completePublishedOrderIgnoresArchivedCommonInvoiceMembership() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.ARCHIVED);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));

        assertFalse(service.completePublishedOrderIntoCommonInvoice(order));
        assertEquals("Публикация", order.getStatus().getTitle());
        assertFalse(item.isPaid());
        verify(orderRepository, never()).save(order);
        verify(invoiceOrderRepository, never()).save(item);
        verify(invoiceRepository, never()).save(invoice);
    }

    @Test
    void completePublishedOrderWaitsThenPublishesAllOrdersWhenInvoiceIsReady() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        OrderStatus waitingStatus = status("Ожидает общего счета");
        OrderStatus publicStatus = status("Опубликовано");
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderStatusService.getOrderStatusByTitle("Ожидает общего счета")).thenReturn(waitingStatus);
        when(orderStatusService.getOrderStatusByTitle("Опубликовано")).thenReturn(publicStatus);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        assertTrue(service.completePublishedOrderIntoCommonInvoice(order));

        assertTrue(item.isReady());
        assertEquals(100_000L, item.getAmountKopecks());
        assertEquals(publicStatus, order.getStatus());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("auto_send_disabled"));
        verify(orderRepository, times(2)).save(order);
        verify(invoiceOrderRepository).save(item);
    }

    @Test
    void applyLatePaymentDistributesConfirmedArchivedPaymentByWholeOrders() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        Order thirdOrder = order(103L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        CommonInvoiceOrder thirdItem = item(invoice, thirdOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem, thirdItem);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setStatus("CONFIRMED");
        ref.setAmountKopecks(200_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED")).thenReturn(List.of(ref));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(firstOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(badReviewTaskService.getPayableSum(secondOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(badReviewTaskService.getPayableSum(thirdOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.applyLatePayment(10L);

        assertTrue(firstItem.isPaid());
        assertTrue(secondItem.isPaid());
        assertFalse(thirdItem.isPaid());
        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        assertEquals("APPLIED", ref.getStatus());
        verify(orderTransactionService).handlePaymentStatus(firstOrder, false);
        verify(orderTransactionService).handlePaymentStatus(secondOrder, false);
        verify(orderTransactionService, never()).handlePaymentStatus(thirdOrder, false);
    }

    @Test
    void applyLatePaymentRecognizesConfirmedTochkaAttentionAndKeepsProviderAttribution() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_payment_tochka: оплачена старая ссылка");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        ref.setStatus("CONFIRMED");
        ref.setReason("late_tochka_payment_after_terminal_invoice:webhook");
        ref.setAmountKopecks(100_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED"))
                .thenReturn(List.of(ref));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.applyLatePayment(10L);

        assertTrue(item.isPaid());
        assertEquals("TOCHKA", item.getPaymentMethod());
        assertEquals("TOCHKA", invoice.getPaymentMethod());
        assertEquals("APPLIED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
    }

    @Test
    void applyLatePaymentUsesMixedAttributionWhenConfirmedAttemptsComeFromBothBanks() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_payment_provider: подтверждены две старые ссылки");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef tbankRef = new CommonInvoicePaymentRef();
        tbankRef.setInvoice(invoice);
        tbankRef.setProvider(PaymentProfile.PROVIDER_TBANK);
        tbankRef.setStatus("CONFIRMED");
        tbankRef.setAmountKopecks(50_000L);
        CommonInvoicePaymentRef tochkaRef = new CommonInvoicePaymentRef();
        tochkaRef.setInvoice(invoice);
        tochkaRef.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        tochkaRef.setStatus("CONFIRMED");
        tochkaRef.setAmountKopecks(50_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED"))
                .thenReturn(List.of(tbankRef, tochkaRef));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.applyLatePayment(10L);

        assertEquals("MIXED", item.getPaymentMethod());
        assertEquals("MIXED", invoice.getPaymentMethod());
        assertEquals("APPLIED", tbankRef.getStatus());
        assertEquals("APPLIED", tochkaRef.getStatus());
    }

    @Test
    void cancelPendingTochkaAttemptIsNotExposedAsLateConfirmedPayment() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tochka_payment: закрытый счёт ожидает отмены старой ссылки");
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.applyLatePayment(10L)
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("нет позднего банковского платежа"));
        verify(paymentRefRepository, never())
                .findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED");
    }

    @Test
    void applyLatePaymentDoesNotSubtractManuallyPaidItemsFromArchivedPayment() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");
        Order manuallyPaidOrder = order(101L);
        manuallyPaidOrder.setStatus(status("Оплачено"));
        Order unpaidOrder = order(102L);
        CommonInvoiceOrder manuallyPaidItem = item(invoice, manuallyPaidOrder);
        manuallyPaidItem.setPaid(true);
        CommonInvoiceOrder unpaidItem = item(invoice, unpaidOrder);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setStatus("CONFIRMED");
        ref.setAmountKopecks(100_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED")).thenReturn(List.of(ref));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(manuallyPaidItem, unpaidItem));
        when(badReviewTaskService.getPayableSum(unpaidOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.applyLatePayment(10L);

        assertTrue(unpaidItem.isPaid());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        assertEquals("APPLIED", ref.getStatus());
        verify(orderTransactionService).handlePaymentStatus(unpaidOrder, false);
        verify(orderTransactionService, never()).handlePaymentStatus(manuallyPaidOrder, false);
    }

    @Test
    void applyLatePaymentCloseFailureEscapesForWholeTransactionRollback() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");
        Order firstOrder = order(101L);
        Order secondOrder = order(102L);
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setStatus("CONFIRMED");
        ref.setAmountKopecks(200_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED")).thenReturn(List.of(ref));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getPayableSum(firstOrder)).thenReturn(BigDecimal.valueOf(1000));
        when(badReviewTaskService.getPayableSum(secondOrder)).thenReturn(BigDecimal.valueOf(1000));
        doAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            if (Long.valueOf(102L).equals(order.getId())) {
                throw new RuntimeException("zp");
            }
            return false;
        }).when(orderTransactionService).handlePaymentStatus(any(Order.class), anyBoolean());
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.applyLatePayment(10L)
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("Все изменения отменены"));
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(orderTransactionService).handlePaymentStatus(firstOrder, false);
        verify(orderTransactionService).handlePaymentStatus(secondOrder, false);
    }

    @Test
    void retryAttentionRejectsLatePaymentRecoveryStates() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_payment_unallocated: остаток позднего платежа 500 руб.");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));

        assertThrows(ResponseStatusException.class, () -> service.retryAttention(10L));
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void confirmedCurrentWebhookBeforeAllOrdersReadyStoresPrepaymentWithoutClosingOrders() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/current");
        CommonInvoicePaymentRef currentRef = paymentRef(
                44L,
                invoice,
                "CURRENT",
                "old-order",
                "old-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(currentRef.getId(), currentRef);
        Order order = order(101L);
        order.setStatus(status("Публикация"));
        order.setAmount(2);
        order.setCounter(1);
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("Amount", "100000");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository, atLeastOnce()).save(captor.capture());
        CommonInvoicePaymentRef ref = captor.getAllValues().getLast();
        assertEquals("PREPAID", ref.getStatus());
        assertEquals("prepaid_waiting_common_invoice_ready", ref.getReason());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getPaymentUrl());
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void paymentIdOnlyConfirmedWebhookUsesDurableCurrentAnchor() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setTbankOrderId("current-order");
        invoice.setTbankPaymentId("payment-only");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/current");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef currentRef = paymentRef(
                46L,
                invoice,
                "CURRENT",
                "current-order",
                "payment-only",
                "terminal",
                100_000L
        );
        paymentRefStore.put(currentRef.getId(), currentRef);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.remove("OrderId");
        payload.put("PaymentId", "payment-only");

        when(invoiceRepository.findIdsByTbankPaymentId("payment-only")).thenReturn(List.of(10L));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);
        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertNull(invoice.getTbankPaymentId());
        assertEquals("CONFIRMED", currentRef.getStatus());
        verify(orderTransactionService).handlePaymentStatus(order, false);
    }

    @Test
    void terminalWebhookWithoutPaymentIdIsRejectedBeforeMutation() {
        Map<String, String> payload = confirmedWebhookPayload();
        payload.remove("PaymentId");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.handleTbankWebhook(payload)
        );

        assertEquals(400, error.getStatusCode().value());
        verify(invoiceRepository, never()).save(any());
        verify(paymentRefRepository, never()).save(any());
    }

    @Test
    void inconsistentSignedTbankConfirmationCannotPayCommonInvoice() throws Exception {
        Map<String, String> valid = confirmedWebhookPayload();
        PaymentProfile profile = paymentProfile();
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        when(tokenSigner.matches(any(), eq("password"), eq("token"))).thenReturn(true);

        for (Map.Entry<String, String> invalid : Map.of(
                "Success", "false", "ErrorCode", "5", "Amount", "0", "PaymentId", " ").entrySet()) {
            Map<String, String> payload = new LinkedHashMap<>(valid);
            payload.put(invalid.getKey(), invalid.getValue());
            assertThrows(ResponseStatusException.class,
                    () -> service.handleTbankWebhook(payload), invalid.getKey());
        }

        verify(invoiceRepository, never()).save(any());
        verify(paymentRefRepository, never()).save(any());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void delayedAuthorizedWebhookCannotDowngradeRefLoadedBeforePaidInvoiceLock() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setAmountKopecks(100_000L);
        CommonInvoicePaymentRef ref = paymentRef(203L, invoice, "CURRENT",
                "old-order", "old-payment", "terminal", 100_000L);
        paymentRefStore.put(ref.getId(), ref);
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("Status", "AUTHORIZED");
        PaymentProfile profile = paymentProfile();
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);
        doAnswer(invocation -> {
            if (invocation.getArgument(0) == invoice) {
                // A confirmation committed while this callback waited for the
                // invoice lock; refresh must expose the paid invoice too.
                invoice.setStatus(CommonInvoiceStatus.PAID);
                invoice.setPaidKopecks(100_000L);
            } else if (invocation.getArgument(0) == ref) {
                // Another transaction completed while this callback waited for
                // the invoice lock; refresh must expose the committed ref state.
                ref.setStatus("APPLIED");
                ref.setProviderStatus("CONFIRMED");
            }
            return null;
        }).when(entityManager).refresh(any());

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertEquals("APPLIED", ref.getStatus());
        assertEquals("CONFIRMED", ref.getProviderStatus());
        verify(entityManager, atLeastOnce()).refresh(invoice);
        verify(entityManager).refresh(ref);
        verify(paymentRefRepository, never()).save(ref);
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void repeatedConfirmedWebhookRepairsSoleStaleRefWithoutReopeningPaidInvoice() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setPaymentMethod("TBANK");
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(1L));
        item.setPaid(true);
        item.setPaymentMethod("TBANK");
        CommonInvoicePaymentRef ref = paymentRef(203L, invoice, "CURRENT",
                "old-order", "old-payment", "terminal", 100_000L);
        paymentRefStore.put(ref.getId(), ref);
        Map<String, String> payload = confirmedWebhookPayload();
        PaymentProfile profile = paymentProfile();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(ref));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertEquals(100_000L, invoice.getPaidKopecks());
        assertEquals("APPLIED", ref.getStatus());
        assertEquals("CONFIRMED", ref.getProviderStatus());
        assertEquals("confirmed_after_paid_exact_tbank_ref", ref.getReason());
        verify(paymentRefRepository).save(ref);
        verify(invoiceRepository, never()).save(invoice);
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void confirmedSecondRefOnPaidInvoiceStillRequiresAttention() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setPaymentMethod("TBANK");
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        CommonInvoiceOrder item = item(invoice, order(1L));
        item.setPaid(true);
        item.setPaymentMethod("TBANK");
        CommonInvoicePaymentRef stale = paymentRef(203L, invoice, "CURRENT",
                "old-order", "old-payment", "terminal", 100_000L);
        CommonInvoicePaymentRef applied = paymentRef(202L, invoice, "APPLIED",
                "other-order", "other-payment", "terminal", 100_000L);
        paymentRefStore.put(stale.getId(), stale);
        paymentRefStore.put(applied.getId(), applied);
        Map<String, String> payload = confirmedWebhookPayload();
        PaymentProfile profile = paymentProfile();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(applied, stale));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("CONFIRMED", stale.getStatus());
        assertEquals("APPLIED", applied.getStatus());
        assertTrue(invoice.getLastError().startsWith("late_tbank_payment"));
        verify(invoiceRepository).save(invoice);
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void webhookCurrentRegistryConstraintIsQuarantinedAndAcknowledged() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setTbankOrderId("prepared-order");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now());
        invoice.setLastError("payment_init_in_progress");
        CommonInvoicePaymentRef preparedRef = paymentRef(
                49L,
                invoice,
                "INIT_PREPARED",
                "prepared-order",
                null,
                "terminal",
                100_000L
        );
        paymentRefStore.put(preparedRef.getId(), preparedRef);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "prepared-order");
        payload.put("PaymentId", "webhook-current-collision");
        payload.put("Status", "AUTHORIZED");
        int[] flushAttempts = {0};

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);
        doAnswer(invocation -> {
            if (flushAttempts[0]++ == 0) {
                throw new DataIntegrityViolationException(
                        "Duplicate entry for key uk_common_invoice_payment_refs_current_invoice"
                );
            }
            return null;
        }).when(entityManager).flush();

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(2, flushAttempts[0]);
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        assertEquals("webhook-current-collision", preparedRef.getTbankPaymentId());
        assertTrue(preparedRef.getReason().startsWith("webhook_current_registry_constraint"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertTrue(invoice.getLastError().startsWith("payment_registry_collision"));
    }

    @Test
    void paymentIdDuplicateAcrossLegacyInvoicesQuarantinesAllEvenWhenRegistryAnchorExists() {
        CommonBillingAccount firstAccount = account();
        CommonBillingAccount secondAccount = account();
        secondAccount.setId(2L);
        CommonInvoice first = invoice(firstAccount);
        first.setPaymentUrl("https://pay/first");
        first.setTbankPaymentId("duplicate-payment");
        CommonInvoice second = invoice(secondAccount);
        second.setId(11L);
        second.setPaymentUrl("https://pay/second");
        second.setTbankPaymentId("duplicate-payment");
        CommonInvoicePaymentRef anchor = paymentRef(
                47L,
                first,
                "CURRENT",
                "first-order",
                "duplicate-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(anchor.getId(), anchor);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.remove("OrderId");
        payload.put("PaymentId", "duplicate-payment");

        when(invoiceRepository.findIdsByTbankPaymentId("duplicate-payment"))
                .thenReturn(List.of(10L, 11L));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(first));
        when(invoiceRepository.findByIdWithAccount(11L)).thenReturn(Optional.of(second));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(first));
        when(invoiceRepository.findByIdWithAccountForUpdate(11L)).thenReturn(Optional.of(second));
        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(firstAccount));
        when(accountRepository.findByIdWithRelations(2L)).thenReturn(Optional.of(secondAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(firstAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(2L)).thenReturn(Optional.of(secondAccount));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenReturn(List.of());
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, first.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, second.getStatus());
        assertNull(first.getPaymentUrl());
        assertNull(second.getPaymentUrl());
        assertEquals("duplicate-payment", first.getTbankPaymentId());
        assertEquals("duplicate-payment", second.getTbankPaymentId());
        assertTrue(first.getLastError().contains("PaymentId duplicate-payment"));
        assertTrue(second.getLastError().contains("PaymentId duplicate-payment"));
        verify(paymentRefRepository, never()).save(any());
    }

    @Test
    void orderIdDuplicateAcrossLegacyInvoicesQuarantinesAllBeforeRegistryRouting() {
        CommonBillingAccount firstAccount = account();
        CommonBillingAccount secondAccount = account();
        secondAccount.setId(2L);
        CommonInvoice first = invoice(firstAccount);
        first.setTbankOrderId("duplicate-order");
        first.setPaymentUrl("https://pay/first");
        CommonInvoice second = invoice(secondAccount);
        second.setId(11L);
        second.setTbankOrderId("duplicate-order");
        second.setPaymentUrl("https://pay/second");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "duplicate-order");
        payload.put("PaymentId", "new-payment");

        when(invoiceRepository.findIdsByTbankOrderId("duplicate-order"))
                .thenReturn(List.of(10L, 11L));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(first));
        when(invoiceRepository.findByIdWithAccount(11L)).thenReturn(Optional.of(second));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(first));
        when(invoiceRepository.findByIdWithAccountForUpdate(11L)).thenReturn(Optional.of(second));
        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(firstAccount));
        when(accountRepository.findByIdWithRelations(2L)).thenReturn(Optional.of(secondAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(firstAccount));
        when(accountRepository.findByIdWithRelationsForUpdate(2L)).thenReturn(Optional.of(secondAccount));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenReturn(List.of());
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, first.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, second.getStatus());
        assertNull(first.getPaymentUrl());
        assertNull(second.getPaymentUrl());
        assertEquals("duplicate-order", first.getTbankOrderId());
        assertEquals("duplicate-order", second.getTbankOrderId());
        assertTrue(first.getLastError().contains("OrderId duplicate-order"));
        assertTrue(second.getLastError().contains("OrderId duplicate-order"));
        verify(paymentRefRepository, never()).findByTbankOrderId(anyString());
    }

    @Test
    void currentWebhookWithoutDurableAnchorFailsClosedAndPreservesProviderEvidence() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setTbankOrderId("missing-order");
        invoice.setTbankPaymentId("missing-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/missing");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "missing-order");
        payload.put("PaymentId", "missing-payment");

        when(invoiceRepository.findIdsByTbankOrderId("missing-order")).thenReturn(List.of(10L));
        when(invoiceRepository.findIdsByTbankPaymentId("missing-payment")).thenReturn(List.of(10L));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getPaymentUrl());
        assertEquals("missing-order", invoice.getTbankOrderId());
        assertEquals("missing-payment", invoice.getTbankPaymentId());
        assertTrue(invoice.getLastError().startsWith("payment_registry_missing"));
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void duplicateArchivedWebhookDoesNotReopenAppliedLatePayment() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PARTIALLY_PAID);
        invoice.setLastError(null);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setTbankOrderId("old-order");
        ref.setTbankPaymentId("old-payment");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        ref.setStatus("APPLIED");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();

        when(paymentRefRepository.findByTbankOrderId("old-order")).thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("APPLIED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        verify(paymentRefRepository, never()).save(ref);
        verify(invoiceRepository, never()).save(invoice);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false,true})
    void exactFirstReceiptOnReplacedTochkaLinkSettlesOnce(boolean paperDocument) {
        var invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setAmountKopecks(100_000);
        var order = order(101L);
        var item = item(invoice,order);
        var ref = tochkaCancelPendingRef(invoice);
        ref.setStatus("ARCHIVED");
        ref.setReason("route_replaced_observe_only");
        ref.setObserveReplacedBank(true);
        ref.setProviderTestMode(false);
        paymentRefStore.put(ref.getId(),ref);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId())).thenReturn(List.of(item));
        var settlement = (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service,"settlementService");
        ReflectionTestUtils.setField(settlement,"paymentRoutes",ReflectionTestUtils.getField(service,"invoiceRouteWorkflow"));
        if (paperDocument) {
            invoice.setPaperBankDocumentId("paper");
            var paper = mock(com.hunt.otziv.payments.api.AlternatePaperReceipt.class);
            when(paper.closeUnpaidDocument("COMMON_INVOICE",invoice.getId(),"paper",100_000L)).thenReturn(true);
            ReflectionTestUtils.setField(settlement,"alternatePaperReceipt",paper);
        } else {
            when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        }
        var confirmation = new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR,"APPROVED","sbp");
        settlement.applyTochkaPaymentObservation(invoice,ref,confirmation,null,"poll");
        settlement.applyTochkaPaymentObservation(invoice,ref,confirmation,null,"webhook");
        assertEquals(CommonInvoiceStatus.PAID,invoice.getStatus());
        assertEquals("APPLIED",ref.getStatus());
        assertEquals(100_000L,invoice.getPaidKopecks());
        assertTrue(item.isPaid());
        assertFalse(ref.isObserveReplacedBank());
        var stale = new MappedPayment(PaymentLinkStatus.EXPIRED, PaymentMethod.SBP_QR, "EXPIRED", "sbp");
        settlement.applyTochkaPaymentObservation(invoice, ref, stale, null, "poll");
        assertEquals("APPLIED", ref.getStatus());
        assertEquals("APPROVED", ref.getProviderStatus());
        verify(paymentNotificationOutboxRepository).enqueueClient(invoice.getId());
        var second = tochkaCancelPendingRef(invoice);
        second.setId(ref.getId()+1);
        second.setStatus("ARCHIVED");
        second.setReason("route_replaced_observe_only");
        second.setObserveReplacedBank(true);
        second.setProviderTestMode(false);
        settlement.applyTochkaPaymentObservation(invoice,second,confirmation,null,"webhook");
        assertEquals("RECEIPT_REVIEW",second.getStatus());
        assertEquals(100_000L,invoice.getPaidKopecks());
        verify(paymentNotificationOutboxRepository).enqueueClient(invoice.getId());
        verifyNoInteractions(tochkaClient,tbankClient);
    }

    @Test
    void archivedAttemptForTransferKeepsListeningUntilSecondPayment() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setPaymentMethod("MANUAL");
        CommonInvoicePaymentRef ref = paymentRef(48L, invoice, "ARCHIVED", "bank-order", "bank-payment", "terminal", 100_000L);
        ref.setReason("actual_recipient_received_observe_only");
        paymentRefStore.put(ref.getId(), ref);
        PaymentProfile profile = paymentProfile();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        for (String status : List.of("AUTHORIZED", "CONFIRMED")) {
            Map<String, String> payload = confirmedWebhookPayload();
            payload.put("OrderId", "bank-order");
            payload.put("PaymentId", "bank-payment");
            payload.put("Status", status);
            when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);
            assertTrue(service.handleTbankWebhook(payload));
            if ("AUTHORIZED".equals(status)) {
                assertEquals("ARCHIVED", ref.getStatus());
                assertEquals("AUTHORIZED", ref.getProviderStatus());
                assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
            }
        }
        assertEquals("RECEIPT_REVIEW", ref.getStatus());
        assertEquals("CONFIRMED", ref.getProviderStatus());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("прежней банковской ссылке"));
    }

    @Test
    void archivedAuthorizedWebhookMovesCompleteInitAnchorToCancelPending() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_init_conflict: interrupted Init");
        CommonInvoicePaymentRef ref = paymentRef(
                48L,
                invoice,
                "INIT_PREPARED",
                "prepared-order",
                "prepared-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "prepared-order");
        payload.put("PaymentId", "prepared-payment");
        payload.put("Status", "AUTHORIZED");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertTrue(ref.getReason().contains("init_webhook_cancel_pending:AUTHORIZED"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getPaymentUrl());
    }

    @Test
    void nonterminalWebhookCannotLeaveArchivedProviderLinkInRawAuthorizedState() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        CommonInvoicePaymentRef ref = paymentRef(
                50L,
                invoice,
                "ARCHIVED",
                "archived-order",
                "archived-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "archived-order");
        payload.put("PaymentId", "archived-payment");
        payload.put("Status", "AUTHORIZED");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertTrue(ref.getReason().contains("init_webhook_cancel_pending:AUTHORIZED"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertNull(invoice.getPaymentUrl());
    }

    @Test
    void staleAuthorizedWebhookCannotDowngradeAppliedArchivedPayment() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PAID);
        CommonInvoicePaymentRef ref = paymentRef(
                51L,
                invoice,
                "APPLIED",
                "applied-order",
                "applied-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(ref.getId(), ref);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "applied-order");
        payload.put("PaymentId", "applied-payment");
        payload.put("Status", "AUTHORIZED");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("APPLIED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.PAID, invoice.getStatus());
        verify(paymentRefRepository, never()).save(ref);
    }

    @Test
    void refundedArchivedWebhookMarksPaidInvoiceNeedsAttention() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setLastError(null);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setTbankOrderId("old-order");
        ref.setTbankPaymentId("old-payment");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        ref.setStatus("ARCHIVED");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("Status", "REFUNDED");

        when(paymentRefRepository.findByTbankOrderId("old-order")).thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("REFUNDED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("tbank_payment_refunded"));
        verify(paymentRefRepository).save(ref);
        verify(invoiceRepository).save(invoice);
    }

    @Test
    void markBanArchivesAndClearsCurrentTbankPaymentBeforeLateWebhook() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.UNPAID);
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/old");
        CommonInvoicePaymentRef currentRef = paymentRef(
                45L,
                invoice,
                "CURRENT",
                "old-order",
                "old-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(currentRef.getId(), currentRef);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef archivedRef = new CommonInvoicePaymentRef();
        archivedRef.setInvoice(invoice);
        archivedRef.setTbankOrderId("old-order");
        archivedRef.setTbankPaymentId("old-payment");
        archivedRef.setTbankTerminalKey("terminal");
        archivedRef.setAmountKopecks(100_000L);
        archivedRef.setStatus("ARCHIVED");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getSummaryByOrderIds(List.of(101L)))
                .thenReturn(Map.of(101L, new com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary(
                        1,
                        0,
                        1,
                        0,
                        BigDecimal.valueOf(300),
                        BigDecimal.ZERO
                )));
        when(paymentRefRepository.findByTbankOrderId("old-order"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(archivedRef));
        when(paymentRefRepository.findByTbankPaymentId("old-payment")).thenReturn(Optional.empty());
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.markBan(10L);

        assertEquals(CommonInvoiceStatus.BAN, invoice.getStatus());
        assertEquals(null, invoice.getTbankOrderId());
        assertEquals(null, invoice.getTbankPaymentId());
        assertEquals(null, invoice.getPaymentUrl());

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("late_tbank_payment"));
        assertEquals("CONFIRMED", archivedRef.getStatus());
    }

    @Test
    void archiveInvoiceClosesWholeGroupAndRemembersOrderStatuses() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order firstOrder = order(101L);
        firstOrder.setStatus(status("В проверку"));
        Order secondOrder = order(102L);
        secondOrder.setStatus(status("Коррекция"));
        CommonInvoiceOrder firstItem = item(invoice, firstOrder);
        CommonInvoiceOrder secondItem = item(invoice, secondOrder);
        firstItem.setReady(false);
        secondItem.setReady(false);
        List<CommonInvoiceOrder> items = List.of(firstItem, secondItem);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(items);
        when(badReviewTaskService.getSummaryForOrder(101L)).thenReturn(BadReviewTaskSummary.empty());
        when(badReviewTaskService.getSummaryForOrder(102L)).thenReturn(BadReviewTaskSummary.empty());
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        doAnswer(invocation -> {
            Long orderId = invocation.getArgument(0);
            Order target = orderId.equals(101L) ? firstOrder : secondOrder;
            target.setStatus(status("Архив"));
            return true;
        }).when(orderStatusTransitionService).changeStatusForCommonBillingOrder(any(), eq("Архив"));

        CommonInvoiceDetailsResponse result = service.archiveInvoice(
                10L,
                new CommonInvoiceCloseRequest(true, ""),
                () -> "manager"
        );

        assertEquals(CommonInvoiceStatus.ARCHIVED, invoice.getStatus());
        assertEquals("MANUAL_ARCHIVE", invoice.getCloseReason());
        assertEquals("manager", invoice.getClosedBy());
        assertNotNull(invoice.getClosedAt());
        assertEquals("В проверку", firstItem.getArchiveSourceOrderStatusTitle());
        assertEquals("Коррекция", secondItem.getArchiveSourceOrderStatusTitle());
        assertEquals("ARCHIVED", result.summary().status());
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(101L, "Архив");
        verify(orderStatusTransitionService).changeStatusForCommonBillingOrder(102L, "Архив");
    }

    @Test
    void archivePreviewAndArchiveRejectCollectingInvoiceWithIssuedTaskRoute() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(2));
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteManualSource(ManualPaymentSource.MANUAL_TASK);
        invoice.setPaymentRouteManualTaskId(901L);
        invoice.setPaymentRouteManualTaskGeneration(5L);
        invoice.setPaymentRouteManualTaskSourceGeneration("archive-source");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setReady(false);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(badReviewTaskService.getSummaryForOrder(101L)).thenReturn(BadReviewTaskSummary.empty());

        var preview = service.archivePreview(10L);
        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.archiveInvoice(
                        10L, new CommonInvoiceCloseRequest(true, ""), () -> "manager")
        );

        assertFalse(preview.allowed());
        assertTrue(preview.blockers().contains("платёжный маршрут уже выдан клиенту"));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
        assertFalse(item.isPaid());
        assertEquals("archive-source", invoice.getPaymentRouteManualTaskSourceGeneration());
        verify(orderStatusTransitionService, never())
                .changeStatusForCommonBillingOrder(any(), eq("Архив"));
        verify(invoiceRepository, never()).save(invoice);
        verifyNoInteractions(taskReceiptIntegrationService);
    }

    @Test
    void legacyPaidConfirmationRejectsIssuedManualTaskRouteWithoutClosingInvoice() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(2));
        invoice.setPaymentRouteType("MANUAL_EXTERNAL_LINK");
        invoice.setPaymentRouteManualSource(ManualPaymentSource.MANUAL_TASK);
        invoice.setPaymentRouteManualTaskId(902L);
        invoice.setPaymentRouteManualTaskGeneration(6L);
        invoice.setPaymentRouteManualTaskSourceGeneration("legacy-source");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of());
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.markPaid(10L)
        );

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertFalse(item.isPaid());
        assertEquals("legacy-source", invoice.getPaymentRouteManualTaskSourceGeneration());
        verify(actualPaymentAttributionFlowPolicy).requireLegacyFlowLocked();
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
        verifyNoInteractions(taskReceiptIntegrationService);
    }

    @Test
    void restoreLiveArchiveFallsBackToToCheckForUnknownRememberedStatus() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.ARCHIVED);
        invoice.setClosedAt(LocalDateTime.now());
        invoice.setClosedBy("manager");
        invoice.setCloseReason("MANUAL_ARCHIVE");
        Order order = order(101L);
        order.setStatus(status("Архив"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setArchiveSourceOrderStatusTitle("устаревший статус");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(orderStatusTransitionService.changeStatusForPrivilegedCommonBillingOrder(101L, "В проверку"))
                .thenReturn(true);

        CommonInvoiceDetailsResponse result = service.restoreLiveArchivedInvoice(10L, () -> "manager");

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getClosedAt());
        assertNull(invoice.getClosedBy());
        assertNull(invoice.getCloseReason());
        assertEquals("READY", result.summary().status());
        verify(orderStatusTransitionService)
                .changeStatusForPrivilegedCommonBillingOrder(101L, "В проверку");
    }

    @Test
    void rejectedCurrentWebhookArchivesAndClearsCurrentPaymentLink() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/old");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("Success", "false");
        payload.put("Status", "REJECTED");
        payload.put("ErrorCode", "51");
        CommonInvoicePaymentRef currentRef = paymentRef(
                45L,
                invoice,
                "CURRENT",
                "old-order",
                "old-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(currentRef.getId(), currentRef);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository, atLeastOnce()).save(captor.capture());
        CommonInvoicePaymentRef ref = captor.getAllValues().getLast();
        assertEquals("old-order", ref.getTbankOrderId());
        assertEquals("old-payment", ref.getTbankPaymentId());
        assertEquals("REJECTED", ref.getStatus());
        assertEquals(null, invoice.getTbankOrderId());
        assertEquals(null, invoice.getTbankPaymentId());
        assertEquals(null, invoice.getPaymentUrl());
        assertEquals("tbank_payment_terminal: 51", invoice.getLastError());
    }

    @Test
    void canceledCurrentWebhookDuringManualPaymentReconciliationPreservesControlMarker() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("manual_payment_tbank_reconciliation_in_progress:INVOICED");
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/old");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("Success", "true");
        payload.put("Status", "CANCELED");
        payload.put("ErrorCode", "0");
        CommonInvoicePaymentRef currentRef = paymentRef(
                46L,
                invoice,
                "CANCELING",
                "old-order",
                "old-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(currentRef.getId(), currentRef);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("CANCELED", currentRef.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("manual_payment_tbank_reconciliation_in_progress:INVOICED", invoice.getLastError());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getPaymentUrl());
    }

    @Test
    void webhookUsesArchivedRefWhenLockedInvoiceNoLongerHasMatchedPayment() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice lockedInvoice = invoice(account);
        lockedInvoice.setStatus(CommonInvoiceStatus.BAN);
        CommonInvoicePaymentRef archivedRef = new CommonInvoicePaymentRef();
        archivedRef.setInvoice(lockedInvoice);
        archivedRef.setTbankOrderId("old-order");
        archivedRef.setTbankPaymentId("old-payment");
        archivedRef.setTbankTerminalKey("terminal");
        archivedRef.setAmountKopecks(100_000L);
        archivedRef.setStatus("ARCHIVED");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(lockedInvoice));
        when(paymentRefRepository.findByTbankOrderId("old-order")).thenReturn(Optional.of(archivedRef));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, lockedInvoice.getStatus());
        assertTrue(lockedInvoice.getLastError().startsWith("late_tbank_payment"));
        assertEquals("CONFIRMED", archivedRef.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(10L);
    }

    @Test
    void archivedWebhookDoesNotOverwriteAlreadyAppliedPaymentRef() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PARTIALLY_PAID);
        CommonInvoicePaymentRef candidateRef = new CommonInvoicePaymentRef();
        candidateRef.setId(44L);
        candidateRef.setInvoice(invoice);
        candidateRef.setTbankOrderId("old-order");
        candidateRef.setTbankPaymentId("old-payment");
        candidateRef.setTbankTerminalKey("terminal");
        candidateRef.setAmountKopecks(100_000L);
        candidateRef.setStatus("CONFIRMED");
        CommonInvoicePaymentRef lockedRef = new CommonInvoicePaymentRef();
        lockedRef.setId(44L);
        lockedRef.setInvoice(invoice);
        lockedRef.setTbankOrderId("old-order");
        lockedRef.setTbankPaymentId("old-payment");
        lockedRef.setTbankTerminalKey("terminal");
        lockedRef.setAmountKopecks(100_000L);
        lockedRef.setStatus("APPLIED");
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();

        when(paymentRefRepository.findByTbankOrderId("old-order")).thenReturn(Optional.of(candidateRef));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(lockedRef));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals("APPLIED", lockedRef.getStatus());
        assertEquals(CommonInvoiceStatus.PARTIALLY_PAID, invoice.getStatus());
        verify(paymentRefRepository, never()).save(lockedRef);
        verify(invoiceRepository, never()).save(invoice);
    }

    @Test
    void repeatedLateOverpaymentApplyDoesNotConsumeConfirmedAmountOrCloseAnyOrder() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("late_tbank_payment: оплачена старая ссылка");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setInvoice(invoice);
        ref.setStatus("CONFIRMED");
        ref.setAmountKopecks(150_000L);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "CONFIRMED")).thenReturn(List.of(ref));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        ResponseStatusException first = assertThrows(
                ResponseStatusException.class,
                () -> service.applyLatePayment(10L)
        );
        ResponseStatusException repeated = assertThrows(
                ResponseStatusException.class,
                () -> service.applyLatePayment(10L)
        );

        assertTrue(first.getReason().contains("Ничего не изменено"));
        assertTrue(repeated.getReason().contains("Ничего не изменено"));
        assertFalse(item.isPaid());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("late_tbank_payment: оплачена старая ссылка", invoice.getLastError());
        assertEquals("CONFIRMED", ref.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(order, false);
        verify(invoiceOrderRepository, never()).saveAll(any());
    }

    @Test
    void managerCannotOpenMixedInvoiceJustBecauseOneOrderIsVisible() {
        Manager visibleManager = manager(11L);
        Manager hiddenManager = manager(12L);
        authenticateManager(visibleManager);
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order visibleOrder = order(101L);
        visibleOrder.setManager(visibleManager);
        Order hiddenOrder = order(102L);
        hiddenOrder.setManager(hiddenManager);
        CommonInvoiceOrder visibleItem = item(invoice, visibleOrder);
        CommonInvoiceOrder hiddenItem = item(invoice, hiddenOrder);

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(visibleItem, hiddenItem));

        assertThrows(ResponseStatusException.class, () -> service.invoice(10L));
    }

    @Test
    void updateAccountRejectsCompanyRemovalThroughBulkSave() {
        CommonBillingAccount account = account();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);

        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(1L)).thenReturn(List.of(link));

        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Общий плательщик",
                true,
                true,
                null,
                null,
                List.of()
        );

        assertThrows(ResponseStatusException.class, () -> service.updateAccount(1L, request));
    }

    @Test
    void updateAccountDisablesCompanyLinksWhenAccountIsDisabled() {
        CommonBillingAccount account = account();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);

        when(accountRepository.findByIdWithRelations(1L))
                .thenReturn(Optional.of(account))
                .thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(1L)).thenReturn(List.of(link));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class))).thenReturn(List.of());

        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Общий плательщик",
                false,
                true,
                null,
                null,
                null
        );

        service.updateAccount(1L, request);

        assertFalse(account.isEnabled());
        assertFalse(link.isEnabled());
        verify(accountCompanyRepository).saveAndFlush(link);
    }

    @Test
    void updateAccountDetachesOpenOrdersAndArchivesCurrentInvoiceWhenAccountIsDisabled() {
        CommonBillingAccount account = account();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        order.setStatus(status("Ожидает общего счета"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setOriginalOrderStatusTitle("Публикация");

        when(accountRepository.findByIdWithRelations(1L))
                .thenReturn(Optional.of(account))
                .thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(1L)).thenReturn(List.of(link));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of(invoice))
                .thenReturn(List.of());
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L))
                .thenReturn(List.of(item))
                .thenReturn(List.of());
        when(orderStatusService.getOrderStatusByTitle("Публикация")).thenReturn(status("Публикация"));

        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Общий плательщик",
                false,
                true,
                null,
                null,
                null
        );

        service.updateAccount(1L, request);

        assertFalse(account.isEnabled());
        assertFalse(link.isEnabled());
        assertEquals("Публикация", order.getStatus().getTitle());
        assertEquals(CommonInvoiceStatus.DISABLED, invoice.getStatus());
        assertTrue(invoice.getLastError().contains("общий счет выключен"));
        verify(invoiceOrderRepository).deleteAll(List.of(item));
        verify(orderRepository).save(order);
        verify(accountCompanyRepository).saveAndFlush(link);
        var locksAndWrites = inOrder(
                orderAggregateMutationLockService,
                accountRepository,
                invoiceRepository,
                accountCompanyRepository
        );
        locksAndWrites.verify(orderAggregateMutationLockService).lock(101L);
        locksAndWrites.verify(accountRepository).findByIdWithRelationsForUpdate(1L);
        locksAndWrites.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        locksAndWrites.verify(accountRepository).save(account);
        locksAndWrites.verify(accountCompanyRepository).saveAndFlush(link);
    }

    @Test
    void removeCompanyDetachesUnderCanonicalLocksBeforeDisablingLink() {
        CommonBillingAccount account = account();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setId(55L);
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setOriginalOrderStatusTitle("Публикация");

        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 20L)).thenReturn(Optional.of(link));
        when(accountCompanyRepository.findByIdForUpdate(55L)).thenReturn(Optional.of(link));
        when(accountCompanyRepository.findByAccount_IdOrderByCompany_TitleAsc(1L)).thenReturn(List.of(link));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L))
                .thenReturn(List.of(item))
                .thenReturn(List.of());
        when(orderStatusService.getOrderStatusByTitle("Публикация")).thenReturn(status("Публикация"));

        service.removeCompany(1L, 20L, true);

        assertFalse(link.isEnabled());
        assertEquals("Публикация", order.getStatus().getTitle());
        assertEquals(CommonInvoiceStatus.DISABLED, invoice.getStatus());
        var locksAndWrites = inOrder(
                orderAggregateMutationLockService,
                accountRepository,
                invoiceRepository,
                accountCompanyRepository
        );
        locksAndWrites.verify(orderAggregateMutationLockService).lock(101L);
        locksAndWrites.verify(accountRepository).findByIdWithRelationsForUpdate(1L);
        locksAndWrites.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        locksAndWrites.verify(accountCompanyRepository).findByIdForUpdate(55L);
        locksAndWrites.verify(accountCompanyRepository).saveAndFlush(link);
    }

    @Test
    void removeCompanyCannotDetachOrdersAfterPaymentRouteWasFrozen() {
        CommonBillingAccount account = account();
        CommonBillingAccountCompany link = new CommonBillingAccountCompany();
        link.setId(56L);
        link.setAccount(account);
        link.setCompany(company());
        link.setEnabled(true);
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setPaymentRouteType("MANUAL_MOBILE_BANK");
        invoice.setPaymentRouteSelectedAt(LocalDateTime.now().minusMinutes(1));
        invoice.setPaymentRouteManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        invoice.setContractorAllocationId(7_100L);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of(invoice));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.removeCompany(1L, 20L, true)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(link.isEnabled());
        verify(invoiceOrderRepository, never()).deleteAll(any());
        verify(accountCompanyRepository, never()).saveAndFlush(link);
    }

    @Test
    void updateAccountRejectsConcurrentEnabledStateChangeInsteadOfOverwritingFreshAccount() {
        CommonBillingAccount snapshot = account();
        snapshot.setEnabled(false);
        CommonBillingAccount lockedCurrent = account();
        lockedCurrent.setEnabled(true);
        lockedCurrent.setName("Параллельно изменено");

        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(snapshot));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class))).thenReturn(List.of());
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(lockedCurrent));

        CommonBillingAccountRequest request = new CommonBillingAccountRequest(
                "Сохранение старой формы",
                null,
                true,
                null,
                null,
                null
        );

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.updateAccount(1L, request)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals("Параллельно изменено", lockedCurrent.getName());
        verify(entityManager).refresh(lockedCurrent);
        verify(accountRepository, never()).save(any());
        verify(accountCompanyRepository, never()).saveAndFlush(any());
    }

    @Test
    void addCompanyConvertsActiveCompanyRaceIntoConflict() {
        CommonBillingAccount account = account();
        Company company = company();
        company.setId(22L);

        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(companyRepository.findById(22L)).thenReturn(Optional.of(company));
        when(accountCompanyRepository.findConfiguredEnabledLinksForCompany(22L)).thenReturn(List.of());
        when(accountCompanyRepository.findByAccount_IdAndCompany_Id(1L, 22L)).thenReturn(Optional.empty());
        when(accountCompanyRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.addCompany(1L, 22L));

        assertEquals(409, error.getStatusCode().value());
    }

    @Test
    void initPublicPaymentMovesStaleInitMarkerToManualAttention() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setLastError("payment_init_in_progress");
        invoice.setTbankOrderId("stale-order");
        invoice.setTbankPaymentId("stale-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now().minusMinutes(31));
        invoice.setPaymentUrl("https://pay/stale");
        CommonInvoicePaymentRef currentRef = paymentRef(
                70L,
                invoice,
                "CURRENT",
                "stale-order",
                "stale-payment",
                "terminal",
                100_000L
        );
        paymentRefStore.put(currentRef.getId(), currentRef);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        assertThrows(ResponseStatusException.class, () -> service.initPublicPayment(
                "token",
                "client@example.com",
                true,
                true,
                true
        ));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_init_stale"));
        assertEquals("CANCEL_PENDING", currentRef.getStatus());
        assertEquals("payment_init_stale_timeout", currentRef.getReason());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getPaymentUrl());
        verify(tbankClient, never()).init(any(), any());
    }

    @Test
    void authorizedWebhookClaimsPreparedAnchorAndStaleInitQueuesCancellation() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.READY);
        invoice.setLastError("payment_init_in_progress");
        invoice.setTbankOrderId("crash-order");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now());
        CommonInvoicePaymentRef preparedRef = paymentRef(
                71L,
                invoice,
                "INIT_PREPARED",
                "crash-order",
                null,
                "terminal",
                100_000L
        );
        paymentRefStore.put(preparedRef.getId(), preparedRef);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();
        Map<String, String> payload = confirmedWebhookPayload();
        payload.put("OrderId", "crash-order");
        payload.put("PaymentId", "crash-payment");
        payload.put("Status", "AUTHORIZED");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));
        assertEquals("CURRENT", preparedRef.getStatus());
        assertEquals("crash-payment", preparedRef.getTbankPaymentId());
        assertEquals("crash-payment", invoice.getTbankPaymentId());
        assertEquals("payment_init_in_progress", invoice.getLastError());

        invoice.setTbankPaymentCreatedAt(LocalDateTime.now().minusMinutes(31));
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));

        assertThrows(
                ResponseStatusException.class,
                () -> service.initPublicPayment("token", "client@example.com", true, true, true)
        );

        assertEquals("CANCEL_PENDING", preparedRef.getStatus());
        assertEquals("payment_init_stale_timeout", preparedRef.getReason());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_init_stale"));
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        verify(tbankClient, never()).init(any(), any());
    }

    @Test
    void retryAndResolveAttentionRejectPaymentInitConflict() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_init_conflict: нужна ручная сверка");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());

        assertThrows(ResponseStatusException.class, () -> service.retryAttention(10L));
        assertThrows(ResponseStatusException.class, () -> service.resolveAttention(10L));
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void retryAndResolveAttentionRejectMigrationPaymentRegistryQuarantine() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("migration_common_payment_registry: provider evidence preserved; manual reconciliation required");
        CommonInvoicePaymentRef unresolvedRef = paymentRef(
                97L,
                invoice,
                "INIT_CONFLICT",
                "migration-provider-order",
                null,
                "provider-terminal",
                100_000L
        );

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(unresolvedRef));

        ResponseStatusException retryError = assertThrows(
                ResponseStatusException.class,
                () -> service.retryAttention(10L)
        );
        ResponseStatusException resolveError = assertThrows(
                ResponseStatusException.class,
                () -> service.resolveAttention(10L)
        );

        assertEquals(409, retryError.getStatusCode().value());
        assertEquals(409, resolveError.getStatusCode().value());
        assertTrue(resolveError.getReason().contains("незавершенная банковская операция"));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("migration_common_payment_registry:"));
        verify(paymentRefRepository).findByInvoiceIdForUpdate(10L);
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void readingMigrationPaymentRegistryQuarantinePreservesProviderBindingAndRefsWhenAmountChanged() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("migration_common_payment_registry:nonterminal_or_unknown_payment_ref_on_invoice; "
                + "provider evidence preserved; manual reconciliation required");
        invoice.setAmountKopecks(475_000L);
        invoice.setTbankOrderId("g97-78a1733109c8");
        invoice.setTbankPaymentId("8927282485");
        invoice.setTbankTerminalKey("provider-terminal");
        invoice.setTbankPaymentAmountKopecks(475_000L);
        invoice.setPaymentUrl("https://securepay.tinkoff.ru/8927282485");
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now().minusDays(1));
        Order order = order(101L);
        order.setSum(BigDecimal.valueOf(4000));
        CommonInvoiceOrder item = item(invoice, order);
        item.setAmountKopecks(475_000L);
        CommonInvoicePaymentRef preparedRef = paymentRef(
                97L,
                invoice,
                "INIT_CONFLICT",
                "g97-7bf9c45ca7bc",
                null,
                "provider-terminal",
                475_000L
        );
        preparedRef.setReason("migration_invoice_provider_evidence_preserved");

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(preparedRef));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse details = service.invoice(10L);

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("g97-78a1733109c8", invoice.getTbankOrderId());
        assertEquals("8927282485", invoice.getTbankPaymentId());
        assertEquals("provider-terminal", invoice.getTbankTerminalKey());
        assertEquals(475_000L, invoice.getTbankPaymentAmountKopecks());
        assertEquals("https://securepay.tinkoff.ru/8927282485", invoice.getPaymentUrl());
        assertNotNull(invoice.getTbankPaymentCreatedAt());
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        assertEquals("migration_invoice_provider_evidence_preserved", preparedRef.getReason());
        assertEquals(475_000L, invoice.getAmountKopecks());
        assertEquals(475_000L, item.getAmountKopecks());
        assertEquals(475_000L, details.summary().remainingKopecks());
        assertEquals(475_000L, details.summary().tbankPaymentAmountKopecks());
        assertTrue(paymentRefStore.values().stream().noneMatch(ref -> "CANCEL_PENDING".equals(ref.getStatus())));
        verify(invoiceRepository, never()).save(any(CommonInvoice.class));
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(paymentRefRepository, never()).save(any(CommonInvoicePaymentRef.class));
        verify(paymentRefRepository, never()).findByTbankOrderId(anyString());
        verify(paymentRefRepository, never()).findByTbankPaymentId(anyString());
        verify(badReviewTaskService, never()).getPayableSum(order);
        verify(paymentLinkRepository, never())
                .findFirstByOrder_IdAndStatusAndLastErrorIsNullOrderByPaidAtDesc(anyLong(), any());
    }

    @Test
    void confirmMigrationPaymentRegistryCheckPreservesDistinctProviderAttempts() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("migration_common_payment_registry: nonterminal_or_unknown_payment_ref_on_invoice");
        invoice.setTbankOrderId("g97-78a1733109c8");
        invoice.setTbankPaymentId("8927282485");
        invoice.setTbankTerminalKey("provider-terminal");
        invoice.setAmountKopecks(475_000L);
        invoice.setTbankPaymentAmountKopecks(475_000L);
        invoice.setPaymentUrl("https://securepay.tinkoff.ru/8927282485");
        invoice.setTbankPaymentCreatedAt(LocalDateTime.now().minusDays(1));
        Order order = order(101L);
        order.setSum(BigDecimal.valueOf(4750));
        CommonInvoiceOrder item = item(invoice, order);
        item.setAmountKopecks(475_000L);
        CommonInvoicePaymentRef preparedRef = paymentRef(
                97L,
                invoice,
                "INIT_CONFLICT",
                "g97-7bf9c45ca7bc",
                null,
                "provider-terminal",
                475_000L
        );
        preparedRef.setReason("migration_invoice_provider_evidence_preserved");

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(preparedRef));
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "INIT_PREPARED"))
                .thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdAndStatusForUpdate(10L, "INIT_CONFLICT"))
                .thenReturn(List.of(preparedRef));
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(preparedRef));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(4750));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        CommonInvoiceDetailsResponse freshDetails = service.invoice(10L);
        assertNotNull(freshDetails.paymentEvidenceToken());
        assertEquals(475_000L, freshDetails.summary().tbankPaymentAmountKopecks());
        assertEquals("provider-terminal", freshDetails.summary().tbankTerminalKey());
        assertEquals("provider-terminal", freshDetails.summary().tbankTerminalLabel());
        assertEquals("provider-terminal", freshDetails.paymentRefs().getFirst().terminalKey());
        assertEquals("provider-terminal", freshDetails.paymentRefs().getFirst().terminalLabel());

        service.confirmPaymentInitCheck(
                10L,
                new CommonInvoicePaymentInitCheckRequest(freshDetails.paymentEvidenceToken())
        );

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());
        assertNull(invoice.getTbankTerminalKey());
        assertNull(invoice.getTbankPaymentAmountKopecks());
        assertNull(invoice.getPaymentUrl());
        assertNull(invoice.getTbankPaymentCreatedAt());
        assertEquals("g97-7bf9c45ca7bc", preparedRef.getTbankOrderId());
        assertNull(preparedRef.getTbankPaymentId());
        assertEquals("provider-terminal", preparedRef.getTbankTerminalKey());
        assertEquals(475_000L, preparedRef.getAmountKopecks());
        assertEquals("ARCHIVED", preparedRef.getStatus());
        assertTrue(preparedRef.getReason().startsWith("payment_init_manually_checked_by=unknown"));
        assertTrue(preparedRef.getReason().contains("previous=migration_invoice_provider_evidence_preserved"));

        ArgumentCaptor<CommonInvoicePaymentRef> archivedInvoiceBinding =
                ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository).saveAll(List.of(preparedRef));
        verify(paymentRefRepository).save(archivedInvoiceBinding.capture());
        CommonInvoicePaymentRef invoiceBindingRef = archivedInvoiceBinding.getValue();
        assertFalse(invoiceBindingRef == preparedRef);
        assertEquals(invoice, invoiceBindingRef.getInvoice());
        assertEquals("g97-78a1733109c8", invoiceBindingRef.getTbankOrderId());
        assertEquals("8927282485", invoiceBindingRef.getTbankPaymentId());
        assertEquals("provider-terminal", invoiceBindingRef.getTbankTerminalKey());
        assertEquals(475_000L, invoiceBindingRef.getAmountKopecks());
        assertEquals("ARCHIVED", invoiceBindingRef.getStatus());
        assertTrue(invoiceBindingRef.getReason().startsWith("payment_init_manually_checked_by=unknown"));
        assertTrue(invoiceBindingRef.getReason().contains("previous=migration_common_payment_registry:"));
        verify(entityManager).flush();
    }

    @Test
    void recoverUnsentPaymentInitTlsFailureArchivesRefWithoutProviderEvidenceOrActiveLinks() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError(unsentPaymentInitTlsError());
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef preparedRef = paymentRef(
                51L,
                invoice,
                "INIT_CONFLICT",
                "g51-unsent-request",
                null,
                "provider-terminal",
                200_000L
        );
        preparedRef.setReason("init_exception_before_response");
        CommonInvoicePaymentRef previouslyVerifiedTlsRef = paymentRef(
                50L,
                invoice,
                "ARCHIVED",
                "g50-verified-unsent-request",
                null,
                "provider-terminal",
                200_000L
        );
        previouslyVerifiedTlsRef.setReason(
                "payment_init_tls_failed_before_http_request; previous=init_exception_before_response"
        );

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L))
                .thenReturn(List.of(previouslyVerifiedTlsRef, preparedRef));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of());
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.recoverUnsentPaymentInitTlsFailure(10L);

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
        assertEquals("ARCHIVED", preparedRef.getStatus());
        assertTrue(preparedRef.getReason().startsWith("payment_init_tls_failed_before_http_request"));
        assertTrue(preparedRef.getReason().contains("previous=init_exception_before_response"));
        assertEquals("ARCHIVED", previouslyVerifiedTlsRef.getStatus());
        assertTrue(previouslyVerifiedTlsRef.getReason().startsWith("payment_init_tls_failed_before_http_request"));
        verify(paymentRefRepository).saveAll(List.of(preparedRef));
        verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
        org.mockito.InOrder locks = inOrder(
                orderAggregateMutationLockService,
                paymentLinkRepository,
                invoiceRepository,
                paymentRefRepository
        );
        locks.verify(orderAggregateMutationLockService).lock(101L);
        locks.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        locks.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        locks.verify(paymentRefRepository).findByInvoiceIdForUpdate(10L);
    }

    @Test
    void recoverUnsentPaymentInitTlsFailureRejectsWaitingManualPaymentLink() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError(unsentPaymentInitTlsError());
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef preparedRef = paymentRef(
                131L,
                invoice,
                "INIT_CONFLICT",
                "g131-unsent-request",
                null,
                "provider-terminal",
                300_000L
        );
        preparedRef.setReason("init_exception_before_response");
        PaymentLink manualLink = new PaymentLink();
        manualLink.setOrder(order);
        manualLink.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(preparedRef));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(manualLink));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.recoverUnsentPaymentInitTlsFailure(10L)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals(unsentPaymentInitTlsError(), invoice.getLastError());
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        assertEquals("init_exception_before_response", preparedRef.getReason());
        verify(paymentRefRepository, never()).saveAll(any());
    }

    @Test
    void recoverUnsentPaymentInitTlsFailureRejectsCurrentInvoiceProviderEvidence() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError(unsentPaymentInitTlsError());
        invoice.setTbankOrderId("provider-order-already-recorded");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.recoverUnsentPaymentInitTlsFailure(10L)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("provider-order-already-recorded", invoice.getTbankOrderId());
        verify(paymentRefRepository, never()).findByInvoiceIdForUpdate(anyLong());
        verify(paymentRefRepository, never()).saveAll(any());
    }

    @Test
    void recoverUnsentPaymentInitTlsFailureRejectsAmbiguousArchivedProviderRef() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError(unsentPaymentInitTlsError());
        CommonInvoicePaymentRef preparedRef = paymentRef(
                151L,
                invoice,
                "INIT_CONFLICT",
                "g151-unsent-request",
                null,
                "provider-terminal",
                300_000L
        );
        preparedRef.setReason("init_exception_before_response");
        CommonInvoicePaymentRef ambiguousArchivedRef = paymentRef(
                150L,
                invoice,
                "ARCHIVED",
                "g150-previous-request",
                "unreconciled-payment-id",
                "provider-terminal",
                300_000L
        );
        ambiguousArchivedRef.setReason("remaining_changed");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L))
                .thenReturn(List.of(ambiguousArchivedRef, preparedRef));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.recoverUnsentPaymentInitTlsFailure(10L)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals(unsentPaymentInitTlsError(), invoice.getLastError());
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        assertEquals("init_exception_before_response", preparedRef.getReason());
        assertEquals("ARCHIVED", ambiguousArchivedRef.getStatus());
        assertEquals("remaining_changed", ambiguousArchivedRef.getReason());
        verify(paymentRefRepository, never()).saveAll(any());
        verify(paymentLinkRepository, never()).findByOrderIdForUpdate(anyLong());
    }

    @Test
    void resolveWhatsappGroupTailRereadsLockedInvoiceAndPreservesConcurrentPaymentState() {
        CommonBillingAccount account = account();
        CommonInvoice staleSnapshot = invoice(account);
        staleSnapshot.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        staleSnapshot.setLastError("whatsapp_group_missing: старая ошибка");

        CommonInvoice lockedCurrent = invoice(account);
        lockedCurrent.setStatus(CommonInvoiceStatus.PAID);
        lockedCurrent.setPaidKopecks(100_000L);
        lockedCurrent.setTbankOrderId("provider-order");
        lockedCurrent.setTbankPaymentId("provider-payment");
        lockedCurrent.setTbankTerminalKey("provider-terminal");
        lockedCurrent.setTbankPaymentAmountKopecks(100_000L);
        lockedCurrent.setLastError("whatsapp_group_missing: старая ошибка");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(staleSnapshot));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(lockedCurrent));

        service.resolveWhatsappGroupTail(10L);

        assertNull(lockedCurrent.getLastError());
        assertEquals(CommonInvoiceStatus.PAID, lockedCurrent.getStatus());
        assertEquals(100_000L, lockedCurrent.getPaidKopecks());
        assertEquals("provider-order", lockedCurrent.getTbankOrderId());
        assertEquals("provider-payment", lockedCurrent.getTbankPaymentId());
        assertEquals("provider-terminal", lockedCurrent.getTbankTerminalKey());
        assertEquals(100_000L, lockedCurrent.getTbankPaymentAmountKopecks());
        verify(invoiceRepository).save(lockedCurrent);
        verify(invoiceRepository, never()).save(staleSnapshot);
    }

    @Test
    void confirmPaymentInitCheckReturnsInvoiceToCurrentStateAfterManualBankCheck() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_init_conflict: нужна ручная сверка");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceOrderRepository.findOrderIdsByInvoiceId(10L)).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of());
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        String evidenceToken = paymentEvidenceToken(invoice, List.of());
        service.confirmPaymentInitCheck(10L, new CommonInvoicePaymentInitCheckRequest(evidenceToken));

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
        org.mockito.InOrder locks = inOrder(
                orderAggregateMutationLockService,
                paymentLinkRepository,
                invoiceRepository,
                paymentRefRepository
        );
        locks.verify(orderAggregateMutationLockService).lock(101L);
        locks.verify(paymentLinkRepository).findByOrderIdForUpdate(101L);
        locks.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        locks.verify(paymentRefRepository).findByInvoiceIdForUpdate(10L);
    }

    @Test
    void confirmPaymentInitCheckRejectsMissingEvidenceTokenForOrdinaryConflict() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_init_conflict: нужна ручная сверка");
        CommonInvoicePaymentRef preparedRef = paymentRef(
                151L,
                invoice,
                "INIT_CONFLICT",
                "provider-order",
                null,
                "provider-terminal",
                100_000L
        );

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(preparedRef));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaymentInitCheck(10L, null)
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        verify(paymentRefRepository, never()).saveAll(any());
    }

    @Test
    void confirmPaymentInitCheckRejectsStaleEvidenceTokenForOrdinaryConflict() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_init_exception: нужна ручная сверка");
        CommonInvoicePaymentRef preparedRef = paymentRef(
                151L,
                invoice,
                "INIT_CONFLICT",
                "provider-order-new",
                null,
                "provider-terminal",
                100_000L
        );

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(preparedRef));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaymentInitCheck(
                        10L,
                        new CommonInvoicePaymentInitCheckRequest("stale-evidence-token")
                )
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("INIT_CONFLICT", preparedRef.getStatus());
        verify(paymentRefRepository, never()).saveAll(any());
    }

    @Test
    void confirmPaymentInitCheckBlocksEveryLiveCancelOrAppliedPaymentLifecycle() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_init_conflict: нужна ручная сверка");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.existsByInvoice_IdAndStatusIn(eq(10L), any())).thenAnswer(invocation -> {
            Collection<String> statuses = invocation.getArgument(1);
            assertTrue(statuses.containsAll(Set.of(
                    "CURRENT",
                    "CANCEL_PENDING",
                    "CANCELING",
                    "CANCEL_FAILED",
                    "CANCEL_FAILED_FINAL",
                    "CONFIRMED",
                    "PREPAID",
                    "APPLYING",
                    "APPLIED"
            )));
            return true;
        });

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaymentInitCheck(
                        10L,
                        new CommonInvoicePaymentInitCheckRequest(paymentEvidenceToken(invoice, List.of()))
                )
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_init_conflict"));
        verify(paymentRefRepository, never()).saveAll(any());
    }

    @Test
    void resolveAttentionDisablesEmptyInvoiceInsteadOfMarkingPaid() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("manual_check: позиции уже убраны");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());

        service.resolveAttention(10L);

        assertEquals(CommonInvoiceStatus.DISABLED, invoice.getStatus());
        assertEquals("empty: в общем счете нет заказов", invoice.getLastError());
        assertEquals(0, invoice.getPaidKopecks());
        assertEquals(null, invoice.getPaidAt());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void disableEmptyInvoiceRetiresPaymentFreeCollectingShell() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of());

        CommonInvoiceDetailsResponse response = service.disableEmptyInvoice(10L);

        assertEquals(CommonInvoiceStatus.DISABLED, invoice.getStatus());
        assertEquals("empty: в общем счете нет заказов", invoice.getLastError());
        assertEquals(CommonInvoiceStatus.DISABLED.name(), response.summary().status());
        verify(invoiceRepository).save(invoice);
    }

    @Test
    void disableEmptyInvoiceRejectsAnyPaymentRegistryEvidence() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.COLLECTING);
        CommonInvoicePaymentRef paymentRef = new CommonInvoicePaymentRef();
        paymentRef.setId(91L);
        paymentRef.setInvoice(invoice);
        paymentRef.setStatus("ARCHIVED");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(paymentRef));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.disableEmptyInvoice(10L)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(CommonInvoiceStatus.COLLECTING, invoice.getStatus());
        verify(invoiceRepository, never()).save(invoice);
    }

    @Test
    void retryAndResolveAttentionRejectFinalPaymentCancelFailure() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_cancel_failed_final: нужна ручная проверка банка");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());

        assertThrows(ResponseStatusException.class, () -> service.retryAttention(10L));
        assertThrows(ResponseStatusException.class, () -> service.resolveAttention(10L));
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void confirmFinalPaymentCancelCheckReturnsInvoiceToCurrentStateAfterManualBankCheck() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_cancel_failed_final: старая T-Bank ссылка не отменена");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.confirmFinalPaymentCancelCheck(10L);

        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertEquals(null, invoice.getLastError());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void confirmFinalPaymentCancelCheckRejectsRecordedFullPaymentWithOpenItems() throws Exception {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("payment_cancel_failed_final: старая T-Bank ссылка не отменена");
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        assertThrows(ResponseStatusException.class, () -> service.confirmFinalPaymentCancelCheck(10L));
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_cancel_failed_final"));
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
    }

    @Test
    void genericAttentionResolutionRejectsUnresolvedTochkaFinalRef() {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError("tochka_reconciliation_profile_unavailable: ручная проверка");
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        ref.setStatus("CANCEL_FAILED_FINAL");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of());
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(ref));

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.resolveAttention(10L)
        );

        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        assertEquals("CANCEL_FAILED_FINAL", ref.getStatus());
        verify(paymentRefRepository, never()).saveAll(any());
    }

    @Test
    void explicitFinalBankCheckArchivesExactTochkaRefAndUnblocksNewAttempt() throws Exception {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setLastError(
                "payment_cancel_failed_final: платежная ссылка Точки требует ручной проверки банка"
        );
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        ref.setStatus("CANCEL_FAILED_FINAL");
        ref.setReason("tochka_reconciliation_profile_unavailable");

        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(paymentRefRepository.findByInvoiceIdForUpdate(10L)).thenReturn(List.of(ref));
        when(paymentRefRepository.existsByInvoice_IdAndStatusIn(eq(10L), any())).thenAnswer(invocation -> {
            Collection<String> statuses = invocation.getArgument(1);
            return statuses.contains(ref.getStatus());
        });
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.confirmFinalPaymentCancelCheck(10L);

        assertEquals("ARCHIVED", ref.getStatus());
        assertTrue(ref.getReason().startsWith("payment_cancel_manually_checked_by=unknown"));
        assertTrue(ref.getReason().contains("previous=tochka_reconciliation_profile_unavailable"));
        assertEquals(CommonInvoiceStatus.READY, invoice.getStatus());
        assertNull(invoice.getLastError());
        ReflectionTestUtils.invokeMethod(service, "ensureNoBlockingPaymentRefsForNewInit", invoice);
        verify(paymentRefRepository).saveAll(List.of(ref));
    }

    @Test
    void invoiceRefreshArchivesStaleTbankPaymentReferenceBeforeClearingIt() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(200_000L);
        invoice.setPaymentUrl("https://pay/old");

        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        when(paymentRefRepository.findByTbankOrderId("old-order")).thenReturn(Optional.empty());
        when(paymentRefRepository.findByTbankPaymentId("old-payment")).thenReturn(Optional.empty());
        when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");

        service.invoice(10L);

        ArgumentCaptor<CommonInvoicePaymentRef> captor = ArgumentCaptor.forClass(CommonInvoicePaymentRef.class);
        verify(paymentRefRepository).save(captor.capture());
        CommonInvoicePaymentRef ref = captor.getValue();
        assertEquals("old-order", ref.getTbankOrderId());
        assertEquals("old-payment", ref.getTbankPaymentId());
        assertEquals(200_000L, ref.getAmountKopecks());
        assertEquals("CANCEL_PENDING", ref.getStatus());
        assertEquals("remaining_changed", ref.getReason());
        assertEquals(null, invoice.getTbankOrderId());
        assertEquals(null, invoice.getTbankPaymentId());
        verify(tbankClient, never()).cancel(any(), any());
    }

    @Test
    void paidInvoiceRefreshDoesNotCancelConfirmedTbankPaymentReference() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PAID);
        invoice.setAmountKopecks(100_000L);
        invoice.setPaidKopecks(100_000L);
        invoice.setPaidAt(LocalDateTime.now());
        invoice.setTbankOrderId("paid-order");
        invoice.setTbankPaymentId("paid-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        invoice.setPaymentUrl("https://pay/paid");
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        item.setPaid(true);
        item.setPaidAt(LocalDateTime.now());

        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        var response = service.publicInvoice("token");

        assertEquals(CommonInvoiceStatus.PAID.name(), response.status());
        assertFalse(response.payable());
        assertEquals("paid-order", invoice.getTbankOrderId());
        assertEquals("paid-payment", invoice.getTbankPaymentId());
        assertEquals("https://pay/paid", invoice.getPaymentUrl());
        verify(paymentRefRepository, never()).save(any(CommonInvoicePaymentRef.class));
        verify(tbankClient, never()).cancel(any(), any());
    }

    @Test
    void cancelPendingArchivedPaymentsCancelsBankLinkOutsideArchiveTransaction() {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(77L);
        ref.setStatus("CANCEL_PENDING");
        ref.setTbankPaymentId("payment-1");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(77L))
                .thenReturn(Optional.of(ref))
                .thenReturn(Optional.of(ref));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CANCELED",
                "payment-1",
                "old-order",
                100_000L,
                100_000L,
                0L
        ));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(1, processed);
        assertEquals("CANCELED", ref.getStatus());
        verify(tbankClient).cancel(any(), any());
    }

    @Test
    void cancelQueueScopesTbankBeforePaginationAfterTwentyTochkaRows() {
        List<CommonInvoicePaymentRef> allCandidates = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            CommonInvoicePaymentRef tochka = new CommonInvoicePaymentRef();
            tochka.setId(1_000L + index);
            tochka.setProvider(PaymentProfile.PROVIDER_TOCHKA);
            tochka.setStatus("CANCEL_PENDING");
            allCandidates.add(tochka);
        }
        CommonInvoicePaymentRef legacyTbank = new CommonInvoicePaymentRef();
        legacyTbank.setId(1_100L);
        legacyTbank.setProvider(null);
        legacyTbank.setStatus("CANCEL_PENDING");
        legacyTbank.setTbankPaymentId("legacy-payment");
        legacyTbank.setTbankTerminalKey("terminal");
        legacyTbank.setAmountKopecks(100_000L);
        allCandidates.add(legacyTbank);
        paymentRefStore.put(legacyTbank.getId(), legacyTbank);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        )).thenAnswer(invocation -> {
            Pageable pageable = invocation.getArgument(8);
            return allCandidates.stream()
                    .filter(ref -> ref.getProvider() == null
                            || ref.getProvider().isBlank()
                            || PaymentProfile.PROVIDER_TBANK.equalsIgnoreCase(ref.getProvider()))
                    .limit(pageable.getPageSize())
                    .toList();
        });
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CANCELED",
                "legacy-payment",
                "legacy-order",
                100_000L,
                100_000L,
                0L
        ));

        assertEquals(1, service.cancelPendingArchivedPayments(1));
        assertEquals("CANCELED", legacyTbank.getStatus());
        verify(tbankClient).cancel(any(), any());
        verifyNoInteractions(tochkaPaymentProfileResolver);
    }

    @Test
    void cancelPendingArchivedPaymentsSkipsPaidInvoiceRefs() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.PAID);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(84L);
        ref.setInvoice(invoice);
        ref.setStatus("CANCEL_PENDING");
        ref.setTbankPaymentId("payment-1");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(invoiceRepository.findByIdWithAccount(10L)).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentRefRepository.findByIdForUpdate(84L)).thenReturn(Optional.of(ref));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(0, processed);
        assertEquals("ARCHIVED", ref.getStatus());
        assertEquals("paid_invoice_cancel_skipped", ref.getReason());
        verify(paymentRefRepository).save(ref);
        verify(tbankClient, never()).cancel(any(), any());
        var lockOrder = inOrder(
                invoiceOrderRepository,
                accountRepository,
                invoiceRepository,
                paymentRefRepository
        );
        lockOrder.verify(invoiceOrderRepository).findOrderIdsByInvoiceId(10L);
        lockOrder.verify(accountRepository).findByIdWithRelationsForUpdate(1L);
        lockOrder.verify(invoiceRepository).findByIdWithAccountForUpdate(10L);
        lockOrder.verify(invoiceOrderRepository).findMembershipByInvoiceIdForRead(10L);
        lockOrder.verify(paymentRefRepository).findByIdForUpdate(84L);
    }

    @Test
    void cancelPendingArchivedPaymentsRetriesFailedBankLinkAfterDelay() {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(78L);
        ref.setStatus("CANCEL_FAILED");
        ref.setTbankPaymentId("payment-2");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(78L))
                .thenReturn(Optional.of(ref))
                .thenReturn(Optional.of(ref));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CANCELED",
                "payment-2",
                "old-order",
                100_000L,
                100_000L,
                0L
        ));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(1, processed);
        assertEquals("CANCELED", ref.getStatus());
        assertEquals(1, ref.getCancelAttempts());
        verify(tbankClient).cancel(any(), any());
    }

    @Test
    void cancelPendingArchivedPaymentsCancelsLegacyInitConflictWithBankLink() {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(79L);
        ref.setStatus("INIT_CONFLICT");
        ref.setTbankPaymentId("payment-3");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(79L))
                .thenReturn(Optional.of(ref))
                .thenReturn(Optional.of(ref));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CANCELED",
                "payment-3",
                "old-order",
                100_000L,
                100_000L,
                0L
        ));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(1, processed);
        assertEquals("CANCELED", ref.getStatus());
        assertEquals(1, ref.getCancelAttempts());
        verify(tbankClient).cancel(any(), any());
    }

    @Test
    void cancelPendingArchivedPaymentsFinalizesFailedBankLinkAfterLastAttempt() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(80L);
        ref.setInvoice(invoice);
        ref.setStatus("CANCEL_FAILED");
        ref.setCancelAttempts(143);
        ref.setTbankPaymentId("payment-4");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(80L))
                .thenReturn(Optional.of(ref))
                .thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                false,
                "1",
                "declined",
                null,
                "terminal",
                "REJECTED",
                "payment-4",
                "old-order",
                100_000L,
                100_000L,
                0L
        ));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(1, processed);
        assertEquals("CANCEL_FAILED_FINAL", ref.getStatus());
        assertEquals(144, ref.getCancelAttempts());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_cancel_failed_final"));
        verify(tbankClient).cancel(any(), any());
    }

    @Test
    void cancelRefusedForABankRejectedSessionClosesTheLinkAndReturnsTheInvoiceToWork() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setSentAt(LocalDateTime.now().minusDays(57));
        invoice.setLastReminderAt(LocalDateTime.now().minusDays(1));
        invoice.setLastError(CommonInvoiceCancellationService.EXPIRED_LINK_ATTENTION_PREFIX + " и отправлена на отмену");
        CommonInvoicePaymentRef ref = expiredArchivedRef(invoice, "CANCEL_FAILED", 60);
        stubArchivedCancel(invoice, ref, false);
        when(tbankClient.getState(any(), eq("payment-old"))).thenReturn(new TbankGetStateResponse(
                true, "0", null, null, "terminal", "REJECTED", "payment-old", "old-order", 250_000L));

        assertEquals(1, service.cancelPendingArchivedPayments(20));

        assertEquals("CANCELED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.REMINDER, invoice.getStatus());
        assertNull(invoice.getLastError());
        verify(tbankClient).cancel(any(), any());
        verify(tbankClient).getState(any(), eq("payment-old"));
    }

    @Test
    void cancelRefusedWhileTheBankSessionIsStillOpenKeepsTheInvoiceForTheNextCheck() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setSentAt(LocalDateTime.now().minusDays(57));
        invoice.setLastError(CommonInvoiceCancellationService.EXPIRED_LINK_ATTENTION_PREFIX + " и отправлена на отмену");
        CommonInvoicePaymentRef ref = expiredArchivedRef(invoice, "CANCEL_PENDING", 0);
        stubArchivedCancel(invoice, ref, false);
        when(tbankClient.getState(any(), eq("payment-old"))).thenReturn(new TbankGetStateResponse(
                true, "0", null, null, "terminal", "CONFIRMED", "payment-old", "old-order", 250_000L));

        assertEquals(1, service.cancelPendingArchivedPayments(20));

        assertEquals("CANCEL_FAILED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith(CommonInvoiceCancellationService.EXPIRED_LINK_ATTENTION_PREFIX));
    }

    @Test
    void anotherOpenPaymentKeepsTheExpiredLinkInvoiceForAManualCheck() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setSentAt(LocalDateTime.now().minusDays(57));
        invoice.setLastError(CommonInvoiceCancellationService.EXPIRED_LINK_ATTENTION_PREFIX + " и отправлена на отмену");
        CommonInvoicePaymentRef ref = expiredArchivedRef(invoice, "CANCEL_PENDING", 0);
        stubArchivedCancel(invoice, ref, true);
        when(paymentRefRepository.existsByInvoice_IdAndStatusIn(eq(10L), any())).thenReturn(true);

        assertEquals(1, service.cancelPendingArchivedPayments(20));

        assertEquals("CANCELED", ref.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
    }

    private CommonInvoicePaymentRef expiredArchivedRef(CommonInvoice invoice, String status, int attempts) {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(172L);
        ref.setInvoice(invoice);
        ref.setStatus(status);
        ref.setReason("payment_link_expired_before_replacement");
        ref.setCancelAttempts(attempts);
        ref.setTbankPaymentId("payment-old");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(250_000L);
        return ref;
    }

    private void stubArchivedCancel(CommonInvoice invoice, CommonInvoicePaymentRef ref, boolean bankAccepts) {
        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK), eq("CANCEL_PENDING"), eq("CANCEL_FAILED"), eq("INIT_CONFLICT"),
                eq("CANCELING"), any(LocalDateTime.class), any(LocalDateTime.class), anyInt(), any(Pageable.class)))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(ref.getId())).thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(invoice.getId())).thenReturn(Optional.of(invoice));
        PaymentProfile profile = paymentProfile();
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                bankAccepts, bankAccepts ? "0" : "4",
                bankAccepts ? null : "Не получится изменить статус платежа",
                bankAccepts ? null : "Невозможно отменить транзакцию в статусе REJECTED",
                "terminal", bankAccepts ? "CANCELED" : "REJECTED", "payment-old", "old-order",
                250_000L, 250_000L, 0L));
    }

    @Test
    void cancelPendingArchivedPaymentsMarksInvoiceAttentionWhenStaleCancelingReachedMaxAttempts() {
        CommonBillingAccount account = account();
        CommonInvoice invoice = invoice(account);
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(83L);
        ref.setInvoice(invoice);
        ref.setStatus("CANCELING");
        ref.setCancelAttempts(144);
        ref.setTbankPaymentId("payment-7");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        ref.setUpdatedAt(LocalDateTime.now().minusMinutes(31));

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(83L)).thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(0, processed);
        assertEquals("CANCEL_FAILED_FINAL", ref.getStatus());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertTrue(invoice.getLastError().startsWith("payment_cancel_failed_final"));
        verify(tbankClient, never()).cancel(any(), any());
    }

    @Test
    void cancelPendingArchivedPaymentsRetriesStaleCancelingBankLink() {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(81L);
        ref.setStatus("CANCELING");
        ref.setCancelAttempts(1);
        ref.setTbankPaymentId("payment-5");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        ref.setUpdatedAt(LocalDateTime.now().minusMinutes(31));
        PaymentProfile profile = paymentProfile();
        TbankPaymentProfile runtimeProfile = runtimeProfile();

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(81L))
                .thenReturn(Optional.of(ref))
                .thenReturn(Optional.of(ref));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile);
        when(tbankClient.cancel(any(), any())).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CANCELED",
                "payment-5",
                "old-order",
                100_000L,
                100_000L,
                0L
        ));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(1, processed);
        assertEquals("CANCELED", ref.getStatus());
        assertEquals(2, ref.getCancelAttempts());
        verify(tbankClient).cancel(any(), any());
    }

    @Test
    void cancelPendingArchivedPaymentsLeavesFreshCancelingBankLinkAlone() {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(82L);
        ref.setStatus("CANCELING");
        ref.setCancelAttempts(1);
        ref.setTbankPaymentId("payment-6");
        ref.setTbankTerminalKey("terminal");
        ref.setAmountKopecks(100_000L);
        ref.setUpdatedAt(LocalDateTime.now());

        when(paymentRefRepository.findCancelableRefs(
                eq(PaymentProfile.PROVIDER_TBANK),
                eq("CANCEL_PENDING"),
                eq("CANCEL_FAILED"),
                eq("INIT_CONFLICT"),
                eq("CANCELING"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt(),
                any(Pageable.class)
        ))
                .thenReturn(List.of(ref));
        when(paymentRefRepository.findByIdForUpdate(82L)).thenReturn(Optional.of(ref));

        int processed = service.cancelPendingArchivedPayments(20);

        assertEquals(0, processed);
        assertEquals("CANCELING", ref.getStatus());
        assertEquals(1, ref.getCancelAttempts());
        verify(tbankClient, never()).cancel(any(), any());
    }

    private void assertDuplicateNormalizationSkipsFrozenRoute(boolean bothFrozen) {
        CommonBillingAccount account = account();
        CommonInvoice discoveredA = invoice(account);
        discoveredA.setId(35L);
        discoveredA.setStatus(CommonInvoiceStatus.READY);
        CommonInvoice discoveredB = invoice(account);
        discoveredB.setId(36L);
        discoveredB.setStatus(CommonInvoiceStatus.READY);
        CommonInvoice lockedA = invoice(account);
        lockedA.setId(35L);
        lockedA.setStatus(CommonInvoiceStatus.READY);
        lockedA.setPaymentRouteSelectedAt(LocalDateTime.now());
        lockedA.setPaymentRouteType("MANUAL_EXTERNAL_LINK");
        lockedA.setPaymentRouteManualSource(ManualPaymentSource.MANUAL_TASK);
        lockedA.setPaymentRouteManualTaskId(910L);
        lockedA.setPaymentRouteManualTaskGeneration(2L);
        lockedA.setPaymentRouteManualTaskSourceGeneration("duplicate-35");
        CommonInvoice lockedB = invoice(account);
        lockedB.setId(36L);
        lockedB.setStatus(CommonInvoiceStatus.READY);
        if (bothFrozen) {
            lockedB.setPaymentRouteSelectedAt(LocalDateTime.now());
            lockedB.setPaymentRouteType("MANUAL_MOBILE_BANK");
            lockedB.setPaymentRouteManualSource(ManualPaymentSource.MANUAL_TASK);
            lockedB.setPaymentRouteManualTaskId(911L);
            lockedB.setPaymentRouteManualTaskGeneration(3L);
            lockedB.setPaymentRouteManualTaskSourceGeneration("duplicate-36");
        }

        when(invoiceRepository.findAccountIdsWithDuplicateCurrentInvoices(any()))
                .thenReturn(List.of(1L));
        when(accountRepository.findByIdWithRelations(1L)).thenReturn(Optional.of(account));
        when(accountRepository.findByIdWithRelationsForUpdate(1L)).thenReturn(Optional.of(account));
        when(invoiceRepository.findCurrentForAccount(eq(1L), any(), any(Pageable.class)))
                .thenReturn(List.of(discoveredB, discoveredA));
        when(invoiceOrderRepository.findBindingsByInvoiceIds(any())).thenReturn(List.of());
        when(invoiceRepository.findByIdWithAccount(35L)).thenReturn(Optional.of(discoveredA));
        when(invoiceRepository.findByIdWithAccount(36L)).thenReturn(Optional.of(discoveredB));
        when(invoiceRepository.findByIdWithAccountForUpdate(35L)).thenReturn(Optional.of(lockedA));
        when(invoiceRepository.findByIdWithAccountForUpdate(36L)).thenReturn(Optional.of(lockedB));
        when(invoiceBoardQueryRepository.findPage(
                eq("Все"), eq(""), eq(null),
                org.mockito.ArgumentMatchers.<Set<Long>>isNull(),
                eq(false), eq(0), eq(20), any(LocalDateTime.class)
        )).thenReturn(new CommonInvoiceBoardQueryRepository.PageSelection(List.of(), 0L, 0));

        CommonBillingService.ManagerBoardPage page = service.managerBoardPage(
                "Все", "", null, null, "desc", 0, 20);

        assertTrue(page.cards().isEmpty());
        assertEquals(CommonInvoiceStatus.READY, lockedA.getStatus());
        assertEquals("duplicate-35", lockedA.getPaymentRouteManualTaskSourceGeneration());
        assertEquals(CommonInvoiceStatus.READY, lockedB.getStatus());
        if (bothFrozen) {
            assertEquals("duplicate-36", lockedB.getPaymentRouteManualTaskSourceGeneration());
        }
        verify(invoiceOrderRepository, never()).saveAll(any());
        verify(invoiceRepository, never()).save(any(CommonInvoice.class));
        verifyNoInteractions(taskReceiptIntegrationService);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void archivedInvoiceDoesNotReviveWhenStandalonePaymentIsConfirmed(boolean alreadyRecorded) {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        Order order = order(101L);
        order.setStatus(status("Оплачено"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setAmountKopecks(150_000L);
        PaymentLink link = confirmedStandaloneBankPayment(501L, order, 150_000L);
        if (alreadyRecorded) {
            item.setPaid(true);
            item.setPaidAt(link.getPaidAt());
            item.setSourcePaymentLinkId(link.getId());
            item.setPaymentMethod("TBANK");
        }
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(link));
        when(invoiceOrderRepository.findByOrderIdWithInvoice(101L)).thenReturn(Optional.of(item));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));

        assertFalse(service.applyConfirmedOrderPayment(101L, link.getPaidAt(), "Подтверждён отдельный платёж"));
        assertFalse(service.applyConfirmedOrderPayment(101L, link.getPaidAt(), "Повтор подтверждения"));

        assertArchivedInvoiceHistory(invoice);
        assertEquals(alreadyRecorded, item.isPaid());
        assertEquals(alreadyRecorded ? 501L : null, item.getSourcePaymentLinkId());
        assertEquals(alreadyRecorded ? link.getPaidAt() : null, item.getPaidAt());
        assertEquals("Оплачено", order.getStatus().getTitle());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals(150_000L, link.getConfirmedAmountKopecks());
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(anyLong());
        verify(invoiceRepository, never()).save(any());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verifyNoInteractions(orderTransactionService, messageSender, nextOrderRequestService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"refresh", "recalculate", "prepayment"})
    void archivedInvoiceAmountsAndPrepaymentsKeepTheFinancialSnapshot(String operation) {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        CommonInvoiceOrder paid = item(invoice, order(101L));
        paid.setAmountKopecks(150_000L);
        paid.setPaid(true);
        paid.setSourcePaymentLinkId(501L);
        CommonInvoiceOrder unpaid = item(invoice, order(102L));
        unpaid.setAmountKopecks(300_000L);
        unpaid.setReady(false);
        List<CommonInvoiceOrder> items = List.of(paid, unpaid);
        CommonInvoiceSettlementService settlement =
                (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");
        lenient().when(paymentRefRepository.sumAmountKopecksByInvoiceIdAndStatus(10L, "PREPAID"))
                .thenReturn(450_000L);

        switch (operation) {
            case "refresh" -> settlement.refreshInvoiceAmounts(invoice, items,
                    Map.of(102L, BigDecimal.valueOf(7000)), Map.of(102L, false));
            case "recalculate" -> settlement.recalculateInvoice(invoice, items);
            case "prepayment" -> assertFalse(settlement.applyCommonInvoicePrepaymentIfReady(invoice, items));
            default -> throw new AssertionError(operation);
        }

        assertArchivedInvoiceHistory(invoice);
        assertEquals(300_000L, unpaid.getAmountKopecks());
        assertFalse(unpaid.isReady());
        assertFalse(unpaid.isPaid());
        assertEquals(501L, paid.getSourcePaymentLinkId());
        verify(invoiceRepository, never()).save(any());
        verify(invoiceOrderRepository, never()).saveAll(any());
        verifyNoInteractions(paymentRefRepository, orderTransactionService, messageSender,
                paymentIssueReminderService, badReviewTaskService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pay", "detach"})
    void archivedInvoicePositionsCannotBeChanged(String command) {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));

        ResponseStatusException rejected = assertThrows(ResponseStatusException.class, () -> {
            if (command.equals("pay")) service.markOrderPaid(10L, 101L);
            else service.detachOrder(10L, 101L);
        });

        assertEquals(HttpStatus.CONFLICT, rejected.getStatusCode());
        assertTrue(rejected.getReason().contains("Закрытый общий счет"));
        assertArchivedInvoiceHistory(invoice);
        verify(invoiceRepository, never()).save(any());
        verify(invoiceOrderRepository, never()).save(any());
        verify(invoiceOrderRepository, never()).delete(any());
        verifyNoInteractions(orderTransactionService, orderStatusTransitionService, messageSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invoice", "position", "order"})
    void archivedInvoiceWithAnyConfirmedPaymentCannotRestoreOrders(String evidence) {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        if (!evidence.equals("invoice")) invoice.setPaidKopecks(0);
        Order order = order(101L);
        order.setStatus(status(evidence.equals("order") ? "Оплачено" : "Архив"));
        CommonInvoiceOrder item = item(invoice, order);
        item.setPaid(evidence.equals("position"));
        item.setArchiveSourceOrderStatusTitle("На проверке");
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(10L)).thenReturn(List.of(item));

        ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> service.restoreLiveArchivedInvoice(10L, () -> "manager"));

        assertEquals(HttpStatus.CONFLICT, rejected.getStatusCode());
        assertTrue(rejected.getReason().contains("с подтвержденной оплатой"));
        assertEquals(CommonInvoiceStatus.ARCHIVED, invoice.getStatus());
        assertEquals("token", invoice.getToken());
        assertEquals("MANUAL_ARCHIVE", invoice.getCloseReason());
        assertEquals(evidence.equals("order") ? "Оплачено" : "Архив", order.getStatus().getTitle());
        verify(invoiceRepository, never()).save(any());
        verifyNoInteractions(orderStatusTransitionService, orderTransactionService, messageSender);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentLinkStatus.class, names = {"CREATED", "INITIATED", "CONFIRMED"})
    void archivedPublicPaymentTokenCannotSynchronizeOrCancelStandaloneRoutes(PaymentLinkStatus linkStatus) {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        Order order = order(101L);
        CommonInvoiceOrder item = item(invoice, order);
        PaymentLink link = confirmedStandaloneBankPayment(501L, order, 150_000L);
        link.setStatus(linkStatus);
        when(invoiceOrderRepository.findOrderIdsByInvoiceToken("token")).thenReturn(List.of(101L));
        when(orderAggregateMutationLockService.lock(101L)).thenReturn(order);
        when(paymentLinkRepository.findByOrderIdForUpdate(101L)).thenReturn(List.of(link));
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(10L)).thenReturn(List.of(item));

        ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "preparePaymentInit", "token", "client@example.com"));

        assertEquals(HttpStatus.CONFLICT, rejected.getStatusCode());
        assertEquals("Архивный общий счет недоступен для оплаты", rejected.getReason());
        assertArchivedInvoiceHistory(invoice);
        assertEquals(linkStatus, link.getStatus());
        assertFalse(item.isPaid());
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(anyLong());
        verify(invoiceRepository, never()).save(any());
        verify(paymentLinkRepository, never()).saveAll(any());
        verifyNoInteractions(tbankClient, tochkaClient, taskReceiptIntegrationService, messageSender);
    }

    @ParameterizedTest
    @ValueSource(strings = {"T_BANK", "TOCHKA"})
    void repeatedBankConfirmationWhileBadReviewAmountIsOnHoldPreservesOneReceipt(String provider) {
        CommonInvoice invoice = invoice(account());
        invoice.setStatus(CommonInvoiceStatus.NEEDS_ATTENTION);
        invoice.setAmountKopecks(100_000L);
        String hold = CommonInvoiceMembershipWorkflow.BAD_REVIEW_SUPPLEMENT_REQUIRED + " order=101;task=11";
        invoice.setLastError(hold);
        CommonInvoicePaymentRef ref;
        if (PaymentProfile.PROVIDER_TOCHKA.equals(provider)) {
            ref = tochkaCancelPendingRef(invoice);
            ref.setStatus("CURRENT");
            ref.setReason("tochka_payment_created:init");
            var settlement = (CommonInvoiceSettlementService) ReflectionTestUtils.getField(service, "settlementService");
            var confirmation = new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR, "APPROVED", "sbp");
            settlement.applyTochkaPaymentObservation(invoice, ref, confirmation, null, "webhook");
            settlement.applyTochkaPaymentObservation(invoice, ref, confirmation, null, "reconciliation");
        } else {
            invoice.setTbankOrderId("old-order");
            invoice.setTbankPaymentId("old-payment");
            invoice.setTbankTerminalKey("terminal");
            invoice.setTbankPaymentAmountKopecks(100_000L);
            ref = paymentRef(44L, invoice, "CURRENT", "old-order", "old-payment", "terminal", 100_000L);
            paymentRefStore.put(ref.getId(), ref);
            var payload = confirmedWebhookPayload();
            var profile = paymentProfile();
            when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
            when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
            when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
            when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);
            assertTrue(service.handleTbankWebhook(payload));
            assertTrue(service.handleTbankWebhook(payload));
        }
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals(hold, invoice.getLastError());
        assertEquals(100_000L, invoice.getAmountKopecks());
        assertEquals(0L, invoice.getPaidKopecks());
        assertEquals("CONFIRMED", ref.getStatus());
        assertEquals("bad_review_prior_amount_paid", ref.getReason());
        assertEquals(1, paymentRefStore.size());
        verifyNoInteractions(orderTransactionService, messageSender);
    }

    @Test
    void lateCurrentTbankConfirmationForArchivedInvoicePreservesReceiptForReconciliation() throws Exception {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        invoice.setTbankOrderId("old-order");
        invoice.setTbankPaymentId("old-payment");
        invoice.setTbankTerminalKey("terminal");
        invoice.setTbankPaymentAmountKopecks(100_000L);
        CommonInvoicePaymentRef ref = paymentRef(44L, invoice, "CURRENT",
                "old-order", "old-payment", "terminal", 100_000L);
        paymentRefStore.put(ref.getId(), ref);
        Map<String, String> payload = confirmedWebhookPayload();
        PaymentProfile profile = paymentProfile();
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(profile));
        when(paymentProfileService.toRuntimeForTerminal(profile, "terminal")).thenReturn(runtimeProfile());
        when(tokenSigner.matches(payload, "password", "token")).thenReturn(true);

        assertTrue(service.handleTbankWebhook(payload));
        String firstAttentionReason = invoice.getLastError();
        assertNull(invoice.getTbankOrderId());
        assertNull(invoice.getTbankPaymentId());

        assertTrue(service.handleTbankWebhook(payload));

        assertEquals(firstAttentionReason, invoice.getLastError());
        assertEquals("confirmed_after_terminal_status", ref.getReason());
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(anyLong());
        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals("CONFIRMED", ref.getStatus());
        assertEquals("CONFIRMED", ref.getProviderStatus());
        assertEquals(100_000L, ref.getAmountKopecks());
        assertEquals(150_000L, invoice.getPaidKopecks());
        assertEquals(450_000L, invoice.getAmountKopecks());
        assertEquals("MANUAL_ARCHIVE", invoice.getCloseReason());
        assertNull(invoice.getNextReminderAt());
        assertTrue(invoice.getLastError().startsWith("late_tbank_payment:"));
        verifyNoInteractions(orderTransactionService, messageSender);
    }

    @ParameterizedTest
    @EnumSource(value = CommonInvoiceStatus.class, names = {"ARCHIVED", "UNPAID", "BAN", "DISABLED"})
    void repeatedLateTochkaConfirmationForTerminalInvoiceRequiresExplicitReconciliation(
            CommonInvoiceStatus terminalStatus) {
        CommonInvoice invoice = archivedInvoiceWithHistory();
        invoice.setStatus(terminalStatus);
        PaymentProfile entityProfile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        CommonInvoicePaymentRef ref = tochkaCancelPendingRef(invoice);
        ref.setStatus("CURRENT");
        ref.setReason("tochka_payment_created:init");
        paymentRefStore.put(ref.getId(), ref);
        TochkaAcquiringInternetPaymentWebhook webhook = new TochkaAcquiringInternetPaymentWebhook(
                "CUST00001", BigDecimal.valueOf(1000), "sbp", "tochka-operation-10",
                "transaction-10", "Репутационные услуги", null, "123456789012345",
                "acquiringInternetPayment", null, null, "APPROVED", "ci-10-refund",
                null, null, null);
        when(paymentRefRepository.findByProviderAndProviderOrderId(
                PaymentProfile.PROVIDER_TOCHKA, "ci-10-refund")).thenReturn(Optional.of(ref));
        when(invoiceRepository.findByIdWithAccountForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(entityProfile);
        when(paymentProfileService.isTochkaProvider(entityProfile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(entityProfile)).thenReturn(runtime);
        when(tochkaPaymentOperationMapper.map(any(PaymentOperation.class), any(), eq(false))).thenReturn(
                new MappedPayment(PaymentLinkStatus.CONFIRMED, PaymentMethod.SBP_QR, "APPROVED", "sbp"));

        assertTrue(service.handleTochkaWebhook(webhook));
        String firstAttentionReason = invoice.getLastError();
        assertTrue(firstAttentionReason.startsWith("late_payment_tochka:"));

        assertTrue(service.handleTochkaWebhook(webhook));

        assertEquals(CommonInvoiceStatus.NEEDS_ATTENTION, invoice.getStatus());
        assertEquals(firstAttentionReason, invoice.getLastError());
        assertEquals("CONFIRMED", ref.getStatus());
        assertEquals("APPROVED", ref.getProviderStatus());
        assertEquals("late_tochka_payment_after_terminal_invoice:webhook", ref.getReason());
        assertEquals(100_000L, ref.getAmountKopecks());
        assertEquals(450_000L, invoice.getAmountKopecks());
        assertEquals(150_000L, invoice.getPaidKopecks());
        assertEquals("MANUAL_ARCHIVE", invoice.getCloseReason());
        assertEquals(LocalDateTime.of(2026, 7, 30, 21, 31, 26), invoice.getClosedAt());
        assertNull(invoice.getNextReminderAt());
        verify(invoiceOrderRepository, never()).findByInvoiceIdWithOrders(anyLong());
        verifyNoInteractions(orderTransactionService, messageSender);
    }


    private CommonInvoice archivedInvoiceWithHistory() {
        CommonInvoice invoice = invoice(account());
        invoice.getAccount().setEnabled(false);
        invoice.setStatus(CommonInvoiceStatus.ARCHIVED);
        invoice.setAmountKopecks(450_000L);
        invoice.setPaidKopecks(150_000L);
        invoice.setPreviousStatus("COLLECTING");
        invoice.setClosedAt(LocalDateTime.of(2026, 7, 30, 21, 31, 26));
        invoice.setClosedBy("manager");
        invoice.setCloseReason("MANUAL_ARCHIVE");
        return invoice;
    }

    private void assertArchivedInvoiceHistory(CommonInvoice invoice) {
        assertEquals(CommonInvoiceStatus.ARCHIVED, invoice.getStatus());
        assertEquals(450_000L, invoice.getAmountKopecks());
        assertEquals(150_000L, invoice.getPaidKopecks());
        assertEquals("COLLECTING", invoice.getPreviousStatus());
        assertEquals(LocalDateTime.of(2026, 7, 30, 21, 31, 26), invoice.getClosedAt());
        assertEquals("manager", invoice.getClosedBy());
        assertEquals("MANUAL_ARCHIVE", invoice.getCloseReason());
        assertNull(invoice.getNextReminderAt());
        assertNull(invoice.getLastError());
    }

    private CommonBillingAccount account() {
        CommonBillingAccount account = new CommonBillingAccount();
        account.setId(1L);
        account.setName("Общий плательщик");
        return account;
    }

    private CommonInvoice invoice(CommonBillingAccount account) {
        CommonInvoice invoice = new CommonInvoice();
        invoice.setId(10L);
        invoice.setAccount(account);
        invoice.setToken("token");
        invoice.setTitle("Общий счет");
        invoice.setStatus(CommonInvoiceStatus.INVOICED);
        return invoice;
    }

    private CommonInvoiceOrder item(CommonInvoice invoice, Order order) {
        CommonInvoiceOrder item = new CommonInvoiceOrder();
        item.setInvoice(invoice);
        item.setOrder(order);
        item.setReady(true);
        item.setAmountKopecks(100_000L);
        return item;
    }

    private void stubLockedInvoice(CommonInvoice invoice, CommonInvoiceOrder item, Order order) {
        lenient().when(invoiceOrderRepository.findByOrderIdWithInvoice(order.getId())).thenReturn(Optional.of(item));
        when(invoiceOrderRepository.findOrderIdsByInvoiceId(invoice.getId())).thenReturn(List.of(order.getId()));
        when(orderAggregateMutationLockService.lock(order.getId())).thenReturn(order);
        when(invoiceRepository.findByIdWithAccount(invoice.getId())).thenReturn(Optional.of(invoice));
        when(accountRepository.findByIdWithRelationsForUpdate(invoice.getAccount().getId()))
                .thenReturn(Optional.of(invoice.getAccount()));
        when(invoiceRepository.findByIdWithAccountForUpdate(invoice.getId())).thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findMembershipByInvoiceIdForRead(invoice.getId())).thenReturn(List.of(item));
    }

    private void stubPaymentModeChangeInvoice(CommonInvoice invoice, CommonInvoiceOrder item, Order order) {
        stubLockedInvoice(invoice, item, order);
        lenient().when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId())).thenReturn(List.of(item));
        lenient().when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1000));
        lenient().when(orderRepository.findOrderListRows(any())).thenReturn(List.of());
        lenient().when(properties.getPublicBaseUrl()).thenReturn("https://o-ogo.ru");
    }

    private PaymentLink confirmedStandaloneBankPayment(Long id, Order order, long amountKopecks) {
        PaymentLink link = new PaymentLink();
        link.setId(id);
        link.setOrder(order);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(com.hunt.otziv.payments.model.PaymentMethod.BANK_FORM);
        link.setAmountKopecks(amountKopecks);
        link.setConfirmedAmountKopecks(amountKopecks);
        link.setPaidAt(LocalDateTime.of(2026, 8, 4, 12, 0).plusSeconds(id == null ? 0 : id));
        link.setTbankPaymentId("payment-" + id);
        link.setTbankOrderId("order-" + id);
        link.setTbankTerminalKey("terminal");
        return link;
    }

    private CommonInvoicePaymentRef paymentRef(
            Long id,
            CommonInvoice invoice,
            String status,
            String orderId,
            String paymentId,
            String terminalKey,
            Long amountKopecks
    ) {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(id);
        ref.setInvoice(invoice);
        ref.setStatus(status);
        ref.setTbankOrderId(orderId);
        ref.setTbankPaymentId(paymentId);
        ref.setTbankTerminalKey(terminalKey);
        ref.setAmountKopecks(amountKopecks);
        return ref;
    }

    private String paymentEvidenceToken(
            CommonInvoice invoice,
            List<CommonInvoicePaymentRef> refs
    ) {
        String token = ReflectionTestUtils.invokeMethod(service, "paymentEvidenceToken", invoice, refs);
        assertNotNull(token);
        return token;
    }

    private String unsentPaymentInitTlsError() {
        return "payment_init_exception: I/O error on POST request for "
                + "\"https://securepay.tinkoff.ru/v2/Init\": (certificate_unknown) "
                + "PKIX path building failed: "
                + "sun.security.provider.certpath.SunCertPathBuilderException: "
                + "unable to find valid certification path to requested target; "
                + "проверьте банк вручную перед повторной оплатой";
    }

    private CommonInvoiceOrderRepository.OrderInvoiceBindingView binding(
            Long orderId,
            Long invoiceId,
            Long accountId
    ) {
        return new CommonInvoiceOrderRepository.OrderInvoiceBindingView() {
            @Override
            public Long getOrderId() {
                return orderId;
            }

            @Override
            public Long getInvoiceId() {
                return invoiceId;
            }

            @Override
            public Long getAccountId() {
                return accountId;
            }
        };
    }

    private Order order(Long id) {
        Order order = new Order();
        order.setId(id);
        order.setSum(BigDecimal.valueOf(1000));
        order.setStatus(status("Ожидает общего счета"));
        Company company = company();
        company.setManager(eligibleManager(700L));
        order.setCompany(company);
        return order;
    }

    private OrderStatus status(String title) {
        OrderStatus status = new OrderStatus();
        status.setTitle(title);
        return status;
    }

    private Company company() {
        Company company = new Company();
        company.setId(20L);
        company.setTitle("Компания");
        return company;
    }

    private Company company(Long id, Manager manager) {
        Company company = company();
        company.setId(id);
        company.setManager(manager);
        return company;
    }

    private Manager manager(Long id) {
        Manager manager = new Manager();
        manager.setId(id);
        return manager;
    }

    private Manager eligibleManager(Long id) {
        Manager manager = manager(id);
        User managerUser = user(id + 10_000L, "manager-" + id);
        managerUser.setActive(true);
        Role role = new Role();
        role.setName("ROLE_MANAGER");
        managerUser.setRoles(List.of(role));
        manager.setUser(managerUser);
        return manager;
    }

    private User user(Long id, String username) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        return user;
    }

    private void authenticateManager(Manager visibleManager) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "manager",
                "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))
        ));
        User user = user(77L, "manager");
        when(managerPermissionService.hasRole(any(), eq("ADMIN"))).thenReturn(false);
        when(managerPermissionService.hasRole(any(), eq("OWNER"))).thenReturn(false);
        when(managerPermissionService.hasRole(any(), eq("MANAGER"))).thenReturn(true);
        when(userService.findByUserName("manager")).thenReturn(Optional.of(user));
        when(managerRepository.findByUserId(77L)).thenReturn(Optional.of(visibleManager));
    }

    private void authenticateAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin",
                "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        ));
        when(managerPermissionService.hasRole(any(), eq("ADMIN"))).thenReturn(true);
        when(managerPermissionService.hasAnyRole(any(), eq("ADMIN"), eq("OWNER"))).thenReturn(true);
    }

    private PaymentProfile paymentProfile() {
        PaymentProfile profile = new PaymentProfile();
        profile.setId(1L);
        profile.setCode(TbankPaymentProfile.PRIMARY_CODE);
        profile.setName("Основной магазин");
        profile.setProvider(PaymentProfile.PROVIDER_TBANK);
        profile.setTerminalKey("terminal");
        profile.setPasswordEnvKey("OTZIV_PAYMENTS_TBANK_PASSWORD");
        profile.setEnabled(true);
        profile.setDefaultProfile(true);
        profile.setTestMode(false);
        return profile;
    }

    private TochkaPaymentProfile stubTochkaCommonPayment(
            CommonInvoice invoice,
            CommonInvoiceOrder item
    ) {
        PaymentProfile profile = tochkaEntityProfile();
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        when(runtimeSettingsService.isPaymentLinksEnabled()).thenReturn(true);
        when(invoiceRepository.findByTokenWithAccountForUpdate("token")).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findByIdWithAccountForUpdate(invoice.getId()))
                .thenReturn(Optional.of(invoice));
        when(invoiceOrderRepository.findByInvoiceIdWithOrders(invoice.getId())).thenReturn(List.of(item));
        when(badReviewTaskService.getPayableSum(item.getOrder())).thenReturn(BigDecimal.valueOf(1000));
        when(invoiceRouteSelector.selectCommonInvoiceRoute(any(), anyLong())).thenReturn(
                new PaymentRouteSelection(
                        TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK,
                        2L,
                        "TOCHKA",
                        "Точка Банк",
                        "123456789012345",
                        null,
                        null,
                        null,
                        "",
                        "",
                        "",
                        "",
                        "",
                        ""
                )
        );
        when(paymentProfileService.lockByIdForRouting(2L)).thenReturn(profile);
        when(paymentProfileService.isTochkaProvider(profile)).thenReturn(true);
        when(tochkaPaymentProfileResolver.resolve(profile)).thenReturn(runtime);
        lenient().when(properties.successUrl()).thenReturn("https://o-ogo.ru/pay/success");
        lenient().when(properties.failUrl()).thenReturn("https://o-ogo.ru/pay/fail");
        return runtime;
    }

    private PaymentProfile tochkaEntityProfile() {
        PaymentProfile profile = new PaymentProfile();
        profile.setId(2L);
        profile.setCode("TOCHKA");
        profile.setName("Точка Банк");
        profile.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        profile.setTerminalKey("123456789012345");
        profile.setEnabled(true);
        profile.setTestMode(true);
        return profile;
    }

    private TochkaPaymentProfile tochkaRuntimeProfile() {
        return new TochkaPaymentProfile(
                2L,
                "TOCHKA",
                "Точка Банк",
                true,
                "CUST00001",
                "123456789012345",
                "jwt-token",
                "CloudKassir",
                true,
                TochkaTaxSystemCode.USN_INCOME,
                TochkaVatType.NONE,
                TochkaPaymentMethod.FULL_PAYMENT,
                TochkaPaymentObject.SERVICE,
                "шт.",
                "Репутационные услуги",
                List.of(TochkaPaymentMode.SBP, TochkaPaymentMode.CARD),
                Duration.ofMinutes(20)
        );
    }

    private CreatePaymentResponse validTochkaCreateResponse(String paymentLinkId) {
        return new CreatePaymentResponse(new CreatePaymentResponseData(
                "Репутационные услуги",
                "CREATED",
                BigDecimal.valueOf(1000),
                "tochka-operation-10",
                "https://merch.securepaytb.ru/pay/common-10",
                "123456789012345",
                paymentLinkId,
                List.of("sbp", "card"),
                "CUST00001"
        ));
    }

    private CreatePaymentResponse createResponse(
            CreatePaymentResponse source,
            String operationId,
            String paymentLinkId,
            String customerCode,
            String merchantId,
            BigDecimal amount,
            List<String> paymentModes
    ) {
        CreatePaymentResponseData data = source.data();
        return new CreatePaymentResponse(new CreatePaymentResponseData(
                data.purpose(),
                data.status(),
                amount == null ? data.amount() : amount,
                operationId == null ? data.operationId() : operationId,
                data.paymentLink(),
                merchantId == null ? data.merchantId() : merchantId,
                paymentLinkId == null ? data.paymentLinkId() : paymentLinkId,
                paymentModes == null ? data.paymentMode() : paymentModes,
                customerCode == null ? data.customerCode() : customerCode
        ));
    }

    private CommonInvoicePaymentRef tochkaCancelPendingRef(CommonInvoice invoice) {
        CommonInvoicePaymentRef ref = new CommonInvoicePaymentRef();
        ref.setId(700L);
        ref.setInvoice(invoice);
        ref.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        ref.setPaymentProfileId(2L);
        ref.setProviderOrderId("ci-10-refund");
        ref.setProviderPaymentId("tochka-operation-10");
        ref.setProviderMerchantId("123456789012345");
        ref.setProviderPaymentMode("sbp,card");
        ref.setProviderTestMode(true);
        ref.setProviderStatus("APPROVED");
        ref.setProviderExpiresAt(LocalDateTime.now().plusMinutes(15));
        ref.setAmountKopecks(100_000L);
        ref.setStatus("CANCEL_PENDING");
        ref.setReason("route_change_waiting_refund");
        ref.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        ref.setUpdatedAt(LocalDateTime.now().minusMinutes(5));
        return ref;
    }

    private PaymentOperation tochkaOperation(String status, String paymentType) {
        return new PaymentOperation(
                "CUST00001",
                "usn_income",
                paymentType,
                "provider-payment-10",
                "transaction-10",
                "2026-08-30T04:00:00Z",
                BigDecimal.valueOf(1000),
                status,
                "tochka-operation-10",
                "https://merch.securepaytb.ru/pay/common-10",
                "123456789012345",
                "2026-08-30T04:01:00Z",
                "ci-10-refund",
                List.of()
        );
    }

    private void stubSuccessfulTbankInit(String paymentId, String paymentUrl) {
        doAnswer(invocation -> {
            TbankPaymentProfile profile = invocation.getArgument(0);
            TbankInitCommand command = invocation.getArgument(1);
            return new TbankInitResponse(
                    true,
                    "0",
                    null,
                    null,
                    profile.terminalKey(),
                    "NEW",
                    paymentId,
                    command.orderId(),
                    command.amountKopecks(),
                    paymentUrl
            );
        }).when(tbankClient).init(any(), any());
    }

    private TbankPaymentProfile runtimeProfile() {
        return new TbankPaymentProfile(
                1L,
                TbankPaymentProfile.PRIMARY_CODE,
                "Основной магазин",
                true,
                "terminal",
                "password",
                false
        );
    }

    private ContractorPaymentRequisitesSnapshot requisites(
            Long allocationId,
            String recipient,
            String phone,
            String bank,
            String comment
    ) {
        return new ContractorPaymentRequisitesSnapshot(
                allocationId,
                recipient,
                phone,
                bank,
                comment
        );
    }

    private Map<String, String> confirmedWebhookPayload() {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "old-order");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "old-payment");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "100000");
        payload.put("Token", "token");
        return payload;
    }

    // ---- The receipt time of a manual payment is the server's clock ----

    @Test
    void manualPaymentTimeIsTheServersClockNotTheDevices() {
        // 21:44 on the device (another time zone) while the server is already in the next day.
        CommonManualPaymentAttributionRequest sent = receiptSentAt("device-clock", LocalDateTime.of(2026, 11, 10, 21, 44, 29, 610_000_000));

        CommonManualPaymentAttributionRequest timed = manualPayments().withServerReceiptTime(10L, sent);

        assertEquals(sent, timed.withEffectiveAt(sent.effectiveAt()), "everything but the time is passed on as sent");
        assertTrue(Duration.between(timed.effectiveAt(), LocalDateTime.now()).abs().toSeconds() < 60);
        assertEquals(0, timed.effectiveAt().getNano() % 1_000_000, "milliseconds: the value survives the database unchanged");
    }

    @Test
    void deviceClockAheadOfTheServerNoLongerPutsTheReceiptIntoTheFuture() {
        CommonManualPaymentAttributionRequest sent = receiptSentAt("device-ahead", LocalDateTime.now().plusHours(5));

        CommonManualPaymentAttributionRequest timed = manualPayments().withServerReceiptTime(10L, sent);

        assertFalse(timed.effectiveAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void repeatedManualPaymentKeepsTheReceiptTimeAlreadyRecorded() {
        LocalDateTime recorded = LocalDateTime.of(2026, 11, 11, 10, 44, 58, 235_000_000);
        when(commonManualPaymentAttributionCoordinator.recordedReceiptTime(10L, "repeat")).thenReturn(Optional.of(recorded));

        CommonManualPaymentAttributionRequest timed = manualPayments().withServerReceiptTime(10L,
                receiptSentAt("repeat", LocalDateTime.of(2026, 11, 10, 21, 50)));

        assertEquals(recorded, timed.effectiveAt());
        verify(ownerReceipts, never()).reportedReceiptTime(anyLong(), any());
    }

    @Test
    void ownerDecisionKeepsTheReceiptTimeOfTheManagersReport() {
        LocalDateTime reported = LocalDateTime.of(2026, 11, 11, 9, 15, 0, 120_000_000);
        when(ownerReceipts.reportedReceiptTime(10L, "owner-report")).thenReturn(Optional.of(reported));

        // Whatever the owner's device sends, the staged report stays the same request.
        CommonManualPaymentAttributionRequest timed = manualPayments().withServerReceiptTime(10L,
                receiptSentAt("owner-report", LocalDateTime.of(2026, 11, 11, 4, 20)));

        assertEquals(reported, timed.effectiveAt());
    }

    private CommonInvoiceManualPaymentWorkflow manualPayments() {
        return (CommonInvoiceManualPaymentWorkflow) ReflectionTestUtils.getField(service, "manualPaymentWorkflow");
    }

    private static CommonManualPaymentAttributionRequest receiptSentAt(String key, LocalDateTime deviceTime) {
        return new CommonManualPaymentAttributionRequest(key, true, true, deviceTime, "Клиент перевёл специалисту", "",
                List.of(new CommonManualPaymentAttributionRowRequest("specialist", ContractorRecipientType.SPECIALIST, 7L, 100_000L)));
    }

    /** The request as the workflow passes it on: everything the manager sent, with the server's receipt time. */
    private static CommonManualPaymentAttributionRequest serverTimed(CommonManualPaymentAttributionRequest sent) {
        return argThat(passed -> passed != null
                && passed.withEffectiveAt(sent.effectiveAt()).equals(sent)
                && !passed.effectiveAt().equals(sent.effectiveAt())
                && Duration.between(passed.effectiveAt(), LocalDateTime.now()).abs().toMinutes() < 2);
    }
}
