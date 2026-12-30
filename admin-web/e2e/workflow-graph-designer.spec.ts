import { cozeWorkflowNodeId } from '../../packages/platform-console/src/features/workflow-designer/cozeWorkflowIds';
import { createNativeCondition } from '../../packages/platform-console/src/features/workflow-designer/workflowNativeCondition';
import { expect, test, type FrameLocator, type Locator, type Page, type Route } from '@playwright/test';
import { createHash } from 'node:crypto';
import { tabThroughControls } from './keyboard';

import type { WorkflowDesignerAnalysis, WorkflowDesignerAnalysisRequest, WorkflowDesignerField, WorkflowDesignerNodeTestRequest } from '../../packages/platform-console/src/entities/workflow/designerAnalysisTypes';

import type {
  WorkflowGraphEdge,
  WorkflowNodeType,
  WorkflowTemplateDetail,
  WorkflowTemplateDraftInput,
  WorkflowTemplateNode,
  WorkflowTemplateValidationError
} from '../../packages/platform-console/src/entities/workflow/types';

test.beforeEach(async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1080 });
  await seedAuthenticatedSession(page);
});

test.afterEach(async ({ page }, testInfo) => {
  if (testInfo.status !== testInfo.expectedStatus) await page.screenshot({
    path: `/tmp/workflow-designer-failed-${createHash('sha256').update(testInfo.title).digest('hex').slice(0, 12)}.png`,
    fullPage: true, animations: 'disabled'
  });
});

test('Coze adds and configures a SaaSForge node, then saves and reloads it', async ({ page }) => {
  const state = createWorkflowMockState(emptyGraphTemplate());
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  const canvas = cozeCanvas(page);
  await expect(nodeCard(page, 'start')).toBeVisible();
  await expect(nodeCard(page, 'end')).toBeVisible();
  await canvas.getByTestId('workflow.detail.toolbar.add-node').click();
  await cozePaletteCard(page, '20002').click();
  const condition = canvas.locator('[data-saasforge-node]').filter({ hasText: '判断规则' });
  await expect(condition).toHaveCount(1);
  const key = await condition.getAttribute('data-saasforge-node');
  expect(key).toBeTruthy();
  await condition.click();
  await expect(cozeCanvas(page).getByRole('heading', { name: '判断配置' })).toBeVisible();
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].nodes.find(node => node.nodeKey === key)).toMatchObject({
    nodeType: 'CONDITION',
    extension: { ports: expect.arrayContaining([expect.objectContaining({ portKey: 'true' }), expect.objectContaining({ portKey: 'false' })]) }
  });
  await page.reload();
  await expect(nodeCard(page, key!)).toBeVisible();
});

test('uses the native properties header, resizes the sheet and persists its edited title', async ({ page }) => {
  const state = createWorkflowMockState(dataGraphTemplate());
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  const canvas = cozeCanvas(page);
  await nodeCard(page, 'tool').click();
  const properties = canvas.getByTestId('workflow-properties');
  await expect(properties.getByLabel('查询数量固定值')).toBeVisible();
  const form = properties.locator('xpath=../..');
  const section = properties.locator('.saasforge-native-property-card').filter({ has: canvas.getByRole('heading', { name: '工具能力', exact: true }) });
  const sectionHeader = section.locator(':scope > header');
  await sectionHeader.press('Enter');
  await expect(sectionHeader).toHaveAttribute('aria-expanded', 'false');
  await expect(section.locator('[aria-hidden="true"][inert]')).toContainText('查询数量');
  await sectionHeader.press('Space');
  await expect(sectionHeader).toHaveAttribute('aria-expanded', 'true');

  const width = (await form.boundingBox())!.width;
  const resizer = canvas.locator('[class*="resizable-handle-wrapper"]').last().locator('> div');
  const handle = (await resizer.boundingBox())!;
  await page.mouse.move(handle.x + handle.width / 2, handle.y + handle.height / 2);
  await page.mouse.down();
  await page.mouse.move(handle.x - 72, handle.y + handle.height / 2, { steps: 5 });
  await page.mouse.up();
  await expect.poll(async () => (await form.boundingBox())!.width).toBeGreaterThan(width + 24);

  const header = form.locator('.node-header');
  await header.getByText('查询公司', { exact: true }).dblclick();
  await header.locator('input').fill('查询客户资料');
  await sectionHeader.click();
  await expect(nodeCard(page, 'tool').locator('xpath=ancestor::*[@data-node-id][1]')).toContainText('查询客户资料');
  await nodeCard(page, 'start').click();
  await expect(properties.getByRole('heading', { name: '输入参数' })).toBeVisible();
  const frame = (await page.locator('iframe[title="Coze Studio 工作流画布"]').boundingBox())!;
  await page.mouse.click(frame.x + 24, frame.y + 24);
  await expect(properties).toHaveCount(0);
  await nodeCard(page, 'tool').click();
  await closeNodeProperties(page);
  await nodeCard(page, 'tool').click();
  await expect(header.getByText('查询客户资料', { exact: true })).toBeVisible();
  await header.locator('[data-testid$="node-description"]').click();
  await header.locator('textarea').fill('核对本地客户资料');
  await header.getByText('查询客户资料', { exact: true }).click();
  await expect(header.getByText('核对本地客户资料', { exact: true })).toBeVisible();
  await header.getByRole('button', { name: '节点操作' }).hover();
  await canvas.locator('[data-testid$="opr.copy"]:visible').click();
  await expect(canvas.locator('[data-saasforge-node]')).toHaveCount(4);
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  const savedTools = state.savedDrafts[0].nodes.filter(node => node.nodeType === 'TOOL');
  expect(savedTools).toHaveLength(2);
  for (const tool of savedTools) {
    expect(tool.nodeName).toContain('查询客户资料');
    expect(tool.extension.description).toBe('核对本地客户资料');
    expect(tool.config.arguments).toEqual({ limit: 3, legacyOption: { keep: true } });
  }
});

test('edits START parameters in the Coze form card and saves the SaaSForge declaration', async ({ page }) => {
  const state = createWorkflowMockState(emptyGraphTemplate());
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  const canvas = cozeCanvas(page);
  await nodeCard(page, 'start').click();
  const input = canvas.locator('.saasforge-native-property-card').filter({
    has: canvas.getByRole('heading', { name: '输入参数', exact: true })
  });
  await expect(input).toBeVisible();
  await selectWorkflowOption(canvas, '启动输入模式', 'DECLARED');
  await input.getByRole('button', { name: '添加输入字段' }).click();
  await input.getByLabel('字段 1 路径').fill('customer.name');
  await input.getByRole('checkbox', { name: '字段 1 必填' }).check();
  await input.getByRole('button', { name: '应用输入声明' }).click();
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].nodes.find(node => node.nodeType === 'START')?.config.startInput).toEqual({
    schemaVersion: 1,
    mode: 'DECLARED',
    fields: [{ path: 'customer.name', type: 'STRING', required: true, nullable: false }]
  });
});

test('selects a canvas line, edits its field mapping and closes its floating properties', async ({ page }) => {
  const template = emptyGraphTemplate();
  template.graphDefinition.edges = [edge('start-end', 'start', 'success', 'end')];
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  const canvas = cozeCanvas(page);
  const output = canvas.locator('[data-port-entity-id="port_output_start_success"]');
  const input = canvas.locator('[data-port-entity-id="port_input_end_in"]');
  const { from, to } = await stablePortPositions(page, output, input);
  await page.mouse.click(from.x + from.width / 2 + (to.x - from.x) / 3, from.y + from.height / 2);

  const panel = canvas.getByRole('region', { name: '连线属性' });
  await expect(panel.getByRole('heading', { name: '字段传递' })).toBeVisible();
  await panel.getByRole('button', { name: '添加字段映射' }).click();
  await selectWorkflowOption(canvas, '新映射目标字段', 'companyName');
  await selectWorkflowOption(canvas, '新映射来源字段', '$.companyName');
  await panel.getByRole('button', { name: '确认字段映射' }).click();
  await panel.getByRole('button', { name: '关闭连线属性' }).click();
  await expect(panel).toHaveCount(0);
  await page.mouse.click(from.x + from.width / 2 + (to.x - from.x) / 3, from.y + from.height / 2);
  await panel.getByRole('button', { name: '删除连线', exact: true }).click();
  await expect(panel).toHaveCount(0);
  await nodeCard(page, 'start').click();
  await page.keyboard.press(process.platform === 'darwin' ? 'Meta+z' : 'Control+z');
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].graphDefinition.edges[0].inputMapping).toEqual({
    companyName: { source: '$.companyName', required: true }
  });
});

test('Coze connects a branch by its local port and keeps it across undo and redo', async ({ page }) => {
  const template = emptyGraphTemplate();
  template.nodes.splice(1, 0, node('condition', '条件判断', 'CONDITION', 15,
    { condition: createNativeCondition() }, { x: 420, y: 180 }));
  template.graphDefinition.designerPayload = layoutPayload([
    ['start', 80, 180, 180, 72], ['condition', 420, 180, 232, 116], ['end', 780, 180, 180, 72]
  ]);
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  await expect(nodeCard(page, 'condition')).toBeVisible();
  await connectCozePorts(page, 'start', 'success', 'condition');
  await connectCozePorts(page, 'condition', 'false', 'end');
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].graphDefinition.edges).toEqual([
    expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'condition' }),
    expect.objectContaining({ sourceNodeKey: 'condition', sourcePort: 'false', targetNodeKey: 'end' })
  ]);

  await nodeCard(page, 'condition').click();
  await page.keyboard.press(process.platform === 'darwin' ? 'Meta+z' : 'Control+z');
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(2);
  expect(state.savedDrafts[1].graphDefinition.edges.some(edge => edge.sourcePort === 'false')).toBe(false);
  await nodeCard(page, 'condition').click();
  await page.keyboard.press(process.platform === 'darwin' ? 'Meta+Shift+z' : 'Control+Shift+z');
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(3);
  expect(state.savedDrafts[2].graphDefinition.edges).toEqual(state.savedDrafts[0].graphDefinition.edges);
});

