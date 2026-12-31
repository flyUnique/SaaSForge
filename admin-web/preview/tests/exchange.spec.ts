import { workbook } from '../mocks/workbook';
import { configureSheet } from './exchangeTemplate';
import { expect } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { strFromU8, unzipSync } from 'fflate';
import {
  expectChoiceTitle,
  test,
  expectReadyButton,
  expectSectionMenu,
  openMenu,
  choose,
  switchTenant,
  mockClipboard
} from './console';

for (const [path, ready, tab] of [
  ['sources', '测试当前发布版本连接', '数据源管理'],
  ['templates', '查看版本 1', '导入导出模板']
]) {
  test('直接打开工作区，返回数据接入时选中' + tab, async ({ consolePage: page }) => {
    await page.goto('/preview/prototype-hub.html#/platform/bi/data-exchange/' + path + '/1');
    const main = page.locator('main');
    await expect(main.getByRole('button', { name: ready, exact: true })).toBeVisible();
    await main.getByRole('button', { name: '返回数据接入' }).click();
    await expect(main.getByRole('tab', { name: tab, exact: true })).toHaveAttribute('aria-selected', 'true');
    await expect(main.locator('tr[data-row-key]:visible').first()).toBeVisible();
  });
}

test.beforeEach(async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await expect(page.getByRole('tab', { name: '查询指标管理' })).toBeVisible();
});

test('录入共享查询、解析 SQL、切换租户审阅发布，原租户的数据集直接选用新版本', async ({ consolePage: page }) => {
  await page.getByText('新增 Query', { exact: true }).click();
  const editor = page.getByRole('dialog');
  await editor.getByLabel('Query 编码').fill('user_daily_query');
  await editor.locator('button').filter({ hasText: '保存草稿' }).click();
  await expect(editor).toContainText('请输入 SQL');
  await expect(editor.getByLabel('Query 编码')).toHaveValue('user_daily_query');
  await editor
    .getByLabel(/^SQL 编/)
    .fill('SELECT f.region, f.amount FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true');
  await editor.locator('[aria-label="作用域资源码"]').fill('bi:dataset');
  await editor.locator('[aria-label="受保护表或视图"]').fill('public.sales');
  await editor.getByText('解析 SQL 并填充 Schema').click();
  await expect(editor.getByLabel('Schema 字段名 1')).toHaveValue('region');
  await expect(editor.getByLabel('Schema 字段名 2')).toHaveValue('amount');
  await editor.locator('button').filter({ hasText: '保存草稿' }).click();
  await expect(editor.getByText('打开完整工作区')).toBeVisible();
  await editor.getByText('提交审核 Query').click();
  await expect(editor.locator('button').filter({ hasText: '保存草稿' })).toBeDisabled();
  const pending = await editor.getByText(/^1 \/ \d+$/).innerText();
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toBeHidden();
  const row = page.locator('tr[data-row-key]').filter({ hasText: 'user_daily_query' });
  await expect(row).toContainText('未发布');
  await switchTenant(page, '研发租户');
  await row.getByRole('button', { name: '编辑 user_daily_query' }).click();
  await expect(editor.getByText(pending, { exact: true })).toBeVisible();
  await expect(editor.getByLabel('Schema 字段名 2')).toHaveValue('amount');
  await expect(editor.getByLabel('Schema 字段名 2')).toBeDisabled();
  await editor.getByText('审批发布 Query').click();
  await expect(editor).toBeHidden();
  await expect(row).toContainText('已发布版本');
  await expect(row.getByRole('button', { name: '编辑 user_daily_query' })).toBeFocused();
  await switchTenant(page, '演示租户');
  await expect(row).toContainText('已发布版本 ID ' + pending.split(' / ')[1]);
  await row.getByText('版本历史').click();
  await expect(editor).toContainText('版本 1');
  await expect(editor.locator('.metadata-version-list li')).toContainText('已发布');
  await expect(editor.getByText('参数定义', { exact: true })).toBeVisible();
  await expect(editor.getByText('输出字段', { exact: true })).toBeVisible();
  await expect(editor).not.toContainText('versionNo');
  await page.keyboard.press('Escape');
  await expect(editor).toBeHidden();
  await openMenu(page, '/platform/bi/datasets');
  await page.getByText('新增数据集', { exact: true }).click();
  await expect(editor).toContainText('user_daily_query');
  await editor.getByLabel('编码', { exact: true }).fill('WEEKLY_SALES');
  await editor.getByLabel('名称', { exact: true }).fill('周销售汇总');
  await choose(
    page,
    editor.getByRole('combobox', { name: '已发布查询', exact: true }),
    'user_daily_query',
    'user_daily_query'
  );
  await editor.getByLabel('保存草稿').click();
  await expect(editor).toBeHidden();
  const main = page.locator('main');
  await main.getByLabel('校验', { exact: true }).click();
  await expect(main.getByLabel('发布', { exact: true })).toBeEnabled();
  await main.getByLabel('预览', { exact: true }).click();
  await expect(main).toContainText('预览成功，返回');
  await expect(main.getByRole('columnheader')).toHaveText(['region', 'amount']);
  await expect(main.getByRole('row').filter({ hasText: '华东' })).toContainText('18260');
});

