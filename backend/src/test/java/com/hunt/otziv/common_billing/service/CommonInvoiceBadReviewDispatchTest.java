package com.hunt.otziv.common_billing.service;

import com.hunt.otziv.client_messages.api.BackgroundDispatchBudget;
import com.hunt.otziv.client_messages.api.ClientMessageDelivery;
import com.hunt.otziv.client_messages.dto.ClientMessageSendResult;
import java.util.Optional;
import com.hunt.otziv.common.StaffCalendar;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.*;

class CommonInvoiceBadReviewDispatchTest {
    private final CommonInvoiceMessageQueue queue = mock();
    private final CommonInvoiceDeliveryService invoices = mock();
    private final ClientMessageDelivery delivery = mock();
    private final BackgroundDispatchBudget budget = mock();
    private final CommonInvoiceMessageWorker worker = new CommonInvoiceMessageWorker(queue, invoices, delivery);
    private final PreparedCommonInvoiceMessage notice = new PreparedCommonInvoiceMessage(374L, null, "sender", "group",
            "Обновлённый счёт", null, false, false, false, "bad-review-invoice:374:2", false, null, 340000);

    @ParameterizedTest
    @ValueSource(strings = {"outside_business_window", "daily_limit", "rate_limited", "automation_paused"})
    void holidayManualReminderResumesOnlyWithBudget(String hold) {
        var holiday = LocalDate.of(2027, 1, 1);
        var reminder = new PreparedCommonInvoiceMessage(439L, null, "sender", "group", "Напоминание", null,
                true, true, false, "invoice-message:439:op", false, null, 200000);
        var first = new CommonInvoiceMessageQueue.Claim(reminder.operationId(), 439L, "QUEUED", 0, "first");
        var second = new CommonInvoiceMessageQueue.Claim(reminder.operationId(), 439L, "RETRYABLE", 0, "second");
        ReflectionTestUtils.setField(worker, "dispatchBudget", budget);
        try (var calendar = mockStatic(StaffCalendar.class)) {
            calendar.when(StaffCalendar::todayOff).thenReturn(true);
            worker.tick();
            verifyNoInteractions(queue, invoices, delivery, budget);
            calendar.when(StaffCalendar::todayOff).thenReturn(false);
            calendar.when(StaffCalendar::daysOff).thenReturn(Set.of(holiday));
            calendar.when(StaffCalendar::today).thenReturn(holiday.plusDays(6));
            when(queue.claim()).thenReturn(Optional.of(first), Optional.empty(), Optional.of(second), Optional.empty());
            when(queue.snapshot(reminder.operationId())).thenReturn(reminder);
            when(queue.preparedAt(reminder.operationId())).thenReturn(holiday.atTime(19, 19));
            when(invoices.messageDeliveryEnabled()).thenReturn(true);
            when(invoices.queuedMessageMayDispatch(reminder)).thenReturn(true);
            var slot = holiday.plusDays(6).atTime(10, 0);
            when(budget.reserveForSender(BackgroundDispatchBudget.Purpose.PAYMENT_REMINDER, "COMMON_INVOICE",
                    439L, reminder.chatCompany(), "sender"))
                    .thenReturn(new BackgroundDispatchBudget.Admission(false, hold, hold, slot),
                            BackgroundDispatchBudget.Admission.allow());
            worker.tick();
            verify(queue, never()).markDispatchStarted(any());
            verify(invoices, never()).sendPreparedPaymentMessage(any());
            verify(invoices).finishQueuedMessage(eq(first), eq(reminder), argThat(r -> hold.equals(r.errorCode())), eq(true), eq(slot));
            worker.tick();
            verify(queue).markDispatchStarted(second);
            verify(invoices).sendPreparedPaymentMessage(reminder);
        }
    }

    @Test
    void ordinaryManualReminderAfterHolidayStillSendsImmediately() {
        var date = LocalDate.of(2027, 1, 7);
        var manual = new PreparedCommonInvoiceMessage(439L, null, "sender", "group", "Напоминание", null,
                true, true, false, "invoice-message:439:new", false, null, 200000);
        var item = new CommonInvoiceMessageQueue.Claim(manual.operationId(), 439L, "QUEUED", 0, "new");
        try (var calendar = mockStatic(StaffCalendar.class)) {
            calendar.when(StaffCalendar::today).thenReturn(date);
            calendar.when(StaffCalendar::daysOff).thenReturn(Set.of(date.minusDays(1)));
            when(queue.claim()).thenReturn(Optional.of(item), Optional.empty());
            when(queue.snapshot(manual.operationId())).thenReturn(manual);
            when(queue.preparedAt(manual.operationId())).thenReturn(date.atTime(11, 0));
            when(invoices.messageDeliveryEnabled()).thenReturn(true);
            when(invoices.queuedMessageMayDispatch(manual)).thenReturn(true);
            worker.tick();
            verify(invoices).sendPreparedPaymentMessage(manual);
            verifyNoInteractions(budget);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"automation_paused", "outside_business_window", "daily_limit", "rate_limited"})
    void preservesNoticeDuringHoldAndResumesThroughTheSameBudget(String reason) {
        ReflectionTestUtils.setField(worker, "dispatchBudget", budget);
        var first = new CommonInvoiceMessageQueue.Claim(notice.operationId(), 374L, "QUEUED", 0, "first");
        var second = new CommonInvoiceMessageQueue.Claim(notice.operationId(), 374L, "RETRYABLE", 0, "second");
        when(queue.claim()).thenReturn(Optional.of(first), Optional.empty(), Optional.of(second), Optional.empty());
        when(queue.snapshot(notice.operationId())).thenReturn(notice);
        when(invoices.messageDeliveryEnabled()).thenReturn(true);
        when(invoices.queuedMessageMayDispatch(notice)).thenReturn(true);
        when(budget.reserveForSender(BackgroundDispatchBudget.Purpose.BAD_REVIEW_INVOICE, "COMMON_INVOICE", 374L,
                notice.chatCompany(), "sender")).thenReturn(new BackgroundDispatchBudget.Admission(false, reason, reason, null),
                BackgroundDispatchBudget.Admission.allow());
        worker.tick();
        verify(invoices, never()).sendPreparedPaymentMessage(any());
        verify(invoices).finishQueuedMessage(eq(first), eq(notice), argThat(r -> reason.equals(r.errorCode())), eq(true), isNull());
        worker.tick();
        verify(invoices, times(1)).sendPreparedPaymentMessage(notice);
    }

