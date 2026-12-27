import { expect, type Locator, type Page } from '@playwright/test';
import { choose, mockClipboard, openMenu, platform, switchTenant, test } from './console';
import { changeDatasetStatus } from './datasets';

async function addDataset(page: Page, query: string) {
  await openMenu(page, '/platform/bi/datasets');
  await page.getByText('新增数据集', { exact: true }).click();
  const editor = page.getByRole('dialog');
  await editor.getByLabel('编码', { exact: true }).fill('WEEKLY_SALES');
  await editor.getByLabel('名称', { exact: true }).fill('周销售汇总');
  const source = editor.getByRole('combobox', { name: '已发布查询', exact: true });
  await choose(page, source, query, query);
  return editor;
}

async function pickChartItem(page: Page, label: string, text: string) {
  const field = page.locator('.analytics-editor-shell').getByRole('combobox', { name: label, exact: true });
  await expect(field).toBeEnabled();
  await field.press('ArrowDown');
  await page
    .locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option')
    .filter({ hasText: text })
    .click();
  await expect(field).toHaveAttribute('aria-expanded', 'false');
}

test('同一应用在两个租户接续编辑数据集，发布记录和停启状态同步，预览筛选不会沿用', async ({ consolePage: page }) => {
  const editor = await addDataset(page, 'sales_region_query');
  await editor.getByLabel('保存草稿').click();
  const main = page.locator('main');
  const region = main.getByLabel('region 预览值');
  await region.fill('华南');
  await main.getByLabel('预览', { exact: true }).click();
  await expect(main.getByRole('cell', { name: '华南', exact: true })).toBeVisible();
  await main.getByText('返回数据集列表').click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'WEEKLY_SALES' });
  await expect(row).toHaveCount(1);
  await switchTenant(page, '研发租户');
  await openMenu(page, '/platform/bi/datasets');
  await expect(row).toHaveCount(1);
  await row.getByText('编辑草稿').click();
  await expect(region).toHaveValue('');
  await expect(main).not.toContainText('预览成功');
  await main.getByLabel('名称', { exact: true }).fill('每周销售汇总');
  await main.getByLabel('保存草稿').click();
  await main.getByLabel('校验', { exact: true }).click();
  await main.getByLabel('发布', { exact: true }).click();
  await expect(main).toContainText('版本定义只读');
  await main.getByText('返回数据集列表').click();
  await expect(row).toContainText('已停用');
  await changeDatasetStatus(page, 'WEEKLY_SALES', '启用');
  await switchTenant(page, '演示租户');
  await openMenu(page, '/platform/bi/datasets');
  await expect(row).toContainText('每周销售汇总');
  await expect(row).toContainText('已启用');
  await row.getByText('版本历史').click();
  const history = page.getByRole('dialog');
  await expect(history).toContainText('1 条记录');
  await expect(history).toContainText('当前生效');
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await changeDatasetStatus(page, 'WEEKLY_SALES', '停用');
  await switchTenant(page, '研发租户');
  await openMenu(page, '/platform/bi/datasets');
  await expect(row).toContainText('已停用');
});

test('数据集草稿保存前逐项检查行数和超时，修正后才能校验发布', async ({ consolePage: page }) => {
  const editor = await addDataset(page, 'sales_daily_query');
  const checkLimits = async (form: Locator) => {
    const advanced = form.getByText('高级设置', { exact: true });
    await advanced.click();
    const limit = form.getByLabel('最大行数');
    const timeout = form.getByLabel('查询超时');
    const save = form.getByLabel('保存草稿');
    await limit.fill('501');
    await timeout.fill('16');
    await advanced.click();
    await save.click();
    await expect(limit).toBeFocused();
    await expect(limit).toHaveValue('501');
    await expect(form).toContainText('最大行数必须是 1 到 500 之间的整数');
    await expect(timeout).toHaveValue('16');
    await limit.fill('500');
    await expect(form).not.toContainText('最大行数必须是');
    await save.click();
    await expect(timeout).toBeFocused();
    await expect(form).toContainText('查询超时必须是 1 到 15 之间的整数');
    await timeout.fill('15');
    await save.click();
  };
  await checkLimits(editor);
  await expect(editor).toBeHidden();
  const main = page.locator('main');
  const check = main.getByLabel('校验', { exact: true });
  const publish = main.getByLabel('发布', { exact: true });
  await expect(publish).toBeDisabled();
  await checkLimits(main);
  await check.click();
  await expect(main.getByText('校验通过', { exact: true })).toBeVisible();
  await expect(publish).toBeEnabled();
  await publish.click();
  await expect(main).toContainText('版本定义只读');
});

