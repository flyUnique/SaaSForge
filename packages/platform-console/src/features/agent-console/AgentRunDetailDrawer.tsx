import { formatDateTime } from '../../shared/utils/dateTime';
import { formatJsonPreview } from '../../shared/utils/jsonFormatting';
import { JsonNumberPrecisionError } from '../../shared/utils/jsonNumber';
import { DuplicateJsonKeyError, parseJsonForSubmission } from '../../shared/utils/jsonSource';
import { useFeedback } from '../../shared/design/useFeedback';
import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useNarrowContainer } from '../../shared/hooks/useNarrowContainer';
import { Alert, Button, Card, Descriptions, Input, Modal, Space, Tag, Timeline, Typography } from 'antd';
import { type ComponentRef, useEffect, useId, useMemo, useRef, useState } from 'react';

import type { AiInvocationDebug } from '../../entities/ai/types';
import type { AgentRunEvent, AgentRunReplay } from '../../entities/agent/types';
import { getAiInvocationDebug } from '../../shared/api/aiInvocationApi';
import { listAgentRunReplays } from '../../shared/api/agentApi';
import { useAuth } from '../auth/AuthProvider';
import { canReadAgentResource } from '../permissions/agentResourceAccess';
import { useAgentRunEvents } from './useAgentRunEvents';
import { useAgentRunInvocations } from './useAgentRunInvocations';
import { useAgentRunReplay } from './useAgentRunReplay';
import { AgentRunComparison } from './AgentRunComparison';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { usePermission } from '../permissions/usePermission';
import { isAgentRunActive, useAgentRunPolling, useObservedRun, type RunStatusObserver } from './useAgentRunPolling';

type AgentRunDetailDrawerProps = {
  runId?: string;
  returnFocusTo?: DrawerFocusReturnTarget;
  onClose: () => void;
  onRunStatus?: RunStatusObserver;
  onConversation: (threadId: string, runId: string) => void;
};

export function AgentRunDetailDrawer(props: AgentRunDetailDrawerProps) {
  const auth = useAuth();
  const canReplay = usePermission(['agent:run:replay']);
  if (!props.runId || !auth.me || !canReadAgentResource(auth, 'agent:run')) return null;
  const canInspect = canReadAgentResource(auth, 'ai:invocation');
  const { app, tenant, principal } = auth.me;
  const target = [app.appId, tenant.tenantId, principal.principalType, principal.principalId, props.runId].join(':');
  const key = JSON.stringify([auth.sessionVersion, target, canInspect, canReplay]);
  return <AgentRunDetailDrawerContent key={key} {...props} runId={props.runId} target={target}
    principalId={principal.principalId} canInspect={canInspect} canReplay={canReplay} />;
}

