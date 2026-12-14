package com.hunt.otziv.whatsapp.service;

import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.service.CompanyService;
import com.hunt.otziv.client_chat_control.dto.ClientChatMessageCommand;
import com.hunt.otziv.client_chat_control.dto.ClientChatMessageEditCommand;
import com.hunt.otziv.client_chat_control.model.ClientChatDirection;
import com.hunt.otziv.client_chat_control.model.ClientChatPlatform;
import com.hunt.otziv.client_chat_control.model.ClientChatSenderRole;
import com.hunt.otziv.client_chat_control.service.ClientChatMessageTrackerService;
import com.hunt.otziv.client_messages.service.PublicationProgressPreferenceService;
import com.hunt.otziv.whatsapp.dto.WhatsAppGroupReplyDTO;
import com.hunt.otziv.whatsapp.service.service.GroupReplyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;

@Service
@Slf4j
@RequiredArgsConstructor
public class GroupReplyServiceImpl implements GroupReplyService {

    private static final Set<String> SYSTEM_NOTIFICATION_PLACEHOLDERS = Set.of(
            "[Вложение: broadcast_notification]",
            "[Вложение: ciphertext]",
            "[Вложение: debug]",
            "[Вложение: e2e_notification]",
            "[Вложение: gp2]",
            "[Вложение: group_notification]",
            "[Вложение: notification]",
            "[Вложение: notification_template]",
            "[Вложение: protocol]"
    );

    private final CompanyService companyService;
    private final WhatsAppGroupCompanyLinker groupCompanyLinker;
    private final PublicationProgressPreferenceService publicationProgressPreferenceService;
    private final WhatsAppInboundReplyOutbox replyOutbox;
    private final ClientChatMessageTrackerService clientChatMessageTrackerService;
    private final WhatsAppUnlinkedEventStore unlinkedEvents;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hunt.otziv.whatsapp.api.WhatsAppGroupDeliveryBlocks groupDeliveryBlocks;

    /** Only a group member receives a client's message, so it ends a hold set after a refused delivery. */
    private void releaseGroupDeliveryHold(WhatsAppGroupReplyDTO reply) {
        if (groupDeliveryBlocks == null || reply.isFromMe() || Boolean.TRUE.equals(reply.getSystemGenerated())) {
            return;
        }
        try {
            groupDeliveryBlocks.clear(reply.getClientId(), reply.getGroupId());
        } catch (RuntimeException unavailable) {
            log.warn("WhatsApp group delivery hold was not released: groupId={}, errorType={}",
                    reply.getGroupId(), unavailable.getClass().getSimpleName());
        }
    }

