import { expect, type Locator, type Page } from '@playwright/test';
import { holdRead, interrupt } from './mockTransport';
import { test, choose, openMenu, selectMenu, expectReadyButton } from './console';
import { changeDatasetStatus } from './datasets';
import { startReport, publishAndRun, firstSheetXml } from './reportDesigner';

async function beginBinding(page: Page, code: string, key = 'orders') {
  await page.getByRole('button', { name: '新增数据集' }).click();
  return fillBinding(page, code, key);
}

async function fillBinding(page: Page, code: string, key: string) {
  const drawer = page.getByRole('dialog', { name: '新增数据集' });
  await drawer.getByLabel('数据集键', { exact: true }).fill(key);
  await choose(
    page,
    drawer.getByRole('combobox', { name: '已发布数据集' }),
    code + ' · v' + (code === 'SALES_DAILY' ? 2 : 1),
    code
  );
  for (const name of ['region', 'quantity']) await drawer.getByLabel('字段 ' + name, { exact: true }).check();
  return drawer;
}
async function saveDailyBinding(page: Page, drawer: Locator) {
  const btn = (name: string) => drawer.getByRole('button', { name, exact: true });
  await choose(page, drawer.getByRole('combobox', { name: '排序字段' }), 'quantity');
  await btn('添加排序').click();
  await drawer.getByLabel('唯一字段 quantity').check();
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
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
  const restore = btn('恢复提交参数');
  await area.fill('华北');
  await expect(grid).toContainText('187');
  await restore.press('Enter');
  await expect(area).toHaveValue('华南');
  await expect(restore).toBeHidden();
  await expect(area).toBeFocused();
  await area.fill('');
  await run.click();
  await expect(area).toHaveAttribute('aria-invalid', 'true');
  await expect(grid).toContainText('187');
  await btn('收起参数').click();
  await restore.click();
  await expect(btn('展开参数')).toBeFocused();
  await expect(area).toBeHidden();
  await btn('展开参数').click();
  await expect(area).toHaveValue('华南');
  await expect(area).toHaveAttribute('aria-invalid', 'false');
  await btn('重置参数').press('Enter');
  await expect(area).toHaveValue('华东');
  await expect(area).toBeFocused();
  await expect(grid).toContainText('187');
  await restore.click();
  await expect(area).toHaveValue('华南');
  await expect(restore).toBeHidden();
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

test('报表预览不截断超限结果，修改数据集上限后重新取数并汇总全部记录', async ({ consolePage: page }) => {
  const { btn, go, formula } = await startReport(page, false);
  const drawer = await beginBinding(page, 'SALES_DAILY');
  await drawer.getByLabel('最大行数').fill('5');
  await saveDailyBinding(page, drawer);
  await go('A1');
  await formula.fill('SUM(DATASET:orders.quantity)');
  await formula.press('Enter');
  await btn('预览').click();
  await expect(page.getByText(/报表超出限制，请检查数据集最大行数/)).toBeVisible();
  await expect(btn('预览结果')).toBeDisabled();
  await btn('编辑数据集 orders').click();
  const edit = page.getByRole('dialog', { name: '编辑数据集' });
  await expect(edit.getByLabel('最大行数')).toHaveValue('5');
  await edit.getByLabel('最大行数').fill('6');
  await edit.getByRole('button', { name: '保存数据集' }).click();
  await expect(edit).toBeHidden();
  await btn('预览').click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('875');
  await expect(page.getByText(/报表超出限制，请检查数据集最大行数/)).toHaveCount(0);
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
  const previewTable = preview.getByRole('region', { name: 'lines 明细' });
  const previewNext = previewTable.getByRole('button', { name: '下一页' });
  await previewNext.press('Enter');
  await expect(previewTable).toContainText(/西南.*123.*华北.*152/);
  await previewNext.press('Enter');
  await expect(previewTable).toContainText(/华南.*187.*华东.*213/);
  await expectReadyButton(previewTable.getByRole('button', { name: '上一页' }));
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
    const print = tab.getByRole('button', { name: '打印', exact: true });
    const endpoint = /\/slots\/lines$/;
    const resume = await holdRead(tab, endpoint);
    await next.press('Enter');
    await expect(table.getByRole('status')).toBeVisible();
    await expect(print).toBeDisabled();
    await expect(next).toBeDisabled();
    await resume();
    await expect(table).toContainText(/西南.*123.*华北.*152/);
    await expectReadyButton(next);
    await interrupt(tab, endpoint, 'response', 'GET');
    await tab.keyboard.press('Enter');
    await expect(table.getByRole('alert')).toBeVisible();
    await expect(table).not.toContainText('西南');
    await expect(print).toBeDisabled();
    const retry = table.getByRole('button', { name: '重试' });
    await expectReadyButton(retry);
    await tab.keyboard.press('Enter');
    await expect(table).toContainText(/华南.*187.*华东.*213/);
    await expect(next).toBeDisabled();
    await expectReadyButton(prev);
    await tab.keyboard.press('Enter');
    await expect(table).toContainText(/西南.*123.*华北.*152/);
    await expectReadyButton(prev);
    await expect(print).toBeEnabled();
    await tab.evaluate(() => {
      window.print = () => {
        document.body.dataset.printed = 'true';
        window.dispatchEvent(new Event('afterprint'));
      };
    });
    await print.press('Enter');
    await expect(tab.locator('body')).toHaveAttribute('data-printed', 'true');
    await expect(print).toBeFocused();
    await tab.emulateMedia({ media: 'print' });
    await expect(tab.getByRole('heading', { name: '按地区列示订单' })).toBeVisible();
    await expect(table).toContainText(/西南.*123.*华北.*152/);
    await expect(table).not.toContainText(/华东|西北/);
    // The layout's nested flex column uses width: 0 on screen. Hidden controls alone do not prove it prints.
    for (const value of ['西南', '123', '华北', '152']) {
      await expect(table.getByRole('cell', { name: value, exact: true })).toBeInViewport();
    }
    await expect(print).toBeHidden();
    await expect(next).toBeHidden();
    await expect(tab.getByRole('button', { name: '返回报表列表' })).toBeHidden();
    await expect(tab.getByRole('button', { name: '运行报表' })).toBeHidden();
    await expect(tab.getByRole('button', { name: /打开用户菜单/ })).toBeHidden();
    await expect(tab.getByRole('menuitem')).toHaveCount(0);
    await expect(tab.getByRole('button', { name: '退出' })).toBeHidden();
    if (tab !== page) await expect(tab.getByText('只读分享')).toBeVisible();
    await tab.emulateMedia({ media: 'screen' });
    await expect(print).toBeVisible();
    await expect(next).toBeEnabled();
    await expect(table).toContainText(/西南.*123.*华北.*152/);
    if (tab === page) await expect(tab.getByRole('button', { name: '返回报表列表' })).toBeVisible();
    else await expect(tab.getByRole('button', { name: /分享|导出/ })).toHaveCount(0);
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

test('归档报表重新启用前检查数据集状态，失败保留归档，恢复依赖后可运行', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const drawer = await beginBinding(page, 'SALES_DAILY');
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
  await go('A1');
  await formula.fill('SUM(DATASET:orders.quantity)');
  await formula.press('Enter');
  await saveAndCheck();
  await publishAndRun(page);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('875');
  await btn('返回报表列表').click();
  const row = page.locator('tr[data-row-key]:visible').filter({ hasText: '月度收益' });
  const action = async (name: string) => {
    await row.getByRole('button', { name: '更多' }).click();
    await page.getByRole('group', { name: '更多报表操作' }).getByRole('button', { name, exact: true }).click();
  };
  await action('归档');
  await btn('确认归档').click();
  await expect(row).toContainText('已归档');
  for (const status of ['停用', '启用'] as const) {
    await changeDatasetStatus(page, 'SALES_DAILY', status);
    await openMenu(page, '/platform/reports');
    await action('启用');
    if (status === '停用') {
      await expect(page.getByRole('alert').filter({ hasText: /数据集/ })).toBeVisible({ timeout: 3200 });
      await expect(row).toContainText('已归档');
      await expect(row.getByRole('button', { name: '运行', exact: true })).toHaveCount(0);
    }
  }
  await expect(row).toContainText('已启用');
  await row.getByRole('button', { name: '运行', exact: true }).click();
  await btn('运行报表').click();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('875');
});

test('数据集编辑、删除和定位引用，解除单元格与结果槽位引用后才可确认删除', async ({ consolePage: page }) => {
  const { btn, go, address, formula } = await startReport(page, false);
  await saveDailyBinding(page, await beginBinding(page, 'SALES_DAILY'));
  await btn('编辑数据集 orders').click();
  const edit = page.getByRole('dialog', { name: '编辑数据集' });
  await expect(edit.getByLabel('唯一字段 quantity')).toBeChecked();
  await edit.getByLabel('最大行数').fill('300');
  await btn('保存数据集').click();
  await expect(edit).toBeHidden();
  await addTableSlot(page);
  await go('C2');
  await formula.fill('SUM(DATASET:orders.quantity)');
  await formula.press('Enter');
  await go('A1');
  await formula.press('Escape');
  const remove = btn('删除数据集 orders');
  await remove.click();
  const blocked = page.getByText('资源仍被引用，无法删除', { exact: true });
  await expect(blocked).toBeVisible();
  const link = page.getByRole('button', { name: /^定位单元格 / });
  await expect(link).toBeVisible();
  await btn('定位结果槽位 lines').click();
  const slot = page.getByRole('dialog', { name: '编辑结果槽位' });
  await expect(slot.getByLabel('槽位键')).toHaveValue('lines');
  await slot.getByLabel('槽位键').fill('rows');
  await btn('保存结果槽位').click();
  await expect(slot).toBeHidden();
  await expect(btn('编辑结果槽位 lines')).toHaveCount(0);
  await remove.click();
  await expect(btn('定位结果槽位 rows')).toBeVisible();
  await link.click();
  await expect(address).toHaveValue('C2');
  await expect(formula).toHaveValue(/orders.quantity/);
  await formula.fill('=1');
  await formula.press('Enter');
  const removeSlot = btn('删除结果槽位 rows');
  await removeSlot.click();
  const confirm = page.getByRole('dialog').filter({ hasText: '删除只影响当前草稿' });
  await expect(confirm).toContainText('rows');
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(confirm).toBeHidden();
  await expect(removeSlot).toBeFocused();
  await removeSlot.click();
  await btn('确认删除').click();
  await expect(removeSlot).toHaveCount(0);
  const save = btn('保存草稿');
  await save.click();
  await expect(save).toBeDisabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await expect(removeSlot).toHaveCount(0);
  await btn('编辑数据集 orders').click();
  await expect(edit.getByLabel('最大行数')).toHaveValue('300');
  await edit.getByRole('button', { name: '取消' }).click();
  await expect(edit).toBeHidden();
  await remove.click();
  await expect(confirm).toContainText('orders');
  await btn('确认删除').click();
  await expect(remove).toHaveCount(0);
  await expect(blocked).toBeHidden();
  await save.click();
  await expect(save).toBeDisabled();
  await go('C2');
  await expect(formula).toHaveValue(/1/);
});

test('检查发布条件可从工作表清单返回指定表，预览切回设计后编辑会清空旧结果', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const first = await page.getByRole('button', { name: /^工作表操作 / }).getAttribute('aria-label');
  await go('A1');
  await formula.fill('=700+8');
  await formula.press('Enter');
  await btn('新增工作表').click();
  await go('A1');
  await formula.fill('=300+7');
  await formula.press('Enter');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('检查发布条件').click();
  await btn('查看工作表 ' + first!.slice('工作表操作 '.length)).click();
  await go('A1');
  await expect(formula).toHaveValue(/700.*8/);
  await expect(btn('预览结果')).toBeDisabled();
  await btn('预览').click();
  const preview = page.getByRole('region', { name: '用户呈现预览' });
  await expect(preview).toContainText('708');
  await btn('设计画布').click();
  await expect(preview).toBeHidden();
  await btn('预览结果').click();
  await expect(preview).toContainText('708');
  await btn('设计画布').click();
  await go('A1');
  await formula.fill('=400+9');
  await formula.press('Enter');
  await expect(btn('预览结果')).toBeDisabled();
  await btn('预览').click();
  await expect(preview).toContainText('409');
  await expect(preview).not.toContainText('708');
});

test('窄屏按顺序首次打开参数、数据集、结果槽位，保存、取消、重命名和删除后可在原资源位置继续', async ({
  consolePage: page
}) => {
  const { btn } = await startReport(page, false);
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('radiogroup', { name: '报表工作区' }).getByText('资源').click();
  const focusAfterClose = async (name: string) => {
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect(btn(name)).toBeFocused({ timeout: 3000 });
  };
  await btn('新增参数').press('Enter');
  const param = page.getByRole('dialog', { name: '新增参数' });
  await param.getByLabel('参数键').fill('area');
  await param.getByLabel('参数默认值').fill('华东');
  await btn('保存参数').click();
  await focusAfterClose('新增参数');
  await btn('编辑参数 area').click();
  await page.getByRole('dialog').getByLabel('参数键').fill('region');
  await btn('保存参数').click();
  await focusAfterClose('编辑参数 region');
  await btn('编辑参数 region').press('Enter');
  await page.getByRole('dialog').getByLabel('参数键').press('Escape');
  await focusAfterClose('编辑参数 region');
  const drawer = await beginBinding(page, 'ORDER_SUMMARY');
  await drawer.getByLabel('参数 region').fill('PARAM(region)');
  await btn('保存数据集').click();
  await focusAfterClose('新增数据集');
  await btn('编辑数据集 orders').press('Enter');
  await page.getByRole('dialog').getByLabel('最大行数').fill('8');
  await btn('取消').click();
  await btn('放弃修改').click();
  await focusAfterClose('编辑数据集 orders');
  await addTableSlot(page);
  await focusAfterClose('新增结果槽位');
  await btn('编辑结果槽位 lines').click();
  await page.getByRole('dialog').getByLabel('槽位键').fill('records');
  await btn('保存结果槽位').click();
  await focusAfterClose('编辑结果槽位 records');
  await btn('删除结果槽位 records').click();
  await btn('取消').click();
  await focusAfterClose('删除结果槽位 records');
  await btn('删除结果槽位 records').press('Enter');
  await btn('确认删除').click();
  await expect(btn('编辑结果槽位 records')).toHaveCount(0);
  await focusAfterClose('新增结果槽位');
});

test('数据集保存定位缺失映射和无效字段，修正后只显示当前诊断，删除重复排序后可直接保存', async ({
  consolePage: page
}) => {
  const { btn } = await startReport(page, false);
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('radiogroup', { name: '报表工作区' }).getByText('资源').click();
  const form = await beginBinding(page, 'ORDER_SUMMARY');
  const key = form.getByLabel('数据集键');
  const region = form.getByRole('textbox', { name: '参数 region', exact: true });
  const submit = btn('保存数据集');
  await key.fill('Orders');
  await submit.press('Enter');
  await expect(key).toBeFocused({ timeout: 3500 });
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await key.fill('orders');
  await expect(form).not.toContainText('资源键必须匹配');
  await submit.click();
  await expect(region).toBeFocused();
  await expect(region).toHaveAccessibleDescription(/必填参数 region 尚未映射/);
  await expect(form.getByText('必填参数 region 尚未映射', { exact: true })).toHaveCount(1);
  await region.fill('PARAM(unknown)');
  await expect(form).not.toContainText('尚未映射');
  await submit.click();
  await expect(region).toBeFocused();
  await expect(region).toHaveAccessibleDescription(/参数引用 unknown 不存在/);
  await region.fill('PARAM(');
  await submit.click();
  await expect(region).toBeFocused();
  await expect(region).toHaveAttribute('aria-invalid', 'true');
  await region.fill('"华东"');
  await expect(form.getByText('region', { exact: true }).first()).toBeVisible();
  await expect(form).not.toContainText('参数引用 unknown 不存在');
  const rows = form.getByLabel('最大行数');
  await rows.fill('501');
  await submit.click();
  await expect(rows).toBeFocused();
  await expect(rows).toHaveAccessibleDescription(/最大行数不能超过目录上限 500/);
  await rows.fill('500');
  await expect(form).not.toContainText('不能超过');
  await choose(page, form.getByRole('combobox', { name: '排序字段' }), 'quantity');
  await btn('添加排序').click();
  await choose(page, form.getByRole('combobox', { name: '排序方向' }), '降序');
  await btn('添加排序').click();
  await submit.click();
  await expect(form.getByRole('button', { name: '移除排序' }).last()).toBeFocused();
  await expect(form).toContainText('排序字段 quantity 重复');
  await page.keyboard.press('Enter');
  await expect(form).not.toContainText('排序字段 quantity 重复');
  await expect(form).toContainText('quantity · ASC');
  await expect(form).not.toContainText('quantity · DESC');
  await submit.click();
  await expect(form).toBeHidden();
  await expect(btn('新增数据集')).toBeFocused();
});

test('新建绑定切换数据集后保留待处理的旧参数，可修正或明确移除，最大行数须是正整数', async ({ consolePage: page }) => {
  const { btn } = await startReport(page, false);
  const drawer = await beginBinding(page, 'ORDER_SUMMARY');
  const catalog = drawer.getByRole('combobox', { name: '已发布数据集' });
  const param = drawer.getByLabel('参数 region', { exact: true });
  const rows = drawer.getByLabel('最大行数');
  const save = btn('保存数据集');
  await param.fill('"华南"');
  await choose(page, catalog, 'SALES_DAILY · v2', 'SALES_DAILY');
  await expect(param).toHaveValue('"华南"');
  await save.click();
  await expect(param).toBeFocused();
  await expect(param).toHaveAccessibleDescription(/参数 region 不在当前 Dataset 目录中/);
  await choose(page, catalog, 'ORDER_SUMMARY · v1', 'ORDER_SUMMARY');
  await expect(param).toHaveValue('"华南"');
  await expect(drawer).not.toContainText('不在当前');
  await choose(page, catalog, 'SALES_DAILY · v2', 'SALES_DAILY');
  await btn('移除旧参数 region').click();
  await expect(catalog).toBeFocused();
  await expect(param).toBeHidden();
  await rows.fill('2.5');
  await save.click();
  await expect(rows).toBeFocused();
  await expect(rows).toHaveAccessibleDescription('最大行数必须是正整数');
  await rows.fill('25');
  await save.click();
  await expect(drawer).toBeHidden();
  await btn('编辑数据集 orders').click();
  const edit = page.getByRole('dialog', { name: '编辑数据集' });
  await expect(edit.getByLabel('最大行数')).toHaveValue('25');
  await expect(edit.getByLabel('参数 region')).toHaveCount(0);
  await expect(edit).toContainText('SALES_DAILY');
  await btn('取消').click();
  await expect(btn('编辑数据集 orders')).toBeFocused();
});

test('参数默认值拒绝不存在的日期并可原地修正，日期时间和高精度数字跨保存、重开与运行不变', async ({
  consolePage: page
}) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const form = page.getByRole('dialog', { name: '新增参数' });
  const key = form.getByLabel('参数键');
  const field = form.getByLabel('参数默认值');
  const save = btn('保存参数');
  const create = async (name: string, type: string) => {
    await btn('新增参数').click();
    await key.fill(name);
    await choose(page, form.getByRole('combobox', { name: '参数类型' }), type);
  };
  const verify = async (name: string, expected: string) => {
    await btn('编辑参数 ' + name).click();
    const edit = page.getByRole('dialog', { name: '编辑参数' });
    await expect(edit.getByLabel('参数默认值')).toHaveValue(expected);
    await edit.getByRole('button', { name: '取消' }).click();
    await expect(edit).toBeHidden();
  };
  await create('report_day', '日期');
  await field.fill('2027-02-29');
  await field.press('Tab');
  await save.click();
  await expect(field).toBeFocused({ timeout: 3000 });
  await expect(field).toHaveAccessibleDescription('参数默认值必须是有效日期');
  await expect(field).toHaveValue('2027-02-29');
  await field.fill('2028-02-29');
  await field.press('Enter');
  await save.click();
  await expect(form).toBeHidden();
  await create('report_time', '日期时间');
  const when = '2028-02-29T17:28:51.456';
  await page.mouse.move(10, 10);
  const impossible = '2027-02-29T17:28:51.456';
  await field.fill(impossible);
  await field.press('Tab');
  await save.click();
  await expect(field).toBeFocused();
  await expect(field).toHaveAccessibleDescription('参数默认值必须是有效日期时间');
  await expect(field).toHaveValue(impossible);
  await field.fill(when);
  await expect(field).toHaveValue(when);
  const hoverHour = async () =>
    page
      .locator('.ant-picker-dropdown:visible .ant-picker-time-panel-column')
      .first()
      .getByText('07', { exact: true })
      .hover();
  await hoverHour();
  await field.press('Tab');
  await save.click();
  await expect(form).toBeHidden();
  await create('factor', '数字');
  const precise = '9007199254740993.123456';
  await field.fill(precise);
  await save.click();
  await expect(form).toBeHidden();
  await go('A1');
  await formula.fill('PARAM(report_day)');
  await formula.press('Enter');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await verify('report_day', '2028-02-29');
  await verify('report_time', when);
  await verify('factor', precise);
  await btn('校验').click();
  await publishAndRun(page);
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
  const parameters = page.getByRole('region', { name: '运行报表参数' });
  await expect(parameters.getByLabel('report_day', { exact: true })).toHaveValue('2028-02-29');
  await expect(parameters.getByLabel('report_time', { exact: true })).toHaveValue(when.replace('T', ' '));
  await expect(parameters.getByLabel('factor', { exact: true })).toHaveValue(precise);
  const time = parameters.getByLabel('report_time', { exact: true });
  await time.click();
  await hoverHour();
  await time.press('Tab');
  await expect(time).toHaveValue(when.replace('T', ' '));
  await expect(btn('恢复提交参数')).toBeHidden();
  await time.click();
  const popup = page.locator('.ant-picker-dropdown:visible');
  await popup.locator('.ant-picker-time-panel-column').first().getByText('07', { exact: true }).click();
  await popup.getByRole('button', { name: /确\s*定|OK/ }).click();
  await expect(time).toHaveValue('2028-02-29 07:28:51.456');
  await btn('恢复提交参数').click();
  await expect(time).toHaveValue(when.replace('T', ' '));
});

