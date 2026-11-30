import { readFile } from 'node:fs/promises';
import { test, expect } from './fixtures.mjs';

const responses = JSON.parse(await readFile(new URL('../../../contracts/fixtures/client-api-current.json', import.meta.url), 'utf8')).responses;
const journalPath = '/api/admin/payments/tbank-links';
// The server sends wall-clock moments without a zone and the page reads them as local time, so the fixture
// writes local time too; a few minutes of slack keep «ждёт N» stable while the test runs.
const hours = (count) => {
  const moment = new Date(Date.now() + count * 3_600_000 - 5 * 60_000);
  return new Date(moment.getTime() - moment.getTimezoneOffset() * 60_000).toISOString().slice(0, 19);
};

const row = (patch) => ({ ...responses.AdminPaymentLinkResponseOutput, archived: false, lastError: null, publicUrl: null,
  paymentUrl: null, manualPaymentUrl: null, tbankPaymentId: null, initiatedAt: null, paidAt: null, manualConfirmedAt: null, ...patch });
const contractorRow = row({ id: 8327, orderId: 27474, companyTitle: 'Фикстура Ремонт', status: 'MANUAL_REPORTED', amount: 1200,
  amountKopecks: 120000, paymentMethod: 'MANUAL_MOBILE_BANK', manualPaymentType: 'MOBILE_BANK',
  manualSource: 'CONTRACTOR_PAYMENT_PROFILE', manualRecipientName: 'Фикстура А.', manualPhone: '+79990000701',
  receiptStatus: 'PENDING', receipt: { kind: 'CLIENT_FILE', email: null, fileAt: hours(-25), platform: 'WHATSAPP' } });
const disputedRow = row({ id: 8644, orderId: 21129, companyTitle: 'Фикстура Тенты', status: 'CONFIRMED', amount: 2000,
  amountKopecks: 200000, paymentMethod: 'MANUAL_MOBILE_BANK', manualPaymentType: 'MOBILE_BANK',
  manualSource: 'PAYMENT_PROFILE', manualRecipientName: 'Фикстура В.', paidAt: hours(-30), receiptStatus: 'PENDING',
  receipt: { kind: 'CLIENT_NO_FILE', email: null, fileAt: null, platform: null } });
const ownerRow = row({ id: 8800, orderId: 26710, companyTitle: 'Фикстура Квадраты', status: 'CREATED', amount: 1800,
  amountKopecks: 180000, paymentMethod: 'BANK_FORM', receiptStatus: null, receipt: null });
const waitingRow = row({ id: 9381, orderId: 27987, companyTitle: 'Фикстура Счастье', status: 'CONFIRMED', amount: 1000,
  amountKopecks: 100000, paymentMethod: 'MANUAL_MOBILE_BANK', manualPaymentType: 'MOBILE_BANK',
  manualSource: 'PAYMENT_PROFILE', manualRecipientName: 'Фикстура Н.', paidAt: hours(-20), receiptStatus: 'PENDING', receipt: null });
const bankRow = row({ id: 9402, orderId: 28011, companyTitle: 'Фикстура Окна', status: 'CONFIRMED', amount: 3500,
  amountKopecks: 350000, paymentMethod: 'SBP_QR', payerEmail: 'fixture-client@example.test', paidAt: hours(-3),
  receiptStatus: null, receipt: { kind: 'BANK_EMAIL', email: 'fixture-client@example.test', fileAt: null, platform: null } });

const entry = (patch) => ({ ...responses.BankAttentionItemResponseOutput, orderStatus: 'Выставлен счёт', approvalId: null,
  reviewId: null, deadlineAt: null, ...patch });
const review = (id, link, status) => ({ ...responses.SpecialistManualPaymentReviewResponseOutput, id, orderId: link.orderId,
  paymentLinkId: link.id, amountKopecks: link.amountKopecks, recipientUserId: 22, status, requestedAt: hours(-20),
  notifiedAt: hours(-20), deadlineAt: hours(4), creditedAt: hours(-20), lastError: null, retryNotificationAllowed: false });

