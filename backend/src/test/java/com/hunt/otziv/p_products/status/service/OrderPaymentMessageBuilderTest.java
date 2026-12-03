package com.hunt.otziv.p_products.status.service;

import com.hunt.otziv.bad_reviews.service.BadReviewTaskService;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.model.Filial;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.payments.dto.ManagerPaymentLinkResponse;
import com.hunt.otziv.payments.service.PaymentLinkService;
import com.hunt.otziv.u_users.model.Manager;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderPaymentMessageBuilderTest {

    @Mock
    private AppSettingService appSettingService;

    @Mock
    private ObjectProvider<PaymentLinkService> paymentLinkServiceProvider;

    @Mock
    private PaymentLinkService paymentLinkService;

    @Mock
    private BadReviewTaskService badReviewTaskService;

    @Test
    void managerTextSourceUsesManagerPaymentText() {
        Order order = order();
        order.getManager().setPayText("АЛЬФА-БАНК по счету 123");
        when(appSettingService.getString(AppSettingService.CLIENT_MESSAGES_PAYMENT_INSTRUCTION_SOURCE, "MANAGER_TEXT"))
                .thenReturn("MANAGER_TEXT");
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1800));

        String message = service().publishedOrderPaymentMessage(order);

        assertTrue(message.contains("Компания. Филиал"));
        assertTrue(message.contains("АЛЬФА-БАНК по счету 123"));
        assertTrue(message.contains("К оплате: 1800 руб."));
        verifyNoInteractions(paymentLinkServiceProvider, paymentLinkService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TBANK_LINK", "BANK_LINK", "TOCHKA_LINK"})
    void bankSourceCreatesPaymentLink(String source) {
        Order order = order();
        order.getManager().setPayText("старый текст оплаты");
        when(appSettingService.getString(AppSettingService.CLIENT_MESSAGES_PAYMENT_INSTRUCTION_SOURCE, "MANAGER_TEXT"))
                .thenReturn(source);
        when(paymentLinkServiceProvider.getObject()).thenReturn(paymentLinkService);
        when(paymentLinkService.createForOrderInNewTransaction(10L)).thenReturn(new ManagerPaymentLinkResponse(
                "token",
                "https://o-ogo.ru/pay/token",
                10L,
                BigDecimal.valueOf(1500),
                150000,
                "CREATED",
                "BANK_FORM",
                LocalDateTime.now().plusDays(90),
                "Ссылка на оплату: https://o-ogo.ru/pay/token",
                "Компания. Филиал\n\nЗдравствуйте, ваш заказ выполнен. К оплате: 1500 руб.\n\nСсылка на оплату: https://o-ogo.ru/pay/token"
        ));

        String message = service().publishedOrderPaymentMessage(order);

        assertTrue(message.contains("Ссылка на оплату: https://o-ogo.ru/pay/token"));
        assertTrue(message.contains("К оплате: 1500 руб."));
        assertFalse(message.contains("старый текст оплаты"));
        verify(paymentLinkService).createForOrderInNewTransaction(10L);
    }

    @Test
    void scheduledPreparationUsesTheExistingTransactionAndPreservesTransferNumber() {
        when(appSettingService.getString(AppSettingService.CLIENT_MESSAGES_PAYMENT_INSTRUCTION_SOURCE, "MANAGER_TEXT"))
                .thenReturn("BANK_LINK");
        when(paymentLinkServiceProvider.getObject()).thenReturn(paymentLinkService);
        when(paymentLinkService.createForOrderInCurrentTransaction(10L)).thenReturn(new ManagerPaymentLinkResponse(
                "token", "", 10L, BigDecimal.valueOf(1500), 150000, "CREATED", "MANUAL_MOBILE_BANK",
                LocalDateTime.now().plusDays(90), "instruction", "frozen message", "2202208238396676"));

        var prepared = service().publishedOrderPaymentMessageInCurrentTransaction(order());

        assertEquals("frozen message", prepared.message());
        assertEquals("2202208238396676", prepared.telegramCopyTransferNumber());
        verify(paymentLinkService).createForOrderInCurrentTransaction(10L);
        org.mockito.Mockito.verify(paymentLinkService, org.mockito.Mockito.never()).createForOrderInNewTransaction(10L);
    }

    @Test
    void routedMobileBankSourcePropagatesFrozenTransferNumberStructurally() {
        Order order = order();
        when(appSettingService.getString(AppSettingService.CLIENT_MESSAGES_PAYMENT_INSTRUCTION_SOURCE, "MANAGER_TEXT"))
                .thenReturn("TBANK_LINK");
        when(paymentLinkServiceProvider.getObject()).thenReturn(paymentLinkService);
        when(paymentLinkService.createForOrderInNewTransaction(10L)).thenReturn(new ManagerPaymentLinkResponse(
                "token", "", 10L, BigDecimal.valueOf(1500), 150000, "CREATED", "MANUAL_MOBILE_BANK",
                LocalDateTime.now().plusDays(90),
                "Перевод по номеру карты: 2202208238396676",
                "Компания. Филиал\n\nК оплате: 1500 руб.\nПеревод по номеру карты: 2202208238396676",
                "2202208238396676"
        ));

        OrderPaymentMessageBuilder.PreparedPaymentMessage prepared =
                service().publishedOrderPaymentMessageWithTransfer(order);

        assertEquals("2202208238396676", prepared.telegramCopyTransferNumber());
        assertTrue(prepared.message().contains("2202208238396676"));
    }

    @Test
    void payableCalculationFailureNeverFallsBackToBaseOrderSum() {
        Order order = order();
        when(appSettingService.getString(AppSettingService.CLIENT_MESSAGES_PAYMENT_INSTRUCTION_SOURCE, "MANAGER_TEXT"))
                .thenReturn("MANAGER_TEXT");
        when(badReviewTaskService.getPayableSum(order)).thenThrow(new IllegalStateException("summary unavailable"));

        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service().publishedOrderPaymentMessage(order));
    }

    @Test
    void tbankPreviewUsesFactualAmountWithoutCreatingLink() {
        Order order = order();
        when(appSettingService.getString(AppSettingService.CLIENT_MESSAGES_PAYMENT_INSTRUCTION_SOURCE, "MANAGER_TEXT"))
                .thenReturn("TBANK_LINK");
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(1800));

        String preview = service().publishedOrderPaymentMessagePreview(order);

        assertTrue(preview.contains("К оплате: 1800 руб."));
        assertTrue(preview.contains("ссылка будет создана при отправке"));
        verifyNoInteractions(paymentLinkServiceProvider, paymentLinkService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Восстановление", " Восстановление ", "ВОССТАНОВЛЕНИЕ"})
    void recoveryWithoutPayableSumNeedsNoInvoice(String productTitle) {
        Order order = orderWith(productTitle, "Отзыв 2ГИС");
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.ZERO);

        assertTrue(service().shouldSkipPublishedPayment(order));
        verifyNoInteractions(paymentLinkServiceProvider, paymentLinkService);
    }

    @Test
    void recoveryWithPayableSumStillNeedsInvoice() {
        Order order = orderWith("Восстановление");
        when(badReviewTaskService.getPayableSum(order)).thenReturn(BigDecimal.valueOf(500));

        assertFalse(service().shouldSkipPublishedPayment(order));
    }

    @Test
    void ordinaryProductWithoutPayableSumStillNeedsInvoice() {
        Order order = orderWith("Отзыв 2ГИС", "Восстановление отзывов");

        assertFalse(service().shouldSkipPublishedPayment(order));
        verifyNoInteractions(badReviewTaskService);
    }

    @Test
    void unreadableRecoverySumIsReportedInsteadOfSkippingTheInvoice() {
        Order order = orderWith("Восстановление");
        when(badReviewTaskService.getPayableSum(order)).thenThrow(new IllegalStateException("summary unavailable"));

        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service().shouldSkipPublishedPayment(order));
    }

    private OrderPaymentMessageBuilder service() {
        return new OrderPaymentMessageBuilder(appSettingService, paymentLinkServiceProvider, badReviewTaskService);
    }

    private Order orderWith(String... productTitles) {
        Order order = order();
        order.setSum(BigDecimal.ZERO);
        java.util.List<com.hunt.otziv.p_products.model.OrderDetails> details = new java.util.ArrayList<>();
        for (String title : productTitles) {
            com.hunt.otziv.p_products.model.Product product = new com.hunt.otziv.p_products.model.Product();
            product.setTitle(title);
            com.hunt.otziv.p_products.model.OrderDetails detail = new com.hunt.otziv.p_products.model.OrderDetails();
            detail.setProduct(product);
            details.add(detail);
        }
        order.setDetails(details);
        return order;
    }

    private Order order() {
        Company company = new Company();
        company.setTitle("Компания");

        Filial filial = new Filial();
        filial.setTitle("Филиал");

        Manager manager = new Manager();
        manager.setClientId("client");

        Order order = new Order();
        order.setId(10L);
        order.setCompany(company);
        order.setFilial(filial);
        order.setManager(manager);
        order.setSum(BigDecimal.valueOf(1500));
        return order;
    }
}
