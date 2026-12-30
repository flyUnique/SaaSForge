import { expect, type Page } from '@playwright/test';
import {
  expectObjectTitle,
  test,
  openMenu,
  choose,
  expectLocalFormLabels,
  login,
  selectMenu,
  switchTenant
} from './console';
import { holdRequest, interrupt } from './mockTransport';
import { workspace } from './messagingWorkspace';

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
  await expect(main).toContainText(/App连接修订 1 · 已绑定凭据 \d+/);
  await expect(main.getByRole('button', { name: '绑定 SMTP 凭据' })).toHaveCount(0);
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
  await expectObjectTitle(dialog, '通知变量', '新增变量');
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-2');
  const rate = dialog.getByRole('spinbutton', { name: '限流秒数' });
  await rate.fill('-1');
  await dialog.getByRole('tab', { name: '模板绑定' }).click();
  await dialog.getByRole('combobox', { name: '模板编码' }).fill('task-notice');
  await audience(page);
  await dialog.getByText('发送通知').click();
  await expect(rate).toBeFocused({ timeout: 2300 });
  await expect(rate).toHaveValue('-1');
  await rate.fill('0');
  await dialog.getByText('发送通知').click();
  await expect(dialog).toBeHidden();
  await expect(main).toContainText('共 37 条');
  await expect(rows.filter({ hasText: '1002' })).toHaveCount(1);
  // 周宁也是审计员，另外七名收件人来自研发部。
  for (const id of ['1003', '1008', '1012', '1016', '1020', '1024', '1028']) {
    await expect(rows.filter({ hasText: id })).toHaveCount(1);
  }
  await expect(rows.first()).toContainText('1028');
  await openMenu(page, '/platform/messaging');
  await main.getByText('发送目标', { exact: true }).click();
  await rows.getByText('详情').click();
  await expect(dialog).toContainText('保留任务目标：8');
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

test('调试规则修改变量时清除上次结果，折叠后自动定位错误，修正后可继续干跑', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.getByText('事件规则', { exact: true }).click();
  const open = rows.filter({ hasText: '任务完成提醒' }).getByRole('button', { name: '链路调试' });
  await open.click();
  const advanced = dialog.getByText('高级选项（一般不用改）');
  const json = dialog.getByRole('textbox', { name: '额外变量 JSON' });
  const run = () => dialog.getByRole('button', { name: '干跑校验' }).click();
  const result = dialog.getByRole('region', { name: '站内信预览' });
  await run();
  await expect(result).toContainText('任务状态已更新');
  await advanced.click();
  await json.fill('{"ownerId":');
  await expect(result).toHaveCount(0);
  await expect(dialog).not.toContainText('RESOLVED');
  await advanced.click();
  await expect(json).toBeHidden();
  await run();
  await expect(json).toBeFocused();
  await expect(json).toHaveAttribute('aria-invalid', 'true');
  await expect(dialog).toContainText('额外变量不是有效 JSON');
  await json.fill('{"ownerId":1002}');
  await run();
  await expect(dialog).toContainText('变量 ownerId 必须是字符串');
  await json.fill('{"ownerId":"1002","creatorId":"1001"}');
  await run();
  await expect(result).toContainText('任务状态已更新');
  await expect(dialog).toContainText('TASK_OWNER · RESOLVED');
  await expect(json).not.toHaveAttribute('aria-invalid', 'true');
  await expect(dialog).not.toContainText('必须是字符串');
  await dialog.getByLabel('真实发送到测试通道').check();
  await expect(result).toHaveCount(0);
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(json).toHaveValue('{"ownerId":"1002","creatorId":"1001"}');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(dialog).toBeHidden();
  await expect(open).toBeFocused();
  await open.click();
  await expect(result).toHaveCount(0);
  await expect(dialog.getByLabel('真实发送到测试通道')).not.toBeChecked();
});

