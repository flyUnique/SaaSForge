import { expect, type Page } from '@playwright/test';
import { choose, login, openMenu, platform, test } from './console';
import { holdRead, holdRequest, interrupt } from './mockTransport';
test('移除本人后旧会话不能继续发送消息，刷新列表不再列出该会话', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  await btn('打开会话 · 61').click();
  await btn('会话详情').click();
  await btn('管理会话成员').click();
  await btn('移除 常飞').click();
  await expect(btn('移除 常飞')).toBeHidden();
  await btn('刷新会话列表').click();
  await expect(btn('打开会话 · 61')).toHaveCount(0, { timeout: 3200 });
  await expect(btn('打开会话 · 62')).toBeVisible();
  await expect(main.getByRole('textbox', { name: '消息', exact: true })).toBeHidden();
});
test('候选成员加载到末页，可绑定末页用户为处理人，移除后历史记录保留', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  await btn('打开会话 · 61').click();
  await btn('会话详情').click();
  await btn('管理会话成员').click();
  await btn('加载更多候选成员').click();
  await btn('加载更多候选成员').click();
  await expect(btn('加载更多候选成员')).toHaveCount(0);
  await choose(page, main.getByRole('combobox', { name: '候选成员' }), '员工 28 · 1028', '员工 28');
  await main.getByRole('checkbox', { name: /可作为处理人/ }).check();
  await btn('绑定成员').click();
  const person = main.locator('.ant-tag').filter({ hasText: '员工 28' });
  await expect(person).toBeVisible();
  await btn('管理会话成员').click();
  await btn('移除 员工 28').click();
  await expect(person).toContainText('已移除');
  await btn('请求人工处理').click();
  await btn('认领会话').click();
  await btn('处理人历史').click();
  await expect(main).toContainText('MEMBER_REMOVED');
  await expect(main).toContainText('关联 1028');
});
test('研发租户继续加载会话、成员、队列、投递和处理历史，末页无重复', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  await platform(page);
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  const more = async (what: string) => btn('加载更多' + what).click();
  const rows = main.getByRole('button', { name: /打开会话 · / });
  await expect(rows).toHaveCount(20, { timeout: 2500 });
  await more('会话');
  await expect(rows).toHaveCount(22);
  await more('会话');
  await expect(btn('加载更多会话')).toHaveCount(0);
  await expect(rows).toHaveCount(22);
  await btn('打开会话 · 82').click();
  await btn('会话详情').click();
  const member = main
    .locator('.ant-collapse')
    .filter({ hasText: '当前成员' })
    .locator('.ant-tag')
    .filter({ hasText: '员工 22' });
  await expect(member).toHaveCount(0);
  await more('成员');
  await expect(member).toHaveCount(1);
  await more('成员');
  await expect(btn('加载更多成员')).toHaveCount(0);
  const queue = main.locator('.im-queue-row');
  await expect(queue).toHaveCount(20);
  await more('队列输入');
  await expect(queue).toHaveCount(22);
  await more('队列输入');
  await expect(btn('加载更多队列输入')).toHaveCount(0);
  await btn('处理人历史').click();
  await expect(main.getByText(/MEMBER_BOUND/)).toHaveCount(19);
  await more('处理历史');
  await expect(main.getByText(/MEMBER_BOUND/)).toHaveCount(22);
  await more('处理历史');
  await expect(btn('加载更多处理历史')).toHaveCount(0);
  await btn('投递状态').click();
  await more('投递');
  await more('投递');
  await expect(btn('加载更多投递')).toHaveCount(0);
  await btn('刷新会话列表').click();
  await expect(rows).toHaveCount(20);
  await main.locator('.agent-workspace-subnav').getByText('会话运营').click();
  await expect(btn('打开会话 · 62')).toBeVisible();
  await expect(btn('打开会话 · 82')).toHaveCount(0);
  await more('会话');
  await expect(btn('打开会话 · 82')).toBeVisible();
  await expect(rows).toHaveCount(2);
  await more('会话');
  await expect(btn('加载更多会话')).toHaveCount(0);
  await expect(rows).toHaveCount(2);
});
test('新建会话只有成员资格，配置本人为处理人后才能认领和恢复自动处理', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  await btn('新建会话').click();
  const drawer = page.getByRole('dialog').last();
  await choose(page, drawer.getByRole('combobox', { name: '渠道' }), '资料核对助手 · main');
  await drawer.getByText('创建会话').click();
  await expect(drawer).toBeHidden();
  await btn('会话详情').click();
  await btn('请求人工处理').click();
  await expect(main).toContainText('当前成员尚未配置为处理人', { timeout: 3200 });
  await expect(btn('认领会话')).toHaveCount(0);
  await btn('管理会话成员').click();
  await choose(page, main.getByRole('combobox', { name: '候选成员' }), '常飞 · 1001', '常飞');
  await main.getByRole('checkbox', { name: /可作为处理人/ }).check();
  await btn('绑定成员').click();
  await btn('认领会话').click();
  await expect(btn('发送人工回复')).toBeVisible();
  await btn('恢复 Agent 处理').click();
  await expect(btn('请求人工处理')).toBeVisible();
});
test('外部签名渠道不能从普通输入框冒充原生消息，被拒绝后可恢复草稿', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  await btn('打开会话 · 62').click();
  const input = main.getByRole('textbox', { name: '消息', exact: true });
  const draft = '请核对这条渠道消息';
  await input.fill(draft);
  await btn('发送').click();
  await expect(main).toContainText('发送已被拒绝', { timeout: 2500 });
  await expect(main.locator('article.im-message').filter({ hasText: draft })).toHaveCount(0);
  await btn('返回草稿修改').click();
  await expect(input).toHaveValue(draft);
  await expect(btn('返回草稿修改')).toHaveCount(0);
});

