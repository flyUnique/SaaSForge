import { readFile } from 'node:fs/promises';
import { strFromU8, unzipSync } from 'fflate';
import { PDFDocument } from 'pdf-lib';
import { expect, type Locator, type Page } from '@playwright/test';
import { test } from './console';

function button(parent: Page | Locator, name: string) {
  return parent.getByRole('button', { name, exact: true });
}
async function choose(page: Page, field: Locator, value: string) {
  await expect(field).toBeEnabled();
  await field.evaluate((node) => node.scrollIntoView({ block: 'center' }));
  await field.press('ArrowDown');
  await expect(field).toHaveAttribute('aria-expanded', 'true');
  await page
    .locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)')
    .getByTitle(value, { exact: true })
    .click();
  await expect(field).toHaveAttribute('aria-expanded', 'false');
}

test('报表筛选、详情、历史对比和已发布设计只读状态一致', async ({ consolePage: page }) => {
  const rows = page.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(2);
  await page.getByLabel('报表编码或名称').fill('risk-weekly');
  await button(page, '查询').click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('风险周报');
  await button(rows, '详情').click();
  const drawer = page.getByRole('dialog');
  await expect(drawer).toContainText('risk-weekly');
  await button(drawer, '关闭').last().click();
  await expect(drawer).toBeHidden();
  await button(page, '重置').click();
  await expect(rows).toHaveCount(2);
  await button(rows.first(), '版本历史').click();
  await expect(drawer).toContainText('2 条记录');
  await drawer.getByRole('checkbox').first().check();
  await drawer.getByRole('checkbox').last().check();
  await button(drawer, '比较所选版本').click();
  await expect(drawer).toContainText('经营日报（地区汇总）');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await button(rows.first(), '设计').click();
  await expect(page.getByText('已发布只读')).toBeVisible();
  await button(page, '继续编辑草稿').click();
  await expect(page.getByLabel('保存草稿')).toBeVisible();
});

