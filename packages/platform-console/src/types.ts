import type { ReactNode } from 'react';
import type { MessagingKind } from './entities/messaging/types';
import type { AuthMeResponse, TenantContext } from './shared/api/authTypes';

export type PlatformTenantType = 'ADMIN' | 'PLATFORM' | 'ORGANIZATION';

export type PermissionCode = string;

export type PermissionMode = 'any' | 'all';

export type PermissionFallback = 'hide' | 'disabled' | 'forbidden' | 'tooltip';

export type PlatformConsoleArea = 'PLATFORM_CONFIG' | 'RUNTIME_CENTER';
export type CredentialWorkspaceTab = 'tenant' | 'app' | 'platform' | 'site';

export type PermissionRequirement = {
  permissions?: PermissionCode[];
  mode?: PermissionMode;
  fallback?: PermissionFallback;
};

export type PlatformConsoleMenuItem = {
  key: string;
  label: string;
  path: string;
  group: string;
  navigationOrder?: number;
  consoleArea: PlatformConsoleArea;
  consoleAreas?: PlatformConsoleArea[];
  icon: ReactNode;
  description: string;
  permissionCode?: string;
  requiredPermissions?: string[];
  permissionMode?: PermissionMode;
  actionPermissionCodes?: string[];
  allowedTenantTypes?: PlatformTenantType[];
  requiredRoles?: string[];
  credentialTab?: CredentialWorkspaceTab;
  messagingTab?: MessagingKind;
  workspaceAreas?: PlatformConsoleMenuItem[];
  children?: PlatformConsoleMenuItem[];
};

export type PlatformConsoleTenantContext = {
  tenantId: string;
  tenantCode: string;
  tenantType: PlatformTenantType;
  tenantName: string;
};

export type PlatformConsoleMe = AuthMeResponse;

export type PlatformConsoleAuthState = {
  me: PlatformConsoleMe | null;
  sessionVersion: string | null;
  availableTenants: TenantContext[];
  permissionsSet: Set<string>;
  rolesSet: Set<string>;
  logout: () => void;
  isInitializing: boolean;
  isSwitchingTenant: boolean;
  isAuthenticated: boolean;
  loadAvailableTenants: () => Promise<TenantContext[]>;
  switchTenant: (tenantId: string) => Promise<void>;
  refreshMe: () => Promise<AuthMeResponse | null>;
};

export type ChangeOwnPasswordRequest = {
  currentPassword: string;
  newPassword: string;
};
