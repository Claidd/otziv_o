import { expect, test } from '@playwright/test';

test('Android can return to the login screen after signing out', async ({ page }) => {
  await page.goto('/mobile-auth-return.html#logout');
  await expect(page.getByRole('heading')).toHaveText('Вы вышли из аккаунта');
  await expect(page.getByRole('link', { name: 'Вернуться в приложение' })).toHaveAttribute('href', 'otziv://logout');
  await expect(page).toHaveURL(/\/mobile-auth-return\.html$/);
  await page.goto('/mobile-auth-return.html#logout?state=expired');
  await expect(page.getByRole('link')).toHaveCount(0);
});

test('Android can resume a successful enrollment when the automatic handoff is blocked', async ({ page }) => {
  // Desktop Chromium has no handler for the Android scheme and keeps the page
  // open, just as a Custom Tab does when it needs a fresh user gesture.
  const seen = [];
  page.on('request', request => seen.push(request.url()));
  await page.goto('/mobile-auth-return.html#code=test.code&state=test-state&kc_action_status=success&next=https%3A%2F%2Fexample.invalid');
  await expect(page.getByRole('heading')).toHaveText('Ключ доступа добавлен');
  const link = page.getByRole('link', { name: 'Вернуться в приложение' });
  await expect(link).toBeVisible();
  await expect(link).toHaveAttribute('href', 'otziv://auth/callback?state=test-state&code=test.code&kc_action_status=success');
  await expect(page).toHaveURL(/\/mobile-auth-return\.html$/);
  expect(seen.filter(url => /^https?:/.test(url)).every(url => !new URL(url).searchParams.has('code'))).toBe(true);
});

test('Android receives cancellations and a malformed return offers a new sign-in', async ({ page }) => {
  await page.goto('/mobile-auth-return.html#state=s1&code=c1&kc_action_status=cancelled');
  await expect(page.getByRole('heading')).toHaveText('Настройка отменена');
  await expect(page.getByRole('link')).toHaveAttribute('href', 'otziv://auth/callback?state=s1&code=c1&kc_action_status=cancelled');
  await page.goto('/mobile-auth-return.html#state=s2&error=login_required');
  await expect(page.getByRole('link')).toHaveAttribute('href', 'otziv://auth/callback?state=s2&error=login_required');
  await page.goto('/mobile-auth-return.html#state=first&state=second&code=c1');
  await expect(page.getByRole('link')).toHaveCount(0);
  await expect(page.getByText('Откройте приложение и начните вход ещё раз.')).toBeVisible();
});