test('窄屏新数据集定位必填项和空白、小数或越界限制，放弃后新建恢复默认值', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/datasets');
  await page.setViewportSize({ width: 657, height: 989 });
  const create = page.getByRole('button', { name: '新增数据集' });
  await create.click();
  const editor = page.getByRole('dialog', { name: '新增数据集' });
  const save = editor.getByLabel('保存草稿');
  const code = editor.getByLabel('编码', { exact: true });
  const name = editor.getByLabel('名称', { exact: true });
  await save.click();
  await expect(code).toBeFocused();
  await code.fill('REGION_TOTAL');
  await save.click();
  await expect(name).toBeFocused();
  await name.fill('区域合计');
  await expect(editor).not.toContainText('名称需填写');
  await editor.getByText('高级设置').click();
  const rows = editor.getByLabel('最大行数');
  const timeout = editor.getByLabel('查询超时');
  const ttl = editor.getByLabel('缓存 TTL');
  await rows.fill('');
  await timeout.fill('61');
  await ttl.fill('120.5');
  await save.click();
  await expect(rows).toBeFocused();
  await expect(rows).toHaveValue('');
  await rows.fill('300');
  await save.click();
  await expect(timeout).toBeFocused();
  await expect(timeout).toHaveValue('61');
  await timeout.fill('15');
  await save.click();
  await expect(ttl).toBeFocused();
  await expect(ttl).toHaveValue('120.5');
  const message = editor.getByText('缓存 TTL 必须是 60 到 300 之间的整数', { exact: true });
  await expect(message).toBeInViewport({ ratio: 0.95 });
  await ttl.fill('180');
  await expect(message).toBeHidden();
  await expect(code).toHaveValue('REGION_TOTAL');
  await ttl.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(editor).toBeHidden();
  await expect(create).toBeFocused();
  await create.click();
  await editor.getByText('高级设置').click();
  await expect(rows).toHaveValue('500');
  await expect(ttl).toHaveValue('60');
  await expect(name).toHaveValue('');
  await editor.getByRole('button', { name: '关闭', exact: true }).click();
  await expect(editor).toBeHidden();
});

test('必填的查看者筛选未输入时预览报错，输入后按值预览，重复修改支持空结果', async ({ consolePage: page }) => {
  const editor = await addDataset(page, 'risk_daily_query');
  await choose(page, editor.getByRole('combobox', { name: 'region 绑定类型' }), 'VIEWER_FILTER');
  await editor.getByLabel('保存草稿').click();
  await expect(editor).toBeHidden();
  const main = page.locator('main');
  const preview = main.getByLabel('预览', { exact: true });
  const region = main.getByLabel('region 预览值', { exact: true });
  await expect(region).toBeVisible();
  await preview.click();
  await expect(main).toContainText(/缺少.*region|region.*必填/);
  await expect(main).not.toContainText('预览成功');
  await region.fill('华北');
  await expect(main).not.toContainText(/缺少.*region|region.*必填/);
  await preview.click();
  await expect(main).toContainText('预览成功，返回 1 行');
  await expect(main.getByRole('cell', { name: '华北', exact: true })).toBeVisible();
  await region.fill('无匹配地区');
  await expect(main).not.toContainText('预览成功');
  await expect(main.getByRole('cell', { name: '华北', exact: true })).toHaveCount(0);
  await expect(preview).toBeEnabled();
  await preview.click();
  await expect(main).toContainText('预览成功，没有返回数据');
  await main.getByText('高级设置', { exact: true }).click();
  await main.getByLabel('最大行数').fill('20');
  await expect(main).not.toContainText('预览成功');
  await expect(preview).toBeDisabled();
  await expect(main.getByRole('cell', { name: '华北', exact: true })).toHaveCount(0);
});

