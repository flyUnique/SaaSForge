import { renderWithDesign as render } from '../../../../../packages/platform-console/src/test-support/renderWithDesign';
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { OrganizationManagementPanel } from './OrganizationManagementPanel';

const iamApiMock = vi.hoisted(() => ({
  createEmployee: vi.fn(),
  createOrgUnit: vi.fn(),
  deleteEmployee: vi.fn(),
  deleteOrgUnit: vi.fn(),
  listEmployeeOrganizations: vi.fn(),
  listOrgPositions: vi.fn(),
  listOrgUnits: vi.fn(),
  switchOrgMember: vi.fn(),
  updateEmployee: vi.fn(),
  updateOrgUnit: vi.fn()
}));
const usePermissionMock = vi.hoisted(() => vi.fn(() => true));

vi.mock('../../../shared/api/iamApi', () => iamApiMock);

vi.mock('../../permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: React.ReactNode }) => <>{children}</>
}));

vi.mock('../../permissions/usePermission', () => ({
  usePermission: usePermissionMock
}));

const orgUnits = [
  {
    tenantId: '1',
    orgId: '2001',
    orgCode: 'ROOT',
    orgName: '全公司',
    orgType: 'PLATFORM',
    path: '/2001',
    level: 0,
    sortNo: 0,
    status: 'ACTIVE',
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z',
    leader: { userId: '1001', displayName: '张三', username: 'zhangsan' }
  },
  {
    tenantId: '1',
    orgId: '2002',
    parentId: '2001',
    orgCode: 'OPS',
    orgName: '运营部',
    orgType: 'DEPARTMENT',
    path: '/2001/2002',
    level: 1,
    sortNo: 1,
    status: 'ACTIVE',
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z',
    leader: { userId: '1002', displayName: '李四', username: 'lisi' }
  },
  {
    tenantId: '1',
    orgId: '2003',
    parentId: '2001',
    orgCode: 'COMPLIANCE',
    orgName: '合规部',
    orgType: 'DEPARTMENT',
    path: '/2001/2003',
    level: 1,
    sortNo: 2,
    status: 'ACTIVE',
    createdAt: '2026-07-11T00:00:00Z',
    updatedAt: '2026-07-11T00:00:00Z'
  }
];

const employeePage = {
  items: [
    {
      userId: '1001',
      username: 'ops',
      displayName: '跨组织员工',
      mobile: '13800138000',
      email: 'ops@example.com',
      status: 'ACTIVE',
      organizationMemberships: [
        { orgId: '2002', orgName: '运营部', positionId: '3001', positionName: '运营专员', primaryMember: true, leader: false },
        { orgId: '2003', orgName: '合规部', primaryMember: false, leader: false }
      ],
      primaryOrganization: { orgId: '2002', orgName: '运营部', primaryMember: true, leader: false }
    }
  ],
  total: 1,
  pageNo: 1,
  pageSize: 20,
  totalPages: 1,
  hasNext: false
};

const riskOrg = {
  tenantId: '1',
  orgId: '2004',
  parentId: '2001',
  orgCode: 'RISK',
  orgName: '风险部',
  orgType: 'DEPARTMENT' as const,
  path: '/2001/2004',
  level: 1,
  sortNo: 0,
  status: 'ACTIVE' as const,
  createdAt: '2026-07-11T00:00:00Z',
  updatedAt: '2026-07-11T00:00:00Z'
};

async function chooseOrganizationAction(user: ReturnType<typeof userEvent.setup>, name: string) {
  await user.click(screen.getByRole('button', { name: '组织操作' }));
  await user.click(await screen.findByRole('menuitem', { name }));
}

