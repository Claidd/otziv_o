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
  await expect(page.locator('.totals-stats')).toBeHidden();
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

test('the journal is short rows; a row opens the card of the payment with its receipt and its actions', async ({ page }, info) => {
  await page.goto('/admin/bank-payments?tab=payments');
  const panel = page.locator('#bank-panel-payments');
  const rows = panel.locator('.pay-rows .pay-row');
  await expect(rows).toHaveCount(5);
  await expect(panel.locator('table')).toHaveCount(0);

  const rowOf = (company) => rows.filter({ hasText: company });
  // A row says whose money, how much, in what state, by what way — by name, not by a number.
  await expect(rowOf('Фикстура Окна')).toContainText(/3\s500 ₽/);
  await expect(rowOf('Фикстура Окна').locator('.pay-row-status')).toHaveText('Оплачен');
  await expect(rowOf('Фикстура Окна')).toContainText('заказ №28011 · СБП · оплачен');
  await expect(rowOf('Фикстура Ремонт').locator('.pay-row-status')).toHaveText('Клиент сообщил об оплате');
  await expect(rowOf('Фикстура Ремонт')).toContainText('Перевод на карту → Фикстура А.');
  // A payment under an open check reads by the check: this one was disputed by its recipient.
  await expect(rowOf('Фикстура Тенты').locator('.pay-row-status')).toHaveText('Получатель оспорил оплату');
  await expect(rowOf('Фикстура Счастье').locator('.pay-row-status')).toHaveText('Идёт проверка 24 часа');
  await expect(rowOf('Фикстура Квадраты').locator('.pay-row-status')).toHaveText('Создан');
  await expect(panel).not.toContainText(/получатель №|Платёж №|PaymentId не получен/);

  await expect(panel).not.toContainText(/Чек ожидает|Чек отмечен|Ручные чеки на контроле|ожидает отметки/);
  // Transfers the client has not paid yet are named for what they are; nothing in them waits for a reconciliation.
  const awaited = panel.locator('.manual-alert-panel');
  await expect(awaited).toHaveCount(1);
  await expect(awaited).toContainText('Переводы на карту ещё не оплачены: 3');
  await expect(awaited).toContainText('Решать здесь нечего');
  await expect(panel).not.toContainText(/на сверку|ожидает подтверждения менеджером/);

  // Nothing leaves its box: rows, their parts and the filters of the single filter row.
  const spills = () => panel.evaluate((root) => {
    const wider = (element) => element.scrollWidth > element.clientWidth + 1;
    const inside = (element, container) => {
      const box = element.getBoundingClientRect();
      const frame = container.getBoundingClientRect();
      return box.left >= frame.left - 1 && box.right <= frame.right + 1;
    };
    const found = [];
    for (const row of root.querySelectorAll('.pay-rows .pay-row')) {
      if (wider(row)) found.push(`row ${row.textContent.trim().slice(0, 30)}`);
      for (const part of row.querySelectorAll('.pay-row-title, .pay-row-amount, .pay-row-status, .pay-row-facts')) {
        if (!inside(part, row)) found.push(`row part ${part.className}`);
      }
    }
    const filters = root.querySelector('.pay-filters');
    for (const filter of filters.children) {
      if (!inside(filter, filters)) found.push(`filter ${filter.className}`);
    }
    const boxes = Array.from(filters.children).map((filter) => filter.getBoundingClientRect());
    boxes.forEach((box, index) => boxes.slice(index + 1).forEach((other) => {
      const overlap = box.left < other.right - 1 && other.left < box.right - 1 && box.top < other.bottom - 1 && other.top < box.bottom - 1;
      if (overlap) found.push('filters overlap');
    }));
    const card = root.querySelector('.pay-card');
    if (card) {
      for (const part of card.querySelectorAll('.pay-card-actions > *, .pay-card-block, .pay-card-head > *')) {
        if (!inside(part, card)) found.push(`card part ${part.className}`);
      }
      if (wider(card.querySelector('.pay-card-body'))) found.push('card body scrolls sideways');
    }
    return found;
  });
  expect(await spills(), 'rows and filters must stay inside their boxes').toEqual([]);
  await page.screenshot({ path: info.outputPath('bank-journal-rows-desktop.png'), fullPage: true });

  // The card: opened by the row, beside the list on a wide screen; the focus stays on the row there.
  await rowOf('Фикстура Ремонт').click();
  const card = panel.locator('.pay-card');
  await expect(card).toBeVisible();
  await expect(rowOf('Фикстура Ремонт')).toBeFocused();
  await expect(card).not.toHaveAttribute('aria-modal', 'true');
  await expect(card.locator('#pay-card-title')).toHaveText('Фикстура Ремонт');
  await expect(card.locator('.pay-card-sum')).toContainText(/1\s200 ₽/);
  await expect(card.locator('.pay-card-route')).toHaveText('Перевод на карту → Фикстура А.');
  await expect(card.locator('.receipt-line')).toHaveText(/Клиент прислал файл в чат: \d\d\.\d\d \d\d:\d\d · WhatsApp/);
  await expect(card.getByRole('button', { name: /Сверить поступление/ })).toBeVisible();
  await expect(card.getByRole('button', { name: /^(Чек|Без чека)$/ })).toHaveCount(0);
  await expect(rowOf('Фикстура Ремонт')).toHaveAttribute('aria-expanded', 'true');
  const rowBox = await rowOf('Фикстура Окна').boundingBox();
  const cardBox = await card.boundingBox();
  expect(cardBox.x, 'on a wide screen the card stands to the right of the list').toBeGreaterThanOrEqual(rowBox.x + rowBox.width - 1);
  expect(await spills(), 'the card must keep its parts inside').toEqual([]);
  await page.screenshot({ path: info.outputPath('bank-journal-card-desktop.png'), fullPage: true });

  // Another row switches the card; a bank payment names the e-mail the bank sends the receipt to.
  await rowOf('Фикстура Окна').click();
  await expect(card.locator('#pay-card-title')).toHaveText('Фикстура Окна');
  await expect(card.locator('.receipt-line')).toHaveText(/Чек клиенту отправляет банк: fixture-client@example\.test/);
  await expect(card.getByRole('button', { name: /Возврат/ })).toBeVisible();
  await rowOf('Фикстура Тенты').click();
  await expect(card.locator('.receipt-line')).toHaveText(/Файлов от клиента в чате нет/);
  await expect(card.locator('.receipt-line')).toHaveClass(/receipt-quiet/);
  await rowOf('Фикстура Счастье').click();
  await expect(card).toContainText('О чеке ничего не известно.');
  await expect(card.locator('.receipt-line')).toHaveCount(0);

  // Escape closes the card and gives the focus back to its row.
  await page.keyboard.press('Escape');
  await expect(card).toHaveCount(0);
  await expect(rowOf('Фикстура Счастье')).toBeFocused();

  // On a phone the card is a sheet from below over the whole width, and nothing scrolls sideways.
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(rows.first()).toBeVisible();
  expect(await spills(), 'the phone rows and filters must stay inside their boxes').toEqual([]);
  await page.screenshot({ path: info.outputPath('bank-journal-rows-phone.png'), fullPage: true });
  await rowOf('Фикстура Ремонт').click();
  await expect(card).toBeVisible();
  // As a sheet the card is a window: it takes the focus and keeps Tab inside.
  await expect(card).toBeFocused();
  await expect(card).toHaveAttribute('aria-modal', 'true');
  await page.keyboard.press('Shift+Tab');
  expect(await card.evaluate((node) => node.contains(document.activeElement))).toBe(true);
  const sheet = await card.boundingBox();
  expect(sheet.x).toBeLessThanOrEqual(1);
  expect(sheet.width).toBeGreaterThanOrEqual(388);
  expect(Math.round(sheet.y + sheet.height), 'the sheet rests on the bottom edge').toBeGreaterThanOrEqual(843);
  expect(sheet.y, 'the sheet leaves a strip of the page above it').toBeGreaterThan(0);
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow, 'the phone layout must not scroll sideways').toBeLessThanOrEqual(0);
  expect(await spills(), 'the sheet must keep its parts inside').toEqual([]);
  await page.screenshot({ path: info.outputPath('bank-journal-card-phone.png') });
  await card.getByRole('button', { name: 'Закрыть карточку платежа' }).click();
  await expect(card).toHaveCount(0);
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
  await expect(page.locator('.totals-stats')).toBeVisible();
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

test('«Итоги»: figures of the journal open their payments, the month reads by recipient with a total', async ({ page, fixture }, info) => {
  const item = (patch) => ({ ...responses.ManualPaymentRecipientMonthlySummaryItemOutput, accountingRecipientLabel: null,
    attributionKnown: true, manualPaymentTaskTargetKind: null, ...patch });
  fixture.api.set('GET /api/admin/payments/manual-recipients/monthly-summary', (route) => route.fulfill({ json: {
    ...responses.ManualPaymentRecipientMonthlySummaryResponseOutput, month: '2026-11', totalRecipients: 3, totalPayments: 58,
    totalAmountKopecks: 7215000, items: [
      item({ accountingRecipientKey: 'OWNER', manualRecipientName: 'Фикстура Владелец', accountingDestinationKind: 'OWNER',
        accountingRecipientType: 'OWNER', paymentCount: 45, amountKopecks: 5315000, firstConfirmedAt: '2026-11-03T10:00:00',
        lastConfirmedAt: '2026-11-28T18:30:00' }),
      item({ accountingRecipientKey: 'PROFILE:7', manualRecipientName: 'Фикстура с очень длинным именем получателя перевода',
        accountingDestinationKind: 'CONTRACTOR_PROFILE', accountingRecipientType: 'SPECIALIST', paymentCount: 12,
        amountKopecks: 1800000, firstConfirmedAt: '2026-11-05T10:00:00', lastConfirmedAt: '2026-11-05T19:00:00' }),
      item({ accountingRecipientKey: 'UNKNOWN', manualRecipientName: 'Получатель не определён', attributionKnown: false,
        accountingDestinationKind: 'UNKNOWN', accountingRecipientType: null, paymentCount: 1, amountKopecks: 100000,
        firstConfirmedAt: null, lastConfirmedAt: null })
    ] } }));
  fixture.api.set(`GET ${journalPath}`, (route) => route.fulfill({ json: { ...journal([contractorRow, bankRow]),
    summary: { ...responses.AdminPaymentLinkSummaryResponseOutput, totalElements: 2, paid: 12, active: 7, manualPending: 3,
      rejected: 1, refunded: 2, confirmed: 10, notificationsSent: 9, notificationErrors: 1 } } }));
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/admin/bank-payments?tab=totals');

  const panel = page.locator('#bank-panel-totals');
  const stats = panel.locator('.totals-stats .totals-stat');
  await expect(stats).toHaveCount(5);
  await expect(stats.locator('strong')).toHaveText(['12', '7', '1', '2', '9 из 10']);
  await expect(stats.locator('span')).toHaveText(['Оплачено', 'Ждут оплаты', 'Ошибки', 'Возвраты и отмены', 'Клиенту сообщено об оплате']);
  await expect(stats.nth(1).locator('small')).toHaveText('переводом на карту: 3');
  await expect(stats.nth(4).locator('small')).toHaveText('не дошло: 1');

  await expect(panel.getByRole('heading', { name: 'Переводы на карту за ноябрь 2026' })).toBeVisible();
  const recipients = panel.locator('.totals-recipient');
  await expect(recipients).toHaveCount(3);
  await expect(recipients.nth(0)).toContainText('Фикстура Владелец');
  await expect(recipients.nth(0).locator('small')).toHaveText('владелец · с 03.11 по 28.11');
  await expect(recipients.nth(0).locator('.totals-recipient-count')).toHaveText('45 оплат');
  await expect(recipients.nth(0).locator('.totals-recipient-sum')).toContainText('53 150');
  await expect(recipients.nth(1).locator('small')).toHaveText('специалист · 05.11');
  await expect(recipients.nth(2).locator('small')).toHaveText('получатель не записан');
  await expect(panel.locator('.totals-total')).toContainText('58 оплат');
  await expect(panel.locator('.totals-total')).toContainText('72 150');
  await expect(panel.locator('.totals-heading p').nth(1)).toContainText('72 150 руб. Суммы до возвратов.');
  await expect(panel).not.toContainText('PROFILE');
  await expect(panel.locator('table')).toHaveCount(0);

  // Nothing leaves its box, the figures do not overlap, and the sums stand in one column.
  const spills = () => panel.evaluate((root) => {
    const inside = (element, container) => {
      const box = element.getBoundingClientRect();
      const frame = container.getBoundingClientRect();
      return box.left >= frame.left - 1 && box.right <= frame.right + 1 && box.width > 0;
    };
    const found = [];
    for (const block of root.querySelectorAll('.totals-block')) {
      if (block.scrollWidth > block.clientWidth + 1) found.push('a block scrolls sideways');
      for (const part of block.querySelectorAll('.totals-head > *, .totals-stat, .totals-stat > *, .totals-recipient > *, .totals-total > *')) {
        if (!inside(part, block)) found.push(`part ${part.className || part.tagName}: ${part.textContent.trim().slice(0, 24)}`);
      }
    }
    const boxes = Array.from(root.querySelectorAll('.totals-stat, .totals-head > *')).map((element) => element.getBoundingClientRect());
    boxes.forEach((box, index) => boxes.slice(index + 1).forEach((other) => {
      const overlap = box.left < other.right - 1 && other.left < box.right - 1 && box.top < other.bottom - 1 && other.top < box.bottom - 1;
      if (overlap) found.push('parts overlap');
    }));
    // A control must hold what it shows: the month picker once ran under the button beside it.
    for (const control of root.querySelectorAll('.totals-month, .totals-stat, .totals-head .totals-button')) {
      if (control.scrollWidth > control.clientWidth + 1) found.push(`a control spills: ${control.className}`);
    }
    // The figures of a strip start at one distance from the edge of their tiles.
    const insets = Array.from(root.querySelectorAll('.totals-stat')).map((tile) =>
      Math.round(tile.querySelector('strong').getBoundingClientRect().left - tile.getBoundingClientRect().left));
    if (new Set(insets).size > 1) found.push(`figures start at ${insets.join(', ')}`);
    const rights = Array.from(root.querySelectorAll('.totals-recipient-sum')).map((element) => Math.round(element.getBoundingClientRect().right));
    if (new Set(rights).size > 1) found.push(`sums end at ${rights.join(', ')}`);
    return found;
  });
  expect(await spills(), 'the totals must stay inside their boxes').toEqual([]);
  await page.screenshot({ path: info.outputPath('bank-totals-desktop.png'), fullPage: true });

  // A figure is a way into the journal: «Ждут оплаты» opens the payments that wait.
  const statuses = [];
  page.on('request', (request) => { if (request.url().includes(journalPath)) statuses.push(new URL(request.url()).searchParams.get('status')); });
  await stats.nth(1).click();
  await expect(page).toHaveURL(/[?&]tab=payments/);
  await expect(page.locator('.payments-panel')).toBeVisible();
  await expect(page.getByLabel('Статус платежей', { exact: true }).locator('option:checked')).toHaveText('Активные');
  await expect.poll(() => statuses.at(-1)).toBe('active');

  // The status filter of the journal does not narrow the figures; a search does, and the head says so.
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('tab', { name: 'Итоги' }).click();
  await expect(stats.locator('strong')).toHaveText(['12', '7', '1', '2', '9 из 10']);
  await expect(panel.getByRole('button', { name: 'Без фильтров' })).toHaveCount(0);
  await page.getByRole('tab', { name: 'Платежи' }).click();
  await page.getByLabel('Поиск платежей', { exact: true }).fill('26710');
  await page.getByRole('tab', { name: 'Итоги' }).click();
  await expect(panel.locator('.totals-heading p').first()).toContainText('Текущие платежи · поиск «26710»');
  await expect(stats).toHaveCount(5);
  await expect(panel.getByRole('button', { name: 'Без фильтров' })).toBeVisible();
  await expect(recipients.first()).toBeVisible();
  const row = await recipients.nth(1).boundingBox();
  expect(row.x).toBeGreaterThanOrEqual(0);
  expect(row.x + row.width, 'a recipient row must end inside a 390px screen').toBeLessThanOrEqual(390);
  expect(await spills(), 'the phone totals must stay inside their boxes').toEqual([]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth), 'the phone page must not scroll sideways').toBeLessThanOrEqual(390);
  await page.screenshot({ path: info.outputPath('bank-totals-phone.png'), fullPage: true });

  await panel.getByRole('button', { name: 'Без фильтров' }).click();
  await expect(panel.getByRole('button', { name: 'Без фильтров' })).toHaveCount(0);
  await expect(panel.locator('.totals-heading p').first()).toHaveText('Текущие платежи. Нажмите на число, чтобы открыть эти платежи.');
  await expect.poll(() => statuses.at(-1)).toBe('all');
});
