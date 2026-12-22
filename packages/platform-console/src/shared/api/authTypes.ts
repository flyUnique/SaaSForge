export type TenantContext = {
  tenantId: string;
  tenantCode: string;
  tenantType: 'ADMIN' | 'PLATFORM' | 'ORGANIZATION';
  tenantName: string | null;
  tenantVersion: string;
};
export type AppContext = { appId: string; appCode: string; appName: string; appVersion: string };
export type AdminDataScope = { resourceCode: string; scopeType: string; bindingId: string | null };
export type BackendPrincipal = {
  principalType: 'SYS_USER' | 'CUSTOMER' | 'SYSTEM' | 'GRANT';
  principalId: string;
  displayName: string | null;
  userType: 'INTERNAL' | 'EXTERNAL' | null;
};
/** The sole /auth/me response contract. */
export type AuthMeResponse = {
  tenant: TenantContext;
  app: AppContext;
  principal: BackendPrincipal;
  roleCodes: string[];
  permissionCodes: string[];
  dataScopes: AdminDataScope[];
  primaryOrgId: string | null;
  orgIds: string[];
  positionIds: string[];
  traceId: string | null;
  authMethod: 'BEARER' | 'API_KEY' | 'SHARE_LINK' | 'SYSTEM_EXECUTION' | 'ANONYMOUS';
};
export type LoginRequest = { account: string; password: string };
export type AdminLoginPayload = LoginRequest & { clientCode: string };
export type TenantSelectionPayload = { selectionToken: string; tenantId: string; clientCode: string };
export type AuthRefreshPayload = { refreshToken: string; clientCode: string };
export type ChangeOwnPasswordRequest = { currentPassword: string; newPassword: string };
export type AuthTokenSession = {
  accessToken: string;
  accessTokenExpiresAt: string;
  refreshToken: string;
  refreshTokenExpiresAt: string;
  sessionId: string;
};
export type AuthenticatedLoginResponse = AuthTokenSession & { status: 'AUTHENTICATED'; tokenType: 'Bearer' };
export type TenantSelectionLoginResponse = {
  status: 'TENANT_SELECTION_REQUIRED';
  selectionToken: string;
  selectionTokenExpiresAt: string;
  tenants: TenantContext[];
};
export type LoginResponse = AuthenticatedLoginResponse | TenantSelectionLoginResponse;
export type AuthSession = AuthTokenSession & { me: AuthMeResponse };
export type LoginResult = { status: 'AUTHENTICATED'; session: AuthTokenSession; me?: AuthMeResponse } | TenantSelectionLoginResponse;
