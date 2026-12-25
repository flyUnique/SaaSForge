import { expect, type Page, type Locator } from '@playwright/test';
import { choose, login, openMenu, platform, test } from './console';

function button(parent: Page | Locator, name: string) {
  return parent.getByRole('button', { name, exact: true });
}

test('异步任务按真实页数翻页，失败任务可查看、重试并刷新', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/async-jobs');
  const rows = page.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await page.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(6);
  await expect(rows.first()).toContainText('1021');
  await page.getByLabel('业务类型').fill('file');
  await page.getByLabel('业务 ID').fill('2003');
  await page.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await button(rows, '查看').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('等待资源超时');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await button(rows, '重试').click();
  await expect(rows).toContainText('运行中');
  await expect(button(rows, '重试')).toHaveCount(0);
  await button(page, '刷新').click();
  await expect(rows).not.toContainText('等待资源超时');
  await button(page, '重置').click();
  await expect(rows).toHaveCount(20);
  await expect(rows.nth(2)).toContainText('运行中');
});

test('待办抽屉标为已读，撤回确认，完成和取消分别进入对应筛选结果', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/todos');
  const rows = page.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(2);
  await button(rows.first(), '查看待办').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('审核租户初始化配置');
  await button(dialog, '标为已读').click();
  await expect(rows.first()).not.toContainText('未读');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await button(rows.first(), '完成待办').click();
  await button(dialog, '返回').click();
  await expect(rows).toHaveCount(2);
  await button(rows.first(), '完成待办').click();
  await button(dialog, '确认完成').click();
  await expect(rows).toHaveCount(1);
  await expect(dialog).toBeHidden();
  await expect(page.getByRole('region', { name: '待办列表' })).toBeFocused();
  await button(rows, '取消待办').click();
  await button(dialog, '确认取消').click();
  await expect(rows).toHaveCount(0);
  for (const [label, title] of [
    ['已完成', '审核租户初始化配置'],
    ['已取消', '确认报表发布版本']
  ]) {
    await page.getByRole('combobox', { name: '待办状态' }).press('ArrowDown');
    await page.locator('.ant-select-item-option[title="' + label + '"]').click();
    await page.getByRole('button', { name: '查询' }).click();
    await expect(rows).toHaveCount(2);
    const target = rows.filter({ hasText: title });
    await expect(target).toContainText(label);
    await button(target, '查看待办').click();
    await expect(dialog).toContainText('手动关闭');
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
  }
  await button(page, '重置').click();
  await expect(rows).toHaveCount(0);
});

test('MCP 目录展示工具结构，使用情况仅列出引用的 Server，支持清除条件和修改启停', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  await page.getByRole('tab', { name: '工具目录' }).click();
  await button(page, '查看 files.read 参数结构').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('fileCode');
  await button(dialog, '关闭参数结构').click();
  await expect(dialog).toBeHidden();
  await button(page, '查看 files.read 使用情况').click();
  const rows = page.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('文件服务');
  await page.locator('.ant-tag-close-icon').click();
  await expect(rows).toHaveCount(2);
  await button(page, '启用 Server 浏览器服务').click();
  await button(dialog, '确认启用').click();
  await expect(button(page, '停用 Server 浏览器服务')).toBeVisible();
  await expect(button(page, '移除浏览器服务')).toHaveCount(0);
  await button(page, '停用 Server 浏览器服务').click();
  await button(dialog, '确认停用').click();
  await button(page, '移除浏览器服务').click();
  await button(dialog, '取消').click();
  await expect(rows).toHaveCount(2);
  await button(page, '移除浏览器服务').click();
  await button(dialog, '移除').click();
  await expect(rows).toHaveCount(1);
  await page.getByRole('button', { name: '刷新 Server' }).click();
  await expect(rows).toHaveCount(1);
});

test('新建 MCP Server 校验标识，勾选工具后回显，取消编辑不改动已保存内容', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  await button(page, '新建 Server').click();
  const drawer = page.getByRole('dialog');
  await drawer.getByLabel('名称').fill('只读目录');
  await drawer.getByLabel('标识').fill('Read Only');
  await button(drawer, '保存').click();
  await expect(drawer).toContainText('首位须为字母或数字');
  await drawer.getByLabel('标识').fill('read-only');
  await drawer.getByText('列出目录 · files.list').click();
  await button(drawer, '保存').click();
  await expect(drawer).toBeHidden();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '只读目录' });
  await expect(row).toContainText('files.list');
  await expect(row).toContainText('已停用');
  await button(row, '编辑只读目录').click();
  await expect(drawer.getByLabel('标识')).toHaveAttribute('readonly', '');
  await drawer.getByLabel('名称').fill('未提交的更名');
  await button(drawer, '取消').click();
  await page.getByText('继续编辑').click();
  await expect(drawer.getByLabel('名称')).toHaveValue('未提交的更名');
  await button(drawer, '取消').click();
  await page.getByText('放弃修改').click();
  await expect(row).toContainText('只读目录');
});

