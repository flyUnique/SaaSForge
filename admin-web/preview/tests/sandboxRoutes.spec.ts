import { expect, type Page } from '@playwright/test';
import { holdRequest } from './mockTransport';
import { choose, currentTenantLabel, mockClipboard, openMenu, selectMenu, switchTenant, test } from './console';

const local = 'http://127.0.0.1:18088';
const remote = 'https://sandbox.example.invalid';
const digest = 'sha256:' + '3'.repeat(64);

async function openRoutes(page: Page) {
  await openMenu(page, '/platform/sandbox-configs');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '执行路由' }).click();
  const trigger = main.getByRole('button', { name: '新建执行路由' });
  await trigger.click();
  const form = page.getByRole('dialog', { name: '新建执行路由' });
  const input = (key: string) => form.locator('#routeValues_' + key);
  const address = input('apiBaseUri');
  const auth = form.getByRole('combobox', { name: /控制面鉴权方式/ });
  const credential = form.getByRole('combobox', { name: /控制面 API Key/ });
  const validate = form.getByText('校验配置', { exact: true });
  const probe = form.getByText('测试连接', { exact: true });
  const submit = form.getByRole('button', { name: '发布', exact: true });
  async function configure(code: string) {
    await form.locator('#code').fill(code);
    await address.fill(local);
    await input('runtimeProfile').fill('python-runtime');
    await input('runtimeImageDigest').fill(digest);
    await input('runtimePort').fill('8080');
    await input('namespace').fill('preview');
  }
  return { main, trigger, form, input, address, auth, credential, validate, probe, submit, configure };
}

test('OpenSandbox 路由补齐必填项、校验本机地址和运行时参数，修正可探测和发布，回读时配置固定', async ({
  consolePage: page
}) => {
  const { main, form, input, address, validate, probe, submit, configure } = await openRoutes(page);
  await expect(form).toContainText('应用共享 / base / v1');
  await expect(form).toContainText('NONE（本地无密钥）');
  await validate.click();
  await expect(form).toContainText('请输入OpenSandbox Server URL');
  await expect(address).toBeFocused();
  await configure('local-python');
  for (const [field, bad, error, good] of [
    ['apiBaseUri', 'https://sandbox.example.invalid/v1?query=1', 'without credentials, query or fragment', local],
    ['apiBaseUri', 'http://sandbox.example.invalid', 'HTTP routes must use a loopback host', local],
    ['apiBaseUri', remote, 'no-auth routes must use a loopback host', local],
    ['runtimeImageDigest', 'sha256:bad', 'must be a sha256 digest', digest],
    ['runtimePort', '65536', 'must be a valid port', '8080'],
    ['namespace', 'my team', 'namespace is invalid', 'preview']
  ]) {
    await input(field).fill(bad);
    await validate.click();
    await expect(form).toContainText(error);
    await input(field).fill(good);
    await expect(form).not.toContainText(error);
  }
  await validate.click();
  await expect(form).toContainText('配置校验通过');
  await probe.click();
  await expect(form).toContainText('OpenSandbox lifecycle API is reachable');
  await input('runtimePort').fill('0');
  await expect(form).not.toContainText('OpenSandbox lifecycle API is reachable');
  await submit.click();
  await expect(form).toContainText('runtimePort must be a valid port');
  await expect(page.getByRole('button', { name: '确认发布' })).toHaveCount(0);
  await input('runtimePort').fill('8081');
  await submit.click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(form).toBeHidden();
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'local-python' });
  await row.getByText('编辑', { exact: true }).click();
  const edit = page.getByRole('dialog', { name: '编辑执行路由' });
  for (const [key, value] of Object.entries({
    runtimePort: '8081',
    apiBaseUri: local,
    runtimeImageDigest: digest,
    namespace: 'preview'
  })) {
    const field = edit.locator('#routeValues_' + key);
    await expect(field).toHaveValue(value);
    await expect(field).toBeDisabled();
  }
  await edit.getByText('校验配置').click();
  await expect(edit).toContainText('配置校验通过');
  await edit.getByRole('button', { name: '关闭编辑' }).click();
  await expect(edit).toBeHidden();
  await expect(row.getByRole('button', { name: '编辑' })).toBeFocused();
});

