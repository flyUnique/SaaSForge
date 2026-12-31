import { expect } from '@playwright/test';
import { choose, expectReadyButton, mockClipboard, test } from './console';
import { holdRequest, interrupt } from './mockTransport';
import { strFromU8 } from 'fflate';
import { startReport, publishAndRun, firstSheetXml, exportWorkbook } from './reportDesigner';

test('使用单元格引用和舍入函数，预览、运行、导出 Excel 都显示计算后的值', async ({ consolePage: page }) => {
  const { go, formula, btn, saveAndCheck, address } = await startReport(page);
  await go('E4');
  await expect(page.getByRole('complementary', { name: '属性' })).toContainText('profit_rate');
  await formula.fill('=ROUND(ABS(D4-B4)/B4,2)');
  await page.getByLabel('应用公式').click();
  await page.getByRole('button', { name: /定位依赖 .* B4$/ }).click();
  await expect(address).toHaveValue('B4');
  await go('E4');
  await page.getByRole('button', { name: /定位依赖 .* D4$/ }).click();
  await expect(address).toHaveValue('D4');
  await saveAndCheck();
  await btn('预览').click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('0.75');
  await btn('返回设计').click();
  await publishAndRun(page);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('0.75');
  expect(await firstSheetXml(page)).toContain('0.75');
});

test('键盘定位错误纠正后进入专注模式，取消错误公式、保存并预览正确值', async ({ consolePage: page }) => {
  const { canvas, address, formula, go, btn } = await startReport(page, false);
  await canvas.click({ position: { x: 140, y: 86 } });
  await page.keyboard.press('Control+g');
  await expect(address).toBeFocused();
  await address.fill('Z999');
  await address.press('Enter');
  await expect(page.getByText(/请输入 A1 到 Z100/)).toBeVisible();
  await go('c5');
  await expect(address).toHaveValue('C5');
  await btn('专注模式').click();
  await expect(page.getByRole('complementary', { name: '属性' })).toBeHidden();
  await formula.fill('=1+');
  await formula.press('Enter');
  await expect(page.getByLabel('取消公式编辑')).toBeVisible();
  await formula.press('Escape');
  await expect(formula).toHaveValue('');
  await expect(page.getByLabel('保存草稿')).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('complementary', { name: '属性' })).toBeVisible();
  await btn('专注模式').click();
  await btn('退出专注模式').click();
  await expect(page.getByRole('complementary', { name: '属性' })).toBeVisible();
  await formula.fill('=4*8+7');
  await formula.press('Enter');
  await expect(page.getByLabel('保存草稿')).toBeEnabled();
  await page.keyboard.press('Control+s');
  await expect(page.getByLabel('保存草稿')).toBeDisabled();
  await page.getByLabel('校验', { exact: true }).click();
  await btn('预览').click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('39');
});

test('循环引用和参数数量错误时阻止发布，修正后重新校验并按十进制舍入', async ({ consolePage: page }) => {
  const { go, formula, btn, saveAndCheck } = await startReport(page);
  for (const value of ['=E4+1', '=ROUND(1,2,3)']) {
    await go('E4');
    await formula.fill(value);
    await formula.press('Enter');
    await saveAndCheck();
    await expect(page.getByText('校验未通过，请处理下方问题')).toBeVisible({ timeout: 3200 });
    await expect(page.getByRole('heading', { name: '发布条件检查' })).toBeFocused();
    await expect(btn('发布')).toBeDisabled();
    await btn('设计画布').click();
  }
  await go('E4');
  await formula.fill('=ROUND(1.005,2)+ROUND_EVEN(2.5)');
  await formula.press('Enter');
  await saveAndCheck();
  await btn('检查发布条件').click();
  await expect(page.getByText('当前草稿校验通过')).toBeVisible();
  await expect(btn('发布')).toBeEnabled();
  await btn('预览').click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('3.01');
});

