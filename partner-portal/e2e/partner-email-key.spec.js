import { expect, test, loginAsStaff } from './support/fixtures.js';
import { E2E_HTTPS_URL } from './support/base-url.js';

const settingsPath = '/api/v1/admin/partner-email-settings';

test('system administrator saves and replaces the SMTP.BZ key over HTTPS', async ({ browser, page }) => {
  await loginAsStaff(page, 'ivan.neshin');
  await page.goto('/staff/email-notifications');
  await expect(page.getByLabel('Ключ SMTP.BZ', { exact: true })).toBeDisabled();

  const context = await browser.newContext({ baseURL: E2E_HTTPS_URL, ignoreHTTPSErrors: true });
  try {
    const staffPage = await context.newPage();
    await loginAsStaff(staffPage, 'ivan.neshin');
    await staffPage.goto('/staff/email-notifications');
    const key = staffPage.getByLabel('Ключ SMTP.BZ', { exact: true });
    const save = staffPage.getByRole('button', { name: 'Сохранить настройки' });
    await expect(key).toBeEnabled();

    for (const value of ['e2e-new-smtp-key', 'e2e-replacement-smtp-key']) {
      const updated = staffPage.waitForResponse(response =>
        response.url().endsWith(settingsPath) && response.request().method() === 'PUT');
      await key.fill(value);
      await save.click();
      const response = await updated;
      expect(response.status()).toBe(200);
      expect(await response.text()).not.toContain(value);
      await expect(key).toHaveValue('');
      await expect(staffPage.getByText('Ключ SMTP.BZ: настроен', { exact: true })).toBeVisible();
    }

    await staffPage.reload();
    await expect(key).toHaveValue('');
    await expect(staffPage.getByText('Ключ SMTP.BZ: настроен', { exact: true })).toBeVisible();
  } finally {
    await context.close();
  }

  const request = page.context().request;
  const settings = await (await request.get(settingsPath)).json();
  const csrf = await (await request.get('/api/v1/auth/csrf')).json();
  const response = await request.put(settingsPath, {
    headers: { [csrf.headerName]: csrf.token, 'X-Forwarded-Proto': 'https' },
    data: { ...settings, expectedVersion: settings.version, smtpBzKey: 'e2e-rejected-on-http' },
  });
  expect(response.status()).toBe(403);
  expect((await response.json()).code).toBe('SMTP_KEY_HTTPS_REQUIRED');
});