test('直接完成和取消未读待办，关闭原因和已读状态独立，详情可补标已读并保留原筛选', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/todos');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const drawer = page.getByRole('dialog', { name: '待办详情' });
  for (const [action, status, title] of [
    ['完成', '已完成', '审核租户初始化配置'],
    ['取消', '已取消', '确认报表发布版本']
  ]) {
    const target = rows.filter({ hasText: title });
    await expect(target).toContainText('未读');
    await button(target, action + '待办').press('Enter');
    const confirm = page.getByRole('dialog', { name: action + '待办' });
    await button(confirm, '确认' + action).click();
    await expect(confirm).toBeHidden();
    await expect(target).toHaveCount(0);
    await choose(page, main.getByRole('combobox', { name: '待办状态' }), status);
    await button(main, '查询').click();
    await expect(target).toContainText('未读');
    const view = button(target, '查看待办');
    await view.click();
    await expect(drawer).toContainText('手动关闭');
    await button(drawer, '标为已读').click();
    await expect(button(drawer, '标为已读')).toHaveCount(0);
    await button(drawer, '关闭详情').click();
    await expect(view).toBeFocused();
    await expect(target).toContainText('已读');
    await button(main, '刷新').click();
    await expect(target).toContainText(status);
    await expect(button(target, '完成待办')).toHaveCount(0);
    await button(main, '重置').click();
  }
  await expect(rows).toHaveCount(0);
});

test('研发租户处理待办末页唯一一行，取消确认回到原按钮，完成后回退一页并保留键盘焦点', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/todos');
  const region = page.getByRole('region', { name: '待办列表' });
  const rows = region.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(20);
  await region.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(1);
  const done = button(rows, '完成待办');
  const dialog = page.getByRole('dialog');
  await done.press('Enter');
  await expect(dialog).toContainText('复查第 19 批同步结果');
  await page.keyboard.press('Escape');
  await expect(done).toBeFocused();
  await expect(rows).toHaveCount(1);
  await done.press('Enter');
  await button(dialog, '确认完成').press('Enter');
  await expect(dialog).toBeHidden();
  await expect(rows).toHaveCount(20);
  await expect(region).toBeFocused();
  await expect(region.locator('.ant-pagination-next')).toHaveClass(/disabled/);
  await choose(page, page.getByRole('combobox', { name: '待办状态' }), '已完成');
  await button(page, '查询').click();
  await expect(rows).toHaveCount(2);
  await expect(rows.last()).toContainText('复查第 19 批同步结果');
  await expect(rows.last()).toContainText('未读');
  await button(page, '重置').click();
  await expect(rows).toHaveCount(20);
});

test('MCP 重复标识定位错误输入并保留工具，改名后按标识及工具名称升序展示', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/mcp-servers');
  const rows = page.locator('main tr[data-row-key]:visible');
  await button(page, '新建 Server').click();
  const drawer = page.getByRole('dialog');
  await drawer.getByLabel('名称').fill('工作台只读工具');
  const code = drawer.getByLabel('标识');
  await code.fill('filesystem');
  await drawer.getByText('读取文件 · files.read').click();
  await drawer.getByText('列出目录 · files.list').click();
  await button(drawer, '保存').click();
  await expect(drawer).toContainText('此 Server 标识已存在。');
  await expect(code).toBeFocused();
  await expect(drawer.getByLabel('名称')).toHaveValue('工作台只读工具');
  await expect(drawer.getByRole('checkbox', { name: /读取文件/ })).toBeChecked();
  await code.fill('reader');
  await button(drawer, '保存').click();
  await expect(drawer).toBeHidden();
  await expect(rows).toHaveCount(3);
  await expect(rows.first()).toContainText('浏览器服务');
  await expect(rows.last()).toContainText('工作台只读工具');
  await expect(rows.last()).toContainText(new URL('/api/v1/mcp/reader', page.url()).href);
  await rows.last().locator('.ant-typography-copy').click();
  await expect(rows.last().locator('.ant-typography-copy-success')).toBeVisible();
  await expect(rows.last().locator('.ant-tag').filter({ hasText: 'files.' })).toHaveText(['files.list', 'files.read']);
});

test('研发租户 MCP 服务工具使用筛选从首页开始，末页移除可撤销，确认后回到上一页', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/mcp-servers');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const dialog = page.getByRole('dialog');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('工作区 19');
  await main.getByRole('tab', { name: '工具目录' }).click();
  await main.getByRole('button', { name: /刷新工具/ }).click();
  await button(main, '查看 files.read 使用情况').click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('文件服务');
  await main.locator('.ant-tag-close-icon:visible').click();
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  const remove = button(main, '移除工作区 19');
  await remove.click();
  await button(dialog, '取消').click();
  await expect(remove).toBeFocused();
  await remove.press('Enter');
  await button(dialog, '移除').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toHaveCount(20);
  await expect(rows.last()).toContainText('工作区 18');
  await expect(main.getByRole('button', { name: /刷新 Server/ })).toBeFocused();
  await expect(main.locator('.ant-pagination-next:visible')).toHaveClass(/disabled/);
  await main.getByRole('button', { name: /刷新 Server/ }).click();
  await expect(rows).toHaveCount(20);
});
