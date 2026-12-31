import { createHash } from 'node:crypto';
import { expect } from '@playwright/test';
import { choose, openMenu, switchTenant, test } from './console';
import { holdRequest } from './mockTransport';
import { createAi, createAiCatalog, createModelGateway } from '../mocks/ai';
import type { Fields } from '../mocks/runtime';

test('App 共享提示词在两个租户的历史一致，覆盖只属于当前租户，移除后回到共享版本', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/use-cases');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'document-summary' });
  const open = () => row.getByText('查看').click();
  const drawer = page.getByRole('dialog').last();
  const click = (name: string) => drawer.getByText(name, { exact: true }).click();
  const close = async () => {
    const count = await page.getByRole('dialog').count();
    await drawer.getByRole('button', { name: '关闭' }).last().click();
    await expect(page.getByRole('dialog')).toHaveCount(count - 1);
    if (count === 1) await expect(row.getByRole('button', { name: '查看' })).toBeFocused();
  };
  const prompt = drawer.locator('#systemPromptTemplate');
  const shared = '本应用共享的校订版本';
  const personal = '仅演示租户的日常核对';
  async function activate(text: string) {
    await prompt.fill(text);
    await click('保存草稿');
    await click('激活草稿');
    await expect(drawer.getByText('激活草稿', { exact: true })).toHaveCount(0);
  }
  await open();
  await click('编辑 App 共享');
  await click('新建共享草稿');
  await activate(shared);
  await click('编辑租户覆盖');
  await click('创建租户覆盖');
  await expect(prompt).toHaveValue(shared);
  await activate(personal);
  await click('当前租户历史');
  await expect(drawer).toContainText(personal);
  await close();
  await close();
  await expect(row).toContainText('租户覆盖');
  await switchTenant(page, '研发租户');
  await expect(row).toContainText('App 共享');
  await open();
  await click('App共享历史');
  await expect(drawer).toContainText(shared);
  await expect(drawer).not.toContainText(personal);
  await close();
  await click('创建租户覆盖');
  await expect(prompt).toHaveValue(shared);
  await activate('仅研发租户');
  await close();
  await switchTenant(page, '演示租户');
  await expect(row).toContainText('租户覆盖');
  await open();
  await click('新建草稿');
  await expect(prompt).toHaveValue(personal);
  await click('移除覆盖');
  await page.getByText('确认移除', { exact: true }).click();
  await expect(row).toContainText('App 共享');
});

test('同步网关和管理模型修改对同 App 的已访问租户即时可见，修订与停启共用同一版本', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  const main = page.locator('main');
  const dialog = page.getByRole('dialog').last();
  const modelCode = 'common-scope-check';
  const search = async () => {
    await main.getByLabel('搜索模型').fill(modelCode);
    await main.getByText('查询', { exact: true }).click();
    await expect(main.getByLabel('搜索模型')).toHaveValue(modelCode);
  };
  await switchTenant(page, '研发租户');
  await search();
  await expect(main.getByRole('region', { name: 'App 管理模型' }).locator('tr[data-row-key]')).toHaveCount(0);
  await switchTenant(page, '演示租户');
  await main.getByText('从模型网关同步').click();
  const imported = main.getByRole('row').filter({ hasText: 'demo-vision' });
  await expect(imported).toHaveCount(1);
  await main.getByText('新增模型').click();
  await dialog.getByLabel('模型编码', { exact: true }).fill(modelCode);
  await dialog.getByLabel('网关模型名称').fill('scope-review');
  await dialog.getByText('保存模型').click();
  await expect(dialog).toHaveCount(0);
  await switchTenant(page, '研发租户');
  await expect(imported).toHaveCount(1);
  await search();
  await main.getByRole('button', { name: '编辑 ' + modelCode }).click();
  await expect(dialog.getByLabel('网关模型名称')).toHaveValue('scope-review');
  await dialog.getByLabel('网关模型名称').fill('scope-edited');
  await dialog.getByText('保存模型').click();
  await main.getByRole('button', { name: '停用 ' + modelCode }).click();
  await page.getByText('确认停用').click();
  const enable = main.getByRole('button', { name: '启用 ' + modelCode });
  await expect(enable).toBeVisible();
  await switchTenant(page, '演示租户');
  await search();
  await enable.click();
  await expect(main.getByRole('button', { name: '停用 ' + modelCode })).toBeVisible();
  await main.getByRole('button', { name: '修订历史 ' + modelCode }).click();
  await expect(dialog).toContainText('共 4 条');
  await dialog.getByText('查看配置').first().click();
  await expect(dialog).toContainText('scope-edited');
});