test('连续用键盘重开参数、数据集和槽位，首笔输入不会被上一次的关闭动画清空', async ({ consolePage: page }) => {
  const { btn } = await startReport(page, false);
  for (const [open, name] of [
    ['新增参数', '参数键'],
    ['新增数据集', '数据集键'],
    ['新增结果槽位', '槽位键']
  ]) {
    const trigger = btn(open);
    const input = page.getByRole('dialog', { name: open }).getByLabel(name, { exact: true });
    await trigger.press('Enter');
    await input.fill('first');
    await input.press('Escape');
    await btn('放弃修改').click();
    await expect(trigger).toBeFocused();
    await trigger.press('Enter');
    await input.fill('second');
    await input.press('Escape');
    await btn('继续编辑').click();
    await expect(input).toHaveValue('second');
    await input.press('Escape');
    await btn('放弃修改').click();
    await expect(trigger).toBeFocused();
    await trigger.press('Enter');
    await expect(input).toHaveValue('');
    await input.press('Escape');
    await expect(trigger).toBeFocused();
  }
});

test('标量与单元格范围缺项回到对应字段，键冲突和切换类型不遗留错误', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  for (const [pos, value] of [
    ['A1', '101'],
    ['B2', '202']
  ]) {
    await go(pos);
    await formula.fill(value);
    await formula.press('Enter');
  }
  const add = btn('新增结果槽位');
  const slot = page.getByRole('dialog', { name: '新增结果槽位' });
  const key = slot.getByLabel('槽位键');
  const select = (name: string) => slot.getByRole('combobox', { name, exact: true });
  const save = btn('保存结果槽位');
  await add.click();
  await save.click();
  await expect(key).toBeFocused();
  await key.fill('total');
  await save.click();
  await expect(select('单元格')).toBeFocused();
  await expect(select('单元格')).toHaveAccessibleDescription('请选择单元格');
  await choose(page, select('单元格'), 'cell_r1_c1');
  await expect(slot.getByRole('alert')).toHaveCount(0);
  await save.click();
  await expect(add).toBeFocused();
  await add.press('Enter');
  await key.fill('total');
  await save.click();
  await expect(key).toHaveAccessibleDescription('资源键 total 已存在');
  await key.fill('rect');
  await save.click();
  await choose(page, select('Slot 类型'), '单元格范围');
  await expect(slot.getByRole('alert')).toHaveCount(0);
  await expect(select('结束单元格')).toBeDisabled();
  await save.click();
  await expect(select('起始单元格')).toBeFocused();
  await choose(page, select('起始单元格'), 'cell_r1_c1');
  await save.click();
  await expect(select('结束单元格')).toBeFocused();
  await choose(page, select('结束单元格'), 'cell_r2_c2');
  await save.click();
  await expect(add).toBeFocused();
  await saveAndCheck();
  await btn('编辑结果槽位 rect').click();
  const edit = page.getByRole('dialog', { name: '编辑结果槽位' });
  await expect(edit.getByText('cell_r1_c1', { exact: true })).toBeVisible();
  await expect(edit.getByText('cell_r2_c2', { exact: true })).toBeVisible();
  await edit.getByLabel('槽位键').press('Escape');
  await expect(btn('编辑结果槽位 rect')).toBeFocused();
});

