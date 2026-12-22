import { expect, test, type Page } from '@playwright/test';
import { tabThroughControls } from './keyboard';

const timestamp = '2026-11-28T00:00:00Z';
const tenant = { tenantId: '101', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '1' };
const me = {
  tenant,
  app: { appId: '10', appCode: 'platform', appName: '管理后台', appVersion: '1' },
  principal: { principalId: '1001', principalType: 'SYS_USER', userType: 'INTERNAL', displayName: '测试管理员' },
  roleCodes: ['SUPER_ADMIN'], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [],
  authMethod: 'BEARER', traceId: null
};

const jobs = (length: number) => Array.from({ length }, (_, i) => ({
  tenantId: tenant.tenantId, executionScope: 'APP', sourceAppId: me.app.appId,
  jobId: String(101 + i), jobType: `导入任务${101 + i}`, bizType: 'IMPORT', bizId: `sample-${i}`,
  status: 'RUNNING', canRetry: false, canCancel: true, attempts: 1, maxAttempts: 3, progressPercent: 35,
  versionNo: '1', createdAt: timestamp, updatedAt: timestamp
}));

async function prepareList(page: Page, rowCount = 47, permissionName = '查询目录') {
  const records = jobs(rowCount);
  await page.addInitScript(() => {
    localStorage.setItem('saasforge.admin.authSession', JSON.stringify({
      accessToken: 'fixture-list', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-renew', refreshTokenExpiresAt: '2099-02-01T00:00:00Z',
      sessionId: '9001', version: 'responsive-spec'
    }));
  });
  const requests: number[] = [];
  await page.route('**/api/v1/**', async route => {
    const request = route.request();
    const { pathname, searchParams } = new URL(request.url());
    if (request.method() !== 'GET') return route.abort();
    const pageNo = Number(searchParams.get('pageNo') ?? 1);
    const pageSize = Number(searchParams.get('pageSize') ?? 20);
    const send = (data: unknown) => route.fulfill({ json: { success: true, data } });
    if (pathname === '/api/v1/auth/me') return send(me);
    if (pathname === '/api/v1/auth/tenants') return send([tenant]);
    if (pathname === '/api/v1/iam/permissions') return send([{
      tenantId: tenant.tenantId, permissionId: '310', permissionCode: 'sample:directory:read',
      permissionName, permissionType: 'API', resourceCode: 'sample:directory', actionCode: 'read',
      status: 'ACTIVE', metadataScope: 'GLOBAL', apiKeyEnabled: false, apiKeyRiskLevel: 'FORBIDDEN',
      description: '查看目录内容', createdAt: timestamp, updatedAt: timestamp
    }]);
    if (pathname === '/api/v1/async-jobs') requests.push(pageNo);
    if (!searchParams.has('pageNo')) return send([]);
    const all = pathname === '/api/v1/async-jobs' ? records : [];
    return send({
      items: all.slice((pageNo - 1) * pageSize, pageNo * pageSize),
      pageNo, pageSize, total: String(all.length), totalPages: String(Math.ceil(all.length / pageSize)),
      hasNext: pageNo * pageSize < all.length
    });
  });
  return requests;
}

test.use({ contextOptions: { reducedMotion: 'reduce' } });

test('the full table remains keyboard scrollable after expanding grouped columns and resizing', async ({ page }) => {
  const requests = await prepareList(page);
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto('/platform/async-jobs');
  await page.getByRole('button', { name: '展开全部列' }).press('Enter');
  const scroller = page.getByRole('group', { name: /左右方向键横向滚动表格/ });
  await expect(scroller).toHaveAttribute('tabindex', '0');
  await scroller.press('ArrowRight');
  await expect.poll(() => scroller.evaluate(node => node.scrollLeft)).toBeGreaterThan(0);
  await page.setViewportSize({ width: 375, height: 812 });
  const record = page.getByRole('article', { name: '导入任务101' });
  await record.getByRole('button', { name: '更多字段' }).press('Enter');
  await expect(record.getByText(/sample-0/)).toBeVisible();
  await expect(record.getByRole('button', { name: '收起字段' })).toBeFocused();
  await page.getByRole('button', { name: '切换为表格视图' }).press('Enter');
  await expect(scroller).toHaveAttribute('tabindex', '0');
  await page.getByRole('button', { name: '切换为卡片视图' }).press('Enter');
  await expect(scroller).toHaveCount(0);
  await page.setViewportSize({ width: 1280, height: 800 });
  await expect(page.getByRole('button', { name: '合并关联列' })).toBeVisible();
  expect(requests).toEqual([1]);
});

