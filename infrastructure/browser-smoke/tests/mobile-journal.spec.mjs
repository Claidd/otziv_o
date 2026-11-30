import { readFile } from 'node:fs/promises';
import { test, expect, deferred } from './fixtures.mjs';

const responses = JSON.parse(await readFile(new URL('../../../contracts/fixtures/client-api-current.json', import.meta.url), 'utf8')).responses;
const journalPath = '/api/admin/payments/tbank-links';

function journal(names, page = 0) {
  return { ...responses.AdminPaymentLinksPageResponseOutput, page, size: 10, totalPages: 4, totalElements: 33, source: 'LIVE',
    items: names.map((name, index) => ({ ...responses.AdminPaymentLinkResponseOutput,
      id: 701 + index + page * 10, companyTitle: name, paymentMethod: 'BANK_FORM', status: 'NEW',
      // Deliberately opposite chronological order: the client must preserve the
      // server page even when these dates would produce a different local sort.
      createdAt: index === 0 ? '2026-09-08T12:00:00' : '2026-09-07T12:00:00',
      lastError: null, publicUrl: null, paymentUrl: null })),
    summary: { ...responses.AdminPaymentLinkSummaryResponseOutput, totalElements: 33 } };
}

test.beforeEach(({ fixture }) => {
  fixture.roles = ['ADMIN'];
  fixture.completeMobileLogin = true;
  fixture.api.set('POST /api/manager-activity', (route) => route.fulfill({ status: 204 }));
  fixture.api.set('GET /api/admin/payments/tbank-status', (route) => route.fulfill({ json: {
    ...responses.TbankPaymentStatusResponseOutput, runtimeMode: 'TEST', publicBaseUrl: 'https://fixture.example.test' } }));
  fixture.api.set('GET /api/admin/payments/bank-profiles', (route) => route.fulfill({ json: { profiles: [], managers: [] } }));
  fixture.api.set('GET /api/admin/payments/tbank-profiles', (route) => route.fulfill({ json: { profiles: [], managers: [] } }));
  fixture.api.set('GET /api/admin/payments/manual-tasks', (route) => route.fulfill({ json: [] }));
  fixture.api.set('GET /api/admin/payments/tbank-runtime-settings', (route) => route.fulfill({ json: {
    ...responses.TbankRuntimeSettingsResponseOutput, runtimeMode: 'TEST', paymentPageMode: 'BANK_ONLY' } }));
  fixture.api.set('GET /api/admin/payments/manual-recipients/monthly-summary', (route) => route.fulfill({ json: {
    ...responses.ManualPaymentRecipientMonthlySummaryResponseOutput, month: '2026-09', items: [] } }));
  fixture.api.set('GET /api/personal-reminders', (route) => route.fulfill({ json: [] }));
  fixture.api.set('GET /api/admin/payments/attention', (route) => route.fulfill({ json: {
    ...responses.BankAttentionResponseOutput, items: [], autoConfirming: [], truncated: false, checkedAt: '2026-09-08T12:00:00' } }));
  fixture.api.set('GET /api/admin/payments/specialist-reviews', (route) => route.fulfill({ json: [] }));
  fixture.api.set('GET /api/manager-report-review/access-state', (route) => route.fulfill({ json: {
    pending: false, restricted: false, questionCount: 0, answeredQuestionCount: 0 } }));
});

async function openJournal(page, fixture) {
  // Exercise the shipped mobile AuthService, PKCE and callback against a local
  // synthetic issuer. No injected tokens, Angular hooks or native storage shim.
  await page.goto('/login?target=%2Ftabs%2Ftbank');
  await expect(page).toHaveURL(/\/tabs\/tbank$/);
  expect(fixture.tokenGrants).toContain('authorization_code');
  // The page opens on «Решить»; the journal is the second section.
  await expect(page.locator('app-tbank-page .bank-attention')).toBeVisible();
  await page.locator('app-tbank-page').getByRole('button', { name: 'платежи', exact: true }).click();
  await expect(page.locator('app-tbank-page .pay-row-title')).toHaveText(['Initial mobile journal']);
}

