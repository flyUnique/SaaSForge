import { Alert, Button, Checkbox, Input, Modal, Space, Tag, Typography } from 'antd';
import { useCallback, useEffect, useId, useState } from 'react';

import { usePermission } from '../permissions/usePermission';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import {
  bindManagedTenantUsers, searchManagedTenantUserCandidates, unbindManagedTenantUser,
  type IamManagedTenant, type IamManagedTenantUserCandidate
} from '../../shared/api/iamApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { ConfirmationError, useConfirmAction } from '../../shared/design/useFeedback';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { focusOverlayButtonOnMouseDown, restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { formatDateTime } from '../../shared/utils/dateTime';
import '../../shared/design/DirectorySearch.css';
import { useBindingFocus } from './useBindingFocus';
import { TenantBatchActions } from './TenantBatchActions';
import { tenantErrorMessage, unbindProgress } from './tenantPresentation';

type Member = IamManagedTenantUserCandidate;

export function TenantMemberDrawer({ tenant, protectedUserId, onMembershipChange, onClose, returnFocusTo }: {
  onMembershipChange: (userIds: string[]) => void;
  tenant: IamManagedTenant; protectedUserId?: string; onClose: () => void; returnFocusTo: DrawerFocusReturnTarget;
}) {
  const { message, feedbackError, clearError } = usePageFeedback();
  const confirm = useConfirmAction();
  const group = useId();
  const memberId = (user: Member) => `${group}-member-${user.userId}`;
  const [binding, setBinding] = useState<Member>();
  const [bindFailure, setBindFailure] = useState<string>();
  const requests = useRequestEpoch();
  const submission = useSubmissionLock();
  const canChange = usePermission(['iam:tenant:bind-user']);
  const { hasRouter } = useDraftNavigationGuard(false, undefined, { pending: submission.pending });
  const { pageQuery, setPage, onTablePageChange } = usePaginationState();
  const [page, setResult] = useState<PageResult<Member>>();
  const [error, setError] = useState<string>();
  const [keyword, setKeyword] = useState('');
  const [input, setInput] = useState('');
  const [selection, setSelection] = useState<string[]>([]);
  const loading = !page && !error;
  const pending = submission.pending;
  const captureBind = useBindingFocus(pending);
  const protectedMember = (user: Member) => user.bound && user.userId === protectedUserId;

  const load = useCallback(async () => {
    const current = requests.begin('members');
    setSelection([]);
    setResult(undefined);
    setError(undefined);
    try {
      const result = await searchManagedTenantUserCandidates(tenant.tenantId, { ...pageQuery, keyword: keyword || undefined });
      if (current()) setResult(result);
    } catch (failure) {
      if (current()) setError(tenantErrorMessage(failure, '成员加载失败，请重试。'));
    }
  }, [requests, tenant.tenantId, pageQuery, keyword]);

  useEffect(() => { void load(); }, [load]);

  function search(value: string) {
    if (submission.isLocked()) return;
    clearError();
    setSelection([]);
    setKeyword(value.trim());
    setPage(1);
  }

  const items = page?.items ?? [];
  const selected = items.filter(user => selection.includes(user.userId) && !protectedMember(user));
  const bound = selected.filter(user => user.bound);
  const unbound = selected.filter(user => !user.bound);

  function bind(users: Member[], grantSuperAdmin = false) {
    return submission.run(async () => {
      if (!canChange || !users.length || users.some(user => !items.includes(user) || user.bound)) return;
      if (grantSuperAdmin && (users.length !== 1 || users[0] !== binding)) return;
      const current = requests.begin('change');
      clearError();
      let confirmed = false;
      try {
        await bindManagedTenantUsers(tenant.tenantId, users.map(user => user.userId), { grantSuperAdmin });
        if (!current()) return;
        confirmed = true;
        onMembershipChange(users.map(user => user.userId));
        message.success(`已绑定 ${users.length} 名用户`);
      } catch (error) {
        if (!current()) return;
        const reason = tenantErrorMessage(error, '未能确认绑定结果，请返回成员列表核对。');
        if (binding) setBindFailure(reason);
        else message.error(reason);
      } finally {
        if (current()) await load();
        if (confirmed && current()) setBinding(undefined);
      }
    });
  }

  function confirmUnbind(users: Member[], title: string) {
    if (!canChange || !users.length || users.some(user => !items.includes(user) || !user.bound || protectedMember(user))) return;
    let completed = 0;
    const describe = (error: unknown) => unbindProgress(error, users[completed].displayName, completed, users.length);
    void confirm({
      title, content: `解绑后将无法进入租户“${tenant.tenantName}”。`,
      danger: true, okText: '确认解绑',
      // Requests run one by one. Reconcile the list before any new decision, never replay a prefix.
      canRetry: () => false,
      getErrorMessage: describe,
      returnFocusTo: () => document.getElementById(memberId(users[completed] ?? users[0])),
      onConfirm: () => submission.run(async () => {
        const current = requests.begin('change');
        clearError();
        try {
          for (const user of users) {
            if (!current()) return;
            await unbindManagedTenantUser(tenant.tenantId, user.userId);
            completed++;
            if (current()) onMembershipChange([user.userId]);
          }
          if (current()) message.success(`已解绑 ${completed} 名用户`);
        } catch (error) {
          if (!current()) return;
          message.error(describe(error));
          throw error;
        } finally {
          if (current()) await load();
        }
      })
    });
  }

  return <DetailDrawer open title={`${tenant.tenantName} · 成员`} returnFocusTo={returnFocusTo}
    width={736} closable={!pending} onClose={() => { if (!submission.isLocked()) onClose(); }}>
    {hasRouter && <DraftRouteGuard blocked={false} pending={pending} />}
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Space wrap className="directory-search">
        <Input.Search aria-label="账号或姓名" allowClear placeholder="账号或姓名" disabled={pending}
          enterButton="查询" value={input} onSearch={search}
          onChange={event => { setInput(event.target.value); setSelection([]); }} />
        <Button disabled={pending} onClick={() => { setInput(''); search(''); }}>重置</Button>
      </Space>
      {feedbackError}
      {error ? <Alert showIcon type="error" message={error} action={<Button onClick={() => void load()}>重试</Button>} /> : <>
        {canChange && (
          <TenantBatchActions status={`本页已选 ${selected.length} 人`} pending={pending}
              bound={bound.length} unbound={unbound.length} onClear={() => {
                if (selected.length) restoreOverlayFocus(() => document.getElementById(memberId(selected[0])));
                setSelection([]);
              }}
              onBind={() => {
                captureBind(() => document.getElementById(memberId(unbound[0])));
                void bind(unbound);
              }}
              onUnbind={() => confirmUnbind(bound, `确认解绑这 ${bound.length} 名用户？`)} />
        )}
        <ResponsiveTable<Member> rowKey="userId" size="small" loading={loading} dataSource={items}
          recordLayout={{ title: 'displayName', status: 'bound', fields: ['username', 'userType'] }}
          locale={{ emptyText: loading ? <span role="status">正在加载成员…</span> : keyword ? '没有符合条件的成员' : '暂无成员' }}
          pagination={page && { current: page.pageNo, pageSize: page.pageSize, total: page.total, showSizeChanger: true,
            showTotal: total => `共 ${total} 人`, disabled: pending, onChange: onTablePageChange }}
          rowSelection={canChange ? {
            selectedRowKeys: selection,
            onChange: keys => setSelection(keys.map(String)),
            getCheckboxProps: user => ({ id: memberId(user), 'aria-label': `选择 ${user.displayName}（${user.username}）`, disabled: pending || protectedMember(user) })
          } : undefined}
          columns={[
            { title: '账号', dataIndex: 'username' },
            { title: '姓名', dataIndex: 'displayName' },
            { title: '用户类型', dataIndex: 'userType', render: value => value === 'INTERNAL' ? '内部用户' : '外部用户' },
            { title: '状态', dataIndex: 'bound', render: value => <Tag color={value ? 'green' : 'default'}>{value ? '已绑定' : '未绑定'}</Tag> },
            { title: '绑定时间', dataIndex: 'boundAt', render: formatDateTime },
            { title: '操作', key: 'actions', hidden: !canChange, render: (_, user) => canChange && (
                protectedMember(user) ? <Button danger disabled size="small" title="不能解绑当前租户的当前登录用户">解绑</Button>
                  // A fast refresh can replace the action without unmounting the row. Never restore focus to its opposite.
                  : user.bound ? <Button key="unbind" danger disabled={pending} size="small"
                      onMouseDown={focusOverlayButtonOnMouseDown}
                      onClick={() => confirmUnbind([user], `解绑 ${user.displayName}（${user.username}）？`)}>
                      解绑
                    </Button>
                    : <Button key="bind" size="small" disabled={pending}
                        onMouseDown={focusOverlayButtonOnMouseDown} onClick={() => setBinding(user)}>绑定</Button>
            ) }
          ]} />
      </>}
    </Space>
    {binding && canChange && (
      <BindUserConfirm user={binding} tenantName={tenant.tenantName} pending={pending}
        error={bindFailure} returnFocusTo={() => document.getElementById(memberId(binding))}
        onCancel={() => {
          if (submission.isLocked()) return;
          setBinding(undefined);
          setBindFailure(undefined);
        }}
        onBind={grant => bind([binding], grant)}
      />
    )}
  </DetailDrawer>;
}

