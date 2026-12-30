import { expect, type Locator, type Page } from '@playwright/test';
import { expectChoiceTitle, login, mockClipboard, openMenu, platform, test } from './console';
import { holdRead, interrupt } from './mockTransport';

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

test('MCP 新建排序靠后的服务后离开使用筛选，定位新记录所在页并可直接编辑', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/mcp-servers');
  await page.setViewportSize({ width: 657, height: 989 });
  const main = page.locator('main');
  const editor = page.getByRole('dialog');
  await main.getByRole('tab', { name: '工具目录' }).click();
  await button(main, '查看 files.read 使用情况').click();
  await expect(main.getByRole('article')).toHaveCount(1);
  await button(main, '新建 Server').click();
  await editor.getByLabel('名称').fill('目录查阅验收');
  await editor.getByLabel('标识').fill('zz-readonly-qa');
  await editor.getByLabel('说明').fill('模拟列出目录');
  await editor.getByText('列出目录 · files.list').click();
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeChecked();
  await button(editor, '保存').click();
  await expect(editor).toBeHidden();
  const edit = button(main, '编辑目录查阅验收');
  await expect(edit).toBeVisible();
  await expect(main).not.toContainText('包含 files.read');
  await expect(main.getByRole('article')).toHaveCount(2);
  await expect(main.locator('.ant-pagination-item-active:visible')).toHaveText('2');
  await expect(edit).toBeFocused();
  await edit.press('Enter');
  await expect(editor.getByLabel('说明')).toHaveValue('模拟列出目录');
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeChecked();
  await button(editor, '取消').click();
  await expect(edit).toBeFocused();
  await button(main, '刷新 Server').click();
  await expect(main.getByRole('article')).toHaveCount(2);
  await expect(edit).toBeVisible();
});

test('MCP 新建后首次列表读取失败，键盘重试仍找到刚保存的服务且不重放创建', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const editor = page.getByRole('dialog');
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-options .ant-select-selector').click();
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({ hasText: /^10\s/ }).click();
  await expect(rows).toHaveCount(10);
  await button(main, '新建 Server').click();
  await editor.getByLabel('名称').fill('重试定位服务');
  await editor.getByLabel('标识').fill('zz-retry-qa');
  await interrupt(page, /\/mcp-servers$/, 'send', 'GET');
  await button(editor, '保存').click();
  await expect(editor).toBeHidden();
  await expect(main).toContainText('Server 列表加载失败');
  await button(main, '重试').press('Enter');
  await expect(rows).toHaveCount(2);
  await expect(rows.last()).toContainText('重试定位服务');
  await expect(rows.last()).toContainText('未选择工具');
  await expect(main.locator('.ant-pagination-item-active:visible')).toHaveText('3');
  await expect(button(main, '编辑重试定位服务')).toBeFocused();
  await main.locator('.ant-pagination-prev:visible').click();
  await expect(rows).toHaveCount(10);
  await button(main, '刷新 Server').click();
  await expect(rows).toHaveCount(10);
  await expect(button(main, '编辑重试定位服务')).toHaveCount(0);
});

test('MCP 新建回执丢失且首次核对失败，仅重试读取，跨页找到相同配置并能继续编辑', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const editor = page.getByRole('dialog');
  const name = editor.getByLabel('名称');
  const code = editor.getByLabel('标识');
  const save = button(editor, '保存');
  await button(main, '新建 Server').click();
  await expect(name).toBeFocused();
  await name.fill('回执核对');
  await code.fill('zz-receipt');
  await editor.getByLabel('说明').fill('  可读取目录  ');
  await editor.getByText('读取文件 · files.read').click();
  await expect(editor.getByRole('checkbox', { name: /files.read/ })).toBeChecked();
  await editor.getByText('列出目录 · files.list').click();
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeChecked();
  const list = /\/mcp-servers$/;
  await interrupt(page, list, 'send', 'GET');
  await interrupt(page, list, 'response');
  await save.click();
  const retry = button(editor, '核对保存结果');
  await expect(editor.getByRole('alert')).toContainText('未能确认保存结果');
  await expect(retry).toBeFocused();
  await expect(name).toHaveValue('回执核对');
  await expect(name).toBeDisabled();
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeDisabled();
  await expect(save).toBeDisabled();
  const release = await holdRead(page, list);
  try {
    await retry.press('Enter');
    await expect(button(editor, '取消')).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(editor).toBeVisible();
  } finally {
    await release();
  }
  await expect(editor).toBeHidden();
  await expect(main.getByRole('alert')).toContainText('已找到与输入一致的配置');
  const edit = button(main, '编辑回执核对');
  await expect(edit).toBeFocused();
  await expect(main.locator('.ant-pagination-item-active:visible')).toHaveText('2');
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(2);
  await edit.click();
  await expect(code).toHaveValue('zz-receipt');
  await expect(editor.getByLabel('说明')).toHaveValue('可读取目录');
  await expect(editor.getByRole('checkbox', { name: /files.read/ })).toBeChecked();
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeChecked();
  await name.fill('回执核对完成');
  await save.click();
  await expect(editor).toBeHidden();
  await expect(button(main, '编辑回执核对完成')).toBeVisible();
  await expect(main.getByRole('alert')).toBeHidden();
});

