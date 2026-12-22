import { Alert } from 'antd';
import { useAuth } from '../../features/auth/AuthProvider';
import { usePermission } from '../../features/permissions/usePermission';
import { DataRetentionWorkbench } from '../../features/data-retention/DataRetentionWorkbench';

export function DataRetentionPage() {
  const auth = useAuth();
  const canRead = usePermission(['maintenance:data-retention:read']);
  const canExecute = usePermission(['maintenance:data-retention:execute']);
  const canHold = usePermission(['maintenance:data-retention:hold']);
  const canReadJobs = usePermission(['async-task:job:read']);
  const tenant = auth.me?.tenant;
  if (auth.isInitializing || auth.isSwitchingTenant) return <Alert type="info" message="正在切换可信会话上下文" />;
  if (!canRead) return <Alert type="warning" message="没有数据保留读取权限" />;
  if (!tenant || !/^[1-9]\d*$/.test(tenant.tenantId)) return <Alert type="error" message="当前可信租户上下文不可用，请重新登录" />;
  return <DataRetentionWorkbench key={`${auth.sessionVersion}:${auth.me?.app?.appId}:${tenant.tenantId}:${canExecute}:${canHold}`} tenantId={tenant.tenantId} tenantName={tenant.tenantName ?? tenant.tenantCode} canExecute={canExecute} canHold={canHold} canReadJobs={canReadJobs} />;
}