    @Test
    void heldReminderComesBackAtTheSlotTheAutoresponderNamed() {
        // ТопБанкрот, 28–29.11.2026: a fixed five-minute recheck lost every free slot to the ordinary autoresponder.
        ReflectionTestUtils.setField(worker, "dispatchBudget", budget);
        var reminder = new PreparedCommonInvoiceMessage(268L, null, "whatsapp_vika", "group", "Напоминаем об оплате", null,
                true, false, false, "invoice-message:268:op", false, null, 790000);
        var claim = new CommonInvoiceMessageQueue.Claim(reminder.operationId(), 268L, "RETRYABLE", 0, "held");
        var slot = java.time.LocalDateTime.now().plusSeconds(37);
        when(queue.claim()).thenReturn(Optional.of(claim), Optional.empty());
        when(queue.snapshot(reminder.operationId())).thenReturn(reminder);
        when(invoices.messageDeliveryEnabled()).thenReturn(true);
        when(invoices.queuedMessageMayDispatch(reminder)).thenReturn(true);
        when(budget.reserveForSender(BackgroundDispatchBudget.Purpose.PAYMENT_REMINDER, "COMMON_INVOICE", 268L,
                reminder.chatCompany(), "whatsapp_vika"))
                .thenReturn(new BackgroundDispatchBudget.Admission(false, "rate_limited", "Следующий слот", slot));
        worker.tick();
        verify(invoices, never()).sendPreparedPaymentMessage(any());
        verify(invoices).finishQueuedMessage(eq(claim), eq(reminder), argThat(r -> "rate_limited".equals(r.errorCode())),
                eq(true), eq(slot));
    }

    @Test
    void heldRecheckDelayFollowsTheSlotWithinFiveMinutes() {
        var now = java.time.LocalDateTime.of(2026, 11, 29, 15, 46, 9);
        org.assertj.core.api.Assertions.assertThat(CommonInvoiceDeliveryService.heldRecheckDelaySeconds(now.plusSeconds(37), now)).isEqualTo(38);
        org.assertj.core.api.Assertions.assertThat(CommonInvoiceDeliveryService.heldRecheckDelaySeconds(now.minusSeconds(5), now)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(CommonInvoiceDeliveryService.heldRecheckDelaySeconds(now.plusHours(9), now)).isEqualTo(300);
        org.assertj.core.api.Assertions.assertThat(CommonInvoiceDeliveryService.heldRecheckDelaySeconds(null, now)).isEqualTo(300);
    }

    @Test
    void missingHistoryForUnknownSendNeverRepeatsPaymentNotice() {
        var claim = new CommonInvoiceMessageQueue.Claim(notice.operationId(), 374L, "UNKNOWN", 1, "recovery");
        when(queue.claim()).thenReturn(Optional.of(claim), Optional.empty());
        when(queue.snapshot(notice.operationId())).thenReturn(notice);
        when(delivery.recoverRecordedOutcomeFromChat(eq(notice.operationId()), any()))
                .thenReturn(ClientMessageSendResult.failed("receipt_history_unavailable", "История недоступна"));
        worker.tick();
        verify(invoices, never()).sendPreparedPaymentMessage(any());
        verifyNoInteractions(budget);
        verify(invoices).finishQueuedMessage(eq(claim), eq(notice), argThat(r -> !r.sent()), eq(false), isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"automation_paused", "outside_business_window", "daily_limit", "rate_limited"})
    void automaticInvoiceRecoveryWaitsAndResumesOnce(String reason) {
        ReflectionTestUtils.setField(worker, "dispatchBudget", budget);
        var recovery = new PreparedCommonInvoiceMessage(406L, null, "sender", "group", "К оплате 2500", null,
                false, false, false, "invoice-recovery:406:one", false, null, 250000);
        var first = new CommonInvoiceMessageQueue.Claim(recovery.operationId(), 406L, "QUEUED", 0, "first");
        var second = new CommonInvoiceMessageQueue.Claim(recovery.operationId(), 406L, "RETRYABLE", 0, "second");
        when(queue.claim()).thenReturn(Optional.of(first), Optional.empty(), Optional.of(second), Optional.empty());
        when(queue.snapshot(recovery.operationId())).thenReturn(recovery);
        when(invoices.messageDeliveryEnabled()).thenReturn(true);
        when(invoices.invoiceRecoveryEnabled()).thenReturn(true);
        when(invoices.queuedMessageMayDispatch(recovery)).thenReturn(true);
        when(budget.reserveForSender(BackgroundDispatchBudget.Purpose.INVOICE_RECOVERY, "COMMON_INVOICE", 406L,
                recovery.chatCompany(), "sender")).thenReturn(new BackgroundDispatchBudget.Admission(false, reason, reason, null),
                BackgroundDispatchBudget.Admission.allow());
        worker.tick();
        verify(invoices, never()).sendPreparedPaymentMessage(any());
        worker.tick();
        worker.tick();
        verify(invoices, times(1)).sendPreparedPaymentMessage(recovery);
    }
}
