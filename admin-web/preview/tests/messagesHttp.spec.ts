import { createHash } from 'node:crypto';
import { expect, type Page } from '@playwright/test';
import {
  choose,
  expectReadyButton,
  login,
  mockClipboard,
  openMenu,
  platform,
  selectMenu,
  switchTenant,
  test
} from './console';
import { workspace } from './messagingWorkspace';

async function callback(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const dialog = page.getByRole('dialog');
  await expect(rows).toHaveCount(20);
  await choose(page, main.getByRole('combobox', { name: '状态' }), '结果未知');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await rows.getByText('详情').click();
  await dialog.getByText('记录核对').click();
  const decision = dialog.getByLabel('核对结论');
  const evidence = dialog.getByLabel('核对依据');
  async function submit(reference: string) {
    await evidence.fill(reference);
    await dialog.getByText('提交核对').click();
  }
  return { main, rows, dialog, decision, evidence, submit };
}

const resume = '凭可验证的未受理证明恢复发送';

test('请求摘要在窄屏复制受限时可全选并重试，切换投递不会保留旧摘要', async ({ consolePage: page }) => {
  const { dialog, rows, main } = await callback(page);
  const copy = await mockClipboard(page, true);
  await page.setViewportSize({ width: 390, height: 844 });
  await dialog.getByText('发送事实与尝试（1）').click();
  const label = '请求摘要';
  const code = dialog.getByRole('button', { name: '复制' + label });
  const digest = await dialog
    .locator('.ant-descriptions-item-content')
    .filter({ has: page.getByRole('button', { name: '复制' + label }) })
    .getByText(/^[a-f0-9]{64}$/)
    .innerText();
  await code.click();
  const manual = dialog.getByRole('textbox', { name: label, exact: true });
  await expect(manual).toHaveValue(digest);
  await expect(manual).toHaveAttribute('readonly', '');
  await expectReadyButton(code);
  await code.press('Tab');
  await expect(manual).toBeFocused();
  expect(await manual.evaluate((el: HTMLInputElement) => [el.selectionStart, el.selectionEnd])).toEqual([
    0,
    digest.length
  ]);
  await copy(dialog, '复制' + label, digest);
  await expect(manual).toBeHidden();
  await expect(dialog.getByRole('button', { name: '已复制', exact: true })).toBeVisible();
  const fact = dialog.getByText('发送事实与尝试（1）');
  await fact.click();
  await expect(dialog.getByText(digest, { exact: true })).toBeHidden();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  const trigger = main.getByRole('region', { name: '发送消息记录' }).getByRole('button', { name: '详情', exact: true });
  await expectReadyButton(trigger);
  await trigger.press('Enter');
  await expect(dialog).toContainText('投递详情 · 5102');
  await page.setViewportSize({ width: 1440, height: 928 });
  await expect(rows.getByText('详情')).toBeVisible();
  await dialog.getByRole('button', { name: '关闭', exact: true }).first().click();
  await expect(dialog).toBeHidden();
  await expectReadyButton(trigger);
  await choose(page, main.getByRole('combobox', { name: '状态' }), '已发送');
  await main.getByText('查询', { exact: true }).click();
  await rows.first().getByText('详情').click();
  await expect(dialog).toBeVisible();
  await expect(dialog.getByText(digest)).toHaveCount(0);
});

test('结果未知时保留核对历史，放弃后进入已取消筛选，关闭详情能继续查询', async ({ consolePage: page }) => {
  const { main, rows, dialog, decision, submit } = await callback(page);
  await choose(page, decision, '继续保留未知');
  await submit('接收方仍在查询');
  await dialog.getByText('核对记录（1）').click();
  await expect(dialog).toContainText('接收方仍在查询');
  await expect(rows).toContainText('结果未知');
  await choose(page, decision, '放弃此投递，保留未知事实');
  await submit('对方已切换工单处理');
  await expect(dialog).toContainText('已取消');
  await expect(dialog).toContainText('HTTP_ABANDONED');
  await expect(dialog).toContainText('核对记录（2）');
  await expect(dialog.getByText('记录核对', { exact: true })).toHaveCount(0);
  await expect(rows).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(main.getByRole('region', { name: '发送消息记录' })).toBeFocused();
  await choose(page, main.getByRole('combobox', { name: '状态' }), '已取消');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await rows.getByText('详情').click();
  await expect(dialog.getByText('重发', { exact: true })).toHaveCount(0);
  await dialog.getByText('核对记录（2）').click();
  await expect(dialog).toContainText('对方已切换工单处理');
  await expect(dialog).toContainText('接收方仍在查询');
  await dialog.getByText('发送事实与尝试（1）').click();
  await expect(dialog).toContainText('UNKNOWN');
});

