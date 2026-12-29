import { CloseOutlined, HistoryOutlined } from '@ant-design/icons';
import { Alert, Button, ConfigProvider, Empty, Select, Space, Spin, Tag, Typography } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

import type { WorkflowHttpNodeResult, WorkflowRun, WorkflowRunEventPage, WorkflowRunNodeDetail, WorkflowRunRuntime, WorkflowTemplateDetail } from '../../entities/workflow/types';
import type { PageResult } from '../../shared/api/pageTypes';
import { getWorkflowRunEvents, getWorkflowRunNodeDetail, getWorkflowRunSummary, getWorkflowRunTemplate, listWorkflowRuns } from '../../shared/api/workflowRunApi';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import type { OverlayFocusReturnTarget } from '../../shared/utils/overlayFocus';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { mergeWorkflowRunEvents } from '../workflow-runtime/workflowRuntimeSelection';
import { formatDateTime, nodeRunOptionLabel, nodeRunStatusTone } from '../workflow-runtime/workflowRuntimePresentation';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import { compareWorkflowRunTemplate, formatWorkflowAttemptDuration } from './workflowDesignerRunComparison';
import { workflowCozeTheme } from './workflowCozeTheme';
import './WorkflowDesignerRunInspector.css';

export type WorkflowDesignerRunInspectorProps = {
  document: WorkflowDesignerDocument;
  selectedNodeKey?: string;
  getPanelContainer?: () => HTMLElement | null;
  onFocusNode?: (nodeKey: string) => void;
  onRuntimeChange?: (runtime: WorkflowRunRuntime | undefined) => void;
};

export function WorkflowDesignerRunInspector(props: WorkflowDesignerRunInspectorProps) {
  const { onRuntimeChange } = props;
  const auth = useAuth();
  const canRead = usePermission(['workflow:run:runtime-read']);
  const enabled = canRead && !auth.isInitializing && !auth.isSwitchingTenant;
  const scopeKey = JSON.stringify([
    auth.sessionVersion, auth.me?.app?.appId, auth.me?.tenant.tenantId,
    auth.me?.principal.principalId, props.document.flowCode
  ]);
  useEffect(() => {
    if (!enabled) onRuntimeChange?.(undefined);
  }, [enabled, onRuntimeChange]);
  if (!enabled) return <Typography.Text type="secondary">{canRead ? '会话切换中，历史检查已暂停' : '无历史运行查看权限'}</Typography.Text>;
  // A new session or flow gets no cached private data, selection, or pending request handlers.
  return <RunInspectorSession key={scopeKey} {...props} />;
}

type RunSnapshot = { runtime: WorkflowRunRuntime; template: WorkflowTemplateDetail };

function useInspectorActions(loading: boolean) {
  const { group, remember, focusResult } = useActionGroupFocus(loading);
  const retry = useRef<HTMLButtonElement>(null);
  function begin(trigger: HTMLElement, success?: OverlayFocusReturnTarget) {
    remember(trigger);
    focusResult(() => retry.current ?? success?.());
  }
  return { group, retry, begin };
}

