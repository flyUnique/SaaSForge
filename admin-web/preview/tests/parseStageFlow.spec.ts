import { expect, type Locator, type Page } from '@playwright/test';
import { test, choose, openMenu } from './console';
import { interrupt } from './mockTransport';
import { readFileSync } from 'node:fs';
import { createFlowCatalog, previewFlow } from '../mocks/parseStageFlow';

const catalog = createFlowCatalog(
  JSON.parse(readFileSync('preview/mocks/parseToolCatalog.json', 'utf8')),
  JSON.parse(readFileSync('preview/mocks/parseStageSchemas.json', 'utf8'))
);

async function editFlow(page: Page, narrow: boolean, stage: '输入校验' | '抽取' = '输入校验') {
  if (narrow) {
    await page.setViewportSize({ width: 657, height: 989 });
    await page.getByRole('button', { name: '打开导航' }).click();
  }
  await openMenu(page, '/platform/file-parsing/profiles');
  const rows = narrow
    ? page.getByRole('region', { name: '解析配置列表' }).getByRole('listitem')
    : page.locator('main tr[data-row-key]');
  const edit = rows.filter({ hasText: '批量文档解析' }).getByRole('button', { name: '编辑', exact: true });
  const drawer = page.getByRole('dialog', { name: /编辑解析配置/ });
  const stageTab = drawer.getByRole('tab', { name: '阶段处理' });
  const open = drawer.getByRole('button', { name: '编排' + stage + ' Flow' });
  const flow = page.getByRole('dialog', { name: /Flow 编排 ·/ });
  const button = (name: string) => flow.getByRole('button', { name, exact: true });
  const preview = button('预览 Tool Flow');
  await edit.click();
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  await expect(drawer).toContainText('草稿 v2');
  await stageTab.click();
  if (stage === '抽取') await drawer.getByRole('button', { name: '选择抽取阶段' }).click();
  const processor = drawer.getByRole('combobox', { name: '处理器', exact: true });
  await choose(page, processor, stage === '抽取' ? 'flow.extract@1' : 'flow.input-validate@1');
  await open.click();
  await expect(flow).toBeVisible();
  return { edit, drawer, stageTab, open, flow, button, preview, processor };
}

test('窄屏节点库收起回到画布，预览主动展示成功与错误，重试清除错误', async ({ consolePage: page }) => {
  const { flow, button, preview, open, drawer, edit } = await editFlow(page, true);
  const library = flow.getByRole('region', { name: 'Flow 节点库' });
  const panel = (name: string) => flow.getByRole('radio', { name });
  await expect(panel('画布')).toBeChecked();
  await button('展开节点库').click();
  await expect(library).toBeVisible();
  await expect(panel('节点库')).toBeChecked();
  await button('收起节点库').click();
  await expect(library).toBeHidden();
  await expect(panel('画布')).toBeChecked();
  await preview.click();
  await expect(panel('属性')).toBeChecked();
  const result = flow.getByRole('region', { name: 'Flow 预览结果' });
  await expect(result).toBeFocused();
  await expect(result).toBeInViewport();
  await expect(result).toContainText('编译预览通过');
  await expect(result).toContainText('静态节点 1 · 动态节点 1 · Tool 尝试 0 · EVAL 0');
  await flow.getByText('节点库', { exact: true }).click();
  await expect(button('收起节点库')).toBeVisible();
  await interrupt(page, /\/tool-flows\/INPUT_VALIDATE\/preview$/, 'send');
  await preview.click();
  await expect(result).toContainText('网络异常');
  await expect(result).not.toContainText('编译预览通过');
  await expect(panel('属性')).toBeChecked();
  await expect(result).toBeFocused();
  await preview.click();
  await expect(result).toContainText('编译预览通过');
  await expect(result).not.toContainText('网络异常');
  await result.press('Escape');
  await expect(flow).toBeHidden();
  await expect(open).toBeFocused();
  await drawer.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(edit).toBeFocused();
});

test('桌面添加节点、重复 ID 阻止完成并清除旧预览，返回再保存定位错误，撤销与重做后完成', async ({
  consolePage: page
}) => {
  const { flow, button, preview, drawer, open } = await editFlow(page, false);
  const library = flow.getByRole('region', { name: 'Flow 节点库' });
  await expect(library).toBeVisible();
  await button('收起节点库').click();
  await expect(library).toBeHidden();
  await button('展开节点库').click();
  await expect(library).toBeVisible();
  const add = button('添加节点');
  await add.click();
  const search = flow.getByRole('searchbox', { name: '搜索可添加的 Flow 节点' });
  await search.fill('没有的节点');
  await expect(flow).toContainText('没有匹配的节点或已加载工具');
  await search.press('Escape');
  await expect(add).toBeFocused();
  await add.click();
  await button('选择 SEQUENCE 节点').click();
  const id = flow.getByRole('textbox', { name: '节点 ID' });
  await expect(id).toHaveValue('sequence_1');
  await preview.click();
  await expect(flow).toContainText('静态节点 2 · 动态节点 2 · Tool 尝试 0 · EVAL 0');
  await id.fill('root');
  await expect(preview).toBeDisabled();
  await expect(flow).not.toContainText('编译预览通过');
  await button('完成编排').click();
  await expect(flow).toContainText('节点 ID 重复');
  await expect(id).toBeFocused();
  await button('检查问题').click();
  await button('定位问题 节点 ID 重复：root').click();
  await expect(id).toBeFocused();
  await button('返回配置').click();
  await expect(open).toBeFocused();
  await drawer.getByRole('button', { name: '保存草稿' }).click();
  await expect(flow).toBeVisible();
  await expect(id).toHaveValue('root');
  await id.fill('step_review');
  await button('撤销').click();
  await expect(id).toHaveValue('root');
  await button('重做').click();
  await expect(id).toHaveValue('step_review');
  await button('完成编排').click();
  await expect(flow).toBeHidden();
  await expect(drawer).toContainText('2 个节点');
});

