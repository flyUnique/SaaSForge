import { expect, type Locator, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';
import { bindMcpCredential, rotateMcpCredential } from './agentMcp';
import { holdRequest, interrupt } from './mockTransport';

async function runDesk(page: Page) {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  const dialog = page.getByRole('dialog').last();
  const action = (name: string) => dialog.getByRole('button', { name, exact: true });
  await main.getByRole('tab', { name: '运行调试' }).click();
  const create = main.getByText('发起 Agent Run');
  const rows = main.locator('tr[data-row-key]:visible');
  const threads = rows.filter({ hasText: '继续对话' });
  await expect(threads.first()).toBeVisible();
  const message = dialog.getByLabel('用户消息');
  return { main, dialog, action, create, message, threads };
}

for (const phase of ['send', 'response'] as const) {
  test(
    phase === 'send' ? '会话未受理时只读核对再按原请求重试' : '会话已受理但响应丢失，核对后复用会话发送一次',
    async ({ consolePage: page }) => {
      const { dialog, action, create, message } = await runDesk(page);
      await create.click();
      await expect(dialog).toContainText('main');
      await message.fill('请核对合同付款时间');
      await interrupt(page, /\/agent-threads$/, phase);
      await action('提交运行').click();
      await expect(dialog).toContainText('提交结果尚未确认');
      await expect(message).toBeDisabled();
      await action('查询提交结果').click();
      await expect(dialog).toContainText(phase === 'send' ? '暂未查到会话回执' : '会话已创建，尚无消息提交记录');
      await action('按原请求重试').click();
      await expect(dialog).toContainText('本次输入：请核对合同付款时间');
      await expect(dialog.getByText('请核对合同付款时间', { exact: true })).toHaveCount(1);
    }
  );
}

test('运行未受理时核对消息回执，再用原消息原会话重试', async ({ consolePage: page }) => {
  const { dialog, action, create, message } = await runDesk(page);
  await create.click();
  await expect(dialog).toContainText('main');
  await message.fill('确认本周进度');
  await interrupt(page, /\/agent-threads\/\d+\/runs$/, 'send');
  await action('提交运行').click();
  await action('查询提交结果').click();
  await expect(dialog).toContainText('暂未查到消息回执');
  await action('按原请求重试').click();
  await expect(dialog).toContainText('本次输入：确认本周进度');
});

test('发起运行时丢失消息响应，自动核对后对话里只出现一条消息', async ({ consolePage: page }) => {
  const { dialog, action, create, message } = await runDesk(page);
  await create.click();
  await expect(dialog).toContainText('main');
  await message.fill('检查合同资料');
  await interrupt(page, /\/agent-threads\/\d+\/runs$/, 'response');
  await action('提交运行').click();
  await expect(dialog).toContainText('本次输入：检查合同资料');
  await expect(dialog.getByText('检查合同资料', { exact: true })).toHaveCount(1);
});

test('会话列表刷新失败时仍可查看已成功提交的对话，返回后能重新加载', async ({ consolePage: page }) => {
  const { dialog, action, create, message } = await runDesk(page);
  await create.click();
  await expect(dialog).toContainText('main');
  await message.fill('本周还有哪些待办');
  await interrupt(page, /\/agent-threads$/, 'send', 'GET');
  await action('提交运行').click();
  await expect(dialog).toContainText('本次输入：本周还有哪些待办');
  await action('关闭').last().click();
  await expect(dialog).toBeHidden();
  const main = page.locator('main');
  await expect(main).toContainText('部分 Agent 数据加载失败');
  await main.getByRole('button', { name: '刷新 Agent 控制台' }).click();
  await expect(main).not.toContainText('部分 Agent 数据加载失败');
});

test('继续对话核对失败后可重试，切换表格与卡片再关闭仍回到原会话', async ({ consolePage: page }) => {
  const { main, dialog, action, threads } = await runDesk(page);
  const id = await threads.nth(4).getAttribute('data-row-key');
  const opener = main.locator(`[data-row-key="${id}"]`).getByRole('button', { name: '继续对话' });
  const input = dialog.getByLabel('继续输入');
  const text = '补充本月核对结果';
  await opener.click();
  await page.setViewportSize({ width: 390, height: 844 });
  await input.fill(text);
  await interrupt(page, /\/agent-threads\/\d+\/runs$/, 'send');
  await action('继续对话').click();
  const check = action('核对消息结果');
  const retry = action('重试原消息');
  const receipt = /\/agent-threads\/\d+\/runs\/receipt$/;
  await expect(dialog).toContainText('提交结果尚未确认');
  const resume = await holdRequest(page, receipt, 'GET');
  await check.press('Enter');
  await expect(check).toHaveAttribute('aria-busy', 'true');
  await expect(retry).toBeDisabled();
  await resume();
  await expect(dialog).toContainText('暂未查到消息回执');
  await interrupt(page, receipt, 'send', 'GET');
  await page.keyboard.press('Enter');
  await expect(dialog).toContainText('网络异常');
  await expect(check).toBeFocused();
  await expect(input).toHaveValue(text);
  await retry.press('Enter');
  await expect(dialog.getByText(text, { exact: true })).toHaveCount(1);
  await expect(input).toHaveValue('');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(opener).toBeFocused();
  await expect(opener).toBeInViewport();
  await opener.press('Enter');
  await expect(dialog.getByText(text, { exact: true })).toHaveCount(1);
  await expect(check).toHaveCount(0);
  await page.setViewportSize({ width: 1440, height: 930 });
  await action('关闭').last().click();
  await expect(dialog).toBeHidden();
  await expect(opener).toBeFocused();
  await expect(opener).toBeInViewport();
});

async function previousRun(page: Page) {
  const desk = await runDesk(page);
  await desk.threads.nth(4).getByText('继续对话').click();
  await desk.dialog.getByText('查看完整运行轨迹').first().click();
  await expect(desk.dialog).toContainText('已接受结果');
  return desk;
}

test('重放未受理，核对结果后保留记录再重试，对比列表只增加一次', async ({ consolePage: page }) => {
  const { action, dialog } = await previousRun(page);
  await interrupt(page, /\/agent-runs\/\d+\/replays$/, 'send');
  await action('重放此 Run').click();
  await expect(dialog).toContainText('重放结果待核对');
  await action('核对重放结果').click();
  await expect(dialog).toContainText('暂未查到受理记录');
  await action('移除核对记录').click();
  await action('保留记录').click();
  await action('按原请求重试').click();
  await expect(dialog).toContainText('REPLAY');
  await expect(dialog.getByText('对比', { exact: true })).toHaveCount(1);
  await expect(action('核对重放结果')).toHaveCount(0);
});

test('分叉已受理但响应中断，输入锁定，核对后自动打开对比', async ({ consolePage: page }) => {
  const { action, dialog } = await previousRun(page);
  await action('修改输入后分叉').click();
  const input = dialog.getByLabel('分叉运行输入');
  await input.fill('检查分叉任务');
  await interrupt(page, /\/agent-runs\/\d+\/replays$/, 'response');
  await action('创建分叉 Run').click();
  await expect(dialog).toContainText('分叉结果待核对');
  await expect(input).toBeDisabled();
  await action('核对分叉结果').click();
  await expect(dialog).toContainText('FORK');
  await expect(dialog.getByText('对比', { exact: true })).toHaveCount(1);
  await expect(dialog).toContainText('原运行状态');
});

test('分叉未受理后关闭弹窗，核对记录仍可查，重填原消息并重试', async ({ consolePage: page }) => {
  const { action, dialog } = await previousRun(page);
  await action('修改输入后分叉').click();
  const input = dialog.getByLabel('分叉运行输入');
  await input.fill('请校对日期');
  await interrupt(page, /\/agent-runs\/\d+\/replays$/, 'send');
  await action('创建分叉 Run').click();
  await expect(dialog).toContainText('分叉结果待核对');
  await action('取消').click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(page.getByRole('dialog', { name: '修改用户输入后分叉' })).toBeHidden();
  await action('核对分叉结果').click();
  await action('重新输入后重试').click();
  await expect(input).toHaveValue('');
  await input.fill('请校对日期');
  await action('按原请求重试').click();
  await expect(dialog).toContainText('FORK');
});

test('分叉空输入、重复字段和 null 错误保留在表单并聚焦，修正后清除', async ({ consolePage: page }) => {
  const { action, dialog } = await previousRun(page);
  await action('修改输入后分叉').click();
  const input = dialog.getByLabel('分叉运行输入');
  for (const [text, error] of [
    ['  ', '请输入分叉后的用户输入'],
    ['{"t":1,"t":2}', 'JSON 字段名重复'],
    ['null', '分叉输入不能为 null']
  ]) {
    await input.fill(text);
    await action('创建分叉 Run').click();
    await expect(dialog).toContainText(error);
    await expect(input).toBeFocused();
    await expect(input).toHaveAttribute('aria-invalid', 'true');
    await input.fill('修正后的内容');
    await expect(dialog).not.toContainText(error);
    await expect(input).not.toHaveAttribute('aria-invalid', 'true');
  }
  await action('创建分叉 Run').click();
  await expect(dialog).toContainText('FORK');
});

async function resources(page: Page, tab = '资源与版本') {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  await main.getByRole('tab', { name: tab }).click();
  const dialog = page.getByRole('dialog').last();
  const action = (name: string) => dialog.getByRole('button', { name, exact: true });
  const find = (text: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: text });
  const alias = async () => {
    await choose(page, main.getByRole('combobox', { name: '资源类型', exact: true }), 'Agent 别名');
    return find('main');
  };
  const confirm = async (verb: string) => {
    await action('提交' + verb).click();
    await action('确认' + verb).click();
  };
  return { main, dialog, action, find, alias, confirm };
}

