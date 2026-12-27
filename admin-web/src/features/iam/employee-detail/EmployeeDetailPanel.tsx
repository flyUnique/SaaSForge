import { iamMembershipError, isAccountConflict, renderIamStatus, userTypeName } from '../IamPresentation';
import { ActionPopconfirm, ConsoleTabs, ResponsiveTable } from '@saasforge/platform-console';
import { useEditorInteraction } from '@saasforge/platform-console';
import { useSubmissionLock } from '@saasforge/platform-console';
import { useRequestEpoch } from '@saasforge/platform-console';
import { usePageFeedback } from '@saasforge/platform-console';

import { OrgPositionSelect } from '../OrgPositionSelect';
import { IamDetailHeader } from '../IamDetailHeader';
import {
  Alert,
  Button,
  Card,
  Checkbox,
  Descriptions,
  Empty,
  Form,
  Input,
  Modal,
  Select,
  Space,
  Spin,
  Tag,
  Typography} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import { useAuth } from '../../auth/AuthProvider';
import { PermissionGate } from '../../permissions/PermissionGate';
import { usePermission } from '../../permissions/usePermission';
import {
  addRoleUsers,
  assignOrgMember,
  deleteEmployee,
  getEmployeeDetail,
  listOrgUnits,
  listRoles,
  removeOrgMember,
  removeRoleUser,
  setPrimaryOrgMember,
  updateEmployee
} from '../../../shared/api/iamApi';
import type {
  IamEmployeeDetail,
  IamEmployeeOrganizationMembership,
  IamOrgUnit,
  IamRole
} from '../../../shared/api/iamApi';

type EmployeeDetailPanelProps = {
  userId: string;
  onBack: () => void;
};

type DialogKind = 'edit' | 'addRole' | 'addDepartment' | 'delete' | null;

type EditEmployeeFormValues = {
  displayName: string;
  mobile?: string;
  email?: string;
};

type AddDepartmentFormValues = {
  orgId?: string;
  positionId?: string;
  primaryMember: boolean;
};

export function EmployeeDetailPanel(props: EmployeeDetailPanelProps) {
  return <EmployeeDetailContent key={props.userId} {...props} />;
}