describe('OrganizationManagementPanel', () => {
  beforeEach(() => {
    usePermissionMock.mockReturnValue(true);
    iamApiMock.listOrgUnits.mockResolvedValue(orgUnits);
    iamApiMock.listEmployeeOrganizations.mockResolvedValue(employeePage);
    iamApiMock.listOrgPositions.mockResolvedValue([]);
    iamApiMock.createEmployee.mockResolvedValue({ userId: '1002' });
    iamApiMock.createOrgUnit.mockResolvedValue(riskOrg);
    iamApiMock.updateEmployee.mockResolvedValue({ userId: '1001' });
    iamApiMock.updateOrgUnit.mockResolvedValue(orgUnits[1]);
    iamApiMock.deleteEmployee.mockResolvedValue(undefined);
    iamApiMock.switchOrgMember.mockResolvedValue(undefined);
    iamApiMock.deleteOrgUnit.mockResolvedValue(undefined);
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('keeps the overflowing employee table keyboard accessible when organization loading fails on a tablet', async () => {
    const clientWidth = vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(396);
    const scrollWidth = vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(428);
    try {
      iamApiMock.listOrgUnits.mockRejectedValueOnce(new Error('offline'));
      render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);
      await screen.findByText('组织数据加载失败');
      expect(screen.queryByText('暂无组织')).not.toBeInTheDocument();
      expect(screen.queryByText('暂无数据')).not.toBeInTheDocument();
      const employees = screen.getByRole('region', { name: '员工列表' });
      const viewport = employees.querySelector<HTMLElement>('.ant-table-content')!;
      expect(viewport).toHaveAttribute('tabindex', '0');
      expect(viewport).toHaveAccessibleName(/左右方向键/);
      viewport.focus();
      expect(viewport).toHaveFocus();
      for (const key of ['altKey', 'ctrlKey', 'metaKey', 'shiftKey']) {
        expect(fireEvent.keyDown(viewport, { key: 'ArrowRight', [key]: true })).toBe(true);
        expect(viewport.scrollLeft).toBe(0);
      }
      const handled = new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true, cancelable: true });
      handled.preventDefault();
      fireEvent(viewport, handled);
      expect(viewport.scrollLeft).toBe(0);
      fireEvent.keyDown(viewport, { key: 'ArrowRight' });
      expect(viewport.scrollLeft).toBeGreaterThan(0);
      fireEvent.keyDown(viewport, { key: 'ArrowLeft' });
      expect(viewport.scrollLeft).toBe(0);
      expect(iamApiMock.listEmployeeOrganizations).not.toHaveBeenCalled();
    } finally {
      clientWidth.mockRestore();
      scrollWidth.mockRestore();
    }
  });

  it('keeps the action trigger above the tree in the shared panel and targets the selected organization', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    const tree = await screen.findByRole('tree');
    const sidebar = screen.getByRole('complementary', { name: '组织架构' });
    const toolbar = screen.getByRole('group', { name: '组织工具栏' });
    const action = await within(toolbar).findByRole('button', { name: '组织操作' });
    expect(sidebar).toContainElement(toolbar);
    expect(toolbar.compareDocumentPosition(tree) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(sidebar.closest('.ant-card')).toBe(screen.getByRole('table').closest('.ant-card'));

    await user.click(action);
    let menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).getByText('全公司')).toBeVisible());
    expect(within(menu).queryByRole('menuitem', { name: '删除部门' })).not.toBeInTheDocument();
    await user.click(within(tree).getByText('运营部'));
    await user.click(within(tree).getByText('运营部'));
    expect(screen.getByText('运营部及下级员工')).toBeVisible();
    expect(within(toolbar).getByRole('button', { name: '组织操作' })).toBe(action);

    await user.click(action);
    menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).getByText('运营部')).toBeVisible());
    await user.click(within(menu).getByRole('menuitem', { name: '编辑组织' }));
    expect(within(await screen.findByRole('dialog')).getByLabelText('组织名称')).toHaveValue('运营部');
  });

  it('selects the root organization by default and switches to a selected organization subtree', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    await waitFor(() => {
      expect(iamApiMock.listEmployeeOrganizations).toHaveBeenCalledWith({
        pageNo: 1,
        pageSize: 20,
        orgId: '2001'
      });
    });
    expect(await screen.findByRole('button', { name: '跨组织员工' }, { timeout: 5000 })).toBeInTheDocument();
    expect(screen.getAllByText('跨组织员工')).toHaveLength(1);
    expect(screen.queryByRole('button', { name: '全部员工' })).not.toBeInTheDocument();
    expect(screen.getByRole('treeitem', { name: /全公司/ })).toHaveClass('ant-tree-treenode-selected');
    expect(screen.getByText('全公司员工')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '删除部门' })).not.toBeInTheDocument();

    await user.click(within(screen.getByRole('tree')).getByText('运营部'));

    await waitFor(() => {
      expect(iamApiMock.listEmployeeOrganizations).toHaveBeenLastCalledWith({
        pageNo: 1,
        pageSize: 20,
        orgId: '2002'
      });
    });
    expect(screen.queryByText('部门详情')).not.toBeInTheDocument();
    expect(screen.queryByText('负责人：李四')).not.toBeInTheDocument();
    expect(screen.queryByText('组织编码')).not.toBeInTheDocument();
    expect(screen.queryByText('层级路径')).not.toBeInTheDocument();
    expect(screen.queryByText('排序')).not.toBeInTheDocument();
  });

  it('does not display the previous organization on a failed switch and retries only the selected one', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);
    await screen.findByRole('button', { name: '跨组织员工' }, { timeout: 5000 });
    iamApiMock.listEmployeeOrganizations.mockRejectedValueOnce(new Error('offline'));
    await user.click(within(screen.getByRole('tree')).getByText('运营部'));
    await screen.findByText('员工数据加载失败');
    expect(screen.queryByText('暂无数据')).not.toBeInTheDocument();
    expect(screen.queryByText('跨组织员工')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试' }));
    await screen.findByRole('button', { name: '跨组织员工' }, { timeout: 5000 });
    expect(iamApiMock.listEmployeeOrganizations).toHaveBeenLastCalledWith({
      pageNo: 1, pageSize: 20, orgId: '2002'
    });
    expect(screen.queryByText('员工数据加载失败')).not.toBeInTheDocument();
  });

  it('opens employee detail from the employee operation', async () => {
    const user = userEvent.setup();
    const onViewEmployee = vi.fn();
    render(<OrganizationManagementPanel onViewEmployee={onViewEmployee} />);

    await waitFor(() => {
      expect(iamApiMock.listEmployeeOrganizations).toHaveBeenCalledWith({
        pageNo: 1,
        pageSize: 20,
        orgId: '2001'
      });
    });
    await user.click(await screen.findByRole('button', { name: '跨组织员工' }, { timeout: 10000 }));
    expect(onViewEmployee).toHaveBeenCalledWith('1001');

    await user.click(screen.getByRole('button', { name: '查看详情' }));

    expect(onViewEmployee).toHaveBeenCalledTimes(2);
  });

  it('shows employee cards on a narrow screen and keeps scope and organization actions available', async () => {
    const matchMedia = window.matchMedia;
    const media = vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
      ...matchMedia(query),
      matches: query === '(max-width: 575px)'
    }));
    try {
      const user = userEvent.setup();
      const onViewEmployee = vi.fn();
      render(<OrganizationManagementPanel onViewEmployee={onViewEmployee} />);

      await screen.findByText('全公司员工');
      expect(await screen.findByText('跨组织员工')).toBeInTheDocument();
      expect(screen.queryByRole('table')).not.toBeInTheDocument();
      await user.click(screen.getByRole('combobox', { name: '选择组织' }));
      await user.click(screen.getByText('运营部', { selector: '.ant-select-tree-title' }));
      await waitFor(() => {
        expect(iamApiMock.listEmployeeOrganizations).toHaveBeenLastCalledWith({
          pageNo: 1,
          pageSize: 20,
          orgId: '2002'
        });
      });

      await user.click(screen.getByRole('button', { name: '查看详情' }));
      expect(onViewEmployee).toHaveBeenCalledWith('1001');
      await user.click(screen.getByRole('button', { name: '组织操作' }));
      await user.click(await screen.findByRole('menuitem', { name: '编辑组织' }));
      expect(within(await screen.findByRole('dialog')).getByLabelText('组织名称')).toHaveValue('运营部');
    } finally {
      media.mockRestore();
    }
  });

  it('omits organization write actions when the user has no organization write permissions', async () => {
    usePermissionMock.mockReturnValue(false);
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    await user.click(within(await screen.findByRole('tree')).getByText('运营部'));
    expect(await screen.findByText('运营部及下级员工')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '组织操作' })).not.toBeInTheDocument();
  });

  it('uses the employee account as the detail link label when the name is missing', async () => {
    iamApiMock.listEmployeeOrganizations.mockResolvedValue({
      ...employeePage,
      items: [{ ...employeePage.items[0], displayName: undefined }]
    });

    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    const employeeRow = await screen.findByRole('row', { name: /ops.*查看详情/ }, { timeout: 5000 });
    expect(within(employeeRow).getByRole('button', { name: 'ops' })).toBeInTheDocument();
  });

  it('keeps employee row actions detail-only and puts organization actions in the scoped menu', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    await screen.findByRole('button', { name: '跨组织员工' }, { timeout: 5000 });
    const employeeRow = screen.getByRole('row', { name: /ops.*跨组织员工/ });
    expect(within(employeeRow).getByRole('button', { name: '查看详情' })).toBeInTheDocument();
    expect(within(employeeRow).queryByRole('button', { name: '切换组织' })).not.toBeInTheDocument();
    expect(within(employeeRow).queryByRole('button', { name: /编\s*辑/ })).not.toBeInTheDocument();
    expect(within(employeeRow).queryByRole('button', { name: '删除员工' })).not.toBeInTheDocument();
    expect(within(employeeRow).queryByRole('button', { name: '分配角色' })).not.toBeInTheDocument();

    await user.click(within(screen.getByRole('tree')).getByText('运营部'));
    expect(screen.queryByText('部门详情')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '组织操作' }));
    const menu = await screen.findByRole('menu');
    expect(within(menu).getByRole('menuitem', { name: '编辑组织' })).toBeInTheDocument();
    expect(within(menu).getByRole('menuitem', { name: '新建下级组织' })).toBeInTheDocument();
    await user.click(within(menu).getByRole('menuitem', { name: '删除部门' }));
    const deleteDialog = await screen.findByRole('dialog');
    expect(within(deleteDialog).getByText(/将运营部及其下级部门迁移到指定组织/)).toBeInTheDocument();
  });

  it('reveals a selected child when its parent becomes a branch after creation', async () => {
    const user = userEvent.setup();
    const child = { ...riskOrg, parentId: '2002', path: '/2001/2002/2004', level: 2 };
    iamApiMock.createOrgUnit.mockResolvedValueOnce(child);
    iamApiMock.listOrgUnits.mockResolvedValueOnce(orgUnits).mockResolvedValue([...orgUnits, child]);
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);
    const tree = within(await screen.findByRole('tree'));
    await user.click(tree.getByText('运营部'));
    await chooseOrganizationAction(user, '新建下级组织');
    const dialog = within(await screen.findByRole('dialog'));
    await user.type(dialog.getByLabelText('组织名称'), '风险部');
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    expect(await screen.findByRole('heading', { name: '风险部及下级员工' })).toBeVisible();
    expect(await tree.findByRole('treeitem', { name: /风险部/ })).toHaveClass('ant-tree-treenode-selected');
  });

  it('creates an organization under the selected parent and refreshes the tree', async () => {
    const user = userEvent.setup();
    iamApiMock.listOrgUnits.mockReset();
    iamApiMock.listOrgUnits
      .mockResolvedValueOnce(orgUnits)
      .mockResolvedValue([...orgUnits, riskOrg]);
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    await user.click(within(await screen.findByRole('tree')).getByText('全公司'));
    await chooseOrganizationAction(user, '新建下级组织');
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).queryByLabelText('组织编码')).not.toBeInTheDocument();
    expect(within(dialog).queryByLabelText('排序')).not.toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('组织名称'), '风险部');
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.createOrgUnit).toHaveBeenCalledWith({
        parentId: '2001',
        orgName: '风险部',
        orgType: 'DEPARTMENT'
      });
    });
    expect(await screen.findByText('风险部')).toBeInTheDocument();
  });

  it('edits the selected organization from the organization menu', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    await user.click(within(await screen.findByRole('tree')).getByText('运营部'));
    await chooseOrganizationAction(user, '编辑组织');
    const dialog = await screen.findByRole('dialog');
    await user.clear(within(dialog).getByLabelText('组织名称'));
    await user.type(within(dialog).getByLabelText('组织名称'), '客户成功部');
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.updateOrgUnit).toHaveBeenCalledWith('2002', {
        orgName: '客户成功部',
        orgType: 'DEPARTMENT',
        leaderUserId: '1002'
      });
    });
  });

  it('rejects whitespace-only credentials and names before creating an employee', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);
    await user.click(within(await screen.findByRole('tree')).getByText('运营部'));
    await user.click(screen.getByRole('button', { name: '新建员工' }));
    const editor = within(await screen.findByRole('dialog'));
    for (const label of ['账号', '初始密码', '姓名']) await user.type(editor.getByLabelText(label), '   ');
    await user.click(editor.getByRole('button', { name: 'OK' }));
    expect(await editor.findByText('请输入账号')).toBeVisible();
    expect(editor.getByText('请输入初始密码')).toBeVisible();
    expect(editor.getByText('请输入姓名')).toBeVisible();
    expect(iamApiMock.createEmployee).not.toHaveBeenCalled();
  });

  it('keeps the department name editable when the submitted value is blank', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);
    await user.click(within(await screen.findByRole('tree')).getByText('运营部'));
    await chooseOrganizationAction(user, '新建下级组织');
    const editor = within(await screen.findByRole('dialog'));
    await user.type(editor.getByLabelText('组织名称'), '   ');
    await user.click(editor.getByRole('button', { name: 'OK' }));
    expect(await editor.findByText('请输入组织名称')).toBeVisible();
    expect(iamApiMock.createOrgUnit).not.toHaveBeenCalled();
  });

  it('creates an employee in the selected organization and refreshes the scoped list', async () => {
    const user = userEvent.setup();
    render(<OrganizationManagementPanel onViewEmployee={vi.fn()} />);

    await user.click(within(await screen.findByRole('tree')).getByText('运营部'));
    await user.click(screen.getByRole('button', { name: '新建员工' }));
    const dialog = await screen.findByRole('dialog');
    await user.type(within(dialog).getByLabelText('账号'), ' alice ');
    await user.type(within(dialog).getByLabelText('初始密码'), 'Secret123!');
    await user.type(within(dialog).getByLabelText('姓名'), ' Alice ');
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.createEmployee).toHaveBeenCalledWith({
        orgId: '2002',
        username: 'alice',
        password: 'Secret123!',
        displayName: 'Alice'
      });
      expect(iamApiMock.listEmployeeOrganizations).toHaveBeenLastCalledWith({
        pageNo: 1,
        pageSize: 20,
        orgId: '2002'
      });
    });
  });

});
