import { expect, type Locator, type Page } from '@playwright/test';
import { test, openMenu, choose, selectMenu, switchTenant } from './console';
import { holdRead, interrupt } from './mockTransport';

async function clearRunFilters(main: Locator) {
  const states = main.getByRole('combobox', { name: '运行状态' });
  await states.click();
  for (let i = 0; i < 4; i++) await states.press('Backspace');
  await states.press('Escape');
  return states;
}
async function agents(page: Page, tab = '运行调试') {
  if ((page.viewportSize()?.width ?? 1200) < 768) {
    await page.getByRole('button', { name: '打开导航' }).click();
    await page.getByRole('textbox', { name: '搜索导航' }).fill('Agent');
    await page.getByRole('menuitem', { name: `Agent 控制台 · ${tab}`, exact: true }).click();
  } else {
    await openMenu(page, '/platform/agents');
  }
  const main = page.locator('main');
  const drawer = page.getByRole('dialog').last();
  const area = (label: string) => main.getByRole('tab', { name: label }).click();
  await area(tab);
  const action = (name: string) => drawer.getByRole('button', { name, exact: true });
  const rows = main.locator('tr[data-row-key]:visible');
  const runs = rows.filter({ hasText: 'trace-' });
  const threads = rows.filter({ hasText: '继续对话' });
  return { main, drawer, area, action, rows, runs, threads };
}

test('发起运行自动选择首个可用别名，运行中显示进度，成功后可以继续发送', async ({ consolePage: page }) => {
  const { main, drawer, action } = await agents(page);
  await main.getByText('发起 Agent Run').click();
  await expect(drawer).toContainText('main');
  await drawer.getByLabel('用户消息').fill('核对本周提交的资料');
  await action('提交运行').click();
  await expect(action('取消运行')).toBeVisible();
  await expect(drawer).not.toContainText('此会话已无法继续');
  await expect(drawer).toContainText('本次输入：核对本周提交的资料');
  await drawer.locator('#agent-conversation-input').fill('还有哪些缺漏');
  await action('继续对话').click();
  await expect(drawer).toContainText('本次输入：还有哪些缺漏');
  const composer = drawer.locator('#agent-conversation-input');
  await expect(composer).toBeFocused();
});

test('运行状态多选、会话与运行分别加载下一页，取消后保留可查记录', async ({ consolePage: page }) => {
  const { main, threads, runs } = await agents(page);
  await expect(threads).toHaveCount(50);
  await expect(runs).toHaveCount(4);
  await main.getByText('加载更多会话').click();
  await expect(threads).toHaveCount(58);
  await expect(main.getByRole('button', { name: '加载更多会话' })).toBeDisabled();
  const current = runs.filter({ hasText: '运行中' });
  const trace = await current.getByText(/^trace-/).innerText();
  await current.getByText('取消').click();
  await expect(runs).toHaveCount(3);
  const states = await clearRunFilters(main);
  await expect(runs).toHaveCount(50);
  await expect(runs.filter({ hasText: trace })).toContainText('已取消');
  await main.getByText('加载更多运行').click();
  await expect(runs).toHaveCount(69);
  await expect(main.getByRole('button', { name: '加载更多运行' })).toBeDisabled();
  await expect(threads).toHaveCount(58);
  await states.click();
  await page.locator('.ant-select-dropdown:visible').getByTitle('失败', { exact: true }).click();
  await states.press('Escape');
  await expect(runs).toHaveCount(4);
  await expect(runs.filter({ hasText: '失败' })).toHaveCount(4);
});

