package com.hunt.otziv.payments;

import com.hunt.otziv.bad_reviews.dto.BadReviewTaskSummary;
import com.hunt.otziv.bad_reviews.service.BadReviewTaskService;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.model.Filial;
import com.hunt.otziv.client_messages.service.PaymentInvoiceRetryScheduler;
import com.hunt.otziv.common_billing.api.CommonInvoicePaymentOperations;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.contractor_payments.dto.ContractorPaymentRequisitesSnapshot;
import com.hunt.otziv.contractor_payments.dto.ManualCardPaymentContextResponse;
import com.hunt.otziv.contractor_payments.dto.ManualCardPaymentRecipientResponse;
import com.hunt.otziv.contractor_payments.model.ContractorPaymentAllocation;
import com.hunt.otziv.contractor_payments.model.ContractorCashDestinationKind;
import com.hunt.otziv.contractor_payments.model.ContractorRecipientType;
import com.hunt.otziv.manager.service.ManagerAccessService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.model.OrderStatus;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.p_products.service.OrderTransactionService;
import com.hunt.otziv.z_zp.service.PaymentCheckService;
import com.hunt.otziv.payments.config.TbankPaymentProperties;
import com.hunt.otziv.payments.dto.AdminPaymentLinkResponse;
import com.hunt.otziv.payments.dto.AdminPaymentLinksPageResponse;
import com.hunt.otziv.payments.dto.ManagerPaymentLinkResponse;
import com.hunt.otziv.payments.dto.ManagerManualCardPaymentResultResponse;
import com.hunt.otziv.payments.dto.ManualPaymentTaskRouteSnapshot;
import com.hunt.otziv.payments.dto.PaymentLinkAdminSummary;
import com.hunt.otziv.payments.dto.PaymentRouteChangeContextResponse;
import com.hunt.otziv.payments.dto.PublicPaymentInitResponse;
import com.hunt.otziv.payments.dto.PublicPaymentLinkResponse;
import com.hunt.otziv.payments.dto.PublicSbpBankResponse;
import com.hunt.otziv.payments.dto.PaymentRouteChangeTarget;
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
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.CreatePaymentResponseData;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentInfoData;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentInfoResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.PaymentOperation;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.RefundResponse;
import com.hunt.otziv.payments.tochka.dto.TochkaApiModels.RefundResponseData;
import com.hunt.otziv.payments.tochka.dto.TochkaCreatePaymentCommand;
import com.hunt.otziv.payments.tochka.dto.TochkaAcquiringInternetPaymentWebhook;
import com.hunt.otziv.payments.tochka.dto.TochkaPaymentProfile;
import com.hunt.otziv.payments.tochka.dto.TochkaWebhookExpectation;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentMethod;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentMode;
import com.hunt.otziv.payments.tochka.model.TochkaPaymentObject;
import com.hunt.otziv.payments.tochka.model.TochkaTaxSystemCode;
import com.hunt.otziv.payments.tochka.model.TochkaVatType;
import com.hunt.otziv.payments.tochka.service.TochkaClient;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentOperationMapper;
import com.hunt.otziv.payments.tochka.service.TochkaPaymentProfileResolver;
import com.hunt.otziv.payments.tochka.service.TochkaProviderException;
import com.hunt.otziv.payments.tochka.service.TochkaWebhookJwtVerifier;
import com.hunt.otziv.payments.tochka.service.TochkaWebhookVerificationException;
import com.hunt.otziv.payments.model.ManualPaymentSource;
import com.hunt.otziv.payments.model.InvoicePaymentMode;
import com.hunt.otziv.payments.model.ManualPaymentTask;
import com.hunt.otziv.payments.model.ManualPaymentTaskStatus;
import com.hunt.otziv.payments.model.ManualPaymentType;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import com.hunt.otziv.payments.model.PaymentPolicy;
import com.hunt.otziv.payments.model.PaymentProfile;
import com.hunt.otziv.payments.model.PaymentReceiptStatus;
import com.hunt.otziv.payments.model.SpecialistManualPaymentReview;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApproval;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApprovalStatus;
import com.hunt.otziv.payments.model.TbankRuntimeMode;
import com.hunt.otziv.payments.repository.ManualPaymentTaskRepository;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import com.hunt.otziv.payments.repository.OwnerManualCardPaymentApprovalRepository;
import com.hunt.otziv.payments.service.ManualPaymentTaskReceiptIntegrationService;
import com.hunt.otziv.payments.service.ManualPaymentTaskService;
import com.hunt.otziv.payments.service.ManualPaymentRecipientTelegramNotificationService;
import com.hunt.otziv.payments.service.ManualCardPaymentReviewNotificationService;
import com.hunt.otziv.payments.service.SpecialistManualPaymentReviewService;
import com.hunt.otziv.contractor_payments.service.ContractorActualPaymentAttributionService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentRuntimeSwitch;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentShadowService;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentTargetAccessPolicy;
import com.hunt.otziv.payments.service.PaymentLinkArchiveService;
import com.hunt.otziv.payments.service.PaymentLinkReturnOutboxService;
import com.hunt.otziv.payments.service.PaymentIssueReminderService;
import com.hunt.otziv.payments.service.PaymentLinkService;
import com.hunt.otziv.payments.service.PaymentLinkTransactionExecutor;
import com.hunt.otziv.payments.service.OrderPaymentIntegrityService;
import com.hunt.otziv.payments.service.PaymentProfileService;
import com.hunt.otziv.payments.service.PaymentSuccessNotificationDeliveryService;
import com.hunt.otziv.payments.service.TbankClient;
import com.hunt.otziv.payments.service.TbankRuntimeSettingsService;
import com.hunt.otziv.payments.service.TbankTokenSigner;
import com.hunt.otziv.review_recovery.service.ReviewRecoveryGateService;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Role;
import com.hunt.otziv.u_users.model.Worker;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentLinkServiceTest {

    @Mock
    private PaymentLinkRepository paymentLinkRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private BadReviewTaskService badReviewTaskService;

    @Mock
    private ReviewRecoveryGateService reviewRecoveryGateService;

    @Mock
    private OrderTransactionService orderTransactionService;

    @Mock
    private PaymentCheckService paymentCheckService;

    @Mock
    private TbankClient tbankClient;

    @Mock
    private TochkaPaymentProfileResolver tochkaPaymentProfileResolver;

    @Mock
    private TochkaClient tochkaClient;

    @Mock
    private TochkaWebhookJwtVerifier tochkaWebhookJwtVerifier;

    private final TochkaPaymentOperationMapper tochkaPaymentOperationMapper =
            new TochkaPaymentOperationMapper();

    @Mock
    private PaymentProfileService paymentProfileService;

    @Mock
    private TbankRuntimeSettingsService runtimeSettingsService;

    @Mock
    private PaymentSuccessNotificationDeliveryService paymentSuccessNotificationDeliveryService;

    @Mock
    private ManualPaymentRecipientTelegramNotificationService manualPaymentRecipientTelegramNotificationService;

    @Mock
    private ManualPaymentTaskService manualPaymentTaskService;

    @Mock
    private ManualPaymentTaskReceiptIntegrationService taskReceiptIntegrationService;

    @Mock
    private ManualPaymentTaskRepository manualPaymentTaskRepository;

    @Mock
    private PaymentInvoiceRetryScheduler paymentInvoiceRetryScheduler;

    @Mock
    private PaymentLinkArchiveService paymentLinkArchiveService;

    @Mock
    private AppSettingService appSettingService;

    @Mock
    private OrderPaymentIntegrityService orderPaymentIntegrityService;

    @Mock
    private ManagerAccessService managerAccessService;

    @Mock
    private ManualCardPaymentReviewNotificationService manualCardPaymentReviewNotificationService;

    @Mock
    private SpecialistManualPaymentReviewService specialistManualPaymentReviewService;

    @Mock
    private com.hunt.otziv.payments.repository.SpecialistManualPaymentReviewRepository paymentReviews;

    @Mock
    private com.hunt.otziv.payments.service.SpecialistManualPaymentReviewSettlementService reviewSettlement;

    @Mock
    private OwnerManualCardPaymentApprovalRepository ownerManualCardPaymentApprovalRepository;

    @Mock
    private ContractorPaymentLiveRoutingService contractorPaymentLiveRoutingService;

    @Mock
    private ContractorPaymentShadowService contractorPaymentShadowService;

    @Mock
    private ContractorPaymentRuntimeSwitch contractorPaymentRuntimeSwitch;

    @Mock
    private PaymentLinkReturnOutboxService paymentLinkReturnOutboxService;

    @Mock
    private ContractorPaymentTargetAccessPolicy contractorPaymentTargetAccessPolicy;

    @Mock
    private PaymentIssueReminderService paymentIssueReminderService;

    @Mock
    private ContractorActualPaymentAttributionService actualPaymentAttributionService;

    @Mock
    private Authentication authentication;

    @Test
    void payableChangeExpiresPristineOrdinaryLinkAndReleasesItsAllocation() {
        PaymentLinkService service = service(properties());
        Order order = order(8_902L, "ООО Исправленный счёт", BigDecimal.valueOf(2_500));
        PaymentLink link = payableLink(order, "stale-ordinary-link", 240_000L);
        link.setId(89_021L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setContractorAllocationId(451L);

        when(orderRepository.findByIdForCounterUpdate(8_902L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(8_902L)).thenReturn(List.of(link));

        assertTrue(service.refreshLinkedOrderAmount(8_902L));

        assertEquals(PaymentLinkStatus.EXPIRED, link.getStatus());
        assertTrue(link.getLastError().contains("2400 руб., стало 2500 руб."));
        verify(taskReceiptIntegrationService)
                .release(link, "Сумма заказа изменилась; старый резерв освобожден");
        verify(contractorPaymentLiveRoutingService).releaseClosedPaymentLink(link);
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void payableChangeQuarantinesOrdinaryLinkWithPaymentEvidence() {
        PaymentLinkService service = service(properties());
        Order order = order(8_903L, "ООО Счёт со следами оплаты", BigDecimal.valueOf(2_500));
        PaymentLink link = payableLink(order, "started-ordinary-link", 240_000L);
        link.setId(89_031L);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setTbankPaymentId("payment-89031");

        when(orderRepository.findByIdForCounterUpdate(8_903L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(8_903L)).thenReturn(List.of(link));

        assertTrue(service.refreshLinkedOrderAmount(8_903L));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertTrue(link.getLastError().contains("есть признаки платежного действия"));
        verify(paymentLinkRepository).save(link);
        verify(taskReceiptIntegrationService, never()).release(any(PaymentLink.class), anyString());
        verify(contractorPaymentLiveRoutingService, never()).releaseClosedPaymentLink(any());
    }

    @Test
    void payableChangeNeverMutatesPaidOrdinaryLink() {
        PaymentLinkService service = service(properties());
        Order order = order(8_904L, "ООО Оплаченный счёт", BigDecimal.valueOf(2_500));
        PaymentLink link = payableLink(order, "paid-ordinary-link", 240_000L);
        link.setId(89_041L);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaidAt(LocalDateTime.now().minusHours(1));

        when(orderRepository.findByIdForCounterUpdate(8_904L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(8_904L)).thenReturn(List.of(link));

        assertFalse(service.refreshLinkedOrderAmount(8_904L));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);
        verifyNoInteractions(taskReceiptIntegrationService);
        verify(contractorPaymentLiveRoutingService, never()).releaseClosedPaymentLink(any());
    }

    @Test
    void issuedBankDocumentKeepsItsExactPaymentSourceAfterLinkExpiry() {
        PaymentLinkService service=service(properties());
        Order order=order(8901L,"Bank paper",BigDecimal.valueOf(2000));
        order.setInvoicePaymentMode(InvoicePaymentMode.OWNER_PAPER_INVOICE);
        PaymentLink link=payableLink(order,"bank-paper",200000L);link.setId(89011L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);link.setPaymentMethod(PaymentMethod.OWNER_PAPER_INVOICE);
        link.setPaperBankDocumentId("952f305f-3300-4ef0-b200-df5fcf58ed57");link.setPaperInvoiceIssuedAt(LocalDateTime.now().minusDays(100));
        link.setExpiresAt(LocalDateTime.now().minusDays(10));
        when(orderRepository.findByIdForCounterUpdate(8901L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(8901L)).thenReturn(List.of(link));
        assertTrue(service.createForOrder(8901L).copyText().contains("PB-8901-952F305F"));
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT,link.getStatus());
        verify(paymentLinkRepository,never()).save(any());verifyNoInteractions(tbankClient);
    }

    @Test
    void unsentMessageCompensationCannotCancelBankDocumentsThatAreStillBeingPrepared() {
        PaymentLinkService service=service(properties());Order order=new Order();order.setId(601L);
        PaymentLink link=payableLink(order,"bank-creating",10000L);
        link.setPaperBankDocumentId("952f305f-3300-4ef0-b200-df5fcf58ed57");
        when(orderRepository.findByIdForCounterUpdate(601L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByTokenForUpdate("bank-creating")).thenReturn(Optional.of(link));
        assertFalse(service.cancelFreshUnsentPreparationAuthorized("bank-creating",601L,authentication));
        assertEquals(PaymentLinkStatus.CREATED,link.getStatus());verify(paymentLinkRepository,never()).save(link);
    }

    @Test
    void ownerPaperInvoiceDoesNotCreateBankPaymentOrContractorReserve() {
        PaymentLinkService service = service(properties());
        Order order = order(8_901L, "ООО Бумажный счёт", BigDecimal.valueOf(2_000));
        order.setInvoicePaymentMode(InvoicePaymentMode.OWNER_PAPER_INVOICE);
        when(orderRepository.findByIdForCounterUpdate(8_901L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(8_901L)).thenReturn(List.of());
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            saved.setId(89_011L);
            return saved;
        });

        ManagerPaymentLinkResponse response = service.createForOrder(8_901L);

        ArgumentCaptor<PaymentLink> linkCaptor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository).save(linkCaptor.capture());
        PaymentLink link = linkCaptor.getValue();
        assertEquals(PaymentMethod.OWNER_PAPER_INVOICE, link.getPaymentMethod());
        assertEquals(ManualPaymentSource.OWNER_PAPER_INVOICE, link.getManualSource());
        assertEquals(PaymentLinkStatus.CREATED, link.getStatus());
        assertNull(link.getContractorAllocationId());
        assertNull(link.getTbankPaymentId());
        assertNull(link.getPaymentUrl());
        assertFalse(response.copyText().contains("/pay/"));
        assertTrue(response.instructionText().contains("выставленному счёту"));
        verifyNoInteractions(tbankClient);
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any(PaymentLink.class));
        verify(contractorPaymentShadowService, never()).reserveForPaymentLinkId(anyLong(), any());
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void explicitOwnerTbankLinkSurvivesImmediateBackgroundPreparation() {
        PaymentLinkService service = service(properties());
        Order order = order(24_808L, "Вита-мед", BigDecimal.valueOf(2_000));
        order.setInvoicePaymentMode(InvoicePaymentMode.OWNER_TBANK);
        PaymentLink tbank = payableLink(order, "explicit-owner-tbank", 200_000L);
        tbank.setId(7_258L);
        tbank.setReservedAmountKopecks(200_000L);
        tbank.setPaymentMethod(PaymentMethod.BANK_FORM);
        tbank.setContractorAllocationId(987L);

        when(orderRepository.findByIdForCounterUpdate(24_808L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_808L)).thenReturn(List.of(tbank));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24_808L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.of(tbank));
        when(contractorPaymentLiveRoutingService.frozenPaymentLinkAction(7_258L, 987L))
                .thenReturn(ContractorPaymentLiveRoutingService.FrozenPaymentLinkAction.KEEP);

        ManagerPaymentLinkResponse response = service.createForOrder(24_808L);

        assertEquals("explicit-owner-tbank", response.token());
        assertEquals(PaymentMethod.BANK_FORM.name(), response.paymentMethod());
        assertEquals(PaymentLinkStatus.CREATED, tbank.getStatus());
        verify(paymentProfileService, never()).selectForManager(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveContractorForPaymentLink(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveOwnerForPaymentLink(any());
        verify(paymentLinkRepository, never()).save(tbank);
    }

    @Test
    void explicitEmployeeTaskRequisitesSurviveImmediateBackgroundPreparation() {
        PaymentLinkService service = service(properties());
        Order order = order(24_810L, "Вита-мед", BigDecimal.valueOf(2_000));
        order.setInvoicePaymentMode(InvoicePaymentMode.EMPLOYEE_REQUISITES);
        PaymentLink manual = payableLink(order, "explicit-employee-requisites", 200_000L);
        manual.setId(7_260L);
        manual.setReservedAmountKopecks(200_000L);
        manual.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        manual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        manual.setManualSource(ManualPaymentSource.MANUAL_TASK);
        manual.setManualPaymentType(ManualPaymentType.MOBILE_BANK);

        when(orderRepository.findByIdForCounterUpdate(24_810L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_810L)).thenReturn(List.of(manual));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24_810L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.of(manual));

        ManagerPaymentLinkResponse response = service.createForOrder(24_810L);

        assertEquals("explicit-employee-requisites", response.token());
        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK.name(), response.paymentMethod());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, manual.getStatus());
        verify(paymentProfileService, never()).selectForManager(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveOwnerForPaymentLink(any());
        verify(paymentLinkRepository, never()).save(manual);
    }

    @Test
    void explicitOwnerTbankModeCreatesOnlyOwnerAcquiringRoute() {
        PaymentLinkService service = service(properties());
        Order order = order(24_809L, "Вита-мед", BigDecimal.valueOf(2_000));
        order.setInvoicePaymentMode(InvoicePaymentMode.OWNER_TBANK);
        ContractorPaymentAllocation owner = new ContractorPaymentAllocation();
        owner.setId(988L);
        owner.setRecipientType(ContractorRecipientType.OWNER);

        when(orderRepository.findByIdForCounterUpdate(24_809L)).thenReturn(Optional.of(order));
        PaymentLink previous = contractorManualLink(
                7_258L, order, 200_000L, PaymentLinkStatus.EXPIRED, 987L);
        when(paymentLinkRepository.findByOrderIdForUpdate(24_809L)).thenReturn(List.of(previous));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24_809L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(7_259L);
            }
            return saved;
        });
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveOwnerForPaymentLink(any(PaymentLink.class)))
                .thenReturn(owner);

        ManagerPaymentLinkResponse response = service.createForOrder(24_809L);

        assertEquals(PaymentMethod.BANK_FORM.name(), response.paymentMethod());
        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(saved.capture());
        PaymentLink link = saved.getAllValues().getLast();
        assertEquals(988L, link.getContractorAllocationId());
        assertEquals(PaymentMethod.BANK_FORM, link.getPaymentMethod());
        assertNull(link.getManualSource());
        verify(contractorPaymentLiveRoutingService).reserveOwnerForPaymentLink(link);
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveContractorForPaymentLink(any());
    }

    @Test
    void employeeRequisitesModeGoesToTheOwnerWhenNoEmployeeCanAcceptInsteadOfRefusing() {
        PaymentLinkService service = service(properties());
        Order order = order(24_811L, "Коррекция поведения", BigDecimal.valueOf(1_000));
        order.setInvoicePaymentMode(InvoicePaymentMode.EMPLOYEE_REQUISITES);
        ContractorPaymentAllocation owner = new ContractorPaymentAllocation();
        owner.setId(990L);
        owner.setRecipientType(ContractorRecipientType.OWNER);
        when(orderRepository.findByIdForCounterUpdate(24_811L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_811L)).thenReturn(List.of());
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24_811L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(7_261L);
            }
            return saved;
        });
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        // The ordinary choice: an employee with a free reserve, otherwise the owner.
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class))).thenReturn(owner);

        ManagerPaymentLinkResponse response = service.createForOrder(24_811L);

        assertEquals(PaymentMethod.BANK_FORM.name(), response.paymentMethod());
        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(saved.capture());
        PaymentLink link = saved.getAllValues().getLast();
        assertEquals(990L, link.getContractorAllocationId());
        assertNull(link.getManualSource());
        // The order returns to the ordinary choice, so the next preparation keeps this owner's invoice.
        assertEquals(InvoicePaymentMode.AUTO_ROUTING, order.getInvoicePaymentMode());
        verify(orderRepository).save(order);
        verify(contractorPaymentLiveRoutingService, never()).reserveContractorForPaymentLink(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveOwnerForPaymentLink(any());
    }

    @Test
    void employeeRequisitesModeStillGivesTheInvoiceToAnEmployeeWhoCanAccept() {
        PaymentLinkService service = service(properties());
        Order order = order(24_812L, "Коррекция поведения", BigDecimal.valueOf(1_000));
        order.setInvoicePaymentMode(InvoicePaymentMode.EMPLOYEE_REQUISITES);
        ContractorPaymentAllocation specialist = new ContractorPaymentAllocation();
        specialist.setId(991L);
        specialist.setRecipientType(ContractorRecipientType.SPECIALIST);
        specialist.setRecipientNameSnapshot("Специалист");
        specialist.setPaymentPhoneSnapshot("+79990007766");
        specialist.setBankNameSnapshot("Банк");
        when(orderRepository.findByIdForCounterUpdate(24_812L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_812L)).thenReturn(List.of());
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24_812L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(7_262L);
            }
            return saved;
        });
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class))).thenReturn(specialist);
        when(contractorPaymentLiveRoutingService.activePaymentLinkRequisites(any(PaymentLink.class)))
                .thenReturn(Optional.of(requisites(991L, "Специалист", "+79990007766", "Банк", null)));

        service.createForOrder(24_812L);

        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(saved.capture());
        PaymentLink link = saved.getAllValues().getLast();
        assertEquals(991L, link.getContractorAllocationId());
        assertEquals(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE, link.getManualSource());
        assertEquals(InvoicePaymentMode.EMPLOYEE_REQUISITES, order.getInvoicePaymentMode());
        verify(orderRepository, never()).save(order);
        verify(contractorPaymentLiveRoutingService, never()).reserveContractorForPaymentLink(any());
    }

    @Test
    void paymentRouteTargetsMapToDurableOrderModes() {
        PaymentLinkService service = service(properties());

        assertEquals(
                InvoicePaymentMode.EMPLOYEE_REQUISITES,
                ReflectionTestUtils.invokeMethod(
                        service,
                        "paymentModeForTarget",
                        PaymentRouteChangeTarget.EMPLOYEE_REQUISITES
                )
        );
        assertEquals(
                InvoicePaymentMode.OWNER_TBANK,
                ReflectionTestUtils.invokeMethod(
                        service,
                        "paymentModeForTarget",
                        PaymentRouteChangeTarget.OWNER_TBANK
                )
        );
    }

    @Test
    void paymentRouteContextShowsFrozenRecipientAndOrderSpecialist() {
        PaymentLinkService service = service(properties());
        Order order = order(24_810L, "ООО Получатель", BigDecimal.valueOf(2_000));
        Manager manager = manager("manager");
        manager.setId(61L);
        order.setManager(manager);
        User specialistUser = new User();
        specialistUser.setFio("Петров П.П.");
        order.setWorker(Worker.builder().id(71L).user(specialistUser).build());
        PaymentProfile targetProfile = profile(81L, "target", "Точка", "terminal-target");
        PaymentLink current = payableLink(order, "manual-current", 200_000L);
        current.setId(7_260L);
        current.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        current.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        current.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        current.setManualSource(ManualPaymentSource.PROFILE_MONTHLY_LIMIT);
        current.setManualRecipientName("Иванова А.А.");
        when(orderRepository.findById(24_810L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdInForRead(java.util.Set.of(24_810L)))
                .thenReturn(List.of(current));
        when(paymentProfileService.selectForManagerForNewRoute(manager)).thenReturn(targetProfile);

        PaymentRouteChangeContextResponse context =
                service.paymentRouteChangeContextAuthorized(24_810L, authentication);

        assertEquals("Получатель: Иванова А.А. · Специалист: Петров П.П.",
                context.currentRecipient());
        assertEquals(81L, context.expectedTargetPaymentProfileId());
    }

    @Test
    void paymentRouteContextFallsBackToSpecialistWhenRecipientIsBlank() {
        PaymentLinkService service = service(properties());
        Order order = order(24_811L, "ООО Получатель", BigDecimal.valueOf(2_000));
        Manager manager = manager("manager");
        manager.setId(62L);
        order.setManager(manager);
        User specialistUser = new User();
        specialistUser.setFio("Петров П.П.");
        order.setWorker(Worker.builder().id(72L).user(specialistUser).build());
        PaymentLink current = payableLink(order, "manual-current-fallback", 200_000L);
        current.setId(7_261L);
        current.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        current.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        current.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        current.setManualSource(ManualPaymentSource.PROFILE_MONTHLY_LIMIT);
        current.setManualRecipientName(" ");
        when(orderRepository.findById(24_811L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdInForRead(java.util.Set.of(24_811L)))
                .thenReturn(List.of(current));

        PaymentRouteChangeContextResponse context =
                service.paymentRouteChangeContextAuthorized(24_811L, authentication);

        assertEquals("Получатель и специалист: Петров П.П.", context.currentRecipient());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void paymentRouteContextShowsPendingInvoiceBlockBeforeReplacingOrConfiguringRoute(boolean existingLink) {
        PaymentLinkService service = service(properties());
        Order order = order(24_817L, "ООО Сохраненный счет", BigDecimal.valueOf(2_000));
        PaymentLink current = payableLink(order, "frozen-current", 200_000L);
        current.setId(7_267L);
        current.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        current.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdInForRead(java.util.Set.of(order.getId())))
                .thenReturn(existingLink ? List.of(current) : List.of());
        when(paymentInvoiceRetryScheduler.paymentRouteReplacementBlockReason(order.getId()))
                .thenReturn(Optional.of("Сохранено сообщение с прежними реквизитами"));

        PaymentRouteChangeContextResponse context =
                service.paymentRouteChangeContextAuthorized(order.getId(), authentication);

        assertFalse(context.canChange());
        assertEquals("Сохранено сообщение с прежними реквизитами", context.blockReason());
    }

    @Test
    void paymentRouteChangeLocksMessageFenceBeforeReleasingOrCreatingAnyRoute() {
        PaymentLinkService service = service(properties());
        Order order = order(24_818L, "ООО Нельзя отправить прежние реквизиты", BigDecimal.valueOf(2_000));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Сохранено сообщение с прежними реквизитами"))
                .when(paymentInvoiceRetryScheduler).assertPaymentRouteReplaceable(order.getId());

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                service.replacePaymentRouteAuthorized(order.getId(), 7_268L,
                        PaymentRouteChangeTarget.EMPLOYEE_REQUISITES, true, null, authentication));

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        InOrder lockOrder = inOrder(orderRepository, paymentInvoiceRetryScheduler);
        lockOrder.verify(orderRepository).findByIdForCounterUpdate(order.getId());
        lockOrder.verify(paymentInvoiceRetryScheduler).assertPaymentRouteReplaceable(order.getId());
        verify(paymentLinkRepository, never()).findByOrderIdForUpdate(anyLong());
        verify(paymentLinkRepository, never()).save(any());
        verify(paymentLinkRepository, never()).saveAndFlush(any());
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(taskReceiptIntegrationService, contractorPaymentLiveRoutingService);
    }

    @Test
    void paymentRouteContextFailsClosedForInactiveAssignedManager() {
        PaymentLinkService service = service(properties());
        Order order = order(24_816L, "ООО Неактивный менеджер", BigDecimal.valueOf(2_000));
        Manager manager = order.getManager();
        when(orderRepository.findById(24_816L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdInForRead(java.util.Set.of(24_816L)))
                .thenReturn(List.of());
        when(paymentProfileService.selectForManagerForNewRoute(manager)).thenThrow(
                new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Для создания нового платежа назначьте активного менеджера с ролью менеджера"
                )
        );

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.paymentRouteChangeContextAuthorized(24_816L, authentication)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test
    void ordinaryNewRouteFailsBeforeLinkInsertWhenAssignedManagerIsInactive() {
        PaymentLinkService service = service(properties());
        Order order = order(24_817L, "ООО Новый маршрут", BigDecimal.valueOf(2_000));
        Manager manager = order.getManager();
        when(orderRepository.findByIdForMutation(24_817L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_817L)).thenReturn(List.of());
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24_817L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(paymentProfileService.lockManagerForRouting(manager)).thenThrow(
                new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Для создания нового платежа назначьте активного менеджера с ролью менеджера"
                )
        );

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(24_817L)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        InOrder locks = inOrder(paymentLinkRepository, paymentProfileService);
        locks.verify(paymentLinkRepository).findByOrderIdForUpdate(24_817L);
        locks.verify(paymentProfileService).lockManagerForRouting(manager);
    }

    @Test
    void ownerBankRouteRejectsChangedTargetProfileBeforeCancelingCurrentLink() {
        PaymentLinkService service = service(properties());
        Order order = order(24_812L, "ООО Смена банка", BigDecimal.valueOf(2_000));
        Manager manager = manager("manager");
        manager.setId(63L);
        order.setManager(manager);
        PaymentLink current = payableLink(order, "owner-current", 200_000L);
        current.setId(7_262L);
        current.setStatus(PaymentLinkStatus.CREATED);
        PaymentProfile changedProfile = profile(92L, "changed", "Новый банк", "terminal-new");
        when(orderRepository.findByIdForCounterUpdate(24_812L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_812L)).thenReturn(List.of(current));
        when(paymentProfileService.lockManagerForRouting(manager)).thenReturn(manager);
        when(paymentProfileService.selectForManager(manager)).thenReturn(changedProfile);
        when(paymentProfileService.lockForRouting(changedProfile)).thenReturn(changedProfile);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.replacePaymentRouteAuthorized(
                        24_812L,
                        7_262L,
                        PaymentRouteChangeTarget.OWNER_TBANK,
                        true,
                        91L,
                        authentication
                )
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("Получатель банковского платежа уже изменился"));
        verify(paymentProfileService).lockManagerForRouting(manager);
        verify(paymentLinkRepository).findByOrderIdForUpdate(24_812L);
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void paymentRouteChangeRejectsStaleExpectedLinkBeforeLockingRecipient() {
        PaymentLinkService service = service(properties());
        Order order = order(24_813L, "ООО CAS", BigDecimal.valueOf(2_000));
        PaymentLink current = payableLink(order, "cas-current", 200_000L);
        current.setId(7_263L);
        current.setStatus(PaymentLinkStatus.CREATED);
        when(orderRepository.findByIdForCounterUpdate(24_813L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_813L)).thenReturn(List.of(current));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.replacePaymentRouteAuthorized(
                        24_813L,
                        7_262L,
                        PaymentRouteChangeTarget.OWNER_TBANK,
                        true,
                        1L,
                        authentication
                )
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("Способ оплаты уже изменен"));
        verify(paymentProfileService, never()).lockManagerForRouting(any());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verifyNoInteractions(taskReceiptIntegrationService);
    }

    @Test
    void paymentRouteChangeRejectsBankEvidenceBeforeLockingRecipient() {
        PaymentLinkService service = service(properties());
        Order order = order(24_814L, "ООО Evidence", BigDecimal.valueOf(2_000));
        PaymentLink current = payableLink(order, "evidence-current", 200_000L);
        current.setId(7_264L);
        current.setStatus(PaymentLinkStatus.INITIATED);
        current.setPaymentMethod(PaymentMethod.BANK_FORM);
        current.setTbankPaymentId("bank-payment-started");
        when(orderRepository.findByIdForCounterUpdate(24_814L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_814L)).thenReturn(List.of(current));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.replacePaymentRouteAuthorized(
                        24_814L,
                        7_264L,
                        PaymentRouteChangeTarget.OWNER_TBANK,
                        true,
                        1L,
                        authentication
                )
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("Платеж уже начат"));
        verify(paymentProfileService, never()).lockManagerForRouting(any());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verifyNoInteractions(taskReceiptIntegrationService);
    }

    @Test
    void paymentRouteChangeDoesNotCancelOldLinkWhenReleaseFails() {
        PaymentLinkService service = service(properties());
        Order order = order(24_815L, "ООО Release", BigDecimal.valueOf(2_000));
        Manager manager = manager("manager");
        manager.setId(64L);
        order.setManager(manager);
        PaymentProfile profile = profile(93L, "manual", "Ручной маршрут", "terminal-manual");
        PaymentLink current = payableLink(order, "release-current", 200_000L);
        current.setId(7_265L);
        current.setStatus(PaymentLinkStatus.CREATED);
        when(orderRepository.findByIdForCounterUpdate(24_815L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_815L)).thenReturn(List.of(current));
        when(paymentProfileService.lockManagerForRouting(manager)).thenReturn(manager);
        when(paymentProfileService.selectForManager(manager)).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        doThrow(new IllegalStateException("release failed"))
                .when(taskReceiptIntegrationService)
                .release(current, "Способ оплаты изменен по просьбе клиента");

        assertThrows(
                IllegalStateException.class,
                () -> service.replacePaymentRouteAuthorized(
                        24_815L,
                        7_265L,
                        PaymentRouteChangeTarget.EMPLOYEE_REQUISITES,
                        true,
                        null,
                        authentication
                )
        );

        assertEquals(PaymentLinkStatus.CREATED, current.getStatus());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verify(paymentLinkRepository, never()).saveAndFlush(any(PaymentLink.class));
    }

    @Test
    void namedRecipientCannotBeCombinedWithAnotherPaymentMethod() {
        PaymentLinkService service = service(properties());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.replacePaymentRouteAuthorized(
                        24_815L, 7_265L, PaymentRouteChangeTarget.OWNER_TBANK, true, null, authentication, false, false, 77L)
        );

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verify(paymentLinkRepository, never()).saveAndFlush(any(PaymentLink.class));
    }

    @Test
    void namedRecipientNeedsAnIssuedInvoice() {
        PaymentLinkService service = service(properties());
        Order order = order(24_816L, "ООО Named", BigDecimal.valueOf(2_000));
        when(orderRepository.findByIdForCounterUpdate(24_816L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24_816L)).thenReturn(List.of());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.replacePaymentRouteAuthorized(
                        24_816L, null, PaymentRouteChangeTarget.EMPLOYEE_REQUISITES, true, null, authentication, false, false, 77L)
        );

        // Without an issued invoice there is nothing to reserve for the named person.
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(contractorPaymentLiveRoutingService, never()).reserveChosenContractorForPaymentLink(any(), anyLong());
    }

    @Test
    void shadowReservationFailureDoesNotEscapeAfterCommitCallback() {
        PaymentLinkService service = service(properties());
        PaymentLink link = payableLink(null, "shadow-callback", 10_000L);
        link.setId(8_901L);
        link.setShadowRouteGeneration("generation");
        doThrow(new IllegalStateException("test shadow failure"))
                .when(contractorPaymentShadowService)
                .reserveForPaymentLinkId(8_901L, "generation");

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            ManagerPaymentLinkResponse response = ReflectionTestUtils.invokeMethod(
                    service,
                    "toManagerResponseWithShadowRoute",
                    link
            );
            assertNotNull(response);
            verify(contractorPaymentShadowService, never())
                    .reserveForPaymentLinkId(anyLong(), any());
            List<org.springframework.transaction.support.TransactionSynchronization> synchronizations =
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());

            assertDoesNotThrow(synchronizations.getFirst()::afterCommit);

            verify(contractorPaymentShadowService)
                    .reserveForPaymentLinkId(8_901L, "generation");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void liveContractorRouteDoesNotCreateExtraShadowReservation() {
        PaymentLinkService service = service(properties());
        PaymentLink link = payableLink(null, "live-route", 10_000L);
        link.setId(8_902L);
        link.setShadowRouteGeneration("shadow-generation");
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setContractorAllocationId(8_903L);

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            ManagerPaymentLinkResponse response = ReflectionTestUtils.invokeMethod(
                    service,
                    "toManagerResponseWithShadowRoute",
                    link
            );

            assertNotNull(response);
            assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager
                    .getSynchronizations()
                    .isEmpty());
            verify(contractorPaymentShadowService, never())
                    .reserveForPaymentLinkId(anyLong(), any());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void paidOrderSchedulerCleanupRunsOnlyAfterPaymentTransactionCompletes() {
        PaymentLinkService service = service(properties());
        Order order = order(409L, "ООО Без дедлока", BigDecimal.valueOf(1000));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                    service,
                    "cancelBadReviewAutoBanAfterCommit",
                    order,
                    "Оплата подтверждена"
            );

            verify(paymentInvoiceRetryScheduler, never()).cancelBadReviewAutoBan(any(), anyString());
            verify(paymentInvoiceRetryScheduler, never()).cancelBadReviewAutoBanInNewTransaction(any(), anyString());
            List<org.springframework.transaction.support.TransactionSynchronization> synchronizations =
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());
            synchronizations.getFirst().afterCompletion(
                    org.springframework.transaction.support.TransactionSynchronization.STATUS_COMMITTED
            );

            verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBanInNewTransaction(409L, "Оплата подтверждена");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void createForOrderRollsBackBusinessConflictToPreventOrphanRouteWrites() throws Exception {
        Transactional transactional = PaymentLinkService.class
                .getMethod("createForOrder", Long.class)
                .getAnnotation(Transactional.class);

        assertNotNull(transactional);
        assertEquals(0, transactional.noRollbackFor().length);
        assertEquals(0, transactional.noRollbackForClassName().length);
    }

    @Test
    void authorizedCreationLocksCurrentOrderBeforeAuthorizationAndSideEffects() throws Exception {
        Transactional transactional = PaymentLinkService.class
                .getMethod("createForOrderAuthorized", Long.class, Authentication.class)
                .getAnnotation(Transactional.class);
        assertNotNull(transactional);
        assertEquals(0, transactional.noRollbackFor().length);
        assertEquals(0, transactional.noRollbackForClassName().length);

        PaymentLinkService service = service(properties());
        Order orderBeforeBulkClear = order(410L, "ООО Точный порядок", BigDecimal.valueOf(1000));
        Order reloadedOrder = order(410L, "ООО Точный порядок", BigDecimal.valueOf(1000));
        when(orderRepository.findByIdForCounterUpdate(410L))
                .thenReturn(Optional.of(orderBeforeBulkClear), Optional.of(reloadedOrder));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(410L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(paymentLinkRepository.save(any(PaymentLink.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.createForOrderAuthorized(410L, authentication);

        InOrder ordered = inOrder(
                orderRepository,
                managerAccessService,
                paymentLinkRepository,
                orderPaymentIntegrityService
        );
        ordered.verify(orderRepository).findByIdForCounterUpdate(410L);
        ordered.verify(managerAccessService).requireOrderAccess(410L, authentication);
        ordered.verify(paymentLinkRepository).findExpiredManualLinksForUpdate(
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class)
        );
        ordered.verify(orderRepository).findByIdForCounterUpdate(410L);
        ordered.verify(orderPaymentIntegrityService).assertPaymentCycleAllowed(reloadedOrder);
        ordered.verify(paymentLinkRepository, times(2)).save(any(PaymentLink.class));
        verify(orderRepository, never()).findByIdForMutation(410L);
    }

    @Test
    void authorizedCreationDenialHappensAfterLockAndBeforeEverySideEffect() {
        PaymentLinkService service = service(properties());
        Order order = order(411L, "ООО Чужой заказ", BigDecimal.valueOf(1000));
        ResponseStatusException denied = new ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND,
                "Заказ не найден"
        );
        when(orderRepository.findByIdForCounterUpdate(411L)).thenReturn(Optional.of(order));
        doThrow(denied).when(managerAccessService).requireOrderAccess(411L, authentication);

        ResponseStatusException actual = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrderAuthorized(411L, authentication)
        );

        assertSame(denied, actual);
        InOrder ordered = inOrder(orderRepository, managerAccessService);
        ordered.verify(orderRepository).findByIdForCounterUpdate(411L);
        ordered.verify(managerAccessService).requireOrderAccess(411L, authentication);
        verify(orderRepository, never()).findByIdForMutation(411L);
        verify(runtimeSettingsService, never()).isPaymentLinksEnabled();
        verify(paymentLinkRepository, never()).expireManualLinks(
                anyCollection(),
                anyCollection(),
                any(PaymentLinkStatus.class),
                anyString(),
                any(LocalDateTime.class)
        );
        verify(orderPaymentIntegrityService, never()).assertPaymentCycleAllowed(any(Order.class));
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void scheduledReconciliationRecordsAttemptEvenWhenBankStatusIsUnchanged() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        PaymentLink link = new PaymentLink();
        link.setId(444L);
        Order order = order(444L, "ООО Ротация", BigDecimal.valueOf(100));
        link.setOrder(order);
        link.setAmountKopecks(10000L);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setTbankPaymentId("payment-444");
        link.setTbankOrderId("order-444");
        link.setTbankTerminalKey("terminal");
        when(paymentLinkRepository.findByIdWithOrder(444L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(444L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(444L)).thenReturn(Optional.of(link));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-444")))
                .thenReturn(new TbankGetStateResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "NEW",
                        "payment-444",
                        "order-444",
                        10000L
                ));

        boolean changed = service.reconcileBankLink(444L);

        assertFalse(changed);
        assertNotNull(link.getBankReconciliationAttemptedAt());
        InOrder ordered = inOrder(tbankClient, orderRepository, paymentLinkRepository);
        ordered.verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-444"));
        ordered.verify(orderRepository).findByIdForCounterUpdate(444L);
        ordered.verify(paymentLinkRepository).findByIdForUpdate(444L);
    }

    @Test
    void cancelReconciliationRestoresConfirmedStateWithoutReplayingPaymentSideEffects() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(447L, "ООО Восстановление возврата", BigDecimal.valueOf(100));
        PaymentLink link = new PaymentLink();
        link.setId(447L);
        link.setOrder(order);
        link.setToken("reconcile-cancel-447");
        link.setAmountKopecks(10000L);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setBankCancelNonce("expired-cancel-reservation");
        link.setBankCancelLeaseUntil(LocalDateTime.now().minusMinutes(1));
        link.setBankCancelOriginStatus(PaymentLinkStatus.CONFIRMED);
        link.setBankCancelOriginError("prepaid_waiting_order_completion");
        link.setLastError("bank_cancel_ambiguous: provider timeout");
        link.setTbankPaymentId("payment-447");
        link.setTbankOrderId("order-447");
        link.setTbankTerminalKey("terminal");

        when(paymentLinkRepository.findByIdWithOrder(447L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(447L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(447L)).thenReturn(Optional.of(link));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-447")))
                .thenReturn(new TbankGetStateResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "CONFIRMED",
                        "payment-447",
                        "order-447",
                        10000L
                ));

        assertTrue(service.reconcileBankLink(447L));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertNull(link.getBankCancelNonce());
        assertNotNull(link.getBankCancelLeaseUntil());
        assertTrue(link.getBankCancelLeaseUntil().isAfter(LocalDateTime.now().plusHours(23)));
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertEquals("prepaid_waiting_order_completion", link.getBankCancelOriginError());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(paymentSuccessNotificationDeliveryService, never()).deliverAfterCommit(any());
    }

    @Test
    void confirmedObservationDuringCancelWatchDoesNotExtendDeadline() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(448L, "ООО Окно возврата", BigDecimal.valueOf(100));
        PaymentLink link = cancelWatchLink(448L, order);
        LocalDateTime watchDeadline = LocalDateTime.now().plusHours(12);
        link.setBankCancelLeaseUntil(watchDeadline);

        when(paymentLinkRepository.findByIdWithOrder(448L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(448L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(448L)).thenReturn(Optional.of(link));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-448")))
                .thenReturn(tbankState("CONFIRMED", "payment-448", "order-448", 10000L));

        assertFalse(service.reconcileBankLink(448L));

        assertEquals(watchDeadline, link.getBankCancelLeaseUntil());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
    }

    @Test
    void confirmedObservationAfterCancelWatchClearsContextButPreservesPrepaymentMarker() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(449L, "ООО Завершение окна возврата", BigDecimal.valueOf(100));
        PaymentLink link = cancelWatchLink(449L, order);
        link.setBankCancelLeaseUntil(LocalDateTime.now().minusSeconds(1));

        when(paymentLinkRepository.findByIdWithOrder(449L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(449L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(449L)).thenReturn(Optional.of(link));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-449")))
                .thenReturn(tbankState("CONFIRMED", "payment-449", "order-449", 10000L));

        assertFalse(service.reconcileBankLink(449L));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertNull(link.getBankCancelNonce());
        assertNull(link.getBankCancelLeaseUntil());
        assertNull(link.getBankCancelOriginStatus());
        assertNull(link.getBankCancelOriginError());
    }

    @Test
    void scheduledReconciliationSkipsARecentlyAttemptedLockedLink() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(445L);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setTbankPaymentId("payment-445");
        link.setBankReconciliationAttemptedAt(LocalDateTime.now());
        when(paymentLinkRepository.findByIdWithOrder(445L)).thenReturn(Optional.of(link));

        assertFalse(service.reconcileBankLink(445L));

        verify(tbankClient, never()).getState(any(), anyString());
    }

    @Test
    void scheduledReconciliationDoesNotApplyLateRejectedObservationAfterConfirmation() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(446L, "ООО Поздняя сверка", BigDecimal.valueOf(100));

        PaymentLink snapshot = new PaymentLink();
        snapshot.setId(446L);
        snapshot.setOrder(order);
        snapshot.setToken("reconcile-446");
        snapshot.setAmountKopecks(10000L);
        snapshot.setStatus(PaymentLinkStatus.INITIATED);
        snapshot.setTbankPaymentId("payment-446");
        snapshot.setTbankOrderId("order-446");
        snapshot.setTbankTerminalKey("terminal");

        PaymentLink confirmed = new PaymentLink();
        confirmed.setId(446L);
        confirmed.setOrder(order);
        confirmed.setToken("reconcile-446");
        confirmed.setAmountKopecks(10000L);
        confirmed.setStatus(PaymentLinkStatus.CONFIRMED);
        confirmed.setTbankPaymentId("payment-446");
        confirmed.setTbankOrderId("order-446");
        confirmed.setTbankTerminalKey("terminal");

        when(paymentLinkRepository.findByIdWithOrder(446L)).thenReturn(Optional.of(snapshot));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-446")))
                .thenReturn(new TbankGetStateResponse(
                        false,
                        "1051",
                        "rejected",
                        null,
                        "terminal",
                        "REJECTED",
                        "payment-446",
                        "order-446",
                        10000L
                ));
        when(orderRepository.findByIdForCounterUpdate(446L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(446L)).thenReturn(Optional.of(confirmed));

        assertFalse(service.reconcileBankLink(446L));

        assertEquals(PaymentLinkStatus.CONFIRMED, confirmed.getStatus());
        // Paid bank links remain eligible for slower scheduled checks so a
        // missed external refund can still be discovered. The late REJECTED
        // state is stale, but the attempt timestamp must be persisted.
        assertNotNull(confirmed.getBankReconciliationAttemptedAt());
        assertNull(confirmed.getProviderTerminalStatus());
        InOrder ordered = inOrder(tbankClient, orderRepository, paymentLinkRepository);
        ordered.verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-446"));
        ordered.verify(orderRepository).findByIdForCounterUpdate(446L);
        ordered.verify(paymentLinkRepository).findByIdForUpdate(446L);
        verify(paymentLinkRepository).save(confirmed);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void reconcileActiveLinkExpiresUnstartedLinkWhenOrderAmountChanged() {
        PaymentLinkService service = service(properties());
        Order order = order(70L, "ООО Новая сумма", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(701L);
        link.setOrder(order);
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setAmountKopecks(90000L);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        eq(70L),
                        anyCollection(),
                        any(LocalDateTime.class)
                ))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(70L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(701L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findById(701L)).thenReturn(Optional.of(link));

        PaymentLinkService.PaymentLinkReconcileResult result =
                service.reconcileActiveLinkForOrder(70L);

        assertTrue(result.changed());
        assertEquals(PaymentLinkStatus.CREATED, result.statusBefore());
        assertEquals(PaymentLinkStatus.EXPIRED, result.statusAfter());
        assertEquals(PaymentLinkStatus.EXPIRED, link.getStatus());
        assertTrue(link.getLastError().contains("Сумма заказа изменилась"));
        verify(paymentLinkRepository).save(link);
        verify(tbankClient, never()).getState(any(), anyString());
    }

    @Test
    void createForOrderBuildsHiddenTokenizedLinkWithPayableAmount() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(10L, "ООО Ромашка", BigDecimal.valueOf(1000));
        order.getCompany().setLastPayerEmail(" LAST@EXAMPLE.RU ");

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(10L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(10L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(10L))
                .thenReturn(new BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(250.50), BigDecimal.ZERO));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(10L);

        assertNotNull(response.token());
        assertFalse(response.token().isBlank());
        assertEquals("https://example.ru/pay/" + response.token(), response.url());
        assertEquals(BigDecimal.valueOf(125050, 2), response.amount());
        assertEquals(125050L, response.amountKopecks());
        assertTrue(response.copyText().contains("Ссылка на оплату: https://example.ru/pay/"));
        assertNull(response.telegramCopyTransferNumber());

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        assertEquals("last@example.ru", captor.getValue().getPayerEmail());
        assertEquals(TbankPaymentProfile.PRIMARY_CODE, captor.getValue().getPaymentProfileCode());
        assertEquals("Основной магазин", captor.getValue().getPaymentProfileName());
    }

    @Test
    void disabledLiveMasterReusesPublishedContractorLinkWithoutChangingSnapshots() {
        PaymentLinkService service = service(properties());
        Order order = order(710L, "ООО Зафиксированный маршрут", BigDecimal.valueOf(1000));
        Filial filial = new Filial();
        filial.setTitle("Сибирская, 10");
        order.setFilial(filial);
        PaymentLink existing = new PaymentLink();
        existing.setId(711L);
        existing.setToken("contractor-frozen-token");
        existing.setOrder(order);
        existing.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        existing.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        existing.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        existing.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        existing.setManualBankName("Зафиксированный банк");
        existing.setManualComment("Зафиксированный комментарий");
        existing.setAmountKopecks(100_000L);
        existing.setReservedAmountKopecks(100_000L);
        existing.setContractorAllocationId(712L);
        existing.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(orderRepository.findByIdForCounterUpdate(710L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(710L)).thenReturn(List.of(existing));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(710L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(existing));
        when(contractorPaymentLiveRoutingService.frozenPaymentLinkAction(711L, 712L))
                .thenReturn(ContractorPaymentLiveRoutingService.FrozenPaymentLinkAction.KEEP);
        when(contractorPaymentLiveRoutingService.activePaymentLinkRequisites(existing))
                .thenReturn(Optional.of(requisites(
                        712L,
                        "Зафиксированный получатель",
                        "+79990001122",
                        "Зафиксированный банк",
                        "Зафиксированный комментарий"
                )));

        ManagerPaymentLinkResponse response = service.createForOrder(710L);

        assertEquals("contractor-frozen-token", response.token());
        assertTrue(response.instructionText().contains("+79990001122"));
        assertTrue(response.instructionText().contains("Зафиксированный получатель"));
        assertTrue(response.instructionText().contains("Банк: Зафиксированный банк"));
        assertTrue(response.instructionText().contains("Зафиксированный комментарий"));
        assertEquals(
                "ООО Зафиксированный маршрут - Сибирская, 10\n\n"
                        + "Здравствуйте, ваш заказ выполнен. К оплате: 1000 руб.\n\n"
                        + "Оплата по мобильному банку: +79990001122\n"
                        + "Получатель: Зафиксированный получатель\n"
                        + "Банк: Зафиксированный банк\n\n"
                        + "После оплаты отправьте чек в этот чат.",
                response.copyText()
        );
        assertFalse(response.copyText().contains("Зафиксированный комментарий"));
        assertEquals("+79990001122", response.telegramCopyTransferNumber());
        assertEquals(712L, existing.getContractorAllocationId());
        assertNull(existing.getManualPhone());
        assertNull(existing.getManualRecipientName());
        assertEquals("Зафиксированный банк", existing.getManualBankName());
        verify(contractorPaymentLiveRoutingService, never()).enabledForNewRoutes();
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
        verify(paymentProfileService, never()).selectForManager(any());
        verify(paymentLinkRepository, never()).save(existing);
    }

    @Test
    void replacementLinkReleasesExpiredLivePredecessorBeforeNewReservation() {
        PaymentLinkService service = service(properties());
        Order order = order(720L, "ООО Повторный счет", BigDecimal.valueOf(1000));
        PaymentLink expired = new PaymentLink();
        expired.setId(721L);
        expired.setOrder(order);
        expired.setStatus(PaymentLinkStatus.EXPIRED);
        expired.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        expired.setContractorAllocationId(722L);
        expired.setAmountKopecks(100_000L);
        expired.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        ContractorPaymentAllocation ownerFallback = new ContractorPaymentAllocation();
        ownerFallback.setId(723L);
        ownerFallback.setRecipientType(ContractorRecipientType.OWNER);
        when(orderRepository.findByIdForCounterUpdate(720L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(720L)).thenReturn(List.of(expired));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(720L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class)))
                .thenReturn(ownerFallback);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(724L);
            }
            return saved;
        });

        service.createForOrder(720L);

        InOrder routingOrder = inOrder(contractorPaymentLiveRoutingService);
        routingOrder.verify(contractorPaymentLiveRoutingService).releaseClosedPaymentLink(expired);
        routingOrder.verify(contractorPaymentLiveRoutingService).enabledForNewRoutes();
        routingOrder.verify(contractorPaymentLiveRoutingService).reserveForPaymentLink(any(PaymentLink.class));
        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(saved.capture());
        assertEquals(723L, saved.getAllValues().getLast().getContractorAllocationId());
    }

    @Test
    void blockedLiveRoutingFailsClosedInsteadOfBankLink() {
        PaymentLinkService service = service(properties());
        Order order = order(725L, "ООО Заблокированный LIVE", BigDecimal.valueOf(1000));
        PaymentProfile manualProfile = profile(6L, "manual", "Ручной профиль", "terminal");
        manualProfile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        manualProfile.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        manualProfile.setManualPhone("+79990001122");
        manualProfile.setManualRecipientName("Старый получатель");
        manualProfile.setManualMonthlyHardLimitKopecks(200_000L);

        when(orderRepository.findByIdForCounterUpdate(725L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(725L)).thenReturn(List.of());
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(725L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(paymentProfileService.selectForManager(any())).thenReturn(manualProfile);
        when(paymentProfileService.lockForRouting(manualProfile)).thenReturn(manualProfile);
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(false);
        when(contractorPaymentLiveRoutingService.configuredButBlockedForNewRoutes()).thenReturn(true);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(726L);
            }
            return saved;
        });

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(725L)
        );

        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        assertTrue(failure.getReason().contains("маршрут получателя не зафиксирован"));
        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository).save(saved.capture());
        PaymentLink link = saved.getValue();
        assertEquals(PaymentLinkStatus.FAILED, link.getStatus());
        assertTrue(link.getLastError().contains("configured_but_blocked"));
        verify(paymentIssueReminderService).notifyOrderIssue(
                eq(725L),
                eq("PAYMENT_LIVE_ROUTING_FAIL_CLOSED"),
                eq(725L),
                contains("Платёж требует внимания"),
                contains("configured_but_blocked")
        );
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
    }

    @Test
    void enabledLiveRoutingFailsClosedWhenAllocationIsNotCreated() {
        PaymentLinkService service = service(properties());
        Order order = order(729L, "ООО LIVE без allocation", BigDecimal.valueOf(1000));
        PaymentProfile profile = profile(9L, "primary", "Основной магазин", "terminal");

        when(orderRepository.findByIdForCounterUpdate(729L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(729L)).thenReturn(List.of());
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(729L), anyCollection(), any(LocalDateTime.class))).thenReturn(Optional.empty());
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class))).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(730L);
            }
            return saved;
        });

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(729L)
        );

        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        assertTrue(failure.getReason().contains("маршрут получателя не зафиксирован"));
        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository).save(saved.capture());
        PaymentLink link = saved.getValue();
        assertEquals(PaymentLinkStatus.FAILED, link.getStatus());
        assertTrue(link.getLastError().contains("reserve_returned_null"));
        verify(paymentIssueReminderService).notifyOrderIssue(
                eq(729L),
                eq("PAYMENT_LIVE_ROUTING_FAIL_CLOSED"),
                eq(729L),
                contains("Платёж требует внимания"),
                contains("reserve_returned_null")
        );
        verify(contractorPaymentLiveRoutingService).reserveForPaymentLink(link);
    }
    @Test
    void liveOwnerAllocationUsesEnabledManualProfileWithinMonthlyLimit() {
        PaymentLinkService service = service(properties());
        Order order = order(726L, "ООО Владелец через эквайринг", BigDecimal.valueOf(1000));
        PaymentProfile manualProfile = profile(8L, "owner-manual", "Ручной профиль владельца", "owner-terminal");
        manualProfile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        manualProfile.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        manualProfile.setManualPhone("+79990001122");
        manualProfile.setManualRecipientName("Старый владелец");
        manualProfile.setManualMonthlyHardLimitKopecks(500_000L);
        ContractorPaymentAllocation ownerAllocation = new ContractorPaymentAllocation();
        ownerAllocation.setId(727L);
        ownerAllocation.setRecipientType(ContractorRecipientType.OWNER);

        when(orderRepository.findByIdForMutation(726L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(726L), anyCollection(), any(LocalDateTime.class))).thenReturn(Optional.empty());
        when(paymentProfileService.selectForManager(any())).thenReturn(manualProfile);
        when(paymentProfileService.lockForRouting(manualProfile)).thenReturn(manualProfile);
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class)))
                .thenReturn(ownerAllocation);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(728L);
            }
            return saved;
        });

        ManagerPaymentLinkResponse response = service.createForOrder(726L);

        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(saved.capture());
        PaymentLink link = saved.getAllValues().getLast();
        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK, link.getPaymentMethod());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        assertEquals(727L, link.getContractorAllocationId());
        assertEquals(ManualPaymentSource.PROFILE_MONTHLY_LIMIT, link.getManualSource());
        assertEquals(ManualPaymentType.MOBILE_BANK, link.getManualPaymentType());
        assertEquals("+79990001122", link.getManualPhone());
        assertEquals("+79990001122", response.telegramCopyTransferNumber());
    }

    @ParameterizedTest
    @CsvSource({
            "MANUAL_UNTIL_LIMIT_THEN_TBANK, 500000",
            "T_BANK_ONLY, 0"
    })
    void liveOwnerAllocationUsesBankAfterLimitOrWhenManualIsDisabled(
            String policy, long usedKopecks) {
        PaymentLinkService service = service(properties());
        Order order = order(886L, "ООО Владелец", BigDecimal.valueOf(1000));
        PaymentProfile profile = profile(88L, "owner", "Основной магазин", "owner-terminal");
        profile.setPaymentPolicy(PaymentPolicy.valueOf(policy));
        profile.setManualPhone("+79990001122");
        profile.setManualRecipientName("Мария Р.");
        profile.setManualMonthlyHardLimitKopecks(500_000L);
        ContractorPaymentAllocation owner = new ContractorPaymentAllocation();
        owner.setId(887L);
        owner.setRecipientType(ContractorRecipientType.OWNER);
        when(orderRepository.findByIdForMutation(886L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(886L), anyCollection(), any(LocalDateTime.class))).thenReturn(Optional.empty());
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class)))
                .thenReturn(owner);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink link = invocation.getArgument(0);
            link.setId(888L);
            return link;
        });
        if (profile.getPaymentPolicy() == PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK) {
            when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                    eq(88L), anyCollection(), anyCollection(), any(LocalDateTime.class),
                    any(LocalDateTime.class), any(LocalDateTime.class),
                    eq(PaymentLinkStatus.CONFIRMED), eq(null)))
                    .thenReturn(usedKopecks);
        }

        service.createForOrder(886L);

        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(saved.capture());
        PaymentLink link = saved.getAllValues().getLast();
        assertEquals(PaymentMethod.BANK_FORM, link.getPaymentMethod());
        assertNull(link.getManualSource());
        assertEquals(887L, link.getContractorAllocationId());
    }

    @ParameterizedTest
    @EnumSource(value = ManualPaymentSource.class, names = {
            "PROFILE_MONTHLY_LIMIT"
    })
    void unpaidReleasedReusableLinkIsRetiredAndRoutedAsNewAttempt(
            ManualPaymentSource oldSource
    ) {
        PaymentLinkService service = service(properties());
        Order order = order(730L, "ООО Новый получатель", BigDecimal.valueOf(1000));
        PaymentLink old = new PaymentLink();
        old.setId(731L);
        old.setToken("old-recipient-token");
        old.setOrder(order);
        old.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        old.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        old.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        old.setManualSource(oldSource);
        old.setManualPhone("+70000000001");
        old.setManualRecipientName("Старый получатель");
        old.setAmountKopecks(100_000L);
        old.setReservedAmountKopecks(100_000L);
        old.setContractorAllocationId(732L);
        old.setExpiresAt(LocalDateTime.now().plusDays(1));

        ContractorPaymentAllocation next = new ContractorPaymentAllocation();
        next.setId(733L);
        next.setRecipientType(ContractorRecipientType.SPECIALIST);
        next.setRecipientNameSnapshot("Новый получатель");
        next.setPaymentPhoneSnapshot("+79990007766");
        next.setBankNameSnapshot("Новый банк");
        next.setPaymentCommentSnapshot("Новая попытка");

        when(orderRepository.findByIdForCounterUpdate(730L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(730L)).thenReturn(List.of(old));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(730L), anyCollection(), any(LocalDateTime.class)
        )).thenReturn(Optional.of(old));
        when(contractorPaymentLiveRoutingService.frozenPaymentLinkAction(731L, 732L))
                .thenReturn(ContractorPaymentLiveRoutingService.FrozenPaymentLinkAction.START_NEW_ATTEMPT);
        when(contractorPaymentLiveRoutingService.enabledForNewRoutes()).thenReturn(true);
        when(contractorPaymentLiveRoutingService.reserveForPaymentLink(any(PaymentLink.class)))
                .thenReturn(next);
        when(contractorPaymentLiveRoutingService.activePaymentLinkRequisites(any(PaymentLink.class)))
                .thenReturn(Optional.of(requisites(
                        733L,
                        "Новый получатель",
                        "+79990007766",
                        "Новый банк",
                        "Новая попытка"
                )));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(734L);
            }
            return saved;
        });

        ManagerPaymentLinkResponse response = service.createForOrder(730L);

        assertEquals(PaymentLinkStatus.EXPIRED, old.getStatus());
        assertNotEquals("old-recipient-token", response.token());
        assertTrue(response.instructionText().contains("Новый получатель"));
        assertTrue(response.instructionText().contains("+79990007766"));
        InOrder routeOrder = inOrder(contractorPaymentLiveRoutingService);
        routeOrder.verify(contractorPaymentLiveRoutingService).frozenPaymentLinkAction(731L, 732L);
        routeOrder.verify(contractorPaymentLiveRoutingService).releaseClosedPaymentLink(old);
        routeOrder.verify(contractorPaymentLiveRoutingService).reserveForPaymentLink(any(PaymentLink.class));
        ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(3)).save(saved.capture());
        PaymentLink replacement = saved.getAllValues().getLast();
        assertEquals(733L, replacement.getContractorAllocationId());
        assertEquals(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE, replacement.getManualSource());
        assertNull(replacement.getManualPhone());
        assertNull(replacement.getManualRecipientName());
        assertNull(replacement.getManualComment());
        assertEquals("Новый банк", replacement.getManualBankName());
        assertTrue(response.instructionText().contains("Новая попытка"));
    }

    @ParameterizedTest
    @CsvSource({
            "WAITING_MANUAL_PAYMENT, 400000", "WAITING_MANUAL_PAYMENT, 200000", "WAITING_MANUAL_PAYMENT, 0",
            "EXPIRED, 400000", "EXPIRED, 200000", "EXPIRED, 0",
            "CANCELED, 400000", "CANCELED, 200000", "CANCELED, 0"
    })
    void releasedOrExpiredContractorRequisitesCannotSilentlyChangeRecipient(
            PaymentLinkStatus status, long correctedReservation) {
        PaymentLinkService service = service(properties());
        Order order = order(24539L, "Ранее выданные реквизиты", BigDecimal.valueOf(4000));
        PaymentLink original = contractorManualLink(7148L, order, 400_000L, status, 891L);
        original.setReservedAmountKopecks(correctedReservation);
        original.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(orderRepository.findByIdForCounterUpdate(24539L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24539L)).thenReturn(List.of(original));
        if (status == PaymentLinkStatus.WAITING_MANUAL_PAYMENT) {
            when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                    eq(24539L), anyCollection(), any(LocalDateTime.class))).thenReturn(Optional.of(original));
            when(contractorPaymentLiveRoutingService.frozenPaymentLinkAction(7148L, 891L))
                    .thenReturn(ContractorPaymentLiveRoutingService.FrozenPaymentLinkAction.START_NEW_ATTEMPT);
        }

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.createForOrder(24539L));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("Автоматическая смена получателя заблокирована"));
        assertTrue(error.getReason().contains("Оплатили"));
        assertEquals(status, original.getStatus());
        assertEquals(891L, original.getContractorAllocationId());
        assertEquals(correctedReservation, original.getReservedAmountKopecks());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
        verifyNoInteractions(tbankClient);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, 200_000L})
    void correctedReservationOnActiveFrozenSourceCannotTriggerRecipientReplacement(long correctedReservation) {
        PaymentLinkService service = service(properties());
        Order order = order(24539L, "Коррекция внутреннего резерва", BigDecimal.valueOf(4000));
        PaymentLink original = contractorManualLink(
                7148L, order, 400_000L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, 891L);
        original.setReservedAmountKopecks(correctedReservation);
        original.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(orderRepository.findByIdForCounterUpdate(24539L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24539L)).thenReturn(List.of(original));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24539L), anyCollection(), any(LocalDateTime.class))).thenReturn(Optional.of(original));
        when(contractorPaymentLiveRoutingService.frozenPaymentLinkAction(7148L, 891L))
                .thenReturn(ContractorPaymentLiveRoutingService.FrozenPaymentLinkAction.KEEP);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.createForOrder(24539L));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("Автоматическая смена получателя заблокирована"));
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, original.getStatus());
        assertEquals(correctedReservation, original.getReservedAmountKopecks());
        assertEquals(400_000L, original.getAmountKopecks());
        verify(paymentLinkRepository, never()).save(any());
        verify(contractorPaymentLiveRoutingService, never()).reserveForPaymentLink(any());
    }

    @Test
    void createForOrderBlocksStandaloneRouteWhenOrderIsAlreadyInActiveCommonInvoice() {
        CommonInvoicePaymentOperations commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties(), new TbankTokenSigner(), commonBillingService);
        Order order = order(901L, "ООО Общий счет", BigDecimal.valueOf(1000));
        when(orderRepository.findByIdForMutation(901L)).thenReturn(Optional.of(order));
        when(commonBillingService.isOrderInActiveCommonInvoice(901L)).thenReturn(true);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(901L)
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("активный общий счет"));
        verify(paymentLinkRepository, never()).expireManualLinks(
                anyCollection(),
                anyCollection(),
                any(PaymentLinkStatus.class),
                anyString(),
                any(LocalDateTime.class)
        );
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void publicInitBlocksLegacyStandaloneTokenAfterOrderMovesToCommonInvoice() {
        CommonInvoicePaymentOperations commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties(), new TbankTokenSigner(), commonBillingService);
        Order order = order(903L, "ООО Общий счет", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(9030L);
        link.setToken("legacy-public-token");
        link.setOrder(order);
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setAmountKopecks(100_000L);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenWithOrder("legacy-public-token")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(903L)).thenReturn(Optional.of(order));
        when(commonBillingService.isOrderInActiveCommonInvoice(903L)).thenReturn(true);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "legacy-public-token",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.9",
                        "JUnit UA"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertTrue(exception.getReason().contains("активный общий счет"));
        verify(paymentLinkRepository, never()).findByTokenForUpdate("legacy-public-token");
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
    }

    @Test
    void createForOrderBlocksNewRouteAfterVerifiedManualNonPaymentUntilCommonInvoiceAttach() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(902L, "ООО Перенос в общий счет", BigDecimal.valueOf(1000));
        OrderStatus originalOrderStatus = new OrderStatus();
        originalOrderStatus.setTitle("Ожидает оплаты");
        order.setStatus(originalOrderStatus);

        PaymentLink closedManualLink = new PaymentLink();
        closedManualLink.setId(9020L);
        closedManualLink.setOrder(order);
        closedManualLink.setStatus(PaymentLinkStatus.CANCELED);
        closedManualLink.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        closedManualLink.setLastError(
                "manual_payment_absent_verified: перевод не поступил; checked_by=owner; note=выписка проверена"
        );

        when(orderRepository.findByIdForCounterUpdate(902L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(902L)).thenReturn(List.of(closedManualLink));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(902L)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("перенос заказа в общий счет"));
        assertEquals(PaymentLinkStatus.CANCELED, closedManualLink.getStatus());
        assertNull(closedManualLink.getPaidAt());
        assertNull(closedManualLink.getManualConfirmedAt());
        assertSame(originalOrderStatus, order.getStatus());
        verify(manualPaymentTaskService, never()).findRoutableTask(
                any(),
                any(),
                org.mockito.ArgumentMatchers.anyLong(),
                any()
        );
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void createForOrderSelectsSecondaryProfileForConfiguredManager() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile secondaryProfile = profile(2L, TbankPaymentProfile.SECONDARY_CODE, "Второй магазин", "secondary-terminal");
        when(paymentProfileService.selectForManager(any())).thenReturn(secondaryProfile);
        Order order = order(11L, "ООО Второй", BigDecimal.valueOf(500));
        order.setManager(manager("second-manager"));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(11L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(11L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(11L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.createForOrder(11L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        assertEquals(TbankPaymentProfile.SECONDARY_CODE, captor.getValue().getPaymentProfileCode());
        assertEquals("Второй магазин", captor.getValue().getPaymentProfileName());
    }

    @Test
    void createForOrderRoutesToManualPaymentWhenPolicyAndMonthlyLimitAllowIt() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(3L, "manual", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPhone("+79990000000");
        profile.setManualRecipientName("Иван И.");
        profile.setManualComment("Оплата заказа №{orderId}");
        profile.setManualMonthlyHardLimitKopecks(100000L);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(3L),
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        )).thenReturn(40000L);
        Order order = order(12L, "ООО Ручная", BigDecimal.valueOf(500));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(12L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(12L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(12L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(12L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        PaymentLink link = captor.getValue();
        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK, link.getPaymentMethod());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        assertEquals(50000L, link.getReservedAmountKopecks());
        assertEquals("+79990000000", link.getManualPhone());
        assertEquals("Иван И.", link.getManualRecipientName());
        assertEquals("Оплата заказа №12", link.getManualComment());
        assertEquals(PaymentReceiptStatus.PENDING, link.getReceiptStatus());
        assertEquals("MANUAL_MOBILE_BANK", response.paymentMethod());
        assertTrue(response.instructionText().contains("Оплата по мобильному банку: +79990000000"));
        assertTrue(response.instructionText().contains("Получатель: Иван И."));
        assertFalse(response.instructionText().contains("Банк:"));
        assertTrue(response.instructionText().contains("Комментарий: Оплата заказа №12"));
        assertFalse(response.copyText().contains("https://example.ru/pay/"));
        assertTrue(response.copyText().contains("После оплаты отправьте чек в этот чат."));
        assertEquals("+79990000000", response.telegramCopyTransferNumber());
    }

    @Test
    void createForOrderRejectsSettledOrderBeforeCreatingAnyLink() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(101L, "Уже оплачено", BigDecimal.valueOf(1250));
        when(orderRepository.findByIdForMutation(101L)).thenReturn(Optional.of(order));
        doThrow(new ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT,
                "Заказ уже полностью оплачен"
        )).when(orderPaymentIntegrityService).assertPaymentCycleAllowed(order);

        assertThrows(ResponseStatusException.class, () -> service.createForOrder(101L));

        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void createForOrderLabelsLongManualNumberAsCardPayment() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(33L, "manual-card", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPhone("2202201901120051");
        profile.setManualRecipientName("Мария Олеговна Р.");
        profile.setManualMonthlyHardLimitKopecks(100000L);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(33L),
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        )).thenReturn(0L);
        Order order = order(33L, "ООО Карта", BigDecimal.valueOf(500));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(33L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(33L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(33L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(33L);

        assertTrue(response.instructionText().contains("Оплата по мобильному банку: 2202201901120051"));
        assertTrue(response.instructionText().contains("Получатель: Мария Олеговна Р."));
        assertEquals("2202201901120051", response.telegramCopyTransferNumber());
    }

    @Test
    void createForOrderKeepsFifteenDigitTransferNumberLabeledAsMobileBank() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(34L, "manual-phone-long", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPhone("123 456 789-012-345");
        profile.setManualRecipientName("Анна П.");
        profile.setManualMonthlyHardLimitKopecks(100000L);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(34L),
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        )).thenReturn(0L);
        Order order = order(34L, "ООО Телефон", BigDecimal.valueOf(500));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(34L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(34L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(34L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(34L);

        assertTrue(response.instructionText().contains(
                "Оплата по мобильному банку: 123 456 789-012-345"
        ));
        assertFalse(response.instructionText().contains("Оплата по номеру карты:"));
    }

    @Test
    void createForOrderRoutesToExternalManualPaymentWhenProfileUsesPaymentLink() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(4L, "manual-link", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        profile.setManualPaymentUrl("https://pay.alfabank.ru/sc/EWwpfrArNZotkqOR");
        profile.setManualPaymentButtonLabel("Оплатить через Альфа-Банк");
        profile.setManualMonthlyHardLimitKopecks(100000L);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(4L),
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        )).thenReturn(0L);
        Order order = order(17L, "ООО Альфа", BigDecimal.valueOf(500));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(17L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(17L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(17L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(17L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        PaymentLink link = captor.getValue();
        assertEquals(PaymentMethod.MANUAL_EXTERNAL_LINK, link.getPaymentMethod());
        assertEquals(ManualPaymentType.EXTERNAL_LINK, link.getManualPaymentType());
        assertEquals("https://pay.alfabank.ru/sc/EWwpfrArNZotkqOR", link.getManualPaymentUrl());
        assertEquals("Оплатить через Альфа-Банк", link.getManualPaymentButtonLabel());
        assertEquals("Сивохин И.И.", link.getManualRecipientName());
        assertEquals("MANUAL_EXTERNAL_LINK", response.paymentMethod());
        assertNull(response.telegramCopyTransferNumber());
        assertTrue(response.instructionText().contains("Ссылка на оплату: https://pay.alfabank.ru/sc/EWwpfrArNZotkqOR"));
        assertTrue(response.instructionText().contains("Получатель: Сивохин И.И."));
        assertFalse(response.instructionText().contains("Банк:"));
        assertFalse(response.instructionText().contains("Получатель: Оплатить через Альфа-Банк"));
        assertNull(link.getManualComment());
        assertFalse(response.instructionText().contains("Комментарий:"));
    }

    @Test
    void createForOrderUsesEditablePaymentLinkCopyTextTemplate() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(5L, "manual-template", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        profile.setManualPaymentUrl("https://pay.example/link");
        profile.setManualRecipientName("Получатель П.");
        profile.setManualMonthlyHardLimitKopecks(100000L);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(5L),
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        )).thenReturn(0L);
        when(appSettingService.getString(
                eq(AppSettingService.CLIENT_MESSAGES_PAYMENT_LINK_COPY_TEXT),
                anyString()
        )).thenReturn("{companyAndFilial}\n\nИтого {sum}\n\n{paymentInstruction}\n\nФинал: {paymentAfterword}");
        Order order = order(24L, "ООО Шаблон", BigDecimal.valueOf(500));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(24L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(24L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(24L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(24L);

        assertEquals(
                "ООО Шаблон\n\nИтого 500\n\nСсылка на оплату: https://pay.example/link\nПолучатель: Получатель П.\n\nФинал: После оплаты отправьте чек в этот чат.",
                response.copyText()
        );
    }

    @Test
    void createForOrderFallsBackToTbankWhenManualMonthlyLimitIsExceeded() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(3L, "manual", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPhone("+79990000000");
        profile.setManualRecipientName("Иван И.");
        profile.setManualMonthlyHardLimitKopecks(100000L);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(3L),
                anyCollection(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        )).thenReturn(80000L);
        Order order = order(13L, "ООО Лимит", BigDecimal.valueOf(500));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(13L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(13L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(13L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(13L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        PaymentLink link = captor.getValue();
        assertEquals(PaymentMethod.BANK_FORM, link.getPaymentMethod());
        assertEquals(PaymentLinkStatus.CREATED, link.getStatus());
        assertEquals("BANK_FORM", response.paymentMethod());
        assertNull(response.telegramCopyTransferNumber());
    }

    @Test
    void createForOrderRoutesToManualTaskBeforeProfileMonthlyLimit() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(3L, "manual", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.T_BANK_ONLY);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);

        ManualPaymentTask task = new ManualPaymentTask();
        task.setId(77L);
        task.setPaymentProfile(profile);
        task.setStatus(ManualPaymentTaskStatus.ACTIVE);
        task.setManualPhone("+79001234567");
        task.setManualRecipientName("Петр П.");
        task.setComment("Задание на оплату №{orderId}");
        task.setTargetAmountKopecks(100000L);
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        ManualPaymentTaskRouteSnapshot snapshot = new ManualPaymentTaskRouteSnapshot(
                77L,
                2L,
                new com.hunt.otziv.payments.dto.ManualPaymentTaskSourceRef(
                        com.hunt.otziv.payments.model.ManualPaymentTaskLedgerSourceKind.PAYMENT_LINK,
                        160L,
                        "source-160"),
                "TASK:77:2",
                com.hunt.otziv.payments.model.ManualPaymentTaskAccountingTargetKind.OWNER,
                null,
                "Владелец",
                ManualPaymentType.MOBILE_BANK,
                "+79001234567",
                "Петр П.",
                null,
                null,
                50_000L,
                null,
                ""
        );
        when(manualPaymentTaskRepository.findByIdForUpdate(77L)).thenReturn(Optional.of(task));

        Order order = order(16L, "ООО Задание", BigDecimal.valueOf(500));
        Manager taskManager = manager("manager-task");
        taskManager.setId(31L);
        order.setManager(taskManager);
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(16L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(16L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(16L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) saved.setId(160L);
            return saved;
        });
        when(taskReceiptIntegrationService.reserveForPaymentLink(
                any(PaymentLink.class), eq(31L), eq(3L))).thenReturn(Optional.of(snapshot));

        ManagerPaymentLinkResponse response = service.createForOrder(16L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        PaymentLink link = captor.getValue();
        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK, link.getPaymentMethod());
        assertEquals(ManualPaymentSource.MANUAL_TASK, link.getManualSource());
        assertSame(task, link.getManualPaymentTask());
        assertEquals("+79001234567", link.getManualPhone());
        assertEquals("Петр П.", link.getManualRecipientName());
        assertEquals("Задание на оплату №16", link.getManualComment());
        assertEquals("MANUAL_MOBILE_BANK", response.paymentMethod());
        assertTrue(response.instructionText().contains("Оплата по мобильному банку: +79001234567"));
        assertFalse(response.instructionText().contains("Ссылка на оплату:"));
        assertEquals(
                "ООО Задание\n\n"
                        + "Здравствуйте, ваш заказ выполнен. К оплате: 500 руб.\n\n"
                        + "Оплата по мобильному банку: +79001234567\n"
                        + "Получатель: Петр П.\n\n"
                        + "После оплаты отправьте чек в этот чат.",
                response.copyText()
        );
        assertTrue(response.copyText().startsWith("ООО Задание\n\n"));
        assertEquals("+79001234567", response.telegramCopyTransferNumber());
        assertEquals("source-160", link.getManualTaskSourceGeneration());
        assertEquals(2L, link.getManualTaskGeneration());
        verify(taskReceiptIntegrationService).reserveForPaymentLink(link, 31L, 3L);
        verify(manualPaymentTaskService, never()).findRoutableTask(any(), any(), anyLong(), any());
        verify(paymentLinkRepository, never()).sumManualReservedAndConfirmedForPeriod(
                any(),
                any(),
                anyCollection(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                any(PaymentLinkStatus.class),
                any()
        );
    }

    @Test
    void createForOrderPublishesTheExternalLinkFrozenByTheTask() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(3L, "manual", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.T_BANK_ONLY);
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);

        ManualPaymentTask task = new ManualPaymentTask();
        task.setId(78L);
        task.setPaymentProfile(profile);
        task.setStatus(ManualPaymentTaskStatus.ACTIVE);
        task.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        task.setManualPhone("2202208238396676");
        task.setManualRecipientName("Получатель задания");
        task.setManualPaymentUrl("https://pay.alfabank.ru/sc/legacy-task");
        task.setManualPaymentButtonLabel("Оплатить по старой ссылке");
        task.setComment("Платёжное задание №{orderId}");
        task.setTargetAmountKopecks(100000L);
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        ManualPaymentTaskRouteSnapshot snapshot = new ManualPaymentTaskRouteSnapshot(
                78L,
                4L,
                new com.hunt.otziv.payments.dto.ManualPaymentTaskSourceRef(
                        com.hunt.otziv.payments.model.ManualPaymentTaskLedgerSourceKind.PAYMENT_LINK,
                        161L,
                        "source-161"),
                "TASK:78:4",
                com.hunt.otziv.payments.model.ManualPaymentTaskAccountingTargetKind.OWNER,
                null,
                "Владелец",
                ManualPaymentType.EXTERNAL_LINK,
                "2202208238396676",
                "Получатель задания",
                "https://pay.alfabank.ru/sc/legacy-task",
                "Оплатить по старой ссылке",
                50_000L,
                null,
                ""
        );
        when(manualPaymentTaskRepository.findByIdForUpdate(78L)).thenReturn(Optional.of(task));

        Order order = order(161L, "ООО Старое задание", BigDecimal.valueOf(500));
        Manager taskManager = manager("manager-task-external");
        taskManager.setId(32L);
        order.setManager(taskManager);
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(161L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(161L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(161L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) saved.setId(161L);
            return saved;
        });
        when(taskReceiptIntegrationService.reserveForPaymentLink(
                any(PaymentLink.class), eq(32L), eq(3L))).thenReturn(Optional.of(snapshot));

        ManagerPaymentLinkResponse response = service.createForOrder(161L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        PaymentLink link = captor.getValue();
        assertEquals(PaymentMethod.MANUAL_EXTERNAL_LINK, link.getPaymentMethod());
        assertEquals(ManualPaymentType.EXTERNAL_LINK, link.getManualPaymentType());
        assertEquals(ManualPaymentSource.MANUAL_TASK, link.getManualSource());
        assertEquals("https://pay.alfabank.ru/sc/legacy-task", link.getManualPaymentUrl());
        assertEquals("Оплатить по старой ссылке", link.getManualPaymentButtonLabel());
        assertNull(link.getManualPhone());
        assertFalse(response.instructionText().contains("2202208238396676"));
    }
    @Test
    void createForOrderDoesNotReserveTaskWhenTypedAccountingIsDisabled() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(161L, "ООО Без task route", BigDecimal.valueOf(500));
        Manager manager = manager("manager-task-disabled");
        manager.setId(32L);
        order.setManager(manager);
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(false);
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(161L), anyCollection(), any(LocalDateTime.class))).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(161L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(161L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) saved.setId(161L);
            return saved;
        });

        service.createForOrder(161L);

        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(2)).save(captor.capture());
        PaymentLink link = captor.getAllValues().getLast();
        assertNotEquals(ManualPaymentSource.MANUAL_TASK, link.getManualSource());
        assertNull(link.getManualPaymentTask());
        assertNull(link.getManualTaskSourceGeneration());
        assertNull(link.getManualTaskGeneration());
        verifyNoInteractions(taskReceiptIntegrationService);
        verify(manualPaymentTaskService, never()).findRoutableTask(any(), any(), anyLong(), any());
    }

    @Test
    void paymentInstructionCreationRollsBackEveryWriteOnUnsafeTaskRouteFailure() throws Exception {
        for (var method : List.of(
                PaymentLinkService.class.getMethod("createForOrder", Long.class),
                PaymentLinkService.class.getMethod(
                        "createForOrderAuthorized", Long.class, Authentication.class),
                PaymentLinkService.class.getMethod(
                        "prepareForOrderAuthorized", Long.class, Authentication.class))) {
            org.springframework.transaction.annotation.Transactional transaction =
                    method.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
            assertNotNull(transaction);
            assertEquals(0, transaction.noRollbackFor().length,
                    method.getName() + " must roll back an unsafe task route");
            assertEquals(0, transaction.noRollbackForClassName().length,
                    method.getName() + " must not whitelist business exceptions");
        }
    }

    @Test
    void mobileTaskRouteNeverValidatesOrPublishesQuarantinedExternalUrl() {
        PaymentLinkService service = service(properties());
        ManualPaymentTask task = new ManualPaymentTask();
        task.setId(7_701L);
        task.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        task.setManualPhone("+79990001122");
        task.setManualRecipientName("Получатель мобильного перевода");
        task.setManualPaymentUrl("javascript:alert(document.cookie)");
        task.setManualPaymentButtonLabel("Перевести по номеру");
        when(manualPaymentTaskRepository.findByIdForUpdate(7_701L))
                .thenReturn(Optional.of(task));
        ManualPaymentTaskRouteSnapshot snapshot = new ManualPaymentTaskRouteSnapshot(
                7_701L,
                3L,
                new com.hunt.otziv.payments.dto.ManualPaymentTaskSourceRef(
                        com.hunt.otziv.payments.model.ManualPaymentTaskLedgerSourceKind.PAYMENT_LINK,
                        8_801L,
                        "task-source-generation"),
                "TASK:7701:3",
                com.hunt.otziv.payments.model.ManualPaymentTaskAccountingTargetKind.OWNER,
                null,
                "Владелец",
                ManualPaymentType.MOBILE_BANK,
                "+79990001122",
                "Получатель мобильного перевода",
                "javascript:alert(document.cookie)",
                "Перевести по номеру",
                50_000L,
                null,
                ""
        );
        PaymentLink link = new PaymentLink();
        link.setId(8_801L);
        link.setOrder(order(8_801L, "ООО Мобильный маршрут", BigDecimal.valueOf(500)));

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(
                service, "applyManualTaskPayment", link, snapshot));

        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK, link.getPaymentMethod());
        assertEquals(ManualPaymentSource.MANUAL_TASK, link.getManualSource());
        assertEquals("+79990001122", link.getManualPhone());
        assertNull(link.getManualPaymentUrl());
        assertEquals("task-source-generation", link.getManualTaskSourceGeneration());
    }

    @Test
    void commonInvoiceOwnerAcquiringRouteIgnoresManagerTextAndLegacyManualProfile() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-owner-common");
        PaymentProfile profile = profile(9L, "owner-common", "Ручной профиль владельца", "owner-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        profile.setManualPhone("+79990001122");
        profile.setManualRecipientName("Старый владелец");
        profile.setManualMonthlyHardLimitKopecks(500_000L);
        lenient().when(runtimeSettingsService.paymentInstructionSource())
                .thenReturn(TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT);
        when(paymentProfileService.selectForManager(manager)).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(new TbankPaymentProfile(
                9L,
                "owner-common",
                "Ручной профиль владельца",
                true,
                "owner-terminal",
                "password",
                false
        ));

        var route = service.selectCommonInvoiceOwnerAcquiringRoute(manager, 230_000L);

        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK, route.routeType());
        assertEquals(9L, route.paymentProfileId());
        assertNull(route.manualSource());
        assertNull(route.manualPaymentType());
        assertEquals("", route.manualPhone());
        assertEquals("", route.manualRecipientName());
        assertEquals("", route.instructionText());
        verify(paymentLinkRepository, never()).sumManualReservedAndConfirmedForPeriod(
                any(), any(), anyCollection(), any(LocalDateTime.class), any(LocalDateTime.class),
                any(LocalDateTime.class), any(PaymentLinkStatus.class), any()
        );
    }

    @Test
    void commonInvoiceOwnerAutomaticRouteUsesMonthlyProfileDespiteManagerText() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-owner-auto");
        PaymentProfile profile = profile(19L, "owner-auto", "Основной магазин", "owner-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        profile.setManualPhone("+79990001122");
        profile.setManualRecipientName("Мария Р.");
        profile.setManualMonthlyHardLimitKopecks(500_000L);
        lenient().when(runtimeSettingsService.paymentInstructionSource())
                .thenReturn(TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT);
        when(paymentProfileService.selectForManager(manager)).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);

        var route = service.selectCommonInvoiceOwnerAutomaticRoute(manager, 230_000L);

        assertEquals(PaymentMethod.MANUAL_MOBILE_BANK.name(), route.routeType());
        assertEquals(ManualPaymentSource.PROFILE_MONTHLY_LIMIT.name(), route.manualSource());
        assertEquals("+79990001122", route.manualPhone());
        assertEquals("Мария Р.", route.manualRecipientName());
    }

    @Test
    void commonInvoiceOwnerAutomaticRouteFallsBackToBankAtLimitOrWhenDisabled() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-owner-limit");
        PaymentProfile profile = profile(20L, "owner-limit", "Основной магазин", "owner-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        profile.setManualPhone("+79990001122");
        profile.setManualRecipientName("Мария Р.");
        profile.setManualMonthlyHardLimitKopecks(500_000L);
        when(paymentProfileService.selectForManager(manager)).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        when(paymentLinkRepository.sumManualReservedAndConfirmedForPeriod(
                eq(20L), anyCollection(), anyCollection(), any(LocalDateTime.class),
                any(LocalDateTime.class), any(LocalDateTime.class),
                eq(PaymentLinkStatus.CONFIRMED), eq(null)))
                .thenReturn(200_000L);
        when(manualPaymentTaskService.commonInvoiceProfileUsageForPeriod(
                eq(20L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(100_000L);

        var overLimit = service.selectCommonInvoiceOwnerAutomaticRoute(manager, 230_000L);
        profile.setPaymentPolicy(PaymentPolicy.T_BANK_ONLY);
        var disabled = service.selectCommonInvoiceOwnerAutomaticRoute(manager, 100_000L);

        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK, overLimit.routeType());
        assertNull(overLimit.manualSource());
        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK, disabled.routeType());
        assertNull(disabled.manualSource());
    }
    @Test
    void commonInvoiceRouteUsesManagerTextWithoutRequiringTbankProfile() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-text");
        manager.setPayText("Оплатите по реквизитам Альфа-Банка и пришлите чек.");
        when(runtimeSettingsService.paymentInstructionSource())
                .thenReturn(TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT);

        var route = service.selectCommonInvoiceRoute(manager, 230_000L);

        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_MANAGER_TEXT, route.routeType());
        assertEquals("Оплатите по реквизитам Альфа-Банка и пришлите чек.", route.instructionText());
        assertNull(route.paymentProfileId());
        verify(paymentProfileService, never()).selectForManager(any());
        verify(manualPaymentTaskService, never()).findRoutableTask(any(), any(), anyLong(), any());
    }

    @Test
    void commonInvoiceFallbackNeverRediscoversLegacyTaskAfterEmptyLedgerReserve() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-task");
        manager.setId(30L);
        PaymentProfile profile = profile(3L, "manual", "Ручной профиль", "manual-terminal");
        ManualPaymentTask task = new ManualPaymentTask();
        task.setId(77L);
        task.setPaymentProfile(profile);
        task.setStatus(ManualPaymentTaskStatus.ACTIVE);
        task.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        task.setManualPaymentUrl("https://pay.alfabank.ru/sc/common");
        task.setManualPaymentButtonLabel("Оплатить через Альфа-Банк");
        task.setManualRecipientName("Получатель");
        task.setComment("Общий счет");
        task.setTargetAmountKopecks(500_000L);

        when(runtimeSettingsService.paymentInstructionSource())
                .thenReturn(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK);
        when(paymentProfileService.selectForManager(manager)).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(new TbankPaymentProfile(
                3L,
                "manual",
                "Ручной профиль",
                true,
                "manual-terminal",
                "password",
                false
        ));
        lenient().when(manualPaymentTaskService.findRoutableTask(manager, profile, 230_000L, null))
                .thenReturn(Optional.of(task));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        com.hunt.otziv.common_billing.model.CommonInvoice invoice =
                new com.hunt.otziv.common_billing.model.CommonInvoice();
        invoice.setId(700L);
        when(taskReceiptIntegrationService.reserveForCommonInvoice(
                invoice, 30L, 3L, 230_000L)).thenReturn(Optional.empty());

        assertTrue(service.selectCommonInvoiceTaskRoute(invoice, manager, 230_000L).isEmpty());
        var route = service.selectCommonInvoiceRoute(manager, 230_000L);

        assertNotEquals(ManualPaymentSource.MANUAL_TASK.name(), route.manualSource());
        assertNull(route.manualTaskId());
        assertNull(route.manualTaskSourceGeneration());
        assertNull(route.manualTaskGeneration());
        assertNull(invoice.getPaymentRouteManualTaskSourceGeneration());
        verify(manualPaymentTaskService, never())
                .findRoutableTask(any(), any(), anyLong(), any());
    }

    @Test
    void commonInvoiceBlockedLiveRoutingFallsBackToBankLinkInsteadOfLegacyManualProfile() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-common-blocked");
        PaymentProfile profile = profile(7L, "manual-common", "Ручной профиль", "manual-terminal");
        profile.setPaymentPolicy(PaymentPolicy.MANUAL_UNTIL_LIMIT_THEN_TBANK);
        profile.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        profile.setManualPhone("+79990001122");
        profile.setManualRecipientName("Старый получатель");
        profile.setManualMonthlyHardLimitKopecks(500_000L);

        when(runtimeSettingsService.paymentInstructionSource())
                .thenReturn(TbankRuntimeSettingsService.PAYMENT_SOURCE_TBANK_LINK);
        when(paymentProfileService.selectForManager(manager)).thenReturn(profile);
        when(paymentProfileService.lockForRouting(profile)).thenReturn(profile);
        when(paymentProfileService.toRuntime(profile)).thenReturn(new TbankPaymentProfile(
                7L,
                "manual-common",
                "Ручной профиль",
                true,
                "manual-terminal",
                "password",
                false
        ));
        when(contractorPaymentLiveRoutingService.configuredButBlockedForNewRoutes()).thenReturn(true);

        var route = service.selectCommonInvoiceRoute(manager, 230_000L);

        assertEquals(TbankRuntimeSettingsService.PAYMENT_SOURCE_BANK_LINK, route.routeType());
        assertNull(route.manualSource());
        assertNull(route.manualTaskId());
        assertEquals("", route.manualPhone());
        assertEquals("", route.manualRecipientName());
        assertEquals("", route.instructionText());
        verify(manualPaymentTaskService, never())
                .findRoutableTask(any(), any(), anyLong(), any());
    }

    @Test
    void commonInvoiceTaskRouteIsNotReservedWhenTypedAccountingIsDisabled() {
        PaymentLinkService service = service(properties());
        Manager manager = manager("manager-disabled-task");
        manager.setId(31L);
        com.hunt.otziv.common_billing.model.CommonInvoice invoice =
                new com.hunt.otziv.common_billing.model.CommonInvoice();
        invoice.setId(701L);
        invoice.setPaymentRouteManualTaskSourceGeneration("stale-generation");
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(false);

        assertTrue(service.selectCommonInvoiceTaskRoute(invoice, manager, 10_000L).isEmpty());

        assertNull(invoice.getPaymentRouteManualTaskSourceGeneration());
        verifyNoInteractions(taskReceiptIntegrationService);
        verify(paymentProfileService, never()).selectForManager(any());
    }

    @Test
    void createForOrderExpiresInitiatedLinkWhenPayableAmountChanged() {
        PaymentLinkService service = service(properties());
        Order order = order(18L, "ООО Доплата", BigDecimal.valueOf(1000));
        PaymentLink existing = new PaymentLink();
        existing.setId(18L);
        existing.setOrder(order);
        existing.setToken("old-token");
        existing.setAmountKopecks(100000L);
        existing.setReservedAmountKopecks(100000L);
        existing.setDescription("Оплата услуг");
        existing.setStatus(PaymentLinkStatus.INITIATED);
        existing.setPaymentMethod(PaymentMethod.BANK_FORM);
        existing.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(18L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(existing));
        when(orderRepository.findByIdForMutation(18L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(18L))
                .thenReturn(new BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(250), BigDecimal.ZERO));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(18L);

        assertEquals(PaymentLinkStatus.EXPIRED, existing.getStatus());
        assertEquals(125000L, response.amountKopecks());
        ArgumentCaptor<PaymentLink> captor = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, times(3)).save(captor.capture());
        assertSame(existing, captor.getAllValues().get(0));
        assertEquals(125000L, captor.getAllValues().getLast().getAmountKopecks());
    }

    @Test
    void createForOrderReusesStartedSbpPaymentInsteadOfTreatingCustomerMethodAsRouteChange() {
        PaymentLinkService service = service(properties());
        Order order = order(36L, "ООО Активный СБП", BigDecimal.valueOf(1000));
        PaymentProfile profile = profile(1L, TbankPaymentProfile.PRIMARY_CODE, "Основной магазин", "terminal");
        PaymentLink existing = new PaymentLink();
        existing.setId(360L);
        existing.setOrder(order);
        existing.setToken("active-sbp-token");
        existing.setAmountKopecks(100000L);
        existing.setReservedAmountKopecks(100000L);
        existing.setDescription("Оплата услуг");
        existing.setStatus(PaymentLinkStatus.INITIATED);
        existing.setPaymentMethod(PaymentMethod.SBP_QR);
        existing.setPaymentProfile(profile);
        existing.setPaymentProfileCode(TbankPaymentProfile.PRIMARY_CODE);
        existing.setPaymentProfileName("Основной магазин");
        existing.setTbankPaymentId("8981883114");
        existing.setTbankOrderId("o36-existing");
        existing.setTbankTerminalKey("terminal");
        existing.setPaymentUrl("https://securepayments.tinkoff.ru/existing");
        existing.setSbpQrPayload("https://qr.nspk.ru/existing");
        existing.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(36L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(existing));
        when(orderRepository.findByIdForMutation(36L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(36L)).thenReturn(List.of(existing));

        ManagerPaymentLinkResponse response = service.createForOrder(36L);

        assertEquals("active-sbp-token", response.token());
        assertEquals("https://example.ru/pay/active-sbp-token", response.url());
        assertEquals("SBP_QR", response.paymentMethod());
        assertEquals("INITIATED", response.status());
        verify(paymentProfileService, never()).lockManagerForRouting(any());
        verify(manualPaymentTaskService, never()).findRoutableTask(
                any(),
                any(),
                org.mockito.ArgumentMatchers.anyLong(),
                any()
        );
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void createForOrderBlocksInitiatedBankLinkWithPaymentIdWhenPayableAmountChanged() {
        PaymentLinkService service = service(properties());
        Order order = order(35L, "ООО Банк в процессе", BigDecimal.valueOf(1000));
        PaymentLink existing = new PaymentLink();
        existing.setId(35L);
        existing.setOrder(order);
        existing.setToken("old-bank-token");
        existing.setAmountKopecks(100000L);
        existing.setReservedAmountKopecks(100000L);
        existing.setDescription("Оплата услуг");
        existing.setStatus(PaymentLinkStatus.INITIATED);
        existing.setPaymentMethod(PaymentMethod.BANK_FORM);
        existing.setTbankPaymentId("8634010699");
        existing.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(35L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(existing));
        when(orderRepository.findByIdForMutation(35L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(35L))
                .thenReturn(new BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(250), BigDecimal.ZERO));

        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> service.createForOrder(35L));

        assertEquals(PaymentLinkStatus.INITIATED, existing.getStatus());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void createForOrderBlocksAuthorizedLinkWhenPayableAmountChanged() {
        PaymentLinkService service = service(properties());
        Order order = order(19L, "ООО Авторизация", BigDecimal.valueOf(1000));
        PaymentLink existing = new PaymentLink();
        existing.setId(19L);
        existing.setOrder(order);
        existing.setToken("authorized-token");
        existing.setAmountKopecks(100000L);
        existing.setReservedAmountKopecks(100000L);
        existing.setDescription("Оплата услуг");
        existing.setStatus(PaymentLinkStatus.AUTHORIZED);
        existing.setPaymentMethod(PaymentMethod.BANK_FORM);
        existing.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(19L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(existing));
        when(orderRepository.findByIdForMutation(19L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(19L))
                .thenReturn(new BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(250), BigDecimal.ZERO));

        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> service.createForOrder(19L));

        assertEquals(PaymentLinkStatus.AUTHORIZED, existing.getStatus());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void createForOrderBlocksNewInvoiceWhileBankPaymentNeedsReconciliation() {
        PaymentLinkService service = service(properties());
        Order order = order(191L, "ООО Сверка", BigDecimal.valueOf(1000));
        when(orderRepository.findByIdForMutation(191L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.existsByOrder_IdAndStatusIn(eq(191L), anyCollection()))
                .thenReturn(true);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(191L)
        );

        assertEquals(409, error.getStatusCode().value());
        ArgumentCaptor<Collection<PaymentLinkStatus>> statuses = paymentStatusCollectionCaptor();
        verify(paymentLinkRepository).existsByOrder_IdAndStatusIn(eq(191L), statuses.capture());
        assertTrue(statuses.getValue().contains(PaymentLinkStatus.NEEDS_RECONCILIATION));
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void createForOrderBlocksSecondLinkWhenBankInitReservationOutlivesLinkExpiry() {
        PaymentLinkService service = service(properties());
        Order order = order(192L, "ООО Init на границе срока", BigDecimal.valueOf(1000));
        PaymentLink activeInit = new PaymentLink();
        activeInit.setId(1920L);
        activeInit.setOrder(order);
        activeInit.setStatus(PaymentLinkStatus.CREATED);
        activeInit.setAmountKopecks(100000L);
        activeInit.setBankInitNonce("active-init");
        activeInit.setBankInitLeaseUntil(LocalDateTime.now().plusMinutes(1));
        activeInit.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        when(orderRepository.findByIdForCounterUpdate(192L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(192L)).thenReturn(List.of(activeInit));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(192L)
        );

        assertEquals(409, conflict.getStatusCode().value());
        verify(paymentLinkRepository, never())
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        eq(192L),
                        anyCollection(),
                        any(LocalDateTime.class)
                );
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void createForOrderCannotReuseCleanLinkWhileAnotherBankPaymentExists() {
        PaymentLinkService service = service(properties());
        Order order = order(193L, "ООО Две ссылки", BigDecimal.valueOf(1000));
        PaymentLink reusable = new PaymentLink();
        reusable.setId(1931L);
        reusable.setOrder(order);
        reusable.setToken("clean-link");
        reusable.setStatus(PaymentLinkStatus.CREATED);
        reusable.setAmountKopecks(100000L);
        reusable.setExpiresAt(LocalDateTime.now().plusDays(1));
        PaymentLink started = new PaymentLink();
        started.setId(1930L);
        started.setOrder(order);
        started.setToken("started-link");
        started.setStatus(PaymentLinkStatus.INITIATED);
        started.setPaymentMethod(PaymentMethod.BANK_FORM);
        started.setAmountKopecks(100000L);
        started.setTbankPaymentId("payment-1930");
        started.setExpiresAt(LocalDateTime.now().minusMinutes(1));

        when(orderRepository.findByIdForCounterUpdate(193L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(193L)).thenReturn(List.of(started, reusable));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(193L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(reusable));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(193L)
        );

        assertEquals(409, conflict.getStatusCode().value());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void createForOrderCannotReuseCleanLinkWhilePaymentWithoutProviderIdNeedsReconciliation() {
        PaymentLinkService service = service(properties());
        Order order = order(194L, "ООО Сверка без PaymentId", BigDecimal.valueOf(1000));
        PaymentLink reusable = new PaymentLink();
        reusable.setId(1941L);
        reusable.setOrder(order);
        reusable.setToken("clean-link-1941");
        reusable.setStatus(PaymentLinkStatus.CREATED);
        reusable.setAmountKopecks(100000L);
        reusable.setExpiresAt(LocalDateTime.now().plusDays(1));
        PaymentLink quarantined = new PaymentLink();
        quarantined.setId(1940L);
        quarantined.setOrder(order);
        quarantined.setToken("quarantined-link-1940");
        quarantined.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        quarantined.setPaymentMethod(PaymentMethod.BANK_FORM);
        quarantined.setAmountKopecks(100000L);
        quarantined.setExpiresAt(LocalDateTime.now().minusMinutes(1));

        when(orderRepository.findByIdForCounterUpdate(194L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(194L)).thenReturn(List.of(quarantined, reusable));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(194L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(reusable));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(194L)
        );

        assertEquals(409, conflict.getStatusCode().value());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void reportManualPaymentMarksLinkAsReportedWithoutConfirmingOrder() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(14L, "ООО Оплатил", BigDecimal.valueOf(500));
        PaymentLink link = new PaymentLink();
        link.setId(140L);
        link.setOrder(order);
        link.setToken("manual-token");
        link.setAmountKopecks(50000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPhone("+79000000000");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenForUpdate("manual-token")).thenReturn(Optional.of(link));

        service.reportManualPayment("manual-token");

        assertEquals(PaymentLinkStatus.MANUAL_REPORTED, link.getStatus());
        assertNotNull(link.getManualReportedAt());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentLinkRepository).findByTokenForUpdate("manual-token");
        verify(paymentLinkRepository, never()).findByTokenWithOrder("manual-token");
        verify(paymentLinkRepository).save(link);
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(140L);
    }

    @Test
    void reportManualPaymentExpiresTaskRouteOnlyAfterReleasingItsReservation() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(142L);
        link.setOrder(order(142L, "ООО Истекший резерв", BigDecimal.valueOf(500)));
        link.setToken("expired-manual-task");
        link.setAmountKopecks(50_000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.MANUAL_TASK);
        link.setManualTaskSourceGeneration("source-generation");
        link.setManualTaskGeneration(4L);
        link.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(paymentLinkRepository.findByTokenForUpdate(link.getToken())).thenReturn(Optional.of(link));

        ResponseStatusException gone = assertThrows(
                ResponseStatusException.class,
                () -> service.reportManualPayment(link.getToken())
        );

        assertEquals(410, gone.getStatusCode().value());
        assertEquals(PaymentLinkStatus.EXPIRED, link.getStatus());
        assertEquals("source-generation", link.getManualTaskSourceGeneration());
        assertEquals(4L, link.getManualTaskGeneration());
        InOrder ordered = inOrder(taskReceiptIntegrationService, paymentLinkRepository);
        ordered.verify(taskReceiptIntegrationService)
                .release(link, "Срок действия платёжной ссылки истек");
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void reportManualPaymentReconcilesContractorRouteOnlyAfterCommit() throws Exception {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(141L);
        link.setOrder(order(141L, "ООО Отложенная сверка", BigDecimal.valueOf(500)));
        link.setToken("manual-report-after-commit");
        link.setAmountKopecks(50_000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPhone("+79000000000");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenForUpdate(link.getToken())).thenReturn(Optional.of(link));

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.reportManualPayment(link.getToken());

            verify(contractorPaymentShadowService, never()).reconcilePaymentLinkId(any());
            List<org.springframework.transaction.support.TransactionSynchronization> synchronizations =
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());
            synchronizations.getFirst().afterCommit();
            verify(contractorPaymentShadowService).reconcilePaymentLinkId(141L);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @ParameterizedTest
    @EnumSource(value = PaymentLinkStatus.class, names = {
            "CONFIRMED", "TEST_CONFIRMED", "AMOUNT_MISMATCH", "CANCELED", "EXPIRED",
            "REJECTED", "FAILED", "REFUNDED", "REVERSED"
    })
    void terminalContractorLinkPublicResponseRedactsRecipientSnapshots(PaymentLinkStatus status) {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(14_500L);
        link.setOrder(order(145L, "ООО Закрытые реквизиты", BigDecimal.valueOf(500)));
        link.setToken("closed-contractor-token");
        link.setAmountKopecks(50_000L);
        link.setDescription("Оплата услуг");
        link.setStatus(status);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setContractorAllocationId(900L);
        link.setManualPhone("+79000000000");
        link.setManualRecipientName("Иван Получатель");
        link.setManualBankName("Банк получателя");
        link.setManualComment("Персональный комментарий");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        PublicPaymentLinkResponse response = ReflectionTestUtils.invokeMethod(
                service,
                "toPublicResponse",
                link
        );

        assertNotNull(response);
        assertFalse(response.payable());
        assertEquals("", response.manualPhone());
        assertEquals("", response.manualRecipientName());
        assertEquals("", response.manualBankName());
        assertEquals("", response.manualComment());
        assertEquals("Иван Получатель", link.getManualRecipientName());
    }

    @Test
    void reportedButUnconfirmedContractorLinkKeepsRequisitesVisible() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        Order order = order(146L, "ООО Ожидаем сверку", BigDecimal.valueOf(500));
        Worker specialist = new Worker();
        User specialistUser = new User();
        specialistUser.setFio("Лика Специалист");
        specialist.setUser(specialistUser);
        order.setWorker(specialist);
        link.setOrder(order);
        link.setToken("reported-contractor-token");
        link.setAmountKopecks(50_000L);
        link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setContractorAllocationId(901L);
        link.setManualComment("PLAINTEXT LEGACY COMMENT MUST NOT LEAK");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(contractorPaymentLiveRoutingService.activePaymentLinkRequisites(link))
                .thenReturn(Optional.of(requisites(
                        901L,
                        "Пётр Получатель",
                        "+79000000001",
                        "Тест Банк",
                        "Комментарий только из зашифрованного snapshot"
                )));

        PublicPaymentLinkResponse response = ReflectionTestUtils.invokeMethod(
                service,
                "toPublicResponse",
                link
        );
        AdminPaymentLinkResponse admin = ReflectionTestUtils.invokeMethod(
                service,
                "toAdminResponse",
                link
        );

        assertNotNull(response);
        assertNotNull(admin);
        assertTrue(response.payable());
        assertEquals("+79000000001", response.manualPhone());
        assertEquals("Пётр Получатель", response.manualRecipientName());
        assertEquals("Тест Банк", response.manualBankName());
        assertEquals("Комментарий только из зашифрованного snapshot", response.manualComment());
        assertEquals("+79000000001", admin.manualPhone());
        assertEquals("Пётр Получатель", admin.manualRecipientName());
        assertEquals("Лика Специалист", admin.specialistName());
        assertEquals("Тест Банк", admin.manualBankName());
        assertEquals("Комментарий только из зашифрованного snapshot", admin.manualComment());
    }

    @Test
    void payableLookingContractorLinkIsFailClosedAfterAllocationRelease() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(14_700L);
        link.setOrder(order(147L, "ООО Освобождённый резерв", BigDecimal.valueOf(500)));
        link.setToken("released-contractor-token");
        link.setAmountKopecks(50_000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setContractorAllocationId(902L);
        link.setManualPhone("+79000000002");
        link.setManualRecipientName("Скрытый Получатель");
        link.setManualBankName("Тест Банк");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(contractorPaymentLiveRoutingService.activePaymentLinkRequisites(link))
                .thenReturn(Optional.empty());

        PublicPaymentLinkResponse response = ReflectionTestUtils.invokeMethod(
                service,
                "toPublicResponse",
                link
        );
        AdminPaymentLinkResponse admin = ReflectionTestUtils.invokeMethod(
                service,
                "toAdminResponse",
                link
        );

        assertNotNull(response);
        assertNotNull(admin);
        assertFalse(response.payable());
        assertEquals("", response.manualPhone());
        assertEquals("", response.manualRecipientName());
        assertEquals("", response.manualBankName());
        assertEquals("", admin.manualPhone());
        assertEquals("", admin.manualRecipientName());
        assertEquals("", admin.manualBankName());
    }

    @Test
    void clientCannotReportPaymentToReleasedContractorAttempt() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(14_800L);
        link.setOrder(order(148L, "ООО Старый маршрут", BigDecimal.valueOf(500)));
        link.setToken("released-contractor-report-token");
        link.setAmountKopecks(50_000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setContractorAllocationId(903L);
        link.setManualPhone("+79000000003");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenForUpdate(link.getToken())).thenReturn(Optional.of(link));
        org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "stale route"))
                .when(contractorPaymentLiveRoutingService)
                .validatePaymentLinkClientReportedRoute(link);

        assertThrows(
                ResponseStatusException.class,
                () -> service.reportManualPayment(link.getToken())
        );

        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void confirmManualPaymentAppliesOrderTransitionAndMarksReceiptPending() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(15L, "ООО Сверка", BigDecimal.valueOf(500));
        PaymentLink link = new PaymentLink();
        link.setId(15L);
        link.setOrder(order);
        link.setToken("manual-token");
        link.setAmountKopecks(50000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(15L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(15L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(15L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmManual(15L, "admin@example.ru");

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals(50000L, link.getConfirmedAmountKopecks());
        assertEquals(PaymentReceiptStatus.PENDING, link.getReceiptStatus());
        assertEquals("admin@example.ru", link.getManualConfirmedBy());
        assertNotNull(link.getManualConfirmedAt());
        assertNotNull(link.getPaidAt());
        verify(orderTransactionService).handlePaymentStatus(order);
        verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBanInNewTransaction(15L, "Ручная оплата подтверждена");
        verify(paymentLinkRepository).save(link);
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(15L);
        InOrder lockOrder = inOrder(orderRepository, paymentLinkRepository);
        lockOrder.verify(paymentLinkRepository).findByIdWithOrder(15L);
        lockOrder.verify(orderRepository).findByIdForCounterUpdate(15L);
        lockOrder.verify(paymentLinkRepository).findByIdForUpdate(15L);
    }

    @Test
    void partialLateContractorConfirmationIsBoundToExpiredSourceAndReleasesNewAttempt() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(1_515L, "ООО Источник", BigDecimal.valueOf(1000));
        PaymentLink expiredA = contractorManualLink(
                1_516L,
                order,
                100_000L,
                PaymentLinkStatus.EXPIRED,
                9_901L
        );
        PaymentLink activeB = contractorManualLink(
                1_517L,
                order,
                100_000L,
                PaymentLinkStatus.WAITING_MANUAL_PAYMENT,
                9_902L
        );
        when(paymentLinkRepository.findByIdWithOrder(1_516L)).thenReturn(Optional.of(expiredA));
        when(orderRepository.findByIdForCounterUpdate(1_515L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(1_515L)).thenReturn(List.of(expiredA, activeB));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.confirmContractorPaymentSource(
                1_516L,
                40_000L,
                LocalDateTime.now().minusHours(2),
                "Проверена выписка получателя",
                "owner@example.ru"
        );

        assertEquals(PaymentLinkStatus.AMOUNT_MISMATCH, expiredA.getStatus());
        assertEquals(40_000L, expiredA.getConfirmedAmountKopecks());
        assertEquals(PaymentLinkStatus.CANCELED, activeB.getStatus());
        assertTrue(expiredA.getLastError().contains("contractor_source_confirmation"));
        verify(contractorPaymentLiveRoutingService).releaseClosedPaymentLink(activeB);
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(1_516L);
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(1_517L);
        verify(manualPaymentRecipientTelegramNotificationService, never()).notifyAfterCommit(anyLong());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void sourceBoundConfirmationRejectsCompetingClientReportedAttempt() {
        PaymentLinkService service = service(properties());
        Order order = order(1_525L, "ООО Двойная сверка", BigDecimal.valueOf(1000));
        PaymentLink expiredA = contractorManualLink(
                1_526L,
                order,
                100_000L,
                PaymentLinkStatus.EXPIRED,
                9_911L
        );
        PaymentLink reportedB = contractorManualLink(
                1_527L,
                order,
                100_000L,
                PaymentLinkStatus.MANUAL_REPORTED,
                9_912L
        );
        when(paymentLinkRepository.findByIdWithOrder(1_526L)).thenReturn(Optional.of(expiredA));
        when(orderRepository.findByIdForCounterUpdate(1_525L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(1_525L)).thenReturn(List.of(expiredA, reportedB));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmContractorPaymentSource(
                        1_526L,
                        100_000L,
                        LocalDateTime.now().minusHours(1),
                        "Проверена выписка получателя",
                        "owner@example.ru"
                )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertEquals(PaymentLinkStatus.EXPIRED, expiredA.getStatus());
        assertEquals(PaymentLinkStatus.MANUAL_REPORTED, reportedB.getStatus());
        verify(contractorPaymentShadowService, never()).reconcilePaymentLinkId(anyLong());
    }

    @Test
    void legacyFullConfirmationRejectsContractorPaymentSource() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(1_530L, "ООО Только точная сверка", BigDecimal.valueOf(1000));
        PaymentLink source = contractorManualLink(
                1_531L,
                order,
                100_000L,
                PaymentLinkStatus.MANUAL_REPORTED,
                9_915L
        );
        when(paymentLinkRepository.findByIdWithOrder(1_531L)).thenReturn(Optional.of(source));
        when(orderRepository.findByIdForCounterUpdate(1_530L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(1_531L)).thenReturn(Optional.of(source));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmManual(1_531L, "owner@example.ru")
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        assertEquals(PaymentLinkStatus.MANUAL_REPORTED, source.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(contractorPaymentShadowService, never()).reconcilePaymentLinkId(anyLong());
    }

    @Test
    void contractorPrepaymentKeepsSourceAuditUntilItCanBeApplied() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(1_535L, "ООО Предоплата получателю", BigDecimal.valueOf(1000));
        order.setAmount(2);
        order.setCounter(1);
        PaymentLink source = contractorManualLink(
                1_536L,
                order,
                100_000L,
                PaymentLinkStatus.EXPIRED,
                9_921L
        );
        when(paymentLinkRepository.findByIdWithOrder(1_536L)).thenReturn(Optional.of(source));
        when(orderRepository.findByIdForCounterUpdate(1_535L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(1_535L)).thenReturn(List.of(source));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.confirmContractorPaymentSource(
                1_536L,
                100_000L,
                LocalDateTime.now().minusMinutes(30),
                "Проверена выписка перед завершением заказа",
                "owner@example.ru"
        );

        assertEquals(PaymentLinkStatus.CONFIRMED, source.getStatus());
        assertTrue(source.getLastError().startsWith("prepaid_waiting_order_completion"));
        assertTrue(source.getLastError().contains("contractor_source_confirmation"));
        assertTrue(source.getLastError().contains("Проверена выписка"));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(manualPaymentRecipientTelegramNotificationService).notifyAfterCommit(1_536L);

        order.setCounter(2);
        when(paymentLinkRepository
                .findFirstByOrder_IdAndStatusAndLastErrorStartingWithOrderByPaidAtDesc(
                        1_535L,
                        PaymentLinkStatus.CONFIRMED,
                        "prepaid_waiting_order_completion"
                ))
                .thenReturn(Optional.of(source));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        assertTrue(service.applyConfirmedPrepaymentIfReady(order));
        assertTrue(source.getLastError().startsWith("contractor_source_confirmation"));
        assertTrue(source.getLastError().contains("Проверена выписка"));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void fullReceiptWithLostMarkerWaitsForRecoveryAndAppliesOnlyOnce() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(26486L, "Подтверждённая предоплата", BigDecimal.valueOf(2750));
        order.setAmount(10);
        order.setCounter(10);
        order.setStatus(new OrderStatus());
        order.getStatus().setTitle("Публикация");
        PaymentLink link = contractorManualLink(9130L, order, 275000L, PaymentLinkStatus.CONFIRMED, 2935L);
        LocalDateTime originalPaidAt = LocalDateTime.of(2026, 11, 17, 18, 12);
        link.setPaidAt(originalPaidAt);
        link.setConfirmedAmountKopecks(275000L);
        when(orderRepository.findByIdForCounterUpdate(26486L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(26486L)).thenReturn(List.of(link));
        when(reviewRecoveryGateService.hasActiveRecoveryTasks(26486L)).thenReturn(true, false);
        when(orderTransactionService.handlePaymentStatus(order)).thenAnswer(call -> {
            order.setPayDay(LocalDate.now());
            order.getStatus().setTitle("Оплачено");
            return true;
        });

        assertFalse(service.applyConfirmedPrepaymentIfReady(order));
        assertTrue(service.applyConfirmedPrepaymentIfReady(order));
        assertFalse(service.applyConfirmedPrepaymentIfReady(order));

        assertEquals(originalPaidAt, link.getPaidAt());
        assertEquals(275000L, link.getConfirmedAmountKopecks());
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void recordedPaymentEvidenceRequiresPaidOrderOnExactReceiptDate() throws Exception {
        PaymentLinkService service = service(properties());
        var evidence = (com.hunt.otziv.payments.api.RecordedOrderPaymentEvidence)
                ReflectionTestUtils.getField(service, "settlementService");
        Order order = order(26194L, "Существующая оплата", BigDecimal.valueOf(1200));
        order.setStatus(new OrderStatus());
        order.getStatus().setTitle("Оплачено");
        LocalDate paidOn = LocalDate.of(2026, 11, 24);
        order.setPayDay(paidOn);
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));

        evidence.requireRecordedPayment(order.getId(), 120000L, paidOn);
        assertThrows(ResponseStatusException.class,
                () -> evidence.requireRecordedPayment(order.getId(), 120000L, paidOn.plusDays(1)));

        verify(paymentCheckService).requireSingleRecordedManualPayment(order.getId(), 120000L, paidOn);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void lostPrepaymentMarkerCannotChooseBetweenTwoConfirmedReceipts() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(26486L, "Неоднозначная предоплата", BigDecimal.valueOf(2750));
        order.setStatus(new OrderStatus());
        order.getStatus().setTitle("Публикация");
        PaymentLink first = contractorManualLink(9130L, order, 275000L, PaymentLinkStatus.CONFIRMED, 2935L);
        PaymentLink second = contractorManualLink(9131L, order, 275000L, PaymentLinkStatus.CONFIRMED, 2936L);
        when(orderRepository.findByIdForCounterUpdate(26486L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(26486L)).thenReturn(List.of(first, second));

        assertFalse(service.applyConfirmedPrepaymentIfReady(order));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void closeManualAsUnpaidCancelsOnlyInstructionAndPreservesAuditTrail() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(151L, "ООО Ручная сверка", BigDecimal.valueOf(1000));
        OrderStatus originalOrderStatus = new OrderStatus();
        originalOrderStatus.setTitle("Ожидает оплаты");
        order.setStatus(originalOrderStatus);
        PaymentLink link = new PaymentLink();
        link.setId(1510L);
        link.setOrder(order);
        link.setToken("manual-unpaid-token");
        link.setAmountKopecks(100000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualReportedAt(LocalDateTime.now().minusHours(2));
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        link.setExpiresAt(LocalDateTime.now().plusDays(10));

        when(paymentLinkRepository.findByIdWithOrder(1510L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(151L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(1510L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);

        AdminPaymentLinkResponse response = service.closeManualAsUnpaid(
                1510L,
                true,
                true,
                "Выписка карты получателя проверена за 09.07, перевода нет",
                "owner@example.ru",
                authentication
        );

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertTrue(link.getLastError().startsWith("manual_payment_absent_verified:"));
        assertTrue(link.getLastError().contains("checked_by=owner@example.ru"));
        assertTrue(link.getLastError().contains("Выписка карты получателя проверена"));
        assertEquals("CANCELED", response.status());
        assertNull(link.getPaidAt());
        assertNull(link.getManualConfirmedAt());
        assertNull(link.getManualConfirmedBy());
        assertNull(link.getConfirmedAmountKopecks());
        assertSame(originalOrderStatus, order.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(paymentInvoiceRetryScheduler, never()).cancelBadReviewAutoBan(any(Order.class), anyString());
        verify(paymentInvoiceRetryScheduler, never()).cancelBadReviewAutoBanInNewTransaction(any(), anyString());
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(1510L);

        InOrder lockOrder = inOrder(orderRepository, paymentLinkRepository);
        lockOrder.verify(paymentLinkRepository).findByIdWithOrder(1510L);
        lockOrder.verify(orderRepository).findByIdForCounterUpdate(151L);
        lockOrder.verify(paymentLinkRepository).findByIdForUpdate(1510L);
        lockOrder.verify(paymentLinkRepository).save(link);
    }

    @Test
    void closeManualAsUnpaidAllowsExpiredInstructionAfterStatementVerification() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(1512L, "ООО Истекшая инструкция", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(15120L);
        link.setOrder(order);
        link.setToken("expired-manual-unpaid-token");
        link.setAmountKopecks(100000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        link.setLastError("Платежная ссылка пересоздана из-за изменения суммы или маршрута оплаты");
        link.setExpiresAt(LocalDateTime.now().plusDays(30));

        when(paymentLinkRepository.findByIdWithOrder(15120L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(1512L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(15120L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);

        AdminPaymentLinkResponse response = service.closeManualAsUnpaid(
                15120L,
                true,
                true,
                "Выписка получателя проверена за весь период действия инструкции",
                "owner@example.ru",
                authentication
        );

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertEquals("CANCELED", response.status());
        assertTrue(link.getLastError().startsWith("manual_payment_absent_verified:"));
        assertNull(link.getPaidAt());
        assertNull(link.getManualConfirmedAt());
        verify(paymentLinkRepository).save(link);
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(15120L);
    }

    @Test
    void closeManualAsUnpaidReconcilesContractorRouteOnlyAfterCommit() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(1511L, "ООО Отложенное освобождение", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(15110L);
        link.setOrder(order);
        link.setToken("manual-unpaid-after-commit");
        link.setAmountKopecks(100000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualReportedAt(LocalDateTime.now().minusHours(2));
        link.setReceiptStatus(PaymentReceiptStatus.PENDING);
        link.setExpiresAt(LocalDateTime.now().plusDays(10));

        when(paymentLinkRepository.findByIdWithOrder(15110L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(1511L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(15110L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.closeManualAsUnpaid(
                    15110L,
                    true,
                    true,
                    "Выписка проверена, перевода нет",
                    "owner@example.ru",
                    authentication
            );

            verify(contractorPaymentShadowService, never()).reconcilePaymentLinkId(any());
            List<org.springframework.transaction.support.TransactionSynchronization> synchronizations =
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());
            synchronizations.getFirst().afterCommit();
            verify(contractorPaymentShadowService).reconcilePaymentLinkId(15110L);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void closeManualAsUnpaidRequiresBothAssertionsAndNoteBeforeReadingData() {
        PaymentLinkService service = service(properties());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.closeManualAsUnpaid(1510L, true, false, " ", "owner", authentication)
        );

        assertEquals(400, error.getStatusCode().value());
        verify(paymentLinkRepository, never()).findByIdWithOrder(any(Long.class));
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void closeManualAsUnpaidRejectsAnyExistingPaidEvidence() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(152L, "ООО Оплата обнаружена", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(1520L);
        link.setOrder(order);
        link.setToken("manual-paid-evidence-token");
        link.setAmountKopecks(100000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setConfirmedAmountKopecks(100000L);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(1520L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(152L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(1520L)).thenReturn(Optional.of(link));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.closeManualAsUnpaid(
                        1520L,
                        true,
                        true,
                        "Выписка проверена, но в записи уже есть подтвержденная сумма",
                        "owner",
                        authentication
                )
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void closeManualAsUnpaidRejectsPrivilegedActorWithoutOrderAccess() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(153L, "ООО Чужой заказ", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(1530L);
        link.setOrder(order);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);

        when(paymentLinkRepository.findByIdWithOrder(1530L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(153L)).thenReturn(Optional.of(order));
        ResponseStatusException denied = new ResponseStatusException(HttpStatus.FORBIDDEN, "Нет доступа к заказу");
        doThrow(denied).when(managerAccessService).requireOrderAccess(153L, authentication);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.closeManualAsUnpaid(
                        1530L,
                        true,
                        true,
                        "Выписка проверена, перевода нет",
                        "owner",
                        authentication
                )
        );

        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
        verify(paymentLinkRepository, never()).findByIdForUpdate(1530L);
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void reportManualPaymentRejectsMissingOrUnsafeExternalPaymentTarget() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(141L, "ООО Безопасная ручная оплата", BigDecimal.valueOf(500)));
        link.setToken("manual-external-unsafe");
        link.setAmountKopecks(50000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_EXTERNAL_LINK);
        link.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        link.setManualPaymentUrl("javascript:alert(document.cookie)");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenForUpdate("manual-external-unsafe"))
                .thenReturn(Optional.of(link));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.reportManualPayment("manual-external-unsafe")
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        assertNull(link.getManualReportedAt());
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void blankLegacyExternalTargetUsesTheSameEffectiveDefaultForReadAndReport() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(143L, "ООО Резервная ручная оплата", BigDecimal.valueOf(500)));
        link.setToken("manual-external-default");
        link.setAmountKopecks(50000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_EXTERNAL_LINK);
        link.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        link.setManualPaymentUrl(null);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenWithOrder("manual-external-default"))
                .thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("manual-external-default"))
                .thenReturn(Optional.of(link));

        var snapshot = service.publicLinkSnapshot("manual-external-default");
        assertTrue(snapshot.payable());
        assertEquals(ManualPaymentType.DEFAULT_EXTERNAL_PAYMENT_URL, snapshot.manualPaymentUrl());
        verify(paymentLinkRepository, never()).findByTokenForUpdate("manual-external-default");
        var response = service.publicLink("manual-external-default");
        service.reportManualPayment("manual-external-default");

        assertEquals(ManualPaymentType.DEFAULT_EXTERNAL_PAYMENT_URL, response.manualPaymentUrl());
        assertTrue(response.payable());
        assertEquals(PaymentLinkStatus.MANUAL_REPORTED, link.getStatus());
        assertNotNull(link.getManualReportedAt());
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void publicSnapshotWithholdsManualDestinationWhenOrderAmountChanged() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(143L, "ООО Изменение", BigDecimal.valueOf(600)));
        link.setToken("changed-amount");
        link.setAmountKopecks(50000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_EXTERNAL_LINK);
        link.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenWithOrder("changed-amount")).thenReturn(Optional.of(link));

        var snapshot = service.publicLinkSnapshot("changed-amount");

        assertFalse(snapshot.payable());
        assertEquals("", snapshot.manualPaymentUrl());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(paymentLinkRepository, never()).save(any());
        verifyNoInteractions(tbankClient, tochkaClient);
    }

    @Test
    void reportManualPaymentRejectsMobileBankTargetWithoutPhone() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(142L, "ООО Без телефона", BigDecimal.valueOf(500)));
        link.setToken("manual-mobile-no-phone");
        link.setAmountKopecks(50000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        link.setManualPhone("  ");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenForUpdate("manual-mobile-no-phone"))
                .thenReturn(Optional.of(link));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.reportManualPayment("manual-mobile-no-phone")
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        assertNull(link.getManualReportedAt());
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void confirmManualPaymentForCommonInvoiceDoesNotOpenNextOrderBeforeInvoiceCloses() throws Exception {
        CommonInvoicePaymentOperations commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties(), new TbankTokenSigner(), commonBillingService);
        Order order = order(16L, "ООО Общий счет", BigDecimal.valueOf(500));
        PaymentLink link = new PaymentLink();
        link.setId(16L);
        link.setOrder(order);
        link.setToken("manual-common-token");
        link.setAmountKopecks(50000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(16L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(16L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(16L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commonBillingService.isOrderInActiveCommonInvoice(16L)).thenReturn(true);
        when(orderTransactionService.handlePaymentStatus(order, false)).thenReturn(true);

        service.confirmManual(16L, "admin@example.ru");

        verify(orderTransactionService).handlePaymentStatus(order, false);
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(commonBillingService).applyConfirmedOrderPayment(
                eq(16L),
                any(LocalDateTime.class),
                eq("Ручная оплата заказа")
        );
    }

    @Test
    void confirmedWebhookInTestModeDoesNotTouchOrderPaymentTransition() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(20L, "ООО Тест", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(20L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o20-test");
        link.setAmountKopecks(1111L);
        link.setPayerEmail("PAYER@EXAMPLE.RU");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o20-test");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "12345");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o20-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(20L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.TEST_CONFIRMED, link.getStatus());
        assertEquals("12345", link.getTbankPaymentId());
        assertNotNull(link.getPaidAt());
        assertEquals("payer@example.ru", order.getCompany().getLastPayerEmail());
        assertNotNull(order.getCompany().getLastPayerEmailAt());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void inconsistentSignedTbankConfirmationCannotPayStandaloneOrder() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        properties.setApplyConfirmedPayments(true);
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(2021L, "ООО Проверка банка", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(2021L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o2021");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.INITIATED);

        for (Map.Entry<String, String> invalid : Map.of(
                "Success", "false", "ErrorCode", "5", "Amount", "0", "PaymentId", " ").entrySet()) {
            Map<String, String> payload = signedWebhook(signer, "o2021", "bank-2021", "CONFIRMED", 1111L);
            payload.put(invalid.getKey(), invalid.getValue());
            payload.put("Token", signer.sign(payload, "password"));
            assertThrows(ResponseStatusException.class, () -> service.handleTbankWebhook(payload), invalid.getKey());
        }

        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        verify(paymentLinkRepository, never()).findByTbankOrderIdWithOrder(anyString());
        verify(orderTransactionService, never()).handlePaymentStatus(any(), anyBoolean());
        verify(paymentLinkRepository, never()).save(any());
    }

    @Test
    void unknownFailedWebhookCannotReleaseReconciliationQuarantineOrAllowNewInvoice() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(23L, "ООО Карантин", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(23L);
        link.setOrder(order);
        link.setToken("quarantined-token");
        link.setTbankOrderId("o23-quarantine");
        link.setTbankPaymentId("payment-created-by-bank");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o23-quarantine");
        payload.put("Success", "false");
        payload.put("Status", "UNKNOWN_PROVIDER_STATE");
        payload.put("PaymentId", "payment-created-by-bank");
        payload.put("ErrorCode", "999");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o23-quarantine"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(23L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(23L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertTrue(link.getLastError().startsWith("bank_status_reconciliation_error:"));

        when(paymentLinkRepository.existsByOrder_IdAndStatusIn(eq(23L), anyCollection()))
                .thenReturn(true);

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.createForOrder(23L)
        );

        assertEquals(409, conflict.getStatusCode().value());
        verify(tbankClient, never()).init(any(), any(TbankInitCommand.class));
    }

    @Test
    void confirmedWebhookAppliesOrderPaymentTransitionOnlyWhenEnabled() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        properties.setApplyConfirmedPayments(true);
        TbankTokenSigner signer = new TbankTokenSigner();
        CommonInvoicePaymentOperations commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties, signer, commonBillingService);
        when(paymentProfileService.toRuntimeForTerminal(any(PaymentProfile.class), eq("terminal"))).thenReturn(new TbankPaymentProfile(
                1L,
                TbankPaymentProfile.PRIMARY_CODE,
                "Основной магазин",
                true,
                "terminal",
                "password",
                false
        ));
        when(paymentProfileService.isTestTerminal("terminal")).thenReturn(false);
        Order order = order(21L, "ООО Боевой тест", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(21L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o21-test");
        link.setAmountKopecks(1111L);
        link.setPayerEmail("BOY@EXAMPLE.RU");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o21-test");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "12346");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o21-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(21L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(21L)).thenReturn(Optional.of(link));
        when(commonBillingService.isOrderInActiveCommonInvoice(21L)).thenReturn(true);
        when(orderTransactionService.handlePaymentStatus(order, false)).thenReturn(true);

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("12346", link.getTbankPaymentId());
        assertNotNull(link.getPaidAt());
        assertEquals("boy@example.ru", order.getCompany().getLastPayerEmail());
        assertNotNull(order.getCompany().getLastPayerEmailAt());
        assertNull(link.getPaymentSuccessNotifiedAt());
        assertTrue(link.isPaymentSuccessNotificationRetryEligible());
        assertNull(link.getPaymentSuccessNotificationError());
        verify(orderTransactionService).handlePaymentStatus(order, false);
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentSuccessNotificationDeliveryService).deliverAfterCommit(link.getId());
        verify(paymentInvoiceRetryScheduler).cancelBadReviewAutoBanInNewTransaction(21L, "T-Bank/SBP оплата подтверждена");
        verify(commonBillingService).applyConfirmedOrderPayment(
                eq(21L),
                any(LocalDateTime.class),
                eq("T-Bank/SBP оплата заказа")
        );
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void confirmedWebhookBeforeOrderCompletionStoresPrepaymentWithoutClosingOrder() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        properties.setApplyConfirmedPayments(true);
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        when(paymentProfileService.toRuntimeForTerminal(any(PaymentProfile.class), eq("terminal"))).thenReturn(new TbankPaymentProfile(
                1L,
                TbankPaymentProfile.PRIMARY_CODE,
                "Основной магазин",
                true,
                "terminal",
                "password",
                false
        ));
        when(paymentProfileService.isTestTerminal("terminal")).thenReturn(false);
        Order order = order(210L, "ООО Предоплата", BigDecimal.valueOf(11.11));
        order.setAmount(2);
        order.setCounter(1);
        PaymentLink link = new PaymentLink();
        link.setId(210L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o210-test");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o210-test");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "123210");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o210-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(210L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertEquals(PaymentReceiptStatus.PENDING, link.getReceiptStatus());
        assertNotNull(link.getPaidAt());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void reportManualPaymentDoesNotDowngradeWebhookConfirmedLinkAfterTokenLock() {
        PaymentLinkService service = service(properties());
        PaymentLink confirmed = new PaymentLink();
        confirmed.setId(1401L);
        confirmed.setOrder(order(1401L, "ООО Уже оплачено", BigDecimal.valueOf(500)));
        confirmed.setToken("manual-confirmed-race");
        confirmed.setAmountKopecks(50000L);
        confirmed.setDescription("Оплата услуг");
        confirmed.setStatus(PaymentLinkStatus.CONFIRMED);
        confirmed.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        confirmed.setManualPhone("+79000000000");
        confirmed.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenForUpdate("manual-confirmed-race"))
                .thenReturn(Optional.of(confirmed));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.reportManualPayment("manual-confirmed-race")
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.CONFIRMED, confirmed.getStatus());
        assertNull(confirmed.getManualReportedAt());
        verify(paymentLinkRepository).findByTokenForUpdate("manual-confirmed-race");
        verify(paymentLinkRepository, never()).findByTokenWithOrder("manual-confirmed-race");
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void publicLinkDoesNotExposeStoredOrCompanyPayerEmail() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(22L, "ООО Автозаполнение", BigDecimal.valueOf(200));
        order.getCompany().setLastPayerEmail("Client@Example.Ru");
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken("token");
        link.setAmountKopecks(20000L);
        link.setDescription("Оплата услуг");
        link.setPayerEmail("Previous.Payer@Example.Ru");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenWithOrder("token")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("token")).thenReturn(Optional.of(link));

        assertEquals("", service.publicLink("token").payerEmail());
    }

    @Test
    void publicManualLinkHidesUnsafeLegacyUrlWithoutBreakingThePage() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(22L, "ООО Старые реквизиты", BigDecimal.valueOf(200)));
        link.setToken("legacy-unsafe-manual");
        link.setAmountKopecks(20000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_EXTERNAL_LINK);
        link.setManualPaymentType(ManualPaymentType.EXTERNAL_LINK);
        link.setManualPaymentUrl("javascript:alert(document.cookie)");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenWithOrder("legacy-unsafe-manual"))
                .thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("legacy-unsafe-manual"))
                .thenReturn(Optional.of(link));

        var response = service.publicLink("legacy-unsafe-manual");

        assertEquals("", response.manualPaymentUrl());
        assertFalse(response.payable());
    }

    @Test
    void createForOrderRemovesReceiptRequestFromTbankCopyText() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        PaymentProfile profile = profile(6L, TbankPaymentProfile.PRIMARY_CODE, "Основной магазин", "primary-terminal");
        when(paymentProfileService.selectForManager(any())).thenReturn(profile);
        when(appSettingService.getString(
                eq(AppSettingService.CLIENT_MESSAGES_PAYMENT_LINK_COPY_TEXT),
                anyString()
        )).thenReturn("{companyAndFilial}\n\n{paymentInstruction}\n\nПришлите чек, пожалуйста, как оплатите.");
        Order order = order(34L, "ООО T-Bank", BigDecimal.valueOf(500));

        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(34L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty());
        when(orderRepository.findByIdForMutation(34L)).thenReturn(Optional.of(order));
        when(badReviewTaskService.getSummaryForOrder(34L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ManagerPaymentLinkResponse response = service.createForOrder(34L);

        assertTrue(response.copyText().contains("Ссылка на оплату: https://example.ru/pay/"));
        assertFalse(response.copyText().toLowerCase(Locale.ROOT).contains("пришлите чек"));
    }

    @Test
    void publicLinkReturnsLatestActiveLinkWhenOldTokenWasRetired() {
        PaymentLinkService service = service(properties());
        Order order = order(22115L, "ООО Старая ссылка", BigDecimal.valueOf(3000));
        PaymentLink oldLink = new PaymentLink();
        oldLink.setId(1L);
        oldLink.setOrder(order);
        oldLink.setToken("old-token");
        oldLink.setAmountKopecks(300000L);
        oldLink.setDescription("Оплата услуг");
        oldLink.setStatus(PaymentLinkStatus.EXPIRED);
        oldLink.setExpiresAt(LocalDateTime.now().plusDays(80));

        PaymentLink newLink = new PaymentLink();
        newLink.setId(2L);
        newLink.setOrder(order);
        newLink.setToken("new-token");
        newLink.setAmountKopecks(300000L);
        newLink.setDescription("Оплата услуг");
        newLink.setStatus(PaymentLinkStatus.CREATED);
        newLink.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("old-token")).thenReturn(Optional.of(oldLink));
        when(paymentLinkRepository.findByTokenForUpdate("old-token")).thenReturn(Optional.of(oldLink));
        when(paymentLinkRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(newLink));
        when(paymentLinkRepository.findByIdWithOrder(2L)).thenReturn(Optional.of(newLink));
        when(orderRepository.findByIdForCounterUpdate(22115L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(22115L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(newLink));

        var response = service.publicLink("old-token");

        assertEquals("new-token", response.token());
        assertEquals("CREATED", response.status());
        assertTrue(response.payable());
        InOrder lockOrder = inOrder(paymentLinkRepository, orderRepository);
        lockOrder.verify(paymentLinkRepository).findByTokenForUpdate("old-token");
        lockOrder.verify(orderRepository).findByIdForCounterUpdate(22115L);
        lockOrder.verify(paymentLinkRepository)
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        eq(22115L),
                        anyCollection(),
                        any(LocalDateTime.class)
                );
        lockOrder.verify(paymentLinkRepository).findByIdForUpdate(2L);
    }

    @Test
    void publicLinkCreatesReplacementWhenOldTokenHasNoActiveSuccessor() {
        PaymentLinkService service = service(properties());
        Order order = order(22116L, "ООО Автозамена", BigDecimal.valueOf(3000));
        PaymentLink oldLink = new PaymentLink();
        oldLink.setId(1L);
        oldLink.setOrder(order);
        oldLink.setToken("old-token");
        oldLink.setAmountKopecks(300000L);
        oldLink.setDescription("Оплата услуг");
        oldLink.setStatus(PaymentLinkStatus.EXPIRED);
        oldLink.setExpiresAt(LocalDateTime.now().plusDays(80));

        PaymentLink newLink = new PaymentLink();
        newLink.setId(2L);
        newLink.setOrder(order);
        newLink.setToken("created-token");
        newLink.setAmountKopecks(300000L);
        newLink.setDescription("Оплата услуг");
        newLink.setStatus(PaymentLinkStatus.CREATED);
        newLink.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("old-token")).thenReturn(Optional.of(oldLink));
        when(paymentLinkRepository.findByTokenForUpdate("old-token")).thenReturn(Optional.of(oldLink));
        when(paymentLinkRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(newLink));
        when(paymentLinkRepository.findByIdWithOrder(2L)).thenReturn(Optional.of(newLink));
        when(orderRepository.findByIdForCounterUpdate(22116L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(22116L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty(), Optional.empty(), Optional.of(newLink));
        when(badReviewTaskService.getSummaryForOrder(22116L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.publicLink("old-token");

        assertEquals("created-token", response.token());
        assertEquals("CREATED", response.status());
        assertTrue(response.payable());
        verify(paymentLinkRepository, times(2)).save(any(PaymentLink.class));
    }

    @Test
    void publicLinkReturnsFreshSuccessorForProviderCanceledSbpSession() {
        PaymentLinkService service = service(properties());
        Order order = order(25534L, "Топ лазер про", BigDecimal.valueOf(1000));
        PaymentLink canceledSbp = new PaymentLink();
        canceledSbp.setId(6914L);
        canceledSbp.setOrder(order);
        canceledSbp.setToken("canceled-sbp-token");
        canceledSbp.setAmountKopecks(100000L);
        canceledSbp.setDescription("Оплата услуг");
        canceledSbp.setStatus(PaymentLinkStatus.CANCELED);
        canceledSbp.setPaymentMethod(PaymentMethod.SBP_QR);
        canceledSbp.setTbankPaymentId("9101622338");
        canceledSbp.setProviderTerminalStatus("CANCELED");
        canceledSbp.setExpiresAt(LocalDateTime.now().plusDays(80));

        PaymentLink replacement = new PaymentLink();
        replacement.setId(7001L);
        replacement.setOrder(order);
        replacement.setToken("fresh-payment-token");
        replacement.setAmountKopecks(100000L);
        replacement.setDescription("Оплата услуг");
        replacement.setStatus(PaymentLinkStatus.CREATED);
        replacement.setPaymentMethod(PaymentMethod.BANK_FORM);
        replacement.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("canceled-sbp-token"))
                .thenReturn(Optional.of(canceledSbp));
        when(paymentLinkRepository.findByTokenForUpdate("canceled-sbp-token"))
                .thenReturn(Optional.of(canceledSbp));
        when(paymentLinkRepository.findByIdForUpdate(7001L)).thenReturn(Optional.of(replacement));
        when(paymentLinkRepository.findByIdWithOrder(7001L)).thenReturn(Optional.of(replacement));
        when(orderRepository.findByIdForCounterUpdate(25534L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(25534L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.of(replacement));

        var response = service.publicLink("canceled-sbp-token");

        assertEquals("fresh-payment-token", response.token());
        assertEquals("CREATED", response.status());
        assertTrue(response.payable());
        verify(paymentLinkRepository, never()).save(canceledSbp);
    }

    @Test
    void publicLinkDoesNotReopenInternalCancellationWithoutProviderEvidence() {
        PaymentLinkService service = service(properties());
        Order order = order(25535L, "Внутренняя отмена", BigDecimal.valueOf(1000));
        PaymentLink canceled = new PaymentLink();
        canceled.setId(6915L);
        canceled.setOrder(order);
        canceled.setToken("internally-canceled-token");
        canceled.setAmountKopecks(100000L);
        canceled.setDescription("Оплата услуг");
        canceled.setStatus(PaymentLinkStatus.CANCELED);
        canceled.setPaymentMethod(PaymentMethod.BANK_FORM);
        canceled.setTbankPaymentId("bank-payment-still-ambiguous");
        canceled.setLastError("Внешнее сообщение достоверно не отправлено");
        canceled.setExpiresAt(LocalDateTime.now().plusDays(80));

        when(paymentLinkRepository.findByTokenWithOrder("internally-canceled-token"))
                .thenReturn(Optional.of(canceled));
        when(paymentLinkRepository.findByTokenForUpdate("internally-canceled-token"))
                .thenReturn(Optional.of(canceled));
        when(orderRepository.findByIdForCounterUpdate(25535L)).thenReturn(Optional.of(order));

        var response = service.publicLink("internally-canceled-token");

        assertEquals("internally-canceled-token", response.token());
        assertEquals("CANCELED", response.status());
        assertFalse(response.payable());
        verify(paymentLinkRepository, never())
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        anyLong(), anyCollection(), any(LocalDateTime.class));
    }

    @Test
    void publicLinkCreatesReplacementForManualPaidRetiredLinkWhenOrderReturnedToReminder() {
        PaymentLinkService service = service(properties());
        Order order = order(22671L, "КЛИМАТпроф", BigDecimal.valueOf(2500));
        order.setStatus(OrderStatus.builder().title("Напоминание").build());

        PaymentLink oldLink = new PaymentLink();
        oldLink.setId(800L);
        oldLink.setOrder(order);
        oldLink.setToken("old-token");
        oldLink.setAmountKopecks(250000L);
        oldLink.setDescription("Оплата услуг");
        oldLink.setStatus(PaymentLinkStatus.CANCELED);
        oldLink.setLastError("Заказ отмечен оплаченным вручную; старая ссылка закрыта");
        oldLink.setExpiresAt(LocalDateTime.now().plusDays(80));

        PaymentLink newLink = new PaymentLink();
        newLink.setId(801L);
        newLink.setOrder(order);
        newLink.setToken("new-token");
        newLink.setAmountKopecks(250000L);
        newLink.setDescription("Оплата услуг");
        newLink.setStatus(PaymentLinkStatus.CREATED);
        newLink.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("old-token")).thenReturn(Optional.of(oldLink));
        when(paymentLinkRepository.findByTokenForUpdate("old-token")).thenReturn(Optional.of(oldLink));
        when(paymentLinkRepository.findByIdForUpdate(801L)).thenReturn(Optional.of(newLink));
        when(paymentLinkRepository.findByIdWithOrder(801L)).thenReturn(Optional.of(newLink));
        when(orderRepository.findByIdForCounterUpdate(22671L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(22671L),
                anyCollection(),
                any(LocalDateTime.class)
        )).thenReturn(Optional.empty(), Optional.empty(), Optional.of(newLink));
        when(badReviewTaskService.getSummaryForOrder(22671L)).thenReturn(null);
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.publicLink("old-token");

        assertEquals("new-token", response.token());
        assertEquals("CREATED", response.status());
        assertTrue(response.payable());
        verify(paymentLinkRepository, times(2)).save(any(PaymentLink.class));
    }

    @Test
    void publicLinkSynchronizesInitiatedPaymentFromTbankGetState() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(23L, "ООО Возврат", BigDecimal.valueOf(250));
        PaymentLink link = new PaymentLink();
        link.setId(23L);
        link.setOrder(order);
        link.setToken("token");
        link.setAmountKopecks(25000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setTbankPaymentId("payment-23");
        link.setTbankTerminalKey("terminal");
        link.setPayerEmail("RETURN@EXAMPLE.RU");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenWithOrder("token")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("token")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(23L)).thenReturn(Optional.of(order));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-23"))).thenReturn(new TbankGetStateResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "CONFIRMED",
                "payment-23",
                "order-23",
                25000L
        ));

        var snapshot = service.publicLinkSnapshot("token");
        assertEquals("INITIATED", snapshot.status());
        assertEquals(25000L, snapshot.amountKopecks());
        assertFalse(snapshot.payable());
        assertNull(link.getBankReconciliationAttemptedAt());
        verifyNoInteractions(tbankClient, tochkaClient);
        verify(paymentLinkRepository, never()).findByTokenForUpdate("token");

        var response = service.publicLink("token");

        assertEquals(PaymentLinkStatus.TEST_CONFIRMED, link.getStatus());
        assertEquals("TEST_CONFIRMED", response.status());
        assertFalse(response.payable());
        assertNotNull(link.getPaidAt());
        assertEquals("return@example.ru", order.getCompany().getLastPayerEmail());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-23"));
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void publicLinkIgnoresStaleBankDowngradeAfterWebhookConfirmedLockedRow() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(2301L, "ООО Гонка webhook", BigDecimal.valueOf(250));

        PaymentLink observed = new PaymentLink();
        observed.setId(2301L);
        observed.setOrder(order);
        observed.setToken("public-bank-race");
        observed.setAmountKopecks(25000L);
        observed.setDescription("Оплата услуг");
        observed.setStatus(PaymentLinkStatus.INITIATED);
        observed.setTbankPaymentId("payment-2301");
        observed.setTbankTerminalKey("terminal");
        observed.setExpiresAt(LocalDateTime.now().plusDays(1));

        PaymentLink confirmed = new PaymentLink();
        confirmed.setId(2301L);
        confirmed.setOrder(order);
        confirmed.setToken("public-bank-race");
        confirmed.setAmountKopecks(25000L);
        confirmed.setDescription("Оплата услуг");
        confirmed.setStatus(PaymentLinkStatus.CONFIRMED);
        confirmed.setTbankPaymentId("payment-2301");
        confirmed.setTbankTerminalKey("terminal");
        confirmed.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenWithOrder("public-bank-race"))
                .thenReturn(Optional.of(observed));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-2301")))
                .thenReturn(new TbankGetStateResponse(
                        false,
                        "1051",
                        "rejected",
                        null,
                        "terminal",
                        "REJECTED",
                        "payment-2301",
                        "order-2301",
                        25000L
                ));
        when(paymentLinkRepository.findByTokenForUpdate("public-bank-race"))
                .thenReturn(Optional.of(confirmed));
        when(orderRepository.findByIdForCounterUpdate(2301L)).thenReturn(Optional.of(order));

        var response = service.publicLink("public-bank-race");

        assertEquals(PaymentLinkStatus.CONFIRMED, confirmed.getStatus());
        assertEquals("CONFIRMED", response.status());
        assertFalse(response.payable());
        InOrder ordered = inOrder(tbankClient, orderRepository, paymentLinkRepository);
        ordered.verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-2301"));
        ordered.verify(orderRepository).findByIdForCounterUpdate(2301L);
        ordered.verify(paymentLinkRepository).findByTokenForUpdate("public-bank-race");
        verify(paymentLinkRepository, never()).save(confirmed);
    }

    @Test
    void publicLinkDebouncesRepeatedProviderStateFailures() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(23011L, "ООО Debounce", BigDecimal.valueOf(250));
        PaymentLink link = new PaymentLink();
        link.setId(23011L);
        link.setOrder(order);
        link.setToken("public-bank-debounce");
        link.setAmountKopecks(25000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setTbankPaymentId("payment-23011");
        link.setTbankTerminalKey("terminal");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenWithOrder("public-bank-debounce"))
                .thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("public-bank-debounce"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(23011L)).thenReturn(Optional.of(order));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-23011")))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "provider timeout"));

        var first = service.publicLink("public-bank-debounce");
        var second = service.publicLink("public-bank-debounce");

        assertEquals("INITIATED", first.status());
        assertEquals("INITIATED", second.status());
        org.junit.jupiter.api.Assertions.assertNotNull(link.getBankReconciliationAttemptedAt());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-23011"));
    }

    @Test
    void publicLinkExpirationRechecksLockedStatusAndKeepsConfirmedTerminal() {
        PaymentLinkService service = service(properties());
        Order order = order(2302L, "ООО Гонка срока", BigDecimal.valueOf(250));

        PaymentLink stale = new PaymentLink();
        stale.setId(2302L);
        stale.setOrder(order);
        stale.setToken("public-expiry-race");
        stale.setAmountKopecks(25000L);
        stale.setDescription("Оплата услуг");
        stale.setStatus(PaymentLinkStatus.CREATED);
        stale.setExpiresAt(LocalDateTime.now().minusMinutes(1));

        PaymentLink confirmed = new PaymentLink();
        confirmed.setId(2302L);
        confirmed.setOrder(order);
        confirmed.setToken("public-expiry-race");
        confirmed.setAmountKopecks(25000L);
        confirmed.setDescription("Оплата услуг");
        confirmed.setStatus(PaymentLinkStatus.CONFIRMED);
        confirmed.setExpiresAt(LocalDateTime.now().minusMinutes(1));

        when(paymentLinkRepository.findByTokenWithOrder("public-expiry-race"))
                .thenReturn(Optional.of(stale));
        when(paymentLinkRepository.findByTokenForUpdate("public-expiry-race"))
                .thenReturn(Optional.of(confirmed));

        var response = service.publicLink("public-expiry-race");

        assertEquals(PaymentLinkStatus.CONFIRMED, confirmed.getStatus());
        assertEquals("CONFIRMED", response.status());
        assertFalse(response.payable());
        verify(paymentLinkRepository).findByTokenForUpdate("public-expiry-race");
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
    }

    @Test
    void publicLinkReconcilesQuarantinedProviderPaymentAndKeepsItNonPayable() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(231L, "ООО Сверка ссылки", BigDecimal.valueOf(250));
        PaymentLink link = new PaymentLink();
        link.setId(231L);
        link.setOrder(order);
        link.setToken("needs-reconciliation");
        link.setAmountKopecks(25000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setTbankPaymentId("payment-231");
        link.setTbankTerminalKey("terminal");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenWithOrder("needs-reconciliation"))
                .thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("needs-reconciliation"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(231L)).thenReturn(Optional.of(order));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-231")))
                .thenReturn(new TbankGetStateResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "CONFIRMED",
                        "payment-231",
                        "order-231",
                        25000L
                ));

        var response = service.publicLink("needs-reconciliation");

        assertEquals(PaymentLinkStatus.TEST_CONFIRMED, link.getStatus());
        assertEquals("TEST_CONFIRMED", response.status());
        assertFalse(response.payable());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-231"));
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void publicLinkDoesNotReplaceOrExposeQuarantinedProviderPaymentAsPayable() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(232L);
        link.setOrder(order(232L, "ООО Ссылка на сверке", BigDecimal.valueOf(250)));
        link.setToken("quarantined-provider-payment");
        link.setAmountKopecks(25000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setTbankPaymentId("payment-232");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenWithOrder("quarantined-provider-payment"))
                .thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("quarantined-provider-payment"))
                .thenReturn(Optional.of(link));

        var response = service.publicLink("quarantined-provider-payment");

        assertEquals("quarantined-provider-payment", response.token());
        assertEquals("NEEDS_RECONCILIATION", response.status());
        assertFalse(response.payable());
        verify(paymentLinkRepository, never())
                .findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
                        eq(232L),
                        anyCollection(),
                        any(LocalDateTime.class)
                );
        verify(orderRepository, never()).findByIdForMutation(232L);
    }

    @Test
    void initDoesNotExpireOrRetryQuarantinedProviderPaymentAfterPublicTtl() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(233L);
        link.setOrder(order(233L, "ООО Просроченная сверка", BigDecimal.valueOf(250)));
        link.setToken("expired-reconciliation");
        link.setAmountKopecks(25000L);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setTbankPaymentId("payment-233");
        link.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(paymentLinkRepository.findByTokenWithOrder("expired-reconciliation"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(233L)).thenReturn(Optional.of(link.getOrder()));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "expired-reconciliation",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.9",
                        "JUnit UA"
                )
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void initMovesExpiredReservationToRecoverableQuarantineBeforePayableValidation() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(235L);
        link.setOrder(order(235L, "ООО Истекший Init", BigDecimal.valueOf(250)));
        link.setToken("expired-init-reservation");
        link.setAmountKopecks(25000L);
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setBankInitNonce("expired-init-nonce");
        link.setBankInitLeaseUntil(LocalDateTime.now().minusMinutes(1));
        link.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        when(paymentLinkRepository.findByTokenWithOrder("expired-init-reservation"))
                .thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("expired-init-reservation"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(235L)).thenReturn(Optional.of(link.getOrder()));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "expired-init-reservation",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.9",
                        "JUnit UA"
                )
        );

        assertEquals(409, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        assertTrue(link.getLastError().startsWith("bank_init_ambiguous:"));
        verify(paymentLinkRepository).save(link);
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
    }

    @Test
    void initDoesNotCreateAnotherBankPaymentAfterAuthorization() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setId(234L);
        link.setOrder(order(234L, "ООО Авторизовано", BigDecimal.valueOf(250)));
        link.setToken("authorized-payment");
        link.setAmountKopecks(25000L);
        link.setStatus(PaymentLinkStatus.AUTHORIZED);
        link.setTbankPaymentId("payment-234");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(paymentLinkRepository.findByTokenWithOrder("authorized-payment"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(234L)).thenReturn(Optional.of(link.getOrder()));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "authorized-payment",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.9",
                        "JUnit UA"
                )
        );

        assertEquals(409, error.getStatusCode().value());
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
    }

    @Test
    void initRejectsSecondPublicTokenWhileAnotherOrderLinkHasActiveReservation() {
        PaymentLinkService service = service(properties());
        Order order = order(236L, "ООО Два публичных токена", BigDecimal.valueOf(250));
        PaymentLink first = new PaymentLink();
        first.setId(2361L);
        first.setOrder(order);
        first.setToken("first-public-token");
        first.setStatus(PaymentLinkStatus.CREATED);
        first.setAmountKopecks(25000L);
        first.setBankInitNonce("first-active-init");
        first.setBankInitLeaseUntil(LocalDateTime.now().plusMinutes(1));
        first.setExpiresAt(LocalDateTime.now().plusDays(1));
        PaymentLink second = new PaymentLink();
        second.setId(2362L);
        second.setOrder(order);
        second.setToken("second-public-token");
        second.setStatus(PaymentLinkStatus.CREATED);
        second.setAmountKopecks(25000L);
        second.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByTokenWithOrder("second-public-token"))
                .thenReturn(Optional.of(second));
        when(paymentLinkRepository.findByTokenForUpdate("second-public-token"))
                .thenReturn(Optional.of(second));
        when(orderRepository.findByIdForCounterUpdate(236L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(236L)).thenReturn(List.of(first, second));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "second-public-token",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.9",
                        "JUnit UA"
                )
        );

        assertEquals(409, conflict.getStatusCode().value());
        assertNull(second.getBankInitNonce());
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
    }

    @Test
    void initUsesShortBankRedirectDueInsteadOfPublicLinkTtl() {
        TbankPaymentProperties properties = properties();
        properties.setLinkTtl(Duration.ofDays(90));
        properties.setRedirectDue(Duration.ofDays(7));
        PaymentLinkService service = service(properties);
        Order order = order(30L, "ООО Платеж", BigDecimal.valueOf(123.45));
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken("token");
        link.setAmountKopecks(12345L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        org.mockito.Mockito.lenient().when(paymentLinkRepository.findByTokenWithOrder("token"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(30L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class))).thenAnswer(invocation -> new TbankInitResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "NEW",
                "payment-1",
                invocation.getArgument(1, TbankInitCommand.class).orderId(),
                12345L,
                "https://securepay.tinkoff.ru/pay"
        ));

        OffsetDateTime minExpected = OffsetDateTime.now(ZoneId.of("Europe/Moscow")).plusDays(7).minusSeconds(2);
        PublicPaymentInitResponse response = service.init(
                "token",
                "PAYER@EXAMPLE.RU",
                true,
                true,
                true,
                "203.0.113.7",
                "JUnit UA"
        );

        ArgumentCaptor<TbankInitCommand> captor = ArgumentCaptor.forClass(TbankInitCommand.class);
        ArgumentCaptor<TbankPaymentProfile> profileCaptor = ArgumentCaptor.forClass(TbankPaymentProfile.class);
        verify(tbankClient).init(profileCaptor.capture(), captor.capture());
        TbankInitCommand command = captor.getValue();
        OffsetDateTime maxExpected = OffsetDateTime.now(ZoneId.of("Europe/Moscow")).plusDays(7).plusSeconds(2);

        assertEquals(TbankPaymentProfile.PRIMARY_CODE, profileCaptor.getValue().code());
        assertEquals("payer@example.ru", command.email());
        assertTrue(command.redirectDueDate().isAfter(minExpected));
        assertTrue(command.redirectDueDate().isBefore(maxExpected));
        assertEquals("203.0.113.7", link.getConsentIp());
        assertEquals("JUnit UA", link.getConsentUserAgent());
        assertEquals("https://example.ru/offer", link.getOfferDocumentUrl());
        assertEquals("https://example.ru/privacy", link.getPrivacyDocumentUrl());
        assertEquals("https://example.ru/receipt-consent", link.getReceiptConsentDocumentUrl());
        assertNotNull(link.getOfferConsentAt());
        assertNotNull(link.getPrivacyConsentAt());
        assertNotNull(link.getReceiptConsentAt());
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertEquals("https://securepay.tinkoff.ru/pay", link.getPaymentUrl());
        assertEquals("https://securepay.tinkoff.ru/pay", response.paymentUrl());
    }

    @Test
    void bankInitResponseAfterConcurrentPrepaymentPreservesMarker() {
        PaymentLinkService service = service(properties());
        Order order = order(304L, "ООО Предоплата во время Init", BigDecimal.valueOf(123.45));
        PaymentLink link = payableLink(order, "concurrent-prepayment-init", 12345L);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(304L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> {
                    TbankInitCommand command = invocation.getArgument(1, TbankInitCommand.class);
                    link.setStatus(PaymentLinkStatus.CONFIRMED);
                    link.setTbankPaymentId("payment-prepaid-init");
                    link.setLastError("prepaid_waiting_order_completion");
                    return new TbankInitResponse(
                            true,
                            "0",
                            null,
                            null,
                            "terminal",
                            "CONFIRMED",
                            "payment-prepaid-init",
                            command.orderId(),
                            12345L,
                            "https://securepay.tinkoff.ru/pay"
                    );
                });

        PublicPaymentInitResponse response = service.init(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                "203.0.113.7",
                "JUnit UA"
        );

        assertEquals("CONFIRMED", response.status());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
    }

    @Test
    void matchingConfirmedWebhookBeforeInitResponseDoesNotReplayOrderTransition() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        properties.setApplyConfirmedPayments(true);
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(307L, "ООО Webhook раньше Init", BigDecimal.valueOf(123.45));
        PaymentLink link = payableLink(order, "webhook-before-init-response", 12345L);
        link.setId(3070L);

        when(paymentProfileService.isTestTerminal("terminal")).thenReturn(false);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate(link.getToken())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByOrderIdForUpdate(307L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(anyString())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(3070L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(307L)).thenReturn(Optional.of(order));
        doAnswer(invocation -> {
            if (link.getStatus() == PaymentLinkStatus.CONFIRMED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Заказ уже оплачен");
            }
            return null;
        }).when(orderPaymentIntegrityService).assertPaymentCycleAllowed(order);
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> {
                    TbankInitCommand command = invocation.getArgument(1, TbankInitCommand.class);
                    assertNotNull(link.getBankInitNonce());
                    service.handleTbankWebhook(signedWebhook(
                            signer,
                            command.orderId(),
                            "payment-webhook-first",
                            "CONFIRMED",
                            12345L
                    ));
                    assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
                    assertNotNull(link.getBankInitNonce());
                    return new TbankInitResponse(
                            true,
                            "0",
                            null,
                            null,
                            "terminal",
                            "CONFIRMED",
                            "payment-webhook-first",
                            command.orderId(),
                            12345L,
                            "https://securepay.tinkoff.ru/pay"
                    );
                });

        PublicPaymentInitResponse response = service.init(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                "203.0.113.7",
                "JUnit UA"
        );

        assertEquals("CONFIRMED", response.status());
        assertEquals("payment-webhook-first", response.paymentId());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("payment-webhook-first", link.getTbankPaymentId());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
    }

    @Test
    void ambiguousBankInitFailureAfterConcurrentPrepaymentPreservesMarker() {
        PaymentLinkService service = service(properties());
        Order order = order(305L, "ООО Предоплата при ошибке Init", BigDecimal.valueOf(123.45));
        PaymentLink link = payableLink(order, "concurrent-prepayment-init-failure", 12345L);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(305L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> {
                    link.setStatus(PaymentLinkStatus.CONFIRMED);
                    link.setTbankPaymentId("payment-prepaid-init-failure");
                    link.setLastError("prepaid_waiting_order_completion");
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "provider timeout");
                });

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        link.getToken(),
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.7",
                        "JUnit UA"
                )
        );

        assertEquals(502, failure.getStatusCode().value());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertNull(link.getBankInitNonce());
    }

    @Test
    void bankInitResponseAfterConcurrentOrderSettlementIsQuarantined() {
        PaymentLinkService service = service(properties());
        Order order = order(306L, "ООО Закрытие во время Init", BigDecimal.valueOf(123.45));
        PaymentLink link = payableLink(order, "concurrent-order-settlement", 12345L);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(306L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> {
                    doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Заказ уже оплачен"))
                            .when(orderPaymentIntegrityService)
                            .assertPaymentCycleAllowed(order);
                    TbankInitCommand command = invocation.getArgument(1, TbankInitCommand.class);
                    return new TbankInitResponse(
                            true,
                            "0",
                            null,
                            null,
                            "terminal",
                            "NEW",
                            "payment-after-settlement",
                            command.orderId(),
                            12345L,
                            "https://securepay.tinkoff.ru/pay"
                    );
                });

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        link.getToken(),
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.7",
                        "JUnit UA"
                )
        );

        assertEquals(409, conflict.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("payment-after-settlement", link.getTbankPaymentId());
        assertTrue(link.getLastError().contains("order_settled_during_init_response"));
    }

    @Test
    void initRejectsUnsafeProviderUrlAndRetainsPaymentIdForReconciliation() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(301L, "ООО Опасная ссылка", BigDecimal.valueOf(123.45)));
        link.setToken("unsafe-provider-url");
        link.setAmountKopecks(12345L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("unsafe-provider-url")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(301L)).thenReturn(Optional.of(link.getOrder()));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class))).thenAnswer(invocation -> new TbankInitResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "NEW",
                "payment-unsafe-url",
                invocation.getArgument(1, TbankInitCommand.class).orderId(),
                12345L,
                "javascript:alert(document.cookie)"
        ));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "unsafe-provider-url",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.7",
                        "JUnit UA"
                )
        );

        assertEquals(502, exception.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("payment-unsafe-url", link.getTbankPaymentId());
        assertNull(link.getPaymentUrl());
        assertTrue(link.getLastError().startsWith("unsafe_tbank_payment_url:"));
        verify(paymentLinkRepository, times(3)).save(link);

        ResponseStatusException retryException = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "unsafe-provider-url",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.7",
                        "JUnit UA"
                )
        );
        assertEquals(409, retryException.getStatusCode().value());
        verify(tbankClient, times(1)).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
    }

    @Test
    void initQuarantinesUnsafeCachedProviderUrlWithoutCreatingAnotherPayment() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(303L, "ООО Старая опасная ссылка", BigDecimal.valueOf(123.45)));
        link.setToken("unsafe-cached-provider-url");
        link.setAmountKopecks(12345L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setTbankPaymentId("cached-payment-id");
        link.setPaymentUrl("javascript:cached-recipient()");
        link.setExpiresAt(LocalDateTime.now().plusDays(90));
        when(paymentLinkRepository.findByTokenWithOrder("unsafe-cached-provider-url"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(303L)).thenReturn(Optional.of(link.getOrder()));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.init(
                        "unsafe-cached-provider-url",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "203.0.113.7",
                        "JUnit UA"
                )
        );

        assertEquals(502, exception.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNull(link.getPaymentUrl());
        assertTrue(link.getLastError().startsWith("unsafe_cached_tbank_payment_url:"));
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void initSbpQuarantinesUnsafeFallbackUrlAfterBankPaymentWasCreated() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(302L, "ООО Опасная резервная ссылка", BigDecimal.valueOf(123.45)));
        link.setToken("unsafe-sbp-provider-url");
        link.setAmountKopecks(12345L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));
        when(paymentLinkRepository.findByTokenWithOrder("unsafe-sbp-provider-url"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(302L)).thenReturn(Optional.of(link.getOrder()));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> new TbankInitResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "NEW",
                        "payment-unsafe-sbp-url",
                        invocation.getArgument(1, TbankInitCommand.class).orderId(),
                        12345L,
                        "data:text/html,<script>alert(1)</script>"
                ));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.initSbp(
                        "unsafe-sbp-provider-url",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        null,
                        "203.0.113.8",
                        "JUnit UA"
                )
        );

        assertEquals(502, error.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals(PaymentMethod.SBP_QR, link.getPaymentMethod());
        assertEquals("payment-unsafe-sbp-url", link.getTbankPaymentId());
        assertNull(link.getPaymentUrl());
        assertTrue(link.getLastError().startsWith("unsafe_tbank_payment_url:"));
        verify(tbankClient, never()).getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class));
        verify(paymentLinkRepository, times(3)).save(link);
    }

    @Test
    void initRejectsPaymentWithoutRequiredConsents() {
        PaymentLinkService service = service(properties());
        Order order = order(31L, "ООО Без согласий", BigDecimal.valueOf(123.45));
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken("token");
        link.setAmountKopecks(12345L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> service.init("token", "PAYER@EXAMPLE.RU", true, false, true, "203.0.113.7", "JUnit UA")
        );
        verify(tbankClient, never()).init(any(TbankPaymentProfile.class), any(TbankInitCommand.class));
    }

    @Test
    void initSbpCreatesPaymentPayloadAfterBankInitAndStoresPaymentMethod() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(32L, "ООО СБП", BigDecimal.valueOf(321));
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken("token");
        link.setAmountKopecks(32100L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("token")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(32L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class))).thenAnswer(invocation -> new TbankInitResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "NEW",
                "payment-sbp",
                invocation.getArgument(1, TbankInitCommand.class).orderId(),
                32100L,
                "https://securepay.tinkoff.ru/pay"
        ));
        when(tbankClient.getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class))).thenReturn(new TbankGetQrResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "payment-sbp",
                "https://qr.nspk.ru/AS100000000111"
        ));

        PublicPaymentInitResponse response = service.initSbp(
                "token",
                "SBP@EXAMPLE.RU",
                true,
                true,
                true,
                null,
                "203.0.113.8",
                "JUnit UA"
        );

        ArgumentCaptor<TbankGetQrCommand> qrCaptor = ArgumentCaptor.forClass(TbankGetQrCommand.class);
        verify(tbankClient).getQr(any(TbankPaymentProfile.class), qrCaptor.capture());
        assertEquals("payment-sbp", qrCaptor.getValue().paymentId());
        assertEquals("PAYLOAD", qrCaptor.getValue().dataType());
        assertEquals(null, qrCaptor.getValue().bankId());
        assertEquals(PaymentMethod.SBP_QR, link.getPaymentMethod());
        assertEquals("https://qr.nspk.ru/AS100000000111", link.getSbpQrPayload());
        assertEquals("PAYLOAD", link.getSbpQrDataType());
        assertNotNull(link.getSbpQrCreatedAt());
        assertEquals("SBP_QR", response.method());
        assertEquals("https://qr.nspk.ru/AS100000000111", response.qrPayload());
        assertEquals("sbp@example.ru", link.getPayerEmail());
        verify(paymentLinkRepository, times(3)).save(link);
    }

    @Test
    void initSbpWithBankIdRequestsBankDeeplink() {
        PaymentLinkService service = service(properties());
        Order order = order(33L, "ООО СБП Банк", BigDecimal.valueOf(321));
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken("token-bank");
        link.setAmountKopecks(32100L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setTbankPaymentId("payment-sbp-bank");
        link.setPaymentUrl("https://securepay.tinkoff.ru/pay");
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("token-bank")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(33L)).thenReturn(Optional.of(order));
        when(tbankClient.getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class))).thenReturn(new TbankGetQrResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "payment-sbp-bank",
                "bankapp://pay/payment-sbp-bank"
        ));

        PublicPaymentInitResponse response = service.initSbp(
                "token-bank",
                "SBP@EXAMPLE.RU",
                true,
                true,
                true,
                "bank-1",
                "203.0.113.8",
                "JUnit UA"
        );

        ArgumentCaptor<TbankGetQrCommand> qrCaptor = ArgumentCaptor.forClass(TbankGetQrCommand.class);
        verify(tbankClient).getQr(any(TbankPaymentProfile.class), qrCaptor.capture());
        assertEquals("payment-sbp-bank", qrCaptor.getValue().paymentId());
        assertEquals("PAYLOAD", qrCaptor.getValue().dataType());
        assertEquals("bank-1", qrCaptor.getValue().bankId());
        assertEquals("bankapp://pay/payment-sbp-bank", response.qrPayload());
        assertEquals("bankapp://pay/payment-sbp-bank", link.getSbpQrPayload());
    }

    @Test
    void initSbpQuarantinesFreshUnsafePayloadWithoutReturningIt() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(331L, "ООО Опасный СБП", BigDecimal.valueOf(321)));
        link.setToken("unsafe-sbp");
        link.setAmountKopecks(32100L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setTbankPaymentId("payment-unsafe-sbp");
        link.setPaymentUrl("https://securepay.tinkoff.ru/pay");
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("unsafe-sbp")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(331L)).thenReturn(Optional.of(link.getOrder()));
        when(tbankClient.getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class))).thenReturn(new TbankGetQrResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "payment-unsafe-sbp",
                "data:text/html,<script>alert(1)</script>"
        ));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.initSbp(
                        "unsafe-sbp",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        "bank-1",
                        "203.0.113.8",
                        "JUnit UA"
                )
        );

        assertEquals(502, exception.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNull(link.getPaymentUrl());
        assertNull(link.getSbpQrPayload());
        assertTrue(link.getLastError().startsWith("unsafe_tbank_sbp_payload:"));
        verify(paymentLinkRepository, times(3)).save(link);
    }

    @Test
    void getQrResponseAfterConcurrentPrepaymentPreservesMarker() {
        PaymentLinkService service = service(properties());
        Order order = order(307L, "ООО Предоплата во время GetQr", BigDecimal.valueOf(321));
        PaymentLink link = payableLink(order, "concurrent-prepayment-qr", 32100L);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(307L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> new TbankInitResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "NEW",
                        "payment-prepaid-qr",
                        invocation.getArgument(1, TbankInitCommand.class).orderId(),
                        32100L,
                        "https://securepay.tinkoff.ru/pay"
                ));
        when(tbankClient.getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class)))
                .thenAnswer(invocation -> {
                    link.setStatus(PaymentLinkStatus.CONFIRMED);
                    link.setLastError("prepaid_waiting_order_completion");
                    return new TbankGetQrResponse(
                            true,
                            "0",
                            null,
                            null,
                            "terminal",
                            "payment-prepaid-qr",
                            "https://qr.nspk.ru/AS100000000307"
                    );
                });

        PublicPaymentInitResponse response = service.initSbp(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                null,
                "203.0.113.8",
                "JUnit UA"
        );

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertEquals("https://qr.nspk.ru/AS100000000307", response.qrPayload());
    }

    @Test
    void getQrFailureAfterConcurrentPrepaymentPreservesMarker() {
        PaymentLinkService service = service(properties());
        Order order = order(308L, "ООО Предоплата при ошибке GetQr", BigDecimal.valueOf(321));
        PaymentLink link = payableLink(order, "concurrent-prepayment-qr-failure", 32100L);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(308L)).thenReturn(Optional.of(order));
        when(tbankClient.init(any(TbankPaymentProfile.class), any(TbankInitCommand.class)))
                .thenAnswer(invocation -> new TbankInitResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "NEW",
                        "payment-prepaid-qr-failure",
                        invocation.getArgument(1, TbankInitCommand.class).orderId(),
                        32100L,
                        "https://securepay.tinkoff.ru/pay"
                ));
        when(tbankClient.getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class)))
                .thenAnswer(invocation -> {
                    link.setStatus(PaymentLinkStatus.CONFIRMED);
                    link.setLastError("prepaid_waiting_order_completion");
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GetQr timeout");
                });

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.initSbp(
                        link.getToken(),
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        null,
                        "203.0.113.8",
                        "JUnit UA"
                )
        );

        assertEquals(502, failure.getStatusCode().value());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertNull(link.getBankInitNonce());
    }

    @Test
    void initSbpQuarantinesUnsafeCachedPayloadWithoutRefreshingIt() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(333L, "ООО Старый опасный СБП", BigDecimal.valueOf(321)));
        link.setToken("unsafe-cached-sbp");
        link.setAmountKopecks(32100L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankPaymentId("payment-unsafe-cached-sbp");
        link.setPaymentUrl("https://securepay.tinkoff.ru/pay");
        link.setSbpQrPayload("data:text/html,<script>alert(1)</script>");
        link.setExpiresAt(LocalDateTime.now().plusDays(90));
        when(paymentLinkRepository.findByTokenWithOrder("unsafe-cached-sbp"))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(333L)).thenReturn(Optional.of(link.getOrder()));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.initSbp(
                        "unsafe-cached-sbp",
                        "payer@example.ru",
                        true,
                        true,
                        true,
                        null,
                        "203.0.113.8",
                        "JUnit UA"
                )
        );

        assertEquals(502, exception.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNull(link.getPaymentUrl());
        assertNull(link.getSbpQrPayload());
        assertTrue(link.getLastError().startsWith("unsafe_cached_tbank_sbp_payload:"));
        verify(tbankClient, never()).getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class));
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void genericSbpRequestDoesNotReuseBankSpecificCachedDeeplink() {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setOrder(order(332L, "ООО Новый QR", BigDecimal.valueOf(321)));
        link.setToken("generic-after-bank");
        link.setAmountKopecks(32100L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankPaymentId("payment-generic-after-bank");
        link.setPaymentUrl("https://securepay.tinkoff.ru/pay");
        link.setSbpQrPayload("bank100000000111://qr.nspk.ru/AS100000000111");
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("generic-after-bank")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(332L)).thenReturn(Optional.of(link.getOrder()));
        when(tbankClient.getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class))).thenReturn(new TbankGetQrResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "payment-generic-after-bank",
                "https://qr.nspk.ru/AS100000000222"
        ));

        PublicPaymentInitResponse response = service.initSbp(
                "generic-after-bank",
                "payer@example.ru",
                true,
                true,
                true,
                null,
                "203.0.113.8",
                "JUnit UA"
        );

        assertEquals("https://qr.nspk.ru/AS100000000222", response.qrPayload());
        assertEquals("https://qr.nspk.ru/AS100000000222", link.getSbpQrPayload());
        verify(tbankClient).getQr(any(TbankPaymentProfile.class), any(TbankGetQrCommand.class));
    }

    @Test
    void manualCardPaymentForOrderCancelsNewBankSessionThenSettlesAndIsIdempotent() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25047L, "Мастер на дом", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5208L, order, 100_000L);

        when(orderRepository.findByIdForCounterUpdate(25047L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25047L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5208L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5208L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5208")))
                .thenReturn(tbankState("NEW", "payment-5208", "order-5208", 100_000L));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenReturn(new TbankCancelResponse(
                        true, "0", null, null, "terminal", "CANCELED",
                        "payment-5208", "order-5208", 100_000L, 100_000L, 0L
                ));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25047L,
                true,
                true,
                100_000L,
                "04.08 20:40, карта *1234, перевод за заказ",
                null,
                ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager",
                authentication);
        service.confirmPaidByManualCardTransferForOrder(
                25047L,
                true,
                true,
                100_000L,
                "повтор запроса",
                null,
                ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager",
                authentication);

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertEquals("CANCELED", link.getProviderTerminalStatus());
        assertFalse(link.isObserveReplacedBank());
        assertNull(link.getConfirmedAmountKopecks());
        assertNull(link.getManualConfirmedBy());
        assertNull(link.getManualConfirmedAt());
        assertTrue(link.getManualComment().startsWith("Оплачено переводом на карту"));
        assertTrue(link.getLastError().startsWith("manual_card_payment_completed:"));
        assertNull(link.getBankCancelNonce());
        assertNull(link.getBankCancelOriginStatus());
        ArgumentCaptor<PaymentLink> savedLinks = ArgumentCaptor.forClass(PaymentLink.class);
        verify(paymentLinkRepository, atLeastOnce()).save(savedLinks.capture());
        PaymentLink manualEvidence = savedLinks.getAllValues().stream()
                .filter(candidate -> candidate != link)
                .filter(candidate -> candidate.getPaymentMethod() == PaymentMethod.MANUAL_MOBILE_BANK)
                .filter(candidate -> candidate.getStatus() == PaymentLinkStatus.CONFIRMED)
                .findFirst()
                .orElseThrow();
        assertEquals(100_000L, manualEvidence.getConfirmedAmountKopecks());
        assertEquals("manager", manualEvidence.getManualConfirmedBy());
        assertNotNull(manualEvidence.getManualConfirmedAt());
        assertEquals(PaymentReceiptStatus.PENDING, manualEvidence.getReceiptStatus());
        // The client paid by transfer although the order had a bank link: «оплата получена» is requested for the
        // confirmed evidence row, once, and never for the closed bank link; the replay asks for nothing more.
        assertTrue(manualEvidence.isPaymentSuccessNotificationRetryEligible());
        assertNull(manualEvidence.getPaymentSuccessNotifiedAt());
        verify(paymentSuccessNotificationDeliveryService, times(1)).deliverAfterCommit(manualEvidence.getId());
        verify(paymentSuccessNotificationDeliveryService, never()).deliverAfterCommit(5208L);
        assertFalse(link.isPaymentSuccessNotificationRetryEligible());
        verify(paymentCheckService).assertActiveCheckBoundToPaymentLink(25047L, manualEvidence.getId());
        verify(paymentCheckService, never()).assertActiveCheckBoundToPaymentLink(25047L, 5208L);
        verify(tbankClient, times(1)).getState(any(TbankPaymentProfile.class), eq("payment-5208"));
        verify(tbankClient, times(1)).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verify(paymentInvoiceRetryScheduler, times(1)).closePaymentAutomationForManualSettlement(
                25047L,
                "Ручная оплата подтверждена; платежные сообщения закрыты"
        );
        verify(managerAccessService, times(12)).requireOrderAccess(25047L, authentication);
    }

    @Test
    void manualCardPaymentCreditsWhenCancelNotificationClosesLinkBeforeCredit() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25076L, "Уведомление об отмене раньше зачисления", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5276L, order, 100_000L);

        when(orderRepository.findByIdForCounterUpdate(25076L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25076L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5276L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5276L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5276")))
                .thenReturn(tbankState("FORM_SHOWED", "payment-5276", "order-5276", 100_000L));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class))).thenAnswer(invocation -> {
            // T-Bank's CANCELED notification is applied before the synchronous response returns.
            link.setStatus(PaymentLinkStatus.CANCELED);
            link.setProviderTerminalStatus("CANCELED");
            return new TbankCancelResponse(true, "0", null, null, "terminal", "CANCELED",
                    "payment-5276", "order-5276", null, 100_000L, 0L);
        });
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25076L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager", authentication);

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertEquals("CANCELED", link.getProviderTerminalStatus());
        assertTrue(link.getLastError().startsWith("manual_card_payment_completed:"));
        verify(tbankClient, times(1)).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void managerManualCardReportCancelsFormShowedAndDoesNotRequestSecondOwnerReview() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25070L, "Оплата по номеру телефона", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5270L, order, 100_000L);

        when(orderRepository.findByIdForCounterUpdate(25070L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25070L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5270L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5270L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(any(PaymentLink.class))).thenAnswer(invocation -> {
            PaymentLink saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(9270L);
            }
            return saved;
        });
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5270")))
                .thenReturn(tbankState("FORM_SHOWED", "payment-5270", "order-5270", 100_000L));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenReturn(new TbankCancelResponse(
                        true, "0", null, null, "terminal", "CANCELED",
                        "payment-5270", "order-5270", 100_000L, 100_000L, 0L
                ));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.reportPaidByManualCardTransferForOrder(
                25070L,
                "Клиент оплатил переводом по номеру телефона",
                null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager@example.ru",
                authentication);

        assertTrue(link.getManualComment().startsWith("Заявлено менеджером: оплата переводом"));
        verifyNoInteractions(manualCardPaymentReviewNotificationService);
        verify(tbankClient).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void managerManualCardReportRequiresExplicitRecipientWhenActualRecipientAccountingIsEnabled() {
        PaymentLinkService service = service(properties());
        Order order = order(25071L, "Требуется получатель", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5271L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(25071L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25071L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5271L)).thenReturn(Optional.of(link));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.reportPaidByManualCardTransferForOrder(
                        25071L, "Клиент перевёл напрямую", "manager@example.ru", authentication
                ));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(actualPaymentAttributionService, never()).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
    }

    @Test
    void preCutoverHistoricalBankRouteContextOffersOnlyLegacySettlementOption() {
        PaymentLinkService service = service(properties());
        Order order = order(25145L, "Мир тентов", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5245L, order, 100_000L);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setProviderTerminalStatus("DEADLINE_EXPIRED");
        link.setCreatedAt(LocalDateTime.of(2026, 8, 19, 12, 0));
        when(contractorPaymentRuntimeSwitch.completionAccountingActivatedAt())
                .thenReturn(Optional.of(LocalDateTime.of(2026, 8, 20, 22, 30)));
        when(orderRepository.findByIdForCounterUpdate(25145L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25145L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5245L)).thenReturn(Optional.of(link));

        ManualCardPaymentContextResponse context = service.manualCardPaymentContextForOrder(25145L, authentication);

        assertEquals(25145L, context.orderId());
        assertEquals(1, context.candidates().size());
        assertEquals("LEGACY_PRE_CUTOVER_MANUAL_CARD", context.originalRecipient().key());
        assertEquals("Историческая оплата до запуска", context.originalRecipient().displayName());
        assertNull(context.originalRecipient().recipientType());
        assertTrue(context.originalRecipient().effectText().contains("новые выплаты"));
        verifyNoInteractions(actualPaymentAttributionService);
    }

    @Test
    void preCutoverHistoricalBankRouteReportCompletesOrderWithoutLiveActualAttribution() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25146L, "Дали", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5246L, order, 100_000L);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setProviderTerminalStatus("DEADLINE_EXPIRED");
        link.setCreatedAt(LocalDateTime.of(2026, 8, 19, 12, 0));
        when(contractorPaymentRuntimeSwitch.completionAccountingActivatedAt())
                .thenReturn(Optional.of(LocalDateTime.of(2026, 8, 20, 22, 30)));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        when(orderRepository.findByIdForCounterUpdate(25146L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25146L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5246L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5246L)).thenReturn(Optional.of(link));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.reportPaidByManualCardTransferForOrder(
                25146L,
                "Оплата пришла до запуска на старые реквизиты",
                null,
                null,
                null,
                "LEGACY_PRE_CUTOVER_MANUAL_CARD",
                "manager@example.ru",
                authentication
        );

        assertTrue(link.getLastError().startsWith("manual_card_payment_completed:"));
        verify(orderTransactionService).handlePaymentStatus(order);
        verify(actualPaymentAttributionService, never()).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
        verify(actualPaymentAttributionService, never()).recordPaymentLinkFinalAttribution(any(), any(), any());
        verify(taskReceiptIntegrationService, never()).settle(any(PaymentLink.class), anyString(), anyLong(), anyString(), any(), any());
    }

    @Test
    void preCutoverExpiredManualTaskWithoutLedgerBindingUsesHistoricalRecipientAndCompletes() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(24320L, "Starway", BigDecimal.valueOf(2400));
        ManualPaymentTask task = new ManualPaymentTask();
        task.setId(14L);
        PaymentLink link = new PaymentLink();
        link.setId(5951L);
        link.setOrder(order);
        link.setAmountKopecks(240_000L);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.MANUAL_TASK);
        link.setManualPaymentTask(task);
        link.setManualRecipientName("Екатерина");
        link.setCreatedAt(LocalDateTime.of(2026, 8, 9, 20, 59));
        link.setUpdatedAt(LocalDateTime.of(2026, 8, 11, 15, 28));
        when(contractorPaymentRuntimeSwitch.completionAccountingActivatedAt())
                .thenReturn(Optional.of(LocalDateTime.of(2026, 8, 20, 21, 3)));
        when(orderRepository.findByIdForCounterUpdate(24320L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24320L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5951L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5951L)).thenReturn(Optional.of(link));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        ManualCardPaymentContextResponse context = service.manualCardPaymentContextForOrder(
                24320L, authentication);

        assertEquals("LEGACY_PRE_CUTOVER_MANUAL_CARD", context.originalRecipient().key());
        assertEquals("Екатерина", context.originalRecipient().displayName());
        assertEquals(1, context.candidates().size());

        service.reportPaidByManualCardTransferForOrder(
                24320L,
                "Старая оплата поступила по ранее выданным реквизитам",
                null,
                null,
                null,
                "LEGACY_PRE_CUTOVER_MANUAL_CARD",
                "manager@example.ru",
                authentication
        );

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals(240_000L, link.getConfirmedAmountKopecks());
        verify(orderTransactionService).handlePaymentStatus(order);
        verify(actualPaymentAttributionService, never()).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
        verify(actualPaymentAttributionService, never())
                .recordPaymentLinkFinalAttribution(any(), any(), any());
        verify(taskReceiptIntegrationService, never()).settle(
                any(PaymentLink.class), anyString(), anyLong(), anyString(), any(), any());
        verify(manualPaymentTaskService, never()).completeIfConfirmedTargetReached(any());
    }

    @Test
    void postCutoverBankRouteCannotUseHistoricalManualCardSettlementKey() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25147L, "Новая оплата", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5247L, order, 100_000L);
        link.setStatus(PaymentLinkStatus.EXPIRED);
        link.setProviderTerminalStatus("DEADLINE_EXPIRED");
        link.setCreatedAt(LocalDateTime.of(2026, 8, 21, 12, 0));
        when(contractorPaymentRuntimeSwitch.completionAccountingActivatedAt())
                .thenReturn(Optional.of(LocalDateTime.of(2026, 8, 20, 22, 30)));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        when(orderRepository.findByIdForCounterUpdate(25147L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25147L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5247L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5247L)).thenReturn(Optional.of(link));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.reportPaidByManualCardTransferForOrder(
                        25147L,
                        "Новая оплата не должна идти историческим путём",
                        null,
                        null,
                        null,
                        "LEGACY_PRE_CUTOVER_MANUAL_CARD",
                        "manager@example.ru",
                        authentication
                ));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(actualPaymentAttributionService, never()).recordPaymentLinkFinalAttribution(any(), any(), any());
    }

    @Test
    void managerManualCardReportRequiresReasonBeforeReadingPaymentData() {
        PaymentLinkService service = service(properties());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.reportPaidByManualCardTransferForOrder(25070L, "  ", "manager", authentication)
        );

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verify(orderRepository, never()).findByIdForCounterUpdate(anyLong());
        verify(paymentLinkRepository, never()).findByOrderIdForUpdate(anyLong());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
    }

    @Test
    void manualCardPaymentSelectsCurrentActiveRouteAndIgnoresProviderExpiredHistory() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25057L, "Активная и старые ссылки", BigDecimal.valueOf(1000));
        PaymentLink active = initiatedBankLink(5220L, order, 100_000L);
        active.setUpdatedAt(LocalDateTime.now());
        PaymentLink oldExpired = initiatedBankLink(5219L, order, 100_000L);
        oldExpired.setStatus(PaymentLinkStatus.EXPIRED);
        oldExpired.setProviderTerminalStatus("DEADLINE_EXPIRED");
        oldExpired.setUpdatedAt(LocalDateTime.now().minusDays(10));

        when(orderRepository.findByIdForCounterUpdate(25057L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25057L)).thenReturn(List.of(oldExpired, active));
        when(paymentLinkRepository.findByIdWithOrder(5220L)).thenReturn(Optional.of(active));
        when(paymentLinkRepository.findByIdForUpdate(5220L)).thenReturn(Optional.of(active));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5220")))
                .thenReturn(tbankState("NEW", "payment-5220", "order-5220", 100_000L));
        stubTbankCancelAccepted();
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25057L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertTrue(active.getLastError().startsWith("manual_card_payment_completed:"));
        assertEquals(PaymentLinkStatus.EXPIRED, oldExpired.getStatus());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5220"));
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), eq("payment-5219"));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void manualCardPaymentReconcilesLegacyExpiredHistoryBeforeCurrentRoute() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25059L, "Активная и локально истекшая ссылки", BigDecimal.valueOf(1000));
        PaymentLink active = initiatedBankLink(5223L, order, 100_000L);
        PaymentLink locallyExpired = initiatedBankLink(5224L, order, 100_000L);
        locallyExpired.setStatus(PaymentLinkStatus.EXPIRED);

        when(orderRepository.findByIdForCounterUpdate(25059L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25059L))
                .thenReturn(List.of(locallyExpired, active));
        when(paymentLinkRepository.findByIdWithOrder(5224L)).thenReturn(Optional.of(locallyExpired));
        when(paymentLinkRepository.findByIdWithOrder(5223L)).thenReturn(Optional.of(active));
        when(paymentLinkRepository.findByIdForUpdate(5224L)).thenReturn(Optional.of(locallyExpired));
        when(paymentLinkRepository.findByIdForUpdate(5223L)).thenReturn(Optional.of(active));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5224")))
                .thenReturn(tbankState("DEADLINE_EXPIRED", "payment-5224", "order-5224", 100_000L));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5223")))
                .thenReturn(tbankState("NEW", "payment-5223", "order-5223", 100_000L));
        stubTbankCancelAccepted();
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25059L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertEquals("DEADLINE_EXPIRED", locallyExpired.getProviderTerminalStatus());
        assertEquals(PaymentLinkStatus.CANCELED, active.getStatus());
        assertEquals("CANCELED", active.getProviderTerminalStatus());
        assertFalse(active.isObserveReplacedBank());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5224"));
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5223"));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NEW", "CONFIRMED"})
    void manualCardPaymentBlocksWhenLegacyExpiredRouteIsStillActiveOrPaid(String providerStatus) throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25061L, "Неоднозначная старая ссылка", BigDecimal.valueOf(1000));
        PaymentLink current = initiatedBankLink(5226L, order, 100_000L);
        PaymentLink legacy = initiatedBankLink(5227L, order, 100_000L);
        legacy.setStatus(PaymentLinkStatus.EXPIRED);

        when(orderRepository.findByIdForCounterUpdate(25061L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25061L)).thenReturn(List.of(legacy, current));
        when(paymentLinkRepository.findByIdWithOrder(5227L)).thenReturn(Optional.of(legacy));
        when(paymentLinkRepository.findByIdForUpdate(5227L)).thenReturn(Optional.of(legacy));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5227")))
                .thenReturn(tbankState(providerStatus, "payment-5227", "order-5227", 100_000L));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25061L, true, true, 100_000L, "выписка проверена", null, "owner", authentication
                )
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        if ("CONFIRMED".equals(providerStatus)) {
            assertEquals(PaymentLinkStatus.AMOUNT_MISMATCH, legacy.getStatus());
        } else {
            assertEquals(PaymentLinkStatus.EXPIRED, legacy.getStatus());
        }
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), eq("payment-5226"));
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void manualCardPaymentBlocksWhenLegacyStatusLookupFails() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25062L, "Старая ссылка недоступна", BigDecimal.valueOf(1000));
        PaymentLink current = initiatedBankLink(5228L, order, 100_000L);
        PaymentLink legacy = initiatedBankLink(5229L, order, 100_000L);
        legacy.setStatus(PaymentLinkStatus.EXPIRED);

        when(orderRepository.findByIdForCounterUpdate(25062L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25062L)).thenReturn(List.of(legacy, current));
        when(paymentLinkRepository.findByIdWithOrder(5229L)).thenReturn(Optional.of(legacy));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5229")))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "provider unavailable"));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25062L, true, true, 100_000L, "выписка проверена", null, "owner", authentication
                )
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
        verify(paymentLinkRepository, never()).findByIdForUpdate(5229L);
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), eq("payment-5228"));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void manualCardPaymentReconcilesMultipleLegacyTerminalRoutesBeforeCurrentRoute() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25063L, "Несколько старых ссылок", BigDecimal.valueOf(1000));
        PaymentLink current = initiatedBankLink(5230L, order, 100_000L);
        PaymentLink firstLegacy = initiatedBankLink(5231L, order, 100_000L);
        firstLegacy.setStatus(PaymentLinkStatus.EXPIRED);
        PaymentLink secondLegacy = initiatedBankLink(5232L, order, 100_000L);
        secondLegacy.setStatus(PaymentLinkStatus.CANCELED);

        when(orderRepository.findByIdForCounterUpdate(25063L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25063L))
                .thenReturn(List.of(firstLegacy, secondLegacy, current));
        when(paymentLinkRepository.findByIdWithOrder(5231L)).thenReturn(Optional.of(firstLegacy));
        when(paymentLinkRepository.findByIdWithOrder(5232L)).thenReturn(Optional.of(secondLegacy));
        when(paymentLinkRepository.findByIdWithOrder(5230L)).thenReturn(Optional.of(current));
        when(paymentLinkRepository.findByIdForUpdate(5231L)).thenReturn(Optional.of(firstLegacy));
        when(paymentLinkRepository.findByIdForUpdate(5232L)).thenReturn(Optional.of(secondLegacy));
        when(paymentLinkRepository.findByIdForUpdate(5230L)).thenReturn(Optional.of(current));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5231")))
                .thenReturn(tbankState("DEADLINE_EXPIRED", "payment-5231", "order-5231", 100_000L));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5232")))
                .thenReturn(tbankState("REJECTED", "payment-5232", "order-5232", 100_000L));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5230")))
                .thenReturn(tbankState("NEW", "payment-5230", "order-5230", 100_000L));
        stubTbankCancelAccepted();
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25063L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertEquals("DEADLINE_EXPIRED", firstLegacy.getProviderTerminalStatus());
        assertEquals(PaymentLinkStatus.REJECTED, secondLegacy.getStatus());
        assertEquals("REJECTED", secondLegacy.getProviderTerminalStatus());
        assertEquals("CANCELED", current.getProviderTerminalStatus());
        assertFalse(current.isObserveReplacedBank());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5231"));
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5232"));
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5230"));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void manualCardPaymentRecoversExpiredManualRouteAndIgnoresUnissuedBankFailure() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25060L, "Обычный ручной маршрут", BigDecimal.valueOf(1000));
        PaymentLink manual = new PaymentLink();
        manual.setId(5225L);
        manual.setOrder(order);
        manual.setStatus(PaymentLinkStatus.EXPIRED);
        manual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        manual.setAmountKopecks(100_000L);
        manual.setManualComment("Проверен перевод на карту; ожидается закрытие T-Bank: тестовый комментарий");
        manual.setLastError("manual_card_payment_pending: test");

        PaymentLink unissuedFailure = new PaymentLink();
        unissuedFailure.setId(5226L);
        unissuedFailure.setOrder(order);
        unissuedFailure.setStatus(PaymentLinkStatus.FAILED);
        unissuedFailure.setPaymentMethod(PaymentMethod.BANK_FORM);
        unissuedFailure.setAmountKopecks(100_000L);
        unissuedFailure.setLastError("contractor_live_routing_missing_allocation:configured_but_blocked");

        PaymentLink staleManual = new PaymentLink();
        staleManual.setId(5227L);
        staleManual.setOrder(order);
        staleManual.setStatus(PaymentLinkStatus.EXPIRED);
        staleManual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        staleManual.setAmountKopecks(120_000L);
        staleManual.setUpdatedAt(LocalDateTime.now());

        when(orderRepository.findByIdForCounterUpdate(25060L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25060L))
                .thenReturn(List.of(unissuedFailure, staleManual, manual));
        when(paymentLinkRepository.findByIdWithOrder(5225L)).thenReturn(Optional.of(manual));
        when(paymentLinkRepository.findByIdForUpdate(5225L)).thenReturn(Optional.of(manual));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25060L, true, true, 100_000L, "выписка проверена", null, "owner", authentication
        );

        assertEquals(PaymentLinkStatus.CONFIRMED, manual.getStatus());
        assertEquals(PaymentLinkStatus.FAILED, unissuedFailure.getStatus());
        assertEquals(PaymentLinkStatus.EXPIRED, staleManual.getStatus());
        assertEquals(100_000L, manual.getConfirmedAmountKopecks());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @ParameterizedTest
    @CsvSource({
            "EXPIRED, INITIATED",
            "EXPIRED, CONFIRMED",
            "WAITING_MANUAL_PAYMENT, INITIATED",
            "WAITING_MANUAL_PAYMENT, CONFIRMED",
            "MANUAL_REPORTED, INITIATED",
            "MANUAL_REPORTED, CONFIRMED"
    })
    void manualCardLinkConfirmationRejectsCompetingBankRouteBeforeAccounting(
            PaymentLinkStatus manualStatus, PaymentLinkStatus bankStatus) throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25074L, "Прямая сверка старых реквизитов", BigDecimal.valueOf(1000));
        PaymentLink manual = payableLink(order, "direct-manual-conflict", 100_000L);
        manual.setId(5275L);
        manual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        manual.setStatus(manualStatus);
        PaymentLink bank = initiatedBankLink(5276L, order, 100_000L);
        bank.setStatus(bankStatus);
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId())).thenReturn(List.of(manual, bank));
        when(paymentLinkRepository.findByIdWithOrder(manual.getId())).thenReturn(Optional.of(manual));
        when(paymentLinkRepository.findByIdForUpdate(manual.getId())).thenReturn(Optional.of(manual));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                service.confirmPaidByManualCardTransfer(manual.getId(), true, true, 100_000L,
                        "Выписка проверена", null, ContractorRecipientType.OWNER, null, "OWNER",
                        "owner", authentication));

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertTrue(conflict.getReason().contains("другой активный или подтвержденный способ оплаты"));
        assertEquals(manualStatus, manual.getStatus());
        assertEquals(bankStatus, bank.getStatus());
        assertNull(manual.getConfirmedAmountKopecks());
        assertNull(manual.getManualActualRecipientFrozenAt());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(actualPaymentAttributionService, never()).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString());
        verify(actualPaymentAttributionService, never()).recordPaymentLinkFinalAttribution(any(), any(), any());
        verifyNoInteractions(tbankClient, tochkaClient, taskReceiptIntegrationService);
    }

    @Test
    void manualCardLinkConfirmationRechecksRouteCreatedAfterPreflight() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25075L, "Новый маршрут до зачисления", BigDecimal.valueOf(1000));
        PaymentLink manual = payableLink(order, "direct-manual-late-conflict", 100_000L);
        manual.setId(5277L);
        manual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        manual.setStatus(PaymentLinkStatus.EXPIRED);
        PaymentLink bank = initiatedBankLink(5278L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId()))
                .thenReturn(List.of(manual), List.of(manual, bank));
        when(paymentLinkRepository.findByIdWithOrder(manual.getId())).thenReturn(Optional.of(manual));
        when(paymentLinkRepository.findByIdForUpdate(manual.getId())).thenReturn(Optional.of(manual));

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                service.confirmPaidByManualCardTransfer(manual.getId(), true, true, 100_000L,
                        "Выписка проверена", null, "owner", authentication));

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertTrue(conflict.getReason().contains("другой активный или подтвержденный способ оплаты"));
        verify(paymentLinkRepository, times(2)).findByOrderIdForUpdate(order.getId());
        assertEquals(PaymentLinkStatus.EXPIRED, manual.getStatus());
        assertNull(manual.getPaidAt());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(actualPaymentAttributionService, never()).recordPaymentLinkFinalAttribution(any(), any(), any());
        verifyNoInteractions(tbankClient, tochkaClient, taskReceiptIntegrationService);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentLinkStatus.class, names = {"EXPIRED", "WAITING_MANUAL_PAYMENT", "MANUAL_REPORTED"})
    void manualCardLinkConfirmationSettlesOnceAndReplaysOriginalReceipt(PaymentLinkStatus initialStatus) throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25076L, "Ручная оплата и повтор подтверждения", BigDecimal.valueOf(1000));
        PaymentLink manual = payableLink(order, "direct-manual-replay", 100_000L);
        manual.setId(5279L);
        manual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        manual.setStatus(initialStatus);
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId())).thenReturn(List.of(manual));
        when(paymentLinkRepository.findByIdWithOrder(manual.getId())).thenReturn(Optional.of(manual));
        when(paymentLinkRepository.findByIdForUpdate(manual.getId())).thenReturn(Optional.of(manual));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        doAnswer(invocation -> {
            manual.setManualActualRecipientFrozenAt(LocalDateTime.now());
            manual.setManualActualRecipientType(ContractorRecipientType.OWNER);
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                order, manual, "OWNER", ContractorRecipientType.OWNER, null, "Выписка проверена", "", "owner");
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);
        when(orderPaymentIntegrityService.hasSettledPaymentEvidence(order)).thenReturn(false, true);

        service.confirmPaidByManualCardTransfer(manual.getId(), true, true, 100_000L,
                "Выписка проверена", null, ContractorRecipientType.OWNER, null, "OWNER", "owner", authentication);

        assertEquals(PaymentLinkStatus.CONFIRMED, manual.getStatus());
        assertEquals(100_000L, manual.getConfirmedAmountKopecks());
        assertNotNull(manual.getPaidAt());
        InOrder accounting = inOrder(orderRepository, paymentLinkRepository, actualPaymentAttributionService,
                orderTransactionService);
        accounting.verify(orderRepository, atLeastOnce()).findByIdForCounterUpdate(order.getId());
        accounting.verify(paymentLinkRepository, atLeastOnce()).findByOrderIdForUpdate(order.getId());
        accounting.verify(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                order, manual, "OWNER", ContractorRecipientType.OWNER, null, "Выписка проверена", "", "owner");
        accounting.verify(orderTransactionService).handlePaymentStatus(order);

        // An already credited receipt remains an idempotent replay even if the
        // current route set or the order's paid marker has changed since then.
        PaymentLink laterBank = initiatedBankLink(5280L, order, 100_000L);
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId())).thenReturn(List.of(manual, laterBank));
        service.confirmPaidByManualCardTransfer(manual.getId(), true, true, 100_000L,
                "Выписка проверена", null, ContractorRecipientType.OWNER, null, "OWNER", "owner", authentication);

        verify(actualPaymentAttributionService).requireCompletedPaymentReplay(
                manual, 100_000L, "OWNER", ContractorRecipientType.OWNER, null, "Выписка проверена", "");
        verify(orderPaymentIntegrityService, times(1)).hasSettledPaymentEvidence(order);
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verify(actualPaymentAttributionService, times(1)).recordPaymentLinkFinalAttribution(order, manual, manual);
        verify(actualPaymentAttributionService, times(1)).freezePaymentLinkRecipientIntent(
                order, manual, "OWNER", ContractorRecipientType.OWNER, null, "Выписка проверена", "", "owner");
        verifyNoInteractions(tbankClient, tochkaClient, taskReceiptIntegrationService);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void managerCannotCreditBankOwnerWithKeyOrType(boolean explicitType) throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25270L, "Старые реквизиты владельца", BigDecimal.valueOf(1000));
        order.getManager().setAuditTelegramGroupChatId(-10025270L);
        order.getCompany().setManager(order.getManager());
        PaymentLink link = initiatedBankLink(5370L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(25270L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25270L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5370L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5370L)).thenReturn(Optional.of(link));
        stubManualCardRecipients(order, link, new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.OWNER, null, null, "Владелец", 100_000L, 0L, true));
        var error = assertThrows(ResponseStatusException.class, () -> service.submitManagerManualCardPaymentForOrder(
                25270L,
                "Проверить перевод на старый Альфа-Банк владельца",
                null,
                explicitType ? ContractorRecipientType.OWNER : null,
                null,
                "OWNER",
                "manager@example.ru",
                authentication
        ));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verifyNoInteractions(reviewSettlement, manualCardPaymentReviewNotificationService);

    }

    @Test
    void pendingOwnerRequestCanResendAfterSilentTelegramFailureWithoutErasingCallbackAttempts() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25278L, "Повтор запроса владельцу", BigDecimal.valueOf(1000));
        order.getManager().setAuditTelegramGroupChatId(-10025278L);
        order.getCompany().setManager(order.getManager());
        PaymentLink link = initiatedBankLink(5378L, order, 100_000L);
        java.util.concurrent.atomic.AtomicReference<OwnerManualCardPaymentApproval> approvalRef =
                new java.util.concurrent.atomic.AtomicReference<>(legacyOwnerApproval(95L, order, link, "Сверить поступление", "OWNER"));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId())).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        doAnswer(invocation -> {
            PaymentLink frozen = invocation.getArgument(1);
            if (frozen.getManualActualRecipientFrozenAt() == null) {
                frozen.setManualActualRecipientType(ContractorRecipientType.OWNER);
                frozen.setManualActualCashDestinationKind(ContractorCashDestinationKind.OWNER);
                frozen.setManualActualReason(invocation.getArgument(5));
                frozen.setManualActualActor(invocation.getArgument(7));
                frozen.setManualActualRecipientFrozenAt(LocalDateTime.now());
            }
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString());
        when(ownerManualCardPaymentApprovalRepository.findByPaymentLinkIdForUpdate(link.getId()))
                .thenAnswer(invocation -> Optional.ofNullable(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any(OwnerManualCardPaymentApproval.class)))
                .thenAnswer(invocation -> {
                    OwnerManualCardPaymentApproval approval = invocation.getArgument(0);
                    if (approval.getId() == null) {
                        approval.setId(95L);
                    }
                    approvalRef.set(approval);
                    return approval;
                });
        when(ownerManualCardPaymentApprovalRepository.findBindingById(95L))
                .thenAnswer(invocation -> approvalBinding(approvalRef.get()));

        // The notifier may swallow a Telegram delivery error after commit. The
        // second identical manager action must issue a new, usable button.
        service.submitManagerManualCardPaymentForOrder(order.getId(), "Сверить поступление", null,
                ContractorRecipientType.OWNER, null, "OWNER", "manager@example.ru", authentication);
        service.submitManagerManualCardPaymentForOrder(order.getId(), "Сверить поступление", null,
                ContractorRecipientType.OWNER, null, "OWNER", "manager@example.ru", authentication);

        ArgumentCaptor<ManualCardPaymentReviewNotificationService.OwnerApprovalRequest> notifications =
                ArgumentCaptor.forClass(ManualCardPaymentReviewNotificationService.OwnerApprovalRequest.class);
        verify(manualCardPaymentReviewNotificationService, times(2))
                .notifyOwnerApprovalAfterCommit(notifications.capture());
        String firstToken = notifications.getAllValues().get(0).callbackToken();
        String secondToken = notifications.getAllValues().get(1).callbackToken();
        assertNotEquals(firstToken, secondToken);
        assertEquals("ссылка на чат не указана", notifications.getAllValues().get(1).clientChat());
        assertEquals(0, approvalRef.get().getAttemptCount());
        assertNull(approvalRef.get().getLastAttemptAt());
        assertEquals(95L, approvalRef.get().getId());
        assertEquals("OWNER", approvalRef.get().getRecipientKey());
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);

        User owner = new User();
        owner.setId(8L);
        owner.setUsername("owner@example.ru");
        owner.setActive(true);
        Role ownerRole = new Role();
        ownerRole.setName("ROLE_OWNER");
        owner.setRoles(List.of(ownerRole));
        when(authentication.getName()).thenReturn("owner@example.ru");
        ResponseStatusException oldButton = assertThrows(ResponseStatusException.class,
                () -> service.approveOwnerManualCardPayment(
                        95L, firstToken, -10025278L, owner, authentication));
        assertEquals(HttpStatus.FORBIDDEN, oldButton.getStatusCode());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));

        approvalRef.get().setAttemptCount(1);
        approvalRef.get().setLastAttemptAt(LocalDateTime.now());
        service.submitManagerManualCardPaymentForOrder(order.getId(), "Сверить поступление", null,
                ContractorRecipientType.OWNER, null, "OWNER", "manager@example.ru", authentication);
        verify(manualCardPaymentReviewNotificationService, times(2))
                .notifyOwnerApprovalAfterCommit(any());
        assertEquals(1, approvalRef.get().getAttemptCount());
        assertEquals(OwnerManualCardPaymentApprovalStatus.PENDING, approvalRef.get().getStatus());
    }

    @Test
    void managerCannotDisguiseOwnerKeyAsSpecialist() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25275L, "Реквизиты владельца", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5375L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(25275L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25275L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5375L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5375L)).thenReturn(Optional.of(link));
        stubManualCardRecipients(order, link, new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.OWNER, null, null, "Владелец", 100_000L, 0L, true));

        ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> service.submitManagerManualCardPaymentForOrder(
                        25275L, "Перевод получен", null,
                        ContractorRecipientType.SPECIALIST, 25L, "OWNER",
                        "manager@example.ru", authentication));

        assertEquals(HttpStatus.BAD_REQUEST, rejected.getStatusCode());
        verifyNoInteractions(ownerManualCardPaymentApprovalRepository,
                manualCardPaymentReviewNotificationService, tbankClient);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void ownerTargetedManualTaskWaitsForApprovalAndSettlesFrozenTaskOnce() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25276L, "Платёжное задание Марии", BigDecimal.valueOf(1000));
        order.getCompany().setUrlChat(" https://T.me/+clientGroup ");
        order.getManager().setAuditTelegramGroupChatId(-10025276L);
        order.getCompany().setManager(order.getManager());
        ManualPaymentTask task = new ManualPaymentTask();
        task.setId(64L);
        task.setGeneration(3L);
        PaymentLink link = contractorManualLink(
                5376L, order, 100_000L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, 804L);
        link.setManualSource(ManualPaymentSource.MANUAL_TASK);
        link.setManualPaymentTask(task);
        link.setManualTaskGeneration(3L);
        link.setManualTaskSourceGeneration("task-source-5376");
        var taskOwner = new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.OWNER, null, null, "Мария", 100_000L, 0L, true,
                "TASK:64:3", ContractorCashDestinationKind.MANUAL_PAYMENT_TASK,
                64L, 3L, com.hunt.otziv.payments.model.ManualPaymentTaskAccountingTargetKind.OWNER,
                "Мария", "Владелец", "Сумма будет зачтена в платёжное задание", "Мария");
        stubManualCardRecipients(order, link, taskOwner);
        when(orderRepository.findByIdForCounterUpdate(25276L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25276L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5376L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5376L)).thenReturn(Optional.of(link));
        doAnswer(invocation -> {
            PaymentLink frozen = invocation.getArgument(1);
            if (frozen.getManualActualRecipientFrozenAt() == null) {
                frozen.setManualActualRecipientType(ContractorRecipientType.OWNER);
                frozen.setManualActualRecipientProfileId(null);
                frozen.setManualActualCashDestinationKind(ContractorCashDestinationKind.MANUAL_PAYMENT_TASK);
                frozen.setManualActualTaskId(64L);
                frozen.setManualActualTaskGeneration(3L);
                frozen.setManualActualTaskTargetKind(
                        com.hunt.otziv.payments.model.ManualPaymentTaskAccountingTargetKind.OWNER);
                frozen.setManualActualReason(invocation.getArgument(5));
                frozen.setManualActualReceiptUrl(invocation.getArgument(6));
                frozen.setManualActualActor(invocation.getArgument(7));
                frozen.setManualActualRecipientFrozenAt(LocalDateTime.now());
            }
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString());
        java.util.concurrent.atomic.AtomicReference<OwnerManualCardPaymentApproval> approvalRef =
                new java.util.concurrent.atomic.AtomicReference<>(legacyOwnerApproval(96L, order, link, "Проверить перевод Марии", "TASK:64:3"));
        when(ownerManualCardPaymentApprovalRepository.findByPaymentLinkIdForUpdate(5376L))
                .thenAnswer(invocation -> Optional.of(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any(OwnerManualCardPaymentApproval.class)))
                .thenAnswer(invocation -> {
                    OwnerManualCardPaymentApproval approval = invocation.getArgument(0);
                    approval.setId(96L);
                    approvalRef.set(approval);
                    return approval;
                });
        when(ownerManualCardPaymentApprovalRepository.findByIdForUpdate(96L))
                .thenAnswer(invocation -> Optional.ofNullable(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.findBindingById(96L))
                .thenAnswer(invocation -> approvalBinding(approvalRef.get()));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        var pending = service.submitManagerManualCardPaymentForOrder(
                25276L, "Проверить перевод Марии", null,
                null, null, "TASK:64:3", "manager@example.ru", authentication);

        assertEquals("OWNER_APPROVAL_PENDING", pending.status());
        assertEquals("TASK:64:3", approvalRef.get().getRecipientKey());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(taskReceiptIntegrationService, never()).settle(
                any(PaymentLink.class), anyString(), anyLong(), anyString(), any(), any());

        ArgumentCaptor<ManualCardPaymentReviewNotificationService.OwnerApprovalRequest> request =
                ArgumentCaptor.forClass(ManualCardPaymentReviewNotificationService.OwnerApprovalRequest.class);
        verify(manualCardPaymentReviewNotificationService).notifyOwnerApprovalAfterCommit(request.capture());
        // The owner is told which messenger the client's group is in, from the link the delivery uses.
        assertEquals("Telegram", request.getValue().clientChat());
        User owner = new User();
        owner.setId(7L);
        owner.setUsername("owner@example.ru");
        owner.setActive(true);
        Role ownerRole = new Role();
        ownerRole.setName("ROLE_OWNER");
        owner.setRoles(List.of(ownerRole));
        when(authentication.getName()).thenReturn("owner@example.ru");

        link.setManualActualTaskGeneration(4L);
        ResponseStatusException stale = assertThrows(ResponseStatusException.class,
                () -> service.approveOwnerManualCardPayment(
                        96L, request.getValue().callbackToken(), -10025276L, owner, authentication));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        link.setManualActualTaskGeneration(3L);

        var confirmed = service.approveOwnerManualCardPayment(
                96L, request.getValue().callbackToken(), -10025276L, owner, authentication);
        var replay = service.approveOwnerManualCardPayment(
                96L, request.getValue().callbackToken(), -10025276L, owner, authentication);

        assertFalse(confirmed.alreadyCompleted());
        assertTrue(replay.alreadyCompleted());
        assertEquals(OwnerManualCardPaymentApprovalStatus.CONFIRMED, approvalRef.get().getStatus());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        verify(taskReceiptIntegrationService, times(1)).settle(
                eq(link), eq("TASK:64:3"), eq(100_000L),
                eq("TASK:SETTLE:PAYMENT_LINK:5376"), eq("manager@example.ru"),
                eq("Проверить перевод Марии"));
        verify(actualPaymentAttributionService, times(1))
                .recordPaymentLinkFinalAttribution(order, link, link);
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verifyNoInteractions(tbankClient);
    }

    @Test
    void ownerConfirmedMonthlyLimitTransferWithOpenRecoveryRemainsPrepaymentUntilRelease() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25_665L, "Гразвел Проект", BigDecimal.valueOf(2_500));
        order.setAmount(10);
        order.setCounter(10);
        order.getManager().setAuditTelegramGroupChatId(-10025665L);
        order.getCompany().setManager(order.getManager());
        PaymentLink link = contractorManualLink(
                8_405L, order, 250_000L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, 2_168L);
        link.setManualSource(ManualPaymentSource.PROFILE_MONTHLY_LIMIT);
        var owner = new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.OWNER, null, null, "Мария", 250_000L, 0L, true,
                "OWNER", ContractorCashDestinationKind.OWNER,
                null, null, null, "Мария", "Владелец",
                "Поступление подтверждает владелец", "Мария");
        stubManualCardRecipients(order, link, owner);
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        when(reviewRecoveryGateService.hasActiveRecoveryTasks(order.getId())).thenReturn(true);
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId())).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        doAnswer(invocation -> {
            PaymentLink frozen = invocation.getArgument(1);
            frozen.setManualActualRecipientType(ContractorRecipientType.OWNER);
            frozen.setManualActualCashDestinationKind(ContractorCashDestinationKind.OWNER);
            frozen.setManualActualReason(invocation.getArgument(5));
            frozen.setManualActualActor(invocation.getArgument(7));
            frozen.setManualActualRecipientFrozenAt(LocalDateTime.now());
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString());
        java.util.concurrent.atomic.AtomicReference<OwnerManualCardPaymentApproval> approvalRef =
                new java.util.concurrent.atomic.AtomicReference<>(legacyOwnerApproval(9665L, order, link, "Перевод получен владельцем", "OWNER"));
        when(ownerManualCardPaymentApprovalRepository.findByPaymentLinkIdForUpdate(link.getId()))
                .thenAnswer(invocation -> Optional.of(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any(OwnerManualCardPaymentApproval.class)))
                .thenAnswer(invocation -> {
                    OwnerManualCardPaymentApproval approval = invocation.getArgument(0);
                    approval.setId(9_665L);
                    approvalRef.set(approval);
                    return approval;
                });
        when(ownerManualCardPaymentApprovalRepository.findByIdForUpdate(9_665L))
                .thenAnswer(invocation -> Optional.ofNullable(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.findBindingById(9_665L))
                .thenAnswer(invocation -> approvalBinding(approvalRef.get()));
        when(paymentLinkRepository.findFirstByOrder_IdAndStatusAndLastErrorStartingWithOrderByPaidAtDesc(
                order.getId(), PaymentLinkStatus.CONFIRMED, "prepaid_waiting_order_completion"))
                .thenReturn(Optional.of(link), Optional.empty());
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        var pending = service.submitManagerManualCardPaymentForOrder(
                order.getId(), "Перевод получен владельцем", null,
                ContractorRecipientType.OWNER, null, "OWNER", "manager@example.ru", authentication);

        assertEquals("OWNER_APPROVAL_PENDING", pending.status());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        ArgumentCaptor<ManualCardPaymentReviewNotificationService.OwnerApprovalRequest> request =
                ArgumentCaptor.forClass(ManualCardPaymentReviewNotificationService.OwnerApprovalRequest.class);
        verify(manualCardPaymentReviewNotificationService).notifyOwnerApprovalAfterCommit(request.capture());
        User approver = new User();
        approver.setId(7L);
        approver.setUsername("owner@example.ru");
        approver.setActive(true);
        Role ownerRole = new Role();
        ownerRole.setName("ROLE_OWNER");
        approver.setRoles(List.of(ownerRole));
        when(authentication.getName()).thenReturn("owner@example.ru");

        var confirmed = service.approveOwnerManualCardPayment(
                9_665L, request.getValue().callbackToken(), -10025665L, approver, authentication);

        assertFalse(confirmed.alreadyCompleted());
        assertEquals(OwnerManualCardPaymentApprovalStatus.CONFIRMED, approvalRef.get().getStatus());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals(250_000L, link.getConfirmedAmountKopecks());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentCheckService, never()).assertActiveCheckBoundToPaymentLink(anyLong(), anyLong());

        when(reviewRecoveryGateService.hasActiveRecoveryTasks(order.getId())).thenReturn(false);
        assertTrue(service.applyConfirmedPrepaymentIfReady(order.getId()));
        assertFalse(service.applyConfirmedPrepaymentIfReady(order.getId()));
        assertNull(link.getLastError());
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verify(paymentCheckService, times(1))
                .assertActiveCheckBoundToPaymentLink(order.getId(), link.getId());
        verify(actualPaymentAttributionService, times(1))
                .recordPaymentLinkFinalAttribution(order, link, link);
        verifyNoInteractions(tbankClient);
    }

    @Test
    void paperInvoiceOwnerCandidateUsesOwnerKeyDespitePaperRouteRevision() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25277L, "Бумажный счёт владельца", BigDecimal.valueOf(1000));
        PaymentLink link = contractorManualLink(
                5377L, order, 100_000L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, null);
        link.setPaymentMethod(PaymentMethod.OWNER_PAPER_INVOICE);
        when(orderRepository.findByIdForCounterUpdate(25277L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25277L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5377L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5377L)).thenReturn(Optional.of(link));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any())).thenAnswer(call -> {
            OwnerManualCardPaymentApproval approval = call.getArgument(0);
            approval.setId(42L);
            return approval;
        });

        ManualCardPaymentContextResponse context = service.manualCardPaymentContextForOrder(
                25277L, authentication);
        assertEquals("OWNER_PAPER_INVOICE:5377", context.routeRevision());
        assertEquals("OWNER", context.candidates().getFirst().key());
        var pending = service.submitManagerManualCardPaymentForOrder(
                25277L, "Поступило по бумажному счёту", null,
                ContractorRecipientType.OWNER, null, context.candidates().getFirst().key(),
                "manager@example.ru", authentication);

        assertEquals("OWNER_APPROVAL_PENDING", pending.status());
        verify(ownerManualCardPaymentApprovalRepository).saveAndFlush(any());
        verify(reviewSettlement, never()).creditNow(anyLong());
        verify(orderTransactionService, never()).handlePaymentStatus(any());

    }

    @Test
    void managerRoleCannotApproveOwnerPaymentDirectly() {
        PaymentLinkService service = service(properties());
        User manager = new User();
        manager.setId(17L);
        manager.setUsername("manager@example.ru");
        manager.setActive(true);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        manager.setRoles(List.of(managerRole));
        when(authentication.getName()).thenReturn("manager@example.ru");

        ResponseStatusException denied = assertThrows(
                ResponseStatusException.class,
                () -> service.approveOwnerManualCardPayment(
                        91L, "token", -10025270L, manager, authentication)
        );

        assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
        verifyNoInteractions(
                ownerManualCardPaymentApprovalRepository,
                managerAccessService,
                contractorPaymentTargetAccessPolicy,
                tbankClient
        );
    }

    @Test
    void ownerTelegramApprovalRechecksAndCompletesOnlyOnce() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25271L, "Подтверждение владельца", BigDecimal.valueOf(1000));
        order.getManager().setAuditTelegramGroupChatId(-10025271L);
        order.getCompany().setManager(order.getManager());
        PaymentLink link = initiatedBankLink(5371L, order, 100_000L);
        java.util.concurrent.atomic.AtomicReference<OwnerManualCardPaymentApproval> approvalRef =
                new java.util.concurrent.atomic.AtomicReference<>(legacyOwnerApproval(92L, order, link, "Поступило владельцу", "OWNER"));
        when(orderRepository.findByIdForCounterUpdate(25271L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25271L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5371L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5371L)).thenReturn(Optional.of(link));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        doAnswer(invocation -> {
            PaymentLink frozen = invocation.getArgument(1);
            if (frozen.getManualActualRecipientFrozenAt() == null) {
                frozen.setManualActualRecipientType(ContractorRecipientType.OWNER);
                frozen.setManualActualRecipientProfileId(null);
                frozen.setManualActualCashDestinationKind(ContractorCashDestinationKind.OWNER);
                frozen.setManualActualReason(invocation.getArgument(5));
                frozen.setManualActualReceiptUrl(invocation.getArgument(6));
                frozen.setManualActualActor(invocation.getArgument(7));
                frozen.setManualActualRecipientFrozenAt(LocalDateTime.now());
            }
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
        when(ownerManualCardPaymentApprovalRepository.findByPaymentLinkIdForUpdate(5371L))
                .thenAnswer(invocation -> Optional.of(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any(OwnerManualCardPaymentApproval.class)))
                .thenAnswer(invocation -> {
                    OwnerManualCardPaymentApproval approval = invocation.getArgument(0);
                    approval.setId(92L);
                    approvalRef.set(approval);
                    return approval;
                });
        when(ownerManualCardPaymentApprovalRepository.findByIdForUpdate(92L))
                .thenAnswer(invocation -> Optional.ofNullable(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.findBindingById(92L))
                .thenAnswer(invocation -> approvalBinding(approvalRef.get()));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.submitManagerManualCardPaymentForOrder(
                25271L, "Поступило владельцу", null,
                ContractorRecipientType.OWNER, null, "OWNER",
                "manager@example.ru", authentication
        );
        ArgumentCaptor<ManualCardPaymentReviewNotificationService.OwnerApprovalRequest> request =
                ArgumentCaptor.forClass(ManualCardPaymentReviewNotificationService.OwnerApprovalRequest.class);
        verify(manualCardPaymentReviewNotificationService).notifyOwnerApprovalAfterCommit(request.capture());
        User owner = new User();
        owner.setId(7L);
        owner.setUsername("owner@example.ru");
        owner.setActive(true);
        Role ownerRole = new Role();
        ownerRole.setName("ROLE_OWNER");
        owner.setRoles(List.of(ownerRole));
        when(authentication.getName()).thenReturn("owner@example.ru");
        lenient().doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Скрытая contractor-ссылка"))
                .when(contractorPaymentTargetAccessPolicy).requireCanManagePaymentLink(5371L);
        clearInvocations(managerAccessService, tbankClient, contractorPaymentTargetAccessPolicy);
        ResponseStatusException accessDenied =
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден");
        java.util.concurrent.atomic.AtomicInteger accessChecks = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean accessGranted = new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(invocation -> {
            if (accessChecks.getAndIncrement() == 0) {
                throw accessDenied;
            }
            accessGranted.set(true);
            return null;
        }).when(managerAccessService).requireOrderAccess(25271L, authentication);
        stubTbankCancelAccepted();
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5371")))
                .thenAnswer(invocation -> {
                    assertTrue(accessGranted.get());
                    return tbankState("NEW", "payment-5371", "order-5371", 100_000L);
                });

        ResponseStatusException invalidToken = assertThrows(
                ResponseStatusException.class,
                () -> service.approveOwnerManualCardPayment(
                        92L, "invalid-token", -10025271L, owner, authentication)
        );
        assertEquals(HttpStatus.FORBIDDEN, invalidToken.getStatusCode());

        ResponseStatusException wrongGroup = assertThrows(
                ResponseStatusException.class,
                () -> service.approveOwnerManualCardPayment(
                        92L, request.getValue().callbackToken(), -10099999L, owner, authentication)
        );
        assertEquals(HttpStatus.FORBIDDEN, wrongGroup.getStatusCode());

        ResponseStatusException denied = assertThrows(
                ResponseStatusException.class,
                () -> service.approveOwnerManualCardPayment(
                        92L, request.getValue().callbackToken(), -10025271L, owner, authentication)
        );
        assertSame(accessDenied, denied);
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(contractorPaymentTargetAccessPolicy, never()).requireCanManagePaymentLink(5371L);

        var first = service.approveOwnerManualCardPayment(
                92L, request.getValue().callbackToken(), -10025271L, owner, authentication);
        var replay = service.approveOwnerManualCardPayment(
                92L, request.getValue().callbackToken(), -10025271L, owner, authentication);

        assertFalse(first.alreadyCompleted());
        assertTrue(replay.alreadyCompleted());
        assertEquals(OwnerManualCardPaymentApprovalStatus.CONFIRMED, approvalRef.get().getStatus());
        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        verify(tbankClient, times(1)).getState(any(TbankPaymentProfile.class), eq("payment-5371"));
        verify(tbankClient, times(1)).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verify(contractorPaymentTargetAccessPolicy, never()).requireCanManagePaymentLink(5371L);
        verify(managerAccessService, atLeastOnce()).requireOrderAccess(25271L, authentication);
    }

    @Test
    void managerOwnerSelectionOnSpecialistRequisitesUsesActualOwnerReview() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25273L, "Клиент оплатил старые реквизиты владельца", BigDecimal.valueOf(1000));
        PaymentLink link = contractorManualLink(
                5373L, order, 100_000L, PaymentLinkStatus.MANUAL_REPORTED, 802L);
        when(orderRepository.findByIdForCounterUpdate(25273L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25273L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5373L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5373L)).thenReturn(Optional.of(link));
        stubManualCardRecipients(order, link, new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.OWNER, null, null, "Владелец", 100_000L, 0L, false));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any())).thenAnswer(call -> {
            OwnerManualCardPaymentApproval approval = call.getArgument(0);
            approval.setId(42L);
            return approval;
        });

        var result = service.submitManagerManualCardPaymentForOrder(
                25273L, "Поступило на старый Альфа-Банк владельца", null,
                ContractorRecipientType.OWNER, null, "OWNER",
                "manager@example.ru", authentication
        );

        assertEquals("OWNER_APPROVAL_PENDING", result.status());
        verify(ownerManualCardPaymentApprovalRepository).saveAndFlush(any());
        verify(reviewSettlement, never()).creditNow(anyLong());
        verify(orderTransactionService, never()).handlePaymentStatus(any());

    }

    @Test
    void ownerTelegramApprovalCompletesSpecialistRequisitesRouteWithoutTbankCall() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25274L, "Старый счет владельца", BigDecimal.valueOf(1000));
        order.getManager().setAuditTelegramGroupChatId(-10025274L);
        order.getCompany().setManager(order.getManager());
        PaymentLink link = contractorManualLink(
                5374L, order, 100_000L, PaymentLinkStatus.MANUAL_REPORTED, 803L);
        java.util.concurrent.atomic.AtomicReference<OwnerManualCardPaymentApproval> approvalRef =
                new java.util.concurrent.atomic.AtomicReference<>(legacyOwnerApproval(94L, order, link, "Поступило на старый счет владельца", "OWNER"));
        when(orderRepository.findByIdForCounterUpdate(25274L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25274L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5374L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5374L)).thenReturn(Optional.of(link));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        stubManualCardRecipients(order, link, new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.OWNER, null, null, "Владелец", 100_000L, 0L, false));
        doAnswer(invocation -> {
            PaymentLink frozen = invocation.getArgument(1);
            if (frozen.getManualActualRecipientFrozenAt() == null) {
                frozen.setManualActualRecipientType(ContractorRecipientType.OWNER);
                frozen.setManualActualRecipientProfileId(null);
                frozen.setManualActualCashDestinationKind(ContractorCashDestinationKind.OWNER);
                frozen.setManualActualReason(invocation.getArgument(5));
                frozen.setManualActualActor(invocation.getArgument(7));
                frozen.setManualActualRecipientFrozenAt(LocalDateTime.now());
            }
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
        when(ownerManualCardPaymentApprovalRepository.findByPaymentLinkIdForUpdate(5374L))
                .thenAnswer(invocation -> Optional.of(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.saveAndFlush(any(OwnerManualCardPaymentApproval.class)))
                .thenAnswer(invocation -> {
                    OwnerManualCardPaymentApproval approval = invocation.getArgument(0);
                    approval.setId(94L);
                    approvalRef.set(approval);
                    return approval;
                });
        when(ownerManualCardPaymentApprovalRepository.findByIdForUpdate(94L))
                .thenAnswer(invocation -> Optional.ofNullable(approvalRef.get()));
        when(ownerManualCardPaymentApprovalRepository.findBindingById(94L))
                .thenAnswer(invocation -> approvalBinding(approvalRef.get()));
        when(paymentLinkRepository.saveAndFlush(link)).thenReturn(link);
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.submitManagerManualCardPaymentForOrder(
                25274L, "Поступило на старый счет владельца", null,
                ContractorRecipientType.OWNER, null, "OWNER",
                "manager@example.ru", authentication
        );
        ArgumentCaptor<ManualCardPaymentReviewNotificationService.OwnerApprovalRequest> request =
                ArgumentCaptor.forClass(ManualCardPaymentReviewNotificationService.OwnerApprovalRequest.class);
        verify(manualCardPaymentReviewNotificationService).notifyOwnerApprovalAfterCommit(request.capture());
        User owner = new User();
        owner.setId(8L);
        owner.setUsername("owner@example.ru");
        owner.setActive(true);
        Role ownerRole = new Role();
        ownerRole.setName("ROLE_OWNER");
        owner.setRoles(List.of(ownerRole));
        when(authentication.getName()).thenReturn("owner@example.ru");

        var result = service.approveOwnerManualCardPayment(
                94L, request.getValue().callbackToken(), -10025274L, owner, authentication);

        assertFalse(result.alreadyCompleted());
        assertEquals(OwnerManualCardPaymentApprovalStatus.CONFIRMED, approvalRef.get().getStatus());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void manualPostingConfirmsOriginalRecipientAfterUnusedReplacementIsCanceledExactlyOnce() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(24539L, "Ранее выданные реквизиты менеджера", BigDecimal.valueOf(4000));
        PaymentLink original = contractorManualLink(7148L, order, 400_000L, PaymentLinkStatus.EXPIRED, 891L);
        original.setReceiptStatus(PaymentReceiptStatus.PENDING);
        PaymentLink replacement = new PaymentLink();
        replacement.setId(7774L);
        replacement.setOrder(order);
        replacement.setStatus(PaymentLinkStatus.CANCELED);
        replacement.setPaymentMethod(PaymentMethod.BANK_FORM);
        replacement.setAmountKopecks(400_000L);
        replacement.setContractorAllocationId(1520L);
        when(orderRepository.findByIdForCounterUpdate(24539L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(24539L)).thenReturn(List.of(replacement, original));
        when(paymentLinkRepository.findByIdWithOrder(7148L)).thenReturn(Optional.of(original));
        when(paymentLinkRepository.findByIdForUpdate(7148L)).thenReturn(Optional.of(original));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        ManualCardPaymentRecipientResponse manager = new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.MANAGER, 32L, null, "Менеджер", 400_000L, 0L, true);
        ManualCardPaymentContextResponse expected = new ManualCardPaymentContextResponse(
                24539L, 400_000L, manager, List.of(manager), null, false, null, null, null);
        when(actualPaymentAttributionService.manualCardPaymentContext(order, original)).thenReturn(expected);
        doAnswer(invocation -> {
            PaymentLink frozen = invocation.getArgument(1);
            frozen.setManualActualRecipientType(ContractorRecipientType.MANAGER);
            frozen.setManualActualRecipientProfileId(32L);
            frozen.setManualActualCashDestinationKind(ContractorCashDestinationKind.CONTRACTOR_PROFILE);
            frozen.setManualActualReason(invocation.getArgument(5));
            frozen.setManualActualActor(invocation.getArgument(7));
            frozen.setManualActualRecipientFrozenAt(LocalDateTime.now());
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString());
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);
        when(paymentLinkRepository.saveAndFlush(original)).thenReturn(original);

        assertSame(expected, service.manualCardPaymentContextForOrder(24539L, authentication));
        for (int attempt = 0; attempt < 2; attempt++) {
            var result = service.reportPaidByManualCardTransferForOrder(
                    24539L, "Поступление на исходные реквизиты проверено", null,
                    ContractorRecipientType.MANAGER, 32L, "PROFILE:32", "manager@example.ru", authentication);
            assertEquals(PaymentLinkStatus.CONFIRMED, original.getStatus());
        }

        assertEquals(PaymentLinkStatus.CONFIRMED, original.getStatus());
        assertEquals(400_000L, original.getConfirmedAmountKopecks());
        assertEquals(32L, original.getManualActualRecipientProfileId());
        assertEquals(891L, original.getContractorAllocationId());
        assertEquals(PaymentLinkStatus.CANCELED, replacement.getStatus());
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verify(actualPaymentAttributionService, times(1)).recordPaymentLinkFinalAttribution(order, original, original);
        verifyNoInteractions(ownerManualCardPaymentApprovalRepository, tbankClient);
    }

    @Test
    void managerSpecialistRequisitesCreditBeforeNotification() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25272L, "Реквизиты специалиста", BigDecimal.valueOf(1000));
        PaymentLink link = contractorManualLink(
                5372L, order, 100_000L, PaymentLinkStatus.MANUAL_REPORTED, 801L);
        when(orderRepository.findByIdForCounterUpdate(25272L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25272L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5372L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5372L)).thenReturn(Optional.of(link));
        stubManualCardRecipients(order, link, new ManualCardPaymentRecipientResponse(
                ContractorRecipientType.SPECIALIST, 25L, null, "Специалист", 100_000L, 0L, true));
        SpecialistManualPaymentReview review = new SpecialistManualPaymentReview();
        review.setId(9_372L);
        review.setOrderId(order.getId());
        review.setPaymentLinkId(link.getId());
        when(specialistManualPaymentReviewService.requestRecipient(
                25272L, 5372L, 100_000L, "SPECIALIST", 25L, "PROFILE:25",
                "Специалист подтвердил поступление", "", "manager@example.ru", authentication))
                .thenReturn(review);
        when(specialistManualPaymentReviewService.result(review))
                .thenReturn(ManagerManualCardPaymentResultResponse.completed(25272L, 5372L));

        var result = service.submitManagerManualCardPaymentForOrder(
                25272L, "Специалист подтвердил поступление", null,
                ContractorRecipientType.SPECIALIST, 25L, "PROFILE:25",
                "manager@example.ru", authentication
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(25272L, result.orderId());
        assertEquals(5372L, result.paymentLinkId());
        assertEquals(PaymentLinkStatus.MANUAL_REPORTED, link.getStatus());
        InOrder flow = inOrder(reviewSettlement, specialistManualPaymentReviewService);
        flow.verify(reviewSettlement).creditNow(9_372L);
        flow.verify(specialistManualPaymentReviewService).deliver(9_372L);
        verifyNoInteractions(ownerManualCardPaymentApprovalRepository);
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(actualPaymentAttributionService, never())
                .recordPaymentLinkFinalAttribution(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXPIRED", "DEADLINE_EXPIRED", "REJECTED"})
    void actualTransferUsesReplacementWhenBankAlreadyConfirmedClosure(String terminal) {
        PaymentLinkService service = service(properties());
        Order order = order(25246L, "Автокар", BigDecimal.valueOf(1000));
        PaymentLink oldBank = new PaymentLink();
        oldBank.setId(6304L);
        oldBank.setOrder(order);
        oldBank.setStatus(PaymentLinkStatus.CANCELED);
        oldBank.setPaymentMethod(PaymentMethod.BANK_FORM);
        oldBank.setTbankPaymentId("old-bank-operation");
        oldBank.setProviderTerminalStatus(terminal);
        PaymentLink manual = contractorManualLink(7158L, order, 100_000L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, 305L);
        var expected = new ManualCardPaymentContextResponse(25246L, 100_000L, null, List.of(), null, false, null, null, null);
        when(paymentLinkRepository.completedBankRecipientChange(6304L, terminal)).thenReturn(1);
        when(orderRepository.findByIdForCounterUpdate(25246L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25246L)).thenReturn(List.of(oldBank, manual));
        when(paymentLinkRepository.findByIdForUpdate(7158L)).thenReturn(Optional.of(manual));
        when(actualPaymentAttributionService.manualCardPaymentContext(order, manual)).thenReturn(expected);

        assertSame(expected, service.manualCardPaymentContextForOrder(25246L, authentication));
        verifyNoInteractions(tbankClient);
    }

    @Test
    void manualCardPaymentPrefersLiveManualRouteOverExpiredReminderHistory() {
        PaymentLinkService service = service(properties());
        Order order = order(25246L, "Автокар", BigDecimal.valueOf(1000));

        PaymentLink expiredTaskReminder = new PaymentLink();
        expiredTaskReminder.setId(6304L);
        expiredTaskReminder.setOrder(order);
        expiredTaskReminder.setStatus(PaymentLinkStatus.EXPIRED);
        expiredTaskReminder.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        expiredTaskReminder.setManualSource(ManualPaymentSource.MANUAL_TASK);
        expiredTaskReminder.setAmountKopecks(100_000L);
        expiredTaskReminder.setManualRecipientName("Анастасия");
        expiredTaskReminder.setCreatedAt(LocalDateTime.of(2026, 8, 16, 19, 45));
        expiredTaskReminder.setUpdatedAt(LocalDateTime.of(2026, 8, 21, 10, 31));

        PaymentLink liveManual = new PaymentLink();
        liveManual.setId(7158L);
        liveManual.setOrder(order);
        liveManual.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        liveManual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        liveManual.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        liveManual.setAmountKopecks(100_000L);
        liveManual.setCreatedAt(LocalDateTime.of(2026, 8, 25, 10, 34));
        liveManual.setUpdatedAt(LocalDateTime.of(2026, 8, 25, 10, 34));

        ManualCardPaymentContextResponse expected = new ManualCardPaymentContextResponse(
                25246L, 100_000L, null, List.of(), null, false, null, null, null);
        when(orderRepository.findByIdForCounterUpdate(25246L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25246L))
                .thenReturn(List.of(expiredTaskReminder, liveManual));
        when(paymentLinkRepository.findByIdForUpdate(7158L)).thenReturn(Optional.of(liveManual));
        when(actualPaymentAttributionService.manualCardPaymentContext(order, liveManual))
                .thenReturn(expected);

        ManualCardPaymentContextResponse context = service.manualCardPaymentContextForOrder(
                25246L, authentication);

        assertSame(expected, context);
        verify(paymentLinkRepository).findByIdForUpdate(7158L);
        verify(paymentLinkRepository, never()).findByIdForUpdate(6304L);
        verify(actualPaymentAttributionService).manualCardPaymentContext(order, liveManual);
        verifyNoInteractions(tbankClient);
    }

    @Test
    void manualCardPreviewAndManagerSubmitRejectStaleHistoricalBankRouteBeforeOwnerApproval() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25322L, "Casa", BigDecimal.valueOf(1400));
        PaymentLink oldBank = new PaymentLink();
        oldBank.setId(8288L);
        oldBank.setOrder(order);
        oldBank.setPaymentMethod(PaymentMethod.BANK_FORM);
        oldBank.setStatus(PaymentLinkStatus.EXPIRED);
        oldBank.setAmountKopecks(120_000L);
        oldBank.setCreatedAt(LocalDateTime.now().minusDays(2));
        PaymentLink canceledManagerRoute = contractorManualLink(
                8327L, order, 140_000L, PaymentLinkStatus.CANCELED, 305L);
        canceledManagerRoute.setCreatedAt(LocalDateTime.now().minusDays(1));

        when(orderRepository.findByIdForCounterUpdate(25322L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25322L))
                .thenReturn(List.of(oldBank, canceledManagerRoute));

        ResponseStatusException previewError = assertThrows(ResponseStatusException.class,
                () -> service.manualCardPaymentContextForOrder(25322L, authentication));
        ResponseStatusException submitError = assertThrows(ResponseStatusException.class,
                () -> service.submitManagerManualCardPaymentForOrder(
                        25322L, "Выписка получателя проверена", null,
                        ContractorRecipientType.OWNER, null, "OWNER", "manager@example.ru", authentication));

        assertEquals(HttpStatus.CONFLICT, previewError.getStatusCode());
        assertEquals(HttpStatus.CONFLICT, submitError.getStatusCode());
        assertTrue(previewError.getReason().contains("8288"));
        assertTrue(previewError.getReason().contains("1200"));
        assertTrue(previewError.getReason().contains("1400"));
        verifyNoInteractions(actualPaymentAttributionService, ownerManualCardPaymentApprovalRepository,
                manualCardPaymentReviewNotificationService, tbankClient);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        assertEquals(PaymentLinkStatus.EXPIRED, oldBank.getStatus());
        assertEquals(PaymentLinkStatus.CANCELED, canceledManagerRoute.getStatus());
    }

    @Test
    void manualCardPreviewAcceptsHistoricalBankRouteWhenItsAmountMatchesCurrentPayable() {
        PaymentLinkService service = service(properties());
        Order order = order(25323L, "Casa", BigDecimal.valueOf(1400));
        PaymentLink oldBank = new PaymentLink();
        oldBank.setId(8289L);
        oldBank.setOrder(order);
        oldBank.setPaymentMethod(PaymentMethod.BANK_FORM);
        oldBank.setStatus(PaymentLinkStatus.EXPIRED);
        oldBank.setAmountKopecks(140_000L);
        oldBank.setCreatedAt(LocalDateTime.now().minusDays(2));
        PaymentLink canceledManagerRoute = contractorManualLink(
                8328L, order, 140_000L, PaymentLinkStatus.CANCELED, 306L);
        canceledManagerRoute.setCreatedAt(LocalDateTime.now().minusDays(1));
        ManualCardPaymentContextResponse expected = new ManualCardPaymentContextResponse(
                25323L, 140_000L, null, List.of(), null, false, null, null, null);

        when(orderRepository.findByIdForCounterUpdate(25323L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25323L))
                .thenReturn(List.of(oldBank, canceledManagerRoute));
        when(paymentLinkRepository.findByIdForUpdate(8289L)).thenReturn(Optional.of(oldBank));
        when(actualPaymentAttributionService.manualCardPaymentContext(order, oldBank)).thenReturn(expected);

        // The same recipients, told to the window as an invoice by a bank link.
        assertEquals(expected.onBankLinkRoute(), service.manualCardPaymentContextForOrder(25323L, authentication));
        verify(actualPaymentAttributionService).manualCardPaymentContext(order, oldBank);
        verifyNoInteractions(ownerManualCardPaymentApprovalRepository, tbankClient);
    }

    @Test
    void manualCardPaymentDoesNotRecoverExpiredManualRouteWithStaleAmount() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25065L, "Старая сумма ручного маршрута", BigDecimal.valueOf(1000));
        PaymentLink manual = new PaymentLink();
        manual.setId(5234L);
        manual.setOrder(order);
        manual.setStatus(PaymentLinkStatus.EXPIRED);
        manual.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        manual.setAmountKopecks(90_000L);

        when(orderRepository.findByIdForCounterUpdate(25065L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25065L)).thenReturn(List.of(manual));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.confirmPaidByManualCardTransferForOrder(
                        25065L, true, true, 90_000L, "выписка проверена", null, "owner", authentication
                ));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void manualCardPaymentStillBlocksFailedBankRouteWithProviderEvidence() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(25066L, "Неоднозначный банковский сбой", BigDecimal.valueOf(1000));
        PaymentLink failed = initiatedBankLink(5235L, order, 100_000L);
        failed.setStatus(PaymentLinkStatus.FAILED);

        when(orderRepository.findByIdForCounterUpdate(25066L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25066L)).thenReturn(List.of(failed));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.confirmPaidByManualCardTransferForOrder(
                        25066L, true, true, 100_000L, "выписка проверена", null, "owner", authentication
                ));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void manualCardPaymentSelectsLatestOfMultipleSafeTerminalRoutes() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25058L, "Несколько завершенных ссылок", BigDecimal.valueOf(1000));
        PaymentLink older = initiatedBankLink(5221L, order, 100_000L);
        older.setStatus(PaymentLinkStatus.EXPIRED);
        older.setProviderTerminalStatus("DEADLINE_EXPIRED");
        older.setUpdatedAt(LocalDateTime.now().minusDays(5));
        PaymentLink latest = initiatedBankLink(5222L, order, 100_000L);
        latest.setStatus(PaymentLinkStatus.EXPIRED);
        latest.setProviderTerminalStatus("DEADLINE_EXPIRED");
        latest.setUpdatedAt(LocalDateTime.now().minusDays(1));

        when(orderRepository.findByIdForCounterUpdate(25058L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25058L)).thenReturn(List.of(latest, older));
        when(paymentLinkRepository.findByIdWithOrder(5222L)).thenReturn(Optional.of(latest));
        when(paymentLinkRepository.findByIdForUpdate(5222L)).thenReturn(Optional.of(latest));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25058L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertTrue(latest.getLastError().startsWith("manual_card_payment_completed:"));
        assertEquals(PaymentLinkStatus.EXPIRED, older.getStatus());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), eq("payment-5222"));
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), eq("payment-5221"));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void manualCardPaymentLocallyClosesCreatedBankRouteWithoutCallingProvider() throws Exception {
        stubEmployeeTransferAccounting();
        PaymentLinkService service = service(properties());
        Order order = order(25054L, "Ссылка еще не открыта", BigDecimal.valueOf(1000));
        PaymentLink link = new PaymentLink();
        link.setId(5216L);
        link.setOrder(order);
        link.setToken("created-bank-route");
        link.setAmountKopecks(100_000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setExpiresAt(LocalDateTime.now().plusDays(30));

        when(orderRepository.findByIdForCounterUpdate(25054L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25054L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5216L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5216L)).thenReturn(Optional.of(link));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25054L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertTrue(link.getLastError().startsWith("manual_card_payment_completed:"));
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void manualCardPaymentAcceptsFreshProviderVerifiedCanceledRoute() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25055L, "Ссылка закрылась перед подтверждением", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5217L, order, 100_000L);
        link.setStatus(PaymentLinkStatus.CANCELED);

        when(orderRepository.findByIdForCounterUpdate(25055L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25055L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5217L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5217L)).thenReturn(Optional.of(link));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5217")))
                .thenReturn(tbankState("CANCELED", "payment-5217", "order-5217", 100_000L));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransferForOrder(
                25055L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertTrue(link.getLastError().startsWith("manual_card_payment_completed:"));
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5217"));
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @Test
    void manualCardPaymentLinkEndpointReconcilesLegacyExpiredRoute() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25064L, "Прямая сверка старой ссылки", BigDecimal.valueOf(1000));
        PaymentLink legacy = initiatedBankLink(5233L, order, 100_000L);
        legacy.setStatus(PaymentLinkStatus.EXPIRED);

        when(orderRepository.findByIdForCounterUpdate(25064L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25064L)).thenReturn(List.of(legacy));
        when(paymentLinkRepository.findByIdWithOrder(5233L)).thenReturn(Optional.of(legacy));
        when(paymentLinkRepository.findByIdForUpdate(5233L)).thenReturn(Optional.of(legacy));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5233")))
                .thenReturn(tbankState("DEADLINE_EXPIRED", "payment-5233", "order-5233", 100_000L));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        service.confirmPaidByManualCardTransfer(
                5233L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner", authentication);

        assertEquals("DEADLINE_EXPIRED", legacy.getProviderTerminalStatus());
        assertTrue(legacy.getLastError().startsWith("manual_card_payment_completed:"));
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5233"));
        verify(orderTransactionService).handlePaymentStatus(order);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REVERSED", "REFUNDED"})
    void manualCardPaymentFailsClosedForReversedOrRefundedBankRoute(String providerStatus) throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25056L, "Возврат нельзя переписать", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5218L, order, 100_000L);
        link.setStatus("REVERSED".equals(providerStatus) ? PaymentLinkStatus.REVERSED : PaymentLinkStatus.REFUNDED);

        when(orderRepository.findByIdForCounterUpdate(25056L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25056L)).thenReturn(List.of(link));
        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25056L, true, true, 100_000L, "выписка проверена", null, "owner", authentication
                )
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(paymentInvoiceRetryScheduler, never()).closePaymentAutomationForManualSettlement(any(Long.class), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONFIRMED", "AUTHORIZED", "PROCESSING"})
    void manualCardPaymentFailsClosedWhenProviderIsNotNewOrSafelyClosed(String providerStatus) throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25048L, "Чужой активный платеж", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5209L, order, 100_000L);

        when(orderRepository.findByIdForCounterUpdate(25048L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25048L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5209L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5209L)).thenReturn(Optional.of(link));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5209")))
                .thenReturn(tbankState(providerStatus, "payment-5209", "order-5209", 100_000L));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25048L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager", authentication)
        );

        assertEquals(409, error.getStatusCode().value());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(paymentInvoiceRetryScheduler, never()).closePaymentAutomationForManualSettlement(any(Long.class), anyString());
    }

    @Test
    void manualCardPaymentCancelTimeoutLeavesOrderUnpaidAndResumesAfterBankCanceled() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25049L, "Неоднозначная отмена", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5210L, order, 100_000L);

        when(orderRepository.findByIdForCounterUpdate(25049L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25049L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5210L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(5210L)).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5210")))
                .thenReturn(
                        tbankState("NEW", "payment-5210", "order-5210", 100_000L),
                        tbankState("CANCELED", "payment-5210", "order-5210", 100_000L)
                );
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "provider timeout"));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        ResponseStatusException timeout = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25049L, true, true, 100_000L, "выписка проверена", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager", authentication)
        );

        assertEquals(502, timeout.getStatusCode().value());
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertNull(link.getBankCancelOriginStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));

        service.confirmPaidByManualCardTransferForOrder(
                25049L, true, true, 100_000L, "повтор после сверки", null, ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager", authentication);

        assertNull(link.getConfirmedAmountKopecks());
        assertTrue(link.getLastError().startsWith("manual_card_payment_completed:"));
        assertEquals("CANCELED", link.getProviderTerminalStatus());
        assertFalse(link.isObserveReplacedBank());
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
        verify(tbankClient, times(1)).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
    }

    @Test
    void manualCardPaymentRequiresExactAmountBeforeCallingProvider() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25050L, "Неверная сумма", BigDecimal.valueOf(1000));
        PaymentLink link = initiatedBankLink(5211L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(25050L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25050L)).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdWithOrder(5211L)).thenReturn(Optional.of(link));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25050L, true, true, 99_900L, "выписка проверена", null, "manager", authentication
                )
        );

        assertEquals(409, error.getStatusCode().value());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void manualCardPaymentRejectsZeroOrMultipleCandidatesBeforeCallingProvider() {
        PaymentLinkService service = service(properties());
        Order order = order(25051L, "Неоднозначные ссылки", BigDecimal.valueOf(1000));
        PaymentLink first = initiatedBankLink(5212L, order, 100_000L);
        PaymentLink second = initiatedBankLink(5213L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(25051L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25051L))
                .thenReturn(List.of(), List.of(first, second));

        ResponseStatusException empty = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25051L, true, true, 100_000L, "выписка проверена", null, "manager", authentication
                )
        );
        ResponseStatusException multiple = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25051L, true, true, 100_000L, "выписка проверена", null, "manager", authentication
                )
        );

        assertEquals(409, empty.getStatusCode().value());
        assertEquals(409, multiple.getStatusCode().value());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
    }

    @Test
    void manualCardPaymentRejectsAnotherAuthorizedRouteAndActiveCommonInvoice() throws Exception {
        CommonInvoicePaymentOperations commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties(), new TbankTokenSigner(), commonBillingService);
        Order order = order(25052L, "Общий или второй платеж", BigDecimal.valueOf(1000));
        PaymentLink selected = initiatedBankLink(5214L, order, 100_000L);
        PaymentLink competing = initiatedBankLink(5215L, order, 100_000L);
        competing.setStatus(PaymentLinkStatus.AUTHORIZED);
        when(orderRepository.findByIdForCounterUpdate(25052L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25052L)).thenReturn(List.of(selected, competing));

        ResponseStatusException competingError = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25052L, true, true, 100_000L, "выписка проверена", null, "manager", authentication
                )
        );
        assertEquals(409, competingError.getStatusCode().value());

        when(paymentLinkRepository.findByOrderIdForUpdate(25052L)).thenReturn(List.of(selected));
        when(commonBillingService.isOrderInActiveCommonInvoice(25052L)).thenReturn(true);
        ResponseStatusException commonError = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25052L, true, true, 100_000L, "выписка проверена", null, "manager", authentication
                )
        );

        assertEquals(409, commonError.getStatusCode().value());
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void manualCardPaymentRechecksCompetingRouteAfterProviderObservationBeforeCancel() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25072L, "Конкурентный платёж", BigDecimal.valueOf(1000));
        PaymentLink selected = initiatedBankLink(5272L, order, 100_000L);
        PaymentLink competing = initiatedBankLink(5273L, order, 100_000L);
        competing.setStatus(PaymentLinkStatus.AUTHORIZED);
        java.util.concurrent.atomic.AtomicInteger lockedReads = new java.util.concurrent.atomic.AtomicInteger();
        when(orderRepository.findByIdForCounterUpdate(25072L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25072L)).thenAnswer(invocation ->
                lockedReads.incrementAndGet() >= 5 ? List.of(selected, competing) : List.of(selected));
        when(paymentLinkRepository.findByIdWithOrder(5272L)).thenReturn(Optional.of(selected));
        when(paymentLinkRepository.findByIdForUpdate(5272L)).thenReturn(Optional.of(selected));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5272")))
                .thenReturn(tbankState("NEW", "payment-5272", "order-5272", 100_000L));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.reportPaidByManualCardTransferForOrder(
                        25072L, "Клиент перевёл напрямую", null,
                        ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager@example.ru", authentication));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(lockedReads.get() >= 5);
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5272"));
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(actualPaymentAttributionService, never()).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
    }

    @Test
    void manualCardPaymentRechecksSettledEvidenceAfterProviderObservationBeforeCancel() throws Exception {
        stubEmployeeTransferAccounting();
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25073L, "Позднее поступление", BigDecimal.valueOf(1000));
        PaymentLink selected = initiatedBankLink(5274L, order, 100_000L);
        when(orderRepository.findByIdForCounterUpdate(25073L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(25073L)).thenReturn(List.of(selected));
        when(paymentLinkRepository.findByIdWithOrder(5274L)).thenReturn(Optional.of(selected));
        when(paymentLinkRepository.findByIdForUpdate(5274L)).thenReturn(Optional.of(selected));
        when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        when(orderPaymentIntegrityService.hasSettledPaymentEvidence(order)).thenReturn(false, true);
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq("payment-5274")))
                .thenReturn(tbankState("NEW", "payment-5274", "order-5274", 100_000L));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.reportPaidByManualCardTransferForOrder(
                        25073L, "Клиент перевёл напрямую", null,
                        ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "manager@example.ru", authentication));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(tbankClient).getState(any(TbankPaymentProfile.class), eq("payment-5274"));
        verify(tbankClient, never()).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        verify(actualPaymentAttributionService, never()).freezePaymentLinkRecipientIntent(
                any(), any(), any(), any(), any(), anyString(), any(), anyString()
        );
    }

    @Test
    void manualCardPaymentManagerDenialHappensAfterOrderLockAndBeforeLinkOrProviderRead() {
        PaymentLinkService service = service(properties());
        Order order = order(25053L, "Чужой заказ", BigDecimal.valueOf(1000));
        ResponseStatusException denied = new ResponseStatusException(HttpStatus.NOT_FOUND, "Заказ не найден");
        when(orderRepository.findByIdForCounterUpdate(25053L)).thenReturn(Optional.of(order));
        doThrow(denied).when(managerAccessService).requireOrderAccess(25053L, authentication);

        ResponseStatusException actual = assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransferForOrder(
                        25053L, true, true, 100_000L, "выписка проверена", null, "manager", authentication
                )
        );

        assertSame(denied, actual);
        InOrder ordered = inOrder(orderRepository, managerAccessService);
        ordered.verify(orderRepository).findByIdForCounterUpdate(25053L);
        ordered.verify(managerAccessService).requireOrderAccess(25053L, authentication);
        verify(paymentLinkRepository, never()).findByOrderIdForUpdate(25053L);
        verify(tbankClient, never()).getState(any(TbankPaymentProfile.class), anyString());
    }

    @Test
    void publicSbpBanksLoadsBankListFromTbankAndMarksFeatured() {
        PaymentLinkService service = service(properties());
        Order order = order(34L, "ООО Банки СБП", BigDecimal.valueOf(321));
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken("token-banks");
        link.setAmountKopecks(32100L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(paymentLinkRepository.findByTokenWithOrder("token-banks")).thenReturn(Optional.of(link));
        when(tbankClient.getQrBankList(any(TbankPaymentProfile.class), any(TbankGetQrBankListCommand.class)))
                .thenReturn(new TbankGetQrBankListResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        List.of(
                                new TbankGetQrBankListResponse.TbankSbpBank(
                                        "bank-other",
                                        "100000000999",
                                        "Банк Зета",
                                        null,
                                        1
                                ),
                                new TbankGetQrBankListResponse.TbankSbpBank(
                                        "bank-sber",
                                        "100000000111",
                                        "СберБанк",
                                        "https://example.ru/sber.svg",
                                        2
                                )
                        )
                ));

        List<PublicSbpBankResponse> response = service.publicSbpBanks("token-banks", "desktop", "Windows");

        ArgumentCaptor<TbankGetQrBankListCommand> commandCaptor = ArgumentCaptor.forClass(TbankGetQrBankListCommand.class);
        verify(tbankClient).getQrBankList(any(TbankPaymentProfile.class), commandCaptor.capture());
        assertEquals("desktop", commandCaptor.getValue().deviceType());
        assertEquals("Windows", commandCaptor.getValue().os());
        assertEquals("bank-sber", response.get(0).bankId());
        assertTrue(response.get(0).featured());
        assertEquals("bank-other", response.get(1).bankId());
        assertFalse(response.get(1).featured());
    }

    @Test
    void tochkaPublicLinkExposesOnlyFailClosedBankCapabilities() {
        PaymentLinkService service = service(properties());
        Order order = order(35L, "ООО Точка", BigDecimal.valueOf(321));
        PaymentProfile tochka = profile(3L, "tochka-primary", "Точка Банк", "tochka-profile");
        tochka.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        PaymentLink link = payableLink(order, "tochka-public", 32_100L);
        link.setId(35L);
        link.setPaymentProfile(tochka);
        link.setPaymentProfileCode(tochka.getCode());
        link.setPaymentProfileName(tochka.getName());

        when(paymentLinkRepository.findByTokenWithOrder("tochka-public")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("tochka-public")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(35L)).thenReturn(Optional.of(order));
        PublicPaymentLinkResponse response = service.publicLink("tochka-public");

        assertEquals(PaymentProfile.PROVIDER_TOCHKA, response.provider());
        assertEquals("BANK_ONLY", response.paymentPageMode());
        assertFalse(response.payable());
        assertFalse(response.sbpBankSelectionSupported());
        assertFalse(response.tpayEnabled());
        assertFalse(response.sberpayEnabled());
        assertFalse(response.mirpayEnabled());
        verifyNoInteractions(tbankClient);
    }

    @Test
    void tochkaPublicBankActionsFailBeforeAnyTbankCall() {
        PaymentLinkService service = service(properties());
        Order order = order(36L, "ООО Точка", BigDecimal.valueOf(321));
        PaymentProfile tochka = profile(3L, "tochka-primary", "Точка Банк", "tochka-profile");
        tochka.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        PaymentLink link = payableLink(order, "tochka-actions", 32_100L);
        link.setId(36L);
        link.setPaymentProfile(tochka);
        link.setPaymentProfileCode(tochka.getCode());
        link.setPaymentProfileName(tochka.getName());

        when(paymentLinkRepository.findByTokenWithOrder("tochka-actions")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("tochka-actions")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByOrderIdForUpdate(36L)).thenReturn(List.of(link));
        when(orderRepository.findByIdForCounterUpdate(36L)).thenReturn(Optional.of(order));

        ResponseStatusException bankForm = assertThrows(ResponseStatusException.class, () -> service.init(
                "tochka-actions", "payer@example.ru", true, true, true, "203.0.113.7", "JUnit UA"
        ));
        ResponseStatusException sbp = assertThrows(ResponseStatusException.class, () -> service.initSbp(
                "tochka-actions", "payer@example.ru", true, true, true, null, "203.0.113.7", "JUnit UA"
        ));
        ResponseStatusException banks = assertThrows(ResponseStatusException.class, () ->
                service.publicSbpBanks("tochka-actions", "mobile", "Android")
        );

        assertEquals(409, bankForm.getStatusCode().value());
        assertTrue(bankForm.getReason().contains("выключен или не настроен"));
        assertEquals(409, sbp.getStatusCode().value());
        assertTrue(sbp.getReason().contains("выключен или не настроен"));
        assertEquals(409, banks.getStatusCode().value());
        assertTrue(banks.getReason().contains("не используется"));
        verifyNoInteractions(tbankClient);
        verifyNoInteractions(tochkaClient);
    }

    @Test
    void tochkaExplicitSbpEndpointRejectsCardOnlyProfileBeforeDurableClaimOrPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_601L, "ООО Точка Только Карта", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(3_601L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(
                true,
                false,
                List.of(TochkaPaymentMode.CARD)
        );
        PaymentLink link = payableLink(order, "tochka-card-only", 32_100L);
        link.setId(3_601L);
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);

        ResponseStatusException failure = assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "203.0.113.8", "JUnit UA"
        ));

        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        assertTrue(failure.getReason().contains("sbp"));
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        assertNull(link.getInitiatedAt());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void tochkaExplicitCardEndpointRejectsSbpOnlyProfileBeforeDurableClaimOrPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_602L, "ООО Точка Только СБП", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(3_602L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(
                true,
                false,
                List.of(TochkaPaymentMode.SBP)
        );
        PaymentLink link = payableLink(order, "tochka-sbp-only", 32_100L);
        link.setId(3_602L);
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);

        ResponseStatusException failure = assertThrows(ResponseStatusException.class, () -> service.init(
                link.getToken(), "payer@example.ru", true, true, true, "203.0.113.7", "JUnit UA"
        ));

        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        assertTrue(failure.getReason().contains("card"));
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        assertNull(link.getInitiatedAt());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void tochkaPublicCapabilitiesFollowProfilePaymentModeAllowList() {
        PaymentLinkService service = service(properties());
        Order cardOrder = order(3_603L, "ООО Точка Карта", BigDecimal.valueOf(321));
        PaymentProfile cardProfile = tochkaEntityProfile(3_603L);
        PaymentLink cardLink = payableLink(cardOrder, "tochka-public-card-only", 32_100L);
        cardLink.setPaymentProfile(cardProfile);
        Order sbpOrder = order(3_604L, "ООО Точка СБП", BigDecimal.valueOf(321));
        PaymentProfile sbpProfile = tochkaEntityProfile(3_604L);
        PaymentLink sbpLink = payableLink(sbpOrder, "tochka-public-sbp-only", 32_100L);
        sbpLink.setPaymentProfile(sbpProfile);

        when(tochkaPaymentProfileResolver.resolve(cardProfile)).thenReturn(tochkaRuntimeProfile(
                true,
                false,
                List.of(TochkaPaymentMode.CARD)
        ));
        when(tochkaPaymentProfileResolver.resolve(sbpProfile)).thenReturn(tochkaRuntimeProfile(
                true,
                false,
                List.of(TochkaPaymentMode.SBP)
        ));
        when(paymentLinkRepository.findByTokenWithOrder(cardLink.getToken())).thenReturn(Optional.of(cardLink));
        when(paymentLinkRepository.findByTokenForUpdate(cardLink.getToken())).thenReturn(Optional.of(cardLink));
        when(orderRepository.findByIdForCounterUpdate(cardOrder.getId())).thenReturn(Optional.of(cardOrder));
        when(paymentLinkRepository.findByTokenWithOrder(sbpLink.getToken())).thenReturn(Optional.of(sbpLink));
        when(paymentLinkRepository.findByTokenForUpdate(sbpLink.getToken())).thenReturn(Optional.of(sbpLink));
        when(orderRepository.findByIdForCounterUpdate(sbpOrder.getId())).thenReturn(Optional.of(sbpOrder));

        assertEquals("BANK_ONLY", service.publicLink(cardLink.getToken()).paymentPageMode());
        assertEquals("SBP_ONLY", service.publicLink(sbpLink.getToken()).paymentPageMode());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void tochkaInitCreatesStrictCardPaymentLinkAndPersistsProviderBinding() {
        PaymentLinkService service = service(properties());
        Order order = order(361L, "ООО Точка Карта", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(31L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-card", 32_100L);
        link.setPaymentProfile(profile);

        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenAnswer(invocation -> tochkaCreateResponse(
                        invocation.getArgument(1, TochkaCreatePaymentCommand.class),
                        runtime,
                        "tochka-operation-card",
                        TochkaPaymentMode.CARD
                ));

        PublicPaymentInitResponse response = service.init(
                link.getToken(),
                "PAYER@EXAMPLE.RU",
                true,
                true,
                true,
                "203.0.113.7",
                "JUnit UA"
        );

        ArgumentCaptor<TochkaCreatePaymentCommand> commandCaptor =
                ArgumentCaptor.forClass(TochkaCreatePaymentCommand.class);
        verify(tochkaClient).createPaymentWithReceipt(eq(runtime), commandCaptor.capture());
        TochkaCreatePaymentCommand command = commandCaptor.getValue();
        assertEquals(List.of(TochkaPaymentMode.CARD), command.paymentModes());
        assertEquals(link.getTbankOrderId(), command.paymentLinkId());
        assertEquals(32_100L, command.amountKopecks());
        assertEquals("payer@example.ru", command.email());
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertEquals(PaymentMethod.BANK_FORM, link.getPaymentMethod());
        assertEquals("tochka-operation-card", link.getTbankPaymentId());
        assertEquals(runtime.merchantId(), link.getTbankTerminalKey());
        assertEquals("CREATED", link.getProviderTerminalStatus());
        assertEquals("https://merch.securepaytb.ru/pay/tochka-operation-card", link.getPaymentUrl());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        assertEquals("BANK_FORM", response.method());
        assertNull(response.qrPayload());
        assertEquals(link.getPaymentUrl(), response.paymentUrl());
        verifyNoInteractions(tbankClient);
    }

    @Test
    void tochkaInitSbpCreatesStrictSbpHostedLinkWithoutQrPayload() {
        PaymentLinkService service = service(properties());
        Order order = order(362L, "ООО Точка СБП", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(32L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-sbp", 32_100L);
        link.setPaymentProfile(profile);

        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenAnswer(invocation -> tochkaCreateResponse(
                        invocation.getArgument(1, TochkaCreatePaymentCommand.class),
                        runtime,
                        "tochka-operation-sbp",
                        TochkaPaymentMode.SBP
                ));

        PublicPaymentInitResponse response = service.initSbp(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                null,
                "203.0.113.8",
                "JUnit UA"
        );

        ArgumentCaptor<TochkaCreatePaymentCommand> commandCaptor =
                ArgumentCaptor.forClass(TochkaCreatePaymentCommand.class);
        verify(tochkaClient).createPaymentWithReceipt(eq(runtime), commandCaptor.capture());
        assertEquals(List.of(TochkaPaymentMode.SBP), commandCaptor.getValue().paymentModes());
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertEquals(PaymentMethod.SBP_QR, link.getPaymentMethod());
        assertEquals("tochka-operation-sbp", response.paymentId());
        assertEquals("SBP_QR", response.method());
        assertEquals("https://merch.securepaytb.ru/pay/tochka-operation-sbp", response.paymentUrl());
        assertNull(response.qrPayload());
        assertNull(response.qrImage());
        assertNull(link.getSbpQrPayload());
        verify(tochkaClient, times(1)).createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class));
        verifyNoInteractions(tbankClient);
    }

    @Test
    void tochkaAdminResponseKeepsExactHostedPaymentUrl() {
        PaymentLinkService service = service(properties());
        PaymentLink link = payableLink(
                order(3_621L, "ООО Точка Админ", BigDecimal.valueOf(321)),
                "tochka-admin-response",
                32_100L
        );
        link.setPaymentProfile(tochkaEntityProfile(3_621L));
        link.setPaymentUrl("https://merch.securepaytb.ru/pay/tochka-operation-admin");

        AdminPaymentLinkResponse response = ReflectionTestUtils.invokeMethod(
                service,
                "toAdminResponse",
                link
        );

        assertNotNull(response);
        assertEquals(link.getPaymentUrl(), response.paymentUrl());
    }

    @Test
    void tochkaCachedSbpInitReturnsHostedUrlWithoutSecondPost() {
        PaymentLinkService service = service(properties());
        Order order = order(363L, "ООО Точка Cached", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(33L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-sbp-cached", 32_100L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("o363-cached");
        link.setTbankPaymentId("tochka-operation-cached");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setPaymentUrl("https://merch.securepaytb.ru/pay/tochka-operation-cached");

        stubTochkaPublicInit(link, order, profile, runtime);

        PublicPaymentInitResponse response = service.initSbp(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                null,
                "203.0.113.8",
                "JUnit UA"
        );

        assertEquals(link.getPaymentUrl(), response.paymentUrl());
        assertEquals("tochka-operation-cached", response.paymentId());
        assertEquals("SBP_QR", response.method());
        assertNull(response.qrPayload());
        assertNull(link.getBankInitNonce());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void tochkaCachedCardInitReturnsHostedUrlWithoutSecondPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_631L, "ООО Точка Cached Card", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(331L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-card-cached", 32_100L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setTbankOrderId("o3631-cached");
        link.setTbankPaymentId("tochka-operation-card-cached");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setPaymentUrl("https://merch.securepaytb.ru/pay/tochka-operation-card-cached");

        stubTochkaPublicInit(link, order, profile, runtime);

        PublicPaymentInitResponse response = service.init(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                "203.0.113.7",
                "JUnit UA"
        );

        assertEquals(link.getPaymentUrl(), response.paymentUrl());
        assertEquals("tochka-operation-card-cached", response.paymentId());
        assertEquals("BANK_FORM", response.method());
        assertNull(response.qrPayload());
        assertNull(link.getBankInitNonce());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void tochkaCachedInitQuarantinesNonExactHostedUrlWithoutProviderPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_632L, "ООО Точка Unsafe Cached", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(332L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-unsafe-cached", 32_100L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("o3632-cached");
        link.setTbankPaymentId("tochka-operation-unsafe-cached");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setPaymentUrl("https://merch.securepaytb.ru.evil.example/pay/operation");

        stubTochkaPublicInit(link, order, profile, runtime);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                null,
                "203.0.113.8",
                "JUnit UA"
        ));

        assertEquals(502, exception.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNull(link.getPaymentUrl());
        assertTrue(link.getLastError().startsWith("unsafe_cached_tochka_payment_url:"));
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void tochkaSbpInitRejectsExplicitBankSelectionBeforeProviderPost() {
        PaymentLinkService service = service(properties());
        Order order = order(364L, "ООО Точка Без Выбора Банка", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(34L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-sbp-bank-id", 32_100L);
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(),
                "payer@example.ru",
                true,
                true,
                true,
                "bank-id-must-not-be-used",
                "203.0.113.8",
                "JUnit UA"
        ));

        assertEquals(400, exception.getStatusCode().value());
        assertNull(link.getBankInitNonce());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void ambiguousTochkaCreateIsQuarantinedAndNeverPostedTwice() {
        PaymentLinkService service = service(properties());
        Order order = order(365L, "ООО Точка Неясный Ответ", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(35L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-ambiguous", 32_100L);
        link.setId(365L);
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenThrow(new TochkaProviderException(
                        "Точка API вернула HTTP 408 на Create Payment Operation With Receipt",
                        true,
                        null
                ));

        assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "203.0.113.8", "JUnit UA"
        ));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertTrue(link.getLastError().contains("tochka_create_failed"));
        assertNotNull(link.getTbankOrderId());
        assertNull(link.getTbankPaymentId());
        assertEquals(PaymentMethod.SBP_QR, link.getPaymentMethod());
        assertNotNull(link.getBankInitNonce());
        assertNotNull(link.getBankInitLeaseUntil());
        assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "203.0.113.8", "JUnit UA"
        ));
        verify(tochkaClient, times(1)).createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class));
        verifyNoInteractions(tbankClient);
    }

    @Test
    void ambiguousTochkaSbpCreateRecoversByPaymentLinkIdWithoutRepeatingPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_651L, "ООО Точка Сверка СБП", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(351L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-ambiguous-recovery", 32_100L);
        link.setId(3_651L);
        link.setCreatedAt(LocalDateTime.now().minusDays(30));
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenThrow(new TochkaProviderException("Точка API: результат POST неизвестен", true, null));

        assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "203.0.113.8", "JUnit UA"
        ));

        String stablePaymentLinkId = link.getTbankOrderId();
        assertNotNull(link.getInitiatedAt());
        LocalDate attemptDate = link.getInitiatedAt().toLocalDate();
        assertNotEquals(link.getCreatedAt().toLocalDate(), attemptDate);
        profile.setEnabled(false);
        TochkaPaymentProfile disabledRuntime = tochkaRuntimeProfile(false, false);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(disabledRuntime);
        link.setBankInitLeaseUntil(LocalDateTime.now().minusMinutes(1));
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(tochkaClient.findPaymentByPaymentLinkId(
                eq(disabledRuntime),
                eq(stablePaymentLinkId),
                eq(32_100L),
                eq(attemptDate.minusDays(1)),
                eq(attemptDate.plusDays(5))
        )).thenReturn(Optional.of(tochkaOperationWithoutPaymentType(
                disabledRuntime,
                stablePaymentLinkId,
                "tochka-recovered-sbp-operation",
                "CREATED",
                32_100L
        )));

        assertTrue(service.recoverExpiredBankInitReservation(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertEquals(PaymentMethod.SBP_QR, link.getPaymentMethod());
        assertEquals("tochka-recovered-sbp-operation", link.getTbankPaymentId());
        assertEquals(
                "https://merch.securepaytb.ru/pay/tochka-recovered-sbp-operation",
                link.getPaymentUrl()
        );
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        verify(tochkaClient, times(1)).createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class));
        verify(tochkaClient, times(1)).findPaymentByPaymentLinkId(
                eq(disabledRuntime),
                eq(stablePaymentLinkId),
                eq(32_100L),
                eq(attemptDate.minusDays(1)),
                eq(attemptDate.plusDays(5))
        );
        verify(tochkaPaymentProfileResolver, times(2)).resolveForExistingPayment(profile);
        verify(tochkaClient, never()).getPaymentInfo(any(), anyString());
    }

    @Test
    void ambiguousTochkaCreateRecoveryKeepsLateExpiredOperationInQuarantine() {
        PaymentLinkService service = service(properties());
        Order order = order(3_652L, "ООО Точка Просроченная Сверка", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(352L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-expired-recovery", 32_100L);
        link.setId(3_652L);
        link.setCreatedAt(LocalDateTime.now().minusMinutes(10));
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenThrow(new TochkaProviderException("Точка API: результат POST неизвестен", true, null));

        assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "203.0.113.8", "JUnit UA"
        ));

        String stablePaymentLinkId = link.getTbankOrderId();
        link.setBankInitLeaseUntil(LocalDateTime.now().minusMinutes(1));
        link.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(tochkaClient.findPaymentByPaymentLinkId(
                eq(runtime), eq(stablePaymentLinkId), eq(32_100L), any(LocalDate.class), any(LocalDate.class)
        )).thenReturn(Optional.of(tochkaOperation(
                runtime,
                stablePaymentLinkId,
                "tochka-expired-recovered-operation",
                TochkaPaymentMode.SBP,
                "CREATED",
                32_100L
        )));

        assertTrue(service.recoverExpiredBankInitReservation(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("tochka-expired-recovered-operation", link.getTbankPaymentId());
        assertNull(link.getPaymentUrl());
        assertNull(link.getBankInitNonce());
        assertTrue(link.getLastError().contains("link_expired_during_tochka_create_recovery"));
        verify(tochkaClient, times(1)).createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class));
    }

    @Test
    void ambiguousTochkaCreateFailureNeverRegressesConcurrentApprovedState() {
        PaymentLinkService service = service(properties());
        Order order = order(3_653L, "ООО Точка Гонка Подтверждения", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(353L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-approved-create-race", 32_100L);
        link.setId(3_653L);
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenAnswer(invocation -> {
                    link.setStatus(PaymentLinkStatus.CONFIRMED);
                    link.setTbankPaymentId("tochka-approved-during-create");
                    link.setProviderTerminalStatus("APPROVED");
                    throw new TochkaProviderException("HTTP response lost after APPROVED", true, null);
                });

        assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "203.0.113.8", "JUnit UA"
        ));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("tochka-approved-during-create", link.getTbankPaymentId());
        assertEquals("APPROVED", link.getProviderTerminalStatus());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        assertFalse((link.getLastError() == null ? "" : link.getLastError()).startsWith("bank_init_ambiguous:"));
    }

    @Test
    void definitiveTochkaCreateRejectionReleasesLeaseWithoutQuarantine() {
        PaymentLinkService service = service(properties());
        Order order = order(366L, "ООО Точка Отказ", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(36L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-rejected", 32_100L);
        link.setPaymentProfile(profile);
        stubTochkaPublicInit(link, order, profile, runtime);
        when(tochkaClient.createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class)))
                .thenThrow(new TochkaProviderException("Точка отклонила запрос до создания платежа", false, null))
                .thenAnswer(invocation -> tochkaCreateResponse(
                        invocation.getArgument(1, TochkaCreatePaymentCommand.class),
                        runtime,
                        "tochka-operation-after-preflight-fix",
                        TochkaPaymentMode.CARD
                ));

        assertThrows(ResponseStatusException.class, () -> service.init(
                link.getToken(), "payer@example.ru", true, true, true, "203.0.113.7", "JUnit UA"
        ));

        assertEquals(PaymentLinkStatus.CREATED, link.getStatus());
        assertTrue(link.getLastError().startsWith("tochka_create_rejected:"));
        assertNull(link.getTbankPaymentId());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        assertNull(link.getInitiatedAt());

        PublicPaymentInitResponse retried = service.init(
                link.getToken(), "payer@example.ru", true, true, true, "203.0.113.7", "JUnit UA"
        );

        assertEquals("tochka-operation-after-preflight-fix", retried.paymentId());
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        verify(tochkaClient, times(2)).createPaymentWithReceipt(eq(runtime), any(TochkaCreatePaymentCommand.class));
    }

    @Test
    void tochkaReconciliationUsesPinnedProfileAndAppliesApprovedAsProductionPrepayment() {
        TbankPaymentProperties properties = properties();
        properties.setApplyConfirmedPayments(true);
        PaymentLinkService service = service(properties);
        Order order = order(3_661L, "ООО Точка Подтверждение", BigDecimal.valueOf(321));
        order.setAmount(2);
        order.setCounter(1);
        PaymentProfile profile = tochkaEntityProfile(361L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-approved-reconcile", 32_100L);
        link.setId(3_661L);
        link.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-approved");
        link.setTbankPaymentId("tochka-operation-approved");
        link.setTbankTerminalKey(runtime.merchantId());

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                withTochkaPaymentType(tochkaOperation(
                        runtime,
                        link.getTbankOrderId(),
                        link.getTbankPaymentId(),
                        TochkaPaymentMode.SBP,
                        "APPROVED",
                        link.getAmountKopecks()
                ), "digitalRuble")
        ));
        assertTrue(service.reconcileBankLink(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("APPROVED", link.getProviderTerminalStatus());
        assertEquals("digitalRuble", link.getProviderPaymentType());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertNotNull(link.getPaidAt());
        var settlement = ReflectionTestUtils.getField(service, "settlementService");
        ReflectionTestUtils.invokeMethod(settlement, "applyTochkaMappedStatus", link,
                new TochkaPaymentOperationMapper.MappedPayment(PaymentLinkStatus.NEEDS_RECONCILIATION,
                        PaymentMethod.SBP_QR, "ON-REFUND", "digitalRuble"), false);
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("digitalRuble", link.getProviderPaymentType());
        verify(paymentProfileService, never()).isTestTerminal(runtime.merchantId());
        verifyNoInteractions(tbankClient);
    }

    @Test
    void approvedTochkaPaymentWaitsForActiveReviewRecoveryAndAppliesExactlyOnceAfterRelease()
            throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setApplyConfirmedPayments(true);
        PaymentLinkService service = service(properties);
        Order order = order(25_099L, "ООО Восстановление отзывов", BigDecimal.valueOf(4_000));
        order.setAmount(20);
        order.setCounter(20);
        PaymentProfile profile = tochkaEntityProfile(407L);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-recovery-gated", 400_000L);
        link.setId(7_407L);
        link.setCreatedAt(LocalDateTime.now().minusHours(1));
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-7407");
        link.setTbankPaymentId("tochka-operation-7407");
        link.setTbankTerminalKey(runtime.merchantId());

        when(reviewRecoveryGateService.hasActiveRecoveryTasks(order.getId()))
                .thenReturn(true, false);
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                tochkaOperation(
                        runtime,
                        link.getTbankOrderId(),
                        link.getTbankPaymentId(),
                        TochkaPaymentMode.SBP,
                        "APPROVED",
                        link.getAmountKopecks()
                )
        ));
        when(paymentLinkRepository
                .findFirstByOrder_IdAndStatusAndLastErrorStartingWithOrderByPaidAtDesc(
                        order.getId(),
                        PaymentLinkStatus.CONFIRMED,
                        "prepaid_waiting_order_completion"
                ))
                .thenReturn(Optional.of(link), Optional.empty());
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        assertTrue(service.reconcileBankLink(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("APPROVED", link.getProviderTerminalStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertEquals(400_000L, link.getConfirmedAmountKopecks());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));

        assertTrue(service.applyConfirmedPrepaymentIfReady(order.getId()));
        assertFalse(service.applyConfirmedPrepaymentIfReady(order.getId()));

        assertNull(link.getLastError());
        verify(orderTransactionService, times(1)).handlePaymentStatus(order);
    }

    @Test
    void approvedTochkaApplyFailureIsQuarantinedDurablyAndNextRetrySelfRecovers()
            throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setApplyConfirmedPayments(true);
        PaymentLinkService service = service(properties);
        Order order = order(25_199L, "ООО Повтор Точка", BigDecimal.valueOf(4_000));
        order.setAmount(20);
        order.setCounter(20);
        PaymentProfile profile = tochkaEntityProfile(417L);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink snapshot = payableLink(order, "tochka-rollback-snapshot", 400_000L);
        snapshot.setId(7_417L);
        snapshot.setCreatedAt(LocalDateTime.now().minusHours(1));
        snapshot.setPaymentProfile(profile);
        snapshot.setStatus(PaymentLinkStatus.INITIATED);
        snapshot.setPaymentMethod(PaymentMethod.SBP_QR);
        snapshot.setTbankOrderId("tochka-link-7417");
        snapshot.setTbankPaymentId("tochka-operation-7417");
        snapshot.setTbankTerminalKey(runtime.merchantId());
        PaymentLink doomed = copyBankLink(snapshot);
        PaymentLink recovered = copyBankLink(snapshot);

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(snapshot.getId()))
                .thenReturn(Optional.of(snapshot), Optional.of(recovered));
        when(paymentLinkRepository.findByIdForUpdate(snapshot.getId()))
                .thenReturn(Optional.of(doomed), Optional.of(recovered), Optional.of(recovered));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.getPaymentInfo(runtime, snapshot.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                tochkaOperation(
                        runtime,
                        snapshot.getTbankOrderId(),
                        snapshot.getTbankPaymentId(),
                        TochkaPaymentMode.SBP,
                        "APPROVED",
                        snapshot.getAmountKopecks()
                )
        ));
        when(orderTransactionService.handlePaymentStatus(order))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "synthetic accounting conflict"
                ))
                .thenReturn(true);

        assertTrue(service.reconcileBankLink(snapshot.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, recovered.getStatus());
        assertEquals("APPROVED", recovered.getProviderTerminalStatus());
        assertEquals(400_000L, recovered.getConfirmedAmountKopecks());
        assertNotNull(recovered.getPaidAt());
        assertNotNull(recovered.getBankReconciliationAttemptedAt());
        assertTrue(recovered.getLastError().contains("synthetic accounting conflict"));

        assertTrue(service.reconcileBankLink(
                recovered.getId(),
                LocalDateTime.now().plusSeconds(1)
        ));

        assertEquals(PaymentLinkStatus.CONFIRMED, recovered.getStatus());
        assertNull(recovered.getLastError());
        verify(orderTransactionService, times(2)).handlePaymentStatus(order);
    }

    @Test
    void confirmedTbankApplyFailureUsesTheSameDurableQuarantineBoundary() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        properties.setApplyConfirmedPayments(true);
        when(paymentProfileService.isTestTerminal("terminal")).thenReturn(false);
        PaymentLinkService service = service(properties);
        Order order = order(25_299L, "ООО Повтор Т-Банк", BigDecimal.valueOf(1_000));
        order.setAmount(10);
        order.setCounter(10);
        PaymentLink snapshot = initiatedBankLink(7_427L, order, 100_000L);
        PaymentLink doomed = copyBankLink(snapshot);
        PaymentLink recovered = copyBankLink(snapshot);

        when(paymentLinkRepository.findByIdWithOrder(snapshot.getId())).thenReturn(Optional.of(snapshot));
        when(paymentLinkRepository.findByIdForUpdate(snapshot.getId()))
                .thenReturn(Optional.of(doomed), Optional.of(recovered));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq(snapshot.getTbankPaymentId())))
                .thenReturn(tbankState(
                        "CONFIRMED",
                        snapshot.getTbankPaymentId(),
                        snapshot.getTbankOrderId(),
                        snapshot.getAmountKopecks()
                ));
        when(orderTransactionService.handlePaymentStatus(order))
                .thenThrow(new IllegalStateException("synthetic tbank accounting failure"));

        assertTrue(service.reconcileBankLink(snapshot.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, recovered.getStatus());
        assertEquals("CONFIRMED", recovered.getProviderTerminalStatus());
        assertEquals(100_000L, recovered.getConfirmedAmountKopecks());
        assertTrue(recovered.getLastError().contains("synthetic tbank accounting failure"));
    }

    @Test
    void nonConfirmedApplyFailureRotatesOutOfReconciliationPageZero() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(25_349L, "ООО Очередь сверки", BigDecimal.valueOf(1_000));
        PaymentLink snapshot = initiatedBankLink(7_432L, order, 100_000L);
        PaymentLink doomed = copyBankLink(snapshot);
        PaymentLink recovered = copyBankLink(snapshot);

        when(paymentLinkRepository.findByIdWithOrder(snapshot.getId())).thenReturn(Optional.of(snapshot));
        when(paymentLinkRepository.findByIdForUpdate(snapshot.getId()))
                .thenReturn(Optional.of(doomed), Optional.of(recovered));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq(snapshot.getTbankPaymentId())))
                .thenReturn(tbankState(
                        "PROCESSING",
                        snapshot.getTbankPaymentId(),
                        snapshot.getTbankOrderId(),
                        snapshot.getAmountKopecks()
                ));
        when(paymentLinkRepository.save(any(PaymentLink.class)))
                .thenThrow(new IllegalStateException("synthetic persistence failure"))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertTrue(service.reconcileBankLink(snapshot.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, recovered.getStatus());
        assertEquals("PROCESSING", recovered.getProviderTerminalStatus());
        assertNull(recovered.getPaidAt());
        assertNull(recovered.getConfirmedAmountKopecks());
        assertNotNull(recovered.getBankReconciliationAttemptedAt());
        assertTrue(recovered.getLastError().contains("synthetic persistence failure"));
    }

    @Test
    void commitTimeUnexpectedRollbackStillPersistsProviderConfirmationInFreshTransaction()
            throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        properties.setApplyConfirmedPayments(true);
        when(paymentProfileService.isTestTerminal("terminal")).thenReturn(false);
        AtomicInteger requiredCalls = new AtomicInteger();
        PaymentLinkTransactionExecutor executor = new PaymentLinkTransactionExecutor() {
            @Override
            public <T> T required(Supplier<T> work) {
                T result = work.get();
                if (requiredCalls.getAndIncrement() == 0) {
                    throw new UnexpectedRollbackException("synthetic rollback-only at commit");
                }
                return result;
            }
        };
        PaymentLinkService service = service(
                properties,
                new TbankTokenSigner(),
                null,
                executor
        );
        Order order = order(25_399L, "ООО Commit boundary", BigDecimal.valueOf(1_000));
        order.setAmount(10);
        order.setCounter(10);
        PaymentLink snapshot = initiatedBankLink(7_437L, order, 100_000L);
        PaymentLink doomed = copyBankLink(snapshot);
        PaymentLink recovered = copyBankLink(snapshot);

        when(paymentLinkRepository.findByIdWithOrder(snapshot.getId())).thenReturn(Optional.of(snapshot));
        when(paymentLinkRepository.findByIdForUpdate(snapshot.getId()))
                .thenReturn(Optional.of(doomed), Optional.of(recovered));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tbankClient.getState(any(TbankPaymentProfile.class), eq(snapshot.getTbankPaymentId())))
                .thenReturn(tbankState(
                        "CONFIRMED",
                        snapshot.getTbankPaymentId(),
                        snapshot.getTbankOrderId(),
                        snapshot.getAmountKopecks()
                ));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

        assertTrue(service.reconcileBankLink(snapshot.getId(), LocalDateTime.now()));

        assertEquals(2, requiredCalls.get());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, recovered.getStatus());
        assertEquals("CONFIRMED", recovered.getProviderTerminalStatus());
        assertNotNull(recovered.getBankReconciliationAttemptedAt());
        assertTrue(recovered.getLastError().contains("synthetic rollback-only at commit"));
    }

    @Test
    void tochkaWebhookVerifiesSignatureBeforeAnyDatabaseLookup() {
        PaymentLinkService service = service(properties());
        TochkaWebhookVerificationException failure =
                new TochkaWebhookVerificationException("invalid signature");
        when(tochkaWebhookJwtVerifier.verify("invalid-jwt")).thenThrow(failure);

        TochkaWebhookVerificationException thrown = assertThrows(
                TochkaWebhookVerificationException.class,
                () -> service.handleTochkaWebhook("invalid-jwt")
        );

        assertSame(failure, thrown);
        verify(tochkaWebhookJwtVerifier).verify("invalid-jwt");
        verifyNoInteractions(paymentLinkRepository, orderRepository);
    }

    @Test
    void signedUnknownTochkaWebhookIsAcknowledgedWithoutWritesAndUsesOrderedLookup() {
        PaymentLinkService service = service(properties());
        PaymentProfile profile = tochkaEntityProfile(31L);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink unknown = payableLink(order(3_670L, "Неизвестный платёж", BigDecimal.ONE), "unknown", 100L);
        unknown.setTbankOrderId("tochka-unknown-link");
        unknown.setTbankPaymentId("tochka-unknown-operation");
        TochkaAcquiringInternetPaymentWebhook claims =
                tochkaWebhook(runtime, unknown, TochkaPaymentMode.SBP, "APPROVED");
        when(tochkaWebhookJwtVerifier.verify("signed-unknown")).thenReturn(claims);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(claims.paymentLinkId()))
                .thenReturn(Optional.empty());
        when(paymentLinkRepository.findByTbankPaymentIdWithOrder(claims.operationId()))
                .thenReturn(Optional.empty());

        List<ch.qos.logback.classic.spi.ILoggingEvent> events = captureReconciliationLog(
                () -> assertDoesNotThrow(() -> service.handleTochkaWebhook("signed-unknown"))
        );

        InOrder lookupOrder = inOrder(tochkaWebhookJwtVerifier, paymentLinkRepository);
        lookupOrder.verify(tochkaWebhookJwtVerifier).verify("signed-unknown");
        lookupOrder.verify(paymentLinkRepository).findByTbankOrderIdWithOrder(claims.paymentLinkId());
        lookupOrder.verify(paymentLinkRepository).findByTbankPaymentIdWithOrder(claims.operationId());
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verifyNoInteractions(orderRepository);
        // The configured retail point's own unknown link is a real gap: it must stay a warning.
        verify(tochkaPaymentProfileResolver)
                .isAnotherRetailPointOfConfiguredClient(runtime.customerCode(), runtime.merchantId());
        org.mockito.Mockito.verifyNoMoreInteractions(tochkaPaymentProfileResolver);
        assertEquals(1, events.size());
        assertEquals(ch.qos.logback.classic.Level.WARN, events.get(0).getLevel());
        assertTrue(events.get(0).getFormattedMessage().contains("payment link not found"));
    }

    @Test
    void signedTochkaWebhookOfAnotherRetailPointIsLoggedAsForeignWithoutWrites() {
        CommonInvoicePaymentOperations commonBilling = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties(), new TbankTokenSigner(), commonBilling);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        String foreignMerchant = "200000000099398";
        String foreignLink = "iq-9a4dd1dff72a088eb7cde131bf4aa545";
        String foreignOperation = "2d7dcdfe-4f19-4bb6-afbb-75a3f3d4d524";
        TochkaAcquiringInternetPaymentWebhook claims = new TochkaAcquiringInternetPaymentWebhook(
                runtime.customerCode(),
                new BigDecimal("3000.00"),
                "sbp",
                foreignOperation,
                "provider-transaction-foreign",
                "Оплата игры, бронь №23598",
                null,
                foreignMerchant,
                "acquiringInternetPayment",
                null,
                null,
                "APPROVED",
                foreignLink,
                null,
                null,
                null
        );
        when(tochkaWebhookJwtVerifier.verify("signed-foreign")).thenReturn(claims);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(foreignLink)).thenReturn(Optional.empty());
        when(paymentLinkRepository.findByTbankPaymentIdWithOrder(foreignOperation)).thenReturn(Optional.empty());
        when(tochkaPaymentProfileResolver.isAnotherRetailPointOfConfiguredClient(runtime.customerCode(), foreignMerchant))
                .thenReturn(true);

        List<ch.qos.logback.classic.spi.ILoggingEvent> events = captureReconciliationLog(
                () -> assertDoesNotThrow(() -> service.handleTochkaWebhook("signed-foreign"))
        );

        // Exact CRM bindings are searched first; only an unbound event is classified.
        InOrder order = inOrder(paymentLinkRepository, commonBilling, tochkaPaymentProfileResolver);
        order.verify(paymentLinkRepository).findByTbankOrderIdWithOrder(foreignLink);
        order.verify(paymentLinkRepository).findByTbankPaymentIdWithOrder(foreignOperation);
        order.verify(commonBilling).handleTochkaWebhook(claims);
        order.verify(tochkaPaymentProfileResolver)
                .isAnotherRetailPointOfConfiguredClient(runtime.customerCode(), foreignMerchant);
        org.mockito.Mockito.verifyNoMoreInteractions(tochkaPaymentProfileResolver, commonBilling);
        verify(paymentLinkRepository, never()).save(any(PaymentLink.class));
        verifyNoInteractions(orderRepository);
        assertEquals(1, events.size());
        ch.qos.logback.classic.spi.ILoggingEvent event = events.get(0);
        assertEquals(ch.qos.logback.classic.Level.INFO, event.getLevel());
        String message = event.getFormattedMessage();
        assertTrue(message.contains("another retail point"));
        assertTrue(message.contains("amount=3000.00"));
        assertFalse(message.contains("payment link not found"));
        assertFalse(message.contains(foreignLink));
        assertFalse(message.contains(foreignOperation));
        assertFalse(message.contains(foreignMerchant));
        assertFalse(message.contains("бронь"));
    }

    @Test
    void appliedCommonInvoiceTochkaWebhookIsNeverClassifiedAsAnotherRetailPoint() {
        CommonInvoicePaymentOperations commonBilling = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties(), new TbankTokenSigner(), commonBilling);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink common = payableLink(order(3_671L, "Общий счёт", BigDecimal.ONE), "common", 100L);
        common.setTbankOrderId("ci-356-da4190aa");
        common.setTbankPaymentId("tochka-common-operation");
        TochkaAcquiringInternetPaymentWebhook claims =
                tochkaWebhook(runtime, common, TochkaPaymentMode.SBP, "APPROVED");
        when(tochkaWebhookJwtVerifier.verify("signed-common")).thenReturn(claims);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(claims.paymentLinkId())).thenReturn(Optional.empty());
        when(paymentLinkRepository.findByTbankPaymentIdWithOrder(claims.operationId())).thenReturn(Optional.empty());
        when(commonBilling.handleTochkaWebhook(claims)).thenReturn(true);

        List<ch.qos.logback.classic.spi.ILoggingEvent> events = captureReconciliationLog(
                () -> assertDoesNotThrow(() -> service.handleTochkaWebhook("signed-common"))
        );

        verify(commonBilling).handleTochkaWebhook(claims);
        verifyNoInteractions(tochkaPaymentProfileResolver, orderRepository);
        assertTrue(events.isEmpty());
    }

    private List<ch.qos.logback.classic.spi.ILoggingEvent> captureReconciliationLog(Runnable action) {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
                .getLogger(com.hunt.otziv.payments.service.BankPaymentReconciliationWorkflow.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream()
                .filter(event -> event.getFormattedMessage().contains("Tochka webhook"))
                .toList();
    }

    @Test
    void signedMinimalTochkaTestWebhookIsAcknowledgedWithoutDatabaseAccess() {
        PaymentLinkService service = service(properties());
        TochkaAcquiringInternetPaymentWebhook minimal = new TochkaAcquiringInternetPaymentWebhook(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "acquiringInternetPayment",
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        when(tochkaWebhookJwtVerifier.verify("signed-test-envelope")).thenReturn(minimal);

        assertDoesNotThrow(() -> service.handleTochkaWebhook("signed-test-envelope"));

        verify(tochkaWebhookJwtVerifier).verify("signed-test-envelope");
        verifyNoInteractions(paymentLinkRepository, orderRepository, tochkaPaymentProfileResolver);
    }

    @Test
    void exactApprovedTochkaWebhookConfirmsIdempotentlyAfterPaymentSwitchesAreDisabled() {
        TbankPaymentProperties properties = properties();
        properties.setApplyConfirmedPayments(true);
        PaymentLinkService service = service(properties);
        Order order = order(3_671L, "ООО Точка Webhook", BigDecimal.valueOf(321));
        order.setAmount(2);
        order.setCounter(1);
        PaymentProfile profile = tochkaEntityProfile(31L);
        profile.setEnabled(false);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-webhook-approved", 32_100L);
        link.setId(3_671L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-webhook-link-approved");
        link.setTbankPaymentId("tochka-webhook-operation-approved");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setBankInitNonce("init-in-flight");
        link.setBankInitLeaseUntil(LocalDateTime.now().plusMinutes(5));
        TochkaAcquiringInternetPaymentWebhook claims =
                tochkaWebhook(runtime, link, TochkaPaymentMode.SBP, "APPROVED");

        when(tochkaWebhookJwtVerifier.verify("signed-approved")).thenReturn(claims);
        when(tochkaWebhookJwtVerifier.requireMatches(eq(claims), any(TochkaWebhookExpectation.class)))
                .thenReturn(claims);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(link.getTbankOrderId()))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);

        assertDoesNotThrow(() -> service.handleTochkaWebhook("signed-approved"));
        assertDoesNotThrow(() -> service.handleTochkaWebhook("signed-approved"));

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("APPROVED", link.getProviderTerminalStatus());
        assertEquals("prepaid_waiting_order_completion", link.getLastError());
        assertNotNull(link.getPaidAt());
        assertNull(link.getBankInitNonce());
        assertNull(link.getBankInitLeaseUntil());
        ArgumentCaptor<TochkaWebhookExpectation> expectation =
                ArgumentCaptor.forClass(TochkaWebhookExpectation.class);
        verify(tochkaWebhookJwtVerifier, times(2)).requireMatches(eq(claims), expectation.capture());
        assertEquals(runtime.customerCode(), expectation.getValue().customerCode());
        assertEquals(runtime.merchantId(), expectation.getValue().merchantId());
        assertEquals(BigDecimal.valueOf(link.getAmountKopecks(), 2), expectation.getValue().amount());
        assertEquals(link.getTbankPaymentId(), expectation.getValue().operationId());
        assertEquals(link.getTbankOrderId(), expectation.getValue().paymentLinkId());
        assertEquals(TochkaPaymentMode.SBP.code(), expectation.getValue().paymentType());
        verify(tochkaWebhookJwtVerifier, times(2)).verify("signed-approved");
        verify(tochkaWebhookJwtVerifier, never()).verifyAndMatch(anyString(), any());
        verify(tochkaPaymentProfileResolver, times(2)).resolveForExistingPayment(profile);
        verify(tochkaPaymentProfileResolver, never()).resolve(profile);
        verify(paymentLinkRepository, times(2)).save(link);
        verifyNoInteractions(tbankClient, tochkaClient);
    }

    @Test
    void authorizedOneStageTochkaWebhookIsDurablyQuarantined() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(3_672L, "ООО Точка Authorized", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(31L);
        profile.setEnabled(false);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-webhook-authorized", 32_100L);
        link.setId(3_672L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setTbankOrderId("tochka-webhook-link-authorized");
        link.setTbankPaymentId("tochka-webhook-operation-authorized");
        link.setTbankTerminalKey(runtime.merchantId());
        TochkaAcquiringInternetPaymentWebhook claims =
                tochkaWebhook(runtime, link, TochkaPaymentMode.CARD, "AUTHORIZED");
        stubKnownTochkaWebhook("signed-authorized", claims, link, order, profile, runtime);

        service.handleTochkaWebhook("signed-authorized");

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("AUTHORIZED", link.getProviderTerminalStatus());
        assertTrue(link.getLastError().contains("tochka_status_requires_reconciliation"));
        verify(paymentLinkRepository).save(link);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void lateApprovedTochkaWebhookNeverRegressesRefundTerminalState() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(3_673L, "ООО Точка Late Approved", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(31L);
        profile.setEnabled(false);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-webhook-late-approved", 32_100L);
        link.setId(3_673L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.REFUNDED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-webhook-link-refunded");
        link.setTbankPaymentId("tochka-webhook-operation-refunded");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setProviderTerminalStatus("REFUNDED");
        TochkaAcquiringInternetPaymentWebhook claims =
                tochkaWebhook(runtime, link, TochkaPaymentMode.SBP, "APPROVED");
        stubKnownTochkaWebhook("signed-late-approved", claims, link, order, profile, runtime);

        service.handleTochkaWebhook("signed-late-approved");

        assertEquals(PaymentLinkStatus.REFUNDED, link.getStatus());
        assertEquals("REFUNDED", link.getProviderTerminalStatus());
        verify(paymentLinkRepository, never()).save(link);
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(paymentLinkReturnOutboxService, never()).enqueue(link);
    }

    @Test
    void tochkaWebhookIdentityMismatchPropagatesWithoutMutation() {
        PaymentLinkService service = service(properties());
        Order order = order(3_674L, "ООО Точка Mismatch", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(31L);
        profile.setEnabled(false);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-webhook-mismatch", 32_100L);
        link.setId(3_674L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-webhook-link-mismatch");
        link.setTbankPaymentId("tochka-webhook-operation-mismatch");
        link.setTbankTerminalKey(runtime.merchantId());
        TochkaAcquiringInternetPaymentWebhook claims =
                tochkaWebhook(runtime, link, TochkaPaymentMode.SBP, "APPROVED");
        TochkaWebhookVerificationException mismatch =
                new TochkaWebhookVerificationException("amount mismatch");
        when(tochkaWebhookJwtVerifier.verify("signed-mismatch")).thenReturn(claims);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(link.getTbankOrderId()))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(tochkaWebhookJwtVerifier.requireMatches(eq(claims), any(TochkaWebhookExpectation.class)))
                .thenThrow(mismatch);

        TochkaWebhookVerificationException thrown = assertThrows(
                TochkaWebhookVerificationException.class,
                () -> service.handleTochkaWebhook("signed-mismatch")
        );

        assertSame(mismatch, thrown);
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        assertNull(link.getProviderTerminalStatus());
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void tochkaWebhookPaymentTypeAndPinnedTestModeAreFailClosed() {
        PaymentLinkService service = service(properties());
        Order order = order(3_675L, "ООО Точка Mode Mismatch", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(31L);
        profile.setEnabled(false);
        profile.setTestMode(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-webhook-mode-mismatch", 32_100L);
        link.setId(3_675L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-webhook-link-mode-mismatch");
        link.setTbankPaymentId("tochka-webhook-operation-mode-mismatch");
        link.setTbankTerminalKey(runtime.merchantId());
        TochkaAcquiringInternetPaymentWebhook wrongPaymentType =
                tochkaWebhook(runtime, link, TochkaPaymentMode.CARD, "APPROVED");
        stubKnownTochkaWebhook("signed-wrong-mode", wrongPaymentType, link, order, profile, runtime);

        assertThrows(
                TochkaProviderException.class,
                () -> service.handleTochkaWebhook("signed-wrong-mode")
        );
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);

        org.mockito.Mockito.reset(
                tochkaWebhookJwtVerifier,
                paymentLinkRepository,
                orderRepository,
                tochkaPaymentProfileResolver
        );
        profile.setTestMode(true);
        TochkaAcquiringInternetPaymentWebhook exactPaymentType =
                tochkaWebhook(runtime, link, TochkaPaymentMode.SBP, "APPROVED");
        when(tochkaWebhookJwtVerifier.verify("signed-wrong-test-mode")).thenReturn(exactPaymentType);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(link.getTbankOrderId()))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);

        assertThrows(
                TochkaWebhookVerificationException.class,
                () -> service.handleTochkaWebhook("signed-wrong-test-mode")
        );
        assertEquals(PaymentLinkStatus.INITIATED, link.getStatus());
        verify(tochkaWebhookJwtVerifier, never()).requireMatches(any(), any());
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void staleTochkaApprovedObservationNeverRegressesPartialRefund() throws Exception {
        PaymentLinkService service = service(properties());
        Order order = order(3_665L, "ООО Точка Монотонный Возврат", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(365L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-stale-approved", 32_100L);
        link.setId(3_665L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.PARTIAL_REFUNDED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-partial-refund");
        link.setTbankPaymentId("tochka-operation-partial-refund");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setProviderTerminalStatus("REFUNDED_PARTIALLY");

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                tochkaOperation(
                        runtime,
                        link.getTbankOrderId(),
                        link.getTbankPaymentId(),
                        TochkaPaymentMode.SBP,
                        "APPROVED",
                        link.getAmountKopecks()
                )
        ));

        assertFalse(service.reconcileBankLink(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.PARTIAL_REFUNDED, link.getStatus());
        assertEquals("REFUNDED_PARTIALLY", link.getProviderTerminalStatus());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
        verify(paymentLinkReturnOutboxService, never()).enqueue(link);
    }

    @ParameterizedTest
    @CsvSource({
            "digitalRuble,кабинете Точки",
            "legacyUnknown,способ оплаты"
    })
    void tochkaDigitalRubleOrLegacyUnknownSbpNeverCallsRefundApi(String actualType, String message) {
        PaymentLinkService service = service(properties());
        Order order = order(3_660L, "ООО Точка Безопасный Возврат", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(360L);
        PaymentLink link = payableLink(order, "tochka-refund-unsupported", 32_100L);
        link.setId(3_660L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-refund-unsupported");
        link.setTbankPaymentId("tochka-operation-refund-unsupported");
        link.setProviderTerminalStatus("APPROVED");
        if (!"legacyUnknown".equals(actualType)) {
            link.setProviderPaymentType(actualType);
        }
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));

        ResponseStatusException failure = assertThrows(ResponseStatusException.class,
                () -> service.cancel(link.getId()));

        assertTrue(failure.getReason().contains(message));
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(
                ReflectionTestUtils.getField(service, "paymentPresenter"), "isRefundable", link));
        assertNull(link.getBankCancelNonce());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void legacyTochkaCardOnlyRemainsEligibleForRefund() {
        PaymentLinkService service = service(properties());
        PaymentLink link = payableLink(order(3_661L, "ООО Точка Карта", BigDecimal.valueOf(321)),
                "tochka-legacy-card", 32_100L);
        link.setPaymentProfile(tochkaEntityProfile(361L));
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setTbankPaymentId("tochka-operation-legacy-card");
        link.setProviderTerminalStatus("APPROVED");

        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(
                ReflectionTestUtils.getField(service, "paymentPresenter"), "isRefundable", link));
    }

    @Test
    void conflictingActualTochkaPaymentTypeCannotConfirmStandaloneOrder() throws Exception {
        PaymentLinkService service = service(properties());
        PaymentLink link = new PaymentLink();
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setProviderPaymentType("sbp");
        var reconciliation = ReflectionTestUtils.getField(service, "bankPaymentReconciliation");
        var application = ReflectionTestUtils.getField(reconciliation, "bankObservationApplication");

        ReflectionTestUtils.invokeMethod(application, "applyValidatedTochkaState", link,
                new TochkaPaymentOperationMapper.MappedPayment(PaymentLinkStatus.CONFIRMED,
                        PaymentMethod.SBP_QR, "APPROVED", "digitalRuble"), null, null);

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("sbp", link.getProviderPaymentType());
        assertTrue(link.getLastError().contains("payment_type_changed"));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void conflictingActualTochkaPaymentTypeAfterConfirmationBlocksRefundApi() {
        PaymentLinkService service = service(properties());
        Order order = order(3_667L, "ООО Точка Спорный Возврат", BigDecimal.valueOf(321));
        PaymentLink link = payableLink(order, "tochka-refund-type-conflict", 32_100L);
        link.setId(3_667L);
        link.setPaymentProfile(tochkaEntityProfile(367L));
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankPaymentId("tochka-operation-type-conflict");
        link.setProviderTerminalStatus("APPROVED");
        link.setProviderPaymentType("sbp");

        var reconciliation = ReflectionTestUtils.getField(service, "bankPaymentReconciliation");
        var application = ReflectionTestUtils.getField(reconciliation, "bankObservationApplication");
        ReflectionTestUtils.invokeMethod(application, "applyValidatedTochkaState", link,
                new TochkaPaymentOperationMapper.MappedPayment(PaymentLinkStatus.CONFIRMED,
                        PaymentMethod.SBP_QR, "APPROVED", "digitalRuble"), null, null);

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertEquals("sbp", link.getProviderPaymentType());
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(
                ReflectionTestUtils.getField(service, "paymentPresenter"), "isRefundable", link));
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));

        ResponseStatusException failure = assertThrows(ResponseStatusException.class,
                () -> service.cancel(link.getId()));

        assertTrue(failure.getReason().contains("способ оплаты Точки изменился"));
        assertNull(link.getBankCancelNonce());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void tochkaRefundAcceptanceQuarantinesUntilTerminalGetAndBlocksSecondPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_662L, "ООО Точка Возврат", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(362L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-refund", 32_100L);
        link.setId(3_662L);
        link.setCreatedAt(LocalDateTime.now().minusDays(1));
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-refund");
        link.setTbankPaymentId("tochka-operation-refund");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setProviderTerminalStatus("APPROVED");
        link.setProviderPaymentType("sbp");

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.refund(eq(runtime), any())).thenReturn(new RefundResponse(new RefundResponseData(
                true,
                link.getTbankPaymentId(),
                BigDecimal.valueOf(link.getAmountKopecks(), 2),
                OffsetDateTime.now().toString(),
                "tochka-refund-order"
        )));

        AdminPaymentLinkResponse accepted = service.cancel(link.getId());

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("NEEDS_RECONCILIATION", accepted.status());
        assertFalse(accepted.refundable());
        assertNull(link.getBankCancelNonce());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertNotNull(link.getBankCancelLeaseUntil());
        assertTrue(link.getLastError().contains("tochka_refund_accepted"));
        assertThrows(ResponseStatusException.class, () -> service.cancel(link.getId()));
        verify(tochkaClient, times(1)).refund(eq(runtime), any());
        verify(paymentLinkReturnOutboxService, never()).enqueue(link);

        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                tochkaOperation(
                        runtime,
                        link.getTbankOrderId(),
                        link.getTbankPaymentId(),
                        TochkaPaymentMode.SBP,
                        "REFUNDED",
                        link.getAmountKopecks()
                )
        ));

        assertTrue(service.reconcileBankLink(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.REFUNDED, link.getStatus());
        assertNull(link.getBankCancelNonce());
        assertNull(link.getBankCancelLeaseUntil());
        assertNull(link.getBankCancelOriginStatus());
        assertNull(link.getBankCancelOriginError());
        assertFalse(service.reconcileBankLink(link.getId(), LocalDateTime.now()));
        verify(paymentLinkReturnOutboxService, times(1)).enqueue(link);
        verify(tochkaClient, times(1)).getPaymentInfo(runtime, link.getTbankPaymentId());
        verify(tochkaClient, times(1)).refund(eq(runtime), any());
    }

    @Test
    void ambiguousTochkaRefundHttpFailurePreservesClaimAndBlocksSecondPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_668L, "ООО Точка Неясный Возврат", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(368L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-refund-ambiguous-http", 32_100L);
        link.setId(3_668L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-refund-ambiguous-http");
        link.setTbankPaymentId("tochka-operation-refund-ambiguous-http");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setProviderTerminalStatus("APPROVED");
        link.setProviderPaymentType("sbp");

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.refund(eq(runtime), any())).thenThrow(new TochkaProviderException(
                "Точка API вернула HTTP 429 на Refund Payment Operation",
                true,
                null
        ));

        assertThrows(TochkaProviderException.class, () -> service.cancel(link.getId()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNotNull(link.getBankCancelNonce());
        assertNotNull(link.getBankCancelLeaseUntil());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertTrue(link.getLastError().contains("tochka_refund_failed"));
        assertThrows(ResponseStatusException.class, () -> service.cancel(link.getId()));
        verify(tochkaClient, times(1)).refund(eq(runtime), any());
    }

    @Test
    void tochkaRefundClaimSurvivesGetTransportFailureAndStillBlocksSecondPost() {
        PaymentLinkService service = service(properties());
        Order order = order(3_669L, "ООО Точка Сбой Сверки Возврата", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(369L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-refund-get-failure", 32_100L);
        link.setId(3_669L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-refund-get-failure");
        link.setTbankPaymentId("tochka-operation-refund-get-failure");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setProviderTerminalStatus("APPROVED");
        link.setProviderPaymentType("sbp");
        String claimNonce = "tochka-refund-get-failure-nonce";
        LocalDateTime claimLease = LocalDateTime.now().plusMinutes(5);
        String originError = "confirmed-before-refund";
        link.setBankCancelNonce(claimNonce);
        link.setBankCancelLeaseUntil(claimLease);
        link.setBankCancelOriginStatus(PaymentLinkStatus.CONFIRMED);
        link.setBankCancelOriginError(originError);
        link.setLastError("bank_cancel_in_progress: refund POST outcome unknown");

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenThrow(
                new TochkaProviderException("Точка GET временно недоступен", false, null)
        );

        assertFalse(service.reconcileBankLink(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals(claimNonce, link.getBankCancelNonce());
        assertEquals(claimLease, link.getBankCancelLeaseUntil());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertEquals(originError, link.getBankCancelOriginError());
        assertNotNull(link.getBankReconciliationAttemptedAt());
        assertThrows(ResponseStatusException.class, () -> service.cancel(link.getId()));
        verify(tochkaClient, times(1)).getPaymentInfo(runtime, link.getTbankPaymentId());
        verify(tochkaClient, never()).refund(any(), any());
    }

    @Test
    void approvedTochkaObservationKeepsActiveRefundClaimUntilTerminalRefund() {
        PaymentLinkService service = service(properties());
        Order order = order(3_670L, "ООО Точка Возврат Еще Обрабатывается", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(370L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-refund-approved-observation", 32_100L);
        link.setId(3_670L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-refund-approved-observation");
        link.setTbankPaymentId("tochka-operation-refund-approved-observation");
        link.setTbankTerminalKey(runtime.merchantId());
        String claimNonce = "tochka-refund-approved-observation-nonce";
        LocalDateTime claimLease = LocalDateTime.now().plusMinutes(5);
        String originError = "confirmed-before-refund";
        link.setBankCancelNonce(claimNonce);
        link.setBankCancelLeaseUntil(claimLease);
        link.setBankCancelOriginStatus(PaymentLinkStatus.CONFIRMED);
        link.setBankCancelOriginError(originError);
        link.setLastError("bank_cancel_in_progress: awaiting refund terminal status");

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                tochkaOperation(
                        runtime,
                        link.getTbankOrderId(),
                        link.getTbankPaymentId(),
                        TochkaPaymentMode.SBP,
                        "APPROVED",
                        link.getAmountKopecks()
                )
        ));

        assertFalse(service.reconcileBankLink(link.getId(), LocalDateTime.now()));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("APPROVED", link.getProviderTerminalStatus());
        assertEquals(claimNonce, link.getBankCancelNonce());
        assertEquals(claimLease, link.getBankCancelLeaseUntil());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertEquals(originError, link.getBankCancelOriginError());
        assertTrue(link.getLastError().contains("tochka_refund_awaiting_terminal_status"));
        assertThrows(ResponseStatusException.class, () -> service.cancel(link.getId()));
        verify(tochkaClient, times(1)).getPaymentInfo(runtime, link.getTbankPaymentId());
        verify(tochkaClient, never()).refund(any(), any());
        verify(paymentLinkReturnOutboxService, never()).enqueue(link);
    }

    @Test
    void lateTochkaRefundAcceptanceDoesNotRegressConcurrentTerminalGet() {
        PaymentLinkService service = service(properties());
        Order order = order(3_664L, "ООО Точка Поздний Ответ Возврата", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(364L);
        profile.setEnabled(false);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile(false, false);
        PaymentLink link = payableLink(order, "tochka-late-refund-response", 32_100L);
        link.setId(3_664L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-late-refund");
        link.setTbankPaymentId("tochka-operation-late-refund");
        link.setTbankTerminalKey(runtime.merchantId());
        link.setProviderTerminalStatus("APPROVED");
        link.setProviderPaymentType("sbp");

        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(tochkaClient.refund(eq(runtime), any())).thenAnswer(invocation -> {
            link.setStatus(PaymentLinkStatus.REFUNDED);
            link.setProviderTerminalStatus("REFUNDED");
            link.setBankCancelNonce(null);
            link.setBankCancelLeaseUntil(null);
            link.setBankCancelOriginStatus(null);
            link.setBankCancelOriginError(null);
            return new RefundResponse(new RefundResponseData(
                    true,
                    link.getTbankPaymentId(),
                    BigDecimal.valueOf(link.getAmountKopecks(), 2),
                    OffsetDateTime.now().toString(),
                    "tochka-refund-order-late"
            ));
        });

        AdminPaymentLinkResponse response = service.cancel(link.getId());

        assertEquals(PaymentLinkStatus.REFUNDED, link.getStatus());
        assertEquals("REFUNDED", response.status());
        assertNull(link.getBankCancelOriginStatus());
        verify(paymentLinkReturnOutboxService, never()).enqueue(link);
        verify(tochkaClient, times(1)).refund(eq(runtime), any());
    }

    @Test
    void activeTochkaPaymentAcceptsFullTransferToSpecialistAndRetainsOriginalOperation() throws Exception {
        stubEmployeeTransferAccounting();
        PaymentLinkService service = service(properties());
        Order order = order(3_663L, "ООО Точка Ручной Перевод", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(363L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "tochka-manual-card-blocked", 32_100L);
        link.setId(3_663L);
        link.setPaymentProfile(profile);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.SBP_QR);
        link.setTbankOrderId("tochka-link-manual-blocked");
        link.setTbankPaymentId("tochka-operation-manual-blocked");
        link.setTbankTerminalKey(runtime.merchantId());
        when(paymentLinkRepository.findByIdWithOrder(link.getId())).thenReturn(Optional.of(link));

        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(order.getId())).thenReturn(List.of(link));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(paymentProfileService.findById(profile.getId())).thenReturn(Optional.of(profile));
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
        when(tochkaClient.getPaymentInfo(runtime, link.getTbankPaymentId())).thenReturn(tochkaPaymentInfo(
                tochkaOperation(runtime, link.getTbankOrderId(), link.getTbankPaymentId(), TochkaPaymentMode.SBP, "CREATED", 32_100L)));
        when(orderTransactionService.handlePaymentStatus(order)).thenReturn(true);

                service.confirmPaidByManualCardTransfer(
                        link.getId(),
                        true,
                        true,
                        link.getAmountKopecks(),
                        "Выписка проверена",
                        null,
                        ContractorRecipientType.SPECIALIST, 7L, "PROFILE:7", "owner",
                        authentication);

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertTrue(link.isObserveReplacedBank());
        verify(orderTransactionService).handlePaymentStatus(order);
        verifyNoInteractions(tbankClient);
    }

    @Test
    void enabledTochkaPublicLinkIsSbpPrimaryWithoutTbankWalletCapabilities() {
        PaymentLinkService service = service(properties());
        Order order = order(367L, "ООО Точка Активна", BigDecimal.valueOf(321));
        PaymentProfile profile = tochkaEntityProfile(37L);
        PaymentLink link = payableLink(order, "tochka-public-enabled", 32_100L);
        link.setPaymentProfile(profile);
        when(tochkaPaymentProfileResolver.resolve(profile)).thenReturn(tochkaRuntimeProfile());
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));

        PublicPaymentLinkResponse response = service.publicLink(link.getToken());

        assertTrue(response.payable());
        assertEquals("SBP_PRIMARY", response.paymentPageMode());
        assertFalse(response.sbpBankSelectionSupported());
        assertFalse(response.tpayEnabled());
        assertFalse(response.sberpayEnabled());
        assertFalse(response.mirpayEnabled());
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    @Test
    void publicPaperInvoiceDoesNotResolveItsSpecialProfileCodeAsBankProvider() {
        PaymentLinkService service = service(properties());
        Order order = order(37L, "ООО Бумажный счёт", BigDecimal.valueOf(321));
        PaymentLink link = payableLink(order, "paper-public", 32_100L);
        link.setId(37L);
        link.setPaymentMethod(PaymentMethod.OWNER_PAPER_INVOICE);
        link.setPaymentProfile(null);
        link.setPaymentProfileCode("OWNER_PAPER_INVOICE");
        link.setPaymentProfileName("Бумажный счёт владельца");

        when(paymentLinkRepository.findByTokenWithOrder("paper-public")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.findByTokenForUpdate("paper-public")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(37L)).thenReturn(Optional.of(order));

        PublicPaymentLinkResponse response = service.publicLink("paper-public");

        assertEquals(PaymentProfile.PROVIDER_TBANK, response.provider());
        verify(paymentProfileService, never()).findByCode("OWNER_PAPER_INVOICE");
        verifyNoInteractions(tbankClient);
    }

    @Test
    void cancelRefundablePaymentCallsTbankCancelAndStoresRefundedStatus() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(40L, "ООО Возврат", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(1L);
        link.setOrder(order);
        link.setToken("token");
        link.setAmountKopecks(1000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.TEST_CONFIRMED);
        link.setTbankPaymentId("payment-1");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        link.setCreatedAt(LocalDateTime.now());
        link.setUpdatedAt(LocalDateTime.now());

        when(paymentLinkRepository.findByIdWithOrder(1L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(40L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(link));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class))).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "REFUNDED",
                "payment-1",
                "order-sbp",
                1000L,
                1000L,
                0L
        ));

        AdminPaymentLinkResponse response = service.cancel(1L);

        ArgumentCaptor<TbankCancelCommand> captor = ArgumentCaptor.forClass(TbankCancelCommand.class);
        ArgumentCaptor<TbankPaymentProfile> profileCaptor = ArgumentCaptor.forClass(TbankPaymentProfile.class);
        verify(tbankClient).cancel(profileCaptor.capture(), captor.capture());
        assertEquals(TbankPaymentProfile.PRIMARY_CODE, profileCaptor.getValue().code());
        assertEquals("payment-1", captor.getValue().paymentId());
        assertEquals(1000L, captor.getValue().amountKopecks());
        assertEquals(PaymentLinkStatus.REFUNDED, link.getStatus());
        assertNull(link.getBankCancelOriginStatus());
        assertEquals("REFUNDED", response.status());
        assertFalse(response.refundable());
        verify(paymentLinkRepository, times(2)).save(link);
        verify(contractorPaymentShadowService).reconcilePaymentLinkId(1L);
        InOrder ordered = inOrder(tbankClient, orderRepository, paymentLinkRepository);
        ordered.verify(orderRepository).findByIdForCounterUpdate(40L);
        ordered.verify(paymentLinkRepository).findByIdForUpdate(1L);
        ordered.verify(tbankClient).cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class));
        ordered.verify(orderRepository).findByIdForCounterUpdate(40L);
        ordered.verify(paymentLinkRepository).findByIdForUpdate(1L);
    }

    @Test
    void lateCancelRefundedResponseAdvancesConcurrentReversedWebhook() {
        PaymentLinkService service = service(properties());
        Order order = order(401L, "ООО Монотонный возврат", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(401L);
        link.setOrder(order);
        link.setToken("late-refund-after-reverse");
        link.setAmountKopecks(1000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setTbankPaymentId("payment-401");
        link.setTbankOrderId("order-401");
        link.setTbankTerminalKey("terminal");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(401L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(401L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(401L)).thenReturn(Optional.of(link));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenAnswer(invocation -> {
                    link.setStatus(PaymentLinkStatus.REVERSED);
                    link.setBankCancelNonce(null);
                    link.setBankCancelLeaseUntil(null);
                    link.setBankCancelOriginStatus(null);
                    link.setBankCancelOriginError(null);
                    return new TbankCancelResponse(
                            true,
                            "0",
                            null,
                            null,
                            "terminal",
                            "REFUNDED",
                            "payment-401",
                            "order-401",
                            1000L,
                            1000L,
                            0L
                    );
                });

        AdminPaymentLinkResponse response = service.cancel(401L);

        assertEquals(PaymentLinkStatus.REFUNDED, link.getStatus());
        assertEquals("REFUNDED", response.status());
    }

    @Test
    void lateCancelCanceledResponseAppliesDuringRecoveryWatch() {
        PaymentLinkService service = service(properties());
        Order order = order(402L, "ООО Поздний ответ отмены", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(402L);
        link.setOrder(order);
        link.setToken("late-canceled-during-watch");
        link.setAmountKopecks(1000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setLastError("prepaid_waiting_order_completion");
        link.setTbankPaymentId("payment-402");
        link.setTbankOrderId("order-402");
        link.setTbankTerminalKey("terminal");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(402L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(402L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(402L)).thenReturn(Optional.of(link));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenAnswer(invocation -> {
                    link.setStatus(PaymentLinkStatus.CONFIRMED);
                    link.setBankCancelNonce(null);
                    link.setBankCancelLeaseUntil(LocalDateTime.now().plusHours(24));
                    link.setBankCancelOriginStatus(PaymentLinkStatus.CONFIRMED);
                    link.setBankCancelOriginError("prepaid_waiting_order_completion");
                    return new TbankCancelResponse(
                            true,
                            "0",
                            null,
                            null,
                            "terminal",
                            "CANCELED",
                            "payment-402",
                            "order-402",
                            1000L,
                            1000L,
                            0L
                    );
                });

        AdminPaymentLinkResponse response = service.cancel(402L);

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertEquals("CANCELED", response.status());
        assertNull(link.getBankCancelOriginStatus());
        assertNull(link.getBankCancelOriginError());
    }

    @Test
    void cancelDoesNotApplyProviderResponseAfterPaymentBindingChanged() {
        TbankPaymentProperties properties = properties();
        PaymentLinkService service = service(properties);
        Order order = order(41L, "ООО Гонка возврата", BigDecimal.valueOf(10));
        PaymentLink snapshot = new PaymentLink();
        snapshot.setId(2L);
        snapshot.setOrder(order);
        snapshot.setToken("cancel-race");
        snapshot.setAmountKopecks(1000L);
        snapshot.setDescription("Оплата услуг");
        snapshot.setStatus(PaymentLinkStatus.CONFIRMED);
        snapshot.setTbankPaymentId("payment-old");
        snapshot.setExpiresAt(LocalDateTime.now().plusDays(1));

        PaymentLink current = new PaymentLink();
        current.setId(2L);
        current.setOrder(order);
        current.setToken("cancel-race");
        current.setAmountKopecks(1000L);
        current.setDescription("Оплата услуг");
        current.setStatus(PaymentLinkStatus.CONFIRMED);
        current.setTbankPaymentId("payment-new");
        current.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(2L)).thenReturn(Optional.of(snapshot));
        when(paymentLinkRepository.findByIdForUpdate(2L))
                .thenReturn(Optional.of(snapshot), Optional.of(current));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class))).thenReturn(new TbankCancelResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                "REFUNDED",
                "payment-old",
                "order-old",
                1000L,
                1000L,
                0L
        ));
        when(orderRepository.findByIdForCounterUpdate(41L)).thenReturn(Optional.of(order));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.cancel(2L)
        );

        assertEquals(409, conflict.getStatusCode().value());
        assertEquals(PaymentLinkStatus.CONFIRMED, current.getStatus());
        verify(paymentLinkRepository, never()).save(current);
    }

    @Test
    void cancelTimeoutLeavesDurableReconciliationQuarantine() {
        PaymentLinkService service = service(properties());
        Order order = order(42L, "ООО Неоднозначный возврат", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(3L);
        link.setOrder(order);
        link.setToken("cancel-timeout");
        link.setAmountKopecks(1000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setLastError("prepaid_waiting_order_completion");
        link.setTbankPaymentId("payment-timeout");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(3L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(42L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(link));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "provider timeout"));

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.cancel(3L)
        );

        assertEquals(502, failure.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNotNull(link.getBankCancelNonce());
        assertNotNull(link.getBankCancelLeaseUntil());
        assertTrue(link.getBankCancelLeaseUntil().isAfter(LocalDateTime.now()));
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertEquals("prepaid_waiting_order_completion", link.getBankCancelOriginError());
        assertTrue(link.getLastError().startsWith("bank_cancel_ambiguous:"));
        verify(paymentLinkRepository, times(2)).save(link);
    }

    @Test
    void cancelUnknownSuccessfulStatusNeverBecomesCanceled() {
        PaymentLinkService service = service(properties());
        Order order = order(43L, "ООО Неизвестный статус возврата", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(4L);
        link.setOrder(order);
        link.setToken("cancel-unknown");
        link.setAmountKopecks(1000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.TEST_CONFIRMED);
        link.setTbankPaymentId("payment-unknown");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findByIdWithOrder(4L)).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(43L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(link));
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class)))
                .thenReturn(new TbankCancelResponse(
                        true,
                        "0",
                        null,
                        null,
                        "terminal",
                        "PROCESSING_REFUND",
                        "payment-unknown",
                        null,
                        1000L,
                        1000L,
                        0L
                ));

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class,
                () -> service.cancel(4L)
        );

        assertEquals(502, failure.getStatusCode().value());
        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertNotEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertNotNull(link.getBankCancelNonce());
        assertNotNull(link.getBankCancelLeaseUntil());
        assertEquals(PaymentLinkStatus.TEST_CONFIRMED, link.getBankCancelOriginStatus());
        assertTrue(link.getLastError().startsWith("bank_cancel_ambiguous:"));
    }

    @Test
    void confirmedWebhookDuringActiveCancelLeaseKeepsQuarantine() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(450L, "ООО Возврат выполняется", BigDecimal.valueOf(100));
        PaymentLink link = cancelWatchLink(450L, order);
        link.setStatus(PaymentLinkStatus.NEEDS_RECONCILIATION);
        link.setBankCancelNonce("active-cancel-450");
        link.setBankCancelLeaseUntil(LocalDateTime.now().plusMinutes(4));
        link.setLastError("bank_cancel_ambiguous: timeout");

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("order-450")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(450L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(450L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(signedWebhook(signer, "order-450", "payment-450", "CONFIRMED", 10000L));

        assertEquals(PaymentLinkStatus.NEEDS_RECONCILIATION, link.getStatus());
        assertEquals("active-cancel-450", link.getBankCancelNonce());
        assertEquals(PaymentLinkStatus.CONFIRMED, link.getBankCancelOriginStatus());
        assertEquals("prepaid_waiting_order_completion", link.getBankCancelOriginError());
        assertTrue(link.getLastError().startsWith("bank_cancel_in_progress:"));
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void delayedCanceledWebhookDuringCancelWatchTransitionsToCanceled() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(451L, "ООО Поздняя отмена", BigDecimal.valueOf(100));
        PaymentLink link = cancelWatchLink(451L, order);
        link.setBankCancelLeaseUntil(LocalDateTime.now().plusHours(12));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("order-451")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(451L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(451L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(signedWebhook(signer, "order-451", "payment-451", "CANCELED", 10000L));

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        assertNull(link.getLastError());
        assertNull(link.getBankCancelNonce());
        assertNull(link.getBankCancelLeaseUntil());
        assertNull(link.getBankCancelOriginStatus());
        assertNull(link.getBankCancelOriginError());
        verify(orderTransactionService, never()).handlePaymentStatus(any(Order.class));
    }

    @Test
    void adminFailedFilterAndRejectedSummaryIncludeReconciliationQuarantine() {
        PaymentLinkService service = service(properties());
        when(paymentLinkRepository.findAdminPage(
                anyString(),
                any(),
                any(),
                any(),
                any(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyBoolean(),
                any()
        )).thenReturn(new PageImpl<>(List.of()));

        service.adminLinks(0, 25, "failed", null, null, null, "live");

        ArgumentCaptor<Collection<PaymentLinkStatus>> pageFailedStatuses = paymentStatusCollectionCaptor();
        verify(paymentLinkRepository).findAdminPage(
                eq("failed"),
                any(),
                any(),
                any(),
                any(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                pageFailedStatuses.capture(),
                anyCollection(),
                eq(false),
                any()
        );
        ArgumentCaptor<Collection<PaymentLinkStatus>> summaryFailedStatuses = paymentStatusCollectionCaptor();
        ArgumentCaptor<Collection<PaymentLinkStatus>> rejectedStatuses = paymentStatusCollectionCaptor();
        verify(paymentLinkRepository).summarizeAdminPage(
                eq("failed"),
                any(),
                any(),
                any(),
                any(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                summaryFailedStatuses.capture(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                rejectedStatuses.capture(),
                any(),
                any(),
                eq(false)
        );
        assertTrue(pageFailedStatuses.getValue().contains(PaymentLinkStatus.NEEDS_RECONCILIATION));
        assertTrue(summaryFailedStatuses.getValue().contains(PaymentLinkStatus.NEEDS_RECONCILIATION));
        assertTrue(rejectedStatuses.getValue().contains(PaymentLinkStatus.NEEDS_RECONCILIATION));
    }

    @Test
    void adminLinksDoesNotPerformPerRowTbankGetStateCalls() {
        TbankPaymentProperties properties = properties();
        properties.setEnabled(true);
        PaymentLinkService service = service(properties);
        Order order = order(50L, "ООО Синхронизация", BigDecimal.valueOf(900));
        PaymentProfile profile = profile(2L, TbankPaymentProfile.SECONDARY_CODE, "Второй магазин", "secondary-terminal");
        PaymentLink link = new PaymentLink();
        link.setId(5L);
        link.setOrder(order);
        link.setPaymentProfile(profile);
        link.setPaymentProfileCode(profile.getCode());
        link.setPaymentProfileName(profile.getName());
        link.setToken("token");
        link.setAmountKopecks(90000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.AUTHORIZED);
        link.setTbankPaymentId("payment-50");
        link.setTbankTerminalKey("secondary-terminal");
        link.setPayerEmail("CLIENT@EXAMPLE.RU");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(paymentLinkRepository.findAdminPage(
                anyString(),
                any(),
                any(),
                any(),
                any(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyBoolean(),
                any()
        )).thenReturn(new PageImpl<>(List.of(link)));
        when(paymentLinkRepository.summarizeAdminPage(
                anyString(),
                any(),
                any(),
                any(),
                any(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                anyCollection(),
                any(),
                any(),
                anyBoolean()
        )).thenReturn(new PaymentLinkAdminSummary(
                1L, 90000L, 1L, 0L, 1L, 0L, 0L, 1L, 0L, 0L, 0L, 0L
        ));
        AdminPaymentLinksPageResponse response = service.adminLinks(0, 100, "all", null, null, null, "live");

        assertEquals(PaymentLinkStatus.AUTHORIZED, link.getStatus());
        assertEquals("AUTHORIZED", response.items().get(0).status());
        assertEquals("UNKNOWN", response.items().get(0).clientChatPlatform());
        assertFalse(response.items().get(0).clientChatReady());
        assertEquals("ссылка на чат не указана", response.items().get(0).clientChatWarning());
        assertNull(link.getPaidAt());
        verify(tbankClient, never()).getState(any(), anyString());
        verify(paymentLinkRepository, never()).save(link);
    }

    @Test
    void restrictedOwnerAdminListUsesTheSameDurableTargetFilterForRowsAndSummary() {
        PaymentLinkService service = service(properties());
        when(contractorPaymentTargetAccessPolicy.excludePrivilegedTargets()).thenReturn(true);
        when(paymentLinkRepository.findAdminPage(
                anyString(), any(), any(), any(), any(),
                anyCollection(), anyCollection(), anyCollection(), anyCollection(), anyCollection(),
                eq(true), any()
        )).thenReturn(new PageImpl<>(List.of()));

        service.adminLinks(0, 25, "all", null, null, null, "live");

        verify(paymentLinkRepository).findAdminPage(
                anyString(), any(), any(), any(), any(),
                anyCollection(), anyCollection(), anyCollection(), anyCollection(), anyCollection(),
                eq(true), any()
        );
        verify(paymentLinkRepository).summarizeAdminPage(
                anyString(), any(), any(), any(), any(),
                anyCollection(), anyCollection(), anyCollection(), anyCollection(), anyCollection(),
                anyCollection(), anyCollection(), anyCollection(), any(), any(), eq(true)
        );
        verify(paymentLinkRepository, never()).expireManualLinks(anyCollection(), anyCollection(), any(), any(), any());
    }

    @Test
    void everyAdministrativeLinkMutationConcealsForbiddenContractorTargetBeforeReadingTheLink() {
        PaymentLinkService service = service(properties());
        ResponseStatusException concealed = new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Платежная ссылка не найдена"
        );
        doThrow(concealed).when(contractorPaymentTargetAccessPolicy).requireCanManagePaymentLink(901L);

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.cancel(901L)
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.confirmPaidByManualCardTransfer(
                        901L, true, true, 10_000L, "Выписка проверена", null, "owner", authentication
                )
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.releaseAmbiguousBankInit(901L, true, "Банк проверен", "owner")
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.confirmManual(901L, "owner")
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.confirmContractorPaymentSource(
                        901L,
                        10_000L,
                        LocalDateTime.now(),
                        "Проверена выписка",
                        "owner"
                )
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.closeManualAsUnpaid(
                        901L, true, true, "Перевода нет", "owner", authentication
                )
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.markManualReceipt(901L, "owner")
        ).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.markManualReceiptLegacyNotRequired(901L, "owner")
        ).getStatusCode());

        verify(contractorPaymentTargetAccessPolicy, times(8)).requireCanManagePaymentLink(901L);
        verifyNoInteractions(paymentLinkRepository);
    }

    @Test
    void globalArchivePolicyBlocksBothDryRunAndLiveRunBeforeCandidateLookup() {
        PaymentLinkService service = service(properties());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Доступ запрещён"))
                .when(contractorPaymentTargetAccessPolicy).requireCanManageAllPaymentLinks();

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                ResponseStatusException.class,
                () -> service.archiveClosedLinks(true, 10)
        ).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                ResponseStatusException.class,
                () -> service.archiveClosedLinks(false, 10)
        ).getStatusCode());

        verify(contractorPaymentTargetAccessPolicy, times(2)).requireCanManageAllPaymentLinks();
        verifyNoInteractions(paymentLinkArchiveService);
    }

    @Test
    void lateAuthorizedWebhookDoesNotDowngradeTestConfirmedPayment() {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(51L, "ООО Не откатываем", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(51L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o51-test");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.TEST_CONFIRMED);
        link.setPaidAt(LocalDateTime.now());
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o51-test");
        payload.put("Success", "true");
        payload.put("Status", "AUTHORIZED");
        payload.put("PaymentId", "12347");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o51-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(51L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(51L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.TEST_CONFIRMED, link.getStatus());
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void lateRejectedWebhookDoesNotDowngradeConfirmedPaymentAndLocksOrderBeforeLink() {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(52L, "ООО Терминальный платёж", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(52L);
        link.setOrder(order);
        link.setToken("token-52");
        link.setTbankOrderId("o52-test");
        link.setTbankPaymentId("payment-52");
        link.setTbankTerminalKey("terminal");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaidAt(LocalDateTime.now());
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o52-test");
        payload.put("Success", "false");
        payload.put("Status", "REJECTED");
        payload.put("PaymentId", "payment-52");
        payload.put("ErrorCode", "1051");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o52-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(52L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(52L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertNull(link.getLastError());
        InOrder ordered = inOrder(paymentLinkRepository, orderRepository);
        ordered.verify(paymentLinkRepository).findByTbankOrderIdWithOrder("o52-test");
        ordered.verify(orderRepository).findByIdForCounterUpdate(52L);
        ordered.verify(paymentLinkRepository).findByIdForUpdate(52L);
        verify(paymentLinkRepository).save(link);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEADLINE_EXPIRED", "UNKNOWN_PROVIDER_STATE"})
    void lateExpiredOrUnknownFailedWebhookDoesNotDowngradeConfirmedPayment(String incomingStatus) {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(520L, "ООО Защита терминального статуса", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(520L);
        link.setOrder(order);
        link.setToken("token-520");
        link.setTbankOrderId("o520-test");
        link.setTbankPaymentId("payment-520");
        link.setTbankTerminalKey("terminal");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaidAt(LocalDateTime.now());
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o520-test");
        payload.put("Success", "false");
        payload.put("Status", incomingStatus);
        payload.put("PaymentId", "payment-520");
        payload.put("ErrorCode", "999");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o520-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(520L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(520L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.CONFIRMED, link.getStatus());
        assertNull(link.getLastError());
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void webhookDoesNotApplyToPaymentLinkWhosePaymentBindingChangedBeforeLock() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(521L, "ООО Смена привязки", BigDecimal.valueOf(11.11));

        PaymentLink snapshot = new PaymentLink();
        snapshot.setId(521L);
        snapshot.setOrder(order);
        snapshot.setTbankOrderId("o521-test");
        snapshot.setTbankPaymentId("payment-old");
        snapshot.setAmountKopecks(1111L);
        snapshot.setStatus(PaymentLinkStatus.INITIATED);

        PaymentLink current = new PaymentLink();
        current.setId(521L);
        current.setOrder(order);
        current.setTbankOrderId("o521-test");
        current.setTbankPaymentId("payment-new");
        current.setAmountKopecks(1111L);
        current.setStatus(PaymentLinkStatus.INITIATED);

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o521-test");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "payment-old");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o521-test"))
                .thenReturn(Optional.of(snapshot));
        when(orderRepository.findByIdForCounterUpdate(521L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(521L)).thenReturn(Optional.of(current));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.INITIATED, current.getStatus());
        assertEquals("payment-new", current.getTbankPaymentId());
        verify(paymentLinkRepository, never()).save(current);
        verify(orderTransactionService, never()).handlePaymentStatus(order);
    }

    @Test
    void refundedWebhookRemainsAllowedAfterConfirmedPayment() {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        CommonInvoicePaymentOperations commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        PaymentLinkService service = service(properties, signer, commonBillingService);
        Order order = order(53L, "ООО Возврат после оплаты", BigDecimal.valueOf(11.11));
        PaymentLink link = new PaymentLink();
        link.setId(53L);
        link.setOrder(order);
        link.setToken("token-53");
        link.setTbankOrderId("o53-test");
        link.setTbankPaymentId("payment-53");
        link.setTbankTerminalKey("terminal");
        link.setAmountKopecks(1111L);
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setPaidAt(LocalDateTime.now());
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o53-test");
        payload.put("Success", "true");
        payload.put("Status", "REFUNDED");
        payload.put("PaymentId", "payment-53");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1111");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o53-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(53L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(53L)).thenReturn(Optional.of(link));

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.handleTbankWebhook(payload);

            assertEquals(PaymentLinkStatus.REFUNDED, link.getStatus());
            assertEquals("REFUNDED", link.getProviderTerminalStatus());
            verify(paymentLinkRepository).save(link);
            verify(commonBillingService, never()).applyStandalonePaymentReversal(
                    any(), any(), any()
            );

            List<org.springframework.transaction.support.TransactionSynchronization> synchronizations =
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertEquals(2, synchronizations.size());
            synchronizations.forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);

            verify(commonBillingService).applyStandalonePaymentReversal(
                    53L,
                    53L,
                    PaymentLinkStatus.REFUNDED
            );
            verify(contractorPaymentShadowService).reconcilePaymentLinkId(53L);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void confirmedWebhookWithStaleAmountDoesNotMarkOrderPaid() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(60L, "ООО Старая сумма", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(60L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o60-test");
        link.setAmountKopecks(1000L);
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o60-test");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "12360");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1000");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o60-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(60L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(60L)).thenReturn(Optional.of(link));
        when(badReviewTaskService.getSummaryForOrder(60L))
                .thenReturn(new BadReviewTaskSummary(1, 0, 1, 0, BigDecimal.valueOf(5), BigDecimal.ZERO));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.AMOUNT_MISMATCH, link.getStatus());
        assertEquals(1000L, link.getConfirmedAmountKopecks());
        assertTrue(link.getLastError().contains("устаревшей сумме"));
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentLinkRepository).save(link);
    }

    @Test
    void confirmedWebhookForRetiredLinkDoesNotMarkOrderPaidAgain() throws Exception {
        TbankPaymentProperties properties = properties();
        properties.setTerminalKey("terminal");
        properties.setPassword("password");
        TbankTokenSigner signer = new TbankTokenSigner();
        PaymentLinkService service = service(properties, signer);
        Order order = order(61L, "ООО Закрытая ссылка", BigDecimal.valueOf(10));
        PaymentLink link = new PaymentLink();
        link.setId(61L);
        link.setOrder(order);
        link.setToken("token");
        link.setTbankOrderId("o61-test");
        link.setAmountKopecks(1000L);
        link.setStatus(PaymentLinkStatus.CANCELED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", "o61-test");
        payload.put("Success", "true");
        payload.put("Status", "CONFIRMED");
        payload.put("PaymentId", "12361");
        payload.put("ErrorCode", "0");
        payload.put("Amount", "1000");
        payload.put("Token", signer.sign(payload, "password"));

        when(paymentLinkRepository.findByTbankOrderIdWithOrder("o61-test")).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(61L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(link));

        service.handleTbankWebhook(payload);

        assertEquals(PaymentLinkStatus.AMOUNT_MISMATCH, link.getStatus());
        assertEquals(1000L, link.getConfirmedAmountKopecks());
        assertTrue(link.getLastError().contains("закрытой ссылке"));
        verify(orderTransactionService, never()).handlePaymentStatus(order);
        verify(paymentLinkRepository).save(link);
    }

    private PaymentLink cancelWatchLink(Long id, Order order) {
        PaymentLink link = new PaymentLink();
        link.setId(id);
        link.setOrder(order);
        link.setToken("cancel-watch-" + id);
        link.setAmountKopecks(10000L);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setLastError("prepaid_waiting_order_completion");
        link.setTbankPaymentId("payment-" + id);
        link.setTbankOrderId("order-" + id);
        link.setTbankTerminalKey("terminal");
        link.setBankCancelOriginStatus(PaymentLinkStatus.CONFIRMED);
        link.setBankCancelOriginError("prepaid_waiting_order_completion");
        link.setExpiresAt(LocalDateTime.now().plusDays(1));
        return link;
    }

    @Test
    void knownUnsentCompensationCancelsOnlyExactPristineFreshSourceAndReleasesAllocation() {
        PaymentLinkService service = service(properties());
        Order order = new Order();
        order.setId(601L);
        PaymentLink link = payableLink(order, "fresh-unsent", 10_000L);
        link.setContractorAllocationId(77L);
        when(orderRepository.findByIdForCounterUpdate(601L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByTokenForUpdate("fresh-unsent")).thenReturn(Optional.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);

        assertTrue(service.cancelFreshUnsentPreparationAuthorized("fresh-unsent", 601L, authentication));

        assertEquals(PaymentLinkStatus.CANCELED, link.getStatus());
        verify(managerAccessService).requireOrderAccess(601L, authentication);
        verify(contractorPaymentLiveRoutingService).releaseClosedPaymentLink(link);
    }

    @Test
    void knownUnsentCompensationRetainsSourceWithDeliveryOrPaymentEvidence() {
        PaymentLinkService service = service(properties());
        Order order = new Order();
        order.setId(602L);
        PaymentLink link = payableLink(order, "reported-source", 10_000L);
        link.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        link.setContractorAllocationId(78L);
        when(orderRepository.findByIdForCounterUpdate(602L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByTokenForUpdate("reported-source")).thenReturn(Optional.of(link));

        assertFalse(service.cancelFreshUnsentPreparationAuthorized("reported-source", 602L, authentication));

        assertEquals(PaymentLinkStatus.MANUAL_REPORTED, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);
        verify(contractorPaymentLiveRoutingService, never()).releaseClosedPaymentLink(link);
    }

    @Test
    void payableChangePreservesAnIssuedPaperInvoiceUntilItIsWithdrawn() {
        PaymentLinkService service = service(properties());
        Order order = order(603L, "Бумажный счёт", BigDecimal.valueOf(7400));
        PaymentLink link = payableLink(order, "issued-paper", 740000L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.OWNER_PAPER_INVOICE);
        link.setPaperInvoiceIssuedAt(LocalDateTime.now());
        when(orderRepository.findByIdForCounterUpdate(603L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(603L)).thenReturn(List.of(link));

        var refusal = assertThrows(ResponseStatusException.class,
                () -> service.retireOpenLinksBeforePayableChange(603L, "Отмена выполненной задачи"));
        assertEquals(HttpStatus.CONFLICT, refusal.getStatusCode());
        assertEquals(PaymentLinkStatus.WAITING_MANUAL_PAYMENT, link.getStatus());
        verify(paymentLinkRepository, never()).save(link);
        verify(contractorPaymentLiveRoutingService, never()).releaseClosedPaymentLink(link);
    }

    @Test
    void payableChangeExpiresUnstartedManualTaskLinkAndReleasesItsTaskReservation() {
        PaymentLinkService service = service(properties());
        Order order = order(603L, "ООО Пересчет задания", BigDecimal.valueOf(3400));
        PaymentLink link = payableLink(order, "manual-task-payable-change", 340_000L);
        link.setId(6031L);
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.MANUAL_TASK);
        link.setContractorAllocationId(79L);
        when(orderRepository.findByIdForCounterUpdate(603L)).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByOrderIdForUpdate(603L)).thenReturn(List.of(link));
        when(paymentLinkRepository.save(link)).thenReturn(link);

        assertEquals(1, service.retireOpenLinksBeforePayableChange(
                603L,
                "Плохая работа удалена из счета"
        ));

        assertEquals(PaymentLinkStatus.EXPIRED, link.getStatus());
        assertEquals("Плохая работа удалена из счета", link.getLastError());
        InOrder releaseOrder = inOrder(
                taskReceiptIntegrationService,
                paymentLinkRepository,
                contractorPaymentLiveRoutingService
        );
        releaseOrder.verify(taskReceiptIntegrationService).release(link, "Плохая работа удалена из счета");
        releaseOrder.verify(paymentLinkRepository).save(link);
        releaseOrder.verify(contractorPaymentLiveRoutingService).releaseClosedPaymentLink(link);
    }

    private PaymentLink payableLink(Order order, String token, long amountKopecks) {
        PaymentLink link = new PaymentLink();
        link.setOrder(order);
        link.setToken(token);
        link.setAmountKopecks(amountKopecks);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setExpiresAt(LocalDateTime.now().plusDays(90));
        return link;
    }

    private PaymentLink contractorManualLink(
            Long id,
            Order order,
            long amountKopecks,
            PaymentLinkStatus status,
            Long allocationId
    ) {
        PaymentLink link = payableLink(order, "contractor-source-" + id, amountKopecks);
        link.setId(id);
        link.setStatus(status);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setManualPaymentType(ManualPaymentType.MOBILE_BANK);
        link.setManualSource(ManualPaymentSource.CONTRACTOR_PAYMENT_PROFILE);
        link.setContractorAllocationId(allocationId);
        return link;
    }

    private void stubTbankCancelAccepted() {
        when(tbankClient.cancel(any(TbankPaymentProfile.class), any(TbankCancelCommand.class))).thenAnswer(invocation -> {
            TbankCancelCommand command = invocation.getArgument(1);
            return new TbankCancelResponse(true, "0", null, null, "terminal", "CANCELED",
                    command.paymentId(), null, command.amountKopecks(), command.amountKopecks(), 0L);
        });
    }

    private void stubEmployeeTransferAccounting() {
        org.mockito.Mockito.lenient().when(actualPaymentAttributionService.actualRecipientAccountingEnabled()).thenReturn(true);
        org.mockito.Mockito.lenient().doAnswer(call -> {
            PaymentLink source = call.getArgument(1);
            source.setManualActualRecipientFrozenAt(LocalDateTime.now());
            source.setManualActualRecipientType(ContractorRecipientType.SPECIALIST);
            source.setManualActualRecipientProfileId(7L);
            source.setManualActualCashDestinationKind(ContractorCashDestinationKind.CONTRACTOR_PROFILE);
            source.setManualActualReason(call.getArgument(5));
            source.setManualActualActor(call.getArgument(7));
            return null;
        }).when(actualPaymentAttributionService).freezePaymentLinkRecipientIntent(any(), any(), eq("PROFILE:7"),
                eq(ContractorRecipientType.SPECIALIST), eq(7L), anyString(), any(), anyString());
    }

    private void stubManualCardRecipients(
            Order order, PaymentLink link, ManualCardPaymentRecipientResponse recipient) {
        when(actualPaymentAttributionService.manualCardPaymentContext(order, link))
                .thenReturn(new ManualCardPaymentContextResponse(
                        order.getId(), link.getAmountKopecks(), recipient, List.of(recipient),
                        null, false, null, null, null));
    }

    private PaymentLink initiatedBankLink(Long id, Order order, long amountKopecks) {
        PaymentLink link = new PaymentLink();
        link.setId(id);
        link.setOrder(order);
        link.setToken("manual-card-" + id);
        link.setAmountKopecks(amountKopecks);
        link.setDescription("Оплата услуг");
        link.setStatus(PaymentLinkStatus.INITIATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setTbankPaymentId("payment-" + id);
        link.setTbankOrderId("order-" + id);
        link.setTbankTerminalKey("terminal");
        link.setExpiresAt(LocalDateTime.now().plusDays(30));
        link.setCreatedAt(LocalDateTime.now().minusDays(1));
        link.setUpdatedAt(LocalDateTime.now().minusMinutes(10));
        return link;
    }

    private PaymentLink copyBankLink(PaymentLink source) {
        PaymentLink copy = new PaymentLink();
        copy.setId(source.getId());
        copy.setRowVersion(source.getRowVersion());
        copy.setOrder(source.getOrder());
        copy.setToken(source.getToken());
        copy.setAmountKopecks(source.getAmountKopecks());
        copy.setConfirmedAmountKopecks(source.getConfirmedAmountKopecks());
        copy.setDescription(source.getDescription());
        copy.setStatus(source.getStatus());
        copy.setPaymentMethod(source.getPaymentMethod());
        copy.setPaymentProfile(source.getPaymentProfile());
        copy.setPaymentProfileCode(source.getPaymentProfileCode());
        copy.setPaymentProfileName(source.getPaymentProfileName());
        copy.setTbankPaymentId(source.getTbankPaymentId());
        copy.setTbankOrderId(source.getTbankOrderId());
        copy.setTbankTerminalKey(source.getTbankTerminalKey());
        copy.setProviderTerminalStatus(source.getProviderTerminalStatus());
        copy.setLastError(source.getLastError());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        copy.setBankReconciliationAttemptedAt(source.getBankReconciliationAttemptedAt());
        copy.setBankInitNonce(source.getBankInitNonce());
        copy.setBankInitLeaseUntil(source.getBankInitLeaseUntil());
        copy.setExpiresAt(source.getExpiresAt());
        copy.setInitiatedAt(source.getInitiatedAt());
        copy.setPaidAt(source.getPaidAt());
        return copy;
    }

    private TbankGetStateResponse tbankState(
            String status,
            String paymentId,
            String orderId,
            long amountKopecks
    ) {
        return new TbankGetStateResponse(
                true,
                "0",
                null,
                null,
                "terminal",
                status,
                paymentId,
                orderId,
                amountKopecks
        );
    }

    private Map<String, String> signedWebhook(
            TbankTokenSigner signer,
            String orderId,
            String paymentId,
            String status,
            long amountKopecks
    ) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("TerminalKey", "terminal");
        payload.put("OrderId", orderId);
        payload.put("Success", "true");
        payload.put("Status", status);
        payload.put("PaymentId", paymentId);
        payload.put("ErrorCode", "0");
        payload.put("Amount", Long.toString(amountKopecks));
        payload.put("Token", signer.sign(payload, "password"));
        return payload;
    }

    private OwnerManualCardPaymentApproval legacyOwnerApproval(Long id, Order order, PaymentLink link,
                                                                  String reason, String recipientKey) {
        OwnerManualCardPaymentApproval approval = new OwnerManualCardPaymentApproval();
        approval.setId(id);
        approval.setOrderId(order.getId());
        approval.setPaymentLinkId(link.getId());
        approval.setAmountKopecks(link.getAmountKopecks());
        approval.setRecipientType(ContractorRecipientType.OWNER);
        approval.setRecipientKey(recipientKey);
        approval.setReason(reason);
        approval.setReceiptUrl("");
        approval.setRequestedBy("manager@example.ru");
        approval.setRequestedAt(LocalDateTime.now().minusDays(1));
        approval.setCallbackTokenHash("legacy-issued-button");
        approval.setStatus(OwnerManualCardPaymentApprovalStatus.PENDING);
        return approval;
    }

    private void stubImmediateReview(Order order, PaymentLink link, ContractorRecipientType type,
                                     Long profileId, String recipientKey, String reason) {
        SpecialistManualPaymentReview review = new SpecialistManualPaymentReview();
        review.setId(9_370L);
        review.setOrderId(order.getId());
        review.setPaymentLinkId(link.getId());
        when(specialistManualPaymentReviewService.requestRecipient(order.getId(), link.getId(),
                link.getAmountKopecks(), type.name(), profileId, recipientKey, reason, "",
                "manager@example.ru", authentication)).thenReturn(review);
        when(specialistManualPaymentReviewService.result(review)).thenReturn(
                ManagerManualCardPaymentResultResponse.completed(order.getId(), link.getId()));
    }

    private PaymentLinkService service(TbankPaymentProperties properties) {
        return service(properties, new TbankTokenSigner());
    }

    private PaymentLinkService service(TbankPaymentProperties properties, TbankTokenSigner signer) {
        return service(properties, signer, null);
    }

    private PaymentLinkService service(
            TbankPaymentProperties properties,
            TbankTokenSigner signer,
            CommonInvoicePaymentOperations commonBillingService
    ) {
        return service(
                properties,
                signer,
                commonBillingService,
                new PaymentLinkTransactionExecutor()
        );
    }

    private PaymentLinkService service(
            TbankPaymentProperties properties,
            TbankTokenSigner signer,
            CommonInvoicePaymentOperations commonBillingService,
            PaymentLinkTransactionExecutor transactionExecutor
    ) {
        if (commonBillingService == null) commonBillingService = org.mockito.Mockito.mock(CommonInvoicePaymentOperations.class);
        var observations = new com.hunt.otziv.payments.service.PaymentBankObservationService(runtimeSettingsService,
                paymentProfileService, tbankClient, tochkaPaymentProfileResolver, tochkaClient, tochkaPaymentOperationMapper);
        var routes = new com.hunt.otziv.payments.service.CommonInvoiceRouteSelector(observations, paymentLinkRepository,
                runtimeSettingsService, paymentProfileService, tochkaPaymentProfileResolver, manualPaymentTaskService,
                taskReceiptIntegrationService, contractorPaymentLiveRoutingService, actualPaymentAttributionService);
        var amounts = new com.hunt.otziv.payments.service.PaymentLinkAmountPolicy(badReviewTaskService);
        var presenter = new com.hunt.otziv.payments.service.PaymentLinkPresenter(
                routes, observations, properties, runtimeSettingsService, paymentProfileService,
                tochkaPaymentProfileResolver, appSettingService, amounts);
        var cancellation = new com.hunt.otziv.payments.service.PaymentLinkCancellationWorkflow(
                presenter, routes, observations, paymentLinkRepository, orderRepository, tbankClient,
                tochkaPaymentProfileResolver, tochkaClient, contractorPaymentShadowService,
                paymentLinkReturnOutboxService, contractorPaymentTargetAccessPolicy, transactionExecutor);
        var settlement = new com.hunt.otziv.payments.service.PaymentLinkSettlementService(
                amounts, cancellation, presenter, routes, paymentLinkRepository, orderRepository,
                reviewRecoveryGateService, orderTransactionService, paymentCheckService,
                runtimeSettingsService, paymentProfileService, tochkaPaymentProfileResolver,
                paymentSuccessNotificationDeliveryService, paymentInvoiceRetryScheduler,
                commonBillingService, paymentLinkReturnOutboxService, transactionExecutor);
        var lifecycle = new com.hunt.otziv.payments.service.PaymentLinkLifecycleService(
                amounts, presenter, paymentLinkRepository, taskReceiptIntegrationService, orderPaymentIntegrityService);
        var manualConfirmation = new com.hunt.otziv.payments.service.ManualPaymentConfirmationWorkflow(
                amounts, settlement, lifecycle, cancellation, presenter, routes, paymentLinkRepository, orderRepository,
                manualPaymentRecipientTelegramNotificationService, manualPaymentTaskService,
                taskReceiptIntegrationService, managerAccessService, contractorPaymentLiveRoutingService,
                actualPaymentAttributionService, contractorPaymentTargetAccessPolicy, transactionExecutor,
                org.mockito.Mockito.mock(com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard.class));
        var initializationState = new com.hunt.otziv.payments.service.BankInitializationStateService(
                lifecycle, presenter, routes, paymentLinkRepository);
        var preparation = new com.hunt.otziv.payments.service.PaymentLinkPreparationWorkflow(
                amounts, lifecycle, initializationState, presenter, routes, observations,
                paymentLinkRepository, orderRepository, properties, runtimeSettingsService, paymentProfileService,
                taskReceiptIntegrationService, manualPaymentTaskRepository, commonBillingService,
                orderPaymentIntegrityService, managerAccessService, contractorPaymentLiveRoutingService,
                contractorPaymentShadowService, contractorPaymentRuntimeSwitch, actualPaymentAttributionService,
                paymentIssueReminderService, transactionExecutor,
                org.mockito.Mockito.mock(com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard.class));
        var publicResolution = new com.hunt.otziv.payments.service.PublicPaymentLinkResolutionService(
                lifecycle, preparation, presenter, paymentLinkRepository, runtimeSettingsService);
        var initialization = new com.hunt.otziv.payments.service.PaymentLinkInitializationWorkflow(
                settlement, lifecycle, initializationState, preparation, publicResolution, cancellation,
                presenter, routes, observations, paymentLinkRepository, orderRepository, properties,
                paymentProfileService, tbankClient, tochkaPaymentProfileResolver, tochkaClient,
                tochkaPaymentOperationMapper, orderPaymentIntegrityService, paymentLinkReturnOutboxService,
                contractorPaymentTargetAccessPolicy, transactionExecutor,
                new com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard(paymentReviews));
        var manualRoutePolicy = new com.hunt.otziv.payments.service.ManualCardRoutePolicy(
                lifecycle, manualConfirmation, presenter, contractorPaymentRuntimeSwitch, actualPaymentAttributionService);
        var observationApplication = new com.hunt.otziv.payments.service.BankObservationApplicationService(
                settlement, lifecycle, cancellation, presenter, routes, observations, paymentLinkRepository,
                tochkaPaymentProfileResolver, paymentLinkReturnOutboxService);
        var manualCardPayments = new com.hunt.otziv.payments.service.ManualCardPaymentWorkflow(
                amounts, settlement, lifecycle, manualConfirmation, preparation, manualRoutePolicy, observationApplication,
                presenter, routes, observations, paymentLinkRepository, orderRepository, properties,
                new com.hunt.otziv.payments.service.RecipientBankObservationService(paymentProfileService,
                        runtimeSettingsService, tbankClient, tochkaClient, tochkaPaymentProfileResolver, tochkaPaymentOperationMapper),
                manualPaymentRecipientTelegramNotificationService, manualPaymentTaskService,
                taskReceiptIntegrationService, paymentInvoiceRetryScheduler, orderPaymentIntegrityService,
                managerAccessService, actualPaymentAttributionService, contractorPaymentTargetAccessPolicy,
                transactionExecutor,
                org.mockito.Mockito.mock(com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard.class));
        var ownerApproval = new com.hunt.otziv.payments.service.OwnerManualCardApprovalWorkflow(
                lifecycle, preparation, manualRoutePolicy, manualCardPayments, presenter, routes,
                paymentLinkRepository, orderRepository, managerAccessService, manualCardPaymentReviewNotificationService,
                ownerManualCardPaymentApprovalRepository,
                specialistManualPaymentReviewService,
                org.mockito.Mockito.mock(com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard.class),
                reviewSettlement, transactionExecutor);
        var bankPaymentReconciliation = new com.hunt.otziv.payments.service.BankPaymentReconciliationWorkflow(
                settlement, lifecycle, initializationState, observationApplication, cancellation, presenter, routes,
                observations, paymentLinkRepository, orderRepository, paymentProfileService,
                tochkaPaymentProfileResolver, tochkaPaymentOperationMapper, tochkaWebhookJwtVerifier,
                signer, commonBillingService, transactionExecutor);
        var orderPaymentLinks = new com.hunt.otziv.payments.service.OrderPaymentLinkWorkflow(
                amounts, lifecycle, preparation, observationApplication, presenter, routes, observations,
                paymentLinkRepository, orderRepository, taskReceiptIntegrationService,
                contractorPaymentLiveRoutingService, transactionExecutor,
                org.mockito.Mockito.mock(com.hunt.otziv.payments.service.SpecialistManualPaymentReviewGuard.class));
        var publicPaymentPages = new com.hunt.otziv.payments.service.PublicPaymentPageWorkflow(
                lifecycle, manualConfirmation, initializationState, publicResolution, observationApplication,
                cancellation, presenter, routes, observations, paymentLinkRepository, orderRepository,
                paymentProfileService, tbankClient, contractorPaymentLiveRoutingService, transactionExecutor);
        var paymentRouteReplacement = new com.hunt.otziv.payments.service.PaymentRouteReplacementWorkflow(
                amounts, lifecycle, preparation, presenter, routes, observations, paymentLinkRepository,
                orderRepository, paymentProfileService, taskReceiptIntegrationService, orderPaymentIntegrityService,
                managerAccessService, contractorPaymentLiveRoutingService, actualPaymentAttributionService,
                paymentInvoiceRetryScheduler);
        // The recorded chat is not part of these scenarios: every card transfer has an unknown file history.
        var paymentReceipts = new com.hunt.otziv.payments.service.PaymentReceiptPresenter(periods -> periods.stream()
                .map(period -> com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Check.unknown())
                .toList(), presenter);
        var paymentAdminBoard = new com.hunt.otziv.payments.service.PaymentLinkAdminBoardWorkflow(
                preparation, presenter, paymentReceipts, paymentLinkRepository, paymentLinkArchiveService,
                contractorPaymentTargetAccessPolicy);
        return new PaymentLinkService(
                amounts, settlement, manualConfirmation, preparation, initialization, manualCardPayments,
                ownerApproval, bankPaymentReconciliation, orderPaymentLinks, publicPaymentPages,
                paymentRouteReplacement, paymentAdminBoard, cancellation, presenter, routes,
                paymentLinkArchiveService,
                contractorPaymentTargetAccessPolicy
        );
    }

    private Optional<OwnerManualCardPaymentApprovalRepository.ApprovalBinding> approvalBinding(
            OwnerManualCardPaymentApproval approval
    ) {
        if (approval == null) return Optional.empty();
        Long orderId = approval.getOrderId();
        Long paymentLinkId = approval.getPaymentLinkId();
        String callbackTokenHash = approval.getCallbackTokenHash();
        return Optional.of(new OwnerManualCardPaymentApprovalRepository.ApprovalBinding() {
            public Long getOrderId() { return orderId; }
            public Long getPaymentLinkId() { return paymentLinkId; }
            public String getCallbackTokenHash() { return callbackTokenHash; }
        });
    }

    private TbankPaymentProperties properties() {
        TbankPaymentProperties properties = new TbankPaymentProperties();
        properties.setPublicBaseUrl("https://example.ru");
        PaymentProfile defaultProfile = profile(1L, TbankPaymentProfile.PRIMARY_CODE, "Основной магазин", "terminal");
        java.util.concurrent.atomic.AtomicLong savedLinkId = new java.util.concurrent.atomic.AtomicLong(900_000L);
        org.mockito.Mockito.lenient().when(paymentLinkRepository.saveAndFlush(any(PaymentLink.class)))
                .thenAnswer(invocation -> {
                    PaymentLink saved = invocation.getArgument(0);
                    if (saved.getId() == null) {
                        saved.setId(savedLinkId.getAndIncrement());
                    }
                    paymentLinkRepository.save(saved);
                    return saved;
                });
        org.mockito.Mockito.lenient().when(runtimeSettingsService.runtimeMode()).thenReturn(TbankRuntimeMode.TEST);
        org.mockito.Mockito.lenient().when(runtimeSettingsService.isTbankEnabled()).thenAnswer(invocation -> properties.isEnabled());
        org.mockito.Mockito.lenient().when(runtimeSettingsService.isPaymentLinksEnabled()).thenAnswer(invocation -> properties.isPaymentLinksEnabled());
        org.mockito.Mockito.lenient().when(runtimeSettingsService.isManagerUiEnabled()).thenAnswer(invocation -> properties.isManagerUiEnabled());
        org.mockito.Mockito.lenient().when(runtimeSettingsService.isApplyConfirmedPayments()).thenAnswer(invocation -> properties.isApplyConfirmedPayments());
        org.mockito.Mockito.lenient().when(paymentProfileService.selectForManager(any())).thenReturn(defaultProfile);
        org.mockito.Mockito.lenient().when(paymentProfileService.selectForManagerForNewRoute(any()))
                .thenReturn(defaultProfile);
        org.mockito.Mockito.lenient().when(paymentProfileService.lockManagerForRouting(any(Manager.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        org.mockito.Mockito.lenient().when(paymentProfileService.lockForRouting(any())).thenAnswer(invocation -> invocation.getArgument(0));
        org.mockito.Mockito.lenient().when(paymentProfileService.provider(any(PaymentProfile.class)))
                .thenAnswer(invocation -> invocation.getArgument(0, PaymentProfile.class).normalizedProvider());
        org.mockito.Mockito.lenient().when(paymentProfileService.isTochkaProvider(any(PaymentProfile.class)))
                .thenAnswer(invocation -> PaymentProfile.PROVIDER_TOCHKA.equals(
                        invocation.getArgument(0, PaymentProfile.class).normalizedProvider()
                ));
        org.mockito.Mockito.lenient().when(manualPaymentTaskService.findRoutableTask(
                        any(),
                        any(),
                        org.mockito.ArgumentMatchers.anyLong(),
                        org.mockito.ArgumentMatchers.any()
                ))
                .thenReturn(Optional.empty());
        org.mockito.Mockito.lenient().when(paymentProfileService.findByTerminalKey("terminal")).thenReturn(Optional.of(defaultProfile));
        org.mockito.Mockito.lenient().when(paymentProfileService.findByCode(TbankPaymentProfile.PRIMARY_CODE)).thenReturn(Optional.of(defaultProfile));
        org.mockito.Mockito.lenient().when(paymentProfileService.toRuntime(defaultProfile)).thenReturn(new TbankPaymentProfile(
                1L,
                TbankPaymentProfile.PRIMARY_CODE,
                "Основной магазин",
                true,
                "terminal",
                "password",
                true
        ));
        org.mockito.Mockito.lenient().when(paymentProfileService.toRuntimeForTerminal(defaultProfile, "terminal")).thenReturn(new TbankPaymentProfile(
                1L,
                TbankPaymentProfile.PRIMARY_CODE,
                "Основной магазин",
                true,
                "terminal",
                "password",
                true
        ));
        org.mockito.Mockito.lenient().when(paymentProfileService.isTestTerminal("terminal")).thenReturn(true);
        org.mockito.Mockito.lenient().when(appSettingService.getString(anyString(), anyString()))
                .thenAnswer(invocation -> invocation.getArgument(1));
        org.mockito.Mockito.lenient().doAnswer(invocation -> {
            PaymentLink link = invocation.getArgument(0);
            LocalDateTime preparedAt = invocation.getArgument(1);
            if (link == null || link.getOrder() == null) {
                return null;
            }
            Order order = link.getOrder();
            String generation = "live-generation-" + (link.getId() == null ? "new" : link.getId());
            link.setShadowRouteGeneration(generation);
            link.setShadowRouteOrderId(order.getId());
            link.setShadowRouteAmountKopecks(link.getAmountKopecks());
            link.setShadowRoutePreparedAt(preparedAt == null ? LocalDateTime.now() : preparedAt);
            link.setShadowRouteCompanyRoutingAllowed(order.getCompany() != null
                    && order.getCompany().isContractorPaymentRoutingEnabled());
            var worker = order.getWorker();
            link.setShadowRouteWorkerId(worker == null ? null : worker.getId());
            link.setShadowRouteWorkerUserId(worker == null || worker.getUser() == null
                    ? null
                    : worker.getUser().getId());
            Manager manager = order.getManager();
            if (manager == null && order.getCompany() != null) {
                manager = order.getCompany().getManager();
            }
            link.setShadowRouteManagerId(manager == null ? null : manager.getId());
            link.setShadowRouteManagerUserId(manager == null || manager.getUser() == null
                    ? null
                    : manager.getUser().getId());
            return generation;
        }).when(contractorPaymentShadowService).prepareLivePaymentLinkSource(
                any(PaymentLink.class),
                any(LocalDateTime.class)
        );
        return properties;
    }

    private Order order(Long id, String companyTitle, BigDecimal sum) {
        Company company = new Company();
        company.setTitle(companyTitle);

        Order order = new Order();
        order.setId(id);
        order.setCompany(company);
        order.setSum(sum);
        Manager manager = manager("manager-" + id);
        manager.setId(id);
        order.setManager(manager);
        return order;
    }

    private Manager manager(String username) {
        User user = new User();
        user.setUsername(username);
        user.setActive(true);
        Role managerRole = new Role();
        managerRole.setName("ROLE_MANAGER");
        user.setRoles(new java.util.ArrayList<>(List.of(managerRole)));

        Manager manager = new Manager();
        manager.setUser(user);
        return manager;
    }

    private PaymentProfile profile(Long id, String code, String name, String terminalKey) {
        PaymentProfile profile = new PaymentProfile();
        profile.setId(id);
        profile.setCode(code);
        profile.setName(name);
        profile.setProvider(PaymentProfile.PROVIDER_TBANK);
        profile.setTerminalKey(terminalKey);
        profile.setPasswordEnvKey("OTZIV_PAYMENTS_TBANK_PASSWORD");
        profile.setEnabled(true);
        profile.setDefaultProfile(TbankPaymentProfile.PRIMARY_CODE.equals(code));
        profile.setTestMode(true);
        return profile;
    }

    private PaymentProfile tochkaEntityProfile(Long id) {
        PaymentProfile profile = profile(id, "tochka-primary", "Точка Банк", "");
        profile.setProvider(PaymentProfile.PROVIDER_TOCHKA);
        return profile;
    }

    private TochkaPaymentProfile tochkaRuntimeProfile() {
        return tochkaRuntimeProfile(true, false);
    }

    private TochkaPaymentProfile tochkaRuntimeProfile(boolean enabled, boolean testMode) {
        return tochkaRuntimeProfile(
                enabled,
                testMode,
                List.of(TochkaPaymentMode.CARD, TochkaPaymentMode.SBP)
        );
    }

    private TochkaPaymentProfile tochkaRuntimeProfile(
            boolean enabled,
            boolean testMode,
            List<TochkaPaymentMode> paymentModes
    ) {
        return new TochkaPaymentProfile(
                31L,
                "tochka-primary",
                "Точка Банк",
                enabled,
                "123456789",
                "200000000043325",
                "jwt-token-not-logged",
                "cloudKassir",
                testMode,
                TochkaTaxSystemCode.USN_INCOME,
                TochkaVatType.NONE,
                TochkaPaymentMethod.FULL_PAYMENT,
                TochkaPaymentObject.SERVICE,
                "шт.",
                "Репутационное сопровождение компании в сети Интернет",
                paymentModes,
                Duration.ofDays(7)
        );
    }

    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"SBP_QR", "BANK_FORM"})
    void failedUncreditedManualHandoffKeepsOriginalOwnerBankPaymentUsable(PaymentMethod method) {
        PaymentLinkService service = service(properties());
        Order order = order(27_145L, "Цыганаш", BigDecimal.valueOf(2_500));
        PaymentProfile profile = tochkaEntityProfile(3L);
        TochkaPaymentProfile runtime = tochkaRuntimeProfile();
        PaymentLink link = payableLink(order, "original-owner-payment", 250_000L);
        link.setId(8_644L); link.setStatus(PaymentLinkStatus.INITIATED); link.setPaymentMethod(method);
        link.setPaymentProfile(profile); link.setContractorAllocationId(2_409L);
        link.setTbankPaymentId("original-operation"); link.setTbankOrderId("original-provider-link");
        link.setPaymentUrl("https://merch.securepaytb.ru/pay/original-operation");
        link.setManualActualRecipientFrozenAt(LocalDateTime.now());
        link.setManualActualRecipientType(ContractorRecipientType.MANAGER);
        stubTochkaPublicInit(link, order, profile, runtime);
        SpecialistManualPaymentReview review = new SpecialistManualPaymentReview();
        review.setId(119L); review.setOrderId(order.getId()); review.setPaymentLinkId(link.getId());
        review.setAmountKopecks(link.getAmountKopecks()); review.setReason("По реквизитам");
        review.setStatus(com.hunt.otziv.payments.model.SpecialistManualPaymentReviewStatus.NEEDS_ATTENTION);
        review.setLastError("Активный или неоднозначный платеж Точки нельзя автоматически закрыть для ручного перевода.");
        when(paymentReviews.lockUnresolvedByOrderId(eq(order.getId()), anyCollection())).thenReturn(List.of(review));

        for (int attempt = 0; attempt < 2; attempt++) {
            PublicPaymentInitResponse result = method == PaymentMethod.SBP_QR
                    ? service.initSbp(link.getToken(), "payer@example.ru", true, true, true, null, "127.0.0.1", "JUnit")
                    : service.init(link.getToken(), "payer@example.ru", true, true, true, "127.0.0.1", "JUnit");
            assertEquals(link.getPaymentUrl(), result.paymentUrl());
            assertEquals("original-operation", result.paymentId());
        }
        assertEquals(2_409L, link.getContractorAllocationId());
        assertNull(link.getPaidAt()); assertNull(review.getCreditedAt());
        assertEquals("По реквизитам", review.getReason());
        assertEquals(com.hunt.otziv.payments.model.SpecialistManualPaymentReviewStatus.NEEDS_ATTENTION, review.getStatus());
        verifyNoInteractions(tochkaClient, tbankClient);

        review.setCreditedAt(LocalDateTime.now());
        assertThrows(ResponseStatusException.class, () -> service.initSbp(
                link.getToken(), "payer@example.ru", true, true, true, null, "127.0.0.1", "JUnit"));
        verifyNoInteractions(tochkaClient, tbankClient);
    }

    private void stubTochkaPublicInit(
            PaymentLink link,
            Order order,
            PaymentProfile entityProfile,
            TochkaPaymentProfile runtimeProfile
    ) {
        when(tochkaPaymentProfileResolver.resolve(entityProfile)).thenReturn(runtimeProfile);
        when(paymentLinkRepository.findByTokenWithOrder(link.getToken())).thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        if (link.getId() != null) {
            lenient().when(paymentLinkRepository.findByIdForUpdate(link.getId()))
                    .thenReturn(Optional.of(link));
        }
    }

    private CreatePaymentResponse tochkaCreateResponse(
            TochkaCreatePaymentCommand command,
            TochkaPaymentProfile profile,
            String operationId,
            TochkaPaymentMode paymentMode
    ) {
        return new CreatePaymentResponse(new CreatePaymentResponseData(
                command.purpose(),
                "CREATED",
                BigDecimal.valueOf(command.amountKopecks(), 2),
                operationId,
                "https://merch.securepaytb.ru/pay/" + operationId,
                profile.merchantId(),
                command.paymentLinkId(),
                List.of(paymentMode.code()),
                profile.customerCode()
        ));
    }

    private PaymentInfoResponse tochkaPaymentInfo(PaymentOperation operation) {
        return new PaymentInfoResponse(new PaymentInfoData(List.of(operation)), null);
    }

    private PaymentOperation withTochkaPaymentType(PaymentOperation operation, String paymentType) {
        return new PaymentOperation(operation.customerCode(), operation.taxSystemCode(), paymentType,
                operation.paymentId(), operation.transactionId(), operation.createdAt(),
                operation.amount(), operation.status(), operation.operationId(), operation.paymentLink(),
                operation.merchantId(), operation.paidAt(), operation.paymentLinkId(), operation.orders());
    }

    private PaymentOperation tochkaOperation(
            TochkaPaymentProfile profile,
            String paymentLinkId,
            String operationId,
            TochkaPaymentMode paymentMode,
            String status,
            long amountKopecks
    ) {
        return new PaymentOperation(
                profile.customerCode(),
                profile.taxSystemCode().code(),
                paymentMode.code(),
                "provider-payment-" + operationId,
                "provider-transaction-" + operationId,
                OffsetDateTime.now().minusMinutes(1).toString(),
                BigDecimal.valueOf(amountKopecks, 2),
                status,
                operationId,
                "https://merch.securepaytb.ru/pay/" + operationId,
                profile.merchantId(),
                "APPROVED".equals(status) ? OffsetDateTime.now().toString() : null,
                paymentLinkId,
                List.of()
        );
    }

    private PaymentOperation tochkaOperationWithoutPaymentType(
            TochkaPaymentProfile profile,
            String paymentLinkId,
            String operationId,
            String status,
            long amountKopecks
    ) {
        PaymentOperation operation = tochkaOperation(
                profile,
                paymentLinkId,
                operationId,
                TochkaPaymentMode.SBP,
                status,
                amountKopecks
        );
        return new PaymentOperation(
                operation.customerCode(),
                operation.taxSystemCode(),
                null,
                operation.paymentId(),
                operation.transactionId(),
                operation.createdAt(),
                operation.amount(),
                operation.status(),
                operation.operationId(),
                operation.paymentLink(),
                operation.merchantId(),
                operation.paidAt(),
                operation.paymentLinkId(),
                operation.orders()
        );
    }

    private TochkaAcquiringInternetPaymentWebhook tochkaWebhook(
            TochkaPaymentProfile profile,
            PaymentLink link,
            TochkaPaymentMode paymentMode,
            String status
    ) {
        return new TochkaAcquiringInternetPaymentWebhook(
                profile.customerCode(),
                BigDecimal.valueOf(link.getAmountKopecks(), 2),
                paymentMode.code(),
                link.getTbankPaymentId(),
                "provider-transaction-" + link.getTbankPaymentId(),
                link.getDescription(),
                null,
                profile.merchantId(),
                "acquiringInternetPayment",
                null,
                null,
                status,
                link.getTbankOrderId(),
                null,
                null,
                null
        );
    }

    private void stubKnownTochkaWebhook(
            String rawJwt,
            TochkaAcquiringInternetPaymentWebhook claims,
            PaymentLink link,
            Order order,
            PaymentProfile profile,
            TochkaPaymentProfile runtime
    ) {
        when(tochkaWebhookJwtVerifier.verify(rawJwt)).thenReturn(claims);
        when(tochkaWebhookJwtVerifier.requireMatches(eq(claims), any(TochkaWebhookExpectation.class)))
                .thenReturn(claims);
        when(paymentLinkRepository.findByTbankOrderIdWithOrder(link.getTbankOrderId()))
                .thenReturn(Optional.of(link));
        when(orderRepository.findByIdForCounterUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentLinkRepository.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        when(tochkaPaymentProfileResolver.resolveForExistingPayment(profile)).thenReturn(runtime);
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

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ArgumentCaptor<Collection<PaymentLinkStatus>> paymentStatusCollectionCaptor() {
        return ArgumentCaptor.forClass((Class) Collection.class);
    }
}