function EmployeeDetailContent({ userId, onBack }: EmployeeDetailPanelProps) {
  const { me } = useAuth();
  const removeRoleLock = useSubmissionLock();
  const setPrimaryDepartmentLock = useSubmissionLock();
  const removeDepartmentLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [detail, setDetail] = useState<IamEmployeeDetail>();
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState(false);
  const [dialogKind, setDialogKind] = useState<DialogKind>(null);
  const [orgUnits, setOrgUnits] = useState<IamOrgUnit[]>([]);
  const [orgState, setOrgState] = useState<'loading' | 'error' | 'ready'>('loading');
  const [availableRoles, setAvailableRoles] = useState<IamRole[]>([]);
  const [editEmployeeValues, setEditEmployeeValues] = useState<EditEmployeeFormValues>({ displayName: '' });
  const [selectedRoleId, setSelectedRoleId] = useState<string>();
  const selectedRole = availableRoles.find(role => role.roleId === selectedRoleId);
  const [addDepartmentValues, setAddDepartmentValues] = useState<AddDepartmentFormValues>({
    primaryMember: false
  });
  const requestVersion = useRef(0);
  const addRoleButton = useRef<HTMLButtonElement>(null);
  const addDepartmentButton = useRef<HTMLButtonElement>(null);
  const canUpdateOrg = usePermission(['iam:org:update']);
  const canDeleteOrg = usePermission(['iam:org:delete']);
  const canGrantRole = usePermission(['iam:user:grant-role']);
  const editInteraction = useEditorInteraction({ open: dialogKind === 'edit', identity: userId, onClose: closeDialog });
  const roleInteraction = useEditorInteraction({ open: dialogKind === 'addRole', identity: userId, onClose: closeDialog });
  const departmentInteraction = useEditorInteraction({ open: dialogKind === 'addDepartment', identity: userId, onClose: closeDialog });
  const deleteInteraction = useEditorInteraction({ open: dialogKind === 'delete', identity: userId, onClose: closeDialog });
  const dialogBusy = () => [editInteraction, roleInteraction, departmentInteraction, deleteInteraction].some(owner => owner.isLocked());

  const loadDetail = useCallback(async () => {
    const currentRequestVersion = ++requestVersion.current;
    setLoading(true);
    setLoadError(false);
    try {
      const nextDetail = await getEmployeeDetail(userId);
      if (currentRequestVersion === requestVersion.current) {
        setDetail(nextDetail);
      }
    } catch {
      if (currentRequestVersion === requestVersion.current) {
        setLoadError(true);
      }
    } finally {
      if (currentRequestVersion === requestVersion.current) {
        setLoading(false);
      }
    }
  }, [userId]);

  useEffect(() => {
    setDetail(undefined);
    void loadDetail();
    return () => {
      requestVersion.current += 1;
    };
  }, [loadDetail]);

  const roleColumns: ColumnsType<IamRole> = [
    { title: '角色编码', dataIndex: 'roleCode' },
    { title: '角色名称', dataIndex: 'roleName' },
    { title: '用户类型', dataIndex: 'userType', render: userTypeName },
    {
      title: '状态',
      dataIndex: 'status',
      render: renderIamStatus
    },
    {
      title: '操作', key: 'actions',
      width: 120,
      render: (_, role) => {
        const onlyRole = (detail?.roles.length ?? 0) <= 1;
        return (
          <PermissionGate permissions={['iam:user:grant-role']}>
            <ActionPopconfirm
              title="确认移除该角色？"
              okText="确定"
              cancelText="取消"
              disabled={!canGrantRole || onlyRole}
              returnFocusTo={() => addRoleButton.current}
              onConfirm={() => removeRole(role)}
            >
              <Button
                aria-label={`移除角色 ${role.roleName}`}
                danger
                disabled={!canGrantRole || onlyRole}
                size="small"
                type="link"
              >
                移除角色
              </Button>
            </ActionPopconfirm>
          </PermissionGate>
        );
      }
    }
  ];

  const membershipColumns: ColumnsType<IamEmployeeOrganizationMembership> = [
    { title: '部门', dataIndex: 'orgName' },
    { title: '岗位', dataIndex: 'positionName', render: (value: string | undefined) => value ?? '-' },
    {
      title: '成员关系', key: 'relationship',
      render: (_, membership) => (
        <Space wrap>
          {membership.primaryMember && <Tag color="blue">主部门</Tag>}
          {membership.leader && <Tag color="gold">负责人</Tag>}
        </Space>
      )
    },
    {
      title: '操作', key: 'actions',
      width: 220,
      render: (_, membership) => {
        const onlyDepartment = (detail?.employee.organizationMemberships.length ?? 0) <= 1;
        return (
          <PermissionGate permissions={['iam:org:update']}>
            <Space>
              <Button
                aria-label={`设为主部门 ${membership.orgName}`}
                disabled={!canUpdateOrg || membership.primaryMember}
                size="small"
                type="link"
                onClick={() => void setPrimaryDepartment(membership)}
              >
                设为主部门
              </Button>
              <ActionPopconfirm
                title="确认移除该部门？"
                okText="确定"
                cancelText="取消"
                disabled={!canUpdateOrg || onlyDepartment}
                returnFocusTo={() => addDepartmentButton.current}
                onConfirm={() => removeDepartment(membership)}
              >
                <Button
                  aria-label={`移除部门 ${membership.orgName}`}
                  danger
                  disabled={!canUpdateOrg || onlyDepartment}
                  size="small"
                  type="link"
                >
                  移除部门
                </Button>
              </ActionPopconfirm>
            </Space>
          </PermissionGate>
        );
      }
    }
  ];

  function openEditEmployeeDialog() {
    if (dialogBusy()) return;
    requests.invalidate('openDialog');
    if (!detail) {
      return;
    }
    setEditEmployeeValues({
      displayName: detail.employee.displayName ?? detail.employee.username ?? '',
      mobile: detail.employee.mobile,
      email: detail.employee.email
    });
    setDialogKind('edit');
  }

  function closeDialog() {
    requests.invalidate('openDialog');
    requests.invalidate('loadOrgUnits');
    setDialogKind(null);
    setOrgUnits([]);
    setAvailableRoles([]);
    setEditEmployeeValues({ displayName: '' });
    setSelectedRoleId(undefined);
    setAddDepartmentValues({ primaryMember: false });
  }

  async function loadOrgUnits() {
    const isCurrent = requests.begin('loadOrgUnits');
    setOrgState('loading');
    try {
      const response = await listOrgUnits();
      if (!isCurrent()) return;
      setOrgUnits(response);
      setOrgState('ready');
    } catch {
      if (!isCurrent()) return;
      setOrgUnits([]);
      setOrgState('error');
    }
  }

  async function openAddRoleDialog() {
    if (dialogBusy()) return;
    const isCurrent = requests.begin('openDialog');
    if (!detail) {
      return;
    }
    try {
      const assignedRoleIds = new Set(detail.roles.map((role) => role.roleId));
      const roles = await listRoles();
      if (!isCurrent()) return;
      const nextAvailableRoles = roles.filter((role) => role.status === 'ACTIVE' && role.userType === 'INTERNAL' && !assignedRoleIds.has(role.roleId));
      setAvailableRoles(nextAvailableRoles);
      setSelectedRoleId(undefined);
      setDialogKind('addRole');
    } catch {
      if (!isCurrent()) return;
      setAvailableRoles([]);
      message.error('角色数据加载失败');
    }
  }

  async function openAddDepartmentDialog() {
    if (dialogBusy()) return;
    requests.invalidate('openDialog');
    if (!detail) {
      return;
    }
    setAddDepartmentValues({
      primaryMember: detail.employee.organizationMemberships.length === 0
    });
    setDialogKind('addDepartment');
    await loadOrgUnits();
  }

  async function submitEditEmployee() {
    const values = editEmployeeValues;
    if (!values.displayName?.trim()) {
      editInteraction.setError('请输入姓名');
      document.getElementById('employee-display-name')?.focus();
      return;
    }
    return editInteraction.submit(async (isCurrent) => {
      try {
        await updateEmployee(userId, {
          displayName: values.displayName.trim(),
          ...(values.mobile?.trim() ? { mobile: values.mobile.trim() } : {}),
          ...(values.email?.trim() ? { email: values.email.trim() } : {})
        });
      } catch (error) {
        if (!isCurrent()) return;
        if (!isAccountConflict(error)) throw error;
        editInteraction.setError('手机号或邮箱已被使用，请修改后重试。');
        return;
      }
      if (!isCurrent()) return;
      message.success('员工资料已更新');
      closeDialog();
      await loadDetail();
    });
  }

  async function submitAddRole() {
    if (!canGrantRole || !selectedRole || !detail || !me) return;
    return roleInteraction.submit(async (isCurrent) => {
      await addRoleUsers(selectedRole.roleId, [userId]);
      if (!isCurrent()) return;
      message.success(`已授予角色“${selectedRole.roleName}”`);
      closeDialog();
      await loadDetail();
    });
  }

  async function removeRole(role: IamRole) {
    return removeRoleLock.run(async () => {
    if ((detail?.roles.length ?? 0) <= 1) {
      message.warning('至少保留一个角色');
      return;
    }
    try {
      await removeRoleUser(role.roleId, userId);
      message.success('角色已移除');
      await loadDetail();
    } catch (error) {
      message.error(iamMembershipError(error, '角色移除失败'));
    }

    });
  }

  const availableDepartments = orgUnits.filter(orgUnit =>
    orgUnit.status === 'ACTIVE' && !detail?.employee.organizationMemberships.some(membership => membership.orgId === orgUnit.orgId)
  );
  const departmentUnavailable = orgState !== 'ready' || !availableDepartments.length;

  function changeDepartment(values: Partial<AddDepartmentFormValues>) {
    departmentInteraction.markDirty();
    if (values.orgId || addDepartmentValues.orgId) departmentInteraction.setError(undefined);
    setAddDepartmentValues(previous => ({ ...previous, ...values }));
  }

  async function submitAddDepartment() {
    if (departmentUnavailable) return;
    const { orgId, positionId, primaryMember } = addDepartmentValues;
    if (!orgId) {
      departmentInteraction.setError('请选择部门');
      document.getElementById('employee-add-department')?.focus();
      return;
    }
    return departmentInteraction.submit(async (isCurrent) => {
      try {
        await assignOrgMember({
          userId,
          orgId,
          ...(positionId ? { positionId } : {}),
          primaryMember,
          leader: false
        });
      } catch {
        if (isCurrent()) departmentInteraction.setError('部门新增失败，输入已保留，请核对后重试。');
        return;
      }
      if (!isCurrent()) return;
      message.success('部门已新增');
      closeDialog();
      await loadDetail();
    });
  }

  async function setPrimaryDepartment(membership: IamEmployeeOrganizationMembership) {
    return setPrimaryDepartmentLock.run(async () => {
    if (membership.primaryMember) {
      return;
    }
    try {
      await setPrimaryOrgMember(userId, membership.orgId);
      message.success('主部门已更新');
      await loadDetail();
    } catch {
      message.error('主部门更新失败');
    }

    });
  }

  async function removeDepartment(membership: IamEmployeeOrganizationMembership) {
    return removeDepartmentLock.run(async () => {
    if ((detail?.employee.organizationMemberships.length ?? 0) <= 1) {
      message.warning('至少保留一个部门');
      return;
    }
    try {
      await removeOrgMember(userId, membership.orgId);
      message.success('部门已移除');
      await loadDetail();
    } catch {
      message.error('部门移除失败');
    }

    });
  }

  async function submitDeleteEmployee() {
    return deleteInteraction.submit(async (isCurrent) => {
      try {
        await deleteEmployee(userId);
      } catch (error) {
        if (isCurrent()) deleteInteraction.setError(iamMembershipError(error, '移除员工失败，请核对当前租户的员工列表。'));
        return;
      }
      if (!isCurrent()) return;
      message.success('员工已移出当前租户');
      closeDialog();
      onBack();
    });
  }

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <IamDetailHeader
        title={detail?.employee.displayName ?? detail?.employee.username ?? '员工详情'}
        backLabel="返回组织架构"
        onBack={onBack}
      >
        {detail && (
          <Space wrap>
            <PermissionGate permissions={['iam:org:update']}>
              <Button disabled={!canUpdateOrg} onClick={openEditEmployeeDialog}>
                编辑员工
              </Button>
            </PermissionGate>
            <PermissionGate permissions={['iam:org:delete']}>
              <Button danger disabled={!canDeleteOrg} onClick={() => { if (!dialogBusy()) { requests.invalidate('openDialog'); setDialogKind('delete'); } }}>
                删除员工
              </Button>
            </PermissionGate>
          </Space>
        )}
      </IamDetailHeader>

      {loadError && (
        <Alert
          action={<Button aria-label="重试" size="small" onClick={() => void loadDetail()}>重试</Button>}
          message="员工详情加载失败，请重试。"
          showIcon
          type="error"
        />
      )}

      {loading && !detail && <Spin />}

      {detail && (
        <>
          <Card>
            <Descriptions column={{ xs: 1, sm: 2, lg: 3 }}>
              <Descriptions.Item label="账号">{detail.employee.username ?? '-'}</Descriptions.Item>
              <Descriptions.Item label="姓名">{detail.employee.displayName ?? '-'}</Descriptions.Item>
              <Descriptions.Item label="手机">{detail.employee.mobile ?? '-'}</Descriptions.Item>
              <Descriptions.Item label="邮箱">{detail.employee.email ?? '-'}</Descriptions.Item>
              <Descriptions.Item label="状态">
                {renderIamStatus(detail.employee.status)}
              </Descriptions.Item>
              <Descriptions.Item label="主要部门">
                {detail.employee.primaryOrganization?.orgName ?? '-'}
              </Descriptions.Item>
            </Descriptions>
          </Card>
          <ConsoleTabs tabListLabel="员工关联信息"
            defaultActiveKey="roles"
            items={[
              {
                key: 'roles',
                label: '角色',
                children: (
                  <Card
                    title="角色列表"
                    extra={(
                      <PermissionGate permissions={['iam:user:grant-role']}>
                        <Button ref={addRoleButton} disabled={!canGrantRole} type="primary" onClick={() => void openAddRoleDialog()}>
                          新增角色
                        </Button>
                      </PermissionGate>
                    )}
                  >
                    <ResponsiveTable
                      recordLayout={{ title: 'roleName', status: 'status', fields: ['roleCode', 'userType'] }}
                      size="small"
                      rowKey="roleId"
                      columns={roleColumns}
                      dataSource={detail.roles}
                      locale={{ emptyText: <Empty description="当前员工暂无角色" /> }}
                      pagination={false}
                    />
                  </Card>
                )
              },
              {
                key: 'departments',
                label: '部门',
                children: (
                  <Card
                    title="部门列表"
                    extra={(
                      <PermissionGate permissions={['iam:org:update']}>
                        <Button ref={addDepartmentButton} disabled={!canUpdateOrg} type="primary" onClick={() => void openAddDepartmentDialog()}>
                          新增部门
                        </Button>
                      </PermissionGate>
                    )}
                  >
                    <ResponsiveTable
                      recordLayout={{ title: 'orgName', fields: ['positionName', 'relationship'] }}
                      size="small"
                      rowKey={(membership) => `${membership.orgId}-${membership.positionId ?? ''}`}
                      columns={membershipColumns}
                      dataSource={detail.employee.organizationMemberships}
                      locale={{ emptyText: <Empty description="当前员工暂无部门" /> }}
                      pagination={false}
                    />
                  </Card>
                )
              }
            ]}
          />
        </>
      )}
      <Modal
        title="编辑员工"
        open={dialogKind === 'edit'}
        confirmLoading={editInteraction.pending}
        maskClosable={!editInteraction.pending}
        keyboard={!editInteraction.pending}
        closable={!editInteraction.pending}
        cancelButtonProps={{ disabled: editInteraction.pending }}
        onCancel={() => void editInteraction.close()}
        onOk={() => void submitEditEmployee()}
        destroyOnHidden
      >
        {editInteraction.error && <Alert type="error" showIcon message={editInteraction.error} />}
        <Form disabled={editInteraction.pending} scrollToFirstError={{ focus: true }} name="editEmployee" layout="vertical">
          <Form.Item label="姓名" htmlFor="employee-display-name" required>
            <Input
              id="employee-display-name"
              value={editEmployeeValues.displayName}
              onChange={(event) => {
                editInteraction.markDirty();
                setEditEmployeeValues({ ...editEmployeeValues, displayName: event.target.value });
              }}
            />
          </Form.Item>
          <Form.Item label="手机号" htmlFor="employee-mobile">
            <Input
              id="employee-mobile"
              value={editEmployeeValues.mobile}
              onChange={(event) => {
                editInteraction.markDirty();
                setEditEmployeeValues({ ...editEmployeeValues, mobile: event.target.value });
              }}
            />
          </Form.Item>
          <Form.Item label="邮箱" htmlFor="employee-email">
            <Input
              id="employee-email"
              value={editEmployeeValues.email}
              onChange={(event) => {
                editInteraction.markDirty();
                setEditEmployeeValues({ ...editEmployeeValues, email: event.target.value });
              }}
            />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        title="新增角色"
        open={dialogKind === 'addRole'}
        onCancel={() => void roleInteraction.close()}
        confirmLoading={roleInteraction.pending}
        keyboard={!roleInteraction.pending} maskClosable={!roleInteraction.pending} closable={!roleInteraction.pending}
        cancelButtonProps={{ disabled: roleInteraction.pending }}
        okText="授予角色"
        okButtonProps={{ disabled: !canGrantRole || !selectedRole || !detail || !me, danger: selectedRole?.roleCode === 'SUPER_ADMIN' }}
        onOk={() => void submitAddRole()}
        destroyOnHidden
      >
        <Form disabled={roleInteraction.pending} scrollToFirstError={{ focus: true }} layout="vertical">
          <Typography.Paragraph>
            当前租户 {me?.tenant.tenantName || me?.tenant.tenantCode} · 员工 {detail?.employee.displayName}（{detail?.employee.username ?? userId}）
          </Typography.Paragraph>
          {roleInteraction.error && <Alert type="error" showIcon message={roleInteraction.error} />}
          {availableRoles.length === 0 && (
            <Alert message="当前没有可新增的角色。" showIcon type="info" />
          )}
          <Form.Item label="角色" htmlFor="employee-add-role" required>
            <Select
              id="employee-add-role"
              disabled={roleInteraction.pending || !availableRoles.length}
              value={selectedRoleId}
              options={availableRoles.map((role) => ({
                label: `${role.roleCode} · ${role.roleName}`,
                value: role.roleId
              }))}
              onChange={value => { roleInteraction.markDirty(); setSelectedRoleId(value); }}
              optionFilterProp="label"
              placeholder="请选择角色"
              showSearch
            />
          </Form.Item>
          {selectedRole?.roleCode === 'SUPER_ADMIN' && (
            <Alert type="warning" showIcon message="超级管理员具有当前租户的全部功能权限和数据范围。请再次核对员工和授权目标。" />
          )}
        </Form>
      </Modal>
      <Modal
        title="新增部门"
        open={dialogKind === 'addDepartment'}
        onCancel={() => void departmentInteraction.close()}
        confirmLoading={departmentInteraction.pending}
        keyboard={!departmentInteraction.pending} maskClosable={!departmentInteraction.pending} closable={!departmentInteraction.pending}
        cancelButtonProps={{ disabled: departmentInteraction.pending }}
        okButtonProps={{ disabled: departmentUnavailable }}
        onOk={() => void submitAddDepartment()}
        destroyOnHidden
      >
        <Form disabled={departmentInteraction.pending} scrollToFirstError={{ focus: true }} layout="vertical">
          {departmentInteraction.error && <Alert type="error" showIcon message={departmentInteraction.error} />}
          {orgState === 'error' && (
            <Alert
              type="error"
              showIcon
              message="组织数据加载失败"
              action={<Button size="small" onClick={() => void loadOrgUnits()}>重试</Button>}
            />
          )}
          {orgState === 'ready' && !availableDepartments.length && (
            <Alert type="info" showIcon message="当前没有可新增的部门。" />
          )}
          <Form.Item label="部门" htmlFor="employee-add-department" required>
            <Select
              id="employee-add-department"
              value={addDepartmentValues.orgId}
              loading={orgState === 'loading'}
              disabled={departmentUnavailable || departmentInteraction.pending}
              options={availableDepartments.map(orgUnit => ({ label: orgUnit.orgName, value: orgUnit.orgId }))}
              onChange={orgId => changeDepartment({ orgId, positionId: undefined })}
              optionFilterProp="label"
              placeholder="请选择部门"
              showSearch
            />
          </Form.Item>
          <Form.Item label="岗位" htmlFor="employee-add-position">
            <OrgPositionSelect
              id="employee-add-position"
              orgId={addDepartmentValues.orgId}
              disabled={departmentInteraction.pending}
              value={addDepartmentValues.positionId}
              onChange={positionId => changeDepartment({ positionId })}
            />
          </Form.Item>
          <Checkbox
            checked={addDepartmentValues.primaryMember}
            disabled={departmentUnavailable || departmentInteraction.pending}
            onChange={event => changeDepartment({ primaryMember: event.target.checked })}
          >
            设为主部门
          </Checkbox>
        </Form>
      </Modal>
      <Modal
        title="删除员工"
        open={dialogKind === 'delete'}
        onCancel={() => void deleteInteraction.close()}
        confirmLoading={deleteInteraction.pending}
        keyboard={!deleteInteraction.pending} maskClosable={!deleteInteraction.pending} closable={!deleteInteraction.pending}
        cancelButtonProps={{ disabled: deleteInteraction.pending }}
        onOk={() => void submitDeleteEmployee()}
        destroyOnHidden
      >
        <Typography.Paragraph>
          当前租户 {me?.tenant.tenantName || me?.tenant.tenantCode} · 员工 {detail?.employee.displayName}（{detail?.employee.username ?? userId}）
        </Typography.Paragraph>
        {deleteInteraction.error && <Alert type="error" showIcon message={deleteInteraction.error} />}
        <Typography.Text>
          将移除该员工在当前租户下的全部组织归属。若其不再属于任何有效租户，账号将被停用。
        </Typography.Text>
      </Modal>
    </Space>
  )}</>;
}
