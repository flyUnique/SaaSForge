import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';

async function agents(page: Page, tab = '运行调试') {
  await openMenu(page, '/platform/agents');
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
  const states = main.getByRole('combobox', { name: '运行状态' });
  await states.click();
  for (let i = 0; i < 4; i++) await states.press('Backspace');
  await states.press('Escape');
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
  await drawer.getByText('查看完整运行轨迹').first().click();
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
  await tenant.getByText('版本历史').click();
  await expect(drawer).toContainText('版本 2');
  await expect(drawer).toContainText('版本 1');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await area('运行调试');
  await main.getByText('发起 Agent Run').click();
  await drawer.getByLabel('用户消息').fill('核对策略效果');
  await action('提交运行').click();
  await expect(drawer).toContainText('执行策略已停用');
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
  await expect(detail).toContainText('AGENT_RUN /');
  await expect(detail).toContainText('执行任务');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(job.getByRole('button', { name: '查看' })).toBeFocused();
});
