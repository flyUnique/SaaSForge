import { expect } from '@playwright/test';
import { test, openMenu } from './console';

test('工作流列表组合查询用实际列值，支持空态、重置和键盘提交', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-runs');
  const table = page.locator('.table-shell').first();
  const fields = page.locator('.filter-bar');
  await expect(table.getByText('共 3 条')).toBeVisible();
  await fields.getByLabel('工作流模板').selectOption('租户初始化');
  await fields.getByLabel('运行 ID').fill('017');
  await fields.getByLabel('运行 ID').press('Enter');
  await expect(table.locator('tbody tr')).toHaveCount(1);
  await expect(table).toContainText('run-20261222-017');
  await fields.getByLabel('状态').selectOption('失败');
  await fields.getByText('查询').click();
  await expect(table).toContainText('共 0 条');
  await expect(table.getByText('下一页')).toBeDisabled();
  await fields.getByText('重置').click();
  await expect(table.locator('tbody tr')).toHaveCount(3);
  await table.getByText('查看事件').click();
  const drawer = page.getByRole('dialog');
  await expect(drawer).toContainText('run-20261222-011');
  await expect(drawer).toContainText('合同审批');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
});

test('审计查询按操作名和 Trace ID 筛选，输入的文本不能改变 DOM', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/compliance');
  const fields = page.locator('.filter-bar');
  const table = page.locator('.table-shell').first();
  await fields.getByLabel('操作', { exact: true }).fill('workflow');
  await fields.getByLabel('Trace ID').fill('tr_001');
  await fields.getByText('查询').click();
  await expect(table.locator('tbody tr')).toHaveCount(1);
  await expect(table).toContainText('workflow.run.start');
  const value = '"><i id="unsafe-input"></i>';
  await fields.getByLabel('操作', { exact: true }).fill(value);
  await fields.getByText('查询').click();
  await expect(table).toContainText('共 0 条');
  await expect(page.locator('#unsafe-input')).toHaveCount(0);
  await fields.getByText('重置').click();
  await expect(fields.getByLabel('操作', { exact: true })).toHaveValue('');
});

test('Agent 会话与运行各自追加记录，组合筛选和确认取消只影响选中运行', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/agents');
  await page.getByText('运行调试', { exact: true }).click();
  const chats = page.locator('.agent-console-subsection').first();
  const runs = page.locator('.agent-console-subsection').last();
  await chats.getByText('加载更多会话').click();
  await expect(chats.locator('tbody tr')).toHaveCount(4);
  await expect(runs.locator('tbody tr')).toHaveCount(2);
  await runs.getByText('加载更多运行').click();
  await expect(runs.locator('tbody tr')).toHaveCount(4);
  await runs.getByLabel('运行状态').selectOption('失败');
  await runs.getByLabel('Agent 定义').selectOption('合同审查助手');
  await runs.getByText('查询').click();
  await expect(runs.locator('tbody tr')).toHaveCount(1);
  await expect(runs.locator('tbody')).toContainText('trace-1003');
  await runs.getByText('重置').click();
  await runs.getByRole('button', { name: '取消', exact: true }).click();
  await page.locator('[data-action="accept-confirm"]').click();
  await expect(runs.locator('tbody tr').first()).toContainText('已取消');
  await expect(runs.locator('tbody tr').nth(1)).toContainText('成功');
  await expect(chats.locator('tbody tr')).toHaveCount(4);
});
