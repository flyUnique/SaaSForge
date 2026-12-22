import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { AgentConversationHead, AgentConversationRun } from '../../entities/agent/types';
import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { useAgentConversationMessages } from './useAgentConversationMessages';

const threadId = '201';
const conversationUrl = `/api/v1/agent-threads/${threadId}/conversation`;
const streamUrl = `${conversationUrl}/stream`;
const cursor = (character: string) => character.repeat(64);
const run: AgentConversationRun = { runId: '301', inputMessageId: '401', status: 'RUNNING', approvalIds: [] };

type ConversationHead = AgentConversationHead & { latestRun: AgentConversationRun };

function head(lastMessageSequence: string, fingerprint: string, phase?: AgentConversationRun['phase']): ConversationHead {
  return { threadId, lastMessageSequence, cursor: cursor(fingerprint),
    executionPurpose: 'PRODUCTION', assistantSourceUnavailable: false, approvalReadAllowed: true, latestRun: { ...run, phase } };
}

function page(current: ConversationHead, first: number, last: number, older?: string, denied = false, runs = [current.latestRun]) {
  const messages = Array.from({ length: last - first + 1 }, (_, index) => {
    const sequence = first + index;
    return {
      summary: {
        messageId: String(400 + sequence), threadId: current.threadId, messageSequence: String(sequence),
        role: 'ASSISTANT', dataClassification: 'INTERNAL', safeSummary: '回复', contentAvailable: !denied,
        createdAt: '2026-11-28T00:00:00Z'
      },
      content: denied ? null : { text: `消息 ${sequence}` }
    };
  });
  return new Response(JSON.stringify({ success: true, data: {
    head: current, messages, runs, nextBeforeSequenceExclusive: older,
    assistantContentUnavailable: denied
  } }), { headers: { 'Content-Type': 'application/json' } });
}

