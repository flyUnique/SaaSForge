import { renderWithDesign as render } from '../../../../packages/platform-console/src/test-support/renderWithDesign';
import { act, cleanup, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import * as iamApi from '../../../../packages/platform-console/src/shared/api/iamApi';
import { TenantAppInitializationPage } from '../../../../packages/platform-console/src/pages/tenant-app-initialization/TenantAppInitializationPage';

const authMock = vi.hoisted(() => ({
  state: {
    isAuthenticated: true, sessionVersion: 'test', permissionsSet: new Set(['iam:tenant-initialization:read']), rolesSet: new Set(['SUPER_ADMIN']),
    me: { app: { appId: '999', appCode: 'other', appName: '其他应用', appVersion: '0' }, tenant: { tenantId: '999', tenantCode: 'other', tenantName: '其他租户', tenantType: 'ADMIN' as const, tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }
  }
}));

vi.mock('../../../../packages/platform-console/src/features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode | ((allowed: boolean) => ReactNode) }) => (
    <>{typeof children === 'function' ? children(true) : children}</>
  )
}));

vi.mock('../../../../packages/platform-console/src/features/auth/AuthProvider', () => ({
  useAuth: () => authMock.state
}));

const app = { appId: '1', appCode: 'platform', appName: 'Platform Console', status: 'ACTIVE' as const, appVersion: '0' };

const tenant = { tenantId: '100', tenantCode: 'platform', tenantName: '平台租户', tenantType: 'PLATFORM' as const, status: 'ACTIVE' as const, isolationMode: 'SHARED_SCHEMA' as const, builtin: true, apps: [app], createdAt: '2026-08-27T00:00:00Z', updatedAt: '2026-08-27T00:00:00Z', tenantVersion: '0' };

const template = {
  templateId: '200',
  appId: '1',
  templateCode: 'platform-default',
  templateName: '示例应用默认初始化',
  status: 'ACTIVE' as const,
  activeVersionId: '601',
  description: '默认模板',
  createdByType: 'SYS_USER' as const,
  updatedByType: 'SYS_USER' as const,
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z',
  versionNo: 1
};

const historicalVersion = {
  versionId: '600',
  templateId: template.templateId,
  appId: app.appId,
  versionNo: 1,
  status: 'PUBLISHED' as const,
  description: '历史版本',
  roles: [],
  dataScopes: [],
  rolePermissionGrants: [],
  roleDataScopeGrants: [],
  createdByType: 'SYS_USER' as const,
  createdById: '1001',
  createdAt: '2026-08-27T00:00:00Z',
  publishedAt: '2026-08-27T00:00:00Z'
};

const currentVersion = {
  ...historicalVersion,
  versionId: '601',
  versionNo: 2,
  description: '当前版本配置'
};

const role = {
  tenantId: '100',
  roleId: '300',
  roleCode: 'EXTERNAL_REVIEWER',
  roleName: '外部审核员',
  userType: 'EXTERNAL' as const,
  status: 'ACTIVE' as const,
  description: '外部用户角色',
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z'
};

const internalRole = {
  tenantId: '100',
  roleId: '301',
  roleCode: 'INTERNAL_ADMIN',
  roleName: '内部管理员',
  userType: 'INTERNAL' as const,
  status: 'ACTIVE' as const,
  description: '平台后台管理',
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z'
};

const dataScope = {
  tenantId: '100',
  dataScopeId: '400',
  resourceCode: 'sample:object',
  scopeType: 'ASSIGNED' as const,
  bindingType: 'USER',
  bindingId: 'assigned-owner',
  description: '对象分配范围'
};

const recordDataScope = { tenantId: '100', dataScopeId: '401', resourceCode: 'sample:record', scopeType: 'ALL' as const, description: '对象全部范围' };