test('adds a Coze connection without dragging and keeps it in native undo history', async ({ page }) => {
  const state = createWorkflowMockState(emptyGraphTemplate());
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(nodeCard(page, 'start')).toBeVisible();

  await page.getByRole('button', { name: '添加连线', exact: true }).press('Enter');
  const dialog = page.getByRole('dialog', { name: '添加连线' });
  for (const name of ['来源节点', '输出端口', '目标节点']) {
    const select = dialog.getByRole('combobox', { name, exact: true });
    await select.press('ArrowDown');
    await select.press('Enter');
  }
  await dialog.getByRole('button', { name: '添加连线', exact: true }).press('Enter');
  await expect(dialog).not.toBeVisible();
  const save = page.getByRole('button', { name: /保\s*存\s*草\s*稿/ });
  await save.click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].graphDefinition.edges).toEqual([
    expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end' })
  ]);

  await nodeCard(page, 'start').click();
  await page.keyboard.press(process.platform === 'darwin' ? 'Meta+z' : 'Control+z');
  await save.click();
  await expect.poll(() => state.savedDrafts.length).toBe(2);
  expect(state.savedDrafts[1].graphDefinition.edges).toEqual([]);
});

test('Coze requires confirmation before creating a parallel path from an occupied port', async ({ page }) => {
  const template = emptyGraphTemplate();
  template.nodes.splice(1, 0, node('form', '人工表单', 'FORM', 15, {}, { x: 400, y: 180 }));
  template.graphDefinition.edges = [edge('start-form', 'start', 'success', 'form')];
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  await connectCozePorts(page, 'start', 'success', 'end');
  const confirmation = page.getByRole('dialog', { name: '确认并行连接' });
  await expect(confirmation).toBeVisible();
  await confirmation.getByRole('button', { name: '取消连接' }).click();
  await expect(confirmation).toHaveCount(0);
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].graphDefinition.edges).toEqual(template.graphDefinition.edges);

  await connectCozePorts(page, 'start', 'success', 'end');
  await confirmation.getByRole('button', { name: '确认并行连接' }).click();
  await expect(confirmation).toHaveCount(0);
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(2);
  expect(state.savedDrafts[1].graphDefinition.edges).toEqual([
    ...template.graphDefinition.edges,
    expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end' })
  ]);
});

test('adding a parallel connection by form requires confirmation and preserves the request after cancellation', async ({ page }) => {
  const template = emptyGraphTemplate();
  template.nodes.splice(1, 0, node('form', '人工表单', 'FORM', 15, {}, { x: 400, y: 180 }));
  template.graphDefinition.edges = [edge('start-form', 'start', 'success', 'form')];
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(nodeCard(page, 'start')).toBeVisible();

  await page.getByRole('button', { name: '添加连线', exact: true }).press('Enter');
  const dialog = page.getByRole('dialog', { name: '添加连线' });
  const source = dialog.getByRole('combobox', { name: '来源节点' });
  await source.fill('开始');
  await source.press('Enter');
  const output = dialog.getByRole('combobox', { name: '输出端口' });
  await output.press('ArrowDown');
  await output.press('Enter');
  const target = dialog.getByRole('combobox', { name: '目标节点' });
  await target.fill('结束');
  await target.press('Enter');

  const submit = dialog.getByRole('button', { name: '添加连线', exact: true });
  await submit.click();
  const confirm = page.getByRole('dialog', { name: '确认并行连接' });
  await confirm.getByRole('button', { name: '取消连接' }).click();
  await expect(confirm).not.toBeVisible();
  await expect(dialog).toBeVisible();
  await submit.click();
  await confirm.getByRole('button', { name: '确认并行连接' }).click();
  await expect(dialog).not.toBeVisible();

  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].graphDefinition.edges).toEqual([
    ...template.graphDefinition.edges,
    expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end' })
  ]);
});

test('Coze inserts a condition into a line without losing its SaaSForge mapping', async ({ page }) => {
  const template = emptyGraphTemplate();
  const original = { ...edge('start-end', 'start', 'success', 'end'), inputMapping: { amount: { source: 'input.amount' } } };
  template.graphDefinition.edges = [original];
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  const canvas = cozeCanvas(page);
  const output = canvas.locator('[data-port-entity-id="port_output_start_success"]');
  const input = canvas.locator('[data-port-entity-id="port_input_end_in"]');
  const addOnLine = canvas.getByTestId('sdk.workflow.canvas.line.add');
  await expect(async () => {
    const { from, to } = await stablePortPositions(page, output, input);
    const x = (from.x + from.width / 2 + to.x + to.width / 2) / 2;
    const y = (from.y + from.height / 2 + to.y + to.height / 2) / 2;
    await page.mouse.move(x, y - 20);
    await page.mouse.move(x, y);
    await expect(addOnLine).toBeVisible({ timeout: 500 });
  }).toPass({ timeout: 5000 });
  await addOnLine.click();
  await expect(cozePaletteCard(page, '2')).toHaveCount(0);
  await cozePaletteCard(page, '20002').click();
  const dialog = page.getByRole('dialog', { name: '选择后续分支' });
  await expect(dialog.getByRole('button', { name: '确认插入' })).toBeDisabled();
  await dialog.getByRole('radio', { name: '不满足', exact: true }).check();
  await dialog.getByRole('button', { name: '确认插入' }).click();
  await expect(cozeCanvas(page).getByRole('heading', { name: '判断配置' })).toBeVisible();
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  const saved = state.savedDrafts[0];
  const condition = saved.nodes.find(node => node.nodeType === 'CONDITION');
  expect(condition).toBeDefined();
  expect(saved.graphDefinition.edges).toEqual(expect.arrayContaining([
    expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: condition?.nodeKey }),
    expect.objectContaining({ ...original, sourceNodeKey: condition?.nodeKey, sourcePort: 'false' })
  ]));
});

test('Coze preserves the SaaSForge graph and edge data when a node is moved', async ({ page }) => {
  const template = dataGraphTemplate();
  const startEdge = template.graphDefinition.edges[0];
  startEdge.inputMapping = { name: { source: 'start.name' } };
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');

  const title = cozeCanvas(page).locator('[data-node-id="tool"]').getByText('查询公司', { exact: true }).first();
  await title.hover();
  const start = (await title.boundingBox())!;
  await page.mouse.move(start.x + start.width / 2, start.y + start.height / 2);
  await page.mouse.down();
  await page.mouse.move(start.x + start.width / 2 + 100, start.y + start.height / 2 + 80, { steps: 10 });
  await page.mouse.up();
  await expect.poll(async () => Math.abs((await title.boundingBox())!.y - start.y)).toBeGreaterThan(40);
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  const saved = state.savedDrafts[0];
  expect(saved.graphDefinition.edges).toEqual(template.graphDefinition.edges);
  expect(saved.nodes.find(node => node.nodeKey === 'tool')?.config).toEqual(template.nodes.find(node => node.nodeKey === 'tool')?.config);
  expect(saved.graphDefinition.designerPayload.nodes).not.toEqual(template.graphDefinition.designerPayload.nodes);
});

test('repairs a START-only graph from diagnostics and saves the connected END', async ({ page }) => {
  const state = createWorkflowMockState(startOnlyGraphTemplate());
  await installWorkflowApiMocks(page, state);

  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(cozeCanvas(page).getByTestId('workflow-properties')).toHaveCount(0);
  await page.getByRole('button', { name: '查看检查结果' }).click();
  await expect(page.getByRole('dialog', { name: '检查结果' })).toContainText('工作流至少需要一个 END 节点');
  await page.getByRole('button', { name: '添加结束节点' }).click();

  await expect(nodeCard(page, 'end-1')).toBeVisible();
  await expect(cozeCanvas(page).getByRole('heading', { name: '输出参数' })).toBeVisible();
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].graphDefinition.edges).toEqual([
    expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end-1' })
  ]);
});

