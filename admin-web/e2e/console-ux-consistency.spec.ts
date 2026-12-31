import { expect, test, type Page } from '@playwright/test';

import { expectScriptBudget } from './scriptBudget';

const session = {
  accessToken: 'console-ux-fixture-access',
  accessTokenExpiresAt: '2099-01-01T00:00:00Z',
  refreshToken: 'console-ux-fixture-refresh',
  refreshTokenExpiresAt: '2099-02-01T00:00:00Z',
  sessionId: '9001'
};
const tenant = { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' };
const me = {
  app: { appId: '1', appCode: 'platform', appName: '平台', appVersion: '0' },
  tenant,
  principal: { principalType: 'SYS_USER', principalId: '5001', displayName: '测试管理员', userType: 'INTERNAL' },
  roleCodes: ['SUPER_ADMIN'], permissionCodes: [], dataScopes: [], primaryOrgId: null,
  orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER'
};
const timestamp = '2026-11-28T00:00:00Z';
const role = { roleId: '7001', tenantId: '1', roleCode: 'OPS', roleName: '运营', userType: 'INTERNAL', status: 'ACTIVE', createdAt: timestamp, updatedAt: timestamp };
const apiPermission = {
  permissionId: '3001', permissionCode: 'iam:role:read', permissionName: '查询角色', permissionType: 'API',
  resourceCode: 'iam:role', actionCode: 'read', status: 'ACTIVE', createdAt: timestamp, updatedAt: timestamp
};
const menuPermission = { ...apiPermission, permissionId: '3002', permissionCode: 'iam:role:*', permissionName: '角色菜单', permissionType: 'MENU', actionCode: '*' };
const firstUser = { userId: '101', username: 'alex-finance', displayName: 'Alex', primaryOrganizationName: '财务部', userType: 'INTERNAL', status: 'ACTIVE' };
const secondUser = { ...firstUser, userId: '102', username: 'alex-ops', primaryOrganizationName: '运营部' };
const apiKey = {
  tenantId: '1', apiKeyId: '9101', userId: '5001', keyName: '报表同步', keyPrefix: 'fixture', keyLast4: '0001',
  keyType: 'NO_EXPIRY', scenarioCode: 'REPORT_SYNC', noExpiryReason: 'fixture', status: 'ACTIVE',
  permissionCodes: [], allowedIpCidrs: [], failureCount: 0, resetCount: 0, createdAt: timestamp, updatedAt: timestamp
};
const resultPage = (items: unknown[]) => ({ items, total: String(items.length), pageNo: 1, pageSize: 20, totalPages: items.length ? '1' : '0', hasNext: false });

async function fixture(page: Page) {
  let menuAttempts = 0;
  let resetAttempts = 0;
  const grants: string[][] = [];
  await page.route('**/api/v1/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    let data: unknown = [];
    if (url.pathname === '/api/v1/auth/bootstrap') data = { externalLoginProviders: [] };
    if (url.pathname === '/api/v1/auth/login') data = { status: 'AUTHENTICATED', tokenType: 'Bearer', ...session };
    if (url.pathname === '/api/v1/auth/me') data = me;
    if (url.pathname === '/api/v1/auth/tenants') data = [tenant];
    if (url.pathname === '/api/v1/security/api-keys') data = [apiKey];
    if (url.pathname === '/api/v1/security/api-keys/9101/reset') {
      if (++resetAttempts === 1) {
        return route.fulfill({ status: 409, json: { success: false, message: '密钥状态已变化' } });
      }
      data = { rawApiKey: 'fixture-one-time-value', apiKey: { ...apiKey, resetCount: 1 } };
    }
    if (url.pathname === '/api/v1/iam/permissions') {
      if (url.searchParams.get('permissionType') === 'MENU' && ++menuAttempts === 1) {
        return route.fulfill({ status: 503, json: { success: false, message: 'fixture query failure' } });
      }
      data = url.searchParams.get('permissionType') === 'MENU' ? [menuPermission] : [apiPermission];
    }
    if (url.pathname === '/api/v1/iam/roles') data = [role];
    if (url.pathname === '/api/v1/iam/roles/7001/menu-permissions') data = { area: 'PLATFORM_CONFIG', menus: [], permissions: [], permissionIds: [], revision: 'revision-1' };
    if (url.pathname === '/api/v1/iam/roles/7001/assignable-users') data = resultPage([url.searchParams.has('keyword') ? secondUser : firstUser]);
    if (url.pathname === '/api/v1/iam/roles/7001/users') {
      if (request.method() === 'POST') grants.push(request.postDataJSON().userIds);
      else data = resultPage([]);
    }
    return route.fulfill({ json: { success: true, data } });
  });
  return { grants };
}

async function login(page: Page) {
  await page.getByLabel('账号', { exact: true }).fill('fixture-admin');
  await page.getByLabel('密码', { exact: true }).fill('fixture-password');
  await page.getByRole('button', { name: '登录', exact: true }).press('Enter');
}

test('keeps login scripts within budget and defers the workbook and PDF engines', async ({ page }) => {
  await fixture(page);
  await page.goto('/login');
  await expect(page.getByLabel('账号', { exact: true })).toBeVisible();
  const paths = await expectScriptBudget(page);
  expect(paths.filter(path => /univer|pdf\.worker|pdfjs|\/rxjs[.-]/i.test(path))).toEqual([]);
});

test('login restores a protected deep link, including its query and hash', async ({ page }) => {
  await fixture(page);
  await page.goto('/platform/permissions?view=bookmark#catalog');
  await expect(page).toHaveURL(/\/login$/);
  await login(page);
  await expect(page).toHaveURL(/\/platform\/permissions\?view=bookmark#catalog$/);
  await expect(page.getByRole('button', { name: '编辑 iam:role:read' })).toBeVisible();
});

test('permission category failure removes previous actions and retry reads the selected category', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await fixture(page);
  await page.goto('/login');
  await login(page);
  await expect(page).not.toHaveURL(/\/login$/);
  await page.goto('/platform/permissions');
  await expect(page.getByRole('button', { name: '编辑 iam:role:read' })).toBeVisible();
  await page.getByRole('tab', { name: 'MENU', exact: true }).click();
  await expect(page.getByRole('button', { name: '编辑 iam:role:read' })).toHaveCount(0);
  await page.getByRole('button', { name: /重\s*试/ }).click();
  await expect(page.getByRole('button', { name: '编辑 iam:role:*' })).toBeVisible();
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test('enables primary actions without fading the text through the button background', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await fixture(page);
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/v1/iam/org-units', async route => {
    await pending;
    await route.fulfill({ json: { success: true, data: [{
      orgId: '9101', tenantId: tenant.tenantId, orgCode: 'demo', orgName: '演示部门',
      orgType: 'DEPARTMENT', path: '/9101/', level: 1, sortNo: 1, status: 'ACTIVE'
    }] } });
  });
  await page.route('**/api/v1/iam/employees**', route => route.fulfill({ json: { success: true, data: resultPage([]) } }));
  await page.goto('/login');
  await login(page);
  await expect(page).not.toHaveURL(/\/login$/);
  await page.goto('/platform/rbac');
  const create = page.getByRole('button', { name: '新建员工' });
  try {
    await expect(create).toBeDisabled();
  } finally {
    release();
  }
  await expect(create).toBeEnabled();
  const fading = await create.evaluate(button => {
    const style = getComputedStyle(button);
    const durations = style.transitionDuration.split(',').map(value => parseFloat(value));
    return style.transitionProperty.split(/,\s*/).filter((name, i) =>
      ['all', 'color', 'background-color', 'background'].includes(name) && durations[i % durations.length] > 0);
  });
  expect(fading).toEqual([]);
});

