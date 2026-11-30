import fixtures from '../../../../../../contracts/fixtures/client-api-current.json';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, type ComponentFixture } from '@angular/core/testing';
import {
  PaymentsApi,
  type AdminPaymentLinkResponse,
  type BankAttentionItem,
  type SpecialistPaymentReview
} from '../../../core/payments.api';
import { ToastService } from '../../../shared/toast.service';
import { BankTabsComponent, bankTabFromParam, type BankTab } from './bank-tabs.component';
import { TbankPaymentsComponent } from './tbank-payments.component';

const journalUrl = '/api/admin/payments/tbank-links';
const base = fixtures.responses.AdminPaymentLinkResponseOutput as unknown as AdminPaymentLinkResponse;
const contractorLink = {
  ...base, id: 8327, orderId: 27474, companyTitle: 'ГОСТ Ремонт 54', status: 'MANUAL_REPORTED', archived: false,
  paymentMethod: 'MANUAL_MOBILE_BANK', manualSource: 'CONTRACTOR_PAYMENT_PROFILE', manualRecipientName: 'Анжелика Б.'
} as AdminPaymentLinkResponse;
const profileLink = {
  ...base, id: 8400, orderId: 21129, companyTitle: 'Мир тентов', status: 'MANUAL_REPORTED', archived: false,
  paymentMethod: 'MANUAL_MOBILE_BANK', manualSource: 'PAYMENT_PROFILE', manualRecipientName: 'Вика Ц.'
} as AdminPaymentLinkResponse;
const ownerLink = {
  ...base, id: 8800, orderId: 26710, companyTitle: 'Золотые квадраты', status: 'CREATED', archived: false,
  paymentMethod: 'TBANK_CARD', initiatedAt: null, tbankPaymentId: null, paymentUrl: null, paidAt: null, manualConfirmedAt: null
} as unknown as AdminPaymentLinkResponse;

const item = (patch: Partial<BankAttentionItem>): BankAttentionItem => ({
  kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате', detail: '', orderId: 27474, companyTitle: 'ГОСТ Ремонт 54',
  orderStatus: null, paymentLinkId: 8327, approvalId: null, reviewId: null, amountKopecks: 120_000,
  since: '2026-11-29T22:05:00', link: contractorLink, ...patch
});

const review = (id: number, paymentLinkId: number): SpecialistPaymentReview => ({
  id, orderId: 21129, paymentLinkId, amountKopecks: 200_000, recipientUserId: 22, status: 'WAITING',
  requestedAt: '2026-11-29T18:02:00', notifiedAt: null, deadlineAt: '2026-11-30T18:02:00', lastError: null,
  retryNotificationAllowed: false
});

