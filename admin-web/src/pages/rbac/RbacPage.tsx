import { useListPosition } from '../../features/iam/useListPosition';
import { renderIamStatus, userTypeName, userTypeNames } from '../../features/iam/IamPresentation';
import { ConsoleTabs, ResponsiveTable } from '@saasforge/platform-console';
import { useConsoleTab, useEditorInteraction } from '@saasforge/platform-console';
import { useConfirmAction, useSubmissionLock } from '@saasforge/platform-console';
import { useRequestEpoch } from '@saasforge/platform-console';
import { usePageFeedback } from '@saasforge/platform-console';

import { Alert,
  Button,
  Card,
  Form,
  Input,
  Modal,
  Select,
  Space,
  Typography
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import { EmployeeDetailPanel } from '../../features/iam/employee-detail/EmployeeDetailPanel';
import { OrganizationManagementPanel } from '../../features/iam/organization/OrganizationManagementPanel';
import { RoleDetailPanel } from '../../features/iam/role-detail/RoleDetailPanel';
import type { RoleDetailNavigation } from '../../features/iam/role-detail/RoleDetailPanel';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { usePermission } from '../../features/permissions/usePermission';
import { createRole, deleteRole, listRoles } from '../../shared/api/iamApi';
import type { IamRole, IamPermissionArea } from '../../shared/api/iamApi';
import { ApiError } from '../../shared/api/httpClient';

type AccessTab = 'organization' | 'roles';

export function RbacPage({ area = 'BUSINESS' }: { area?: IamPermissionArea } = {}) {
  return <RbacContent key={area} area={area} />;
}

function RbacContent({ area }: { area: IamPermissionArea }) {
  const handleDeleteRoleLock = useSubmissionLock();
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [roles, setRoles] = useState<IamRole[]>([]);
  const [loading, setLoading] = useState(true);
  const [rolesFailed, setRolesFailed] = useState(false);
  const [roleModalOpen, setRoleModalOpen] = useState(false);
  const [activeRole, setActiveRole] = useState<IamRole | null>(null);
  const [activeEmployeeId, setActiveEmployeeId] = useState<string>();
  const [activeTab, setActiveTab, routed] = useConsoleTab<AccessTab>(['organization', 'roles'], 'organization');
  const roleNavigation = useRef<RoleDetailNavigation>(null);
  const rememberRole = useListPosition(Boolean(activeRole), activeTab === 'roles');
  const [form] = Form.useForm();
  const canGrantPermission = usePermission(['iam:role:grant-permission']);
  const canGrantRole = usePermission(['iam:user:grant-role']);

  const loadAccess = useCallback(async () => {
    const isCurrent = requests.begin('loadAccess');
    setLoading(true);
    setRolesFailed(false);
    try {
      const nextRoles = await listRoles();
      if (isCurrent()) setRoles(nextRoles);
    } catch {
      if (!isCurrent()) return;
      setRoles([]);
      setRolesFailed(true);
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests]);

  useEffect(() => {
    if (activeTab !== 'roles') return;
    void loadAccess();
    return () => requests.invalidate('loadAccess');
  }, [activeTab, loadAccess, requests]);

  const roleColumns: ColumnsType<IamRole> = [
    { title: '角色编码', dataIndex: 'roleCode' },
    { title: '角色名称', dataIndex: 'roleName' },
    { title: '用户类型', dataIndex: 'userType', width: 120, render: userTypeName },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: renderIamStatus
    },
    { title: '描述', dataIndex: 'description' },
    {
      title: '操作', key: 'actions',
      width: 210,
      render: (_, role) => (
        <Space size={8}>
          <PermissionGate permissions={['iam:role:read']}>
            <Button type={canGrantPermission ? 'primary' : 'default'} size="small" onClick={event => openRolePermissionPage(role, event.currentTarget)}>
              {canGrantPermission ? '配置权限' : '查看角色'}
            </Button>
          </PermissionGate>
          <PermissionGate permissions={['iam:role:delete']}>
            <Button danger size="small" aria-label={`删除 ${role.roleName}`} disabled={handleDeleteRoleLock.pending}
              onClick={() => confirmDeleteRole(role)}>
              删除
            </Button>
          </PermissionGate>
        </Space>
      )
    }
  ];

  function openRolePermissionPage(role: IamRole, trigger: HTMLElement) {
    rememberRole(trigger);
    setActiveRole(role);
  }

  function returnToRoles() {
    setActiveRole(null);
  }

  // With an outlet the route blocker owns confirmation, including browser back/forward.
  useEffect(() => {
    if (routed && activeTab !== 'roles') setActiveRole(null);
  }, [activeTab, routed]);

  function changeTab(nextTab: string) {
    if (nextTab === 'roles') {
      setActiveTab(nextTab);
    } else if (nextTab === 'organization') {
      if (activeRole && !routed) {
        roleNavigation.current?.discard(() => {
          setActiveRole(null);
          setActiveTab('organization');
        });
      } else {
        setActiveTab(nextTab);
      }
    }
  }

  function openRoleModal() {
    setRoleModalOpen(true);
  }

  function closeRoleModal() {
    setRoleModalOpen(false);
    form.resetFields();
  }

  async function handleRoleSubmit() {
    const values = await form.validateFields();
    try {
      await createRole({ ...values, roleCode: values.roleCode.trim(), roleName: values.roleName.trim() });
      message.success('操作成功');
      closeRoleModal();
      await loadAccess();
    } catch (failure) {
      message.error('操作失败');

      throw failure;
    }
  }

  function confirmDeleteRole(role: IamRole) {
    void confirm({
      title: `删除角色“${role.roleName}”（${role.roleCode}）？`,
      content: '删除后无法恢复。只有未关联用户的角色可以删除。',
      okText: '删除角色',
      danger: true,
      getErrorMessage: deleteRoleErrorMessage,
      onConfirm: () => handleDeleteRoleLock.run(async () => {
        const isCurrent = requests.begin('deleteRole');
        if (!isCurrent()) return;
        await deleteRole(role.roleId);
        if (!isCurrent()) return;
        message.success('角色已删除');
        if (activeRole?.roleId === role.roleId) returnToRoles();
        await loadAccess();
      })
    });
  }

    const modalEditor1 = useEditorInteraction({ open: Boolean(roleModalOpen), busy: false, onClose: closeRoleModal });

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsoleTabs tabListLabel="组织与角色"
        activeKey={activeTab}
        onChange={changeTab}
        items={[
          {
            key: 'organization',
            label: '组织架构',
            children: <>
              <div hidden={Boolean(activeEmployeeId)}>
                <OrganizationManagementPanel active={!activeEmployeeId} onViewEmployee={setActiveEmployeeId} />
              </div>
              {activeEmployeeId && (
                <EmployeeDetailPanel userId={activeEmployeeId} onBack={() => setActiveEmployeeId(undefined)} />
              )}
            </>
          },
          {
            key: 'roles',
            label: '角色管理',
            children: <>
              {activeRole && <RoleDetailPanel
                ref={roleNavigation}
                role={activeRole}
                area={area}
                canManageRole={canGrantPermission}
                canGrantRole={canGrantRole}
                onBack={returnToRoles}
              />}
              <div hidden={Boolean(activeRole)}>
                <Card
                  title={<Typography.Title level={1} className="console-workspace-heading" style={{ margin: 0 }}>角色列表</Typography.Title>}
                  extra={
                    <Space>
                      <Button aria-label={rolesFailed ? '重试加载角色列表' : '刷新角色列表'} loading={loading} onClick={() => void loadAccess()}>
                        {rolesFailed ? '重试加载' : '刷新'}
                      </Button>
                      <PermissionGate permissions={['iam:role:create']}>
                        <Button type="primary" onClick={openRoleModal}>
                          新建角色
                        </Button>
                      </PermissionGate>
                    </Space>
                  }
                >
                  {rolesFailed ? <Alert type="error" showIcon message="角色列表加载失败" description="请选择“重试加载”重新读取角色。" /> : <ResponsiveTable
                    recordLayout={{ title: 'roleName', status: 'status', fields: ['roleCode', 'userType'] }}
                    size="small"
                    rowKey="roleId"
                    columns={roleColumns}
                    dataSource={roles}
                    loading={loading}
                    pagination={false}
                  />}
                </Card>
              </div>
            </>
          }
        ]}
      />
      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending} cancelButtonProps={{ ...({}), disabled: modalEditor1.pending }} confirmLoading={modalEditor1.pending}
        title="新建角色"
        open={roleModalOpen}
        onCancel={() => void modalEditor1.close()}
        onOk={() => void modalEditor1.submit(async () => { await handleRoleSubmit(); }, form)}
        destroyOnHidden
      >
      {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        <Form disabled={modalEditor1.pending} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty} form={form} layout="vertical" preserve={false}>
          <Form.Item label="角色编码" name="roleCode" rules={[{ required: true, whitespace: true, message: '请输入角色编码' }]}>
            <Input />
          </Form.Item>
          <Form.Item label="角色名称" name="roleName" rules={[{ required: true, whitespace: true, message: '请输入角色名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item label="用户类型" name="userType" rules={[{ required: true }]}>
            <Select options={Object.entries(userTypeNames).map(([value, label]) => ({ label, value }))} />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea rows={3} />
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  )}</>;
}

function deleteRoleErrorMessage(error: unknown) {
  if (error instanceof ApiError && error.code === 'IAM_ROLE_IN_USE') {
    return '角色仍有关联用户，无法删除';
  }
  return error instanceof ApiError ? error.message : '删除角色失败';
}
