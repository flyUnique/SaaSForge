import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';

async function ports(page: Page) {
  await openMenu(page, '/platform/sandboxes');
  const open = async (index: number) => {
    await page.locator('main tr[data-row-key]').nth(index).getByText('查看').click();
    const dialog = page.getByRole('dialog', { name: '沙箱详情' });
    await dialog.getByRole('tab', { name: '交互' }).click();
    await dialog.getByRole('tab', { name: '端口访问' }).click();
    const panel = dialog.getByRole('tabpanel', { name: '端口访问' });
    const button = (name: string) => panel.getByRole('button', { name, exact: true });
    const port = panel.getByLabel('沙箱端口');
    const lease = panel.getByLabel('端口租约 ID');
    const path = panel.getByLabel('请求路径');
    const response = panel.getByLabel('端口响应');
    const expose = async () => {
      await button('暴露端口').click();
      await expect(lease).toHaveValue(/.+/);
      return lease.inputValue();
    };
    return { panel, dialog, button, port, lease, path, response, expose };
  };
  return open;
}

test('输入端口和租约必须有效，代理请求限制为相对路径，编辑时清理旧响应', async ({ consolePage: page }) => {
  const open = await ports(page);
  const { panel, button, port, lease, path, response, expose } = await open(0);
  await port.clear();
  await expect(button('暴露端口')).toBeDisabled();
  await port.fill('9090');
  const id = await expose();
  await path.fill('/hello?q=%E4%B8%AD%E6%96%87&x=1');
  await button('访问端口').click();
  await expect(response).toContainText('9090');
  await expect(response).toContainText('/hello?q=%E4%B8%AD%E6%96%87&x=1');
  await path.fill('https://example.invalid/');
  await expect(response).toHaveCount(0);
  await expect(panel).not.toContainText('HTTP 200');
  for (const invalid of ['hello', '//host', '/a#frag', '/bad%', '/../x', '/a/%252e%252e/b', '/a\\b', '/a b']) {
    await path.fill(invalid);
    await expect(path).toHaveAttribute('aria-invalid', 'true');
    await expect(button('访问端口')).toBeDisabled();
    await expect(button('检查租约')).toBeEnabled();
  }
  await path.fill('/status?query=../ok');
  await button('访问端口').click();
  await expect(response).toContainText('/status?query=../ok');
  await lease.fill('  ');
  await expect(response).toHaveCount(0);
  for (const name of ['访问端口', '检查租约', '撤销租约']) await expect(button(name)).toBeDisabled();
  await lease.fill(id);
  await button('检查租约').click();
  await expect(panel).toContainText('"expiresAt"');
  await button('撤销租约').click();
  await expect(panel).toContainText('端口租约已撤销');
  await expect(lease).toHaveValue('');
  await expect(button('访问端口')).toBeDisabled();
  await lease.fill(id);
  await button('检查租约').click();
  await expect(panel).toContainText('sandbox port lease does not exist');
  await expect(panel.getByRole('button', { name: /^查看操作/ })).toBeVisible();
});

test('租约按沙箱隔离，另一实例的检查和撤销不影响原租约，五分钟边界失效', async ({ consolePage: page }) => {
  const open = await ports(page);
  const start = Math.floor(Date.now() / 1000) * 1000;
  await page.clock.setFixedTime(start);
  const first = await open(0);
  const id = await first.expose();
  await expect(first.panel).toContainText(new Date(start + 300000).toISOString().replace('.000Z', 'Z'));
  await first.dialog.press('Escape');
  await expect(first.dialog).toHaveCount(0);
  const other = await open(1);
  await expect(other.lease).toHaveValue('');
  await other.lease.fill(id);
  await other.button('检查租约').click();
  await expect(other.panel).toContainText('sandbox port lease does not exist');
  await other.button('撤销租约').click();
  await expect(other.panel).toContainText('端口租约已撤销');
  await other.dialog.press('Escape');
  await expect(other.dialog).toHaveCount(0);
  const original = await open(0);
  await original.lease.fill(id);
  await page.clock.setFixedTime(start + 299999);
  await original.button('访问端口').click();
  await expect(original.response).toContainText('8080');
  await page.clock.setFixedTime(start + 300000);
  await original.button('访问端口').click();
  await expect(original.panel).toContainText('sandbox port lease does not exist');
  await expect(original.response).toHaveCount(0);
  await expect(original.panel).not.toContainText('操作已完成');
});
