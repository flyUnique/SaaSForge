import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';
import { createAi, createAiCatalog, createModelGateway } from '../mocks/ai';
import type { Fields } from '../mocks/runtime';

const switchTo = (page: Page, name: string) => choose(page, page.getByRole('combobox', { name: '当前租户' }), name);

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
  await switchTo(page, '研发租户');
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
  await switchTo(page, '演示租户');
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
  };
  await switchTo(page, '研发租户');
  await search();
  await expect(main.getByRole('region', { name: 'App 管理模型' }).locator('tr[data-row-key]')).toHaveCount(0);
  await switchTo(page, '演示租户');
  await main.getByText('从模型网关同步').click();
  const imported = main.getByRole('row').filter({ hasText: 'demo-vision' });
  await expect(imported).toHaveCount(1);
  await main.getByText('新增模型').click();
  await dialog.getByLabel('模型编码', { exact: true }).fill(modelCode);
  await dialog.getByLabel('网关模型名称').fill('scope-review');
  await dialog.getByText('保存模型').click();
  await expect(dialog).toHaveCount(0);
  await switchTo(page, '研发租户');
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
  await switchTo(page, '演示租户');
  await search();
  await enable.click();
  await expect(main.getByRole('button', { name: '停用 ' + modelCode })).toBeVisible();
  await main.getByRole('button', { name: '修订历史 ' + modelCode }).click();
  await expect(dialog).toContainText('共 4 条');
  await dialog.getByText('查看配置').first().click();
  await expect(dialog).toContainText('scope-edited');
});

test('两个 App 隔离同名模型、用例及历史，网关条目全局可见', () => {
  const gateway = createModelGateway();
  function forApp(appId: string) {
    const ai = createAi('100', createAiCatalog(appId, gateway));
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
  expect(a.history()).toMatchObject({ items: [{ identity: { appId: '10', scope: 'APP' } }] });
  expect(b.history()).toMatchObject({ items: [{ identity: { appId: '20', scope: 'APP' } }] });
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
  await click('保存草稿');
  await click('激活草稿');
  await expect(drawer.getByText('新建草稿', { exact: true })).toBeVisible();
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(row).toContainText('同步');
  await row.getByText('查看').click();
  await expect(field('requiredSensitivePermission')).toHaveValue('reports:source:read');
  await expect(field('temperature')).toHaveValue('2');
  await expect(field('userPromptTemplate')).toHaveValue('草稿中保留的内容');
});