test('窄屏工作区收起格式菜单后可切换画布与属性，复制格式、清除后重新粘贴并保存', async ({ consolePage: page }) => {
  const { canvas, btn } = await startReport(page, false);
  await page.setViewportSize({ width: 320, height: 760 });
  const more = btn('更多格式');
  const right = page.getByRole('menuitem', { name: '右对齐' });
  await more.focus();
  await page.keyboard.press('Enter');
  await expect(right).toBeVisible();
  const menu = page.getByRole('menu').filter({ has: right });
  await expect.poll(() => menu.evaluate((node) => node.contains(document.activeElement))).toBe(true);
  await page.keyboard.press('Escape');
  await expect(right).toBeHidden();
  await expect(more).toBeFocused();
  await more.click();
  await right.click();
  const save = page.getByLabel('保存草稿');
  await expect(save).toBeEnabled();
  await page.setViewportSize({ width: 1024, height: 760 });
  const workspace = page.getByRole('radiogroup', { name: '报表工作区' });
  for (const panel of ['资源', '属性']) {
    await workspace.getByText(panel).click();
    await expect(page.getByRole('complementary', { name: panel })).toBeVisible();
  }
  await workspace.getByText('画布').click();
  await expect(canvas).toBeVisible();
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(btn('右对齐')).toHaveClass(/ant-btn-primary/);
  await btn('斜体').click();
  await btn('垂直居中').click();
  await btn('复制格式').click();
  await btn('清除格式').click();
  await expect(btn('右对齐')).not.toHaveClass(/ant-btn-primary/);
  await expect(btn('斜体')).not.toHaveClass(/ant-btn-primary/);
  await btn('粘贴格式').click();
  for (const name of ['右对齐', '垂直居中', '斜体']) await expect(btn(name)).toHaveClass(/ant-btn-primary/);
  await save.click();
  await expect(save).toBeDisabled();
  await btn('返回').click();
  const row = page.getByRole('row').filter({ hasText: '月度收益' });
  await row.getByRole('button', { name: '设计' }).click();
  await expect(canvas).toBeVisible();
  for (const name of ['右对齐', '垂直居中', '斜体']) await expect(btn(name)).toHaveClass(/ant-btn-primary/);
});

test('编辑参数和数据集时取消支持继续编辑或放弃，引用中的参数不能删除', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  await btn('新增参数').click();
  const drawer = page.getByRole('dialog', { name: '新增参数' });
  await drawer.getByLabel('参数键').fill('nickname');
  await drawer.getByLabel('参数默认值').fill('南方销售部');
  await drawer.getByRole('button', { name: '取消' }).click();
  await btn('继续编辑').click();
  await expect(drawer.getByLabel('参数键')).toHaveValue('nickname');
  await btn('保存参数').click();
  await expect(drawer).toBeHidden();
  await btn('新增数据集').click();
  const dataset = page.getByRole('dialog', { name: '新增数据集' });
  await dataset.getByLabel('数据集键').fill('discarded');
  await dataset.getByRole('button', { name: '取消' }).click();
  await btn('放弃修改').click();
  await expect(dataset).toBeHidden();
  await expect(page.getByRole('button', { name: '编辑数据集 discarded' })).toHaveCount(0);
  await go('A1');
  await formula.fill('PARAM(nickname)');
  await formula.press('Enter');
  await btn('删除参数 nickname').click();
  await expect(page.getByText('资源仍被引用，无法删除')).toBeVisible();
  await btn('编辑参数 nickname').click();
  const editor = page.getByRole('dialog', { name: '编辑参数' });
  await editor.getByLabel('参数键').fill('department');
  await btn('保存参数').click();
  await expect(editor).toContainText('A1 引用了参数 nickname');
  await editor.getByLabel('参数键').fill('nickname');
  await editor.getByLabel('参数默认值').fill('北方销售部');
  await btn('保存参数').click();
  await expect(editor).toBeHidden();
  await expect(btn('删除参数 nickname')).toBeVisible();
  await expect(formula).toHaveValue(/PARAM\(nickname\)/);
  await page.getByRole('region', { name: '预览参数' }).getByLabel('nickname', { exact: true }).fill('西部销售部');
  await saveAndCheck();
  await btn('预览').click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('西部销售部');
});

