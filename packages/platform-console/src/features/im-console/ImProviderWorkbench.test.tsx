import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { ImChannelWorkbench } from './ImChannelWorkbench';
import { selectOption } from './testSelect';

const manual = { id: 'slack', label: 'Slack', accountLabel: '工作区 ID', enrollmentMode: null, modes: [{
  mode: 'WEBHOOK', fields: [{ key: 'appId', label: 'Slack App ID', secret: false, required: true },
    { key: 'botToken', label: '机器人令牌', secret: true, required: true }]
}] };
const device = { id: 'wechat', label: '微信', accountLabel: '机器人 ID', enrollmentMode: 'POLLING', modes: [{ mode: 'POLLING', fields: [] }] };
const channel = {
  id: '9007199254740993', publicKey: 'fixture-callback', provider: 'slack', mode: 'WEBHOOK', accountId: 'T123',
  status: 'ACTIVE', definitionId: fixtures.route.definitionId, alias: fixtures.route.alias, version: '11',
  allowedGroups: ['C123', 'C234'], settings: { appId: 'A123' }, credentialIds: { botToken: '9007199254740997' },
  runtime: 'WAITING_CALLBACK', lastEventAt: null
};
const credential = {
  id: '9007199254740997', code: 'slack_bot', name: 'Slack bot', kind: 'API_KEY', status: 'ACTIVE',
  currentVersion: '1', policyGeneration: '0', versionNo: '0', createdAt: '2099-01-01T00:00:00Z', updatedAt: '2099-01-01T00:00:00Z'
};
const nextCredential = { ...credential, id: '9007199254740998', code: 'new_slack_bot', name: 'New Slack bot' };
const enrollment = { id: '9007199254740995', definitionId: fixtures.route.definitionId, alias: fixtures.route.alias, phase: 'WAIT_SCAN', qrContent: 'https://vendor.example.test/scan/fixture',
  expiresAt: '2099-03-01T00:00:00Z', instruction: null, channel: null };
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });

function login(sessionId: string) {
  replaceAuthSession({ accessToken: 'providers', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh',
    refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId });
}

function workbench(withCredentials = true, restricted?: string) {
  const permissionCodes = ['im:channel:manage', ...withCredentials ? ['credential:record:read',
    'credential:record:write', 'credential:binding:write', 'credential:material:use'] : []];
  return <PlatformConsoleAuthProvider auth={{
    me: {
      app: { appId: '2', appCode: 'test', appName: 'Test', appVersion: '1' },
      tenant: { tenantId: '9', tenantCode: 'test', tenantName: 'Test', tenantVersion: '1', tenantType: 'ADMIN' },
      principal: { principalId: '31', principalType: 'SYS_USER', userType: 'INTERNAL', displayName: 'Operator' },
      roleCodes: [], permissionCodes, authMethod: 'BEARER', primaryOrgId: null, orgIds: [], positionIds: [], traceId: null,
      dataScopes: ['im:channel', 'credential:record', 'credential:binding', 'credential:material']
        .map(resourceCode => ({ resourceCode, scopeType: resourceCode === restricted ? 'SELF' : 'ALL', bindingId: null }))
    },
    sessionVersion: 'providers', availableTenants: [], rolesSet: new Set(),
    permissionsSet: new Set(permissionCodes),
    isAuthenticated: true, isInitializing: false, isSwitchingTenant: false, logout: vi.fn(),
    loadAvailableTenants: vi.fn(), switchTenant: vi.fn(), refreshMe: vi.fn()
  }}><ImChannelWorkbench userId="31" /></PlatformConsoleAuthProvider>;
}

const renderWorkbench = (withCredentials = true) => render(workbench(withCredentials));

function credentialPage(items: (typeof credential)[]) {
  return { items, pageNo: 1, pageSize: 20, total: String(items.length), totalPages: '1', hasNext: false };
}

afterEach(() => { vi.unstubAllGlobals(); });