test('查看更早消息、重放并对比、取消分叉、用新消息分叉后关闭双层抽屉', async ({ consolePage: page }) => {
  const { threads, drawer, action } = await agents(page);
  await threads.nth(4).getByText('继续对话').click();
  await expect(drawer).toContainText('第 3 轮已核对');
  await expect(drawer).not.toContainText('第 1 轮已核对');
  await action('加载更早消息').click();
  await expect(drawer).toContainText('第 1 轮已核对');
  const trace = drawer.getByRole('button', { name: /查看运行轨迹 \d+/ }).first();
  const source = (await trace.getAttribute('aria-label'))!.split(' ').at(-1);
  await trace.click();
  await expect(drawer).toContainText('已接受结果');
  await action('重放此 Run').click();
  await expect(drawer).toContainText('REPLAY');
  await drawer.getByText('对比', { exact: true }).click();
  await expect(drawer).toContainText('原运行状态');
  await action('修改输入后分叉').click();
  await drawer.getByLabel('分叉运行输入').fill('取消这次分叉');
  await action('取消').click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(drawer).toContainText('REPLAY');
  await expect(drawer).not.toContainText('FORK');
  await action('修改输入后分叉').click();
  await drawer.getByLabel('分叉运行输入').fill('生成新版清单');
  await action('创建分叉 Run').click();
  await expect(drawer).toContainText('FORK');
  await page.keyboard.press('Escape');
  await expect(drawer).toContainText('Agent 对话');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await openMenu(page, '/platform/async-jobs');
  const jobs = page.locator('main tr[data-row-key]').filter({ hasText: 'agent_run' });
  await expect(jobs).toHaveCount(2);
  for (const job of await jobs.all()) {
    await job.getByRole('button', { name: '查看' }).click();
    await expect(drawer).toContainText('"source": "AGENT_DEBUG_REPLAY"');
    await expect(drawer).toContainText('"sourceRunId": "' + source + '"');
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
  }
});

test('审批刷新与关闭，批准和拒绝分别推进运行，资源停用影响随之变化', async ({ consolePage: page }) => {
  const { main, drawer, action, area, rows, runs } = await agents(page, '资源与版本');
  const check = async (count: number) => {
    await expect(main.getByRole('combobox', { name: '资源归属' })).toBeVisible();
    await expect(main).toContainText('本页 1 条');
    if (!(await rows.filter({ hasText: 'document-reviewer' }).count())) {
      await choose(page, main.getByRole('combobox', { name: '资源归属' }), '应用共享');
    }
    await rows.filter({ hasText: 'document-reviewer' }).getByText('检查停用').click();
    await expect(drawer).toContainText('可见在途运行 ' + count);
    await action('重新检查影响').click();
    await expect(drawer).toContainText('可见在途运行 ' + count);
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
  };
  await check(4);
  await area('审批');
  for (const [verb, result, reason] of [
    ['批准', 'APPROVED', '已核验审批内容'],
    ['拒绝', 'REJECTED', '请补充审批材料']
  ]) {
    await rows.filter({ hasText: 'PENDING' }).first().getByText('查看并审批').click();
    await expect(drawer).toContainText('确认资料清单');
    await expect(action(verb + '执行')).toBeDisabled();
    await action('刷新审批').click();
    await drawer.locator('#agent-approval-reason').fill(reason);
    await action(verb + '执行').click();
    await expect(drawer).toContainText(verb + ' · SYS_USER');
    await expect(drawer).toContainText(reason);
    await expect(action('批准执行')).toBeDisabled();
    await expect(action('拒绝执行')).toBeDisabled();
    await action('关闭审批').click();
    await expect(drawer).toBeHidden();
    await expect(rows.filter({ hasText: result })).toHaveCount(1);
  }
  await area('运行调试');
  await expect(runs).toHaveCount(2);
  await area('资源与版本');
  await check(2);
});

