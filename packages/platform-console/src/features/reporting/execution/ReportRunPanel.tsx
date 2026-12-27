import { CaretRightOutlined, DownOutlined, ReloadOutlined, UpOutlined } from '@ant-design/icons';
import { Alert, Button, Space, Tag, Tooltip, Typography } from 'antd';
import { useEffect, useId, useRef, useState } from 'react';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportExecutionView, SubmitReportExecutionPayload } from '../../../entities/reporting/executionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportExportFormat } from '../../../entities/reporting/snapshotTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { executionStatuses } from '../management/reportPresentation';
import { ReportParameterForm } from '../parameters/ReportParameterForm';
import { createReportParameterInputs, parseReportParameters, type ReportParameterErrors } from '../parameters/reportParameters';
import { createReportRequestKey } from './reportRequestKey';
import './ReportRunPanel.css';

const terminalStatuses = new Set<ReportExecutionView['status']>(['SUCCEEDED', 'FAILED', 'CANCELLED']);
export type ReportExecutionGateway = Pick<typeof reportingApi, 'submitExecution'> & Partial<Pick<typeof reportingApi, 'getExecution' | 'cancelExecution'>>;
export type ReportRunPanelProps = {
  reportCode: string;
  embedded?: boolean;
  /** Resets form/execution state when the displayed definition changes; the server selects the execution version. */
  reportVersionId?: string;
  definition: ReportDefinitionPayload;
  onSnapshotAvailable?: (snapshotId: string) => void;
  pollIntervalMs?: number;
  canReadExecution?: boolean;
  canCancelExecution?: boolean;
  snapshotId?: string;
  onExport?: (format: ReportExportFormat) => void;
  onPrint?: () => void;
  initialParameters?: Record<string, ReportScalar>;
  lockedParameterKeys?: string[];
  gateway?: ReportExecutionGateway;
  onExecutionChange?: (execution: ReportExecutionView | undefined) => void;
};