test('Flow 预览拒绝把固定值当作表达式，选择已注册的布尔表达式后保存重开可回显', async ({ consolePage: page }) => {
  const { flow, preview, button, edit, drawer, stageTab, open } = await editFlow(page, true);
  await button('添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  await flow.getByRole('textbox', { name: '节点 ID' }).fill('step_review');
  await button('添加节点').click();
  await button('选择工具 expression.eval@1').click();
  await expect(flow).toContainText('缺少必填输入 value');
  await expect(preview).toBeDisabled();
  await button('添加 Tool 输入 value').click();
  const fields = flow.getByRole('combobox', { name: 'Tool 输入 value Schema 字段' });
  await fields.press('ArrowDown');
  await fields.fill('sources');
  await expect(page.locator('.ant-select-dropdown:visible')).toContainText('sources');
  await fields.press('Escape');
  const binding = flow.getByRole('combobox', { name: 'Tool 输入 value 绑定类型' });
  await choose(page, binding, '固定值');
  await expect(binding).toBeFocused({ timeout: 2400 });
  await expect(binding).toBeInViewport();
  await button('按 Schema 重新填写 Tool 输入 value 常量').click();
  const flag = flow.getByRole('switch', { name: 'Tool 输入 value 常量' });
  await flag.click();
  await expect(flag).toBeChecked();
  await preview.click();
  await expect(flow).toContainText('必须绑定 BOOLEAN 表达式');
  await expect(flow).not.toContainText('编译预览通过');
  await choose(page, binding, '表达式');
  await expect(binding).toBeFocused({ timeout: 2400 });
  const source = flow.getByRole('textbox', { name: 'Tool 输入 value 表达式', exact: true });
  await expect(source).toHaveValue('true');
  await expect(flow).toContainText('AVIATOR/1/SAFE_V1');
  await expect(flow).not.toContainText('当前 Provider 不支持');
  const result = flow.getByRole('combobox', { name: 'Tool 输入 value 结果类型' });
  await result.press('ArrowDown');
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option-content')).toHaveText(['BOOLEAN']);
  await result.press('Escape');
  await source.fill(' ');
  await expect(preview).toBeDisabled();
  await source.fill('false');
  await expect(preview).toBeEnabled();
  await preview.click();
  const cost = '静态节点 3 · 动态节点 3 · Tool 尝试 1 · EVAL 1';
  await expect(flow).toContainText(cost);
  await button('完成编排').click();
  await expect(drawer).toContainText('3 个节点');
  await drawer.getByRole('button', { name: '保存草稿' }).click();
  await expect(drawer).toContainText('本次尚未校验');
  await drawer.getByRole('button', { name: '取消' }).click();
  await edit.click();
  await stageTab.click();
  await open.click();
  await flow.getByText('节点库', { exact: true }).click();
  await expect(button('选择节点 step_review SEQUENCE')).toBeVisible();
  await button('选择节点 tool_1 TOOL').click();
  await expect(source).toHaveValue('false');
  await preview.click();
  await expect(flow).toContainText(cost);
});

function estimate(stage: string, body: unknown) {
  return previewFlow(catalog, stage, { schemaVersion: 'file-parse-tool-flow/v1', body }).cost;
}
const tool = (id: string, code: string, inputs: Record<string, unknown>, maxAttempts = 1) => ({
  type: 'TOOL',
  id,
  tool: { code, version: '1' },
  inputs,
  parameters: {},
  retry: { maxAttempts }
});
const reference = (pointer: string, from = 'STAGE_INPUT') => ({ type: 'REFERENCE', from, pointer });

test('流程计量按清单上限和工具重试展开，投影阶段按三次执行计量', () => {
  expect(new Set(catalog.stageSchemas.map((item) => item.stage)).size).toBe(13);
  const loop = {
    type: 'FOREACH',
    id: 'each',
    items: reference('/sources'),
    parallelism: 2,
    maximumItems: 3,
    failurePolicy: 'REQUIRE_ALL',
    body: tool('normalize', 'image.normalize', { source: reference('/source', 'ITEM') }, 2)
  };
  expect(estimate('PREPROCESS', loop)).toEqual({
    staticNodes: '2',
    dynamicNodes: '4',
    toolAttempts: '6',
    expressionEvaluations: '0',
    persistedOutputBytes: String(7 * 262144)
  });
  expect(() => estimate('PREPROCESS', { ...loop, maximumItems: 1000 })).toThrow('超过预算');
  expect(() => estimate('PREPROCESS', { ...loop, items: reference('/candidate') })).toThrow('清单');
  const clean = tool('clean', 'builtin.clean', { projection: reference('/projection') });
  expect(estimate('CLEAN', clean)).toMatchObject({
    staticNodes: '1',
    dynamicNodes: '1',
    toolAttempts: '3',
    persistedOutputBytes: String(3 * 262144)
  });
  expect(() => estimate('MAP', clean)).toThrow('不适用于当前阶段');
  expect(() => estimate('CLEAN', { ...clean, retry: { maxAttempts: 2 } })).toThrow('最大尝试次数');
  expect(() => estimate('CLEAN', { ...clean, inputs: {} })).toThrow('缺少必填工具输入');
  expect(() => estimate('CLEAN', { ...clean, inputs: { projection: reference('/missing') } })).toThrow('引用不可用');
});

test('流程计量区分分支的静态节点数、最坏执行分支和表达式求值', () => {
  const condition = {
    type: 'EVAL',
    definition: { providerCode: 'AVIATOR', providerContractVersion: '1', dialectVersion: 'SAFE_V1', source: 'true' },
    inputs: {},
    resultType: 'BOOLEAN'
  };
  const a = tool('a', 'expression.eval', { value: condition });
  const b = tool('b', 'expression.eval', {
    value: { ...condition, definition: { ...condition.definition, source: 'false' } }
  });
  const branch = {
    type: 'SWITCH',
    id: 'select',
    cases: [{ code: 'first', when: condition, body: a }],
    default: { code: 'otherwise', body: b }
  };
  expect(estimate('INPUT_VALIDATE', branch)).toEqual({
    staticNodes: '3',
    dynamicNodes: '2',
    toolAttempts: '1',
    expressionEvaluations: '2',
    persistedOutputBytes: String(262144 + 65536)
  });
  const parallel = {
    type: 'PARALLEL',
    id: 'parallel',
    branches: [
      { code: 'a', body: a },
      { code: 'b', body: b }
    ],
    join: 'ALL'
  };
  expect(estimate('INPUT_VALIDATE', parallel)).toMatchObject({
    staticNodes: '3',
    dynamicNodes: '3',
    toolAttempts: '2',
    expressionEvaluations: '2'
  });
  expect(() => estimate('INPUT_VALIDATE', { ...b, inputs: { value: { type: 'CONSTANT', value: 'true' } } })).toThrow(
    '必须绑定 BOOLEAN 表达式'
  );
  const bad = { ...condition, definition: { ...condition.definition, dialectVersion: 'OLD' } };
  expect(() => estimate('INPUT_VALIDATE', { ...a, inputs: { value: bad } })).toThrow('未注册');
  expect(() => estimate('INPUT_VALIDATE', { ...branch, cases: [{ code: 'first', when: bad, body: a }] })).toThrow(
    '未注册'
  );
});

test('抽取阶段空输出无法通过预览或直接保存，修正处理器后仍可用原草稿版本提交', async ({ consolePage: page }) => {
  const { drawer, flow, button, open, preview, processor } = await editFlow(page, false, '抽取');
  await preview.click();
  const result = flow.getByRole('region', { name: 'Flow 预览结果' });
  await expect(result).toContainText('extractedCandidate');
  await expect(result).not.toContainText('编译预览通过');
  await button('完成编排').click();
  await expect(flow).toBeHidden();
  const save = drawer.getByRole('button', { name: '保存草稿' });
  await save.click();
  await expect(drawer.getByRole('alert').filter({ hasText: 'extractedCandidate' })).toBeVisible();
  await expect(open).toBeEnabled();
  await expect(drawer).toContainText('草稿已修改');
  await choose(page, processor, 'builtin.extract@1');
  await expect(drawer).not.toContainText('extractedCandidate');
  await expect(open).not.toBeVisible();
  await save.click();
  await expect(drawer).toContainText('本次尚未校验');
  await expect(drawer).not.toContainText('草稿已修改');
});

test('节点间传递常量时允许合法对象，不能借引用绕过抽取字段格式和投影要求', () => {
  const chain = (value: unknown, pointer = '') => ({
    type: 'SEQUENCE',
    id: 'root',
    steps: [{ type: 'SEQUENCE', id: 'fixed', steps: [], yield: { type: 'CONSTANT', value } }],
    yield: { ...reference(pointer, 'NODE_OUTPUT'), node: 'fixed' }
  });
  expect(estimate('INPUT_VALIDATE', chain({}))).toMatchObject({ staticNodes: '2' });
  const payload = { extractedCandidate: { title: 'demo' }, sourceArtifactIds: ['123'] };
  expect(estimate('EXTRACT', chain({ result: payload }, '/result'))).toMatchObject({ dynamicNodes: '2' });
  expect(() => estimate('EXTRACT', chain({ ...payload, sourceArtifactIds: ['abc'] }))).toThrow('sourceArtifactIds');
  expect(() => estimate('EXTRACT', chain({ ...payload, extra: 'x' }))).toThrow('extra');
  expect(() => estimate('CLEAN', chain({}))).toThrow('projection');
  expect(() => estimate('INPUT_VALIDATE', chain({}, '/missing'))).toThrow('类型');
});

test('阶段输出的长整数和高精度小数在预览、保存、重开和重新校验后不被截断', async ({ consolePage: page }) => {
  const { drawer, flow, button, preview, stageTab, open, edit } = await editFlow(page, false);
  const raw = flow.getByLabel('顺序输出 yield 常量 JSON 源码');
  const showSource = async () => {
    await flow.getByRole('region', { name: '顺序输出 yield 常量' }).locator('details > summary').click();
    await expect(raw).toBeVisible();
  };
  await showSource();
  const overBudget = '{"weight":1e300000}';
  await raw.fill(overBudget);
  await preview.click();
  await expect(flow).toContainText('数值展开后超出长度限制');
  await expect(raw).toHaveValue(overBudget);
  const source = '{"externalId":9007199254740993,"weight":0.123456789012345678901}';
  await raw.fill(source);
  await preview.click();
  await expect(flow).toContainText('编译预览通过');
  await button('完成编排').click();
  await interrupt(page, /\/profiles\/demo-batch-document\/draft$/, 'response', 'PUT');
  await drawer.getByRole('button', { name: '保存草稿' }).click();
  await expect(drawer).toContainText('已核对到与输入一致的草稿');
  await expect(drawer).toContainText('本次尚未校验');
  await drawer.getByRole('button', { name: '取消' }).click();
  await edit.click();
  await stageTab.click();
  await open.click();
  await showSource();
  await expect(raw).toHaveValue(source);
  await preview.click();
  await expect(flow).toContainText('编译预览通过');
  await button('完成编排').click();
  await drawer.getByText('打开完整编辑').click();
  const main = page.locator('main');
  await main.getByRole('button', { name: '校验草稿' }).click();
  await expect(main).toContainText('草稿校验通过');
});

for (const narrow of [false, true]) {
  test(`画布缩放按钮遵守滚轮范围，适应与自动布局恢复可操作视图 ${narrow ? '窄屏' : '桌面'}`, async ({
    consolePage: page
  }) => {
    const { flow, button, preview, open } = await editFlow(page, narrow);
    const scale = flow.getByLabel('画布缩放比例');
    const minus = button('缩小');
    const plus = button('放大');
    await button('适应画布').click();
    await expect(scale).toHaveText('100%');
    for (let i = 0; i < 8; i++) await minus.click();
    await expect(scale).toHaveText('25%');
    await expect(minus).toBeDisabled();
    await expect(minus).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(scale).toHaveText('25%');
    await plus.click();
    await expect(scale).toHaveText('35%');
    await expect(minus).toBeEnabled();
    await button('适应画布').click();
    await expect(scale).toHaveText('100%');
    for (let i = 0; i < 10; i++) await plus.press('Enter');
    await expect(scale).toHaveText('200%');
    await expect(plus).toBeDisabled();
    await expect(plus).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(scale).toHaveText('200%');
    await flow.getByRole('region', { name: /Flow 画布/ }).hover({ position: { x: 50, y: 60 } });
    await page.keyboard.down('Control');
    try {
      await page.mouse.wheel(0, 100);
      await expect(plus).toBeEnabled();
      await expect(scale).not.toHaveText('200%');
    } finally {
      await page.keyboard.up('Control');
    }
    await button('自动布局').click();
    await expect(scale).toHaveText('100%');
    await expect(plus).toBeEnabled();
    await preview.click();
    await expect(flow.getByRole('region', { name: 'Flow 预览结果' })).toContainText('编译预览通过');
    await button('返回配置').click();
    await expect(open).toBeFocused();
  });
}

test('画布视口变窄、隐藏后变宽保留手动缩放和视野中心，关闭选择层回到节点', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  const scale = flow.getByLabel('画布缩放比例');
  const add = button('在 root 添加节点');
  const root = button('配置 流程步骤 root');
  await button('放大').click();
  await expect(scale).toHaveText('110%');
  const centerOffset = () =>
    add.evaluate((el) => {
      const rect = el.getBoundingClientRect();
      const region = el.closest('[role="region"]')!.getBoundingClientRect();
      return Math.round(rect.x + rect.width / 2 - (region.x + region.width / 2));
    });
  // Measure screen coordinates only after the modal has finished scaling in.
  await expect(flow).toHaveCSS('transform', 'none');
  const initial = await centerOffset();
  await page.setViewportSize({ width: 390, height: 800 });
  await expect(add).toBeInViewport({ ratio: 1 });
  await expect(scale).toHaveText('110%');
  await add.click();
  await flow.getByRole('searchbox', { name: '搜索可添加的 Flow 节点' }).press('Escape');
  await expect(add).toBeFocused();
  await root.click();
  await expect(flow.getByRole('textbox', { name: '节点 ID' })).toHaveValue('root');
  await page.setViewportSize({ width: 657, height: 989 });
  await flow.getByText('画布', { exact: true }).click();
  await expect(scale).toHaveText('110%');
  await expect(add).toBeInViewport({ ratio: 1 });
  await expect.poll(async () => Math.abs((await centerOffset()) - initial)).toBeLessThanOrEqual(1);
});

