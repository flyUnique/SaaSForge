import { releaseDataScopes } from '../../test-support/releaseDataScopes';
import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ReleaseBundleHistoryDrawer } from './ReleaseBundleHistoryDrawer';
import type { PromotionReceipt, ReleaseBundleView } from '../../shared/api/metadataReleaseApi';

const api = vi.hoisted(() => ({ getReleaseBundle: vi.fn(), pushReleaseBundle: vi.fn(), listReleaseTargets: vi.fn() }));
vi.mock('../../shared/api/metadataReleaseApi', () => api);
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appCode: 'saasforge' }, tenant: { tenantId: '1', tenantCode: 'admin' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: releaseDataScopes(), primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, rolesSet: new Set(), sessionVersion: 'session', isSwitchingTenant: false }) }));
const access = vi.hoisted(() => ({ denied: new Set<string>() }));
vi.mock('../permissions/usePermission', () => ({
  usePermission: (permissions: string[]) => permissions.every(permission => !access.denied.has(permission))
}));
vi.mock('../permissions/PermissionGate', () => ({ PermissionGate: ({ children }: { children: (allowed: boolean) => React.ReactNode }) => children(true) }));
vi.mock('./ReleaseDependencyTable', () => ({ ReleaseDependencyTable: () => null }));

function bundle(id: string): ReleaseBundleView {
  return { bundleId: id, bundle: { schemaVersion: 1, originBundleKey: id, bundleDigest: 'public-digest', roots: [], artifacts: [] } };
}
const receipt: PromotionReceipt = { installationId: '2098227000000000099', targetEnvironmentId: 'env-A', state: 'RECEIVED' };
describe('saved release bundle ownership', () => {
  beforeEach(() => {
    access.denied.clear();
    vi.resetAllMocks();
    api.getReleaseBundle.mockImplementation(async (id: string) => bundle(id));
    api.listReleaseTargets.mockResolvedValue({ items: [{ targetId: '2098227000000000001', targetCode: 'A', targetAppCode: 'saasforge', status: 'ACTIVE' }, { targetId: '2098227000000000002', targetCode: 'B', targetAppCode: 'saasforge', status: 'ACTIVE' }], hasNext: false, pageNo: 1 });
  });
  afterEach(cleanup);
  async function startPush(onClose = vi.fn(), onPushed = vi.fn()) {
    const user = userEvent.setup();
    const view = renderWithDesign(<ReleaseBundleHistoryDrawer bundleId="bundle-A" onClose={onClose} onPushed={onPushed} />);
    await screen.findByText('bundle-A');
    await user.click(screen.getByRole('combobox', { name: '已登记目标' }));
    await user.click(await screen.findByText('A · saasforge'));
    await user.click(screen.getByRole('button', { name: '推送已保存发布包' }));
    await waitFor(() => expect(api.pushReleaseBundle).toHaveBeenCalledTimes(1));
    return { user, view };
  }
  it('locks the target and closing controls until its push completes', async () => {
    api.pushReleaseBundle.mockReturnValue(new Promise(() => undefined));
    const onClose = vi.fn();
    const { user } = await startPush(onClose);
    expect(screen.getByRole('combobox', { name: '已登记目标' })).toBeDisabled();
    const dialog = screen.getByRole('dialog', { name: '已保存发布包' });
    expect(within(dialog).getByRole('button', { name: /关\s*闭/ })).toBeDisabled();
    await user.keyboard('{Escape}');
    expect(onClose).not.toHaveBeenCalled();
  });
  it('discards receipt and refresh callbacks belonging to an old bundle', async () => {
    let resolve!: (value: PromotionReceipt) => void;
    api.pushReleaseBundle.mockImplementation(() => new Promise<PromotionReceipt>((done) => { resolve = done; }));
    const onPushed = vi.fn();
    const { view } = await startPush(vi.fn(), onPushed);
    view.rerender(<ReleaseBundleHistoryDrawer bundleId="bundle-B" onClose={vi.fn()} onPushed={onPushed} />);
    await screen.findByText('bundle-B');
    await act(async () => resolve(receipt));
    expect(screen.queryByText(/目标已接收/)).not.toBeInTheDocument();
    expect(onPushed).not.toHaveBeenCalled();
  });
  it('makes no read without bundle access, even when opened with a saved ID', async () => {
    access.denied.add('metadata-release:bundle:read');
    renderWithDesign(<ReleaseBundleHistoryDrawer bundleId="bundle-A" onClose={vi.fn()} onPushed={vi.fn()} />);
    expect(api.getReleaseBundle).not.toHaveBeenCalled();
    expect(api.listReleaseTargets).not.toHaveBeenCalled();
    expect(await screen.findByText(/没有发布包查看权限/)).toBeVisible();
  });

  it('forgets the selected target and discards a late receipt when access is revoked in the same session', async () => {
    let resolve!: (value: PromotionReceipt) => void;
    api.pushReleaseBundle.mockImplementation(() => new Promise<PromotionReceipt>(done => { resolve = done; }));
    const onPushed = vi.fn();
    const { view } = await startPush(vi.fn(), onPushed);
    access.denied.add('metadata-release:target:read');
    const content = () => <ReleaseBundleHistoryDrawer bundleId="bundle-A" onClose={vi.fn()} onPushed={onPushed} />;
    view.rerender(content());
    await screen.findByText(/没有目标环境查看权限/);
    await act(async () => resolve(receipt));
    expect(onPushed).not.toHaveBeenCalled();
    expect(screen.queryByText(/目标已接收/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '推送已保存发布包' })).toBeDisabled();
    access.denied.clear();
    view.rerender(content());
    await screen.findByRole('combobox', { name: '已登记目标' });
    expect(screen.getByRole('button', { name: '推送已保存发布包' })).toBeDisabled();
  });
  it('provides an in-place retry for a failed bundle read', async () => {
    api.getReleaseBundle.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce(bundle('bundle-A'));
    const user = userEvent.setup();
    renderWithDesign(<ReleaseBundleHistoryDrawer bundleId="bundle-A" onClose={vi.fn()} onPushed={vi.fn()} />);
    await screen.findByText('offline');
    await user.click(screen.getByRole('button', { name: '重试加载发布包' }));
    expect(await screen.findByText('bundle-A')).toBeInTheDocument();
  });
});
