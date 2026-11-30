package com.hunt.otziv.client_chat_control.service;

import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory;
import com.hunt.otziv.client_chat_control.model.ClientChatDirection;
import com.hunt.otziv.client_chat_control.model.ClientChatSenderRole;
import com.hunt.otziv.client_chat_control.repository.ClientChatMessageRepository;
import com.hunt.otziv.client_chat_control.repository.ClientChatMessageRepository.ClientMessageBrief;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the recorded chat only; nothing is sent, fetched from a messenger or changed. */
@Service
@RequiredArgsConstructor
public class ClientChatFileHistoryService implements ClientChatFileHistory {

    /** More client messages than this in one period are not read through; the answer is then «unknown». */
    static final int MESSAGE_LIMIT = 300;
    /** A company whose chats have no message this long before the period is treated as not recorded. */
    static final int RECORDED_LOOKBACK_DAYS = 30;

    private final ClientChatMessageRepository messages;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public List<Check> latestClientFiles(List<Period> periods) {
        List<Check> result = new ArrayList<>();
        if (periods == null) {
            return result;
        }
        for (Period period : periods) {
            result.add(latestClientFile(period));
        }
        return result;
    }

    private Check latestClientFile(Period period) {
        if (period == null || period.companyId() == null || period.from() == null || period.to() == null
                || period.to().isBefore(period.from())) {
            return Check.unknown();
        }
        List<ClientMessageBrief> newestFirst = messages.findCompanyMessagesNewestFirst(
                period.companyId(), ClientChatDirection.INCOMING, ClientChatSenderRole.CLIENT,
                period.from(), period.to(), PageRequest.of(0, MESSAGE_LIMIT));
        boolean erased = false;
        for (ClientMessageBrief message : newestFirst) {
            String text = message.getMessageText();
            if (text == null || text.isBlank()) {
                // The retention job erased the text: what this message was can no longer be told.
                erased = true;
            } else if (ClientChatContentClassifier.pictureOrDocument(text)) {
                return Check.file(message.getMessageAt(),
                        message.getPlatform() == null ? null : message.getPlatform().name());
            }
        }
        if (erased || newestFirst.size() >= MESSAGE_LIMIT) {
            return Check.unknown();
        }
        // No client message at all can also mean that the company's chats are not recorded.
        return messages.existsByCompany_IdAndMessageAtGreaterThanEqual(
                period.companyId(), period.from().minusDays(RECORDED_LOOKBACK_DAYS))
                ? Check.noFile()
                : Check.unknown();
    }
}
