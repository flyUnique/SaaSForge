import { expect, type Page } from '@playwright/test';
import { choose, mockClipboard, openMenu, test } from './console';
import { holdRead, interrupt } from './mockTransport';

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

test('无效端点和隐藏的令牌期限不会保存，展开高级字段后可逐项更正', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const token = detail.getByLabel('Token 端点');
  const save = detail.getByText('保存 OAuth 配置');
  await token.fill('http://example.invalid/token');
  await save.click();
  await expect(detail.getByText(/请输入.*HTTPS/)).toBeVisible();
  await expect(token).toBeFocused();
  await token.fill('https://example.invalid/token');
  const advanced = detail.getByText('Token、证书与回调设置');
  await advanced.click();
  const expiry = detail.locator('#credential-oauth-client_fixedTtlSeconds');
  await expiry.fill('31622401');
  await advanced.click();
  await save.click();
  await expect(detail.getByText(/31622400/)).toBeVisible();
  await expect(expiry).toBeFocused();
  await expect(expiry).toBeInViewport({ ratio: 0.98 });
  await expiry.fill('3600');
  await save.click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
  await detail.getByRole('tab', { name: '客户端配置' }).click();
  await detail.getByText('重载客户端配置').click();
  await expect(token).toHaveValue('https://example.invalid/token');
  await expect(expiry).toHaveValue('3600');
});

test('创建授权连接时检查允许范围与主要受众，失败保留草稿，改正后才能创建', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await detail.getByText('创建授权连接').click();
  const code = detail.getByLabel('连接编码');
  const scopes = detail.getByLabel('授权 Scope（空格分隔）');
  const audiences = detail.getByLabel('授权 Audience（空格分隔）');
  const primary = detail.getByLabel('主要 Audience');
  const create = detail.getByText('创建连接', { exact: true });
  const row = detail.locator('tr[data-row-key]:visible').filter({ hasText: 'scope-check' });
  await code.fill('scope-check');
  await scopes.fill('read write');
  await audiences.fill('demo');
  await primary.fill('invalid');
  await create.click();
  await expect(scopes).toBeFocused();
  await expect(row).toHaveCount(0);
  await expect(code).toHaveValue('scope-check');
  await scopes.fill('read');
  await create.click();
  await expect(primary).toBeFocused();
  await primary.fill('demo');
  await create.click();
  await expect(row).toContainText('待授权');
  await expect(code).toBeHidden();
});

test('停用的凭据可查看 OAuth 并撤销旧连接，不能再编辑、创建或发起授权', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'tenant-oauth2-client' });
  await row.getByText('停用', { exact: true }).click();
  await page.getByText('停用凭据', { exact: true }).click();
  await expect(row).toContainText('已停用');
  await row.getByText('演示 OAUTH2_CLIENT').click();
  const detail = page.getByRole('dialog', { name: '演示 OAUTH2_CLIENT' });
  await detail.getByRole('tab', { name: 'OAuth2' }).click();
  await expect(detail.getByLabel('Client ID')).toHaveValue('demo');
  await expect(detail.getByLabel('Client ID')).toBeDisabled();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('开始授权')).toHaveCount(0);
  await expect(detail.getByText('创建授权连接')).toHaveCount(0);
  await detail.getByRole('button', { name: /撤\s*销/ }).click();
  await page
    .locator('.ant-popover:visible')
    .getByRole('button', { name: /确\s*定/ })
    .click();
  await expect(detail).toContainText('已撤销');
  await expect(detail).toContainText('UNSUPPORTED');
});

test('撤销凭据后已授权连接只读，刷新与重新进入仍为已撤销', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'tenant-oauth2-client' });
  await row.getByText('撤销', { exact: true }).click();
  await page.getByText('撤销凭据', { exact: true }).click();
  await expect(row).toContainText('已撤销');
  for (let visit = 0; visit < 2; visit++) {
    await row.getByText('演示 OAUTH2_CLIENT').click();
    const detail = page.getByRole('dialog', { name: '演示 OAUTH2_CLIENT' });
    await detail.getByRole('tab', { name: 'OAuth2' }).click();
    await detail.getByRole('tab', { name: '授权连接' }).click();
    const linked = detail.locator('tr[data-row-key]:visible').filter({ hasText: 'demo-authorization' });
    await expect(linked).toContainText('已撤销');
    await detail.getByText('刷新 OAuth 状态').click();
    await expect(linked.getByRole('button')).toHaveCount(0);
    await detail.getByRole('button', { name: '关闭' }).last().click();
    await expect(detail).toBeHidden();
  }
});