const attention = {
  ...responses.BankAttentionResponseOutput, truncated: false, checkedAt: hours(0),
  items: [
    entry({ kind: 'OWNER_APPROVAL', title: 'Запрос владельцу: подтвердить поступление',
      detail: 'Менеджер сообщил о переводе владельцу. Подтвердите поступление в Telegram или отклоните запрос.',
      orderId: 26710, companyTitle: 'Фикстура Квадраты', orderStatus: 'Напоминание', paymentLinkId: 8800, approvalId: 45,
      amountKopecks: 180000, since: hours(-24 * 14), link: ownerRow }),
    entry({ kind: 'SPECIALIST_REVIEW', title: 'Получатель оспорил ручную оплату',
      detail: 'Сверьте выписку получателя и решите, было ли поступление.', orderId: 21129, companyTitle: 'Фикстура Тенты',
      paymentLinkId: 8644, reviewId: 119, amountKopecks: 200000, since: hours(-30), deadlineAt: hours(-6), link: disputedRow }),
    entry({ kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате',
      detail: 'Сверьте поступление с выпиской получателя и отметьте оплату или отсутствие перевода.', orderId: 27474,
      companyTitle: 'Фикстура Ремонт', paymentLinkId: 8327, amountKopecks: 120000, since: hours(-26), link: contractorRow })
  ],
  autoConfirming: [
    entry({ kind: 'AUTO_CONFIRMING', title: 'Оплата отмечена', detail: '', orderId: 27987, companyTitle: 'Фикстура Счастье',
      orderStatus: 'Оплачено', paymentLinkId: 9381, reviewId: 300, amountKopecks: 100000, since: hours(-20),
      deadlineAt: hours(4), link: waitingRow })
  ]
};

function journal(items) {
  return { ...responses.AdminPaymentLinksPageResponseOutput, page: 0, size: 25, totalPages: 1, totalElements: items.length,
    source: 'LIVE', items, summary: { ...responses.AdminPaymentLinkSummaryResponseOutput, totalElements: items.length,
      // An unmarked receipt count from the server must not bring the old «Ручные чеки на контроле» block back.
      manualPending: 3, receiptPending: 12, receiptOverdue: 9 } };
}

test.beforeEach(({ fixture }) => {
  fixture.roles = ['ADMIN'];
  fixture.api.set('POST /api/manager-activity', (route) => route.fulfill({ status: 204 }));
  fixture.api.set('GET /api/admin/payments/tbank-status', (route) => route.fulfill({ json: {
    ...responses.TbankPaymentStatusResponseOutput, runtimeMode: 'TEST', publicBaseUrl: 'https://fixture.example.test' } }));
  fixture.api.set('GET /api/admin/payments/bank-profiles', (route) => route.fulfill({ json: { profiles: [], managers: [] } }));
  fixture.api.set('GET /api/admin/payments/manual-tasks', (route) => route.fulfill({ json: [] }));
  fixture.api.set('GET /api/admin/payments/tbank-runtime-settings', (route) => route.fulfill({ json: {
    ...responses.TbankRuntimeSettingsResponseOutput, runtimeMode: 'TEST', paymentPageMode: 'BANK_ONLY' } }));
  fixture.api.set('GET /api/admin/payments/manual-recipients/monthly-summary', (route) => route.fulfill({ json: {
    ...responses.ManualPaymentRecipientMonthlySummaryResponseOutput, month: '2026-11', items: [] } }));
  fixture.api.set(`GET ${journalPath}`, (route) => route.fulfill({ json: journal([contractorRow, disputedRow, ownerRow, waitingRow, bankRow]) }));
  fixture.api.set('GET /api/admin/payments/attention', (route) => route.fulfill({ json: attention }));
  fixture.api.set('GET /api/admin/payments/specialist-reviews', (route) => route.fulfill({ json: [
    review(119, disputedRow, 'DISPUTED'), review(300, waitingRow, 'WAITING')] }));
});

