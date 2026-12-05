package com.hunt.otziv.c_companies.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ClientChatMessengerTest {

    @ParameterizedTest
    @CsvSource({
            "https://chat.whatsapp.com/AbCdEf123, WhatsApp",
            "chat.whatsapp.com/AbCdEf123, WhatsApp",
            "HTTPS://CHAT.WHATSAPP.COM/AbCdEf123, WhatsApp",
            "https://t.me/+AbCdEf123, Telegram",
            "t.me/joinchat/AbCdEf123, Telegram",
            "https://telegram.me/client_group, Telegram",
            "https://telegram.dog/client_group, Telegram",
            "tg://resolve?domain=client_group, Telegram",
            "https://max.ru/join/AbCdEf123, MAX",
            "https://web.max.ru/-71234567890, MAX",
            "max.ru/join/AbCdEf123, MAX"
    })
    void namesTheMessengerOfTheClientChat(String link, String messenger) {
        assertThat(ClientChatMessenger.label(link)).isEqualTo(messenger);
        assertThat(ClientChatMessenger.label("  " + link + "\t")).isEqualTo(messenger);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void saysTheLinkIsMissingWhenThereIsNone(String link) {
        assertThat(ClientChatMessenger.label(link)).isEqualTo("ссылка на чат не указана");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://vk.com/club123", "whatsapp group", "https://t.me", "https://max.ru/",
            "https://evil.example/chat.whatsapp.com/x", "https://t.me.example.com/x", "Zona красоты"})
    void neverGuessesAMessengerFromAnUnknownLink(String link) {
        assertThat(ClientChatMessenger.label(link)).isEqualTo("ссылка на чат не распознана");
    }
}