test('租户策略限额、取消修改、版本历史和停用执行约束', async ({ consolePage: page }) => {
  const { main, drawer, action, area, rows } = await agents(page, '策略与用量');
  const tenant = rows.filter({ hasText: 'TENANT' });
  await main.getByText('新建策略', { exact: true }).click();
  await action('下一步').click();
  await drawer.locator('#maxToolCalls').fill('0');
  await action('完成').click();
  await expect(drawer).toContainText('请输入正整数');
  await expect(drawer.locator('#maxToolCalls')).toBeFocused();
  await drawer.locator('#maxToolCalls').fill('9');
  const tokens = drawer.getByLabel('最大输入 Token');
  for (const invalid of ['0', '1.5']) {
    await tokens.fill(invalid);
    await action('完成').click();
    await expect(tokens).toBeFocused();
    await expect(drawer.locator('#maxToolCalls')).toHaveValue('9');
    await expect(tenant).toHaveCount(0);
  }
  await tokens.fill('0016000');
  await action('完成').click();
  await expect(tenant).toContainText('9');
  await tenant.getByText('编辑').click();
  await action('下一步').click();
  await drawer.locator('#maxToolCalls').fill('5');
  await action('上一步').click();
  await action('取消').click();
  await expect(tenant).toContainText('9');
  await tenant.getByText('编辑').click();
  await action('下一步').click();
  await expect(drawer.locator('#maxToolCalls')).toHaveValue('9');
  await expect(tokens).toHaveValue('16000');
  await drawer.getByRole('switch').click();
  await action('完成').click();
  await expect(tenant).toContainText('停用');
  const history = tenant.getByRole('button', { name: '版本历史' });
  await history.click();
  const current = drawer.getByRole('button', { name: '查看版本 2' });
  const retired = drawer.getByRole('button', { name: '查看版本 1' });
  await expect(current).toContainText('当前生效');
  await expect(retired).toContainText('已退役');
  await expect(retired).not.toContainText('当前生效');
  const publish = drawer.getByRole('button', { name: '发布新策略版本' });
  await expect(publish).toBeDisabled();
  await expect(drawer).toContainText('策略由治理编辑器保存时即时发布');
  await retired.click();
  await expect(drawer).toContainText('历史版本不能重新激活');
  await expect(publish).toBeDisabled();
  for (const version of [1, 2]) {
    await drawer.getByRole('checkbox', { name: '选择版本 ' + version + ' 参与比较' }).check();
  }
  await drawer.getByRole('button', { name: '比较所选版本' }).click();
  const diff = drawer.getByRole('region', { name: '版本差异' });
  await expect(diff.locator('tr[data-row-key] td')).toHaveText(['允许执行', '是', '否']);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(history).toBeFocused();
  await area('运行调试');
  await main.getByText('发起 Agent Run').click();
  await drawer.getByLabel('用户消息').fill('核对策略效果');
  await action('提交运行').click();
  await expect(drawer).toContainText('执行失败');
  await expect(drawer).toContainText('运行未能完成：AGENT_EXECUTION_DISABLED');
  await expect(drawer.getByText('核对策略效果', { exact: true })).toHaveCount(1);
  await expect(drawer).not.toContainText('本次输入：');
  await drawer.getByText('查看完整运行轨迹').click();
  await expect(drawer).toContainText('事件列表暂不可见');
  await expect(drawer).not.toContainText('MODEL_TURN_ACCEPTED');
  await page.keyboard.press('Escape');
  await expect(drawer).toContainText('运行未能完成');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await openMenu(page, '/platform/async-jobs');
  const job = main.locator('tr[data-row-key]').filter({ hasText: 'agent_run' });
  await expect(job).toContainText('失败');
  await job.getByRole('button', { name: '查看' }).click();
  await expect(drawer).toContainText('AGENT_EXECUTION_DISABLED');
  await expect(drawer).toContainText('"runStatus": "FAILED"');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();

  await openMenu(page, '/platform/agents');
  await area('策略与用量');
  await tenant.getByText('编辑').click();
  await action('下一步').click();
  await drawer.getByRole('switch').click();
  await action('完成').click();
  await expect(tenant).toContainText('启用');
  await area('运行调试');
  await rows.filter({ hasText: '继续对话' }).first().getByText('继续对话').click();
  await expect(drawer).toContainText('AGENT_EXECUTION_DISABLED');
  await drawer.getByText('查看完整运行轨迹').click();
  await expect(drawer).toContainText('RUN_FAILED');
  await expect(drawer).not.toContainText('MODEL_TURN_ACCEPTED');
  await page.keyboard.press('Escape');
  await expect(drawer).toContainText('核对策略效果');
  await drawer.locator('#agent-conversation-input').fill('恢复后再次确认');
  await action('继续对话').click();
  await expect(drawer).toContainText('本次输入：恢复后再次确认');
  await expect(drawer).toContainText('AGENT_EXECUTION_DISABLED');
});

test('对话中取消新运行，任务中心可继续打开终态详情，步骤与执行结果均能读取', async ({ consolePage: page }) => {
  const { main, drawer, action } = await agents(page);
  await main.getByText('发起 Agent Run').click();
  await drawer.getByLabel('用户消息').fill('核对取消任务的结果');
  await action('提交运行').click();
  await action('取消运行').click();
  await expect(action('取消运行')).toBeHidden();
  await expect(drawer).toContainText('已取消');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await openMenu(page, '/platform/async-jobs');
  const job = main.locator('tr[data-row-key]').filter({ hasText: 'agent_run' });
  await expect(job).toContainText('已取消');
  await expect(job.getByRole('button', { name: '取消', exact: true })).toHaveCount(0);
  await job.getByRole('button', { name: '查看' }).click();
  const detail = page.getByRole('dialog', { name: '任务详情' });
  await expect(detail).toContainText('已取消');
  await expect(detail).toContainText('"runStatus": "CANCELLED"');
  await expect(detail).toContainText('THREAD');
  await expect(detail).toContainText('"source": "AGENT_RUNTIME_API"');
  await expect(detail).toContainText('AGENT_RUN /');
  await expect(detail).toContainText('执行任务');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(job.getByRole('button', { name: '查看' })).toBeFocused();
});