test('无证明服务时只能记录结论，原任务展示未知结果并禁止通用重试', async ({ consolePage: page }) => {
  const { dialog, decision } = await callback(page);
  await decision.press('ArrowDown');
  const menu = await selectMenu(page, decision);
  await expect(menu).toContainText('继续保留未知');
  await expect(menu).not.toContainText(resume);
  await decision.press('Escape');
  await dialog.getByText('异步任务 1001').click();
  await expect(dialog).toContainText('NOTIFICATION_HTTP_UNKNOWN');
  await expect(dialog).toContainText('message_delivery');
  const original = page.locator('main tr[data-row-key="1001"]');
  await expect(original).toContainText('notification.send-delivery');
  await expect(original.getByRole('button', { name: '重试', exact: true })).toHaveCount(0);
  await expect(dialog.getByRole('button', { name: '重试', exact: true })).toHaveCount(0);
});

test('研发租户核对证明与原调用关联，错误后原地修正，恢复生成新任务且保留第一次发送事实', async ({
  entryPage: page
}) => {
  await login(page, '研发租户');
  await platform(page);
  const { rows, dialog, decision, evidence, submit } = await callback(page);
  await choose(page, decision, resume);
  await submit('demo-proof-5103');
  await expect(dialog).toContainText('未受理证明');
  await expect(dialog.getByRole('alert').filter({ hasText: '未受理证明与原调用不匹配' })).toBeVisible();
  await expect(evidence).toHaveValue('demo-proof-5103');
  await expect(rows).toContainText('结果未知');
  await expect(dialog).toContainText('异步任务 1001');
  const now = Date.now();
  await page.clock.setFixedTime(now);
  await submit('demo-proof-5102');
  await expect(dialog).toContainText('异步任务 8001');
  await expect(dialog).toContainText('待发送');
  await expect(dialog).toContainText('0 / 3');
  await expect(rows).toHaveCount(0);
  await page.clock.setFixedTime(now + 5000);
  await dialog.getByText('刷新发送事实').click();
  await expect(dialog).toContainText('已发送');
  await dialog.getByText('发送事实与尝试（2）').click();
  await expect(dialog).toContainText('notification:5102');
  await expect(dialog).toContainText('UNKNOWN');
  await expect(dialog).toContainText('PUBLISHED');
  await dialog.getByText('核对记录（1）').click();
  await expect(dialog).toContainText('demo-proof-5102');
  await dialog.getByText('异步任务 8001').click();
  await expect(dialog).toContainText('notification.send-delivery');
  await expect(dialog).toContainText('5102');
  await expect(dialog.getByText('THREAD', { exact: true })).toBeVisible();
});

async function bindCallback(page: Page) {
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('tab', { name: '模板绑定' }).click();
  const channel = dialog.getByRole('combobox', { name: /^(?:\* )?渠道$/ });
  await choose(page, channel, 'HTTP 回调');
  await dialog.getByRole('combobox', { name: '模板编码' }).fill('job-hook');
  await dialog.getByRole('tab', { name: '收件人策略' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '策略类型' }), '固定收件人 (FIXED_RECIPIENTS)');
  await channel.press('Backspace');
  await channel.press('ArrowDown');
  await expect(channel).toHaveAttribute('aria-expanded', 'true');
  const menu = await selectMenu(page, channel);
  await menu.getByTitle('HTTP 回调', { exact: true }).click();
  await expect(channel).toBeFocused();
  await channel.press('Escape');
  await expect(channel).toHaveAttribute('aria-expanded', 'false');
  await dialog.getByText('新增固定收件人').click();
  await choose(page, dialog.getByRole('combobox', { name: '收件人类型' }), 'HTTP 回调目标');
  await choose(page, dialog.getByRole('combobox', { name: '收件人', exact: true }), '任务状态回调');
}

