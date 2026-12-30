import { createHash } from 'node:crypto';
import { expect, type Locator, type Page } from '@playwright/test';
import { createCredentialCatalog, createCredentialsDemo } from '../mocks/credentials';
import { localOpenSandboxRoute, openSandbox } from '../mocks/openSandbox';
import { createSandboxCatalog, createSandboxConfig } from '../mocks/sandboxConfig';
import { interrupt } from './mockTransport';
import { expectChoiceTitle, choose, openMenu, selectMenu, switchTenant, test } from './console';

// The service frames each immutable definition field by its UTF-8 byte length.
function digest(...values: string[]) {
  const hash = createHash('sha256');
  for (const value of values) hash.update(Buffer.byteLength(value) + ':' + value + '\n');
  return 'sha256:' + hash.digest('hex');
}

async function publish(page: Page, panel: Locator, success = true) {
  await panel.getByRole('button', { name: '发布', exact: true }).click();
  await page.getByRole('button', { name: '确认发布', exact: true }).click();
  if (success) await expect(panel).toBeHidden();
}

async function configuration(page: Page) {
  await openMenu(page, '/platform/sandbox-configs');
  const main = page.locator('main');
  const current = (code: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: code });
  const edit = async (row: Locator, title: string) => {
    await row.getByText('编辑', { exact: true }).click();
    return page.getByRole('dialog', { name: '编辑' + title });
  };
  return { main, current, edit };
}

test('新建模板拒绝错误契约和未声明字段，改正后按规范保存，禁用和重启不会改变摘要', async ({ consolePage: page }) => {
  const { main, current, edit } = await configuration(page);
  const trigger = main.getByRole('button', { name: '新建模板' });
  await trigger.click();
  const panel = page.getByRole('dialog', { name: '新建模板配置' });
  await expectChoiceTitle(panel, '作用域', 'radiogroup');
  const code = 'node-acceptance';
  await panel.locator('#code').fill(code);
  const draft = panel.locator('#templateSnapshot');
  for (const definition of [
    { runtimeContract: 'invalid value', runtimeFamily: 'NODE' },
    { runtimeContract: 'sandbox-v1', runtimeFamily: 'RUBY' },
    { runtimeContract: 'sandbox-v1', runtimeFamily: 'NODE', extra: true }
  ]) {
    const text = JSON.stringify(definition);
    await draft.fill(text);
    await publish(page, panel, false);
    await expect(panel).toContainText('请输入有效的模板运行契约');
    await expect(draft).toHaveValue(text);
    await expect(current(code)).toHaveCount(0);
  }
  await draft.fill('{ "runtimeFamily": "NODE", "runtimeContract": "sandbox-v1" }');
  await expect(panel).not.toContainText('请输入有效的模板运行契约');
  await publish(page, panel);
  await expect(trigger).toBeFocused();
  const canonical = '{"runtimeContract":"sandbox-v1","runtimeFamily":"NODE"}';
  const expected = digest('sandbox-template-config', 'APP', '10', code, '1', canonical);
  for (const enabled of [true, false]) {
    const form = await edit(current(code), '模板配置');
    await expect(form.locator('#templateSnapshot')).toHaveValue(canonical);
    await expect(form.locator('#templateSnapshot')).toBeDisabled();
    await expect(form).toContainText(expected);
    await expect(form.locator('#enabled')).toHaveAttribute('aria-checked', String(enabled));
    await form.locator('#enabled').click();
    await publish(page, form);
    await expect(current(code)).toContainText(enabled ? '禁用' : '启用');
  }
});

