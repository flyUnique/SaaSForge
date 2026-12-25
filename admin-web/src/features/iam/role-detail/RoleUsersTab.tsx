import { renderIamStatus } from '../IamPresentation';
import { ActionPopconfirm, ResponsiveTable } from '@saasforge/platform-console';
import { useEditorInteraction, useSubmissionLock } from '@saasforge/platform-console';
import { usePageFeedback } from '@saasforge/platform-console';

import { Alert, Button, Card, Checkbox, Empty, Input, Modal, Pagination, Space } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';

import type { IamRoleUser } from '../../../shared/api/iamApi';
import {
  addRoleUsers,
  listAssignableRoleUsers,
  listRoleUsers,
  removeRoleUser
} from '../../../shared/api/iamApi';
import type { PageResult } from '../../../shared/api/pageTypes';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';

type RoleUsersTabProps = {
  roleId: string;
  canGrantRole: boolean;
};

const emptyRoleUserPage: PageResult<IamRoleUser> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

function userLabel(user: IamRoleUser) {
  return user.displayName ?? user.username ?? user.userId;
}

function recipientLabel(user: IamRoleUser) {
  return [...new Set([user.displayName, user.username ?? `用户 ${user.userId}`, user.primaryOrganizationName].filter(Boolean))].join(' · ');
}

export function RoleUsersTab(props: RoleUsersTabProps) { return <RoleUsersContent key={props.roleId} {...props} />; }