test('图表追随表格来源，维度和度量缺项可以逐一修正，移除失效度量后保存重开', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const dataset = await beginBinding(page, 'ORDER_SUMMARY');
  await dataset.getByLabel('参数 region').fill('"华东"');
  await choose(page, dataset.getByRole('combobox', { name: '排序字段' }), 'region');
  await btn('添加排序').click();
  await dataset.getByLabel('唯一字段 region').check();
  await btn('保存数据集').click();
  await expect(dataset).toBeHidden();
  await addTableSlot(page);
  await btn('新增结果槽位').click();
  const slot = page.getByRole('dialog', { name: '新增结果槽位' });
  const select = (name: string) => slot.getByRole('combobox', { name, exact: true });
  const save = btn('保存结果槽位');
  await slot.getByLabel('槽位键').fill('series');
  await choose(page, select('Slot 类型'), '图表');
  await expect(select('图表维度列')).toBeDisabled();
  await save.click();
  await expect(select('图表表格来源')).toBeFocused();
  await choose(page, select('图表表格来源'), 'lines');
  await save.click();
  await expect(select('图表维度列')).toBeFocused();
  await choose(page, select('图表维度列'), 'region');
  await save.click();
  await expect(slot.getByLabel('图表度量列 region')).toBeFocused();
  await slot.getByLabel('图表度量列 quantity').check();
  await expect(slot.getByRole('alert')).toHaveCount(0);
  await save.click();
  await expect(slot).toBeHidden();
  await btn('编辑数据集 orders').click();
  const editData = page.getByRole('dialog', { name: '编辑数据集' });
  await editData.getByLabel('字段 quantity', { exact: true }).uncheck();
  await btn('保存数据集').click();
  await expect(editData).toBeHidden();
  const open = btn('编辑结果槽位 series');
  await open.click();
  const edit = page.getByRole('dialog', { name: '编辑结果槽位' });
  const stale = edit.getByLabel('图表度量列 quantity');
  const message = '图表度量列 quantity 不在表格 Slot lines 中';
  await expect(edit.getByText(message, { exact: true })).toHaveCount(1);
  await save.click();
  await expect(stale).toBeFocused();
  await expect(stale).toHaveAccessibleDescription(message);
  await stale.press('Space');
  await expect(stale).toHaveCount(0);
  await expect(edit.getByText(message, { exact: true })).toHaveCount(0);
  const current = edit.getByLabel('图表度量列 region');
  await expect(current).toBeFocused();
  await current.press('Space');
  await save.click();
  await expect(open).toBeFocused();
  await go('A1');
  await formula.fill('101');
  await formula.press('Enter');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await open.click();
  await expect(current).toBeChecked();
  await expect(stale).toHaveCount(0);
  await edit.getByRole('button', { name: '取消' }).click();
  await expect(open).toBeFocused();
});