test('高级消息切换保留两份草稿、字段校验和删除，刷新对话与模型调用后回到最终回答', async ({ consolePage: page }) => {
  const { main, drawer, action } = await agents(page);
  await main.getByText('发起 Agent Run').click();
  const plain = drawer.getByLabel('用户消息', { exact: true });
  await plain.fill('打开前的消息');
  const more = drawer.getByText('高级：完整 JSON 消息', { exact: true });
  await more.click();
  const field = (part: string) => drawer.getByLabel('用户消息 JSON' + part, { exact: true });
  await expect(field('键 1')).toHaveValue('text');
  await expect(field('值 1')).toHaveValue('打开前的消息');
  await plain.fill('同步修改');
  await expect(field('值 1')).toHaveValue('同步修改');
  await field('值 1').fill('清点表格的缺漏');
  await expect(plain).toBeDisabled();
  await more.click();
  await expect(plain).toBeEnabled();
  await plain.fill('独立文本草稿');
  await more.click();
  await expect(field('值 1')).toHaveValue('清点表格的缺漏');
  await action('新增字段').click();
  await field('键 2').fill('text');
  await field('值 2').fill('重复的内容');
  await action('提交运行').click();
  await expect(drawer).toContainText('配置 key 不能重复');
  await field('键 2').fill('scope');
  await action('删除用户消息 JSON 2').click();
  await expect(field('键 2')).toHaveCount(0);
  await action('提交运行').click();
  await expect(drawer).toContainText('本次输入：清点表格的缺漏');
  await expect(drawer).not.toContainText('独立文本草稿');
  const skip = drawer.getByRole('link', { name: '跳到输入框' });
  await skip.focus();
  await expect(skip).toBeInViewport();
  await skip.press('Enter');
  const next = drawer.locator('#agent-conversation-input');
  await expect(next).toBeFocused();
  await next.fill('尚未提交的追问');
  await action('刷新对话').click();
  await expect(next).toHaveValue('尚未提交的追问');
  await drawer.getByText('查看完整运行轨迹').click();
  await expect(drawer).toContainText('已接受结果');
  await expect(drawer).toContainText('模型调用 · 1');
  await action('刷新模型调用').click();
  await expect(drawer).toContainText('模型调用 · 1');
  await action('查看会话与最终回答').click();
  await expect(page.getByRole('dialog', { name: 'Agent Run 详情' })).toBeHidden();
  await expect(drawer).toContainText('本次输入：清点表格的缺漏');
  await expect(next).toHaveValue('尚未提交的追问');
  const id = (await drawer.getByRole('button', { name: /^查看运行轨迹 / }).getAttribute('aria-label'))!
    .split(' ')
    .at(-1);
  await next.fill('');
  await action('关闭').first().click();
  await expect(drawer).toBeHidden();
  const run = main.locator('tr[data-row-key]').filter({ hasText: 'trace-' + id });
  await expect(run).toHaveCount(0);
  await clearRunFilters(main);
  await expect(run).toContainText('成功');
  await expect(run.getByRole('button', { name: '取消' })).toBeDisabled();
});

test('加载两页会话和运行后发起新运行，成功时两张表保留历史行和当前筛选', async ({ consolePage: page }) => {
  const { main, threads, runs, drawer, action } = await agents(page);
  await clearRunFilters(main);
  await main.getByText('加载更多会话').click();
  await expect(threads).toHaveCount(58);
  await main.getByText('加载更多运行').click();
  await expect(runs).toHaveCount(69);
  const oldest = await runs
    .last()
    .getByText(/^trace-/)
    .innerText();
  await main.getByText('发起 Agent Run').click();
  await drawer.getByLabel('用户消息').fill('核对已翻页的会话');
  await action('提交运行').click();
  await expect(drawer).toContainText('本次输入：核对已翻页的会话');
  await expect(drawer.locator(':focus')).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(main.getByRole('button', { name: '发起 Agent Run' })).toBeFocused();
  await expect(runs).toHaveCount(70);
  await expect(runs.last()).toContainText(oldest);
  await expect(runs.first()).toContainText('成功');
  await expect(threads).toHaveCount(59);
  await expect(main.getByRole('button', { name: '加载更多运行' })).toBeDisabled();
  await expect(main.getByRole('button', { name: '加载更多会话' })).toBeDisabled();
});