function AgentRunDetailDrawerContent({
  runId,
  returnFocusTo,
  onClose,
  onConversation,
  onRunStatus,
  target,
  principalId,
  canInspect,
  canReplay
}: AgentRunDetailDrawerProps & { runId: string; target: string; principalId: string; canInspect: boolean; canReplay: boolean }) {
  const { ref, narrow } = useNarrowContainer(600);
  const columns = narrow ? 1 : 2;
  const debugRequest = useRef<AbortController>();
  const { message } = useFeedback();
  const { detail, error, refresh } = useAgentRunPolling(Boolean(runId), runId);
  const selectedId = detail?.run.runId;
  useObservedRun(selectedId === runId ? detail?.run : undefined, onRunStatus);
  const terminal = !!detail && !isAgentRunActive(detail.run.status);
  const { events, error: eventError, busy: loadingEvents, more, mode, label, loadMore } = useAgentRunEvents(selectedId, !terminal);
  const invocations = useAgentRunInvocations(canInspect ? selectedId : undefined, terminal);
  const [relatedError, setRelatedError] = useState<string>();
  const [debug, setDebug] = useState<AiInvocationDebug>();
  const [debugStatus, setDebugStatus] = useState<
    { invocationId: string; pending: true } | { invocationId: string; pending: false; error: string }
  >();
  const debugFocus = useDrawerFocusReturn(Boolean(debug));
  const [replays, setReplays] = useState<AgentRunReplay[]>([]);
  const [comparison, setComparison] = useState<AgentRunReplay>();
  const [forkOpen, setForkOpen] = useState(false);
  const [forkInput, setForkInput] = useState('');
  const forkField = useRef<ComponentRef<typeof Input.TextArea>>(null);
  const forkErrorId = useId();
  const replay = useAgentRunReplay({ runId, target, principalId, terminal, allowed: canReplay, onAccepted });
  const pendingFork = replay.pending?.mode === 'FORK';
  const forkEditor = useEditorInteraction({
    open: forkOpen,
    identity: runId,
    busy: replay.busy,
    onClose: () => { setForkOpen(false); setForkInput(''); if (!pendingFork) replay.clearError(); }
  });

  useEffect(() => {
    setReplays([]);
    setRelatedError(undefined);
    setComparison(undefined);
    setDebug(undefined);
    setDebugStatus(undefined);
    if (!selectedId) return;
    const controller = new AbortController();
    const load = async () => {
      try {
        const items = await listAgentRunReplays(selectedId, controller.signal);
        if (controller.signal.aborted) return;
        const ids = new Set(items.map(item => item.replayId));
        setReplays(current => [...current.filter(item => !ids.has(item.replayId)), ...items]);
      } catch (caught) {
        if (!controller.signal.aborted) setRelatedError(resolveError(caught, '重放记录读取失败'));
      }
    };
    void load();
    return () => {
      controller.abort();
      debugRequest.current?.abort();
    };
  }, [selectedId]);

  const invocationStep = useMemo(() => correlateInvocationSteps(events), [events]);

  async function openDebug(invocationId: string, opener: HTMLElement) {
    if (!canInspect || !selectedId) return;
    debugFocus.captureOpener(opener);
    debugRequest.current?.abort();
    const controller = new AbortController();
    debugRequest.current = controller;
    setDebugStatus({ invocationId, pending: true });
    try {
      const result = await getAiInvocationDebug(invocationId, controller.signal);
      if (result.invocation.bizType !== 'AGENT_RUN' || result.invocation.bizId !== selectedId) {
        throw new Error('调试记录与当前运行不一致');
      }
      if (result.invocation.invocationId !== invocationId) throw new Error('调试记录与当前调用不一致');
      if (!controller.signal.aborted) {
        setDebugStatus(undefined);
        setDebug(result);
      }
    } catch (caught) {
      if (!controller.signal.aborted) {
        setDebugStatus({ invocationId, pending: false, error: resolveError(caught, 'AI 调试详情加载失败') });
      }
    }
  }

  function renderDebugAction(invocationId: string) {
    const status = debugStatus?.invocationId === invocationId ? debugStatus : undefined;
    return (
      <Space direction="vertical" size={4}>
        <Button type="link" loading={status?.pending} onClick={event => void openDebug(invocationId, event.currentTarget)}>
          调试
        </Button>
        {status && !status.pending && <Typography.Text type="danger" role="alert">{status.error}</Typography.Text>}
      </Space>
    );
  }

  function onAccepted(result: AgentRunReplay, recovered: boolean) {
    setReplays(current => [result, ...current.filter(item => item.replayId !== result.replayId)]);
    setComparison(result);
    forkEditor.markClean();
    setForkOpen(false);
    setForkInput('');
    message.success(recovered ? '已找到原运行回执' : result.mode === 'REPLAY' ? '已创建独立重放 Run' : '已创建输入分叉 Run');
  }

  function reportForkError(error: string) {
    forkEditor.setError(error);
    forkField.current?.focus();
  }

  function submitFork() {
    if (pendingFork && !replay.missing) { void replay.check(); return; }
    const input = forkInput.trim();
    if (!input) {
      reportForkError('请输入分叉后的用户输入');
      return;
    }
    let content: unknown = input;
    try { content = parseJsonForSubmission(input); }
    catch (caught) {
      // Only unstructured text is eligible for the plain-text fallback.
      if (!(caught instanceof SyntaxError)) {
        reportForkError(caught instanceof DuplicateJsonKeyError ? 'JSON 字段名重复，请调整后重试。'
          : caught instanceof JsonNumberPrecisionError ? caught.message : '无法读取这段 JSON，请检查嵌套层级。');
        return;
      }
    }
    if (content === null) { reportForkError('分叉输入不能为 null。若要发送这段文字，请输入 "null"。'); return; }
    forkEditor.setError(undefined);
    void replay.submit(content);
  }

  return (
    <>
      <Drawer title="Agent Run 详情" open={Boolean(runId)} returnFocusTo={returnFocusTo} width={detail && comparison ? 960 : 736}
        closable={!replay.busy} maskClosable={!replay.busy} keyboard={!replay.busy}
        onClose={() => void forkEditor.discard(onClose)} destroyOnHidden>
        <Space ref={ref} direction="vertical" size={16} style={{ width: '100%', overflowWrap: 'anywhere' }}>
          {error ? <Alert type="error" message={error} action={<Button onClick={refresh}>重新读取运行</Button>} /> : null}
          {detail ? (
            <>
              {detail.result ? <Card size="small" title="已接受结果">
                <Descriptions bordered size="small" column={columns} layout={narrow ? 'vertical' : 'horizontal'}>
                  <Descriptions.Item label="最终消息">{detail.result.finalMessageId}</Descriptions.Item>
                  <Descriptions.Item label="模型记录">{detail.result.modelObservationId}</Descriptions.Item>
                  <Descriptions.Item label="状态版本">{detail.result.stateRevision}</Descriptions.Item>
                  <Descriptions.Item label="接受时间">{formatDateTime(detail.result.acceptedAt)}</Descriptions.Item>
                  <Descriptions.Item label="结果摘要" span={columns}>{detail.result.finalDigest}</Descriptions.Item>
                </Descriptions>
              </Card> : detail.run.status === 'SUCCEEDED'
                ? <Alert type="warning" message="运行已结束，但最终结果当前不可用" /> : null}
              <Card size="small">
                <Descriptions bordered size="small" column={columns} layout={narrow ? 'vertical' : 'horizontal'}>
                  <Descriptions.Item label="状态">{detail.run.status}</Descriptions.Item>
                  <Descriptions.Item label="实时事件">
                    <Tag color={mode === 'connected' ? 'green' : 'default'}>{label}</Tag>
                  </Descriptions.Item>
                  <Descriptions.Item label="Run ID">{detail.run.runId}</Descriptions.Item>
                  <Descriptions.Item label="Release">{detail.run.agentReleaseId}</Descriptions.Item>
                  <Descriptions.Item label="Trace" span={columns}>{detail.run.traceId ?? '-'}</Descriptions.Item>
                </Descriptions>
                <Space wrap style={{ marginTop: 12 }}>
                  <Button onClick={() => onConversation(detail.run.threadId, detail.run.runId)}>查看会话与最终回答</Button>
                  {terminal && !replay.pending && !replay.issue && <>
                    <Button disabled={!canReplay} loading={!forkOpen && replay.busy}
                      onClick={() => void replay.submit()}>重放此 Run</Button>
                    <Button disabled={!canReplay || replay.busy}
                      onClick={() => { replay.clearError(); setForkInput(''); setForkOpen(true); }}>修改输入后分叉</Button>
                  </>}
                </Space>
                {terminal && !canReplay && <div><Typography.Text type="secondary">
                  当前账号可查看已有记录，重放和分叉需要运行重放权限。
                </Typography.Text></div>}
              </Card>
              {replay.issue && !forkOpen && <SessionRecoveryWarning cause={replay.issue.cause} onRetry={replay.restore} />}
              {terminal && replay.pending && !forkOpen && <Alert type="warning" showIcon
                message={replay.missing ? '暂未查到受理记录' : pendingFork ? '分叉结果待核对' : '重放结果待核对'}
                description={<Space direction="vertical">
                  <span>{replay.missing ? '可稍后再核对，或沿用原请求标识重试。' : '核对只查询受理记录，不会再次创建运行。'}</span>
                  <Space wrap>
                    <Button loading={replay.busy} onClick={() => void replay.check()}>
                      {pendingFork ? '核对分叉结果' : '核对重放结果'}
                    </Button>
                    {replay.missing && <Button disabled={replay.busy}
                      onClick={() => pendingFork ? setForkOpen(true) : void replay.submit()}>
                      {pendingFork ? '重新输入后重试' : '按原请求重试'}
                    </Button>}
                    <Button disabled={replay.busy} onClick={() => void replay.discard()}>移除核对记录</Button>
                  </Space>
                </Space>} />}
              {replay.error && !forkOpen && <Alert type="error" showIcon message={replay.error} />}
              <DataTableShell
                recordLayout={{ title: 'stepNo', showTitleLabel: true, status: 'status' }}
                title="Steps"
                columns={[
                  { title: '步骤', dataIndex: 'stepNo', width: 80 },
                  { title: '类型', dataIndex: 'type', width: 100 },
                  { title: '状态', dataIndex: 'status', width: 120 },
                  { title: '错误', dataIndex: 'safeErrorCode' }
                ]}
                dataSource={detail.steps.map((step) => ({ ...step, id: step.stepId }))}
              />
              {canInspect && <DataTableShell
                recordLayout={{ title: 'model', status: 'status', fields: ['invocationId', 'step'] }}
                title={`模型调用 · ${invocations.calls?.items.length ?? 0}`}
                toolbar={<Button onClick={invocations.refresh} loading={invocations.busy}>刷新模型调用</Button>}
                loading={invocations.busy && !invocations.calls}
                columns={[
                  { title: '调用 ID', dataIndex: 'invocationId' },
                  { title: 'Step', key: 'step', render: (_, item) => invocationStep.get(item.invocationId) ?? '-' },
                  { title: '状态', dataIndex: 'status' },
                  { title: '模型', key: 'model', render: (_, item) => `${item.providerCode} / ${item.modelName}` },
                  { title: '尝试', dataIndex: 'attemptCount', width: 70 },
                  { title: '操作', key: 'actions', render: (_, item) => renderDebugAction(item.invocationId) }
                ]}
                dataSource={(invocations.calls?.items ?? []).map((item) => ({ ...item, id: item.invocationId }))}
                emptyText={invocations.error ? '未能读取模型调用' : '当前 Run 尚无模型调用'}
              />}
              {invocations.error && <Alert type="warning" message={invocations.error} />}
              {invocations.calls?.hasNext && <Button loading={invocations.busy} onClick={invocations.next}>
                加载更多模型调用
              </Button>}
              <DataTableShell
                recordLayout={{ title: 'capabilityCode', status: 'status' }}
                title="Tool Calls"
                columns={[
                  { title: '能力', dataIndex: 'capabilityCode' },
                  { title: '状态', dataIndex: 'status' },
                  { title: '审批', dataIndex: 'approvalId' }
                ]}
                dataSource={detail.toolCalls.map((tool) => ({ ...tool, id: tool.toolCallId }))}
              />
            </>
          ) : null}
          {replays.length ? (
            <DataTableShell
              recordLayout={{ title: 'mode', showTitleLabel: true, fields: ['sourceRunId', 'replayRunId'] }}
              title="重放与分叉"
              columns={[
                { title: '模式', dataIndex: 'mode' },
                { title: '源 Run', dataIndex: 'sourceRunId' },
                { title: '新 Run', dataIndex: 'replayRunId' },
                { title: '创建时间', dataIndex: 'createdAt', render: formatDateTime },
                { title: '操作', key: 'actions', render: (_, item) => <Button type="link" onClick={() => setComparison(item)}>对比</Button> }
              ]}
              dataSource={replays.map((item) => ({ ...item, id: item.replayId }))}
            />
          ) : null}
          {detail && comparison && <AgentRunComparison key={comparison.replayId} selected={detail} pair={comparison}
            selectedCalls={canInspect ? invocations : undefined} />}
          {relatedError ? <Alert type="warning" message="部分关联调试数据暂不可见" description={relatedError} /> : null}
          {eventError ? <Alert type="warning" message="事件列表暂不可见" description={eventError} /> : null}
          <DataTableShell
            recordLayout={{ title: 'eventType', fields: ['sequence', 'createdAt'] }}
            title={`Events · 已加载 ${events.length}`}
            loading={loadingEvents}
            columns={[
              { title: '顺序', dataIndex: 'sequence', width: 80 },
              { title: '事件', dataIndex: 'eventType', width: 220 },
              { title: '时间', dataIndex: 'createdAt', width: 190, render: formatDateTime },
              { title: '内容', key: 'content', render: (_, event) => <pre style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{JSON.stringify(event.safePayload)}</pre> }
            ]}
            dataSource={events.map((event) => ({ ...event, id: event.eventId }))}
          />
          {mode !== 'stopped' && (eventError || more) ? (
            <Button block loading={loadingEvents} onClick={loadMore}>
              {eventError ? '重试事件' : '加载更多事件'}
            </Button>
          ) : null}
        </Space>
      </Drawer>
      <Modal title="修改用户输入后分叉" open={forkOpen} confirmLoading={forkEditor.pending}
        maskClosable={!forkEditor.pending} keyboard={!forkEditor.pending} closable={!forkEditor.pending}
        cancelButtonProps={{ disabled: forkEditor.pending }}
        okButtonProps={{ disabled: !!replay.issue }} onOk={submitFork} onCancel={() => void forkEditor.close()}
        okText={pendingFork ? replay.missing ? '按原请求重试' : '核对分叉结果' : '创建分叉 Run'} cancelText="取消">
        <Alert type={pendingFork ? 'warning' : 'info'} showIcon style={{ marginBottom: 12 }}
          message={!pendingFork ? '新运行使用原发布版本，支持纯文本或 JSON。'
            : replay.missing ? '暂未查到受理记录。请使用原输入重试，系统将沿用原请求标识。'
              : '分叉结果待核对。核对只读取回执，关闭将丢弃输入并保留核对记录。'} />
        {replay.issue && <SessionRecoveryWarning cause={replay.issue.cause} onRetry={replay.restore} />}
        {(forkEditor.error || replay.error) && <Alert id={forkErrorId} type="error" showIcon message={forkEditor.error ?? replay.error}
          style={{ marginBottom: 12 }} />}
        <Input.TextArea ref={forkField} aria-label="分叉运行输入" aria-invalid={Boolean(forkEditor.error)}
          aria-describedby={forkEditor.error ? forkErrorId : undefined} status={forkEditor.error ? 'error' : undefined}
          disabled={forkEditor.pending || (pendingFork && !replay.missing)} value={forkInput}
          onChange={(event) => {
            setForkInput(event.target.value);
            replay.clearError();
            forkEditor.setError(undefined);
            forkEditor.markDirty();
          }} rows={8}
          placeholder="输入新的用户消息" />
      </Modal>
      <Drawer title="AI 调试详情" open={Boolean(debug)} width={760} returnFocusTo={debugFocus.returnFocusTo}
        onClose={() => { debugRequest.current?.abort(); setDebug(undefined); }} destroyOnHidden>
        {debug ? <InvocationDebugPanel debug={debug} /> : null}
      </Drawer>
    </>
  );
}