test('MCP 编辑发送前中断可更正，已接收后中断按版本核对并保留服务启用状态', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  await button(main, '编辑文件服务').click();
  const editor = page.getByRole('dialog');
  const save = button(editor, '保存');
  const name = editor.getByLabel('名称');
  await name.fill('目录与文件');
  await interrupt(page, server, 'send', 'PUT');
  await save.click();
  await expect(editor.getByRole('alert')).toContainText('列表仍是原版本');
  await expect(name).toHaveValue('目录与文件');
  await expect(save).toBeEnabled();
  await name.fill('目录工具');
  await editor.getByText('读取文件 · files.read').click();
  await expect(editor.getByRole('checkbox', { name: /files.read/ })).not.toBeChecked();
  await interrupt(page, server, 'response', 'PUT');
  await save.click();
  await expect(editor).toBeHidden();
  await expect(main.getByRole('alert')).toContainText('已找到与输入一致的配置');
  const edit = button(main, '编辑目录工具');
  await expect(edit).toBeFocused();
  await expect(button(main, '停用 Server 目录工具')).toBeEnabled();
  await edit.click();
  await expect(editor.getByRole('checkbox', { name: /files.list/ })).toBeChecked();
  await expectChoiceTitle(editor, '暴露工具', 'group');
  await expect(editor.getByRole('checkbox', { name: /files.read/ })).not.toBeChecked();
  await name.fill('新版本目录');
  await save.click();
  await expect(editor).toBeHidden();
  await expect(button(main, '编辑新版本目录')).toBeVisible();
});

test('MCP 新建中断后没有同标识的记录才提示重新提交，已占用的标识必须更换', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const editor = page.getByRole('dialog');
  await button(main, '新建 Server').click();
  await editor.getByLabel('名称').fill('目录候选');
  const code = editor.getByLabel('标识');
  const save = button(editor, '保存');
  const list = /\/mcp-servers$/;
  await code.fill('browser');
  await interrupt(page, list, 'response');
  await save.click();
  await expect(editor).toContainText('此 Server 标识已存在');
  await expect(code).toBeFocused();
  await code.fill('directory-check');
  await interrupt(page, list, 'send');
  await save.click();
  await expect(editor.getByRole('alert')).toContainText('暂未找到此标识');
  await expect(code).toHaveValue('directory-check');
  await expect(save).toBeEnabled();
  await save.click();
  await expect(editor).toBeHidden();
  await expect(button(main, '编辑目录候选')).toBeFocused();
  await expect(button(main, '编辑浏览器服务')).toBeVisible();
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(3);
});

test('窄屏 MCP 放弃无法核对的编辑后主动刷新，列表反映已接收的内容，退出抽屉不重放写入', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/mcp-servers');
  await page.setViewportSize({ width: 390, height: 844 });
  const main = page.locator('main');
  const editor = page.getByRole('dialog');
  await button(main, '编辑浏览器服务').click();
  await expect(editor.getByLabel('名称')).toBeFocused();
  await editor.getByLabel('名称').fill('页面检查服务');
  await interrupt(page, /\/mcp-servers$/, 'send', 'GET');
  await interrupt(page, server, 'response', 'PUT');
  await button(editor, '保存').click();
  await expect(button(editor, '核对保存结果')).toBeFocused();
  await expect(button(editor, '保存')).toBeDisabled();
  await expect(editor.getByLabel('说明')).toBeDisabled();
  expect(await editor.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  await button(editor, '取消').click();
  await button(page, '继续编辑').click();
  await expect(button(editor, '核对保存结果')).toBeVisible();
  await expect(button(editor, '保存')).toBeDisabled();
  await button(editor, '关闭').click();
  await button(page, '放弃修改').click();
  await expect(editor).toBeHidden();
  await expect(button(main, '刷新 Server')).toBeFocused();
  await expect(button(main, '编辑页面检查服务')).toBeVisible();
  await expect(button(main, '编辑浏览器服务')).toBeHidden();
  await expect(main.getByRole('article')).toHaveCount(2);
  await button(main, '编辑页面检查服务').click();
  await expect(editor.getByLabel('名称')).toHaveValue('页面检查服务');
  await expect(button(editor, '核对保存结果')).toBeHidden();
  await button(editor, '取消').click();
  await expect(button(main, '编辑页面检查服务')).toBeFocused();
});

for (const width of [1280, 360]) {
  test('MCP 抽屉进入动画结束时不会抢走标识输入焦点 · ' + width, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/mcp-servers');
    await page.setViewportSize({ width, height: 812 });
    const form = page.getByRole('dialog', { name: '新建 Server' });
    await button(page.locator('main'), '新建 Server').click();
    const code = form.getByLabel('标识');
    await code.fill('quick');
    await form.evaluate(async (panel) => {
      const animations = panel.closest('.ant-drawer')?.getAnimations({ subtree: true }) ?? [];
      await Promise.allSettled(
        animations.filter((item) => item.effect?.getTiming().iterations !== Infinity).map((item) => item.finished)
      );
    });
    await page.keyboard.type('-catalog');
    await expect(code).toHaveValue('quick-catalog');
    await expect(code).toBeFocused();
    await expect(form.getByLabel('名称')).toHaveValue('');
    await button(form, '取消').click();
    await page.getByRole('button', { name: '放弃修改' }).click();
    await expect(form).toBeHidden();
    await expect(button(page.locator('main'), '新建 Server')).toBeFocused();
  });
}
