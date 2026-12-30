import { expect, type Page } from '@playwright/test';
import { holdRead, holdRequest, interrupt } from './mockTransport';
import { choose, login, mockClipboard, platform, test, openMenu } from './console';

async function channels(page: Page) {
  await openMenu(page, '/platform/im/channels');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const pick = (name: string, value: string) =>
    choose(page, main.getByRole('combobox', { name, exact: true }), value, name === 'IM 平台' ? value : undefined);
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
  const username = main.getByLabel('机器人用户名', { exact: true });
  await username.fill('  qa_team_bot  ');
  await expect(account).toHaveValue('67211');
  await pick('机器人令牌', '演示 API_KEY · API_KEY');
  await expect(button('接入渠道')).toBeDisabled();
  await pick('Webhook 校验令牌', '消息回调 · API_KEY');
  await expect(account).toHaveValue('67211');
  await button('接入渠道').click();
  const address = main.getByLabel('回调地址', { exact: true });
  await expect(address).toHaveValue(/im\/provider-callbacks\//);
  await expect(address).not.toBeEditable();
  await mockClipboard(page, true);
  await button('复制回调地址').click();
  await expect(main).toContainText('无法自动复制，请选择内容后手动复制');
  await address.focus();
  const value = await address.inputValue();
  expect(
    await address.evaluate((input: HTMLInputElement) =>
      input.value.slice(input.selectionStart ?? 0, input.selectionEnd ?? 0)
    )
  ).toBe(value);
  await button('复制回调地址').click();
  await expect(main).toContainText('回调地址已复制');
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(value);
  await button('编辑平台配置').click();
  await expect(username).toHaveValue('qa_team_bot');
  await username.fill('   ');
  await pick('机器人令牌', '备用连接 · API_KEY');
  await main.getByLabel('允许的群组 ID').fill('review-team');
  await button('保存平台配置').click();
  await expect(main).toContainText('review-team');
  await button('编辑平台配置').click();
  await expect(username).toHaveValue('');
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
  await page.setViewportSize({ width: 360, height: 820 });
  async function begin() {
    await button('接入 IM 平台').click();
    await pick('IM 平台', '微信');
    await pick('接入方式', '扫码登录');
  }
  await begin();
  await expect(main.getByRole('combobox', { name: '接入方式' })).toBeFocused({ timeout: 3000 });
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  await button('生成登录二维码').click();
  const qr = main.getByRole('img', { name: '平台登录二维码' });
  await expect(qr).toBeVisible();
  await expect(qr).toBeInViewport();
  await expect(button('刷新扫码状态')).toBeFocused();
  await button('取消扫码接入').click();
  await expect(qr).toBeHidden();
  await expect(button('生成登录二维码')).toBeFocused();
  await button('生成登录二维码').click();
  await button('关闭平台接入').click();
  await begin();
  await expect(qr).toBeVisible();
  await expect(button('刷新扫码状态')).toBeFocused();
  await button('刷新扫码状态').press('Enter');
  await expect(button('确认 PIN')).toBeDisabled();
  await expect(main.getByLabel('平台 PIN')).toBeFocused();
  await expect(main.getByLabel('平台 PIN')).toBeInViewport();
  await main.getByLabel('平台 PIN').fill('123456');
  await button('确认 PIN').click();
  await expect(main).toContainText('微信 · demo-');
  await expect(button('接入 IM 平台')).toBeFocused();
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

test('新增渠道后继续加载和刷新只显示一份，刷新路由和关闭凭据更换不改签名值', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('新增渠道').click();
  await button('刷新发布路由').click();
  await button('加载更多路由').click();
  await expect(button('加载更多路由')).toBeHidden();
  await pick('Agent 路由', '待办助手 · main · 发布 1');
  await button('创建渠道').click();
  const native = main.getByText(/原生会话 ·/);
  await expect(native).toHaveCount(2);
  const more = button('加载更多管理渠道');
  await more.click();
  await expect(native).toHaveCount(2);
  await more.click();
  await expect(more).toBeHidden();
  await expect(native).toHaveCount(2);
  await button('刷新渠道').click();
  await expect(native).toHaveCount(2);
  const ingress = main.locator('dt:has-text("入站验签凭据") + dd');
  const previous = await ingress.innerText();
  await button('更换签名凭据').click();
  await pick('入站验签凭据', '消息出站 · SIGNING_KEY');
  await button('关闭凭据更换').click();
  await expect(button('保存签名凭据')).toBeHidden();
  await expect(ingress).toHaveText(previous);
  await main.getByRole('link', { name: '前往 IM 会话', exact: true }).first().click();
  await expect(page).toHaveURL(/#\/platform\/im$/);
  await expect(button('新建会话')).toBeVisible();
});

test('自助绑定关闭清空证明，新增后加载下一页无重复，管理员撤销后本人可回查', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im/bindings');
  const main = page.locator('main');
  const click = (name: string) => main.getByRole('button', { name, exact: true }).click();
  await click('自助绑定外部身份');
  await expect(main.getByRole('button', { name: '关闭自助绑定' })).toBeFocused();
  await click('加载更多签名渠道');
  await expect(main.getByText('加载更多签名渠道')).toBeHidden();
  await expect(main.getByRole('combobox', { name: '签名渠道' })).toBeFocused();
  await choose(
    page,
    main.getByRole('combobox', { name: '签名渠道' }),
    '签名 HTTP · https://im.example.invalid/events · 42'
  );
  const subject = main.getByRole('textbox', { name: '外部身份', exact: true });
  const proof = main.getByLabel('绑定证明');
  await subject.fill('demo-recheck');
  await proof.fill('demo-tmp');
  await click('关闭自助绑定');
  await expect(proof).toBeHidden();
  await expect(main.getByRole('button', { name: '自助绑定外部身份' })).toBeFocused();
  await click('自助绑定外部身份');
  await expect(proof).toHaveValue('');
  await expect(subject).toHaveValue('demo-recheck');
  await proof.fill('demo-check');
  await click('验证并绑定');
  const entry = main.locator('article').filter({ hasText: 'demo-recheck' });
  await expect(entry).toContainText('已激活');
  await click('加载更多我的绑定');
  await click('加载更多我的绑定');
  await expect(main.getByText('加载更多我的绑定')).toBeHidden();
  await expect(entry).toHaveCount(1);
  await click('刷新我的绑定');
  await expect(entry).toContainText('已激活');
  await openMenu(page, '/platform/im/channels');
  await click('管理渠道身份');
  const row = main.locator('.im-queue-row').filter({ hasText: 'demo-recheck' });
  await row.getByText('撤销此渠道绑定').click();
  await expect(row).toContainText('已撤销');
  await click('刷新渠道绑定');
  await expect(row).toContainText('已撤销');
  await openMenu(page, '/platform/im/bindings');
  await expect(entry).toContainText('已撤销');
  await expect(entry.getByText('撤销我的绑定')).toBeHidden();
});

test('自助绑定的证明只能使用一次，撤销后重填新证明可再次绑定', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im/bindings');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const subject = main.getByRole('textbox', { name: '外部身份', exact: true });
  const proof = main.getByLabel('绑定证明');
  const rows = main.locator('article').filter({ hasText: 'demo-repeat' });
  const attempt = async () => {
    await button('自助绑定外部身份').click();
    await choose(
      page,
      main.getByRole('combobox', { name: '签名渠道' }),
      '签名 HTTP · https://im.example.invalid/events · 42'
    );
    await subject.fill('demo-repeat');
    await proof.fill('demo-proof-once');
    await button('验证并绑定').click();
  };
  await attempt();
  await rows.getByText('撤销我的绑定').click();
  await expect(rows).toContainText('已撤销');
  await attempt();
  await expect(main).toContainText('IM_BINDING_PROOF_REPLAYED');
  await expect(subject).toHaveValue('demo-repeat');
  await expect(rows).toHaveCount(1);
  await proof.fill('demo-proof-replacement');
  await button('验证并绑定').click();
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: '已激活' })).toHaveCount(1);
  await expect(rows.filter({ hasText: '已撤销' })).toHaveCount(1);
});

