import { expect, type Locator, type Page } from '@playwright/test';
import { expectObjectTitle, choose, login, openMenu, platform, test } from './console';

async function accounts(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '通道账号' }).click();
  const rows = main.locator('tr[data-row-key]:visible');
  const editor = page.getByRole('dialog', { name: /新增通道账号|编辑通道账号/ });
  const row = (name: string) => rows.filter({ hasText: name });
  async function create(channel: string) {
    await main.getByText('新增通道账号', { exact: true }).click();
    if (channel !== '钉钉群') await choose(page, editor.getByRole('combobox', { name: /通道$/ }), channel);
  }
  async function save() {
    await editor.getByText('保存', { exact: true }).click();
  }
  async function disable(target: Locator) {
    await target.getByText('停用', { exact: true }).click();
    const confirm = page.locator('.ant-popconfirm:visible');
    await confirm.getByText('确定停用', { exact: true }).click();
    await expect(confirm).toBeHidden();
  }
  return { main, rows, row, editor, create, save, disable };
}

test('邮件通道拒绝同供应商编码，修正后按优先级排序，可按发送方筛选并在编辑后保留停用状态', async ({
  consolePage: page
}) => {
  const { main, rows, row, editor, save, create, disable } = await accounts(page);
  await create('邮件');
  await expectObjectTitle(editor, '扩展配置 JSON', '新增配置项');
  await save();
  await expect(editor.getByLabel('供应商编码')).toHaveAttribute('aria-invalid', 'true');
  await editor.getByLabel('供应商编码').fill('SMTP');
  await editor.getByLabel('账号名称').fill('备用邮件账号');
  await editor.getByLabel('发送方名称').fill('数据协作组');
  await editor.getByLabel('发送方地址').fill('team@example.invalid');
  await save();
  await expect(editor.getByText('当前通道的供应商编码已存在，请更换编码。')).toBeVisible();
  await expect(editor.getByLabel('供应商编码')).toBeFocused();
  await expect(editor.getByLabel('发送方名称')).toHaveValue('数据协作组');
  await editor.getByLabel('供应商编码').fill('SMTP-backup');
  await save();
  await expect(editor).toBeHidden();
  const backup = row('备用邮件账号');
  await expect(rows.last()).toContainText('备用邮件账号');
  await expect(backup).toContainText('未配置');
  await disable(backup);
  await expect(backup).toContainText('已停用');
  await backup.getByText('编辑', { exact: true }).click();
  await expect(editor.getByRole('combobox', { name: /通道$/ })).toBeDisabled();
  await editor.getByRole('spinbutton', { name: '优先级' }).fill('15');
  await save();
  await expect(editor).toBeHidden();
  await expect(rows.first()).toContainText('备用邮件账号');
  await expect(rows.first()).toContainText('已停用');
  await main.getByRole('textbox', { name: '编码 / 名称 / 发送方 / 配置' }).fill('数据协作组');
  await choose(page, main.getByRole('combobox', { name: '通道', exact: true }), '邮件');
  await choose(page, main.getByRole('combobox', { name: '状态' }), '已停用');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await backup.getByText('启用', { exact: true }).click();
  await expect(rows).toHaveCount(0);
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(4);
  await expect(backup).toContainText('已启用');
});

test('研发租户从第二页编辑通道账号，取消丢弃输入，调整优先级后可在第一页回查', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { main, rows, row, editor, save } = await accounts(page);
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(3);
  const restore = row('备份恢复邮箱');
  const edit = restore.getByRole('button', { name: '编辑', exact: true });
  await edit.click();
  await editor.getByLabel('账号名称').fill('取消编辑的账号名称');
  await editor.getByText('取消', { exact: true }).click();
  const discard = page.getByRole('dialog').filter({ hasText: '继续编辑' });
  await discard.getByRole('button', { name: /放弃|舍弃/ }).click();
  await expect(editor).toBeHidden();
  await expect(edit).toBeFocused();
  await edit.click();
  await expect(editor.getByLabel('账号名称')).toHaveValue('备份恢复邮箱');
  await editor.getByRole('spinbutton', { name: '优先级' }).fill('10');
  await save();
  await expect(editor).toBeHidden();
  await expect(restore).toHaveCount(0);
  await main.locator('.ant-pagination-prev:visible').click();
  await expect(rows.first()).toContainText('备份恢复邮箱');
});

