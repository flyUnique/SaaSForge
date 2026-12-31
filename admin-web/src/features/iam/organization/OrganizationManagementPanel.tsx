import { isAccountConflict, renderIamStatus } from '../IamPresentation';
import { useListPosition } from '../useListPosition';
import { CaretDownFilled, MoreOutlined } from '@ant-design/icons';
import {
  ConsolePagination, ConsoleTree, DraftNavigationGuard, MenuButton, ResponsiveTable, TableLoadingStatus, resourceSelectMenu, useEditorInteraction, usePagedOptions,
  usePageFeedback, usePageRequest, useRequestEpoch, useResponsiveListFocus, useSubmissionLock
} from '@saasforge/platform-console';
import {
  Alert,
  Button,
  Card,
  Empty,
  Flex,
  Form,
  Grid,
  Input,
  List,
  Modal,
  Select,
  Space,
  Spin,
  Tag,
  TreeSelect,
  Typography
} from 'antd';
import type { MenuProps } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { DataNode } from 'antd/es/tree';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';

import { OrgPositionSelect } from '../OrgPositionSelect';
import { PermissionGate } from '../../permissions/PermissionGate';
import { usePermission } from '../../permissions/usePermission';
import {
  createEmployee,
  createOrgUnit,
  deleteOrgUnit,
  listEmployeeOrganizations,
  listOrgUnits,
  updateOrgUnit
} from '../../../shared/api/iamApi';
import { DEFAULT_PAGE_SIZE } from '../../../shared/api/pageTypes';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';
import type {
  IamEmployeeOrganization,
  IamOrganizationLeader,
  IamOrgUnit
} from '../../../shared/api/iamApi';
import './OrganizationManagementPanel.css';

type DialogKind = 'create' | 'editOrg' | 'createEmployee' | 'delete' | null;

type CreateOrgFormValues = {
  parentId?: string;
  orgName: string;
  orgType?: IamOrgUnit['orgType'];
  leaderUserId?: string;
};

type DeleteFormValues = {
  targetOrgId: string;
};

type CreateEmployeeFormValues = {
  username: string;
  password: string;
  displayName: string;
  mobile?: string;
  email?: string;
  positionId?: string;
};

const loadLeaderPage = (pageNo: number) => listEmployeeOrganizations({ pageNo, pageSize: DEFAULT_PAGE_SIZE });
const employeeId = (employee: IamEmployeeOrganization) => employee.userId;
const leaderLabel = (employee: IamOrganizationLeader) =>
  `${employee.displayName ?? employee.username ?? '未命名用户'}（${employee.username ?? employee.userId}）`;

type OrganizationManagementPanelProps = {
  onViewEmployee: (userId: string) => void;
  active?: boolean;
};

