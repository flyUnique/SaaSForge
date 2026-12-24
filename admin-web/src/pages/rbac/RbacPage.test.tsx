import { getRolePermissionMenuGroups } from '../../../../packages/platform-console/src/test-support/rolePermissionCatalog';
import { renderWithDesign as render } from '../../../../packages/platform-console/src/test-support/renderWithDesign';
import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { usePermission } from '../../features/permissions/usePermission';
import { ApiError } from '../../shared/api/httpClient';
import { RbacPage } from './RbacPage';

vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({ me: { tenant: { tenantName: '运营租户' } } })
}));

const iamApiMock = vi.hoisted(() => ({
  addRoleUsers: vi.fn(),
  assignOrgMember: vi.fn(),
  createEmployee: vi.fn(),
  createPermission: vi.fn(),
  createRole: vi.fn(),
  deleteEmployee: vi.fn(),
  deleteOrgUnit: vi.fn(),
  deleteRole: vi.fn(),
  getEmployeeDetail: vi.fn(),
  listAssignableRoleUsers: vi.fn(),
  listDataScopes: vi.fn(),
  listEmployeeOrganizations: vi.fn(),
  listOrgPositions: vi.fn(),
  listOrgUnits: vi.fn(),
  listRoleMenuPermissions: vi.fn(),
  listPermissions: vi.fn(),
  listRoleDataScopeIds: vi.fn(),
  listRolePermissionIds: vi.fn(),
  listRoleUsers: vi.fn(),
  listRoles: vi.fn(),
  replaceRolePermissions: vi.fn(),
  replaceUserRoles: vi.fn(),
  removeOrgMember: vi.fn(),
  removeRoleUser: vi.fn(),
  setPrimaryOrgMember: vi.fn(),
  switchOrgMember: vi.fn(),
  updateEmployee: vi.fn(),
  updatePermission: vi.fn(),
  updateOrgUnit: vi.fn()
}));

vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: React.ReactNode }) => <>{children}</>
}));

vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: vi.fn(() => true)
}));

vi.mock('../../shared/api/iamApi', () => iamApiMock);

const roles = [
  {
    tenantId: 'tenant-platform',
    roleId: 'role-admin',
    roleCode: 'ADMIN',
    roleName: '管理员',
    userType: 'INTERNAL',
    status: 'ACTIVE',
    description: '系统管理员',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  },
  {
    tenantId: 'tenant-platform',
    roleId: 'role-super-admin',
    roleCode: 'SUPER_ADMIN',
    roleName: '超级管理员',
    userType: 'INTERNAL',
    status: 'ACTIVE',
    description: '超级管理员',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  }
];

const permissions = [
  {
    tenantId: 'tenant-platform',
    permissionId: 'permission-role-manage',
    permissionCode: 'iam:role:*',
    permissionName: '角色全部权限',
    permissionType: 'MENU',
    resourceCode: 'iam:role',
    actionCode: '*',
    status: 'ACTIVE',
    apiKeyEnabled: false,
    apiKeyRiskLevel: 'FORBIDDEN',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  },
  {
    tenantId: 'tenant-platform',
    permissionId: 'permission-customer-read',
    permissionCode: 'sample:object:read',
    permissionName: '查看客户',
    permissionType: 'API',
    resourceCode: 'sample:object',
    actionCode: 'read',
    status: 'ACTIVE',
    apiKeyEnabled: false,
    apiKeyRiskLevel: 'FORBIDDEN',
    description: '读取客户资料',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  },
  {
    tenantId: 'tenant-platform',
    permissionId: 'permission-customer-update',
    permissionCode: 'sample:object:update',
    permissionName: '编辑客户',
    permissionType: 'API',
    resourceCode: 'sample:object',
    actionCode: 'update',
    status: 'ACTIVE',
    apiKeyEnabled: false,
    apiKeyRiskLevel: 'FORBIDDEN',
    description: '修改客户资料',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  },
  {
    tenantId: 'tenant-platform',
    permissionId: 'permission-customer-layout-config',
    permissionCode: 'sample:object:layout-config',
    permissionName: '调整客户列表布局',
    permissionType: 'BUTTON',
    resourceCode: 'sample:object',
    actionCode: 'layout-config',
    status: 'ACTIVE',
    apiKeyEnabled: false,
    apiKeyRiskLevel: 'FORBIDDEN',
    description: '仅保存本地列表布局偏好',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  }
];

