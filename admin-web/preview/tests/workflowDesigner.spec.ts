import { readFile } from 'node:fs/promises';
import { expect, type Page } from '@playwright/test';
import { choose, mockClipboard, openMenu, selectMenu, test } from './console';
import { holdRead, interrupt } from './mockTransport';

async function designer(page: Page, published = false) {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const code = published ? 'request-review' : 'expense-check';
  const row = main.locator('tr[data-row-key]').filter({ hasText: code });
  if (published) {
    await mockClipboard(page);
    await row.getByRole('button', { name: '复制模板编码' }).click();
    await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(code);
  }
  await row.getByRole('link', { name: published ? '查看模板' : '编辑草稿' }).click();
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const dialog = (name: string) => page.getByRole('dialog', { name, exact: true });
  return { main, canvas, button, dialog };
}

test('工作流画布帮助、检查结果与添加连线分别关闭，取消后不带入旧选择', async ({ consolePage: page }) => {
  const { button, dialog } = await designer(page);
  const help = button('使用帮助');
  await help.click();
  await expect(dialog('使用帮助')).toContainText('expense-check');
  await dialog('使用帮助').getByText('关闭帮助').click();
  await expect(help).toBeFocused();
  const issues = button('查看检查结果');
  await issues.click();
  await expect(dialog('检查结果')).toBeVisible();
  await expect(dialog('检查结果').locator(':focus')).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(dialog('检查结果')).toBeHidden();
  await expect(issues).toBeFocused();
  const trigger = button('添加连线');
  const panel = dialog('添加连线');
  const confirm = panel.getByText('添加连线', { exact: true }).last();
  const source = panel.getByRole('combobox', { name: '来源节点', exact: true });
  const target = panel.getByRole('combobox', { name: '目标节点', exact: true });
  const port = panel.getByRole('combobox', { name: '输出端口', exact: true });
  await trigger.click();
  await expect(port).toBeDisabled();
  await confirm.click();
  await expect(panel).toContainText('请选择来源节点');
  await expect(source).toBeFocused();
  await choose(page, source, '开始');
  await expect(port).toBeEnabled();
  await choose(page, target, '判断金额');
  await port.press('ArrowDown');
  const outputs = await selectMenu(page, port);
  await outputs.locator('.ant-select-item-option').first().click();
  await confirm.click();
  await expect(panel).toContainText('相同来源、端口和目标的连接已经存在');
  await choose(page, source, '判断金额');
  await expect(panel).not.toContainText('相同来源、端口和目标的连接已经存在');
  await expect(panel.getByTitle('判断金额', { exact: true })).toHaveCount(1);
  await panel.getByRole('button', { name: '取消' }).click();
  await expect(panel).toBeHidden();
  await expect(trigger).toBeFocused();
  await trigger.click();
  await expect(port).toBeDisabled();
  await expect(panel).not.toContainText('请选择来源节点');
  await expect(panel.getByTitle('判断金额', { exact: true })).toHaveCount(0);
  await expect(panel.locator(':focus')).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(panel).toBeHidden();
  await expect(trigger).toBeFocused();
});

