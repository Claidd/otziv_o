package com.hunt.otziv.payments.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.hunt.otziv.c_companies.api.ClientChatMessenger;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.p_products.model.Order;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The messenger named to the owner must be the platform the invoice card shows and the delivery writes to;
 * a new or changed chat-link rule has to change both.
 */
class ClientChatMessengerAgreementTest {

    private static final Map<String, String> PLATFORM_BY_LABEL = Map.of(
            "WhatsApp", "WHATSAPP",
            "Telegram", "TELEGRAM",
            "MAX", "MAX",
            ClientChatMessenger.MISSING, "UNKNOWN",
            ClientChatMessenger.UNRECOGNIZED, "UNKNOWN");

    private final PaymentLinkPresenter presenter = mock(PaymentLinkPresenter.class, CALLS_REAL_METHODS);

    @BeforeEach
    void normalizeLikeTheBankObservationService() {
        // The presenter delegates normalize() through two services to PaymentBankObservationService: null → "", trim.
        doAnswer(invocation -> {
            String value = invocation.getArgument(0);
            return value == null ? "" : value.trim();
        }).when(presenter).normalize(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "https://chat.whatsapp.com/AbC", " CHAT.WHATSAPP.COM/AbC ", "https://t.me/+AbC",
            "t.me/joinchat/AbC", "https://telegram.me/group", "https://telegram.dog/group", "tg://resolve?domain=group",
            "https://max.ru/join/AbC", "https://web.max.ru/-7123", "https://vk.com/club1", "https://t.me",
            "https://evil.example/chat.whatsapp.com/x", "Zona красоты"})
    void ownerNoticeNamesThePlatformTheInvoiceCardShows(String link) {
        Company company = new Company();
        company.setUrlChat(link);
        Order order = new Order();
        order.setCompany(company);

        assertThat(PLATFORM_BY_LABEL.get(ClientChatMessenger.label(link)))
                .as(link)
                .isEqualTo(presenter.clientChatPlatform(order));
    }
}