test('远程路由切换托管 API Key，切回 NONE 清空原选择，重新绑定后发布、回查和复制版本', async ({
  consolePage: page
}) => {
  const { main, form, address, auth, credential, validate, submit, configure } = await openRoutes(page);
  await configure('managed-open');
  await address.fill(remote);
  await choose(page, auth, 'API_KEY（托管凭据）');
  await validate.click();
  await expect(form).toContainText('请选择路由凭据');
  await choose(page, credential, '验收环境 API Key · API_KEY');
  await validate.click();
  await expect(form).toContainText('配置校验通过');
  await choose(page, auth, 'NONE（本地无密钥）');
  await expect(credential).toHaveCount(0);
  await validate.click();
  await expect(form).toContainText('no-auth routes must use a loopback host');
  await choose(page, auth, 'API_KEY（托管凭据）');
  await expect(form).not.toContainText('验收环境 API Key');
  await choose(page, credential, '验收环境 API Key · API_KEY');
  await submit.click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(form).toBeHidden();
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'managed-open' });
  await row.getByText('编辑', { exact: true }).click();
  const edit = page.getByRole('dialog', { name: '编辑执行路由' });
  await expect(edit).toContainText('控制面凭据随已发布路由版本固定');
  await edit.getByText('测试连接').click();
  await expect(edit).toContainText('OpenSandbox lifecycle API is reachable');
  await edit.getByRole('button', { name: '关闭编辑' }).click();
  await row.getByText('新版本', { exact: true }).click();
  const copy = page.getByRole('dialog', { name: /新建版本/ });
  await expect(copy.locator('#version')).toHaveValue('2');
  await expect(copy.locator('#routeValues_apiBaseUri')).toHaveValue(remote);
  await copy.getByText('校验配置').click();
  await expect(copy).toContainText('请选择路由凭据');
  await copy.getByRole('button', { name: '关闭编辑' }).click();
  await expect(copy).toBeHidden();
});

async function addPythonTemplate(page: Page) {
  await openMenu(page, '/platform/sandbox-configs');
  const main = page.locator('main');
  await main.getByRole('button', { name: '新建模板' }).click();
  const panel = page.getByRole('dialog', { name: '新建模板配置' });
  await panel.locator('#code').fill('python');
  await panel
    .locator('#templateSnapshot')
    .fill('{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}');
  await panel.getByRole('button', { name: '发布', exact: true }).click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(panel).toBeHidden();
  await expect(main.locator('tr[data-row-key]:visible').filter({ hasText: 'python' })).toHaveCount(1);
}

async function newInstance(page: Page) {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main').getByText('新建沙箱', { exact: true }).click();
  const panel = page.getByRole('dialog', { name: '新建沙箱' });
  const template = panel.getByRole('combobox', { name: /模板/ });
  const route = panel.getByRole('combobox', { name: /执行路由/ });
  const submit = panel.getByRole('button', { name: '确认创建' });
  return { panel, template, route, submit };
}

test('新模板尚未绑定路由时默认选择能执行的版本，手动选中无路由模板会阻止创建，切回可重试', async ({
  consolePage: page
}) => {
  await addPythonTemplate(page);
  const { panel, template, route, submit } = await newInstance(page);
  await expect(panel).toContainText('base@1 · 应用');
  await expect(panel).toContainText('local@1 · 应用');
  await choose(page, template, 'python@1 · 应用');
  await expect(submit).toBeDisabled();
  await expect(route).toBeDisabled();
  await expect(panel).toContainText('所选模板版本没有可用的执行路由');
  await expect(panel).not.toContainText('local@1 · 应用');
  await choose(page, template, 'base@1 · 应用');
  await expect(route).toBeEnabled();
  await expect(panel).toContainText('local@1 · 应用');
  await submit.click();
  await expect(page.getByRole('dialog', { name: '沙箱详情' })).toContainText('base@1');
});

test('创建路由后切换模板会同步匹配绑定的路由，成功后实例详情回读所选版本', async ({ consolePage: page }) => {
  await addPythonTemplate(page);
  const { form, configure, submit } = await openRoutes(page);
  await expect(form).toContainText('应用共享 / python / v1');
  await configure('python-local');
  await submit.click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(form).toBeHidden();
  const creation = await newInstance(page);
  await expect(creation.panel).toContainText('python-local@1 · 应用');
  await choose(page, creation.template, 'base@1 · 应用');
  await expect(creation.panel).not.toContainText('python-local@1 · 应用');
  await expect(creation.panel).toContainText('local@1 · 应用');
  await choose(page, creation.template, 'python@1 · 应用');
  await expect(creation.panel).toContainText('python-local@1 · 应用');
  await creation.submit.click();
  await expect(page.getByRole('dialog', { name: '沙箱详情' })).toContainText('python@1');
});

