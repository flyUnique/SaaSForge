import { expect, test } from '@playwright/test';
import { createHash } from 'node:crypto';
const session = { accessToken: 'controlled-local-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'controlled-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
const me = { app: { appId: '1', appCode: 'platform', appName: '平台', appVersion: '0' }, tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER', principalId: '5001', displayName: '受控员工', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: ['iam:identity-sync:read', 'iam:identity-sync:bind', 'iam:tenant:read'], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' };
const pageResult = (items: unknown[]) => ({ items, pageNo: 1, pageSize: 20, total: String(items.length), totalPages: items.length ? '1' : '0', hasNext: false });

for (const width of [320, 1440]) {
  test(`late scan availability keeps the password submit button under the pointer at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    let showProvider!: () => void;
    const loading = new Promise<void>(resolve => { showProvider = resolve; });
    const submissions: string[] = [];
    await page.route('**/api/v1/**', async route => {
      const request = route.request();
      const path = new URL(request.url()).pathname;
      if (path === '/api/v1/auth/bootstrap') {
        await loading;
        return route.fulfill({ json: { success: true, data: {
          externalLoginProviders: [{ code: 'dingtalk', displayName: '钉钉登录' }]
        } } });
      }
      if (request.method() === 'POST') submissions.push(path);
      await route.fulfill({ status: 401, json: { success: false } });
    });

    await page.goto('/login');
    await page.getByLabel('账号', { exact: true }).fill('demo');
    await page.getByLabel('密码', { exact: true }).fill('test-input');
    const submit = page.getByRole('button', { name: '登录', exact: true });
    await submit.hover();
    await page.mouse.down();
    try {
      showProvider();
      await expect(page.getByRole('button', { name: '钉钉登录' })).toBeVisible();
      await expect(submit).toBeVisible();
    } finally {
      await page.mouse.up();
    }
    await expect.poll(() => submissions).toEqual(['/api/v1/auth/login']);
  });

  test(`login methods recover without submitting credentials or starting duplicate scans at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 560 });
    let available = false;
    let release!: () => void;
    const waiting = new Promise<void>(resolve => { release = resolve; });
    const submissions: string[] = [];
    await page.route('**/api/v1/**', async route => {
      const request = route.request();
      const path = new URL(request.url()).pathname;
      if (path === '/api/v1/auth/bootstrap' && available) {
        return route.fulfill({ json: { success: true, data: {
          externalLoginProviders: [{ code: 'dingtalk', displayName: '钉钉登录' }]
        } } });
      }
      if (request.method() === 'POST') submissions.push(path);
      if (path === '/api/v1/auth/external/dingtalk/start') await waiting;
      return route.fulfill({ status: 503, json: { success: false } });
    });

    await page.goto('/login');
    const password = page.getByLabel('密码', { exact: true });
    await password.fill('test-input');
    const retry = page.getByRole('button', { name: '重新加载登录方式', exact: true });
    await expect(retry).toBeVisible();
    available = true;
    await retry.press('Enter');
    const scan = page.getByRole('button', { name: '钉钉登录', exact: true });
    const submit = page.getByRole('button', { name: '登录', exact: true });
    await expect(scan).toBeFocused();
    await expect(password).toHaveValue('test-input');
    expect(submissions).toEqual([]);
    try {
      await page.keyboard.press('Enter');
      await expect(scan).toHaveAttribute('aria-busy', 'true');
      await expect(submit).toBeDisabled();
      await expect(submit).not.toHaveAttribute('aria-busy', 'true');
      await page.keyboard.press('Enter');
      await expect.poll(() => submissions).toEqual(['/api/v1/auth/external/dingtalk/start']);
    } finally {
      release();
    }
    await expect(page.getByText('外部登录入口暂不可用，请重新发起登录')).toBeVisible();
    await expect(scan).toHaveAccessibleDescription('外部登录入口暂不可用，请重新发起登录');
    await expect(scan).toBeFocused();
    await expect(submit).toBeEnabled();
    expect(submissions).toEqual(['/api/v1/auth/external/dingtalk/start']);
  });
}

