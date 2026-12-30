import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { Button, Typography } from 'antd';
import type { ApplicationHistoryPage } from '../../shared/api/metadataApplicationApi';

export function MetadataApplicationHistory({ history, loading, pending, canRevert, onPage, onRevert }: {
  history?: ApplicationHistoryPage; loading: boolean; pending: boolean; canRevert: boolean; onPage: (page: number) => void; onRevert: (id: string, opener: HTMLElement) => void;
}) {
  return <ResponsiveTable recordLayout={{ title: 'operation', fields: ['resources', 'appliedAt', 'reason'], actions: ['action'] }} size="small" rowKey="applicationId" dataSource={history?.items ?? []} scroll={{ x: 600 }}
    loading={loading} loadingText="正在读取应用记录"
    locale={{ emptyText: history ? '尚无正式应用记录' : '暂时无法读取应用记录' }}
    pagination={{ disabled: pending || loading, current: history?.pageNo ?? 1, pageSize: history?.pageSize ?? 10,
      total: Math.min(Number(history?.total ?? '0'), Number.MAX_SAFE_INTEGER), showSizeChanger: false, onChange: onPage }}
    columns={[
      { title: '操作', dataIndex: 'operation', render: (value: string) => value === 'APPLY' ? '正式应用' : '撤回应用' },
      { title: '资源', key: 'resources', render: (_, row) => `${row.current.items.length} 项` },
      { title: '原因', dataIndex: 'reason', ellipsis: true },
      { title: '时间', dataIndex: 'appliedAt', render: (value: string) => new Date(value).toLocaleString() },
      { title: '操作人', dataIndex: 'appliedBy', render: (value: string) => <Typography.Text>{value}</Typography.Text> },
      { title: '操作', key: 'action', render: (_, row) => row.operation === 'APPLY' && canRevert && history?.pageNo === 1 && history.items[0]?.applicationId === row.applicationId
        ? <Button size="small" disabled={pending} onClick={(event) => onRevert(row.applicationId, event.currentTarget)}>预览撤回</Button> : '—' }
    ]} />;
}