test('嵌套画布自动布局与适应后每个加号均可直接点中，顺序输出不被工具栏遮挡', async ({ consolePage: page }) => {
  const { flow, button, preview } = await editFlow(page, true);
  await page.setViewportSize({ width: 390, height: 800 });
  await button('适应画布').click();
  const canvas = flow.getByRole('region', { name: /Flow 画布/ });
  const visibleAdditions = () =>
    canvas.getByRole('button', { name: /^在 .* 添加节点$/ }).evaluateAll((buttons) =>
      buttons.map((button) => {
        const b = button.getBoundingClientRect();
        return button.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2));
      })
    );
  for (const [index, name] of ['root', 'sequence_1 的顺序输出'].entries()) {
    await button(`在 ${name} 添加节点`).click();
    await button('选择 SEQUENCE 节点').click();
    await expect(flow.getByRole('textbox', { name: '节点 ID' })).toHaveValue(`sequence_${index + 1}`);
    await flow.getByText('画布', { exact: true }).click();
    await expect.poll(visibleAdditions).toEqual(Array(index === 0 ? 3 : 5).fill(true));
  }
  for (const action of ['适应画布', '自动布局']) {
    await button(action).click();
    await expect.poll(visibleAdditions).toEqual(Array(5).fill(true));
  }
  await preview.click();
  await expect(flow.getByRole('region', { name: 'Flow 预览结果' })).toContainText('静态节点 3 · 动态节点 3');
});