test('两个 App 隔离同名模型、用例及历史，网关条目全局可见', async () => {
  const gateway = createModelGateway();
  function forApp(appId: string) {
    const ai = createAi('100', createAiCatalog(appId, gateway), () => true);
    const call = (path: string, method = 'GET', body: Fields = {}, query = {}) =>
      ai.handle({
        path,
        method,
        body,
        params: new URLSearchParams(query),
        headers: new Headers(),
        signal: new AbortController().signal
      });
    const model = { ...ai.profiles()[0], code: 'app-test', modelName: 'only-' + appId };
    const code = 'scoped-review';
    const create = () => {
      call('/ai/models', 'POST', model);
      call('/ai/use-cases', 'POST', {
        ownerScope: 'APP',
        useCaseCode: code,
        executionMode: 'SYNC',
        allowRawInput: false,
        modelProfileCode: model.code,
        systemPromptTemplate: 'App ' + appId,
        userPromptTemplate: '核对',
        variableSchemaJson: '{}',
        outputJsonSchema: '{}',
        temperature: '0.2',
        maxOutputTokens: 2048
      });
    };
    const history = () =>
      call('/metadata-changes/AI_PROMPT/' + code + '/revisions', 'GET', {}, { metadataScope: 'APP' });
    return { call, create, history, profiles: ai.profiles };
  }
  const a = forApp('10');
  const b = forApp('20');
  a.create();
  expect(b.profiles().some((m) => m.code === 'app-test')).toBe(false);
  expect(() => b.history()).toThrow();
  b.create();
  expect(await a.history()).toMatchObject({ items: [{ identity: { appId: '10', scope: 'APP' } }] });
  expect(await b.history()).toMatchObject({ items: [{ identity: { appId: '20', scope: 'APP' } }] });
  const read = '/ai/use-cases/scoped-review';
  expect(a.call(read)).toMatchObject({ sharedTemplates: [{ systemPromptTemplate: 'App 10', status: 'DRAFT' }] });
  expect(b.call(read)).toMatchObject({ sharedTemplates: [{ systemPromptTemplate: 'App 20', status: 'DRAFT' }] });
  expect(() =>
    a.call(read + '/shared-draft', 'PUT', {
      expectedUseCaseVersionNo: '0',
      expectedTemplateVersionNo: '0',
      modelProfileCode: 'app-test',
      allowRawInput: true,
      systemPromptTemplate: '拒绝的草稿',
      userPromptTemplate: '禁止覆盖',
      variableSchemaJson: '{}',
      outputJsonSchema: '{}',
      temperature: '0.5',
      maxOutputTokens: 100
    })
  ).toThrow('允许原文时必须声明敏感权限码');
  expect(a.call(read)).toMatchObject({
    sharedUseCase: { versionNo: '0', allowRawInput: false },
    sharedTemplates: [{ systemPromptTemplate: 'App 10', status: 'DRAFT', versionNo: '0' }]
  });
  a.call(read + '/shared-templates/1/activate', 'POST', {
    expectedUseCaseVersionNo: '0',
    expectedTemplateVersionNo: '0'
  });
  expect(a.call(read)).toMatchObject({ sharedTemplates: [{ status: 'ACTIVE' }] });
  expect(b.call(read)).toMatchObject({ sharedTemplates: [{ status: 'DRAFT' }] });
  b.call('/ai/models/app-test/disable', 'POST', { expectedVersionNo: '1' });
  expect(a.profiles().find((m) => m.code === 'app-test')?.modelName).toBe('only-10');
  expect(b.profiles().some((m) => m.code === 'app-test')).toBe(false);
  a.call('/ai/models/gateway/sync', 'POST');
  expect(b.profiles().some((m) => m.code === 'demo-vision')).toBe(true);
});