test('a pointer opens the new page at the first record while keyboard paging retains focus', async ({ page }) => {
  const requests = await prepareList(page);
  await page.setViewportSize({ width: 320, height: 730 });
  await page.goto('/platform/async-jobs');
  const pager = page.locator('.ant-table-pagination');
  await pager.getByTitle('下一页').click();
  await expect(page.getByRole('article', { name: '导入任务121' })).toBeInViewport();
  await expect(page.getByRole('status').filter({ hasText: '21–40 条，共 47 条' })).toBeVisible();
  const last = pager.getByTitle('3', { exact: true });
  await last.press('Enter');
  await expect(page.getByRole('article', { name: '导入任务141' })).toBeVisible();
  await expect(last).toBeFocused();
  expect(requests).toEqual([1, 2, 3]);
});

test('a long mobile list supports keyboard shortcuts, direct jumps and pointer page-size changes', async ({ page }) => {
  const requests = await prepareList(page, 2147);
  await page.setViewportSize({ width: 320, height: 730 });
  await page.goto('/platform/async-jobs');
  const pager = page.locator('.ant-table-pagination');
  const skip = page.getByRole('button', { name: '跳到分页' });
  await skip.press('Enter');
  await expect(pager.getByTitle('1', { exact: true })).toBeFocused();
  const jump = pager.getByRole('textbox', { name: '页' });
  await jump.fill('87');
  await jump.press('Enter');
  await expect(page.getByRole('article', { name: '导入任务1821' })).toBeVisible();
  await expect(jump).toBeFocused();
  await tabThroughControls(page);
  const back = page.getByRole('button', { name: '返回本页开头' });
  await expect(back).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(skip).toBeFocused();
  await expect(skip).toBeInViewport();
  await pager.locator('.ant-select-selector').click();
  await page.locator('.ant-select-item-option').filter({ hasText: /^50/ }).click();
  await expect(page.getByRole('article', { name: '导入任务101' })).toBeInViewport();
  await expect(page.getByRole('article')).toHaveCount(50);
  expect(requests).toEqual([1, 87, 1]);
});

const longName = '跨区域同步作业 / ' + 'LONG_RECORD_IDENTIFIER_'.repeat(4);

test('a long permission name wraps without moving the edit action past the mobile tree', async ({ page }) => {
  await prepareList(page, 0, longName);
  await page.setViewportSize({ width: 320, height: 730 });
  await page.goto('/platform/permissions');
  await expect(page.getByText(longName, { exact: true })).toBeVisible();
  const tree = page.locator('.permission-directory .ant-table-content');
  await expect.poll(() => tree.evaluate(node => node.scrollWidth - node.clientWidth)).toBeLessThanOrEqual(1);
  await page.getByRole('button', { name: '编辑 sample:directory:read' }).press('Enter');
  await expect(page.getByLabel('权限名称', { exact: true })).toHaveValue(longName);
});

test('a long credential name fits both proportional and full-size columns', async ({ page }) => {
  await prepareList(page);
  await page.route('**/api/v1/credentials?**', route => route.fulfill({ json: { success: true, data: {
    items: [{ id: '901', code: 'sync', name: longName, kind: 'API_KEY', status: 'ACTIVE',
      currentVersion: '1', policyGeneration: '1', versionNo: '1', createdAt: timestamp, updatedAt: timestamp }],
    pageNo: 1, pageSize: 20, total: '1', totalPages: '1', hasNext: false
  } } }));
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto('/platform/credentials');
  const list = page.getByRole('region', { name: '凭据列表' });
  const link = list.getByRole('button', { name: longName, exact: true });
  await expect(link).toBeVisible();
  for (const width of [1280, 1440, 320]) {
    await page.setViewportSize({ width, height: 800 });
    const table = list.locator('.ant-table-content');
    await expect.poll(() => table.evaluate(node => node.scrollWidth - node.clientWidth)).toBeLessThanOrEqual(1);
    await expect.poll(() => link.evaluate(node => node.scrollWidth - node.clientWidth)).toBeLessThanOrEqual(1);
    await expect.poll(() => link.evaluate(node => node.scrollHeight - node.clientHeight)).toBeLessThanOrEqual(1);
  }
});