test('键盘选中画布与结构列表的节点后进入对应属性，鼠标点击和新增同样可继续编辑', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  const inspector = flow.getByRole('region', { name: 'Flow 属性' });
  const inspect = async (value: string) => {
    await expect(inspector.getByRole('textbox', { name: '节点 ID' })).toHaveValue(value);
    await expect(inspector).toBeFocused();
    await expect(inspector).toBeInViewport();
  };
  await button('配置 流程步骤 root').press('Enter');
  await inspect('root');
  await flow.getByText('节点库', { exact: true }).click();
  const library = flow.getByRole('region', { name: 'Flow 节点库' });
  await library.getByRole('button', { name: '添加 SEQUENCE 节点' }).click();
  await inspect('sequence_1');
  await flow.getByText('节点库', { exact: true }).click();
  await button('选择节点 root SEQUENCE').press('Space');
  await inspect('root');
  const canvas = () => flow.getByText('画布', { exact: true }).click();
  await canvas();
  await button('配置 步骤组 sequence_1').press('Space');
  await inspect('sequence_1');
  await canvas();
  await button('配置 流程步骤 root').click();
  await inspect('root');
  await canvas();
  await button('配置 顺序输出 sequence_1').click();
  await inspect('sequence_1');
});

test('按 Tab 访问放大画布自动平移到焦点，输出节点加号根据所属步骤区分', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  await page.setViewportSize({ width: 390, height: 800 });
  await button('在 root 添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  await flow.getByText('画布', { exact: true }).click();
  await button('在 sequence_1 添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  await flow.getByText('画布', { exact: true }).click();
  const canvas = flow.getByRole('region', { name: /Flow 画布/ });
  const plus = button('放大');
  for (let i = 0; i < 18 && (await plus.isEnabled()); i++) await plus.click();
  const scale = flow.getByLabel('画布缩放比例');
  await expect(scale).toHaveText('200%');
  const buttons = canvas.getByRole('button', { name: /^配置 |^在 .* 添加节点$/ });
  await expect(buttons).toHaveCount(10);
  await canvas.focus();
  for (const target of await buttons.all()) {
    await page.keyboard.press('Tab');
    await expect(target).toBeFocused();
    await expect(target).toBeInViewport();
    await target.click({ trial: true });
    await expect(scale).toHaveText('200%');
  }
  await button('适应画布').click();
  for (const owner of ['sequence_1', 'sequence_2']) {
    const add = button(`在 ${owner} 的顺序输出 添加节点`);
    await add.click();
    await flow.getByRole('searchbox', { name: '搜索可添加的 Flow 节点' }).press('Escape');
    await expect(add).toBeFocused();
  }
});

test('桌面画布拖动保留选中项与节点配置，自动布局恢复位置后仍可点击属性', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, false);
  await button('在 root 添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  const id = flow.getByRole('textbox', { name: '节点 ID' });
  await expect(id).toHaveValue('sequence_1');
  await button('配置 流程步骤 root').click();
  await expect(id).toHaveValue('root');
  const step = button('配置 步骤组 sequence_1');
  const position = () =>
    step.evaluate((el) => {
      const r = el.getBoundingClientRect();
      return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
    });
  await button('适应画布').click();
  const original = await position();
  await page.mouse.move(original.x, original.y);
  await page.mouse.down();
  await page.mouse.move(original.x + 55, original.y + 24, { steps: 12 });
  await page.mouse.up();
  await expect.poll(async () => (await position()).x - original.x).toBeGreaterThan(32);
  await expect(id).toHaveValue('root');
  await button('自动布局').click();
  await expect.poll(position).toEqual(original);
  await step.click();
  await expect(id).toHaveValue('sequence_1');
  await expect(flow.getByRole('region', { name: 'Flow 属性' })).toBeFocused();
});

test('删除快捷键只在画布自身生效，工具栏和其他节点的加号不会误删当前步骤', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, false);
  await button('在 root 添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  const step = button('选择节点 sequence_1 SEQUENCE');
  const id = flow.getByRole('textbox', { name: '节点 ID' });
  await expect(id).toHaveValue('sequence_1');
  for (const name of ['适应画布', '在 root 添加节点', '配置 流程步骤 root', '缩小']) {
    await button(name).press('Delete');
    await expect(id).toHaveValue('sequence_1');
    await expect(step).toBeVisible();
  }
  await flow.getByRole('region', { name: /Flow 画布/ }).press('Delete');
  await expect(id).toHaveValue('root');
  await expect(step).toHaveCount(0);
  await button('撤销').click();
  await expect(id).toHaveValue('sequence_1');
  await expect(step).toBeVisible();
});

