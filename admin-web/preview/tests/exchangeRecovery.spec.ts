import { expect, type Page } from '@playwright/test';
import { workbook } from '../mocks/workbook';
import { test, openMenu, choose, login, platform, selectMenu, watchVisibleDialog, removeFileOnPhone } from './console';
import { holdRead, interrupt } from './mockTransport';

async function desk(page: Page) {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  const tab = (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const jobs = main.getByRole('region', { name: '导入导出任务' });
  const rows = jobs.locator('tr[data-row-key]');
  const dialog = page.getByRole('dialog').last();
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  const act = (name: string) => jobs.getByRole('button', { name, exact: true });
  const pick = async (use: '导出' | '导入') => {
    await act('新增' + use + '任务').click();
    await choose(
      page,
      dialog.getByRole('combobox', { name: '已发布模板' }),
      use === '导出' ? 'sales_export' : 'orders_import'
    );
  };
  await tab('导入导出任务');
  await expect(rows.first()).toBeVisible();
  return { jobs, rows, dialog, button, act, pick, tab, main };
}

test('创建导出任务响应丢失，收起核对后恢复原 CSV 和地区，重试打开同一任务', async ({ consolePage: page }) => {
  const { jobs, rows, dialog, button, act, pick } = await desk(page);
  await pick('导出');
  const format = dialog.getByRole('combobox', { name: '输出格式' });
  await choose(page, format, 'CSV');
  await button('新增参数').click();
  await dialog.getByLabel('导出参数键 1').fill('region');
  const region = dialog.getByLabel('导出参数值 1');
  await region.fill('华南');
  await interrupt(page, /\/data-exchange\/export-jobs$/, 'response');
  await button('创建交换任务').click();
  await expect(dialog).toContainText('尚未确认任务受理结果');
  await expect(region).not.toBeEditable();
  await expect(format).toBeDisabled();
  await button('收起并核对任务').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toHaveCount(3);
  await expect(rows.first()).toContainText('9104');
  await expect(act('新增导入任务')).toBeDisabled();
  await expect(act('返回待核对请求')).toBeFocused();
  await act('已核对任务').click();
  await button('保留请求').click();
  await expect(act('已核对任务')).toBeFocused();
  await act('返回待核对请求').click();
  await expect(dialog).toContainText('CSV');
  await expect(region).toHaveValue('华南');
  const verifyRetry = await watchVisibleDialog(dialog);
  await button('重试同一请求').click();
  await expect(dialog).toHaveAccessibleName('交换任务 9104');
  await expect(dialog).toContainText('已导出');
  await expect(page.getByRole('dialog', { name: '新增导出任务' })).toBeHidden();
  await expect(dialog.getByRole('heading', { name: '交换任务 · 9104' })).toBeFocused();
  await verifyRetry();
  const download = page.waitForEvent('download');
  await button('下载导出结果').click();
  expect((await download).suggestedFilename()).toMatch(/\.csv$/);
  await button('关闭任务详情').click();
  await expect(dialog).toBeHidden();
  await expect(jobs).not.toContainText('尚未确认任务受理结果');
  await expect(act('查看交换任务 9104')).toBeFocused();
  await expect(rows).toHaveCount(3);
  await jobs.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(4);
  await expect(rows.filter({ hasText: '9104' })).toHaveCount(1);
});

test('未送达的导入请求可收起，核对后清除待处理记录再正常创建', async ({ consolePage: page }) => {
  const { jobs, rows, dialog, button, act, pick } = await desk(page);
  await pick('导入');
  await interrupt(page, /\/data-exchange\/import-jobs$/, 'send');
  await button('创建交换任务').click();
  await button('收起并核对任务').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText('9101');
  await act('已核对任务').click();
  await button('已核对，清除记录').click();
  await expect(dialog).toBeHidden();
  await expect(jobs).not.toContainText('尚未确认任务受理结果');
  await expect(act('刷新任务列表')).toBeFocused();
  await pick('导入');
  await button('创建交换任务').click();
  await expect(dialog).toHaveAccessibleName('交换任务 9104');
  await expect(button('选择导入源文件')).toBeEnabled();
  await button('关闭任务详情').click();
  await expect(rows).toHaveCount(2);
});

test('交换任务第二页刷新失败可按页重试，详情读取失败可重载，关闭回到原行', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { jobs, rows, dialog, button, act } = await desk(page);
  await expect(rows).toHaveCount(20);
  await jobs.locator('.ant-pagination-item-2').click();
  await expect(rows).toHaveCount(2);
  await interrupt(page, /\/data-exchange\/jobs$/, 'send', 'GET');
  await act('刷新任务列表').click();
  await expect(rows).toHaveCount(0);
  await expect(jobs).not.toContainText('暂无数据');
  await expect(jobs.getByRole('button', { name: '清除筛选' })).toHaveCount(0);
  await act('重试加载').press('Enter');
  await expect(jobs).toBeFocused();
  await expect(rows).toHaveCount(2);
  await interrupt(page, /\/data-exchange\/jobs\/9102$/, 'send', 'GET');
  await act('查看交换任务 9102').click();
  await button('重试加载').click();
  await expect(dialog).toContainText('已导出');
  await button('关闭任务详情').click();
  await expect(dialog).toBeHidden();
  await expect(act('查看交换任务 9102')).toBeFocused();
  await expect(rows).toHaveCount(2);
  await choose(page, jobs.getByRole('combobox', { name: '交换任务状态' }), '执行失败');
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText('9103');
});