export function ReportRunPanel({ reportCode, embedded = false, reportVersionId, definition, onSnapshotAvailable, pollIntervalMs = 1500, canReadExecution = true, canCancelExecution = true, snapshotId, onExport, onPrint, initialParameters, lockedParameterKeys, gateway = reportingApi, onExecutionChange }: ReportRunPanelProps) {
  const [values, setValues] = useState(() => createReportParameterInputs(definition.parameters, initialParameters));
  const [collapsed, setCollapsed] = useState(false);
  const [submittedInputs, setSubmittedInputs] = useState<typeof values>();
  const compact = useMediaQuery('(max-width: 767px)');
  const shownResult = useRef<string>();
  const parametersId = useId();
  const parameterSection = useRef<HTMLDivElement>(null);
  const parameterToggle = useRef<HTMLButtonElement>(null);
  const runButton = useRef<HTMLButtonElement>(null);
  const cancelButton = useRef<HTMLButtonElement>(null);
  const returnToRun = useRef(false);
  const focusFirstError = useRef(false);
  const [execution, setExecution] = useState<ReportExecutionView>();
  const [error, setError] = useState<string>();
  const [fieldErrors, setFieldErrors] = useState<ReportParameterErrors>({});
  const [submitting, setSubmitting] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [retryCommand, setRetryCommand] = useState<SubmitReportExecutionPayload>();
  const [pollAttempt, setPollAttempt] = useState(0);
  const [pollStop, setPollStop] = useState<{ message: string; retryable: boolean; missing?: boolean }>();
  const [now, setNow] = useState(Date.now);
  const generation = useRef(0);
  const activeExecution = useRef<ReportExecutionView>();
  const action = useRef<'submit' | 'cancel'>();
  const callbacks = useRef({ onSnapshotAvailable, onExecutionChange });
  callbacks.current = { onSnapshotAvailable, onExecutionChange };
  const parameterSignature = JSON.stringify([definition.parameters, initialParameters]);

  function accept(next: ReportExecutionView | undefined) {
    returnToRun.current = !!next && terminalStatuses.has(next.status) && cancelButton.current === document.activeElement;
    activeExecution.current = next;
    setPollAttempt(0);
    setPollStop(undefined);
    setExecution(next);
    callbacks.current.onExecutionChange?.(next);
    if (next?.snapshotAvailable && next.snapshotId) callbacks.current.onSnapshotAvailable?.(next.snapshotId);
  }

  useEffect(() => {
    generation.current += 1;
    activeExecution.current = undefined;
    action.current = undefined;
    setExecution(undefined);
    setCollapsed(false);
    setSubmittedInputs(undefined);
    setPollAttempt(0);
    setPollStop(undefined);
    setError(undefined);
    setRetryCommand(undefined);
    setSubmitting(false);
    setCancelling(false);
    callbacks.current.onExecutionChange?.(undefined);
    return () => { generation.current += 1; };
  }, [reportCode, reportVersionId, gateway, parameterSignature]);

  useEffect(() => {
    setValues(createReportParameterInputs(definition.parameters, initialParameters));
    setFieldErrors({});
    // Content changes reset inputs; parent object identity changes do not.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [parameterSignature, reportCode, reportVersionId]);

  useEffect(() => {
    if (!focusFirstError.current || collapsed) return;
    focusFirstError.current = false;
    parameterSection.current?.querySelector<HTMLElement>('input[aria-invalid="true"]:not(:disabled)')?.focus();
  }, [fieldErrors, collapsed]);

  const pending = execution !== undefined && !terminalStatuses.has(execution.status);
  useEffect(() => {
    if (!returnToRun.current || cancelling) return;
    returnToRun.current = false;
    focusDrawerResult(runButton.current);
  }, [execution, cancelling]);
  const polling = pending && canReadExecution && !!gateway.getExecution && !pollStop;
  useEffect(() => {
    const getExecution = gateway.getExecution;
    if (!polling || !getExecution || !execution || cancelling) return;
    let active = true;
    const current = generation.current;
    const executionId = execution.id;
    const timer = window.setTimeout(() => {
      void getExecution(executionId).then((next) => {
        if (!active || generation.current !== current || activeExecution.current?.id !== executionId) return;
        if (next.id !== executionId) {
          setPollStop({ message: '返回的执行记录不匹配，已停止查询。', retryable: false });
          return;
        }
        setError(undefined);
        accept({ ...next });
      }).catch((caught: unknown) => {
        if (!active || generation.current !== current || activeExecution.current?.id !== executionId) return;
        const apiError = caught instanceof ApiError ? caught : undefined;
        if (apiError?.kind === 'permission' || apiError?.status === 403) {
          setPollStop({ message: '无权查看执行状态，已停止查询。请联系管理员核对权限。', retryable: false });
        } else if (apiError?.status === 404) {
          setPollStop({ message: '执行记录不存在，已停止查询。', retryable: false, missing: true });
        } else if (apiError && apiError.kind !== 'network' && ![408, 429].includes(apiError.status ?? 0)
          && (apiError.kind !== 'server' || (apiError.status ?? 500) < 500)) {
          setPollStop({ message: messageFor(caught, '执行状态无法查询'), retryable: false });
        } else if (pollAttempt >= 2) {
          setPollStop({ message: '连续三次无法获取执行状态，已暂停查询。', retryable: true });
        } else {
          setPollAttempt(attempt => attempt + 1);
        }
      });
    }, pollIntervalMs * 2 ** pollAttempt);
    return () => { active = false; window.clearTimeout(timer); };
  }, [execution, polling, pollAttempt, pollIntervalMs, gateway, cancelling]);

  useEffect(() => {
    if (!polling) return;
    setNow(Date.now());
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [polling]);

  async function run(retry = false) {
    if (action.current !== undefined) return;
    let command = retry ? retryCommand : undefined;
    if (command === undefined) {
      const parsed = parseReportParameters(definition.parameters, values);
      setFieldErrors(parsed.errors);
      if (!parsed.successful) {
        focusFirstError.current = true;
        setCollapsed(false);
        return;
      }
      setSubmittedInputs(values);
      command = { parameters: parsed.parameters, idempotencyKey: createReportRequestKey(`report-${reportCode}`) };
    }
    const current = ++generation.current;
    action.current = 'submit';
    setSubmitting(true);
    setError(undefined);
    setRetryCommand(undefined);
    accept(undefined);
    try {
      const next = await gateway.submitExecution(reportCode, command);
      if (current === generation.current) accept(next);
    } catch (caught) {
      if (current !== generation.current) return;
      setError(messageFor(caught, '报表执行提交失败'));
      if (!(caught instanceof ApiError) || caught.kind === 'network' || caught.kind === 'server') setRetryCommand(command);
    } finally {
      if (current === generation.current) { action.current = undefined; setSubmitting(false); }
    }
  }

  async function cancel() {
    const target = activeExecution.current;
    if (!canCancelExecution || !gateway.cancelExecution || target === undefined || terminalStatuses.has(target.status) || action.current !== undefined) return;
    const current = ++generation.current;
    action.current = 'cancel';
    setCancelling(true);
    setError(undefined);
    try {
      const next = await gateway.cancelExecution(target.id);
      if (generation.current === current && activeExecution.current?.id === target.id && next.id === target.id) accept(next);
    } catch (caught) {
      if (generation.current === current) setError(messageFor(caught, '取消执行失败'));
    } finally {
      if (generation.current === current) { action.current = undefined; setCancelling(false); }
    }
  }

  const elapsed = execution ? Math.max(0, ((execution.finishedAt ? Date.parse(execution.finishedAt) : now) - Date.parse(execution.startedAt ?? execution.submittedAt)) / 1000) : undefined;
  const defaults = createReportParameterInputs(definition.parameters, initialParameters);
  const hasInputs = definition.parameters.length > 0;
  const hasEdits = definition.parameters.some(({ parameterKey: key }) => defaults[key] !== values[key]);
  const changedSinceRun = submittedInputs && definition.parameters.some(({ parameterKey: key }) => submittedInputs[key] !== values[key]);
  const executionState = execution && executionStatuses[execution.status];
  const snapshot = execution?.snapshotAvailable ? execution.snapshotId : undefined;
  useEffect(() => {
    if (snapshot === shownResult.current) return;
    shownResult.current = snapshot ?? undefined;
    if (snapshot && compact && !embedded && !changedSinceRun && !parameterSection.current?.contains(document.activeElement)) {
      setCollapsed(true);
    }
  }, [snapshot, changedSinceRun, compact, embedded]);

  function restoreValues(next: typeof values) {
    setValues(next);
    setFieldErrors({});
    const changed = definition.parameters.find(({ parameterKey }) => next[parameterKey] !== values[parameterKey]);
    const fields = parameterSection.current?.querySelectorAll<HTMLElement>('[data-parameter-key]');
    const item = !collapsed && fields && Array.from(fields).find(field => field.dataset.parameterKey === changed?.parameterKey);
    const input = item && item.querySelector<HTMLInputElement>('input:not(:disabled):not([type="hidden"])');
    (input || parameterToggle.current)?.focus();
  }

  function updateValues(next: typeof values) {
    setValues(next);
    setFieldErrors(previous => Object.fromEntries(Object.entries(previous).filter(([key]) => next[key] === values[key])));
  }

  return <section className={`report-run${embedded ? ' report-run--embedded' : ''}`} aria-label="运行报表参数">
    <header className="report-run__header">
      {!embedded && <Typography.Title level={1}>{definition.title}</Typography.Title>}
      {execution && executionState && <div className="report-run__progress">
        <Tag color={executionState.color} role="status">{executionState.label}</Tag>
        {(!pending || polling) && elapsed !== undefined && Number.isFinite(elapsed) &&
          <Typography.Text type="secondary">耗时 {elapsed.toFixed(1)} 秒</Typography.Text>}
        {pending && canCancelExecution && gateway.cancelExecution && !pollStop?.missing &&
          <Button ref={cancelButton} size="small" danger loading={cancelling} disabled={submitting} onClick={() => void cancel()}>取消执行</Button>}
      </div>}
      <Space wrap className="report-run__actions">
        {hasInputs && <>
          <Button ref={parameterToggle} type="text" size="small" icon={collapsed ? <DownOutlined aria-hidden /> : <UpOutlined aria-hidden />}
            aria-controls={parametersId} aria-expanded={!collapsed} onClick={() => setCollapsed(value => !value)}>
            {collapsed ? '展开参数' : '收起参数'}
          </Button>
          {!collapsed && <Tooltip title="恢复初始参数">
            <Button aria-label="重置参数" icon={<ReloadOutlined />} disabled={!hasEdits || submitting}
              onClick={() => restoreValues(defaults)}>重置</Button>
          </Tooltip>}
        </>}
        <Button ref={runButton} aria-label="运行报表" type="primary" icon={<CaretRightOutlined aria-hidden />} loading={submitting}
          disabled={cancelling} onClick={() => void run()}>运行报表</Button>
      </Space>
    </header>
    {hasInputs && <div id={parametersId} ref={parameterSection} hidden={collapsed}>
      <ReportParameterForm definitions={definition.parameters} values={values} errors={fieldErrors} disabled={submitting}
        lockedParameterKeys={lockedParameterKeys} onChange={updateValues} onSubmit={() => void run()} />
    </div>}
    {changedSinceRun && (execution?.snapshotAvailable || pending || retryCommand) &&
      <Alert type="warning" showIcon message={retryCommand ? '参数已更改。重试原请求会沿用之前的参数。'
        : pending ? '参数已更改，正在执行的任务仍使用提交时的参数。' : '参数已更改，当前结果仍为上次运行的快照。'}
        action={<Button size="small" disabled={submitting} onClick={() => submittedInputs && restoreValues(submittedInputs)}>恢复提交参数</Button>} />}
    {error && <Alert type="error" showIcon closable message={error} onClose={() => setError(undefined)} />}
    {pending && (!canReadExecution || !gateway.getExecution) && <Alert type="info" showIcon message={`执行 ${execution.id} 已提交，当前无权查看执行状态。请联系管理员核对权限。`} />}
    {pending && canReadExecution && pollStop && <Alert type="warning" showIcon message={pollStop.message}
      description={`执行编号 ${execution.id}，页面显示最后一次获取的状态。`}
      action={pollStop.retryable && <Button disabled={cancelling} onClick={event => {
        focusDrawerResult(runButton.current, event.currentTarget);
        setPollAttempt(0);
        setPollStop(undefined);
      }}>重试查询</Button>} />}
    {polling && pollAttempt > 0 && <Alert type="warning" showIcon message="执行状态暂时不可用，正在重试查询。" />}
    {execution?.status === 'FAILED' && <Alert type="error" showIcon message={execution.errorMessage || execution.errorCode || '报表执行失败'} />}
    {retryCommand && <Button disabled={submitting || cancelling} onClick={event => {
      focusDrawerResult(runButton.current, event.currentTarget);
      void run(true);
    }}>重试原请求</Button>}
    {snapshotId && (onExport || onPrint) && <Space wrap>
      {onExport && (['XLSX', 'PDF', 'PNG'] as const).map(format =>
        <Button key={format} onClick={() => onExport(format)}>{format}</Button>)}
      {onPrint && <Button aria-label="打印" onClick={onPrint}>打印</Button>}
    </Space>}
  </section>;
}

function messageFor(caught: unknown, fallback: string): string {
  return caught instanceof Error && caught.message ? caught.message : fallback;
}
