import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { Alert, Button, Input, Space, Typography } from 'antd';
import { useEffect, useId, useRef, useState, useSyncExternalStore } from 'react';
import type { AgentRunSubmission } from '../../entities/agent/types';
import { createAgentThreadRun, getAgentThreadRunReceipt } from '../../shared/api/agentApi';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { useMessageScroll } from '../../shared/hooks/useMessageScroll';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { AgentConversationTimeline } from './AgentConversationTimeline';
import { useAgentConversationCancellation } from './useAgentConversationCancellation';
import { useAgentConversationMessages } from './useAgentConversationMessages';
import { agentContinuationBlocked, agentSendContent } from './agentSendConfirmation';
import { useAgentSendConfirmation } from './useAgentSendConfirmation';
import { AgentReceiptActions } from './AgentReceiptActions';
import { isAgentRunActive, useObservedRun, type RunStatusObserver } from './useAgentRunPolling';
import './AgentConversationDrawer.css';

export type AgentConversationDrawerProps = {
  open: boolean;
  threadId?: string;
  initialRunId?: string;
  canRead?: boolean;
  canRun: boolean;
  canCancel: boolean;
  canReadApproval?: boolean;
  canDecide?: boolean;
  readOnlyReason?: string;
  onClose: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
  onStartNew?: () => void;
  onTrace?: (runId: string, opener: HTMLElement) => void;
  onUpdated?: () => void | Promise<void>;
  onRunStatus?: RunStatusObserver;
  onApprovalDecided?: () => void | Promise<void>;
};

export function AgentConversationDrawer(props: AgentConversationDrawerProps) {
  const session = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  return <ConversationSession key={session} {...props} />;
}

