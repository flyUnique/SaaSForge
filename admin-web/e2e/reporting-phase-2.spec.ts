import { expect, test, type Page, type Route } from '@playwright/test';

import type { ReportDefinitionPayload } from '../../packages/platform-console/src/entities/reporting/definitionTypes';
import type { ReportExpression, ReportScalar } from '../../packages/platform-console/src/entities/reporting/formulaTypes';
import { expectScriptBudget } from './scriptBudget';

test('only requests the native workbook after a successful design read', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const state = createReportingMockState();
  await installReportingApiMocks(page, state);
  await seedAuthenticatedSession(page);
  const nativeRequests: string[] = [];
  const editorRequests: string[] = [];
  page.on('request', request => {
    if (/UniverSpreadsheetCanvasAdapter|\/univer-|@univerjs|%40univerjs/i.test(request.url())) nativeRequests.push(request.url());
    if (/Report(Parameter|DatasetBinding|ResultSlot)Drawer\./.test(request.url())) editorRequests.push(request.url());
  });
  let reads = 0;
  await page.route('**/api/v1/reports/101/draft', route => {
    reads += 1;
    if (reads === 1) return route.fulfill({ status: 503, json: { success: false, code: 'SERVICE_UNAVAILABLE', message: '暂时不可用' } });
    return route.fallback();
  });

  await createMonthlySalesReport(page);
  const retry = page.getByRole('button', { name: '重试读取报表设计' });
  await expect(retry).toBeVisible();
  expect(nativeRequests).toEqual([]);
  await retry.click();
  const canvas = page.getByTestId('report-spreadsheet-canvas').locator('canvas:visible').first();
  await expect(canvas).toBeVisible();
  expect(nativeRequests.length).toBeGreaterThan(0);
  await expectScriptBudget(page, nativeRequests);
  const requestsAfterMount = nativeRequests.length;
  await page.getByRole('button', { name: '检查发布条件' }).click();
  await page.getByRole('button', { name: '设计画布' }).click();
  await expect(canvas).toBeVisible();
  expect(nativeRequests).toHaveLength(requestsAfterMount);
  expect(editorRequests).toEqual([]);
  await page.getByRole('button', { name: '新增参数' }).click();
  await expect(page.getByRole('textbox', { name: '参数键' })).toBeVisible();
  expect(editorRequests).toHaveLength(1);
  expect(editorRequests[0]).toContain('ReportParameterDrawer.');
  expect(reads).toBe(2);
  expect(state.createBodies).toHaveLength(1);
  expect(state.saveBodies).toHaveLength(0);
});

test('keeps the native report canvas usable at 320px and 1024px', async ({ page }) => {
  const state = createReportingMockState();
  await installReportingApiMocks(page, state);
  await seedAuthenticatedSession(page);
  await page.setViewportSize({ width: 320, height: 760 });
  await createMonthlySalesReport(page);

  const workbench = page.locator('.report-designer-main');
  const canvasHost = page.getByTestId('report-spreadsheet-canvas');
  const nativeCanvases = canvasHost.locator('canvas:visible');
  await expect(nativeCanvases.first()).toBeVisible();
  await expect.poll(() => nativeCanvases.evaluateAll((canvases) => {
    const visibleHeights = canvases.map((canvas) => {
      const { top, bottom } = canvas.getBoundingClientRect();
      return Math.min(bottom, window.innerHeight) - Math.max(top, 0);
    });
    return Math.max(0, ...visibleHeights);
  })).toBeGreaterThanOrEqual(240);
  await expect.poll(() => workbench.evaluate((node) => node.scrollWidth - node.clientWidth)).toBe(0);

  const formatMenu = page.getByRole('button', { name: '更多格式' });
  const alignRight = page.getByRole('menuitem', { name: '右对齐' });
  const popup = page.getByRole('menu').filter({ has: alignRight });
  await formatMenu.focus();
  await page.keyboard.press('Enter');
  await expect(alignRight).toBeVisible();
  await expect.poll(() => popup.evaluate((node) => node.contains(document.activeElement))).toBe(true);
  await page.keyboard.press('Escape');
  await expect(alignRight).toBeHidden();
  await expect(formatMenu).toBeFocused();
  await page.keyboard.press('Enter');
  await alignRight.click();
  await expect(page.getByText('草稿未保存', { exact: true })).toBeVisible();

  await page.setViewportSize({ width: 1024, height: 760 });
  await expect.poll(() => workbench.evaluate((node) => node.scrollWidth - node.clientWidth)).toBe(0);
  const switcher = page.getByRole('radiogroup', { name: '报表工作区' });
  await switcher.getByText('资源').click();
  await expect(page.getByRole('complementary', { name: '资源' })).toBeVisible();
  await switcher.getByText('属性').click();
  await expect(page.getByRole('complementary', { name: '属性' })).toBeVisible();
  await switcher.getByText('画布').click();
  await expect(canvasHost).toBeVisible();

  await page.setViewportSize({ width: 1366, height: 760 });
  await expect(switcher).toHaveCount(0);
  await expect(page.getByRole('complementary', { name: '资源' })).toBeVisible();
  await expect(page.getByRole('complementary', { name: '属性' })).toBeVisible();
  await expect(canvasHost).toBeVisible();
});