test('另一管理租户停用 App 凭据后，绑定的路由拒绝探测和重新启用，恢复后可用同一版本重试', async ({
  consolePage: page
}) => {
  const { main, form, address, auth, credential, submit, configure } = await openRoutes(page);
  const code = 'shared-route';
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: code });
  await configure(code);
  await address.fill(remote);
  await choose(page, auth, 'API_KEY（托管凭据）');
  await choose(page, credential, '验收环境 API Key · API_KEY');
  await submit.click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(form).toBeHidden();
  await expect(row).toContainText('启用');

  async function changeKey(label: string) {
    await openMenu(page, '/platform/credentials');
    await page.getByRole('tab', { name: 'App 凭据' }).click();
    const key = main.locator('tr[data-row-key]:visible').filter({ hasText: 'app-acceptance' });
    await key.getByText(label, { exact: true }).click();
    await page.getByText(label + '凭据', { exact: true }).click();
    await expect(key).toContainText('已' + label);
  }
  async function inspect(message: string) {
    await openMenu(page, '/platform/sandbox-configs');
    await main.getByRole('tab', { name: '执行路由' }).click();
    await row.getByText('编辑', { exact: true }).click();
    const edit = page.getByRole('dialog', { name: '编辑执行路由' });
    await edit.getByText('测试连接').click();
    await expect(edit).toContainText(message);
    await edit.getByRole('button', { name: '关闭编辑' }).click();
    await expect(edit).toBeHidden();
    await row.getByRole('button', { name: '版本历史' }).click();
  }
  const history = page.getByRole('dialog', { name: /沙箱供应商路由版本/ });
  const version = history.getByRole('button', { name: '查看版本 1' });
  async function toggle(action: string) {
    await history.getByRole('button', { name: action, exact: true }).click();
    const confirm = page.getByRole('dialog', { name: '确认' + action, exact: true });
    await confirm.getByLabel('操作原因').fill('复核绑定凭据');
    await confirm.getByRole('button', { name: '确认' + action }).click();
    return confirm;
  }
  // Open the next control before the outgoing drawer has finished its exit motion.
  const tenant = page.getByRole('combobox', { name: '当前租户' });
  await tenant.press('ArrowDown');
  await expect(tenant).toHaveAttribute('aria-expanded', 'true');
  await expect(page.locator('.ant-drawer:visible')).toHaveCount(0);
  await expect(tenant).toBeFocused();
  await (await selectMenu(page, tenant)).getByTitle('研发租户', { exact: true }).click();
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await expect(tenant).toBeEnabled();
  await changeKey('停用');
  await switchTenant(page, '演示租户');
  await inspect('请先更换不可用的凭据');
  await expect(await toggle('禁用版本')).toBeHidden();
  await expect(version).toContainText('已停用');
  const blocked = await toggle('启用版本');
  await expect(blocked).toContainText('请先更换不可用的凭据');
  await expect(blocked.getByLabel('操作原因')).toBeFocused();
  await blocked.getByText('取消').click();
  await page.getByRole('button', { name: '放弃', exact: true }).click();
  await expect(blocked).toBeHidden();
  await history.getByRole('button', { name: '关闭' }).last().click();
  await expect(history).toBeHidden();
  await expect(row).toContainText('禁用');
  await changeKey('启用');
  await inspect('OpenSandbox lifecycle API is reachable');
  await expect(version).toContainText('已停用');
  await expect(await toggle('启用版本')).toBeHidden();
  await expect(version).toContainText('已启用');
  await expect(row).toContainText('启用');
});

