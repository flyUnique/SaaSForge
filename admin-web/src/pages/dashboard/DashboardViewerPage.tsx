import { Alert } from 'antd';
import { useParams } from 'react-router-dom';

import { DashboardViewer } from '@saasforge/platform-console';
import { useAuth } from '../../features/auth/AuthProvider';

export function DashboardViewerPage() {
  const { dashboardCode } = useParams();
  const { me, sessionVersion } = useAuth();
  const shareCacheScope = me && sessionVersion
    ? JSON.stringify([sessionVersion, me.app.appId, me.tenant.tenantId, me.principal.principalId])
    : undefined;

  if (!dashboardCode) {
    return <Alert type="error" showIcon message="缺少看板编码" />;
  }

  return <DashboardViewer dashboardCode={dashboardCode} enableShare shareCacheScope={shareCacheScope} />;
}
