import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { listHttpProviders } from '../../shared/api/httpProviderCredentialApi';
import { listPlatformStorageTargets } from '../../shared/api/platformStorageTargetApi';
import { listCredentials } from '../../shared/api/credentialApi';
import { getExternalSiteAccount, listExternalSiteAccounts, verifyExternalSiteAccount } from '../../shared/api/externalAutomationApi';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import type { PlatformConsoleAuthState, PlatformTenantType } from '../../types';
import { CredentialsPage } from './CredentialsPage';

vi.mock('../../shared/api/platformStorageTargetApi', () => ({ listPlatformStorageTargets: vi.fn() }));
vi.mock('../../shared/api/httpProviderCredentialApi', () => ({ listHttpProviders: vi.fn().mockResolvedValue([]) }));
vi.mock('../../shared/api/credentialApi', async () => ({
  ...await vi.importActual<typeof import('../../shared/api/credentialApi')>('../../shared/api/credentialApi'),
  listCredentials: vi.fn()
}));
vi.mock('../../shared/api/externalAutomationApi', async () => ({
  ...await vi.importActual<typeof import('../../shared/api/externalAutomationApi')>('../../shared/api/externalAutomationApi'),
  getExternalSiteAccount: vi.fn(), listExternalSiteAccounts: vi.fn(), verifyExternalSiteAccount: vi.fn()
}));

const emptyPage = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };
const account = {
  accountId: '9007199254740993', accountAlias: 'Fixture site', accountDisplayMask: '***', ownerType: 'SYSTEM',
  ownerId: '1', siteCode: 'sample', authMode: 'PASSWORD' as const, status: 'ACTIVE' as const, credentialId: '41',
  credentialBindingId: '51', accountBindingGeneration: '1',
  currentCredentialIdentity: { credentialId: '41', materialVersion: '1', accountBindingGeneration: '1' },
  currentIdentityVerified: false, versionNo: '2', siteProfile: {}, createdAt: '2026-11-09T00:00:00Z',
  updatedAt: '2026-11-09T00:00:00Z'
};

function Location() {
  const { search } = useLocation();
  return <output aria-label="地址参数">{search}</output>;
}

