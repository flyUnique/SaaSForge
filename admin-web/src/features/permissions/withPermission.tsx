import type { ComponentType } from 'react';

import { RequirePermissionRoute } from './RequirePermissionRoute';
import type { PermissionRequirement } from './permissionTypes';

export function withPermission<P extends object>(
  Component: ComponentType<P>,
  requirement: PermissionRequirement
) {
  return function PermissionWrappedPage(props: P) {
    return (
      <RequirePermissionRoute permissions={requirement.permissions} mode={requirement.mode}>
        <Component {...props} />
      </RequirePermissionRoute>
    );
  };
}
