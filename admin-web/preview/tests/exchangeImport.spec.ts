import { holdRead, interrupt } from './mockTransport';
import { configureSheet } from './exchangeTemplate';
import { readFile } from 'node:fs/promises';
import { strFromU8, unzipSync } from 'fflate';
import { expect, type Locator, type Page } from '@playwright/test';
import { test, choose, login, openMenu, platform, switchTenant } from './console';
import { csvFile, workbook } from '../mocks/workbook';

const tab = (page: Page, name: string) => page.getByRole('tab', { name, exact: true }).click();

async function openTemplate(page: Page) {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出模板');
  await page.getByRole('button', { name: '管理模板 orders_import' }).click();
  return page.getByRole('dialog', { name: '模板管理 orders_import' });
}

async function download(page: Page, drawer: Locator, label: string, name: string) {
  const pending = page.waitForEvent('download');
  await drawer.getByText(label, { exact: true }).click();
  const file = await pending;
  expect(file.suggestedFilename()).toBe(name);
  return readFile((await file.path())!);
}

async function upload(drawer: Locator, buffer: Buffer, template = false) {
  await drawer.locator('input[type=file]').setInputFiles({
    name: 'orders.xlsx',
    mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    buffer
  });
  await drawer.getByText(template ? '上传并封存工作簿' : '上传导入源文件', { exact: true }).click();
}