test('租户草稿与新建共用敏感权限、温度、提示词及 JSON 校验，纠正后保存和激活保留全部编辑', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/ai/use-cases');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'task-review' });
  await row.getByText('查看').click();
  const drawer = page.getByRole('dialog').last();
  const click = (name: string) => drawer.getByText(name, { exact: true }).click();
  const field = (name: string) => drawer.locator('#' + name);
  await click('新建草稿');
  await choose(page, field('executionMode'), '同步');
  await field('allowRawInput').click();
  await field('requiredSensitivePermission').fill('   ');
  await field('temperature').fill('0x1');
  await field('systemPromptTemplate').fill('   ');
  await field('userPromptTemplate').fill('草稿中保留的内容');
  await field('variableSchemaJson').fill('[]');
  await field('outputJsonSchema').fill('{');
  await click('保存草稿');
  await expect(field('requiredSensitivePermission')).toBeFocused();
  for (const name of [
    'requiredSensitivePermission',
    'temperature',
    'systemPromptTemplate',
    'variableSchemaJson',
    'outputJsonSchema'
  ])
    await expect(field(name)).toHaveAttribute('aria-invalid', 'true');
  await expect(field('userPromptTemplate')).toHaveValue('草稿中保留的内容');
  await expect(drawer.getByRole('button', { name: '激活草稿' })).toBeDisabled();
  await field('allowRawInput').click();
  await expect(field('requiredSensitivePermission')).not.toHaveAttribute('aria-invalid', 'true');
  await field('allowRawInput').click();
  await field('requiredSensitivePermission').fill('  reports:source:read  ');
  await field('temperature').fill('2.1');
  await field('variableSchemaJson').fill('{}');
  await field('outputJsonSchema').fill('{"type":"object"}');
  await field('systemPromptTemplate').fill('归纳已授权的任务');
  await click('保存草稿');
  await expect(field('temperature')).toBeFocused();
  await field('temperature').fill('2');
  await field('maxOutputTokens').fill('2147483648');
  await click('保存草稿');
  await expect(field('maxOutputTokens')).toBeFocused({ timeout: 2400 });
  await expect(field('maxOutputTokens')).toHaveValue('2147483648');
  await expect(field('maxOutputTokens')).toHaveAttribute('aria-invalid', 'true');
  await field('maxOutputTokens').fill('512');
  await click('保存草稿');
  await click('激活草稿');
  await expect(drawer.getByText('新建草稿', { exact: true })).toBeVisible();
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(row).toContainText('同步');
  await row.getByText('查看').click();
  await expect(field('requiredSensitivePermission')).toHaveValue('reports:source:read');
  await expect(field('temperature')).toHaveValue('2');
  await expect(field('maxOutputTokens')).toHaveValue('512');
  await expect(field('userPromptTemplate')).toHaveValue('草稿中保留的内容');
});