test('«Банк» opens on «Решить»: one section on screen, decisions with their buttons, calm payments apart', async ({ page }, info) => {
  await page.goto('/admin/bank-payments');
  const tabs = page.getByRole('tablist', { name: 'Разделы банка' });
  await expect(tabs.getByRole('tab', { name: /Решить/ })).toHaveAttribute('aria-selected', 'true');
  await expect(tabs.locator('#bank-tab-inbox .bank-tab-count')).toHaveText('3');

  const cards = page.locator('.attention-item');
  await expect(cards).toHaveCount(3);
  await expect(cards.nth(0)).toContainText('Фикстура Квадраты · 1 800 ₽');
  await expect(cards.nth(0)).toContainText('ждёт 14 дн.');
  await expect(cards.nth(0).getByRole('button')).toHaveText(['Открыть запрос', 'В журнале']);
  await expect(cards.nth(1)).toContainText('Перевод по телефону → Фикстура В.');
  await expect(cards.nth(1).getByRole('button')).toHaveText(['Деньги поступили', 'Платежа нет', 'В журнале']);
  await expect(cards.nth(2).getByRole('button')).toHaveText(['Сверить поступление', 'В журнале']);
  await expect(page.locator('.bank-attention')).not.toContainText('получатель №');
  // What is known about the receipt stands in the card: the file the client sent, or that the chat has none.
  await expect(cards.nth(0).locator('.attention-receipt')).toHaveCount(0);
  await expect(cards.nth(1).locator('.attention-receipt')).toHaveText(/Файлов от клиента в чате нет/);
  await expect(cards.nth(2).locator('.attention-receipt')).toHaveText(/Клиент прислал файл в чат: \d\d\.\d\d \d\d:\d\d · WhatsApp/);

  // The other sections stay in the document but are not on screen.
  await expect(page.locator('.payments-panel')).toBeHidden();
  await expect(page.locator('.metric-grid')).toBeHidden();
  await expect(page.locator('.tbank-side')).toBeHidden();
  await expect(page.locator('app-specialist-payment-reviews .specialist-reviews')).toHaveCount(0);

  const calm = page.locator('.attention-auto');
  await expect(calm.locator('summary')).toContainText('Подтвердятся сами: 1 оплата');
  await expect(calm.locator('.auto-item')).toBeHidden();
  await calm.locator('summary').click();
  await expect(calm.locator('.auto-item')).toContainText('Фикстура Счастье · 1 000 ₽');
  await page.screenshot({ path: info.outputPath('bank-inbox-desktop.png'), fullPage: true });

  await page.setViewportSize({ width: 390, height: 844 });
  await expect(cards.nth(0)).toBeVisible();
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow, 'the phone layout must not scroll sideways').toBeLessThanOrEqual(0);
  await page.screenshot({ path: info.outputPath('bank-inbox-phone.png'), fullPage: true });
});

test('the journal tells what is known about each receipt and has no manual receipt mark', async ({ page }, info) => {
  await page.goto('/admin/bank-payments?tab=payments');
  const panel = page.locator('#bank-panel-payments');
  const journal = panel.locator('.payments-panel');
  await expect(journal).toBeVisible();
  await expect(journal.locator('tbody tr')).toHaveCount(5);

  const lineOf = (company) => journal.locator('tbody tr', { hasText: company }).locator('.receipt-line');
  await expect(lineOf('Фикстура Окна')).toHaveText(/Чек клиенту отправляет банк: fixture-client@example\.test/);
  await expect(lineOf('Фикстура Ремонт')).toHaveText(/Клиент прислал файл в чат: \d\d\.\d\d \d\d:\d\d · WhatsApp/);
  await expect(lineOf('Фикстура Тенты')).toHaveText(/Файлов от клиента в чате нет/);
  await expect(lineOf('Фикстура Тенты')).toHaveClass(/receipt-quiet/);
  // Nothing is known: no line at all, not «Чек ожидает».
  await expect(lineOf('Фикстура Счастье')).toHaveCount(0);
  await expect(lineOf('Фикстура Квадраты')).toHaveCount(0);

  await expect(panel).not.toContainText(/Чек ожидает|Чек отмечен|Ручные чеки на контроле|ожидает отметки/);
  // Transfers the client has not paid yet are named for what they are; nothing in them waits for a reconciliation.
  const awaited = panel.locator('.manual-alert-panel');
  await expect(awaited).toHaveCount(1);
  await expect(awaited).toContainText('Переводы на карту ещё не оплачены: 3');
  await expect(awaited).toContainText('Решать здесь нечего');
  await expect(panel).not.toContainText(/на сверку|ожидает подтверждения менеджером/);
  await expect(panel.getByRole('button', { name: /^(Чек|Без чека)$/ })).toHaveCount(0);
  // On a wide screen nothing may leave its column: a long status wraps, an action button fits, the filter chips
  // do not run into each other.
  const spills = await panel.evaluate((root) => {
    const wider = (element) => element.scrollWidth > element.clientWidth + 1;
    const cells = Array.from(root.querySelectorAll('.payments-panel tbody td')).filter(wider).map((cell) => `cell ${cell.dataset.label}`);
    const chips = Array.from(root.querySelectorAll('.status-control button, .source-control button')).filter(wider)
      .map((chip) => `chip ${chip.textContent.trim()}`);
    const actions = Array.from(root.querySelectorAll('.payments-panel .row-actions > *')).filter((action) => {
      const box = action.getBoundingClientRect();
      const cell = action.closest('td').getBoundingClientRect();
      return box.left < cell.left - 1 || box.right > cell.right + 1;
    }).map((action) => `action ${action.textContent.trim()}`);
    return [...cells, ...chips, ...actions];
  });
  expect(spills, 'journal cells, filter chips and row actions must stay inside their boxes').toEqual([]);
  await page.screenshot({ path: info.outputPath('bank-journal-receipts-desktop.png'), fullPage: true });

  await page.setViewportSize({ width: 390, height: 844 });
  await expect(lineOf('Фикстура Окна')).toBeVisible();
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow, 'the phone layout must not scroll sideways').toBeLessThanOrEqual(0);
});