test('重复区域修改别名与分组保留多级排序，切换数据集读取各自的排序与行键选项', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const first = await beginBinding(page, 'SALES_DAILY');
  const regionSelect = (name: string) => page.getByRole('combobox', { name, exact: true });
  const sort = async (key: string) => {
    await choose(page, page.getByRole('dialog').getByRole('combobox', { name: '排序字段' }), key);
    await btn('添加排序').click();
  };
  const verify = async (name: string, order: string[]) => {
    await btn('编辑数据集 ' + name).click();
    const edit = page.getByRole('dialog', { name: '编辑数据集' });
    await expect(edit.getByRole('button', { name: /移除排序/ })).toHaveCount(order.length);
    for (const item of order) await expect(edit.getByText(item, { exact: true })).toBeVisible();
    await edit.getByRole('button', { name: '取消' }).click();
    await expect(edit).toBeHidden();
  };
  await sort('region');
  await sort('quantity');
  await first.getByLabel('唯一字段 quantity').check();
  await btn('保存数据集').click();
  await expect(first).toBeHidden();
  const second = await beginBinding(page, 'ORDER_SUMMARY', 'lookup');
  await second.getByLabel('参数 region').fill('"华东"');
  await sort('region');
  await second.getByLabel('唯一字段 region').check();
  await btn('保存数据集').click();
  await expect(second).toBeHidden();
  await go('B3');
  await formula.press('Escape');
  await btn('添加区域').click();
  const alias = page.getByLabel('行别名');
  await alias.fill('detail_row');
  await choose(page, regionSelect('分组字段'), 'region');
  await verify('orders', ['region · ASC', 'quantity · ASC']);
  await choose(page, regionSelect('排序方向'), '降序');
  await verify('orders', ['region · DESC', 'quantity · ASC']);
  const data = regionSelect('数据集');
  const chooseSource = async (name: string) => {
    await data.press('ArrowDown');
    await (await selectMenu(page, data)).getByTitle(new RegExp('^' + name + ' - ')).click();
    await expect(data).toHaveAttribute('aria-expanded', 'false');
  };
  await chooseSource('lookup');
  const rowKey = regionSelect('行键字段');
  await rowKey.press('ArrowDown');
  const menu = await selectMenu(page, rowKey);
  await expect(menu.getByTitle('region', { exact: true })).toBeVisible();
  await expect(menu.getByTitle('quantity', { exact: true })).toHaveCount(0);
  await rowKey.press('Escape');
  await choose(page, rowKey, 'region');
  await verify('lookup', ['region · ASC']);
  await chooseSource('orders');
  await expect(alias).toHaveValue('detail_row');
  await choose(page, rowKey, 'quantity');
  await choose(page, regionSelect('分组字段'), 'region');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await verify('orders', ['region · DESC', 'quantity · ASC']);
  await verify('lookup', ['region · ASC']);
});

