import { releaseDataScopes } from '../../test-support/releaseDataScopes';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import type { PromotionReceipt, ReleaseBundleHistoryPage, ReleaseBundleView } from '../../shared/api/metadataReleaseApi';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import type { PlatformConsoleAuthState } from '../../types';
import { MetadataReleasesPage } from './MetadataReleasesPage';

const api = vi.hoisted(() => ({
  listInstallations: vi.fn(), listReleaseBundles: vi.fn(), listReleaseTargets: vi.fn(),
  listReleaseResourceTypes: vi.fn(), listReleaseResources: vi.fn(), listReleaseSourceVersions: vi.fn(),
  createReleaseBundle: vi.fn(), pushReleaseBundle: vi.fn()
}));
vi.mock('../../shared/api/metadataReleaseApi', () => api);

afterEach(() => { cleanup(); vi.resetAllMocks(); clearAuthSession(); });
beforeEach(() => {
  setAuthSession({ accessToken: 'source-token', version: 'source-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  api.listInstallations.mockResolvedValue(page([]));
  api.listReleaseBundles.mockResolvedValue({ items: [], nextBeforeId: null });
  api.listReleaseTargets.mockResolvedValue(page([{ targetId: '12', targetCode: 'target-a',
    targetEnvironmentId: 'target-a', targetAppCode: 'source-app', serviceBaseUrl: 'https://target.example.test',
    status: 'ACTIVE', versionNo: '0' }]));
  api.listReleaseResourceTypes.mockResolvedValue([{ resourceType: 'REPORT_VERSION', localResourceType: 'REPORT',
    scopes: ['APP'], portableSchemaVersion: 1, contractVersion: '2',
    preparationMode: 'NATIVE_CANDIDATE', rollbackMode: 'NATIVE_GUARDED' }]);
  api.listReleaseResources.mockResolvedValue(page([{ id: '401', code: 'monthly-sales', label: '月度销售', metadataScope: 'APP' }]));
  api.listReleaseSourceVersions.mockResolvedValue(page([{ id: '501', label: '修订 3 · 501', lifecycle: 'PUBLISHED', exportable: true }]));
  api.createReleaseBundle.mockResolvedValue(bundle());
});

describe('source release wizard focus', () => {
  it('restores focus on cancellation without discarding the pending initial history', async () => {
    const initialHistory = deferred<ReleaseBundleHistoryPage>();
    api.listReleaseBundles.mockReturnValueOnce(initialHistory.promise);
    renderPage();
    await act(async () => undefined);
    expect(api.listReleaseBundles).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: '创建跨环境发布' })).toBeEnabled();
    const { opener, dialog } = await openWizard();

    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });

    await waitFor(() => expect(screen.queryByRole('dialog', { name: '跨环境元数据发布' })).not.toBeInTheDocument());
    await waitFor(() => expect(opener).toHaveFocus());
    expect(api.listReleaseBundles).toHaveBeenCalledTimes(1);
    const saved = bundle();
    await act(async () => {
      initialHistory.resolve({ items: [{
        bundleId: saved.bundleId, roots: saved.bundle.roots, bundleDigest: saved.bundle.bundleDigest,
        artifactCount: 1, createdAt: '2026-09-24T02:22:08Z', pushCount: '0', receivedCount: '0'
      }], nextBeforeId: null });
    });
    expect(await screen.findByRole('button', { name: '查看并推送' })).toBeVisible();
    expect(screen.getByText(/monthly-sales/)).toBeVisible();
    expect(opener).toHaveFocus();
  });

  it('keeps the wizard open during an asynchronous push and restores the create opener after its receipt closes', async () => {
    const initialHistory = deferred<{ items: never[]; nextBeforeId: null }>();
    api.listReleaseBundles.mockReturnValueOnce(initialHistory.promise);
    const push = deferred<PromotionReceipt>();
    api.pushReleaseBundle.mockReturnValue(push.promise);
    renderPage();
    const { opener, dialog } = await openWizard();
    await choose(dialog, '资源', '月度销售');
    await choose(dialog, '已发布版本', '修订 3 · 501');
    await userEvent.click(within(dialog).getByRole('button', { name: '生成发布包并检查依赖' }));
    await choose(dialog, '已登记目标', 'target-a · source-app');
    const pushButton = within(dialog).getByRole('button', { name: '推送到目标' });
    await userEvent.click(pushButton);
    await userEvent.click(pushButton);
    expect(api.pushReleaseBundle).toHaveBeenCalledTimes(1);
    expect(api.pushReleaseBundle).toHaveBeenCalledWith('601', '12', expect.any(String));
    expect(within(dialog).queryByText('目标已接收，安装 ID：701')).not.toBeInTheDocument();
    expect(within(dialog).getAllByRole('button', { name: /关\s*闭/ }).at(-1)!).toBeDisabled();
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    expect(screen.getByRole('dialog', { name: '跨环境元数据发布' })).toBeVisible();
    expect(dialog.contains(document.activeElement)).toBe(true);
    expect(api.pushReleaseBundle).toHaveBeenCalledTimes(1);

    await act(async () => push.resolve({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' }));
    await within(dialog).findByText('目标已接收，安装 ID：701');
    const history = deferred<{ items: never[]; nextBeforeId: null }>();
    api.listReleaseBundles.mockReturnValue(history.promise);
    await userEvent.click(within(dialog).getAllByRole('button', { name: /关\s*闭/ }).at(-1)!);

    await waitFor(() => expect(screen.queryByRole('dialog', { name: '跨环境元数据发布' })).not.toBeInTheDocument());
    await waitFor(() => expect(opener).toHaveFocus());
    expect(api.listReleaseBundles).toHaveBeenCalledTimes(2);
    await act(async () => {
      initialHistory.resolve({ items: [], nextBeforeId: null });
      history.resolve({ items: [], nextBeforeId: null });
    });
    expect(opener).toHaveFocus();
  });

  it('does not restore a connected source opener captured by a replaced authentication session', async () => {
    renderPage();
    const { opener, dialog } = await openWizard();
    const focus = vi.spyOn(opener, 'focus');
    setAuthSession({ accessToken: 'renewed-token', version: 'renewed-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });

    await waitFor(() => expect(screen.queryByRole('dialog', { name: '跨环境元数据发布' })).not.toBeInTheDocument());
    await act(async () => undefined);
    expect(focus).not.toHaveBeenCalled();
    expect(opener).not.toHaveFocus();
  });
});

async function openWizard() {
  const opener = screen.getByRole('button', { name: '创建跨环境发布' });
  expect(opener).toBeEnabled();
  // rc-drawer must not rely on BODY (the live browser's active element) as its saved trigger.
  opener.focus(); opener.blur(); fireEvent.click(opener);
  const dialog = await screen.findByRole('dialog', { name: '跨环境元数据发布' });
  within(dialog).getByRole('combobox', { name: '资源类型' }).focus();
  expect(document.activeElement?.closest('.ant-drawer')).not.toBeNull();
  expect(opener).not.toHaveFocus();
  return { opener, dialog };
}

async function choose(dialog: HTMLElement, label: string, choice: string) {
  await userEvent.click(await within(dialog).findByRole('combobox', { name: label }));
  await userEvent.click((await screen.findAllByText(choice, { exact: false })).at(-1)!);
}

function renderPage() {
  const permissions = ['metadata-release:bundle:read', 'metadata-release:bundle:write',
    'metadata-release:bundle:push', 'metadata-release:target:read'];
  const auth: PlatformConsoleAuthState = {
    me: { app: { appId: '1', appCode: 'source-app', appName: 'Source App', appVersion: '0' }, dataScopes: releaseDataScopes(), tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '2', displayName: '发布员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: permissions, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
    sessionVersion: 'source-session', availableTenants: [], permissionsSet: new Set(permissions), rolesSet: new Set(),
    logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
  return render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>);
}

function page<T>(items: T[]) {
  return { items, total: items.length, pageNo: 1, pageSize: 20, totalPages: items.length ? 1 : 0, hasNext: false };
}

function bundle(): ReleaseBundleView {
  const ref = { key: { resourceType: 'REPORT_VERSION', metadataScope: 'APP' as const, appCode: 'source-app', resourceCode: 'monthly-sales' },
    originDomain: 'reporting', version: '3', portableDigest: 'a'.repeat(64) };
  return { bundleId: '601', bundle: { schemaVersion: 1, originBundleKey: 'reporting:monthly-sales:3', roots: [ref],
    artifacts: [{ ref, schemaVersion: 1, payloadJson: '{}', dependencies: [], environmentRequirements: [], capabilities: [] }],
    bundleDigest: 'b'.repeat(64) } };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  return { promise: new Promise<T>((done) => { resolve = done; }), resolve: (value: T) => resolve(value) };
}