test('别名影响检查失败后核对最新修订，提交未受理时沿用原原因重试', async ({ consolePage: page }) => {
  const { dialog, action, alias, confirm } = await resources(page);
  const target = await alias();
  await interrupt(page, /\/agent-directories\/[^/]+\/\d+\/impact$/, 'send', 'GET');
  await target.getByText('检查停用').click();
  await expect(action('提交停用')).toBeDisabled();
  await action('核对最新修订').click();
  await expect(dialog).toContainText('有效版本');
  const reason = dialog.locator('textarea');
  await reason.fill('暂停使用主入口');
  await interrupt(page, /\/agent-directories\/[^/]+\/\d+\/disable$/, 'send');
  await confirm('停用');
  await expect(dialog).toContainText('暂未查到回执');
  await action('查询操作结果').click();
  await action('重新检查原操作').click();
  await expect(reason).toHaveValue('暂停使用主入口');
  await expect(reason).not.toBeEditable();
  await confirm('停用');
  await expect(dialog).toBeHidden();
  await expect(target.getByText('检查启用')).toBeVisible();
});

test('别名停用已受理但响应丢失，自动找回回执并只推进一次修订', async ({ consolePage: page }) => {
  const { dialog, alias, confirm } = await resources(page);
  const target = await alias();
  await target.getByText('检查停用').click();
  const revision = async () => Number((await dialog.innerText()).match(/修订 (\d+)/)?.[1]);
  await expect(dialog).toContainText('有效版本');
  const before = await revision();
  await dialog.locator('textarea').fill('检查停用结果');
  await interrupt(page, /\/agent-directories\/[^/]+\/\d+\/disable$/, 'response');
  await confirm('停用');
  await expect(dialog).toBeHidden();
  await target.getByText('检查启用').click();
  await expect(dialog).toContainText('有效版本');
  expect(await revision()).toBe(before + 1);
});