const registration = /\/credentials\/\d+\/oauth-registration$/;

test('首次读取配置失败后重试，不可编辑空白配置，恢复后能手动选择和复制回调地址', async ({ consolePage: page }) => {
  const copy = await mockClipboard(page, true);
  await openMenu(page, '/platform/credentials');
  await page.getByRole('button', { name: '演示 OAUTH2_CLIENT', exact: true }).click();
  const detail = page.getByRole('dialog', { name: '演示 OAUTH2_CLIENT' });
  await interrupt(page, registration, 'send', 'GET');
  await detail.getByRole('tab', { name: 'OAuth2' }).click();
  const retry = detail.getByRole('button', { name: '重试加载配置' });
  const client = detail.getByLabel('Client ID');
  const save = detail.getByRole('button', { name: '保存 OAuth 配置' });
  await expect(detail).toContainText('OAuth 配置加载失败');
  await expect(client).toBeDisabled();
  await expect(save).toBeDisabled();
  const resume = await holdRead(page, registration);
  try {
    await retry.press('Enter');
    await expect(retry).toBeDisabled();
    await expect(client).toBeDisabled();
  } finally {
    await resume();
  }
  await expect(client).toHaveValue('demo');
  await expect(client).toBeEnabled();
  await expect(detail).not.toContainText('OAuth 配置加载失败');
  const label = '复制提供方回调地址';
  const callback = 'https://authorization.invalid/api/v1/credential-oauth/callback/40';
  await detail.getByRole('button', { name: label }).click();
  const manual = detail.getByRole('textbox', { name: '提供方回调地址' });
  await expect(manual).toHaveValue(callback);
  await manual.focus();
  expect(
    await manual.evaluate((input: HTMLInputElement) => input.value.slice(input.selectionStart!, input.selectionEnd!))
  ).toBe(callback);
  await copy(detail, label, callback);
  await expect(manual).toBeHidden();
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
});

test('放弃并重载 OAuth 配置遇到中断时保留输入和离开保护，成功重载后才清除', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const client = detail.getByLabel('Client ID');
  const reload = detail.getByRole('button', { name: '重载客户端配置' });
  const close = detail.getByRole('button', { name: '关闭' }).last();
  const abandon = page.getByRole('dialog', { name: '放弃未保存的修改？' });
  await client.fill('draft-client-only');
  await interrupt(page, registration, 'send', 'GET');
  await reload.click();
  await abandon.getByText('放弃修改', { exact: true }).click();
  await expect(abandon).toBeHidden();
  await expect(detail).toContainText('OAuth 配置加载失败');
  await expect(client).toHaveValue('draft-client-only');
  await close.click();
  await abandon.getByText('继续编辑', { exact: true }).click();
  await expect(client).toHaveValue('draft-client-only');
  await reload.click();
  await abandon.getByText('放弃修改', { exact: true }).click();
  await expect(client).toHaveValue('demo');
  await expect(detail).not.toContainText('OAuth 配置加载失败');
  await close.click();
  await expect(detail).toBeHidden();
  await expect(abandon).toBeHidden();
});

test('客户端凭据要求客户端认证，切回授权码后恢复授权端点和允许的认证选项', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const grant = detail.getByRole('combobox', { name: '授权方式' });
  const auth = detail.getByRole('combobox', { name: '客户端认证' });
  const endpoint = detail.getByLabel('授权端点');
  const invalid = detail.getByText('客户端凭据模式需要客户端认证');
  await endpoint.fill('https://authorization.invalid/user-consent');
  await choose(page, grant, '客户端凭据');
  await expect(endpoint).toBeHidden();
  await choose(page, auth, '无客户端认证');
  await expect(invalid).toBeVisible();
  await detail.getByText('保存 OAuth 配置').click();
  await expect(auth).toBeFocused();
  await choose(page, grant, '授权码');
  await expect(invalid).toBeHidden();
  await expect(endpoint).toHaveValue('https://authorization.invalid/user-consent');
  await choose(page, auth, 'HTTP Basic');
  await detail.getByText('保存 OAuth 配置').click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
});

