import { Alert, Button, Card, Empty, Space, Spin, Tag, Typography } from 'antd';
import { memo, useEffect, useState, type RefObject } from 'react';
import type { useMessageScroll } from '../../shared/hooks/useMessageScroll';
import type { AgentConversationRun, AgentMessageDetail, AgentRunStatus } from '../../entities/agent/types';
import { AgentApprovalDecisionDrawer } from './AgentApprovalDecisionDrawer';
import { agentMessageText } from './agentMessageText';
import type { useAgentConversationMessages } from './useAgentConversationMessages';

const statusLabels: Record<AgentRunStatus, string> = {
  QUEUED: '排队中', RUNNING: '执行中', WAITING_APPROVAL: '等待审批', CANCEL_REQUESTED: '正在取消',
  CANCELLED: '已取消', SUCCEEDED: '已完成', FAILED: '执行失败', EXPIRED: '已超时'
};
const phaseLabels = { CONTEXT: '准备上下文', MODEL: '模型处理中', TOOL: '执行工具' } as const;

type TimelineProps = {
  history: ReturnType<typeof useAgentConversationMessages>;
  canReadApproval?: boolean;
  canDecide?: boolean;
  onTrace?: (runId: string, opener: HTMLElement) => void;
  onDecided?: () => void | Promise<void>;
};

function Message({ message }: { message: AgentMessageDetail }) {
  return <Card size="small" data-message-id={message.messageId} title={message.role === 'USER' ? '你' : 'Agent'}>
    <div style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
      {message.contentAvailable ? agentMessageText(message) : message.safeSummary || '正文已不可用'}
    </div>
    {!message.contentAvailable ? <Typography.Text type="secondary">正文当前不可读取，仅显示摘要。</Typography.Text> : null}
  </Card>;
}

type TimelineViewport = { id: string; scroll: ReturnType<typeof useMessageScroll> };

export function AgentConversationTimeline({ viewport, ...props }: TimelineProps & { viewport?: TimelineViewport }) {
  const { history } = props;
  const notices = <>
    {history.error ? <Alert message={history.error} type="error" showIcon /> : null}
    {history.olderError && history.olderError !== history.error
      ? <Alert message={history.olderError} type="error" showIcon /> : null}
    {history.connection === 'reconnecting' ? <Typography.Text type="secondary" role="status">正在重连实时更新…</Typography.Text> : null}
    {history.connection === 'disconnected' || history.connection === 'unavailable'
      ? <Alert type="warning" message="实时更新已断开，可刷新查看最新状态。" /> : null}
    {history.assistantContentUnavailable ? <Alert type="warning" message="部分回答正文当前不可读取，可刷新重试。" /> : null}
  </>;
  const turns = <ConversationTurns {...props} region={viewport?.scroll.timeline} holdPosition={viewport?.scroll.holdPosition} />;
  if (!viewport) return <Space direction="vertical" size={12} style={{ width: '100%' }}>{notices}{turns}</Space>;
  const { id, scroll } = viewport;
  return <>
    {notices}
    <section id={id} ref={scroll.timeline} tabIndex={0} aria-label="对话记录" className="agent-conversation-history"
      aria-busy={history.loading || history.loadingOlder} onScroll={scroll.onScroll}>
      <div ref={scroll.list}>{turns}</div>
    </section>
  </>;
}