it('creates a manual provider from catalog fields and operates the single provider card', async () => {
  login('9101');
  let created = false;
  let disabled = false;
  const writes: Array<{ path: string; body: unknown }> = [];
  const credentialQueries: URLSearchParams[] = [];
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (request?.method === 'POST') {
      writes.push({ path, body: JSON.parse(String(request.body)) });
      if (path.endsWith('/status')) {
        disabled = true;
        return json({ ...fixtures.channel, id: channel.id, type: 'PROVIDER', status: 'DISABLED' });
      }
      created = true;
      return json(channel);
    }
    if (path.includes('/credentials?')) {
      credentialQueries.push(new URL(path, window.location.origin).searchParams);
      return json(credentialPage([credential]));
    }
    if (path.endsWith(`/credentials/${credential.id}`)) return json(credential);
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.includes('/routes?')) return json([fixtures.route]);
    if (path.endsWith('/providers')) return json([manual, device]);
    if (path.includes('/provider-channels?')) {
      return json(created ? [{ ...channel, ...(disabled ? { status: 'DISABLED', runtime: 'DISABLED', version: '12' } : {}) }] : []);
    }
    if (path.includes('/channels?')) return json(created ? [{ ...fixtures.channel, id: channel.id, type: 'PROVIDER' }] : []);
    return json([]);
  }));
  renderWorkbench();
  fireEvent.click(await screen.findByRole('button', { name: '接入 IM 平台' }));
  await selectOption('IM 平台', 'Slack');
  await selectOption('Agent 路由', /发布/);
  fireEvent.change(screen.getByLabelText('工作区 ID'), { target: { value: 'T123' } });
  fireEvent.change(screen.getByLabelText('Slack App ID'), { target: { value: 'A123' } });
  expect(screen.getByRole('button', { name: '接入渠道' })).toBeDisabled();
  await selectOption('机器人令牌', 'Slack bot · API_KEY');
  expect(credentialQueries.length).toBeGreaterThan(0);
  expect(credentialQueries.every(query => query.get('kind') === 'API_KEY' && query.get('status') === 'ACTIVE'
    && !query.has('appId') && !query.has('tenantId'))).toBe(true);
  fireEvent.change(screen.getByLabelText('允许的群组 ID'), { target: { value: 'C123\nC234\nC123' } });
  fireEvent.click(screen.getByRole('button', { name: '接入渠道' }));
  expect(await screen.findByText('等待回调')).toBeVisible();
  expect(screen.getByLabelText('回调地址')).toHaveValue(`${window.location.origin}/api/v1/im/provider-callbacks/fixture-callback`);
  expect(screen.getByRole('button', { name: '管理渠道身份' })).toBeVisible();
  expect(writes[0]).toEqual({ path: '/api/v1/im/provider-channels', body: { provider: 'slack', mode: 'WEBHOOK', accountId: 'T123',
    definitionId: fixtures.route.definitionId, alias: fixtures.route.alias, allowedGroups: ['C123', 'C234'],
    settings: { appId: 'A123' }, credentialIds: { botToken: '9007199254740997' } } });
  fireEvent.click(screen.getByRole('button', { name: '刷新渠道' }));
  await waitFor(() => expect(screen.getAllByRole('button', { name: '停用渠道' })).toHaveLength(1));
  fireEvent.click(screen.getByRole('button', { name: '停用渠道' }));
  expect(await screen.findByRole('button', { name: '启用渠道' })).toBeVisible();
  expect(writes[1]).toEqual({ path: `/api/v1/im/channels/${channel.id}/status`, body: { status: 'DISABLED', version: '11' } });
});

