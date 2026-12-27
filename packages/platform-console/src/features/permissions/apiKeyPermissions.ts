import type { IamPermission } from '../../shared/api/iamApi';

export function normalizePermissionCodes(values?: string[]) {
  const unique = new Set<string>();
  for (const value of values ?? []) {
    const permissionCode = value.trim();
    if (permissionCode) {
      unique.add(permissionCode);
    }
  }
  return [...unique];
}

export function selectAllowedPermissionCodes(values: string[] | undefined, allowedPermissionCodes: string[]) {
  return normalizePermissionCodes(values)
    .filter((permissionCode) => allowedPermissionCodes.some((allowedCode) => permissionCodeMatches(allowedCode, permissionCode)));
}

export function permissionCodeMatches(grantedPermissionCode: string, requiredPermissionCode: string) {
  if (grantedPermissionCode === '*' || grantedPermissionCode === requiredPermissionCode) {
    return true;
  }
  if (!grantedPermissionCode.endsWith(':*')) {
    return false;
  }
  return requiredPermissionCode.startsWith(grantedPermissionCode.slice(0, -1));
}

export function isApiKeyEnabledPermission(permission: IamPermission) {
  return permission.status === 'ACTIVE'
    && permission.permissionType === 'API'
    && permission.apiKeyEnabled === true
    && permission.apiKeyRiskLevel !== 'FORBIDDEN';
}