test('下载当前发布的严格模板，上传后关闭重开，校验通过仍需确认，取消后再提交', async ({ consolePage: page }) => {
  const template = await openTemplate(page);
  await template.getByText('查看版本 1').click();
  await template.getByText('校验与发布').click();
  const file = await download(page, template, '下载模板工作簿', 'orders_import-v1.xlsx');
  const archive = unzipSync(file);
  expect(strFromU8(archive['xl/workbook.xml'])).toContain('veryHidden');
  expect(strFromU8(archive['xl/worksheets/sheet1.xml'])).toContain('订单号');
  await template.getByText('关闭模板管理').click();
  await expect(template).toBeHidden();
  await tab(page, '导入导出任务');
  const open = page.getByRole('button', { name: '查看交换任务 9101' });
  await open.click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9101' });
  await drawer.getByText('开始校验', { exact: true }).click();
  await expect(drawer).toContainText('请先上传');
  await upload(drawer, file);
  await expect(drawer).toContainText('源文件已上传');
  await drawer.getByText('关闭任务详情').click();
  await expect(drawer).toBeHidden();
  await open.click();
  await drawer.getByText('开始校验', { exact: true }).click();
  await expect(drawer).toContainText('validate:rows');
  await expect(drawer).toContainText('validRows: 1');
  const submit = drawer.getByText('确认执行导入', { exact: true });
  await submit.click();
  const confirm = page.getByRole('dialog', { name: '确认执行导入？' });
  await confirm.getByRole('button', { name: /取\s*消/ }).click();
  await expect(submit).toBeEnabled();
  await submit.click();
  await confirm.getByText('确认导入').click();
  await expect(drawer).toContainText('已导入');
  await expect(drawer.getByRole('heading', { name: '交换任务 · 9101' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(open).toBeFocused();
  await open.press('Enter');
  await expect(drawer).toContainText('await:confirmation');
  await expect(drawer).toContainText('mode: USER_CONFIRMED');
  await expect(drawer).not.toContainText('apply:batch:');
  await expect(submit).toHaveCount(0);
  await expect(drawer.getByText('下载错误报告')).toHaveCount(0);
});

test('导入表头不符时，任务已完成但校验未通过，可在重开详情后下载错误报告', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出任务');
  const open = page.getByRole('button', { name: '查看交换任务 9101' });
  await open.click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9101' });
  const file = workbook([
    {
      title: 'Sheet1',
      rows: [
        ['数量', '订单号'],
        [4, 'demo']
      ]
    }
  ]);
  await upload(drawer, Buffer.from(await file.arrayBuffer()));
  await drawer.getByText('开始校验', { exact: true }).click();
  await expect(drawer).toContainText('校验未通过');
  await expect(drawer).toContainText('已完成');
  await expect(drawer).toContainText('业务数据未提交');
  await expect(drawer).toContainText('errorCount: 1');
  await expect(drawer.getByText('确认执行导入')).toHaveCount(0);
  await expect(drawer.getByText('取消任务')).toHaveCount(0);
  await drawer.getByText('关闭任务详情').click();
  await expect(drawer).toBeHidden();
  const jobs = page.getByRole('region', { name: '导入导出任务' });
  await choose(page, jobs.getByRole('combobox', { name: '交换任务状态' }), '已完成');
  await expect(jobs.locator('tr[data-row-key="9101"]')).toContainText('校验未通过');
  await open.click();
  const bytes = await download(page, drawer, '下载错误报告', 'import-errors-9101.xlsx');
  const xml = strFromU8(unzipSync(bytes)['xl/worksheets/sheet1.xml']);
  for (const value of ['rowNumber', 'columnName', 'errorCode', 'message', 'EXCHANGE_SPREADSHEET_HEADER_MISMATCH'])
    expect(xml).toContain(value);
});

test('研发租户的交换任务翻页后筛选超时，重试后移出筛选并可回查文件', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出任务');
  const jobs = page.getByRole('region', { name: '导入导出任务' });
  const rows = jobs.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await jobs.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(2);
  await expect(jobs.getByRole('button', { name: '查看交换任务 9101' })).toBeVisible();
  await choose(page, jobs.getByRole('combobox', { name: '交换任务状态' }), '已超时');
  await expect(rows).toHaveCount(1);
  const open = jobs.getByRole('button', { name: '查看交换任务 9104' });
  await open.click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9104' });
  await drawer.getByRole('button', { name: '重试任务' }).press('Enter');
  await expect(drawer).toContainText('已导出');
  await expect(drawer.getByRole('heading', { name: '交换任务 · 9104' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(rows).toHaveCount(0);
  await expect(jobs.getByRole('button', { name: '刷新任务列表' })).toBeFocused();
  await expect(jobs).toContainText('没有匹配的导入导出任务');
  await jobs.getByRole('button', { name: '清除筛选' }).press('Enter');
  await expect(jobs).toBeFocused();
  await expect(rows).toHaveCount(20);
  await expect(jobs).toContainText('全部状态');
  await open.click();
  await expect(drawer.getByText('下载导出结果')).toBeEnabled();
});

test('导出排队和执行中可以取消，保留任务后再确认取消不会生成结果', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出任务');
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const jobs = page.getByRole('region', { name: '导入导出任务' });
  await jobs.getByText('新增导出任务').click();
  const modal = page.getByRole('dialog', { name: '新增导出任务' });
  await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'sales_export');
  await modal.getByText('创建交换任务').click();
  const drawer = page.getByRole('dialog', { name: '交换任务 9104' });
  await expect(drawer).toContainText('等待执行');
  const cancel = drawer.getByText('取消任务', { exact: true });
  const confirm = page.getByRole('dialog', { name: '取消交换任务？' });
  await cancel.click();
  await confirm.getByRole('button', { name: /取\s*消$/ }).click();
  await expect(confirm).toBeHidden();
  await page.clock.setFixedTime(now + 500);
  await drawer.getByText('刷新任务', { exact: true }).click();
  await expect(drawer).toContainText('执行中');
  await expect(jobs.locator('tr[data-row-key="9104"]')).toContainText('执行中');
  await cancel.click();
  await confirm.getByText('取消任务', { exact: true }).click();
  await expect(drawer).toContainText('已取消');
  await page.clock.setFixedTime(now + 60000);
  await drawer.getByText('刷新任务', { exact: true }).click();
  await expect(drawer.getByText('下载导出结果')).toHaveCount(0);
  await expect(drawer).toContainText('已取消');
  await drawer.getByText('关闭任务详情').click();
  await expect(jobs.locator('tr[data-row-key="9104"]')).toContainText('已取消');
});

test('模板草稿封存前不可提交，修正工作簿后发布，新任务拒绝旧版并按新版自动执行', async ({ consolePage: page }) => {
  const template = await openTemplate(page);
  await template.getByText('查看版本 1').click();
  await template.getByText('校验与发布').click();
  const old = await download(page, template, '下载模板工作簿', 'orders_import-v1.xlsx');
  await template.getByText('返回版本列表').click();
  await template.getByText('新建版本').click();
  await expect(template.getByText('orders', { exact: true })).toBeVisible();
  await choose(page, template.getByRole('combobox', { name: '导入处理器' }), 'orders');
  await choose(page, template.getByRole('combobox', { name: '执行模式' }), '校验通过自动执行');
  await choose(page, template.getByRole('combobox', { name: '提交模式' }), '允许部分提交');
  await template.getByRole('spinbutton', { name: '超时秒数' }).fill('37');
  await template.getByRole('spinbutton', { name: '最大行数' }).fill('2000');
  await configureSheet(page, template, 'Sheet1', ['订单号', '数量']);
  await template.getByText('创建版本草稿', { exact: true }).click();
  await expect(template.getByText('保存模板配置')).toBeVisible();
  await template.getByText('校验与发布').click();
  await template.getByText('提交审核', { exact: true }).click();
  const missing = template.getByText('请先上传并封存工作簿', { exact: true });
  await expect(missing).toBeFocused();
  await expect(missing).toBeInViewport();
  await template.getByText('模板工作簿', { exact: true }).first().click();
  const invalid = workbook([{ title: 'Other', rows: [['订单号', '数量']] }]);
  await upload(template, Buffer.from(await invalid.arrayBuffer()), true);
  await expect(missing).toBeHidden();
  await expect(template.getByText('工作表与模板配置不一致', { exact: true })).toBeFocused();
  const valid = workbook([
    {
      title: 'Sheet1',
      rows: [['订单号', '数量'], ...Array.from({ length: 1002 }, (_, index) => ['new-' + (index + 1), index + 1])]
    }
  ]);
  await upload(template, Buffer.from(await valid.arrayBuffer()), true);
  await expect(page.getByText('工作簿已校验并封存', { exact: true })).toBeVisible();
  await template.getByText('校验与发布').click();
  await template.getByText('校验模板', { exact: true }).click();
  await expect(page.getByText('模板校验通过', { exact: true })).toBeVisible();
  await template.getByText('提交审核', { exact: true }).click();
  await expect(template.getByText('版本状态：待审核', { exact: true })).toBeFocused();
  await template.getByText('审批发布', { exact: true }).click();
  await page
    .getByRole('dialog', { name: /发布模板版本/ })
    .getByRole('button', { name: /发\s*布/ })
    .click();
  await expect(template.getByText('版本状态：已发布', { exact: true })).toBeVisible();
  const current = await download(page, template, '下载模板工作簿', 'orders_import-v2.xlsx');
  await template.getByText('关闭模板管理').click();
  await expect(template).toBeHidden();
  await tab(page, '导入导出任务');
  async function createJob(id: string, file: Buffer) {
    await page.getByText('新增导入任务', { exact: true }).click();
    const modal = page.getByRole('dialog', { name: '新增导入任务' });
    await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'orders_import');
    await modal.getByText('创建交换任务').click();
    const drawer = page.getByRole('dialog', { name: '交换任务 ' + id });
    await upload(drawer, file);
    await drawer.getByText('开始校验', { exact: true }).click();
    return drawer;
  }
  const rejected = await createJob('9104', old);
  await expect(rejected).toContainText('校验未通过');
  const report = await download(page, rejected, '下载错误报告', 'import-errors-9104.xlsx');
  expect(strFromU8(unzipSync(report)['xl/worksheets/sheet1.xml'])).toContain('EXCHANGE_SPREADSHEET_METADATA_MISMATCH');
  await rejected.getByText('关闭任务详情').click();
  await expect(rejected).toBeHidden();
  const completed = await createJob('9105', current);
  await expect(completed).toContainText('已导入');
  await expect(completed).toContainText('validRows: 1002');
  await expect(completed.getByRole('row').filter({ hasText: 'apply:batch:000001' })).toContainText('succeeded: 1000');
  await expect(completed.getByRole('row').filter({ hasText: 'apply:batch:000002' })).toContainText('succeeded: 2');
  await expect(completed).toContainText('mode: AUTO_EXECUTE');
  await expect(completed.getByText('确认执行导入')).toHaveCount(0);
});

test('扩展名正确但内容无效、缺少版本标记的工作簿都不能导入', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出任务');
  const jobs = page.getByRole('region', { name: '导入导出任务' });
  const reportFor = async (id: string, file: Buffer) => {
    const drawer = page.getByRole('dialog', { name: '交换任务 ' + id });
    await upload(drawer, file);
    await drawer.getByText('开始校验', { exact: true }).click();
    await expect(drawer).toContainText('校验未通过');
    await expect(drawer.getByText('确认执行导入')).toHaveCount(0);
    const bytes = await download(page, drawer, '下载错误报告', 'import-errors-' + id + '.xlsx');
    await drawer.getByText('关闭任务详情').click();
    await expect(drawer).toBeHidden();
    return strFromU8(unzipSync(bytes)['xl/worksheets/sheet1.xml']);
  };
  await jobs.getByRole('button', { name: '查看交换任务 9101' }).click();
  expect(await reportFor('9101', Buffer.from('不是工作簿'))).toContain('EXCHANGE_SPREADSHEET_UNSUPPORTED_FORMAT');
  await jobs.getByText('新增导入任务').click();
  const modal = page.getByRole('dialog', { name: '新增导入任务' });
  await choose(page, modal.getByRole('combobox', { name: '已发布模板' }), 'orders_import');
  await modal.getByText('创建交换任务').click();
  const unsigned = workbook([
    {
      title: 'Sheet1',
      rows: [
        ['订单号', '数量'],
        ['demo', 4]
      ]
    }
  ]);
  expect(await reportFor('9104', Buffer.from(await unsigned.arrayBuffer()))).toContain(
    'EXCHANGE_SPREADSHEET_METADATA_MISSING'
  );
});

