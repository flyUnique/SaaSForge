import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import type { AgentConversationHead, AgentConversationRun, AgentMessageDetail } from '../../entities/agent/types';
import { getAgentConversation, streamAgentConversation } from '../../shared/api/agentApi';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError, StaleAuthSessionError } from '../../shared/api/httpClient';

const pageSize = 20;
const reconnectLimit = 5;

type Connection = 'idle' | 'connecting' | 'live' | 'reconnecting' | 'disconnected' | 'unavailable';
type Conversation = {
  head?: AgentConversationHead;
  runs: AgentConversationRun[];
  messages: AgentMessageDetail[];
  cursor?: string;
  loading: boolean;
  loadingOlder: boolean;
  error?: string;
  olderError?: string;
  connection: Connection;
  assistantContentUnavailable: boolean;
  approvalReadAllowed: boolean;
};

type ConversationOwner = ReturnType<typeof openConversation>;

const emptyConversation: Conversation = {
  runs: [], messages: [], loading: false, loadingOlder: false, connection: 'idle',
  assistantContentUnavailable: false, approvalReadAllowed: false
};
const loadingConversation: Conversation = { ...emptyConversation, loading: true, connection: 'connecting' };

/** The open thread and authentication session own the only client copy of the conversation plaintext. */
export function useAgentConversationMessages(open: boolean, threadId?: string) {
  const session = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  const selected = open ? threadId : undefined;
  const [restart, setRestart] = useState(0);
  const [snapshot, setSnapshot] = useState<{ threadId: string; session: string | null; value: Conversation }>();
  const owner = useRef<{ threadId: string; session: string | null; conversation: ConversationOwner }>();

  useEffect(() => {
    if (!selected) { setSnapshot(undefined); return; }
    const conversation = openConversation(selected, session, (value) => setSnapshot({ threadId: selected, session, value }));
    owner.current = { threadId: selected, session, conversation };
    return () => { conversation.close(); owner.current = undefined; };
  }, [selected, session, restart]);

  const refresh = useCallback(async () => {
    const active = owner.current;
    if (!active || active.threadId !== selected || active.session !== session) return;
    if (active.conversation.unavailable()) setRestart((value) => value + 1);
    else await active.conversation.refresh();
  }, [selected, session]);
  const loadOlder = useCallback(async () => {
    const active = owner.current;
    if (active && active.threadId === selected && active.session === session) await active.conversation.loadOlder();
  }, [selected, session]);
  const value = selected && snapshot?.threadId === selected && snapshot.session === session
    ? snapshot.value : selected ? loadingConversation : emptyConversation;
  return useMemo(() => ({ ...value, refresh, loadOlder }), [value, refresh, loadOlder]);
}

