import { releaseDataScopes } from '../../test-support/releaseDataScopes';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { ReleasePromotionWizard } from './ReleasePromotionWizard';
import { ApiError } from '../../shared/api/httpClient';

const releaseApi = vi.hoisted(() => ({
  createReleaseBundle: vi.fn(), listReleaseTargets: vi.fn(), pushReleaseBundle: vi.fn(),
  createReleaseTarget: vi.fn(), listReleaseResourceTypes: vi.fn(), listReleaseResources: vi.fn(), listReleaseSourceVersions: vi.fn(), getReleaseSourceVersion: vi.fn()
}));
vi.mock('../../shared/api/metadataReleaseApi', () => releaseApi);

vi.mock('../credentials/CredentialSelect', () => ({
  CredentialSelect: ({ label, scope, kinds, value, onChange }: {
    label: string; scope: string; kinds: string[]; value?: string; onChange?: (value?: string) => void;
  }) => <input aria-label={label} data-scope={scope} data-kinds={kinds.join(',')} value={value ?? ''}
    onChange={event => onChange?.(event.target.value)} />
}));

const page = <T,>(items: T[]) => ({ items, total: items.length, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false });

describe('ReleasePromotionWizard', () => {
  afterEach(() => { cleanup(); vi.resetAllMocks(); });

  it('does not load the source catalog or targets when bundle read is missing', async () => {
    prepare();
    const viewer = auth();
    viewer.permissionsSet.delete('metadata-release:bundle:read');
    render(<PlatformConsoleAuthProvider auth={viewer}><ReleasePromotionWizard open onClose={vi.fn()} /></PlatformConsoleAuthProvider>);
    expect(releaseApi.listReleaseResourceTypes).not.toHaveBeenCalled();
    expect(releaseApi.listReleaseTargets).not.toHaveBeenCalled();
    expect(await screen.findByText(/没有发布包查看权限/)).toBeVisible();
  });

  it('allows packaging without requesting targets or showing a misleading empty state', async () => {
    prepare();
    const editor = auth();
    editor.permissionsSet.delete('metadata-release:target:read');
    render(<PlatformConsoleAuthProvider auth={editor}><ReleasePromotionWizard open onClose={vi.fn()} /></PlatformConsoleAuthProvider>);
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    expect(await screen.findByText('warehouse-db')).toBeVisible();
    expect(releaseApi.listReleaseTargets).not.toHaveBeenCalled();
    expect(screen.getByText(/没有目标环境查看权限/)).toBeVisible();
    expect(screen.queryByRole('combobox', { name: '已登记目标' })).not.toBeInTheDocument();
    expect(screen.queryByText(/尚未登记目标环境/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '推送到目标' })).toBeDisabled();
  });

  it('retries a failed target page from the keyboard and suppresses overlapping loads and duplicate IDs', async () => {
    prepare();
    const row = { targetId: '12', targetCode: 'later', targetEnvironmentId: 'env', targetAppCode: 'platform', status: 'ACTIVE' };
    let complete!: (value: unknown) => void;
    releaseApi.listReleaseTargets.mockResolvedValueOnce({ ...page([]), hasNext: true, totalPages: 2 })
      .mockRejectedValueOnce(new Error('offline'))
      .mockImplementationOnce(() => new Promise(resolve => { complete = resolve; }));
    renderWizard();
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    const select = await screen.findByRole('combobox', { name: '已登记目标' });
    await userEvent.click(select);
    fireEvent.keyDown(select, { key: 'PageDown', isComposing: true });
    expect(releaseApi.listReleaseTargets).toHaveBeenCalledTimes(1);
    await userEvent.keyboard('{PageDown}');
    await screen.findByText('目标环境加载失败');
    expect(screen.queryByText(/尚未登记目标环境/)).not.toBeInTheDocument();
    act(() => {
      fireEvent.keyDown(select, { key: 'PageDown' });
      fireEvent.keyDown(select, { key: 'PageDown' });
    });
    expect(releaseApi.listReleaseTargets.mock.calls.map(args => args[0])).toEqual([1, 2, 2]);
    await act(async () => complete({ ...page([row, row]), pageNo: 2 }));
    expect(await screen.findAllByText('later · platform')).toHaveLength(1);
    expect(select).toHaveFocus();
  });

  it('reloads source ownership after a tenant session switch even within the same App', async () => {
    prepare();
    const view = renderWizard();
    await waitFor(() => expect(releaseApi.listReleaseResources).toHaveBeenCalledTimes(1));
    const switched = auth();
    switched.sessionVersion = 'switched-session';
    switched.me = { ...switched.me!, tenant: { tenantId: '9', tenantCode: 'tenant-b', tenantType: 'ADMIN', tenantName: 'Tenant B', tenantVersion: '0' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: releaseDataScopes(), primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    view.rerender(<PlatformConsoleAuthProvider auth={switched}><ReleasePromotionWizard open onClose={vi.fn()} /></PlatformConsoleAuthProvider>);
    await waitFor(() => expect(releaseApi.listReleaseResources).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(releaseApi.listReleaseTargets).toHaveBeenCalledTimes(2));
  });

  it('does not request targets during tenant transition and ignores the old session response', async () => {
    prepare();
    let finish!: (value: unknown) => void;
    releaseApi.listReleaseTargets.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
      .mockResolvedValue(page([{ targetId: '12', targetCode: 'new-session-target', targetEnvironmentId: 'new',
        targetAppCode: 'platform', serviceBaseUrl: 'http://127.0.0.1:4102', status: 'ACTIVE', versionNo: '0' }]));
    const view = renderWizard();
    await waitFor(() => expect(releaseApi.listReleaseTargets).toHaveBeenCalledTimes(1));
    const transitioning = { ...auth(), isSwitchingTenant: true };
    view.rerender(<PlatformConsoleAuthProvider auth={transitioning}><ReleasePromotionWizard open onClose={vi.fn()} /></PlatformConsoleAuthProvider>);
    await act(async () => finish(page([{ targetId: '11', targetCode: 'old-session-target', targetEnvironmentId: 'old',
      targetAppCode: 'platform', serviceBaseUrl: 'http://127.0.0.1:4101', status: 'ACTIVE', versionNo: '0' }])));
    expect(releaseApi.listReleaseTargets).toHaveBeenCalledTimes(1);
    const switched = { ...auth(), sessionVersion: 'new-session' };
    view.rerender(<PlatformConsoleAuthProvider auth={switched}><ReleasePromotionWizard open onClose={vi.fn()} /></PlatformConsoleAuthProvider>);
    await waitFor(() => expect(releaseApi.listReleaseTargets).toHaveBeenCalledTimes(2));
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await userEvent.click(screen.getByRole('combobox', { name: '已登记目标' }));
    expect(await screen.findByText(/new-session-target/)).toBeInTheDocument();
    expect(screen.queryByText(/old-session-target/)).not.toBeInTheDocument();
  });

  it('uses dynamically registered tenant Agent resources and their exact published history', async () => {
    prepare();
    releaseApi.listReleaseResourceTypes.mockResolvedValue([{ resourceType: 'AGENT_CAPABILITY', localResourceType: 'AGENT_CAPABILITY', scopes: ['TENANT'],
      portableSchemaVersion: 1, contractVersion: '2', preparationMode: 'PORTABLE_MATERIAL', rollbackMode: 'NATIVE_GUARDED' }]);
    releaseApi.listReleaseResources.mockResolvedValue(page([{ id: '910000000000000001', code: 'tool', label: '工具', metadataScope: 'TENANT', tenantCode: 'tenant-a' }]));
    releaseApi.listReleaseSourceVersions.mockResolvedValue(page([{ id: '910000000000000002', label: '修订 2', lifecycle: 'ACTIVE', exportable: true }]));
    renderWizard();
    await choose('资源', '工具');
    await choose('已发布版本', '修订 2');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    expect(releaseApi.createReleaseBundle).toHaveBeenCalledWith([{
      resourceType: 'AGENT_CAPABILITY', metadataScope: 'TENANT', appCode: 'platform', tenantCode: 'tenant-a',
      resourceCode: 'tool', localVersionId: '910000000000000002', originDomain: 'metadata'
    }]);
  });

  it.each(['resources', 'versions'])('owns one synchronous load-more for %s and releases its busy state', async (kind) => {
    prepare();
    const api = kind === 'resources' ? releaseApi.listReleaseResources : releaseApi.listReleaseSourceVersions;
    const first = kind === 'resources'
      ? [{ id: '401', code: 'monthly-sales', label: '月度销售', metadataScope: 'APP' }]
      : [{ id: '501', label: '修订 3 · 501', lifecycle: 'PUBLISHED', exportable: true }];
    let finish!: (value: unknown) => void;
    api.mockResolvedValueOnce({ ...page<unknown>(first), hasNext: true, totalPages: 2 })
      .mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    renderWizard();
    await choose('资源类型', '报表');
    if (kind === 'versions') await choose('资源', '月度销售');
    await userEvent.click(screen.getByRole('combobox', { name: kind === 'resources' ? '资源' : '已发布版本' }));
    const more = await screen.findByRole('button', { name: kind === 'resources' ? '加载更多资源' : '加载更多版本' });
    act(() => { fireEvent.click(more); fireEvent.click(more); });
    expect(api).toHaveBeenCalledTimes(2);
    await act(async () => finish({ ...page([]), pageNo: 2 }));
    expect(screen.queryByRole('button', { name: /加载更多(资源|版本)/ })).not.toBeInTheDocument();
  });

  it('registers an empty-list target without losing the selected bundle', async () => {
    prepare();
    releaseApi.listReleaseTargets.mockResolvedValue(page([]));
    releaseApi.createReleaseTarget.mockRejectedValueOnce(new ApiError(
      'validation', '目标代码已存在，请使用其他代码或管理已有目标', 409, 'METADATA_RELEASE_TARGET_CODE_EXISTS'
    )).mockRejectedValueOnce(new ApiError(
      'validation', '目标服务的环境 ID 不一致', 409, 'METADATA_RELEASE_TARGET_ENVIRONMENT_MISMATCH'
    )).mockResolvedValue({
      targetId: '12', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'platform', serviceBaseUrl: 'http://127.0.0.1:8081',
      status: 'ACTIVE', versionNo: '0'
    });
    const user = userEvent.setup();
    renderWizard();
    await choose('资源类型', '报表');
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await user.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await user.click(await screen.findByRole('button', { name: '登记目标环境' }));
    const code = screen.getByRole('textbox', { name: '目标代码' });
    const environment = screen.getByRole('textbox', { name: '目标环境 ID' });
    await user.type(code, 'existing');
    await user.type(screen.getByRole('textbox', { name: '目标服务地址' }), 'http://127.0.0.1:8081');
    expect(screen.queryByRole('checkbox', { name: '使用已有的环境变量凭据引用' })).not.toBeInTheDocument();
    await user.type(environment, 'wrong-env');
    const selector = screen.getByLabelText('目标 App API Key');
    expect(selector).toHaveAttribute('data-scope', 'app');
    expect(selector).toHaveAttribute('data-kinds', 'API_KEY');
    await user.type(selector, '901');
    const submit = screen.getByRole('button', { name: '验证并登记' });
    await user.click(submit);
    await waitFor(() => expect(code).toHaveFocus());
    expect(code).toHaveAccessibleDescription('目标代码已存在，请使用其他代码或管理已有目标');
    await user.clear(code);
    await user.type(code, 'local-b');
    await user.click(submit);
    await waitFor(() => expect(environment).toHaveFocus());
    expect(environment).toHaveAccessibleDescription('目标服务的环境 ID 不一致');
    await user.clear(environment);
    await user.type(environment, 'local-b');
    expect(selector).toHaveValue('901');
    await user.click(submit);

    expect(releaseApi.createReleaseTarget).toHaveBeenLastCalledWith({
      targetCode: 'local-b', targetEnvironmentId: 'local-b',
      serviceBaseUrl: 'http://127.0.0.1:8081', credentialId: '901'
    });
    expect(await screen.findByRole('button', { name: '推送到目标' })).toBeEnabled();
  });

  it('packages an exact dataset version and displays server-returned dependencies before push', async () => {
    prepare();
    const user = userEvent.setup();
    renderWizard();

    await choose('资源类型', '数据集');
    await choose('资源', '销售数据集');
    await choose('已发布版本', '201');
    await user.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));

    expect(releaseApi.createReleaseBundle).toHaveBeenCalledWith([{
      resourceType: 'BI_DATASET_VERSION', metadataScope: 'APP', appCode: 'platform',
      resourceCode: 'sales', localVersionId: '201', originDomain: 'bi'
    }]);
    expect(await screen.findByText('warehouse-db')).toBeInTheDocument();
    expect(releaseApi.pushReleaseBundle).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '推送到目标' })).toBeDisabled();
  });

  it('can choose a target from a later server page', async () => {
    prepare();
    releaseApi.listReleaseTargets.mockImplementation((pageNo: number) => Promise.resolve({
      items: [{ targetId: pageNo === 1 ? '11' : '12',
        targetCode: pageNo === 1 ? 'target-a' : 'target-b',
        targetEnvironmentId: 'env', targetAppCode: 'platform',
        serviceBaseUrl: 'https://target.example.test', status: 'ACTIVE', versionNo: '0' }],
      total: 21, pageNo, pageSize: 20, totalPages: 2, hasNext: pageNo === 1
    }));
    releaseApi.pushReleaseBundle.mockResolvedValue({ targetEnvironmentId: 'env', installationId: '701', state: 'RECEIVED' });
    renderWizard();
    await choose('资源类型', '报表');
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await userEvent.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await userEvent.click(await screen.findByRole('combobox', { name: '已登记目标' }));
    await userEvent.click(screen.getByRole('button', { name: '加载更多目标' }));
    await userEvent.click(await screen.findByText('target-b · platform'));
    await userEvent.click(screen.getByRole('button', { name: '推送到目标' }));

    await waitFor(() => expect(releaseApi.pushReleaseBundle).toHaveBeenCalledWith('601', '12', expect.any(String)));
    expect(releaseApi.listReleaseTargets).toHaveBeenNthCalledWith(2, 2, 20, expect.any(AbortSignal));
  });

  it('keeps the committed version and retry key while browsing other search results', async () => {
    prepare();
    const user = userEvent.setup();
    releaseApi.pushReleaseBundle.mockRejectedValueOnce(new Error('网络中断'))
      .mockResolvedValueOnce({ installationId: '701', state: 'RECEIVED' });
    renderWizard();
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await user.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await choose('已登记目标', 'target-a');
    const push = screen.getByRole('button', { name: '推送到目标' });
    await user.click(push);
    await screen.findByText('网络中断');

    releaseApi.listReleaseResources.mockResolvedValueOnce(page([]));
    const input = screen.getByRole('combobox', { name: '资源' });
    await user.type(input, 'missing');
    await screen.findByText('没有匹配的资源');
    expect(screen.getByText('warehouse-db')).toBeVisible();
    expect(screen.getByText('网络中断')).toBeVisible();
    fireEvent.keyDown(input, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27 });
    expect(input).toHaveAttribute('aria-expanded', 'false');
    expect(input).toHaveValue('');
    const dialog = screen.getByRole('dialog', { name: '跨环境元数据发布' });
    expect(dialog).toBeVisible();
    expect(within(dialog).getByTitle('月度销售 (monthly-sales)')).toBeVisible();
    expect(releaseApi.listReleaseSourceVersions).toHaveBeenCalledTimes(1);
    expect(push).toBeEnabled();
    push.focus();
    await user.keyboard('{Enter}');
    expect(await screen.findByRole('status', { name: /目标已接收.*701/ })).toHaveFocus();
    expect(push).toBeDisabled();
    expect(releaseApi.pushReleaseBundle).toHaveBeenCalledTimes(2);
    expect(releaseApi.pushReleaseBundle.mock.calls[1]).toEqual(releaseApi.pushReleaseBundle.mock.calls[0]);
  });

  it('never silently changes the requested source to an available different type or scope', async () => {
    prepare();
    render(<PlatformConsoleAuthProvider auth={auth()}>
      <ReleasePromotionWizard open initialSelection={{
        resourceType: 'REPORT_VERSION', metadataScope: 'GLOBAL', resourceCode: 'monthly-sales', versionId: '501'
      }} onClose={vi.fn()} />
    </PlatformConsoleAuthProvider>);
    expect(await screen.findByText(/原资源类型或归属不可用/)).toBeVisible();
    expect(releaseApi.listReleaseSourceVersions).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '生成发布包并检查依赖' })).toBeDisabled();
  });

  it('discards a late package when the selected version changes', async () => {
    prepare();
    const user = userEvent.setup();
    let complete!: (value: unknown) => void;
    releaseApi.createReleaseBundle.mockReturnValue(new Promise((resolve) => { complete = resolve; }));
    renderWizard();
    await choose('资源类型', '报表');
    await choose('资源', '月度销售');
    await choose('已发布版本', '501');
    await user.click(screen.getByRole('button', { name: '生成发布包并检查依赖' }));
    await choose('已发布版本', '502');
    complete(bundle('REPORT_VERSION'));

    await waitFor(() => expect(screen.getByRole('button', { name: '推送到目标' })).toBeDisabled());
    expect(screen.queryByText('warehouse-db')).not.toBeInTheDocument();
  });
});

