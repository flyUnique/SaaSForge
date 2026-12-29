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
  await permissions.getByRole('checkbox', { name: '查询元数据接收回执' }).check();
  await permissions.getByRole('button', { name: /确\s*定/ }).click();
  await page.getByRole('button', { name: '我已保存' }).click();
  await expect(page.getByRole('row').filter({ hasText: '日报白名单' })).toContainText('192.0.2.0/24');
  await expect(create).toBeFocused();
});

test('窄屏密钥菜单取消撤销后回到原按钮，确认撤销后回到可用的刷新入口', async ({ homePage: page }) => {
  await openKeys(page);
  const row = page.getByRole('row').filter({ hasText: '回执只读' });
  const more = row.getByRole('button', { name: /更多操作 回执只读/ });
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
  const more = page.getByRole('button', { name: /更多操作 回执只读/ });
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
  const row = page.getByRole('row').filter({ hasText: '回执只读' });
  const more = row.getByRole('button', { name: /更多操作 回执只读/ });
  const first = page.getByRole('menuitem', { name: /编辑/ });
  await more.press('ArrowDown');
  await expect(more).toHaveAttribute('aria-expanded', 'true');
  await expect(first).toBeFocused();
  await expect(first).toHaveAccessibleName('编辑');
  for (const name of ['配置权限', '停用', '重置', '撤销']) {
    await expect(page.getByRole('menuitem', { name, exact: true })).toBeVisible();
  }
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

test('过期行重置后不能沿用已过期的时间，必须核对有效期并重新读取状态', async ({ homePage: page }) => {
  const start = Math.floor(Date.now() / 60000) * 60000;
  await page.clock.setFixedTime(start);
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const userKey = page.getByRole('row').filter({ hasText: '过期调试' });
  const reset = userKey.getByRole('button', { name: '重置 过期调试', exact: true });
  await expect(userKey).toContainText('已过期');
  await reset.click();
  const dialog = page.getByRole('dialog', { name: '重置 API Key“过期调试”？' });
  const confirm = dialog.getByRole('button', { name: '重置密钥' });
  await expect(dialog).toContainText('原有效期已过');
  const seven = dialog.getByRole('radio', { name: '7 天' });
  await seven.check();
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(dialog).toHaveCount(0);
  await expect(reset).toBeFocused();
  await expect(userKey).toContainText('已过期');
  await reset.click();
  await expect(seven).not.toBeChecked();
  await confirm.click();
  await expect(dialog).toContainText('请为新密钥选择有效期');
  await expect(page.getByRole('dialog', { name: '保存 API Key' })).toHaveCount(0);
  await seven.check();
  await confirm.click();
  const secret = page.getByRole('dialog', { name: '保存 API Key' });
  await secret.getByRole('button', { name: '我已保存' }).click();
  await expect(secret).toHaveCount(0);
  await expect(userKey).toContainText('已启用');
  await userKey.getByRole('button', { name: '编辑 过期调试' }).click();
  const form = page.getByRole('dialog', { name: '编辑 API Key' });
  const value = await form.getByPlaceholder('选择到期时间').inputValue();
  expect(Date.parse(value.replace(' ', 'T') + '+08:00')).toBe(start + 7 * 86400000);
  await form.getByRole('button', { name: /取\s*消/ }).click();
  await reset.click();
  await expect(dialog).not.toContainText('原有效期已过');
  await confirm.click();
  await secret.getByRole('button', { name: '我已保存' }).click();
  await expect(secret).toHaveCount(0);
  await userKey.getByRole('button', { name: '编辑 过期调试' }).click();
  await expect(form.getByPlaceholder('选择到期时间')).toHaveValue(value);
});

test('停用密钥编辑和修改权限不自动启用，重置后启用且沿用有效期和权限', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const row = page.getByRole('row').filter({ hasText: '临时同步' });
  const edit = row.getByRole('button', { name: '编辑 临时同步', exact: true });
  await edit.click();
  const editor = page.getByRole('dialog', { name: '编辑 API Key' });
  const expiry = editor.getByPlaceholder('选择到期时间');
  const initial = await expiry.inputValue();
  await editor.getByText('7 天', { exact: true }).click();
  await editor.getByText('自定义', { exact: true }).click();
  await expect(expiry).toHaveValue(initial);
  await editor.getByRole('textbox', { name: 'IP 白名单' }).fill('192.0.2.1');
  await editor.getByRole('button', { name: /确\s*定/ }).click();
  await expect(row).toContainText('192.0.2.1');
  await expect(row).toContainText('已停用');
  const configure = row.getByRole('button', { name: '配置权限 临时同步' });
  await configure.click();
  const permissions = page.getByRole('dialog', { name: '配置 API Key 权限' });
  const original = permissions.getByRole('checkbox', { name: '查询元数据接收回执' });
  await expect(original).toBeChecked();
  const second = permissions.getByRole('checkbox', { name: 'MCP 加法工具调用' });
  await second.check();
  await permissions.getByRole('button', { name: /确\s*定/ }).click();
  await expect(permissions).toHaveCount(0);
  await expect(row).toContainText('已停用');
  await row.getByRole('button', { name: '重置 临时同步' }).click();
  const reset = page.getByRole('dialog', { name: '重置 API Key“临时同步”？' });
  await expect(reset).not.toContainText('原有效期已过');
  await reset.getByRole('button', { name: '重置密钥' }).click();
  await page.getByRole('button', { name: '我已保存' }).click();
  await expect(row).toContainText('已启用');
  await expect(row).toContainText('192.0.2.1');
  await configure.click();
  await expect(original).toBeChecked();
  await expect(second).toBeChecked();
  await permissions.getByRole('button', { name: /取\s*消/ }).click();
  await edit.click();
  await expect(expiry).toHaveValue(initial);
});

test('场景密钥首次设定到期时间后不可选择不会生效的不设置，保留现有日期或改选其他期限', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await page.getByRole('button', { name: '新建 API Key' }).click();
  const create = page.getByRole('dialog', { name: '新建 API Key' });
  await choose(page, create.locator('#api-key-type'), '场景 Key');
  await create.locator('#api-key-name').fill('期限回查');
  await create.locator('#api-key-scenario-code').fill('QA_SCOPE');
  await expect(create.getByRole('radio', { name: '不设置' })).toBeChecked();
  await create.getByRole('button', { name: /确\s*定/ }).click();
  const scope = page.getByRole('dialog', { name: '配置 API Key 权限' });
  await scope.getByRole('checkbox', { name: '查询元数据接收回执' }).check();
  await scope.getByRole('button', { name: /确\s*定/ }).click();
  await page.getByRole('button', { name: '我已保存' }).click();
  const edit = page.getByRole('button', { name: '编辑 期限回查' });
  const dialog = page.getByRole('dialog', { name: '编辑 API Key' });
  const none = dialog.getByRole('radio', { name: '不设置' });
  await edit.click();
  await expect(none).toBeChecked();
  await dialog.getByText('30 天', { exact: true }).click();
  await dialog.getByRole('button', { name: /确\s*定/ }).click();
  await expect(dialog).toHaveCount(0);
  await edit.click();
  const time = dialog.getByPlaceholder('选择到期时间');
  await expect(time).toHaveValue(/\d{4}-\d{2}-\d{2} /);
  const first = await time.inputValue();
  await expect(none).toHaveCount(0);
  await dialog.getByText('7 天', { exact: true }).click();
  await dialog.getByRole('button', { name: /确\s*定/ }).click();
  await expect(dialog).toHaveCount(0);
  await edit.click();
  await expect(time).not.toHaveValue(first);
  await expect(time).toHaveValue(/\d{4}-\d{2}-\d{2} /);
});

test('已打开的重置窗口跨过到期时间时不得签发失效密钥，重开才可指定新期限', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const reset = page.getByRole('button', { name: '重置 回执只读' });
  await reset.click();
  const dialog = page.getByRole('dialog', { name: '重置 API Key“回执只读”？' });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByRole('radiogroup')).toHaveCount(0);
  await page.clock.setFixedTime(Date.now() + 8 * 86400000);
  const confirm = dialog.getByRole('button', { name: '重置密钥' });
  await confirm.click();
  await expect(dialog).toContainText('原有效期已过，请重新打开重置窗口选择有效期');
  await expect(confirm).toBeDisabled();
  await expect(page.getByRole('dialog', { name: '保存 API Key' })).toHaveCount(0);
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(reset).toBeFocused();
  await reset.click();
  await expect(dialog.getByRole('radiogroup', { name: '新密钥有效期' })).toBeVisible();
});
