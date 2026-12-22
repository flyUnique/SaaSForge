import type { AuthMeResponse } from '../../shared/api/authTypes';

export function organizationUser(permissionCodes: string[] = []): AuthMeResponse {
  return {
    app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' },
    tenant: { tenantId: '2', tenantCode: 'organization', tenantName: '组织租户', tenantType: 'ORGANIZATION', tenantVersion: '0' },
    principal: { principalId: '1001', principalType: 'SYS_USER', displayName: '操作员', userType: 'INTERNAL' },
    permissionCodes,
    roleCodes: [],
    dataScopes: [],
    primaryOrgId: null,
    orgIds: [],
    positionIds: [],
    traceId: null,
    authMethod: 'BEARER'
  };
}
