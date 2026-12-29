import { ApiError } from '../../../shared/api/httpClient';
import { getRolePermissionMenuGroups } from '../../../../../packages/platform-console/src/test-support/rolePermissionCatalog';
import { renderWithDesign as render } from '../../../../../packages/platform-console/src/test-support/renderWithDesign';
import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, Link, RouterProvider } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { RoleDetailPanel } from './RoleDetailPanel';

const iamApiMock = vi.hoisted(() => ({
  addRoleUsers: vi.fn(),
  listAssignableRoleUsers: vi.fn(),
  listDataScopes: vi.fn(),
  listRoleMenuPermissions: vi.fn(),
  listPermissions: vi.fn(),
  listRoleDataScopeIds: vi.fn(),
  listRolePermissionIds: vi.fn(),
  listRoleUsers: vi.fn(),
  removeRoleUser: vi.fn(),
  replaceRoleDataScopes: vi.fn(),
  replaceRolePermissions: vi.fn()
}));

vi.mock('../../../shared/api/iamApi', () => iamApiMock);

const role = {
  tenantId: '1',
  roleId: '5001',
  roleCode: 'OPERATIONS',
  roleName: '运营',
  userType: 'INTERNAL' as const,
  status: 'ACTIVE' as const,
  createdAt: '2026-07-11T00:00:00Z',
  updatedAt: '2026-07-11T00:00:00Z'
};