test('已发布的模板查看历史运行，翻页保留画布路径并切换执行明细，再刷新、收起和返回', async ({ consolePage: page }) => {
  const { button } = await designer(page, true);
  const trigger = button('检查历史运行');
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const close = history.getByRole('button', { name: '收起历史检查' });
  const next = history.getByText('下一页运行', { exact: true });
  const previous = history.getByText('上一页运行', { exact: true });
  const run = history.getByRole('combobox', { name: '历史运行' });
  const pick = async (id: string) => {
    await run.press('ArrowDown');
    const menu = await selectMenu(page, run);
    await menu.getByTitle(new RegExp('^' + id + ' · v1 · ')).click();
    await expect(history).toContainText('当前展示：运行 ' + id + ' · 历史版本 v1');
  };
  await trigger.click();
  await expect(close).toBeFocused();
  await expect(history).toContainText('第 1 / 2 页 · 21 条');
  await pick('3');
  await expect(history).toContainText('画布已显示该次运行路径');
  await choose(page, history.getByRole('combobox', { name: '历史节点' }), '填写申请 · collect');
  await expect(history).toContainText('历史节点详情：collect / 3002');
  await choose(page, history.getByRole('combobox', { name: '节点执行记录' }), '3002 · 第 1 次 · root · 已完成');
  await history.getByText('定位画布节点').click();
  await next.click();
  await expect(history).toContainText('第 2 / 2 页');
  await expect(history).toContainText('3（已选运行）');
  await expect(history).toContainText('历史节点详情：collect / 3002');
  await pick('26');
  await expect(history).not.toContainText('collect / 3002');
  await history.getByText('刷新运行').click();
  await expect(history).toContainText('当前展示：运行 26 · 历史版本 v1');
  await history.getByText('刷新列表').click();
  await previous.click();
  await expect(history).toContainText('第 1 / 2 页');
  await expect(history).toContainText('26（已选运行）');
  await close.click();
  await expect(trigger).toBeFocused();
  await trigger.click();
  await expect(history).toContainText('当前展示：运行 26 · 历史版本 v1');
  await close.press('Escape');
  await expect(history).toBeHidden();
  await expect(trigger).toBeFocused();
});

test('添加并行连线先取消再确认，重回列表导出时只新增一条边', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const exportTemplate = async (name: string) => {
    await main.getByRole('button', { name: '更多操作：' + name, exact: true }).click();
    const download = page.waitForEvent('download');
    await page.locator('.ant-dropdown:visible').getByRole('menuitem').filter({ hasText: '导出' }).click();
    return JSON.parse(await readFile(await (await download).path(), 'utf8'));
  };
  const source = await exportTemplate('信息核对');
  const template = source.template;
  template.flowName = '并行核对';
  template.nodes.push({ ...template.nodes[1], nodeKey: 'archive', nodeName: '归档', sortNo: 50, viewCode: 'archive' });
  template.graphDefinition.designerPayload.nodes.archive = { x: 406, y: 380, width: 232, height: 116 };
  await main.getByText('导入模板', { exact: true }).click();
  const importer = page.getByRole('dialog').last();
  await importer.getByLabel('模板 JSON').fill(JSON.stringify({ ...source, flowCode: 'parallel-check' }));
  await importer.getByText('导入为草稿').click();
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  const trigger = main.getByRole('button', { name: '添加连线', exact: true });
  await trigger.click();
  const panel = page.getByRole('dialog', { name: '添加连线', exact: true });
  const field = (name: string) => panel.getByRole('combobox', { name, exact: true });
  await choose(page, field('来源节点'), '开始');
  const port = field('输出端口');
  await port.press('ArrowDown');
  await (await selectMenu(page, port)).locator('.ant-select-item-option').click();
  await choose(page, field('目标节点'), '归档');
  const submit = panel.getByRole('button', { name: '添加连线', exact: true });
  await submit.click();
  const decision = page.getByRole('dialog', { name: '确认并行连接' });
  await expect(decision).toContainText('多个分支');
  await expect(field('来源节点')).toBeDisabled();
  await expect(port).toBeDisabled();
  await expect(field('目标节点')).toBeDisabled();
  await decision.getByText('取消连接', { exact: true }).click();
  await expect(decision).toBeHidden();
  await expect(panel.getByTitle('归档', { exact: true })).toBeVisible();
  await expect(submit).toBeEnabled();
  await expect(panel.locator(':focus')).toHaveCount(1);
  await expect(main).not.toContainText('未保存');
  await submit.click();
  await decision.getByRole('button', { name: '确认并行连接' }).click();
  await expect(decision).toBeHidden();
  await expect(panel).toBeHidden();
  await expect(main).toContainText('未保存');
  await expect(trigger).toBeFocused();
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(main).toContainText('已保存');
  await main.getByRole('button', { name: '返回', exact: true }).click();
  const saved = await exportTemplate('并行核对');
  expect(saved.template.graphDefinition.edges).toHaveLength(2);
  expect(saved.template.graphDefinition.edges).toEqual(
    expect.arrayContaining(
      ['end', 'archive'].map((targetNodeKey) =>
        expect.objectContaining({ sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey })
      )
    )
  );
});

