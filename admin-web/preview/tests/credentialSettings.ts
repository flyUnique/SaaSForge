import type { Page } from '@playwright/test';
import { openMenu } from './console';

export async function openProviders(page: Page) {
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: '平台全局凭据' }).click();
}

export async function settings(page: Page, area: string) {
  await page.getByText('服务配置').click();
  await page.getByRole('menuitem', { name: area, exact: true }).click();
  return page.getByRole('dialog', { name: area, exact: true });
}
