import { expect, type Page } from '@playwright/test';
import { test, choose, openMenu } from './console';
import { changeDatasetStatus } from './datasets';
import { startReport, publishAndRun, firstSheetXml } from './reportDesigner';

async function beginBinding(page: Page, code: string) {
  await page.getByRole('button', { name: '新增数据集' }).click();
  const drawer = page.getByRole('dialog', { name: '新增数据集' });
  await drawer.getByLabel('数据集键', { exact: true }).fill('orders');
  await choose(
    page,
    drawer.getByRole('combobox', { name: '已发布数据集' }),
    code + ' · v' + (code === 'SALES_DAILY' ? 2 : 1),
    code
  );
  for (const name of ['region', 'quantity']) await drawer.getByLabel('字段 ' + name, { exact: true }).check();
  return drawer;
}
async function addTableSlot(page: Page) {
  await page.getByRole('button', { name: '新增结果槽位' }).click();
  const slot = page.getByRole('dialog', { name: '新增结果槽位' });
  await slot.getByLabel('槽位键').fill('lines');
  await choose(page, slot.getByRole('combobox', { name: 'Slot 类型' }), '表格');
  await choose(page, slot.getByRole('combobox', { name: '数据集来源' }), 'orders');
  await slot.getByRole('button', { name: '保存结果槽位' }).click();
  await expect(slot).toBeHidden();
}

test('报表绑定订单汇总必填参数，运行时切换地区，已保存快照保留原查询结果', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  await btn('新增参数').click();
  const param = page.getByRole('dialog', { name: '新增参数' });
  await param.getByLabel('参数键').fill('area');
  await param.getByLabel('参数默认值').fill('华东');
  await param.getByRole('switch', { name: '必填' }).click();
  await btn('保存参数').click();
  await expect(param).toBeHidden();
  const drawer = await beginBinding(page, 'ORDER_SUMMARY');
  await btn('保存数据集').click();
  await expect(drawer).toContainText('必填参数 region 尚未映射');
  await drawer.getByLabel('参数 region').fill('PARAM(unknown)');
  await btn('保存数据集').click();
  await expect(drawer).toContainText('参数引用 unknown 不存在');
  await drawer.getByLabel('参数 region').fill('PARAM(area)');
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
  await go('C1');
  await formula.fill('SUM(DATASET:orders.quantity)');
  await formula.press('Enter');
  await saveAndCheck();
  await btn('预览').click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('213');
  await btn('返回设计').click();
  await publishAndRun(page);
  const run = page.getByRole('button', { name: '运行报表' });
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toContainText('213');
  const area = page.getByLabel('area', { exact: true });
  await area.fill('华南');
  await btn('收起参数').click();
  await expect(area).toBeHidden();
  await expect(grid).toContainText('213');
  await btn('展开参数').click();
  await expect(area).toHaveValue('华南');
  await btn('重置参数').click();
  await expect(area).toHaveValue('华东');
  await expect(btn('重置参数')).toBeDisabled();
  await area.fill('华南');
  await run.click();
  await expect(grid).toContainText('187');
  await btn('返回报表列表').click();
  await page.getByRole('tab', { name: '快照记录' }).click();
  const rows = page.locator('tr[data-row-key]:visible').filter({ hasText: '月度收益' });
  await expect(rows).toHaveCount(2);
  await rows.last().getByRole('button', { name: '查看结果' }).click();
  await expect(grid).toContainText('213');
  await expect(grid).not.toContainText('187');
});

test('绑定日报后设置排序、重复区域和结果槽位，明细和汇总随行展示', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const drawer = await beginBinding(page, 'SALES_DAILY');
  await choose(page, drawer.getByRole('combobox', { name: '排序字段' }), 'quantity');
  await btn('添加排序').click();
  await expect(drawer).toContainText('quantity · ASC');
  await btn('移除排序').click();
  await btn('添加排序').click();
  await drawer.getByLabel('唯一字段 quantity').check();
  await drawer.getByLabel('最大行数').fill('501');
  await btn('保存数据集').click();
  await expect(drawer).toContainText('最大行数不能超过目录上限 500');
  await drawer.getByLabel('最大行数').fill('500');
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
  await addTableSlot(page);
  await go('A1');
  await formula.fill('SUM(DATASET:orders.quantity)');
  await formula.press('Enter');
  await go('A3');
  await formula.press('Escape');
  await btn('添加区域').click();
  await saveAndCheck();
  await expect(page.getByRole('region', { name: '发布条件检查' })).toContainText('选择唯一的行键字段');
  await expect(btn('发布')).toBeDisabled();
  await btn('返回画布处理').click();
  await choose(page, page.getByRole('combobox', { name: '行键字段' }), 'quantity');
  await go('A3');
  await formula.fill('repeat_region_1.region');
  await formula.press('Enter');
  await saveAndCheck();
  await btn('预览').click();
  const preview = page.getByRole('region', { name: '用户呈现预览' });
  await expect(preview).toContainText('875');
  await expect(preview).toContainText(/西北.*华中.*西南.*华北.*华南.*华东/);
  await page.getByText('计算明细', { exact: true }).click();
  await expect(page.getByRole('region', { name: 'repeat_region_1 表格滚动区域' })).toContainText('213');
  await btn('返回设计').click();
  await publishAndRun(page);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText(/西北.*华中.*西南.*华北.*华南.*华东/);
  expect(await firstSheetXml(page)).toMatch(/875.*西北.*华中.*西南.*华北.*华南.*华东/);
});