test('历史检查区分尚未读取和已有详情，切到未运行分支清空旧节点，失败后只重试所选记录', async ({
  consolePage: page
}) => {
  const { button } = await designer(page, true);
  await button('检查历史运行').click();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const run = history.getByRole('combobox', { name: '历史运行' });
  await run.press('ArrowDown');
  await interrupt(page, /\/workflows\/runs\/2\/runtime\/events$/, 'send', 'GET');
  await (await selectMenu(page, run)).getByTitle(/^2 · v1 · /).click();
  const retryEvent = history.getByRole('button', { name: '重试事件' });
  await expect(retryEvent).toBeVisible();
  await expect(history).not.toContainText('已有事件已保留');
  await retryEvent.click();
  const firstEvent = history.getByText(/^#1 RUN_STARTED/);
  await expect(firstEvent).toBeFocused();
  await expect(firstEvent).toBeInViewport();
  await firstEvent.press('Enter');
  await expect(history.locator('details[open]').filter({ hasText: 'RUN_STARTED' })).toContainText('"input"');
  await firstEvent.press('Space');
  await expect(history.locator('details[open]').filter({ hasText: 'RUN_STARTED' })).toHaveCount(0);
  const node = history.getByRole('combobox', { name: '历史节点' });
  const record = history.getByRole('combobox', { name: '节点执行记录' });
  await choose(page, node, '填写申请 · collect');
  await expect(history).toContainText('历史节点详情：collect / 2002');
  await choose(page, node, '审批拒绝 · rejected');
  await expect(record).toBeDisabled();
  await expect(history).not.toContainText('历史节点详情');
  await interrupt(page, /\/workflows\/runs\/2\/runtime\/nodes\/2003$/, 'send', 'GET');
  await choose(page, node, '审核申请 · review');
  const retryNode = history.getByRole('button', { name: '重试节点' });
  await expect(retryNode).toBeVisible();
  await expect(history).not.toContainText('已保留上次详情');
  await retryNode.click();
  const nodeFacts = history.getByRole('heading', { name: '历史节点详情：review / 2003', exact: true });
  await expect(nodeFacts).toBeFocused();
  await expect(nodeFacts).toBeInViewport();
  await interrupt(page, /\/workflows\/runs\/2\/runtime\/nodes\/2003$/, 'send', 'GET');
  await history.getByText('刷新运行').click();
  await expect(history).toContainText('已保留上次详情');
  await expect(history).toContainText('历史节点详情：review / 2003');
  await retryNode.press('Enter');
  await expect(retryNode).toHaveCount(0);
  await expect(nodeFacts).toBeFocused();
  await expect(history.getByText(/^#1 RUN_STARTED/)).toHaveCount(1);
});

test('历史列表加载失败可从空状态重试，翻页失败再点下一页、刷新当前页和重试列表分别生效', async ({
  consolePage: page
}) => {
  const { button } = await designer(page, true);
  const scope = /\/workflows\/runs$/;
  const fail = () => interrupt(page, scope, 'send', 'GET');
  await fail();
  await button('检查历史运行').click();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const next = history.getByText('下一页运行');
  const previous = history.getByText('上一页运行');
  const retry = history.getByRole('button', { name: '重试列表' });
  const refresh = history.getByText('刷新列表');
  const first = '第 1 / 2 页 · 21 条';
  const second = '第 2 / 2 页 · 21 条';
  await expect(retry).toBeVisible();
  await expect(history).not.toContainText('已保留上次列表');
  await expect(history.getByRole('button', { name: '下一页运行' })).toBeDisabled();
  await retry.click();
  await expect(history).toContainText(first);
  await fail();
  await next.click();
  await expect(history).toContainText('第 2 页运行读取失败');
  await expect(history).toContainText(first);
  await next.click();
  await expect(history).toContainText(second);
  await fail();
  await previous.click();
  await expect(history).toContainText('第 1 页运行读取失败');
  await refresh.click();
  await expect(retry).toHaveCount(0);
  await expect(history).toContainText(second);
  await fail();
  await previous.click();
  await retry.click();
  await expect(history).toContainText(first);
  const run = history.getByRole('combobox', { name: '历史运行' });
  await interrupt(page, /\/workflows\/runs\/1\/runtime\/summary$/, 'send', 'GET');
  await run.press('ArrowDown');
  const runs = await selectMenu(page, run);
  await expect(runs.getByRole('option')).toHaveCount(20);
  await runs.getByRole('option', { name: /^1 · v1 · / }).click();
  await expect(history).toContainText('运行 1 读取失败，请重试');
  await history.getByRole('button', { name: '重试运行' }).click();
  await expect(history).toContainText('当前展示：运行 1 · 历史版本 v1');
  const refreshRun = history.getByRole('button', { name: '刷新运行' });
  await expect(refreshRun).toBeFocused();
  await interrupt(page, /\/workflows\/runs\/1\/runtime\/summary$/, 'send', 'GET');
  await refreshRun.press('Enter');
  const retryRun = history.getByRole('button', { name: '重试运行' });
  await expect(retryRun).toBeFocused();
  await expect(history).toContainText('已保留上次结果');
  await retryRun.press('Enter');
  await expect(retryRun).toHaveCount(0);
  await expect(refreshRun).toBeFocused();
});

test('画布加载较晚也不抢走历史下拉的焦点，选择运行后能继续操作画布', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  let release!: () => void;
  const loading = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(
    '**/coze-workflow/index.html*',
    async (route) => {
      await loading;
      await route.continue();
    },
    { times: 1 }
  );
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const run = history.getByRole('combobox', { name: '历史运行' });
  const designer = page.getByTestId('coze-workflow-designer');
  try {
    await main
      .locator('tr[data-row-key]')
      .filter({ hasText: 'request-review' })
      .getByRole('link', { name: '查看模板' })
      .click();
    await main.getByRole('button', { name: '检查历史运行' }).click();
    await expect(history).toContainText('第 1 / 2 页');
    await run.press('ArrowDown');
    await expect(await selectMenu(page, run)).toBeVisible();
    await expect(designer).toHaveAttribute('aria-busy', 'true');
  } finally {
    release();
  }
  await expect(designer).toHaveAttribute('aria-busy', 'false');
  await expect(run).toBeFocused();
  await (await selectMenu(page, run)).getByTitle(/^1 · v1 · /).click();
  await expect(history).toContainText('当前展示：运行 1 · 历史版本 v1');
  await history.getByRole('button', { name: '收起历史检查' }).click();
  await expect(history).toBeHidden();
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  await canvas.getByText('填写申请', { exact: true }).first().click();
  await expect(canvas.getByRole('button', { name: '关闭节点属性' })).toBeVisible();
});

async function editReviewForm(page: Page) {
  const { main, canvas } = await designer(page, true);
  await main.getByText('创建新版本', { exact: true }).click();
  await expect(page).toHaveURL(/request-review\/versions\/2\/designer/);
  await canvas.getByText('填写申请', { exact: true }).first().click();
  const open = canvas.getByRole('button', { name: '选择已有表单', exact: true });
  const modal = canvas.getByRole('dialog', { name: '选择已有表单' });
  return { main, canvas, open, modal };
}

test('发布版复制为草稿，表单来源跨范围重试、只读预览、取消和确认选择', async ({ consolePage: page }) => {
  const { main, canvas, open, modal } = await editReviewForm(page);
  await open.click();
  const apply = modal.getByRole('button', { name: '使用此表单' });
  const source = modal.getByRole('button', { name: '申请审批 · v1', exact: true });
  const scope = modal.getByRole('combobox', { name: '来源模板范围' });
  const search = modal.getByLabel('搜索来源流程');
  const select = modal.getByRole('button', { name: '选择 填写申请' });
  const field = modal.getByLabel('申请说明');
  await expect(apply).toBeDisabled();
  await expect(modal.getByRole('button', { name: '信息核对 · 尚未发布' })).toBeDisabled();
  await interrupt(page, /\/workflow\/templates\/request-review\/versions\/1$/, 'send', 'GET');
  await source.click();
  await expect(modal).toContainText('表单加载失败');
  await scope.press('ArrowDown');
  await canvas.getByTitle('当前租户', { exact: true }).click();
  const team = modal.getByRole('button', { name: '团队申请 · v1' });
  await expect(team).toBeVisible();
  await expect(modal).not.toContainText('表单加载失败');
  await expect(source).toBeHidden();
  await expect(modal).toContainText('先选择左侧流程');
  await search.fill('不匹配的来源');
  await search.press('Enter');
  await expect(modal).toContainText('没有匹配');
  await search.fill('团队申请');
  await search.press('Enter');
  await team.click();
  await select.click();
  await expect(field).toBeDisabled();
  await expect(modal.getByLabel('已核对团队信息')).toBeDisabled();
  await expect(apply).toBeEnabled();
  await modal.getByRole('button', { name: /取\s*消/ }).click();
  await expect(modal).toBeHidden();
  await expect(open).toBeFocused();
  await open.press('Enter');
  await expect(search).toHaveValue('');
  await expect(apply).toBeDisabled();
  await source.click();
  await select.click();
  await expect(field).toBeDisabled();
  await expect(modal.getByLabel('已核对信息')).toBeDisabled();
  await scope.press('ArrowDown');
  await canvas.getByTitle('当前租户', { exact: true }).click();
  await expect(apply).toBeDisabled();
  await expect(field).toBeHidden();
  await team.click();
  await select.click();
  await apply.click();
  await expect(modal).toBeHidden();
  await expect(open).toBeFocused();
  const preview = canvas.getByRole('button', { name: '预览表单' });
  await preview.click();
  const detail = canvas.getByRole('dialog', { name: '表单字段预览' });
  await expect(detail.getByLabel('申请说明')).toBeDisabled();
  await expect(detail.getByLabel('已核对团队信息')).toBeDisabled();
  await detail.getByRole('button', { name: '关闭预览' }).click();
  await expect(preview).toBeFocused();
  await expect(main).toContainText('未保存');
  await canvas.getByRole('button', { name: '关闭节点属性' }).click();
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(main).toContainText('已保存');
  await main.getByRole('button', { name: '返回', exact: true }).click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'request-review' });
  await row.getByRole('link', { name: '编辑草稿' }).click();
  await canvas.getByText('填写申请', { exact: true }).first().click();
  await preview.click();
  await expect(detail.getByLabel('已核对团队信息')).toBeDisabled();
});