test('共享提示词历史用真实发布动作，保护未保存输入并仅比较提示词内容', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/use-cases');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'document-summary' });
  await row.getByText('查看').click();
  const owner = page.getByRole('dialog', { name: '用例 document-summary' });
  const action = (name: string) => owner.getByRole('button', { name });
  await expect(action('当前租户历史')).toHaveCount(0);
  await action('编辑 App 共享').click();
  await action('新建共享草稿').click();
  const prompt = owner.locator('#systemPromptTemplate');
  const updated = '仅提取履约截止日期和文档标题';
  await prompt.fill(updated);
  const open = action('App共享历史');
  const history = page.getByRole('dialog', { name: '提示词版本 · document-summary' });
  const revision = (num: number) => history.getByRole('button', { name: '查看版本 ' + num, exact: true });
  const publish = history.getByRole('button', { name: '发布提示词', exact: true });
  const close = async () => {
    await history.getByRole('button', { name: '关闭' }).last().click();
    await expect(history).toBeHidden();
    await expect(open).toBeFocused();
  };
  await open.click();
  await expect(revision(2)).toContainText('草稿');
  await expect(revision(1)).toContainText('当前生效');
  await expect(publish).toBeDisabled();
  await expect(history).toContainText('有未保存的修改');
  await close();
  await expect(prompt).toHaveValue(updated);
  await action('保存草稿').click();
  await expect(action('激活草稿')).toBeEnabled();
  await open.click();
  await expect(publish).toBeEnabled();
  for (const version of [1, 2]) {
    await history.getByRole('checkbox', { name: '选择版本 ' + version + ' 参与比较' }).check();
  }
  await history.getByRole('button', { name: '比较所选版本' }).click();
  const changes = history.getByRole('region', { name: '版本差异' });
  await expect(changes).toContainText(updated);
  await expect(changes.locator('tr[data-row-key] td:first-child')).toHaveText(['系统提示词']);
  await revision(2).click();
  await publish.click();
  const confirm = page.getByRole('dialog', { name: '确认发布提示词' });
  const submit = confirm.getByRole('button', { name: '确认发布提示词' });
  await expect(submit).toBeDisabled();
  await confirm.getByLabel('操作原因').fill('审查新的摘要规则');
  await submit.click();
  await expect(confirm).toBeHidden();
  await expect(revision(2)).toContainText('当前生效');
  await expect(revision(1)).toContainText('已退役');
  await expect(publish).toBeDisabled();
  await expect(history).toContainText('当前版本状态不允许此操作');
  await close();
  await expect(action('新建共享草稿')).toBeEnabled();
  await expect(prompt).toHaveValue(updated);
  await expect(prompt).toBeDisabled();
});

test('租户覆盖停用后历史仍保留激活版本但不再标记当前生效，重新启用恢复', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/use-cases');
  await page.locator('main tr[data-row-key]').filter({ hasText: 'task-review' }).getByText('查看').click();
  const owner = page.getByRole('dialog', { name: '用例 task-review' });
  const history = page.getByRole('dialog', { name: '提示词版本 · task-review' });
  const revision = history.getByRole('button', { name: '查看版本 1', exact: true });
  await expect(owner.getByRole('button', { name: 'App共享历史' })).toHaveCount(0);
  for (const enabled of [false, true]) {
    const action = (name: string) => owner.getByRole('button', { name });
    await action(enabled ? '启用覆盖' : '停用覆盖').click();
    await expect(action(enabled ? '停用覆盖' : '启用覆盖')).toBeEnabled();
    await action('当前租户历史').click();
    if (enabled) await expect(revision).toContainText('当前生效');
    else await expect(revision).not.toContainText('当前生效');
    await expect(revision).toContainText('已启用');
    await expect(history.getByRole('button', { name: '发布提示词' })).toBeDisabled();
    await history.getByRole('button', { name: '关闭' }).last().click();
    await expect(history).toBeHidden();
  }
});

