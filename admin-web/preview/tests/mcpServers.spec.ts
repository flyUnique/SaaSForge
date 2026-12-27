import { expect, type Locator, type Page } from '@playwright/test';
import { login, mockClipboard, openMenu, platform, test } from './console';
import { interrupt } from './mockTransport';

const button = (scope: Page | Locator, name: string) => scope.getByRole('button', { name, exact: true });
const server = /\/mcp-servers\/\d+$/;

test('研发租户 MCP 末页移除后丢失回执，刷新不能滞留在空页，焦点回刷新', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const modal = page.getByRole('dialog');
  const refresh = button(main, '刷新 Server');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(1);
  await button(main, '移除工作区 19').click();
  await interrupt(page, server, 'response', 'DELETE');
  await button(modal, '移除').click();
  await expect(modal).toBeHidden();
  await expect(main).toContainText('未能确认移除「工作区 19」的结果');
  await expect(rows).toHaveCount(20);
  await expect(rows.last()).toContainText('工作区 18');
  await expect(main.locator('.ant-pagination-next:visible')).toHaveClass(/disabled/);
  await expect(refresh).toBeFocused();
});

test('MCP 启停取消和两种网络中断都要重新核对状态，保留工具使用筛选和键盘焦点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const modal = page.getByRole('dialog');
  const rows = main.locator('tr[data-row-key]:visible');
  await main.getByRole('tab', { name: '工具目录' }).click();
  await button(main, '查看 browser.open 使用情况').click();
  await expect(rows).toHaveCount(1);
  const start = button(main, '启用 Server 浏览器服务');
  const stop = button(main, '停用 Server 浏览器服务');
  await start.click();
  await button(modal, '取消').click();
  await expect(start).toBeFocused();
  await start.press('Enter');
  await interrupt(page, server, 'send', 'PUT');
  await button(modal, '确认启用').click();
  await expect(modal).toBeHidden();
  await expect(main).toContainText('未能确认启用「浏览器服务」的结果');
  await expect(rows).toContainText('已停用');
  await expect(start).toBeFocused();
  await start.press('Enter');
  await interrupt(page, server, 'response', 'PUT');
  await button(modal, '确认启用').click();
  await expect(modal).toBeHidden();
  await expect(stop).toBeFocused();
  await expect(rows).toContainText('已启用');
  await expect(rows).toHaveCount(1);
  await expect(button(main, '移除浏览器服务')).toHaveCount(0);
  await stop.press('Enter');
  await button(modal, '确认停用').click();
  await expect(rows).toContainText('已停用');
  await expect(main).not.toContainText('未能确认');
  await expect(button(main, '移除浏览器服务')).toBeVisible();
  await button(main, '清除工具筛选 browser.open').click();
  await expect(rows).toHaveCount(2);
});

test('MCP 目录和列表加载可分别重试，目录不可用时编辑名称仍保留原工具', async ({ consolePage: page }) => {
  await interrupt(page, /\/mcp-servers\/tools$/, 'send', 'GET');
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const editor = page.getByRole('dialog');
  const newServer = button(main, '新建 Server');
  await expect(main).toContainText('工具目录加载失败');
  await expect(newServer).toBeDisabled();
  await button(main, '编辑文件服务').click();
  await expect(editor).toContainText('工具目录暂不可用');
  for (const name of ['files.read', 'files.list']) {
    await expect(editor.getByRole('checkbox', { name })).toBeChecked();
    await expect(editor.getByRole('checkbox', { name })).toBeDisabled();
  }
  await editor.getByLabel('名称').fill('文件目录');
  await button(editor, '保存').click();
  await expect(editor).toBeHidden();
  await expect(button(main, '编辑文件目录')).toBeVisible();
  await button(main, '重新加载工具').click();
  await expect(newServer).toBeEnabled();
  await expect(main).not.toContainText('工具目录加载失败');
  await interrupt(page, /\/mcp-servers$/, 'send', 'GET');
  await button(main, '刷新 Server').click();
  await expect(main).toContainText('Server 列表加载失败');
  await button(main, '重试').click();
  await button(main, '编辑文件目录').click();
  await expect(editor.getByRole('checkbox', { name: /files.read/ })).toBeChecked();
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeChecked();
  await expect(editor.getByRole('checkbox', { name: /browser.open/ })).not.toBeChecked();
  await button(editor, '取消').click();
  await expect(button(main, '编辑文件目录')).toBeFocused();
});

test('MCP 复制连接地址遇到剪贴板拒绝时可选取原文，重试后只复制指定行的 URL', async ({ consolePage: page }) => {
  await mockClipboard(page, true);
  await openMenu(page, '/platform/mcp-servers');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: '浏览器服务' });
  const url = new URL('/api/v1/mcp/browser', page.url()).href;
  const copy = button(row, '复制连接地址');
  await expect(row).toContainText(url);
  await copy.click();
  await expect(row).toContainText('无法自动复制');
  await expect(button(row, '已复制')).toHaveCount(0);
  const manual = row.getByRole('textbox', { name: '浏览器服务的连接地址' });
  await expect(manual).toHaveValue(url);
  await manual.focus();
  expect(
    await manual.evaluate((el: HTMLInputElement) => el.value.substring(el.selectionStart ?? 0, el.selectionEnd ?? 0))
  ).toEqual(url);
  await copy.click();
  await expect(button(row, '已复制')).toBeVisible();
  await expect(row).not.toContainText('无法自动复制');
  expect(await page.evaluate(() => navigator.clipboard.readText())).toEqual(url);
});

test('窄屏 MCP 使用情况进入服务器列表后键盘可清除筛选，重选同一工具仍定位到清除按钮', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  await page.setViewportSize({ width: 657, height: 989 });
  const main = page.locator('main');
  const catalog = main.getByRole('tab', { name: '工具目录' });
  const usage = button(main, '查看 files.read 使用情况');
  const clear = button(main, '清除工具筛选 files.read');
  const refresh = button(main, '刷新 Server');
  const cards = main.getByRole('article');
  await expect(cards).toHaveCount(2);
  for (let pass = 0; pass < 2; pass++) {
    await catalog.click();
    await usage.press('Enter');
    await expect(cards).toHaveCount(1);
    await expect(cards).toContainText('文件服务');
    await expect(clear).toBeFocused();
  }
  await refresh.press('Tab');
  await expect(clear).toBeFocused();
  await clear.press('Space');
  await expect(cards).toHaveCount(2);
  await expect(clear).toHaveCount(0);
  await expect(refresh).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
