import { expect, type Page } from '@playwright/test';
import { choose, test, openMenu } from './console';

async function channels(page: Page) {
  await openMenu(page, '/platform/im/channels');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const pick = (name: string, value: string) => choose(page, main.getByRole('combobox', { name, exact: true }), value);
  return { main, button, pick };
}

test('原生渠道停启、按路由创建、签名凭据替换', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('停用渠道').first().click();
  await button('启用渠道').click();
  await button('新增渠道').click();
  await pick('Agent 路由', '待办助手 · main · 发布 1');
  await button('创建渠道').click();
  await expect(main.getByText(/原生会话 ·/)).toHaveCount(2);
  await button('更换签名凭据').click();
  await pick('入站验签凭据', '消息出站 · SIGNING_KEY');
  await pick('出站签名凭据', '演示 SIGNING_KEY · SIGNING_KEY');
  await button('保存签名凭据').click();
  await expect(button('更换签名凭据')).toBeVisible();
  await expect(main.locator('dt:has-text("入站验签凭据") + dd')).toHaveText('513');
  await openMenu(page, '/platform/credentials');
  await main.getByText('消息出站', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: '消息出站' });
  await detail.getByRole('tab', { name: '资源绑定' }).click();
  const entries = detail.locator('tr[data-row-key]:visible').filter({ hasText: 'IM_SIGNED_HTTP_CHANNEL · 42' });
  await expect(entries).toHaveCount(2);
  await expect(entries.filter({ hasText: 'IM_INGRESS' })).toContainText('已绑定');
  await expect(entries.filter({ hasText: 'IM_OUTBOUND' })).toContainText('已解绑');
});

test('平台接入、更换一个凭据、保存群组、停用并恢复', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('接入 IM 平台').click();
  await pick('IM 平台', 'Telegram');
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  const account = main.getByLabel('Bot ID', { exact: true });
  await account.click();
  await account.fill('67211');
  await expect(account).toHaveValue('67211');
  await pick('机器人令牌', '演示 API_KEY · API_KEY');
  await expect(button('接入渠道')).toBeDisabled();
  await pick('Webhook 校验令牌', '消息回调 · API_KEY');
  await expect(account).toHaveValue('67211');
  await button('接入渠道').click();
  await expect(main.getByLabel('回调地址')).toHaveValue(/im\/provider-callbacks\//);
  await button('编辑平台配置').click();
  await pick('机器人令牌', '备用连接 · API_KEY');
  await main.getByLabel('允许的群组 ID').fill('review-team');
  await button('保存平台配置').click();
  await expect(main).toContainText('review-team');
  await button('编辑平台配置').click();
  await expect(main).toContainText('备用连接');
  await expect(main).toContainText('消息回调');
  await button('关闭配置编辑').click();
  const card = main.locator('.ant-card').filter({ hasText: 'Telegram · 67211' }).last();
  await card.getByText('停用渠道').click();
  await card.getByText('启用渠道').click();
  await expect(card).toContainText('等待回调');
});

test('扫码接入可取消、关闭重开等待扫码状态、确认 PIN 后新增渠道', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  async function begin() {
    await button('接入 IM 平台').click();
    await pick('IM 平台', '微信');
    await pick('接入方式', '扫码登录');
  }
  await begin();
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  await button('生成登录二维码').click();
  const qr = main.getByRole('img', { name: '平台登录二维码' });
  await expect(qr).toBeVisible();
  await button('取消扫码接入').click();
  await expect(qr).toBeHidden();
  await button('生成登录二维码').click();
  await button('关闭平台接入').click();
  await begin();
  await expect(qr).toBeVisible();
  await button('刷新扫码状态').click();
  await expect(button('确认 PIN')).toBeDisabled();
  await main.getByLabel('平台 PIN').fill('123456');
  await button('确认 PIN').click();
  await expect(main).toContainText('微信 · demo-');
  await expect(main.getByLabel('平台 PIN')).toHaveCount(0);
});

test('管理员提议、本人的待确认绑定、激活、撤销与自助验证', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('管理渠道身份').click();
  await button('加载更多目标用户').click();
  const target = main.getByRole('combobox', { name: '目标用户', exact: true });
  await choose(page, target, '员工 28 · 1028', '员工 28');
  await expect(main.getByTitle('员工 28 · 1028')).toBeVisible();
  await expect(button('提议绑定')).toBeDisabled();
  await choose(page, target, '常飞 · 1001', '常飞');
  await expect(main.getByTitle('常飞 · 1001')).toBeVisible();
  await main.getByLabel('提议的外部身份').fill('demo-qa');
  await button('提议绑定').click();
  await expect(main).toContainText('demo-qa');
  await button('关闭渠道身份').click();
  await main.locator('.agent-workspace-subnav').getByText('外部身份').click();
  const entry = main.locator('article').filter({ hasText: 'demo-qa' });
  await entry.getByText('激活我的绑定').click();
  await expect(entry).toContainText('已激活');
  await entry.getByText('撤销我的绑定').click();
  await expect(entry).toContainText('已撤销');
  await button('自助绑定外部身份').click();
  await pick('签名渠道', '签名 HTTP · https://im.example.invalid/events · 42');
  const subject = main.getByRole('textbox', { name: '外部身份', exact: true });
  await subject.click();
  await subject.fill('demo-self');
  await expect(subject).toHaveValue('demo-self');
  await expect(button('验证并绑定')).toBeDisabled();
  await main.getByLabel('绑定证明').fill('local-only');
  await expect(button('验证并绑定')).toBeEnabled();
  await button('验证并绑定').click();
  await expect(main.locator('article').filter({ hasText: 'demo-self' })).toContainText('已激活');
});

