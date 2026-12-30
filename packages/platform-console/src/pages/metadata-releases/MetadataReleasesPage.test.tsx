import { releaseDataScopes } from '../../test-support/releaseDataScopes';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, cleanup, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';

import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { MetadataReleasesPage } from './MetadataReleasesPage';
import { MetadataReleaseDetailPage } from './MetadataReleaseDetailPage';

const api = vi.hoisted(() => ({
  listInstallations: vi.fn(), getActivationContext: vi.fn(), getInstallation: vi.fn(),
  listReleaseTargets: vi.fn(), createReleaseTarget: vi.fn(), replaceReleaseTargetCredential: vi.fn(),
  listReleaseResourceTypes: vi.fn(), listReleaseBundles: vi.fn(), getReleaseBundle: vi.fn(), pushReleaseBundle: vi.fn()
}));
vi.mock('../../shared/api/metadataReleaseApi', () => api);
vi.mock('../../features/metadata-release/ReleasePromotionWizard', () => ({
  ReleasePromotionWizard: () => null
}));

vi.mock('../../features/credentials/CredentialSelect', () => ({
  CredentialSelect: ({ label, scope, kinds, value, onChange }: {
    label: string; scope: string; kinds: string[]; value?: string; onChange?: (value?: string) => void;
  }) => <input aria-label={label} data-scope={scope} data-kinds={kinds.join(',')} value={value ?? ''}
    onChange={event => onChange?.(event.target.value)} />
}));

afterEach(() => { cleanup(); vi.resetAllMocks(); });
beforeEach(() => {
  api.listReleaseResourceTypes.mockResolvedValue([]);
  api.listReleaseBundles.mockResolvedValue({ items: [], nextBeforeId: null });
  api.listInstallations.mockResolvedValue(page([]));
  api.listReleaseTargets.mockResolvedValue(page([]));
});