test('人工会话转交后隐藏其他成员的私密消息、暂存内容和回复入口，转回后重新可见', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  await btn('打开会话 · 62').click();
  const question = main.locator('article.im-message').filter({ hasText: '请核对材料状态。' });
  const held = main.locator('article.im-message').filter({ hasText: '需要填写资料的实际提交日期。' });
  await expect(question).toBeVisible();
  await expect(held).toBeVisible();
  await btn('会话详情').click();
  const transfer = async (name: string, id: string) => {
    await choose(page, main.getByRole('combobox', { name: '转交处理人' }), name + ' · ' + id, name);
    await btn('确认转交').click();
  };
  await transfer('周宁', '1002');
  await expect(btn('发送人工回复')).toHaveCount(0);
  await expect(held).toHaveCount(0);
  await expect(main.locator('.im-queue-row')).toHaveCount(0);
  await expect(question).toHaveCount(0);
  await btn('刷新状态').click();
  await expect(question).toHaveCount(0);
  await transfer('常飞', '1001');
  await expect(btn('发送人工回复')).toBeVisible();
  await expect(question).toBeVisible();
  await expect(held).toBeVisible();
  await expect(main.locator('.im-queue-row')).toHaveCount(3);
});

test('窄屏成员管理关闭后丢弃未提交的选择，重开从第一页加载，翻到末页回到候选框', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  await page.setViewportSize({ width: 320, height: 820 });
  const open = page.getByRole('button', { name: '打开会话 · 61' });
  await open.click();
  const draft = page.getByRole('textbox', { name: '消息', exact: true });
  await draft.fill('待核对的草稿 61');
  const details = page.getByRole('button', { name: '会话详情' });
  await details.click();
  const drawer = page.getByRole('dialog', { name: '会话详情' });
  const manage = drawer.getByRole('button', { name: '管理会话成员' });
  const close = drawer.getByRole('button', { name: '关闭成员管理' });
  const person = drawer.getByRole('combobox', { name: '候选成员' });
  const handler = drawer.getByRole('checkbox', { name: /可作为处理人/ });
  const more = drawer.getByRole('button', { name: '加载更多候选成员' });
  const bind = drawer.getByRole('button', { name: '绑定成员' });
  await manage.press('Enter');
  await expect(close).toBeFocused();
  await choose(page, person, '王珊 · 1003', '王珊');
  await handler.check();
  await expect(bind).toBeEnabled();
  await close.click();
  await expect(manage).toBeFocused();
  await manage.press('Enter');
  await expect(handler).not.toBeChecked();
  await expect(bind).toBeDisabled();
  await more.click();
  await expect(more).toBeFocused();
  await more.press('Enter');
  await expect(more).toHaveCount(0);
  await expect(person).toBeFocused();
  await choose(page, person, '员工 28 · 1028', '员工 28');
  await expect(bind).toBeEnabled();
  await close.click();
  await manage.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(details).toBeFocused();
  await expect(draft).toHaveValue('待核对的草稿 61');
  const back = page.getByRole('button', { name: '返回会话列表' });
  await back.click();
  await expect(open).toBeFocused();
  await page.getByRole('button', { name: '打开会话 · 62' }).click();
  await expect(draft).toHaveValue('');
  await back.click();
  await open.click();
  await expect(draft).toHaveValue('待核对的草稿 61');
});