const orgUnits = [
  {
    tenantId: 'tenant-platform',
    orgId: 'org-company',
    orgCode: 'ROOT',
    orgName: '全公司',
    orgType: 'PLATFORM',
    path: '/org-company',
    level: 0,
    sortNo: 0,
    status: 'ACTIVE',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  },
  {
    tenantId: 'tenant-platform',
    orgId: 'org-ops',
    parentId: 'org-company',
    orgCode: 'OPS',
    orgName: '运营部',
    orgType: 'DEPARTMENT',
    path: '/org-company/org-ops',
    level: 1,
    sortNo: 1,
    status: 'ACTIVE',
    createdAt: '2026-07-08T00:00:00Z',
    updatedAt: '2026-07-08T00:00:00Z'
  }
];

const employeePage = {
  items: [
    {
      userId: 'user-root',
      username: 'user-root',
      displayName: '根组织员工',
      status: 'ACTIVE',
      organizationMemberships: [
        { orgId: 'org-company', orgName: '全公司', primaryMember: true, leader: true }
      ],
      primaryOrganization: { orgId: 'org-company', orgName: '全公司', primaryMember: true, leader: true }
    },
    {
      userId: 'user-child',
      username: 'user-child',
      displayName: '运营员工',
      status: 'ACTIVE',
      organizationMemberships: [
        { orgId: 'org-ops', orgName: '运营部', primaryMember: true, leader: false }
      ],
      primaryOrganization: { orgId: 'org-ops', orgName: '运营部', primaryMember: true, leader: false }
    }
  ],
  total: 2,
  pageNo: 1,
  pageSize: 20,
  totalPages: 1,
  hasNext: false
};

const employeeDetail = {
  employee: employeePage.items[1],
  roles: [roles[0]]
};

function setupIamApi() {
  iamApiMock.listRoleMenuPermissions.mockImplementation(async (roleId: string, area: 'BUSINESS' | 'PLATFORM_CONFIG') => {
    const permissions = (await Promise.all(['MENU', 'API', 'BUTTON'].map(permissionType => iamApiMock.listPermissions({ permissionType })))).flat();
    return { area, menus: getRolePermissionMenuGroups(area, area === 'BUSINESS' ? 'ORGANIZATION' : 'ADMIN'), permissions,
      revision: 'revision-1', permissionIds: await iamApiMock.listRolePermissionIds(roleId) };
  });
  iamApiMock.listRoles.mockResolvedValue(roles);
  iamApiMock.listPermissions.mockImplementation((query?: { permissionType?: string }) => {
    if (!query?.permissionType) {
      return Promise.resolve(permissions);
    }
    return Promise.resolve(permissions.filter((permission) => permission.permissionType === query.permissionType));
  });
  iamApiMock.listOrgUnits.mockResolvedValue(orgUnits);
  iamApiMock.listEmployeeOrganizations.mockResolvedValue(employeePage);
  iamApiMock.listOrgPositions.mockResolvedValue([]);
  iamApiMock.createEmployee.mockResolvedValue({ userId: 'user-created' });
  iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);
  iamApiMock.addRoleUsers.mockResolvedValue(undefined);
  iamApiMock.assignOrgMember.mockResolvedValue(undefined);
  iamApiMock.listRoleUsers.mockResolvedValue(employeePage);
  iamApiMock.listAssignableRoleUsers.mockResolvedValue({ ...employeePage, items: [], total: 0 });
  iamApiMock.listDataScopes.mockResolvedValue([]);
  iamApiMock.listRoleDataScopeIds.mockResolvedValue([]);
  iamApiMock.listRolePermissionIds.mockResolvedValue(['permission-role-manage']);
  iamApiMock.replaceRolePermissions.mockResolvedValue(undefined);
  iamApiMock.replaceUserRoles.mockResolvedValue(undefined);
  iamApiMock.removeOrgMember.mockResolvedValue(undefined);
  iamApiMock.removeRoleUser.mockResolvedValue(undefined);
  iamApiMock.setPrimaryOrgMember.mockResolvedValue(undefined);
  iamApiMock.deleteOrgUnit.mockResolvedValue(undefined);
  iamApiMock.deleteEmployee.mockResolvedValue(undefined);
  iamApiMock.deleteRole.mockResolvedValue(undefined);
  iamApiMock.createPermission.mockResolvedValue(permissions[0]);
  iamApiMock.createRole.mockResolvedValue(roles[0]);
  iamApiMock.switchOrgMember.mockResolvedValue(undefined);
  iamApiMock.updateEmployee.mockResolvedValue({ userId: 'user-root' });
  iamApiMock.updatePermission.mockResolvedValue(permissions[2]);
  iamApiMock.updateOrgUnit.mockResolvedValue(orgUnits[1]);
}