test('选择文件错误只提示修正，重新选择后清除，上传中断保留原文件可重试', async ({ consolePage: page }) => {
  const { act, button, dialog } = await desk(page);
  await act('查看交换任务 9101').click();
  const pick = async (name: string) => {
    const chooser = page.waitForEvent('filechooser');
    await button('选择导入源文件').click();
    await (
      await chooser
    ).setFiles({
      name,
      mimeType: 'application/octet-stream',
      buffer: Buffer.from(
        await workbook([
          {
            title: '订单',
            rows: [
              ['订单号', '数量'],
              ['A-101', 2]
            ]
          }
        ]).arrayBuffer()
      )
    });
  };
  await pick('应拒绝.csv');
  await expect(dialog).toContainText('请选择 .xlsx 工作簿');
  await expect(button('重试加载')).toHaveCount(0);
  await expect(button('上传导入源文件')).toBeDisabled();
  await pick('订单.xlsx');
  await expect(dialog).toContainText('订单.xlsx');
  await expect(dialog).not.toContainText('请选择 .xlsx 工作簿');
  await interrupt(page, /\/data-exchange\/import-jobs\/9101\/source$/, 'send');
  await button('上传导入源文件').click();
  await expect(dialog).toContainText('网络异常');
  await expect(dialog).toContainText('订单.xlsx');
  await expect(button('重试加载')).toHaveCount(0);
  await button('上传导入源文件').click();
  await expect(dialog).toContainText('源文件已上传');
  await expect(dialog).not.toContainText('网络异常');
  await expect(button('开始校验')).toBeEnabled();
});

test('下载导出结果中断后重试成功，原失败信息消失', async ({ consolePage: page }) => {
  const { act, button, dialog } = await desk(page);
  await act('查看交换任务 9102').click();
  await interrupt(page, /\/files\/[^/]+\/access-urls$/, 'send');
  await button('下载导出结果').click();
  await expect(dialog).toContainText('网络异常');
  const download = page.waitForEvent('download');
  await button('下载导出结果').click();
  expect((await download).suggestedFilename()).toMatch(/\.xlsx$/);
  await expect(dialog).not.toContainText('网络异常');
  await expect(button('重试加载')).toHaveCount(0);
});

test('移除未上传工作簿后恢复无改动状态，再次关闭不用放弃修改', async ({ consolePage: page }) => {
  const { act, button, dialog } = await desk(page);
  const open = act('查看交换任务 9101');
  await open.click();
  const file = dialog.locator('input[type=file]');
  await file.setInputFiles({
    name: '应移除.xlsx',
    mimeType: 'application/octet-stream',
    buffer: Buffer.from(await workbook([{ title: '订单', rows: [['订单号', '数量']] }]).arrayBuffer())
  });
  await expect(button('开始校验')).toBeDisabled();
  await button('关闭任务详情').click();
  await button('继续编辑').click();
  await removeFileOnPhone(dialog, button('选择导入源文件'));
  await expect(button('上传导入源文件')).toBeDisabled();
  await expect(button('开始校验')).toBeEnabled();
  await button('关闭任务详情').click();
  await expect(dialog).toBeHidden();
  await expect(open).toBeFocused();
});