test('研发租户末页激活、撤销个人绑定和渠道绑定后保持当前列表，显式刷新再从首页加载', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/im/bindings');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  await page.setViewportSize({ width: 360, height: 820 });
  const entries = main.locator('article.im-list-row');
  await expect(entries).toHaveCount(20);
  const next = button('加载更多我的绑定');
  await interrupt(page, /\/im\/bindings$/, 'send', 'GET');
  await next.click();
  await expect(main.getByRole('alert').filter({ hasText: '网络异常' })).toBeVisible();
  await expect(next).toBeFocused();
  await next.press('Enter');
  await expect(entries).toHaveCount(22);
  await expect(entries.nth(20)).toBeFocused();
  await expect(entries.nth(20)).toBeInViewport();
  await next.click();
  await expect(next).toBeHidden();
  const last = entries.filter({ hasText: 'review-member-22' });
  await expect(last).toBeFocused();
  await last.getByRole('button', { name: '激活我的绑定' }).press('Enter');
  await expect(last).toContainText('已激活');
  await expect(last).toBeFocused();
  await last.getByText('撤销我的绑定').click();
  await expect(last).toContainText('已撤销');
  await expect(last).toBeFocused();
  await expect(entries).toHaveCount(22);
  await button('刷新我的绑定').click();
  await expect(entries).toHaveCount(20);
  await expect(button('刷新我的绑定')).toBeFocused();
  await next.click();
  await expect(last).toContainText('已撤销');
  await main.locator('.agent-workspace-subnav').getByText('IM 渠道', { exact: true }).click();
  await main
    .locator('.im-panel')
    .filter({ hasText: '签名 HTTP · 42' })
    .getByRole('button', { name: '管理渠道身份' })
    .click();
  const rows = main.locator('.im-queue-row').filter({ hasText: /review-member-|demo-member/ });
  await expect(rows).toHaveCount(20);
  await button('加载更多渠道绑定').click();
  await expect(rows).toHaveCount(22);
  const target = rows.filter({ hasText: 'review-member-21' });
  await target.getByText('撤销此渠道绑定').click();
  await expect(target).toContainText('已撤销');
  await expect(rows).toHaveCount(22);
  await button('刷新渠道绑定').click();
  await expect(rows).toHaveCount(20);
  await button('加载更多渠道绑定').click();
  await expect(target).toContainText('已撤销');
});

test('钉钉手动接入和编辑都校验卡片模板标识，保存后未建立连接的长连接渠道保持等待', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('接入 IM 平台').click();
  await pick('IM 平台', '钉钉');
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  await main.getByLabel('App Key', { exact: true }).fill('review-cards');
  await main.getByLabel('钉钉企业 CorpId').fill('internal');
  await main.getByLabel('钉钉机器人 RobotCode').fill('workflow');
  const template = main.getByLabel('钉钉 AI 卡片模板 ID');
  await template.fill('含空格 card');
  await pick('钉钉应用 Client Secret', '演示 API_KEY · API_KEY');
  const hint = '钉钉 AI 卡片模板 ID 仅支持 1 至 128 个非空格可见 ASCII 字符';
  const card = main.locator('.ant-card').filter({ hasText: '钉钉 · review-cards' }).last();
  await button('接入渠道').click();
  await expect(main).toContainText(hint);
  await expect(template).toBeFocused();
  await expect(card).toHaveCount(0);
  await template.fill('approval-card.v1');
  await expect(main).not.toContainText(hint);
  await button('接入渠道').click();
  await expect(card).toContainText('等待连接');
  await button('编辑平台配置').click();
  await expect(template).toHaveValue('approval-card.v1');
  await template.fill('x'.repeat(129));
  await button('保存平台配置').click();
  await expect(main).toContainText(hint);
  await expect(template).toBeFocused();
  await button('关闭配置编辑').click();
  await button('编辑平台配置').click();
  await expect(template).toHaveValue('approval-card.v1');
  await template.fill('y'.repeat(128));
  await button('保存平台配置').click();
  await expect(template).toHaveCount(0);
  await button('编辑平台配置').click();
  await expect(template).toHaveValue('y'.repeat(128));
  await button('关闭配置编辑').click();
  await card.getByText('停用渠道').click();
  await card.getByText('启用渠道').click();
  await expect(card).toContainText('等待连接');
});

