import type { Locator, Page } from '@playwright/test';
import { choose } from './console';

export async function configureSheet(page: Page, template: Locator, sheet: string, headers: string[]) {
  const add = template.getByText('新增参数', { exact: true });
  await add.click();
  await template.getByLabel('模板配置键 1').fill('sheetName');
  await template.getByLabel('模板配置值 1').fill(sheet);
  await add.click();
  await template.getByLabel('模板配置键 2').fill('headers');
  await choose(page, template.getByRole('combobox', { name: '模板配置类型 2' }), '数组');
  for (const [i, label] of headers.entries()) {
    await template.getByText('新增数组项 2', { exact: true }).click();
    await template.getByLabel('模板配置值 2.' + (i + 1)).fill(label);
  }
}
