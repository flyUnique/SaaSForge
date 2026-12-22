import { useAuth } from '../auth/AuthProvider';
import { hasPermission } from './permissionUtils';
import type { PermissionMode, PermissionRequirement } from './permissionTypes';

export function usePermission(permissions?: string[], mode: PermissionMode = 'any') {
  const { permissionsSet, rolesSet, isAuthenticated } = useAuth();
  if (!isAuthenticated) {
    return false;
  }

  return hasPermission({ permissions, mode }, permissionsSet, rolesSet);
}

export function usePermissionRequirement(requirement?: PermissionRequirement) {
  const { permissionsSet, rolesSet, isAuthenticated } = useAuth();
  if (!isAuthenticated) {
    return false;
  }

  return hasPermission(requirement, permissionsSet, rolesSet);
}
