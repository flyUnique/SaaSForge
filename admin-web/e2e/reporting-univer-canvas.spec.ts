import { expect, test, type Page } from '@playwright/test';
import { tabThroughControls } from './keyboard';

test('maps reporting canvas compatibility actions through Univer', async ({ page }) => {
  await page.goto('/platform/reports/test-canvas');

  await expect(page.getByTestId('report-spreadsheet-canvas')).toBeVisible();
  await page.getByRole('button', { name: '合并单元格' }).click();
  await expect(page.getByTestId('report-univer-merged-range-count')).toHaveText('1');
  await expect(page.getByTestId('report-cell-key')).toContainText('revenue');
  await expect(page.getByTestId('report-merged-range-count')).toHaveText('1');
  await expect(page.getByTestId('report-canvas-events')).toContainText('MERGE_RANGE');
  await page.getByRole('button', { name: '冻结首行' }).click();
  await page.getByRole('button', { name: '复制区域' }).click();
  await expect(page.getByTestId('report-canvas-events')).toContainText('COPY_RANGE');
  await expect(page.getByTestId('report-cell-count')).toHaveText('4');
});

test('keeps native cell navigation behind a keyboard entry with a way back to the toolbar', async ({ page }) => {
  await page.goto('/platform/reports/test-canvas');
  const host = page.getByTestId('report-spreadsheet-canvas');
  const canvas = host.locator('canvas:visible').first();
  await expect(canvas).toBeVisible();
  const editor = host.getByRole('textbox', { name: '工作表单元格' });
  await expect(host.locator(':focus')).toHaveCount(0);
  await expect(host.locator('canvas[tabindex="1"]')).toHaveCount(0);
  await expect(editor).toHaveAttribute('tabindex', '-1');
  const enter = page.getByRole('button', { name: '进入工作表', exact: true });
  // The fixture ends at the grid. Give Tab a real next stop instead of relying on browser chrome.
  await host.evaluate(element => {
    const next = document.createElement('button');
    next.textContent = '工作表之后';
    element.after(next);
  });
  await enter.focus();
  await expect(enter).toBeInViewport();
  await enter.press('Enter');
  await expect(editor).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByTestId('report-cell-key')).toHaveText('expense');
  await expect(editor).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(enter).toBeFocused();
  await tabThroughControls(page);
  await expect(page.getByRole('button', { name: '工作表之后' })).toBeFocused();
  await expect(host.locator(':focus')).toHaveCount(0);

  await canvas.dblclick({ position: { x: 266, y: 84 } });
  await page.keyboard.type('draft');
  await page.keyboard.press('Escape');
  await expect(editor).toBeFocused();
  await expect(page.getByTestId('report-cell-count')).toHaveText('2');
  await page.keyboard.press('Escape');
  await expect(enter).toBeFocused();
});

async function pasteAtC3(page: Page, text: string) {
  await page.goto('/platform/reports/test-canvas');
  const canvas = page.getByTestId('report-spreadsheet-canvas').locator('canvas:visible').first();
  await canvas.click({ position: { x: 266, y: 84 } });
  await expect(page.getByTestId('report-cell-key')).toBeEmpty();
  // Exercise Univer's native paste handler without overwriting the system clipboard.
  await page.evaluate((value) => {
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', value);
    const paste = new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true });
    // Firefox supplies a fresh transfer for synthetic clipboard events.
    if (!paste.clipboardData?.getData('text/plain')) paste.clipboardData?.setData('text/plain', value);
    if (paste.clipboardData?.getData('text/plain') !== value) throw new Error('Missing test clipboard text');
    document.activeElement!.dispatchEvent(paste);
  }, text);
  return canvas;
}

test('preserves a mixed value and formula paste into empty cells as one edit', async ({ page }) => {
  const canvas = await pasteAtC3(page, '42\t=C3*2');
  const events = page.getByTestId('report-canvas-events');
  await expect(events).toContainText('BATCH_CELL_EDITS');
  // Select D3 after projection to catch any computed value written back as a second edit.
  await canvas.click({ position: { x: 354, y: 84 } });
  await expect(page.getByTestId('report-cell-key')).toHaveText('cell_r3_c4');
  await expect(page.getByTestId('report-cell-count')).toHaveText('4');
  await expect(page.getByTestId('report-formula-count')).toHaveText('1');
  expect((await events.textContent())?.split(',').filter(type => type !== 'SELECTION_CHANGED')).toEqual(['BATCH_CELL_EDITS']);
});

test('rejects the entire paste when a formula references an unresolved cell', async ({ page }) => {
  const canvas = await pasteAtC3(page, '42\t=Z99');
  const events = page.getByTestId('report-canvas-events');
  await expect(events).toContainText('UNSUPPORTED_COMMAND');
  await canvas.click({ position: { x: 178, y: 36 } });
  await expect(page.getByTestId('report-cell-key')).toHaveText('expense');
  await expect(page.getByTestId('report-cell-count')).toHaveText('2');
  await expect(page.getByTestId('report-formula-count')).toHaveText('0');
  expect((await events.textContent())?.split(',').filter(type => type !== 'SELECTION_CHANGED')).toEqual(['UNSUPPORTED_COMMAND']);
});

test('blocks an unstyled workbook after a failed CSS preload and recovers on refresh', async ({ page }) => {
  let attempts = 0;
  await page.route('**/assets/UniverSpreadsheetCanvasAdapter.*.css', async route => {
    attempts += 1;
    if (attempts === 1) return route.abort('failed');
    return route.continue();
  });
  await page.goto('/platform/reports/test-canvas');
  await expect(page.getByText('工作簿画布加载失败')).toBeVisible();
  await expect(page.getByText(/先保存草稿/)).toBeVisible();
  await expect(page.getByTestId('report-spreadsheet-canvas')).toHaveCount(0);
  await page.getByRole('button', { name: '重新加载页面' }).click();
  await expect(page.getByTestId('report-spreadsheet-canvas').locator('canvas:visible').first()).toBeVisible();
  expect(attempts).toBe(2);
});
