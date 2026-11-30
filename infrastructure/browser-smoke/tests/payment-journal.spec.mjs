import { readFile } from 'node:fs/promises';
import { test, expect, deferred } from './fixtures.mjs';

const responses = JSON.parse(await readFile(new URL('../../../contracts/fixtures/client-api-current.json', import.meta.url), 'utf8')).responses;
const journalPath = '/api/admin/payments/tbank-links';

function journal(name, page = 0, source = 'LIVE') {
  return { ...responses.AdminPaymentLinksPageResponseOutput, page, size: 25, totalPages: 4, totalElements: 83, source,
    items: [{ ...responses.AdminPaymentLinkResponseOutput, id: 700 + page, companyTitle: name,
      paymentMethod: 'BANK_FORM', status: 'NEW', lastError: null, publicUrl: null, paymentUrl: null }],
    summary: { ...responses.AdminPaymentLinkSummaryResponseOutput, totalElements: 83 } };
}

function task(id, name) {
  return { ...responses.ManualPaymentTaskResponseOutput, id, managerId: 71, manualRecipientName: name,
    manualPaymentType: 'MOBILE_BANK', manualPhone: '+79990000701', manualBankName: 'Fixture bank',
    status: 'ACTIVE', accountingTargetKind: 'OWNER', accountingTargetProfileId: 77,
    accountingTargetResolved: true, targetAmountKopecks: 100000, reservedAmountKopecks: 0,
    confirmedAmountKopecks: 0, pendingAmountKopecks: 0, remainingAmountKopecks: 100000,
    targetProjectedOverrunKopecks: 0, comment: '' };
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
    ...responses.ManualPaymentRecipientMonthlySummaryResponseOutput, month: '2026-09', items: [] } }));
  fixture.api.set('GET /api/admin/payments/manual-tasks/accounting-targets', (route) => route.fulfill({ json: [{
    ...responses.ManualPaymentTaskAccountingTargetOptionOutput, key: 'owner-77', kind: 'OWNER', profileId: 77,
    label: 'Fixture owner', enabled: true, projectedOverrunKopecks: 0, needsAcknowledgement: false }] }));
  fixture.api.set(`GET ${journalPath}`, (route) => route.fulfill({ json: journal('Initial journal') }));
});

test('payment journal cancels a pending page when status changes and only displays the last filter', async ({ page, fixture }) => {
  const pendingPage = deferred();
  const pendingPaid = deferred();
  const queries = [];
  fixture.api.set(`GET ${journalPath}`, async (route) => {
    const params = new URL(route.request().url()).searchParams;
    const query = Object.fromEntries(params);
    queries.push(query);
    if (query.page === '1') {
      await pendingPage.promise;
      return route.fulfill({ json: journal('Stale page two', 1) }).catch(() => {});
    }
    if (query.status === 'paid') {
      await pendingPaid.promise;
      return route.fulfill({ status: 503, json: { message: 'Stale paid failure' } }).catch(() => {});
    }
    return route.fulfill({ json: journal(query.status === 'failed' ? 'Current failed filter' : 'Initial journal') });
  });
  await page.goto('/admin/bank-payments?tab=payments');
  const panel = page.locator('.payments-panel');
  await expect(panel.getByText('Initial journal', { exact: true })).toBeVisible();
  const abortedPage = page.waitForEvent('requestfailed', (request) => request.url().includes(journalPath) && new URL(request.url()).searchParams.get('page') === '1');
  await panel.locator('.pagination-controls button').last().click();
  await expect.poll(() => queries.some((query) => query.page === '1')).toBe(true);
  await expect(panel.getByText('Initial journal', { exact: true })).toHaveCount(0);
  await page.getByLabel('Статус платежей', { exact: true }).selectOption({ label: 'Оплачены' });
  await abortedPage;
  await expect.poll(() => queries.some((query) => query.status === 'paid')).toBe(true);
  const abortedPaid = page.waitForEvent('requestfailed', (request) => request.url().includes(journalPath) && new URL(request.url()).searchParams.get('status') === 'paid');
  await page.getByLabel('Статус платежей', { exact: true }).selectOption({ label: 'Ошибки' });
  await abortedPaid;
  await expect(panel.getByText('Current failed filter', { exact: true })).toBeVisible();
  pendingPage.resolve(); pendingPaid.resolve();
  await expect(panel.locator('.pagination-row')).toContainText('Страница 1 из 4');
  await expect(panel.getByText('Stale page two', { exact: true })).toHaveCount(0);
  await expect(page.getByText('Stale paid failure', { exact: true })).toHaveCount(0);
  await expect(panel.locator('.pagination-controls button').last()).toBeEnabled();
  expect(queries.at(-1)).toMatchObject({ page: '0', status: 'failed', source: 'LIVE' });
});