function stream() {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  const body = new ReadableStream<Uint8Array>({ start(value) { controller = value; } });
  function send(lines: string) { controller.enqueue(new TextEncoder().encode(`${lines}\n\n`)); }
  return {
    response: new Response(body, { headers: { 'Content-Type': 'text/event-stream' } }),
    head(value: ConversationHead) { send(`id: ${value.cursor}\nevent: conversation\ndata: ${JSON.stringify(value)}`); },
    unavailable() { send('event: unavailable\ndata: {}'); },
    close() { controller.close(); }
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((accept) => { resolve = accept; });
  return { promise, resolve };
}

function signIn(sessionId: string) {
  setAuthSession({ accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-01-02T00:00:00Z', sessionId });
}

describe('useAgentConversationMessages', () => {
  afterEach(() => {
    clearAuthSession();
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('fills a gap with snapshot pages while preserving older messages and the history anchor', async () => {
    const first = head('60', 'a');
    const advanced = head('104', 'b');
    const live = stream();
    let latestReads = 0;
    const fetcher = vi.fn(async (url: string) => {
      if (url === streamUrl) return live.response;
      if (url === `${conversationUrl}?limit=20`) {
        if (++latestReads === 1) return page(first, 41, 60, '41');
        return page(advanced, 85, 104, '85');
      }
      if (url === `${conversationUrl}?beforeSequence=41&limit=20`) return page(first, 21, 40, '21');
      if (url === `${conversationUrl}?beforeSequence=85&limit=20`) return page(advanced, 65, 84, '65');
      if (url === `${conversationUrl}?beforeSequence=65&limit=20`) return page(advanced, 45, 64, '45');
      throw new Error(`Unexpected URL ${url}`);
    });
    vi.stubGlobal('fetch', fetcher);
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.messages).toHaveLength(20));
    await act(async () => { await result.current.loadOlder(); });
    expect(result.current.cursor).toBe('21');
    act(() => live.head(advanced));
    await waitFor(() => expect(result.current.messages).toHaveLength(84));
    expect(result.current.messages.slice(38, 42).map((message) => message.messageSequence)).toEqual(['59', '60', '61', '62']);
    expect(result.current.messages.at(-1)?.content).toEqual({ text: '消息 104' });
    expect(result.current.cursor).toBe('21');
  });

  it('reconciles the previous latest run even when its terminal state did not append a message', async () => {
    const first = head('1', 'a', 'MODEL');
    const advanced: ConversationHead = { ...head('21', 'b'), latestRun: {
      ...run, runId: '321', inputMessageId: '421', status: 'QUEUED', phase: undefined
    } };
    const live = stream();
    let latestReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (url === streamUrl) return live.response;
      if (url === `${conversationUrl}?limit=20`) {
        return ++latestReads === 1 ? page(first, 1, 1) : page(advanced, 2, 21, '2');
      }
      if (url === `${conversationUrl}?beforeSequence=2&limit=20`) {
        return page(advanced, 1, 1, undefined, false, [{ ...run, status: 'FAILED', phase: undefined }]);
      }
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.connection).toBe('live'));
    act(() => live.head(advanced));
    await waitFor(() => expect(result.current.head?.latestRun?.runId).toBe('321'));
    expect(result.current.runs.find((item) => item.runId === run.runId)?.status).toBe('FAILED');
  });

  it('applies phase frames without reading plaintext and reconnects with the applied cursor', async () => {
    const first = head('1', 'a', 'CONTEXT');
    const phase = head('1', 'b', 'MODEL');
    const live = stream();
    const recovered = stream();
    const requests: RequestInit[] = [];
    let snapshotReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
      if (url === streamUrl) {
        requests.push(init);
        return requests.length === 1 ? live.response : recovered.response;
      }
      if (url !== `${conversationUrl}?limit=20`) throw new Error(`Unexpected URL ${url}`);
      snapshotReads++;
      return page(snapshotReads === 1 ? first : phase, 1, 1);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(requests).toHaveLength(1));
    expect(new Headers(requests[0].headers).get('Last-Event-ID')).toBe(first.cursor);
    act(() => live.head(phase));
    await waitFor(() => expect(result.current.head?.latestRun?.phase).toBe('MODEL'));
    expect(result.current.runs[0]?.phase).toBe('MODEL');
    expect(snapshotReads).toBe(1);
    act(() => live.close());
    await waitFor(() => expect(requests).toHaveLength(2));
    expect(new Headers(requests[1].headers).get('Last-Event-ID')).toBe(phase.cursor);
    expect(result.current.messages[0]?.content).toEqual({ text: '消息 1' });
    act(() => recovered.unavailable());
    await waitFor(() => expect(result.current.messages).toEqual([]));
    expect(result.current.head).toBeUndefined();
    expect(result.current.connection).toBe('unavailable');
  });

  it('keeps the last applied cursor when a newer snapshot read fails before reconnect', async () => {
    const first = head('1', 'a');
    const advanced = head('2', 'b');
    const live = stream();
    const recovered = stream();
    const requests: RequestInit[] = [];
    let snapshotReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
      if (url === streamUrl) {
        requests.push(init);
        return requests.length === 1 ? live.response : recovered.response;
      }
      if (url !== `${conversationUrl}?limit=20`) throw new Error(`Unexpected URL ${url}`);
      snapshotReads++;
      if (snapshotReads === 2) return new Response('{}', { status: 503 });
      return page(first, 1, 1);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(requests).toHaveLength(1));
    act(() => live.head(advanced));
    await waitFor(() => expect(result.current.error).toBeDefined());
    await waitFor(() => expect(requests).toHaveLength(2));
    expect(new Headers(requests[1].headers).get('Last-Event-ID')).toBe(first.cursor);
    expect(result.current.messages.map((message) => message.messageSequence)).toEqual(['1']);
  });

  it('revalidates loaded pages after reconnect and scrubs older assistant content when sources are revoked', async () => {
    const current = head('60', 'a');
    const live = stream();
    const recovered = stream();
    let connections = 0;
    let historicalReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (url === streamUrl) return ++connections === 1 ? live.response : recovered.response;
      if (url === `${conversationUrl}?limit=20`) return page(current, 41, 60, '41');
      if (url === `${conversationUrl}?beforeSequence=41&limit=20`) {
        return page(current, 21, 40, '21', ++historicalReads > 1);
      }
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.connection).toBe('live'));
    await act(async () => { await result.current.loadOlder(); });
    expect(result.current.messages[0]?.content).toEqual({ text: '消息 21' });
    act(() => live.close());
    await waitFor(() => expect(result.current.assistantContentUnavailable).toBe(true));
    expect(result.current.messages).toHaveLength(40);
    expect(result.current.messages[0]?.messageSequence).toBe('21');
    expect(result.current.messages.at(-1)?.messageSequence).toBe('60');
    expect(result.current.messages.every((message) => message.content === undefined && !message.contentAvailable)).toBe(true);
    expect(result.current.cursor).toBe('21');
  });

  it('immediately scrubs every loaded answer when source revocation preserves the execution block code', async () => {
    const current = { ...head('21', 'a'), continuationBlockCode: 'AGENT_SESSION_EXECUTION_BLOCKED' };
    const denied = { ...current, cursor: cursor('b'), assistantSourceUnavailable: true };
    const live = stream();
    let snapshotReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (url === streamUrl) return live.response;
      snapshotReads++;
      if (url === `${conversationUrl}?limit=20`) return page(current, 2, 21, '2');
      if (url === `${conversationUrl}?beforeSequence=2&limit=20`) return page(current, 1, 1);
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.connection).toBe('live'));
    await act(async () => { await result.current.loadOlder(); });
    expect(result.current.messages[0]?.content).toEqual({ text: '消息 1' });

    act(() => live.head(denied));
    await waitFor(() => expect(result.current.assistantContentUnavailable).toBe(true));
    expect(result.current.head?.continuationBlockCode).toBe('AGENT_SESSION_EXECUTION_BLOCKED');
    expect(result.current.messages).toHaveLength(21);
    expect(result.current.messages.every((message) => message.content === undefined && !message.contentAvailable)).toBe(true);
    expect(snapshotReads).toBe(2);
  });

  it('applies approval revocation before a new-message snapshot updates its cursor', async () => {
    const first: ConversationHead = { ...head('1', 'a'), latestRun: { ...run, status: 'WAITING_APPROVAL', phase: undefined, approvalIds: ['501'] } };
    const advanced = { ...head('2', 'b'), approvalReadAllowed: false };
    const live = stream();
    const pending = deferred<Response>();
    let snapshotReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (url === streamUrl) return live.response;
      if (url === `${conversationUrl}?limit=20`) return ++snapshotReads === 1 ? page(first, 1, 1) : pending.promise;
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.connection).toBe('live'));
    expect(result.current.approvalReadAllowed).toBe(true);

    act(() => live.head(advanced));
    await waitFor(() => expect(snapshotReads).toBe(2));
    expect(result.current.approvalReadAllowed).toBe(false);
    expect(result.current.head?.cursor).toBe(first.cursor);
    expect(result.current.messages.map((message) => message.messageSequence)).toEqual(['1']);

    await act(async () => { pending.resolve(page(advanced, 1, 2)); });
    expect(result.current.approvalReadAllowed).toBe(false);
    expect(result.current.head?.cursor).toBe(advanced.cursor);
  });

  it('keeps stream revocations in effect when an earlier snapshot finishes during recovery', async () => {
    const first = head('1', 'a');
    const advanced = { ...head('2', 'b'), approvalReadAllowed: false, assistantSourceUnavailable: true };
    const live = stream();
    const recovered = stream();
    const pending = deferred<Response>();
    const cursors: Array<string | null> = [];
    let snapshotReads = 0;
    vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
      if (url === streamUrl) {
        cursors.push(new Headers(init.headers).get('Last-Event-ID'));
        return cursors.length === 1 ? live.response : recovered.response;
      }
      if (url === `${conversationUrl}?limit=20`) return ++snapshotReads === 1 ? page(first, 1, 1) : pending.promise;
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.connection).toBe('live'));
    let refresh: Promise<void> | undefined;
    act(() => { refresh = result.current.refresh(); });
    await waitFor(() => expect(snapshotReads).toBe(2));

    act(() => live.head(advanced));
    await waitFor(() => expect(result.current.approvalReadAllowed).toBe(false));
    expect(result.current.messages[0]?.content).toBeUndefined();

    await act(async () => { pending.resolve(page(first, 1, 1)); await refresh; });
    await waitFor(() => expect(cursors).toEqual([first.cursor, first.cursor]));
    expect(result.current.approvalReadAllowed).toBe(false);
    expect(result.current.messages[0]?.content).toBeUndefined();
  });

  it('clears cached plaintext and drops the old stream after the authentication session changes', async () => {
    const first = head('1', 'a');
    const live = stream();
    const pending = deferred<Response>();
    let reads = 0;
    let streamSignal: AbortSignal | null | undefined;
    vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
      if (url === streamUrl) { streamSignal = init.signal; return live.response; }
      if (url === `${conversationUrl}?limit=20`) return ++reads === 1 ? page(first, 1, 1) : pending.promise;
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await waitFor(() => expect(result.current.connection).toBe('live'));
    expect(result.current.messages[0]?.content).toEqual({ text: '消息 1' });
    act(() => signIn('902'));
    expect(result.current.messages).toEqual([]);
    expect(result.current.head).toBeUndefined();
    expect(streamSignal?.aborted).toBe(true);
  });

  it('resumes from the applied cursor when the browser comes online after exhausting retries', async () => {
    vi.useFakeTimers();
    const first = head('1', 'a');
    const live = stream();
    const resumes: Array<string | null> = [];
    let online = false;
    vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
      if (url === streamUrl) {
        resumes.push(new Headers(init.headers).get('Last-Event-ID'));
        if (!online) throw new TypeError('offline');
        return live.response;
      }
      if (url === `${conversationUrl}?limit=20`) return page(first, 1, 1);
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result } = renderHook(() => useAgentConversationMessages(true, threadId));
    await act(async () => { await vi.advanceTimersByTimeAsync(15_000); });
    expect(result.current.connection).toBe('disconnected');
    const attempts = resumes.length;

    online = true;
    await act(async () => {
      window.dispatchEvent(new Event('online'));
      window.dispatchEvent(new Event('online'));
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(result.current.connection).toBe('live');
    expect(resumes.slice(attempts)).toEqual([first.cursor]);
    expect(result.current.messages[0]?.content).toEqual({ text: '消息 1' });
  });

  it('discards an in-flight snapshot from the previously selected conversation', async () => {
    const first = head('1', 'a');
    const other = { ...head('2', 'b'), threadId: '202' };
    const pending = deferred<Response>();
    const live = stream();
    let previousSignal: AbortSignal | null | undefined;
    vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
      if (url === `${conversationUrl}?limit=20`) {
        previousSignal = init.signal;
        return pending.promise;
      }
      if (url === '/api/v1/agent-threads/202/conversation?limit=20') return page(other, 2, 2);
      if (url === '/api/v1/agent-threads/202/conversation/stream') return live.response;
      throw new Error(`Unexpected URL ${url}`);
    }));
    signIn('901');
    const { result, rerender } = renderHook(({ id }) => useAgentConversationMessages(true, id), { initialProps: { id: threadId } });
    await waitFor(() => expect(previousSignal).toBeDefined());
    rerender({ id: '202' });
    expect(previousSignal?.aborted).toBe(true);
    await waitFor(() => expect(result.current.head?.threadId).toBe('202'));
    await act(async () => { pending.resolve(page(first, 1, 1)); });
    expect(result.current.messages.map((message) => message.threadId)).toEqual(['202']);
  });
});
