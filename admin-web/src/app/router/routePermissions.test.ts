import { describe, expect, it } from 'vitest';

import { getRoutePermission } from './routePermissions';

describe('routePermissions', () => {
  it('maps only platform report resource routes to their lifecycle permissions', () => {
    expect(getRoutePermission('/reports')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/reports/101/designer')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/reports/monthly-sales/viewer')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/reports')).toEqual({
      permissions: ['report:definition:read'],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/reports/101/designer')).toEqual({
      permissions: ['report:definition:read'],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/reports/monthly-sales/viewer')).toEqual({
      permissions: ['report:snapshot:view'],
      mode: 'all'
    });
  });

  it('maps dashboard viewer routes to dashboard view permission', () => {
    expect(getRoutePermission('/')).toEqual({
      permissions: ['bi:dashboard:view'],
      mode: 'all'
    });
    expect(getRoutePermission('/dashboard')).toEqual({
      permissions: ['bi:dashboard:view'],
      mode: 'all'
    });
    expect(getRoutePermission('/dashboard/TEST_DASHBOARD')).toEqual({
      permissions: ['bi:dashboard:view'],
      mode: 'all'
    });
  });

  it('does not keep permissions for legacy BI management routes', () => {
    expect(getRoutePermission('/bi/datasets')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/bi/datasets/101')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/bi/semantics/dimensions/301')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/bi/semantics/metrics/302')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/bi/charts/501')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/bi/dashboards/701/designer')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/bi/data-exchange')).toEqual({
      permissions: [],
      mode: 'all'
    });
  });

  it('does not fall back dynamic routes to the first menu item permission', () => {
    expect(getRoutePermission('/bi/not-planned')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/unregistered/resource')).toEqual({
      permissions: [],
      mode: 'all'
    });
  });

  it('maps document template management to document template permission', () => {
    expect(getRoutePermission('/platform/document-templates')).toEqual({
      permissions: ['document:template:read'],
      mode: 'all'
    });
  });

  it('maps only platform workflow management pages to workflow permissions', () => {
    expect(getRoutePermission('/workflow-templates')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/workflow-runs')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/workflow-runs/9201/runtime')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/workflow-templates/agent-onboarding/versions/2/designer')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/workflow-templates')).toEqual({
      permissions: ['workflow:template:edit', 'workflow:template:publish'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/workflow-runs')).toEqual({
      permissions: ['workflow:run:runtime-read', 'workflow:run:start'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/ai/invocations')).toEqual({
      permissions: ['ai:invocation:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/ai/use-cases')).toEqual({
      permissions: ['ai:use-case:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/agents')).toEqual({
      permissions: [
        'agent:definition:read',
        'agent:run:read',
        'agent:thread:run',
        'agent:approval:read',
        'agent:capability:read',
        'agent:skill:read',
        'agent:mcp:read',
        'agent:policy:read',
        'agent:usage:read'
      ],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/workflow-runs/9201/runtime')).toEqual({
      permissions: ['workflow:run:runtime-read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/workflow-templates/agent-onboarding/versions/2/designer')).toEqual({
      permissions: ['workflow:template:edit', 'workflow:template:publish'],
      mode: 'any'
    });
  });

  it('maps platform console routes to the migrated page permissions', () => {
    expect(getRoutePermission('/platform/scheduled-tasks')).toEqual({
      permissions: [
        'scheduled-task:schedule:read',
        'scheduled-task:definition:read',
        'scheduled-task:trigger:read',
      ],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/async-jobs')).toEqual({
      permissions: ['async-task:job:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/workflow-runs')).toEqual({
      permissions: ['workflow:run:runtime-read', 'workflow:run:start'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/file-parsing/requests')).toEqual({
      permissions: ['file-parsing:request:read', 'file-parsing:request:debug'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/file-parsing/debug')).toEqual({
      permissions: ['file-parsing:debug-case:manage', 'file-parsing:debug-run:execute', 'file-parsing:debug-result:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/file-parsing/profiles')).toEqual({
      permissions: ['file-parsing:profile:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/managed-function-routes')).toEqual({
      permissions: ['managed-function:route:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/workflow-templates')).toEqual({
      permissions: ['workflow:template:edit', 'workflow:template:publish'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/compliance')).toEqual({
      permissions: ['audit:operation-log:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/contracts/instances')).toEqual({
      permissions: ['contract:instance:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/messages/records')).toEqual({
      permissions: ['notification:message:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/tenants')).toEqual({
      permissions: ['iam:tenant:read', 'iam:tenant:*'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/permissions')).toEqual({
      permissions: ['iam:permission:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/contracts')).toEqual({
      permissions: [
        'contract:template:read',
        'contract:signing-identity:read',
        'contract:instance:read'
      ],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/messages')).toEqual({
      permissions: ['notification:message:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/settings')).toEqual({
      permissions: [],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/bi/datasets')).toEqual({
      permissions: ['bi:dataset:read'],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/bi/datasets/101')).toEqual({
      permissions: ['bi:dataset:read'],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/bi/data-exchange')).toEqual({
      permissions: ['data-exchange:data-source:read', 'data-exchange:query:read', 'data-exchange:template:read', 'data-exchange:job:read'],
      mode: 'any'
    });
    expect(getRoutePermission('/platform/bi/semantics/dimensions/301')).toEqual({
      permissions: ['bi:semantic:read'],
      mode: 'all'
    });
    expect(getRoutePermission('/platform/unknown')).toEqual({
      permissions: [],
      mode: 'all'
    });
  });
});
