import { expect, test, loginAsStaff, updatePortalMode } from './support/fixtures.js';
import { contrastSamples } from '../tests/support/contrast.js';

test('public pages remain readable and keyboard accessible in PORTAL and LANDING', async ({ page, browser }) => {
  const context = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const admin = await context.newPage();
  try {
    await loginAsStaff(admin, 'ivan.neshin');
    for (const mode of ['LANDING', 'PORTAL']) {
      const current = await (await context.request.get('/api/v1/admin/portal-mode')).json();
      expect((await updatePortalMode(context.request, mode, current.version)).ok()).toBeTruthy();
      await page.goto('/');
      await expect(page.getByRole('heading', { level:1 })).toBeVisible();
      if (mode === 'PORTAL') {
        const text = page.locator('.public-review-note,.public-step p,.public-footer,.public-bottom-cta p:last-child,.public-staff-link');
        await expect(text).toHaveCount(7);
        for (const sample of await contrastSamples(text)) expect(sample.ratio, sample.text).toBeGreaterThanOrEqual(sample.minimum);
      }
      const link = page.getByRole('link', { name: 'Вход для сотрудников' }).first();
      // Reach the link using the keyboard, without assigning focus programmatically.
      for (let i=0; i<20 && !await link.evaluate(el=>el===document.activeElement); i++) await page.keyboard.press('Tab');
      await expect(link).toBeFocused();
      await page.keyboard.press('Enter');
      await expect(page.getByLabel('Логин')).toBeVisible();
    }
  } finally {
    const current = await (await context.request.get('/api/v1/admin/portal-mode')).json();
    if (current.mode !== 'PORTAL') expect((await updatePortalMode(context.request, 'PORTAL', current.version)).ok()).toBeTruthy();
    await context.close();
  }
});
