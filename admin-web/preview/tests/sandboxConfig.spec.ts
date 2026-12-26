import { createHash } from 'node:crypto';
import { expect, type Locator, type Page } from '@playwright/test';
import { createSandboxConfig } from '../mocks/sandboxConfig';
import { choose, openMenu, selectMenu, test } from './console';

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
  const credentials = {
    requireScoped: () => {
      throw new Error('本地路由无需凭据');
    }
  };
  const first = createSandboxConfig(credentials, '10');
  const second = createSandboxConfig(credentials, '21');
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
  const put = (version: number, expectedVersionNo: string, ttlSeconds: string, enabled = true) =>
    first.handle({
      method: 'PUT',
      path: '/sandbox/config/profiles/standard/versions/' + version,
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal,
      body: {
        metadataScope: 'APP',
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
  await put(1, '1', '3600', false);
  expect(() => first.configuration(selection)).toThrow('所选配置不可用');
  expect(second.configuration(selection).profile.enabled).toBe(true);
});
