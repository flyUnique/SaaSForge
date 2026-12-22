import { AiModelCatalog } from '../../features/ai/AiModelCatalog';
import { useAuth } from '../../features/auth/AuthProvider';
import { usePermissionRequirement } from '../../features/permissions/usePermission';

export function AiModelsPage() {
  const auth = useAuth();
  const isAdmin = auth.me?.tenant.tenantType === 'ADMIN';
  const canWrite = usePermissionRequirement({ permissions: ['ai:model:write'] });
  const canDisable = usePermissionRequirement({ permissions: ['ai:model:disable'] });
  return <AiModelCatalog key={`${auth.sessionVersion}:${auth.me?.app.appId}:${auth.me?.tenant.tenantId}`}
    isAdmin={isAdmin} canWrite={isAdmin && canWrite} canDisable={isAdmin && canDisable}
    canSync={isAdmin && canWrite && auth.rolesSet.has('SUPER_ADMIN')} />;
}