test('exposes distinct inspectors for every node type and completes AI, tool and sandbox configuration', async ({ page }) => {
  const state = createWorkflowMockState(allNodeTypesTemplate());
  await installWorkflowApiMocks(page, state);

  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(cozeCanvas(page).locator('[data-saasforge-node]')).toHaveCount(13);
  await fitCozeCanvas(page);

  const inspectorHeadings: Array<[string, string]> = [
    ['start', '输入参数'],
    ['end', '输出参数'],
    ['form', '表单配置'],
    ['condition', '判断配置'],
    ['fork', '分支配置'],
    ['join', '汇聚配置'],
    ['loop', '循环配置'],
    ['wait', '等待配置'],
    ['approval', '审批配置'],
    ['tool', '工具能力'],
    ['agent', 'Agent 配置'],
    ['sandbox', '沙箱资源'],
    ['sub', '子流程']
  ];
  for (const [nodeKey, heading] of inspectorHeadings) {
    await nodeCard(page, nodeKey).click();
    await expect(cozeCanvas(page).getByRole('heading', { name: heading })).toBeVisible();
    await closeNodeProperties(page);
  }

  await nodeCard(page, 'agent').click();
  await selectWorkflowOption(cozeCanvas(page), 'Agent 定义', '8101');
  await expect(cozeCanvas(page).getByRole('combobox', { name: 'Agent 发布版本' })).toBeVisible();
  await selectWorkflowOption(cozeCanvas(page), 'Agent 发布版本', '8202');
  await selectWorkflowOption(cozeCanvas(page), '会话策略', 'EXISTING');
  await cozeCanvas(page).getByLabel('连续会话 ID').fill('9301');
  await cozeCanvas(page).getByLabel('执行指令').fill('核对客户资料，并只返回安全摘要');

  await closeNodeProperties(page);
  await nodeCard(page, 'tool').click();
  await selectWorkflowOption(cozeCanvas(page), '工具能力', 'APP:tenant.company.lookup:3');
  await expect(cozeCanvas(page).getByLabel('工具能力').locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," ant-select ")][1]')).toContainText('tenant.company.lookup');

  await closeNodeProperties(page);
  await nodeCard(page, 'sandbox').click();
  await selectWorkflowOption(cozeCanvas(page), '沙箱模板', 'APP:node-runtime:2');
  await selectWorkflowOption(cozeCanvas(page), '资源规格', 'GLOBAL:standard:1');
  await selectWorkflowOption(cozeCanvas(page), '提供方路由', 'GLOBAL:local-process:1');
  await expect(cozeCanvas(page).getByLabel('沙箱模板').locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," ant-select ")][1]')).toContainText('Node.js 运行环境');

  await closeNodeProperties(page);
  await nodeCard(page, 'fork').click();
  await cozeCanvas(page).getByRole('button', { name: '+ 添加分支' }).click();
  await expect(cozeCanvas(page).getByTestId('workflow-properties').getByText('branch-3', { exact: true })).toBeVisible();
  await cozeCanvas(page).getByRole('button', { name: '删除分支 分支 3' }).click();
  await expect(cozeCanvas(page).getByText('branch-3', { exact: true })).toHaveCount(0);

  const unsupportedDiagnostic = page.getByRole('button', {
    name: 'SUB_WORKFLOW 当前尚未启用，保存或发布前请移除该节点'
  });
  await page.getByRole('button', { name: '查看检查结果' }).click();
  await unsupportedDiagnostic.click();
  await expect(cozeCanvas(page).getByRole('heading', { name: '子流程' })).toBeVisible();
  await closeNodeProperties(page);
  await fitCozeCanvas(page);
  await nodeCard(page, 'agent').click();
  await expect(cozeCanvas(page).getByRole('heading', { name: 'Agent 配置' })).toBeVisible();

  const layout = await cozeCanvas(page).getByTestId('workflow-properties').evaluate(properties => {
    const scroller = properties.closest<HTMLElement>('[class*="node-side-sheet-form"]')!;
    return { clientWidth: scroller.clientWidth, scrollWidth: scroller.scrollWidth, overflowY: getComputedStyle(scroller).overflowY };
  });
  expect(layout.scrollWidth).toBeLessThanOrEqual(layout.clientWidth + 1);
  expect(layout.overflowY).toBe('auto');
});

test('edits native rules, waiting modes, approval candidates and typed END output with consistent saved contracts', async ({ page }) => {
  const template = allNodeTypesTemplate();
  template.nodes = template.nodes.filter(node => ['start', 'condition', 'wait', 'approval', 'join', 'end'].includes(node.nodeKey));
  template.nodes.find(node => node.nodeKey === 'join')!.config = { joinMode: 'ANY' };
  const wait = template.nodes.find(node => node.nodeKey === 'wait')!;
  wait.config = { wait: { mode: 'SIGNAL', signalType: 'document.ready', inputSchema: { type: 'object' }, timeoutSeconds: 60, timeoutPort: 'timeout' } };
  template.graphDefinition.edges = [edge('a', 'start', 'success', 'condition'), edge('b', 'condition', 'true', 'wait'),
    edge('c', 'condition', 'false', 'join'), edge('d', 'wait', 'success', 'approval'), edge('timeout-end', 'wait', 'timeout', 'join'),
    edge('e', 'approval', 'approved', 'join'), edge('f', 'approval', 'rejected', 'join'), edge('join-end', 'join', 'success', 'end')];
  template.graphDefinition.designerPayload = layoutPayload(template.nodes.map((node, index) => [node.nodeKey, 50 + index * 290, 190, 230, 144]));
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(cozeCanvas(page).locator('[data-saasforge-node]')).toHaveCount(6);
  await fitCozeCanvas(page);
  await nodeCard(page, 'condition').click();
  await cozeCanvas(page).getByRole('button', { name: '添加判断规则' }).click();
  await cozeCanvas(page).getByLabel('规则 1 判断字段', { exact: true }).fill('input.amount');
  await selectWorkflowOption(cozeCanvas(page), '规则 1 比较值类型', 'NUMBER');
  await cozeCanvas(page).getByLabel('规则 1 比较值', { exact: true }).fill('-');
  await expect(cozeCanvas(page).getByRole('alert').filter({ hasText: '规则 1 比较值必须是有限数字' })).toBeVisible();
  await selectWorkflowOption(cozeCanvas(page), '规则 1 比较方式', 'EXISTS');
  await expect(cozeCanvas(page).getByLabel('规则 1 比较值', { exact: true })).toHaveCount(0);
  const comparison = cozeCanvas(page).getByRole('combobox', { name: '规则 1 比较方式' });
  await comparison.fill('大于');
  await cozeCanvas(page).locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)').getByTitle('大于', { exact: true }).click();
  await selectWorkflowOption(cozeCanvas(page), '规则 1 比较值类型', 'NUMBER');
  await cozeCanvas(page).getByLabel('规则 1 比较值', { exact: true }).fill('50');
  await cozeCanvas(page).getByText('试运行', { exact: true }).click();
  await expect(page.getByLabel('样例检查方式').locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," ant-select ")][1]')).toContainText('判断规则测试');
  await page.screenshot({ path: '/tmp/workflow-native-rule-inspector.png', fullPage: true, animations: 'disabled' });
  await page.locator('.ant-drawer-close').click();

  await closeNodeProperties(page);
  await nodeCard(page, 'wait').click();
  await selectWorkflowOption(cozeCanvas(page), '等待方式', 'UNTIL', { pendingConfirmation: true });
  await expect(page.getByRole('dialog')).toContainText('移除 1 条关联连线');
  await page.getByRole('dialog').getByRole('button', { name: /^取\s*消$/ }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(cozeCanvas(page).getByLabel('等待方式').locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," ant-select ")][1]')).toContainText('外部信号');
  await selectWorkflowOption(cozeCanvas(page), '等待方式', 'UNTIL', { pendingConfirmation: true });
  await page.getByRole('button', { name: '更新配置', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(cozeCanvas(page).getByLabel('等待方式').locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," ant-select ")][1]')).toContainText('指定时间');
  await cozeCanvas(page).getByLabel('恢复时间', { exact: true }).fill('2026-10-01 10:30:00');
  await cozeCanvas(page).getByLabel('恢复时间', { exact: true }).press('Enter');
  await expect(cozeCanvas(page).getByLabel('恢复时间', { exact: true })).toHaveValue('2026-10-01 10:30:00');
  await expect(cozeCanvas(page).locator('.ant-picker-dropdown:not(.ant-picker-dropdown-hidden)')).toHaveCount(0);
  await closeNodeProperties(page);
  await nodeCard(page, 'approval').click();
  await selectWorkflowOption(cozeCanvas(page), '审批模式', 'ALL_APPROVE');
  const users = cozeCanvas(page).getByLabel('审批用户 ID', { exact: true });
  await users.fill('');
  await users.pressSequentially('1001'); await users.press('Enter'); await users.pressSequentially('1002');
  await expect(users).toHaveValue('1001\n1002');
  await closeNodeProperties(page);
  await nodeCard(page, 'end').click();
  await selectWorkflowOption(cozeCanvas(page), '输出方式', 'CUSTOM');
  await cozeCanvas(page).getByRole('button', { name: '添加输出字段', exact: true }).click();
  await cozeCanvas(page).getByLabel('输出 1 名称').fill('amount');
  await selectWorkflowOption(cozeCanvas(page), '输出 1 类型', 'NUMBER');
  await selectWorkflowOption(cozeCanvas(page), '输出 1 来源', 'CONSTANT');
  await cozeCanvas(page).getByLabel('输出 1 固定值').fill('42');
  await cozeCanvas(page).getByRole('button', { name: '添加输出字段', exact: true }).click();
  await cozeCanvas(page).getByRole('button', { name: '移除输出 2', exact: true }).click();
  await expect(cozeCanvas(page).getByLabel('输出 2 名称')).toHaveCount(0);
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  const saved = state.savedDrafts[0];
  expect(saved.nodes.find(node => node.nodeKey === 'condition')?.config.condition).toMatchObject({ rules: [
    { builderDefinition: { field: 'input.amount', operator: 'GREATER_THAN', value: 50 } }
  ] });
  expect(saved.nodes.find(node => node.nodeKey === 'wait')?.config).toEqual({ wait: { mode: 'UNTIL', until: '2026-10-01T02:30:00.000Z' } });
  expect(saved.graphDefinition.edges.some(edge => edge.edgeKey === 'timeout-end')).toBe(false);
  expect(saved.nodes.find(node => node.nodeKey === 'approval')?.config).toMatchObject({ policy: { mode: 'ALL_APPROVE' }, assigneePolicy: { userIds: ['1001', '1002'] } });
  expect(saved.nodes.find(node => node.nodeKey === 'end')?.config).toMatchObject({ end: { mode: 'CUSTOM', fields: [ { name: 'amount', type: 'NUMBER', source: 'CONSTANT', value: 42 } ] } });
  await page.screenshot({ path: '/tmp/workflow-end-output-inspector.png', fullPage: true, animations: 'disabled' });
});

