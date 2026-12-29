import { expect, type Page } from '@playwright/test';
import { choose, test, openMenu, selectMenu } from './console';
import { initial, node, edge, importGraph } from './workflowGraph';
import { interrupt } from './mockTransport';

async function openExpense(page: Page) {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const expense = main.locator('tr[data-row-key]').filter({ hasText: 'expense-check' });
  await expense.getByText('编辑草稿', { exact: true }).click();
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  return { main, canvas };
}

async function samplePanel(page: Page) {
  const dialog = page.getByRole('dialog', { name: '节点试运行' });
  await dialog.getByText('粘贴样例 JSON', { exact: true }).click();
  const input = dialog.getByLabel('样例输入 JSON', { exact: true });
  const submit = dialog.getByRole('button', { name: '检查样例', exact: true });
  const output = dialog.locator('.workflow-node-test-result-grid pre').last();
  const run = async (data: Record<string, unknown>, message = '当前样例检查通过') => {
    await input.fill(JSON.stringify(data));
    await submit.click();
    await expect(dialog.getByText(message, { exact: true })).toBeVisible();
  };
  return { dialog, input, submit, run, output };
}

test('结束节点按固定字段输出，编辑输入后标记旧结果，取消抽屉保留配置', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  await main
    .locator('tr[data-row-key]')
    .filter({ hasText: 'quick-check' })
    .getByText('编辑草稿', { exact: true })
    .click();
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  await canvas.getByText('结束', { exact: true }).first().click();

  const combo = (name: string) => canvas.getByRole('combobox', { name, exact: true });
  const select = async (name: string, option: string) => {
    await combo(name).press('ArrowDown');
    await canvas
      .locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)')
      .getByTitle(option, { exact: true })
      .click();
  };
  await select('输出方式', '自定义输出字段');
  await canvas.getByRole('button', { name: '添加输出字段' }).click();
  await canvas.getByLabel('输出 1 名称', { exact: true }).fill('result');
  await select('输出 1 来源', '固定值');
  await canvas.getByLabel('输出 1 固定值', { exact: true }).fill('完成归档');
  await canvas.getByText('试运行', { exact: true }).click();

  const { input, submit, run, output, dialog } = await samplePanel(page);
  await input.fill('[]');
  await expect(submit).toBeDisabled();
  await run({ ignore: 123 }, '结束输出计算完成');
  expect(JSON.parse(await output.innerText())).toEqual({ result: '完成归档' });
  await input.fill('{"ignore":234}');
  await expect(dialog).toContainText('旧样例结果');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(canvas.getByLabel('输出 1 固定值', { exact: true })).toHaveValue('完成归档');
  await expect(main).toContainText('未保存');
});

test('连线映射的来源缺失时失败，补齐后仅输出映射字段，关闭检查保留连线', async ({ consolePage: page }) => {
  const { canvas } = await openExpense(page);
  await expect(page.getByTestId('coze-workflow-designer')).toHaveAttribute('aria-busy', 'false');
  const ports = canvas.locator(
    '[data-port-entity-id="port_output_start_success"],[data-port-entity-id="port_input_check_in"]'
  );
  await expect(ports).toHaveCount(2);
  const centers = async () =>
    Promise.all(
      (await ports.all()).map(async (p) => {
        const b = (await p.boundingBox())!;
        return { x: b.x + b.width / 2, y: b.y + b.height / 2 };
      })
    );
  let last = await centers();
  await expect
    .poll(async () => {
      const prev = last;
      last = await centers();
      return JSON.stringify(prev) === JSON.stringify(last);
    })
    .toBe(true);
  const [from, to] = last.sort((a, b) => a.x - b.x);
  await page.mouse.click(from.x + (to.x - from.x) / 3, from.y);
  const panel = canvas.getByRole('region', { name: '连线属性' });
  await expect(panel).toContainText('字段传递');
  await canvas.getByText('试运行', { exact: true }).click();

  const { dialog, run, output } = await samplePanel(page);
  await run({}, '当前样例检查未通过');
  await expect(dialog).toContainText('inputMapping');
  await run({ total: 0, ignored: 50 });
  expect(JSON.parse(await output.innerText())).toEqual({ amount: 0 });
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(panel).toContainText('amount ← total');
  await expect(panel).not.toContainText('类型或空值约束');
  await panel.getByRole('button', { name: '关闭连线属性' }).click();
  await expect(panel).toBeHidden();
});