test('查询新版本发布后，旧数据集草稿须改选新版本才能继续校验和发布', async ({ consolePage: page }) => {
  const form = await addDataset(page, 'sales_daily_query');
  await form.getByLabel('保存草稿').click();
  await expect(form).toBeHidden();
  const main = page.locator('main');
  await expect(main).toContainText('当前查询版本 ID 401');
  const copy = await mockClipboard(page);
  await copy(main, '复制当前查询版本 ID', '401');
  const check = main.getByLabel('校验', { exact: true });
  await check.click();
  await expect(main.getByText('校验通过', { exact: true })).toBeVisible();
  await openMenu(page, '/platform/bi/data-exchange');
  await main.getByRole('button', { name: '编辑 sales_daily_query', exact: true }).click();
  const query = page.getByRole('dialog', { name: '编辑 Query' });
  await query
    .getByLabel(/^SQL 编/)
    .fill('SELECT f.region, f.amount FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true');
  await query.getByText('解析 SQL 并填充 Schema').click();
  await expect(query.getByLabel('Schema 字段名 2')).toHaveValue('amount');
  await query.getByText('提交审核 Query').click();
  await query.getByText('审批发布 Query').click();
  await expect(query).toBeHidden();
  await openMenu(page, '/platform/bi/datasets');
  await main.locator('tr[data-row-key]').filter({ hasText: 'WEEKLY_SALES' }).getByText('编辑草稿').click();
  await expect(main).toContainText('当前查询版本 ID 401');
  await check.click();
  await expect(main).toContainText('版本已变化，请重新加载后再操作');
  await choose(
    page,
    main.getByRole('combobox', { name: '已发布查询', exact: true }),
    'sales_daily_query',
    'sales_daily_query'
  );
  await main.getByLabel('保存草稿').click();
  await check.click();
  await expect(main.getByText('校验通过', { exact: true })).toBeVisible();
  await main.getByLabel('发布', { exact: true }).click();
  await expect(main).toContainText('版本定义只读');
});

test('来源列切换为地区后求和不允许发布，改成计数校验通过', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/semantics');
  await page.getByRole('tab', { name: '指标', exact: true }).click();
  await page
    .locator('.ant-tabs-tabpane-active tr[data-row-key]')
    .filter({ hasText: 'quantity' })
    .getByText('编辑草稿')
    .click();
  const editor = page.locator('.analytics-editor-shell');
  const action = (name: string) => editor.getByLabel(name, { exact: true }).click();
  await expect(editor.getByLabel('名称', { exact: true })).toHaveValue('订单量');
  await choose(page, editor.getByRole('combobox', { name: '来源列' }), 'region');
  await action('保存草稿');
  await action('校验');
  await expect(editor.getByText('校验失败', { exact: true })).toBeVisible();
  await expect(editor.getByLabel('发布', { exact: true })).toBeDisabled();
  await choose(page, editor.getByRole('combobox', { name: '聚合方式' }), 'COUNT_DISTINCT');
  await action('保存草稿');
  await action('校验');
  await action('发布');
  await expect(editor).toContainText('版本定义只读');
});

test('指标切换为 COUNT 并发布，新增 KPI 预览按行数统计', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/semantics');
  const editor = page.locator('.analytics-editor-shell');
  const combo = (name: string) => editor.getByRole('combobox', { name, exact: true });
  const action = (name: string) => editor.getByLabel(name, { exact: true }).click();
  await page.getByRole('tab', { name: '指标', exact: true }).click();
  const row = page.locator('.ant-tabs-tabpane-active tr[data-row-key]').filter({ hasText: 'quantity' });
  await row.getByText('编辑草稿').click();
  await expect(editor.getByLabel('名称', { exact: true })).toHaveValue('订单量');
  await choose(page, combo('聚合方式'), 'COUNT');
  await action('保存草稿');
  await action('校验');
  await action('发布');
  await expect(editor).toContainText('版本定义只读');
  await openMenu(page, '/platform/bi/charts');
  await page.getByText('新增图表', { exact: true }).click();
  await editor.getByLabel('编码', { exact: true }).fill('QUANTITY_COUNT');
  await editor.getByLabel('名称', { exact: true }).fill('订单记录数');
  await choose(page, combo('图表类型'), 'KPI');
  await pickChartItem(page, 'Dataset', '销售日报 (SALES_DAILY)');
  await pickChartItem(page, '指标', '订单量 (QUANTITY)');
  await action('保存草稿');
  await expect(page).toHaveURL(/#\/platform\/bi\/charts\/\d+$/);
  await action('校验');
  await expect(editor.getByLabel('发布', { exact: true })).toBeEnabled();
  await action('预览');
  await expect(editor).toContainText('预览成功，数据 6 行');
  await expect(editor.locator('.ant-statistic-content-value')).toHaveText('6');
  await action('发布');
  await expect(editor).toContainText('版本定义只读');
});