test('执行路由临时探测和取消发布不占用凭据，正式发布后另一租户不能直接替换已固定材料', async ({
  consolePage: page
}) => {
  const code = 'pinned-python';
  const main = page.locator('main');
  const row = main.getByRole('row').filter({ hasText: code });
  async function prepare() {
    const { form, configure, address, auth, credential, probe, submit } = await openRoutes(page);
    await configure(code);
    await address.fill(remote);
    await choose(page, auth, 'API_KEY（托管凭据）');
    await choose(page, credential, '验收环境 API Key · API_KEY');
    await probe.click();
    await expect(form).toContainText('OpenSandbox lifecycle API is reachable');
    await submit.click();
    return form;
  }
  const edit = page.getByRole('dialog', { name: '整体替换材料' });
  const account = main.getByRole('row').filter({ hasText: 'app-acceptance' });
  async function replace() {
    await openMenu(page, '/platform/credentials');
    await main.getByRole('tab', { name: 'App 凭据' }).click();
    await account.getByText('替换材料').click();
    await edit.getByLabel('API Key', { exact: true }).fill('mock-sandbox-material');
    await edit.getByRole('button', { name: '保存', exact: true }).click();
  }
  const draft = await prepare();
  await page
    .getByRole('dialog', { name: /确认发布沙箱配置/ })
    .getByRole('button', { name: '取消', exact: true })
    .click();
  await expect(draft.getByRole('button', { name: '发布', exact: true })).toBeFocused();
  await draft.getByRole('button', { name: '关闭编辑' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(draft).toBeHidden();
  await expect(row).toHaveCount(0);
  await replace();
  await expect(edit).toBeHidden();
  await expect(account.getByText('2', { exact: true })).toBeVisible();
  const published = await prepare();
  await page.getByRole('button', { name: '确认发布', exact: true }).click();
  await expect(published).toBeHidden();
  await expect(row).toContainText('启用');
  await switchTenant(page, '研发租户');
  await replace();
  await expect(edit).toContainText('当前材料版本仍被资源固定引用');
  await expect(edit.getByLabel('API Key', { exact: true })).toHaveValue('mock-sandbox-material');
  await edit.getByRole('button', { name: '取消', exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(edit).toBeHidden();
  await expect(account.getByText('2', { exact: true })).toBeVisible();
});

test('执行路由的校验和测试连接只冻结其他控件，键盘可留在原按钮重试并取消发布', async ({ consolePage: page }) => {
  const { form, configure, submit, address } = await openRoutes(page);
  await configure('keyboard-route');
  for (const [action, endpoint, result] of [
    ['校验配置', /\/provider-routes\/validate$/, '配置校验通过'],
    ['测试连接', /\/provider-routes\/test-connection$/, 'OpenSandbox lifecycle API is reachable']
  ] as const) {
    const control = form.getByRole('button', { name: action, exact: true });
    const resume = await holdRequest(page, endpoint, 'POST');
    await control.press('Enter');
    await expect(submit).toBeDisabled();
    await expect(address).toBeDisabled();
    await expect(control).toBeFocused();
    await expect(control).toBeDisabled();
    await page.keyboard.press('Enter');
    await resume();
    await expect(form).toContainText(result);
    await expect(control).toBeEnabled();
    await expect(control).toBeFocused();
  }
  await submit.press('Enter');
  const confirm = page.getByRole('dialog', { name: /确认发布沙箱配置/ });
  await expect(confirm).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(confirm).toBeHidden();
  await expect(submit).toBeFocused();
  await expect(address).toHaveValue(local);
  await page.keyboard.press('Enter');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(form).toBeHidden();
  await expect(page.locator('main').getByRole('row').filter({ hasText: 'keyboard-route' })).toHaveCount(1);
});

for (const width of [1280, 360]) {
  test('新建执行路由可复制绑定模板摘要，受限时可手动全选，关闭后焦点归还 ' + width, async ({ consolePage: page }) => {
    const copy = await mockClipboard(page, true);
    const { form, trigger } = await openRoutes(page);
    await page.setViewportSize({ width, height: 822 });
    const value = form.getByText(/^sha256:[a-f0-9]{64}$/).first();
    await expect(value).toBeVisible();
    const digest = await value.innerText();
    const copyButton = form.getByRole('button', { name: '复制绑定模板摘要', exact: true });
    await copyButton.click({ timeout: 3400 });
    const manual = form.getByRole('textbox', { name: '绑定模板摘要', exact: true });
    await expect(manual).toHaveValue(digest);
    await copyButton.press('Tab');
    await expect(manual).toBeFocused();
    await expect(manual).toBeInViewport({ ratio: 0.98 });
    expect(await manual.evaluate((e: HTMLInputElement) => [e.selectionStart, e.selectionEnd])).toEqual([
      0,
      digest.length
    ]);
    await copy(form, '复制绑定模板摘要', digest);
    await expect(manual).toBeHidden();
    await expect(form).toContainText('应用共享 / base / v1');
    const body = form.locator('.ant-drawer-body');
    expect(await body.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
    await form.getByRole('button', { name: '关闭编辑', exact: true }).click();
    await expect(form).toBeHidden();
    await expect(trigger).toBeFocused();
  });
}
