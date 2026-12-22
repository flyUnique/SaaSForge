import { Alert, Button, Space } from 'antd';
import { useEffect, useState } from 'react';
import type { ImMessage } from '../../entities/im/messages';
import type { ImDiagnostics } from '../../entities/im/operations';
import { imApi } from '../../shared/api/im/imApi';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useAbortableTask } from '../../shared/hooks/useAbortableTask';
import { ImMessageFeedback } from './ImMessageFeedback';
import { ImDiagnosticsSummary } from './ImDiagnosticsSummary';

type Props = {
  message: ImMessage;
  userId: string;
  canReadFeedback: boolean;
  canWriteFeedback: boolean;
  canReadDiagnostics: boolean;
};

export function ImMessageOperations({ message, userId, canReadFeedback, canWriteFeedback, canReadDiagnostics }: Props) {
  const answer = (message.role === 'BOT' || message.role === 'HUMAN') && !message.draft
    && message.contentStatus === 'AVAILABLE' && Boolean(message.content?.parts.some(part => part.kind !== 'ACTION'));
  const read = answer && canReadFeedback;
  const write = answer && canWriteFeedback;
  if (!read && !write && !canReadDiagnostics) return null;
  const authority = [userId, message.conversationId, message.id, message.role, message.contentStatus, read, write, canReadDiagnostics].join(':');
  return <MessageActions key={authority} message={message} userId={userId} canReadFeedback={read} canWriteFeedback={write} canReadDiagnostics={canReadDiagnostics} />;
}

function MessageActions({ message, userId, canReadFeedback, canWriteFeedback, canReadDiagnostics }: Props) {
  const [open, setOpen] = useState<{ kind: 'feedback' | 'diagnostics'; trigger: HTMLElement }>();
  const close = () => setOpen(undefined);
  return <Space wrap>
    {(canReadFeedback || canWriteFeedback) && <Button type="text" aria-haspopup="dialog"
      onClick={event => setOpen({ kind: 'feedback', trigger: event.currentTarget })}>评价回答</Button>}
    {canReadDiagnostics && <Button type="text" aria-haspopup="dialog"
      onClick={event => setOpen({ kind: 'diagnostics', trigger: event.currentTarget })}>消息诊断</Button>}
    {open && <DetailDrawer rootClassName="im-workbench im-drawer" title={open.kind === 'feedback' ? '回答评价' : '消息运行诊断'}
      open onClose={close} returnFocusTo={() => open.trigger} footer={<Button onClick={close}>关闭消息详情</Button>}>
      {open.kind === 'feedback'
        ? <ImMessageFeedback id={message.id} userId={userId} canRead={canReadFeedback} canWrite={canWriteFeedback} />
        : <MessageDiagnostics message={message} />}
    </DetailDrawer>}
  </Space>;
}

function MessageDiagnostics({ message }: { message: ImMessage }) {
  const diagnosticTask = useAbortableTask();
  const [diagnostics, setDiagnostics] = useState<ImDiagnostics>();
  function loadDiagnostics(append = false) {
    const previous = append ? diagnostics : undefined;
    if (!append) setDiagnostics(undefined);
    void diagnosticTask.run(async signal => {
      const next = await imApi.messageDiagnostics(message.id, { afterTool: previous?.tools.nextCursor ?? '0', limit: 20 }, signal);
      if (next.messageId !== message.id || next.conversationId !== message.conversationId || next.role !== message.role) {
        throw new Error('诊断与当前消息不匹配，请刷新后重试');
      }
      return next;
    }, next => setDiagnostics({
      ...next, tools: { ...next.tools, items: [...(previous?.tools.items ?? []), ...next.tools.items] }
    }), () => setDiagnostics(undefined));
  }
  useEffect(() => {
    loadDiagnostics();
    // A new detail view owns a fresh snapshot and aborts its request on unmount.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  return <>
    <Button disabled={diagnosticTask.busy} onClick={() => loadDiagnostics()}>刷新消息诊断</Button>
    {diagnosticTask.error && <Alert type="error" message={diagnosticTask.error} />}
    {diagnosticTask.busy && <p role="status">读取当前消息诊断中</p>}
    {diagnostics && <>
      <ImDiagnosticsSummary data={diagnostics} />
      {diagnostics.tools.nextCursor && <Button loading={diagnosticTask.busy} onClick={() => loadDiagnostics(true)}>加载更多工具调用</Button>}
    </>}
  </>;
}
