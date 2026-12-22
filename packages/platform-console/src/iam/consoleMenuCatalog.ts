import catalog from './console-menus.json';
import type { CredentialWorkspaceTab, PlatformConsoleArea, PlatformTenantType } from '../types';
import type { CredentialRecordScope } from '../entities/credential/types';
import type { MessagingKind } from '../entities/messaging/types';

export type MenuDefinition = {
  key: string; label: string; path: string; group: string; icon: string; description: string;
  consoleArea?: PlatformConsoleArea; consoleAreas?: PlatformConsoleArea[]; navigationOrder?: number;
  permissionCode?: string; requiredPermissions?: string[]; permissionMode?: 'any' | 'all';
  actionPermissionCodes?: string[]; allowedTenantTypes?: PlatformTenantType[]; children?: MenuDefinition[];
  credentialTab?: CredentialWorkspaceTab; messagingTab?: MessagingKind; requiredRoles?: string[];
};

export const businessMenuDefinitions = catalog.businessMenus as MenuDefinition[];
const employeeRoleMenu = businessMenuDefinitions.find(menu => menu.key === 'rbac')!;
export const platformMenuDefinitions = [
  ...catalog.platformMenus,
  { ...employeeRoleMenu, path: '/platform/rbac', group: '系统管理', consoleArea: 'PLATFORM_CONFIG', allowedTenantTypes: ['ADMIN'] }
] as (MenuDefinition & { consoleArea: PlatformConsoleArea })[];

export function credentialPermissions(scope: CredentialRecordScope) {
  const area = platformMenuDefinitions.find(menu => menu.credentialTab === scope)!;
  const action = (suffix: string) => area.actionPermissionCodes!.find(code => code.endsWith(suffix))!;
  return {
    read: area.permissionCode!, write: action('record:write'), rotate: action('record:rotate'),
    disable: action('record:disable'), revoke: action('record:revoke'),
    bind: action('binding:write'), use: action('material:use')
  };
}