describe('RbacPage', () => {
  beforeEach(() => {
    vi.mocked(usePermission).mockReturnValue(true);
    setupIamApi();
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('opens a connected role form and discards its values before reopening', async () => {
    const user = userEvent.setup();
    const errors = vi.spyOn(console, 'error');
    try {
      render(<RbacPage />);
      await user.click(await screen.findByRole('tab', { name: '角色管理' }));
      const create = await screen.findByRole('button', { name: '新建角色' });
      await user.click(create);
      const code = await screen.findByLabelText('角色编码');
      const dialog = code.closest<HTMLElement>('[role="dialog"]')!;
      await user.type(code, 'DRAFT');
      await user.click(within(dialog).getByRole('button', { name: '关闭' }));
      await user.click(await screen.findByRole('button', { name: '放弃修改' }));
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
      await user.click(create);
      expect(await screen.findByLabelText('角色编码')).toHaveValue('');
      expect(iamApiMock.createRole).not.toHaveBeenCalled();
      expect(errors.mock.calls.flat().join(' ')).not.toContain('is not connected to any Form element');
    } finally {
      errors.mockRestore();
    }
  });

  it('shows organization first and keeps the access tabs backed by IAM APIs', async () => {
    render(<RbacPage />);

    expect(await screen.findByRole('tab', { name: '角色管理' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '权限点' })).not.toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '组织架构' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '组织架构' })).toHaveAttribute('aria-selected', 'true');
    await waitFor(() => {
      expect(iamApiMock.listEmployeeOrganizations).toHaveBeenCalledWith({
        pageNo: 1,
        pageSize: 20,
        orgId: 'org-company'
      });
    });
    expect(screen.queryByRole('tab', { name: '角色授权' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '用户授权' })).not.toBeInTheDocument();
  });

  it('loads roles on demand, retries only the failed role list and hides stale role actions', async () => {
    const user = userEvent.setup();
    render(<RbacPage />);
    await waitFor(() => expect(iamApiMock.listEmployeeOrganizations).toHaveBeenCalled());
    expect(iamApiMock.listRoles).not.toHaveBeenCalled();
    await user.click(screen.getByRole('tab', { name: '角色管理' }));
    expect(await screen.findByText('ADMIN')).toBeVisible();
    expect(iamApiMock.listRoles).toHaveBeenCalledTimes(1);
    iamApiMock.listRoles.mockRejectedValueOnce(new Error('internal failure'));
    await user.click(screen.getByRole('button', { name: '刷新角色列表' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('角色列表加载失败');
    expect(screen.queryByText('ADMIN')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /删除 管理员/ })).not.toBeInTheDocument();
    expect(screen.queryByText('internal failure')).not.toBeInTheDocument();
    const retry = screen.getByRole('button', { name: '重试加载角色列表' });
    expect(retry).toHaveTextContent(/重\s*试/);
    retry.focus();
    await user.keyboard('{Enter}');
    expect(await screen.findByText('ADMIN')).toBeVisible();
    expect(retry).toHaveFocus();
    expect(iamApiMock.listRoles).toHaveBeenCalledTimes(3);
    expect(screen.queryByText('角色列表加载失败')).not.toBeInTheDocument();
    expect(iamApiMock.listEmployeeOrganizations).toHaveBeenCalledOnce();
  });

  it('ignores an old role error after leaving and reopening the roles tab', async () => {
    const user = userEvent.setup();
    let reject!: (value: unknown) => void;
    iamApiMock.listRoles.mockImplementationOnce(() => new Promise((_, fail) => { reject = fail; }));
    render(<RbacPage />);
    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await waitFor(() => expect(iamApiMock.listRoles).toHaveBeenCalledOnce());
    await user.click(screen.getByRole('tab', { name: '组织架构' }));
    await user.click(screen.getByRole('tab', { name: '角色管理' }));
    expect(await screen.findByText('ADMIN')).toBeVisible();
    await act(async () => reject(new Error('earlier request')));
    expect(screen.queryByText('角色列表加载失败')).not.toBeInTheDocument();
    expect(screen.getByText('ADMIN')).toBeVisible();
  });

  it('opens the blue role detail action and returns to role list', async () => {
    const user = userEvent.setup();
    render(<RbacPage />);

    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await screen.findByText('ADMIN');
    const configureButton = screen.getAllByRole('button', { name: '配置权限' })[0];
    expect(configureButton).toHaveClass('ant-btn-primary');
    expect(screen.getByRole('heading', { level: 1, name: '角色列表' })).toBeVisible();
    expect(screen.getAllByText('内部用户').length).toBeGreaterThan(0);
    const scroller = document.scrollingElement ?? document.documentElement;
    scroller.scrollTop = 360;
    await user.click(configureButton);

    expect(screen.getByRole('heading', { level: 1, name: '角色详情' })).toBeVisible();
    expect(screen.getByRole('button', { name: '返回角色管理' })).toHaveFocus();
    expect(scroller.scrollTop).toBe(0);

    expect(screen.getByRole('tab', { name: '角色管理' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '组织架构' })).toBeInTheDocument();
    expect(await screen.findByRole('tab', { name: '功能权限' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tab', { name: '用户' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '数据权限' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '返回角色管理' }));

    expect(await screen.findByText('角色列表')).toBeVisible();
    expect(configureButton).toHaveFocus();
    expect(scroller.scrollTop).toBe(360);
    scroller.scrollTop = 0;
  });

  it('lets role readers review saved scope assignments without permission to edit them', async () => {
    vi.mocked(usePermission).mockImplementation(required => !required?.includes('iam:role:grant-permission'));
    const user = userEvent.setup();
    render(<RbacPage />);
    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await screen.findByText('ADMIN');
    await user.click(screen.getAllByRole('button', { name: '查看角色' })[0]);
    expect(await screen.findByRole('button', { name: '保存功能权限' })).toBeDisabled();
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await waitFor(() => expect(screen.getByText(/请联系租户管理员/)).toBeVisible());
    expect(iamApiMock.listRoleDataScopeIds).toHaveBeenCalledWith('role-admin');
    expect(screen.queryByRole('button', { name: '维护数据范围' })).not.toBeInTheDocument();
  });

  it('uses grant-role permission independently for role user mutations', async () => {
    vi.mocked(usePermission).mockImplementation((requiredPermissions) =>
      !requiredPermissions?.includes('iam:user:grant-role')
    );
    const user = userEvent.setup();
    iamApiMock.listRoleMenuPermissions.mockResolvedValueOnce({
      area: 'BUSINESS',
      menus: [{ directoryName: '示例权限目录', menuKey: 'records', menuName: '示例记录',
        menuPermissionCodes: [], actionPermissionCodes: ['sample:object:read'] }],
      permissions,
      revision: 'revision-1', permissionIds: ['permission-role-manage']
    });
    render(<RbacPage />);

    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await screen.findByText('ADMIN');
    await user.click(screen.getAllByRole('button', { name: '配置权限' })[0]);

    await user.click(await screen.findByRole('tab', { name: '用户' }));
    expect(await screen.findByRole('button', { name: '添加用户' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '移除 根组织员工' })).toBeDisabled();
    await user.click(screen.getByRole('tab', { name: '功能权限' }));
    for (const title of ['示例权限目录', '示例记录']) {
      const switcher = (await screen.findByText(title)).closest('.ant-tree-treenode')?.querySelector('.ant-tree-switcher');
      expect(switcher).toBeTruthy();
      await user.click(switcher!);
    }
    const permission = await screen.findByLabelText('查看客户');
    await user.click(permission);
    expect(await screen.findByRole('button', { name: '保存功能权限' })).toBeEnabled();
  });

  it('lists all organization employees from the default root organization without frontend subtree fan-out', async () => {
    render(<RbacPage />);

    await waitFor(() => {
      expect(iamApiMock.listEmployeeOrganizations).toHaveBeenCalledWith({
        pageNo: 1,
        pageSize: 20,
        orgId: 'org-company'
      });
    });
    expect(await screen.findByText('user-root')).toBeInTheDocument();
    expect(screen.getByText('user-child')).toBeInTheDocument();
    expect(screen.getByText('全公司员工')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '全部员工' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '删除部门' })).not.toBeInTheDocument();
  });

  it('opens employee detail and assigns a role inside the role tab', async () => {
    const user = userEvent.setup();
    render(<RbacPage />);

    await screen.findByText('user-child');
    await user.click(screen.getAllByRole('button', { name: '查看详情' })[1]);
    expect(await screen.findByRole('heading', { name: '运营员工' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '分配角色' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '新增角色' }));
    const dialog = await screen.findByRole('dialog');
    const grant = within(dialog).getByRole('button', { name: '授予角色' });
    expect(grant).toBeDisabled();
    expect(dialog).toHaveTextContent('运营租户');
    expect(dialog).toHaveTextContent('运营员工');
    await user.click(grant);
    await user.keyboard('{Enter}');
    expect(iamApiMock.addRoleUsers).not.toHaveBeenCalled();
    await user.click(within(dialog).getByLabelText('角色'));
    await user.click(await screen.findByText('SUPER_ADMIN · 超级管理员'));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('超级管理员');
    await user.click(grant);

    await waitFor(() => {
      expect(iamApiMock.addRoleUsers).toHaveBeenCalledWith('role-super-admin', ['user-child']);
      expect(iamApiMock.replaceUserRoles).not.toHaveBeenCalled();
    });
  });

  it('opens employee detail from the organization list and returns to the list', async () => {
    const user = userEvent.setup();
    render(<RbacPage />);

    await screen.findByText('user-child');
    await user.click(screen.getAllByRole('button', { name: '查看详情' })[1]);

    expect(await screen.findByRole('heading', { name: '运营员工' })).toBeInTheDocument();
    expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledWith('user-child');

    await user.click(screen.getByRole('button', { name: '返回组织架构' }));

    expect(await screen.findByText('user-child')).toBeInTheDocument();
    expect(screen.getByText('全公司员工')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '全部员工' })).not.toBeInTheDocument();
  });

  it('restores the selected organization, page and employee trigger on return', async () => {
    const user = userEvent.setup();
    iamApiMock.listEmployeeOrganizations.mockResolvedValue({
      ...employeePage, items: [employeePage.items[1]], total: 21, totalPages: 2
    });
    render(<RbacPage />);
    await user.click(await screen.findByText('运营部', { selector: '.ant-tree-title' }));
    const list = screen.getByRole('region', { name: '员工列表' });
    await user.click(await within(list).findByTitle('2'));
    await waitFor(() => expect(iamApiMock.listEmployeeOrganizations).toHaveBeenLastCalledWith({
      orgId: 'org-ops', pageNo: 2, pageSize: 20
    }));
    const details = within(list).getByRole('button', { name: '查看详情' });
    const scroller = document.scrollingElement ?? document.documentElement;
    scroller.scrollTop = 240;
    await user.click(details);
    expect(scroller.scrollTop).toBe(0);
    expect(screen.getByRole('button', { name: '返回组织架构' })).toHaveFocus();
    expect(await screen.findByRole('heading', { level: 1, name: '运营员工' })).toBeVisible();
    expect(screen.getAllByText('已启用').length).toBeGreaterThan(0);
    await user.click(await screen.findByRole('button', { name: '返回组织架构' }));
    await waitFor(() => expect(iamApiMock.listEmployeeOrganizations).toHaveBeenLastCalledWith({
      orgId: 'org-ops', pageNo: 2, pageSize: 20
    }));
    expect(screen.getByRole('heading', { name: '运营部及下级员工' })).toBeVisible();
    expect(details).toHaveFocus();
    expect(scroller.scrollTop).toBe(240);
    scroller.scrollTop = 0;
  });


  it('guards the outer organization tab while role permissions are unsaved', async () => {
    const user = userEvent.setup();
    iamApiMock.listRoleMenuPermissions.mockResolvedValueOnce({
      area: 'BUSINESS',
      menus: [{ directoryName: '示例权限目录', menuKey: 'records', menuName: '示例记录',
        menuPermissionCodes: [], actionPermissionCodes: ['sample:object:read'] }],
      permissions,
      revision: 'revision-1', permissionIds: ['permission-role-manage']
    });
    render(<RbacPage />);
    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await user.click((await screen.findAllByRole('button', { name: '配置权限' }))[0]);
    for (const title of ['示例权限目录', '示例记录']) {
      const switcher = (await screen.findByText(title)).closest('.ant-tree-treenode')?.querySelector('.ant-tree-switcher');
      expect(switcher).toBeTruthy();
      await user.click(switcher!);
    }
    const permission = await screen.findByLabelText('查看客户');
    await user.click(permission);
    const organization = screen.getByRole('tab', { name: '组织架构' });
    await user.click(organization);
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(organization).toHaveAttribute('aria-selected', 'false');
    expect(permission).toBeChecked();

    await user.click(organization);
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    expect(organization).toHaveAttribute('aria-selected', 'true');
    expect(iamApiMock.replaceRolePermissions).not.toHaveBeenCalled();
  });

  it('deletes a role after confirming it has no assigned users', async () => {
    const user = userEvent.setup();
    render(<RbacPage />);

    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await screen.findByText('ADMIN');
    await user.click(within(screen.getByRole('row', { name: /ADMIN 管理员/ })).getByRole('button', { name: '删除 管理员' }));
    const submit = await screen.findByRole('button', { name: '删除角色' });
    const dialog = submit.closest<HTMLElement>('[role="dialog"]')!;
    expect(within(dialog).getAllByText('删除角色“管理员”（ADMIN）？')).not.toHaveLength(0);
    expect(iamApiMock.deleteRole).not.toHaveBeenCalled();
    await user.click(submit);

    await waitFor(() => {
      expect(iamApiMock.deleteRole).toHaveBeenCalledWith('role-admin');
    });
    expect(iamApiMock.listRoles).toHaveBeenCalledTimes(2);
  });

  it('keeps the role when deletion is blocked by assigned users', async () => {
    const user = userEvent.setup();
    iamApiMock.deleteRole.mockRejectedValueOnce(new ApiError(
      'validation',
      'role still has assigned users',
      409,
      'IAM_ROLE_IN_USE'
    ));
    render(<RbacPage />);

    await user.click(await screen.findByRole('tab', { name: '角色管理' }));
    await screen.findByText('ADMIN');
    await user.click(within(screen.getByRole('row', { name: /ADMIN 管理员/ })).getByRole('button', { name: '删除 管理员' }));
    const submit = await screen.findByRole('button', { name: '删除角色' });
    const dialog = submit.closest<HTMLElement>('[role="dialog"]')!;
    expect(within(dialog).getAllByText('删除角色“管理员”（ADMIN）？')).not.toHaveLength(0);
    expect(iamApiMock.deleteRole).not.toHaveBeenCalled();
    await user.click(submit);

    await waitFor(() => {
      expect(iamApiMock.deleteRole).toHaveBeenCalledWith('role-admin');
    });
    expect(await within(dialog).findByText('角色仍有关联用户，无法删除')).toBeVisible();
    expect(iamApiMock.listRoles).toHaveBeenCalledTimes(1);
    expect(screen.getByText('ADMIN')).toBeInTheDocument();
  });
});