test('已发布模板首次加载失败后在下拉框重试，清空无结果的搜索恢复原目录', async ({ consolePage: page }) => {
  const { act, dialog, button } = await desk(page);
  await interrupt(page, /\/data-exchange\/templates$/, 'send', 'GET');
  await act('新增导入任务').click();
  const picker = dialog.getByRole('combobox', { name: '已发布模板' });
  await picker.press('ArrowDown');
  await page.getByRole('button', { name: '重试', exact: true }).click({ timeout: 3000 });
  const choice = page.getByRole('option', { name: 'orders_import', exact: true });
  await expect(choice).toBeVisible();
  await picker.fill('no_such_template');
  await expect(page.getByText('本页暂无可用模板，可搜索或加载更多')).toBeVisible();
  await expect(choice).toBeHidden();
  await picker.clear();
  await choice.click();
  await button('创建交换任务').click();
  await expect(dialog).toHaveAccessibleName(/交换任务 \d+/);
  await expect(button('选择导入源文件')).toBeEnabled();
});

test('新建模板版本的查询选择失败后可用 PageDown 重试，清除筛选后不丢选中项', async ({ consolePage: page }) => {
  const { tab, main } = await desk(page);
  await tab('导入导出模板');
  await main.getByRole('region', { name: '导入导出模板' }).getByText('新增模板').click();
  const create = page.getByRole('dialog', { name: '新增交换模板' });
  await create.getByLabel('模板编码', { exact: true }).fill('recovery_export');
  await create.getByText('创建模板').click();
  const drawer = page.getByRole('dialog', { name: '模板管理 recovery_export' });
  await interrupt(page, /\/data-exchange\/queries$/, 'send', 'GET');
  await drawer.getByText('新建版本').click();
  const picker = drawer.getByRole('combobox', { name: '已发布查询' });
  await picker.press('ArrowDown');
  await expect(page.getByText('可按 PageDown 重试')).toBeVisible({ timeout: 3000 });
  await picker.press('PageDown');
  await expect(page.getByRole('option', { name: 'sales_daily_query · 401' })).toBeVisible();
  await picker.fill('sales_region');
  await expect(page.getByRole('option', { name: 'sales_daily_query · 401' })).toBeHidden();
  await page.getByRole('option', { name: /sales_region_query ·/ }).click();
  await picker.press('ArrowDown');
  await expect(page.getByRole('option', { name: 'sales_daily_query · 401' })).toBeVisible();
  await picker.press('Escape');
  await expect(drawer).toContainText('sales_region_query');
  await drawer.getByText('创建版本草稿', { exact: true }).click();
  await expect(drawer.getByText('保存模板配置', { exact: true })).toBeVisible();
});

test('新建查询搜索数据源时排除旧的默认选项，搜索失败重试后可以重新选择', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await page.getByText('新增 Query', { exact: true }).click();
  const editor = page.getByRole('dialog');
  const picker = editor.getByRole('combobox', { name: 'Data Source', exact: true });
  await picker.press('ArrowDown');
  const source = (await selectMenu(page, picker)).getByTitle('current / Published 601');
  await expect(source).toBeVisible();
  await picker.fill('unknown_source');
  await expect(page.getByText('暂无可用数据源')).toBeVisible({ timeout: 3000 });
  await interrupt(page, /\/data-exchange\/data-sources$/, 'send', 'GET');
  await picker.fill('current');
  await page.getByRole('button', { name: '重试', exact: true }).click();
  await page.getByRole('option', { name: 'current / Published 601' }).click();
  await expect(picker).toHaveAttribute('aria-expanded', 'false');
  await expect(editor).toContainText('current / Published 601');
});

