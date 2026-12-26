import { renderWithDesign as render } from '../../../../../packages/platform-console/src/test-support/renderWithDesign';
import { message } from 'antd';
import { act, cleanup, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../../shared/api/httpClient';
import { EmployeeDetailPanel } from './EmployeeDetailPanel';

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ me: { tenant: { tenantName: '运营租户' } } })
}));

const iamApiMock = vi.hoisted(() => ({
  addRoleUsers: vi.fn(),
  assignOrgMember: vi.fn(),
  deleteEmployee: vi.fn(),
  getEmployeeDetail: vi.fn(),
  listOrgPositions: vi.fn(),
  listOrgUnits: vi.fn(),
  listRoles: vi.fn(),
  removeOrgMember: vi.fn(),
  removeRoleUser: vi.fn(),
  setPrimaryOrgMember: vi.fn(),
  updateEmployee: vi.fn()
}));

vi.mock('../../../shared/api/iamApi', () => iamApiMock);

vi.mock('../../permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: React.ReactNode }) => <>{children}</>
}));

vi.mock('../../permissions/usePermission', () => ({
  usePermission: () => true
}));

const employeeDetail = {
  employee: {
    userId: '1001',
    username: 'ops',
    displayName: '跨组织员工',
    mobile: '13800138000',
    email: 'ops@example.com',
    status: 'ACTIVE' as const,
    organizationMemberships: [
      {
        orgId: '2002',
        orgName: '运营部',
        positionId: '3001',
        positionName: '运营专员',
        primaryMember: true,
        leader: false
      },
      {
        orgId: '2003',
        orgName: '合规部',
        positionId: '3002',
        positionName: '合规负责人',
        primaryMember: false,
        leader: true
      }
    ],
    primaryOrganization: {
      orgId: '2002',
      orgName: '运营部',
      positionId: '3001',
      positionName: '运营专员',
      primaryMember: true,
      leader: false
    }
  },
  roles: [
    {
      tenantId: '1',
      roleId: '5001',
      roleCode: 'OPERATIONS',
      roleName: '运营',
      userType: 'INTERNAL' as const,
      status: 'ACTIVE' as const,
      createdAt: '2026-07-11T00:00:00Z',
      updatedAt: '2026-07-11T00:00:00Z'
    },
    {
      tenantId: '1',
      roleId: '5002',
      roleCode: 'COMPLIANCE',
      roleName: '合规',
      userType: 'INTERNAL' as const,
      status: 'ACTIVE' as const,
      createdAt: '2026-07-11T00:00:00Z',
      updatedAt: '2026-07-11T00:00:00Z'
    }
  ]
};

const orgUnits = [
  {
    tenantId: '1',
    orgId: '2002',
    orgCode: 'OPS',
    orgName: '运营部',
    orgType: 'DEPARTMENT' as const,
    path: '/2001/2002',
    level: 1,
    sortNo: 1,
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    tenantId: '1',
    orgId: '2003',
    orgCode: 'COMPLIANCE',
    orgName: '合规部',
    orgType: 'DEPARTMENT' as const,
    path: '/2001/2003',
    level: 1,
    sortNo: 2,
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  },
  {
    tenantId: '1',
    orgId: '2004',
    orgCode: 'RISK',
    orgName: '风控部',
    orgType: 'DEPARTMENT' as const,
    path: '/2001/2004',
    level: 1,
    sortNo: 3,
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  }
];

const allRoles = [
  ...employeeDetail.roles,
  {
    tenantId: '1',
    roleId: '5003',
    roleCode: 'RISK',
    roleName: '风控',
    userType: 'INTERNAL' as const,
    status: 'ACTIVE' as const,
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  }
];

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((nextResolve) => {
    resolve = nextResolve;
  });
  return { promise, resolve };
}