test('安全退役未受理时抽屉和列表都能核对，再次查无回执才可清除本地记录', async ({ consolePage: page }) => {
  const { main, find, dialog, action, confirm } = await resources(page);
  const versions = find('task-assistant').getByText('版本管理');
  await versions.click();
  await action('检查安全退役 v1').click();
  await dialog.locator('textarea').fill('停止此版本使用');
  await interrupt(page, /\/agent-lifecycle\/[^/]+\/\d+\/security-retire$/, 'send');
  await confirm('安全退役');
  await action('查询操作结果').click();
  await expect(dialog).toContainText('暂未查到回执');
  await action('关闭').last().click();
  await expect(dialog).toBeHidden();
  await expect(versions).toBeDisabled();
  await main.getByRole('button', { name: '查询操作结果' }).click();
  await main.getByRole('button', { name: '结束本地核对' }).click();
  await action('仅清除标识').click();
  await expect(versions).toBeEnabled();
  await versions.click();
  await action('检查安全退役 v1').click();
  await dialog.locator('textarea').fill('再次检查后安全退役');
  await confirm('安全退役');
  await expect(dialog).toBeHidden();
  await versions.click();
  await expect(dialog).toContainText('已退役');
});

test('Skill 废弃请求未受理，查询后原原因锁定，重新检查引用并完成', async ({ consolePage: page }) => {
  const { find, action, dialog } = await resources(page, 'Skill 与 MCP');
  await find('office-20').getByText('版本与正文').click();
  await action('废弃所选版本').click();
  const reason = dialog.getByLabel('操作原因', { exact: true });
  await reason.fill('取消未发布版本');
  const discard = async () => {
    await action('继续废弃').click();
    await action('确认废弃').click();
  };
  await interrupt(page, /\/agent-skills\/\d+\/releases\/\d+\/abandon$/, 'send');
  await discard();
  await expect(dialog).toContainText('请先查询操作结果');
  await expect(action('确认废弃')).toBeDisabled();
  await action('取消').click();
  await expect(dialog).toContainText('暂未查到回执');
  await action('查询操作结果').click();
  await expect(reason).toHaveValue('取消未发布版本');
  await expect(reason).not.toBeEditable();
  await action('重新检查').click();
  await discard();
  await expect(dialog).toContainText('已废弃');
  await expect(action('查询操作结果')).toHaveCount(0);
});

