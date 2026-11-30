package com.hunt.otziv.client_chat_control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Check;
import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Outcome;
import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Period;
import com.hunt.otziv.client_chat_control.model.ClientChatDirection;
import com.hunt.otziv.client_chat_control.model.ClientChatPlatform;
import com.hunt.otziv.client_chat_control.model.ClientChatSenderRole;
import com.hunt.otziv.client_chat_control.repository.ClientChatMessageRepository;
import com.hunt.otziv.client_chat_control.repository.ClientChatMessageRepository.ClientMessageBrief;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

class ClientChatFileHistoryServiceTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 11, 27, 10, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 11, 28, 18, 0);

    private final ClientChatMessageRepository messages = mock(ClientChatMessageRepository.class);
    private final ClientChatFileHistoryService service = new ClientChatFileHistoryService(messages);

    @Test
    void theLatestPictureOrDocumentOfThePeriodIsReported() {
        clientMessages(7L,
                message(TO.minusHours(1), ClientChatPlatform.WHATSAPP, "Оплатила, спасибо"),
                message(TO.minusHours(2), ClientChatPlatform.WHATSAPP, "[Вложение: image] чек"),
                message(TO.minusHours(9), ClientChatPlatform.TELEGRAM, "[Вложение: document] receipt.pdf"));

        Check check = only(new Period(7L, FROM, TO));

        assertThat(check.outcome()).isEqualTo(Outcome.FILE_FOUND);
        assertThat(check.fileAt()).isEqualTo(TO.minusHours(2));
        assertThat(check.platform()).isEqualTo("WHATSAPP");
        verify(messages, never()).existsByCompany_IdAndMessageAtGreaterThanEqual(anyLong(), any());
    }

    @Test
    void onlyClientMessagesOfTheCompanyInsideThePeriodAreRead() {
        clientMessages(7L);
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(anyLong(), any())).thenReturn(true);

        only(new Period(7L, FROM, TO));

        ArgumentCaptor<Pageable> limit = ArgumentCaptor.forClass(Pageable.class);
        verify(messages).findCompanyMessagesNewestFirst(eq(7L), eq(ClientChatDirection.INCOMING),
                eq(ClientChatSenderRole.CLIENT), eq(FROM), eq(TO), limit.capture());
        assertThat(limit.getValue().getPageNumber()).isZero();
        assertThat(limit.getValue().getPageSize()).isEqualTo(ClientChatFileHistoryService.MESSAGE_LIMIT);
    }

    @Test
    void aVoiceNoteAStickerOrPlainTextIsNotAFile() {
        clientMessages(7L,
                message(TO.minusHours(1), ClientChatPlatform.WHATSAPP, "[Вложение: ptt]"),
                message(TO.minusHours(2), ClientChatPlatform.WHATSAPP, "[Вложение: sticker]"),
                message(TO.minusHours(3), ClientChatPlatform.MAX, "[Вложение: video]"),
                message(TO.minusHours(4), ClientChatPlatform.WHATSAPP, "[Вложение: revoked]"),
                message(TO.minusHours(5), ClientChatPlatform.WHATSAPP, "Чек пришлю вечером"));
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(anyLong(), any())).thenReturn(true);

        assertThat(only(new Period(7L, FROM, TO))).isEqualTo(Check.noFile());
    }

    @Test
    void recordedChatWithoutAFileSaysNoFile() {
        clientMessages(7L, message(TO.minusHours(5), ClientChatPlatform.TELEGRAM, "Добрый день"));
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(7L,
                FROM.minusDays(ClientChatFileHistoryService.RECORDED_LOOKBACK_DAYS))).thenReturn(true);

        assertThat(only(new Period(7L, FROM, TO))).isEqualTo(Check.noFile());
    }

    @Test
    void aCompanyWhoseChatsAreNotRecordedIsUnknownNotEmpty() {
        clientMessages(7L);
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(anyLong(), any())).thenReturn(false);

        assertThat(only(new Period(7L, FROM, TO))).isEqualTo(Check.unknown());
    }

    @Test
    void erasedTextNeverProvesThatThereWasNoFile() {
        clientMessages(7L,
                message(TO.minusHours(1), ClientChatPlatform.WHATSAPP, "Добрый день"),
                message(TO.minusHours(30), ClientChatPlatform.WHATSAPP, ""),
                message(TO.minusHours(31), ClientChatPlatform.WHATSAPP, null));
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(anyLong(), any())).thenReturn(true);

        assertThat(only(new Period(7L, FROM, TO))).isEqualTo(Check.unknown());
    }

    @Test
    void aFileStillCountsWhenOlderMessagesOfThePeriodAreErased() {
        clientMessages(7L,
                message(TO.minusHours(30), ClientChatPlatform.WHATSAPP, ""),
                message(TO.minusHours(3), ClientChatPlatform.MAX, "[Вложение: file]"));

        Check check = only(new Period(7L, FROM, TO));

        assertThat(check.outcome()).isEqualTo(Outcome.FILE_FOUND);
        assertThat(check.platform()).isEqualTo("MAX");
    }

    @Test
    void aPeriodWithMoreMessagesThanAreReadIsUnknown() {
        List<ClientMessageBrief> many = new ArrayList<>();
        for (int index = 0; index < ClientChatFileHistoryService.MESSAGE_LIMIT; index++) {
            many.add(message(TO.minusMinutes(index), ClientChatPlatform.WHATSAPP, "сообщение " + index));
        }
        when(messages.findCompanyMessagesNewestFirst(eq(7L), any(), any(), any(), any(), any())).thenReturn(many);
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(anyLong(), any())).thenReturn(true);

        assertThat(only(new Period(7L, FROM, TO))).isEqualTo(Check.unknown());
    }

    @Test
    void anIncompleteOrReversedPeriodIsUnknownWithoutReading() {
        List<Check> checks = service.latestClientFiles(Arrays.asList(
                null,
                new Period(null, FROM, TO),
                new Period(7L, null, TO),
                new Period(7L, FROM, null),
                new Period(7L, TO, FROM)));

        assertThat(checks).hasSize(5).containsOnly(Check.unknown());
        verifyNoInteractions(messages);
    }

    @Test
    void everyPeriodGetsItsOwnAnswerInTheSameOrder() {
        clientMessages(7L, message(TO.minusHours(2), ClientChatPlatform.WHATSAPP, "[Вложение: photo]"));
        clientMessages(8L);
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(eq(8L), any())).thenReturn(true);
        clientMessages(9L);
        when(messages.existsByCompany_IdAndMessageAtGreaterThanEqual(eq(9L), any())).thenReturn(false);

        List<Check> checks = service.latestClientFiles(List.of(
                new Period(7L, FROM, TO), new Period(8L, FROM, TO), new Period(9L, FROM, TO)));

        assertThat(checks).extracting(Check::outcome)
                .containsExactly(Outcome.FILE_FOUND, Outcome.NO_FILE, Outcome.UNKNOWN);
        assertThat(service.latestClientFiles(null)).isEmpty();
    }

    /** A failed chat read must not mark a payment transaction for rollback: the read runs in its own transaction. */
    @Test
    void theReadRunsInItsOwnReadOnlyTransaction() throws Exception {
        Method method = ClientChatFileHistoryService.class.getMethod("latestClientFiles", List.class);
        Transactional transactional = method.getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(transactional.readOnly()).isTrue();
    }

    private Check only(Period period) {
        List<Check> checks = service.latestClientFiles(List.of(period));
        assertThat(checks).hasSize(1);
        return checks.get(0);
    }

    private void clientMessages(Long companyId, ClientMessageBrief... newestFirst) {
        when(messages.findCompanyMessagesNewestFirst(eq(companyId), any(), any(), any(), any(), any()))
                .thenReturn(List.of(newestFirst));
    }

    private static ClientMessageBrief message(LocalDateTime at, ClientChatPlatform platform, String text) {
        return new ClientMessageBrief() {
            @Override
            public LocalDateTime getMessageAt() {
                return at;
            }

            @Override
            public ClientChatPlatform getPlatform() {
                return platform;
            }

            @Override
            public String getMessageText() {
                return text;
            }
        };
    }
}