test('版本列表断线可重试，读取中关闭抽屉不受迟到结果影响', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出模板');
  const opener = page.getByRole('button', { name: '管理模板 orders_import' });
  const drawer = page.getByRole('dialog', { name: '模板管理 orders_import' });
  const list = drawer.getByRole('region', { name: '数据交换模板版本' });
  const request = /\/templates\/2\/versions$/;
  await interrupt(page, request, 'send', 'GET');
  await opener.click();
  const retry = list.getByRole('button', { name: '重试' });
  await expect(retry).toBeVisible({ timeout: 2800 });
  await expect(list.getByRole('button', { name: '新建版本' })).toBeDisabled();
  await retry.press('Enter');
  await expect(list.getByRole('button', { name: '查看版本 1' })).toBeEnabled();
  await expect(list).toBeFocused();
  await expect(drawer.getByRole('alert')).toHaveCount(0);
  await drawer.getByText('关闭模板管理').click();
  await expect(opener).toBeFocused();

  const resume = await holdRead(page, request);
  await opener.click();
  await expect(list).toHaveAttribute('aria-busy', 'true');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden({ timeout: 2500 });
  await expect(opener).toBeFocused();
  await resume();
  await opener.press('Enter');
  await expect(list.getByRole('button', { name: '查看版本 1' })).toBeEnabled();
  await expect(drawer.getByRole('alert')).toHaveCount(0);
});

