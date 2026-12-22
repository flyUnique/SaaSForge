import { internalId as validateInternalId } from './strictValues';
import * as w from './wire';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type IamPermissionArea = 'BUSINESS' | 'PLATFORM_CONFIG';
export type IamRolePermissionMenu = {
  directoryName: string; menuKey: string; menuName: string;
  menuPermissionCodes: string[]; actionPermissionCodes: string[]; children?: IamRolePermissionMenu[];
};
export type IamRoleMenuPermissionView = {
  area: IamPermissionArea; revision: string; menus: IamRolePermissionMenu[]; permissions: IamPermission[]; permissionIds: string[];
};

export type IamUserStatus = 'ACTIVE' | 'DISABLED' | 'LOCKED';
export type IamApiKeyType = 'SHORT_TERM' | 'SCENARIO' | 'NO_EXPIRY';
export type IamApiKeyStatus = 'ACTIVE' | 'DISABLED' | 'SUSPICIOUS' | 'REVOKED' | 'EXPIRED';
export type IamManagedTenantType = 'ADMIN' | 'PLATFORM' | 'ORGANIZATION';
export type IamManagedTenantStatus = 'ACTIVE' | 'DISABLED' | 'SUSPENDED';
export type IamPermissionMetadataScope = 'GLOBAL' | 'APP' | 'TENANT';

export type IamManagedTenantApp = {
  appId: string;
  appCode: string;
  appName: string;
  status: string;
};

export type IamManagedTenant = {
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  tenantType: IamManagedTenantType;
  status: IamManagedTenantStatus;
  isolationMode: 'SHARED_SCHEMA';
  builtin: boolean;
  apps: IamManagedTenantApp[];
  createdAt: string;
  updatedAt: string;
};

export type IamTenantCandidate = {
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  available: boolean;
};

export type IamAppCatalogItem = {
  appId: string;
  appCode: string;
  appName: string;
  status: 'ACTIVE' | 'DISABLED';
};

export type CreateManagedTenantPayload = {
  tenantCode: string;
  tenantName: string;
  tenantType: Exclude<IamManagedTenantType, 'ADMIN'>;
  status?: IamManagedTenantStatus;
  appIds: string[];
};

export type UpdateManagedTenantPayload = {
  tenantName: string;
  // An existing built-in tenant must retain ADMIN on update. Creation still excludes it.
  tenantType: IamManagedTenantType;
  status: IamManagedTenantStatus;
  appIds: string[];
};

export type IamManagedTenantUser = {
  userId: string;
  username: string;
  displayName: string;
  userType: 'INTERNAL' | 'EXTERNAL';
  boundAt: string;
};

export type IamManagedTenantUserCandidate = {
  userId: string;
  username: string;
  displayName: string;
  userType: IamManagedTenantUser['userType'];
  bound: boolean;
  boundAt?: string;
};

export type IamRole = {
  tenantId: string;
  roleId: string;
  roleCode: string;
  roleName: string;
  userType: 'INTERNAL' | 'EXTERNAL';
  status: 'ACTIVE' | 'DISABLED';
  description?: string;
  createdAt: string;
  updatedAt: string;
};

export type IamPermission = {
  tenantId?: string;
  appId?: string;
  metadataScope?: IamPermissionMetadataScope;
  permissionId: string;
  permissionCode: string;
  permissionName: string;
  permissionType: 'API' | 'MENU' | 'BUTTON' | 'DATA' | 'FILE';
  resourceCode: string;
  actionCode: string;
  status: 'ACTIVE' | 'DISABLED';
  apiKeyEnabled?: boolean;
  apiKeyRiskLevel?: 'LOW' | 'MEDIUM' | 'HIGH' | 'FORBIDDEN';
  description?: string;
  createdAt: string;
  updatedAt: string;
};

export type IamPermissionPayload = {
  permissionCode: string;
  permissionName: string;
  permissionType: IamPermission['permissionType'];
  resourceCode: string;
  actionCode: string;
  apiKeyEnabled?: boolean;
  apiKeyRiskLevel?: IamPermission['apiKeyRiskLevel'];
  description?: string;
};

export type IamPermissionUpdatePayload = {
  permissionCode?: string;
  permissionName?: string;
  permissionType?: IamPermission['permissionType'];
  resourceCode?: string;
  actionCode?: string;
  apiKeyEnabled?: boolean;
  apiKeyRiskLevel?: IamPermission['apiKeyRiskLevel'];
  description?: string;
};

