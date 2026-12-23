import { test, expect } from '@playwright/test';
import { registrationContentFixture } from '../e2e/support/test-data.js';

async function openCandidatePanel(page, { initialLink = false, conflict = false, status = 'NEW' } = {}) {
  const requestId = 'staffing-request';
  const catalogCv = { id: 'selection-cv', fileName: `${'ОбновлённоеРезюме'.repeat(12)}.pdf` };
  const candidate = { id: 'candidate-1', fullName: 'Тестовый Кандидат', role: 'Разработчик'.repeat(12),
    code: 'CAND-01', grade: 'Senior', availability: 'AVAILABLE' };
  const originalCv = { id: 'initial-cv', fileName: `${'ИсходноеРезюме'.repeat(12)}.pdf` };
  const link = { ...candidate, id: 'saved-link', candidateId: candidate.id,
    cvId: originalCv.id, cvFileName: originalCv.fileName };
  const content = registrationContentFixture();
  let state = { version: 3, status, items: initialLink ? [link] : [] };

  await page.route('**/api/v1/**', route => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    const json = (body, status = 200) => route.fulfill({ status, json: body });
    if (path === '/api/v1/auth/staff/session') {
      return json({ username: 'resource-manager', accessState: 'ACTIVE',
        permissions: ['staffing.request.manage', 'candidate.manage'] });
    }
    if (path.includes('/public/registration-content/')) return json(content);
    if (path.endsWith('/assignees')) return json([{ username: 'resource-manager', role: 'RESOURCE_MANAGER' }]);
    if (path === '/api/v1/auth/csrf') return json({ token: 'csrf', headerName: 'X-XSRF-TOKEN' });
    if (path === '/api/v1/admin/staffing-requests') {
      return json({ items: [{ id: requestId, number: 'SR-002', title: 'Заявка на разработчика', headcount: 1,
        status: state.status, createdAt: '2026-10-06T08:00:00Z', assignedResourceManagerUsername: 'resource-manager',
        version: state.version }], size: 20, page: 0, total: 1 });
    }
    if (path === `/api/v1/admin/staffing-requests/${requestId}/candidates`) {
      if (request.method() === 'POST') {
        expect(request.postDataJSON()).toEqual({
          candidateId: candidate.id, cvId: catalogCv.id, expectedVersion: state.version,
        });
        if (conflict) return json({ code: 'CONCURRENT_MODIFICATION' }, 409);
        state = { ...state, version: state.version + 1,
          items: [{ ...link, cvId: catalogCv.id, cvFileName: catalogCv.fileName }] };
      }
      return json(state);
    }
    if (path.endsWith('/saved-link/partner-copy')) {
      expect(url.searchParams.get('expectedVersion')).toBe(String(state.version));
      state = { ...state, version: state.version + 1,
        items: [{ ...link, partnerCopy: { id: 'checked-copy', fileName: 'Копия.pdf' } }] };
      return json(state);
    }
    if (path.endsWith('/candidates/complete')) {
      expect(request.postDataJSON()).toEqual({ expectedVersion: state.version });
      state = { ...state, version: state.version + 1, status: 'CV_SENT' };
      return json(state);
    }
    if (path === '/api/v1/admin/candidates') {
      expect(url.searchParams.get('availability')).toBe('AVAILABLE');
      return json({ items: [candidate], page: 0, size: 8, total: 1 });
    }
    if (path === `/api/v1/admin/candidates/${candidate.id}`) return json({ ...candidate, cv: catalogCv });
    return json({}, 404);
  });

  await page.goto('/staff/staffing-requests');
  await page.getByRole('button', { name: 'Кандидаты', exact: true }).click();
  return { panel: page.getByRole('region', { name: 'Кандидаты' }), catalogCv, link };
}

for (const [width, height] of [[1024, 800], [1280, 800], [1440, 900], [1920, 1080]]) {
  test(`candidate panel fits long profile and attachment names at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height });
    const { panel, link } = await openCandidatePanel(page, { initialLink: true });
    const attached = panel.getByRole('list', { name: 'Прикреплённые кандидаты' });
    await expect(attached.getByText(link.cvFileName)).toBeVisible();
    await expect(panel.getByRole('list', { name: 'Результаты поиска' })).toHaveCount(0);
    await panel.getByRole('searchbox').fill('Тестовый Кандидат');
    await expect(panel.getByRole('list', { name: 'Результаты поиска' }).getByText('Уже прикреплён')).toBeVisible();
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
    const file = await attached.getByText(link.cvFileName).boundingBox();
    const button = await attached.getByRole('button', { name: 'Скачать CV' }).boundingBox();
    expect(file.x + file.width).toBeLessThanOrEqual(button.x);
  });
}

test('candidate list refreshes after conflict and requires selection again', async ({ page }) => {
  const { panel, catalogCv } = await openCandidatePanel(page, { conflict: true });
  await expect(panel.getByText('Кандидаты ещё не прикреплены')).toBeVisible();
  await panel.getByRole('searchbox').fill('Тестовый Кандидат');
  const results = panel.getByRole('list', { name: 'Результаты поиска' });
  await results.getByRole('button', { name: 'Выбрать' }).click();
  await expect(results.getByText(catalogCv.fileName)).toBeVisible();
  await results.getByRole('button', { name: 'Прикрепить CV' }).click();
  await expect(panel.getByRole('alert')).toContainText('Данные изменились');
  await expect(results.getByRole('button', { name: 'Выбрать' })).toBeDisabled();
  await panel.getByRole('button', { name: 'Обновить список кандидатов' }).click();
  await expect(results.getByRole('button', { name: 'Выбрать' })).toBeEnabled();
  await expect(results.getByRole('button', { name: 'Прикрепить CV' })).toHaveCount(0);
});

test('the responsible manager can deliver a previously completed selection in the same panel', async ({ page }) => {
  const { panel } = await openCandidatePanel(page, { initialLink: true, status: 'SELECTION_COMPLETED' });
  await expect(panel.getByRole('searchbox')).toHaveCount(0);
  const transfer = panel.getByRole('button', { name: 'Передать CV партнёру' });
  await expect(transfer).toBeDisabled();
  await panel.getByLabel(/CV для партнёра/).setInputFiles({
    name: 'Копия.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.7'),
  });
  await expect(transfer).toBeEnabled();
  await transfer.click();
  await expect(panel.getByRole('status')).toContainText('Резюме переданы партнёру');
  await expect(transfer).toHaveCount(0);
});
