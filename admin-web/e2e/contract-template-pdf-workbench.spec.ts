import { expect, test, type Page, type Route } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const pdfBytes = readFileSync(resolve(here, 'fixtures/contract-preview-rotated.pdf'));

type JsonValue = Record<string, unknown> | unknown[] | string | number | boolean | null;

async function openSigningLayout(page: Page) {
  const savedBodies: Array<Record<string, unknown>> = [];
  const previewBodies: Array<Record<string, unknown>> = [];
  await installContractApiMocks(page, savedBodies, previewBodies);
  await seedAuthenticatedSession(page);

  await page.goto('/platform/contracts');

  await expect(page.getByRole('heading', { name: /合同管理/ })).toBeVisible();
  await page.getByRole('button', { name: '管理版本 渠道协议' }).click();
  await page.getByRole('button', { name: '编辑版本 3', exact: true }).click();
  await page.getByRole('tab', { name: '签署版面' }).click();
  await expect(page.getByRole('button', { name: '刷新 PDF 预览' })).toBeVisible();
  return { savedBodies, previewBodies };
}

test('loads the PDF engine on demand and retries a blocked worker without reloading the editor', async ({ page }) => {
  const pdfRequests: string[] = [];
  page.on('request', request => {
    if (/\/assets\/(pdfJsAdapter|pdf\.worker)\./.test(request.url())) pdfRequests.push(request.url());
  });
  let attempts = 0;
  await page.route('**/assets/pdf.worker.*.js', route => {
    attempts += 1;
    return attempts === 1 ? route.abort('blockedbyclient') : route.continue();
  });
  await openSigningLayout(page);
  expect(pdfRequests).toEqual([]);
  const refresh = page.getByRole('button', { name: '刷新 PDF 预览' });
  await refresh.click();
  await expect(page.getByText('PDF 预览失败', { exact: true })).toBeVisible();
  await expect(page.getByLabel('合同 PDF 第 1 页')).toHaveCount(0);
  await refresh.click();
  await expect(page.getByLabel('合同 PDF 第 1 页')).toBeVisible();
  expect(attempts).toBe(2);
});

test('supports keyboard selection, movement and resizing without nested buttons', async ({ page }) => {
  const { savedBodies } = await openSigningLayout(page);
  const refresh = page.getByRole('button', { name: '刷新 PDF 预览' });
  const zoom = page.getByRole('button', { name: '放大', exact: true });
  await expect(zoom).toBeDisabled();
  await refresh.click();
  const original = page.getByRole('button', { name: '签署区 OUR_SEAL', exact: true });
  await expect(original).toBeVisible();
  await page.getByRole('button', { name: '恢复原始大小' }).click();
  await expect(original).toHaveCSS('width', '120px');
  const refreshX = (await refresh.boundingBox())!.x;
  const add = page.getByRole('button', { name: '新增坐标签署区' });
  const addY = (await add.boundingBox())!.y;
  await add.click();
  const status = page.getByRole('status', { name: 'PDF 预览状态' });
  await expect(status).toHaveText('内容已改，请刷新');
  await expect(page.getByText(/模板内容已变化/)).toHaveCount(0);
  expect((await refresh.boundingBox())!.x).toBeCloseTo(refreshX);
  expect((await add.boundingBox())!.y).toBeCloseTo(addY);
  await expect(original).toHaveAttribute('aria-pressed', 'false');
  await expect(original.getByRole('button')).toHaveCount(0);
  await original.press('Enter');
  await expect(original).toHaveAttribute('aria-pressed', 'true');
  const before = await original.boundingBox();
  await original.press('ArrowRight');
  await original.press('ArrowUp');
  await original.press('Shift+ArrowRight');
  const after = await original.boundingBox();
  expect(after!.x - before!.x).toBeCloseTo(1);
  expect(after!.y - before!.y).toBeCloseTo(-1);
  expect(after!.width - before!.width).toBeCloseTo(1);
  await expect(original).toBeFocused();
  await page.getByRole('button', { name: '放大', exact: true }).click();
  await expect(page.getByText('110%', { exact: true })).toBeVisible();
  await expect.poll(async () => (await original.boundingBox())?.width).toBeCloseTo(after!.width * 1.1, 1);
  await page.getByRole('button', { name: /第 2 页/ }).click();
  await expect(page.getByLabel('合同 PDF 第 2 页')).toBeVisible();
  await page.getByRole('button', { name: '适应宽度' }).click();
  // The fixture has an 842 × 595 CropBox rotated by 90 degrees.
  await expect.poll(async () => (await page.getByLabel('合同 PDF 第 2 页').boundingBox())?.width).toBeCloseTo(595);
  await expect(original).toHaveCount(0);
  await page.getByRole('button', { name: /第 1 页/ }).click();
  await expect(original).toBeVisible();
  expect(savedBodies).toHaveLength(0);
});

