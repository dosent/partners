import { expect, test, loginAsStaff, ensurePublishedTestContent } from './support/fixtures.js';
import { uniqueFixtureId } from './support/test-data.js';
const sections = ['candidates','settings','leads','staffing-requests','moderation','registration-content','access/roles'];

test('staff sections share workspace geometry with real API and enforce permissions', async ({ page, browser }) => {
  test.setTimeout(120_000);
  await loginAsStaff(page, 'ivan.neshin');
  await ensurePublishedTestContent(page.context().request);
  // Dedicated synthetic staff account, grants exist only in the isolated E2E DB.
  const username = uniqueFixtureId();
  const csrf = await (await page.request.get('/api/v1/auth/csrf')).json();
  expect((await page.request.put(`/api/v1/admin/staff-access/users/${username}/roles`, {
    headers: { [csrf.headerName]: csrf.token }, data: { roles: ['SYSTEM_ADMIN','RESOURCE_MANAGER','PARTNER_MANAGER'] },
  })).ok()).toBeTruthy();
  const staffContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const deniedContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  try {
    const staff = await staffContext.newPage();
    await loginAsStaff(staff, username);
    for (const width of [390,1024,1280,1440,1920]) {
      await staff.setViewportSize({ width, height: 900 });
      let left;
      for (const section of sections) {
        await staff.goto('/staff/'+section);
        const heading = staff.getByRole('heading', { level:1 });
        await expect(heading).toBeVisible();
        const x = (await heading.boundingBox()).x;
        if (left === undefined) left=x;
        expect(Math.abs(x-left),section).toBeLessThanOrEqual(1);
        expect(await staff.evaluate(()=>document.documentElement.scrollWidth),section).toBeLessThanOrEqual(width);
      }
    }
    const denied = await deniedContext.newPage();
    await loginAsStaff(denied, uniqueFixtureId());
    for (const section of sections) {
      await denied.goto('/staff/'+section);
      await expect(denied.locator('.candidate-form,.staff-lead-card,.portal-mode-form,.staff-role-editor,.rc-editor-footer')).toHaveCount(0);
    }
    for (const endpoint of ['candidates','portal-mode','leads','staffing-requests','partner-applications','registration-content/RU','staff-access/users']) {
      const response = await deniedContext.request.get('/api/v1/admin/'+endpoint);
      expect([401,403],endpoint).toContain(response.status());
    }
  } finally {
    await staffContext.close();
    await deniedContext.close();
  }
});
