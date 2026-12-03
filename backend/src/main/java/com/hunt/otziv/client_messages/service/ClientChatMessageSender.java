package com.hunt.otziv.client_messages.service;

import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.client_chat_control.model.ClientChatPlatform;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import com.hunt.otziv.client_messages.dto.TelegramTransferCopyButton;
import com.hunt.otziv.maxbot.service.MaxBotClient;
import com.hunt.otziv.t_telegrambot.service.TelegramService;
import com.hunt.otziv.whatsapp.dto.WhatsAppSendResult;
import com.hunt.otziv.whatsapp.service.service.WhatsAppService;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

@Service
@Slf4j
@RequiredArgsConstructor
public class ClientChatMessageSender implements com.hunt.otziv.client_messages.api.ClientMessageDelivery {

    // Only validation/admission failures prove that dispatch never started.
    // Unknown codes, timeouts, ledger conflicts and provider exceptions retain the operation.
    public static boolean isKnownUnsent(ClientMessageSendResult result) {
        return com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(result);
    }

    private final WhatsAppService whatsAppService;
    private final TelegramService telegramService;
    private final MaxBotClient maxBotClient;
    private final com.hunt.otziv.whatsapp.api.WhatsAppBusinessOperations businessOperations;
    private final ClientMessageOperationFence operationFence;
    private final PublicationProgressPreferenceService progressPreferences;
    private final com.hunt.otziv.whatsapp.service.WhatsAppDeliveryRouteRecovery routeRecovery;
    /** Optional so the sender keeps working without it (local stand, focused tests): nothing is held then. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks groupDeliveryBlocks;

    @org.springframework.beans.factory.annotation.Autowired
    private com.hunt.otziv.client_messages.api.ClientContactHealth contactHealth;

    private boolean inactiveContactHeld(Company company, String clientId, String groupId) {
        return contactHealth != null && contactHealth.holdNewMessage(
                new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target(company.getId(), company.getTitle(),
                        company.getUrlChat(), company.getTelegramGroupChatId(), company.getMaxGroupChatId()),clientId,groupId);
    }

    private ClientMessageSendResult contactHeld() {
        return ClientMessageSendResult.failed(com.hunt.otziv.client_messages.api.ClientContactHealth.HELD_CODE,
                "Компания на стопе без действующих заказов: недоступный чат передан администратору, рассылка приостановлена");
    }

    void useGroupDeliveryBlocks(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks blocks) {
        this.groupDeliveryBlocks = blocks;
    }

    /** Local stand sender only: the hold a new WhatsApp operation meets before any provider call, or null. */
    ClientMessageSendResult heldForNewOperation(String clientId, String groupId) {
        return groupDeliveryHeld(clientId, groupId)
                ? missingActiveChannel(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.UNAVAILABLE_CODE,
                        com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.UNAVAILABLE_MESSAGE)
                : null;
    }

    /** Local stand sender only: a settled refusal holds the group, as {@link #recoverRecordedOutcomeFromChat} does. */
    void recordGroupRefusal(String clientId, String groupId, String operationId) {
        if (groupDeliveryBlocks != null && hasText(clientId) && hasText(groupId)) {
            groupDeliveryBlocks.recordRejected(clientId, groupId, operationId);
        }
    }

    /** A refused group delivery holds new operations only; a store failure keeps the previous behaviour. */
    private boolean groupDeliveryHeld(String clientId, String groupId) {
        if (groupDeliveryBlocks == null || !hasText(clientId) || !hasText(groupId)) return false;
        try {
            return groupDeliveryBlocks.isBlocked(clientId, groupId);
        } catch (RuntimeException unavailable) {
            log.warn("WhatsApp group delivery hold unavailable: groupId={}, errorType={}", groupId, unavailable.getClass().getSimpleName());
            return false;
        }
    }

    @Override public String recoverMissingWhatsAppGroup(com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target,
            String clientId, String groupId, String operationId) {
        if (hasText(groupId) || target == null || !hasText(operationId)) return groupId;
        try {
            if (businessOperations.findFrozen(operationId).isPresent() || operationFence.lookup(operationId).isPresent())
                return groupId;
            return routeRecovery.recoverMissingGroup(target.companyId(), target.urlChat(), clientId);
        } catch (RuntimeException unavailable) {
            return groupId;
        }
    }