export type IamOrgUnit = {
  tenantId: string;
  orgId: string;
  parentId?: string;
  orgCode: string;
  orgName: string;
  orgType: 'PLATFORM' | 'DEPARTMENT';
  path: string;
  level: number;
  sortNo: number;
  leaderUserId?: string;
  status: 'ACTIVE' | 'DISABLED';
  createdAt: string;
  updatedAt: string;
  leader?: IamOrganizationLeader | null;
};

export type IamOrganizationLeader = {
  userId: string;
  displayName?: string;
  username?: string;
};

export type IamPosition = {
  tenantId: string;
  positionId: string;
  positionCode: string;
  positionName: string;
  orgId: string;
  status: 'ACTIVE' | 'DISABLED';
  description?: string;
  createdAt: string;
  updatedAt: string;
};

export type IamOrgMember = {
  tenantId: string;
  memberId: string;
  orgId: string;
  userId: string;
  positionId?: string;
  primaryMember: boolean;
  leader: boolean;
  status: 'ACTIVE' | 'INACTIVE';
  effectiveFrom?: string;
  effectiveTo?: string;
  createdAt: string;
  updatedAt: string;
};

export type IamEmployeeOrganizationMembership = {
  orgId: string;
  orgName: string;
  positionId?: string;
  positionName?: string;
  primaryMember: boolean;
  leader: boolean;
};

export type IamEmployeeOrganization = {
  userId: string;
  username?: string;
  mobile?: string;
  email?: string;
  displayName?: string;
  status: IamUserStatus;
  organizationMemberships: IamEmployeeOrganizationMembership[];
  primaryOrganization?: IamEmployeeOrganizationMembership | null;
};

export type IamEmployee = {
  tenantId: string;
  userId: string;
  userType: 'INTERNAL';
  username?: string;
  mobile?: string;
  email?: string;
  displayName?: string;
  status: 'ACTIVE' | 'DISABLED';
  createdAt: string;
  updatedAt: string;
};

export type IamEmployeeDetail = {
  employee: IamEmployeeOrganization;
  roles: IamRole[];
};

export type IamRoleUser = {
  userId: string;
  username?: string;
  displayName?: string;
  userType: IamRole['userType'];
  status: IamUserStatus;
  primaryOrganizationName?: string;
};

export type IamDataScope = {
  dataScopeId: string;
  tenantId: string;
  resourceCode: string;
  scopeType: 'ALL' | 'DEPARTMENT' | 'SELF' | 'ASSIGNED';
  bindingType?: string;
  bindingId?: string;
  description?: string;
};

export type IamTenantAppInitializationTemplateStatus = 'ACTIVE' | 'DISABLED';
export type IamTenantAppInitializationVersionStatus = 'DRAFT' | 'PUBLISHED' | 'DISABLED';
export type IamTenantAppInitializationExecutionStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';
export type IamPrincipalType = 'SYS_USER' | 'CUSTOMER' | 'GRANT' | 'ANONYMOUS' | 'SYSTEM';

export type IamTenantAppInitializationRoleDefinition = {
  roleCode: string;
  roleName: string;
  userType: IamRole['userType'];
  description?: string;
};

export type IamTenantAppInitializationDataScopeDefinition = {
  resourceCode: string;
  scopeType: IamDataScope['scopeType'];
  bindingType?: string;
  bindingId?: string;
  description?: string;
};

export type IamTenantAppInitializationRolePermissionGrantDefinition = {
  roleCode: string;
  permissionCode: string;
};

export type IamTenantAppInitializationRoleDataScopeGrantDefinition = {
  roleCode: string;
  resourceCode: string;
  scopeType: IamDataScope['scopeType'];
  bindingType?: string;
  bindingId?: string;
};

export type IamTenantAppInitializationTemplate = {
  templateId: string;
  appId: string;
  templateCode: string;
  templateName: string;
  status: IamTenantAppInitializationTemplateStatus;
  activeVersionId?: string;
  description?: string;
  createdByType: IamPrincipalType;
  createdById?: string;
  updatedByType: IamPrincipalType;
  updatedById?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: number;
};

export type IamTenantAppInitializationTemplateVersion = {
  versionId: string;
  templateId: string;
  appId: string;
  versionNo: number;
  status: IamTenantAppInitializationVersionStatus;
  description?: string;
  roles: IamTenantAppInitializationRoleDefinition[];
  dataScopes: IamTenantAppInitializationDataScopeDefinition[];
  rolePermissionGrants: IamTenantAppInitializationRolePermissionGrantDefinition[];
  roleDataScopeGrants: IamTenantAppInitializationRoleDataScopeGrantDefinition[];
  createdByType: IamPrincipalType;
  createdById?: string;
  createdAt: string;
  publishedAt?: string;
};

