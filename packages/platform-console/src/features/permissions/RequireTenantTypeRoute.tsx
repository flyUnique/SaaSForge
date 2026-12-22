import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';

import type { TenantContext } from '../../shared/api/authTypes';
import { RequireAuthRoute } from './RequireAuthRoute';
import { useAuth } from '../auth/AuthProvider';

type RequireTenantTypeRouteProps = {
  allowedTenantTypes: TenantContext['tenantType'][];
  children: ReactNode;
};

export function RequireTenantTypeRoute({
  allowedTenantTypes,
  children
}: RequireTenantTypeRouteProps) {
  return (
    <RequireAuthRoute>
      <TenantTypeCheck allowedTenantTypes={allowedTenantTypes}>
        {children}
      </TenantTypeCheck>
    </RequireAuthRoute>
  );
}

function TenantTypeCheck({
  allowedTenantTypes,
  children
}: RequireTenantTypeRouteProps) {
  const { me } = useAuth();
  const tenantType = me?.tenant.tenantType;

  if (!tenantType || !allowedTenantTypes.includes(tenantType)) {
    return <Navigate to="/forbidden" replace />;
  }

  return <>{children}</>;
}
