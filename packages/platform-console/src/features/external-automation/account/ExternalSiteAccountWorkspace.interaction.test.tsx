import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../../features/auth/AuthProvider';
import { listExternalSiteAccounts, verifyExternalSiteAccount } from '../../../shared/api/externalAutomationApi';
import { ExternalSiteAccountWorkspace } from './ExternalSiteAccountWorkspace';
import { listAsyncJobs } from '../../../shared/api/asyncJobApi';
import type { AsyncJobSummary } from '../../../entities/async-job/types';

vi.mock('../../../shared/api/asyncJobApi', async () => ({ ...await vi.importActual<typeof import('../../../shared/api/asyncJobApi')>('../../../shared/api/asyncJobApi'), listAsyncJobs: vi.fn() }));

vi.mock('../../../shared/api/externalAutomationApi', async () => ({
  ...await vi.importActual<typeof import('../../../shared/api/externalAutomationApi')>('../../../shared/api/externalAutomationApi'), listExternalSiteAccounts: vi.fn(), verifyExternalSiteAccount: vi.fn()
}));
const page = (name: string) => ({ items: [{ accountId: name, accountAlias: name, accountDisplayMask: '***', ownerType: 'SYSTEM', ownerId: '1', siteCode: 'sample', authMode: 'PASSWORD' as const, status: 'ACTIVE' as const, credentialId:'41',credentialBindingId:'51',accountBindingGeneration:'1',currentCredentialIdentity:{credentialId:'41',materialVersion:'1',accountBindingGeneration:'1'},currentIdentityVerified:false,versionNo:'2', siteProfile: {}, createdAt: '2026-10-01T00:00:00Z', updatedAt: '2026-10-01T00:00:00Z' }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });

describe('external account query lifecycle', () => {
  beforeEach(() => { vi.resetAllMocks(); });
  it('finds existing verification tasks after reload using a scoped paginated account query', async () => {
    vi.mocked(listExternalSiteAccounts).mockResolvedValue(page('201'));
    vi.mocked(listAsyncJobs).mockResolvedValue({ items: [{ jobId: '501', jobType: 'external-account-verify', status: 'WAITING_INPUT', createdAt: '2026-10-02T00:00:00Z' } as AsyncJobSummary], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    renderWithDesign(<PlatformConsoleAuthProvider auth={{ me: null, sessionVersion: 'history-test', availableTenants: [], permissionsSet: new Set(['external-automation:account:read', 'async-task:job:read']), rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null }}><ExternalSiteAccountWorkspace /></PlatformConsoleAuthProvider>);
    fireEvent.click(await screen.findByRole('button', { name: '验证记录' }));
    expect(await screen.findByRole('button', { name: '查看任务 501' })).toBeEnabled();
    expect(listAsyncJobs).toHaveBeenCalledWith({ jobType: 'external-account-verify', bizType: 'external-site-account', bizId: '201', pageNo: 1, pageSize: 20 });
    expect(verifyExternalSiteAccount).not.toHaveBeenCalled();
  });
  it('offers a verification task monitor after asynchronous acceptance', async () => {
    vi.mocked(listExternalSiteAccounts).mockResolvedValue(page('201'));
    const jobId = '9007199254740993';
    vi.mocked(verifyExternalSiteAccount).mockResolvedValue({ jobId, status: 'PENDING' });
    vi.mocked(listAsyncJobs).mockResolvedValue({ items: [{ jobId, jobType: 'external-account-verify', status: 'PENDING' } as AsyncJobSummary], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    renderWithDesign(<PlatformConsoleAuthProvider auth={{ me: null, sessionVersion: 'verify-test', availableTenants: [], permissionsSet: new Set(['external-automation:account:read', 'external-automation:account:verify', 'async-task:job:read']), rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null }}><ExternalSiteAccountWorkspace /></PlatformConsoleAuthProvider>);
    fireEvent.click(await screen.findByRole('button', { name: /验\s*证$/ }));
    fireEvent.click(await screen.findByRole('button', { name: '确认验证' }));
    const notice = await screen.findByText('验证任务已提交：9007199254740993');
    expect(notice.closest('.ant-message')).not.toBeNull();
    expect(screen.queryByRole('button', { name: '查看验证任务' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '验证记录' }));
    expect(await screen.findByRole('button', { name: `查看任务 ${jobId}` })).toBeEnabled();
    expect(verifyExternalSiteAccount).toHaveBeenCalledTimes(1);
  });
  it('keeps the latest search after an old request finishes late and exposes named filters', async () => {
    let oldResolve!: (value: ReturnType<typeof page>) => void;
    vi.mocked(listExternalSiteAccounts).mockImplementationOnce(() => new Promise<ReturnType<typeof page>>(resolve => { oldResolve = resolve; })).mockResolvedValueOnce(page('new-result'));
    renderWithDesign(<PlatformConsoleAuthProvider auth={{ me: null, sessionVersion: 'query-test', availableTenants: [], permissionsSet: new Set(['external-automation:account:read']), rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null }}><ExternalSiteAccountWorkspace /></PlatformConsoleAuthProvider>);
    fireEvent.change(screen.getByLabelText('站点'), { target: { value: 'new' } });
    fireEvent.submit(screen.getByLabelText('站点').closest('form')!);
    await waitFor(() => expect(listExternalSiteAccounts).toHaveBeenCalledTimes(2));
    expect(await screen.findAllByText('new-result')).not.toHaveLength(0);
    await act(async () => oldResolve(page('old-result')));
    expect(screen.queryAllByText('old-result')).toHaveLength(0);
    expect(screen.getAllByText('new-result')).not.toHaveLength(0);
  });
});