test('工作表表头随抽屉宽度调整，每行保留值和对应的删除按钮', async ({ consolePage: page }) => {
  const drawer = await openTemplate(page);
  await drawer.getByRole('button', { name: '查看版本 1' }).click();
  const header = (i: number) => drawer.getByRole('textbox', { name: '模板配置值 2.' + i });
  const remove = drawer.getByRole('button', { name: '删除模板配置 2.1' });
  await expect(header(1)).toHaveValue('订单号');
  await expect(header(2)).toHaveValue('数量');
  await expect(remove).toBeDisabled();
  await expect(drawer.getByRole('combobox', { name: '数组元素类型 2' })).toBeDisabled();
  for (const width of [657, 320, 1366]) {
    await page.setViewportSize({ width, height: 820 });
    await expect
      .poll(
        async () => {
          const [first, second, action] = await Promise.all([
            header(1).boundingBox(),
            header(2).boundingBox(),
            remove.boundingBox()
          ]);
          if (!first || !second || !action) return '控件未显示';
          if (Math.abs(first.y + first.height / 2 - action.y - action.height / 2) > 2) return '删除按钮换行';
          if (action.x < first.x + first.width || action.x + action.width > width || first.x < 0 || first.width < 90)
            return '控件重叠或溢出';
          const gap = second.y - first.y - first.height;
          if (Math.abs(first.x - second.x) > 1 || Math.abs(first.width - second.width) > 1) return '输入框未对齐';
          if (gap < 4 || gap > 28) return '行间距异常 ' + gap;
          return '同一行';
        },
        { message: '视窗宽度 ' + width, timeout: 3400 }
      )
      .toBe('同一行');
  }
  await drawer.getByRole('button', { name: '返回版本列表' }).click();
  await expect(drawer.getByRole('button', { name: '查看版本 1' })).toBeFocused();
});

