import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose, login, selectMenu } from './console';

async function notifications(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const dialog = page.getByRole('dialog').last();
  await expect(rows).toHaveCount(20);
  return { main, rows, dialog };
}

test('通知翻页、详情收起、取消再重发，筛选后仅重发当前页', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(9);
  await main.locator('.ant-pagination-prev').click();
  await rows.first().getByText('详情').click();
  await dialog.getByText('重发', { exact: true }).click();
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toContainText('1 / 3');
  await dialog.getByText('重发', { exact: true }).click();
  await dialog.getByText('确认重发', { exact: true }).click();
  await expect(dialog).toContainText('2 / 3');
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(rows.first()).toContainText('已发送');
  await choose(page, main.getByRole('combobox', { name: '状态' }), '失败');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(5);
  await main.getByText('批量重发', { exact: true }).click();
  await expect(dialog).toContainText('本页 5 条');
  await dialog.getByText('确认重发', { exact: true }).click();
  await expect(rows).toHaveCount(0);
  await expect(main.getByRole('group', { name: '批量重发结果' })).toBeFocused();
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
  await expect(main.getByRole('button', { name: '批量重发' })).toBeDisabled();
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('业务类型').fill('message_delivery');
  await main.getByRole('button', { name: '查询' }).click();
  // Operator dispatch acts on the chosen delivery. It does not schedule a second send.
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('message_delivery / 5102');
});

test('回调核对必填、提交、重新打开看历史并跟随任务链接', async ({ consolePage: page }) => {
  const { rows, dialog } = await notifications(page);
  const row = rows.nth(1);
  await row.getByText('详情').click();
  await dialog.getByText('记录核对').click();
  await dialog.getByText('提交核对').click();
  await expect(dialog).toContainText('请填写与原幂等键');
  await dialog.getByLabel('核对依据').fill('本地验收工单 035');
  await dialog.getByText('提交核对').click();
  await expect(row).toContainText('已发送');
  await dialog.getByText('关闭', { exact: true }).click();
  await row.getByText('详情').click();
  await dialog.getByText('核对记录（1）').click();
  await expect(dialog).toContainText('本地验收工单 035');
  await dialog.getByText('异步任务 1001').click();
  await expect(page).toHaveURL(/#\/platform\/async-jobs\?jobId=1001$/);
  await expect(dialog).toContainText('5102');
});

test('模板下一版取消和发布、回查版本，事件调试读到新版后停启', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.getByText('消息模板', { exact: true }).click();
  const first = rows.first();
  await first.getByText('新建下一版').click();
  await dialog.getByLabel('模板名称').fill('不保存');
  await dialog.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(dialog).toBeHidden();
  await expect(first).toContainText('任务状态通知');
  await first.getByText('新建下一版').click();
  await dialog.locator('#bodyTemplate').fill('任务已经归档');
  await dialog.getByText('保存', { exact: true }).click();
  await expect(first).toContainText('线上 v1');
  await first.getByText('预览/试发').click();
  await dialog.getByText('服务端预览').click();
  await expect(dialog).toContainText('任务已经归档');
  await dialog.getByText('关闭', { exact: true }).click();
  await first.getByText('发布', { exact: true }).click();
  await expect(first).toContainText('已发布');
  await first.getByText('版本历史', { exact: true }).click();
  await expect(dialog).toContainText('2 条记录');
  await expect(dialog.getByRole('button', { name: '查看版本 2' })).toContainText('最新编辑');
  await expect(dialog.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await main.getByText('事件规则', { exact: true }).click();
  await first.getByText('链路调试').click();
  await dialog.getByText('干跑校验').click();
  await expect(dialog).toContainText('任务已经归档');
  await expect(dialog).toContainText('RESOLVED');
  await dialog.getByText('关闭', { exact: true }).click();
  for (const action of ['停用', '启用']) {
    await first.getByText(action, { exact: true }).click();
    if (action === '停用') await page.locator('.ant-popover:visible').getByText('确定停用', { exact: true }).click();
    await expect(first).toContainText('已' + action);
  }
});

test('取消应用 MQ 默认发送目标后，手动发送可选择目标并从投递记录回查', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messaging');
  const main = page.locator('main');
  await main.getByText('发送目标', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').getByText('详情').click();
  const drawer = page.getByRole('dialog', { name: /应用任务投递/ });
  await drawer.getByText('取消默认', { exact: true }).click();
  await page.getByText('确认取消默认', { exact: true }).click();
  await expect(drawer.getByText('设为默认', { exact: true })).toBeVisible();
  await drawer.getByText('返回列表').click();
  const { rows, dialog } = await notifications(page);
  await main.getByText('手动发送').click();
  await expect(dialog).toContainText('后台线程');
  await expect(dialog).not.toContainText('将使用应用默认 MQ');
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-1');
  await dialog.getByRole('combobox', { name: 'MQ 发送目标' }).press('ArrowDown');
  await page
    .locator('.ant-select-dropdown:visible')
    .getByText(/应用任务投递/)
    .first()
    .click();
  await dialog.getByRole('tab', { name: '模板绑定' }).click();
  await dialog.getByRole('combobox', { name: '模板编码' }).fill('task-notice');
  await dialog.getByRole('tab', { name: '收件人策略' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '策略类型' }), '任务负责人 (TASK_OWNER)');
  await dialog.getByText('发送通知').click();
  await expect(dialog).toBeHidden();
  await expect(main).toContainText('共 30 条');
  await expect(rows.first()).toContainText('已发送');
  await rows.first().getByText('详情').click();
  await expect(dialog).toContainText('任务状态已更新');
});

