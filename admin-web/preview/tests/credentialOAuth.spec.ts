import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';

async function openOAuth(page: Page) {
  await openMenu(page, '/platform/credentials');
  await page.getByRole('button', { name: '演示 OAUTH2_CLIENT', exact: true }).click();
  const detail = page.getByRole('dialog', { name: '演示 OAUTH2_CLIENT' });
  await detail.getByRole('tab', { name: 'OAuth2' }).click();
  await expect(detail.getByLabel('Client ID')).toHaveValue('demo');
  return detail;
}

test('重载前可继续编辑，放弃后恢复已保存值，原样保存不打断可用连接', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const client = detail.getByLabel('Client ID');
  const reload = detail.getByText('重载客户端配置');
  await client.fill('local-draft');
  await detail.getByText('刷新 OAuth 状态').click();
  await expect(client).toHaveValue('local-draft');
  await reload.click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(client).toHaveValue('local-draft');
  await reload.click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(client).toHaveValue('demo');
  await detail.getByText('保存 OAuth 配置').click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('可用', { exact: true })).toBeVisible();
  await detail.getByRole('tab', { name: '动作历史' }).click();
  await expect(detail.getByRole('tabpanel')).not.toContainText('POLICY_CHANGE');
});

test('配置变化只记录一次策略变更，保存后重新授权，关闭详情回到更新后的首行', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const client = detail.getByLabel('Client ID');
  await client.fill('mock-console-client');
  await detail.getByText('保存 OAuth 配置').click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
  await detail.getByRole('tab', { name: '客户端配置' }).click();
  await detail.getByText('重载客户端配置').click();
  await expect(client).toHaveValue('mock-console-client');
  await detail.getByText('保存 OAuth 配置').click();
  await detail.getByRole('tab', { name: '动作历史' }).click();
  await expect(detail.getByRole('article', { name: /POLICY_CHANGE/ })).toHaveCount(1);
  await detail.getByRole('tab', { name: '版本', exact: true }).click();
  await expect(detail.getByRole('article')).toHaveCount(1);
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(page.locator('main tr[data-row-key]:visible').first()).toContainText('tenant-oauth2-client');
});

test('开始授权后旧连接转待授权，重新打开只走同源窗口，拒绝后再次授权才可用', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  await detail.getByRole('tab', { name: '授权连接' }).click();
  const row = detail.locator('tr[data-row-key]:visible').filter({ hasText: 'demo-authorization' });
  await expect(row).toContainText('可用');
  const [initial] = await Promise.all([page.waitForEvent('popup'), row.getByText('开始授权').click()]);
  await initial.close();
  await expect(row).toContainText('待授权');
  const [link] = await Promise.all([
    page.waitForEvent('popup'),
    detail.getByRole('link', { name: '打开授权页面' }).click()
  ]);
  await expect(link).toHaveURL(/\/preview\/consent\.html#/);
  expect(new URL(link.url()).origin).toBe(new URL(page.url()).origin);
  await link.getByText('拒绝').click();
  await link.getByText('返回控制台').click();
  await detail.getByText('刷新 OAuth 状态').click();
  await expect(detail).toContainText(/当前授权：.*失败/);
  await expect(row).toContainText('待授权');
  await expect(detail.getByRole('link', { name: '打开授权页面' })).toBeHidden();
  const [popup] = await Promise.all([page.waitForEvent('popup'), row.getByText('开始授权').click()]);
  await popup.getByText('同意授权').click();
  await popup.getByText('返回控制台').click();
  await expect(row).toContainText('可用');
  await expect(detail.getByRole('link', { name: '打开授权页面' })).toBeHidden();
});

test('上一次授权窗口不能覆盖新请求，取消撤销后仍可授权，确认撤销会关闭入口', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  await detail.getByRole('tab', { name: '授权连接' }).click();
  const row = detail.locator('tr[data-row-key]:visible').filter({ hasText: 'demo-authorization' });
  const start = async () => {
    const [popup] = await Promise.all([page.waitForEvent('popup'), row.getByText('开始授权').click()]);
    await expect(popup.getByText('同意授权')).toBeVisible();
    return popup;
  };
  const previous = await start();
  const current = await start();
  await previous.getByText('同意授权').click();
  await previous.getByText('返回控制台').click();
  await detail.getByText('刷新 OAuth 状态').click();
  await expect(row).toContainText('待授权');
  const confirm = page.locator('.ant-popover:visible');
  await row.getByRole('button', { name: /撤\s*销/ }).click();
  await confirm.getByRole('button', { name: /取\s*消/ }).click();
  await expect(row.getByRole('button', { name: /撤\s*销/ })).toBeFocused();
  await expect(detail.getByRole('link', { name: '打开授权页面' })).toBeVisible();
  await row.getByRole('button', { name: /撤\s*销/ }).click();
  await confirm.getByRole('button', { name: /确\s*定/ }).click();
  await expect(row).toContainText('已撤销');
  await expect(detail).toContainText('远端状态：UNSUPPORTED');
  await expect(detail.getByRole('link', { name: '打开授权页面' })).toBeHidden();
  await current.getByText('同意授权').click();
  await current.getByText('返回控制台').click();
  await detail.getByText('刷新 OAuth 状态').click();
  await expect(row).toContainText('已撤销');
  await expect(row.getByRole('button')).toHaveCount(0);
});
