import { expect, test, type Page, type Route } from '@playwright/test';
import type { AiManagedModel, AiModelConfig, AiModelRevision } from '../../packages/platform-console/src/entities/ai/modelTypes';

// Controlled API fixture: browser interactions and request contracts, not gateway acceptance.
for (const viewport of [{ width: 1280, height: 900 }, { width: 320, height: 780 }]) {
  test(`manages App models and selects the saved model in a scene at ${viewport.width}px`, async ({ page }, testInfo) => {
    page.setDefaultTimeout(10000);
    await page.setViewportSize(viewport);
    const errors: string[] = [];
    page.on('pageerror', error => errors.push(error.message));
    const state = await installFixture(page);
    await page.goto('/platform/ai/models');
    await expect(page.getByRole('heading', { name: 'AI 模型管理' })).toBeVisible();
    await expect(page.getByText('Deployment Model', { exact: true })).toBeVisible();
    await expect(page.getByLabel('供应商', { exact: true })).toHaveCount(0);

    await page.getByRole('button', { name: '从模型网关同步' }).click();
    await expect(page.getByText('Gateway Shared Model', { exact: true })).toBeVisible();
    expect(state.syncRequests).toBe(1);

    await page.getByRole('button', { name: '新增模型' }).click();
    const editor = page.getByRole('dialog', { name: '新增模型', exact: true });
    await editor.getByLabel('模型编码', { exact: true }).fill('browser-model');
    await editor.getByLabel('网关模型名称', { exact: true }).fill('gateway-browser');
    await editor.getByLabel('最大输入 Token', { exact: true }).fill('8000');
    await editor.getByLabel('最大输出 Token', { exact: true }).fill('1000');
    await editor.getByRole('button', { name: /^取\s*消$/ }).click();
    const discard = page.getByRole('dialog', { name: '放弃未保存的修改？', exact: true });
    await expect(discard).toBeVisible();
    await discard.getByRole('button', { name: '继续编辑' }).click();
    await expect(editor.getByLabel('模型编码', { exact: true })).toHaveValue('browser-model');
    await editor.getByRole('button', { name: '保存模型' }).dblclick({ delay: 15 });
    await expect(editor.getByText(/受控保存失败/)).toBeVisible();
    expect(state.createBodies).toHaveLength(1);
    await expect(editor.getByLabel('网关模型名称', { exact: true })).toHaveValue('gateway-browser');
    await editor.getByRole('button', { name: '保存模型' }).click();
    await expect(editor).not.toBeVisible();
    expect(state.createBodies).toHaveLength(2);
    expect(state.createBodies[1]).toEqual({ code: 'browser-model', modelName: 'gateway-browser', maxInputTokens: 8000, maxOutputTokens: 1000,
      inputModalities: ['TEXT'], imageInputTokenReserve: 4096, audioInputTokenReserve: 8192, enabled: true });

    await page.getByRole('button', { name: '编辑 browser-model', exact: true }).click();
    const edit = page.getByRole('dialog', { name: '编辑模型 · browser-model' });
    await expect(edit.getByLabel('模型编码', { exact: true })).toBeDisabled();
    await edit.getByLabel('网关模型名称', { exact: true }).fill('gateway-browser-updated');
    await edit.getByRole('button', { name: '保存模型' }).click();
    await expect(edit).not.toBeVisible();
    expect(state.updateBodies[0]).toMatchObject({ modelName: 'gateway-browser-updated', expectedVersionNo: '9007199254740993' });

    await page.getByRole('button', { name: '修订历史 browser-model' }).click();
    const history = page.getByRole('dialog', { name: '模型修订 · browser-model' });
    await expect(history.getByText('9007199254740995', { exact: true }).first()).toBeVisible();
    await history.getByRole('button', { name: '查看配置' }).first().click();
    await expect(history.getByText('gateway-browser-updated', { exact: true }).last()).toBeVisible();
    await history.getByRole('button', { name: /^关\s*闭$/ }).last().click();
    await expect(page.getByRole('button', { name: '修订历史 browser-model' })).toBeFocused();
    await page.evaluate(() => window.scrollTo(0, 0));
    await page.screenshot({ path: testInfo.outputPath(`models-${viewport.width}.png`), fullPage: true });

    await page.getByRole('button', { name: '停用 browser-model', exact: true }).click();
    await page.getByRole('button', { name: '确认停用' }).click();
    await expect.poll(() => state.models[0]?.enabled).toBe(false);
    await openScene(page);
    await openModelOptions(page);
    await expect(page.locator('.ant-select-item-option-content').filter({ hasText: 'gateway-browser-updated' })).toHaveCount(0);
    await page.keyboard.press('Escape');
    await page.goto('/platform/ai/models');
    await page.getByRole('button', { name: '启用 browser-model', exact: true }).click();
    await expect.poll(() => state.models[0]?.enabled).toBe(true);
    await openScene(page);
    await openModelOptions(page);
    await page.locator('.ant-select-item-option-content').filter({ hasText: 'gateway-browser-updated · browser-model' }).click();
    await page.getByRole('button', { name: '保存模型', exact: true }).click();
    await expect.poll(() => state.useCase.modelProfileCode).toBe('browser-model');
    expect(state.selectionBodies).toEqual([{ modelProfileCode: 'browser-model', expectedUseCaseVersionNo: '1' }]);
    await expect(page.getByText('模型配置已保存', { exact: true })).toBeVisible();
    await expect(page.locator('.ant-select-dropdown:visible')).toHaveCount(0);
    await page.screenshot({ path: testInfo.outputPath(`scene-${viewport.width}.png`), fullPage: true });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    expect(errors).toEqual([]);
  });
}
async function openModelOptions(page: Page) {
  const select = page.getByRole('combobox', { name: '选择模型' });
  await expect(select).toBeEnabled();
  await select.focus();
  await select.press('ArrowDown');
}
async function openScene(page: Page) {
  await page.goto('/platform/ai/use-cases');
  await page.getByRole('button', { name: /查\s*看/ }).click();
  await expect(page.getByRole('dialog', { name: '用例 browser-scene', exact: true })).toBeVisible();
}
async function installFixture(page: Page) {
  const tenant = { tenantId: '101', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '浏览器受控管理租户', tenantVersion: '1' };
  const me = { app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '1' }, tenant,
    principal: { principalType: 'SYS_USER', principalId: '9007199254740995', displayName: '受控模型管理员', userType: 'INTERNAL' },
    roleCodes: ['SUPER_ADMIN'], permissionCodes: ['ai:model:read', 'ai:model:write', 'ai:model:disable', 'ai:use-case:read', 'ai:use-case:write'],
    dataScopes: [{ resourceCode: 'ai:model', scopeType: 'ALL', bindingId: null }], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' };
  await page.addInitScript(me => {
    localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001', version: 'ai-model-browser' }));
    sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({ sessionVersion: 'ai-model-browser', me }));
  }, me);
  const deployment = { code: 'deployment', providerCode: 'gateway', modelName: 'Deployment Model', inputModalities: ['TEXT'], maxInputTokens: 16000,
    maxOutputTokens: 2000, imageInputTokenReserve: 4096, audioInputTokenReserve: 8192 };
  const gatewayModel = { ...deployment, code: 'gateway-shared', modelName: 'Gateway Shared Model' };
  const now = '2026-10-15T00:00:00Z';
  const useCase = { useCaseCode: 'browser-scene', executionMode: 'SYNC', allowRawInput: false, modelProfileCode: 'deployment', activeTemplateVersion: 1,
    enabled: true, versionNo: '1', createdAt: now, updatedAt: now };
  const template = { templateVersion: 1, systemPromptTemplate: 'System', userPromptTemplate: '{{text}}', variableSchemaJson: '{}', outputJsonSchema: '{}',
    temperature: '0.1', maxOutputTokens: 200, status: 'ACTIVE', versionNo: '1', createdAt: now, updatedAt: now };
  const state = { syncRequests: 0, models: [] as AiManagedModel[], revisions: [] as AiModelRevision[], createBodies: [] as AiModelConfig[],
    updateBodies: [] as Record<string, unknown>[], selectionBodies: [] as Record<string, unknown>[], useCase };
  const detail = () => ({ useCaseCode: useCase.useCaseCode, sharedUseCase: { ...useCase }, tenantUseCase: { ...useCase }, sharedTemplates: [template], tenantTemplates: [template] });
  function revision(model: AiManagedModel, action: AiModelRevision['action']) {
    state.revisions.unshift({ ...model, action, actorId: '9007199254740995', occurredAt: now });
  }
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url()); const method = route.request().method(); const path = url.pathname;
    if (method === 'GET' && path === '/api/v1/auth/me') return json(route, me);
    if (method === 'GET' && path === '/api/v1/auth/tenants') return json(route, [tenant]);
    if (method === 'GET' && path === '/api/v1/installed-resources') return json(route, []);
    if (method === 'GET' && path === '/api/v1/ai/models/deployment-defaults') return json(route, [deployment]);
    if (method === 'GET' && path === '/api/v1/ai/models/gateway') return json(route, pageResult(state.syncRequests ? [gatewayModel] : []));
    if (method === 'POST' && path === '/api/v1/ai/models/gateway/sync') {
      expect(route.request().postData()).toBeNull();
      const alreadySynced = state.syncRequests++ > 0;
      return json(route, { imported: alreadySynced ? 0 : 1, skipped: alreadySynced ? 1 : 0 });
    }
    if (method === 'GET' && path === '/api/v1/ai/models') return json(route, pageResult(state.models));
    if (method === 'POST' && path === '/api/v1/ai/models') {
      const body = route.request().postDataJSON() as AiModelConfig; state.createBodies.push(body);
      if (state.createBodies.length === 1) { await new Promise(resolve => setTimeout(resolve, 350));
        return route.fulfill({ status: 409, contentType: 'application/json', body: JSON.stringify({ success: false, code: 'CONTROLLED_FAILURE', message: '受控保存失败' }) }); }
      const model = { ...body, versionNo: '9007199254740993', createdAt: now, updatedAt: now };
      state.models.push(model); revision(model, 'CREATE'); return json(route, model);
    }
    if (method === 'PUT' && path === '/api/v1/ai/models/browser-model') {
      const body = route.request().postDataJSON() as Record<string, unknown>; state.updateBodies.push(body);
      expect(body.expectedVersionNo).toBe(state.models[0].versionNo);
      state.models[0] = { ...state.models[0], modelName: String(body.modelName), versionNo: '9007199254740994', updatedAt: now };
      revision(state.models[0], 'UPDATE'); return json(route, state.models[0]);
    }
    if (method === 'GET' && path === '/api/v1/ai/models/browser-model/revisions') return json(route, pageResult(state.revisions));
    if (method === 'POST' && /\/ai\/models\/browser-model\/(enable|disable)$/.test(path)) {
      expect(route.request().postDataJSON()).toEqual({ expectedVersionNo: state.models[0].versionNo });
      state.models[0] = { ...state.models[0], enabled: path.endsWith('/enable'), versionNo: String(BigInt(state.models[0].versionNo) + 1n) };
      revision(state.models[0], state.models[0].enabled ? 'ENABLE' : 'DISABLE'); return json(route, state.models[0]);
    }
    if (method === 'GET' && path === '/api/v1/ai/model-profiles') return json(route, pageResult([deployment,
      ...(state.syncRequests ? [gatewayModel] : []),
      ...state.models.filter(model => model.enabled).map(model => ({ ...model, providerCode: 'gateway' }))]));
    if (method === 'GET' && path === '/api/v1/ai/use-cases') return json(route, [{ useCaseCode: useCase.useCaseCode, executionMode: 'SYNC', modelProfileCode: useCase.modelProfileCode,
      activeTemplateVersion: 1, enabled: true, scope: 'TENANT_OVERRIDE', hasTenantOverride: true }]);
    if (method === 'GET' && path === '/api/v1/ai/use-cases/browser-scene') return json(route, detail());
    if (method === 'PUT' && path === '/api/v1/ai/use-cases/browser-scene/model-profile') {
      const body = route.request().postDataJSON() as Record<string, unknown>; state.selectionBodies.push(body);
      useCase.modelProfileCode = String(body.modelProfileCode); useCase.versionNo = '2'; return json(route, detail());
    }
    throw new Error(`Unhandled controlled model catalog API: ${method} ${path}${url.search}`);
  });
  return state;
}
function pageResult(items: unknown[]) { return { items, total: String(items.length), pageNo: 1, pageSize: 20, totalPages: items.length ? '1' : '0', hasNext: false }; }
function json(route: Route, data: unknown) { return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data }) }); }