test('a discarded permission edit restores the same filtered action, even after a second modal', async ({ page }) => {
  await prepareList(page);
  await page.setViewportSize({ width: 375, height: 812 });
  await page.goto('/platform/permissions');
  const search = page.getByLabel('搜索权限点');
  await search.fill('目录 read');
  const opener = page.getByRole('button', { name: '编辑 sample:directory:read' });
  await opener.press('Enter');
  const field = page.getByRole('dialog', { name: '编辑权限点' }).getByLabel('权限名称');
  await field.fill('不会提交的修改');
  await field.press('Escape');
  const resume = page.getByRole('button', { name: '继续编辑' });
  await resume.click();
  await expect(resume).toHaveCount(0);
  await expect(field).toBeFocused();
  await expect(field).toHaveValue('不会提交的修改');
  await field.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(opener).toBeFocused();
  await expect(search).toHaveValue('目录 read');
});

test('keyboard retry resumes in the recovered list without a false empty state', async ({ page }) => {
  const requests = await prepareList(page);
  await page.setViewportSize({ width: 375, height: 812 });
  await page.route('**/api/v1/async-jobs**', route => route.fulfill({
    status: 503,
    json: { success: false, code: 'UNAVAILABLE', message: '任务列表暂不可用' }
  }), { times: 1 });
  await page.goto('/platform/async-jobs');

  const region = page.getByRole('region', { name: '异步任务' });
  const retry = region.getByRole('button', { name: '重试' });
  await expect(retry).toBeVisible();
  await expect(region.getByText('暂无数据')).toHaveCount(0);
  await retry.press('Enter');
  await expect(region.getByRole('article', { name: '导入任务101' })).toBeVisible();
  await expect(region.getByRole('alert')).toHaveCount(0);
  await expect(region).toBeFocused();
  expect(requests).toEqual([1]);
});

test('template replacement has one hidden file input and a named keyboard trigger on each record', async ({ page }) => {
  await prepareList(page);
  await page.setViewportSize({ width: 320, height: 730 });
  const data = ['验收单', '发货单'].map((templateName, index) => ({
    id: String(103 + index), appId: me.app.appId, templateName, templateCode: `form-${index}`,
    templateVersion: 'v1', templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', versionNo: '1',
    contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    checksumSha256: 'checksum', status: 'ACTIVE', configPayload: {}, currentFile: null,
    mappings: [], draftRevisionId: null, publishedRevisionId: null
  }));
  await page.route('**/api/v1/document/templates', route => route.fulfill({ json: { success: true, data } }));
  await page.goto('/platform/document-templates');
  const replacement = page.getByRole('article', { name: '发货单' }).getByRole('button', { name: '替换文件' });
  await expect(replacement).toBeVisible();
  const picker = page.locator('input[type="file"][aria-label="选择替换的模板文件"]');
  await expect(picker).toHaveCount(1);
  await expect(picker).toBeHidden();
  await expect(page.locator('input[type="file"]:visible')).toHaveCount(0);
  const [chooser] = await Promise.all([page.waitForEvent('filechooser'), replacement.press('Enter')]);
  expect(chooser.isMultiple()).toBe(false);
  expect(await chooser.element().getAttribute('aria-label')).toBe('选择替换的模板文件');
  await chooser.setFiles([]);
  await expect(replacement).toBeFocused();
});