test('payment journal search cancels the bootstrap read before the debounce and preserves the current result', async ({ page, fixture }) => {
  const initial = deferred();
  const queries = [];
  fixture.api.set(`GET ${journalPath}`, async (route) => {
    const query = Object.fromEntries(new URL(route.request().url()).searchParams);
    queries.push(query);
    if (!query.search) {
      await initial.promise;
      return route.fulfill({ json: journal('Stale bootstrap') }).catch(() => {});
    }
    return route.fulfill({ json: journal('Current search result') });
  });
  const aborted = page.waitForEvent('requestfailed', (request) => request.url().includes(journalPath) && !new URL(request.url()).searchParams.has('search'));
  await page.goto('/admin/bank-payments?tab=payments');
  await expect.poll(() => queries.length).toBe(1);
  await page.getByLabel('Поиск платежей', { exact: true }).fill('current query');
  await aborted;
  await expect(page.locator('.payments-panel').getByText('Current search result', { exact: true })).toBeVisible();
  initial.resolve();
  await expect(page.getByText('Stale bootstrap', { exact: true })).toHaveCount(0);
  expect(queries.at(-1)).toMatchObject({ search: 'current query', page: '0' });
});

test('payment tasks are retired: the settings offer neither their form nor their list, and do not read them', async ({ page, fixture }, info) => {
  let tasksRead = 0;
  fixture.api.set('GET /api/admin/payments/manual-tasks', (route) => {
    tasksRead += 1;
    return route.fulfill({ json: [task(701, 'Fixture task A')] });
  });
  await page.goto('/admin/bank-payments?tab=settings');
  const settings = page.locator('#bank-panel-settings');
  await expect(settings.getByText('Профили оплаты', { exact: true })).toBeVisible();

  await expect(settings.locator('.manual-task-create-card')).toHaveCount(0);
  await expect(settings.locator('.manual-task-admin-card')).toHaveCount(0);
  await expect(settings).not.toContainText(/Ручные задания|Ручных заданий/);
  await expect(settings).not.toContainText('Fixture task A');
  // The owner's card limit stays: the profile cards with their monthly limits are the first block now.
  await expect(settings.locator('.routing-panel .launch-label').first()).toContainText('Профили оплаты');
  await expect(settings.locator('.routing-panel .launch-label').first()).toContainText('1');
  expect(tasksRead).toBe(0);
  await page.screenshot({ path: info.outputPath('bank-settings-desktop.png'), fullPage: true });
});

