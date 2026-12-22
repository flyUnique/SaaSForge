import type { PlatformConsoleAuthState } from '../../types';
import { hasAllDataScopes } from './dataScopeUtils';
import { hasPermission } from './permissionUtils';

function canAccessAgentResource(auth: PlatformConsoleAuthState, resource: string, action: string) {
  const { me, rolesSet, permissionsSet } = auth;
  return auth.isAuthenticated && !auth.isSwitchingTenant && me?.tenant.tenantType === 'ADMIN'
    && me.principal.principalType === 'SYS_USER' && me.authMethod === 'BEARER'
    && hasPermission({ permissions: [`${resource}:${action}`] }, permissionsSet, rolesSet)
    && hasAllDataScopes([resource], me.dataScopes, rolesSet);
}

/** Shared read boundary for the management catalogs, including embedded pickers. */
export function canReadAgentResource(auth: PlatformConsoleAuthState, resource: string) {
  return canAccessAgentResource(auth, resource, 'read');
}

export function agentRuntimeAccess(auth: PlatformConsoleAuthState) {
  const canReadRun = canReadAgentResource(auth, 'agent:run');
  const canReadApproval = canReadAgentResource(auth, 'agent:approval');
  return {
    canReadRun,
    canReadApproval,
    canRun: canAccessAgentResource(auth, 'agent:thread', 'run'),
    canCancel: canReadRun && canAccessAgentResource(auth, 'agent:run', 'cancel'),
    canDecide: canReadApproval && canAccessAgentResource(auth, 'agent:approval', 'decide')
  };
}