test('a credential link opens only the referenced account and restores a usable tab on Back', async ({ page }) => {
  await prepareList(page);
  await page.setViewportSize({ width: 375, height: 812 });
  const credential = {
    id: '901', code: 'sync', name: '同步凭据', kind: 'API_KEY', status: 'ACTIVE', currentVersion: '7',
    policyGeneration: '2', versionNo: '4', expiresAt: null, createdAt: timestamp, updatedAt: timestamp
  };
  const accountId = '9007199254740993';
  const identity = { credentialId: credential.id, materialVersion: '7', accountBindingGeneration: '1' };
  const account = {
    accountId, ownerType: 'SYS_USER', ownerId: me.principal.principalId, siteCode: 'stage', accountAlias: '验收站点',
    accountDisplayMask: 'de***', authMode: 'PASSWORD', status: 'ACTIVE', siteProfile: {},
    credentialId: credential.id, credentialBindingId: '101', accountBindingGeneration: '1',
    currentCredentialIdentity: identity, verifiedCredentialIdentity: identity, currentIdentityVerified: true,
    versionNo: '1', createdAt: timestamp, updatedAt: timestamp
  };
  const responses: Record<string, unknown> = {
    '/credentials': { items: [credential], pageNo: 1, pageSize: 20, total: '1', totalPages: '1', hasNext: false },
    '/credentials/901': credential,
    '/credentials/901/versions': [],
    '/credentials/901/actions': [],
    '/credentials/901/bindings': [{
      id: '101', consumer: { type: 'EXTERNAL_SITE_ACCOUNT', id: accountId },
      purpose: 'TEST', status: 'ACTIVE', versionNo: '1'
    }],
    [`/external-site-accounts/${accountId}`]: account
  };
  const accountReads: string[] = [];
  await page.route('**/api/v1/**', route => {
    const request = route.request();
    const path = new URL(request.url()).pathname.slice('/api/v1'.length);
    if (request.method() !== 'GET' || !(path in responses)) return route.fallback();
    if (path.startsWith('/external-site-accounts/')) accountReads.push(path);
    return route.fulfill({ json: { success: true, data: responses[path] } });
  });

  await page.goto('/platform/credentials');
  const opener = page.getByRole('button', { name: '同步凭据', exact: true });
  await opener.press('Enter');
  const drawer = page.getByRole('dialog');
  await drawer.getByRole('tab', { name: '资源绑定' }).click();
  await drawer.getByRole('link', { name: /外部站点账号/ }).press('Enter');
  await expect(drawer).toHaveCount(0);
  await expect(page.getByText('验收站点').first()).toBeVisible();
  await expect(page.getByRole('tabpanel')).toBeFocused();
  expect(accountReads).toEqual([`/external-site-accounts/${accountId}`]);
  await page.goBack();
  await expect(opener).toBeVisible();
  await expect(page.getByRole('tabpanel')).toBeFocused();
});