test('云之家渠道只允许所选群聊，创建和修改均拒绝错配，重复行合并后可保存', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  await button('接入 IM 平台').click();
  await pick('IM 平台', '云之家');
  await pick('Agent 路由', '待办助手 · main · 发布 1');
  await main.getByLabel('机器人 ID', { exact: true }).fill('cloud-bot');
  const chat = main.getByLabel('群聊 ID', { exact: true });
  const origin = main.getByLabel('机器人发送 HTTPS 源站');
  const groups = main.getByLabel('允许的群组 ID');
  await chat.fill('group-1');
  await origin.fill('https://chat.yunzhijia.com/robot');
  await pick('签名 Secret', '演示 API_KEY · API_KEY');
  await pick('机器人发送地址', '消息回调 · API_KEY');
  const create = button('接入渠道');
  await create.click();
  await expect(main).toContainText('请填写云之家 HTTPS 源站');
  await expect(origin).toBeFocused();
  await origin.fill('https://chat.yunzhijia.com');
  const error = '允许的群组 ID 必须只包含上方填写的群聊 ID';
  await create.click();
  await expect(main).toContainText(error);
  await expect(groups).toBeFocused();
  await groups.fill('group-1\ngroup-2');
  await create.click();
  await expect(main).toContainText(error);
  await groups.fill('group-1\n group-1 ');
  await expect(main).not.toContainText(error);
  await create.click();
  const card = main.locator('.ant-card').filter({ hasText: '云之家 · cloud-bot' }).last();
  await expect(card).toContainText('等待回调');
  await button('编辑平台配置').click();
  await expect(groups).toHaveValue('group-1');
  await chat.fill('group-2');
  await button('保存平台配置').click();
  await expect(groups).toBeFocused();
  await expect(main).toContainText(error);
  await expect(chat).toHaveValue('group-2');
  await groups.fill('group-2');
  await button('保存平台配置').click();
  await expect(card).toContainText('group-2');
  await expect(groups).toHaveCount(0);
  await button('编辑平台配置').click();
  await expect(groups).toHaveValue('group-2');
  await expect(chat).toHaveValue('group-2');
  await button('关闭配置编辑').click();
});

test('Mattermost 变更服务地址必须为目标重新选择两个凭据，恢复原地址和取消都不改已保存配置', async ({
  consolePage: page
}) => {
  const { main, button, pick } = await channels(page);
  await button('接入 IM 平台').click();
  await pick('IM 平台', 'Mattermost');
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  await main.getByLabel('Team ID', { exact: true }).fill('staff-chat');
  await main.getByLabel('机器人用户 ID').fill('operator');
  const url = main.getByLabel('Mattermost HTTPS 地址');
  const trigger = main.getByLabel('触发词', { exact: true });
  await trigger.fill('  待办  ');
  const original = 'https://chat.example.test/team';
  await url.fill(original + '?team=staff');
  await pick('机器人令牌', '演示 API_KEY · API_KEY');
  await pick('Webhook 校验令牌', '消息回调 · API_KEY');
  await button('接入渠道').click();
  await expect(main).toContainText('请输入有效的 Mattermost HTTPS 地址');
  await expect(url).toBeFocused();
  await url.fill(original);
  await button('接入渠道').click();
  await expect(main).toContainText('需要至少一个允许的群组 ID');
  await main.getByLabel('允许的群组 ID').fill('sales');
  await button('接入渠道').click();
  const card = main.locator('.ant-card').filter({ hasText: 'Mattermost · staff-chat' }).last();
  await expect(card).toContainText('等待回调');
  const edit = button('编辑平台配置');
  const save = button('保存平台配置');
  const form = main.locator('form').filter({ has: page.getByLabel('Mattermost HTTPS 地址') });
  await edit.click();
  await expect(form).toContainText('消息回调');
  await expect(save).toBeEnabled();
  await expect(trigger).toHaveValue('待办');
  await trigger.fill('临时改动');
  const next = 'https://news.example.test';
  await url.fill(next);
  const hint = '服务地址已变更，请为新地址重新选择机器人令牌和 Webhook 校验令牌';
  await expect(form).toContainText(hint);
  await expect(form).not.toContainText('消息回调');
  await expect(save).toBeDisabled();
  await pick('机器人令牌', '备用连接 · API_KEY');
  await expect(save).toBeDisabled();
  await pick('Webhook 校验令牌', '消息回调 · API_KEY');
  await expect(save).toBeEnabled();
  await url.fill('https://news.example.test/new-path');
  await expect(save).toBeDisabled();
  await expect(form).not.toContainText('备用连接');
  await url.fill(original);
  await expect(form).not.toContainText(hint);
  await expect(form).toContainText('演示 API_KEY');
  await expect(form).toContainText('消息回调');
  await expect(save).toBeEnabled();
  await url.fill(next);
  await button('关闭配置编辑').click();
  await edit.click();
  await expect(url).toHaveValue(original);
  await expect(trigger).toHaveValue('待办');
  await trigger.fill('跟进');
  await url.fill(next);
  await pick('机器人令牌', '备用连接 · API_KEY');
  await pick('Webhook 校验令牌', '消息回调 · API_KEY');
  await save.click();
  await expect(url).toHaveCount(0);
  await edit.click();
  await expect(url).toHaveValue(next);
  await expect(trigger).toHaveValue('跟进');
  await expect(form).toContainText('备用连接');
  await expect(form).toContainText('消息回调');
  await expect(save).toBeEnabled();
  await button('关闭配置编辑').click();
});

async function openEnrollment(page: Page, provider: string) {
  const controls = await channels(page);
  const { main, button, pick } = controls;
  const open = async () => {
    await button('接入 IM 平台').click();
    await pick('IM 平台', provider);
    await pick('接入方式', '扫码登录');
  };
  const begin = async () => {
    await pick('Agent 路由', '资料核对助手 · main · 发布 1');
    await button('生成登录二维码').click();
    await expect(main.getByRole('img', { name: '平台登录二维码' })).toBeVisible();
  };
  await open();
  await begin();
  return { ...controls, open, begin };
}

