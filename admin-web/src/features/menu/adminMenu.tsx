import {
  DashboardOutlined,
  TeamOutlined
} from '@ant-design/icons';
import { createElement } from 'react';
import type { ReactNode } from 'react';
import { businessMenuDefinitions } from '@saasforge/platform-console';
import type { TenantContext } from '../../shared/api/authTypes';
import { hasPermission } from '../permissions/permissionUtils';
import type { PermissionMode } from '../permissions/permissionTypes';

export type AdminMenuItem = {
  key: string;
  label: string;
  path: string;
  group: string;
  icon: ReactNode;
  description: string;
  permissionCode?: string;
  requiredPermissions?: string[];
  permissionMode?: PermissionMode;
  actionPermissionCodes?: string[];
  allowedTenantTypes?: TenantContext['tenantType'][];
  children?: AdminMenuItem[];
};

const menuIcons = { DashboardOutlined, TeamOutlined };
export const adminMenuItems: AdminMenuItem[] = businessMenuDefinitions.map(item => ({
  ...item,
  icon: createElement(menuIcons[item.icon as keyof typeof menuIcons], { 'aria-hidden': true }),
  children: item.children?.map(child => ({ ...child, icon: createElement(menuIcons[child.icon as keyof typeof menuIcons], { 'aria-hidden': true }) }))
}));

export function getMenuItemByPath(pathname: string, items = adminMenuItems) {
  return items.find((item) => item.path === pathname)
    ?? findDynamicMenuItem(pathname, items);
}

export function menuPermissionRequirement(item: AdminMenuItem) {
  const childPermissionCodes = item.children?.flatMap((child) =>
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

export function filterMenuItemsByPermissions(
  items: AdminMenuItem[],
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: TenantContext['tenantType']
) {
  return items.filter((item) => tenantTypeAllowed(item, tenantType)
    && hasPermission(menuPermissionRequirement(item), permissions, roles));
}

export function firstBusinessMenuPath(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: TenantContext['tenantType'],
  items = adminMenuItems
) {
  return filterMenuItemsByPermissions(items, permissions, roles, tenantType)[0]?.path;
}

export function tenantTypeAllowed(item: AdminMenuItem | undefined, tenantType?: TenantContext['tenantType']) {
  if (!item?.allowedTenantTypes?.length) {
    return true;
  }
  return tenantType !== undefined && item.allowedTenantTypes.includes(tenantType);
}

function findDynamicMenuItem(pathname: string, items: AdminMenuItem[]) {
  const dynamicParentPath = dynamicParentMenuPath(pathname);
  return dynamicParentPath ? items.find((item) => item.path === dynamicParentPath) : undefined;
}

function dynamicParentMenuPath(pathname: string) {
  if (/^\/dashboard\/[^/]+$/.test(pathname)) {
    return '/dashboard';
  }
  if (/^\/platform\/bi\/datasets\/[^/]+$/.test(pathname)) {
    return '/platform/bi/datasets';
  }
  if (/^\/platform\/bi\/semantics\/(?:dimensions|metrics)\/[^/]+$/.test(pathname)) {
    return '/platform/bi/semantics';
  }
  if (/^\/platform\/bi\/charts\/[^/]+$/.test(pathname)) {
    return '/platform/bi/charts';
  }
  if (/^\/platform\/bi\/dashboards\/[^/]+\/designer$/.test(pathname)) {
    return '/platform/bi/dashboards';
  }
  if (/^\/platform\/reports\/[^/]+\/(?:designer|viewer)$/.test(pathname)) {
    return '/platform/reports';
  }
  if (/^\/platform\/workflow-runs\/[^/]+\/runtime$/.test(pathname)) {
    return '/platform/workflow-runs';
  }
  if (/^\/platform\/workflow-templates\/[^/]+\/versions\/[^/]+\/designer$/.test(pathname)) {
    return '/platform/workflow-templates';
  }
  return undefined;
}
