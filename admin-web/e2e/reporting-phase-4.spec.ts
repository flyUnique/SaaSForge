import { expect, test, type Page, type Route } from '@playwright/test';

test('phase 4 operations dashboard and cache invalidation', async ({ page }) => {
  const state: { invalidations: unknown[] } = { invalidations: [] };
  await installApiMocks(page, state);
  await seedAuthenticatedSession(page);

  await page.goto('/platform/reports');
  await page.getByRole('tab', { name: '运行运维' }).click();

  await expect(page.getByText('活跃执行')).toBeVisible();
  await expect(page.getByText('REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED')).toBeVisible();
  await expect(page.getByText('INLINE')).toBeVisible();
  await expect(page.getByRole('progressbar', { name: '执行 · 租户配额' })).toHaveAttribute('aria-valuetext', '已使用 4，上限 4');
  await expect(page.locator('time[datetime="2026-08-23T09:00:00Z"]')).toHaveCount(2);

  await page.getByRole('combobox', { name: '报表', exact: true }).click();
  await page.getByTitle('经营日报', { exact: true }).click();
  await page.getByRole('combobox', { name: '版本', exact: true }).click();
  await page.getByTitle('版本 2（已发布）', { exact: true }).click();
  await page.getByRole('button', { name: /清除缓存/ }).click();

  expect(state.invalidations).toEqual([]);
  await page.getByRole('button', { name: '确认清除' }).click();
  await expect.poll(() => state.invalidations).toEqual([{ reportVersionId: '202' }]);
  await expect(page.getByText('缓存已失效')).toBeVisible();
});

test('steps through hourly readings with touch controls and the keyboard on narrow screens', async ({ page }) => {
  await installApiMocks(page, { invalidations: [] });
  await seedAuthenticatedSession(page);
  await page.setViewportSize({ width: 320, height: 760 });
  await page.goto('/platform/reports?tab=operations');
  const chart = page.getByRole('region', { name: '近 24 小时趋势' });
  const previous = chart.getByRole('button', { name: '上一个时段' });
  const next = chart.getByRole('button', { name: '下一个时段' });
  const earlier = chart.getByRole('button', { name: /执行 17$/ });
  const latest = chart.getByRole('button', { name: /执行 6$/ });
  await expect(latest).toHaveAttribute('aria-pressed', 'true');
  await previous.click();
  await expect(earlier).toHaveAttribute('aria-pressed', 'true');
  await next.click();
  await expect(latest).toHaveAttribute('aria-pressed', 'true');
  await latest.press('ArrowLeft');
  await expect(earlier).toBeFocused();
  await expect(earlier).toHaveAttribute('aria-pressed', 'true');
  await chart.getByRole('button', { name: '查看数据表' }).click();
  await expect(chart.getByRole('cell', { name: '17', exact: true })).toBeVisible();
  await expect(previous).toBeHidden();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
});

async function seedAuthenticatedSession(page: Page) {
  await page.addInitScript((me) => {
    window.localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ accessToken: 'e2e-token', refreshToken: 'e2e-refresh', accessTokenExpiresAt: '2099-08-23T00:00:00Z', version: 'e2e-session', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }));
    window.sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({ sessionVersion: 'e2e-session', me }));
  }, authMe());
}

async function installApiMocks(page: Page, state: { invalidations: unknown[] }) {
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const method = route.request().method();

    if (method === 'GET' && url.pathname === '/api/v1/installed-resources') return json(route, []);
    if (method === 'GET' && url.pathname === '/api/v1/auth/me') return json(route, authMe());
    if (method === 'GET' && url.pathname === '/api/v1/auth/tenants') return json(route, [tenant()]);
    if (method === 'GET' && url.pathname === '/api/v1/reports') return json(route, pageResult([{ id: '101', code: 'operation-daily', name: '经营日报', enabled: true, currentDraftVersionId: null, currentPublishedVersionId: '202', versionNo: '1' }]));
    if (method === 'GET' && url.pathname === '/api/v1/reports/101/versions') return json(route, pageResult([{ id: '202', reportDefinitionId: '101', revisionNo: 2, status: 'PUBLISHED', versionNo: '2' }]));
    if (method === 'GET' && url.pathname === '/api/v1/reports/operations/overview') return json(route, overview());
    if (method === 'GET' && url.pathname === '/api/v1/reports/operations/quotas') return json(route, quotas());
    if (method === 'GET' && url.pathname === '/api/v1/reports/operations/trends') return json(route, trends());
    if (method === 'POST' && url.pathname === '/api/v1/reports/operations/cache/invalidate') {
      state.invalidations.push(requestBody(route));
      return json(route, { ...overview().cache, invalidations: '2' });
    }

    throw new Error(`Unhandled reporting API request: ${method} ${url.pathname}${url.search}`);
  });
}

function requestBody<T extends Record<string, unknown> = Record<string, unknown>>(route: Route): T {
  return JSON.parse(route.request().postData() ?? '{}') as T;
}

function json(route: Route, data: unknown) {
  return route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ success: true, data })
  });
}

function pageResult(items: unknown[]) {
  return { items, total: String(items.length), pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false };
}

function tenant() {
  return { tenantId: '101', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: 'Platform Administration', tenantVersion: '0' };
}

function authMe() {
  return { dataScopes: [], tenant: tenant(), principal: { principalType: 'SYS_USER', principalId: '1001', displayName: '报表管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [
      'report:definition:read',
      'report:operation:read',
      'report:operation:write'
    ], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}

function overview() {
  return {
    activeExecutions: '2',
    activeExports: '1',
    recentFailures: '1',
    cache: { hits: '8', misses: '2', puts: '4', invalidations: '1', degraded: '0', estimatedSize: '10', hitRate: 0.8 },
    storage: [{ storageType: 'INLINE', snapshotCount: '4', payloadBytes: '1024', maxPayloadBytes: '512' }],
    failures: [{
      executionId: '501',
      reportDefinitionId: '101',
      reportVersionId: '202',
      errorCode: 'REPORT_BI_TIMEOUT',
      submittedAt: '2026-08-23T08:59:00Z',
      finishedAt: '2026-08-23T09:00:00Z'
    }]
  };
}

function quotas() {
  return [{
    operation: 'EXECUTION',
    scope: 'TENANT',
    limit: '4',
    current: '4',
    allowed: false,
    reasonCode: 'REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED'
  }];
}

function trends() {
  return {
    buckets: [{
      bucketStart: '2026-08-23T08:00:00Z',
      executions: '17',
      failedExecutions: '0',
      exports: '3',
      snapshots: '5',
      snapshotBytes: '4096'
    }, {
      bucketStart: '2026-08-23T09:00:00Z',
      executions: '6',
      failedExecutions: '1',
      exports: '2',
      snapshots: '3',
      snapshotBytes: '2048'
    }]
  };
}
