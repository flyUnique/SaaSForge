import { expect, type Page } from '@playwright/test';
import { choose, login, mockClipboard, openMenu, test } from './console';

test('已有看板追加组件能取消、拒绝空值与重复编码、保留输入并保存回显', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/dashboards');
  const first = page.locator('tr[data-row-key]').filter({ hasText: '销售看板' });
  const copy = await mockClipboard(page);
  await copy(first, '复制已发布版本 ID', '1');
  await first.getByText('设计草稿').click();
  const editor = page.locator('.analytics-editor-shell');
  const key = editor.getByLabel('Widget key', { exact: true });
  const title = editor.getByLabel('Widget 标题', { exact: true });
  const widgets = editor.locator('.bi-dashboard-grid-shell .bi-dashboard-widget');
  await expect(widgets).toHaveCount(3);
  await expect(key).toHaveValue('chart_1');
  await editor.getByRole('button', { name: '添加 Widget', exact: true }).click();
  await expect(key).toHaveValue('');
  await title.fill('自由组合');
  await editor.getByRole('button', { name: '取消添加', exact: true }).click();
  await expect(key).toHaveValue('chart_1');
  await expect(widgets).toHaveCount(3);
  await editor.getByRole('button', { name: '添加 Widget', exact: true }).click();
  await expect(title).toHaveValue('');
  const confirm = editor.getByRole('button', { name: '确认添加', exact: true });
  await confirm.click();
  await expect(editor).toContainText('请选择已发布');
  await choose(page, editor.getByRole('combobox', { name: 'Chart', exact: true }), '地区销售额 (REGIONAL_SALES)');
  await key.fill('chart_1');
  await title.fill('追加的地区销售额');
  await confirm.click();
  await expect(editor).toContainText('Widget key 必须唯一');
  await expect(widgets).toHaveCount(3);
  await expect(key).toBeFocused({ timeout: 2500 });
  const longKey = 'w'.repeat(65);
  const keyError = editor.getByRole('alert').filter({ hasText: 'Widget key' });
  await expect(keyError).toContainText('必须唯一');
  await key.fill(longKey);
  // A corrected field must not keep an outgoing alert while the next check starts.
  expect(await keyError.count()).toBe(0);
  await expect(key).not.toHaveAttribute('aria-invalid', 'true');
  await confirm.click();
  await expect(key).toHaveValue(longKey);
  await expect(keyError).toBeVisible();
  await expect(keyError).toContainText('不能超过 64 个字符');
  await expect(key).toHaveAccessibleDescription(/64/);
  await expect(widgets).toHaveCount(3);
  await key.fill('year_view');
  expect(await keyError.count()).toBe(0);
  await title.fill('a'.repeat(121));
  await confirm.click();
  await expect(title).toBeFocused();
  await expect(title).toHaveAccessibleDescription(/120/);
  await expect(widgets).toHaveCount(3);
  await title.fill('追加的地区销售额');
  await confirm.click();
  await expect(widgets).toHaveCount(4);
  await expect(widgets.last()).toContainText('追加的地区销售额');
  await editor.getByLabel('保存草稿').click();
  await page.getByText('返回看板列表').click();
  await first.getByText('设计草稿').click();
  await expect(widgets).toHaveCount(4);
  await widgets.last().press('Enter');
  await expect(key).toHaveValue('year_view');
  await expect(title).toHaveValue('追加的地区销售额');
  await editor.getByLabel('校验', { exact: true }).click();
  await editor.getByLabel('预览', { exact: true }).click();
  await expect(editor.getByTestId('dashboard-preview')).toContainText('追加的地区销售额');
  await editor.getByLabel('发布', { exact: true }).click();
  await expect(editor).toContainText('版本定义只读');
  await page.getByText('返回业务后台').click();
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(4);
  await page.getByLabel('销售地区', { exact: true }).fill('无匹配地区');
  await expect(page.locator('.bi-dashboard-grid .ant-empty')).toHaveCount(3);
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(1);
});

