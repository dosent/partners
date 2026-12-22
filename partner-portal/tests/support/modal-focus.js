import { expect } from '@playwright/test';

export async function expectModalFocus(page, dialog) {
  for (const key of ['Tab', 'Shift+Tab']) {
    const count = await dialog.locator('button,input,select,textarea,a[href]').count();
    for (let i = 0; i < count + 2; i++) {
      await page.keyboard.press(key);
      const focus = await dialog.evaluate(el => ({ inside: el.contains(document.activeElement), tag: document.activeElement?.tagName, name: document.activeElement?.getAttribute('name'), text: document.activeElement?.textContent?.slice(0,40) }));
      expect(focus.inside, `${key} step ${i}: ${JSON.stringify(focus)}`).toBeTruthy();
    }
  }
}