test('切换授权方式先确认连接草稿，保存出错时保留，成功后收起且不再拦截关闭', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const config = detail.getByRole('tab', { name: '客户端配置' });
  const connections = detail.getByRole('tab', { name: '授权连接' });
  const code = detail.getByLabel('连接编码');
  const save = detail.getByText('保存 OAuth 配置');
  const discard = page.getByRole('button', { name: '放弃草稿并保存' });
  await connections.click();
  await detail.getByText('创建授权连接').click();
  await code.fill('unsaved-connection');
  await config.click();
  await choose(page, detail.getByRole('combobox', { name: '授权方式' }), '客户端凭据');
  await save.click();
  await expect(discard).toBeVisible();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await connections.click();
  await expect(code).toHaveValue('unsaved-connection');
  await expect(detail.getByText('可用', { exact: true })).toBeVisible();
  await config.click();
  await interrupt(page, registration, 'send', 'PUT');
  await save.click();
  await discard.click();
  await expect(detail.getByText(/保存失败，输入已保留/)).toBeVisible();
  await connections.click();
  await expect(code).toHaveValue('unsaved-connection');
  await config.click();
  await save.click();
  await discard.click();
  await expect(save).toBeEnabled();
  await connections.click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
  await expect(detail.getByText('创建授权连接')).toBeHidden();
  await expect(detail.getByText('开始授权')).toBeHidden();
  await expect(detail.getByRole('button', { name: '撤销' })).toBeEnabled();
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
});

test('限制 Scope 字符和 Audience 传递方式，切换 resource 时校验每个资源地址', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const scopes = detail.getByLabel('允许 Scope（空格分隔）');
  const audiences = detail.getByLabel('允许 Audience（空格分隔）');
  const save = detail.getByText('保存 OAuth 配置');
  const advanced = detail.getByText('Token、证书与回调设置');
  const param = detail.getByRole('combobox', { name: 'Audience 传递方式' });
  const multiple = detail.getByText('多个 Audience 需在下方设置中选择传递方式');
  const malformed = detail.getByText(/resource 参数要求每个 Audience/);
  await scopes.fill('read invalid"scope');
  await audiences.fill('team audit');
  await save.click();
  await expect(detail.getByText(/Scope 仅支持/)).toBeVisible();
  await expect(scopes).toBeFocused();
  await expect(multiple).toBeVisible();
  await scopes.fill('read audit read');
  await save.click();
  await expect(audiences).toBeFocused();
  await advanced.click();
  await choose(page, param, 'audience 参数');
  await expect(multiple).toBeHidden();
  await choose(page, param, 'resource 参数');
  await expect(malformed).toBeVisible();
  await audiences.fill('urn:service:account https://service.invalid/a#frag');
  await save.click();
  await expect(audiences).toBeFocused();
  await audiences.fill('urn:service:account https://service.invalid/a');
  await expect(malformed).toBeHidden();
  await save.click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
  await detail.getByRole('tab', { name: '客户端配置' }).click();
  await detail.getByText('重载客户端配置').click();
  await expect(scopes).toHaveValue('read audit');
  await expect(audiences).toHaveValue('urn:service:account https://service.invalid/a');
  await expect(detail.getByText('resource 参数', { exact: true })).toBeVisible();
});

test('回调参数不能全为空白或超过 512 字符，收起高级设置后依次聚焦并保存更正值', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  const advanced = detail.getByText('Token、证书与回调设置');
  const accessType = detail.getByLabel('access_type（可选）');
  const prompt = detail.getByLabel('prompt（可选）');
  const save = detail.getByText('保存 OAuth 配置');
  await advanced.click();
  await accessType.fill('   ');
  await prompt.fill('x'.repeat(513));
  await advanced.click();
  await save.click();
  await expect(accessType).toBeFocused();
  await expect(accessType).toBeInViewport({ ratio: 0.98 });
  await accessType.fill('offline');
  await save.click();
  await expect(prompt).toBeFocused();
  await expect(prompt).toBeInViewport({ ratio: 0.98 });
  await prompt.fill('consent');
  await save.click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
  await detail.getByRole('tab', { name: '客户端配置' }).click();
  await detail.getByText('重载客户端配置').click();
  await expect(accessType).toHaveValue('offline');
  await expect(prompt).toHaveValue('consent');
});

