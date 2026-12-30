import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';
import { interrupt } from './mockTransport';

async function room(page: Page, id = '61') {
  await openMenu(page, '/platform/im');
  const main = page.locator('main');
  const btn = (name: string) => main.getByRole('button', { name, exact: true });
  const pick = (name: string, value: string) => choose(page, main.getByRole('combobox', { name, exact: true }), value);
  const drawer = page.getByRole('dialog').last();
  const input = main.getByRole('textbox', { name: '消息', exact: true });
  const entries = main.locator('article.im-message');
  if (id) {
    await btn('打开会话 · ' + id).click();
    await expect(input).toBeVisible();
    await expect(entries.last()).toBeVisible();
  }
  return { main, btn, pick, drawer, input, entries };
}

test('新建会话取消、选择原生渠道、公开输入、私密回答与会话草稿', async ({ consolePage: page }) => {
  const { main, btn, pick, drawer, input, entries } = await room(page, '');
  await btn('新建会话').click();
  await drawer.getByText('关闭新建').click();
  await expect(drawer).toBeHidden();
  await btn('新建会话').click();
  await expect(drawer.getByRole('button', { name: '创建会话' })).toBeDisabled();
  await drawer.getByRole('button', { name: '刷新渠道选项' }).click();
  await drawer.getByText('加载更多渠道').click();
  await expect(drawer.getByText('加载更多渠道')).toBeHidden();
  await choose(page, drawer.getByRole('combobox', { name: '渠道' }), '资料核对助手 · main');
  await drawer.getByText('创建会话').click();
  await expect(drawer).toBeHidden();
  await pick('可见范围', '会话成员可见');
  await input.fill('检查这些资料');
  await input.press('Control+Enter');
  await expect(entries.first()).toContainText('会话公开');
  await expect(entries.last()).toContainText('已收到你的问题');
  await expect(entries.last()).toContainText('收件人私密');
  await input.fill('未发送草稿');
  await btn('打开会话 · 61').click();
  await expect(input).toHaveValue('');
  await main
    .getByRole('button', { name: /打开会话 · / })
    .first()
    .click();
  await expect(input).toHaveValue('未发送草稿');
  await btn('返回会话列表').click();
  await expect(main.getByText('今天想完成什么？')).toBeVisible();
});

test('历史翻页、引用抽屉、两次评价与消息诊断', async ({ consolePage: page }) => {
  const { main, btn, drawer, entries } = await room(page);
  await expect(entries).toHaveCount(20);
  // A pointer click first scrolls this control into the auto-load zone. Use the
  // keyboard here to exercise the button before the timeline replaces it.
  await btn('加载更早消息').press('Enter');
  await expect(entries).toHaveCount(22);
  await expect(main.getByText('已到最早可见消息')).toBeVisible();
  await expect(btn('加载更早消息')).toHaveCount(0);
  await expect(entries.first()).toContainText('请帮我核对本周的资料');
  await main.getByRole('button', { name: /查看引用/ }).click();
  await expect(drawer).toContainText('资料提交清单');
  await drawer.getByText('关闭引用').click();
  await expect(drawer).toBeHidden();
  await btn('评价回答').last().click();
  await drawer.getByText('提交评价').click();
  await expect(drawer).toContainText('满意 · 有帮助 · 修订 1');
  await choose(page, drawer.getByRole('combobox', { name: '评价', exact: true }), '不满意');
  await choose(page, drawer.getByRole('combobox', { name: '评价原因' }), '不准确');
  await drawer.getByText('提交评价').click();
  await expect(drawer).toContainText('不满意 · 不准确 · 修订 2');
  await interrupt(page, /\/im\/messages\/\d+\/feedback$/, 'send', 'GET');
  await drawer.getByText('加载更多评价').click();
  const retry = drawer.getByRole('button', { name: '重新加载评价' });
  await expect(retry).toBeFocused();
  await expect(drawer.getByText(/不满意 · 不准确 · 修订 2/)).toHaveCount(1);
  await retry.press('Enter');
  await expect(drawer.getByText(/不满意 · 不准确 · 修订 2/)).toBeFocused();
  await expect(drawer.getByText('加载更多评价')).toBeHidden();
  await expect(drawer.getByText(/不满意 · 不准确 · 修订 2/)).toHaveCount(1);
  await drawer.getByText('关闭消息详情').click();
  await expect(drawer).toBeHidden();
  await btn('消息诊断').last().click();
  await drawer.getByText('刷新消息诊断').click();
  await expect(drawer).toContainText('360');
  await drawer.getByText('关闭消息详情').click();
  await expect(drawer).toBeHidden();
});

