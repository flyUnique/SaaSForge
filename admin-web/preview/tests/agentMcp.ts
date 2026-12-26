import { expect, type Locator, type Page } from '@playwright/test';
import { choose, openMenu } from './console';

export async function bindMcpCredential(page: Page, item: Locator) {
  const section = page.getByRole('dialog').last();
  const action = (name: string) => section.getByRole('button', { name, exact: true });
  await item.getByText('编辑').click();
  await action('下一步').click();
  await section.getByRole('checkbox', { name: /替换认证凭据/ }).check();
  await action('新增认证 Header').click();
  await section.getByLabel('认证 Header 1').fill('X-Review');
  await choose(page, section.getByRole('combobox', { name: '通用凭据 1' }), '消息回调 · API_KEY');
  await action('完成').click();
  await expect(section).toBeHidden();
}

export async function rotateMcpCredential(page: Page) {
  const main = page.locator('main');
  const section = page.getByRole('dialog').last();
  await openMenu(page, '/platform/credentials');
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'im-callback' });
  await row.getByText('替换材料').click();
  await section.getByLabel('API Key', { exact: true }).fill('prototype-only-material');
  await section.getByRole('button', { name: /保\s*存/ }).click();
  await expect(section).toBeHidden();
}
