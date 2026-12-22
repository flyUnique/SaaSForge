import { lifecycleActions, supportsAction } from '../../../entities/agent/lifecycleTypes';
import type { LifecycleAction } from '../../../entities/agent/lifecycleTypes';
import { directoryKinds } from '../../../entities/agent/directoryTypes';
import type { DirectoryAction, DirectoryKind, DirectoryTarget } from '../../../entities/agent/directoryTypes';
import type { PlatformConsoleAuthState } from '../../../types';
import { canReadAgentResource } from '../../permissions/agentResourceAccess';
import { hasAllDataScopes } from '../../permissions/dataScopeUtils';
import { hasPermission } from '../../permissions/permissionUtils';

export const directoryNames = {
  DEFINITION: 'Agent 定义', ALIAS: 'Agent 别名', SKILL: 'Skill 目录', CAPABILITY: '能力目录', MCP: 'MCP 连接'
};
export const scopeNames = { APP: '应用共享', TENANT: '当前租户' };
export const actionNames = { DISABLE: '停用', ENABLE: '启用' };
const resources = {
  DEFINITION: 'agent:definition', ALIAS: 'agent:definition', SKILL: 'agent:skill',
  CAPABILITY: 'agent:capability', MCP: 'agent:mcp'
};

export function directoryAccess(auth: PlatformConsoleAuthState) {
  const { me, rolesSet, permissionsSet } = auth;
  const has = (kind: DirectoryKind, action: string) =>
    hasPermission({ permissions: [`${resources[kind]}:${action}`] }, permissionsSet, rolesSet);
  const kinds = directoryKinds.filter(kind => canReadAgentResource(auth, resources[kind]));
  const shared = rolesSet.has('SUPER_ADMIN');
  function canChange({ resourceType, metadataScope }: Omit<DirectoryTarget, 'resourceId'>, action: DirectoryAction) {
    return kinds.includes(resourceType) && (metadataScope === 'TENANT' || (shared && resourceType !== 'MCP'))
      && has(resourceType, action.toLowerCase());
  }
  function canAct({ resourceType, metadataScope }: Omit<DirectoryTarget, 'resourceId'>, action: LifecycleAction) {
    const permission = { RETIRE: 'publish', SECURITY_RETIRE: 'security-retire', ABANDON: 'manage', DELETE: 'delete', UNBIND: 'unbind' };
    return kinds.includes(resourceType) && supportsAction(resourceType, action)
      && (metadataScope === 'TENANT' || (shared && resourceType !== 'MCP')) && has(resourceType, permission[action]);
  }
  const runVisibility = me && hasAllDataScopes(['agent:run'], me.dataScopes, rolesSet)
    && hasPermission({ permissions: ['agent:run:read'] }, permissionsSet, rolesSet);
  const identity = JSON.stringify([auth.sessionVersion, me?.app.appId, me?.tenant.tenantId, me?.principal.principalId, shared, runVisibility,
    ['agent:approval', 'agent:policy', 'metadata-release:installation'].map(resource => canReadAgentResource(auth, resource)),
    kinds.map(kind => [kind, has(kind, 'enable'), has(kind, 'disable'),
      ...lifecycleActions.map(action => canAct({ resourceType: kind, metadataScope: 'TENANT' }, action))])]);
  return { identity, kinds, canChange, canAct, shared };
}