function openConversation(threadId: string, session: string | null, publish: (state: Conversation) => void) {
  const requests = new AbortController();
  let state = loadingConversation;
  let stream: { abort: AbortController; offered?: AgentConversationHead } | undefined;
  let lastObservedHead: AgentConversationHead | undefined;
  let retryTimer: ReturnType<typeof setTimeout> | undefined;
  let retries = 0;
  let reads = Promise.resolve();
  let refreshing: Promise<void> | undefined;
  let refreshAgain = false;
  let older: Promise<void> | undefined;

  const current = () => !requests.signal.aborted && session === getAuthSessionVersion();
  const update = (patch: Partial<Conversation>) => {
    if (!current()) return;
    state = { ...state, ...patch };
    publish(state);
  };
  function close() {
    window.removeEventListener('online', resume);
    clearTimeout(retryTimer);
    requests.abort();
    stream?.abort.abort();
  }
  function unavailable(error: string) {
    update({ ...emptyConversation, head: undefined, cursor: undefined, olderError: undefined, error, connection: 'unavailable' });
    close();
  }
  function report(error: unknown, field: 'error' | 'olderError' = 'error') {
    if (!current()) return;
    const message = error instanceof Error ? error.message : '会话读取失败';
    if (error instanceof StaleAuthSessionError || (error instanceof ApiError &&
      (error.kind === 'auth' || error.kind === 'permission' || error.status === 404 || error.status === 410))) {
      unavailable(message);
      return;
    }
    update({ [field]: message });
  }
  function restrict(head: AgentConversationHead, pageAssistantDenied = false) {
    const patch: Partial<Conversation> = {};
    if ((head.assistantSourceUnavailable || pageAssistantDenied) && !state.assistantContentUnavailable) {
      patch.assistantContentUnavailable = true;
      patch.messages = withoutAssistantContent(state.messages);
    }
    if (!head.approvalReadAllowed && state.approvalReadAllowed) patch.approvalReadAllowed = false;
    if (Object.keys(patch).length) update(patch);
  }
  function enqueue(read: () => Promise<void>) {
    // One reader owns the history anchor and never lets a late older page replace a fresher head.
    reads = reads.then(async () => { if (current()) await read(); });
    return reads;
  }
  async function readWindow(revalidate: boolean) {
    const previous = state.head;
    const requestedHead = lastObservedHead;
    const firstLoaded = state.messages[0]?.messageSequence;
    const previousInputId = previous?.latestRun?.inputMessageId;
    const previousInput = state.messages.find((message) => message.messageId === previousInputId);
    // A terminal Run can finish without appending an assistant reply. Refresh its
    // original input page when a jump would otherwise leave the old phase visible.
    const earliest = revalidate && firstLoaded
      ? firstLoaded : previousInput?.messageSequence ?? previous?.lastMessageSequence;
    const floor = earliest === undefined ? undefined : BigInt(earliest);
    update({ loading: !previous });
    try {
      const latest = await getAgentConversation(threadId, { limit: pageSize }, requests.signal);
      if (!current()) return;
      const head = latest.head;
      if (olderThan(head, requestedHead) || olderThan(head, previous)) {
        throw new Error('会话快照尚未同步，请重试');
      }
      let page = latest;
      const pages = [latest];
      let denied = latest.assistantContentUnavailable || head.assistantSourceUnavailable;
      let approvalAllowed = head.approvalReadAllowed;
      restrict(head, latest.assistantContentUnavailable);
      // Walk only far enough to bridge the gap or reauthorize the already loaded window.
      while (floor !== undefined && page.nextBeforeSequenceExclusive && BigInt(page.nextBeforeSequenceExclusive) > floor) {
        const beforeSequence = page.nextBeforeSequenceExclusive;
        page = await getAgentConversation(threadId, { beforeSequence, limit: pageSize }, requests.signal);
        if (!current()) return;
        if (page.nextBeforeSequenceExclusive && BigInt(page.nextBeforeSequenceExclusive) >= BigInt(beforeSequence)) {
          throw new Error('会话历史游标未推进');
        }
        pages.push(page);
        denied ||= page.assistantContentUnavailable || page.head.assistantSourceUnavailable;
        approvalAllowed &&= page.head.approvalReadAllowed;
        restrict(page.head, page.assistantContentUnavailable);
      }
      // Keep a denial observed while the read was in flight, including across a stream reconnect.
      const interveningHead = lastObservedHead !== requestedHead ? lastObservedHead : undefined;
      const assistantContentUnavailable = denied || interveningHead?.assistantSourceUnavailable === true ||
        (!revalidate && state.assistantContentUnavailable);
      if (!interveningHead) lastObservedHead = head;
      pages.reverse();
      const messages = pages.flatMap((item) => item.messages);
      const runs = pages.flatMap((item) => item.runs);
      const loaded = revalidate && firstLoaded
        ? mergeMessages([], messages.filter((message) => BigInt(message.messageSequence) >= BigInt(firstLoaded)))
        : mergeMessages(state.messages, messages);
      update({ head, runs: mergeRuns(state.runs, runs, head.latestRun),
        messages: assistantContentUnavailable ? withoutAssistantContent(loaded) : loaded,
        cursor: previous ? state.cursor : latest.nextBeforeSequenceExclusive,
        assistantContentUnavailable, approvalReadAllowed: approvalAllowed && interveningHead?.approvalReadAllowed !== false,
        loading: false, error: undefined });
      if (head.cursor !== previous?.cursor) retries = 0;
      if (stream && stream.offered?.cursor !== head.cursor) {
        // A snapshot and a stream can observe different concurrent heads. Start a fresh
        // stream from the applied snapshot so an older frame cannot roll its run data back.
        stream.abort.abort();
        stream = undefined;
        void connect(false);
      }
    } catch (error) {
      report(error);
      if (current()) stream?.abort.abort();
    } finally {
      update({ loading: false });
    }
  }

  function refresh(revalidate: boolean, queueIfBusy = false): Promise<void> {
    if (!current()) return Promise.resolve();
    if (refreshing) {
      refreshAgain ||= revalidate && queueIfBusy;
      return refreshing;
    }
    refreshing = enqueue(async () => {
      await readWindow(revalidate);
      while (refreshAgain && current()) {
        refreshAgain = false;
        await readWindow(true);
      }
    }).finally(() => { refreshing = undefined; });
    return refreshing;
  }

  function loadOlder() {
    if (!current() || !state.cursor) return Promise.resolve();
    if (older) return older;
    update({ loadingOlder: true });
    older = enqueue(async () => {
      if (!state.cursor) return;
      try {
        const beforeSequence = state.cursor;
        const page = await getAgentConversation(threadId, { beforeSequence, limit: pageSize }, requests.signal);
        if (!current()) return;
        if (page.nextBeforeSequenceExclusive && BigInt(page.nextBeforeSequenceExclusive) >= BigInt(beforeSequence)) {
          throw new Error('会话历史游标未推进');
        }
        restrict(page.head, page.assistantContentUnavailable);
        const messages = mergeMessages(state.messages, page.messages);
        update({ messages: state.assistantContentUnavailable ? withoutAssistantContent(messages) : messages,
          runs: mergeRuns(state.runs, page.runs, state.head?.latestRun), cursor: page.nextBeforeSequenceExclusive,
          olderError: undefined });
      } catch (error) { report(error, 'olderError'); }
    }).finally(() => { older = undefined; update({ loadingOlder: false }); });
    return older;
  }

  async function connect(recovering: boolean) {
    if (!current() || stream) return;
    const connection = { abort: new AbortController(), offered: state.head };
    stream = connection;
    update({ connection: recovering ? 'reconnecting' : 'connecting' });
    let openedAt: number | undefined;
    try {
      await streamAgentConversation(threadId, (event) => {
        if (!current() || stream !== connection || connection.abort.signal.aborted) return;
        if (event.type === 'unavailable') { unavailable('会话已不可用，请刷新后重试。'); return; }
        const head = event.head;
        const previous = state.head;
        const observed = lastObservedHead;
        if (olderThan(head, previous) || olderThan(head, observed)) return;
        lastObservedHead = head;
        connection.offered = head;
        restrict(head);
        if (head.cursor === previous?.cursor) return;
        const continuationChanged = previous?.continuationBlockCode !== head.continuationBlockCode;
        const sourceRestored = !head.assistantSourceUnavailable &&
          (observed?.assistantSourceUnavailable === true || previous?.assistantSourceUnavailable === true);
        const revalidate = continuationChanged || sourceRestored;
        if (revalidate || !previous || previous.lastMessageSequence !== head.lastMessageSequence ||
          previous.latestRun?.runId !== head.latestRun?.runId || previous.latestRun?.finalMessageId !== head.latestRun?.finalMessageId) {
          void refresh(revalidate, revalidate);
        } else if (!refreshing) {
          retries = 0;
          update({ head, runs: mergeRuns(state.runs, [], head.latestRun), approvalReadAllowed: head.approvalReadAllowed });
        }
      }, { signal: connection.abort.signal, lastEventId: state.head?.cursor, onOpen: () => {
        if (!current() || stream !== connection) return;
        openedAt = Date.now();
        update({ connection: 'live' });
        if (recovering) void refresh(true, true);
      } });
    } catch (error) {
      if (!connection.abort.signal.aborted && stream === connection) report(error);
    } finally {
      if (current() && stream === connection) {
        stream = undefined;
        if (openedAt !== undefined && Date.now() - openedAt >= 5000) retries = 0;
        if (retries >= reconnectLimit) update({ connection: 'disconnected' });
        else {
          update({ connection: 'reconnecting' });
          retryTimer = setTimeout(() => { void connect(true); }, 250 * 2 ** retries++);
        }
      }
    }
  }

  function resume() {
    if (!current() || stream || (state.connection !== 'reconnecting' && state.connection !== 'disconnected')) return;
    clearTimeout(retryTimer);
    retries = 0;
    void connect(true);
  }

  window.addEventListener('online', resume);
  publish(state);
  void refresh(false).then(() => { void connect(false); });
  return {
    close, loadOlder,
    unavailable: () => state.connection === 'unavailable',
    async refresh() {
      await refresh(true, true);
      if (state.connection === 'disconnected') {
        retries = 0;
        void connect(false);
      }
    }
  };
}

function olderThan(head: AgentConversationHead, reference?: AgentConversationHead) {
  return reference !== undefined && BigInt(head.lastMessageSequence) < BigInt(reference.lastMessageSequence);
}

function mergeMessages(previous: AgentMessageDetail[], current: AgentMessageDetail[]) {
  return [...new Map([...previous, ...current].map((message) => [message.messageId, message])).values()]
    .sort((left, right) => {
      const order = BigInt(left.messageSequence) - BigInt(right.messageSequence);
      return order < 0n ? -1 : order > 0n ? 1 : 0;
    });
}

function mergeRuns(previous: AgentConversationRun[], current: AgentConversationRun[], latest?: AgentConversationRun) {
  const runs = new Map([...previous, ...current].map((run) => [run.runId, run]));
  if (latest) runs.set(latest.runId, latest);
  return [...runs.values()];
}

function withoutAssistantContent(messages: AgentMessageDetail[]) {
  return messages.map((message) => message.role === 'ASSISTANT'
    ? { ...message, contentAvailable: false, content: undefined } : message);
}