test('判断规则区分阈值、缺失和类型错误，试运行不写入实例', async ({ consolePage: page }) => {
  const { main, canvas } = await openExpense(page);
  await canvas.getByText('判断金额', { exact: true }).first().click();
  await canvas.getByText('试运行', { exact: true }).click();
  const { dialog, run, output } = await samplePanel(page);
  await run({ amount: 50 });
  await expect(dialog).toContainText('样例选中端口：false');
  expect(JSON.parse(await output.innerText())).toEqual({});
  await run({ amount: '51' }, '当前样例检查未通过');
  await expect(dialog).not.toContainText('样例选中端口');
  await run({ amount: 51 });
  await expect(dialog).toContainText('样例选中端口：true');
  await run({}, '当前样例检查未通过');
  await dialog.getByRole('button', { name: '定位节点' }).click();
  await expect(dialog).toBeHidden();
  await expect(main.getByText('保存草稿', { exact: true })).toBeVisible();
  await expect(canvas.getByRole('combobox', { name: '规则 1 判断字段', exact: true })).toHaveValue('input.amount');
});

test('结束节点输入引用校验类型，样例包含额外字段时仅返回声明的输出', async ({ consolePage: page }) => {
  const { canvas } = await openExpense(page);
  await canvas.getByText('归档', { exact: true }).first().click();
  await canvas.getByText('试运行', { exact: true }).click();
  const { run, dialog, output } = await samplePanel(page);
  await run({ amount: null }, '当前样例检查未通过');
  await expect(dialog).toContainText('end');
  await run({ amount: 30, privateNote: '忽略' }, '结束输出计算完成');
  expect(JSON.parse(await output.innerText())).toEqual({
    action: '直接归档',
    total: 30
  });
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(dialog).toBeHidden();
});

test('发布后手动启动，运行进度、尝试记录和结束输出与映射和阈值一致', async ({ consolePage: page }) => {
  const { main } = await openExpense(page);
  await main.getByText('发布版本', { exact: true }).click();
  const dialog = page.getByRole('dialog').last();
  await dialog.getByText('确定发布', { exact: true }).click();
  await expect(main.getByText('保存草稿', { exact: true })).toBeHidden();
  await main.getByRole('button', { name: '返回', exact: true }).click();
  const target = main.locator('tr[data-row-key]').filter({ hasText: 'expense-check' });
  await target.getByText('启动工作流', { exact: true }).click();
  await dialog.getByText('检查版本', { exact: true }).click();
  await dialog.getByLabel('total', { exact: true }).fill('50');
  await dialog.getByText('确认启动', { exact: true }).click();
  await dialog.getByText('确定启动', { exact: true }).click();
  await dialog.getByText('查看运行详情', { exact: true }).click();
  await expect(main).toContainText('流程已完成');
  await main.getByText('流程进度', { exact: true }).click();
  await main.getByRole('button', { name: '执行详情：归档', exact: true }).click();

  await expect(main).toContainText('此结束路径的输出');
  await expect(main).toContainText('"nodeKey": "finish"');
  await expect(main).not.toContainText('"nodeKey": "review"');
  await expect(main.getByText(/"action": "直接归档"/)).toHaveCount(2);
  await expect(main).toContainText('"total": 50');
  await main.getByText('流程进度', { exact: true }).click();
  await main.getByRole('button', { name: '执行详情：判断金额', exact: true }).click();
  await expect(main).toContainText('冻结动态分支');
  await expect(main.getByText('check-finish-false', { exact: true })).toBeVisible();
  await expect(main.getByText('check-review-true', { exact: true })).toHaveCount(0);
});