test('研发租户加载第二页模板中断后仍保留第一页，重试选择末页模板并恢复未确认任务', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { act, dialog, button } = await desk(page);
  await act('新增导出任务').click();
  const picker = dialog.getByRole('combobox', { name: '已发布模板' });
  await picker.press('ArrowDown');
  const first = page.getByRole('option', { name: 'sales_export', exact: true });
  await expect(first).toBeVisible();
  await interrupt(page, /\/data-exchange\/templates$/, 'send', 'GET');
  const more = page.getByText('加载更多模板', { exact: true });
  await more.click();
  await expect(first).toBeVisible();
  await page.getByRole('button', { name: '重试', exact: true }).click();
  await expect(more).toBeHidden();
  await expect(first).toHaveCount(1);
  await page.getByRole('option', { name: 'sales_2025_01', exact: true }).click();
  await interrupt(page, /\/data-exchange\/export-jobs$/, 'send');
  await button('创建交换任务').click();
  await button('收起并核对任务').click();
  await expect(dialog).toBeHidden();
  await act('已核对任务').click();
  await button('保留请求').click();
  await act('返回待核对请求').click();
  await expect(picker).toBeDisabled();
  await expect(dialog).toContainText('sales_2025_01');
  await button('重试同一请求').click();
  await expect(dialog).toHaveAccessibleName(/交换任务 \d+/);
  await expect(dialog).toContainText('已导出');
});

for (const phase of ['grant', 'approval'] as const) {
  test(
    '审批发布' + (phase === 'grant' ? '后授权中断，可在已发布行单独重试授权' : '回执中断，重新核对发布版本再授权'),
    async ({ consolePage: page }) => {
      await openMenu(page, '/platform/bi/data-exchange');
      await page.getByRole('tab', { name: '数据源管理' }).click();
      const main = page.locator('main');
      await main.getByText('创建默认数据源并提交审核').click();
      const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'CURRENT_APP_DB' });
      const approve = row.getByRole('button', { name: '审批发布首版 CURRENT_APP_DB' });
      await expect(approve).toBeEnabled();
      if (phase === 'grant')
        await interrupt(page, /\/data-exchange\/data-sources\/\d+\/grants\/current-tenant$/, 'send');
      else await interrupt(page, /\/data-exchange\/data-source-versions\/\d+\/approve$/, 'response');
      await approve.click();
      await expect(row).toContainText('已发布版本');
      await expect(approve).toHaveCount(0);
      if (phase === 'grant') {
        const warning = row.getByRole('alert');
        await expect(warning).toContainText('已审批发布，当前租户授权未确认');
        await expect(warning).toBeFocused();
        await row.getByRole('button', { name: '授权当前租户 CURRENT_APP_DB' }).click();
        await expect(warning).toBeHidden();
      }
      const status = row
        .getByRole('status')
        .filter({ hasText: phase === 'grant' ? '数据源已授权当前租户' : '当前租户已获授权' });
      await expect(status).toBeFocused();
      await row.getByRole('button', { name: '查看详情 CURRENT_APP_DB' }).click();
      const drawer = page.getByRole('dialog', { name: 'Data Source 详情' });
      await expect(drawer).toContainText('已发布');
      await drawer.getByText('测试当前发布版本连接').click();
      await expect(drawer.getByRole('status').filter({ hasText: '演示连接测试通过' })).toBeFocused();
      await drawer.getByRole('button', { name: '关闭', exact: true }).last().click();
      await expect(row.getByRole('button', { name: '查看详情 CURRENT_APP_DB' })).toBeFocused();
      await expect(main).not.toContainText('演示连接测试通过');
    }
  );
}