    /** Local ledgers only. Absence is not sufficient without a locked, never-started queue command. */
    @Override public boolean hasNoRecordedOperation(String operationId) {
        if (operationId == null || operationId.isBlank()) return false;
        try {
            return operationFence.lookup(operationId).isEmpty() && businessOperations.findFrozen(operationId).isEmpty();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override public boolean confirmsUnsentGatewayRejection(String operationId) {
        if (operationId == null || operationId.isBlank()) return false;
        try {
            if (operationFence.lookup(operationId).isPresent()) return false;
            var frozen = businessOperations.findFrozen(operationId).orElse(null);
            if (frozen == null || !"send-group".equals(frozen.kind())) return false;
            var receipt = whatsAppService.getOperationStatus(frozen.clientId(), operationId);
            // NOT_FOUND is insufficient alone: the owner must also lock a FAILED command with
            // gateway_not_ready (the transport proved dispatched=false), no lease and no dispatch marker.
            return receipt != null && operationId.equals(receipt.operationId())
                    && "NOT_FOUND".equals(receipt.state()) && receipt.messageId() == null;
        } catch (RuntimeException unavailable) { return false; }
    }

    /** Receipt-only recovery. Neither absence nor UNKNOWN authorizes a provider call. */
    @Override public ClientMessageSendResult recordedOutcome(String operationId) {
        try {
            var local = operationFence.lookup(operationId);
            if (local.isPresent()) return ClientMessageOperationFence.result(local.orElseThrow());
            var frozen = businessOperations.findFrozen(operationId);
            if (frozen.isEmpty()) return ClientMessageOperationFence.unknown();
            var envelope = frozen.orElseThrow();
            if (!List.of("send-group", "send").contains(envelope.kind())) return ClientMessageOperationFence.unknown();
            var receipt = whatsAppService.getOperationStatus(envelope.clientId(), operationId);
            String expectedHash = "send-group".equals(envelope.kind())
                    ? com.hunt.otziv.whatsapp.dto.WhatsAppOperationEnvelope.groupHash(envelope.clientId(), envelope.destination(), envelope.message())
                    : com.hunt.otziv.whatsapp.dto.WhatsAppOperationEnvelope.phoneHash(envelope.clientId(), envelope.destination(), envelope.message());
            if (receipt != null && operationId.equals(receipt.operationId()) && "SUCCEEDED".equals(receipt.state())
                    && expectedHash.equals(receipt.envelopeHash()) && receipt.messageId() != null && !receipt.messageId().isBlank()) {
                return ClientMessageSendResult.sent("WhatsApp", receipt.messageId());
            }
        } catch (RuntimeException unavailable) {
            log.warn("Scheduled delivery receipt unavailable: operationId={}", operationId);
        }
        return ClientMessageOperationFence.unknown();
    }

    /** A future periodic occurrence must not retire a still-running or unreadable original operation. */
    @Override public boolean hasSettledUncertainOperation(String operationId) {
        try {
            var local = operationFence.lookup(operationId);
            if (local.isPresent()) return "UNKNOWN".equals(local.get().state())
                    && List.of("TELEGRAM", "MAX").contains(local.get().platform());
            var frozen = businessOperations.findFrozen(operationId).orElse(null);
            if (frozen == null || !List.of("send-group", "send").contains(frozen.kind())) return false;
            var receipt = whatsAppService.getOperationStatus(frozen.clientId(), operationId);
            String hash = "send-group".equals(frozen.kind())
                    ? com.hunt.otziv.whatsapp.dto.WhatsAppOperationEnvelope.groupHash(frozen.clientId(), frozen.destination(), frozen.message())
                    : com.hunt.otziv.whatsapp.dto.WhatsAppOperationEnvelope.phoneHash(frozen.clientId(), frozen.destination(), frozen.message());
            return receipt != null && operationId.equals(receipt.operationId()) && "UNKNOWN".equals(receipt.state())
                    && hash.equals(receipt.envelopeHash()) && receipt.messageId() == null;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** The gateway searches the original operation window, including older group/direct history. */
    @Override public ClientMessageSendResult recoverRecordedOutcomeFromChat(String operationId, LocalDateTime preparedAt) {
        ClientMessageSendResult current = recordedOutcome(operationId);
        if (current.sent() || isKnownUnsent(current)) return current;
        try {
            // A Telegram/MAX fence cannot be reinterpreted using a different current route.
            if (operationFence.lookup(operationId).isPresent()) return current;
            var frozen = businessOperations.findFrozen(operationId).orElse(null);
            if (frozen == null || !List.of("send-group", "send").contains(frozen.kind())) return current;
            // The durable gateway dispatch/completion timestamps are authoritative;
            // backend preparedAt is not a substitute for a missing dispatch window.
            var recovered = whatsAppService.recoverOperationFromHistory(frozen.clientId(), operationId,
                    frozen.kind(), frozen.destination(), frozen.message());
            if (com.hunt.otziv.client_messages.api.ClientMessageDelivery.isDeliveryRejected(recovered)) {
                // Hold new messages to this group before the refusal is reported to any caller. Without the
                // hold a caller could prepare a new operation and repeat the refused message.
                if (!"send-group".equals(frozen.kind()) || groupDeliveryBlocks == null) return current;
                groupDeliveryBlocks.recordRejected(frozen.clientId(), frozen.destination(), operationId);
            }
            return recovered == null ? current : recovered;
        } catch (RuntimeException unavailable) {
            log.warn("WhatsApp history unavailable for saved operation: operationId={}", operationId);
            return ClientMessageSendResult.failed("whatsapp_history_unavailable",
                    "Автоматическая сверка истории временно недоступна");
        }
    }

    @Override public boolean publicationProgressEnabled(Long companyId) {
        return progressPreferences.isCompanyEnabled(companyId);
    }

    /** Mirrors the checks {@link #sendWithOperationId} makes before any provider call for a new operation. */
    @Override public com.hunt.otziv.client_messages.api.ClientMessageDelivery.Route route(
            com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target, String clientId, String groupId) {
        if (target == null) {
            return unavailableRoute(null, "company_missing", "Компания заказа не найдена.");
        }
        ChatPlatform platform = activeChatPlatform(companySnapshot(target));
        return switch (platform) {
            case WHATSAPP -> !hasText(groupId)
                    ? unavailableRoute(platform, "whatsapp_group_missing",
                        "WhatsApp-группа компании не привязана: у компании нет идентификатора группы. "
                                + "Проверьте чат в карточке компании и повторите отправку.")
                    : !hasText(clientId)
                        ? unavailableRoute(platform, "whatsapp_client_missing",
                            "У менеджера не подключён WhatsApp-аккаунт для отправки. "
                                    + "Подключите аккаунт и повторите отправку.")
                        : groupDeliveryHeld(clientId, groupId)
                        ? unavailableRoute(platform, com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.UNAVAILABLE_CODE,
                            com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.UNAVAILABLE_MESSAGE + ".")
                        : availableRoute(platform);
            case TELEGRAM -> target.telegramChatId() == null
                    ? unavailableRoute(platform, "telegram_group_missing",
                        "Telegram-группа компании не привязана к боту. "
                                + "Привяжите группу в карточке компании и повторите отправку.")
                    : availableRoute(platform);
            case MAX -> target.maxChatId() == null
                    ? unavailableRoute(platform, "max_group_missing",
                        "MAX-группа компании не привязана к боту. "
                                + "Привяжите группу командой привязки в самой группе и повторите отправку.")
                    : availableRoute(platform);
            case UNKNOWN -> unavailableRoute(null, "chat_platform_unknown",
                    "Ссылка на чат компании не указана или не распознана. "
                            + "Укажите чат WhatsApp, Telegram или MAX в карточке компании.");
        };
    }

    private static com.hunt.otziv.client_messages.api.ClientMessageDelivery.Route availableRoute(ChatPlatform platform) {
        return new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Route(platform.name(), null, null);
    }

    private static com.hunt.otziv.client_messages.api.ClientMessageDelivery.Route unavailableRoute(
            ChatPlatform platform, String code, String message) {
        return new com.hunt.otziv.client_messages.api.ClientMessageDelivery.Route(
                platform == null ? null : platform.name(), code, message);
    }

    @Override public ClientMessageSendResult deliverWithOperationId(com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target,
            String clientId,String groupId,String message,TelegramTransferCopyButton copy,String operationId) {
        return sendWithOperationId(companySnapshot(target),clientId,groupId,message,copy,operationId);
    }
    @Override public ClientMessageSendResult deliverPublicationProgressWithOperationId(com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target,
            String clientId,String groupId,String message,boolean controls,String operationId) {
        return sendPublicationProgressWithOperationId(companySnapshot(target),clientId,groupId,message,controls,operationId);
    }
    @Override public ClientMessageSendResult deliverToPlatformWithOperationId(String platform,
            com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target,
            String clientId, String chatId, String message, String operationId) {
        return sendToPlatformWithOperationId(ClientChatPlatform.valueOf(platform), companySnapshot(target),
                clientId, chatId, chatId, message, operationId);
    }
    private Company companySnapshot(com.hunt.otziv.client_messages.api.ClientMessageDelivery.Target target) {
        if(target==null)return null;
        Company company=new Company();company.setId(target.companyId());company.setTitle(target.title());company.setUrlChat(target.urlChat());
        company.setTelegramGroupChatId(target.telegramChatId());company.setMaxGroupChatId(target.maxChatId());return company;
    }

    public ClientMessageSendResult send(Company company, String clientId, String groupId, String message) {
        return send(company, clientId, groupId, message, null);
    }

    public ClientMessageSendResult send(
            Company company,
            String clientId,
            String groupId,
            String message,
            TelegramTransferCopyButton telegramCopyButton
    ) {
        return sendWithOperationId(company, clientId, groupId, message, telegramCopyButton, null);
    }

    public ClientMessageSendResult sendWithOperationId(
            Company company, String clientId, String groupId, String message,
            TelegramTransferCopyButton telegramCopyButton, String operationId
    ) {
        if (company == null) {
            return ClientMessageSendResult.failed("company_missing", "Компания не найдена");
        }
        if (!hasText(message)) {
            return ClientMessageSendResult.failed("message_empty", "Текст сообщения пустой");
        }

        ChatPlatform activePlatform = activeChatPlatform(company);
        boolean frozenReplay = false;
        if (operationId != null) {
            try {
                var nonIdempotentAttempt = operationFence.lookup(operationId);
                if (nonIdempotentAttempt.isPresent()) {
                    if ("FAILED_KNOWN".equals(nonIdempotentAttempt.get().state()) && inactiveContactHeld(company,clientId,groupId))
                        return contactHeld();
                    return sendWithPersistentFence(ChatPlatform.valueOf(nonIdempotentAttempt.orElseThrow().platform()),
                            company, clientId, groupId, message, telegramCopyButton, operationId);
                }
                var existing = businessOperations.findFrozen(operationId);
                if (existing.isPresent()) {
                    var frozen = existing.orElseThrow();
                    if (!"send-group".equals(frozen.kind())) {
                        return ClientMessageSendResult.failed("operation_payload_conflict", "Тип сохранённой операции не совпадает");
                    }
                    // A company may change its active chat while a previous WhatsApp attempt is unresolved.
                    activePlatform = ChatPlatform.WHATSAPP;
                    frozenReplay = true;
                    clientId = frozen.clientId();
                    groupId = frozen.destination();
                    message = frozen.message();
                    // Never attach newly selected bank details to a replay of an older invoice.
                    telegramCopyButton = businessOperations.findFrozen(operationId + ":copy")
                            .flatMap(copy -> TelegramTransferCopyButton.fromFrozenTransferNumber(copy.message()))
                            .orElse(null);
                }
            } catch (RuntimeException unavailable) {
                return ClientMessageSendResult.failed("operation_unknown", "Не удалось проверить сохранённую операцию");
            }
        }
        if (inactiveContactHeld(company,clientId,groupId)) {
            // An old receipt/UNKNOWN is never replaced by a new exclusion result or replayed as a test.
            return frozenReplay ? recordedOutcome(operationId) : contactHeld();
        }
        if (operationId != null && (activePlatform == ChatPlatform.TELEGRAM || activePlatform == ChatPlatform.MAX)) {
            return sendWithPersistentFence(activePlatform, company, clientId, groupId, message, telegramCopyButton, operationId);
        }
        log.info(
                "Client scheduled message send companyId={} company=\"{}\" platform={} whatsappClient={} whatsappGroup={} telegramGroup={} maxGroup={}",
                company.getId(),
                safeCompanyTitle(company),
                activePlatform,
                clientId,
                groupId,
                company.getTelegramGroupChatId(),
                company.getMaxGroupChatId()
        );

        ClientMessageSendResult primaryResult = switch (activePlatform) {
            // A replay of a saved operation is answered by the gateway ledger: a hold must never mask it.
            case WHATSAPP -> !hasText(groupId)
                    ? missingActiveChannel("whatsapp_group_missing", "Для WhatsApp-группы не задан groupId")
                    : !frozenReplay && groupDeliveryHeld(clientId, groupId)
                    ? missingActiveChannel(com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.UNAVAILABLE_CODE,
                        com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks.UNAVAILABLE_MESSAGE)
                    : sendToWhatsApp(clientId, groupId, message, operationId);
            case TELEGRAM -> company.getTelegramGroupChatId() != null
                    ? operationId == null
                        ? sendToTelegram(company.getTelegramGroupChatId(), message, telegramCopyButton)
                        : sendToTelegramOnce(company.getTelegramGroupChatId(), message, telegramCopyButton)
                    : missingActiveChannel("telegram_group_missing", "Для Telegram-группы не задан chatId");
            case MAX -> company.getMaxGroupChatId() != null
                    ? operationId == null ? sendToMax(company.getMaxGroupChatId(), message)
                        : sendToMaxOnce(company.getMaxGroupChatId(), message)
                    : missingActiveChannel("max_group_missing", "Для MAX-группы не задан chatId");
            case UNKNOWN -> missingActiveChannel("chat_platform_unknown", "Ссылка на чат не распознана или не указана");
        };
        if (primaryResult.sent()) {
            sendPlainChannelCopyMessageBestEffort(
                    activePlatform,
                    company,
                    clientId,
                    groupId,
                    telegramCopyButton,
                    operationId
            );
        }
        return primaryResult;
    }

    private ClientMessageSendResult sendWithPersistentFence(ChatPlatform platform, Company company,
            String clientId, String groupId, String message, TelegramTransferCopyButton copyButton, String operationId) {
        Long destination = platform == ChatPlatform.TELEGRAM ? company.getTelegramGroupChatId() : company.getMaxGroupChatId();
        try {
            if (destination == null) {
                // Same order as the fence: a recorded outcome wins over the current routing. Without one
                // the company has no bound chat, which is an explicit routing failure, not a broken envelope.
                var previous = operationFence.lookup(operationId);
                if (previous.isPresent() && !"FAILED_KNOWN".equals(previous.get().state())) {
                    return ClientMessageOperationFence.result(previous.get());
                }
                return platform == ChatPlatform.TELEGRAM
                        ? missingActiveChannel("telegram_group_missing", "Telegram-группа компании не привязана к боту")
                        : missingActiveChannel("max_group_missing", "MAX-группа компании не привязана к боту");
            }
            String envelope = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(new String[]{
                    message, copyButton == null ? null : copyButton.text(), copyButton == null ? null : copyButton.copyText()});
            ClientMessageSendResult[] attempted = new ClientMessageSendResult[1];
            ClientMessageSendResult recorded = operationFence.execute(operationId, platform.name(),
                    destination == null ? null : destination.toString(), envelope, () -> {
                ClientMessageSendResult result = platform == ChatPlatform.TELEGRAM
                        ? sendToTelegramOnce(destination, message, copyButton) : sendToMaxOnce(destination, message);
                if (result.sent()) sendPlainChannelCopyMessageBestEffort(platform, company, clientId, groupId, copyButton, operationId);
                attempted[0] = result;
                return result;
            });
            return withAttemptExplanation(recorded, attempted[0]);
        } catch (Exception unavailable) {
            return ClientMessageSendResult.failed("operation_unknown", "Не удалось подтвердить операцию; требуется сверка");
        }
    }

    /**
     * The ledger keeps only the code of a known-unsent attempt and answers with a generic text. The attempt
     * that has just run still knows why the provider refused (for example, the bot was removed from the
     * group), and the operator needs that reason to fix the chat.
     */
    private ClientMessageSendResult withAttemptExplanation(ClientMessageSendResult recorded,
            ClientMessageSendResult attempted) {
        if (recorded == null || attempted == null || recorded.sent() || attempted.sent()
                || !isKnownUnsent(recorded) || !hasText(attempted.errorMessage())
                || !recorded.errorCode().trim().equalsIgnoreCase(String.valueOf(attempted.errorCode()).trim())) {
            return recorded;
        }
        return ClientMessageSendResult.failed(recorded.errorCode(), attempted.errorMessage());
    }

    public ClientMessageSendResult sendPublicationProgressWithOperationId(Company company,String clientId,String groupId,
            String message,boolean includePreferenceControls,String operationId) {
        if(company==null)return ClientMessageSendResult.failed("company_missing","Компания не найдена");
        if(!hasText(message))return ClientMessageSendResult.failed("message_empty","Текст сообщения пустой");
        if(operationId==null)return ClientMessageSendResult.failed("invalid_operation_id","Не задана операция публикации");
        try {
            var previous=operationFence.lookup(operationId);
            var frozen=businessOperations.findFrozen(operationId);
            ChatPlatform platform=previous.isPresent()?ChatPlatform.valueOf(previous.orElseThrow().platform()):
                    frozen.isPresent()?ChatPlatform.WHATSAPP:activeChatPlatform(company);
            if(platform!=ChatPlatform.TELEGRAM) {
                String plain=includePreferenceControls?progressPreferences.appendPlainOptOutHint(message):message;
                return sendWithOperationId(company,clientId,groupId,plain,null,operationId);
            }
            if ((previous.isEmpty() || "FAILED_KNOWN".equals(previous.get().state()))
                    && inactiveContactHeld(company,clientId,groupId)) return contactHeld();
            Long destination=company.getTelegramGroupChatId();
            String text=includePreferenceControls&&company.getId()!=null?progressPreferences.appendTelegramOptOutHint(message):message;
            String callback=includePreferenceControls&&company.getId()!=null?progressPreferences.disableCallbackData(company.getId()):null;
            String canonical=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(new String[]{text,callback,
                    callback==null?null:PublicationProgressPreferenceService.DISABLE_BUTTON_TEXT});
            return operationFence.execute(operationId,"TELEGRAM",destination==null?null:destination.toString(),canonical,()->{
                if(destination==null)return ClientMessageSendResult.failed("telegram_group_missing","Для Telegram-группы не задан chatId");
                InlineKeyboardButton button=new InlineKeyboardButton();
                button.setText(PublicationProgressPreferenceService.DISABLE_BUTTON_TEXT);button.setCallbackData(callback);
                List<List<InlineKeyboardButton>> keyboard=callback==null?List.of():List.of(List.of(button));
                var receipt=telegramService.sendMessageOnceWithInlineKeyboardMessageId(destination,text,null,keyboard);
                return receipt.filter(id->id>0).map(id->ClientMessageSendResult.sent("Telegram",id.toString()))
                        .orElseGet(()->ClientMessageSendResult.failed("operation_unknown","Публикация не подтверждена; требуется сверка"));
            });
        } catch(RuntimeException|com.fasterxml.jackson.core.JsonProcessingException unavailable) {
            return ClientMessageSendResult.failed("operation_unknown","Не удалось подтвердить отправку отчета; требуется сверка");
        }
    }

    public ClientMessageSendResult sendToPlatform(
            ClientChatPlatform platform,
            Company company,
            String clientId,
            String groupId,
            String chatId,
            String message
    ) {
        return sendToPlatformWithOperationId(platform, company, clientId, groupId, chatId, message, null);
    }

    public ClientMessageSendResult sendToPlatformWithOperationId(
            ClientChatPlatform platform, Company company, String clientId, String groupId, String chatId,
            String message, String operationId
    ) {
        if (platform == null) {
            return ClientMessageSendResult.failed("chat_platform_missing", "Канал сообщения не определен");
        }
        if (company == null) {
            return ClientMessageSendResult.failed("company_missing", "Компания не найдена");
        }
        if (!hasText(message)) {
            return ClientMessageSendResult.failed("message_empty", "Текст сообщения пустой");
        }

        return switch (platform) {
            case WHATSAPP -> hasText(groupId) || hasText(chatId)
                    ? sendToWhatsApp(clientId, hasText(groupId) ? groupId : chatId, message, operationId)
                    : missingActiveChannel("whatsapp_group_missing", "Для WhatsApp-группы не задан groupId");
            case TELEGRAM -> parseLong(hasText(chatId) ? chatId : String.valueOf(company.getTelegramGroupChatId()))
                    .map(id -> operationId == null ? sendToTelegram(id, message) : sendToTelegramOnce(id, message, null))
                    .orElseGet(() -> missingActiveChannel("telegram_group_missing", "Для Telegram-группы не задан chatId"));
            case MAX -> parseLong(hasText(chatId) ? chatId : String.valueOf(company.getMaxGroupChatId()))
                    .map(id -> operationId == null ? sendToMax(id, message) : sendToMaxOnce(id, message))
                    .orElseGet(() -> missingActiveChannel("max_group_missing", "Для MAX-группы не задан chatId"));
        };
    }

    private ClientMessageSendResult sendToWhatsApp(String clientId, String groupId, String message) {
        return sendToWhatsApp(clientId, groupId, message, null);
    }

    private ClientMessageSendResult sendToWhatsApp(String clientId, String groupId, String message, String operationId) {
        if (!hasText(clientId)) {
            return ClientMessageSendResult.failed("whatsapp_client_missing", "Для менеджера не задан WhatsApp clientId");
        }

        WhatsAppSendResult result;
        try {
            if (operationId != null) {
                var frozen = businessOperations.freezeForDispatch(operationId, clientId, "send-group", groupId, message);
                clientId = frozen.clientId();
                groupId = frozen.destination();
                message = frozen.message();
            }
            result = WhatsAppSendResult.parse(operationId == null
                    ? whatsAppService.sendMessageToGroup(clientId, groupId, message)
                    : whatsAppService.sendMessageToGroup(clientId, groupId, message, operationId));
        } catch (Exception e) {
            log.warn("Ошибка отправки клиентского сообщения в WhatsApp groupId={}", groupId, e);
            return ClientMessageSendResult.failed("operation_unknown", "Результат отправки неизвестен; требуется проверка операции");
        }

        if (result.isOk()) {
            String messageId = operationId == null ? null : confirmedOperationReceipt(result.rawBody(), operationId);
            if (operationId != null && messageId == null) {
                return ClientMessageSendResult.failed("operation_unknown", "Подтверждение не соответствует операции отправки");
            }
            return ClientMessageSendResult.sent("WhatsApp", messageId);
        }

        if (!result.hasStatus("error")) {
            return ClientMessageSendResult.failed(
                    result.hasStatus("pending") ? "operation_pending" : "operation_unknown",
                    "Результат отправки не подтвержден; требуется проверка операции"
            );
        }

        return ClientMessageSendResult.failed(
                result.code() == null || result.code().isBlank() ? "whatsapp_error" : result.code(),
                "WhatsApp не отправил сообщение: " + result.displayError()
        );
    }

    private String confirmedOperationReceipt(String body, String operationId) {
        try {
            var receipt = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            var messageId = receipt.path("messageId");
            return operationId.equals(receipt.path("operationId").asText())
                    && "SUCCEEDED".equals(receipt.path("state").asText())
                    && messageId.isTextual() && !messageId.textValue().isBlank()
                    ? messageId.textValue() : null;
        } catch (Exception invalid) {
            return null;
        }
    }

    private ClientMessageSendResult sendToTelegram(Long telegramChatId, String message) {
        return sendToTelegram(telegramChatId, message, null);
    }

    /** A durable local intent must not inherit the legacy sender's timeout retries or chunk loop. */
    private ClientMessageSendResult sendToTelegramOnce(Long chatId, String message, TelegramTransferCopyButton copyButton) {
        if (message.length() > 4096) {
            return ClientMessageSendResult.failed("payload_too_large", "Для одной Telegram-операции сократите текст до 4096 символов");
        }
        List<List<InlineKeyboardButton>> keyboard = copyButton == null ? List.of()
                : List.of(List.of(new CopyTextOperationButton(copyButton.text(), copyButton.copyText())));
        try {
            TelegramService.SendOnceResult outcome = telegramService.sendMessageOnceWithInlineKeyboard(chatId, message, null, keyboard);
            if (outcome != null && outcome.confirmed()) return ClientMessageSendResult.sent("Telegram", outcome.messageId().toString());
            ClientMessageSendResult refused = outcome == null ? null : telegramRefusal(outcome.refusal());
            if (refused != null) return refused;
        } catch (RuntimeException unconfirmed) {
            log.warn("Telegram operation has no confirmed result ({})", unconfirmed.getClass().getSimpleName());
        }
        return ClientMessageSendResult.failed("operation_unknown", "Результат отправки Telegram неизвестен; проверьте сообщение перед повтором");
    }

    /** Telegram answered that the bot cannot write to the chat; nothing was sent, so the same occurrence may retry. */
    public static final String TELEGRAM_CHAT_UNAVAILABLE = "telegram_chat_unavailable";
    /** Telegram sending is switched off or the bot token is missing; no request left the service. */
    public static final String TELEGRAM_NOT_CONFIGURED = "telegram_not_configured";
    /** MAX answered 403/404 for the chat; nothing was sent, so the same occurrence may retry. */
    public static final String MAX_CHAT_UNAVAILABLE = MaxBotClient.CHAT_UNAVAILABLE;

    /** Known-unsent result for a definitive refusal; {@code null} keeps every other outcome unknown. */
    private static ClientMessageSendResult telegramRefusal(String refusal) {
        if (refusal == null) return null;
        return switch (refusal) {
            case "chat_not_found" -> ClientMessageSendResult.failed(TELEGRAM_CHAT_UNAVAILABLE,
                    "Telegram не нашёл группу клиента. Сообщение не отправлено: проверьте привязку группы к боту");
            case "bot_removed" -> ClientMessageSendResult.failed(TELEGRAM_CHAT_UNAVAILABLE,
                    "Бот удалён из Telegram-группы клиента. Сообщение не отправлено: верните бота в группу");
            case "bot_blocked" -> ClientMessageSendResult.failed(TELEGRAM_CHAT_UNAVAILABLE,
                    "Клиент заблокировал Telegram-бота. Сообщение не отправлено");
            case "chat_permission_denied" -> ClientMessageSendResult.failed(TELEGRAM_CHAT_UNAVAILABLE,
                    "У Telegram-бота нет права писать в группу клиента. Сообщение не отправлено");
            case TelegramService.SEND_ONCE_SENDING_DISABLED, TelegramService.SEND_ONCE_NOT_CONFIGURED ->
                    ClientMessageSendResult.failed(TELEGRAM_NOT_CONFIGURED,
                            "Отправка в Telegram выключена или бот не настроен. Сообщение не отправлено");
            case TelegramService.SEND_ONCE_MESSAGE_EMPTY -> ClientMessageSendResult.failed("message_empty", "Текст сообщения пустой");
            default -> null;
        };
    }

    /** Bot API copy_text shape for the bundled Telegram library which predates this button. */
    private static final class CopyTextOperationButton extends InlineKeyboardButton {
        @com.fasterxml.jackson.annotation.JsonProperty("copy_text")
        private final Map<String, String> copyText;
        private CopyTextOperationButton(String text, String value) {
            setText(text);
            this.copyText = Map.of("text", value);
        }
    }

    private ClientMessageSendResult sendToTelegram(
            Long telegramChatId,
            String message,
            TelegramTransferCopyButton copyButton
    ) {
        try {
            boolean sent = copyButton == null
                    ? telegramService.sendMessage(telegramChatId, message)
                    : telegramService.sendMessageWithCopyTextButton(
                            telegramChatId,
                            message,
                            copyButton.text(),
                            copyButton.copyText()
                    );
            if (sent) {
                return ClientMessageSendResult.sent("Telegram");
            }
            return ClientMessageSendResult.failed("telegram_not_sent", "Telegram вернул отказ без подробностей");
        } catch (Exception e) {
            log.warn("Ошибка отправки клиентского сообщения в Telegram chatId={}", telegramChatId, e);
            return ClientMessageSendResult.failed("telegram_exception", readableException(e));
        }
    }

    private ClientMessageSendResult sendToMax(Long maxChatId, String message) {
        try {
            boolean sent = maxBotClient.sendMessageToChat(maxChatId, message);
            if (sent) {
                return ClientMessageSendResult.sent("MAX");
            }
            return ClientMessageSendResult.failed("max_not_sent", "MAX вернул отказ без подробностей");
        } catch (Exception e) {
            log.warn("Ошибка отправки клиентского сообщения в MAX chatId={}", maxChatId, e);
            return ClientMessageSendResult.failed("max_exception", readableException(e));
        }
    }

    private ClientMessageSendResult sendToMaxOnce(Long maxChatId, String message) {
        try {
            MaxBotClient.SendOnceResult result = maxBotClient.sendMessageToChatOnce(maxChatId, message);
            if (result != null && result.confirmed()) return ClientMessageSendResult.sent("MAX", result.messageId());
            if (result != null && MAX_CHAT_UNAVAILABLE.equals(result.errorCode())) {
                return ClientMessageSendResult.failed(MAX_CHAT_UNAVAILABLE,
                        "MAX отказал: у бота нет доступа к группе клиента или группа не найдена. Сообщение не отправлено");
            }
            if (result != null && result.errorCode() != null
                    && Set.of("payload_too_large", "invalid_request", "max_not_configured").contains(result.errorCode())) {
                return ClientMessageSendResult.failed(result.errorCode(), "MAX не начал отправку: проверьте текст и настройки канала");
            }
        } catch (RuntimeException unconfirmed) {
            log.warn("MAX operation has no confirmed result ({})", unconfirmed.getClass().getSimpleName());
        }
        return ClientMessageSendResult.failed("operation_unknown", "Результат отправки MAX неизвестен; проверьте сообщение перед повтором");
    }

    private ClientMessageSendResult missingActiveChannel(String code, String message) {
        return ClientMessageSendResult.failed(code, message);
    }

    private void sendPlainChannelCopyMessageBestEffort(
            ChatPlatform platform,
            Company company,
            String clientId,
            String groupId,
            TelegramTransferCopyButton copyButton,
            String operationId
    ) {
        if (copyButton == null || !hasText(copyButton.copyText())) {
            return;
        }

        ClientMessageSendResult copyResult = switch (platform) {
            case WHATSAPP -> sendToWhatsApp(clientId, groupId, copyButton.copyText(),
                    operationId == null ? null : operationId + ":copy");
            case MAX -> operationId == null ? sendToMax(company.getMaxGroupChatId(), copyButton.copyText())
                    : sendToMaxOnce(company.getMaxGroupChatId(), copyButton.copyText());
            case TELEGRAM, UNKNOWN -> null;
        };
        if (copyResult != null && !copyResult.sent()) {
            log.warn(
                    "Отдельное сообщение с платежным реквизитом не отправлено: companyId={}, platform={}, code={}",
                    company.getId(),
                    platform,
                    copyResult.errorCode()
            );
        }
    }

    private ChatPlatform activeChatPlatform(Company company) {
        String value = company.getUrlChat();
        if (!hasText(value)) {
            return ChatPlatform.UNKNOWN;
        }

        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.matches("^(?:https?://)?chat\\.whatsapp\\.com/.+")) {
            return ChatPlatform.WHATSAPP;
        }
        if (normalized.matches("^(?:https?://)?(?:t\\.me|telegram\\.me|telegram\\.dog)/.+")
                || normalized.startsWith("tg://resolve?")) {
            return ChatPlatform.TELEGRAM;
        }
        if (normalized.matches("^(?:https?://)?(?:web\\.)?max\\.ru/.+")) {
            return ChatPlatform.MAX;
        }
        return ChatPlatform.UNKNOWN;
    }

    private String readableException(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private String safeCompanyTitle(Company company) {
        return company.getTitle() == null || company.getTitle().isBlank() ? "Компания" : company.getTitle();
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private Optional<Long> parseLong(String value) {
        if (!hasText(value) || "null".equalsIgnoreCase(value.trim())) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(value.trim()));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private enum ChatPlatform {
        WHATSAPP,
        TELEGRAM,
        MAX,
        UNKNOWN
    }
}
