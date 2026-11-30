import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { loadTsModule } from './load-ts-module.mjs';

const source = (path) => readFileSync(new URL(path, import.meta.url), 'utf8').replaceAll('\r\n', '\n');
// Values built inside the test loader belong to another realm: copy them before a strict comparison.
const keys = (actions) => [...actions].map(action => action.key);
const withoutImports = (text) => text.replace(/^import [\s\S]*?;\n/gm, '');

const RULES = ['bank-attention-actions.ts', 'payment-row.ts', 'payment-receipt-line.ts', 'bank-totals.ts'];
const page = source('../src/app/features/tbank.page.ts');
const attention = source('../src/app/features/bank-attention.component.html');
const reviews = source('../src/app/features/specialist-payment-reviews.component.html');
const reviewsCode = source('../src/app/features/specialist-payment-reviews.component.ts');
const home = source('../src/app/features/home.page.ts');
const dialog = source('../src/app/shared/mobile-manual-card-payment-dialog.component.html')
  + source('../src/app/shared/mobile-manual-card-payment-dialog.component.ts');
const managerApi = source('../src/app/core/manager-manual-payments.api.ts');

test('the rules of the «Банк» page are the same as on the site, line for line', () => {
  for (const name of RULES) {
    const site = withoutImports(source(`../../frontend/src/app/features/admin/tbank-payments/${name}`));
    const app = withoutImports(source(`../src/app/shared/${name}`));
    assert.equal(app, site, `${name} differs from the site: copy the site file and keep only the import paths`);
  }
});

test('a card of «Решить» offers the actions of the journal and never a button that cannot act', () => {
  const { bankAttentionActions, bankAttentionHeadline, bankAttentionRoute } = loadTsModule('src/app/shared/bank-attention-actions.ts');
  const link = { id: 8327, companyTitle: 'Фикстура Ремонт', paymentMethod: 'MANUAL_MOBILE_BANK', manualRecipientName: 'Фикстура А.' };
  const item = { kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате', detail: '', orderId: 27474, companyTitle: null,
    orderStatus: null, paymentLinkId: 8327, approvalId: null, reviewId: null, amountKopecks: 120000, since: null, link };
  const guards = (allowed) => ({
    canInspectOwnerApproval: () => false,
    canConfirmContractorSource: () => allowed,
    canConfirmManual: () => false,
    canCloseManualAsUnpaid: () => allowed,
    review: () => undefined
  });

  assert.deepEqual(keys(bankAttentionActions(item, guards(true))), ['contractorAudit', 'closeUnpaid', 'journal']);
  assert.deepEqual(keys(bankAttentionActions(item, guards(false))), ['journal']);
  // The owner's request has no window in the app: its card leads to the journal only.
  assert.deepEqual(keys(bankAttentionActions({ ...item, kind: 'OWNER_APPROVAL', approvalId: 45 }, guards(true))),
    ['journal']);
  // A check that is not among the open ones offers no decision.
  assert.deepEqual(keys(bankAttentionActions({ ...item, kind: 'SPECIALIST_REVIEW', reviewId: 119 }, guards(true))),
    ['journal']);
  assert.equal(bankAttentionHeadline(item), 'Фикстура Ремонт · 1\u00a0200 ₽');
  assert.equal(bankAttentionRoute(item), 'Перевод по телефону → Фикстура А.');
});

test('a row of the journal reads by an open check, and a receipt is a fact, not a mark', () => {
  const { paymentRowStatus, paymentRowTone } = loadTsModule('src/app/shared/payment-row.ts');
  const { paymentReceiptLine } = loadTsModule('src/app/shared/payment-receipt-line.ts');
  assert.equal(paymentRowStatus({ status: 'CONFIRMED' }), 'Оплачен');
  assert.equal(paymentRowTone({ status: 'CONFIRMED' }), 'paid');
  assert.equal(paymentRowStatus({ status: 'CONFIRMED' }, 'WAITING'), 'Идёт проверка 24 часа');
  assert.equal(paymentRowTone({ status: 'CONFIRMED' }, 'DISPUTED'), 'problem');
  assert.equal(paymentReceiptLine(null), null);
  assert.match(paymentReceiptLine({ kind: 'CLIENT_NO_FILE' }).text, /Файлов от клиента в чате нет/);
  assert.equal(paymentReceiptLine({ kind: 'CLIENT_NO_FILE' }).tone, 'quiet');
});

