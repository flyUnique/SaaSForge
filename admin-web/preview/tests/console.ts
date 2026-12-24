import { test as base, expect, type Page } from '@playwright/test';

export const test = base.extend<{ consolePage: Page }>({
  consolePage: async ({ page }, use) => {
    const unexpected: string[] = [];
    page.on('pageerror', (error) => unexpected.push(error.message));
    page.on('console', (msg) => {
      if (msg.type() === 'error') unexpected.push(msg.text());
    });
    await page.context().route(
      (url) => url.pathname.startsWith('/api/'),
      (route) => {
        unexpected.push(new URL(route.request().url()).pathname);
        return route.abort();
      }
    );
    await page.goto('/preview/prototype-hub.html');
    await page.fill('#account', 'admin');
    await page.fill('#password', 'demo');
    await page.locator('#login-form button[type=submit]').click();
    await page.locator('[data-action="enter-tenant"]').first().click();
    await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
    await page.locator('[data-action="toggle-user"]').click();
    await page.locator('button[data-path="/platform/reports"]').click();
    await use(page);
    expect(unexpected).toEqual([]);
  }
});

export async function openMenu(page: Page, path: string) {
  await page.locator('.menu-item[data-path="' + path + '"]').click();
}