function RoleUsersContent({ roleId, canGrantRole }: RoleUsersTabProps) {
  const removeUserLock = useSubmissionLock();
  const refreshButton = useRef<HTMLButtonElement>(null);
  const { message, feedbackError } = usePageFeedback();
  const [assignedPage, setAssignedPage] = useState<PageResult<IamRoleUser>>(emptyRoleUserPage);
  const [assignedKeyword, setAssignedKeyword] = useState('');
  const [assignedLoading, setAssignedLoading] = useState(false);
  const [assignedError, setAssignedError] = useState(false);
  const [modalOpen, setModalOpen] = useState(false);
  const [assignablePage, setAssignablePage] = useState<PageResult<IamRoleUser>>(emptyRoleUserPage);
  const [assignableKeyword, setAssignableKeyword] = useState('');
  const [assignableSearchValue, setAssignableSearchValue] = useState('');
  const [assignableLoading, setAssignableLoading] = useState(false);
  const [assignableError, setAssignableError] = useState(false);
  const [selectedUsers, setSelectedUsers] = useState(() => new Map<string, IamRoleUser>());
  const addInteraction = useEditorInteraction({ open: modalOpen, identity: canGrantRole, onClose: closeAddModal });
  const [removingUserId, setRemovingUserId] = useState<string>();
  const [mutationError, setMutationError] = useState<string>();
  const assignedPagination = usePaginationState();
  const assignablePagination = usePaginationState();
  const assignedRequestVersion = useRef(0);
  const assignableRequestVersion = useRef(0);

  const assignedQuery = useMemo(
    () => assignedKeyword
      ? { ...assignedPagination.pageQuery, keyword: assignedKeyword }
      : assignedPagination.pageQuery,
    [assignedKeyword, assignedPagination.pageQuery]
  );
  const assignableQuery = useMemo(
    () => assignableKeyword
      ? { ...assignablePagination.pageQuery, keyword: assignableKeyword }
      : assignablePagination.pageQuery,
    [assignableKeyword, assignablePagination.pageQuery]
  );

  const loadAssignedUsers = useCallback(async () => {
    const currentRequestVersion = ++assignedRequestVersion.current;
    setAssignedLoading(true);
    setAssignedError(false);
    try {
      const nextPage = await listRoleUsers(roleId, assignedQuery);
      if (currentRequestVersion === assignedRequestVersion.current) {
        setAssignedPage(nextPage);
      }
    } catch {
      if (currentRequestVersion === assignedRequestVersion.current) {
        setAssignedError(true);
        message.error('角色用户加载失败');
      }
    } finally {
      if (currentRequestVersion === assignedRequestVersion.current) {
        setAssignedLoading(false);
      }
    }
  }, [message, assignedQuery, roleId]);

  const loadAssignableUsers = useCallback(async () => {
    const currentRequestVersion = ++assignableRequestVersion.current;
    setAssignableLoading(true);
    setAssignableError(false);
    try {
      const nextPage = await listAssignableRoleUsers(roleId, assignableQuery);
      if (currentRequestVersion === assignableRequestVersion.current) {
        setAssignablePage(nextPage);
      }
    } catch {
      if (currentRequestVersion === assignableRequestVersion.current) {
        setAssignableError(true);
        message.error('可添加用户加载失败');
      }
    } finally {
      if (currentRequestVersion === assignableRequestVersion.current) {
        setAssignableLoading(false);
      }
    }
  }, [message, assignableQuery, roleId]);

  useEffect(() => {
    void loadAssignedUsers();
    return () => {
      assignedRequestVersion.current += 1;
    };
  }, [loadAssignedUsers]);

  useEffect(() => {
    if (modalOpen) {
      void loadAssignableUsers();
      return () => {
        assignableRequestVersion.current += 1;
      };
    }
  }, [loadAssignableUsers, modalOpen]);

  const assignedUserIds = useMemo(
    () => new Set(assignedPage.items.map((user) => user.userId)),
    [assignedPage.items]
  );

  function searchAssignedUsers(value: string) {
    assignedPagination.setPage(1);
    setAssignedKeyword(value.trim());
  }

  function searchAssignableUsers(value: string) {
    assignablePagination.setPage(1);
    setAssignableKeyword(value.trim());
    setAssignableSearchValue(value.trim());
  }

  function selectUser(user: IamRoleUser, checked: boolean) {
    addInteraction.markDirty();
    setSelectedUsers(current => {
      const next = new Map(current);
      if (checked) next.set(user.userId, user);
      else next.delete(user.userId);
      return next;
    });
  }

  function openAddModal() {
    if (addInteraction.isLocked()) return;
    assignableRequestVersion.current += 1;
    setMutationError(undefined);
    setAssignableError(false);
    setAssignableLoading(false);
    setAssignablePage(emptyRoleUserPage);
    setSelectedUsers(new Map());
    setAssignableKeyword('');
    setAssignableSearchValue('');
    assignablePagination.setPage(1);
    setModalOpen(true);
  }

  function closeAddModal() {
    assignableRequestVersion.current += 1;
    setModalOpen(false);
    setAssignableLoading(false);
    setAssignableError(false);
    setAssignablePage(emptyRoleUserPage);
    setAssignableKeyword('');
    setAssignableSearchValue('');
    setSelectedUsers(new Map());
    assignablePagination.setPage(1);
  }

  async function addSelectedUsers() {
    return addInteraction.submit(async (isCurrent) => {
    if (!canGrantRole || selectedUsers.size === 0) {
      return;
    }
    setMutationError(undefined);
    try {
      await addRoleUsers(roleId, [...selectedUsers.keys()]);
      if (!isCurrent()) return;
      closeAddModal();
      message.success('角色用户已添加');
      await loadAssignedUsers();
    } catch {
      if (isCurrent()) setMutationError('添加角色用户失败，请重试。');
    }

    });
  }

  async function removeUser(user: IamRoleUser) {
    return removeUserLock.run(async () => {
    if (!canGrantRole) {
      return;
    }
    setRemovingUserId(user.userId);
    setMutationError(undefined);
    try {
      await removeRoleUser(roleId, user.userId);
      message.success('角色用户已移除');
      await loadAssignedUsers();
    } catch {
      setMutationError('移除角色用户失败，请重试。');
    } finally {
      setRemovingUserId(undefined);
    }

    });
  }

  const columns: ColumnsType<IamRoleUser> = [
    { title: '账号', dataIndex: 'username', render: (value: string | undefined) => value ?? '-' },
    { title: '姓名', dataIndex: 'displayName', render: (value: string | undefined) => value ?? '-' },
    { title: '所属组织', dataIndex: 'primaryOrganizationName', render: (value: string | undefined) => value ?? '-' },
    {
      title: '状态',
      dataIndex: 'status',
      render: renderIamStatus
    },
    {
      title: '操作',
      key: 'actions',
      render: (_, user) => (
        <ActionPopconfirm
          title={`确认从该角色移除 ${userLabel(user)}？`}
          disabled={!canGrantRole}
          okButtonProps={{ disabled: !canGrantRole }}
          returnFocusTo={() => refreshButton.current}
          onConfirm={() => removeUser(user)}
        >
          <Button
            danger
            type="link"
            disabled={!canGrantRole}
            loading={removingUserId === user.userId}
            aria-label={`移除 ${userLabel(user)}`}
          >
            移除
          </Button>
        </ActionPopconfirm>
      )
    }
  ];

  return <>{feedbackError}{(
    <>
      <Card
        title="当前角色用户"
        extra={(
          <Space>
            <Input.Search aria-label="搜索用户名或姓名"
              allowClear
              placeholder="搜索用户名或姓名"
              onSearch={searchAssignedUsers}
            />
            <Button ref={refreshButton} onClick={() => void loadAssignedUsers()}>刷新</Button>
            <Button type="primary" disabled={!canGrantRole} onClick={openAddModal}>添加用户</Button>
          </Space>
        )}
      >
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          {assignedError && <Alert type="error" showIcon message="角色用户加载失败，请重试。" />}
          {mutationError && !modalOpen && <Alert type="error" showIcon message={mutationError} />}
          <ResponsiveTable
            recordLayout={{ title: 'displayName', status: 'status' }}
            size="small"
            rowKey="userId"
            columns={columns}
            dataSource={assignedPage.items}
            loading={assignedLoading}
            locale={{ emptyText: <Empty description="当前角色暂无用户" /> }}
            pagination={{
              current: assignedPage.pageNo,
              pageSize: assignedPage.pageSize,
              total: assignedPage.total,
              showSizeChanger: true,
              showTotal: (total) => `共 ${total} 名用户`,
              onChange: assignedPagination.onTablePageChange
            }}
          />
        </Space>
      </Card>
      <Modal
        title="添加角色用户"
        open={modalOpen}
        confirmLoading={addInteraction.pending}
        keyboard={!addInteraction.pending} closable={!addInteraction.pending} maskClosable={!addInteraction.pending}
        cancelButtonProps={{ disabled: addInteraction.pending }}
        okText="确认授权"
        okButtonProps={{ disabled: !canGrantRole || selectedUsers.size === 0 }}
        onOk={() => void addSelectedUsers()}
        onCancel={() => void addInteraction.close()}
      >
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          {assignableError && <Alert type="error" showIcon message="可添加用户加载失败，请重试。"
            action={<Button onClick={() => void loadAssignableUsers()} disabled={addInteraction.pending}>重试</Button>} />}
          {mutationError && <Alert type="error" showIcon message={mutationError} />}
          <Input.Search disabled={addInteraction.pending} aria-label="搜索可添加用户"
            allowClear
            placeholder="搜索可添加用户"
            value={assignableSearchValue}
            onChange={(event) => setAssignableSearchValue(event.target.value)}
            onSearch={searchAssignableUsers}
          />
          {assignableLoading && <span role="status">正在查找可添加用户…</span>}
          {!assignableLoading && !assignableError && (
            assignablePage.items.length ? <Space direction="vertical">
              {assignablePage.items.map(user => <Checkbox key={user.userId} checked={selectedUsers.has(user.userId)}
                disabled={addInteraction.pending || !canGrantRole || assignedUserIds.has(user.userId)}
                onChange={event => selectUser(user, event.target.checked)}>{recipientLabel(user)}</Checkbox>)}
            </Space> : <Empty description={assignableKeyword ? '没有匹配的用户' : '暂无可添加用户'} />
          )}
          <Pagination
            current={assignablePage.pageNo}
            pageSize={assignablePage.pageSize}
            total={assignablePage.total}
            showSizeChanger
            disabled={addInteraction.pending || assignableLoading}
            onChange={assignablePagination.onTablePageChange}
          />
          {selectedUsers.size > 0 && <>
            <strong>待授权用户（{selectedUsers.size}）</strong>
            <ul aria-label="待授权用户" style={{ marginBlock: 0, maxHeight: 160, overflowY: 'auto' }}>
              {[...selectedUsers.values()].map(user => <li key={user.userId}>
                {recipientLabel(user)}
                <Button type="link" size="small" aria-label={`取消选择 ${recipientLabel(user)}`}
                  disabled={addInteraction.pending} onClick={() => selectUser(user, false)}>取消选择</Button>
              </li>)}
            </ul>
          </>}
        </Space>
      </Modal>
    </>
  )}</>;
}