async function prepareMembers(page: Page) {
  await prepareList(page);
  const users = ['甲', '乙', '丙'].map((displayName, i) => ({
    displayName, userId: String(3001 + i), username: `member-${i}`, userType: 'INTERNAL', bound: i === 0
  }));
  await page.route(url => url.pathname === '/api/v1/iam/tenants'
    || url.pathname === '/api/v1/iam/tenants/101/user-candidates', route => {
    const url = new URL(route.request().url());
    if (route.request().method() !== 'GET') return route.abort();
    const data = url.pathname.endsWith('/user-candidates')
      ? { items: users, total: '3', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false }
      : [{ ...tenant, apps: [], status: 'ACTIVE', isolationMode: 'SHARED_SCHEMA', builtin: true,
        createdAt: timestamp, updatedAt: timestamp }];
    return route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/tenants');
  return users;
}

test('keeps focus inside a failed grant and returns to the refreshed member without repeating the write', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  const users = await prepareMembers(page);
  const writes: string[] = [];
  await page.route('**/api/v1/iam/tenants/101/users', async route => {
    writes.push(route.request().method());
    users[1].bound = true;
    await route.fulfill({ status: 503, json: { success: false, code: 'UNAVAILABLE', message: 'private' } });
  });
  await page.getByRole('button', { name: '成员', exact: true }).press('Enter');
  const panel = page.getByRole('dialog', { name: '管理租户 · 成员' });
  const member = panel.getByRole('checkbox', { name: /选择 乙/ });
  const row = member.locator('xpath=ancestor::tr');
  await row.getByRole('button', { name: '绑定', exact: true }).press('Enter');
  const modal = page.getByRole('dialog', { name: /绑定 乙/ });
  await modal.getByRole('checkbox', { name: '同时授予超级管理员' }).press('Space');
  await modal.getByRole('button', { name: '绑定并授权' }).press('Enter');
  await expect(modal.getByRole('alert')).toContainText('未能确认绑定结果');
  await expect(modal.getByRole('button', { name: '绑定并授权' })).toBeDisabled();
  await expect(modal.getByRole('alert')).toBeFocused();
  await tabThroughControls(page);
  await expect(modal.getByRole('button', { name: '返回成员列表' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(member).toBeFocused();
  await expect(row.getByRole('button', { name: '解绑', exact: true })).toBeVisible();
  expect(writes).toEqual(['POST']);
  await page.keyboard.press('Escape');
  await expect(panel).not.toBeVisible();
});

test('after a partial batch the keyboard returns to the first unconfirmed member', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  const users = await prepareMembers(page);
  users.forEach(user => { user.bound = true; });
  const writes: string[] = [];
  await page.route('**/api/v1/iam/tenants/101/users/*', async route => {
    writes.push(new URL(route.request().url()).pathname.split('/').at(-1)!);
    if (writes.length === 1) {
      users[0].bound = false;
      return route.fulfill({ json: { success: true, data: null } });
    }
    return route.fulfill({ status: 503, json: { success: false, code: 'UNAVAILABLE', message: 'private' } });
  });
  await page.getByRole('button', { name: '成员', exact: true }).press('Enter');
  const panel = page.getByRole('dialog', { name: '管理租户 · 成员' });
  const selectPage = panel.getByRole('checkbox', { name: '全选本页记录' });
  await expect(selectPage).toBeEnabled();
  await selectPage.press('Space');
  await expect(selectPage).toBeChecked();
  await panel.getByRole('button', { name: /批量解绑（3）/ }).press('Enter');
  const modal = page.getByRole('dialog', { name: /确认解绑这 3 名用户/ });
  await modal.getByRole('button', { name: '确认解绑', exact: true }).press('Enter');
  await expect(modal.getByRole('alert')).toBeFocused();
  await expect(modal.getByRole('alert')).toHaveText(/已确认解绑 1 人.*乙.*另有 1 人尚未执行/);
  await page.keyboard.press('Escape');
  await expect(panel.getByRole('checkbox', { name: /选择 乙/ })).toBeFocused();
  await expect(panel.getByText('本页已选 0 人')).toBeVisible();
  expect(writes).toEqual(['3001', '3002']);
});

test.describe('touch navigation', () => {
  // Firefox supports touch events and a narrow viewport but has no mobile emulation mode.
  test.use({ viewport: { width: 320, height: 730 }, hasTouch: true,
    isMobile: async ({ browserName }, use) => use(browserName !== 'firefox'),
    userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148' });

  test('keeps the select-all touch target in place as both batch counts appear', async ({ page }) => {
    await page.setViewportSize({ width: 375, height: 812 });
    await prepareMembers(page);
    const members = page.getByRole('button', { name: '成员', exact: true });
    await expect(members).toBeVisible();
    await members.tap();
    const panel = page.getByRole('dialog', { name: '管理租户 · 成员' });
    const all = panel.getByRole('checkbox', { name: '全选本页记录' });
    await expect(all).toBeVisible();
    const target = panel.locator('label').filter({ has: page.getByRole('checkbox', { name: '全选本页记录' }) });
    await expect(target).toBeVisible();
    await target.scrollIntoViewIfNeeded();
    const rect = (await target.boundingBox())!;
    const tap = () => page.touchscreen.tap(rect.x + 4, rect.y + 10);
    await tap();
    await expect(panel.getByText('本页已选 3 人')).toBeVisible();
    expect((await target.boundingBox())!.y).toBeCloseTo(rect.y);
    expect(rect.width).toBeGreaterThanOrEqual(44);
    expect(rect.height).toBeGreaterThanOrEqual(44);
    await tap();
    await expect(panel.getByText('本页已选 0 人')).toBeVisible();
    await panel.getByRole('checkbox', { name: /选择 乙/ }).tap();
    await panel.getByRole('button', { name: '清空选择' }).tap();
    await expect(panel.getByRole('checkbox', { name: /选择 乙/ })).not.toBeChecked();
  });

  test('exposes off-screen tabs on phones without requiring a horizontal gesture', async ({ page }) => {
    await prepareList(page);
    await page.goto('/platform/messages');
    const more = page.getByRole('button', { name: '更多页签（通知管理）' });
    await more.tap();
    await page.getByRole('option', { name: '通道账号' }).tap();
    await expect(page.getByRole('tab', { name: /通道账号/ })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByRole('button', { name: '新增通道账号' })).toBeInViewport();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  });
});