test('keeps published graph templates readable without exposing edit actions', async ({ page }) => {
  const template = { ...emptyGraphTemplate(), status: 'PUBLISHED' as const };
  template.nodes.push(node('form', '客户表单', 'FORM', 15, {
    form: {
      formCode: 'company',
      schemaVersion: 1,
      fields: [{ key: 'companyName', label: '公司名称', type: 'TEXT', storage: 'PAYLOAD', required: true }]
    }
  }, { x: 420, y: 180 }));
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);

  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(page.getByRole('button', { name: '创建新版本' })).toBeVisible();
  await expect(page.getByRole('heading', { name: '节点库' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: /保\s*存\s*草\s*稿/ })).toHaveCount(0);
  await expect(page.getByRole('button', { name: '撤销' })).toHaveCount(0);
  await expect(cozeCanvas(page).getByTestId('workflow.detail.toolbar.zoom')).toBeVisible();
  await nodeCard(page, 'start').click();
  const properties = cozeCanvas(page).getByTestId('workflow-properties');
  await expect(properties.getByRole('heading', { name: '输入参数' })).toBeVisible();
  await properties.getByRole('heading', { name: '基础信息' }).click();
  await expect(properties.getByRole('combobox', { name: '执行主体' })).toBeDisabled();
  await closeNodeProperties(page);
  await nodeCard(page, 'form').click();
  const preview = properties.getByRole('button', { name: '预览表单' });
  await preview.click();
  const dialog = cozeCanvas(page).getByRole('dialog', { name: '表单字段预览' });
  await expect(dialog.getByLabel('公司名称')).toBeVisible();
  const close = dialog.getByRole('button', { name: '关闭预览' });
  await close.focus();
  await tabThroughControls(close);
  await tabThroughControls(cozeCanvas(page).locator('.ant-modal [tabindex="0"]').last());
  await expect.poll(() => dialog.evaluate(element => element.contains(document.activeElement))).toBe(true);
  await close.press('Escape');
  await expect(dialog).toHaveCount(0);
  await expect(preview).toBeFocused();
});

test('keeps runtime form input across tabs and renders a usable readonly graph on a laptop', async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const template = emptyGraphTemplate();
  template.status = 'PUBLISHED';
  template.nodes.push(node('collect', '填写材料', 'FORM', 15, {}, { x: 420, y: 180 }));
  template.graphDefinition.edges = [
    edge('start-collect', 'start', 'success', 'collect'),
    edge('collect-end', 'collect', 'success', 'end')
  ];
  template.graphDefinition.designerPayload = layoutPayload([
    ['start', 80, 180, 180, 88], ['collect', 400, 160, 232, 116], ['end', 780, 180, 180, 88]
  ]);
  const now = '2026-09-08T02:00:00Z';
  const run = {
    runId: '9201', tenantId: '101', sourceAppId: '1', flowCode: template.flowCode,
    flowMode: 'GRAPH', flowVersion: 1, status: 'ACTIVE', createdAt: now, updatedAt: now, versionNo: '1'
  };
  const nodeRun = {
    nodeRunId: '9301', runId: '9201', nodeKey: 'collect', nodeType: 'FORM',
    status: 'WAITING_SIGNAL', iterationNo: 0, iterationPath: '/', inputRefs: {}, outputRefs: {}, selectedPorts: [], error: {}, createdAt: now, updatedAt: now, versionNo: 1
  };
  await installWorkflowApiMocks(page, createWorkflowMockState(template));
  await page.route('**/api/v1/workflows/runs/**', async route => {
    const path = new URL(route.request().url()).pathname;
    expect(route.request().method()).toBe('GET');
    if (path.endsWith('/runtime/summary')) return json(route, {
      run, nodeRuns: [nodeRun], attempts: [], tokens: [], signalSubscriptions: [], approvalTasks: [], approvalDecisions: [], joinSnapshots: [], branchSnapshots: [], events: [], nodeRunsTruncated: false,
      summary: { nodeRunStatusCounts: {}, attemptStatusCounts: {}, tokenStatusCounts: {}, signalSubscriptionStatusCounts: {}, waitReason: 'WAITING_SIGNAL', hasReadyNode: false, hasRunningNode: false,
        hasWaitingNode: true, hasRetryScheduledNode: false }
    });
    if (path.endsWith('/template')) return json(route, template);
    if (path.endsWith('/form')) return json(route, {
      runId: '9201', nodeRunId: '9301', nodeKey: 'collect', nodeName: '填写材料',
      nodeType: 'FORM', status: 'WAITING_SIGNAL', viewCode: 'form', versionNo: 1, actionSchema: {}, inputRefs: {},
      allowedActions: ['VIEW', 'SUBMIT'], allowedPorts: ['success'],
      draftPayload: { companyName: '' },
      formConfig: { fields: [{ key: 'companyName', label: '公司名称', type: 'TEXT', required: true }] }
    });
    if (path.endsWith('/runtime/events')) return json(route, { events: [], nextSequence: '0', hasMore: false });
    if (path.endsWith('/runtime/nodes/9301')) return json(route, { nodeRun, attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [], attemptsTruncated: false, tokensTruncated: false, approvalDecisionsTruncated: false, joinSnapshots: [], branchSnapshots: [] });
    throw new Error(`Unhandled runtime API request: ${path}`);
  });

  await page.goto('/platform/workflow-runs/9201/runtime');
  await expect(page.getByRole('heading', { name: template.flowName })).toBeVisible();
  await page.getByLabel('公司名称').fill('未提交的公司');
  await page.getByRole('tab', { name: '流程进度' }).click();
  await expect(nodeCard(page, 'collect')).toHaveAttribute('data-saasforge-status', 'waiting');
  const canvasBounds = await graphCanvas(page).boundingBox();
  expect(canvasBounds?.height).toBeGreaterThan(300);
  expect(canvasBounds?.width).toBeGreaterThan(500);
  await expect(page.getByRole('button', { name: '撤销' })).toHaveCount(0);
  await expect(cozeCanvas(page).getByTestId('workflow.detail.toolbar.zoom')).toBeVisible();
  await page.screenshot({ path: testInfo.outputPath('runtime-progress-1366.png'), fullPage: true, animations: 'disabled' });
  await nodeCard(page, 'collect').click();
  await expect(page.getByRole('tab', { name: '执行记录' })).toHaveAttribute('aria-selected', 'true');
  await expect(page.getByText('9301', { exact: true }).first()).toBeVisible();
  await page.getByRole('tab', { name: '办理内容' }).click();
  await expect(page.getByLabel('公司名称')).toHaveValue('未提交的公司');
  await page.screenshot({ path: testInfo.outputPath('runtime-work-1366.png'), fullPage: true, animations: 'disabled' });
});

test('retries designer resources without reloading Agent resources and publishes from a narrow workspace', async ({ page }) => {
  const template = emptyGraphTemplate();
  template.graphDefinition.edges = [edge('start-success-end', 'start', 'success', 'end')];
  const state = createWorkflowMockState(template);
  state.catalogFailuresRemaining = 1;
  const catalogStatuses: number[] = [];
  page.on('response', response => {
    if (new URL(response.url()).pathname === '/api/v1/workflows/designer/catalog') catalogStatuses.push(response.status());
  });
  const consoleErrors: string[] = [];
  const pageErrors: string[] = [];
  page.on('console', (message) => {
    if (message.type() === 'error') consoleErrors.push(message.text());
  });
  page.on('pageerror', (error) => pageErrors.push(error.message));
  await installWorkflowApiMocks(page, state);
  await page.setViewportSize({ width: 390, height: 900 });

  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect(page.getByText('设计器资源加载失败')).toBeVisible();
  await expect.poll(() => state.designerCatalogRequests).toBe(1);
  await expect.poll(() => state.agentDefinitionRequests).toBe(1);
  await expect.poll(() => state.agentCapabilityRequests).toBe(2);
  await page.getByRole('button', { name: '重试加载设计器资源' }).click();
  await expect(page.getByText('设计器资源加载失败')).toHaveCount(0);
  await expect.poll(() => state.designerCatalogRequests).toBe(2);
  expect(state.agentDefinitionRequests).toBe(1);
  expect(state.agentCapabilityRequests).toBe(2);
  await expect(page.getByText('Agent 定义加载失败')).toHaveCount(0);

  await expect(graphCanvas(page)).toBeVisible();
  await expect(cozeCanvas(page).getByTestId('workflow-properties')).toHaveCount(0);

  await page.getByRole('button', { name: '检查问题' }).click();
  await expect(page.getByText('后端校验通过', { exact: true })).toBeVisible();
  expect(state.validationRequests).toBe(1);

  await page.getByRole('button', { name: /发\s*布\s*版\s*本/ }).click();
  await page.getByRole('button', { name: /确\s*定\s*发\s*布/ }).click();
  await expect(page.getByRole('button', { name: '创建新版本' })).toBeVisible();
  expect(state.publishRequests).toBe(1);
  expect(state.validationRequests).toBe(2);
  expect(pageErrors).toEqual([]);
  expect(consoleErrors.filter((error) => !error.includes('status of 503'))).toEqual([]);
  expect(catalogStatuses).toEqual([503, 200]);
});

test('treats an unavailable Agent feature as optional and keeps other workflow nodes usable', async ({ page }) => {
  const state = createWorkflowMockState(emptyGraphTemplate());
  state.agentManagementUnavailable = true;
  await installWorkflowApiMocks(page, state);

  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await cozeCanvas(page).getByTestId('workflow.detail.toolbar.add-node').click();
  const unavailableAlert = page.locator('.ant-alert').filter({ hasText: 'Agent 能力未启用' });
  await expect(unavailableAlert).toBeVisible();
  await expect(unavailableAlert).toContainText('Agent 节点候选项暂不可用，其他节点仍可正常配置。');
  await expect(cozePaletteCard(page, '20010')).toHaveCount(0);
  await expect(cozePaletteCard(page, '20001')).toBeVisible();
  await expect(page.getByRole('button', { name: '重试加载 Agent 定义' })).toHaveCount(0);
  await expect(page.getByText('设计器资源加载失败')).toHaveCount(0);
  await expect(page.getByText('Agent 定义加载失败')).toHaveCount(0);
});