function InvocationDebugPanel({ debug }: { debug: AiInvocationDebug }) {
  const { ref, narrow } = useNarrowContainer(600);
  return (
    <Space ref={ref} direction="vertical" size={16} style={{ width: '100%', overflowWrap: 'anywhere' }}>
      <Descriptions bordered size="small" column={narrow ? 1 : 2} layout={narrow ? 'vertical' : 'horizontal'}>
        <Descriptions.Item label="调用 ID">{debug.invocation.invocationId}</Descriptions.Item>
        <Descriptions.Item label="状态">{debug.invocation.status}</Descriptions.Item>
        <Descriptions.Item label="模型">{debug.invocation.modelName}</Descriptions.Item>
        <Descriptions.Item label="尝试">{debug.invocation.attemptCount}</Descriptions.Item>
      </Descriptions>
      <Payload title="安全摘要" value={debug.invocation.resultSummaryPayload} />
      <Payload title="脱敏上下文快照" value={debug.contextSnapshotPayload} />
      <Typography.Title level={5}>尝试时间线</Typography.Title>
      <Timeline items={debug.attempts.map((attempt) => ({
        color: attempt.status === 'SUCCEEDED' ? 'green' : attempt.status === 'RUNNING' ? 'blue' : 'red',
        children: `第 ${attempt.attemptNo} 次 · ${attempt.status} · ${attempt.durationMillis == null ? '执行中' : `${attempt.durationMillis} ms`}${attempt.safeErrorCode ? ` · ${attempt.safeErrorCode}` : ''}`
      }))} />
    </Space>
  );
}

function correlateInvocationSteps(events: AgentRunEvent[]) {
  const result = new Map<string, string>();
  events.forEach((event) => {
    if (event.eventType !== 'MODEL_TURN_ACCEPTED' || !event.safePayload || typeof event.safePayload !== 'object') return;
    const payload = event.safePayload as Record<string, unknown>;
    const invocationId = idText(payload.invocationId);
    const stepId = idText(payload.modelObservationId);
    if (invocationId && stepId) result.set(invocationId, stepId);
  });
  return result;
}

function idText(value: unknown) { return typeof value === 'string' ? value : typeof value === 'number' ? String(value) : undefined; }
function resolveError(error: unknown, fallback: string) { return error instanceof Error && error.message ? error.message : fallback; }
function Payload({ title, value }: { title: string; value?: string }) {
  const formatted = value && formatJsonPreview(value);
  return (
    <div>
      <Typography.Title level={5}>{title}</Typography.Title>
      {formatted ? <pre style={{ maxHeight: 320, overflow: 'auto', padding: 12, background: '#f6f8fa', borderRadius: 8, whiteSpace: 'pre-wrap' }}>{formatted}</pre>
        : <Alert type="info" message="暂无数据" />}
    </div>
  );
}
