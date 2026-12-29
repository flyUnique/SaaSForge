import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { beforeEach, expect, it, vi } from 'vitest';
import type { CachePolicyRecord, CacheSaveResult } from '../../entities/cache/types';
import { CachePoliciesManager } from './CachePoliciesManager';
import { listMetadataVersions } from '../../shared/api/metadataChangeApi';
import { getCacheRuntime, listCachePolicies, listCachePolicyPublications, saveCachePolicy } from '../../shared/api/cacheApi';
const authState = vi.hoisted(() => ({ me: { app: { appId: '2' }, tenant: { tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, rolesSet: new Set(['SUPER_ADMIN']) }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => authState }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => true }));
vi.mock('../../shared/api/cacheApi', () => ({
  listCacheScenes: async () => [{ code: 'content', displayName: '工作流模板正文', resourceType: 'WORKFLOW_TEMPLATE', exactReadOnlyContent: true, allowedModes: ['OFF', 'LOCAL'], maximumTtlSeconds: 300, maximumEntries: 1000,
    maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowNegative: false, redisAvailable: false, defaultPolicy: { mode: 'OFF', localTtlSeconds: 10, redisTtlSeconds: 30, negativeTtlSeconds: 0, maximumEntries: 1000, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowSourceFallback: true } }],
  listCachePolicies: vi.fn(), listCachePolicyPublications: vi.fn(), saveCachePolicy: vi.fn(),
  getCacheRuntime: vi.fn()
}));
vi.mock('../../shared/api/metadataPublicationApi', () => ({ getMetadataPublication: vi.fn().mockResolvedValue({ revisionId: '101', contentRevision: '101', actions: [] }), publishMetadata: vi.fn() }));
vi.mock('../../shared/api/metadataChangeApi', () => ({ listMetadataVersions: vi.fn(), getMetadataRevision: vi.fn(), compareMetadataVersions: vi.fn() }));
const saved: CacheSaveResult = { metadataScope: 'APP', sceneCode: 'content', policyVersion: '1', savedRevision: '4', metadataRevisionId: '90',
  appliedRevision: '3', configurationStatus: 'PENDING' };
const row: CachePolicyRecord = { id: '9', metadataScope: 'APP', appId: '2', sceneCode: 'content', versionNo: '1',
  createdBy: '7', updatedBy: '7', createdAt: '', updatedAt: '', policy: { mode: 'LOCAL', localTtlSeconds: 10, redisTtlSeconds: 30,
  negativeTtlSeconds: 0, maximumEntries: 100, maximumEntryBytes: 1024, maximumWeightBytes: '1048576', allowSourceFallback: true } };
beforeEach(() => { authState.me.tenant.tenantType = 'ADMIN'; authState.rolesSet = new Set(['SUPER_ADMIN']); vi.mocked(listCachePolicyPublications).mockReset().mockResolvedValue([]); vi.mocked(getCacheRuntime).mockReset().mockResolvedValue({ clusterStatus: 'UNKNOWN', observedNodes: [] }); vi.mocked(listCachePolicies).mockReset().mockResolvedValue([]); vi.mocked(saveCachePolicy).mockReset(); });

it('supports keyboard scrolling on the policy and node tables without paginating either', async () => {
  const dimensions = vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width: 320 } as DOMRect));
  try {
    vi.mocked(getCacheRuntime).mockResolvedValue({ clusterStatus: 'UNKNOWN', observedNodes: [
      { nodeId: 'node-1', current: true, observedAt: '', verifiedAt: '', appliedRevision: '9', status: 'APPLIED' }
    ] });
    const { container } = render(<CachePoliciesManager />);
    await screen.findByText('node-1（当前）');
    for (const [name, key] of [['缓存策略列表', 'content'], ['节点应用状态', 'node-1']]) {
      const region = screen.getByRole('region', { name });
      expect(within(region).getAllByRole('article').length).toBeGreaterThan(0);
      fireEvent.click(within(region).getByRole('button', { name: '切换为表格视图' }));
      const viewport = within(region).getByRole('group', { name: /左右方向键/ });
      expect(viewport).toHaveAttribute('tabindex', '0');
      expect(region.querySelector('tr[data-row-key]')).toHaveAttribute('data-row-key', key);
      viewport.focus();
      expect(viewport).toHaveFocus();
      fireEvent.keyDown(viewport, { key: 'ArrowRight' });
      expect(viewport.scrollLeft).toBeGreaterThan(0);
      fireEvent.keyDown(viewport, { key: 'ArrowLeft' });
      expect(viewport.scrollLeft).toBe(0);
    }
    expect(container.querySelector('.ant-pagination')).toBeNull();
  } finally {
    dimensions.mockRestore();
  }
});