test('a card opens the same windows as the journal and the section survives a reload', async ({ page }, info) => {
  await page.goto('/admin/bank-payments');
  const cards = page.locator('.attention-item');

  const audit = cards.nth(2).getByRole('button', { name: 'Сверить поступление', exact: true });
  await audit.click();
  const auditDialog = page.getByRole('dialog', { name: 'Сверить поступление' });
  await expect(auditDialog).toBeVisible();
  await expect(auditDialog).toContainText('Фикстура А.');
  await page.keyboard.press('Escape');
  await expect(auditDialog).toHaveCount(0);
  await expect(audit).toBeFocused();

  const received = cards.nth(1).getByRole('button', { name: 'Деньги поступили', exact: true });
  await received.click();
  const reviewDialog = page.getByRole('dialog', { name: 'Подтвердить поступление' });
  await expect(reviewDialog).toBeVisible();
  await expect(reviewDialog).toContainText('Фикстура Тенты · 2 000 ₽');
  await expect(reviewDialog.getByLabel(/Поступило, ₽/)).toBeFocused();
  await page.screenshot({ path: info.outputPath('bank-review-window.png') });
  await reviewDialog.getByRole('button', { name: 'Сохранить сверку', exact: true }).click();
  await expect(reviewDialog.getByRole('alert')).toContainText('Проверьте выписку получателя');
  await reviewDialog.getByRole('button', { name: 'Отмена', exact: true }).click();
  await expect(reviewDialog).toHaveCount(0);
  await expect(received).toBeFocused();

  const queries = [];
  page.on('request', (request) => { if (request.url().includes(journalPath)) queries.push(new URL(request.url()).searchParams.get('search')); });
  await cards.nth(0).getByRole('button', { name: 'В журнале', exact: true }).click();
  await expect(page).toHaveURL(/[?&]tab=payments/);
  await expect(page.locator('.payments-panel')).toBeVisible();
  await expect(page.locator('.attention-item').first()).toBeHidden();
  await expect(page.getByLabel('Поиск платежей', { exact: true })).toHaveValue('26710');
  await expect.poll(() => queries.at(-1)).toBe('26710');

  await page.getByRole('tab', { name: 'Настройки' }).click();
  await expect(page).toHaveURL(/[?&]tab=settings/);
  await expect(page.locator('.tbank-side')).toBeVisible();
  await expect(page.locator('.payments-panel')).toBeHidden();

  await page.reload();
  await expect(page.getByRole('tab', { name: 'Настройки' })).toHaveAttribute('aria-selected', 'true');
  await expect(page.locator('.tbank-side')).toBeVisible();

  await page.getByRole('tab', { name: 'Итоги' }).click();
  await expect(page.locator('.metric-grid')).toBeVisible();
  await page.getByRole('tab', { name: /Решить/ }).click();
  await expect(page).not.toHaveURL(/tab=/);
  await expect(page.locator('.attention-item')).toHaveCount(3);
});

test('an open check that «Решить» could not list stays on the page', async ({ page, fixture }) => {
  fixture.api.set('GET /api/admin/payments/attention', (route) => route.fulfill({ status: 503, json: { message: 'Список временно недоступен' } }));
  await page.goto('/admin/bank-payments');

  await expect(page.locator('.bank-attention [role="alert"]')).toBeVisible();
  const fallback = page.locator('app-specialist-payment-reviews .specialist-reviews');
  await expect(fallback.locator('.review-card')).toHaveCount(2);
  await expect(fallback.getByRole('button', { name: 'Деньги поступили', exact: true })).toHaveCount(2);
});

test('on a phone the monthly summary cards fit the screen', async ({ page, fixture }) => {
  fixture.api.set('GET /api/admin/payments/manual-recipients/monthly-summary', (route) => route.fulfill({ json: {
    ...responses.ManualPaymentRecipientMonthlySummaryResponseOutput, month: '2026-11', totalRecipients: 1, totalPayments: 45,
    totalAmountKopecks: 5315000, items: [{ ...responses.ManualPaymentRecipientMonthlySummaryItemOutput,
      manualRecipientName: 'Фикстура с длинным именем получателя', paymentCount: 45, amountKopecks: 5315000 }] } }));
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/admin/bank-payments?tab=totals');

  const card = page.locator('.recipient-summary-table tbody tr').first();
  await expect(card).toBeVisible();
  const box = await card.boundingBox();
  expect(box.x).toBeGreaterThanOrEqual(0);
  expect(box.x + box.width, 'the card must end inside a 390px screen').toBeLessThanOrEqual(390);
});
