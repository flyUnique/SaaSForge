import type { ReactNode } from 'react';
import { createPath, Navigate, useLocation } from 'react-router-dom';

import { useAuth } from '../auth/AuthProvider';
import { consoleRouteDenial, FORBIDDEN_PATH } from '../auth/tenantSwitchLanding';

export function RequireConsoleRoute({ children }: { children: ReactNode }) {
  const location = useLocation();
  const { me, permissionsSet, rolesSet } = useAuth();
  const denial = consoleRouteDenial(location.pathname, permissionsSet, rolesSet, me?.tenant.tenantType);
  if (denial && denial !== 'unknown') {
    return <Navigate to={FORBIDDEN_PATH} replace state={{ from: createPath(location), reason: denial }} />;
  }
  return <>{children}</>;
}