test('新建看板从首个组件开始，放弃弹窗不会创建记录，继续编辑可以追加或切回选择', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/dashboards');
  const open = page.getByText('新增看板', { exact: true });
  const dialog = page.getByRole('dialog', { name: '新增 Dashboard', exact: true });
  const key = dialog.getByLabel('Widget key', { exact: true });
  const formButtons = dialog.getByRole('button', { name: '添加 Widget', exact: true });
  const close = dialog.locator('button.ant-modal-close');
  await open.click();
  await dialog.getByLabel('Dashboard 名称').fill('不创建');
  await key.fill('city_sales');
  await close.click();
  await page.getByText('放弃修改').click();
  await expect(dialog).toBeHidden();
  await expect(page.locator('main')).not.toContainText('不创建');
  await open.click();
  await expect(key).toHaveValue('');
  await dialog.getByLabel('Dashboard 编码').fill('CITY_SUMMARY');
  await dialog.getByLabel('Dashboard 名称').fill('地区汇总');
  await choose(page, dialog.getByRole('combobox', { name: 'Chart', exact: true }), '地区销售额 (REGIONAL_SALES)');
  await formButtons.click();
  await expect(dialog).toContainText('请填写包含字母或数字的 Widget key');
  await key.fill('area_sales');
  await dialog.getByLabel('Widget 标题').fill('地区交易额');
  await formButtons.click();
  const first = dialog.locator('.bi-dashboard-widget').first();
  await expect(first).toContainText('地区交易额');
  await formButtons.click();
  await key.fill('extra');
  await first.press('Enter');
  await page.getByRole('button', { name: '继续添加' }).click();
  await expect(key).toHaveValue('extra');
  await first.press('Enter');
  await page.getByRole('button', { name: '放弃添加' }).click();
  await expect(key).toHaveValue('area_sales');
  await close.click();
  await page.getByText('继续编辑').click();
  await dialog.getByLabel('保存草稿').click();
  await expect(dialog).toBeHidden();
  const editor = page.locator('.analytics-editor-shell');
  await expect(editor.getByLabel('Dashboard 名称')).toHaveValue('地区汇总');
  await expect(editor.locator('.bi-dashboard-widget')).toHaveCount(1);
  await editor.getByLabel('校验', { exact: true }).click();
  await editor.getByLabel('发布', { exact: true }).click();
  await expect(editor).toContainText('版本定义只读');
  await expect(editor.getByRole('button', { name: '添加 Widget' })).toBeDisabled();
  await page.getByText('返回看板列表').click();
  const row = page.locator('tr[data-row-key]').filter({ hasText: 'CITY_SUMMARY' });
  await expect(row).toContainText('已发布版本');
  await row.getByText('详情').click();
  await expect(page.getByRole('dialog')).toContainText('地区汇总');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
});

