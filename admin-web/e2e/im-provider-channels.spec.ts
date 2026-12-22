import { expect, test, type Page } from '@playwright/test';

const timestamp = '2099-01-01T00:00:00Z';
const tenant = { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' };
const providerChannel = {
  id: '9101', publicKey: '00000000-0000-0000-0000-000000009101', provider: 'telegram', mode: 'WEBHOOK', accountId: '67211',
  status: 'ACTIVE', definitionId: '71', alias: 'main', version: '0', allowedGroups: [], settings: {},
  credentialIds: { botToken: '9007199254740993', webhookSecret: '9007199254740994' } as Record<string, string>,
  lastEventAt: null, runtime: 'WAITING_CALLBACK'
};
const credentials = [
  { id: '9007199254740993', name: 'Telegram Bot' },
  { id: '9007199254740994', name: 'Telegram Callback' },
  { id: '9007199254740995', name: 'Telegram Replacement' },
  { id: '9007199254740996', name: 'DingTalk App' }
].map(({ id, name }) => ({
  id, code: `fixture_${id}`, name, kind: 'API_KEY', status: 'ACTIVE', currentVersion: '1', policyGeneration: '0',
  versionNo: '0', createdAt: timestamp, updatedAt: timestamp
}));
const catalog = [
  { id: 'telegram', label: 'Telegram', accountLabel: 'Bot ID', enrollmentMode: null,
    modes: [{ mode: 'WEBHOOK', fields: [{ key: 'botToken', label: 'Bot Token', secret: true, required: true },
      { key: 'webhookSecret', label: 'Webhook Secret', secret: true, required: true }] }] },
  { id: 'dingtalk', label: '钉钉', accountLabel: 'App Key', enrollmentMode: 'STREAM',
    modes: [{ mode: 'STREAM', fields: [{ key: 'corp_id', label: '钉钉企业 CorpId', secret: false, required: true },
      { key: 'robot_code', label: '钉钉机器人 RobotCode', secret: false, required: true },
      { key: 'card_template_id', label: '钉钉 AI 卡片模板 ID', secret: false, required: false },
      { key: 'app_secret', label: '钉钉应用 Client Secret', secret: true, required: true }] }] },
  { id: 'wechat', label: '微信', accountLabel: 'iLink Bot ID', enrollmentMode: 'POLLING', modes: [{ mode: 'POLLING', fields: [] }] }
];
const waitForScan = { id: '901', definitionId: '71', alias: 'main', phase: 'WAIT_SCAN', qrContent: 'https://liteapp.weixin.qq.com/q/browser-fixture',
  instruction: null, expiresAt: timestamp, channel: null };

async function choose(page: Page, field: string, option: string) {
  const input = page.getByRole('combobox', { name: field, exact: true });
  await page.locator('.ant-select').filter({ has: input }).locator('.ant-select-selector').click();
  await expect(input).toHaveAttribute('aria-expanded', 'true');
  await page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option-content')
    .filter({ hasText: option }).click({ timeout: 5000 });
  // Let the select finish returning focus before typing into the next field.
  await expect(input).toHaveAttribute('aria-expanded', 'false');
  await expect(page.locator('.ant-select-dropdown:visible')).toHaveCount(0);
}

test('platform channels bind managed credentials, replace one slot and complete QR enrollment', async ({ page }) => {
  const created: unknown[] = [];
  const updates: unknown[] = [];
  const pinRequests: unknown[] = [];
  let rows: Array<typeof providerChannel> = [];
  let enrollment: typeof waitForScan | null = null;
  let releaseResume!: () => void;
  const resumeAllowed = new Promise<void>(resolve => { releaseResume = resolve; });
  let enrollmentStarts = 0;
  await page.setViewportSize({ width: 320, height: 844 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/api/v1/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    let data: unknown = [];
    switch (url.pathname) {
      case '/api/v1/auth/bootstrap':
        data = { externalLoginProviders: [] };
        break;
      case '/api/v1/auth/login':
        data = { status: 'AUTHENTICATED', tokenType: 'Bearer', sessionId: '9001',
          accessToken: 'im-browser-fixture', accessTokenExpiresAt: timestamp,
          refreshToken: 'im-browser-refresh-fixture', refreshTokenExpiresAt: timestamp };
        break;
      case '/api/v1/auth/me':
        data = { app: { appId: '1', appCode: 'platform', appName: '平台', appVersion: '0' }, tenant,
          principal: { principalType: 'SYS_USER', principalId: '5001', displayName: '测试管理员', userType: 'INTERNAL' },
          roleCodes: ['SUPER_ADMIN'], permissionCodes: ['im:channel:manage', 'im:binding:manage',
            'credential:record:read', 'credential:binding:write', 'credential:material:use'], dataScopes: [],
          primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' };
        break;
      case '/api/v1/auth/tenants':
        data = [tenant];
        break;
      case '/api/v1/im/availability':
        data = { enabled: true, canSend: true, canRead: true, canManageChannels: true, canManageMembers: true,
          canHandle: true, canManageBindings: true, canDecide: true, canReadFeedback: true, canWriteFeedback: true, canReadDiagnostics: true };
        break;
      case '/api/v1/im/providers':
        data = catalog;
        break;
      case '/api/v1/im/routes':
        data = [{ aliasId: '81', definitionId: '71', definitionName: '服务助手', alias: 'main', releaseId: '91', releaseNo: 2 }];
        break;
      case '/api/v1/credentials':
        expect(url.searchParams.get('kind')).toBe('API_KEY');
        expect(url.searchParams.get('status')).toBe('ACTIVE');
        expect(url.searchParams.has('appId')).toBe(false);
        expect(url.searchParams.has('tenantId')).toBe(false);
        data = { items: credentials, total: '4', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false };
        break;
      case '/api/v1/im/provider-channels':
        if (request.method() === 'POST') {
          const input = request.postDataJSON();
          created.push(input);
          const channel = input.provider === 'dingtalk' ? { ...providerChannel, id: '9103', provider: 'dingtalk', mode: 'STREAM',
            accountId: input.accountId, settings: input.settings, credentialIds: input.credentialIds, runtime: 'WAITING_CONNECTION' }
            : { ...providerChannel, credentialIds: input.credentialIds };
          rows = [...rows, channel];
          data = channel;
        } else data = rows;
        break;
      case '/api/v1/im/provider-channels/9101/configuration': {
        const input = request.postDataJSON();
        updates.push(input);
        const current = rows.find(channel => channel.id === '9101')!;
        const updated = { ...current, version: '1', credentialIds: { ...current.credentialIds, ...input.credentialIds } };
        rows = rows.map(channel => channel.id === updated.id ? updated : channel);
        data = updated;
        break;
      }
      case '/api/v1/im/channels/9101/status': {
        const current = { ...rows.find(channel => channel.id === '9101')!, status: 'DISABLED', version: '2', runtime: 'DISABLED' };
        rows = [current];
        data = { ...current, tenantId: '1', sourceAppId: '1', type: 'PROVIDER', destination: null, receiverDedupe: false,
          createdBy: '5001', updatedBy: '5001', createdAt: timestamp, updatedAt: timestamp,
          ingressConfigured: false, outboundConfigured: false, ingressCredentialId: null, outboundCredentialId: null };
        break;
      }
      case '/api/v1/im/provider-enrollments':
        if (request.method() === 'POST') {
          enrollmentStarts += 1;
          enrollment = waitForScan;
        } else if (enrollment) {
          // Restoring WAIT_SCAN unmounts the select. Observe it closing before returning the saved enrollment.
          await resumeAllowed;
        }
        data = enrollment;
        break;
      case '/api/v1/im/provider-enrollments/901/poll': {
        const poll = request.postDataJSON();
        pinRequests.push(poll);
        if (poll.pin) {
          const channel = { ...providerChannel, id: '9102', provider: 'wechat', mode: 'POLLING',
            accountId: 'wechat-fixture', credentialIds: { botToken: '9007199254740997' }, runtime: 'WAITING_CONNECTION' };
          rows.push(channel);
          data = { ...waitForScan, qrContent: null, phase: 'COMPLETE', channel };
        } else {
          data = { ...waitForScan, qrContent: null, phase: 'WAIT_PIN' };
        }
        break;
      }
      default:
        if (url.pathname.startsWith('/api/v1/credentials/')) {
          data = credentials.find(credential => url.pathname.endsWith(`/${credential.id}`));
        }
    }
    return route.fulfill({ json: { success: true, data } });
  });

  await page.goto('/platform/im/channels');
  await expect(page).toHaveURL(/\/login$/);
  await page.getByLabel('账号', { exact: true }).fill('fixture-admin');
  await page.getByLabel('密码', { exact: true }).fill('fixture-password');
  await page.getByRole('button', { name: '登录', exact: true }).press('Enter');
  await page.getByRole('button', { name: '接入 IM 平台', exact: true }).click();
  await choose(page, 'IM 平台', 'Telegram');
  await choose(page, 'Agent 路由', '服务助手');
  await page.getByLabel('Bot ID', { exact: true }).fill('67211');
  const botCredential = page.getByRole('combobox', { name: 'Bot Token', exact: true });
  await botCredential.press('ArrowDown');
  await expect(botCredential).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByText('Telegram Bot · API_KEY', { exact: true })).toBeVisible();
  await botCredential.press('Enter');
  await expect(page.getByRole('button', { name: '接入渠道', exact: true })).toBeDisabled();
  await choose(page, 'Webhook Secret', 'Telegram Callback');
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
  await page.getByRole('button', { name: '接入渠道', exact: true }).click();
  await expect(page.getByText('Telegram · 67211')).toBeVisible();
  await expect(page.getByLabel('回调地址', { exact: true })).toHaveValue(new RegExp('/api/v1/im/provider-callbacks/' + providerChannel.publicKey));
  expect(created).toEqual([{ provider: 'telegram', mode: 'WEBHOOK', accountId: '67211', definitionId: '71', alias: 'main',
    allowedGroups: [], settings: {}, credentialIds: { botToken: '9007199254740993', webhookSecret: '9007199254740994' } }]);
  await page.getByRole('button', { name: '编辑平台配置', exact: true }).click();
  await expect(page.locator('.ant-select-selection-item').filter({ hasText: 'Telegram Bot · API_KEY' })).toBeVisible();
  await choose(page, 'Bot Token', 'Telegram Replacement');
  await page.getByRole('button', { name: '保存平台配置', exact: true }).click();
  await expect(page.getByRole('button', { name: '编辑平台配置', exact: true })).toBeVisible();
  expect(updates).toEqual([{ version: '0', allowedGroups: [], settings: {}, credentialIds: { botToken: '9007199254740995' } }]);
  await page.getByRole('button', { name: '停用渠道', exact: true }).click();
  await expect(page.getByRole('button', { name: '启用渠道', exact: true })).toBeVisible();

  await page.getByRole('button', { name: '接入 IM 平台', exact: true }).click();
  await choose(page, 'IM 平台', '微信');
  await choose(page, 'Agent 路由', '服务助手');
  await choose(page, '接入方式', '扫码登录');
  await page.getByRole('button', { name: '生成登录二维码' }).click();
  await expect(page.getByRole('img', { name: '平台登录二维码' })).toBeVisible();
  await page.getByRole('button', { name: '关闭平台接入' }).click();
  await page.getByRole('button', { name: '接入 IM 平台', exact: true }).click();
  await choose(page, 'IM 平台', '微信');
  try {
    await choose(page, '接入方式', '扫码登录');
    await expect(page.getByRole('combobox', { name: '接入方式', exact: true })).toBeDisabled();
  } finally {
    releaseResume();
  }
  await expect(page.getByRole('img', { name: '平台登录二维码' })).toBeVisible();
  await expect(page.getByRole('combobox', { name: '接入方式', exact: true })).toHaveCount(0);
  expect(enrollmentStarts).toBe(1);
  await page.getByRole('button', { name: '刷新扫码状态' }).click();
  await page.getByLabel('平台 PIN', { exact: true }).fill('629401');
  await page.getByRole('button', { name: '确认 PIN' }).click();
  await expect(page.getByText('微信 · wechat-fixture')).toBeVisible();
  expect(pinRequests).toEqual([{}, { pin: '629401' }]);

  await page.setViewportSize({ width: 1280, height: 900 });
  await page.getByRole('button', { name: '接入 IM 平台', exact: true }).click();
  await choose(page, 'IM 平台', '钉钉');
  await choose(page, 'Agent 路由', '服务助手');
  await page.getByLabel('App Key', { exact: true }).fill('dt-card-fixture');
  await expect(page.getByLabel('App Key', { exact: true })).toHaveValue('dt-card-fixture');
  await page.getByLabel('钉钉企业 CorpId', { exact: true }).fill('corp-fixture');
  await page.getByLabel('钉钉机器人 RobotCode', { exact: true }).fill('robot-fixture');
  await page.getByLabel('钉钉 AI 卡片模板 ID', { exact: true }).fill('template-fixture');
  await choose(page, '钉钉应用 Client Secret', 'DingTalk App');
  await page.getByRole('button', { name: '接入渠道', exact: true }).click();
  await expect(page.getByText('钉钉 · dt-card-fixture')).toBeVisible();
  expect(created.at(-1)).toEqual({
    provider: 'dingtalk', mode: 'STREAM', accountId: 'dt-card-fixture', definitionId: '71', alias: 'main', allowedGroups: [],
    settings: { corp_id: 'corp-fixture', robot_code: 'robot-fixture', card_template_id: 'template-fixture' },
    credentialIds: { app_secret: '9007199254740996' }
  });
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(1280);
});
