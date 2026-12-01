package com.hunt.otziv.client_messages.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.client_messages.api.ClientMessageDelivery;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import com.hunt.otziv.client_messages.model.*;
import com.hunt.otziv.client_messages.repository.ScheduledClientMessageStateRepository;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.model.OrderStatus;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.p_products.status.service.OrderStatusNotificationService;
import com.hunt.otziv.review_recovery.service.ReviewRecoveryTaskService;
import com.hunt.otziv.u_users.model.Manager;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ScheduledDeliveryProtocolTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 8, 10, 0);
    private ScheduledClientMessageService service;
    private ScheduledClientMessageStateRepository states;
    private ClientChatMessageSender sender;
    private ScheduledClientMessageState state;
    private Company company;
    private Manager manager;

    @BeforeEach void setup() throws Exception {
        service = serviceWithMockDependencies();
        states = dependency(service, "stateRepository", ScheduledClientMessageStateRepository.class);
        sender = dependency(service, "messageSender", ClientChatMessageSender.class);
        var runner = dependency(service, "transactionRunner", ClientMessageTransactionRunner.class);
        when(runner.callInNewTransaction(any())).thenAnswer(inv -> {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try { return ((Supplier<?>) inv.getArgument(0)).get(); }
            finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        });
        doAnswer(inv -> { ((Runnable) inv.getArgument(0)).run(); return null; }).when(runner).runInNewTransaction(any());
        when(runner.callInPreparationTransaction(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        state = ScheduledClientMessageState.builder().id(71L).scenario(ClientMessageScenario.ARCHIVE_REORDER_OFFER)
                .targetType(ClientMessageTargetType.ARCHIVE_COMPANY).targetKey("archive:7:cycle:1")
                .status(ScheduledMessageStateStatus.ACTIVE).build();
        company = Company.builder().id(7L).title("Original company").urlChat("https://t.me/company")
                .telegramGroupChatId(-1007L).groupId("old-group").build();
        manager = Manager.builder().id(3L).clientId("original-client").build();
        when(dependency(service, "slotPlanner", ClientMessageSlotPlanner.class).nextAllowedAt(any(), nullable(String.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(states.findByIdForUpdate(71L)).thenReturn(Optional.of(state));
    }

    static ScheduledClientMessageService serviceWithMockDependencies() throws Exception {
        var constructor = Arrays.stream(ScheduledClientMessageService.class.getConstructors())
                .max(Comparator.comparingInt(java.lang.reflect.Constructor::getParameterCount)).orElseThrow();
        var instance = (ScheduledClientMessageService) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == ClientMessageTime.class ? new ClientMessageTime() : mock(type)).toArray());
        when(dependency(instance, "appSettingService", AppSettingService.class)
                .getBooleanFreshFailClosed(anyString(), anyBoolean())).thenAnswer(i -> i.getArgument(1));
        installRecovery(instance);
        return instance;
    }

    static void installRecovery(ScheduledClientMessageService instance) {
        ReflectionTestUtils.setField(instance, "deliveryRecovery", new ScheduledDeliveryRecovery(
                dependency(instance, "stateRepository", ScheduledClientMessageStateRepository.class),
                dependency(instance, "transactionRunner", ClientMessageTransactionRunner.class),
                dependency(instance, "messageSender", ClientChatMessageSender.class)));
    }

    static <T> T dependency(Object service, String name, Class<T> type) {
        return type.cast(ReflectionTestUtils.getField(service, name));
    }

    private ScheduledClientMessageService.PreparedScheduledDelivery prepare(String message, String copy) {
        return ReflectionTestUtils.invokeMethod(service, "persistScheduledDelivery", state, company, manager,
                message, copy, 14, null, null, null, null, NOW);
    }

    @Test void disablingArchiveOffersAfterPreparationPreventsDispatchAndPreservesTheEnvelope() {
        var prepared=prepare("queued offer",null);
        String envelope=state.getDeliveryEnvelope();
        when(dependency(service,"appSettingService",AppSettingService.class)
                .getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_ARCHIVE_REORDER_ENABLED,true)).thenReturn(false);
        service.dispatchScheduledDelivery(prepared,NOW);
        verifyNoInteractions(sender);
        assertThat(state.getSentCount()).isZero();
        assertThat(state.getDeliveryEnvelope()).isEqualTo(envelope);
    }

    @Test void automatedDeliveryRepairsTheMissingRouteOutsideTransactionsAndFinalizesTheSameOccurrence() {
        company.setUrlChat("https://chat.whatsapp.com/ExactInvite123456");
        company.setGroupId(null);
        var prepared = prepare("service notification", null);
        when(sender.recoverMissingWhatsAppGroup(eq(prepared.target()), eq(prepared.clientId()), isNull(), eq(prepared.operationId())))
                .thenAnswer(inv -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    return "123456789@g.us";
                });
        when(sender.deliverWithOperationId(eq(prepared.target()), eq(prepared.clientId()), eq("123456789@g.us"),
                eq("service notification"), isNull(), eq(prepared.operationId())))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "confirmed-receipt"));
        service.dispatchScheduledDelivery(prepared, NOW);
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getLastSuccessAt()).isNotNull();
        assertThat(state.getLastErrorCode()).isNull();
        assertThat(state.getDeliveryEnvelope()).isNull();
    }

    @Test void anAuthorizedArchiveFollowupResumesTheQueueOnceAndPreservesItsOriginInTheAudit() {
        prepareArchiveFollowup();
        String envelope=state.getDeliveryEnvelope();
        var followups=dependency(service,"notificationFollowups",com.hunt.otziv.client_messages.api.NotificationFollowup.class);
        var prepared=ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,"decodeScheduledDelivery",envelope);
        var outcome=new com.hunt.otziv.client_messages.api.NotificationFollowup.Outcome(prepared.operationId(),"notification-followup-v1:fixture",true,
                ClientMessageSendResult.sent("WhatsApp","followup-receipt"));
        when(followups.recover(any(),any())).thenAnswer(inv->{
            var request=inv.<com.hunt.otziv.client_messages.api.NotificationFollowup.Request>getArgument(0);
            assertThat(request.sourceSnapshot()).isEqualTo(envelope);assertThat(request.message()).contains("№24139");
            assertThat(inv.<java.util.function.BooleanSupplier>getArgument(1).getAsBoolean()).isTrue();return outcome;
        });
        ReflectionTestUtils.invokeMethod(service,"recoverArchiveContactWithFollowup",envelope);
        assertThat(state.getSentCount()).isEqualTo(1);assertThat(state.getDispatchGeneration()).isEqualTo(1);
        assertThat(state.getDeliveryEnvelope()).isNull();assertThat(state.getNextAttemptAt()).isNotNull();
        assertThat(state.getLastErrorCode()).isNull();verify(followups).markApplied(outcome);
        ReflectionTestUtils.invokeMethod(service,"recoverArchiveContactWithFollowup",envelope);
        assertThat(state.getSentCount()).isEqualTo(1);verify(followups,times(1)).recover(any(),any());
        verify(sender,never()).deliverWithOperationId(any(),any(),any(),any(),any(),any());
    }

    @Test void aCancelledArchiveTaskCannotBeCompletedByALateFollowup() {
        prepareArchiveFollowup();String envelope=state.getDeliveryEnvelope();
        var followups=dependency(service,"notificationFollowups",com.hunt.otziv.client_messages.api.NotificationFollowup.class);
        when(followups.recover(any(),any())).thenAnswer(inv->{
            var request=inv.<com.hunt.otziv.client_messages.api.NotificationFollowup.Request>getArgument(0);
            state.setStatus(ScheduledMessageStateStatus.DONE);
            return new com.hunt.otziv.client_messages.api.NotificationFollowup.Outcome(request.originalOperationId(),"notification-followup-v1:fixture",true,
                    ClientMessageSendResult.sent("WhatsApp","late-receipt"));
        });
        ReflectionTestUtils.invokeMethod(service,"recoverArchiveContactWithFollowup",envelope);
        assertThat(state.getSentCount()).isZero();assertThat(state.getDeliveryEnvelope()).isEqualTo(envelope);
        verify(followups,never()).markApplied(any());
    }

    private void prepareArchiveFollowup() {
        state.setCompanyId(7L);state.setArchiveOrderId(24139L);state.setTargetKey("archive-company:7:"+NOW);
        company.setStatus(com.hunt.otziv.c_companies.model.CompanyStatus.builder().title(ScheduledClientMessageService.DEFAULT_ARCHIVE_COMPANY_STATUS).build());
        company.setStatusChangedAt(NOW);company.setManager(manager);company.setUrlChat("https://chat.whatsapp.com/ExactInvite123456");
        company.setGroupId("123456789@g.us");company.setTelegramGroupChatId(null);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(dependency(service,"companyRepository",com.hunt.otziv.c_companies.repository.CompanyRepository.class).findByIdForCompanyDto(7L)).thenReturn(Optional.of(company));
        var settings=dependency(service,"appSettingService",AppSettingService.class);
        when(settings.getString(anyString(),nullable(String.class))).thenAnswer(inv->inv.getArgument(1));
        when(settings.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_ARCHIVE_REORDER_ENABLED,true)).thenReturn(true);
        prepare("old archive contact",null);state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
    }

    @Test void badReviewRecoveryRequiresItsFrozenReceiptAndNeverQueuesANewInvoice() {
        prepareBadReviewRecovery();
        when(sender.recoverRecordedOutcomeFromChat(anyString(), eq(NOW)))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "unique-proof"));
        var result = service.recoverUncertainBadReviewInvoiceDelivery(71L, false);
        assertThat(result).isPresent();
        assertThat(result.orElseThrow().retryScheduled()).isFalse();
        assertThat(state.getDeliveryStatus()).isEqualTo("SENT");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getNextAttemptAt()).isNull();
        assertThat(service.recoverUncertainBadReviewInvoiceDelivery(71L, true)).isEmpty();
        verify(sender).recoverRecordedOutcomeFromChat(
                com.hunt.otziv.whatsapp.service.WhatsAppOperationKey.of("bad-review-invoice-v1", 71L, "frozen-token"), NOW);
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(dependency(service, "paymentLinkService", com.hunt.otziv.payments.service.PaymentLinkService.class));
    }

    @Test void badReviewTextBooleanAndMissingReceiptLeaveUnknownWithoutFinancialReconciliation() {
        prepareBadReviewRecovery();
        when(sender.recoverRecordedOutcomeFromChat(anyString(), eq(NOW)))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "unknown"));
        assertThat(service.recoverUncertainBadReviewInvoiceDelivery(71L, true)).isEmpty();
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getSentCount()).isZero();
        assertThat(state.getNextAttemptAt()).isNull();
        verify(states, never()).save(any());
        verifyNoInteractions(dependency(service, "paymentLinkService", com.hunt.otziv.payments.service.PaymentLinkService.class));
    }

    private void prepareBadReviewRecovery() {
        state.setScenario(ClientMessageScenario.BAD_REVIEW_INVOICE);
        state.setOrderId(5L); state.setTargetKey("bad-review-invoice:order:5");
        state.setDeliveryStatus("UNKNOWN"); state.setDeliveryToken("frozen-token");
        state.setDeliveryPreparedAt(NOW); state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        state.setDeliveryEnvelope("{\"stateId\":71,\"orderId\":5,\"deliveryToken\":\"frozen-token\",\"message\":\"invoice fixture\"}");
        when(states.findById(71L)).thenReturn(Optional.of(state));
    }

    @Test void knownUnsentRetryKeepsTheExactRecipientMoneyCopyAndOperation() {
        var first = prepare("К оплате: 1200 руб.", "+79991112233");
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any()))
                .thenReturn(ClientMessageSendResult.failed("gateway_not_ready", "before dispatch"));
        service.dispatchScheduledDelivery(first, NOW);
        assertThat(state.getDeliveryStatus()).isEqualTo("RETRYABLE");
        company.setTelegramGroupChatId(-1009L);
        company.setGroupId("new-group");
        manager.setClientId("new-client");
        var retry = prepare("К оплате: 9999 руб.", "+79994445566");
        assertThat(retry).isEqualTo(first);
        assertThat(state.getDeliveryEnvelope()).contains("1200", "original-client", "old-group", "+79991112233")
                .doesNotContain("9999", "new-client", "new-group", "+79994445566");
    }

    @Test void aHeldGroupDropsThePreparedMessageSoARelinkedCompanyGetsItInTheNewGroup() {
        var first = prepare("payment reminder", null);
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any()))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_group_unavailable", "held"));

        service.dispatchScheduledDelivery(first, NOW);

        // The hold stops a new operation before any WhatsApp call, so nothing is frozen to keep.
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getDeliveryStatus()).isNull();
        assertThat(state.getLastErrorCode()).isEqualTo("whatsapp_group_unavailable");
        assertThat(state.getNextAttemptAt()).isNotNull();
        assertThat(state.getDispatchGeneration()).isZero();
        company.setGroupId("new-group");
        var retry = prepare("payment reminder", null);
        // Same operation (the gateway never saw it), now addressed to the company's current group.
        assertThat(retry.operationId()).isEqualTo(first.operationId());
        assertThat(retry.groupId()).isEqualTo("new-group");
        verifyNoInteractions(actions());
    }

    @Test void aHeldInvoiceKeepsItsOccurrenceAndIsPreparedAgainForTheCurrentGroup() {
        var prepared = refusedInvoice();
        when(actions().dispatchPreparedAction(any()))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_group_unavailable", "held"));

        service.dispatchScheduledDelivery(prepared, NOW);

        // Not a refusal: nothing reached WhatsApp, the occurrence keeps its id for the next preparation.
        verify(actions(), never()).releaseRejectedAction(any());
        verify(actions(), never()).applyPreparedAction(any(), any());
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getLastErrorCode()).isEqualTo("whatsapp_group_unavailable");
        var relinked = new OrderStatusNotificationService.PreparedAction(5L, "Опубликовано", "Выставлен счет", 9,
                "action:Опубликовано:Выставлен счет", REFUSED_INVOICE, null, "client", "new-group", "1400 руб.",
                null, null, null, List.of());
        var order = dependency(service, "orderRepository", OrderRepository.class).findByIdForMutation(5L).orElseThrow();
        var retry = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, relinked.message(), null, null,
                null, null, order, relinked, NOW.plusDays(1));
        assertThat(retry.orderAction().groupId()).isEqualTo("new-group");
        assertThat(retry.operationId()).isEqualTo(REFUSED_INVOICE);
    }

    private static final String REFUSAL = "WhatsApp API вернул HTTP 503. Ответ: {\"status\":\"error\",\"code\":\"gateway_not_ready\",\"dispatched\":false}";

    @Test void databaseDeadlockWhileRecordingGatewayRefusalRetriesOnlyAccounting() {
        var prepared = prepare("saved reminder", null);
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any()))
                .thenReturn(ClientMessageSendResult.failed("gateway_not_ready", REFUSAL));
        when(states.findByIdForUpdate(71L))
                .thenThrow(new org.springframework.dao.CannotAcquireLockException("deadlock"))
                .thenReturn(Optional.of(state));
        service.dispatchScheduledDelivery(prepared, NOW);
        assertThat(ClientMessageStateSafety.isQueuedAfterWhatsAppRefusal(state)).isTrue();
        verify(sender, times(1)).deliverWithOperationId(any(), any(), any(), any(), any(), eq(prepared.operationId()));
        assertThat(state.getSentCount()).isZero();
    }

    @Test void onlyTheLatestFrozenRefusalAndAnAbsentGatewayOperationReleaseTheQueueOnce() {
        state.setOrderId(5L);
        state.setCompanyId(7L);
        state.setScenario(ClientMessageScenario.PAYMENT_REMINDER);
        var prepared = prepare("original payment reminder", null);
        state.setDeliveryChannel("WhatsApp");
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        state.setLastErrorMessage("Транзакция обработки откатилась. Причина: Deadlock found when trying to get lock");
        when(states.findById(71L)).thenReturn(Optional.of(state));
        var rollback = historicalAttempt(state.getLastErrorCode(), state.getLastErrorMessage(), NOW.plusMinutes(1));
        var denied = historicalAttempt("gateway_not_ready", REFUSAL, NOW.plusNanos(90_000_000));
        var attempts = dependency(service, "attemptRepository",
                com.hunt.otziv.client_messages.repository.ScheduledClientMessageAttemptRepository.class);
        when(attempts.findTop3ByStateIdAndAttemptedAtGreaterThanEqualOrderByAttemptedAtDescIdDesc(71L, NOW))
                .thenReturn(List.of(rollback, denied));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_evidence_unresolved","no receipt"));
        assertThat(service.recoverUncertainOrdinaryDelivery(71L)).isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.UNRESOLVED);
        when(sender.confirmsUnsentGatewayRejection(prepared.operationId())).thenReturn(true);
        denied.setMessagePreview("different reminder");
        assertThat(service.recoverUncertainOrdinaryDelivery(71L)).isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.UNRESOLVED);
        denied.setMessagePreview(prepared.message());
        assertThat(service.recoverUncertainOrdinaryDelivery(71L)).isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.UNSENT_CONFIRMED);
        var scheduled = state.getNextAttemptAt();
        assertThat(scheduled).isNotNull();
        assertThat(service.recoverUncertainOrdinaryDelivery(71L)).isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.UNRESOLVED);
        assertThat(state.getNextAttemptAt()).isEqualTo(scheduled);
        assertThat(state.getDeliveryToken()).isEqualTo(prepared.token());
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    private ScheduledClientMessageAttempt historicalAttempt(String code, String cause, LocalDateTime at) {
        return ScheduledClientMessageAttempt.builder().stateId(state.getId()).companyId(state.getCompanyId())
                .orderId(state.getOrderId()).scenario(state.getScenario()).targetKey(state.getTargetKey())
                .status(ScheduledMessageAttemptStatus.FAILED).errorCode(code).errorMessage(cause)
                .messagePreview(state.getDeliveryMessage()).attemptedAt(at).build();
    }

    @Test void recoveryNoticeWithoutReceiptStaysInReconciliationEvenWhenTheGroupWorks() {
        state.setOrderId(5L);
        state.setScenario(ClientMessageScenario.REVIEW_RECOVERY_NOTICE);
        var prepared = prepare("all reviews restored on this order", null);
        state.setDeliveryChannel("WhatsApp");
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_checked_no_receipt","no receipt"));
        for (int i = 0; i < 2; i++) {
            assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                    .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.HISTORY_CHECKED_NO_RECEIPT);
        }
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getNextAttemptAt()).isNull();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
        verify(sender, never()).confirmsUnsentGatewayRejection(any());
    }

    @Test void liveOffBetweenPreparationAndDispatchPausesAndResumesTheSameFrozenMessage() {
        var prepared = prepare("К оплате: 1200 руб.", "+79991112233");
        var settings = dependency(service, "appSettingService", AppSettingService.class);
        when(settings.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(settings.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);
        service.dispatchScheduledDelivery(prepared, NOW);
        assertThat(state.getDeliveryStatus()).isEqualTo("RETRYABLE");
        assertThat(state.getDeliveryToken()).isEqualTo(prepared.token());
        assertThat(state.getNextAttemptAt()).isNotNull();
        assertThat(state.getSentCount()).isZero();
        verifyNoInteractions(sender);
        verify(settings, never()).getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true);
        company.setTelegramGroupChatId(-1009L);
        manager.setClientId("replacement");
        when(settings.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        var resumed = prepare("9999 руб.", "+79994445566");
        assertThat(resumed).isEqualTo(prepared);
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any())).thenReturn(ClientMessageSendResult.sent("Telegram", "42"));
        service.dispatchScheduledDelivery(resumed, NOW);
        verify(sender).deliverWithOperationId(eq(prepared.target()), eq(prepared.clientId()), eq(prepared.groupId()),
                eq("К оплате: 1200 руб."), any(), eq(prepared.operationId()));
        assertThat(state.getSentCount()).isEqualTo(1);
    }

    @Test void unavailableFreshSwitchReadProvesNoDispatchAndKeepsRetryableSnapshot() {
        var prepared = prepare("message", null);
        when(dependency(service, "appSettingService", AppSettingService.class)
                .getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("settings unavailable"));
        service.dispatchScheduledDelivery(prepared, NOW);
        assertThat(state.getDeliveryStatus()).isEqualTo("RETRYABLE");
        assertThat(state.getDeliveryEnvelope()).contains("message");
        assertThat(state.getDeliveryToken()).isEqualTo(prepared.token());
        assertThat(state.getLastErrorCode()).isNull();
        verifyNoInteractions(sender);
    }

    @Test void preparationUsesFreshOffEvenWhenCachedLiveValueIsOn() {
        var settings = dependency(service, "appSettingService", AppSettingService.class);
        when(settings.getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(true);
        when(settings.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true)).thenReturn(false);
        Object prepared = ReflectionTestUtils.invokeMethod(service, "sendMessage", state, company, manager, "message", NOW, 3);
        assertThat(prepared).isNull();
        assertThat(state.getDeliveryEnvelope()).isNull();
        verify(settings, never()).getBoolean(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true);
        verifyNoInteractions(sender);
    }

    @Test void badInvoiceOffAfterPrepareResumesItsOriginalMoneyRecipientAndOperation() {
        state.setScenario(ClientMessageScenario.BAD_REVIEW_INVOICE);
        state.setTargetKey("bad-review-invoice:order:5");
        state.setOrderId(5L);
        state.setCompanyId(7L);
        var order = Order.builder().id(5L).company(company).manager(manager)
                .status(OrderStatus.builder().title("Не оплачено").build()).build();
        var settings = dependency(service, "appSettingService", AppSettingService.class);
        when(settings.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
        when(settings.getBoolean(AppSettingService.CLIENT_MESSAGES_BAD_REVIEW_INVOICE_ENABLED, true)).thenReturn(true);
        when(settings.getBooleanFreshFailClosed(AppSettingService.CLIENT_MESSAGES_LIVE_ENABLED, true))
                .thenReturn(true, true, false, true, true, true);
        when(states.findByScenarioAndTargetKey(ClientMessageScenario.BAD_REVIEW_INVOICE, state.getTargetKey())).thenReturn(Optional.of(state));
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(states.lockActiveState(eq(71L), any(), any(), any(), any())).thenAnswer(inv -> {
            state.setDeliveryStatus(null);
            state.setLockedUntil(inv.getArgument(2));
            state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_IN_PROGRESS);
            return 1;
        });
        when(dependency(service, "orderRepository", OrderRepository.class).findByIdForMutation(5L)).thenReturn(Optional.of(order));
        when(dependency(service, "companyRepository", com.hunt.otziv.c_companies.repository.CompanyRepository.class)
                .findByIdForCompanyDto(7L)).thenReturn(Optional.of(company));
        var builder = dependency(service, "orderPaymentMessageBuilder", com.hunt.otziv.p_products.status.service.OrderPaymentMessageBuilder.class);
        when(builder.publishedOrderPaymentMessageWithTransfer(order)).thenReturn(
                new com.hunt.otziv.p_products.status.service.OrderPaymentMessageBuilder.PreparedPaymentMessage("1200 руб.", "+79991112233"));
        service.deliverBadReviewInvoiceImmediately(9L, 5L);
        String token = state.getDeliveryToken();
        assertThat(state.getDeliveryStatus()).isEqualTo("RETRYABLE");
        assertThat(state.getDeliveryEnvelope()).contains("1200 руб.", "original-client", "+79991112233");
        verifyNoInteractions(sender);
        company.setTelegramGroupChatId(-1009L);
        manager.setClientId("replacement");
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any())).thenReturn(ClientMessageSendResult.sent("Telegram", "42"));
        service.deliverBadReviewInvoiceImmediately(9L, 5L);
        verify(builder, times(1)).publishedOrderPaymentMessageWithTransfer(order);
        verify(sender).deliverWithOperationId(argThat(target -> target.telegramChatId().equals(-1007L)),
                eq("original-client"), eq("old-group"), eq("1200 руб."), any(),
                eq(com.hunt.otziv.whatsapp.service.WhatsAppOperationKey.of("bad-review-invoice-v1", 71L, token)));
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getSentCount()).isEqualTo(1);
    }

    @Test void missingReceiptAfterCrashHoldsUnknownWithoutSendingAndRotatesRecovery() {
        var prepared = prepare("message", null);
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW)).thenReturn(ClientMessageOperationFence.unknown());
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getNextAttemptAt()).isNull();
        assertThat(state.getDeliveryRecoveryCheckedAt()).isEqualTo(NOW.plusMinutes(6));
        assertThat(state.getDeliveryToken()).isEqualTo(prepared.token());
        assertThat(state.getSentCount()).isZero();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void confirmedReceiptAfterRestartFinalizesOnceWithoutSending() {
        var prepared = prepare("message", null);
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW)).thenReturn(ClientMessageSendResult.sent("Telegram", "42"));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(12));
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getDeliveryEnvelope()).isNull();
        verify(sender, times(1)).recoverRecordedOutcomeFromChat(prepared.operationId(), NOW);
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void manualRepairKeepsUnknownDeliveryHeldWhenChatHasNoReceipt() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageOperationFence.unknown());

        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.UNRESOLVED);
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getSentCount()).isZero();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void manualRepairFinalizesConfirmedReceiptWithoutDispatch() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "confirmed-id"));

        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.SENT_CONFIRMED);
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getDeliveryEnvelope()).isNull();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void manualRepairClosesARefusedGroupMessageWithoutDispatch() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_delivery_rejected", "refused"));

        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.PROVIDER_REJECTED);
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getDeliveryToken()).isNull();
        assertThat(state.getDeliveryStatus()).isNull();
        assertThat(state.getSentCount()).isZero();
        assertThat(state.getLastErrorCode()).isEqualTo("whatsapp_group_unavailable");
        assertThat(state.getNextAttemptAt()).isNotNull();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
        // An ordinary message gets its new id from the task itself; no order occurrence is involved.
        verifyNoInteractions(actions());
    }

    @Test void manualRepairReportsUnavailableHistoryWithoutChangingUnknownState() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_unavailable", "gateway 503"));

        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.HISTORY_UNAVAILABLE);
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void manualHandoffRetainsUnknownOperationAndWritesAuditWithoutResend() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_checked_no_receipt", "not found"));

        var preview = service.handoffUncertainOrdinaryDelivery(71L, prepared.operationId(), 4L, 17L,
                "Проверен чат, требуется связаться с клиентом");

        assertThat(preview.operationId()).isEqualTo(prepared.operationId());
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.ACTIVE);
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getDeliveryEnvelope()).contains("message");
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.MANUAL_DELIVERY_HANDOFF_PENDING);
        assertThat(state.getSentCount()).isZero();
        verify(dependency(service, "jdbcTemplate", org.springframework.jdbc.core.JdbcTemplate.class))
                .update(anyString(), eq(71L), eq(prepared.operationId()), eq(17L), eq(4L), any(),
                        eq("Проверен чат, требуется связаться с клиентом"), any());
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    private ScheduledClientMessageService.PreparedScheduledDelivery unconfirmed(ClientMessageScenario scenario) {
        state.setScenario(scenario);
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_checked_no_receipt", "not found"));
        return prepared;
    }

    @Test void managerSeesNoMessageInChat_theSameOccurrenceIsQueuedAgainAsANewOperation() {
        var prepared = unconfirmed(ClientMessageScenario.ARCHIVE_REORDER_OFFER);

        var outcome = service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.NOT_IN_CHAT, 4L, 17L, "нет в чате");

        assertThat(outcome.message()).contains("отправится заново");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.ACTIVE);
        assertThat(state.getDeliveryStatus()).isNull();
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getDeliveryToken()).isNull();
        // A new operation id: the gateway can never replay the unconfirmed one.
        assertThat(state.getDispatchGeneration()).isEqualTo(1L);
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.UNCONFIRMED_RESEND_QUEUED);
        assertThat(state.getNextAttemptAt()).isNotNull();
        assertThat(state.getUncertainAutoResendAt()).isNotNull();
        assertThat(state.getSentCount()).isZero();
        verify(dependency(service, "jdbcTemplate", org.springframework.jdbc.core.JdbcTemplate.class))
                .update(contains("client_reminder_restart_audit"), eq("decision:" + prepared.operationId()),
                        eq(prepared.operationId()), eq("manager:4:card:17"), contains("manager_not_in_chat_resend"),
                        eq(1L), any(), eq(71L));
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void managerSeesTheMessageInChat_theSendCountsWithoutDispatch() {
        var prepared = unconfirmed(ClientMessageScenario.ARCHIVE_REORDER_OFFER);

        service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.SEEN_IN_CHAT, 4L, 17L, "");

        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getDeliveryStatus()).isNotEqualTo("UNKNOWN");
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void managerClosesWithoutSending_theTaskIsAManualDecisionAndKeepsItsEnvelopeForLateReceipts() {
        var prepared = unconfirmed(ClientMessageScenario.ARCHIVE_REORDER_OFFER);

        service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.CLOSE, 4L, 17L, null);

        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.MANUAL_DONE);
        assertThat(ClientMessageStateSafety.isManualDecision(state)).isTrue();
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getDeliveryEnvelope()).contains("message");
        assertThat(state.getNextAttemptAt()).isNull();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void aReceiptFoundBeforeTheDecisionWinsOverTheDecision() {
        var prepared = unconfirmed(ClientMessageScenario.ARCHIVE_REORDER_OFFER);
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "confirmed-id"));

        var outcome = service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.NOT_IN_CHAT, 4L, 17L, "");

        assertThat(outcome.message()).contains("подтвердил доставку");
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getDispatchGeneration()).isZero();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void aConfirmedRefusalFoundBeforeClosingStillClosesTheTask() {
        var prepared = unconfirmed(ClientMessageScenario.CLIENT_TEXT_REMINDER);
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed(ClientMessageDelivery.DELIVERY_REJECTED, "ack -1"));

        var outcome = service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.CLOSE, 4L, 17L,
                "веду клиента сам");

        // The refusal queued the message again, but the manager said not to write: nothing goes out.
        assertThat(outcome.message()).contains("Задача закрыта");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.MANUAL_DONE);
        assertThat(state.getNextAttemptAt()).isNull();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void anInvoiceKeepsItsOperationSoItIsNeitherResentBySelfNorFromTheDecision() {
        state.setOrderId(5L);
        state.setScenario(ClientMessageScenario.PAYMENT_INVOICE_RETRY);
        var order = Order.builder().id(5L).clientMessageGeneration(9)
                .status(OrderStatus.builder().title("Выставлен счет").build()).build();
        org.mockito.Mockito.lenient().when(dependency(service, "orderRepository", OrderRepository.class)
                .findByIdForMutation(5L)).thenReturn(Optional.of(order));
        var action = new OrderStatusNotificationService.PreparedAction(5L, "Опубликовано", "Выставлен счет", 9,
                "action:Опубликовано:Выставлен счет", "invoice-occurrence", null, "client", "group", "1400 руб.",
                null, null, null, List.of());
        var prepared = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, action.message(), null, null,
                null, null, order, action, NOW);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(eq(prepared.operationId()), any()))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_checked_no_receipt", "not found"));
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));

        // The occurrence keeps its operation id until confirmed: an automatic re-send would only replay it.
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusHours(30));
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getUncertainAutoResendAt()).isNull();

        assertThatThrownBy(() -> service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.NOT_IN_CHAT, 4L, 17L, ""))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Сообщение есть в чате");
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getDispatchGeneration()).isZero();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
        verify(actions(), never()).dispatchPreparedAction(any());
        // Without a proven refusal the occurrence keeps its id.
        verify(actions(), never()).releaseRejectedAction(any());
    }

    private static final String REFUSED_INVOICE = "refused-invoice-occurrence";

    private ScheduledClientMessageService.PreparedScheduledDelivery refusedInvoice() {
        state.setOrderId(5L);
        state.setScenario(ClientMessageScenario.PAYMENT_INVOICE_RETRY);
        var order = Order.builder().id(5L).clientMessageGeneration(9)
                .status(OrderStatus.builder().title("Опубликовано").build()).build();
        lenient().when(dependency(service, "orderRepository", OrderRepository.class).findByIdForMutation(5L))
                .thenReturn(Optional.of(order));
        var action = new OrderStatusNotificationService.PreparedAction(5L, "Опубликовано", "Выставлен счет", 9,
                "action:Опубликовано:Выставлен счет", REFUSED_INVOICE, null, "client", "old-group", "1400 руб.",
                null, null, null, List.of());
        var prepared = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, action.message(), null, null,
                null, null, order, action, NOW);
        assertThat(prepared.operationId()).isEqualTo(REFUSED_INVOICE);
        lenient().when(states.findById(71L)).thenReturn(Optional.of(state));
        lenient().when(sender.recoverRecordedOutcomeFromChat(eq(REFUSED_INVOICE), any()))
                .thenReturn(ClientMessageSendResult.failed(ClientMessageDelivery.DELIVERY_REJECTED, "ack -1"));
        when(actions().releaseRejectedAction(any())).thenAnswer(inv -> {
            // Released together with the task's own changes, under the same order lock.
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return true;
        });
        return prepared;
    }

    private static OrderStatusNotificationService.PreparedAction refusedInvoiceAction() {
        return argThat(action -> action != null && REFUSED_INVOICE.equals(action.operationId())
                && Long.valueOf(5L).equals(action.orderId()) && "action:Опубликовано:Выставлен счет".equals(action.kind()));
    }

    @Test void aRefusedInvoiceReleasesItsOccurrenceSoTheNextAttemptIsANewSend() {
        refusedInvoice();
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);

        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.PROVIDER_REJECTED);

        verify(actions()).releaseRejectedAction(refusedInvoiceAction());
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.ACTIVE);
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getDeliveryToken()).isNull();
        assertThat(state.getLastErrorCode()).isEqualTo("whatsapp_group_unavailable");
        assertThat(state.getNextAttemptAt()).isNotNull();
        assertThat(state.getSentCount()).isZero();
        verify(actions(), never()).dispatchPreparedAction(any());
        verify(actions(), never()).applyPreparedAction(any(), any());
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void aRefusalReturnedByTheSendItselfReleasesTheOccurrenceToo() {
        var prepared = refusedInvoice();
        when(actions().dispatchPreparedAction(any()))
                .thenReturn(ClientMessageSendResult.failed(ClientMessageDelivery.DELIVERY_REJECTED, "ack -1"));

        service.dispatchScheduledDelivery(prepared, NOW);

        verify(actions()).releaseRejectedAction(refusedInvoiceAction());
        verify(actions(), never()).applyPreparedAction(any(), any());
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.ACTIVE);
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getLastErrorCode()).isEqualTo("whatsapp_group_unavailable");
    }

    @Test void aRefusalFoundAfterTheInvoiceTaskClosedReleasesTheOccurrenceWithoutReopeningTheTask() {
        refusedInvoice();
        state.setStatus(ScheduledMessageStateStatus.DONE);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode("order_status_changed");
        String envelope = state.getDeliveryEnvelope();
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));

        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(12));

        verify(actions()).releaseRejectedAction(refusedInvoiceAction());
        assertThat(state.getDeliveryStatus()).isEqualTo("REJECTED");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getLastErrorCode()).isEqualTo("order_status_changed");
        assertThat(state.getNextAttemptAt()).isNull();
        assertThat(state.getDeliveryEnvelope()).isEqualTo(envelope);
        assertThat(state.getSentCount()).isZero();
        verify(actions(), never()).dispatchPreparedAction(any());
        verify(actions(), never()).applyPreparedAction(any(), any());
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void aDecisionOnARefusedInvoiceIsSettledByTheRefusalWithoutTheManualSendNotice() {
        var prepared = refusedInvoice();
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);

        var outcome = service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.NOT_IN_CHAT, 4L, 17L, "");

        assertThat(outcome.message()).contains("уже вернула его в работу");
        verify(actions()).releaseRejectedAction(refusedInvoiceAction());
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.ACTIVE);
        assertThat(state.getDeliveryEnvelope()).isNull();
        verify(actions(), never()).dispatchPreparedAction(any());
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void aManagerWhoSentTheInvoiceByHandSettlesItWithoutTheSystemQueueingASecondOne() {
        var prepared = refusedInvoice();
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        var order = dependency(service, "orderRepository", OrderRepository.class).findByIdForMutation(5L).orElseThrow();

        var outcome = service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.SEEN_IN_CHAT, 4L, 17L,
                "отправила счёт вручную");

        // WhatsApp refused the system's copy, but the manager's own copy is in the chat: the refusal is not looked up,
        // the occurrence is not released and the invoice is settled as delivered.
        assertThat(outcome.message()).contains("засчитана");
        verify(sender, never()).recoverRecordedOutcomeFromChat(any(), any());
        verify(actions(), never()).releaseRejectedAction(any());
        verify(actions()).applyPreparedAction(eq(order), refusedInvoiceAction());
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getNextAttemptAt()).isNull();
        verify(actions(), never()).dispatchPreparedAction(any());
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void anOrdinaryMessageSeenInChatStillLetsAConfirmedRefusalWin() {
        var prepared = unconfirmed(ClientMessageScenario.CLIENT_TEXT_REMINDER);
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed(ClientMessageDelivery.DELIVERY_REJECTED, "ack -1"));

        var outcome = service.decide(71L, prepared.operationId(),
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.SEEN_IN_CHAT, 4L, 17L, "");

        assertThat(outcome.message()).contains("уже вернула его в работу");
        assertThat(state.getSentCount()).isZero();
        assertThat(state.getDeliveryEnvelope()).isNull();
        verifyNoInteractions(actions());
    }

    private OrderStatusNotificationService actions() {
        return dependency(service, "orderStatusNotificationService", OrderStatusNotificationService.class);
    }

    @Test void aDecisionOnAnotherOperationIsRefused() {
        unconfirmed(ClientMessageScenario.ARCHIVE_REORDER_OFFER);

        assertThatThrownBy(() -> service.decide(71L, "another-operation",
                com.hunt.otziv.client_messages.api.UncertainClientMessageDelivery.DeliveryDecision.CLOSE, 4L, 17L, null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.ACTIVE);
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
    }

    @Test void after24HoursWithoutReceiptTheAutoresponderSendsOnceMoreBySelfAndOnlyOnce() {
        unconfirmed(ClientMessageScenario.CLIENT_TEXT_REMINDER);
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));

        // Within the first day nothing changes: the system still waits for the receipt.
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusHours(6));
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getUncertainAutoResendAt()).isNull();

        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusHours(25));
        assertThat(state.getDeliveryStatus()).isNull();
        assertThat(state.getDeliveryEnvelope()).isNull();
        assertThat(state.getDispatchGeneration()).isEqualTo(1L);
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.UNCONFIRMED_RESEND_QUEUED);
        assertThat(state.getUncertainAutoResendAt()).isNotNull();

        // The new send stays unconfirmed too: no second automatic send, the manager decides.
        var second = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(sender.recoverRecordedOutcomeFromChat(eq(second.operationId()), any()))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_checked_no_receipt", "not found"));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusHours(60));
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getDispatchGeneration()).isEqualTo(1L);
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void archiveOffersKeepTheirOwnFollowupAndAreNotResentAutomatically() {
        unconfirmed(ClientMessageScenario.ARCHIVE_REORDER_OFFER);
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));

        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusHours(30));

        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getDispatchGeneration()).isZero();
        assertThat(state.getUncertainAutoResendAt()).isNull();
    }

    @Test void manualHandoffRefusesUnavailableHistory() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_unavailable", "gateway 503"));

        assertThatThrownBy(() -> service.handoffUncertainOrdinaryDelivery(71L, prepared.operationId(),
                4L, 17L, "Проверен чат, требуется связаться с клиентом"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.TRANSACTION_OUTCOME_UNCERTAIN);
        verifyNoInteractions(dependency(service, "jdbcTemplate", org.springframework.jdbc.core.JdbcTemplate.class));
    }

    @Test void backgroundReceiptCheckPreservesManualHandoffWhenProofIsMissing() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.MANUAL_DELIVERY_HANDOFF_PENDING);
        state.setLastErrorMessage("handoff audit note");
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_history_checked_no_receipt", "no proof"));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.MANUAL_DELIVERY_HANDOFF_PENDING);
        assertThat(state.getLastErrorMessage()).isEqualTo("handoff audit note");
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getNextAttemptAt()).isNull();
        assertThat(state.getSentCount()).isZero();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void handedOffOperationCanAcceptALateExactReceiptWithoutSending() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.MANUAL_DELIVERY_HANDOFF_PENDING);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "late-proof"));
        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.SENT_CONFIRMED);
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getDeliveryEnvelope()).isNull();
        verify(sender, never()).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void receiptCheckCannotRearmAnUnknownOperationFromAnAdmissionError() {
        var prepared = prepare("message", null);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(ClientMessageStateSafety.MANUAL_DELIVERY_HANDOFF_PENDING);
        when(states.findById(71L)).thenReturn(Optional.of(state));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.failed("gateway_not_ready", "not proof of this old attempt"));
        assertThat(service.recoverUncertainOrdinaryDelivery(71L))
                .isEqualTo(ScheduledClientMessageService.OrdinaryDeliveryRecoveryResult.UNRESOLVED);
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getLastErrorCode()).isEqualTo(ClientMessageStateSafety.MANUAL_DELIVERY_HANDOFF_PENDING);
        assertThat(state.getNextAttemptAt()).isNull();
    }

    @Test void lateReceiptForClosedTaskIsRecordedOnceWithoutBusinessEffectsOrResend() {
        state.setScenario(ClientMessageScenario.REVIEW_RECOVERY_NOTICE);
        var prepared = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, "recovered", null, null,
                "REVIEW_RECOVERY_NOTICE", 52L, null, null, NOW);
        state.setStatus(ScheduledMessageStateStatus.DONE);
        state.setLastErrorCode("canceled_by_user");
        String envelope = state.getDeliveryEnvelope();
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW)).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return ClientMessageSendResult.sent("WhatsApp", "confirmed-id");
        });
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(12));
        assertThat(state.getDeliveryStatus()).isEqualTo("SENT");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getLastErrorCode()).isEqualTo("canceled_by_user");
        assertThat(state.getNextAttemptAt()).isNull();
        assertThat(state.getDeliveryEnvelope()).isEqualTo(envelope);
        assertThat(state.getSentCount()).isEqualTo(1);
        verify(sender, times(1)).recoverRecordedOutcomeFromChat(prepared.operationId(), NOW);
        verifyNoMoreInteractions(sender);
        verifyNoInteractions(dependency(service, "reviewRecoveryTaskService", ReviewRecoveryTaskService.class));
        verifyNoInteractions(dependency(service, "whatsAppAuthAlertService", com.hunt.otziv.whatsapp.service.WhatsAppAuthAlertService.class));
    }

    @Test void closedTaskWithNoReceiptOrProvenUnsentNeverReopens() {
        var prepared = prepare("message", null);
        state.setStatus(ScheduledMessageStateStatus.DONE);
        state.setLastErrorCode("canceled_by_user");
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW)).thenReturn(ClientMessageOperationFence.unknown(),
                ClientMessageSendResult.failed("gateway_not_ready", "before dispatch"));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(12));
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getLastErrorCode()).isEqualTo("canceled_by_user");
        assertThat(state.getSentCount()).isZero();
        assertThat(state.getNextAttemptAt()).isNull();
        verify(sender, times(2)).recoverRecordedOutcomeFromChat(prepared.operationId(), NOW);
        verifyNoMoreInteractions(sender);
    }

    @Test void aNewerPreparationAfterCandidateSelectionCannotBeReclassifiedUnknown() {
        prepare("message", null);
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        state.setDeliveryPreparedAt(NOW.plusMinutes(6));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        assertThat(state.getDeliveryStatus()).isEqualTo("PREPARED");
        verifyNoInteractions(sender);
    }

    @Test void corruptSnapshotRetainsUnknownBackoffAndNeverCallsProvider() {
        prepare("message", null);
        state.setDeliveryEnvelope("{broken JSON");
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        assertThat(state.getDeliveryStatus()).isEqualTo("UNKNOWN");
        assertThat(state.getDeliveryRecoveryCheckedAt()).isEqualTo(NOW.plusMinutes(6));
        assertThat(state.getNextAttemptAt()).isNull();
        verifyNoInteractions(sender);
    }

    @Test void lateProviderResultCannotFinalizeAnotherOccurrence() {
        var prepared = prepare("message", null);
        state.setDeliveryToken("replacement-token");
        Boolean applied = ReflectionTestUtils.invokeMethod(service, "finalizeScheduledDelivery", prepared,
                ClientMessageSendResult.sent("Telegram", "42"), NOW, 1L);
        assertThat(applied).isFalse();
        assertThat(state.getSentCount()).isZero();
        verify(states, never()).lockDispatchBudget();
    }

    @Test void providerRunsOutsideTransactionWhileFinalizeRunsInFreshTransaction() {
        var prepared = prepare("message", null);
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(state.getDeliveryStatus()).isEqualTo("PREPARED");
            return ClientMessageSendResult.sent("Telegram", "42");
        });
        when(states.lockDispatchBudget()).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return 1;
        });
        service.dispatchScheduledDelivery(prepared, NOW);
        assertThat(state.getSentCount()).isEqualTo(1);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { assertThatThrownBy(() -> service.dispatchScheduledDelivery(prepared, NOW)).isInstanceOf(IllegalStateException.class); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        verify(sender, times(1)).deliverWithOperationId(any(), any(), any(), any(), any(), any());
    }

    @Test void recoveryNoticeSuccessKeepsItsBusinessSideEffect() {
        state.setScenario(ClientMessageScenario.REVIEW_RECOVERY_NOTICE);
        state.setTargetKey("review-recovery:batch:52");
        var prepared = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, "recovered", null, null,
                "REVIEW_RECOVERY_NOTICE", 52L, null, null, NOW);
        when(sender.deliverWithOperationId(any(), any(), any(), any(), any(), any())).thenReturn(ClientMessageSendResult.sent("Telegram", "42"));
        service.dispatchScheduledDelivery(prepared, NOW);
        verify(dependency(service, "reviewRecoveryTaskService", ReviewRecoveryTaskService.class)).markClientNotifiedAutomatically(52L);
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
    }

    @Test void lateInvoiceReceiptCannotChangePaidOrderOrSendAnotherInvoice() {
        state.setOrderId(5L);
        state.setScenario(ClientMessageScenario.PAYMENT_INVOICE_RETRY);
        var order = Order.builder().id(5L).clientMessageGeneration(10)
                .status(OrderStatus.builder().title("Оплачено").build()).build();
        when(dependency(service, "orderRepository", OrderRepository.class).findByIdForMutation(5L)).thenReturn(Optional.of(order));
        var action = new OrderStatusNotificationService.PreparedAction(5L, "Опубликовано", "Выставлен счет", 9,
                "action:Опубликовано:Выставлен счет", "retired-invoice-occurrence", null, "client", "group", "1400 руб.",
                null, null, null, List.of());
        var prepared = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, action.message(), null, null,
                null, null, order, action, NOW);
        state.setStatus(ScheduledMessageStateStatus.DONE);
        state.setDeliveryStatus("UNKNOWN");
        state.setLastErrorCode(null);
        String envelope = state.getDeliveryEnvelope();
        when(states.findRecoverablePreparedIdsWithBackoff(any(), any(), any(), any(), any(), any())).thenReturn(List.of(71L));
        when(sender.recoverRecordedOutcomeFromChat(prepared.operationId(), NOW))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "confirmed-invoice-id"));

        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(6));
        ReflectionTestUtils.invokeMethod(service, "recoverOrdinaryDeliveries", NOW.plusMinutes(12));

        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        assertThat(state.getDeliveryStatus()).isEqualTo("SENT");
        assertThat(state.getDeliveryEnvelope()).isEqualTo(envelope);
        assertThat(state.getSentCount()).isEqualTo(1);
        assertThat(state.getNextAttemptAt()).isNull();
        assertThat(order.getStatus().getTitle()).isEqualTo("Оплачено");
        verify(sender).recoverRecordedOutcomeFromChat(prepared.operationId(), NOW);
        verifyNoMoreInteractions(sender);
        verifyNoInteractions(dependency(service, "orderStatusNotificationService", OrderStatusNotificationService.class));
    }

    @Test void actionRetriesUseTheirFrozenOccurrenceAndFinalizeOrderActionOnlyAfterSuccess() {
        state.setOrderId(5L);
        state.setScenario(ClientMessageScenario.PAYMENT_INVOICE_RETRY);
        var order = Order.builder().id(5L).clientMessageGeneration(4).status(OrderStatus.builder().title("Опубликовано").build()).build();
        when(dependency(service, "orderRepository", OrderRepository.class).findByIdForMutation(5L)).thenReturn(Optional.of(order));
        var actions = dependency(service, "orderStatusNotificationService", OrderStatusNotificationService.class);
        var action = new OrderStatusNotificationService.PreparedAction(5L, "Опубликовано", "Выставлен счет", 4,
                "action:Опубликовано:Выставлен счет", "existing-order-occurrence", null, "client", "group", "1200 руб.",
                "+79991112233", null, null, List.of());
        var prepared = ReflectionTestUtils.<ScheduledClientMessageService.PreparedScheduledDelivery>invokeMethod(service,
                "persistScheduledDelivery", state, company, manager, action.message(), action.copy(), null,
                null, null, order, action, NOW);
        when(actions.dispatchPreparedAction(action)).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return ClientMessageSendResult.sent("Telegram", "42");
        });
        service.dispatchScheduledDelivery(prepared, NOW);
        verify(actions).applyPreparedAction(order, action);
        verify(actions).notifyPreparedActionOutcome(eq(action), any());
        verify(actions, never()).releaseRejectedAction(any());
        assertThat(prepared.operationId()).isEqualTo("existing-order-occurrence");
        assertThat(state.getStatus()).isEqualTo(ScheduledMessageStateStatus.DONE);
        verifyNoInteractions(sender);
    }
}
