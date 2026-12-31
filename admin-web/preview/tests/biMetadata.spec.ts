import { expect, type Locator, type Page } from '@playwright/test';
import { expectLocalFormLabels, choose, openMenu, selectMenu, test } from './console';

async function publish(editor: Locator) {
  await editor.getByLabel('校验', { exact: true }).click();
  await editor.getByLabel('发布', { exact: true }).click();
  await expect(editor).toContainText('版本定义只读');
  await expect(editor.getByLabel('校验', { exact: true })).toBeDisabled();
  await expect(editor.getByLabel('发布', { exact: true })).toBeDisabled();
}

async function updateMetadata(page: Page, back: string, title: string, versions: number, prefix = '') {
  const editor = page.locator('.analytics-editor-shell');
  const name = editor.getByLabel(prefix + '名称', { exact: true });
  const description = editor.getByLabel(prefix + '描述', { exact: true });
  const save = editor.getByLabel('保存信息', { exact: true });
  await name.fill('   ');
  await description.fill('本周运营汇总');
  await save.click();
  await expect(editor).toContainText('名称需填写');
  await expect(name).toBeFocused();
  await expect(name).toHaveAttribute('aria-invalid', 'true');
  await expect(description).toHaveValue('本周运营汇总');
  await name.fill(title);
  await expect(editor).not.toContainText('名称需填写');
  await description.fill('长'.repeat(501));
  await save.click();
  await expect(description).toBeFocused();
  await expect(editor).toContainText('描述不能超过 500 个字符');
  await expect(name).toHaveValue(title);
  await description.fill('本周运营汇总');
  await expect(editor).not.toContainText('描述不能超过');
  await save.click();
  await expect(save).toBeEnabled();
  await page.getByText(back, { exact: true }).click();
  const row = page.locator('tr[data-row-key]:visible').filter({ hasText: title });
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('已发布版本');
  const dialog = page.getByRole('dialog');
  await row.getByText('详情').click();
  await expect(dialog).toContainText(title);
  await expect(dialog).toContainText('本周运营汇总');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(row).toContainText(/已启用|已停用/);
  const enabled = await row.getByText('已启用', { exact: true }).isVisible();
  await row.getByText('版本历史').click();
  await expect(dialog).toContainText(versions + ' 条记录');
  const entries = dialog.locator('.metadata-version-list li');
  await expect(entries.filter({ hasText: '当前生效' })).toHaveCount(enabled ? 1 : 0);
  await expect(entries.first()).toContainText('已发布');
  await expect(entries.locator('time')).toHaveCount(versions);
  await expect(entries.filter({ hasText: '已归档' })).toHaveCount(versions - 1);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
}