const permission = {
  tenantId: '100',
  permissionId: '500',
  permissionCode: 'sample:object:read',
  permissionName: '查看客户',
  permissionType: 'API' as const,
  resourceCode: 'sample:object',
  actionCode: 'read',
  status: 'ACTIVE' as const,
  metadataScope: 'GLOBAL' as const,
  apiKeyEnabled: false,
  apiKeyRiskLevel: 'FORBIDDEN' as const,
  description: '读取客户资料',
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z'
};

const billingPermission = {
  tenantId: '100',
  permissionId: '501',
  permissionCode: 'sample:document:read',
  permissionName: '查看账单',
  permissionType: 'API' as const,
  resourceCode: 'sample:document',
  actionCode: 'read',
  status: 'ACTIVE' as const,
  metadataScope: 'GLOBAL' as const,
  apiKeyEnabled: false,
  apiKeyRiskLevel: 'FORBIDDEN' as const,
  description: '读取账单',
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z'
};

describe('TenantAppInitializationPage', () => {
  beforeEach(() => {
    authMock.state.me = { app: { appId: '999', appCode: 'other', appName: '其他应用', appVersion: '0' }, tenant: { tenantId: '999', tenantCode: 'other', tenantName: '其他租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('publishes initialization elements by selecting existing IAM data instead of manually typing definitions', async () => {
    const user = userEvent.setup();
    const publishVersion = vi.spyOn(iamApi, 'publishTenantAppInitializationVersion').mockResolvedValue({
      versionId: '600',
      templateId: template.templateId,
      appId: app.appId,
      versionNo: 1,
      status: 'PUBLISHED',
      description: '从现有数据点选',
      roles: [],
      dataScopes: [],
      rolePermissionGrants: [],
      roleDataScopeGrants: [],
      createdByType: 'SYS_USER',
      createdAt: '2026-08-27T00:00:00Z',
      publishedAt: '2026-08-27T00:00:00Z'
    });
    vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
    vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
    vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
    vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
    vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);

    render(<TenantAppInitializationPage />);

    expect(await screen.findByText('示例应用默认初始化')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '配置版本' }));

    expect(await screen.findByText('从现有角色勾选')).toBeInTheDocument();
    expect(screen.getByText('从现有数据范围勾选')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '添加角色' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '添加数据范围' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: '角色定义' }));
    await user.click(within(screen.getByText('EXTERNAL_REVIEWER').closest('tr') as HTMLElement).getByRole('checkbox'));
    await user.click(screen.getByRole('tab', { name: '数据范围' }));
    await user.click(within(screen.getByText('对象分配范围').closest('tr') as HTMLElement).getByRole('checkbox'));
    await user.click(screen.getByRole('tab', { name: '权限授权' }));
    await user.click(within(screen.getByText('查看客户').closest('tr') as HTMLElement).getByRole('checkbox'));
    await user.click(screen.getByRole('tab', { name: '数据范围' }));
    await user.click(within(screen.getByText('数据范围授权').closest('.ant-card') as HTMLElement).getByLabelText('EXTERNAL_REVIEWER'));
    await user.click(screen.getByRole('tab', { name: '版本概览' }));
    await user.type(screen.getByLabelText('版本说明'), '从现有数据点选');
    await user.click(screen.getByRole('button', { name: '发布版本' }));

    await waitFor(() => {
      expect(publishVersion).toHaveBeenCalledWith(template.templateId, {
        description: '从现有数据点选',
        roles: [{
          roleCode: role.roleCode,
          roleName: role.roleName,
          userType: role.userType,
          description: role.description
        }],
        dataScopes: [{
          resourceCode: dataScope.resourceCode,
          scopeType: dataScope.scopeType,
          bindingType: dataScope.bindingType,
          bindingId: dataScope.bindingId,
          description: dataScope.description
        }],
        rolePermissionGrants: [{
          roleCode: role.roleCode,
          permissionCode: permission.permissionCode
        }],
        roleDataScopeGrants: [{
          roleCode: role.roleCode,
          resourceCode: dataScope.resourceCode,
          scopeType: dataScope.scopeType,
          bindingType: dataScope.bindingType,
          bindingId: dataScope.bindingId
        }]
      });
    });
  });

  it('filters existing roles data scopes and permissions before selection', async () => {
    const user = userEvent.setup();
    vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
    vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
    vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([billingPermission, permission]);
    vi.spyOn(iamApi, 'listRoles').mockResolvedValue([internalRole, role]);
    vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([recordDataScope, dataScope]);

    render(<TenantAppInitializationPage />);

    expect(await screen.findByText('示例应用默认初始化')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '配置版本' }));
    expect(await screen.findByText('INTERNAL_ADMIN')).toBeInTheDocument();
    expect(screen.getByText('EXTERNAL_REVIEWER')).toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: '角色定义' }));
    await user.type(screen.getByPlaceholderText('查找角色编码 / 名称 / 用户类型 / 说明'), 'external');

    expect(screen.getByText('EXTERNAL_REVIEWER')).toBeInTheDocument();
    expect(screen.queryByText('INTERNAL_ADMIN')).not.toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: '数据范围' }));
    await user.type(screen.getByPlaceholderText('查找数据范围资源 / 类型 / 绑定 / 说明'), 'sample:object');

    expect(screen.getByText('对象分配范围')).toBeInTheDocument();
    expect(screen.queryByText('对象全部范围')).not.toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: '权限授权' }));
    await user.type(screen.getByPlaceholderText('查找权限编码 / 名称 / 资源 / 动作'), 'sample:object');

    expect(screen.getByText('查看客户')).toBeInTheDocument();
    expect(screen.queryByText('查看账单')).not.toBeInTheDocument();
  });

  it('shows one app initialization configuration instead of a multi-template chooser', async () => {
    vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
    vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
    const listTemplates = vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
    vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
    vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
    vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);

    render(<TenantAppInitializationPage />);

    expect(await screen.findByText('初始化配置')).toBeInTheDocument();
    await waitFor(() => expect(listTemplates).toHaveBeenCalledWith(app.appId));
    expect(await screen.findByText('示例应用默认初始化')).toBeInTheDocument();
    expect(screen.getByText('配置编码：platform-default')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '配置版本' })).toBeInTheDocument();
    expect(screen.queryByText('模板编码')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新建模板' })).not.toBeInTheDocument();
  });

  it('disables manual initialization for the current tenant current app', async () => {
    const user = userEvent.setup();
    authMock.state.me = { app: { appId: app.appId, appCode: app.appCode, appName: app.appName, appVersion: '0' }, tenant: { tenantId: tenant.tenantId, tenantCode: tenant.tenantCode, tenantName: tenant.tenantName, tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    const submitExecution = vi.spyOn(iamApi, 'submitTenantAppInitializationExecution').mockResolvedValue({
      executionId: '700',
      tenantId: tenant.tenantId,
      appId: app.appId,
      templateId: template.templateId,
      templateVersionId: '600',
      status: 'PENDING',
      triggerMode: 'MANUAL',
      idempotencyKey: 'iam:tenant-app-init:100:1:600',
      summary: {},
      triggeredByType: 'SYS_USER',
      triggeredById: '1001',
      createdAt: '2026-08-27T00:00:00Z',
      updatedAt: '2026-08-27T00:00:00Z',
      versionNo: 0
    });
    vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
    vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
    vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
    vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
    vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);

    render(<TenantAppInitializationPage />);

    await screen.findByText('示例应用默认初始化');
    await user.click(screen.getByRole('tab', { name: '执行与结果' }));
    await user.click(screen.getByRole('button', { name: '新建初始化' }));
    expect(await screen.findByText('当前租户当前应用不允许初始化')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '提交初始化' })).toBeDisabled();
    expect(submitExecution).not.toHaveBeenCalled();
  });

  it('switches the selected historical version to the current initialization version', async () => {
    const user = userEvent.setup();
    const activateVersion = vi.spyOn(iamApi, 'activateTenantAppInitializationTemplateVersion')
      .mockResolvedValue(historicalVersion);
    vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
    vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions')
      .mockResolvedValue([currentVersion, historicalVersion]);
    vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
    vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
    vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);

    render(<TenantAppInitializationPage />);

    const historicalRow = (await screen.findByText('历史版本')).closest('tr') as HTMLElement;
    await user.click(within(historicalRow).getByRole('button', { name: '设为当前' }));
    await user.click(await screen.findByRole('button', { name: '确认切换' }));

    await waitFor(() => {
      expect(activateVersion).toHaveBeenCalledWith(template.templateId, historicalVersion.versionId);
    });
  });

  it('preserves both current and historical published versions without deletion controls', async () => {
    vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
    vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
    vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions')
      .mockResolvedValue([currentVersion, historicalVersion]);
    vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
    vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
    vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);

    render(<TenantAppInitializationPage />);

    const currentRow = (await screen.findByText('当前版本配置')).closest('tr') as HTMLElement;
    const historicalRow = screen.getByText('历史版本').closest('tr') as HTMLElement;
    expect(within(currentRow).queryByRole('button', { name: '删除' })).not.toBeInTheDocument();

    expect(within(historicalRow).queryByRole('button', { name: '删除' })).not.toBeInTheDocument();
  });
});


