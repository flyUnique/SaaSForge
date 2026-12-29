import type {
  IamPermission,
  IamRoleMenuPermissionView,
  IamRolePermissionMenu
} from '../../../packages/platform-console/src/shared/api/iamApi';
import type { TenantContext } from '../../../packages/platform-console/src/shared/api/authTypes';
import { getRolePermissionMenuGroups } from '../../../packages/platform-console/src/test-support/rolePermissionCatalog';
import { MockFailure } from './runtime';

// Match IamRoleMenuPermissionService. Only leaf resources and explicitly listed actions are editable.
function menuPermissions(menus: IamRolePermissionMenu[], directory: IamPermission[]) {
  const actions = new Set<string>();
  const resources = new Set<string>();
  function collect(menu: IamRolePermissionMenu) {
    if (!menu.children?.length) {
      menu.menuPermissionCodes.forEach((code) => resources.add(code.slice(0, code.lastIndexOf(':'))));
    }
    menu.actionPermissionCodes.forEach((code) => actions.add(code));
    menu.children?.forEach(collect);
  }
  menus.forEach(collect);
  return directory.filter((item) => {
    const action = item.permissionType === 'API' || item.permissionType === 'BUTTON';
    return (
      (resources.has(item.resourceCode) && (action || item.permissionType === 'MENU')) ||
      (action && actions.has(item.permissionCode))
    );
  });
}

export function createRoleMenuCatalog(context: () => TenantContext, appId: string, directory: IamPermission[]) {
  const versions = new Map<string, { state: string; revision: string }>();
  let sequence = 0;
  return (roleId: string, area: unknown, selection: string[]): IamRoleMenuPermissionView => {
    const { tenantId, tenantType } = context();
    if (area !== 'BUSINESS' && area !== 'PLATFORM_CONFIG') throw new MockFailure('请选择角色授权区域');
    if (area === 'PLATFORM_CONFIG' && tenantType !== 'ADMIN')
      throw new MockFailure('平台配置仅适用于管理租户', 403, 'IAM_MENU_AREA_FORBIDDEN');
    const menus = getRolePermissionMenuGroups(area, tenantType);
    const permissions = menuPermissions(menus, directory);
    const granted = new Set(selection);
    const permissionIds = permissions.filter((item) => granted.has(item.permissionId)).map((item) => item.permissionId);
    // Keep the public revision opaque. A change in an unrelated menu area must not invalidate an open editor.
    const key = [tenantId, appId, roleId, area].join('/');
    const state = JSON.stringify([
      permissionIds,
      permissions.map((p) => [
        p.permissionId,
        p.permissionCode,
        p.permissionName,
        p.permissionType,
        p.resourceCode,
        p.status,
        p.updatedAt
      ])
    ]);
    let version = versions.get(key);
    if (version?.state !== state) {
      version = { state, revision: key + '/' + ++sequence };
      versions.set(key, version);
    }
    return { area, menus, permissions, permissionIds, revision: version.revision };
  };
}