test('切换绑定图表时拒绝失去筛选维度，重命名组件后原绑定跟随新编码保存', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/dashboards');
  const row = page.locator('tr[data-row-key]').filter({ hasText: '销售看板' });
  await row.getByText('设计草稿').click();
  const editor = page.locator('.analytics-editor-shell');
  const key = editor.getByLabel('Widget key', { exact: true });
  const chart = editor.getByRole('combobox', { name: 'Chart', exact: true });
  await expect(key).toHaveValue('chart_1');
  await choose(page, chart, '每日销售趋势 (SALES_TREND)');
  await expect(editor).toContainText('所选图表与已绑定筛选器不兼容');
  await expect(editor.locator('.bi-dashboard-widget-form')).toContainText('地区销售额');
  await choose(page, chart, '各地区订单占比 (ORDER_MIX)');
  await expect(editor.locator('.bi-dashboard-widget-form')).toContainText('各地区订单占比');
  const bindings = editor.getByRole('region', { name: '筛选器绑定关系' });
  await key.fill('chart_2');
  await expect(key).toHaveValue('chart_2', { timeout: 2500 });
  await expect(key).toHaveAccessibleDescription(/必须唯一/);
  await key.press('Escape');
  await expect(key).toHaveValue('chart_1');
  await expect(key).not.toHaveAttribute('aria-invalid', 'true');
  await key.fill('chart_2');
  await editor.getByLabel('保存草稿').click();
  await expect(key).toBeFocused();
  await expect(bindings).toContainText('chart_1');
  await expect(editor.getByLabel('校验', { exact: true })).toBeDisabled();
  await key.fill('  ');
  await editor.getByLabel('保存草稿').click();
  await expect(key).toBeFocused();
  await expect(bindings).toContainText('chart_1');
  await key.fill('sales_changed');
  await expect(key).not.toHaveAttribute('aria-invalid', 'true');
  await expect(bindings).toContainText('sales_changed');
  await editor.getByLabel('保存草稿').click();
  await page.getByText('返回看板列表').click();
  await row.getByText('设计草稿').click();
  await expect(key).toHaveValue('sales_changed');
  await expect(editor.locator('.bi-dashboard-widget-form')).toContainText('各地区订单占比');
  await editor.getByLabel('校验', { exact: true }).click();
  await editor.getByLabel('发布', { exact: true }).click();
  await expect(editor).toContainText('版本定义只读');
  await page.getByText('返回业务后台').click();
  await page.getByLabel('销售地区', { exact: true }).fill('无此地点');
  await expect(page.locator('.bi-dashboard-grid .ant-empty')).toHaveCount(3);
});

test('窄屏从导航抽屉进入设计器，新增组件输入错误时在当前表单可见，修正后保存', async ({ entryPage: page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page);
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await page.getByRole('button', { name: /打开用户菜单/ }).click();
  await page.getByRole('menuitem', { name: '平台配置' }).click();
  await expect(page).toHaveURL(/platform\/scheduled-tasks/);
  await page.getByRole('button', { name: '打开导航' }).click();
  await openMenu(page, '/platform/bi/dashboards');
  await expect(page.getByRole('dialog', { name: '导航' })).toBeHidden();
  const main = page.locator('main');
  await main.getByText('设计草稿', { exact: true }).first().click();
  const editor = page.locator('.analytics-editor-shell');
  const key = editor.getByLabel('Widget key', { exact: true });
  await expect(key).toHaveValue('chart_1');
  await editor.getByRole('button', { name: '添加 Widget', exact: true }).click();
  const confirm = editor.getByRole('button', { name: '确认添加', exact: true });
  await confirm.click();
  await expect(editor.getByText(/请选择已发布 Chart Version/)).toBeInViewport();
  await expect(editor.getByRole('combobox', { name: 'Chart', exact: true })).toBeFocused({ timeout: 2500 });
  await choose(page, editor.getByRole('combobox', { name: 'Chart', exact: true }), '地区销售额 (REGIONAL_SALES)');
  await key.fill('sales_mobile');
  await editor.getByLabel('Widget 标题', { exact: true }).fill('移动端追加');
  await confirm.click();
  await expect(editor.locator('.bi-dashboard-widget')).toHaveCount(4);
  await editor.getByLabel('保存草稿').click();
  await editor.getByLabel('校验', { exact: true }).click();
  await expect(editor.getByLabel('发布', { exact: true })).toBeEnabled();
  await page.getByText('返回看板列表').click();
  await expect(main.getByText('设计草稿', { exact: true })).toHaveCount(2);
});

test('组件标题超出限制时草稿不落库，纠正后可保存重开', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/dashboards');
  const row = page.locator('tr[data-row-key]').filter({ hasText: '销售看板' });
  await row.getByText('设计草稿').click();
  const editor = page.locator('.analytics-editor-shell');
  const title = editor.getByLabel('Widget 标题');
  const save = editor.getByLabel('保存草稿');
  const long = '订单'.repeat(61);
  await title.fill(long);
  await editor.locator('.bi-dashboard-widget').nth(1).click();
  await expect(title).toHaveValue('');
  await save.click();
  await expect(editor.getByRole('alert')).toContainText('120');
  await expect(title).toBeFocused({ timeout: 2500 });
  await expect(title).toBeInViewport();
  await expect(title).toHaveValue(long);
  await title.fill('订单数据');
  await save.click();
  await expect(editor.getByLabel('校验', { exact: true })).toBeEnabled();
  await page.getByText('返回看板列表').click();
  await row.getByText('设计草稿').click();
  await expect(title).toHaveValue('订单数据');
});