it('allows an ADMIN super administrator to select global cache policies', async () => {
  render(<CachePoliciesManager />);
  await screen.findByRole('button', { name: '配置' });
  expect(screen.getByRole('radio', { name: '全局策略' })).toBeEnabled();
  fireEvent.click(screen.getByRole('radio', { name: '全局策略' }));
  await waitFor(() => expect(listCachePolicies).toHaveBeenLastCalledWith('GLOBAL'));
});

it('keeps global policy controls unavailable to an ADMIN without the super administrator role', async () => {
  authState.rolesSet = new Set();
  render(<CachePoliciesManager />);
  await screen.findByRole('button', { name: '配置' });
  expect(screen.getByRole('radio', { name: '全局策略' })).toBeDisabled();
  expect(listCachePolicies).toHaveBeenLastCalledWith('APP');
});

it('keeps a pending policy editor open and prevents further draft edits', async () => {
  vi.mocked(saveCachePolicy).mockReturnValue(new Promise(() => undefined));
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '配置' }));
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(saveCachePolicy).toHaveBeenCalledTimes(1));
  expect(screen.queryByRole('button', { name: '关闭' })).not.toBeInTheDocument();
  expect(screen.getByLabelText('本地容量（字节）')).toBeDisabled();
  expect(screen.getByRole('dialog')).toBeInTheDocument();
});

it('confirms discarding an unsaved policy rather than closing it immediately', async () => {
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '配置' }));
  fireEvent.change(screen.getByLabelText('本地容量（字节）'), { target: { value: '1024' } });
  fireEvent.click(screen.getByRole('button', { name: '关闭' }));
  expect((await screen.findAllByText('放弃未保存的修改？')).length).toBeGreaterThan(0);
  fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
  expect(screen.getByLabelText('本地容量（字节）')).toHaveValue('1024');
});
it('keeps the editor save result after authoritative version readback', async () => {
  vi.mocked(saveCachePolicy).mockImplementation(async () => { vi.mocked(listCachePolicies).mockResolvedValue([row]); return saved; });
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '配置' }));
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(screen.getAllByText(/已保存修订 4，当前节点待生效/)).toHaveLength(2));
});
it('prevents changing metadataScope while a save is in progress', async () => {
  let finish!: (value: CacheSaveResult) => void;
  vi.mocked(saveCachePolicy).mockReturnValue(new Promise(resolve => { finish = resolve; }));
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '配置' }));
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(saveCachePolicy).toHaveBeenCalledTimes(1));
  expect(screen.getByRole('radio', { name: '全局策略' })).toBeDisabled();
  await act(async () => { finish(saved); });
  expect(listCachePolicies).toHaveBeenLastCalledWith('APP');
});

it('clears the previous pending save notice when refreshing current node status', async () => {
  vi.mocked(saveCachePolicy).mockResolvedValue(saved);
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '配置' }));
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(screen.getAllByText(/已保存修订 4，当前节点待生效/)).toHaveLength(2));
  fireEvent.click(screen.getByRole('button', { name: '关闭' }));
  vi.mocked(getCacheRuntime).mockResolvedValue({ clusterStatus: 'UNKNOWN', observedNodes: [
    { nodeId: 'local', current: true, observedAt: '', verifiedAt: '', appliedRevision: '4', status: 'APPLIED' }
  ] });
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  expect(await screen.findByText('APPLIED')).toBeInTheDocument();
  await waitFor(() => expect(screen.queryByText(/已保存修订 4，当前节点待生效/)).not.toBeInTheDocument());
});