test('模板高级变量在试发确认前校验，改动立即移除旧预览，复原后可重新预览', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  await main.getByText('消息模板', { exact: true }).click();
  await rows.filter({ hasText: 'task-notice' }).getByText('预览/试发').click();
  const preview = () => dialog.getByRole('button', { name: '服务端预览' }).click();
  const result = dialog.getByRole('region', { name: '站内信预览' });
  await preview();
  await expect(result).toContainText('任务状态已更新');
  const toggle = dialog.getByText('高级变量 JSON', { exact: true });
  await toggle.click();
  const json = dialog.getByRole('textbox', { name: '高级变量 JSON' });
  await json.fill('{"unknown":"value"}');
  await expect(result).toHaveCount(0);
  await toggle.click();
  const live = dialog.getByLabel('真实发送到测试通道');
  await live.check();
  await choose(page, dialog.getByRole('combobox', { name: '测试通道' }), '邮件');
  await dialog.getByLabel('测试邮箱').fill('review@example.invalid');
  await dialog.getByText('真实发送', { exact: true }).click();
  await expect(json).toBeFocused();
  await expect(dialog).toContainText('变量 unknown 未在模板 Schema 中声明');
  await expect(page.getByRole('dialog')).toHaveCount(1);
  await live.uncheck();
  await json.fill('{}');
  await preview();
  await expect(result).toContainText('任务状态已更新');
  await expect(dialog).not.toContainText('未在模板 Schema 中声明');
});

test('投递抽屉能分别查看和收起原始快照、供应商与时间，切换记录不残留上次内容', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await notifications(page);
  const details = (n: number) => rows.nth(n).getByRole('button', { name: '详情', exact: true });
  await details(0).click();
  const raw = dialog.getByText('原始正文快照', { exact: true });
  const meta = dialog.getByText('供应商与投递时间', { exact: true });
  await raw.click();
  const snapshot = dialog.locator('.ant-collapse-content:visible').filter({ hasText: '任务 1 处理结果' });
  await expect(snapshot).toBeVisible();
  await meta.click();
  await expect(dialog.getByText('5100', { exact: true })).toBeVisible();
  await expect(snapshot).toBeVisible();
  await raw.click();
  await expect(snapshot).toBeHidden();
  await meta.click();
  await expect(dialog.getByText('5100', { exact: true })).toBeHidden();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(details(0)).toBeFocused();
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(9);
  await details(0).click();
  await raw.click();
  await expect(dialog.locator('.ant-collapse-content:visible')).toContainText('任务 21 处理结果');
  await expect(dialog).not.toContainText('任务 1 处理结果');
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(details(0)).toBeFocused();
  await expect(rows).toHaveCount(9);
});