test('资源配置校验有效期、发布、同版本冲突和新版本继承，旧版本只读且摘要不同', async ({ consolePage: page }) => {
  const { main, current, edit } = await configuration(page);
  await main.getByRole('tab', { name: '资源配置' }).click();
  const trigger = main.getByRole('button', { name: '新建资源配置' });
  await trigger.click();
  const form = page.getByRole('dialog', { name: '新建资源配置' });
  const code = 'audit-small';
  const ttl = form.locator('#ttlSeconds');
  await form.locator('#code').fill(code);
  await expect(ttl).toHaveValue('600');
  await ttl.fill('0');
  await form.getByRole('button', { name: '发布' }).click();
  await expect(form).toContainText('有效期必须为正整数秒');
  await expect(ttl).toBeFocused();
  await ttl.fill('900');
  await form.locator('#networkAllowed').click();
  await form.locator('#backgroundProcessAllowed').click();
  await publish(page, form);
  await expect(current(code)).toContainText('900s');
  await trigger.click();
  await form.locator('#code').fill(code);
  await publish(page, form, false);
  await expect(form).toContainText('配置发布冲突，草稿已保留');
  await expect(form.locator('#code')).toHaveValue(code);
  await form.getByRole('button', { name: '关闭编辑' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await expect(current(code)).toHaveCount(1);
  await current(code).getByText('新版本', { exact: true }).click();
  const copy = page.getByRole('dialog', { name: '新建版本：资源配置' });
  await expect(copy.locator('#version')).toHaveValue('2');
  await expect(copy.locator('#ttlSeconds')).toHaveValue('900');
  await expect(copy.locator('#networkAllowed')).toHaveAttribute('aria-checked', 'true');
  await expect(copy.locator('#backgroundProcessAllowed')).toHaveAttribute('aria-checked', 'true');
  await copy.locator('#ttlSeconds').fill('1200');
  await publish(page, copy);
  await expect(current(code)).toHaveCount(2);
  for (const [version, duration] of [
    ['1', '900'],
    ['2', '1200']
  ]) {
    const row = current(code).filter({ hasText: duration + 's' });
    const fixed = await edit(row, '资源配置');
    await expect(fixed.locator('#ttlSeconds')).toBeDisabled();
    await expect(fixed.locator('#networkAllowed')).toBeDisabled();
    await expect(fixed).toContainText(
      digest('sandbox-profile-config', 'APP', '10', code, version, duration, 'true', 'true')
    );
    await fixed.getByRole('button', { name: '关闭编辑' }).click();
    await expect(fixed).toBeHidden();
  }
  await openMenu(page, '/platform/sandboxes');
  await main.getByText('新建沙箱').click();
  const creation = page.getByRole('dialog', { name: '新建沙箱' });
  await expect(creation).toContainText(code + '@2 · 应用');
  await choose(page, creation.getByRole('combobox', { name: /资源配置/ }), code + '@1 · 应用');
  await creation.getByRole('button', { name: '确认创建' }).click();
  const detail = page.getByRole('dialog', { name: '沙箱详情' });
  const versionOne = digest('sandbox-profile-config', 'APP', '10', code, '1', '900', 'true', 'true');
  async function checkInstance() {
    await expect(detail).toContainText(code + '@1');
    await detail.getByRole('tab', { name: '只读诊断' }).click();
    await expect(detail.getByRole('tabpanel', { name: '只读诊断' })).toContainText(versionOne);
    await detail.getByRole('button', { name: '关闭' }).last().click();
    await expect(detail).toBeHidden();
  }
  await checkInstance();
  await openMenu(page, '/platform/sandbox-configs');
  await main.getByRole('tab', { name: '资源配置' }).click();
  const old = current(code).filter({ hasText: '900s' });
  const update = await edit(old, '资源配置');
  await update.locator('#enabled').click();
  await publish(page, update);
  await expect(old).toContainText('禁用');
  await openMenu(page, '/platform/sandboxes');
  await current(code + '@1')
    .getByText('查看', { exact: true })
    .click();
  await checkInstance();
  await main.getByText('新建沙箱').click();
  await expect(creation).toContainText(code + '@2 · 应用');
  const profile = creation.getByRole('combobox', { name: /资源配置/ });
  await profile.press('ArrowDown');
  const menu = await selectMenu(page, profile);
  await expect(menu).not.toContainText(code + '@1');
  await expect(menu).toContainText(code + '@2');
  await profile.press('Escape');
});

test('资源配置按应用区分摘要，禁止原地改内容，两个同时提交的新版本只接受一次', async () => {
  const credentials = createCredentialCatalog(['10', '21']);
  const catalog = createSandboxCatalog();
  const first = createSandboxConfig(sandboxCredentials(credentials.forApp('10')), '10', catalog, () => true);
  const second = createSandboxConfig(sandboxCredentials(credentials.forApp('21')), '21', catalog, () => false);
  await Promise.all([first.ready, second.ready]);
  const selection = {
    templateCode: 'base',
    templateVersion: 1,
    profileCode: 'standard',
    profileVersion: 1,
    providerRouteCode: 'local',
    providerRouteVersion: 1
  };
  const a = first.configuration(selection);
  const b = second.configuration(selection);
  for (const key of ['template', 'route', 'profile'] as const) {
    expect(a[key].appId).toBe('10');
    expect(b[key].appId).toBe('21');
    expect(a[key].digest).not.toBe(b[key].digest);
  }
  const history = (config: typeof first, suffix: string, body?: Record<string, unknown>, metadataScope = 'APP') =>
    config.handle({
      method: body ? 'POST' : 'GET',
      path: '/metadata-changes/SANDBOX_PROFILE/standard/revisions/' + suffix,
      headers: new Headers(),
      params: new URLSearchParams({ metadataScope }),
      signal: new AbortController().signal,
      body: body ?? {}
    });
  for (const [config, owner] of [
    [first, a.profile],
    [second, b.profile]
  ] as const) {
    await expect(history(config, String(owner.id))).resolves.toMatchObject({
      identity: { scope: 'APP', appId: owner.appId },
      contentRevision: owner.digest,
      lifecycle: 'ENABLED'
    });
  }
  const action = b.profile.id + '/publication';
  expect(history(second, action)).toMatchObject({
    actions: [{ action: 'DISABLE', available: false, reason: '缺少资源操作权限或管理范围' }]
  });
  expect(() =>
    history(second, action, { action: 'DISABLE', expectedContentRevision: b.profile.digest, reason: '无权执行' })
  ).toThrow('缺少资源操作权限或管理范围');
  const put = (version: number, expectedVersionNo: string, ttlSeconds: string, enabled = true, metadataScope = 'APP') =>
    first.handle({
      method: 'PUT',
      path: '/sandbox/config/profiles/standard/versions/' + version,
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal,
      body: {
        metadataScope,
        expectedVersionNo,
        ttlSeconds,
        networkAllowed: false,
        backgroundProcessAllowed: true,
        enabled
      }
    });
  await expect(put(1, '1', '1800')).rejects.toMatchObject({ status: 409 });
  expect(first.configuration(selection).profile.ttlSeconds).toBe('3600');
  const writes = await Promise.allSettled([put(2, '0', '1800'), put(2, '0', '2400')]);
  expect(writes.filter((value) => value.status === 'fulfilled')).toHaveLength(1);
  expect(writes.find((value) => value.status === 'rejected')).toMatchObject({ reason: { status: 409 } });
  expect(() => second.configuration({ ...selection, profileVersion: 2 })).toThrow('所选配置不可用');
  await put(1, '0', '7200', true, 'GLOBAL');
  const global = first.configuration({ ...selection, profileScope: 'GLOBAL' }).profile;
  expect(second.configuration({ ...selection, profileScope: 'GLOBAL' }).profile).toEqual(global);
  const profiles = (config: typeof first, scope: string) =>
    config.releases.sources('SANDBOX_PROFILE', scope, '沙箱配置').find((entry) => entry.code === 'standard')!.versions;
  expect(profiles(first, 'APP').map((item) => item.label)).toEqual(['standard · v2', 'standard · v1']);
  expect(profiles(second, 'APP')).toEqual([{ id: b.profile.id, label: 'standard · v1' }]);
  for (const app of [first, second])
    expect(profiles(app, 'GLOBAL')).toEqual([{ id: global.id, label: 'standard · v1' }]);
  expect(() => second.releases.exportVersion('SANDBOX_PROFILE', 'APP', 'standard', String(a.profile.id))).toThrow();
  expect(() => first.releases.exportVersion('SANDBOX_PROFILE', 'GLOBAL', 'standard', String(a.profile.id))).toThrow();
  expect(second.configuration(selection).profile.ttlSeconds).toBe('3600');
  expect(global.appId).toBeUndefined();
  expect(global.ttlSeconds).toBe('7200');
  await expect(history(second, String(global.id), undefined, 'GLOBAL')).resolves.toMatchObject({
    identity: { scope: 'GLOBAL' },
    contentRevision: global.digest
  });
  expect(() => history(second, String(a.profile.id))).toThrow();
  await put(1, '1', '3600', false);
  expect(() => first.configuration(selection)).toThrow('所选配置不可用');
  expect(second.configuration(selection).profile.enabled).toBe(true);
});

test('沙箱历史按配置展示，路由恢复须重新核验模板，取消和提交后焦点回到对应行', async ({ consolePage: page }) => {
  const { main, current } = await configuration(page);
  const panel = page.getByRole('dialog', { name: /沙箱.*版本 ·/ });
  const confirm = page.getByRole('dialog', { name: /^确认(启用|禁用)版本/ });
  const button = (name: string) => page.getByRole('dialog').getByRole('button', { name, exact: true });
  const version = button('查看版本 1');
  const reason = confirm.getByLabel('操作原因');
  const trigger = (code: string) => current(code).getByRole('button', { name: '版本历史' });
  async function open(tab: string, code: string, enabled: boolean) {
    await main.getByRole('tab', { name: tab }).click();
    await trigger(code).click();
    await expect(version).toContainText(enabled ? '已启用' : '已停用');
    await expect(version).not.toContainText('当前生效');
    await panel.getByText('查看原始 JSON').click();
    return JSON.parse(await panel.locator('details pre').innerText());
  }
  async function close(code: string, enabled: boolean) {
    await button('关闭').last().click();
    await expect(panel).toBeHidden();
    await expect(trigger(code)).toBeFocused();
    await expect(current(code)).toContainText(enabled ? '启用' : '禁用');
  }
  async function toggle(code: string, enable: boolean) {
    const action = enable ? '启用版本' : '禁用版本';
    await button(action).click();
    if (code === 'local') await expect(confirm).toContainText('应用范围 · 沙箱供应商路由 · local · 版本 1');
    await expect(button('确认' + action)).toBeDisabled();
    await reason.fill('复核' + code);
    await button('确认' + action).click();
    await expect(version).toContainText(enable ? '已启用' : '已停用');
    await expect(button(enable ? '禁用版本' : '启用版本')).toBeEnabled();
    await close(code, enable);
  }

  const route = await open('执行路由', 'local', true);
  expect(route.routeSnapshot).toMatchObject({ apiBaseUri: 'http://127.0.0.1:18088' });
  expect(route.templateAppId).toBe(10);
  expect(route).not.toHaveProperty('versionNo');
  await toggle('local', false);
  const template = await open('模板配置', 'base', true);
  expect(template).toEqual({
    digest: route.templateDigest,
    templateSnapshot: { runtimeContract: 'saasforge-sandbox-runtime-v1', runtimeFamily: 'GENERIC' }
  });
  await toggle('base', false);
  expect(await open('执行路由', 'local', false)).toEqual(route);
  await button('启用版本').click();
  await reason.fill('模板不可用');
  await button('确认启用版本').click();
  await expect(confirm).toContainText('绑定的 Sandbox Template 已禁用');
  await expect(reason).toHaveValue('模板不可用');
  await expect(reason).toBeFocused();
  await button('取消').click();
  await expect(page.getByText('尚未执行“启用版本”。')).toBeVisible();
  await button('放弃').click();
  await close('local', false);
  expect(await open('模板配置', 'base', false)).toEqual(template);
  await toggle('base', true);
  expect(await open('执行路由', 'local', false)).toEqual(route);
  await toggle('local', true);
  const profile = await open('资源配置', 'standard', true);
  expect(profile).toEqual({
    digest: expect.stringMatching(/^sha256:[0-9a-f]{64}$/),
    ttlSeconds: 3600,
    networkAllowed: false,
    backgroundProcessAllowed: true
  });
  await toggle('standard', false);
  expect(await open('资源配置', 'standard', false)).toEqual(profile);
  await toggle('standard', true);
});

test('同应用切换管理租户后保留沙箱模板启停和资源配置，历史实例仍在原租户', async ({ consolePage: page }) => {
  const { main, current, edit } = await configuration(page);
  const setTemplate = async (enabled: boolean) => {
    const form = await edit(current('base'), '模板配置');
    await expect(form.locator('#enabled')).toHaveAttribute('aria-checked', String(!enabled));
    await form.locator('#enabled').click();
    await publish(page, form);
    await expect(current('base')).toContainText(enabled ? '启用' : '禁用');
    await expect(current('base').getByRole('button', { name: /编辑/ })).toBeFocused();
  };
  const code = 'app-shared';
  const profiles = main.getByRole('tab', { name: '资源配置' });
  await profiles.click();
  await main.getByRole('button', { name: '新建资源配置' }).click();
  const profile = page.getByRole('dialog', { name: '新建资源配置' });
  await profile.locator('#code').fill(code);
  await profile.locator('#ttlSeconds').fill('901');
  await publish(page, profile);
  await openMenu(page, '/platform/sandboxes');
  await main.getByText('新建沙箱').click();
  const creation = page.getByRole('dialog', { name: '新建沙箱' });
  await choose(page, creation.getByRole('combobox', { name: /资源配置/ }), code + '@1 · 应用');
  await creation.getByRole('button', { name: '确认创建' }).click();
  const details = page.getByRole('dialog', { name: '沙箱详情' });
  await expect(details).toContainText(code + '@1');
  await details.getByRole('button', { name: '关闭' }).last().click();
  await expect(details).toBeHidden();
  await openMenu(page, '/platform/sandbox-configs');
  await setTemplate(false);
  await switchTenant(page, '研发租户');
  await expect(current('base')).toContainText('禁用');
  await setTemplate(true);
  await profiles.click();
  await expect(current(code)).toContainText('901s');
  await openMenu(page, '/platform/sandboxes');
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(20);
  await expect(current(code + '@1')).toHaveCount(0);
  await switchTenant(page, '演示租户');
  await expect(current(code + '@1')).toHaveCount(1);
  await openMenu(page, '/platform/sandbox-configs');
  await expect(main.getByRole('tabpanel', { name: '模板配置' })).toBeVisible();
  await expect(current('base')).toContainText('启用');
});

function sandboxCredentials(app: Parameters<typeof createCredentialsDemo>[1]) {
  return createCredentialsDemo(() => {
    throw new Error('配置操作不应发起后台任务');
  }, app);
}

test('发布依赖使用目标应用下仍启用的路由与模板，禁止跨应用绑定和导出地址', async () => {
  const credentials = createCredentialCatalog(['10', '21']);
  const catalog = createSandboxCatalog();
  const session = (id: string, canWrite = true) =>
    createSandboxConfig(sandboxCredentials(credentials.forApp(id)), id, catalog, () => canWrite);
  const first = session('10'),
    second = session('21'),
    readOnly = session('10', false);
  const [seed] = await Promise.all([first.ready, second.ready, readOnly.ready]);
  const type = 'SANDBOX_PROVIDER_ROUTE';
  const artifact = first.releases.exportVersion(type, 'APP', 'local', String(seed.route.id));
  expect(artifact.payloadJson).not.toContain('127.0.0.1');
  const contract = JSON.stringify(artifact.requirements[0].contract);
  expect(contract).not.toContain('127.0.0.1');
  expect(artifact.payloadJson).not.toContain('credentialId');
  const target = (session: typeof first) => session.releases.bindingCandidates(contract);
  const route = target(first)[0];
  expect(route).toMatchObject({
    label: 'local / 1',
    value: { owner: { scope: 'APP', appId: '10' }, code: 'local', version: '1' }
  });
  expect(target(second)[0].value).toMatchObject({ owner: { appId: '21' } });
  const ref = {
    key: { resourceType: type, resourceCode: 'local', metadataScope: 'APP' as const, appCode: 'demo' },
    originDomain: 'metadata',
    version: '1',
    portableDigest: '1'.repeat(64)
  };
  expect(() => readOnly.releases.publication(ref, artifact.payloadJson, route.value)).toThrow('缺少沙箱配置管理权限');
  expect(() => first.releases.publication(ref, artifact.payloadJson, target(second)[0].value)).toThrow('相同作用域');
  const toggle = (enabled: boolean, expectedVersionNo: string) =>
    first.handle({
      method: 'PUT',
      path: '/sandbox/config/templates/base/versions/1',
      params: new URLSearchParams(),
      headers: new Headers(),
      signal: new AbortController().signal,
      body: { ...seed.template, enabled, expectedVersionNo }
    });
  await toggle(false, '1');
  expect(target(first)).toHaveLength(0);
  expect(target(second)).toHaveLength(1);
  await toggle(true, '2');
  expect(target(first)[0].value).toEqual(route.value);
  expect(target(first)[0].targetConfigRevision).not.toEqual(route.targetConfigRevision);
});

test('沙箱路由凭据按应用与全局范围固定，探测限定原模板和路由，发布冲突不占用其他材料', async () => {
  const catalog = createSandboxCatalog();
  const credentials = createCredentialCatalog(['10', '21']);
  const first = credentials.forApp('10');
  const second = credentials.forApp('21');
  const one = createSandboxConfig(sandboxCredentials(first), '10', catalog, () => true);
  const two = createSandboxConfig(sandboxCredentials(second), '21', catalog, () => true);
  await Promise.all([one.ready, two.ready]);
  const key = first.app.entries.find((row) => row.code === 'app-acceptance')!;
  const other = second.app.entries.find((row) => row.code === 'app-acceptance')!;
  const platform = first.platform.entries.find((row) => row.kind === 'API_KEY')!;
  const submit = (config: typeof one, path: string, body: Record<string, unknown>, method = 'PUT') =>
    config.handle({
      method,
      path: '/sandbox/config/' + path,
      body,
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal
    });
  const routeSnapshot = JSON.stringify({
    ...JSON.parse(localOpenSandboxRoute),
    authMode: 'API_KEY',
    credentialRef: 'managed-control'
  });
  const body = {
    metadataScope: 'APP',
    expectedVersionNo: '0',
    enabled: true,
    templateScope: 'APP',
    templateCode: 'base',
    templateVersion: 1,
    providerCode: openSandbox.providerCode,
    protocolVersion: openSandbox.protocolVersion,
    routeSnapshot
  };
  const save = 'provider-routes/python/versions/1';
  const testRoute = 'provider-routes/test-connection';
  expect(
    submit(one, testRoute, { ...body, metadataScope: undefined, credentialId: platform.id }, 'POST')
  ).toMatchObject({
    healthy: false
  });
  const saved = (await submit(one, save, { ...body, credentialId: key.id })) as Record<string, unknown>;
  expect(() => first.app.pins.assertUnpinned(key)).toThrow('固定引用');
  expect(() => second.app.pins.assertUnpinned(other)).not.toThrow();
  const probe = { ...body, routeId: saved.id };
  expect(submit(one, testRoute, probe, 'POST')).toMatchObject({ healthy: true });
  expect(submit(two, testRoute, probe, 'POST')).toMatchObject({ healthy: false });
  expect(
    submit(one, testRoute, { ...probe, routeSnapshot: routeSnapshot.replace('18088', '18089') }, 'POST')
  ).toMatchObject({ healthy: false });
  const alternate = first.app.entries.find((row) => row.kind === 'API_KEY' && row.id !== key.id)!;
  await expect(submit(one, save, { ...body, credentialId: alternate.id })).rejects.toThrow(
    '路由凭据与已发布版本不匹配'
  );
  expect(() => first.app.pins.assertUnpinned(alternate)).not.toThrow();
  const global = { metadataScope: 'GLOBAL', enabled: true, expectedVersionNo: '0' };
  await submit(one, 'templates/base/versions/1', {
    ...global,
    templateSnapshot: JSON.stringify({ runtimeContract: 'saasforge-sandbox-runtime-v1', runtimeFamily: 'GENERIC' })
  });
  const shared = { ...body, ...global, templateScope: 'GLOBAL' };
  const published = (await submit(one, save, { ...shared, credentialId: platform.id })) as Record<string, unknown>;
  expect(() => second.platform.pins.assertUnpinned(platform)).toThrow('固定引用');
  expect(submit(two, testRoute, { ...shared, routeId: published.id }, 'POST')).toMatchObject({ healthy: true });
  expect(submit(two, testRoute, { ...shared, routeId: saved.id }, 'POST')).toMatchObject({ healthy: false });
});

test('重新载入冲突的模板时可取消回原按钮，确认重载后按服务器的启用状态继续编辑', async ({ consolePage: page }) => {
  const { current, edit } = await configuration(page);
  const form = await edit(current('base'), '模板配置');
  const enabled = form.getByRole('switch', { name: '启用' });
  const submit = form.getByRole('button', { name: '发布', exact: true });
  await enabled.click();
  await interrupt(page, /\/sandbox\/config\/templates\/base\/versions\/1$/, 'response', 'PUT');
  await publish(page, form, false);
  await expect(form.getByRole('alert').first()).toBeVisible();
  await expect(submit).toBeEnabled();
  await expect(enabled).not.toBeChecked();
  await enabled.click();
  await publish(page, form, false);
  const reload = form.getByRole('button', { name: '重新载入最新配置' });
  await expect(reload).toBeEnabled();
  await expect(submit).toBeDisabled();
  await reload.press('Enter');
  const confirm = page.getByRole('dialog', { name: '重新载入最新配置？' });
  await confirm.getByRole('button', { name: '继续编辑' }).click();
  await expect(confirm).toBeHidden();
  await expect(enabled).toBeChecked();
  await expect(reload).toBeFocused();
  await page.keyboard.press('Enter');
  await confirm.getByRole('button', { name: '放弃草稿并载入' }).click();
  await expect(reload).toBeHidden();
  await expect(enabled).not.toBeChecked();
  await expect(submit).toBeEnabled();
  await expect(form.getByRole('alert').filter({ hasText: '配置已被他人更新' })).toHaveCount(0);
  await enabled.click();
  await publish(page, form);
  await expect(current('base')).toContainText('启用');
});

test('极窄屏切换模板、资源和执行路由，编码校验与关闭编辑不产生横向滚动', async ({ consolePage: page }) => {
  const { main } = await configuration(page);
  await page.setViewportSize({ width: 320, height: 760 });
  for (const [tab, opener] of [
    ['模板配置', '新建模板'],
    ['资源配置', '新建资源配置'],
    ['执行路由', '新建执行路由']
  ]) {
    await main.getByRole('tab', { name: tab, exact: true }).click();
    const button = main.getByRole('button', { name: opener });
    await button.click();
    const dialog = page.getByRole('dialog', { name: '新建' + tab, exact: true });
    const body = dialog.locator('.ant-drawer-body');
    const checkWidth = () =>
      expect
        .poll(() => body.evaluate((el) => el.scrollWidth - el.clientWidth), { message: tab })
        .toBeLessThanOrEqual(1);
    await expect(dialog.locator('#code')).toBeVisible();
    await checkWidth();
    await dialog.getByRole('button', { name: '发布', exact: true }).click();
    await expect(dialog.locator('#code')).toBeFocused();
    await expect(dialog.getByText('请输入配置编码')).toBeVisible();
    await checkWidth();
    await dialog.getByRole('button', { name: '关闭编辑' }).click();
    await expect(dialog).toBeHidden();
    await expect(button).toBeFocused();
  }
});
