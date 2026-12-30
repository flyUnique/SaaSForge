import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { MemoryRouter, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { CachePoliciesManager } from './CachePoliciesManager';

const api = vi.hoisted(() => ({
  listCacheScenes: vi.fn(),
  listCachePolicies: vi.fn(),
  listCachePolicyPublications: vi.fn(),
  getCacheRuntime: vi.fn()
}));
const auth = vi.hoisted(() => ({
  me: { app: { appId: '21' }, tenant: { tenantType: 'ADMIN', tenantId: '9' } },
  sessionVersion: 'local-session',
  rolesSet: new Set(['SUPER_ADMIN'])
}));
vi.mock('../../shared/api/cacheApi', () => api);
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => auth }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => true }));

function scene(displayName: string) {
  return { code: 'demo', displayName, defaultPolicy: { mode: 'LOCAL' } };
}

beforeEach(() => {
  auth.me.app.appId = '21';
  api.listCacheScenes.mockReset().mockResolvedValue([scene('当前场景')]);
  api.listCachePolicies.mockReset().mockResolvedValue([]);
  api.listCachePolicyPublications.mockReset().mockResolvedValue([]);
  api.getCacheRuntime.mockReset().mockResolvedValue({ clusterStatus: 'UNKNOWN', observedNodes: [] });
});

it('clears the previous scope on failure and retries just the current policy catalog', async () => {
  renderWithDesign(<CachePoliciesManager />);
  await screen.findByText('当前场景');
  api.listCachePolicies.mockRejectedValueOnce(new Error('unavailable'));
  api.listCacheScenes.mockResolvedValue([scene('全局场景')]);
  fireEvent.click(screen.getByText('全局策略'));

  const list = within(screen.getByRole('region', { name: '缓存策略列表' }));
  await list.findByText('缓存策略加载失败');
  expect(list.queryByText('当前场景')).toBeNull();
  expect(list.queryByText('暂无数据')).toBeNull();
  expect(list.queryByRole('button', { name: '配置' })).toBeNull();
  fireEvent.click(list.getByRole('button', { name: '重试' }));
  await list.findByText('全局场景');
  expect(api.listCachePolicies).toHaveBeenLastCalledWith('GLOBAL');
  expect(api.getCacheRuntime).toHaveBeenCalledTimes(2);
});

it('allows the node status to recover without discarding the successful policy list', async () => {
  api.getCacheRuntime.mockRejectedValueOnce(new Error('unavailable'));
  renderWithDesign(<CachePoliciesManager />);
  await screen.findByText('当前场景');
  const nodes = within(screen.getByRole('region', { name: '节点应用状态' }));
  await nodes.findByText('节点应用状态加载失败');
  expect(nodes.queryByText('暂无数据')).toBeNull();
  api.getCacheRuntime.mockResolvedValue({
    clusterStatus: 'UNKNOWN',
    observedNodes: [{ nodeId: 'test-node', status: 'APPLIED', appliedRevision: '22' }]
  });
  fireEvent.click(nodes.getByRole('button', { name: '重试' }));
  await nodes.findByText('test-node');
  expect(api.listCacheScenes).toHaveBeenCalledTimes(1);
  expect(screen.getByText('当前场景')).toBeVisible();
});

it('discards a late result and the global scope when the active app changes', async () => {
  let finish!: (rows: unknown[]) => void;
  const view = renderWithDesign(<CachePoliciesManager />);
  await screen.findByText('当前场景');
  api.listCacheScenes.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  fireEvent.click(screen.getByText('全局策略'));
  await waitFor(() => expect(api.listCachePolicies).toHaveBeenLastCalledWith('GLOBAL'));

  auth.me.app.appId = '22';
  api.listCacheScenes.mockResolvedValue([scene('新应用场景')]);
  view.rerender(<CachePoliciesManager />);
  expect(screen.queryByText('当前场景')).not.toBeInTheDocument();
  await screen.findByText('新应用场景');
  expect(api.listCachePolicies.mock.calls.map(([scope]) => scope)).toEqual(['APP', 'GLOBAL', 'APP']);
  await act(async () => finish([scene('失效范围')]));
  expect(screen.queryByText('失效范围')).not.toBeInTheDocument();
  expect(screen.getByText('新应用场景')).toBeVisible();
});

function CacheLayout() {
  return <Outlet context={useLocation()} />;
}

it.each([['ADMIN', 'GLOBAL'], ['ORGANIZATION', 'APP']])('scopes global release links to the current %s identity', async (tenantType, scope) => {
  auth.me.tenant.tenantType = tenantType;
  try {
    renderWithDesign(<MemoryRouter initialEntries={['/cache?metadataScope=GLOBAL']}>
      <Routes><Route element={<CacheLayout />}><Route path="/cache" element={<CachePoliciesManager />} /></Route></Routes>
    </MemoryRouter>);
    await screen.findByText('当前场景');
    expect(api.listCachePolicies.mock.calls.map(([value]) => value)).toEqual([scope]);
    expect(screen.getByRole('radio', { name: scope === 'GLOBAL' ? '全局策略' : '当前应用策略' })).toBeChecked();
    const globalScope = screen.getByRole('radio', { name: '全局策略' });
    if (scope === 'APP') expect(globalScope).toBeDisabled();
    else expect(globalScope).toBeEnabled();
  } finally {
    auth.me.tenant.tenantType = 'ADMIN';
  }
});