test('窄屏属性可删除嵌套步骤组，取消或 Esc 保留，确认后回到父级，可撤销重做', async ({ consolePage: page }) => {
  const { flow, button, preview } = await editFlow(page, true);
  await page.setViewportSize({ width: 390, height: 800 });
  for (let i = 1; i <= 2; i++) {
    await button('添加节点').click();
    await button('选择 SEQUENCE 节点').click();
    await expect(flow.getByRole('textbox', { name: '节点 ID' })).toHaveValue(`sequence_${i}`);
  }
  await flow.getByText('画布', { exact: true }).click();
  await button('配置 步骤组 sequence_1').click();
  const remove = button('删除节点 sequence_1');
  const inspector = flow.getByRole('region', { name: 'Flow 属性' });
  const id = inspector.getByRole('textbox', { name: '节点 ID' });
  const popup = page.getByRole('tooltip').filter({ hasText: '删除节点“sequence_1”' });
  const cancel = popup.getByRole('button', { name: '取消' });
  for (const action of ['escape', 'cancel', 'confirm']) {
    await remove.click();
    await expect(cancel).toBeFocused();
    await expect(popup).toBeInViewport();
    if (action === 'confirm') {
      await popup.getByRole('button', { name: '删除', exact: true }).click();
      break;
    }
    if (action === 'escape') await page.keyboard.press('Escape');
    else await cancel.click();
    await expect(popup).toBeHidden();
    await expect(remove).toBeFocused();
    await expect(id).toHaveValue('sequence_1');
  }
  await expect(id).toHaveValue('root');
  await expect(inspector).toBeFocused();
  await expect(button('删除节点 root')).toHaveCount(0);
  await button('撤销').click();
  await expect(id).toHaveValue('sequence_1');
  await expect(button('上移 sequence_2')).toBeVisible();
  await button('重做').click();
  await expect(id).toHaveValue('root');
  await expect(button('上移 sequence_2')).toHaveCount(0);
  await preview.click();
  await expect(flow.getByRole('region', { name: 'Flow 预览结果' })).toContainText('静态节点 1 · 动态节点 1');
});

test('撤销和重做耗尽时焦点仍在设计工具栏，回车不会意外反转上一步', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  await button('添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  for (const [action, id] of [
    ['撤销', 'root'],
    ['重做', 'sequence_1']
  ] as const) {
    await button(action).press('Enter');
    await expect(button(action)).toBeDisabled();
    await expect(flow.getByLabel('Flow 设计工具栏')).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(flow.getByRole('textbox', { name: '节点 ID' })).toHaveValue(id);
  }
});