test('长会话键盘跳转到最新消息，刷新和打开运行轨迹不重复记录，关闭回到原入口', async ({ consolePage: page }) => {
  const { threads, drawer, action } = await agents(page);
  const opener = threads.nth(4).getByRole('button', { name: '继续对话' });
  await opener.click();
  const history = drawer.getByRole('region', { name: '对话记录' });
  const rows = history.locator('[data-message-id]');
  await expect(rows).toHaveCount(20);
  const jump = action('跳到最新消息');
  await expect(rows.last()).toBeInViewport();
  await expect(jump).toHaveCount(0);
  await history.press('Home');
  await expect(rows.first()).toBeInViewport();
  await expect(jump).toBeVisible();
  await jump.click();
  await expect(history).toBeFocused();
  await expect(rows.last()).toBeInViewport();
  await expect(jump).toHaveCount(0);
  await expect(rows.last()).toContainText('第 12 轮已核对');
  await action('刷新对话').click();
  await expect(rows).toHaveCount(20);
  await action('加载更早消息').click();
  await expect(rows).toHaveCount(24);
  await expect(action('加载更早消息')).toHaveCount(0);
  await history.press('Home');
  await expect(rows.first()).toBeInViewport();
  const first = history.getByRole('button', { name: /^查看运行轨迹 / }).first();
  await first.click();
  await expect(drawer).toContainText('已接受结果');
  await page.keyboard.press('Escape');
  await expect(first).toBeFocused();
  await expect(rows).toHaveCount(24);
  await jump.click();
  await expect(rows.last()).toBeInViewport();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(opener).toBeFocused();
});

test('应用策略在同一应用的两个管理租户间实时共享，租户策略保持隔离', async ({ consolePage: page }) => {
  const { main, drawer, action, area, rows } = await agents(page, '策略与用量');
  const app = rows.filter({ hasText: 'APP' });
  const tenant = rows.filter({ hasText: 'TENANT' });
  const tools = drawer.locator('#maxToolCalls');
  const save = async (count: string) => {
    await action('下一步').click();
    await tools.fill(count);
    await action('完成').click();
    await expect(drawer).toBeHidden();
  };
  const switchTo = async (name: string) => {
    await switchTenant(page, name);
    await openMenu(page, '/platform/agents');
    await area('策略与用量');
  };
  await app.getByText('编辑').click();
  await save('17');
  await expect(app).toContainText('17');
  await main.getByText('新建策略', { exact: true }).click();
  await save('7');
  await expect(tenant).toHaveCount(1);
  await switchTo('研发租户');
  await expect(app).toContainText('17');
  await expect(tenant).toHaveCount(0);
  await app.getByText('编辑').click();
  await expect(drawer.getByText('下一步', { exact: true })).toBeEnabled();
  await save('19');
  await expect(app).toContainText('19');
  await switchTo('演示租户');
  await expect(app).toContainText('19');
  await expect(tenant).toHaveCount(1);
  await app.getByText('版本历史').click();
  await expect(drawer.getByRole('button', { name: '查看版本 3' })).toContainText('当前生效');
  await expect(drawer.getByRole('button', { name: '查看版本 2' })).toContainText('已退役');
  await expect(drawer.getByRole('button', { name: '查看版本 1' })).toContainText('已退役');
});