test('新建应用数据源后切换租户审批，返回原租户时工作区、历史与列表同步显示发布状态', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '数据源管理' }).click();
  await page.getByText('新增数据源', { exact: true }).click();
  const form = page.getByRole('dialog');
  await form.getByText('复用服务端配置').click();
  await form.getByLabel('Data Source 编码').fill('sample_source');
  await form.locator('[aria-label="授权表"]').fill('public.sales');
  await form.getByText('创建并提交审核数据源').click();
  await expect(form).toBeHidden();
  const row = page.locator('tr[data-row-key]:visible').filter({ hasText: 'sample_source' });
  await expect(row).toContainText('待审核新版本');
  await switchTenant(page, '研发租户');
  await page.getByRole('tab', { name: '数据源管理' }).click();
  await expect(row).toContainText('待审核新版本');
  await row.getByRole('button', { name: '审批发布首版 sample_source' }).click();
  await expect(row).toContainText('已发布版本');
  await switchTenant(page, '演示租户');
  await page.getByRole('tab', { name: '数据源管理' }).click();
  await expect(row).toContainText('已发布版本');
  const trigger = row.getByRole('button', { name: '版本历史' });
  await trigger.click();
  await expect(form.locator('.metadata-version-list li')).toContainText('当前生效');
  await expect(form).toContainText('public.sales');
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  await expect(row).toContainText('已发布版本');
  await row.getByText('打开工作区').click();
  await expect(page.locator('main')).toContainText('sample_source');
  await expect(page.locator('main')).toContainText('配置新版本');
  await page.getByText('返回数据接入').click();
  await expect(row).toContainText('已发布版本');
});

test('待审核数据源审批首版，切换租户核对独立历史，默认数据源按租户授权并测试连接', async ({ consolePage: page }) => {
  const main = page.locator('main');
  await main.getByRole('tab', { name: '数据源管理' }).click();
  const analytics = main.locator('tr[data-row-key]:visible').filter({ hasText: 'analytics' });
  async function checkSource(published: boolean) {
    const trigger = analytics.getByRole('button', { name: '版本历史' });
    await trigger.click();
    const dialog = page.getByRole('dialog');
    const entry = dialog.locator('.metadata-version-list li');
    await expect(entry).toContainText(published ? '已发布' : '待审核');
    await expect(entry.filter({ hasText: '当前生效' })).toHaveCount(published ? 1 : 0);
    await expect(dialog.getByText('连接设置', { exact: true })).toBeVisible();
    await expect(dialog.getByText('资源策略', { exact: true })).toBeVisible();
    await expect(dialog).not.toContainText('contentDigest');
    await page.keyboard.press('Escape');
    await expect(trigger).toBeFocused();
  }
  await checkSource(false);
  await analytics.getByRole('button', { name: '审批发布首版 analytics' }).click();
  await checkSource(true);
  await switchTenant(page, '研发租户');
  await main.getByRole('tab', { name: '数据源管理' }).click();
  await checkSource(false);
  await switchTenant(page, '演示租户');
  await main.getByRole('tab', { name: '数据源管理' }).click();
  await checkSource(true);
  await expect(analytics).toContainText('已发布版本 ID 602');
  await expect(analytics.getByRole('button', { name: '授权当前租户 analytics' })).toBeDisabled();
  await main.getByText('创建默认数据源并提交审核').click();
  const db = main.locator('tr[data-row-key]:visible').filter({ hasText: 'CURRENT_APP_DB' });
  await expect(db).toContainText('待审核新版本');
  await db.getByRole('button', { name: '审批发布首版 CURRENT_APP_DB' }).click();
  await expect(db).toContainText('已发布版本');
  await db.getByText('授权当前租户').click();
  await expect(page.getByText('数据源已授权当前租户，可返回数据集选择已发布 Query')).toBeVisible();
  await db.getByText('打开工作区').click();
  await main.getByText('测试当前发布版本连接').click();
  await expect(main).toContainText('演示连接测试通过');
  await main.getByText('返回数据接入').click();
  await expect(db).toContainText('已发布版本');
  await expect(main.getByText('创建默认数据源并提交审核')).toBeHidden();
});

test('交换任务用途和状态联筛、失败重试、刷新抽屉后下载导出结果', async ({ consolePage: page }) => {
  const main = page.locator('main');
  await main.getByRole('tab', { name: '导入导出任务' }).click();
  const jobs = main.getByRole('region', { name: '导入导出任务' });
  const rows = jobs.locator('tr[data-row-key]');
  await choose(page, jobs.getByRole('combobox', { name: '交换任务用途' }), '导出');
  await expect(rows).toHaveCount(2);
  await choose(page, jobs.getByRole('combobox', { name: '交换任务状态' }), '执行失败');
  await expect(rows).toHaveCount(1);
  await jobs.getByRole('button', { name: '查看交换任务 9103' }).click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9103' });
  await expect(drawer).toContainText('执行失败');
  await expect(drawer).toContainText('generate:result');
  await drawer.getByText('重试任务').click();
  await expect(drawer).toContainText('已导出');
  await drawer.getByText('刷新任务', { exact: true }).click();
  await expect(drawer.getByText('重试任务')).toBeHidden();
  const download = page.waitForEvent('download');
  await drawer.getByText('下载导出结果').click();
  const file = await download;
  expect(file.suggestedFilename()).toBe('data-exchange-export.xlsx');
  const archive = unzipSync(await readFile((await file.path())!));
  const sheet = strFromU8(archive['xl/worksheets/sheet1.xml']);
  expect(sheet).toContain('华南');
  expect(sheet).toContain('14680');
  await drawer.getByText('关闭任务详情').click();
  await expect(rows).toHaveCount(0);
  await jobs.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(3);
  await expect(rows.filter({ hasText: '9103' })).toContainText('已完成');
});

