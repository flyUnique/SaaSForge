import { CopyableText } from '../../shared/design/CopyableText';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useMemo } from 'react';
import type {
  MessagingAction, MessagingKind, MessagingObservation, MessagingResource, MessagingRevision, MessagingScope
} from '../../entities/messaging/types';
import {
  getMessagingObservations, listMessagingActions, listMessagingRevisions
} from '../../shared/api/messagingApi';
import type { PageQuery, PageResult } from '../../shared/api/pageTypes';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type { RecordLayout } from '../../shared/ui/DataTableShell/RecordLayout';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { formatDateTime } from '../../shared/utils/dateTime';
import { usePermission } from '../permissions/usePermission';
import { messagingPermissionResource } from './messagingPresentation';

type HistoryTableProps<T extends object> = {
  label: string;
  load: (query: PageQuery) => Promise<PageResult<T>>;
  columns: ColumnsType<T>;
  recordLayout: RecordLayout;
};

function HistoryTable<T extends object>({ label, load, columns, recordLayout }: HistoryTableProps<T>) {
  const { pageQuery, setPage, onTablePageChange } = usePaginationState();
  const { loading, page, error, reload } = usePageRequest(true, load, pageQuery, `${label}加载失败，请重试。`, setPage);
  if (error) {
    return <Alert type="error" message={error} action={<Button onClick={() => void reload()}>重试</Button>} />;
  }
  return (
    <ResponsiveTable<T> rowKey="id" size="small" columns={columns} recordLayout={recordLayout}
      loading={loading} dataSource={page.items} scroll={{ x: 'max-content' }}
      locale={{ emptyText: loading ? <span role="status">正在加载…</span> : `暂无${label}` }}
      pagination={{
        current: pageQuery.pageNo, pageSize: pageQuery.pageSize, total: page.total,
        showSizeChanger: false, hideOnSinglePage: true, onChange: onTablePageChange
      }}
    />
  );
}

function RevisionSummary({ revision }: { revision: MessagingRevision }) {
  const { settings, destination, workerGroup, consumerSettings, credentialConfigured, physicalGroup, physicalQueue } = revision;
  const physicalName = physicalGroup || physicalQueue;
  const address = settings
    ? `${settings.brokerType} · ${settings.endpoints.join(', ')}`
    : destination
      ? destination.topic ?? `${destination.exchange} / ${destination.routingKey}`
      : `${workerGroup} · ${consumerSettings?.consumerCode}`;
  return (
    <Space direction="vertical" size={0}>
      <Typography.Text>{address}</Typography.Text>
      {credentialConfigured !== undefined && (
        <Typography.Text type="secondary">凭据：{credentialConfigured ? '已配置' : '未配置'}</Typography.Text>
      )}
      {physicalName && (
        <CopyableText style={{ maxWidth: 320, overflowWrap: 'anywhere' }}
          label={physicalGroup ? '物理 Group' : '物理 Queue'} value={physicalName}>
          物理 Group / Queue：{physicalName}
        </CopyableText>
      )}
    </Space>
  );
}

const observationColumns: ColumnsType<MessagingObservation> = [
  { title: '节点', dataIndex: 'nodeRef' },
  { title: '启动标识', dataIndex: 'bootRef' },
  { title: '执行节点组', dataIndex: 'workerGroup' },
  { title: '实际状态', dataIndex: 'effectiveStatus' },
  { title: '观察修订', dataIndex: 'revisionId' },
  { title: '心跳', dataIndex: 'heartbeatAt', render: formatDateTime },
  { title: '错误码', dataIndex: 'errorCode', render: value => value ?? '—' }
];

const actionColumns: ColumnsType<MessagingAction> = [
  { title: '动作', dataIndex: 'action' },
  { title: '操作主体', dataIndex: 'actorId' },
  { title: '发生时间', dataIndex: 'occurredAt', render: formatDateTime }
];