test('重复区域行数越界或相互覆盖时保留草稿，修正分带后保存再打开', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  await saveDailyBinding(page, await beginBinding(page, 'SALES_DAILY'));
  const selectRegion = (id: number) =>
    choose(page, page.getByRole('combobox', { name: '重复区域' }), 'repeat_region_' + id);
  for (const cell of ['A3', 'B8']) {
    await go(cell);
    await formula.press('Escape');
    await btn('添加区域').click();
    await choose(page, page.getByRole('combobox', { name: '行键字段' }), 'quantity');
  }
  await selectRegion(1);
  const field = (name: string) => page.getByLabel(name, { exact: true });
  const header = field('表头行数');
  const item = field('明细行数');
  const footer = field('表尾行数');
  const limit = field('最大行数');
  await header.fill('3');
  await expect(header).toHaveAccessibleDescription(/表头最多可填 2 行/);
  await expect(btn('保存草稿')).toBeDisabled();
  await header.fill('1');
  await item.fill('0');
  await expect(item).toHaveAccessibleDescription(/正整数/);
  await item.fill('1.5');
  await expect(item).toHaveAccessibleDescription(/正整数/);
  await item.fill('99');
  await expect(item).toHaveAccessibleDescription(/第 100 行/);
  await item.fill('2');
  await footer.fill('4');
  await expect(footer).toHaveAccessibleDescription(/不能与已有重复区域/);
  await expect(btn('校验')).toBeDisabled();
  await footer.press('Escape');
  await expect(footer).toHaveValue('0');
  await footer.fill('1');
  await limit.fill('501');
  await expect(limit).toHaveAccessibleDescription(/不能超过.*500/);
  await field('行别名').fill('New!');
  await expect(field('行别名')).toHaveAccessibleDescription(/行别名必须匹配/);
  await limit.fill('12');
  await expect(btn('保存草稿')).toBeDisabled();
  await btn('撤销无效输入').click();
  await expect(field('行别名')).toHaveValue('row');
  await field('行别名').fill('detail');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await expect(field('行别名')).toHaveValue('detail');
  await expect(header).toHaveValue('1');
  await expect(item).toHaveValue('2');
  await expect(footer).toHaveValue('1');
  await expect(limit).toHaveValue('12');
  await selectRegion(2);
  await expect(field('行别名')).toHaveValue('row');
  await expect(header).toHaveValue('0');
  await expect(item).toHaveValue('1');
  await expect(footer).toHaveValue('0');
});