export type IamTenantAppInitializationExecution = {
  executionId: string;
  tenantId: string;
  appId: string;
  templateId: string;
  templateVersionId: string;
  status: IamTenantAppInitializationExecutionStatus;
  triggerMode: string;
  asyncJobId?: string;
  idempotencyKey: string;
  summary: Record<string, unknown>;
  errorSummary?: string;
  triggeredByType: IamPrincipalType;
  triggeredById?: string;
  startedAt?: string;
  finishedAt?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: number;
};

export type CreateTenantAppInitializationTemplatePayload = {
  appId: string;
  templateCode: string;
  templateName: string;
  description?: string;
};

export type PublishTenantAppInitializationVersionPayload = {
  description?: string;
  roles: IamTenantAppInitializationRoleDefinition[];
  dataScopes: IamTenantAppInitializationDataScopeDefinition[];
  rolePermissionGrants: IamTenantAppInitializationRolePermissionGrantDefinition[];
  roleDataScopeGrants: IamTenantAppInitializationRoleDataScopeGrantDefinition[];
};

export type IamApiKey = {
  tenantId: string;
  apiKeyId: string;
  userId: string;
  keyName: string;
  keyPrefix: string;
  keyLast4: string;
  keyType: IamApiKeyType;
  scenarioCode?: string;
  noExpiryReason?: string;
  status: IamApiKeyStatus;
  permissionCodes: string[];
  allowedIpCidrs: string[];
  expiresAt?: string;
  lastUsedAt?: string;
  lastUsedIp?: string;
  lastFailedAt?: string;
  lastRiskAt?: string;
  riskLevel?: 'LOW' | 'MEDIUM' | 'HIGH';
  riskSummary?: string;
  failureCount: number;
  resetCount: number;
  lastResetAt?: string;
  createdBy?: string;
  createdAt: string;
  updatedAt: string;
  revokedAt?: string;
  revokedBy?: string;
};

export type CreateIamApiKeyPayload = {
  keyName: string;
  keyType: IamApiKeyType;
  scenarioCode?: string;
  noExpiryReason?: string;
  permissionCodes: string[];
  allowedIpCidrs: string[];
  expiresAt?: string;
};

export type UpdateIamApiKeyPayload = {
  keyName?: string;
  permissionCodes?: string[];
  allowedIpCidrs?: string[];
  expiresAt?: string;
};

export type IamApiKeySecretResponse = {
  apiKey: IamApiKey;
  rawApiKey: string;
};

export async function listManagedTenants() {
  return requestJson<unknown>('/iam/tenants').then(w.list(parseIamManagedTenant));
}

export async function searchManagedTenantCandidates(
  query: PageQuery & { keyword?: string; ids?: string[] }
): Promise<PageResult<IamTenantCandidate>> {
  const params = toPageQuerySearchParams(query);
  if (query.keyword?.trim()) params.set('keyword', query.keyword.trim());
  if (query.ids?.length) params.set('ids', query.ids.join(','));
  const response = await requestJson<unknown>(`/iam/tenants/candidates?${params.toString()}`);
  return parsePageResult(response, (item) => {
    const raw = item as Partial<IamTenantCandidate> | null;
    if (!raw || !validInternalId(raw.tenantId)
      || typeof raw.tenantCode !== 'string' || typeof raw.tenantName !== 'string' || typeof raw.available !== 'boolean') {
      throw new Error('Invalid tenant candidate');
    }
    return raw as IamTenantCandidate;
  });
}

export async function listIamApps() {
  return requestJson<unknown>('/iam/apps').then(w.list(parseIamAppCatalogItem));
}

export async function createManagedTenant(payload: CreateManagedTenantPayload) {
  return requestJson<unknown>('/iam/tenants', {
    method: 'POST',
    body: JSON.stringify(payload)
  }).then(parseIamManagedTenant);
}

export async function updateManagedTenant(tenantId: string, payload: UpdateManagedTenantPayload) {
  return requestJson<unknown>(`/iam/tenants/${tenantId}`, {
    method: 'PUT',
    body: JSON.stringify(payload)
  }).then(parseIamManagedTenant);
}

export async function deleteManagedTenant(tenantId: string) {
  return requestJson<void>(`/iam/tenants/${tenantId}`, {
    method: 'DELETE'
  });
}

export async function listManagedTenantUsers(tenantId: string) {
  return requestJson<unknown>(`/iam/tenants/${encodeURIComponent(validateInternalId(tenantId))}/users`).then(w.list(parseIamManagedTenantUser));
}

