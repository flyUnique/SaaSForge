import type { CredentialRecordScope } from '../../entities/credential/types';
import { credentialPermissions } from '../../iam/consoleMenuCatalog';
import { useAuth } from '../auth/AuthProvider';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { usePermission } from '../permissions/usePermission';

const resources: Record<CredentialRecordScope, string> = {
  tenant: 'credential:record', app: 'credential:app-record', platform: 'credential:platform-record'
};

export function useCredentialSelectionAccess(scope: CredentialRecordScope) {
  const { sessionVersion, me, rolesSet, isSwitchingTenant } = useAuth();
  const permissions = credentialPermissions(scope);
  const read = usePermission([permissions.read]);
  const bind = usePermission([permissions.bind, permissions.use], 'all');
  const ownerAllowed = scope === 'tenant' || (me?.tenant.tenantType === 'ADMIN'
    && (scope === 'app' || rolesSet.has('SUPER_ADMIN')));
  const canRead = !isSwitchingTenant && !!me && ownerAllowed && read
    && hasAllDataScopes([resources[scope]], me.dataScopes, rolesSet);
  const identity = JSON.stringify([sessionVersion, me?.app.appId, me?.tenant.tenantId, me?.principal.principalId, scope]);
  return { canRead, canSelect: canRead && bind, identity };
}