test('手动发送 HTTP 通知后任务和幂等键属于新投递，打开原投递时仍能独立核对', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const dialog = page.getByRole('dialog');
  await main.getByText('手动发送').click();
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-http');
  await bindCallback(page);
  const now = Date.now();
  await page.clock.setFixedTime(now);
  await dialog.getByText('发送通知').click();
  await expect(dialog).toBeHidden();
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows.first()).toContainText('job-hook');
  await expect(rows.first()).toContainText('待发送');
  await page.clock.setFixedTime(now + 5000);
  await rows.first().getByText('详情').click();
  await expect(dialog).toContainText('异步任务 8001');
  await expect(dialog).toContainText('投递详情 · 10302');
  await dialog.getByText('发送事实与尝试（1）').click();
  await expect(dialog).toContainText('notification:10302');
  await dialog.getByText('供应商与投递时间').click();
  await expect(dialog).toContainText('http-callback');
  await expect(dialog).toContainText('供应商状态202');
  await expect(dialog).toContainText('https://billing.example.com:443/jobs');
  await expect(dialog).toContainText(createHash('sha256').update('\x00\x00\x00\x08HTTP:202').digest('hex'));
  await expect(dialog).toContainText('PUBLISHED');
  await expect(dialog.getByRole('region', { name: 'HTTP 回调预览' })).toContainText('{"status":"completed"}');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await rows.filter({ hasText: '结果未知' }).getByText('详情').click();
  await expect(dialog).toContainText('异步任务 1001');
  await dialog.getByText('发送事实与尝试（1）').click();
  await expect(dialog).toContainText('notification:5102');
  await expect(dialog).not.toContainText('notification:10302');
  await expect(dialog).toContainText('UNKNOWN');
});

test('窄屏确认已接受后，关闭抽屉回到空列表，清除筛选能打开其他记录', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const dialog = page.getByRole('dialog');
  const region = main.getByRole('region', { name: '发送消息记录' });
  await page.setViewportSize({ width: 390, height: 844 });
  await main.getByText('筛选条件', { exact: true }).click();
  await choose(page, main.getByRole('combobox', { name: '状态' }), '结果未知');
  await main.getByText('查询', { exact: true }).click();
  const detail = region.getByRole('button', { name: '详情', exact: true });
  await expect(detail).toHaveCount(1);
  await detail.press('Enter');
  await dialog.getByText('记录核对').click();
  await dialog.getByLabel('核对依据').fill('接收方已确认');
  await dialog.getByText('提交核对').click();
  await expect(dialog).toContainText('已发送');
  await expect(detail).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(region).toBeFocused();
  await region.getByText('清除筛选').click();
  await expect(detail).toHaveCount(20);
  await detail.first().click();
  await expect(dialog).toContainText('投递详情 · 5101');
});

test('停用回调账号可取消，重新启用后旧代次仍保留原配置，不能用新账号修订恢复', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('通道账号', { exact: true }).click();
  const account = main.locator('tr[data-row-key]:visible').filter({ hasText: '任务状态回调' });
  await account.getByText('停用', { exact: true }).click();
  const confirm = page.locator('.ant-popover:visible');
  await confirm.getByText('取消', { exact: true }).click();
  await expect(account).toContainText('已启用');
  await expect(account.getByRole('button', { name: '停用', exact: true })).toBeFocused();
  await account.getByText('停用', { exact: true }).click();
  await confirm.getByText('确定停用', { exact: true }).click();
  await expect(account).toContainText('已停用');
  await expect(main.getByRole('region', { name: '消息通道账号' })).toBeFocused();
  await account.getByText('启用', { exact: true }).click();
  await expect(account).toContainText('已启用');
  await expect(main.getByRole('region', { name: '消息通道账号' })).toBeFocused();
  await main.getByText('发送消息记录', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: '结果未知' }).getByText('详情').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByText('记录核对').click();
  await choose(page, dialog.getByLabel('核对结论'), resume);
  await dialog.getByLabel('核对依据').fill('demo-proof-5102');
  await dialog.getByText('提交核对').click();
  await expect(dialog).toContainText('不能恢复原投递');
  await expect(dialog).toContainText('异步任务 1001');
  await expect(dialog).not.toContainText('核对记录（');
  await expect(dialog).toContainText('发送事实与尝试（1）');
});

