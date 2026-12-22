import { describe, expect, it } from 'vitest';
import type { PlatformConsoleAuthState } from '../../../types';
import { directoryAccess } from './directoryAccess';

function auth(...permissions: string[]): PlatformConsoleAuthState {
  return {
    sessionVersion: 'first', isAuthenticated: true, isSwitchingTenant: false, isInitializing: false,
    rolesSet: new Set(), permissionsSet: new Set(permissions), availableTenants: [],
    logout: async () => {}, loadAvailableTenants: async () => [], switchTenant: async () => {}, refreshMe: async () => null,
    me: {
      tenant: { tenantType: 'ADMIN', tenantId: '1', tenantName: '管理', tenantVersion: '0', tenantCode: 'test' },
      app: { appId: '1', appCode: 'first', appName: '平台', appVersion: '0' }, authMethod: 'BEARER',
      principal: { principalType: 'SYS_USER', principalId: '1', displayName: '测试', userType: 'INTERNAL' },
      dataScopes: [{ resourceCode: 'agent:definition', scopeType: 'ALL', bindingId: null }],
      roleCodes: [], permissionCodes: permissions, positionIds: [], orgIds: [], primaryOrgId: null, traceId: null
    }
  };
}
const target = { resourceType: 'ALIAS', metadataScope: 'TENANT' } as const;
describe('resource directory access', () => {
  it('requires read and ALL together and checks each operation without inferring it from manage', () => {
    const user = auth('agent:definition:read', 'agent:definition:manage', 'agent:definition:disable', 'agent:skill:*');
    const access = directoryAccess(user);
    expect(access.kinds).toEqual(['DEFINITION', 'ALIAS']);
    expect(access.canChange(target, 'ENABLE')).toBe(false);
    expect(access.canChange(target, 'DISABLE')).toBe(true);
    expect(access.canChange({ ...target, metadataScope: 'APP' }, 'DISABLE')).toBe(false);
    expect(directoryAccess(auth('agent:definition:enable')).kinds).toEqual([]);
    expect(directoryAccess(auth('agent:definition:*')).canChange(target, 'ENABLE')).toBe(true);
    user.permissionsSet.delete('agent:definition:disable');
    expect(directoryAccess(user).identity).not.toBe(access.identity);
  });

  it('keeps the bearer, principal and tenant boundary even for a super administrator', () => {
    const user = auth();
    user.rolesSet.add('SUPER_ADMIN');
    const admin = directoryAccess(user);
    expect(admin.kinds).toHaveLength(5);
    expect(admin.canChange({ ...target, metadataScope: 'APP' }, 'DISABLE')).toBe(true);
    expect(admin.canChange({ resourceType: 'MCP', metadataScope: 'APP' }, 'ENABLE')).toBe(false);
    const me = user.me!;
    for (const value of [
      { ...user, isAuthenticated: false }, { ...user, isSwitchingTenant: true },
      { ...user, me: { ...me, authMethod: 'API_KEY' as const } },
      { ...user, me: { ...me, tenant: { ...me.tenant, tenantType: 'ORGANIZATION' as const } } },
      { ...user, me: { ...me, principal: { ...me.principal, principalType: 'CUSTOMER' as const } } }
    ]) expect(directoryAccess(value).kinds).toHaveLength(0);
  });
});

it('separates native retirement from emergency retirement, deletion and alias unbinding', () => {
  const user = auth('agent:definition:read', 'agent:definition:publish', 'agent:definition:manage');
  const access = directoryAccess(user);
  const definition = { ...target, resourceType: 'DEFINITION' } as const;
  expect(access.canAct(definition, 'RETIRE')).toBe(true);
  expect(access.canAct(definition, 'ABANDON')).toBe(true);
  expect(access.canAct(definition, 'SECURITY_RETIRE')).toBe(false);
  expect(access.canAct(definition, 'DELETE')).toBe(false);
  expect(access.canAct(target, 'UNBIND')).toBe(false);
  expect(access.canAct(target, 'RETIRE')).toBe(false);
  user.permissionsSet.add('agent:definition:security-retire');
  expect(directoryAccess(user).identity).not.toBe(access.identity);
  expect(directoryAccess(user).canAct(definition, 'SECURITY_RETIRE')).toBe(true);
  expect(directoryAccess(user).canAct({ ...definition, metadataScope: 'APP' }, 'SECURITY_RETIRE')).toBe(false);
  expect(directoryAccess(auth('agent:definition:*')).canAct(target, 'UNBIND')).toBe(true);
});