test('成员管理中断后原位重试，关闭前的慢候选不会覆盖重新打开后的选择', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await button('打开会话 · 61').click();
  await button('会话详情').click();
  const endpoint = /\/im\/member-candidates$/;
  const release = await holdRead(page, endpoint);
  const person = page.getByRole('combobox', { name: '候选成员' });
  await button('管理会话成员').click();
  await expect(person).toBeVisible();
  await button('关闭成员管理').click();
  await interrupt(page, endpoint, 'send', 'GET');
  await button('管理会话成员').click();
  const retry = button('重新加载候选成员');
  await expect(retry).toBeVisible();
  await retry.click();
  await expect(person).toBeFocused();
  await choose(page, person, '王珊 · 1003', '王珊');
  await release();
  await expect(button('绑定成员')).toBeEnabled();
  await expect(page.locator('.ant-select-selection-item').filter({ hasText: '王珊 · 1003' })).toHaveCount(1);
});

test('会话详情抽屉收起成员管理不打断已提交的绑定，更新和移除后能从当前成员继续', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  await page.setViewportSize({ width: 360, height: 820 });
  await page.getByRole('button', { name: '打开会话 · 61' }).click();
  await page.getByRole('button', { name: '会话详情' }).click();
  const drawer = page.getByRole('dialog', { name: '会话详情' });
  const button = (name: string) => drawer.getByRole('button', { name, exact: true });
  const open = button('管理会话成员');
  const bind = button('绑定成员');
  const tag = drawer.locator('.ant-tag').filter({ hasText: '王珊' });
  await open.click();
  await choose(page, drawer.getByRole('combobox', { name: '候选成员' }), '王珊 · 1003', '王珊');
  const release = await holdRequest(page, /\/im\/conversations\/61\/members$/, 'POST');
  await bind.click();
  await expect(bind).toBeDisabled();
  await button('关闭成员管理').click();
  await expect(open).toBeFocused();
  await release();
  await expect(tag).toBeVisible();
  await expect(open).toBeFocused({ timeout: 2500 });
  await open.press('Enter');
  await button('移除 王珊').click();
  await expect(tag).toContainText('已移除');
  await expect(open).toBeFocused({ timeout: 2500 });
});