it('starts advertised QR enrollment, polls the scan, and submits the provider-requested PIN', async () => {
  login('9102');
  const writes: Array<{ path: string; body: unknown }> = [];
  const connected = { ...channel, provider: 'wechat', mode: 'POLLING', accountId: 'wx-fixture', settings: {},
    credentialIds: { botToken: '9007199254740999' }, runtime: 'WAITING_CONNECTION' };
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (request?.method === 'POST') {
      const body: unknown = request.body === undefined ? undefined : JSON.parse(String(request.body));
      writes.push({ path, body });
      if (!path.endsWith('/poll')) return json(enrollment);
      return json(writes.length === 2 ? { ...enrollment, phase: 'WAIT_PIN', qrContent: null }
        : { ...enrollment, phase: 'COMPLETE', qrContent: null, channel: connected });
    }
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.includes('/routes?')) return json([fixtures.route]);
    if (path.endsWith('/providers')) return json([manual, device]);
    if (path.includes('/provider-enrollments?')) return json(null);
    return json([]);
  }));
  renderWorkbench();
  fireEvent.click(await screen.findByRole('button', { name: '接入 IM 平台' }));
  await selectOption('IM 平台', '微信');
  await selectOption('接入方式', '扫码登录');
  await selectOption('Agent 路由', /发布/);
  fireEvent.click(screen.getByRole('button', { name: '生成登录二维码' }));
  expect(await screen.findByRole('img', { name: '平台登录二维码' })).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '刷新扫码状态' }));
  const pin = await screen.findByLabelText('平台 PIN');
  const confirm = screen.getByRole('button', { name: '确认 PIN' });
  for (const invalid of ['123', '1234567890123', '12x4']) {
    fireEvent.change(pin, { target: { value: invalid } });
    expect(confirm).toBeDisabled();
    expect(pin).toHaveAttribute('aria-invalid', 'true');
    fireEvent.submit(pin.closest('form')!);
    expect(writes).toHaveLength(2);
  }
  for (const valid of ['0001', '123456789012', '251064']) {
    fireEvent.change(pin, { target: { value: valid } });
    expect(confirm).toBeEnabled();
    expect(pin).toHaveAttribute('aria-invalid', 'false');
  }
  fireEvent.click(screen.getByRole('button', { name: '确认 PIN' }));
  expect(await screen.findByText('等待连接')).toBeVisible();
  expect(writes).toEqual([
    { path: '/api/v1/im/provider-enrollments', body: { provider: 'wechat', definitionId: fixtures.route.definitionId, alias: fixtures.route.alias } },
    { path: `/api/v1/im/provider-enrollments/${enrollment.id}/poll`, body: {} },
    { path: `/api/v1/im/provider-enrollments/${enrollment.id}/poll`, body: { pin: '251064' } }
  ]);
});

it('edits provider settings with the current channel version when the credential reference is unreadable', async () => {
  login('9103');
  const writes: unknown[] = [];
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.endsWith('/providers')) return json([manual]);
    if (path.endsWith('/configuration')) {
      writes.push(JSON.parse(String(request?.body)));
      return json({ ...channel, version: '12', allowedGroups: ['C900'], settings: { appId: 'A900' } });
    }
    if (path.includes('/provider-channels?')) return json([{ ...channel, credentialIds: null }]);
    return json([]);
  }));
  renderWorkbench(false);
  fireEvent.click(await screen.findByRole('button', { name: '编辑平台配置' }));
  expect(screen.getByLabelText('Slack App ID')).toHaveValue('A123');
  expect(screen.getByRole('combobox', { name: '机器人令牌' })).toBeDisabled();
  fireEvent.change(screen.getByLabelText('Slack App ID'), { target: { value: 'A900' } });
  fireEvent.change(screen.getByLabelText('允许的群组 ID'), { target: { value: 'C900' } });
  fireEvent.click(screen.getByRole('button', { name: '保存平台配置' }));
  expect(await screen.findByText('C900', { selector: 'dd' })).toBeVisible();
  expect(writes).toEqual([{ version: '11', settings: { appId: 'A900' }, credentialIds: {}, allowedGroups: ['C900'] }]);
});

