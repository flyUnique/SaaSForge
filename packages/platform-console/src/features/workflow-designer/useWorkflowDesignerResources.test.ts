import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { useWorkflowDesignerResources } from './useWorkflowDesignerResources';

const api = vi.hoisted(() => ({
  getAgentDefinition: vi.fn(), listAgentDefinitions: vi.fn(), listAgentCapabilities: vi.fn()
}));
const auth = vi.hoisted(() => ({
  isAuthenticated: true, isSwitchingTenant: false, rolesSet: new Set<string>(), permissionsSet: new Set<string>(),
  me: { principal: { principalType: 'SYS_USER', principalId: '1' }, authMethod: 'BEARER',
    tenant: { tenantType: 'ADMIN', tenantId: '1' }, app: { appId: '1' },
    dataScopes: [{ resourceCode: 'agent:definition', scopeType: 'ALL' }, { resourceCode: 'agent:capability', scopeType: 'ALL' }] }
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => auth }));
vi.mock('../../shared/api/agentApi', () => api);
vi.mock('../../shared/api/workflowDesignerCatalogApi', () => ({ getWorkflowDesignerCatalog: async () => ({}) }));

function useCatalog() {
  return useWorkflowDesignerResources({ metadataScope: 'TENANT', loadGeneration: 1,
    selectedAgentDefinitionId: '13', sessionVersion: 'session' });
}

beforeEach(() => {
  vi.resetAllMocks();
  auth.permissionsSet = new Set(['agent:definition:read', 'agent:capability:read']);
  auth.me.tenant.tenantType = 'ADMIN';
  auth.me.dataScopes.forEach(scope => { scope.scopeType = 'ALL'; });
  api.listAgentDefinitions.mockResolvedValue({ items: [{ definitionId: '13' }] });
  api.getAgentDefinition.mockResolvedValue({ releases: [{ releaseId: '14' }] });
  api.listAgentCapabilities.mockResolvedValue({ items: [{ capabilityId: '15' }] });
});
afterEach(cleanup);

it.each(['no permissions', 'other tenant type', 'narrow scopes'])('does not request restricted catalogs with %s, even on retry', async reason => {
  if (reason === 'no permissions') auth.permissionsSet.clear();
  if (reason === 'other tenant type') auth.me.tenant.tenantType = 'BUSINESS';
  if (reason === 'narrow scopes') auth.me.dataScopes.forEach(scope => { scope.scopeType = 'SELF'; });
  const { result } = renderHook(useCatalog);
  await act(async () => {
    await result.current.loadAgentDefinitions();
    await result.current.loadAgentCapabilities('TENANT');
    await result.current.loadAgentReleases('13');
  });
  expect(api.listAgentDefinitions).not.toHaveBeenCalled();
  expect(api.listAgentCapabilities).not.toHaveBeenCalled();
  expect(api.getAgentDefinition).not.toHaveBeenCalled();
  expect(result.current.agentDefinitions.failureKind).toBe('permission');
  expect(result.current.designerCatalog.status).toBe('ready');
});

it('drops stale releases and removes only the revoked catalog when access changes during a request', async () => {
  let finish!: (response: unknown) => void;
  api.getAgentDefinition.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
  const { result, rerender } = renderHook(useCatalog);
  await waitFor(() => expect(result.current.agentDefinitions.status).toBe('ready'));
  expect(result.current.inspectorCatalog.agentCapabilities).toHaveLength(2);
  auth.permissionsSet.delete('agent:definition:read');
  rerender();
  await act(async () => finish({ releases: [{ releaseId: 'stale' }] }));
  expect(result.current.inspectorCatalog.agentReleasesByDefinitionId).toEqual({});
  expect(result.current.inspectorCatalog.agentDefinitions).toEqual([]);
  expect(result.current.inspectorCatalog.agentCapabilities).toHaveLength(2);
  expect(api.listAgentCapabilities).toHaveBeenCalledTimes(2);
  auth.permissionsSet.add('agent:definition:read');
  auth.permissionsSet.delete('agent:capability:read');
  rerender();
  await waitFor(() => expect(result.current.inspectorCatalog.agentReleasesByDefinitionId['13']).toEqual([{ releaseId: '14' }]));
  expect(result.current.inspectorCatalog.agentCapabilities).toEqual([]);
  expect(api.listAgentCapabilities).toHaveBeenCalledTimes(2);
});

it('removes cached release data after the server denies a definition refresh', async () => {
  const { result } = renderHook(useCatalog);
  await waitFor(() => expect(result.current.agentReleases['13']?.status).toBe('ready'));
  api.listAgentDefinitions.mockRejectedValueOnce(new ApiError('permission', 'forbidden', 403, 'AUTH_FORBIDDEN'));
  await act(async () => result.current.loadAgentDefinitions());
  expect(result.current.inspectorCatalog.agentDefinitions).toEqual([]);
  expect(result.current.inspectorCatalog.agentReleasesByDefinitionId).toEqual({});
  expect(api.getAgentDefinition).toHaveBeenCalledTimes(1);
});
