import { releaseDataScopes } from '../../test-support/releaseDataScopes';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { ReleaseBundleHistoryDrawer } from './ReleaseBundleHistoryDrawer';
import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { ReportPromotionDrawer } from './ReportPromotionDrawer';

const releaseApi = vi.hoisted(() => ({
  getReleaseBundle: vi.fn(), createReleaseBundle: vi.fn(), listReleaseTargets: vi.fn(), pushReleaseBundle: vi.fn(),
  listReleaseResourceTypes: vi.fn(), listReleaseResources: vi.fn(), listReleaseSourceVersions: vi.fn(), getReleaseSourceVersion: vi.fn()
}));
vi.mock('../../shared/api/metadataReleaseApi', () => releaseApi);

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  clearAuthSession();
  vi.resetAllMocks();
});

function login() {
  setAuthSession({ accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-01-02T00:00:00Z', sessionId: '801' });
}

describe('ReportPromotionDrawer', () => {
  it('moves keyboard focus to the receipt once the completed action becomes disabled', async () => {
    prepare();
    releaseApi.pushReleaseBundle.mockResolvedValue({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await chooseTarget('target-a');
    screen.getByRole('button', { name: '推送到目标' }).focus();
    await userEvent.keyboard('{Enter}');
    await screen.findByText(/目标已接收，安装 ID：701/);
    expect(screen.getByRole('status', { name: /目标已接收/ })).toHaveFocus();
  });

  it('leaves focus in a different field when the keyboard push finishes later', async () => {
    prepare();
    const pending = deferred<{ targetEnvironmentId: string; installationId: string; state: string }>();
    releaseApi.pushReleaseBundle.mockReturnValue(pending.promise);
    renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await chooseTarget('target-a');
    screen.getByRole('button', { name: '推送到目标' }).focus();
    await userEvent.keyboard('{Enter}');
    await waitFor(() => expect(releaseApi.pushReleaseBundle).toHaveBeenCalledOnce());
    const selector = screen.getByRole('combobox', { name: '已发布版本' });
    selector.focus();
    expect(selector).toHaveFocus();
    pending.resolve({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    await screen.findByRole('status', { name: /目标已接收/ });
    expect(selector).toHaveFocus();
  });

  it('retries an uncertain push with the same idempotency key', async () => {
    prepare();
    releaseApi.pushReleaseBundle
      .mockRejectedValueOnce(new Error('network result unknown'))
      .mockResolvedValueOnce({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    renderDrawer();

    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await waitFor(() => expect(releaseApi.createReleaseBundle).toHaveBeenCalled());
    await screen.findByText(/REPORT_VERSION/);
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
    await screen.findByText('network result unknown');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));

    expect(await screen.findByText(/目标已接收，安装 ID：701/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '推送到目标' })).toBeDisabled();
    const firstKey = releaseApi.pushReleaseBundle.mock.calls[0][2];
    expect(firstKey).toMatch(/^metadata-promotion:601:11:/);
    expect(releaseApi.pushReleaseBundle).toHaveBeenNthCalledWith(2, '601', '11', firstKey);
  });

  it('keeps a distinct retry key for each destination while the same package is open', async () => {
    prepare();
    releaseApi.pushReleaseBundle.mockRejectedValueOnce(new Error('lost A'))
      .mockRejectedValueOnce(new Error('lost B'))
      .mockResolvedValueOnce({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await screen.findByText(/REPORT_VERSION/);
    for (const [destination, outcome] of [['target-a', 'lost A'], ['target-b', 'lost B'], ['target-a', '目标已接收']]) {
      await chooseTarget(destination);
      await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
      await screen.findByText(new RegExp(outcome));
    }
    const calls = releaseApi.pushReleaseBundle.mock.calls;
    expect(calls.map(call => call[1])).toEqual(['11', '12', '11']);
    expect(calls[2][2]).toBe(calls[0][2]);
    expect(calls[1][2]).not.toBe(calls[0][2]);
  });

  it('blocks an unrecorded push and returns focus without submitting on recovery', async () => {
    login();
    prepare();
    releaseApi.pushReleaseBundle.mockResolvedValue({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await chooseTarget('target-a');
    const push = screen.getByRole('button', { name: '推送到目标' });
    vi.spyOn(sessionStorage, 'setItem').mockImplementationOnce(() => {
      throw new DOMException('Full', 'QuotaExceededError');
    });
    push.focus();
    await userEvent.keyboard('{Enter}');
    expect(await screen.findByText(/本次未发送/)).toBeVisible();
    expect(push).toBeDisabled();
    const review = screen.getByRole('button', { name: '检查核对记录' });
    expect(review).toHaveFocus();
    await userEvent.click(review);
    await userEvent.click(await screen.findByRole('button', { name: '重新读取' }));
    expect(screen.queryByText(/本次未发送/)).not.toBeInTheDocument();
    expect(push).toHaveFocus();
    expect(releaseApi.pushReleaseBundle).not.toHaveBeenCalled();
    await userEvent.keyboard('{Enter}');
    expect(await screen.findByText(/目标已接收，安装 ID：701/)).toBeVisible();
    expect(releaseApi.pushReleaseBundle).toHaveBeenCalledTimes(1);
  });

  it('recovers an unconfirmed wizard push from history without sending until explicit retry', async () => {
    login();
    prepare();
    releaseApi.pushReleaseBundle.mockRejectedValueOnce(new ApiError('network', '网络异常'))
      .mockResolvedValueOnce({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    const wizard = renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
    await screen.findByText(/网络异常/);
    wizard.unmount();
    releaseApi.getReleaseBundle.mockResolvedValue(await releaseApi.createReleaseBundle.mock.results[0].value);
    const history = () => render(<PlatformConsoleAuthProvider auth={auth()}>
      <ReleaseBundleHistoryDrawer bundleId="601" onClose={vi.fn()} onPushed={vi.fn()} />
    </PlatformConsoleAuthProvider>);
    const saved = history();
    await chooseTarget('target-b');
    expect(screen.queryByText(/上次推送/)).not.toBeInTheDocument();
    await chooseTarget('target-a');
    expect(await screen.findByText(/上次推送/)).toBeVisible();
    expect(releaseApi.pushReleaseBundle).toHaveBeenCalledTimes(1);
    await userEvent.click(screen.getByRole('button', { name: '推送已保存发布包' }));
    await screen.findByText(/目标已接收/);
    expect(releaseApi.pushReleaseBundle.mock.calls[1]).toEqual(releaseApi.pushReleaseBundle.mock.calls[0]);
    saved.unmount();
    history();
    await chooseTarget('target-a');
    expect(screen.queryByText(/上次推送/)).not.toBeInTheDocument();
  });

  it('uses a new push intent after reopening the drawer for the same bundle and target', async () => {
    prepare();
    releaseApi.pushReleaseBundle.mockResolvedValue({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
    const first = renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await screen.findByText(/REPORT_VERSION/);
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
    await screen.findByText(/目标已接收/);
    const firstKey = releaseApi.pushReleaseBundle.mock.calls[0][2];
    first.unmount();

    renderDrawer();
    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await screen.findByText(/REPORT_VERSION/);
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));

    await waitFor(() => expect(releaseApi.pushReleaseBundle).toHaveBeenCalledTimes(2));
    expect(releaseApi.pushReleaseBundle.mock.calls[1][2]).not.toBe(firstKey);
  });

  it('ignores a late push response after the operator switches targets', async () => {
    prepare();
    const pending = deferred<{ targetEnvironmentId: string; installationId: string; state: string }>();
    releaseApi.pushReleaseBundle.mockReturnValue(pending.promise);
    const onPushed = vi.fn();
    renderDrawer(onPushed);

    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await waitFor(() => expect(releaseApi.createReleaseBundle).toHaveBeenCalled());
    await screen.findByText(/REPORT_VERSION/);
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
    await chooseTarget('target-b');
    pending.resolve({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });

    await waitFor(() => expect(onPushed).not.toHaveBeenCalled());
    expect(screen.queryByText(/目标已接收/)).not.toBeInTheDocument();
  });

  it('invalidates the sealed bundle and ignores a late push after the source version changes', async () => {
    prepare();
    const pending = deferred<{ targetEnvironmentId: string; installationId: string; state: string }>();
    releaseApi.pushReleaseBundle.mockReturnValue(pending.promise);
    const onPushed = vi.fn();
    renderDrawer(onPushed);

    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await screen.findByText(/REPORT_VERSION/);
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
    await chooseOption('已发布版本', '修订 4');
    pending.resolve({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });

    await waitFor(() => expect(onPushed).not.toHaveBeenCalled());
    expect(screen.queryByText(/目标已接收/)).not.toBeInTheDocument();
    expect(screen.queryByText(/REPORT_VERSION/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '推送到目标' })).toBeDisabled();
  });

  it('ignores a late push response after the drawer unmounts', async () => {
    prepare();
    const pending = deferred<{ targetEnvironmentId: string; installationId: string; state: string }>();
    releaseApi.pushReleaseBundle.mockReturnValue(pending.promise);
    const onPushed = vi.fn();
    const view = renderDrawer(onPushed);

    await chooseOption('已发布版本', '修订 3');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await screen.findByText(/REPORT_VERSION/);
    await chooseTarget('target-a');
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));
    view.unmount();
    await act(async () => {
      pending.resolve({ targetEnvironmentId: 'target-a', installationId: '701', state: 'RECEIVED' });
      await pending.promise;
    });

    expect(onPushed).not.toHaveBeenCalled();
  });
});

function prepare() {
  releaseApi.listReleaseResourceTypes.mockResolvedValue([{ resourceType: 'REPORT_VERSION', localResourceType: 'REPORT', scopes: ['APP'],
    portableSchemaVersion: 1, contractVersion: '2', preparationMode: 'NATIVE_CANDIDATE', rollbackMode: 'NATIVE_GUARDED' }]);
  releaseApi.listReleaseResources.mockResolvedValue({ items: [{ id: '101', code: 'monthly-sales', label: '月度销售报表', metadataScope: 'APP' }],
    total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  releaseApi.listReleaseSourceVersions.mockResolvedValue({ items: [
    { id: '501', label: '修订 3 · 501', lifecycle: 'PUBLISHED', exportable: true },
    { id: '502', label: '修订 4 · 502', lifecycle: 'PUBLISHED', exportable: true }
  ], total: 2, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  releaseApi.listReleaseTargets.mockResolvedValue({ items: [
    { targetId: '11', targetCode: 'target-a', targetEnvironmentId: 'target-a', targetAppCode: 'platform', serviceBaseUrl: 'http://127.0.0.1:4101', status: 'ACTIVE', versionNo: '0' },
    { targetId: '12', targetCode: 'target-b', targetEnvironmentId: 'target-b', targetAppCode: 'platform', serviceBaseUrl: 'http://127.0.0.1:4102', status: 'ACTIVE', versionNo: '0' }
  ], total: 2, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  const ref = {
    key: { resourceType: 'REPORT_VERSION', metadataScope: 'APP', appCode: 'platform', resourceCode: 'monthly-sales' },
    originDomain: 'reporting', version: '3', portableDigest: 'a'.repeat(64)
  };
  releaseApi.createReleaseBundle.mockResolvedValue({
    bundleId: '601', bundle: {
      schemaVersion: 1, originBundleKey: 'reporting:monthly-sales:3', roots: [ref],
      artifacts: [{ ref, schemaVersion: 1, payloadJson: '{}', dependencies: [], environmentRequirements: [], capabilities: [] }],
      bundleDigest: 'b'.repeat(64)
    }
  });
}

async function chooseTarget(code: string) {
  await chooseOption('已登记目标', code);
}

async function chooseOption(label: string, text: string) {
  const select = await screen.findByRole('combobox', { name: label });
  await userEvent.click(select);
  await userEvent.click((await screen.findAllByText(new RegExp(`^${text} ·`))).at(-1)!);
}

function renderDrawer(onPushed = vi.fn()) {
  return render(
    <PlatformConsoleAuthProvider auth={auth()}>
      <ReportPromotionDrawer
        open
        report={{
          id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true,
          currentPublishedVersionId: '501', versionNo: '2',
          createdAt: '2026-09-22T01:00:00Z', updatedAt: '2026-09-22T02:00:00Z'
        }}
        onClose={vi.fn()}
        onPushed={onPushed}
      />
    </PlatformConsoleAuthProvider>
  );
}

function auth(): PlatformConsoleAuthState {
  const permissions = [
    'metadata-release:bundle:read',
    'metadata-release:bundle:write',
    'metadata-release:bundle:push',
    'metadata-release:target:read'
  ];
  return {
    me: { app: { appId: '1', appCode: 'platform', appName: 'Platform Console', appVersion: '0' }, dataScopes: releaseDataScopes(), tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '2', displayName: '发布员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: permissions, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
    sessionVersion: 'session', availableTenants: [], permissionsSet: new Set(permissions), rolesSet: new Set(),
    logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => { resolve = done; });
  return { promise, resolve };
}