test('retries a transient Agent definition failure without reloading designer resources', async ({ page }) => {
  const state = createWorkflowMockState(emptyGraphTemplate());
  state.agentDefinitionFailuresRemaining = 1;
  await installWorkflowApiMocks(page, state);

  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  const definitionFailureAlert = page.locator('.ant-alert').filter({ hasText: 'Agent 定义加载失败' });
  await expect(definitionFailureAlert).toBeVisible();
  await expect(page.getByText('设计器资源加载失败')).toHaveCount(0);
  await expect.poll(() => state.designerCatalogRequests).toBe(1);
  await expect.poll(() => state.agentDefinitionRequests).toBe(1);
  await expect.poll(() => state.agentCapabilityRequests).toBe(2);

  await page.getByRole('button', { name: '重试加载 Agent 定义' }).click();
  await expect(definitionFailureAlert).toHaveCount(0);
  await expect.poll(() => state.agentDefinitionRequests).toBe(2);
  await expect.poll(() => state.agentCapabilityRequests).toBe(2);
  expect(state.designerCatalogRequests).toBe(1);
});

test('edits typed values and upstream references while retaining unknown configuration and focusing field diagnostics', async ({ page }) => {
  const template = dataGraphTemplate();
  (template.nodes.find(node => node.nodeKey === 'tool')!.config.arguments as Record<string, unknown>).limit = -1;
  const state = createWorkflowMockState(template);
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await expect.poll(() => state.analysisRequests.length).toBeGreaterThan(0);
  await nodeCard(page, 'tool').click();
  const toolSection = cozeCanvas(page).locator('.saasforge-native-property-card').filter({
    has: cozeCanvas(page).getByRole('heading', { name: '工具能力', exact: true })
  }).locator(':scope > header');
  await toolSection.click();
  await expect(toolSection).toHaveAttribute('aria-expanded', 'false');
  await page.getByRole('button', { name: '查看检查结果' }).click();
  await page.getByRole('button', { name: '查询数量必须大于零' }).click();
  await expect(toolSection).toHaveAttribute('aria-expanded', 'true');
  const quantityField = cozeCanvas(page).locator('[data-workflow-field="arguments.limit"]').first();
  await expect(quantityField).toHaveClass(/workflow-field-focus/);
  await expect(cozeCanvas(page).getByLabel('查询数量固定值')).toBeFocused();
  await expect(cozeCanvas(page).getByLabel('查询数量固定值')).toHaveValue('-1');
  await cozeCanvas(page).getByLabel('查询数量固定值').fill('7');
  await selectWorkflowOption(cozeCanvas(page), '公司名称取值方式', 'reference');
  const canvas = cozeCanvas(page);
  const reference = canvas.getByRole('combobox', { name: '公司名称来源字段' });
  const menu = canvas.locator('.saasforge-property-reference-options');
  await reference.press('Enter');
  await expect(menu).toBeVisible();
  await reference.locator('input').press('Escape');
  await expect(menu).toBeHidden();
  await reference.click();
  await menu.getByText('开始', { exact: true }).hover();
  await expect(menu.getByRole('menuitem', { name: 'limit · 字段类型不匹配' })).toBeDisabled();
  await reference.locator('input').fill('companyName');
  await menu.getByRole('menuitem', { name: /companyName/ }).click();
  await expect(reference).toContainText('开始 > companyName');
  await expect(reference).toHaveAttribute('aria-invalid', 'false');
  await expect(cozeCanvas(page).getByText(/旧参数或未声明参数仍已保留：legacyOption/)).toBeVisible();
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].nodes.find(node => node.nodeKey === 'tool')?.config).toMatchObject({
    arguments: { limit: 7, legacyOption: { keep: true } }, argumentRefs: { companyName: 'companyName' }, extensionConfig: { preserve: true }
  });
  await page.getByRole('button', { name: '查看检查结果' }).click();
  await expect(page.getByRole('button', { name: '查询数量必须大于零' })).toHaveCount(0);
  await page.screenshot({ path: '/tmp/workflow-designer-field-diagnostics.png', fullPage: true, animations: 'disabled' });
});

test('compares a real historical version and keeps node samples separate from historical facts and edited input', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 900 });
  const template = dataGraphTemplate();
  template.nodes.find(node => node.nodeKey === 'tool')!.config.argumentRefs = { companyName: 'companyName' };
  const state = createWorkflowMockState(template);
  state.historyTemplate = { ...structuredClone(template), version: 2, status: 'PUBLISHED' };
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await nodeCard(page, 'tool').click();
  expect(state.historyRequests).toHaveLength(0);
  const canvasSize = await graphCanvas(page).boundingBox();
  await page.getByRole('button', { name: '检查历史运行' }).click();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  await expect(history).toHaveCSS('background-color', 'rgb(252, 252, 255)');
  expect((await history.boundingBox())!.width).toBeLessThan(canvasSize!.width * 0.55);
  const run = history.getByRole('combobox', { name: '历史运行', exact: true });
  await run.press('ArrowDown');
  await page.getByRole('option', { name: /^9201 · v2 · COMPLETED · / }).click();
  await expect(run).toHaveAttribute('aria-expanded', 'false');
  await expect(page.getByText('历史版本 v2 与当前草稿 v1 不同；仅展示历史事实，不应用到画布')).toBeVisible();
  await selectWorkflowOption(page, '历史节点', 'tool');
  await selectWorkflowOption(page, '节点执行记录', '9301');
  await expect(page.getByText(/historical-company-output/)).toBeVisible();
  expect(await graphCanvas(page).boundingBox()).toEqual(canvasSize);
  expect(state.historyRequests[0]).toContain('flowCode=designer-e2e');
  await page.getByText('历史版本 v2 与当前草稿 v1 不同；仅展示历史事实，不应用到画布').scrollIntoViewIfNeeded();
  await page.screenshot({ path: '/tmp/workflow-designer-historical-version.png', fullPage: true, animations: 'disabled' });
  await page.getByRole('button', { name: '收起历史检查' }).press('Escape');
  await expect(page.getByRole('button', { name: '检查历史运行' })).toBeFocused();
  expect(await graphCanvas(page).boundingBox()).toEqual(canvasSize);
  await cozeCanvas(page).getByRole('button', { name: '试运行此节点' }).click();
  await page.getByText('粘贴样例 JSON', { exact: true }).click();
  await page.getByLabel('样例输入 JSON', { exact: true }).fill('{"limit":15,"companyName":"样例公司"}');
  await page.getByRole('button', { name: '检查样例', exact: true }).click();
  await expect(page.getByText('当前样例检查通过', { exact: true })).toBeVisible();
  const sampleOutput = page.locator('.workflow-node-test-result-grid > div').filter({ has: page.getByText('样例输出', { exact: true }) });
  await expect(sampleOutput).toContainText('样例公司');
  expect(state.sampleRequests).toHaveLength(1);
  expect(state.sampleRequests[0]).toMatchObject({ mode: 'ARGUMENTS', nodeKey: 'tool', sampleInput: { limit: 15, companyName: '样例公司' } });
  expect(state.savedDrafts).toHaveLength(0);
  await page.getByLabel('样例输入 JSON', { exact: true }).fill('{"limit":99,"companyName":"新输入"}');
  await expect(page.getByText(/旧样例结果：当前草稿、选择或输入已变化/)).toBeVisible();
  await expect(sampleOutput).toContainText('样例公司');
  await sampleOutput.scrollIntoViewIfNeeded();
  await page.screenshot({ path: '/tmp/workflow-designer-history-and-sample.png', fullPage: true, animations: 'disabled' });
});

test('edits parameters in a 390px workspace without horizontal overflow or hidden save controls', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 900 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const state = createWorkflowMockState(dataGraphTemplate());
  await installWorkflowApiMocks(page, state);
  await page.goto('/platform/workflow-templates/designer-e2e/versions/1/designer?metadataScope=APP');
  await nodeCard(page, 'tool').click();
  const inspector = cozeCanvas(page).getByTestId('workflow-properties');
  await expect(inspector.getByLabel('查询数量固定值')).toBeVisible();
  await expect(graphCanvas(page)).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(391);
  const measurements = await inspector.evaluate(element => {
    const bounds = element.getBoundingClientRect();
    const scroller = element.closest<HTMLElement>('[class*="node-side-sheet-form"]')!;
    return { left: bounds.left, right: bounds.right, width: window.innerWidth,
      clientWidth: scroller.clientWidth, scrollWidth: scroller.scrollWidth };
  });
  expect(measurements.left).toBeGreaterThanOrEqual(0);
  expect(measurements.right).toBeLessThanOrEqual(measurements.width);
  expect(measurements.scrollWidth).toBeLessThanOrEqual(measurements.clientWidth + 1);
  const number = inspector.getByLabel('查询数量固定值');
  const canvasGeometry = () => graphCanvas(page).evaluate(element => ({
    height: element.clientHeight, top: element.getBoundingClientRect().top + window.scrollY
  }));
  const canvasBefore = await canvasGeometry();
  await number.fill('-');
  await expect(inspector.getByRole('alert').filter({ hasText: '请输入有效数字' })).toBeVisible();
  expect(await canvasGeometry()).toEqual(canvasBefore);
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect(number).toBeFocused();
  await expect(number).toHaveValue('-');
  await expect(page.getByRole('dialog', { name: '检查结果' })).toHaveCount(0);
  expect(state.savedDrafts).toHaveLength(0);
  await number.fill('9');
  await selectWorkflowOption(cozeCanvas(page), '公司名称取值方式', 'reference');
  await selectCompanyReference(page);
  await closeNodeProperties(page);
  for (const button of [page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }), page.getByRole('button', { name: /检\s*查\s*问\s*题/ })]) {
    await expect(button).toBeVisible();
    const bounds = await button.boundingBox();
    expect(bounds).not.toBeNull();
    expect(bounds!.x).toBeGreaterThanOrEqual(0);
    expect(bounds!.x + bounds!.width).toBeLessThanOrEqual(390);
    expect(bounds!.y).toBeGreaterThanOrEqual(0);
    expect(bounds!.y + bounds!.height).toBeLessThanOrEqual(900);
  }
  await page.getByRole('button', { name: /保\s*存\s*草\s*稿/ }).click();
  await expect.poll(() => state.savedDrafts.length).toBe(1);
  expect(state.savedDrafts[0].nodes.find(node => node.nodeKey === 'tool')?.config).toMatchObject({ arguments: { limit: 9, legacyOption: { keep: true } }, argumentRefs: { companyName: 'companyName' } });
  await nodeCard(page, 'tool').click();
  await expect(inspector.getByLabel('查询数量固定值')).toHaveValue('9');
  expect(await inspector.evaluate(element => element.contains(document.activeElement))).toBe(false);
  await page.screenshot({ path: '/tmp/workflow-designer-workspace-390.png', animations: 'disabled' });
});