test('样例从空对象逐项填写、修改、删除，重复字段和会改变分支的数值不能误报通过', async ({ consolePage: page }) => {
  const { canvas } = await openExpense(page);
  await canvas.getByText('判断金额', { exact: true }).first().click();
  await canvas.getByText('试运行', { exact: true }).click();
  const { dialog, input, submit, run } = await samplePanel(page);
  const add = dialog.getByRole('button', { name: '新增样例输入字段', exact: true });
  const field = (name: string) => dialog.getByLabel(name, { exact: true });
  await add.click();
  await expect(field('样例输入键 1')).toBeFocused();
  await field('样例输入键 1').fill('amount');
  await choose(page, dialog.getByRole('combobox', { name: '样例输入类型 1', exact: true }), '数字');
  await field('样例输入值 1').fill('51');
  expect(JSON.parse(await input.inputValue())).toEqual({ amount: 51 });
  await submit.click();
  await expect(dialog).toContainText('样例选中端口：true');
  await add.click();
  await field('样例输入键 2').fill('amount');
  await expect(submit).toBeDisabled();
  await expect(dialog).toContainText('旧样例结果');
  await dialog.getByRole('button', { name: '删除样例输入 2' }).click();
  await expect(field('样例输入键 1')).toBeFocused();
  await expect(submit).toBeEnabled();
  await dialog.getByRole('button', { name: '删除样例输入 1' }).click();
  await expect(add).toBeFocused();
  await expect(input).toHaveValue('{}');
  for (const [raw, error] of [
    ['{"amount":51,"amount":2}', 'JSON 字段名不能重复'],
    ['{"amount":50.000000000000001}', '超出可保证的数值精度'],
    ['{"amount":1e999}', '超出可保证的数值精度']
  ]) {
    await input.fill(raw);
    await expect(submit).toBeDisabled();
    await expect(dialog).toContainText(error);
    await expect(input).toHaveValue(raw);
    await expect(dialog).toContainText('旧样例结果');
  }
  await run({ amount: 50 });
  await expect(dialog).toContainText('样例选中端口：false');
  await expect(dialog).not.toContainText('旧样例结果');
});

test('节点高级配置保持有误的原文，改为字符串后可保存并回读准确编号', async ({ consolePage: page }) => {
  const { main, canvas } = await openExpense(page);
  const open = async () => {
    await canvas.getByText('判断金额', { exact: true }).first().click();
    await canvas.getByText('高级配置', { exact: true }).first().click();
  };
  await open();
  const raw = canvas.getByLabel('扩展数据 JSON', { exact: true });
  for (const [text, message] of [
    ['{"rule":{"id":1,"id":2}}', 'JSON 字段名不能重复'],
    ['{"id":9007199254740993}', '超出可保证的数值精度']
  ]) {
    await raw.fill(text);
    await expect(raw).toHaveAttribute('aria-invalid', 'true');
    await expect(raw).toHaveValue(text);
    await expect(canvas.getByText(message, { exact: false }).first()).toBeVisible();
  }
  const id = '9007199254740993';
  await raw.fill(JSON.stringify({ id }));
  await expect(raw).not.toHaveAttribute('aria-invalid', 'true');
  await canvas.getByRole('button', { name: '关闭节点属性' }).click();
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(main).toContainText('已保存');
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await main.locator('tr[data-row-key]').filter({ hasText: 'expense-check' }).getByText('编辑草稿').click();
  await open();
  expect(JSON.parse(await raw.inputValue())).toMatchObject({
    id,
    ports: [{ portKey: 'in' }, { portKey: 'true' }, { portKey: 'false' }]
  });
});

async function openTool(page: Page, capabilityCode = 'platform.todo.list-own-open') {
  const { canvas } = await importGraph(
    page,
    [
      node('start', 'START', 10, initial),
      node('lookup', 'TOOL', 20, { capabilityCode, capabilityVersion: 1 }),
      node('end', 'END', 30)
    ],
    [edge('start', 'lookup', 'success'), edge('lookup', 'end', 'success')]
  );
  await canvas.getByText('lookup', { exact: true }).first().click();
  await canvas.getByText('试运行', { exact: true }).click();
  const fields = await samplePanel(page);
  const mode = fields.dialog.getByRole('combobox', { name: '样例检查方式' });
  await expect(mode).toBeEnabled();
  return { ...fields, mode };
}