describe('«Банк» sections and the buttons of «Решить» cards', () => {
  let fixture: ComponentFixture<TbankPaymentsComponent>;
  let component: TbankPaymentsComponent;
  let http: HttpTestingController;
  const toast = { error: vi.fn(), success: vi.fn(), warning: vi.fn() };

  function flushReads(): void {
    for (const request of http.match(candidate => candidate.method === 'GET')) {
      if (request.cancelled) continue;
      const url = request.request.url;
      request.flush(url === journalUrl ? {
        ...fixtures.responses.AdminPaymentLinksPageResponseOutput, items: [], page: 0, size: 25, totalElements: 0, totalPages: 0,
        summary: { ...fixtures.responses.AdminPaymentLinkSummaryResponseOutput, totalElements: 0 }
      }
        : url.endsWith('bank-profiles') ? { profiles: [], managers: [] }
        : url.endsWith('manual-tasks') ? []
        : url.includes('monthly-summary') ? { items: [] }
        : {});
    }
  }

  /** Answers the one journal read that waits with this status; the figures of the answer are given. */
  function answerJournal(status: string, summary: Record<string, number> = {}) {
    const request = http.expectOne(candidate =>
      candidate.url === journalUrl && candidate.params.get('status') === status);
    request.flush({
      ...fixtures.responses.AdminPaymentLinksPageResponseOutput, items: [], page: 0, size: 25, totalElements: 0,
      totalPages: 0, summary: { ...fixtures.responses.AdminPaymentLinkSummaryResponseOutput, ...summary }
    });
    return request.request;
  }

  beforeEach(() => {
    vi.useFakeTimers();
    Object.values(toast).forEach(mock => mock.mockClear());
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: ToastService, useValue: toast }]
    });
    TestBed.overrideComponent(TbankPaymentsComponent, { set: { template: '', imports: [] } });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(TbankPaymentsComponent);
    component = fixture.componentInstance;
    flushReads();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    fixture.destroy();
    flushReads();
    http.verify({ ignoreCancelled: true });
    vi.useRealTimers();
  });

  it('opens on «Решить» and shows the count of decisions on its tab only', () => {
    expect(component.tab()).toBe('inbox');
    expect(component.tabs().map(tab => tab.label)).toEqual(['Решить', 'Платежи', 'Итоги', 'Настройки']);
    expect(component.tabs()[0].count).toBe(0);

    component.onAttentionLoaded({
      items: [item({}), item({ paymentLinkId: 8400, link: profileLink })], truncated: false, checkedAt: '2026-11-30T10:00:00',
      autoConfirming: [item({ kind: 'AUTO_CONFIRMING', reviewId: 300 })]
    });

    expect(component.tabs()[0].count).toBe(2);
    expect(component.tabs().slice(1).every(tab => tab.count == null)).toBe(true);
  });

  it('reads a section from the address and falls back to «Решить» for anything unknown', () => {
    expect(bankTabFromParam('payments')).toBe('payments');
    expect(bankTabFromParam('totals')).toBe('totals');
    expect(bankTabFromParam('settings')).toBe('settings');
    expect(bankTabFromParam('inbox')).toBe('inbox');
    expect(bankTabFromParam('journal')).toBe('inbox');
    expect(bankTabFromParam('')).toBe('inbox');
    expect(bankTabFromParam(null)).toBe('inbox');
    expect(bankTabFromParam(undefined)).toBe('inbox');
  });

  it('hides no open check: none listed twice while «Решить» loads, all listed when it failed', () => {
    expect(component.coveredReviews()).toBe('all');

    component.onAttentionLoaded(null);
    expect(component.coveredReviews()).toBeNull();

    component.onAttentionLoaded({
      items: [item({ kind: 'SPECIALIST_REVIEW', reviewId: 119 }), item({})], truncated: false, checkedAt: '2026-11-30T10:00:00',
      autoConfirming: [item({ kind: 'AUTO_CONFIRMING', reviewId: 300 }), item({ kind: 'AUTO_CONFIRMING', reviewId: 301 })]
    });
    expect([...(component.coveredReviews() as ReadonlySet<number>)].sort()).toEqual([119, 300, 301]);

    component.onAttentionLoaded({ items: [], truncated: false, checkedAt: '2026-11-30T10:05:00' });
    expect([...(component.coveredReviews() as ReadonlySet<number>)]).toEqual([]);
  });

  it('«В журнале» switches to «Платежи» with the order found among live payments', () => {
    component.setStatusFilter('paid');
    component.setPaymentSource('ARCHIVE');

    component.onAttentionAction({ item: item({ orderId: 27474 }), key: 'journal', trigger: null });

    expect(component.tab()).toBe('payments');
    expect(component.search()).toBe('27474');
    expect(component.statusFilter()).toBe('all');
    expect(component.paymentSource()).toBe('LIVE');
  });

  it('«Показать в журнале» of manual payments opens «Платежи» filtered to manual ones', () => {
    component.showManualInJournal();

    expect(component.tab()).toBe('payments');
    expect(component.statusFilter()).toBe('manual');
    expect(component.paymentSource()).toBe('LIVE');
  });

  it('opens the same reconciliation window as the journal row, with the row the card carries', () => {
    component.onAttentionAction({ item: item({}), key: 'contractorAudit', trigger: null });

    expect(component.contractorAuditLink()?.id).toBe(8327);
    expect(component.contractorAuditAmount()).toBe('');
    expect(component.contractorAuditStatementChecked()).toBe(false);
  });

  it('refuses a card button the journal guard refuses for that row', () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);

    component.onAttentionAction({ item: item({ link: profileLink }), key: 'contractorAudit', trigger: null });
    expect(component.contractorAuditLink()).toBeNull();

    component.onAttentionAction({ item: item({ link: contractorLink }), key: 'confirmManual', trigger: null });
    component.onAttentionAction({ item: item({ link: contractorLink }), key: 'ownerApproval', trigger: null });
    component.onAttentionAction({ item: item({ link: null }), key: 'closeUnpaid', trigger: null });
    component.onAttentionAction({ item: item({ link: null }), key: 'confirmManual', trigger: null });

    expect(confirm).not.toHaveBeenCalled();
    expect(component.ownerApprovalLink()).toBeNull();
    http.expectNone(request => request.method !== 'GET');
    http.expectNone(request => request.url.includes('owner-approval'));
  });

  it('keeps a payment under an open check away from the direct confirm and close buttons', () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    component.specialistOpenReviews.set([review(300, profileLink.id)]);

    expect(component.attentionGuards.canConfirmManual(profileLink)).toBe(false);
    expect(component.attentionGuards.canCloseManualAsUnpaid(profileLink)).toBe(false);
    expect(component.attentionGuards.review(300)?.paymentLinkId).toBe(profileLink.id);
    expect(component.attentionGuards.review(999)).toBeUndefined();
    component.onAttentionAction({ item: item({ link: profileLink }), key: 'confirmManual', trigger: null });
    component.onAttentionAction({ item: item({ link: profileLink }), key: 'closeUnpaid', trigger: null });

    expect(confirm).not.toHaveBeenCalled();
    http.expectNone(request => request.method !== 'GET');
  });

  it('asks before confirming a manual payment from a card and sends nothing on «Отмена»', () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    expect(component.attentionGuards.canConfirmManual(profileLink)).toBe(true);

    component.onAttentionAction({ item: item({ link: profileLink }), key: 'confirmManual', trigger: null });

    expect(confirm).toHaveBeenCalledTimes(1);
    http.expectNone(request => request.method !== 'GET');
  });

  // An action answers with the row alone; where the journal is not read again the row must keep its receipt fact.
  const replaceRow = (row: AdminPaymentLinkResponse) =>
    (component as unknown as { replaceLink(updated: AdminPaymentLinkResponse): void }).replaceLink(row);

  it('keeps what the journal knew about the receipt when an action answers without it', () => {
    const file = { kind: 'CLIENT_FILE', fileAt: '2026-11-29T21:40:00', platform: 'WHATSAPP' };
    component.links.set([{ ...profileLink, receipt: file }, { ...contractorLink, receipt: { kind: 'CLIENT_NO_FILE' } }]);
    expect(component.receiptLine(component.links()[0])?.text).toBe('Клиент прислал файл в чат: 29.11 21:40 · WhatsApp');

    replaceRow({ ...profileLink, status: 'CONFIRMED', receipt: null });

    expect(component.links()[0].status).toBe('CONFIRMED');
    expect(component.links()[0].receipt).toEqual(file);
    expect(component.links()[1].receipt).toEqual({ kind: 'CLIENT_NO_FILE' });
  });

  it('takes the receipt fact of a fresh answer over the remembered one and shows none for an unknown row', () => {
    const fresh = { kind: 'CLIENT_FILE', fileAt: '2026-11-30T09:15:00', platform: 'TELEGRAM' };
    component.links.set([{ ...profileLink, receipt: { kind: 'CLIENT_NO_FILE' } }]);

    replaceRow({ ...profileLink, status: 'CONFIRMED', receipt: fresh });

    expect(component.links()[0].receipt).toEqual(fresh);
    expect(component.receiptLine({ ...profileLink, receipt: null })).toBeNull();
    expect(component.receiptLine({ ...profileLink, receipt: undefined })).toBeNull();
    expect(component.receiptLine({ ...profileLink, receipt: { kind: 'SOMETHING_NEW' } })).toBeNull();
  });

  it('opens the card of a payment by its row, closes it by the same row, and switches by another', () => {
    component.links.set([profileLink, contractorLink]);
    expect(component.selectedPayment()).toBeNull();

    component.openPayment(profileLink);
    expect(component.selectedPayment()?.id).toBe(8400);
    component.openPayment(contractorLink);
    expect(component.selectedPayment()?.id).toBe(8327);
    component.openPayment(contractorLink);
    expect(component.selectedPayment()).toBeNull();

    // Closing a card that is not open does nothing.
    expect(() => component.closePayment()).not.toThrow();
  });

  it('keeps the open card through an action and a reload, and closes it when the payment leaves the page', () => {
    const file = { kind: 'CLIENT_FILE', fileAt: '2026-11-29T21:40:00', platform: 'WHATSAPP' };
    component.links.set([{ ...profileLink, receipt: file }, contractorLink]);
    component.openPayment(component.links()[0]);

    // An action answers with the row alone: the card shows the new state and keeps the receipt fact.
    replaceRow({ ...profileLink, status: 'CONFIRMED', receipt: null });
    expect(component.selectedPayment()?.status).toBe('CONFIRMED');
    expect(component.selectedPayment()?.receipt).toEqual(file);

    const page = (items: AdminPaymentLinkResponse[]) =>
      (component as unknown as { applyPaymentLinksPage(value: unknown): void }).applyPaymentLinksPage({
        ...fixtures.responses.AdminPaymentLinksPageResponseOutput, items, page: 0, size: 25,
        totalElements: items.length, totalPages: 1, summary: null
      });
    // The journal was read again: the card takes the fresh row.
    page([{ ...profileLink, status: 'CONFIRMED', manualConfirmedBy: 'vika' }, contractorLink]);
    expect(component.selectedPayment()?.manualConfirmedBy).toBe('vika');
    // Another filter or page without this payment: the card has nothing to show.
    page([contractorLink]);
    expect(component.selectedPayment()).toBeNull();
  });

  it('leaves the card behind when the user goes to another section', () => {
    component.links.set([profileLink]);
    component.openPayment(profileLink);

    component.selectTab('totals');

    expect(component.selectedPayment()).toBeNull();
    expect(component.tab()).toBe('totals');
  });

  it('counts «Итоги» over every status: a status filter of the journal does not change the figures', () => {
    // The page opened with «Все»: the journal answer itself carries the figures.
    expect(component.nowStats().map(stat => stat.value)).toEqual(['2', '2', '2', '2', '2 из 2']);
    expect(component.totalsScope()).toBe('Текущие платежи');
    expect(component.totalsNarrowed()).toBe(false);

    component.setStatusFilter('paid');
    answerJournal('paid', { paid: 9, active: 0, rejected: 0, refunded: 0, confirmed: 9, notificationsSent: 9 });

    expect(component.nowStats().map(stat => stat.value)).toEqual(['2', '2', '2', '2', '2 из 2']);
    expect(component.totalsNarrowed()).toBe(false);
  });

  it('reads the figures apart when «Итоги» open under a status filter, and shows none of other filters', () => {
    component.setStatusFilter('active');
    answerJournal('active');
    component.setDateFrom('2026-11-01');
    answerJournal('active');
    // The figures on hand were counted for all dates: they are not shown as the figures of November.
    expect(component.nowStats()).toEqual([]);

    component.selectTab('totals');

    expect(component.totalsLoading()).toBe(true);
    const read = answerJournal('all', { paid: 5, active: 1, manualPending: 1, rejected: 0, refunded: 0, confirmed: 4,
      notificationsSent: 4, notificationErrors: 0 });
    expect(read.params.get('from')).toBe('2026-11-01');
    expect(read.params.get('page')).toBe('0');
    expect(component.totalsLoading()).toBe(false);
    expect(component.nowStats().map(stat => stat.value)).toEqual(['5', '1', '0', '0', '4 из 4']);
    expect(component.totalsScope()).toBe('Текущие платежи · с 01.11.2026');
    expect(component.totalsNarrowed()).toBe(true);
    // The journal keeps its own filter and list.
    expect(component.statusFilter()).toBe('active');
  });

  it('reads the figures again with the page when «Итоги» are open under a status filter', () => {
    component.setStatusFilter('active');
    answerJournal('active');
    component.selectTab('totals');
    answerJournal('all', { paid: 5 });
    expect(component.nowStats()[0].value).toBe('5');

    component.load();
    answerJournal('all', { paid: 6 });
    flushReads();

    expect(component.nowStats()[0].value).toBe('6');
  });

  it('shows no old figures when their read fails', () => {
    component.setStatusFilter('active');
    answerJournal('active');
    component.selectTab('totals');
    http.expectOne(candidate => candidate.url === journalUrl && candidate.params.get('status') === 'all')
      .flush('', { status: 503, statusText: 'Service Unavailable' });

    expect(component.totalsLoading()).toBe(false);
    expect(component.nowStats()).toEqual([]);
  });

  it('opens the payments of a figure in the journal with one read', () => {
    component.selectTab('totals');

    component.openJournalWithStatus('active');

    expect(component.tab()).toBe('payments');
    expect(component.statusFilter()).toBe('active');
    const read = http.expectOne(candidate => candidate.url === journalUrl);
    expect(read.request.params.get('status')).toBe('active');
    read.flush({ ...fixtures.responses.AdminPaymentLinksPageResponseOutput, items: [], page: 0, size: 25,
      totalElements: 0, totalPages: 0, summary: fixtures.responses.AdminPaymentLinkSummaryResponseOutput });
    // Back on «Итоги» the figures still count every status.
    expect(component.nowStats().map(stat => stat.value)).toEqual(['2', '2', '2', '2', '2 из 2']);
  });

  it('writes the month in words and the recipients of a month with their role and days', () => {
    component.setRecipientSummaryMonth('2026-10');
    expect(component.recipientMonthLabel()).toBe('октябрь 2026');
    const owner = { ...fixtures.responses.ManualPaymentRecipientMonthlySummaryItemOutput, attributionKnown: true,
      accountingDestinationKind: 'OWNER', firstConfirmedAt: '2026-10-03T10:00:00',
      lastConfirmedAt: '2026-10-28T18:30:00' } as never;
    expect(component.recipientRole(owner)).toBe('владелец');
    expect(component.recipientPeriod(owner)).toBe('с 03.10 по 28.10');
    expect(component.paymentsCount(45)).toBe('45 оплат');
    expect(component.paymentsCount(null)).toBe('0 оплат');
  });

  it('gives a row its short status, way and amount, and reads an open check instead of the row status', () => {
    const paid = { ...profileLink, status: 'CONFIRMED', amountKopecks: 200_000 } as AdminPaymentLinkResponse;
    expect(component.rowStatus(paid)).toBe('Оплачен');
    expect(component.rowTone(paid)).toBe('paid');
    expect(component.rowRoute(paid)).toBe('Перевод на карту → Вика Ц.');
    expect(component.rowAmount(paid)).toBe('2 000 ₽');

    component.specialistOpenReviews.set([review(300, profileLink.id)]);
    expect(component.rowStatus(paid)).toBe('Идёт проверка 24 часа');
    expect(component.rowTone(paid)).toBe('wait');
    component.specialistOpenReviews.set([{ ...review(300, profileLink.id), status: 'DISPUTED' }]);
    expect(component.rowStatus(paid)).toBe('Получатель оспорил оплату');
    expect(component.rowTone(paid)).toBe('problem');
    expect(component.rowLabel(paid)).toContain('Открыть карточку платежа');
  });

  it('shows the action strip of the card only when the payment has something to press', () => {
    const settled = { ...profileLink, status: 'CONFIRMED', publicUrl: '', paymentUrl: null } as AdminPaymentLinkResponse;
    expect(component.hasCardActions(settled)).toBe(false);
    expect(component.hasCardActions({ ...settled, archived: true })).toBe(true);
    // A bank payment always has «Возврат», enabled or not.
    expect(component.hasCardActions({ ...settled, paymentMethod: 'SBP_QR' })).toBe(true);
    // A client report can be confirmed or closed as unpaid.
    expect(component.hasCardActions(profileLink)).toBe(true);
  });

  it('has no way left to mark a receipt by hand', () => {
    const page = component as unknown as Record<string, unknown>;
    const api = TestBed.inject(PaymentsApi) as unknown as Record<string, unknown>;

    for (const gone of ['markManualReceipt', 'markLegacyReceiptNotRequired', 'canMarkManualReceipt',
      'canMarkLegacyReceiptNotRequired', 'receiptStatusLabel', 'receiptPendingCount', 'receiptOverdueCount']) {
      expect(page[gone]).toBeUndefined();
    }
    expect(api['markAdminManualPaymentReceipt']).toBeUndefined();
    expect(api['markAdminManualPaymentReceiptLegacyNotRequired']).toBeUndefined();
  });

  it('opens the owner request of the card and checks it belongs to the same order and payment', () => {
    const owner = item({ kind: 'OWNER_APPROVAL', approvalId: 45, orderId: 26710, paymentLinkId: 8800, link: ownerLink });
    expect(component.attentionGuards.canInspectOwnerApproval(ownerLink)).toBe(true);

    component.onAttentionAction({ item: owner, key: 'ownerApproval', trigger: null });

    expect(component.ownerApprovalLink()?.id).toBe(8800);
    const lookup = http.expectOne(request => request.method === 'GET' && request.url.includes('8800'));
    lookup.flush({ approvalId: 45, orderId: 99999, paymentLinkId: 8800, status: 'PENDING' });
    expect(component.ownerApproval()).toBeNull();
    expect(component.ownerApprovalError()).toContain('другому заказу или счёту');
  });

  it('does nothing for a check action when the check is unknown to the page', () => {
    expect(() => {
      component.onAttentionAction({ item: item({ kind: 'SPECIALIST_REVIEW', reviewId: 119 }), key: 'reviewReceived', trigger: null });
      component.onAttentionAction({ item: item({ kind: 'SPECIALIST_REVIEW', reviewId: null }), key: 'reviewAbsent', trigger: null });
    }).not.toThrow();
    http.expectNone(request => request.method !== 'GET');
  });
});

