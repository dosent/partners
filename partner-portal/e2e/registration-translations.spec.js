import { readFile } from 'node:fs/promises';
import { expect, test, ensurePublishedTestContent, loginAsStaff } from './support/fixtures.js';
import { uniqueFixtureId } from './support/test-data.js';

const adminPath = '/api/v1/admin/registration-content';
const locales = ['ru', 'kz', 'en'];
const bundleFile = new URL('../public/translations/portal-ru-kz-en.json', import.meta.url);
const bundle = JSON.parse(await readFile(bundleFile, 'utf8'));

async function getDraft(request, locale) {
  const response = await request.get(`${adminPath}/${locale}`);
  expect(response.status()).toBe(200);
  return response.json();
}

async function csrf(request) {
  const response = await request.get('/api/v1/auth/csrf');
  expect(response.status()).toBe(200);
  const { headerName, token } = await response.json();
  return { [headerName]: token };
}

async function openEditor(page, username = 'ivan.neshin') {
  await loginAsStaff(page, username);
  await page.getByRole('button', { name: 'Тексты регистрации' }).click();
  await expect(page.getByRole('button', { name: 'Импорт JSON' })).toBeEnabled();
}

test('one file replaces test labels in all three drafts and preserves published documents', async ({ page }) => {
  const request = page.context().request;
  const snapshots = {};
  for (const locale of locales) {
    await ensurePublishedTestContent(request, locale.toUpperCase());
    snapshots[locale] = await getDraft(request, locale);
  }
  await openEditor(page);
  const fileInput = page.locator('input[type="file"]');
  await fileInput.setInputFiles({
    name: 'incomplete.json', mimeType: 'application/json',
    buffer: Buffer.from(JSON.stringify({ formatVersion: 1, locales: { ru: bundle.locales.ru } })),
  });
  await expect(page.getByRole('alert')).toContainText('RU, KZ и EN');
  await expect(page.getByRole('heading', { name: 'Предпросмотр переводов' })).toHaveCount(0);

  await expect(page.getByRole('link', { name: 'Скачать словарь RU, KZ и EN' })).toBeVisible();
  await fileInput.setInputFiles({
    name: 'portal-ru-kz-en.json', mimeType: 'application/json', buffer: await readFile(bundleFile),
  });
  await expect(page.getByRole('heading', { name: 'Предпросмотр переводов' })).toBeVisible();
  for (const locale of locales) {
    await expect(page.getByText(new RegExp(`^${locale.toUpperCase()} · изменений:`))).toBeVisible();
  }
  await page.getByRole('button', { name: 'Сохранить черновики' }).click();
  await expect(page.getByRole('status')).toContainText('Переводы сохранены в черновиках RU, KZ и EN');
  for (const locale of locales) {
    const saved = await getDraft(request, locale);
    const original = snapshots[locale];
    expect(saved.draft.strings).toEqual({ ...original.draft.strings, ...bundle.locales[locale] });
    expect(saved.draft.offers).toEqual(original.draft.offers);
    expect(saved.draft.privacyNoticeBody).toBe(original.draft.privacyNoticeBody);
    expect(saved.draft.logoAssetKey).toBe(original.draft.logoAssetKey);
    expect(saved.published).toEqual(original.published);

    await page.getByLabel('Локаль контента').selectOption(locale);
    await page.getByRole('button', { name: 'Опубликовать', exact: true }).click();
    await expect(page.getByRole('status')).toContainText('Новая версия опубликована');
    const publicResponse = await request.get(`/api/v1/public/registration-content/${locale.toUpperCase()}`);
    expect(publicResponse.status()).toBe(200);
    const published = await publicResponse.json();
    expect(published.strings['portal.profile.title']).toBe(bundle.locales[locale]['portal.profile.title']);
    expect(Object.values(published.strings).some(value => /^E2E (RU|KZ|EN) /i.test(value))).toBe(false);
    expect(published.offers.INDIVIDUAL.body).toBe(original.draft.offers.INDIVIDUAL.body);
  }

  const ru = await getDraft(request, 'ru');
  await page.getByLabel('Локаль контента').selectOption('ru');
  await expect(page.getByRole('button', { name: 'Черновик', exact: true })).toBeEnabled();
  await page.getByRole('button', { name: 'Черновик', exact: true }).click();
  await fileInput.setInputFiles({
    name: 'registration-ru-draft.json', mimeType: 'application/json',
    buffer: Buffer.from(JSON.stringify({ locale: 'ru', content: ru.draft })),
  });
  await expect(page.getByRole('status')).toContainText('Данные загружены в форму');
});

test('a concurrent update rolls back the full import and staff without permission cannot save it', async ({ page, browser, baseURL }) => {
  const request = page.context().request;
  await openEditor(page);
  const before = {};
  for (const locale of locales) {
    await ensurePublishedTestContent(request, locale.toUpperCase());
    before[locale] = await getDraft(request, locale);
  }
  await page.locator('input[type="file"]').setInputFiles({
    name: 'portal-ru-kz-en.json', mimeType: 'application/json', buffer: await readFile(bundleFile),
  });
  await expect(page.getByRole('heading', { name: 'Предпросмотр переводов' })).toBeVisible();
  const en = before.en;
  const updated = await request.put(`${adminPath}/en/draft`, {
    data: { ...en.draft, expectedDraftVersion: en.draftVersion,
      strings: { ...en.draft.strings, 'portal.custom.label': 'Custom label' } },
    headers: await csrf(request),
  });
  expect(updated.status()).toBe(200);
  await page.getByRole('button', { name: 'Сохранить черновики' }).click();
  await expect(page.getByRole('alert')).toContainText('Версия одного из черновиков изменилась');
  for (const locale of ['ru', 'kz']) {
    expect(await getDraft(request, locale)).toEqual(before[locale]);
  }
  await page.getByRole('button', { name: 'Обновить предпросмотр' }).click();
  await page.getByRole('button', { name: 'Сохранить черновики' }).click();
  await expect(page.getByRole('status')).toContainText('Переводы сохранены');
  expect((await getDraft(request, 'en')).draft.strings['portal.custom.label']).toBe('Custom label');

  const username = uniqueFixtureId();
  const grant = await request.put(`/api/v1/admin/staff-access/users/${username}/roles`, {
    data: { roles: ['PARTNER_MANAGER'] }, headers: await csrf(request),
  });
  expect(grant.status()).toBe(200);
  const manager = await browser.newContext({ baseURL });
  try {
    const session = await loginAsStaff(await manager.newPage(), username);
    expect(session.permissions).not.toContain('localization.manage');
    const response = await manager.request.put(`${adminPath}/translations`, {
      data: { locales: Object.fromEntries(locales.map(locale => [locale, {
        strings: bundle.locales[locale], expectedDraftVersion: before[locale].draftVersion,
      }])) },
      headers: await csrf(manager.request),
    });
    expect(response.status()).toBe(403);
  } finally {
    await manager.close();
  }
});