test('运行报表后按快照分享，另一个标签页只读，撤销后旧链接失效', async ({ consolePage: page }) => {
  await button(page.locator('tr[data-row-key]').first(), '运行').click();
  await page.getByRole('button', { name: '运行报表' }).click();
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await page.getByRole('button', { name: '分享' }).first().click();
  const drawer = page.getByRole('dialog', { name: '报表分享' });
  await drawer.getByText('1 小时').click();
  await button(page, '创建分享链接').click();
  const input = drawer.getByRole('textbox', { name: '分享链接', exact: true });
  await expect(input).toHaveValue(/prototype-hub\.html#\/share\/reports\/demo-report-/);
  const shared = await page.context().newPage();
  await shared.goto(await input.inputValue());
  await expect(shared.getByText('只读分享')).toBeVisible();
  await expect(shared.getByTestId('spreadsheet-viewer-grid')).toContainText('华东');
  await expect(shared.getByRole('button', { name: /分享|导出|设计|发布/ })).toHaveCount(0);
  await button(drawer, '撤销分享').click();
  await button(page, '确认撤销').click();
  await expect(button(page, '确认撤销')).toBeHidden();
  await expect(drawer).toContainText('已撤销');
  await shared.reload();
  await expect(shared.getByText('重试加载')).toBeVisible();
  await expect(shared.getByTestId('spreadsheet-viewer-grid')).toHaveCount(0);
  await shared.close();
  await button(drawer, '关闭').last().click();
  await page.getByRole('button', { name: '返回报表列表' }).click();
  await page.getByRole('tab', { name: '快照记录' }).click();
  const snapshots = page.locator('tr[data-row-key]:visible');
  await expect(snapshots).toHaveCount(2);
  await expect(snapshots.first()).toContainText('未共享');
  await button(snapshots.first(), '查看结果').click();
  await expect(page).toHaveURL(/\/reports\/snapshots\/\d+\/viewer/);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('新增调度计划，编辑频率、停启用、确认运行并核对定时执行记录', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  await choose(page, tab.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await button(tab, '筛选').click();
  await expect(tab.getByText('每日经营日报')).toBeVisible();
  await button(tab, '新建计划').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('计划名称').fill('工作日经营日报');
  await choose(page, dialog.getByRole('combobox', { name: '执行频率' }), '周一至周五');
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  const created = tab.getByRole('row').filter({ hasText: '工作日经营日报' });
  await expect(created).toContainText('周一至周五 09:00');
  await expect(created).toContainText('09:00:00');
  await button(created, '编辑').click();
  await dialog.getByLabel('计划名称').fill('地区工作日汇总');
  await button(dialog, '保存').click();
  const row = tab.getByRole('row').filter({ hasText: '地区工作日汇总' });
  await button(row, '停用').click();
  await button(row, '启用').click();
  await button(row, '立即运行').click();
  await button(page, '确认运行').click();
  await expect(dialog).toBeHidden();
  await page.getByRole('tab', { name: '执行记录' }).click();
  await expect(page.locator('tr[data-row-key]:visible').first()).toContainText('定时计划');
});

test('从新建报表进入设计器，保存、校验和发布后进入新版本运行页', async ({ consolePage: page }) => {
  await button(page, '新建报表').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('编码', { exact: true }).fill('sales-test');
  await dialog.getByLabel('名称', { exact: true }).fill('地区业绩');
  await dialog.getByText('示例工作簿').click();
  await button(dialog, '创建').click();
  await expect(page).toHaveURL(/\/reports\/\d+\/designer/);
  await page.getByText('自定义页面', { exact: true }).click();
  await page.getByLabel('保存草稿').click();
  await page.getByLabel('校验').click();
  await button(page, '发布').click();
  await button(page, '确认发布').click();
  await button(page, '前往运行').click();
  await expect(page).toHaveURL(/\/reports\/sales-test\/viewer/);
  await page.getByRole('button', { name: '运行报表' }).click();
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
});

test('运行运维可展开趋势数据、取消清除、按版本清除并在刷新后保留统计', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '运行运维' }).click();
  const cache = page.locator('.report-cache-stats');
  await expect(cache).toContainText('失效0');
  await page.getByText('查看数据表', { exact: true }).click();
  await expect(page.locator('table:visible').first()).toBeVisible();
  const clear = button(page, '清除缓存');
  await expect(clear).toBeDisabled();
  await choose(page, page.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await choose(page, page.getByRole('combobox', { name: '版本', exact: true }), '版本 1（已发布）');
  await clear.click();
  await button(page.getByRole('dialog'), '取消').click();
  await expect(cache).toContainText('失效0');
  await clear.click();
  await button(page, '确认清除').click();
  await expect(cache).toContainText('失效1');
  await button(page, '刷新运维数据').click();
  await expect(cache).toContainText('失效1');
});

test('导出按钮从本次快照生成可读的工作簿、PDF 和图片', async ({ consolePage: page }) => {
  await button(page.locator('tr[data-row-key]').first(), '运行').click();
  await page.getByRole('button', { name: '运行报表' }).click();
  await button(page, '导出 Excel').click();
  const downloaded = page.waitForEvent('download');
  await button(page, '下载 XLSX').click();
  const file = await downloaded;
  expect(file.suggestedFilename()).toMatch(/\.xlsx$/);
  const path = await file.path();
  const archive = unzipSync(await readFile(path!));
  const sheet = strFromU8(archive['xl/worksheets/sheet1.xml']);
  expect(sheet).toContain('华东');
  expect(sheet).toContain('18260');
  for (const format of ['PDF', 'PNG']) {
    await button(page, '导出 ' + format).click();
    const opened = page.context().waitForEvent('page');
    await button(page, '下载 ' + format).click();
    const tab = await opened;
    await tab.waitForURL(/^blob:/);
    const bytes = await page.evaluate(
      async (url) => Array.from(new Uint8Array(await (await fetch(url)).arrayBuffer())),
      tab.url()
    );
    if (format === 'PDF') {
      const document = await PDFDocument.load(Uint8Array.from(bytes));
      expect(document.getPageCount()).toBe(1);
      expect(document.getPage(0).getWidth()).toBeGreaterThan(0);
    } else {
      expect(bytes.slice(0, 8)).toEqual([137, 80, 78, 71, 13, 10, 26, 10]);
      expect(await tab.locator('img').evaluate((node) => (node as HTMLImageElement).naturalWidth)).toBeGreaterThan(100);
    }
    await tab.close();
  }
});