test('工作表新增、重名拦截、重命名放弃、跨表切换和删除。重开后发布运行仍按表保留同地址的值', async ({
  consolePage: page
}) => {
  const { go, formula, btn } = await startReport(page, false);
  const menus = page.getByRole('button', { name: /^工作表操作 / });
  const sheetName = async (index: number) =>
    (await menus.nth(index).getAttribute('aria-label'))!.slice('工作表操作 '.length);
  await expect(menus).toHaveCount(1);
  const first = await sheetName(0);
  const menu = (name: string) => page.getByRole('menuitem', { name });
  await menus.first().click();
  await expect(menu('删除工作表')).toHaveAttribute('aria-disabled', 'true');
  await page.keyboard.press('Escape');
  await go('A1');
  await formula.fill('=42+2');
  await formula.press('Enter');
  await btn('新增工作表').click();
  await expect(menus).toHaveCount(2);
  const next = await sheetName(1);
  await expect(btn(next)).toHaveAttribute('aria-current', 'true');
  await go('A1');
  await expect(formula).toHaveValue('');
  await formula.fill('=55+3');
  await formula.press('Enter');
  const rename = async () => {
    await menus.nth(1).click();
    await menu('重命名工作表').click();
    return page.getByRole('textbox', { name: '工作表名称 ' + next });
  };
  const input = await rename();
  await input.fill(' ');
  await input.press('Enter');
  await expect(page.getByText('工作表名称不能为空。')).toBeVisible();
  await input.fill(first);
  await input.press('Enter');
  await expect(page.getByText('工作表名称不能重复。')).toBeVisible();
  await input.press('Escape');
  await expect(btn(next)).toBeVisible();
  await expect(page.getByText('工作表名称不能重复。')).toBeHidden();
  await rename();
  await input.fill(' 现金流 ');
  await input.press('Enter');
  await expect(btn('现金流')).toBeVisible();
  await btn('新增工作表').click();
  await expect(menus).toHaveCount(3);
  await menus.nth(2).click();
  await expect(menu('删除工作表')).toHaveCount(1);
  await menu('删除工作表').click();
  await expect(menus).toHaveCount(2);
  await expect(btn('现金流')).toHaveAttribute('aria-current', 'true');
  await btn(first).click();
  await go('A1');
  await expect(formula).toHaveValue(/42.*2/);
  await btn('现金流').click();
  await go('A1');
  await expect(formula).toHaveValue(/55.*3/);
  const save = btn('保存草稿');
  await save.click();
  await expect(save).toBeDisabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await expect(btn('现金流')).toBeVisible();
  await expect(menus).toHaveCount(2);
  await btn('现金流').click();
  await go('A1');
  await expect(formula).toHaveValue(/55.*3/);
  await btn('校验').click();
  await expect(btn('发布')).toBeEnabled();
  await publishAndRun(page);
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toContainText('44');
  await page.getByText('现金流', { exact: true }).click();
  await expect(grid).toContainText('58');
  await expect(grid).not.toContainText('44');
});

