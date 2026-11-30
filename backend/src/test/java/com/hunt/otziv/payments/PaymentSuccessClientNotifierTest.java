package com.hunt.otziv.payments;

import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import com.hunt.otziv.client_messages.service.ClientChatMessageSender;
import com.hunt.otziv.client_messages.service.ScheduledClientMessageService;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.payments.config.TbankPaymentProperties;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentMethod;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.service.PaymentSuccessClientNotifier;
import com.hunt.otziv.u_users.model.Manager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Mock;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentSuccessClientNotifierTest {

    @Mock
    private ClientChatMessageSender messageSender;

    @Mock
    private AppSettingService appSettingService;

    @Test
    void notifySuccessSendsPaymentPageAndReceiptNoticeToCompanyMessenger() {
        TbankPaymentProperties properties = new TbankPaymentProperties();
        properties.setPublicBaseUrl("https://o-ogo.ru/");
        PaymentSuccessClientNotifier notifier = new PaymentSuccessClientNotifier(messageSender, properties, appSettingService,
                org.mockito.Mockito.mock(com.hunt.otziv.client_messages.api.NotificationFollowup.class));

        Manager manager = new Manager();
        manager.setClientId("wa-client");
        Company company = new Company();
        company.setTitle("Компания О!");
        company.setGroupId("wa-group");
        company.setManager(manager);
        Order order = new Order();
        order.setId(22386L);
        order.setCompany(company);

        PaymentLink link = new PaymentLink();
        link.setId(101L);
        link.setOrder(order);
        link.setToken("pay-token");
        link.setAmountKopecks(25000L);
        link.setConfirmedAmountKopecks(25000L);
        link.setPayerEmail("client@example.ru");
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(messageSender.sendWithOperationId(eq(company), eq("wa-client"), eq("wa-group"), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.isNull(), eq("payment-success:101")))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "provider-receipt-101"));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
        when(appSettingService.getString(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_SUCCESS_TEXT,
                ScheduledClientMessageService.DEFAULT_PAYMENT_SUCCESS_TEXT
        )).thenReturn(ScheduledClientMessageService.DEFAULT_PAYMENT_SUCCESS_TEXT);

        ClientMessageSendResult result = notifier.notifySuccess(link);

        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendWithOperationId(eq(company), eq("wa-client"), eq("wa-group"), messageCaptor.capture(), org.mockito.ArgumentMatchers.isNull(), eq("payment-success:101"));
        String message = messageCaptor.getValue();
        assertTrue(result.sent());
        assertTrue(message.contains("Оплата прошла успешно."));
        assertTrue(message.contains("Новый заказ принят в работу."));
        assertTrue(message.contains("Заказ №22386"));
        assertTrue(message.contains("Сумма: 250 ₽"));
        assertTrue(message.contains("Страница оплаты: https://o-ogo.ru/pay/pay-token"));
        assertTrue(message.contains("Чек будет отправлен на e-mail: client@example.ru."));
    }

    @Test
    void notifySuccessUsesManualConfirmationTextForManualPayments() {
        TbankPaymentProperties properties = new TbankPaymentProperties();
        properties.setPublicBaseUrl("https://o-ogo.ru/");
        PaymentSuccessClientNotifier notifier = new PaymentSuccessClientNotifier(messageSender, properties, appSettingService,
                org.mockito.Mockito.mock(com.hunt.otziv.client_messages.api.NotificationFollowup.class));

        Manager manager = new Manager();
        manager.setClientId("wa-client");
        Company company = new Company();
        company.setTitle("Галерея");
        company.setGroupId("wa-group");
        company.setManager(manager);
        Order order = new Order();
        order.setId(25362L);
        order.setCompany(company);

        PaymentLink link = new PaymentLink();
        link.setId(101L);
        link.setOrder(order);
        link.setToken("manual-token");
        link.setAmountKopecks(110000L);
        link.setConfirmedAmountKopecks(110000L);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setPayerEmail("client@example.ru");
        link.setStatus(PaymentLinkStatus.CONFIRMED);
        link.setExpiresAt(LocalDateTime.now().plusDays(1));

        when(messageSender.sendWithOperationId(eq(company), eq("wa-client"), eq("wa-group"), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.isNull(), eq("payment-success:101")))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "provider-receipt-101"));
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
        when(appSettingService.getString(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_SUCCESS_TEXT,
                ScheduledClientMessageService.DEFAULT_PAYMENT_SUCCESS_TEXT
        )).thenReturn(ScheduledClientMessageService.DEFAULT_PAYMENT_SUCCESS_TEXT);

        ClientMessageSendResult result = notifier.notifySuccess(link);

        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendWithOperationId(eq(company), eq("wa-client"), eq("wa-group"), messageCaptor.capture(), org.mockito.ArgumentMatchers.isNull(), eq("payment-success:101"));
        String message = messageCaptor.getValue();
        assertTrue(result.sent());
        assertTrue(message.contains("Оплата по реквизитам подтверждена."));
        assertTrue(message.contains("Менеджер сверил перевод по реквизитам. Заказ принят в работу."));
        assertTrue(message.contains("Заказ №25362"));
        assertTrue(message.contains("Компания: Галерея"));
        assertTrue(message.contains("Сумма: 1100 ₽"));
        // After a card transfer nobody sends a receipt: the payer keeps the receipt of their own bank.
        assertFalse(message.contains("Чек"));
        assertFalse(message.contains("client@example.ru"));
        assertTrue(message.endsWith("Сумма: 1100 ₽"));
        assertFalse(message.contains("Страница оплаты:"));
        assertFalse(message.contains("https://o-ogo.ru/pay/manual-token"));
    }

    /** The template stored on the VPS ends with {receiptText}; a card transfer must not get the promise through it. */
    @Test
    void theConfiguredTemplatePromisesNoReceiptAfterACardTransferButKeepsItForTheBankLink() {
        TbankPaymentProperties properties = new TbankPaymentProperties();
        properties.setPublicBaseUrl("https://o-ogo.ru/");
        PaymentSuccessClientNotifier notifier = new PaymentSuccessClientNotifier(messageSender, properties, appSettingService,
                org.mockito.Mockito.mock(com.hunt.otziv.client_messages.api.NotificationFollowup.class));
        Manager manager = new Manager();
        manager.setClientId("wa-client");
        Company company = new Company();
        company.setTitle("Галерея");
        company.setGroupId("wa-group");
        company.setManager(manager);
        Order order = new Order();
        order.setId(25362L);
        order.setCompany(company);
        String configured = "Оплата прошла успешно.\n\n{orderLine}{companyLine}Сумма: {sum}\nСтраница оплаты: {paymentPage}\n\n"
                + "Новый заказ принят в работу.\n{receiptText}";
        when(appSettingService.getBoolean(AppSettingService.CLIENT_MESSAGES_IMMEDIATE_ENABLED, true)).thenReturn(true);
        when(appSettingService.getString(
                AppSettingService.CLIENT_MESSAGES_PAYMENT_SUCCESS_TEXT,
                ScheduledClientMessageService.DEFAULT_PAYMENT_SUCCESS_TEXT
        )).thenReturn(configured);
        when(messageSender.sendWithOperationId(eq(company), eq("wa-client"), eq("wa-group"), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ClientMessageSendResult.sent("WhatsApp", "provider-receipt"));

        java.util.Map<PaymentMethod, String> messages = new java.util.EnumMap<>(PaymentMethod.class);
        long id = 200;
        for (PaymentMethod method : java.util.List.of(PaymentMethod.MANUAL_MOBILE_BANK, PaymentMethod.MANUAL_EXTERNAL_LINK,
                PaymentMethod.SBP_QR, PaymentMethod.BANK_FORM)) {
            for (String email : new String[] {"client@example.ru", null}) {
                PaymentLink link = new PaymentLink();
                link.setId(++id);
                link.setOrder(order);
                link.setToken("token-" + id);
                link.setAmountKopecks(110000L);
                link.setConfirmedAmountKopecks(110000L);
                link.setPaymentMethod(method);
                link.setPayerEmail(email);
                link.setStatus(PaymentLinkStatus.CONFIRMED);
                link.setExpiresAt(LocalDateTime.now().plusDays(1));

                notifier.notifySuccess(link);

                ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
                verify(messageSender).sendWithOperationId(eq(company), eq("wa-client"), eq("wa-group"), text.capture(),
                        org.mockito.ArgumentMatchers.isNull(), eq("payment-success:" + id));
                String message = text.getValue();
                boolean cardTransfer = method == PaymentMethod.MANUAL_MOBILE_BANK || method == PaymentMethod.MANUAL_EXTERNAL_LINK;
                assertTrue(message.contains("Сумма: 1100 ₽"), message);
                if (cardTransfer) {
                    assertFalse(message.contains("Чек"), message);
                    assertTrue(message.endsWith("Новый заказ принят в работу."), message);
                } else if (email == null) {
                    assertTrue(message.endsWith("Чек будет отправлен на e-mail."), message);
                } else {
                    assertTrue(message.endsWith("Чек будет отправлен на e-mail: client@example.ru."), message);
                }
                messages.put(method, message);
            }
        }
        assertTrue(messages.keySet().containsAll(java.util.List.of(PaymentMethod.values()).stream()
                .filter(method -> method != PaymentMethod.OWNER_PAPER_INVOICE).toList()));
    }

}