function open(path: string, tenantType: PlatformTenantType, permissions: string[], roles: string[] = []) {
  const auth: PlatformConsoleAuthState = {
    me: { tenant: { tenantId: '2', tenantCode: 'fixture', tenantName: 'Fixture', tenantType, tenantVersion: '0' } } as PlatformConsoleAuthState['me'],
    sessionVersion: 'session', permissionsSet: new Set(permissions), rolesSet: new Set(roles),
    isAuthenticated: true, isInitializing: false, isSwitchingTenant: false, availableTenants: [],
    logout: vi.fn(), loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
  return renderWithDesign(<MemoryRouter initialEntries={[path]}>
    <PlatformConsoleAuthProvider auth={auth}>
      <Location />
      <Routes>
        <Route path="/platform/credentials" element={<CredentialsPage />} />
        <Route path="/forbidden" element={<div>禁止访问</div>} />
      </Routes>
    </PlatformConsoleAuthProvider>
  </MemoryRouter>);
}

describe('credential workspace access', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    vi.mocked(listCredentials).mockResolvedValue(emptyPage);
    vi.mocked(listHttpProviders).mockResolvedValue([]);
    vi.mocked(listPlatformStorageTargets).mockResolvedValue({ selectionVersion: '0', currentRevisionId: undefined, revisions: [], canRegister: true, canBind: true });
    vi.mocked(listExternalSiteAccounts).mockResolvedValue({ ...emptyPage, items: [account], total: 1 });
    vi.mocked(verifyExternalSiteAccount).mockResolvedValue({ jobId: '501', status: 'PENDING' });
  });

  it.each(['ORGANIZATION', 'ADMIN'] as const)('lets a site-only %s operator verify without reading credentials', async tenant => {
    open('/platform/credentials', tenant, ['external-automation:account:read', 'external-automation:account:verify']);
    expect(await screen.findByRole('tab', { name: '外部站点账号', selected: true })).toBeVisible();
    expect(screen.getAllByRole('tab')).toHaveLength(1);
    expect(await screen.findByText('Fixture site')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: /验\s*证$/ }));
    fireEvent.click(await screen.findByRole('button', { name: '确认验证' }));
    expect(await screen.findByText('验证任务已提交：501')).toBeVisible();
    expect(verifyExternalSiteAccount).toHaveBeenCalledWith(account.accountId);
    expect(listCredentials).not.toHaveBeenCalled();
  });

  it('opens the tenant area without listing sites for a credential-only operator', async () => {
    open('/platform/credentials', 'ORGANIZATION', ['credential:record:read']);
    expect(await screen.findByRole('tab', { name: '租户凭据', selected: true })).toBeVisible();
    await waitFor(() => expect(listCredentials).toHaveBeenCalled());
    expect(screen.getAllByRole('tab')).toHaveLength(1);
    expect(listExternalSiteAccounts).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: 'HTTP 服务商' })).not.toBeInTheDocument();
    expect(listHttpProviders).not.toHaveBeenCalled();
  });

  it('loads HTTP providers only when the operator opens settings in the current scope', async () => {
    open('/platform/credentials?tab=app', 'ADMIN', ['credential:app-record:read', 'credential:http-provider:read']);
    await waitFor(() => expect(listCredentials).toHaveBeenCalledWith(expect.anything(), 'app'));
    expect(listHttpProviders).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'HTTP 服务商' }));
    expect(await screen.findByRole('dialog', { name: 'HTTP 服务商' })).toBeVisible();
    expect(await screen.findByText('暂无已登记服务商')).toBeVisible();
    expect(listHttpProviders).toHaveBeenCalledOnce();
    expect(listHttpProviders).toHaveBeenCalledWith('app');
  });

  it('opens a referenced site through the owning account API and gives a way back to the list', async () => {
    vi.mocked(getExternalSiteAccount).mockResolvedValue(account);
    open(`/platform/credentials?tab=site&accountId=${account.accountId}`, 'ORGANIZATION', ['external-automation:account:read']);
    expect(await screen.findByText('Fixture site')).toBeVisible();
    expect(getExternalSiteAccount).toHaveBeenCalledWith(account.accountId);
    expect(listExternalSiteAccounts).not.toHaveBeenCalled();
    expect(screen.getByRole('link', { name: '查看全部外部站点账号' })).toHaveAttribute('href', '/platform/credentials?tab=site');
  });

  it('opens an authorized App deep link and does not show platform operations to ordinary ADMIN users', async () => {
    open('/platform/credentials?tab=app', 'ADMIN', ['credential:app-record:read', 'credential:platform-record:read']);
    expect(await screen.findByRole('tab', { name: 'App 凭据', selected: true })).toBeVisible();
    expect(screen.getAllByRole('tab')).toHaveLength(1);
    await waitFor(() => expect(listCredentials).toHaveBeenCalledWith(expect.anything(), 'app'));
    expect(listExternalSiteAccounts).not.toHaveBeenCalled();
    expect(listPlatformStorageTargets).not.toHaveBeenCalled();
  });

  it('rejects an unauthorized deep link before calling either area API', async () => {
    open('/platform/credentials?tab=platform', 'ADMIN', ['credential:app-record:read', 'credential:platform-record:read']);
    expect(await screen.findByText('禁止访问')).toBeVisible();
    expect(listCredentials).not.toHaveBeenCalled();
    expect(listExternalSiteAccounts).not.toHaveBeenCalled();
  });

  it('updates the deep link and only loads the area selected by an ADMIN SUPER_ADMIN', async () => {
    open('/platform/credentials?tab=platform', 'ADMIN', [], ['SUPER_ADMIN']);
    expect(await screen.findByRole('tab', { name: '平台全局凭据', selected: true })).toBeVisible();
    expect(screen.getAllByRole('tab')).toHaveLength(4);
    await waitFor(() => expect(listCredentials).toHaveBeenCalledWith(expect.anything(), 'platform'));
    expect(listPlatformStorageTargets).not.toHaveBeenCalled();
    expect(listHttpProviders).not.toHaveBeenCalled();
    expect(listExternalSiteAccounts).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '服务配置' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '对象存储目标' }));
    const settings = await screen.findByRole('dialog', { name: '对象存储目标' });
    expect(await screen.findByText('尚未选择当前存储目标')).toBeVisible();
    expect(listPlatformStorageTargets).toHaveBeenCalledOnce();
    fireEvent.click(within(settings).getByLabelText('关闭', { selector: 'button' }));
    await waitFor(() => expect(settings).not.toBeVisible());
    fireEvent.click(screen.getByRole('tab', { name: '外部站点账号' }));
    expect(await screen.findByText('Fixture site')).toBeVisible();
    expect(screen.getByLabelText('地址参数')).toHaveTextContent('?tab=site');
    expect(listCredentials).toHaveBeenCalledTimes(1);
  });
});