test('扫码会话到期边界、重新生成、PIN 格式和清除，完成后在租户凭据核对微信令牌摘要', async ({ consolePage: page }) => {
  const start = Date.now();
  await page.clock.setFixedTime(start);
  const { main, button, open, begin } = await openEnrollment(page, '微信');
  const scan = button('刷新扫码状态');
  const pin = main.getByLabel('平台 PIN');
  const confirm = button('确认 PIN');
  await page.clock.setFixedTime(start + 299999);
  await scan.click();
  await expect(pin).toBeVisible();
  await pin.fill('0000');
  await expect(confirm).toBeEnabled();
  await page.clock.setFixedTime(start + 300000);
  await confirm.click();
  await expect(main).toContainText('二维码已过期');
  await expect(main).not.toContainText('微信 · demo-');
  await expect(pin).toHaveCount(0);
  await expect(button('生成登录二维码')).toBeFocused({ timeout: 3000 });
  await button('生成登录二维码').click();
  await expect(scan).toBeEnabled();
  await button('关闭平台接入').click();
  await page.clock.setFixedTime(start + 600000);
  await open();
  await expect(button('生成登录二维码')).toBeVisible();
  await expect(scan).toHaveCount(0);
  await begin();
  await scan.click();
  for (const invalid of ['1', '123', '12a4', '1234567890123']) {
    await pin.fill(invalid);
    await expect(confirm).toBeDisabled();
    await expect(pin).toHaveAttribute('aria-invalid', 'true');
    await pin.press('Enter');
    await expect(pin).toBeVisible();
  }
  await pin.fill('123456789012');
  await expect(confirm).toBeEnabled();
  await button('关闭平台接入').click();
  await open();
  await expect(pin).toHaveValue('');
  await expect(confirm).toBeDisabled();
  await pin.fill('0042');
  await confirm.click();
  await expect(main).toContainText('微信 · demo-');
  await expect(main).toContainText('等待连接');
  await button('编辑平台配置').click();
  await expect(main.getByLabel('微信 iLink 用户 ID')).toHaveValue(/demo-/);
  await expect(main).toContainText('wechat · bot_token');
  await button('关闭配置编辑').click();
  await openMenu(page, '/platform/credentials');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'wechat · bot_token' });
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('API Key');
  const entry = row.getByRole('button', { name: 'wechat · bot_token', exact: true });
  await entry.click();
  const details = page.getByRole('dialog', { name: 'wechat · bot_token' });
  await expect(details).toContainText('im-');
  await expect(details).not.toContainText('123456789012');
  await details.getByRole('tab', { name: '动作历史' }).click();
  await expect(details.getByRole('tabpanel')).toContainText('CREATE');
  const close = details.getByRole('button', { name: '关闭', exact: true });
  await close.last().click();
  await expect(details).toBeHidden();
  await expect(entry).toBeFocused();
  await entry.click();
  await close.first().click();
  await expect(details).toBeHidden();
  await expect(entry).toBeFocused();
});

test('钉钉扫码经连接指令二次确认，中途重开保留原指令，完成后配置可回查', async ({ consolePage: page }) => {
  const { main, button, open } = await openEnrollment(page, '钉钉');
  await button('刷新扫码状态').click();
  const command = main.getByLabel('连接指令', { exact: true });
  await expect(command).not.toHaveValue('');
  await expect(command).toBeFocused({ timeout: 3000 });
  await mockClipboard(page);
  await button('复制连接指令').click();
  await expect(main).toContainText('连接指令已复制');
  const copied = await page.evaluate(() => navigator.clipboard.readText());
  await expect(command).toHaveValue(copied);
  await button('关闭平台接入').click();
  await open();
  await expect(command).toHaveValue(copied);
  await expect(command).toBeFocused();
  await button('刷新连接状态').click();
  await expect(command).toHaveCount(0);
  await expect(main).toContainText('钉钉 · demo-');
  await button('编辑平台配置').click();
  await expect(main.getByLabel('钉钉企业 CorpId')).toHaveValue(/demo-/);
  await expect(main.getByLabel('钉钉机器人 RobotCode')).toHaveValue(/demo-/);
  await expect(main).toContainText('dingtalk · app_secret');
  await main.getByLabel('允许的群组 ID').fill('quality');
  await button('保存平台配置').click();
  await expect(main).toContainText('quality');
});

for (const [name, id] of [
  ['企业微信', 'wecom'],
  ['QQ 机器人', 'qqbot']
] as const) {
  test(name + ' 扫码完成不额外要求连接指令，重新接入不会恢复已完成的二维码', async ({ consolePage: page }) => {
    const { main, open, button } = await openEnrollment(page, name);
    await button('刷新扫码状态').click();
    await expect(main).toContainText(name + ' · demo-');
    await expect(main.getByLabel('连接指令', { exact: true })).toHaveCount(0);
    await button('编辑平台配置').click();
    await expect(main).toContainText(id + ' · app_secret');
    await button('关闭配置编辑').click();
    await open();
    await expect(button('生成登录二维码')).toBeVisible();
    await expect(main.getByRole('img', { name: '平台登录二维码' })).toHaveCount(0);
  });
}