export async function searchManagedTenantUserCandidates(
  tenantId: string,
  query: PageQuery & { keyword?: string }
): Promise<PageResult<IamManagedTenantUserCandidate>> {
  const params = toPageQuerySearchParams(query);
  if (query.keyword?.trim()) {
    params.set('keyword', query.keyword.trim());
  }
  const response = await requestJson<unknown>(
    `/iam/tenants/${encodeURIComponent(validateInternalId(tenantId))}/user-candidates?${params.toString()}`
  );
  return parsePageResult(response, parseIamManagedTenantUserCandidate);
}

export async function bindManagedTenantUsers(
  tenantId: string,
  userIds: string[],
  options?: { grantSuperAdmin?: boolean }
) {
  return requestJson<void>(`/iam/tenants/${encodeURIComponent(validateInternalId(tenantId))}/users`, {
    method: 'POST',
    body: JSON.stringify({
      userIds,
      grantSuperAdmin: options?.grantSuperAdmin === true
    })
  });
}

export async function unbindManagedTenantUser(tenantId: string, userId: string) {
  return requestJson<void>(
    `/iam/tenants/${encodeURIComponent(validateInternalId(tenantId))}/users/${encodeURIComponent(validateInternalId(userId))}`,
    { method: 'DELETE' }
  );
}

export async function listRoles() {
  return requestJson<unknown>('/iam/roles').then(w.list(parseIamRole));
}

export async function listApiKeys() {
  return requestJson<unknown>('/security/api-keys').then(w.list(parseIamApiKey));
}

export async function createApiKey(values: CreateIamApiKeyPayload) {
  return requestJson<unknown>('/security/api-keys', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamApiKeySecretResponse);
}

export async function updateApiKey(apiKeyId: string, values: UpdateIamApiKeyPayload) {
  return requestJson<unknown>(`/security/api-keys/${apiKeyId}`, {
    method: 'PATCH',
    body: JSON.stringify(values)
  }).then(parseIamApiKey);
}

export async function resetApiKey(apiKeyId: string, values?: { expiresAt?: string }) {
  return requestJson<unknown>(`/security/api-keys/${apiKeyId}/reset`, {
    method: 'POST',
    ...(values ? { body: JSON.stringify(values) } : {})
  }).then(parseIamApiKeySecretResponse);
}

export async function disableApiKey(apiKeyId: string) {
  return requestJson<void>(`/security/api-keys/${apiKeyId}/disable`, {
    method: 'PATCH'
  });
}

export async function enableApiKey(apiKeyId: string) {
  return requestJson<void>(`/security/api-keys/${apiKeyId}/enable`, {
    method: 'PATCH'
  });
}

export async function revokeApiKey(apiKeyId: string) {
  return requestJson<void>(`/security/api-keys/${apiKeyId}/revoke`, {
    method: 'PATCH'
  });
}

export async function createRole(values: {
  roleCode: string;
  roleName: string;
  userType: IamRole['userType'];
  description?: string;
}) {
  return requestJson<unknown>('/iam/roles', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamRole);
}

export async function deleteRole(roleId: string) {
  return requestJson<void>(`/iam/roles/${encodeURIComponent(validateInternalId(roleId))}`, {
    method: 'DELETE'
  });
}

export async function listPermissions(query?: { permissionType?: IamPermission['permissionType'] }) {
  const searchParams = new URLSearchParams();
  if (query?.permissionType) {
    searchParams.set('permissionType', query.permissionType);
  }
  const search = searchParams.toString();
  return requestJson<unknown>(`/iam/permissions${search ? `?${search}` : ''}`).then(w.list(parseIamPermission));
}

export async function listTenantAppInitializationTemplates(appId: string) {
  const params = new URLSearchParams({ appId });
  return requestJson<unknown>(
    `/iam/tenant-app-initialization/templates?${params.toString()}`
  ).then(w.list(parseIamTenantAppInitializationTemplate));
}

export async function createTenantAppInitializationTemplate(
  values: CreateTenantAppInitializationTemplatePayload
) {
  return requestJson<unknown>('/iam/tenant-app-initialization/templates', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamTenantAppInitializationTemplate);
}

export async function listTenantAppInitializationTemplateVersions(templateId: string) {
  return requestJson<unknown>(
    `/iam/tenant-app-initialization/templates/${encodeURIComponent(validateInternalId(templateId))}/versions`
  ).then(w.list(parseIamTenantAppInitializationTemplateVersion));
}

export async function publishTenantAppInitializationVersion(
  templateId: string,
  values: PublishTenantAppInitializationVersionPayload
) {
  return requestJson<unknown>(
    `/iam/tenant-app-initialization/templates/${encodeURIComponent(validateInternalId(templateId))}/versions`,
    {
      method: 'POST',
      body: JSON.stringify(values)
    }
  ).then(parseIamTenantAppInitializationTemplateVersion);
}

