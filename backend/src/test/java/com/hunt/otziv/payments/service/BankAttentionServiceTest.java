package com.hunt.otziv.payments.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.p_products.api.PaymentAttentionOrderReader;
import com.hunt.otziv.payments.dto.AdminPaymentLinkResponse;
import com.hunt.otziv.payments.dto.BankAttentionItemResponse;
import com.hunt.otziv.payments.dto.PaymentReceiptView;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApproval;
import com.hunt.otziv.payments.model.OwnerManualCardPaymentApprovalStatus;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.SpecialistManualPaymentReview;
import com.hunt.otziv.payments.model.SpecialistManualPaymentReviewStatus;
import com.hunt.otziv.payments.repository.OwnerManualCardPaymentApprovalRepository;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import com.hunt.otziv.payments.repository.SpecialistManualPaymentReviewRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BankAttentionServiceTest {

    private final OwnerManualCardPaymentApprovalRepository approvals = mock(OwnerManualCardPaymentApprovalRepository.class);
    private final SpecialistManualPaymentReviewRepository reviews = mock(SpecialistManualPaymentReviewRepository.class);
    private final PaymentLinkRepository links = mock(PaymentLinkRepository.class);
    private final PaymentAttentionOrderReader orders = mock(PaymentAttentionOrderReader.class);
    private final PaymentLinkPresenter presenter = mock(PaymentLinkPresenter.class);
    private final PaymentReceiptPresenter receiptPresenter = mock(PaymentReceiptPresenter.class);
    private final BankAttentionService service =
            new BankAttentionService(approvals, reviews, links, orders, presenter, receiptPresenter);

    @Test
    void everyWaitingMatterIsListedOnceOldestFirstWithItsOrder() {
        LocalDateTime now = LocalDateTime.now();
        OwnerManualCardPaymentApproval approval = new OwnerManualCardPaymentApproval();
        approval.setId(45L);
        approval.setOrderId(26710L);
        approval.setPaymentLinkId(8800L);
        approval.setAmountKopecks(180_000L);
        approval.setStatus(OwnerManualCardPaymentApprovalStatus.PENDING);
        approval.setRequestedAt(now.minusDays(8));
        SpecialistManualPaymentReview review = new SpecialistManualPaymentReview();
        review.setId(119L);
        review.setOrderId(27145L);
        review.setPaymentLinkId(8644L);
        review.setAmountKopecks(120_000L);
        review.setStatus(SpecialistManualPaymentReviewStatus.NEEDS_ATTENTION);
        review.setRequestedAt(now.minusDays(21));
        review.setLastError("Активный или неоднозначный платеж Точки нельзя автоматически закрыть");
        PaymentLink reported = new PaymentLink();
        reported.setId(8700L);
        reported.setStatus(PaymentLinkStatus.MANUAL_REPORTED);
        reported.setAmountKopecks(50_000L);
        reported.setManualReportedAt(now.minusDays(2));
        when(approvals.findByStatusOrderByRequestedAtAscIdAsc(any(), any())).thenReturn(List.of(approval));
        stoppedReviews(review);
        when(links.findAttentionLinks(anyCollection(), any())).thenReturn(List.of());
        when(links.findClientReportedBefore(any(), any())).thenReturn(List.of(reported));
        when(orders.labels(any())).thenReturn(java.util.Map.of(26710L, label(26710L, "Напоминание", "Компания")));

        var response = service.attention();

        assertThat(response.truncated()).isFalse();
        assertThat(response.items()).extracting(BankAttentionItemResponse::kind)
                .containsExactly("SPECIALIST_REVIEW", "OWNER_APPROVAL", "CLIENT_REPORTED");
        BankAttentionItemResponse ownerRequest = response.items().get(1);
        assertThat(ownerRequest.approvalId()).isEqualTo(45L);
        assertThat(ownerRequest.companyTitle()).isEqualTo("Компания");
        assertThat(ownerRequest.orderStatus()).isEqualTo("Напоминание");
        assertThat(ownerRequest.amountKopecks()).isEqualTo(180_000L);
        assertThat(response.items().getFirst().detail()).startsWith("Активный или неоднозначный платеж Точки");
    }

    @Test
    void aRequestOfAnAlreadyPaidOrderSaysItWillCloseByItself() {
        OwnerManualCardPaymentApproval approval = new OwnerManualCardPaymentApproval();
        approval.setId(10L);
        approval.setOrderId(25326L);
        approval.setPaymentLinkId(7000L);
        approval.setAmountKopecks(100_000L);
        approval.setRequestedAt(LocalDateTime.now().minusDays(70));
        when(approvals.findByStatusOrderByRequestedAtAscIdAsc(any(), any())).thenReturn(List.of(approval));
        when(orders.labels(any())).thenReturn(java.util.Map.of(25326L, label(25326L, "Оплачено", "Кафе")));

        var item = service.attention().items().getFirst();

        assertThat(item.detail()).contains("закроется автоматически");
    }

    @Test
    void everyEntryCarriesTheLiveJournalRowOfItsPayment() {
        LocalDateTime now = LocalDateTime.now();
        OwnerManualCardPaymentApproval approval = approval(45L, 26710L, 8800L, now.minusDays(14));
        SpecialistManualPaymentReview review = review(119L, 27145L, 8644L, now.minusDays(3));
        PaymentLink approvalLink = link(8800L, PaymentLinkStatus.CREATED);
        PaymentLink reviewLink = link(8644L, PaymentLinkStatus.CONFIRMED);
        PaymentLink mismatch = link(8650L, PaymentLinkStatus.AMOUNT_MISMATCH);
        mismatch.setUpdatedAt(now.minusDays(2));
        PaymentLink reported = link(8700L, PaymentLinkStatus.MANUAL_REPORTED);
        reported.setManualReportedAt(now.minusDays(1).minusHours(2));
        when(approvals.findByStatusOrderByRequestedAtAscIdAsc(any(), any())).thenReturn(List.of(approval));
        stoppedReviews(review);
        when(links.findAttentionLinks(anyCollection(), any())).thenReturn(List.of(mismatch));
        when(links.findClientReportedBefore(any(), any())).thenReturn(List.of(reported));
        when(links.findAttentionLinksByIdIn(anyCollection())).thenReturn(List.of(approvalLink, reviewLink));
        AdminPaymentLinkResponse approvalRow = row(approvalLink);
        AdminPaymentLinkResponse reviewRow = row(reviewLink);
        AdminPaymentLinkResponse mismatchRow = row(mismatch);
        AdminPaymentLinkResponse reportedRow = row(reported);

        var items = service.attention().items();

        assertThat(items).extracting(BankAttentionItemResponse::kind)
                .containsExactly("OWNER_APPROVAL", "SPECIALIST_REVIEW", "LINK_RECONCILIATION", "CLIENT_REPORTED");
        assertThat(items).extracting(BankAttentionItemResponse::link)
                .containsExactly(approvalRow, reviewRow, mismatchRow, reportedRow);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(links).findAttentionLinksByIdIn(ids.capture());
        assertThat(ids.getValue()).containsExactlyInAnyOrder(8800L, 8644L);
    }

    @Test
    void aRowCarriesWhatIsKnownAboutItsReceiptAndTheChatIsReadOnceForTheWholeList() {
        LocalDateTime now = LocalDateTime.now();
        SpecialistManualPaymentReview review = review(119L, 27145L, 8644L, now.minusDays(3));
        PaymentLink reviewLink = link(8644L, PaymentLinkStatus.CONFIRMED);
        PaymentLink reported = link(8700L, PaymentLinkStatus.MANUAL_REPORTED);
        reported.setManualReportedAt(now.minusDays(1).minusHours(2));
        stoppedReviews(review);
        when(links.findClientReportedBefore(any(), any())).thenReturn(List.of(reported));
        when(links.findAttentionLinksByIdIn(anyCollection())).thenReturn(List.of(reviewLink));
        AdminPaymentLinkResponse reviewRow = row(reviewLink);
        AdminPaymentLinkResponse reportedRow = row(reported);
        PaymentReceiptView file = PaymentReceiptView.clientFile(now.minusHours(5), "WHATSAPP");
        AdminPaymentLinkResponse reportedRowWithReceipt = mock(AdminPaymentLinkResponse.class);
        when(reportedRow.withReceipt(file)).thenReturn(reportedRowWithReceipt);
        when(receiptPresenter.receipts(anyCollection())).thenReturn(java.util.Map.of(8700L, file));

        var items = service.attention().items();

        assertThat(items).extracting(BankAttentionItemResponse::link)
                .containsExactly(reviewRow, reportedRowWithReceipt);
        verify(reviewRow, never()).withReceipt(any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<PaymentLink>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(receiptPresenter).receipts(asked.capture());
        assertThat(asked.getValue()).containsExactlyInAnyOrder(reviewLink, reported);
    }

    @Test
    void unreadableReceiptFactsDoNotHideTheListOrItsRows() {
        PaymentLink reported = link(8700L, PaymentLinkStatus.MANUAL_REPORTED);
        reported.setManualReportedAt(LocalDateTime.now().minusDays(2));
        when(links.findClientReportedBefore(any(), any())).thenReturn(List.of(reported));
        AdminPaymentLinkResponse reportedRow = row(reported);
        when(receiptPresenter.receipts(anyCollection())).thenThrow(new IllegalStateException("chat is unavailable"));

        var items = service.attention().items();

        assertThat(items).singleElement().satisfies(item -> assertThat(item.link()).isSameAs(reportedRow));

        org.mockito.Mockito.doReturn(null).when(receiptPresenter).receipts(anyCollection());
        assertThat(service.attention().items()).singleElement()
                .satisfies(item -> assertThat(item.link()).isSameAs(reportedRow));
    }

    @Test
    void anEntryWhosePaymentRowLeftTheLiveTableStaysInTheListWithoutIt() {
        OwnerManualCardPaymentApproval approval = approval(45L, 26710L, 8800L, LocalDateTime.now().minusDays(14));
        when(approvals.findByStatusOrderByRequestedAtAscIdAsc(any(), any())).thenReturn(List.of(approval));
        when(links.findAttentionLinksByIdIn(anyCollection())).thenReturn(List.of());

        var items = service.attention().items();

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.paymentLinkId()).isEqualTo(8800L);
            assertThat(item.link()).isNull();
        });
        verify(presenter, never()).toAdminResponse(any());
    }

    @Test
    void aRowThatCannotBePresentedDoesNotHideTheOtherEntries() {
        LocalDateTime now = LocalDateTime.now();
        PaymentLink broken = link(8650L, PaymentLinkStatus.NEEDS_RECONCILIATION);
        broken.setUpdatedAt(now.minusDays(3));
        PaymentLink reported = link(8700L, PaymentLinkStatus.MANUAL_REPORTED);
        reported.setManualReportedAt(now.minusDays(2));
        when(links.findAttentionLinks(anyCollection(), any())).thenReturn(List.of(broken));
        when(links.findClientReportedBefore(any(), any())).thenReturn(List.of(reported));
        when(presenter.toAdminResponse(broken)).thenThrow(new IllegalStateException("unreadable route"));
        AdminPaymentLinkResponse reportedRow = row(reported);

        var items = service.attention().items();

        assertThat(items).extracting(BankAttentionItemResponse::paymentLinkId).containsExactly(8650L, 8700L);
        assertThat(items.get(0).link()).isNull();
        assertThat(items.get(1).link()).isSameAs(reportedRow);
    }

    @Test
    void entriesWithoutAPaymentRowDoNotQueryTheJournal() {
        OwnerManualCardPaymentApproval approval = approval(45L, 26710L, null, LocalDateTime.now().minusDays(1));
        when(approvals.findByStatusOrderByRequestedAtAscIdAsc(any(), any())).thenReturn(List.of(approval));

        var items = service.attention().items();

        assertThat(items).singleElement().satisfies(item -> assertThat(item.link()).isNull());
        verify(links, never()).findAttentionLinksByIdIn(anyCollection());
    }

    @Test
    void markedPaymentsInsideTheirObjectionWindowAreReturnedApartNearestDeadlineFirst() {
        LocalDateTime now = LocalDateTime.now();
        SpecialistManualPaymentReview later = review(301L, 27987L, 9381L, now.minusHours(2));
        later.setStatus(SpecialistManualPaymentReviewStatus.WAITING);
        later.setCreditedAt(now.minusHours(2));
        later.setDeadlineAt(now.plusHours(22));
        SpecialistManualPaymentReview sooner = review(300L, 21129L, 9386L, now.minusHours(20));
        sooner.setStatus(SpecialistManualPaymentReviewStatus.WAITING);
        sooner.setCreditedAt(now.minusHours(20));
        sooner.setDeadlineAt(now.plusHours(4));
        SpecialistManualPaymentReview undelivered = review(302L, 27474L, 9390L, now.minusMinutes(3));
        undelivered.setStatus(SpecialistManualPaymentReviewStatus.PENDING_DELIVERY);
        undelivered.setDeadlineAt(now.plusHours(24));
        undelivered.setLastError("Telegram недоступен");
        SpecialistManualPaymentReview disputed = review(119L, 27145L, 8644L, now.minusDays(3));
        stoppedReviews(disputed);
        waitingReviews(later, sooner, undelivered);
        PaymentLink soonerLink = link(9386L, PaymentLinkStatus.CONFIRMED);
        when(links.findAttentionLinksByIdIn(anyCollection())).thenReturn(List.of(soonerLink));
        AdminPaymentLinkResponse soonerRow = row(soonerLink);
        when(orders.labels(any())).thenReturn(java.util.Map.of(21129L, label(21129L, "Оплачено", "Мир тентов")));

        var response = service.attention();

        assertThat(response.items()).extracting(BankAttentionItemResponse::reviewId).containsExactly(119L);
        assertThat(response.autoConfirming()).extracting(BankAttentionItemResponse::reviewId)
                .containsExactly(300L, 301L, 302L);
        assertThat(response.autoConfirming()).extracting(BankAttentionItemResponse::kind)
                .containsOnly("AUTO_CONFIRMING");
        BankAttentionItemResponse first = response.autoConfirming().getFirst();
        assertThat(first.companyTitle()).isEqualTo("Мир тентов");
        assertThat(first.deadlineAt()).isEqualTo(sooner.getDeadlineAt());
        assertThat(first.link()).isSameAs(soonerRow);
        assertThat(first.title()).isEqualTo("Оплата отмечена");
        assertThat(first.detail()).isEmpty();
        BankAttentionItemResponse last = response.autoConfirming().getLast();
        assertThat(last.title()).isEqualTo("Отметка оплаты ещё не завершена");
        assertThat(last.detail()).isEqualTo("Telegram недоступен");
    }

    @Test
    void aSelfConfirmingPaymentIsNeverCountedAsADecisionToMake() {
        SpecialistManualPaymentReview waiting = review(300L, 21129L, 9386L, LocalDateTime.now().minusHours(20));
        waiting.setStatus(SpecialistManualPaymentReviewStatus.WAITING);
        waiting.setCreditedAt(LocalDateTime.now().minusHours(20));
        waitingReviews(waiting);

        var response = service.attention();

        assertThat(response.items()).isEmpty();
        assertThat(response.autoConfirming()).hasSize(1);
    }

    @Test
    void theTwoReviewQueriesTogetherCoverEveryOpenStatusExactlyOnce() {
        service.attention();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<SpecialistManualPaymentReviewStatus>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(reviews, org.mockito.Mockito.times(2))
                .findByStatusInAndResolvedAtIsNullOrderByRequestedAtAscIdAsc(asked.capture(), any());
        List<SpecialistManualPaymentReviewStatus> all = asked.getAllValues().stream().flatMap(Collection::stream).toList();
        // CONFIRMED and SUPERSEDED are closed states; every other status must be in exactly one of the lists.
        assertThat(all).containsExactlyInAnyOrder(java.util.Arrays.stream(SpecialistManualPaymentReviewStatus.values())
                .filter(status -> status != SpecialistManualPaymentReviewStatus.CONFIRMED
                        && status != SpecialistManualPaymentReviewStatus.SUPERSEDED)
                .toArray(SpecialistManualPaymentReviewStatus[]::new));
    }

    private void stoppedReviews(SpecialistManualPaymentReview... found) {
        when(reviews.findByStatusInAndResolvedAtIsNullOrderByRequestedAtAscIdAsc(
                argThat(statuses -> statuses != null && statuses.contains(SpecialistManualPaymentReviewStatus.DISPUTED)), any()))
                .thenReturn(List.of(found));
    }

    private void waitingReviews(SpecialistManualPaymentReview... found) {
        when(reviews.findByStatusInAndResolvedAtIsNullOrderByRequestedAtAscIdAsc(
                argThat(statuses -> statuses != null && statuses.contains(SpecialistManualPaymentReviewStatus.WAITING)), any()))
                .thenReturn(List.of(found));
    }

    private AdminPaymentLinkResponse row(PaymentLink link) {
        AdminPaymentLinkResponse row = mock(AdminPaymentLinkResponse.class);
        when(presenter.toAdminResponse(link)).thenReturn(row);
        return row;
    }

    private static OwnerManualCardPaymentApproval approval(Long id, Long orderId, Long paymentLinkId, LocalDateTime requestedAt) {
        OwnerManualCardPaymentApproval approval = new OwnerManualCardPaymentApproval();
        approval.setId(id);
        approval.setOrderId(orderId);
        approval.setPaymentLinkId(paymentLinkId);
        approval.setAmountKopecks(180_000L);
        approval.setStatus(OwnerManualCardPaymentApprovalStatus.PENDING);
        approval.setRequestedAt(requestedAt);
        return approval;
    }

    private static SpecialistManualPaymentReview review(Long id, Long orderId, Long paymentLinkId, LocalDateTime requestedAt) {
        SpecialistManualPaymentReview review = new SpecialistManualPaymentReview();
        review.setId(id);
        review.setOrderId(orderId);
        review.setPaymentLinkId(paymentLinkId);
        review.setAmountKopecks(120_000L);
        review.setStatus(SpecialistManualPaymentReviewStatus.DISPUTED);
        review.setRequestedAt(requestedAt);
        return review;
    }

    private static PaymentLink link(Long id, PaymentLinkStatus status) {
        PaymentLink link = new PaymentLink();
        link.setId(id);
        link.setStatus(status);
        link.setAmountKopecks(50_000L);
        return link;
    }

    private static PaymentAttentionOrderReader.OrderLabel label(long id, String status, String company) {
        return new PaymentAttentionOrderReader.OrderLabel(id, company, status);
    }
}