test('locates and edits a blank cell with the keyboard without remounting the native sheet', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const state = createReportingMockState();
  await installReportingApiMocks(page, state);
  await seedAuthenticatedSession(page);
  await page.route('**/api/v1/reports/101/draft', async route => {
    if (route.request().method() !== 'PUT') return route.fallback();
    const body = requestBody<SaveDraftBody>(route);
    state.saveBodies.push(body);
    return json(route, reportVersion('201', 'DRAFT', body.definition, '2'));
  });

  await createMonthlySalesReport(page, false);
  const canvas = page.getByTestId('report-spreadsheet-canvas').locator('canvas:visible').first();
  await expect(canvas).toBeVisible();
  expect(state.createBodies[0].definition.workbook.sheets[0].cells).toEqual([]);
  const mounted = await canvas.elementHandle();
  const address = page.getByLabel('单元格地址', { exact: true });
  const formula = page.getByLabel('公式', { exact: true });
  await canvas.click({ position: { x: 140, y: 86 } });
  await page.keyboard.press('Control+g');
  await expect(address).toBeFocused();
  await address.fill('Z999');
  await address.press('Enter');
  await expect(page.getByText(/请输入 A1 到 Z100/)).toBeVisible();
  await address.fill('z70');
  await address.press('Enter');
  await expect(address).toHaveValue('Z70');
  await expect(formula).toBeFocused();
  await page.getByRole('button', { name: '专注模式', exact: true }).click();
  await expect(page.getByRole('complementary', { name: '属性' })).toBeHidden();
  expect(await mounted?.evaluate(node => node.isConnected)).toBe(true);
  await formula.fill('=1+');
  await formula.press('Enter');
  await expect(page.getByLabel('取消公式编辑')).toBeVisible();
  await formula.press('Escape');
  await expect(formula).toHaveValue('');
  await expect(page.getByLabel('保存草稿')).toBeDisabled();
  await expect(page.getByRole('button', { name: '退出专注模式' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('complementary', { name: '属性' })).toBeVisible();
  await expect(address).toHaveValue('Z70');
  await formula.fill('=1+2');
  await formula.press('Enter');
  await expect(page.getByLabel('保存草稿')).toBeEnabled();
  await page.keyboard.press('Control+s');
  await expect.poll(() => state.saveBodies.length).toBe(1);
  const cells = state.saveBodies[0].definition.workbook.sheets[0].cells;
  expect(cells).toHaveLength(1);
  expect(cells[0]).toMatchObject({ position: { rowIndex: 69, columnIndex: 25 }, expression: { type: 'BINARY', operator: 'ADD' } });
});

test('completes the Phase 2 reporting workflow from creation through XLSX export', async ({ page }) => {
  const state = createReportingMockState();
  await installReportingApiMocks(page, state);
  await seedAuthenticatedSession(page);
  await page.setViewportSize({ width: 1440, height: 900 });

  await createMonthlySalesReport(page);
  await expect.poll(() => state.createBodies.length).toBe(1);
  expect(state.createBodies).toHaveLength(1);
  expect(state.createBodies[0]).toMatchObject({
    code: 'monthly-sales',
    name: '月度销售报表',
    definition: {
      title: '月度销售报表',
      workbook: {
        sheets: [{
          sheetKey: 'sheet_1',
          cells: [
            { cellKey: 'profit_rate', position: { sheetKey: 'sheet_1' }, kind: 'VALUE' },
            { cellKey: 'margin_base', position: { sheetKey: 'sheet_1' } },
            { cellKey: 'revenue_total', position: { sheetKey: 'sheet_1' } }
          ]
        }]
      }
    }
  });

  const canvas = page.getByTestId('report-spreadsheet-canvas').locator('canvas:visible').first();
  // Select E4 in the native worksheet before entering the formula.
  await canvas.click({ position: { x: 442, y: 108 } });
  await expect(page.getByRole('complementary', { name: '属性' }).getByText('profit_rate', { exact: true })).toBeVisible();
  const formula = page.getByLabel('公式', { exact: true });
  await expect(formula).toBeEnabled();
  await formula.fill('=D4/B4');
  await page.getByLabel('应用公式').click();
  await page.getByLabel('保存').click();
  await expect.poll(() => state.saveBodies.length).toBe(1);
  expect(state.saveBodies).toHaveLength(1);
  assertProfitRateFormula(state.savedDefinition);

  await page.getByLabel('校验').click();
  await page.getByRole('button', { name: '预览', exact: true }).click();
  await expect(page.getByRole('region', { name: '用户呈现预览' })).toContainText('0.25');
  await page.getByRole('button', { name: '返回设计' }).click();

  await page.getByLabel('发布', { exact: true }).click();
  expect(state.publishBodies).toHaveLength(0);
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect.poll(() => state.publishBodies.length).toBe(1);
  expect(state.publishBodies).toEqual([{ expectedDraftVersionNo: '2' }]);
  const executionRequests: string[] = [];
  page.on('request', request => {
    if (request.resourceType() === 'script' && /ReportRunPanel\.|UniverSpreadsheetCanvasAdapter\.|\/univer-/.test(request.url())) executionRequests.push(request.url());
  });
  await page.getByRole('button', { name: '前往运行' }).click();
  await expect(page).toHaveURL(/\/platform\/reports\/monthly-sales\/viewer/);
  const runButton = page.getByRole('button', { name: /运行(?:报表)?/ });
  await runButton.click();
  expect(executionRequests).toHaveLength(1);
  expect(executionRequests[0]).toContain('ReportRunPanel.');
  await expect(page.getByText('执行成功')).toBeVisible();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('0.25');

  await page.getByRole('button', { name: '导出 Excel' }).click();
  await expect(page.getByText('导出完成')).toBeVisible();
  expect(state.events).toEqual([
    'create',
    'save:2',
    'validate:2',
    'preview:2',
    'publish:2',
    'load-published:2',
    'execute:2',
    'snapshot:2',
    'export:2'
  ]);
  expect(state.executionBodies).toEqual([{ parameters: {} }]);
  expect(state.exportBodies).toEqual([{ format: 'XLSX', idempotencyKey: expect.stringMatching(/^report-export-401-/) }]);

  executionRequests.length = 0;
  await page.goto('/platform/reports/snapshots/401/viewer');
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('0.25');
  expect(executionRequests).toEqual([]);
});

async function createMonthlySalesReport(page: Page, example = true) {
  await page.goto('/platform/reports');
  await page.getByRole('button', { name: '新建报表' }).click();
  await page.getByLabel('编码', { exact: true }).fill('monthly-sales');
  await page.getByLabel('名称', { exact: true }).fill('月度销售报表');
  if (example) await page.getByLabel('示例工作簿').check();
  await page.getByRole('button', { name: '创建' }).click();
  await expect(page).toHaveURL(/\/platform\/reports\/101\/designer/);
}

type ReportingMockState = ReturnType<typeof createReportingMockState>;
type SaveDraftBody = {
  draftVersionId: string;
  expectedVersionNo: string;
  definition: ReportDefinitionPayload;
};
type CreateReportBody = {
  code: string;
  name: string;
  description?: string;
  definition: ReportDefinitionPayload;
};
type ExecutionBody = {
  parameters?: Record<string, ReportScalar>;
};

function createReportingMockState() {
  return {
    currentDefinition: undefined as ReportDefinitionPayload | undefined,
    currentVersionNo: '1',
    savedDefinition: undefined as ReportDefinitionPayload | undefined,
    publishedDefinition: undefined as ReportDefinitionPayload | undefined,
    publishedVersionId: undefined as string | undefined,
    publishedVersionNo: undefined as string | undefined,
    createdDraftDefinition: undefined as ReportDefinitionPayload | undefined,
    snapshotValue: undefined as number | undefined,
    createBodies: [] as CreateReportBody[],
    saveBodies: [] as SaveDraftBody[],
    validateBodies: [] as Array<Record<string, unknown>>,
    previewBodies: [] as Array<Record<string, unknown>>,
    publishBodies: [] as Array<Record<string, unknown>>,
    executionBodies: [] as ExecutionBody[],
    exportBodies: [] as Array<Record<string, unknown>>,
    events: [] as string[]
  };
}

async function seedAuthenticatedSession(page: Page) {
  await page.addInitScript((me) => {
    window.localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ accessToken: 'e2e-token', refreshToken: 'e2e-refresh', accessTokenExpiresAt: '2099-08-22T00:00:00Z', version: 'e2e-session', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }));
    window.sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({
      sessionVersion: 'e2e-session',
      me
    }));
  }, authMe());
}

