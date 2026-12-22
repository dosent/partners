import { test, expect } from '@playwright/test';
import { expectModalFocus } from './support/modal-focus.js';
import { registrationContentFixture } from '../e2e/support/test-data.js';

async function openBoard(page, { submit } = {}) {
  const lead = { id: 'synthetic-lead', companyName: 'Тестовая компания', requestSummary: 'Синтетический запрос', status: 'NEW' };
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname;
    const json = (body, status = 200) => route.fulfill({ json: body, status });
    if (path.endsWith('/public/portal-mode')) return json({ mode: 'PORTAL' });
    if (path.endsWith('/auth/yandex/session')) return json({ provider: 'YANDEX', subject: 'synthetic' });
    if (path.endsWith('/auth/csrf')) return json({ headerName: 'X-XSRF-TOKEN', token: 'test' });
    if (path.endsWith('/partner-applications/me')) return json({ status: 'APPROVED' });
    if (path.endsWith('/partners/me')) return json({ locale: 'RU', fullName: 'Тестовый партнёр' });
    if (path.includes('/public/registration-content/')) return json({ locale: 'RU', ...registrationContentFixture('RU') });
    if (path.endsWith('/partner/leads/board')) return json({ columns: [{ lane: 'NEW', total: 1, items: [lead] }] });
    if (path.endsWith('/partner/leads/synthetic-lead')) return json(lead);
    if (path.endsWith('/partner/leads') && submit) return submit(route);
    return json({}, 404);
  });
  await page.goto('/');
  await page.getByRole('navigation').getByRole('button', { name: 'Мои лиды', exact: true }).click();
  await expect(page.locator('.plb-card')).toBeVisible();
}

async function openCreate(page) {
  const trigger = page.getByRole('button', { name: 'Добавить лид', exact: true }).first();
  await trigger.click();
  return { trigger, dialog: page.getByRole('dialog', { name: 'Добавить лид', exact: true }) };
}

test('lead dialog traps forward and reverse focus', async ({ page }) => {
  await openBoard(page);
  const { dialog } = await openCreate(page);
  await expect(dialog.locator('[name=companyName]')).toBeFocused();
  await expectModalFocus(page, dialog);
  await page.locator('.plb-card').evaluate(el => el.focus());
  expect(await dialog.evaluate(el => el.contains(document.activeElement))).toBeTruthy();
});

test('lead dialog closes on Escape and restores trigger focus', async ({ page }) => {
  await openBoard(page);
  const { trigger, dialog } = await openCreate(page);
  await page.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);
  await expect(trigger).toBeFocused();
});

test('lead detail receives focus on open', async ({ page }) => {
  await openBoard(page);
  const trigger = page.locator('.plb-card');
  await trigger.click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('heading', { name: 'Тестовая компания' })).toBeVisible();
  expect(await dialog.evaluate(el => el.contains(document.activeElement))).toBeTruthy();
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
});

test('busy lead dialog ignores dismiss without duplicate submit', async ({ page }) => {
  let release;
  let requests = 0;
  const pending = new Promise(resolve => { release = resolve; });
  await openBoard(page, { submit: async route => { requests++; await pending; return route.fulfill({ status: 503, json: { message: 'Тестовая ошибка' } }); } });
  const { dialog } = await openCreate(page);
  for (const [name, value] of Object.entries({ companyName: 'Компания', domainOrTaxId: 'example.test', requestSummary: 'Запрос', description: 'Описание' })) await dialog.locator(`[name=${name}]`).fill(value);
  await dialog.getByRole('button', { name: 'Отправить лид', exact: true }).click();
  await expect.poll(() => requests).toBe(1);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeVisible();
  await expect(dialog.getByRole('button', { name: 'Закрыть' })).toBeDisabled();
  await page.mouse.click(1, 1);
  await dialog.locator('form').evaluate(el => el.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true })));
  expect(requests).toBe(1);
  release();
  await expect(dialog.getByRole('alert')).toBeVisible();
  await expect(dialog.locator('[name=companyName]')).toHaveValue('Компания');
  await expect(dialog.getByRole('button', { name: 'Отправить лид', exact: true })).toBeEnabled();
});

test('removed trigger restores section heading focus', async ({ page }) => {
  await openBoard(page);
  await page.locator('.plb-card').click();
  await page.locator('.plb-card').evaluate(el => el.remove());
  await page.keyboard.press('Escape');
  await expect(page.locator('.partner-lead-board h1')).toBeFocused();
});