const permissions = [
  { permissionId: '6029', permissionCode: 'iam:role:read', permissionName: '查看员工和角色目录', permissionType: 'API' as const, resourceCode: 'iam:role', actionCode: 'read', status: 'ACTIVE' as const, createdAt: '', updatedAt: '' },
  { permissionId: '6028', permissionCode: 'iam:permission:read', permissionName: '查看权限目录', permissionType: 'API' as const, resourceCode: 'iam:permission', actionCode: 'read', status: 'ACTIVE' as const, createdAt: '', updatedAt: '' },
  { permissionId: '6024', permissionCode: 'data-exchange:data-source:*', permissionName: 'data-exchange:data-source全部权限', permissionType: 'MENU' as const, resourceCode: 'data-exchange:data-source', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  { permissionId: '6025', permissionCode: 'data-exchange:query:*', permissionName: 'data-exchange:query全部权限', permissionType: 'MENU' as const, resourceCode: 'data-exchange:query', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  { permissionId: '6026', permissionCode: 'data-exchange:template:*', permissionName: 'data-exchange:template全部权限', permissionType: 'MENU' as const, resourceCode: 'data-exchange:template', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  { permissionId: '6027', permissionCode: 'data-exchange:job:*', permissionName: 'data-exchange:job全部权限', permissionType: 'MENU' as const, resourceCode: 'data-exchange:job', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  { permissionId: '6021', permissionCode: 'audit:operation-log:*', permissionName: '审计全部权限', permissionType: 'MENU' as const, resourceCode: 'audit:operation-log', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  { permissionId: '6022', permissionCode: 'notification:message:*', permissionName: '消息全部权限', permissionType: 'MENU' as const, resourceCode: 'notification:message', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  { permissionId: '6023', permissionCode: 'file-parsing:profile:*', permissionName: '解析配置全部权限', permissionType: 'MENU' as const, resourceCode: 'file-parsing:profile', actionCode: '*', status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z' },
  {
    permissionId: '6001',
    permissionCode: 'iam:role:*',
    permissionName: '角色全部权限',
    permissionType: 'MENU' as const,
    resourceCode: 'iam:role',
    actionCode: '*',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6002',
    permissionCode: 'workflow:template:*',
    permissionName: '工作流模板全部权限',
    permissionType: 'MENU' as const,
    resourceCode: 'workflow:template',
    actionCode: '*',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6009',
    permissionCode: 'iam:org:*',
    permissionName: '组织全部权限',
    permissionType: 'MENU' as const,
    resourceCode: 'iam:org',
    actionCode: '*',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6010',
    permissionCode: 'iam:permission:*',
    permissionName: '权限点全部权限',
    permissionType: 'MENU' as const,
    resourceCode: 'iam:permission',
    actionCode: '*',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6003',
    permissionCode: 'workflow:template:edit',
    permissionName: '编辑工作流模板',
    permissionType: 'API' as const,
    resourceCode: 'workflow:template',
    actionCode: 'edit',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6004',
    permissionCode: 'iam:role:grant-permission',
    permissionName: '授权角色权限',
    permissionType: 'API' as const,
    resourceCode: 'iam:role',
    actionCode: 'grant-permission',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6005',
    permissionCode: 'iam:role:create',
    permissionName: '创建角色',
    permissionType: 'API' as const,
    resourceCode: 'iam:role',
    actionCode: 'create',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6011',
    permissionCode: 'iam:user:create',
    permissionName: '新建员工',
    permissionType: 'API' as const,
    resourceCode: 'iam:user',
    actionCode: 'create',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6012',
    permissionCode: 'iam:user:grant-role',
    permissionName: '分配用户角色',
    permissionType: 'API' as const,
    resourceCode: 'iam:user',
    actionCode: 'grant-role',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6013',
    permissionCode: 'file-parsing:profile:write',
    permissionName: '编辑解析配置',
    permissionType: 'API' as const,
    resourceCode: 'file-parsing:profile',
    actionCode: 'write',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6014',
    permissionCode: 'file-parsing:profile:publish',
    permissionName: '发布解析配置',
    permissionType: 'API' as const,
    resourceCode: 'file-parsing:profile',
    actionCode: 'publish',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6007',
    permissionCode: 'audit:operation-log:read',
    permissionName: '查看合规与审计',
    permissionType: 'API' as const,
    resourceCode: 'audit:operation-log',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6008',
    permissionCode: 'notification:message:read',
    permissionName: '查看消息记录',
    permissionType: 'API' as const,
    resourceCode: 'notification:message',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6901',
    permissionCode: 'iam:raw-api:read',
    permissionName: '未绑定接口权限',
    permissionType: 'API' as const,
    resourceCode: 'iam:raw-api',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6902',
    permissionCode: 'data-exchange:data-source:read',
    permissionName: '查看数据源',
    permissionType: 'API' as const,
    resourceCode: 'data-exchange:data-source',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6903',
    permissionCode: 'data-exchange:query:read',
    permissionName: '查看查询',
    permissionType: 'API' as const,
    resourceCode: 'data-exchange:query',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6904',
    permissionCode: 'data-exchange:data-source:create',
    permissionName: '创建数据源',
    permissionType: 'API' as const,
    resourceCode: 'data-exchange:data-source',
    actionCode: 'create',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    permissionId: '6905',
    permissionCode: 'data-exchange:query:create',
    permissionName: '创建查询',
    permissionType: 'API' as const,
    resourceCode: 'data-exchange:query',
    actionCode: 'create',
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  }
];

const assignedUsersPage = {
  items: [{
    userId: '1001',
    username: 'alice',
    displayName: 'Alice',
    userType: 'INTERNAL' as const,
    status: 'ACTIVE' as const,
    primaryOrganizationName: '运营部'
  }],
  total: 1,
  pageNo: 1,
  pageSize: 20,
  totalPages: 1,
  hasNext: false
};

const assignableUsersPage = {
  items: [{
    userId: '1002',
    username: 'bob',
    displayName: 'Bob',
    userType: 'INTERNAL' as const,
    status: 'ACTIVE' as const,
    primaryOrganizationName: '财务部'
  }],
  total: 1,
  pageNo: 1,
  pageSize: 20,
  totalPages: 1,
  hasNext: false
};

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((promiseResolve, promiseReject) => {
    resolve = promiseResolve;
    reject = promiseReject;
  });
  return { promise, reject, resolve };
}

function arrangeDefaultResponses() {
  iamApiMock.listRoleMenuPermissions.mockImplementation(async (roleId: string, area: 'BUSINESS' | 'PLATFORM_CONFIG') => {
    const permissions = (await Promise.all(['MENU', 'API', 'BUTTON'].map(permissionType => iamApiMock.listPermissions({ permissionType })))).flat();
    return { area, revision: 'revision-1', menus: getRolePermissionMenuGroups(area, area === 'BUSINESS' ? 'ORGANIZATION' : 'ADMIN'), permissions,
      permissionIds: await iamApiMock.listRolePermissionIds(roleId) };
  });
  iamApiMock.listRoleUsers.mockResolvedValue(assignedUsersPage);
  iamApiMock.listAssignableRoleUsers.mockResolvedValue(assignableUsersPage);
  iamApiMock.listPermissions.mockImplementation((query?: { permissionType?: string }) => {
    if (!query?.permissionType) {
      return Promise.resolve(permissions);
    }
    return Promise.resolve(permissions.filter((permission) => permission.permissionType === query.permissionType));
  });
  iamApiMock.listRolePermissionIds.mockResolvedValue(['6001', '6012', '6028']);
  iamApiMock.listDataScopes.mockResolvedValue([
    { dataScopeId: '8001', tenantId: '1', resourceCode: '订单', scopeType: 'ALL', bindingId: null },
    { dataScopeId: '8002', tenantId: '1', resourceCode: '订单', scopeType: 'DEPARTMENT', bindingId: null },
    { dataScopeId: '8101', tenantId: '1', resourceCode: '客户', scopeType: 'SELF', bindingId: null },
    { dataScopeId: '8102', tenantId: '1', resourceCode: '客户', scopeType: 'ASSIGNED', bindingId: null }
  ]);
  iamApiMock.listRoleDataScopeIds.mockResolvedValue(['8001', '8101']);
  iamApiMock.addRoleUsers.mockResolvedValue(undefined);
  iamApiMock.removeRoleUser.mockResolvedValue(undefined);
  iamApiMock.replaceRoleDataScopes.mockResolvedValue(undefined);
  iamApiMock.replaceRolePermissions.mockResolvedValue(undefined);
}

async function expandTreeNode(user: ReturnType<typeof userEvent.setup>, title: string) {
  const titleNode = await screen.findByText(title);
  const treeNode = titleNode.closest('.ant-tree-treenode');
  const switcher = treeNode?.querySelector<HTMLElement>('.ant-tree-switcher');
  expect(switcher).toBeTruthy();
  await user.click(switcher!);
}

describe('RoleDetailPanel', () => {
  it.each([true, false])('opens saved scopes independently after catalog denial, manage=%s', async canManageRole => {
    arrangeDefaultResponses();
    iamApiMock.listRoleMenuPermissions.mockRejectedValueOnce(new ApiError('permission', 'denied', 403));
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole={canManageRole} canGrantRole={false} onBack={vi.fn()} />);
    await screen.findByText(/无权读取功能权限目录/);
    await user.click(screen.getByRole('button', { name: '核对数据范围' }));
    await waitFor(() => expect(screen.getByText('订单 · 全部')).toBeVisible());
    expect(screen.getByText(/无法核对功能权限所需的范围/)).toBeVisible();
    expect(Boolean(screen.queryByRole('button', { name: '维护数据范围' }))).toBe(canManageRole);
    if (!canManageRole) return;
    await user.click(screen.getByRole('button', { name: '维护数据范围' }));
    await user.click(screen.getByRole('combobox', { name: '订单' }));
    await user.click(await screen.findByText('本部门及下级'));
    await user.click(screen.getByRole('button', { name: '保存数据范围' }));
    await user.click(await screen.findByRole('button', { name: '确认修改' }));
    expect(iamApiMock.replaceRoleDataScopes).toHaveBeenCalledWith('5001', {
      dataScopeIds: ['8002', '8101'], expectedDataScopeIds: ['8001', '8101']
    });
  });

  it('requires a choice for every duplicate resource and sends the full original snapshot', async () => {
    arrangeDefaultResponses();
    iamApiMock.listRoleDataScopeIds.mockResolvedValueOnce(['8001', '8002', '8101']);
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await waitFor(() => expect(screen.getByText(/存在多项数据范围/)).toBeVisible());
    expect(screen.getByText('订单 · 全部')).toBeVisible();
    expect(screen.getByText('订单 · 本部门及下级')).toBeVisible();
    await user.click(screen.getByRole('button', { name: '维护数据范围' }));
    expect(screen.getByRole('button', { name: '保存数据范围' })).toBeDisabled();
    await user.click(screen.getByRole('combobox', { name: '订单' }));
    await user.click(await screen.findByText('本部门及下级'));
    await user.click(screen.getByRole('button', { name: '保存数据范围' }));
    await waitFor(() => expect(screen.getByText('订单 · 全部、本部门及下级 → 本部门及下级')).toBeVisible());
    await user.click(screen.getByRole('button', { name: '确认修改' }));
    expect(iamApiMock.replaceRoleDataScopes).toHaveBeenCalledWith('5001', {
      dataScopeIds: ['8002', '8101'], expectedDataScopeIds: ['8001', '8002', '8101']
    });
  });

  it('preserves the local edit and shows changed server grants on conflict', async () => {
    arrangeDefaultResponses();
    iamApiMock.replaceRolePermissions.mockRejectedValueOnce(new ApiError('validation', 'conflict', 409, 'IAM_ROLE_PERMISSIONS_CHANGED'));
    const user = userEvent.setup();
    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    const permission = await screen.findByLabelText('角色管理');
    await user.click(permission);
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    expect(await screen.findByText(/服务器已撤销/)).toBeVisible();
    expect(screen.getByRole('button', { name: /刷\s*新/ })).toHaveFocus();
    expect(permission).not.toBeChecked();
    expect(screen.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
  });

  it('checks actual role scopes without a write and gives an explicit maintenance handoff', async () => {
    arrangeDefaultResponses();
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole={false} canGrantRole={false} onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await waitFor(() => expect(screen.getByText('订单 · 全部')).toBeVisible());
    expect(screen.getByText('客户 · 本人')).toBeVisible();
    expect(screen.getByText(/联系.*租户管理员/)).toBeVisible();
    expect(iamApiMock.replaceRoleDataScopes).not.toHaveBeenCalled();
  });

  it('flags missing MCP scope for a saved menu wildcard without granting it', async () => {
    arrangeDefaultResponses();
    iamApiMock.listRoleMenuPermissions.mockResolvedValueOnce({
      area: 'BUSINESS', revision: 'revision-1', menus: [], permissionIds: ['9911'],
      permissions: [catalogPermission('9911', 'mcp:server:*', 'MCP Server 全部权限', 'MENU')]
    });
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await waitFor(() => expect(screen.getByText(/MCP Server 需要 mcp:server 的全部数据范围/)).toBeVisible());
    expect(iamApiMock.replaceRoleDataScopes).not.toHaveBeenCalled();
  });

  it('handles a failed scope query without showing empty scopes and can recheck', async () => {
    arrangeDefaultResponses();
    iamApiMock.listRoleDataScopeIds.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce([]);
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await waitFor(() => expect(screen.getByText(/数据范围加载失败/)).toBeVisible());
    await user.click(screen.getByRole('button', { name: '重新核对' }));
    expect(await screen.findByText(/本角色尚未分配数据范围/)).toBeVisible();
    expect(iamApiMock.replaceRoleDataScopes).not.toHaveBeenCalled();
  });

  it('requires explicit confirmation and preserves unrelated data scopes', async () => {
    arrangeDefaultResponses();
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await user.click(await screen.findByRole('button', { name: '维护数据范围' }));
    expect(screen.getByRole('button', { name: '保存数据范围' })).toBeDisabled();
    await user.click(screen.getByRole('combobox', { name: '订单' }));
    await user.click(await screen.findByText('本部门及下级'));
    await user.click(screen.getByRole('button', { name: '保存数据范围' }));
    await screen.findByRole('button', { name: '确认修改' });
    await waitFor(() => expect(screen.getByText('订单 · 全部 → 本部门及下级')).toBeVisible());
    expect(iamApiMock.replaceRoleDataScopes).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '确认修改' }));
    await waitFor(() => expect(iamApiMock.replaceRoleDataScopes).toHaveBeenCalledWith('5001', {
      dataScopeIds: ['8002', '8101'], expectedDataScopeIds: ['8001', '8101']
    }));
  });

  it('refuses a stale scope replacement when another change landed after review', async () => {
    arrangeDefaultResponses();
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '核对数据范围' }));
    await user.click(await screen.findByRole('button', { name: '维护数据范围' }));
    await user.click(screen.getByRole('combobox', { name: '订单' }));
    await user.click(await screen.findByText('本部门及下级'));
    iamApiMock.replaceRoleDataScopes.mockRejectedValueOnce(new ApiError('validation', 'conflict', 409, 'IAM_ROLE_DATA_SCOPES_CHANGED'));
    await user.click(screen.getByRole('button', { name: '保存数据范围' }));
    await user.click(await screen.findByRole('button', { name: '确认修改' }));
    expect(await screen.findByText(/数据范围已发生变化/)).toBeVisible();
    expect(iamApiMock.replaceRoleDataScopes).toHaveBeenCalledOnce();
    expect(iamApiMock.listRoleDataScopeIds).toHaveBeenCalledOnce();
    expect(screen.getByRole('button', { name: '保存数据范围' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '重新核对' })).toBeEnabled();
    expect(screen.getByText('本部门及下级', { selector: '.ant-select-selection-item' })).toBeVisible();
  });

  it('can grant site read and verify without granting any credential read', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const catalog = [
      catalogPermission('8511', 'external-automation:account:read', '读取外部站点', 'API'),
      catalogPermission('8512', 'external-automation:account:verify', '验证外部站点', 'API'),
      catalogPermission('8513', 'credential:record:read', '读取租户凭据', 'API'),
      catalogPermission('8514', 'credential:app-record:read', '读取 App 凭据', 'API'),
      catalogPermission('8515', 'credential:platform-record:read', '读取平台凭据', 'API')
    ];
    iamApiMock.listPermissions.mockImplementation(async ({ permissionType }) => catalog.filter(p => p.permissionType === permissionType));
    iamApiMock.listRolePermissionIds.mockResolvedValue([]);
    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '运行与集成');
    expect(screen.queryByLabelText('凭据与外部账号')).not.toBeInTheDocument();
    await expandTreeNode(user, '外部站点账号');
    await user.click(await screen.findByLabelText('读取外部站点'));
    await user.click(await screen.findByLabelText('验证外部站点'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['8511', '8512'], 'PLATFORM_CONFIG', 'revision-1'));
  });

  it('loads only the business and runtime catalog and disables unchanged submissions', async () => {
    arrangeDefaultResponses();
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await waitFor(() => expect(iamApiMock.listRoleMenuPermissions).toHaveBeenCalledWith('5001', 'BUSINESS'));
    expect(await screen.findByText('流程与任务')).toBeInTheDocument();
    expect(screen.queryByLabelText('AI 模型管理')).not.toBeInTheDocument();
    expect(screen.getByText(/共用菜单及操作权限在任一平台修改均同步生效/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
    expect(iamApiMock.replaceRolePermissions).not.toHaveBeenCalled();
  });

  it('refuses to save after a scoped catalog load failure', async () => {
    arrangeDefaultResponses();
    iamApiMock.listRoleMenuPermissions.mockRejectedValue(new Error('catalog unavailable'));
    const user = userEvent.setup();
    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    expect(await screen.findByText('角色功能权限加载失败，请重试。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '核对数据范围' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
    expect(iamApiMock.replaceRolePermissions).not.toHaveBeenCalled();
  });

  it('discards a late configuration response after switching to the business area', async () => {
    arrangeDefaultResponses();
    const old = deferred<{ area: string; revision: string; menus: ReturnType<typeof getRolePermissionMenuGroups>; permissions: typeof permissions; permissionIds: string[] }>();
    iamApiMock.listRoleMenuPermissions.mockReturnValueOnce(old.promise);
    const user = userEvent.setup();
    const page = render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    page.rerender(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await screen.findByText('流程与任务');
    await act(async () => old.resolve({ area: 'PLATFORM_CONFIG', revision: 'revision-1', menus: getRolePermissionMenuGroups(), permissions, permissionIds: [] }));
    expect(screen.queryByLabelText('AI 模型管理')).not.toBeInTheDocument();
    expect(screen.getByText(/当前维护业务菜单与运行中心/)).toBeInTheDocument();
  });

  function catalogPermission(id: string, code: string, name: string, type: 'API' | 'MENU') {
    return {
      permissionId: id, permissionCode: code, permissionName: name, permissionType: type,
      resourceCode: code.split(':').slice(0, -1).join(':'), actionCode: code.split(':').slice(-1)[0]!,
      status: 'ACTIVE' as const, createdAt: '2026-10-13T00:00:00Z', updatedAt: '2026-10-13T00:00:00Z'
    };
  }

  it('grants the cache resource wildcard and its exact cross-resource runtime action together', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const catalog = [
      catalogPermission('8201', 'cache:policy:*', '缓存策略全部权限', 'MENU'),
      catalogPermission('8202', 'cache:policy:read', '读取缓存策略', 'API'),
      catalogPermission('8203', 'cache:policy:write', '编辑缓存策略', 'API'),
      catalogPermission('8204', 'cache:policy:restore', '恢复缓存策略', 'API'),
      catalogPermission('8205', 'cache:runtime:read', '读取缓存运行状态', 'API')
    ];
    iamApiMock.listPermissions.mockImplementation(async ({ permissionType }) => catalog.filter(p => p.permissionType === permissionType));
    iamApiMock.listRolePermissionIds.mockResolvedValue([]);
    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    await user.click(await screen.findByLabelText('缓存策略'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['8201', '8205'], 'PLATFORM_CONFIG', 'revision-1'));
  });

  it('keeps every owned resource aggregate when a menu contains several resources', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const catalog = [
      catalogPermission('8301', 'contract:template:*', '合同模板全部权限', 'MENU'),
      catalogPermission('8302', 'contract:signing-identity:*', '签署身份全部权限', 'MENU'),
      catalogPermission('8303', 'contract:instance:*', '合同实例全部权限', 'MENU'),
      catalogPermission('8311', 'contract:template:read', '读取合同模板', 'API'),
      catalogPermission('8312', 'contract:signing-identity:read', '读取签署身份', 'API'),
      catalogPermission('8313', 'contract:instance:read', '读取合同实例', 'API')
    ];
    iamApiMock.listPermissions.mockImplementation(async ({ permissionType }) => catalog.filter(p => p.permissionType === permissionType));
    iamApiMock.listRolePermissionIds.mockResolvedValue([]);
    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '通知与合同');
    await user.click(await screen.findByLabelText('合同管理'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['8301', '8302', '8303'], 'PLATFORM_CONFIG', 'revision-1'));
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.unstubAllGlobals();
  });

  it('guards unsaved permission refresh and freezes checkboxes during an actual save', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const pending = deferred<void>();
    iamApiMock.replaceRolePermissions.mockReturnValueOnce(pending.promise);
    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    const checkbox = await screen.findByLabelText('角色管理');
    await user.click(checkbox);
    expect(checkbox).not.toBeChecked();
    await user.click(screen.getByRole('button', { name: /刷\s*新/ }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(checkbox).not.toBeChecked();
    expect(iamApiMock.listRolePermissionIds).toHaveBeenCalledOnce();
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledOnce());
    expect(checkbox).toBeDisabled();
    expect(screen.getByRole('button', { name: /刷\s*新/ })).toBeDisabled();
    await act(async () => pending.reject(new Error('save unavailable')));
    expect(await screen.findByText(/角色功能权限保存失败/)).toBeVisible();
    expect(checkbox).not.toBeDisabled();
    expect(checkbox).not.toBeChecked();
    await user.click(screen.getByRole('button', { name: /刷\s*新/ }));
    await user.click(await screen.findByRole('button', { name: '放弃并刷新' }));
    await waitFor(() => expect(iamApiMock.listRolePermissionIds).toHaveBeenCalledTimes(2));
    expect(await screen.findByLabelText('角色管理')).toBeChecked();
    expect(screen.queryByText(/角色功能权限保存失败/)).not.toBeInTheDocument();
  });

  it('defaults to functional permissions and preserves the unchanged menu wildcard', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    expect(await screen.findByRole('tab', { name: '功能权限' })).toHaveAttribute('aria-selected', 'true');
    expect(iamApiMock.listRoleUsers).not.toHaveBeenCalled();
    expect(screen.queryByRole('tab', { name: '数据权限' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '用户' }));
    expect(await screen.findByText('Alice')).toBeInTheDocument();
    expect(iamApiMock.listRoleUsers).toHaveBeenCalledWith('5001', { pageNo: 1, pageSize: 20 });
    expect(iamApiMock.listDataScopes).not.toHaveBeenCalled();
    expect(iamApiMock.listRoleDataScopeIds).not.toHaveBeenCalled();

    await user.click(screen.getByRole('tab', { name: '功能权限' }));
    await waitFor(() => {
      expect(iamApiMock.listPermissions).toHaveBeenCalledWith({ permissionType: 'MENU' });
      expect(iamApiMock.listPermissions).toHaveBeenCalledWith({ permissionType: 'API' });
      expect(iamApiMock.listPermissions).toHaveBeenCalledWith({ permissionType: 'BUTTON' });
      expect(iamApiMock.listPermissions.mock.invocationCallOrder[0])
        .toBeLessThan(iamApiMock.listRolePermissionIds.mock.invocationCallOrder[0]);
    });
    expect(await screen.findByText('系统与权限')).toBeInTheDocument();
    expect(screen.queryByLabelText('员工和角色')).not.toBeInTheDocument();
    await expandTreeNode(user, '系统管理');
    expect(await screen.findByLabelText('员工和角色')).not.toBeChecked();
    expect(screen.getByLabelText('员工和角色').closest('.ant-checkbox')).toHaveClass('ant-checkbox-indeterminate');
    await expandTreeNode(user, '员工和角色');
    expect(await screen.findByLabelText('角色管理')).toBeChecked();
    expect(screen.getByLabelText('组织架构')).not.toBeChecked();
    expect(screen.getByLabelText('权限点')).not.toBeChecked();
    expect(screen.queryByLabelText('未绑定接口权限')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
    expect(iamApiMock.replaceRolePermissions).not.toHaveBeenCalled();
  });

  it('renders API-backed action permissions under configured menus', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '数据分析');
    await expandTreeNode(user, '数据接入');

    expect(await screen.findByLabelText('数据接入')).toBeEnabled();
    expect(screen.getByLabelText('创建数据源')).toBeEnabled();
    expect(screen.getByLabelText('创建查询')).toBeEnabled();
    expect(screen.queryByLabelText('未绑定接口权限')).not.toBeInTheDocument();

    await user.click(screen.getByLabelText('创建数据源'));
    expect(screen.getByLabelText('数据接入')).not.toBeChecked();
    expect(screen.getByLabelText('数据接入').closest('.ant-checkbox')).toHaveClass('ant-checkbox-indeterminate');
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));

    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6904'], 'PLATFORM_CONFIG', 'revision-1');
    });
  });

  it('treats page tabs as child menus under the owning menu', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');

    expect(await screen.findByLabelText('组织架构')).toBeEnabled();
    expect(screen.getByLabelText('角色管理')).toBeEnabled();
    expect(screen.getByLabelText('权限点')).not.toBeChecked();

    await user.click(screen.getByLabelText('员工和角色'));
    expect(screen.getByLabelText('员工和角色')).toBeChecked();
    expect(screen.getByLabelText('组织架构')).toBeChecked();
    expect(screen.getByLabelText('角色管理')).toBeChecked();

    expect(await screen.findByLabelText('权限点')).toBeEnabled();
    expect(screen.getByLabelText('权限点')).not.toBeChecked();

    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6009', '6001', '6011', '6028', '6012'], 'PLATFORM_CONFIG', 'revision-1');
    });
  });

  it('keeps explicit buttons under their owning child menu only', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    await expandTreeNode(user, '组织架构');
    await expandTreeNode(user, '角色管理');

    expect(await screen.findByLabelText('新建员工')).toBeEnabled();
    expect(await screen.findByLabelText('分配用户角色')).toBeEnabled();
    expect(screen.getAllByLabelText('新建员工')).toHaveLength(1);
    expect(screen.getAllByLabelText('分配用户角色')).toHaveLength(1);

    await user.click(screen.getByLabelText('新建员工'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6011'], 'PLATFORM_CONFIG', 'revision-1');
    });
  });

  it('treats a checked menu as all permissions and concrete buttons as partial menu selection', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce(['6001', '6012', '6028']);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    await expandTreeNode(user, '角色管理');
    expect(await screen.findByLabelText('角色管理')).toBeChecked();
    expect(screen.getByLabelText('授权角色权限')).toBeChecked();
    expect(screen.getByLabelText('授权角色权限')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
    expect(iamApiMock.replaceRolePermissions).not.toHaveBeenCalled();

    cleanup();
    vi.clearAllMocks();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce(['6004']);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    await expandTreeNode(user, '角色管理');
    expect(await screen.findByLabelText('角色管理')).not.toBeChecked();
    expect(screen.getByLabelText('角色管理').closest('.ant-checkbox')).toHaveClass('ant-checkbox-indeterminate');
    expect(screen.getByLabelText('授权角色权限')).toBeChecked();
    expect(screen.getByLabelText('创建角色')).not.toBeChecked();
    await user.click(screen.getByLabelText('创建角色'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6004', '6005'], 'PLATFORM_CONFIG', 'revision-1');
    });
  });

  it('allows configuration editing permissions without exposing unregistered deletion', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '文档与解析');
    await expandTreeNode(user, '文件解析配置');

    expect(await screen.findByLabelText('编辑解析配置')).toBeEnabled();
    expect(screen.getByLabelText('发布解析配置')).toBeEnabled();
    expect(screen.queryByLabelText('删除解析配置')).not.toBeInTheDocument();

    await user.click(screen.getByLabelText('编辑解析配置'));
    await user.click(screen.getByLabelText('发布解析配置'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));

    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6013', '6014'], 'PLATFORM_CONFIG', 'revision-1');
    });
  });

  it('allows granting a menu that has no button permissions', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');

    const commissionMenu = await screen.findByLabelText('合规与审计');
    expect(commissionMenu).toBeEnabled();
    expect(screen.queryByLabelText('查看合规与审计')).not.toBeInTheDocument();

    await user.click(commissionMenu);
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));

    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6021'], 'PLATFORM_CONFIG', 'revision-1');
    });
  });

  it('grants a registered resource aggregate for a runtime center menu', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listRolePermissionIds.mockResolvedValueOnce([]);

    render(<RoleDetailPanel area="BUSINESS" role={role} canManageRole canGrantRole onBack={vi.fn()} />);

    await user.click(await screen.findByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '通知与合同');

    const messageRecordsMenu = await screen.findByLabelText('通知投递记录');
    expect(messageRecordsMenu).toBeEnabled();

    await user.click(messageRecordsMenu);
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));

    await waitFor(() => {
      expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledWith('5001', ['6022'], 'BUSINESS', 'revision-1');
    });
  });

  it('searches users and reloads assigned users after adding and removing', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await screen.findByText('Alice');

    const search = screen.getByPlaceholderText('搜索用户名或姓名');
    await user.type(search, 'alice{enter}');
    await waitFor(() => {
      expect(iamApiMock.listRoleUsers).toHaveBeenLastCalledWith(
        '5001',
        { pageNo: 1, pageSize: 20, keyword: 'alice' }
      );
    });

    await user.click(screen.getByRole('button', { name: '添加用户' }));
    expect(await screen.findByRole('dialog', { name: '添加角色用户' })).toBeInTheDocument();
    expect(iamApiMock.listAssignableRoleUsers).toHaveBeenCalledWith(
      '5001',
      { pageNo: 1, pageSize: 20 }
    );
    await user.click(screen.getByLabelText('Bob · bob · 财务部'));
    await user.click(screen.getByRole('button', { name: '确认授权' }));
    await waitFor(() => {
      expect(iamApiMock.addRoleUsers).toHaveBeenCalledWith('5001', ['1002']);
      expect(iamApiMock.listRoleUsers).toHaveBeenCalledTimes(3);
    });

    await user.click(screen.getByRole('button', { name: '移除 Alice' }));
    expect(await screen.findByText('确认从该角色移除 Alice？')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'OK' }));
    await waitFor(() => {
      expect(iamApiMock.removeRoleUser).toHaveBeenCalledWith('5001', '1001');
      expect(iamApiMock.listRoleUsers).toHaveBeenCalledTimes(4);
    });
  });

  it('keeps the add modal and selection when adding users fails', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.addRoleUsers.mockRejectedValueOnce(new Error('failed'));

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '添加用户' }));
    await user.click(await screen.findByLabelText('Bob · bob · 财务部'));
    await user.click(screen.getByRole('button', { name: '确认授权' }));

    expect(await screen.findByText('添加角色用户失败，请重试。')).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: '添加角色用户' })).toBeInTheDocument();
    expect(screen.getByLabelText('Bob · bob · 财务部')).toBeChecked();
  });

  it('shows the exact role recipients and keeps selections across searches', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.listAssignableRoleUsers.mockResolvedValueOnce(assignableUsersPage)
      .mockResolvedValueOnce({
        ...assignableUsersPage,
        items: [{ ...assignableUsersPage.items[0], userId: '1003', username: 'bob-ops', primaryOrganizationName: '运营部' }]
      });

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '添加用户' }));
    await user.click(await screen.findByRole('checkbox', { name: 'Bob · bob · 财务部' }));
    await user.type(screen.getByPlaceholderText('搜索可添加用户'), 'bob-ops{enter}');
    await user.click(await screen.findByRole('checkbox', { name: 'Bob · bob-ops · 运营部' }));

    const recipients = screen.getByRole('list', { name: '待授权用户' });
    expect(within(recipients).getByText('Bob · bob · 财务部')).toBeVisible();
    expect(within(recipients).getByText('Bob · bob-ops · 运营部')).toBeVisible();
    await user.click(screen.getByRole('button', { name: '确认授权' }));
    expect(iamApiMock.addRoleUsers).toHaveBeenCalledWith('5001', ['1002', '1003']);
  });

  it('renders read-only tabs but disables role mutations without manage permission', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole={false} canGrantRole={false} onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));

    expect(await screen.findByText('Alice')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '添加用户' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '移除 Alice' })).toBeDisabled();
    await user.click(screen.getByRole('tab', { name: '功能权限' }));
    await expandTreeNode(user, '系统管理');
    expect(await screen.findByLabelText('员工和角色')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
  });

  it('blocks an open add-user modal when manage permission is revoked', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();

    const { rerender } = render(
      <RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />
    );
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '添加用户' }));
    await user.click(await screen.findByLabelText('Bob · bob · 财务部'));

    rerender(
      <RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole={false} canGrantRole={false} onBack={vi.fn()} />
    );

    expect(screen.getByLabelText('Bob · bob · 财务部')).toBeDisabled();
    expect(screen.getByRole('button', { name: '确认授权' })).toBeDisabled();
    expect(iamApiMock.addRoleUsers).not.toHaveBeenCalled();
  });

  it('blocks an open remove confirmation when manage permission is revoked', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();

    const { rerender } = render(
      <RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />
    );
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '移除 Alice' }));
    expect(await screen.findByText('确认从该角色移除 Alice？')).toBeInTheDocument();

    rerender(
      <RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole={false} canGrantRole={false} onBack={vi.fn()} />
    );
    const confirmButton = screen.getByRole('button', { name: 'OK' });
    expect(confirmButton).toBeDisabled();
    await user.click(confirmButton);

    expect(iamApiMock.removeRoleUser).not.toHaveBeenCalled();
  });

  it('keeps the user row and shows an error when removal fails', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    iamApiMock.removeRoleUser.mockRejectedValueOnce(new Error('failed'));

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '移除 Alice' }));
    await user.click(await screen.findByRole('button', { name: 'OK' }));

    expect(await screen.findByText('移除角色用户失败，请重试。')).toBeInTheDocument();
    expect(screen.getByText('Alice')).toBeInTheDocument();
  });

  it('refreshes the visible user filter when an earlier removal finishes', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const removal = deferred<void>();
    iamApiMock.removeRoleUser.mockReturnValueOnce(removal.promise);
    iamApiMock.listRoleUsers.mockImplementation(async (_roleId: string, query: { keyword?: string }) =>
      query.keyword === 'bob' ? assignableUsersPage : assignedUsersPage
    );

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '移除 Alice' }));
    await user.click(await screen.findByRole('button', { name: 'OK' }));
    await user.type(screen.getByPlaceholderText('搜索用户名或姓名'), 'bob{enter}');
    expect(await screen.findByText('Bob')).toBeVisible();
    await act(async () => removal.resolve());
    await waitFor(() => expect(iamApiMock.listRoleUsers).toHaveBeenCalledTimes(3));
    expect(iamApiMock.listRoleUsers).toHaveBeenLastCalledWith('5001', { pageNo: 1, pageSize: 20, keyword: 'bob' });
    expect(screen.queryByText('Alice')).not.toBeInTheDocument();
    expect(screen.getByText('Bob')).toBeVisible();
  });

  it('ignores an older assigned-user response after a newer search completes', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const olderResponse = deferred<typeof assignedUsersPage>();
    const newerPage = {
      ...assignedUsersPage,
      items: [{ ...assignedUsersPage.items[0], userId: '1003', displayName: 'Newest' }]
    };
    iamApiMock.listRoleUsers.mockReset();
    iamApiMock.listRoleUsers
      .mockReturnValueOnce(olderResponse.promise)
      .mockResolvedValueOnce(newerPage);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.type(screen.getByPlaceholderText('搜索用户名或姓名'), 'new{enter}');
    expect(await screen.findByText('Newest')).toBeInTheDocument();

    await act(async () => olderResponse.resolve(assignedUsersPage));
    await waitFor(() => {
      expect(screen.queryByText('Alice')).not.toBeInTheDocument();
      expect(screen.getByText('Newest')).toBeInTheDocument();
    });
  });

  it('ignores stale assignable results and resets search and data when the modal reopens', async () => {
    const user = userEvent.setup();
    arrangeDefaultResponses();
    const olderResponse = deferred<typeof assignableUsersPage>();
    const searchedPage = {
      ...assignableUsersPage,
      items: [{ ...assignableUsersPage.items[0], userId: '1004', displayName: 'Search Result' }]
    };
    iamApiMock.listAssignableRoleUsers.mockReset();
    iamApiMock.listAssignableRoleUsers
      .mockReturnValueOnce(olderResponse.promise)
      .mockResolvedValueOnce(searchedPage)
      .mockResolvedValueOnce(assignableUsersPage);

    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={vi.fn()} />);
    await user.click(await screen.findByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '添加用户' }));
    const searchInput = screen.getByPlaceholderText('搜索可添加用户');
    await user.type(searchInput, 'search{enter}');
    expect(await screen.findByLabelText('Search Result · bob · 财务部')).toBeInTheDocument();

    await act(async () => olderResponse.resolve(assignableUsersPage));
    await waitFor(() => {
      expect(screen.queryByLabelText('Bob · bob · 财务部')).not.toBeInTheDocument();
      expect(screen.getByLabelText('Search Result · bob · 财务部')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    await user.click(screen.getByRole('button', { name: '添加用户' }));
    expect(await screen.findByLabelText('Bob · bob · 财务部')).toBeInTheDocument();
    expect(screen.getByPlaceholderText('搜索可添加用户')).toHaveValue('');
    expect(screen.queryByLabelText('Search Result · bob · 财务部')).not.toBeInTheDocument();
    expect(iamApiMock.listAssignableRoleUsers).toHaveBeenLastCalledWith(
      '5001',
      { pageNo: 1, pageSize: 20 }
    );
  });


  it('preserves dirty permission edits on a canceled tab change and discards them before returning', async () => {
    arrangeDefaultResponses();
    const user = userEvent.setup();
    const onBack = vi.fn();
    render(<RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={onBack} />);
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    const permission = await screen.findByLabelText('角色管理');
    expect(permission).toBeChecked();
    await user.click(permission);
    await user.click(screen.getByRole('tab', { name: '用户' }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByRole('tab', { name: '功能权限' })).toHaveAttribute('aria-selected', 'true');
    expect(permission).not.toBeChecked();

    await user.click(screen.getByRole('button', { name: '返回角色管理' }));
    expect(onBack).not.toHaveBeenCalled();
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    expect(onBack).toHaveBeenCalledOnce();
    expect(iamApiMock.replaceRolePermissions).not.toHaveBeenCalled();
  });

  it('blocks shell navigation and browser history during save, then guards the rejected draft', async () => {
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    });
    arrangeDefaultResponses();
    const saving = deferred<void>();
    iamApiMock.replaceRolePermissions.mockReturnValueOnce(saving.promise);
    const user = userEvent.setup();
    const onBack = vi.fn();
    const router = createMemoryRouter([
      { path: '/home', element: <p>首页内容</p> },
      { path: '/role', element: <><Link to="/home">转到首页</Link>
        <RoleDetailPanel area="PLATFORM_CONFIG" role={role} canManageRole canGrantRole onBack={onBack} /></> }
    ], { initialEntries: ['/home', '/role'] });
    render(<RouterProvider router={router} />);
    await expandTreeNode(user, '系统管理');
    await expandTreeNode(user, '员工和角色');
    await user.click(await screen.findByLabelText('角色管理'));
    await user.click(screen.getByRole('button', { name: '保存功能权限' }));
    await waitFor(() => expect(iamApiMock.replaceRolePermissions).toHaveBeenCalledOnce());
    expect(screen.getByRole('button', { name: '返回角色管理' })).toBeDisabled();
    expect(screen.getByRole('tab', { name: '用户' })).toHaveAttribute('aria-disabled', 'true');
    await user.click(screen.getByRole('link', { name: '转到首页' }));
    await act(async () => { await router.navigate(-1); });
    expect(router.state.location.pathname).toBe('/role');
    expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(false);
    expect(screen.queryByRole('button', { name: /离\s*开/ })).not.toBeInTheDocument();

    await act(async () => { saving.reject(new Error('conflict')); });
    await user.click(screen.getByRole('link', { name: '转到首页' }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('角色管理')).not.toBeChecked();
    await act(async () => { await router.navigate(-1); });
    await user.click(await screen.findByRole('button', { name: /离\s*开/ }));
    expect(await screen.findByText('首页内容')).toBeInTheDocument();
    expect(onBack).not.toHaveBeenCalled();
    router.dispose();
  });
});