test('粗体、对齐、填充、四边、日期数字格式和可见性可编辑，属性栏随选择切换，保存后格式仍在', async ({
  consolePage: page
}) => {
  const { go, formula, btn } = await startReport(page, false);
  await page.setViewportSize({ width: 1536, height: 960 });
  await go('C2');
  await formula.fill('=12+34');
  await formula.press('Enter');
  await go('C2');
  const menu = async (name: string, option: string) => {
    await btn(name).click();
    await page.getByRole('menuitem', { name: option, exact: true }).click();
  };
  await btn('粗体').click();
  for (const name of ['左对齐', '居中对齐', '右对齐', '顶端对齐', '垂直居中', '底端对齐']) {
    await btn(name).click();
    await expect(btn(name)).toHaveClass(/ant-btn-primary/);
  }
  await menu('填充色', '蓝色填充');
  await menu('边框', '细边框');
  await menu('边框', '中等边框');
  await menu('日期格式', 'yyyy-MM-dd');
  const panel = page.getByRole('complementary', { name: '属性' });
  await expect(panel.getByRole('textbox', { name: '日期格式' })).toHaveValue('yyyy-MM-dd');
  await menu('数字格式', '#,##0.00');
  const numeric = panel.getByRole('textbox', { name: '数字格式' });
  await expect(numeric).toHaveValue('#,##0.00');
  await numeric.fill('<invalid>');
  await numeric.press('Tab');
  await expect(panel).toContainText('格式不能包含危险标记');
  await numeric.fill('0.00');
  await numeric.press('Tab');
  await expect(panel).not.toContainText('格式不能包含危险标记');
  await panel.getByText('单独设置四边', { exact: true }).click();
  const top = panel.getByRole('combobox', { name: '上边框', exact: true });
  await choose(page, top, '粗边框');
  await choose(page, panel.getByRole('combobox', { name: '下边框', exact: true }), '无边框');
  const visible = panel.getByRole('switch', { name: '显示单元格' });
  await visible.click();
  await expect(visible).not.toBeChecked();
  await visible.click();
  await expect(visible).toBeChecked();
  await btn('字体颜色').click();
  const color = page.locator('.ant-color-picker-hex-input input:visible');
  await expect(color).toBeVisible();
  await color.fill('884411');
  await color.press('Enter');
  await btn('字体颜色').click();
  await expect(color).toBeHidden();
  await panel.getByText('单独设置四边', { exact: true }).click();
  await expect(btn('字体颜色').locator('i')).toHaveCSS('background-color', 'rgb(136, 68, 17)');
  await go('D2');
  await expect(btn('粗体')).not.toHaveClass(/ant-btn-primary/);
  await go('C2');
  await expect(btn('粗体')).toHaveClass(/ant-btn-primary/);
  await btn('保存草稿').click();
  await expect(btn('保存草稿')).toBeDisabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await go('C2');
  for (const name of ['粗体', '右对齐', '底端对齐']) await expect(btn(name)).toHaveClass(/ant-btn-primary/);
  await expect(panel).toContainText('蓝色填充');
  await expect(panel).toContainText('中等边框');
  await expect(numeric).toHaveValue('0.00');
  await expect(btn('字体颜色').locator('i')).toHaveCSS('background-color', 'rgb(136, 68, 17)');
  await panel.getByText('单独设置四边', { exact: true }).click();
  await expect(panel).toContainText('粗边框');
  await expect(panel).toContainText('无边框');
  await btn('校验').click();
  await expect(btn('发布')).toBeEnabled();
  await btn('预览').click();
  const cell = page.getByRole('cell', { name: '46.00', exact: true });
  const verifyStyle = async () => {
    await expect(cell).toBeVisible();
    await expect(cell).toHaveCSS('background-color', 'rgb(237, 244, 255)');
    await expect(cell).toHaveCSS('color', 'rgb(136, 68, 17)');
    await expect(cell).toHaveCSS('text-align', 'right');
    await expect(cell).toHaveCSS('font-weight', '600');
    await expect(cell).toHaveCSS('vertical-align', 'bottom');
    await expect(cell).toHaveCSS('border-top-width', '3px');
    await expect(cell).toHaveCSS('border-left-width', '2px');
    await expect(cell).toHaveCSS('border-right-width', '2px');
    await expect(cell).toHaveCSS('border-bottom-width', '0px');
  };
  await verifyStyle();
  await btn('返回设计').click();
  await publishAndRun(page);
  await verifyStyle();
  const archive = await exportWorkbook(page);
  const xml = (path: string) => strFromU8(archive['xl/' + path + '.xml']);
  expect(archive['xl/styles.xml']).toBeDefined();
  const styles = xml('styles');
  expect(xml('worksheets/sheet1')).toMatch(/<c r="C2" s="[1-9]\d*"><v>46<\/v>/);
  expect(strFromU8(archive['xl/_rels/workbook.xml.rels'])).toContain('Target="styles.xml"');
  expect(styles).toContain('formatCode="0.00"');
  expect(styles).toMatch(/<font><b\/>.*<color rgb="FF884411"\/>/);
  expect(styles).toContain('<fgColor indexed="48"/>');
  expect(styles).toMatch(/<left style="medium"\/><right style="medium"\/><top style="thick"\/><bottom\/>/);
  expect(styles).toContain('horizontal="right" vertical="bottom"');
});

