import { CopyableText } from '../../../shared/design/CopyableText';
import { Button, Descriptions, Empty, Form, Select, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useState } from 'react';

import type { ReportSnapshotListItem } from '../../../entities/reporting/snapshotTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import type { ReportSnapshotListQuery } from '../../../shared/api/reportingApi';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { ReportSelect, useReportCatalog, useVersionCatalog, VersionSelect, type ReportLoader, type VersionLoader } from './ReportCatalog';
import { ReportFilters, ReportRow, ReportTable, RowActions } from './ReportListLayout';
import { TimeRangeFilter } from './TimeRangeFilter';
import { exportStatusLabels, reportLabel, versionLabel } from './reportPresentation';
import { useReportList, type ReportListControls } from './useReportList';

type SnapshotFilters = Omit<ReportSnapshotListQuery, 'pageNo' | 'pageSize'>;
type Props = ReportListControls<ReportSnapshotListQuery> & {
  loadSnapshots: (query: ReportSnapshotListQuery) => Promise<PageResult<ReportSnapshotListItem>>;
  loadReportOptions?: ReportLoader;
  loadVersionOptions?: VersionLoader;
  onViewResult?: (snapshot: ReportSnapshotListItem) => void;
};

export function ReportSnapshotList({ loadSnapshots, loadReportOptions, loadVersionOptions, onViewResult, ...controls }: Props) {
  const { table, query, reload, apply } = useReportList(loadSnapshots, '快照记录', controls);
  const { reportDefinitionId, reportVersionId, shared, exportStatus, createdFrom, createdTo } = query;
  const [draft, setDraft] = useState<SnapshotFilters>({ reportDefinitionId, reportVersionId, shared, exportStatus, createdFrom, createdTo });
  const [detail, setDetail] = useState<ReportSnapshotListItem>();
  useEffect(() => {
    setDraft({ reportDefinitionId, reportVersionId, shared, exportStatus, createdFrom, createdTo });
  }, [reportDefinitionId, reportVersionId, shared, exportStatus, createdFrom, createdTo]);
  const reports = useReportCatalog(loadReportOptions);
  const versions = useVersionCatalog(loadVersionOptions, draft.reportDefinitionId);
  const active = !!(reportDefinitionId || reportVersionId || shared !== undefined || exportStatus || createdFrom || createdTo);

  function reset() {
    setDraft({});
    apply({});
  }

  function actions(item: ReportSnapshotListItem) {
    return <RowActions>
      {onViewResult && <Button type="link" size="small" onClick={() => onViewResult(item)}>查看结果</Button>}
      <Button type="link" size="small" onClick={() => setDetail(item)}>详情</Button>
    </RowActions>;
  }

  function sharing(item: ReportSnapshotListItem) {
    return <Tag color={item.shared ? 'blue' : 'default'}>{item.shared ? '已共享' : '未共享'}</Tag>;
  }

  const columns: ColumnsType<ReportSnapshotListItem> = [
    { title: '报表', render: (_, item) => <div className="report-entry__body">
      <strong>{reportLabel(item)}</strong><span className="report-row-subtitle">{snapshotVersionLabel(item)}</span>
    </div> },
    { title: '创建时间', dataIndex: 'createdAt', width: 178, render: formatDateTime },
    { title: '共享', width: 88, render: (_, item) => sharing(item) },
    { title: '导出记录', width: 115, render: (_, item) => item.exports.length ? `${item.exports.length} 次` : '—' },
    { title: '快照 ID', dataIndex: 'id', width: 168 },
    { title: '执行 ID', dataIndex: 'executionId', width: 168 },
    { title: '操作', width: 154, render: (_, item) => actions(item) }
  ];

  return <>
    <div className="report-list">
      {reports.error}
      {versions.error}
      <ReportFilters active={active} timeRange={draft} loading={table.loading} onRefresh={reload} onApply={() => apply(draft)} onReset={reset}>
        <Form.Item label="报表" htmlFor="report-snapshot-report-filter">
          <ReportSelect id="report-snapshot-report-filter" allowClear catalog={reports} placeholder="全部报表"
            value={draft.reportDefinitionId} onChange={value => setDraft({ ...draft, reportDefinitionId: value, reportVersionId: undefined })} />
        </Form.Item>
        <Form.Item label="版本" htmlFor="report-snapshot-version-filter">
          <VersionSelect id="report-snapshot-version-filter" catalog={versions} allowClear
            placeholder={draft.reportDefinitionId ? '全部版本' : '请先选择报表'} disabled={!draft.reportDefinitionId}
            value={draft.reportVersionId} onChange={value => setDraft({ ...draft, reportVersionId: value })} />
        </Form.Item>
        <Form.Item label="共享状态" htmlFor="report-snapshot-shared-filter">
          <Select id="report-snapshot-shared-filter" allowClear placeholder="全部状态" value={draft.shared?.toString()}
            onChange={value => setDraft({ ...draft, shared: value === undefined ? undefined : value === 'true' })}
            options={[{ value: 'true', label: '已共享' }, { value: 'false', label: '未共享' }]} />
        </Form.Item>
        <Form.Item label="导出状态" htmlFor="report-snapshot-export-filter">
          <Select showSearch optionFilterProp="label" id="report-snapshot-export-filter" allowClear
            placeholder="全部状态" value={draft.exportStatus} onChange={value => setDraft({ ...draft, exportStatus: value })}
            options={Object.entries(exportStatusLabels).map(([value, label]) => ({ value, label }))} />
        </Form.Item>
        <TimeRangeFilter label="创建时间" range={draft}
          onChange={range => setDraft({ ...draft, ...range })} />
      </ReportFilters>
      <ReportTable {...table} ariaLabel="快照记录" columns={columns} scrollX={1040}
        hasActiveFilters={active} onClearFilters={reset} emptyText={<Empty description="暂无快照记录" />}
        mobileRow={item => <ReportRow title={reportLabel(item)} status={sharing(item)} actions={actions(item)}>
          <span>{formatDateTime(item.createdAt)}</span><span>{snapshotVersionLabel(item)}</span><span>快照 ID {item.id}</span>
        </ReportRow>} />
    </div>
    <Drawer title="快照详情" aria-label="快照详情" width={736} open={Boolean(detail)} onClose={() => setDetail(undefined)}
      extra={detail && onViewResult && <Button onClick={() => onViewResult(detail)}>查看结果</Button>}>
      {detail && <SnapshotDetail item={detail} />}
    </Drawer>
  </>;
}