test('新增员工后按用户编号翻页，第二页可提议绑定且仅本人能激活', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/rbac');
  const list = page.locator('main');
  await list.locator('.ant-tree').getByText('产品部', { exact: true }).click();
  await list.getByText('新建员工', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '新建员工' });
  await form.locator('#createEmployee_username').fill('im_new_user');
  await form.locator('#createEmployee_password').fill('Preview-1234');
  await form.locator('#createEmployee_displayName').fill('渠道新同事');
  await form.getByText('确定', { exact: true }).click();
  const employee = list.locator('tr[data-row-key]').filter({ hasText: '渠道新同事' });
  await expect(employee).toBeVisible();
  const userId = await employee.getAttribute('data-row-key');
  expect(userId).toMatch(/^\d+$/);

  const { main, button } = await channels(page);
  await button('管理渠道身份').click();
  const target = main.getByRole('combobox', { name: '目标用户', exact: true });
  await choose(page, target, '员工 20 · 1020', '员工 20');
  await button('加载更多目标用户').click();
  await choose(page, target, '渠道新同事 · ' + userId, '渠道新同事');
  await button('加载更多目标用户').click();
  await expect(button('加载更多目标用户')).toBeHidden();
  await main.getByLabel('提议的外部身份').fill('demo-other');
  await button('提议绑定').click();
  await expect(main).toContainText('等待目标本人激活');
  await button('刷新渠道绑定').click();
  const entry = main.locator('.im-queue-row').filter({ hasText: 'demo-other' });
  await expect(entry).toContainText('渠道新同事');
  await button('关闭渠道身份').click();
  await main.locator('.agent-workspace-subnav').getByText('外部身份').click();
  await expect(main).toContainText('demo-member');
  await expect(main).not.toContainText('demo-other');
});

test('已绑定 IM 的凭据拒绝过短材料，修正后只增加一个版本且保留出站绑定', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'im-outbound' });
  await row.getByText('替换材料').click();
  const form = page.getByRole('dialog', { name: '整体替换材料' });
  await choose(page, form.getByRole('combobox', { name: '签名算法' }), 'NATIVE_HMAC_SHA256');
  const material = form.getByLabel('签名密钥', { exact: true });
  await material.fill(Buffer.alloc(16).toString('base64'));
  await form.getByText('保存', { exact: true }).click();
  await expect(form).toContainText('保存失败，输入已保留');
  const corrected = Buffer.alloc(32).toString('base64');
  await material.fill(corrected);
  await form.getByText('保存', { exact: true }).click();
  await expect(form).toBeHidden();
  await row.getByText('消息出站', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: '消息出站' });
  await expect(detail).toContainText('共 2 条');
  await expect(detail).not.toContainText(corrected);
  await detail.getByRole('tab', { name: '资源绑定' }).click();
  await expect(detail.locator('tr[data-row-key]:visible').filter({ hasText: 'IM_OUTBOUND' })).toContainText('已绑定');
});

test('新签名渠道校验地址后保留表单，修正后生成两条绑定，关闭创建不新增渠道', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('新增渠道').click();
  await pick('渠道类型', '签名 HTTP');
  await pick('Agent 路由', '待办助手 · main · 发布 1');
  await main.getByLabel('投递地址').fill('http://hooks.example.invalid/events');
  await pick('入站验签凭据', '消息出站 · SIGNING_KEY');
  await expect(button('创建渠道')).toBeDisabled();
  await pick('出站签名凭据', '消息出站 · SIGNING_KEY');
  await main.getByRole('checkbox', { name: '接收方支持幂等去重' }).click();
  await button('创建渠道').click();
  await expect(main.locator('.ant-alert-error').first()).toBeVisible();
  await expect(main.getByLabel('投递地址')).toBeEnabled();
  await main.getByLabel('投递地址').fill('https://hooks.example.invalid/events');
  await button('创建渠道').click();
  await expect(button('创建渠道')).toBeHidden();
  await expect(button('更换签名凭据')).toHaveCount(2);
  await button('新增渠道').click();
  await button('关闭渠道创建').click();
  await expect(button('更换签名凭据')).toHaveCount(2);
  await openMenu(page, '/platform/credentials');
  await main.getByText('消息出站', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: '消息出站' });
  await detail.getByRole('tab', { name: '资源绑定' }).click();
  const rows = detail.locator('tr[data-row-key]:visible').filter({ hasText: 'hooks.example.invalid' });
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: 'IM_INGRESS' })).toContainText('已绑定');
  await expect(rows.filter({ hasText: 'IM_OUTBOUND' })).toContainText('已绑定');
});

test('停用出站凭据后不能重新启用签名渠道，恢复凭据后可重试', async ({ consolePage: page }) => {
  const { button, main } = await channels(page);
  const signed = main.locator('.ant-card').filter({ hasText: '签名 HTTP · 42' }).last();
  await signed.getByRole('button', { name: '停用渠道' }).click();
  await expect(signed).toContainText('已停用');
  const change = async (action: string) => {
    await openMenu(page, '/platform/credentials');
    await button(action + ' 消息出站').click();
    await page.getByRole('button', { name: action + '凭据', exact: true }).click();
    await expect(button((action === '停用' ? '启用' : '停用') + ' 消息出站')).toBeVisible();
    await openMenu(page, '/platform/im/channels');
    await signed.getByRole('button', { name: '启用渠道' }).click();
  };
  await change('停用');
  await expect(main.locator('.ant-alert-error').first()).toBeVisible();
  await expect(signed).toContainText('已停用');
  await change('启用');
  await expect(signed).toContainText('已启用');
});