test('模板保存回执已到达，后续详情断线只重读指定版本，保留已保存定义和新摘要', async ({ consolePage: page }) => {
  const drawer = await openTemplate(page);
  const click = (name: string) => drawer.getByRole('button', { name, exact: true }).click();
  await click('新建版本');
  await expect(drawer.getByText('orders', { exact: true })).toBeVisible();
  await configureSheet(page, drawer, 'Sheet1', ['订单号', '数量']);
  await click('创建版本草稿');
  const save = drawer.getByRole('button', { name: '保存模板配置' });
  await expect(save).toBeEnabled();
  const header = drawer.getByLabel('模板配置值 2.2');
  await header.fill('订单数');
  await interrupt(page, /\/template-versions\/\d+$/, 'send', 'GET');
  await save.press('Enter');
  const saved = drawer.getByText('模板配置已保存');
  await expect(saved).toBeFocused();
  await header.fill('订单件数');
  await expect(saved).toBeHidden();
  await save.click();
  await expect(saved).toBeFocused();
  await click('打开完整工作区');
  const main = page.locator('main');
  await main.getByRole('button', { name: '重试加载指定版本' }).click();
  await expect(main.getByLabel('模板配置值 2.2')).toHaveValue('订单件数');
  await main.getByRole('button', { name: '返回版本列表' }).click();
  await expect(main.getByRole('button', { name: '查看版本 2' })).toBeFocused();
  await expect(main.getByRole('button', { name: /查看版本 / })).toHaveCount(2);
});

