package com.hunt.otziv.payments.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.contractor_payments.service.ContractorPaymentLiveRoutingService;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

class PaymentLinkExpirySweepTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 24, 10, 0);

    private final PaymentLinkRepository links = mock(PaymentLinkRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final PaymentLinkLifecycleService lifecycle = mock(PaymentLinkLifecycleService.class);
    private final ManualPaymentTaskReceiptIntegrationService taskReceipts = mock(ManualPaymentTaskReceiptIntegrationService.class);
    private final ContractorPaymentLiveRoutingService contractorRouting = mock(ContractorPaymentLiveRoutingService.class);
    private final SpecialistManualPaymentReviewGuard reviewGuard = mock(SpecialistManualPaymentReviewGuard.class);
    private final OrderPaymentLinkWorkflow workflow = new OrderPaymentLinkWorkflow(
            mock(PaymentLinkAmountPolicy.class), lifecycle, mock(PaymentLinkPreparationWorkflow.class),
            mock(BankObservationApplicationService.class), mock(PaymentLinkPresenter.class),
            mock(CommonInvoiceRouteSelector.class), mock(PaymentBankObservationService.class),
            links, orders, taskReceipts, contractorRouting, mock(PaymentLinkTransactionExecutor.class), reviewGuard);
    private PaymentLink link;

    @BeforeEach
    void setUp() {
        Order order = new Order();
        order.setId(26710L);
        link = new PaymentLink();
        link.setId(9001L);
        link.setOrder(order);
        link.setStatus(PaymentLinkStatus.CREATED);
        link.setPaymentMethod(PaymentMethod.BANK_FORM);
        link.setExpiresAt(NOW.minusDays(1));
        when(links.findOrderIdById(9001L)).thenReturn(Optional.of(26710L));
        when(orders.findByIdForCounterUpdate(26710L)).thenReturn(Optional.of(order));
        when(links.findByIdForUpdate(9001L)).thenReturn(Optional.of(link));
        when(lifecycle.canRetireStaleLink(link)).thenReturn(true);
    }

    @Test
    void aPastDueUnstartedLinkExpiresAndReleasesItsReserve() {
        assertThat(workflow.expirePastDueLink(9001L, NOW)).isTrue();

        assertThat(link.getStatus()).isEqualTo(PaymentLinkStatus.EXPIRED);
        assertThat(link.getLastError()).isEqualTo("Срок действия платежной ссылки истек");
        verify(taskReceipts).release(link, "Срок действия платежной ссылки истек");
        verify(links).save(link);
        verify(contractorRouting).releaseClosedPaymentLink(link);
    }

    @Test
    void aLinkWithAClientReportOrAPendingCheckIsLeftForAPerson() {
        link.setManualReportedAt(NOW.minusDays(3));
        assertThat(workflow.expirePastDueLink(9001L, NOW)).isFalse();

        link.setManualReportedAt(null);
        when(reviewGuard.hasPendingReview(26710L)).thenReturn(true);
        assertThat(workflow.expirePastDueLink(9001L, NOW)).isFalse();

        assertThat(link.getStatus()).isEqualTo(PaymentLinkStatus.CREATED);
        verify(links, never()).save(any());
        verify(contractorRouting, never()).releaseClosedPaymentLink(any());
    }

    @Test
    void aStartedBankOperationOrAnUnexpiredTermIsNotTouched() {
        when(lifecycle.canRetireStaleLink(link)).thenReturn(false);
        assertThat(workflow.expirePastDueLink(9001L, NOW)).isFalse();

        when(lifecycle.canRetireStaleLink(link)).thenReturn(true);
        link.setExpiresAt(NOW.plusHours(1));
        assertThat(workflow.expirePastDueLink(9001L, NOW)).isFalse();

        link.setExpiresAt(NOW.minusDays(1));
        link.setBankCancelNonce("cancel-in-flight");
        assertThat(workflow.expirePastDueLink(9001L, NOW)).isFalse();

        assertThat(link.getStatus()).isEqualTo(PaymentLinkStatus.CREATED);
        verify(taskReceipts, never()).release(any(PaymentLink.class), anyString());
    }

    @Test
    void theSweepContinuesAfterAFailureAndWrapsAroundAtTheEnd() {
        PaymentLinkRepository repository = mock(PaymentLinkRepository.class);
        OrderPaymentLinkWorkflow expiry = mock(OrderPaymentLinkWorkflow.class);
        when(repository.findPastDueUnstartedLinkIds(eq(0L), any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(5L, 6L));
        when(expiry.expirePastDueLink(5L, NOW)).thenThrow(new IllegalStateException("locked"));
        when(expiry.expirePastDueLink(6L, NOW)).thenReturn(true);
        PaymentLinkExpirySweep sweep = new PaymentLinkExpirySweep(repository, expiry);

        assertThat(sweep.run(NOW)).isEqualTo(1);
        // A short batch means the end was reached: the next pass starts from the beginning again.
        assertThat(sweep.run(NOW)).isEqualTo(1);
        verify(repository, never()).findPastDueUnstartedLinkIds(eq(6L), any(), any(), any(Pageable.class));
        verify(expiry, never()).expirePastDueLink(anyLong(), eq(NOW.plusDays(1)));
    }

    private void awaitedCardInstructionOfABannedOrder() {
        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        // The term of the instruction has not passed: only the ban closes it.
        link.setExpiresAt(NOW.plusDays(60));
        when(links.countLinkOfOrderInStatusSince(9001L, "Бан", NOW.minusHours(24))).thenReturn(1L);
    }

    @Test
    void theAwaitedCardInstructionOfAnOrderBannedADayAgoIsClosedAndItsReserveReleased() {
        awaitedCardInstructionOfABannedOrder();

        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).isTrue();

        assertThat(link.getStatus()).isEqualTo(PaymentLinkStatus.EXPIRED);
        assertThat(link.getLastError()).isEqualTo("Заказ закрыт без оплаты: инструкция перевода снята");
        verify(taskReceipts).release(link, "Заказ закрыт без оплаты: инструкция перевода снята");
        verify(links).save(link);
        verify(contractorRouting).releaseClosedPaymentLink(link);
        // The order is locked before its status is read, so the ban cannot be lifted in between.
        var inOrder = org.mockito.Mockito.inOrder(orders, links);
        inOrder.verify(orders).findByIdForCounterUpdate(26710L);
        inOrder.verify(links).countLinkOfOrderInStatusSince(9001L, "Бан", NOW.minusHours(24));
        inOrder.verify(links).findByIdForUpdate(9001L);

        link.setStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        link.setPaymentMethod(PaymentMethod.MANUAL_EXTERNAL_LINK);
        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).isTrue();
    }

    @Test
    void anOrderThatIsNotBannedOrWasBannedLessThanADayAgoKeepsItsInstruction() {
        awaitedCardInstructionOfABannedOrder();
        when(links.countLinkOfOrderInStatusSince(9001L, "Бан", NOW.minusHours(24))).thenReturn(0L);

        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).isFalse();

        assertThat(link.getStatus()).isEqualTo(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        verify(links, never()).findByIdForUpdate(anyLong());
        verify(links, never()).save(any());
        verify(contractorRouting, never()).releaseClosedPaymentLink(any());
        assertThat(OrderPaymentLinkWorkflow.BANNED_ORDER_GRACE).isEqualTo(java.time.Duration.ofHours(24));
    }

    @Test
    void aBankLinkAPaperInvoiceOrAnyOtherStateOfABannedOrderIsNeverClosedHere() {
        awaitedCardInstructionOfABannedOrder();
        for (PaymentMethod method : PaymentMethod.values()) {
            if (method == PaymentMethod.MANUAL_MOBILE_BANK || method == PaymentMethod.MANUAL_EXTERNAL_LINK) {
                continue;
            }
            link.setPaymentMethod(method);
            assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).as(method.name()).isFalse();
        }
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        for (PaymentLinkStatus status : PaymentLinkStatus.values()) {
            if (status == PaymentLinkStatus.WAITING_MANUAL_PAYMENT) {
                continue;
            }
            link.setStatus(status);
            assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).as(status.name()).isFalse();
            assertThat(link.getStatus()).isEqualTo(status);
        }

        verify(links, never()).save(any());
        verify(taskReceipts, never()).release(any(PaymentLink.class), anyString());
        verify(contractorRouting, never()).releaseClosedPaymentLink(any());
        assertThat(OrderPaymentLinkWorkflow.CARD_INSTRUCTION_METHODS)
                .containsExactlyInAnyOrder(PaymentMethod.MANUAL_MOBILE_BANK, PaymentMethod.MANUAL_EXTERNAL_LINK);
    }

    @Test
    void everyFenceOfAPastDueLinkAlsoHoldsForABannedOrder() {
        awaitedCardInstructionOfABannedOrder();
        java.util.List<Runnable> fences = List.of(
                () -> link.setManualReportedAt(NOW.minusDays(2)),
                () -> link.setManualActualRecipientFrozenAt(NOW.minusDays(2)),
                () -> link.setPaperInvoiceIssuedAt(NOW.minusDays(2)),
                () -> link.setBadReviewBankCheckAt(NOW.minusDays(2)),
                () -> link.setBankCancelNonce("cancel-in-flight"),
                () -> link.setBankCancelOriginStatus(PaymentLinkStatus.WAITING_MANUAL_PAYMENT),
                () -> when(reviewGuard.hasPendingReview(26710L)).thenReturn(true),
                () -> when(lifecycle.canRetireStaleLink(link)).thenReturn(false));
        java.util.List<Runnable> lifts = List.of(
                () -> link.setManualReportedAt(null),
                () -> link.setManualActualRecipientFrozenAt(null),
                () -> link.setPaperInvoiceIssuedAt(null),
                () -> link.setBadReviewBankCheckAt(null),
                () -> link.setBankCancelNonce(null),
                () -> link.setBankCancelOriginStatus(null),
                () -> when(reviewGuard.hasPendingReview(26710L)).thenReturn(false),
                () -> when(lifecycle.canRetireStaleLink(link)).thenReturn(true));

        for (int index = 0; index < fences.size(); index++) {
            fences.get(index).run();
            assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).as("fence " + index).isFalse();
            lifts.get(index).run();
        }

        assertThat(link.getStatus()).isEqualTo(PaymentLinkStatus.WAITING_MANUAL_PAYMENT);
        verify(links, never()).save(any());
        // With every fence lifted the instruction is closed: the loop above did not pass for an unrelated reason.
        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).isTrue();
    }

    @Test
    void aLinkWithoutAnOrderOrAMissingArgumentIsNotClosedForABan() {
        awaitedCardInstructionOfABannedOrder();
        assertThat(workflow.expireCardInstructionOfBannedOrder(null, NOW)).isFalse();
        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, null)).isFalse();
        when(links.findOrderIdById(9001L)).thenReturn(Optional.empty());
        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).isFalse();
        when(links.findOrderIdById(9001L)).thenReturn(Optional.of(26710L));
        when(orders.findByIdForCounterUpdate(26710L)).thenReturn(Optional.empty());
        assertThat(workflow.expireCardInstructionOfBannedOrder(9001L, NOW)).isFalse();

        verify(links, never()).countLinkOfOrderInStatusSince(anyLong(), anyString(), any());
        verify(links, never()).save(any());
    }

    @Test
    void theBannedOrderPassAsksOnlyForCardInstructionsBannedADayAgoAndKeepsItsOwnCursor() {
        PaymentLinkRepository repository = mock(PaymentLinkRepository.class);
        OrderPaymentLinkWorkflow expiry = mock(OrderPaymentLinkWorkflow.class);
        when(repository.findAwaitedCardInstructionIdsOfBannedOrders(eq(0L),
                eq(OrderPaymentLinkWorkflow.CARD_INSTRUCTION_METHODS), eq("Бан"), eq(NOW.minusHours(24)), any(Pageable.class)))
                .thenReturn(List.of(7L, 8L));
        when(expiry.expireCardInstructionOfBannedOrder(7L, NOW)).thenThrow(new IllegalStateException("locked"));
        when(expiry.expireCardInstructionOfBannedOrder(8L, NOW)).thenReturn(true);
        PaymentLinkExpirySweep sweep = new PaymentLinkExpirySweep(repository, expiry);

        assertThat(sweep.runBannedOrders(NOW)).isEqualTo(1);
        // A short batch means the end was reached: the next pass starts from the beginning again.
        assertThat(sweep.runBannedOrders(NOW)).isEqualTo(1);

        verify(repository, never()).findAwaitedCardInstructionIdsOfBannedOrders(eq(8L), any(), anyString(), any(), any(Pageable.class));
        // The past-due pass is separate: it was neither asked nor moved.
        verify(repository, never()).findPastDueUnstartedLinkIds(anyLong(), any(), any(), any(Pageable.class));
        verify(expiry, never()).expirePastDueLink(anyLong(), any());
    }

    @Test
    void aFailedPastDuePassDoesNotSkipTheBannedOrderPass() {
        PaymentLinkRepository repository = mock(PaymentLinkRepository.class);
        OrderPaymentLinkWorkflow expiry = mock(OrderPaymentLinkWorkflow.class);
        when(repository.findPastDueUnstartedLinkIds(anyLong(), any(), any(), any(Pageable.class)))
                .thenThrow(new IllegalStateException("database is away"));
        when(repository.findAwaitedCardInstructionIdsOfBannedOrders(anyLong(), any(), anyString(), any(), any(Pageable.class)))
                .thenReturn(List.of(7L));
        when(expiry.expireCardInstructionOfBannedOrder(eq(7L), any())).thenReturn(true);

        new PaymentLinkExpirySweep(repository, expiry).expirePastDueLinks();

        verify(expiry).expireCardInstructionOfBannedOrder(eq(7L), any());
    }
}
