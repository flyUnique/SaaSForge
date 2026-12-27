import {
  ApiOutlined,
  AppstoreAddOutlined,
  AuditOutlined,
  BankOutlined,
  BuildOutlined,
  ClockCircleOutlined,
  CloudServerOutlined,
  DashboardOutlined,
  FileProtectOutlined,
  FileSearchOutlined,
  FileTextOutlined,
  FormOutlined,
  KeyOutlined,
  LockOutlined,
  MailOutlined,
  PartitionOutlined,
  RobotOutlined,
  SafetyCertificateOutlined,
  SettingOutlined,
  SyncOutlined,
  TeamOutlined
} from '@ant-design/icons';
import { createElement } from 'react';
import type { MenuDefinition } from './iam/consoleMenuCatalog';
import { platformMenuDefinitions } from './iam/consoleMenuCatalog';

import {
  filterPlatformMenuItemsByPermissions,
  platformMenuPermissionRequirement
} from './permissions';
import type {
  PermissionRequirement,
  PlatformConsoleArea,
  PlatformConsoleMenuItem,
  PlatformTenantType
} from './types';

const menuIcons = { ApiOutlined, AppstoreAddOutlined, AuditOutlined, BankOutlined, BuildOutlined, ClockCircleOutlined, CloudServerOutlined, DashboardOutlined, FileProtectOutlined, FileSearchOutlined, FileTextOutlined, FormOutlined, KeyOutlined, LockOutlined, MailOutlined, PartitionOutlined, RobotOutlined, SafetyCertificateOutlined, SettingOutlined, SyncOutlined, TeamOutlined };

function menuIcon(icon: typeof ApiOutlined) {
  return createElement(icon, { 'aria-hidden': true });
}

export const platformMenuGroups = [
  { label: 'Agent 工作台', icon: menuIcon(RobotOutlined) },
  { label: '文档与解析', icon: menuIcon(FileTextOutlined) },
  { label: '流程与任务', icon: menuIcon(PartitionOutlined) },
  { label: '运行与集成', icon: menuIcon(CloudServerOutlined) },
  { label: '通知与合同', icon: menuIcon(FileProtectOutlined) },
  { label: '数据分析', icon: menuIcon(DashboardOutlined) },
  { label: '系统管理', icon: menuIcon(SettingOutlined) },
];

function decorateMenu(definition: MenuDefinition, parentArea: PlatformConsoleArea): PlatformConsoleMenuItem {
  const icon = menuIcons[definition.icon as keyof typeof menuIcons];
  if (!icon) throw new Error(`Unknown menu icon: ${definition.icon}`);
  const consoleArea = definition.consoleArea ?? parentArea;
  return { ...definition, consoleArea, icon: menuIcon(icon),
    children: definition.children?.map(child => decorateMenu(child, consoleArea)) };
}

export const CREDENTIAL_WORKSPACE_PATH = '/platform/credentials';
export const CREDENTIAL_WORKSPACE_LABEL = '凭据与外部账号';
const credentialAreas = platformMenuDefinitions
  .filter(definition => definition.credentialTab)
  .map(definition => decorateMenu(definition, definition.consoleArea));

export const MESSAGING_WORKSPACE_PATH = '/platform/messaging';
export const MESSAGING_WORKSPACE_LABEL = '消息队列';
const messagingAreas = platformMenuDefinitions
  .filter(definition => definition.messagingTab)
  .map(definition => decorateMenu(definition, definition.consoleArea));

export const platformMenuItems: PlatformConsoleMenuItem[] = platformMenuDefinitions.flatMap(definition => {
  if (definition.messagingTab) {
    if (definition.messagingTab !== 'connections') return [];
    return [{
      key: 'messaging', label: MESSAGING_WORKSPACE_LABEL, path: MESSAGING_WORKSPACE_PATH, group: definition.group,
      description: '维护消息集群、发送目标和消费订阅', icon: menuIcon(ApiOutlined),
      consoleArea: definition.consoleArea, workspaceAreas: messagingAreas
    }];
  }
  if (!definition.credentialTab) return [decorateMenu(definition, definition.consoleArea)];
  if (definition.credentialTab !== 'tenant') return [];
  return [{
    key: 'credentials', label: CREDENTIAL_WORKSPACE_LABEL, path: CREDENTIAL_WORKSPACE_PATH, group: definition.group,
    description: '维护认证材料与外部站点账号', icon: menuIcon(KeyOutlined),
    consoleArea: 'PLATFORM_CONFIG', consoleAreas: ['PLATFORM_CONFIG', 'RUNTIME_CENTER'],
    workspaceAreas: credentialAreas
  }];
});