test('指定模板版本加载失败后仅重读原版本，回列表恢复对应行并清除地址中旧版本', async ({ consolePage: page }) => {
  const drawer = await openTemplate(page);
  await drawer.getByText('查看版本 1').click();
  await interrupt(page, /\/template-versions\/702$/, 'send', 'GET');
  await drawer.getByText('打开完整工作区').click();
  const main = page.locator('main');
  await expect(page).toHaveURL(/\/templates\/2\?.*version=702/);
  const retry = main.getByRole('button', { name: '重试加载指定版本' });
  await expect(retry).toBeVisible({ timeout: 2800 });
  await expect(main.getByRole('alert')).toContainText('702');
  await expect(main.getByLabel('模板配置值 1')).toHaveCount(0);
  await expect(main.getByRole('button', { name: '新建版本' })).not.toBeEnabled();
  await retry.press('Enter');
  await expect(main.getByLabel('模板配置值 1')).toHaveValue('Sheet1');
  await expect(main.getByLabel('模板配置值 1')).toBeDisabled();
  await expect(main.getByRole('alert')).toHaveCount(0);
  await expect(main.getByRole('tab', { name: '配置定义' })).toBeFocused();
  await main.getByRole('button', { name: '返回版本列表' }).press('Enter');
  const view = main.getByRole('button', { name: '查看版本 1', exact: true });
  await expect(view).toBeFocused();
  await expect(page).not.toHaveURL(/[?&]version=/);
  await view.press('Enter');
  await expect(page).toHaveURL(/[?&]version=702/);
  await expect(main.getByLabel('模板配置值 1')).toHaveValue('Sheet1');
});

test('工作区新建版本后固定草稿链接，取消返回保留输入，放弃后重新打开只显示已保存内容', async ({
  consolePage: page
}) => {
  const drawer = await openTemplate(page);
  await drawer.getByText('打开完整工作区').click();
  const main = page.locator('main');
  const action = (name: string) => main.getByRole('button', { name, exact: true });
  await action('新建版本').click();
  await expect(main.getByText('orders', { exact: true })).toBeVisible();
  await main.getByRole('spinbutton', { name: '超时秒数' }).fill('49');
  await configureSheet(page, main, '原始工作表', ['订单号', '数量']);
  await action('创建版本草稿').press('Enter');
  await expect(action('保存模板配置')).toBeEnabled();
  await expect(page).toHaveURL(/[?&]version=\d+/);
  const configTab = main.getByRole('tab', { name: /配置定义/ });
  await expect(configTab).toBeFocused();
  const pinned = page.url();
  expect(pinned).not.toMatch(/[?&]version=702(?:&|$)/);
  const sheet = main.getByLabel('模板配置值 1');
  await main.getByRole('tab', { name: /校验与发布/ }).click();
  await action('提交审核').press('Enter');
  const missing = main.getByText('请先上传并封存工作簿', { exact: true });
  await expect(missing).toBeFocused();
  await expect(missing).toBeInViewport();
  await configTab.click();
  await sheet.fill('尚未保存的修改');
  await expect(missing).toBeHidden();
  await action('返回版本列表').click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(sheet).toHaveValue('尚未保存的修改');
  await expect(page).toHaveURL(pinned);
  await action('返回版本列表').click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(page).not.toHaveURL(/[?&]version=/);
  await expect(action('查看版本 2')).toBeFocused();
  await action('查看版本 2').press('Enter');
  await expect(page).toHaveURL(pinned);
  await expect(sheet).toHaveValue('原始工作表');
  await expect(main.getByRole('row').filter({ hasText: '超时秒数' })).toContainText('49');
  await expect(action('保存模板配置')).toBeEnabled();
});

test('模板在末页切换到记录更少的租户，自动恢复有效页并保留当前页签', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出模板');
  const list = page.getByRole('region', { name: '导入导出模板' });
  const rows = list.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await list.locator('.ant-pagination-item-2').click();
  await expect(rows).toHaveCount(2);
  await expect(page).toHaveURL(/templatePage=2/);
  await expect(list.getByRole('button', { name: '管理模板 sales_2025_01' })).toBeVisible();
  await switchTenant(page, '演示租户');
  await expect(page).toHaveURL(/templatePage=1/);
  await expect(rows).toHaveCount(2);
  await expect(list.getByRole('button', { name: '管理模板 orders_import' })).toBeVisible();
  await expect(list).not.toContainText('sales_2025_01');
  await expect(list.getByRole('button', { name: '清除筛选' })).toHaveCount(0);
});