test('keeps the selected signing area independent when its key is temporarily empty or duplicated', async ({ page }) => {
  const { savedBodies } = await openSigningLayout(page);
  await page.getByRole('button', { name: '刷新 PDF 预览' }).click();
  const first = page.getByRole('button', { name: '签署区 OUR_SEAL', exact: true });
  await expect(first).toBeVisible();
  await page.getByRole('button', { name: '新增坐标签署区' }).click();
  const second = page.getByRole('button', { name: '签署区 SIGN_FIELD_2', exact: true });
  const a = (await first.boundingBox())!;
  const b = (await second.boundingBox())!;
  expect(a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y).toBe(true);

  const key = page.getByLabel('字段标识', { exact: true });
  await key.fill('');
  await expect(key).toHaveValue('');
  await key.fill('OUR_SEAL');
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByText('标识已存在，请使用不同的名称。')).toBeVisible();
  await key.fill('SECOND_PARTY');
  await expect(key).toHaveValue('SECOND_PARTY');
  await expect(first).toHaveAttribute('aria-pressed', 'false');
  await expect(page.getByRole('button', { name: '签署区 SECOND_PARTY', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await key.fill('OUR_SEAL');
  await page.getByRole('button', { name: '删除当前签署区' }).click();
  await expect(first).toHaveCount(1);
  await expect(first).toHaveAttribute('aria-pressed', 'true');
  expect(savedBodies).toHaveLength(0);
});

test('fits a narrow preview and lets the author locate the selected field at actual size', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  await openSigningLayout(page);
  await page.getByRole('button', { name: '刷新 PDF 预览' }).click();
  const region = page.getByRole('region', { name: '签署版面预览' });
  const field = region.getByRole('button', { name: '签署区 OUR_SEAL', exact: true });
  await expect(field).toBeVisible();
  const widthDifference = () => region.evaluate(node => node.scrollWidth - node.clientWidth);
  await expect.poll(widthDifference).toBeLessThanOrEqual(1);
  await page.getByRole('button', { name: '恢复原始大小' }).click();
  await expect.poll(widthDifference).toBeGreaterThan(200);
  await page.getByRole('button', { name: '定位签署区' }).click();
  await expect(field).toBeFocused();
  await expect(field).toBeInViewport({ ratio: 1 });
  await page.getByRole('button', { name: '适应宽度' }).click();
  await expect.poll(widthDifference).toBeLessThanOrEqual(1);
  // The drawer can be too narrow for three columns even above the tablet breakpoint.
  await page.setViewportSize({ width: 912, height: 820 });
  await expect.poll(() => region.evaluate(node => {
    const parent = node.parentElement!;
    return parent.scrollWidth - parent.clientWidth;
  })).toBeLessThanOrEqual(1);
  await page.setViewportSize({ width: 320, height: 730 });
  await expect.poll(widthDifference).toBeLessThanOrEqual(1);
});

test('edits coordinate and keyword signing fields on a real PDF preview', async ({ page }) => {
  const { savedBodies, previewBodies } = await openSigningLayout(page);
  await page.getByRole('button', { name: '刷新 PDF 预览' }).click();
  await expect(page.getByText('PDF 预览已生成')).toBeVisible();
  await expect(page.getByLabel('合同 PDF 第 1 页')).toBeVisible();

  await page.getByRole('button', { name: '新增坐标签署区' }).click();
  const coordinate = page.getByLabel('签署区 SIGN_FIELD_2');
  await expect(coordinate).toBeVisible();
  const beforeDrag = await coordinate.boundingBox();
  expect(beforeDrag).not.toBeNull();
  await coordinate.dragTo(page.getByLabel('合同 PDF 第 1 页'), {
    sourcePosition: { x: 12, y: 12 },
    // Drag well away from both the original and the adjacent auto-placed field.
    targetPosition: { x: 365, y: 520 }
  });
  const afterDrag = await coordinate.boundingBox();
  expect(afterDrag).not.toBeNull();
  expect(Math.abs((afterDrag?.x ?? 0) - (beforeDrag?.x ?? 0))).toBeGreaterThan(20);

  await page.getByLabel('签署区 OUR_SEAL').click();
  await page.locator('.ant-select-selector')
    .filter({ has: page.getByRole('combobox', { name: '定位方式' }) })
    .click();
  await page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)').getByTitle('关键字', { exact: true }).click();
  await expect(page.getByRole('textbox', { name: '关键字' })).toBeVisible();
  await page.getByRole('textbox', { name: '关键字' }).fill('Company Seal');
  await page.getByRole('spinbutton', { name: '匹配第几处' }).fill('2');
  await expect(page.getByText('已匹配 2 处，当前使用第 2 处')).toBeVisible();
  await expect(page.getByText('最终签署区：第 2 页，x=360，y=90，120 × 48')).toBeVisible();

  await page.getByRole('button', { name: /第 2 页/ }).click();
  await expect(page.getByLabel('合同 PDF 第 2 页')).toBeVisible();
  await expect(page.getByLabel('最终签署区 OUR_SEAL')).toHaveAttribute('data-invalid', 'false');

  await page.getByRole('button', { name: '刷新 PDF 预览' }).click();
  await expect.poll(() => previewBodies.length).toBe(2);
  const refreshedPreview = previewBodies[1];
  const refreshedSignFields = refreshedPreview.signFields as Array<Record<string, unknown>>;
  expect(refreshedSignFields.find((field) => field.fieldKey === 'SIGN_FIELD_2')).toMatchObject({
    positionType: 'COORDINATE',
    coordinateOrigin: 'PDF_BOTTOM_LEFT'
  });
  expect(refreshedSignFields.find((field) => field.fieldKey === 'OUR_SEAL')).toMatchObject({
    positionType: 'KEYWORD',
    keyword: 'Company Seal',
    keywordOccurrence: 2
  });
  await expect(page.getByText('PDF 预览已生成')).toBeVisible();

  await page.getByRole('button', { name: '保存草稿' }).click();
  await expect.poll(() => savedBodies.length).toBe(1);

  const saved = savedBodies[0];
  expect(saved.previewId).toBe('ctpa-' + 'a'.repeat(64));
  expect(saved.previewPdfChecksum).toBe('b'.repeat(64));
  const signFields = saved.signFieldSchema as Array<Record<string, unknown>>;
  const coordinateField = signFields.find((field) => field.fieldKey === 'SIGN_FIELD_2');
  expect(coordinateField).toMatchObject({
    positionType: 'COORDINATE',
    coordinateOrigin: 'PDF_BOTTOM_LEFT',
    pageNo: 1
  });
  expect(Number(coordinateField?.x)).toBeGreaterThan(100);
  expect(Number(coordinateField?.y)).toBeGreaterThan(100);
  expect(signFields.find((field) => field.fieldKey === 'OUR_SEAL')).toMatchObject({
    positionType: 'KEYWORD',
    keyword: 'Company Seal',
    keywordOccurrence: 2
  });
  expect(signFields.find((field) => field.fieldKey === 'OUR_SEAL')).not.toHaveProperty('pageNo');
});