for (const phase of ['send', 'response'] as const) {
  test(
    phase === 'send' ? '删除工作室草稿未受理，核对后确认原请求' : '工作室草稿已删除时自动核对，不重复删除定义',
    async ({ consolePage: page }) => {
      const { find, main, dialog, action } = await resources(page, '定义与发布');
      await find('document-reviewer').getByText('打开工作室').click();
      await main.getByText('复制', { exact: true }).first().click();
      await action('创建副本').click();
      await expect(main).toContainText('资料核对助手 副本');
      const remove = main.getByText('删除未提交草稿', { exact: true });
      await remove.click();
      const reason = dialog.getByLabel('删除原因');
      await reason.fill('移除临时副本');
      await interrupt(page, /\/agent-definitions\/\d+\/studio\/draft\/delete$/, phase);
      await action('继续删除').click();
      await action('永久删除').click();
      if (phase === 'send') {
        await expect(dialog).toContainText('删除结果尚未确认');
        await action('核对删除结果').click();
        await expect(dialog).toContainText('暂未查到删除回执');
        await expect(reason).toHaveValue('移除临时副本');
        await action('按原请求重试').click();
        await action('永久删除').click();
      }
      await expect(dialog).toBeHidden();
      await expect(main.getByLabel('人设与回复逻辑', { exact: true })).toHaveValue('');
      await expect(remove).toHaveCount(0);
      await main.getByRole('button', { name: '返回 Agent 管理' }).click();
      await expect(find('document-reviewer-copy')).toHaveCount(1);
    }
  );
}

async function stageMcp(page: Page, options: { lostResponse?: boolean; credential?: boolean } = {}) {
  const { lostResponse, credential } = options;
  const tools = await resources(page, 'Skill 与 MCP');
  const { find, dialog, action } = tools;
  const item = find('review-tools');
  if (credential) await bindMcpCredential(page, item);
  await item.getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(dialog).toContainText('发现结果与当前连接配置一致');
  await fillMcpTool(page, dialog, '单人审批');
  const field = (id: string) => dialog.locator('#' + id);
  if (lostResponse) await interrupt(page, /\/agent-mcp-connections\/\d+\/stage-tool$/, 'response');
  await action('暂存所选工具').click();
  if (lostResponse) {
    await expect(dialog).toContainText('暂存结果待核对');
    await expect(field('toolName')).toBeDisabled();
    await expect(field('capabilityVersion')).toBeDisabled();
    await action('核对暂存结果').click();
  }
  await expect(dialog).toContainText('已暂存 review.revisions v1');
  return { ...tools, item };
}

async function fillMcpTool(page: Page, dialog: Locator, approval: string) {
  const field = (id: string) => dialog.locator('#' + id);
  const select = (id: string, label: string) => choose(page, field(id), label);
  await select('toolName', 'list_revisions');
  await field('capabilityCode').fill('review.revisions');
  await field('capabilityName').fill('版本复核清单');
  await field('capabilityVersion').fill('1');
  await field('requiredPermissions').fill('agent:definition:read');
  await field('requiredPermissions').press('Enter');
  await field('requiredPermissions').press('Escape');
  await select('riskLevel', '只读');
  await select('minimumApprovalMode', approval);
  await select('idempotencyMode', 'IDEMPOTENT');
  await select('dataClassification', '内部');
  await field('timeoutMillis').fill('120000');
  await field('maxInputBytes').fill('131072');
  await field('maxOutputBytes').fill('524288');
}

test('MCP 暂存响应丢失，原工具和治理规则锁定，核对后仅发布一个版本', async ({ consolePage: page }) => {
  const { main, dialog, action, find } = await stageMcp(page, { lostResponse: true });
  await dialog.getByText('查看并发布暂存版本').click();
  await expect(action('发布版本')).toHaveCount(1);
  await dialog.getByText('查看原始 JSON').click();
  const fields = JSON.parse(await dialog.locator('details pre').innerText());
  expect(fields).toMatchObject({
    executionTarget: 'MCP',
    kind: 'TOOL',
    audiences: ['ADMIN'],
    retryPolicyPayload: {},
    costModelPayload: {},
    inputSchema: {
      properties: { limit: { type: 'integer' } },
      'x-saasforge-mcp': {
        connectionCode: 'review-tools',
        connectionId: expect.stringMatching(/^\d+$/),
        connectionVersionNo: 1,
        snapshotId: expect.stringMatching(/^\d+$/),
        schemaDigest: expect.stringMatching(/^[0-9a-f]{64}$/),
        toolName: 'list_revisions',
        toolSchemaDigest: expect.stringMatching(/^[0-9a-f]{64}$/)
      }
    },
    outputSchema: {
      type: 'object',
      properties: { content: { type: 'array' }, isError: { type: 'boolean' }, structuredContent: {} }
    }
  });
  expect(fields).not.toHaveProperty('credentialBindings');
  expect(fields).not.toHaveProperty('endpointUri');
  await action('发布版本').click();
  await dialog.locator('textarea').fill('核对暂存结果和权限');
  await action('确认发布版本').click();
  await expect(dialog.locator('button[aria-current="true"]')).toContainText('已启用');
  await expect(dialog.locator('button[aria-current="true"]')).not.toContainText('当前生效');
  await expect(action('发布版本')).toBeDisabled();
  await action('关闭').first().click();
  await expect(dialog).toContainText('已发布 review.revisions v1');
  await action('关闭').first().click();
  await main.getByRole('tab', { name: '能力与模型' }).click();
  await expect(find('review.revisions')).toHaveCount(1);
});