test('总部受众切换包含下级组织后清空旧估算，重试预估及实际投递只覆盖直属成员', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await notifications(page);
  const recipients = dialog.getByRole('tab', { name: '收件人策略' });
  const includeHeadOffice = async () => {
    await recipients.click();
    await choose(page, dialog.getByRole('combobox', { name: '策略类型' }), '组织与用户 (IAM_AUDIENCE)');
    const org = dialog.getByRole('combobox', { name: '指定组织' });
    await org.click();
    await org.fill('总部');
    await (await selectMenu(page, org)).getByTitle('总部', { exact: true }).click();
    await org.press('Escape');
  };
  await main.getByRole('tab', { name: '事件规则' }).click();
  await rows.first().getByText('编辑').click();
  await includeHeadOffice();
  const children = dialog.getByRole('switch', { name: '包含下级组织' });
  const onlyActive = dialog.getByRole('switch', { name: '仅启用用户' });
  await expect(onlyActive).toBeChecked();
  await expect(onlyActive).toBeDisabled();
  await expect(children).toBeChecked();
  const estimate = dialog.getByText('预估人数', { exact: true });
  await estimate.click();
  await expect(dialog).toContainText('预计 28 人');
  await children.click();
  await expect(children).not.toBeChecked();
  await expect(dialog).not.toContainText('预计 28 人');
  await interrupt(page, /\/notifications\/recipient-strategies\/estimate$/, 'send');
  await estimate.click();
  await expect(dialog).toContainText('受众人数预估失败，请重试');
  await estimate.click();
  await expect(dialog).toContainText('预计 7 人');
  await expect(dialog).not.toContainText('受众人数预估失败');
  await dialog.getByText('保存草稿', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await rows.first().getByText('编辑').click();
  await recipients.click();
  await expect(children).not.toBeChecked();
  await estimate.click();
  await expect(dialog).toContainText('预计 7 人');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await main.getByRole('tab', { name: '发送消息记录' }).click();
  await main.getByText('手动发送').click();
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-hq');
  await dialog.getByRole('tab', { name: '模板绑定' }).click();
  await dialog.getByRole('combobox', { name: '模板编码' }).fill('task-notice');
  await includeHeadOffice();
  await expect(estimate).toHaveCount(0);
  await children.click();
  await dialog.getByRole('tab', { name: '发送内容' }).click();
  await recipients.click();
  await expect(children).not.toBeChecked();
  await dialog.getByText('发送通知', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(main).toContainText('共 36 条');
  for (let i = 0; i < 7; i++) {
    await expect(rows.nth(i)).toContainText('已发送');
    await expect(rows.nth(i)).toContainText('task-notice');
  }
  await expect(rows.nth(7)).toContainText('失败');
});

test('按供应商编号和脱敏收件人查询，重发回写供应商状态和时间，已送达与失败记录有各自时间', async ({
  consolePage: page
}) => {
  const { main, rows, dialog } = await notifications(page);
  const keyword = main.getByRole('textbox', { name: '模板编码 / 收件人 / 供应商消息 ID' });
  const search = async (value: string) => {
    await keyword.fill(value);
    await main.getByRole('button', { name: '查询', exact: true }).click();
  };
  const inspect = async (index: number) => {
    await rows.nth(index).getByText('详情', { exact: true }).click();
    await dialog.getByText('供应商与投递时间', { exact: true }).click();
  };
  const meta = (label: string) =>
    dialog
      .locator('th')
      .filter({ hasText: new RegExp('^' + label + '$') })
      .locator('xpath=following-sibling::td[1]');
  const time = /^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d$/;
  const close = async () => {
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
  };
  await search('saasforge-email-5104');
  await expect(rows).toHaveCount(1);
  await inspect(0);
  await expect(meta('供应商消息 ID')).toHaveText('saasforge-email-5104');
  await expect(meta('供应商状态')).toHaveText('ACCEPTED');
  await expect(meta('发送时间')).toHaveText(time);
  await expect(meta('送达时间')).toHaveText('—');
  await expect(meta('失败时间')).toHaveText('—');
  await close();
  await search('任务 4 处理结果');
  await expect(rows).toHaveCount(0);
  await search('local-inbox-5103');
  await expect(rows).toHaveCount(1);
  await inspect(0);
  await expect(dialog).toContainText('已送达');
  await expect(meta('发送时间')).toHaveText(time);
  await expect(meta('送达时间')).toHaveText(time);
  await expect(meta('失败时间')).toHaveText('—');
  await close();
  await keyword.fill('c***@example.invalid');
  await choose(page, main.getByRole('combobox', { name: '状态' }), '失败');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(rows).toHaveCount(3);
  await inspect(0);
  await expect(meta('失败时间')).toHaveText(time);
  await expect(meta('发送时间')).toHaveText('—');
  await dialog.getByRole('button', { name: '重发', exact: true }).click();
  await page.getByRole('button', { name: '确认重发', exact: true }).click();
  await expect(rows).toHaveCount(2);
  await expect(meta('供应商消息 ID')).toHaveText('saasforge-email-5106');
  await expect(meta('供应商状态')).toHaveText('ACCEPTED');
  await expect(meta('失败时间')).toHaveText('—');
  await expect(meta('发送时间')).toHaveText(time);
  await close();
  await main.getByRole('button', { name: '重置', exact: true }).click();
  await expect(rows).toHaveCount(20);
  await search('saasforge-email-5106');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('已发送');
});

test('批量确认期间最后一条已被重发，整批拒绝且不改动其他记录，重新核对后仅提交剩余五条', async ({
  consolePage: page
}) => {
  const { main, rows } = await notifications(page);
  await choose(page, main.getByRole('combobox', { name: '状态' }), '失败');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(rows).toHaveCount(6);
  const retry = main.getByRole('button', { name: '批量重发' });
  await retry.click();
  const confirm = page.getByRole('dialog', { name: '确认重发本页 6 条通知？' });
  await expect(confirm).toContainText('投递 5126');
  // Another operator completes the final row after the preview. Both calls stay on the local mock.
  await page.evaluate(() => {
    const local = window.fetch;
    window.fetch = async (input, init) => {
      const url = new URL(input instanceof Request ? input.url : input, location.href);
      if (!url.pathname.endsWith('/notifications/deliveries/dispatch-selected')) return local(input, init);
      window.fetch = local;
      const { selections } = JSON.parse(String(init?.body));
      const result = await local(input, { ...init, body: JSON.stringify({ selections: selections.slice(-1) }) });
      if (!result.ok) throw new Error('Concurrent mock dispatch failed');
      return local(input, init);
    };
  });
  const submit = confirm.getByRole('button', { name: '确认重发' });
  await submit.click();
  await expect(confirm).toContainText('投递状态或范围已变化，本次未发送');
  await expect(submit).toBeDisabled();
  await expect(rows).toHaveCount(5);
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(confirm).toBeHidden();
  await retry.click();
  const next = page.getByRole('dialog', { name: '确认重发本页 5 条通知？' });
  await expect(next).toContainText('投递 5101');
  await expect(next).not.toContainText('投递 5126');
  await next.getByRole('button', { name: '确认重发' }).click();
  await expect(next).toBeHidden();
  await expect(rows).toHaveCount(0);
  await expect(main.getByRole('group', { name: '批量重发结果' })).toContainText('已受理 5 条');
});

test('单条重发回执中断后禁止直接重复提交，取消确认后保留核对后的投递和焦点', async ({ consolePage: page }) => {
  const { rows } = await notifications(page);
  const detail = rows.first().getByRole('button', { name: '详情' });
  await detail.click();
  const record = page.getByRole('dialog', { name: '投递详情 · 5101' });
  await record.getByRole('button', { name: '重发' }).click();
  const confirmation = page.getByRole('dialog', { name: '确认重发这条通知？' });
  await interrupt(page, /\/notifications\/deliveries\/dispatch-selected$/, 'response');
  const submit = confirmation.getByRole('button', { name: '确认重发' });
  await submit.click();
  await expect(confirmation).toContainText('发送结果尚未确认，请先核对投递状态');
  await expect(submit).toBeDisabled();
  await confirmation.getByRole('button', { name: '取消' }).click();
  await expect(confirmation).toBeHidden();
  await expect(record).toContainText('已发送');
  await expect(record).toContainText('2 / 3');
  await expect(record.getByRole('button', { name: '重发' })).toHaveCount(0);
  await expect(record.locator(':focus')).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(record).toBeHidden();
  await expect(detail).toBeFocused();
  await detail.click();
  await expect(record).toContainText('2 / 3');
});

test('调试草稿逐项匹配业务类型和业务 ID，不匹配不渲染也不生成投递，留空沿用规则值', async ({ consolePage: page }) => {
  const { main, rows } = await notifications(page);
  await main.getByText('事件规则', { exact: true }).click();
  const row = rows.filter({ hasText: 'task-completion' });
  await row.getByText('编辑', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: '编辑事件规则' });
  await editor.getByRole('tab', { name: '触发与上下文' }).click();
  await editor.getByLabel('业务类型 bizType').fill('task');
  await editor.getByLabel('业务 ID bizId').fill('TASK-28');
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(row).toContainText('有未发布草稿');
  const open = row.getByRole('button', { name: '链路调试' });
  await open.click();
  const debug = page.getByRole('dialog', { name: /链路调试/ });
  await debug.getByText('高级选项（一般不用改）').click();
  const type = debug.getByRole('textbox', { name: 'bizType' });
  const id = debug.getByRole('textbox', { name: 'bizId' });
  await expect(type).toHaveValue('task');
  await expect(id).toHaveValue('TASK-28');
  const run = () => debug.getByRole('button', { name: '干跑校验' }).click();
  const result = debug.getByRole('region', { name: '站内信预览' });
  const unmatched = debug.getByRole('alert').filter({ hasText: '规则条件未匹配' });
  await run();
  await expect(result).toContainText('任务状态已更新');
  await type.fill('TASK');
  await expect(result).toHaveCount(0);
  await run();
  await expect(unmatched).toContainText('干跑');
  await expect(result).toHaveCount(0);
  await expect(debug).not.toContainText('TASK_OWNER · RESOLVED');
  await type.clear();
  await expect(unmatched).toHaveCount(0);
  await run();
  await expect(result).toContainText('任务状态已更新');
  await id.fill('TASK-29');
  const live = debug.getByLabel('真实发送到测试通道');
  await live.check();
  const send = debug.getByRole('button', { name: '真实发送', exact: true });
  await send.click();
  await expect(debug).toContainText('请选择测试通道');
  await expect(page.getByRole('dialog', { name: '确认规则链路真实发送？' })).toHaveCount(0);
  await choose(page, debug.getByRole('combobox', { name: '测试通道' }), '站内信');
  await send.click();
  const confirm = page.getByRole('dialog', { name: '确认规则链路真实发送？' });
  await confirm.getByText('确认发送', { exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(unmatched).toContainText('未创建消息请求');
  await expect(debug).not.toContainText('FIXED_RECIPIENTS');
  await expect(result).toHaveCount(0);
  await live.uncheck();
  await id.clear();
  await run();
  await expect(result).toContainText('任务状态已更新');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(open).toBeFocused();
  await main.getByText('发送消息记录', { exact: true }).click();
  await expect(main).toContainText('共 29 条');
});

test('SMTP 绑定固定当前修订，成功后收起操作并恢复焦点，跨租户读取同一 App 绑定并阻止材料轮换', async ({
  consolePage: page
}) => {
  const { main } = await notifications(page);
  const settings = main.getByRole('tab', { name: '邮件设置' });
  await settings.click();
  const bound = main.getByText(/App连接修订 1 · 已绑定凭据 \d+/);
  const picker = main.getByRole('combobox', { name: 'SMTP 认证凭据' });
  const bind = main.getByRole('button', { name: '绑定 SMTP 凭据' });
  await expect(main).toContainText('App连接修订 1 · 待绑定');
  await expect(bind).toBeDisabled();
  await choose(page, picker, '演示服务账号 · USERNAME_PASSWORD');
  await bind.press('Enter');
  await expect(bound).toBeVisible();
  await expect(bound).toBeFocused();
  await expect(picker).toHaveCount(0);
  await expect(bind).toHaveCount(0);
  const status = await bound.innerText();
  await switchTenant(page, '研发租户');
  await settings.click();
  await expect(bound).toHaveText(status);
  await expect(bind).toHaveCount(0);
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: 'App 凭据' }).click();
  await main.getByRole('row').filter({ hasText: 'app-username-password' }).getByText('替换材料').click();
  const edit = page.getByRole('dialog', { name: '整体替换材料' });
  await edit.getByLabel('用户名', { exact: true }).fill('preview');
  await edit.getByLabel('密码', { exact: true }).fill('mock-only');
  await edit.getByText('保存', { exact: true }).click();
  await expect(edit).toContainText('当前材料版本仍被资源固定引用');
  await edit.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(edit).toBeHidden();
  await switchTenant(page, '演示租户');
  await openMenu(page, '/platform/messages');
  await settings.click();
  await expect(bound).toHaveText(status);
  await expect(bind).toHaveCount(0);
});