async function installReportingApiMocks(page: Page, state: ReportingMockState) {
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const method = route.request().method();

    if (method === 'GET' && url.pathname === '/api/v1/installed-resources') return json(route, []);
    if (method === 'GET' && url.pathname === '/api/v1/auth/me') return json(route, authMe());
    if (method === 'GET' && url.pathname === '/api/v1/auth/tenants') return json(route, [tenant()]);
    if (method === 'GET' && url.pathname === '/api/v1/reports') return json(route, pageResult([]));
    if (method === 'POST' && url.pathname === '/api/v1/reports') {
      const body = requestBody<CreateReportBody>(route);
      state.createBodies.push(body);
      state.createdDraftDefinition = body.definition;
      state.currentDefinition = state.createdDraftDefinition;
      state.events.push('create');
      expect(body).toMatchObject({ code: 'monthly-sales', name: '月度销售报表' });
      return json(route, reportSummary());
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/101') return json(route, reportSummary());
    if (method === 'GET' && url.pathname === '/api/v1/reports/101/draft') {
      return json(route, reportVersion('201', 'DRAFT', requireCreatedDraft(state), state.currentVersionNo));
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/catalog/datasets') return json(route, pageResult([]));
    if (method === 'GET' && url.pathname === '/api/v1/reports/catalog/renderers') return json(route, []);
    if (method === 'PUT' && url.pathname === '/api/v1/reports/101/draft') {
      const body = requestBody<SaveDraftBody>(route);
      expect(body).toMatchObject({ draftVersionId: '201', expectedVersionNo: '1' });
      assertProfitRateFormula(body.definition);
      state.saveBodies.push(body);
      state.currentDefinition = body.definition;
      state.savedDefinition = body.definition;
      state.currentVersionNo = '2';
      state.events.push('save:2');
      return json(route, reportVersion('201', 'DRAFT', state.currentDefinition, state.currentVersionNo));
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/validate') {
      const body = requestBody(route);
      expect(body).toMatchObject({ draftVersionId: '201', expectedVersionNo: state.currentVersionNo });
      assertProfitRateFormula(state.savedDefinition);
      state.validateBodies.push(body);
      state.events.push(`validate:${state.currentVersionNo}`);
      return json(route, reportVersion('201', 'DRAFT', requireCurrentDraft(state), state.currentVersionNo));
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/preview') {
      const body = requestBody(route);
      expect(body).toEqual({ reportVersionId: '201', expectedVersionNo: state.currentVersionNo, parameters: {} });
      state.previewBodies.push(body);
      state.events.push(`preview:${state.currentVersionNo}`);
      return json(route, previewResult(evaluateProfitRate(state.savedDefinition)));
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/publish') {
      const body = requestBody(route);
      expect(body).toEqual({ expectedDraftVersionNo: state.currentVersionNo });
      assertProfitRateFormula(state.savedDefinition);
      expect(state.events).toEqual(expect.arrayContaining([`save:${state.currentVersionNo}`, `validate:${state.currentVersionNo}`]));
      state.publishBodies.push(body);
      state.publishedDefinition = state.savedDefinition;
      state.publishedVersionId = '202';
      state.publishedVersionNo = state.currentVersionNo;
      state.events.push(`publish:${state.publishedVersionNo}`);
      return json(route, reportVersion(state.publishedVersionId, 'PUBLISHED', state.publishedDefinition, state.publishedVersionNo));
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/by-code/monthly-sales/runtime-definition') {
      if (state.publishedDefinition === undefined || state.publishedVersionId === undefined || state.publishedVersionNo === undefined) {
        throw new Error('Published report was requested before publish completed');
      }
      assertProfitRateFormula(state.publishedDefinition);
      state.events.push(`load-published:${state.publishedVersionNo}`);
      return json(route, { version: reportVersion(state.publishedVersionId, 'PUBLISHED', state.publishedDefinition, state.publishedVersionNo), managed: false });
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/monthly-sales/executions') {
      const body = requestBody<ExecutionBody>(route);
      expect(body).toEqual({ parameters: {} });
      expect(route.request().headers()['idempotency-key']).toMatch(/^report-monthly-sales-/);
      const value = evaluateProfitRate(state.publishedDefinition);
      state.snapshotValue = value;
      state.executionBodies.push(body);
      state.events.push(`execute:${state.publishedVersionNo}`);
      return json(route, execution(state.publishedVersionId!, state.publishedVersionNo!, value));
    }
    if (method === 'GET' && url.pathname === '/api/v1/report-snapshots/401/viewer') {
      if (state.snapshotValue === undefined) throw new Error('Snapshot requested before execution used the published definition');
      state.events.push(`snapshot:${state.publishedVersionNo}`);
      return json(route, snapshot(state.publishedVersionId!, state.snapshotValue, state.publishedDefinition!));
    }
    if (method === 'POST' && url.pathname === '/api/v1/report-snapshots/401/exports') {
      const body = requestBody(route);
      if (state.snapshotValue === undefined) throw new Error('Export requested before state-backed snapshot was loaded');
      state.exportBodies.push(body);
      state.events.push(`export:${state.publishedVersionNo}`);
      return json(route, {
        id: '501', snapshotId: '401', asyncJobId: '902', status: 'SUCCEEDED', format: 'XLSX', fileCode: 'xlsx-501', createdAt: '2026-08-22T00:00:00Z'
      });
    }

    throw new Error(`Unhandled reporting API request: ${method} ${url.pathname}${url.search}`);
  });
}