test('工具节点切换参数解析和只读样例，非法参数不入队，任务轮询失败继续查询原记录', async ({ consolePage: page }) => {
  const { dialog, input, submit, output, mode, run } = await openTool(page);
  await choose(page, mode, '参数解析样例');
  await run({ limit: 1 });
  expect(JSON.parse(await output.innerText())).toEqual({ limit: 1 });
  await choose(page, mode, '只读工具测试');
  await expect(dialog).toContainText('不推进真实工作流实例');
  await run({ limit: 51 }, '当前样例检查未通过');
  await expect(dialog).not.toContainText('样例任务等待完成');
  await input.fill('{"limit":1}');
  await interrupt(page, /\/workflows\/designer\/node-tests\/\d+$/, 'send', 'GET');
  await submit.click();
  const queued = dialog.getByText(/样例任务等待完成/);
  await expect(queued).toBeVisible();
  const job = (await queued.innerText()).match(/\d+$/)?.[0];
  expect(job).toBeTruthy();
  const retry = dialog.getByRole('button', { name: '重试查询' });
  await expect(retry).toBeVisible();
  await expect(dialog).toContainText('样例任务 ' + job + ' 查询失败');
  await retry.click();
  await expect(dialog).toContainText('当前样例检查通过');
  expect(JSON.parse(await output.innerText())).toMatchObject({
    toolCallId: job,
    budgetOverrun: false,
    output: { status: 'OPEN', count: 2, returnedCount: 1, items: [{ id: '201', title: '审核租户初始化配置' }] }
  });
});

test('工具节点未开放只读测试时只允许参数解析', async ({ consolePage: page }) => {
  const { mode, run, output } = await openTool(page, 'document.lookup');
  await mode.press('ArrowDown');
  const menu = await selectMenu(page, mode);
  await expect(menu.locator('.ant-select-item-option')).toHaveCount(1);
  await menu.getByTitle('参数解析样例').click();
  await run({ keyword: '测试' });
  expect(JSON.parse(await output.innerText())).toEqual({ keyword: '测试' });
});

test('只读样例读取当前待办，提交响应丢失再试复用同一个任务，任务中心只有一条', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/todos');
  const rows = page.locator('main tr[data-row-key]');
  await expect(rows).toHaveCount(2);
  await rows.first().getByRole('button', { name: '完成待办' }).click();
  await page.getByRole('dialog').getByRole('button', { name: '确认完成' }).click();
  await expect(rows).toHaveCount(1);
  const { dialog, input, submit, output, mode } = await openTool(page);
  await choose(page, mode, '只读工具测试');
  await input.fill('{"limit":20}');
  await interrupt(page, /\/workflows\/designer\/node-tests$/, 'response');
  await submit.click();
  await expect(dialog).toContainText('请求结果暂时未知');
  await expect(input).toHaveValue('{"limit":20}');
  await submit.click();
  await expect(dialog).toContainText('当前样例检查通过');
  const result = JSON.parse(await output.innerText());
  expect(result.output).toMatchObject({
    status: 'OPEN',
    count: 1,
    returnedCount: 1,
    items: [{ id: '202', title: '确认报表发布版本' }]
  });
  expect(result.output.items[0]).not.toHaveProperty('assigneeId');
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(dialog).toBeHidden();
  await page.locator('main').getByRole('button', { name: '返回', exact: true }).click();
  await openMenu(page, '/platform/async-jobs');
  await page.getByLabel('业务类型').fill('workflow_designer_sample');
  await page.getByRole('button', { name: /查询$/ }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText(result.toolCallId);
  await expect(rows).toContainText('workflow_designer_node_test');
  await rows.getByRole('button', { name: '查看', exact: true }).click();
  const details = page.getByRole('dialog');
  await expect(details).toContainText('THREAD');
  const stored = details.getByRole('group', { name: '执行结果', exact: true });
  await expect(stored).toContainText(result.outputDigest);
  expect(JSON.parse(await stored.innerText())).toEqual({ output: result });
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();
  await expect(rows.getByRole('button', { name: '查看', exact: true })).toBeFocused();
});

