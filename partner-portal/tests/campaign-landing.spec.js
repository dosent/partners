import { expect, test } from '@playwright/test';

test('shows the referral campaign and its email from the staff-only mode', async ({ page }) => {
  await page.route('**/api/v1/public/portal-mode', route => route.fulfill({ json: { mode: 'LANDING' } }));
  let partnerSessionChecks = 0;
  await page.route('**/api/v1/auth/yandex/session', route => {
    partnerSessionChecks += 1;
    return route.fulfill({ status: 401 });
  });
  await page.goto('/registration');
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole('heading', { name: 'Есть контакт', exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Отправить рекомендацию' }))
    .toHaveAttribute('href', /^mailto:partner@simbirsoft\.com/);
  await expect(page.getByRole('button', { name: 'Стать партнёром' })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Вход для сотрудников' })).toHaveAttribute('href', '/staff/login');
  expect(partnerSessionChecks).toBe(0);
});

for (const width of [390, 1024, 1280, 1440, 1920]) {
  test(`keeps campaign content and keyboard controls usable at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.route('**/api/v1/public/portal-mode', route => route.fulfill({ json: { mode: 'LANDING' } }));
    await page.goto('/');
    await expect(page.getByRole('heading', { name: 'Есть контакт', exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    const staff = page.getByRole('link', { name: 'Вход для сотрудников' });
    await page.keyboard.press('Tab');
    await page.keyboard.press('Tab');
    await expect(staff).toBeFocused();
    const terms = page.getByRole('link', { name: 'Условия программы' });
    await terms.focus();
    await page.keyboard.press('Enter');
    await expect(page).toHaveURL(/#campaign-terms$/);
  });
}

test('staff settings reload the current version after a competing update', async ({ page }) => {
  const submitted = [];
  let version = 4;
  await page.route('**/api/v1/auth/staff/session', route => route.fulfill({
    json: { username: 'admin', accessState: 'ACTIVE', permissions: ['portal.mode.manage'] },
  }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({
    json: { token: 'settings-test-csrf', headerName: 'X-XSRF-TOKEN' },
  }));
  await page.route('**/api/v1/admin/portal-mode', route => {
    const request = route.request();
    if (request.method() === 'GET') return route.fulfill({ json: { mode: 'LANDING', version } });
    submitted.push(request.postDataJSON());
    expect(request.headers()['x-xsrf-token']).toBe('settings-test-csrf');
    if (submitted.length === 1) {
      version = 5;
      return route.fulfill({ status: 409, json: { code: 'CONCURRENT_MODIFICATION' } });
    }
    return route.fulfill({ json: { mode: 'PORTAL', version: 6 } });
  });

  await page.goto('/staff/settings');
  const portal = page.getByRole('radio', { name: 'Партнёрский портал' });
  const save = page.getByRole('button', { name: 'Сохранить режим' });
  await portal.check();
  await save.click();
  await expect(page.getByRole('alert')).toContainText('Режим уже изменился');
  await expect(save).toBeDisabled();
  await page.getByRole('button', { name: 'Загрузить текущий режим' }).click();
  await expect(page.getByRole('radio', { name: 'Лендинг' })).toBeChecked();
  await portal.check();
  await save.click();
  await expect(page.getByRole('status')).toContainText('Режим сохранён');
  expect(submitted).toEqual([
    { mode: 'PORTAL', expectedVersion: 4 },
    { mode: 'PORTAL', expectedVersion: 5 },
  ]);
});