function prepare() {
  releaseApi.listReleaseTargets.mockResolvedValue(page([{
    targetId: '11', targetCode: 'target-a', targetEnvironmentId: 'target-a', targetAppCode: 'platform',
    serviceBaseUrl: 'http://127.0.0.1:4101', status: 'ACTIVE', versionNo: '0'
  }]));
  releaseApi.listReleaseResourceTypes.mockResolvedValue(['REPORT_VERSION', 'BI_DATASET_VERSION'].map((resourceType) => ({
    resourceType, localResourceType: resourceType === 'REPORT_VERSION' ? 'REPORT' : 'BI_DATASET', scopes: ['APP'],
    portableSchemaVersion: 1, contractVersion: '2', preparationMode: 'NATIVE_CANDIDATE', rollbackMode: 'NATIVE_GUARDED'
  })));
  releaseApi.listReleaseResources.mockImplementation((type: string) => Promise.resolve(page(type === 'REPORT_VERSION' ? [{
    id: '401', code: 'monthly-sales', label: '月度销售', metadataScope: 'APP'
  }] : [{ id: '101', code: 'sales', label: '销售数据集', metadataScope: 'APP' }])));
  releaseApi.listReleaseSourceVersions.mockImplementation((type: string) => Promise.resolve(page(type === 'REPORT_VERSION' ? [
    { id: '501', label: '修订 3 · 501', lifecycle: 'PUBLISHED', exportable: true },
    { id: '502', label: '修订 4 · 502', lifecycle: 'PUBLISHED', exportable: true }
  ] : [{ id: '201', label: '修订 1 · 201', lifecycle: 'PUBLISHED', exportable: true }])));
  releaseApi.createReleaseBundle.mockResolvedValue(bundle('BI_DATASET_VERSION'));
}