test('mobile journal sorting cancels a pending page, requests server order and ignores the old page', async ({ page, fixture }) => {
  const release = deferred();
  const queries = [];
  fixture.api.set(`GET ${journalPath}`, async (route) => {
    const query = Object.fromEntries(new URL(route.request().url()).searchParams);
    queries.push(query);
    if (query.page === '1') {
      await release.promise;
      return route.fulfill({ json: journal(['Stale mobile page'], 1) }).catch(() => {});
    }
    return route.fulfill({ json: journal(query.sortDirection === 'asc'
      ? ['Server first mobile payment', 'Server second mobile payment'] : ['Initial mobile journal']) });
  });
  try {
    await openJournal(page, fixture);
    const panel = page.locator('app-tbank-page');
    const aborted = page.waitForEvent('requestfailed', (request) => request.url().includes(journalPath)
      && new URL(request.url()).searchParams.get('page') === '1');
    await panel.getByRole('button', { name: 'Следующая страница', exact: true }).click();
    await expect.poll(() => queries.some((query) => query.page === '1')).toBe(true);
    await expect(panel.getByText('Загружаем платежи', { exact: true })).toBeVisible();
    await panel.getByRole('button', { name: 'Показать сначала старые платежи', exact: true }).click();
    await aborted;
    await expect(panel.locator('.pay-row-title')).toHaveText(['Server first mobile payment', 'Server second mobile payment']);
    release.resolve();
    expect(queries.at(-1)).toMatchObject({ page: '0', sortDirection: 'asc', source: 'LIVE' });
    await expect(panel.getByRole('region', { name: 'Пагинация', exact: true })).toContainText('1 / 4');
    await expect(panel.getByRole('button', { name: 'платежи', exact: true })).toContainText('2/33');
    await expect(panel.getByRole('button', { name: 'Следующая страница', exact: true })).toBeEnabled();
    await expect(panel.getByText('Stale mobile page', { exact: true })).toHaveCount(0);
    await expect(panel.getByText('Загружаем платежи', { exact: true })).toHaveCount(0);
  } finally { release.resolve(); }
});

test('mobile journal accepts the latest status while a previous status read is loading', async ({ page, fixture }) => {
  const release = deferred();
  const queries = [];
  fixture.api.set(`GET ${journalPath}`, async (route) => {
    const query = Object.fromEntries(new URL(route.request().url()).searchParams);
    queries.push(query);
    if (query.status === 'paid') {
      await release.promise;
      return route.fulfill({ status: 503, json: { message: 'Stale mobile paid failure' } }).catch(() => {});
    }
    return route.fulfill({ json: journal(query.status === 'failed' ? ['Current mobile failed journal'] : ['Initial mobile journal']) });
  });
  try {
    await openJournal(page, fixture);
    const panel = page.locator('app-tbank-page');
    const statuses = panel.getByRole('region', { name: 'Статусы платежей', exact: true });
    const aborted = page.waitForEvent('requestfailed', (request) => request.url().includes(journalPath)
      && new URL(request.url()).searchParams.get('status') === 'paid');
    await statuses.getByRole('button', { name: 'Оплачены', exact: true }).click();
    await expect.poll(() => queries.some((query) => query.status === 'paid')).toBe(true);
    await statuses.getByRole('button', { name: 'Ошибки', exact: true }).click();
    await aborted;
    await expect(panel.locator('.pay-row-title')).toHaveText(['Current mobile failed journal']);
    release.resolve();
    expect(queries.at(-1)).toMatchObject({ page: '0', status: 'failed', source: 'LIVE', sortDirection: 'desc' });
    await expect(statuses.getByRole('button', { name: 'Ошибки', exact: true })).toHaveClass(/active/);
    await expect(panel.getByRole('region', { name: 'Пагинация', exact: true })).toContainText('1 / 4');
    await expect(panel.getByRole('button', { name: 'платежи', exact: true })).toContainText('1/33');
    await expect(panel.getByText('Stale mobile paid failure', { exact: true })).toHaveCount(0);
    await expect(panel.getByText('Загружаем платежи', { exact: true })).toHaveCount(0);
  } finally { release.resolve(); }
});

// ---- The redesigned page: four sections, cards with buttons, short rows with a payment sheet, «Итоги» -------------