test('飞书和 Lark 各自恢复扫码连接指令，取消其中一个不影响另一项接入', async ({ consolePage: page }) => {
  const { main, button, pick, open, begin } = await openEnrollment(page, '飞书');
  const command = main.getByLabel('连接指令', { exact: true });
  await button('刷新扫码状态').click();
  await expect(command).toBeVisible();
  const first = await command.inputValue();
  await button('关闭平台接入').click();
  const lark = async () => {
    await button('接入 IM 平台').click();
    await pick('IM 平台', 'Lark');
    await pick('接入方式', '扫码登录');
  };
  await lark();
  await begin();
  await button('刷新扫码状态').click();
  await expect(command).toBeVisible();
  const second = await command.inputValue();
  expect(second).not.toBe(first);
  await button('关闭平台接入').click();
  await open();
  await expect(command).toHaveValue(first);
  await button('取消扫码接入').click();
  await expect(command).toHaveCount(0);
  await expect(main).toContainText('扫码接入已取消');
  await button('关闭平台接入').click();
  await lark();
  await expect(command).toHaveValue(second);
  await button('刷新连接状态').click();
  await expect(main).toContainText('Lark · demo-');
  await button('编辑平台配置').click();
  await expect(main.getByLabel('Tenant Key')).toHaveValue(/demo-tenant-/);
  await expect(main).toContainText('lark · app_secret');
  await button('关闭配置编辑').click();
  await open();
  await expect(button('生成登录二维码')).toBeVisible();
  await expect(command).toHaveCount(0);
});

test('Slack 长连接按应用去重，停用仍占用，冲突可修正，迁移 App 后原标识可复用', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  const field = (name: string) => main.getByLabel(name, { exact: true });
  const app = field('Slack App ID');
  const card = (team: string) =>
    main
      .locator('.ant-card')
      .filter({ hasText: 'Slack · ' + team })
      .last();
  const create = async (team: string, appId: string) => {
    await button('接入 IM 平台').click();
    await pick('IM 平台', 'Slack');
    await pick('接入方式', '长连接');
    await pick('Agent 路由', '资料核对助手 · main · 发布 1');
    await field('Workspace ID').fill(team);
    await app.fill(appId);
    await field('机器人用户 ID').fill('UBOT123');
    await pick('机器人令牌', '演示 API_KEY · API_KEY');
    await pick('应用级连接令牌', '消息回调 · API_KEY');
    await button('接入渠道').click();
  };
  const conflict = '该平台账号已经接入';
  await create('TDEMO1', 'ADEMO1');
  await expect(card('TDEMO1')).toContainText('等待连接');
  await card('TDEMO1').getByText('停用渠道').click();
  await expect(card('TDEMO1')).toContainText('已停用');
  await create('TDEMO2', 'ADEMO1');
  await expect(main).toContainText(conflict);
  await expect(card('TDEMO2')).toHaveCount(0);
  await expect(field('Workspace ID')).toHaveValue('TDEMO2');
  await expect(app).toHaveValue('ADEMO1');
  await app.fill('ADEMO2');
  await button('接入渠道').click();
  await expect(card('TDEMO2')).toContainText('等待连接');
  const edit = card('TDEMO2').getByText('编辑平台配置');
  await edit.click();
  await app.fill('ADEMO1');
  await button('保存平台配置').click();
  await expect(card('TDEMO2')).toContainText(conflict);
  await expect(app).toHaveValue('ADEMO1');
  await button('关闭配置编辑').click();
  await edit.click();
  await expect(app).toHaveValue('ADEMO2');
  await app.fill('ADEMO3');
  await button('保存平台配置').click();
  await expect(edit).toBeVisible();
  await create('TDEMO3', 'ADEMO2');
  await expect(card('TDEMO3')).toContainText('等待连接');
  await expect(main.getByText('编辑平台配置', { exact: true })).toHaveCount(3);
});

test('企业微信手动接入切换方式清空凭据，必填项只含空白定位后可修正，取消不保存', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  const field = (label: string) => main.getByLabel(label, { exact: true });
  await button('接入 IM 平台').click();
  await pick('IM 平台', '企业微信');
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  const account = field('企业 ID / Bot ID');
  const agent = field('应用 Agent ID');
  await account.fill('qa-team');
  await agent.fill('10001');
  await pick('应用 Secret', '演示 API_KEY · API_KEY');
  await pick('回调 Token', '消息回调 · API_KEY');
  await pick('EncodingAESKey', '备用连接 · API_KEY');
  const submit = button('接入渠道');
  await expect(submit).toBeEnabled();
  await pick('接入方式', '长连接');
  await expect(agent).toBeHidden();
  await expect(main.getByRole('combobox', { name: '智能机器人 Secret', exact: true })).toBeVisible();
  await expect(submit).toBeDisabled();
  await pick('智能机器人 Secret', '消息回调 · API_KEY');
  await expect(submit).toBeEnabled();
  await pick('接入方式', 'Webhook 回调');
  await expect(account).toHaveValue('qa-team');
  await expect(agent).toHaveValue('');
  await agent.fill('10002');
  await expect(submit).toBeDisabled();
  await pick('应用 Secret', '演示 API_KEY · API_KEY');
  await pick('回调 Token', '消息回调 · API_KEY');
  await pick('EncodingAESKey', '备用连接 · API_KEY');
  await submit.click();
  const card = main.locator('.ant-card').filter({ hasText: '企业微信 · qa-team' }).last();
  await expect(card).toContainText('等待回调');
  const edit = card.getByText('编辑平台配置');
  await edit.click();
  const groups = field('允许的群组 ID');
  await groups.fill('qa-1');
  await agent.fill('   ');
  await button('保存平台配置').click();
  await expect(agent).toBeFocused();
  await expect(agent).toHaveAccessibleDescription('请填写应用 Agent ID');
  await expect(agent).toHaveAttribute('aria-invalid', 'true');
  await expect(groups).toHaveValue('qa-1');
  await agent.fill('10003');
  await expect(agent).not.toHaveAttribute('aria-invalid', 'true');
  await button('保存平台配置').click();
  await expect(card).toContainText('qa-1');
  await edit.click();
  await expect(agent).toHaveValue('10003');
  await agent.fill('10004');
  await button('关闭配置编辑').click();
  await edit.click();
  await expect(agent).toHaveValue('10003');
  await expect(groups).toHaveValue('qa-1');
});