test('邮件设置保存签名与凭据，重新加载并更新通道账号', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.getByText('邮件设置', { exact: true }).click();
  await choose(page, main.getByRole('combobox', { name: 'SMTP 认证凭据' }), '演示服务账号 · USERNAME_PASSWORD');
  await main.getByText('绑定 SMTP 凭据', { exact: true }).click();
  await expect(main).toContainText('连接修订 2');
  await main.locator('#textTemplate').fill('运营组');
  await main.getByText('保存邮件设置', { exact: true }).click();
  await main.locator('#textTemplate').fill('未保存');
  await main.getByText('重新加载', { exact: true }).click();
  await expect(main.locator('#textTemplate')).toHaveValue('运营组');
  await main.getByText('通道账号', { exact: true }).click();
  await rows.first().getByText('编辑').click();
  await dialog.getByLabel('账号名称').fill('系统提醒');
  await dialog.getByText('保存', { exact: true }).click();
  await expect(rows.first()).toContainText('系统提醒');
});

test('协作组织经运行中心进入消息记录，不能改写配置', async ({ entryPage: page }) => {
  await login(page, '协作组织');
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '运行中心' }).click();
  await openMenu(page, '/platform/messages/records');
  const main = page.locator('main');
  await expect(main.getByText('消息模板', { exact: true })).toHaveCount(0);
  await main.locator('tr[data-row-key]').first().getByText('详情').click();
  await expect(page.getByRole('dialog')).toContainText('投递详情');
});

async function audience(page: Page) {
  const dialog = page.getByRole('dialog').last();
  await dialog.getByRole('tab', { name: '收件人策略' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '策略类型' }), '组织与用户 (IAM_AUDIENCE)');
  async function add(field: string, label: string) {
    const input = dialog.getByRole('combobox', { name: field, exact: true });
    await input.click();
    await input.fill(label.split(' · ')[0]);
    const menu = await selectMenu(page, input);
    await menu.getByTitle(label, { exact: true }).click();
    await input.press('Escape');
  }
  await add('指定用户', '周宁 · employee1');
  await add('指定角色', '审计员 · AUDITOR');
  await add('指定组织', '研发部');
}

test('事件规则合并用户、角色与组织，去重预估和全员范围切换', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.getByText('事件规则', { exact: true }).click();
  await rows.first().getByText('编辑').click();
  await audience(page);
  const estimate = dialog.getByText('预估人数', { exact: true });
  await estimate.click();
  await expect(dialog).toContainText('预计 8 人');
  await expect(dialog).toContainText('周* · 产品部');
  await choose(page, dialog.getByRole('combobox', { name: '受众范围' }), '全部启用用户');
  await expect(dialog).not.toContainText('预计 8 人');
  await estimate.click();
  await expect(dialog).toContainText('预计 28 人');
  await dialog.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(dialog).toBeHidden();
});

test('手动发送按所选受众逐人生成记录，用户和角色重合时只投递一次', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.getByText('手动发送').click();
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-2');
  await dialog.getByRole('tab', { name: '模板绑定' }).click();
  await dialog.getByRole('combobox', { name: '模板编码' }).fill('task-notice');
  await audience(page);
  await dialog.getByText('发送通知').click();
  await expect(dialog).toBeHidden();
  await expect(main).toContainText('共 37 条');
  await expect(rows.filter({ hasText: '1002' })).toHaveCount(1);
  // 周宁也是审计员，另外七名收件人来自研发部。
  for (const id of ['1003', '1008', '1012', '1016', '1020', '1024', '1028']) {
    await expect(rows.filter({ hasText: id })).toHaveCount(1);
  }
  await expect(rows.first()).toContainText('1028');
});

test('协作组织在窄屏确认重发后核对回执，清除筛选仍可继续查看记录', async ({ entryPage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await login(page, '协作组织');
  await page.getByRole('button', { name: /打开用户菜单/ }).click();
  await page.getByRole('menuitem', { name: '运行中心' }).click();
  await page.getByRole('button', { name: '打开导航' }).click();
  await openMenu(page, '/platform/messages/records');
  const main = page.getByRole('main', { name: '通知投递记录' });
  const list = main.getByRole('region', { name: '发送消息记录' });
  const cards = list.getByRole('article');
  await expect(cards).toHaveCount(20);
  await list.getByRole('listitem', { name: '下一页' }).press('Enter');
  await expect(cards).toHaveCount(9);
  await expect(list.getByRole('listitem', { name: '2', exact: true })).toBeFocused();
  const filters = main.getByRole('button', { name: /筛选条件/ });
  await filters.click();
  await choose(page, main.getByRole('combobox', { name: '状态' }), '失败');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(cards).toHaveCount(6);
  await filters.click();
  const batch = main.getByRole('button', { name: '批量重发' });
  const confirm = page.getByRole('dialog', { name: /确认重发本页 6 条通知/ });
  await batch.press('Enter');
  await confirm.getByRole('button', { name: /取\s*消/ }).press('Enter');
  await expect(batch).toBeFocused();
  await expect(cards).toHaveCount(6);
  await page.keyboard.press('Enter');
  await confirm.getByRole('button', { name: '确认重发' }).press('Enter');
  await expect(confirm).toBeHidden();
  await expect(cards).toHaveCount(0);
  await expect(batch).toBeDisabled();
  const receipt = main.getByRole('group', { name: '批量重发结果' });
  await expect(receipt).toContainText('已受理 6 条');
  await expect(receipt).toBeFocused();
  await list.getByRole('button', { name: '清除筛选' }).press('Enter');
  await expect(list).toBeFocused();
  await expect(cards).toHaveCount(20);
  await expect(list).toContainText('1–20 条，共 29 条');
});