const hours = (count) => {
  const moment = new Date(Date.now() + count * 3_600_000 - 5 * 60_000);
  return new Date(moment.getTime() - moment.getTimezoneOffset() * 60_000).toISOString().slice(0, 19);
};
const row = (patch) => ({ ...responses.AdminPaymentLinkResponseOutput, archived: false, lastError: null, publicUrl: null,
  paymentUrl: null, manualPaymentUrl: null, tbankPaymentId: null, initiatedAt: null, paidAt: null, manualConfirmedAt: null,
  confirmedAmountKopecks: 0, manualConfirmedBy: null, ...patch });
const contractorRow = row({ id: 8327, orderId: 27474, companyTitle: 'Фикстура Ремонт', status: 'MANUAL_REPORTED', amount: 1200,
  amountKopecks: 120000, paymentMethod: 'MANUAL_MOBILE_BANK', manualPaymentType: 'MOBILE_BANK',
  manualSource: 'CONTRACTOR_PAYMENT_PROFILE', manualRecipientName: 'Фикстура А.', manualPhone: '+79990000701',
  receiptStatus: 'PENDING', receipt: { kind: 'CLIENT_FILE', email: null, fileAt: hours(-25), platform: 'WHATSAPP' } });
const disputedRow = row({ id: 8644, orderId: 21129, companyTitle: 'Фикстура Тенты с очень длинным названием компании', status: 'CONFIRMED',
  amount: 2000, amountKopecks: 200000, paymentMethod: 'MANUAL_MOBILE_BANK', manualPaymentType: 'MOBILE_BANK',
  manualSource: 'PAYMENT_PROFILE', manualRecipientName: 'Фикстура В.', paidAt: hours(-30), receiptStatus: 'PENDING',
  receipt: { kind: 'CLIENT_NO_FILE', email: null, fileAt: null, platform: null } });
const ownerRow = row({ id: 8800, orderId: 26710, companyTitle: 'Фикстура Квадраты', status: 'CREATED', amount: 1800,
  amountKopecks: 180000, paymentMethod: 'BANK_FORM', receiptStatus: null, receipt: null });
const bankRow = row({ id: 9402, orderId: 28011, companyTitle: 'Фикстура Окна', status: 'CONFIRMED', amount: 3500,
  amountKopecks: 350000, paymentMethod: 'SBP_QR', payerEmail: 'fixture-client@example.test', paidAt: hours(-3),
  receiptStatus: null, receipt: { kind: 'BANK_EMAIL', email: 'fixture-client@example.test', fileAt: null, platform: null } });
const entry = (patch) => ({ ...responses.BankAttentionItemResponseOutput, orderStatus: 'Выставлен счёт', approvalId: null,
  reviewId: null, deadlineAt: null, ...patch });
const disputedReview = { ...responses.SpecialistManualPaymentReviewResponseOutput, id: 119, orderId: 21129, paymentLinkId: 8644,
  amountKopecks: 200000, recipientUserId: 22, status: 'DISPUTED', requestedAt: hours(-30), notifiedAt: hours(-30),
  deadlineAt: hours(-6), creditedAt: hours(-30), lastError: null, retryNotificationAllowed: false };

/** A sheet slides in; a screenshot is taken when it stands still. */
async function settled(sheet) {
  let last = null;
  await expect.poll(async () => {
    const box = await sheet.boundingBox();
    const same = last !== null && box !== null && Math.abs(box.y - last) < 0.5;
    last = box?.y ?? null;
    return same;
  }, { intervals: [150] }).toBe(true);
}