const smtpUrl = /\/notifications\/email-settings\/smtp-credential$/;
for (const phase of ['send', 'response'] as const) {
  test('SMTP 绑定中断后重新核对连接修订，仅未受理时保留选择重试 · ' + phase, async ({ consolePage: page }) => {
    const { main } = await notifications(page);
    await main.getByRole('tab', { name: '邮件设置' }).click();
    await choose(page, main.getByRole('combobox', { name: 'SMTP 认证凭据' }), '演示服务账号 · USERNAME_PASSWORD');
    const bind = main.getByRole('button', { name: '绑定 SMTP 凭据' });
    const bound = main.getByText(/App连接修订 1 · 已绑定凭据 \d+/);
    await interrupt(page, smtpUrl, phase, 'PUT');
    await bind.click();
    if (phase === 'send') {
      await expect(main).toContainText('SMTP 凭据绑定失败');
      await expect(bind).toBeEnabled();
      await expect(main).toContainText('演示服务账号 · USERNAME_PASSWORD');
      await bind.click();
    }
    await expect(bound).toBeVisible();
    await expect(bind).toHaveCount(0);
    await expect(main).not.toContainText('SMTP 凭据绑定失败');
  });
}
test('SMTP 绑定回执较慢时可以继续编辑签名，完成后不抢焦点', async ({ consolePage: page }) => {
  const { main } = await notifications(page);
  await main.getByRole('tab', { name: '邮件设置' }).click();
  await choose(page, main.getByRole('combobox', { name: 'SMTP 认证凭据' }), '演示服务账号 · USERNAME_PASSWORD');
  const release = await holdRequest(page, smtpUrl, 'PUT');
  await main.getByRole('button', { name: '绑定 SMTP 凭据' }).press('Enter');
  const signature = main.locator('#textTemplate');
  await signature.fill('正在输入');
  await release();
  await expect(main).toContainText(/App连接修订 1 · 已绑定凭据 \d+/);
  await expect(signature).toBeFocused();
  await expect(signature).toHaveValue('正在输入');
});