test('表单来源目录重试，读取中切换范围不残留加载状态，旧响应不能覆盖新表单', async ({ consolePage: page }) => {
  const { canvas, open, modal } = await editReviewForm(page);
  await interrupt(page, /\/workflow\/templates$/, 'send', 'GET');
  await open.press('Enter');
  await expect(modal).toContainText('流程目录加载失败');
  await modal.getByRole('button', { name: '重试目录' }).click();
  const source = modal.getByRole('button', { name: '申请审批 · v1' });
  await expect(source).toBeEnabled();
  const resume = await holdRead(page, /\/workflow\/templates\/request-review\/versions\/1$/);
  const scope = modal.getByRole('combobox', { name: '来源模板范围' });
  const panel = modal.getByRole('region', { name: '选择表单与预览' });
  const loading = panel.getByRole('status').filter({ hasText: '正在读取表单' });
  try {
    await source.click();
    await expect(loading).toBeVisible();
    await scope.press('ArrowDown');
    await canvas.getByTitle('当前租户', { exact: true }).click();
    const team = modal.getByRole('button', { name: '团队申请 · v1' });
    await expect(team).toBeVisible();
    await expect(loading).toBeHidden();
    await expect(panel).toContainText('先选择左侧流程');
    await interrupt(page, /\/workflow\/templates\/team-request\/versions\/1$/, 'send', 'GET');
    await team.click();
    await panel.getByRole('button', { name: '重试表单' }).click();
    await panel.getByRole('button', { name: '选择 填写申请' }).click();
    await expect(panel.getByLabel('申请说明')).toBeDisabled();
  } finally {
    await resume();
  }
  await expect(panel.getByLabel('已核对团队信息')).toBeDisabled();
  await expect(modal.getByRole('button', { name: '团队申请 · v1' })).toHaveAttribute('aria-pressed', 'true');
  await expect(modal.getByRole('button', { name: '使用此表单' })).toBeEnabled();
  await page.keyboard.press('Escape');
  await expect(modal).toBeHidden();
  await expect(open).toBeFocused();
});