test('the app «Банк»: decisions with their buttons, short rows with a payment sheet, figures that open their payments', async ({ page, fixture }, info) => {
  const rows = [contractorRow, disputedRow, ownerRow, bankRow];
  const queries = [];
  fixture.api.set(`GET ${journalPath}`, (route) => {
    queries.push(Object.fromEntries(new URL(route.request().url()).searchParams));
    return route.fulfill({ json: { ...responses.AdminPaymentLinksPageResponseOutput, page: 0, size: 10, totalPages: 1,
      totalElements: rows.length, source: 'LIVE', items: rows, summary: { ...responses.AdminPaymentLinkSummaryResponseOutput,
        totalElements: rows.length, paid: 12, active: 7, manualPending: 3, rejected: 1, refunded: 2, confirmed: 10,
        notificationsSent: 9, notificationErrors: 1 } } });
  });
  fixture.api.set('GET /api/admin/payments/attention', (route) => route.fulfill({ json: {
    ...responses.BankAttentionResponseOutput, truncated: false, checkedAt: hours(0),
    items: [
      entry({ kind: 'OWNER_APPROVAL', title: 'Запрос владельцу: подтвердить поступление',
        detail: 'Менеджер сообщил о переводе владельцу. Подтвердите поступление в Telegram или отклоните запрос.',
        orderId: 26710, companyTitle: 'Фикстура Квадраты', orderStatus: 'Напоминание', paymentLinkId: 8800, approvalId: 45,
        amountKopecks: 180000, since: hours(-24 * 14), link: ownerRow }),
      entry({ kind: 'SPECIALIST_REVIEW', title: 'Получатель оспорил ручную оплату',
        detail: 'Сверьте выписку получателя и решите, было ли поступление.', orderId: 21129, companyTitle: disputedRow.companyTitle,
        paymentLinkId: 8644, reviewId: 119, amountKopecks: 200000, since: hours(-30), deadlineAt: hours(-6), link: disputedRow }),
      entry({ kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате',
        detail: 'Сверьте поступление с выпиской получателя и отметьте оплату или отсутствие перевода.', orderId: 27474,
        companyTitle: 'Фикстура Ремонт', paymentLinkId: 8327, amountKopecks: 120000, since: hours(-26), link: contractorRow })
    ],
    autoConfirming: [
      entry({ kind: 'AUTO_CONFIRMING', title: 'Оплата отмечена', detail: '', orderId: 27987, companyTitle: 'Фикстура Счастье',
        orderStatus: 'Оплачено', paymentLinkId: 9381, reviewId: 300, amountKopecks: 100000, since: hours(-20), deadlineAt: hours(4) })
    ] } }));
  fixture.api.set('GET /api/admin/payments/specialist-reviews', (route) => route.fulfill({ json: [disputedReview] }));
  fixture.api.set('GET /api/admin/payments/manual-recipients/monthly-summary', (route) => route.fulfill({ json: {
    ...responses.ManualPaymentRecipientMonthlySummaryResponseOutput, month: '2026-11', totalRecipients: 2, totalPayments: 57,
    totalAmountKopecks: 7115000, items: [
      { ...responses.ManualPaymentRecipientMonthlySummaryItemOutput, accountingRecipientKey: 'OWNER', accountingRecipientLabel: null,
        manualRecipientName: 'Фикстура Владелец', accountingDestinationKind: 'OWNER', accountingRecipientType: 'OWNER',
        attributionKnown: true, manualPaymentTaskTargetKind: null, paymentCount: 45, amountKopecks: 5315000,
        firstConfirmedAt: '2026-11-03T10:00:00', lastConfirmedAt: '2026-11-28T18:30:00' },
      { ...responses.ManualPaymentRecipientMonthlySummaryItemOutput, accountingRecipientKey: 'PROFILE:7', accountingRecipientLabel: null,
        manualRecipientName: 'Фикстура с очень длинным именем получателя перевода', accountingDestinationKind: 'CONTRACTOR_PROFILE',
        accountingRecipientType: 'SPECIALIST', attributionKnown: true, manualPaymentTaskTargetKind: null, paymentCount: 12,
        amountKopecks: 1800000, firstConfirmedAt: '2026-11-05T10:00:00', lastConfirmedAt: '2026-11-05T19:00:00' }
    ] } }));

  await page.goto('/login?target=%2Ftabs%2Ftbank');
  await expect(page).toHaveURL(/\/tabs\/tbank$/);
  const panel = page.locator('app-tbank-page');
  const sections = panel.getByRole('region', { name: 'Разделы банка', exact: true });
  await expect(sections.getByRole('button')).toHaveCount(4);
  await expect(sections.getByRole('button', { name: 'решить', exact: true })).toHaveClass(/active/);

  // «Решить»: whose money and how much first, the way and the receipt, and the buttons of the journal row.
  const cards = panel.locator('.attention-item');
  await expect(cards).toHaveCount(3);
  await expect(cards.nth(0).locator('.attention-head strong')).toHaveText(/Фикстура Квадраты · 1\s800 ₽/);
  await expect(cards.nth(0).getByRole('button')).toHaveText(['В журнале']);
  await expect(cards.nth(1).getByRole('button')).toHaveText(['Деньги поступили', 'Платежа нет', 'В журнале']);
  await expect(cards.nth(1).locator('.attention-receipt')).toHaveText(/Файлов от клиента в чате нет/);
  await expect(cards.nth(2).getByRole('button')).toHaveText(['Сверить поступление', 'Платежа нет', 'В журнале']);
  await expect(cards.nth(2).locator('.attention-route')).toHaveText(/Перевод по телефону → Фикстура А\./);
  await expect(cards.nth(2).locator('.attention-receipt')).toHaveText(/Клиент прислал файл в чат/);
  await expect(panel.locator('.bank-attention')).not.toContainText('получатель №');
  // The disputed check is on its card; the block of checks below lists nothing twice.
  await expect(panel.locator('app-specialist-payment-reviews .review-card')).toHaveCount(0);
  await expect(panel.locator('.auto-summary')).toContainText('Подтвердятся сами: 1 оплата');

  // Nothing leaves the screen, and every button is a comfortable touch target.
  const spills = () => panel.evaluate((root) => {
    const found = [];
    const width = document.documentElement.clientWidth;
    for (const element of root.querySelectorAll('.attention-item, .attention-action, .pay-row, .pay-row > *, .totals-block, .totals-stat, .totals-recipient > *, .totals-total > *, .totals-month, .totals-button')) {
      const box = element.getBoundingClientRect();
      if (box.width === 0) continue;
      if (box.left < -1 || box.right > width + 1) found.push(`outside the screen: ${element.className}`);
      if (element.scrollWidth > element.clientWidth + 1 && !element.classList.contains('pay-row-title')) found.push(`spills: ${element.className}`);
    }
    for (const button of root.querySelectorAll('.attention-action, .pay-row, .totals-stat, .totals-button')) {
      const box = button.getBoundingClientRect();
      if (box.width > 0 && box.height < 40) found.push(`low touch target ${Math.round(box.height)}px: ${button.textContent.trim().slice(0, 20)}`);
    }
    return found;
  });
  expect(await spills(), 'the cards of «Решить» must fit the phone').toEqual([]);
  await page.screenshot({ path: info.outputPath('app-bank-inbox.png') });

  // A card opens the very window of the journal row.
  await cards.nth(2).getByRole('button', { name: 'Сверить поступление', exact: true }).click();
  const audit = page.locator('.tbank-audit-sheet-body');
  await expect(audit.getByRole('heading', { name: 'Сверить поступление' })).toBeVisible();
  await expect(audit).toContainText('Заказ №27474');
  await audit.getByRole('button', { name: 'Отмена', exact: true }).click();
  await expect(audit).toHaveCount(0);
  await cards.nth(1).getByRole('button', { name: 'Деньги поступили', exact: true }).click();
  const reviewSheet = page.locator('.bank-review-sheet-body');
  await expect(reviewSheet.getByRole('heading', { name: 'Подтвердить поступление' })).toBeVisible();
  await expect(reviewSheet.locator('.sheet-note')).toHaveText(/Фикстура Тенты.* · 2\s000 ₽/);
  await settled(reviewSheet);
  await page.screenshot({ path: info.outputPath('app-bank-review-sheet.png') });
  await reviewSheet.getByRole('button', { name: 'Сохранить сверку', exact: true }).click();
  await expect(reviewSheet.getByRole('alert')).toContainText('Проверьте выписку получателя');
  await reviewSheet.getByRole('button', { name: 'Отмена', exact: true }).click();
  await expect(reviewSheet).toHaveCount(0);

  // «В журнале» opens «Платежи» on the order.
  await cards.nth(0).getByRole('button', { name: 'В журнале', exact: true }).click();
  await expect(sections.getByRole('button', { name: 'платежи', exact: true })).toHaveClass(/active/);
  await expect.poll(() => queries.at(-1)?.search).toBe('26710');
  await expect(panel.locator('.bank-attention')).toBeHidden();

  // The journal: short rows; a row opens the sheet with the receipt and the actions.
  const payRows = panel.locator('.pay-row');
  await expect(payRows).toHaveCount(4);
  await expect(payRows.nth(0).locator('.pay-row-status')).toHaveText('Клиент сообщил об оплате');
  await expect(payRows.nth(1).locator('.pay-row-status')).toHaveText('Получатель оспорил оплату');
  await expect(payRows.nth(0).locator('.pay-row-facts')).toHaveText(/заказ №27474 · Перевод на карту → Фикстура А\./);
  await expect(panel.locator('.pay-rows').getByRole('button', { name: /подтвердить|сверить|возврат/i })).toHaveCount(0);
  expect(await spills(), 'the rows of the journal must fit the phone').toEqual([]);
  await page.screenshot({ path: info.outputPath('app-bank-journal.png') });

  await payRows.nth(0).click();
  const sheet = page.locator('.tbank-payment-sheet-body');
  await expect(sheet.getByRole('heading', { name: 'Фикстура Ремонт' })).toBeVisible();
  await expect(sheet.locator('.sheet-note')).toHaveText('Заказ №27474 · счёт №8327');
  await expect(sheet.locator('.pay-card-sum strong')).toHaveText(/1\s200 ₽/);
  await expect(sheet.locator('.receipt-line')).toHaveText(/Клиент прислал файл в чат/);
  await expect(sheet.getByRole('button', { name: /сверить поступление/ })).toBeVisible();
  await expect(sheet.getByRole('button', { name: /платежа нет/ })).toBeVisible();
  await expect(sheet).not.toContainText(/Чек ожидает|без чека/i);
  const sheetSpills = await sheet.evaluate((root) => Array.from(root.querySelectorAll('.payment-card > *, .payment-card footer button'))
    .filter((element) => { const box = element.getBoundingClientRect(); const frame = root.getBoundingClientRect();
      return box.width > 0 && (box.left < frame.left - 1 || box.right > frame.right + 1); })
    .map((element) => element.className || element.tagName));
  expect(sheetSpills, 'the parts of the payment sheet must stay inside it').toEqual([]);
  await settled(sheet);
  await page.screenshot({ path: info.outputPath('app-bank-payment-sheet.png') });
  await sheet.getByRole('button', { name: 'Закрыть карточку платежа' }).click();
  await expect(sheet).toHaveCount(0);

  // «Итоги»: figures of every status; a figure opens its payments.
  await panel.getByRole('button', { name: 'Сбросить фильтры' }).click();
  await sections.getByRole('button', { name: 'итоги', exact: true }).click();
  const stats = panel.locator('.totals-stat');
  await expect(stats.locator('strong')).toHaveText(['12', '7', '1', '2', '9 из 10']);
  await expect(panel.getByRole('heading', { name: 'Переводы на карту за ноябрь 2026' })).toBeVisible();
  const recipients = panel.locator('.totals-recipient');
  await expect(recipients).toHaveCount(2);
  await expect(recipients.nth(0).locator('small')).toHaveText('владелец · с 03.11 по 28.11');
  await expect(recipients.nth(1).locator('small')).toHaveText('специалист · 05.11');
  await expect(panel.locator('.totals-total')).toContainText('57 оплат');
  await expect(panel.locator('.totals-list')).not.toContainText('PROFILE');
  expect(await spills(), 'the totals must fit the phone').toEqual([]);
  await page.screenshot({ path: info.outputPath('app-bank-totals.png') });
  await stats.nth(1).click();
  await expect(sections.getByRole('button', { name: 'платежи', exact: true })).toHaveClass(/active/);
  await expect.poll(() => queries.at(-1)?.status).toBe('active');
  await expect(panel.getByRole('region', { name: 'Статусы платежей', exact: true }).getByRole('button', { name: 'Активные', exact: true }))
    .toHaveClass(/active/);

  // «Настройки»: three parts, no payment tasks.
  await sections.getByRole('button', { name: 'настройки', exact: true }).click();
  const settings = panel.getByRole('region', { name: 'Настройки банка', exact: true });
  await expect(settings.getByRole('button')).toHaveCount(3);
  await expect(settings).not.toContainText('задания');
  await expect(panel.locator('.launch-list')).toBeVisible();
  await settings.getByRole('button', { name: 'менеджеры', exact: true }).click();
  await expect(panel.locator('.manager-profile-list')).toBeVisible();
  expect(fixture.requests.filter((request) => request.includes('/api/admin/payments/manual-tasks'))).toEqual([]);
});