for (const change of ['重新发现', '修改连接', '轮换凭据'] as const) {
  test('MCP 暂存后' + change + '，能力目录阻止发布旧快照并保留原版本', async ({ consolePage: page }) => {
    const { main, dialog, action, find, item } = await stageMcp(page, { credential: change === '轮换凭据' });
    await action('关闭').first().click();
    await expect(dialog).toBeHidden();
    if (change === '轮换凭据') {
      await rotateMcpCredential(page);
      await openMenu(page, '/platform/agents');
    } else if (change === '重新发现') {
      await item.getByText('发现与暂存').click();
      await action('执行发现').click();
      await expect(dialog).toContainText('发现结果与当前连接配置一致');
      await action('关闭').first().click();
    } else {
      await item.getByText('编辑').click();
      await dialog.locator('#name').fill('新版工具连接');
      await action('下一步').click();
      await action('完成').click();
      await expect(item).toContainText('新版工具连接');
    }
    await expect(dialog).toBeHidden();
    await main.getByRole('tab', { name: '资源与版本' }).click();
    await choose(page, main.getByRole('combobox', { name: '资源类型', exact: true }), '能力目录');
    const history = find('review.revisions').getByText('版本历史', { exact: true });
    await history.click();
    await action('发布版本').click();
    await dialog.locator('textarea').fill('检查工具发现版本');
    await action('确认发布版本').click();
    await expect(dialog).toContainText('重新发现并暂存新版本');
    await expect(dialog.locator('textarea')).toHaveValue('检查工具发现版本');
    await action('取消').click();
    await action('放弃').click();
    await expect(page.getByRole('dialog', { name: '确认发布版本' })).toBeHidden();
    await expect(dialog.locator('button[aria-current="true"]')).toBeVisible();
    await expect(dialog.locator('button[aria-current="true"]').getByText('当前生效', { exact: true })).toHaveCount(0);
    await action('关闭').first().click();
    await expect(dialog).toBeHidden();
    await history.click();
    await expect(action('发布版本')).toHaveCount(1);
    await action('关闭').first().click();
    await main.getByRole('tab', { name: '能力与模型' }).click();
    await expect(find('review.revisions')).toHaveCount(0);
  });
}

test('相同发现结果改为双人审批后不能覆盖待发布版本，修正版本号保留两个版本', async ({ consolePage: page }) => {
  const { dialog, action, item } = await stageMcp(page);
  await action('关闭').first().click();
  await expect(dialog).toBeHidden();
  await item.getByText('发现与暂存').click();
  await expect(dialog).toContainText('发现结果与当前连接配置一致');
  await fillMcpTool(page, dialog, '双人审批');
  await action('暂存所选工具').click();
  await expect(dialog).toContainText('版本号已存在');
  await expect(dialog).toContainText('双人审批');
  await dialog.locator('#capabilityVersion').fill('2');
  await action('暂存所选工具').click();
  await expect(dialog).toContainText('已暂存 review.revisions v2');
  await dialog.getByText('查看并发布暂存版本').click();
  const current = dialog.locator('button[aria-current="true"]');
  await expect(current).toContainText('版本 2');
  await expect(dialog.getByRole('button', { name: '查看版本 1', exact: true })).toBeVisible();
  await expect(dialog.getByText('当前生效', { exact: true })).toHaveCount(0);
});

async function previewDesk(page: Page) {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  const open = () =>
    main.locator('tr[data-row-key]').filter({ hasText: 'document-reviewer' }).getByText('打开工作室').click();
  await open();
  const input = main.getByLabel('预览消息');
  const history = main.getByRole('region', { name: '预览对话记录' });
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const instruction = main.getByLabel('人设与回复逻辑', { exact: true });
  const submit = /\/draft\/preview-runs$/;
  return { main, open, input, history, button, instruction, submit };
}

test('预览换行不发送，首次消息中断可核对与重试，追问已受理时找回同一对话', async ({ consolePage: page }) => {
  const { main, open, input, history, button, submit } = await previewDesk(page);
  const check = button('核对预览结果');
  await input.fill('核对版本');
  await input.press('End');
  await input.press('Shift+Enter');
  await input.pressSequentially('2026');
  await expect(input).toHaveValue('核对版本\n2026');
  await expect(history).toContainText('发送消息后可查看');
  await interrupt(page, submit, 'send');
  await input.press('Enter');
  await expect(input).toBeDisabled();
  await expect(check).toBeFocused();
  await check.click();
  await expect(main).toContainText('暂未查到消息回执');
  await button('重试原消息').click();
  await expect(history).toContainText('本次输入：核对版本');
  await expect(input).toHaveValue('');
  await expect(history.getByText('核对版本 2026', { exact: true })).toHaveCount(1);
  await input.fill('追问合规条件');
  await interrupt(page, submit, 'response');
  await button('发送消息').click();
  await expect(history).toContainText('本次输入：追问合规条件');
  await expect(input).toBeFocused();
  await expect(history.getByText('追问合规条件', { exact: true })).toHaveCount(1);
  await expect(check).toHaveCount(0);
  await button('跳到最新消息').click();
  await expect(history).toBeFocused();
  await button('返回 Agent 管理').click();
  await open();
  await expect(history).toContainText('本次输入：核对版本');
  await expect(history.getByText('追问合规条件', { exact: true })).toHaveCount(1);
  await button('新建预览会话').click();
  await expect(history).toContainText('发送消息后可查看');
  await expect(input).toBeFocused();
});