for (const [kind, code, column, duplicate] of [
  ['维度', 'CITY_ANALYSIS', 'region', 'REGION'],
  ['指标', 'WEEKLY_REVENUE', 'amount', 'QUANTITY']
] as const) {
  test('新增' + kind + '可取消并重填，处理编码冲突后发布，修改基本信息不新增版本', async ({ consolePage: page }) => {
    await openMenu(page, '/platform/bi/semantics');
    if (kind === '指标') await page.getByRole('tab', { name: kind, exact: true }).click();
    await expectLocalFormLabels(page.getByRole('tabpanel', { name: kind, exact: true }), '版本记录', '启用状态');
    const add = page.getByRole('button', { name: '新增' + kind, exact: true });
    const modal = page.getByRole('dialog', { name: '新增' + kind, exact: true });
    const dataset = modal.getByRole('combobox', { name: 'Dataset', exact: true });
    const name = modal.getByLabel('名称', { exact: true });
    const open = async () => {
      await add.click();
      await expect(modal).toBeVisible();
      await expect(name).toBeHidden();
      await dataset.click();
      await expect(dataset).toHaveAttribute('aria-expanded', 'true');
      await dataset.fill('SALES_DAILY');
      const dropdown = await selectMenu(page, dataset);
      await expect(dropdown.locator('.ant-select-item-option')).toHaveCount(1);
      await dropdown.getByText('销售日报 (SALES_DAILY)', { exact: true }).click();
      await expect(name).toHaveValue('');
    };
    await open();
    await name.fill('临时' + kind);
    await modal.locator('.ant-modal-close').click();
    await page.getByText('继续编辑', { exact: true }).click();
    await expect(name).toHaveValue('临时' + kind);
    await modal.locator('.ant-modal-close').click();
    await page.getByText('放弃修改', { exact: true }).click();
    await expect(page.getByRole('dialog')).toBeHidden();
    await open();
    const id = modal.getByLabel('编码', { exact: true });
    await id.fill('invalid');
    await name.fill('新建' + kind);
    const source = modal.getByRole('combobox', { name: '来源列', exact: true });
    const picker = modal
      .locator('.ant-select')
      .filter({ has: page.getByRole('combobox', { name: '来源列', exact: true }) });
    await choose(page, source, column);
    await modal.getByLabel('保存草稿').click();
    await expect(id).toBeFocused();
    await expect(modal).toContainText('大写字母');
    await id.fill(duplicate);
    await expect(modal).not.toContainText('大写字母');
    await modal.getByLabel('保存草稿').click();
    await expect(modal).toContainText('编码已存在');
    await expect(name).toHaveValue('新建' + kind);
    await id.fill(code);
    await expect(modal).not.toContainText('编码已存在');
    await picker.hover();
    await picker.locator('.ant-select-clear').click();
    await modal.getByLabel('保存草稿').click();
    await expect(source).toBeFocused({ timeout: 3000 });
    await expect(source).toHaveAccessibleDescription('请选择来源列');
    await expect(source).toBeInViewport();
    await choose(page, source, column);
    await expect(source).not.toHaveAttribute('aria-invalid', 'true');
    if (kind === '指标') {
      const aggregation = modal.getByRole('combobox', { name: '聚合方式', exact: true });
      const resultType = modal.getByRole('combobox', { name: '结果类型', exact: true });
      const resultPicker = modal
        .locator('.ant-select')
        .filter({ has: page.getByRole('combobox', { name: '结果类型', exact: true }) });
      await expect(resultPicker).toContainText('DECIMAL');
      await choose(page, aggregation, 'COUNT_ROWS');
      await expect(resultType).toBeDisabled();
      await expect(resultPicker).toContainText('INTEGER');
      await expect(source).toBeDisabled();
      await expect(picker).not.toContainText(column);
      await choose(page, aggregation, 'SUM');
      await expect(source).toBeEnabled();
      await expect(picker).toContainText(column);
      await expect(resultType).toBeEnabled();
      await expect(resultPicker).toContainText('DECIMAL');
      await choose(page, resultType, 'INTEGER');
      await choose(page, aggregation, 'AVG');
      await expect(resultType).toBeDisabled();
      await expect(resultPicker).toContainText('DECIMAL');
      await choose(page, aggregation, 'SUM');
      await expect(resultPicker).toContainText('INTEGER');
      await choose(page, resultType, 'DECIMAL');
    }
    await modal.getByLabel('保存草稿').click();
    await expect(page.getByRole('dialog')).toBeHidden();
    const editor = page.locator('.analytics-editor-shell');
    await expect(editor.getByLabel('编码', { exact: true })).toHaveValue(code);
    await publish(editor);
    await expect(editor.getByRole('combobox', { name: '来源列', exact: true })).toBeDisabled();
    await updateMetadata(page, '返回查询指标管理', '已发布' + kind, 1);
    await expect(page.getByRole('tab', { name: kind, exact: true })).toHaveAttribute('aria-selected', 'true');
    await page.getByRole('tab', { name: kind === '维度' ? '指标' : '维度', exact: true }).click();
    await expect(page.locator('tr[data-row-key]:visible').filter({ hasText: code })).toHaveCount(0);
  });
}

test('直接打开已发布指标，保存信息后返回指标页签并显示修改的记录', async ({ consolePage: page }) => {
  await page.goto('/preview/prototype-hub.html#/platform/bi/semantics/metrics/1');
  const editor = page.locator('.analytics-editor-shell');
  const name = editor.getByLabel('名称', { exact: true });
  await expect(name).toHaveValue('销售额');
  await name.fill('区域销售额汇总');
  const save = editor.getByRole('button', { name: '保存信息', exact: true });
  await save.click();
  await expect(save).toBeEnabled();
  await page.getByText('返回查询指标管理', { exact: true }).click();
  await expect(page.getByRole('tab', { name: '指标', exact: true })).toHaveAttribute('aria-selected', 'true');
  await expect(page.locator('main tr[data-row-key]').filter({ hasText: '区域销售额汇总' })).toHaveCount(1);
});

for (const [route, kind, edit, versions] of [
  ['datasets', '数据集', '编辑草稿', 3],
  ['charts', '图表', '编辑草稿', 2],
  ['dashboards', '看板', '设计草稿', 2]
] as const) {
  test(kind + '发布后只修改名称与描述，空名称可重试，详情与版本记录同步', async ({ consolePage: page }) => {
    await openMenu(page, '/platform/bi/' + route);
    await page.locator('tr[data-row-key]').first().getByText(edit).click();
    const editor = page.locator('.analytics-editor-shell');
    await publish(editor);
    await updateMetadata(page, '返回' + kind + '列表', '验收' + kind, versions, kind === '看板' ? 'Dashboard ' : '');
  });
}

