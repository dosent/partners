import { expect, test, completePartnerOAuth, updatePortalMode } from './support/fixtures.js';
import { uniqueFixtureId } from './support/test-data.js';

const adminEndpoint = '/api/v1/admin/portal-mode';

test('administrator switches between the campaign and the full portal', async ({ page, context, browser }) => {
  const baseURL = test.info().project.use.baseURL;
  const partnerContext = await browser.newContext({ baseURL });
  const partnerPage = await partnerContext.newPage();
  const visitor = await context.newPage();

  try {
    await completePartnerOAuth(partnerPage, uniqueFixtureId());
    expect((await partnerContext.request.get('/api/v1/auth/yandex/session')).status()).toBe(200);

    await page.goto('/staff/login');
    await page.getByLabel('Логин').fill('ivan.neshin');
    await page.getByLabel('Пароль').fill('e2e-password');
    await page.getByRole('button', { name: 'Войти', exact: true }).click();
    await page.getByRole('button', { name: 'Настройки портала' }).click();
    const before = await (await context.request.get(adminEndpoint)).json();

    const withoutCsrf = await context.request.put(adminEndpoint, {
      data: { mode: 'LANDING', expectedVersion: before.version },
    });
    expect(withoutCsrf.status()).toBe(403);

    await page.getByRole('radio', { name: 'Лендинг' }).check();
    await page.getByRole('button', { name: 'Сохранить режим' }).click();
    await expect(page.getByRole('status')).toContainText('Режим сохранён');
    await page.reload();
    await expect(page.getByRole('radio', { name: 'Лендинг' })).toBeChecked();
    expect((await updatePortalMode(context.request, 'PORTAL', before.version)).status()).toBe(409);
    expect((await partnerContext.request.get(adminEndpoint)).status()).toBe(403);

    const current = await (await context.request.get(adminEndpoint)).json();
    const concurrentUpdates = await Promise.all([
      updatePortalMode(context.request, 'LANDING', current.version),
      updatePortalMode(context.request, 'LANDING', current.version),
    ]);
    expect(concurrentUpdates.map(response => response.status()).sort()).toEqual([200, 409]);
    await page.reload();

    await visitor.goto('/registration');
    await expect(visitor).toHaveURL(/\/$/);
    await expect(visitor.getByRole('heading', { name: 'Есть контакт', exact: true })).toBeVisible();
    await expect(visitor.getByRole('link', { name: 'Отправить рекомендацию' }))
      .toHaveAttribute('href', /^mailto:partner@simbirsoft\.com/);

    for (const path of ['/api/v1/auth/yandex/start', '/api/v1/auth/yandex/callback',
      '/api/v1/auth/yandex/session', '/api/v1/partners/me', '/api/v1/partner/mcp/access']) {
      const response = await partnerContext.request.get(path, { maxRedirects: 0 });
      expect(response.status(), path).toBe(403);
      expect((await response.json()).code, path).toBe('PARTNER_ACCESS_DISABLED');
    }

    await page.getByRole('radio', { name: 'Партнёрский портал' }).check();
    await page.getByRole('button', { name: 'Сохранить режим' }).click();
    await expect(page.getByRole('status')).toContainText('Режим сохранён');
    await visitor.goto('/');
    await expect(visitor.getByRole('button', { name: 'Стать партнёром' })).toBeVisible();
    expect((await partnerContext.request.get('/api/v1/auth/yandex/session')).status()).toBe(200);
  } finally {
    const current = await context.request.get(adminEndpoint);
    if (current.ok()) {
      const setting = await current.json();
      if (setting.mode !== 'PORTAL') {
        expect((await updatePortalMode(context.request, 'PORTAL', setting.version)).ok()).toBeTruthy();
      }
    }
    await partnerContext.close();
  }
});