test('the settings stand in even columns: state cards in one row, launch panel beside the routing, no holes', async ({ page, fixture }, info) => {
  const profile = (patch) => ({ id: 1, code: 'main', provider: 'TBANK', name: 'Fixture main', terminalKey: 'fixture-terminal',
    passwordEnvKey: null, enabled: true, operational: true, defaultProfile: true, testMode: false, hasPassword: true,
    paymentPolicy: 'MANUAL_UNTIL_LIMIT_THEN_TBANK', manualPaymentType: 'MOBILE_BANK', manualPhone: '+79990000701',
    manualRecipientName: 'Fixture owner', manualBankName: 'Fixture bank', manualPaymentUrl: null, manualPaymentUrlConfigured: false,
    manualPaymentButtonLabel: null, manualComment: 'Fixture comment', manualMonthlySoftLimitKopecks: 15000000,
    manualMonthlyHardLimitKopecks: 19100000, manualMonthlyUsedKopecks: 5315000, manualMonthlyConfirmedKopecks: 5215000,
    manualMonthlyPendingAmountKopecks: 100000, manualMonthlyPendingCount: 1, ...patch });
  fixture.api.set('GET /api/admin/payments/bank-profiles', (route) => route.fulfill({ json: {
    profiles: [profile({}), profile({ id: 2, code: 'second', name: 'Fixture second profile', defaultProfile: false, enabled: false,
      paymentPolicy: 'T_BANK_ONLY' })],
    managers: [
      { managerId: 11, managerTitle: 'Fixture manager one', username: 'manager-one', paymentProfileId: 1, paymentProfileName: 'Fixture main' },
      { managerId: 13, managerTitle: 'Fixture manager with a very long name and one more surname', username: 'manager-three',
        paymentProfileId: 2, paymentProfileName: 'Fixture second profile' }
    ] } }));
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/admin/bank-payments?tab=settings');
  const settings = page.locator('#bank-panel-settings');
  await expect(settings.locator('.routing-panel')).toBeVisible();
  await expect(settings.locator('.bank-card')).toHaveCount(2);

  const layout = () => settings.evaluate((root) => {
    const box = (selector) => {
      const rect = root.querySelector(selector).getBoundingClientRect();
      return { top: Math.round(rect.top), bottom: Math.round(rect.bottom), left: Math.round(rect.left), right: Math.round(rect.right) };
    };
    const cards = Array.from(root.querySelectorAll('.tbank-side > .bank-card')).map((card) => {
      const rect = card.getBoundingClientRect();
      return { top: Math.round(rect.top), bottom: Math.round(rect.bottom), left: Math.round(rect.left), right: Math.round(rect.right) };
    });
    const frame = root.getBoundingClientRect();
    const spills = Array.from(root.querySelectorAll('.side-card, .routing-profile-card, .routing-manager-row, .launch-segment, .profile-field, app-manual-receipt-correction'))
      .filter((element) => {
        const rect = element.getBoundingClientRect();
        return rect.left < frame.left - 1 || rect.right > frame.right + 1 || element.scrollWidth > element.clientWidth + 1;
      }).map((element) => element.className || element.tagName);
    return { cards, launch: box('.tbank-side > .launch-panel:not(.routing-panel)'), routing: box('.tbank-side > .routing-panel'),
      correction: box('app-manual-receipt-correction'), spills };
  });

  const wide = await layout();
  expect(wide.spills, 'nothing of the settings leaves its card').toEqual([]);
  // The two state cards share the first row and both columns start right under it.
  expect(wide.cards[0].top).toBe(wide.cards[1].top);
  expect(wide.cards[0].bottom).toBe(wide.cards[1].bottom);
  expect(wide.cards[0].right).toBeLessThan(wide.cards[1].left);
  expect(wide.launch.top).toBe(wide.routing.top);
  expect(wide.launch.top - wide.cards[0].bottom, 'no hole between the state cards and the panels').toBeLessThan(24);
  expect(wide.launch.left).toBe(wide.cards[0].left);
  expect(wide.routing.left).toBe(wide.cards[1].left);
  expect(wide.routing.right).toBe(wide.cards[1].right);
  // The rare correction tool closes the section.
  expect(wide.correction.top).toBeGreaterThanOrEqual(Math.max(wide.launch.bottom, wide.routing.bottom));
  await page.screenshot({ path: info.outputPath('bank-settings-columns-desktop.png'), fullPage: true });

  await page.setViewportSize({ width: 390, height: 844 });
  const narrow = await layout();
  expect(narrow.spills, 'nothing of the phone settings leaves its card').toEqual([]);
  // One column in the order: state, state, launch panel, routing, correction.
  const tops = [narrow.cards[0].top, narrow.cards[1].top, narrow.launch.top, narrow.routing.top, narrow.correction.top];
  expect(tops).toEqual([...tops].sort((first, second) => first - second));
  expect(new Set([narrow.cards[0].left, narrow.cards[1].left, narrow.launch.left, narrow.routing.left]).size).toBe(1);
  expect(await page.evaluate(() => document.documentElement.scrollWidth), 'the phone page must not scroll sideways').toBeLessThanOrEqual(390);
  await page.screenshot({ path: info.outputPath('bank-settings-columns-phone.png'), fullPage: true });
});