test('模板空结果和查询失败可区分，重试沿用原条件，清除筛选保留键盘焦点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出模板');
  const list = page.getByRole('region', { name: '导入导出模板' });
  const search = list.getByRole('searchbox', { name: '模板编码筛选' });
  const clear = list.getByRole('button', { name: '清除筛选' });
  await expect(list.getByRole('button', { name: '管理模板 orders_import' })).toBeVisible();
  await search.fill('not_in_catalog');
  await interrupt(page, /\/data-exchange\/templates$/, 'send', 'GET');
  await search.press('Enter');
  const retry = list.getByRole('button', { name: '重试加载导入导出模板' });
  await expect(retry).toBeVisible();
  await expect(clear).toHaveCount(0);
  await expect(list).not.toContainText('暂无数据');
  await retry.press('Enter');
  await expect(list).toBeFocused();
  await expect(list).toContainText('没有匹配的导入导出模板');
  await expect(search).toHaveValue('not_in_catalog');
  await expect(page).toHaveURL(/templateKeyword=not_in_catalog/);
  await clear.press('Enter');
  await expect(list).toBeFocused();
  await expect(search).toHaveValue('');
  await expect(list.getByRole('button', { name: '管理模板 orders_import' })).toBeVisible();
  await expect(page).not.toHaveURL(/not_in_catalog/);
  await expect(clear).toHaveCount(0);
});

test('从已筛选的模板进入指定版本工作区，返回后保留页签和筛选', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await tab(page, '导入导出模板');
  const main = page.locator('main');
  const search = main.getByLabel('模板编码筛选');
  await search.fill('orders');
  await search.press('Enter');
  const rows = main.getByRole('region', { name: '导入导出模板' }).locator('tr[data-row-key]');
  await expect(rows).toHaveCount(1);
  await main.getByRole('button', { name: '管理模板 orders_import' }).click();
  const template = page.getByRole('dialog', { name: '模板管理 orders_import' });
  await template.getByText('查看版本 1').click();
  await template.getByText('打开完整工作区').click();
  await expect(page).toHaveURL(/\/data-exchange\/templates\/2\?.*version=702/);
  await expect(template).toBeHidden();
  await expect(main.getByLabel('模板配置值 1')).toHaveValue('Sheet1');
  await expect(main.getByLabel('模板配置值 1')).toBeDisabled();
  await main.getByRole('tab', { name: '模板工作簿' }).click();
  await expect(main).toContainText('工作簿引用：orders-import-702');
  await main.getByText('校验与发布').click();
  const source = await download(page, main, '下载模板工作簿', 'orders_import-v1.xlsx');
  expect(strFromU8(unzipSync(source)['xl/workbook.xml'])).toContain('_exchange_meta');
  await main.getByText('返回版本列表').click();
  await expect(main.getByText('查看版本 1')).toBeVisible();
  await main.getByText('返回数据接入').click();
  await expect(main.getByRole('tab', { name: '导入导出模板' })).toHaveAttribute('aria-selected', 'true');
  await expect(search).toHaveValue('orders');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('orders_import');
  await main.getByRole('region', { name: '导入导出模板' }).locator('.ant-input-clear-icon').click();
  await expect(search).toHaveValue('');
  await expect(rows).toHaveCount(2);
  await expect(page).not.toHaveURL(/templateKeyword=orders/);
  await search.fill('sales');
  await search.press('Enter');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('sales_export');
  await main.getByRole('button', { name: '重置', exact: true }).click();
  await expect(rows).toHaveCount(2);
  await expect(search).toHaveValue('');
});