for (const path of ['/platform/reports/1/designer', '/platform/reports/ops-daily/published-designer']) {
  test(`首次打开工作表即可用回车进入，Esc 返回入口 · ${path}`, async ({ consolePage: page }) => {
    await page.evaluate((target) => { location.hash = target; }, path);
    const entry = page.getByRole('button', { name: '进入工作表', exact: true });
    await entry.press('Enter');
    const grid = page.getByTestId('report-spreadsheet-canvas');
    await expect(grid.locator('canvas:focus, [contenteditable="true"]:focus')).toHaveCount(1);
    await page.keyboard.press('Escape');
    await expect(entry).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(page.getByRole('button', { name: '地区汇总', exact: true })).toBeFocused();
  });
}

test('键盘进入与退出工作表，多选区域合并后可取消合并，两次保存均写回当前选区', async ({ consolePage: page }) => {
  const { go, btn, formula } = await startReport(page, false);
  const gridFocus = page
    .getByTestId('report-spreadsheet-canvas')
    .locator('canvas:focus, [contenteditable="true"]:focus');
  await go('B2');
  await formula.fill('=3+5');
  await formula.press('Enter');
  const save = btn('保存草稿');
  await save.click();
  await expect(save).toBeDisabled();
  await go('B2');
  const enter = btn('进入工作表');
  await enter.focus();
  await enter.press('Enter');
  await expect(gridFocus).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(enter).toBeFocused();
  await enter.press('Enter');
  await expect(gridFocus).toHaveCount(1);
  const merge = btn('合并单元格');
  await expect(merge).toBeDisabled();
  await page.keyboard.press('Shift+ArrowRight');
  await expect(merge).toBeEnabled();
  await merge.click();
  await expect(save).toBeEnabled();
  await save.click();
  await expect(save).toBeDisabled();
  await go('B2');
  await expect(formula).toHaveValue(/3.*5/);
  await btn('取消合并').click();
  await expect(save).toBeEnabled();
  await save.click();
  await expect(save).toBeDisabled();
  await go('C2');
  await expect(formula).toHaveValue('');
  await go('B2');
  await expect(formula).toHaveValue(/3.*5/);
});

test('Excel 保留合并范围和布尔类型，隐藏值不写入下载文件', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  for (const [address, text] of [
    ['B2', '=3+5'],
    ['D4', '=IS_NULL(1)'],
    ['C6', '=87654321']
  ]) {
    await go(address);
    await formula.fill(text);
    await formula.press('Enter');
  }
  await go('C6');
  const visible = page.getByRole('switch', { name: '显示单元格' });
  await visible.click();
  await expect(visible).not.toBeChecked();
  await go('B2');
  await btn('进入工作表').focus();
  await btn('进入工作表').press('Enter');
  await page.keyboard.press('Shift+ArrowRight');
  await btn('合并单元格').click();
  await saveAndCheck();
  await publishAndRun(page);
  const sheet = await firstSheetXml(page);
  expect(sheet).not.toContain('87654321');
  expect(sheet).toContain('<mergeCell ref="B2:C2"/>');
  expect(sheet).toMatch(/<c r="B2"[^>]*><v>8<\/v>/);
  expect(sheet).toMatch(/<c r="D4"[^>]* t="b"><v>0<\/v>/);
});