for (const operations of [false, true]) {
  test(
    (operations ? '会话运营' : '会话列表') + '返回已加载末页，刷新才回首页，继续扫描与末页焦点可用',
    async ({ entryPage: page }) => {
      await login(page, '研发租户');
      await platform(page);
      await openMenu(page, '/platform/im');
      if (operations) await page.locator('.agent-workspace-subnav').getByText('会话运营').click();
      await page.setViewportSize({ width: 360, height: 820 });
      const main = page.locator('main');
      const list = main.getByRole('complementary', { name: '会话列表' });
      const buttons = list.getByRole('button', { name: /打开会话 · / });
      const button = (name: string) => main.getByRole('button', { name, exact: true });
      const more = button('加载更多会话');
      const last = button('打开会话 · 82');
      const refresh = button('刷新会话列表');
      const firstCount = operations ? 1 : 20;
      await expect(buttons).toHaveCount(firstCount);
      await more.click();
      await expect(buttons).toHaveCount(operations ? 2 : 22);
      await expect(operations ? last : button('打开会话 · 81')).toBeFocused({ timeout: 2300 });
      await more.press('Enter');
      await expect(more).toBeHidden();
      await expect(last).toBeFocused();
      await expect(last).toBeInViewport();
      await last.press('Enter');
      const back = button(operations ? '返回运营会话选择' : '返回会话列表');
      await expect(back).toBeVisible();
      const release = await holdRead(page, /\/im\/conversations$/);
      await back.click();
      await expect(list).toHaveAttribute('aria-busy', 'true');
      await expect(last).toBeFocused();
      await release();
      await expect(list).toHaveAttribute('aria-busy', 'false');
      await expect(buttons).toHaveCount(operations ? 2 : 22);
      await expect(last).toBeFocused();
      await expect(last).toBeInViewport();
      await expect(more).toBeHidden();
      await refresh.click();
      await expect(buttons).toHaveCount(firstCount);
      await expect(last).toBeHidden();
      await expect(more).toBeEnabled();
    }
  );
}

async function openDevelopmentIm(page: Page) {
  await login(page, '研发租户');
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  await platform(page);
  await openMenu(page, '/platform/im');
  await page.setViewportSize({ width: 360, height: 820 });
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  return button;
}

async function openTeamDetails(page: Page) {
  const button = await openDevelopmentIm(page);
  await button('加载更多会话').click();
  await button('打开会话 · 82').click();
  await button('会话详情').click();
  const dialog = page.getByRole('dialog', { name: '会话详情' });
  await expect(dialog).toBeVisible();
  return { dialog, button: (name: string) => dialog.getByRole('button', { name, exact: true }) };
}

test('会话详情逐页浏览队列和成员，加载中不能重复提交，新增和末页都有可见焦点', async ({ entryPage: page }) => {
  const { dialog, button } = await openTeamDetails(page);
  const queue = dialog.locator('.im-queue-row');
  const members = dialog.locator('.ant-collapse .ant-tag');
  for (const [name, rows, endpoint] of [
    ['队列输入', queue, /\/im\/conversations\/82\/dispatches$/],
    ['成员', members, /\/im\/conversations\/82\/members$/]
  ] as const) {
    await expect(rows).toHaveCount(20);
    const next = button('加载更多' + name);
    const release = await holdRead(page, endpoint);
    await next.click();
    await expect(next).toBeDisabled({ timeout: 2000 });
    await release();
    await expect(rows).toHaveCount(22);
    await expect(rows.nth(20)).toBeFocused();
    await expect(rows.nth(20)).toBeInViewport();
    await next.press('Enter');
    await expect(next).toBeHidden();
    await expect(rows).toHaveCount(22);
    await expect(rows.last()).toBeFocused();
    await expect(rows.last()).toBeInViewport();
  }
  await dialog.press('Escape');
  await expect(page.getByRole('button', { name: '会话详情', exact: true })).toBeFocused();
  await page.getByRole('button', { name: '刷新状态', exact: true }).click();
  await page.getByRole('button', { name: '会话详情', exact: true }).click();
  await expect(queue).toHaveCount(22);
  await expect(button('加载更多队列输入')).toBeHidden();
});

