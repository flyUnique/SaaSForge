import { getPlatformConsoleRouteAccess, platformTenantSwitchPath } from '@saasforge/platform-console';
import { matchRoutes, parsePath } from 'react-router-dom';

import { getRoutePermission } from '../../app/router/routePermissions';
import { adminMenuItems, filterMenuItemsByPermissions, getMenuItemByPath, tenantTypeAllowed } from '../menu/adminMenu';
import {
  filterPlatformMenuItemsByPermissions,
  getPlatformMenuItemByPath,
  platformMenuItems,
  platformTenantTypeAllowed
} from '../menu/platformMenu';
import { hasPermission } from '../permissions/permissionUtils';
import type { AuthMeResponse } from '../../shared/api/authTypes';
import { safeInternalPath } from './navigationReturnPath';

type TenantType = AuthMeResponse['tenant']['tenantType'];

export const FORBIDDEN_PATH = '/forbidden';
export const ACCOUNT_SECURITY_PATH = '/account/security';

const businessRoutes = [
  { path: '/dashboard' },
  { path: '/dashboard/:dashboardCode' },
  { path: '/rbac' },
  { path: ACCOUNT_SECURITY_PATH }
];

function platformRouteAccess(pathname: string) {
  if (matchRoutes([{ path: '/platform/rbac' }], { pathname })) {
    return { permissionPath: '/platform/rbac', requirement: getRoutePermission('/platform/rbac'), allowedTenantTypes: ['ADMIN'] as TenantType[] };
  }
  return getPlatformConsoleRouteAccess(pathname);
}

export function consoleRouteDenial(pathname: string, permissions: Set<string>, roles: Set<string>, tenantType?: TenantType) {
  const platformAccess = platformRouteAccess(pathname);
  if (platformAccess) {
    const { permissionPath, requirement, allowedTenantTypes } = platformAccess;
    const item = getPlatformMenuItemByPath(permissionPath);
    if ((allowedTenantTypes && (!tenantType || !allowedTenantTypes.includes(tenantType))) || !platformTenantTypeAllowed(item, tenantType)) {
      return 'tenant-type';
    }
    if ((item?.workspaceAreas && !filterPlatformMenuItemsByPermissions([item], permissions, roles, tenantType).length)
      || !hasPermission(requirement, permissions, roles)) {
      return 'permission';
    }
    return undefined;
  }

  const businessPath = matchRoutes(businessRoutes, { pathname })?.[0].route.path;
  if (!businessPath) return 'unknown';
  if (!tenantTypeAllowed(getMenuItemByPath(businessPath), tenantType)) return 'tenant-type';
  return hasPermission(getRoutePermission(businessPath), permissions, roles) ? undefined : 'permission';
}

function resolveConsoleLandingPath(me: AuthMeResponse, preferredPath?: string, excludedPath?: string) {
  const permissions = new Set(me.permissionCodes);
  const roles = new Set(me.roleCodes);
  const tenantType = me.tenant.tenantType;
  const business = filterMenuItemsByPermissions(adminMenuItems, permissions, roles, tenantType);
  const platform = filterPlatformMenuItemsByPermissions(platformMenuItems, permissions, roles, tenantType);
  const menus = preferredPath && /^\/platform(?:\/|$)/i.test(preferredPath)
    ? [...platform, ...business]
    : [...business, ...platform];
  return menus.find(({ path }) => path !== excludedPath && !consoleRouteDenial(path, permissions, roles, tenantType))?.path;
}

export function resolvePostLoginPath(me?: AuthMeResponse | null, returnPath?: unknown) {
  if (!me) return FORBIDDEN_PATH;
  const path = safeInternalPath(returnPath);
  const pathname = path && parsePath(path).pathname;
  if (path && pathname && !consoleRouteDenial(pathname, new Set(me.permissionCodes), new Set(me.roleCodes), me.tenant.tenantType)) {
    return path;
  }
  return resolveConsoleLandingPath(me, pathname || undefined) ?? FORBIDDEN_PATH;
}

export function resolveTenantSwitchLandingPath(currentPath: string, me: AuthMeResponse) {
  const path = safeInternalPath(currentPath);
  if (!path) return resolvePostLoginPath(me);
  const { pathname } = parsePath(path);
  const businessRoute = pathname && matchRoutes(businessRoutes, { pathname })?.[0].route.path;
  const menu = businessRoute ? getMenuItemByPath(businessRoute) : undefined;
  const target = menu && menu.path !== businessRoute ? menu.path : platformTenantSwitchPath(path, me);
  return resolvePostLoginPath(me, target);
}

export function resolveConsoleExitPath(me: AuthMeResponse | null, rejectedPath?: string) {
  if (!me) return '/login';
  const pathname = rejectedPath && parsePath(rejectedPath).pathname;
  const excludedPath = pathname ? pathname.replace(/\/+$/, '').toLowerCase() : undefined;
  return resolveConsoleLandingPath(me, pathname || undefined, excludedPath) ?? ACCOUNT_SECURITY_PATH;
}

export function resolveBusinessConsoleLandingPath(permissions: Set<string>, roles: Set<string>, tenantType?: TenantType) {
  return filterMenuItemsByPermissions(adminMenuItems, permissions, roles, tenantType)
    .find(({ path }) => !consoleRouteDenial(path, permissions, roles, tenantType))?.path ?? ACCOUNT_SECURITY_PATH;
}