test('HTTP 回调支持同供应商多个目标，拒绝带查询参数的路径，停用端点期间无法重新启用账号', async ({
  consolePage: page
}) => {
  const { editor, create, save, row, disable } = await accounts(page);
  await create('HTTP 回调');
  await editor.getByLabel('供应商编码').fill('http-callback');
  await editor.getByLabel('账号名称').fill('目录同步回调');
  await editor.getByLabel('回调路径').fill('/sync?mode=test');
  await save();
  await expect(editor).toContainText('使用 Profile 下的固定路径');
  await expect(editor).toContainText('请选择 HTTP Profile');
  const profile = editor.getByRole('combobox', { name: /HTTP Profile/ });
  await profile.press('ArrowDown');
  const options = page.locator('.ant-select-dropdown:visible').filter({ hasText: 'Billing API' });
  await expect(options).toBeVisible();
  await expect(options).not.toContainText('Notification API');
  await options.getByText('Billing API', { exact: true }).click();
  await editor.getByLabel('回调路径').fill('/sync');
  await save();
  await expect(editor).toBeHidden();
  const added = row('目录同步回调');
  await expect(added).toContainText('已启用');
  await disable(added);
  await expect(added).toContainText('已停用');
  async function profileStatus(name: string) {
    await openMenu(page, '/platform/http-endpoint-profiles');
    const profile = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'billing-api' });
    await profile.getByRole('button', { name, exact: true }).click();
    await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '确认', exact: true }).click();
    await expect(page.locator('.ant-popconfirm:visible')).toHaveCount(0);
    await accounts(page);
    await added.getByText('启用', { exact: true }).click();
  }
  await profileStatus('停用');
  await expect(page.getByText('通道账号启用失败', { exact: true })).toBeVisible();
  await expect(added).toContainText('已停用');
  await profileStatus('启用');
  await expect(added).toContainText('已启用');
  await added.getByText('编辑', { exact: true }).click();
  await expect(editor.getByLabel('回调路径')).toHaveValue('/sync');
  await expect(editor).toContainText('Billing API');
});

test('钉钉账号可更换令牌，停用凭据后禁止恢复，两个凭据抽屉分别保留旧绑定和当前绑定', async ({ consolePage: page }) => {
  const { editor, create, save, row, disable, main } = await accounts(page);
  await create('钉钉群');
  await editor.getByLabel('供应商编码').fill('alerts');
  await editor.getByLabel('账号名称').fill('任务异常告警');
  await editor.getByLabel('机器人名称').fill('异常助手');
  await editor.getByLabel('@所有人').check();
  await editor.getByLabel('机器人公开地址').fill('https://demo.example.invalid/robot');
  await save();
  await expect(editor).toContainText('请填写钉钉机器人公开 HTTPS 地址');
  await expect(editor).toContainText('请选择租户 API Key 凭据');
  await editor.getByLabel('机器人公开地址').fill('https://oapi.dingtalk.com/robot/send');
  const selectToken = (name: string) =>
    choose(page, editor.getByRole('combobox', { name: '访问令牌凭据' }), name + ' · API_KEY');
  await selectToken('消息回调');
  await choose(page, editor.getByRole('combobox', { name: '签名凭据', exact: true }), '消息出站 · SIGNING_KEY');
  await save();
  await expect(editor).toBeHidden();
  const robot = row('任务异常告警');
  await expect(robot).toContainText('异常助手');
  await expect(robot).toContainText('已配置');
  await disable(robot);
  await openMenu(page, '/platform/credentials');
  const credential = main.locator('tr[data-row-key]:visible').filter({ hasText: '消息回调' });
  await credential.getByText('停用', { exact: true }).click();
  await page.getByText('停用凭据', { exact: true }).click();
  await expect(credential).toContainText('已停用');
  await accounts(page);
  await expect(robot).toContainText('未配置');
  await robot.getByText('启用', { exact: true }).click();
  await expect(page.getByText('通道账号启用失败', { exact: true })).toBeVisible();
  await expect(robot).toContainText('已停用');
  await robot.getByText('编辑', { exact: true }).click();
  await expect(editor).toContainText('当前凭据不可用');
  await editor.getByLabel('更改机器人目标或凭据').check();
  await selectToken('备用连接');
  await save();
  await expect(editor).toBeHidden();
  await expect(robot).toContainText('已配置');
  await robot.getByText('启用', { exact: true }).click();
  await expect(robot).toContainText('已启用');
  await openMenu(page, '/platform/credentials');
  for (const [name, status] of [
    ['消息回调', '已解绑'],
    ['备用连接', '已绑定']
  ]) {
    await main.getByText(name, { exact: true }).click();
    const drawer = page.getByRole('dialog', { name });
    await drawer.getByRole('tab', { name: '资源绑定' }).click();
    const match = drawer.locator('tr[data-row-key]:visible').filter({ hasText: 'NOTIFICATION_DINGTALK_ROBOT' });
    await expect(match).toContainText('DINGTALK_ROBOT_ACCESS_TOKEN');
    await expect(match).toContainText(status);
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
  }
});

test('通道账号优先级越界和小数保留输入，纠正后排序和回显一致', async ({ consolePage: page }) => {
  const { rows, row, editor, save, create } = await accounts(page);
  await create('邮件');
  await editor.getByLabel('供应商编码').fill('qa-priority');
  await editor.getByLabel('账号名称').fill('备用通道优先级');
  const input = editor.getByRole('spinbutton', { name: '优先级' });
  for (const value of ['-1', '10000', '3.5']) {
    await input.fill(value);
    await save();
    await expect(input).toBeFocused({ timeout: 2300 });
    await expect(input).toHaveValue(value);
    await expect(editor.getByText('请输入 0 至 9999 的整数')).toBeInViewport();
    await expect(row('备用通道优先级')).toHaveCount(0);
  }
  await input.fill('9999');
  await save();
  await expect(editor).toBeHidden();
  await expect(rows.first()).toContainText('备用通道优先级');
  await row('备用通道优先级').getByText('编辑', { exact: true }).click();
  await expect(input).toHaveValue('9999');
  await input.fill('');
  await save();
  await expect(editor).toBeHidden();
  await row('备用通道优先级').getByText('编辑', { exact: true }).click();
  await expect(input).toHaveValue('0');
});