test('预览上次消息未受理时变更草稿，核对后重试过期版本可恢复输入并新开对话', async ({ consolePage: page }) => {
  const { main, input, history, button, instruction, submit } = await previewDesk(page);
  await input.fill('修改前的预览');
  await input.press('Enter');
  await expect(history).toContainText('本次输入：修改前的预览');
  await input.fill('针对新版的追问');
  await interrupt(page, submit, 'send');
  await input.press('Enter');
  await button('核对预览结果').click();
  await expect(main).toContainText('暂未查到消息回执');
  await instruction.fill('更新指令，逐项回答。');
  await expect(main).toContainText('草稿版本已更新');
  await button('重试原消息').click();
  await expect(input).toBeEnabled();
  await expect(main).toContainText('记录已变更，请刷新后重试');
  await expect(input).toBeFocused();
  await expect(input).toHaveValue('针对新版的追问');
  await expect(history).not.toContainText('针对新版的追问');
  await button('发送消息').click();
  await expect(main).toContainText('预览会话 · 草稿 v2');
  await expect(history).toContainText('本次输入：针对新版的追问');
  await expect(history).not.toContainText('修改前的预览');
});

test('预览回车提交后聚焦输入，等待中主动切换页签则保留用户焦点', async ({ consolePage: page }) => {
  const { input, history, main, submit } = await previewDesk(page);
  await input.fill('核对第一页');
  await input.press('Enter');
  await expect(history).toContainText('本次输入：核对第一页');
  await expect(input).toBeFocused();
  await input.fill('核对第二页');
  const resume = await holdRequest(page, submit, 'POST');
  const strategy = main.getByRole('tab', { name: '策略', exact: true });
  try {
    await input.press('Enter');
    await expect(input).toBeDisabled();
    await strategy.click();
    await expect(strategy).toBeFocused();
  } finally {
    await resume();
  }
  await expect(history).toContainText('本次输入：核对第二页');
  await expect(strategy).toBeFocused();
});

test('MCP 暂存版本和资源限制不自动取整或替换超限数值，修正后提交原工具', async ({ consolePage: page }) => {
  const { find, dialog, action } = await resources(page, 'Skill 与 MCP');
  await find('review-tools').getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(dialog).toContainText('发现结果与当前连接配置一致');
  await fillMcpTool(page, dialog, '单人审批');
  const field = (id: string) => dialog.locator('#' + id);
  const values = [
    ['capabilityVersion', '1.6', '1'],
    ['timeoutMillis', '120001', '120000'],
    ['maxInputBytes', '131073', '131072'],
    ['maxOutputBytes', '524289', '524288']
  ] as const;
  for (const [id, invalid] of values) await field(id).fill(invalid);
  await action('暂存所选工具').click();
  await expect(field('capabilityVersion')).toBeFocused();
  for (const [id, invalid, valid] of values) {
    await expect(field(id)).toHaveValue(invalid);
    await expect(field(id)).toHaveAttribute('aria-invalid', 'true');
    await field(id).fill(valid);
  }
  await field('timeoutMillis').fill('0');
  await action('暂存所选工具').click();
  await expect(field('timeoutMillis')).toBeFocused();
  await expect(field('timeoutMillis')).toHaveValue('0');
  await expect(field('capabilityCode')).toHaveValue('review.revisions');
  await field('timeoutMillis').fill('120000');
  await action('暂存所选工具').click();
  await expect(dialog).toContainText('已暂存 review.revisions v1');
});