test('长节点名的删除确认在窄屏可完整阅读，取消后仍保持原输入', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  await page.setViewportSize({ width: 390, height: 800 });
  await button('添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  const id = flow.getByRole('textbox', { name: '节点 ID' });
  const name = 'sequence_for_nested_invoice_group_202612_review_before_export';
  await id.fill(name);
  const remove = button('删除节点 ' + name);
  await remove.click();
  const popup = page.getByRole('tooltip').filter({ hasText: name });
  const cancel = popup.getByRole('button', { name: '取消' });
  await expect(cancel).toBeFocused();
  await expect(popup).toBeInViewport({ ratio: 1 });
  expect(await popup.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  await expect(popup.getByRole('button', { name: '删除', exact: true })).toBeInViewport({ ratio: 1 });
  await cancel.click();
  await expect(remove).toBeFocused();
  await expect(id).toHaveValue(name);
});

for (const [action, height] of [
  ['返回配置', 800],
  ['完成编排', 860],
  ['Escape', 860]
] as const) {
  test(`缩窄窗口关闭编排后，原入口不会被抽屉底栏挡住 ${action}`, async ({ consolePage: page }) => {
    const { flow, button, open } = await editFlow(page, true);
    await page.setViewportSize({ width: 390, height });
    if (action === 'Escape') await button('返回配置').press('Escape');
    else await button(action).click();
    await expect(flow).toBeHidden();
    await expect(open).toBeFocused();
    await expect(open).toBeInViewport({ ratio: 1 });
    await expect
      .poll(() =>
        open.evaluate((el) => {
          const rect = el.getBoundingClientRect();
          return el.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
        })
      )
      .toBe(true);
    await page.keyboard.press('Enter');
    await expect(flow).toBeVisible();
  });
}

test('节点选择层无匹配项时正反向 Tab 留在搜索与关闭之间，不触发背后的流程快捷键', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  await button('在 root 添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  await flow.getByText('画布', { exact: true }).click();
  const add = button('在 root 添加节点');
  await add.press('Enter');
  const picker = flow.getByRole('dialog', { name: '选择 Flow 节点' });
  const search = picker.getByRole('searchbox');
  const close = button('关闭 Flow 节点选择器');
  await search.fill('没有匹配的步骤类型');
  await expect(picker.getByRole('status')).toContainText('没有匹配');
  await search.press('Tab');
  await expect(close).toBeFocused({ timeout: 2300 });
  await close.press('Control+z');
  await expect(picker).toBeVisible();
  await close.press('Shift+Tab');
  await expect(search).toBeFocused();
  await search.fill('');
  await search.press('Shift+Tab');
  await expect(close).toBeFocused();
  await close.press('Shift+Tab');
  const last = picker.getByRole('button').last();
  await expect(last).toBeFocused();
  await expect(last).toBeInViewport();
  await last.press('Tab');
  await expect(close).toBeFocused();
  await close.press('Escape');
  await expect(picker).toBeHidden();
  await expect(add).toBeFocused();
  await expect(button('在 sequence_1 添加节点')).toBeVisible();
  await expect(button('重做')).toBeDisabled();
});

async function twoSequenceSteps(page: Page) {
  const { flow, button } = await editFlow(page, true);
  const canvas = flow.getByRole('region', { name: /Flow 画布/ });
  const add = button('在 root 添加节点');
  const chooseStep = async (id: string) => {
    await button('选择 SEQUENCE 节点').click();
    await expect(flow.getByRole('textbox', { name: '节点 ID' })).toHaveValue(id);
    await flow.getByText('画布', { exact: true }).click();
    await expect(button('在 ' + id + ' 添加节点')).toBeVisible();
  };
  for (const step of ['sequence_1', 'sequence_2']) {
    await add.click();
    await chooseStep(step);
  }
  const picker = flow.getByRole('dialog', { name: '选择 Flow 节点' });
  async function openEdge(source: Locator, target: Locator, description: string) {
    const from = await source.evaluate((el) => el.closest('.x6-node')!.getAttribute('data-cell-id'));
    const to = await target.evaluate((el) => el.closest('.x6-node')!.getAttribute('data-cell-id'));
    const edge = canvas.locator('.x6-edge[data-cell-id="' + from + '->' + to + '"] path[cursor="pointer"]');
    // A straight vertical path has a zero-width bounding box, but its stroke receives pointer events.
    const point = await edge.evaluate((el) => {
      const { x, y, width, height } = el.getBoundingClientRect();
      return {
        x: x + width / 2,
        y: y + height / 2,
        hit: document.elementFromPoint(x + width / 2, y + height / 2) === el
      };
    });
    expect(point.hit).toBe(true);
    await page.mouse.dblclick(point.x, point.y);
    await expect(picker).toContainText('添加至 ' + description);
    await expect(picker.getByRole('searchbox')).toBeFocused();
  }
  const order = async () =>
    canvas
      .getByRole('button', { name: /^在 sequence_\d+ 添加节点$/ })
      .evaluateAll((buttons) =>
        buttons
          .sort((a, b) => a.getBoundingClientRect().y - b.getBoundingClientRect().y)
          .map((b) => b.getAttribute('aria-label')?.split(' ')[1])
      );
  return { add, button, canvas, chooseStep, flow, openEdge, order, picker };
}

test('双击顺序连线能在两个步骤组间插入，Esc 和关闭回到来源，撤销重做保留顺序', async ({ consolePage: page }) => {
  const { button, chooseStep, openEdge, order, picker } = await twoSequenceSteps(page);
  const source = button('在 sequence_1 的顺序输出 添加节点');
  const target = button('在 sequence_2 添加节点');
  for (const action of ['Escape', '关闭']) {
    await openEdge(source, target, 'sequence_1 · 之后');
    if (action === 'Escape') await page.keyboard.press('Escape');
    else await button('关闭 Flow 节点选择器').click();
    await expect(picker).toBeHidden();
    await expect(source).toBeFocused({ timeout: 2200 });
    await expect(source).toBeInViewport();
  }
  await expect(source).toHaveAttribute('aria-keyshortcuts', 'Shift+Enter');
  await source.press('Shift+Enter');
  await expect(picker).toContainText('添加至 sequence_1 · 之后');
  await page.keyboard.press('Escape');
  await expect(source).toBeFocused();
  await openEdge(source, target, 'sequence_1 · 之后');
  await chooseStep('sequence_3');
  await expect.poll(order).toEqual(['sequence_1', 'sequence_3', 'sequence_2']);
  await button('撤销').click();
  await expect.poll(order).toEqual(['sequence_1', 'sequence_2']);
  await button('重做').click();
  await expect.poll(order).toEqual(['sequence_1', 'sequence_3', 'sequence_2']);
});

test('双击入口连线与首个加号的快捷键均能在第一步之前插入，重做后首步仍可插入', async ({ consolePage: page }) => {
  const { add, button, chooseStep, openEdge, order, picker } = await twoSequenceSteps(page);
  await openEdge(add, button('在 sequence_1 添加节点'), 'sequence_1 · 之前');
  await page.keyboard.press('Escape');
  await expect(add).toBeFocused();
  await expect(add).toHaveAttribute('aria-keyshortcuts', 'Shift+Enter');
  await add.press('Shift+Enter');
  await expect(picker).toContainText('添加至 sequence_1 · 之前');
  await chooseStep('sequence_3');
  const inserted = ['sequence_3', 'sequence_1', 'sequence_2'];
  await expect.poll(order).toEqual(inserted);
  await button('撤销').click();
  await expect.poll(order).toEqual(['sequence_1', 'sequence_2']);
  await button('重做').click();
  await expect.poll(order).toEqual(inserted);
  await openEdge(add, button('在 sequence_3 添加节点'), 'sequence_3 · 之前');
  await page.keyboard.press('Escape');
  await expect(add).toBeFocused();
});

test('点击空步骤组的添加步骤可插入组内，撤销恢复入口，不误入相邻组', async ({ consolePage: page }) => {
  const { button, canvas, chooseStep, openEdge, order, picker } = await twoSequenceSteps(page);
  const labels = canvas.getByText('添加步骤', { exact: true });
  const first = button('在 sequence_1 添加节点');
  const inner = button('在 sequence_3 添加节点');
  await expect(labels).toHaveCount(2);
  const clickLabel = async () => {
    await labels.first().click({ position: { x: 5, y: 6 }, timeout: 3300 });
    await expect(picker).toContainText('添加至 sequence_1 · 内部');
    await expect(picker.getByRole('searchbox')).toBeFocused();
  };
  await clickLabel();
  await page.keyboard.press('Escape');
  await expect(first).toBeFocused();
  await clickLabel();
  await chooseStep('sequence_3');
  await expect.poll(order).toEqual(['sequence_1', 'sequence_3', 'sequence_2']);
  await openEdge(first, inner, 'sequence_3 · 之前');
  await page.keyboard.press('Escape');
  await expect(first).toBeFocused();
  await button('撤销').click();
  await expect(inner).toBeHidden();
  await expect(labels).toHaveCount(2);
  await first.press('Enter');
  await expect(picker).toContainText('添加至 sequence_1 · 内部');
});

test('流程步骤用键盘连续排序时焦点随步骤移动，边界再次回车不反向操作', async ({ consolePage: page }) => {
  const { add, button, chooseStep, flow, order } = await twoSequenceSteps(page);
  await add.click();
  await chooseStep('sequence_3');
  await button('配置 流程步骤 root').click();
  const down = button('下移 sequence_1');
  const up = button('上移 sequence_1');
  const sequence = () =>
    flow
      .getByRole('button', { name: /^下移 sequence_/ })
      .evaluateAll((items) => items.map((el) => el.getAttribute('aria-label')?.split('_')[1]));
  await down.press('Enter');
  await expect.poll(sequence).toEqual(['2', '1', '3']);
  await expect(down).toBeFocused({ timeout: 2200 });
  await page.keyboard.press('Enter');
  await expect.poll(sequence).toEqual(['2', '3', '1']);
  await expect(down).toBeDisabled();
  await expect(down).toBeFocused();
  await expect(down).toBeInViewport({ ratio: 1 });
  await page.keyboard.press('Enter');
  await expect.poll(sequence).toEqual(['2', '3', '1']);
  await up.press('Space');
  await expect(up).toBeFocused();
  await page.keyboard.press('Space');
  await expect.poll(sequence).toEqual(['1', '2', '3']);
  await expect(up).toBeFocused();
  await expect(up).toBeDisabled();
  await flow.getByText('画布', { exact: true }).click();
  await button('撤销').click();
  await expect.poll(order).toEqual(['sequence_2', 'sequence_1', 'sequence_3']);
  await button('重做').click();
  await expect.poll(order).toEqual(['sequence_1', 'sequence_2', 'sequence_3']);
});

test('遍历参数超出整数范围时切换节点仍定位原字段，撤销和重开保留上限', async ({ consolePage: page }) => {
  const { flow, button, preview, drawer, open } = await editFlow(page, false);
  await button('添加节点').click();
  await button('选择 FOREACH 节点').click();
  const parallel = flow.getByRole('spinbutton', { name: '页并发上限' });
  const limit = flow.getByRole('spinbutton', { name: '集合项数上限' });
  const finish = button('完成编排');
  for (const [field, bad, valid] of [
    [parallel, '33', '32'],
    [parallel, '', '32'],
    [limit, '2.5', '10000'],
    [limit, '0', '10000']
  ] as const) {
    await field.fill(bad);
    await field.press('Tab');
    await expect(field).toHaveValue(bad, { timeout: 1800 });
    await expect(preview).toBeDisabled();
    await button('选择节点 root SEQUENCE').click();
    await finish.click();
    await expect(field).toBeFocused({ timeout: 2100 });
    await expect(field).toBeInViewport();
    await expect(field).toHaveValue(bad);
    await field.fill(valid);
  }
  await button('撤销').click();
  await expect(limit).toHaveValue('0');
  await button('重做').click();
  await expect(limit).toHaveValue('10000');
  await finish.click();
  await expect(flow).toBeHidden();
  await expect(drawer).toContainText('3 个节点');
  await open.click();
  await button('选择节点 foreach_1 FOREACH').click();
  await expect(parallel).toHaveValue('32');
  await expect(limit).toHaveValue('10000');
  await limit.fill('');
  await finish.click();
  await expect(flow).toBeHidden();
  await open.click();
  await button('选择节点 foreach_1 FOREACH').click();
  await expect(limit).toHaveValue('');
});

test('工具重试次数以所选工具上限为准，返回配置后再次完成仍能定位并修正', async ({ consolePage: page }) => {
  const { flow, button, preview, drawer } = await editFlow(page, true);
  await button('添加节点').click();
  await button('选择工具 expression.eval@1').click();
  const attempts = flow.getByRole('spinbutton', { name: '最大尝试次数' });
  await attempts.fill('2');
  await attempts.press('Tab');
  await expect(attempts).toHaveValue('2', { timeout: 1800 });
  await expect(preview).toBeDisabled();
  await button('返回配置').click();
  await drawer.getByRole('button', { name: '保存草稿' }).click();
  await expect(attempts).toBeFocused({ timeout: 2300 });
  await expect(attempts).toBeInViewport();
  await expect(attempts).toHaveValue('2');
  await attempts.fill('1');
  await expect(flow).not.toContainText('最大尝试次数必须');
  await button('添加 Tool 输入 value').click();
  await choose(page, flow.getByRole('combobox', { name: 'Tool 输入 value 绑定类型' }), '表达式');
  await expect(preview).toBeEnabled();
  await preview.click();
  await expect(flow).toContainText('编译预览通过');
});

test('备用分支验收保留非法计数和高精度置信度，纠正或清空后重开不改值', async ({ consolePage: page }) => {
  const { flow, button, preview, drawer, edit, stageTab, open } = await editFlow(page, false);
  await button('添加节点').click();
  await button('选择 FALLBACK 节点').click();
  const enable = flow.getByRole('switch', { name: '分支 1 质量验收' });
  await enable.click();
  const count = flow.getByRole('spinbutton', { name: /备用验收 最少字段数/ });
  const length = flow.getByRole('spinbutton', { name: /备用验收 最少文本长度/ });
  const confidence = flow.getByRole('textbox', { name: /备用验收 最低置信度/ });
  const finish = button('完成编排');
  for (const [field, bad, valid] of [
    [count, '-1', '0'],
    [length, '2147483648', '2147483647'],
    [length, '2.1', ''],
    [confidence, '1.00000000000000001', '0.99999999999999999']
  ] as const) {
    await field.fill(bad);
    await field.press('Tab');
    await expect(field).toHaveValue(bad, { timeout: 1800 });
    await expect(preview).toBeDisabled({ timeout: 1800 });
    await finish.click();
    await expect(field).toBeFocused({ timeout: 2000 });
    await expect(field).toBeInViewport();
    await field.fill(valid);
    await expect(preview).toBeEnabled();
  }
  await finish.click();
  await expect(flow).toBeHidden();
  await open.click();
  await button('选择节点 fallback_1 FALLBACK').click();
  await expect(count).toHaveValue('0');
  await expect(length).toHaveValue('');
  await expect(confidence).toHaveValue('0.99999999999999999');
  await button('选择节点 fallback_1.primary TOOL').click();
  await choose(page, flow.getByRole('combobox', { name: 'Tool 版本' }), 'expression.eval@1');
  await button('添加 Tool 输入 value').click();
  await choose(page, flow.getByRole('combobox', { name: 'Tool 输入 value 绑定类型' }), '表达式');
  await preview.click();
  await expect(flow).toContainText('编译预览通过');
  await finish.click();
  await drawer.getByRole('button', { name: '保存草稿' }).click();
  await expect(drawer).toContainText('本次尚未校验');
  await drawer.getByRole('button', { name: '取消' }).click();
  await edit.click();
  await stageTab.click();
  await open.click();
  await button('选择节点 fallback_1 FALLBACK').click();
  await expect(confidence).toHaveValue('0.99999999999999999');
  await expect(count).toHaveValue('0');
  await confidence.fill('-1e-400');
  await expect(preview).toBeDisabled();
  await enable.click();
  await expect(confidence).toBeHidden();
  await expect(preview).toBeEnabled();
  await enable.click();
  await expect(confidence).toHaveValue('');
});

test('备用分支验收按所在分支定位，同名字段互不覆盖', async ({ consolePage: page }) => {
  const { flow, button, open } = await editFlow(page, true);
  await button('添加节点').click();
  await button('选择 FALLBACK 节点').click();
  await button('添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  const select = async () => {
    await flow.getByText('节点库', { exact: true }).click();
    await expect(flow.getByRole('radio', { name: '节点库' })).toBeChecked();
    await button('选择节点 fallback_1 FALLBACK').click();
  };
  await select();
  const confidence = (branch: number) =>
    flow.getByRole('textbox', { name: '分支 ' + branch + ' 备用验收 最低置信度', exact: true });
  for (const [index, value] of [
    [1, '0.2'],
    [2, '1.001']
  ] as const) {
    await flow.getByRole('switch', { name: '分支 ' + index + ' 质量验收' }).click();
    await confidence(index).fill(value);
  }
  const finish = button('完成编排');
  await finish.click();
  await expect(confidence(2)).toBeFocused({ timeout: 2000 });
  await expect(confidence(2)).toBeInViewport();
  await expect(flow).toContainText('分支 2 最低置信度');
  await confidence(2).fill('100e-2');
  await finish.click();
  await expect(flow).toBeHidden();
  await open.click();
  await select();
  await expect(confidence(1)).toHaveValue('0.2');
  await expect(confidence(2)).toHaveValue('100e-2');
});

async function sourceIndex(page: Page, flow: Locator, label: string) {
  const select = flow.getByRole('combobox', { name: label + ' Schema 字段', exact: true });
  await select.fill('sources/{index}/height');
  await page
    .locator('.ant-select-dropdown:visible')
    .getByTitle(/^\/sources\/\{index\}\/height ·/)
    .click();
  const index = flow.getByRole('spinbutton', { name: label + ' 数组位置 2', exact: true });
  await expect(index).toHaveValue('0');
  return index;
}

test('数组位置超界、清空和小数均保留当前来源，修正后回读精确路径', async ({ consolePage: page }) => {
  const { flow, button, preview, open } = await editFlow(page, false);
  await button('添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  await choose(page, flow.getByRole('combobox', { name: '顺序输出 yield 绑定类型' }), '引用数据');
  const position = await sourceIndex(page, flow, '顺序输出 yield');
  for (const value of ['10000', '2.5', '-1', '']) {
    await position.fill(value);
    await position.press('Tab');
    await expect(position).toHaveValue(value, { timeout: 1800 });
    await expect(preview).toBeDisabled();
    await expect(flow).toContainText('请输入 0 至 9999 的整数');
  }
  await button('选择节点 root SEQUENCE').click();
  await expect(preview).toBeDisabled();
  await button('完成编排').click();
  await expect(position).toHaveValue('');
  await expect(position).toBeFocused();
  await position.fill('9999');
  await expect(preview).toBeEnabled();
  await expect(flow).toContainText('JSON Pointer: /sources/9999/height');
  await button('完成编排').click();
  await expect(flow).toBeHidden();
  await open.click();
  await button('选择节点 sequence_1 SEQUENCE').click();
  await expect(position).toHaveValue('9999');
});

test('数组位置无效时切到表达式释放原引用错误，切回不带入旧下标', async ({ consolePage: page }) => {
  const { flow, button, preview } = await editFlow(page, true);
  await button('添加节点').click();
  await button('选择工具 expression.eval@1').click();
  await button('添加 Tool 输入 value').click();
  const index = await sourceIndex(page, flow, 'Tool 输入 value');
  await index.fill('10000');
  await expect(preview).toBeDisabled({ timeout: 2000 });
  const kind = flow.getByRole('combobox', { name: 'Tool 输入 value 绑定类型' });
  await choose(page, kind, '表达式');
  await expect(kind).toBeFocused({ timeout: 2400 });
  await expect(kind).toBeInViewport();
  await expect(index).toBeHidden();
  await expect(preview).toBeEnabled({ timeout: 2300 });
  await preview.click();
  await expect(flow).toContainText('编译预览通过');
  await choose(page, kind, '引用数据');
  await expect(kind).toBeFocused({ timeout: 2400 });
  await expect(index).toBeHidden();
  await sourceIndex(page, flow, 'Tool 输入 value');
  await expect(preview).toBeEnabled();
});

test('表达式输入逐字改名保持焦点和行序，重复名称不能覆盖另一项的引用', async ({ consolePage: page }) => {
  const { flow, button, preview } = await editFlow(page, true);
  await button('添加节点').click();
  await button('选择 SEQUENCE 节点').click();
  await choose(page, flow.getByRole('combobox', { name: '顺序输出 yield 绑定类型' }), '表达式');
  const label = '顺序输出 yield 输入';
  const add = button('新增' + label);
  await add.click();
  await expect(flow.getByRole('textbox', { name: label + ' input_1 名称' })).toBeFocused();
  await add.click();
  const names = flow.getByRole('textbox', { name: /^顺序输出 yield 输入 .* 名称$/ });
  await expect(names).toHaveCount(2);
  await expect(names.last()).toBeFocused();
  const first = names.first();
  await first.fill('');
  await first.pressSequentially('source_1', { delay: 40 });
  await expect(first).toBeFocused({ timeout: 1600 });
  await expect(first).toHaveValue('source_1');
  await expect(names.last()).toHaveValue('input_2');
  await first.press('Tab');
  const index = await sourceIndex(page, flow, label + ' source_1');
  await index.fill('10000');
  await expect(preview).toBeDisabled();
  await first.fill('bad-name');
  await expect(first).toHaveAccessibleDescription('请输入 1 至 64 位英文字母、数字或下划线，不能以数字开头');
  await first.fill('input_2');
  await first.press('Tab');
  await expect(flow).toContainText('输入名称不能为空或重复');
  await expect(index).toHaveValue('10000');
  await first.fill('src');
  await first.press('Tab');
  const updated = flow.getByRole('spinbutton', { name: label + ' src 数组位置 2' });
  await expect(updated).toHaveValue('10000');
  await button('撤销').click();
  await expect(first).toHaveValue('input_2');
  await expect(index).toHaveValue('10000');
  await button('重做').click();
  await expect(first).toHaveValue('src');
  await expect(updated).toHaveValue('10000');
  await expect(preview).toBeDisabled();
  await updated.fill('12');
  await expect(preview).toBeEnabled();
  await button('删除输入 src').click();
  await expect(names).toHaveCount(1);
  await expect(first).toHaveValue('input_2');
  await expect(first).toBeFocused();
  await expect(updated).toBeHidden();
  await button('删除输入 input_2').click();
  await expect(add).toBeFocused();
});

test('编排弹窗缩放中打开添加节点，展开后不丢失节点选项', async ({ consolePage: page }) => {
  const { flow, button } = await editFlow(page, true);
  // Hold a frame of the dialog zoom. Transforms do not emit a ResizeObserver update.
  const zoom = await page.addStyleTag({
    content: '.file-parse-flow-designer { transform:scale(.18); transform-origin:top left; }'
  });
  await button('添加节点').press('Enter');
  const picker = flow.getByRole('dialog', { name: '选择 Flow 节点' });
  await expect(picker.getByRole('searchbox')).toBeFocused();
  await zoom.evaluate((element) => {
    element.parentNode?.removeChild(element);
  });
  const sequence = button('选择 SEQUENCE 节点');
  await expect(sequence).toBeInViewport({ ratio: 0.99, timeout: 3000 });
  await sequence.click();
  await expect(picker).toBeHidden();
  await expect(flow.getByRole('textbox', { name: '节点 ID' })).toHaveValue('sequence_1');
});
