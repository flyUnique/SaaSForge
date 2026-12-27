import { PlayCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { Alert, Button, Form, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';

import type { ReportExecutionView } from '../../../entities/reporting/executionTypes';
import type { ReportScheduleView } from '../../../entities/reporting/scheduleTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import type { ReportScheduleListQuery } from '../../../shared/api/reportingApi';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { PermissionGate } from '../../permissions/PermissionGate';
import { ReportSelect, useReportCatalog, type ReportLoader } from './ReportCatalog';
import { ReportFilters, ReportRow, ReportTable, RowActions } from './ReportListLayout';
import { executionStatuses } from './reportPresentation';
import { formatTriggerTime, timingSummary } from './reportScheduleTimingModel';
import { useReportList, type ReportListControls } from './useReportList';

type ReportScheduleListProps = ReportListControls<ReportScheduleListQuery> & {
  loadSchedules: (query: ReportScheduleListQuery) => Promise<PageResult<ReportScheduleView>>;
  loadReportOptions?: ReportLoader;
  enableSchedule: (reportId: string, scheduleId: string) => Promise<ReportScheduleView>;
  disableSchedule: (reportId: string, scheduleId: string) => Promise<ReportScheduleView>;
  triggerSchedule: (reportId: string, scheduleId: string) => Promise<ReportExecutionView>;
  onCreate: (reportId?: string) => void;
  onEdit: (schedule: ReportScheduleView) => void;
  onExecutions?: (reportId: string) => void;
  onViewResult?: (snapshotId: string) => void;
};

export function ReportScheduleList({
  loadSchedules, loadReportOptions, enableSchedule, disableSchedule, triggerSchedule, onCreate, onEdit, onExecutions, onViewResult, ...controls
}: ReportScheduleListProps) {
  const { table, query, reload, apply, replaceItem } = useReportList(loadSchedules, '调度计划', controls);
  const [draftId, setDraftId] = useState(query.reportDefinitionId);
  const [triggered, setTriggered] = useState<ReportExecutionView>();
  const [runningKey, setRunningKey] = useState<string>();
  const statusButton = useRef<HTMLElement>();
  const reports = useReportCatalog(loadReportOptions);
  const lock = useSubmissionLock();
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const { message, feedbackError, clearError } = usePageFeedback();
  useEffect(() => { setDraftId(query.reportDefinitionId); }, [query.reportDefinitionId]);
  useEffect(() => {
    setTriggered(undefined);
    clearError();
    setRunningKey(undefined);
    return () => requests.invalidate('action');
  }, [query, controls.refreshKey, requests, clearError]);

  useLayoutEffect(() => {
    if (lock.pending || table.loading) return;
    const button = statusButton.current;
    statusButton.current = undefined;
    if (button && button.ownerDocument.activeElement === button.ownerDocument.body) restoreOverlayFocus(() => button);
  }, [lock.pending, table.loading]);

  function changeStatus(schedule: ReportScheduleView, button: HTMLElement) {
    if (lock.isLocked()) return;
    statusButton.current = button;
    return lock.run(async () => {
      const active = requests.begin('action');
      const disabling = schedule.status === 'ENABLED';
      const matches = (row: ReportScheduleView) => row.id === schedule.id && row.reportDefinitionId === schedule.reportDefinitionId;
      const expected = disabling ? 'DISABLED' : 'ENABLED';
      clearError();
      setRunningKey(`status:${schedule.id}`);
      try {
        const updated = await (disabling ? disableSchedule : enableSchedule)(schedule.reportDefinitionId, schedule.id);
        if (!active()) return;
        if (!matches(updated) || updated.status !== expected) throw new Error();
        replaceItem(updated, matches);
        message.success(disabling ? '计划已停用' : '计划已启用');
      } catch {
        if (!active()) return;
        // A missing acknowledgement may follow a committed change. Read once, never replay the write.
        const page = await reload();
        if (!active() || !page) return;
        const latest = page.items.find(matches);
        if (!latest) message.error('当前页已无该计划，请重新筛选并核对状态');
        else if (latest.status !== expected) message.error(disabling ? '停用调度失败，计划仍已启用' : '启用调度失败，计划仍已停用');
      } finally {
        if (active()) setRunningKey(undefined);
      }
    });
  }

  async function trigger(schedule: ReportScheduleView) {
    if (lock.isLocked()) return;
    await confirm({
      title: `立即运行“${schedule.scheduleName}”？`, content: '将按已保存的计划参数提交一次执行。',
      okText: '确认运行',
      onConfirm: () => lock.run(async () => {
        const active = requests.begin('action');
        setRunningKey(`trigger:${schedule.id}`);
        try {
          const execution = await triggerSchedule(schedule.reportDefinitionId, schedule.id);
          if (!active()) return;
          if (execution.reportDefinitionId !== schedule.reportDefinitionId) throw new Error();
          clearError();
          setTriggered(execution);
          void reload();
        } finally {
          if (active()) setRunningKey(undefined);
        }
      }),
      canRetry: () => false,
      getErrorMessage: () => '暂时无法确认是否已提交，请先查看执行记录，避免重复运行。'
    });
  }

  function reset() {
    setDraftId(undefined);
    apply({});
  }

  function reportName(schedule: ReportScheduleView) {
    return reports.findReport(schedule.reportDefinitionId)?.name ?? schedule.reportCode;
  }

  function status(schedule: ReportScheduleView) {
    const enabled = schedule.status === 'ENABLED';
    return <Tag color={enabled ? 'green' : 'default'}>{enabled ? '已启用' : '已停用'}</Tag>;
  }

  function actions(schedule: ReportScheduleView) {
    const { lastSnapshotId } = schedule;
    return <RowActions>
      <PermissionGate permissions={['report:schedule:write']}>
        <Button type="link" size="small" disabled={lock.pending} onClick={() => onEdit(schedule)}>编辑</Button>
        <Button type="link" size="small" loading={runningKey === `status:${schedule.id}`} disabled={lock.pending || table.loading}
          onClick={event => void changeStatus(schedule, event.currentTarget)}>{schedule.status === 'ENABLED' ? '停用' : '启用'}</Button>
        <Button size="small" icon={<PlayCircleOutlined aria-hidden />} loading={runningKey === `trigger:${schedule.id}`}
          disabled={lock.pending || table.loading} onClick={() => void trigger(schedule)}>立即运行</Button>
      </PermissionGate>
      {lastSnapshotId && onViewResult && <Button type="link" size="small"
        onClick={() => onViewResult(lastSnapshotId)}>上次结果</Button>}
    </RowActions>;
  }

  const columns: ColumnsType<ReportScheduleView> = [
    { title: '计划与报表', render: (_, schedule) => <div className="report-entry__body">
      <strong>{schedule.scheduleName}</strong><span className="report-row-subtitle">{reportName(schedule)}</span>
    </div> },
    { title: '执行频率', width: 172, render: (_, schedule) => <div className="report-entry__body">
      <span>{timingSummary(schedule.cronExpression)}</span><span className="report-row-subtitle">{schedule.cronExpression}</span>
    </div> },
    { title: '状态', width: 90, render: (_, schedule) => status(schedule) },
    { title: '下次触发', width: 170, render: (_, schedule) => <div className="report-entry__body">
      <span>{schedule.status === 'DISABLED' ? '—' : formatTriggerTime(schedule.nextTriggerAt, schedule.timezone)}</span>
      <span className="report-row-subtitle">{schedule.timezone}</span>
    </div> },
    { title: '上次触发', width: 170, render: (_, schedule) => formatTriggerTime(schedule.lastTriggerAt, schedule.timezone) },
    { title: '操作', width: 286, render: (_, schedule) => actions(schedule) }
  ];

  const triggeredSnapshotId = triggered?.snapshotAvailable && triggered.snapshotId;
  return <div className="report-list">
    {feedbackError}
    {reports.error}
    {triggered && <Alert closable showIcon onClose={() => setTriggered(undefined)}
      type={triggered.status === 'FAILED' ? 'error' : triggered.status === 'SUCCEEDED' ? 'success' : 'info'}
      message={`执行 ${triggered.id} · ${executionStatuses[triggered.status].label}`}
      action={triggeredSnapshotId && onViewResult
        ? <Button onClick={() => onViewResult(triggeredSnapshotId)}>查看结果</Button>
        : onExecutions && <Button onClick={() => onExecutions(triggered.reportDefinitionId)}>查看执行记录</Button>} />}
    <ReportFilters compact active={!!query.reportDefinitionId} loading={table.loading} onRefresh={() => { clearError(); void reload(); }}
      onReset={reset} onApply={() => apply({ reportDefinitionId: draftId })}
      primary={<PermissionGate permissions={['report:schedule:write']}>
        <Button icon={<PlusOutlined aria-hidden />} type="primary" onClick={() => onCreate(draftId)}>新建计划</Button>
      </PermissionGate>}>
      <Form.Item label="报表" htmlFor="report-schedule-report-filter">
        <ReportSelect id="report-schedule-report-filter" catalog={reports} allowClear placeholder="全部报表"
          style={{ width: 220, maxWidth: '100%' }} value={draftId} onChange={setDraftId} />
      </Form.Item>
    </ReportFilters>
    <ReportTable {...table} ariaLabel="调度计划" columns={columns} emptyText="暂无调度计划"
      hasActiveFilters={!!query.reportDefinitionId} onClearFilters={reset} scrollX={1080}
      mobileRow={schedule => <ReportRow title={schedule.scheduleName} status={status(schedule)} actions={actions(schedule)}>
        <span>{reportName(schedule)}</span><span>{timingSummary(schedule.cronExpression)}</span><span>{schedule.timezone}</span>
        {schedule.status === 'ENABLED' && <span>下次触发 {formatTriggerTime(schedule.nextTriggerAt, schedule.timezone)}</span>}
        {schedule.lastTriggerAt && <span>上次触发 {formatTriggerTime(schedule.lastTriggerAt, schedule.timezone)}</span>}
      </ReportRow>} />
  </div>;
}
