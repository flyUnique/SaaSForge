const authState = vi.hoisted(() => ({ tenantType: 'ADMIN' }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: authState.tenantType }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { AgentDefinitionSummary } from '../../entities/agent/types';
import { CapabilitiesPanel, DefinitionsPanel } from './AgentManagementPanels';
import type { ConsoleList } from './useAgentConsoleData';

vi.mock('../permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));

vi.mock('../metadata-change/MetadataVersionsAction', () => ({ MetadataVersionsAction: ({ onPublished }: { onPublished?: () => void }) => <button onClick={onPublished}>完成原生发布</button> }));
afterEach(() => { cleanup(); authState.tenantType = 'ADMIN'; });

describe('DefinitionsPanel', () => {
  it('only offers Agent Studio when the backend reports it available', () => {
    const definitions: AgentDefinitionSummary[] = [
      definition('1', 'Studio enabled', true),
      definition('2', 'Studio disabled', false)
    ];
    const list: ConsoleList<AgentDefinitionSummary> = {
      items: definitions,
      loading: false,
      refresh: vi.fn(),
      loadMore: vi.fn()
    };

    render(
      <DefinitionsPanel
        list={list}
        onOpen={vi.fn()}
        onStudio={vi.fn()}
        onCreate={vi.fn()}
      />
    );

    fireEvent.click(screen.getAllByRole('button', { name: '完成原生发布' })[0]);
    expect(list.refresh).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole('button', { name: '打开工作室' })).toHaveLength(1);
    expect(screen.getByRole('row', { name: /Studio enabled/ })).toHaveTextContent('打开工作室');
    expect(screen.getByRole('row', { name: /Studio disabled/ })).not.toHaveTextContent('打开工作室');
  });
});

it('only exposes capability staging to an admin governance context', () => {
  const list = { items: [], loading: false, refresh: vi.fn(), loadMore: vi.fn() };
  const view = render(<CapabilitiesPanel list={list} models={list} metadataScope="APP" onScope={vi.fn()} />);
  expect(screen.getByRole('button', { name: '暂存能力版本' })).toBeInTheDocument();
  authState.tenantType = 'ORGANIZATION';
  view.rerender(<CapabilitiesPanel list={list} models={list} metadataScope="APP" onScope={vi.fn()} />);
  expect(screen.queryByRole('button', { name: '暂存能力版本' })).not.toBeInTheDocument();
});

function definition(definitionId: string, name: string, studioAvailable: boolean): AgentDefinitionSummary {
  return {
    definitionId,
    metadataScope: 'TENANT',
    code: `agent-${definitionId}`,
    name,
    status: 'ACTIVE',
    lastReleaseNo: 1,
    studioAvailable,
    previewAvailable: false,
    versionNo: '1',
    createdAt: '2026-09-17T00:00:00Z',
    updatedAt: '2026-09-17T00:00:00Z'
  };
}