function snapshotVersionLabel(item: ReportSnapshotListItem) {
  return versionLabel(item.reportRevisionNo, item.reportVersionStatus, item.reportVersionId);
}

function SnapshotDetail({ item }: { item: ReportSnapshotListItem }) {
  return (
    <Descriptions bordered size="small" column={1}>
      <Descriptions.Item label="快照 ID"><CopyableText label="快照 ID" value={item.id} /></Descriptions.Item>
      <Descriptions.Item label="报表">{reportLabel(item)}</Descriptions.Item>
      <Descriptions.Item label="报表编码">{item.reportCode ?? item.reportDefinitionId}</Descriptions.Item>
      <Descriptions.Item label="版本">{snapshotVersionLabel(item)}</Descriptions.Item>
      <Descriptions.Item label="执行 ID"><CopyableText label="执行 ID" value={item.executionId} /></Descriptions.Item>
      <Descriptions.Item label="共享状态">{item.shared ? '已共享' : '未共享'}</Descriptions.Item>
      <Descriptions.Item label="创建时间">{formatDateTime(item.createdAt)}</Descriptions.Item>
      <Descriptions.Item label="导出记录">
        {item.exports.length > 0 ? (
          <Space direction="vertical" size={4}>
            {item.exports.map((exportItem) => (
              <Typography.Text key={exportItem.id}>
                {exportItem.format} / {exportStatusLabels[exportItem.status]}
              </Typography.Text>
            ))}
          </Space>
        ) : '无'}
      </Descriptions.Item>
    </Descriptions>
  );
}