it.each(['full', 'credential:binding', 'credential:material', 'credential:record'])(
  'saves only visible changes to provider credentials after scope changes to %s', async restriction => {
  login('9105');
  const writes: unknown[] = [];
  const catalog = { ...manual, modes: [{ ...manual.modes[0]!, fields: [...manual.modes[0]!.fields,
    { key: 'signingSecret', label: '签名密钥', secret: true, required: true }] }] };
  const configured = { ...channel, credentialIds: { ...channel.credentialIds, signingSecret: '9007199254740999' } };
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.endsWith('/providers')) return json([catalog]);
    if (path.includes('/provider-channels?')) return json([configured]);
    if (path.includes('/credentials?')) return json(credentialPage([credential, nextCredential]));
    if (path.endsWith(`/credentials/${credential.id}`)) return json(credential);
    if (path.endsWith(`/credentials/${nextCredential.id}`)) return json(nextCredential);
    if (path.endsWith('/configuration')) {
      writes.push(JSON.parse(String(request?.body)));
      return json({ ...configured, version: '12', credentialIds: { ...configured.credentialIds, botToken: nextCredential.id } });
    }
    return json([]);
  }));
  const view = renderWorkbench();
  fireEvent.click(await screen.findByRole('button', { name: '编辑平台配置' }));
  expect(await screen.findByText('Slack bot · API_KEY', { selector: '.ant-select-selection-item' })).toBeVisible();
  await selectOption('机器人令牌', 'New Slack bot · API_KEY');
  if (restriction !== 'full') {
    fireEvent.change(screen.getByLabelText('Slack App ID'), { target: { value: 'A900' } });
    view.rerender(workbench(true, restriction));
    expect(screen.getByRole('combobox', { name: '机器人令牌' })).toBeDisabled();
    expect(screen.queryByText(/New Slack bot|9007199254740998/)).not.toBeInTheDocument();
    expect(screen.getByLabelText('Slack App ID')).toHaveValue('A900');
    expect(screen.getByText(/保留已绑定的凭据/)).toBeInTheDocument();
    view.rerender(workbench());
    expect(await screen.findByText('Slack bot · API_KEY', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
  }
  fireEvent.click(screen.getByRole('button', { name: '保存平台配置' }));
  await waitFor(() => expect(writes).toEqual([{ version: '11', settings: { appId: restriction === 'full' ? 'A123' : 'A900' },
    credentialIds: restriction === 'full' ? { botToken: '9007199254740998' } : {}, allowedGroups: ['C123', 'C234'] }]));
});

it('keeps QR cancellation available after the credential write scope is revoked and drops the PIN', async () => {
  login('9107');
  const writes: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.endsWith('/providers')) return json([device]);
    if (path.includes('/provider-enrollments?')) return json({ ...enrollment, phase: 'WAIT_PIN', qrContent: null });
    if (request?.method === 'POST') {
      writes.push(path);
      return json({ ...enrollment, phase: 'CANCELLED', qrContent: null });
    }
    return json([]);
  }));
  const view = renderWorkbench();
  fireEvent.click(await screen.findByRole('button', { name: '接入 IM 平台' }));
  await selectOption('IM 平台', '微信');
  await selectOption('接入方式', '扫码登录');
  fireEvent.change(await screen.findByLabelText('平台 PIN'), { target: { value: '319' } });
  view.rerender(workbench(true, 'credential:record'));
  expect(screen.queryByLabelText('平台 PIN')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '确认 PIN' })).toBeDisabled();
  view.rerender(workbench());
  expect(await screen.findByLabelText('平台 PIN')).toHaveValue('');
  view.rerender(workbench(false));
  fireEvent.click(screen.getByRole('button', { name: '取消扫码接入' }));
  await waitFor(() => expect(writes).toEqual([`/api/v1/im/provider-enrollments/${enrollment.id}/cancel`]));
});

it('resumes a message confirmation with its private instruction and cancels the same enrollment', async () => {
  login('9104');
  const writes: string[] = [];
  const dingtalk = { ...device, id: 'dingtalk', label: '钉钉', enrollmentMode: 'STREAM', modes: [{ mode: 'STREAM', fields: [] }] };
  const pending = { ...enrollment, phase: 'WAIT_MESSAGE', qrContent: null, instruction: '/connect fixture-instruction' };
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.endsWith('/providers')) return json([dingtalk]);
    if (path.includes('/provider-enrollments?provider=dingtalk')) return json(pending);
    if (request?.method === 'POST') {
      writes.push(path);
      return json({ ...pending, phase: 'CANCELLED', instruction: null });
    }
    return json([]);
  }));
  renderWorkbench();
  fireEvent.click(await screen.findByRole('button', { name: '接入 IM 平台' }));
  await selectOption('IM 平台', '钉钉');
  await selectOption('接入方式', '扫码登录');
  expect(await screen.findByLabelText('连接指令')).toHaveValue('/connect fixture-instruction');
  expect(screen.queryByRole('img', { name: '平台登录二维码' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '取消扫码接入' }));
  expect(await screen.findByText('扫码接入已取消。')).toBeVisible();
  expect(screen.queryByLabelText('连接指令')).not.toBeInTheDocument();
  expect(writes).toEqual([`/api/v1/im/provider-enrollments/${enrollment.id}/cancel`]);
});