function requestBody<T extends Record<string, unknown> = Record<string, unknown>>(route: Route): T {
  return JSON.parse(route.request().postData() ?? '{}') as T;
}

function requireCreatedDraft(state: ReportingMockState): ReportDefinitionPayload {
  if (state.currentDefinition === undefined || state.createdDraftDefinition === undefined) {
    throw new Error('Draft requested before the create route established the report definition');
  }
  expect(state.currentDefinition).toBe(state.createdDraftDefinition);
  return state.currentDefinition;
}

function requireCurrentDraft(state: ReportingMockState): ReportDefinitionPayload {
  if (state.currentDefinition === undefined) {
    throw new Error('Draft state is missing');
  }
  return state.currentDefinition;
}

function json(route: Route, data: unknown) {
  return route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ success: true, data })
  });
}

function pageResult(items: unknown[]) {
  return { items, total: String(items.length), pageNo: 1, pageSize: 100, totalPages: '1', hasNext: false };
}

function tenant() {
  return { tenantId: '101', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: 'Platform Administration', tenantVersion: '0' };
}

function authMe() {
  return { dataScopes: [], tenant: tenant(), principal: { principalType: 'SYS_USER', principalId: '1001', displayName: '报表管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [
      'report:definition:read', 'report:definition:write', 'report:definition:publish',
      'report:renderer:read',
      'report:execution:run', 'report:execution:read', 'report:snapshot:view', 'report:snapshot:export'
    ], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}

function reportSummary() {
  return {
    id: '101', code: 'monthly-sales', name: '月度销售报表', description: null, enabled: true, currentDraftVersionId: '201', currentPublishedVersionId: '202', versionNo: '1',
    createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
  };
}

function reportVersion(id: string, status: 'DRAFT' | 'PUBLISHED', definition: ReportDefinitionPayload, versionNo: string) {
  return {
    id, reportDefinitionId: '101', revisionNo: Number(versionNo), versionNo, status, definition,
    definitionContentDigest: definitionDigest(definition),
    validation: {
      successful: true,
      definitionContentDigest: definitionDigest(definition),
      compiledPlanDigest: `compiled:${definitionDigest(definition)}`,
      dependencies: [],
      issues: [],
      validatedAt: '2026-08-22T00:00:00Z'
    },
    dependencies: [], createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
  };
}

function previewResult(profitRate: number) {
  return {
    cellValues: { profit_rate: { type: 'NUMBER', value: profitRate } },
    regionResults: {}, slotResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {}
  };
}

function execution(reportVersionId: string, versionNo: string, profitRate: number) {
  return {
    id: '301', reportDefinitionId: '101', reportVersionId, asyncJobId: '901', triggerType: 'API', status: 'SUCCEEDED',
    submittedAt: '2026-08-22T00:00:00Z', startedAt: '2026-08-22T00:00:01Z', finishedAt: '2026-08-22T00:00:02Z',
    snapshotId: '401', snapshotAvailable: true, versionNo,
    diagnostics: { profitRate }
  };
}

function snapshot(reportVersionId: string, profitRate: number, definition: ReportDefinitionPayload) {
  return {
    id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId,
    workbookProjection: { title: definition.title, workbook: definition.workbook, resultSlots: definition.resultSlots },
    manifest: {
      schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId,
      definitionContentDigest: definitionDigest(definition),
      compiledPlanDigest: `compiled:${definitionDigest(definition)}`, compilerVersion: '1.0',
      executedAt: '2026-08-22T00:00:02Z', zoneId: 'Asia/Hong_Kong', locale: 'zh-CN',
      datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '512'
    },
    cellValues: { profit_rate: { type: 'NUMBER', value: profitRate } }, regionResults: {}, slotResults: {}, createdAt: '2026-08-22T00:00:02Z'
  };
}

function assertProfitRateFormula(definition: ReportDefinitionPayload | undefined): asserts definition is ReportDefinitionPayload {
  expect(definition, 'a saved definition must exist before preview, publish, execution, or snapshot').toBeDefined();
  const profitRateCell = findCell(definition!, 'profit_rate');
  expect(profitRateCell).toMatchObject({
    cellKey: 'profit_rate',
    position: { sheetKey: 'sheet_1', rowIndex: 3, columnIndex: 4 },
    kind: 'FORMULA',
    expression: profitRateExpression()
  });
}

function evaluateProfitRate(definition: ReportDefinitionPayload | undefined): number {
  assertProfitRateFormula(definition);
  const expression = findCell(definition, 'profit_rate')?.expression;
  const value = evaluateExpression(expression!, definition);
  expect(value).toBe(0.25);
  return value;
}

function evaluateExpression(expression: ReportExpression, definition: ReportDefinitionPayload): number {
  if (expression.type === 'LITERAL' && expression.value.type === 'NUMBER') return Number(expression.value.value);
  if (expression.type === 'CELL_REF') {
    const literal = findCell(definition, expression.cellKey)?.literal;
    if (literal?.type !== 'NUMBER') throw new Error(`Cell ${expression.cellKey} does not have a numeric literal`);
    return Number(literal.value);
  }
  if (expression.type === 'BINARY') {
    const left = evaluateExpression(expression.left, definition);
    const right = evaluateExpression(expression.right, definition);
    if (expression.operator === 'DIVIDE') return left / right;
    if (expression.operator === 'MULTIPLY') return left * right;
    if (expression.operator === 'ADD') return left + right;
    return left - right;
  }
  throw new Error(`Unsupported expression in Phase 2 mock: ${expression.type}`);
}

function findCell(definition: ReportDefinitionPayload, cellKey: string) {
  return definition.workbook.sheets.flatMap((sheet) => sheet.cells).find((cell) => cell.cellKey === cellKey);
}

function profitRateExpression(): ReportExpression {
  return {
    type: 'BINARY',
    operator: 'DIVIDE',
    left: { type: 'CELL_REF', cellKey: 'revenue_total' },
    right: { type: 'CELL_REF', cellKey: 'margin_base' }
  };
}

function definitionDigest(definition: ReportDefinitionPayload) {
  return JSON.stringify(findCell(definition, 'profit_rate')?.expression ?? null);
}