async function openCertificates(page: Page, revocation: string) {
  const detail = await openOAuth(page);
  await detail.getByLabel('撤销端点（可选）').fill(revocation);
  await detail.getByText('保存 OAuth 配置').click();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
  await detail.getByRole('tab', { name: '客户端配置' }).click();
  await detail.getByText('Token、证书与回调设置').click();
  const field = detail.getByRole('combobox', { name: 'OAuth Token 客户端证书' });
  const chooseCertificate = () => choose(page, field, '演示 CLIENT_CERTIFICATE · CLIENT_CERTIFICATE');
  const token = detail.getByRole('button', { name: '建立 Token 证书绑定', exact: true });
  const revocationButton = detail.getByRole('button', { name: '建立独立撤销证书绑定' });
  const tokenId = detail.getByLabel('Token TLS 绑定 ID（可选）');
  return { detail, chooseCertificate, token, tokenId, revocationButton };
}

test('撤销端点同源复用 Token 证书，读取中断可重试，写入回执丢失后找回唯一绑定', async ({ consolePage: page }) => {
  const { detail, chooseCertificate, token, tokenId, revocationButton } = await openCertificates(
    page,
    'https://authorization.invalid:443/revoke'
  );
  await expect(detail.getByText(/撤销端点与 Token 端点同源/)).toBeVisible();
  await expect(revocationButton).toBeHidden();
  await interrupt(page, /\/credentials\/\d+\/bindings$/, 'send', 'GET');
  await chooseCertificate();
  await expect(detail.getByText('证书绑定读取失败，请重试。')).toBeVisible();
  await expect(token).toBeDisabled();
  await detail.getByRole('button', { name: '重试读取证书绑定' }).click();
  await expect(token).toBeEnabled();
  await interrupt(page, /\/credential-bindings$/, 'response');
  await token.click();
  await expect(tokenId).toHaveValue(/^\d+$/);
  const id = await tokenId.inputValue();
  await expect(detail.getByText('Token 证书已绑定 · ' + id)).toBeVisible();
  await expect(token).toBeDisabled();
  await tokenId.clear();
  await detail.getByRole('button', { name: '填入已有绑定 ID' }).click();
  await expect(tokenId).toHaveValue(id);
  await detail.getByText('保存 OAuth 配置').click();
  await expect(detail.getByText('保存 OAuth 配置')).toBeEnabled();
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
  await openOAuth(page);
  await detail.getByText('Token、证书与回调设置').click();
  await expect(tokenId).toHaveValue(id);
  await chooseCertificate();
  await expect(detail.getByText('Token 证书已绑定 · ' + id)).toBeVisible();
  await expect(token).toBeDisabled();
});