test('消息记录滚到顶部自动补齐历史，回到最新再上翻不重复加载', async ({ consolePage: page }) => {
  const { main, btn, entries } = await room(page);
  const timeline = main.getByRole('region', { name: '消息记录' });
  await expect(entries).toHaveCount(20);
  await expect(entries.last()).toBeInViewport();
  await timeline.press('Home');
  await expect(entries).toHaveCount(22);
  await expect(timeline.getByText('已到最早可见消息')).toBeVisible();
  await expect(btn('加载更早消息')).toHaveCount(0);
  await btn('回到最新消息 ↓').click();
  await expect(entries.last()).toBeInViewport();
  await timeline.press('Home');
  await expect(entries.first()).toBeInViewport();
  await expect(entries).toHaveCount(22);
  await expect(entries.first()).toContainText('请帮我核对本周的资料');
});

test('回复取消、发送后取消调度，刷新核对取消状态', async ({ consolePage: page }) => {
  const { btn, input, main } = await room(page);
  await btn('回复此消息').last().click();
  await btn('取消回复').click();
  await btn('回复此消息').last().click();
  await input.fill('请稍后再核对');
  await btn('会话详情').click();
  await btn('发送').click();
  await btn('取消此输入').click();
  await expect(main).toContainText('已取消');
  await btn('刷新状态').click();
  await expect(btn('取消此输入')).toHaveCount(0);
  await btn('收起会话详情').click();
  await expect(main.locator('article').last()).toContainText('请稍后再核对');
});

test('附件草稿可放弃、重新上传，发送后在新标签页预览本地内容', async ({ consolePage: page }) => {
  const { main, btn } = await room(page);
  const upload = async () => {
    const dialog = page.waitForEvent('filechooser');
    await btn('添加附件').click();
    await (
      await dialog
    ).setFiles({ name: '核对资料.txt', mimeType: 'text/plain', buffer: Buffer.from('演示附件内容') });
  };
  await upload();
  await btn('放弃附件 核对资料.txt').click();
  await expect(main).not.toContainText('核对资料.txt');
  await expect(btn('发送')).toBeDisabled();
  await upload();
  await btn('发送').click();
  await btn('预览附件 核对资料.txt').click();
  const popup = page.context().waitForEvent('page');
  await main.getByRole('link', { name: '打开授权附件 核对资料.txt' }).click();
  const preview = await popup;
  await expect(preview.locator('pre')).toHaveText('演示附件内容');
  await preview.close();
});

test('管理成员、请求人工、认领、转交、重新转回和恢复自动处理', async ({ consolePage: page }) => {
  const { btn, main } = await room(page);
  const selectPerson = (field: string, name: string, id: string) =>
    choose(page, main.getByRole('combobox', { name: field, exact: true }), name + ' · ' + id, name);
  await btn('会话详情').click();
  await btn('管理会话成员').click();
  await selectPerson('候选成员', '王珊', '1003');
  await btn('绑定成员').click();
  await expect(main.locator('.ant-tag').filter({ hasText: '王珊' })).toBeVisible();
  await btn('管理会话成员').click();
  await btn('移除 王珊').click();
  await expect(main.locator('.ant-tag').filter({ hasText: '王珊' })).toContainText('已移除');
  await btn('管理会话成员').click();
  await expect(btn('移除 王珊')).toHaveCount(0);
  await btn('关闭成员管理').click();
  await btn('请求人工处理').click();
  await btn('认领会话').click();
  await selectPerson('转交处理人', '周宁', '1002');
  await btn('确认转交').click();
  await expect(btn('发送人工回复')).toHaveCount(0);
  await selectPerson('转交处理人', '常飞', '1001');
  await btn('确认转交').click();
  await btn('处理人历史').click();
  await expect(main).toContainText('HUMAN_TRANSFERRED');
  await btn('恢复 Agent 处理').click();
  await expect(btn('请求人工处理')).toBeVisible();
  await expect(btn('发送人工回复')).toHaveCount(0);
});

test('投递重试、人工回复、发布暂存消息，运营概览复核投递', async ({ consolePage: page }) => {
  const { btn, main, pick, entries } = await room(page, '62');
  await btn('会话详情').click();
  await btn('投递状态').click();
  await btn('重试投递').click();
  await expect(main).toContainText('尝试 2 次');
  await btn('刷新投递状态').click();
  await expect(btn('重试投递')).toHaveCount(0);
  await btn('关闭投递记录').click();
  await main.getByRole('button', { name: /发布暂存消息/ }).click();
  await expect(main).not.toContainText('暂存，未发布');
  await pick('回复输入', '周宁 · 输入 667 · 处理完成');
  await main.getByLabel('人工回复正文').fill('已确认，感谢反馈。');
  await btn('发送人工回复').click();
  await expect(entries.last()).toContainText('已确认，感谢反馈。');
  await main.locator('.agent-workspace-subnav').getByText('会话运营').click();
  await btn('打开会话 · 62').click();
  await btn('所选会话运营概览').click();
  await expect(main).toContainText('Agent 执行总数 3');
  await btn('刷新运营概览').click();
  await expect(main).toContainText('接收方已接受');
  await btn('关闭运营概览').click();
  await btn('返回运营会话选择').click();
  await expect(btn('打开会话 · 62')).toBeVisible();
});

