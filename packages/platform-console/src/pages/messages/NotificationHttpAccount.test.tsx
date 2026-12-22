import { App } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MessageChannelAccountModal } from './MessageChannelAccountModal';
import * as profiles from '../../shared/api/httpProfileApi';

vi.mock('../../shared/api/httpProfileApi', () => ({ listHttpEndpointProfiles: vi.fn(), getHttpEndpointProfile: vi.fn() }));
const access = vi.hoisted(() => ({ read: true, all: true, use: true, write: true }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({
  me: {
    app: { appId: '2' }, tenant: { tenantId: '9' }, principal: { principalId: '1' },
    dataScopes: [{ resourceCode: 'notification:message', scopeType: 'ALL' },
      { resourceCode: 'http-client:profile', scopeType: access.all ? 'ALL' : 'SELF' }]
  }, rolesSet: new Set(), sessionVersion: 'test', isAuthenticated: true,
  permissionsSet: new Set(['notification:message:manage', access.read && 'http-client:profile:read',
    access.use && 'credential:material:use', access.write && 'http-client:profile:write'].filter(Boolean))
}) }));
const account = {
  id: '40', channel: 'HTTP_CALLBACK', providerCode: 'http-callback', accountName: 'Receiver',
  priority: 0, status: 'ENABLED', configPayload: '{}', atAll: false, credentialConfigured: false,
  httpEndpointProfileId: '50', callbackPath: '/notify', createdAt: '', updatedAt: '', versionNo: '0'
} as const;
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  Object.assign(access, { read: true, all: true, use: true, write: true });
});

describe('HTTP notification account', () => {
  it.each(['read', 'all'] as const)('retains the saved reference without reading endpoint data when %s is lost', async reason => {
    access[reason] = false;
    vi.mocked(profiles.listHttpEndpointProfiles).mockResolvedValue({ items: [], hasNext: false } as never);
    const submit = vi.fn();
    render(<App><MessageChannelAccountModal open saving={false} account={account} onCancel={() => {}} onSubmit={submit} /></App>);
    expect(await screen.findByRole('combobox', { name: 'HTTP Profile' })).toBeDisabled();
    expect(screen.getByText(/保留已关联的端点/)).toBeInTheDocument();
    expect(profiles.listHttpEndpointProfiles).not.toHaveBeenCalled();
    expect(profiles.getHttpEndpointProfile).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    await waitFor(() => expect(submit).toHaveBeenCalledWith(expect.objectContaining({ httpEndpointProfileId: '50' })));
  });

  it.each(['use', 'write'] as const)('blocks HTTP binding and form submission when %s is absent', async reason => {
    access[reason] = false;
    vi.mocked(profiles.listHttpEndpointProfiles).mockResolvedValue({ items: [], hasNext: false } as never);
    const submit = vi.fn();
    render(<App><MessageChannelAccountModal open saving={false} account={account} onCancel={() => {}} onSubmit={submit} /></App>);
    expect(await screen.findByRole('button', { name: /^保\s*存$/ })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: 'HTTP Profile' })).toBeDisabled();
    expect(screen.getByText(/端点维护和受控凭据使用权限/)).toBeInTheDocument();
    expect(profiles.listHttpEndpointProfiles).not.toHaveBeenCalled();
    expect(submit).not.toHaveBeenCalled();
  });

  it('uses a shared Profile and path without accepting duplicated credentials', async () => {
    const profile = { id: '50', profileCode: 'alpha', profileName: 'Profile Alpha', authType: 'BASIC', enabled: true,
      baseUrl: 'https://example.com', allowedMethods: ['POST'], allowedHeaderNames: ['Content-Type','Idempotency-Key','X-Request-Id'],
      allowedPathPatterns: ['/*'], allowPrivateNetwork: false, scopes: [], authOptions: {}, timeoutSeconds: 10, versionNo: '0' } as const;
    vi.mocked(profiles.listHttpEndpointProfiles).mockResolvedValue({ items: [profile], total: 1, pageNo: 1, pageSize: 50 } as never);
    vi.mocked(profiles.getHttpEndpointProfile).mockResolvedValue(profile as never);
    const submit = vi.fn();
    render(<App><MessageChannelAccountModal open saving={false} account={{ id:'40', channel:'HTTP_CALLBACK', providerCode:'http-callback', accountName:'Receiver',
      priority:0,status:'ENABLED',configPayload:'{}',atAll:false,credentialConfigured:false,httpEndpointProfileId:'50',callbackPath:'/notify',
      createdAt:'2026-11-07T00:00:00Z',updatedAt:'2026-11-07T00:00:00Z',versionNo:'0' }} onCancel={() => {}} onSubmit={submit} /></App>);
    expect(await screen.findByLabelText('HTTP Profile')).toBeInTheDocument();
    expect(await screen.findByText(/认证：BASIC/)).toBeInTheDocument();
    expect(screen.getByLabelText('回调路径')).toHaveValue('/notify');
    expect(screen.queryByLabelText('Webhook 地址')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('签名密钥')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button',{name:/^保\s*存$/}));
    await waitFor(() => expect(submit).toHaveBeenCalledWith(expect.objectContaining({ channel:'HTTP_CALLBACK',httpEndpointProfileId:'50',callbackPath:'/notify',configPayload:'{}' })));
  });
});
