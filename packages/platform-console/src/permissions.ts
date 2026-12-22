import type {
  PermissionRequirement,
  PlatformConsoleArea,
  PlatformConsoleMenuItem,
  PlatformTenantType
} from './types';
import { hasPermission as hasPlatformPermission } from './features/permissions/permissionUtils';
export {
  hasPermission as hasPlatformPermission,
  hasPermissionCode as hasPlatformPermissionCode,
  toResourceWildcardPermission
} from './features/permissions/permissionUtils';

const PLATFORM_CONFIG_TENANT_TYPE: PlatformTenantType = 'ADMIN';

export const metadataReleasePermissionCodes = {
  read: ['metadata-release:bundle:read', 'metadata-release:installation:read', 'metadata:version-route:read'],
  install: 'metadata-release:installation:install',
  activate: 'metadata:version-route:activate',
  pause: 'metadata:version-route:pause',
  rollback: 'metadata:version-route:rollback'
} as const;

export function platformMenuPermissionRequirement(item: PlatformConsoleMenuItem): PermissionRequirement {
  const childPermissionCodes = (item.workspaceAreas ?? item.children)?.flatMap((child) =>
    child.requiredPermissions ?? (child.permissionCode ? [child.permissionCode] : [])
  ) ?? [];
  return {
    permissions: item.requiredPermissions ?? [
      ...(item.permissionCode ? [item.permissionCode] : []),
      ...childPermissionCodes
    ],
    mode: item.permissionMode ?? 'any'
  };
}

export function filterPlatformMenuItemsByPermissions(
  items: PlatformConsoleMenuItem[],
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType,
  consoleArea?: PlatformConsoleArea
): PlatformConsoleMenuItem[] {
  return items.filter((item) => {
    if (!platformTenantTypeAllowed(item, tenantType, consoleArea)
        || item.requiredRoles?.some(role => !roles.has(role))) return false;
    return item.workspaceAreas
      ? filterPlatformMenuItemsByPermissions(item.workspaceAreas, permissions, roles, tenantType, consoleArea).length > 0
      : hasPlatformPermission(platformMenuPermissionRequirement(item), permissions, roles);
  });
}

export function platformTenantTypeAllowed(
  item: PlatformConsoleMenuItem | undefined,
  tenantType?: PlatformTenantType,
  consoleArea?: PlatformConsoleArea
) {
  if (!item) {
    return true;
  }
  const areas = platformMenuConsoleAreas(item);
  const candidateAreas = consoleArea ? areas.filter((area) => area === consoleArea) : areas;
  if (candidateAreas.length === 0) {
    return false;
  }
  return candidateAreas.some((area) => platformTenantTypeAllowedInArea(item, tenantType, area));
}

export function firstAllowedPlatformConsoleArea(
  item: PlatformConsoleMenuItem | undefined,
  tenantType?: PlatformTenantType
) {
  return item
    ? platformMenuConsoleAreas(item).find((area) => platformTenantTypeAllowed(item, tenantType, area))
    : undefined;
}

export function platformMenuConsoleAreas(item: PlatformConsoleMenuItem) {
  return item.consoleAreas?.length ? item.consoleAreas : [item.consoleArea];
}

function platformTenantTypeAllowedInArea(
  item: PlatformConsoleMenuItem,
  tenantType: PlatformTenantType | undefined,
  consoleArea: PlatformConsoleArea
) {
  if (item.allowedTenantTypes?.length) {
    return tenantType !== undefined && item.allowedTenantTypes.includes(tenantType);
  }
  if (consoleArea === 'PLATFORM_CONFIG') {
    return tenantType === PLATFORM_CONFIG_TENANT_TYPE;
  }
  return tenantType !== undefined && tenantType !== PLATFORM_CONFIG_TENANT_TYPE;
}
