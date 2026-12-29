import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { lazyPage } from '../../shared/design/lazyPage';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import { useMediaQuery } from '../../shared/hooks/useMediaQuery';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import type { KeyboardEvent } from 'react';
import { ImShortcutHelp } from './ImShortcutHelp';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';
import { parseNativeChannel } from '../../entities/im/catalog';
import * as w from '../../shared/api/wire';
import { ImConversationOperations } from './ImConversationOperations';
import { useImLocalDraftLifecycle } from './useImLocalDraftLifecycle';
import { Alert, Button, Space, Select } from 'antd';
import { MessageOutlined, PlusOutlined, ReloadOutlined, RobotOutlined } from '@ant-design/icons';
import { ImEmpty, ImWorkbenchHeader } from './ImWorkbenchHeader';
import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react';
import type { ImAvailability, ImNativeChannel } from '../../entities/im/catalog';
import type { ImConversation } from '../../entities/im/messages';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { formatDateTime } from '../../shared/utils/dateTime';
import { DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE } from '../../shared/api/pageTypes';
import { imApi } from '../../shared/api/im/imApi';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { imAborted, imError } from './imUi';
import { imCursors } from './imHelpers';

const nativeCreateSnapshot = w.record({ channel: parseNativeChannel, request: w.record({ channelId: w.id }) });
const ImConversationPane = lazyPage(
  () => import('./ImConversationPane').then(module => ({ default: module.ImConversationPane })),
  '正在加载会话…'
);

function ConversationChoice({ conversation, refresh, selected, readCount, buttonRef, onKeyDown, onOpen }: { conversation: ImConversation; refresh: number; readCount?: string; selected: boolean; buttonRef: (node: HTMLButtonElement | null) => void; onKeyDown: (event: KeyboardEvent<HTMLButtonElement>) => void; onOpen: () => void }) {
  const [loadedCount, setCount] = useState<string>();
  const count = readCount ?? loadedCount; const [error, setError] = useState('');
  useEffect(() => {
    const abort = new AbortController();
    void imApi.readState(conversation.id, abort.signal).then((state) => { if (!abort.signal.aborted) { setCount(state.unreadCount); setError(''); } }).catch((e) => { if (!abort.signal.aborted) setError(imError(e)); });
    return () => abort.abort();
  }, [conversation.id, refresh]);
  const summary = useId();
  const unread = count !== undefined && count !== '0';
  const number = conversation.id.slice(-6);
  const updated = formatDateTime(conversation.updatedAt);
  return <div className={`im-conversation-choice${selected ? ' is-selected' : ''}`}>
    <div className="im-conversation-icon"><MessageOutlined aria-hidden /></div>
    <div className="im-row-main">
      <div className="im-row-heading">
        <Button className="im-choice-trigger" type="text" ref={node => buttonRef(node instanceof HTMLButtonElement ? node : null)}
          onKeyDown={onKeyDown} aria-label={`打开会话 · ${number}`} aria-pressed={selected} onClick={onOpen}
          aria-describedby={unread ? `${summary}-unread ${summary}` : summary}>
          会话 · {number}
        </Button>
        {unread && <span id={`${summary}-unread`} className="im-unread-count" aria-label={`未读 ${count}`}>{count}</span>}
      </div>
      <div className="im-row-meta" id={summary}>
        <span>{conversation.mode === 'BOT' ? 'Agent 会话' : conversation.mode === 'HUMAN' ? '人工接管' : '等待人工'}</span>
        <time dateTime={conversation.updatedAt} title={updated}>{updated === '—' ? updated : updated.slice(5, 16)}</time>
        {conversation.activeDispatchId && <span>处理中</span>}
      </div>
      {error && <span role="alert">{error}</span>}
    </div>
  </div>;
}
function canListConversations(access: ImAvailability, operationsOnly: boolean) {
  return access.enabled && access.canRead && (!operationsOnly || access.canReadDiagnostics);
}