type WorkflowMockState = {
  template: WorkflowTemplateDetail;
  savedDrafts: WorkflowTemplateDraftInput[];
  validationRequests: number;
  publishRequests: number;
  catalogFailuresRemaining: number;
  designerCatalogRequests: number;
  agentDefinitionRequests: number;
  agentCapabilityRequests: number;
  agentDefinitionFailuresRemaining: number;
  agentManagementUnavailable: boolean;
  analysisRequests: WorkflowDesignerAnalysisRequest[];
  sampleRequests: WorkflowDesignerNodeTestRequest[];
  historyTemplate?: WorkflowTemplateDetail;
  historyRequests: string[];
};

function createWorkflowMockState(template: WorkflowTemplateDetail): WorkflowMockState {
  return {
    template: { ...template, authoringDigest: `sha256:${'a'.repeat(64)}`, revisionDigest: `sha256:${'a'.repeat(64)}` },
    savedDrafts: [],
    validationRequests: 0,
    publishRequests: 0,
    catalogFailuresRemaining: 0,
    designerCatalogRequests: 0,
    agentDefinitionRequests: 0,
    agentCapabilityRequests: 0,
    agentDefinitionFailuresRemaining: 0,
    agentManagementUnavailable: false,
    analysisRequests: [], sampleRequests: [], historyRequests: []
  };
}

async function installWorkflowApiMocks(page: Page, state: WorkflowMockState) {
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const method = route.request().method();

    if (method === 'GET' && url.pathname === '/api/v1/auth/me') return json(route, authMe());
    if (method === 'GET' && url.pathname === '/api/v1/auth/tenants') return json(route, [tenant()]);
    if (method === 'POST' && url.pathname === '/api/v1/workflows/designer/analysis') {
      const request = requestBody<WorkflowDesignerAnalysisRequest>(route);
      state.analysisRequests.push(request);
      return json(route, draftAnalysis(request));
    }
    if (method === 'POST' && url.pathname === '/api/v1/workflows/designer/node-tests') {
      const request = requestBody<WorkflowDesignerNodeTestRequest>(route);
      state.sampleRequests.push(request);
      const config = request.draft.nodes.find(node => node.nodeKey === request.nodeKey)?.config ?? {};
      const refs = config.argumentRefs as Record<string, string> | undefined;
      const output = request.mode === 'ARGUMENTS' ? {
        ...(config.arguments as Record<string, unknown> ?? {}),
        ...Object.fromEntries(Object.entries(refs ?? {}).map(([key, source]) => [key, request.sampleInput[source]]))
      } : request.sampleInput;
      return json(route, { mode: request.mode, status: 'SUCCEEDED', templateId: '7101', authoringDigest: draftDigest(request),
        nodeKey: request.nodeKey, edgeKey: request.edgeKey, output, selectedPorts: [], diagnostics: [] });
    }
    if (method === 'GET' && url.pathname.startsWith('/api/v1/workflows/runs')) {
      state.historyRequests.push(url.pathname + url.search);
      const runtime = historyRuntime(state.historyTemplate ?? state.template);
      if (url.pathname === '/api/v1/workflows/runs') return json(route, {
        items: [runtime.run], pageNo: 1, pageSize: 20, total: '1', totalPages: '1', hasNext: false
      });
      if (url.pathname.endsWith('/runtime/summary')) return json(route, runtime);
      if (url.pathname.endsWith('/template')) return json(route, state.historyTemplate ?? state.template);
      if (url.pathname.endsWith('/runtime/nodes/9301')) return json(route, { nodeRun: runtime.nodeRuns[0], attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [], attemptsTruncated: false, tokensTruncated: false, approvalDecisionsTruncated: false, joinSnapshots: [], branchSnapshots: [] });
      if (url.pathname.endsWith('/runtime/events')) return json(route, { events: runtime.events, nextSequence: '1', hasMore: false });
    }
    if (method === 'GET' && url.pathname === '/api/v1/workflow/templates/designer-e2e/versions/1') {
      return json(route, state.template);
    }
    if (method === 'PUT' && url.pathname === '/api/v1/workflow/templates/designer-e2e/versions/1') {
      const body = requestBody<WorkflowTemplateDraftInput>(route);
      state.savedDrafts.push(body);
      state.template = {
        ...state.template,
        flowName: body.flowName,
        flowMode: body.flowMode,
        nodes: body.nodes,
        graphDefinition: body.graphDefinition
      };
      return json(route, state.template);
    }
    if (method === 'POST' && url.pathname === '/api/v1/workflow/templates/validate') {
      state.validationRequests += 1;
      return json(route, { valid: true, errors: [] });
    }
    if (method === 'POST'
      && url.pathname === '/api/v1/workflow/templates/designer-e2e/versions/1/publish') {
      state.publishRequests += 1;
      state.template = { ...state.template, status: 'PUBLISHED', publishedAt: '2026-08-30T00:00:00Z' };
      return json(route, state.template);
    }
    if (method === 'GET' && url.pathname === '/api/v1/workflows/designer/catalog') {
      state.designerCatalogRequests += 1;
      if (state.catalogFailuresRemaining > 0) {
        state.catalogFailuresRemaining -= 1;
        return errorResponse(route, 503, 'CATALOG_UNAVAILABLE', '设计器资源暂不可用');
      }
      return json(route, designerCatalog());
    }
    if (method === 'GET' && url.pathname === '/api/v1/agents') {
      state.agentDefinitionRequests += 1;
      if (state.agentManagementUnavailable) {
        return errorResponse(route, 422, 'AGENT_MANAGEMENT_UNAVAILABLE', 'Agent 管理能力未启用');
      }
      if (state.agentDefinitionFailuresRemaining > 0) {
        state.agentDefinitionFailuresRemaining -= 1;
        return errorResponse(route, 503, 'AGENT_CATALOG_UNAVAILABLE', 'Agent 定义暂不可用');
      }
      return json(route, { items: [agentDefinition()], nextDefinitionId: null });
    }
    if (method === 'GET' && url.pathname === '/api/v1/agents/8101') {
      return json(route, {
        definition: agentDefinition(),
        releases: [agentRelease()],
        aliases: []
      });
    }
    if (method === 'GET' && url.pathname === '/api/v1/agent-capabilities') {
      state.agentCapabilityRequests += 1;
      if (state.agentManagementUnavailable) {
        return errorResponse(route, 422, 'AGENT_MANAGEMENT_UNAVAILABLE', 'Agent 管理能力未启用');
      }
      const scope = url.searchParams.get('metadataScope');
      return json(route, {
        items: [agentCapability(scope === 'TENANT' ? 'TENANT' : 'APP')],
        nextCapabilityVersionId: null
      });
    }

    throw new Error(`Unhandled workflow designer API request: ${method} ${url.pathname}${url.search}`);
  });
}

async function seedAuthenticatedSession(page: Page) {
  await page.addInitScript((me) => {
    // Start workflow scenarios after the pinned Coze editor's one-time mouse/trackpad guide.
    window.localStorage.setItem('show_workflow_interactive_type_guide', 'true');
    window.localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ accessToken: 'workflow-e2e-token', refreshToken: 'workflow-e2e-refresh', accessTokenExpiresAt: '2099-08-30T00:00:00Z', version: 'workflow-e2e-session', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }));
    window.sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({
      sessionVersion: 'workflow-e2e-session',
      me
    }));
  }, authMe());
}

function cozeCanvas(page: Page) {
  return page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
}

function nodeCard(page: Page, nodeKey: string): Locator {
  return cozeCanvas(page).locator(`[data-saasforge-node="${cozeWorkflowNodeId(nodeKey)}"]`);
}

// Coze exposes the ports before its initial fit-to-view. A visible port can
// still move between reading the two boxes, causing a drag to move the node.
async function stablePortPositions(page: Page, output: Locator, input: Locator) {
  await expect(graphCanvas(page)).toHaveAttribute('aria-busy', 'false');
  await expect(output).toBeVisible();
  await expect(input).toBeVisible();
  type Box = NonNullable<Awaited<ReturnType<Locator['boundingBox']>>>;
  let positions: { from: Box; to: Box } | undefined;
  await expect.poll(async () => {
    const [from, to] = await Promise.all([output.boundingBox(), input.boundingBox()]);
    const previous = positions;
    positions = from && to ? { from, to } : undefined;
    return positions !== undefined && JSON.stringify(previous) === JSON.stringify(positions);
  }, { message: 'Both ports must stay in place before pointer input' }).toBe(true);
  return positions!;
}