for (const decision of ['批准', '拒绝']) {
  test('审批预览关闭、重新发现、' + decision + '后状态与回答联动', async ({ consolePage: page }) => {
    const { main, btn, drawer, entries } = await room(page, '62');
    const inspect = entries.filter({ hasText: '登记复核待办前需要审批' }).getByRole('button', { name: '消息诊断' });
    await inspect.click();
    await expect(drawer).toContainText('task.create v1 · 等待审批');
    await drawer.getByText('关闭消息详情').click();
    await expect(inspect).toBeFocused();
    await btn('会话详情').click();
    await btn('审批事项').click();
    const preview = main.getByRole('button', { name: /查看审批 ·/ });
    await preview.click();
    await expect(drawer).toContainText('复核资料清单');
    await drawer.getByText('关闭审批预览').click();
    await btn('发现待处理审批').click();
    await preview.click();
    const submit = drawer.getByRole('button', { name: decision });
    await expect(submit).toBeDisabled();
    await drawer.getByLabel('审批理由').fill('已核对本次演示输入');
    await submit.click();
    await expect(drawer).toBeHidden();
    await expect(main).toContainText(decision === '批准' ? '已在演示会话中登记待办' : '没有登记待办');
    await expect(preview).toBeDisabled();
    await btn('关闭审批列表').click();
    await expect(preview).toHaveCount(0);
    await inspect.click();
    await expect(drawer).toContainText('task.create v1 · ' + (decision === '批准' ? '执行成功' : '已拒绝'));
    await expect(drawer).not.toContainText('等待审批');
    await page.keyboard.press('Escape');
    await expect(inspect).toBeFocused();
  });
}