test('共享提示词发布时重新核对管理范围、当前草稿以及保存的精确数值', async () => {
  let admin = true;
  const ai = createAi(
    '101',
    createAiCatalog('20', createModelGateway()),
    (permission, adminOnly) => permission === 'ai:use-case:publish' && (!adminOnly || admin)
  );
  const call = (path: string, method = 'GET', body: Fields = {}) =>
    ai.handle({
      path,
      method,
      body,
      params: new URLSearchParams({ metadataScope: 'APP' }),
      headers: new Headers(),
      signal: new AbortController().signal
    });
  const owner = '/ai/use-cases/document-summary';
  const history = '/metadata-changes/AI_PROMPT/document-summary/revisions';
  type Version = {
    id: string;
    contentRevision: string;
    snapshot: { schemaVersion: number; canonicalJson: string; digest: string };
  };
  const latest = async () => ((await call(history)) as { items: Version[] }).items[0];
  const useCase = () => (call(owner) as { sharedUseCase: { versionNo: string } }).sharedUseCase;
  call(owner + '/shared-draft', 'POST', { expectedUseCaseVersionNo: useCase().versionNo });
  const original = await latest();
  const publication = history + '/' + original.id + '/publication';
  const publish = (expectedContentRevision: string) =>
    call(publication, 'POST', { expectedContentRevision, action: 'PUBLISH', reason: '复核范围和变更' });
  expect(call(publication)).toMatchObject({ actions: [{ available: true, label: '发布提示词' }] });
  admin = false;
  expect(call(publication)).toMatchObject({ actions: [{ available: false, reason: '缺少资源操作权限或管理范围' }] });
  expect(() => publish(original.contentRevision)).toThrow('缺少资源操作权限或管理范围');
  admin = true;
  const temperature = '0.200000000000000003';
  call(owner + '/shared-draft', 'PUT', {
    expectedTemplateVersionNo: '0',
    expectedUseCaseVersionNo: useCase().versionNo,
    modelProfileCode: 'structured',
    allowRawInput: false,
    executionMode: 'SYNC',
    systemPromptTemplate: '仅提取标题',
    userPromptTemplate: '核对文件',
    variableSchemaJson: '{"type":"object"}',
    outputJsonSchema: '{}',
    temperature,
    maxOutputTokens: 1024
  });
  const saved = await latest();
  const { schemaVersion, canonicalJson, digest } = saved.snapshot;
  expect(digest).toBe(
    createHash('sha256')
      .update(schemaVersion + '\n' + canonicalJson)
      .digest('hex')
  );
  expect(digest).not.toBe(original.snapshot.digest);
  const loaded = (await call(history + '/' + saved.id)) as Version;
  expect(loaded.snapshot).toEqual(saved.snapshot);
  expect(saved.id).toBe(original.id);
  expect(saved.snapshot.canonicalJson).toContain('"temperature":' + temperature);
  expect(JSON.parse(saved.snapshot.canonicalJson)).toMatchObject({
    variableSchemaJson: { type: 'object' },
    outputJsonSchema: {}
  });
  expect(() => publish(original.contentRevision)).toThrow('版本已变更');
  expect(await latest()).toMatchObject({ lifecycle: 'DRAFT', effective: false });
  publish(saved.contentRevision);
  expect(await latest()).toMatchObject({ lifecycle: 'ACTIVE', effective: true, snapshot: saved.snapshot });
});

test('激活共享模板时锁定提交，回执已到而列表刷新尚未结束时可用 Escape 关闭并返回原行', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/ai/use-cases');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'document-summary' });
  const view = row.getByRole('button', { name: '查看' });
  await view.click();
  const drawer = page.getByRole('dialog', { name: '用例 document-summary' });
  const create = drawer.getByRole('button', { name: '新建共享草稿' });
  const activate = drawer.getByRole('button', { name: '激活草稿' });
  await drawer.getByText('编辑 App 共享').click();
  await create.click();
  const prompt = '已激活后允许独立刷新';
  await drawer.locator('#systemPromptTemplate').fill(prompt);
  await drawer.getByText('保存草稿', { exact: true }).click();
  await expect(activate).toBeEnabled();
  const refresh = await holdRequest(page, /\/ai\/use-cases$/, 'GET');
  const commit = await holdRequest(page, /\/shared-templates\/\d+\/activate$/, 'POST');
  await activate.click();
  try {
    await expect(activate).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(drawer).toBeVisible();
    await commit();
    await expect(create).toBeVisible();
    await expect(create).toBeEnabled({ timeout: 2400 });
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden({ timeout: 2600 });
  } finally {
    await refresh();
  }
  await expect(view).toBeFocused();
  await view.press('Enter');
  await drawer.getByText('编辑 App 共享').click();
  await expect(create).toBeVisible();
  await drawer.getByText('App共享历史').click();
  await expect(page.getByRole('dialog').last()).toContainText(prompt);
});