test('无绑定时添加区域先开数据集抽屉，取消回原位，跨工作表新增使用独立区域键', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const add = btn('添加区域');
  const drawer = page.getByRole('dialog', { name: '新增数据集' });
  await go('A3');
  await formula.press('Escape');
  await add.click();
  await expect(drawer).toBeVisible();
  await drawer.getByRole('button', { name: '取消' }).click();
  await expect(add).toBeFocused();
  await expect(page.getByLabel('行别名')).toHaveCount(0);
  await add.press('Enter');
  await saveDailyBinding(page, await fillBinding(page, 'SALES_DAILY', 'orders'));
  await expect(add).toBeFocused();
  await add.press('Enter');
  const selectKey = () => choose(page, page.getByRole('combobox', { name: '行键字段' }), 'quantity');
  await selectKey();
  await expect(page.getByTitle('repeat_region_1', { exact: true })).toBeVisible();
  await page.getByLabel('行别名').fill('daily');
  const sheets = page.getByRole('button', { name: /^工作表操作 / });
  const sheetName = async (index: number) =>
    (await sheets.nth(index).getAttribute('aria-label'))!.slice('工作表操作 '.length);
  const first = await sheetName(0);
  await btn('新增工作表').click();
  await expect(sheets).toHaveCount(2);
  const second = await sheetName(1);
  await go('A3');
  await formula.press('Escape');
  await add.click();
  await selectKey();
  await expect(page.getByTitle('repeat_region_2', { exact: true })).toBeVisible();
  await page.getByLabel('行别名').fill('detail');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await btn(first).click();
  await expect(page.getByLabel('行别名')).toHaveValue('daily');
  await btn(second).click();
  await expect(page.getByLabel('行别名')).toHaveValue('detail');
});