test('手动发送的 MQ 筛选不混入默认项或已选项，选择清空搜索，恢复自动后留在选择框', async ({ consolePage: page }) => {
  const { main, dialog } = await notifications(page);
  await main.getByText('手动发送').click();
  const mq = dialog.getByRole('combobox', { name: 'MQ 发送目标' });
  await expect(mq).toBeEnabled();
  await expectLocalFormLabels(dialog, 'MQ 发送目标');
  await dialog.locator('label').filter({ hasText: 'MQ 发送目标' }).click();
  await expect(mq).toBeFocused();
  const option = '应用任务投递 (job-target) · KAFKA · jobs';
  await choose(page, mq, option, 'job-target');
  await expect(dialog).toContainText('指定 MQ：KAFKA · jobs');
  await mq.press('ArrowDown');
  await mq.fill('no-such-job');
  const menu = await selectMenu(page, mq);
  await expect(dialog).toContainText('第 1 页 · 0 个目标');
  await expect(menu).toContainText('没有匹配的可用目标');
  await expect(menu.getByTitle(option, { exact: true })).toHaveCount(0);
  await mq.press('Tab');
  await expect(mq).toHaveAttribute('aria-expanded', 'false');
  await expect(mq).toHaveValue('');
  await expect(dialog.getByTitle(option, { exact: true })).toBeVisible();
  await expect(dialog).toContainText('筛选：no-such-job');
  await mq.press('ArrowDown');
  await expect(mq).toHaveValue('no-such-job');
  await mq.press('Escape');
  await expect(dialog).toContainText('第 1 页 · 1 个目标');
  await expect(dialog).toContainText('指定 MQ：KAFKA · jobs');
  await dialog.getByRole('button', { name: '自动选择（应用默认 MQ / 后台线程）' }).press('Enter');
  await expect(dialog).toContainText('将使用应用默认 MQ');
  await expect(mq).toBeFocused();
});