function RunInspectorSession({ document, selectedNodeKey, getPanelContainer, onFocusNode, onRuntimeChange }: WorkflowDesignerRunInspectorProps) {
  const [opened, setOpened] = useState(false);
  const [pageNo, setPageNo] = useState(1);
  const [list, setList] = useState<PageResult<WorkflowRun>>();
  const [listLoading, setListLoading] = useState(false);
  const [listError, setListError] = useState(false);
  const [listRetry, setListRetry] = useState(0);
  const [runId, setRunId] = useState('');
  const [snapshot, setSnapshot] = useState<RunSnapshot>();
  const [runLoading, setRunLoading] = useState(false);
  const [runError, setRunError] = useState(false);
  const [runRetry, setRunRetry] = useState(0);
  const listActions = useInspectorActions(listLoading);
  const runActions = useInspectorActions(runLoading);
  const historyTrigger = useRef<HTMLButtonElement>(null);
  const closeHistoryButton = useRef<HTMLButtonElement>(null);
  const callbackRef = useRef(onRuntimeChange);
  callbackRef.current = onRuntimeChange;

  useEffect(() => {
    if (opened) closeHistoryButton.current?.focus({ preventScroll: true });
  }, [opened]);

  function loadPage(trigger: HTMLElement, target: number) {
    listActions.begin(trigger);
    setListLoading(true);
    setListError(false);
    if (pageNo === target) setListRetry(value => value + 1);
    else setPageNo(target);
  }

  function selectRun(next?: string) {
    setRunId(next ?? '');
    setRunError(false);
    setRunLoading(Boolean(next));
    if (!next) setSnapshot(undefined);
  }

  function reloadRun(trigger: HTMLElement) {
    runActions.begin(trigger);
    setRunLoading(true);
    setRunError(false);
    setRunRetry(value => value + 1);
  }

  function closeHistory() {
    setOpened(false);
    historyTrigger.current?.focus({ preventScroll: true });
  }

  useEffect(() => {
    if (!opened) return;
    let cancelled = false;
    setListLoading(true); setListError(false);
    void listWorkflowRuns({ flowCode: document.flowCode, pageNo, pageSize: 20 }).then(result => {
      if (!cancelled) setList(result);
    }).catch(() => { if (!cancelled) setListError(true); })
      .finally(() => { if (!cancelled) setListLoading(false); });
    return () => { cancelled = true; };
  }, [document.flowCode, opened, pageNo, listRetry]);

  useEffect(() => {
    if (!opened || !runId) return;
    let cancelled = false;
    setRunLoading(true); setRunError(false);
    void (async () => {
      try {
        const runtime = await getWorkflowRunSummary(runId);
        if (cancelled) return;
        if (runtime.run.runId !== runId || runtime.run.flowCode !== document.flowCode) throw new Error('Unexpected workflow run');
        // The template frozen for this run establishes the matching execution graph.
        const template = await getWorkflowRunTemplate(runId);
        if (cancelled) return;
        if (template.flowCode !== runtime.run.flowCode || template.version !== runtime.run.flowVersion || template.flowMode !== runtime.run.flowMode) {
          throw new Error('Unexpected frozen workflow template');
        }
        setSnapshot({ runtime, template });
      } catch {
        if (!cancelled) setRunError(true);
      } finally {
        if (!cancelled) setRunLoading(false);
      }
    })();
    return () => { cancelled = true; };
  }, [document.flowCode, opened, runId, runRetry]);

  const comparison = useMemo(() => snapshot ? compareWorkflowRunTemplate(document, snapshot.template) : undefined, [document, snapshot]);
  const overlay = opened && snapshot?.runtime.run.runId === runId && comparison === 'MATCH'
    ? snapshot.runtime : undefined;
  useEffect(() => { onRuntimeChange?.(overlay); }, [onRuntimeChange, overlay]);
  useEffect(() => () => { callbackRef.current?.(undefined); }, []);

  const runOptions = list?.items ?? [];
  const displayedRun = snapshot?.runtime.run;
  const panel = opened ? (
    <aside
      className="workflow-run-inspector"
      aria-label="历史运行检查"
      onKeyDown={event => {
        if (event.key === 'Escape' && !event.defaultPrevented && !(event.target as HTMLElement).closest('[aria-expanded="true"]')) {
          event.stopPropagation();
          closeHistory();
        }
      }}
    >
      <header className="workflow-run-inspector-heading">
        <Typography.Title level={5}>历史运行检查</Typography.Title>
        <Button ref={closeHistoryButton} type="text" icon={<CloseOutlined />} aria-label="收起历史检查" onClick={closeHistory} />
      </header>
      <div className="workflow-run-inspector-body">
        <div className="workflow-run-inspector-toolbar">
          <div className="workflow-run-inspector-field">
            <span>历史运行</span>
            <Select aria-label="历史运行" virtual={false} value={runId || undefined} onChange={selectRun} style={{ width: '100%' }}
              allowClear showSearch optionFilterProp="label" placeholder={`选择 ${document.flowCode} 的运行记录`} notFoundContent="暂无运行记录"
              options={[...(runId && !runOptions.some(run => run.runId === runId) ? [{ value: runId, label: `${runId}（已选运行）` }] : []), ...runOptions.map(run => ({ value: run.runId, label: `${run.runId} · v${run.flowVersion} · ${run.status} · ${formatDateTime(run.createdAt)}` }))]} />
          </div>
          <Space wrap {...listActions.group}>
            <Button size="small" disabled={listLoading || !list || list.pageNo <= 1} onClick={event => loadPage(event.currentTarget, (list?.pageNo ?? 1) - 1)}>上一页运行</Button>
            <span>{list ? `第 ${list.pageNo} / ${Math.max(1, list.totalPages)} 页 · ${list.total} 条` : '尚未加载'}</span>
            <Button size="small" disabled={listLoading || !list?.hasNext} onClick={event => loadPage(event.currentTarget, (list?.pageNo ?? 1) + 1)}>下一页运行</Button>
            <Button size="small" disabled={listLoading} onClick={event => loadPage(event.currentTarget, list?.pageNo ?? 1)}>刷新列表</Button>
          </Space>
        </div>
        {listLoading ? <Spin size="small" aria-label="正在读取历史运行" /> : null}
        {listError ? <Alert showIcon type="error" message={`第 ${pageNo} 页运行读取失败${list ? '，已保留上次列表' : '，请重试'}`} action={<Button size="small" ref={listActions.retry} onClick={event => loadPage(event.currentTarget, pageNo)}>重试列表</Button>} /> : null}
        {!listLoading && !listError && list?.items.length === 0 ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="当前流程暂无历史运行" /> : null}
        {runId && <div className="workflow-run-inspector-section" {...runActions.group}>
          {runLoading ? <Typography.Text role="status">正在读取运行 {runId}…</Typography.Text> : null}
          {runError ? <Alert showIcon type="error" message={`运行 ${runId} 读取失败${snapshot ? '，已保留上次结果' : '，请重试'}`} action={<Button size="small" ref={runActions.retry} onClick={event => reloadRun(event.currentTarget)}>重试运行</Button>} /> : null}
          {displayedRun && <div className="workflow-run-inspector-toolbar">
            <Typography.Text strong>当前展示：运行 {displayedRun.runId} · 历史版本 v{snapshot.template.version}</Typography.Text>
            <Tag>{displayedRun.status}</Tag>
            <Button size="small" disabled={runLoading || displayedRun.runId !== runId} onClick={event => reloadRun(event.currentTarget)}>刷新运行</Button>
          </div>}
        </div>}
        {snapshot && displayedRun ? <>
          {displayedRun.runId !== runId ? <Alert type="warning" showIcon message={`当前选择 ${runId}，下方仍为运行 ${displayedRun.runId} 的上次结果；未应用到画布`} /> : null}
          {comparison === 'VERSION_MISMATCH' ? <Alert type="warning" showIcon message={`历史版本 v${snapshot.template.version} 与当前草稿 v${document.version} 不同；仅展示历史事实，不应用到画布`} /> : null}
          {comparison === 'CONTENT_MISMATCH' ? <Alert type="warning" showIcon message="相同版本的草稿内容已变化；下方是运行绑定模板的历史事实，不应用到画布" /> : null}
          {comparison === 'FLOW_MISMATCH' ? <Alert type="warning" showIcon message="历史模板与当前流程不同；不应用到画布" /> : null}
          {overlay ? <Typography.Text type="secondary">历史模板与当前草稿内容一致，画布已显示该次运行路径。历史数据不会写入草稿。</Typography.Text> : null}
          <RunSnapshotFacts key={displayedRun.runId} snapshot={snapshot} selectedNodeKey={selectedNodeKey} onFocusNode={overlay ? onFocusNode : undefined} />
        </> : !runLoading && !runError ? <Typography.Text type="secondary">选择一次运行开始检查</Typography.Text> : null}
      </div>
    </aside>
  ) : null;
  const panelContainer = opened ? getPanelContainer?.() : undefined;
  return (
    <div>
      <Button ref={historyTrigger} type="text" icon={<HistoryOutlined aria-hidden="true" />} aria-expanded={opened}
        className="workflow-run-inspector-trigger" onClick={() => opened ? closeHistory() : setOpened(true)}>
        检查历史运行
      </Button>
      {panel ? <ConfigProvider theme={workflowCozeTheme}>
        {panelContainer ? createPortal(panel, panelContainer) : panel}
      </ConfigProvider> : null}
    </div>
  );
}