for (const [name, endpoint] of [
  ['App 管理模型', /\/ai\/models$/],
  ['全局网关模型', /\/ai\/models\/gateway$/]
] as const) {
  test(name + '切换每页条数后视口跟随键盘焦点，鼠标切回时保留另一个目录的页码', async ({ consolePage: page }) => {
    await openMenu(page, '/platform/ai/models');
    await page.setViewportSize({ width: 320, height: 568 });
    const list = page.getByRole('region', { name });
    const other = page.getByRole('region', { name: name === 'App 管理模型' ? '全局网关模型' : 'App 管理模型' });
    const size = list.getByRole('combobox', { name: '每页条数' });
    const rows = list.locator('tr[data-row-key]');
    await other.locator('.ant-pagination-item-2').click();
    await expect(other.locator('tr[data-row-key]')).toHaveCount(2);
    await expect(rows).toHaveCount(20);
    const resume = await holdRequest(page, endpoint, 'GET');
    try {
      await size.press('ArrowDown');
      await page.keyboard.press('ArrowDown');
      await page.keyboard.press('Enter');
      await expect(list).toHaveAttribute('aria-busy', 'true');
      await expect(rows).toHaveCount(0);
    } finally {
      await resume();
    }
    await expect(rows).toHaveCount(22);
    await expect(size).toBeFocused();
    await expect(list.locator('.ant-pagination-options')).toBeInViewport({ ratio: 1 });
    await choose(page, size, '20 条/页');
    await expect(rows).toHaveCount(20);
    await expect(list).toBeFocused();
    await expect(rows.first()).toBeInViewport();
    await expect(other.locator('tr[data-row-key]')).toHaveCount(2);
    await expect(other.locator('.ant-pagination-item-active')).toHaveText('2');
  });
}

for (const width of [1440, 820, 390, 320]) {
  test('查看模型修订后直接读到完整配置，返回原修订并能用键盘重看 · ' + width, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/ai/models');
    await page.setViewportSize({ width, height: width < 480 ? 568 : 900 });
    const list = page.getByRole('region', { name: 'App 管理模型' });
    await list.locator('.ant-pagination-next').click();
    const open = list.getByRole('button', { name: '修订历史 workspace-20' });
    await open.click();
    const drawer = page.getByRole('dialog', { name: /模型修订/ });
    const rows = drawer.locator('tr[data-row-key]');
    await expect(rows).toHaveCount(20);
    for (const index of [0, 9, 9, 19]) {
      const show = rows.nth(index).getByRole('button', { name: '查看配置' });
      if (!index) await show.click();
      else await show.press('Enter');
      const title = '修订 ' + (22 - index) + ' 完整配置';
      await expect(drawer.getByText(title, { exact: true })).toBeInViewport({ ratio: 1 });
      const details = drawer.getByRole('region', { name: title });
      await expect(details).toBeFocused();
      await expect(details).toContainText('workspace-20');
      await page.keyboard.press('Tab');
      const back = details.getByRole('button', { name: '返回修订记录' });
      await expect(back).toBeFocused();
      await page.keyboard.press('Enter');
      await expect(show).toBeFocused();
      await expect(show).toBeInViewport({ ratio: 1 });
    }
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(open).toBeFocused();
  });
}

test('模型修订抽屉切换每页条数时清空旧配置，关闭后保留模型列表页码', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  await page.setViewportSize({ width: 320, height: 568 });
  const list = page.getByRole('region', { name: 'App 管理模型' });
  await list.locator('.ant-pagination-next').click();
  const open = list.getByRole('button', { name: '修订历史 workspace-20' });
  await open.click();
  const drawer = page.getByRole('dialog', { name: /模型修订/ });
  const rows = drawer.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await rows.first().getByText('查看配置').click();
  await expect(drawer).toContainText('修订 22 完整配置');
  const size = drawer.getByRole('combobox', { name: '每页条数' });
  const resume = await holdRequest(page, /\/ai\/models\/workspace-20\/revisions$/, 'GET');
  try {
    await size.press('ArrowDown');
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
    await expect(drawer.getByRole('region', { name: '修订记录' })).toHaveAttribute('aria-busy', 'true');
    await expect(drawer).not.toContainText('完整配置');
    await expect(rows).toHaveCount(0);
  } finally {
    await resume();
  }
  await expect(rows).toHaveCount(22);
  await expect(size).toBeFocused();
  await expect(drawer.locator('.ant-pagination-options')).toBeInViewport({ ratio: 1 });
  await rows.last().getByText('查看配置').click();
  await expect(drawer).toContainText('修订 1 完整配置');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(open).toBeFocused();
  await expect(list.locator('.ant-pagination-item-active')).toHaveText('2');
});