test('会话详情翻页中断可在抽屉内原位重试，慢响应不会抢走其他操作的焦点', async ({ entryPage: page }) => {
  const { dialog, button } = await openTeamDetails(page);
  const queue = dialog.locator('.im-queue-row');
  const members = dialog.locator('.ant-collapse .ant-tag');
  for (const [name, rows, endpoint] of [
    ['队列输入', queue, /\/im\/conversations\/82\/dispatches$/],
    ['成员', members, /\/im\/conversations\/82\/members$/]
  ] as const) {
    await expect(rows).toHaveCount(20);
    await interrupt(page, endpoint, 'send', 'GET');
    await button('加载更多' + name).press('Enter');
    const retry = button('重新加载' + name);
    await expect(retry).toBeFocused({ timeout: 2400 });
    await expect(dialog.getByRole('alert').first()).toBeVisible();
    await expect(rows).toHaveCount(20);
    const release = await holdRead(page, endpoint);
    await retry.click();
    await expect(retry).toBeDisabled();
    const other = button('管理会话成员');
    await other.focus();
    await release();
    await expect(rows).toHaveCount(22);
    await expect(other).toBeFocused();
    await expect(retry).toBeHidden();
  }
});

test('抽屉内处理历史和投递分页保留已有记录，失败原位重试，末页、刷新与关闭均留在当前区域', async ({
  entryPage: page
}) => {
  const { dialog, button } = await openTeamDetails(page);
  for (const [entry, region, label, endpoint, total] of [
    ['处理人历史', '处理历史', '处理历史', /\/im\/conversations\/82\/history$/, 25],
    ['投递状态', '投递记录', '投递', /\/im\/conversations\/82\/delivery-diagnostics$/, 22]
  ] as const) {
    await button(entry).click();
    const panel = dialog.getByRole('region', { name: region });
    const rows = panel.locator(label === '投递' ? '.im-queue-row' : 'p');
    const next = button('加载更多' + label);
    const close = button('关闭' + region);
    await expect(rows).toHaveCount(20);
    await interrupt(page, endpoint, 'send', 'GET');
    await next.press('Enter');
    const retry = button('重新加载' + label);
    await expect(retry).toBeFocused({ timeout: 2300 });
    await expect(panel.getByRole('alert')).toBeVisible();
    await expect(rows).toHaveCount(20);
    const release = await holdRead(page, endpoint);
    await retry.click();
    await expect(panel).toHaveAttribute('aria-busy', 'true');
    await release();
    await expect(rows).toHaveCount(total);
    await expect(rows.nth(20)).toBeFocused();
    await expect(rows.nth(20)).toBeInViewport();
    await next.press('Enter');
    await expect(next).toBeHidden();
    await expect(rows.last()).toBeFocused();
    await expect(rows.last()).toBeInViewport();
    if (label === '投递') {
      const refresh = button('刷新投递状态');
      await refresh.click();
      await expect(rows).toHaveCount(20);
      await expect(refresh).toBeFocused();
      await expect(next).toBeEnabled();
    }
    await close.press('Enter');
    await expect(panel).toBeHidden();
    await expect(button(entry)).toBeFocused();
  }
});