test('跨域撤销证书绑定失败可重试，回执丢失后回查，不覆盖 Token 绑定，解绑后重新开放', async ({ consolePage: page }) => {
  const { detail, chooseCertificate, token, tokenId, revocationButton } = await openCertificates(
    page,
    'https://revocation.invalid/revoke'
  );
  const bound = detail.getByText(/^撤销证书已绑定 · \d+$/);
  await chooseCertificate();
  await token.click();
  await expect(tokenId).toHaveValue(/^\d+$/);
  const id = await tokenId.inputValue();
  await detail.getByText('保存 OAuth 配置').click();
  await expect(revocationButton).toBeEnabled();
  const endpoint = /\/credential-bindings$/;
  await interrupt(page, endpoint, 'send');
  await revocationButton.click();
  const error = detail.getByText('撤销证书绑定失败，请检查权限和端点配置。');
  await expect(error).toBeVisible();
  await expect(bound).toBeHidden();
  await interrupt(page, endpoint, 'response');
  await revocationButton.click();
  await expect(bound).toBeVisible();
  await expect(revocationButton).toBeDisabled();
  await expect(error).toBeHidden();
  await expect(tokenId).toHaveValue(id);
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
  await page.getByRole('button', { name: '演示 CLIENT_CERTIFICATE', exact: true }).click();
  const cert = page.getByRole('dialog', { name: '演示 CLIENT_CERTIFICATE' });
  await cert.getByRole('tab', { name: '资源绑定' }).click();
  const rows = cert.locator('tr[data-row-key]:visible');
  const revoke = rows.filter({ hasText: 'OAUTH_REVOCATION_TLS' });
  await expect(rows).toHaveCount(2);
  await expect(revoke).toContainText('https://revocation.invalid:443');
  await revoke.getByText('解除绑定', { exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(revoke.getByText('已解绑', { exact: true })).toBeFocused();
  await expect(rows.filter({ hasText: 'OAUTH_TOKEN_TLS' })).toContainText('已绑定');
  await cert.getByRole('button', { name: '关闭' }).last().click();
  await expect(cert).toBeHidden();
  await openOAuth(page);
  await detail.getByText('Token、证书与回调设置').click();
  await chooseCertificate();
  await expect(detail.getByText('Token 证书已绑定 · ' + id)).toBeVisible();
  await expect(token).toBeDisabled();
  await expect(revocationButton).toBeEnabled();
  await expect(bound).toBeHidden();
});

test('窄屏证书绑定结果分行显示，键盘操作后焦点落在本次结果和保存按钮', async ({ consolePage: page }) => {
  const { detail, chooseCertificate, token, revocationButton } = await openCertificates(
    page,
    'https://revocation.invalid/revoke'
  );
  await page.setViewportSize({ width: 657, height: 989 });
  await chooseCertificate();
  const tokenResult = detail.getByText(/^Token 证书已绑定 · \d+$/);
  const revokeResult = detail.getByText(/^撤销证书已绑定 · \d+$/);
  await expect(token).toBeEnabled();
  await token.press('Enter');
  await expect(tokenResult).toBeFocused();
  await revocationButton.press('Enter');
  await expect(revokeResult).toBeFocused();
  const buttons = await revocationButton.boundingBox();
  const first = await tokenResult.boundingBox();
  const second = await revokeResult.boundingBox();
  expect(first!.y).toBeGreaterThanOrEqual(buttons!.y + buttons!.height);
  expect(second!.y).toBeGreaterThanOrEqual(first!.y + first!.height);
  await expect(revokeResult).toBeInViewport();
  const save = detail.getByRole('button', { name: '保存 OAuth 配置' });
  await save.click();
  await expect(save).toBeFocused();
});

test('Token 超时与响应上限保留越界输入，收起后定位错误，修正才更新回调和授权状态', async ({ consolePage: page }) => {
  const detail = await openOAuth(page);
  await page.setViewportSize({ width: 657, height: 989 });
  const advanced = detail.getByText('Token、证书与回调设置');
  const timeout = detail.getByRole('spinbutton', { name: /Token 请求超时/ });
  const limit = detail.getByRole('spinbutton', { name: /响应上限/ });
  const save = detail.getByRole('button', { name: '保存 OAuth 配置' });
  await advanced.click();
  await timeout.fill('0');
  await limit.fill('262145');
  await advanced.click();
  await expect(timeout).toBeHidden();
  await save.click();
  await expect(detail.getByText('请输入 1 至 30 的整数')).toBeVisible();
  await expect(detail.getByText('请输入 1 至 262144 的整数')).toBeVisible();
  await expect(timeout).toHaveValue('0');
  await expect(limit).toHaveValue('262145');
  await expect(timeout).toBeFocused();
  await expect(timeout).toBeInViewport({ ratio: 0.98 });
  await expect(detail.getByText('请输入 1 至 30 的整数')).toBeInViewport();
  await timeout.fill('1.5');
  await limit.fill('262144');
  await save.click();
  await expect(timeout).toBeFocused();
  await expect(timeout).toHaveValue('1.5');
  await detail.getByText('重载客户端配置').click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(timeout).toHaveValue('30');
  await expect(limit).toHaveValue('65536');
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('可用', { exact: true })).toBeVisible();
  await detail.getByRole('tab', { name: '客户端配置' }).click();
  await timeout.fill('1');
  await limit.fill('262144');
  await choose(page, detail.getByRole('combobox', { name: '回调方式' }), '表单 POST');
  const issuer = detail.getByRole('switch', { name: '验证回调 issuer' });
  await issuer.click();
  await save.click();
  await expect(save).toBeFocused();
  await detail.getByText('重载客户端配置').click();
  await expect(timeout).toHaveValue('1');
  await expect(limit).toHaveValue('262144');
  await expect(issuer).toBeChecked();
  await expect(detail.getByText('表单 POST', { exact: true })).toBeVisible();
  await detail.getByRole('tab', { name: '授权连接' }).click();
  await expect(detail.getByText('需要重新授权')).toBeVisible();
});