export async function activateTenantAppInitializationTemplateVersion(templateId: string, versionId: string) {
  return requestJson<unknown>(
    `/iam/tenant-app-initialization/templates/${encodeURIComponent(validateInternalId(templateId))}/versions/${encodeURIComponent(validateInternalId(versionId))}/activate`,
    {
      method: 'POST'
    }
  ).then(parseIamTenantAppInitializationTemplateVersion);
}



export async function listTenantAppInitializationPermissions(query: {
  appId: string;
  permissionType?: IamPermission['permissionType'];
}) {
  const params = new URLSearchParams({ appId: query.appId });
  if (query.permissionType) {
    params.set('permissionType', query.permissionType);
  }
  return requestJson<unknown>(`/iam/tenant-app-initialization/permissions?${params.toString()}`).then(w.list(parseIamPermission));
}

export async function submitTenantAppInitializationExecution(values: { tenantId: string; appId: string }) {
  return requestJson<unknown>('/iam/tenant-app-initialization/executions', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamTenantAppInitializationExecution);
}

export async function getTenantAppInitializationExecution(executionId: string) {
  return requestJson<unknown>(
    `/iam/tenant-app-initialization/executions/${encodeURIComponent(validateInternalId(executionId))}`
  ).then(parseIamTenantAppInitializationExecution);
}

export async function createPermission(values: IamPermissionPayload) {
  return requestJson<unknown>('/iam/permissions', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamPermission);
}

export async function updatePermission(permissionId: string, values: IamPermissionUpdatePayload) {
  return requestJson<unknown>(`/iam/permissions/${permissionId}`, {
    method: 'PUT',
    body: JSON.stringify(values)
  }).then(parseIamPermission);
}

export async function listRolePermissions(roleId: string) {
  return requestJson<unknown>(`/iam/roles/${roleId}/permissions`).then(w.list(parseIamPermission));
}

export async function replaceRolePermissions(roleId: string, permissionIds: string[], area: IamPermissionArea, expectedRevision: string) {
  return requestJson<void>(`/iam/roles/${encodeURIComponent(validateInternalId(roleId))}/permissions`, {
    method: 'POST',
    body: JSON.stringify({ permissionIds, area, expectedRevision })
  });
}

export async function replaceUserRoles(userId: string, roleIds: string[]) {
  return requestJson<void>(`/iam/users/${userId}/roles`, {
    method: 'POST',
    body: JSON.stringify({ roleIds })
  });
}

export async function listOrgUnits() {
  return requestJson<unknown>('/iam/org-units').then(w.list(parseIamOrgUnit));
}

export async function createOrgUnit(values: {
  parentId?: string;
  orgName: string;
  orgType?: IamOrgUnit['orgType'];
  leaderUserId?: string;
}) {
  return requestJson<unknown>('/iam/org-units', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamOrgUnit);
}

export async function updateOrgUnit(orgId: string, values: {
  orgName: string;
  orgType: IamOrgUnit['orgType'];
  leaderUserId?: string;
}) {
  return requestJson<unknown>(`/iam/org-units/${orgId}`, {
    method: 'PUT',
    body: JSON.stringify(values)
  }).then(parseIamOrgUnit);
}

export async function createPosition(values: {
  orgId: string;
  positionCode: string;
  positionName: string;
  description?: string;
}) {
  return requestJson<unknown>('/iam/positions', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamPosition);
}

export async function assignOrgMember(values: {
  orgId: string;
  userId: string;
  positionId?: string;
  primaryMember: boolean;
  leader: boolean;
}) {
  return requestJson<unknown>('/iam/org-members', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamOrgMember);
}

export async function listOrgMembers(orgId: string) {
  return requestJson<unknown>(`/iam/org-units/${orgId}/members`).then(w.list(parseIamOrgMember));
}

export async function listEmployeeOrganizations(
  query: PageQuery & { orgId?: string }
): Promise<PageResult<IamEmployeeOrganization>> {
  const params = toPageQuerySearchParams(query);
  if (query.orgId) {
    params.set('orgId', query.orgId);
  }
  const response = await requestJson<unknown>(`/iam/employees?${params.toString()}`);
  return parsePageResult(response, parseIamEmployeeOrganization);
}

export async function createEmployee(values: {
  orgId: string;
  positionId?: string;
  username: string;
  mobile?: string;
  email?: string;
  password: string;
  displayName: string;
}) {
  return requestJson<unknown>('/iam/employees', {
    method: 'POST',
    body: JSON.stringify(values)
  }).then(parseIamEmployee);
}

