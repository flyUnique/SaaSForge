import { expect, type Page } from '@playwright/test';
import { choose, test } from './console';

async function openKeys(page: Page) {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await expect(page.getByRole('heading', { name: '账号安全' })).toBeVisible();
}

test('密钥表单纠正网段后一次确认进入权限，保存后保留白名单', async ({ homePage: page }) => {
  await openKeys(page);
  const create = page.getByRole('button', { name: '新建 API Key' });
  await create.click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  await choose(page, form.locator('#api-key-type'), '不限时 Key');
  await form.locator('#api-key-name').fill('日报白名单');
  await form.locator('#api-key-scenario-code').fill('DAILY_REPORT');
  await form.locator('#api-key-no-expiry-reason').fill('按日生成摘要');
  const address = form.getByRole('textbox', { name: 'IP 白名单' });
  const next = form.getByRole('button', { name: /确\s*定/ });
  await address.fill('192.0.2.0/33');
  await next.click();
  await expect(address).toHaveAttribute('aria-invalid', 'true');
  await expect(address).toBeFocused();
  await address.fill('192.0.2.0/24');
  await next.click();
  const permissions = page.getByRole('dialog', { name: '配置 API Key 权限' });
  await expect(permissions).toBeVisible();
  await permissions.getByRole('checkbox', { name: '查看数据驾驶舱' }).check();
  await permissions.getByRole('button', { name: /确\s*定/ }).click();
  await page.getByRole('button', { name: '我已保存' }).click();
  await expect(page.getByRole('row').filter({ hasText: '日报白名单' })).toContainText('192.0.2.0/24');
  await expect(create).toBeFocused();
});

test('窄屏密钥菜单取消撤销后回到原按钮，确认撤销后回到可用的刷新入口', async ({ homePage: page }) => {
  await openKeys(page);
  const row = page.getByRole('row').filter({ hasText: '报表只读' });
  const more = row.getByRole('button', { name: /更多操作 报表只读/ });
  const revoke = page.getByRole('menuitem', { name: /撤销/ });
  const dialog = page.getByRole('dialog', { name: /撤销 API Key/ });
  await more.press('Enter');
  await revoke.click();
  await dialog.getByRole('button', { name: /取\s*消/ }).press('Enter');
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('已启用');
  await expect(more).toBeFocused();
  await page.keyboard.press('Enter');
  await revoke.click();
  await dialog.getByRole('button', { name: '撤销密钥' }).click();
  await expect(row).toContainText('已撤销');
  await expect(more).toBeDisabled();
  await expect(page.getByRole('button', { name: '刷新 API Key' })).toBeFocused();
});

test('窄屏密钥编辑、权限和重置逐一关闭后仍能从行菜单继续操作', async ({ homePage: page }) => {
  await openKeys(page);
  const more = page.getByRole('button', { name: /更多操作 报表只读/ });
  for (const [action, title] of [
    ['编辑', '编辑 API Key'],
    ['配置权限', '配置 API Key 权限'],
    ['重置', '重置 API Key']
  ]) {
    await more.click();
    await page.getByRole('menuitem', { name: new RegExp(action) }).click();
    const dialog = page.getByRole('dialog', { name: new RegExp(title) });
    await dialog.getByRole('button', { name: /取\s*消/ }).click();
    await expect(dialog).toBeHidden();
    await expect(more).toBeFocused();
  }
});

test('平台配置的窄屏密钥菜单用键盘停启、重置并回到原行', async ({ consolePage: page }) => {
  await openKeys(page);
  const row = page.getByRole('row').filter({ hasText: '报表只读' });
  const more = row.getByRole('button', { name: /更多操作 报表只读/ });
  const first = page.getByRole('menuitem', { name: /编辑/ });
  await more.press('ArrowDown');
  await expect(more).toHaveAttribute('aria-expanded', 'true');
  await expect(first).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(more).toHaveAttribute('aria-expanded', 'false');
  await expect(more).toBeFocused();
  const operate = async (name: string) => {
    await more.press('Enter');
    await page.getByRole('menuitem', { name: new RegExp(name) }).press('Enter');
  };
  await operate('停用');
  await page.getByRole('button', { name: '停用密钥' }).click();
  await expect(row).toContainText('已停用');
  await expect(more).toBeFocused();
  await operate('启用');
  await expect(row).toContainText('已启用');
  await expect(more).toBeFocused();
  await operate('重置');
  await page.getByRole('button', { name: '重置密钥' }).click();
  const result = page.getByRole('dialog', { name: '保存 API Key' });
  await result.getByRole('button', { name: '我已保存' }).click();
  await expect(result).toBeHidden();
  await expect(more).toBeFocused();
});