test('新增导出任务必须选择模板，CSV 结果可下载，新增导入可二次确认取消', async ({ consolePage: page }) => {
  const main = page.locator('main');
  await main.getByRole('tab', { name: '导入导出任务' }).click();
  const jobs = main.getByRole('region', { name: '导入导出任务' });
  await jobs.getByText('新增导出任务').click();
  const dialog = page.getByRole('dialog').last();
  await dialog.getByText('创建交换任务').click();
  await expect(dialog).toContainText('请选择已发布模板');
  await expect(dialog.getByRole('combobox', { name: '已发布模板' })).toBeFocused();
  await choose(page, dialog.getByRole('combobox', { name: '已发布模板' }), 'sales_export');
  await expect(dialog.getByText('请选择已发布模板')).toBeHidden();
  await choose(page, dialog.getByRole('combobox', { name: '输出格式' }), 'CSV');
  await dialog.getByText('新增参数', { exact: true }).click();
  await dialog.getByLabel('导出参数键 1').fill('removed');
  await dialog.getByRole('button', { name: '删除导出参数 1' }).click();
  await expect(dialog.getByLabel('导出参数键 1')).toBeHidden();
  await dialog.getByText('新增参数', { exact: true }).click();
  await dialog.getByLabel('导出参数键 1').fill('region');
  const type = dialog.getByRole('combobox', { name: '导出参数类型 1' });
  await choose(page, type, '空值');
  await dialog.getByText('创建交换任务').click();
  const issue = dialog.getByText('导出参数不能为 null，请选择其他类型或删除该参数', { exact: true });
  await expect(issue).toBeVisible();
  await expect(type).toBeFocused();
  await expect(dialog.getByLabel('导出参数键 1')).toHaveValue('region');
  await choose(page, type, '字符串');
  await expect(issue).toBeHidden();
  await dialog.getByLabel('导出参数值 1').fill('华南');
  await dialog.getByText('创建交换任务').click();
  const exporting = page.getByRole('dialog', { name: '交换任务 9104' });
  await expect(exporting).toContainText('已导出');
  await expect(page.getByRole('dialog', { name: '新增导出任务' })).toBeHidden();
  await expect(exporting.getByRole('heading', { name: '交换任务 · 9104' })).toBeFocused();
  const download = page.waitForEvent('download');
  await exporting.getByText('下载导出结果').click();
  const file = await download;
  expect(file.suggestedFilename()).toBe('data-exchange-export.csv');
  const csv = await readFile((await file.path())!, 'utf-8');
  expect(csv).toMatch(/^region,day,amount,quantity\r?\n/);
  expect(csv).toContain('华南,2026-12-02,14680,187');
  expect(csv).not.toContain('华东');
  expect(csv.trim().split(/\r?\n/)).toHaveLength(2);
  await expect(exporting).toContainText('rowCount: 1');
  await exporting.getByText('关闭任务详情').click();
  await expect(jobs.getByRole('button', { name: '查看交换任务 9104' })).toBeFocused();
  await jobs.getByText('新增导入任务').click();
  await choose(page, dialog.getByRole('combobox', { name: '已发布模板' }), 'orders_import');
  await dialog.getByText('创建交换任务').click();
  const importing = page.getByRole('dialog', { name: '交换任务 9105' });
  await expect(importing).toContainText('等待输入');
  await expect(page.getByRole('dialog', { name: '新增导入任务' })).toBeHidden();
  await expect(importing.getByRole('heading', { name: '交换任务 · 9105' })).toBeFocused();
  await importing.getByText('取消任务', { exact: true }).click();
  const confirm = page.getByRole('dialog', { name: /取消交换任务/ });
  await confirm.getByText('取消任务', { exact: true }).click();
  await expect(importing).toContainText('已取消');
  await expect(importing.getByText('开始校验')).toBeHidden();
  await importing.getByText('关闭任务详情').click();
  await expect(jobs.locator('tr[data-row-key]').filter({ hasText: '9105' })).toContainText('已取消');
});

test('独立审核可驳回其他人提交的模板，重开后原发布版本保持生效', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  await page.getByRole('tab', { name: '导入导出模板' }).click();
  const list = page.getByRole('region', { name: '导入导出模板' });
  const search = list.getByLabel('模板编码筛选');
  await search.fill('sales_2026_08');
  await search.press('Enter');
  const row = list.locator('tr[data-row-key]');
  await expect(row).toHaveCount(1);
  const manage = row.getByRole('button', { name: '管理模板 sales_2026_08' });
  await manage.click();
  const drawer = page.getByRole('dialog', { name: '模板管理 sales_2026_08' });
  await drawer.getByRole('button', { name: '查看版本 2' }).click();
  await drawer.getByRole('tab', { name: '校验与发布' }).click();
  const reject = drawer.getByRole('button', { name: '驳回版本' });
  const reason = drawer.getByLabel('驳回原因');
  await reason.fill('  ');
  await expect(reject).toBeDisabled();
  await reason.fill('请复核字段映射');
  await reject.press('Enter');
  await expect(drawer.getByText('版本状态：已驳回')).toBeFocused();
  await expect(reject).toBeHidden();
  await expect(reason).toBeHidden();
  await drawer.getByText('关闭模板管理').click();
  await expect(manage).toBeFocused();
  await manage.press('Enter');
  const entry = (number: number) =>
    drawer.getByRole('row').filter({ has: page.getByRole('button', { name: '查看版本 ' + number }) });
  await expect(entry(2)).toContainText('已驳回');
  await expect(entry(1)).toContainText('已发布');
  await page.keyboard.press('Escape');
  await expect(manage).toBeFocused();
  await row.getByRole('button', { name: '版本历史' }).click();
  const versions = page.getByRole('dialog').locator('.metadata-version-list li');
  await expect(versions).toHaveCount(2);
  await expect(versions.first()).toContainText('已驳回');
  await expect(versions.last()).toContainText('当前生效');
});

