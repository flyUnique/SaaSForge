import { describe, expect, it } from 'vitest';

import { getRolePermissionMenuGroups } from '../../../../../packages/platform-console/src/test-support/rolePermissionCatalog';
import { actionInherited, menuBindingState, resolveMenuBinding, selectMenuGrantIds } from './rolePermissionBinding';
import type { IamPermission } from '../../../shared/api/iamApi';

describe('rolePermissionCatalog', () => {
  it('limits business grants to business menus and the runtime center', () => {
    const groups = getRolePermissionMenuGroups('BUSINESS', 'ORGANIZATION');
    expect(groups.some(group => group.menuKey === 'rbac')).toBe(true);
    expect(groups.some(group => group.menuKey === 'async-jobs')).toBe(true);
    expect(groups.some(group => group.menuKey === 'contract-instances')).toBe(true);
    expect(groups.some(group => group.menuKey === 'ai-models')).toBe(false);
    expect(groups.some(group => group.menuKey === 'tenants')).toBe(false);
  });
  it('limits configuration grants to platform configuration menus', () => {
    const groups = getRolePermissionMenuGroups('PLATFORM_CONFIG', 'ADMIN');
    expect(groups.some(group => group.menuKey === 'rbac')).toBe(true);
    expect(groups.some(group => group.menuKey === 'async-jobs')).toBe(true);
    expect(groups.some(group => group.menuKey === 'dashboard')).toBe(false);
    expect(groups.some(group => group.menuKey === 'contract-instances')).toBe(false);
  });

  it('grants the AI model MENU aggregate only on explicit menu selection and inherits its actions', () => {
    const group = getRolePermissionMenuGroups().find(item => item.menuKey === 'ai-models');
    expect(group).toBeDefined();
    const codes = ['ai:model:*', 'ai:model:read', 'ai:model:write', 'ai:model:disable'];
    const rows = codes.map((code, index): IamPermission => ({ permissionId: String(8501 + index), permissionCode: code,
      permissionName: code, permissionType: index === 0 ? 'MENU' : 'API', resourceCode: 'ai:model',
      actionCode: code.split(':')[2], status: 'ACTIVE', createdAt: '2026-10-15T00:00:00Z', updatedAt: '2026-10-15T00:00:00Z' }));
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const binding = resolveMenuBinding(group!, catalog);
    expect(menuBindingState(binding, new Set(), catalog)).toMatchObject({ checked: false, partial: false, canToggle: true });
    const selected = selectMenuGrantIds(binding, [], true);
    expect(selected).toEqual(['8501']);
    expect(rows.slice(1).map(row => actionInherited(row, new Set(selected), catalog))).toEqual([true, true, true]);
    expect(menuBindingState(binding, new Set(['8502']), catalog)).toMatchObject({ checked: false, partial: true });
    const missingAggregate = new Map(rows.slice(1).map(row => [row.permissionCode, row]));
    const incomplete = resolveMenuBinding(group!, missingAggregate);
    expect(menuBindingState(incomplete, new Set(), missingAggregate).canToggle).toBe(false);
    expect(selectMenuGrantIds(incomplete, [], true)).toEqual([]);
  });

  it('grants catalog reading for role and API Key configuration without permission maintenance', () => {
    const groups = getRolePermissionMenuGroups();
    const codes = ['iam:role:*', 'iam:api-key:*', 'iam:permission:read', 'iam:permission:*'];
    const rows = codes.map((code, index): IamPermission => ({
      permissionId: String(index), permissionCode: code, permissionName: code,
      permissionType: code.endsWith(':*') ? 'MENU' : 'API', resourceCode: code.split(':').slice(0, 2).join(':'),
      actionCode: code.split(':')[2], status: 'ACTIVE', createdAt: '', updatedAt: ''
    }));
    const catalog = new Map(rows.map(row => [row.permissionCode, row]));
    const role = groups.find(group => group.menuKey === 'rbac')?.children?.find(group => group.menuKey === 'rbac-roles');
    const account = groups.find(group => group.menuKey === 'account-security');
    for (const [group, aggregate] of [[role, '0'], [account, '1']] as const) {
      expect(group?.actionPermissionCodes).toContain('iam:permission:read');
      expect(selectMenuGrantIds(resolveMenuBinding(group!, catalog), [], true)).toEqual([aggregate, '2']);
    }
  });

  it('grants organization actions with exact directory reading and no role management wildcard', () => {
    const group = getRolePermissionMenuGroups().find(item => item.menuKey === 'rbac')?.children
      ?.find(item => item.menuKey === 'rbac-organization');
    const codes = ['iam:org:*', 'iam:role:read', 'iam:role:*'];
    const rows = codes.map((code, index): IamPermission => ({
      permissionId: String(index), permissionCode: code, permissionName: code,
      permissionType: code.endsWith(':*') ? 'MENU' : 'API', resourceCode: code.split(':').slice(0, 2).join(':'),
      actionCode: code.split(':')[2], status: 'ACTIVE', createdAt: '', updatedAt: ''
    }));
    expect(selectMenuGrantIds(resolveMenuBinding(group!, new Map(rows.map(row => [row.permissionCode, row]))), [], true))
      .toEqual(['0', '1']);
  });
  it('exposes capability stage and publication as separate Agent governance actions', () => {
    const agent = getRolePermissionMenuGroups().find(group => group.menuKey === 'agent-console');
    expect(agent?.actionPermissionCodes).toEqual(expect.arrayContaining(['agent:capability:manage', 'agent:capability:publish']));
    expect(agent?.menuPermissionCodes).not.toContain('agent:capability:manage');
    expect(agent?.menuPermissionCodes).not.toContain('agent:capability:publish');
  });

  it('allows roles to grant the MCP example without using it as a navigation permission', () => {
    const agent = getRolePermissionMenuGroups().find(group => group.menuKey === 'agent-console');
    expect(agent?.actionPermissionCodes).toContain('mcp:tool:add');
    expect(agent?.menuPermissionCodes).not.toContain('mcp:tool:add');
  });

  it('exposes eSign flow read permission with contract management actions', () => {
    const contractGroup = getRolePermissionMenuGroups().find((group) => group.menuKey === 'contracts');

    expect(contractGroup?.menuPermissionCodes).toEqual([
      'contract:template:read',
      'contract:signing-identity:read',
      'contract:instance:read'
    ]);
    expect(contractGroup?.actionPermissionCodes).toContain('esign:flow:read');
    expect(contractGroup?.menuPermissionCodes).not.toContain('esign:flow:read');
  });

  it('groups the employee-and-role page with its actual page action permissions', () => {
    const rbacGroup = getRolePermissionMenuGroups('BUSINESS', 'ORGANIZATION').find((group) => group.menuKey === 'rbac');

    expect(rbacGroup?.menuPermissionCodes).toEqual([]);
    expect(rbacGroup?.directoryName).toBe('系统与权限');
    expect(rbacGroup?.children?.map((child) => ({
      menuKey: child.menuKey,
      menuName: child.menuName,
      menuPermissionCodes: child.menuPermissionCodes,
      actionPermissionCodes: child.actionPermissionCodes
    }))).toEqual([
      {
        menuKey: 'rbac-organization',
        menuName: '组织架构',
        menuPermissionCodes: ['iam:org:*'],
        actionPermissionCodes: [
          'iam:org:create',
          'iam:org:update',
          'iam:org:delete',
          'iam:role:read',
          'iam:user:create'
        ]
      },
      {
        menuKey: 'rbac-roles',
        menuName: '角色管理',
        menuPermissionCodes: ['iam:role:*'],
        actionPermissionCodes: [
          'iam:role:create',
          'iam:role:delete',
          'iam:role:grant-permission',
          'iam:permission:read',
          'iam:user:grant-role'
        ]
      }
    ]);
  });

  it('exposes permission points as a standalone platform menu', () => {
    expect(getRolePermissionMenuGroups().find((group) => group.menuKey === 'rbac-permissions')).toMatchObject({
      directoryName: '系统管理',
      menuName: '权限点',
      menuPermissionCodes: ['iam:permission:read'],
      actionPermissionCodes: [
        'iam:permission:create',
        'iam:permission:update'
      ]
    });
  });

  it('exposes API key self-management permissions under account security', () => {
    expect(getRolePermissionMenuGroups().find((group) => group.menuKey === 'account-security')).toMatchObject({
      directoryName: '系统与权限',
      menuName: '账号安全',
      menuPermissionCodes: ['iam:api-key:self-read'],
      actionPermissionCodes: [
        'iam:api-key:self-create',
        'iam:api-key:self-update',
        'iam:api-key:self-reset',
        'iam:permission:read',
        'iam:api-key:self-revoke'
      ]
    });
  });

  it('exposes tenant management as a standalone platform menu', () => {
    expect(getRolePermissionMenuGroups().find((group) => group.menuKey === 'tenants')).toMatchObject({
      directoryName: '系统管理',
      menuName: '租户管理',
      menuPermissionCodes: ['iam:tenant:read', 'iam:tenant:*'],
      actionPermissionCodes: ['iam:tenant:create', 'iam:tenant:update', 'iam:tenant:delete', 'iam:tenant:bind-user']
    });
  });

  it('exposes BI management read, write, publish and export permissions in the role catalog', () => {
    const groups = [...getRolePermissionMenuGroups(), ...getRolePermissionMenuGroups('BUSINESS', 'ORGANIZATION')];

    expect(groups.find((group) => group.menuKey === 'dashboard')).toMatchObject({
      directoryName: '概览',
      menuName: '数据驾驶舱',
      menuPermissionCodes: ['bi:dashboard:view'],
      actionPermissionCodes: ['bi:dashboard:export']
    });
    expect(groups.find((group) => group.menuKey === 'bi-datasets')).toMatchObject({
      directoryName: '数据分析',
      menuName: '数据集',
      menuPermissionCodes: ['bi:dataset:read'],
      actionPermissionCodes: ['bi:dataset:write', 'bi:dataset:publish']
    });
    expect(groups.find((group) => group.menuKey === 'bi-semantics')).toMatchObject({
      directoryName: '数据分析',
      menuName: '指标语义',
      menuPermissionCodes: ['bi:semantic:read'],
      actionPermissionCodes: [
        'bi:semantic:write',
        'bi:semantic:publish'
      ]
    });
    expect(groups.find((group) => group.menuKey === 'bi-charts')).toMatchObject({
      directoryName: '数据分析',
      menuName: '图表',
      menuPermissionCodes: ['bi:chart:read'],
      actionPermissionCodes: ['bi:chart:write', 'bi:chart:publish']
    });
    expect(groups.find((group) => group.menuKey === 'bi-dashboards')).toMatchObject({
      directoryName: '数据分析',
      menuName: '看板',
      menuPermissionCodes: ['bi:dashboard:read'],
      actionPermissionCodes: [
        'bi:dashboard:write',
        'bi:dashboard:publish',
        'bi:dashboard:export'
      ]
    });
  });
});