test('窄屏取消新增渠道不保留签名和路由，切到平台接入可重新翻页并原位刷新', async ({ consolePage: page }) => {
  const { button, main, pick } = await channels(page);
  await page.setViewportSize({ width: 360, height: 820 });
  const route = main.getByRole('combobox', { name: 'Agent 路由' });
  const refresh = button('刷新发布路由');
  const more = button('加载更多路由');
  for (const [entry, close] of [
    ['新增渠道', '关闭渠道创建'],
    ['接入 IM 平台', '关闭平台接入']
  ] as const) {
    await button(entry).click();
    await expect(button(close)).toBeFocused({ timeout: 2200 });
    await expect(more).toBeEnabled();
    await more.click();
    await expect(more).toBeHidden();
    await expect(route).toBeFocused();
    await pick('Agent 路由', '待办助手 · main · 发布 1');
    await refresh.click();
    await expect(refresh).toBeFocused();
    await expect(main).not.toContainText('待办助手 · main · 发布 1');
    await expect(more).toBeEnabled();
    if (entry === '新增渠道') {
      await pick('渠道类型', '签名 HTTP');
      await pick('Agent 路由', '待办助手 · main · 发布 1');
      await main.getByLabel('投递地址').fill('https://hooks.example.invalid/drop');
      await main.getByRole('checkbox', { name: '接收方支持幂等去重' }).check();
    }
    await button(close).click();
    await expect(button(entry)).toBeFocused();
    await expect(route).toBeHidden();
  }
  await button('新增渠道').click();
  await expect(button('创建渠道')).toBeDisabled();
  await expect(main.getByLabel('投递地址')).toBeHidden();
  await pick('渠道类型', '签名 HTTP');
  await expect(main.getByLabel('投递地址')).toHaveValue('');
  await expect(main.getByRole('checkbox', { name: '接收方支持幂等去重' })).not.toBeChecked();
});

test('关闭新增渠道立即释放路由查询，旧响应不会抢占另一表单，重新加载可恢复发布路由', async ({ consolePage: page }) => {
  const { button, main, pick } = await channels(page);
  const endpoint = /\/im\/routes$/;
  const release = await holdRead(page, endpoint);
  await button('新增渠道').click();
  await expect(button('刷新发布路由')).toBeDisabled();
  await button('关闭渠道创建').click();
  await interrupt(page, endpoint, 'send', 'GET');
  await button('接入 IM 平台').click();
  const form = main.locator('.ant-card').filter({ has: page.getByRole('button', { name: '关闭平台接入' }) });
  await expect(form.getByRole('alert').filter({ hasText: '网络异常' })).toBeVisible({ timeout: 2400 });
  await expect(form).not.toContainText('暂无可用发布路由');
  await button('刷新发布路由').click();
  await expect(button('刷新发布路由')).toBeFocused();
  await pick('Agent 路由', '待办助手 · main · 发布 1');
  await release();
  await expect(form).toContainText('待办助手 · main · 发布 1');
  await button('关闭平台接入').click();
  await expect(button('接入 IM 平台')).toBeFocused();
});

async function openProviderTail(page: Page) {
  await login(page, '研发租户');
  await platform(page);
  const { main, button } = await channels(page);
  await page.setViewportSize({ width: 360, height: 820 });
  const cards = main.locator('.im-panel').filter({ hasText: 'QQ 机器人 · 6100' });
  await expect(cards).toHaveCount(20);
  const next = button('加载更多平台渠道');
  await next.click();
  await expect(cards).toHaveCount(22);
  await expect(next).toBeHidden();
  const last = cards.filter({ hasText: '61000022' });
  return { main, button, cards, last, next, action: (name: string) => last.getByRole('button', { name, exact: true }) };
}

test('研发租户末页停用再启用平台渠道保留 22 条，显式刷新才回首页', async ({ entryPage: page }) => {
  const { button, cards, last, action, next } = await openProviderTail(page);
  const refresh = button('刷新渠道');
  await action('停用渠道').click();
  await expect(refresh).toHaveAttribute('aria-busy', 'false');
  await expect(cards).toHaveCount(22, { timeout: 2600 });
  await expect(last).toContainText('已停用');
  await expect(action('启用渠道')).toBeFocused();
  await expect(action('启用渠道')).toBeInViewport();
  await action('启用渠道').press('Enter');
  await expect(action('停用渠道')).toBeFocused();
  await expect(last).toContainText('等待回调');
  await expect(cards).toHaveCount(22);
  await refresh.click();
  await expect(cards).toHaveCount(20);
  await expect(last).toBeHidden();
  await next.click();
  await expect(cards.nth(20)).toBeFocused();
  await expect(cards.nth(20)).toBeInViewport();
  await expect(last).toContainText('已启用');
});

test('研发租户末页编辑平台配置，放弃不保存，保存后返回当前卡片再查仍可见', async ({ entryPage: page }) => {
  const { cards, last, action, next, button } = await openProviderTail(page);
  const edit = action('编辑平台配置');
  const groups = last.getByLabel('允许的群组 ID');
  await edit.click();
  await expect(action('关闭配置编辑')).toBeFocused({ timeout: 2500 });
  await groups.fill('cancel-group');
  await action('关闭配置编辑').click();
  await expect(edit).toBeFocused();
  await edit.press('Enter');
  await expect(groups).toHaveValue('');
  await groups.fill('review-group');
  await action('保存平台配置').click();
  await expect(edit).toBeFocused();
  await expect(last).toContainText('review-group');
  await expect(cards).toHaveCount(22);
  await button('刷新渠道').click();
  await next.click();
  await expect(last).toContainText('review-group');
});