test('新建交换模板，禁止自驳回，超级管理员发布后可比较、筛选、停用、启用和归档', async ({ consolePage: page }) => {
  const main = page.locator('main');
  await main.getByRole('tab', { name: '导入导出模板' }).click();
  const templates = main.getByRole('region', { name: '导入导出模板' });
  await templates.getByText('新增模板').click();
  const create = page.getByRole('dialog', { name: '新增交换模板' });
  await create.getByText('创建模板').click();
  await expect(create).toContainText('请输入模板编码');
  await create.getByLabel('模板编码', { exact: true }).fill('monthly_export');
  await create.getByText('创建模板').click();
  const drawer = page.getByRole('dialog', { name: '模板管理 monthly_export' });
  const draft = async (maxRows: string) => {
    await drawer.getByText('新建版本').click();
    await choose(
      page,
      drawer.getByRole('combobox', { name: '已发布查询' }),
      'sales_daily_query · 401',
      'sales_daily_query'
    );
    await drawer.getByLabel('最大行数').fill(maxRows);
    await drawer.getByText('创建版本草稿', { exact: true }).click();
    await expect(drawer.getByText('保存模板配置', { exact: true })).toBeVisible();
    await drawer.getByText('校验与发布').click();
    const validated = drawer.getByText('模板校验通过', { exact: true });
    await expect(validated).toHaveCount(0);
    await drawer.getByText('校验模板', { exact: true }).click();
    await expect(validated).toBeVisible();
    await drawer.getByText('提交审核', { exact: true }).click();
    await expect(drawer.getByText('审批发布', { exact: true })).toBeVisible();
  };
  await draft('125');
  await expect(drawer.getByRole('button', { name: '驳回版本' })).toBeDisabled();
  await drawer.getByLabel('驳回原因').fill('请复核字段映射');
  await drawer.getByText('驳回版本', { exact: true }).click();
  await expect(drawer.getByText('请由其他审核人处理。创建人、最后编辑人和提交人不能执行此操作。')).toBeFocused();
  await expect(drawer.getByLabel('驳回原因')).toHaveValue('请复核字段映射');
  await expect(drawer.getByText('版本状态：待审核')).toBeVisible();
  const approve = drawer.getByRole('button', { name: '审批发布' });
  await approve.click();
  const confirm = page.getByRole('dialog', { name: /发布模板版本/ });
  await expect(confirm).toContainText('超级管理员');
  await page.keyboard.press('Escape');
  await expect(approve).toBeFocused();
  await expect(drawer.getByLabel('驳回原因')).toHaveValue('请复核字段映射');
  await approve.click();
  await confirm.getByRole('button', { name: /发\s*布/ }).click();
  await expect(drawer.getByText('版本状态：已发布')).toBeVisible();
  await drawer.getByText('返回版本列表').click();
  await expect(drawer.getByRole('button', { name: '查看版本 1' })).toBeFocused();
  await draft('250');
  await drawer.getByText('审批发布', { exact: true }).click();
  await page
    .getByRole('dialog', { name: /发布模板版本/ })
    .getByRole('button', { name: /发\s*布/ })
    .click();
  await expect(drawer.getByText('归档版本', { exact: true })).toBeVisible();
  await drawer.getByText('关闭模板管理').click();
  await expect(drawer).toBeHidden();
  await expect(templates.getByRole('button', { name: '新增模板' })).toBeFocused();
  const search = templates.getByLabel('模板编码筛选');
  await search.fill('monthly');
  await search.press('Enter');
  const rows = templates.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(1);
  await rows.getByText('停用', { exact: true }).click();
  await page
    .getByRole('dialog', { name: /停用模板/ })
    .getByRole('button', { name: /停\s*用/ })
    .click();
  await expect(rows).toContainText('已停用');
  await expect(rows.getByRole('button', { name: /^启\s*用$/ })).toBeFocused();
  async function checkPublished(enabled: boolean) {
    const trigger = rows.getByRole('button', { name: '版本历史' });
    await trigger.click();
    const history = page.getByRole('dialog');
    const entries = history.locator('.metadata-version-list li');
    await expect(entries).toHaveCount(2);
    await expect(entries.filter({ hasText: '当前生效' })).toHaveCount(enabled ? 1 : 0);
    await expect(entries.first()).toContainText('已发布');
    await expect(entries.last()).toContainText('已归档');
    await expect(history.getByText('模板定义', { exact: true })).toBeVisible();
    if (enabled) {
      await history.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
      await history.getByRole('checkbox', { name: '选择版本 2 参与比较' }).check();
      await history.getByRole('button', { name: '比较所选版本' }).click();
      const diff = history.getByRole('region', { name: '版本差异' });
      await expect(diff).toContainText('版本 1 → 版本 2');
      await expect(diff).toContainText('最大行数');
      await expect(diff).toContainText('125');
      await expect(diff).toContainText('250');
      await expect(diff).not.toContainText(/versionId|versionNo|status/);
    }
    await page.keyboard.press('Escape');
    await expect(trigger).toBeFocused();
  }
  await checkPublished(false);
  await rows.getByText('启用', { exact: true }).click();
  await expect(rows).toContainText('已启用');
  await expect(rows.getByRole('button', { name: /^停\s*用$/ })).toBeFocused();
  await checkPublished(true);
  await rows.getByRole('button', { name: '管理模板 monthly_export' }).click();
  await drawer.getByText('查看版本 2', { exact: true }).click();
  await drawer.getByText('校验与发布').click();
  await drawer.getByText('归档版本', { exact: true }).click();
  await page
    .getByRole('dialog', { name: /归档模板/ })
    .getByRole('button', { name: '归档版本' })
    .click();
  await drawer.getByText('返回版本列表').click();
  await expect(drawer).toContainText('已归档');
  await expect(drawer.getByText('已归档', { exact: true })).toHaveCount(2);
});

