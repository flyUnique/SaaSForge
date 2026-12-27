import { readFile } from 'node:fs/promises';
import { expect, type Page } from '@playwright/test';
import { choose, mockClipboard, openMenu, selectMenu, test } from './console';
import { interrupt } from './mockTransport';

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
  await expect(history.getByText(/^#1 RUN_STARTED/)).toBeVisible();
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
  await expect(history).toContainText('历史节点详情：review / 2003');
  await interrupt(page, /\/workflows\/runs\/2\/runtime\/nodes\/2003$/, 'send', 'GET');
  await history.getByText('刷新运行').click();
  await expect(history).toContainText('已保留上次详情');
  await expect(history).toContainText('历史节点详情：review / 2003');
  await retryNode.click();
  await expect(retryNode).toHaveCount(0);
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
