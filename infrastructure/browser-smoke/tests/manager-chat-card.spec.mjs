import { readFile } from 'node:fs/promises';
import { test, expect } from './fixtures.mjs';

const { responses } = JSON.parse(await readFile(new URL('../../../contracts/fixtures/client-api-current.json', import.meta.url), 'utf8'));

test('unanswered chat fits a narrow phone and keeps check and reply separate', async ({ page, fixture }, info) => {
  const mobile = info.project.name === 'mobile-web';
  fixture.roles = ['ADMIN'];
  fixture.completeMobileLogin = mobile;
  const manager = { ...responses.ManagerControlManagerResponseOutput, managerId: 2, active: true,
    name: 'Менеджер', workerExplanationStats: [], problems: [], workerSections: [], overdueStatuses: [] };
  const card = { ...responses.ManagerControlConcreteItemResponseOutput, type: 'CLIENT_CHAT_UNANSWERED',
    title: 'Автомалярная42', subtitle: 'WhatsApp · Чат', status: '5 ч. 29 мин. без ответа',
    reason: 'Клиент · Можно добавить фото?', contactText: 'Можно добавить фото?', chatUrl: 'https://chat.whatsapp.com/test',
    targetUrl: '/orders/1', itemStatus: 'OPEN', specialistName: 'Виктория М.', actionType: null, comment: null,
    workerNotificationFailureReason: null, workerExplanation: null, delivery: null, diagnosis: null,
    auditCommitments: [], workerExplanationAt: null, workerNotificationAttemptedAt: null, workerNotificationSentAt: null,
    workerNotificationAcceptedAt: null, clientMessageSendBlockedReason: null, rollbackMessage: null, resolvedAt: null };
  const item = { ...responses.ManagerControlItemDetailResponseOutput, group: 'ACTION', itemStatus: 'OPEN',
    reasonCode: 'CLIENT_CHAT_UNANSWERED', label: 'Неотвеченные сообщения', reasonLabel: 'Неотвеченные сообщения',
    examples: [card], count: 1, comment: null, actionType: null, hiddenExampleCount: 0 };
  const detail = { ...responses.ManagerControlManagerDetailResponseOutput, managerId: 2, name: manager.name,
    items: [item], events: [], workerExplanationStats: [], closeBlockers: [], closedAt: null };
  fixture.api.set('POST /api/manager-activity', route => route.fulfill({ status: 204 }));
  fixture.api.set('GET /api/admin/manager-control/today', route => route.fulfill({
    json: { ...responses.ManagerControlSummaryResponseOutput, managers: [manager] }
  }));
  fixture.api.set('GET /api/admin/manager-control/managers/2/today', route => route.fulfill({ json: detail }));
  let checks = 0;
  fixture.api.set('POST /api/admin/manager-control/managers/2/today/reconcile-client-messages', route => {
    checks++;
    return route.fulfill({ json: { requestedChats: 1, receivedMessages: 2, openBefore: 1, openAfter: 0, closedItems: 1 } });
  });
  fixture.api.set('POST /api/admin/manager-control/managers/2/today/sync', route =>
    route.fulfill({ json: checks ? { ...detail, items: [], openItemCount: 0 } : detail }));
  fixture.api.set('GET /api/admin/manager-daily-summary/review-sessions', route => route.fulfill({ json: [] }));
  await page.goto(mobile ? '/login?target=%2Ftabs%2Fcontrol%2F2' : '/admin/manager-control/2');
  const panel = page.locator(mobile ? '.control-card' : '.chat-question').first();
  await expect(panel).toBeVisible();
  await panel.locator(mobile ? '.more-chat-actions summary' : '.chat-other summary').click();
  await expect(panel.getByText('Ответил в другом чате')).toBeVisible();
  await expect(panel.getByText('Проверить чат')).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  for (const width of [320, 360, 390, 430]) {
    await page.setViewportSize({ width, height: 820 });
    await page.evaluate(dark => {
      for (const root of [document.documentElement, document.body]) root.classList.toggle('otziv-dark-theme', dark);
    }, width === 390 || width === 320);
    await panel.scrollIntoViewIfNeeded();
    const errors = await panel.evaluate((el, mobile) => {
      const head = el.querySelector(mobile ? 'header > strong' : '.detail-example-head > strong');
      const problems = [];
      if (head.offsetHeight > 2.2 * parseFloat(getComputedStyle(head).lineHeight)) problems.push('title');
      if (el.scrollWidth > el.clientWidth + 1 || el.getBoundingClientRect().right > innerWidth + 1) problems.push('panel');
      for (const btn of el.querySelectorAll(mobile ? 'button' : '.review-action')) {
        if (!btn.offsetWidth) continue;
        if (btn.scrollWidth > btn.clientWidth + 1 || btn.scrollHeight > btn.clientHeight + 1 || btn.offsetHeight < 44)
          problems.push([btn.innerText, btn.offsetWidth, btn.scrollWidth, btn.offsetHeight]);
      }
      return problems;
    }, mobile);
    if (width === 360 || width === 390) {
      await panel.screenshot({ path: info.outputPath(`chat-${width}.png`), animations: 'disabled',
        style: 'body *:is(header, nav, ion-header, ion-tab-bar, .sidebar, .bottom-nav):not(.control-card *, .chat-question *) { visibility:hidden !important; }' });
    }
    expect.soft(errors, String(width)).toEqual([]);
  }
  await panel.getByText('Проверить чат', { exact: false }).click();
  await expect(panel).toHaveCount(0);
  expect(checks).toBe(1);
});