it('opens history for the selected target App through IAM authorization rather than the source session App', async () => {
  vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
  vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([currentVersion, historicalVersion]);
  vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
  vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
  vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);
  const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: {
    items: [{ id: '600', identity: { scope: 'APP', resourceType: 'IAM_INITIALIZATION_TEMPLATE', resourceKey: '200', appId: '1' }, versionNo: '1', current: false, canRestore: false, changedAt: null,
      snapshot: { schemaVersion: 1, canonicalJson: '{"description":"目标应用配置"}', digest: 'a'.repeat(64) } }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false
  } }), { status: 200 }));
  vi.stubGlobal('fetch', fetcher);
  const user = userEvent.setup();
  render(<TenantAppInitializationPage />);
  await user.click(await screen.findByRole('button', { name: '版本历史' }));
  expect(await screen.findByText('目标应用配置')).toBeInTheDocument();
  expect(fetcher.mock.calls[0][0]).toBe('/api/v1/iam/tenant-app-initialization/templates/200/history?pageNo=1&pageSize=20');
  expect(screen.queryByRole('button', { name: '恢复为新版本' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '配置版本' })).toBeInTheDocument();
  cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals();
});


it('ignores a late target-App catalog response and only mounts history for the selected target', async () => {
  const secondApp = { ...app, appId: '2', appCode: 'second', appName: 'Second App', appVersion: '0' };
  const secondTemplate = { ...template, templateId: '201', appId: '2', templateName: '第二应用配置' };
  let resolveFirst!: (value: typeof template[]) => void;
  const first = new Promise<typeof template[]>(resolve => { resolveFirst = resolve; });
  vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app, secondApp]);
  vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockImplementation(id => id === '1' ? first : Promise.resolve([secondTemplate]));
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
  vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
  vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
  vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);
  const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false } }), { status: 200 }));
  vi.stubGlobal('fetch', fetcher);
  const user = userEvent.setup();
  render(<TenantAppInitializationPage />);
  await waitFor(() => expect(iamApi.listTenantAppInitializationTemplates).toHaveBeenCalledWith('1'));
  await user.click(screen.getAllByRole('combobox')[0]);
  await user.click(screen.getByText('Second App（second）'));
  expect(await screen.findByText('第二应用配置')).toBeInTheDocument();
  await act(async () => resolveFirst([template]));
  expect(screen.queryByText('示例应用默认初始化')).not.toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: '版本历史' }));
  await screen.findByText('此范围尚未配置版本记录');
  expect(fetcher.mock.calls[0][0]).toContain('/templates/201/history?');
  cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals();
});
