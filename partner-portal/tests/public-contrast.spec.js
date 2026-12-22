import { test, expect } from '@playwright/test';
import { contrastSamples } from './support/contrast.js';
export const supportingText = '.public-review-note,.public-step p,.public-footer,.public-bottom-cta p:last-child,.public-staff-link';
test('public supporting text meets AA', async ({ page }) => {
  await page.route('**/api/v1/public/portal-mode', route => route.fulfill({ json: { mode: 'PORTAL' } }));
  await page.route('**/api/v1/auth/yandex/session', route => route.fulfill({ status: 401, json: {} }));
  await page.goto('/');
  const text = page.locator(supportingText);
  await expect(text).toHaveCount(7);
  for (const sample of await contrastSamples(text)) expect.soft(sample.ratio, sample.text).toBeGreaterThanOrEqual(sample.minimum);
  const link = page.locator('.public-staff-link');
  await link.hover();
  for (const sample of await contrastSamples(link)) expect(sample.ratio).toBeGreaterThanOrEqual(sample.minimum);
  await link.focus();
  await expect(link).toBeFocused();
  expect(await link.evaluate(el => getComputedStyle(el).outlineStyle)).not.toBe('none');
});