test('导出参数类型错误在任务详情中失败，重试保留原参数且不能下载空文件', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '导入导出任务' }).click();
  await page.getByText('新增导出任务', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新增导出任务' });
  await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'sales_export');
  await modal.getByText('新增参数', { exact: true }).click();
  await modal.getByLabel('导出参数键 1').fill('region');
  await choose(page, modal.getByRole('combobox', { name: '导出参数类型 1' }), '数字');
  const value = modal.getByLabel('导出参数值 1');
  await value.fill('123');
  await modal.getByText('创建交换任务').click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9104' });
  const failure = drawer.getByText('EXCHANGE_EXPORT_EXECUTION_FAILED', { exact: true });
  await expect(drawer).toContainText('执行失败');
  await expect(failure).toBeVisible();
  await expect(drawer).toContainText('region');
  await expect(drawer.getByText('下载导出结果')).toBeHidden();
  await drawer.getByText('重试任务').click();
  await expect(failure).toBeHidden();
  await expect(drawer).toContainText('等待执行');
  await expect(failure).toBeVisible();
  await expect(drawer.getByText('下载导出结果')).toBeHidden();
  await drawer.getByText('关闭任务详情').click();
  await expect(page.getByRole('row').filter({ hasText: '9104' })).toContainText('执行失败');
});

test('直接导出遵循发布模板的列顺序、工作表名称和最大行数', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '导入导出模板' }).click();
  await page.getByRole('button', { name: '管理模板 sales_export' }).click();
  const template = page.getByRole('dialog', { name: '模板管理 sales_export' });
  await template.getByText('新建版本').click();
  await choose(
    page,
    template.getByRole('combobox', { name: '已发布查询' }),
    'sales_region_query · 413',
    'sales_region_query'
  );
  await template.getByLabel('最大行数').fill('1');
  await configureSheet(page, template, '月度明细', ['amount', 'region']);
  await template.getByText('创建版本草稿', { exact: true }).click();
  await expect(template.getByText('保存模板配置')).toBeVisible();
  await template.getByText('校验与发布').click();
  await template.getByText('提交审核', { exact: true }).click();
  await template.getByText('审批发布', { exact: true }).click();
  await page
    .getByRole('dialog', { name: /发布模板版本/ })
    .getByRole('button', { name: /发\s*布/ })
    .click();
  await expect(template.getByText('归档版本', { exact: true })).toBeVisible();
  await template.getByText('关闭模板管理').click();
  await expect(template).toBeHidden();
  await page.getByRole('tab', { name: '导入导出任务' }).click();
  await page.getByText('新增导出任务', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新增导出任务' });
  await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'sales_export');
  await modal.getByText('创建交换任务').click();
  const overLimit = page.getByRole('dialog', { name: '交换任务 9104' });
  await expect(overLimit).toContainText('执行失败');
  await expect(overLimit).toContainText('EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED');
  await expect(overLimit.getByText('下载导出结果')).toBeHidden();
  await overLimit.getByText('关闭任务详情').click();
  await page.getByText('新增导出任务', { exact: true }).click();
  await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'sales_export');
  await modal.getByText('新增参数', { exact: true }).click();
  await modal.getByLabel('导出参数键 1').fill('region');
  await modal.getByLabel('导出参数值 1').fill('华东');
  await modal.getByText('创建交换任务').click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9105' });
  await expect(drawer).toContainText('已导出');
  const pending = page.waitForEvent('download');
  await drawer.getByText('下载导出结果').click();
  const archive = unzipSync(await readFile((await (await pending).path())!));
  expect(strFromU8(archive['xl/workbook.xml'])).toContain('月度明细');
  const data = strFromU8(archive['xl/worksheets/sheet1.xml']);
  expect(data.match(/<row /g)).toHaveLength(2);
  expect(data).toMatch(/amount.*region.*18260.*华东/s);
  expect(data).not.toContain('quantity');
  await expect(drawer).toContainText('rowCount: 1');
});

test('填充工作簿模式按当前导出适配器保留模板内容与文件名前缀，任务详情回显零新增行', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '导入导出模板' }).click();
  await page.getByRole('button', { name: '管理模板 sales_export' }).click();
  const template = page.getByRole('dialog', { name: '模板管理 sales_export' });
  const click = (text: string) => template.getByText(text, { exact: true }).first().click();
  await click('新建版本');
  await choose(page, template.getByRole('combobox', { name: '处理方式' }), '填充工作簿模板');
  await choose(
    page,
    template.getByRole('combobox', { name: '已发布查询' }),
    'sales_daily_query · 401',
    'sales_daily_query'
  );
  await configureSheet(page, template, '业绩汇总', ['region', 'amount']);
  await click('新增参数');
  await template.getByLabel('模板配置键 3').fill('obsolete');
  await template.getByRole('button', { name: '删除模板配置 3', exact: true }).click();
  await expect(template.getByLabel('模板配置键 3')).toBeHidden();
  await expect(template.getByLabel('模板配置值 2.2')).toHaveValue('amount');
  await click('新增参数');
  await template.getByLabel('模板配置键 3').fill('filenamePrefix');
  await template.getByLabel('模板配置值 3').fill('weekly-sales');
  await click('创建版本草稿');
  await expect(template.getByText('保存模板配置')).toBeVisible();
  await click('模板工作簿');
  const buffer = Buffer.from(
    await workbook([
      {
        title: '业绩汇总',
        rows: [
          ['region', 'amount'],
          ['保留示例', '32']
        ]
      }
    ]).arrayBuffer()
  );
  await template.locator('input[type=file]').setInputFiles({
    name: 'sample.xlsx',
    mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    buffer
  });
  await click('上传并封存工作簿');
  await expect(template.getByText('sample.xlsx', { exact: true })).toBeHidden();
  await click('校验与发布');
  await click('提交审核');
  await click('审批发布');
  await page
    .getByRole('dialog', { name: /发布模板版本/ })
    .getByRole('button', { name: /发\s*布/ })
    .click();
  await expect(template.getByText('归档版本', { exact: true })).toBeVisible();
  await click('关闭模板管理');
  await expect(template).toBeHidden();
  await page.getByRole('tab', { name: '导入导出任务' }).click();
  await page.getByRole('button', { name: '刷新任务列表' }).click();
  await page.getByText('新增导出任务', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新增导出任务' });
  await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'sales_export');
  await modal.getByText('创建交换任务').click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9104' });
  await expect(drawer).toContainText('已导出');
  await expect(drawer).toContainText('rowCount: 0');
  const pending = page.waitForEvent('download');
  await drawer.getByText('下载导出结果').click();
  const file = await pending;
  expect(file.suggestedFilename()).toBe('weekly-sales.xlsx');
  expect(await readFile((await file.path())!)).toEqual(buffer);
});

