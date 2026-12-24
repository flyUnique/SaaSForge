import { expect, type Page, type Locator } from '@playwright/test';
import { test, openMenu, choose } from './console';

function button(parent: Page | Locator, name: string) {
  return parent.getByRole('button', { name, exact: true });
}

test('HTTP 端点校验并提交本地调用，点击回执进入对应的异步任务，保留或确认取消', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/http-endpoint-profiles');
  const rows = page.locator('tr[data-row-key]');
  await expect(button(rows.nth(1), '异步调用')).toBeDisabled();
  await button(rows.first(), '异步调用').click();
  const dialog = page.getByRole('dialog');
  await page.getByLabel('请求路径').fill('callbacks');
  await dialog.locator('button').filter({ hasText: '提交调用' }).click();
  await expect(dialog).toContainText('请输入端点下的绝对路径');
  await page.getByLabel('请求路径').fill('/callbacks');
  await page.getByLabel('请求正文').fill('{"event":"order.created"}');
  await dialog.locator('button').filter({ hasText: '提交调用' }).click();
  await expect(dialog).toContainText('调用已提交');
  await expect(dialog).toContainText('8001');
  await dialog.getByRole('link', { name: '查看异步任务' }).click();
  await expect(page).toHaveURL(/prototype-hub\.html#\/platform\/async-jobs\?jobId=8001$/);
  await expect(dialog).toContainText('任务详情');
  await expect(dialog).toContainText('http.callback');
  await expect(dialog).toContainText('8001');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await page.getByLabel('任务类型').fill('http.callback');
  await page.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await button(rows, '取消').click();
  await button(dialog, '保留任务').click();
  await expect(rows).toContainText('运行中');
  await button(rows, '取消').click();
  await button(dialog, '确认取消').click();
  await expect(rows).toContainText('已取消');
  await button(rows, '查看').click();
  await expect(dialog).toContainText('申请取消时间');
});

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

test('HTTP 端点可选择本地凭据，编辑回显，按名称筛选并切换启停状态', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/http-endpoint-profiles');
  await button(page, '新增端点').click();
  const dialog = page.getByRole('dialog');
  await button(dialog, '保存').click();
  await expect(dialog).toContainText('请输入编码');
  await dialog.getByLabel('Profile 编码').fill('demo-ingress');
  await dialog.getByLabel('Profile 名称').fill('接收事件');
  await dialog.getByLabel('Base URL').fill('https://events.example.com');
  await choose(page, dialog.getByRole('combobox', { name: '认证方式' }), 'BASIC');
  const credential = dialog.getByRole('combobox', { name: '认证凭据' });
  await credential.click();
  await credential.fill('演示服务账号');
  await page
    .locator('.ant-select-dropdown:visible')
    .getByTitle('演示服务账号 · USERNAME_PASSWORD', { exact: true })
    .click();
  await expect(credential).toHaveAttribute('aria-expanded', 'false');
  await expect(dialog).toContainText('演示服务账号');
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  const rows = page.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(3);
  await page.getByLabel('编码 / 名称').fill('接收事件');
  await button(page, '查询').click();
  await expect(rows).toHaveCount(1);
  await button(rows, '编辑').click();
  await expect(dialog.getByLabel('Profile 编码')).toBeDisabled();
  await expect(dialog).toContainText('演示服务账号');
  await dialog.getByLabel('Profile 名称').fill('接收事件 API');
  await button(dialog, '保存').click();
  await expect(rows).toContainText('接收事件 API');
  await button(rows, '停用').click();
  await button(page.locator('.ant-popconfirm'), '确认').click();
  await expect(button(rows, '异步调用')).toBeDisabled();
  await button(rows, '启用').click();
  await button(page.locator('.ant-popconfirm'), '确认').click();
  await expect(button(rows, '异步调用')).toBeEnabled();
  await button(page, '重置').click();
  await expect(rows).toHaveCount(3);
});
