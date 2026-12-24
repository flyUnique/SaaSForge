import { expect } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { test } from './console';

const { entries } = JSON.parse(readFileSync('preview/prototype-manifest.json', 'utf8')) as {
  entries: { previewPath: string; title: string }[];
};
for (const [width, height] of [
  [1440, 930],
  [820, 1024],
  [390, 844],
  [320, 760]
]) {
  test('逐路由打开、检查加载和横向溢出 ' + width, async ({ consolePage: page }) => {
    test.setTimeout(180000);
    await page.setViewportSize({ width, height });
    const failures: string[] = [];
    // The fixture has already opened login, tenant selection, the home page and the platform menu.
    for (const { previewPath, title } of entries) {
      if (previewPath === '/login') continue;
      await test.step(title + ' ' + previewPath, async () => {
        const path = previewPath === '//' ? '/' : previewPath;
        await page.evaluate((target) => {
          location.hash = target;
        }, path);
        if (path === '/' || path === '/dashboard') await expect(page).toHaveURL(/#\/dashboard\/sales/);
        else await expect(page).toHaveURL(new RegExp('#' + path + '(?:[?].*)?$'));
        await page.waitForFunction(
          () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(() => resolve(true))))
        );
        const content = page.locator(path.startsWith('/share/') ? '.prototype-workspace' : '.admin-layout__content');
        await expect(content).toBeVisible();
        await expect
          .poll(
            async () => {
              const text = (await content.innerText()).trim();
              return Boolean(text && !/^正在加载|^加载中/.test(text));
            },
            { timeout: 15000 }
          )
          .toBe(true);
        const result = await content.evaluate((element) => {
          const root = document.documentElement;
          return {
            page: root.scrollWidth - root.clientWidth,
            workspace: element.scrollWidth - element.clientWidth,
            errors: Array.from(element.querySelectorAll('.ant-alert-error,.ant-result-error,.ant-result-404')).map(
              (el) => el.textContent?.slice(0, 90)
            ),
            first: (element as HTMLElement).innerText.slice(0, 48).replace(/\s+/g, ' ')
          };
        });
        if (
          result.page > 1 ||
          result.workspace > 1 ||
          result.errors.length ||
          /页面不存在|Application Error/.test(result.first)
        )
          failures.push(path + ' ' + JSON.stringify(result));
      });
    }
    expect(failures).toEqual([]);
  });
}