test('图表引用的指标已换版，首页仍展示原版，草稿需刷新并改选新版后才能保存并预览', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/semantics');
  const editor = page.locator('.analytics-editor-shell');
  const field = (name: string) => editor.getByRole('combobox', { name, exact: true });
  const action = (name: string) => editor.getByLabel(name, { exact: true }).click();
  await page.getByRole('tab', { name: '指标', exact: true }).click();
  await page
    .locator('.ant-tabs-tabpane-active tr[data-row-key]')
    .filter({ hasText: 'quantity' })
    .getByText('编辑草稿')
    .click();
  await expect(editor.getByLabel('名称', { exact: true })).toHaveValue('订单量');
  await choose(page, field('聚合方式'), 'COUNT_ROWS');
  await action('保存草稿');
  await action('校验');
  await action('发布');
  await expect(editor).toContainText('版本定义只读');
  await page.getByText('返回业务后台').click();
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await platform(page);
  await openMenu(page, '/platform/bi/charts');
  await page.locator('tr[data-row-key]').filter({ hasText: 'ORDER_MIX' }).getByText('编辑草稿').click();
  await expect(editor.getByLabel('名称', { exact: true })).toHaveValue('各地区订单占比');
  await choose(page, field('图表类型'), 'TABLE');
  await page.getByText('确认切换').click();
  await action('保存草稿');
  await expect(editor).toContainText('数据集、维度或指标的发布版本已变更');
  await expect(editor.getByLabel('保存草稿')).toBeDisabled();
  await editor.getByRole('button', { name: '刷新可选版本', exact: true }).click();
  await pickChartItem(page, '指标', '订单量 (QUANTITY)');
  await action('保存草稿');
  await action('校验');
  await expect(editor.getByLabel('发布', { exact: true })).toBeEnabled();
  await action('预览');
  await expect(editor.getByRole('columnheader')).toHaveText(['销售地区', '订单量']);
  await expect(editor.getByRole('row').filter({ hasText: '华东' }).getByRole('cell')).toHaveText(['华东', '1']);
});

test('表格可只选维度，预览只返回一列并允许发布', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/charts');
  await page.getByText('新增图表', { exact: true }).click();
  const editor = page.locator('.analytics-editor-shell');
  const action = (name: string) => editor.getByLabel(name, { exact: true }).click();
  await editor.getByLabel('编码', { exact: true }).fill('SALES_REGIONS');
  await editor.getByLabel('名称', { exact: true }).fill('销售地区表');
  await choose(page, editor.getByRole('combobox', { name: '图表类型', exact: true }), 'TABLE');
  await pickChartItem(page, 'Dataset', '销售日报 (SALES_DAILY)');
  await pickChartItem(page, '维度', '销售地区 (REGION)');
  await action('保存草稿');
  await expect(page).toHaveURL(/#\/platform\/bi\/charts\/\d+$/);
  await action('校验');
  await expect(editor.getByLabel('发布', { exact: true })).toBeEnabled();
  await action('预览');
  await expect(editor.getByRole('columnheader')).toHaveText(['销售地区']);
  await expect(editor.getByRole('cell')).toHaveCount(6);
  await action('发布');
  await expect(editor).toContainText('版本定义只读');
});

test('停用销售日报后看板按组件报错，重试保留独立的趋势图，重新启用后恢复', async ({ consolePage: page }) => {
  const toggle = async (state: '启用' | '停用') => {
    await changeDatasetStatus(page, 'SALES_DAILY', state);
    await page.getByText('返回业务后台').click();
  };
  const grid = page.locator('.bi-dashboard-grid');
  await toggle('停用');
  await expect(grid).toContainText('BI_DEPENDENCY_UNAVAILABLE');
  await expect(grid.getByRole('button', { name: /重试/ })).toHaveCount(2);
  await expect(grid.locator('canvas')).toHaveCount(1);
  await grid.getByLabel('重试 chart_2').click();
  await expect(grid).toContainText('BI_DEPENDENCY_UNAVAILABLE');
  await expect(grid.getByRole('button', { name: /重试/ })).toHaveCount(2);
  await expect(grid.locator('canvas')).toHaveCount(1);
  await platform(page);
  await toggle('启用');
  await expect(grid.locator('canvas')).toHaveCount(3);
  await expect(grid.getByLabel('重试 chart_2')).toBeHidden();
});

test('订单看板的查询参数未填时等待输入，填入地区后展示该地区订单量', async ({ homePage: page }) => {
  await page.goto('/preview/prototype-hub.html#/dashboard/ORDERS');
  await expect(page).toHaveURL(/#\/dashboard\/ORDERS/);
  const grid = page.locator('.bi-dashboard-grid');
  await expect(grid).toContainText('等待筛选条件');
  const filter = page.getByLabel('订单地区', { exact: true });
  await filter.fill('华南');
  await expect(grid.locator('.ant-statistic-content-value')).toHaveText('187');
  await filter.fill('华东');
  await expect(grid.locator('.ant-statistic-content-value')).toHaveText('213');
  await filter.clear();
  await expect(grid).toContainText('等待筛选条件');
});