export function visibleCredentialWorkspaceTabs(permissions: Set<string>, roles: Set<string>, tenantType?: PlatformTenantType) {
  const area = tenantType === 'ADMIN' ? 'PLATFORM_CONFIG' : 'RUNTIME_CENTER';
  return filterPlatformMenuItemsByPermissions(credentialAreas, permissions, roles, tenantType, area);
}

export function visibleMessagingWorkspaceTabs(permissions: Set<string>, roles: Set<string>, tenantType?: PlatformTenantType) {
  return filterPlatformMenuItemsByPermissions(messagingAreas, permissions, roles, tenantType, 'PLATFORM_CONFIG');
}

export function getPlatformMenuItemByPath(pathname: string, items = platformMenuItems) {
  return items.find((item) => item.path === pathname)
    ?? items.find(item => item.workspaceAreas?.some(area => area.path === pathname))
    ?? findDynamicPlatformMenuItem(pathname, items);
}

export function canOpenPlatformConsole(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType
) {
  return visiblePlatformMenuItems(permissions, roles, tenantType).length > 0;
}

export function canOpenPlatformConfig(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType
) {
  return visiblePlatformMenuItems(permissions, roles, tenantType, 'PLATFORM_CONFIG').length > 0;
}

export function canOpenRuntimeCenter(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType
) {
  return visiblePlatformMenuItems(permissions, roles, tenantType, 'RUNTIME_CENTER').length > 0;
}

export function firstPlatformPath(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType
) {
  return visiblePlatformMenuItems(permissions, roles, tenantType)[0]?.path;
}

export function firstPlatformConfigPath(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType
) {
  return visiblePlatformMenuItems(permissions, roles, tenantType, 'PLATFORM_CONFIG')[0]?.path;
}

export function firstRuntimeCenterPath(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType
) {
  return visiblePlatformMenuItems(permissions, roles, tenantType, 'RUNTIME_CENTER')[0]?.path;
}

export function getPlatformMenuPermission(path: string): PermissionRequirement | undefined {
  const item = getPlatformMenuItemByPath(path);
  if (!item) return undefined;
  const area = item.path !== path ? item.workspaceAreas?.find(child => child.path === path) : undefined;
  return platformMenuPermissionRequirement(area ?? item);
}

function visiblePlatformMenuItems(
  permissions: Set<string>,
  roles: Set<string>,
  tenantType?: PlatformTenantType,
  consoleArea?: PlatformConsoleArea
) {
  return filterPlatformMenuItemsByPermissions(platformMenuItems, permissions, roles, tenantType, consoleArea);
}

function findDynamicPlatformMenuItem(pathname: string, items: PlatformConsoleMenuItem[]) {
  const dynamicParentPath = dynamicPlatformParentPath(pathname);
  return dynamicParentPath ? items.find((item) => item.path === dynamicParentPath) : undefined;
}

function dynamicPlatformParentPath(pathname: string) {
  if (/^\/platform\/file-parsing\/profiles\/[^/]+(?:\/editor)?$/.test(pathname)) {
    return '/platform/file-parsing/profiles';
  }
  if (/^\/platform\/bi\/data-exchange\/(?:sources|queries|templates)\/[^/]+$/.test(pathname)) {
    return '/platform/bi/data-exchange';
  }
  if (/^\/platform\/bi\/datasets\/[^/]+$/.test(pathname)) {
    return '/platform/bi/datasets';
  }
  if (/^\/platform\/bi\/semantics\/(?:dimensions|metrics)\/[^/]+$/.test(pathname)) {
    return '/platform/bi/semantics';
  }
  if (/^\/platform\/bi\/charts\/[^/]+$/.test(pathname)) {
    return '/platform/bi/charts';
  }
  if (/^\/platform\/bi\/dashboards\/[^/]+\/designer$/.test(pathname)) {
    return '/platform/bi/dashboards';
  }
  if (/^\/platform\/reports\/[^/]+\/(?:designer|published-designer|viewer)$/.test(pathname)) {
    return '/platform/reports';
  }
  if (/^\/platform\/reports\/snapshots\/[^/]+\/viewer$/.test(pathname)) {
    return '/platform/reports';
  }
  if (/^\/platform\/metadata-releases\/installations\/[^/]+$/.test(pathname)) {
    return '/platform/metadata-releases';
  }
  if (/^\/platform\/workflow-runs\/[^/]+\/runtime$/.test(pathname)) {
    return '/platform/workflow-runs';
  }
  if (/^\/platform\/workflow-templates\/[^/]+\/versions\/[^/]+\/designer$/.test(pathname)) {
    return '/platform/workflow-templates';
  }
  if (/^\/platform\/agents\/[^/]+\/studio$/.test(pathname)) {
    return '/platform/agents';
  }
  return undefined;
}