it('injects cache field labels, mode descriptions and explicit units into version history', async () => {
  vi.mocked(listMetadataVersions).mockResolvedValue({ items: [{ id: '101', identity: { scope: 'APP', resourceType: 'CACHE_POLICY', resourceKey: 'content' },
    versionNo: '1', operation: 'CREATE', current: true, canRestore: false, changedAt: '2026-09-27', changedBy: '7', entryAppId: '2', entryTenantId: '9',
    snapshot: { schemaVersion: 1, canonicalJson: '{"mode":"LOCAL","localTtlMs":10000,"redisTtlMs":30000,"negativeTtlMs":0,"maximumEntries":100,"maximumWeightBytes":1048576,"maximumEntryBytes":1024,"allowSourceFallback":true}' , digest: 'a'.repeat(64) } }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '版本历史' }));
  const content = await screen.findByRole('region', { name: '版本内容' });
  expect(content).toHaveTextContent('缓存模式');
  expect(content).toHaveTextContent('本地缓存（LOCAL）');
  expect(content).toHaveTextContent('10 秒');
  expect(content).toHaveTextContent('100 条');
  expect(content).toHaveTextContent('1,048,576 字节');
  expect(content).toHaveTextContent('Redis 故障时允许回源');
  expect(content).toHaveTextContent('允许');
  fireEvent.click(screen.getByRole('button', { name: '关闭' }));
  await waitFor(() => expect(screen.getByRole('button', { name: '版本历史' })).toHaveFocus());
});

it('recreates a deleted policy using the retained publication version', async () => {
  vi.mocked(listCachePolicyPublications).mockResolvedValue([{ sceneCode: 'content', versionNo: '8', publishedRevisionId: '99' }]);
  vi.mocked(saveCachePolicy).mockResolvedValue({ ...saved, configurationStatus: 'DRAFT' });
  render(<CachePoliciesManager />);
  fireEvent.click(await screen.findByRole('button', { name: '配置' }));
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(saveCachePolicy).toHaveBeenCalledWith('APP', 'content', expect.any(Object), '8'));
  const editor = within(screen.getByRole('dialog'));
  expect(await editor.findByRole('status')).toHaveTextContent('草稿已保存，发布后生效');
  await waitFor(() => expect(editor.getByRole('button', { name: '保存草稿' })).toHaveFocus());
});

it('refuses to edit old content using a concurrently advanced publication token', async () => {
  vi.mocked(listCachePolicies).mockResolvedValue([row]);
  vi.mocked(listCachePolicyPublications).mockResolvedValue([{ sceneCode: 'content', versionNo: '2', draftRevisionId: '102' }]);
  render(<CachePoliciesManager />);
  expect(await screen.findByText('缓存配置在加载期间发生变化，请刷新状态后再编辑')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '配置' }));
  expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
  expect(saveCachePolicy).not.toHaveBeenCalled();
});

it('refuses to overwrite a newly created draft missing from the content response', async () => {
  vi.mocked(listCachePolicyPublications).mockResolvedValue([{ sceneCode: 'content', versionNo: '1', draftRevisionId: '102' }]);
  render(<CachePoliciesManager />);
  expect(await screen.findByText('缓存配置在加载期间发生变化，请刷新状态后再编辑')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '配置' }));
  expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
  expect(saveCachePolicy).not.toHaveBeenCalled();
});

it('describes the owned runtime content and separates the policy bootstrap cache', async () => {
  render(<CachePoliciesManager />);
  expect(await screen.findByText('工作流模板正文')).toBeInTheDocument();
  expect(screen.getByText('WORKFLOW_TEMPLATE')).toBeInTheDocument();
  expect(screen.getByText('策略配置缓存（CACHE_POLICY）')).toBeInTheDocument();
  expect(screen.getByText(/由服务启动配置控制刷新频率/)).toBeInTheDocument();
  expect(screen.getAllByRole('button', { name: '配置' })).toHaveLength(1);
  fireEvent.click(screen.getByRole('button', { name: '配置' }));
  expect(screen.getByRole('dialog')).toHaveTextContent('工作流模板正文');
  expect(screen.getByText(/每次读取仍检查当前状态和精确版本/)).toBeInTheDocument();
});
