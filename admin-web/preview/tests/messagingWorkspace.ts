import { expect, type Page } from '@playwright/test';
import { choose, openMenu } from './console';

export async function workspace(page: Page) {
  await openMenu(page, '/platform/messaging');
  const main = page.locator('main');
  const drawer = page.getByRole('dialog', { name: /详情$/ });
  const editor = page.getByRole('dialog', { name: /^新增/ });
  const row = (name: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: name });
  const tab = async (name: string) => main.getByText(name, { exact: true }).click();
  const open = async (name: string) => {
    await row(name).getByText('详情', { exact: true }).click();
    await expect(drawer).toBeVisible();
  };
  const close = async () => {
    await drawer.getByText('返回列表').click();
    await expect(drawer).toBeHidden();
  };
  const operate = async (name: string, approve = true) => {
    await drawer.getByRole('button', { name, exact: true }).click();
    const pop = page.locator('.ant-popover:visible');
    await pop.getByText(approve ? (name === '激活' ? '激活' : '确认') : '取消', { exact: true }).click();
    await expect(pop).toBeHidden();
  };
  const pick = (name: string, value: string) =>
    choose(page, editor.getByRole('combobox', { name, exact: true }), value);
  const reference = async (name: string, revision = '修订 1 · 当前激活') => {
    await pick('引用资源', name);
    await pick('固定修订', revision);
  };
  const save = () => editor.getByText('保存草稿', { exact: true }).click();
  return { main, row, tab, drawer, editor, open, close, operate, pick, reference, save };
}
