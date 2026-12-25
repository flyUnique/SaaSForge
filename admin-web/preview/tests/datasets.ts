import { expect, type Page } from '@playwright/test';
import { openMenu } from './console';

export async function changeDatasetStatus(page: Page, code: string, action: '启用' | '停用') {
  await openMenu(page, '/platform/bi/datasets');
  const row = page.locator('tr[data-row-key]').filter({ hasText: code });
  await row.getByText(action, { exact: true }).click();
  await page
    .locator('.ant-popconfirm')
    .getByText('确定' + action)
    .click();
  await expect(row).toContainText('已' + action);
}
