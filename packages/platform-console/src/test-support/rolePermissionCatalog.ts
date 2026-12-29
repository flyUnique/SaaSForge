// Synthetic API fixtures follow the shared menu declaration; production trees come from the server.
import catalog from '../iam/console-menus.json';
import { businessMenuDefinitions, platformMenuDefinitions } from '../iam/consoleMenuCatalog';
import type { MenuDefinition } from '../iam/consoleMenuCatalog';
import type { IamPermissionArea, IamRolePermissionMenu } from '../shared/api/iamApi';
import type { PlatformTenantType } from '../types';

export function getRolePermissionMenuGroups(area: IamPermissionArea = 'PLATFORM_CONFIG', tenantType: PlatformTenantType = 'ADMIN'): IamRolePermissionMenu[] {
  const available = platformMenuDefinitions.filter(menu => {
    const targetArea = area === 'BUSINESS' ? 'RUNTIME_CENTER' : 'PLATFORM_CONFIG';
    const areas = menu.consoleAreas ?? [menu.consoleArea];
    return areas.includes(targetArea) && (menu.allowedTenantTypes?.includes(tenantType)
      ?? (targetArea === 'PLATFORM_CONFIG' ? tenantType === 'ADMIN' : tenantType !== 'ADMIN'));
  });
  const menus = area === 'BUSINESS' ? [...businessMenuDefinitions, ...available] : available;
  if (area === 'PLATFORM_CONFIG' && tenantType !== 'ADMIN') return [];
  return [...menus, catalog.accountSecurity].map(menu => toGroup(menu, menu.group));
}

function toGroup(menu: Omit<MenuDefinition, 'icon' | 'description'>, directoryName: string): IamRolePermissionMenu {
  return {
    directoryName, menuKey: menu.key, menuName: menu.label,
    menuPermissionCodes: menu.children?.length ? [] : menu.requiredPermissions ?? (menu.permissionCode ? [menu.permissionCode] : []),
    actionPermissionCodes: menu.actionPermissionCodes ?? [],
    children: menu.children?.map(child => toGroup(child, directoryName)) ?? []
  };
}
