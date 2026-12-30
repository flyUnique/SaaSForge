import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../../shared/api/metadataApplicationApi';
import { MetadataApplicationPanel } from './MetadataApplicationPanel';
import { MetadataApplicationPreviewDrawer } from './MetadataApplicationPreviewDrawer';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { releaseTestUser } from '../../test-support/releaseDataScopes';
import { hasPermission } from '../permissions/permissionUtils';
import { usePermissionRequirement } from '../permissions/usePermission';
import { ApiError } from '../../shared/api/httpClient';
import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';

vi.mock('../../shared/api/metadataApplicationApi');
vi.mock('../permissions/usePermission', () => ({ usePermission: () => true, usePermissionRequirement: vi.fn() }));
const digest = 'a'.repeat(64);
const owner = { scope: 'APP' as const, appId: '2', tenantId: null };
const key = { resourceType: 'REPORT_VERSION', resourceCode: 'sales', owner };
const head = { kind: 'EXISTING' as const, key, resourceId: '100', rowRevision: { kind: 'COUNTER' as const, value: '1' }, stateJson: '{}', stateDigest: digest };
const item: api.ApplicationItem = { ...key, installedVersionId: '102', action: 'REPLACE', expectedHead: head,
  semanticDigest: digest, dependenciesDigest: digest, findings: [], runtimeImpact: { status: 'KNOWN', effects: [
    { field: 'ENABLED', before: { kind: 'BOOLEAN', value: false }, proposed: { kind: 'BOOLEAN', value: true } }
  ] } };
const preview: api.ApplicationPreviewView = { schemaVersion: 2, previewId: '800', installationId: '700', operation: 'APPLY', digest,
  expiresAt: '2099-09-28T00:00:00Z', items: [item], reverts: [], routeVersions: [] };
const receipt: api.ApplicationReceiptView = { applicationId: '900', installationId: '700', operation: 'APPLY', requestDigest: digest,
  appliedAt: '2026-09-28T00:00:00Z', appliedBy: '1', reason: '验收通过', items: [{ plan: { ...item, runtimeImpact: { status: 'UNAVAILABLE', effects: [] } }, before: head,
    after: { ...head, rowRevision: { kind: 'COUNTER', value: '2' } },
    nativeVersion: { key, source: { key: { resourceType: key.resourceType, resourceCode: key.resourceCode, metadataScope: 'APP', appCode: 'target' }, originDomain: 'source', version: '3', portableDigest: digest },
      resourceId: '100', versionId: '103', revision: { kind: 'COUNTER', value: '2' }, contentDigest: digest, dependenciesDigest: digest } }] };
const entry = (value: api.ApplicationReceiptView): api.ApplicationHistoryEntry => ({ ...value, schemaVersion: 2, current: value });
const empty = { items: [], total: '0', pageNo: 1, pageSize: 10 };
const deferred = <T,>() => { let resolve!: (value: T) => void; const promise = new Promise<T>((r) => { resolve = r; }); return { promise, resolve }; };
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(usePermissionRequirement).mockReturnValue(true);
  vi.mocked(api.listMetadataApplications).mockResolvedValue(empty);
  vi.mocked(api.previewMetadataApplication).mockResolvedValue(preview);
  vi.mocked(api.applyMetadataApplication).mockResolvedValue(receipt);
});
afterEach(() => { vi.useRealTimers(); clearAuthSession(); });
async function readyOpener() {
  const opener = screen.getByRole('button', { name: '预览正式应用' });
  await waitFor(() => expect(opener).toBeEnabled());
  return opener;
}

