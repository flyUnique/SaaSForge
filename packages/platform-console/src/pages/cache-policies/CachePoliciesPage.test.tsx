import { screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { CachePoliciesPage } from './CachePoliciesPage';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantType: 'INTERNAL' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const } }) }));
vi.mock('../../features/permissions/usePermission', () => ({ usePermission: () => true }));
vi.mock('../../shared/api/cacheApi', () => ({ listCacheScenes: async () => [{ code: 'content', allowedModes: ['OFF', 'LOCAL'], maximumTtlSeconds: 300,
  maximumEntries: 1000, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowNegative: false, redisAvailable: false, defaultPolicy: { mode: 'OFF', localTtlSeconds: 10, redisTtlSeconds: 30, negativeTtlSeconds: 0, maximumEntries: 1000, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowSourceFallback: true } }],
  listCachePolicies: async () => [], listCachePolicyPublications: async () => [], getCacheRuntime: async () => ({ clusterStatus: 'UNKNOWN', observedNodes: [] }) }));
it('limits GLOBAL maintenance and shows unknown cluster evidence honestly', async () => {
  render(<CachePoliciesPage />);
  expect(await screen.findByText('content')).toBeInTheDocument();
  expect(screen.getByRole('radio', { name: '全局策略' })).toBeDisabled();
  expect(screen.getByText(/其他节点状态未知/)).toBeInTheDocument();
  expect(screen.queryByText('全部节点已生效')).not.toBeInTheDocument();
});
