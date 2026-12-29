import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';
import { expect, test, completePartnerOAuth, ensurePublishedTestContent, loginAsStaff } from './support/fixtures.js';
import { syntheticCandidateCv, syntheticCandidateData, syntheticPartnerData, uniqueFixtureId } from './support/test-data.js';
import { E2E_BASE_URL } from './support/base-url.js';
import { expectModalFocus } from '../tests/support/modal-focus.js';
import { expectDesktopLayout } from './support/desktop-layout.js';

const api = {
  applications: '/api/v1/admin/partner-applications?page=0&size=100',
  leads: '/api/v1/partner/leads',
  leadsWithAttachment: '/api/v1/partner/leads/with-attachment',
  board: '/api/v1/partner/leads/board',
};

function simulateLeadWithoutJiraIssue(id) {
  const result = execFileSync('docker', [
    'compose', '-f', 'compose.e2e.yaml', 'exec', '-T', 'postgres',
    'psql', '-X', '-v', 'ON_ERROR_STOP=1', '-v', `lead_id=${id}`, '-U', 'partners_e2e', '-d', 'partners_e2e',
  ], {
    input: "UPDATE partner_lead SET jira_issue_key = NULL WHERE id = :'lead_id';",
    encoding: 'utf8',
  });
  expect(result.trim()).toBe('UPDATE 1');
}

async function csrfHeaders(request) {
  const response = await request.get('/api/v1/auth/csrf');
  expect(response.ok(), `CSRF endpoint returned HTTP ${response.status()}: ${await response.text()}`).toBeTruthy();
  const csrf = await response.json();
  return {
    [csrf.headerName ?? 'X-XSRF-TOKEN']: csrf.token,
  };
}

async function applicationIds(request) {
  const response = await request.get(api.applications);
  expect(response.ok()).toBeTruthy();
  return new Set((await response.json()).items.map(item => item.id));
}

async function registerAndApprovePartner(browser, staffPage, partner) {
  const previousIds = await applicationIds(staffPage.context().request);
  const context = await browser.newContext({ baseURL: E2E_BASE_URL });
  let approvedContext;
  const page = await context.newPage();
  try {
    await page.goto('/');
    await page.getByRole('button', { name: 'Стать партнёром' }).click();
    await expect(page).toHaveURL(/\/registration$/);
    const authLink = page.getByRole('link', { name: 'Войти через Яндекс ID' });
    await expect(authLink).toBeVisible();
    const startPath = await authLink.getAttribute('href');
    await completePartnerOAuth(page, partner.subject, startPath);
    await expect(page.getByRole('heading', { name: 'Заявка на партнёрство' })).toBeVisible();
    await page.locator('input[name="fullName"]').fill(partner.fullName);
    await page.locator('input[name="email"]').fill(partner.email);
    await page.locator('input[name="phone"]').fill(partner.phone);
    await page.locator('input[name="region"]').fill(partner.region);
    await page.locator('input[name="offerAccepted"]').check();
    await page.locator('input[name="privacyAccepted"]').check();
    await page.getByRole('button', { name: 'Отправить заявку' }).click();
    await expect(page.getByRole('heading', { name: 'Ручная проверка' })).toBeVisible();

    let applicationId;
    await expect.poll(async () => {
      const ids = await applicationIds(staffPage.context().request);
      const found = [...ids].filter(id => !previousIds.has(id));
      applicationId = found.length === 1 ? found[0] : undefined;
      return found.length;
    }).toBe(1);
    await staffPage.goto('/staff/moderation');
    await staffPage.getByRole('button', { name: 'Обновить' }).click();
    await staffPage.getByRole('button', { name: new RegExp(applicationId) }).click();
    await expect(staffPage.getByRole('heading', { name: 'Физическое лицо' })).toBeVisible();
    await staffPage.getByRole('button', { name: 'Одобрить' }).click();
    await expect(staffPage.getByRole('status')).toContainText('Решение сохранено');
    approvedContext = await browser.newContext({ baseURL: E2E_BASE_URL });
    const approvedPage = await approvedContext.newPage();
    await completePartnerOAuth(approvedPage, partner.subject);
    await expect(approvedPage.getByRole('navigation', { name: 'Партнёрский портал' })).toBeVisible();
    await context.close();
    return { context: approvedContext, page: approvedPage };
  } catch (error) {
    await approvedContext?.close().catch(() => {});
    await context.close().catch(() => {});
    throw error;
  }
}

function newLead(partner, suffix = uniqueFixtureId()) {
  return {
    companyName: `Тестовая компания ${suffix}`,
    domainOrTaxId: `${suffix}.example.test`,
    requestSummary: `Проверка процесса ${suffix}`,
    budgetAmount: '1250000',
    budgetCurrency: 'RUB',
    plannedStartAt: '2026-12-01',
    decisionMakerName: partner.fullName,
    decisionMakerEmail: partner.email,
    description: `Синтетический запрос для E2E ${suffix}`,
  };
}

async function createLeadViaApi(request, partner, suffix) {
  const response = await request.post(api.leads, {
    data: newLead(partner, suffix),
    headers: await csrfHeaders(request),
  });
  if (!response.ok()) throw new Error(`Lead fixture creation failed: HTTP ${response.status()} ${await response.text()}`);
  return response.json();
}

