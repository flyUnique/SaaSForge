import { describe, expect, it } from 'vitest';

import {
  adminMenuItems,
  filterMenuItemsByPermissions,
  getMenuItemByPath
} from './adminMenu';

describe('adminMenu', () => {
  it('keeps the platform shell entries', () => {
    expect(adminMenuItems.map((item) => item.path)).toEqual(['/dashboard', '/rbac']);
    expect(getMenuItemByPath('/dashboard')).toMatchObject({
      label: '数据驾驶舱',
      permissionCode: 'bi:dashboard:view'
    });
    expect(getMenuItemByPath('/customers')).toBeUndefined();
    expect(getMenuItemByPath('/orders')).toBeUndefined();
  });

  it('describes organization and role permissions under rbac', () => {
    const rbacMenu = getMenuItemByPath('/rbac');
    expect(rbacMenu?.children?.map((child) => child.permissionCode)).toEqual([
      'iam:org:*',
      'iam:role:*'
    ]);
  });

  it('filters entries by permission', () => {
    expect(filterMenuItemsByPermissions(
      adminMenuItems,
      new Set(['bi:dashboard:view']),
      new Set()
    ).map((item) => item.path)).toEqual(['/dashboard']);
  });

  it('opens employee and role navigation with the registered directory read action', () => {
    expect(filterMenuItemsByPermissions(adminMenuItems, new Set(['iam:role:read']), new Set())
      .map(item => item.path)).toEqual(['/rbac']);
  });
});
