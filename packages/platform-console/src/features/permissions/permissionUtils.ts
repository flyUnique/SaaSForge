import type { PermissionRequirement } from './permissionTypes';

export function hasPermission(
  requirement: PermissionRequirement | undefined,
  permissions: Set<string>,
  roles: Set<string>
) {
  if (roles.has('SUPER_ADMIN')) {
    return true;
  }

  const requiredPermissions = requirement?.permissions ?? [];
  if (requiredPermissions.length === 0) {
    return true;
  }

  const mode = requirement?.mode ?? 'any';
  if (mode === 'all') {
    return requiredPermissions.every((permission) => hasPermissionCode(permission, permissions));
  }

  return requiredPermissions.some((permission) => hasPermissionCode(permission, permissions));
}

export function hasPermissionCode(requiredPermission: string, permissions: Set<string>) {
  if (permissions.has(requiredPermission)) {
    return true;
  }

  const wildcardPermission = toResourceWildcardPermission(requiredPermission);
  return wildcardPermission ? permissions.has(wildcardPermission) : false;
}

export function hasPermissionUnderPrefix(prefix: string, permissions: Set<string>, roles: Set<string>) {
  if (roles.has('SUPER_ADMIN')) {
    return true;
  }
  return Array.from(permissions).some((permission) => permission.startsWith(prefix));
}

export function toResourceWildcardPermission(permissionCode: string) {
  const segments = permissionCode.split(':');
  if (segments.length < 3 || segments[segments.length - 1] === '*') {
    return undefined;
  }
  return `${segments.slice(0, -1).join(':')}:*`;
}

export function groupPermissionCodes(permissionCodes: string[]) {
  return permissionCodes.reduce<Record<string, string[]>>((groups, permissionCode) => {
    const [moduleCode = 'other'] = permissionCode.split(':');
    return {
      ...groups,
      [moduleCode]: [...(groups[moduleCode] ?? []), permissionCode]
    };
  }, {});
}
