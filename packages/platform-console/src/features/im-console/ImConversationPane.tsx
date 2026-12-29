import { AssistantRuntimeProvider, MessagePrimitive, ThreadPrimitive, useExternalStoreRuntime, type ThreadMessageLike } from '@assistant-ui/react';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { ImShortcutHelp } from './ImShortcutHelp';
import { ImResponsePreview } from './ImResponsePreview';
import { imResponseStatus } from './imResponsePresentation';
import { ImConversationOperations } from './ImConversationOperations';
import { Alert, Button, Card, Collapse, Space, Tag } from 'antd';
import { ArrowLeftOutlined, CloseOutlined, ReloadOutlined, RightOutlined, InfoCircleOutlined } from '@ant-design/icons';
import { ImEmpty, ImWorkbenchHeader } from './ImWorkbenchHeader';
import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useMediaQuery } from '../../shared/hooks/useMediaQuery';
import { restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import { useImTimelineScroll } from './useImTimelineScroll';
import type { ImConversation } from '../../entities/im/messages';
import type { ImAvailability } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { ImActions } from './ImActions';
import { ImDeliveryControls } from './ImDeliveryControls';
import { ImHandlerControls } from './ImHandlerControls';
import { ImMemberControls } from './ImMemberControls';
import { ImComposer } from './ImComposer';
import { ImMessageCard } from './ImMessageCard';
import { imDispatchLabels, memberLabel } from './imUi';
import { imFirstBy, imMessageText, indexImMembers } from './imHelpers';
import { imProvisionalText } from './imResponsePresentation';
import { useImCurrentAvailability } from './useImCurrentAvailability';
import { useImPageFocus } from './useImPageFocus';
import { useImConversation } from './useImConversation';


export function ImConversationPane({ id, availability: initialAvailability, userId, canCancel, canReadActions = false, canManageDelivery = false, initialDraft, onDraftChange, onReadStateChange, onConversationChange, focusOnOpen = false, onClose }: {
  id: string; availability: ImAvailability; userId: string; canCancel: boolean; canReadActions?: boolean; canManageDelivery?: boolean; initialDraft?: string; onDraftChange?: (text: string) => void; onReadStateChange?: (id: string, count: string) => void; onConversationChange?: (conversation: ImConversation) => void; focusOnOpen?: boolean; onClose: () => void;
}) {
  const view = useImConversation(id);
  const submitFromRuntime = useRef<() => void>();
  const dispatchByMessage = useMemo(() => imFirstBy(view.dispatches, row => row.messageId), [view.dispatches]);
  const { byPrincipal, nameCount } = useMemo(() => indexImMembers(view.members), [view.members]);
  const history = useMemo(() => view.timeline.messages.map((message): ThreadMessageLike => ({
    id: message.id,
    role: message.role === 'USER' ? 'user' : 'assistant',
    content: message.content?.parts.flatMap(part => part.text === null ? [] : [
      { type: 'text' as const, text: imMessageText(part.text, message.role) }
    ]) ?? []
  })), [view.timeline.messages]);
  const runtimeMessages = useMemo((): ThreadMessageLike[] => [
    ...history,
    ...Object.entries(view.timeline.provisional).map(([run, preview]) => ({
      id: 'im-preview:' + run,
      role: 'assistant' as const,
      content: preview.verified && (preview.status === 'STREAMING' || preview.status === 'WAITING_MESSAGE')
        ? imProvisionalText(preview.text) : ''
    }))
  ], [history, view.timeline.provisional]);
  const runtime = useExternalStoreRuntime({
    messages: runtimeMessages,
    convertMessage: message => message,
    // IM has a durable queue and permits another submission while an Agent is active.
    isRunning: false,
    onNew: async () => { submitFromRuntime.current?.(); }
  });
  const [replyToId, setReplyToId] = useState<string | null>(null);
  const currentAvailability = useImCurrentAvailability(initialAvailability, view.revalidate);
  const availability = currentAvailability.value ?? { ...initialAvailability, enabled: false };
  const mobile = useMediaQuery('(max-width: 767px)');
  const PaneHeading = mobile ? 'h2' : 'h3';
  const useDetailsDrawer = useMediaQuery('(max-width: 1023px)');
  const detailsId = useId();
  const [detailsState, setDetailsState] = useState<'unopened' | 'open' | 'closed'>('unopened');
  const detailsOpen = detailsState === 'open';
  const backButton = useRef<HTMLButtonElement>(null);
  const focusOnEntry = useRef(focusOnOpen);
  useLayoutEffect(() => {
    if (focusOnEntry.current) backButton.current?.focus({ preventScroll: true });
  }, []);
  const detailsToggle = useRef<HTMLButtonElement>(null);
  const detailsOpener = useRef<HTMLElement>();
  const detailsClose = useRef<HTMLButtonElement>(null);
  const canReadConversation = !view.blocked && availability.enabled && availability.canRead;
  const returnFocusTo = () => detailsOpener.current?.isConnected ? detailsOpener.current : detailsToggle.current;
  useEffect(() => {
    if (detailsOpen && !useDetailsDrawer && canReadConversation) detailsClose.current?.focus({ preventScroll: true });
  }, [canReadConversation, detailsOpen, useDetailsDrawer]);

  function openDetails(trigger: HTMLElement) {
    detailsOpener.current = trigger;
    setDetailsState('open');
  }

  function closeDetails() {
    setDetailsState('closed');
    if (!useDetailsDrawer) restoreOverlayFocus(returnFocusTo);
  }
  useEffect(() => { if (view.readState) onReadStateChange?.(id, view.readState.unreadCount); }, [id, view.readState, onReadStateChange]);
  useEffect(() => { if (view.conversation) onConversationChange?.(view.conversation); }, [view.conversation, onConversationChange]);
  const [waitForNames, setWaitForNames] = useState(true);
  useEffect(() => {
    if (!view.membersLoading) { setWaitForNames(false); return; }
    setWaitForNames(true);
    // Names improve the first paint, but must never block independently authorized content.
    const timer = setTimeout(() => setWaitForNames(false), 400);
    return () => clearTimeout(timer);
  }, [view.membersLoading]);
  const initialLoading = (view.membersLoading && waitForNames) || (view.historyLoading && !view.timeline.messages.length && !Object.keys(view.timeline.provisional).length);
  const scroll = useImTimelineScroll(!canReadConversation || initialLoading, view.timeline, view.members, view.historyLoading, detailsOpen && !useDetailsDrawer);
  const loadOlder = () => { scroll.holdPosition(); view.loadMessages(); };
  const [cancelBusy, setCancelBusy] = useState<string>();
  const [cancelRequested, setCancelRequested] = useState(new Set<string>());
  const queuePage = useImPageFocus(view.dispatchesBusy, view.loadDispatches);
  const memberPage = useImPageFocus(view.membersBusy, view.loadMembers);
  const banner = detailsOpen && canReadConversation ? view.timelineError : view.error;
  const details = detailsState !== 'unopened' && <aside id={detailsId} className={`im-conversation-sidebar${useDetailsDrawer ? '' : ' im-conversation-context'}`}
    aria-label="会话管理与处理状态" hidden={!useDetailsDrawer && !detailsOpen}
    onFocusCapture={event => {
      const field = event.target;
      if (!event.currentTarget.contains(field) || !field.matches(':is(input, textarea, button):focus-visible')) return;
      // A caret can be visible while the rest of its field is behind the drawer footer.
      (field.closest('.ant-select') ?? field).scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    }}
    onKeyDown={event => {
      if (!useDetailsDrawer && event.key === 'Escape' && !event.defaultPrevented && event.currentTarget.contains(event.target as Node)) {
        event.stopPropagation();
        closeDetails();
      }
    }}>
    {!useDetailsDrawer && <header className="im-conversation-context__header">
      <strong>会话详情</strong>
      <Button ref={detailsClose} type="text" icon={<CloseOutlined />} aria-label="收起会话详情" title="收起会话详情" onClick={closeDetails} />
    </header>}
    <Card {...queuePage.group} className="im-panel" size="small" title="处理队列">
      {view.dispatches.map((dispatch, index) => <div {...queuePage.row} className="im-queue-row" key={dispatch.id}>
        <Tag color={dispatch.state === 'FAILED' ? 'error' : dispatch.agentState === 'WAITING_APPROVAL' ? 'warning' : ['COMPLETE', 'CANCELLED'].includes(dispatch.state) ? 'default' : 'processing'}>输入 {index + 1} · {imDispatchLabels[dispatch.agentState ?? dispatch.state] ?? dispatch.state}</Tag>
        {(dispatch.cancelRequested || cancelRequested.has(dispatch.id)) && dispatch.state !== 'CANCELLED' && <Tag color="warning">已请求取消，等待确认</Tag>}
        {dispatch.failureCode && <Tag color="error">{dispatch.failureCode}</Tag>}
        {canCancel && dispatch.requestedBy === userId && !['COMPLETE', 'FAILED', 'CANCELLED'].includes(dispatch.state) && <Button size="small" disabled={Boolean(cancelBusy) || dispatch.cancelRequested || cancelRequested.has(dispatch.id)} onClick={() => {
          setCancelBusy(dispatch.id);
          void imApi.cancel(id, dispatch.id, view.signal()).then(() => { setCancelRequested((old) => new Set([...old, dispatch.id])); view.refresh(); }).catch(view.fail).finally(() => setCancelBusy(undefined));
        }}>取消此输入</Button>}
      </div>)}
      {view.dispatchesError && <Alert type="error" message={view.dispatchesError} />}
      {!view.dispatches.length && !view.dispatchesError && <p className="im-help">{view.dispatchesBusy ? '正在加载队列输入' : '暂无可见队列输入'}</p>}
      {(view.moreDispatches || view.dispatchesError) && <Button {...queuePage.next}>{view.dispatchesError ? '重新加载队列输入' : '加载更多队列输入'}</Button>}
    </Card>
    <Collapse expandIcon={({ isActive }) => <RightOutlined aria-hidden="true" rotate={isActive ? 90 : 0} />} defaultActiveKey={['members']} items={[{ key: 'members', label: '当前成员', children: <>
      <Space {...memberPage.group} wrap>{view.members.map((member) => <Tag key={member.id} {...memberPage.row}>{memberLabel(member)}{(nameCount.get(member.displayName) ?? 0) > 1 ? ` · ${member.principalId.slice(-6)}` : ''}{!member.active && '（已移除）'}</Tag>)}
        {view.membersError && <Alert type="error" message={view.membersError} />}
        {!view.members.length && !view.membersError && <span className="im-help">{view.membersBusy ? '正在加载成员' : '暂无可显示成员'}</span>}
        {(view.moreMembers || view.membersError) && <Button key="load-members" {...memberPage.next}>{view.membersError ? '重新加载成员' : '加载更多成员'}</Button>}
        {availability.canManageMembers && <ImMemberControls key="member-controls" id={id} members={view.members} onChanged={view.revalidate} />}
      </Space>
    </> }]} />
    {availability.canHandle && <ImHandlerControls conversation={view.conversation} userId={userId} members={view.members}
      membersLoading={view.membersLoading} membersFailed={view.membersFailed} moreMembers={view.moreMembers}
      dispatches={view.dispatches} messages={view.timeline.messages} onChanged={view.revalidate} />}
    {canReadActions && <section className="im-sidebar-group" aria-label="审批管理"><PaneHeading>审批</PaneHeading><p>核验当前授权后查看或处理审批事项。</p><ImActions key={`actions:${view.conversation?.mode}:${view.conversation?.handlerId}`} id={id} canDecide={availability.canDecide && view.conversation?.mode === 'HUMAN' && view.conversation.handlerId === userId} onChanged={view.refresh} /></section>}
    <section className="im-sidebar-group" aria-label="投递管理"><PaneHeading>消息投递</PaneHeading><p>跟进接收方确认、失败重试与未知结果。</p><ImDeliveryControls key={`deliveries:${view.conversation?.mode}:${view.conversation?.handlerId}`} id={id} canManage={canManageDelivery && availability.canHandle && view.conversation?.mode === 'HUMAN' && view.conversation.handlerId === userId} /></section>
    {availability.canReadDiagnostics && view.conversation?.mode === 'HUMAN' && view.conversation.handlerId === userId && <section className="im-sidebar-group" aria-label="会话运营"><PaneHeading>会话运营</PaneHeading><p>查看当前指派会话的执行与反馈事实。</p><ImConversationOperations key={`operations:${id}:${view.conversation.handlerId}`} id={id} userId={userId} /></section>}
  </aside>;
  return <div className="im-workbench im-chat-pane">
    <ImWorkbenchHeader level={mobile ? 1 : 2} title={`会话 · ${id.slice(-6)}`} description="与 Agent 持续协作" actions={<>
      <ImShortcutHelp />
      <Button ref={backButton} type="text" icon={<ArrowLeftOutlined aria-hidden="true" />} aria-label="返回会话列表" title="返回会话列表" onClick={onClose} />
      <Button type="text" icon={<ReloadOutlined aria-hidden="true" />} aria-label="刷新状态" title="刷新状态" onClick={() => { currentAvailability.refresh(); view.refresh(); }} />
      <Button ref={detailsToggle} className="im-details-toggle" type="text" icon={<InfoCircleOutlined aria-hidden="true" />}
        disabled={!canReadConversation} aria-label="会话详情" title="会话详情" aria-expanded={detailsOpen && canReadConversation}
        aria-controls={canReadConversation && detailsState !== 'unopened' ? detailsId : undefined}
        onClick={event => detailsOpen ? closeDetails() : openDetails(event.currentTarget)}><span className="im-details-toggle__label">会话详情</span></Button>
    </>} />
    {banner && <Alert type="error" showIcon message={banner} />}
    {currentAvailability.value && (!availability.enabled || !availability.canRead) && <Alert type="warning" showIcon message="当前会话读取权限已不可用" />}
    {currentAvailability.error && <Alert type="warning" showIcon message={currentAvailability.error} />}
    {canReadConversation && <>
      <div className="im-conversation-status">
        <Tag color={view.conversation?.mode === 'HUMAN' ? 'blue' : view.conversation?.mode === 'WAIT_HUMAN' ? 'orange' : 'default'}>{view.conversation?.mode === 'HUMAN' ? '人工接管中' : view.conversation?.mode === 'WAIT_HUMAN' ? '等待人工' : 'Agent 会话'}</Tag>
        {view.readState && <span className="im-help">未读 {view.readState.unreadCount}</span>}
        <span className="im-help" role="status">{view.connection}</span>
      </div>
      {view.dispatches.some(dispatch => dispatch.agentState === 'WAITING_APPROVAL') && <Alert type="warning" showIcon message="有输入正在等待审批，可继续发送独立消息排队" action={<Button size="small" onClick={event => openDetails(event.currentTarget)}>查看处理状态</Button>} />}
      <div className="im-conversation-layout">
        <AssistantRuntimeProvider runtime={runtime}>
        <ThreadPrimitive.Root className="im-conversation-main">
          <ThreadPrimitive.Viewport asChild autoScroll={false} scrollToBottomOnInitialize={false}
            scrollToBottomOnRunStart={false} scrollToBottomOnThreadSwitch={false}>
          <section ref={scroll.timeline} className="im-message-timeline" aria-label="消息记录" tabIndex={0} onScroll={event => {
            scroll.onScroll();
            const node = event.currentTarget;
            if (node.scrollTop < 64 && node.scrollHeight > node.clientHeight + 64 && !initialLoading && !view.historyLoading && view.olderMessages === 'available') loadOlder();
          }}>
            <div className="im-section-caption"><PaneHeading>消息记录</PaneHeading><span>按会话可见范围展示</span></div>
            <div className="im-message-list" ref={scroll.list}>
              {initialLoading ? <div className="im-timeline-loading" role="status" aria-label="加载会话消息">
                <span className="im-help">正在加载会话…</span>
                {[1, 2, 3].map(item => <div key={item} className="im-loading-message" aria-hidden="true"><i /><div><span /><span /></div></div>)}
              </div> : <>
              {view.olderMessages && <div className="im-history-control">
                {view.olderMessages === 'available'
                  ? <Button type="text" loading={view.historyLoading} onClick={event => {
                    if (event.currentTarget === document.activeElement) scroll.timeline.current?.focus({ preventScroll: true });
                    loadOlder();
                  }}>加载更早消息</Button>
                  : <span className="im-help" style={{ alignSelf: 'center' }}>已到最早可见消息</span>}
              </div>}
              {!banner && <ThreadPrimitive.Empty><ImEmpty description="暂无可见消息" /></ThreadPrimitive.Empty>}
              <ThreadPrimitive.Messages>{({ message: entry }) => {
                const message = view.timeline.byId.get(entry.id);
                if (!message) {
                  const preview = view.timeline.provisional[entry.id.slice('im-preview:'.length)];
                  return preview ? <MessagePrimitive.Root asChild><ImResponsePreview value={preview} /></MessagePrimitive.Root> : null;
                }
                const dispatch = message.role === 'USER' ? dispatchByMessage.get(message.id) : undefined;
                const hasReply = !!dispatch?.runId && view.timeline.replyByRun.get(dispatch.runId) === 'PUBLISHED';
                // The preview itself carries progress once streaming starts.
                const hasPreview = Boolean(dispatch?.runId && view.timeline.provisional[dispatch.runId]);
                return <MessagePrimitive.Root asChild><ImMessageCard userId={userId} availability={availability} message={message} members={byPrincipal} responseStatus={hasPreview ? undefined : imResponseStatus(dispatch, view.conversation?.mode, hasReply)} canReply={availability.canSend} onReply={setReplyToId} /></MessagePrimitive.Root>;
              }}</ThreadPrimitive.Messages>
              </>}
            </div>
          </section>
          </ThreadPrimitive.Viewport>
          {!scroll.atTail && !initialLoading && <div className="im-latest-control"><Button size="small" onClick={scroll.jumpToLatest}>回到最新消息 ↓</Button></div>}
          {availability.canSend && <ImComposer conversationId={id} initialDraft={initialDraft} onDraftChange={onDraftChange} replyToId={replyToId} onClearReply={() => setReplyToId(null)} onRestoreReply={setReplyToId} onAccepted={view.accepted} submitFromRuntime={submitFromRuntime} />}
        </ThreadPrimitive.Root>
        </AssistantRuntimeProvider>
        {!useDetailsDrawer && details}
      </div>
      {useDetailsDrawer && <Drawer rootClassName="im-workbench im-details-drawer" title="会话详情" open={detailsOpen}
        onClose={closeDetails} width={400} returnFocusTo={returnFocusTo}>{details}</Drawer>}
    </>}
  </div>;
}
