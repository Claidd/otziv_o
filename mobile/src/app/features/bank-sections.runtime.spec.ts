import fixtures from '../../../../contracts/fixtures/client-api-current.json';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, type TestRequest } from '@angular/common/http/testing';
import { TestBed, type ComponentFixture } from '@angular/core/testing';
import type { AdminPaymentLinkResponse } from '../core/api.service';
import type { BankAttentionItem } from '../core/payment-administration.api';
import { MobileConfirmService } from '../shared/mobile-confirm.service';
import { MobileExternalLinkService } from '../shared/mobile-external-link.service';
import { MobileManualCardPaymentFlowService } from '../shared/mobile-manual-card-payment-flow.service';
import { TbankPage } from './tbank.page';

const journalUrl = '/api/admin/payments/tbank-links';
const settle = async () => { for (let i = 0; i < 16; i++) await Promise.resolve(); };
const summary = fixtures.responses.AdminPaymentLinkSummaryResponseOutput;
const journal = (id: number, figures: Record<string, number> = {}) => ({
  ...fixtures.responses.AdminPaymentLinksPageResponseOutput,
  items: [{ ...fixtures.responses.AdminPaymentLinkResponseOutput, id }],
  page: 0, size: 10, totalElements: 33, totalPages: 4,
  summary: { ...summary, totalElements: 33, ...figures }
});
const contractorLink = {
  ...fixtures.responses.AdminPaymentLinkResponseOutput, id: 8327, orderId: 27474, companyTitle: 'Фикстура Ремонт',
  status: 'MANUAL_REPORTED', archived: false, paymentMethod: 'MANUAL_MOBILE_BANK',
  manualSource: 'CONTRACTOR_PAYMENT_PROFILE', manualRecipientName: 'Фикстура А.'
} as unknown as AdminPaymentLinkResponse;
const matter = (patch: Partial<BankAttentionItem>): BankAttentionItem => ({
  kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате', detail: '', orderId: 27474, companyTitle: 'Фикстура Ремонт',
  orderStatus: null, paymentLinkId: 8327, approvalId: null, reviewId: null, amountKopecks: 120_000,
  since: '2026-11-29T22:05:00', link: contractorLink, ...patch
});