export async function updateEmployee(userId: string, values: {
  mobile?: string;
  email?: string;
  displayName: string;
}) {
  return requestJson<unknown>(`/iam/employees/${userId}`, {
    method: 'PUT',
    body: JSON.stringify(values)
  }).then(parseIamEmployee);
}

export async function deleteEmployee(userId: string) {
  return requestJson<void>(`/iam/employees/${userId}`, {
    method: 'DELETE'
  });
}

export async function getEmployeeDetail(userId: string) {
  return requestJson<unknown>(`/iam/employees/${userId}`).then(parseIamEmployeeDetail);
}

export async function listRoleEmployees(
  roleId: string,
  query: PageQuery
): Promise<PageResult<IamEmployeeOrganization>> {
  const params = toPageQuerySearchParams(query);
  const response = await requestJson<unknown>(`/iam/roles/${roleId}/employees?${params.toString()}`);
  return parsePageResult(response, parseIamEmployeeOrganization);
}

export async function listRoleUsers(
  roleId: string,
  query: PageQuery & { keyword?: string }
): Promise<PageResult<IamRoleUser>> {
  const params = toPageQuerySearchParams(query);
  if (query.keyword) {
    params.set('keyword', query.keyword);
  }
  const response = await requestJson<unknown>(`/iam/roles/${roleId}/users?${params.toString()}`);
  return parsePageResult(response, parseIamRoleUser);
}

export async function listAssignableRoleUsers(
  roleId: string,
  query: PageQuery & { keyword?: string }
): Promise<PageResult<IamRoleUser>> {
  const params = toPageQuerySearchParams(query);
  if (query.keyword) {
    params.set('keyword', query.keyword);
  }
  const response = await requestJson<unknown>(`/iam/roles/${roleId}/assignable-users?${params.toString()}`);
  return parsePageResult(response, parseIamRoleUser);
}

export async function addRoleUsers(roleId: string, userIds: string[]) {
  return requestJson<void>(`/iam/roles/${roleId}/users`, {
    method: 'POST',
    body: JSON.stringify({ userIds })
  });
}

export async function removeRoleUser(roleId: string, userId: string) {
  return requestJson<void>(`/iam/roles/${roleId}/users/${userId}`, {
    method: 'DELETE'
  });
}

export async function setPrimaryOrgMember(userId: string, orgId: string) {
  return requestJson<void>(`/iam/employees/${userId}/organizations/${orgId}/primary`, {
    method: 'PUT'
  });
}

export async function removeOrgMember(userId: string, orgId: string) {
  return requestJson<void>(`/iam/employees/${userId}/organizations/${orgId}`, {
    method: 'DELETE'
  });
}

export async function listDataScopes() {
  return requestJson<unknown>('/iam/data-scopes').then(w.list(parseIamDataScope));
}

export async function listRoleDataScopeIds(roleId: string) {
  return requestJson<unknown>(`/iam/roles/${roleId}/data-scopes`).then(w.list(w.id));
}

export async function replaceRoleDataScopes(roleId: string, {
  dataScopeIds, expectedDataScopeIds
}: { dataScopeIds: string[]; expectedDataScopeIds: string[] }) {
  return requestJson<void>(`/iam/roles/${roleId}/data-scopes`, {
    method: 'PUT',
    body: JSON.stringify({ dataScopeIds, expectedDataScopeIds })
  });
}

function parseRolePermissionMenu(value: unknown): IamRolePermissionMenu {
  return w.record({ directoryName: w.text, menuKey: w.text, menuName: w.text,
    menuPermissionCodes: w.list(w.text), actionPermissionCodes: w.list(w.text),
    children: w.list(parseRolePermissionMenu) })(value);
}

export async function listRoleMenuPermissions(roleId: string, area: IamPermissionArea): Promise<IamRoleMenuPermissionView> {
  const raw = await requestJson<unknown>(`/iam/roles/${encodeURIComponent(validateInternalId(roleId))}/menu-permissions?${new URLSearchParams({ area })}`);
  const view = w.record({ area: w.text, revision: w.text, menus: w.list(parseRolePermissionMenu), permissions: w.list(parseIamPermission), permissionIds: w.list(w.id) })(raw);
  if (view.area !== area) throw new w.WireContractError('menu permission area');
  const ids = new Set(view.permissions.map(permission => permission.permissionId));
  if (view.permissionIds.some(id => !ids.has(id))) throw new w.WireContractError('menu permission selection');
  return { ...view, area };
}