test('公式栏比较运算按优先级求值，错误输入可撤销，修正后保存运行与 Excel 内容一致', async ({ consolePage: page }) => {
  const { btn, go, formula, saveAndCheck } = await startReport(page, false);
  await go('B2');
  await formula.fill('=4>1');
  await btn('应用公式').click();
  await expect(btn('取消公式编辑')).toBeHidden();
  await go('B2');
  await expect(formula).toHaveValue('=4>1');
  await formula.fill('=4>');
  await btn('应用公式').click();
  await expect(formula).toBeFocused();
  await expect(formula).toHaveAccessibleDescription(/缺少.*运算/);
  await expect(btn('保存草稿')).toBeDisabled();
  await btn('取消公式编辑').click();
  await expect(formula).toHaveValue('=4>1');
  await expect(formula).not.toHaveAttribute('aria-invalid', 'true');
  await go('C3');
  await formula.fill('=B2:C3');
  await formula.press('Enter');
  await expect(formula).toHaveAccessibleDescription(/不支持.*区域/);
  await formula.fill('=IF(-2+3*4>=10,278,917)');
  await formula.press('Enter');
  await saveAndCheck();
  await expect(btn('发布')).toBeEnabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await go('C3');
  await expect(formula).toHaveValue('=IF(-2+3*4>=10,278,917)');
  await formula.press('Escape');
  await publishAndRun(page);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('278');
  const sheet = await firstSheetXml(page);
  expect(sheet).toMatch(/<c r="B2"[^>]* t="b"><v>1<\/v>/);
  expect(sheet).toMatch(/<c r="C3"[^>]*><v>278<\/v>/);
});

test('单元格键支持手动和自动复制，字号只接受 8 到 48 的整数，离开属性后与预览保持一致', async ({
  consolePage: page
}) => {
  await page.setViewportSize({ width: 1536, height: 960 });
  const { go, formula, btn } = await startReport(page, false);
  await go('B2');
  await formula.fill('=818+3');
  await formula.press('Enter');
  await go('B2');
  await mockClipboard(page, true);
  const panel = page.getByRole('complementary', { name: '属性' });
  await btn('复制单元格键').click();
  const manual = panel.getByRole('textbox', { name: '单元格键', exact: true });
  await expect(manual).not.toBeEditable();
  const id = await manual.inputValue();
  expect(id).toBeTruthy();
  await btn('复制单元格键').click();
  await expect(manual).toBeHidden();
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(id);
  const size = panel.getByRole('spinbutton', { name: '字号' });
  for (const [value, normalized] of [
    ['60', '48'],
    ['4', '8'],
    ['', ''],
    ['12.7', '13']
  ]) {
    await size.fill(value);
    await size.press('Tab');
    await expect(size).toHaveValue(normalized);
  }
  await go('C3');
  await go('B2');
  await expect(size).toHaveValue('13');
  await btn('预览').click();
  await expect(page.getByRole('cell', { name: '821', exact: true })).toHaveCSS('font-size', /17\.33\d*px/);
});