function BindUserConfirm({ user, tenantName, pending, error, onCancel, onBind, returnFocusTo }: {
  returnFocusTo: DrawerFocusReturnTarget;
  error?: string;
  user: Member;
  tenantName: string;
  pending: boolean;
  onCancel: () => void;
  onBind: (grantSuperAdmin: boolean) => Promise<void>;
}) {
  useOverlayFocusRestore(true, undefined, returnFocusTo);
  const [grant, setGrant] = useState(false);
  return <Modal open title={`绑定 ${user.displayName}（${user.username}）？`} width={420} transitionName=""
    okText={grant ? '绑定并授权' : '确认绑定'} cancelText={error ? '返回成员列表' : '取消'} confirmLoading={pending}
    cancelButtonProps={{ disabled: pending }} okButtonProps={{ danger: grant, disabled: Boolean(error) }}
    maskClosable={!pending} closable={!pending} keyboard={!pending}
    onCancel={onCancel} onOk={() => { if (!error) void onBind(grant); }}>
    <Typography.Paragraph>目标租户为“{tenantName}”。</Typography.Paragraph>
    <Checkbox checked={grant} disabled={pending || Boolean(error)} onChange={event => setGrant(event.target.checked)}>
      同时授予超级管理员
    </Checkbox>
    {error && <div style={{ marginTop: 12 }}>
      {pending ? <span role="status">绑定结果待核对，正在刷新成员列表…</span> : <ConfirmationError message={error} />}
    </div>}
    {grant && !error && <Alert type="warning" showIcon style={{ marginTop: 12 }}
      message={`${user.displayName} 将获得该租户的超级管理员权限。`} />}
  </Modal>;
}
