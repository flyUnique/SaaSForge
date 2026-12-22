import { cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { useHttpProfileAccess } from './useHttpProfileAccess';

const grants = ['http-client:profile:read', 'http-client:profile:write', 'credential:material:use'];
const state = vi.hoisted(() => ({
  isAuthenticated: true, permissionsSet: new Set<string>(), rolesSet: new Set<string>(),
  isSwitchingTenant: false, sessionVersion: 's',
  me: {
    app: { appId: '1' }, tenant: { tenantId: '2' }, principal: { principalId: '3' },
    dataScopes: [{ resourceCode: 'http-client:profile', scopeType: 'ALL' }]
  }
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => state }));

describe('HTTP workflow profile access', () => {
  beforeEach(() => {
    state.permissionsSet = new Set(grants);
    state.rolesSet.clear();
    state.me.dataScopes[0].scopeType = 'ALL';
  });
  afterEach(cleanup);

  it.each(grants)('requires %s in addition to the other grants', missing => {
    state.permissionsSet.delete(missing);
    const { result } = renderHook(useHttpProfileAccess);
    expect(result.current.canSelectInWorkflow).toBe(false);
    expect(result.current.canRead).toBe(missing !== grants[0]);
  });

  it('drops the previous selection on scope loss and preserves the platform administrator rule', () => {
    const { result, rerender } = renderHook(useHttpProfileAccess);
    expect(result.current.canSelectInWorkflow).toBe(true);
    const previous = result.current.identity;
    state.me.dataScopes[0].scopeType = 'SELF';
    rerender();
    expect(result.current.canSelectInWorkflow).toBe(false);
    expect(result.current.identity).not.toBe(previous);
    state.permissionsSet.clear();
    state.rolesSet.add('SUPER_ADMIN');
    rerender();
    expect(result.current.canSelectInWorkflow).toBe(true);
  });
});
