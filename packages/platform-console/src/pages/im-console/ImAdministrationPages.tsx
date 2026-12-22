import { useAuth } from '../../features/auth/AuthProvider';
import { ImBindingWorkbench } from '../../features/im-console/ImBindingWorkbench';
import { ImChannelWorkbench } from '../../features/im-console/ImChannelWorkbench';
import { useImCredentialAccess } from '../../features/im-console/useImProviderCredentialDraft';
import { usePermission } from '../../features/permissions/usePermission';

export function ImChannelsPage() {
  const { me, isSwitchingTenant } = useAuth();
  const canManageAgents = usePermission(['agent:definition:read', 'agent:definition:manage', 'agent:definition:publish'], 'all');
  const { identity, canRead, canBind } = useImCredentialAccess();
  return me && !isSwitchingTenant ? <ImChannelWorkbench key={identity} userId={me.principal.principalId}
    canManageAgents={me.tenant.tenantType === 'ADMIN' && canManageAgents}
    canReadCredentials={canRead} canBindCredentials={canBind} /> : null;
}

export function ImBindingsPage() {
  const { me, sessionVersion, isSwitchingTenant } = useAuth();
  return me && !isSwitchingTenant ? <ImBindingWorkbench
    key={JSON.stringify([sessionVersion, me.app.appId, me.tenant.tenantId, me.principal.principalId])}
    userId={me.principal.principalId} /> : null;
}
