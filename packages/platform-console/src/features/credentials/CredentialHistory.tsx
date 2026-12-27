import { Button, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useId } from 'react';
import { Link } from 'react-router-dom';
import type { CredentialBindingSummary } from '../../entities/credential/types';
import { CREDENTIAL_WORKSPACE_PATH } from '../../menu';
import { getPlatformRoutePermission } from '../../routePermissions';
import { installationListPath, releaseTargetSectionId } from '../metadata-release/installationListNavigation';
import { usePermissionRequirement } from '../permissions/usePermission';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { formatDateTime } from '../../shared/utils/dateTime';

type Event = Record<string, unknown>;

const versions: ColumnsType<Event> = [
  { title: '材料版本', dataIndex: 'materialVersion' },
  { title: '类型', dataIndex: 'kind' },
  { title: '保存时间', dataIndex: 'createdAt', render: formatDateTime },
  { title: '到期时间', dataIndex: 'expiresAt', render: formatDateTime }
];

const actions: ColumnsType<Event> = [
  { title: '动作', dataIndex: 'type' },
  { title: '时间', dataIndex: 'occurredAt', render: formatDateTime },
  { title: '材料版本', dataIndex: 'toMaterialVersion' }
];

export function CredentialHistory({ events, type }: { events: Event[]; type: 'versions' | 'actions' }) {
  const isVersion = type === 'versions';
  return (
    <ResponsiveTable size="small" rowKey={row => String(row.id)} dataSource={events}
      columns={isVersion ? versions : actions} pagination={{ pageSize: 10, hideOnSinglePage: true }}
      recordLayout={{ title: isVersion ? 'materialVersion' : 'type', showTitleLabel: true }}
      locale={{ emptyText: isVersion ? '暂无版本记录' : '暂无动作历史' }} />
  );
}

function ReleaseTargetLink({ code }: { code: string }) {
  const allowed = usePermissionRequirement(getPlatformRoutePermission(installationListPath));
  const name = `发布目标 · ${code}`;
  return allowed ? <Link to={`${installationListPath}#${releaseTargetSectionId}`}>{name}</Link> : <span>{name}</span>;
}

function resourceLink(row: CredentialBindingSummary) {
  if (row.consumer.type === 'EXTERNAL_SITE_ACCOUNT') {
    const search = new URLSearchParams({ tab: 'site', accountId: row.consumer.id }).toString();
    return <Link to={{ pathname: CREDENTIAL_WORKSPACE_PATH, search }}>外部站点账号 · {row.consumer.id}</Link>;
  }
  if (row.consumer.type === 'METADATA_RELEASE_TARGET') {
    return row.resource?.code ? <ReleaseTargetLink code={row.resource.code} /> : '发布目标（无可用引用）';
  }
  return `${row.consumer.type} · ${row.consumer.id}`;
}

type BindingProps = {
  rows: CredentialBindingSummary[];
  onUnbind?: (row: CredentialBindingSummary, returnFocusTo: () => HTMLElement | null) => void;
  pending: boolean;
};

export function CredentialBindings({ rows, onUnbind, pending }: BindingProps) {
  const prefix = useId();
  const statusId = (id: string) => `${prefix}-status-${id}`;
  const canUnbind = (row: CredentialBindingSummary) =>
    row.consumer.type === 'OAUTH_CLIENT_REGISTRATION' && row.status === 'ACTIVE';
  return (
    <ResponsiveTable<CredentialBindingSummary>
      size="small" rowKey="id" dataSource={rows}
      recordLayout={{ title: 'resource', status: 'status' }}
      pagination={{ pageSize: 10, hideOnSinglePage: true }}
      locale={{ emptyText: '暂无可查看的资源绑定' }}
      columns={[
        { title: '资源', key: 'resource', render: (_, row) => resourceLink(row) },
        { title: '用途', dataIndex: 'purpose' },
        { title: '目标', key: 'target', render: (_, row) => row.targetOrigin ?? row.targetKind ?? '—' },
        { title: '状态', dataIndex: 'status', render: (value: string, row) =>
          value === 'ACTIVE' ? <Tag color="success">已绑定</Tag>
            : value === 'UNBOUND' ? <span id={statusId(row.id)} tabIndex={-1}>已解绑</span> : value },
        { title: '操作', key: 'actions', hidden: !onUnbind || !rows.some(canUnbind),
          render: (_, row) => onUnbind && canUnbind(row)
            ? <Button danger disabled={pending} onClick={() => onUnbind(row, () => document.getElementById(statusId(row.id)))}>解除绑定</Button> : null }
      ]}
    />
  );
}
