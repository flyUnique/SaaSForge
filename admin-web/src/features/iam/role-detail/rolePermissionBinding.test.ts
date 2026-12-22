import { describe, expect, it } from 'vitest';
import type { IamPermission } from '../../../shared/api/iamApi';
import { hasPermissionCode } from '../../permissions/permissionUtils';
import { menuBindingState, resolveMenuBinding, selectMenuGrantIds } from './rolePermissionBinding';

function permission(id: string, code: string, type: 'API' | 'MENU', status: 'ACTIVE' | 'DISABLED' = 'ACTIVE'): IamPermission {
  return { permissionId: id, permissionCode: code, permissionName: code, permissionType: type,
    resourceCode: code.split(':').slice(0, -1).join(':'), actionCode: code.split(':').slice(-1)[0],
    status, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' };
}

const group = { directoryName: '系统管理', menuKey: 'cache', menuName: '缓存策略', menuPermissionCodes: ['cache:policy:read'], actionPermissionCodes: ['cache:policy:write', 'cache:runtime:read'] };

describe('role resource grants', () => {
  it('grants future owned actions and only the declared cross-resource action', () => {
    const rows = [permission('1', 'cache:policy:*', 'MENU'), permission('2', 'cache:policy:read', 'API'),
      permission('3', 'cache:policy:write', 'API'), permission('4', 'cache:runtime:read', 'API'), permission('5', 'cache:runtime:*', 'MENU')];
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const binding = resolveMenuBinding(group, catalog);
    const selected = selectMenuGrantIds(binding, [], true);
    expect(selected).toEqual(['1', '4']);
    const codes = new Set(rows.filter(row => selected.includes(row.permissionId)).map(row => row.permissionCode));
    expect(hasPermissionCode('cache:policy:future-action', codes)).toBe(true);
    expect(hasPermissionCode('cache:runtime:future-action', codes)).toBe(false);
    expect(menuBindingState(binding, new Set(selected), catalog)).toMatchObject({ checked: true, partial: false });
  });

  it('shows granular read as partial and never substitutes it for the resource aggregate', () => {
    const rows = [permission('1', 'cache:policy:*', 'MENU'), permission('2', 'cache:policy:read', 'API')];
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const binding = resolveMenuBinding(group, catalog);
    expect(menuBindingState(binding, new Set(['2']), catalog)).toMatchObject({ checked: false, partial: true });
    expect(binding.actionPermissions.map(row => row.permissionCode)).toContain('cache:policy:read');
  });

  it('excludes disabled related actions from new grants and preserves existing disabled grants', () => {
    const rows = [permission('1', 'cache:policy:*', 'MENU'), permission('2', 'cache:policy:read', 'API'),
      permission('4', 'cache:runtime:read', 'API', 'DISABLED')];
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const binding = resolveMenuBinding(group, catalog);
    expect(selectMenuGrantIds(binding, [], true)).toEqual(['1']);
    expect(menuBindingState(binding, new Set(['1']), catalog)).toMatchObject({ checked: true, partial: false });
    expect(selectMenuGrantIds(binding, ['4'], true)).toEqual(['4', '1']);
    expect(selectMenuGrantIds(binding, ['4', '1'], false)).toEqual(['4']);
  });

  it.each(['missing', 'disabled', 'wrong-type'])('refuses incomplete menu-wide grants with a %s aggregate', (state) => {
    const rows = [permission('2', 'cache:policy:read', 'API')];
    if (state !== 'missing') rows.push(permission('1', 'cache:policy:*', state === 'wrong-type' ? 'API' : 'MENU', state === 'disabled' ? 'DISABLED' : 'ACTIVE'));
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const binding = resolveMenuBinding(group, catalog);
    expect(menuBindingState(binding, new Set(['2']), catalog)).toMatchObject({ canToggle: false, checked: false, partial: true });
    expect(selectMenuGrantIds(binding, ['2'], true)).toEqual(['2']);
  });

  it('rejects a menu-wide selection if any owned resource lacks its aggregate', () => {
    const multi = { ...group, menuPermissionCodes: ['cache:policy:read', 'cache:runtime:read'] };
    const rows = [permission('1', 'cache:policy:*', 'MENU'), permission('2', 'cache:policy:read', 'API'), permission('4', 'cache:runtime:read', 'API')];
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const binding = resolveMenuBinding(multi, catalog);
    expect(menuBindingState(binding, new Set(['1']), catalog).canToggle).toBe(false);
    expect(selectMenuGrantIds(binding, [], true)).toEqual([]);
  });
});