test('same-name role recipients stay visible and submit their exact identities across a search', async ({ page }) => {
  const { grants } = await fixture(page);
  await page.goto('/login');
  await login(page);
  await expect(page).not.toHaveURL(/\/login$/);
  await page.goto('/platform/rbac');
  await page.getByRole('tab', { name: '角色管理' }).click();
  await page.getByRole('button', { name: '配置权限' }).click();
  await page.getByRole('tab', { name: '用户', exact: true }).click();
  await page.getByRole('button', { name: '添加用户' }).click();
  await page.getByRole('checkbox', { name: 'Alex · alex-finance · 财务部' }).check();
  const query = page.getByPlaceholder('搜索可添加用户');
  await query.fill('alex-ops');
  await query.press('Enter');
  await page.getByRole('checkbox', { name: 'Alex · alex-ops · 运营部' }).check();
  const selected = page.getByRole('list', { name: '待授权用户' });
  await expect(selected).toContainText('alex-finance');
  await expect(selected).toContainText('alex-ops');
  await page.getByRole('button', { name: '确认授权' }).click();
  await expect.poll(() => grants).toEqual([['101', '102']]);
});

test('failed key rotation keeps its confirmation and a successful rotation protects the displayed key', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await fixture(page);
  await page.goto('/login');
  await login(page);
  await expect(page).not.toHaveURL(/\/login$/);
  await page.goto('/platform/account/security');
  await expect(page.getByText('fixture...0001')).toBeInViewport();
  await page.getByRole('button', { name: '更多操作 报表同步 尾号 0001' }).click();
  await page.getByRole('menuitem', { name: /重置/ }).click();
  const confirmation = page.getByRole('dialog', { name: '重置 API Key“报表同步”？' });
  await expect(confirmation).toContainText('fixture...0001');
  await expect(confirmation.getByText(/旧密钥将立即失效/)).toBeVisible();
  await confirmation.getByRole('button', { name: '重置密钥' }).click();
  await expect(confirmation.getByRole('alert')).toBeVisible();
  await confirmation.getByRole('button', { name: '重置密钥' }).click();
  const secret = page.getByRole('dialog', { name: '保存 API Key' });
  await expect(secret.getByLabel('API Key 明文')).toHaveValue('fixture-one-time-value');
  await page.keyboard.press('Escape');
  await expect(secret).toBeVisible();
  await secret.getByRole('button', { name: '我已保存' }).click();
  await expect(secret).not.toBeVisible();
});

test('delivery retry submits only the reviewed page revisions and never falls back to a broad batch', async ({ page }) => {
  await fixture(page);
  const selected = {
    id: '9007199254740993', tenantId: tenant.tenantId, requestId: '80', channel: 'INBOX',
    contentFormat: 'PLAIN_TEXT', messageType: 'OPERATIONS', templateId: '31', templateCode: 'alice-only',
    templateVersion: 1, recipientType: 'SYS_USER', recipientId: '101', bodySnapshot: 'fixture',
    status: 'FAILED', attempts: 1, maxAttempts: 3, createdAt: timestamp, updatedAt: timestamp, versionNo: '7'
  };
  const other = { ...selected, id: '9007199254740994', templateCode: 'bob-only', recipientId: '102' };
  const posts: unknown[] = [];
  await page.route(url => url.pathname.startsWith('/api/v1/notifications/deliveries'), async route => {
    const request = route.request();
    const { pathname, searchParams } = new URL(request.url());
    if (request.method() === 'POST') {
      posts.push({ pathname, body: request.postDataJSON() });
      return route.fulfill({ json: { success: true, data: { items: [{ deliveryId: selected.id, status: 'DISPATCHED' }] } } });
    }
    const rows = [selected, other].filter(row => row.templateCode.includes(searchParams.get('keyword') ?? ''));
    return route.fulfill({ json: { success: true, data: resultPage(rows) } });
  });
  await page.goto('/platform/messages');
  await login(page);
  const keyword = page.getByRole('textbox', { name: /模板编码/ });
  const query = page.getByRole('button', { name: /查\s*询/ });
  const batch = page.getByRole('button', { name: '批量重发' });
  await keyword.fill('NO_MATCH');
  await page.getByRole('combobox', { name: '状态', exact: true }).click();
  await page.locator('.ant-select-item-option').filter({ hasText: '失败' }).click();
  await query.click();
  await expect(page.getByText('没有符合筛选条件的记录')).toBeVisible();
  await expect(batch).toBeDisabled();
  await keyword.fill('alice-only');
  await expect(batch).toBeDisabled();
  await query.click();
  await batch.click();
  const confirmation = page.getByRole('dialog', { name: '确认重发本页 1 条通知？' });
  await expect(confirmation).toContainText(selected.id);
  await expect(confirmation).not.toContainText(other.id);
  expect(posts).toEqual([]);
  await confirmation.getByRole('button', { name: '确认重发' }).click();
  await expect(page.getByText(/已受理 1 条/)).toBeVisible();
  expect(posts).toEqual([{
    pathname: '/api/v1/notifications/deliveries/dispatch-selected',
    body: { selections: [{ deliveryId: selected.id, versionNo: selected.versionNo }] }
  }]);
});

test('a running task keeps the cancellation request across reload until it actually stops', async ({ page }) => {
  await fixture(page);
  const job = {
    id: '301', jobId: '301', tenantId: tenant.tenantId, jobType: 'task', executionScope: 'APP',
    sourceAppId: me.app.appId, payload: {}, resultPayload: {}, triggerMode: 'SCHEDULED', priority: 0,
    status: 'RUNNING', maxAttempts: 3, attempts: 1, progressPercent: 39, steps: [],
    createdAt: timestamp, updatedAt: timestamp, versionNo: '1'
  };
  let requests = 0;
  await page.route(url => url.pathname.startsWith('/api/v1/async-jobs'), async route => {
    const { pathname } = new URL(route.request().url());
    if (pathname.endsWith('/301/cancel')) requests++;
    const row = requests ? { ...job, cancellationRequestedAt: timestamp, versionNo: '2' } : job;
    return route.fulfill({ json: { success: true, data: pathname.endsWith('/async-jobs') ? resultPage([{ ...row, canCancel: requests === 0, canRetry: false }]) : row } });
  });
  await page.goto('/platform/async-jobs');
  await login(page);
  const cancel = page.getByRole('button', { name: '取消', exact: true });
  await cancel.click();
  await page.getByRole('button', { name: '确认取消' }).click();
  await expect(page.getByText('等待停止', { exact: true })).toBeVisible();
  await page.reload();
  await expect(page.getByText('等待停止', { exact: true })).toBeVisible();
  await expect(cancel).toHaveCount(0);
  job.status = 'CANCELLED';
  await page.getByRole('button', { name: '刷新', exact: true }).click();
  await expect(page.getByText('已取消', { exact: true })).toBeVisible();
  expect(requests).toBe(1);
});

