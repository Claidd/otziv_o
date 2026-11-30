package com.hunt.otziv.payments.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory;
import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Check;
import com.hunt.otziv.client_chat_control.api.ClientChatFileHistory.Period;
import com.hunt.otziv.payments.dto.PaymentReceiptView;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PaymentReceiptPresenterTest {

    private final ClientChatFileHistory clientFiles = mock(ClientChatFileHistory.class);
    private final PaymentLinkPresenter rows = mock(PaymentLinkPresenter.class);
    private final PaymentReceiptPresenter presenter = new PaymentReceiptPresenter(clientFiles, rows);

    @Test
    void aPaidBankPaymentNamesTheEmailTheBankSendsTheReceiptTo() {
        PaymentLink sbp = bank(1L, PaymentMethod.SBP_QR, PaymentLinkStatus.CONFIRMED, " client@example.ru ");
        PaymentLink card = bank(2L, PaymentMethod.BANK_FORM, PaymentLinkStatus.CONFIRMED, "pay@example.ru");

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(List.of(sbp, card));

        assertThat(receipts.get(1L)).isEqualTo(PaymentReceiptView.bankEmail("client@example.ru"));
        assertThat(receipts.get(2L)).isEqualTo(PaymentReceiptView.bankEmail("pay@example.ru"));
        assertThat(PaymentReceiptPresenter.bankReceipt(sbp)).isEqualTo(PaymentReceiptView.bankEmail("client@example.ru"));
        verifyNoInteractions(clientFiles);
    }

    @Test
    void aBankPaymentThatIsNotPaidOrHasNoEmailSaysNothing() {
        List<PaymentLink> links = new ArrayList<>();
        long id = 1;
        for (PaymentLinkStatus status : EnumSet.complementOf(EnumSet.of(PaymentLinkStatus.CONFIRMED))) {
            links.add(bank(id++, PaymentMethod.SBP_QR, status, "client@example.ru"));
        }
        links.add(bank(id++, PaymentMethod.BANK_FORM, PaymentLinkStatus.CONFIRMED, "  "));
        links.add(bank(id, PaymentMethod.BANK_FORM, PaymentLinkStatus.CONFIRMED, null));

        assertThat(presenter.receipts(links)).isEmpty();
        assertThat(PaymentReceiptPresenter.bankReceipt(null)).isNull();
        verifyNoInteractions(clientFiles);
    }

    @Test
    void aPaperInvoiceAndACardTransferNeverGetTheBankReceipt() {
        PaymentLink paper = transfer(1L, PaymentLinkStatus.CONFIRMED, 7L, LocalDateTime.now().minusDays(2));
        paper.setPaymentMethod(PaymentMethod.OWNER_PAPER_INVOICE);
        paper.setPayerEmail("client@example.ru");
        PaymentLink transfer = transfer(2L, PaymentLinkStatus.CONFIRMED, 7L, LocalDateTime.now().minusDays(2));
        transfer.setPayerEmail("client@example.ru");
        when(clientFiles.latestClientFiles(anyList())).thenReturn(List.of(Check.unknown()));

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(List.of(paper, transfer));

        assertThat(receipts).isEmpty();
        assertThat(PaymentReceiptPresenter.bankReceipt(paper)).isNull();
        assertThat(PaymentReceiptPresenter.bankReceipt(transfer)).isNull();
        // The paper invoice is not looked up in the chat either.
        assertThat(askedPeriods()).hasSize(1);
    }

    @Test
    void aConfirmedTransferIsLookedUpFromTheRequisitesUntilShortlyAfterTheMark() {
        LocalDateTime created = LocalDateTime.now().minusDays(3).truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime confirmed = created.plusHours(5);
        PaymentLink transfer = transfer(1L, PaymentLinkStatus.CONFIRMED, 7L, created);
        transfer.setManualConfirmedAt(confirmed);
        transfer.setPaidAt(confirmed.minusMinutes(1));
        LocalDateTime fileAt = created.plusHours(4);
        when(clientFiles.latestClientFiles(anyList())).thenReturn(List.of(Check.file(fileAt, "WHATSAPP")));

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(List.of(transfer));

        assertThat(receipts.get(1L)).isEqualTo(PaymentReceiptView.clientFile(fileAt, "WHATSAPP"));
        assertThat(askedPeriods()).containsExactly(
                new Period(7L, created, confirmed.plus(PaymentReceiptPresenter.AFTER_PAYMENT)));
    }

    @Test
    void anOpenTransferIsLookedUpUntilNowAndMayHaveNoFile() {
        LocalDateTime created = LocalDateTime.now().minusHours(20).truncatedTo(ChronoUnit.SECONDS);
        PaymentLink waiting = transfer(1L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, 7L, created);
        when(clientFiles.latestClientFiles(anyList())).thenReturn(List.of(Check.noFile()));

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(List.of(waiting));

        assertThat(receipts.get(1L)).isEqualTo(PaymentReceiptView.clientNoFile());
        Period period = askedPeriods().get(0);
        assertThat(period.companyId()).isEqualTo(7L);
        assertThat(period.from()).isEqualTo(created);
        assertThat(period.to()).isCloseTo(LocalDateTime.now(), within(1, ChronoUnit.MINUTES));
    }

    @Test
    void aMarkMadeMinutesAgoIsNotLookedUpIntoTheFuture() {
        LocalDateTime created = LocalDateTime.now().minusHours(3).truncatedTo(ChronoUnit.SECONDS);
        PaymentLink transfer = transfer(1L, PaymentLinkStatus.CONFIRMED, 7L, created);
        transfer.setManualConfirmedAt(LocalDateTime.now().minusMinutes(10));
        when(clientFiles.latestClientFiles(anyList())).thenReturn(List.of(Check.noFile()));

        presenter.receipts(List.of(transfer));

        assertThat(askedPeriods().get(0).to()).isBeforeOrEqualTo(LocalDateTime.now());
    }

    @Test
    void onlyAnExpectedOrReceivedTransferIsLookedUp() {
        LocalDateTime created = LocalDateTime.now().minusDays(1);
        EnumSet<PaymentLinkStatus> looked = EnumSet.of(
                PaymentLinkStatus.WAITING_MANUAL_PAYMENT, PaymentLinkStatus.MANUAL_REPORTED,
                PaymentLinkStatus.NEEDS_RECONCILIATION, PaymentLinkStatus.EXPIRED, PaymentLinkStatus.CONFIRMED);
        List<PaymentLink> links = new ArrayList<>();
        long id = 1;
        for (PaymentLinkStatus status : PaymentLinkStatus.values()) {
            links.add(transfer(id++, status, 7L, created));
        }
        when(clientFiles.latestClientFiles(anyList())).thenAnswer(call ->
                ((List<?>) call.getArgument(0)).stream().map(period -> Check.noFile()).toList());

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(links);

        assertThat(askedPeriods()).hasSize(looked.size());
        assertThat(receipts.keySet()).containsExactlyInAnyOrderElementsOf(
                looked.stream().map(status -> (long) status.ordinal() + 1).toList());
    }

    @Test
    void aTransferWithoutCompanyOrIssueTimeOrOlderThanReadableHistoryIsNotLookedUp() {
        PaymentLink noCompany = transfer(2L, PaymentLinkStatus.CONFIRMED, null, LocalDateTime.now().minusDays(1));
        PaymentLink noCreated = transfer(3L, PaymentLinkStatus.CONFIRMED, 7L, null);
        LocalDateTime longAgo = LocalDateTime.now().minus(PaymentReceiptPresenter.READABLE_HISTORY).minusDays(10);
        PaymentLink old = transfer(4L, PaymentLinkStatus.CONFIRMED, 7L, longAgo);
        old.setManualConfirmedAt(longAgo.plusHours(1));
        PaymentLink noId = transfer(null, PaymentLinkStatus.CONFIRMED, 7L, LocalDateTime.now().minusDays(1));

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(Arrays.asList(noCompany, noCreated, old, noId, null));

        assertThat(receipts).isEmpty();
        verifyNoInteractions(clientFiles);
        assertThat(presenter.receipts(null)).isEmpty();
        assertThat(presenter.receipts(List.of())).isEmpty();
    }

    @Test
    void unknownHistoryLeavesTheRowWithoutAReceiptFact() {
        PaymentLink first = transfer(1L, PaymentLinkStatus.CONFIRMED, 7L, LocalDateTime.now().minusDays(2));
        PaymentLink second = transfer(2L, PaymentLinkStatus.WAITING_MANUAL_PAYMENT, 8L, LocalDateTime.now().minusDays(1));
        LocalDateTime fileAt = LocalDateTime.now().minusHours(3);
        when(clientFiles.latestClientFiles(anyList()))
                .thenReturn(List.of(Check.unknown(), Check.file(fileAt, "TELEGRAM")));

        Map<Long, PaymentReceiptView> receipts = presenter.receipts(List.of(first, second));

        assertThat(receipts).containsOnlyKeys(2L);
        assertThat(receipts.get(2L)).isEqualTo(PaymentReceiptView.clientFile(fileAt, "TELEGRAM"));
    }

    @Test
    void aFailedOrIncompleteChatReadKeepsTheBankReceiptsAndNeverFails() {
        PaymentLink bank = bank(1L, PaymentMethod.SBP_QR, PaymentLinkStatus.CONFIRMED, "client@example.ru");
        PaymentLink transfer = transfer(2L, PaymentLinkStatus.CONFIRMED, 7L, LocalDateTime.now().minusDays(1));
        when(clientFiles.latestClientFiles(anyList())).thenThrow(new IllegalStateException("chat table is locked"));

        assertThat(presenter.receipts(List.of(bank, transfer)))
                .containsOnlyKeys(1L)
                .containsEntry(1L, PaymentReceiptView.bankEmail("client@example.ru"));

        ClientChatFileHistory shortAnswer = mock(ClientChatFileHistory.class);
        when(shortAnswer.latestClientFiles(anyList())).thenReturn(List.of());
        assertThat(new PaymentReceiptPresenter(shortAnswer, rows).receipts(List.of(bank, transfer))).containsOnlyKeys(1L);

        ClientChatFileHistory noAnswer = mock(ClientChatFileHistory.class);
        when(noAnswer.latestClientFiles(any())).thenReturn(null);
        assertThat(new PaymentReceiptPresenter(noAnswer, rows).receipts(List.of(bank, transfer))).containsOnlyKeys(1L);
    }

    @SuppressWarnings("unchecked")
    private List<Period> askedPeriods() {
        ArgumentCaptor<List<Period>> asked = ArgumentCaptor.forClass(List.class);
        verify(clientFiles).latestClientFiles(asked.capture());
        return asked.getValue();
    }

    private static PaymentLink bank(Long id, PaymentMethod method, PaymentLinkStatus status, String email) {
        PaymentLink link = new PaymentLink();
        link.setId(id);
        link.setPaymentMethod(method);
        link.setStatus(status);
        link.setPayerEmail(email);
        link.setCreatedAt(LocalDateTime.now().minusDays(1));
        return link;
    }

    /** A card transfer of the given company; a null company is an order or a company that is gone. */
    private PaymentLink transfer(Long id, PaymentLinkStatus status, Long companyId, LocalDateTime createdAt) {
        PaymentLink link = new PaymentLink();
        link.setId(id);
        link.setPaymentMethod(PaymentMethod.MANUAL_MOBILE_BANK);
        link.setStatus(status);
        link.setCreatedAt(createdAt);
        when(rows.companyId(link)).thenReturn(companyId);
        return link;
    }
}
