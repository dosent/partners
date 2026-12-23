import { expect, test, loginAsStaff, ensurePublishedTestContent } from './support/fixtures.js';
import { uniqueFixtureId } from './support/test-data.js';
const sections = ['candidates','settings','leads','staffing-requests','moderation','registration-content','email-notifications','access/roles'];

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
    await expect(staff).toHaveURL(/\/staff\/candidates$/);
    const nav = staff.getByRole('navigation', { name: 'Разделы кабинета' });
    await expect(nav.getByRole('link')).toHaveText([
      'Кандидаты', 'Обработка лидов', 'Заявки на специалистов', 'Заявки партнёров',
      'Тексты регистрации', 'Настройки портала', 'Почтовые уведомления', 'Управление доступом',
    ]);
    await expect(nav.getByRole('link', { name: 'Кандидаты' })).toHaveAttribute('aria-current', 'page');
    await nav.getByRole('link', { name: 'Заявки партнёров' }).click();
    await expect(staff).toHaveURL(/\/staff\/moderation$/);
    await expect(nav.getByRole('link', { name: 'Заявки партнёров' })).toHaveAttribute('aria-current', 'page');
    await staff.goBack();
    await expect(staff).toHaveURL(/\/staff\/candidates$/);
    await staff.setViewportSize({ width: 390, height: 900 });
    const toggle = staff.getByRole('button', { name: 'Разделы', exact: true });
    await expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await expect(nav).toBeHidden();
    await toggle.focus();
    await staff.keyboard.press('Enter');
    await expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await nav.getByRole('link', { name: 'Настройки портала' }).click();
    await expect(staff).toHaveURL(/\/staff\/settings$/);
    await expect(nav).toBeHidden();
    await expect(staff.getByRole('main')).toBeFocused();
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
        if (section === 'leads') {
          const label = await staff.getByText('Поиск лидов', { exact: true }).boundingBox();
          const search = await staff.getByRole('searchbox', { name: 'Поиск лидов' }).boundingBox();
          expect(label.y + label.height).toBeLessThan(search.y);
          expect(Math.abs(label.x - search.x)).toBeLessThanOrEqual(1);
        }
      }
    }
    await expect(staff.getByRole('complementary')).toContainText(username);
    await staff.getByRole('button', { name: 'Выйти' }).click();
    await expect(staff).toHaveURL(/\/staff\/login$/);
    await expect(staff.getByRole('heading', { name: 'Вход в портал' })).toBeVisible();

    const denied = await deniedContext.newPage();
    await loginAsStaff(denied, uniqueFixtureId());
    for (const section of sections) {
      await denied.goto('/staff/'+section);
      await expect(denied.locator('.candidate-form,.staff-lead-card,.portal-mode-form,.staff-role-editor,.rc-editor-footer')).toHaveCount(0);
    }
    for (const endpoint of ['candidates','portal-mode','leads','staffing-requests','partner-applications','registration-content/RU','partner-email-settings','staff-access/users']) {
      const response = await deniedContext.request.get('/api/v1/admin/'+endpoint);
      expect([401,403],endpoint).toContain(response.status());
    }
  } finally {
    await staffContext.close();
    await deniedContext.close();
  }
});
