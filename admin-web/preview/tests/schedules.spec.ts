import { expect } from '@playwright/test';
import { interrupt } from './mockTransport';
import { nextOccurrence } from '../mocks/scheduling';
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
  const cron = dialog.getByLabel('Cron 表达式', { exact: true });
  await cron.fill('0 30 25 * * ?');
  await dialog.getByText('保存计划').click();
  await expect(cron).toBeFocused();
  await expect(dialog).toContainText('有效的六段 Cron');
  await cron.fill('0 0 3 * * ?');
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

test('自定义计划与 Spring 的固定日期样例一致，覆盖步长、月末、闰年和夏令时', () => {
  const from = Date.parse('2026-12-27T11:15:00Z');
  for (const [cron, expected] of [
    ['0 */15 8-18 * * MON-FRI', '2026-12-28T00:00:00.000Z'],
    ['0 0 9 * * */2', '2026-12-28T01:00:00.000Z'],
    ['0 0 9 * * 0/2', '2026-12-29T01:00:00.000Z'],
    ['0 0 9 LW * ?', '2026-12-31T01:00:00.000Z'],
    ['0 0 9 1W * ?', '2027-01-01T01:00:00.000Z'],
    ['0 0 9 L-2 * *', '2026-12-29T01:00:00.000Z'],
    ['0 0 9 * * MON#2', '2027-01-11T01:00:00.000Z'],
    ['0 0 9 * * 7L', '2027-01-31T01:00:00.000Z'],
    ['0 0 9 1/2 * MON', '2027-01-11T01:00:00.000Z'],
    ['15 0 9 29 FEB *', '2028-02-29T01:00:15.000Z'],
    ['@weekly', '2027-01-02T16:00:00.000Z'],
    ['@hourly', '2026-12-27T12:00:00.000Z']
  ])
    expect(nextOccurrence(cron, 'Asia/Shanghai', from), cron).toBe(expected);
  const january = Date.parse('2027-01-01T00:00:00Z');
  expect(nextOccurrence('0 0 9 LW * ?', 'Asia/Shanghai', january)).toBe('2027-01-29T01:00:00.000Z');
  expect(nextOccurrence('0 0 9 31W * ?', 'Asia/Shanghai', january)).toBe('2027-03-31T01:00:00.000Z');
  expect(nextOccurrence('0 0 9 L-32 * *', 'Asia/Shanghai', january)).toBe('2027-01-27T01:00:00.000Z');
  expect(nextOccurrence('0 0 9 L-30 * *', 'Asia/Hong_Kong', Date.parse('2027-03-14T06:59:59Z'))).toBe(
    '2027-03-31T01:00:00.000Z'
  );
  for (const [zone, hour] of [
    ['Asia/Hong_Kong', '01'],
    ['America/New_York', '13']
  ]) {
    expect(nextOccurrence('0 0 9 L-30 * *', zone, Date.parse('2028-03-31T14:30:00Z'))).toBe(
      `2028-03-31T${hour}:00:00.000Z`
    );
  }
  expect(nextOccurrence('0 0 9 31 2 *', 'UTC', from)).toBeNull();
  expect(nextOccurrence('0 0 9 * * *', 'UTC+05:45', from)).toBe('2026-12-28T03:15:00.000Z');
  const zone = 'America/New_York';
  expect(nextOccurrence('0 30 2 * * *', zone, Date.parse('2027-03-14T06:59:59Z'))).toBe('2027-03-15T06:30:00.000Z');
  expect(nextOccurrence('0 30 1 * * *', zone, Date.parse('2027-11-07T05:30:00Z'))).toBe('2027-11-07T06:30:00.000Z');
});

test('计划名称和编码拒绝空白、超长与重复，固定间隔不截断或取整，修改后保留参数', async ({ consolePage: page }) => {
  await page.getByRole('button', { name: '新增计划' }).click();
  const form = page.getByRole('dialog', { name: '新增运行计划' });
  const code = form.getByLabel('计划编码', { exact: true });
  const name = form.getByLabel('计划名称', { exact: true });
  const save = form.getByRole('button', { name: '保存计划' });
  await code.fill('   ');
  await name.fill('   ');
  await save.click();
  await expect(code).toBeFocused();
  await expect(code).toHaveAccessibleDescription('请输入计划编码');
  await expect(name).toHaveAccessibleDescription('请输入计划名称');
  await code.fill('a'.repeat(129));
  await name.fill('字'.repeat(129));
  const cron = form.getByLabel('Cron 表达式', { exact: true });
  await cron.fill('0 0 3 * * ' + Array(65).fill('1').join(','));
  await save.click();
  for (const field of [code, name, cron]) await expect(field).toHaveAccessibleDescription(/不能超过 128/);
  await code.fill(' report-1 ');
  const title = '月末巡检' + '期'.repeat(124);
  await name.fill('  ' + title + ' ');
  await form.getByRole('button', { name: '新增执行参数' }).click();
  await form.getByLabel('执行参数键 1').fill('mode');
  await form.getByLabel('执行参数值 1').fill('monthly');
  const kind = form.getByRole('combobox', { name: '触发方式' });
  for (const [label, invalid] of [
    ['固定延迟', '0'],
    ['固定频率', '1.5']
  ]) {
    await choose(page, kind, label);
    const seconds = form.getByLabel(label + '秒数');
    await seconds.fill(invalid);
    await save.click();
    await expect(seconds).toBeFocused();
    await expect(seconds).toHaveValue(invalid);
    await expect(seconds).toHaveAccessibleDescription(/正整数/);
    await seconds.fill('2147483648');
    await save.click();
    await expect(seconds).toHaveAccessibleDescription(/2147483647/);
  }
  await form.getByLabel('固定频率秒数').fill('30');
  await save.click();
  await expect(form).toContainText('计划编码已存在');
  await expect(code).toBeFocused();
  await code.fill(' monthly-review ');
  await expect(form).not.toContainText('计划编码已存在');
  await expect(form.getByLabel('执行参数值 1')).toHaveValue('monthly');
  await save.click();
  await expect(form).toBeHidden();
  const row = page.getByRole('row').filter({ hasText: 'monthly-review' });
  await expect(row).toContainText('30 秒频率');
  await row.getByRole('button', { name: /编辑/ }).click();
  const edit = page.getByRole('dialog', { name: '编辑运行计划' });
  await expect(edit.getByLabel('计划编码', { exact: true })).toHaveValue('monthly-review');
  await expect(edit.getByLabel('计划名称', { exact: true })).toHaveValue(title);
  await expect(edit.getByLabel('固定频率秒数')).toHaveValue('30');
  await expect(edit.getByLabel('执行参数值 1')).toHaveValue('monthly');
  await edit.getByRole('button', { name: '取消' }).click();
  await expect(edit).toBeHidden();
});