type Props = {
  kind: MessagingKind;
  scope: MessagingScope;
  resource: MessagingResource;
  refresh: number;
  busy: boolean;
  probing: boolean;
  onTest: (revision: MessagingRevision) => void;
  onEdit: (revision: MessagingRevision, opener: HTMLElement) => void;
  onActivate: (revisionId: string) => Promise<void>;
};

export function MessagingHistory({ kind, scope, resource, refresh, busy, probing, onEdit, onTest, onActivate }: Props) {
  const singular = messagingPermissionResource[kind];
  const canActivate = usePermission([`messaging:${singular}:activate`]);
  const canWrite = usePermission([`messaging:${singular}:write`]);
  const canTest = usePermission(['messaging:connection:test']);
  // Tabs mount on first visit. Page changes stay local. A new version or an explicit refresh invalidates visited tabs.
  const source = useMemo(() => ({
    kind, scope, id: resource.id, version: resource.versionNo, refresh
  }), [kind, scope, resource.id, resource.versionNo, refresh]);
  const loaders = useMemo(() => ({
    revisions: (query: PageQuery) => listMessagingRevisions(source.kind, source.scope, source.id, query),
    actions: (query: PageQuery) => listMessagingActions(source.kind, source.scope, source.id, query),
    nodes: (query: PageQuery) => getMessagingObservations(source.scope, source.id, query)
  }), [source]);
  const active = resource.status === 'ACTIVE';
  const revisions: ColumnsType<MessagingRevision> = [
    {
      title: '修订', key: 'revision',
      render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Typography.Text>修订 {row.revisionNo}</Typography.Text>
          {row.id === resource.activeRevisionId && <Tag color="blue">{active ? '当前激活' : '保留修订'}</Tag>}
        </Space>
      )
    },
    { title: '内容', key: 'content', render: (_, row) => <RevisionSummary revision={row} /> },
    { title: '创建时间', dataIndex: 'createdAt', render: formatDateTime },
    {
      title: '操作', key: 'actions',
      hidden: resource.status === 'ARCHIVED' || !(canWrite || canActivate || (kind === 'connections' && canTest)),
      render: (_, row) => (
        <Space wrap>
          {canWrite && <Button onClick={event => onEdit(row, event.currentTarget)} disabled={busy}>以此新增修订</Button>}
          {canActivate && (!active || row.id !== resource.activeRevisionId) && (
            <ActionPopconfirm title={`激活修订 ${row.revisionNo}？`} okText="激活" cancelText="取消"
              onConfirm={() => onActivate(row.id)}>
              <Button disabled={busy}>激活</Button>
            </ActionPopconfirm>
          )}
          {kind === 'connections' && canTest && (
            <Button disabled={busy || probing} onClick={() => onTest(row)}>测试连接</Button>
          )}
        </Space>
      )
    }
  ];

  return <ConsoleTabs tabListLabel="消息详情" items={[
    {
      key: 'revisions', label: '不可变修订',
      children: <HistoryTable label="修订记录" columns={revisions} recordLayout={{ title: 'revision' }}
        load={loaders.revisions} />
    },
    ...(kind === 'subscriptions' ? [{
      key: 'nodes', label: '节点观察',
      children: (
        <Space direction="vertical" style={{ width: '100%' }}>
          <Alert type="info" message="节点期望与实际观察分别保存。超过 60 秒未心跳显示 STALE，无观察记录不能判为消费成功。" />
          <HistoryTable label="节点观察记录" columns={observationColumns} load={loaders.nodes}
            recordLayout={{ title: 'nodeRef', status: 'effectiveStatus', fields: ['workerGroup', 'revisionId', 'heartbeatAt', 'errorCode'] }} />
        </Space>
      )
    }] : []),
    {
      key: 'actions', label: '动作历史',
      children: <HistoryTable label="动作历史" columns={actionColumns} load={loaders.actions}
        recordLayout={{ title: 'action', showTitleLabel: true }} />
    }
  ]} />;
}
