import { test, expect } from '@playwright/test';
import { candidateTestCopy } from './staff-candidates-fixture.js';
const sections = ['candidates','settings','leads','staffing-requests','moderation','registration-content','email-notifications','access/roles'];
async function mockStaff(page, allowed = true) {
  const requests = [];
  await page.route('**/api/v1/**', route => {
    const path = new URL(route.request().url()).pathname;
    const json = (body, status = 200) => route.fulfill({ json: body, status });
    if (path.endsWith('/auth/staff/session')) return json({ username: 'synthetic', accessState: 'ACTIVE', permissions: allowed ? ['candidate.manage','portal.mode.manage','lead.manage','staffing.request.manage','partner.application.read','localization.manage','partner.email.manage','staff.access.manage'] : [] });
    if (path.includes('/public/registration-content/')) return json({ strings: Object.fromEntries(Object.entries(candidateTestCopy).map(([k,v])=>['candidates.'+k,v])) });
    requests.push(path);
    if (path.endsWith('/admin/portal-mode')) return json({ mode:'PORTAL', version:1 });
    if (path.endsWith('/admin/partner-email-settings')) return json({
      enabled: false, senderEmail: '', senderName: '', hourlyLimit: 100, dailyLimit: 500,
      version: 1, apiKeyConfigured: true, portalUrlConfigured: true, counts: {},
    });
    if (path.endsWith('/roles')) return json({ roles:[] });
    if (path.includes('/registration-content/')) return json({ draft: { strings:{}, offers:{} }, draftVersion:1 });
    return json({ items:[], page:0, size:20, total:0, roles:[], users:[] });
  });
  return requests;
}
for (const width of [390,1024,1280,1440,1920]) test(`staff sections retain common left edge at ${width}px`, async ({ page }) => {
  await page.setViewportSize({width,height:900});
  await mockStaff(page);
  let left;
  for (const section of sections) {
    await page.goto('/staff/'+section);
    const h1 = page.getByRole('heading', { level:1 });
    await expect(h1).toBeVisible();
    if (section === 'email-notifications') {
      const sender = page.getByLabel('Email отправителя');
      const hourly = page.getByLabel('Лимит в час');
      const save = page.getByRole('button', { name: 'Сохранить настройки' });
      await expect(sender).toHaveValue('');
      await sender.fill('notice@example.test');
      await expect(hourly).toHaveValue('100');
      await hourly.fill('25');
      await expect(hourly).toHaveValue('25');
      const [emailBounds, limitBounds, saveBounds] = await Promise.all(
        [sender.boundingBox(), hourly.boundingBox(), save.boundingBox()],
      );
      expect(emailBounds.height).toBe(limitBounds.height);
      expect(saveBounds.x + saveBounds.width).toBeLessThanOrEqual(width);
    }
    const x = (await h1.boundingBox()).x;
    if (left === undefined) left = x;
    expect.soft(Math.abs(x-left), section).toBeLessThanOrEqual(1);
    expect.soft(await page.evaluate(()=>document.documentElement.scrollWidth),section).toBeLessThanOrEqual(width);
  }
});
test('staff without permission cannot open data through workspace', async ({ page }) => {
  const requests = await mockStaff(page, false);
  for (const section of sections) {
    await page.goto('/staff/'+section);
    await expect(page.getByRole('heading', { level:1 })).toBeVisible();
    await expect(page.locator('.candidate-form,.staff-lead-card,.portal-mode-form,.staff-role-editor,.rc-editor-footer')).toHaveCount(0);
  }
  expect(requests.filter(path=>path.includes('/admin/'))).toEqual([]);
});

test('workspace retains long role rows, settings error and localized candidate labels', async ({ page }) => {
  await mockStaff(page);
  await page.route('**/api/v1/admin/staff-access/users', route => route.fulfill({ json: { users: [
    { username: 'synthetic-'.repeat(20), roles: ['PARTNER_MANAGER','RESOURCE_MANAGER','FINANCE_CONTROLLER','SYSTEM_ADMIN'] },
  ] } }));
  for (const width of [390,1024,1280,1440,1920]) {
    await page.setViewportSize({ width, height:900 });
    await page.goto('/staff/access/roles');
    await expect(page.locator('.staff-users-table tbody tr')).toHaveCount(1);
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await page.getByRole('button', { name: 'Изменить', exact: true }).click();
    await expect(page.locator('.staff-role-editor')).toBeVisible();
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  }
  await page.route('**/api/v1/admin/portal-mode', route => route.fulfill({ status:503, json:{message:'Синтетическая ошибка'} }));
  await page.goto('/staff/settings');
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('button', { name:'Загрузить текущий режим' })).toBeVisible();
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(1920);
  // Artificial long strings exercise wrapping only, never publish translations.
  for (const locale of ['RU','KZ','EN']) {
    await page.route('**/api/v1/public/registration-content/**', route => route.fulfill({ json: { locale, strings: Object.fromEntries(Object.entries(candidateTestCopy).map(([k,v])=>['candidates.'+k, ['title','create','refresh','home','logout'].includes(k) ? `${locale} ${v} ${v} ${v}` : v])) } }));
    await page.setViewportSize({ width:390, height:900 });
    await page.goto('/staff/candidates');
    await expect(page.getByRole('heading', { level:1 })).toContainText(locale);
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  }
});

test('system administrator saves and resets the email portal address', async ({ page }) => {
  await mockStaff(page);
  const fallback = 'https://portal.example.test';
  let settings = {
    enabled: false, senderEmail: '', senderName: '', hourlyLimit: 100, dailyLimit: 500,
    version: 1, apiKeyConfigured: true, portalUrlConfigured: true, portalUrl: fallback, counts: {},
  };
  const writes = [];
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'test-csrf-token' } }));
  await page.route('**/api/v1/admin/partner-email-settings', route => {
    if (route.request().method() === 'PUT') {
      const update = route.request().postDataJSON();
      writes.push(update);
      settings = { ...settings, version: settings.version + 1, portalUrl: update.portalUrl || fallback };
    }
    return route.fulfill({ json: settings });
  });

  await page.goto('/staff/email-notifications');
  const address = page.getByLabel('HTTPS-адрес для ссылок в письмах');
  const save = page.getByRole('button', { name: 'Сохранить настройки' });
  await expect(address).toHaveValue(fallback);

  const custom = 'https://stand.example.test:8088';
  await address.fill(custom);
  await save.click();
  await expect(page.getByText('Настройки сохранены.')).toBeVisible();
  expect(writes[0]).toMatchObject({ portalUrl: custom, expectedVersion: 1 });
  await expect(address).toHaveValue(custom);

  await address.clear();
  await save.click();
  await expect(address).toHaveValue(fallback);
  expect(writes[1]).toMatchObject({ portalUrl: '', expectedVersion: 2 });
});