function ImWorkbenchScope({ userId, canCancel, canReadActions, canManageDelivery, operationsOnly = false }: { userId: string; canCancel: boolean; canReadActions: boolean; canManageDelivery: boolean; operationsOnly?: boolean }) {
  const requests = useRequestEpoch();
  const createRecovery = useImUnkeyedRecovery(`create-conversation:${userId}`, nativeCreateSnapshot);
  const createUnknown = Boolean(createRecovery.snapshot);
  const [availability, setAvailability] = useState<ImAvailability>();
  const [availabilityError, setAvailabilityError] = useState('');
  const [checkingAvailability, setCheckingAvailability] = useState(true);
  const availabilityRequest = useRef<AbortController>();
  const [error, setError] = useState('');
  const [conversations, setConversations] = useState<ImConversation[]>([]); const [more, setMore] = useState<boolean>();
  const [listRefresh, setListRefresh] = useState(0);
  const [selected, setSelected] = useState<string>(); const [creating, setCreating] = useState(false);
  const mobile = useMediaQuery('(max-width: 767px)');
  const conversationButtons = useRef(new Map<string, HTMLButtonElement>());
  const returnFocusId = useRef<string>();
  const listRefreshButton = useRef<HTMLButtonElement>(null);
  useLayoutEffect(() => {
    if (selected || !returnFocusId.current) return;
    const target = conversationButtons.current.get(returnFocusId.current) ?? listRefreshButton.current;
    restoreOverlayFocus(() => target);
    returnFocusId.current = undefined;
  }, [selected]);
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [readCounts, setReadCounts] = useState<Record<string, string>>({});
  const updateReadState = useCallback((id: string, count: string) => { setReadCounts(old => old[id] === count ? old : { ...old, [id]: count }); }, []);
  const updateConversation = useCallback((conversation: ImConversation) => {
    setConversations(old => old.map(item => item.id === conversation.id ? conversation : item));
  }, []);
  const [channels, setChannels] = useState<ImNativeChannel[]>([]); const [moreChannels, setMoreChannels] = useState(true);
  const [channelId, setChannelId] = useState(createRecovery.snapshot?.request.channelId ?? ''); const [busy, setBusy] = useState(false);
  const abort = useRef(new AbortController()); const cursor = useRef('0'); const channelCursor = useRef('0'); const loading = useRef(false);
  const current = () => !abort.current.signal.aborted;
  const listActions = useActionGroupFocus(busy);

  async function load(mode: 'next' | 'refresh' | 'return' = 'next') {
    if (loading.current || !current()) return;
    const isCurrent = requests.begin('load');
    loading.current = true; setBusy(true); setError('');
    try {
      const reset = mode !== 'next';
      const returning = mode === 'return';
      // Recheck the loaded prefix, including an empty last page, before restoring the list.
      // IM accepts at most 100 rows per request. Keep partial reads out of the visible list.
      const exhausted = returning && more === false;
      // Creation prepends a row without advancing the list cursor. It is not part of the prefix.
      const created = returning ? conversations.filter(row => BigInt(row.id) > BigInt(cursor.current)) : [];
      const count = returning
        ? Math.max(DEFAULT_PAGE_SIZE, exhausted ? conversations.length + 1 : conversations.length - created.length)
        : DEFAULT_PAGE_SIZE;
      const rows: ImConversation[] = [];
      let after = reset ? '0' : cursor.current;
      while (rows.length < count) {
        const limit = Math.min(MAX_PAGE_SIZE, count - rows.length);
        const page = await imApi.conversations({ after, limit }, abort.current.signal);
        if (!isCurrent() || !current()) return;
        rows.push(...page);
        after = imCursors.ids(page, after);
        if (page.length < limit) break;
      }
      // Recheck membership through the same list. A successor is not proof the requested row is visible.
      const retained: ImConversation[] = [];
      for (const row of created) {
        if (rows.length < count || BigInt(row.id) <= BigInt(after)) continue;
        const [visible] = await imApi.conversations(imCursors.target(row.id), abort.current.signal);
        if (!isCurrent() || !current()) return;
        if (visible?.id === row.id) retained.push(visible);
      }
      const opener = returning && selected ? conversationButtons.current.get(selected) : undefined;
      if (selected && opener && opener === document.activeElement) {
        listActions.remember(opener);
        listActions.focusResult(() => conversationButtons.current.get(selected) ?? listRefreshButton.current);
      }
      if (reset) { setListRefresh(value => value + 1); setReadCounts({}); }
      cursor.current = after;
      setMore(exhausted ? rows.length === count : rows.length > 0);
      setConversations((old) => [...new Map([...(reset ? retained : old), ...rows].map((row) => [row.id, row])).values()]);
    } catch (e) {
      if (!isCurrent()) return; if (current() && !imAborted(e)) setError(imError(e)); }
    finally {
      if (isCurrent()) { loading.current = false; if (current()) setBusy(false);
      }
    }
  }
  async function loadAvailability(owner = abort.current) {
    if (owner.signal.aborted || availabilityRequest.current === owner) return;
    availabilityRequest.current = owner;
    setCheckingAvailability(true);
    try {
      const result = await imApi.availability(owner.signal);
      if (owner.signal.aborted) return;
      setAvailability(result);
      setAvailabilityError('');
      if (canListConversations(result, operationsOnly)) void load();
    } catch (e) {
      if (!owner.signal.aborted && !imAborted(e)) setAvailabilityError(imError(e));
    } finally {
      if (availabilityRequest.current === owner) availabilityRequest.current = undefined;
      if (!owner.signal.aborted) setCheckingAvailability(false);
    }
  }
  useEffect(() => {
    const owner = new AbortController();
    abort.current = owner;
    void loadAvailability(owner);
    return () => owner.abort();
    // The parent remounts this scope on session replacement.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  async function loadChannels(reset = false) {
    if (loading.current || busy || !availability?.canSend || !current()) return;
    loading.current = true;
    const isCurrent = requests.begin('loadChannels');
    if (reset) { setChannelId(''); setChannels([]); channelCursor.current = '0'; setMoreChannels(true); }
    setBusy(true); setError('');
    try {
      const after = reset ? '0' : channelCursor.current;
      const rows = await imApi.nativeChannels({ after, limit: 20 }, abort.current.signal);
      if (!isCurrent()) return;
      if (!current()) return;
      channelCursor.current = imCursors.ids(rows, after); setMoreChannels(rows.length > 0);
      setChannels((old) => [...new Map([...(reset ? [] : old), ...rows].map((row) => [row.id, row])).values()]);
    } catch (e) {
      if (!isCurrent()) return; if (current() && !imAborted(e)) setError(imError(e)); }
    finally {
      if (isCurrent()) { loading.current = false; if (current()) setBusy(false);
      }
    }
  }
  const visibleConversations = operationsOnly
    ? conversations.filter(item => item.mode === 'HUMAN' && item.handlerId === userId)
    : conversations;
  const feedback = <>
    {createRecovery.error && <Alert type="error" message={createRecovery.error} />}
    {createUnknown && <Alert type="warning" message="原会话创建结果尚未确认" description={<>原渠道：{createRecovery.snapshot!.channel.name} · {createRecovery.snapshot!.channel.alias}。可以选择当前有权访问的已有会话继续使用；这不代表原创建请求已被接受。列表刷新不能确认原请求结果，不会再次提交创建。</>} />}
    {error && <Alert type="error" message={error} />}
  </>;
  function returnToList() {
    returnFocusId.current = selected;
    setSelected(undefined);
    void load('return');
  }

  function loadMoreConversations(trigger: HTMLElement) {
    const previous = new Set(visibleConversations.map(row => row.id));
    listActions.remember(trigger);
    listActions.focusResult(() => {
      for (const [id, button] of conversationButtons.current) {
        if (!previous.has(id)) return button;
      }
      if (trigger.isConnected) return trigger;
      const last = visibleConversations.at(-1);
      return (last && conversationButtons.current.get(last.id)) ?? listRefreshButton.current;
    });
    void load();
  }

  const canList = availability && canListConversations(availability, operationsOnly);
  if (operationsOnly && availability && !canList) return <div className="im-workbench">
    <ImWorkbenchHeader title="会话运营" description="查看当前指派会话的执行、反馈与投递情况。" />
    <Alert type="warning" showIcon message="当前没有所选会话运营读取权限" />
  </div>;
  if (operationsOnly && selected) return <div className="im-workbench"><ImWorkbenchHeader title={`会话运营 · ${selected.slice(-6)}`} description="查看当前指派会话的执行、反馈与投递事实。" actions={<Button onClick={returnToList}>返回运营会话选择</Button>} /><ImConversationOperations key={selected} id={selected} userId={userId} /></div>;
  return <div className={`im-workbench${operationsOnly ? '' : ' im-chat-workbench'}`} onKeyDown={event => {
    if (operationsOnly || creating || (event.code !== 'KeyM' && event.key.toLowerCase() !== 'm') || !event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.nativeEvent.isComposing) return;
    if (!event.currentTarget.contains(event.target as Node)) return;
    const input = event.currentTarget.querySelector<HTMLTextAreaElement>('textarea[aria-label="消息"]');
    if (input && event.target !== input) { event.preventDefault(); input.focus(); }
  }}>
    {operationsOnly && <ImWorkbenchHeader title="所选会话运营" description="选择当前指派给你的人工会话，查看执行与投递情况。" actions={canList &&
      <Button ref={listRefreshButton} icon={<ReloadOutlined aria-hidden="true" />} loading={busy} onClick={() => { void load('refresh'); }}>刷新会话列表</Button>
    } />}
    {!operationsOnly && !canList && <ImWorkbenchHeader title="会话" description="与 Agent 开始协作" />}
    {!creating && feedback}
    {availabilityError && <Alert type="error" showIcon message={availabilityError} action={
      <Button loading={checkingAvailability} onClick={() => { void loadAvailability(); }}>重新读取会话权限</Button>
    } />}
    {!availability && checkingAvailability && !availabilityError && <p role="status">加载会话权限中</p>}
    {availability && !canList && <Alert type="info" message="当前应用与租户未开放会话读取，或缺少读取权限" />}
    {canList && <>
      {creating && <Drawer rootClassName="im-workbench" title="选择会话渠道" open onClose={() => setCreating(false)} extra={<Button type="text" onClick={() => setCreating(false)}>关闭新建</Button>}>
        <div className="im-form">
          {feedback}
          <p className="im-help">选择已启用的渠道，开始一段新的会话。</p>
          <label className="im-field">渠道 <Select loading={busy} disabled={busy || createUnknown} aria-label="渠道" value={(channelId) || undefined} onChange={(value = '') => setChannelId(value)} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear options={[...channels.map((item) => ({ value: item.id, label: `${item.name} · ${item.alias}` }))]} /></label>
          {!channels.length && !busy && !error && <Alert type="info" message="暂无可用原生渠道" description={availability.canManageChannels
            ? <>请先配置并启用原生渠道，再刷新渠道选项。<Button href="/platform/im/channels">配置原生渠道</Button></>
            : '请联系管理员配置并启用原生渠道，然后刷新渠道选项。'} />}
          <Space wrap><Button disabled={busy || createUnknown} onClick={() => { void loadChannels(true); }}>刷新渠道选项</Button>
          {moreChannels && <Button disabled={busy} onClick={() => { void loadChannels(); }}>加载更多渠道</Button>}</Space>
          <Button type="primary" disabled={!channelId || busy || createUnknown || Boolean(createRecovery.error)} onClick={() => {
            const channel = channels.find(item => item.id === channelId);
            if (!channel || createUnknown || busy) return;
            const request = { channelId: channel.id };
            try { createRecovery.begin({ channel, request }); } catch (e) { setError(imError(e)); return; }
            setBusy(true); setError('');
            void imApi.createConversation(request, abort.current.signal).then((result) => { if (current()) { createRecovery.clear(); setConversations(old => [result, ...old.filter(item => item.id !== result.id)]); setSelected(result.id); setCreating(false); } })
              .catch((e) => { if (current() && !imAborted(e)) { setError(imError(e)); if (isAgentMutationRejected(e)) createRecovery.clear(); } })
              .finally(() => { if (current()) setBusy(false); });
          }}>创建会话</Button>
        </div>
      </Drawer>}
      <div className={operationsOnly ? undefined : `im-chat-shell${selected ? ' has-selection' : ''}`}>
      <aside {...listActions.group} className="im-conversation-list" aria-label="会话列表" aria-busy={busy}>
        {!operationsOnly && <header className="im-list-header"><div><h1>会话</h1><p>与 Agent 开始协作</p></div><Space size={0}>{!selected && <ImShortcutHelp />}<Button ref={listRefreshButton} type="text" icon={<ReloadOutlined aria-hidden="true" />} aria-label="刷新会话列表" title="刷新会话列表" loading={busy} onClick={() => { void load('refresh'); }} /></Space></header>}
        {!operationsOnly && availability.canSend && <Button className="im-new-conversation" icon={<PlusOutlined aria-hidden="true" />} disabled={busy || createUnknown || Boolean(createRecovery.error)} onClick={() => { setCreating(true); if (!channels.length) void loadChannels(); }}>新建会话</Button>}
      {!visibleConversations.length && !busy && more !== undefined && !error && (
        <ImEmpty description={operationsOnly
          ? more ? '本批没有当前指派给你的人工会话，可继续扫描' : '暂无指派给你的人工会话'
          : '暂无会话'} />
      )}
      {visibleConversations.length > 0 && <div className="im-list">{visibleConversations.map((item, index, visible) => <ConversationChoice key={item.id} buttonRef={node => { if (node) conversationButtons.current.set(item.id, node); else conversationButtons.current.delete(item.id); }} onKeyDown={event => {
        if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.nativeEvent.isComposing) return;
        const nextIndex = event.key === 'ArrowDown' ? Math.min(index + 1, visible.length - 1) : event.key === 'ArrowUp' ? Math.max(index - 1, 0) : event.key === 'Home' ? 0 : event.key === 'End' ? visible.length - 1 : undefined;
        if (nextIndex === undefined) return;
        event.preventDefault(); const next = visible[nextIndex];
        if (!mobile) setSelected(next.id);
        conversationButtons.current.get(next.id)?.focus();
      }} conversation={item} selected={selected === item.id} readCount={readCounts[item.id]} refresh={listRefresh} onOpen={() => setSelected(item.id)} />)}</div>}
      {more && <Button className="im-list-more" loading={busy} onClick={event => loadMoreConversations(event.currentTarget)}>加载更多会话</Button>}
      </aside>
      {!operationsOnly && <section className="im-chat-stage" aria-label="聊天工作区">
        {selected ? <ImConversationPane key={selected} id={selected} availability={availability} userId={userId} canCancel={canCancel} canReadActions={canReadActions} canManageDelivery={canManageDelivery} initialDraft={drafts[selected]} onDraftChange={text => { setDrafts(old => ({ ...old, [selected]: text })); }} onReadStateChange={updateReadState} onConversationChange={updateConversation} focusOnOpen={mobile} onClose={returnToList} /> : <div className="im-chat-welcome"><span className="im-welcome-mark"><RobotOutlined aria-hidden="true" /></span><h2>今天想完成什么？</h2><p>选择左侧会话继续讨论，或新建会话开始协作。</p><div className="im-welcome-note"><span>连续对话</span><span>文件协作</span><span>人工协同</span></div></div>}
      </section>}
      </div>
    </>}
  </div>;
}
export function ImWorkbench({ userId, canCancel = false, canReadActions = false, canManageDelivery = false, operationsOnly = false }: { userId: string; canCancel?: boolean; canReadActions?: boolean; canManageDelivery?: boolean; operationsOnly?: boolean }) {
  useImLocalDraftLifecycle();
  const version = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  return <ImWorkbenchScope key={`${version}:${userId}:${operationsOnly}`} userId={userId} canCancel={canCancel} canReadActions={canReadActions} canManageDelivery={canManageDelivery} operationsOnly={operationsOnly} />;
}