test('窄屏查询逐项定位编码、SQL、权限、数据范围、参数与输出错误，修正后可复核并取消', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  const add = page.getByRole('button', { name: '新增 Query' });
  await add.click();
  const editor = page.getByRole('dialog', { name: '新增 Query' });
  const input = (name: string) => editor.getByRole('textbox', { name, exact: true });
  const save = editor.getByText('保存草稿', { exact: true });
  const infer = editor.getByText('解析 SQL 并填充 Schema');
  async function invalid(name: string, reason: string, fix: string, action = save) {
    await action.click();
    const field = input(name);
    await expect(field).toBeFocused();
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    await expect(editor.getByText(reason, { exact: true })).toBeInViewport();
    await field.fill(fix);
    await expect(editor.getByText(reason, { exact: true })).toBeHidden();
  }
  await invalid('Query 编码', '请输入 Query 编码', 'qa_guards');
  await invalid('SQL 编辑器', '请输入 SQL', 'SELECT amount FROM public.sales', infer);
  await invalid(
    'SQL 编辑器',
    'SQL 必须包含 :__tenantId 租户参数',
    'SELECT f.amount FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true'
  );
  await invalid('作用域资源码', '作用域资源码格式应为 resource:action', 'bi:dataset');
  await input('执行权限码').fill('invalid permission');
  await invalid('执行权限码', '执行权限码应由冒号分隔的小写标识组成，最多 160 个字符', 'bi:dataset:read');
  await invalid('受保护表或视图', '请填写 SQL 中受保护的 schema.table 或 schema.view', 'public.sales');
  const all = editor.getByRole('checkbox', { name: 'ALL', exact: true });
  await expect(all).toBeChecked();
  await all.click();
  await expect(all).not.toBeChecked();
  await save.click();
  await expect(all).toBeFocused();
  await expect(editor.getByText('请至少选择一种数据范围')).toBeInViewport();
  await all.click();
  await expect(all).toBeChecked();
  await editor.getByText('新增 Schema 字段').click();
  await invalid('Schema 字段名 2', '输出 Schema 字段名不能为空', 'AMOUNT');
  await invalid('Schema 字段名 2', '输出 Schema 字段名不能重复', 'region', editor.getByText('提交审核 Query'));
  const sensitive = editor.getByRole('checkbox', { name: 'Schema 敏感字段 2' });
  await sensitive.click();
  await expect(sensitive).toBeChecked();
  await editor
    .getByRole('button', { name: /^删\s*除$/ })
    .last()
    .click();
  await expect(input('Schema 字段名 2')).toBeHidden();
  const limit = editor.getByRole('spinbutton', { name: '查询超时秒数' });
  await limit.fill('');
  await save.click();
  await expect(limit).toBeFocused();
  await expect(editor.getByText('请输入有效的查询超时秒数')).toBeInViewport();
  await limit.fill('23');
  await editor.getByText('新增参数', { exact: true }).click();
  const parameter = input('参数 Schema键 4');
  await parameter.fill('type');
  await save.click();
  await expect(parameter).toBeFocused();
  await expect(parameter).toHaveAttribute('aria-invalid', 'true');
  await expect(editor.getByText('配置 key 不能重复', { exact: true })).toBeVisible();
  await parameter.fill('description');
  await input('参数 Schema值 4').fill('报表口径');
  await expect(editor.getByText('配置 key 不能重复', { exact: true })).toBeHidden();
  await editor.getByRole('button', { name: '删除参数 Schema 4' }).click();
  await expect(parameter).toBeHidden();
  await editor.getByRole('radio', { name: '平台授权数据' }).check();
  await expectChoiceTitle(editor, '数据范围', 'radiogroup');
  await expect(input('作用域资源码')).toBeHidden();
  await editor.getByRole('radio', { name: '租户数据' }).check();
  await expect(input('执行权限码')).toHaveValue('bi:dataset:read');
  await expectChoiceTitle(editor, '支持的数据范围', 'group');
  await editor.getByText('取消', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(limit).toHaveValue('23');
  await editor.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(add).toBeFocused();
  await expect(page.locator('main')).not.toContainText('qa_guards');
});