test('手动发送清除 MQ 筛选保留指定目标，按编码或名称查询，较慢响应不能覆盖清除后的列表', async ({
  consolePage: page
}) => {
  const { main, dialog } = await notifications(page);
  await page.setViewportSize({ width: 360, height: 820 });
  await main.getByText('手动发送').click();
  const mq = dialog.getByRole('combobox', { name: 'MQ 发送目标' });
  const clear = dialog.getByRole('button', { name: '清除目标筛选' });
  const automatic = dialog.getByRole('button', { name: '自动选择（应用默认 MQ / 后台线程）' });
  const label = '应用任务投递 (job-target) · KAFKA · jobs';
  const selected = async () => {
    await expect(mq).toBeFocused();
    await expect(dialog).toContainText('第 1 页 · 1 个目标');
    await expect(dialog).toContainText('指定 MQ：KAFKA · jobs');
    await expect(dialog.getByTitle(label, { exact: true })).toBeVisible();
    await expect(clear).toHaveCount(0);
  };
  await expect(mq).toBeEnabled();
  await choose(page, mq, label, 'job-target');
  await expect(dialog).toContainText('指定 MQ：KAFKA · jobs');
  await mq.press('ArrowDown');
  await mq.fill('jobs');
  await expect(dialog).toContainText('第 1 页 · 0 个目标');
  await mq.press('Tab');
  await clear.click();
  await selected();

  const release = await holdRequest(page, /\/notifications\/delivery-options$/, 'GET');
  await mq.press('ArrowDown');
  await mq.fill('延迟筛选');
  await expect(dialog).toContainText('正在加载目标');
  await mq.press('Tab');
  await clear.press('Enter');
  await selected();
  await release();
  await selected();
  await mq.press('ArrowDown');
  const menu = await selectMenu(page, mq);
  for (const [keyword, found] of [
    ['JOB_Tar%', true],
    ['应用%投递', true],
    ['任务_递', true],
    ['job\\_target', false],
    ['job-target ', false]
  ] as const) {
    await mq.fill(keyword);
    await expect(dialog).toContainText('第 1 页 · ' + (found ? 1 : 0) + ' 个目标');
    await expect(menu.getByTitle(label, { exact: true })).toHaveCount(found ? 1 : 0);
  }
  await mq.press('Escape');
  await selected();
  await automatic.press('Enter');
  await expect(dialog).toContainText('将使用应用默认 MQ');
  await expect(mq).toBeFocused();
});