for (const phase of ['send', 'response'] as const) {
  test(
    '查询送审和审批' + (phase === 'send' ? '发送失败时重试原草稿' : '回执丢失时按原版本核对结果'),
    async ({ consolePage: page }) => {
      await openMenu(page, '/platform/bi/data-exchange');
      const code = 'qa_receipt_' + phase;
      await page.getByText('新增 Query', { exact: true }).click();
      const editor = page.getByRole('dialog');
      await editor.getByLabel('Query 编码').fill(code);
      await editor.getByRole('radio', { name: '平台授权数据' }).click();
      await editor.getByLabel(/^SQL 编/).fill('SELECT amount FROM public.sales');
      const submit = editor.getByText('提交审核 Query', { exact: true });
      const approve = editor.getByText('审批发布 Query', { exact: true });
      const warning = editor.getByRole('alert').filter({ hasText: '未完成' });
      const version = editor.getByText(/^1 \/ \d+$/);
      await interrupt(page, /\/data-exchange\/query-versions\/\d+\/submit$/, phase);
      await submit.click();
      if (phase === 'send') {
        await expect(warning).toContainText('送审未完成');
        await expect(warning).toBeInViewport();
        await expect(editor.getByText('DRAFT', { exact: true })).toBeVisible();
        await expect(editor.getByLabel(/^SQL 编/)).toHaveValue('SELECT amount FROM public.sales');
        await submit.click();
      }
      await expect(approve).toBeEnabled();
      await expect(warning).toBeHidden();
      await expect(editor.getByText('PENDING_REVIEW', { exact: true })).toBeVisible();
      await expect(editor.getByLabel(/^SQL 编/)).toBeDisabled();
      const id = (await version.innerText()).split(' / ')[1];
      await interrupt(page, /\/data-exchange\/query-versions\/\d+\/approve$/, phase);
      await approve.click();
      if (phase === 'send') {
        await expect(warning).toContainText('审批未完成');
        await expect(warning).toBeInViewport();
        await expect(approve).toBeEnabled();
        await approve.click();
      }
      await expect(editor).toBeHidden();
      const row = page.locator('tr[data-row-key]').filter({ hasText: code });
      await expect(row).toContainText('已发布版本 ID ' + id);
      await expect(page.getByText('Query 已发布，可在 Dataset 中选择')).toBeHidden();
      await row.getByRole('button', { name: '编辑 ' + code }).click();
      await expect(editor.getByText('PUBLISHED', { exact: true })).toBeVisible();
      await expect(version).toHaveText('1 / ' + id);
      await expect(editor.getByRole('radio', { name: '平台授权数据' })).toBeChecked();
      await expect(editor.getByRole('textbox', { name: '作用域资源码' })).toBeHidden();
      await editor.getByText('取消', { exact: true }).click();
    }
  );
}

test('导入处理器加载失败后原地重试，模板用途和超时配置不丢失', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await page.getByRole('tab', { name: '导入导出模板' }).click();
  await page.getByText('新增模板', { exact: true }).click();
  const create = page.getByRole('dialog', { name: '新增交换模板' });
  await create.getByLabel('模板编码', { exact: true }).fill('qa_handler');
  await choose(page, create.getByRole('combobox', { name: '模板用途' }), '导入');
  await interrupt(page, /\/data-exchange\/import-handlers$/, 'send', 'GET');
  await create.getByText('创建模板').click();
  const drawer = page.getByRole('dialog', { name: '模板管理 qa_handler' });
  await drawer.getByText('新建版本', { exact: true }).click();
  const save = drawer.getByRole('button', { name: '创建版本草稿' });
  const timeout = drawer.getByRole('spinbutton', { name: '超时秒数' });
  await timeout.fill('34');
  await expect(save).toBeDisabled();
  await expect(drawer).not.toContainText('当前服务未注册导入处理器');
  await drawer.getByRole('button', { name: '重试加载导入处理器' }).click();
  await expect(drawer.getByRole('combobox', { name: '导入处理器' })).toBeEnabled();
  await expect(save).toBeEnabled();
  await expect(timeout).toHaveValue('34');
  await expect(drawer).not.toContainText('网络异常');
  await expect(drawer).toContainText('严格模板导入');
  await expect(drawer).toContainText('全部成功后提交');
  await expect(drawer).toContainText('校验后人工确认');
  await drawer.getByText('关闭模板管理', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(drawer).toBeHidden();
  await expect(page.getByRole('button', { name: '新增模板' })).toBeFocused();
});