describe('the section switch of «Банк»', () => {
  let fixture: ComponentFixture<BankTabsComponent>;
  let host: HTMLElement;
  let selected: string[];
  const tabs: BankTab[] = [
    { key: 'inbox', label: 'Решить', icon: 'task_alt', count: 3 },
    { key: 'payments', label: 'Платежи', icon: 'receipt_long' },
    { key: 'totals', label: 'Итоги', icon: 'insights', count: 0 },
    { key: 'settings', label: 'Настройки', icon: 'tune' }
  ];

  beforeEach(() => {
    fixture = TestBed.createComponent(BankTabsComponent);
    fixture.componentRef.setInput('tabs', tabs);
    fixture.componentRef.setInput('active', 'inbox');
    selected = [];
    fixture.componentInstance.select.subscribe(key => selected.push(key));
    host = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  it('marks the section on screen and points every tab at its panel', () => {
    const buttons = Array.from(host.querySelectorAll<HTMLButtonElement>('[role="tab"]'));
    expect(buttons.map(button => button.querySelector('.bank-tab-label')!.textContent)).toEqual(['Решить', 'Платежи', 'Итоги', 'Настройки']);
    expect(buttons.map(button => button.getAttribute('aria-selected'))).toEqual(['true', 'false', 'false', 'false']);
    expect(buttons.map(button => button.getAttribute('aria-controls')))
      .toEqual(['bank-panel-inbox', 'bank-panel-payments', 'bank-panel-totals', 'bank-panel-settings']);
    expect(buttons.map(button => button.getAttribute('tabindex'))).toEqual(['0', '-1', '-1', '-1']);
  });

  it('shows a badge only where something waits', () => {
    const badges = Array.from(host.querySelectorAll('.bank-tab-count'));
    expect(badges).toHaveLength(1);
    expect(badges[0].textContent!.trim()).toBe('3');
    expect(badges[0].closest('button')!.id).toBe('bank-tab-inbox');
  });

  it('selects by click and by the arrow keys, wrapping at both ends', () => {
    const buttons = Array.from(host.querySelectorAll<HTMLButtonElement>('[role="tab"]'));
    buttons[2].click();
    buttons[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft' }));
    buttons[3].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight' }));
    buttons[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Home' }));
    buttons[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'End' }));
    buttons[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));

    expect(selected).toEqual(['totals', 'settings', 'inbox', 'inbox', 'settings']);
  });
});
