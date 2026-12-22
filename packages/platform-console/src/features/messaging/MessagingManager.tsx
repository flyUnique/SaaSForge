import { Alert, App, Button, Form, Input, Select, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useMemo, useRef, useState } from 'react';
import type {
  MessagingCatalog, MessagingKind, MessagingResource, MessagingRevision, MessagingScope
} from '../../entities/messaging/types';
import {
  getMessagingCatalog, getMessagingConnectionCatalog, listMessaging, listMessagingRevisions, mutateMessaging
} from '../../shared/api/messagingApi';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { MessagingDetails, type MessagingOperation } from './MessagingDetails';
import { MessagingEditor } from './MessagingEditor';
import {
  messagingPermissionResource, messagingStatusLabels, sameMessagingResource
} from './messagingPresentation';

const labels = { connections: '消息集群连接', bindings: '发送目标', subscriptions: '消费订阅' };
const createLabels = { connections: '新增连接', bindings: '新增发送目标', subscriptions: '新增消费订阅' };
const statusOptions = Object.entries(messagingStatusLabels).map(([value, label]) => ({ value, label }));
type Props = { kind: MessagingKind };
type Editor = { opener?: HTMLElement; resource?: MessagingResource; revision?: MessagingRevision; catalog: MessagingCatalog };

export function MessagingManager({ kind }: Props) {
  const { sessionVersion } = useAuth();
  const canRead = usePermission([`messaging:${messagingPermissionResource[kind]}:read`]);
  if (!canRead) return <Alert type="info" message={`无权限查看${labels[kind]}`} />;
  return <MessagingDirectory key={`${sessionVersion}/${kind}`} kind={kind} />;
}

