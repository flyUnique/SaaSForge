import type { AdminDataScope, AuthMeResponse } from '../shared/api/authTypes';

export function releaseDataScopes(): AdminDataScope[] {
  return [
    'metadata-release:bundle', 'metadata-release:target', 'metadata-release:installation', 'credential:app-record',
    'metadata-release:binding', 'metadata-release:application', 'metadata:version-route', 'async-task:job',
    'data-exchange:data-source'
  ]
    .map(resourceCode => ({ resourceCode, scopeType: 'ALL', bindingId: null }));
}

export function releaseTestUser(permissionCodes: string[] = []): AuthMeResponse {
  return {
    app: { appId: '11', appCode: 'target', appName: 'Target', appVersion: '0' },
    tenant: { tenantId: '7', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' },
    principal: { principalType: 'SYS_USER', principalId: '1', displayName: '发布员', userType: 'INTERNAL' },
    permissionCodes, roleCodes: [], dataScopes: releaseDataScopes(), primaryOrgId: null, orgIds: [], positionIds: [],
    traceId: null, authMethod: 'BEARER'
  };
}