test('自定义页面使用第二版经营汇总，校验唯一排序，运行和只读分享均按两行翻页', async ({ consolePage: page }) => {
  const { btn, saveAndCheck } = await startReport(page, false);
  const drawer = await beginBinding(page, 'SALES_DAILY');
  await choose(page, drawer.getByRole('combobox', { name: '排序字段' }), 'quantity');
  await btn('添加排序').click();
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
  await addTableSlot(page);
  await saveAndCheck();
  await expect(page.getByRole('region', { name: '发布条件检查' })).toContainText('最后一个排序字段必须是唯一查找字段');
  await btn('修改数据集 orders').click();
  const editor = page.getByRole('dialog', { name: '编辑数据集' });
  await editor.getByLabel('唯一字段 quantity').check();
  await btn('保存数据集').click();
  await btn('设计画布').click();
  await page.getByText('自定义页面', { exact: true }).click();
  await choose(page, page.getByRole('combobox', { name: 'Renderer', exact: true }), 'Operation summary v2');
  await page.getByLabel('Renderer 配置 title', { exact: true }).fill('按地区列示订单');
  await page.getByLabel('Renderer 配置 tablePageSize', { exact: true }).fill('2');
  await choose(page, page.getByRole('combobox', { name: 'Renderer 配置 density' }), 'COMPACT');
  await expect(page.getByLabel('保存草稿')).toBeEnabled();
  await btn('应用 Renderer 配置').click();
  await saveAndCheck();
  await btn('预览').click();
  const preview = page.getByRole('region', { name: '用户呈现预览' });
  await expect(preview).toContainText('按地区列示订单');
  await expect(preview).toContainText('共 6 行');
  await btn('返回设计').click();
  await publishAndRun(page);
  async function pages(tab: Page) {
    const table = tab.getByRole('region', { name: 'lines 明细' });
    await expect(table.getByRole('columnheader')).toHaveText(['region', 'quantity']);
    const next = table.getByRole('button', { name: '下一页' });
    const prev = table.getByRole('button', { name: '上一页' });
    await expect(table).toContainText(/西北.*85.*华中.*115/);
    await expect(table).not.toContainText('华东');
    await expect(prev).toBeDisabled();
    await next.click();
    await expect(table).toContainText(/西南.*123.*华北.*152/);
    await next.click();
    await expect(table).toContainText(/华南.*187.*华东.*213/);
    await expect(next).toBeDisabled();
    await prev.click();
    await expect(table).toContainText(/西南.*123.*华北.*152/);
  }
  await pages(page);
  await page.getByRole('button', { name: '分享', exact: true }).first().click();
  const share = page.getByRole('dialog', { name: '报表分享' });
  await share.getByText('1 小时').click();
  await btn('创建分享链接').click();
  const url = await share.getByRole('textbox', { name: '分享链接', exact: true }).inputValue();
  const shared = await page.context().newPage();
  await shared.goto(url);
  await expect(shared.getByText('只读分享')).toBeVisible();
  await pages(shared);
  await shared.close();
});

test('停用关联数据集会阻止报表执行，启用后可再次运行，失败不覆盖快照', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const drawer = await beginBinding(page, 'SALES_DAILY');
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
  await go('A1');
  await formula.fill('SUM(DATASET:orders.quantity)');
  await formula.press('Enter');
  await saveAndCheck();
  await publishAndRun(page);
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toContainText('875');
  const runWithStatus = async (status: '停用' | '启用') => {
    await btn('返回报表列表').click();
    await changeDatasetStatus(page, 'SALES_DAILY', status);
    await openMenu(page, '/platform/reports');
    const target = page.locator('tr[data-row-key]:visible').filter({ hasText: '月度收益' });
    await target.getByRole('button', { name: '运行', exact: true }).click();
    await btn('运行报表').click();
  };
  await runWithStatus('停用');
  await expect(page.getByText(/关联数据集已停用/)).toBeVisible();
  await expect(grid).toBeHidden();
  await runWithStatus('启用');
  await expect(grid).toContainText('875');
  await btn('返回报表列表').click();
  await page.getByRole('tab', { name: '快照记录' }).click();
  const snapshots = page.locator('tr[data-row-key]:visible').filter({ hasText: '月度收益' });
  await expect(snapshots).toHaveCount(2);
  await snapshots.last().getByRole('button', { name: '查看结果' }).click();
  await expect(grid).toContainText('875');
});
