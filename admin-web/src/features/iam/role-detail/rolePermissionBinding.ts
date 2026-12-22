import type { IamPermission } from '../../../shared/api/iamApi';
import { hasPermissionCode, toResourceWildcardPermission } from '../../permissions/permissionUtils';
import type { IamRolePermissionMenu as RolePermissionMenuGroup } from '../../../shared/api/iamApi';

export type MenuPermissionBinding = {
  group: RolePermissionMenuGroup;
  menuPermissions: IamPermission[];
  actionPermissions: IamPermission[];
  childBindings: MenuPermissionBinding[];
  missingAggregates: string[];
};

export function uniquePermissions(permissions: IamPermission[]) {
  return [...new Map(permissions.map(permission => [permission.permissionId, permission])).values()];
}

export function resolveMenuBinding(group: RolePermissionMenuGroup, catalog: ReadonlyMap<string, IamPermission>): MenuPermissionBinding {
  const resources = [...new Set(group.menuPermissionCodes.map(code => code.split(':').slice(0, -1).join(':')))];
  const aggregates = resources.map(resource => catalog.get(`${resource}:*`));
  const menuPermissions = aggregates.filter((permission): permission is IamPermission => permission?.permissionType === 'MENU');
  const missingAggregates = resources.filter((_, index) => aggregates[index]?.permissionType !== 'MENU' || aggregates[index]?.status !== 'ACTIVE');
  const ownedActions = [...catalog.values()].filter(permission => resources.includes(permission.resourceCode));
  const configuredActions = [...group.menuPermissionCodes, ...group.actionPermissionCodes]
    .map(code => catalog.get(code)).filter((permission): permission is IamPermission => Boolean(permission));
  const actionPermissions = uniquePermissions([...ownedActions, ...configuredActions])
    .filter(permission => (permission.permissionType === 'API' || permission.permissionType === 'BUTTON') && permission.actionCode !== '*');
  return { group, menuPermissions, actionPermissions, missingAggregates, childBindings: group.children?.map(child => resolveMenuBinding(child, catalog)) ?? [] };
}

export function collectMenuPermissions(binding: MenuPermissionBinding): IamPermission[] {
  return uniquePermissions([...binding.menuPermissions, ...binding.childBindings.flatMap(collectMenuPermissions)]);
}

export function collectActionPermissions(binding: MenuPermissionBinding): IamPermission[] {
  return uniquePermissions([...binding.actionPermissions, ...binding.childBindings.flatMap(collectActionPermissions)]);
}

export function menuGrantPermissions(binding: MenuPermissionBinding): IamPermission[] {
  const aggregates = collectMenuPermissions(binding).filter(permission => permission.status === 'ACTIVE');
  const wildcardCodes = new Set(aggregates.map(permission => permission.permissionCode));
  // Related cross-resource actions are exact grants, never an unrelated resource wildcard.
  return [...aggregates, ...collectActionPermissions(binding).filter(permission => permission.status === 'ACTIVE'
    && !hasPermissionCode(permission.permissionCode, wildcardCodes))];
}

function missingAggregates(binding: MenuPermissionBinding): string[] {
  return [...binding.missingAggregates, ...binding.childBindings.flatMap(missingAggregates)];
}

export function menuBindingState(binding: MenuPermissionBinding, selected: ReadonlySet<string>, catalog: ReadonlyMap<string, IamPermission>) {
  const effectiveCodes = new Set([...catalog.values()].filter(permission => permission.status === 'ACTIVE' && selected.has(permission.permissionId)).map(permission => permission.permissionCode));
  const required = menuGrantPermissions(binding);
  const canToggle = required.length > 0 && missingAggregates(binding).length === 0;
  const checked = canToggle && required.every(permission => hasPermissionCode(permission.permissionCode, effectiveCodes));
  const partial = !checked && [...collectMenuPermissions(binding), ...collectActionPermissions(binding)]
    .some(permission => hasPermissionCode(permission.permissionCode, effectiveCodes));
  return { checked, partial, canToggle };
}

export function actionInherited(permission: IamPermission, selected: ReadonlySet<string>, catalog: ReadonlyMap<string, IamPermission>) {
  const code = toResourceWildcardPermission(permission.permissionCode);
  const aggregate = code ? catalog.get(code) : undefined;
  return aggregate?.permissionType === 'MENU' && aggregate.status === 'ACTIVE' && selected.has(aggregate.permissionId);
}

export function selectMenuGrantIds(binding: MenuPermissionBinding, current: string[], checked: boolean): string[] {
  if (checked && missingAggregates(binding).length > 0) return current;
  const related = new Set([...collectMenuPermissions(binding), ...collectActionPermissions(binding)]
    .filter(permission => permission.status === 'ACTIVE').map(permission => permission.permissionId));
  const remaining = current.filter(id => !related.has(id));
  return checked ? [...remaining, ...menuGrantPermissions(binding).map(permission => permission.permissionId)] : remaining;
}
