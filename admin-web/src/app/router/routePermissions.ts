import { adminMenuItems, menuPermissionRequirement } from '../../features/menu/adminMenu';
import { platformMenuItems } from '../../features/menu/platformMenu';
import type { PermissionRequirement } from '../../features/permissions/permissionTypes';
import {
  getPlatformRoutePermission,
  platformRoutePermissionMap
} from '@saasforge/platform-console';

const allMenuItems = [...adminMenuItems, ...platformMenuItems];

const menuRoutePermissions = allMenuItems.reduce<Record<string, PermissionRequirement>>((routes, item) => {
  return {
    ...routes,
    [item.path]: menuPermissionRequirement(item)
  };
}, {});

export const routePermissionMap: Record<string, PermissionRequirement> = {
  ...menuRoutePermissions,
  ...platformRoutePermissionMap,
  '/': { permissions: ['bi:dashboard:view'], mode: 'all' },
  '/dashboard': { permissions: ['bi:dashboard:view'], mode: 'all' }
};

export function getRoutePermission(path: string) {
  if (routePermissionMap[path]) {
    return routePermissionMap[path];
  }
  const dynamicPermission = getPlatformRoutePermission(path) ?? dynamicRoutePermission(path);
  if (dynamicPermission) {
    return dynamicPermission;
  }
  return { permissions: [], mode: 'all' as const };
}

function dynamicRoutePermission(path: string): PermissionRequirement | undefined {
  if (/^\/dashboard\/[^/]+$/.test(path)) {
    return { permissions: ['bi:dashboard:view'], mode: 'all' };
  }
  return undefined;
}