test('分组字段随绑定缩减失效，校验后能回到区域换列并重新发布', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  const drawer = await beginBinding(page, 'SALES_DAILY');
  await choose(page, drawer.getByRole('combobox', { name: '排序字段' }), 'quantity');
  await btn('添加排序').click();
  await drawer.getByLabel('唯一字段 quantity').check();
  await btn('保存数据集').click();
  await expect(drawer).toBeHidden();
  await go('A3');
  await formula.press('Escape');
  await btn('添加区域').click();
  await choose(page, page.getByRole('combobox', { name: '行键字段' }), 'quantity');
  const group = page.getByRole('combobox', { name: '分组字段' });
  await choose(page, group, 'region');
  await btn('编辑数据集 orders').click();
  const edit = page.getByRole('dialog', { name: '编辑数据集' });
  await edit.getByLabel('字段 region', { exact: true }).uncheck();
  await btn('保存数据集').click();
  await expect(edit).toBeHidden();
  await saveAndCheck();
  await expect(page.getByRole('region', { name: '发布条件检查' })).toContainText('分组字段 region');
  await expect(btn('发布')).toBeDisabled();
  await btn('返回画布处理').click();
  await choose(page, group, 'quantity');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('发布').click();
  await btn('确认发布').click();
  await expect(btn('前往运行')).toBeVisible();
});