test('会话首页新建后返回保留本人可见的新会话与草稿，继续下一页不漏行也不重复', async ({ entryPage: page }) => {
  const button = await openDevelopmentIm(page);
  const list = page.getByRole('complementary', { name: '会话列表' });
  const choices = list.getByRole('button', { name: /^打开会话 · / });
  await expect(choices).toHaveCount(20);
  await button('新建会话').click();
  await choose(page, page.getByRole('combobox', { name: '渠道', exact: true }), '资料核对助手 · main');
  await button('创建会话').click();
  const compose = page.getByRole('textbox', { name: '消息', exact: true });
  await compose.fill('等待继续填写的资料');
  const title = await page.getByRole('heading', { name: /^会话 · \d+$/ }).innerText();
  const created = button('打开' + title);
  const back = button('返回会话列表');
  await back.click();
  await expect(list).toHaveAttribute('aria-busy', 'false');
  await expect(choices).toHaveCount(21);
  await expect(created).toBeFocused({ timeout: 2000 });
  await expect(created).toBeInViewport();
  await expect(button('打开会话 · 81')).toHaveCount(0);
  await created.click();
  await expect(compose).toHaveValue('等待继续填写的资料');
  await back.click();
  await expect(list).toHaveAttribute('aria-busy', 'false');
  await expect(created).toBeFocused();
  const more = button('加载更多会话');
  await more.click();
  await expect(button('打开会话 · 81')).toBeFocused();
  await expect(button('打开会话 · 82')).toHaveCount(1);
  await expect(created).toHaveCount(1);
  await expect(choices).toHaveCount(23);
  await more.click();
  await expect(more).toBeHidden();
  await created.click();
  await back.click();
  await expect(list).toHaveAttribute('aria-busy', 'false');
  await expect(created).toBeFocused();
  await expect(more).toBeHidden();
  await expect(choices).toHaveCount(23);
});

test('新建抽屉取消未提交的渠道，关闭时的慢读取不能阻塞再次新建，刷新与末页留在抽屉内', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/im');
  await page.setViewportSize({ width: 360, height: 820 });
  const open = page.getByRole('button', { name: '新建会话', exact: true });
  const dialog = page.getByRole('dialog', { name: '选择会话渠道' });
  const channel = dialog.getByRole('combobox', { name: '渠道', exact: true });
  const create = dialog.getByRole('button', { name: '创建会话', exact: true });
  const refresh = dialog.getByRole('button', { name: '刷新渠道选项' });
  const endpoint = /\/im\/channels\/native$/;
  const release = await holdRead(page, endpoint);
  await open.click();
  await expect(channel).toBeDisabled();
  await dialog.getByRole('button', { name: '关闭新建' }).click();
  await expect(dialog).toBeHidden();
  await expect(open).toBeEnabled({ timeout: 2100 });
  await expect(open).toBeFocused();
  await open.click();
  await choose(page, channel, '资料核对助手 · main');
  await expect(create).toBeEnabled();
  await release();
  await expect(create).toBeEnabled();
  await channel.press('Escape');
  await expect(dialog).toBeHidden();
  await open.click();
  await expect(channel).toBeEnabled();
  await expect(create).toBeDisabled();
  await interrupt(page, endpoint, 'send', 'GET');
  await refresh.click();
  await expect(dialog.getByRole('alert')).toContainText('网络异常');
  await expect(refresh).toBeFocused();
  await refresh.press('Enter');
  await expect(dialog.getByRole('alert')).toBeHidden();
  await expect(refresh).toBeFocused();
  const more = dialog.getByRole('button', { name: '加载更多渠道' });
  await more.click();
  await expect(more).toBeHidden();
  await expect(channel).toBeFocused();
  await choose(page, channel, '资料核对助手 · main');
  await expect(create).toBeEnabled();
});

test('新建会话提交后关闭抽屉仍处理原回执，返回后不会重复创建', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/im');
  await page.setViewportSize({ width: 360, height: 820 });
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  const choices = page.getByRole('button', { name: /^打开会话 · / });
  await expect(choices).toHaveCount(2);
  await button('新建会话').click();
  await choose(page, page.getByRole('combobox', { name: '渠道', exact: true }), '资料核对助手 · main');
  const release = await holdRequest(page, /\/im\/conversations$/, 'POST');
  await button('创建会话').click();
  await expect(button('创建会话')).toBeDisabled();
  await button('关闭新建').click();
  await expect(button('新建会话')).toBeDisabled();
  await release();
  await expect(page.getByRole('textbox', { name: '消息', exact: true })).toBeVisible();
  await button('返回会话列表').click();
  await expect(choices).toHaveCount(3);
  await expect(button('新建会话')).toBeEnabled();
});