test('编辑后确认离开，返回列表并重开原草稿，不带入未保存的名称或描述', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/datasets');
  const row = page.locator('tr[data-row-key]').filter({ hasText: 'RISK_DAILY' });
  await row.getByText('编辑草稿').click();
  const name = page.getByLabel('名称', { exact: true });
  const description = page.getByLabel('描述', { exact: true });
  await expect(name).toHaveValue('风险日报');
  const previous = await description.inputValue();
  await name.fill('离开前的临时名称');
  await description.fill('未保存的说明');
  await openMenu(page, '/platform/bi/charts');
  await page.getByRole('dialog').getByRole('button', { name: '离开', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByRole('button', { name: '新增图表' })).toBeVisible();
  await openMenu(page, '/platform/bi/datasets');
  await row.getByText('编辑草稿').click();
  await expect(name).toHaveValue('风险日报');
  await expect(description).toHaveValue(previous);
});

test('时间维度在保存前校验值类型和分析时区，修改为日期后不再发送时区', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/semantics');
  await page.getByRole('button', { name: '新增维度', exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新增维度', exact: true });
  const combo = (name: string) => modal.getByRole('combobox', { name, exact: true });
  const dataset = combo('Dataset');
  await dataset.click();
  await dataset.fill('VISIT_DAILY');
  await (await selectMenu(page, dataset)).getByText('访问日报 (VISIT_DAILY)', { exact: true }).click();
  await modal.getByLabel('编码', { exact: true }).fill('VISIT_INSTANT');
  await modal.getByLabel('名称', { exact: true }).fill('访问时间维度');
  await choose(page, combo('来源列'), 'region');
  await choose(page, combo('语义类型'), 'TIME');
  const save = modal.getByLabel('保存草稿');
  await save.click();
  await expect(modal).toContainText('时间维度的值类型必须是 DATE 或 DATETIME', { timeout: 3500 });
  await expect(combo('值类型')).toBeFocused({ timeout: 3000 });
  await choose(page, combo('值类型'), 'DATETIME');
  await expect(modal).not.toContainText('时间维度的值类型');
  await save.click();
  await expect(modal).toContainText('请显式选择分析时区');
  const zone = modal.getByLabel('分析时区', { exact: true });
  await expect(zone).toBeFocused();
  await zone.fill('UTC+08:00');
  await expect(modal).not.toContainText('请显式选择分析时区');
  await save.click();
  await expect(modal).toContainText('请输入有效的 IANA 时区');
  await expect(zone).toHaveValue('UTC+08:00');
  await expect(zone).toBeFocused();
  await expect(zone).toBeInViewport();
  await expect(modal.getByLabel('名称', { exact: true })).toHaveValue('访问时间维度');
  await choose(page, combo('来源列'), 'visited_at');
  await zone.fill(' Asia/Shanghai ');
  await expect(modal).not.toContainText('请输入有效的 IANA 时区');
  await save.click();
  await expect(modal).toBeHidden();
  const editor = page.locator('.analytics-editor-shell');
  const action = (name: string) => editor.getByLabel(name, { exact: true }).click();
  const savedZone = editor.getByLabel('分析时区', { exact: true });
  await expect(savedZone).toHaveValue('Asia/Shanghai');
  await action('校验');
  await action('发布');
  await expect(savedZone).toBeDisabled();
  await page.getByText('返回查询指标管理').click();
  const row = page.locator('tr[data-row-key]:visible').filter({ hasText: 'VISIT_INSTANT' });
  await row.getByText('编辑草稿').click();
  await expect(savedZone).toHaveValue('Asia/Shanghai');
  await choose(page, editor.getByRole('combobox', { name: '值类型' }), 'DATE');
  await expect(savedZone).toBeHidden();
  await choose(page, editor.getByRole('combobox', { name: '来源列' }), 'day');
  await action('保存草稿');
  await action('校验');
  await action('发布');
  await expect(editor).toContainText('版本定义只读');
  await page.getByText('返回查询指标管理').click();
  await row.getByText('编辑草稿').click();
  await expect(editor.getByLabel('名称', { exact: true })).toHaveValue('访问时间维度');
  await choose(page, editor.getByRole('combobox', { name: '值类型' }), 'DATETIME');
  await expect(savedZone).toHaveValue('');
});

test('求和指标保存不兼容的结果类型后校验失败，改回数值列类型才能发布', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/semantics');
  await page.getByRole('tab', { name: '指标', exact: true }).click();
  await page
    .locator('.ant-tabs-tabpane-active tr[data-row-key]')
    .filter({ hasText: 'quantity' })
    .getByText('编辑草稿')
    .click();
  const editor = page.locator('.analytics-editor-shell');
  const action = (name: string) => editor.getByLabel(name, { exact: true }).click();
  const result = editor.getByRole('combobox', { name: '结果类型' });
  await choose(page, result, 'DECIMAL');
  await action('保存草稿');
  await action('校验');
  await expect(editor.getByText('校验失败', { exact: true })).toBeVisible();
  await expect(editor.getByLabel('发布', { exact: true })).toBeDisabled();
  await choose(page, result, 'INTEGER');
  await action('保存草稿');
  await action('校验');
  await action('发布');
  await expect(result).toBeDisabled();
});
