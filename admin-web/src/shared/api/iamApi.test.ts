import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  addRoleUsers,
  bindManagedTenantUsers,
  createApiKey,
  createEmployee,
  createManagedTenant,
  deleteEmployee,
  deleteManagedTenant,
  deleteOrgUnit,
  deleteRole,
  disableApiKey,
  enableApiKey,
  getEmployeeDetail,
  listAssignableRoleUsers,
  listApiKeys,
  listDataScopes,
  listEmployeeOrganizations,
  listIamApps,
  listManagedTenantUsers,
  listManagedTenants,
  listOrgPositions,
  listRoleDataScopeIds,
  listRoleEmployees,
  listRolePermissionIds,
  listRoleMenuPermissions,
  replaceRolePermissions,
  listRoleUsers,
  removeOrgMember,
  removeRoleUser,
  resetApiKey,
  replaceRoleDataScopes,
  searchManagedTenantUserCandidates,
  revokeApiKey,
  setPrimaryOrgMember,
  switchOrgMember,
  updateApiKey,
  unbindManagedTenantUser,
  updateEmployee,
  updateManagedTenant,
  updateOrgUnit
} from './iamApi';
import type { IamEmployeeOrganization } from './iamApi';

describe('iamApi', () => {
  it('uses a scoped menu query and sends an explicit area on grant replacement', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce({ ok: true, json: async () => ({ success: true,
      data: { area: 'BUSINESS', menus: [], permissions: [], revision: 'revision-1', permissionIds: [] } }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);
    expect(await listRoleMenuPermissions('5001', 'BUSINESS')).toEqual({ area: 'BUSINESS', menus: [], permissions: [], revision: 'revision-1', permissionIds: [] });
    await replaceRolePermissions('5001', ['6001'], 'BUSINESS', 'revision-1');
    expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/iam/roles/5001/menu-permissions?area=BUSINESS');
    expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({ permissionIds: ['6001'], area: 'BUSINESS', expectedRevision: 'revision-1' });
  });
  it('rejects a mismatched area or a selected ID missing from the returned catalog', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce({ ok: true, json: async () => ({ success: true,
      data: { area: 'PLATFORM_CONFIG', menus: [], permissions: [], revision: 'revision-1', permissionIds: [] } }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true,
        data: { area: 'BUSINESS', menus: [], permissions: [], revision: 'revision-1', permissionIds: ['6001'] } }) });
    vi.stubGlobal('fetch', fetchMock);
    await expect(listRoleMenuPermissions('5001', 'BUSINESS')).rejects.toThrow('menu permission area');
    await expect(listRoleMenuPermissions('5001', 'BUSINESS')).rejects.toThrow('menu permission selection');
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('sends employee organization membership commands to exact endpoints', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    await setPrimaryOrgMember('1001', '2003');
    await removeOrgMember('1001', '2002');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/employees/1001/organizations/2003/primary',
      '/api/v1/iam/employees/1001/organizations/2002'
    ]);
    expect(fetchMock.mock.calls.map(([, init]) => init?.method)).toEqual(['PUT', 'DELETE']);
  });

  it('requests employee organizations through the paginated scoped endpoint', async () => {
    const lockedEmployee: IamEmployeeOrganization = {
      userId: '1001',
      username: 'ops',
      displayName: '跨组织员工',
      status: 'LOCKED',
      organizationMemberships: [
        {
          orgId: '2002',
          orgName: '运营部',
          primaryMember: true,
          leader: false
        },
        {
          orgId: '2003',
          orgName: '合规部',
          primaryMember: false,
          leader: false
        }
      ],
      primaryOrganization: {
        orgId: '2002',
        orgName: '运营部',
        primaryMember: true,
        leader: false
      }
    };
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {
          items: [lockedEmployee],
          total: '1',
          pageNo: 2,
          pageSize: 20,
          totalPages: "1",
          hasNext: false
        }
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    const page = await listEmployeeOrganizations({ pageNo: 2, pageSize: 20, orgId: '2002' });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/iam/employees?pageNo=2&pageSize=20&orgId=2002',
      expect.any(Object)
    );
    expect(page.total).toBe(1);
    expect(page.items).toHaveLength(1);
    expect(page.items[0].userId).toBe('1001');
    expect(page.items[0].organizationMemberships).toHaveLength(2);
  });

  it('omits organization scope for all employees and sends typed organization commands', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: { items: [], total: "0", pageNo: 1, pageSize: 20, totalPages: "0", hasNext: false }
        })
      })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [] }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { tenantId: '1', orgId: '2002', orgType: 'DEPARTMENT', status: 'ACTIVE' } }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { orgId: '2002' } }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    await listEmployeeOrganizations({ pageNo: 1, pageSize: 20 });
    await listOrgPositions('2003');
    await updateOrgUnit('2002', {
      orgName: 'Client Success',
      orgType: 'DEPARTMENT',
      leaderUserId: '1001'
    });
    await switchOrgMember({
      userId: '1001',
      sourceOrgId: '2002',
      targetOrgId: '2003',
      targetPositionId: '3002'
    });
    await deleteOrgUnit('2002', '2003');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/employees?pageNo=1&pageSize=20',
      '/api/v1/iam/org-units/2003/positions',
      '/api/v1/iam/org-units/2002',
      '/api/v1/iam/org-members/switch',
      '/api/v1/iam/org-units/2002?targetOrgId=2003'
    ]);
    expect(fetchMock.mock.calls[2][1]).toEqual(expect.objectContaining({
      method: 'PUT',
      body: JSON.stringify({
        orgName: 'Client Success',
        orgType: 'DEPARTMENT',
        leaderUserId: '1001'
      })
    }));
    expect(fetchMock.mock.calls[3][1]).toEqual(expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({
        userId: '1001',
        sourceOrgId: '2002',
        targetOrgId: '2003',
        targetPositionId: '3002'
      })
    }));
    expect(fetchMock.mock.calls[4][1]).toEqual(expect.objectContaining({ method: 'DELETE' }));
  });

  it('sends employee create, profile update, and deactivation requests', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { tenantId: '1', userId: '1001', userType: 'INTERNAL', status: 'ACTIVE' } }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { tenantId: '1', userId: '1001', userType: 'INTERNAL', status: 'ACTIVE' } }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    await createEmployee({
      orgId: '2002',
      positionId: '3001',
      username: 'alice',
      password: 'Secret123!',
      displayName: 'Alice'
    });
    await updateEmployee('1001', {
      mobile: '13900000000',
      email: 'alice@example.com',
      displayName: 'Alice Updated'
    });
    await deleteEmployee('1001');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/employees',
      '/api/v1/iam/employees/1001',
      '/api/v1/iam/employees/1001'
    ]);
    expect(fetchMock.mock.calls[0][1]).toEqual(expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({
        orgId: '2002',
        positionId: '3001',
        username: 'alice',
        password: 'Secret123!',
        displayName: 'Alice'
      })
    }));
    expect(fetchMock.mock.calls[1][1]).toEqual(expect.objectContaining({ method: 'PUT' }));
    expect(fetchMock.mock.calls[2][1]).toEqual(expect.objectContaining({ method: 'DELETE' }));
  });

  it('requests role employees and current role permission IDs through typed endpoints', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: { items: [], total: '0', pageNo: 2, pageSize: 20, totalPages: "0", hasNext: false }
        })
      })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: ['6001'] }) });
    vi.stubGlobal('fetch', fetchMock);

    const employees = await listRoleEmployees('5001', { pageNo: 2, pageSize: 20 });
    const permissionIds = await listRolePermissionIds('5001');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/roles/5001/employees?pageNo=2&pageSize=20',
      '/api/v1/iam/roles/5001/permissions'
    ]);
    expect(employees.total).toBe(0);
    expect(permissionIds).toEqual(['6001']);
  });

  it('sends typed employee detail and role configuration requests to exact endpoints', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { employee: { userId: '1001', status: 'ACTIVE', organizationMemberships: [] }, roles: [] } }) })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: "0", hasNext: false }
        })
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: "0", hasNext: false }
        })
      })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [] }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [] }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    await getEmployeeDetail('1001');
    await listRoleUsers('5001', { pageNo: 1, pageSize: 20, keyword: 'alice & 陈' });
    await listAssignableRoleUsers('5001', { pageNo: 1, pageSize: 20, keyword: 'alice & 陈' });
    await addRoleUsers('5001', ['1001', '1002']);
    await removeRoleUser('5001', '1001');
    await deleteRole('5001');
    await listDataScopes();
    await listRoleDataScopeIds('5001');
    await replaceRoleDataScopes('5001', { dataScopeIds: ['8001'], expectedDataScopeIds: ['8002'] });

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/employees/1001',
      '/api/v1/iam/roles/5001/users?pageNo=1&pageSize=20&keyword=alice+%26+%E9%99%88',
      '/api/v1/iam/roles/5001/assignable-users?pageNo=1&pageSize=20&keyword=alice+%26+%E9%99%88',
      '/api/v1/iam/roles/5001/users',
      '/api/v1/iam/roles/5001/users/1001',
      '/api/v1/iam/roles/5001',
      '/api/v1/iam/data-scopes',
      '/api/v1/iam/roles/5001/data-scopes',
      '/api/v1/iam/roles/5001/data-scopes'
    ]);
    expect(fetchMock.mock.calls.map(([, init]) => init?.method)).toEqual([
      undefined,
      undefined,
      undefined,
      'POST',
      'DELETE',
      'DELETE',
      undefined,
      undefined,
      'PUT'
    ]);
    expect(fetchMock.mock.calls[3][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({ userIds: ['1001', '1002'] })
    }));
    expect(fetchMock.mock.calls[8][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({ dataScopeIds: ['8001'], expectedDataScopeIds: ['8002'] })
    }));
  });

  it('rejects new IAM API failures through the shared request client', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: false,
      status: 403,
      json: async () => ({
        success: false,
        code: 'FORBIDDEN',
        message: '无权查看数据范围'
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(listDataScopes()).rejects.toMatchObject({
      kind: 'permission',
      status: 403
    });
  });

  it('sends self-service API key management requests to the security endpoints', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [] }) })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: {
            rawApiKey: 'lex_key_raw_once',
            apiKey: { tenantId: '1', userId: '1001', keyType: 'NO_EXPIRY', status: 'ACTIVE', apiKeyId: '9001', keyName: 'Channel sync' }
          }
        })
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ success: true, data: { tenantId: '1', userId: '1001', keyType: 'NO_EXPIRY', status: 'ACTIVE', apiKeyId: '9001', keyName: 'Channel sync updated' } })
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: {
            rawApiKey: 'lex_key_reset_once',
            apiKey: { tenantId: '1', userId: '1001', keyType: 'NO_EXPIRY', status: 'ACTIVE', apiKeyId: '9001', keyName: 'Channel sync updated' }
          }
        })
      })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    await listApiKeys();
    await createApiKey({
      keyName: 'Channel sync',
      keyType: 'NO_EXPIRY',
      scenarioCode: 'EXTERNAL_SYNC',
      noExpiryReason: '长期渠道同步',
      permissionCodes: ['sample:record:read'],
      allowedIpCidrs: ['203.0.113.0/24']
    });
    await updateApiKey('9001', {
      keyName: 'Channel sync updated',
      permissionCodes: ['sample:record:read', 'workflow:task:read'],
      allowedIpCidrs: ['203.0.113.10/32'],
      expiresAt: '2026-08-01T00:00:00Z'
    });
    await resetApiKey('9001');
    await disableApiKey('9001');
    await enableApiKey('9001');
    await revokeApiKey('9001');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/security/api-keys',
      '/api/v1/security/api-keys',
      '/api/v1/security/api-keys/9001',
      '/api/v1/security/api-keys/9001/reset',
      '/api/v1/security/api-keys/9001/disable',
      '/api/v1/security/api-keys/9001/enable',
      '/api/v1/security/api-keys/9001/revoke'
    ]);
    expect(fetchMock.mock.calls.map(([, init]) => init?.method)).toEqual([
      undefined,
      'POST',
      'PATCH',
      'POST',
      'PATCH',
      'PATCH',
      'PATCH'
    ]);
    expect(fetchMock.mock.calls[1][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({
        keyName: 'Channel sync',
        keyType: 'NO_EXPIRY',
        scenarioCode: 'EXTERNAL_SYNC',
        noExpiryReason: '长期渠道同步',
        permissionCodes: ['sample:record:read'],
        allowedIpCidrs: ['203.0.113.0/24']
      })
    }));
    expect(fetchMock.mock.calls[2][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({
        keyName: 'Channel sync updated',
        permissionCodes: ['sample:record:read', 'workflow:task:read'],
        allowedIpCidrs: ['203.0.113.10/32'],
        expiresAt: '2026-08-01T00:00:00Z'
      })
    }));
  });

  it('sends managed tenant catalog requests to iam tenant endpoints', async () => {
    const tenant = { tenantId: '1', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN' as const, status: 'ACTIVE' as const, isolationMode: 'SHARED_SCHEMA' as const, builtin: true, apps: [{ appId: '10', appCode: 'platform', appName: 'Platform Console', status: 'ACTIVE', appVersion: '0' }], createdAt: '2026-08-21T00:00:00Z', updatedAt: '2026-08-21T00:00:00Z', tenantVersion: '0' };
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [tenant] }) })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          success: true,
          data: [{ appId: '10', appCode: 'platform', appName: 'Platform Console', status: 'ACTIVE', appVersion: '0' }]
        })
      })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: tenant }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: tenant }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    const tenants = await listManagedTenants();
    const apps = await listIamApps();
    await createManagedTenant({
      tenantCode: 'channel-hk',
      tenantName: '香港渠道',
      tenantType: 'ORGANIZATION',
      status: 'ACTIVE',
      appIds: ['10']
    });
    await updateManagedTenant('2', {
      tenantName: '香港渠道更新',
      tenantType: 'ORGANIZATION',
      status: 'DISABLED',
      appIds: ['10']
    });
    await deleteManagedTenant('2');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/tenants',
      '/api/v1/iam/apps',
      '/api/v1/iam/tenants',
      '/api/v1/iam/tenants/2',
      '/api/v1/iam/tenants/2'
    ]);
    expect(fetchMock.mock.calls.map(([, init]) => init?.method)).toEqual([
      undefined,
      undefined,
      'POST',
      'PUT',
      'DELETE'
    ]);
    expect(fetchMock.mock.calls[2][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({
        tenantCode: 'channel-hk',
        tenantName: '香港渠道',
        tenantType: 'ORGANIZATION',
        status: 'ACTIVE',
        appIds: ['10']
      })
    }));
    expect(fetchMock.mock.calls[3][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({
        tenantName: '香港渠道更新',
        tenantType: 'ORGANIZATION',
        status: 'DISABLED',
        appIds: ['10']
      })
    }));
    expect(tenants).toEqual([tenant]);
    expect(apps).toEqual([{ appId: '10', appCode: 'platform', appName: 'Platform Console', status: 'ACTIVE', appVersion: '0' }]);
  });

  it('sends tenant user bind and unbind requests without app or tenant headers', async () => {
    const member = {
      userId: '2002',
      username: 'alice',
      displayName: 'Alice',
      userType: 'INTERNAL' as const,
      boundAt: '2026-08-22T00:00:00Z'
    };
    const candidate = {
      userId: '2003',
      username: 'bob',
      displayName: 'Bob',
      userType: 'EXTERNAL' as const,
      bound: false
    };
    const candidatePage = {
      items: [candidate],
      total: "1",
      pageNo: 1,
      pageSize: 20,
      totalPages: "1",
      hasNext: false
    };
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [member] }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: candidatePage }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: null }) });
    vi.stubGlobal('fetch', fetchMock);

    const members = await listManagedTenantUsers('2001');
    const candidates = await searchManagedTenantUserCandidates('2001', {
      pageNo: 1,
      pageSize: 20,
      keyword: 'bob & 陈'
    });
    await bindManagedTenantUsers('2001', ['2003']);
    await unbindManagedTenantUser('2001', '2002');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/tenants/2001/users',
      '/api/v1/iam/tenants/2001/user-candidates?pageNo=1&pageSize=20&keyword=bob+%26+%E9%99%88',
      '/api/v1/iam/tenants/2001/users',
      '/api/v1/iam/tenants/2001/users/2002'
    ]);
    expect(fetchMock.mock.calls.map(([, init]) => init?.method)).toEqual([
      undefined,
      undefined,
      'POST',
      'DELETE'
    ]);
    expect(fetchMock.mock.calls[2][1]).toEqual(expect.objectContaining({
      body: JSON.stringify({ userIds: ['2003'], grantSuperAdmin: false })
    }));
    expect(fetchMock.mock.calls.every(([, init]) => {
      const headers = new Headers(init?.headers);
      return !headers.has('X-App-Id') && !headers.has('X-Tenant-Id') && !headers.has('appId') && !headers.has('tenantId');
    })).toBe(true);
    expect(members).toEqual([member]);
    expect(candidates).toEqual({ ...candidatePage, total: 1, totalPages: 1 });
  });
});
