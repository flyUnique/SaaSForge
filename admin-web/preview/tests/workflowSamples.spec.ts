import { expect, type Page } from '@playwright/test';
import { choose, test, openMenu } from './console';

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