test('填充色与边框菜单同步属性，清除单边覆盖后继承整格设置，保存重开、运行和 Excel 一致', async ({
  consolePage: page
}) => {
  await page.setViewportSize({ width: 1536, height: 960 });
  const { go, formula, btn } = await startReport(page, false);
  await go('C2');
  await formula.fill('=403+42');
  await formula.press('Enter');
  await go('C2');
  const panel = page.getByRole('complementary', { name: '属性' });
  const field = (name: string) => panel.getByRole('combobox', { name, exact: true });
  const row = (name: string) =>
    panel.locator('.report-style-row').filter({ has: page.getByRole('combobox', { name, exact: true }) });
  const selectMenu = async (name: string, label: string) => {
    await btn(name).click();
    await page.getByRole('menuitem', { name: label, exact: true }).click();
    await expect(row('属性' + name)).toContainText(label);
  };
  for (const color of ['灰色填充', '绿色填充', '黄色填充', '红色填充', '无填充']) await selectMenu('填充色', color);
  await choose(page, field('属性填充色'), '绿色填充');
  for (const border of ['粗边框', '无边框']) await selectMenu('边框', border);
  await choose(page, field('属性边框'), '细边框');
  await panel.getByText('单独设置四边', { exact: true }).click();
  await choose(page, field('左边框'), '粗边框');
  await choose(page, field('右边框'), '无边框');
  await expect(row('右边框')).toContainText('无边框');
  await row('右边框').locator('.ant-select').hover();
  await row('右边框').locator('.ant-select-clear').click();
  await expect(row('右边框')).toContainText('继承边框');
  await selectMenu('边框', '中等边框');
  await btn('保存草稿').click();
  await expect(btn('保存草稿')).toBeDisabled();
  await btn('返回').click();
  await page.getByRole('row').filter({ hasText: '月度收益' }).getByRole('button', { name: '设计' }).click();
  await go('C2');
  await expect(row('属性填充色')).toContainText('绿色填充');
  await expect(row('属性边框')).toContainText('中等边框');
  await panel.getByText('单独设置四边', { exact: true }).click();
  await expect(row('左边框')).toContainText('粗边框');
  await expect(row('右边框')).toContainText('继承边框');
  await btn('校验').click();
  await expect(btn('发布')).toBeEnabled();
  await publishAndRun(page);
  const cell = page.getByRole('cell', { name: '445', exact: true });
  await expect(cell).toHaveCSS('background-color', 'rgb(237, 248, 240)');
  await expect(cell).toHaveCSS('border-left-width', '3px');
  await expect(cell).toHaveCSS('border-right-width', '2px');
  const archive = await exportWorkbook(page);
  const style = strFromU8(archive['xl/styles.xml']);
  expect(style).toContain('<fgColor indexed="42"/>');
  expect(style).toContain('<left style="thick"/><right style="medium"/><top style="medium"/><bottom style="medium"/>');
});

for (const width of [390, 657]) {
  test('公式提示不拦截工作区切换，应用后一次进入属性，取消后仍可切资源 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 989 });
    await page.getByRole('button', { name: '打开导航' }).click();
    const { formula, btn } = await startReport(page, false);
    const switchTo = async (name: string) => {
      const radio = page.getByRole('radio', { name, exact: true });
      const label = page.locator('label').filter({ has: radio });
      const box = (await label.boundingBox())!;
      await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
      await expect(radio).toBeChecked();
    };
    await formula.fill('=818+3');
    const apply = btn('应用公式');
    const hint = page.getByRole('tooltip').filter({ hasText: '应用公式 (Enter)' });
    await apply.hover();
    await expect(hint).toBeVisible();
    await apply.click();
    await expect(apply).toBeDisabled();
    await expect(hint).toBeHidden({ timeout: 2000 });
    await switchTo('属性');
    await expect(page.getByRole('spinbutton', { name: '字号' })).toBeVisible();
    await switchTo('画布');
    await formula.fill('=9+1');
    await btn('取消公式编辑').click();
    await expect(formula).toHaveValue(/818.*3/);
    await page.getByRole('textbox', { name: '单元格地址' }).hover();
    await expect(page.getByRole('tooltip').filter({ hasText: '定位到地址栏' })).toBeVisible();
    await switchTo('资源');
    await expect(btn('新增数据集')).toBeVisible();
  });
}