test('选择已有表单目录键盘翻到第二页再返回，按流程名称筛选重置页码', async ({ consolePage: page }) => {
  test.setTimeout(90_000);
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const create = page.getByRole('dialog').last();
  for (let i = 1; i <= 8; i++) {
    await main.getByText('新增模板', { exact: true }).click();
    await create.getByLabel('模板编码', { exact: true }).fill('form-source-' + i);
    await create.getByLabel('模板名称', { exact: true }).fill('资料收集 ' + i);
    await create.getByText('创建草稿', { exact: true }).click();
    await main.getByRole('button', { name: '返回', exact: true }).click();
    await expect(main.getByText('资料收集 ' + i, { exact: true }).first()).toBeVisible();
  }
  const { open, modal } = await editReviewForm(page);
  await open.click();
  const catalog = modal.getByRole('region', { name: '表单来源流程' });
  const pager = catalog.locator('.ant-pagination');
  const current = pager.locator('input');
  const next = pager.locator('.ant-pagination-next');
  const prev = pager.locator('.ant-pagination-prev');
  await expect(current).toHaveValue('1');
  await current.press('Tab');
  await expect(next).toBeFocused();
  await next.press('Enter');
  await expect(current).toHaveValue('2');
  await expect(current).toBeFocused();
  await expect(next).toHaveAttribute('aria-disabled', 'true');
  await expect(catalog.getByRole('button', { name: /尚未发布/ })).toHaveCount(1);
  await current.press('Shift+Tab');
  await expect(prev).toBeFocused();
  await prev.press('Enter');
  await expect(current).toHaveValue('1');
  await expect(current).toBeFocused();
  await current.fill('2');
  await current.press('Enter');
  await expect(next).toHaveAttribute('aria-disabled', 'true');
  const search = catalog.getByLabel('搜索来源流程');
  await search.fill('申请审批');
  await search.press('Enter');
  await expect(catalog.getByRole('button', { name: '申请审批 · v1' })).toBeEnabled();
  await expect(pager).toBeHidden();
  await search.fill('');
  await search.press('Enter');
  await expect(current).toHaveValue('1');
  await modal.getByRole('button', { name: /取\s*消/ }).click();
  await expect(open).toBeFocused();
});