test('模板新版本在放弃后重置处理方式和限制，空值或越界逐项提示，不生成草稿', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await page.getByRole('tab', { name: '导入导出模板' }).click();
  await page.getByRole('button', { name: '管理模板 orders_import' }).click();
  const drawer = page.getByRole('dialog', { name: '模板管理 orders_import' });
  const add = drawer.getByRole('button', { name: '新建版本' });
  await add.click();
  const max = drawer.getByRole('spinbutton', { name: '最大行数' });
  const limit = drawer.getByRole('spinbutton', { name: '超时秒数' });
  const save = drawer.getByRole('button', { name: '创建版本草稿' });
  const back = drawer.getByRole('button', { name: '返回版本列表' });
  await choose(page, drawer.getByRole('combobox', { name: '提交模式' }), '允许部分提交');
  await choose(page, drawer.getByRole('combobox', { name: '执行模式' }), '校验通过自动执行');
  await max.fill('123');
  await limit.fill('31');
  await back.click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(max).toHaveValue('123');
  await expect(limit).toHaveValue('31');
  await expect(drawer).toContainText('校验通过自动执行');
  await back.click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(add).toBeFocused();
  await add.click();
  await expect(max).toHaveValue('1000');
  await expect(limit).toHaveValue('60');
  await expect(drawer).toContainText('全部成功后提交');
  await expect(drawer).toContainText('校验后人工确认');
  await max.fill('');
  await save.click();
  await expect(max).toBeFocused();
  await expect(max).toHaveAttribute('aria-invalid', 'true');
  await max.fill('300');
  await limit.fill('2147483648');
  await save.click();
  await expect(limit).toBeFocused();
  await expect(limit).toHaveAttribute('aria-invalid', 'true');
  await limit.fill('60');
  await expect(limit).not.toHaveAttribute('aria-invalid', 'true');
  await back.click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(drawer.getByText('查看版本 2')).toBeHidden();
});

test('打开旧的查询链接只修正当前页签的越界页，切到数据源后恢复第一页且保留模板筛选', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  const query = main.getByRole('region', { name: 'Query', exact: true });
  await expect(query.getByText('sales_daily_query', { exact: true })).toBeVisible();
  await page.goto(
    '/preview/prototype-hub.html#/platform/bi/data-exchange?tab=queries&queryPage=9&sourcePage=7&templateKeyword=orders'
  );
  await expect(main.getByRole('tab', { name: '查询指标管理' })).toHaveAttribute('aria-selected', 'true');
  await expect(query.getByText('profit_monthly_query', { exact: true })).toBeVisible();
  await expect(page).toHaveURL(/queryPage=2&sourcePage=7&templateKeyword=orders/);
  await main.getByRole('tab', { name: '数据源管理' }).click();
  const source = main.getByRole('region', { name: 'Data Source' });
  await expect(source.getByText('analytics', { exact: true })).toBeVisible();
  await expect(page).toHaveURL(/queryPage=2&sourcePage=1&templateKeyword=orders/);
  await main.getByRole('tab', { name: '导入导出模板' }).click();
  await expect(main.getByRole('searchbox', { name: '模板编码筛选' })).toHaveValue('orders');
  await main.getByRole('tab', { name: '查询指标管理' }).click();
  await expect(query.getByText('profit_monthly_query', { exact: true })).toBeVisible();
  await query.getByTitle('1', { exact: true }).click();
  await expect(query.getByText('sales_daily_query', { exact: true })).toBeVisible();
  await expect(page).toHaveURL(/queryPage=1&sourcePage=1&templateKeyword=orders/);
});

for (const width of [1440, 320]) {
  test('查询指标管理键盘翻页等待新记录再回焦，不抢走主动移开的焦点 · ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 640 });
    await openMenu(page, '/platform/bi/data-exchange', width < 768 ? 'drawerSearch' : 'tree');
    const main = page.locator('main');
    const query = main.getByRole('region', { name: 'Query', exact: true });
    const table = query.locator('.responsive-table');
    const rows = table.locator('tr[data-row-key]');
    const first = query.getByText('sales_daily_query', { exact: true });
    const last = query.getByText('profit_monthly_query', { exact: true });
    const next = table.locator('.ant-pagination-next');
    const active = table.locator('.ant-pagination-item-active');
    const endpoint = /\/data-exchange\/queries\/management$/;
    await expect(first).toBeVisible();
    const finish = await holdRead(page, endpoint);
    await next.press('Enter');
    await expect(rows).toHaveCount(0);
    await expect(table).toBeFocused({ timeout: 2000 });
    await finish();
    await expect(last).toBeVisible();
    await expect(page).toHaveURL(/queryPage=2/);
    await expect(active).toHaveText('2');
    await expect(active).toBeFocused();
    await expect(active).toBeInViewport({ ratio: 1 });
    await table.locator('.ant-pagination-prev').press('Enter');
    await expect(first).toBeVisible();
    await expect(page).toHaveURL(/queryPage=1/);
    await expect(active).toHaveText('1');
    await expect(active).toBeFocused();
    await expect(active).toBeInViewport({ ratio: 1 });
    const resume = await holdRead(page, endpoint);
    await next.press('Enter');
    await expect(rows).toHaveCount(0);
    const tab = main.getByRole('tab', { name: '查询指标管理' });
    await tab.focus();
    await resume();
    await expect(last).toBeVisible();
    await expect(tab).toBeFocused();
  });
}

