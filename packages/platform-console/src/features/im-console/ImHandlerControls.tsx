import { Alert, Button, Card, Space, Select } from 'antd';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ImConversation, ImDispatch, ImMember, ImMessage } from '../../entities/im/messages';
import { imApi } from '../../shared/api/im/imApi';
import { ImHumanReply } from './ImHumanReply';
import { ImRecordDisclosure, useImRecords } from './ImRecordDisclosure';
import { watchImAuthority } from './imAuthority';
import { imCursors, imFirstBy } from './imHelpers';
import { memberLabel, senderLabel } from './imUi';
import { useImPageFocus } from './useImPageFocus';
import { useImControlScope } from './useImControlScope';

function HistoryPage({ id, members, onDenied }: { id: string; members: ReadonlyMap<string, ImMember>; onDenied: () => void }) {
  const { scope, rows, more, load } = useImRecords(id, imApi.history, imCursors.ids, onDenied);
  const paging = useImPageFocus(scope.busy, load);
  if (scope.denied) return null;
  return <Card {...paging.group} size="small" title="处理历史" role="region" aria-label="处理历史">
    {rows.map(row => <p key={row.id} {...paging.row}>{row.action} · {senderLabel(row.actorId, members, 'USER')} · {row.occurredAt}{row.targetId && ` · 关联 ${row.targetId.slice(-6)}`}</p>)}
    {!rows.length && !scope.busy && !scope.error && <p>暂无历史</p>}
    {scope.busy && !rows.length && <span role="status">正在加载处理历史</span>}
    {scope.error && <Alert type="error" message={scope.error} />}
    {(more || scope.error) && <Button {...paging.next}>{scope.error ? '重新加载处理历史' : '加载更多处理历史'}</Button>}
  </Card>;
}

type HandlerProps = {
  userId: string; members: ImMember[]; dispatches: ImDispatch[]; messages: ImMessage[]; onChanged: () => void;
  membersLoading?: boolean; membersFailed?: boolean; moreMembers?: boolean;
};

export function ImHandlerControls({ conversation, ...props }: HandlerProps & { conversation?: ImConversation }) {
  const region = useRef<HTMLDivElement>(null);
  const editorKey = conversation && `${conversation.id}:${conversation.mode}:${conversation.handlerId}`;
  useLayoutEffect(() => {
    // The reply form can collapse above the scroll position while focus stays on the region.
    const node = region.current;
    if (editorKey && node && node.ownerDocument.activeElement === node) {
      node.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    }
  }, [editorKey]);

  function beforeTransition() {
    const node = region.current;
    if (node?.contains(node.ownerDocument.activeElement)) node.focus({ preventScroll: true });
  }
  return <div ref={region} role="region" aria-label="人工处理" tabIndex={-1} aria-busy={!conversation}>
    {conversation && <HandlerEditor key={editorKey}
      {...props} conversation={conversation} beforeTransition={beforeTransition} />}
  </div>;
}

function HandlerEditor({ conversation, userId, members, membersLoading, membersFailed, moreMembers, dispatches, messages, onChanged, beforeTransition }:
  HandlerProps & { conversation: ImConversation; beforeTransition: () => void }) {
  const scope = useImControlScope(); const [target, setTarget] = useState('');
  const assigned = conversation.mode === 'HUMAN' && conversation.handlerId === userId;
  const byPrincipal = useMemo(() => imFirstBy(members, row => row.principalId), [members]);
  const member = members.find((m) => m.principalId === userId && m.active && m.handler);
  const candidates = members.filter(m => m.active && m.handler && m.principalId !== conversation.handlerId);
  const canTransfer = !!member && candidates.some(m => m.principalId === target);
  useEffect(() => { if (!canTransfer) setTarget(''); }, [canTransfer]);
  const [authorized, setAuthorized] = useState(true);
  useEffect(() => {
    if (!authorized) { onChanged(); return; }
    if (!assigned || !member) return;
    return watchImAuthority({
      read: signal => imApi.history(conversation.id, { after: '0', limit: 1 }, signal),
      timeoutMessage: '处理人权限核验超时',
      fail: () => setAuthorized(false)
    }).stop;
    // This authority probe is scoped to the current assigned member; mutations still revalidate server-side.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [assigned, member?.id, conversation.id, authorized]);
  function mode(next: ImConversation['mode']) {
    beforeTransition();
    void scope.run((signal) => imApi.setMode(conversation.id, { mode: next, version: conversation.version }, signal), onChanged);
  }
  function transfer() {
    beforeTransition();
    void scope.run((signal) => imApi.transfer(conversation.id, { handlerId: target, version: conversation.version }, signal), onChanged);
  }
  function waitingStatus() {
    if (membersLoading) return <span role="status">正在核对处理人资格</span>;
    if (membersFailed) return <Alert type="warning" message="暂时无法核对处理人资格，请刷新状态后重试。" />;
    if (moreMembers && !byPrincipal.has(userId)) {
      return <Alert type="info" message="尚未找到你的成员记录，请在「当前成员」中加载更多成员后核对处理资格。" />;
    }
    return <Alert type="info" message="等待处理人认领" description="当前成员尚未配置为处理人。请管理员在会话成员中配置处理人并授予处理权限，再由处理人认领会话。" />;
  }
  if (!authorized) return null;
  return <Card className="im-panel" size="small" title="人工处理"><Space direction="vertical" style={{ width: '100%' }}>
    {scope.error && <Alert type="error" message={scope.error} />}
    {conversation.mode === 'BOT' && <Button disabled={scope.busy} onClick={() => mode('WAIT_HUMAN')}>请求人工处理</Button>}
    {conversation.mode === 'WAIT_HUMAN' && member && <Button type="primary" disabled={scope.busy} onClick={() => mode('HUMAN')}>认领会话</Button>}
    {conversation.mode === 'WAIT_HUMAN' && !member && waitingStatus()}
    {conversation.mode === 'HUMAN' && member && <Space wrap style={{ width: '100%' }}>
      <label className="im-field" style={{ flex: '1 1 220px' }}>转交处理人 <Select loading={scope.busy} aria-label="转交处理人" value={canTransfer ? target : undefined} onChange={(value = '') => setTarget(value)} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear options={candidates.map(m => ({ value: m.principalId, label: `${memberLabel(m)} · ${m.principalId.slice(-6)}` }))} /></label>
      <Button disabled={!canTransfer || scope.busy} onClick={transfer}>确认转交</Button>
    </Space>}
    {assigned && member && authorized && <>
      <Button disabled={scope.busy} onClick={() => mode('BOT')}>恢复 Agent 处理</Button>
      <ImRecordDisclosure key={conversation.id} label="处理人历史" title="处理历史">
        <HistoryPage id={conversation.id} members={byPrincipal} onDenied={() => setAuthorized(false)} />
      </ImRecordDisclosure>
      <ImHumanReply id={conversation.id} dispatches={dispatches} members={byPrincipal} onChanged={onChanged} />
      {messages.filter((m) => m.draft).map((m) => <Button key={m.id} disabled={scope.busy} onClick={() => { void scope.run((signal) => imApi.publishHeld(conversation.id, m.id, signal), onChanged); }}>发布暂存消息 · {m.id.slice(-6)}</Button>)}
    </>}
  </Space></Card>;
}