test('连续保存查询，重开并提交最新草稿，审批后工作区和列表保留新版本', async ({ consolePage: page }) => {
  const code = 'qa_revision';
  await page.getByText('新增 Query', { exact: true }).click();
  const editor = page.getByRole('dialog');
  await editor.getByLabel('Query 编码').fill(code);
  await editor
    .getByLabel(/^SQL 编/)
    .fill('SELECT f.amount FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true');
  await editor.getByRole('textbox', { name: '作用域资源码' }).fill('bi:dataset');
  await editor.getByRole('textbox', { name: '受保护表或视图' }).fill('public.sales');
  const pin = editor.getByRole('checkbox', { name: '固定所选数据源的当前配置' });
  await pin.click();
  await expect(pin).toBeChecked();
  const save = editor.getByText('保存草稿', { exact: true });
  await save.click();
  await expect(editor.getByText('打开完整工作区')).toBeVisible();
  await expect(editor.getByLabel('Query 编码')).toBeDisabled();
  const limit = editor.getByRole('spinbutton', { name: '最大行数' });
  await limit.fill('128');
  const sensitive = editor.getByRole('checkbox', { name: 'Schema 敏感字段 1' });
  await sensitive.click();
  await expect(sensitive).toBeChecked();
  await save.click();
  await expect(editor.getByText(/^2 \/ \d+$/)).toBeVisible();
  await expect(editor.getByText('DRAFT', { exact: true })).toBeVisible();
  const version = (await editor.getByText(/^2 \/ \d+$/).innerText()).split(' / ')[1];
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toBeHidden();
  const row = page.locator('tr[data-row-key]').filter({ hasText: code });
  await expect(row).toContainText('未发布');
  await row.getByRole('button', { name: '编辑 ' + code }).click();
  await expect(limit).toHaveValue('128');
  await expect(sensitive).toBeChecked();
  await editor.getByText('提交审核 Query').click();
  await expect(editor.getByText('PENDING_REVIEW', { exact: true })).toBeVisible();
  await expect(editor.getByText('2 / ' + version, { exact: true })).toBeVisible();
  await expect(sensitive).toBeDisabled();
  await editor.getByText('打开完整工作区').click();
  await expect(page).toHaveURL(new RegExp('[?&]version=' + version + '(&|$)'));
  await page.getByRole('menuitem', { name: '参数与输出 Schema' }).click();
  await expect(page.getByRole('spinbutton', { name: '最大行数' })).toBeDisabled();
  await page.getByText('审批发布 Query', { exact: true }).click();
  await expect(page.getByText('PUBLISHED', { exact: true })).toBeVisible();
  await page.getByText('取消', { exact: true }).click();
  await expect(row).toContainText('已发布版本 ID ' + version);
  await row.getByRole('button', { name: '编辑 ' + code }).click();
  await expect(editor.getByText('2 / ' + version, { exact: true })).toBeVisible();
  await expect(limit).toHaveValue('128');
  await expect(sensitive).toBeChecked();
  await expect(limit).toBeEnabled();
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toBeHidden();
});

test('窄屏模板抽屉关闭、复制内容摘要、放弃新版本后回到同一管理按钮', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  const copy = await mockClipboard(page);
  await page.getByRole('tab', { name: '导入导出模板' }).click();
  const manage = page.getByRole('button', { name: '管理模板 orders_import' });
  const drawer = page.getByRole('dialog', { name: '模板管理 orders_import' });
  await manage.click();
  await drawer.getByRole('button', { name: '查看版本 1' }).click();
  await drawer.getByRole('tab', { name: '校验与发布' }).click();
  const digest = (await drawer.getByText(/^revision-/).innerText()).trim();
  await copy(drawer, '复制内容摘要值', digest);
  await drawer.getByRole('button', { name: '关闭模板管理' }).click();
  await expect(manage).toBeFocused();
  await manage.press('Enter');
  await drawer.getByRole('button', { name: '新建版本' }).click();
  await drawer.getByRole('spinbutton', { name: '最大行数' }).fill('12');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(manage).toBeFocused();
  await manage.click();
  await drawer.getByRole('button', { name: '关闭', exact: true }).click();
  await expect(manage).toBeFocused();
});

test('窄屏创建的交换任务详情接管键盘，Esc 关闭后保留不匹配的用途筛选', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 390, height: 810 });
  await page.getByRole('tab', { name: '导入导出任务' }).click();
  const jobs = page.getByRole('region', { name: '导入导出任务' });
  await choose(page, jobs.getByRole('combobox', { name: '交换任务用途' }), '导出');
  const add = jobs.getByRole('button', { name: '新增导入任务' });
  await add.click();
  const create = page.getByRole('dialog', { name: '新增导入任务' });
  await create.getByRole('button', { name: '取消' }).click();
  await expect(add).toBeFocused();
  await add.click();
  await choose(page, create.getByRole('combobox', { name: '已发布模板' }), 'orders_import');
  await create.getByRole('button', { name: '创建交换任务' }).click();
  const detail = page.getByRole('dialog', { name: '交换任务 9104' });
  await expect(detail).toContainText('等待输入');
  await expect(create).toBeHidden();
  const title = detail.getByRole('heading', { name: '交换任务 · 9104' });
  await expect(title).toBeFocused();
  await expect(title).toBeInViewport();
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(jobs.getByRole('button', { name: '刷新任务列表' })).toBeFocused();
  const view = jobs.getByRole('button', { name: '查看交换任务 9104' });
  await expect(view).toHaveCount(0);
  await jobs.getByRole('button', { name: '重置' }).click();
  await expect(view).toBeEnabled();
});