async function seedAuthenticatedSession(page: Page) {
  await page.addInitScript((me) => {
    window.localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ accessToken: 'e2e-token', refreshToken: 'e2e-refresh', accessTokenExpiresAt: '2099-08-12T00:00:00Z', version: 'e2e-session', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }));
    window.sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({
      sessionVersion: 'e2e-session',
      me
    }));
  }, authMe());
}

async function installContractApiMocks(
  page: Page,
  savedBodies: Array<Record<string, unknown>>,
  previewBodies: Array<Record<string, unknown>>
) {
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const path = url.pathname + url.search;
    const method = route.request().method();

    if (method === 'GET' && url.pathname === '/api/v1/auth/me') {
      return json(route, authMe());
    }
    if (method === 'GET' && url.pathname === '/api/v1/auth/tenants') {
      return json(route, [tenant()]);
    }
    if (method === 'GET' && url.pathname === '/api/v1/contracts/templates') {
      return json(route, pageResult([template()]));
    }
    if (method === 'GET' && url.pathname === '/api/v1/contracts/templates/3101/versions') {
      return json(route, pageResult([version()]));
    }
    if (method === 'GET' && url.pathname === '/api/v1/contracts/templates/document-options') {
      return json(route, documentOptions());
    }
    if (method === 'GET' && url.pathname === '/api/v1/contracts/signing-identities') {
      return json(route, signingIdentities());
    }
    if (method === 'POST' && url.pathname === '/api/v1/contracts/templates/3101/versions/3201/preview-jobs') {
      const body = JSON.parse(route.request().postData() ?? '{}') as Record<string, unknown>;
      previewBodies.push(body);
      expect(body).toMatchObject({
        versionNo: '7',
        documentTemplateId: '4101', documentRevisionId: "7101",
        documentMappingId: '4201'
      });
      return json(route, { jobId: '9901' });
    }
    if (method === 'GET' && url.pathname === '/api/v1/contracts/templates/3101/versions/3201/preview-jobs/9901') {
      return json(route, previewJob());
    }
    if (method === 'POST' && url.pathname === '/api/v1/files/FILE_PREVIEW/access-urls') {
      const body = JSON.parse(route.request().postData() ?? '{}') as Record<string, unknown>;
      expect(body).toEqual({
        action: 'PREVIEW',
        bizType: 'CONTRACT_TEMPLATE_PREVIEW',
        bizId: 'ctpa-' + 'a'.repeat(64)
      });
      return json(route, {
        fileCode: 'FILE_PREVIEW',
        action: 'PREVIEW',
        url: new URL('/e2e/files/contract-preview-rotated.pdf', url).href,
        method: 'GET',
        headers: { 'X-Preview-Token': 'signed-token' },
        expiresAt: '2099-08-12T00:00:00Z',
        contentType: 'application/pdf',
        filename: 'contract-preview-rotated.pdf'
      });
    }
    if (method === 'PUT' && url.pathname === '/api/v1/contracts/templates/3101/versions/3201') {
      const body = JSON.parse(route.request().postData() ?? '{}') as Record<string, unknown>;
      savedBodies.push(body);
      return json(route, version({
        rowVersionNo: '8',
        previewPdfChecksum: 'b'.repeat(64),
        previewPageCount: 2,
        previewedAt: '2026-08-12T02:00:00Z',
        signFieldSchema: body.signFieldSchema
      }));
    }

    throw new Error(`Unhandled API request: ${method} ${path}`);
  });

  await page.route('**/e2e/files/contract-preview-rotated.pdf', async (route) => {
    const headers = route.request().headers();
    expect(headers['x-preview-token']).toBe('signed-token');
    await route.fulfill({
      status: 200,
      contentType: 'application/pdf',
      headers: {
        'Accept-Ranges': 'bytes',
        'Content-Length': String(pdfBytes.byteLength)
      },
      body: pdfBytes
    });
  });
}