describe('MetadataReleasesPage', () => {
  it('queries only the panels with both read permission and ALL scope', async () => {
    const auth = releaseAuth();
    auth.permissionsSet.add('metadata-release:installation:read');
    auth.permissionsSet.add('metadata-release:bundle:write');
    auth.me!.dataScopes = releaseDataScopes().map(scope => scope.resourceCode === 'metadata-release:target'
      ? scope : { ...scope, scopeType: 'SELF' });
    render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>);
    await waitFor(() => expect(api.listReleaseTargets).toHaveBeenCalledTimes(1));
    expect(api.listReleaseBundles).not.toHaveBeenCalled();
    expect(api.listReleaseResourceTypes).not.toHaveBeenCalled();
    expect(api.listInstallations).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '创建跨环境发布' })).toBeDisabled();
  });

  it('drops a credential selection and ignores the pending replacement when only its data scope is withdrawn', async () => {
    const target = { targetId: '12', targetCode: 'target', targetEnvironmentId: 'env', targetAppCode: 'app-a',
      serviceBaseUrl: 'https://target.example.test', status: 'ACTIVE', versionNo: '0' };
    api.listReleaseTargets.mockResolvedValue(page([target]));
    const write = deferred<unknown>();
    api.replaceReleaseTargetCredential.mockReturnValue(write.promise);
    const auth = releaseAuth();
    for (const permission of ['metadata-release:target:write', 'credential:app-record:read',
      'credential:app-binding:write', 'credential:app-material:use']) auth.permissionsSet.add(permission);
    const content = (current: PlatformConsoleAuthState) => <PlatformConsoleAuthProvider auth={current}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>;
    const view = render(content(auth));
    await userEvent.click(await screen.findByRole('button', { name: '替换 API Key' }));
    await userEvent.type(await screen.findByLabelText('新 App API Key'), '302');
    await userEvent.click(screen.getByRole('button', { name: '验证并替换' }));
    await waitFor(() => expect(api.replaceReleaseTargetCredential).toHaveBeenCalledTimes(1));
    const reduced = releaseDataScopes().filter(scope => scope.resourceCode !== 'credential:app-record');
    view.rerender(content({ ...auth, me: { ...auth.me!, dataScopes: reduced } }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '替换 API Key' })).not.toBeInTheDocument();
    await act(async () => write.resolve({ ...target, targetCode: 'stale-target' }));
    expect(screen.queryByText('stale-target')).not.toBeInTheDocument();
    view.rerender(content(auth));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: '替换 API Key' }));
    expect(await screen.findByLabelText('新 App API Key')).toHaveValue('');
  });

  it.each(['tenant', 'session'] as const)('clears rows, pagination and API Key input on a same-App %s change', async (change) => {
    const target = { targetId: '12', targetCode: 'old-target', targetEnvironmentId: 'env', targetAppCode: 'app-a',
      serviceBaseUrl: 'https://target.example.test', status: 'ACTIVE', versionNo: '0' };
    api.listReleaseTargets.mockResolvedValue({ ...page([target]), total: 11, totalPages: 2 });
    api.listInstallations.mockResolvedValue(page([{ installationId: '701', bundleId: '703', state: 'RECEIVED' }]));
    api.listReleaseBundles.mockResolvedValue({ items: [historyItem('101', 'old-report', 'app-a')], nextBeforeId: null });
    const auth = { ...releaseAuth(), permissionsSet: new Set(['metadata-release:bundle:read', 'metadata-release:target:read',
      'metadata-release:target:write', 'credential:app-record:read', 'credential:app-binding:write', 'credential:app-material:use', 'metadata-release:installation:read']) };
    const view = (current: PlatformConsoleAuthState) => <PlatformConsoleAuthProvider auth={current}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>;
    const rendered = render(view(auth));
    await screen.findByText('old-target');
    await userEvent.click(screen.getByTitle('2'));
    await waitFor(() => expect(api.listReleaseTargets).toHaveBeenLastCalledWith(2, 10));
    await userEvent.click(screen.getByRole('button', { name: '替换 API Key' }));
    await userEvent.type(screen.getByLabelText('新 App API Key'), '301');
    const pending = deferred<ReturnType<typeof page>>();
    api.listReleaseTargets.mockReturnValue(pending.promise);
    api.listInstallations.mockResolvedValue(page([]));
    api.listReleaseBundles.mockResolvedValue({ items: [], nextBeforeId: null });
    const next: PlatformConsoleAuthState = change === 'session' ? { ...auth, sessionVersion: 'renewed-session' } : { ...auth,
      me: { ...auth.me!, tenant: { ...auth.me!.tenant, tenantId: '9', tenantCode: 'tenant-b' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: releaseDataScopes(), primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const } };
    rendered.rerender(view(next));
    expect(screen.queryByText('old-target')).not.toBeInTheDocument();
    expect(screen.queryByText('old-report')).not.toBeInTheDocument();
    expect(screen.queryByText('701')).not.toBeInTheDocument();
    expect(screen.queryByDisplayValue('301')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('新 App API Key')).not.toBeInTheDocument();
    await waitFor(() => expect(api.listReleaseTargets).toHaveBeenLastCalledWith(1, 10));
    await act(async () => pending.resolve(page([{ ...target, targetCode: 'new-target' }])));
    await userEvent.click(await screen.findByRole('button', { name: '替换 API Key' }));
    expect(screen.getByLabelText('新 App API Key')).toHaveValue('');
  });

  it('fences late history, installation and API Key responses after the trusted session changes', async () => {
    const oldBundles = deferred<{ items: ReturnType<typeof historyItem>[]; nextBeforeId: null }>();
    const oldInstallations = deferred<ReturnType<typeof page>>();
    const oldKey = deferred<unknown>();
    const target = { targetId: '12', targetCode: 'target', targetEnvironmentId: 'env', targetAppCode: 'app-a',
      serviceBaseUrl: 'https://target.example.test', status: 'ACTIVE', versionNo: '0' };
    api.listReleaseTargets.mockResolvedValue(page([target]));
    api.listInstallations.mockReturnValueOnce(oldInstallations.promise).mockResolvedValue(page([]));
    api.listReleaseBundles.mockReturnValueOnce(oldBundles.promise).mockResolvedValue({ items: [], nextBeforeId: null });
    api.replaceReleaseTargetCredential.mockReturnValue(oldKey.promise);
    const auth = { ...releaseAuth(), permissionsSet: new Set(['metadata-release:bundle:read', 'metadata-release:target:read',
      'metadata-release:target:write', 'credential:app-record:read', 'credential:app-binding:write', 'credential:app-material:use', 'metadata-release:installation:read']) };
    const view = (current: PlatformConsoleAuthState) => <PlatformConsoleAuthProvider auth={current}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>;
    const rendered = render(view(auth));
    await userEvent.click(await screen.findByRole('button', { name: '替换 API Key' }));
    await userEvent.type(screen.getByLabelText('新 App API Key'), '302');
    await userEvent.click(screen.getByRole('button', { name: '验证并替换' }));
    await waitFor(() => expect(api.replaceReleaseTargetCredential).toHaveBeenCalledTimes(1));
    rendered.rerender(view({ ...auth, sessionVersion: 'new-session' }));
    await waitFor(() => expect(api.listInstallations).toHaveBeenCalledTimes(2));
    await act(async () => {
      oldBundles.resolve({ items: [historyItem('101', 'late-old-report', 'app-a')], nextBeforeId: null });
      oldInstallations.resolve(page([{ installationId: '701', bundleId: '703', state: 'READY' }]));
      oldKey.resolve({ ...target, targetCode: 'late-old-key-target', versionNo: '1' });
    });
    expect(screen.queryByText('late-old-report')).not.toBeInTheDocument();
    expect(screen.queryByText('701')).not.toBeInTheDocument();
    expect(screen.queryByText('late-old-key-target')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('新 App API Key')).not.toBeInTheDocument();
  });
  it('shows publication status separately from installation state without per-row requests', async () => {
    api.listInstallations.mockResolvedValue(page([
      { installationId: '701', bundleId: '703', state: 'READY', publicationStatus: 'ROUTE_ACTIVE', pendingPublicationRevision: true,
        roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'gray-sales', originDomain: 'bi', version: '2' }] },
      { installationId: '702', bundleId: '704', state: 'READY', publicationStatus: 'FORMAL_APPLIED',
        roots: [{ resourceType: 'BI_DATASET_VERSION', resourceCode: 'formal-sales', originDomain: 'bi', version: '1' }] },
      { installationId: '705', bundleId: '706', state: 'READY', publicationStatus: 'FORMAL_REVERTED', roots: [] }
    ]));
    render(<PlatformConsoleAuthProvider auth={{ ...releaseAuth(), permissionsSet: new Set(['metadata-release:installation:read']) }}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter>
    </PlatformConsoleAuthProvider>);

    const gray = await screen.findByRole('row', { name: /gray-sales/ });
    expect(within(gray).getByText('路由已生效')).toBeVisible();
    expect(within(gray).getByText('有待启用修订')).toBeVisible();
    expect(within(gray).getByText('安装就绪')).toBeVisible();
    expect(screen.getByText('已正式应用')).toBeVisible();
    expect(screen.getByText('正式应用已撤回')).toBeVisible();
    expect(api.getActivationContext).not.toHaveBeenCalled();
  });

  it('clears saved bundle history when the trusted App changes', async () => {
    api.listReleaseTargets.mockResolvedValue(page([]));
    api.listReleaseBundles
      .mockResolvedValueOnce({ items: [historyItem('101', 'app-a-report', 'app-a')], nextBeforeId: null })
      .mockResolvedValueOnce({ items: [historyItem('202', 'app-b-report', 'platform')], nextBeforeId: null });
    const view = (auth: PlatformConsoleAuthState) => <PlatformConsoleAuthProvider auth={auth}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter>
    </PlatformConsoleAuthProvider>;
    const rendered = render(view(releaseAuth()));
    expect(await screen.findByText('app-a-report')).toBeInTheDocument();

    rendered.rerender(view(releaseAuth('1', 'platform')));

    expect(screen.queryByText('app-a-report')).not.toBeInTheDocument();
    expect(await screen.findByText('app-b-report')).toBeInTheDocument();
    expect(api.listReleaseBundles).toHaveBeenCalledTimes(2);
  });

  it('replaces the visible bundle page when navigating history', async () => {
    api.listReleaseBundles
      .mockResolvedValueOnce({ items: [historyItem('202', 'new-report', 'app-a')], nextBeforeId: '202' })
      .mockResolvedValueOnce({ items: [historyItem('101', 'old-report', 'app-a')], nextBeforeId: null })
      .mockResolvedValueOnce({ items: [historyItem('202', 'new-report', 'app-a')], nextBeforeId: '202' });
    render(<PlatformConsoleAuthProvider auth={releaseAuth()}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter>
    </PlatformConsoleAuthProvider>);
    expect(await screen.findByText('new-report')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '下一页' }));
    expect(await screen.findByText('old-report')).toBeInTheDocument();
    expect(screen.queryByText('new-report')).not.toBeInTheDocument();
    expect(api.listReleaseBundles).toHaveBeenNthCalledWith(2, '202');
    expect(screen.getByRole('region', { name: '发布包第 2 页' })).toHaveFocus();
    await userEvent.click(screen.getByRole('button', { name: '上一页' }));
    expect(await screen.findByText('new-report')).toBeInTheDocument();
    expect(api.listReleaseBundles).toHaveBeenNthCalledWith(3, undefined);
    expect(screen.getByRole('region', { name: '发布包第 1 页' })).toHaveFocus();
  });

  it('fetches installation rows again when the user changes table page', async () => {
    const installation = (id: string) => ({ installationId: id, bundleId: '703', state: 'RECEIVED',
      planRevision: '0', bindingSetDigest: 'a'.repeat(64), contentDigest: 'b'.repeat(64), versionNo: '0' });
    api.listInstallations.mockImplementation((pageNo: number) => Promise.resolve({
      items: [installation(pageNo === 1 ? '701' : '702')], total: 11,
      pageNo, pageSize: 10, totalPages: 2, hasNext: pageNo === 1
    }));
    api.getActivationContext.mockResolvedValue({ roots: [], report: null });
    const auth = { ...releaseAuth(), permissionsSet: new Set(['metadata-release:installation:read']) };
    render(<PlatformConsoleAuthProvider auth={auth}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter>
    </PlatformConsoleAuthProvider>);
    expect(await screen.findByText('701')).toBeInTheDocument();
    await userEvent.click(screen.getByTitle('2'));
    expect(await screen.findByText('702')).toBeInTheDocument();
    expect(screen.queryByText('701')).not.toBeInTheDocument();
    expect(api.listInstallations).toHaveBeenLastCalledWith(2, 10);
  });

  it('fetches target rows again when the user changes table page', async () => {
    api.listReleaseTargets.mockImplementation((pageNo: number) => Promise.resolve({
      items: [{ targetId: String(pageNo), targetCode: pageNo === 1 ? 'target-a' : 'target-b',
        targetEnvironmentId: 'env', targetAppCode: 'app-a', serviceBaseUrl: 'https://target.example.test',
        status: 'ACTIVE', versionNo: '0' }],
      total: 11, pageNo, pageSize: 10, totalPages: 2, hasNext: pageNo === 1
    }));
    const auth = { ...releaseAuth(), permissionsSet: new Set(['metadata-release:target:read']) };
    render(<PlatformConsoleAuthProvider auth={auth}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter>
    </PlatformConsoleAuthProvider>);
    expect(await screen.findByText('target-a')).toBeInTheDocument();
    await userEvent.click(screen.getByTitle('2'));
    expect(await screen.findByText('target-b')).toBeInTheDocument();
    expect(screen.queryByText('target-a')).not.toBeInTheDocument();
    expect(api.listReleaseTargets).toHaveBeenLastCalledWith(2, 10);
  });

  it('shows an unsent saved bundle and reopens it without repackaging', async () => {
    api.listInstallations.mockResolvedValue(page([]));
    api.listReleaseTargets.mockResolvedValue(page([{
      targetId: '12', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'app-a', serviceBaseUrl: 'http://127.0.0.1:8081',
      status: 'ACTIVE', versionNo: '0'
    }]));
    api.listReleaseBundles.mockResolvedValue({ items: [{
      bundleId: '2102946655291572226', roots: [{
        key: { resourceType: 'REPORT_VERSION', metadataScope: 'APP', appCode: 'app-a', resourceCode: 'sample_analysis_report' },
        originDomain: 'reporting', version: '1', portableDigest: 'a'.repeat(64)
      }], bundleDigest: 'b'.repeat(64), artifactCount: 3,
      createdAt: '2026-09-24T02:22:08Z', pushCount: '0', receivedCount: '0'
    }], nextBeforeId: null });
    api.getReleaseBundle.mockResolvedValue({ bundleId: '2102946655291572226', bundle: {
      schemaVersion: 1, originBundleKey: 'c'.repeat(64), bundleDigest: 'b'.repeat(64),
      roots: [], artifacts: []
    } });
    api.pushReleaseBundle.mockResolvedValue({ targetEnvironmentId: 'local-b', installationId: '701', state: 'RECEIVED' });
    render(<PlatformConsoleAuthProvider auth={releaseAuth()}>
      <MemoryRouter><MetadataReleasesPage /></MemoryRouter>
    </PlatformConsoleAuthProvider>);

    expect(await screen.findByText('sample_analysis_report')).toBeInTheDocument();
    expect(screen.getByText('未推送')).toBeInTheDocument();
    expect(api.listInstallations).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: '查看并推送' }));
    expect(api.getReleaseBundle).toHaveBeenCalledWith('2102946655291572226', expect.any(AbortSignal));
    expect((await screen.findAllByText('2102946655291572226')).length).toBeGreaterThan(1);
    await userEvent.click(screen.getByRole('combobox', { name: '已登记目标' }));
    await userEvent.click(screen.getByText('local-b · app-a'));
    await userEvent.click(screen.getByRole('button', { name: '推送已保存发布包' }));
    await waitFor(() => expect(api.pushReleaseBundle).toHaveBeenCalledWith(
      '2102946655291572226', '12', 'metadata-promotion:history:2102946655291572226:12'
    ));
    expect(await screen.findByText('目标已接收，安装 ID：701')).toBeInTheDocument();
  });

  it('registers a target using the authenticated App and shows it in the source environment', async () => {
    api.listInstallations.mockResolvedValue(page([]));
    const target = {
      targetId: '12', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'app-a', serviceBaseUrl: 'http://127.0.0.1:8081',
      status: 'ACTIVE', versionNo: '0'
    };
    api.listReleaseTargets.mockResolvedValueOnce(page([])).mockResolvedValue(page([target]));
    api.createReleaseTarget.mockResolvedValue(target);
    const user = userEvent.setup();
    render(<PlatformConsoleAuthProvider auth={{
      me: { app: { appId: '2', appCode: 'app-a', appName: 'App A', appVersion: '0' }, dataScopes: releaseDataScopes(), tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '2', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'session', availableTenants: [],
      permissionsSet: new Set(['metadata-release:target:read', 'metadata-release:target:write', 'credential:app-record:read', 'credential:app-binding:write', 'credential:app-material:use']),
      rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false,
      isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined,
      refreshMe: async () => null
    }}><MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>);

    await user.click(await screen.findByRole('button', { name: '登记目标环境' }));
    await user.type(screen.getByRole('textbox', { name: '目标环境 ID' }), 'local-b');
    expect(screen.queryByRole('checkbox', { name: '使用已有的环境变量凭据引用' })).not.toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: '目标代码' }), 'local-b');
    await user.type(screen.getByRole('textbox', { name: '目标服务地址' }), 'http://127.0.0.1:8081');
    const selector = screen.getByLabelText('目标 App API Key');
    expect(selector).toHaveAttribute('data-scope', 'app');
    expect(selector).toHaveAttribute('data-kinds', 'API_KEY');
    await user.type(selector, '901');
    await user.click(screen.getByRole('button', { name: '验证并登记' }));

    expect(api.createReleaseTarget).toHaveBeenCalledWith({
      targetCode: 'local-b', targetEnvironmentId: 'local-b',
      serviceBaseUrl: 'http://127.0.0.1:8081', credentialId: '901'
    });
    await waitFor(() => expect(api.listReleaseTargets).toHaveBeenCalledTimes(2));
    expect(await screen.findAllByRole('cell', { name: 'local-b' })).toHaveLength(1);

    api.replaceReleaseTargetCredential.mockResolvedValue({
      targetId: '12', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'app-a', serviceBaseUrl: 'http://127.0.0.1:8081',
      status: 'ACTIVE', versionNo: '1'
    });
    await user.click(screen.getByRole('button', { name: '替换 API Key' }));
    await user.type(screen.getByLabelText('新 App API Key'), '303');
    await user.click(screen.getByRole('button', { name: '验证并替换' }));
    expect(api.replaceReleaseTargetCredential).toHaveBeenCalledWith('12', '0', '303');
    await waitFor(() => expect(screen.queryByDisplayValue('303')).not.toBeInTheDocument());
  });

  it.each(['返回发布列表','浏览器后退'])('returns to the installation page that opened the detail using %s', async action => {
    function Back() {
      const navigate = useNavigate();
      return <button onClick={() => navigate(-1)}>浏览器后退</button>;
    }
    api.listInstallations.mockImplementation(async (pageNo: number) => ({
      ...page([{ installationId: pageNo === 2 ? '702' : '701', bundleId: '703', state: 'READY' }]),
      pageNo, total: 11, totalPages: 2
    }));
    api.getInstallation.mockResolvedValue(undefined);
    const auth = { ...releaseAuth(), permissionsSet: new Set(['metadata-release:installation:read']) };
    const user = userEvent.setup();
    render(<PlatformConsoleAuthProvider auth={auth}>
      <MemoryRouter initialEntries={['/platform/metadata-releases?bookmark=1#installations']}>
        <Back />
        <Routes>
          <Route path="/platform/metadata-releases" element={<><MetadataReleasesPage /><ListLocation /></>} />
          <Route path="/platform/metadata-releases/installations/:installationId" element={<MetadataReleaseDetailPage />} />
        </Routes>
      </MemoryRouter>
    </PlatformConsoleAuthProvider>);

    await screen.findByText('701');
    await user.click(screen.getByTitle('2'));
    await screen.findByText('702');
    await user.click(screen.getByRole('button', { name: '查看' }));
    api.listInstallations.mockClear();
    await user.click(screen.getByRole('button', { name: action }));
    await waitFor(() => expect(api.listInstallations).toHaveBeenCalledWith(2, 10));
    expect(await screen.findByText('702')).toBeInTheDocument();
    expect(screen.getByLabelText('当前地址')).toHaveTextContent('?bookmark=1#installations');
  });

  it('does not read release data until an authenticated session has a trusted App context', async () => {
    const auth = { ...releaseAuth(), me: null };
    auth.permissionsSet.add('metadata-release:installation:read');
    render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>);
    await act(async () => undefined);
    expect(api.listInstallations).not.toHaveBeenCalled();
    expect(api.listReleaseTargets).not.toHaveBeenCalled();
    expect(api.listReleaseBundles).not.toHaveBeenCalled();
  });

  it('opens a persisted installation from the list without requiring a manual ID', async () => {
    api.listInstallations.mockResolvedValue(page([{
      installationId: '701', bundleId: '703', state: 'BINDING_REQUIRED', planRevision: '1',
      bindingSetDigest: 'a'.repeat(64), contentDigest: 'b'.repeat(64), versionNo: '1',
      roots: [{ resourceType: 'BI_DATASET_VERSION', resourceCode: 'sales', originDomain: 'bi', version: 'v2' }]
    }]));
    api.getActivationContext.mockResolvedValue({ roots: [
      { resourceType: 'BI_DATASET_VERSION', resourceCode: 'sales', originDomain: 'bi', version: 'v2' }
    ], report: null });
    const auth = { ...releaseAuth(), permissionsSet: new Set(['metadata-release:installation:read']) };
    render(<PlatformConsoleAuthProvider auth={auth}>
      <MemoryRouter initialEntries={['/platform/metadata-releases']}>
        <Routes>
          <Route path="/platform/metadata-releases" element={<MetadataReleasesPage />} />
          <Route path="/platform/metadata-releases/installations/:installationId" element={<div>安装详情 701</div>} />
        </Routes>
      </MemoryRouter>
    </PlatformConsoleAuthProvider>);

    expect(await screen.findByText('701')).toBeInTheDocument();
    expect(await screen.findByText('sales · 数据集 · v2')).toBeInTheDocument();
    expect(screen.queryByLabelText('安装 ID')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '查看' }));
    expect(screen.getByText('安装详情 701')).toBeInTheDocument();
  });
});