it('requires both Mattermost credentials for a changed address and drops them when access changes', async () => {
  login('9124');
  const writes = vi.fn();
  const catalog = { ...manual, id: 'mattermost', label: 'Mattermost', modes: [{ mode: 'WEBHOOK', fields: [
    { key: 'serverUrl', label: 'Mattermost HTTPS 地址', secret: false, required: true },
    { key: 'botToken', label: '机器人令牌', secret: true, required: true },
    { key: 'webhookToken', label: 'Webhook 校验令牌', secret: true, required: true }
  ] }] };
  const configured = { ...channel, provider: catalog.id, settings: { serverUrl: 'https://chat.example.test' },
    credentialIds: { botToken: credential.id, webhookToken: nextCredential.id } };
  vi.stubGlobal('fetch', vi.fn(async (path: string) => {
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.endsWith('/providers')) return json([catalog]);
    if (path.includes('/provider-channels?')) return json([configured]);
    if (path.includes('/credentials?')) return json(credentialPage([credential, nextCredential]));
    if (path.endsWith(`/credentials/${credential.id}`)) return json(credential);
    if (path.endsWith(`/credentials/${nextCredential.id}`)) return json(nextCredential);
    if (path.endsWith('/configuration')) writes();
    return json([]);
  }));
  const view = renderWorkbench();
  fireEvent.click(await screen.findByRole('button', { name: '编辑平台配置' }));
  const address = screen.getByLabelText('Mattermost HTTPS 地址');
  const save = screen.getByRole('button', { name: '保存平台配置' });
  fireEvent.change(address, { target: { value: 'https://new.example.test' } });
  expect(save).toBeDisabled();
  await selectOption('机器人令牌', 'Slack bot · API_KEY');
  expect(save).toBeDisabled();
  await selectOption('Webhook 校验令牌', 'New Slack bot · API_KEY');
  expect(save).toBeEnabled();
  view.rerender(workbench(true, 'credential:binding'));
  expect(save).toBeDisabled();
  fireEvent.submit(address.closest('form')!);
  expect(writes).not.toHaveBeenCalled();
  view.rerender(workbench());
  expect(save).toBeDisabled();
  fireEvent.change(address, { target: { value: configured.settings.serverUrl } });
  expect(save).toBeEnabled();
});

it('verifies a provider toggle by exact string id, ignoring older snapshots and dropping inaccessible rows', async () => {
  login('9211');
  const checks: string[] = [];
  let disabled = false;
  vi.stubGlobal('fetch', vi.fn(async (path: string, request?: RequestInit) => {
    if (path.endsWith('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (path.endsWith('/providers')) return json([manual]);
    if (path.includes('/provider-channels?after=0&')) return json([channel]);
    if (path.includes('/provider-channels?')) {
      checks.push(path);
      return json(disabled ? [channel] : [{ ...channel, id: '9007199254740994', accountId: 'OTHER' }]);
    }
    if (request?.method === 'POST' && path.endsWith('/status')) {
      disabled = !disabled;
      return json({ ...fixtures.channel, id: channel.id, type: 'PROVIDER', version: disabled ? '12' : '13',
        status: disabled ? 'DISABLED' : 'ACTIVE' });
    }
    return json([]);
  }));
  renderWorkbench();
  const check = '/api/v1/im/provider-channels?after=9007199254740992&limit=1';
  fireEvent.click(await screen.findByRole('button', { name: '停用渠道' }));
  await waitFor(() => expect(checks).toEqual([check]));
  const enable = await screen.findByRole('button', { name: '启用渠道' });
  await waitFor(() => expect(enable).toBeEnabled());
  fireEvent.click(enable);
  await waitFor(() => expect(checks).toEqual([check, check]));
  await waitFor(() => expect(screen.queryByText(/T123/)).toBeNull());
  expect(screen.queryByText(/OTHER/)).toBeNull();
});