test('快捷键帮助、会话上下切换与首尾选择，聚焦输入、换行、快捷发送只影响当前会话', async ({ consolePage: page }) => {
  const { btn, entries, input } = await room(page);
  const help = btn('快捷键说明');
  await help.click();
  await expect(help).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByText('会话快捷键', { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(help).toHaveAttribute('aria-expanded', 'false');
  await expect(help).toBeFocused();
  await input.fill('只在第一条会话');
  const first = btn('打开会话 · 61');
  const last = btn('打开会话 · 62');
  await first.press('ArrowDown');
  await expect(last).toBeFocused();
  await expect(input).toHaveValue('');
  await last.press('ArrowUp');
  await expect(first).toBeFocused();
  await expect(input).toHaveValue('只在第一条会话');
  await first.press('End');
  await expect(last).toBeFocused();
  await last.press('Home');
  await expect(first).toBeFocused();
  await first.press('Alt+m');
  await expect(input).toBeFocused();
  await input.press('End');
  await input.press('Enter');
  await expect(input).toHaveValue('只在第一条会话\n');
  await input.pressSequentially('review');
  await input.press('Control+Enter');
  await expect(input).toHaveValue('');
  await expect(entries.filter({ hasText: '只在第一条会话' })).toHaveCount(1);
  await last.click();
  await expect(input).toHaveValue('');
  await expect(entries.filter({ hasText: '只在第一条会话' })).toHaveCount(0);
});

test('等待审批可直达处理状态，展开成员和处理历史，读完审批末页关闭详情', async ({ consolePage: page }) => {
  const { main, btn } = await room(page, '62');
  await btn('查看处理状态').click();
  const members = main.getByRole('button', { name: /当前成员/ });
  await expect(members).toHaveAttribute('aria-expanded', 'true');
  await members.click();
  await expect(members).toHaveAttribute('aria-expanded', 'false');
  await members.click();
  await expect(members).toHaveAttribute('aria-expanded', 'true');
  await btn('处理人历史').click();
  await expect(btn('关闭处理历史')).toBeVisible();
  await btn('关闭处理历史').click();
  await expect(btn('处理人历史')).toBeVisible();
  await btn('审批事项').click();
  const preview = main.getByRole('button', { name: /查看审批 ·/ });
  await expect(preview).toHaveCount(1);
  await interrupt(page, /\/im\/conversations\/62\/actions$/, 'send', 'GET');
  await btn('加载更多审批').click();
  await expect(btn('重新加载审批')).toBeFocused();
  await expect(preview).toBeEnabled();
  await btn('重新加载审批').press('Enter');
  await expect(
    main.getByRole('listitem').filter({ has: page.getByRole('button', { name: /查看审批 ·/ }) })
  ).toBeFocused();
  await expect(btn('加载更多审批')).toBeHidden();
  await expect(preview).toHaveCount(1);
  await btn('关闭审批列表').click();
  await btn('收起会话详情').click();
  await expect(members).toBeHidden();
  await expect(btn('查看处理状态')).toBeFocused();
});

test('人工回复附件可以放弃再上传，发送后可预览，重新进入仍保留附件和正文', async ({ consolePage: page }) => {
  const { main, btn, pick, entries } = await room(page, '62');
  await btn('会话详情').click();
  await pick('回复输入', '周宁 · 输入 667 · 处理完成');
  const submit = btn('发送人工回复');
  const upload = async () => {
    const selecting = page.waitForEvent('filechooser');
    await btn('添加回复附件').click();
    await (
      await selecting
    ).setFiles({ name: '回复说明.txt', mimeType: 'text/plain', buffer: Buffer.from('核对结果已补齐') });
    await expect(btn('放弃附件')).toBeEnabled();
  };
  await upload();
  await expect(submit).toBeEnabled();
  await btn('放弃附件').click();
  await expect(submit).toBeDisabled();
  await expect(main).not.toContainText('回复说明.txt');
  await upload();
  const text = main.getByLabel('人工回复正文');
  await text.fill('详情参见说明');
  await submit.click();
  await expect(entries.last()).toContainText('详情参见说明');
  await expect(text).toHaveValue('');
  await expect(btn('放弃附件')).toBeHidden();
  await btn('收起会话详情').click();
  await btn('打开会话 · 61').click();
  await expect(entries.filter({ hasText: '详情参见说明' })).toHaveCount(0);
  await btn('打开会话 · 62').click();
  await expect(entries.last()).toContainText('详情参见说明');
  await btn('预览附件 回复说明.txt').click();
  const popup = page.context().waitForEvent('page');
  await main.getByRole('link', { name: '打开授权附件 回复说明.txt' }).click();
  const file = await popup;
  await expect(file.locator('pre')).toHaveText('核对结果已补齐');
  await file.close();
});

test('消息可见范围说明与原始状态码可展开收起，诊断工具翻页、刷新和切换消息互不串页', async ({ consolePage: page }) => {
  const { main, btn, drawer, input } = await room(page);
  await page.setViewportSize({ width: 390, height: 844 });
  const draft = '待发送的资料核对说明';
  await input.fill(draft);
  const help = main.getByText('谁可以看到消息？', { exact: true });
  const hint = main.getByText(/公开仅改变这条输入的可见范围/);
  await help.press('Enter');
  await expect(hint).toBeVisible();
  await expect(help).toBeFocused();
  await help.press('Space');
  await expect(hint).toBeHidden();
  await expect(input).toHaveValue(draft);
  const trigger = btn('消息诊断').last();
  await trigger.click();
  const codes = drawer.getByText('查看原始状态码', { exact: true });
  const state = drawer.getByText('执行关联：ASSOCIATED', { exact: true });
  await expect(state).toBeHidden();
  await codes.click();
  await expect(state).toBeVisible();
  await expect(drawer.getByText('运行：SUCCEEDED')).toBeVisible();
  await codes.press('Enter');
  await expect(state).toBeHidden();
  const more = drawer.getByRole('button', { name: '加载更多工具调用' });
  const tools = drawer.getByText(/document\.lookup v1 · 执行成功/);
  await expect(tools).toHaveCount(20);
  await interrupt(page, /\/im\/messages\/\d+\/diagnostics$/, 'send', 'GET');
  await more.click();
  const retry = drawer.getByRole('button', { name: '重新加载工具调用' });
  await expect(retry).toBeFocused({ timeout: 3000 });
  await expect(tools).toHaveCount(20);
  await retry.press('Enter');
  await expect(tools).toHaveCount(22);
  await expect(more).toBeHidden();
  await expect(tools.nth(20)).toBeFocused();
  await expect(tools.nth(20)).toBeInViewport();
  const refresh = drawer.getByRole('button', { name: '刷新消息诊断' });
  await refresh.click();
  await expect(refresh).toBeFocused();
  await expect(tools).toHaveCount(20);
  await more.press('Enter');
  await expect(tools).toHaveCount(22);
  await expect(tools.nth(20)).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  await btn('消息诊断').first().click();
  await expect(codes).toBeVisible();
  await expect(state).toBeHidden();
  await expect(tools).toHaveCount(0);
  await expect(more).toBeHidden();
  await drawer.getByText('关闭消息详情').click();
  await expect(input).toHaveValue(draft);
});
