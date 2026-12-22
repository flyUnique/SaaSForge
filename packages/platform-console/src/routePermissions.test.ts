import { describe, expect, it } from 'vitest';

import { getPlatformRoutePermission, platformRoutePermissionMap, reportViewerCommandPermissions } from './routePermissions';

describe('report viewer permissions', () => {
  it.each([
    ['/platform/file-parsing/profiles/9007199254740993', 'file-parsing:profile:read'],
    ['/platform/file-parsing/profiles/9007199254740993/editor', 'file-parsing:profile:read'],
    ['/platform/bi/data-exchange/sources/9007199254740993', 'data-exchange:data-source:read'],
    ['/platform/bi/data-exchange/queries/9007199254740993', 'data-exchange:query:read'],
    ['/platform/bi/data-exchange/templates/9007199254740993', 'data-exchange:template:read']
  ])('guards direct resource workspace %s with its own read capability', (path, permission) => {
    expect(getPlatformRoutePermission(path)).toEqual({ permissions: [permission], mode: 'all' });
  });

  it('keeps the viewer route view-only and declares separate action permissions', () => {
    expect(getPlatformRoutePermission('/platform/reports/monthly-sales/viewer')).toEqual({
      permissions: ['report:snapshot:view'], mode: 'all'
    });
    expect(reportViewerCommandPermissions).toEqual({
      export: 'report:snapshot:export',
      share: 'report:snapshot:share',
      rerun: 'report:execution:run',
      readExecution: 'report:execution:read',
      cancelExecution: 'report:execution:cancel'
    });
  });

  it('allows any debug capability to enter the Golden workbench', () => {
    expect(getPlatformRoutePermission('/platform/file-parsing/debug')).toEqual({
      permissions: ['file-parsing:debug-case:manage', 'file-parsing:debug-run:execute', 'file-parsing:debug-result:read'],
      mode: 'any'
    });
  });
});

it('requires ordinary IM read permission independently from Agent ADMIN permission', () => {
  expect(getPlatformRoutePermission('/platform/im')).toEqual({ permissions: ['im:conversation:read'], mode: 'all' });
});

it('keeps channels and own identities independently permissioned', () => {
  expect(getPlatformRoutePermission('/platform/im/channels')).toEqual({ permissions: ['im:channel:manage'], mode: 'all' });
  expect(getPlatformRoutePermission('/platform/im/bindings')).toEqual({ permissions: ['im:binding:manage'], mode: 'all' });
});

it.each(['/platform/knowledge', '/platform/memories', '/platform/evaluations', '/platform/evaluation-reviews'])('does not register removed built-in route permissions for %s', (path) => {
  expect(platformRoutePermissionMap).not.toHaveProperty(path);
  expect(getPlatformRoutePermission(path)).toEqual({ permissions: [], mode: 'all' });
});

it('keeps selected-conversation operations grants separate', () => {
  expect(getPlatformRoutePermission('/platform/im/operations')).toEqual({ permissions: ['im:conversation:read', 'im:diagnostic:read'], mode: 'all' });
});

it('requires cache policy read independently from audit viewing', () => {
  expect(getPlatformRoutePermission('/platform/cache-policies')).toEqual({ permissions: ['cache:policy:read'], mode: 'any' });
});

it('requires identity-sync read permission for internal employees', () => {
  expect(getPlatformRoutePermission('/platform/user-sync')).toEqual({ permissions: ['iam:identity-sync:read'], mode: 'any' });
});

it('requires model directory read independently from scene writes', () => {
  expect(getPlatformRoutePermission('/platform/ai/models')).toEqual({ permissions: ['ai:model:read'], mode: 'any' });
});
it('guards the standalone file parsing tool catalog with the existing catalog read permission', () => {
  expect(getPlatformRoutePermission('/platform/file-parsing/tools')).toEqual({ permissions: ['file-parsing:profile:read'], mode: 'any' });
});

it.each(['connection', 'binding', 'subscription'])('registers messaging %s with an explicit read guard', resource => {
  const plural = resource === 'connection' ? 'connections' : resource === 'binding' ? 'bindings' : 'subscriptions';
  expect(getPlatformRoutePermission(`/platform/messaging/${plural}`)).toEqual({ permissions: [`messaging:${resource}:read`], mode: 'all' });
});

it('guards completion subscriptions independently from profile and credential management', () => {
  expect(getPlatformRoutePermission('/platform/file-parsing/delivery-subscriptions'))
    .toEqual({ permissions: ['file-parsing:delivery-subscription:read'], mode: 'all' });
});

it('requires inbound MCP Server read permission for its management page', () => {
  expect(getPlatformRoutePermission('/platform/mcp-servers')).toEqual({ permissions: ['mcp:server:read'], mode: 'any' });
});