test('contract tabs preserve the deep link and leave PDF loading to the preview', async ({ page }) => {
  await fixture(page);
  const pdfScripts: string[] = [];
  page.on('request', request => {
    if (request.resourceType() === 'script' && /pdfJsAdapter|pdf\.worker/i.test(request.url())) {
      pdfScripts.push(request.url());
    }
  });
  await page.goto('/platform/contracts?tab=identity&origin=search#panel');
  await login(page);
  const identity = page.getByRole('tab', { name: '签署身份' });
  const template = page.getByRole('tab', { name: '合同模板' });
  await expect(identity).toHaveAttribute('aria-selected', 'true');
  await template.click();
  await expect(page).toHaveURL(/contracts\?tab=template&origin=search#panel$/);
  // A protocol reload of a fragment URL can add an extra history entry in Firefox.
  await Promise.all([page.waitForEvent('load'), page.evaluate(() => window.location.reload())]);
  await expect(template).toHaveAttribute('aria-selected', 'true');
  await page.goBack();
  await expect(identity).toHaveAttribute('aria-selected', 'true');
  await page.goForward();
  await expect(template).toHaveAttribute('aria-selected', 'true');
  expect(pdfScripts).toEqual([]);
});

for (const abandon of [false, true]) {
  const label = abandon ? '废弃' : '停用';
  const finalStatus = abandon ? 'ABANDONED' : 'RETIRED';
  test(`Skill ${abandon ? 'abandonment' : 'retirement'} checks live references before confirming an exact revision on mobile`, async ({ page }) => {
    await fixture(page);
    const release = {
      definitionId: '71', releaseId: '9007199254740995', releaseNo: 3, metadataScope: 'TENANT',
      status: abandon ? 'STAGED' : 'ACTIVE', bodyAvailable: true, bodyBytes: 5, skillDependencies: [], capabilityDependencies: [],
      versionNo: '4', createdAt: timestamp
    };
    const definition = {
      definitionId: '71', metadataScope: 'TENANT', skillName: '操作指南', skillCode: 'guide',
      status: 'ACTIVE', lastReleaseNo: 3, versionNo: '7', createdAt: timestamp, updatedAt: timestamp
    };
    const releasePath = `/api/v1/agent-skills/71/releases/${release.releaseId}`;
    const checks: string[] = [];
    const writes: unknown[] = [];
    await page.route(/\/api\/v1\/agent-/, async route => {
      const request = route.request();
      const { pathname, search } = new URL(request.url());
      let data: unknown = { items: [] };
      if (pathname === '/api/v1/agent-skills') data = { items: [definition] };
      if (pathname === '/api/v1/agent-skills/71') data = { definition, releases: [release] };
      if (pathname === releasePath + '/content') data = { ...release, contentHash: 'a'.repeat(64), body: 'guide', resourceRefs: [], applicability: {} };
      if (pathname === releasePath + (abandon ? '/abandonment-impact' : '/retirement-impact')) {
        checks.push(request.method() + search);
        data = { ...release, canRetire: !abandon && checks.length > 1, canAbandon: abandon && checks.length > 1, hasOtherBlockers: checks.length === 1,
          pageNo: 1, pageSize: 20, hasNext: false, total: checks.length === 1 ? '1' : '0',
          blockingTotal: checks.length === 1 ? '1' : '0', inFlightTotal: '0',
          references: checks.length === 1 ? [{
            resourceType: 'AGENT_RELEASE', metadataScope: 'TENANT', resourceCode: 'help-desk', versionId: '9007199254740921',
            depth: 2, inFlight: false, blocking: true, status: 'ACTIVE'
          }] : [] };
      }
      if (pathname === releasePath + (abandon ? '/abandon' : '/retire')) {
        writes.push(request.postDataJSON());
        Object.assign(release, { status: finalStatus, versionNo: '5' });
        data = { ...release, action: abandon ? 'ABANDON' : 'RETIRE', operationId: '89999', occurredAt: timestamp,
          idempotencyKey: request.postDataJSON().idempotencyKey };
      }
      return route.fulfill({ json: { success: true, data } });
    });
    await page.goto('/platform/agents?tab=skills-mcp&origin=review#list');
    await login(page);
    const skills = page.getByRole('tab', { name: 'Skill 与 MCP' });
    await expect(skills).toHaveAttribute('aria-selected', 'true');
    await page.getByRole('tab', { name: '定义与发布' }).click();
    await expect(page).toHaveURL(/tab=definitions&origin=review#list$/);
    await page.goBack();
    await expect(skills).toHaveAttribute('aria-selected', 'true');
    await page.setViewportSize({ width: 320, height: 720 });
    await page.getByRole('button', { name: '版本与正文' }).click();
    const drawer = page.getByRole('dialog', { name: 'Skill 版本详情' });
    const action = drawer.getByRole('button', { name: label + '所选版本' });
    await action.click();
    await expect(drawer.getByText(/help-desk.*9007199254740921/)).toBeVisible();
    await expect(drawer.getByText(/还有其他阻断项/)).toBeVisible();
    expect(await drawer.evaluate(element => element.scrollWidth <= element.clientWidth)).toBeTruthy();
    await drawer.getByRole('textbox', { name: '操作原因' }).fill('已完成版本切换');
    const next = drawer.getByRole('button', { name: '继续' + label });
    await expect(next).toBeDisabled();
    await drawer.getByRole('button', { name: '重新检查' }).click();
    await next.click();
    const confirm = page.getByRole('button', { name: '确认' + label });
    await expect(confirm).toBeVisible();
    expect(checks).toEqual(['GET?metadataScope=TENANT&pageNo=1&pageSize=20', 'GET?metadataScope=TENANT&pageNo=1&pageSize=20']);
    expect(writes).toEqual([]);
    await confirm.click();
    await expect(drawer.getByTitle(abandon ? 'r3 · 已废弃' : 'r3 · 已退役', { exact: true })).toBeVisible();
    if (abandon) await expect(action).toHaveCount(0);
    else await expect(action).toBeDisabled();
    expect(writes).toEqual([{ metadataScope: 'TENANT', expectedVersionNo: '4', reason: '已完成版本切换', idempotencyKey: expect.any(String) }]);
    await expect(drawer.getByRole('button', { name: '关闭' }).last()).toBeEnabled();
  });
}

test('a lost deletion can still be reconciled after refresh without storing the reason or replaying the write', async ({ page }) => {
  await fixture(page);
  const definition = {
    definitionId: '81', metadataScope: 'TENANT', skillName: '旧目录', skillCode: 'old-guide',
    status: 'ACTIVE', lastReleaseNo: 0, versionNo: '7', createdAt: timestamp, updatedAt: timestamp
  };
  let key = '';
  let writes = 0;
  let queries = 0;
  await page.route(/\/api\/v1\/agent-/, async route => {
    const request = route.request();
    const { pathname, search } = new URL(request.url());
    let data: unknown = { items: [] };
    if (pathname === '/api/v1/agent-skills' && !writes) data = { items: [definition] };
    if (pathname === '/api/v1/agent-skills/81') data = { definition, releases: [] };
    if (pathname === '/api/v1/agent-skills/81/delete-empty') {
      writes++;
      key = request.postDataJSON().idempotencyKey;
      return route.abort('failed');
    }
    if (key && pathname === '/api/v1/agent-skills/operations/' + key) {
      expect(request.method() + search).toBe('GET?metadataScope=TENANT');
      if (++queries === 1) return route.abort('failed');
      data = { definitionId: '81', metadataScope: 'TENANT', status: 'DELETED', versionNo: '8',
        action: 'DELETE_EMPTY', operationId: '9007199254740998', occurredAt: timestamp, idempotencyKey: key };
    }
    return route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/agents?tab=skills-mcp');
  await login(page);
  await page.getByRole('button', { name: '版本与正文' }).click();
  await page.getByRole('button', { name: '删除空目录' }).click();
  await page.getByRole('textbox', { name: '操作原因' }).fill('旧目录清理，待核对');
  await page.getByRole('button', { name: '继续删除' }).click();
  await page.getByRole('button', { name: '确认删除' }).click();
  await expect(page.getByText('操作结果待核对', { exact: true })).toBeVisible();
  const stored = await page.evaluate(() => JSON.stringify(sessionStorage));
  expect(stored).toContain(key);
  expect(stored).not.toContain('旧目录清理');
  await page.reload();
  await expect(page.getByText(/目录 81 的删除结果待核对/)).toBeVisible();
  await page.getByRole('button', { name: '查询操作结果' }).click();
  await expect(page.getByText(/已确认删除.*9007199254740998/)).toBeVisible();
  await expect(page.getByRole('button', { name: '查询操作结果' })).toHaveCount(0);
  expect(await page.evaluate(() => JSON.stringify(sessionStorage))).not.toContain(key);
  expect(writes).toBe(1);
  expect(queries).toBe(2);
});

test('dashboard fields fit their card in a narrow dialog and tablet workspace', async ({ page }) => {
  await fixture(page);
  await page.route('**/api/v1/bi/charts?*', route => route.fulfill({ json: { success: true, data: resultPage([]) } }));
  await page.goto('/platform/bi/dashboards/new/designer');
  await login(page);
  const description = page.getByRole('textbox', { name: 'Dashboard 描述' });
  await expect(description).toBeEditable();
  await description.fill('保留编辑中的看板说明');
  for (const width of [1440, 768, 390]) {
    await page.setViewportSize({ width, height: 850 });
    await expect(description).toBeVisible();
    await expect(description).toHaveValue('保留编辑中的看板说明');
    await expect.poll(() => description.evaluate(input => {
      const form = input.closest('form')!;
      return form.scrollWidth <= form.clientWidth && document.documentElement.scrollWidth <= window.innerWidth;
    })).toBe(true);
  }
});

test('keeps the console header within the first narrow frame and retains mobile menu actions', async ({ page }) => {
  await fixture(page);
  await page.route('**/api/v1/auth/tenants', route => route.fulfill({ json: { success: true, data: [
    tenant, { ...tenant, tenantId: '2', tenantCode: 'second', tenantName: '另一租户' }
  ] } }));
  await page.goto('/platform/permissions');
  await login(page);
  const header = page.locator('.admin-layout__header');
  const desktopTenant = header.getByRole('combobox', { name: '当前租户' });
  await expect(desktopTenant).toBeVisible();
  const firstFrame = await page.evaluateHandle(() => {
    const sample = { width: 0 };
    window.addEventListener('resize', () => { sample.width = document.documentElement.scrollWidth; }, { once: true });
    return sample;
  });
  await page.setViewportSize({ width: 320, height: 720 });
  await expect(header.getByRole('button', { name: '打开导航' })).toBeVisible();
  expect(await firstFrame.evaluate(sample => sample.width)).toBe(320);
  await firstFrame.dispose();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
  await header.getByRole('button', { name: /打开用户菜单/ }).click();
  for (const name of [/切换租户/, /返回业务后台/, /退出/]) {
    await expect(page.getByRole('menuitem', { name })).toBeVisible();
  }
  await page.keyboard.press('Escape');
  await page.setViewportSize({ width: 1280, height: 720 });
  await expect(desktopTenant).toBeVisible();
  await expect(header.getByRole('button', { name: '返回业务后台' })).toBeVisible();
});

test('directory checks current impact, retains the reason across conflicts and reconciles without replay', async ({ page }) => {
  await fixture(page);
  const resource = { resourceId: '9007199254740993', resourceType: 'DEFINITION', metadataScope: 'TENANT',
    name: '服务助手', code: 'service-helper', versionNo: '11', status: 'ACTIVE' };
  const path = '/api/v1/agent-directories/definitions';
  const writes: Record<string, string>[] = [];
  let receipts = 0;
  await page.route('**/api/v1/agent-directories/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    if (request.method() === 'GET') expect(url.searchParams.get('metadataScope')).toBe('TENANT');
    let data: unknown;
    if (url.pathname === path) {
      expect(url.searchParams.get('pageSize')).toBe('20');
      data = { items: [resource] };
    } else if (url.pathname === path + '/' + resource.resourceId + '/impact') {
      data = { ...resource, action: 'DISABLE', allowed: true, activeVersions: '2', activeAliases: '1',
        inFlightRuns: '0', hasOtherImpact: true };
    } else if (url.pathname === path + '/' + resource.resourceId + '/disable') {
      writes.push(request.postDataJSON());
      if (writes.length === 1) {
        resource.versionNo = '12';
        return route.fulfill({ status: 409, json: { success: false, code: 'AGENT_DIRECTORY_VERSION_CONFLICT' } });
      }
      Object.assign(resource, { versionNo: '13', status: 'DISABLED' });
      return route.abort('failed');
    } else if (writes.length === 2 && url.pathname === path + '/operations/' + writes[1].idempotencyKey) {
      if (++receipts === 1) return route.abort('failed');
      data = { ...resource, operationId: '412', action: 'DISABLE', idempotencyKey: writes[1].idempotencyKey, occurredAt: timestamp };
    } else throw new Error('Unexpected directory path ' + url.pathname);
    return route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/agents?tab=directories&origin=review#list');
  await login(page);
  await expect(page.getByRole('tab', { name: '资源与版本' })).toHaveAttribute('aria-selected', 'true');
  await page.setViewportSize({ width: 320, height: 720 });
  const check = page.getByRole('button', { name: /检查停用 service-helper/ });
  await expect(check).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy();
  await check.click();
  const drawer = page.getByRole('dialog', { name: '停用Agent 定义' });
  await expect(drawer.getByText(/还有当前范围外的影响/)).toBeVisible();
  expect(await drawer.evaluate(element => element.scrollWidth <= element.clientWidth)).toBeTruthy();
  const submit = drawer.getByRole('button', { name: '提交停用' });
  await expect(submit).toBeDisabled();
  const reason = drawer.getByRole('textbox', { name: /操作原因/ });
  await reason.fill('计划下线，等待替换');
  await submit.click();
  const confirm = page.getByRole('button', { name: '确认停用' });
  await expect(confirm).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(confirm).toBeHidden();
  await expect(submit).toBeFocused();
  await expect(reason).toHaveValue('计划下线，等待替换');
  expect(writes).toHaveLength(0);
  await submit.click();
  await confirm.click();
  await expect(drawer.getByText(/资源状态或修订已变化/)).toBeVisible();
  await expect(submit).toBeDisabled();
  await drawer.getByRole('button', { name: '核对最新修订' }).click();
  await expect(drawer.getByText(/修订 12/)).toBeVisible();
  await expect(reason).toHaveValue('计划下线，等待替换');
  await submit.click();
  await confirm.click();
  await expect(drawer.getByText(/结果尚未确认/)).toBeVisible();
  expect(writes).toEqual(['11', '12'].map(expectedVersionNo => ({
    expectedVersionNo, idempotencyKey: expect.any(String), metadataScope: 'TENANT', reason: '计划下线，等待替换'
  })));
  expect(writes[1].idempotencyKey).not.toEqual(writes[0].idempotencyKey);
  const pending = await page.evaluate(() => JSON.stringify(sessionStorage));
  expect(pending).toContain(writes[1].idempotencyKey);
  expect(pending).not.toContain('计划下线');
  await page.reload();
  await page.getByRole('button', { name: '查询操作结果' }).click();
  await expect(page.getByText(/已确认停用.*412/)).toBeVisible();
  await expect(page.getByRole('button', { name: /检查启用 service-helper/ })).toBeVisible();
  expect(await page.evaluate(() => JSON.stringify(sessionStorage))).not.toContain(writes[1].idempotencyKey);
  expect(writes).toHaveLength(2);
  expect(receipts).toBe(2);
});

test('directory pages remain scoped and a superseded missing receipt cannot lock a resource', async ({ page }) => {
  await fixture(page);
  const resource = { resourceType: 'DEFINITION', metadataScope: 'TENANT', code: 'main', name: '助手',
    status: 'ACTIVE', resourceId: '21', versionNo: '2' };
  const path = '/api/v1/agent-directories/definitions';
  const writes: string[] = [];
  let lookups = 0;
  await page.route('**/api/v1/agent-directories/**', async route => {
    const request = route.request();
    const { pathname, searchParams } = new URL(request.url());
    let data: unknown;
    if (pathname === path) {
      expect(searchParams.get('metadataScope')).toBe('TENANT');
      if (searchParams.has('keyword')) {
        expect(searchParams.get('keyword')).toBe('main');
        expect(searchParams.has('afterId')).toBe(false);
      }
      data = searchParams.has('keyword') || searchParams.get('afterId') === '20'
        ? { items: [resource] }
        : { items: Array.from({ length: 20 }, (_, index) => ({ ...resource, resourceId: String(index + 1), code: 'row-' + index })), nextId: '20' };
    } else if (pathname === path + '/21/impact') {
      data = { ...resource, action: 'DISABLE', activeVersions: '1', activeAliases: '0', inFlightRuns: '0',
        hasOtherImpact: false, allowed: true };
    } else if (pathname === path + '/21/disable') {
      writes.push(request.postDataJSON().idempotencyKey);
      resource.versionNo = '3';
      return route.abort('failed');
    } else if (writes[0] && pathname === path + '/operations/' + writes[0]) {
      lookups++;
      return route.fulfill({ status: 404, json: { success: false, code: 'AGENT_DIRECTORY_OPERATION_NOT_FOUND', message: '回执不存在' } });
    } else throw new Error('unexpected path ' + pathname);
    return route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/agents?tab=directories');
  await login(page);
  await page.getByRole('button', { name: '下一页' }).click();
  await expect(page.getByText(/第 2 页 · 本页 1 条/)).toBeVisible();
  await page.getByRole('button', { name: '上一页' }).click();
  await expect(page.getByText(/第 1 页 · 本页 20 条/)).toBeVisible();
  const search = page.getByRole('textbox', { name: '名称或编码' });
  await search.fill('main');
  await search.press('Enter');
  await page.getByRole('button', { name: /检查停用 main/ }).click();
  await page.getByRole('textbox', { name: /操作原因/ }).fill('此请求不会送达');
  await page.getByRole('button', { name: '提交停用' }).click();
  await page.getByRole('button', { name: '确认停用' }).click();
  await expect(page.getByRole('button', { name: '重新检查原操作' })).toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: '下一页' }).click();
  await page.getByRole('button', { name: /核对结果 main/ }).click();
  const drawer = page.getByRole('dialog', { name: '停用Agent 定义' });
  await expect(drawer.getByRole('button', { name: '结束旧修订核对' })).toHaveCount(0);
  await drawer.getByRole('button', { name: '查询操作结果' }).click();
  await drawer.getByRole('button', { name: '结束旧修订核对' }).click();
  await page.getByRole('button', { name: '结束核对', exact: true }).click();
  await expect(drawer.getByRole('textbox', { name: /操作原因/ })).toHaveValue('');
  await expect(drawer.getByRole('button', { name: '提交停用' })).toBeDisabled();
  expect(await page.evaluate(() => JSON.stringify(sessionStorage))).not.toContain(writes[0]);
  expect(writes).toHaveLength(1);
  expect(lookups).toBe(2);
});

test('version management blocks referenced retirement, confirms the exact emergency action and recovers without replay', async ({ page }) => {
  await fixture(page);
  const resource = { resourceId: '9007199254740993', resourceType: 'DEFINITION', metadataScope: 'TENANT',
    name: '服务助手', code: 'service-helper', versionNo: '11', status: 'ACTIVE' };
  const version = { versionId: '9007199254740997', version: 4, status: 'ACTIVE', versionNo: '17', contentHash: 'e'.repeat(64) };
  const path = '/api/v1/agent-lifecycle/definitions';
  const root = path + '/' + resource.resourceId;
  const writes: Record<string, string>[] = [];
  let receipts = 0;
  await page.route('**/api/v1/agent-directories/definitions?*', route =>
    route.fulfill({ json: { success: true, data: { items: [resource] } } }));
  await page.route('**/api/v1/agent-lifecycle/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    if (request.method() === 'GET') expect(url.searchParams.get('metadataScope')).toBe('TENANT');
    let data: unknown;
    if (url.pathname === root + '/versions') {
      data = { items: [version] };
    } else if (url.pathname === root + '/impact') {
      expect(url.searchParams.get('versionId')).toBe(version.versionId);
      const action = url.searchParams.get('action');
      const allowed = action === 'SECURITY_RETIRE';
      data = { ...resource, ...version, action, allowed, reasonCode: allowed ? null : 'AGENT_LIFECYCLE_IN_USE',
        items: [{ type: 'AGENT_ALIAS', id: '518', status: 'ACTIVE', direct: true, blocking: true, inFlight: false }],
        total: '1', totalPages: '1', blockingTotal: '1', inFlightTotal: '0', pageNo: 1, pageSize: 20,
        hasNext: false, hasOtherImpact: true };
    } else if (url.pathname === root + '/security-retire') {
      writes.push(request.postDataJSON());
      version.status = 'RETIRED';
      return route.abort('failed');
    } else if (writes.length === 1 && url.pathname === path + '/operations/' + writes[0].idempotencyKey) {
      if (++receipts === 1) return route.abort('failed');
      data = { ...resource, versionId: version.versionId, status: 'RETIRED', versionNo: '18', action: 'SECURITY_RETIRE',
        operationId: '10093', idempotencyKey: writes[0].idempotencyKey, occurredAt: timestamp };
    } else throw new Error('Unexpected lifecycle request ' + url.pathname);
    return route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/agents?tab=directories');
  await login(page);
  await page.setViewportSize({ width: 320, height: 720 });
  await page.getByRole('button', { name: /版本管理 service-helper/ }).click();
  const drawer = page.getByRole('dialog', { name: 'Agent 定义版本管理' });
  await expect(drawer.locator("summary").first()).toBeVisible();
  expect(await drawer.locator("summary").first().evaluate(el => el.getBoundingClientRect().height)).toBeGreaterThanOrEqual(24);
  await drawer.locator("summary").first().press("Enter");
  await expect(drawer.getByText(version.contentHash)).toBeVisible();
  await drawer.getByRole('button', { name: '检查退役 v4' }).click();
  await expect(drawer.getByText(/有引用阻止此操作/)).toBeVisible();
  await expect(drawer.getByText(/Agent 别名 · ID 518/)).toBeVisible();
  await expect(drawer.getByRole('button', { name: '提交退役' })).toBeDisabled();
  await drawer.getByRole('button', { name: '返回版本列表' }).click();
  await drawer.getByRole('button', { name: '检查安全退役 v4' }).click();
  await expect(drawer.getByText(/还有当前范围外的影响/)).toBeVisible();
  expect(await drawer.evaluate(element => element.scrollWidth <= element.clientWidth)).toBeTruthy();
  const reason = drawer.getByRole('textbox', { name: /操作原因/ });
  const submit = drawer.getByRole('button', { name: '提交安全退役' });
  const confirm = page.getByRole('button', { name: '确认安全退役' });
  await reason.fill('暂停旧版本执行');
  await submit.click();
  await expect(confirm).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(confirm).toBeHidden();
  await expect(submit).toBeFocused();
  await expect(reason).toHaveValue('暂停旧版本执行');
  expect(writes).toHaveLength(0);
  await submit.click();
  await confirm.click();
  await expect(drawer.getByText(/结果尚未确认/)).toBeVisible();
  expect(writes).toEqual([{ metadataScope: 'TENANT', versionId: version.versionId,
    expectedVersionNo: '17', reason: '暂停旧版本执行', idempotencyKey: expect.any(String) }]);
  expect(await page.evaluate(() => JSON.stringify(sessionStorage))).not.toContain('暂停旧版本执行');
  await page.reload();
  await page.getByRole('button', { name: '查询操作结果' }).click();
  await expect(page.getByText(/操作 ID 10093/)).toBeVisible();
  expect(writes).toHaveLength(1);
});

test('a missing unbind receipt can be checked again and dismissed without repeating the action', async ({ page }) => {
  await fixture(page);
  const alias = { resourceId: '284', resourceType: 'ALIAS', metadataScope: 'TENANT', definitionId: '96', releaseId: '942',
    name: '服务入口', code: 'current', versionNo: '2', status: 'DISABLED' };
  await page.route('**/api/v1/agent-directories/**', async route => {
    const items = new URL(route.request().url()).pathname.endsWith('/aliases') ? [alias] : [];
    return route.fulfill({ json: { success: true, data: { items } } });
  });
  let writes = 0;
  let reads = 0;
  await page.route('**/api/v1/agent-lifecycle/aliases/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.pathname.endsWith('/284/impact')) {
      expect(url.searchParams.has('versionId')).toBeFalsy();
      return route.fulfill({ json: { success: true, data: {
        ...alias, action: 'UNBIND', allowed: true, items: [], total: '0', totalPages: '0',
        blockingTotal: '0', inFlightTotal: '0', pageNo: 1, pageSize: 20, hasNext: false, hasOtherImpact: false
      } } });
    }
    if (url.pathname.endsWith('/284/unbind')) {
      expect(request.postDataJSON()).toEqual({ expectedVersionNo: '2', reason: '移除旧入口',
        metadataScope: 'TENANT', idempotencyKey: expect.any(String) });
      writes++;
      return route.abort('failed');
    }
    if (!url.pathname.includes('/operations/')) throw new Error('Unexpected alias request');
    reads++;
    return route.fulfill({ status: 404, json: { success: false, code: 'AGENT_LIFECYCLE_OPERATION_NOT_FOUND' } });
  });
  await page.goto('/platform/agents?tab=directories');
  await login(page);
  await page.getByRole('combobox', { name: '资源类型' }).press('Enter');
  await page.getByText('Agent 别名', { exact: true }).last().click();
  const open = page.getByRole('button', { name: /检查解绑 current/ });
  await open.click();
  const drawer = page.getByRole('dialog', { name: '解绑Agent 别名' });
  await drawer.getByRole('textbox', { name: /操作原因/ }).fill('移除旧入口');
  await drawer.getByRole('button', { name: '提交解绑' }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(drawer.getByText(/结果尚未确认/)).toBeVisible();
  await drawer.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(open).toBeDisabled();
  await page.getByRole('button', { name: '查询操作结果' }).click();
  await page.getByRole('button', { name: '结束本地核对' }).click();
  await page.getByRole('button', { name: '仅清除标识' }).click();
  await expect(open).toBeEnabled();
  expect(writes).toBe(1);
  expect(reads).toBeGreaterThanOrEqual(3);
});

test('the workflow launcher stays visible when mobile filters are collapsed and through resize', async ({ page }) => {
  await fixture(page);
  await page.route('**/api/v1/workflows/runs?*', route => route.fulfill({ json: { success: true, data: resultPage([]) } }));
  await page.route('**/api/v1/workflow/templates?*', route => route.fulfill({ json: { success: true, data: resultPage([]) } }));
  await page.setViewportSize({ width: 320, height: 720 });
  await page.goto('/platform/workflow-runs');
  await login(page);
  await expect(page.getByRole('button', { name: /筛选条件/ })).toHaveAttribute('aria-expanded', 'false');
  await page.getByRole('button', { name: '启动工作流' }).click();
  const dialog = page.getByRole('dialog', { name: '启动工作流' });
  await dialog.getByLabel('流程编码').fill('agent-onboarding');
  await page.setViewportSize({ width: 1024, height: 768 });
  await expect(dialog.getByLabel('流程编码')).toHaveValue('agent-onboarding');
});

test('a narrow Skill drawer keeps the full pager inside the results and retains keyboard focus', async ({ page }) => {
  await fixture(page);
  await page.setViewportSize({ width: 320, height: 720 });
  const definition = {
    definitionId: '10', metadataScope: 'TENANT', skillCode: 'sample', skillName: '测试技能', status: 'ACTIVE',
    lastReleaseNo: 1, versionNo: '3', createdAt: timestamp, updatedAt: timestamp
  };
  const release = {
    definitionId: '10', metadataScope: 'TENANT', releaseId: '21', releaseNo: 1, status: 'ACTIVE', bodyAvailable: true,
    bodyBytes: 7, skillDependencies: [], capabilityDependencies: [], versionNo: '4', createdAt: timestamp
  };
  const requests: string[] = [];
  await page.route(/\/api\/v1\/agent-skills(?:[/?]|$)/, route => {
    const url = new URL(route.request().url());
    const reply = (data: unknown) => route.fulfill({ json: { success: true, data } });
    if (url.pathname === '/api/v1/agent-skills') return reply({ items: [definition], nextDefinitionId: null });
    if (url.pathname === '/api/v1/agent-skills/10') return reply({ definition, releases: [release] });
    if (url.pathname === '/api/v1/agent-skills/10/releases/21/content' && route.request().method() === 'GET') {
      return reply({ ...release, contentHash: 'a'.repeat(64), body: 'example', resourceRefs: [], applicability: {} });
    }
    const pageNo = Number(url.searchParams.get('pageNo'));
    requests.push(route.request().method() + ' ' + url.pathname.split('/').pop() + ' ' + pageNo);
    const references = Array.from({ length: pageNo === 4 ? 1 : 20 }, (_, index) => ({
      resourceType: 'AGENT_RUN', resourceCode: 'example', metadataScope: 'TENANT', versionId: String((pageNo - 1) * 20 + index + 1),
      status: 'SUCCEEDED', depth: 2, blocking: false, inFlight: false
    }));
    return reply({
      ...release, references, pageNo, pageSize: 20, hasNext: pageNo < 4, total: '61', blockingTotal: '0', inFlightTotal: '0',
      canRetire: true, canAbandon: false, hasOtherBlockers: false
    });
  });
  await page.goto('/platform/agents?tab=skills-mcp');
  await login(page);
  await page.getByRole('button', { name: '版本与正文' }).click();
  await page.getByRole('button', { name: '停用所选版本' }).click();
  const nav = page.getByRole('navigation', { name: '引用分页' });
  await expect(nav).toBeVisible();
  expect(await nav.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
  const input = nav.getByRole('textbox', { name: '跳转页码' });
  await input.fill('4');
  await input.press('Enter');
  await expect(page.getByRole('listitem').filter({ hasText: 'example · ID 61' })).toBeVisible();
  await expect(nav.getByRole('status')).toHaveText('第 4 / 4 页');
  await expect(page.getByRole('group', { name: '引用检查' })).toBeFocused();
  await expect(nav.getByRole('button', { name: '末页' })).toBeDisabled();
  expect(requests).toEqual(['GET retirement-impact 1', 'GET retirement-impact 4']);
});

async function openWorkflowStart(page: Page) {
  await fixture(page);
  await page.setViewportSize({ width: 320, height: 720 });
  await page.route('**/api/v1/workflows/runs?*', route => route.fulfill({ json: { success: true, data: resultPage([]) } }));
  await page.route('**/api/v1/workflow/templates?*', route => route.fulfill({ json: { success: true, data: resultPage([]) } }));
  const fields = [
    { path: 'amounts', type: 'LIST', elementType: 'NUMBER', required: true, nullable: false },
    ...Array.from({ length: 16 }, (_, i) => ({ path: 'note' + i, type: 'STRING', elementType: null, required: false, nullable: i === 15 }))
  ];
  const previews: string[] = [];
  await page.route('**/api/v1/workflows/runs/manual/preview?*', route => {
    const flowCode = new URL(route.request().url()).searchParams.get('flowCode') ?? '';
    previews.push(flowCode);
    return route.fulfill({ json: { success: true, data: {
      appId: '1', appName: '平台', tenantId: '1', tenantCode: 'admin', tenantName: '管理租户', flowCode, flowName: '测试流程',
      metadataScope: 'APP', version: 2, inputMode: 'DECLARED', confirmationDigest: 'sha256:' + 'b'.repeat(64), fields, effects: []
    } } });
  });
  await page.goto('/platform/workflow-runs');
  await login(page);
  await page.getByRole('button', { name: '启动工作流' }).click();
  const dialog = page.getByRole('dialog', { name: '启动工作流' });
  await dialog.getByLabel('流程编码').fill('sample');
  return { dialog, previews };
}

test('rechecks a manual workflow without truncating the code, replaying a start or losing the previous input', async ({ page }) => {
  const writes: string[] = [];
  page.on('request', request => {
    if (request.method() === 'POST' && request.url().endsWith('/workflows/runs/manual')) writes.push(request.url());
  });
  const { dialog, previews } = await openWorkflowStart(page);
  const code = dialog.getByLabel('流程编码');
  await code.fill('a'.repeat(257));
  await code.press('Enter');
  await expect(code).toHaveAccessibleDescription(/256/);
  await expect(code).toHaveValue('a'.repeat(257));
  await code.fill('sample');
  const version = dialog.getByLabel('指定版本（可选）');
  await version.fill('2147483648');
  await version.press('Enter');
  await expect(version).toHaveAccessibleDescription(/2147483647/);
  expect(previews).toEqual([]);
  await version.fill('2');
  await version.press('Enter');
  const note = dialog.getByLabel('note15', { exact: true });
  await note.fill('原流程的最后一行');
  const setNull = dialog.getByRole('checkbox', { name: /note15/ });
  await setNull.check();
  await expect(note).toBeDisabled();
  await expect(note).toHaveValue('');
  await setNull.press('Space');
  await expect(note).toBeEditable();
  await expect(note).toHaveValue('原流程的最后一行');
  await dialog.getByRole('button', { name: '修改流程或版本' }).click();
  await expect(code).toBeFocused();
  await code.fill('other');
  await code.press('Enter');
  await page.getByRole('button', { name: '保留原输入' }).click();
  await dialog.getByRole('button', { name: '查看原输入' }).click();
  const previous = dialog.getByLabel('原输入 note15');
  await expect(previous).toHaveValue('原流程的最后一行');
  await expect(previous).not.toBeEditable();
  await expect(dialog.getByRole('button', { name: '确认启动' })).toHaveCount(0);
  await code.fill('sample');
  await code.press('Enter');
  await expect(note).toHaveValue('原流程的最后一行');
  expect(previews).toEqual(['sample', 'other', 'sample']);
  expect(writes).toEqual([]);
});

test('a workflow precision error selects only the affected list item in a long form', async ({ page }) => {
  const { dialog } = await openWorkflowStart(page);
  await dialog.getByRole('button', { name: '检查版本' }).click();
  const input = dialog.getByLabel('amounts', { exact: true });
  await input.fill('[0, 1, 1e-400, 1e-400, 3]');
  await dialog.getByLabel('note15', { exact: true }).fill('最后一行');
  await dialog.getByRole('button', { name: '确认启动' }).click();
  await expect(input).toBeFocused();
  await expect(input).toBeInViewport();
  await expect(input).toHaveAccessibleDescription(/第 3 项.*精度/);
  expect(await input.evaluate((el: HTMLTextAreaElement) => [el.selectionStart, el.selectionEnd])).toEqual([7, 13]);
  await page.keyboard.type('2');
  await expect(input).toHaveValue('[0, 1, 2, 1e-400, 3]');
  await expect(dialog.getByLabel('note15', { exact: true })).toHaveValue('最后一行');
  await expect(page.getByRole('button', { name: '确定启动' })).toHaveCount(0);
});

test('reveals a selected error deep inside a scrolling workflow list before typing replaces it', async ({ page }) => {
  const { dialog } = await openWorkflowStart(page);
  await dialog.getByRole('button', { name: '检查版本' }).click();
  const input = dialog.getByLabel('amounts', { exact: true });
  const items = Array.from({ length: 128 }, (_, i) => String(i + 1));
  items[114] = '1e-410';
  items[121] = '"1,2"';
  const source = '[' + items.join(',\n') + ']';
  await input.fill(source);
  await input.evaluate(el => { el.scrollTop = 0; });
  await dialog.getByRole('button', { name: '确认启动' }).click();
  await expect(input).toBeFocused();
  await expect(input).toHaveAccessibleDescription(/第 115 项.*精度/);
  const selection = await input.evaluate((el: HTMLTextAreaElement) => {
    const style = getComputedStyle(el);
    const height = parseFloat(style.lineHeight);
    const top = 114 * height + parseFloat(style.paddingTop) - el.scrollTop;
    return { selected: el.value.slice(el.selectionStart, el.selectionEnd), visible: top >= 0 && top + height <= el.clientHeight };
  });
  expect(selection).toEqual({ selected: '1e-410', visible: true });
  await page.keyboard.type('115');
  await expect(input).toHaveValue(source.replace('1e-410', '115'));
  await dialog.getByRole('button', { name: '确认启动' }).click();
  await expect(input).toBeFocused();
  await expect(input).toHaveAccessibleDescription(/第 122 项.*数字/);
  await page.keyboard.type('122');
  await expect(input).toHaveValue(source.replace('1e-410', '115').replace('"1,2"', '122'));
  await expect(page.getByRole('button', { name: '确定启动' })).toHaveCount(0);
});

for (const width of [1280, 390]) {
  const compact = width < 768;
  const second = { ...tenant, tenantId: '2', tenantCode: 'second', tenantName: '另一租户' };

  async function openTenantSwitch(page: Page) {
    await page.goto('/platform/permissions');
    await login(page);
    const field = page.getByRole('combobox', { name: '当前租户' });
    await expect(field).toBeVisible();
    const trigger = page.getByRole('button', { name: /打开用户菜单/ });
    await page.setViewportSize({ width, height: 760 });
    const open = async () => {
      await trigger.click();
      await page.getByRole('menuitem', { name: '切换租户' }).click();
      await expect(field).toBeFocused();
    };
    if (compact) await open();
    await field.press('ArrowDown');
    await field.press('ArrowDown');
    return { field, trigger, open };
  }

  test('restores tenant switch focus once after a full document reload at ' + width, async ({ page }) => {
    await fixture(page);
    let current = tenant;
    await page.route('**/api/v1/auth/me', route => route.fulfill({ json: { success: true, data: { ...me, tenant: current } } }));
    await page.route('**/api/v1/auth/tenants', route => route.fulfill({ json: { success: true, data: [tenant, second] } }));
    await page.route('**/api/v1/auth/tenant', route => {
      expect(route.request().postDataJSON().tenantId).toBe(second.tenantId);
      current = second;
      return route.fulfill({ json: { success: true, data: {
        status: 'AUTHENTICATED', tokenType: 'Bearer', ...session, sessionId: '9002'
      } } });
    });
    const { field, trigger, open } = await openTenantSwitch(page);
    await Promise.all([page.waitForEvent('domcontentloaded'), field.press('Enter')]);
    await expect(compact ? trigger : field).toBeFocused({ timeout: 5000 });
    if (compact) await open();
    await expect(page.locator('.console-tenant-select .ant-select-selection-item:visible')).toHaveText('另一租户');
    await page.reload();
    const target = compact ? trigger : field;
    await expect(target).toBeVisible();
    await expect(target).not.toBeFocused();
  });

  test('refreshes the tenant directory after a rejected switch and supports keyboard retry at ' + width, async ({ page }) => {
    await fixture(page);
    let failNextRead = false;
    const failure = { status: 503, json: { success: false, code: 'UNAVAILABLE' } };
    await page.route('**/api/v1/auth/tenants', route => {
      if (!failNextRead) return route.fulfill({ json: { success: true, data: [tenant, second] } });
      failNextRead = false;
      return route.fulfill(failure);
    });
    await page.route('**/api/v1/auth/tenant', route => {
      failNextRead = true;
      return route.fulfill(failure);
    });
    const { field } = await openTenantSwitch(page);
    await field.press('Enter');
    await expect(page.getByText('租户切换失败', { exact: true })).toBeVisible();
    const retry = page.getByRole('button', { name: '重试加载租户', exact: true });
    await expect(retry).toBeFocused({ timeout: 3500 });
    await retry.press('Enter');
    await expect(field).toBeFocused();
    await expect(page.locator('.console-tenant-select .ant-select-selection-item:visible')).toHaveText('管理租户');
  });
}