test('the figures of «Итоги» open their payments and say what they are counted over', () => {
  const { bankNowStats, bankTotalsScope, bankRecipientRole } = loadTsModule('src/app/shared/bank-totals.ts');
  const stats = bankNowStats({ paid: 12, active: 7, manualPending: 3, rejected: 1, refunded: 2, confirmed: 10,
    notificationsSent: 9, notificationErrors: 1 });
  assert.deepEqual([...stats].map(stat => [stat.value, stat.filter]),
    [['12', 'paid'], ['7', 'active'], ['1', 'failed'], ['2', 'refunded'], ['9 из 10', 'paid']]);
  assert.equal(bankNowStats(null).length, 0);
  assert.equal(bankTotalsScope('LIVE', '26710', '', ''), 'Текущие платежи · поиск «26710»');
  assert.equal(bankRecipientRole({ attributionKnown: false }), 'получатель не записан');
});

test('the page has the four sections of the site and keeps «Решить» alive behind the others', () => {
  assert.match(page, /type TbankMode = 'inbox' \| 'payments' \| 'totals' \| 'settings';/);
  assert.match(page, /readonly mode = signal<TbankMode>\('inbox'\)/);
  for (const key of ['inbox', 'payments', 'totals', 'settings']) assert.match(page, new RegExp(`key: '${key}',`));
  // The journal reads the open checks of «Решить»: the section is hidden, never destroyed.
  assert.match(page, /<section class="bank-inbox" \[hidden\]="mode\(\) !== 'inbox'"/);
  assert.match(page, /<app-bank-attention\s+\[guards\]="attentionGuards"\s+\[busy\]="mutatingId\(\) !== null \|\| reviews\.busyId\(\) !== null"/);
  assert.match(page, /<app-specialist-payment-reviews\s+#reviews\s+\[covered\]="coveredReviews\(\)"/);
  // No section is the fallback of another: every branch of the chain names its section.
  assert.doesNotMatch(page, /\} @else \{\s*<section class="manager-profile-list"/);
  assert.match(page, /@else if \(mode\(\) === 'settings' && settingsMode\(\) === 'managers'\)/);
});

test('a button of a card runs the very action of the journal row', () => {
  const handler = page.slice(page.indexOf('  onAttentionAction(event: BankAttentionActionEvent): void {'), page.indexOf('  setMode(mode: TbankMode): void {'));
  assert.match(handler, /case 'journal':\s+if \(item\.orderId\) this\.showOrderInJournal\(item\.orderId\);/);
  assert.match(handler, /case 'contractorAudit':\s+if \(link\) this\.openContractorAudit\(link\);/);
  assert.match(handler, /case 'confirmManual':\s+if \(link\) void this\.confirmManual\(link\);/);
  assert.match(handler, /case 'closeUnpaid':\s+if \(link\) this\.openUnpaidAudit\(link\);/);
  assert.match(handler, /reviews\.open\(review, 'received', bankAttentionHeadline\(item\)\)/);
  assert.match(handler, /reviews\.open\(review, 'absent', bankAttentionHeadline\(item\)\)/);
  assert.match(page, /canInspectOwnerApproval: \(\) => false/);
  assert.match(page, /canConfirmManual: link => this\.canConfirmManual\(link\)/);
  assert.match(attention, /\[disabled\]="busy"\s+\(click\)="act\(item, action\.key\)"/);
  // «В журнале» opens «Платежи» on the order.
  assert.match(page, /showOrderInJournal\(orderId: number\): void \{[\s\S]*?this\.setMode\('payments'\);\s+this\.setSearch\(String\(orderId\)\);/);
});

test('the journal is short rows; the payment opens in a sheet that follows the fresh row', () => {
  assert.match(page, /<section class="pay-rows" aria-label="Журнал платежей">/);
  assert.match(page, /class="pay-row tone-\{\{ payRowTone\(link\) \}\}"[\s\S]*?\(click\)="openPayment\(link\)"/);
  assert.match(page, /<ion-modal class="sheet-modal tbank-payment-sheet" \[isOpen\]="selectedPayment\(\) !== null" \(didDismiss\)="closePayment\(\)">/);
  // The actions live in the sheet and nowhere in the list.
  const list = page.slice(page.indexOf('<section class="pay-rows"'), page.indexOf('<app-mobile-bottom-pager'));
  assert.doesNotMatch(list, /confirmManual|openContractorAudit|openUnpaidAudit|cancel\(link\)/);
  const sheet = page.slice(page.indexOf('tbank-payment-sheet-content'), page.indexOf('tbank-date-sheet'));
  for (const action of ['confirmManual(link)', 'openContractorAudit(link)', 'openUnpaidAudit(link)', 'cancel(link)']) {
    assert.ok(sheet.includes(action), `the sheet lost ${action}`);
  }
  assert.match(sheet, /@if \(receiptLine\(link\); as receipt\)/);
  assert.match(page, /private replaceLink\(updated: AdminPaymentLinkResponse\): void \{[\s\S]*?this\.selectedPayment\.set\(\{ \.\.\.updated, receipt: updated\.receipt \?\? open\.receipt \}\);[\s\S]*?this\.bankAttention\?\.load\(\);/);
  assert.match(page, /this\.selectedPayment\.set\(\(page\.items \?\? \[\]\)\.find\(\(item\) => item\.id === open\.id\) \?\? null\);/);
  assert.equal(page.match(/this\.replaceLink\(updated\);/g)?.length, 3, 'every action answer must go through replaceLink');
  assert.doesNotMatch(page, /this\.links\.update\(\(links\) => links\.map\(\(item\) => item\.id === updated\.id \? updated : item\)\)/);
});

test('«Итоги» count every status: a status filter of the journal does not change the figures', () => {
  assert.match(page, /private readonly totalsSummary = computed\(\(\) => \{\s+const overview = this\.overviewSummary\(\);\s+return overview && overview\.key === this\.journalOverviewKey\(\) \? overview\.summary : null;/);
  assert.match(page, /readonly nowStats = computed\(\(\) => bankNowStats\(this\.totalsSummary\(\)\)\);/);
  const read = page.slice(page.indexOf('  private async loadTotalsOverview(): Promise<void> {'), page.indexOf('  private replaceLink('));
  assert.match(read, /this\.statusFilter\(\) === 'all'\) return;/);
  assert.match(read, /\{ \.\.\.this\.paymentLinkQuery\(\), status: 'all', page: 0, size: 10 \}/);
  assert.match(read, /if \(page\?\.summary && key === this\.journalOverviewKey\(\)\)/);
  assert.match(read, /catch \{[\s\S]*?this\.overviewSummary\.set\(null\);/);
  // A figure opens the section first, then sets the filter: one read of the journal.
  assert.match(page, /openJournalWithStatus\(filter: BankNowStatFilter\): void \{[\s\S]*?this\.setMode\('payments'\);\s+this\.setStatusFilter\(filter\);/);
  assert.match(page, /\(click\)="openJournalWithStatus\(stat\.filter\)"/);
});

test('the open checks of «Решить» are not listed twice and the form is a sheet window', () => {
  assert.match(reviewsCode, /if \(covered === 'all'\) return \[\];/);
  assert.match(reviewsCode, /const listed = covered \? this\.reviews\(\)\.filter\(review => !covered\.has\(review\.id\)\) : this\.reviews\(\);/);
  assert.match(reviewsCode, /readonly editingReview = computed\(\(\) => \{[\s\S]*?this\.reviews\(\)\.find\(review => review\.id === editing\.id\)/);
  assert.match(reviewsCode, /if \(action === 'received' \? !reviewCanVerify\(review\) : !reviewCanMarkAbsent\(review\)\) return;/);
  assert.match(reviews, /@if \(ordered\(\)\.length\) \{\s+<section class="specialist-reviews"/);
  assert.match(reviews, /<ion-modal class="sheet-modal bank-review-sheet" \[isOpen\]="editingReview\(\) !== null" \[canDismiss\]="busyId\(\) === null" \(didDismiss\)="close\(\)">/);
  assert.doesNotMatch(reviews, /получатель №/);
});

test('payment tasks and «one transfer for several orders» are retired from the app', () => {
  const routing = source('../src/app/shared/manual-payment-routing.ts');
  assert.match(routing, /export const MANUAL_PAYMENT_TASKS_UI = false;/);
  assert.match(page, /readonly manualTasksUi = MANUAL_PAYMENT_TASKS_UI;/);
  assert.match(page, /manualTasks: this\.manualTasksUi \? this\.manualPaymentTasksApi\.getAdminManualPaymentTasks\(\) : of\(\[\]\)/);
  assert.match(page, /if \(this\.manualTasksUi\) \{\s+items\.splice\(1, 0, \{\s+key: 'tasks'/);
  assert.match(home, /showManualPaymentTasks\(\): boolean \{\s+return MANUAL_PAYMENT_TASKS_UI && this\.isManagerUser\(\);/);
  assert.match(home, /private async loadManualPaymentTasks\([^)]*\): Promise<void> \{\s+\/\/[^\n]*\n\s+if \(!MANUAL_PAYMENT_TASKS_UI\) return;/);
  assert.doesNotMatch(dialog, /Распределение перевода|additionalOrders|addTransferOrder|transferReference|prepareManualTransfer/);
  assert.doesNotMatch(managerApi, /recordTransfer|manual-transfer-receipts/);
  assert.match(dialog, /confirmManagerManualCardPayment\(this\.context\.orderId, request\)/);
});