for (const width of [390, 1280]) {
  test('资源目录操作后键盘回到原行，解绑后回到结果区 · ' + width, async ({ consolePage: page }) => {
    const { main, dialog, alias, confirm, action } = await resources(page);
    const target = await alias();
    await page.setViewportSize({ width, height: 800 });
    const button = (verb: string) => target.getByRole('button', { name: new RegExp('^检查' + verb + ' main') });
    const reason = dialog.getByRole('textbox', { name: '操作原因（必填）' });
    await button('停用').press('Enter');
    await reason.fill('切换前核对引用关系');
    await action('提交停用').click();
    await action('取消').click();
    await expect(reason).toHaveValue('切换前核对引用关系');
    await confirm('停用');
    await expect(dialog).toBeHidden();
    await expect(button('启用')).toBeFocused();
    await expect(button('启用')).toBeInViewport();
    await button('解绑').press('Enter');
    await reason.fill('检查移除后列表');
    await confirm('解绑');
    await expect(dialog).toBeHidden();
    const region = main.getByRole('region', { name: 'Agent 别名', exact: true });
    await expect(region).toContainText('暂无Agent 别名');
    await expect(region).toBeFocused();
    await expect(region).toBeInViewport();
  });
}
test('共享别名操作刷新中已开始下一次筛选，完成后保留输入焦点', async ({ consolePage: page }) => {
  const { main, dialog, alias, confirm } = await resources(page);
  await alias();
  await choose(page, main.getByRole('combobox', { name: '资源归属' }), '应用共享');
  const target = main.getByRole('button', { name: '检查停用 main ID 102' });
  await target.click();
  await dialog.locator('textarea').fill('保留后续的输入焦点');
  const resume = await holdRequest(page, /\/agent-directories\/aliases$/, 'GET');
  await confirm('停用');
  await expect(dialog).toBeHidden();
  const region = main.getByRole('region', { name: 'Agent 别名', exact: true });
  await expect(region).toHaveAttribute('aria-busy', 'true');
  const input = main.getByRole('textbox', { name: '名称或编码' });
  await input.fill('main');
  await resume();
  await expect(region).toContainText('已停用');
  await expect(input).toBeFocused();
  await input.press('Enter');
  await expect(main.getByRole('button', { name: '检查启用 main ID 102' })).toBeEnabled();
  await expect(input).toBeFocused();
});

test('资源目录键盘翻页和停用保持焦点，从 Skill 详情删除后回目录核对末页', async ({ consolePage: page }) => {
  const { main, dialog, action, find, confirm } = await resources(page);
  await page.setViewportSize({ width: 390, height: 810 });
  await choose(page, main.getByRole('combobox', { name: '资源类型' }), 'Skill 目录');
  const next = main.getByRole('button', { name: '下一页', exact: true });
  const back = main.getByRole('button', { name: '上一页', exact: true });
  const table = main.getByRole('region', { name: 'Skill 目录', exact: true });
  await expect(next).toBeEnabled();
  await next.press('Enter');
  await expect(main).toContainText('第 2 页 · 本页 1 条');
  await expect(next).toBeDisabled();
  await expect(table).toBeFocused();
  await expect(table).toBeInViewport();
  await back.press('Enter');
  await expect(main).toContainText('第 1 页 · 本页 20 条');
  await expect(table).toBeFocused();
  await next.press('Enter');
  const last = find('office-21');
  await last.getByText('检查停用').click();
  await dialog.locator('textarea').fill('准备清理空目录');
  await confirm('停用');
  await expect(dialog).toBeHidden();
  await expect(last.getByRole('button', { name: /检查启用/ })).toBeFocused();
  await expect(main).toContainText('当前租户 · 第 2 页 · 本页 1 条');
  await main.getByRole('tab', { name: 'Skill 与 MCP' }).click();
  await last.getByText('版本与正文').click();
  await action('删除空目录').click();
  await expect(action('继续删除')).toBeDisabled();
  await dialog.getByLabel('操作原因', { exact: true }).fill('确认没有版本记录');
  await action('继续删除').click();
  await action('确认删除').click();
  await expect(dialog).toBeHidden();
  await expect(last).toHaveCount(0);
  await main.getByRole('tab', { name: '资源与版本' }).click();
  await choose(page, main.getByRole('combobox', { name: '资源类型' }), 'Skill 目录');
  await expect(main).toContainText('当前租户 · 第 1 页 · 本页 20 条');
  await expect(back).toBeDisabled();
  await expect(next).toBeDisabled();
});

for (const width of [360, 1280]) {
  test('删除空 Skill 目录后列表延迟刷新，焦点留在现有结果区 ' + width, async ({ consolePage: page }) => {
    const { main, find, dialog, action } = await resources(page, 'Skill 与 MCP');
    await page.setViewportSize({ width, height: 820 });
    const table = main.getByRole('region', { name: 'Agent Skill', exact: true });
    const row = find('office-21');
    await row.getByText('版本与正文').click();
    await action('删除空目录').click();
    await dialog.getByLabel('操作原因', { exact: true }).fill('清理演示空目录');
    await action('继续删除').click();
    const resume = await holdRequest(page, /\/agent-skills$/, 'GET');
    await action('确认删除').click();
    await expect(table).toHaveAttribute('aria-busy', 'true');
    await expect(dialog).toBeHidden();
    await expect(row).toHaveCount(0);
    await expect(table).toBeFocused();
    const create = table.getByRole('button', { name: '创建 Skill' });
    await expect(create).toBeInViewport();
    if (width === 1280) await create.focus();
    await resume();
    await expect(table).toHaveAttribute('aria-busy', 'false');
    await expect(row).toHaveCount(0);
    await expect(width === 1280 ? create : table).toBeFocused();
    for (const nextWidth of [width === 360 ? 1280 : 360, 768, 320, width]) {
      await page.setViewportSize({ width: nextWidth, height: 820 });
      const toggle = nextWidth < 768 ? '打开导航' : nextWidth < 1024 ? '展开导航' : '收起导航';
      await expect(page.getByRole('button', { name: toggle, exact: true })).toBeVisible();
      await expect(create).toBeInViewport({ ratio: 0.99 });
      await expect(width === 1280 ? create : table).toBeFocused();
    }
  });
}