test('管理渠道翻页跨过纯平台渠道批次，终点回到可见卡片，停启和签名编辑留在原渠道', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { main, button, pick } = await channels(page);
  await page.setViewportSize({ width: 360, height: 820 });
  const signed = main.locator('.ant-card.im-panel').filter({ hasText: '签名 HTTP · 42' });
  const action = (name: string) => signed.getByRole('button', { name, exact: true });
  const next = button('加载更多管理渠道');
  await expect(signed).toHaveCount(1);
  await next.click();
  await expect(next).toBeHidden({ timeout: 2400 });
  await expect(signed).toBeFocused();
  await expect(signed).toBeInViewport();
  await action('停用渠道').press('Enter');
  await expect(action('启用渠道')).toBeFocused();
  await action('启用渠道').click();
  await expect(action('停用渠道')).toBeFocused();
  const edit = action('更换签名凭据');
  await edit.click();
  await expect(action('关闭凭据更换')).toBeFocused();
  await pick('入站验签凭据', '消息出站 · SIGNING_KEY');
  await action('关闭凭据更换').click();
  await expect(edit).toBeFocused();
  const ingress = signed.locator('dt:has-text("入站验签凭据") + dd');
  await expect(ingress).toHaveText('506');
  await edit.click();
  await pick('入站验签凭据', '消息出站 · SIGNING_KEY');
  await action('保存签名凭据').click();
  await expect(edit).toBeFocused();
  await expect(ingress).toHaveText('513');
  await button('新增渠道').click();
  await pick('Agent 路由', '待办助手 · main · 发布 1');
  await button('创建渠道').click();
  const native = main.locator('.ant-card.im-panel').filter({ hasText: /原生会话 ·/ });
  await expect(native).toHaveCount(2);
  await button('刷新渠道').click();
  await expect(native).toHaveCount(1);
  await next.click();
  await expect(native).toHaveCount(2);
  await expect(native.last()).toBeFocused();
  await expect(ingress).toHaveText('513');
});

test('渠道身份关闭丢弃草稿，慢查询不会堵住重开，候选和绑定可分别重试', async ({ consolePage: page }) => {
  const { main, button } = await channels(page);
  const open = button('管理渠道身份');
  const close = button('关闭渠道身份');
  const target = main.getByRole('combobox', { name: '目标用户' });
  const subject = main.getByLabel('提议的外部身份');
  const users = /\/im\/users$/;
  const bindings = /\/im\/channels\/42\/bindings$/;
  const release = await holdRead(page, users);
  await open.click();
  await expect(target).toBeDisabled();
  await subject.fill('discard-me');
  await close.click();
  await expect(open).toBeFocused();
  await interrupt(page, users, 'send', 'GET');
  await interrupt(page, bindings, 'send', 'GET');
  await open.press('Enter');
  await expect(close).toBeFocused();
  await expect(subject).toHaveValue('');
  await expect(button('重试加载目标用户')).toBeVisible({ timeout: 2500 });
  await button('重试加载目标用户').click();
  await expect(target).toBeFocused();
  await choose(page, target, '常飞 · 1001', '常飞');
  await subject.fill('cancel-member');
  await button('刷新渠道绑定').click();
  await expect(button('刷新渠道绑定')).toBeFocused();
  await expect(main.getByRole('alert').filter({ hasText: '网络异常' })).toHaveCount(0);
  await release();
  await expect(button('提议绑定')).toBeEnabled();
  await close.click();
  await expect(open).toBeFocused();
  await open.click();
  await expect(subject).toHaveValue('');
  await expect(main.getByTitle('常飞 · 1001')).toHaveCount(0);
  await expect(button('提议绑定')).toBeDisabled();
});

test('渠道身份翻页、撤销、刷新各自定位，不跨入父卡片或紧邻的渠道', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { main, button } = await channels(page);
  await page.setViewportSize({ width: 360, height: 820 });
  const card = main.locator('.ant-card.im-panel').filter({ hasText: '签名 HTTP · 42' });
  const open = card.getByRole('button', { name: '管理渠道身份', exact: true });
  await open.click();
  const nextUser = button('加载更多目标用户');
  const target = main.getByRole('combobox', { name: '目标用户' });
  await nextUser.click();
  await expect(nextUser).toBeFocused();
  await nextUser.press('Enter');
  await expect(target).toBeFocused();
  await choose(page, target, '员工 28 · 1028', '员工 28');
  const rows = card.locator('.im-queue-row');
  const next = button('加载更多渠道绑定');
  await expect(rows).toHaveCount(20);
  await interrupt(page, /\/im\/channels\/42\/bindings$/, 'send', 'GET');
  await next.click();
  await expect(card.getByRole('alert').filter({ hasText: '网络异常' })).toBeVisible();
  await expect(next).toBeFocused();
  await next.press('Enter');
  await expect(rows).toHaveCount(22);
  await expect(rows.nth(20)).toBeFocused();
  await expect(rows.nth(20)).toBeInViewport();
  await next.click();
  await expect(next).toBeHidden();
  await expect(rows.last()).toBeFocused();
  await rows.last().getByText('撤销此渠道绑定').click();
  await expect(rows.last()).toContainText('已撤销');
  await expect(rows.last()).toBeFocused();
  await expect(main.getByTitle('员工 28 · 1028')).toBeVisible();
  await button('加载更多管理渠道').click();
  await expect(card).toBeFocused();
  await button('刷新渠道绑定').click();
  await expect(rows).toHaveCount(20);
  await expect(button('刷新渠道绑定')).toBeFocused();
  await next.click();
  await expect(rows.last()).toContainText('已撤销');
  await button('关闭渠道身份').click();
  await expect(open).toBeFocused();
  await expect(open).toBeInViewport();
});

test('渠道身份失去提议回执后重开可匹配，确认后不会重复提交，撤销清除旧提示', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  const open = button('管理渠道身份');
  const subject = main.getByLabel('提议的外部身份');
  await open.click();
  await pick('目标用户', '常飞 · 1001');
  await subject.fill('proposal-unknown');
  await interrupt(page, /\/im\/channels\/42\/bindings\/propose$/, 'response');
  await button('提议绑定').click();
  await expect(main.getByText(/原提议结果未确认/)).toBeVisible();
  await button('关闭渠道身份').click();
  await open.click();
  await expect(subject).toHaveValue('proposal-unknown');
  await expect(subject).toBeDisabled();
  await expect(button('提议绑定')).toBeDisabled();
  const row = main.locator('.im-queue-row').filter({ hasText: 'proposal-unknown' });
  await row.getByText('使用匹配的已有提议').click();
  await expect(row).toBeFocused();
  await expect(main.getByText(/等待目标本人激活/)).toBeVisible();
  await expect(button('提议绑定')).toBeDisabled();
  await expect(subject).toHaveValue('');
  await row.getByText('撤销此渠道绑定').click();
  await expect(row).toContainText('已撤销');
  await expect(main.getByText(/等待目标本人激活/)).toHaveCount(0);
});