async function connectCozePorts(page: Page, source: string, output: string, target: string) {
  const canvas = cozeCanvas(page);
  const sourcePort = canvas.locator(`[data-port-entity-id="port_output_${cozeWorkflowNodeId(source)}_${output}"]`);
  const targetPort = canvas.locator(`[data-port-entity-id="port_input_${cozeWorkflowNodeId(target)}_in"]`);
  const { from, to } = await stablePortPositions(page, sourcePort, targetPort);
  await page.mouse.move(from.x + from.width / 2, from.y + from.height / 2);
  await page.mouse.down();
  await page.mouse.move(to.x + to.width / 2, to.y + to.height / 2, { steps: 16 });
  await page.mouse.up();
}

function cozePaletteCard(page: Page, type: string) {
  return cozeCanvas(page).getByTestId(`workflow.detail.node-panel.card.${type}`).locator('div[class*=drag-card]');
}

async function fitCozeCanvas(page: Page) {
  const canvas = cozeCanvas(page);
  await canvas.getByTestId('workflow.detail.toolbar.zoom').click();
  await canvas.getByTestId('workflow.detail.toolbar.zoom.fit').click();
}

function graphCanvas(page: Page): Locator {
  return page.getByTestId('coze-workflow-designer');
}

async function selectWorkflowOption(page: Page | FrameLocator, label: string, selection: string | { label: string }, options: { pendingConfirmation?: boolean } = {}) {
  const control = page.getByRole('combobox', { name: label, exact: true });
  await control.locator('xpath=ancestor::div[contains(@class,"ant-select-selector")]').click();
  const dropdown = page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
  let optionLabel = typeof selection === 'string' ? undefined : selection.label;
  for (let step = 0; typeof selection === 'string' && optionLabel === undefined && step < 64; step += 1) {
    optionLabel = await page.locator(`[id="${await control.getAttribute('aria-controls')}"] [role="option"]`).evaluateAll((options, value) => {
      const option = options.find((item) => item.textContent === value);
      return option?.getAttribute('aria-label') ?? (option ? value : undefined);
    }, selection);
    if (optionLabel === undefined) await control.press('ArrowDown');
  }
  if (optionLabel === undefined) throw new Error(`Missing current option value: ${String(selection)}`);
  await dropdown.getByTitle(optionLabel, { exact: true }).click();
  await expect(dropdown).toHaveCount(0);
  if (!options.pendingConfirmation) await expect(control.locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," ant-select ")][1]').locator('.ant-select-selection-item')).toHaveAttribute('title', optionLabel);
}

function requestBody<T>(route: Route): T {
  return JSON.parse(route.request().postData() ?? '{}') as T;
}

function json(route: Route, data: unknown) {
  return route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ success: true, data })
  });
}

function errorResponse(route: Route, status: number, code: string, message: string) {
  return route.fulfill({
    status,
    contentType: 'application/json',
    body: JSON.stringify({ success: false, code, message })
  });
}

async function selectCompanyReference(page: Page) {
  const canvas = cozeCanvas(page);
  const reference = canvas.getByRole('combobox', { name: '公司名称来源字段' });
  await reference.click();
  const menu = canvas.locator('.saasforge-property-reference-options');
  await menu.getByText('开始', { exact: true }).click();
  expect(await menu.evaluate(element => {
    const bounds = element.getBoundingClientRect();
    return bounds.left >= 0 && bounds.right <= window.innerWidth;
  })).toBe(true);
  await menu.getByText('companyName', { exact: true }).click();
  await expect(reference).toContainText('开始 > companyName');
}

async function closeNodeProperties(page: Page) {
  await cozeCanvas(page).getByRole('button', { name: '关闭节点属性' }).click();
  await expect(cozeCanvas(page).getByTestId('workflow-properties')).toHaveCount(0);
}

function tenant() {
  return { tenantId: '101', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: 'Platform Administration', tenantVersion: '0' };
}