test('模板试发先预览和校验，取消后不创建记录，确认后回执能打开新异步任务', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('消息模板', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'job-hook' }).getByText('预览/试发').click();
  const dialog = page.getByRole('dialog', { name: /模板预览/ });
  await dialog.getByText('服务端预览').click();
  await expect(dialog.getByRole('region', { name: 'HTTP 回调预览' })).toContainText('{"status":"completed"}');
  await dialog.getByLabel('真实发送到测试通道').check();
  await choose(page, dialog.getByRole('combobox', { name: '测试通道' }), 'HTTP 回调');
  await dialog.getByText('真实发送', { exact: true }).click();
  await expect(dialog).toContainText('请选择 HTTP 回调目标');
  await choose(page, dialog.getByRole('combobox', { name: 'HTTP 回调目标' }), '任务状态回调');
  const confirmation = page.getByRole('dialog', { name: '确认模板真实试发？' });
  await dialog.getByText('真实发送', { exact: true }).click();
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(confirmation).toBeHidden();
  await expect(dialog).not.toContainText('异步任务 8001');
  await dialog.getByText('真实发送', { exact: true }).click();
  const acceptedAt = Date.now();
  await page.clock.setFixedTime(acceptedAt);
  await confirmation.getByText('确认发送').click();
  await expect(dialog).toContainText('已受理，正在由异步任务投递');
  await expect(dialog).toContainText('目标=HTTP 回调 任务状态回调');
  await dialog.getByText('异步任务 8001').click();
  await expect(page).toHaveURL(/#\/platform\/async-jobs\?jobId=8001$/);
  await expect(page.getByRole('dialog')).toContainText('10302');
  await expect(page.getByRole('dialog').getByText('MQ', { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
  const job = main.locator('tr[data-row-key="8001"]');
  await expect(job).toContainText('待执行');
  await expect(job).toContainText('由所属模块管理');
  await expect(job.getByRole('button', { name: '取消', exact: true })).toHaveCount(0);
  await page.clock.setFixedTime(acceptedAt + 3000);
  await main.getByRole('button', { name: '刷新', exact: true }).click();
  await expect(job).toContainText('成功');
  await job.getByRole('button', { name: '查看', exact: true }).click();
  await expect(page.getByRole('dialog')).toContainText('"status": "SENT"');
});

test('事件规则试发只使用测试收件人，确认后显示目标并能查回消息记录', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('事件规则', { exact: true }).click();
  await main.getByText('链路调试', { exact: true }).click();
  const dialog = page.getByRole('dialog').first();
  await dialog.getByLabel('真实发送到测试通道').check();
  await choose(page, dialog.getByRole('combobox', { name: '测试通道' }), '站内信');
  await dialog.getByText('真实发送', { exact: true }).click();
  await page.getByText('确认发送', { exact: true }).click();
  await expect(dialog).toContainText('目标=当前系统用户');
  await expect(dialog).toContainText('FIXED_RECIPIENTS');
  await expect(dialog).not.toContainText('异步任务 8001');
  await dialog.getByText('关闭', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(dialog).toContainText('目标=当前系统用户');
  await dialog.getByText('关闭', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await main.getByText('发送消息记录', { exact: true }).click();
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(main).toContainText('共 30 条');
  await expect(rows.first()).toContainText('1001');
  await expect(rows.first()).toContainText('已发送');
});

test('邮件模板试发拒绝错误地址，确认后回执只显示脱敏的试发目标', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('消息模板', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'task-notice' }).getByText('预览/试发').click();
  const dialog = page.getByRole('dialog', { name: /模板预览/ });
  await dialog.getByLabel('真实发送到测试通道').check();
  await choose(page, dialog.getByRole('combobox', { name: '测试通道' }), '邮件');
  const recipient = dialog.getByLabel('测试邮箱');
  await recipient.fill('invalid');
  await dialog.getByText('真实发送', { exact: true }).click();
  await expect(recipient).toHaveAttribute('aria-invalid', 'true');
  await recipient.fill('preview@example.invalid');
  await dialog.getByText('真实发送', { exact: true }).click();
  await page.getByText('确认发送', { exact: true }).click();
  await expect(dialog).toContainText('目标=邮箱 p***@example.invalid');
  await expect(dialog.getByRole('listitem').filter({ hasText: '目标=' })).not.toContainText('preview@example.invalid');
  await dialog.getByText('关闭', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await main.getByText('发送消息记录', { exact: true }).click();
  const first = main.locator('tr[data-row-key]:visible').first();
  await expect(first).toContainText('p***@example.invalid');
  await first.getByText('详情').click();
  const detail = page.getByRole('dialog', { name: /投递详情/ });
  await expect(detail).not.toContainText('preview@example.invalid');
  await expect(detail.getByRole('link', { name: /异步任务/ })).toHaveCount(0);
  await detail.getByText('关闭', { exact: true }).click();
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('业务类型').fill('message_delivery');
  await main.getByLabel('业务 ID').fill('10302');
  await main.getByRole('button', { name: '查询' }).click();
  const job = main.locator('tr[data-row-key]');
  await expect(job).toHaveCount(1);
  await job.getByRole('button', { name: '查看' }).click();
  const task = page.getByRole('dialog', { name: '任务详情' });
  await expect(task).toContainText('MQ');
  await expect(task).toContainText('"deliveryId": "10302"');
  await expect(task).toContainText('"status": "SENT"');
  await expect(task).not.toContainText('example.invalid');
});

test('停用后的事件规则允许干跑，禁止试发，返回投递记录时总数不变', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('事件规则', { exact: true }).click();
  const row = main.locator('tr[data-row-key]:visible').first();
  await row.getByText('停用', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确定停用').click();
  await expect(row).toContainText('已停用');
  await row.getByText('链路调试').click();
  const dialog = page.getByRole('dialog', { name: /链路调试/ });
  await dialog.getByText('干跑校验').click();
  await expect(dialog).toContainText('RULE_DISABLED');
  await dialog.getByLabel('真实发送到测试通道').check();
  await choose(page, dialog.getByRole('combobox', { name: '测试通道' }), '站内信');
  await dialog.getByText('真实发送', { exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认规则链路真实发送？' });
  await confirm.getByText('确认发送', { exact: true }).click();
  await expect(confirm.getByRole('alert')).toBeVisible();
  await confirm.getByText('取消', { exact: true }).click();
  await dialog.getByText('关闭', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await main.getByText('发送消息记录', { exact: true }).click();
  await expect(main).toContainText('共 29 条');
  await expect(await messagingTarget(page)).toContainText('保留任务目标：0');
});

test('已启用规则保存 HTTP 草稿后仍能试发，取消再确认发布只切换所选修订', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('事件规则', { exact: true }).click();
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'task-completion' });
  await row.getByText('编辑', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: '编辑事件规则' });
  await editor.getByLabel('规则名称').fill('任务结果 HTTP 通知');
  await bindCallback(page);
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(row).toContainText('任务结果 HTTP 通知');
  await expect(row).toContainText('已启用');
  await expect(row).toContainText('有未发布草稿');
  await row.getByText('链路调试').click();
  const debug = page.getByRole('dialog', { name: /链路调试/ });
  await debug.getByText('干跑校验').click();
  await expect(debug.getByRole('region', { name: 'HTTP 回调预览' })).toBeVisible();
  await debug.getByLabel('真实发送到测试通道').check();
  await choose(page, debug.getByRole('combobox', { name: '测试通道' }), 'HTTP 回调');
  await choose(page, debug.getByRole('combobox', { name: 'HTTP 回调目标' }), '任务状态回调');
  await debug.getByText('真实发送', { exact: true }).click();
  const testConfirm = page.getByRole('dialog', { name: '确认规则链路真实发送？' });
  await expect(debug.getByRole('button', { name: '关闭', exact: true }).last()).toBeDisabled();
  await testConfirm.getByText('确认发送').click();
  await expect(debug).toContainText('目标=HTTP 回调 任务状态回调');
  await expect(debug).toContainText('异步任务 8001');
  await debug.getByText('关闭', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await row.getByText('版本与发布').click();
  const versions = page.getByRole('dialog', { name: /版本 · 801/ });
  const v1 = versions.getByRole('button', { name: '查看版本 1' });
  const v2 = versions.getByRole('button', { name: '查看版本 2' });
  await expect(v1).toContainText('当前生效');
  await expect(v2).not.toContainText('当前生效');
  await versions.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
  await versions.getByRole('checkbox', { name: '选择版本 2 参与比较' }).check();
  await versions.getByText('比较所选版本').click();
  await expect(versions).toContainText('版本 1 → 版本 2');
  const diff = versions.getByRole('region', { name: '版本差异' });
  await expect(diff).toContainText('任务结果 HTTP 通知');
  await expect(diff).toContainText('任务完成提醒');
  await expect(diff).not.toContainText('draftRevisionId');
  await versions.getByRole('tab', { name: '版本内容' }).click();
  const publish = versions.getByRole('button', { name: '发布', exact: true });
  await publish.click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  const confirmAction = confirm.getByRole('button', { name: '确认发布' });
  await expect(confirmAction).toBeDisabled();
  await confirm.getByText('取消', { exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(publish).toBeFocused();
  await expect(v1).toContainText('当前生效');
  await publish.click();
  await confirm.getByLabel('操作原因').fill('切换回调通知');
  await confirmAction.click();
  await expect(row).not.toContainText('有未发布草稿');
  await expect(v2).toContainText('当前生效');
  await expect(v1).not.toContainText('当前生效');
  await v1.click();
  await expect(versions).toContainText('仅草稿可发布');
  await page.keyboard.press('Escape');
  await expect(versions).toBeHidden();
  await expect(row).toContainText('已启用');
});

test('应用规则停用后多次保存和发布，只有重新启用才生效，租户同名规则保持独立', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByText('事件规则', { exact: true }).click();
  const scope = main.getByRole('combobox', { name: '消息元数据作用域' });
  await choose(page, scope, '当前应用');
  const row = main.locator('tr[data-row-key="811"]:visible');
  await row.getByText('停用', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确定停用').click();
  await expect(row).toContainText('已停用');
  for (const title of ['暂存的任务提醒', '任务与回执提醒']) {
    await row.getByText('编辑', { exact: true }).click();
    const editor = page.getByRole('dialog', { name: '编辑事件规则' });
    await editor.getByLabel('规则名称').fill(title);
    await editor.getByText('保存草稿', { exact: true }).click();
    await expect(editor).toBeHidden();
    await expect(row).toContainText(title);
    await expect(row).toContainText('已停用');
    await expect(row).toContainText('有未发布草稿');
  }
  const versions = page.getByRole('dialog', { name: /版本 · 811/ });
  const oldDraft = versions.getByRole('button', { name: '查看版本 2' });
  const latest = versions.getByRole('button', { name: '查看版本 3' });
  await row.getByText('版本与发布').click();
  await expect(latest).toBeVisible();
  await expect(versions.getByText('当前生效', { exact: true })).toHaveCount(0);
  await oldDraft.click();
  await expect(versions).toContainText('仅草稿可发布');
  await latest.click();
  await versions.getByRole('button', { name: '发布', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  await confirm.getByLabel('操作原因').fill('发布后先保留停用');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(row).not.toContainText('有未发布草稿');
  await expect(row).toContainText('已停用');
  await expect(confirm).toBeHidden();
  await expect(latest).toBeFocused();
  await expect(versions).toContainText('仅草稿可发布');
  await expect(versions.getByText('当前生效', { exact: true })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(versions).toBeHidden();
  await row.getByText('启用', { exact: true }).click();
  await expect(row).toContainText('已启用');
  await row.getByText('版本与发布').click();
  await expect(latest).toContainText('当前生效');
  await expect(oldDraft).not.toContainText('当前生效');
  await page.keyboard.press('Escape');
  await expect(versions).toBeHidden();
  await choose(page, scope, '当前租户');
  const tenant = main.locator('tr[data-row-key="801"]:visible');
  await expect(tenant).toContainText('任务完成提醒');
  await expect(tenant).toContainText('已启用');
  await tenant.getByText('版本与发布').click();
  const history = page.getByRole('dialog', { name: /版本 · 801/ });
  await expect(history.getByRole('button', { name: '查看版本 1' })).toContainText('当前生效');
  await expect(history.getByRole('button', { name: '查看版本 2' })).toHaveCount(0);
});

test('协作组织从运行中心筛选回调记录、查看发送事实并返回原列表', async ({ entryPage: page }) => {
  await login(page, '协作组织');
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '运行中心' }).click();
  await openMenu(page, '/platform/messages/records');
  const main = page.locator('main');
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(20);
  await expect(main.getByRole('tab', { name: '消息模板' })).toHaveCount(0);
  // The demo administrator retains the send action on the runtime page, without configuration tabs.
  await main.getByRole('button', { name: '手动发送' }).click();
  const manual = page.getByRole('dialog', { name: '手动发送' });
  await manual.getByText('取消', { exact: true }).click();
  await expect(manual).toBeHidden();
  await expect(main).toContainText('共 29 条');
  await choose(page, main.getByRole('combobox', { name: '状态' }), '结果未知');
  await main.getByText('查询', { exact: true }).click();
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(1);
  const details = rows.getByRole('button', { name: '详情' });
  await details.click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('region', { name: 'HTTP 回调预览' })).toContainText('{"status":"completed"}');
  await dialog.getByText('发送事实与尝试（1）').click();
  await expect(dialog).toContainText('notification:5102');
  await expect(dialog).toContainText('UNKNOWN');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(details).toBeFocused();
  await expect(rows).toHaveCount(1);
});

async function messagingTarget(page: Page) {
  await openMenu(page, '/platform/messaging');
  const main = page.locator('main');
  await main.getByText('发送目标', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').getByText('详情').click();
  return page.getByRole('dialog', { name: '应用任务投递详情', exact: true });
}

test('默认目标停用时阻止自动发送，明确取消默认后才允许用后台线程', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const drawer = await messagingTarget(page);
  await drawer.getByRole('button', { name: '停用', exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确认', { exact: true }).click();
  await expect(drawer).toContainText('期望状态停用');
  await drawer.getByText('返回列表').click();
  await openMenu(page, '/platform/messages');
  await main.getByText('手动发送').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('应用默认 MQ 目标不可用');
  await expect(dialog).not.toContainText('将使用后台线程');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  const disabled = await messagingTarget(page);
  await disabled.getByText('取消默认', { exact: true }).click();
  await page.getByText('确认取消默认', { exact: true }).click();
  await expect(disabled).toContainText('默认目标否');
  await disabled.getByText('返回列表').click();
  await openMenu(page, '/platform/messages');
  await main.getByText('手动发送').click();
  await expect(dialog).toContainText('将使用后台线程');
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-http');
  await bindCallback(page);
  await dialog.getByText('发送通知').click();
  await expect(dialog).toBeHidden();
  await main.locator('tr[data-row-key]:visible').first().getByText('详情').click();
  await dialog.getByText('异步任务 8001').click();
  await expect(dialog.getByText('THREAD', { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(await messagingTarget(page)).toContainText('保留任务目标：0');
});

test('HTTP 端点停用后再启用，原发送事实保持不变，旧证明不能恢复到新修订', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/http-endpoint-profiles');
  const endpoint = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'billing-api' });
  for (const name of ['停用', '启用']) {
    await endpoint.getByRole('button', { name, exact: true }).click();
    await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '确认', exact: true }).click();
    await expect(page.locator('.ant-popconfirm:visible')).toHaveCount(0);
  }
  const { rows, dialog, decision, submit } = await callback(page);
  await choose(page, decision, resume);
  await submit('demo-proof-5102');
  await expect(dialog.getByRole('alert').filter({ hasText: '回调账号或 HTTP 端点已变更' })).toBeVisible();
  await expect(rows).toContainText('结果未知');
  await expect(dialog).toContainText('异步任务 1001');
  await dialog.getByText('发送事实与尝试（1）').click();
  await expect(dialog).toContainText('https://billing.example.com:443/jobs');
  await expect(dialog).toContainText('notification:5102');
  await expect(dialog).not.toContainText('核对记录（1）');
});

test('消息连接停用后通知不能选择失效目标，恢复并取消默认后仍能明确指定 MQ 发送', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const dialog = page.getByRole('dialog');
  async function changeConnection(action: string) {
    await openMenu(page, '/platform/messaging');
    await main.locator('tr[data-row-key]:visible').filter({ hasText: '应用事件集群' }).getByText('详情').click();
    await dialog.getByRole('button', { name: action, exact: true }).click();
    await page
      .locator('.ant-popover:visible')
      .getByText(action === '激活' ? '激活' : '确认', { exact: true })
      .click();
    await expect(dialog).toContainText('期望状态' + (action === '激活' ? '启用' : '停用'));
    await dialog.getByText('返回列表').click();
    await expect(dialog).toBeHidden();
  }
  await changeConnection('停用');
  await openMenu(page, '/platform/messages');
  await main.getByText('手动发送').click();
  await expect(dialog).toContainText('应用默认 MQ 目标不可用');
  await expect(dialog).toContainText('0 个目标');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await changeConnection('激活');
  await main.getByText('发送目标', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').getByText('详情').click();
  await dialog.getByText('取消默认', { exact: true }).click();
  await page.getByText('确认取消默认', { exact: true }).click();
  await expect(page.getByRole('dialog', { name: /取消默认/ })).toBeHidden();
  await expect(dialog).toContainText('默认目标否');
  await dialog.getByText('返回列表').click();
  await openMenu(page, '/platform/messages');
  await main.getByText('手动发送').click();
  await expect(dialog).toContainText('将使用后台线程');
  const mq = dialog.getByRole('combobox', { name: 'MQ 发送目标' });
  const target = '应用任务投递 (job-target) · KAFKA · jobs';
  await choose(page, mq, target);
  await expect(dialog).toContainText('指定 MQ：KAFKA · jobs');
  await dialog.getByRole('button', { name: '自动选择（应用默认 MQ / 后台线程）' }).click();
  await expect(dialog).toContainText('将使用后台线程');
  await choose(page, mq, target);
  await dialog.getByLabel('业务类型 bizType').fill('task');
  await dialog.getByLabel('业务 ID bizId').fill('task-http');
  await bindCallback(page);
  await dialog.getByText('发送通知').click();
  await expect(dialog).toBeHidden();
  await main.locator('tr[data-row-key]:visible').first().getByText('详情').click();
  await dialog.getByText('异步任务 8001').click();
  await expect(dialog.getByText('MQ', { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(await messagingTarget(page)).toContainText('保留任务目标：1');
});

test('同应用两个租户任务完成后保留各自的 MQ 目标，取消默认与停用后仍阻止归档', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const dialog = page.getByRole('dialog');
  for (const tenant of ['演示租户', '研发租户']) {
    if (tenant === '研发租户') await switchTenant(page, tenant);
    await openMenu(page, '/platform/messages');
    await main.getByText('手动发送').click();
    await expect(dialog).toContainText('应用默认 MQ');
    await dialog.getByLabel('业务类型 bizType').fill('task');
    await dialog.getByLabel('业务 ID bizId').fill('task-http');
    await bindCallback(page);
    const now = Date.now();
    await page.clock.setFixedTime(now);
    await dialog.getByText('发送通知').click();
    await expect(dialog).toBeHidden();
    await page.clock.setFixedTime(now + 5000);
    await main.locator('tr[data-row-key]:visible').first().getByText('详情').click();
    await expect(dialog).toContainText('异步任务 8001');
    await expect(dialog).toContainText('已发送');
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    const target = await messagingTarget(page);
    await expect(target).toContainText(tenant === '演示租户' ? '保留任务目标：1' : '保留任务目标：2');
    await target.getByText('返回列表').click();
    await expect(dialog).toBeHidden();
  }
  await switchTenant(page, '演示租户');
  const { open, close, tab, drawer, operate } = await workspace(page);
  await tab('消费订阅');
  await open('应用任务订阅');
  await operate('停用');
  await expect(drawer).toContainText('期望状态停用');
  await close();
  await tab('发送目标');
  await open('应用任务投递');
  await drawer.getByText('取消默认', { exact: true }).click();
  await page.getByText('确认取消默认', { exact: true }).click();
  await expect(drawer).toContainText('默认目标否');
  const verifyArchiveGuard = async () => {
    await operate('停用');
    await expect(drawer).toContainText('期望状态停用');
    await expect(drawer).toContainText('待投递 Outbox：0；保留任务目标：2；活动订阅：0');
    await operate('归档');
    await expect(drawer).toContainText('配置操作失败');
    await drawer.getByRole('button', { name: '刷新详情', exact: true }).first().click();
    await expect(drawer).not.toContainText('配置操作失败');
    await expect(drawer).toContainText('期望状态停用');
    await expect(drawer).toContainText('保留任务目标：2');
    await close();
  };
  await verifyArchiveGuard();
  await tab('消息集群');
  await open('应用事件集群');
  await verifyArchiveGuard();
});