test('报表操作按键保存后可继续校验和预览，错误可重试，等待时移开的焦点不会被抢回', async ({ consolePage: page }) => {
  const { go, formula, btn } = await startReport(page, false);
  await go('B2');
  await formula.fill('=3+4');
  await formula.press('Enter');
  const save = btn('保存草稿');
  const validate = btn('校验');
  const preview = btn('预览');
  await save.press('Enter');
  await expect(save).toBeDisabled();
  await expectReadyButton(validate);
  const release = await holdRequest(page, /\/reports\/\d+\/validate$/, 'POST');
  await validate.press('Enter');
  await expect(validate).toBeDisabled();
  await expect(page.getByRole('group', { name: '报表操作' })).toBeFocused();
  await btn('设计画布').focus();
  await release();
  await expect(btn('发布')).toBeEnabled();
  await expectReadyButton(btn('设计画布'));
  await validate.press('Enter');
  await expectReadyButton(validate);

  await page.setViewportSize({ width: 390, height: 740 });
  await interrupt(page, /\/reports\/\d+\/preview$/, 'send');
  await preview.press('Enter');
  await expect(btn('预览结果')).toBeDisabled();
  await expectReadyButton(preview);
  await preview.press('Enter');
  const heading = page.getByRole('heading', { name: '预览结果', exact: true });
  await expect(heading).toBeFocused();
  await expect(heading).toBeInViewport();
  await page.keyboard.press('Tab');
  await expectReadyButton(btn('返回设计'));
  await page.keyboard.press('Enter');
  await expectReadyButton(btn('设计画布'));
  await btn('版本历史').press('Enter');
  await expect(page.getByRole('dialog', { name: '版本历史' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expectReadyButton(btn('版本历史'));
});

test('窄屏保存草稿提示不挡住左上角返回，保存后可直接点回列表', async ({ consolePage: page }) => {
  const { go, formula, btn } = await startReport(page, false);
  await go('C3');
  await formula.fill('=12+7');
  await formula.press('Enter');
  await page.setViewportSize({ width: 657, height: 900 });
  const back = btn('返回');
  const save = btn('保存草稿');
  await save.click();
  await expect(save).toBeDisabled();
  const hint = page.getByRole('tooltip', { name: '暂无修改可保存' });
  await expect(hint).toBeVisible();
  await expect
    .poll(() =>
      back.evaluate((button) => {
        const box = button.getBoundingClientRect();
        return button.contains(document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2));
      })
    )
    .toBe(true);
  await back.click();
  await expect(btn('新建报表')).toBeVisible();
});

test('报表格式和工作表菜单用方向键打开，跳过禁用项，退出时保留画布和焦点', async ({ consolePage: page }) => {
  const { btn, canvas } = await startReport(page, false);
  const items = page.locator('.ant-dropdown:visible').getByRole('menuitem', { disabled: false });
  for (const name of ['填充色', '边框', '数字格式', '日期格式']) {
    const trigger = btn(name);
    await trigger.press('ArrowUp');
    await expect(items.last()).toBeFocused();
    await page.keyboard.press('Home');
    await expect(items.first()).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(items).toHaveCount(0);
    await expect(trigger).toBeFocused();
  }
  for (const [name, key, destination] of [['填充色', 'Tab', '边框'], ['边框', 'Shift+Tab', '填充色']]) {
    await btn(name).press('ArrowDown');
    await expect(items.first()).toBeFocused();
    await page.keyboard.press(key);
    await expect(items).toHaveCount(0);
    await expect(btn(destination)).toBeFocused();
  }
  const sheet = page.getByRole('button', { name: /^工作表操作 / }).first();
  await sheet.press('ArrowDown');
  await expect(page.getByRole('menuitem', { name: /重命名工作表/ })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(items).toHaveCount(0);
  await expect(sheet).toBeFocused();
  await page.setViewportSize({ width: 320, height: 760 });
  const more = btn('更多格式');
  await more.press('ArrowUp');
  await expect(items.last()).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(items).toHaveCount(0);
  await expect(more).toBeFocused();
  await expect(canvas).toBeVisible();
});