function authMe() {
  return { app: { appId: '1', appCode: 'platform', appName: 'Platform Console', appVersion: "1" }, dataScopes: ['agent:definition', 'agent:capability'].map(resourceCode => ({ resourceCode, scopeType: 'ALL', bindingId: null })), tenant: tenant(), principal: { principalType: 'SYS_USER', principalId: '1001', displayName: '工作流管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: ['agent:definition:read', 'agent:capability:read', 'workflow:template:read', 'workflow:template:edit', 'workflow:template:publish', 'workflow:run:runtime-read', 'workflow:run:form-read'], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}

function draftDigest(request: WorkflowDesignerAnalysisRequest) {
  const draft = request.draft;
  return `sha256:${createHash('sha256').update(JSON.stringify({
    flowCode: request.flowCode, version: request.version,
    draft: { ...draft, graphDefinition: { ...draft.graphDefinition, designerPayload: {} } }
  })).digest('hex')}`;
}

function draftAnalysis(request: WorkflowDesignerAnalysisRequest): WorkflowDesignerAnalysis {
  const fields: WorkflowDesignerField[] = [
    { path: 'limit', label: '查询数量', type: 'NUMBER', required: true, nullable: false, enumValues: [] },
    { path: 'companyName', label: '公司名称', type: 'STRING', required: false, nullable: false, enumValues: [] }
  ];
  const sourceFields = fields.map(field => ({ ...field, required: true }));
  const diagnostics: WorkflowTemplateValidationError[] = request.draft.nodes.flatMap(node => {
    const limit = (node.config.arguments as Record<string, unknown> | undefined)?.limit;
    return typeof limit === 'number' && limit < 0 ? [{ code: 'SAMPLE_LIMIT_INVALID', message: '查询数量必须大于零', nodeKey: node.nodeKey, field: 'config.arguments.limit' }] : [];
  });
  return {
    templateId: '7101', flowCode: request.flowCode, version: request.version, authoringDigest: draftDigest(request), revisionDigest: `sha256:${'a'.repeat(64)}`,
    nativeConditionAvailable: true, nativeConditionUnavailableReason: null, diagnostics,
    nodes: request.draft.nodes.map<WorkflowDesignerAnalysis['nodes'][number]>(node => {
      const type = node.nodeType;
      return {
        nodeKey: node.nodeKey, inputFields: type === 'TOOL' ? fields : [], outputPorts: [{ portKey: 'success', fields: sourceFields, available: true }],
        argumentsSchema: {}, argumentFields: type === 'TOOL' ? fields : [], inputAvailable: true,
        availableInputs: type === 'TOOL' ? sourceFields.map(field => ({
          path: field.path, referenceKey: field.path, sourceNodeKey: 'start', sourcePort: 'success', type: field.type,
          required: field.required, nullable: field.nullable, available: true, argumentReference: true
        })) : [],
        runtimeAvailable: true,
        testModes: type === 'CONDITION' || type === 'LOOP' ? ['CONDITION'] : type === 'TOOL' ? ['ARGUMENTS'] : ['FORM', 'APPROVAL', 'END'].includes(String(type)) ? ['SAMPLE_OUTPUT'] : []
      };
    }),
    edges: request.draft.graphDefinition.edges.map<WorkflowDesignerAnalysis['edges'][number]>(edge => ({
      edgeKey: edge.edgeKey, sourceNodeKey: edge.sourceNodeKey, sourcePort: edge.sourcePort, targetNodeKey: edge.targetNodeKey,
      sourceFields, targetFields: fields, available: true, runtimeAvailable: Object.keys(edge.inputMapping).length === 0, testModes: ['MAPPING']
    }))
  };
}

function historyRuntime(template: WorkflowTemplateDetail) {
  const now = '2026-09-08T02:00:00Z';
  return {
    run: { runId: '9201', tenantId: '101', sourceAppId: '1', flowCode: template.flowCode, flowMode: 'GRAPH', flowVersion: template.version,
      status: 'COMPLETED', createdAt: now, updatedAt: now, versionNo: '1' },
    summary: { nodeRunStatusCounts: { SUCCEEDED: '1' }, attemptStatusCounts: {}, tokenStatusCounts: {}, signalSubscriptionStatusCounts: {},
      hasReadyNode: false, hasRunningNode: false, hasWaitingNode: false, hasRetryScheduledNode: false },
    nodeRuns: [{ nodeRunId: '9301', runId: '9201', nodeKey: 'tool', nodeType: 'TOOL', status: 'SUCCEEDED', iterationNo: 0, iterationPath: '/',
      inputRefs: { companyName: '历史公司' }, outputRefs: { report: 'historical-company-output' }, selectedPorts: ['success'], error: {}, createdAt: now, updatedAt: now, versionNo: 1 }],
    attempts: [], tokens: [], signalSubscriptions: [], approvalTasks: [], approvalDecisions: [], joinSnapshots: [], branchSnapshots: [], nodeRunsTruncated: false,
    events: [{ sequence: '1', eventType: 'NODE_SUCCEEDED', payload: { nodeKey: 'tool' }, occurredAt: now }]
  };
}

function dataGraphTemplate(): WorkflowTemplateDetail {
  const template = emptyGraphTemplate();
  template.flowName = '字段与历史验收';
  template.nodes.push(node('tool', '查询公司', 'TOOL', 15, {
    capabilityScope: 'APP', capabilityCode: 'tenant.company.lookup', capabilityVersion: 3,
    arguments: { limit: 3, legacyOption: { keep: true } }, argumentRefs: {}, extensionConfig: { preserve: true }
  }, { x: 400, y: 180 }));
  template.graphDefinition.edges = [edge('start-tool', 'start', 'success', 'tool'), edge('tool-end', 'tool', 'success', 'end')];
  template.graphDefinition.designerPayload = layoutPayload([
    ['start', 80, 180, 180, 72], ['tool', 400, 160, 232, 116], ['end', 780, 180, 180, 72]
  ]);
  return template;
}

function emptyGraphTemplate(): WorkflowTemplateDetail {
  return {
    metadataScope: 'APP',
    flowCode: 'designer-e2e',
    flowName: '工作流设计器验收',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [
      node('start', '开始', 'START', 10, {}, { x: 80, y: 180 }),
      node('end', '结束', 'END', 20, {}, { x: 760, y: 180 })
    ],
    graphDefinition: {
      edges: [],
      limits: {},
      designerPayload: layoutPayload([
        ['start', 80, 180, 180, 72],
        ['end', 760, 180, 180, 72]
      ])
    }
  };
}

function startOnlyGraphTemplate(): WorkflowTemplateDetail {
  const template = emptyGraphTemplate();
  return {
    ...template,
    nodes: template.nodes.filter((item) => item.nodeType === 'START'),
    graphDefinition: {
      ...template.graphDefinition,
      edges: [],
      designerPayload: layoutPayload([
        ['start', 80, 180, 180, 72]
      ])
    }
  };
}

function allNodeTypesTemplate(): WorkflowTemplateDetail {
  const types: Array<[string, string, WorkflowNodeType, Record<string, unknown>]> = [
    ['start', '开始', 'START', { startInput: { mode: 'EMPTY' } }],
    ['form', '客户表单', 'FORM', {}],
    ['condition', '判断客户类型', 'CONDITION', { condition: createNativeCondition() }],
    ['fork', '并行处理', 'FORK', { branches: [{ portKey: 'branch-1', label: '分支 1' }, { portKey: 'branch-2', label: '分支 2' }] }],
    ['join', '汇聚处理', 'JOIN', { joinMode: 'ALL' }],
    ['loop', '循环核验', 'LOOP', { condition: createNativeCondition(true), maxIterations: 10, maxNodeExecutions: 100, outputStrategy: 'LAST' }],
    ['wait', '等待资料', 'WAIT', { wait: { mode: 'SIGNAL', signalType: 'document.ready', inputSchema: { type: 'object', properties: {}, additionalProperties: false } } }],
    ['approval', '人工审批', 'APPROVAL', { policy: { mode: 'FIRST_DECISION' }, assigneePolicy: { userIds: ['1001'] }, deadline: { mode: 'RELATIVE', seconds: 86400 } }],
    ['tool', '查询公司', 'TOOL', { successPorts: ['success'] }],
    ['agent', 'AI 资料核对', 'AGENT', { dataClassification: 'INTERNAL', deadlineSeconds: 3600, retentionSeconds: 604800 }],
    ['sandbox', '沙箱处理', 'SANDBOX', { successPorts: ['success'], sandbox: { template: {}, profile: {}, providerRoute: {}, process: { args: [], limits: {} }, waitTimeoutMillis: 3600000 } }],
    ['sub', '历史子流程', 'SUB_WORKFLOW', { flowCode: 'legacy-sub-flow' }],
    ['end', '结束', 'END', {}]
  ];
  const nodes = types.map(([key, name, type, config], index) => node(
    key,
    name,
    type,
    (index + 1) * 10,
    config,
    { x: 80 + (index % 4) * 320, y: 100 + Math.floor(index / 4) * 190 }
  ));
  const edges: WorkflowGraphEdge[] = [
    edge('start-form', 'start', 'success', 'form'),
    edge('form-condition', 'form', 'success', 'condition'),
    edge('condition-fork', 'condition', 'true', 'fork'),
    edge('fork-join-1', 'fork', 'branch-1', 'join'),
    edge('fork-join-2', 'fork', 'branch-2', 'join'),
    edge('join-loop', 'join', 'success', 'loop'),
    edge('loop-wait', 'loop', 'body', 'wait'),
    edge('wait-approval', 'wait', 'success', 'approval'),
    edge('approval-tool', 'approval', 'approved', 'tool'),
    edge('tool-agent', 'tool', 'success', 'agent'),
    edge('agent-sandbox', 'agent', 'success', 'sandbox'),
    edge('sandbox-end', 'sandbox', 'success', 'end')
  ];
  return {
    metadataScope: 'APP',
    flowCode: 'designer-e2e',
    flowName: '全组件工作流',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes,
    graphDefinition: {
      edges,
      limits: {},
      designerPayload: layoutPayload(nodes.map((item) => [
        item.nodeKey,
        (item.extension.layout as { x: number }).x,
        (item.extension.layout as { y: number }).y,
        item.nodeType === 'START' || item.nodeType === 'END' ? 180 : 232,
        item.nodeType === 'START' || item.nodeType === 'END' ? 80 : 116
      ]))
    }
  };
}


function node(
  nodeKey: string,
  nodeName: string,
  nodeType: WorkflowNodeType,
  sortNo: number,
  config: Record<string, unknown> = {},
  position?: { x: number; y: number }
): WorkflowTemplateNode {
  return {
    nodeKey,
    nodeType,
    nodeName,
    ownerType: nodeType === 'FORM' ? 'CUSTOMER' : 'PLATFORM',
    viewCode: nodeType.toLowerCase(),
    sortNo,
    required: true,
    nextRules: {},
    actionSchema: {},
    config,
    extension: {
      ports: ports(nodeType),
      ...(position ? { layout: position } : {})
    }
  };
}

function ports(nodeType: WorkflowNodeType) {
  const input = { portKey: 'in', label: '输入', direction: 'input' };
  const output = (portKey: string, label: string) => ({ portKey, label, direction: 'output' });
  if (nodeType === 'START') return [output('success', '成功')];
  if (nodeType === 'END') return [input];
  if (nodeType === 'CONDITION') return [input, output('true', '满足'), output('false', '不满足')];
  if (nodeType === 'FORK') return [input, output('branch-1', '分支 1'), output('branch-2', '分支 2')];
  if (nodeType === 'LOOP') return [input, output('body', '循环体'), output('done', '完成')];
  if (nodeType === 'APPROVAL') return [input, output('approved', '通过'), output('rejected', '拒绝')];
  return [input, output('success', '成功')];
}

function edge(
  edgeKey: string,
  sourceNodeKey: string,
  sourcePort: string,
  targetNodeKey: string
): WorkflowGraphEdge {
  return { edgeKey, sourceNodeKey, sourcePort, targetNodeKey, inputMapping: {} };
}

function layoutPayload(entries: Array<[string, number, number, number, number]>) {
  return {
    nodes: Object.fromEntries(entries.map(([key, x, y, width, height]) => [
      key,
      { x, y, width, height }
    ]))
  };
}

function designerCatalog() {
  return {
    sandboxTemplates: [{ metadataScope: 'APP', code: 'node-runtime', version: 2, displayName: 'Node.js 运行环境' }],
    sandboxProfiles: [{ metadataScope: 'GLOBAL', code: 'standard', version: 1, displayName: '标准规格' }],
    sandboxProviderRoutes: [{ metadataScope: 'GLOBAL', code: 'local-process', version: 1, displayName: '本地进程路由' }],
    loopReducerKeys: ['collect-all'], nodeCapabilities: [], toolCapabilities: []
  };
}

function agentDefinition() {
  return {
    definitionId: '8101',
    metadataScope: 'APP',
    code: 'document-reviewer',
    name: '资料核对助手',
    description: '核对客户资料',
    status: 'ACTIVE',
    lastReleaseNo: 2,
    studioAvailable: true, previewAvailable: false,
    versionNo: '3',
    createdAt: '2026-08-30T00:00:00Z',
    updatedAt: '2026-08-30T00:00:00Z'
  };
}

function agentRelease() {
  return {
    releaseId: '8202',
    definitionId: '8101',
    metadataScope: 'APP',
    releaseNo: 2,
    status: 'ACTIVE',
    content: {
      modelProfileCode: 'balanced',
      requiredProviderCapabilities: [],
      inputMessageClassification: 'INTERNAL',
      outputMessageClassification: 'INTERNAL',
      retentionPolicy: {
        messageContent: 'P7D',
        toolArguments: 'P7D',
        toolResult: 'P7D',
        approvalFrozenArguments: 'P7D'
      },
      timingPolicy: { approvalTtl: 'PT1H' },
      audiences: ['platform'],
      allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'],
      maxModelTurns: 8,
      maxToolCalls: 12,
      maxWriteActions: 3,
      maxWallClockMillis: '3600000',
      maxInputTokens: '16000',
      maxOutputTokens: '4000',
      maxOutputBytes: '1048576',
      minimumRiskLevel: 'READ_ONLY',
      minimumApprovalMode: 'NONE',
      systemInstructionPresent: true,
      systemInstructionBytes: 120
    },
    capabilityBindings: [],
    skillBindings: [],
    createdAt: '2026-08-30T00:00:00Z',
    publishedAt: '2026-08-30T00:00:00Z',
    versionNo: '1'
  };
}

function agentCapability(metadataScope: 'APP' | 'TENANT') {
  return {
    capabilityVersionId: '9103',
    metadataScope,
    capabilityCode: 'tenant.company.lookup',
    capabilityVersion: 3,
    executionTarget: 'LOCAL_TRUSTED',
    status: 'ACTIVE',
    dataClassification: 'INTERNAL',
    requiredPermissions: ['company:read'],
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['BEARER'],
    audiences: ['platform'],
    riskLevel: 'READ_ONLY',
    minimumApprovalMode: 'NONE',
    idempotencyMode: 'IDEMPOTENT',
    timeoutMillis: '30000',
    maxInputBytes: '65536',
    maxOutputBytes: '262144',
    publishedAt: '2026-08-30T00:00:00Z'
  };
}