for (const [tabName, region, url] of [
  ['查询指标管理', 'Query', /\/data-exchange\/queries\/management$/],
  ['导入导出模板', '导入导出模板', /\/data-exchange\/templates$/],
  ['导入导出任务', '导入导出任务', /\/data-exchange\/jobs$/]
] as const) {
  test(tabName + '键盘翻页失败可直接重试，切到页签后不抢回焦点', async ({ entryPage: page }) => {
    await login(page, '研发租户');
    await platform(page);
    await page.setViewportSize({ width: 320, height: 640 });
    await openMenu(page, '/platform/bi/data-exchange', 'drawerSearch');
    const tab = page.getByRole('tab', { name: tabName, exact: true });
    await tab.click();
    const list = page.getByRole('region', { name: region, exact: true });
    const rows = list.locator('tr[data-row-key]');
    const retry = list.getByRole('button', { name: /^重试加载/ });
    await expect(rows).toHaveCount(20);
    await interrupt(page, url, 'send', 'GET');
    await list.locator('.ant-pagination-next').press('Enter');
    await expect(retry).toBeFocused({ timeout: 2400 });
    await expect(retry).toBeInViewport({ ratio: 1 });
    await expect(rows).toHaveCount(0);
    await retry.press('Enter');
    await expect(list).toBeFocused();
    await expect(rows.first()).toBeVisible();
    await expect(list.locator('.ant-pagination-item-active')).toHaveText('2');
    await interrupt(page, url, 'send', 'GET');
    const release = await holdRead(page, url);
    await list.locator('.ant-pagination-prev').press('Enter');
    await expect(rows).toHaveCount(0);
    await tab.focus();
    await release();
    await expect(retry).toBeVisible();
    await expect(tab).toBeFocused();
    await retry.click();
    await expect(rows).toHaveCount(20);
    await expect(list.locator('.ant-pagination-item-active')).toHaveText('1');
  });
}

for (const width of [1440, 320]) {
  test('查询完整工作区返回时回到原行，第二页编辑入口和浏览器后退可区分 · ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 640 });
    await openMenu(page, '/platform/bi/data-exchange', width < 768 ? 'drawerSearch' : 'tree');
    const main = page.locator('main');
    const button = (name: string) => main.getByRole('button', { name, exact: true });
    const direct = button('打开查询工作区 collection_daily_query');
    await direct.click();
    await expect(main.getByLabel('Query 编码', { exact: true })).toHaveValue('collection_daily_query');
    await button('返回数据接入').click();
    await expect(direct).toBeFocused({ timeout: 2800 });
    await expect(direct).toBeInViewport();
    await main.locator('.ant-pagination-next:visible').click();
    const edit = button('编辑 profit_monthly_query');
    await edit.click();
    await page.getByRole('dialog').getByRole('button', { name: '打开完整工作区' }).click();
    await expect(main.getByLabel('Query 编码', { exact: true })).toHaveValue('profit_monthly_query');
    await page.goBack();
    await expect(edit).toBeFocused({ timeout: 2800 });
    await expect(edit).toBeInViewport();
    await expect(main.locator('.ant-pagination-item-active:visible')).toHaveText('2');
  });
}