async function readyToApply() {
  fireEvent.click(await readyOpener());
  await screen.findByText('sales');
  fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '验收通过' } });
  fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 sales' }));
}
describe('formal application interaction', () => {
  it.each([
    ['METADATA_APPLICATION_PREPARATION_NOT_READY', '安装准备已过期或失效，请重新推送发布包并完成目标环境的预检和安装后再预览。'],
    ['METADATA_APPLICATION_INSTALLATION_NOT_READY', '安装尚未就绪，请先完成依赖配置、预检和安装，再预览正式应用。']
  ])('shows a recovery path for %s after a reverted installation attempts another apply preview', async (code, message) => {
    const reverted: api.ApplicationReceiptView = { ...receipt, applicationId: '901', operation: 'REVERT', appliedAt: '2026-10-08T00:00:00Z' };
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, items: [entry(reverted)], total: '1' });
    vi.mocked(api.previewMetadataApplication).mockRejectedValueOnce(new ApiError('validation', code, 409, code));
    render(<MetadataApplicationPanel installationId="700" />);
    await screen.findByText('已撤回');
    fireEvent.click(await readyOpener());

    await screen.findByText(message);
    expect(screen.getByRole('alert')).toHaveFocus();

    expect(screen.queryByText(code)).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '预览正式应用' })).toBeEnabled();
    fireEvent.click(await readyOpener());
    await screen.findByRole('dialog', { name: '正式应用预览' });
  });

  it('does not steal focus if the user moved on before a preview conflict arrived', async () => {
    const pending = deferred<void>();
    vi.mocked(api.previewMetadataApplication).mockImplementationOnce(async () => {
      await pending.promise;
      throw new ApiError('validation', 'changed', 409, 'METADATA_APPLICATION_HEAD_CHANGED');
    });
    render(<><MetadataApplicationPanel installationId="700" /><button>其他操作</button></>);
    fireEvent.click(await readyOpener());
    const next = screen.getByRole('button', { name: '其他操作' });
    next.focus();
    await act(async () => pending.resolve());
    expect(screen.getByRole('alert')).toHaveTextContent('本地版本或草稿已变化，请重新预览后确认。');
    expect(next).toHaveFocus();
  });

  it('restores the actual preview opener when the asynchronous drawer mounts with BODY focused', async () => {
    const pending = deferred<api.ApplicationPreviewView>();
    vi.mocked(api.previewMetadataApplication).mockReturnValueOnce(pending.promise);
    render(<MetadataApplicationPanel installationId="700" />);
    const opener = await readyOpener();
    // fireEvent does not emulate the browser's disabled-button blur. Leave focus at BODY before the request finishes.
    opener.focus(); opener.blur(); fireEvent.click(opener);
    expect(opener).toBeDisabled();
    expect(document.activeElement).toBe(document.body);
    await act(async () => { pending.resolve(preview); });
    const dialog = await screen.findByRole('dialog', { name: '正式应用预览' });
    within(dialog).getByLabelText('操作原因').focus();
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(opener).toHaveFocus());
  });

  it('returns Escape focus to the actual asynchronous revert opener in history', async () => {
    const pending = deferred<api.ApplicationPreviewView>();
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, items: [entry(receipt)], total: '1' });
    vi.mocked(api.previewMetadataApplicationRevert).mockReturnValueOnce(pending.promise);
    render(<MetadataApplicationPanel installationId="700" />);
    await screen.findByText('已正式应用');
    fireEvent.click(screen.getByText(/应用历史/));
    const opener = screen.getByRole('button', { name: '预览撤回' });
    opener.focus(); fireEvent.click(opener);
    expect(opener).toBeDisabled(); opener.blur();
    const revert: api.ApplicationRevertItem = { applied: receipt.items[0], expectedCurrent: receipt.items[0].after,
      restoreTarget: receipt.items[0].before, restoredDependencies: [], withdrawsCurrent: true, restorationDigest: digest,
      findings: [], runtimeImpact: { status: 'KNOWN', effects: [
        { field: 'ENABLED', before: { kind: 'BOOLEAN', value: true }, proposed: { kind: 'BOOLEAN', value: false } }
      ] } };
    await act(async () => { pending.resolve({ ...preview, operation: 'REVERT', revertsApplicationId: '900', items: [], reverts: [revert] }); });
    const dialog = await screen.findByRole('dialog', { name: '撤回正式应用' });
    within(dialog).getByLabelText('操作原因').focus();
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(opener).toHaveFocus());
  });

  it('does not focus a connected opener from a replaced authentication session', async () => {
    setAuthSession({ accessToken: 'fixture-session-one', sessionId: '801', version: 'session-one', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
    render(<MetadataApplicationPanel installationId="700" />);
    const opener = await readyOpener();
    opener.focus(); fireEvent.click(opener);
    const dialog = await screen.findByRole('dialog', { name: '正式应用预览' });
    within(dialog).getByLabelText('操作原因').focus();
    const focus = vi.spyOn(opener, 'focus');
    setAuthSession({ accessToken: 'fixture-session-two', sessionId: '802', version: 'session-two', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await act(async () => { await Promise.resolve(); });
    expect(focus).not.toHaveBeenCalled();
    expect(opener).not.toHaveFocus();
  });

  it('does not restore a removed installation opener or steal focus from the new installation', async () => {
    const view = render(<MetadataApplicationPanel installationId="700" />);
    const opener = await readyOpener();
    opener.focus(); fireEvent.click(opener);
    await screen.findByRole('dialog', { name: '正式应用预览' });
    const focus = vi.spyOn(opener, 'focus');
    view.rerender(<MetadataApplicationPanel installationId="701" />);
    const currentOpener = await readyOpener();
    currentOpener.focus();
    await act(async () => { await Promise.resolve(); });
    expect(opener).not.toBeInTheDocument();
    expect(focus).not.toHaveBeenCalled();
    expect(currentOpener).toHaveFocus();
  });

  it.each([
    ['WORKFLOW_INSTALLATION_CHANGED', '工作流模板在安装后已变化，请重新推送发布包并安装。'],
    ['METADATA_APPLICATION_RUNTIME_IMPACT_CHANGED', '运行配置已变化，请重新预览后确认。'],
    ['METADATA_APPLICATION_RUNTIME_IMPACT_UNAVAILABLE', '无法确认运行配置的变化，请检查目标资源后重新预览。']
  ])('keeps the reason and permits a new preview after definitive %s rejection', async (code, message) => {
    vi.mocked(api.applyMetadataApplication).mockRejectedValueOnce(new ApiError('validation', 'native runtime admission rejected', 409, code));
    render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await screen.findByText(message);
    expect(screen.getByLabelText('操作原因')).toHaveValue('验收通过');
    expect(screen.queryByRole('button', { name: '查询结果并重试' })).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: '重新预览' })).toBeEnabled());
    vi.mocked(api.previewMetadataApplication).mockResolvedValueOnce({ ...preview, previewId: '801', items: [{ ...item, action: 'BLOCKED',
      findings: [{ code, resourceKey: 'sales', fieldPath: '$.runtimeImpact' }] }] });
    fireEvent.click(screen.getByRole('button', { name: '重新预览' }));
    await screen.findByText('需处理');
    expect(screen.getByText(message)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
    expect(api.applyMetadataApplication).toHaveBeenCalledTimes(1);
  });

  it('queries an uncertain committed receipt after the preview expires without issuing a new mutation', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-10-08T01:00:00Z'));
    vi.mocked(api.previewMetadataApplication).mockResolvedValue({ ...preview, expiresAt: '2026-10-08T01:10:00Z' });
    vi.mocked(api.applyMetadataApplication).mockRejectedValue(new Error('network timeout'));
    render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply(); fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '查询结果并重试' })).toBeEnabled());
    const original = vi.mocked(api.applyMetadataApplication).mock.calls[0][1];
    await act(async () => { vi.advanceTimersByTime(601_000); });
    expect(screen.getByRole('button', { name: '查询结果并重试' })).toBeEnabled();
    vi.mocked(api.listMetadataApplications).mockImplementation(async (_id, _page, _size, requestKey) => requestKey
      ? { ...empty, items: [entry(receipt)], total: '1' } : empty);
    fireEvent.click(screen.getByRole('button', { name: '查询结果并重试' }));
    await screen.findByText('已正式应用');
    expect(api.listMetadataApplications).toHaveBeenCalledWith('700', 1, 10, original.idempotencyKey);
    expect(api.applyMetadataApplication).toHaveBeenCalledTimes(1);
  });

  it('retries the exact original uncertain command across expiry when receipt lookup has no result', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-10-08T01:00:00Z'));
    vi.mocked(api.previewMetadataApplication).mockResolvedValue({ ...preview, expiresAt: '2026-10-08T01:10:00Z' });
    vi.mocked(api.applyMetadataApplication).mockRejectedValueOnce(new Error('network timeout')).mockResolvedValueOnce(receipt);
    render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply(); fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '查询结果并重试' })).toBeEnabled());
    const original = vi.mocked(api.applyMetadataApplication).mock.calls[0][1];
    await act(async () => { vi.advanceTimersByTime(601_000); });
    expect(screen.getByRole('button', { name: '查询结果并重试' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '查询结果并重试' }));
    await screen.findByText('已正式应用');
    expect(api.applyMetadataApplication).toHaveBeenNthCalledWith(2, '700', original);
    expect(api.previewMetadataApplication).toHaveBeenCalledTimes(1);
  });

  it('ends uncertainty when the exact retry definitively reports PREVIEW_EXPIRED', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-10-08T01:00:00Z'));
    vi.mocked(api.previewMetadataApplication).mockResolvedValue({ ...preview, expiresAt: '2026-10-08T01:10:00Z' });
    vi.mocked(api.applyMetadataApplication).mockRejectedValueOnce(new Error('network timeout'))
      .mockRejectedValueOnce(new ApiError('validation', 'expired', 409, 'METADATA_APPLICATION_PREVIEW_EXPIRED'));
    render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply(); fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '查询结果并重试' })).toBeEnabled());
    const original = vi.mocked(api.applyMetadataApplication).mock.calls[0][1];
    await act(async () => { vi.advanceTimersByTime(601_000); });
    fireEvent.click(screen.getByRole('button', { name: '查询结果并重试' }));
    // In the test environment Ant Button synchronizes innerLoading in a passive effect.
    // A sibling refresh button can enable before the primary loading icon clears its accessible name.
    // Wait for the complete terminal state, preserving exact names and all original action assertions.
    await waitFor(() => {
      expect(api.applyMetadataApplication).toHaveBeenNthCalledWith(2, '700', original);
      expect(screen.getByText('预览已过期，请重新预览。')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: '重新预览' })).toBeEnabled();
      expect(screen.queryByRole('button', { name: '查询结果并重试' })).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
      expect(screen.getByRole('button', { name: '关闭' })).toBeEnabled();
    });
  });
  it('explains complete scoped route snapshots for formal application', () => {
    render(<MetadataApplicationPreviewDrawer preview={{ ...preview, routeVersions: [{ identity: { scope: 'APP', appId: '123', tenantId: null, resourceType: 'REPORT_VERSION', resourceKey: 'sales' }, versionNo: '1' }] }} pending={false} uncertain={false}
      onClose={vi.fn()} onConfirm={vi.fn()} onRefresh={vi.fn()} />);
    expect(screen.getByText(/尚未建立路由的资源也参与并发校验/)).toBeInTheDocument();
    expect(screen.getByText(/REPORT_VERSION:sales · APP · 路由版本 1/)).toBeInTheDocument();
  });
  it('lists current scoped route versions that a revert will change', () => {
    render(<MetadataApplicationPreviewDrawer preview={{ ...preview, operation: 'REVERT', revertsApplicationId: '900',
      routeVersions: [{ identity: { scope: 'TENANT', appId: '123', tenantId: '2104540315837829125', resourceType: 'REPORT_VERSION', resourceKey: 'sales' }, versionNo: '7' }] }} pending={false} uncertain={false}
      onClose={vi.fn()} onConfirm={vi.fn()} onRefresh={vi.fn()} />);
    expect(screen.getByText(/将调整以下版本路由/)).toBeInTheDocument();
    expect(screen.getByText(/REPORT_VERSION:sales · TENANT/)).toBeInTheDocument();
    expect(screen.getByText(/路由版本 7/)).toBeInTheDocument();
    expect(screen.getByText(/包括预览后新建或修改的路由/)).toBeInTheDocument();
  });

  it('previewsBeforeApplyingAndRequiresReplacementSelection', async () => {
    render(<MetadataApplicationPanel installationId="700" />);
    fireEvent.click(await readyOpener());
    await screen.findByText('sales');
    expect(api.applyMetadataApplication).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '验收通过' } });
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
    fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 sales' }));
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await screen.findByText('已正式应用');
    expect(api.applyMetadataApplication).toHaveBeenCalledWith('700', expect.objectContaining({ reason: '验收通过',
      confirmedReplacements: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', owner }] }));
  });
  it('recoversCommittedResultAfterTimeout', async () => {
    vi.mocked(api.applyMetadataApplication).mockRejectedValue(new Error('network timeout'));
    vi.mocked(api.listMetadataApplications).mockImplementation(async (_id, _page, _size, key) => key
      ? { ...empty, items: [entry(receipt)], total: '1' } : empty);
    render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await screen.findByText('已正式应用');
    expect(api.applyMetadataApplication).toHaveBeenCalledTimes(1);
    expect(api.listMetadataApplications).toHaveBeenCalledWith('700', 1, 10, expect.any(String));
  });
  it('doesNotDisplayAppliedUntilServerReceipt', async () => {
    const pending = deferred<api.ApplicationReceiptView>();
    vi.mocked(api.applyMetadataApplication).mockReturnValue(pending.promise);
    render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    expect(screen.queryByText('已正式应用')).not.toBeInTheDocument();
    await act(async () => pending.resolve(receipt));
    await screen.findByText('已正式应用');
  });
  it('ignoresLateResponseAfterInstallationChange', async () => {
    const pending = deferred<api.ApplicationReceiptView>();
    vi.mocked(api.applyMetadataApplication).mockReturnValue(pending.promise);
    const view = render(<MetadataApplicationPanel installationId="700" />);
    await readyToApply();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    await waitFor(() => expect(api.applyMetadataApplication).toHaveBeenCalledTimes(1));
    view.rerender(<MetadataApplicationPanel installationId="701" />);
    await act(async () => pending.resolve(receipt));
    expect(screen.queryByText('已正式应用')).not.toBeInTheDocument();
  });
  it('keeps application disabled while history is unknown and recovers a saved receipt on refresh', async () => {
    vi.mocked(api.listMetadataApplications).mockRejectedValueOnce(new Error('读取中断'))
      .mockResolvedValue({ ...empty, items: [entry(receipt)], total: '1' });
    render(<MetadataApplicationPanel installationId="700" />);
    const apply = screen.getByRole('button', { name: '预览正式应用' });
    const refresh = screen.getByRole('button', { name: '刷新应用记录' });
    expect(refresh).toHaveAttribute('aria-busy', 'true');
    expect(apply).toBeDisabled();
    expect(await screen.findByText('读取中断')).toBeVisible();
    expect(apply).toBeDisabled();
    expect(refresh).toHaveAttribute('aria-busy', 'false');
    fireEvent.click(refresh);
    await screen.findByText('已正式应用');
    expect(apply).not.toBeInTheDocument();
    expect(screen.queryByText('读取中断')).not.toBeInTheDocument();
    expect(api.previewMetadataApplication).not.toHaveBeenCalled();
  });

  it('loads saved receipts on reopening without applying again', async () => {
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, items: [entry(receipt)], total: '1' });
    render(<MetadataApplicationPanel installationId="700" />);
    await screen.findByText('已正式应用');
    expect(api.applyMetadataApplication).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '预览正式应用' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: '管理 sales' })).toHaveAttribute('href', '/platform/reports');
    expect(screen.queryByRole('link', { name: '打开数据集' })).not.toBeInTheDocument();
    expect(screen.queryByText(/可在本地创建报表时复用/)).not.toBeInTheDocument();
  });
  it('shows the actual resource types without report-specific navigation', async () => {
    const resources = [
      ['EXCHANGE_QUERY_VERSION', 'orders_query'],
      ['BI_DATASET_VERSION', 'orders_dataset'],
      ['BI_METRIC_VERSION', 'orders_metric'],
      ['EXCHANGE_DATA_SOURCE', 'orders_source'],
      ['EXCHANGE_TEMPLATE', 'orders_template'],
      ['FUTURE_RESOURCE_VERSION', 'future_resource']
    ];
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, total: '1', items: [entry({ ...receipt,
      items: resources.map(([resourceType, resourceCode]) => ({ ...receipt.items[0],
        plan: { ...item, resourceType, resourceCode },
        nativeVersion: { ...receipt.items[0].nativeVersion, key: { ...key, resourceType, resourceCode } } })) })] });
    render(<MetadataApplicationPanel installationId="700" />);
    await screen.findByText('已正式应用');
    expect(screen.getByRole('link', { name: '管理 orders_query' })).toHaveAttribute('href', '/platform/bi/data-exchange');
    expect(screen.getByRole('link', { name: '管理 orders_dataset' })).toHaveAttribute('href', '/platform/bi/datasets');
    expect(screen.getByRole('link', { name: '管理 orders_metric' })).toHaveAttribute('href', '/platform/bi/semantics?tab=metrics');
    expect(usePermissionRequirement).toHaveBeenCalledWith({ permissions: ['bi:semantic:read'], mode: 'all' });
    expect(screen.getByRole('link', { name: '管理 orders_source' })).toHaveAttribute('href', '/platform/bi/data-exchange?tab=data-sources');
    expect(screen.getByRole('link', { name: '管理 orders_template' })).toHaveAttribute('href', '/platform/bi/data-exchange?tab=templates');
    expect(screen.getByText('future_resource')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: '管理 future_resource' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /报表/ })).not.toBeInTheDocument();
  });
  it('requires the exact catalog permission even when other tabs are readable', async () => {
    const resources = [
      ['EXCHANGE_DATA_SOURCE', 'warehouse'], ['EXCHANGE_QUERY_VERSION', 'orders'], ['EXCHANGE_TEMPLATE', 'import'],
      ['CONTRACT_TEMPLATE', 'agreement'], ['AGENT_CAPABILITY', 'lookup'], ['AGENT_SKILL_RELEASE', 'review'],
      ['AGENT_POLICY', 'policy'], ['AGENT_RELEASE', 'assistant']
    ];
    const values = ['data-exchange:query:read', 'contract:instance:read', 'agent:capability:read', 'agent:mcp:read',
      'agent:usage:read', 'agent:definition:read'];
    const me = releaseTestUser(values);
    me.dataScopes.push({ resourceCode: 'agent:capability', scopeType: 'ALL', bindingId: null });
    const permissionsSet = new Set(values);
    const rolesSet = new Set<string>();
    vi.mocked(usePermissionRequirement).mockImplementation(requirement => hasPermission(requirement, permissionsSet, rolesSet));
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, total: '1', items: [entry({ ...receipt,
      items: resources.map(([resourceType, resourceCode]) => ({ ...receipt.items[0],
        plan: { ...item, resourceType, resourceCode },
        nativeVersion: { ...receipt.items[0].nativeVersion, key: { ...key, resourceType, resourceCode } } })) })] });
    render(<PlatformConsoleAuthProvider auth={{
      me, sessionVersion: 'session', availableTenants: [], permissionsSet, rolesSet,
      logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
      loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
    }}><MetadataApplicationPanel installationId="700" /></PlatformConsoleAuthProvider>);
    await screen.findByText('已正式应用');
    expect(screen.getByRole('link', { name: '管理 orders' })).toBeVisible();
    expect(screen.getByRole('link', { name: '管理 lookup' })).toBeVisible();
    for (const code of ['warehouse', 'import', 'agreement', 'assistant', 'review', 'policy']) {
      expect(screen.getByText(code)).toBeVisible();
      expect(screen.queryByRole('link', { name: '管理 ' + code })).not.toBeInTheDocument();
    }
    expect(screen.getAllByText('无查看权限')).toHaveLength(6);
  });
  it('keeps receipt resources visible without linking to an inaccessible management page', async () => {
    vi.mocked(usePermissionRequirement).mockReturnValue(false);
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, items: [entry(receipt)], total: '1' });
    render(<MetadataApplicationPanel installationId="700" />);
    await screen.findByText('已正式应用');
    expect(screen.getByText('sales')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: '管理 sales' })).not.toBeInTheDocument();
    expect(usePermissionRequirement).toHaveBeenCalledWith({ permissions: ['report:definition:read'], mode: 'all' });
  });
  it('does not show applied resource navigation after a revert', async () => {
    vi.mocked(api.listMetadataApplications).mockResolvedValue({ ...empty, total: '2', items: [
      entry({ ...receipt, applicationId: '901', operation: 'REVERT', revertsApplicationId: '900' }), entry(receipt)] });
    render(<MetadataApplicationPanel installationId="700" />);
    await screen.findByText('已撤回');
    expect(screen.queryByRole('link', { name: '管理 sales' })).not.toBeInTheDocument();
  });
  it.each([
    ['AGENT_NATIVE_RESTORATION_REFERENCED', '该版本仍被别名、其他资源或运行记录引用，请先处理引用后再撤回。'],
    ['WORKFLOW_TEMPLATE_IN_USE', '该版本仍有运行中的工作流，请先处理相关实例再撤回。']
  ])('blocks an unavailable native restoration and shows the %s finding', (code, message) => {
    const revert: api.ApplicationRevertItem = { applied: receipt.items[0], expectedCurrent: head, restoreTarget: { kind: 'ABSENT', key },
      restoredDependencies: [], withdrawsCurrent: true, restorationDigest: digest, runtimeImpact: { status: 'UNAVAILABLE', effects: [] },
      findings: [{ code, resourceKey: 'sales', fieldPath: '$.restore' }] };
    render(<MetadataApplicationPreviewDrawer preview={{ ...preview, operation: 'REVERT', revertsApplicationId: '900', items: [], reverts: [revert] }}
      pending={false} uncertain={false} onClose={vi.fn()} onConfirm={vi.fn()} onRefresh={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('操作原因'), { target: { value: '恢复原配置' } });
    expect(screen.getByRole('button', { name: '确认撤回' })).toBeDisabled();
    expect(screen.getByText('暂不可恢复')).toBeInTheDocument();
    expect(screen.queryByText('恢复原状态')).not.toBeInTheDocument();
    expect(screen.getByText(message)).toBeInTheDocument();
  });
  it('requires separate confirmations for the same code in different tenant owners', () => {
    const firstOwner = { scope: 'TENANT' as const, appId: '2', tenantId: '11' };
    const secondOwner = { ...firstOwner, tenantId: '12' };
    const first = { ...item, owner: firstOwner, expectedHead: { ...head, key: { ...key, owner: firstOwner } } };
    const second = { ...item, owner: secondOwner, expectedHead: { ...head, key: { ...key, owner: secondOwner } } };
    const confirmed = vi.fn();
    render(<MetadataApplicationPreviewDrawer preview={{ ...preview, items: [first, second] }} pending={false} uncertain={false}
      onClose={vi.fn()} onConfirm={confirmed} onRefresh={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('操作原因'), { target: { value: '两租户分别发布' } });
    fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 sales（报表 · 应用 2 · 租户 11）' }));
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
    fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 sales（报表 · 应用 2 · 租户 12）' }));
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    expect(confirmed).toHaveBeenCalledWith('两租户分别发布', [{ ...key, owner: firstOwner }, { ...key, owner: secondOwner }]);
  });
});
