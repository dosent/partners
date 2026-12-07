import { request } from '@playwright/test';
import { E2E_BASE_URL } from './support/base-url.js';
import { resolve } from 'node:path';
import { startE2eStack, stopE2eStack } from './support/compose.js';
import { redactGeneratedDevelopmentPassword } from './support/redact-service-log.js';

export default async function globalSetup() {
  try {
    await startE2eStack();
    await enablePortalForPartnerScenarios();
  } catch (error) {
    try {
      const reportDir = resolve(process.cwd(), process.env.PLAYWRIGHT_REPORT_DIR ?? 'playwright-report');
      try {
        await stopE2eStack(reportDir);
      } finally {
        await redactGeneratedDevelopmentPassword(reportDir);
      }
    } catch (cleanupError) {
      error.message += `\nE2E stack cleanup also failed: ${cleanupError.message}`;
    }
    throw error;
  }
}

async function enablePortalForPartnerScenarios() {
  const api = await request.newContext({ baseURL: E2E_BASE_URL });
  async function requireSuccess(response) {
    if (!response.ok()) throw new Error(`E2E portal setup failed: HTTP ${response.status()} for ${response.url()}`);
    return response.json();
  }
  async function csrf() {
    const { headerName, token } = await requireSuccess(await api.get('/api/v1/auth/csrf'));
    return { [headerName]: token };
  }
  try {
    const publicMode = await requireSuccess(await api.get('/api/v1/public/portal-mode'));
    if (publicMode.mode !== 'LANDING') throw new Error('Fresh E2E portal did not start in landing mode');
    const login = await api.post('/api/v1/auth/staff/login', {
      data: { username: 'ivan.neshin', password: 'e2e-password' }, headers: await csrf(),
    });
    await requireSuccess(login);
    const setting = await requireSuccess(await api.get('/api/v1/admin/portal-mode'));
    await requireSuccess(await api.put('/api/v1/admin/portal-mode', {
      data: { mode: 'PORTAL', expectedVersion: setting.version }, headers: await csrf(),
    }));
  } finally {
    await api.dispose();
  }
}
