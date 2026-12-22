import { describe, expect, it } from 'vitest';

import { getMenuItemByPath } from './adminMenu';
import {
  canOpenPlatformConfig,
  canOpenPlatformConsole,
  canOpenRuntimeCenter,
  firstPlatformConfigPath,
  firstPlatformPath,
  firstRuntimeCenterPath,
  platformMenuItems
} from './platformMenu';

describe('platformMenu', () => {
  it('exposes ordinary IM in enabled BUSINESS tenant runtime navigation without granting raw Agent administration', () => {
    expect(firstRuntimeCenterPath(new Set(['im:conversation:read']), new Set(), 'ORGANIZATION')).toBe('/platform/im');
    expect(canOpenRuntimeCenter(new Set(['im:conversation:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(firstRuntimeCenterPath(new Set(['im:binding:manage']), new Set(), 'ORGANIZATION')).toBe('/platform/im/bindings');
    expect(firstRuntimeCenterPath(new Set(['im:channel:manage']), new Set(), 'ORGANIZATION')).toBe('/platform/im/channels');
    expect(firstRuntimeCenterPath(new Set(['im:message:send']), new Set(), 'ORGANIZATION')).toBeUndefined();
    expect(platformMenuItems.find((item) => item.path === '/platform/agents')?.allowedTenantTypes).toEqual(['ADMIN']);
  });

  it('lists first-phase platform entries under /platform', () => {
    expect(platformMenuItems.map((item) => item.path)).toEqual([
      '/platform/scheduled-tasks',
      '/platform/http-endpoint-profiles',
      '/platform/messaging',
      '/platform/async-jobs',
      '/platform/todos',
      '/platform/workflow-runs',
      '/platform/ai/invocations',
      '/platform/ai/models',
      '/platform/ai/use-cases',
      '/platform/file-parsing/requests',
      '/platform/file-parsing/debug',
      '/platform/file-parsing/profiles',
      '/platform/file-parsing/delivery-subscriptions',
      '/platform/file-parsing/tools',
      '/platform/workflow-templates',
      '/platform/managed-function-routes',
      '/platform/sandbox-configs',
      '/platform/mcp-servers',
      '/platform/agents',
      '/platform/im/operations',
      '/platform/im',
      '/platform/im/channels',
      '/platform/im/bindings',
      '/platform/sandboxes',
      '/platform/compliance',
      '/platform/user-sync',
      '/platform/data-retention',
      '/platform/contracts/instances',
      '/platform/messages/records',
      '/platform/credentials',
      '/platform/tenants',
      '/platform/tenant-app-initialization',
      '/platform/permissions',
      '/platform/contracts',
      '/platform/messages',
      '/platform/document-templates',
      '/platform/cache-policies',
      '/platform/metadata-releases',
      '/platform/bi/data-exchange',
      '/platform/bi/datasets',
      '/platform/bi/semantics',
      '/platform/bi/charts',
      '/platform/bi/dashboards',
      '/platform/reports',
      '/platform/rbac'
    ]);
    expect(getMenuItemByPath('/platform/scheduled-tasks', platformMenuItems)?.label).toBe('定时任务');
    expect(getMenuItemByPath('/platform/scheduled-tasks', platformMenuItems)).toMatchObject({
      requiredPermissions: [
        'scheduled-task:schedule:read',
        'scheduled-task:definition:read',
        'scheduled-task:trigger:read',
      ],
      permissionMode: 'all'
    });
    expect(getMenuItemByPath('/platform/http-endpoint-profiles', platformMenuItems)).toMatchObject({
      group: '运行与集成', requiredPermissions: ['http-client:profile:read'], permissionMode: 'all'
    });
    const messageQueue = platformMenuItems.find(item => item.path === '/platform/messaging');
    expect(messageQueue).toMatchObject({ label: '消息队列', group: '运行与集成', consoleArea: 'PLATFORM_CONFIG' });
    expect(messageQueue?.workspaceAreas?.map(({ path, permissionCode }) => [path, permissionCode])).toEqual([
      ['/platform/messaging/connections', 'messaging:connection:read'],
      ['/platform/messaging/bindings', 'messaging:binding:read'],
      ['/platform/messaging/subscriptions', 'messaging:subscription:read']
    ]);
    for (const permissionCode of ['messaging:connection:read', 'messaging:binding:read', 'messaging:subscription:read']) {
      expect(firstPlatformConfigPath(new Set([permissionCode]), new Set(), 'ADMIN')).toBe('/platform/messaging');
      expect(firstRuntimeCenterPath(new Set([permissionCode]), new Set(), 'ORGANIZATION')).toBeUndefined();
    }
    expect(getMenuItemByPath('/platform/compliance', platformMenuItems)?.permissionCode)
      .toBe('audit:operation-log:read');
    expect(getMenuItemByPath('/platform/async-jobs', platformMenuItems)).toMatchObject({
      key: 'async-jobs',
      label: '任务中心',
      group: '流程与任务',
      consoleArea: 'PLATFORM_CONFIG',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
      permissionCode: 'async-task:job:read'
    });
    expect(getMenuItemByPath('/platform/workflow-runs', platformMenuItems)).toMatchObject({
      key: 'workflow-runs',
      label: '工作流运行',
      group: '流程与任务',
      consoleArea: 'PLATFORM_CONFIG',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
      requiredPermissions: ['workflow:run:runtime-read', 'workflow:run:start'],
      permissionMode: 'any',
      actionPermissionCodes: ['workflow:run:dispatch', 'workflow:run:approval-decide']
    });
    expect(getMenuItemByPath('/platform/ai/invocations', platformMenuItems)).toMatchObject({
      key: 'ai-invocations',
      label: 'AI 调用',
      group: 'Agent 工作台',
      consoleArea: 'PLATFORM_CONFIG',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
      permissionCode: 'ai:invocation:read',
      actionPermissionCodes: ['ai:invocation:read-sensitive']
    });
    expect(getMenuItemByPath('/platform/ai/use-cases', platformMenuItems)).toMatchObject({
      key: 'ai-use-cases',
      label: 'AI 用例与提示词',
      group: 'Agent 工作台',
      consoleArea: 'PLATFORM_CONFIG',
      permissionCode: 'ai:use-case:read',
      actionPermissionCodes: [
        'ai:use-case:write',
        'ai:use-case:publish',
        'ai:use-case:disable'
      ]
    });
    expect(getMenuItemByPath('/platform/agents', platformMenuItems)).toMatchObject({
      key: 'agent-console',
      label: 'Agent 控制台',
      group: 'Agent 工作台',
      consoleArea: 'PLATFORM_CONFIG',
      allowedTenantTypes: ['ADMIN'],
      requiredPermissions: [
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
      permissionMode: 'any',
      actionPermissionCodes: [
        'agent:definition:manage',
        'agent:definition:publish',
        'agent:definition:enable',
        'agent:definition:disable',
        'agent:definition:security-retire',
        'agent:definition:delete',
        'agent:definition:unbind',
        'agent:capability:manage',
        'agent:capability:publish',
        'agent:capability:enable',
        'agent:capability:disable',
        'agent:capability:security-retire',
        'agent:capability:delete',
        'agent:run:cancel',
        'agent:approval:decide',
        'agent:skill:manage',
        'agent:skill:publish',
        'agent:skill:enable',
        'agent:skill:disable',
        'agent:skill:security-retire',
        'agent:skill:delete',
        'agent:mcp:manage',
        'agent:mcp:discover',
        'agent:mcp:publish',
        'agent:mcp:enable',
        'agent:mcp:disable',
        'agent:mcp:delete',
        'mcp:tool:add',
        'agent:policy:manage'
      ]
    });
    expect(platformMenuItems.find((item) => item.path === '/platform/agents')?.consoleAreas).toBeUndefined();
    expect(getMenuItemByPath('/platform/sandboxes', platformMenuItems)).toMatchObject({
      key: 'sandboxes',
      label: '沙箱运行时',
      group: '运行与集成',
      consoleArea: 'PLATFORM_CONFIG',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
      permissionCode: 'sandbox:instance:read',
      actionPermissionCodes: [
        'sandbox:instance:operate',
        'sandbox:operation:reconcile'
      ]
    });
    expect(getMenuItemByPath('/platform/file-parsing/requests', platformMenuItems)).toMatchObject({
      group: '文档与解析',
      consoleArea: 'PLATFORM_CONFIG',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
      requiredPermissions: ['file-parsing:request:read', 'file-parsing:request:debug'],
      permissionMode: 'any',
      actionPermissionCodes: [
        'file-parsing:request:debug',
        'file-parsing:request:read-sensitive',
        'file-parsing:request:review',
        'file-parsing:request:delete-candidate-item',
        'file-parsing:request:retry',
        'file-parsing:request:cancel'
      ]
    });
    expect(getMenuItemByPath('/platform/file-parsing/debug', platformMenuItems)).toMatchObject({ requiredPermissions: ['file-parsing:debug-case:manage', 'file-parsing:debug-run:execute', 'file-parsing:debug-result:read'], permissionMode: 'any' });
    expect(getMenuItemByPath('/platform/compliance', platformMenuItems)).toMatchObject({
      key: 'compliance',
      label: '合规与审计',
      group: '系统管理',
      consoleArea: 'PLATFORM_CONFIG',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
      permissionCode: 'audit:operation-log:read'
    });
    expect(getMenuItemByPath('/platform/file-parsing/profiles', platformMenuItems)).toMatchObject({
      group: '文档与解析',
      consoleArea: 'PLATFORM_CONFIG',
      permissionCode: 'file-parsing:profile:read',
      actionPermissionCodes: [
        'file-parsing:profile:write',
        'file-parsing:profile:publish',
        'file-parsing:profile:disable'
      ]
    });
    expect(getMenuItemByPath('/platform/file-parsing/tools', platformMenuItems)).toMatchObject({
      permissionCode: 'file-parsing:profile:read',
      actionPermissionCodes: ['file-parsing:tool-debug:execute', 'file-parsing:tool-debug:read']
    });
    expect(getMenuItemByPath('/platform/workflow-templates', platformMenuItems)).toMatchObject({
      key: 'workflow-templates',
      label: '工作流模板',
      group: '流程与任务',
      consoleArea: 'PLATFORM_CONFIG',
      requiredPermissions: ['workflow:template:edit', 'workflow:template:publish'],
      permissionMode: 'any'
    });
    expect(getMenuItemByPath('/platform/bi/datasets', platformMenuItems)).toMatchObject({
      group: '数据分析',
      permissionCode: 'bi:dataset:read',
      allowedTenantTypes: ['ADMIN']
    });
    expect(getMenuItemByPath('/platform/reports', platformMenuItems)).toMatchObject({
      group: '数据分析',
      permissionCode: 'report:definition:read',
      actionPermissionCodes: [
        'report:definition:write',
        'report:definition:publish',
        'report:execution:run',
        'report:execution:read',
        'report:execution:cancel',
        'report:snapshot:view',
        'report:snapshot:export',
        'report:snapshot:share',
        'report:operation:read',
        'report:operation:write'
      ],
      allowedTenantTypes: ['ADMIN']
    });
    expect(getMenuItemByPath('/platform/tenants', platformMenuItems)).toMatchObject({
      key: 'tenants',
      label: '租户管理',
      group: '系统管理',
      permissionCode: 'iam:tenant:*',
      requiredPermissions: ['iam:tenant:read', 'iam:tenant:*'],
      permissionMode: 'any',
      allowedTenantTypes: ['ADMIN'],
      actionPermissionCodes: ['iam:tenant:create', 'iam:tenant:update', 'iam:tenant:delete', 'iam:tenant:bind-user']
    });
    expect(getMenuItemByPath('/platform/tenant-app-initialization', platformMenuItems)).toMatchObject({
      key: 'tenant-app-initialization',
      label: '租户初始化',
      group: '系统管理',
      consoleArea: 'PLATFORM_CONFIG',
      permissionCode: 'iam:tenant-initialization:read',
      allowedTenantTypes: ['ADMIN'],
      actionPermissionCodes: ['iam:tenant-initialization:write', 'iam:tenant-initialization:run']
    });
    expect(getMenuItemByPath('/platform/permissions', platformMenuItems)).toMatchObject({
      group: '系统管理',
      consoleArea: 'PLATFORM_CONFIG',
      permissionCode: 'iam:permission:read'
    });
    expect(getMenuItemByPath('/platform/contracts', platformMenuItems)).toMatchObject({
      group: '通知与合同',
      consoleArea: 'PLATFORM_CONFIG',
      requiredPermissions: [
        'contract:template:read',
        'contract:signing-identity:read',
        'contract:instance:read'
      ]
    });
    expect(getMenuItemByPath('/platform/contracts/instances', platformMenuItems)).toMatchObject({
      key: 'contract-instances',
      label: '合同实例',
      group: '通知与合同',
      consoleArea: 'RUNTIME_CENTER',
      permissionCode: 'contract:instance:read',
      allowedTenantTypes: ['PLATFORM', 'ORGANIZATION']
    });
    expect(getMenuItemByPath('/platform/messages', platformMenuItems)).toMatchObject({
      label: '通知管理',
      group: '通知与合同',
      consoleArea: 'PLATFORM_CONFIG',
      permissionCode: 'notification:message:read'
    });
    expect(getMenuItemByPath('/platform/messages/records', platformMenuItems)).toMatchObject({
      key: 'message-records',
      label: '通知投递记录',
      group: '通知与合同',
      consoleArea: 'RUNTIME_CENTER',
      permissionCode: 'notification:message:read',
      allowedTenantTypes: ['PLATFORM', 'ORGANIZATION']
    });
    const credentials = platformMenuItems.find(item => item.path === '/platform/credentials');
    expect(credentials).toMatchObject({
      key: 'credentials', label: '凭据与外部账号', group: '运行与集成',
      consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER']
    });
    expect(credentials?.children).toBeUndefined();
    expect(credentials?.workspaceAreas?.map(area => area.permissionCode)).toEqual([
      'credential:record:read', 'credential:app-record:read', 'credential:platform-record:read',
      'external-automation:account:read'
    ]);
    expect(getMenuItemByPath('/platform/external-site-accounts', platformMenuItems)).toBeUndefined();
    expect(getMenuItemByPath('/platform/document-templates', platformMenuItems)).toMatchObject({
      group: '文档与解析',
      permissionCode: 'document:template:read'
    });
    expect(getMenuItemByPath('/platform/metadata-releases', platformMenuItems)).toMatchObject({
      group: '系统管理',
      consoleArea: 'PLATFORM_CONFIG'
    });
  });

  it('resolves BI nested routes to the platform parent menu', () => {
    expect(getMenuItemByPath('/platform/bi/datasets/101', platformMenuItems)?.path)
      .toBe('/platform/bi/datasets');
    expect(getMenuItemByPath('/platform/bi/semantics/dimensions/301', platformMenuItems)?.path)
      .toBe('/platform/bi/semantics');
    expect(getMenuItemByPath('/platform/bi/semantics/metrics/302', platformMenuItems)?.path)
      .toBe('/platform/bi/semantics');
    expect(getMenuItemByPath('/platform/bi/charts/501', platformMenuItems)?.path)
      .toBe('/platform/bi/charts');
    expect(getMenuItemByPath('/platform/bi/dashboards/701/designer', platformMenuItems)?.path)
      .toBe('/platform/bi/dashboards');
    expect(getMenuItemByPath('/platform/reports/901/designer', platformMenuItems)?.path)
      .toBe('/platform/reports');
    expect(getMenuItemByPath('/platform/reports/monthly-sales/viewer', platformMenuItems)?.path)
      .toBe('/platform/reports');
    expect(getMenuItemByPath('/platform/workflow-runs/9201/runtime', platformMenuItems)?.path)
      .toBe('/platform/workflow-runs');
    expect(getMenuItemByPath('/platform/workflow-templates/agent-onboarding/versions/2/designer', platformMenuItems)?.path)
      .toBe('/platform/workflow-templates');
  });

  it('shows the console entry when any first-phase read permission is present', () => {
    expect(canOpenPlatformConsole(new Set(['async-task:job:read']), new Set())).toBe(false);
    expect(canOpenPlatformConsole(new Set(['scheduled-task:schedule:read']), new Set())).toBe(false);
    expect(canOpenPlatformConsole(new Set([
      'scheduled-task:schedule:read',
      'scheduled-task:definition:read',
      'scheduled-task:trigger:read',
    ]), new Set())).toBe(false);
    expect(canOpenPlatformConsole(new Set(['async-task:job:read']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['async-task:job:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['workflow:run:runtime-read']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['workflow:run:runtime-read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['ai:invocation:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['agent:run:read']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['agent:definition:read']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['workflow:template:edit']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['workflow:template:edit']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['bi:dataset:read']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['bi:dataset:read']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['report:definition:read']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['report:definition:read']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['sample:object:read']), new Set(), 'ADMIN')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['iam:tenant:*']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['iam:tenant:read']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['iam:tenant:*']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['iam:permission:*']), new Set())).toBe(false);
    expect(canOpenPlatformConsole(new Set(['iam:permission:*']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['iam:permission:*']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['notification:message-template:read']), new Set())).toBe(false);
    expect(canOpenPlatformConsole(new Set(['notification:message-template:read']), new Set(), 'ADMIN')).toBe(false);
    expect(canOpenPlatformConsole(new Set(['notification:message:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['contract:instance:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(['external-automation:account:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(), new Set(['SUPER_ADMIN']), 'ORGANIZATION')).toBe(true);
    expect(canOpenPlatformConsole(new Set(), new Set(['SUPER_ADMIN']), 'ADMIN')).toBe(true);
  });

  it('separates admin-only platform config from tenant runtime center entries', () => {
    expect(canOpenPlatformConfig(new Set(['iam:permission:*']), new Set(), 'ADMIN')).toBe(true);
    expect(canOpenPlatformConfig(new Set(['iam:permission:*']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenPlatformConfig(new Set(), new Set(['SUPER_ADMIN']), 'ORGANIZATION')).toBe(false);
    expect(firstPlatformConfigPath(new Set(['iam:permission:*']), new Set(), 'ADMIN')).toBe('/platform/permissions');
    expect(firstPlatformConfigPath(new Set(['async-task:job:read']), new Set(), 'ORGANIZATION')).toBeUndefined();
    expect(firstPlatformConfigPath(new Set(['async-task:job:read']), new Set(), 'ADMIN')).toBe('/platform/async-jobs');
    expect(firstPlatformConfigPath(new Set(['workflow:template:publish']), new Set(), 'ADMIN'))
      .toBe('/platform/workflow-templates');
    expect(firstPlatformConfigPath(new Set(['external-automation:account:read']), new Set(), 'ADMIN'))
      .toBe('/platform/credentials');
    expect(firstPlatformConfigPath(new Set(['external-automation:account:read']), new Set(), 'ORGANIZATION'))
      .toBeUndefined();

    expect(canOpenRuntimeCenter(new Set(['async-task:job:read']), new Set(), 'ADMIN')).toBe(false);
    expect(canOpenRuntimeCenter(new Set(['async-task:job:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['workflow:run:runtime-read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['ai:invocation:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['agent:run:read']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(canOpenRuntimeCenter(new Set(['file-parsing:request:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['audit:operation-log:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['contract:instance:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['notification:message:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['external-automation:account:read']), new Set(), 'ORGANIZATION')).toBe(true);
    expect(canOpenRuntimeCenter(new Set(['iam:permission:*']), new Set(), 'ORGANIZATION')).toBe(false);
    expect(firstRuntimeCenterPath(new Set(['async-task:job:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/async-jobs');
    expect(firstRuntimeCenterPath(new Set(['workflow:run:start']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/workflow-runs');
    expect(firstRuntimeCenterPath(new Set(['workflow:run:runtime-read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/workflow-runs');
    expect(firstRuntimeCenterPath(new Set(['ai:invocation:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/ai/invocations');
    expect(firstRuntimeCenterPath(new Set(['agent:run:read']), new Set(), 'ORGANIZATION'))
      .toBeUndefined();
    expect(firstRuntimeCenterPath(new Set(['file-parsing:request:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/file-parsing/requests');
    expect(firstRuntimeCenterPath(new Set(['audit:operation-log:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/compliance');
    expect(firstRuntimeCenterPath(new Set(['contract:instance:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/contracts/instances');
    expect(firstRuntimeCenterPath(new Set(['notification:message:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/messages/records');
    expect(firstRuntimeCenterPath(new Set(['external-automation:account:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/credentials');
  });

  it('does not admit shared credentials into tenant runtime or admit a platform grant without SUPER_ADMIN', () => {
    expect(firstRuntimeCenterPath(new Set(['credential:app-record:read']), new Set(), 'ORGANIZATION')).toBeUndefined();
    expect(firstRuntimeCenterPath(new Set(['credential:record:read']), new Set(), 'ORGANIZATION')).toBe('/platform/credentials');
    expect(firstPlatformConfigPath(new Set(['credential:app-record:read']), new Set(), 'ADMIN')).toBe('/platform/credentials');
    expect(firstPlatformConfigPath(new Set(['credential:platform-record:read']), new Set(), 'ADMIN')).toBeUndefined();
  });

  it('picks the first visible platform path as the landing page', () => {
    expect(firstPlatformPath(new Set(['bi:chart:read']), new Set(), 'ADMIN'))
      .toBe('/platform/bi/charts');
    expect(firstPlatformPath(new Set(['scheduled-task:schedule:read', 'async-task:job:read']), new Set()))
      .toBeUndefined();
    expect(firstPlatformPath(new Set([
      'scheduled-task:schedule:read',
      'scheduled-task:definition:read',
      'scheduled-task:trigger:read',
      'async-task:job:read'
    ]), new Set()))
      .toBeUndefined();
    expect(firstPlatformPath(new Set(['scheduled-task:schedule:read', 'async-task:job:read']), new Set(), 'ADMIN'))
      .toBe('/platform/async-jobs');
    expect(firstPlatformPath(new Set([
      'scheduled-task:schedule:read',
      'scheduled-task:definition:read',
      'scheduled-task:trigger:read',
      'async-task:job:read'
    ]), new Set(), 'ADMIN'))
      .toBe('/platform/scheduled-tasks');
    expect(firstPlatformPath(new Set(['async-task:job:read']), new Set(), 'ORGANIZATION')).toBe('/platform/async-jobs');
    expect(firstPlatformPath(new Set(['workflow:run:runtime-read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/workflow-runs');
    expect(firstPlatformPath(new Set(['ai:invocation:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/ai/invocations');
    expect(firstPlatformPath(new Set(['agent:run:read']), new Set(), 'ORGANIZATION'))
      .toBeUndefined();
    expect(firstPlatformPath(new Set(['workflow:template:edit']), new Set(), 'ADMIN'))
      .toBe('/platform/workflow-templates');
    expect(firstPlatformPath(new Set(['contract:instance:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/contracts/instances');
    expect(firstPlatformPath(new Set(['external-automation:account:read']), new Set(), 'ORGANIZATION'))
      .toBe('/platform/credentials');
    expect(firstPlatformPath(new Set(['sample:object:read']), new Set(), 'ADMIN')).toBeUndefined();
  });
});

it('does not expose built-in services through their retired permission codes', () => {
  for (const permission of ['knowledge:document:read', 'knowledge:memory:read', 'agent:evaluation:review', 'agent:evaluation:read']) {
    expect(firstRuntimeCenterPath(new Set([permission, 'agent:approval:read']), new Set(), 'ORGANIZATION')).toBeUndefined();
  }
  expect(firstRuntimeCenterPath(new Set(['im:conversation:read', 'im:diagnostic:read']), new Set(), 'ORGANIZATION')).toBe('/platform/im/operations');
});