async function createLeadWithAttachment(request, partner, suffix, file, endpoint = api.leadsWithAttachment) {
  return request.post(endpoint, {
    headers: await csrfHeaders(request),
    multipart: {
      request: { name: 'request.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify(newLead(partner, suffix))) },
      attachment: file,
    },
  });
}

async function replaceStaffRoles(request, username, roles) {
  const response = await request.put(`/api/v1/admin/staff-access/users/${encodeURIComponent(username)}/roles`, {
    data: { roles }, headers: await csrfHeaders(request),
  });
  expect(response.status(), `replace roles for ${username}`).toBe(200);
}

test('staffing request assignment persists and enforces staff roles without partner disclosure', async ({ page }) => {
  test.setTimeout(300_000);
  const browser = page.context().browser();
  const adminContext = await browser.newContext({ baseURL: E2E_BASE_URL });
  let approvedPartner;
  let managerContext;
  let unauthorizedContext;
  try {
    const adminPage = await adminContext.newPage();
    await loginAsStaff(adminPage, 'ivan.neshin');
    await ensurePublishedTestContent(adminContext.request);
    const firstManager = uniqueFixtureId();
    const secondManager = uniqueFixtureId();
    const unauthorizedUsername = uniqueFixtureId();
    await replaceStaffRoles(adminContext.request, firstManager, ['RESOURCE_MANAGER']);
    await replaceStaffRoles(adminContext.request, secondManager, ['RESOURCE_MANAGER']);
    await replaceStaffRoles(adminContext.request, unauthorizedUsername, ['PARTNER_MANAGER']);

    const partner = syntheticPartnerData();
    approvedPartner = await registerAndApprovePartner(browser, adminPage, partner);
    const lead = await createLeadViaApi(approvedPartner.context.request, partner, `assignment-${partner.id.slice(-8)}`);
    const partnerPage = approvedPartner.page;
    // HTTP staging does not expose randomUUID; keep the real getRandomValues API.
    await partnerPage.evaluate(() => {
      Object.defineProperty(crypto, 'randomUUID', { value: undefined, configurable: true });
    });
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Заявки на специалистов' }).click();
    await partnerPage.getByRole('button', { name: 'Создать заявку' }).click();
    await partnerPage.getByLabel(/Проект \/ лид/).selectOption(lead.id);
    const title = `Backend assignment ${partner.id.slice(-8)}`;
    await partnerPage.getByLabel(/Должность \/ роль/).fill(title);
    await partnerPage.getByLabel(/Количество специалистов/).fill('2');
    await partnerPage.getByLabel('Уровень').selectOption('Middle+');
    await partnerPage.getByLabel(/Обязательные навыки и стек/).fill('Java, Spring Boot');
    await partnerPage.getByLabel(/Задачи и ожидания/).fill('Разработка синтетического проекта для E2E.');
    await partnerPage.getByLabel(/Загрузка, часов в неделю/).fill('40');
    await partnerPage.getByLabel('Формат работы').selectOption('REMOTE');
    await partnerPage.getByLabel('Город \/ страна').fill('Удалённо');
    await partnerPage.getByLabel('Ожидаемая дата подключения').fill('2026-12-15');
    await partnerPage.getByRole('button', { name: 'Отправить заявку' }).click();
    await expect(partnerPage.getByText('Заявка сохранена', { exact: true })).toBeVisible();
    await expect(partnerPage.getByRole('alert')).toHaveCount(0);
    const createdResponse = await approvedPartner.context.request.get('/api/v1/partner/staffing-requests');
    expect(createdResponse.status()).toBe(200);
    const createdItems = (await createdResponse.json()).items;
    expect(createdItems).toHaveLength(1);
    const staffingRequest = createdItems[0];
    expect(staffingRequest.role.title).toBe(title);
    const assignmentPath = `/api/v1/admin/staffing-requests/${staffingRequest.id}/assignment`;

    managerContext = await browser.newContext({ baseURL: E2E_BASE_URL });
    const managerPage = await managerContext.newPage();
    const managerSession = await loginAsStaff(managerPage, firstManager);
    expect(managerSession.permissions).toContain('staffing.request.manage');
    await managerPage.getByRole('link', { name: 'Заявки на специалистов' }).click();
    await expect(managerPage).toHaveURL('/staff/staffing-requests');
    const row = managerPage.getByRole('article').filter({ has: managerPage.getByRole('heading', { name: title, exact: true }) });
    const selector = row.getByRole('combobox', { name: `Ответственный для заявки ${staffingRequest.number}` });
    await expect(row).toContainText('Ответственный: Не назначен');
    const initialQueueResponse = await managerContext.request.get('/api/v1/admin/staffing-requests');
    expect(initialQueueResponse.status()).toBe(200);
    const initialItem = (await initialQueueResponse.json()).items.find(item => item.id === staffingRequest.id);
    expect(initialItem).toMatchObject({ assignedResourceManagerUsername: null, version: 0 });
    const candidatesResponse = await managerContext.request.get('/api/v1/admin/staffing-requests/assignees');
    expect(candidatesResponse.status()).toBe(200);
    const candidates = await candidatesResponse.json();
    expect(candidates).toEqual(expect.arrayContaining([
      { username: firstManager, role: 'RESOURCE_MANAGER' },
      { username: secondManager, role: 'RESOURCE_MANAGER' },
    ]));
    expect(candidates.every(candidate => candidate.role === 'RESOURCE_MANAGER')).toBe(true);
    expect(candidates.map(candidate => candidate.username)).not.toContain(unauthorizedUsername);

    for (const username of [uniqueFixtureId(), unauthorizedUsername]) {
      const invalid = await managerContext.request.put(assignmentPath, {
        data: { username, expectedVersion: 0 }, headers: await csrfHeaders(managerContext.request),
      });
      expect(invalid.status(), `reject ineligible assignee ${username}`).toBe(400);
    }

    unauthorizedContext = await browser.newContext({ baseURL: E2E_BASE_URL });
    const unauthorizedPage = await unauthorizedContext.newPage();
    const unauthorizedSession = await loginAsStaff(unauthorizedPage, unauthorizedUsername);
    expect(unauthorizedSession.accessState).toBe('ACTIVE');
    expect(unauthorizedSession.permissions).not.toContain('staffing.request.manage');
    await expect(unauthorizedPage.getByRole('link', { name: 'Заявки на специалистов' })).toHaveCount(0);
    await unauthorizedPage.goto('/staff/staffing-requests');
    await expect(unauthorizedPage.getByRole('heading', { name: 'Недостаточно прав' })).toBeVisible();
    await expect(unauthorizedPage.getByRole('combobox')).toHaveCount(0);
    for (const path of ['/api/v1/admin/staffing-requests', '/api/v1/admin/staffing-requests/assignees']) {
      const denied = await unauthorizedContext.request.get(path);
      expect(denied.status()).toBe(403);
      expect(await denied.text()).not.toContain(title);
    }
    const deniedAssignment = await unauthorizedContext.request.put(assignmentPath, {
      data: { username: firstManager, expectedVersion: 0 }, headers: await csrfHeaders(unauthorizedContext.request),
    });
    expect(deniedAssignment.status()).toBe(403);

    for (const [username, version] of [[firstManager, 1], [secondManager, 2], [null, 3], [secondManager, 4]]) {
      if (username === null) await row.getByRole('button', { name: 'Снять назначение' }).click();
      else {
        await selector.selectOption(username);
        await row.getByRole('button', { name: 'Сохранить назначение' }).click();
      }
      await expect(managerPage.getByRole('status')).toContainText(username === null ? 'снято' : 'сохранён');
      await managerPage.reload();
      await expect(row).toContainText(`Ответственный: ${username ?? 'Не назначен'}`);
      await expect(selector).toHaveValue(username ?? '');
      const queueResponse = await managerContext.request.get('/api/v1/admin/staffing-requests');
      expect(queueResponse.status()).toBe(200);
      expect((await queueResponse.json()).items.find(item => item.id === staffingRequest.id))
        .toMatchObject({ assignedResourceManagerUsername: username, version });
      // The partner projection must remain private even while an assignment exists.
      for (const path of ['/api/v1/partner/staffing-requests', `/api/v1/partner/staffing-requests/${staffingRequest.id}`]) {
        const partnerResponse = await approvedPartner.context.request.get(path);
        expect(partnerResponse.status()).toBe(200);
        const projection = await partnerResponse.json();
        expect(JSON.stringify(projection)).not.toContain('assignedResourceManagerUsername');
        expect(JSON.stringify(projection)).not.toContain(firstManager);
        expect(JSON.stringify(projection)).not.toContain(secondManager);
      }
    }

    await replaceStaffRoles(adminContext.request, secondManager, []);
    await managerPage.reload();
    await expect(row).toContainText(`Ответственный: ${secondManager}`);
    await expect(selector).toHaveValue(secondManager);
    await expect(selector.locator(`option[value="${secondManager}"]`)).toBeDisabled();
    await expect(row.getByRole('button', { name: 'Сохранить назначение' })).toBeDisabled();
    const revokedCandidates = await managerContext.request.get('/api/v1/admin/staffing-requests/assignees');
    expect(revokedCandidates.status()).toBe(200);
    expect((await revokedCandidates.json()).map(candidate => candidate.username)).not.toContain(secondManager);
    const preservedQueue = await managerContext.request.get('/api/v1/admin/staffing-requests');
    expect(preservedQueue.status()).toBe(200);
    expect((await preservedQueue.json()).items.find(item => item.id === staffingRequest.id))
      .toMatchObject({ assignedResourceManagerUsername: secondManager, version: 4 });
    const revokedAssignment = await managerContext.request.put(assignmentPath, {
      data: { username: secondManager, expectedVersion: 4 }, headers: await csrfHeaders(managerContext.request),
    });
    expect(revokedAssignment.status()).toBe(400);
    await selector.selectOption(firstManager);
    await row.getByRole('button', { name: 'Сохранить назначение' }).click();
    await expect(managerPage.getByRole('status')).toContainText('сохранён');
    await managerPage.reload();
    await expect(row).toContainText(`Ответственный: ${firstManager}`);
    const replacedQueue = await managerContext.request.get('/api/v1/admin/staffing-requests');
    expect(replacedQueue.status()).toBe(200);
    expect((await replacedQueue.json()).items.find(item => item.id === staffingRequest.id))
      .toMatchObject({ assignedResourceManagerUsername: firstManager, version: 5 });
    await row.getByRole('button', { name: 'Снять назначение' }).click();
    await expect(managerPage.getByRole('status')).toContainText('снято');
    await managerPage.reload();
    await expect(row).toContainText('Ответственный: Не назначен');
    const clearedQueue = await managerContext.request.get('/api/v1/admin/staffing-requests');
    expect(clearedQueue.status()).toBe(200);
    expect((await clearedQueue.json()).items.find(item => item.id === staffingRequest.id))
      .toMatchObject({ assignedResourceManagerUsername: null, version: 6 });
  } finally {
    if (unauthorizedContext) await unauthorizedContext.close().catch(() => {});
    if (managerContext) await managerContext.close().catch(() => {});
    if (approvedPartner) await approvedPartner.context.close().catch(() => {});
    await adminContext.close().catch(() => {});
  }
});

test('assigned Resource Manager links a catalog candidate and completes selection with a separate partner CV', async ({ browser }) => {
  test.setTimeout(300_000);
  const admin = await browser.newContext({ baseURL: E2E_BASE_URL });
  const first = await browser.newContext({ baseURL: E2E_BASE_URL });
  const second = await browser.newContext({ baseURL: E2E_BASE_URL });
  let otherPartner;
  let approvedPartner;
  try {
    const adminPage = await admin.newPage();
    await loginAsStaff(adminPage, 'ivan.neshin');
    await ensurePublishedTestContent(admin.request);
    const firstManager = uniqueFixtureId();
    const secondManager = uniqueFixtureId();
    await replaceStaffRoles(admin.request, firstManager, ['RESOURCE_MANAGER']);
    await replaceStaffRoles(admin.request, secondManager, ['RESOURCE_MANAGER']);

    const partner = syntheticPartnerData();
    approvedPartner = await registerAndApprovePartner(browser, adminPage, partner);
    const partnerRequest = approvedPartner.context.request;
    const lead = await createLeadViaApi(partnerRequest, partner);
    const title = `Staffing CV ${partner.id.slice(-8)}`;
    const staffingPath = '/api/v1/partner/staffing-requests';
    const createStaffing = await partnerRequest.post(staffingPath, {
      headers: { ...await csrfHeaders(partnerRequest), 'Idempotency-Key': randomUUID() },
      data: {
        leadId: lead.id,
        role: { title, headcount: 2, grade: 'Middle+', requiredSkills: ['Java'], taskDescription: 'Synthetic E2E project' },
        work: { hoursPerWeek: 40, mode: 'REMOTE', location: 'Удалённо', startDateFlexible: true },
        selection: { interviewRequired: true, screeningRequired: false, cvRequired: true },
      },
    });
    expect(createStaffing.status(), await createStaffing.text()).toBe(200);
    const staffing = await createStaffing.json();
    const candidatesPath = '/api/v1/admin/candidates';
    const staffPath = `/api/v1/admin/staffing-requests/${staffing.id}`;
    const linksPath = `${staffPath}/candidates`;
    const profile = { ...syntheticCandidateData(), fullName: `Тестовый Кандидат ${uniqueFixtureId()}` };
    const initialCv = syntheticCandidateCv('Первое CV (Java).pdf');
    const page = await first.newPage();
    const nextPage = await second.newPage();
    await loginAsStaff(page, firstManager);
    await loginAsStaff(nextPage, secondManager);
    const createCandidate = await first.request.post(candidatesPath, {
      headers: { ...await csrfHeaders(first.request), 'Idempotency-Key': randomUUID() },
      multipart: {
        profile: { name: 'profile.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify(profile)) },
        cv: initialCv,
      },
    });
    expect(createCandidate.status(), await createCandidate.text()).toBe(201);
    const candidate = await createCandidate.json();

    await page.goto('/staff/staffing-requests');
    const requestRow = view => view.getByRole('article').filter({
      has: view.getByRole('heading', { name: title, exact: true }),
    });
    const row = requestRow(page);
    const openCandidates = row.getByRole('button', { name: 'Кандидаты', exact: true });
    await expect(row).toContainText('Ответственный: Не назначен');
    await expect(openCandidates).toHaveCount(0);
    expect((await first.request.get(linksPath)).status()).toBe(403);
    const unassignedLink = await first.request.post(linksPath, {
      headers: await csrfHeaders(first.request),
      data: { candidateId: candidate.id, cvId: candidate.cv.id, expectedVersion: 0 },
    });
    expect(unassignedLink.status()).toBe(403);

    const assignee = row.getByRole('combobox', { name: `Ответственный для заявки ${staffing.number}` });
    await assignee.selectOption(firstManager);
    await row.getByRole('button', { name: 'Сохранить назначение' }).click();
    await expect(row).toContainText(`Ответственный: ${firstManager}`);
    const inProgress = await partnerRequest.get(staffingPath);
    expect((await inProgress.json()).items.find(item => item.id === staffing.id))
      .toMatchObject({ progress: 'IN_SELECTION' });
    await openCandidates.click();
    const panel = page.getByRole('region', { name: 'Кандидаты', exact: true });
    await expect(panel.getByRole('button', { name: 'Завершить подбор и передать CV' })).toBeDisabled();
    await panel.getByRole('searchbox', { name: 'Поиск кандидатов' }).fill(profile.fullName);
    await panel.getByRole('button', { name: 'Выбрать', exact: true }).click();
    await expect(panel.getByText(initialCv.name, { exact: true })).toBeVisible();
    await panel.getByRole('button', { name: 'Прикрепить CV', exact: true }).click();
    await expect(panel.getByRole('button', { name: 'Скачать CV', exact: true })).toBeVisible();

    const links = await first.request.get(linksPath);
    expect(links.status()).toBe(200);
    const persisted = await links.json();
    expect(persisted.items).toMatchObject([{ candidateId: candidate.id, cvId: candidate.cv.id }]);
    await expect(panel.getByText('Уже прикреплён')).toBeVisible();
    await expect(panel.getByRole('searchbox')).toHaveValue(profile.fullName);
    const cvPath = `${linksPath}/${persisted.items[0].id}/cv`;
    const previewPath = `${cvPath}?preview=true`;
    await expect(panel.getByRole('link', { name: initialCv.name })).toHaveAttribute('href', previewPath);
    const preview = await first.request.get(previewPath);
    expect(preview.headers()['content-disposition']).toMatch(/^inline/);
    expect(await preview.body()).toEqual(initialCv.buffer);
    await first.grantPermissions(['clipboard-read', 'clipboard-write']);
    await panel.getByRole('button', { name: 'Скопировать ссылку' }).click();
    await expect(panel.getByRole('status')).toContainText('Ссылка на CV скопирована');
    expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(new URL(previewPath, E2E_BASE_URL).href);
    const replacement = syntheticCandidateCv('Новое CV.pdf');
    const replaceCv = await first.request.put(`${candidatesPath}/${candidate.id}/cv`, {
      headers: await csrfHeaders(first.request),
      multipart: { expectedVersion: String(candidate.version), cv: replacement },
    });
    expect(replaceCv.status(), await replaceCv.text()).toBe(200);
    expect((await replaceCv.json()).cv.fileName).toBe(replacement.name);

    await page.reload();
    await openCandidates.click();
    const oldCv = panel.getByRole('button', { name: 'Скачать CV', exact: true });
    await expect(panel.getByText(initialCv.name, { exact: true })).toBeVisible();
    for (const width of [1024, 1280, 1440, 1920]) {
      await page.setViewportSize({ width, height: 900 });
      await expectDesktopLayout(page, 'Скачать CV');
    }
    const downloadReady = page.waitForEvent('download');
    await oldCv.click();
    const download = await downloadReady;
    expect(download.suggestedFilename()).toBe(initialCv.name);
    expect(await readFile(await download.path())).toEqual(initialCv.buffer);

    // Reassignment must use the version returned after the candidate was attached.
    await assignee.selectOption(secondManager);
    await row.getByRole('button', { name: 'Сохранить назначение' }).click();
    await expect(row).toContainText(`Ответственный: ${secondManager}`);
    await expect(openCandidates).toHaveCount(0);
    expect((await first.request.get(linksPath)).status()).toBe(403);
    expect((await first.request.get(cvPath)).status()).toBe(403);

    const partnerView = await partnerRequest.get(`${staffingPath}/${staffing.id}`);
    expect(partnerView.status()).toBe(200);
    const projection = await partnerView.text();
    expect(projection).not.toContain(candidate.id);
    expect(projection).not.toContain(profile.fullName);
    expect(projection).not.toContain(initialCv.name);
    for (const path of [linksPath, cvPath]) {
      expect([401, 403]).toContain((await partnerRequest.get(path)).status());
    }

    await nextPage.goto('/staff/staffing-requests');
    await requestRow(nextPage).getByRole('button', { name: 'Кандидаты', exact: true }).click();
    const nextPanel = nextPage.getByRole('region', { name: 'Кандидаты', exact: true });
    await expect(nextPanel.getByText(initialCv.name, { exact: true })).toBeVisible();
    const inherited = await second.request.get(cvPath);
    expect(inherited.status()).toBe(200);
    expect(await inherited.body()).toEqual(initialCv.buffer);
    const discardedCv = syntheticCandidateCv('Черновик партнёрского CV.pdf');
    await nextPanel.getByLabel(/CV для партнёра/).setInputFiles(discardedCv);
    await expect(nextPanel.getByRole('link', { name: `CV для партнёра · ${discardedCv.name}` })).toBeVisible();
    const removedCopy = (await (await second.request.get(linksPath)).json()).items[0].partnerCopy.id;
    await nextPanel.getByRole('button', { name: 'Убрать', exact: true }).click();
    await expect(nextPanel.getByText(initialCv.name, { exact: true })).toHaveCount(0);
    expect((await second.request.get(`${linksPath}/partner-copies/${removedCopy}`)).status()).toBe(404);
    expect((await second.request.get(cvPath)).status()).toBe(404);
    const currentCv = await second.request.get(`${candidatesPath}/${candidate.id}/cv`);
    expect(currentCv.status()).toBe(200);
    expect(await currentCv.body()).toEqual(replacement.buffer);

    const complete = nextPanel.getByRole('button', { name: 'Завершить подбор и передать CV' });
    await expect(complete).toBeDisabled();
    await nextPanel.getByRole('searchbox').fill(profile.fullName);
    await nextPanel.getByRole('button', { name: 'Выбрать', exact: true }).click();
    await nextPanel.getByRole('button', { name: 'Прикрепить CV' }).click();
    await expect(complete).toBeDisabled();

    const resumesPath = `${staffingPath}/${staffing.id}/candidate-resumes`;
    const incomplete = await (await second.request.get(linksPath)).json();
    const missingCopy = await second.request.post(`${linksPath}/complete`, {
      headers: await csrfHeaders(second.request), data: { expectedVersion: incomplete.version },
    });
    expect(missingCopy.status()).toBe(409);
    expect(await (await partnerRequest.get(resumesPath)).json()).toEqual([]);
    const partnerPage = approvedPartner.page;
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Заявки на специалистов' }).click();
    const partnerCard = partnerPage.getByRole('article').filter({ hasText: title });
    await expect(partnerCard).toContainText('Идёт подбор');
    await expect(partnerCard.getByRole('region', { name: 'Резюме кандидатов' })).toHaveCount(0);

    const outgoing = replacement;
    const profileAfterAttach = await (await second.request.get(`${candidatesPath}/${candidate.id}`)).json();
    const updateAfterAttach = await second.request.put(`${candidatesPath}/${candidate.id}/cv`, {
      headers: await csrfHeaders(second.request),
      multipart: { expectedVersion: String(profileAfterAttach.version), cv: syntheticCandidateCv('Текущая версия в каталоге.pdf') },
    });
    expect(updateAfterAttach.status()).toBe(200);
    await nextPanel.getByRole('button', { name: 'Использовать прикреплённое CV' }).click();
    await expect(nextPanel.getByRole('link', { name: `CV для партнёра · ${outgoing.name}` })).toBeVisible();
    const draft = await (await second.request.get(linksPath)).json();
    const copyId = draft.items[0].partnerCopy.id;
    const downloadPath = `${resumesPath}/${copyId}`;
    expect((await partnerRequest.get(downloadPath)).status()).toBe(404);

    await expect(complete).toBeEnabled();
    await complete.click();
    await expect(requestRow(nextPage)).toContainText('Резюме отправлены');
    await expect(nextPanel.getByRole('button', { name: 'Убрать', exact: true })).toHaveCount(0);
    await expect(nextPanel.getByRole('searchbox')).toHaveCount(0);
    const replay = await second.request.post(`${linksPath}/complete`, {
      headers: await csrfHeaders(second.request), data: { expectedVersion: draft.version },
    });
    expect(replay.status()).toBe(409);

    await partnerPage.getByRole('button', { name: 'Обновить список' }).click();
    await expect(partnerCard).toContainText('Резюме отправлены');
    const publicFiles = partnerCard.getByRole('region', { name: 'Резюме кандидатов' });
    await expect(publicFiles.getByText(outgoing.name, { exact: true })).toBeVisible();
    for (const width of [1024, 1280, 1440, 1920]) {
      await partnerPage.setViewportSize({ width, height: 900 });
      await expectDesktopLayout(partnerPage, 'Создать заявку');
    }
    const downloadReadyForPartner = partnerPage.waitForEvent('download');
    await publicFiles.getByRole('link', { name: `Скачать ${outgoing.name}` }).click();
    const partnerDownload = await downloadReadyForPartner;
    expect(partnerDownload.suggestedFilename()).toBe(outgoing.name);
    expect(await readFile(await partnerDownload.path())).toEqual(outgoing.buffer);
    expect(await (await partnerRequest.get(resumesPath)).json()).toEqual([{ id: copyId, fileName: outgoing.name }]);
    otherPartner = await registerAndApprovePartner(browser, adminPage, syntheticPartnerData());
    expect([403, 404]).toContain((await otherPartner.context.request.get(downloadPath)).status());
  } finally {
    await Promise.allSettled([approvedPartner?.context.close(), first.close(), second.close(), otherPartner?.context.close(), admin.close()]);
  }
});

test('approved partner creates and manages leads on the Kanban board safely', async ({ page }) => {
  test.setTimeout(300_000);
  const browser = page.context().browser();
  const staffContext = await browser.newContext({ baseURL: E2E_BASE_URL });
  let approvedPartner;
  let unrelatedPartner;
  let unassignedStaffContext;
  try {
    const staffPage = await staffContext.newPage();
    await loginAsStaff(staffPage, 'ivan.neshin');
    await ensurePublishedTestContent(staffContext.request);

    const partner = syntheticPartnerData();
    approvedPartner = await registerAndApprovePartner(browser, staffPage, partner);
    const partnerPage = approvedPartner.page;
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Мои лиды' }).click();
    await expect(partnerPage.getByRole('heading', { name: 'Мои лиды' })).toBeVisible();

    const primaryLead = newLead(partner, `основной-${partner.id.slice(-8)}`);
    // Real backend/DB regression: desktop actions must not escape the window.
    for (const width of [1280, 1440, 1920, 1024]) {
      await partnerPage.setViewportSize({ width, height: 900 });
      await expectDesktopLayout(partnerPage, 'Добавить лид');
    }
    await partnerPage.setViewportSize({ width: 1280, height: 900 });
    await partnerPage.getByRole('button', { name: 'Добавить лид' }).first().click();
    const createDialog = partnerPage.getByRole('dialog', { name: 'Добавить лид' });
    await expect(createDialog).toBeVisible();
    await expect(createDialog.locator('[name=companyName]')).toBeFocused();
    await expectModalFocus(partnerPage, createDialog);
    await partnerPage.keyboard.press('Escape');
    await expect(createDialog).toHaveCount(0);
    const createTrigger = partnerPage.getByRole('button', { name: 'Добавить лид' }).first();
    await expect(createTrigger).toBeFocused();
    await createTrigger.click();
    await createDialog.locator('[name="companyName"]').fill(primaryLead.companyName);
    await createDialog.locator('[name="domainOrTaxId"]').fill(primaryLead.domainOrTaxId);
    await createDialog.locator('[name="requestSummary"]').fill(primaryLead.requestSummary);
    await createDialog.locator('[name="budgetAmount"]').fill(primaryLead.budgetAmount);
    await createDialog.locator('[name="budgetCurrency"]').selectOption(primaryLead.budgetCurrency);
    await createDialog.locator('[name="plannedStartAt"]').fill(primaryLead.plannedStartAt);
    await createDialog.locator('[name="decisionMakerName"]').fill(primaryLead.decisionMakerName);
    await createDialog.locator('[name="decisionMakerEmail"]').fill(primaryLead.decisionMakerEmail);
    await createDialog.locator('[name="description"]').fill(primaryLead.description);
    const fieldGeometry = await createDialog.locator('input:not([type=file]),select').evaluateAll(elements =>
      elements.map(element => ({ name: element.name, height: element.getBoundingClientRect().height })));
    for (const field of fieldGeometry) {
      expect(field.height, JSON.stringify(fieldGeometry)).toBeCloseTo(fieldGeometry[0].height, 0);
    }
    let releaseCreate;
    let createPosts = 0;
    const createGate = new Promise(resolve => { releaseCreate = resolve; });
    await partnerPage.route('**/api/v1/partner/leads', async route => {
      if (route.request().method() !== 'POST') return route.continue();
      createPosts++;
      const response = await route.fetch(); // Real backend and DB; delay delivery only.
      await createGate;
      await route.fulfill({ response });
    });
    await createDialog.getByRole('button', { name: 'Отправить лид' }).click();
    await expect.poll(() => createPosts).toBe(1);
    await partnerPage.keyboard.press('Escape');
    await partnerPage.mouse.click(1, 1);
    await expect(createDialog).toBeVisible();
    await expect(createDialog.getByRole('button', { name: 'Закрыть' })).toBeDisabled();
    await createDialog.locator('form').evaluate(el => el.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true })));
    expect(createPosts).toBe(1);
    releaseCreate();

    await expect(partnerPage.getByRole('heading', { name: 'Новый' })).toBeVisible();
    await expect(partnerPage.getByText(primaryLead.companyName)).toBeVisible();

    const createdResponse = await approvedPartner.context.request.get(api.board);
    expect(createdResponse.ok()).toBeTruthy();
    const initialBoard = await createdResponse.json();
    const newLane = initialBoard.columns.find(column => column.lane === 'NEW');
    expect(newLane.items.some(item => item.companyName === primaryLead.companyName)).toBe(true);
    const createdLead = newLane.items.find(item => item.companyName === primaryLead.companyName);
    expect(createdLead.status).toBe('NEW');

    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Заявки на специалистов' }).click();
    await expect(partnerPage.getByRole('heading', { name: 'Ваши заявки' })).toBeVisible();
    await partnerPage.getByRole('button', { name: 'Создать заявку' }).click();
    await partnerPage.getByLabel(/Проект \/ лид/).selectOption(createdLead.id);
    await partnerPage.getByLabel(/Должность \/ роль/).fill('Backend-разработчик');
    await partnerPage.getByLabel(/Количество специалистов/).fill('2');
    await partnerPage.getByLabel('Уровень').selectOption('Middle+');
    await partnerPage.getByLabel(/Обязательные навыки и стек/).fill('Java, Spring Boot');
    await partnerPage.locator('input[type="file"]').first().setInputFiles({ name: 'brief.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.7\nbrief') });
    await partnerPage.locator('input[type="file"]').first().setInputFiles({ name: 'invalid.png', mimeType: 'image/png', buffer: Buffer.from('not a supported attachment') });
    await expect(partnerPage.getByRole('alert')).toContainText('PDF или DOCX');
    await expect(partnerPage.getByLabel(/Обязательные навыки и стек/)).toHaveValue('Java, Spring Boot');
    await partnerPage.getByRole('button', { name: 'Продолжить без файла', exact: true }).click();
    const cvBytes = readFileSync(new URL('./fixtures/synthetic-cv.docx', import.meta.url));
    const briefBytes = Buffer.concat([Buffer.from('%PDF-1.7\n'), Buffer.alloc(1024 * 1024 + 1, 32)]);
    await partnerPage.locator('input[type="file"]').first().setInputFiles({ name: 'brief-over-1mb.pdf', mimeType: 'application/pdf', buffer: briefBytes });
    await partnerPage.locator('input[type="file"]').nth(1).setInputFiles({ name: 'cv-res (8).docx', mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', buffer: cvBytes });
    await partnerPage.getByLabel(/Задачи и ожидания/).fill('Разработка и развитие сервисов проекта.');
    await partnerPage.getByLabel(/Загрузка, часов в неделю/).fill('40');
    await partnerPage.getByLabel('Формат работы').selectOption('REMOTE');
    await partnerPage.getByLabel('Город \/ страна').fill('Удалённо');
    await partnerPage.getByLabel('Ожидаемая дата подключения').fill('2026-12-15');
    await partnerPage.getByLabel(/Обязательные навыки и стек/).fill(' , , ');
    await partnerPage.getByRole('button', { name: 'Отправить заявку' }).click();
    await expect(partnerPage.getByText('Проверьте это поле.')).toBeVisible();
    await partnerPage.getByLabel(/Обязательные навыки и стек/).fill('Java, Spring Boot');
    await partnerPage.getByRole('button', { name: 'Отправить заявку' }).click();
    await expect(partnerPage.getByText(/^SR-[A-F0-9]{8}$/)).toBeVisible();
    await expect(partnerPage.getByText('Заявка сохранена', { exact: true })).toBeVisible();
    await expect(partnerPage.getByRole('alert')).toHaveCount(0);
    await partnerPage.getByRole('button', { name: 'К списку заявок' }).click();
    await expect(partnerPage.getByRole('heading', { name: 'Backend-разработчик' })).toBeVisible();

    const requestsResponse = await approvedPartner.context.request.get('/api/v1/partner/staffing-requests');
    expect(requestsResponse.ok()).toBeTruthy();
    const requestItems = (await requestsResponse.json()).items;
    expect(requestItems).toHaveLength(1);
    expect(requestItems[0].role.requiredSkills).toEqual(['Java', 'Spring Boot']);
    expect(requestItems[0].status).toBe('NEW');
    const staffingRequestId = requestItems[0].id;
    const staffingDetailResponse = await approvedPartner.context.request.get(`/api/v1/partner/staffing-requests/${staffingRequestId}`);
    expect(staffingDetailResponse.ok()).toBeTruthy();
    const staffingDetail = await staffingDetailResponse.json();
    expect(staffingDetail.attachments.map(file => file.kind)).toEqual(['cv', 'sourceBrief']);
    const staffingFile = await approvedPartner.context.request.get(`/api/v1/partner/staffing-requests/${staffingRequestId}/attachments/${staffingDetail.attachments[0].id}`);
    expect(staffingFile.ok()).toBeTruthy();
    expect(await staffingFile.body()).toEqual(cvBytes);
    expect(staffingDetail.attachments[0].fileName).toBe('cv-res (8).docx');
    const briefFile = await approvedPartner.context.request.get(`/api/v1/partner/staffing-requests/${staffingRequestId}/attachments/${staffingDetail.attachments[1].id}`);
    expect(briefFile.ok()).toBeTruthy();
    expect(await briefFile.body()).toEqual(briefBytes);

    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Мои лиды' }).click();

    const search = partnerPage.getByRole('searchbox', { name: 'Поиск лидов' });
    await search.fill(primaryLead.domainOrTaxId);
    await expect(partnerPage.getByText(primaryLead.companyName)).toBeVisible();
    await expect(partnerPage.getByRole('heading', { name: 'Лиды не найдены' })).toHaveCount(0);
    await search.fill('неизвестное-запрос-нет-совпадений');
    await expect(partnerPage.getByRole('heading', { name: 'Лиды не найдены' })).toBeVisible();
    await partnerPage.getByRole('button', { name: 'Сбросить', exact: true }).click();

    const statusFilter = partnerPage.getByRole('combobox', { name: 'Фильтр по этапу' });
    await statusFilter.selectOption('DUPLICATE_REVIEW');
    await expect(partnerPage.getByRole('heading', { name: 'Проверка совпадения' })).toBeVisible();
    await expect(partnerPage.getByRole('heading', { name: 'Новый' })).toHaveCount(0);
    await statusFilter.selectOption('');
    await expect(partnerPage.getByRole('heading', { name: 'Новый' })).toBeVisible();

    // Create enough synthetic records to force a second page in NEW.
    const extraLeads = [];
    for (let index = 0; index < 21; index += 1) {
      extraLeads.push(await createLeadViaApi(
        approvedPartner.context.request, partner, `страница-${index}-${partner.id.slice(-6)}`,
      ));
    }
    await partnerPage.reload();
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Мои лиды' }).click();
    const newLaneRegion = partnerPage.getByRole('region', { name: /^Новый,/ });
    const loadMore = newLaneRegion.getByRole('button', { name: 'Показать ещё' });
    await expect(loadMore).toBeVisible();
    const cardButtons = newLaneRegion.getByRole('button', { name: /^Открыть лид / });
    const firstPageCount = await cardButtons.count();
    const pageTotal = Number((await newLaneRegion.getAttribute('aria-label')).match(/, (\d+) лидов$/)?.[1]);
    expect(pageTotal).toBeGreaterThan(firstPageCount);
    await loadMore.click();
    await expect.poll(() => cardButtons.count()).toBeGreaterThan(firstPageCount);
    await expect(newLaneRegion).toHaveAttribute('aria-label', `Новый, ${pageTotal} лидов`);

    // The details endpoint and UI expose the partner conversation only.
    await search.fill(primaryLead.companyName);
    const detailButton = newLaneRegion.getByRole('button', { name: `Открыть лид ${primaryLead.companyName}` });
    await detailButton.click();
    await expect(partnerPage.getByRole('dialog', { name: primaryLead.companyName })).toBeVisible();
    expect(await partnerPage.getByRole('dialog').evaluate(el => el.contains(document.activeElement))).toBeTruthy();
    const message = `Ответ партнёра ${partner.id.slice(-8)}`;
    await partnerPage.getByLabel('Сообщение менеджеру').fill(message);
    const messageResponsePromise = partnerPage.waitForResponse(response =>
      response.request().method() === 'POST' && response.url().endsWith(`/api/v1/partner/leads/${createdLead.id}/messages`));
    await partnerPage.getByRole('button', { name: 'Отправить сообщение' }).click();
    const messageResponse = await messageResponsePromise;
    expect(messageResponse.ok()).toBeTruthy();
    expect(await messageResponse.json()).toMatchObject({ authorType: 'PARTNER', body: message });
    await expect(partnerPage.getByText(message)).toBeVisible();
    const detailsResponse = await approvedPartner.context.request.get(`${api.leads}/${createdLead.id}`);
    expect(detailsResponse.ok()).toBeTruthy();
    const details = await detailsResponse.json();
    expect(details.id).toBe(createdLead.id);
    expect(details.companyName).toBe(primaryLead.companyName);
    expect(details.messages.some(item => item.body === message && item.authorType === 'PARTNER'),
      `Unexpected details projection: ${JSON.stringify(details)}`).toBe(true);
    expect(details).not.toHaveProperty('internalNotes');
    expect(details.messages.every(item => item.visibility !== 'INTERNAL')).toBe(true);

    const attachmentResponse = await createLeadWithAttachment(approvedPartner.context.request, partner,
      `вложение-${partner.id.slice(-8)}`, {
        name: 'brief.pdf', mimeType: 'application/pdf',
        buffer: Buffer.from('%PDF-1.7\nsynthetic E2E document'),
      });
    expect(attachmentResponse.status()).toBe(200);
    const attachedLead = await attachmentResponse.json();
    expect(attachedLead.attachments).toHaveLength(1);
    expect(attachedLead.attachments[0].scanStatus).toBe('CLEAN');
    const fileResponse = await approvedPartner.context.request.get(attachedLead.attachments[0].downloadUrl);
    expect(fileResponse.ok()).toBeTruthy();
    expect(await fileResponse.body()).toEqual(Buffer.from('%PDF-1.7\nsynthetic E2E document'));
    const legacyAttachmentResponse = await createLeadWithAttachment(approvedPartner.context.request, partner,
      `legacy-вложение-${partner.id.slice(-8)}`, {
        name: 'legacy-brief.pdf', mimeType: 'application/pdf',
        buffer: Buffer.from('%PDF-1.7\nlegacy synthetic E2E document'),
      }, api.leads);
    expect(legacyAttachmentResponse.status()).toBe(200);
    const infectedResponse = await createLeadWithAttachment(approvedPartner.context.request, partner,
      `eicar-${partner.id.slice(-8)}`, {
        name: 'infected.pdf', mimeType: 'application/pdf',
        buffer: Buffer.from('%PDF-1.7\nEICAR-STANDARD-ANTIVIRUS-TEST-FILE'),
      });
    expect(infectedResponse.status()).toBe(422);
    const invalidAttachment = await createLeadWithAttachment(approvedPartner.context.request, partner,
      `invalid-${partner.id.slice(-8)}`, {
        name: 'image.pdf', mimeType: 'application/pdf', buffer: Buffer.from('not a pdf'),
      });
    expect(invalidAttachment.status()).toBe(400);

    // Staff without LEAD_MANAGE cannot alter a lead, even with a valid LDAP-style session.
    unassignedStaffContext = await browser.newContext({ baseURL: E2E_BASE_URL });
    const unassignedStaffPage = await unassignedStaffContext.newPage();
    const unassignedCsrfHeaders = await csrfHeaders(unassignedStaffContext.request);
    const unassignedSession = await loginAsStaff(unassignedStaffPage, uniqueFixtureId());
    expect(unassignedSession.accessState).toBe('ACCESS_PENDING');
    const forbiddenStatusResponse = await unassignedStaffContext.request.post(
      `/api/v1/admin/leads/${createdLead.id}/status`,
      { data: { status: 'QUALIFICATION' }, headers: unassignedCsrfHeaders },
    );
    expect(forbiddenStatusResponse.status()).toBe(403);
    const attachPath = `/api/v1/admin/leads/${createdLead.id}/jira-issue`;
    const forbiddenAttach = await unassignedStaffContext.request.post(attachPath,
      { data: { jiraIssueKey: 'SA-343' }, headers: unassignedCsrfHeaders });
    expect(forbiddenAttach.status()).toBe(403);
    expect(await forbiddenStatusResponse.text()).not.toContain(primaryLead.companyName);
    const forbiddenQueueResponse = await unassignedStaffContext.request.get('/api/v1/admin/leads');
    expect(forbiddenQueueResponse.status()).toBe(403);
    await unassignedStaffContext.close();
    unassignedStaffContext = undefined;

    // Staff with LEAD_MANAGE processes the lead in the staff workspace.
    await staffPage.goto('/staff');
    await staffPage.getByRole('link', { name: 'Обработка лидов' }).click();
    await expect(staffPage).toHaveURL('/staff/leads');
    await expect(staffPage.getByRole('heading', { name: 'Обработка лидов' })).toBeVisible();
    await staffPage.getByRole('searchbox', { name: 'Поиск лидов' }).fill(primaryLead.companyName);
    await staffPage.getByRole('button', { name: `Открыть лид ${primaryLead.companyName}` }).click();
    await expect(staffPage.getByRole('heading', { name: primaryLead.companyName })).toBeVisible();
    await staffPage.getByLabel('Статус лида').selectOption('QUALIFICATION');
    await staffPage.getByRole('button', { name: 'Сохранить статус' }).click();
    await expect(staffPage.getByRole('status')).toContainText('Статус сохранён');
    await staffPage.getByLabel('Статус лида').selectOption('IN_WORK');
    const saveStatus = staffPage.getByRole('button', { name: 'Сохранить статус' });
    await expect(saveStatus).toBeDisabled();
    const statusPath = `/api/v1/admin/leads/${createdLead.id}/status`;
    const staffHeaders = await csrfHeaders(staffContext.request);
    const attachIssue = jiraIssueKey => staffContext.request.post(attachPath,
      { data: { jiraIssueKey }, headers: staffHeaders });
    expect((await attachIssue('SA-343')).status()).toBe(409);
    for (const data of [{ status: 'IN_WORK' }, { status: 'IN_WORK', jiraIssueKey: 'OTHER-123' }]) {
      const rejected = await staffContext.request.post(statusPath, { data, headers: staffHeaders });
      expect(rejected.status()).toBe(400);
    }
    await staffPage.getByLabel('Ключ задачи SA').fill('sa-343');
    await saveStatus.click();
    await expect(staffPage.getByText('SA-343', { exact: true })).toBeVisible();
    const publicReply = `Просим уточнить срок запуска ${partner.id.slice(-8)}.`;
    await staffPage.getByLabel('Комментарий партнёру').fill(publicReply);
    await staffPage.getByRole('button', { name: 'Отправить комментарий' }).click();
    await expect(staffPage.getByRole('status')).toContainText('Комментарий отправлен');
    const internalNote = `Внутренняя проверка ${partner.id.slice(-8)}.`;
    await staffPage.getByLabel('Внутренний комментарий').check();
    await staffPage.getByLabel('Комментарий партнёру').fill(internalNote);
    await staffPage.getByRole('button', { name: 'Отправить комментарий' }).click();
    await expect(staffPage.getByRole('status')).toContainText('Внутренний комментарий сохранён');
    await expect(staffPage.getByText(internalNote)).toBeVisible();
    const staffLeadResponse = await staffContext.request.get(`/api/v1/admin/leads/${createdLead.id}`);
    expect(staffLeadResponse.ok()).toBeTruthy();
    const staffLead = await staffLeadResponse.json();
    expect(staffLead.messages, JSON.stringify(staffLead.messages)).toEqual(expect.arrayContaining([
      expect.objectContaining({ body: publicReply, authorName: 'ivan.neshin', internal: false }),
      expect.objectContaining({ body: internalNote, authorName: 'ivan.neshin', internal: true }),
    ]));
    await staffPage.setViewportSize({ width: 390, height: 844 });
    await expect(staffPage.getByRole('heading', { name: primaryLead.companyName })).toBeVisible();
    expect(await staffPage.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
    await staffPage.setViewportSize({ width: 1280, height: 800 });
    await partnerPage.getByRole('dialog').getByRole('button', { name: 'Закрыть' }).click();
    await partnerPage.reload();
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Мои лиды' }).click();
    const inWorkLane = partnerPage.getByRole('region', { name: /^В работе,/ });
    await expect(inWorkLane.getByRole('button', { name: `Открыть лид ${primaryLead.companyName}` })).toBeVisible();
    const updatedDetailsResponse = await approvedPartner.context.request.get(`${api.leads}/${createdLead.id}`);
    expect(updatedDetailsResponse.ok()).toBeTruthy();
    const updatedDetails = await updatedDetailsResponse.json();
    expect(updatedDetails.status).toBe('IN_WORK');
    expect(updatedDetails).not.toHaveProperty('jiraIssueKey');
    expect(updatedDetails.history.some(item => item.status === 'QUALIFICATION')).toBe(true);
    expect(updatedDetails.messages.some(item => item.body === publicReply)).toBe(true);
    expect(updatedDetails.messages.some(item => item.body === internalNote)).toBe(false);

    simulateLeadWithoutJiraIssue(createdLead.id);
    await staffPage.reload();
    await staffPage.getByRole('button', { name: `Открыть лид ${primaryLead.companyName}` }).click();
    await staffPage.getByRole('button', { name: 'Привязать задачу SA' }).click();
    const saveKey = staffPage.getByRole('button', { name: 'Сохранить ключ' });
    await expect(saveKey).toBeDisabled();
    expect((await attachIssue('OTHER-90')).status()).toBe(400);
    await staffPage.getByLabel('Ключ задачи SA').fill('sa-666');
    await saveKey.click();
    await expect(staffPage.getByText('SA-666', { exact: true })).toBeVisible();
    expect((await attachIssue('sa-666')).status()).toBe(204);
    expect((await attachIssue('SA-667')).status()).toBe(409);
    const attached = await (await staffContext.request.get(`/api/v1/admin/leads/${createdLead.id}`)).json();
    expect(attached).toMatchObject({ status: 'IN_WORK', jiraIssueKey: 'SA-666', history: staffLead.history });
    const partnerWithAttachment = await (await approvedPartner.context.request.get(`${api.leads}/${createdLead.id}`)).json();
    expect(partnerWithAttachment).not.toHaveProperty('jiraIssueKey');

    const closeLead = await staffContext.request.post(statusPath, { data: { status: 'WON' }, headers: staffHeaders });
    expect(closeLead.ok()).toBeTruthy();
    simulateLeadWithoutJiraIssue(createdLead.id);
    expect((await attachIssue('SA-668')).status()).toBe(204);
    const closedWithIssue = await (await staffContext.request.get(`/api/v1/admin/leads/${createdLead.id}`)).json();
    expect(closedWithIssue).toMatchObject({ status: 'WON', jiraIssueKey: 'SA-668' });
    expect(closedWithIssue.history.map(item => item.status)).toEqual([...attached.history.map(item => item.status), 'WON']);

    // A second approved partner cannot enumerate or read this lead or its conversation.
    const second = syntheticPartnerData();
    await staffPage.goto('/staff');
    unrelatedPartner = await registerAndApprovePartner(browser, staffPage, second);
    const foreignBoard = await unrelatedPartner.context.request.get(api.board);
    expect(foreignBoard.ok()).toBeTruthy();
    expect(JSON.stringify(await foreignBoard.json())).not.toContain(primaryLead.companyName);
    const forbiddenDetail = await unrelatedPartner.context.request.get(`${api.leads}/${createdLead.id}`);
    expect([403, 404]).toContain(forbiddenDetail.status());
    expect(await forbiddenDetail.text()).not.toContain(primaryLead.companyName);
    const forbiddenMessage = await unrelatedPartner.context.request.post(`${api.leads}/${createdLead.id}/messages`, {
      data: { body: 'Несанкционированное сообщение' },
      headers: await csrfHeaders(unrelatedPartner.context.request),
    });
    expect([403, 404]).toContain(forbiddenMessage.status());
    expect(await forbiddenMessage.text()).not.toContain('Несанкционированное сообщение');
    const foreignAttachment = await unrelatedPartner.context.request.get(attachedLead.attachments[0].downloadUrl);
    expect([403, 404]).toContain(foreignAttachment.status());
    const foreignStaffingRequest = await unrelatedPartner.context.request.get(`/api/v1/partner/staffing-requests/${staffingRequestId}`);
    expect([403, 404]).toContain(foreignStaffingRequest.status());
    expect(await foreignStaffingRequest.text()).not.toContain('Java, Spring Boot');
    const foreignStaffingList = await unrelatedPartner.context.request.get('/api/v1/partner/staffing-requests');
    expect(foreignStaffingList.ok()).toBeTruthy();
    expect(JSON.stringify(await foreignStaffingList.json())).not.toContain(staffingRequestId);

    // On mobile only one lane is shown; it can be switched without horizontal overflow.
    await partnerPage.setViewportSize({ width: 390, height: 844 });
    await partnerPage.reload();
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Мои лиды' }).click();
    const lanePicker = partnerPage.getByRole('group', { name: 'Этапы лидов' });
    await expect(lanePicker).toBeVisible();
    await lanePicker.getByRole('button', { name: /В работе/ }).click();
    await expect(partnerPage.getByRole('heading', { name: 'В работе' })).toBeVisible();
    const dimensions = await partnerPage.evaluate(() => ({
      width: document.documentElement.clientWidth,
      scrollWidth: document.documentElement.scrollWidth,
      overflowingElements: [...document.querySelectorAll('body *')]
        .map(element => ({ tag: element.tagName, className: typeof element.className === 'string' ? element.className : '', right: Math.round(element.getBoundingClientRect().right), width: Math.round(element.getBoundingClientRect().width) }))
        .filter(element => element.right > document.documentElement.clientWidth + 1)
        .slice(0, 12),
    }));
    expect(dimensions.scrollWidth, JSON.stringify(dimensions)).toBeLessThanOrEqual(dimensions.width + 1);

    // An API outage is shown as an error state; it must not be replaced by demo records.
    await partnerPage.route('**/api/v1/partner/leads/board**', route =>
      route.fulfill({ status: 503, contentType: 'application/json', body: '{"message":"unavailable"}' }));
    await partnerPage.reload();
    await partnerPage.getByRole('navigation', { name: 'Партнёрский портал' })
      .getByRole('button', { name: 'Мои лиды' }).click();
    await expect(partnerPage.getByRole('alert')).toBeVisible();
    await expect(partnerPage.getByRole('button', { name: /^Открыть лид / })).toHaveCount(0);
    await expect(partnerPage.getByRole('button', { name: 'Повторить' })).toBeVisible();
  } finally {
    if (unassignedStaffContext) await unassignedStaffContext.close().catch(() => {});
    if (approvedPartner) await approvedPartner.context.close().catch(() => {});
    if (unrelatedPartner) await unrelatedPartner.context.close().catch(() => {});
    await staffContext.close().catch(() => {});
  }
});
