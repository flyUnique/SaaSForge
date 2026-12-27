import { expect } from '@playwright/test';
import { choose, openMenu, test } from './console';

test('定时计划翻页、表单校验、新建、取消编辑、筛选和状态切换', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const dialog = page.getByRole('dialog');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(4);
  await main.locator('.ant-pagination-prev').click();
  await main.getByText('新增计划').click();
  await dialog.getByText('保存计划').click();
  await expect(dialog).toContainText('请输入计划编码');
  await dialog.getByLabel('计划编码').fill('demo-review');
  await dialog.getByLabel('计划名称').fill('每日数据复核');
  const zone = dialog.getByLabel('时区', { exact: true });
  await zone.fill('Asia/NoSuchZone');
  await dialog.getByText('保存计划').click();
  await expect(zone).toBeFocused({ timeout: 3500 });
  await expect(dialog).toContainText('请输入有效时区');
  await zone.fill('Asia/Hong_Kong');
  await dialog.getByText('保存计划').click();
  await expect(dialog).toBeHidden();
  const keyword = main.getByLabel('计划编码 / 名称');
  await keyword.fill('demo-review');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await rows.getByText('编辑').click();
  await dialog.getByLabel('计划名称').fill('不要保存');
  await dialog.getByText('取消', { exact: true }).click();
  if (await page.getByText('放弃修改').isVisible()) await page.getByText('放弃修改').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toContainText('每日数据复核');
  await rows.getByText('启用', { exact: true }).click();
  await page.getByRole('button', { name: '确认启用', exact: true }).click();
  await expect(rows.getByRole('button', { name: '停用' })).toBeVisible();
  await rows.getByRole('button', { name: '停用' }).click();
  await page.getByRole('button', { name: '确认停用', exact: true }).click();
  await expect(rows.getByRole('button', { name: '启用' })).toBeVisible();
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
});

test('定时任务手动触发产生对应记录，并在任务中心看到同一编号', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  await rows.first().getByText('触发', { exact: true }).click();
  await page.getByText('确认触发').click();
  await page.getByRole('tab', { name: '触发记录' }).click();
  await expect(rows.first()).toContainText('手动');
  await expect(rows.first()).toContainText('8001');
  await openMenu(page, '/platform/async-jobs');
  await expect(rows.first()).toContainText('report.refresh');
  await expect(rows.first()).toContainText('scheduled_task / 1');
  await rows.first().getByRole('button', { name: '查看' }).click();
  const task = page.getByRole('dialog');
  await expect(task).toContainText('8001');
  await expect(task).toContainText('SCHEDULED');
  await expect(task).toContainText('"scheduleId": "1"');
  await expect(task).toContainText('"triggerRecordId": "225"');
});

test('修改任务模板范围后重新进入仍保留，关闭弹窗不改变其他模板', async ({ consolePage: page }) => {
  const tab = page.getByRole('tab', { name: '任务模板' });
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'report.refresh' }).first();
  await tab.click();
  await row.getByText('修改作用域').click();
  const dialog = page.getByRole('dialog');
  await choose(page, dialog.getByRole('combobox', { name: '定义作用域' }), '全局（所有 App 可用）');
  await dialog.getByRole('button', { name: /保\s*存/ }).click();
  await expect(dialog).toBeHidden();
  await openMenu(page, '/platform/todos');
  await expect(page).toHaveURL(/\/todos/);
  await openMenu(page, '/platform/scheduled-tasks');
  await tab.click();
  await expect(row).toContainText('全局');
  await row.getByText('修改作用域').click();
  await expect(dialog.getByRole('button', { name: /取\s*消/ })).toBeVisible();
  await dialog.getByRole('button', { name: /取\s*消/ }).press('Escape');
  await expect(dialog).toBeHidden();
  await expect(page.locator('main tr[data-row-key]:visible').filter({ hasText: 'message.cleanup' })).toContainText(
    '当前 App'
  );
});