    @Override
    @Transactional
    public void processGroupReply(WhatsAppGroupReplyDTO reply) {
        if (reply != null && reply.getControl() != null) {
            if (!reply.isFromMe()) {
                clientChatMessageTrackerService.trackWhatsAppControl(reply.getGroupId(), reply.getControl(),
                        whatsappMessageTime(reply.getTimestamp()));
            }
            return;
        }
        if (isSystemNotificationPlaceholder(reply)) {
            log.info("WhatsApp system notification ignored: groupId={}, message={}",
                    reply == null ? null : reply.getGroupId(),
                    reply == null ? null : reply.getMessage());
            return;
        }
        if(!Boolean.TRUE.equals(reply.getSystemGenerated())&&!hasText(reply.getMessageId())
                &&publicationProgressPreferenceService.isPreferenceCommand(reply.getMessage())) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "messageId is required for a WhatsApp preference command");
        }
        log.info("WhatsApp group reply received: groupId={}, groupNamePresent={}, from={}, messageLength={}",
                reply.getGroupId(), hasText(reply.getGroupName()), maskPhone(reply.getFrom()), textLength(reply.getMessage()));
        releaseGroupDeliveryHold(reply);

        Optional<Company> optCompany = companyService.findByGroupId(reply.getGroupId());
        if (optCompany.isPresent()) {
            log.info("Найдена компания '{}' напрямую по GroupId: {}",
                    optCompany.get().getTitle(), reply.getGroupId());
        } else {
            log.info("Компания по GroupId {} не найдена, пробуем искать по телефону и названию", reply.getGroupId());

            String telephoneNumber = reply.getFrom() == null ? "" : reply.getFrom().replaceAll("@c\\.us$", "");
            String rawName = reply.getGroupName() == null ? "" : reply.getGroupName();
            String title = rawName.contains(".") ? rawName.substring(0, rawName.indexOf(".")) : rawName;
            log.debug("WhatsApp group reply fallback lookup: phone={}, titlePresent={}",
                    maskPhone(telephoneNumber), hasText(title));

            optCompany = companyService.getCompanyByTelephonAndTitle(telephoneNumber, title);
            if (optCompany.isEmpty()) {
                int linkedByGroupName = groupCompanyLinker.linkByGroupName(reply.getGroupId(), reply.getGroupName());
                if (linkedByGroupName > 0) {
                    log.info("GroupId {} привязан к {} компаниям по названию группы '{}'",
                            reply.getGroupId(), linkedByGroupName, reply.getGroupName());
                    optCompany = companyService.findByGroupId(reply.getGroupId());
                }
                if (optCompany.isEmpty()) {
                    if (notWorthKeepingForAnUnlinkedGroup(reply)) {
                        return;
                    }
                    unlinkedEvents.defer(reply,"company_missing");
                    return;
                }
            }
            log.info("WhatsApp group reply company found by fallback: companyId={}, phone={}, titlePresent={}",
                    optCompany.get().getId(), maskPhone(telephoneNumber), hasText(title));
        }

        Company found = optCompany.get();
        if (found.isWhatsAppInvitePending()) {
            unlinkedEvents.defer(reply,"invite_pending");
            log.info("WhatsApp group reply cannot restore a changed invite by phone/title: companyId={}", found.getId());
            return;
        }
        if(hasText(found.getGroupId()) && !found.getGroupId().equals(reply.getGroupId())) {
            unlinkedEvents.defer(reply,"group_mismatch");
            return;
        }
        if (found.getGroupId() == null || found.getGroupId().isBlank()) {
            found.setGroupId(reply.getGroupId());
            companyService.save(found);
            log.info("Компания '{}' (ID={}) успешно привязана к GroupId {}",
                    found.getTitle(), found.getId(), reply.getGroupId());
        } else {
            log.info("Компания '{}' уже имеет GroupId: {}", found.getTitle(), found.getGroupId());
        }
        groupCompanyLinker.linkByGroupName(reply.getGroupId(), reply.getGroupName());
        unlinkedEvents.resolved(reply);

        Optional<PublicationProgressPreferenceService.PreferenceUpdate> preferenceUpdate =
                Boolean.TRUE.equals(reply.getSystemGenerated())
                        ? Optional.empty()
                        : publicationProgressPreferenceService.handleWhatsAppCommand(reply.getGroupId(), reply.getMessage());
        if (preferenceUpdate.isPresent()) {
            sendGroupPreferenceResponse(reply, preferenceUpdate.get().message());
            return;
        }

        trackGroupReply(reply);
        log.info("Обработка ответа из группы '{}' завершена", reply.getGroupName());
    }

    /**
     * Only the edit is recorded: no company linking, no preference command, no new client message.
     * An edit of a message that was never received is ignored by the tracker.
     */
    @Override
    @Transactional
    public void processGroupEdit(WhatsAppGroupReplyDTO edit) {
        if (edit == null || !hasText(edit.getGroupId()) || !hasText(edit.getEditOf())) {
            return;
        }
        log.info("WhatsApp group message edit received: groupId={}, messageLength={}",
                edit.getGroupId(), textLength(edit.getMessage()));
        clientChatMessageTrackerService.trackEdit(new ClientChatMessageEditCommand(
                ClientChatPlatform.WHATSAPP,
                edit.getGroupId(),
                edit.getEditOf(),
                edit.getMessage(),
                edit.getEditedAt() == null ? LocalDateTime.now() : whatsappMessageTime(edit.getEditedAt())
        ));
    }

    private void trackGroupReply(WhatsAppGroupReplyDTO reply) {
        if (reply == null) {
            return;
        }
        ClientChatSenderRole senderRoleOverride = Boolean.TRUE.equals(reply.getSystemGenerated())
                ? ClientChatSenderRole.BOT
                : reply.isFromMe() && Boolean.FALSE.equals(reply.getSystemGenerated())
                        ? ClientChatSenderRole.STAFF
                        : null;
        clientChatMessageTrackerService.track(new ClientChatMessageCommand(
                ClientChatPlatform.WHATSAPP,
                reply.isFromMe() ? ClientChatDirection.OUTGOING : ClientChatDirection.INCOMING,
                reply.getGroupId(),
                reply.getGroupName(),
                reply.getMessageId(),
                reply.getFrom(),
                reply.getFromName(),
                reply.getMessage(),
                whatsappMessageTime(reply.getTimestamp())
        ), senderRoleOverride);
    }

    private void sendGroupPreferenceResponse(WhatsAppGroupReplyDTO reply, String message) {
        if (reply == null || !hasText(reply.getClientId()) || !hasText(reply.getGroupId())) {
            log.warn("WhatsApp preference response skipped: clientId or groupId is empty");
            return;
        }
        if (!hasText(reply.getMessageId())) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "messageId is required for a WhatsApp preference command");
        }
        replyOutbox.enqueue(WhatsAppOperationKey.of("group-preference-response-v1", reply.getClientId(), reply.getGroupId(), reply.getMessageId()),
                reply.getClientId(), reply.getGroupId(), message);
    }

    private static int textLength(String value) {
        return value == null ? 0 : value.length();
    }

    private static String maskPhone(String value) {
        if (!hasText(value)) {
            return "";
        }
        String digits = value.replaceAll("@c\\.us$", "").replaceAll("\\D+", "");
        return digits.length() < 4 ? "***" : "***" + digits.substring(digits.length() - 4);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * A bare sticker carries no business content, and a message of the connected account is our own:
     * keeping them only grew the queue of groups no company may ever claim. Our own message is still
     * kept while a client message of the same group waits for the link, so the replay after linking
     * finds the answer and does not leave an already answered question open.
     */
    private boolean notWorthKeepingForAnUnlinkedGroup(WhatsAppGroupReplyDTO reply) {
        if (isBareSticker(reply)) {
            log.debug("WhatsApp sticker from an unlinked group skipped: groupId={}", reply.getGroupId());
            return true;
        }
        if (reply.isFromMe() && !unlinkedEvents.hasWaitingClientMessage(reply.getClientId(), reply.getGroupId())) {
            log.debug("Own WhatsApp message in an unlinked group skipped: groupId={}", reply.getGroupId());
            return true;
        }
        return false;
    }

    private static boolean isBareSticker(WhatsAppGroupReplyDTO reply) {
        return reply.getMessage() != null
                && WhatsAppUnlinkedEventStore.STICKER_PLACEHOLDER.equals(reply.getMessage().trim());
    }

    private static boolean isSystemNotificationPlaceholder(WhatsAppGroupReplyDTO reply) {
        return reply != null
                && reply.getMessage() != null
                && SYSTEM_NOTIFICATION_PLACEHOLDERS.contains(reply.getMessage().trim());
    }

    private static LocalDateTime whatsappMessageTime(Long timestamp) {
        if (timestamp == null || timestamp <= 0) {
            return LocalDateTime.now();
        }
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(timestamp), ZoneId.systemDefault());
    }
}
