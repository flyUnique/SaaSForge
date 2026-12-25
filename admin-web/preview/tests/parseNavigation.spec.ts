import { expect } from '@playwright/test';
import { openMenu, test } from './console';

for (const width of [320, 657, 1440]) {
  test('连续查看生产请求时显示诊断和历史，返回原行保留页码 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 780 });
    if (width < 768) await page.getByRole('button', { name: '打开导航' }).click();
    await openMenu(page, '/platform/file-parsing/debug');
    const open = page.getByRole('button', { name: '生产来源诊断' });
    await open.click();
    const drawer = page.getByRole('dialog', { name: '生产来源诊断' });
    const button = (name: string) => drawer.getByRole('button', { name, exact: true });
    await button('选择 Profile 批量文档解析 (demo-batch-document)').click();
    for (const id of ['102', '122']) {
      if (id === '122') await button('下一页生产请求').click();
      const row = button('选择请求 ' + id);
      await row.click();
      const history = button('查看 document-1 失败历史');
      const heading = drawer.getByRole('heading', { name: '请求 ' + id + ' 的诊断' });
      await expect(history).toBeVisible();
      await expect(heading).toBeInViewport({ ratio: 0.99 });
      await expect(heading).toBeFocused();
      await expect(history).toBeInViewport({ ratio: 0.99 });
      await expect(row).toHaveAttribute('aria-pressed', 'true');
      await page.keyboard.press('Tab');
      const back = button('返回请求列表');
      await expect(back).toBeFocused();
      await history.click();
      const title = drawer.getByText('document-1 不可变失败历史', { exact: true });
      await expect(title).toBeInViewport({ ratio: 0.99 });
      await expect(title).toBeFocused();
      const diagnostic = button('查看历史诊断 ' + id + '08');
      await expect(diagnostic).toBeInViewport({ ratio: 0.99 });
      await diagnostic.click();
      await expect(drawer.getByText('证据与规则诊断', { exact: true })).toBeFocused();
      await expect(drawer.getByLabel('精确规则路径')).toBeInViewport({ ratio: 0.99 });
      await button('关闭失败历史').click();
      await expect(history).toBeFocused();
      await expect(history).toBeInViewport({ ratio: 0.99 });
      await back.click();
      await expect(heading).toBeHidden();
      await expect(row).toHaveAttribute('aria-pressed', 'false');
      await expect(row).toBeFocused();
      await expect(row).toBeInViewport({ ratio: 0.99 });
    }
    await expect(button('下一页生产请求')).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(open).toBeFocused();
  });
}