test('Skill 删除回执晚到时可从列表核对，重试仅回读，成功后回到结果区', async ({ consolePage: page }) => {
  const { main, find, dialog, action } = await resources(page, 'Skill 与 MCP');
  const table = main.getByRole('region', { name: 'Agent Skill', exact: true });
  const row = find('office-21');
  await row.getByText('版本与正文').click();
  await action('删除空目录').click();
  await dialog.getByLabel('操作原因', { exact: true }).fill('清理无版本记录');
  await action('继续删除').click();
  const lookup = /\/agent-skills\/operations\/[^/]+$/;
  await interrupt(page, lookup, 'send', 'GET');
  await interrupt(page, /\/agent-skills\/\d+\/delete-empty$/, 'response');
  await action('确认删除').click();
  await expect(dialog).toContainText('请先查询操作结果');
  await action('取消').click();
  await action('关闭').first().click();
  await action('放弃并关闭').click();
  await expect(dialog).toBeHidden();
  const check = main.getByRole('button', { name: '查询操作结果', exact: true });
  await expect(check).toBeVisible();
  await expect(row).toHaveCount(1);
  await interrupt(page, lookup, 'send', 'GET');
  await check.click();
  await expect(check).toBeEnabled();
  await expect(check).toBeFocused({ timeout: 3500 });
  const resume = await holdRequest(page, /\/agent-skills$/, 'GET');
  await check.click();
  await expect(table).toHaveAttribute('aria-busy', 'true');
  await expect(row).toHaveCount(0);
  await expect(check).toBeHidden();
  await resume();
  await expect(table).toBeFocused({ timeout: 3500 });
  await expect(table).toHaveAttribute('aria-busy', 'false');
});

for (const width of [1440, 360]) {
  test('Agent 定义刷新不重复提交，失败可重试，切换页签后忽略上次错误 · ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 880 });
    await openMenu(page, '/platform/agents', width === 360 ? 'drawerSearch' : 'tree');
    const main = page.locator('main');
    const refresh = main.getByRole('button', { name: '刷新 Agent 控制台' });
    const table = main.getByRole('region', { name: 'Agent Definition', exact: true });
    const row = table.locator('tr:visible').filter({ hasText: 'document-reviewer' });
    const endpoint = /\/agents$/;
    const error = '部分 Agent 数据加载失败';
    await expect(row).toHaveCount(1);

    const finish = await holdRequest(page, endpoint, 'GET');
    await refresh.click();
    await expect(refresh).toHaveAttribute('aria-busy', 'true');
    await expect(table).toHaveAttribute('aria-busy', 'true');
    // Reserve the next failure for the first deliberate retry. Another activation
    // during the pending refresh must not consume it.
    await interrupt(page, endpoint, 'send', 'GET');
    await refresh.press('Enter');
    await expect(table).toHaveAttribute('aria-busy', 'true');
    await finish();
    await expect(table).toHaveAttribute('aria-busy', 'false');
    await expect(refresh).not.toHaveAttribute('aria-busy', 'true');
    await expect(main).not.toContainText(error);
    await refresh.press('Enter');
    await expect(main).toContainText(error);
    await expect(row).toHaveCount(1);
    await refresh.press('Enter');
    await expect(main).not.toContainText(error);
    await expect(table).toHaveAttribute('aria-busy', 'false');
    await expect(row).toHaveCount(1);
    await expect(refresh).toBeFocused();

    await interrupt(page, endpoint, 'send', 'GET');
    const late = await holdRequest(page, endpoint, 'GET');
    await refresh.click();
    await expect(table).toHaveAttribute('aria-busy', 'true');
    await main.getByRole('tab', { name: '运行调试' }).click();
    await expect(main.getByText('继续对话').first()).toBeVisible();
    await late();
    await expect(main).not.toContainText(error);
    const reload = await holdRequest(page, endpoint, 'GET');
    await main.getByRole('tab', { name: '定义与发布' }).click();
    await expect(table).toHaveAttribute('aria-busy', 'true');
    await reload();
    await expect(table).toHaveAttribute('aria-busy', 'false');
    await expect(row).toHaveCount(1);
    await expect(main).not.toContainText(error);
  });
}