function ConversationSession({
  open, threadId, initialRunId, canRead = true, canRun, canCancel, canReadApproval, canDecide,
  readOnlyReason, onClose, returnFocusTo, onStartNew, onTrace, onUpdated, onRunStatus, onApprovalDecided
}: AgentConversationDrawerProps) {
  const history = useAgentConversationMessages(open && canRead, threadId);
  const historyId = useId();
  const scroll = useMessageScroll(!open || !canRead || !history.head, history);
  const [text, setText] = useState('');
  const [error, setError] = useState<string>();
  const generation = useRef(0);
  const [submissionBlock, setSubmissionBlock] = useState<string>();
  const [receipt, setReceipt] = useState<AgentRunSubmission>();
  const resultRef = useRef<HTMLSpanElement>(null);
  const run = history.head?.latestRun;
  useObservedRun(open && canRead && history.head?.threadId === threadId ? run : undefined, onRunStatus);
  const purpose = history.head?.executionPurpose;
  const continuationReadOnly = readOnlyReason ?? (purpose === 'PREVIEW' ? '请在 Studio 预览中继续此会话。'
    : purpose === 'EVALUATION' ? '此会话由评估任务管理。' : undefined);
  const awaitingSnapshot = receipt?.threadId === threadId && receipt?.messageSequence !== undefined &&
    (!history.head || BigInt(history.head.lastMessageSequence) < BigInt(receipt.messageSequence));
  const active = awaitingSnapshot || (run !== undefined && isAgentRunActive(run.status));
  const blockCode = history.head?.continuationBlockCode ?? submissionBlock;
  const cancellation = useAgentConversationCancellation(open ? threadId : undefined, async () => {
    await history.refresh();
    await onUpdated?.();
  });
  const canContinue = !!threadId && canRun && !continuationReadOnly && !blockCode && !active && !history.loading;
  const canSend = canContinue && canRead && !!history.head;
  const canRetry = canContinue && (canRead || !history.head);
  const sending = useAgentSendConfirmation({
    target: open && threadId && canRun && !continuationReadOnly ? `thread:${threadId}` : undefined,
    canRetry,
    focusResult: () => resultRef.current?.focus(),
    readReceipt: ({ key }) => getAgentThreadRunReceipt(threadId!, key),
    post: (intent) => createAgentThreadRun(threadId!, { content: agentSendContent(intent), idempotencyKey: intent.key }),
    onAccepted: (result) => {
      const token = generation.current;
      setReceipt(result);
      setText('');
      void history.refresh();
      void Promise.resolve().then(() => onUpdated?.()).catch(() => {
        if (generation.current === token) setError('消息已提交，但列表刷新失败。可稍后刷新列表。');
      });
    },
    onRejected: (caught, intent) => {
      setText(current => current || intent.text);
      if (agentContinuationBlocked(caught.code)) setSubmissionBlock(caught.code);
      if (caught.code === 'AGENT_THREAD_BUSY') void history.refresh();
    }
  });

  useEffect(() => {
    generation.current += 1;
    setSubmissionBlock(undefined);
    setReceipt(undefined);
    setText(''); setError(undefined);
    return () => { generation.current += 1; };
  }, [open, threadId]);

  function submit(trigger: HTMLElement) {
    if (cancellation.isBusy() || sending.busy || sending.issue) return;
    if (!sending.pending && canSend && text.trim()) {
      setError(undefined);
      if (trigger === trigger.ownerDocument.activeElement) sending.inputRef.current?.focus({ preventScroll: true });
      void sending.send({ threadId, text: text.trim() });
    }
  }

  const canCompose = canRead && !continuationReadOnly;
  const inputDisabled = !canRun || cancellation.busy || !!sending.pending || !!sending.issue || !!blockCode;
  const errors = [...new Set([sending.error, cancellation.error, error].filter(Boolean))];
  return <Drawer title="Agent 对话" open={open} width={820} onClose={onClose} returnFocusTo={returnFocusTo} destroyOnHidden
    classNames={{ body: 'agent-conversation-body' }}>
    <div className="agent-conversation">
      {canRead ? <Space wrap>
        <Button onClick={() => { void history.refresh(); void sending.confirm(); }} disabled={history.loading}>刷新对话</Button>
        {history.head && !scroll.atTail ? <Button aria-controls={historyId} onClick={() => {
          scroll.timeline.current?.focus({ preventScroll: true });
          scroll.jumpToLatest();
        }}>跳到最新消息</Button> : null}
        {canCancel && !awaitingSnapshot && run && isAgentRunActive(run.status)
          ? <Button onClick={() => void cancellation.cancel(run.runId)}
            loading={cancellation.busy} disabled={sending.busy || run.status === 'CANCEL_REQUESTED'}>取消运行</Button> : null}
        {initialRunId && onTrace && history.head && initialRunId !== run?.runId && !history.runs.some(item => item.runId === initialRunId)
          ? <Button type="link" onClick={event => onTrace(initialRunId, event.currentTarget)}>查看所选运行轨迹</Button> : null}
      </Space> : <Alert type="warning" message="当前账号没有读取会话的权限" />}
      {sending.issue ? <SessionRecoveryWarning cause={sending.issue.cause} onRetry={sending.reload} /> : null}
      {errors.map((item) => <Alert key={`error:${item}`} message={item} type="error" showIcon />)}
      {receipt && (!canRead || awaitingSnapshot) ? <Typography.Text key="result" ref={resultRef} tabIndex={-1} type="secondary" role="status">
        {canRead ? '消息已提交，正在同步会话…' : '消息已提交'}
      </Typography.Text> : null}
      {canCompose && !inputDisabled && history.messages.length > 0
        ? <a className="console-skip-link" href="#agent-conversation-input" onClick={event => {
          event.preventDefault();
          sending.inputRef.current?.focus();
        }}>跳到输入框</a> : null}
      {canRead ? <AgentConversationTimeline key={threadId} history={history} viewport={{ id: historyId, scroll }}
        canReadApproval={canReadApproval} canDecide={canDecide} onTrace={onTrace} onDecided={onApprovalDecided} /> : null}
      {continuationReadOnly ? <Alert type="info" message={continuationReadOnly} /> : null}
      {canCompose && blockCode ? <Alert type="warning" message="此会话已无法继续"
        action={canRun && onStartNew ? <Button onClick={onStartNew} disabled={sending.busy}>新建会话</Button> : undefined} /> : null}
      <div className="agent-conversation-caption">
        {canCompose ? <label htmlFor="agent-conversation-input">继续输入</label> : null}
        <Typography.Text type="secondary">会话 {threadId}</Typography.Text>
      </div>
      {canCompose ? <>
        <Input.TextArea key="input" ref={sending.inputRef} id="agent-conversation-input" value={sending.pending?.text ?? text} rows={2}
          onChange={(event) => setText(event.target.value)} readOnly={sending.busy}
          disabled={inputDisabled}
          placeholder={active ? '当前运行结束后可继续对话' : '在本次会话中补充要求'} />
        {!sending.pending ? <Button autoInsertSpace={false} type="primary" aria-label="继续对话"
          aria-busy={sending.busy} loading={cancellation.busy || sending.busy}
          disabled={!!sending.issue || !canSend || !text.trim()} onClick={event => submit(event.currentTarget)}>继续对话</Button> : null}
      </> : null}
      {sending.pending ? <>
        <Typography.Text type="secondary" role="status">{sending.notice ?? '提交结果尚未确认。'}</Typography.Text>
        <AgentReceiptActions key="receipt" actionsRef={sending.actionsRef} checkLabel="核对消息结果" activity={sending.activity} disabled={cancellation.busy}
          onCheck={() => { if (!cancellation.isBusy()) void sending.confirm(); }}
          onRetry={canRetry ? () => { if (!cancellation.isBusy()) void sending.retry(); } : undefined} />
      </> : null}
    </div>
  </Drawer>;
}