function json(route: Route, data: JsonValue) {
  return route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ success: true, data })
  });
}

function pageResult(items: unknown[]) {
  return {
    items,
    total: String(items.length),
    pageNo: 1,
    pageSize: 100,
    totalPages: '1',
    hasNext: false
  };
}

function tenant() {
  return { tenantId: '101', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: 'Platform Administration', tenantVersion: '0' };
}

function authMe() {
  return { dataScopes: [], tenant: tenant(), principal: { principalType: 'SYS_USER', principalId: '1001', displayName: '合同管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [
      'contract:template:read',
      'contract:template:manage',
      'contract:signing-identity:read',
      'contract:instance:read'
    ], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}

function template() {
  return {
    id: '3101',
    templateCode: 'CHANNEL_CONTRACT',
    templateName: '渠道协议',
    bizScene: 'SAMPLE_APPROVAL',
    status: 'ACTIVE',
    currentPublishedVersionId: '3201',
    description: 'E2E template',
    createdAt: '2026-08-12T00:00:00Z',
    updatedAt: '2026-08-12T00:00:00Z',
    versionNo: '1'
  };
}

function version(overrides: Record<string, unknown> = {}) {
  return {
    id: '3201',
    templateId: '3101',
    versionNo: '3',
    versionName: 'PDF draft',
    status: 'DRAFT',
    documentTemplateId: '4101', documentRevisionId: "7101",
    documentMappingId: '4201',
    variableSchema: {
      customerName: { type: 'STRING', label: '客户名称' }
    },
    signerSchema: [{
      signerKey: 'OUR_SIDE',
      allowedSignerTypes: ['ORGANIZATION'],
      signerRole: '我方',
      source: 'OUR_SIDE',
      signOrder: 1,
      required: true
    }],
    signFieldSchema: [{
      fieldKey: 'OUR_SEAL',
      signerKey: 'OUR_SIDE',
      actionsBySignerType: { ORGANIZATION: 'ORG_SEAL' },
      positionType: 'COORDINATE',
      pageNo: 1,
      x: '72',
      y: '72',
      width: '120',
      height: '48',
      coordinateOrigin: 'PDF_BOTTOM_LEFT',
      sealPurpose: 'COMPANY_SEAL'
    }],
    sampleData: { customerName: 'Acme Trading Limited' },
    validationStatus: 'INVALID',
    validationErrors: [],
    changeSummary: 'e2e',
    rowVersionNo: '7',
    signingPolicy: {
      id: '3501',
      signMode: 'SEQUENTIAL',
      signDeadlineDays: 7,
      allowRuntimeSelection: true,
      versionNo: '0'
    },
    signingOptions: {
      entities: [{ id: '1', signingEntityId: '1101', defaultOption: true }],
      signers: [{ id: '2', signingAuthorizationId: '1251', defaultOption: true }],
      seals: [{ id: '3', sealProfileId: '1301', defaultOption: true }]
    },
    createdAt: '2026-08-12T00:00:00Z',
    updatedAt: '2026-08-12T00:00:00Z',
    ...overrides
  };
}

function documentOptions() {
  return {
    documents: [{
      documentTemplateId: '4101', documentRevisionId: "7101",
      templateCode: 'CHANNEL_CONTRACT_DOC',
      templateVersion: 'v1',
      templateName: '渠道协议文档',
      templateType: 'DOCX_TEXT',
      placeholders: [],
      mappings: [{
        documentMappingId: '4201',
        mappingCode: 'DEFAULT',
        mappingName: '默认映射'
      }]
    }]
  };
}

function signingIdentities() {
  return {
    entities: [{
      id: '1101',
      entityCode: 'SAASFORGE_HK',
      entityName: 'Platform Console Limited',
      registrationNoMasked: '7***1',
      jurisdiction: 'HK',
      registeredAddressMasked: 'Central',
      status: 'ACTIVE',
      versionNo: '0'
    }],
    signers: [{
      id: '1201',
      signerCode: 'OPERATOR',
      signerName: 'Alice',
      mobileMasked: '+852****0000',
      emailMasked: 'a***@example.invalid',
      status: 'ACTIVE',
      versionNo: '0'
    }],
    authorizations: [{
      id: '1251',
      signingEntityId: '1101',
      signerProfileId: '1201',
      capacity: 'OPERATOR',
      authorizationStatus: 'ACTIVE',
      versionNo: '0'
    }],
    seals: [{
      id: '1301',
      signingEntityId: '1101',
      sealCode: 'COMPANY',
      sealName: '公司印',
      purpose: 'COMPANY_SEAL',
      status: 'ACTIVE',
      versionNo: '0'
    }]
  };
}

function previewJob() {
  return {
    jobId: '9901',
    previewId: 'ctpa-' + 'a'.repeat(64),
    status: 'SUCCEEDED',
    fileCode: 'FILE_PREVIEW',
    pdfChecksum: 'b'.repeat(64),
    pageCount: 2,
    pages: [
      { pageNo: 1, width: '595', height: '842', rotation: 0 },
      { pageNo: 2, width: '842', height: '595', rotation: 90 }
    ],
    keywordMatches: [
      { fieldKey: 'OUR_SEAL', occurrence: 1, pageNo: 1, x: '72', y: '706' },
      { fieldKey: 'OUR_SEAL', occurrence: 2, pageNo: 2, x: '360', y: '90' }
    ],
    resolvedFields: [{
      fieldKey: 'OUR_SEAL',
      positionType: 'KEYWORD',
      pageNo: 2,
      x: '360',
      y: '90',
      width: '120',
      height: '48'
    }],
    inputHash: 'c'.repeat(64),
    expiresAt: '2099-08-12T00:00:00Z'
  };
}