// The seeded sales dashboard uses 44px rows with 12px gutters.
const gridGap = 12;
const rowPitch = 44 + gridGap;

async function designLayout(page: Page) {
  await openMenu(page, '/platform/bi/dashboards');
  const open = () => page.locator('tr[data-row-key]').filter({ hasText: '销售看板' }).getByText('设计草稿').click();
  await open();
  const editor = page.locator('.analytics-editor-shell');
  const widgets = editor.locator('.bi-dashboard-widget');
  const key = editor.getByLabel('Widget key', { exact: true });
  const select = async (index: number) => {
    await widgets.nth(index).press('Enter');
    await expect(key).toHaveValue('chart_' + (index + 1));
  };
  const field = (label: string) => editor.getByLabel(label, { exact: true });
  const set = async (label: string, value: number) => {
    await field(label).fill(String(value));
    await field(label).blur();
  };
  const saved = async () => {
    await field('保存草稿').click();
    await page.getByText('返回看板列表').click();
    await open();
    await expect(widgets).toHaveCount(3);
  };
  await expect(widgets).toHaveCount(3);
  return { editor, widgets, select, field, set, saved };
}

test('看板网格允许手填不重叠的起始行列，保存并重新打开后位置尺寸保持一致', async ({ consolePage: page }) => {
  const { editor, widgets, select, field, set, saved } = await designLayout(page);
  await choose(page, editor.getByRole('combobox', { name: '看板渲染方式' }), '基础网格');
  await select(1);
  await set('宽度', 4);
  await set('高度', 3);
  await set('起始列', 8);
  await set('起始行', 14);
  await expect(widgets.nth(1)).toContainText('4×3');
  await select(0);
  await expect(field('起始行')).toHaveValue('0');
  await select(1);
  await expect(field('起始列')).toHaveValue('8');
  await expect(field('起始行')).toHaveValue('14');
  const positions = () =>
    widgets.evaluateAll((items) =>
      items.map((item) => {
        const { left, top, right, bottom } = item.getBoundingClientRect();
        return { left, top, right, bottom };
      })
    );
  async function belowAll() {
    const [first, second, third] = await positions();
    return second.top > third.bottom && second.left > first.right;
  }
  await expect.poll(belowAll).toBe(true);
  await saved();
  await select(1);
  await expect(field('起始列')).toHaveValue('8');
  await expect(field('起始行')).toHaveValue('14');
  await expect(field('宽度')).toHaveValue('4');
  await expect(field('高度')).toHaveValue('3');
  await expect.poll(belowAll).toBe(true);
  await field('校验').click();
  await field('预览').click();
  const preview = editor.getByTestId('dashboard-preview').locator('.bi-dashboard-widget');
  await expect(preview).toHaveCount(3);
  await expect(preview.nth(1)).toContainText('4×3');
  await expect(preview.locator('.react-resizable-handle:visible')).toHaveCount(0);
  await expect(editor.getByTestId('dashboard-preview').getByRole('button')).toHaveCount(0);
  await expect(preview.first().locator('.bi-widget-handle')).not.toHaveCSS('cursor', 'move');
  await expect
    .poll(() =>
      preview.evaluateAll((items) => items[1].getBoundingClientRect().top - items[0].getBoundingClientRect().top)
    )
    .toBe(14 * rowPitch);
  await field('发布').click();
  await expect(editor).toContainText('版本定义只读');
  await expect(field('起始行')).toBeDisabled();
  await expect(field('起始列')).toBeDisabled();
  await expect(editor.getByRole('combobox', { name: '看板渲染方式' })).toBeDisabled();
});