test('controlled scan completes once, clears the code and preserves the existing auth runtime', async ({ page, baseURL }) => {
  let challenge = '', exchanges = 0;
  const code = 'C'.repeat(43);
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname;
    let data: unknown;
    if (path === '/api/v1/auth/bootstrap') data = { externalLoginProviders: [{ code: 'dingtalk', displayName: '钉钉登录' }] };
    else if (path === '/api/v1/auth/external/dingtalk/start') { challenge = route.request().postDataJSON().challengeDigest; data = { authorizationUri: 'https://sso.example.test/scan', expiresAt: '2099-01-01' }; }
    else if (path === '/api/v1/auth/external/dingtalk/exchange') {
      exchanges++; const body = route.request().postDataJSON();
      expect(body.code).toBe(code); expect(createHash('sha256').update(body.verifier).digest('hex')).toBe(challenge);
      expect(route.request().headers().authorization).toBeUndefined();
      data = { status: 'AUTHENTICATED', tokenType: 'Bearer', ...session };
    } else if (path === '/api/v1/auth/me') data = me;
    else if (path === '/api/v1/iam/identity-sync/sources') data = [];
    else if (path === '/api/v1/iam/identity-sync/runs') data = pageResult([]);
    else data = [];
    await route.fulfill({ json: { success: true, data } });
  });
  const callback = new URL('/login/external/dingtalk/callback', baseURL);
  callback.searchParams.set('code', code);
  await page.route('https://sso.example.test/scan', route => route.fulfill({
    contentType: 'text/html', body: `<script>location.replace(${JSON.stringify(callback.href)})</script>`
  }));
  await page.goto('/login'); await page.getByRole('button', { name: '钉钉登录' }).click();
  await expect(page).toHaveURL(/\/platform\/user-sync$/);
  await expect(page.getByText('尚未配置可用的内部员工来源')).toBeVisible();
  expect(exchanges).toBe(1);
  const storage = await page.evaluate(() => ({ attempt: sessionStorage.getItem('saasforge.external.login-attempt'), session: localStorage.getItem('saasforge.admin.authSession') }));
  expect(storage.attempt).toBeNull(); expect(storage.session).toContain('controlled-local-token'); expect(JSON.stringify(storage)).not.toContain('access_token');
  await page.goto(`/login/external/dingtalk/callback?code=${code}`);
  await expect(page.getByRole('alert')).toContainText('缺少当前标签页');
  expect(exchanges).toBe(1); expect(new URL(page.url()).search).toBe('');
});

test('explicit identity binding uses a searched user and never creates a tenant grant', async ({ page }) => {
  let binds = 0, grants = 0;
  await page.addInitScript(({ session, me }) => {
    localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ ...session, version: 'controlled-browser' }));
    sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({ sessionVersion: 'controlled-browser', me }));
  }, { session, me });
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname;
    let data: unknown;
    if (path === '/api/v1/auth/me') data = me;
    else if (path.endsWith('/sources')) data = [{ sourceCode: 'employees', displayName: '公司员工' }];
    else if (path.endsWith('/runs')) data = pageResult([]);
    else if (path.endsWith('/identities')) data = pageResult([{ identityId: '6001', sourceCode: 'employees', externalUuid: '-101', dingUserId: null, status: 'ACTIVE', bindingStatus: 'UNBOUND', maintenanceMode: 'AUTHENTICATION_ONLY', userId: null, username: null, displayName: null }]);
    else if (path.endsWith('/user-candidates')) data = pageResult([{ userId: '5001', username: 'internal-user', displayName: '受控员工' }]);
    else if (path.endsWith('/bindings')) { binds++; expect(route.request().postDataJSON()).toEqual({ sourceCode: 'employees', externalUuid: '-101', localUserId: '5001' }); data = '6001'; }
    else { if (path.includes('/tenants/') && route.request().method() !== 'GET') grants++; data = []; }
    await route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/user-sync');
  await page.getByRole('button', { name: '绑定用户' }).click();
  await page.getByPlaceholder('搜索本地用户名或姓名').fill('受控');
  await page.getByRole('button', { name: '搜索用户' }).click();
  await page.getByRole('radio', { name: '受控员工（internal-user）' }).check();
  await page.getByRole('button', { name: '确认绑定' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  expect(binds).toBe(1); expect(grants).toBe(0);
  await expect(page.getByRole('button', { name: '开始同步' })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 });
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.screenshot({ path: '/tmp/internal-dingtalk-console-review.png', fullPage: true });
});