test('数据源完整工作区区分直接、编辑和详情入口，关闭后回到对应按钮', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '数据源管理' }).click();
  const source = main.locator('tr[data-row-key]:visible').filter({ hasText: 'current' }).first();
  for (const action of ['打开工作区', '编辑配置 current', '查看详情 current']) {
    const opener = source.getByRole('button', { name: action, exact: true });
    await opener.click();
    if (action !== '打开工作区') await page.getByRole('dialog').getByRole('button', { name: '打开完整工作区' }).click();
    await expect(main.getByRole('button', { name: '配置新版本' })).toBeVisible();
    await main.getByRole('button', { name: '返回数据接入' }).click();
    await expect(opener).toBeFocused({ timeout: 2800 });
    await expect(opener).toBeInViewport();
  }
});

test('模板完整工作区选定具体版本后返回，保留筛选并聚焦管理按钮', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '导入导出模板' }).click();
  const search = main.getByLabel('模板编码筛选');
  await search.fill('orders');
  await search.press('Enter');
  const manage = main.getByRole('button', { name: '管理模板 orders_import' });
  await manage.click();
  await page.getByRole('dialog').getByRole('button', { name: '打开完整工作区' }).click();
  await main.getByRole('button', { name: '查看版本 1' }).click();
  await expect(page).toHaveURL(/[?&]version=\d+/);
  await main.getByRole('button', { name: '返回数据接入' }).click();
  await expect(search).toHaveValue('orders');
  await expect(manage).toBeFocused({ timeout: 2800 });
  await expect(manage).toBeInViewport();
});

test('完整工作区返回慢列表，不能从用户正在操作的页签抢走焦点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  const direct = main.getByRole('button', { name: '打开查询工作区 sales_daily_query' });
  await direct.click();
  await expect(main.getByLabel('Query 编码', { exact: true })).toHaveValue('sales_daily_query');
  const finish = await holdRead(page, /\/data-exchange\/queries\/management$/);
  await main.getByRole('button', { name: '返回数据接入' }).click();
  const tab = main.getByRole('tab', { name: '查询指标管理' });
  await tab.focus();
  await expect(direct).toHaveCount(0);
  await finish();
  await expect(direct).toBeVisible();
  await expect(tab).toBeFocused();
});

test('第二页编辑 Query 的步进按钮和嵌套参数可操作，放弃后回到原行并恢复原值', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  await main.locator('.ant-pagination-next:visible').click();
  const edit = main.getByRole('button', { name: '编辑 profit_monthly_query', exact: true });
  await edit.click();
  const editor = page.getByRole('dialog').filter({ hasText: '参数 Schema' });
  const spin = (name: string) => editor.getByRole('spinbutton', { name });
  for (const [name, initial] of [['最大行数', 500], ['查询超时秒数', 15]] as const) {
    const field = spin(name);
    const stepper = editor.locator('.ant-input-number').filter({ has: page.getByRole('spinbutton', { name }) });
    await expect(field).toHaveValue(String(initial));
    await field.hover();
    await stepper.getByRole('button', { name: 'Increase Value' }).click();
    await expect(field).toHaveValue(String(initial + 1));
    await stepper.getByRole('button', { name: 'Decrease Value' }).click();
    await expect(field).toHaveValue(String(initial));
  }
  const remove = (row: string) => editor.getByRole('button', { name: '删除参数 Schema ' + row, exact: true });
  const add = editor.getByRole('button', { name: '新增数组项 3', exact: true });
  await add.click();
  await expect(remove('3.1')).toBeVisible();
  for (const row of ['3', '2', '1']) {
    await remove(row).click();
    await expect(remove(row)).toBeHidden();
  }
  const cancel = editor.getByText('取消', { exact: true });
  await cancel.click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(remove('1')).toBeHidden();
  await cancel.click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(edit).toBeFocused();
  await expect(main.locator('.ant-pagination-item-active:visible')).toHaveText('2');
  await edit.click();
  await expect(spin('最大行数')).toHaveValue('500');
  await expect(spin('查询超时秒数')).toHaveValue('15');
  for (const row of ['1', '2', '3']) await expect(remove(row)).toBeVisible();
  await expect(remove('3.1')).toBeHidden();
  await cancel.click();
  await expect(edit).toBeFocused();
});