test('看板实际拖动手柄和右下角调整尺寸，保存后坐标、宽度与高度回显', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 1600, height: 995 });
  const { widgets, select, field, saved } = await designLayout(page);
  await select(1);
  const card = widgets.nth(1);
  const drag = async (selector: string, dx: number, dy: number) => {
    const handle = card.locator(selector);
    await handle.scrollIntoViewIfNeeded();
    const rect = await handle.boundingBox();
    if (!rect) throw new Error('找不到组件操作手柄');
    const x = rect.x + rect.width / 2;
    const y = rect.y + rect.height / 2;
    await page.mouse.move(x, y);
    await page.mouse.down();
    await page.mouse.move(x + dx, y + dy, { steps: 12 });
    await page.mouse.up();
  };
  const width = await card.evaluate((node) => node.getBoundingClientRect().width);
  const column = (width + gridGap) / 6;
  await drag('.react-resizable-handle-se', -2 * column, -2 * rowPitch);
  await expect(field('宽度')).toHaveValue('4');
  await expect(field('高度')).toHaveValue('4');
  await drag('.bi-widget-handle', 2 * column, 0);
  await expect(field('起始列')).toHaveValue('8');
  await saved();
  await select(1);
  await expect(field('起始列')).toHaveValue('8');
  await expect(field('宽度')).toHaveValue('4');
  await expect(field('高度')).toHaveValue('4');
});

test('选中看板组件时区分点击和拖动，键盘与鼠标切换后只编辑当前组件', async ({ consolePage: page }) => {
  const { editor, widgets, field, saved } = await designLayout(page);
  const key = field('Widget key');
  const title = field('Widget 标题');
  const canValidate = field('校验');
  await expect(canValidate).toBeEnabled();
  const [first, second, third] = [widgets.nth(0), widgets.nth(1), widgets.nth(2)];
  await second.locator('.bi-widget-handle').click();
  await expect(key).toHaveValue('chart_2');
  await expect(canValidate).toBeEnabled();
  await third.locator('.bi-widget-body').click();
  await expect(key).toHaveValue('chart_3');
  await first.press('Space');
  await expect(key).toHaveValue('chart_1');
  await expect(canValidate).toBeEnabled();
  await expect(first).toBeFocused();
  await expect(first).toHaveCSS('outline-style', 'solid');
  await expect(first).toHaveAttribute('aria-pressed', 'true');
  await expect(second).toHaveAttribute('aria-pressed', 'false');
  await title.fill('本周地区销售额');
  await expect(canValidate).toBeDisabled();
  await second.press('Enter');
  await expect(first).toHaveAttribute('aria-pressed', 'false');
  await expect(second).toHaveAttribute('aria-pressed', 'true');
  await title.fill('订单占比分析');
  await third.click();
  await expect(title).toHaveValue('');
  await first.getByText('本周地区销售额').click();
  await expect(title).toHaveValue('本周地区销售额');
  await saved();
  await second.getByText('订单占比分析').click();
  await expect(title).toHaveValue('订单占比分析');
  await expect(key).toHaveValue('chart_2');
  await expect(editor.getByLabel('起始列')).toHaveValue('6');
  await expect(editor.getByLabel('起始行')).toHaveValue('0');
  await expect(canValidate).toBeEnabled();
});

test('手填坐标造成组件重叠时自动避让，调整后的画布与重开后的数值一致', async ({ consolePage: page }) => {
  const { widgets, select, field, set, saved } = await designLayout(page);
  await select(1);
  await set('起始列', 2);
  await expect(field('起始列')).toHaveValue('2');
  await expect(field('起始行')).toHaveValue('6');
  const aligned = () =>
    widgets.evaluateAll((cards) =>
      cards.map((card) => Math.round(card.getBoundingClientRect().top - cards[0].getBoundingClientRect().top))
    );
  await expect.poll(aligned).toEqual([0, 6 * rowPitch, 12 * rowPitch]);
  await saved();
  await select(1);
  await expect(field('起始列')).toHaveValue('2');
  await expect(field('起始行')).toHaveValue('6');
  await expect.poll(aligned).toEqual([0, 6 * rowPitch, 12 * rowPitch]);
});