test('策略切换范围清空原目标，单独保存能力限制，编辑和历史不能串到另一个对象', async ({ consolePage: page }) => {
  const { main, drawer, action, rows } = await agents(page, '策略与用量');
  const field = (name: string) => drawer.getByRole('combobox', { name, exact: true });
  await main.getByText('新建策略', { exact: true }).click();
  const scope = drawer.getByRole('combobox', { name: '策略范围' });
  await choose(page, scope, 'Agent Release');
  await choose(page, field('Agent Definition'), '资料核对助手 (document-reviewer)');
  await choose(page, field('Release'), '101 / #1');
  await choose(page, scope, '能力版本');
  await expect(drawer).not.toContainText('101');
  await action('下一步').click();
  await expect(drawer).toContainText('请选择策略目标');
  await expect(field('能力版本')).toBeFocused();
  await choose(page, field('能力版本'), 'document.lookup / v1');
  await choose(page, scope, 'Agent Release');
  await expect(drawer).not.toContainText('9101');
  await action('下一步').click();
  await expect(field('Agent Definition')).toBeFocused();
  await choose(page, scope, '能力版本');
  await choose(page, field('能力版本'), 'document.lookup / v1');
  await action('下一步').click();
  await choose(page, field('最低风险等级'), '可逆写入');
  await choose(page, field('最低审批模式'), '双人审批');
  await drawer.getByLabel('最大模型轮次').fill('8');
  await drawer.getByLabel('最大写操作数').fill('2');
  await action('完成').click();
  await expect(drawer).toBeHidden();
  const row = rows.filter({ hasText: 'CAPABILITY' }).filter({ hasText: '9101' });
  await expect(row).toContainText('REVERSIBLE_WRITE');
  await row.getByText('编辑', { exact: true }).click();
  await expect(scope).toBeDisabled();
  await expect(field('能力版本')).toBeDisabled();
  await expect(drawer).toContainText('document.lookup / v1');
  await action('下一步').click();
  await expect(drawer.getByLabel('最大模型轮次')).toHaveValue('8');
  await expect(drawer.getByLabel('最大写操作数')).toHaveValue('2');
  await expect(drawer).toContainText('双人审批');
  await action('取消').click();
  await row.getByRole('button', { name: '版本历史' }).click();
  await expect(drawer).toContainText('CAPABILITY:9101:RUNTIME');
});

test('策略发布版本按当前选择读取，加载失败可以重试，迟到的旧列表不能改变新选择', async ({ consolePage: page }) => {
  const { main, drawer, action, rows } = await agents(page, '策略与用量');
  await main.getByText('新建策略', { exact: true }).click();
  await choose(page, drawer.getByRole('combobox', { name: '策略范围' }), 'Agent Release');
  const target = drawer.getByRole('combobox', { name: 'Agent Definition' });
  const release = drawer.getByRole('combobox', { name: 'Release', exact: true });
  await interrupt(page, /\/agents\/1$/, 'send', 'GET');
  await choose(page, target, '资料核对助手 (document-reviewer)');
  const retry = action('重试加载版本');
  await expect(retry).toBeVisible();
  await expect(release).toBeDisabled();
  const resume = await holdRead(page, /\/agents\/1$/);
  await retry.click();
  await expect(release).toBeDisabled();
  await choose(page, target, '待办助手 (task-assistant)');
  await choose(page, release, '201 / #1');
  await resume();
  await release.press('ArrowDown');
  const options = await selectMenu(page, release);
  await expect(options.getByTitle('201 / #1')).toBeVisible();
  await expect(options.getByTitle('101 / #1')).toHaveCount(0);
  await release.press('Escape');
  await action('下一步').click();
  await drawer.getByRole('switch').click();
  await action('完成').click();
  const row = rows.filter({ hasText: 'AGENT_RELEASE' }).filter({ hasText: '201' });
  await expect(row).toContainText('停用');
  await row.getByText('编辑', { exact: true }).click();
  await expect(release).toBeDisabled();
  await expect(drawer).toContainText('201');
  await action('取消').click();
  await expect(drawer).toBeHidden();
});

test('切到应用能力目录后仍可维护租户能力策略，返回目录保留应用筛选', async ({ consolePage: page }) => {
  const { main, drawer, action, area, rows } = await agents(page, '能力与模型');
  const filter = main.getByRole('combobox', { name: '能力范围' });
  await choose(page, filter, 'APP');
  await expect(rows.filter({ hasText: 'document.lookup' })).toHaveCount(1);
  await expect(rows.filter({ hasText: 'tenant.task.lookup' })).toHaveCount(0);
  await area('策略与用量');
  await main.getByText('新建策略', { exact: true }).click();
  await choose(page, drawer.getByRole('combobox', { name: '策略范围' }), '能力版本');
  await choose(page, drawer.getByRole('combobox', { name: '能力版本' }), 'tenant.task.lookup / v1');
  await action('下一步').click();
  await action('完成').click();
  await expect(drawer).toBeHidden();
  await expect(rows.filter({ hasText: 'CAPABILITY' })).toContainText('9102');
  await area('能力与模型');
  await expect(
    main.locator('.ant-select').filter({ has: page.getByRole('combobox', { name: '能力范围' }) })
  ).toContainText('APP');
  await expect(rows.filter({ hasText: 'document.lookup' })).toHaveCount(1);
  await expect(rows.filter({ hasText: 'tenant.task.lookup' })).toHaveCount(0);
});