export function OrganizationManagementPanel({ onViewEmployee, active = true }: OrganizationManagementPanelProps) {
  const screens = Grid.useBreakpoint();
  const compact = screens.xs || (screens.sm && !screens.md);
  const employeeFocus = useResponsiveListFocus(Boolean(compact));
  const submitCreateOrgLock = useSubmissionLock();
  const submitEditOrgLock = useSubmissionLock();
  const submitCreateEmployeeLock = useSubmissionLock();
  const submitDeleteLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [orgUnits, setOrgUnits] = useState<IamOrgUnit[]>([]);
  const [orgError, setOrgError] = useState(false);
  const [expanded, setExpanded] = useState<string[]>();
  const [scopeOrgId, setScopeOrgId] = useState<string>();
  const [orgLoading, setOrgLoading] = useState(false);
  const [dialogKind, setDialogKind] = useState<DialogKind>(null);
  const leaders = usePagedOptions(dialogKind === 'create' || dialogKind === 'editOrg' ? loadLeaderPage : undefined, employeeId);
  const leaderOptions = leaders.items
    .filter(employee => employee.status === 'ACTIVE')
    .map(employee => ({ label: leaderLabel(employee), value: employee.userId }));
  const rememberEmployee = useListPosition(!active);
  const organizationActionButton = useRef<HTMLButtonElement>(null);
  const [createOrgForm] = Form.useForm<CreateOrgFormValues>();
  const [createEmployeeForm] = Form.useForm<CreateEmployeeFormValues>();
  const [deleteForm] = Form.useForm<DeleteFormValues>();
  const { pageQuery, setPage, onTablePageChange } = usePaginationState();
  const canCreateOrg = usePermission(['iam:org:create']);
  const canUpdateOrg = usePermission(['iam:org:update']);
  const canDeleteOrg = usePermission(['iam:org:delete']);
  const canCreateUser = usePermission(['iam:user:create']);

  const defaultOrg = useMemo(() => findDefaultOrgUnit(orgUnits), [orgUnits]);
  const selectedOrg = orgUnits.find((orgUnit) => orgUnit.orgId === scopeOrgId);
  const currentLeader = dialogKind === 'editOrg' ? selectedOrg?.leader : undefined;
  const selectedRootOrg = selectedOrg ? isRootOrg(selectedOrg) : false;
  const treeData = useMemo(() => toTreeData(orgUnits), [orgUnits]);
  const deleteTargetOptions = useMemo(
    () => orgUnits
      .filter((orgUnit) => !selectedOrg || !isSelfOrDescendant(selectedOrg, orgUnit))
      .filter((orgUnit) => orgUnit.status === 'ACTIVE')
      .map((orgUnit) => ({ label: orgUnit.orgName, value: orgUnit.orgId })),
    [orgUnits, selectedOrg]
  );

  const loadOrgUnits = useCallback(async () => {
    const isCurrent = requests.begin('loadOrgUnits');
    setOrgLoading(true);
    setOrgError(false);
    try {
      const response = await listOrgUnits();
      if (!isCurrent()) return;
      setOrgUnits(response);
      setExpanded(keys => keys ?? [...new Set(response.flatMap(org => org.parentId ? [org.parentId] : []))]);
    } catch {
      if (!isCurrent()) return;
      setOrgError(true);
    } finally {
      if (isCurrent()) setOrgLoading(false);
    }
  }, [requests]);

  const employeeQuery = useMemo(() => ({ ...pageQuery, orgId: scopeOrgId }), [pageQuery, scopeOrgId]);
  const {
    page: { items: employees, total },
    loading: employeesLoading,
    error: employeeError,
    reload: loadEmployees
  } = usePageRequest(
    !scopeOrgId ? false : active ? true : 'paused',
    listEmployeeOrganizations, employeeQuery, '员工数据加载失败', setPage
  );

  useEffect(() => {
    void loadOrgUnits();
  }, [loadOrgUnits]);

  useEffect(() => {
    if (!scopeOrgId && defaultOrg) {
      setScopeOrgId(defaultOrg.orgId);
    }
  }, [defaultOrg, scopeOrgId]);

  function viewEmployee(userId: string, trigger: HTMLElement) {
    rememberEmployee(trigger);
    onViewEmployee(userId);
  }

  const employeeColumns: ColumnsType<IamEmployeeOrganization> = [
    { title: '账号', dataIndex: 'username', render: (username: string | undefined) => username ?? '-' },
    {
      title: '姓名',
      dataIndex: 'displayName',
      render: (displayName: string | undefined, employee) => (
        <Button type="link" size="small" data-card-action="查看详情" onClick={event => viewEmployee(employee.userId, event.currentTarget)}>
          {displayName ?? employee.username ?? '未命名员工'}
        </Button>
      )
    },
    {
      title: '所属组织',
      dataIndex: 'organizationMemberships',
      render: renderMemberships
    },
    {
      title: '主组织',
      dataIndex: 'primaryOrganization',
      render: (membership: IamEmployeeOrganization['primaryOrganization']) => membership?.orgName ?? '-'
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: renderIamStatus
    },
    {
      title: '操作',
      key: 'actions',
      width: 110,
      render: (_, employee) => (
        <Button size="small" onClick={event => viewEmployee(employee.userId, event.currentTarget)}>
          查看详情
        </Button>
      )
    }
  ];

  function selectScope(orgId?: string) {
    setScopeOrgId(orgId);
    setPage(1);
  }

  function openCreateEmployeeDialog() {
    if (!selectedOrg || selectedOrg.status !== 'ACTIVE') {
      return;
    }
    createEmployeeForm.resetFields();
    setDialogKind('createEmployee');
  }

  function openCreateOrgDialog() {
    if (!selectedOrg) {
      return;
    }
    createOrgForm.resetFields();
    createOrgForm.setFieldsValue({
      parentId: selectedOrg.orgId,
      orgType: 'DEPARTMENT'
    });
    setDialogKind('create');
  }

  function openEditOrgDialog() {
    if (!selectedOrg) {
      return;
    }
    createOrgForm.resetFields();
    createOrgForm.setFieldsValue({
      orgName: selectedOrg.orgName,
      orgType: selectedOrg.orgType,
      leaderUserId: selectedOrg.leaderUserId ?? selectedOrg.leader?.userId
    });
    setDialogKind('editOrg');
  }

  function openDeleteDialog() {
    if (!selectedOrg || isRootOrg(selectedOrg)) {
      return;
    }
    deleteForm.resetFields();
    setDialogKind('delete');
  }

  async function submitCreateOrg() {
    return submitCreateOrgLock.run(async () => {
    const values = await createOrgForm.validateFields();
    try {
      const leaderUserId = values.leaderUserId?.trim();
      const createdOrg = await createOrgUnit({
        parentId: values.parentId,
        orgName: values.orgName.trim(),
        orgType: values.orgType,
        ...(leaderUserId ? { leaderUserId } : {})
      });
      message.success('组织已创建');
      closeDialog();
      const parents = createdOrg.path.split('/').slice(1, -1);
      setExpanded(keys => [...new Set([...(keys ?? []), ...parents])]);
      setScopeOrgId(createdOrg.orgId);
      setPage(1);
      await loadOrgUnits();
    } catch (failure) {
      message.error('组织创建失败');

      throw failure;
    }

    });
  }

  async function submitEditOrg() {
    return submitEditOrgLock.run(async () => {
    if (!selectedOrg) {
      return;
    }
    const values = await createOrgForm.validateFields();
    try {
      const leaderUserId = values.leaderUserId?.trim();
      await updateOrgUnit(selectedOrg.orgId, {
        orgName: values.orgName.trim(),
        orgType: values.orgType ?? selectedOrg.orgType,
        ...(leaderUserId ? { leaderUserId } : {})
      });
      message.success('组织已更新');
      closeDialog();
      await Promise.all([loadOrgUnits(), loadEmployees()]);
    } catch (failure) {
      message.error('组织更新失败');

      throw failure;
    }

    });
  }

  async function submitCreateEmployee() {
    return submitCreateEmployeeLock.run(async () => {
    if (!selectedOrg) {
      return;
    }
    const values = await createEmployeeForm.validateFields();
    try {
      await createEmployee({
        orgId: selectedOrg.orgId,
        username: values.username.trim(),
        password: values.password,
        displayName: values.displayName.trim(),
        ...(values.positionId ? { positionId: values.positionId } : {}),
        ...(values.mobile?.trim() ? { mobile: values.mobile.trim() } : {}),
        ...(values.email?.trim() ? { email: values.email.trim() } : {})
      });
      message.success('员工已创建');
      closeDialog();
      await loadEmployees();
    } catch (failure) {
      if (isAccountConflict(failure)) {
        modalEditor1.setError('账号、手机号或邮箱已被使用，请修改后重试。');
        return;
      }
      throw failure;
    }

    });
  }

  async function submitDelete() {
    return submitDeleteLock.run(async () => {
    if (!selectedOrg) {
      return;
    }
    const values = await deleteForm.validateFields();
    try {
      await deleteOrgUnit(selectedOrg.orgId, values.targetOrgId);
      message.success('部门已删除并完成迁移');
      closeDialog();
      setScopeOrgId(defaultOrg?.orgId);
      setPage(1);
      await loadOrgUnits();
    } catch (failure) {
      message.error('部门删除失败');

      throw failure;
    }

    });
  }

  function closeDialog() {
    setDialogKind(null);
    createOrgForm.resetFields();
    createEmployeeForm.resetFields();
    deleteForm.resetFields();
  }

  const modalEditor1 = useEditorInteraction({ open: dialogKind === 'createEmployee', busy: false, onClose: closeDialog });
  const modalEditor2 = useEditorInteraction({ open: Boolean(dialogKind === 'create' || dialogKind === 'editOrg'), busy: false, onClose: closeDialog });
  const modalEditor3 = useEditorInteraction({ open: Boolean(dialogKind === 'delete'), busy: false, onClose: closeDialog });
  const restoreOrganizationActionFocus = () => organizationActionButton.current?.focus({ preventScroll: true });

  const organizationActions = [
    { key: 'edit', label: '编辑组织', enabled: canUpdateOrg, run: openEditOrgDialog },
    { key: 'create', label: '新建下级组织', enabled: canCreateOrg, run: openCreateOrgDialog },
    { key: 'delete', label: '删除部门', enabled: canDeleteOrg && !selectedRootOrg, danger: true, run: openDeleteDialog }
  ].filter(action => selectedOrg && action.enabled);
  const organizationMenu: MenuProps = {
    items: selectedOrg ? [{
      key: 'current-organization',
      type: 'group',
      label: selectedOrg.orgName,
      children: organizationActions.map(({ key, label, danger }) => ({ key, label, danger }))
    }] : [],
    onClick: ({ key }) => organizationActions.find(action => action.key === key)?.run()
  };
  const organizationAction = organizationActions.length > 0 && (
    <MenuButton buttonRef={organizationActionButton} menu={organizationMenu} placement="bottomRight"
      icon={<MoreOutlined />} aria-label="组织操作" type={compact ? 'default' : 'text'} size={compact ? 'middle' : 'small'}>
      {!compact && '组织操作'}
    </MenuButton>
  );
  const waitingForOrg = !scopeOrgId && orgLoading;
  const listLoading = waitingForOrg || employeesLoading;
  const loadingText = waitingForOrg ? '正在加载组织…' : '正在加载员工…';
  const employeeLocale = !scopeOrgId && orgError ? { emptyText: '请先重新加载组织' } : undefined;
  const pagination = {
    current: pageQuery.pageNo,
    pageSize: pageQuery.pageSize,
    total,
    showSizeChanger: true,
    onChange: onTablePageChange
  };

  const activeEditor = dialogKind === 'createEmployee' ? modalEditor1 : dialogKind === 'delete' ? modalEditor3 : modalEditor2;
  return <>
    <DraftNavigationGuard blocked={activeEditor.dirty} pending={activeEditor.pending} />
    {feedbackError}
    {orgError && <Alert type="error" showIcon message="组织数据加载失败"
      action={<Button onClick={() => void loadOrgUnits()}>重试</Button>} />}
    <Card size="small" classNames={{ body: 'organization-management' }}>
      {compact ? (
        <Flex align="center" gap={8} className="organization-management__scope">
          <TreeSelect<string>
            aria-label="选择组织"
            switcherIcon={<CaretDownFilled aria-hidden />}
            placeholder={!orgError && !orgLoading && orgUnits.length === 0 ? '暂无组织' : '选择组织'}
            value={scopeOrgId}
            loading={orgLoading}
            disabled={orgUnits.length === 0}
            treeData={treeData}
            fieldNames={{ label: 'title', value: 'key' }}
            treeExpandedKeys={expanded}
            onTreeExpand={keys => setExpanded(keys.map(String))}
            showSearch
            treeNodeFilterProp="title"
            onChange={selectScope}
          />
          {organizationAction}
        </Flex>
      ) : (
        <aside className="organization-management__organization" aria-label="组织架构">
          <Flex align="center" justify="space-between" gap={8} role="group" aria-label="组织工具栏" className="organization-management__organization-header">
            <Typography.Title level={3} className="organization-management__organization-title">组织架构</Typography.Title>
            {organizationAction}
          </Flex>
          <Spin spinning={orgLoading}>
            <div className="organization-management__tree">
              {orgUnits.length > 0 ? <ConsoleTree
                aria-label="组织架构"
                expandedKeys={expanded}
                onExpand={keys => setExpanded(keys.map(String))}
                selectedKeys={scopeOrgId ? [scopeOrgId] : []}
                treeData={treeData}
                onSelect={(keys) => { if (keys[0]) selectScope(String(keys[0])); }}
              /> : !orgError && !orgLoading && <Empty description="暂无组织" image={Empty.PRESENTED_IMAGE_SIMPLE} />}
            </div>
          </Spin>
        </aside>
      )}
      <section {...employeeFocus} tabIndex={-1} aria-label="员工列表" aria-busy={listLoading} className="organization-management__employees">
        <Flex gap={8} wrap align="center" justify="space-between" className="organization-management__employee-header">
          <Typography.Title level={1} className="organization-management__employee-title">
            {selectedRootOrg ? `${selectedOrg?.orgName ?? '全公司'}员工` : `${selectedOrg?.orgName ?? '组织'}及下级员工`}
          </Typography.Title>
          <Flex gap={8} wrap>
            <PermissionGate permissions={['iam:user:create']}>
              <Button
                type="primary"
                disabled={!selectedOrg || selectedOrg.status !== 'ACTIVE' || !canCreateUser}
                onClick={openCreateEmployeeDialog}
              >
                新建员工
              </Button>
            </PermissionGate>
            <Button loading={employeesLoading} disabled={!scopeOrgId} onClick={() => void loadEmployees()}>刷新</Button>
          </Flex>
        </Flex>
        {employeeError && <Alert type="error" showIcon message={employeeError}
          action={<Button onClick={() => void loadEmployees()}>重试</Button>} />}
        {employeeError && !employees.length ? null : compact ? <>
          <List
            size="small"
            split={false}
            rowKey="userId"
            dataSource={employees}
            locale={listLoading ? { emptyText: <TableLoadingStatus label={loadingText} /> } : employeeLocale}
            loading={listLoading && employees.length > 0}
            className="organization-management__employee-cards"
            renderItem={employee => (
              <List.Item data-row-key={employee.userId}>
                <Card size="small" className="organization-management__employee-card">
                  <Flex vertical gap={8}>
                    <Flex gap={8} align="start" justify="space-between">
                      <Flex vertical className="organization-management__employee-name">
                        <Typography.Text strong>{employee.displayName ?? employee.username ?? '未命名员工'}</Typography.Text>
                        <Typography.Text type="secondary">{employee.username ?? '-'}</Typography.Text>
                      </Flex>
                      {renderIamStatus(employee.status)}
                    </Flex>
                    {renderMemberships(employee.organizationMemberships)}
                    {employee.primaryOrganization && (
                      <Typography.Text type="secondary">主组织：{employee.primaryOrganization.orgName}</Typography.Text>
                    )}
                    <Button block onClick={event => viewEmployee(employee.userId, event.currentTarget)}>查看详情</Button>
                  </Flex>
                </Card>
              </List.Item>
            )}
          />
          {(total > 0 || employeesLoading) && <ConsolePagination loading={employeesLoading} {...pagination} align="end" className="organization-management__pagination" />}
        </> : (
          <ResponsiveTable size="small"
            recordLayout={{ title: 'displayName', status: 'status' }}
            rowKey="userId"
            columns={employeeColumns}
            dataSource={employees}
            locale={employeeLocale}
            loadingText={loadingText}
            loading={listLoading}
            pagination={pagination}
            scroll={{ x: 'max-content' }}
          />
        )}
      </section>
    </Card>
      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending} cancelButtonProps={{ ...({}), disabled: modalEditor1.pending }} confirmLoading={modalEditor1.pending}
        title="新建员工"
        open={dialogKind === 'createEmployee'}
        onCancel={() => void modalEditor1.close()}
        onOk={() => void modalEditor1.submit(async () => { await submitCreateEmployee(); }, createEmployeeForm)}
        forceRender
        destroyOnHidden
      >
      {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        <Form disabled={modalEditor1.pending} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty} name="createEmployee" form={createEmployeeForm} layout="vertical" preserve={false}>
          <Typography.Paragraph type="secondary">所属组织：{selectedOrg?.orgName ?? '-'}</Typography.Paragraph>
          <Form.Item label="账号" name="username" rules={[{ required: true, whitespace: true, message: '请输入账号' }]}>
            <Input />
          </Form.Item>
          <Form.Item label="初始密码" name="password" rules={[{ required: true, whitespace: true, message: '请输入初始密码' }]}>
            <Input.Password />
          </Form.Item>
          <Form.Item label="姓名" name="displayName" rules={[{ required: true, whitespace: true, message: '请输入姓名' }]}>
            <Input />
          </Form.Item>
          <Form.Item label="手机号" name="mobile">
            <Input />
          </Form.Item>
          <Form.Item label="邮箱" name="email">
            <Input />
          </Form.Item>
          <Form.Item label="岗位" name="positionId">
            <OrgPositionSelect orgId={dialogKind === 'createEmployee' ? selectedOrg?.orgId : undefined} disabled={modalEditor1.pending} />
          </Form.Item>
        </Form>
      </Modal>
      <Modal maskClosable={!modalEditor2.pending} keyboard={!modalEditor2.pending} closable={!modalEditor2.pending} cancelButtonProps={{ ...({}), disabled: modalEditor2.pending }} confirmLoading={modalEditor2.pending}
        title={dialogKind === 'editOrg' ? '编辑组织' : '新建组织'}
        open={dialogKind === 'create' || dialogKind === 'editOrg'}
        onCancel={() => void modalEditor2.close()}
        onOk={() => void modalEditor2.submit(async () => { await (dialogKind === 'editOrg' ? submitEditOrg() : submitCreateOrg()); }, createOrgForm)}
        afterClose={restoreOrganizationActionFocus}
        forceRender
        destroyOnHidden
      >
      {modalEditor2.error && <Alert type="error" showIcon message={modalEditor2.error} />}
        <Form disabled={modalEditor2.pending} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor2.markDirty} form={createOrgForm} layout="vertical" preserve={false}>
          {dialogKind === 'create' && <Form.Item label="上级组织" name="parentId">
            <Select
              allowClear
              options={orgUnits
                .filter((orgUnit) => orgUnit.status === 'ACTIVE')
                .map((orgUnit) => ({ label: orgUnit.orgName, value: orgUnit.orgId }))}
            />
          </Form.Item>}
          <Form.Item label="组织名称" name="orgName" rules={[{ required: true, whitespace: true, message: '请输入组织名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item label="组织类型" name="orgType" rules={[{ required: true, message: '请选择组织类型' }]}>
            <Select
              options={['PLATFORM', 'DEPARTMENT'].map((value) => ({ label: value, value }))}
            />
          </Form.Item>
          <Form.Item label="负责人" name="leaderUserId">
            <Select
              allowClear
              showSearch
              optionFilterProp="label"
              options={leaderOptions}
              labelRender={({ label, value }) => currentLeader && currentLeader.userId === value
                ? leaderLabel(currentLeader)
                : label ?? value}
              {...resourceSelectMenu({
                resourceName: '负责人',
                loading: leaders.loading,
                hasSelectable: leaderOptions.length > 0,
                emptyText: leaders.loadMore ? '已加载的员工中无匹配项，按 PageDown 继续加载' : '没有匹配的员工',
                retry: leaders.retry,
                loadMore: leaders.loadMore
              })}
            />
          </Form.Item>
        </Form>
      </Modal>
      <Modal maskClosable={!modalEditor3.pending} keyboard={!modalEditor3.pending} closable={!modalEditor3.pending} cancelButtonProps={{ ...({}), disabled: modalEditor3.pending }} confirmLoading={modalEditor3.pending}
        title="删除部门"
        open={dialogKind === 'delete'}
        onCancel={() => void modalEditor3.close()}
        onOk={() => void modalEditor3.submit(async () => { await submitDelete(); }, deleteForm)}
        afterClose={restoreOrganizationActionFocus}
        forceRender
        destroyOnHidden
      >
      {modalEditor3.error && <Alert type="error" showIcon message={modalEditor3.error} />}
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Typography.Text>
            将{selectedOrg?.orgName}及其下级部门迁移到指定组织后删除。
          </Typography.Text>
          <Form disabled={modalEditor3.pending} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor3.markDirty} form={deleteForm} layout="vertical" preserve={false}>
            <Form.Item label="迁移目标组织" name="targetOrgId" rules={[{ required: true, message: '请选择迁移目标组织' }]}>
              <Select options={deleteTargetOptions} />
            </Form.Item>
          </Form>
        </Space>
      </Modal>
  </>;
}

function renderMemberships(memberships: IamEmployeeOrganization['organizationMemberships']) {
  if (memberships.length === 0) return null;

  return (
    <Space size={[4, 4]} wrap>
      {memberships.map(membership => (
        <Tag key={membership.orgId} color={membership.primaryMember ? 'blue' : undefined}>
          {membership.orgName}
        </Tag>
      ))}
    </Space>
  );
}

function findDefaultOrgUnit(orgUnits: IamOrgUnit[]) {
  return orgUnits.find(isRootOrg) ?? orgUnits.find((orgUnit) => !orgUnit.parentId) ?? orgUnits[0];
}

function isRootOrg(org: IamOrgUnit) {
  return org.orgCode === 'ROOT';
}

function isSelfOrDescendant(source: IamOrgUnit, candidate: IamOrgUnit) {
  return candidate.path === source.path || candidate.path.startsWith(`${source.path}/`);
}

function toTreeData(orgUnits: IamOrgUnit[]): DataNode[] {
  const nodes = new Map<string, DataNode>();
  const roots: DataNode[] = [];
  orgUnits.forEach((orgUnit) => {
    nodes.set(orgUnit.orgId, {
      key: orgUnit.orgId,
      title: orgUnit.orgName,
      children: []
    });
  });
  orgUnits.forEach((orgUnit) => {
    const node = nodes.get(orgUnit.orgId);
    if (!node) {
      return;
    }
    if (orgUnit.parentId && nodes.has(orgUnit.parentId)) {
      nodes.get(orgUnit.parentId)?.children?.push(node);
      return;
    }
    roots.push(node);
  });
  return roots;
}