const ConversationTurns = memo(function ConversationTurns({
  history, canReadApproval, canDecide, onTrace, onDecided, region, holdPosition
}: TimelineProps & { region?: RefObject<HTMLElement>; holdPosition?: () => void }) {
  const { messages, head, runs } = history;
  const [approval, setApproval] = useState<{ threadId: string; approvalId: string }>();
  const approvalReadable = canReadApproval && history.approvalReadAllowed;
  const selectedApproval = approvalReadable && approval?.threadId === head?.threadId ? approval?.approvalId : undefined;
  const pendingApprovalRun = approvalReadable && head?.approvalReadAllowed && head.latestRun?.status === 'WAITING_APPROVAL'
    ? head.latestRun : undefined;

  useEffect(() => {
    if (!selectedApproval) setApproval(undefined);
  }, [selectedApproval]);

  const turnById = new Map(runs.map((run) => [run.runId, run]));
  if (head?.latestRun) turnById.set(head.latestRun.runId, head.latestRun);
  const runByInput = new Map<string, AgentConversationRun>();
  const runByOutput = new Map<string, AgentConversationRun>();
  for (const run of turnById.values()) {
    runByInput.set(run.inputMessageId, run);
    if (run.finalMessageId) runByOutput.set(run.finalMessageId, run);
  }
  const messageById = new Map(messages.map((message) => [message.messageId, message]));
  const displayedRuns = new Set<string>();
  const timeline = messages.flatMap((message) => {
    const run = message.role === 'USER' ? runByInput.get(message.messageId) : runByOutput.get(message.messageId);
    if (!run) return [<Message key={message.messageId} message={message} />];
    if (displayedRuns.has(run.runId)) return [];
    displayedRuns.add(run.runId);
    return [renderTurn(run)];
  });
  for (const run of turnById.values()) {
    if (!displayedRuns.has(run.runId)) timeline.push(renderTurn(run));
  }

  function renderTurn(run: AgentConversationRun) {
    const input = messageById.get(run.inputMessageId);
    const output = run.finalMessageId ? messageById.get(run.finalMessageId) : undefined;
    const phase = run.status === 'RUNNING' && run.phase ? phaseLabels[run.phase] : undefined;
    return <section key={`run-${run.runId}`} aria-label={`运行 ${run.runId}`}>
      <Space direction="vertical" size={8} style={{ width: '100%' }}>
        {input ? <Message message={input} /> : null}
        <Space size={4} wrap>
          <div role="status">
            <Tag>{statusLabels[run.status]}</Tag>
            {phase ? <Typography.Text type="secondary">{phase}</Typography.Text> : null}
          </div>
          {onTrace ? <Button size="small" type="link" aria-label={`查看运行轨迹 ${run.runId}`}
            onClick={event => onTrace(run.runId, event.currentTarget)}>查看完整运行轨迹</Button> : null}
        </Space>
        {run.safeErrorCode && run.status !== 'SUCCEEDED'
          ? <Alert type="warning" message={`运行未能完成：${run.safeErrorCode}`} /> : null}
        {run.status === 'SUCCEEDED' && !run.finalMessageId
          ? <Alert type="warning" message="运行已结束，但最终结果当前不可用" /> : null}
        {pendingApprovalRun?.runId === run.runId && pendingApprovalRun.approvalIds.length ? <Space size={4} wrap>
          {pendingApprovalRun.approvalIds.map((approvalId) => <Button key={approvalId} size="small" onClick={() => {
            if (head) setApproval({ threadId: head.threadId, approvalId });
          }}>查看待审批 {approvalId}</Button>)}
        </Space> : null}
        {output ? <Message message={output} /> : null}
      </Space>
    </section>;
  }

  return <Space direction="vertical" size={12} style={{ width: '100%' }}>
    {history.cursor ? <Button loading={history.loadingOlder} disabled={history.loading}
      onClick={(event) => {
        holdPosition?.();
        if (event.currentTarget === document.activeElement) region?.current?.focus({ preventScroll: true });
        void history.loadOlder();
      }}>{history.olderError ? '重新加载更早消息' : '加载更早消息'}</Button> : null}
    {history.loading && !timeline.length ? <Spin aria-label="正在加载会话" /> : null}
    {!history.loading && !history.error && !timeline.length ? <Empty description="暂无消息" /> : null}
    {timeline}
    {selectedApproval ? <AgentApprovalDecisionDrawer key={selectedApproval} open approvalId={selectedApproval}
      approvalPending={pendingApprovalRun?.approvalIds.includes(selectedApproval) === true}
      canDecide={canDecide === true} onClose={() => setApproval(undefined)} onDecided={async () => {
        await history.refresh();
        await onDecided?.();
      }} /> : null}
  </Space>;
});
