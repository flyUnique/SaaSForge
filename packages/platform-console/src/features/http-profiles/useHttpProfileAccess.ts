import { useAuth } from '../auth/AuthProvider';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { usePermission } from '../permissions/usePermission';

export const HTTP_PROFILE_REQUIREMENT = '选择 HTTP 端点需要全部端点的数据范围，以及端点读取、维护和受控凭据使用权限。';

export function useHttpProfileAccess() {
  const { me, sessionVersion, isSwitchingTenant, rolesSet } = useAuth();
  const read = usePermission(['http-client:profile:read']);
  const write = usePermission(['http-client:profile:write']);
  const canUseMaterial = usePermission(['credential:material:use']);
  const canPrivate = usePermission(['http-client:profile:private-network']);
  const canRead = read && !isSwitchingTenant && !!me && hasAllDataScopes(['http-client:profile'], me.dataScopes, rolesSet);
  const canWrite = canRead && write;
  const canBind = !isSwitchingTenant && !!me && write && canUseMaterial;
  const identity = JSON.stringify([
    sessionVersion, me?.app.appId, me?.tenant.tenantId, me?.principal.principalId,
    canRead, canWrite, canUseMaterial, canPrivate
  ]);
  return { identity, canRead, canWrite, canUseMaterial, canPrivate, canBind, canSelectInWorkflow: canRead && canBind };
}
