import { afterEach, describe, expect, it } from 'vitest';

import {
  clearAuthMeSession,
  getAuthMeFromSession,
  setAuthMeSession
} from './authMeSessionStorage';
import type { AuthMeResponse } from '../../shared/api/authTypes';

const authMe: AuthMeResponse = { dataScopes: [], tenant: { tenantId: '1', tenantCode: 'platform-default', tenantType: 'PLATFORM', tenantName: '默认平台租户', tenantVersion: "1" }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: ['ADMIN'], permissionCodes: ['iam:role:manage'], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };

describe('authMeSessionStorage', () => {
  afterEach(() => {
    clearAuthMeSession();
    window.sessionStorage.clear();
  });

  it('stores and reads the current auth context from session storage', () => {
    setAuthMeSession(authMe, 'version-1');

    expect(getAuthMeFromSession('version-1')).toEqual(authMe);
    expect(getAuthMeFromSession('version-2')).toBeNull();
  });

  it('clears invalid session payloads', () => {
    window.sessionStorage.setItem('saasforge.admin.authMe', '{"user":{}}');

    expect(getAuthMeFromSession()).toBeNull();
    expect(window.sessionStorage.getItem('saasforge.admin.authMe')).toBeNull();
  });
});