function ListLocation() {
  const { search, hash } = useLocation();
  return <output aria-label="当前地址">{search}{hash}</output>;
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  return { promise: new Promise<T>((done) => { resolve = done; }), resolve: (value: T) => resolve(value) };
}

function page<T>(items: T[]) {
  return { items, total: items.length, pageNo: 1, pageSize: 10,
    totalPages: items.length ? 1 : 0, hasNext: false };
}

function historyItem(bundleId: string, resourceCode: string, appCode: string) {
  return {
    bundleId, roots: [{ key: { resourceType: 'REPORT_VERSION', metadataScope: 'APP', appCode, resourceCode },
      originDomain: 'reporting', version: '1', portableDigest: 'a'.repeat(64) }],
    bundleDigest: 'b'.repeat(64), artifactCount: 1, createdAt: '2026-09-24T02:22:08Z',
    pushCount: '0', receivedCount: '0'
  };
}

function releaseAuth(appId = '2', appCode = 'app-a'): PlatformConsoleAuthState {
  return {
    me: { app: { appId, appCode, appName: appCode, appVersion: '0' }, dataScopes: releaseDataScopes(), tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '2', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'session', availableTenants: [],
    permissionsSet: new Set(['metadata-release:bundle:read', 'metadata-release:bundle:push', 'metadata-release:target:read']),
    rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false,
    isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined,
    refreshMe: async () => null
  };
}

it('recovers each failed release panel independently and never labels unknown data empty', async () => {
  const user = userEvent.setup();
  api.listReleaseBundles.mockRejectedValueOnce(new Error('目录服务忙'));
  api.listReleaseTargets.mockRejectedValueOnce(new Error('目标暂时不可用'));
  api.listInstallations.mockRejectedValueOnce(new Error('安装列表暂时不可用'));
  const auth = releaseAuth();
  auth.permissionsSet.add('metadata-release:installation:read');
  render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>);
  await screen.findByText('目录服务忙');
  expect(screen.queryByText('暂无已生成的发布包')).not.toBeInTheDocument();
  expect(screen.queryByText('当前 App 尚未登记目标环境')).not.toBeInTheDocument();
  expect(screen.queryByText(/暂无目标安装记录/)).not.toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: '重试加载发布包' }));
  expect(await screen.findByText('暂无已生成的发布包')).toBeVisible();
  expect(api.listReleaseTargets).toHaveBeenCalledOnce();
  await user.click(screen.getByRole('button', { name: '重试加载目标环境' }));
  expect(await screen.findByText('当前 App 尚未登记目标环境')).toBeVisible();
  await user.click(screen.getByRole('button', { name: '重试加载安装记录' }));
  expect(await screen.findByText(/暂无目标安装记录/)).toBeVisible();
  expect(screen.queryByText('目录服务忙')).not.toBeInTheDocument();
});

it('exposes one keyboard scroll region per overflowing release table, including empty panels', async () => {
  const width = vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(920);
  try {
    const auth = releaseAuth();
    auth.permissionsSet.add('metadata-release:installation:read');
    render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter><MetadataReleasesPage /></MemoryRouter></PlatformConsoleAuthProvider>);
    await screen.findByText('当前 App 尚未登记目标环境');
    await screen.findByText('暂无已生成的发布包');
    await screen.findByText(/暂无目标安装记录/);
    const regions = screen.getAllByRole('group', { name: '使用左右方向键横向滚动表格' });
    expect(regions).toHaveLength(3);
    for (const region of regions) {
      expect(region).toHaveAttribute('tabindex', '0');
      region.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
      expect(region.scrollLeft).toBeGreaterThan(0);
    }
  } finally {
    width.mockRestore();
  }
});
