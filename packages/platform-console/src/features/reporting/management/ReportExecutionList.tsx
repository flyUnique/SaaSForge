import { CopyableText } from '../../../shared/design/CopyableText';
import { Alert, Button, Descriptions, Empty, Form, Input, Select, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import type { ReportExecutionListItem, ReportExecutionRequesterOption } from '../../../entities/reporting/executionTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import type { ReportExecutionListQuery } from '../../../shared/api/reportingApi';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { ReportSelect, useReportCatalog, type ReportLoader } from './ReportCatalog';
import { ReportFilters, ReportRow, ReportTable, RowActions } from './ReportListLayout';
import { TimeRangeFilter } from './TimeRangeFilter';
import { executionStatuses, reportLabel, triggerLabels } from './reportPresentation';
import { cleanFilters, useReportList, type ReportListControls } from './useReportList';

type ExecutionFilters = Omit<ReportExecutionListQuery, 'pageNo' | 'pageSize'>;
type Props = ReportListControls<ReportExecutionListQuery> & {
  loadExecutions: (query: ReportExecutionListQuery) => Promise<PageResult<ReportExecutionListItem>>;
  loadReportOptions?: ReportLoader;
  loadRequesterOptions?: (query: { keyword?: string }) => Promise<ReportExecutionRequesterOption[]>;
  onViewResult?: (snapshotId: string) => void;
};

export function ReportExecutionList({ loadExecutions, loadReportOptions, loadRequesterOptions, onViewResult, ...controls }: Props) {
  const requests = useRequestEpoch();
  const { table, query, reload, apply } = useReportList(loadExecutions, '执行记录', controls);
  const { reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId, traceId } = query;
  const [detail, setDetail] = useState<ReportExecutionListItem>();
  const [draft, setDraft] = useState<ExecutionFilters>({ reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId, traceId });
  useEffect(() => {
    setDraft({ reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId, traceId });
  }, [reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId, traceId]);
  const active = !!(reportDefinitionId || status || triggerType || createdFrom || createdTo || requesterId || traceId);
  const reports = useReportCatalog(loadReportOptions);
  const [requesterOptions, setRequesterOptions] = useState<ReportExecutionRequesterOption[]>([]);
  const [requesterOptionsLoading, setRequesterOptionsLoading] = useState(false);
  const [requesterOptionsError, setRequesterOptionsError] = useState<string>();
  const requesterOwner = useRef(loadRequesterOptions);
  requesterOwner.current = loadRequesterOptions;
  const requesterKeyword = useRef<string>();
  const requesterDropdownOpen = useRef(false);
  const loadRequesters = useCallback(async (keyword?: string) => {
    const isCurrent = requests.begin('requesters');
    const ownsRequest = () => isCurrent() && requesterOwner.current === loadRequesterOptions;
    requesterKeyword.current = keyword;
    if (!loadRequesterOptions) { setRequesterOptions([]); setRequesterOptionsError(undefined); setRequesterOptionsLoading(false); return; }
    setRequesterOptionsLoading(true);
    try {
      const result = await loadRequesterOptions({ keyword });
      if (!ownsRequest()) return;
      setRequesterOptions(result);
      setRequesterOptionsError(undefined);
    } catch (caught) {
      if (ownsRequest()) setRequesterOptionsError(caught instanceof Error && caught.message.trim() ? caught.message : '请求人目录加载失败');
    } finally {
      if (ownsRequest()) setRequesterOptionsLoading(false);
    }
  }, [requests, loadRequesterOptions]);
  useEffect(() => { setRequesterOptions([]); void loadRequesters(); return () => requests.invalidate('requesters'); }, [loadRequesters, requests]);

  function reset() {
    setDraft({});
    apply({});
  }

  function actions(item: ReportExecutionListItem) {
    const { snapshotId } = item;
    return <RowActions>
      {snapshotId && onViewResult && <Button type="link" size="small" onClick={() => onViewResult(snapshotId)}>查看结果</Button>}
      <Button type="link" size="small" onClick={() => setDetail(item)}>详情</Button>
    </RowActions>;
  }

  function statusTag(item: ReportExecutionListItem) {
    const state = executionStatuses[item.status];
    return <Tag color={state.color}>{state.label}</Tag>;
  }

  const columns: ColumnsType<ReportExecutionListItem> = [
    { title: '报表', render: (_, item) => <div className="report-entry__body">
      <strong>{reportLabel(item)}</strong><span className="report-row-subtitle">{item.reportCode ?? item.reportDefinitionId}</span>
    </div> },
    { title: '状态', width: 110, render: (_, item) => statusTag(item) },
    { title: '提交时间', dataIndex: 'submittedAt', width: 176, render: formatDateTime },
    { title: '请求人', width: 114, render: (_, item) => requesterLabel(item) },
    { title: '触发', width: 126, render: (_, item) => triggerLabels[item.triggerType] },
    { title: '执行 ID', dataIndex: 'id', width: 172 },
    { title: '操作', width: 154, render: (_, item) => actions(item) }
  ];
  return <>
    <div className="report-list">
      {reports.error}
      {requesterOptionsError && <Alert type="error" showIcon message={`请求人目录加载失败，${requesterOptionsError}`}
        action={<Button aria-label="重试请求人目录" loading={requesterOptionsLoading} onClick={() => void loadRequesters(requesterKeyword.current)}>重试</Button>} />}
      <ReportFilters active={active} timeRange={draft} loading={table.loading} onRefresh={reload}
        onApply={() => apply(cleanFilters({ ...draft, traceId: draft.traceId?.trim() }))} onReset={reset}>
        <Form.Item label="报表" htmlFor="report-execution-report-filter">
          <ReportSelect id="report-execution-report-filter" catalog={reports} allowClear placeholder="全部报表"
            value={draft.reportDefinitionId} onChange={value => setDraft({ ...draft, reportDefinitionId: value })} />
        </Form.Item>
        <Form.Item label="状态" htmlFor="report-execution-status-filter">
          <Select showSearch optionFilterProp="label" id="report-execution-status-filter" allowClear
            placeholder="全部状态" value={draft.status} onChange={value => setDraft({ ...draft, status: value })}
            options={Object.entries(executionStatuses).map(([value, state]) => ({ value, label: state.label }))} />
        </Form.Item>
        <Form.Item label="触发" htmlFor="report-execution-trigger-filter">
          <Select showSearch optionFilterProp="label" id="report-execution-trigger-filter" allowClear
            placeholder="全部触发方式" value={draft.triggerType} onChange={value => setDraft({ ...draft, triggerType: value })}
            options={Object.entries(triggerLabels).map(([value, label]) => ({ value, label }))} />
        </Form.Item>
        <Form.Item label="请求人" htmlFor="report-execution-requester-filter">
          <Select id="report-execution-requester-filter" allowClear showSearch filterOption={false} placeholder="全部请求人"
            notFoundContent={requesterOptionsError ? '请求人目录加载失败，请重试' : requesterOptionsLoading ? '正在加载…' : '暂无请求人'}
            loading={requesterOptionsLoading} value={draft.requesterId}
            onOpenChange={open => { requesterDropdownOpen.current = open; }}
            onSearch={keyword => {
              if (keyword !== '' || requesterDropdownOpen.current) void loadRequesters(keyword);
            }}
            onChange={value => setDraft({ ...draft, requesterId: value })}
            options={requesterOptions.map(requester => ({ value: requester.requesterId, label: requesterOptionLabel(requester) }))} />
        </Form.Item>
        <TimeRangeFilter label="提交时间" range={draft}
          onChange={range => setDraft({ ...draft, ...range })} />
        <Form.Item label="追踪 ID" htmlFor="report-execution-trace-filter">
          <Input id="report-execution-trace-filter" allowClear placeholder="输入追踪 ID" value={draft.traceId ?? ''}
            onChange={event => setDraft({ ...draft, traceId: event.target.value })} />
        </Form.Item>
      </ReportFilters>
      <ReportTable {...table} ariaLabel="执行记录" columns={columns} scrollX={1020}
        hasActiveFilters={active} onClearFilters={reset} emptyText={<Empty description="暂无执行记录" />}
        mobileRow={item => <ReportRow title={reportLabel(item)} status={statusTag(item)} actions={actions(item)}>
          <span>{formatDateTime(item.submittedAt)}</span><span>{triggerLabels[item.triggerType]}</span>
          <span>{requesterLabel(item)}</span><span>执行 ID {item.id}</span>
        </ReportRow>} />
    </div>
    <Drawer title="执行详情" aria-label="执行详情" width={736} open={Boolean(detail)} onClose={() => setDetail(undefined)}
      extra={detail?.snapshotId && onViewResult && <Button onClick={() => onViewResult(detail.snapshotId!)}>查看结果</Button>}>
      {detail && <ExecutionDetail item={detail} />}
    </Drawer>
  </>;
}

function ExecutionDetail({ item }: { item: ReportExecutionListItem }) {
  return (
    <Descriptions bordered size="small" column={1}>
      <Descriptions.Item label="执行 ID"><CopyableText label="执行 ID" value={item.id} /></Descriptions.Item>
      <Descriptions.Item label="报表">{reportLabel(item)}</Descriptions.Item>
      <Descriptions.Item label="报表编码">{item.reportCode ?? item.reportDefinitionId}</Descriptions.Item>
      <Descriptions.Item label="请求人">{requesterLabel(item)}</Descriptions.Item>
      <Descriptions.Item label="触发">{triggerLabels[item.triggerType] ?? item.triggerType}</Descriptions.Item>
      <Descriptions.Item label="状态"><Tag color={executionStatuses[item.status].color}>{executionStatuses[item.status].label}</Tag></Descriptions.Item>
      <Descriptions.Item label="提交时间">{formatDateTime(item.submittedAt)}</Descriptions.Item>
      <Descriptions.Item label="开始时间">{formatDateTime(item.startedAt)}</Descriptions.Item>
      <Descriptions.Item label="完成时间">{formatDateTime(item.finishedAt)}</Descriptions.Item>
      <Descriptions.Item label="结果快照">{item.snapshotId ?? '无'}</Descriptions.Item>
      <Descriptions.Item label="异步任务">{item.asyncJobId}</Descriptions.Item>
      <Descriptions.Item label="错误码">{item.errorCode ?? '无'}</Descriptions.Item>
      <Descriptions.Item label="错误信息">{item.errorMessage ?? '无'}</Descriptions.Item>
    </Descriptions>
  );
}

function requesterLabel(item: ReportExecutionListItem) {
  return item.requesterDisplayName ?? item.requesterUsername ?? `用户 ${item.requestedBy}`;
}

function requesterOptionLabel(option: ReportExecutionRequesterOption) {
  return option.displayName ?? option.username ?? `用户 ${option.requesterId}`;
}