test('模板选择文件可撤回，改回表头后跨租户复核、发布并下载同一封存版本', async ({ consolePage: page }) => {
  const template = await openTemplate(page);
  const section = (name: string) => template.getByText(name, { exact: true }).first().click();
  await section('新建版本');
  await choose(page, template.getByRole('combobox', { name: '导入处理器' }), 'orders');
  await configureSheet(page, template, '订单', ['订单号', '数量', '待移除']);
  await template.getByRole('button', { name: /删除模板配置\s*2\.3/ }).click();
  await expect(template.getByLabel('模板配置值 2.3')).toBeHidden();
  await section('创建版本草稿');
  const save = template.getByRole('button', { name: '保存模板配置' });
  await expect(save).toBeVisible();
  await section('模板工作簿');
  const file = {
    name: '检查订单.xlsx',
    mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    buffer: Buffer.from(
      await workbook([
        {
          title: '订单',
          rows: [
            ['订单号', '数量'],
            ['item-7', 7]
          ]
        }
      ]).arrayBuffer()
    )
  };
  const pick = async () => {
    const selecting = page.waitForEvent('filechooser');
    await section('选择模板工作簿');
    await (await selecting).setFiles(file);
    await expect(template.getByText(file.name, { exact: true })).toBeVisible();
  };
  const seal = template.getByRole('button', { name: '上传并封存工作簿' });
  await pick();
  await template.getByText(file.name, { exact: true }).hover();
  await template.getByTitle('删除文件', { exact: true }).click();
  await expect(seal).toBeDisabled();
  await expect(template.getByText(file.name, { exact: true })).toBeHidden();
  await pick();
  await seal.click();
  await expect(template.getByText(file.name, { exact: true })).toBeHidden();
  await section('配置定义');
  const header = template.getByLabel('模板配置值 2.2');
  const submit = template.getByRole('button', { name: '提交审核' });
  const validate = template.getByRole('button', { name: '校验模板' });
  await header.fill('金额');
  await section('校验与发布');
  await expect(validate).toBeDisabled();
  await expect(submit).toBeDisabled();
  await section('配置定义');
  await save.press('Enter');
  const saved = template.getByText('模板配置已保存', { exact: true });
  await expect(saved).toBeFocused();
  await expect(saved).toBeInViewport();
  await section('校验与发布');
  await validate.click();
  const mismatch = template.getByText('工作表表头与模板配置不一致', { exact: true });
  await expect(mismatch).toBeFocused();
  await section('配置定义');
  await header.fill('数量');
  await expect(mismatch).toBeHidden();
  await expect(saved).toBeHidden();
  await save.click();
  await expect(saved).toBeFocused();
  await section('校验与发布');
  await validate.click();
  await expect(template).not.toContainText('工作表表头与模板配置不一致');
  await section('关闭模板管理');
  await expect(template).toBeHidden();
  await switchTenant(page, '研发租户');
  const reopen = async () => {
    await tab(page, '导入导出模板');
    await page.getByRole('button', { name: '管理模板 orders_import' }).click();
    await section('查看版本 2');
    await section('校验与发布');
  };
  await reopen();
  await validate.click();
  await expect(template).not.toContainText('模板工作簿与当前版本不匹配');
  await submit.click();
  await section('审批发布');
  await page
    .getByRole('dialog', { name: /发布模板版本/ })
    .getByRole('button', { name: /发\s*布/ })
    .click();
  const exported = await download(page, template, '下载模板工作簿', 'orders_import-v2.xlsx');
  const archive = unzipSync(exported);
  expect(strFromU8(archive['xl/worksheets/sheet1.xml'])).toContain('item-7');
  await section('关闭模板管理');
  await expect(template).toBeHidden();
  await switchTenant(page, '演示租户');
  await reopen();
  const originalTenant = await download(page, template, '下载模板工作簿', 'orders_import-v2.xlsx');
  expect(originalTenant.equals(exported)).toBe(true);
  await section('配置定义');
  await expect(header).toHaveValue('数量');
  await expect(header).toBeDisabled();
});

test('CSV 单元格按导出适配器转义引号、逗号、换行和公式前缀', async () => {
  const file = csvFile({
    title: '导出',
    rows: [
      ['名称', '备注', '数量'],
      ['华南,华北', '换行\n"说明"', 10],
      ['=1+2', '@示例', -2]
    ]
  });
  expect(await file.text()).toBe('名称,备注,数量\n"华南,华北","换行\n""说明""",10\n\'=1+2,\'@示例,\'-2\n');
});