test('经营汇总行数保留无效输入、阻止保存并定位字段，超出展示范围提示实际每页行数', async ({ consolePage: page }) => {
  const { btn } = await startReport(page, false);
  await page.getByText('自定义页面', { exact: true }).click();
  const renderer = page.getByRole('combobox', { name: 'Renderer', exact: true });
  await choose(page, renderer, 'Operation summary v2');
  const field = page.getByRole('spinbutton', { name: 'Renderer 配置 tablePageSize' });
  const apply = btn('应用 Renderer 配置');
  await expect(field).toHaveValue('20');
  const title = page.getByRole('textbox', { name: 'Renderer 配置 title' });
  await title.fill('清除标题');
  await btn('清除 Renderer 配置 title').press('Enter');
  await expect(title).toHaveValue('');
  await expect(title).toBeFocused();
  await title.fill('经营汇总');
  for (const value of ['2.7', '', '2.000000000000000001', '3abc']) {
    await field.fill(value);
    await field.press('Tab');
    await expect(field).toHaveValue(value);
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    for (const action of ['保存草稿', '预览', '校验', '发布']) await expect(btn(action)).toBeDisabled();
    await apply.click();
    await expect(field).toBeFocused();
    await expect(field).toBeInViewport();
    await expect(field).toHaveValue(value);
  }
  for (const [value, actual] of [
    ['101', '100'],
    ['0', '1']
  ]) {
    await field.fill(value);
    await apply.click();
    await expect(field).toHaveValue(value);
    await expect(page.getByText('每页实际显示 ' + actual + ' 行', { exact: false })).toBeVisible();
  }
  await field.fill('1');
  await field.press('ArrowUp');
  await expect(field).toHaveValue('2');
  await expect(page.getByText(/每页实际显示/)).toHaveCount(0);
  await expect(field).not.toHaveAttribute('aria-invalid', 'true');
  await apply.click();
  await choose(page, renderer, 'Operation summary v1');
  await choose(page, renderer, 'Operation summary v2');
  await expect(title).toHaveValue('经营汇总');
  await expect(field).toHaveValue('2');
  await btn('保存草稿').click();
  await expect(btn('保存草稿')).toBeDisabled();
  await btn('校验').click();
  await expect(btn('发布')).toBeEnabled();
});
