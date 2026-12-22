import type { AgentMetadataScope } from '../../entities/agent/types';
import type { PlatformConsoleAuthState } from '../../types';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';

/** Apply the scope constraints in addition to the specific manage or publish permission. */
export function canWriteSkillScope({ me, rolesSet, isAuthenticated }: PlatformConsoleAuthState, scope: AgentMetadataScope) {
  return isAuthenticated && me?.tenant.tenantType === 'ADMIN' && me.authMethod === 'BEARER'
    && me.principal.principalType === 'SYS_USER'
    && hasAllDataScopes(['agent:skill'], me.dataScopes, rolesSet)
    && (scope === 'TENANT' || (scope === 'APP' && rolesSet.has('SUPER_ADMIN')));
}
