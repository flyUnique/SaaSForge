import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, fireEvent, screen, waitFor} from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import { BiDataExchangePage } from '../../pages/bi-data-exchange/BiDataExchangePage';
import { DefinitionsPanel, CapabilitiesPanel, SkillsMcpPanel } from '../agent-console/AgentManagementPanels';
import { MetadataVersionsAction } from './MetadataVersionsAction';
import { nativeMetadataPresentations, nativeMetadataReadPermissions } from './nativeMetadataPresentation';
import * as exchange from '../../shared/api/dataExchangeApi';
import { platformRoutePermissionMap } from '../../routePermissions';

function auth(permissions: string[], tenantId = '9', sessionVersion = 'one'): PlatformConsoleAuthState {
  return { me: { app: { appId: '2', appCode: 'test', appName: 'Test', appVersion: '0' }, tenant: { tenantId, tenantType: 'ADMIN', tenantCode: 'test', tenantName: 'Test', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const } as PlatformConsoleAuthState['me'],
    sessionVersion, permissionsSet: new Set(permissions), rolesSet: new Set(), isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
    availableTenants: [], logout: vi.fn(), loadAvailableTenants: vi.fn(), switchTenant: vi.fn(), refreshMe: vi.fn() };
}
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
const page = (items: unknown[]) => ({ items, total: String(items.length), pageNo: 1, pageSize: 20, totalPages: items.length ? '1' : '0', hasNext: false });
const native = (type: string, key: string, scope: 'APP' | 'TENANT' = 'TENANT') => ({ id: '9007199254740997', identity: { resourceType: type, resourceKey: key, scope, appId: '2', ...(scope === 'TENANT' ? { tenantId: '9' } : {}) }, versionNo: '1', current: true, canRestore: false, changedAt: null, changedBy: null, snapshot: { schemaVersion: 1, canonicalJson: '{"description":"精确范围配置"}', digest: 'a'.repeat(64) } });
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

it('opens the actual template catalog with template-only permissions, without unrelated source/query/config calls', async () => {
  const sources = vi.spyOn(exchange, 'listExchangeDataSources');
  const queries = vi.spyOn(exchange, 'listExchangeQueries');
  const managed = vi.spyOn(exchange, 'listExchangeQueriesForManagement');
  const refs = vi.spyOn(exchange, 'listDataSourceConfigRefs');
  const fetcher = vi.fn(async (url: string) => {
    if (url.startsWith('/api/v1/data-exchange/templates?')) return reply(page([{ id: '9007199254740993', templateCode: 'batch_import', direction: 'IMPORT', metadataScope: 'TENANT', tenantId: '9', enabled: true }]));
    if (url.includes('/metadata-changes/EXCHANGE_TEMPLATE/9007199254740993/versions?')) return reply(page([native('EXCHANGE_TEMPLATE', '9007199254740993')]));
    throw new Error(`Unexpected request ${url}`);
  });
  vi.stubGlobal('fetch', fetcher);
  render(<PlatformConsoleAuthProvider auth={auth(['data-exchange:template:read'])}><BiDataExchangePage /></PlatformConsoleAuthProvider>);
  expect(await screen.findByText('batch_import')).toBeInTheDocument();
  expect(screen.queryByRole('tab', { name: '数据源管理' })).not.toBeInTheDocument();
  expect(screen.queryByRole('tab', { name: '查询指标管理' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '版本历史' }));
  expect(await screen.findByText('租户范围 · 导入导出模板')).toBeInTheDocument();
  expect(screen.getByText('精确范围配置')).toBeInTheDocument();
  expect(sources).not.toHaveBeenCalled(); expect(queries).not.toHaveBeenCalled(); expect(managed).not.toHaveBeenCalled(); expect(refs).not.toHaveBeenCalled();
  expect(fetcher.mock.calls.every(([url]) => !/[?&](appId|tenantId)=/.test(url))).toBe(true);
  expect(JSON.stringify(platformRoutePermissionMap)).toContain('data-exchange:template:read');
});

it('mounts native Agent definition, capability, and Skill history using stable catalog identities while retaining domain actions', async () => {
  const fetcher = vi.fn(async (url: string) => {
    if (url.includes('/publication?')) return reply({ revisionId: '9007199254740997', contentRevision: '1', actions: [] });
    const match = /metadata-changes\/(\w+)\/(\w+)\/versions\?/.exec(url);
    if (!match) throw new Error('unexpected');
    return reply(page([native(match[1], match[2])]));
  });
  vi.stubGlobal('fetch', fetcher);
  const list = { items: [], loading: false, loadMore: vi.fn(), refresh: vi.fn(), error: undefined, cursor: undefined };
  const agent = { ...list, items: [{ definitionId: '9007199254740993', code: 'agent', name: 'Agent', metadataScope: 'TENANT', status: 'ACTIVE', studioAvailable: true, previewAvailable: true, lastReleaseNo: 1, versionNo: '1', createdAt: '2026-10-01', updatedAt: '2026-10-01' }] } as Parameters<typeof DefinitionsPanel>[0]['list'];
  const skill = { ...list, items: [{ definitionId: '9007199254740994', skillCode: 'skill', skillName: 'Skill', metadataScope: 'TENANT', status: 'ACTIVE', lastReleaseNo: 1, versionNo: '1', createdAt: '2026-10-01', updatedAt: '2026-10-01' }] } as Parameters<typeof SkillsMcpPanel>[0]['skills'];
  const capability = { ...list, items: [{ capabilityVersionId: '9007199254740995', capabilityCode: 'capability', metadataScope: 'TENANT', requiredPermissions: [], capabilityVersion: 1, executionTarget: 'LOCAL_TRUSTED', status: 'ACTIVE', dataClassification: 'PUBLIC', allowedPrincipalTypes: ['SYS_USER'], allowedAuthenticationMethods: ['BEARER'], audiences: [], riskLevel: 'READ_ONLY', minimumApprovalMode: 'NONE', idempotencyMode: 'IDEMPOTENT', timeoutMillis: '1000', maxInputBytes: '1000', maxOutputBytes: '1000' }] } as Parameters<typeof CapabilitiesPanel>[0]['list'];
  render(<PlatformConsoleAuthProvider auth={auth(['agent:definition:read', 'agent:skill:read', 'agent:capability:read'])}>
    <DefinitionsPanel list={agent} onOpen={vi.fn()} onStudio={vi.fn()} onCreate={vi.fn()} />
    <CapabilitiesPanel list={capability} models={list} metadataScope="TENANT" onScope={vi.fn()} />
    <SkillsMcpPanel skills={skill} mcp={list} onCreateSkill={vi.fn()} onSkill={vi.fn()} onEditMcp={vi.fn()} onDiscovery={vi.fn()} />
  </PlatformConsoleAuthProvider>);
  expect(screen.getByRole('button', { name: '版本与正文' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '打开工作室' })).toBeInTheDocument();
  for (const button of screen.getAllByRole('button', { name: '版本历史' })) {
    fireEvent.click(button);
    await screen.findByText('精确范围配置');
    fireEvent.click(screen.getByRole('button', { name: '关闭' }));
    await waitFor(() => expect(screen.queryByText('精确范围配置')).not.toBeInTheDocument());
  }
  expect(fetcher.mock.calls.filter(([url]) => !url.includes('/publication?')).map(([url]) => url.split('?')[0])).toEqual([
    '/api/v1/metadata-changes/AGENT_RELEASE/9007199254740993/versions',
    '/api/v1/metadata-changes/AGENT_CAPABILITY/capability/versions',
    '/api/v1/metadata-changes/AGENT_SKILL_RELEASE/9007199254740994/versions'
  ]);
});

it('denies history without native read permission and closes old content when the trusted session changes', async () => {
  let resolve!: (response: Response) => void;
  const pending = new Promise<Response>(done => { resolve = done; });
  const fetcher = vi.fn().mockReturnValue(pending); vi.stubGlobal('fetch', fetcher);
  const identity = { scope: 'TENANT' as const, resourceType: 'AI_PROMPT', resourceKey: 'shared_code' };
  const view = render(<PlatformConsoleAuthProvider auth={auth(['ai:use-case:write'])}><MetadataVersionsAction identity={identity} /></PlatformConsoleAuthProvider>);
  expect(screen.queryByRole('button', { name: '版本历史' })).not.toBeInTheDocument();
  view.rerender(<PlatformConsoleAuthProvider auth={auth(['ai:use-case:read'])}><MetadataVersionsAction identity={identity} /></PlatformConsoleAuthProvider>);
  fireEvent.click(screen.getByRole('button', { name: '版本历史' }));
  view.rerender(<PlatformConsoleAuthProvider auth={auth(['ai:use-case:read'], '10', 'two')}><MetadataVersionsAction identity={identity} /></PlatformConsoleAuthProvider>);
  await act(async () => resolve(reply(page([native('AI_PROMPT', 'shared_code')]))));
  expect(screen.queryByText('精确范围配置')).not.toBeInTheDocument();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});
it('provides Chinese resource and field presentation for every new native reader', () => {
  expect(Object.keys(nativeMetadataPresentations)).toHaveLength(23);
  for (const [type, presentation] of Object.entries(nativeMetadataPresentations)) {
    expect(nativeMetadataReadPermissions[type]).toBeTruthy();
    expect(presentation.resourceLabel).toMatch(/[\u4e00-\u9fff]/);
    expect(presentation.fields?.length).toBeGreaterThan(0);
  }
});

it('shows an absent exact workflow history without falling back to the other scope', async () => {
  const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: false, error: { code: 'METADATA_REVISION_NOT_FOUND', message: 'not found' } }), { status: 404 }));
  vi.stubGlobal('fetch', fetcher);
  render(<PlatformConsoleAuthProvider auth={auth(['workflow:template:edit'])}>
    <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'WORKFLOW_TEMPLATE', resourceKey: 'workflow' }} label="App共享历史" />
    <MetadataVersionsAction identity={{ scope: 'TENANT', resourceType: 'WORKFLOW_TEMPLATE', resourceKey: 'workflow' }} label="当前租户历史" />
  </PlatformConsoleAuthProvider>);
  fireEvent.click(screen.getByRole('button', { name: '当前租户历史' }));
  expect(await screen.findByText('当前范围未配置此资源的版本历史，不会切换到其他范围。')).toBeInTheDocument();
  expect(fetcher).toHaveBeenCalledTimes(1);
  expect(fetcher.mock.calls[0][0]).toContain('metadataScope=TENANT');
});