function bundle(resourceType: string) {
  const ref = { key: { resourceType, metadataScope: 'APP', appCode: 'platform', resourceCode: 'sales' }, originDomain: 'bi', version: '1', portableDigest: 'a'.repeat(64) };
  return {
    bundleId: '601', bundle: { schemaVersion: 1, originBundleKey: 'bi:sales:1', roots: [ref],
      artifacts: [{ ref, schemaVersion: 1, payloadJson: '{}', dependencies: [],
        environmentRequirements: [{ logicalKey: 'warehouse-db', kind: 'DATA_SOURCE', contractJson: '{}', contractDigest: 'c'.repeat(64) }], capabilities: [] }],
      bundleDigest: 'b'.repeat(64) }
  };
}

async function choose(label: string, choice: string) {
  const user = userEvent.setup();
  await user.click(await screen.findByRole('combobox', { name: label }));
  await user.click((await screen.findAllByText(new RegExp(choice))).at(-1)!);
}

function renderWizard() {
  return render(<PlatformConsoleAuthProvider auth={auth()}>
    <ReleasePromotionWizard open onClose={vi.fn()} />
  </PlatformConsoleAuthProvider>);
}

function auth(): PlatformConsoleAuthState {
  const permissions = ['metadata-release:bundle:read', 'metadata-release:bundle:write', 'metadata-release:bundle:push', 'metadata-release:target:read', 'metadata-release:target:write', 'credential:app-record:read', 'credential:app-binding:write', 'credential:app-material:use'];
  return { me: { app: { appId: '1', appCode: 'platform', appName: 'Platform Console', appVersion: '0' }, dataScopes: releaseDataScopes(), tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '2', displayName: '发布员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: permissions, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'session', availableTenants: [], permissionsSet: new Set(permissions), rolesSet: new Set(),
    logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null };
}
