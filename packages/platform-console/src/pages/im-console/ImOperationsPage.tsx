import { useAuth } from '../../features/auth/AuthProvider';
import { usePermission } from '../../features/permissions/usePermission';
import { ImWorkbench } from '../../features/im-console/ImWorkbench';
import { hasAllDataScopes } from '../../features/permissions/dataScopeUtils';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { Alert } from 'antd';

export function ImOperationsPage() {
  const { me, sessionVersion, permissionsSet, rolesSet } = useAuth();
  const canRead = usePermission(['im:conversation:read', 'im:diagnostic:read'], 'all');
  if (!me?.app?.appId || !canRead || !hasAllDataScopes(['im'], me.dataScopes, rolesSet)) {
    return <ConsolePageHeader
      title="会话运营"
      status={<Alert type="warning" showIcon message="当前没有会话运营权限或 IM ALL 数据范围" />}
    />;
  }
  return <ImWorkbench key={`${sessionVersion}:${me.app.appId}:${me.tenant.tenantId}:${JSON.stringify([me.dataScopes,[...permissionsSet].sort(),[...rolesSet].sort()])}`} userId={me.principal.principalId} operationsOnly />;
}