function MessagingDirectory({ kind }: Props) {
  const canWrite = usePermission([`messaging:${messagingPermissionResource[kind]}:write`]);
  const [scope, setScope] = useState<MessagingScope>('APP');
  const [keyword, setKeyword] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [status, setStatus] = useState<MessagingResource['status']>();
  const [detail, setDetail] = useState<MessagingResource>();
  const trigger = useRef<HTMLElement | null>(null);
  const [editor, setEditor] = useState<Editor>();
  const [preparing, setPreparing] = useState(false);
  const [editError, setEditError] = useState<string>();
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const { message } = App.useApp();
  const { pageQuery, setPage, onTablePageChange } = usePaginationState();
  const query = useMemo(() => ({
    ...pageQuery, keyword: submitted || undefined, status
  }), [pageQuery, submitted, status]);
  const load = useCallback((criteria: typeof query) => listMessaging(kind, scope, criteria), [kind, scope]);
  const { page, loading, error, hasResult, reload } = usePageRequest(
    true, load, query, '配置加载失败，请重试。', setPage
  );

  function resetFilters() {
    setKeyword('');
    setSubmitted('');
    setStatus(undefined);
    setPage(1);
  }

  async function edit(opener: HTMLElement, resource?: MessagingResource, revision?: MessagingRevision) {
    if (!canWrite || lock.isLocked() || preparing) return;
    const current = requests.begin('edit');
    setPreparing(true);
    setEditError(undefined);
    try {
      const [catalog, latest] = await Promise.all([
        kind === 'connections' ? getMessagingConnectionCatalog(scope) : getMessagingCatalog(scope),
        resource && !revision ? listMessagingRevisions(kind, scope, resource.id, { pageNo: 1, pageSize: 1 }) : undefined
      ]);
      if (current()) setEditor({ opener, resource, revision: revision ?? latest?.items[0], catalog });
    } catch {
      if (current()) setEditError('编辑所需目录或修订加载失败。请检查目录读取权限后重试。');
    } finally {
      if (current()) setPreparing(false);
    }
  }

  async function action(operation: MessagingOperation, revisionId?: string) {
    if (!detail) return;
    await lock.run(async () => {
      const current = requests.begin('action');
      const result = await mutateMessaging(kind, scope, detail.id, operation, {
        versionNo: detail.versionNo, ...(revisionId ? { revisionId } : {})
      });
      if (!current()) return;
      if (!sameMessagingResource(detail, result)) throw new Error('消息配置标识不一致');
      setDetail(result);
      message.success('配置已保存，实际节点状态请查看观察记录。');
      await reload();
    });
  }

  const columns: ColumnsType<MessagingResource> = [
    {
      title: '配置', key: 'resource',
      render: (_, item) => <Space direction="vertical" size={0}>
        <Typography.Text strong>{item.name}</Typography.Text>
        <Typography.Text type="secondary">{item.code}</Typography.Text>
      </Space>
    },
    { title: '类型 / 通道 / 节点组', key: 'target', render: (_, item) => item.brokerType ?? item.channelCode ?? item.workerGroup },
    {
      title: '期望状态', key: 'status',
      render: (_, item) => <Space>
        <Tag>{messagingStatusLabels[item.status]}</Tag>
        {item.defaultTarget && <Tag color="blue">默认目标</Tag>}
      </Space>
    },
    { title: '激活修订', key: 'active', render: (_, item) => item.activeRevisionId ?? '尚未激活' },
    { title: '最新修订', dataIndex: 'latestRevisionNo' },
    {
      title: '操作', key: 'actions',
      render: (_, item) => <Space wrap>
        <Button disabled={preparing || lock.pending} onClick={event => {
          trigger.current = event.currentTarget;
          setEditError(undefined);
          setDetail(item);
        }}>详情</Button>
        {canWrite && item.status !== 'ARCHIVED' &&
          <Button onClick={event => void edit(event.currentTarget, item)} disabled={preparing || lock.pending}>新增修订</Button>}
      </Space>
    }
  ];
  const filtered = Boolean(submitted || status);

  return <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
    <Space wrap>
      <Button loading={loading} onClick={() => void reload()}>刷新</Button>
      {canWrite && <Button type="primary" disabled={lock.pending} loading={preparing}
        onClick={event => void edit(event.currentTarget)}>{createLabels[kind]}</Button>}
    </Space>
    <FilterPanel label={scope === 'APP' ? '筛选条件 · 当前应用' : '筛选条件 · 全局（ADMIN）'}
      applied={{ 关键词: submitted, 状态: status && messagingStatusLabels[status] }} onClear={resetFilters}>
      <Form layout="inline" onFinish={() => { setSubmitted(keyword.trim()); setPage(1); }} style={{ rowGap: 8 }}>
        <Form.Item label="配置范围">
          <Select aria-label="配置范围" style={{ width: 150 }} value={scope}
            disabled={Boolean(editor || detail) || preparing || lock.pending}
            options={[{ value: 'APP', label: '当前应用' }, { value: 'GLOBAL', label: '全局（ADMIN）' }]}
            onChange={value => { setScope(value); setEditError(undefined); setPage(1); }} />
        </Form.Item>
        <Form.Item label="名称 / 编码">
          <Input aria-label="名称 / 编码" value={keyword} onChange={event => setKeyword(event.target.value)} allowClear />
        </Form.Item>
        <Form.Item label="期望状态">
          <Select aria-label="期望状态" style={{ width: 140 }} value={status} allowClear placeholder="全部"
            options={statusOptions} onChange={value => { setStatus(value); setPage(1); }} />
        </Form.Item>
        <Form.Item><Button htmlType="submit" type="primary">查询</Button></Form.Item>
        <Form.Item><Button onClick={resetFilters}>重置</Button></Form.Item>
      </Form>
    </FilterPanel>
    {!detail && editError && <Alert type="error" message={editError} closable onClose={() => setEditError(undefined)} />}
    {hasResult && error && <Alert type="warning" showIcon message={error} description="仍显示上次查询的结果。"
      action={<Button onClick={() => void reload()}>重试</Button>} />}
    <DataTableShell
      recordLayout={{ title: 'resource', status: 'status', fields: ['target', 'active'] }}
      ariaLabel={`${labels[kind]}列表`} columns={columns} dataSource={page.items} loading={loading}
      error={hasResult ? undefined : error} onRetry={reload}
      emptyText="当前范围尚未配置" hasActiveFilters={filtered} onClearFilters={resetFilters}
      pagination={{ ...pageQuery, total: page.total, onChange: onTablePageChange }}
    />
    {detail && <MessagingDetails key={detail.id} kind={kind} scope={scope} resource={detail}
      pending={lock.pending || preparing} onReload={setDetail} returnFocusTo={() => trigger.current}
      onClose={() => {
        if (lock.isLocked() || preparing) return;
        setDetail(undefined);
        setEditError(undefined);
      }}
      editError={editError} onAction={action} onEdit={(revision, opener) => void edit(opener, detail, revision)} />}
    {canWrite && editor && <MessagingEditor kind={kind} scope={scope} {...editor}
      onClose={() => setEditor(undefined)} onSaved={() => {
        setEditor(undefined);
        setDetail(undefined);
        message.success('草稿修订已保存，请检查后显式激活。');
        void reload();
      }} />}
  </Space>;
}
