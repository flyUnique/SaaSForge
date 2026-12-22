import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi, afterEach } from 'vitest';

import { clearAuthSession } from '../../shared/api/authSessionStorage';
import { setAuthSession } from '../../shared/api/authSessionStorage';
import { AuthProvider } from '../auth/AuthProvider';
import { PermissionGate } from './PermissionGate';

function mockAuthMe(permissions: string[]) {
  setAuthSession({ accessToken: 'test-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: { tenant: { tenantId: '1', tenantCode: 'platform-default', tenantType: 'PLATFORM', tenantName: '默认平台租户', tenantVersion: "1" }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: ['ADMIN'], permissionCodes: permissions, dataScopes: [], orgIds: [], positionIds: [], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, traceId: null, authMethod: 'BEARER' as const }
      })
    })
  );
}

describe('PermissionGate', () => {
  it.each(['disabled', 'tooltip'] as const)('disables sibling and fragment controls for %s without relying on their wrapper', async fallback => {
    mockAuthMe(['iam:role:read']);
    const press = vi.fn();
    render(
      <AuthProvider>
        <PermissionGate permissions={['iam:role:read']}><span>只读账号已登录</span></PermissionGate>
        <PermissionGate permissions={['iam:role:manage']} fallback={fallback}>
          <button type="button" onClick={press}>新增</button>
          <><button type="button" onClick={press}>编辑</button><button type="button" onClick={press}>删除</button></>
        </PermissionGate>
      </AuthProvider>
    );
    await screen.findByText('只读账号已登录');
    for (const name of ['新增', '编辑', '删除']) {
      const button = screen.getByRole('button', { name });
      expect(button).toBeDisabled();
      button.click();
    }
    expect(press).not.toHaveBeenCalled();
  });

  afterEach(() => {
    cleanup();
    clearAuthSession();
    window.localStorage.clear();
    vi.unstubAllGlobals();
  });

  it('renders children when permission is granted', async () => {
    mockAuthMe(['iam:role:manage']);

    render(
      <AuthProvider>
        <PermissionGate permissions={['iam:role:manage']}>
          <button type="button">新建角色</button>
        </PermissionGate>
      </AuthProvider>
    );

    expect(await screen.findByText('新建角色')).toBeInTheDocument();
  });

  it('hides children by default when permission is missing', async () => {
    mockAuthMe([]);

    render(
      <AuthProvider>
        <PermissionGate permissions={['iam:role:manage']}>
          <button type="button">新建角色</button>
        </PermissionGate>
      </AuthProvider>
    );

    await waitFor(() => expect(fetch).toHaveBeenCalled());
    expect(screen.queryByText('新建角色')).not.toBeInTheDocument();
  });
});
