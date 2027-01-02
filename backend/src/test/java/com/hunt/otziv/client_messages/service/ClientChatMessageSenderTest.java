package com.hunt.otziv.client_messages.service;

import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import com.hunt.otziv.client_messages.dto.TelegramTransferCopyButton;
import com.hunt.otziv.maxbot.service.MaxBotClient;
import com.hunt.otziv.t_telegrambot.service.TelegramService;
import com.hunt.otziv.whatsapp.service.service.WhatsAppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class ClientChatMessageSenderTest {

    @Test
    void sandboxRequiresAnExplicitlyEmptyReceiptBeforeRetiringAnOperation() {
        String url = "http://paper-invoice-fixture:8099";
        String operation = "invoice-message:439:sandbox";
        var env = new org.springframework.mock.env.MockEnvironment()
                .withProperty("paper-invoices.fixture-url", url);
        env.setActiveProfiles("payment-sandbox", "paper-invoice-fixture");
        try (var ignored = org.mockito.Mockito.mockConstruction(org.springframework.web.client.RestTemplate.class,
                (rest, context) -> when(rest.postForObject(url + "/delivery-receipt",
                        java.util.Map.of("operationId", operation), java.util.Map.class))
                        .thenReturn(java.util.Map.of())
                        .thenReturn(java.util.Map.of("messageId", "accepted"))
                        .thenReturn(java.util.Map.of("rejected", true))
                        .thenReturn(null)
                        .thenThrow(new IllegalStateException("unavailable")))) {
            var sender = new LocalPaperInvoiceDeliveryConfiguration().localPaperInvoiceMessageSender(env);
            assertFalse(sender.hasNoRecordedOperation(""));
            assertTrue(sender.hasNoRecordedOperation(operation));
            assertFalse(sender.hasNoRecordedOperation(operation));
            assertFalse(sender.hasNoRecordedOperation(operation));
            assertFalse(sender.hasNoRecordedOperation(operation));
            assertFalse(sender.hasNoRecordedOperation(operation));
        }
    }

    @Mock private WhatsAppService whatsAppService;
    @Mock private TelegramService telegramService;
    @Mock private MaxBotClient maxBotClient;

    private ClientChatMessageSender sender;
    private com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations businessOperations;
    private ClientMessageOperationFence operationFence;
    private TelegramTransferCopyButton copyButton;
    private PublicationProgressPreferenceService progressPreferences;
    private com.hunt.otziv.whatsapp.service.WhatsAppDeliveryRouteRecovery routeRecovery;

    @BeforeEach
    void setUp() {
        businessOperations = mock(com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.class);
        lenient().when(businessOperations.freezeForDispatch(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenAnswer(call -> new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                        call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4)));
        operationFence = mock(ClientMessageOperationFence.class);
        lenient().when(operationFence.execute(anyString(), anyString(), nullable(String.class), anyString(), any()))
                .thenAnswer(call -> call.<java.util.function.Supplier<ClientMessageSendResult>>getArgument(4).get());
        progressPreferences = mock(PublicationProgressPreferenceService.class);
        routeRecovery = mock(com.hunt.otziv.whatsapp.service.WhatsAppDeliveryRouteRecovery.class);
        sender = new ClientChatMessageSender(whatsAppService, telegramService, maxBotClient, businessOperations, operationFence, progressPreferences, routeRecovery);
        copyButton = TelegramTransferCopyButton.fromFrozenTransferNumber("2202208238396676").orElseThrow();
    }

    @Test void stoppedInaccessibleContactBlocksNewMessageBeforeAnyProviderIntent() {
        var contacts=mock(com.hunt.otziv.client_messages.api.ClientContactHealth.class);
        org.springframework.test.util.ReflectionTestUtils.setField(sender,"contactHealth",contacts);
        when(contacts.holdNewMessage(any(),any(),any())).thenReturn(true);
        var company=company("https://t.me/example",12345L,null);company.setId(7L);
        var result=sender.sendWithOperationId(company,"vika","group","new offer",null,"offer:7");
        assertEquals(com.hunt.otziv.client_messages.api.ClientContactHealth.HELD_CODE,result.errorCode());
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
        verify(operationFence,never()).execute(any(),any(),any(),any(),any());
        org.mockito.Mockito.verifyNoInteractions(telegramService,whatsAppService,maxBotClient);
    }

    @Test void oldUnknownRemainsUnknownWhenContactIsExcludedAndNeverDispatches() {
        var contacts=mock(com.hunt.otziv.client_messages.api.ClientContactHealth.class);
        org.springframework.test.util.ReflectionTestUtils.setField(sender,"contactHealth",contacts);
        var saved=new ClientMessageOperationFence.Snapshot("old:7","TELEGRAM","UNKNOWN","d","e","claim",null);
        when(operationFence.lookup("old:7")).thenReturn(java.util.Optional.of(saved));
        when(operationFence.execute(eq("old:7"),any(),any(),any(),any())).thenReturn(ClientMessageOperationFence.unknown());
        var result=sender.sendWithOperationId(company("https://t.me/example",12345L,null),"vika","group","offer",null,"old:7");
        assertEquals("operation_unknown",result.errorCode());
        org.mockito.Mockito.verifyNoInteractions(telegramService,whatsAppService,maxBotClient,contacts);
    }

    @Test void absenceCheckFailsClosedAndNeverContactsAProvider() {
        assertTrue(sender.hasNoRecordedOperation("not-started"));
        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage("wa", "sender", "send-group", "group", "body");
        when(businessOperations.findFrozen("wa")).thenReturn(java.util.Optional.of(frozen));
        assertFalse(sender.hasNoRecordedOperation("wa"));
        var unknown = new ClientMessageOperationFence.Snapshot("tg", "TELEGRAM", "UNKNOWN", "d", "e", "claim", null);
        when(operationFence.lookup("tg")).thenReturn(java.util.Optional.of(unknown));
        assertFalse(sender.hasNoRecordedOperation("tg"));
        when(operationFence.lookup("unavailable")).thenThrow(new IllegalStateException("database unavailable"));
        assertFalse(sender.hasNoRecordedOperation("unavailable"));
        assertFalse(sender.hasNoRecordedOperation(null));
        org.mockito.Mockito.verifyNoInteractions(whatsAppService, telegramService, maxBotClient);
    }

    @ParameterizedTest @ValueSource(strings={"NOT_FOUND","UNKNOWN","RUNNING","SUCCEEDED","unavailable"})
    void gatewayRejectionCheckRejectsUncertainStartedAndUnavailableReceipts(String state) {
        when(businessOperations.findFrozen("old")).thenReturn(java.util.Optional.of(
                new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage("old","sender","send-group","group","body")));
        if (state.equals("unavailable")) when(whatsAppService.getOperationStatus("sender","old")).thenThrow(new IllegalStateException());
        else when(whatsAppService.getOperationStatus("sender","old")).thenReturn(
                new com.hunt.otziv.whatsapp.dto.WhatsAppOperationStatus("old",state,null));
        assertEquals(state.equals("NOT_FOUND"),sender.confirmsUnsentGatewayRejection("old"));
        verify(whatsAppService,never()).sendMessageToGroup(any(),any(),any(),any());
    }

    @Test
    void publicationProgressFencesExactTextAndKeyboardAndRequiresPositiveReceipt() {
        Company company = company("https://t.me/example", 12345L, null);
        company.setId(7L);
        when(progressPreferences.appendTelegramOptOutHint("published")).thenReturn("published + hint");
        when(progressPreferences.disableCallbackData(7L)).thenReturn("disable:7");
        when(telegramService.sendMessageOnceWithInlineKeyboardMessageId(eq(12345L), eq("published + hint"), isNull(), anyList()))
                .thenReturn(java.util.Optional.of(91));
        ClientMessageSendResult result = sender.sendPublicationProgressWithOperationId(company, "c", "g", "published", true, "progress:7");
        assertTrue(result.sent()); assertEquals("91", result.messageId());
        verify(operationFence).execute(eq("progress:7"), eq("TELEGRAM"), eq("12345"),
                argThat(value -> value.contains("published + hint") && value.contains("disable:7")
                        && value.contains(PublicationProgressPreferenceService.DISABLE_BUTTON_TEXT)), any());
        verify(telegramService).sendMessageOnceWithInlineKeyboardMessageId(eq(12345L), eq("published + hint"), isNull(),
                argThat(rows -> rows.size() == 1 && rows.get(0).size() == 1
                        && "disable:7".equals(rows.get(0).get(0).getCallbackData())));
        verify(telegramService, never()).sendMessage(anyLong(), anyString());
    }

    @Test
    void publicationProgressUnknownBarrierPreventsResendAfterPlatformAndTemplateChange() {
        Company company = company("https://chat.whatsapp.com/replacement", null, null);
        var pending = new ClientMessageOperationFence.Snapshot("progress:7", "TELEGRAM", "UNKNOWN", "d", "e", "t", null);
        when(operationFence.lookup("progress:7")).thenReturn(java.util.Optional.of(pending));
        when(operationFence.execute(eq("progress:7"), eq("TELEGRAM"), isNull(), anyString(), any()))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "pending reconciliation"));
        assertFalse(sender.sendPublicationProgressWithOperationId(company, "new", "new", "changed", false, "progress:7").sent());
        org.mockito.Mockito.verifyNoInteractions(telegramService, whatsAppService, maxBotClient);
    }

    @Test
    void publicationProgressWithoutControlsDoesNotInventAKeyboardOrAcceptMissingReceipt() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboardMessageId(eq(12345L), eq("published"), isNull(), eq(java.util.List.of())))
                .thenReturn(java.util.Optional.of(0));
        assertFalse(sender.sendPublicationProgressWithOperationId(company, "c", "g", "published", false, "progress:7").sent());
        org.mockito.Mockito.verifyNoInteractions(progressPreferences);
    }

    @Test
    void telegramPaymentUsesNativeCopyTextButton() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageWithCopyTextButton(
                12345L, "Счет и номер 2202208238396676",
                "Скопировать номер карты", "2202208238396676"
        )).thenReturn(true);

        ClientMessageSendResult result = sender.send(
                company, "manager", "whatsapp-group",
                "Счет и номер 2202208238396676", copyButton
        );

        assertTrue(result.sent());
        verify(telegramService).sendMessageWithCopyTextButton(
                12345L, "Счет и номер 2202208238396676",
                "Скопировать номер карты", "2202208238396676"
        );
        verify(telegramService, never()).sendMessage(12345L, "Счет и номер 2202208238396676");
        verify(telegramService, never()).sendMessage(12345L, "2202208238396676");
    }

    @Test
    void changedCompanyPlatformCannotRedirectAnExistingWhatsAppOccurrence() {
        Company company = company("https://t.me/replacement", 12345L, null);
        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                "stable-operation", "original-client", "send-group", "original-group", "original invoice");
        when(businessOperations.findFrozen("stable-operation")).thenReturn(java.util.Optional.of(frozen));
        when(whatsAppService.sendMessageToGroup("original-client", "original-group", "original invoice", "stable-operation"))
                .thenReturn(receipt("stable-operation"));
        assertTrue(sender.sendWithOperationId(company, "new-client", "new-group", "new text", copyButton, "stable-operation").sent());
        verify(whatsAppService).sendMessageToGroup("original-client", "original-group", "original invoice", "stable-operation");
        verifyNoMoreInteractions(whatsAppService);
        org.mockito.Mockito.verifyNoInteractions(telegramService, maxBotClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TELEGRAM", "MAX"})
    void persistedNonIdempotentAttemptCannotBeRedirectedToNewWhatsAppChat(String platform) {
        Company company = company("https://chat.whatsapp.com/new", 12345L, 98765L);
        var barrier = new ClientMessageOperationFence.Snapshot("stable-operation", platform, "UNKNOWN", "destination", "envelope", "token", null);
        when(operationFence.lookup("stable-operation")).thenReturn(java.util.Optional.of(barrier));
        when(operationFence.execute(eq("stable-operation"), eq(platform), anyString(), anyString(), any()))
                .thenReturn(ClientMessageSendResult.failed("operation_unknown", "reconcile"));
        assertFalse(sender.sendWithOperationId(company, "new-client", "new-group", "new invoice", copyButton, "stable-operation").sent());
        org.mockito.Mockito.verifyNoInteractions(whatsAppService, telegramService, maxBotClient, businessOperations);
    }

    @Test
    void persistentFenceIncludesPaymentCopyMetadataInEnvelopeBeforeDispatch() throws Exception {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(eq(12345L), eq("invoice"), isNull(), any()))
                .thenReturn(TelegramService.SendOnceResult.sent(77));
        assertTrue(sender.sendWithOperationId(company, "client", "group", "invoice", copyButton, "stable-operation").sent());
        var envelope = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(operationFence).execute(eq("stable-operation"), eq("TELEGRAM"), eq("12345"), envelope.capture(), any());
        var fields = new com.fasterxml.jackson.databind.ObjectMapper().readTree(envelope.getValue());
        assertEquals("invoice", fields.get(0).asText());
        assertEquals(copyButton.text(), fields.get(1).asText());
        assertEquals(copyButton.copyText(), fields.get(2).asText());
    }

    @Test
    void whatsappSendsCopyValueAsSeparateMessageWhenCopyMetadataExists() {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        String message = "Счет";
        when(whatsAppService.sendMessageToGroup("manager", "whatsapp-group", message))
                .thenReturn("ok");
        when(whatsAppService.sendMessageToGroup("manager", "whatsapp-group", "2202208238396676"))
                .thenReturn("ok");

        ClientMessageSendResult result = sender.send(
                company, "manager", "whatsapp-group", message, copyButton
        );

        assertTrue(result.sent());
        InOrder delivery = inOrder(whatsAppService);
        delivery.verify(whatsAppService).sendMessageToGroup("manager", "whatsapp-group", message);
        delivery.verify(whatsAppService).sendMessageToGroup(
                "manager", "whatsapp-group", "2202208238396676"
        );
        verify(telegramService, never()).sendMessageWithCopyTextButton(
                12345L, message, "Скопировать номер карты", "2202208238396676"
        );
    }

    @Test
    void maxSendsCopyValueAsSeparateMessageWhenCopyMetadataExists() {
        Company company = company("https://max.ru/example", null, 98765L);
        String message = "Счет";
        when(maxBotClient.sendMessageToChat(98765L, message)).thenReturn(true);
        when(maxBotClient.sendMessageToChat(98765L, "2202208238396676")).thenReturn(true);

        ClientMessageSendResult result = sender.send(
                company, "manager", "whatsapp-group", message, copyButton
        );

        assertTrue(result.sent());
        InOrder delivery = inOrder(maxBotClient);
        delivery.verify(maxBotClient).sendMessageToChat(98765L, message);
        delivery.verify(maxBotClient).sendMessageToChat(98765L, "2202208238396676");
        verify(telegramService, never()).sendMessageWithCopyTextButton(
                98765L, message, "Скопировать номер карты", "2202208238396676"
        );
    }

    @Test
    void copyOnlyFailureDoesNotFailSuccessfulPrimaryMessage() {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        when(whatsAppService.sendMessageToGroup("manager", "whatsapp-group", "Счет")).thenReturn("ok");
        when(whatsAppService.sendMessageToGroup("manager", "whatsapp-group", "2202208238396676"))
                .thenReturn("error");

        ClientMessageSendResult result = sender.send(
                company, "manager", "whatsapp-group", "Счет", copyButton
        );

        assertTrue(result.sent());
        verify(whatsAppService).sendMessageToGroup("manager", "whatsapp-group", "2202208238396676");
    }

    @Test
    void primaryFailureDoesNotSendCopyOnlyMessage() {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        when(whatsAppService.sendMessageToGroup("manager", "whatsapp-group", "Счет")).thenReturn("error");

        ClientMessageSendResult result = sender.send(
                company, "manager", "whatsapp-group", "Счет", copyButton
        );

        assertFalse(result.sent());
        verify(whatsAppService, never()).sendMessageToGroup(
                "manager", "whatsapp-group", "2202208238396676"
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "pending", "running", "unexpected_future_state"})
    void unconfirmedGatewayStatusCannotBecomeKnownUnsentEvenWithAMisleadingCode(String status) {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        when(whatsAppService.sendMessageToGroup("manager", "group", "fixture", "stable-operation"))
                .thenReturn("{\"status\":\"" + status + "\",\"code\":\"gateway_not_ready\"}");

        ClientMessageSendResult result = sender.sendWithOperationId(
                company, "manager", "group", "fixture", null, "stable-operation");

        assertFalse(result.sent());
        assertFalse(ClientChatMessageSender.isKnownUnsent(result));
        assertEquals(status.equals("pending") ? "operation_pending" : "operation_unknown", result.errorCode());
    }

    @Test
    void retryUsesTheCommittedEnvelopeAfterTemplateAndDestinationChange() {
        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                "stable-operation", "original-manager", "send-group", "original-group", "original-message");
        when(businessOperations.freezeForDispatch(eq("stable-operation"), anyString(), eq("send-group"), anyString(), anyString()))
                .thenReturn(frozen);
        when(whatsAppService.sendMessageToGroup("original-manager", "original-group", "original-message", "stable-operation"))
                .thenReturn(receipt("stable-operation"));
        var company = company("https://chat.whatsapp.com/example", null, null);
        assertTrue(sender.sendWithOperationId(company, "new-manager", "new-group", "new-template", null, "stable-operation").sent());
        verify(whatsAppService).sendMessageToGroup("original-manager", "original-group", "original-message", "stable-operation");
        verifyNoMoreInteractions(whatsAppService);
    }

    @Test
    void failedDurableReservationNeverCallsProvider() {
        when(businessOperations.freezeForDispatch(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("storage unavailable"));
        var result = sender.sendWithOperationId(company("https://chat.whatsapp.com/example", null, null),
                "manager", "group", "message", null, "stable-operation");
        assertFalse(result.sent());
        verifyNoMoreInteractions(whatsAppService);
    }

    @Test
    void durableOperationKeyAlsoScopesTheOptionalCopyMessage() {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        when(whatsAppService.sendMessageToGroup("manager", "group", "fixture", "stable-operation"))
                .thenReturn(receipt("stable-operation"));
        when(whatsAppService.sendMessageToGroup("manager", "group", copyButton.copyText(), "stable-operation:copy"))
                .thenReturn(receipt("stable-operation:copy"));

        assertTrue(sender.sendWithOperationId(company, "manager", "group", "fixture", copyButton,
                "stable-operation").sent());
        verify(whatsAppService).sendMessageToGroup("manager", "group", "fixture", "stable-operation");
        verify(whatsAppService).sendMessageToGroup("manager", "group", copyButton.copyText(), "stable-operation:copy");
    }

    @ParameterizedTest
    @ValueSource(strings = {"operation_unknown", "operation_pending", "operation_running",
            "operation_result_not_durable", "operation_payload_conflict", "telegram_exception",
            "max_exception", "unrecognized_future_failure"})
    void onlyProvenAdmissionFailuresPermitPaymentSourceRelease(String code) {
        assertFalse(ClientChatMessageSender.isKnownUnsent(ClientMessageSendResult.failed(code, "fixture")));
        assertTrue(ClientChatMessageSender.isKnownUnsent(ClientMessageSendResult.failed("gateway_not_ready", "fixture")));
        assertFalse(ClientChatMessageSender.isKnownUnsent(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ok", "{\"status\":\"ok\"}",
            "{\"status\":\"ok\",\"operationId\":\"other\",\"state\":\"SUCCEEDED\",\"messageId\":\"fixture\"}",
            "{\"status\":\"ok\",\"operationId\":\"stable-operation\",\"state\":\"RUNNING\",\"messageId\":\"fixture\"}",
            "{\"status\":\"ok\",\"operationId\":\"stable-operation\",\"state\":\"SUCCEEDED\"}",
            "{\"status\":\"ok\",\"operationId\":\"stable-operation\",\"state\":\"SUCCEEDED\",\"messageId\":true}",
            "{\"status\":\"ok\",\"operationId\":\"stable-operation\",\"state\":\"SUCCEEDED\",\"messageId\":0}"})
    void keyedReplyRequiresReceiptForTheSameCompletedOperation(String body) {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        when(whatsAppService.sendMessageToGroup("manager", "group", "fixture", "stable-operation")).thenReturn(body);
        var result = sender.sendToPlatformWithOperationId(
                com.hunt.otziv.client_chat_control.model.ClientChatPlatform.WHATSAPP, company,
                "manager", "group", "group", "fixture", "stable-operation");
        assertEquals("operation_unknown", result.errorCode());
        assertFalse(result.sent());
    }

    @Test
    void keyedReplyAcceptsOnlyItsMatchingReceipt() {
        Company company = company("https://chat.whatsapp.com/example", null, null);
        when(whatsAppService.sendMessageToGroup("manager", "group", "fixture", "stable-operation"))
                .thenReturn(receipt("stable-operation"));
        var result = sender.sendToPlatformWithOperationId(
                com.hunt.otziv.client_chat_control.model.ClientChatPlatform.WHATSAPP, company,
                "manager", "group", "group", "fixture", "stable-operation");
        assertTrue(result.sent());
        assertEquals("fixture", result.messageId());
    }

    @Test
    void keyedTelegramReplyUsesOneAttemptAndRequiresPositiveMessageId() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of()))
                .thenReturn(TelegramService.SendOnceResult.sent(81));

        var result = sender.sendToPlatformWithOperationId(
                com.hunt.otziv.client_chat_control.model.ClientChatPlatform.TELEGRAM,
                company, null, null, "12345", "fixture", "stable-operation");

        assertTrue(result.sent());
        assertEquals("81", result.messageId());
        verify(telegramService).sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of());
        verifyNoMoreInteractions(telegramService);
    }

    @Test
    void keyedTelegramUnconfirmedAttemptRemainsUnknownWithoutLegacyRetry() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of()))
                .thenReturn(TelegramService.SendOnceResult.unknown());

        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");

        assertFalse(result.sent());
        assertFalse(ClientChatMessageSender.isKnownUnsent(result));
        assertEquals("operation_unknown", result.errorCode());
        verify(telegramService).sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of());
        verifyNoMoreInteractions(telegramService);
    }

    @Test
    void keyedTelegramExceptionRemainsUnknownWithoutRetry() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of()))
                .thenThrow(new IllegalStateException("fixture timeout"));

        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");

        assertFalse(result.sent());
        assertFalse(ClientChatMessageSender.isKnownUnsent(result));
        verify(telegramService).sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of());
        verifyNoMoreInteractions(telegramService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"chat_not_found", "bot_removed", "bot_blocked", "chat_permission_denied"})
    void keyedTelegramChatRefusalIsReportedAsNotSentWithItsReason(String reason) {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of()))
                .thenReturn(TelegramService.SendOnceResult.refused(reason));

        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");

        assertFalse(result.sent());
        assertEquals(ClientChatMessageSender.TELEGRAM_CHAT_UNAVAILABLE, result.errorCode());
        assertTrue(result.errorMessage().contains("Сообщение не отправлено"), result.errorMessage());
        verify(telegramService).sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of());
        verifyNoMoreInteractions(telegramService);
    }

    @ParameterizedTest
    @ValueSource(strings = {TelegramService.SEND_ONCE_SENDING_DISABLED, TelegramService.SEND_ONCE_NOT_CONFIGURED})
    void keyedTelegramWithoutTransportIsReportedAsNotConfigured(String refusal) {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of()))
                .thenReturn(TelegramService.SendOnceResult.refused(refusal));

        var result = sender.sendToPlatformWithOperationId(
                com.hunt.otziv.client_chat_control.model.ClientChatPlatform.TELEGRAM,
                company, null, null, "12345", "fixture", "stable-operation");

        assertFalse(result.sent());
        assertEquals(ClientChatMessageSender.TELEGRAM_NOT_CONFIGURED, result.errorCode());
    }

    @Test
    void keyedTelegramUnrecognisedRefusalLabelStaysUnknown() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(12345L, "fixture", null, java.util.List.of()))
                .thenReturn(TelegramService.SendOnceResult.refused("future_reason"));

        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");

        assertEquals("operation_unknown", result.errorCode());
        assertFalse(ClientChatMessageSender.isKnownUnsent(result));
    }

    /**
     * The fence records FAILED_KNOWN only for codes in ClientMessageDelivery.isKnownUnsent; then the same
     * occurrence may be tried again. A refusal is not permanent: the chat can be fixed and the bot returned.
     */
    @ParameterizedTest
    @ValueSource(strings = {ClientChatMessageSender.TELEGRAM_CHAT_UNAVAILABLE, ClientChatMessageSender.TELEGRAM_NOT_CONFIGURED,
            ClientChatMessageSender.MAX_CHAT_UNAVAILABLE})
    void definitiveProviderRefusalIsKnownUnsentAndMayBeRetried(String code) {
        var result = ClientMessageSendResult.failed(code, "fixture");
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
        assertFalse(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isPermanentlyUnsent(result));
    }

    @Test
    void keyedTelegramPreservesNativeCopyButtonInTheSingleRequest() {
        Company company = company("https://t.me/example", 12345L, null);
        when(telegramService.sendMessageOnceWithInlineKeyboard(eq(12345L), eq("fixture"), isNull(), anyList()))
                .thenAnswer(call -> {
                    var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(call.getArgument(3));
                    assertEquals("Скопировать номер карты", json.path(0).path(0).path("text").asText());
                    assertEquals(copyButton.copyText(), json.path(0).path(0).path("copy_text").path("text").asText());
                    return TelegramService.SendOnceResult.sent(82);
                });

        assertTrue(sender.sendWithOperationId(company, null, null, "fixture", copyButton, "stable-operation").sent());

        verify(telegramService).sendMessageOnceWithInlineKeyboard(eq(12345L), eq("fixture"), isNull(), anyList());
        verifyNoMoreInteractions(telegramService);
    }

    @Test
    void keyedTelegramOversizeIsRejectedBeforeAnyPartialChunkCanBeSent() {
        var result = sender.sendWithOperationId(company("https://t.me/example", 12345L, null),
                null, null, "x".repeat(4097), null, "stable-operation");
        assertFalse(result.sent());
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
        assertEquals("payload_too_large", result.errorCode());
        verifyNoMoreInteractions(telegramService);
    }

    @Test
    void keyedMaxExplicitPlatformUsesOnlyReceiptReturningSingleAttempt() {
        Company company = company("https://max.ru/example", null, 98765L);
        when(maxBotClient.sendMessageToChatOnce(98765L, "fixture"))
                .thenReturn(new MaxBotClient.SendOnceResult("mid.fixture_81", null));
        var result = sender.sendToPlatformWithOperationId(
                com.hunt.otziv.client_chat_control.model.ClientChatPlatform.MAX,
                company, null, null, "98765", "fixture", "stable-operation");
        assertTrue(result.sent());
        assertEquals("mid.fixture_81", result.messageId());
        verify(maxBotClient).sendMessageToChatOnce(98765L, "fixture");
        verifyNoMoreInteractions(maxBotClient);
    }

    @Test
    void keyedMaxUnknownDoesNotRetryFallbackOrSendTheCopyMessage() {
        Company company = company("https://max.ru/example", null, 98765L);
        when(maxBotClient.sendMessageToChatOnce(98765L, "fixture"))
                .thenReturn(new MaxBotClient.SendOnceResult(null, "operation_unknown"));
        var result = sender.sendWithOperationId(company, null, null, "fixture", copyButton, "stable-operation");
        assertFalse(result.sent());
        assertFalse(ClientChatMessageSender.isKnownUnsent(result));
        assertEquals("operation_unknown", result.errorCode());
        verify(maxBotClient).sendMessageToChatOnce(98765L, "fixture");
        verifyNoMoreInteractions(maxBotClient, whatsAppService, telegramService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"payload_too_large", "invalid_request", "max_not_configured"})
    void keyedMaxLocalPreflightFailureIsKnownUnsent(String code) {
        Company company = company("https://max.ru/example", null, 98765L);
        when(maxBotClient.sendMessageToChatOnce(98765L, "fixture"))
                .thenReturn(new MaxBotClient.SendOnceResult(null, code));
        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");
        assertFalse(result.sent());
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
        assertEquals(code, result.errorCode());
        verify(maxBotClient).sendMessageToChatOnce(98765L, "fixture");
        verifyNoMoreInteractions(maxBotClient);
    }

    @Test
    void keyedMaxChatRefusalIsReportedWithItsReasonAndSkipsTheCopyMessage() {
        Company company = company("https://max.ru/example", null, 98765L);
        when(maxBotClient.sendMessageToChatOnce(98765L, "fixture"))
                .thenReturn(new MaxBotClient.SendOnceResult(null, MaxBotClient.CHAT_UNAVAILABLE));

        var result = sender.sendWithOperationId(company, null, null, "fixture", copyButton, "stable-operation");

        assertFalse(result.sent());
        assertEquals(ClientChatMessageSender.MAX_CHAT_UNAVAILABLE, result.errorCode());
        assertTrue(result.errorMessage().contains("Сообщение не отправлено"), result.errorMessage());
        verify(maxBotClient).sendMessageToChatOnce(98765L, "fixture");
        verifyNoMoreInteractions(maxBotClient, telegramService, whatsAppService);
    }

    @Test
    void fencedKnownUnsentAttemptKeepsTheReasonTheProviderJustGave() {
        Company company = company("https://max.ru/example", null, 98765L);
        when(maxBotClient.sendMessageToChatOnce(98765L, "fixture"))
                .thenReturn(new MaxBotClient.SendOnceResult(null, "max_not_configured"));
        // The real ledger answers a FAILED_KNOWN attempt with its code and a generic text.
        when(operationFence.execute(eq("stable-operation"), eq("MAX"), eq("98765"), anyString(), any()))
                .thenAnswer(call -> {
                    call.<java.util.function.Supplier<ClientMessageSendResult>>getArgument(4).get();
                    return ClientMessageSendResult.failed("max_not_configured", "ledger text");
                });

        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");

        assertEquals("max_not_configured", result.errorCode());
        assertEquals("MAX не начал отправку: проверьте текст и настройки канала", result.errorMessage());
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
    }

    @Test
    void recordedKnownUnsentReplayWithoutANewAttemptKeepsTheLedgerAnswer() {
        Company company = company("https://max.ru/example", null, 98765L);
        when(operationFence.execute(eq("stable-operation"), eq("MAX"), eq("98765"), anyString(), any()))
                .thenReturn(ClientMessageSendResult.failed("max_not_configured", "ledger text"));

        var result = sender.sendWithOperationId(company, null, null, "fixture", null, "stable-operation");

        assertEquals("max_not_configured", result.errorCode());
        assertEquals("ledger text", result.errorMessage());
        verify(maxBotClient, never()).sendMessageToChatOnce(anyLong(), anyString());
    }

    @Test
    void keyedMaxCopyAlsoUsesSingleAttemptAfterConfirmedPrimary() {
        Company company = company("https://max.ru/example", null, 98765L);
        when(maxBotClient.sendMessageToChatOnce(98765L, "fixture"))
                .thenReturn(new MaxBotClient.SendOnceResult("mid.primary_81", null));
        when(maxBotClient.sendMessageToChatOnce(98765L, copyButton.copyText()))
                .thenReturn(new MaxBotClient.SendOnceResult(null, "operation_unknown"));
        var result = sender.sendWithOperationId(company, null, null, "fixture", copyButton, "stable-operation");
        assertTrue(result.sent());
        assertEquals("mid.primary_81", result.messageId());
        InOrder delivery = inOrder(maxBotClient);
        delivery.verify(maxBotClient).sendMessageToChatOnce(98765L, "fixture");
        delivery.verify(maxBotClient).sendMessageToChatOnce(98765L, copyButton.copyText());
        verifyNoMoreInteractions(maxBotClient);
    }

    @ParameterizedTest @ValueSource(strings = {"PREPARED", "UNKNOWN", "SUCCEEDED", "FAILED_KNOWN"})
    void futurePeriodicRecoveryRequiresASettledUnknownLocalOperation(String state) {
        var saved = new ClientMessageOperationFence.Snapshot("stable-operation", "MAX", state, "d", "e", "t", null);
        when(operationFence.lookup("stable-operation")).thenReturn(java.util.Optional.of(saved));
        assertEquals("UNKNOWN".equals(state), sender.hasSettledUncertainOperation("stable-operation"));
        verifyNoMoreInteractions(whatsAppService, telegramService, maxBotClient, businessOperations);
    }

    @ParameterizedTest @ValueSource(strings = {"UNKNOWN", "RUNNING", "SUCCEEDED", "wrong-hash", "wrong-id", "unavailable"})
    void futurePeriodicRecoveryRequiresTheExactUnknownGatewayBarrier(String state) {
        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                "stable-operation", "client", "send-group", "1234567890@g.us", "text");
        when(businessOperations.findFrozen("stable-operation")).thenReturn(java.util.Optional.of(frozen));
        String hash = com.hunt.otziv.whatsapp.dto.WhatsAppOperationEnvelope.groupHash("client", "1234567890@g.us", "text");
        if ("unavailable".equals(state)) when(whatsAppService.getOperationStatus("client", "stable-operation"))
                .thenThrow(new IllegalStateException("unavailable"));
        else when(whatsAppService.getOperationStatus("client", "stable-operation")).thenReturn(
                new com.hunt.otziv.whatsapp.dto.WhatsAppOperationStatus("wrong-id".equals(state) ? "other-operation" : "stable-operation",
                        state.startsWith("wrong-") ? "UNKNOWN" : state, null, "wrong-hash".equals(state) ? "other-hash" : hash));
        assertEquals("UNKNOWN".equals(state), sender.hasSettledUncertainOperation("stable-operation"));
        verifyNoMoreInteractions(telegramService, maxBotClient);
        verify(businessOperations, never()).freezeForDispatch(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void missingBindingIsRepairedBeforeFreezingAndDispatchUsesTheRestoredRoute() {
        Company company = company("https://chat.whatsapp.com/VerifiedInvite1234", null, null);
        when(whatsAppService.sendMessageToGroup("client", "123456789@g.us", "text", "repair:1"))
                .thenReturn(receipt("repair:1"));
        var target = new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(company.getId(), company.getTitle(), company.getUrlChat(), null, null);
        when(routeRecovery.recoverMissingGroup(company.getId(), company.getUrlChat(), "client")).thenReturn("123456789@g.us");
        String restored = sender.recoverMissingWhatsAppGroup(target, "client", "", "repair:1");
        var result = sender.sendWithOperationId(company, "client", restored, "text", null, "repair:1");
        assertTrue(result.sent());
        InOrder order = inOrder(routeRecovery, businessOperations, whatsAppService);
        order.verify(routeRecovery).recoverMissingGroup(company.getId(), company.getUrlChat(), "client");
        order.verify(businessOperations).freezeForDispatch("repair:1", "client", "send-group", "123456789@g.us", "text");
        order.verify(whatsAppService).sendMessageToGroup("client", "123456789@g.us", "text", "repair:1");
    }

    @Test
    void failedRouteRepairNeverFreezesOrDispatchesAndRemainsEligibleForSafeRetry() {
        Company company = company("https://chat.whatsapp.com/VerifiedInvite1234", null, null);
        var result = sender.sendWithOperationId(company, "client", "", "text", null, "repair:1");
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
        verify(businessOperations, never()).freezeForDispatch(anyString(), anyString(), anyString(), anyString(), anyString());
        verifyNoMoreInteractions(whatsAppService);
    }

    @Test
    void explicitPlatformDeliveryCannotFreezeAnEmptyWhatsAppDestination() {
        Company company = company("https://chat.whatsapp.com/VerifiedInvite1234", null, null);
        var result = sender.sendToPlatformWithOperationId(com.hunt.otziv.client_chat_control.model.ClientChatPlatform.WHATSAPP,
                company, "client", "", "", "text", "repair:1");
        assertTrue(ClientChatMessageSender.isKnownUnsent(result));
        verify(businessOperations, never()).freezeForDispatch(anyString(), anyString(), anyString(), anyString(), anyString());
        verifyNoMoreInteractions(whatsAppService);
    }

    @Test
    void anOldFrozenEnvelopeIsNotReboundWhenTheCurrentCompanyHasNoGroup() {
        Company company = company("https://chat.whatsapp.com/NewInvite12345678", null, null);
        when(businessOperations.findFrozen("repair:1")).thenReturn(java.util.Optional.of(
                new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                        "repair:1", "old-client", "send-group", "111111111@g.us", "original text")));
        when(whatsAppService.sendMessageToGroup("old-client", "111111111@g.us", "original text", "repair:1"))
                .thenReturn("{\"status\":\"unknown\"}");
        var result = sender.sendWithOperationId(company, "client", "", "changed", null, "repair:1");
        assertFalse(result.sent());
        verifyNoMoreInteractions(routeRecovery);
        verify(whatsAppService).sendMessageToGroup("old-client", "111111111@g.us", "original text", "repair:1");
    }

    /** Card 9245 (05.11): MAX link without a bound chat used to fail as invalid_operation_envelope five times. */
    @ParameterizedTest
    @ValueSource(strings = {"MAX", "TELEGRAM"})
    void keyedDeliveryToAnUnboundBotGroupIsAnExplicitPermanentRoutingFailure(String platform) {
        Company company = "MAX".equals(platform)
                ? company("https://max.ru/join/6CnIZCfuUU3_GQ2EBRJJiZPQYfdkzpQecMLU6vZWuPY", null, null)
                : company("https://t.me/example", null, null);

        ClientMessageSendResult result = sender.sendWithOperationId(company, "client", null, "Напоминание", null,
                "813fc8cd-1bcc-4f7a-8fa6-877544ed6d30");

        String expected = "MAX".equals(platform) ? "max_group_missing" : "telegram_group_missing";
        assertFalse(result.sent());
        assertEquals(expected, result.errorCode());
        assertTrue(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isPermanentlyUnsent(result));
        verify(operationFence, never()).execute(anyString(), anyString(), nullable(String.class), anyString(), any());
        verify(maxBotClient, never()).sendMessageToChatOnce(anyLong(), anyString());
        verify(telegramService, never()).sendMessageOnceWithInlineKeyboard(anyLong(), anyString(), any(), anyList());
        verify(telegramService, never()).sendMessageOnceWithInlineKeyboardMessageId(anyLong(), anyString(), any(), anyList());
    }

    @Test
    void unboundBotGroupStillReportsTheRecordedOutcomeOfAnEarlierAttempt() {
        Company company = company("https://max.ru/join/abc", null, null);
        var unknown = new ClientMessageOperationFence.Snapshot("op:1", "MAX", "PREPARED", "d", "e", "token", null);
        when(operationFence.lookup("op:1")).thenReturn(java.util.Optional.of(unknown));

        ClientMessageSendResult result = sender.sendWithOperationId(company, "client", null, "Напоминание", null, "op:1");

        assertEquals("operation_unknown", result.errorCode());
        assertFalse(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(result));
    }

    @Test
    void routePreviewMirrorsTheChecksMadeBeforeAProviderCall() {
        assertEquals("max_group_missing", sender.route(target("https://max.ru/join/abc", null, null), "client", null).unavailableCode());
        assertEquals("MAX", sender.route(target("https://max.ru/join/abc", null, 77L), null, null).platform());
        assertTrue(sender.route(target("https://max.ru/join/abc", null, 77L), null, null).available());
        assertEquals("telegram_group_missing", sender.route(target("https://t.me/x", null, null), "client", null).unavailableCode());
        assertTrue(sender.route(target("https://t.me/x", -100L, null), null, null).available());
        assertEquals("whatsapp_group_missing",
                sender.route(target("https://chat.whatsapp.com/abc", null, null), "client", " ").unavailableCode());
        assertEquals("whatsapp_client_missing",
                sender.route(target("https://chat.whatsapp.com/abc", null, null), null, "1203@g.us").unavailableCode());
        var whatsapp = sender.route(target("https://chat.whatsapp.com/abc", null, null), "client", "1203@g.us");
        assertTrue(whatsapp.available());
        assertEquals("WHATSAPP", whatsapp.platform());
        assertEquals("chat_platform_unknown", sender.route(target("", null, null), "client", "g").unavailableCode());
        assertEquals("company_missing", sender.route(null, "client", "g").unavailableCode());
        assertFalse(sender.route(target("https://max.ru/join/abc", null, null), "client", null).unavailableMessage().isBlank());
        verifyNoMoreInteractions(operationFence, maxBotClient, telegramService, whatsAppService, routeRecovery);
    }

    private com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target(String urlChat, Long telegramChatId, Long maxChatId) {
        return new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(1L, "Компания", urlChat, telegramChatId, maxChatId);
    }

    @Test
    void refusedGroupMessageHoldsTheGroupBeforeTheRefusalIsReported() {
        var blocks = mock(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.class);
        sender.useGroupDeliveryBlocks(blocks);
        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                "stable-operation", "client", "send-group", "1234567890@g.us", "text");
        when(businessOperations.findFrozen("stable-operation")).thenReturn(java.util.Optional.of(frozen));
        when(whatsAppService.recoverOperationFromHistory("client", "stable-operation", "send-group", "1234567890@g.us", "text"))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_delivery_rejected", "refused"));
        var result = sender.recoverRecordedOutcomeFromChat("stable-operation", null);
        assertTrue(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isDeliveryRejected(result));
        assertFalse(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(result));
        verify(blocks).recordRejected("client", "1234567890@g.us", "stable-operation");
        verify(whatsAppService, never()).sendMessageToGroup(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void refusalStaysUnresolvedWhenTheGroupHoldCannotBeRecorded() {
        var blocks = mock(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.class);
        sender.useGroupDeliveryBlocks(blocks);
        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                "stable-operation", "client", "send-group", "1234567890@g.us", "text");
        when(businessOperations.findFrozen("stable-operation")).thenReturn(java.util.Optional.of(frozen));
        when(whatsAppService.recoverOperationFromHistory("client", "stable-operation", "send-group", "1234567890@g.us", "text"))
                .thenReturn(ClientMessageSendResult.failed("whatsapp_delivery_rejected", "refused"));
        org.mockito.Mockito.doThrow(new IllegalStateException("db")).when(blocks)
                .recordRejected("client", "1234567890@g.us", "stable-operation");
        var result = sender.recoverRecordedOutcomeFromChat("stable-operation", null);
        assertFalse(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isDeliveryRejected(result));
        assertEquals("whatsapp_history_unavailable", result.errorCode());
    }

    @Test
    void localStandHelpersUseTheSameGroupHold() {
        assertNull(sender.heldForNewOperation("client", "1234567890@g.us"));
        sender.recordGroupRefusal("client", "1234567890@g.us", "refused-operation");
        var blocks = mock(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.class);
        sender.useGroupDeliveryBlocks(blocks);
        when(blocks.isBlocked("client", "1234567890@g.us")).thenReturn(true);
        var held = sender.heldForNewOperation("client", "1234567890@g.us");
        assertEquals("whatsapp_group_unavailable", held.errorCode());
        assertTrue(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(held));
        assertNull(sender.heldForNewOperation("client", "other@g.us"));
        sender.recordGroupRefusal("client", "1234567890@g.us", "refused-operation");
        sender.recordGroupRefusal(null, "1234567890@g.us", "no-client");
        verify(blocks).recordRejected("client", "1234567890@g.us", "refused-operation");
        verify(blocks, never()).recordRejected(isNull(), anyString(), anyString());
    }

    @Test
    void heldGroupStopsANewOperationBeforeAnyProviderCallButNeverMasksAReplay() {
        var blocks = mock(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.class);
        sender.useGroupDeliveryBlocks(blocks);
        lenient().when(blocks.isBlocked("client", "1234567890@g.us")).thenReturn(true);
        Company company = company("https://chat.whatsapp.com/VerifiedInvite1234", null, null);
        var held = sender.sendWithOperationId(company, "client", "1234567890@g.us", "text", null, "new-operation");
        assertFalse(held.sent());
        assertEquals("whatsapp_group_unavailable", held.errorCode());
        assertTrue(com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(held));
        verify(whatsAppService, never()).sendMessageToGroup(anyString(), anyString(), anyString(), anyString());
        var target = new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(
                company.getId(), company.getTitle(), company.getUrlChat(), null, null);
        assertEquals("whatsapp_group_unavailable", sender.route(target, "client", "1234567890@g.us").unavailableCode());

        var frozen = new com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations.FrozenMessage(
                "stable-operation", "client", "send-group", "1234567890@g.us", "text");
        when(businessOperations.findFrozen("stable-operation")).thenReturn(java.util.Optional.of(frozen));
        when(whatsAppService.sendMessageToGroup("client", "1234567890@g.us", "text", "stable-operation"))
                .thenReturn(receipt("stable-operation"));
        assertTrue(sender.sendWithOperationId(company, "client", "1234567890@g.us", "text", null, "stable-operation").sent());
    }

    private String receipt(String token) {
        return "{\"status\":\"ok\",\"operationId\":\"" + token + "\",\"state\":\"SUCCEEDED\",\"messageId\":\"fixture\"}";
    }

    private Company company(String urlChat, Long telegramChatId, Long maxChatId) {
        Company company = new Company();
        company.setId(1L);
        company.setTitle("Компания");
        company.setUrlChat(urlChat);
        company.setTelegramGroupChatId(telegramChatId);
        company.setMaxGroupChatId(maxChatId);
        return company;
    }
}