for (const phase of ['send', 'response', 'ok'] as const) {
  test('手动触发可联查原计划且不重复提交 · ' + phase, async ({ consolePage: page }) => {
    const main = page.getByRole('main');
    const rows = main.locator('tr[data-row-key]:visible');
    const tab = (name: string) => main.getByRole('tab', { name });
    const triggers = tab('触发记录');
    await triggers.click();
    const triggerPanel = main.getByRole('tabpanel', { name: '触发记录' });
    await triggerPanel.locator('.ant-pagination-next').click();
    await expect(rows).toHaveCount(4);
    await choose(page, main.getByRole('combobox', { name: '触发状态' }), '失败');
    await triggerPanel.getByText('查询', { exact: true }).click();
    await expect(rows).toHaveCount(6);
    await tab('运行计划').click();
    const row = rows.filter({ hasText: 'report-1' }).first();
    if (phase !== 'ok') await interrupt(page, /\/scheduled-tasks\/schedules\/1\/trigger$/, phase);
    await row.getByText('触发', { exact: true }).click();
    await page.getByRole('button', { name: '确认触发' }).click();
    const result = main.getByRole('region', { name: '手动触发结果' });
    await expect(result).toContainText('更新经营日报');
    if (phase === 'ok') {
      await expect(result).toContainText('8001');
      await expect(result).toContainText('成功');
    } else {
      await expect(result).toContainText('请先核对触发记录');
    }
    await result.getByRole('button', { name: '查看触发记录' }).click();
    await expect(triggers).toBeFocused();
    await expect(triggers).toHaveAttribute('aria-selected', 'true');
    await expect(rows).toHaveCount(phase === 'send' ? 1 : 2);
    await expect(rows.filter({ hasText: '手动' })).toHaveCount(phase === 'send' ? 0 : 1);
    if (phase !== 'send') await expect(rows.first()).toContainText('8001');
    await expect(main.getByRole('group', { name: '生效中的筛选条件' })).toContainText('计划 ID 1');
    await expect(main.getByRole('group', { name: '生效中的筛选条件' })).not.toContainText('失败');
    await triggerPanel.getByText('重置', { exact: true }).click();
    await expect(rows).toHaveCount(20);
    await tab('运行计划').click();
    await expect(result).toHaveCount(0);
  });
}

for (const [width, height] of [[320, 568], [390, 844]]) {
  test(`运行计划提交校验时，首个错误字段和整条提示都在弹窗正文内 · ${width}`, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height });
    await page.getByRole('button', { name: '新增计划' }).click();
    const dialog = page.getByRole('dialog', { name: '新增运行计划' });
    const save = dialog.getByRole('button', { name: '保存计划' });
    const field = (name: string) => dialog.getByLabel(name, { exact: true });
    async function reject(name: string, message: RegExp) {
      await save.click();
      await expect(field(name)).toBeFocused();
      await expect(field(name)).toHaveAccessibleDescription(message);
      await expect(field(name)).toBeInViewport({ ratio: 0.99 });
      await expect(dialog.getByText(message)).toBeInViewport({ ratio: 0.99 });
    }
    await reject('计划编码', /请输入计划编码/);
    await field('计划编码').fill('check-schedule');
    await field('计划名称').fill('状态巡检');
    await field('时区').fill('Asia/NoSuchZone');
    await reject('时区', /请输入有效时区/);
    await field('时区').fill('Asia/Hong_Kong');
    await field('Cron 表达式').fill('0 30 25 * * ?');
    await reject('Cron 表达式', /有效的六段 Cron/);
    await expect(field('计划名称')).toHaveValue('状态巡检');
    await dialog.getByRole('button', { name: '取消', exact: true }).click();
    await page.getByRole('button', { name: '放弃修改' }).click();
    await expect(dialog).toBeHidden();
  });
}