export async function listRolePermissionIds(roleId: string) {
  return requestJson<unknown>(`/iam/roles/${roleId}/permissions`).then(w.list(w.id));
}

export async function listOrgPositions(orgId: string) {
  return requestJson<unknown>(`/iam/org-units/${orgId}/positions`).then(w.list(parseIamPosition));
}

export async function switchOrgMember(values: {
  userId: string;
  sourceOrgId?: string;
  targetOrgId: string;
  targetPositionId?: string;
}) {
  return requestJson<void>('/iam/org-members/switch', {
    method: 'POST',
    body: JSON.stringify(values)
  });
}

export async function deleteOrgUnit(orgId: string, targetOrgId: string) {
  const params = new URLSearchParams({ targetOrgId });
  return requestJson<void>(`/iam/org-units/${orgId}?${params.toString()}`, {
    method: 'DELETE'
  });
}

function optional<T>(parse: w.Parser<T>): w.Parser<T | undefined> { return value => value == null ? undefined : parse(value); }
function iamRecord<T>(shape: Record<string, w.Parser<unknown>>): w.Parser<T> {
  return value => {
    const raw = w.object(value);
    return { ...raw, ...Object.fromEntries(Object.entries(shape).map(([key, parse]) => [key, parse(raw[key])])) } as T;
  };
}

const parseIamManagedTenant = iamRecord<IamManagedTenant>({ tenantId: w.id, tenantType: w.oneOf(['ADMIN', 'PLATFORM', 'ORGANIZATION'] as const), status: w.oneOf(['ACTIVE', 'DISABLED', 'SUSPENDED'] as const), apps: w.list(value => parseIamManagedTenantApp(value)) });

const parseIamAppCatalogItem = iamRecord<IamAppCatalogItem>({ appId: w.id, status: w.oneOf(['ACTIVE', 'DISABLED'] as const) });

const parseIamManagedTenantUser = iamRecord<IamManagedTenantUser>({ userId: w.id, userType: w.oneOf(['INTERNAL', 'EXTERNAL'] as const) });

const parseIamRole = iamRecord<IamRole>({ tenantId: w.id, roleId: w.id, userType: w.oneOf(['INTERNAL', 'EXTERNAL'] as const), status: w.oneOf(['ACTIVE', 'DISABLED'] as const) });

const parseIamApiKey = iamRecord<IamApiKey>({ tenantId: w.id, apiKeyId: w.id, userId: w.id, keyType: w.oneOf(['SHORT_TERM', 'SCENARIO', 'NO_EXPIRY'] as const), status: w.oneOf(['ACTIVE', 'DISABLED', 'SUSPICIOUS', 'REVOKED', 'EXPIRED'] as const), riskLevel: optional(w.oneOf(['LOW', 'MEDIUM', 'HIGH'] as const)) });

const parseIamApiKeySecretResponse = iamRecord<IamApiKeySecretResponse>({ apiKey: value => parseIamApiKey(value) });

const parseIamPermission = iamRecord<IamPermission>({ tenantId: optional(w.id), appId: optional(w.id), metadataScope: optional(w.oneOf(['GLOBAL', 'APP', 'TENANT'] as const)), permissionId: w.id, permissionType: w.oneOf(['API', 'MENU', 'BUTTON', 'DATA', 'FILE'] as const), status: w.oneOf(['ACTIVE', 'DISABLED'] as const), apiKeyRiskLevel: optional(w.oneOf(['LOW', 'MEDIUM', 'HIGH', 'FORBIDDEN'] as const)) });

const parseIamTenantAppInitializationTemplate = iamRecord<IamTenantAppInitializationTemplate>({ templateId: w.id, appId: w.id, status: w.oneOf(['ACTIVE', 'DISABLED'] as const), activeVersionId: optional(w.id), createdByType: w.oneOf(['SYS_USER', 'CUSTOMER', 'GRANT', 'ANONYMOUS', 'SYSTEM'] as const), createdById: optional(w.id), updatedByType: w.oneOf(['SYS_USER', 'CUSTOMER', 'GRANT', 'ANONYMOUS', 'SYSTEM'] as const), updatedById: optional(w.id) });

const parseIamTenantAppInitializationTemplateVersion = iamRecord<IamTenantAppInitializationTemplateVersion>({ versionId: w.id, templateId: w.id, appId: w.id, status: w.oneOf(['DRAFT', 'PUBLISHED', 'DISABLED'] as const), roles: w.list(value => parseIamTenantAppInitializationRoleDefinition(value)), dataScopes: w.list(value => parseIamTenantAppInitializationDataScopeDefinition(value)), rolePermissionGrants: w.list(value => parseIamTenantAppInitializationRolePermissionGrantDefinition(value)), roleDataScopeGrants: w.list(value => parseIamTenantAppInitializationRoleDataScopeGrantDefinition(value)), createdByType: w.oneOf(['SYS_USER', 'CUSTOMER', 'GRANT', 'ANONYMOUS', 'SYSTEM'] as const), createdById: optional(w.id) });

