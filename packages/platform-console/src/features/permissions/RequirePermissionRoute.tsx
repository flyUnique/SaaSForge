import { Navigate } from 'react-router-dom';
import type { ReactNode } from 'react';

import { RequireAuthRoute } from './RequireAuthRoute';
import { usePermissionRequirement } from './usePermission';
import type { PermissionMode } from './permissionTypes';

type RequirePermissionRouteProps = {
  permissions?: string[];
  mode?: PermissionMode;
  children: ReactNode;
};

export function RequirePermissionRoute({
  permissions,
  mode = 'any',
  children
}: RequirePermissionRouteProps) {
  return (
    <RequireAuthRoute>
      <PermissionCheck permissions={permissions} mode={mode}>
        {children}
      </PermissionCheck>
    </RequireAuthRoute>
  );
}

function PermissionCheck({
  permissions,
  mode,
  children
}: RequirePermissionRouteProps) {
  const allowed = usePermissionRequirement({ permissions, mode });

  if (!allowed) {
    return <Navigate to="/forbidden" replace />;
  }

  return <>{children}</>;
}