function RunSnapshotFacts({ snapshot, selectedNodeKey, onFocusNode }: {
  snapshot: RunSnapshot; selectedNodeKey?: string; onFocusNode?: (nodeKey: string) => void;
}) {
  const { runtime, template } = snapshot;
  const [nodeKey, setNodeKey] = useState(selectedNodeKey ?? runtime.nodeRuns[0]?.nodeKey ?? '');
  const [selectedRecord, setSelectedRecord] = useState('');
  const nodeRuns = runtime.nodeRuns.filter(node => node.nodeKey === nodeKey);
  const nodeRunId = nodeRuns.some(node => node.nodeRunId === selectedRecord) ? selectedRecord : nodeRuns[0]?.nodeRunId;
  const [detail, setDetail] = useState<WorkflowRunNodeDetail>();
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState(false);
  const [detailRetry, setDetailRetry] = useState(0);
  const detailActions = useInspectorActions(detailLoading);
  const detailTitle = useRef<HTMLSpanElement>(null);

  function retryNode(trigger: HTMLElement) {
    detailActions.begin(trigger, () => detailTitle.current);
    setDetailLoading(true);
    setDetailError(false);
    setDetailRetry(value => value + 1);
  }

  useEffect(() => {
    if (selectedNodeKey) { setNodeKey(selectedNodeKey); setSelectedRecord(''); }
  }, [selectedNodeKey]);
  useEffect(() => {
    if (!nodeRunId) {
      setDetail(undefined); setDetailLoading(false); setDetailError(false);
      return;
    }
    let cancelled = false;
    setDetailLoading(true); setDetailError(false);
    void getWorkflowRunNodeDetail(runtime.run.runId, nodeRunId).then(result => {
      if (cancelled) return;
      if (result.nodeRun.runId !== runtime.run.runId || result.nodeRun.nodeRunId !== nodeRunId) throw new Error('Unexpected workflow node');
      setDetail(result);
    }).catch(() => { if (!cancelled) setDetailError(true); })
      .finally(() => { if (!cancelled) setDetailLoading(false); });
    return () => { cancelled = true; };
  }, [runtime, nodeRunId, detailRetry]);

  const nodeOptions = [...new Set([...template.nodes.map(node => node.nodeKey), ...runtime.nodeRuns.map(node => node.nodeKey), nodeKey])].filter(Boolean);
  return <div className="workflow-run-inspector-facts" {...detailActions.group}>
    <div className="workflow-run-inspector-toolbar">
      <div className="workflow-run-inspector-field"><span>历史节点</span>
        <Select aria-label="历史节点" value={nodeKey || undefined} style={{ width: '100%' }} showSearch optionFilterProp="label"
          placeholder="选择历史节点" notFoundContent="暂无历史节点" options={nodeOptions.map(key => ({ value: key, label: `${template.nodes.find(node => node.nodeKey === key)?.nodeName ?? key} · ${key}` }))}
          onChange={next => { setNodeKey(next); setSelectedRecord(''); }} />
      </div>
      <div className="workflow-run-inspector-field"><span>节点执行记录</span>
        <Select aria-label="节点执行记录" value={nodeRunId || undefined} disabled={!nodeRuns.length} showSearch optionFilterProp="label" style={{ width: '100%' }}
          placeholder={nodeRuns.length ? '选择节点执行记录' : '该历史节点暂无执行记录'} notFoundContent="暂无执行记录"
          options={nodeRuns.map(node => ({ value: node.nodeRunId, label: `${node.nodeRunId} · ${nodeRunOptionLabel(node)}` }))} onChange={setSelectedRecord} />
      </div>
      {onFocusNode && nodeKey ? <Button size="small" onClick={() => onFocusNode(nodeKey)}>定位画布节点</Button> : null}
    </div>
    {runtime.nodeRunsTruncated ? <Alert type="info" showIcon message="运行摘要中的节点记录已截断；此处仅列出服务端返回的记录" /> : null}
    {detailLoading && nodeRunId ? <Typography.Text role="status">正在读取节点记录 {nodeRunId}…</Typography.Text> : null}
    {detailError && nodeRunId ? <Alert type="error" showIcon message={`节点记录 ${nodeRunId} 读取失败${detail ? '，已保留上次详情' : '，请重试'}`} action={<Button size="small" ref={detailActions.retry} onClick={event => retryNode(event.currentTarget)}>重试节点</Button>} /> : null}
    {detail && nodeRunId ? <div className="workflow-run-inspector-node-detail">
      {detail.nodeRun.nodeRunId !== nodeRunId ? <Alert type="warning" showIcon message={`下方保留节点 ${detail.nodeRun.nodeKey} / ${detail.nodeRun.nodeRunId} 的上次详情，尚非当前选择的结果`} /> : null}
      <Space wrap>
        <Typography.Text strong role="heading" aria-level={6} tabIndex={-1} ref={detailTitle}>历史节点详情：{detail.nodeRun.nodeKey} / {detail.nodeRun.nodeRunId}</Typography.Text>
        <StatusTag tone={nodeRunStatusTone(detail.nodeRun.status)}>{detail.nodeRun.status}</StatusTag>
        <Typography.Text>执行路径：{detail.nodeRun.iterationPath}</Typography.Text>
      </Space>
      <div className="workflow-run-inspector-data-grid">
        <JsonFact title="节点输入" value={detail.nodeRun.inputRefs} />
        <JsonFact title={detail.nodeRun.nodeType === 'HTTP' ? 'HTTP 请求结果' : '节点输出'}
          value={detail.nodeRun.nodeType === 'HTTP' ? httpNodeResult(detail.nodeRun.outputRefs) ?? {} : detail.nodeRun.outputRefs} />
      </div>
      {Object.keys(detail.nodeRun.error).length ? <JsonFact title="节点失败信息" value={detail.nodeRun.error} /> : null}
      <Typography.Text strong>执行尝试</Typography.Text>
      {!detail.attempts.length ? <Typography.Text type="secondary">暂无执行尝试记录</Typography.Text> : detail.attempts.map(attempt => <div className="workflow-run-inspector-attempt" key={attempt.attemptId}>
        <Space wrap><Typography.Text strong>Attempt #{attempt.attemptNo}</Typography.Text><Tag>{attempt.status}</Tag><span>耗时：{formatWorkflowAttemptDuration(attempt.startedAt, attempt.completedAt)}</span></Space>
        <Typography.Text type="secondary">{attempt.attemptId} · {attempt.executorType}{attempt.executorRef ? ` / ${attempt.executorRef}` : ''}</Typography.Text>
        <Typography.Text type="secondary">开始 {formatDateTime(attempt.startedAt)} · 结束 {formatDateTime(attempt.completedAt)}</Typography.Text>
        <Typography.Text>输入摘要：{attempt.inputDigest}</Typography.Text>
        {Object.keys(attempt.result).length ? <JsonFact title="尝试结果" value={attempt.result} /> : null}
        {Object.keys(attempt.error).length ? <JsonFact title="尝试失败信息" value={attempt.error} /> : null}
      </div>)}
      {detail.attemptsTruncated ? <Typography.Text type="warning">执行尝试已截断，仅展示已返回记录</Typography.Text> : null}
    </div> : null}
    <RunEventFacts runtime={runtime} />
  </div>;
}

