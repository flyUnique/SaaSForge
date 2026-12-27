import { expect, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { unzipSync, strFromU8 } from 'fflate';
import { openMenu } from './console';

export async function startReport(page: Page, example = true) {
  await openMenu(page, '/platform/reports');
  await page.getByRole('button', { name: '新建报表' }).click();
  const form = page.getByRole('dialog');
  await form.getByLabel('编码', { exact: true }).fill('profit-month');
  await form.getByLabel('名称', { exact: true }).fill('月度收益');
  if (example) await form.getByText('示例工作簿').click();
  await form.getByRole('button', { name: '创建', exact: true }).click();
  const canvas = page.getByTestId('report-spreadsheet-canvas').locator('canvas:visible').first();
  await expect(canvas).toBeVisible();
  const address = page.getByLabel('单元格地址', { exact: true });
  const formula = page.getByLabel('公式', { exact: true });
  const go = async (pos: string) => {
    await address.fill(pos);
    await address.press('Enter');
    await expect(formula).toBeFocused();
  };
  const btn = (name: string) => page.getByRole('button', { name, exact: true });
  const saveAndCheck = async () => {
    await page.getByLabel('保存草稿', { exact: true }).click();
    await page.getByLabel('校验', { exact: true }).click();
  };
  return { canvas, address, formula, go, btn, saveAndCheck };
}

export async function publishAndRun(page: Page) {
  for (const name of ['发布', '确认发布', '前往运行']) await page.getByRole('button', { name, exact: true }).click();
  await page.getByRole('button', { name: '运行报表' }).click();
}

export async function exportWorkbook(page: Page) {
  await page.getByRole('button', { name: '导出 Excel', exact: true }).click();
  const pending = page.waitForEvent('download');
  await page.getByRole('button', { name: '下载 XLSX', exact: true }).click();
  const file = await pending;
  return unzipSync(await readFile((await file.path())!));
}

export async function firstSheetXml(page: Page) {
  const archive = await exportWorkbook(page);
  return strFromU8(archive['xl/worksheets/sheet1.xml']);
}