for (const width of [390, 657, 1280]) {
  test(`工作流重进草稿后首次点击打开节点，范围与预览不遮挡 @${width}`, async ({ consolePage: page }) => {
    const { main, canvas } = await designer(page, true);
    await main.getByText('创建新版本', { exact: true }).click();
    await expect(page).toHaveURL(/request-review\/versions\/2\/designer/);
    await main.getByRole('button', { name: '返回', exact: true }).click();
    await page.setViewportSize({ width, height: 890 });
    const row = main.getByRole('row').filter({ hasText: 'request-review' });
    await row.getByRole('link', { name: '编辑草稿' }).click();
    const node = canvas.getByText('填写申请', { exact: true }).first();
    await node.click();
    const open = canvas.getByRole('button', { name: '选择已有表单', exact: true });
    await expect(open).toBeVisible();
    await open.click();
    const modal = canvas.getByRole('dialog', { name: '选择已有表单' });
    const source = modal.getByRole('button', { name: '申请审批 · v1', exact: true });
    await source.click();
    await modal.getByRole('button', { name: '选择 填写申请' }).click();
    await expect(modal.getByLabel('已核对信息')).toBeDisabled();
    const catalog = modal.getByRole('region', { name: '表单来源流程' });
    await expect
      .poll(() =>
        catalog.evaluate((el) => {
          const scope = el.querySelector('.ant-select')!.getBoundingClientRect();
          const search = el.querySelector('.ant-input-search')!.getBoundingClientRect();
          return {
            gap: Math.round(search.top - scope.bottom),
            widthDifference: Math.round(search.width - scope.width)
          };
        })
      )
      .toEqual({ gap: 8, widthDifference: 0 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(1);
    for (const area of [main, modal, catalog, modal.getByRole('region', { name: '选择表单与预览' })])
      expect(await area.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
    const cancel = modal.getByRole('button', { name: /取\s*消/ });
    await expect(cancel).toBeInViewport();
    await expect(modal.getByRole('button', { name: '使用此表单' })).toBeInViewport();
    await cancel.click();
    await expect(open).toBeFocused();
    await expect(main).toContainText('已保存');
  });
}

test('历史运行清除选中时移除对应事实和告警，慢请求不能留下空编号或盖回原选择', async ({ consolePage: page }) => {
  const { button } = await designer(page, true);
  await button('检查历史运行').click();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const run = history.getByRole('combobox', { name: '历史运行' });
  const select = history.locator('.ant-select').filter({ has: page.getByRole('combobox', { name: '历史运行' }) });
  const pick = async (id: string) => {
    await run.press('ArrowDown');
    await (await selectMenu(page, run)).getByTitle(new RegExp('^' + id + ' · v1 · ')).click();
  };
  const cleared = async () => {
    await select.hover();
    await select.locator('.ant-select-clear').click();
    await expect(history).toContainText('选择一次运行开始检查');
    await expect(history).not.toContainText(/正在读取运行|当前展示|历史节点详情|运行事件|读取失败/);
    await expect(run).toBeFocused();
  };
  await pick('2');
  await expect(history).toContainText('运行事件 · 2');
  for (const width of [657, 360]) {
    await page.setViewportSize({ width, height: 740 });
    await expect(history).toContainText('历史节点详情：review / 2003');
    await expect(history).toContainText('画布已显示该次运行路径');
    const body = history.locator('.workflow-run-inspector-body');
    await expect.poll(() => body.evaluate((e) => e.scrollWidth - e.clientWidth)).toBeLessThanOrEqual(1);
  }
  const next = history.getByRole('button', { name: '下一页运行' });
  const prev = history.getByRole('button', { name: '上一页运行' });
  await next.press('Enter');
  await expect(prev).toBeFocused();
  await expect(history).toContainText('2（已选运行）');
  await expect(history).toContainText('历史节点详情：review / 2003');
  await prev.press('Enter');
  await expect(next).toBeFocused();
  await page.setViewportSize({ width: 657, height: 989 });
  await cleared();
  const resume = await holdRead(page, /\/workflows\/runs\/1\/runtime\/summary$/);
  try {
    await pick('1');
    await expect(history).toContainText('正在读取运行 1');
    await cleared();
  } finally {
    await resume();
  }
  await interrupt(page, /\/workflows\/runs\/3\/runtime\/summary$/, 'send', 'GET');
  await pick('3');
  await expect(history).toContainText('运行 3 读取失败');
  await cleared();
  await pick('2');
  await expect(history).toContainText('当前展示：运行 2 · 历史版本 v1');
  await expect(history).not.toContainText('运行 1 读取失败');
});

test('历史检查窄屏分页、失败重试和刷新保持面板内的操作位置，慢翻页不抢回焦点', async ({ consolePage: page }) => {
  const { button } = await designer(page, true);
  await page.setViewportSize({ width: 360, height: 740 });
  await button('检查历史运行').click();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const action = (name: string) => history.getByRole('button', { name, exact: true });
  const next = action('下一页运行');
  const prev = action('上一页运行');
  const refresh = action('刷新列表');
  const retry = action('重试列表');
  const close = action('收起历史检查');
  const scope = /\/workflows\/runs$/;
  await expect(next).toBeEnabled();
  await next.press('Enter');
  await expect(history).toContainText('第 2 / 2 页');
  await expect(prev).toBeFocused();
  await expect(prev).toBeInViewport();
  await expect(refresh).toBeInViewport({ ratio: 0.98 });
  await interrupt(page, scope, 'send', 'GET');
  await prev.press('Enter');
  await expect(history).toContainText('第 1 页运行读取失败');
  await expect(retry).toBeFocused();
  await retry.press('Enter');
  await expect(history).toContainText('第 1 / 2 页');
  await expect(next).toBeFocused();
  await refresh.press('Enter');
  await expect(refresh).toBeEnabled();
  await expect(refresh).toBeFocused();
  const resume = await holdRead(page, scope);
  try {
    await next.press('Enter');
    await expect(refresh).toBeDisabled();
    await page.keyboard.press('Shift+Tab');
    await expect(history.getByRole('combobox', { name: '历史运行' })).toBeFocused();
    await page.keyboard.press('Shift+Tab');
    await expect(close).toBeFocused();
  } finally {
    await resume();
  }
  await expect(history).toContainText('第 2 / 2 页');
  await expect(close).toBeFocused();
  await close.press('Escape');
  await expect(history).toBeHidden();
  await expect(button('检查历史运行')).toBeFocused();
});

test('窄屏浏览已发布流程后返回到原卡片的查看模板入口，筛选保留', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  await page.setViewportSize({ width: 390, height: 780 });
  const main = page.locator('main');
  await main.getByRole('button', { name: /筛选条件 · 应用共享/ }).click();
  const keyword = main.getByRole('textbox', { name: '模板编码 / 名称' });
  await keyword.fill('request-review');
  await keyword.press('Enter');
  await expect(main.getByRole('article')).toHaveCount(1);
  const link = main.getByRole('link', { name: '查看模板', exact: true });
  const before = page.url();
  await link.press('Enter');
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  await expect(canvas.getByText('填写申请', { exact: true }).first()).toBeVisible();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  await main.getByRole('button', { name: '检查历史运行', exact: true }).click();
  await history.getByRole('button', { name: '收起历史检查' }).click();
  await expect(history).toBeHidden();
  const help = main.getByRole('button', { name: '使用帮助', exact: true });
  const tips = page.getByRole('dialog', { name: '使用帮助', exact: true });
  // Escape during the first opening can remove the dialog before its exit motion runs.
  await help.click();
  await expect(tips).toContainText('request-review');
  await page.keyboard.press('Escape');
  await expect(tips).toBeHidden();
  await expect(help).toBeFocused();
  await page.keyboard.press('Enter');
  await tips.getByRole('button', { name: '关闭帮助' }).click();
  await expect(tips).toBeHidden();
  await expect(help).toBeFocused();
  const back = main.getByRole('button', { name: '返回', exact: true });
  await expect(back).toBeVisible();
  await back.press('Enter');
  await expect(page).toHaveURL(before);
  await expect(main.getByRole('article')).toHaveCount(1);
  await expect(link).toBeFocused();
  await expect(link).toBeInViewport();
  await expect(link).toBeEnabled();
  await link.click({ trial: true });
});