describe('the four sections of the app «Банк» page', () => {
  let fixture: ComponentFixture<TbankPage>;
  let page: TbankPage;
  let http: HttpTestingController;
  let initial: TestRequest;
  let bootstrap: TestRequest[];

  function flushBootstrap() {
    for (const request of bootstrap) {
      if (request.cancelled) continue;
      request.flush(request.request.url.endsWith('tbank-profiles') ? { profiles: [], managers: [] } : {});
    }
    bootstrap = [];
  }

  /** The one journal read that waits. */
  const read = () => http.expectOne(request => request.url === journalUrl);

  async function opened() {
    initial.flush(journal(1)); flushBootstrap(); await settle();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(), provideHttpClientTesting(),
      { provide: MobileConfirmService, useValue: { confirm: async () => true } },
      { provide: MobileExternalLinkService, useValue: {} },
      { provide: MobileManualCardPaymentFlowService, useValue: {} }
    ] });
    TestBed.overrideComponent(TbankPage, { set: { template: '', imports: [] } });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(TbankPage);
    page = fixture.componentInstance; page.ngOnInit();
    initial = read();
    bootstrap = http.match(request => request.url !== journalUrl);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    fixture.destroy(); flushBootstrap(); http.verify({ ignoreCancelled: true });
  });

  it('opens on «Решить» with the four sections of the site and neither offers nor reads payment tasks', async () => {
    expect(page.mode()).toBe('inbox');
    expect(page.modeItems().map(item => item.key)).toEqual(['inbox', 'payments', 'totals', 'settings']);
    expect(page.settingsItems().map(item => item.key)).toEqual(['launch', 'profiles', 'managers']);
    expect(bootstrap.some(request => request.request.url.includes('manual-tasks'))).toBe(false);
    await opened();
    expect(page.manualTasks()).toEqual([]);
  });

  it('counts the decisions on «Решить» and lists no open check twice', async () => {
    await opened();
    // While the list of «Решить» loads the block below it shows nothing; nothing can be listed twice.
    expect(page.coveredReviews()).toBe('all');
    expect(page.modeItems()[0].value).toBe('·');

    page.onAttentionLoaded({
      items: [matter({ kind: 'SPECIALIST_REVIEW', reviewId: 119 }), matter({ paymentLinkId: 8400 })],
      autoConfirming: [matter({ kind: 'AUTO_CONFIRMING', reviewId: 300 })], truncated: false, checkedAt: '2026-11-30T10:00:00'
    });

    expect([...(page.coveredReviews() as ReadonlySet<number>)]).toEqual([119, 300]);
    expect(page.attentionCount()).toBe(2);
    expect(page.modeItems()[0].value).toBe(2);
    // The list could not be read: every open check stays visible in the block below.
    page.onAttentionLoaded(null);
    expect(page.coveredReviews()).toBeNull();
    expect(page.attentionCount()).toBe(0);
  });

  it('runs the action of the journal row from a card and opens the payments of the order from «В журнале»', async () => {
    await opened();
    const audit = vi.spyOn(page, 'openContractorAudit').mockImplementation(() => undefined);
    const unpaid = vi.spyOn(page, 'openUnpaidAudit').mockResolvedValue(undefined as never);
    const confirm = vi.spyOn(page, 'confirmManual').mockResolvedValue(undefined);
    const item = matter({});

    page.onAttentionAction({ item, key: 'contractorAudit' });
    page.onAttentionAction({ item, key: 'closeUnpaid' });
    page.onAttentionAction({ item, key: 'confirmManual' });
    expect(audit).toHaveBeenCalledWith(contractorLink);
    expect(unpaid).toHaveBeenCalledWith(contractorLink);
    expect(confirm).toHaveBeenCalledWith(contractorLink);
    // The app has no window for the owner's request: the key does nothing, and the guard never offers it.
    page.onAttentionAction({ item, key: 'ownerApproval' });
    expect(page.attentionGuards.canInspectOwnerApproval(contractorLink)).toBe(false);
    // A card without its payment row cannot act.
    page.onAttentionAction({ item: matter({ link: null }), key: 'contractorAudit' });
    expect(audit).toHaveBeenCalledTimes(1);
    // A check that is not among the open ones opens no window.
    page.onAttentionAction({ item: matter({ kind: 'SPECIALIST_REVIEW', reviewId: 119 }), key: 'reviewReceived' });

    page.onAttentionAction({ item, key: 'journal' });
    expect(page.mode()).toBe('payments');
    const journalRead = read();
    expect(journalRead.request.params.get('search')).toBe('27474');
    expect(journalRead.request.params.get('status')).toBe('all');
    journalRead.flush(journal(8327)); await settle();
  });

  it('offers a card only what the journal row allows', async () => {
    await opened();
    const guards = page.attentionGuards;
    expect(guards.canConfirmContractorSource(contractorLink)).toBe(page.canConfirmContractorSource(contractorLink));
    expect(guards.canCloseManualAsUnpaid(contractorLink)).toBe(page.canCloseManualAsUnpaid(contractorLink));
    expect(guards.canConfirmManual(contractorLink)).toBe(false);
    expect(guards.canConfirmManual({ ...contractorLink, archived: true })).toBe(false);
    // An open check takes the row over: the journal buttons step aside.
    page.specialistOpenReviews.set([{ id: 119, orderId: 27474, paymentLinkId: 8327, amountKopecks: 120_000, recipientUserId: 22,
      status: 'WAITING', requestedAt: '2026-11-29T18:02:00', notifiedAt: null, deadlineAt: '2026-11-30T18:02:00',
      lastError: null, retryNotificationAllowed: false }]);
    expect(guards.canCloseManualAsUnpaid(contractorLink)).toBe(false);
    expect(guards.review(119)?.paymentLinkId).toBe(8327);
    expect(guards.review(120)).toBeUndefined();
    expect(page.payRowStatus(contractorLink)).toBe('Идёт проверка 24 часа');
    expect(page.payRowTone(contractorLink)).toBe('wait');
  });

  it('keeps the payment sheet on the fresh row and closes it when the payment or the section is left', async () => {
    await opened();
    const row = { ...page.links()[0], receipt: { kind: 'CLIENT_NO_FILE' } } as AdminPaymentLinkResponse;
    page.links.set([row]);
    page.openPayment(row);
    expect(page.selectedPayment()?.id).toBe(1);

    // An answer to an action carries no receipt: the sheet keeps what the journal knew and shows the new state.
    (page as unknown as { replaceLink(link: AdminPaymentLinkResponse): void })
      .replaceLink({ ...row, status: 'CONFIRMED', receipt: undefined });
    expect(page.selectedPayment()?.status).toBe('CONFIRMED');
    expect(page.selectedPayment()?.receipt?.kind).toBe('CLIENT_NO_FILE');
    expect(page.links()[0].status).toBe('CONFIRMED');
    expect(page.receiptLine(page.selectedPayment()!)?.tone).toBe('quiet');

    // The same payment on a reloaded page: the sheet shows the reloaded row.
    page.setStatusFilter('paid');
    read().flush({ ...journal(1), items: [{ ...row, status: 'REFUNDED' }] }); await settle();
    expect(page.selectedPayment()?.status).toBe('REFUNDED');
    // The payment left the page: nothing to show.
    page.setStatusFilter('failed');
    read().flush(journal(7)); await settle();
    expect(page.selectedPayment()).toBeNull();

    page.openPayment(page.links()[0]);
    page.setMode('settings');
    expect(page.selectedPayment()).toBeNull();
    page.openPayment(page.links()[0]);
    page.closePayment();
    expect(page.selectedPayment()).toBeNull();
  });

  it('counts «Итоги» over every status and reads them apart under a status filter', async () => {
    await opened();
    expect(page.nowStats().map(stat => stat.value)).toEqual(['2', '2', '2', '2', '2 из 2']);
    expect(page.totalsScope()).toBe('Текущие платежи');
    expect(page.totalsNarrowed()).toBe(false);

    page.setStatusFilter('paid');
    read().flush(journal(2, { paid: 9, active: 0, rejected: 0, refunded: 0, confirmed: 9, notificationsSent: 9 })); await settle();
    expect(page.nowStats().map(stat => stat.value)).toEqual(['2', '2', '2', '2', '2 из 2']);

    // Another search: the figures on hand were counted for the whole journal and are not shown as its figures.
    page.setSearch('26710');
    read().flush(journal(3)); await settle();
    expect(page.nowStats()).toEqual([]);

    page.setMode('totals');
    expect(page.totalsLoading()).toBe(true);
    const overview = read();
    expect(overview.request.params.get('status')).toBe('all');
    expect(overview.request.params.get('search')).toBe('26710');
    expect(overview.request.params.get('page')).toBe('0');
    overview.flush(journal(4, { paid: 5, active: 1, manualPending: 1, rejected: 0, refunded: 0, confirmed: 4,
      notificationsSent: 4, notificationErrors: 0 })); await settle();
    expect(page.totalsLoading()).toBe(false);
    expect(page.nowStats().map(stat => stat.value)).toEqual(['5', '1', '0', '0', '4 из 4']);
    expect(page.totalsScope()).toBe('Текущие платежи · поиск «26710»');
    expect(page.totalsNarrowed()).toBe(true);
    // The journal keeps its own filter and list.
    expect(page.statusFilter()).toBe('paid');
    expect(page.links()[0].id).toBe(3);
  });

  it('reads the figures again with the page and shows none after a failed read', async () => {
    await opened();
    page.setStatusFilter('active');
    read().flush(journal(2)); await settle();
    page.setMode('totals');
    read().flush(journal(3, { paid: 5 })); await settle();
    expect(page.nowStats()[0].value).toBe('5');

    // A pull to refresh while «Итоги» are open: the journal and the figures are both read.
    const reload = page.load();
    const reads = http.match(request => request.url === journalUrl);
    bootstrap = http.match(request => request.url !== journalUrl);
    expect(reads.map(request => request.request.params.get('status')).sort()).toEqual(['active', 'all']);
    reads.find(request => request.request.params.get('status') === 'active')!.flush(journal(4));
    reads.find(request => request.request.params.get('status') === 'all')!
      .flush({}, { status: 503, statusText: 'Service Unavailable' });
    flushBootstrap(); await reload; await settle();

    expect(page.totalsLoading()).toBe(false);
    expect(page.nowStats()).toEqual([]);
  });

  it('opens the payments of a figure with one read of the journal', async () => {
    await opened();
    page.setMode('totals');

    page.openJournalWithStatus('active');

    expect(page.mode()).toBe('payments');
    expect(page.statusFilter()).toBe('active');
    const journalRead = read();
    expect(journalRead.request.params.get('status')).toBe('active');
    journalRead.flush(journal(2, { paid: 0 })); await settle();
    // Back on «Итоги» the figures still count every status.
    expect(page.nowStats()[0].value).toBe('2');
  });

  it('writes the month in words and a recipient with the role and the days', async () => {
    await opened();
    const owner = { ...fixtures.responses.ManualPaymentRecipientMonthlySummaryItemOutput, attributionKnown: true,
      accountingDestinationKind: 'OWNER', firstConfirmedAt: '2026-10-03T10:00:00', lastConfirmedAt: '2026-10-28T18:30:00' } as never;
    expect(page.recipientRole(owner)).toBe('владелец');
    expect(page.recipientPeriod(owner)).toBe('с 03.10 по 28.10');
    expect(page.paymentsCount(45)).toBe('45 оплат');
    expect(page.paymentsCount(null)).toBe('0 оплат');
    page.setRecipientSummaryMonth('2026-10');
    bootstrap.push(...http.match(request => request.url !== journalUrl));
    expect(page.recipientMonthLabel()).toBe('октябрь 2026');
  });
});