const parseIamTenantAppInitializationExecution = iamRecord<IamTenantAppInitializationExecution>({ executionId: w.id, tenantId: w.id, appId: w.id, templateId: w.id, templateVersionId: w.id, status: w.oneOf(['PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED'] as const), asyncJobId: optional(w.id), triggeredByType: w.oneOf(['SYS_USER', 'CUSTOMER', 'GRANT', 'ANONYMOUS', 'SYSTEM'] as const), triggeredById: optional(w.id) });

const parseIamOrgUnit = iamRecord<IamOrgUnit>({ tenantId: w.id, orgId: w.id, parentId: optional(w.id), orgType: w.oneOf(['PLATFORM', 'DEPARTMENT'] as const), leaderUserId: optional(w.id), leader: optional(value => parseIamOrganizationLeader(value)), status: w.oneOf(['ACTIVE', 'DISABLED'] as const) });

const parseIamOrganizationLeader = iamRecord<IamOrganizationLeader>({ userId: w.id });

const parseIamPosition = iamRecord<IamPosition>({ tenantId: w.id, positionId: w.id, orgId: w.id, status: w.oneOf(['ACTIVE', 'DISABLED'] as const) });

const parseIamOrgMember = iamRecord<IamOrgMember>({ tenantId: w.id, memberId: w.id, orgId: w.id, userId: w.id, positionId: optional(w.id), status: w.oneOf(['ACTIVE', 'INACTIVE'] as const) });

const parseIamEmployee = iamRecord<IamEmployee>({ tenantId: w.id, userId: w.id, userType: w.oneOf(['INTERNAL'] as const), status: w.oneOf(['ACTIVE', 'DISABLED'] as const) });

const parseIamEmployeeDetail = iamRecord<IamEmployeeDetail>({ employee: value => parseIamEmployeeOrganization(value), roles: w.list(value => parseIamRole(value)) });

const parseIamDataScope = iamRecord<IamDataScope>({ dataScopeId: w.id, tenantId: w.id, scopeType: w.oneOf(['ALL', 'DEPARTMENT', 'SELF', 'ASSIGNED'] as const) });

const parseIamManagedTenantUserCandidate = iamRecord<IamManagedTenantUserCandidate>({ userId: w.id, userType: w.oneOf(['INTERNAL', 'EXTERNAL'] as const) });

const parseIamEmployeeOrganization = iamRecord<IamEmployeeOrganization>({ userId: w.id, status: w.oneOf(['ACTIVE', 'DISABLED', 'LOCKED'] as const), organizationMemberships: w.list(value => parseIamEmployeeOrganizationMembership(value)), primaryOrganization: optional(value => parseIamEmployeeOrganizationMembership(value)) });

const parseIamRoleUser = iamRecord<IamRoleUser>({ userId: w.id, userType: w.oneOf(['INTERNAL', 'EXTERNAL'] as const), status: w.oneOf(['ACTIVE', 'DISABLED', 'LOCKED'] as const) });

const parseIamManagedTenantApp = iamRecord<IamManagedTenantApp>({ appId: w.id, status: w.oneOf(['ACTIVE', 'DISABLED'] as const) });

const parseIamTenantAppInitializationRoleDefinition = iamRecord<IamTenantAppInitializationRoleDefinition>({ userType: w.oneOf(['INTERNAL', 'EXTERNAL'] as const) });

const parseIamTenantAppInitializationDataScopeDefinition = iamRecord<IamTenantAppInitializationDataScopeDefinition>({ scopeType: w.oneOf(['ALL', 'DEPARTMENT', 'SELF', 'ASSIGNED'] as const) });

const parseIamTenantAppInitializationRolePermissionGrantDefinition = iamRecord<IamTenantAppInitializationRolePermissionGrantDefinition>({  });

const parseIamTenantAppInitializationRoleDataScopeGrantDefinition = iamRecord<IamTenantAppInitializationRoleDataScopeGrantDefinition>({  });

const parseIamEmployeeOrganizationMembership = iamRecord<IamEmployeeOrganizationMembership>({ orgId: w.id, positionId: optional(w.id) });

function validInternalId(value: unknown): boolean { try { w.id(value); return true; } catch { return false; } }
