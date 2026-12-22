import { Alert } from 'antd';
import { useAuth } from '../../features/auth/AuthProvider';
import { usePermission } from '../../features/permissions/usePermission';
import { IdentitySyncPanel } from '../../features/identity-sync/IdentitySyncPanel';
export function IdentitySyncPage() {
  const auth = useAuth();
  const canRead = usePermission(['iam:identity-sync:read']), canRun = usePermission(['iam:identity-sync:run']);
  const canBind = usePermission(['iam:identity-sync:bind']), canUnbind = usePermission(['iam:identity-sync:unbind']);
  if (auth.isInitializing || auth.isSwitchingTenant) return <Alert type="info" message="正在切换可信会话上下文" />;
  if (auth.me?.tenant.tenantType !== 'ADMIN' || !canRead) return <Alert type="warning" message="内部员工同步需要管理租户和读取权限" />;
  return <IdentitySyncPanel key={`${auth.sessionVersion}:${auth.me.app.appId}:${auth.me.tenant.tenantId}:${canRun}:${canBind}:${canUnbind}`} canRun={canRun} canBind={canBind} canUnbind={canUnbind} />;
}
