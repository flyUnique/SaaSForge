import { useAuth } from '../../features/auth/AuthProvider';
import { ImWorkbench } from '../../features/im-console/ImWorkbench';
import { usePermission } from '../../features/permissions/usePermission';

export function ImConsolePage() {
  const { me, sessionVersion, permissionsSet, rolesSet } = useAuth();
  const canCancel = usePermission(['im:message:cancel']);
  const canReadActions = usePermission(['im:action:read', 'agent:approval:read'], 'all');
  const canManageDelivery = usePermission(['im:delivery:manage']);
  if (!me) return null;
  const scopeKey = JSON.stringify([sessionVersion, me.app?.appId, me.tenant.tenantId, me.principal.principalType, me.principal.principalId, me.authMethod,
    me.dataScopes, [...permissionsSet].sort(), [...rolesSet].sort(), me.primaryOrgId, [...me.orgIds].sort(), [...me.positionIds].sort()]);
  return <ImWorkbench key={scopeKey} userId={me.principal.principalId} canCancel={canCancel} canReadActions={canReadActions} canManageDelivery={canManageDelivery} />;
}
