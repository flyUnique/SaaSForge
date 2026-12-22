import { expect, it } from 'vitest';
import { platformMenuItems } from '../../menu';
import { filterPlatformMenuItemsByPermissions } from '../../permissions';
import { platformSearchShortcuts } from './platformSearchShortcuts';

function shortcuts(codes: string[]) {
  const permissions = new Set(codes);
  const roles = new Set<string>();
  const visible = filterPlatformMenuItemsByPermissions(platformMenuItems, permissions, roles, 'ADMIN', 'PLATFORM_CONFIG');
  return platformSearchShortcuts(visible, '/platform/account/security', permissions, roles);
}

it('only offers authorized destinations and selects the requested subpage', () => {
  const entries = shortcuts(['contract:template:read', 'data-exchange:job:read', 'iam:role:read']);
  expect(entries).toContainEqual({ label: '合同管理 · 合同模板', path: '/platform/contracts?tab=template' });
  expect(entries).toContainEqual({ label: '员工和角色 · 角色管理', path: '/platform/rbac?tab=roles' });
  expect(entries).toContainEqual({ label: '数据接入 · 导入导出任务', path: '/platform/bi/data-exchange?tab=jobs' });
  expect(entries.some(item => /签署身份|合同实例|导入导出模板|异步任务/.test(item.label))).toBe(false);
  expect(shortcuts([]).map(item => item.path)).toEqual(['/platform/account/security']);
});

it('indexes the actual page names and links to tabs only for a visible parent', () => {
  const auditOnly = shortcuts(['audit:operation-log:read']);
  expect(auditOnly).toContainEqual({ label: '合规与审计 · 审计日志', path: '/platform/compliance' });
  expect(auditOnly.some(item => /任务模板|API 权限/.test(item.label))).toBe(false);
  const tabs = shortcuts(['scheduled-task:definition:read', 'scheduled-task:schedule:read', 'scheduled-task:trigger:read', 'iam:permission:read']);
  expect(tabs).toContainEqual({ label: '定时任务 · 触发记录', path: '/platform/scheduled-tasks?tab=triggers' });
  expect(tabs).toContainEqual({ label: '权限点 · API 权限', path: '/platform/permissions?tab=API' });
  expect(tabs.some(item => /审计日志/.test(item.label))).toBe(false);
});