test('应用 MQ 目标按页选取，保留指定项，失联时不显示上一页的候选，重试当前筛选页', async ({ consolePage: page }) => {
  test.slow();
  const { tab, editor, open, close, operate, pick, reference, save } = await workspace(page);
  await tab('发送目标');
  for (let i = 1; i <= 21; i++) {
    const code = String(i).padStart(2, '0');
    const name = '订单通知演示' + code;
    await tab('新增发送目标');
    await editor.getByLabel('配置编码').fill('queues-qa-' + code);
    await editor.getByLabel('显示名称').fill(name);
    await reference('应用事件集群 (events)');
    await pick('逻辑通道', 'async-job');
    await editor.getByLabel('Topic').fill('demo-orders-' + code);
    await save();
    await expect(editor).toBeHidden();
    await open(name);
    await operate('激活');
    await close();
  }
  const { main, dialog } = await notifications(page);
  await main.getByText('手动发送').click();
  const mq = dialog.getByRole('combobox', { name: 'MQ 发送目标' });
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  await expect(dialog).toContainText('第 1 页 · 22 个目标');
  await choose(page, mq, '订单通知演示01 (queues-qa-01) · KAFKA · demo-orders-01', 'queues-qa-01');
  await expect(dialog).toContainText('指定 MQ：KAFKA · demo-orders-01');
  await expect(dialog).toContainText('第 1 页 · 22 个目标');
  await page.setViewportSize({ width: 390, height: 740 });
  const next = button('下一页');
  const prev = button('上一页');
  await next.press('Enter');
  await expect(dialog).toContainText('第 2 页 · 22 个目标');
  await expect(prev).toBeFocused();
  await expect(prev).toBeInViewport();
  await expect(dialog).toContainText('指定 MQ：KAFKA · demo-orders-01');
  await mq.press('ArrowDown');
  await mq.fill('queues-qa');
  await expect(dialog).toContainText('第 1 页 · 21 个目标');
  await interrupt(page, /\/notifications\/delivery-options$/, 'send', 'GET');
  await next.click();
  const retry = button('重试加载目标');
  await expect(retry).toBeFocused();
  await expect(dialog).not.toContainText('第 2 页 · 21 个目标');
  await expect(dialog).toContainText('MQ 目标加载失败，当前选择已保留');
  await expect(mq).toHaveValue('');
  await expect(
    dialog.getByTitle('订单通知演示01 (queues-qa-01) · KAFKA · demo-orders-01', { exact: true })
  ).toBeVisible();
  await expect(dialog).toContainText('筛选：queues-qa');
  await retry.press('Enter');
  await expect(dialog).toContainText('第 2 页 · 21 个目标');
  await expect(prev).toBeFocused();
  await mq.press('ArrowDown');
  await expect(mq).toHaveValue('queues-qa');
  const menu = await selectMenu(page, mq);
  await expect(menu.getByTitle(/queues-qa-01/)).toHaveCount(0);
  await menu.getByTitle('订单通知演示21 (queues-qa-21) · KAFKA · demo-orders-21', { exact: true }).click();
  await expect(dialog).toContainText('指定 MQ：KAFKA · demo-orders-21');
  await expect(dialog).toContainText('第 1 页 · 22 个目标');
});