test('画布新增工具节点可选能力、检查样例，换能力再保存重开仅允许解析参数', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'quick-check' });
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  const open = async () => {
    await row.getByText('编辑草稿', { exact: true }).click();
    await expect(page.getByTestId('coze-workflow-designer')).toHaveAttribute('aria-busy', 'false');
  };
  const capability = canvas.getByRole('combobox', { name: '工具能力', exact: true });
  async function pick(code: string) {
    await capability.press('ArrowDown');
    await canvas.getByTitle(code + ' · v1 · APP', { exact: true }).click();
    await expect(capability).toHaveAttribute('aria-expanded', 'false');
  }
  await open();
  await canvas.getByText('知道了', { exact: true }).click();
  await canvas.getByText('添加节点', { exact: true }).click();
  await canvas.locator('[draggable="true"]').filter({ hasText: '工具调用' }).last().click();
  await canvas.getByText('尚未配置', { exact: true }).first().click();
  await pick('platform.todo.list-own-open');
  const check = canvas.getByText('试运行', { exact: true });
  await check.click();
  const { dialog, run, output } = await samplePanel(page);
  const mode = dialog.getByRole('combobox', { name: '样例检查方式' });
  await choose(page, mode, '只读工具测试');
  await run({ limit: 2 });
  expect(JSON.parse(await output.innerText()).output.returnedCount).toBe(2);
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(dialog).toBeHidden();
  await pick('document.lookup');
  await expect(main).toContainText('未保存');
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(main).toContainText('已保存');
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await open();
  await canvas.getByText('document.lookup', { exact: true }).first().click();
  await expect(capability).toBeVisible();
  await check.click();
  await expect(dialog).not.toContainText('审核租户初始化配置');
  await mode.press('ArrowDown');
  const menu = await selectMenu(page, mode);
  await expect(menu.locator('.ant-select-item-option')).toHaveCount(1);
  await menu.getByTitle('参数解析样例').click();
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(dialog).toBeHidden();
});

for (const width of [390, 657, 1440])
  test('节点与画布试运行各自回焦，冻结草稿保留当次未保存的阈值和输入 @' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 960 });
    if (width < 768) await page.getByRole('button', { name: '打开导航' }).click();
    const { main, canvas } = await openExpense(page);
    await canvas.getByText('判断金额', { exact: true }).first().click();
    const value = canvas.getByLabel('规则 1 比较值', { exact: true });
    await expect(value).toHaveValue('50');
    await value.fill('75');
    const nodeTrial = canvas.getByRole('button', { name: '试运行此节点' });
    await nodeTrial.click();
    const { dialog, run, input } = await samplePanel(page);
    await run({ amount: 70 });
    await expect(dialog).toContainText('样例选中端口：false');
    const summary = dialog.getByText('查看本次冻结的草稿', { exact: true });
    const draft = dialog.locator('details pre');
    const submitted = dialog.locator('.workflow-node-test-result-grid pre').first();
    await expect(draft).toBeHidden();
    await summary.click();
    const snapshot = await draft.innerText();
    const frozen = JSON.parse(snapshot);
    expect(frozen.flowName).toBe('费用核对');
    const condition = frozen.nodes.find((item: { nodeKey: string }) => item.nodeKey === 'check').config.condition;
    expect(condition.rules[0].builderDefinition).toEqual({
      field: 'input.amount',
      operator: 'GREATER_THAN',
      value: 75
    });
    await input.fill('{"amount":80}');
    await expect(dialog).toContainText('旧样例结果');
    await expect(draft).toHaveText(snapshot);
    expect(JSON.parse(await submitted.innerText())).toEqual({ amount: 70 });
    await summary.press('Space');
    await expect(draft).toBeHidden();
    await summary.press('Enter');
    await expect(draft).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(nodeTrial).toBeFocused();
    await expect(value).toHaveValue('75');
    await expect(main).toContainText('未保存');
    const toolbarTrial = canvas.getByRole('button', { name: '试运行', exact: true });
    await toolbarTrial.press('Enter');
    await expect(dialog).toBeVisible();
    await expect(dialog).toContainText('旧样例结果');
    await expect(input).toHaveValue('{"amount":80}');
    expect(JSON.parse(await submitted.innerText())).toEqual({ amount: 70 });
    await run({ amount: 80 });
    await expect(dialog).toContainText('样例选中端口：true');
    expect(JSON.parse(await submitted.innerText())).toEqual({ amount: 80 });
    await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
    await expect(dialog).toBeHidden();
    await expect(toolbarTrial).toBeFocused();
  });