test('策略发布版本读取失败后原地重试将焦点交给新列表，关闭重开不会继续使用上次目标', async ({ consolePage: page }) => {
  const { main, drawer, action } = await agents(page, '策略与用量');
  const scope = drawer.getByRole('combobox', { name: '策略范围' });
  const agent = drawer.getByRole('combobox', { name: 'Agent Definition' });
  const release = drawer.getByRole('combobox', { name: 'Release', exact: true });
  const add = main.getByText('新建策略', { exact: true });
  await add.click();
  await choose(page, scope, 'Agent Release');
  await interrupt(page, /\/agents\/1$/, 'send', 'GET');
  await choose(page, agent, '资料核对助手 (document-reviewer)');
  await action('重试加载版本').press('Enter');
  await expect(release).toBeEnabled();
  await expect(release).toBeFocused();
  await choose(page, release, '101 / #1');
  await action('取消').click();
  await expect(drawer).toBeHidden();
  await add.click();
  await choose(page, scope, 'Agent Release');
  await expect(release).toBeDisabled();
  await expect(drawer).not.toContainText('资料核对助手');
  await expect(drawer).not.toContainText('101 / #1');
});

test('窄屏先看 APP 能力再新建租户策略，保存要回到可见入口，重开编辑保留目标名称', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  const { main, drawer, action, area, rows } = await agents(page, '能力与模型');
  await choose(page, main.getByRole('combobox', { name: '能力范围' }), 'APP');
  await expect(rows.filter({ hasText: 'document.lookup' })).toHaveCount(1);
  await expect(rows.filter({ hasText: 'tenant.task.lookup' })).toHaveCount(0);
  await area('策略与用量');
  const open = main.getByRole('button', { name: '新建策略' });
  await open.click();
  const scope = drawer.getByRole('combobox', { name: '策略范围' });
  await choose(page, scope, 'Agent Release');
  await choose(page, drawer.getByRole('combobox', { name: 'Agent Definition' }), '资料核对助手 (document-reviewer)');
  await choose(page, drawer.getByRole('combobox', { name: 'Release', exact: true }), '101 / #1');
  await choose(page, scope, '能力版本');
  const capability = drawer.getByRole('combobox', { name: '能力版本' });
  await action('下一步').click();
  await expect(capability).toBeFocused();
  await choose(page, capability, 'tenant.task.lookup / v1');
  await action('下一步').click();
  await choose(page, drawer.getByRole('combobox', { name: '最低风险等级' }), '可逆写入');
  // Some embedded browsers center an option in the body portal, scrolling the page behind a fixed drawer.
  const approval = drawer.getByRole('combobox', { name: '最低审批模式' });
  await drawer.getByTitle('无需审批', { exact: true }).click();
  const dual = (await selectMenu(page, approval)).getByTitle('双人审批', { exact: true });
  await dual.evaluate((option) => option.scrollIntoView({ block: 'center' }));
  await dual.click();
  await expect(dual).toBeHidden();
  // Simulate a short viewport and a scrolled background even if the browser kept the portal in place.
  await page.setViewportSize({ width: 657, height: 520 });
  await main.evaluate((content) => content.scrollIntoView({ block: 'end' }));
  await expect(open).not.toBeInViewport();
  await drawer.getByLabel('最大模型轮次').fill('8');
  await drawer.getByLabel('最大写操作数').fill('2');
  await action('完成').click();
  await expect(drawer).toBeHidden();
  await expect(open).toBeFocused();
  await expect(open).toBeInViewport();
  await open.click({ trial: true });
  await rows.filter({ hasText: '9102' }).getByRole('button', { name: '编辑', exact: true }).click();
  await expect(capability).toBeDisabled();
  await expect(drawer).toContainText('tenant.task.lookup / v1');
  await action('下一步').click();
  await expect(drawer.getByLabel('最大写操作数')).toHaveValue('2');
  await action('取消').click();
  await expect(drawer).toBeHidden();
});