for (const width of [390, 1366]) {
  test(
    '新增交换模板退场不抢走新版本的查询搜索焦点，取消和关闭都回到新增入口 · ' + width,
    async ({ consolePage: page }) => {
      await page.setViewportSize({ width, height: 810 });
      // Allow a fast user to type before the previous modal finishes leaving, even on slower runners.
      await page.addStyleTag({ content: '.ant-modal.ant-zoom-leave { animation-duration: 900ms !important; }' });
      const main = page.locator('main');
      await main.getByRole('tab', { name: '导入导出模板' }).click();
      const add = main.getByRole('region', { name: '导入导出模板' }).getByRole('button', { name: '新增模板' });
      const create = page.getByRole('dialog', { name: '新增交换模板' });
      await add.click();
      await create.getByRole('button', { name: '取消' }).click();
      await expect(create).toBeHidden();
      await expect(add).toBeFocused();
      await add.click();
      await create.getByLabel('模板编码', { exact: true }).fill('quick_export');
      await create.getByText('创建模板').click();
      const drawer = page.getByRole('dialog', { name: '模板管理 quick_export' });
      await drawer.getByText('新建版本').click();
      const picker = drawer.getByRole('combobox', { name: '已发布查询' });
      await picker.press('ArrowDown');
      await picker.fill('sales_daily');
      await expect(create).toBeHidden();
      await expect(picker).toBeFocused({ timeout: 2200 });
      await expect(picker).toHaveValue('sales_daily');
      await expect(picker).toHaveAttribute('aria-expanded', 'true');
      await page.getByRole('option', { name: 'sales_daily_query · 401' }).click();
      await expect(drawer).toContainText('sales_daily_query · 401');
      await drawer.getByRole('button', { name: '关闭模板管理' }).click();
      await page.getByRole('button', { name: '放弃修改', exact: true }).click();
      await expect(drawer).toBeHidden();
      await expect(add).toBeFocused();
      await expect(add).toBeInViewport();
    }
  );
}

test('创建交换任务后立即关闭详情，旧弹窗退场不能从新任务抢回焦点', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '导入导出任务' }).click();
  await page.addStyleTag({ content: '.ant-modal.ant-zoom-leave { animation-duration: 900ms !important; }' });
  const jobs = page.getByRole('region', { name: '导入导出任务' });
  await jobs.getByRole('button', { name: '新增导入任务' }).click();
  const create = page.getByRole('dialog', { name: '新增导入任务' });
  await choose(page, create.getByRole('combobox', { name: '已发布模板' }), 'orders_import');
  await create.getByRole('button', { name: '创建交换任务' }).click();
  const detail = page.getByRole('dialog', { name: '交换任务 9104' });
  await expect(detail.getByRole('heading', { name: '交换任务 · 9104' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(create).toBeHidden();
  await expectReadyButton(jobs.getByRole('button', { name: '查看交换任务 9104' }));
});

test('Query 最大行数和超时按原值校验，修正后草稿回读保留行数和秒数', async ({ consolePage: page }) => {
  await page.getByText('新增 Query', { exact: true }).click();
  const editor = page.getByRole('dialog');
  const save = editor.getByRole('button', { name: /保存草稿/ });
  await editor.getByLabel('Query 编码').fill('limit_review');
  await editor
    .getByLabel(/^SQL 编/)
    .fill('SELECT f.amount FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true');
  await editor.locator('[aria-label="作用域资源码"]').fill('bi:dataset');
  await editor.locator('[aria-label="受保护表或视图"]').fill('public.sales');
  const rows = editor.getByLabel('最大行数');
  const timeout = editor.getByLabel('查询超时秒数');
  for (const [name, value] of [
    ['最大行数', '0'],
    ['最大行数', '2147483648'],
    ['查询超时秒数', '1.5'],
    ['查询超时秒数', '']
  ]) {
    const field = editor.getByLabel(name);
    await field.fill(value);
    await save.click();
    await expect(field).toBeFocused({ timeout: 2500 });
    await expect(field).toHaveValue(value);
    await expect(editor.getByText('请输入有效的' + name)).toBeInViewport();
    await expect(editor.getByText('打开完整工作区')).toHaveCount(0);
    await field.fill(name === '最大行数' ? '2500' : '25');
  }
  await save.click();
  await expect(editor.getByText('打开完整工作区')).toBeVisible();
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toBeHidden();
  await page.getByRole('button', { name: '编辑 limit_review' }).click();
  await expect(rows).toHaveValue('2500');
  await expect(timeout).toHaveValue('25');
});

test('Query 窄屏直接切换参数与输出分区，保存错误返回原字段，修正后草稿保留上限', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 360, height: 820 });
  await page.getByRole('button', { name: '打开查询工作区 sales_daily_query' }).click();
  const menu = page.getByRole('menu', { name: '配置分区' });
  const labels = ['基本配置', 'SQL 与数据安全', '参数与输出 Schema'];
  const section = (name: string) => menu.getByRole('menuitem', { name, exact: true });
  for (const width of [360, 320]) {
    await page.setViewportSize({ width, height: 820 });
    await expectSectionMenu(menu, labels);
  }
  await section('参数与输出 Schema').click();
  const rows = page.getByRole('spinbutton', { name: '最大行数' });
  await expect(rows).toHaveValue('500');
  await rows.fill('0');
  await section('SQL 与数据安全').click();
  await expect(page.getByRole('region', { name: 'SQL 与数据安全' })).toBeVisible();
  const save = page.getByRole('button', { name: /保存草稿/ });
  await save.click();
  await expect(rows).toBeFocused();
  await expect(section('参数与输出 Schema')).toHaveClass(/ant-menu-item-selected/);
  await expect(page.getByText('请输入有效的最大行数')).toBeVisible();
  await rows.fill('128');
  await save.click();
  await expect(page.getByText('DRAFT', { exact: true })).toBeVisible();
  await section('基本配置').click();
  await section('参数与输出 Schema').click();
  await expect(rows).toHaveValue('128');
});