describe('EmployeeDetailPanel', () => {
  beforeEach(() => {
    iamApiMock.addRoleUsers.mockResolvedValue(undefined);
    iamApiMock.assignOrgMember.mockResolvedValue(undefined);
    iamApiMock.deleteEmployee.mockResolvedValue(undefined);
    iamApiMock.listOrgPositions.mockResolvedValue([]);
    iamApiMock.listOrgUnits.mockResolvedValue(orgUnits);
    iamApiMock.listRoles.mockResolvedValue(allRoles);
    iamApiMock.removeOrgMember.mockResolvedValue(undefined);
    iamApiMock.removeRoleUser.mockResolvedValue(undefined);
    iamApiMock.setPrimaryOrgMember.mockResolvedValue(undefined);
    iamApiMock.updateEmployee.mockResolvedValue({ userId: '1001' });
  });

  afterEach(async () => {
    await act(async () => { message.destroy(); });
    cleanup();
    vi.clearAllMocks();
  });

  it('shows employee account details, tenant-wide roles, and organization memberships', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);

    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    expect(await screen.findByRole('heading', { name: '跨组织员工' })).toBeInTheDocument();
    expect(screen.getByText('ops')).toBeInTheDocument();
    expect(screen.getByText('13800138000')).toBeInTheDocument();
    expect(screen.getByText('ops@example.com')).toBeInTheDocument();
    expect(screen.getByText('运营部')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '角色' })).toBeInTheDocument();
    expect(screen.getByText('OPERATIONS')).toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: '部门' }));

    expect(screen.getByText('合规部')).toBeInTheDocument();
    expect(screen.getByText('主部门')).toBeInTheDocument();
    expect(screen.getByText('负责人')).toBeInTheDocument();
  });

  it('shows an isolated load failure and retries the employee request', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail
      .mockRejectedValueOnce(new Error('temporary failure'))
      .mockResolvedValueOnce(employeeDetail);

    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    expect(await screen.findByRole('alert')).toHaveTextContent('员工详情加载失败，请重试。');
    await user.click(screen.getByRole('button', { name: '重试' }));

    expect(await screen.findByRole('heading', { name: '跨组织员工' })).toBeInTheDocument();
    await waitFor(() => {
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(2);
      expect(iamApiMock.getEmployeeDetail).toHaveBeenLastCalledWith('1001');
    });
  });

  it('ignores a superseded employee request when userId changes', async () => {
    const firstRequest = deferred<typeof employeeDetail>();
    const secondRequest = deferred<typeof employeeDetail>();
    const nextEmployeeDetail = {
      ...employeeDetail,
      employee: {
        ...employeeDetail.employee,
        userId: '1002',
        username: 'compliance',
        displayName: '后续员工'
      }
    };
    iamApiMock.getEmployeeDetail
      .mockReturnValueOnce(firstRequest.promise)
      .mockReturnValueOnce(secondRequest.promise);

    const { rerender } = render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);
    await waitFor(() => expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledWith('1001'));

    rerender(<EmployeeDetailPanel userId="1002" onBack={vi.fn()} />);
    await waitFor(() => expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledWith('1002'));

    await act(async () => {
      secondRequest.resolve(nextEmployeeDetail);
      await secondRequest.promise;
    });
    expect(await screen.findByRole('heading', { name: '后续员工' })).toBeInTheDocument();

    await act(async () => {
      firstRequest.resolve(employeeDetail);
      await firstRequest.promise;
    });
    expect(screen.getByRole('heading', { name: '后续员工' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '跨组织员工' })).not.toBeInTheDocument();
  });

  it('explains conflicting account identifiers in the editor without clearing inputs or exposing server details', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);
    iamApiMock.updateEmployee.mockRejectedValueOnce(new ApiError('validation', 'private', 409, 'IAM_ACCOUNT_ALREADY_EXISTS'));
    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '编辑员工' }));
    const editor = within(await screen.findByRole('dialog'));
    await user.clear(editor.getByLabelText('邮箱'));
    await user.type(editor.getByLabelText('邮箱'), 'team@example.invalid');
    await user.click(editor.getByRole('button', { name: 'OK' }));
    expect(await editor.findByText(/手机号或邮箱已被使用/)).toBeVisible();
    expect(editor.getByLabelText('邮箱')).toHaveValue('team@example.invalid');
    expect(screen.queryByText('private')).not.toBeInTheDocument();
  });

  it('edits employee profile from the employee detail page', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);

    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    await screen.findByRole('heading', { name: '跨组织员工' });
    await user.click(screen.getByRole('button', { name: '编辑员工' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByLabelText('姓名')).toHaveValue('跨组织员工');
    expect(within(dialog).getByLabelText('手机号')).toHaveValue('13800138000');
    expect(within(dialog).getByLabelText('邮箱')).toHaveValue('ops@example.com');
    await user.clear(within(dialog).getByLabelText('姓名'));
    await user.type(within(dialog).getByLabelText('姓名'), 'Alice Updated');
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.updateEmployee).toHaveBeenCalledWith('1001', {
        displayName: 'Alice Updated',
        mobile: '13800138000',
        email: 'ops@example.com'
      });
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(2);
    });
  });

  it('adds and removes roles from the employee detail role tab', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);

    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    await screen.findByRole('heading', { name: '跨组织员工' });
    await user.click(screen.getByRole('button', { name: '新增角色' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByLabelText('角色'));
    const riskOptions = await screen.findAllByTitle('RISK · 风控');
    expect(within(dialog).getByRole('button', { name: '授予角色' })).toBeDisabled();
    await user.click(riskOptions.at(-1)!);
    await user.click(within(dialog).getByRole('button', { name: '授予角色' }));

    await waitFor(() => {
      expect(iamApiMock.addRoleUsers).toHaveBeenCalledWith('5003', ['1001']);
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(2);
    });

    await user.click(screen.getByRole('button', { name: '移除角色 合规' }));
    expect(await screen.findByText('确认移除该角色？')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /确\s*定/ }));

    await waitFor(() => {
      expect(iamApiMock.removeRoleUser).toHaveBeenCalledWith('5002', '1001');
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(3);
    });
  });

  it('allows adding roles when none exist and disables removing the only role', async () => {
    iamApiMock.getEmployeeDetail.mockResolvedValueOnce({
      ...employeeDetail,
      roles: []
    });

    const { rerender } = render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    await screen.findByRole('heading', { name: '跨组织员工' });
    expect(screen.getByRole('button', { name: '新增角色' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: /移除角色/ })).not.toBeInTheDocument();

    iamApiMock.getEmployeeDetail.mockResolvedValueOnce({
      ...employeeDetail,
      roles: [employeeDetail.roles[0]]
    });
    rerender(<EmployeeDetailPanel userId="1002" onBack={vi.fn()} />);

    expect(await screen.findByRole('heading', { name: '跨组织员工' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '移除角色 运营' })).toBeDisabled();
  });

  it('adds departments, sets the primary department, and removes departments from the department tab', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);

    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    await screen.findByRole('heading', { name: '跨组织员工' });
    await user.click(screen.getByRole('tab', { name: '部门' }));
    await user.click(screen.getByRole('button', { name: '新增部门' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByLabelText('部门'));
    await user.click(await screen.findByTitle('风控部'));
    await user.click(within(dialog).getByLabelText('设为主部门'));
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.assignOrgMember).toHaveBeenCalledWith({
        userId: '1001',
        orgId: '2004',
        primaryMember: true,
        leader: false
      });
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(2);
    });

    await user.click(screen.getByRole('button', { name: '设为主部门 合规部' }));
    await waitFor(() => {
      expect(iamApiMock.setPrimaryOrgMember).toHaveBeenCalledWith('1001', '2003');
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(3);
    });

    await user.click(screen.getByRole('button', { name: '移除部门 合规部' }));
    expect(await screen.findByText('确认移除该部门？')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /确\s*定/ }));

    await waitFor(() => {
      expect(iamApiMock.removeOrgMember).toHaveBeenCalledWith('1001', '2003');
      expect(iamApiMock.getEmployeeDetail).toHaveBeenCalledTimes(4);
    });
  });

  it('disables removing the only active department membership', async () => {
    const user = userEvent.setup();
    iamApiMock.getEmployeeDetail.mockResolvedValue({
      ...employeeDetail,
      employee: {
        ...employeeDetail.employee,
        organizationMemberships: [employeeDetail.employee.organizationMemberships[0]]
      }
    });

    render(<EmployeeDetailPanel userId="1001" onBack={vi.fn()} />);

    await screen.findByRole('heading', { name: '跨组织员工' });
    await user.click(screen.getByRole('tab', { name: '部门' }));
    expect(screen.getByRole('button', { name: '移除部门 运营部' })).toBeDisabled();
  });

  it('deactivates employee from the employee detail page', async () => {
    const user = userEvent.setup();
    const onBack = vi.fn();
    iamApiMock.getEmployeeDetail.mockResolvedValue(employeeDetail);

    render(<EmployeeDetailPanel userId="1001" onBack={onBack} />);

    await screen.findByRole('heading', { name: '跨组织员工' });

    await user.click(screen.getByRole('button', { name: '删除员工' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/移除该员工在当前租户下的全部组织归属/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.deleteEmployee).toHaveBeenCalledWith('1001');
      expect(onBack).toHaveBeenCalled();
    });
  });
});