test('渠道身份提交途中关闭不重复提议，收到回执后重开可撤销原记录', async ({ consolePage: page }) => {
  const { main, button, pick } = await channels(page);
  const open = button('管理渠道身份');
  await open.click();
  await pick('目标用户', '常飞 · 1001');
  const subject = main.getByLabel('提议的外部身份');
  await subject.fill('proposal-in-flight');
  const finish = await holdRequest(page, /\/im\/channels\/42\/bindings\/propose$/, 'POST');
  await button('提议绑定').click();
  await expect(subject).toBeDisabled();
  await button('关闭渠道身份').click();
  await expect(open).toBeDisabled();
  await expect(open).toBeFocused({ timeout: 2000 });
  await expect(main.getByRole('status').filter({ hasText: '正在更新渠道身份' })).toBeVisible();
  await finish();
  await expect(open).toBeEnabled();
  await expect(open).toBeFocused();
  await open.press('Enter');
  await expect(subject).toHaveValue('');
  const row = main.locator('.im-queue-row').filter({ hasText: 'proposal-in-flight' });
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('待本人激活');
  await expect(button('提议绑定')).toBeDisabled();
  await expect(main.getByText(/原提议结果未确认/)).toHaveCount(0);
  await row.getByText('撤销此渠道绑定').click();
  await expect(row).toContainText('已撤销');
});

test('自助绑定重试签名渠道，旧查询随面板关闭，成功提交后重开是空白表单', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im/bindings');
  await page.setViewportSize({ width: 360, height: 820 });
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const create = button('自助绑定外部身份');
  const endpoint = /\/im\/binding-channels$/;
  const finish = await holdRead(page, endpoint);
  await create.click();
  const channel = main.getByRole('combobox', { name: '签名渠道' });
  await expect(channel).toBeDisabled();
  await button('关闭自助绑定').click();
  await expect(create).toBeFocused();
  await interrupt(page, endpoint, 'send', 'GET');
  await create.press('Enter');
  const retry = button('重试加载签名渠道');
  await expect(retry).toBeVisible({ timeout: 2400 });
  await retry.click();
  await expect(channel).toBeFocused();
  await choose(page, channel, '签名 HTTP · https://im.example.invalid/events · 42');
  const subject = main.getByRole('textbox', { name: '外部身份', exact: true });
  const proof = main.getByLabel('绑定证明');
  await subject.fill('verify-retry');
  await proof.fill('local-proof-demo');
  await finish();
  await expect(button('验证并绑定')).toBeEnabled();
  await button('验证并绑定').click();
  await expect(main.locator('article').filter({ hasText: 'verify-retry' })).toContainText('已激活');
  await expect(create).toBeFocused();
  await create.click();
  await expect(proof).toHaveValue('');
  await expect(subject).toHaveValue('');
  await expect(main.getByTitle('签名 HTTP · https://im.example.invalid/events · 42')).toHaveCount(0);
  await expect(button('验证并绑定')).toBeDisabled();
});

test('自助绑定回执丢失清空证明，刷新并采用匹配的本人记录，处理后停在原行', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im/bindings');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  await button('自助绑定外部身份').click();
  await choose(
    page,
    main.getByRole('combobox', { name: '签名渠道' }),
    '签名 HTTP · https://im.example.invalid/events · 42'
  );
  const subject = main.getByRole('textbox', { name: '外部身份', exact: true });
  const proof = main.getByLabel('绑定证明');
  await subject.fill('verify-lost');
  await proof.fill('mock-proof-once');
  await interrupt(page, /\/im\/channels\/42\/bindings\/self$/, 'response');
  await button('验证并绑定').click();
  await expect(main.getByText(/绑定请求结果未确认/)).toBeVisible();
  await expect(subject).toBeDisabled();
  await expect(proof).toHaveValue('');
  await expect(button('验证并绑定')).toBeDisabled();
  await button('刷新我的绑定').click();
  const row = main.locator('article').filter({ hasText: 'verify-lost' });
  await expect(row).toHaveCount(1);
  await expect(row.getByText('撤销我的绑定')).toBeHidden();
  await row.getByText('使用匹配的已有绑定').click();
  await expect(row).toBeFocused();
  await expect(main.getByText(/待核对的自助绑定/)).toHaveCount(0);
  await expect(subject).toBeHidden();
  await row.getByText('撤销我的绑定').click();
  await expect(row).toContainText('已撤销');
  await expect(row).toBeFocused();
});

test('扫码接入查询期间可关闭，重开遇到网络异常可单独重查，旧结果不覆盖当前选择', async ({ consolePage: page }) => {
  const { button, main, pick } = await channels(page);
  const endpoint = /\/im\/provider-enrollments$/;
  const open = async (platform: string) => {
    await button('接入 IM 平台').click();
    await pick('IM 平台', platform);
    await pick('接入方式', '扫码登录');
  };
  const release = await holdRead(page, endpoint);
  await open('微信');
  await expect(main.getByRole('combobox', { name: '接入方式' })).toBeDisabled();
  await expect(button('关闭平台接入')).toBeEnabled({ timeout: 2200 });
  await button('关闭平台接入').click();
  await expect(button('接入 IM 平台')).toBeFocused();
  await interrupt(page, endpoint, 'send', 'GET');
  await open('钉钉');
  const retry = button('重新查询扫码接入');
  await expect(retry).toBeFocused();
  await expect(main.getByRole('alert').filter({ hasText: '网络异常' })).toBeVisible();
  await retry.press('Enter');
  await expect(main.getByRole('combobox', { name: '接入方式' })).toBeFocused();
  await expect(main.getByRole('alert').filter({ hasText: '网络异常' })).toHaveCount(0);
  await pick('Agent 路由', '资料核对助手 · main · 发布 1');
  await button('生成登录二维码').click();
  await release();
  await expect(main).toContainText('在钉钉中扫一扫');
  await expect(button('刷新扫码状态')).toBeFocused();
  await button('取消扫码接入').click();
  await expect(button('生成登录二维码')).toBeFocused();
});
