import { releaseTestUser } from '../../test-support/releaseDataScopes';
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { InstallationState } from '../../shared/api/metadataReleaseApi';
import { MetadataReleaseDetailPage } from './MetadataReleaseDetailPage';

const api = vi.hoisted(() => ({
  getInstallation: vi.fn(), getActivationContext: vi.fn(),
  listEnvironmentBindings: vi.fn(), preflightInstallation: vi.fn(), saveEnvironmentBinding: vi.fn(),
  installRelease: vi.fn()
}));
const routes = vi.hoisted(() => ({ changeMetadataRoute: vi.fn() }));
const tasks = vi.hoisted(() => ({ listAsyncJobs: vi.fn(), getAsyncJob: vi.fn() }));
vi.mock('../../shared/api/metadataReleaseApi', () => api);
vi.mock('../../shared/api/metadataRoutingApi', () => routes);
vi.mock('../../shared/api/asyncJobApi', () => tasks);
vi.mock('../../shared/api/dataExchangeApi', () => ({
  listExchangeDataSources: vi.fn(), captureDataSourceConfigRevision: vi.fn()
}));

afterEach(() => { cleanup(); vi.useRealTimers(); vi.resetAllMocks(); });

describe('MetadataReleaseDetailPage installation flow', () => {
  it.each([
    ['RECEIVED', true], ['BINDING_REQUIRED', true], ['RECEIVED', false]
  ] as const)('polls a submitted installation from %s with task permission %s through READY', async (initialState, canReadTasks) => {
    vi.useFakeTimers();
    let state: InstallationState = initialState;
    let planRevision = '0';
    const installation = () => ({ installationId: '701', bundleId: '703', state, planRevision,
      planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64), versionNo: '5' });
    api.getInstallation.mockImplementation(async () => installation());
    api.getActivationContext.mockImplementation(async () => ({ installation: installation(),
      roots: [{ resourceType: 'BI_DATASET_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
      environmentRequirements: [], routes: [] }));
    api.preflightInstallation.mockImplementation(async () => {
      state = 'READY_TO_INSTALL';
      planRevision = '5';
      return { state, planRevision, planDigest: 'a'.repeat(64), validationReport: { issues: [], evidenceDigest: 'd'.repeat(64) } };
    });
    api.installRelease.mockImplementation(async () => { state = 'INSTALLING'; });
    const job = { id: '901', jobId: '901', tenantId: '7', executionScope: 'APP',
      sourceAppId: '2', jobType: 'METADATA_RELEASE_INSTALL', bizType: 'METADATA_RELEASE_INSTALLATION', bizId: '701',
      maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0, status: 'RUNNING', attempts: 1,
      progressPercent: 30, resultPayload: {}, createdAt: '2026-09-28T03:00:00Z', updatedAt: '2026-09-28T03:00:00Z',
      versionNo: '1', steps: [] };
    tasks.getAsyncJob.mockResolvedValue({ ...job, payload: { planRevision: '5' } });
    tasks.listAsyncJobs.mockResolvedValue({ items: [job], pageNo: 1, pageSize: 1, total: 1, totalPages: 1, hasNext: false });
    const auth: PlatformConsoleAuthState = {
      me: releaseTestUser(), sessionVersion: 'session', availableTenants: [],
      permissionsSet: new Set(['metadata-release:installation:read', 'metadata-release:installation:install',
        ...(canReadTasks ? ['async-task:job:read'] : [])]),
      rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false,
      isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined,
      refreshMe: async () => null
    };
    await act(async () => { render(<PlatformConsoleAuthProvider auth={auth}>
      <MemoryRouter initialEntries={['/platform/metadata-releases/installations/701']}>
        <Routes><Route path="/platform/metadata-releases/installations/:installationId" element={<MetadataReleaseDetailPage />} /></Routes>
      </MemoryRouter>
    </PlatformConsoleAuthProvider>); });
    expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '保存并检查' })); });
    expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled();
    expect(api.installRelease).not.toHaveBeenCalled();

    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '开始安装' })); });
    expect(api.installRelease).toHaveBeenCalledWith('701', '5');
    expect(screen.queryByRole('button', { name: '保存并检查' })).not.toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    if (canReadTasks) expect(screen.getByText('安装任务执行中')).toBeVisible();
    else expect(tasks.listAsyncJobs).not.toHaveBeenCalled();

    state = 'READY';
    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    expect(screen.getByText('安装成功')).toBeVisible();
    expect(screen.queryByRole('button', { name: '开始安装' })).not.toBeInTheDocument();
    const reads = api.getInstallation.mock.calls.length;
    await act(async () => { await vi.advanceTimersByTimeAsync(6000); });
    expect(api.getInstallation).toHaveBeenCalledTimes(reads);
    expect(routes.changeMetadataRoute).not.toHaveBeenCalled();
  });
});
