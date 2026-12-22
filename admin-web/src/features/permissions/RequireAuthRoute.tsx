import { Alert, Button, Space, Spin } from 'antd';
import { useLayoutEffect, useState, type ReactNode } from 'react';
import { createPath, Navigate, useLocation } from 'react-router-dom';

import { useAuth } from '../auth/AuthProvider';
import { resolveTenantSwitchLandingPath } from '../auth/tenantSwitchLanding';

type RequireAuthRouteProps = {
  children: ReactNode;
};

export function RequireAuthRoute({ children }: RequireAuthRouteProps) {
  const { me, isAuthenticated, isInitializing, isSwitchingTenant, recoveryFailure, retryRecovery, logout } = useAuth();
  const location = useLocation();
  const path = createPath(location);
  const [openedTenant, setOpenedTenant] = useState(me?.tenant.tenantId);
  const readyTenant = isAuthenticated && !isInitializing && !isSwitchingTenant && !recoveryFailure
    ? me?.tenant.tenantId : undefined;

  // Another tab can change tenants without reloading this router. Resolve before mounting a detail.
  const target = me && readyTenant && openedTenant && readyTenant !== openedTenant
    ? resolveTenantSwitchLandingPath(path, me) : path;
  const redirect = target !== path;
  useLayoutEffect(() => {
    if (readyTenant && !redirect) setOpenedTenant(readyTenant);
  }, [readyTenant, redirect]);

  if (isInitializing || isSwitchingTenant) {
    return <Spin fullscreen tip="正在恢复登录态" />;
  }

  if (recoveryFailure) {
    return <main style={{ maxWidth: 560, margin: '12vh auto', padding: 16 }}>
      <Alert type="error" showIcon
        message={recoveryFailure === 'permission' ? '当前账号无权访问，请联系管理员。' : '暂时无法验证身份，请检查网络后重试。'}
        description={<Space wrap>
          <Button type="primary" onClick={retryRecovery}>重试验证</Button>
          <Button onClick={logout}>重新登录</Button>
        </Space>}
      />
    </main>;
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: path }} />;
  }

  if (redirect) return <Navigate to={target} replace />;
  return <>{children}</>;
}