function RunEventFacts({ runtime }: { runtime: WorkflowRunRuntime }) {
  const { runId } = runtime.run;
  const [page, setPage] = useState<WorkflowRunEventPage>({ events: [], nextSequence: 0, hasMore: false });
  const cursor = useRef(0);
  const [retry, setRetry] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const actions = useInspectorActions(loading);
  const title = useRef<HTMLSpanElement>(null);

  function more(trigger: HTMLElement) {
    const firstNewIndex = page.events.length;
    actions.begin(trigger, () => {
      const summaries = actions.group.ref.current?.querySelectorAll<HTMLElement>('summary');
      return summaries?.[firstNewIndex] ?? summaries?.[firstNewIndex - 1] ?? title.current;
    });
    setLoading(true);
    setError(false);
    setRetry(value => value + 1);
  }

  useEffect(() => {
    let cancelled = false;
    setLoading(true); setError(false);
    void getWorkflowRunEvents(runId, cursor.current, 50).then(result => {
      if (cancelled) return;
      cursor.current = result.nextSequence;
      setPage(current => ({ ...result, events: mergeWorkflowRunEvents(current.events, result.events) }));
    }).catch(() => { if (!cancelled) setError(true); })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [runId, runtime, retry]);
  return <div className="workflow-run-inspector-events" {...actions.group}>
    <Typography.Text strong role="heading" aria-level={6} tabIndex={-1} ref={title}>运行事件 · {runId}</Typography.Text>
    {page.events.map(event => <details key={event.sequence}>
      <summary>#{event.sequence} {event.eventType} · {formatDateTime(event.occurredAt)}</summary>
      <pre>{JSON.stringify(event.payload, null, 2)}</pre>
    </details>)}
    {!page.events.length && !loading && !error ? <Typography.Text type="secondary">暂无事件</Typography.Text> : null}
    {error ? <Alert type="error" showIcon message={page.events.length ? '事件读取失败，已有事件已保留' : '事件读取失败，请重试'} action={<Button size="small" ref={actions.retry} onClick={event => more(event.currentTarget)}>重试事件</Button>} /> : null}
    {loading ? <Spin size="small" aria-label="正在读取事件" /> : null}
    {page.hasMore && !error ? <Button size="small" disabled={loading} onClick={event => more(event.currentTarget)}>加载更多事件</Button> : null}
  </div>;
}

function httpNodeResult(raw: Record<string, unknown>): WorkflowHttpNodeResult | undefined {
  const { outcome, statusCode, durationMillis, responseDigest } = raw;
  if (outcome !== 'SUCCEEDED' && outcome !== 'HTTP_REJECTED' && outcome !== 'NOT_SENT' && outcome !== 'UNKNOWN') return undefined;
  return {
    outcome,
    ...(typeof statusCode === 'number' && Number.isInteger(statusCode) && statusCode >= 100 && statusCode <= 599 ? { statusCode } : {}),
    ...(typeof durationMillis === 'number' && Number.isSafeInteger(durationMillis) && durationMillis >= 0 ? { durationMillis } : {}),
    ...(typeof responseDigest === 'string' && /^[a-f0-9]{64}$/.test(responseDigest) ? { responseDigest } : {})
  };
}

function JsonFact({ title, value }: { title: string; value: Record<string, unknown> }) {
  return <div className="workflow-run-inspector-json"><Typography.Text strong>{title}</Typography.Text><pre>{JSON.stringify(value, null, 2)}</pre></div>;
}
